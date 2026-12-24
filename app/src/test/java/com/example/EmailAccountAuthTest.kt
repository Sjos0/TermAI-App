package com.example

import com.example.data.account.AccountAuthErrorKind
import com.example.data.account.AccountErrorClassifier
import com.example.data.account.AccountResult
import com.example.data.account.ChallengePurpose
import com.example.data.account.EmailCodeValidator
import com.example.data.account.LocalAccountAuthClient
import com.example.data.account.ReconnectBackoffPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailAccountAuthTest {

    @Test
    fun validatorAcceptsSixAsciiDigitsAndRejectsInvalidFormatsOrQrPayloads() {
        assertTrue(EmailCodeValidator.isValidSixDigitCode("012345"))
        assertTrue(EmailCodeValidator.isValidSixDigitCode(" 987654 "))
        assertFalse(EmailCodeValidator.isValidSixDigitCode("12345"))
        assertFalse(EmailCodeValidator.isValidSixDigitCode("1234567"))
        assertFalse(EmailCodeValidator.isValidSixDigitCode("12a456"))
        assertFalse(EmailCodeValidator.isValidSixDigitCode("termai://pair?qr=123456"))
    }

    @Test
    fun validatorNormalizesAndChecksEmail() {
        assertEquals("user@example.com", EmailCodeValidator.normalizeEmail("  User@Example.COM "))
        assertTrue(EmailCodeValidator.isValidEmail("user@example.com"))
        assertFalse(EmailCodeValidator.isValidEmail("sem-arroba"))
        assertFalse(EmailCodeValidator.isValidEmail("a@b"))
    }

    @Test
    fun codeExpiresIsSingleUseAndBlocksAfterFiveFailedAttempts() {
        var nowMs = 1_000_000L
        var lastCode = ""
        val client = LocalAccountAuthClient(
            emailSender = { _, code, _, _ -> lastCode = code },
            clockMs = { nowMs },
            codeGenerator = { "482910" }
        )

        val req = client.requestCode("alice@example.com")
        assertTrue(req is AccountResult.Success)
        assertEquals("482910", lastCode)

        // 4 tentativas erradas -> 401
        repeat(4) {
            val bad = client.verifyCode("alice@example.com", "000000", "Moto G8 Play")
            assertTrue(bad is AccountResult.Failure)
            assertEquals(
                AccountAuthErrorKind.INVALID_OR_EXPIRED_CODE,
                (bad as AccountResult.Failure).error.kind
            )
        }

        // 5a tentativa errada invalida o desafio -> 429 TOO_MANY_ATTEMPTS
        val fifth = client.verifyCode("alice@example.com", "000000", "Moto G8 Play")
        assertTrue(fifth is AccountResult.Failure)
        assertEquals(
            AccountAuthErrorKind.TOO_MANY_ATTEMPTS,
            (fifth as AccountResult.Failure).error.kind
        )

        // Mesmo o código correto não passa mais depois de estourar o limite
        val afterLock = client.verifyCode("alice@example.com", "482910", "Moto G8 Play")
        assertTrue(afterLock is AccountResult.Failure)

        // Reenvio imediato é barrado pelo cooldown de 60s
        val tooSoon = client.requestCode("alice@example.com")
        assertTrue(tooSoon is AccountResult.Failure)
        assertEquals(AccountAuthErrorKind.RATE_LIMITED, (tooSoon as AccountResult.Failure).error.kind)

        // Avança 61s, pede novo código e valida uso único
        nowMs += 61_000L
        assertTrue(client.requestCode("alice@example.com") is AccountResult.Success)
        val ok = client.verifyCode("alice@example.com", "482910", "Moto G8 Play")
        assertTrue(ok is AccountResult.Success)

        val reused = client.verifyCode("alice@example.com", "482910", "Outro aparelho")
        assertTrue(reused is AccountResult.Failure)
        assertEquals(
            AccountAuthErrorKind.INVALID_OR_EXPIRED_CODE,
            (reused as AccountResult.Failure).error.kind
        )

        // Expiração após TTL de 10 minutos
        nowMs += 61_000L
        assertTrue(client.requestCode("alice@example.com") is AccountResult.Success)
        nowMs += (EmailCodeValidator.DEFAULT_TTL_SECONDS + 1L) * 1000L
        val expired = client.verifyCode("alice@example.com", "482910", "Moto G8 Play")
        assertTrue(expired is AccountResult.Failure)
        assertEquals(
            AccountAuthErrorKind.INVALID_OR_EXPIRED_CODE,
            (expired as AccountResult.Failure).error.kind
        )
    }

    @Test
    fun antiEnumerationReturnsIdenticalMessageForNewAndExistingAccounts() {
        val client = LocalAccountAuthClient(
            emailSender = { _, _, _, _ -> },
            codeGenerator = { "123456" }
        )

        val first = client.requestCode("nova@example.com") as AccountResult.Success
        client.verifyCode("nova@example.com", "123456", "Phone")
        val existing = client.requestCode("outra@example.com") as AccountResult.Success

        assertEquals(first.value.message, existing.value.message)
    }

    @Test
    fun multiUserIsolationAndFineGrainedRevocation() {
        var nowMs = 5_000_000L
        val sentCodes = mutableMapOf<String, String>()
        val client = LocalAccountAuthClient(
            emailSender = { email, code, _, _ -> sentCodes[email] = code },
            clockMs = { nowMs }
        )

        // Usuário A com dois aparelhos
        client.requestCode("alice@example.com", ChallengePurpose.LOGIN)
        val alicePhone1 = (client.verifyCode("alice@example.com", sentCodes["alice@example.com"]!!, "Alice G8") as AccountResult.Success).value
        nowMs += 61_000L
        client.requestCode("alice@example.com", ChallengePurpose.LOGIN)
        val alicePhone2 = (client.verifyCode("alice@example.com", sentCodes["alice@example.com"]!!, "Alice Tablet") as AccountResult.Success).value

        // Usuário B com um aparelho
        client.requestCode("bob@example.com", ChallengePurpose.LOGIN)
        val bobPhone = (client.verifyCode("bob@example.com", sentCodes["bob@example.com"]!!, "Bob Phone") as AccountResult.Success).value

        val aliceServer = client.registerTestServer(alicePhone1.userId, "Servidor Alice")
        val bobServer = client.registerTestServer(bobPhone.userId, "Servidor Bob")

        // Isolamento estrito de servidores (CA-3)
        val aliceServers = (client.listServers(alicePhone1.accessToken) as AccountResult.Success).value
        val bobServers = (client.listServers(bobPhone.accessToken) as AccountResult.Success).value
        assertEquals(listOf(aliceServer.serverId), aliceServers.map { it.serverId })
        assertEquals(listOf(bobServer.serverId), bobServers.map { it.serverId })

        // Usuário A não pode revogar aparelho do Usuário B
        val crossRevoke = client.revokeDevice(alicePhone1.accessToken, bobPhone.deviceId)
        assertTrue(crossRevoke is AccountResult.Failure)

        // Revogar aparelho 1 de Alice derruba apenas ele; aparelho 2 segue ativo (CA-6)
        assertTrue(client.revokeDevice(alicePhone1.accessToken, alicePhone1.deviceId) is AccountResult.Success)
        val phone1Check = client.listServers(alicePhone1.accessToken)
        assertTrue(phone1Check is AccountResult.Failure)
        assertEquals(AccountAuthErrorKind.REVOKED, (phone1Check as AccountResult.Failure).error.kind)
        assertTrue(client.listServers(alicePhone2.accessToken) is AccountResult.Success)

        // Rotação de refresh token funciona para aparelho ativo
        val rotated = (client.refreshSession(alicePhone2.refreshToken) as AccountResult.Success).value
        assertNotEquals(alicePhone2.accessToken, rotated.accessToken)
        assertNotEquals(alicePhone2.refreshToken, rotated.refreshToken)

        // Revogação em massa incrementa authEpoch e derruba sessões antigas
        assertTrue(client.revokeAllSessions(rotated.accessToken) is AccountResult.Success)
        val afterEpochBump = client.listServers(rotated.accessToken)
        assertTrue(afterEpochBump is AccountResult.Failure)
        assertEquals(AccountAuthErrorKind.REVOKED, (afterEpochBump as AccountResult.Failure).error.kind)
    }

    @Test
    fun errorClassifierDistinguishes401_403_429_503AndNetwork() {
        assertEquals(
            AccountAuthErrorKind.INVALID_OR_EXPIRED_CODE,
            AccountErrorClassifier.fromHttp(401, "invalid_or_expired_code").kind
        )
        assertEquals(
            AccountAuthErrorKind.EDGE_REJECTED,
            AccountErrorClassifier.fromHttp(403).kind
        )
        assertEquals(
            AccountAuthErrorKind.RATE_LIMITED,
            AccountErrorClassifier.fromHttp(429, retryAfterSeconds = 45).kind
        )
        assertEquals(
            AccountAuthErrorKind.SERVER_OFFLINE,
            AccountErrorClassifier.fromHttp(503).kind
        )
        assertEquals(
            AccountAuthErrorKind.NETWORK_ERROR,
            AccountErrorClassifier.networkError().kind
        )
    }

    @Test
    fun reconnectBackoffGrowsCapsAppliesJitterAndResets() {
        val policy = ReconnectBackoffPolicy(
            initialDelayMs = 2_000L,
            maxDelayMs = 60_000L,
            multiplier = 2.0,
            jitterRatio = 0.2,
            randomUnit = { 0.5 } // jitter neutro para asserção determinística
        )

        assertEquals(2_000L, policy.nextDelayMs())
        assertEquals(4_000L, policy.nextDelayMs())
        assertEquals(8_000L, policy.nextDelayMs())
        assertEquals(16_000L, policy.nextDelayMs())
        assertEquals(32_000L, policy.nextDelayMs())
        assertEquals(60_000L, policy.nextDelayMs())
        assertEquals(60_000L, policy.nextDelayMs())

        policy.reset()
        assertEquals(0, policy.currentAttempt())
        assertEquals(2_000L, policy.nextDelayMs())
    }
}
