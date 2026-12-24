package com.example

import com.example.data.tailscale.ConnectionMode
import com.example.data.tailscale.LegacyConnectionSnapshot
import com.example.data.tailscale.TailnetSessionManager
import com.example.data.tailscale.TailscaleAccessPolicy
import com.example.data.tailscale.TailscaleAddressValidator
import com.example.data.tailscale.TailscaleConnectionUiReducer
import com.example.data.tailscale.TailscaleConnectionUiState
import com.example.data.tailscale.TailscaleEndpointKind
import com.example.data.tailscale.TailscaleErrorClassifier
import com.example.data.tailscale.TailscaleErrorKind
import com.example.data.tailscale.TailscaleResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException
import java.security.cert.CertificateExpiredException
import javax.net.ssl.SSLPeerUnverifiedException

class TailscaleConnectionTest {

    @Test
    fun validatorAcceptsMagicDnsAndPrivateTailscaleIpsWithHttps() {
        val dns = TailscaleAddressValidator.validate("  HTTPS://Gateway-01.Minha-Rede.TS.NET/  ")
        assertTrue(dns is TailscaleResult.Success)
        val dnsVal = (dns as TailscaleResult.Success).value
        assertEquals("https://gateway-01.minha-rede.ts.net", dnsVal.normalizedUrl)
        assertEquals("minha-rede.ts.net", dnsVal.tailnetId)
        assertEquals(TailscaleEndpointKind.MAGIC_DNS, dnsVal.kind)

        val dnsPort = TailscaleAddressValidator.validate("servidor.exemplo.ts.net:8443")
        assertTrue(dnsPort is TailscaleResult.Success)
        assertEquals("https://servidor.exemplo.ts.net:8443", (dnsPort as TailscaleResult.Success).value.normalizedUrl)

        val ipv4Low = TailscaleAddressValidator.validate("https://100.64.0.1:8443")
        assertTrue(ipv4Low is TailscaleResult.Success)
        assertEquals(TailscaleEndpointKind.TAILSCALE_IPV4, (ipv4Low as TailscaleResult.Success).value.kind)

        val ipv4High = TailscaleAddressValidator.validate("https://100.127.255.254")
        assertTrue(ipv4High is TailscaleResult.Success)

        val ipv6 = TailscaleAddressValidator.validate("https://[fd7a:115c:a1e0::1]:8443")
        assertTrue(ipv6 is TailscaleResult.Success)
        assertEquals(TailscaleEndpointKind.TAILSCALE_IPV6, (ipv6 as TailscaleResult.Success).value.kind)
    }

    @Test
    fun validatorRejectsInsecureHttpPublicHostsAndMalformedUrls() {
        val http = TailscaleAddressValidator.validate("http://servidor.minha-rede.ts.net")
        assertTrue(http is TailscaleResult.Failure)
        assertEquals(TailscaleErrorKind.INSECURE_HTTP_NOT_ALLOWED, (http as TailscaleResult.Failure).error.kind)

        val publicHost = TailscaleAddressValidator.validate("https://exemplo.com")
        assertTrue(publicHost is TailscaleResult.Failure)
        assertEquals(TailscaleErrorKind.PUBLIC_HOST_NOT_ALLOWED, (publicHost as TailscaleResult.Failure).error.kind)
        assertTrue(publicHost.error.suggestCodeFallback)

        assertFalse(TailscaleAddressValidator.isTailscaleIpv4("100.63.255.255"))
        assertFalse(TailscaleAddressValidator.isTailscaleIpv4("100.128.0.0"))
        assertFalse(TailscaleAddressValidator.isTailscaleIpv4("192.168.1.10"))
        assertFalse(TailscaleAddressValidator.isTailscaleIpv4("8.8.8.8"))

        val withCreds = TailscaleAddressValidator.validate("https://user:pass@srv.rede.ts.net")
        assertTrue(withCreds is TailscaleResult.Failure)
        assertEquals(TailscaleErrorKind.INVALID_ADDRESS, (withCreds as TailscaleResult.Failure).error.kind)

        val withQuery = TailscaleAddressValidator.validate("https://srv.rede.ts.net?token=abc")
        assertTrue(withQuery is TailscaleResult.Failure)
        assertEquals(TailscaleErrorKind.INVALID_ADDRESS, (withQuery as TailscaleResult.Failure).error.kind)
    }

    @Test
    fun errorClassifierSeparatesTlsCertificateFromNetworkAndHttpErrors() {
        val certError = TailscaleErrorClassifier.fromThrowable(CertificateExpiredException("expired"))
        assertEquals(TailscaleErrorKind.TLS_CERTIFICATE_INVALID, certError.kind)
        assertFalse(certError.suggestCodeFallback)

        val hostnameError = TailscaleErrorClassifier.fromThrowable(SSLPeerUnverifiedException("mismatch"))
        assertEquals(TailscaleErrorKind.TLS_HOSTNAME_MISMATCH, hostnameError.kind)

        val unreachable = TailscaleErrorClassifier.fromThrowable(UnknownHostException("no host"))
        assertEquals(TailscaleErrorKind.HOST_UNREACHABLE, unreachable.kind)
        assertTrue(unreachable.suggestCodeFallback)

        val outside = TailscaleErrorClassifier.fromHttpStatus(403, "outside_tailnet")
        assertEquals(TailscaleErrorKind.ACCESS_DENIED_OUTSIDE_TAILNET, outside.kind)
        assertTrue(outside.suggestCodeFallback)

        val cross = TailscaleErrorClassifier.fromHttpStatus(403, "cross_tailnet")
        assertEquals(TailscaleErrorKind.CROSS_TAILNET_FORBIDDEN, cross.kind)
        assertFalse(cross.suggestCodeFallback)

        val offline = TailscaleErrorClassifier.fromHttpStatus(503)
        assertEquals(TailscaleErrorKind.SERVER_OFFLINE, offline.kind)
    }

