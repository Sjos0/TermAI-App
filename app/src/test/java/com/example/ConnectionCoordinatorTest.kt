package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ConnectionAttempt
import com.example.data.ConnectionCoordinator
import com.example.data.AppRoute
import com.example.data.MainTab
import com.example.data.TermAiUiState
import com.example.data.connectedToGateway
import com.example.data.GatewayConnectionApi
import com.example.data.PreferencesStore
import com.example.data.SecureTokenStore
import com.example.data.TermaiApi
import com.example.data.TokenStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ConnectionCoordinatorTest {
    @Test
    fun pairedBearerIsPersistedBeforeHealthAndReusedAfterNetworkFailure() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tokenStorage = FakeTokenStorage()
        val prefs = PreferencesStore(context, tokenStorage)
        val api = FakeGatewayApi()
        val coordinator = ConnectionCoordinator(api, prefs, tokenStorage)

        val first = coordinator.connect("https://gateway.example", "012345")
        assertTrue(first is ConnectionAttempt.Failed)
        first as ConnectionAttempt.Failed
        assertEquals("bearer-issued-once", first.accessToken)
        assertEquals("bearer-issued-once", prefs.accessToken)
        assertEquals(listOf("bearer-issued-once"), api.healthTokens)

        val second = coordinator.connect("https://gateway.example", first.accessToken)
        assertTrue(second is ConnectionAttempt.Connected)
        second as ConnectionAttempt.Connected
        assertEquals("bearer-issued-once", second.accessToken)
        assertEquals(1, api.pairCalls)
        assertEquals(listOf("bearer-issued-once", "bearer-issued-once"), api.healthTokens)
    }

    @Test
    fun connectionStopsBeforeHealthWhenSecureTokenPersistenceFails() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tokenStorage = FakeTokenStorage(saveTokenResult = false)
        val prefs = PreferencesStore(context, tokenStorage)
        val api = FakeGatewayApi()
        val coordinator = ConnectionCoordinator(api, prefs, tokenStorage)

        val result = coordinator.connect("https://gateway.example", "012345")

        assertTrue(result is ConnectionAttempt.Failed)
        result as ConnectionAttempt.Failed
        assertTrue(result.message.contains("armazenamento seguro"))
        assertEquals("bearer-issued-once", result.accessToken)
        assertEquals(0, api.healthTokens.size)
        assertEquals("", prefs.accessToken)
    }

    @Test
    fun successfulConnectionNavigatesToConversations() {
        val initial = TermAiUiState()
        val connected = initial.connectedToGateway(
            "https://gateway.example",
            "bearer-issued-once",
            TermaiApi.HealthResponse(ok = true, termaiVersion = "1.42.5", latencyMs = 12),
        )

        assertEquals(AppRoute.MainShell, connected.route)
        assertEquals(MainTab.CONVERSATIONS, connected.selectedTab)
        assertTrue(connected.connection.isConnected)
        assertEquals("bearer-issued-once", connected.connection.accessToken)
    }

    @Test
    fun secureTokenStoreNeverWritesLegacyBase64Fallback() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val stored = context.getSharedPreferences("termai_secure_prefs", Context.MODE_PRIVATE)
        stored.edit().clear().commit()
        val store = SecureTokenStore(context)

        val saved = store.saveToken("bearer-never-store-in-plain-text")

        val rawValue = stored.getString("bridge_token_enc", null)
        if (saved) {
            assertTrue(rawValue.orEmpty().startsWith("v1enc:"))
            assertEquals("bearer-never-store-in-plain-text", store.readToken())
        } else {
            assertEquals(null, rawValue)
            assertEquals("", store.readToken())
        }
        assertFalse(rawValue.orEmpty().startsWith("v1raw:"))
    }

    private class FakeTokenStorage(
        private val saveTokenResult: Boolean = true,
    ) : TokenStorage {
        private var token = ""
        private var relayInvite = ""

        override fun saveToken(rawToken: String): Boolean {
            if (!saveTokenResult) return false
            token = rawToken.trim()
            return true
        }

        override fun readToken(): String = token
        override fun saveRelayInvite(rawInvite: String): Boolean {
            relayInvite = rawInvite.trim()
            return true
        }
        override fun readRelayInvite(): String = relayInvite
        override fun clearToken() { token = "" }
        override fun clearRelayInvite() { relayInvite = "" }
    }

    private class FakeGatewayApi : GatewayConnectionApi {
        var pairCalls = 0
        val healthTokens = mutableListOf<String>()

        override suspend fun pairDirect(
            baseUrl: String,
            pairingCode: String,
        ): TermaiApi.Result<String> {
            pairCalls += 1
            return TermaiApi.Result.Success("bearer-issued-once")
        }

        override suspend fun pairViaRelay(
            inviteUri: String,
            pairingCode: String,
        ): TermaiApi.Result<TermaiApi.RelayPairingResult> =
            TermaiApi.Result.Error("Relay pairing is not used in this test")

        override suspend fun health(
            baseUrl: String,
            token: String,
        ): TermaiApi.Result<TermaiApi.HealthResponse> {
            healthTokens += token
            if (healthTokens.size == 1) {
                return TermaiApi.Result.Error("network unavailable", isNetworkError = true)
            }
            return TermaiApi.Result.Success(
                TermaiApi.HealthResponse(ok = true, termaiVersion = "1.42.5", latencyMs = 12),
            )
        }
    }
}
