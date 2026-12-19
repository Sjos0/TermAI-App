package com.example

import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.example.data.RelayInvite
import com.example.data.RelayProtocolClient
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
class RelayProtocolTest {
    @Test
    fun `invite parser validates WSS identity fingerprint and grant`() {
        val key = ByteArray(32) { it.toByte() }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it) }
        val payload = JSONObject()
            .put("version", 1)
            .put("relayUrl", "wss://relay.example.workers.dev/v1/connect")
            .put("gatewayId", "gw_test_12345678")
            .put("gatewayKey", encode(key))
            .put("fingerprint", fingerprint)
            .put("grant", "A".repeat(43))
            .put("expiresAt", System.currentTimeMillis() + 60_000)
        val invite = RelayInvite.parse("termai://pair?data=${encode(payload.toString().toByteArray())}")
        assertEquals("wss://relay.example.workers.dev/v1/connect?gateway_id=gw_test_12345678", invite.connectUrl())
        assertEquals(invite.grant, RelayInvite.parse(invite.toUri()).grant)
    }

    @Test
    fun `invite parser rejects non WSS relay and fingerprint mismatch`() {
        val key = ByteArray(32) { 7 }
        val payload = JSONObject()
            .put("version", 1)
            .put("relayUrl", "http://relay.example/v1/connect")
            .put("gatewayId", "gw_test_12345678")
            .put("gatewayKey", encode(key))
            .put("fingerprint", "0".repeat(64))
            .put("grant", "A".repeat(43))
            .put("expiresAt", System.currentTimeMillis() + 60_000)
        assertThrows(IllegalArgumentException::class.java) {
            RelayInvite.parse("termai://pair?data=${encode(payload.toString().toByteArray())}")
        }
    }

    @Test
    fun `Android client handshake verifies Ed25519 and decrypts connector AES GCM frame`() {
        val random = SecureRandom()
        val gatewayId = "gw_test_12345678"
        val signingKey = Ed25519PrivateKeyParameters(random)
        val gatewayPublic = signingKey.generatePublicKey().encoded
        val client = RelayProtocolClient(gatewayId, gatewayPublic)
        val clientFrame = client.clientHelloFrame()
        assertEquals(1, clientFrame[0].toInt())
        val clientHello = JSONObject(String(clientFrame, 1, clientFrame.size - 1, Charsets.UTF_8))
        val clientPublic = decode(clientHello.getString("ephemeralKey"))
        val clientNonce = decode(clientHello.getString("nonce"))

        val serverEphemeral = X25519PrivateKeyParameters(random)
        val serverPublic = serverEphemeral.generatePublicKey().encoded
        val serverNonce = ByteArray(32).also(random::nextBytes)
        val transcript = JSONObject()
            .put("version", 1)
            .put("gatewayId", gatewayId)
            .put("clientNonce", encode(clientNonce))
            .put("serverNonce", encode(serverNonce))
            .put("clientKey", encode(clientPublic))
            .put("serverKey", encode(serverPublic))
            .toString().toByteArray(Charsets.UTF_8)
        val signer = Ed25519Signer().apply {
            init(true, signingKey)
            update(transcript, 0, transcript.size)
        }
        val serverHello = JSONObject()
            .put("type", "server_hello")
            .put("version", 1)
            .put("ephemeralKey", encode(serverPublic))
            .put("nonce", encode(serverNonce))
            .put("signature", encode(signer.generateSignature()))
            .toString().toByteArray(Charsets.UTF_8)
        client.completeServerHandshake(byteArrayOf(1) + serverHello)

        val sharedSecret = ByteArray(32)
        serverEphemeral.generateSecret(X25519PublicKeyParameters(clientPublic, 0), sharedSecret, 0)
        val material = ByteArray(72)
        val salt = MessageDigest.getInstance("SHA-256").digest(transcript)
        HKDFBytesGenerator(SHA256Digest()).apply {
            init(HKDFParameters(sharedSecret, salt, "termai-relay-v1/session".toByteArray(Charsets.UTF_8)))
            generateBytes(material, 0, material.size)
        }
        val sequence = 0L
        val nonce = material.copyOfRange(68, 72) + ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(sequence).array()
        val aad = "termai-relay-v1\u0000$gatewayId\u0000s2c\u0000$sequence".toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(material.copyOfRange(32, 64), "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val relayPayload = JSONObject()
            .put("type", "relay.grant")
            .put("grant", "A".repeat(43))
            .put("expiresAt", System.currentTimeMillis() + 60_000)
            .toString()
        val encrypted = cipher.doFinal(relayPayload.toByteArray(Charsets.UTF_8))
        val serverFrame = byteArrayOf(2) + ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(sequence).array() + encrypted
        assertEquals("relay.grant", client.decryptJson(serverFrame).getString("type"))
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun decode(value: String): ByteArray = Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
