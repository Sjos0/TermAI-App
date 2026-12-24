package com.example.data.account

import java.security.SecureRandom
import java.util.UUID

/**
 * Peça trocável de envio de e-mail (sem travar o app em domínio/provedor específico).
 * Em produção futura pode ser ligada a Resend, Gmail de teste ou Cloudflare Worker.
 */
fun interface EmailCodeSender {
    fun sendCode(email: String, code: String, expiresInSeconds: Long, purpose: ChallengePurpose)
}

/**
 * Contrato de autenticação multiusuário por e-mail + código de 6 dígitos (sem QR code).
 * Mantém isolamento por conta, rotação de sessão e revogação fina por aparelho/servidor.
 */
interface AccountAuthClient {
    fun requestCode(
        email: String,
        purpose: ChallengePurpose = ChallengePurpose.LOGIN
    ): AccountResult<EmailChallengeAccepted>

    fun verifyCode(
        email: String,
        code: String,
        deviceLabel: String,
        purpose: ChallengePurpose = ChallengePurpose.LOGIN
    ): AccountResult<AccountSession>

    fun refreshSession(refreshToken: String): AccountResult<AccountSession>

    fun listDevices(accessToken: String): AccountResult<List<AccountDevice>>

    fun listServers(accessToken: String): AccountResult<List<AccountServer>>

    fun revokeDevice(accessToken: String, deviceId: String): AccountResult<Unit>

    fun revokeAllSessions(accessToken: String): AccountResult<Unit>
}

/**
 * Implementação local em memória para desenvolvimento do app e testes automatizados
 * enquanto domínio/servidor de e-mail ainda não estão provisionados.
 *
 * Nunca armazena códigos de 6 dígitos em texto claro (apenas hash com salt).
 */
