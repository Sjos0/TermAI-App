package com.example.data.tailscale

/**
 * Estado e textos em português para a tela de conexão Tailscale-first,
 * deixando MagicDNS como opção principal (sem código obrigatório) e
 * o código de pareamento apenas como opção reserva/recolhível.
 */
data class TailscaleConnectionUiState(
    val selectedMode: ConnectionMode = ConnectionMode.TAILSCALE_PRIMARY,
    val tailscaleAddressInput: String = "",
    val fallbackExpanded: Boolean = false,
    val fallbackAvailable: Boolean = true,
    val isConnecting: Boolean = false,
    val statusMessage: String? = null,
    val error: TailscaleConnectionError? = null
) {
    val primaryTitle: String get() = "Conectar via Tailscale (recomendado)"
    val primaryDescription: String
        get() = "Use o endereço HTTPS privado (MagicDNS) da sua tailnet. Não precisa de código quando o Tailscale está ativo."
    val addressPlaceholder: String get() = "https://servidor.sua-tailnet.ts.net"
    val primaryButtonLabel: String get() = "Conectar sem código"
    val fallbackSectionTitle: String get() = "Usar código (reserva)"
    val fallbackSectionDescription: String
        get() = "Use apenas se você estiver fora da tailnet ou sem acesso privado direto."
}

object TailscaleConnectionUiReducer {
    fun selectMode(state: TailscaleConnectionUiState, mode: ConnectionMode): TailscaleConnectionUiState =
        state.copy(
            selectedMode = mode,
            fallbackExpanded = mode == ConnectionMode.CODE_FALLBACK,
            error = null
        )

    fun updateAddress(state: TailscaleConnectionUiState, address: String): TailscaleConnectionUiState =
        state.copy(tailscaleAddressInput = address, error = null)

    fun toggleFallback(state: TailscaleConnectionUiState): TailscaleConnectionUiState =
        state.copy(fallbackExpanded = !state.fallbackExpanded)

    fun onError(state: TailscaleConnectionUiState, error: TailscaleConnectionError): TailscaleConnectionUiState =
        state.copy(
            isConnecting = false,
            error = error,
            fallbackExpanded = state.fallbackExpanded || error.suggestCodeFallback
        )
}
