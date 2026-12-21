package com.example

import com.example.data.AppRoute
import com.example.data.ConnectionAttempt
import com.example.data.ConnectionCoordinator
import com.example.data.ConnectionState
import com.example.data.ConnectionValidationState
import com.example.data.GatewayConnectionApi
import com.example.data.MainTab
import com.example.data.TermAiUiState
import com.example.data.TermaiApi
import com.example.data.TokenStorage
import com.example.data.connectedToGateway
import com.example.data.restoreSavedConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun directPairingPromotesBearerIntoObservableUiStateBeforeHealthCompletes() = runBlocking {
        val healthStarted = CompletableDeferred<Unit>()
        val allowHealthToFinish = CompletableDeferred<Unit>()
        val storage = FakeTokenStorage()
        val api = FakeGatewayApi(
            healthStarted = healthStarted,
            allowHealthToFinish = allowHealthToFinish,
        )
        val coordinator = ConnectionCoordinator(api, storage)
        val uiState = MutableStateFlow(
            TermAiUiState().copy(
                connection = ConnectionState(
                    serverUrl = "https://gateway.example",
                    accessToken = "012345",
                    isTesting = true,
                ),
            ),
        )

        val attempt = async {
            coordinator.connect("https://gateway.example", "012345") { effectiveUrl, effectiveToken ->
                uiState.value = uiState.value.copy(
                    connection = uiState.value.connection.copy(
                        serverUrl = effectiveUrl,
                        accessToken = effectiveToken,
                        isTesting = true,
                        isConnected = false,
                        errorMessage = null,
                    ),
                )
            }
        }

        // The fake health request is now suspended. The UI must already hold the
        // bearer returned by pairing, never the consumed six-digit code.
        healthStarted.await()
        assertEquals("bearer-issued-once", uiState.value.connection.accessToken)
        assertEquals("https://gateway.example", uiState.value.connection.serverUrl)
        assertTrue(uiState.value.connection.isTesting)
        assertFalse(uiState.value.connection.isConnected)
        assertFalse(attempt.isCompleted)
        assertEquals(1, api.pairCalls)
        assertEquals("bearer-issued-once", storage.readToken())

        allowHealthToFinish.complete(Unit)
        val result = attempt.await()
        assertTrue(result is ConnectionAttempt.Failed)
        assertEquals("bearer-issued-once", uiState.value.connection.accessToken)
        assertEquals(1, api.pairCalls)
    }

    @Test
    fun relayCodePairingNeedsNoQrAndRestoresInviteAndBearerAfterProcessRecreation() = runBlocking {
        val durablePreferences = mutableMapOf<String, String>()
        val updatedInvite = "termai://pair?invite=from-code"
        val api = FakeGatewayApi(
            relayCodePairingResult = TermaiApi.RelayPairingResult(
                accessToken = "relay-code-bearer",
                updatedInviteUri = updatedInvite,
            ),
        )
        val firstStorage = FakeTokenStorage(durablePreferences)
        val firstCoordinator = ConnectionCoordinator(api, firstStorage)

        val first = firstCoordinator.connect(
            "https://termai-relay.fariassamuel0000.workers.dev",
            "012345",
        )

        assertTrue(first is ConnectionAttempt.Failed)
        first as ConnectionAttempt.Failed
        assertEquals("relay://saved", first.serverUrl)
        assertEquals("relay-code-bearer", first.accessToken)
        assertEquals("relay://saved", firstStorage.readServerUrl())
        assertEquals("relay-code-bearer", firstStorage.readToken())
        assertEquals(updatedInvite, firstStorage.readRelayInvite())
        assertEquals(1, api.relayCodePairCalls)
        assertEquals(0, api.relayPairCalls)
        assertEquals(0, api.pairCalls)

        val restored = FakeTokenStorage(durablePreferences)
        val retry = ConnectionCoordinator(api, restored).connect(
            restored.readServerUrl(),
            restored.readToken(),
        )
        assertTrue(retry is ConnectionAttempt.Connected)
        retry as ConnectionAttempt.Connected
        assertEquals("relay://saved", retry.serverUrl)
        assertEquals("relay-code-bearer", retry.accessToken)
        assertEquals(1, api.relayCodePairCalls)
        assertEquals(updatedInvite, restored.readRelayInvite())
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
    fun failedNewPairingInvalidatesPreviousConnectionValidationAcrossProcessRecreation() = runBlocking {
        val durableValidation = FakeConnectionValidationStorage(validated = true)
        val firstProcessValidation = ConnectionValidationState(
            isValidated = durableValidation::read,
            persistValidation = durableValidation::write,
        )
        val previousStartupState = TermAiUiState().restoreSavedConnection(
            "https://old-gateway.example",
            "old-bearer",
            firstProcessValidation,
        )
        assertTrue(previousStartupState.connection.isConnected)
        assertEquals(AppRoute.MainShell, previousStartupState.route)

        // The ViewModel invalidates the previous success marker before probing a new Gateway.
        assertTrue(firstProcessValidation.invalidateBeforeAttempt())

        val durableCredentials = mutableMapOf<String, String>()
        val storage = FakeTokenStorage(durableCredentials)
        val api = FakeGatewayApi()
        val coordinator = ConnectionCoordinator(api, storage)
        val firstAttempt = coordinator.connect("https://new-gateway.example", "012345")

        assertTrue(firstAttempt is ConnectionAttempt.Failed)
        firstAttempt as ConnectionAttempt.Failed
        assertEquals("https://new-gateway.example", firstAttempt.serverUrl)
        assertEquals("bearer-issued-once", firstAttempt.accessToken)
        assertEquals("https://new-gateway.example", storage.readServerUrl())
        assertEquals("bearer-issued-once", storage.readToken())
        assertEquals(1, api.pairCalls)

        // A new ViewModel validation adapter sees the same durable false marker.
        val recreatedProcessValidation = ConnectionValidationState(
            isValidated = durableValidation::read,
            persistValidation = durableValidation::write,
        )
        val recreatedStartupState = TermAiUiState().restoreSavedConnection(
            storage.readServerUrl(),
            storage.readToken(),
            recreatedProcessValidation,
        )
        assertFalse(recreatedStartupState.connection.isConnected)
        assertTrue(recreatedStartupState.route is AppRoute.Connection)
        assertEquals("https://new-gateway.example", recreatedStartupState.connection.serverUrl)
        assertEquals("bearer-issued-once", recreatedStartupState.connection.accessToken)

        // Retry the persisted bearer: only health is called, and a successful probe
        // is the sole operation allowed to make the connection restorable again.
        val retry = coordinator.connect(storage.readServerUrl(), storage.readToken())
        assertTrue(retry is ConnectionAttempt.Connected)
        assertEquals(1, api.pairCalls)
        assertEquals(
            listOf("bearer-issued-once", "bearer-issued-once"),
            api.healthTokens,
        )
        assertTrue(recreatedProcessValidation.markValidated())

        val nextProcessValidation = ConnectionValidationState(
            isValidated = durableValidation::read,
            persistValidation = durableValidation::write,
        )
        val nextStartupState = TermAiUiState().restoreSavedConnection(
            storage.readServerUrl(),
            storage.readToken(),
            nextProcessValidation,
        )
        assertTrue(nextStartupState.connection.isConnected)
        assertEquals(AppRoute.MainShell, nextStartupState.route)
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

    private class FakeConnectionValidationStorage(var validated: Boolean) {
        fun read(): Boolean = validated

        fun write(value: Boolean): Boolean {
            validated = value
            return true
        }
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
        private val relayCodePairingResult: TermaiApi.RelayPairingResult? = null,
        private val healthStarted: CompletableDeferred<Unit>? = null,
        private val allowHealthToFinish: CompletableDeferred<Unit>? = null,
    ) : GatewayConnectionApi {
        var pairCalls = 0
        var relayPairCalls = 0
        var relayCodePairCalls = 0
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

        override suspend fun pairViaRelayCode(
            relayBaseUrl: String,
            pairingCode: String,
        ): TermaiApi.Result<TermaiApi.RelayPairingResult> {
            relayCodePairCalls += 1
            assertEquals("https://termai-relay.fariassamuel0000.workers.dev", relayBaseUrl)
            assertEquals("012345", pairingCode)
            return relayCodePairingResult?.let { TermaiApi.Result.Success(it) }
                ?: TermaiApi.Result.Error("Relay code pairing is not used in this test")
        }

        override suspend fun health(
            baseUrl: String,
            token: String,
        ): TermaiApi.Result<TermaiApi.HealthResponse> {
            healthStarted?.complete(Unit)
            allowHealthToFinish?.await()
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
    @Test
    fun relayPairingHandoffPromotesBearerRetriesHealthAndNavigatesToConversations() = runBlocking {
        val healthStarted = CompletableDeferred<Unit>()
        val allowFirstHealthToFinish = CompletableDeferred<Unit>()
        val updatedInvite = "termai://pair?invite=rotated-after-code"
        val storage = FakeTokenStorage()
        val api = FakeGatewayApi(
            relayCodePairingResult = TermaiApi.RelayPairingResult(
                accessToken = "relay-code-bearer",
                updatedInviteUri = updatedInvite,
            ),
            healthStarted = healthStarted,
            allowHealthToFinish = allowFirstHealthToFinish,
        )
        val coordinator = ConnectionCoordinator(api, storage)
        val relayUrl = "https://termai-relay.fariassamuel0000.workers.dev"
        val uiState = MutableStateFlow(
            TermAiUiState().copy(
                connection = ConnectionState(
                    serverUrl = relayUrl,
                    accessToken = "012345",
                    isTesting = true,
                ),
            ),
        )

        val firstAttempt = async {
            coordinator.connect(relayUrl, "012345") { effectiveUrl, effectiveToken ->
                uiState.value = uiState.value.copy(
                    connection = uiState.value.connection.copy(
                        serverUrl = effectiveUrl,
                        accessToken = effectiveToken,
                        isTesting = true,
                        isConnected = false,
                        errorMessage = null,
                    ),
                )
            }
        }

        healthStarted.await()
        assertEquals("relay://saved", uiState.value.connection.serverUrl)
        assertEquals("relay-code-bearer", uiState.value.connection.accessToken)
        assertTrue(uiState.value.connection.isTesting)
        assertFalse(uiState.value.connection.isConnected)
        assertEquals("relay-code-bearer", storage.readToken())
        assertEquals(updatedInvite, storage.readRelayInvite())
        assertEquals(1, api.relayCodePairCalls)

        allowFirstHealthToFinish.complete(Unit)
        val firstResult = firstAttempt.await()
        assertTrue(firstResult is ConnectionAttempt.Failed)
        firstResult as ConnectionAttempt.Failed
        uiState.value = uiState.value.copy(
            connection = uiState.value.connection.copy(
                serverUrl = firstResult.serverUrl,
                accessToken = firstResult.accessToken,
                isTesting = false,
                isConnected = false,
                errorMessage = firstResult.message,
            ),
        )
        assertEquals("relay-code-bearer", uiState.value.connection.accessToken)
        assertTrue(uiState.value.route is AppRoute.Connection)

        val retry = coordinator.connect(
            uiState.value.connection.serverUrl,
            uiState.value.connection.accessToken,
        ) { effectiveUrl, effectiveToken ->
            uiState.value = uiState.value.copy(
                connection = uiState.value.connection.copy(
                    serverUrl = effectiveUrl,
                    accessToken = effectiveToken,
                    isTesting = true,
                    isConnected = false,
                    errorMessage = null,
                ),
            )
        }
        assertTrue(retry is ConnectionAttempt.Connected)
        retry as ConnectionAttempt.Connected
        uiState.value = uiState.value.connectedToGateway(retry.serverUrl, retry.accessToken, retry.health)

        assertEquals(AppRoute.MainShell, uiState.value.route)
        assertEquals(MainTab.CONVERSATIONS, uiState.value.selectedTab)
        assertTrue(uiState.value.connection.isConnected)
        assertEquals("relay-code-bearer", uiState.value.connection.accessToken)
        assertEquals(1, api.relayCodePairCalls)
        assertEquals(0, api.relayPairCalls)
        assertEquals(0, api.pairCalls)
        assertEquals(listOf("relay://saved", "relay://saved"), api.healthUrls)
        assertEquals(listOf("relay-code-bearer", "relay-code-bearer"), api.healthTokens)
    }

}
