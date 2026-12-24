package com.example.data.tailscale

/**
 * Política de confiança de rede privada Tailscale para o gateway/servidor.
 *
 * Premissa de segurança:
 * - No caminho principal, a rede privada Tailscale atua como fator de acesso:
 *   requisições originadas da tailnet autorizada não exigem código de pareamento.
 * - Essa confiança NUNCA se aplica a redes públicas: quando o endereço de origem
 *   estiver fora da faixa privada Tailscale (e não for loopback local), a requisição
 *   sem código é rejeitada explicitamente.
 */
data class TailscaleAccessDecision(
    val allowed: Boolean,
    val requiresPairingCode: Boolean,
    val reason: String,
    val error: TailscaleConnectionError? = null
)

class TailscaleAccessPolicy(
    private val authorizedTailnetId: String,
    private val allowLoopback: Boolean = true
) {
    private val normalizedAuthorizedTailnet = authorizedTailnetId.trim().lowercase()

    init {
        require(normalizedAuthorizedTailnet.isNotEmpty()) {
            "authorizedTailnetId must not be empty"
        }
    }

    fun evaluate(
        sourceIp: String,
        claimedTailnetId: String?,
        hasValidFallbackCode: Boolean = false
    ): TailscaleAccessDecision {
        val isPrivateTailnetIp = TailscaleAddressValidator.isTailscaleIpv4(sourceIp) ||
            TailscaleAddressValidator.isTailscaleIpv6(sourceIp)
        val isLoopback = allowLoopback && TailscaleAddressValidator.isLoopbackIp(sourceIp)
        val normalizedClaim = claimedTailnetId?.trim()?.lowercase()

        if (isPrivateTailnetIp || isLoopback) {
            if (normalizedClaim != null && normalizedClaim != normalizedAuthorizedTailnet) {
                return TailscaleAccessDecision(
                    allowed = false,
                    requiresPairingCode = false,
                    reason = "cross_tailnet",
                    error = TailscaleErrorClassifier.fromHttpStatus(403, "cross_tailnet")
                )
            }
            return TailscaleAccessDecision(
                allowed = true,
                requiresPairingCode = false,
                reason = if (isLoopback) "authorized_loopback" else "authorized_tailnet"
            )
        }

        // Fora do contexto privado Tailscale: nunca conceder acesso irrestrito sem código.
        if (hasValidFallbackCode) {
            return TailscaleAccessDecision(
                allowed = true,
                requiresPairingCode = true,
                reason = "fallback_code_verified"
            )
        }

        return TailscaleAccessDecision(
            allowed = false,
            requiresPairingCode = true,
            reason = "outside_tailnet",
            error = TailscaleErrorClassifier.fromHttpStatus(403, "outside_tailnet")
        )
    }
}
