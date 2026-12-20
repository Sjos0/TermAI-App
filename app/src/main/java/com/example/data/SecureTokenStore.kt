package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Armazena o token da ponte cifrado via Android Keystore (AES-256-GCM).
 * Nenhuma dependência externa pesada; compatível com minSdk 26 (Android 8+) e armeabi-v7a.
 * Nunca imprime token em logs.
 */
interface TokenStorage {
    fun saveToken(rawToken: String): Boolean
    fun readToken(): String
    fun saveRelayInvite(rawInvite: String): Boolean
    fun readRelayInvite(): String
    fun clearToken()
    fun clearRelayInvite()
}

class SecureTokenStore(context: Context) : TokenStorage {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun saveToken(rawToken: String): Boolean {
        val clean = rawToken.trim()
        if (clean.isEmpty()) return prefs.edit().remove(KEY_ENCRYPTED_TOKEN).commit()

        val secretKey = getOrCreateKey()
        if (secretKey == null) {
            prefs.edit().remove(KEY_ENCRYPTED_TOKEN).commit()
            return false
        }
        val payload = runCatching { encrypt(clean, secretKey) }.getOrNull()
        if (payload == null) {
            prefs.edit().remove(KEY_ENCRYPTED_TOKEN).commit()
            return false
        }

        val stored = PREFIX_ENC + payload
        if (!prefs.edit().putString(KEY_ENCRYPTED_TOKEN, stored).commit()) {
            prefs.edit().remove(KEY_ENCRYPTED_TOKEN).commit()
            return false
        }
        if (readToken() == clean) return true

        prefs.edit().remove(KEY_ENCRYPTED_TOKEN).commit()
        return false
    }

    override fun readToken(): String {
        val stored = prefs.getString(KEY_ENCRYPTED_TOKEN, null) ?: return ""
        return when {
            stored.startsWith(PREFIX_ENC) -> {
                val secretKey = getOrCreateKey() ?: return ""
                runCatching { decrypt(stored.removePrefix(PREFIX_ENC), secretKey) }.getOrDefault("")
            }
            stored.startsWith(LEGACY_PREFIX_RAW) -> {
                val legacyToken = runCatching {
                    val bytes = Base64.decode(stored.removePrefix(LEGACY_PREFIX_RAW), Base64.NO_WRAP)
                    String(bytes, StandardCharsets.UTF_8)
                }.getOrDefault("")
                if (legacyToken.isNotBlank() && saveToken(legacyToken)) legacyToken else {
                    prefs.edit().remove(KEY_ENCRYPTED_TOKEN).commit()
                    ""
                }
            }
            else -> ""
        }
    }

    /** Stores the rotating one-time relay grant and pinned gateway identity encrypted at rest. */
    override fun saveRelayInvite(rawInvite: String): Boolean {
        val clean = rawInvite.trim()
        if (clean.isEmpty()) {
            return prefs.edit().remove(KEY_RELAY_INVITE).commit()
            return true
        }
        val secretKey = getOrCreateKey()
        if (secretKey == null) {
            prefs.edit().remove(KEY_RELAY_INVITE).commit()
            return false
        }
        val payload = runCatching { encrypt(clean, secretKey) }.getOrNull()
        if (payload == null) {
            prefs.edit().remove(KEY_RELAY_INVITE).commit()
            return false
        }
        val stored = PREFIX_ENC + payload
        if (!prefs.edit().putString(KEY_RELAY_INVITE, stored).commit()) {
            prefs.edit().remove(KEY_RELAY_INVITE).commit()
            return false
        }
        if (readRelayInvite() == clean) return true
        prefs.edit().remove(KEY_RELAY_INVITE).commit()
        return false
    }

    override fun readRelayInvite(): String {
        val stored = prefs.getString(KEY_RELAY_INVITE, null) ?: return ""
        if (!stored.startsWith(PREFIX_ENC)) return ""
        val secretKey = getOrCreateKey() ?: return ""
        return runCatching { decrypt(stored.removePrefix(PREFIX_ENC), secretKey) }.getOrDefault("")
    }

    override fun clearToken() {
        prefs.edit().remove(KEY_ENCRYPTED_TOKEN).commit()
    }

    override fun clearRelayInvite() {
        prefs.edit().remove(KEY_RELAY_INVITE).commit()
    }

    private fun getOrCreateKey(): SecretKey? {
        return runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null)
            if (existing is SecretKey) return existing

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        }.getOrNull()
    }

    private fun encrypt(plainText: String, key: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    private fun decrypt(encoded: String, key: SecretKey): String {
        val parts = encoded.split(':', limit = 2)
        if (parts.size != 2) return ""
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    companion object {
        private const val PREFS_NAME = "termai_secure_prefs"
        private const val KEY_ENCRYPTED_TOKEN = "bridge_token_enc"
        private const val KEY_RELAY_INVITE = "relay_invite_enc"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "termai_remoto_token_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val PREFIX_ENC = "v1enc:"
        private const val LEGACY_PREFIX_RAW = "v1raw:"
    }
}
