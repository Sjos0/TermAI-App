package com.example

import com.example.data.TermaiApi
import com.example.data.RelayInvite
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import com.example.data.ToolIconType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TermaiApiTest {
    @Test
    fun `normalizeBaseUrl accepts http and https and strips trailing slash`() {
        assertEquals("http://192.168.0.10:8080", TermaiApi.normalizeBaseUrl(" http://192.168.0.10:8080/ "))
        assertEquals("https://ponte.exemplo.dev", TermaiApi.normalizeBaseUrl("https://ponte.exemplo.dev///"))
        assertNull(TermaiApi.normalizeBaseUrl(""))
        assertNull(TermaiApi.normalizeBaseUrl("ftp://invalid"))
    }

    @Test
    fun `pairing code accepts exactly six decimal digits`() {
        assertTrue(TermaiApi.isPairingCode("012345"))
        assertFalse(TermaiApi.isPairingCode("12345"))
        assertFalse(TermaiApi.isPairingCode("1234567"))
        assertFalse(TermaiApi.isPairingCode("12a456"))
    }

    @Test
    fun relayEndpointRecognizesHttpsWorkersHostOnly() {
        assertTrue(TermaiApi.isRelayEndpoint("https://termai-relay.fariassamuel0000.workers.dev"))
        assertTrue(TermaiApi.isRelayEndpoint("https://custom-relay.workers.dev/"))
        assertFalse(TermaiApi.isRelayEndpoint("http://termai-relay.fariassamuel0000.workers.dev"))
        assertFalse(TermaiApi.isRelayEndpoint("https://gateway.example"))
        assertFalse(TermaiApi.isRelayEndpoint("https://relay.example/workers.dev"))
    }

    @Test
    fun relayCodeExchangePostsOnlyCodeAndValidatesReturnedInviteHost() = runBlocking {
        val baseUrl = "https://termai-relay.fariassamuel0000.workers.dev"
        val inviteUri = validInvite(baseUrl)
        var updatedInvite: String? = null
        var requestCount = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestCount += 1
            val request = chain.request()
            assertEquals("POST", request.method)
            assertEquals("$baseUrl/v1/pair", request.url.toString())
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            assertEquals("012345", JSONObject(buffer.readUtf8()).getString("code"))
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(JSONObject()
                    .put("accessToken", "a".repeat(64))
                    .put("inviteUri", inviteUri)
                    .toString()
                    .toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val api = TermaiApi(client = client, onRelayInviteUpdated = { updatedInvite = it })

        val result = api.pairViaRelayCode(baseUrl, "012345")

        assertTrue(result is TermaiApi.Result.Success)
        result as TermaiApi.Result.Success
        assertEquals("a".repeat(64), result.data.accessToken)
        assertEquals(inviteUri, result.data.updatedInviteUri)
        assertEquals(inviteUri, updatedInvite)
        assertEquals(1, requestCount)
    }

    @Test
    fun relayCodeExchangeDoesNotFollowRedirectsThatCouldLeakCode() = runBlocking {
        var requestCount = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestCount += 1
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(302)
                .message("Found")
                .header("Location", "https://attacker.example/v1/pair")
                .body("redirect".toResponseBody("text/plain".toMediaType()))
                .build()
        }.build()
        val api = TermaiApi(client = client)

        val result = api.pairViaRelayCode(
            "https://termai-relay.fariassamuel0000.workers.dev",
            "012345",
        )

        assertTrue(result is TermaiApi.Result.Error)
        assertEquals(302, (result as TermaiApi.Result.Error).httpCode)
        assertEquals(1, requestCount)
    }

    @Test
    fun relayCodeExchangeRejectsInviteFromDifferentRelayHost() = runBlocking {
        val inviteUri = validInvite("https://attacker.example")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(JSONObject()
                    .put("accessToken", "a".repeat(64))
                    .put("inviteUri", inviteUri)
                    .toString()
                    .toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val api = TermaiApi(client = client)

        val result = api.pairViaRelayCode(
            "https://termai-relay.fariassamuel0000.workers.dev",
            "012345",
        )

        assertTrue(result is TermaiApi.Result.Error)
        assertTrue((result as TermaiApi.Result.Error).message.contains("não corresponde"))
    }

    private fun validInvite(relayBaseUrl: String): String {
        val key = ByteArray(32) { it.toByte() }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(key)
            .joinToString("") { "%02x".format(it) }
        return RelayInvite(
            relayUrl = relayBaseUrl.replaceFirst("https://", "wss://") + "/v1/connect",
            gatewayId = "gw_test_12345678",
            gatewayPublicKey = key,
            fingerprint = fingerprint,
            grant = "A".repeat(43),
            expiresAt = System.currentTimeMillis() + 60_000,
        ).toUri()
    }

    @Test
    fun `maps structured pairing errors without exposing remote text`() {
        val body = """{"error":{"code":"invalid_pairing_code","message":"code 123456 was rejected"}}"""
        val message = TermaiApi.mapHttpError(401, body)
        assertEquals(
            "Código de pareamento inválido ou expirado. Confira os seis dígitos e tente novamente.",
            message,
        )
        assertFalse(message.contains("123456"))
        assertFalse(message.contains("rejected"))
    }

    @Test
    fun mapsRecognizedMessageWhenCodeIsAbsent() {
        assertEquals(
            "Código de pareamento inválido ou expirado. Confira os seis dígitos e tente novamente.",
            TermaiApi.mapHttpError(401, """{"error":{"message":"invalid pairing code"}}"""),
        )
    }

    @Test
    fun `maps string error format for pairing code`() {
        assertEquals(
            "Código de pareamento inválido ou expirado. Confira os seis dígitos e tente novamente.",
            TermaiApi.mapHttpError(401, """{"error":"invalid_pairing_code"}"""),
        )
    }

    @Test
    fun `maps known authentication and scope errors`() {
        assertEquals(
            "Token do dispositivo inválido ou expirado. Faça o pareamento novamente.",
            TermaiApi.mapHttpError(401, """{"error":{"code":"invalid_token"}}"""),
        )
        assertEquals(
            "O dispositivo não tem permissão para esta operação.",
            TermaiApi.mapHttpError(403, """{"error":{"code":"insufficient_scope"}}"""),
        )
    }

    @Test
    fun `classifies an untrusted host response without displaying host text`() {
        val body = """{"error":"Host 'portal.internal' is not trusted."}"""
        val message = TermaiApi.mapHttpError(400, body)
        assertEquals(
            "A resposta veio de um serviço diferente do Gateway TermAI. Verifique o endereço público da ponte.",
            message,
        )
        assertFalse(message.contains("portal.internal"))
        assertFalse(message.contains("not trusted"))
    }

    @Test
    fun `classifies portal signature header without exposing header value`() {
        val message = TermaiApi.mapHttpError(
            400,
            """{"error":"upstream rejected request"}""",
            "g1-portal-private-release",
        )
        assertTrue(message.contains("serviço diferente"))
        assertFalse(message.contains("g1-portal-private-release"))
    }

    @Test
    fun `unexpected html malformed and empty bodies use status fallback`() {
        val html = "<html><body>Host 'private.example' is not trusted</body></html>"
        assertEquals("Falha na ponte (HTTP 400).", TermaiApi.mapHttpError(400, html))
        assertEquals("Falha na ponte (HTTP 400).", TermaiApi.mapHttpError(400, "{malformed"))
        assertEquals("Falha na ponte (HTTP 400).", TermaiApi.mapHttpError(400, ""))
        assertEquals("Falha na ponte (HTTP 400).", TermaiApi.mapHttpError(400, null))
    }

    @Test
    fun `unknown codes and oversized bodies never expose remote content`() {
        val secret = "bearer-secret-should-never-be-shown"
        val body = """{"error":{"code":"unknown_remote_error","message":"$secret"}}"""
        val message = TermaiApi.mapHttpError(401, body)
        assertEquals("A ponte recusou a solicitação (HTTP 401).", message)
        assertFalse(message.contains(secret))

        val oversized = """{"error":{"code":"invalid_pairing_code","message":"${"x".repeat(5000)}"}}"""
        assertEquals("Falha na ponte (HTTP 400).", TermaiApi.mapHttpError(400, oversized))
    }

    @Test
    fun `generic status mappings remain available`() {
        assertEquals("Rota não encontrada na ponte (HTTP 404). Verifique a URL.", TermaiApi.mapHttpError(404))
        assertEquals("Muitas requisições em sequência (HTTP 429). Aguarde alguns segundos.", TermaiApi.mapHttpError(429))
        assertEquals("Erro interno na ponte do TermAI (HTTP 503).", TermaiApi.mapHttpError(503))
    }

    @Test
    fun `formatShortTime extracts HH mm from ISO-8601 timestamp`() {
        assertEquals("14:32", TermaiApi.formatShortTime("2026-12-19T14:32:05Z"))
        assertEquals("Ontem", TermaiApi.formatShortTime("Ontem"))
        assertEquals("", TermaiApi.formatShortTime(""))
    }

    @Test
    fun `iconForTool maps expected tool families`() {
        assertEquals(ToolIconType.SEARCH, TermaiApi.iconForTool("Read"))
        assertEquals(ToolIconType.SEARCH, TermaiApi.iconForTool("Grep"))
        assertEquals(ToolIconType.TERMINAL, TermaiApi.iconForTool("Exec"))
        assertEquals(ToolIconType.BUILD, TermaiApi.iconForTool("build"))
        assertEquals(ToolIconType.DATABASE, TermaiApi.iconForTool("psql"))
    }
}
