package com.example.data.account

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Regras de validação e hash do código de uso único por e-mail (sem QR code).
 * Decisão de Samuel (2026-12-24): código numérico de 6 dígitos ASCII.
 */
object EmailCodeValidator {
    const val CODE_LENGTH: Int = 6
    const val DEFAULT_TTL_SECONDS: Long = 10L * 60L
    const val DEFAULT_MAX_ATTEMPTS: Int = 5
    const val DEFAULT_RESEND_COOLDOWN_SECONDS: Long = 60L
    const val MAX_REQUESTS_PER_HOUR_PER_EMAIL: Int = 3

    private val EMAIL_REGEX = Regex(
        "^[A-Za-z0-9.!#\$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$"
    )

    fun normalizeEmail(raw: String): String = raw.trim().lowercase()

    fun isValidEmail(raw: String): Boolean {
        val normalized = normalizeEmail(raw)
        return normalized.length in 5..254 && EMAIL_REGEX.matches(normalized)
    }

    /**
     * Aceita exclusivamente exatamente 6 dígitos ASCII ('0'..'9').
     * Rejeita espaços internos, letras, payloads de QR ou códigos mais curtos/longos.
     */
    fun isValidSixDigitCode(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length != CODE_LENGTH) return false
        return trimmed.all { it in '0'..'9' }
    }

    /**
     * Gera hash SHA-256 com salt + e-mail normalizado + finalidade para evitar
     * armazenamento do código em texto claro.
     */
    fun hashCodeForStorage(
        saltHex: String,
        normalizedEmail: String,
        purpose: ChallengePurpose,
        code: String
    ): String {
        val payload = "$saltHex:$normalizedEmail:${purpose.name}:$code"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString(separator = "") { "%02x".format(it) }
    }

    /**
     * Comparação em tempo constante para reduzir vazamento por timing.
     */
    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
