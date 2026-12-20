package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PreferencesStoreTest {
    @Test
    fun freshInstallUsesTheDedicatedPublicGatewayAsDefaultUrl() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = PreferencesStore(context, EmptyTokenStorage)

        assertEquals(
            "https://termai-gateway-sjos0-live.sg.viaduct.sh",
            preferences.serverUrl,
        )
    }

    private object EmptyTokenStorage : TokenStorage {
        override fun saveToken(rawToken: String) = true
        override fun readToken() = ""
        override fun saveConnection(serverUrl: String, rawToken: String, relayInvite: String?) = true
        override fun readServerUrl() = ""
        override fun saveRelayInvite(rawInvite: String) = true
        override fun readRelayInvite() = ""
        override fun clearToken() = Unit
        override fun clearRelayInvite() = Unit
    }
}
