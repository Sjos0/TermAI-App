package com.example.data.tailscale

import java.net.URI

/**
 * Valida endereços privados Tailscale (MagicDNS `*.ts.net`, IPv4 `100.64.0.0/10`
 * e IPv6 `fd7a:115c:a1e0::/48`) exigindo HTTPS no caminho principal.
 *
 * Nunca aceita credenciais embutidas na URL (`user:pass@`), query strings ou hosts públicos.
 */
object TailscaleAddressValidator {
    const val DEFAULT_HTTPS_PORT: Int = 443
    private const val MAGIC_DNS_SUFFIX: String = ".ts.net"

    private val HOST_LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    fun validate(rawInput: String): TailscaleResult<ValidatedTailscaleEndpoint> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INVALID_ADDRESS,
                    userMessage = "Informe o endereço privado MagicDNS da sua tailnet (ex.: https://servidor.minha-rede.ts.net)."
                )
            )
        }

        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val uri = try {
            URI(withScheme)
        } catch (_: Exception) {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INVALID_ADDRESS,
                    userMessage = "Endereço inválido. Use o formato https://host.sua-tailnet.ts.net."
                )
            )
        }

        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "http") {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INSECURE_HTTP_NOT_ALLOWED,
                    userMessage = "Por segurança, o caminho Tailscale exige HTTPS com certificado válido."
                )
            )
        }
        if (scheme != "https") {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INVALID_ADDRESS,
                    userMessage = "Protocolo não suportado. Use https:// no endereço da sua tailnet."
                )
            )
        }

        if (!uri.rawUserInfo.isNullOrEmpty() || !uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty()) {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INVALID_ADDRESS,
                    userMessage = "Não inclua usuário/senha, parâmetros (?) ou fragmentos (#) no endereço."
                )
            )
        }

        val path = uri.path.orEmpty()
        if (path.isNotEmpty() && path != "/") {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INVALID_ADDRESS,
                    userMessage = "Informe apenas o endereço base do servidor, sem caminho extra."
                )
            )
        }

        val rawHost = uri.host?.lowercase()?.trimEnd('.').orEmpty()
        if (rawHost.isEmpty()) {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INVALID_ADDRESS,
                    userMessage = "Não foi possível identificar o host no endereço informado."
                )
            )
        }

        val port = if (uri.port == -1) DEFAULT_HTTPS_PORT else uri.port
        if (port !in 1..65535) {
            return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.INVALID_ADDRESS,
                    userMessage = "Porta inválida ($port). Use um valor entre 1 e 65535."
                )
            )
        }

        val unbracketedHost = rawHost.removePrefix("[").removeSuffix("]")
        val kindAndTailnet = classifyHost(unbracketedHost)
            ?: return TailscaleResult.Failure(
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.PUBLIC_HOST_NOT_ALLOWED,
                    suggestCodeFallback = true,
                    userMessage = "Este endereço não pertence a uma tailnet Tailscale (MagicDNS *.ts.net ou IP privado 100.64.0.0/10). Use o código reserva para conexões externas."
                )
            )

        val formattedHost = if (kindAndTailnet.first == TailscaleEndpointKind.TAILSCALE_IPV6) {
            "[$unbracketedHost]"
        } else {
            unbracketedHost
        }
        val portSuffix = if (port == DEFAULT_HTTPS_PORT) "" else ":$port"
        val normalizedUrl = "https://$formattedHost$portSuffix"

        return TailscaleResult.Success(
            ValidatedTailscaleEndpoint(
                normalizedUrl = normalizedUrl,
                host = unbracketedHost,
                port = port,
                tailnetId = kindAndTailnet.second,
                kind = kindAndTailnet.first
            )
        )
    }

    fun isTailscaleIpv4(ip: String): Boolean {
        val match = IPV4_REGEX.matchEntire(ip.trim()) ?: return false
        val octets = match.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        // Faixa CGNAT usada pelo Tailscale: 100.64.0.0/10 (100.64.0.0 .. 100.127.255.255)
        return octets[0] == 100 && octets[1] in 64..127
    }

    fun isTailscaleIpv6(ip: String): Boolean {
        val normalized = ip.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (!normalized.contains(':')) return false
        // Prefixo ULA do Tailscale: fd7a:115c:a1e0::/48
        return normalized.startsWith("fd7a:115c:a1e0:")
    }

    fun isLoopbackIp(ip: String): Boolean {
        val normalized = ip.trim().lowercase().removePrefix("[").removeSuffix("]")
        return normalized == "127.0.0.1" || normalized == "::1" || normalized == "localhost"
    }

    private fun classifyHost(host: String): Pair<TailscaleEndpointKind, String>? {
        if (isTailscaleIpv4(host)) {
            return TailscaleEndpointKind.TAILSCALE_IPV4 to "ip:$host"
        }
        if (isTailscaleIpv6(host)) {
            return TailscaleEndpointKind.TAILSCALE_IPV6 to "ip:$host"
        }
        if (host.endsWith(MAGIC_DNS_SUFFIX)) {
            val labels = host.split('.')
            // Esperado ao menos: <device>.<tailnet>.ts.net (4 rótulos)
            if (labels.size >= 4 && labels.all { HOST_LABEL_REGEX.matches(it) }) {
                val tailnetDomain = labels.drop(1).joinToString(".")
                return TailscaleEndpointKind.MAGIC_DNS to tailnetDomain
            }
        }
        return null
    }
}