    @Test
    fun accessPolicyAllowsCodelessInsideTailnetAndRejectsPublicWithoutCode() {
        val policy = TailscaleAccessPolicy(authorizedTailnetId = "equipe-a.ts.net")

        val inside = policy.evaluate(sourceIp = "100.80.10.2", claimedTailnetId = "equipe-a.ts.net")
        assertTrue(inside.allowed)
        assertFalse(inside.requiresPairingCode)

        val publicNoCode = policy.evaluate(sourceIp = "203.0.113.10", claimedTailnetId = null, hasValidFallbackCode = false)
        assertFalse(publicNoCode.allowed)
        assertTrue(publicNoCode.requiresPairingCode)

        val publicWithCode = policy.evaluate(sourceIp = "203.0.113.10", claimedTailnetId = null, hasValidFallbackCode = true)
        assertTrue(publicWithCode.allowed)
        assertTrue(publicWithCode.requiresPairingCode)

        val crossTailnet = policy.evaluate(sourceIp = "100.80.10.2", claimedTailnetId = "outra-rede.ts.net")
        assertFalse(crossTailnet.allowed)
        assertEquals("cross_tailnet", crossTailnet.reason)
    }

    @Test
    fun multiUserTailnetIsolationCodelessPrimaryAndCodeFallback() {
        val manager = TailnetSessionManager()

        // Caminho principal sem código na tailnet A
        val aliceSession = (manager.connectDirectOnTailnet(
            rawEndpointUrl = "https://srv-alice.rede-alice.ts.net",
            sourceIp = "100.70.1.5",
            deviceLabel = "Moto G8 Play"
        ) as TailscaleResult.Success).value
        assertEquals(ConnectionMode.TAILSCALE_PRIMARY, aliceSession.mode)

        // Bloqueado se origem estiver fora da tailnet sem código
        val outsideBlocked = manager.connectDirectOnTailnet(
            rawEndpointUrl = "https://srv-alice.rede-alice.ts.net",
            sourceIp = "198.51.100.9",
            deviceLabel = "Celular fora da rede"
        )
        assertTrue(outsideBlocked is TailscaleResult.Failure)
        assertEquals(
            TailscaleErrorKind.ACCESS_DENIED_OUTSIDE_TAILNET,
            (outsideBlocked as TailscaleResult.Failure).error.kind
        )

        // Tailnet B totalmente isolada da Tailnet A
        val bobSession = (manager.connectDirectOnTailnet(
            rawEndpointUrl = "https://srv-bob.rede-bob.ts.net",
            sourceIp = "100.90.2.8",
            deviceLabel = "Telefone Bob"
        ) as TailscaleResult.Success).value

        assertEquals(1, manager.listServersFor("rede-alice.ts.net").size)
        assertEquals(1, manager.listServersFor("rede-bob.ts.net").size)
        assertEquals(
            manager.listServersFor("rede-alice.ts.net").single().serverId,
            aliceSession.serverId
        )

        // Tentativa de revogar dispositivo de outra tailnet é negada
        val crossRevoke = manager.revokeDevice("rede-alice.ts.net", bobSession.deviceId)
        assertTrue(crossRevoke is TailscaleResult.Failure)
        assertEquals(1, manager.listActiveSessionsFor("rede-bob.ts.net").size)

        // Caminho reserva com código funciona apenas com código validado
        val badFallback = manager.connectWithFallbackCode(
            tailnetId = "rede-alice.ts.net",
            serverId = aliceSession.serverId,
            deviceLabel = "Reserva",
            fallbackCodeVerified = false
        )
        assertTrue(badFallback is TailscaleResult.Failure)

        val okFallback = manager.connectWithFallbackCode(
            tailnetId = "rede-alice.ts.net",
            serverId = aliceSession.serverId,
            deviceLabel = "Reserva",
            fallbackCodeVerified = true
        )
        assertTrue(okFallback is TailscaleResult.Success)
        assertEquals(ConnectionMode.CODE_FALLBACK, (okFallback as TailscaleResult.Success).value.mode)
    }

    @Test
    fun legacyMigrationPreservesExistingConfigWithoutDeletingData() {
        val manager = TailnetSessionManager()
        val legacy = LegacyConnectionSnapshot(
            serverUrl = "https://legacy-bridge.example.invalid",
            accessToken = "token-placeholder"
        )
        val migrated = manager.migrateLegacyConnection(legacy)
        assertEquals(ConnectionMode.TAILSCALE_PRIMARY, migrated.preferredMode)
        assertNull(migrated.tailscaleUrl)
        assertNotNull(migrated.fallbackSnapshot)
        assertEquals(legacy.serverUrl, migrated.fallbackSnapshot?.serverUrl)
    }

    @Test
    fun uiStatePrioritizesTailscaleAndExpandsFallbackOnOutsideError() {
        val initial = TailscaleConnectionUiState()
        assertEquals(ConnectionMode.TAILSCALE_PRIMARY, initial.selectedMode)
        assertFalse(initial.fallbackExpanded)

        val updated = TailscaleConnectionUiReducer.onError(
            initial,
            TailscaleErrorClassifier.fromHttpStatus(403, "outside_tailnet")
        )
        assertTrue(updated.fallbackExpanded)
    }
}
