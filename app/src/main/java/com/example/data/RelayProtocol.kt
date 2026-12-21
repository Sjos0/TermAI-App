package com.example.data

import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.json.JSONObject

/** Validated, one-time invitation received from the local TermAI connector. */
data class RelayInvite(
    val relayUrl: String,
    val gatewayId: String,
    val gatewayPublicKey: ByteArray,
    val fingerprint: String,
    val grant: String,
    val expiresAt: Long,
) {
    fun connectUrl(): String {
        val uri = URI(relayUrl)
        val path = if (uri.rawPath.isNullOrBlank() || uri.rawPath == "/") "/v1/connect" else uri.rawPath
        require(path == "/v1/connect" && uri.rawQuery == null) { "invalid_relay_endpoint" }
        val authority = uri.host + if (uri.port >= 0) ":${uri.port}" else ""
        return "wss://$authority$path?gateway_id=$gatewayId"
    }

    fun withGrant(nextGrant: String, nextExpiresAt: Long): RelayInvite =
        copy(grant = nextGrant, expiresAt = nextExpiresAt)

    fun toUri(): String {
        val payload = JSONObject()
            .put("version", 1)
            .put("relayUrl", relayUrl)
            .put("gatewayId", gatewayId)
            .put("gatewayKey", android.util.Base64.encodeToString(gatewayPublicKey, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING))
            .put("fingerprint", fingerprint)
            .put("grant", grant)
            .put("expiresAt", expiresAt)
            .toString()
        val encoded = android.util.Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        return "termai://pair?data=$encoded"
    }

    companion object {
        // The connector is the authority for grant expiry. This bounded allowance
        // compensates for independent device/server wall clocks; the relay still
        // rejects expired or already-consumed grants when they are redeemed.
        private const val MAX_CLOCK_SKEW_MS = 5 * 60 * 1000L
        private const val MAX_GRANT_TTL_MS = 5 * 60 * 1000L

        fun parse(raw: String, nowMillis: Long = System.currentTimeMillis()): RelayInvite {
            val uri = runCatching { URI(raw.trim()) }.getOrNull()
                ?: throw IllegalArgumentException("invalid_relay_invite")
            require(uri.scheme == "termai" && uri.host == "pair" && uri.rawFragment == null) {
                "invalid_relay_invite"
            }
            val data = uri.rawQuery.orEmpty().split('&')
                .firstOrNull { it.startsWith("data=") }
                ?.removePrefix("data=") ?: throw IllegalArgumentException("invite_data_missing")
            val payload = runCatching {
                JSONObject(String(android.util.Base64.decode(data, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING), Charsets.UTF_8))
            }.getOrNull() ?: throw IllegalArgumentException("invalid_invite_payload")
            require(payload.optInt("version") == 1) { "unsupported_invite_version" }
            val relay = payload.optString("relayUrl")
            val relayUri = runCatching { URI(relay) }.getOrNull()
                ?: throw IllegalArgumentException("invalid_relay_url")
            require(relayUri.scheme == "wss" && !relayUri.host.isNullOrBlank() && relayUri.userInfo == null && relayUri.rawFragment == null && relayUri.rawQuery == null && (relayUri.rawPath.isNullOrBlank() || relayUri.rawPath == "/" || relayUri.rawPath == "/v1/connect")) {
                "relay_requires_wss"
            }
            val gatewayId = payload.optString("gatewayId")
            require(gatewayId.matches(Regex("[A-Za-z0-9_-]{8,80}"))) { "invalid_gateway_id" }
            val key = decodeBase64Url(payload.optString("gatewayKey"), 32, "invalid_gateway_key")
            val fingerprint = payload.optString("fingerprint")
            val actualFingerprint = MessageDigest.getInstance("SHA-256").digest(key).joinToString("") { "%02x".format(it) }
            require(MessageDigest.isEqual(fingerprint.toByteArray(), actualFingerprint.toByteArray())) { "gateway_fingerprint_mismatch" }
            val grant = payload.optString("grant")
            require(grant.length in 40..128 && grant.matches(Regex("[A-Za-z0-9_-]+"))) { "invalid_relay_grant" }
            val expiresAt = payload.optLong("expiresAt", 0L)
            val earliestAcceptedExpiry = nowMillis - MAX_CLOCK_SKEW_MS
            val latestAcceptedExpiry = nowMillis + MAX_GRANT_TTL_MS + MAX_CLOCK_SKEW_MS
            require(expiresAt > earliestAcceptedExpiry && expiresAt <= latestAcceptedExpiry) {
                "relay_grant_expired"
            }
            return RelayInvite(relay.trimEnd('/'), gatewayId, key, fingerprint, grant, expiresAt)
        }

        private fun decodeBase64Url(value: String, expected: Int, error: String): ByteArray {
            val bytes = runCatching {
                android.util.Base64.decode(value, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
            }.getOrNull() ?: throw IllegalArgumentException(error)
            require(bytes.size == expected) { error }
            return bytes
        }
    }
}

/** Implements the v1 wire cryptography shared with relay/connector/src/crypto.mjs. */
class RelayProtocolClient(private val gatewayId: String, private val pinnedGatewayKey: ByteArray) {
    private val random = SecureRandom()
    private val ephemeral = X25519PrivateKeyParameters(random)
    private val clientPublic = ephemeral.generatePublicKey().encoded
    private val clientNonce = ByteArray(32).also(random::nextBytes)
    private var session: CryptoSession? = null

    init { require(pinnedGatewayKey.size == 32) { "invalid_pinned_gateway_key" } }

    fun clientHelloFrame(): ByteArray {
        val hello = JSONObject()
            .put("type", "client_hello")
            .put("version", 1)
            .put("ephemeralKey", encode(clientPublic))
            .put("nonce", encode(clientNonce))
            .toString()
            .toByteArray(Charsets.UTF_8)
        require(hello.size <= MAX_HANDSHAKE_BYTES - 1) { "handshake_too_large" }
        return byteArrayOf(FRAME_HANDSHAKE) + hello
    }

    @Synchronized
    fun completeServerHandshake(frame: ByteArray) {
        require(frame.size in 2..MAX_HANDSHAKE_BYTES && frame[0] == FRAME_HANDSHAKE) { "invalid_handshake_frame" }
        val hello = runCatching { JSONObject(String(frame, 1, frame.size - 1, Charsets.UTF_8)) }
            .getOrNull() ?: throw IllegalArgumentException("invalid_server_hello")
        require(hello.optString("type") == "server_hello" && hello.optInt("version") == 1) { "invalid_server_hello" }
        val serverPublic = decode(hello.optString("ephemeralKey"), 32, "invalid_server_ephemeral_key")
        val serverNonce = decode(hello.optString("nonce"), 32, "invalid_server_nonce")
        val signature = decode(hello.optString("signature"), 64, "invalid_server_signature")
        val transcript = transcript(gatewayId, clientNonce, serverNonce, clientPublic, serverPublic)
        val verifier = Ed25519Signer().apply {
            init(false, Ed25519PublicKeyParameters(pinnedGatewayKey, 0))
            update(transcript, 0, transcript.size)
        }
        require(verifier.verifySignature(signature)) { "gateway_identity_mismatch" }
        val sharedSecret = ByteArray(32)
        ephemeral.generateSecret(X25519PublicKeyParameters(serverPublic, 0), sharedSecret, 0)
        val material = ByteArray(72)
        val salt = MessageDigest.getInstance("SHA-256").digest(transcript)
        HKDFBytesGenerator(SHA256Digest()).apply {
            init(HKDFParameters(sharedSecret, salt, "termai-relay-v1/session".toByteArray(Charsets.UTF_8)))
            generateBytes(material, 0, material.size)
        }
        session = CryptoSession(gatewayId, material, isClient = true)
    }

    @Synchronized
    fun encryptJson(payload: JSONObject): ByteArray =
        (session ?: throw IllegalStateException("relay_handshake_required")).encrypt(payload.toString().toByteArray(Charsets.UTF_8))

    @Synchronized
    fun decryptJson(frame: ByteArray): JSONObject {
        val plaintext = (session ?: throw IllegalStateException("relay_handshake_required")).decrypt(frame)
        return JSONObject(String(plaintext, Charsets.UTF_8))
    }

    private class CryptoSession(private val gatewayId: String, material: ByteArray, isClient: Boolean) {
        private val sendKey = if (isClient) material.copyOfRange(0, 32) else material.copyOfRange(32, 64)
        private val receiveKey = if (isClient) material.copyOfRange(32, 64) else material.copyOfRange(0, 32)
        private val sendPrefix = if (isClient) material.copyOfRange(64, 68) else material.copyOfRange(68, 72)
        private val receivePrefix = if (isClient) material.copyOfRange(68, 72) else material.copyOfRange(64, 68)
        private val sendDirection = if (isClient) "c2s" else "s2c"
        private val receiveDirection = if (isClient) "s2c" else "c2s"
        private var sendSequence = 0L
        private var receiveSequence = 0L

        @Synchronized
        fun encrypt(plaintext: ByteArray): ByteArray {
            check(sendSequence >= 0L) { "send_sequence_exhausted" }
            val sequence = sendSequence++
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(sendKey, "AES"), GCMParameterSpec(128, nonce(sendPrefix, sequence)))
            cipher.updateAAD("termai-relay-v1\u0000$gatewayId\u0000$sendDirection\u0000$sequence".toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(plaintext)
            return byteArrayOf(FRAME_ENCRYPTED) + ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(sequence).array() + encrypted
        }

        @Synchronized
        fun decrypt(frame: ByteArray): ByteArray {
            require(frame.size >= 25 && frame[0] == FRAME_ENCRYPTED) { "invalid_encrypted_frame" }
            val sequence = ByteBuffer.wrap(frame, 1, 8).order(ByteOrder.BIG_ENDIAN).long
            require(sequence == receiveSequence) { "replay_or_out_of_order_frame" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(receiveKey, "AES"), GCMParameterSpec(128, nonce(receivePrefix, sequence)))
            cipher.updateAAD("termai-relay-v1\u0000$gatewayId\u0000$receiveDirection\u0000$sequence".toByteArray(Charsets.UTF_8))
            val plaintext = cipher.doFinal(frame, 9, frame.size - 9)
            receiveSequence += 1
            return plaintext
        }

        private fun nonce(prefix: ByteArray, sequence: Long): ByteArray =
            prefix + ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(sequence).array()

    }

    companion object {
        private const val FRAME_HANDSHAKE: Byte = 0x01
        private const val FRAME_ENCRYPTED: Byte = 0x02
        private const val MAX_HANDSHAKE_BYTES = 8192

        private fun encode(bytes: ByteArray): String =
            android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)

        private fun decode(value: String, expected: Int, error: String): ByteArray {
            val bytes = runCatching {
                android.util.Base64.decode(value, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
            }.getOrNull() ?: throw IllegalArgumentException(error)
            require(bytes.size == expected) { error }
            return bytes
        }

        private fun transcript(gatewayId: String, clientNonce: ByteArray, serverNonce: ByteArray, clientKey: ByteArray, serverKey: ByteArray): ByteArray =
            JSONObject()
                .put("version", 1)
                .put("gatewayId", gatewayId)
                .put("clientNonce", encode(clientNonce))
                .put("serverNonce", encode(serverNonce))
                .put("clientKey", encode(clientKey))
                .put("serverKey", encode(serverKey))
                .toString()
                .toByteArray(Charsets.UTF_8)
    }
}
