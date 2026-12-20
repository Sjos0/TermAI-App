package com.example.data

interface GatewayConnectionApi {
    suspend fun pairDirect(baseUrl: String, pairingCode: String): TermaiApi.Result<String>
    suspend fun pairViaRelay(inviteUri: String, pairingCode: String): TermaiApi.Result<TermaiApi.RelayPairingResult>
    suspend fun pairViaRelayCode(relayBaseUrl: String, pairingCode: String): TermaiApi.Result<TermaiApi.RelayPairingResult>
    suspend fun health(baseUrl: String, token: String): TermaiApi.Result<TermaiApi.HealthResponse>
}

internal sealed interface ConnectionAttempt {
    data class Connected(
        val serverUrl: String,
        val accessToken: String,
        val health: TermaiApi.HealthResponse,
    ) : ConnectionAttempt

    data class Failed(
        val serverUrl: String,
        val accessToken: String,
        val message: String,
    ) : ConnectionAttempt
}

internal class ConnectionCoordinator(
    private val api: GatewayConnectionApi,
    private val secureTokens: TokenStorage,
) {
    suspend fun connect(
        serverUrl: String,
        credential: String,
        onCredentialPersisted: (serverUrl: String, accessToken: String) -> Unit = { _, _ -> },
    ): ConnectionAttempt {
        var effectiveUrl = serverUrl
        var effectiveToken = credential
        var relayInviteToPersist = if (serverUrl == "relay://saved") {
            secureTokens.readRelayInvite().ifBlank { null }
        } else {
            null
        }
        val isRelayInvite = serverUrl.startsWith("termai://pair?")
        val isRelayCodeEndpoint = TermaiApi.isRelayEndpoint(serverUrl) && TermaiApi.isPairingCode(credential)
        val isDirectPairingCode = !isRelayInvite && !isRelayCodeEndpoint && TermaiApi.isPairingCode(credential)

        if (isRelayInvite) {
            when (val pairing = api.pairViaRelay(serverUrl, credential)) {
                is TermaiApi.Result.Error ->
                    return ConnectionAttempt.Failed(effectiveUrl, effectiveToken, pairing.message)
                is TermaiApi.Result.Success -> {
                    effectiveUrl = "relay://saved"
                    effectiveToken = pairing.data.accessToken
                    relayInviteToPersist = pairing.data.updatedInviteUri
                }
            }
        } else if (isRelayCodeEndpoint) {
            when (val pairing = api.pairViaRelayCode(serverUrl, credential)) {
                is TermaiApi.Result.Error ->
                    return ConnectionAttempt.Failed(effectiveUrl, effectiveToken, pairing.message)
                is TermaiApi.Result.Success -> {
                    effectiveUrl = "relay://saved"
                    effectiveToken = pairing.data.accessToken
                    relayInviteToPersist = pairing.data.updatedInviteUri
                }
            }
        } else if (isDirectPairingCode) {
            when (val pairing = api.pairDirect(serverUrl, credential)) {
                is TermaiApi.Result.Error ->
                    return ConnectionAttempt.Failed(effectiveUrl, effectiveToken, pairing.message)
                is TermaiApi.Result.Success -> effectiveToken = pairing.data
            }
        }

        if (!secureTokens.saveConnection(effectiveUrl, effectiveToken, relayInviteToPersist)) {
            return ConnectionAttempt.Failed(
                effectiveUrl,
                effectiveToken,
                "Não foi possível salvar o endereço e proteger a credencial de forma consistente. Verifique o armazenamento seguro e tente novamente.",
            )
        }

        // Promote the exchanged bearer into the observable UI state before the health
        // probe can suspend, fail, or be cancelled. Persistence above is already durable.
        onCredentialPersisted(effectiveUrl, effectiveToken)

        return when (val result = api.health(effectiveUrl, effectiveToken)) {
            is TermaiApi.Result.Success ->
                ConnectionAttempt.Connected(effectiveUrl, effectiveToken, result.data)
            is TermaiApi.Result.Error ->
                ConnectionAttempt.Failed(effectiveUrl, effectiveToken, result.message)
        }
    }
}
