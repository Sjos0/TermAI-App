package com.example.data

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.URI
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Callback
import okio.Buffer
import okio.Timeout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Camada única de comunicação HTTP/SSE com a ponte do TermAI (seção 6 do PRD).
 *
 * Contratos:
 * - GET  /health                   -> {ok:true, termai:"versão"}
 * - GET  /sessions                 -> lista {id, title, updated_at, preview}
 * - POST /sessions                 -> {id}
 * - GET  /sessions/{id}/messages   -> lista {role, content, created_at, tool?}
 * - POST /sessions/{id}/messages   -> SSE eventos: token, tool, approval_request, done, error
 * - POST /sessions/{id}/stop       -> para geração
 * - POST /approvals/{id}           -> {approved:true|false}
 * - GET  /models                   -> {providers:[{name, models:[{id, primary}]}]}
 * - POST /models/primary           -> {provider, model}
 *
 * Segurança: nunca imprime token ou conteúdo de conversa em logs.
 */

data class AgentInfo(
    val id: String,
    val name: String,
    val workspace: String = "",
)

data class AgentFileData(
    val agentId: String,
    val file: String,
    val content: String,
    val revision: String,
)

sealed class AgentSaveOutcome {
    data class Saved(val data: AgentFileData) : AgentSaveOutcome()
    data class Conflict(val currentRevision: String, val currentContent: String) : AgentSaveOutcome()
}

