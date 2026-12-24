package com.example.viewmodel

import android.app.Application
import android.util.Base64
import com.example.ui.components.AgentAvatarCache
import com.example.ui.components.AgentAvatarUiState
import com.example.ui.components.avatarKindForExt
import com.example.ui.components.avatarMaxBytesForKind
import com.example.ui.components.normalizeAvatarExt

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiModel
import com.example.data.AppDiagnostics
import com.example.data.AppRoute
import com.example.data.ApprovalStatus
import com.example.data.ActivityStatus
import com.example.data.ActivityStep
import com.example.data.ActivityTask
import com.example.data.ChatItem
import com.example.data.ChatSession
import com.example.data.ConnectionAttempt
import com.example.data.ConnectionCoordinator
import com.example.data.ConnectionState
import com.example.data.ConnectionValidationState
import com.example.data.FontSizeOption
import com.example.data.GatewayConnectionApi
import com.example.data.LocalCacheDb
import com.example.data.MainTab
import com.example.data.SessionSortOrder
import com.example.data.MessageSendState
import com.example.data.PreferencesStore
import com.example.data.SessionStateReducer
import com.example.data.SessionStatus
import com.example.data.SecureTokenStore
import com.example.data.SettingsState
import com.example.data.StartupConnectStatus
import com.example.data.TermAiUiState
import com.example.data.TermaiApi
import com.example.data.AgentSaveOutcome
import com.example.ui.screens.AgentConflictState
import com.example.data.TermaiNotifications
import com.example.data.TokenStorage
import com.example.data.connectedToGateway
import com.example.data.restoreSavedConnection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import okhttp3.Call

class TermAiViewModel @JvmOverloads constructor(application: Application, gatewayConnectionApi: GatewayConnectionApi? = null, tokenStorage: TokenStorage? = null) : AndroidViewModel(application) {
    private val secureTokens: TokenStorage = tokenStorage ?: SecureTokenStore(application)
    private val prefs = PreferencesStore(application, secureTokens)
    private val cacheDb = LocalCacheDb(application)
    private val api = TermaiApi(
        initialRelayInviteUri = secureTokens.readRelayInvite().ifBlank { null },
    )
    private val connectionCoordinator = ConnectionCoordinator(gatewayConnectionApi ?: api, secureTokens)
    private val connectionValidation = ConnectionValidationState(
        isValidated = { prefs.hasConnectedOnce },
        persistValidation = prefs::setConnectionValidated,
    )

    private val streamingJobs = mutableMapOf<String, Job>()
    private val activeCalls = mutableMapOf<String, Call>()
    private var isAppInForeground = true

    private val _uiState: MutableStateFlow<TermAiUiState>
    val uiState: StateFlow<TermAiUiState>

    init {
        val savedRelayInvite = secureTokens.readRelayInvite()
        val savedUrl = secureTokens.readServerUrl().ifBlank {
            if (savedRelayInvite.isNotBlank()) "relay://saved" else prefs.serverUrl
        }
        val savedToken = if (savedRelayInvite.isNotBlank()) secureTokens.readToken() else prefs.accessToken
        val cachedSessions = runCatching { cacheDb.loadSessions() }.getOrDefault(emptyList())
        val cachedModels = runCatching { cacheDb.loadModels() }.getOrDefault(emptyList())
        val cacheBytes = runCatching { cacheDb.getCacheSizeBytes() }.getOrDefault(0L)

        val initialState = TermAiUiState(
            connection = ConnectionState(
                latencyMs = prefs.lastLatencyMs,
                termaiVersion = prefs.bridgeVersion,
            ),
            settings = SettingsState(
                isDarkTheme = prefs.isDarkTheme,
                fontSize = prefs.fontSize,
                cacheSizeBytes = cacheBytes,
                lastTestLatencyMs = prefs.lastLatencyMs,
                notificationsEnabled = prefs.notificationsEnabled,
            ),
            sessions = cachedSessions,
            models = cachedModels,
        ).restoreSavedConnection(savedUrl, savedToken, connectionValidation)
        val shouldVerifyOnLaunch = initialState.connection.isConnected && initialState.route == AppRoute.MainShell
        _uiState = MutableStateFlow(
            initialState.copy(
                startupStatus = if (shouldVerifyOnLaunch) StartupConnectStatus.CONNECTING else StartupConnectStatus.READY,
                startupError = null,
            ),
        )
        uiState = _uiState.asStateFlow()

        if (shouldVerifyOnLaunch) {
            performStartupConnect()
        }
    }

    fun retryStartupConnect() {
        performStartupConnect()
    }

    fun configureConnectionFromSplash() {
        _uiState.update {
            it.copy(
                startupStatus = StartupConnectStatus.READY,
                startupError = null,
                route = AppRoute.Connection(fromSettings = false),
            )
        }
    }