class LocalAccountAuthClient(
    private val emailSender: EmailCodeSender,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val codeGenerator: () -> String = { defaultSixDigitCode() },
    private val ttlSeconds: Long = EmailCodeValidator.DEFAULT_TTL_SECONDS,
    private val maxAttempts: Int = EmailCodeValidator.DEFAULT_MAX_ATTEMPTS,
    private val resendCooldownSeconds: Long = EmailCodeValidator.DEFAULT_RESEND_COOLDOWN_SECONDS,
    private val maxRequestsPerHour: Int = EmailCodeValidator.MAX_REQUESTS_PER_HOUR_PER_EMAIL,
    private val sessionTtlSeconds: Long = 15L * 60L
) : AccountAuthClient {

    private data class StoredChallenge(
        val emailNormalized: String,
        val purpose: ChallengePurpose,
        val saltHex: String,
        val codeHash: String,
        var attempts: Int = 0,
        val expiresAtMs: Long,
        var consumedAtMs: Long? = null,
        val createdAtMs: Long
    )

    private data class StoredUser(
        val userId: String,
        val emailNormalized: String,
        var authEpoch: Long = 1L
    )

    private data class StoredSession(
        val sessionId: String,
        val userId: String,
        val deviceId: String,
        var accessToken: String,
        var refreshToken: String,
        val authEpoch: Long,
        var expiresAtMs: Long,
        var revokedAtMs: Long? = null
    )

    private val usersByEmail = mutableMapOf<String, StoredUser>()
    private val usersById = mutableMapOf<String, StoredUser>()
    private val challengesByEmail = mutableMapOf<String, StoredChallenge>()
    private val requestTimestampsByEmail = mutableMapOf<String, MutableList<Long>>()
    private val devicesById = mutableMapOf<String, AccountDevice>()
    private val serversById = mutableMapOf<String, AccountServer>()
    private val sessionsById = mutableMapOf<String, StoredSession>()

    private val antiEnumerationMessage =
        "Se o e-mail for válido, enviamos um código de 6 dígitos. Verifique sua caixa de entrada."

    /**
     * Auxiliar exclusivo para testes de isolamento multiusuário (CA-3).
     */
    fun registerTestServer(userId: String, label: String, online: Boolean = true): AccountServer {
        val now = clockMs()
        val server = AccountServer(
            serverId = "srv-${UUID.randomUUID()}",
            userId = userId,
            label = label,
            online = online,
            lastSeenAtEpochMs = now
        )
        serversById[server.serverId] = server
        return server
    }

    override fun requestCode(
        email: String,
        purpose: ChallengePurpose
    ): AccountResult<EmailChallengeAccepted> {
        if (!EmailCodeValidator.isValidEmail(email)) {
            return AccountResult.Failure(
                AccountAuthError(
                    kind = AccountAuthErrorKind.INVALID_EMAIL,
                    httpStatus = 400,
                    userMessage = "Informe um endereço de e-mail válido."
                )
            )
        }

        val normalized = EmailCodeValidator.normalizeEmail(email)
        val now = clockMs()
        val history = requestTimestampsByEmail.getOrPut(normalized) { mutableListOf() }
        val oneHourAgo = now - 3_600_000L
        history.removeAll { it < oneHourAgo }

        val lastChallenge = challengesByEmail[normalized]
        if (lastChallenge != null) {
            val elapsedSec = (now - lastChallenge.createdAtMs) / 1000L
            if (elapsedSec < resendCooldownSeconds) {
                val wait = (resendCooldownSeconds - elapsedSec).coerceAtLeast(1L)
                return AccountResult.Failure(
                    AccountErrorClassifier.fromHttp(status = 429, retryAfterSeconds = wait)
                )
            }
        }

        if (history.size >= maxRequestsPerHour) {
            return AccountResult.Failure(
                AccountErrorClassifier.fromHttp(status = 429, retryAfterSeconds = 60L)
            )
        }

        val code = codeGenerator()
        require(EmailCodeValidator.isValidSixDigitCode(code)) {
            "Generated code must be exactly 6 ASCII digits"
        }

        val saltHex = randomSaltHex()
        val codeHash = EmailCodeValidator.hashCodeForStorage(saltHex, normalized, purpose, code)
        challengesByEmail[normalized] = StoredChallenge(
            emailNormalized = normalized,
            purpose = purpose,
            saltHex = saltHex,
            codeHash = codeHash,
            expiresAtMs = now + ttlSeconds * 1000L,
            createdAtMs = now
        )
        history.add(now)

        emailSender.sendCode(normalized, code, ttlSeconds, purpose)

        // Resposta idêntica para e-mail novo ou já cadastrado (anti-enumeração).
        return AccountResult.Success(
            EmailChallengeAccepted(
                challengeAccepted = true,
                expiresInSeconds = ttlSeconds,
                resendCooldownSeconds = resendCooldownSeconds,
                message = antiEnumerationMessage
            )
        )
    }

    override fun verifyCode(
        email: String,
        code: String,
        deviceLabel: String,
        purpose: ChallengePurpose
    ): AccountResult<AccountSession> {
        if (!EmailCodeValidator.isValidEmail(email)) {
            return AccountResult.Failure(
                AccountAuthError(
                    kind = AccountAuthErrorKind.INVALID_EMAIL,
                    httpStatus = 400,
                    userMessage = "Informe um endereço de e-mail válido."
                )
            )
        }
        if (!EmailCodeValidator.isValidSixDigitCode(code)) {
            return AccountResult.Failure(
                AccountAuthError(
                    kind = AccountAuthErrorKind.INVALID_CODE_FORMAT,
                    httpStatus = 400,
                    userMessage = "Digite os 6 dígitos do código enviado por e-mail."
                )
            )
        }

        val normalized = EmailCodeValidator.normalizeEmail(email)
        val now = clockMs()
        val challenge = challengesByEmail[normalized]
            ?: return AccountResult.Failure(
                AccountErrorClassifier.fromHttp(401, "invalid_or_expired_code")
            )

        if (challenge.purpose != purpose || challenge.consumedAtMs != null || now >= challenge.expiresAtMs) {
            return AccountResult.Failure(
                AccountErrorClassifier.fromHttp(401, "invalid_or_expired_code")
            )
        }

        if (challenge.attempts >= maxAttempts) {
            return AccountResult.Failure(
                AccountErrorClassifier.fromHttp(429, "too_many_attempts")
            )
        }

        val candidateHash = EmailCodeValidator.hashCodeForStorage(
            saltHex = challenge.saltHex,
            normalizedEmail = normalized,
            purpose = purpose,
            code = code.trim()
        )
        if (!EmailCodeValidator.constantTimeEquals(candidateHash, challenge.codeHash)) {
            challenge.attempts += 1
            return if (challenge.attempts >= maxAttempts) {
                challenge.consumedAtMs = now
                AccountResult.Failure(
                    AccountErrorClassifier.fromHttp(429, "too_many_attempts")
                )
            } else {
                AccountResult.Failure(
                    AccountErrorClassifier.fromHttp(401, "invalid_or_expired_code")
                )
            }
        }

        challenge.consumedAtMs = now

        val user = usersByEmail.getOrPut(normalized) {
            StoredUser(
                userId = "usr-${UUID.randomUUID()}",
                emailNormalized = normalized
            ).also { usersById[it.userId] = it }
        }

        val device = AccountDevice(
            deviceId = "dev-${UUID.randomUUID()}",
            userId = user.userId,
            label = deviceLabel.trim().ifEmpty { "Aparelho Android" },
            createdAtEpochMs = now,
            lastSeenAtEpochMs = now
        )
        devicesById[device.deviceId] = device

        val session = StoredSession(
            sessionId = "ses-${UUID.randomUUID()}",
            userId = user.userId,
            deviceId = device.deviceId,
            accessToken = "acc-${UUID.randomUUID()}",
            refreshToken = "ref-${UUID.randomUUID()}",
            authEpoch = user.authEpoch,
            expiresAtMs = now + sessionTtlSeconds * 1000L
        )
        sessionsById[session.sessionId] = session
        return AccountResult.Success(session.toPublic(user.emailNormalized))
    }

    override fun refreshSession(refreshToken: String): AccountResult<AccountSession> {
        val now = clockMs()
        val session = sessionsById.values.firstOrNull { it.refreshToken == refreshToken }
            ?: return AccountResult.Failure(AccountErrorClassifier.fromHttp(401))

        val user = usersById[session.userId]
            ?: return AccountResult.Failure(AccountErrorClassifier.fromHttp(401))
        val device = devicesById[session.deviceId]
            ?: return AccountResult.Failure(AccountErrorClassifier.fromHttp(401, "revoked"))

        if (session.revokedAtMs != null || device.revokedAtEpochMs != null || session.authEpoch != user.authEpoch) {
            return AccountResult.Failure(AccountErrorClassifier.fromHttp(401, "revoked"))
        }

        // Rotação de credenciais a cada renovação.
        session.accessToken = "acc-${UUID.randomUUID()}"
        session.refreshToken = "ref-${UUID.randomUUID()}"
        session.expiresAtMs = now + sessionTtlSeconds * 1000L
        devicesById[device.deviceId] = device.copy(lastSeenAtEpochMs = now)
        return AccountResult.Success(session.toPublic(user.emailNormalized))
    }

    override fun listDevices(accessToken: String): AccountResult<List<AccountDevice>> {
        val auth = resolveActiveSession(accessToken) ?: return unauthorizedOrRevoked(accessToken)
        val devices = devicesById.values
            .filter { it.userId == auth.userId }
            .sortedBy { it.createdAtEpochMs }
        return AccountResult.Success(devices)
    }

    override fun listServers(accessToken: String): AccountResult<List<AccountServer>> {
        val auth = resolveActiveSession(accessToken) ?: return unauthorizedOrRevoked(accessToken)
        val servers = serversById.values
            .filter { it.userId == auth.userId && it.isActive }
            .sortedBy { it.label }
        return AccountResult.Success(servers)
    }

    override fun revokeDevice(accessToken: String, deviceId: String): AccountResult<Unit> {
        val auth = resolveActiveSession(accessToken) ?: return unauthorizedOrRevoked(accessToken)
        val device = devicesById[deviceId]
        // Isolamento multiusuário: não permite revogar nem confirmar existência de aparelho de outro usuário.
        if (device == null || device.userId != auth.userId) {
            return AccountResult.Failure(
                AccountAuthError(
                    kind = AccountAuthErrorKind.REVOKED,
                    httpStatus = 404,
                    userMessage = "Aparelho não encontrado nesta conta."
                )
            )
        }
        val now = clockMs()
        devicesById[deviceId] = device.copy(revokedAtEpochMs = now)
        sessionsById.values
            .filter { it.userId == auth.userId && it.deviceId == deviceId }
            .forEach { it.revokedAtMs = now }
        return AccountResult.Success(Unit)
    }

    override fun revokeAllSessions(accessToken: String): AccountResult<Unit> {
        val auth = resolveActiveSession(accessToken) ?: return unauthorizedOrRevoked(accessToken)
        val user = usersById[auth.userId] ?: return AccountResult.Failure(AccountErrorClassifier.fromHttp(401))
        val now = clockMs()
        user.authEpoch += 1L
        sessionsById.values
            .filter { it.userId == user.userId }
            .forEach { it.revokedAtMs = now }
        return AccountResult.Success(Unit)
    }

    private fun resolveActiveSession(accessToken: String): StoredSession? {
        val now = clockMs()
        val session = sessionsById.values.firstOrNull { it.accessToken == accessToken } ?: return null
        val user = usersById[session.userId] ?: return null
        val device = devicesById[session.deviceId] ?: return null
        if (session.revokedAtMs != null) return null
        if (device.revokedAtEpochMs != null) return null
        if (session.authEpoch != user.authEpoch) return null
        if (now >= session.expiresAtMs) return null
        return session
    }

    private fun unauthorizedOrRevoked(accessToken: String): AccountResult.Failure {
        val session = sessionsById.values.firstOrNull { it.accessToken == accessToken }
        val isRevoked = session != null && (
            session.revokedAtMs != null ||
                devicesById[session.deviceId]?.revokedAtEpochMs != null ||
                (usersById[session.userId]?.authEpoch ?: session.authEpoch) != session.authEpoch
            )
        val error = if (isRevoked) {
            AccountErrorClassifier.fromHttp(401, "revoked")
        } else {
            AccountErrorClassifier.fromHttp(401)
        }
        return AccountResult.Failure(error)
    }

    private fun StoredSession.toPublic(email: String): AccountSession = AccountSession(
        sessionId = sessionId,
        userId = userId,
        email = email,
        deviceId = deviceId,
        accessToken = accessToken,
        refreshToken = refreshToken,
        authEpoch = authEpoch,
        expiresAtEpochMs = expiresAtMs
    )

    companion object {
        private val secureRandom = SecureRandom()

        private fun defaultSixDigitCode(): String {
            val number = secureRandom.nextInt(1_000_000)
            return number.toString().padStart(EmailCodeValidator.CODE_LENGTH, '0')
        }

        private fun randomSaltHex(): String {
            val bytes = ByteArray(16)
            secureRandom.nextBytes(bytes)
            return bytes.joinToString(separator = "") { "%02x".format(it) }
        }
    }
}
