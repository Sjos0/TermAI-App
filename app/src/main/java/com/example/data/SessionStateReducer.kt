package com.example.data

object SessionStateReducer {
    const val STARTUP_CONNECT_TIMEOUT_MS: Long = 60_000L

    /**
     * Only allows exiting the Connecting splash overlay when real server health
     * AND initial session sync succeeded with no offline/error banner active.
     */
    fun evaluateStartupGate(
        healthOk: Boolean,
        sessionsLoaded: Boolean,
        isOffline: Boolean,
        offlineBannerMessage: String?,
    ): StartupConnectStatus {
        return if (healthOk && sessionsLoaded && !isOffline && offlineBannerMessage.isNullOrBlank()) {
            StartupConnectStatus.READY
        } else {
            StartupConnectStatus.FAILED
        }
    }

    /**
     * Atomically swaps an optimistic local session ID to the server-assigned ID,
     * preserving every message (including the user's optimistic message).
     */
    fun swapSessionIdPreservingMessages(
        sessions: List<ChatSession>,
        oldId: String,
        newId: String,
    ): List<ChatSession> {
        if (oldId == newId) return sessions
        var found = false
        val updated = sessions.map { s ->
            if (s.id == oldId) {
                found = true
                s.copy(id = newId)
            } else {
                s
            }
        }
        return if (found) updated else sessions
    }

    /**
     * Merges remote messages from the server with local messages without ever
     * dropping a user's sent, sending, or failed message (and without duplicating
     * messages once the server echoes them back).
     */
    fun mergeRemoteMessagesPreservingUser(
        remoteMessages: List<ChatItem>,
        localMessages: List<ChatItem>,
        sessionIsGenerating: Boolean,
    ): List<ChatItem> {
        val remoteIds = remoteMessages.map { it.id }.toSet()
        val remoteUserTexts = remoteMessages
            .filterIsInstance<ChatItem.UserMessage>()
            .map { normalizeText(it.text) }
            .toMutableSet()

        val preservedLocal = localMessages.filter { local ->
            if (local.id in remoteIds) return@filter false
            when (local) {
                is ChatItem.UserMessage -> {
                    val norm = normalizeText(local.text)
                    val alreadyEchoed = norm.isNotEmpty() && norm in remoteUserTexts
                    if (alreadyEchoed) {
                        false
                    } else {
                        // Never drop SENDING, FAILED, or un-echoed SENT user messages
                        remoteUserTexts.add(norm)
                        true
                    }
                }
                is ChatItem.AssistantMessage -> local.isStreaming && sessionIsGenerating
                else -> false
            }
        }
        return if (preservedLocal.isEmpty()) remoteMessages else remoteMessages + preservedLocal
    }

    private fun normalizeText(text: String): String =
        TermaiApi.stripLeadingTimestamp(text).trim().replace(Regex("\\s+"), " ")
}