    private fun performStartupConnect() {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) {
            _uiState.update {
                it.copy(
                    startupStatus = StartupConnectStatus.READY,
                    startupError = null,
                    route = AppRoute.Connection(fromSettings = false),
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    startupStatus = StartupConnectStatus.CONNECTING,
                    startupError = null,
                )
            }
            val result = withTimeoutOrNull(SessionStateReducer.STARTUP_CONNECT_TIMEOUT_MS) {
                var attempt = 0
                var healthData: TermaiApi.HealthResponse? = null
                var fatalError: String? = null
                while (healthData == null && fatalError == null) {
                    attempt++
                    when (val res = api.health(conn.serverUrl, conn.accessToken)) {
                        is TermaiApi.Result.Success -> healthData = res.data
                        is TermaiApi.Result.Error -> {
                            if (res.httpCode == 401 || res.httpCode == 403 || !res.isNetworkError) {
                                fatalError = res.message
                            } else {
                                val waitMs = (attempt * 1500L).coerceAtMost(4000L)
                                delay(waitMs)
                            }
                        }
                    }
                }
                if (fatalError != null || healthData == null) {
                    return@withTimeoutOrNull Triple<TermaiApi.HealthResponse?, List<ChatSession>?, String?>(
                        null,
                        null,
                        fatalError ?: "Não foi possível conectar ao servidor.",
                    )
                }
                // Gate estrito: só libera o chat depois que sessões reais também sincronizarem Online
                // Tenta de novo em falha de rede até o limite de 60s
                var sessionsRes = api.getSessions(conn.serverUrl, conn.accessToken)
                while (sessionsRes is TermaiApi.Result.Error && sessionsRes.isNetworkError &&
                    sessionsRes.httpCode != 401 && sessionsRes.httpCode != 403
                ) {
                    delay(2000L)
                    sessionsRes = api.getSessions(conn.serverUrl, conn.accessToken)
                }
                when (sessionsRes) {
                    is TermaiApi.Result.Success -> Triple(healthData, sessionsRes.data, null)
                    is TermaiApi.Result.Error -> Triple(healthData, null, sessionsRes.message)
                }
            }

            if (result == null) {
                _uiState.update {
                    it.copy(
                        startupStatus = StartupConnectStatus.FAILED,
                        startupError = "Não foi possível conectar em até 1 minuto. Verifique sua internet ou o servidor.",
                        isOffline = true,
                        connection = it.connection.copy(isConnected = false),
                    )
                }
                return@launch
            }

            val (health, remoteSessions, errMsg) = result
            if (health != null && remoteSessions != null && errMsg == null) {
                prefs.lastLatencyMs = health.latencyMs
                prefs.bridgeVersion = health.termaiVersion
                val existingMap = _uiState.value.sessions.associateBy { it.id }
                val mergedSessions = remoteSessions.map { remote ->
                    val local = existingMap[remote.id]
                    if (local != null && local.messages.isNotEmpty()) {
                        remote.copy(messages = local.messages)
                    } else {
                        remote
                    }
                }
                runCatching { cacheDb.saveSessions(mergedSessions) }
                val cacheBytes = runCatching { cacheDb.getCacheSizeBytes() }.getOrDefault(0L)
                val gateStatus = SessionStateReducer.evaluateStartupGate(
                    healthOk = true,
                    sessionsLoaded = true,
                    isOffline = false,
                    offlineBannerMessage = null,
                )
                _uiState.update {
                    it.copy(
                        startupStatus = gateStatus,
                        startupError = null,
                        isOffline = false,
                        offlineBannerMessage = null,
                        sessions = mergedSessions,
                        lastSyncTime = currentTimeLabel(),
                        connection = it.connection.copy(
                            isConnected = true,
                            latencyMs = health.latencyMs,
                            termaiVersion = health.termaiVersion,
                            errorMessage = null,
                        ),
                        settings = it.settings.copy(
                            cacheSizeBytes = cacheBytes,
                            lastTestLatencyMs = health.latencyMs,
                            testStatusMessage = "Conectado · ${health.latencyMs} ms",
                        ),
                    )
                }
                loadModels()
            } else {
                _uiState.update {
                    it.copy(
                        startupStatus = StartupConnectStatus.FAILED,
                        startupError = errMsg ?: "Não foi possível conectar ao servidor.",
                        isOffline = true,
                        connection = it.connection.copy(isConnected = false),
                    )
                }
            }
        }
    }

    fun updateServerUrl(url: String) {
        _uiState.update { state ->
            state.copy(
                connection = state.connection.copy(
                    serverUrl = url,
                    errorMessage = null,
                )
            )
        }
    }

    fun updateAccessToken(token: String) {
        _uiState.update { state ->
            state.copy(
                connection = state.connection.copy(
                    accessToken = token,
                    errorMessage = null,
                )
            )
        }
    }

    fun connectAndTest() {
        val current = _uiState.value.connection
        val url = current.serverUrl.trim().trimEnd('/')
        val token = current.accessToken.trim()

        val isRelayInvite = url.startsWith("termai://pair?")
        val isRelayCodeEndpoint = TermaiApi.isRelayEndpoint(url)
        if (!isRelayInvite && TermaiApi.normalizeBaseUrl(url) == null) {
            _uiState.update {
                it.copy(
                    connection = it.connection.copy(
                        isConnected = false,
                        errorMessage = "Endereço inválido. Use http://, https:// ou um convite QR do TermAI.",
                    )
                )
            }
            return
        }
        if (token.isEmpty()) {
            _uiState.update {
                it.copy(
                    connection = it.connection.copy(
                        isConnected = false,
                        errorMessage = if (isRelayCodeEndpoint) {
                            "Informe o código de seis dígitos exibido pelo Gateway."
                        } else {
                            "Informe o token de acesso da ponte."
                        },
                    )
                )
            }
            return
        }
        if ((isRelayCodeEndpoint || isRelayInvite) && !TermaiApi.isPairingCode(token)) {
            _uiState.update {
                it.copy(
                    connection = it.connection.copy(
                        isConnected = false,
                        errorMessage = "O código do relay deve conter exatamente seis dígitos.",
                    )
                )
            }
            return
        }

        // A previously validated Gateway must not authenticate a newly persisted URL/token.
        // Commit the invalidation before starting any network work so process recreation
        // after a failed probe returns to the connection screen.
        if (!connectionValidation.invalidateBeforeAttempt()) {
            _uiState.update {
                it.copy(
                    connection = it.connection.copy(
                        isTesting = false,
                        isConnected = false,
                        errorMessage = "Não foi possível atualizar o estado da conexão. Tente novamente.",
                    )
                )
            }
            return
        }

        val modeLabel = when { isRelayInvite -> "relay_qr"; isRelayCodeEndpoint -> "relay_code"; TermaiApi.isPairingCode(token) -> "pair_direto"; else -> "token" }
        AppDiagnostics.log("conectando modo=$modeLabel")
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    connection = it.connection.copy(
                        serverUrl = url,
                        accessToken = token,
                        isTesting = true,
                        errorMessage = null,
                    )
                )
            }
            when (val attempt = connectionCoordinator.connect(url, token) { effectiveUrl, effectiveToken ->
                _uiState.update {
                    it.copy(
                        connection = it.connection.copy(
                            serverUrl = effectiveUrl,
                            accessToken = effectiveToken,
                            isTesting = true,
                            isConnected = false,
                            errorMessage = null,
                        )
                    )
                }
            }) {
                is ConnectionAttempt.Failed -> {
                    AppDiagnostics.log("conexao falhou: ${attempt.message}")
                    _uiState.update {
                        it.copy(
                            connection = it.connection.copy(
                                serverUrl = attempt.serverUrl,
                                accessToken = attempt.accessToken,
                                isTesting = false,
                                isConnected = false,
                                errorMessage = attempt.message,
                            )
                        )
                    }
                    return@launch
                }
                is ConnectionAttempt.Connected -> {
                    AppDiagnostics.log("conexao concluida (${attempt.health.latencyMs}ms)")
                    val effectiveUrl = attempt.serverUrl
                    val effectiveToken = attempt.accessToken
                    val health = attempt.health
                    prefs.serverUrl = effectiveUrl
                    if (effectiveUrl != "relay://saved") secureTokens.clearRelayInvite()
                    if (!connectionValidation.markValidated()) {
                        _uiState.update {
                            it.copy(
                                connection = it.connection.copy(
                                    serverUrl = effectiveUrl,
                                    accessToken = effectiveToken,
                                    isTesting = false,
                                    isConnected = false,
                                    errorMessage = "Conexão validada, mas não foi possível salvar o estado. Tente testar novamente.",
                                )
                            )
                        }
                        return@launch
                    }
                    prefs.bridgeVersion = health.termaiVersion
                    prefs.lastLatencyMs = health.latencyMs

                    _uiState.update { it.connectedToGateway(effectiveUrl, effectiveToken, health) }
                    refreshSessions()
                    loadModels()
                }
            }
        }
    }

    fun openConnectionEditor() {
        _uiState.update { it.copy(route = AppRoute.Connection(fromSettings = true)) }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update {
            it.copy(
                selectedTab = tab,
                route = AppRoute.MainShell,
            )
        }
        if (tab == MainTab.MODELS && _uiState.value.models.isEmpty()) {
            loadModels()
        }
    }

    fun openSession(sessionId: String) {
        val cachedMessages = runCatching { cacheDb.loadMessages(sessionId) }.getOrDefault(emptyList())
        _uiState.update { state ->
            state.copy(
                route = AppRoute.MainShell,
                selectedTab = MainTab.CHAT,
                activeSessionId = sessionId,
                chatDraft = "",
                sessions = state.sessions.map { s ->
                    if (s.id == sessionId && s.messages.isEmpty() && cachedMessages.isNotEmpty()) {
                        s.copy(messages = cachedMessages)
                    } else {
                        s
                    }
                },
            )
        }
        fetchMessages(sessionId)
    }

    fun startNewDraftChat() {
        val current = _uiState.value
        if (current.activeSessionId == null && current.selectedTab == MainTab.CHAT) {
            // Já está em um chat vazio — não altera nada e não cria sessão
            return
        }
        _uiState.update {
            it.copy(
                route = AppRoute.MainShell,
                selectedTab = MainTab.CHAT,
                activeSessionId = null,
                chatDraft = "",
            )
        }
    }

    fun setSessionSortOrder(order: SessionSortOrder) {
        _uiState.update { it.copy(sessionSortOrder = order) }
    }

    fun sendDraftMessage() {
        val text = _uiState.value.chatDraft.trim()
        if (text.isEmpty()) return
        val existingId = _uiState.value.activeSessionId
        if (existingId != null && !existingId.startsWith("local_")) {
            sendMessage(existingId)
            return
        }
        if (_uiState.value.isCreatingSession) return
        val conn = _uiState.value.connection
        val now = currentTimeLabel()
        val localSessionId = existingId ?: "local_${UUID.randomUUID().toString().take(8)}"
        val userMsgId = "u_${UUID.randomUUID().toString().take(8)}"
        val title = text.take(30).let { if (text.length > 30) "$it…" else it }
        val optimisticMsg = ChatItem.UserMessage(
            id = userMsgId,
            text = text,
            timestamp = now,
            sendState = MessageSendState.SENDING,
        )
        // Exibe imediatamente a sessão local e a mensagem do usuário — nunca some da tela
        _uiState.update { state ->
            val exists = state.sessions.any { it.id == localSessionId }
            val updatedSessions = if (exists) {
                state.sessions.map { s ->
                    if (s.id == localSessionId) {
                        s.copy(
                            preview = text,
                            timestampLabel = now,
                            status = SessionStatus.GENERATING,
                            thinkingStartedAtMs = System.currentTimeMillis(),
                            messages = s.messages + optimisticMsg,
                        )
                    } else s
                }
            } else {
                listOf(
                    ChatSession(
                        id = localSessionId,
                        title = title,
                        preview = text,
                        timestampLabel = now,
                        status = SessionStatus.GENERATING,
                        thinkingStartedAtMs = System.currentTimeMillis(),
                        messages = listOf(optimisticMsg),
                    ),
                ) + state.sessions
            }
            state.copy(
                isCreatingSession = true,
                chatDraft = "",
                route = AppRoute.MainShell,
                selectedTab = MainTab.CHAT,
                activeSessionId = localSessionId,
                sessions = updatedSessions,
                isOffline = false,
                offlineBannerMessage = null,
            )
        }
        viewModelScope.launch {
            when (val res = api.createSession(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> {
                    val newId = res.data
                    _uiState.update { state ->
                        val swapped = SessionStateReducer.swapSessionIdPreservingMessages(
                            sessions = state.sessions,
                            oldId = localSessionId,
                            newId = newId,
                        )
                        runCatching { cacheDb.saveSessions(swapped) }
                        state.copy(
                            isCreatingSession = false,
                            sessions = swapped,
                            activeSessionId = if (state.activeSessionId == localSessionId) newId else state.activeSessionId,
                            isOffline = false,
                            offlineBannerMessage = null,
                        )
                    }
                    sendMessageInternal(sessionId = newId, text = text, retryMessageId = userMsgId)
                }
                is TermaiApi.Result.Error -> {
                    // Mantém a mensagem visível com erro e opção de tentar novamente
                    _uiState.update { state ->
                        state.copy(
                            isCreatingSession = false,
                            sessions = state.sessions.map { s ->
                                if (s.id == localSessionId) {
                                    s.copy(
                                        status = SessionStatus.IDLE,
                                        thinkingPhase = "",
                    activeActivityLabel = "",
                                        thinkingStartedAtMs = 0L,
                                        messages = s.messages.map { item ->
                                            if (item.id == userMsgId && item is ChatItem.UserMessage) {
                                                item.copy(
                                                    sendState = MessageSendState.FAILED,
                                                    errorMessage = res.message,
                                                )
                                            } else item
                                        },
                                    )
                                } else s
                            },
                            isOffline = res.isNetworkError,
                            offlineBannerMessage = if (res.isNetworkError) res.message else null,
                        )
                    }
                }
            }
        }
    }

    fun navigateBack() {
        _uiState.update { state ->
            when (val r = state.route) {
                is AppRoute.Chat -> state.copy(
                    route = AppRoute.MainShell,
                    selectedTab = MainTab.CHAT,
                    activeSessionId = r.sessionId,
                    chatDraft = "",
                )
                is AppRoute.Connection -> if (r.fromSettings) {
                    state.copy(route = AppRoute.MainShell, selectedTab = MainTab.SETTINGS)
                } else {
                    state
                }
                AppRoute.MainShell -> if (state.selectedTab != MainTab.CHAT) {
                    state.copy(selectedTab = MainTab.CHAT)
                } else {
                    state
                }
            }
        }
    }

    fun refreshSessions() {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        if (_uiState.value.isRefreshingSessions) return

        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingSessions = true) }
            when (val res = api.getSessions(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> {
                    val existingMap = _uiState.value.sessions.associateBy { it.id }
                    val remoteIds = res.data.map { it.id }.toSet()
                    val activeId = _uiState.value.activeSessionId
                    val mergedRemote = res.data.map { remote ->
                        val local = existingMap[remote.id]
                        if (local != null) {
                            remote.copy(
                                status = if (local.status == SessionStatus.GENERATING ||
                                    local.status == SessionStatus.WAITING_APPROVAL
                                ) local.status else remote.status,
                                thinkingPhase = if (local.status == SessionStatus.GENERATING) local.thinkingPhase else remote.thinkingPhase,
                                thinkingStartedAtMs = if (local.status == SessionStatus.GENERATING) local.thinkingStartedAtMs else remote.thinkingStartedAtMs,
                                messages = if (local.messages.isNotEmpty()) local.messages else remote.messages,
                            )
                        } else {
                            remote
                        }
                    }
                    // Nunca remove sessões locais recém-criadas, ativas ou gerando resposta
                    val preservedLocalOnly = _uiState.value.sessions.filter { local ->
                        local.id !in remoteIds && (
                            local.id == activeId ||
                                local.status == SessionStatus.GENERATING ||
                                local.status == SessionStatus.WAITING_APPROVAL ||
                                local.messages.isNotEmpty()
                            )
                    }
                    val merged = preservedLocalOnly + mergedRemote
                    runCatching { cacheDb.saveSessions(merged) }
                    val cacheBytes = runCatching { cacheDb.getCacheSizeBytes() }.getOrDefault(0L)
                    _uiState.update {
                        it.copy(
                            sessions = merged,
                            isRefreshingSessions = false,
                            isOffline = false,
                            offlineBannerMessage = null,
                            lastSyncTime = currentTimeLabel(),
                            connection = it.connection.copy(isConnected = true),
                            settings = it.settings.copy(cacheSizeBytes = cacheBytes),
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isRefreshingSessions = false,
                            isOffline = res.isNetworkError,
                            offlineBannerMessage = if (res.isNetworkError) {
                                "Sem conexão · Exibindo cache local"
                            } else {
                                res.message
                            },
                            connection = it.connection.copy(isConnected = !res.isNetworkError),
                        )
                    }
                }
            }
        }
    }

    private fun fetchMessages(sessionId: String) {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMessages = true) }
            val fetchedActivities = (api.getActivities(conn.serverUrl, conn.accessToken, sessionId) as? TermaiApi.Result.Success)?.data
            when (val res = api.getMessages(conn.serverUrl, conn.accessToken, sessionId)) {
                is TermaiApi.Result.Success -> {
                    val messages = res.data
                    runCatching { cacheDb.saveMessages(sessionId, messages) }
                    val cacheBytes = runCatching { cacheDb.getCacheSizeBytes() }.getOrDefault(0L)
                    _uiState.update { state ->
                        val hasPendingApproval = messages.any {
                            it is ChatItem.ApprovalRequest && it.status == ApprovalStatus.PENDING
                        }
                        state.copy(
                            isLoadingMessages = false,
                            isOffline = false,
                            offlineBannerMessage = null,
                            settings = state.settings.copy(cacheSizeBytes = cacheBytes),
                            sessions = state.sessions.map { s ->
                                if (s.id == sessionId) {
                                    val mergedMessages = SessionStateReducer.mergeRemoteMessagesPreservingUser(
                                        remoteMessages = messages,
                                        localMessages = s.messages,
                                        sessionIsGenerating = s.status == SessionStatus.GENERATING,
                                    )
                                    s.copy(
                                        messages = mergedMessages,
                                        status = if (hasPendingApproval) {
                                            SessionStatus.WAITING_APPROVAL
                                        } else if (s.status == SessionStatus.GENERATING) {
                                            SessionStatus.GENERATING
                                        } else {
                                            SessionStatus.IDLE
                                        },
                                    )
                                } else {
                                    s
                                }
                            },
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoadingMessages = false,
                            isOffline = res.isNetworkError,
                            offlineBannerMessage = if (res.isNetworkError) {
                                "Sem conexão · Exibindo cache local"
                            } else {
                                res.message
                            },
                        )
                    }
                }
            }
        }
    }

    fun createNewConversation() {
        val conn = _uiState.value.connection
        if (_uiState.value.isCreatingSession) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCreatingSession = true) }
            when (val res = api.createSession(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> {
                    val newSession = ChatSession(
                        id = res.data,
                        title = "Nova conversa",
                        preview = "",
                        timestampLabel = currentTimeLabel(),
                        status = SessionStatus.ACTIVE,
                        messages = emptyList(),
                    )
                    val updatedList = listOf(newSession) + _uiState.value.sessions
                    runCatching { cacheDb.saveSessions(updatedList) }
                    _uiState.update {
                        it.copy(
                            isCreatingSession = false,
                            sessions = updatedList,
                            route = AppRoute.Chat(newSession.id),
                            chatDraft = "",
                            isOffline = false,
                            offlineBannerMessage = null,
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isCreatingSession = false,
                            isOffline = res.isNetworkError,
                            offlineBannerMessage = res.message,
                        )
                    }
                }
            }
        }
    }

    fun updateChatDraft(text: String) {
        _uiState.update { it.copy(chatDraft = text) }
    }

    fun sendMessage(sessionId: String) {
        val text = _uiState.value.chatDraft.trim()
        if (text.isEmpty()) return
        _uiState.update { it.copy(chatDraft = "") }
        sendMessageInternal(sessionId = sessionId, text = text, retryMessageId = null)
    }

    fun retryMessage(sessionId: String, messageId: String) {
        val msg = _uiState.value.sessionById(sessionId)
            ?.messages
            ?.filterIsInstance<ChatItem.UserMessage>()
            ?.firstOrNull { it.id == messageId }
            ?: return
        sendMessageInternal(sessionId = sessionId, text = msg.text, retryMessageId = messageId)
    }

    private fun createThenSend(localId: String, text: String, retryMessageId: String?) {
        val conn = _uiState.value.connection
        val messageId = retryMessageId ?: "u_${UUID.randomUUID().toString().take(8)}"

        fun markMessage(state: MessageSendState, error: String?) {
            updateSession(localId) { s ->
                val current = ChatItem.UserMessage(
                    id = messageId,
                    text = text,
                    timestamp = currentTimeLabel(),
                    sendState = state,
                    errorMessage = error,
                )
                val exists = s.messages.any { it.id == messageId }
                s.copy(
                    messages = if (exists) {
                        s.messages.map { item ->
                            if (item.id == messageId && item is ChatItem.UserMessage) {
                                item.copy(sendState = state, errorMessage = error)
                            } else item
                        }
                    } else {
                        s.messages + current
                    },
                )
            }
        }

        if (_uiState.value.isCreatingSession) return
        _uiState.update { it.copy(isCreatingSession = true) }
        markMessage(MessageSendState.SENDING, null)
        viewModelScope.launch {
            when (val res = api.createSession(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> {
                    val newId = res.data
                    _uiState.update { state ->
                        state.copy(
                            isCreatingSession = false,
                            sessions = SessionStateReducer.swapSessionIdPreservingMessages(
                                sessions = state.sessions,
                                oldId = localId,
                                newId = newId,
                            ),
                            activeSessionId = if (state.activeSessionId == localId) newId else state.activeSessionId,
                        )
                    }
                    sendMessageInternal(sessionId = newId, text = text, retryMessageId = messageId)
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update { it.copy(isCreatingSession = false) }
                    markMessage(MessageSendState.FAILED, res.message)
                }
            }
        }
    }

    private fun sendMessageInternal(sessionId: String, text: String, retryMessageId: String?) {
        // Conversa que só existe no celular (criação falhou): cria no servidor antes de enviar
        if (sessionId.startsWith("local_")) {
            createThenSend(sessionId, text, retryMessageId)
            return
        }
        val conn = _uiState.value.connection
        val now = currentTimeLabel()
        val userMsgId = retryMessageId ?: "u_${UUID.randomUUID().toString().take(8)}"
        val assistantMsgId = "a_${UUID.randomUUID().toString().take(8)}"

        cancelSessionStream(sessionId)

        // Otimista: exibe imediatamente com estado "enviando" (e recria sessão local se ausente)
        _uiState.update { state ->
            var found = false
            val updatedSessions = state.sessions.map { s ->
                if (s.id != sessionId) {
                    s
                } else {
                    found = true
                    val newTitle = if (s.title == "Nova conversa") {
                        text.take(30).let { if (text.length > 30) "$it…" else it }
                    } else {
                        s.title
                    }
                    val newMessages = if (retryMessageId != null) {
                        s.messages.map { item ->
                            if (item.id == retryMessageId && item is ChatItem.UserMessage) {
                                item.copy(sendState = MessageSendState.SENDING, errorMessage = null)
                            } else {
                                item
                            }
                        }
                    } else {
                        s.messages + ChatItem.UserMessage(
                            id = userMsgId,
                            text = text,
                            timestamp = now,
                            sendState = MessageSendState.SENDING,
                        )
                    }
                    s.copy(
                        title = newTitle,
                        preview = text,
                        timestampLabel = now,
                        status = SessionStatus.GENERATING,
                        thinkingPhase = "Injetando memória",
                        thinkingStartedAtMs = System.currentTimeMillis(),
                        messages = newMessages,
                    )
                }
            }
            val finalSessions = if (found) {
                updatedSessions
            } else {
                listOf(
                    ChatSession(
                        id = sessionId,
                        title = text.take(30).let { if (text.length > 30) "$it…" else it },
                        preview = text,
                        timestampLabel = now,
                        status = SessionStatus.GENERATING,
                        thinkingPhase = "Injetando memória",
                        thinkingStartedAtMs = System.currentTimeMillis(),
                        messages = listOf(
                            ChatItem.UserMessage(
                                id = userMsgId,
                                text = text,
                                timestamp = now,
                                sendState = MessageSendState.SENDING,
                            ),
                        ),
                    ),
                ) + updatedSessions
            }
            state.copy(
                sessions = finalSessions,
                isOffline = false,
                offlineBannerMessage = null,
            )
        }

        val job = viewModelScope.launch(Dispatchers.IO) {
            var assistantCreated = false
            var phaseReceivedFromServer = false
            val textBuffer = StringBuilder()
            val phaseJob = launch {
                delay(700L)
                if (!phaseReceivedFromServer && !assistantCreated) {
                    updateSession(sessionId) { s ->
                        val acked = s.messages.map { item ->
                            if (item.id == userMsgId && item is ChatItem.UserMessage && item.sendState == MessageSendState.SENDING) {
                                item.copy(sendState = MessageSendState.SENT, errorMessage = null)
                            } else {
                                item
                            }
                        }
                        if (s.status == SessionStatus.GENERATING) s.copy(thinkingPhase = "Requisitando", messages = acked) else s.copy(messages = acked)
                    }
                }
                delay(900L)
                if (!phaseReceivedFromServer && !assistantCreated) {
                    updateSession(sessionId) { s ->
                        val acked = s.messages.map { item ->
                            if (item.id == userMsgId && item is ChatItem.UserMessage && item.sendState == MessageSendState.SENDING) {
                                item.copy(sendState = MessageSendState.SENT, errorMessage = null)
                            } else {
                                item
                            }
                        }
                        if (s.status == SessionStatus.GENERATING) s.copy(thinkingPhase = "Pensando", messages = acked) else s.copy(messages = acked)
                    }
                }
            }

            val call = api.streamMessage(
                baseUrl = conn.serverUrl,
                token = conn.accessToken,
                sessionId = sessionId,
                content = text,
            ) { event ->
                when (event) {
                    is TermaiApi.StreamEvent.Status -> {
                        phaseReceivedFromServer = true
                        phaseJob.cancel()
                        updateSession(sessionId) { s ->
                            val acked = s.messages.map { item ->
                                if (item.id == userMsgId && item is ChatItem.UserMessage && item.sendState == MessageSendState.SENDING) {
                                    item.copy(sendState = MessageSendState.SENT, errorMessage = null)
                                } else {
                                    item
                                }
                            }
                            if (s.status == SessionStatus.GENERATING) {
                                s.copy(thinkingPhase = event.phase, messages = acked)
                            } else {
                                s.copy(messages = acked)
                            }
                        }
                    }

                    is TermaiApi.StreamEvent.Token -> {
                        textBuffer.append(event.text)
                        val snapshot = textBuffer.toString()
                        if (!assistantCreated) {
                            assistantCreated = true
                            phaseJob.cancel()
                            updateSession(sessionId) { s ->
                                val acked = s.messages.map { item ->
                                    if (item.id == userMsgId && item is ChatItem.UserMessage) {
                                        item.copy(sendState = MessageSendState.SENT, errorMessage = null)
                                    } else {
                                        item
                                    }
                                }
                                s.copy(
                                    preview = snapshot.take(120),
                                    thinkingPhase = "",
                    activeActivityLabel = "",
                                    messages = acked + ChatItem.AssistantMessage(
                                        id = assistantMsgId,
                                        text = snapshot,
                                        timestamp = currentTimeLabel(),
                                        isStreaming = true,
                                    ),
                                )
                            }
                        } else {
                            updateSession(sessionId) { s ->
                                s.copy(
                                    preview = snapshot.take(120),
                                    messages = s.messages.map { item ->
                                        if (item.id == assistantMsgId && item is ChatItem.AssistantMessage) {
                                            item.copy(text = snapshot, isStreaming = true)
                                        } else {
                                            item
                                        }
                                    },
                                )
                            }
                        }
                    }

                    is TermaiApi.StreamEvent.Tool -> {
                        phaseReceivedFromServer = true
                        phaseJob.cancel()
                        val stepLabel = event.activity.ifBlank {
                            if (event.detail.isNotBlank()) "${event.name} ${event.detail}" else event.name
                        }
                        val stepStatus = when {
                            event.status.isNotBlank() -> TermaiApi.parseActivityStatus(event.status)
                            event.isSuccess == true -> ActivityStatus.SUCCEEDED
                            event.isSuccess == false -> ActivityStatus.FAILED
                            else -> ActivityStatus.RUNNING
                        }
                        val callId = event.toolCallId.ifBlank { "${event.name}_${stepLabel.hashCode()}" }
                        val step = ActivityStep(
                            toolCallId = callId,
                            tool = event.name,
                            activity = event.activity,
                            detail = event.detail,
                            output = event.output,
                            status = stepStatus,
                            elapsedMs = event.elapsedMs,
                        )
                        updateSession(sessionId) { s ->
                            val acked = s.messages.map { item ->
                                if (item.id == userMsgId && item is ChatItem.UserMessage) {
                                    item.copy(sendState = MessageSendState.SENT, errorMessage = null)
                                } else {
                                    item
                                }
                            }
                            val turnKey = "turn_$userMsgId"
                            val existingIdx = s.activities.indexOfFirst { it.runId == turnKey }
                            val updatedTasks = if (existingIdx >= 0) {
                                s.activities.mapIndexed { idx, task ->
                                    if (idx != existingIdx) task else {
                                        val stepIdx = task.steps.indexOfFirst { it.toolCallId == callId }
                                        val nextSteps = if (stepIdx >= 0) {
                                            task.steps.mapIndexed { si, old -> if (si == stepIdx) step else old }
                                        } else {
                                            task.steps + step
                                        }
                                        val taskStatus = when {
                                            nextSteps.any { it.status == ActivityStatus.RUNNING } -> ActivityStatus.RUNNING
                                            nextSteps.any { it.status != ActivityStatus.SUCCEEDED } -> ActivityStatus.FAILED
                                            else -> ActivityStatus.SUCCEEDED
                                        }
                                        task.copy(
                                            taskTitle = task.taskTitle.ifBlank { event.taskTitle },
                                            status = taskStatus,
                                            steps = nextSteps,
                                        )
                                    }
                                }
                            } else {
                                s.activities + ActivityTask(
                                    runId = turnKey,
                                    taskTitle = event.taskTitle,
                                    status = stepStatus,
                                    steps = listOf(step),
                                )
                            }
                            s.copy(
                                thinkingPhase = stepLabel,
                                activeActivityLabel = stepLabel,
                                activities = updatedTasks,
                                messages = acked,
                            )
                        }
                    }

                    is TermaiApi.StreamEvent.Approval -> {
                        val approval = ChatItem.ApprovalRequest(
                            id = event.id,
                            description = event.description,
                            command = event.command,
                            status = ApprovalStatus.PENDING,
                        )
                        updateSession(sessionId) { s ->
                            val acked = s.messages.map { item ->
                                if (item.id == userMsgId && item is ChatItem.UserMessage) {
                                    item.copy(sendState = MessageSendState.SENT, errorMessage = null)
                                } else {
                                    item
                                }
                            }
                            s.copy(
                                status = SessionStatus.WAITING_APPROVAL,
                                preview = "Aguardando aprovação",
                                messages = acked + approval,
                            )
                        }
                    }

                    TermaiApi.StreamEvent.Done -> {
                        phaseJob.cancel()
                        finalizeSessionStream(sessionId, userMsgId, assistantMsgId)
                    }

                    is TermaiApi.StreamEvent.Error -> {
                        phaseJob.cancel()
                        updateSession(sessionId) { s ->
                            val hasPendingApproval = s.messages.any {
                                it is ChatItem.ApprovalRequest && it.status == ApprovalStatus.PENDING
                            }
                            val updatedMessages = s.messages.map { item ->
                                when {
                                    item.id == userMsgId && item is ChatItem.UserMessage && !assistantCreated -> {
                                        item.copy(
                                            sendState = MessageSendState.FAILED,
                                            errorMessage = event.message,
                                        )
                                    }
                                    item.id == assistantMsgId && item is ChatItem.AssistantMessage -> {
                                        item.copy(isStreaming = false)
                                    }
                                    else -> item
                                }
                            }
                            s.copy(
                                status = if (hasPendingApproval) SessionStatus.WAITING_APPROVAL else SessionStatus.IDLE,
                                thinkingPhase = "",
                    activeActivityLabel = "",
                                thinkingStartedAtMs = 0L,
                                messages = updatedMessages,
                            )
                        }
                        _uiState.update {
                            if (event.isNetworkError) {
                                it.copy(
                                    isOffline = true,
                                    offlineBannerMessage = event.message,
                                )
                            } else {
                                it.copy(
                                    isOffline = false,
                                    offlineBannerMessage = null,
                                )
                            }
                        }
                    }
                }
            }
            phaseJob.cancel()
            if (call != null) {
                activeCalls[sessionId] = call
            }
            activeCalls.remove(sessionId)
            streamingJobs.remove(sessionId)
        }
        streamingJobs[sessionId] = job
    }

    private fun finalizeSessionStream(sessionId: String, userMsgId: String, assistantMsgId: String) {
        var sessionTitle = ""
        var cleanedSnapshot: List<ChatItem> = emptyList()
        updateSession(sessionId) { s ->
            sessionTitle = s.title
            val hasPendingApproval = s.messages.any {
                it is ChatItem.ApprovalRequest && it.status == ApprovalStatus.PENDING
            }
            val cleaned = s.messages.map { item ->
                when {
                    item.id == userMsgId && item is ChatItem.UserMessage && item.sendState == MessageSendState.SENDING -> {
                        item.copy(sendState = MessageSendState.SENT)
                    }
                    item.id == assistantMsgId && item is ChatItem.AssistantMessage -> {
                        item.copy(isStreaming = false)
                    }
                    else -> item
                }
            }
            cleanedSnapshot = cleaned
            s.copy(
                status = if (hasPendingApproval) SessionStatus.WAITING_APPROVAL else SessionStatus.IDLE,
                thinkingPhase = "",
                    activeActivityLabel = "",
                thinkingStartedAtMs = 0L,
                timestampLabel = currentTimeLabel(),
                messages = cleaned,
            )
        }
        _uiState.update {
            it.copy(
                isOffline = false,
                offlineBannerMessage = null,
            )
        }
        // Persiste em background sem travar a exibição imediata da resposta final
        viewModelScope.launch(Dispatchers.IO) {
            if (cleanedSnapshot.isNotEmpty()) {
                runCatching { cacheDb.saveMessages(sessionId, cleanedSnapshot) }
            }
            val cacheBytes = runCatching { cacheDb.getCacheSizeBytes() }.getOrDefault(0L)
            _uiState.update { it.copy(settings = it.settings.copy(cacheSizeBytes = cacheBytes)) }
        }
        if (!isAppInForeground && _uiState.value.settings.notificationsEnabled && sessionTitle.isNotBlank()) {
            TermaiNotifications.showReplyFinished(getApplication(), sessionTitle)
        }
    }

    fun stopGeneration(sessionId: String) {
        val conn = _uiState.value.connection
        cancelSessionStream(sessionId)
        updateSession(sessionId) { s ->
            val hasPendingApproval = s.messages.any {
                it is ChatItem.ApprovalRequest && it.status == ApprovalStatus.PENDING
            }
            s.copy(
                status = if (hasPendingApproval) SessionStatus.WAITING_APPROVAL else SessionStatus.STOPPED,
                messages = s.messages.map { item ->
                    if (item is ChatItem.AssistantMessage && item.isStreaming) {
                        item.copy(isStreaming = false)
                    } else {
                        item
                    }
                },
            )
        }
        viewModelScope.launch {
            api.stopGeneration(conn.serverUrl, conn.accessToken, sessionId)
        }
    }

    fun resolveApproval(sessionId: String, approvalId: String, approved: Boolean) {
        val conn = _uiState.value.connection
        updateApproval(sessionId, approvalId) {
            it.copy(status = ApprovalStatus.SUBMITTING, errorMessage = null)
        }
        viewModelScope.launch {
            when (val res = api.sendApproval(conn.serverUrl, conn.accessToken, approvalId, approved)) {
                is TermaiApi.Result.Success -> {
                    val newStatus = if (approved) ApprovalStatus.APPROVED else ApprovalStatus.REJECTED
                    val preview = if (approved) "Ação aprovada" else "Ação recusada"
                    updateSession(sessionId) { s ->
                        val updated = s.messages.map { item ->
                            if (item.id == approvalId && item is ChatItem.ApprovalRequest) {
                                item.copy(status = newStatus, errorMessage = null)
                            } else {
                                item
                            }
                        }
                        runCatching { cacheDb.saveMessages(sessionId, updated) }
                        val stillPending = updated.any {
                            it is ChatItem.ApprovalRequest && it.status == ApprovalStatus.PENDING
                        }
                        s.copy(
                            status = when {
                                stillPending -> SessionStatus.WAITING_APPROVAL
                                approved -> SessionStatus.GENERATING
                                else -> SessionStatus.IDLE
                            },
                            preview = preview,
                            messages = updated,
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    updateApproval(sessionId, approvalId) {
                        it.copy(status = ApprovalStatus.ERROR, errorMessage = res.message)
                    }
                    if (!res.isNetworkError && (res.httpCode == 404 || res.httpCode == 409)) {
                        // Sincroniza estado real da conversa quando a aprovação expirou ou já foi decidida
                        openSession(sessionId)
                    }
                }
            }
        }
    }

    fun loadModels() {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        if (_uiState.value.isLoadingModels) return

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingModels = true, modelsError = null) }
            when (val res = api.getModels(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> {
                    runCatching { cacheDb.saveModels(res.data) }
                    val cacheBytes = runCatching { cacheDb.getCacheSizeBytes() }.getOrDefault(0L)
                    _uiState.update {
                        it.copy(
                            models = res.data,
                            isLoadingModels = false,
                            modelsError = null,
                            isOffline = false,
                            offlineBannerMessage = null,
                            settings = it.settings.copy(cacheSizeBytes = cacheBytes),
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoadingModels = false,
                            modelsError = res.message,
                            isOffline = res.isNetworkError,
                        )
                    }
                }
            }
        }
    }

    fun selectModel(model: AiModel) {
        val conn = _uiState.value.connection
        if (model.isPrimary) return

        viewModelScope.launch {
            when (val res = api.setPrimaryModel(conn.serverUrl, conn.accessToken, model.providerGroup, model.id)) {
                is TermaiApi.Result.Success -> {
                    val updated = _uiState.value.models.map { item ->
                        item.copy(isPrimary = item.id == model.id && item.providerGroup == model.providerGroup)
                    }
                    runCatching { cacheDb.saveModels(updated) }
                    _uiState.update {
                        it.copy(models = updated, modelsError = null, isOffline = false)
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update { it.copy(modelsError = res.message) }
                }
            }
        }
    }

    fun toggleDarkTheme(isDark: Boolean) {
        prefs.isDarkTheme = isDark
        _uiState.update { it.copy(settings = it.settings.copy(isDarkTheme = isDark)) }
    }

    fun selectFontSize(option: FontSizeOption) {
        prefs.fontSize = option
        _uiState.update { it.copy(settings = it.settings.copy(fontSize = option)) }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        prefs.notificationsEnabled = enabled
        _uiState.update { it.copy(settings = it.settings.copy(notificationsEnabled = enabled)) }
    }

    fun testConnectionFromSettings() {
        val conn = _uiState.value.connection
        if (_uiState.value.settings.isTestingConnection) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(settings = it.settings.copy(isTestingConnection = true, testStatusMessage = "Testando..."))
            }
            when (val res = api.health(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> {
                    prefs.lastLatencyMs = res.data.latencyMs
                    prefs.bridgeVersion = res.data.termaiVersion
                    _uiState.update {
                        it.copy(
                            connection = it.connection.copy(
                                isConnected = true,
                                latencyMs = res.data.latencyMs,
                                termaiVersion = res.data.termaiVersion,
                            ),
                            settings = it.settings.copy(
                                isTestingConnection = false,
                                lastTestLatencyMs = res.data.latencyMs,
                                testStatusMessage = "Conectado · ${res.data.latencyMs} ms",
                            ),
                            isOffline = false,
                            offlineBannerMessage = null,
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(
                            connection = it.connection.copy(isConnected = false),
                            settings = it.settings.copy(
                                isTestingConnection = false,
                                testStatusMessage = res.message,
                            ),
                            isOffline = res.isNetworkError,
                        )
                    }
                }
            }
        }
    }

    fun loadRemoteConfig() {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        if (_uiState.value.remoteConfig.isLoading) return
        _uiState.update {
            it.copy(remoteConfig = it.remoteConfig.copy(isLoading = true, errorMessage = null))
        }
        viewModelScope.launch {
            when (val res = api.getConfig(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> _uiState.update {
                    it.copy(
                        remoteConfig = it.remoteConfig.copy(
                            config = res.data,
                            isLoading = false,
                            errorMessage = null,
                        ),
                    )
                }
                is TermaiApi.Result.Error -> _uiState.update {
                    it.copy(
                        remoteConfig = it.remoteConfig.copy(
                            isLoading = false,
                            errorMessage = res.message,
                        ),
                    )
                }
            }
        }
    }

    fun updateRemoteConfig(payload: JSONObject, successMessage: String = "Salvo no TermAI da VPS") {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        _uiState.update {
            it.copy(
                remoteConfig = it.remoteConfig.copy(
                    isSaving = true,
                    errorMessage = null,
                    feedbackMessage = null,
                ),
            )
        }
        viewModelScope.launch {
            when (val res = api.updateConfig(conn.serverUrl, conn.accessToken, payload)) {
                is TermaiApi.Result.Success -> _uiState.update {
                    it.copy(
                        remoteConfig = it.remoteConfig.copy(
                            config = res.data,
                            isSaving = false,
                            errorMessage = null,
                            feedbackMessage = successMessage,
                        ),
                    )
                }
                is TermaiApi.Result.Error -> _uiState.update {
                    it.copy(
                        remoteConfig = it.remoteConfig.copy(
                            isSaving = false,
                            errorMessage = res.message,
                            feedbackMessage = null,
                        ),
                    )
                }
            }
        }
    }

    fun loadAgents() {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        _uiState.update { it.copy(agents = it.agents.copy(isLoading = true, errorMessage = null, feedbackMessage = null)) }
        viewModelScope.launch {
            when (val res = api.getAgents(conn.serverUrl, conn.accessToken)) {
                is TermaiApi.Result.Success -> {
                    val list = res.data
                    val selId = _uiState.value.agents.selectedAgentId.takeIf { id -> list.any { it.id == id } }
                        ?: list.firstOrNull()?.id ?: "main"
                    _uiState.update {
                        it.copy(agents = it.agents.copy(isLoading = false, agents = list, selectedAgentId = selId))
                    }
                    loadAgentFile(selId, _uiState.value.agents.selectedFile)
                    loadAgentAvatar(selId)
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(agents = it.agents.copy(isLoading = false, errorMessage = res.message))
                    }
                }
            }
        }
    }

    fun selectAgent(agentId: String) {
        _uiState.update { it.copy(agents = it.agents.copy(selectedAgentId = agentId, conflict = null, feedbackMessage = null, errorMessage = null)) }
        loadAgentFile(agentId, _uiState.value.agents.selectedFile)
        loadAgentAvatar(agentId)
    }

    fun selectAgentFile(file: String) {
        _uiState.update { it.copy(agents = it.agents.copy(selectedFile = file, conflict = null, feedbackMessage = null, errorMessage = null)) }
        loadAgentFile(_uiState.value.agents.selectedAgentId, file)
    }

    private fun loadAgentFile(agentId: String, file: String) {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        _uiState.update { it.copy(agents = it.agents.copy(isLoading = true, errorMessage = null)) }
        viewModelScope.launch {
            when (val res = api.getAgentFile(conn.serverUrl, conn.accessToken, agentId, file)) {
                is TermaiApi.Result.Success -> {
                    _uiState.update {
                        it.copy(
                            agents = it.agents.copy(
                                isLoading = false,
                                content = res.data.content,
                                revision = res.data.revision,
                                conflict = null,
                            )
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update { it.copy(agents = it.agents.copy(isLoading = false, errorMessage = res.message)) }
                }
            }
        }
    }

    fun saveAgentFile(content: String, revision: String) {
        val conn = _uiState.value.connection
        val st = _uiState.value.agents
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        _uiState.update { it.copy(agents = it.agents.copy(isSaving = true, errorMessage = null, feedbackMessage = null)) }
        viewModelScope.launch {
            when (val res = api.saveAgentFile(conn.serverUrl, conn.accessToken, st.selectedAgentId, st.selectedFile, content, revision)) {
                is TermaiApi.Result.Success -> {
                    when (val out = res.data) {
                        is AgentSaveOutcome.Saved -> {
                            _uiState.update {
                                it.copy(
                                    agents = it.agents.copy(
                                        isSaving = false,
                                        content = out.data.content,
                                        revision = out.data.revision,
                                        conflict = null,
                                        feedbackMessage = "Salvo na VPS.",
                                    )
                                )
                            }
                        }
                        is AgentSaveOutcome.Conflict -> {
                            _uiState.update {
                                it.copy(
                                    agents = it.agents.copy(
                                        isSaving = false,
                                        conflict = AgentConflictState(
                                            serverRevision = out.currentRevision,
                                            serverContent = out.currentContent,
                                            localContent = content,
                                        ),
                                        errorMessage = "Conflito detectado. Compare as versões abaixo.",
                                    )
                                )
                            }
                        }
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update { it.copy(agents = it.agents.copy(isSaving = false, errorMessage = res.message)) }
                }
            }
        }
    }

    fun resolveAgentConflictReload() {
        val c = _uiState.value.agents.conflict ?: return
        _uiState.update {
            it.copy(
                agents = it.agents.copy(
                    content = c.serverContent,
                    revision = c.serverRevision,
                    conflict = null,
                    errorMessage = null,
                    feedbackMessage = "Versão do servidor recarregada.",
                )
            )
        }
    }

    fun resolveAgentConflictOverwrite() {
        val c = _uiState.value.agents.conflict ?: return
        saveAgentFile(c.localContent, c.serverRevision)
    }


    fun loadAgentAvatar(agentId: String = _uiState.value.agents.selectedAgentId) {
        val conn = _uiState.value.connection
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        val ctx = getApplication<android.app.Application>()
        viewModelScope.launch {
            val cached = AgentAvatarCache.readCached(ctx, agentId)
            val metaRes = api.getAgentAvatar(conn.serverUrl, conn.accessToken, agentId, metaOnly = true)
            if (metaRes is TermaiApi.Result.Success) {
                val meta = metaRes.data
                if (meta.isDefault || meta.hash.isBlank()) {
                    AgentAvatarCache.clear(ctx, agentId)
                    _uiState.update { it.copy(agents = it.agents.copy(avatar = AgentAvatarUiState(isDefault = true))) }
                    return@launch
                }
                if (cached != null && cached.second == meta.hash) {
                    val file = java.io.File(ctx.cacheDir, "avatars/$agentId.${cached.first}")
                    _uiState.update {
                        it.copy(
                            agents = it.agents.copy(
                                avatar = AgentAvatarUiState(
                                    isDefault = false,
                                    ext = cached.first,
                                    mime = meta.mime,
                                    hash = cached.second,
                                    sizeBytes = cached.third.size,
                                    bytes = cached.third,
                                    localPath = file.absolutePath,
                                )
                            )
                        )
                    }
                    return@launch
                }
            }
            when (val full = api.getAgentAvatar(conn.serverUrl, conn.accessToken, agentId, metaOnly = false)) {
                is TermaiApi.Result.Success -> {
                    val data = full.data
                    if (data.isDefault || data.dataBase64.isBlank()) {
                        if (data.tooLargeForInline) {
                            _uiState.update {
                                it.copy(
                                    agents = it.agents.copy(
                                        avatar = AgentAvatarUiState(
                                            isDefault = true,
                                            tooLargeForInline = true,
                                            errorMessage = "Avatar grande demais para o relay (limite 1.4 MB).",
                                        )
                                    )
                                )
                            }
                        } else {
                            AgentAvatarCache.clear(ctx, agentId)
                            _uiState.update { it.copy(agents = it.agents.copy(avatar = AgentAvatarUiState(isDefault = true))) }
                        }
                        return@launch
                    }
                    val bytes = runCatching { Base64.decode(data.dataBase64, Base64.DEFAULT) }.getOrNull() ?: return@launch
                    val savedFile = AgentAvatarCache.write(ctx, agentId, data.ext, data.hash, bytes)
                    _uiState.update {
                        it.copy(
                            agents = it.agents.copy(
                                avatar = AgentAvatarUiState(
                                    isDefault = false,
                                    ext = data.ext,
                                    mime = data.mime,
                                    hash = data.hash,
                                    sizeBytes = bytes.size,
                                    bytes = bytes,
                                    localPath = savedFile.absolutePath,
                                )
                            )
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    // Mantém o mascote padrão sem interromper o chat
                }
            }
        }
    }

    fun uploadAgentAvatar(ext: String, bytes: ByteArray) {
        val conn = _uiState.value.connection
        val agentId = _uiState.value.agents.selectedAgentId
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        val cleanExt = normalizeAvatarExt(ext)
        val kind = avatarKindForExt(cleanExt)
        if (kind == null) {
            _uiState.update {
                it.copy(agents = it.agents.copy(avatar = it.agents.avatar.copy(errorMessage = "Formato não suportado (.$cleanExt).")))
            }
            return
        }
        val maxBytes = avatarMaxBytesForKind(kind)
        if (bytes.size > maxBytes) {
            _uiState.update {
                it.copy(agents = it.agents.copy(avatar = it.agents.avatar.copy(errorMessage = "Arquivo grande demais para $kind.")))
            }
            return
        }
        val ctx = getApplication<android.app.Application>()
        _uiState.update { it.copy(agents = it.agents.copy(avatar = it.agents.avatar.copy(isUploading = true, errorMessage = null, feedbackMessage = null))) }
        viewModelScope.launch {
            when (val res = api.uploadAgentAvatar(conn.serverUrl, conn.accessToken, agentId, cleanExt, bytes)) {
                is TermaiApi.Result.Success -> {
                    val data = res.data
                    val savedFile = AgentAvatarCache.write(ctx, agentId, data.ext, data.hash, bytes)
                    _uiState.update {
                        it.copy(
                            agents = it.agents.copy(
                                avatar = AgentAvatarUiState(
                                    isUploading = false,
                                    isDefault = false,
                                    ext = data.ext,
                                    mime = data.mime,
                                    hash = data.hash,
                                    sizeBytes = bytes.size,
                                    bytes = bytes,
                                    localPath = savedFile.absolutePath,
                                    feedbackMessage = "Avatar atualizado na VPS.",
                                )
                            )
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(agents = it.agents.copy(avatar = it.agents.avatar.copy(isUploading = false, errorMessage = res.message)))
                    }
                }
            }
        }
    }

    fun resetAgentAvatar() {
        val conn = _uiState.value.connection
        val agentId = _uiState.value.agents.selectedAgentId
        if (conn.serverUrl.isBlank() || conn.accessToken.isBlank()) return
        val ctx = getApplication<android.app.Application>()
        _uiState.update { it.copy(agents = it.agents.copy(avatar = it.agents.avatar.copy(isUploading = true, errorMessage = null, feedbackMessage = null))) }
        viewModelScope.launch {
            when (val res = api.deleteAgentAvatar(conn.serverUrl, conn.accessToken, agentId)) {
                is TermaiApi.Result.Success -> {
                    AgentAvatarCache.clear(ctx, agentId)
                    _uiState.update {
                        it.copy(
                            agents = it.agents.copy(
                                avatar = AgentAvatarUiState(
                                    isDefault = true,
                                    feedbackMessage = "Avatar voltou ao padrão.",
                                )
                            )
                        )
                    }
                }
                is TermaiApi.Result.Error -> {
                    _uiState.update {
                        it.copy(agents = it.agents.copy(avatar = it.agents.avatar.copy(isUploading = false, errorMessage = res.message)))
                    }
                }
            }
        }
    }

    fun clearAgentFeedback() {
        _uiState.update { it.copy(agents = it.agents.copy(feedbackMessage = null, errorMessage = null)) }
    }

    fun clearRemoteConfigFeedback() {
        _uiState.update {
            it.copy(remoteConfig = it.remoteConfig.copy(feedbackMessage = null, errorMessage = null))
        }
    }

    fun clearCache() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { cacheDb.clearAllCache() }
            val bytes = runCatching { cacheDb.getCacheSizeBytes() }.getOrDefault(0L)
            _uiState.update {
                it.copy(
                    sessions = emptyList(),
                    models = emptyList(),
                    settings = it.settings.copy(cacheSizeBytes = bytes),
                )
            }
        }
    }

    /**
     * PRD seção 5: App em segundo plano não mantém conexão aberta.
     */
    fun onAppBackground() {
        isAppInForeground = false
        val sessionIds = activeCalls.keys.toList() + streamingJobs.keys.toList()
        sessionIds.distinct().forEach { cancelSessionStream(it) }
    }

    /**
     * PRD seção 5: Ao voltar, reconecta e busca o que perdeu.
     */
    fun onAppForeground() {
        isAppInForeground = true
        val state = _uiState.value
        if (state.connection.serverUrl.isNotBlank() && state.connection.accessToken.isNotBlank()) {
            refreshSessions()
            val route = state.route
            if (route is AppRoute.Chat) {
                fetchMessages(route.sessionId)
            }
        }
    }

    private fun cancelSessionStream(sessionId: String) {
        activeCalls.remove(sessionId)?.cancel()
        streamingJobs.remove(sessionId)?.cancel()
    }

    private fun updateSession(sessionId: String, transform: (ChatSession) -> ChatSession) {
        _uiState.update { state ->
            state.copy(
                sessions = state.sessions.map { if (it.id == sessionId) transform(it) else it }
            )
        }
    }

    private fun updateApproval(
        sessionId: String,
        approvalId: String,
        transform: (ChatItem.ApprovalRequest) -> ChatItem.ApprovalRequest,
    ) {
        updateSession(sessionId) { s ->
            s.copy(
                messages = s.messages.map { item ->
                    if (item.id == approvalId && item is ChatItem.ApprovalRequest) transform(item) else item
                }
            )
        }
    }

    private fun currentTimeLabel(): String {
        val formatter = SimpleDateFormat("HH:mm", Locale.forLanguageTag("pt-BR"))
        return formatter.format(Date())
    }

    override fun onCleared() {
        super.onCleared()
        activeCalls.values.forEach { it.cancel() }
        activeCalls.clear()
        streamingJobs.values.forEach { it.cancel() }
        streamingJobs.clear()
        cacheDb.close()
    }
}
