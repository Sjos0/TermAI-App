package com.example.data.account

/**
 * Tipos de erro distinguíveis no fluxo de conta multiusuário e conexão (CA-7).
 * Evita esconder 401, 403, 429 e 502/503 atrás de uma mensagem genérica única.
 */
enum class AccountAuthErrorKind {
    INVALID_EMAIL,
    INVALID_CODE_FORMAT,
    INVALID_OR_EXPIRED_CODE,
    TOO_MANY_ATTEMPTS,
    RATE_LIMITED,
    UNAUTHORIZED,
    REVOKED,
    EDGE_REJECTED,
    SERVER_OFFLINE,
    NETWORK_ERROR,
    UNKNOWN
}

data class AccountAuthError(
    val kind: AccountAuthErrorKind,
    val httpStatus: Int? = null,
    val retryAfterSeconds: Long? = null,
    val userMessage: String
)

sealed class AccountResult<out T> {
    data class Success<T>(val value: T) : AccountResult<T>()
    data class Failure(val error: AccountAuthError) : AccountResult<Nothing>()
}

enum class ChallengePurpose {
    LOGIN,
    SERVER_ENROLL
}

data class EmailChallengeAccepted(
    val challengeAccepted: Boolean,
    val expiresInSeconds: Long,
    val resendCooldownSeconds: Long,
    val message: String
)

data class AccountSession(
    val sessionId: String,
    val userId: String,
    val email: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String,
    val authEpoch: Long,
    val expiresAtEpochMs: Long
)

data class AccountDevice(
    val deviceId: String,
    val userId: String,
    val label: String,
    val createdAtEpochMs: Long,
    val lastSeenAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null
) {
    val isActive: Boolean get() = revokedAtEpochMs == null
}

data class AccountServer(
    val serverId: String,
    val userId: String,
    val label: String,
    val online: Boolean,
    val lastSeenAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null
) {
    val isActive: Boolean get() = revokedAtEpochMs == null
}

/**
 * Classifica códigos HTTP e códigos lógicos de erro em mensagens honestas
 * para usuários não técnicos (CA-7). Nunca inclui tokens ou códigos digitados.
 */
object AccountErrorClassifier {

    fun fromHttp(
        status: Int,
        errorCode: String? = null,
        retryAfterSeconds: Long? = null
    ): AccountAuthError {
        val normalized = errorCode?.trim()?.lowercase().orEmpty()
        return when {
            status == 401 && normalized in setOf(
                "invalid_or_expired_code",
                "code_expired",
                "code_already_used"
            ) -> AccountAuthError(
                kind = AccountAuthErrorKind.INVALID_OR_EXPIRED_CODE,
                httpStatus = status,
                userMessage = "Código inválido ou expirado. Peça um novo código por e-mail."
            )

            status == 401 && normalized == "revoked" -> AccountAuthError(
                kind = AccountAuthErrorKind.REVOKED,
                httpStatus = status,
                userMessage = "Este aparelho foi desconectado da conta. Entre novamente com seu e-mail."
            )

            status == 401 -> AccountAuthError(
                kind = AccountAuthErrorKind.UNAUTHORIZED,
                httpStatus = status,
                userMessage = "Sua sessão não é mais válida. Entre novamente com seu e-mail."
            )

            status == 403 && normalized == "revoked" -> AccountAuthError(
                kind = AccountAuthErrorKind.REVOKED,
                httpStatus = status,
                userMessage = "Acesso revogado para este aparelho ou servidor."
            )

            status == 403 -> AccountAuthError(
                kind = AccountAuthErrorKind.EDGE_REJECTED,
                httpStatus = status,
                userMessage = "A borda da rede recusou a conexão (HTTP 403). Aguarde um instante antes de tentar de novo."
            )

            status == 429 && normalized == "too_many_attempts" -> AccountAuthError(
                kind = AccountAuthErrorKind.TOO_MANY_ATTEMPTS,
                httpStatus = status,
                retryAfterSeconds = retryAfterSeconds,
                userMessage = "Muitas tentativas incorretas para este código. Solicite um novo código."
            )

            status == 429 -> {
                val waitText = if (retryAfterSeconds != null && retryAfterSeconds > 0) {
                    " Aguarde ${retryAfterSeconds}s antes de tentar novamente."
                } else {
                    " Aguarde um pouco antes de tentar novamente."
                }
                AccountAuthError(
                    kind = AccountAuthErrorKind.RATE_LIMITED,
                    httpStatus = status,
                    retryAfterSeconds = retryAfterSeconds,
                    userMessage = "Muitas solicitações seguidas.$waitText"
                )
            }

            status == 502 || status == 503 || status == 504 -> AccountAuthError(
                kind = AccountAuthErrorKind.SERVER_OFFLINE,
                httpStatus = status,
                userMessage = "Seu servidor está indisponível no momento (HTTP $status). O app vai tentar reconectar com calma."
            )

            else -> AccountAuthError(
                kind = AccountAuthErrorKind.UNKNOWN,
                httpStatus = status,
                userMessage = "Não foi possível concluir a operação (HTTP $status)."
            )
        }
    }

    fun networkError(): AccountAuthError = AccountAuthError(
        kind = AccountAuthErrorKind.NETWORK_ERROR,
        userMessage = "Sem conexão com a internet. Verifique sua rede e tente novamente."
    )
}
