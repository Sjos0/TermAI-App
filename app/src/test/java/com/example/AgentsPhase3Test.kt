package com.example

import com.example.data.AgentSaveOutcome
import com.example.data.TermaiApi
import com.example.ui.screens.buildJsonFromFields
import com.example.ui.screens.parseJsonFields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AgentsPhase3Test {
    @Test
    fun parseAgentsJsonReadsList() {
        val body = """{"agents":[{"id":"main","name":"TermAI","workspace":"workspace"},{"id":"pesquisa","name":"Pesquisador","workspace":"agents/pesquisa/workspace"}]}"""
        val list = TermaiApi.parseAgentsJson(body)
        assertEquals(2, list.size)
        assertEquals("main", list[0].id)
        assertEquals("Pesquisador", list[1].name)
    }

    @Test
    fun parseAgentFileJsonReadsContentAndRevision() {
        val body = """{"agent_id":"main","file":"identity.json","content":"{\"nome\":\"TermAI\"}","revision":"0123456789abcdef"}"""
        val file = TermaiApi.parseAgentFileJson(body)
        assertEquals("0123456789abcdef", file.revision)
        assertTrue(file.content.contains("TermAI"))
    }

    @Test
    fun roundTripIdentityFormFields() {
        val keys = listOf("nome", "papel", "tom", "emoji", "avatar")
        val json = buildJsonFromFields(mapOf("nome" to "Ameno", "papel" to "Direto", "tom" to "calmo", "emoji" to "🤖", "avatar" to ""), keys)
        val parsed = parseJsonFields(json, keys)
        assertEquals("Ameno", parsed["nome"])
        assertEquals("Direto", parsed["papel"])
        assertEquals("🤖", parsed["emoji"])
    }

    @Test
    fun conflictOutcomeCarriesServerState() {
        val body = """{"error":{"code":"revision_conflict"},"current_revision":"fedcba9876543210","current_content":"{\"nome\":\"Outro\"}"}"""
        val conflict = TermaiApi.parseAgentConflictJson(body)
        assertTrue(conflict is AgentSaveOutcome.Conflict)
        val c = conflict as AgentSaveOutcome.Conflict
        assertEquals("fedcba9876543210", c.currentRevision)
        assertTrue(c.currentContent.contains("Outro"))
    }
}
