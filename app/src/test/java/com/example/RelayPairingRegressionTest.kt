package com.example

import android.util.Base64
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.example.data.RelayInvite
import com.example.data.TermaiApi

@RunWith(RobolectricTestRunner::class)
class RelayPairingRegressionTest {
    @Test
    fun relayInviteRejectsExpiredAndOverlongGrants() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(key).joinToString("") { "%02x".format(it) }

        val now = 1_000_000L
        assertThrows(IllegalArgumentException::class.java) {
            RelayInvite.parse(
                invite(key, fingerprint, "A".repeat(43), now - 5 * 60 * 1000L - 1),
                nowMillis = now,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            RelayInvite.parse(invite(key, fingerprint, "A".repeat(129), 30_000L), nowMillis = 1_000L)
        }
    }

    @Test
    fun relayInviteAcceptsGrantWhenDeviceClockIsBehindServerWithinTolerance() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(key).joinToString("") { "%02x".format(it) }
        val serverNow = 1_000_000L
        val deviceNow = serverNow - 4 * 60 * 1000L
        val expiresAt = serverNow + 4 * 60 * 1000L

        val parsed = RelayInvite.parse(
            invite(key, fingerprint, "A".repeat(43), expiresAt),
            nowMillis = deviceNow,
        )

        assertTrue(parsed.expiresAt == expiresAt)
    }

    @Test
    fun relayInviteAcceptsGrantWhenDeviceClockIsAheadOfServerWithinTolerance() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(key).joinToString("") { "%02x".format(it) }
        val serverNow = 1_000_000L
        val deviceNow = serverNow + 2 * 60 * 1000L
        val expiresAt = serverNow + 60 * 1000L

        val parsed = RelayInvite.parse(
            invite(key, fingerprint, "A".repeat(43), expiresAt),
            nowMillis = deviceNow,
        )

        assertTrue(parsed.expiresAt == expiresAt)
    }

    @Test
    fun relayInviteStillRejectsExpiryBeyondClockSkewAllowance() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(key).joinToString("") { "%02x".format(it) }
        val now = 1_000_000L

        assertThrows(IllegalArgumentException::class.java) {
            RelayInvite.parse(
                invite(key, fingerprint, "A".repeat(43), now - 5 * 60 * 1000L - 1),
                nowMillis = now,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            RelayInvite.parse(
                invite(key, fingerprint, "A".repeat(43), now + 10 * 60 * 1000L + 1),
                nowMillis = now,
            )
        }
    }

    @Test
    fun relayPairingAcceptsOnlySixAsciiDigitsAndRecognizesOnlyWorkerRootHttpsUrl() {
        assertTrue(TermaiApi.isPairingCode("012345"))
        assertFalse(TermaiApi.isPairingCode("12345"))
        assertFalse(TermaiApi.isPairingCode("1234567"))
        assertFalse(TermaiApi.isPairingCode("12x456"))
        assertFalse(TermaiApi.isPairingCode("１２３４５６"))

        assertTrue(TermaiApi.isRelayEndpoint("https://termai-relay.example.workers.dev"))
        assertFalse(TermaiApi.isRelayEndpoint("http://termai-relay.example.workers.dev"))
        assertFalse(TermaiApi.isRelayEndpoint("https://termai-relay.example.workers.dev/api"))
        assertFalse(TermaiApi.isRelayEndpoint("https://user:pass@termai-relay.example.workers.dev"))
    }

    private fun invite(
        key: ByteArray,
        fingerprint: String,
        grant: String,
        expiresAt: Long,
    ): String {
        val payload = JSONObject()
            .put("version", 1)
            .put("relayUrl", "wss://relay.example.workers.dev/v1/connect")
            .put("gatewayId", "gw_test_12345678")
            .put("gatewayKey", encode(key))
            .put("fingerprint", fingerprint)
            .put("grant", grant)
            .put("expiresAt", expiresAt)
        return "termai://pair?data=${encode(payload.toString().toByteArray(Charsets.UTF_8))}"
    }

    private fun encode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
