package com.example

import com.example.data.ChatItem
import com.example.data.ChatSession
import com.example.data.MessageSendState
import com.example.data.SessionStateReducer
import com.example.data.SessionStatus
import com.example.data.StartupConnectStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupAndMessagePersistenceTest {

    @Test
    fun startupTimeoutIsExactlyOneMinute() {
        assertEquals(60_000L, SessionStateReducer.STARTUP_CONNECT_TIMEOUT_MS)
    }

    @Test
    fun startupGateOnlyOpensWhenGenuinelyOnlineWithoutErrors() {
        assertEquals(
            StartupConnectStatus.READY,
            SessionStateReducer.evaluateStartupGate(
                healthOk = true,
                sessionsLoaded = true,
                isOffline = false,
                offlineBannerMessage = null,
            ),
        )
        assertEquals(
            StartupConnectStatus.FAILED,
            SessionStateReducer.evaluateStartupGate(
                healthOk = true,
                sessionsLoaded = false,
                isOffline = false,
                offlineBannerMessage = null,
            ),
        )
        assertEquals(
            StartupConnectStatus.FAILED,
            SessionStateReducer.evaluateStartupGate(
                healthOk = true,
                sessionsLoaded = true,
                isOffline = true,
                offlineBannerMessage = null,
            ),
        )
        assertEquals(
            StartupConnectStatus.FAILED,
            SessionStateReducer.evaluateStartupGate(
                healthOk = true,
                sessionsLoaded = true,
                isOffline = false,
                offlineBannerMessage = "Sem conexão · Exibindo cache local",
            ),
        )
        assertEquals(
            StartupConnectStatus.FAILED,
            SessionStateReducer.evaluateStartupGate(
                healthOk = false,
                sessionsLoaded = true,
                isOffline = false,
                offlineBannerMessage = null,
            ),
        )
    }

    @Test
    fun userMessageNeverDisappearsDuringRemoteSyncBeforeServerEcho() {
        val localUser = ChatItem.UserMessage(
            id = "u_local_1",
            text = "Eae mn, boa noite ou bom dia?",
            timestamp = "20:05",
            sendState = MessageSendState.SENDING,
        )
        val mergedWhileSending = SessionStateReducer.mergeRemoteMessagesPreservingUser(
            remoteMessages = emptyList(),
            localMessages = listOf(localUser),
            sessionIsGenerating = true,
        )
        assertEquals(1, mergedWhileSending.size)
        assertEquals("Eae mn, boa noite ou bom dia?", (mergedWhileSending[0] as ChatItem.UserMessage).text)

        val sentUser = localUser.copy(sendState = MessageSendState.SENT)
        val mergedAfterIdle = SessionStateReducer.mergeRemoteMessagesPreservingUser(
            remoteMessages = emptyList(),
            localMessages = listOf(sentUser),
            sessionIsGenerating = false,
        )
        assertEquals(1, mergedAfterIdle.size)
        assertEquals("Eae mn, boa noite ou bom dia?", (mergedAfterIdle[0] as ChatItem.UserMessage).text)

        val failedUser = localUser.copy(sendState = MessageSendState.FAILED, errorMessage = "Sem conexão")
        val mergedFailed = SessionStateReducer.mergeRemoteMessagesPreservingUser(
            remoteMessages = emptyList(),
            localMessages = listOf(failedUser),
            sessionIsGenerating = false,
        )
        assertEquals(1, mergedFailed.size)
        assertEquals(MessageSendState.FAILED, (mergedFailed[0] as ChatItem.UserMessage).sendState)
    }

    @Test
    fun userMessageDoesNotDuplicateWhenServerEchoesItWithDifferentId() {
        val localUser = ChatItem.UserMessage(
            id = "u_local_1",
            text = "Eae mn, boa noite ou bom dia?",
            timestamp = "20:05",
            sendState = MessageSendState.SENT,
        )
        val remoteUser = ChatItem.UserMessage(
            id = "srv_99",
            text = "[2026-12-23 20:05:10] Eae mn, boa noite ou bom dia?",
            timestamp = "20:05",
            sendState = MessageSendState.SENT,
        )
        val merged = SessionStateReducer.mergeRemoteMessagesPreservingUser(
            remoteMessages = listOf(remoteUser),
            localMessages = listOf(localUser),
            sessionIsGenerating = false,
        )
        assertEquals(1, merged.size)
        assertEquals("srv_99", merged[0].id)
    }

    @Test
    fun swapSessionIdMigratesLocalSessionWithoutLosingMessages() {
        val userMsg = ChatItem.UserMessage(
            id = "u_1",
            text = "Oi TermAI",
            timestamp = "20:05",
            sendState = MessageSendState.SENDING,
        )
        val localSession = ChatSession(
            id = "local_abc123",
            title = "Oi TermAI",
            preview = "Oi TermAI",
            timestampLabel = "20:05",
            status = SessionStatus.GENERATING,
            messages = listOf(userMsg),
        )
        val otherSession = ChatSession(
            id = "srv_old",
            title = "Antiga",
            preview = "ok",
            timestampLabel = "18:00",
            status = SessionStatus.IDLE,
        )
        val swapped = SessionStateReducer.swapSessionIdPreservingMessages(
            sessions = listOf(localSession, otherSession),
            oldId = "local_abc123",
            newId = "srv_new_42",
        )
        assertEquals(2, swapped.size)
        assertEquals("srv_new_42", swapped[0].id)
        assertEquals(1, swapped[0].messages.size)
        assertTrue(swapped[0].messages[0] is ChatItem.UserMessage)
        assertEquals("srv_old", swapped[1].id)
    }
}
