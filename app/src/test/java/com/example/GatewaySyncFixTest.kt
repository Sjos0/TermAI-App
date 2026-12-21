package com.example

import com.example.data.TermaiApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GatewaySyncFixTest {

    @Test
    fun parseApprovalRequestReadsNestedGatewayPayload() {
        val raw = """
            {
              "run_id": "run-123",
              "session_id": "sess-1",
              "approval_id": "appr-real-987",
              "payload": {
                "approvalId": "appr-real-987",
                "toolName": "Exec",
                "command": "hostname",
                "failedSub": "exec_sandbox"
              }
            }
        """.trimIndent()

        val event = TermaiApi.parseSseEventResult("approval_request", raw)
        assertTrue(event is TermaiApi.StreamEvent.Approval)
        val approval = event as TermaiApi.StreamEvent.Approval
        assertEquals("appr-real-987", approval.id)
        assertEquals("hostname", approval.command)
        assertTrue(approval.description.contains("Exec"))
    }

    @Test
    fun parseToolEventReadsNestedPayload() {
        val raw = """
            {
              "type": "tool.call",
              "payload": {
                "toolName": "Exec",
                "command": "uname -a"
              }
            }
        """.trimIndent()

        val event = TermaiApi.parseSseEventResult("tool", raw)
        assertTrue(event is TermaiApi.StreamEvent.Tool)
        val tool = event as TermaiApi.StreamEvent.Tool
        assertEquals("Exec", tool.name)
        assertEquals("uname -a", tool.detail)
    }

    @Test
    fun mapHttpErrorRecognizesGatewayApprovalAndBusyCodes() {
        val busy = TermaiApi.mapHttpError(409, """{"error":{"code":"runtime_busy"}}""")
        assertTrue(busy.contains("ocupado", ignoreCase = true))

        val notFound = TermaiApi.mapHttpError(404, """{"error":{"code":"approval_not_found"}}""")
        assertTrue(notFound.contains("aprovação", ignoreCase = true))

        val decided = TermaiApi.mapHttpError(409, """{"error":{"code":"approval_already_decided"}}""")
        assertTrue(decided.contains("respondida", ignoreCase = true))

        val expired = TermaiApi.mapHttpError(409, """{"error":{"code":"approval_expired"}}""")
        assertTrue(expired.contains("expirou", ignoreCase = true))
    }

    @Test
    fun streamErrorDefaultsToNonNetworkError() {
        val err = TermaiApi.StreamEvent.Error("ocupado")
        assertFalse(err.isNetworkError)
    }

    @Test
    fun cleansRawToolLabelsAndTimestampsAndMarkdown() {
        assertEquals("ferramenta", TermaiApi.cleanToolLabel("call"))
        assertEquals("ferramenta", TermaiApi.cleanToolLabel("call-3c30f0ce-7a40-46bd-a9a6-2d1fedd25cc1"))
        assertEquals("Exec", TermaiApi.cleanToolLabel("Exec"))

        assertEquals(
            "Qual e o nome dessa vps?",
            TermaiApi.stripLeadingTimestamp("[2026-12-21 16:47:06] Qual e o nome dessa vps?"),
        )
        assertEquals(
            "Ameno — Bugs Hunter",
            TermaiApi.stripMarkdownPreview("# Ameno — Bugs Hunter"),
        )
        assertEquals(
            "Triagem rápida",
            TermaiApi.stripMarkdownPreview("**Triagem** `rápida`"),
        )
    }

    @Test
    fun parsesStatusPhaseEventsLikeTermaiTui() {
        val inject = TermaiApi.parseSseEventResult("status", "{\"phase\":\"injetando\"}")
        assertTrue(inject is TermaiApi.StreamEvent.Status)
        assertEquals("Injetando memória", (inject as TermaiApi.StreamEvent.Status).phase)

        val req = TermaiApi.parseSseEventResult("status", "{\"phase\":\"requisitando\"}")
        assertEquals("Requisitando", (req as TermaiApi.StreamEvent.Status).phase)

        val think = TermaiApi.parseSseEventResult("thinking", "{\"label\":\"pensando\"}")
        assertEquals("Pensando", (think as TermaiApi.StreamEvent.Status).phase)
    }

    @Test
    fun mapsDistinctIconsForTermaiTools() {
        assertEquals(com.example.data.ToolIconType.TERMINAL, TermaiApi.iconForTool("Exec"))
        assertEquals(com.example.data.ToolIconType.READ, TermaiApi.iconForTool("Read"))
        assertEquals(com.example.data.ToolIconType.WRITE, TermaiApi.iconForTool("Write"))
        assertEquals(com.example.data.ToolIconType.EDIT, TermaiApi.iconForTool("Editor"))
        assertEquals(com.example.data.ToolIconType.SEARCH, TermaiApi.iconForTool("Grep"))
        assertEquals(com.example.data.ToolIconType.WEB, TermaiApi.iconForTool("WebFetch"))
        assertEquals(com.example.data.ToolIconType.MEMORY, TermaiApi.iconForTool("Memory"))
        assertEquals(com.example.data.ToolIconType.SUBAGENT, TermaiApi.iconForTool("Subagents"))
        assertEquals(com.example.data.ToolIconType.TODO, TermaiApi.iconForTool("Todo"))
        assertEquals(com.example.data.ToolIconType.CALCULATOR, TermaiApi.iconForTool("Calculator"))
    }
}
