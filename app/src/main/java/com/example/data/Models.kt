package com.example.data

import com.example.ui.screens.AgentsUiState

import androidx.compose.runtime.Immutable

sealed interface AppRoute {
    data class Connection(val fromSettings: Boolean = false) : AppRoute
    data object MainShell : AppRoute
    data class Chat(val sessionId: String) : AppRoute
}

enum class MainTab {
    CHAT,
    MODELS,
    SETTINGS,
}

enum class SessionSortOrder {
    RECENT,
    OLDEST,
    TITLE_ASC,
}

enum class FontSizeOption(val scale: Float, val key: String) {
    SMALL(0.90f, "sm"),
    MEDIUM(1.00f, "md"),
    LARGE(1.14f, "lg");

    companion object {
        fun fromKey(key: String?): FontSizeOption =
            entries.firstOrNull { it.key == key } ?: MEDIUM
    }
}

enum class ApprovalStatus {
    PENDING,
    SUBMITTING,
    APPROVED,
    REJECTED,
    ERROR,
}

enum class MessageSendState {
    SENT,
    SENDING,
    FAILED,
}

enum class ToolIconType {
    TERMINAL,
    READ,
    WRITE,
    EDIT,
    SEARCH,
    WEB,
    MEMORY,
    SUBAGENT,
    TODO,
    CALCULATOR,
    BUILD,
    DATABASE,
    STORAGE,
}

enum class SessionStatus {
    IDLE,
    ACTIVE,
    GENERATING,
    WAITING_APPROVAL,
    STOPPED,
}

sealed interface ChatItem {
    val id: String

    @Immutable
    data class UserMessage(
        override val id: String,
        val text: String,
        val timestamp: String,
        val sendState: MessageSendState = MessageSendState.SENT,
        val errorMessage: String? = null,
    ) : ChatItem

    @Immutable
    data class AssistantMessage(
        override val id: String,
        val text: String,
        val timestamp: String,
        val isStreaming: Boolean = false,
    ) : ChatItem

    @Immutable
    data class ToolExecution(
        override val id: String,
        val iconType: ToolIconType,
        val commandText: String,
        val toolName: String = "",
        val detail: String = "",
        val output: String = "",
        val isSuccess: Boolean? = null,
    ) : ChatItem

    @Immutable
    data class ApprovalRequest(
        override val id: String,
        val description: String,
        val command: String,
        val status: ApprovalStatus = ApprovalStatus.PENDING,
        val errorMessage: String? = null,
    ) : ChatItem
}

@Immutable
enum class ActivityStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    DENIED,
    CANCELLED,
}

@Immutable
data class ActivityStep(
    val toolCallId: String,
    val tool: String,
    val activity: String = "",
    val detail: String = "",
    val output: String = "",
    val status: ActivityStatus = ActivityStatus.RUNNING,
    val elapsedMs: Long? = null,
)

@Immutable
data class ActivityTask(
    val runId: String,
    val taskTitle: String = "",
    val status: ActivityStatus = ActivityStatus.RUNNING,
    val steps: List<ActivityStep> = emptyList(),
)

@Immutable
data class ChatSession(
    val id: String,
    val title: String,
    val preview: String,
    val timestampLabel: String,
    val status: SessionStatus = SessionStatus.IDLE,
    val messages: List<ChatItem> = emptyList(),
    val thinkingPhase: String = "",
    val thinkingStartedAtMs: Long = 0L,
    val activities: List<ActivityTask> = emptyList(),
    val activeActivityLabel: String = "",
)

@Immutable
data class AiModel(
    val id: String,
    val providerGroup: String,
    val name: String,
    val description: String = "",
    val isPrimary: Boolean = false,
)

@Immutable
data class ConnectionState(
    val serverUrl: String = "",
    val accessToken: String = "",
    val isConnected: Boolean = false,
    val isTesting: Boolean = false,
    val latencyMs: Int = 0,
    val termaiVersion: String = "",
    val errorMessage: String? = null,
)

@Immutable
data class SettingsState(
    val isDarkTheme: Boolean = true,
    val fontSize: FontSizeOption = FontSizeOption.MEDIUM,
    val cacheSizeBytes: Long = 0L,
    val lastTestLatencyMs: Int = 0,
    val isTestingConnection: Boolean = false,
    val testStatusMessage: String? = null,
    val notificationsEnabled: Boolean = false,
)

enum class StartupConnectStatus {
    CONNECTING,
    READY,
    FAILED,
}

@Immutable
data class TermAiUiState(
    val route: AppRoute = AppRoute.Connection(fromSettings = false),
    val selectedTab: MainTab = MainTab.CHAT,
    val activeSessionId: String? = null,
    val sessionSortOrder: SessionSortOrder = SessionSortOrder.RECENT,
    val connection: ConnectionState = ConnectionState(),
    val settings: SettingsState = SettingsState(),
    val sessions: List<ChatSession> = emptyList(),
    val models: List<AiModel> = emptyList(),
    val isLoadingModels: Boolean = false,
    val modelsError: String? = null,
    val isOffline: Boolean = false,
    val offlineBannerMessage: String? = null,
    val isRefreshingSessions: Boolean = false,
    val isLoadingMessages: Boolean = false,
    val isCreatingSession: Boolean = false,
    val lastSyncTime: String = "",
    val chatDraft: String = "",
    val remoteConfig: RemoteConfigState = RemoteConfigState(),
    val agents: AgentsUiState = AgentsUiState(),
    val startupStatus: StartupConnectStatus = StartupConnectStatus.READY,
    val startupError: String? = null,
) {
    val selectedModel: AiModel?
        get() = models.firstOrNull { it.isPrimary } ?: models.firstOrNull()

    val maskedToken: String
        get() {
            val token = connection.accessToken
            return when {
                token.isBlank() -> "Não configurado"
                token.length <= 10 -> "••••••••••••"
                else -> "${token.take(6)}••••••••••••${token.takeLast(4)}"
            }
        }

    fun sessionById(id: String): ChatSession? = sessions.firstOrNull { it.id == id }
}


internal fun TermAiUiState.connectedToGateway(
    serverUrl: String,
    accessToken: String,
    health: TermaiApi.HealthResponse,
): TermAiUiState = copy(
    connection = connection.copy(
        serverUrl = serverUrl,
        accessToken = accessToken,
        isTesting = false,
        isConnected = true,
        latencyMs = health.latencyMs,
        termaiVersion = health.termaiVersion,
        errorMessage = null,
    ),
    settings = settings.copy(
        lastTestLatencyMs = health.latencyMs,
        testStatusMessage = "Conectado · ${health.latencyMs} ms",
    ),
    isOffline = false,
    offlineBannerMessage = null,
    route = AppRoute.MainShell,
    selectedTab = MainTab.CHAT,
    activeSessionId = null,
)