class TermaiApi(
    private val client: OkHttpClient = defaultClient(),
    private val streamClient: OkHttpClient = defaultStreamClient(),
    initialRelayInviteUri: String? = null,
    private val onRelayInviteUpdated: (String) -> Unit = {},
) : GatewayConnectionApi {
    init { initialRelayInviteUri?.let { runCatching { rememberRelayInvite(it) } } }
    sealed interface Result<out T> {
        data class Success<T>(val data: T) : Result<T>
        data class Error(
            val message: String,
            val isNetworkError: Boolean = false,
            val httpCode: Int? = null,
        ) : Result<Nothing>
    }

    data class RelayPairingResult(val accessToken: String, val updatedInviteUri: String)

    data class HealthResponse(
        val ok: Boolean,
        val termaiVersion: String,
        val latencyMs: Int,
    )

    sealed interface StreamEvent {
        data class Token(val text: String) : StreamEvent
        data class Status(val phase: String) : StreamEvent
        data class Tool(
            val name: String,
            val detail: String,
            val output: String = "",
            val isSuccess: Boolean? = null,
            val activity: String = "",
            val taskTitle: String = "",
            val toolCallId: String = "",
            val elapsedMs: Long? = null,
            val status: String = "",
        ) : StreamEvent
        data class Approval(val id: String, val description: String, val command: String) : StreamEvent
        data object Done : StreamEvent
        data class Error(val message: String, val isNetworkError: Boolean = false) : StreamEvent
    }

    override suspend fun health(baseUrl: String, token: String): Result<HealthResponse> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(baseUrl) ?: return@withContext Result.Error(
                "Endereço inválido. Use http:// ou https://.",
                isNetworkError = false,
            )
            val start = System.currentTimeMillis()
            val request = requestBuilder("$url/health", token).get().build()
            executeJson(request) { body ->
                val latency = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
                val obj = parseObjectOrEmpty(body)
                val ok = obj.optBoolean("ok", true)
                val version = obj.optString("termai", "").ifBlank { "TermAI" }
                if (!ok) {
                    Result.Error("A ponte respondeu, mas o TermAI não está pronto.")
                } else {
                    AppDiagnostics.log("health ok (${latency}ms, v=$version)")
                    Result.Success(HealthResponse(ok = true, termaiVersion = version, latencyMs = latency))
                }
            }
        }

    suspend fun getSessions(baseUrl: String, token: String): Result<List<ChatSession>> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            val request = requestBuilder("$url/sessions", token).get().build()
            executeJson(request) { body ->
                val array = extractArray(body, "sessions")
                val list = buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        if (id.isEmpty()) continue
                        val title = stripMarkdownPreview(obj.optString("title")).ifBlank { "Conversa" }
                        val preview = stripMarkdownPreview(obj.optString("preview"))
                        val updatedAt = obj.optString("updated_at").ifBlank { "" }
                        add(
                            ChatSession(
                                id = id,
                                title = title,
                                preview = preview,
                                timestampLabel = formatShortTime(updatedAt),
                                status = SessionStatus.IDLE,
                            )
                        )
                    }
                }
                Result.Success(list)
            }
        }

    suspend fun createSession(baseUrl: String, token: String): Result<String> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            val emptyBody = "{}".toRequestBody(JSON_MEDIA_TYPE)
            val request = requestBuilder("$url/sessions", token).post(emptyBody).build()
            // Criar conversa monta o contexto na VPS e pode passar de 15s
            val createClient = client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
            executeJson(request, createClient) { body ->
                val obj = parseObjectOrEmpty(body)
                val id = obj.optString("id").trim()
                if (id.isEmpty()) {
                    Result.Error("A ponte não retornou o identificador da nova sessão.")
                } else {
                    Result.Success(id)
                }
            }
        }

    suspend fun getMessages(
        baseUrl: String,
        token: String,
        sessionId: String,
    ): Result<List<ChatItem>> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val request = requestBuilder("$url/sessions/$sessionId/messages", token).get().build()
        executeJson(request) { body ->
            val array = extractArray(body, "messages")
            val items = buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val role = obj.optString("role").lowercase()
                    val content = obj.optString("content")
                    val createdAt = formatShortTime(obj.optString("created_at"))
                    val tool = obj.optString("tool").takeIf { it.isNotBlank() }
                    val itemId = obj.optString("id").ifBlank { "${sessionId}_$i" }

                    when {
                        role == "approval" || role == "approval_request" -> {
                            val approvalId = obj.optString("approval_id").ifBlank { itemId }
                            val command = obj.optString("command").ifBlank { content }
                            val status = when (obj.optString("status").lowercase()) {
                                "approved" -> ApprovalStatus.APPROVED
                                "rejected" -> ApprovalStatus.REJECTED
                                else -> ApprovalStatus.PENDING
                            }
                            add(
                                ChatItem.ApprovalRequest(
                                    id = approvalId,
                                    description = content.ifBlank { "Aprovação solicitada pelo agente." },
                                    command = command,
                                    status = status,
                                )
                            )
                        }
                        tool != null && role != "user" -> {
                            val cleanTool = cleanToolLabel(tool)
                            val payloadObj = obj.optJSONObject("payload")
                            val toolCommand = extractToolDetail(payloadObj, obj)
                            val toolOutput = if (role == "tool") content else obj.optString("output").orEmpty()
                                .ifBlank { obj.optString("result").orEmpty() }
                            val toolSuccess = inferToolSuccess(toolOutput, payloadObj, obj)
                            val toolText = when {
                                cleanTool != null && toolCommand.isNotBlank() -> "$cleanTool $toolCommand"
                                cleanTool != null -> "usou $cleanTool"
                                else -> null
                            }
                            if (toolText != null) {
                                add(
                                    ChatItem.ToolExecution(
                                        id = "${itemId}_tool",
                                        iconType = iconForTool(cleanTool ?: tool),
                                        commandText = toolText,
                                        toolName = cleanTool ?: tool,
                                        detail = toolCommand,
                                        output = toolOutput,
                                        isSuccess = toolSuccess,
                                    )
                                )
                            }
                            if (content.isNotBlank() && role == "assistant") {
                                add(
                                    ChatItem.AssistantMessage(
                                        id = itemId,
                                        text = content,
                                        timestamp = createdAt,
                                    )
                                )
                            }
                        }
                        role == "user" -> {
                            add(
                                ChatItem.UserMessage(
                                    id = itemId,
                                    text = stripLeadingTimestamp(content),
                                    timestamp = createdAt,
                                    sendState = MessageSendState.SENT,
                                )
                            )
                        }
                        role == "tool" -> {
                            add(
                                ChatItem.ToolExecution(
                                    id = itemId,
                                    iconType = iconForTool(content),
                                    commandText = "usou ferramenta",
                                    toolName = "ferramenta",
                                    detail = "",
                                    output = content,
                                )
                            )
                        }
                        else -> {
                            add(
                                ChatItem.AssistantMessage(
                                    id = itemId,
                                    text = content,
                                    timestamp = createdAt,
                                )
                            )
                        }
                    }
                }
            }
            Result.Success(items)
        }
    }

    /**
     * Envia mensagem e consome stream SSE em tempo real.
     * Retorna referência Call para cancelamento limpo em "Parar" ou ao ir para segundo plano.
     */
    fun streamMessage(
        baseUrl: String,
        token: String,
        sessionId: String,
        content: String,
        onEvent: (StreamEvent) -> Unit,
    ): Call? {
        val url = normalizeBaseUrl(baseUrl)
        if (url == null) {
            onEvent(StreamEvent.Error("Endereço inválido. Use http:// ou https://."))
            return null
        }

        val payload = JSONObject().put("content", content).toString()
        val request = requestBuilder("$url/sessions/$sessionId/messages", token)
            .header("Accept", "text/event-stream, application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val relayInviteUri = request.header(RELAY_INVITE_HEADER)
        if (!relayInviteUri.isNullOrBlank()) {
            val transport = RelayTransport(
                RelayInvite.parse(relayInviteUri),
                onInviteUpdated = { updated ->
                    rememberRelayInvite(updated.toUri())
                    onRelayInviteUpdated(updated.toUri())
                },
            )
            val handle = transport.streamMessage(sessionId, content, token) { event ->
                onEvent(event)
                if (event is StreamEvent.Done || event is StreamEvent.Error) transport.close()
            }
            return RelayCall(request) { handle.cancel(); transport.close() }
        }

        val call = streamClient.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val code = response.code
                    val errorBody = readLimitedHttpErrorBody(response.body)
                    val msg = mapHttpError(code, errorBody, response.header("X-Dance-Release"))
                    AppDiagnostics.log("stream HTTP $code: $msg")
                    onEvent(StreamEvent.Error(msg, isNetworkError = false))
                    return call
                }

                val body = response.body
                if (body == null) {
                    onEvent(StreamEvent.Done)
                    return call
                }

                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (!contentType.contains("event-stream")) {
                    // Fallback limpo caso a ponte responda JSON simples em vez de SSE
                    val text = body.string()
                    handleNonSseResponse(text, onEvent)
                    return call
                }

                var terminalEmitted = false
                BufferedReader(InputStreamReader(body.byteStream(), StandardCharsets.UTF_8)).use { reader ->
                    var currentEvent = ""
                    val dataBuilder = StringBuilder()

                    fun flushEvent() {
                        if (dataBuilder.isEmpty() && currentEvent.isEmpty()) return
                        val data = dataBuilder.toString().trim()
                        val parsed = parseSseEventResult(currentEvent, data)
                        currentEvent = ""
                        dataBuilder.clear()
                        if (parsed != null) {
                            if (parsed is StreamEvent.Done || parsed is StreamEvent.Error) {
                                terminalEmitted = true
                            }
                            onEvent(parsed)
                        }
                    }

                    while (!call.isCanceled() && !terminalEmitted) {
                        val line = reader.readLine() ?: break
                        when {
                            line.isEmpty() -> flushEvent()
                            line.startsWith(":") -> Unit // comentário/keep-alive SSE
                            line.startsWith("event:") -> {
                                currentEvent = line.removePrefix("event:").trim()
                            }
                            line.startsWith("data:") -> {
                                if (dataBuilder.isNotEmpty()) dataBuilder.append('\n')
                                dataBuilder.append(line.removePrefix("data:").trimStart())
                            }
                        }
                    }
                    if (!terminalEmitted) {
                        flushEvent()
                    }
                }
                if (!call.isCanceled() && !terminalEmitted) {
                    onEvent(StreamEvent.Done)
                }
            }
        } catch (e: IOException) {
            if (!call.isCanceled()) {
                onEvent(StreamEvent.Error(mapNetworkError(e), isNetworkError = true))
            }
        }
        return call
    }



    suspend fun getAgents(baseUrl: String, token: String): Result<List<AgentInfo>> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            val request = requestBuilder("$url/agents", token).get().build()
            executeJson(request) { body -> Result.Success(parseAgentsJson(body)) }
        }

    suspend fun getAgentFile(
        baseUrl: String,
        token: String,
        agentId: String,
        file: String,
    ): Result<AgentFileData> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val request = requestBuilder("$url/agents/$agentId/files/$file", token).get().build()
        executeJson(request) { body -> Result.Success(parseAgentFileJson(body)) }
    }

    suspend fun saveAgentFile(
        baseUrl: String,
        token: String,
        agentId: String,
        file: String,
        content: String,
        revision: String,
    ): Result<AgentSaveOutcome> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val payload = JSONObject().apply {
            put("content", content)
            if (revision.isNotBlank()) put("revision", revision)
        }.toString()
        val request = requestBuilder("$url/agents/$agentId/files/$file", token)
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 409) {
                    val outcome = parseAgentConflictJson(body)
                    if (outcome != null) return@withContext Result.Success(outcome)
                }
                if (!response.isSuccessful) {
                    return@withContext Result.Error(
                        message = mapHttpError(response.code, body),
                        httpCode = response.code,
                    )
                }
                Result.Success(AgentSaveOutcome.Saved(parseAgentFileJson(body)))
            }
        } catch (e: IOException) {
            Result.Error(mapNetworkError(e), isNetworkError = true)
        }
    }

    data class AgentAvatarData(
        val agentId: String,
        val isDefault: Boolean,
        val ext: String = "",
        val mime: String = "",
        val sizeBytes: Int = 0,
        val hash: String = "",
        val dataBase64: String = "",
        val tooLargeForInline: Boolean = false,
    )

    suspend fun getAgentAvatar(
        baseUrl: String,
        token: String,
        agentId: String,
        metaOnly: Boolean = false,
    ): Result<AgentAvatarData> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val qs = if (metaOnly) "?meta=1" else ""
        val request = requestBuilder("$url/agents/$agentId/avatar$qs", token).get().build()
        executeJson(request) { body -> Result.Success(parseAgentAvatarJson(body, agentId)) }
    }

    suspend fun uploadAgentAvatar(
        baseUrl: String,
        token: String,
        agentId: String,
        ext: String,
        bytes: ByteArray,
    ): Result<AgentAvatarData> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val payload = JSONObject().apply {
            put("ext", ext)
            put("data_base64", b64)
        }.toString()
        val request = requestBuilder("$url/agents/$agentId/avatar", token)
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(request) { body -> Result.Success(parseAgentAvatarJson(body, agentId)) }
    }

    suspend fun deleteAgentAvatar(
        baseUrl: String,
        token: String,
        agentId: String,
    ): Result<AgentAvatarData> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val request = requestBuilder("$url/agents/$agentId/avatar", token).delete().build()
        executeJson(request) { body -> Result.Success(parseAgentAvatarJson(body, agentId)) }
    }

    suspend fun getActivities(
        baseUrl: String,
        token: String,
        sessionId: String,
    ): Result<List<ActivityTask>> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val request = requestBuilder("$url/sessions/$sessionId/activities", token).get().build()
        executeJson(request) { body -> Result.Success(parseActivitiesJson(body)) }
    }

    suspend fun stopGeneration(baseUrl: String, token: String, sessionId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            val request = requestBuilder("$url/sessions/$sessionId/stop", token)
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            executeJson(request) { Result.Success(Unit) }
        }

    suspend fun sendApproval(
        baseUrl: String,
        token: String,
        approvalId: String,
        approved: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val payload = JSONObject().put("approved", approved).toString()
        val request = requestBuilder("$url/approvals/$approvalId", token)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(request) { Result.Success(Unit) }
    }

    suspend fun getModels(baseUrl: String, token: String): Result<List<AiModel>> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            val request = requestBuilder("$url/models", token).get().build()
            executeJson(request) { body ->
                val obj = parseObjectOrEmpty(body)
                val providers = obj.optJSONArray("providers") ?: JSONArray()
                val list = buildList {
                    for (i in 0 until providers.length()) {
                        val pObj = providers.optJSONObject(i) ?: continue
                        val providerName = pObj.optString("name").ifBlank { "Provedor" }
                        val modelsArray = pObj.optJSONArray("models") ?: JSONArray()
                        for (j in 0 until modelsArray.length()) {
                            val mObj = modelsArray.optJSONObject(j) ?: continue
                            val id = mObj.optString("id").trim()
                            if (id.isEmpty()) continue
                            val isPrimary = mObj.optBoolean("primary", false)
                            val desc = mObj.optString("description").ifBlank { providerName }
                            add(
                                AiModel(
                                    id = id,
                                    providerGroup = providerName,
                                    name = id,
                                    description = desc,
                                    isPrimary = isPrimary,
                                )
                            )
                        }
                    }
                }
                Result.Success(list)
            }
        }

    suspend fun getConfig(baseUrl: String, token: String): Result<RemoteTermAiConfig> =
        withContext(Dispatchers.IO) {
            val cleanBase = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            val req = requestBuilder("$cleanBase/config", token).get().build()
            executeJson(req) { body ->
                Result.Success(parseRemoteConfig(body))
            }
        }

    suspend fun updateConfig(
        baseUrl: String,
        token: String,
        payload: JSONObject,
    ): Result<RemoteTermAiConfig> =
        withContext(Dispatchers.IO) {
            val cleanBase = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            val mediaType = "application/json; charset=utf-8".toMediaType()
            val req = requestBuilder("$cleanBase/config", token)
                .post(payload.toString().toRequestBody(mediaType))
                .build()
            executeJson(req) { body ->
                Result.Success(parseRemoteConfig(body))
            }
        }

    suspend fun setPrimaryModel(
        baseUrl: String,
        token: String,
        provider: String,
        modelId: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
        val payload = JSONObject()
            .put("provider", provider)
            .put("model", modelId)
            .toString()
        val request = requestBuilder("$url/models/primary", token)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(request) { Result.Success(Unit) }
    }

    /** Exchanges the six-digit local Gateway pairing code through the encrypted relay. */
    override suspend fun pairViaRelay(inviteUri: String, pairingCode: String): Result<RelayPairingResult> =
        withContext(Dispatchers.IO) {
            val invite = runCatching { RelayInvite.parse(inviteUri) }.getOrElse {
                return@withContext Result.Error("Convite de pareamento inválido ou expirado.")
            }
            val transport = RelayTransport(invite)
            try {
                val result = transport.pair(pairingCode)
                if (!result.optBoolean("ok", false)) {
                    return@withContext Result.Error("O Gateway recusou o código de pareamento.")
                }
                val body = runCatching { JSONObject(result.optString("body", "{}")) }.getOrNull()
                    ?: return@withContext Result.Error("Resposta de pareamento inválida.")
                val accessToken = body.optString("accessToken").trim()
                if (accessToken.isEmpty()) return@withContext Result.Error("O Gateway não retornou o token do dispositivo.")
                val updatedInviteUri = transport.updatedInvite.toUri()
                rememberRelayInvite(updatedInviteUri)
                onRelayInviteUpdated(updatedInviteUri)
                Result.Success(RelayPairingResult(accessToken, updatedInviteUri))
            } catch (error: Exception) {
                Result.Error(error.message ?: "Não foi possível parear pelo relay.", isNetworkError = true)
            } finally {
                transport.close()
            }
        }

    /** Exchanges the local Gateway code through the relay's HTTPS bootstrap endpoint. */
    override suspend fun pairViaRelayCode(relayBaseUrl: String, pairingCode: String): Result<RelayPairingResult> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(relayBaseUrl) ?: return@withContext invalidUrlError()
            if (!isRelayEndpoint(url)) {
                return@withContext Result.Error("Informe o endereço HTTPS do relay.")
            }
            if (!isPairingCode(pairingCode)) {
                return@withContext Result.Error("Código de pareamento inválido. Informe os seis dígitos exibidos pelo Gateway.")
            }

            val payload = JSONObject().put("code", pairingCode).toString()
            val request = Request.Builder()
                .url("$url/v1/pair")
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            val pairingClient = client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(30, TimeUnit.SECONDS)
                .build()

            try {
                pairingClient.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (body.length > 16_384) {
                        return@withContext Result.Error("Resposta de pareamento muito grande.")
                    }
                    if (!response.isSuccessful) {
                        return@withContext Result.Error(
                            mapHttpError(response.code, body),
                            isNetworkError = false,
                            httpCode = response.code,
                        )
                    }
                    val json = runCatching { JSONObject(body) }.getOrNull()
                        ?: return@withContext Result.Error("Resposta de pareamento inválida.")
                    val accessToken = json.optString("accessToken").trim()
                    val inviteUri = json.optString("inviteUri").trim()
                    if (accessToken.length !in 32..4096 || inviteUri.isBlank()) {
                        return@withContext Result.Error("O relay não retornou as credenciais de pareamento esperadas.")
                    }
                    val invite = runCatching { RelayInvite.parse(inviteUri) }.getOrElse {
                        return@withContext Result.Error("O relay retornou um convite inválido ou expirado.")
                    }
                    val expectedHost = runCatching { URI(url).host }.getOrNull()
                    val inviteHost = runCatching { URI(invite.relayUrl).host }.getOrNull()
                    if (expectedHost.isNullOrBlank() || inviteHost != expectedHost) {
                        return@withContext Result.Error("O convite recebido não corresponde ao relay configurado.")
                    }
                    val canonicalInvite = invite.toUri()
                    rememberRelayInvite(canonicalInvite)
                    onRelayInviteUpdated(canonicalInvite)
                    Result.Success(RelayPairingResult(accessToken, canonicalInvite))
                }
            } catch (_: Exception) {
                Result.Error("N\u00e3o foi poss\u00edvel concluir o pareamento. Se o c\u00f3digo j\u00e1 foi consumido, gere um novo no Gateway.", isNetworkError = true)
            }
        }

    /** Exchanges a one-time six-digit Gateway code directly over the HTTPS bridge. */
    override suspend fun pairDirect(baseUrl: String, pairingCode: String): Result<String> =
        withContext(Dispatchers.IO) {
            val url = normalizeBaseUrl(baseUrl) ?: return@withContext invalidUrlError()
            if (!isPairingCode(pairingCode)) {
                return@withContext Result.Error("Código de pareamento inválido. Informe os seis dígitos exibidos pelo Gateway.")
            }
            val payload = JSONObject().put("code", pairingCode).toString()
            AppDiagnostics.log("pairDirect -> $url/api/v1/pair")
            val request = requestBuilder("$url/api/v1/pair", "")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            executeJson(request) { body ->
                val accessToken = runCatching { JSONObject(body).optString("accessToken").trim() }
                    .getOrDefault("")
                if (accessToken.isEmpty()) {
                    Result.Error("O Gateway não retornou o token do dispositivo.")
                } else {
                    Result.Success(accessToken)
                }
            }
        }

    /** Executes a Gateway JSON resource over the authenticated encrypted relay session. */
    suspend fun requestViaRelay(
        inviteUri: String,
        method: String,
        path: String,
        token: String,
        body: JSONObject = JSONObject(),
    ): Result<String> = withContext(Dispatchers.IO) {
        val invite = runCatching { RelayInvite.parse(inviteUri) }.getOrElse {
            return@withContext Result.Error("Convite de relay inválido ou expirado.")
        }
        val transport = RelayTransport(invite)
        try {
            val response = transport.request(method, path, body, token)
            val status = response.optInt("status", 502)
            if (status !in 200..299) {
                Result.Error(mapHttpError(status, response.optString("body", "")), httpCode = status)
            } else {
                Result.Success(response.optString("body", "{}"))
            }
        } catch (error: Exception) {
            Result.Error(error.message ?: "Falha na comunicação pelo relay.", isNetworkError = true)
        } finally {
            transport.close()
        }
    }

    /** Streaming relay adapter; the handle cancels the Gateway request and closes its socket. */
    fun streamViaRelay(
        inviteUri: String,
        token: String,
        sessionId: String,
        content: String,
        onEvent: (StreamEvent) -> Unit,
        onInviteUpdated: (RelayInvite) -> Unit = {},
    ): RelayStreamHandle? {
        val invite = runCatching { RelayInvite.parse(inviteUri) }.getOrNull() ?: run {
            onEvent(StreamEvent.Error("Convite de relay inválido ou expirado."))
            return null
        }
        val transport = RelayTransport(invite, onInviteUpdated = onInviteUpdated)
        val handle = transport.streamMessage(sessionId, content, token) { event ->
            onEvent(event)
            if (event is StreamEvent.Done || event is StreamEvent.Error) transport.close()
        }
        return RelayStreamHandle { handle.cancel(); transport.close() }
    }

    private fun handleNonSseResponse(text: String, onEvent: (StreamEvent) -> Unit) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            onEvent(StreamEvent.Done)
            return
        }
        val obj = runCatching { JSONObject(trimmed) }.getOrNull()
        if (obj != null) {
            val tool = obj.optString("tool").takeIf { it.isNotBlank() }
            if (tool != null) {
                onEvent(StreamEvent.Tool(tool, obj.optString("tool_detail")))
            }
            val content = obj.optString("content").ifBlank { obj.optString("message") }
            if (content.isNotBlank()) {
                onEvent(StreamEvent.Token(content))
            }
            val error = obj.optString("error")
            if (error.isNotBlank()) {
                onEvent(StreamEvent.Error(error))
                return
            }
        } else {
            onEvent(StreamEvent.Token(trimmed))
        }
        onEvent(StreamEvent.Done)
    }

    private fun parseSseEvent(eventType: String, rawData: String, onEvent: (StreamEvent) -> Unit) {
        val parsed = parseSseEventResult(eventType, rawData)
        if (parsed != null) {
            onEvent(parsed)
        }
    }

    private fun readLimitedHttpErrorBody(body: ResponseBody?): String {
        if (body == null) return ""
        return runCatching {
            if (body.contentLength() > MAX_HTTP_ERROR_BODY_BYTES.toLong()) return ""
            val source = body.source()
            source.request(MAX_HTTP_ERROR_BODY_BYTES.toLong() + 1L)
            if (source.buffer.size > MAX_HTTP_ERROR_BODY_BYTES.toLong()) {
                ""
            } else {
                source.buffer.clone().readUtf8()
            }
        }.getOrDefault("")
    }

    private inline fun <T> executeJson(
        request: Request,
        http: OkHttpClient = client,
        parser: (String) -> Result<T>,
    ): Result<T> {
        val relayInviteUri = request.header(RELAY_INVITE_HEADER)
        if (!relayInviteUri.isNullOrBlank()) {
            val transport = try {
                RelayTransport(
                    RelayInvite.parse(relayInviteUri),
                    onInviteUpdated = { updated ->
                        rememberRelayInvite(updated.toUri())
                        onRelayInviteUpdated(updated.toUri())
                    },
                )
            } catch (_: Exception) {
                return Result.Error("Convite de relay inválido ou expirado.")
            }
            return try {
                val body = request.body?.let { requestBody ->
                    val buffer = Buffer()
                    requestBody.writeTo(buffer)
                    parseObjectOrEmpty(buffer.readUtf8())
                } ?: JSONObject()
                val gatewayPath = "/api/v1" + request.url.encodedPath
                val response = runBlocking {
                    transport.request(
                        method = request.method,
                        path = gatewayPath,
                        body = body,
                        token = request.header(RELAY_TOKEN_HEADER).orEmpty(),
                    )
                }
                val status = response.optInt("status", 502)
                if (status !in 200..299) {
                    Result.Error(mapHttpError(status, response.optString("body", "")), isNetworkError = false, httpCode = status)
                } else {
                    parser(response.optString("body", "{}"))
                }
            } catch (e: IOException) {
                Result.Error(message = mapNetworkError(e), isNetworkError = true)
            } catch (e: Exception) {
                Result.Error(message = e.message ?: "Falha na comunicação pelo relay.", isNetworkError = true)
            } finally {
                transport.close()
            }
        }

        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = readLimitedHttpErrorBody(response.body)
                    val parsedCode = parseGatewayError(errorBody)?.code ?: "sem_codigo"
                    AppDiagnostics.log("http ${response.code} ${request.method} ${request.url.encodedPath} ($parsedCode)")
                    return Result.Error(
                        message = mapHttpError(response.code, errorBody, response.header("X-Dance-Release")),
                        isNetworkError = false,
                        httpCode = response.code,
                    )
                }
                val body = response.body?.string().orEmpty()
                parser(body)
            }
        } catch (e: IOException) {
            AppDiagnostics.log("rede ${request.method} ${request.url.encodedPath}: ${e.javaClass.simpleName}")
            Result.Error(message = mapNetworkError(e), isNetworkError = true)
        } catch (_: Exception) {
            Result.Error(message = "Resposta inesperada da ponte do TermAI.")
        }
    }

    private fun requestBuilder(fullUrl: String, token: String): Request.Builder {
        val builder = Request.Builder().url(fullUrl)
        val host = runCatching { java.net.URL(fullUrl).host }.getOrDefault("")
        val relayInviteUri = relayInviteByHost[host]
        if (host.endsWith(".relay.invalid") && !relayInviteUri.isNullOrBlank()) {
            builder.header(RELAY_INVITE_HEADER, relayInviteUri)
            builder.header(RELAY_TOKEN_HEADER, token.trim())
        } else if (token.isNotBlank()) {
            builder.header("Authorization", "Bearer ${token.trim()}")
        }
        return builder
    }

    private fun invalidUrlError(): Result.Error =
        Result.Error("Endereço da ponte inválido. Use http:// ou https://.")

    private fun mapNetworkError(error: IOException): String = when (error) {
        is UnknownHostException -> "Servidor não encontrado. Verifique o endereço e a internet."
        is ConnectException -> "Não foi possível conectar à ponte. Confirme se ela está ligada."
        is SocketTimeoutException -> "Tempo esgotado ao falar com a ponte. Tente novamente."
        is SSLException -> "Erro de certificado HTTPS. Confira a URL ou use HTTP na rede local."
        else -> "Sem conexão com a ponte. Verifique sua rede."
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val RELAY_INVITE_HEADER = "X-Termai-Relay-Invite"
        private const val RELAY_TOKEN_HEADER = "X-Termai-Relay-Token"
        private val relayInviteByGatewayId = ConcurrentHashMap<String, String>()
        private val relayInviteByHost = ConcurrentHashMap<String, String>()
        private const val MAX_HTTP_ERROR_BODY_BYTES = 4096
        private const val MAX_HTTP_ERROR_BODY_CHARS = 4096
        private const val MAX_HTTP_ERROR_MESSAGE_CHARS = 256

        private data class GatewayErrorPayload(
            val code: String?,
            val message: String?,
        )

        /**
         * Maps only known Gateway error identifiers to user-facing text.
         * The remote body is untrusted: never display or log it verbatim.
         */
        internal fun mapHttpError(
            code: Int,
            errorBody: String? = null,
            danceReleaseHeader: String? = null,
        ): String {
            val payload = parseGatewayError(errorBody)
            val messageCode = normalizeGatewayErrorCode(payload?.message)
            val recognizedCodes = setOf(
                "invalid_pairing_code", "pairing_code_invalid", "pairing_code_expired", "invalid_or_expired_pairing_code",
                "expired_pairing_code", "invalid_token", "expired_token", "token_invalid",
                "insufficient_scope", "scope_insufficient", "host_not_trusted", "invalid_host",
                "gateway_offline", "multiple_gateways_online", "pairing_timeout", "pairing_rate_limited",
                "connector_upgrade_required",
                "runtime_busy", "approval_not_found", "approval_already_decided",
                "approval_expired", "approval_run_inactive", "approval_run_cancelled",
                "run_not_found",
            )
            val errorCode = payload?.code?.takeIf { it in recognizedCodes }
                ?: messageCode?.takeIf { it in recognizedCodes }
                ?: payload?.code
                ?: messageCode

            if (!danceReleaseHeader.isNullOrBlank() ||
                errorCode == "host_not_trusted" ||
                errorCode == "invalid_host" ||
                isUntrustedHostMessage(payload?.message)
            ) {
                return "A resposta veio de um serviço diferente do Gateway TermAI. Verifique o endereço público da ponte."
            }

            return when (errorCode) {
                "invalid_pairing_code", "pairing_code_invalid", "pairing_code_expired", "expired_pairing_code", "invalid_or_expired_pairing_code" ->
                    "Código de pareamento inválido ou expirado. Confira os seis dígitos e tente novamente."
                "invalid_token", "expired_token", "token_invalid" ->
                    "Token do dispositivo inválido ou expirado. Faça o pareamento novamente."
                "insufficient_scope", "scope_insufficient" ->
                    "O dispositivo não tem permissão para esta operação."
                "gateway_offline" ->
                    "Nenhum Gateway está conectado ao relay. Verifique o conector e tente novamente."
                "multiple_gateways_online" ->
                    "Há mais de um Gateway conectado ao relay. Deixe ativo somente o Gateway desejado."
                "pairing_timeout" ->
                    "O Gateway não respondeu a tempo. Confira o conector e tente novamente."
                "pairing_rate_limited" ->
                    "Muitas tentativas de pareamento. Aguarde um minuto e tente novamente."
                "connector_upgrade_required" ->
                    "O conector relay está desatualizado. Atualize o conector na VPS e tente novamente."
                "runtime_busy" ->
                    "O agente está ocupado ou aguardando sua aprovação. Responda à aprovação antes de enviar outra mensagem."
                "approval_not_found" ->
                    "Esta aprovação não existe mais ou já expirou. Atualizando a conversa..."
                "approval_already_decided" ->
                    "Esta aprovação já foi respondida. Atualizando a conversa..."
                "approval_expired" ->
                    "O prazo desta aprovação expirou. Atualizando a conversa..."
                "approval_run_inactive", "approval_run_cancelled" ->
                    "Esta execução já foi encerrada ou cancelada."
                "run_not_found" ->
                    "A execução desta mensagem não está mais ativa."
                else -> genericHttpError(code)
            }
        }

        private val LEADING_TIMESTAMP_REGEX = Regex("""^\[\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}:\d{2}\]\s*""")
        private val RAW_CALL_UUID_REGEX = Regex("""^call[-_][0-9a-fA-F-]{8,}$""")
        private val MARKDOWN_HEADER_REGEX = Regex("""^#{1,6}\s+""")

        internal fun stripLeadingTimestamp(text: String): String =
            LEADING_TIMESTAMP_REGEX.replace(text, "").trimStart()

        internal fun stripMarkdownPreview(text: String): String {
            if (text.isBlank()) return ""
            return text
                .replace(MARKDOWN_HEADER_REGEX, "")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        internal fun cleanToolLabel(rawTool: String?): String? {
            val trimmed = rawTool?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            if (trimmed.equals("call", ignoreCase = true) || RAW_CALL_UUID_REGEX.matches(trimmed)) {
                return "ferramenta"
            }
            return trimmed
        }

        internal fun parseSseEventResult(eventType: String, rawData: String): StreamEvent? {
            val type = eventType.lowercase()
            val json = runCatching { JSONObject(rawData) }.getOrNull()
            val payload = json?.optJSONObject("payload")

            return when (type) {
                "token" -> {
                    val text = when {
                        json != null -> json.optString("text")
                            .ifEmpty { json.optString("token") }
                            .ifEmpty { json.optString("content") }
                            .ifEmpty { payload?.optString("text").orEmpty() }
                            .ifEmpty { payload?.optString("token").orEmpty() }
                        else -> rawData
                    }
                    text.takeIf { it.isNotEmpty() }?.let { StreamEvent.Token(it) }
                }
                "status", "phase", "thinking", "reasoning" -> {
                    val rawPhase = payload?.optString("phase").orEmpty()
                        .ifBlank { payload?.optString("status").orEmpty() }
                        .ifBlank { payload?.optString("label").orEmpty() }
                        .ifBlank { json?.optString("phase").orEmpty() }
                        .ifBlank { json?.optString("status").orEmpty() }
                        .ifBlank { json?.optString("label").orEmpty() }
                        .ifBlank { json?.optString("message").orEmpty() }
                        .ifBlank { if (type == "thinking" || type == "reasoning") "Pensando" else rawData }
                    mapThinkingPhase(rawPhase)?.let { StreamEvent.Status(it) }
                }
                "tool" -> {
                    val rawName = payload?.optString("toolName").orEmpty()
                        .ifBlank { payload?.optString("tool").orEmpty() }
                        .ifBlank { json?.optString("name").orEmpty() }
                        .ifBlank { json?.optString("tool").orEmpty() }
                        .ifBlank { if (json == null) rawData else "" }
                    val name = cleanToolLabel(rawName) ?: return null
                    val detail = extractToolDetail(payload, json)
                    val output = payload?.optString("output").orEmpty()
                        .ifBlank { payload?.optString("result").orEmpty() }
                        .ifBlank { json?.optString("output").orEmpty() }
                        .ifBlank { json?.optString("result").orEmpty() }
                    val isSuccess = inferToolSuccess(output, payload, json)
                    val activity = payload?.optString("activity").orEmpty()
                        .ifBlank { json?.optString("activity").orEmpty() }
                    val taskTitle = payload?.optString("taskTitle").orEmpty()
                        .ifBlank { payload?.optString("task_title").orEmpty() }
                        .ifBlank { json?.optString("taskTitle").orEmpty() }
                        .ifBlank { json?.optString("task_title").orEmpty() }
                    val toolCallId = payload?.optString("toolCallId").orEmpty()
                        .ifBlank { json?.optString("tool_call_id").orEmpty() }
                    val elapsedMs = if (payload?.has("elapsedMs") == true && !payload.isNull("elapsedMs")) {
                        payload.optLong("elapsedMs")
                    } else if (json?.has("elapsedMs") == true && !json.isNull("elapsedMs")) {
                        json.optLong("elapsedMs")
                    } else {
                        null
                    }
                    val status = payload?.optString("status").orEmpty()
                        .ifBlank { json?.optString("status").orEmpty() }
                    StreamEvent.Tool(name, detail, output, isSuccess, activity, taskTitle, toolCallId, elapsedMs, status)
                }
                "approval_request" -> {
                    val id = json?.optString("approval_id").orEmpty()
                        .ifBlank { payload?.optString("approvalId").orEmpty() }
                        .ifBlank { payload?.optString("approval_id").orEmpty() }
                        .ifBlank { json?.optString("id").orEmpty() }
                        .ifBlank { "appr_${System.currentTimeMillis()}" }
                    val toolName = payload?.optString("toolName").orEmpty()
                        .ifBlank { json?.optString("toolName").orEmpty() }
                        .ifBlank { "Exec" }
                    val command = payload?.optString("command").orEmpty()
                        .ifBlank { payload?.optString("action").orEmpty() }
                        .ifBlank { json?.optString("command").orEmpty() }
                        .ifBlank { json?.optString("action").orEmpty() }
                    val failedSub = payload?.optString("failedSub").orEmpty()
                    val explicitDesc = json?.optString("description").orEmpty()
                        .ifBlank { json?.optString("message").orEmpty() }
                        .ifBlank { json?.optString("title").orEmpty() }
                        .ifBlank { payload?.optString("description").orEmpty() }
                        .ifBlank { payload?.optString("message").orEmpty() }
                    val description = explicitDesc.ifBlank {
                        if (failedSub.isNotBlank()) {
                            "A ferramenta $toolName pediu permissão para executar ($failedSub)."
                        } else {
                            "A ferramenta $toolName pediu permissão para executar este comando."
                        }
                    }
                    val finalCommand = command.ifBlank { explicitDesc }.ifBlank { "Comando não informado pela ponte." }
                    StreamEvent.Approval(id = id, description = description, command = finalCommand)
                }
                "done" -> StreamEvent.Done
                "error" -> {
                    val msg = json?.optString("message").orEmpty()
                        .ifBlank { json?.optString("error").orEmpty() }
                        .ifBlank { payload?.optString("message").orEmpty() }
                        .ifBlank { rawData.ifBlank { "Erro durante a resposta do TermAI." } }
                    StreamEvent.Error(msg, isNetworkError = false)
                }
                else -> {
                    if (rawData == "[DONE]") {
                        StreamEvent.Done
                    } else if (rawData.isNotEmpty()) {
                        val tokenText = json?.optString("token")?.ifEmpty { json.optString("text") }
                        if (!tokenText.isNullOrEmpty()) StreamEvent.Token(tokenText) else null
                    } else {
                        null
                    }
                }
            }
        }

        private fun parseGatewayError(body: String?): GatewayErrorPayload? {
            val raw = body?.takeIf { it.isNotBlank() && it.length <= MAX_HTTP_ERROR_BODY_CHARS } ?: return null
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            return when (val error = root.opt("error")) {
                is JSONObject -> GatewayErrorPayload(
                    code = (error.opt("code") as? String)?.let(::normalizeGatewayErrorCode),
                    message = (error.opt("message") as? String)?.take(MAX_HTTP_ERROR_MESSAGE_CHARS),
                )
                is String -> GatewayErrorPayload(
                    code = normalizeGatewayErrorCode(error),
                    message = error.take(MAX_HTTP_ERROR_MESSAGE_CHARS),
                )
                else -> null
            }
        }

        private fun normalizeGatewayErrorCode(value: String?): String? {
            return value?.trim()?.lowercase()
                ?.replace(Regex("[^a-z0-9]+"), "_")
                ?.trim('_')
                ?.take(64)
                ?.takeIf { it.isNotBlank() && it.matches(Regex("^[a-z0-9_]+$")) }
        }

        private fun isUntrustedHostMessage(value: String?): Boolean {
            val message = value?.take(MAX_HTTP_ERROR_MESSAGE_CHARS) ?: return false
            return message.contains("host", ignoreCase = true) &&
                (message.contains("not trusted", ignoreCase = true) ||
                    message.contains("not allowed", ignoreCase = true))
        }

        private fun genericHttpError(code: Int): String = when (code) {
            401, 403 -> "A ponte recusou a solicitação (HTTP $code)."
            404 -> "Rota não encontrada na ponte (HTTP 404). Verifique a URL."
            429 -> "Muitas requisições em sequência (HTTP 429). Aguarde alguns segundos."
            in 500..599 -> "Erro interno na ponte do TermAI (HTTP $code)."
            else -> "Falha na ponte (HTTP $code)."
        }

        private fun relayHost(invite: RelayInvite): String = "gw-${invite.fingerprint.take(24)}.relay.invalid"

        private fun rememberRelayInvite(rawInvite: String) {
            val invite = RelayInvite.parse(rawInvite)
            val existing = relayInviteByGatewayId[invite.gatewayId]?.let { runCatching { RelayInvite.parse(it) }.getOrNull() }
            if (existing == null || invite.expiresAt > existing.expiresAt) {
                val canonical = invite.toUri()
                relayInviteByGatewayId[invite.gatewayId] = canonical
                relayInviteByHost[relayHost(invite)] = canonical
            }
        }

        fun isPairingCode(value: String): Boolean = value.matches(Regex("^[0-9]{6}$"))

        fun isRelayEndpoint(raw: String): Boolean {
            val normalized = normalizeBaseUrl(raw) ?: return false
            val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
            val host = uri.host?.lowercase().orEmpty()
            return uri.scheme == "https" && host.endsWith(".workers.dev") &&
                uri.userInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                (uri.rawPath.isNullOrBlank() || uri.rawPath == "/")
        }

        fun normalizeBaseUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed == "relay://saved") {
                val saved = relayInviteByGatewayId.values.firstOrNull() ?: return null
                val invite = runCatching { RelayInvite.parse(saved) }.getOrNull() ?: return null
                return "https://${relayHost(invite)}"
            }
            if (trimmed.startsWith("termai://pair?")) {
                val invite = runCatching { RelayInvite.parse(trimmed) }.getOrNull() ?: return null
                rememberRelayInvite(trimmed)
                return "https://${relayHost(invite)}"
            }
            val normalized = trimmed.trimEnd('/')
            if (!normalized.startsWith("https://") && !normalized.startsWith("http://")) return null
            return normalized
        }

        internal fun mapThinkingPhase(raw: String): String? {
            val t = raw.trim()
            if (t.isEmpty()) return null
            val low = t.lowercase()
            return when {
                "injet" in low || "preflight" in low || "memória" in low || "memoria" in low -> "Injetando memória"
                "requisit" in low || "request" in low || "enviando" in low -> "Requisitando"
                "pens" in low || "think" in low || "reason" in low -> "Pensando"
                "trabalh" in low || "work" in low || "tool" in low || "execut" in low -> "Trabalhando"
                else -> t.take(40)
            }
        }


        private fun extractToolDetail(vararg sources: JSONObject?): String {
            val directKeys = listOf("command", "cmd", "detail", "summary", "action", "path", "file", "query", "url")
            val containerKeys = listOf("args", "arguments", "input", "params", "parameters", "tool_input", "toolArgs")
            for (src in sources) {
                if (src == null) continue
                for (k in directKeys) {
                    val v = src.optString(k).trim()
                    if (v.isNotEmpty() && v != "null") return v
                }
                for (ck in containerKeys) {
                    val nestedObj = src.optJSONObject(ck)
                    if (nestedObj != null) {
                        for (k in directKeys) {
                            val v = nestedObj.optString(k).trim()
                            if (v.isNotEmpty() && v != "null") return v
                        }
                        val dumped = nestedObj.toString().trim()
                        if (dumped.isNotEmpty() && dumped != "{}") return dumped
                    }
                    val rawStr = src.optString(ck).trim()
                    if (rawStr.isNotEmpty() && rawStr != "null" && rawStr != "{}") {
                        if (rawStr.startsWith("{")) {
                            runCatching {
                                val parsed = JSONObject(rawStr)
                                for (k in directKeys) {
                                    val v = parsed.optString(k).trim()
                                    if (v.isNotEmpty() && v != "null") return v
                                }
                            }
                        }
                        return rawStr
                    }
                }
            }
            return ""
        }

        private fun inferToolSuccess(output: String, vararg sources: JSONObject?): Boolean? {
            for (src in sources) {
                if (src == null) continue
                if (src.has("isError")) return !src.optBoolean("isError", false)
                if (src.has("is_error")) return !src.optBoolean("is_error", false)
                if (src.has("success")) return src.optBoolean("success", true)
                if (src.has("ok")) return src.optBoolean("ok", true)
                if (src.has("exitCode")) return src.optInt("exitCode", 0) == 0
                if (src.has("exit_code")) return src.optInt("exit_code", 0) == 0
                val status = src.optString("status").lowercase().trim()
                if (status in listOf("error", "failed", "failure", "denied", "rejected", "cancelled")) return false
                if (status in listOf("ok", "success", "succeeded", "completed", "done")) return true
            }
            val lower = output.lowercase()
            if (lower.startsWith("erro") || lower.startsWith("error") ||
                lower.contains("permission denied") || lower.contains("permissão negada") ||
                lower.contains("recusad") || lower.contains("exit code 1") || lower.contains("failed")) {
                return false
            }
            return if (output.isNotBlank()) true else true
        }

        fun iconForTool(toolName: String): ToolIconType {
            val n = toolName.lowercase()
            return when {
                "exec" in n || "shell" in n || "bash" in n || "terminal" in n || "cmd" in n -> ToolIconType.TERMINAL
                "read" in n || "list" in n || "cat" in n -> ToolIconType.READ
                "write" in n || "create" in n -> ToolIconType.WRITE
                "edit" in n || "editor" in n || "patch" in n -> ToolIconType.EDIT
                "grep" in n || "search" in n || "find" in n || "glob" in n -> ToolIconType.SEARCH
                "web" in n || "fetch" in n || "http" in n || "curl" in n || "browser" in n -> ToolIconType.WEB
                "memor" in n || "memo" in n -> ToolIconType.MEMORY
                "subagent" in n || "agent" in n -> ToolIconType.SUBAGENT
                "todo" in n || "task" in n -> ToolIconType.TODO
                "calc" in n || "math" in n -> ToolIconType.CALCULATOR
                "build" in n || "compile" in n -> ToolIconType.BUILD
                "sql" in n || "db" in n || "psql" in n -> ToolIconType.DATABASE
                "s3" in n || "storage" in n || "backup" in n -> ToolIconType.STORAGE
                else -> ToolIconType.TERMINAL
            }
        }

        fun formatShortTime(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            // Extrai HH:mm de strings ISO-8601 (ex: 2026-12-19T14:32:05Z)
            val tIndex = trimmed.indexOf('T')
            if (tIndex >= 0 && trimmed.length >= tIndex + 6) {
                return trimmed.substring(tIndex + 1, tIndex + 6)
            }
            return trimmed.take(12)
        }


        internal fun parseActivityStatus(raw: String): ActivityStatus = when (raw.lowercase()) {
            "succeeded", "success", "ok" -> ActivityStatus.SUCCEEDED
            "failed", "error" -> ActivityStatus.FAILED
            "denied" -> ActivityStatus.DENIED
            "cancelled", "canceled" -> ActivityStatus.CANCELLED
            else -> ActivityStatus.RUNNING
        }

        internal fun parseActivitiesJson(body: String): List<ActivityTask> {
            val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
            val arr = root.optJSONArray("tasks") ?: return emptyList()
            val tasks = mutableListOf<ActivityTask>()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val stepsArr = t.optJSONArray("steps")
                val steps = mutableListOf<ActivityStep>()
                if (stepsArr != null) {
                    for (j in 0 until stepsArr.length()) {
                        val st = stepsArr.optJSONObject(j) ?: continue
                        val elapsed = if (st.has("elapsed_ms") && !st.isNull("elapsed_ms")) {
                            st.optLong("elapsed_ms")
                        } else {
                            null
                        }
                        steps += ActivityStep(
                            toolCallId = st.optString("tool_call_id").ifBlank { "step_$j" },
                            tool = st.optString("tool"),
                            activity = st.optString("activity"),
                            detail = st.optString("detail"),
                            output = st.optString("output"),
                            status = parseActivityStatus(st.optString("status")),
                            elapsedMs = elapsed,
                        )
                    }
                }
                tasks += ActivityTask(
                    runId = t.optString("run_id").ifBlank { "run_$i" },
                    taskTitle = t.optString("task_title"),
                    status = parseActivityStatus(t.optString("status")),
                    steps = steps,
                )
            }
            return tasks
        }

        internal fun parseRemoteConfig(body: String): RemoteTermAiConfig {
            val root = parseObjectOrEmpty(body)
            val flushObj = root.optJSONObject("flush") ?: JSONObject()
            val reqObj = root.optJSONObject("request") ?: JSONObject()
            val thinkObj = root.optJSONObject("thinking") ?: JSONObject()
            val hooksObj = root.optJSONObject("hooks") ?: JSONObject()
            val skillsObj = root.optJSONObject("skills") ?: JSONObject()
            val webObj = root.optJSONObject("web_tools") ?: JSONObject()
            val connObj = root.optJSONObject("connectors") ?: JSONObject()
            val toolsObj = root.optJSONObject("tools") ?: JSONObject()
            val subObj = root.optJSONObject("subagents") ?: JSONObject()

            val perms = buildList {
                val arr = hooksObj.optJSONArray("permissions") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isNotEmpty()) {
                        add(ToolPermissionItem(name = name, status = o.optString("status", "ask")))
                    }
                }
            }
            val bashPatterns = jsonStringList(hooksObj.optJSONArray("bash_patterns"))
            val globalSkills = parseSkillItems(skillsObj.optJSONArray("global"))
            val installedSkills = parseSkillItems(skillsObj.optJSONArray("installed"))
            val fallbackChain = jsonStringList(webObj.optJSONArray("fallback_chain")).ifEmpty {
                listOf("duckduckgo_search", "tavily_search", "google_grounding")
            }
            val toolItems = buildList {
                val arr = toolsObj.optJSONArray("items") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isNotEmpty()) {
                        add(
                            AgentToolItem(
                                name = name,
                                description = o.optString("description", ""),
                                enabled = o.optBoolean("enabled", true),
                            ),
                        )
                    }
                }
            }
            val subFallbacks = jsonStringList(subObj.optJSONArray("fallbacks"))
            val availableModels = buildList {
                val arr = root.optJSONArray("available_models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val ref = o.optString("ref").trim()
                    if (ref.isNotEmpty()) {
                        add(
                            AvailableModelItem(
                                ref = ref,
                                provider = o.optString("provider", ""),
                                id = o.optString("id", ref),
                            ),
                        )
                    }
                }
            }

            return RemoteTermAiConfig(
                flush = FlushConfig(
                    enabled = flushObj.optBoolean("enabled", true),
                    tokens = flushObj.optInt("tokens", 40000),
                    minTokens = flushObj.optInt("min_tokens", 5000),
                    defaultTokens = flushObj.optInt("default_tokens", 40000),
                ),
                request = RequestConfig(
                    timeout = reqObj.optInt("timeout", 180),
                    idleTimeout = reqObj.optInt("idle_timeout", 30),
                    maxRetries = reqObj.optInt("max_retries", 10),
                    retryMode = reqObj.optString("retry_mode", "exponential"),
                    retryMax = reqObj.optInt("retry_max", 30),
                    retryStatic = reqObj.optInt("retry_static", 5),
                    mode = reqObj.optString("mode", "stream"),
                    waitTimeout = reqObj.optInt("wait_timeout", 25),
                    reasoningEffort = reqObj.optString("reasoning_effort", "medium"),
                    fallbackTransparency = reqObj.optBoolean("fallback_transparency", false),
                ),
                thinking = ThinkingConfig(
                    enabled = thinkObj.optBoolean("enabled", false),
                    effort = thinkObj.optString("effort", "medium"),
                    mode = thinkObj.optString("mode", "expanded"),
                ),
                hooks = HooksConfig(
                    maxToolRetries = hooksObj.optInt("max_tool_retries", 3),
                    maxIter = hooksObj.optInt("max_iter", 20),
                    permissions = perms,
                    bashPatterns = bashPatterns,
                ),
                skills = SkillsConfig(
                    agentName = skillsObj.optString("agent_name", "main"),
                    global = globalSkills,
                    installed = installedSkills,
                ),
                webTools = WebToolsConfig(
                    enabled = webObj.optBoolean("enabled", false),
                    provider = webObj.optString("provider", "google_grounding"),
                    fallbackEnabled = webObj.optBoolean("fallback_enabled", false),
                    fallbackChain = fallbackChain,
                    hasGoogleKey = webObj.optBoolean("has_google_key", false),
                    googleKeyMasked = webObj.optString("google_key_masked", ""),
                    hasTavilyKey = webObj.optBoolean("has_tavily_key", false),
                    tavilyKeyMasked = webObj.optString("tavily_key_masked", ""),
                ),
                connectors = ConnectorsStatus(
                    status = connObj.optString("status", "in_development"),
                    label = connObj.optString("label", "Em desenvolvimento"),
                    detail = connObj.optString("detail", ""),
                ),
                tools = AgentToolsConfig(
                    agentName = toolsObj.optString("agent_name", "main"),
                    items = toolItems,
                ),
                subagents = SubagentsConfig(
                    primary = subObj.optString("primary", ""),
                    fallbacks = subFallbacks,
                ),
                availableModels = availableModels,
            )
        }

        private fun parseSkillItems(arr: JSONArray?): List<SkillItem> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                if (name.isNotEmpty()) {
                    add(SkillItem(name = name, description = o.optString("description", "")))
                }
            }
        }

        private fun jsonStringList(arr: JSONArray?): List<String> = buildList {
            if (arr == null) return@buildList
            for (i in 0 until arr.length()) {
                val v = arr.optString(i).trim()
                if (v.isNotEmpty()) add(v)
            }
        }

        fun buildFlushPayload(enabled: Boolean? = null, tokens: Int? = null): JSONObject =
            JSONObject().apply {
                put("section", "flush")
                if (enabled != null) put("enabled", enabled)
                if (tokens != null) put("tokens", tokens)
            }

        fun buildRequestPayload(config: RequestConfig): JSONObject =
            JSONObject().apply {
                put("section", "request")
                put("timeout", config.timeout)
                put("idle_timeout", config.idleTimeout)
                put("max_retries", config.maxRetries)
                put("retry_mode", config.retryMode)
                put("retry_max", config.retryMax)
                put("retry_static", config.retryStatic)
                put("mode", config.mode)
                put("wait_timeout", config.waitTimeout)
                put("reasoning_effort", config.reasoningEffort)
                put("fallback_transparency", config.fallbackTransparency)
            }

        fun buildThinkingPayload(
            enabled: Boolean? = null,
            effort: String? = null,
            mode: String? = null,
        ): JSONObject = JSONObject().apply {
            put("section", "thinking")
            if (enabled != null) put("enabled", enabled)
            if (effort != null) put("effort", effort)
            if (mode != null) put("mode", mode)
        }

        fun buildHooksPayload(maxToolRetries: Int? = null, maxIter: Int? = null): JSONObject =
            JSONObject().apply {
                put("section", "hooks")
                if (maxToolRetries != null) put("max_tool_retries", maxToolRetries)
                if (maxIter != null) put("max_iter", maxIter)
            }

        fun buildPermissionSetPayload(tool: String, status: String): JSONObject =
            JSONObject().apply {
                put("section", "permissions")
                put("action", "set")
                put("tool", tool)
                put("status", status)
            }

        fun buildPermissionAllowAllPayload(): JSONObject =
            JSONObject().apply {
                put("section", "permissions")
                put("action", "allow_all")
            }

        fun buildBashPatternPayload(action: String, pattern: String? = null): JSONObject =
            JSONObject().apply {
                put("section", "bash_patterns")
                put("action", action)
                if (!pattern.isNullOrBlank()) put("pattern", pattern.trim())
            }

        fun buildSkillPayload(action: String, name: String): JSONObject =
            JSONObject().apply {
                put("section", "skills")
                put("action", action)
                put("name", name.trim())
            }

        fun buildWebToolsPayload(
            enabled: Boolean? = null,
            provider: String? = null,
            fallbackEnabled: Boolean? = null,
            fallbackChain: List<String>? = null,
            googleKey: String? = null,
            tavilyKey: String? = null,
            clearGoogleKey: Boolean = false,
            clearTavilyKey: Boolean = false,
        ): JSONObject = JSONObject().apply {
            put("section", "web_tools")
            if (enabled != null) put("enabled", enabled)
            if (provider != null) put("provider", provider)
            if (fallbackEnabled != null) put("fallback_enabled", fallbackEnabled)
            if (fallbackChain != null) put("fallback_chain", JSONArray(fallbackChain))
            if (!googleKey.isNullOrBlank()) put("google_grounding_key", googleKey.trim())
            if (!tavilyKey.isNullOrBlank()) put("tavily_key", tavilyKey.trim())
            if (clearGoogleKey) put("clear_google_key", true)
            if (clearTavilyKey) put("clear_tavily_key", true)
        }

        fun buildToolTogglePayload(name: String, enabled: Boolean): JSONObject =
            JSONObject().apply {
                put("section", "tools")
                put("action", "set")
                put("name", name)
                put("enabled", enabled)
            }

        fun buildSubagentsPayload(primary: String, fallbacks: List<String>): JSONObject =
            JSONObject().apply {
                put("section", "subagents")
                put("primary", primary.trim())
                put("fallbacks", JSONArray(fallbacks.map { it.trim() }.filter { it.isNotEmpty() }))
            }


        fun parseAgentsJson(body: String): List<AgentInfo> {
            val arr = extractArray(body, "agents")
            val out = mutableListOf<AgentInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isNotEmpty()) {
                    out.add(AgentInfo(id = id, name = o.optString("name", id), workspace = o.optString("workspace", "")))
                }
            }
            return out
        }

        fun parseAgentFileJson(body: String): AgentFileData {
            val o = parseObjectOrEmpty(body)
            return AgentFileData(
                agentId = o.optString("agent_id", "main"),
                file = o.optString("file", ""),
                content = o.optString("content", ""),
                revision = o.optString("revision", ""),
            )
        }

        fun parseAgentAvatarJson(body: String, fallbackAgentId: String = "main"): AgentAvatarData {
            val obj = JSONObject(body.ifBlank { "{}" })
            return AgentAvatarData(
                agentId = obj.optString("agent_id", fallbackAgentId),
                isDefault = obj.optBoolean("is_default", true),
                ext = obj.optString("ext", ""),
                mime = obj.optString("mime", ""),
                sizeBytes = obj.optInt("size_bytes", 0),
                hash = obj.optString("hash", ""),
                dataBase64 = obj.optString("data_base64", ""),
                tooLargeForInline = obj.optBoolean("too_large_for_inline", false),
            )
        }

        fun parseAgentConflictJson(body: String): AgentSaveOutcome.Conflict? {
            val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
            val rev = o.optString("current_revision", "")
            val content = o.optString("current_content", "")
            return if (rev.isNotEmpty() || content.isNotEmpty()) {
                AgentSaveOutcome.Conflict(currentRevision = rev, currentContent = content)
            } else null
        }

        private fun parseObjectOrEmpty(body: String): JSONObject =
            runCatching { JSONObject(body.ifBlank { "{}" }) }.getOrDefault(JSONObject())

        private fun extractArray(body: String, wrapperKey: String): JSONArray {
            val trimmed = body.trim()
            if (trimmed.isEmpty()) return JSONArray()
            if (trimmed.startsWith("[")) {
                return runCatching { JSONArray(trimmed) }.getOrDefault(JSONArray())
            }
            val obj = parseObjectOrEmpty(trimmed)
            return obj.optJSONArray(wrapperKey) ?: JSONArray()
        }

        private val sharedConnectionPool = ConnectionPool(5, 5, TimeUnit.MINUTES)

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .retryOnConnectionFailure(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        private fun defaultStreamClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .retryOnConnectionFailure(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // SSE streaming sem timeout de leitura
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
