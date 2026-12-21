package com.example

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppRoute
import com.example.data.MainTab
import com.example.data.TermAiUiState
import com.example.data.TermaiApi
import com.example.data.connectedToGateway
import com.example.ui.theme.TermAiTheme
import com.example.viewmodel.TermAiViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelayPairingNavigationUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun successfulHealthTransitionsTheRealAppRootToConversations() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        application.getSharedPreferences("termai_remoto_prefs", 0).edit().clear().commit()
        val viewModel = TermAiViewModel(application)
        val uiState = mutableStateOf(TermAiUiState())

        composeRule.setContent {
            TermAiTheme {
                TermAiAppRoot(uiState = uiState.value, viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag("connect_test_button").assertIsDisplayed()

        // The ViewModel applies this transition only after the authenticated health returns 200.
        uiState.value = uiState.value.connectedToGateway(
            "relay://saved",
            "relay-bearer-issued-once",
            TermaiApi.HealthResponse(ok = true, termaiVersion = "1.42.5", latencyMs = 12),
        )

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("conversations_list").assertIsDisplayed()
        assertEquals(AppRoute.MainShell, uiState.value.route)
        assertEquals(MainTab.CONVERSATIONS, uiState.value.selectedTab)
        assertEquals("relay-bearer-issued-once", uiState.value.connection.accessToken)
    }
}
