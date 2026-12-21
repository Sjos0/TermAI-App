package com.example

import android.app.Application
import android.util.Base64
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppRoute
import com.example.data.GatewayConnectionApi
import com.example.data.MainTab
import com.example.data.TermAiUiState
import com.example.data.TermaiApi
import com.example.data.TokenStorage
import com.example.ui.theme.TermAiTheme
import com.example.viewmodel.TermAiViewModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.json.JSONObject
import java.security.MessageDigest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelayPairingNavigationUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun relayCodeIsPromotedBeforeHealthAndBearerRetryNavigatesRealAppToConversations() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        application.getSharedPreferences("termai_remoto_prefs", 0).edit().clear().commit()
        val storage = FakeTokenStorage()
        val gatewayApi = FakeGatewayConnectionApi()
        val viewModel = TermAiViewModel(
            application = application,
            gatewayConnectionApi = gatewayApi,
            tokenStorage = storage,
        )

        composeRule.setContent {
            val uiState = viewModel.uiState.collectAsState()
            TermAiTheme {
                TermAiAppRoot(uiState = uiState.value, viewModel = viewModel)
            }
        }
        composeRule.onNodeWithTag("connect_test_button").assertIsDisplayed()

        viewModel.updateServerUrl("https://termai-relay.fariassamuel0000.workers.dev")
        viewModel.updateAccessToken("012345")
        viewModel.connectAndTest()

        composeRule.waitUntil(timeoutMillis = 5_000) { gatewayApi.healthStarted.isCompleted }
        assertEquals("relay://saved", viewModel.uiState.value.connection.serverUrl)
        assertEquals("relay-issued-bearer", viewModel.uiState.value.connection.accessToken)
        assertEquals("relay-issued-bearer", storage.readToken())
        assertEquals(gatewayApi.updatedInviteUri, storage.readRelayInvite())
        assertTrue(viewModel.uiState.value.connection.isTesting)
        assertFalse(viewModel.uiState.value.connection.isConnected)
        assertEquals(1, gatewayApi.relayCodePairCalls)

        gatewayApi.releaseFirstHealth.complete(Unit)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            !viewModel.uiState.value.connection.isTesting
        }
        assertEquals("relay-issued-bearer", viewModel.uiState.value.connection.accessToken)
        assertTrue(viewModel.uiState.value.route is AppRoute.Connection)
        assertFalse(viewModel.uiState.value.connection.isConnected)

        // The second click reuses the bearer now held by the ViewModel; no code is posted again.
        viewModel.connectAndTest()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            viewModel.uiState.value.route == AppRoute.MainShell
        }
        composeRule.waitForIdle()

        assertEquals(1, gatewayApi.relayCodePairCalls)
        assertEquals(listOf("relay://saved", "relay://saved"), gatewayApi.healthUrls)
        assertEquals(listOf("relay-issued-bearer", "relay-issued-bearer"), gatewayApi.healthTokens)
        assertEquals(MainTab.CONVERSATIONS, viewModel.uiState.value.selectedTab)
        assertTrue(viewModel.uiState.value.connection.isConnected)
        composeRule.onNodeWithTag("conversations_list").assertIsDisplayed()
    }
}

private class FakeGatewayConnectionApi : GatewayConnectionApi {
    val updatedInviteUri = createValidInviteUri()
    val healthStarted = CompletableDeferred<Unit>()
    val releaseFirstHealth = CompletableDeferred<Unit>()
    var relayCodePairCalls = 0
    val healthUrls = mutableListOf<String>()
    val healthTokens = mutableListOf<String>()

    override suspend fun pairDirect(baseUrl: String, pairingCode: String): TermaiApi.Result<String> =
        TermaiApi.Result.Error("Direct pairing must not be used")

    override suspend fun pairViaRelay(
        inviteUri: String,
        pairingCode: String,
    ): TermaiApi.Result<TermaiApi.RelayPairingResult> =
        TermaiApi.Result.Error("QR invite pairing must not be used")

    override suspend fun pairViaRelayCode(
        relayBaseUrl: String,
        pairingCode: String,
    ): TermaiApi.Result<TermaiApi.RelayPairingResult> {
        relayCodePairCalls += 1
        assertTrue(TermaiApi.normalizeBaseUrl(updatedInviteUri) != null)
        assertEquals("https://termai-relay.fariassamuel0000.workers.dev", relayBaseUrl)
        assertEquals("012345", pairingCode)
        return TermaiApi.Result.Success(
            TermaiApi.RelayPairingResult(
                accessToken = "relay-issued-bearer",
                updatedInviteUri = updatedInviteUri,
            ),
        )
    }

    override suspend fun health(
        baseUrl: String,
        token: String,
    ): TermaiApi.Result<TermaiApi.HealthResponse> {
        healthUrls += baseUrl
        healthTokens += token
        healthStarted.complete(Unit)
        if (healthUrls.size == 1) {
            releaseFirstHealth.await()
            return TermaiApi.Result.Error("temporary health failure", isNetworkError = true)
        }
        return TermaiApi.Result.Success(
            TermaiApi.HealthResponse(ok = true, termaiVersion = "1.42.5", latencyMs = 12),
        )
    }
}

private class FakeTokenStorage : TokenStorage {
    private var token = ""
    private var serverUrl = ""
    private var relayInvite = ""

    override fun saveToken(rawToken: String): Boolean {
        token = rawToken
        return true
    }

    override fun readToken(): String = token

    override fun saveConnection(serverUrl: String, rawToken: String, relayInvite: String?): Boolean {
        this.serverUrl = serverUrl
        token = rawToken
        this.relayInvite = relayInvite.orEmpty()
        return true
    }

    override fun readServerUrl(): String = serverUrl

    override fun saveRelayInvite(rawInvite: String): Boolean {
        relayInvite = rawInvite
        return true
    }

    override fun readRelayInvite(): String = relayInvite

    override fun clearToken() {
        token = ""
    }

    override fun clearRelayInvite() {
        relayInvite = ""
    }
}

private fun createValidInviteUri(): String {
    val key = ByteArray(32) { (it + 1).toByte() }
    val fingerprint = MessageDigest.getInstance("SHA-256")
        .digest(key).joinToString("") { "%02x".format(it) }
    val payload = JSONObject()
        .put("version", 1)
        .put("relayUrl", "wss://relay.example.workers.dev/v1/connect")
        .put("gatewayId", "gw_test_12345678")
        .put("gatewayKey", Base64.encodeToString(key, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        .put("fingerprint", fingerprint)
        .put("grant", Base64.encodeToString(key, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        .put("expiresAt", System.currentTimeMillis() + 60_000L)
    val encoded = Base64.encodeToString(
        payload.toString().toByteArray(Charsets.UTF_8),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )
    return "termai://pair?data=$encoded"
}
