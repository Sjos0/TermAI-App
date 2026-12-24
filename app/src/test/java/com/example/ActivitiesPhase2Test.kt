package com.example

import com.example.data.ActivityStatus
import com.example.data.ActivityStep
import com.example.data.ActivityTask
import com.example.data.TermaiApi
import com.example.ui.screens.activityStepDisplayLabel
import com.example.ui.screens.activityTaskDisplayTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ActivitiesPhase2Test {
    @Test
    fun parseSseToolReadsActivityAndTaskTitle() {
        val raw = """{"payload":{"toolCallId":"c1","toolName":"exec","detail":"ls -la","activity":"Listando arquivos","taskTitle":"Revisando pasta","status":"succeeded","elapsedMs":35,"output":"a.txt"}}"""
        val ev = TermaiApi.parseSseEventResult("tool", raw) as? TermaiApi.StreamEvent.Tool
        assertNotNull(ev)
        assertEquals("c1", ev!!.toolCallId)
        assertEquals("exec", ev.name)
        assertEquals("Listando arquivos", ev.activity)
        assertEquals("Revisando pasta", ev.taskTitle)
        assertEquals(35L, ev.elapsedMs)
        assertEquals("succeeded", ev.status)
    }

    @Test
    fun parseActivitiesJsonBuildsTasksAndStatuses() {
        val body = """{"session_id":"s1","tasks":[{"run_id":"r1","task_title":"Organizando","status":"failed","steps":[{"tool_call_id":"t1","tool":"exec","activity":"Rodando teste","detail":"ls","output":"ok","status":"succeeded","elapsed_ms":10},{"tool_call_id":"t2","tool":"Read","detail":"README.md","status":"denied"}]}]}"""
        val tasks = TermaiApi.parseActivitiesJson(body)
        assertEquals(1, tasks.size)
        assertEquals("Organizando", tasks[0].taskTitle)
        assertEquals(ActivityStatus.FAILED, tasks[0].status)
        assertEquals(2, tasks[0].steps.size)
        assertEquals(ActivityStatus.SUCCEEDED, tasks[0].steps[0].status)
        assertEquals(ActivityStatus.DENIED, tasks[0].steps[1].status)
        // Sem frase fixa inventada quando activity está vazio: cai no nome real da tool + argumento
        assertEquals("Read README.md", activityStepDisplayLabel(tasks[0].steps[1]))
    }

    @Test
    fun taskTitleFallsBackToFirstStepRealData() {
        val task = ActivityTask(
            runId = "r2",
            taskTitle = "",
            steps = listOf(ActivityStep(toolCallId = "t1", tool = "exec", detail = "git status")),
        )
        assertEquals("exec git status", activityTaskDisplayTitle(task))
        assertTrue(TermaiApi.parseActivitiesJson("{broken").isEmpty())
    }
}
