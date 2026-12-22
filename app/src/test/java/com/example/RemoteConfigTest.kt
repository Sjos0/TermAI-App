package com.example

import com.example.data.RequestConfig
import com.example.data.TermaiApi
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteConfigTest {
    private val sampleSnapshotJson = JSONObject().apply {
        put("flush", JSONObject().apply {
            put("enabled", true)
            put("tokens", 45000)
            put("min_tokens", 5000)
            put("default_tokens", 40000)
        })
        put("request", JSONObject().apply {
            put("timeout", 35)
            put("idle_timeout", 30)
            put("max_retries", 3)
            put("retry_mode", "exponential")
            put("retry_max", 4)
            put("retry_static", 5)
            put("mode", "stream")
            put("wait_timeout", 25)
            put("reasoning_effort", "medium")
            put("fallback_transparency", true)
        })
        put("thinking", JSONObject().apply {
            put("enabled", true)
            put("effort", "high")
            put("mode", "compact")
        })
        put("hooks", JSONObject().apply {
            put("max_tool_retries", 4)
            put("max_iter", 50)
            put("permissions", JSONArray().apply {
                put(JSONObject().put("name", "Exec").put("status", "always"))
                put(JSONObject().put("name", "subagents_kill").put("status", "ask"))
                put(JSONObject().put("name", "Write").put("status", "blocked"))
            })
            put("bash_patterns", JSONArray(listOf("echo *", "ls *")))
        })
        put("skills", JSONObject().apply {
            put("agent_name", "main")
            put("global", JSONArray().apply {
                put(JSONObject().put("name", "skill-a").put("description", "Desc A"))
            })
            put("installed", JSONArray().apply {
                put(JSONObject().put("name", "skill-b").put("description", "Desc B"))
            })
        })
        put("web_tools", JSONObject().apply {
            put("enabled", true)
            put("provider", "tavily_search")
            put("fallback_enabled", true)
            put("fallback_chain", JSONArray(listOf("tavily_search", "duckduckgo_search", "google_grounding")))
            put("has_google_key", true)
            put("google_key_masked", "AIza••••1234")
            put("has_tavily_key", false)
            put("tavily_key_masked", "")
        })
        put("connectors", JSONObject().apply {
            put("status", "in_development")
            put("label", "Em desenvolvimento")
            put("detail", "Streamable HTTP validado (21/21)")
        })
        put("tools", JSONObject().apply {
            put("agent_name", "main")
            put("items", JSONArray().apply {
                put(JSONObject().put("name", "Exec").put("description", "Run shell").put("enabled", true))
                put(JSONObject().put("name", "web_search").put("description", "Search").put("enabled", false))
            })
        })
        put("subagents", JSONObject().apply {
            put("primary", "kilo/kilo-auto/free")
            put("fallbacks", JSONArray(listOf("openrouter/model-a")))
        })
        put("available_models", JSONArray().apply {
            put(JSONObject().put("ref", "kilo/kilo-auto/free").put("provider", "kilo").put("id", "kilo-auto/free"))
        })
    }.toString()

    @Test
    fun `parseRemoteConfig parses all nine CLI config sections and preserves masked keys`() {
        val cfg = TermaiApi.parseRemoteConfig(sampleSnapshotJson)
        assertTrue(cfg.flush.enabled)
        assertEquals(45000, cfg.flush.tokens)
        assertEquals(35, cfg.request.timeout)
        assertEquals(3, cfg.request.maxRetries)
        assertTrue(cfg.request.fallbackTransparency)
        assertTrue(cfg.thinking.enabled)
        assertEquals("high", cfg.thinking.effort)
        assertEquals("compact", cfg.thinking.mode)
        assertEquals(4, cfg.hooks.maxToolRetries)
        assertEquals(50, cfg.hooks.maxIter)
        assertEquals(3, cfg.hooks.permissions.size)
        assertEquals("blocked", cfg.hooks.permissions[2].status)
        assertEquals(listOf("echo *", "ls *"), cfg.hooks.bashPatterns)
        assertEquals(1, cfg.skills.global.size)
        assertEquals("skill-b", cfg.skills.installed.first().name)
        assertTrue(cfg.webTools.enabled)
        assertEquals("tavily_search", cfg.webTools.provider)
        assertTrue(cfg.webTools.hasGoogleKey)
        assertEquals("AIza••••1234", cfg.webTools.googleKeyMasked)
        assertFalse(cfg.webTools.hasTavilyKey)
        assertEquals("in_development", cfg.connectors.status)
        assertEquals(2, cfg.tools.items.size)
        assertFalse(cfg.tools.items[1].enabled)
        assertEquals("kilo/kilo-auto/free", cfg.subagents.primary)
        assertEquals(listOf("openrouter/model-a"), cfg.subagents.fallbacks)
        assertEquals(1, cfg.availableModels.size)
    }

    @Test
    fun `parseRemoteConfig uses safe defaults when snapshot is empty`() {
        val cfg = TermaiApi.parseRemoteConfig("{}")
        assertTrue(cfg.flush.enabled)
        assertEquals(40000, cfg.flush.tokens)
        assertEquals(180, cfg.request.timeout)
        assertEquals(3, cfg.hooks.maxToolRetries)
        assertFalse(cfg.thinking.enabled)
        assertFalse(cfg.webTools.enabled)
        assertEquals("in_development", cfg.connectors.status)
        assertTrue(cfg.hooks.permissions.isEmpty())
    }

    @Test
    fun `payload builders serialize exact Gateway contract`() {
        assertEquals("flush", TermaiApi.buildFlushPayload(false, 20000).getString("section"))
        assertEquals(20000, TermaiApi.buildFlushPayload(false, 20000).getInt("tokens"))

        val reqPayload = TermaiApi.buildRequestPayload(RequestConfig(timeout = 60, maxRetries = 5))
        assertEquals("request", reqPayload.getString("section"))
        assertEquals(60, reqPayload.getInt("timeout"))
        assertEquals(5, reqPayload.getInt("max_retries"))

        val hookPayload = TermaiApi.buildHooksPayload(maxToolRetries = 7, maxIter = 0)
        assertEquals("hooks", hookPayload.getString("section"))
        assertEquals(7, hookPayload.getInt("max_tool_retries"))
        assertEquals(0, hookPayload.getInt("max_iter"))

        val permSet = TermaiApi.buildPermissionSetPayload("Exec", "always")
        assertEquals("permissions", permSet.getString("section"))
        assertEquals("set", permSet.getString("action"))
        assertEquals("Exec", permSet.getString("tool"))

        val permAll = TermaiApi.buildPermissionAllowAllPayload()
        assertEquals("allow_all", permAll.getString("action"))

        val bashAdd = TermaiApi.buildBashPatternPayload("add", " git status ")
        assertEquals("bash_patterns", bashAdd.getString("section"))
        assertEquals("git status", bashAdd.getString("pattern"))

        val skillInstall = TermaiApi.buildSkillPayload("install", "my-skill")
        assertEquals("skills", skillInstall.getString("section"))
        assertEquals("install", skillInstall.getString("action"))
        assertEquals("my-skill", skillInstall.getString("name"))

        val webPayload = TermaiApi.buildWebToolsPayload(enabled = true, provider = "duckduckgo_search")
        assertEquals("web_tools", webPayload.getString("section"))
        assertEquals("duckduckgo_search", webPayload.getString("provider"))

        val toolToggle = TermaiApi.buildToolTogglePayload("web_search", false)
        assertEquals("tools", toolToggle.getString("section"))
        assertFalse(toolToggle.getBoolean("enabled"))

        val subPayload = TermaiApi.buildSubagentsPayload("kilo/free", listOf("m1", " ", "m2"))
        assertEquals("subagents", subPayload.getString("section"))
        assertEquals(2, subPayload.getJSONArray("fallbacks").length())
    }

    @Test
    fun `getConfig and updateConfig perform authenticated HTTP round-trip`() = runBlocking {
        var capturedPath = ""
        var capturedMethod = ""
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedPath = req.url.encodedPath
                capturedMethod = req.method
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sampleSnapshotJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val api = TermaiApi(client = client, streamClient = client)

        val getRes = api.getConfig("https://gw.example.com", "secret-token")
        assertTrue(getRes is TermaiApi.Result.Success)
        assertEquals("/config", capturedPath)
        assertEquals("GET", capturedMethod)

        val postRes = api.updateConfig(
            "https://gw.example.com",
            "secret-token",
            TermaiApi.buildHooksPayload(maxToolRetries = 4, maxIter = 50),
        )
        assertTrue(postRes is TermaiApi.Result.Success)
        assertEquals("/config", capturedPath)
        assertEquals("POST", capturedMethod)
        assertEquals(50, (postRes as TermaiApi.Result.Success).data.hooks.maxIter)
    }

    @Test
    fun `updateConfig returns typed error on HTTP 400 validation failure`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(400)
                    .message("Bad Request")
                    .body("""{"error":"invalid_flush_tokens"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val api = TermaiApi(client = client, streamClient = client)

        val res = api.updateConfig(
            "https://gw.example.com",
            "secret-token",
            TermaiApi.buildFlushPayload(tokens = 100),
        )
        assertTrue(res is TermaiApi.Result.Error)
        assertEquals(400, (res as TermaiApi.Result.Error).httpCode)
    }
}
