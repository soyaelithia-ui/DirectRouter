package com.directrouter.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.directrouter.app.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests for tab-switch draft preservation across [MainActivity] tabs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-xhdpi")
class MainActivityTabStateTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun switchingTabs_preservesUnsavedClientVpnDrafts() {
        composeRule.onNode(isSelectable() and hasText("Cliente VPN")).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("IP del Host"))
        composeRule.onNode(hasSetTextAction() and hasText("IP del Host"))
            .performTextReplacement("10.99.88.77")
        composeRule.waitForIdle()

        // Switch away to Router tab and back to Client VPN tab
        composeRule.onNode(isSelectable() and hasText("Router")).performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("Cliente VPN")).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("IP del Host"))
        composeRule.onNodeWithText("10.99.88.77").assertIsDisplayed()
    }

    @Test
    fun switchingTabs_preservesUnsavedSettingsDrafts() {
        composeRule.onNode(isSelectable() and hasText("Ajustes")).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Puerto del Proxy"))
        composeRule.onNode(hasSetTextAction() and hasText("Puerto del Proxy"))
            .performTextReplacement("9999")
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("IP específica"))
        composeRule.onAllNodesWithText("IP específica").onFirst().performClick()
        composeRule.waitForIdle()

        // Switch away to Router tab and back to Settings tab
        composeRule.onNode(isSelectable() and hasText("Router")).performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isSelectable() and hasText("Ajustes")).performClick()
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Puerto del Proxy"))
        composeRule.onNodeWithText("9999").assertIsDisplayed()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("IP personalizada (IPv4)"))
        composeRule.onNodeWithText("IP personalizada (IPv4)").assertIsDisplayed()
    }
}
