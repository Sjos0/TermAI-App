package com.example.data

import android.content.Context

class PreferencesStore(
    context: Context,
    private val secureTokenStore: TokenStorage = SecureTokenStore(context),
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var serverUrl: String
        get() = secureTokenStore.readServerUrl().ifBlank {
            prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL).orEmpty().ifBlank { DEFAULT_SERVER_URL }
        }
        set(value) {
            prefs.edit().putString(KEY_SERVER_URL, value.trim()).apply()
        }

    var accessToken: String
        get() = secureTokenStore.readToken()
        set(value) {
            saveAccessToken(value)
        }

    fun saveAccessToken(token: String): Boolean = secureTokenStore.saveToken(token)

    var hasConnectedOnce: Boolean
        get() = prefs.getBoolean(KEY_HAS_CONNECTED, false)
        set(value) {
            setConnectionValidated(value)
        }

    /**
     * Commits the validation marker synchronously so a process death cannot restore
     * a previous Gateway as connected while a different Gateway is being tested.
     */
    fun setConnectionValidated(validated: Boolean): Boolean =
        prefs.edit().putBoolean(KEY_HAS_CONNECTED, validated).commit()

    var bridgeVersion: String
        get() = prefs.getString(KEY_BRIDGE_VERSION, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_BRIDGE_VERSION, value).apply()
        }

    var lastLatencyMs: Int
        get() = prefs.getInt(KEY_LAST_LATENCY, 0)
        set(value) {
            prefs.edit().putInt(KEY_LAST_LATENCY, value).apply()
        }

    var isDarkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()
        }

    var fontSize: FontSizeOption
        get() = FontSizeOption.fromKey(prefs.getString(KEY_FONT_SIZE, FontSizeOption.MEDIUM.key))
        set(value) {
            prefs.edit().putString(KEY_FONT_SIZE, value.key).apply()
        }

    var notificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOTIFICATIONS_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NOTIFICATIONS_ENABLED, value).apply()
        }

    companion object {
        const val DEFAULT_SERVER_URL = "https://termai-relay.fariassamuel0000.workers.dev"
        private const val PREFS_NAME = "termai_remoto_prefs"
        private const val KEY_SERVER_URL = "bridge_url"
        private const val KEY_HAS_CONNECTED = "has_connected_once"
        private const val KEY_BRIDGE_VERSION = "bridge_version"
        private const val KEY_LAST_LATENCY = "last_latency_ms"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_FONT_SIZE = "font_size"
        private const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled"
    }
}
