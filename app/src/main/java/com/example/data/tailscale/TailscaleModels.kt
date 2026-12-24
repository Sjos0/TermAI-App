package com.example.data.tailscale

/**
 * Modo de conexão suportado pelo TermAI App (Issue #39 — direção Tailscale-first).
 * - [TAILSCALE_PRIMARY]: caminho principal via URL privada MagicDNS/IP da tailnet, sem código obrigatório.
 * - [CODE_FALLBACK]: caminho reserva com código de pareamento quando fora da tailnet.
 */
enum class ConnectionMode {
    TAILSCALE_PRIMARY,
    CODE_FALLBACK
}

/**
 * Tipo de endereço privado aceito no modo Tailscale.
 */
enum class TailscaleEndpointKind {
    MAGIC_DNS,
    TAILSCALE_IPV4,
    TAILSCALE_IPV6
}

data class ValidatedTailscaleEndpoint(
    val normalizedUrl: String,
    val host: String,
    val port: Int,
    val tailnetId: String,
    val kind: TailscaleEndpointKind
)

enum class TailscaleErrorKind {
    INVALID_ADDRESS,
    INSECURE_HTTP_NOT_ALLOWED,
    PUBLIC_HOST_NOT_ALLOWED,
    TLS_CERTIFICATE_INVALID,
    TLS_HOSTNAME_MISMATCH,
    TLS_HANDSHAKE_FAILED,
    HOST_UNREACHABLE,
    NETWORK_ERROR,
    TIMEOUT,
    ACCESS_DENIED_OUTSIDE_TAILNET,
    AUTH_REQUIRED_FALLBACK,
    SERVER_OFFLINE,
    CROSS_TAILNET_FORBIDDEN,
    REVOKED,
    UNKNOWN
}

data class TailscaleConnectionError(
    val kind: TailscaleErrorKind,
    val httpStatus: Int? = null,
    val suggestCodeFallback: Boolean = false,
    val userMessage: String
)

sealed class TailscaleResult<out T> {
    data class Success<T>(val value: T) : TailscaleResult<T>()
    data class Failure(val error: TailscaleConnectionError) : TailscaleResult<Nothing>()
}

data class TailnetServer(
    val serverId: String,
    val tailnetId: String,
    val label: String,
    val endpointUrl: String,
    val online: Boolean,
    val lastSeenAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null
) {
    val isActive: Boolean get() = revokedAtEpochMs == null
}

data class TailnetDevice(
    val deviceId: String,
    val tailnetId: String,
    val label: String,
    val approvedByTailnet: Boolean,
    val createdAtEpochMs: Long,
    val lastSeenAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null
) {
    val isActive: Boolean get() = revokedAtEpochMs == null
}

data class TailnetSession(
    val sessionId: String,
    val tailnetId: String,
    val deviceId: String,
    val serverId: String,
    val mode: ConnectionMode,
    val endpointUrl: String,
    val authEpoch: Long,
    val createdAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null
) {
    val isActive: Boolean get() = revokedAtEpochMs == null
}

/**
 * Dados legados preservados durante migração segura (CA-8).
 * Nenhum dado anterior é apagado ao habilitar o caminho Tailscale-first.
 */
data class LegacyConnectionSnapshot(
    val serverUrl: String,
    val accessToken: String? = null
)

data class MigratedConnectionState(
    val preferredMode: ConnectionMode,
    val tailscaleUrl: String?,
    val fallbackSnapshot: LegacyConnectionSnapshot?
)
