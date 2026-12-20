package com.example.data

/**
 * Keeps the durable "connected" marker tied to a successful health probe for the
 * current connection attempt. The callbacks allow the ViewModel to use PreferencesStore
 * while JVM tests can model process recreation with the same durable backing value.
 */
internal class ConnectionValidationState(
    private val isValidated: () -> Boolean,
    private val persistValidation: (Boolean) -> Boolean,
) {
    fun canRestore(serverUrl: String, accessToken: String): Boolean =
        isValidated() && serverUrl.isNotBlank() && accessToken.isNotBlank()

    fun invalidateBeforeAttempt(): Boolean = persistValidation(false)

    fun markValidated(): Boolean = persistValidation(true)
}

/**
 * Applies the same startup restoration decision used by TermAiViewModel. Keeping this
 * transformation pure lets the process-recreation regression exercise the actual route
 * and connected flag without constructing Android framework services in a JVM test.
 */
internal fun TermAiUiState.restoreSavedConnection(
    serverUrl: String,
    accessToken: String,
    validation: ConnectionValidationState,
): TermAiUiState {
    val canRestore = validation.canRestore(serverUrl, accessToken)
    return copy(
        route = if (canRestore) AppRoute.MainShell else AppRoute.Connection(fromSettings = false),
        connection = connection.copy(
            serverUrl = serverUrl,
            accessToken = accessToken,
            isConnected = canRestore,
        ),
    )
}
