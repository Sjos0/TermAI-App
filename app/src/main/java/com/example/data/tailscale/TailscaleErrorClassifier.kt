package com.example.data.tailscale

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Classifica erros de TLS/certificado, rede, host inacessível e HTTP separadamente,
 * garantindo validação estrita de certificado (sem desativar TLS) e mensagens claras.
 */
object TailscaleErrorClassifier {

    fun fromThrowable(error: Throwable): TailscaleConnectionError {
        val root = unwrapCause(error)
        return when {
            root is SSLPeerUnverifiedException -> TailscaleConnectionError(
                kind = TailscaleErrorKind.TLS_HOSTNAME_MISMATCH,
                userMessage = "O certificado HTTPS não corresponde ao endereço MagicDNS informado. Verifique o certificado da sua tailnet."
            )

            root is CertificateException -> TailscaleConnectionError(
                kind = TailscaleErrorKind.TLS_CERTIFICATE_INVALID,
                userMessage = "Certificado HTTPS inválido, expirado ou não confiável. Renove o certificado da tailnet; o app não ignora erros de certificado."
            )

            root is SSLHandshakeException || root is SSLException -> {
                val msg = root.message?.lowercase().orEmpty()
                if (msg.contains("certificate") || msg.contains("cert") || msg.contains("trust anchor")) {
                    TailscaleConnectionError(
                        kind = TailscaleErrorKind.TLS_CERTIFICATE_INVALID,
                        userMessage = "Falha ao validar o certificado HTTPS do servidor Tailscale. Verifique o certificado TLS configurado."
                    )
                } else {
                    TailscaleConnectionError(
                        kind = TailscaleErrorKind.TLS_HANDSHAKE_FAILED,
                        userMessage = "Não foi possível estabelecer conexão segura (HTTPS/TLS) com o servidor na tailnet."
                    )
                }
            }

            root is UnknownHostException || root is NoRouteToHostException || root is ConnectException ->
                TailscaleConnectionError(
                    kind = TailscaleErrorKind.HOST_UNREACHABLE,
                    suggestCodeFallback = true,
                    userMessage = "Servidor inacessível na tailnet. Confirme se o Tailscale está ativo neste aparelho ou use o caminho reserva com código."
                )

            root is SocketTimeoutException -> TailscaleConnectionError(
                kind = TailscaleErrorKind.TIMEOUT,
                suggestCodeFallback = true,
                userMessage = "Tempo esgotado ao acessar o servidor privado. Verifique a conexão Tailscale e tente novamente."
            )

            else -> TailscaleConnectionError(
                kind = TailscaleErrorKind.NETWORK_ERROR,
                suggestCodeFallback = true,
                userMessage = "Falha de rede ao conectar ao servidor privado. Verifique sua conexão com a internet e o Tailscale."
            )
        }
    }

    fun fromHttpStatus(status: Int, errorCode: String? = null): TailscaleConnectionError {
        val code = errorCode?.trim()?.lowercase().orEmpty()
        return when {
            status == 403 && code == "outside_tailnet" -> TailscaleConnectionError(
                kind = TailscaleErrorKind.ACCESS_DENIED_OUTSIDE_TAILNET,
                httpStatus = status,
                suggestCodeFallback = true,
                userMessage = "Acesso direto permitido apenas dentro da tailnet autorizada. Ative o Tailscale ou use o código reserva."
            )

            status == 403 && code == "cross_tailnet" -> TailscaleConnectionError(
                kind = TailscaleErrorKind.CROSS_TAILNET_FORBIDDEN,
                httpStatus = status,
                userMessage = "Este servidor pertence a outra tailnet/conta e não pode ser acessado."
            )

            status == 401 && code == "revoked" -> TailscaleConnectionError(
                kind = TailscaleErrorKind.REVOKED,
                httpStatus = status,
                userMessage = "Este aparelho foi revogado na tailnet/conta."
            )

            status == 401 -> TailscaleConnectionError(
                kind = TailscaleErrorKind.AUTH_REQUIRED_FALLBACK,
                httpStatus = status,
                suggestCodeFallback = true,
                userMessage = "O servidor pediu autenticação adicional. Use o caminho reserva com código se estiver fora da tailnet."
            )

            status == 502 || status == 503 || status == 504 -> TailscaleConnectionError(
                kind = TailscaleErrorKind.SERVER_OFFLINE,
                httpStatus = status,
                userMessage = "O gateway TermAI está temporariamente indisponível (HTTP $status)."
            )

            else -> TailscaleConnectionError(
                kind = TailscaleErrorKind.UNKNOWN,
                httpStatus = status,
                userMessage = "Não foi possível conectar ao servidor (HTTP $status)."
            )
        }
    }

    private fun unwrapCause(error: Throwable): Throwable {
        var current: Throwable = error
        val seen = mutableSetOf<Throwable>()
        while (current.cause != null && seen.add(current)) {
            if (current is CertificateException ||
                current is SSLPeerUnverifiedException ||
                current is SSLHandshakeException ||
                current is UnknownHostException ||
                current is ConnectException ||
                current is NoRouteToHostException ||
                current is SocketTimeoutException
            ) {
                return current
            }
            current = current.cause!!
        }
        return current
    }
}
