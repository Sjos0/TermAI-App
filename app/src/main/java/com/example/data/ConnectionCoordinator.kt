package com.example.data

interface GatewayConnectionApi {
    suspend fun pairDirect(baseUrl: String, pairingCode: String): TermaiApi.Result<String>
    suspend fun pairViaRelay(inviteUri: String, pairingCode: String): TermaiApi.Result<TermaiApi.RelayPairingResult>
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
    private val prefs: PreferencesStore,
    private val secureTokens: TokenStorage,
) {
    suspend fun connect(serverUrl: String, credential: String): ConnectionAttempt {
        var effectiveUrl = serverUrl
        var effectiveToken = credential
        val isRelayInvite = serverUrl.startsWith("termai://pair?")
        val isDirectPairingCode = !isRelayInvite && TermaiApi.isPairingCode(credential)

        if (isRelayInvite) {
            when (val pairing = api.pairViaRelay(serverUrl, credential)) {
                is TermaiApi.Result.Error ->
                    return ConnectionAttempt.Failed(effectiveUrl, effectiveToken, pairing.message)
                is TermaiApi.Result.Success -> {
                    effectiveUrl = "relay://saved"
                    effectiveToken = pairing.data.accessToken
                    if (!secureTokens.saveRelayInvite(pairing.data.updatedInviteUri)) {
                        return ConnectionAttempt.Failed(
                            effectiveUrl,
                            effectiveToken,
                            "Não foi possível proteger o convite atualizado. Verifique o armazenamento seguro e tente novamente.",
                        )
                    }
                }
            }
        } else if (isDirectPairingCode) {
            when (val pairing = api.pairDirect(serverUrl, credential)) {
                is TermaiApi.Result.Error ->
                    return ConnectionAttempt.Failed(effectiveUrl, effectiveToken, pairing.message)
                is TermaiApi.Result.Success -> effectiveToken = pairing.data
            }
        }

        if (!prefs.saveAccessToken(effectiveToken)) {
            return ConnectionAttempt.Failed(
                effectiveUrl,
                effectiveToken,
                "Não foi possível proteger o token neste dispositivo. O token foi mantido apenas nesta tela; tente novamente após verificar o armazenamento seguro.",
            )
        }

        return when (val result = api.health(effectiveUrl, effectiveToken)) {
            is TermaiApi.Result.Success ->
                ConnectionAttempt.Connected(effectiveUrl, effectiveToken, result.data)
            is TermaiApi.Result.Error ->
                ConnectionAttempt.Failed(effectiveUrl, effectiveToken, result.message)
        }
    }
}
