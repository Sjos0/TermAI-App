package com.example

import com.example.data.AppRoute
import com.example.data.ConnectionAttempt
import com.example.data.ConnectionCoordinator
import com.example.data.GatewayConnectionApi
import com.example.data.MainTab
import com.example.data.TermAiUiState
import com.example.data.TermaiApi
import com.example.data.TokenStorage
import com.example.data.connectedToGateway
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionCoordinatorTest {
    @Test
    fun directPairingRestoresMatchingUrlAndBearerAfterProcessRecreation() = runBlocking {
        val durablePreferences = mutableMapOf<String, String>()
        val firstProcessStorage = FakeTokenStorage(durablePreferences)
        val api = FakeGatewayApi()
        val firstProcessCoordinator = ConnectionCoordinator(api, firstProcessStorage)

        val first = firstProcessCoordinator.connect("https://gateway.example", "012345")

        assertTrue(first is ConnectionAttempt.Failed)
        first as ConnectionAttempt.Failed
        assertEquals("https://gateway.example", first.serverUrl)
        assertEquals("bearer-issued-once", first.accessToken)
        assertEquals("https://gateway.example", firstProcessStorage.readServerUrl())
        assertEquals("bearer-issued-once", firstProcessStorage.readToken())
        assertEquals(1, api.pairCalls)
        assertEquals(listOf("https://gateway.example"), api.healthUrls)

        // A new storage/coordinator instance models Android process death and recreation.
        val restoredStorage = FakeTokenStorage(durablePreferences)
        assertEquals("https://gateway.example", restoredStorage.readServerUrl())
        assertEquals("bearer-issued-once", restoredStorage.readToken())
        val restoredProcessCoordinator = ConnectionCoordinator(api, restoredStorage)

        val retry = restoredProcessCoordinator.connect(
            restoredStorage.readServerUrl(),
            restoredStorage.readToken(),
        )

        assertTrue(retry is ConnectionAttempt.Connected)
        retry as ConnectionAttempt.Connected
        assertEquals("https://gateway.example", retry.serverUrl)
        assertEquals("bearer-issued-once", retry.accessToken)
        assertEquals(1, api.pairCalls)
        assertEquals(
            listOf("https://gateway.example", "https://gateway.example"),
            api.healthUrls,
        )
        assertEquals(listOf("bearer-issued-once", "bearer-issued-once"), api.healthTokens)
    }

    @Test
    fun relayPairingRestoresUrlBearerAndRotatedInviteTogetherAfterProcessRecreation() = runBlocking {
        val durablePreferences = mutableMapOf<String, String>()
        val updatedInvite = "termai://pair?invite=rotated"
        val api = FakeGatewayApi(
            relayPairingResult = TermaiApi.RelayPairingResult(
                accessToken = "relay-bearer-issued-once",
                updatedInviteUri = updatedInvite,
            ),
        )
        val firstProcessStorage = FakeTokenStorage(durablePreferences)
        val firstProcessCoordinator = ConnectionCoordinator(api, firstProcessStorage)

        val first = firstProcessCoordinator.connect("termai://pair?invite=initial", "654321")

        assertTrue(first is ConnectionAttempt.Failed)
        first as ConnectionAttempt.Failed
        assertEquals("relay://saved", first.serverUrl)
        assertEquals("relay-bearer-issued-once", first.accessToken)
        assertEquals("relay://saved", firstProcessStorage.readServerUrl())
        assertEquals("relay-bearer-issued-once", firstProcessStorage.readToken())
        assertEquals(updatedInvite, firstProcessStorage.readRelayInvite())
        assertEquals(1, api.relayPairCalls)
        assertEquals(listOf("relay://saved"), api.healthUrls)

        val restoredStorage = FakeTokenStorage(durablePreferences)
        assertEquals("relay://saved", restoredStorage.readServerUrl())
        assertEquals("relay-bearer-issued-once", restoredStorage.readToken())
        assertEquals(updatedInvite, restoredStorage.readRelayInvite())
        val restoredProcessCoordinator = ConnectionCoordinator(api, restoredStorage)

        val retry = restoredProcessCoordinator.connect(
            restoredStorage.readServerUrl(),
            restoredStorage.readToken(),
        )

        assertTrue(retry is ConnectionAttempt.Connected)
        retry as ConnectionAttempt.Connected
        assertEquals("relay://saved", retry.serverUrl)
        assertEquals("relay-bearer-issued-once", retry.accessToken)
        assertEquals(1, api.relayPairCalls)
        assertEquals(listOf("relay://saved", "relay://saved"), api.healthUrls)
    }

    @Test
    fun connectionStopsBeforeHealthWhenAtomicSecurePersistenceFails() = runBlocking {
        val storage = FakeTokenStorage(saveConnectionResult = false)
        val api = FakeGatewayApi()
        val coordinator = ConnectionCoordinator(api, storage)

        val result = coordinator.connect("https://gateway.example", "012345")

        assertTrue(result is ConnectionAttempt.Failed)
        result as ConnectionAttempt.Failed
        assertTrue(result.message.contains("armazenamento seguro"))
        assertEquals("bearer-issued-once", result.accessToken)
        assertEquals(1, api.pairCalls)
        assertTrue(api.healthUrls.isEmpty())
        assertEquals("", storage.readServerUrl())
        assertEquals("", storage.readToken())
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

    private class FakeTokenStorage(
        private val durableValues: MutableMap<String, String> = mutableMapOf(),
        private val saveConnectionResult: Boolean = true,
    ) : TokenStorage {
        override fun saveToken(rawToken: String): Boolean {
            durableValues[TOKEN_KEY] = rawToken.trim()
            return true
        }

        override fun readToken(): String = durableValues[TOKEN_KEY].orEmpty()

        override fun saveConnection(serverUrl: String, rawToken: String, relayInvite: String?): Boolean {
            if (!saveConnectionResult) return false
            durableValues[URL_KEY] = serverUrl.trim()
            durableValues[TOKEN_KEY] = rawToken.trim()
            if (relayInvite.isNullOrBlank()) {
                durableValues.remove(RELAY_INVITE_KEY)
            } else {
                durableValues[RELAY_INVITE_KEY] = relayInvite.trim()
            }
            return true
        }

        override fun readServerUrl(): String = durableValues[URL_KEY].orEmpty()

        override fun saveRelayInvite(rawInvite: String): Boolean {
            durableValues[RELAY_INVITE_KEY] = rawInvite.trim()
            return true
        }

        override fun readRelayInvite(): String = durableValues[RELAY_INVITE_KEY].orEmpty()

        override fun clearToken() {
            durableValues.remove(TOKEN_KEY)
        }

        override fun clearRelayInvite() {
            durableValues.remove(RELAY_INVITE_KEY)
        }

        private companion object {
            const val URL_KEY = "server_url"
            const val TOKEN_KEY = "access_token"
            const val RELAY_INVITE_KEY = "relay_invite"
        }
    }

    private class FakeGatewayApi(
        private val relayPairingResult: TermaiApi.RelayPairingResult? = null,
    ) : GatewayConnectionApi {
        var pairCalls = 0
        var relayPairCalls = 0
        val healthUrls = mutableListOf<String>()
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
        ): TermaiApi.Result<TermaiApi.RelayPairingResult> {
            relayPairCalls += 1
            return relayPairingResult?.let { TermaiApi.Result.Success(it) }
                ?: TermaiApi.Result.Error("Relay pairing is not used in this test")
        }

        override suspend fun health(
            baseUrl: String,
            token: String,
        ): TermaiApi.Result<TermaiApi.HealthResponse> {
            healthUrls += baseUrl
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
