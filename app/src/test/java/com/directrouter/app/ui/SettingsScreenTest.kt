package com.directrouter.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.directrouter.app.data.AppThemeMode
import com.directrouter.app.data.BindMode
import com.directrouter.app.data.RouterSettings
import com.directrouter.app.ui.settings.SettingsScreen
import com.directrouter.app.ui.theme.DirectRouterTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose UI tests for [SettingsScreen] running on the JVM via Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-xhdpi")
class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderSettings(
        settings: RouterSettings = RouterSettings(),
        isHostRunning: Boolean = false,
        onUpdateProxyPort: (Int) -> Boolean = { true },
        onUpdateKeepCpuAwake: (Boolean) -> Unit = {},
        onUpdateBindMode: (BindMode) -> Unit = {},
        onUpdateCustomBindIp: (String) -> Boolean = { true },
        onUpdateBindConfig: (BindMode, String) -> Boolean = { _, _ -> true },
        onSaveNetworkConfig: suspend (Int, BindMode, String, Boolean) -> Boolean = { _, _, _, _ -> true },
        onUpdateProxyAuth: (Boolean, String, String) -> Boolean = { _, _, _ -> true },
        onUpdateProxyAuthEnabled: (Boolean) -> Unit = {},
        onGenerateProxyAuthPassword: () -> String = { "GenPass12345" },
        onShowMessage: (String) -> Unit = {},
    ) {
        composeRule.setContent {
            DirectRouterTheme(themeMode = AppThemeMode.LIGHT, dynamicColor = false) {
                SettingsScreen(
                    settings = settings,
                    onUpdateProxyPort = onUpdateProxyPort,
                    onUpdateSsidSuffix = {},
                    onUpdatePassphrase = { true },
                    onRegeneratePassphrase = { "Passphrase1" },
                    onUpdateWifiBand = {},
                    onUpdateKeepCpuAwake = onUpdateKeepCpuAwake,
                    onShowMessage = onShowMessage,
                    isHostRunning = isHostRunning,
                    onRestartHost = {},
                    onUpdateBindMode = onUpdateBindMode,
                    onUpdateCustomBindIp = onUpdateCustomBindIp,
                    onUpdateBindConfig = onUpdateBindConfig,
                    onSaveNetworkConfig = onSaveNetworkConfig,
                    onUpdateProxyAuth = onUpdateProxyAuth,
                    onUpdateProxyAuthEnabled = onUpdateProxyAuthEnabled,
                    onGenerateProxyAuthPassword = onGenerateProxyAuthPassword,
                )
            }
        }
    }

    @Test
    fun proxyAuthSwitch_toggleOn_immediatelySyncsProxyAuthEnabled() {
        val authUpdates = mutableListOf<Triple<Boolean, String, String>>()
        renderSettings(
            settings = RouterSettings(
                proxyAuthEnabled = false,
                proxyAuthUsername = "router",
                proxyAuthPassword = "",
            ),
            onUpdateProxyAuth = { enabled, user, pass ->
                authUpdates += Triple(enabled, user, pass)
                true
            },
            onGenerateProxyAuthPassword = { "SecPass12345" },
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Autenticación Usuario/Contraseña"))
        composeRule.onNodeWithTag("settings_proxy_auth_switch").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(Triple(true, "router", "SecPass12345")), authUpdates)
    }

    @Test
    fun proxyAuthSwitch_toggleOffWithInvalidDraft_disablesCleanlyViaEnabledCallback() {
        val enabledUpdates = mutableListOf<Boolean>()
        val messages = mutableListOf<String>()
        renderSettings(
            settings = RouterSettings(
                proxyAuthEnabled = true,
                proxyAuthUsername = "router",
                proxyAuthPassword = "ValidPass12",
            ),
            onUpdateProxyAuthEnabled = { enabledUpdates += it },
            onShowMessage = { messages += it },
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Generar contraseña"))
        composeRule.onNodeWithText("Contraseña")
            .performScrollTo()
            .performTextReplacement("bad pass:")
        composeRule.waitForIdle()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Autenticación Usuario/Contraseña"))
        composeRule.onNodeWithTag("settings_proxy_auth_switch").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(false), enabledUpdates)
        assertTrue(messages.contains("Autenticación del proxy desactivada"))
        composeRule.onNodeWithText("Generar contraseña").assertDoesNotExist()
    }

    @Test
    fun bindMode_specificIpWithEmptyIp_waitsForValidIpSave() {
        val bindModeUpdates = mutableListOf<BindMode>()
        val bindConfigUpdates = mutableListOf<Pair<BindMode, String>>()
        renderSettings(
            settings = RouterSettings(bindMode = BindMode.AUTO_LOCAL, customBindIp = ""),
            onUpdateBindMode = { bindModeUpdates += it },
            onUpdateBindConfig = { mode, ip ->
                bindConfigUpdates += mode to ip
                true
            },
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("IP específica"))
        composeRule.onNodeWithText("IP específica").performClick()
        composeRule.waitForIdle()

        assertTrue(bindModeUpdates.isEmpty())
        assertTrue(bindConfigUpdates.isEmpty())

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("IP personalizada (IPv4)"))
        composeRule.onNodeWithText("IP personalizada (IPv4)")
            .assertIsDisplayed()
            .performTextReplacement("192.168.43.1")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_custom_ip_save_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(BindMode.SPECIFIC_IP to "192.168.43.1"), bindConfigUpdates)
    }

    @Test
    fun applyAndRestartRouter_awaitsAtomicNetworkSaveBeforeShowingFeedback() {
        val deferred = CompletableDeferred<Boolean>()
        val savedCalls = mutableListOf<List<Any>>()
        val messages = mutableListOf<String>()
        renderSettings(
            settings = RouterSettings(
                proxyPort = 8080,
                bindMode = BindMode.AUTO_LOCAL,
                customBindIp = "",
            ),
            isHostRunning = true,
            onSaveNetworkConfig = { port, mode, ip, restart ->
                savedCalls += listOf(port, mode, ip, restart)
                deferred.await()
            },
            onShowMessage = { messages += it },
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Aplicar y reiniciar router"))
        composeRule.onNodeWithText("Aplicar y reiniciar router").performClick()
        composeRule.waitForIdle()

        assertTrue(messages.isEmpty())
        composeRule.onNodeWithText("Aplicar y reiniciar router").assertIsNotEnabled()

        deferred.complete(true)
        composeRule.waitForIdle()

        assertEquals(listOf(listOf(8080, BindMode.AUTO_LOCAL, "", true)), savedCalls)
        assertEquals(listOf("Aplicando cambios y reiniciando router..."), messages)
    }

    @Test
    fun keepCpuAwakeSwitch_showsFeedbackWithRestartHintWhenRunning() {
        val awakeUpdates = mutableListOf<Boolean>()
        val messages = mutableListOf<String>()
        renderSettings(
            settings = RouterSettings(keepCpuAwake = true),
            isHostRunning = true,
            onUpdateKeepCpuAwake = { awakeUpdates += it },
            onShowMessage = { messages += it },
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Mantener CPU activa (WakeLock)"))
        composeRule.onNodeWithTag("settings_keep_cpu_awake_switch").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(false), awakeUpdates)
        assertEquals(listOf("WakeLock desactivado. Reinicia el router para aplicar."), messages)
    }

    @Test
    fun proxyAuthSwitch_toggleOnWithPreExistingCredentials_preservesExistingCreds() {
        val authUpdates = mutableListOf<Triple<Boolean, String, String>>()
        var generatedCalls = 0
        renderSettings(
            settings = RouterSettings(
                proxyAuthEnabled = false,
                proxyAuthUsername = "customUser",
                proxyAuthPassword = "ExistingPass9",
            ),
            onUpdateProxyAuth = { enabled, user, pass ->
                authUpdates += Triple(enabled, user, pass)
                true
            },
            onGenerateProxyAuthPassword = {
                generatedCalls++
                "ShouldNotBeUsed1"
            },
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Autenticación Usuario/Contraseña"))
        composeRule.onNodeWithTag("settings_proxy_auth_switch").performClick()
        composeRule.waitForIdle()

        assertEquals(0, generatedCalls)
        assertEquals(listOf(Triple(true, "customUser", "ExistingPass9")), authUpdates)
    }
}
