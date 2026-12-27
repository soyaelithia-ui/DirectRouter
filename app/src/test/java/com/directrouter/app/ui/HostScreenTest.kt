package com.directrouter.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.directrouter.app.data.AppThemeMode
import com.directrouter.app.data.BindMode
import com.directrouter.app.data.HostShareMode
import com.directrouter.app.data.RouterSettings
import com.directrouter.app.host.HostServiceState
import com.directrouter.app.host.ServiceStatus
import com.directrouter.app.proxy.TrafficSnapshot
import com.directrouter.app.ui.host.HostScreen
import com.directrouter.app.ui.host.QuickPortAndBindDialogContent
import com.directrouter.app.ui.host.resolveQuickEditEffectiveIp
import com.directrouter.app.ui.theme.DirectRouterTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose UI tests for [HostScreen] running on the JVM via Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-xhdpi")
class HostScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderHost(
        state: HostServiceState,
        settings: RouterSettings = RouterSettings(hostShareMode = HostShareMode.NATIVE_TETHERING),
        onStart: () -> Unit = {},
        onStop: () -> Unit = {},
        onSelectShareMode: (HostShareMode) -> Unit = {},
    ) {
        composeRule.setContent {
            DirectRouterTheme(themeMode = AppThemeMode.LIGHT, dynamicColor = false) {
                HostScreen(
                    hostState = state,
                    settings = settings,
                    onStartRouter = onStart,
                    onStopRouter = onStop,
                    onSelectShareMode = onSelectShareMode,
                    onShowMessage = {},
                )
            }
        }
    }

    @Test
    fun stoppedHost_showsStartButtonAndStoppedPill() {
        renderHost(HostServiceState(status = ServiceStatus.STOPPED))

        composeRule.onNodeWithText("Router Detenido").assertIsDisplayed()
        composeRule.onNodeWithText("ENCENDER").assertIsDisplayed()
    }

    @Test
    fun startButton_invokesStartCallback() {
        var starts = 0
        renderHost(HostServiceState(status = ServiceStatus.STOPPED), onStart = { starts++ })

        composeRule.onNodeWithText("ENCENDER").performClick()
        composeRule.waitForIdle()

        assertEquals(1, starts)
    }

    @Test
    fun runningNativeTethering_showsActivePillAndStopButton() {
        renderHost(
            HostServiceState(
                status = ServiceStatus.RUNNING,
                shareMode = HostShareMode.NATIVE_TETHERING,
                ipAddress = "192.168.97.1",
                port = 8080,
                boundAddress = "192.168.97.1",
                localIpAddresses = listOf("192.168.97.1 (ap0)"),
            ),
        )

        composeRule.onNodeWithText("Proxy Tethering Activo").assertIsDisplayed()
        composeRule.onNodeWithText("APAGAR").assertIsDisplayed()
    }

    @Test
    fun stopButton_invokesStopCallbackWhenRunning() {
        var stops = 0
        renderHost(
            HostServiceState(status = ServiceStatus.RUNNING, shareMode = HostShareMode.NATIVE_TETHERING),
            onStop = { stops++ },
        )

        composeRule.onNodeWithText("APAGAR").performClick()
        composeRule.waitForIdle()

        assertEquals(1, stops)
    }

    @Test
    fun modeSelector_switchesToWifiDirect() {
        val selected = mutableListOf<HostShareMode>()
        renderHost(
            HostServiceState(status = ServiceStatus.STOPPED),
            onSelectShareMode = { selected += it },
        )

        composeRule.onNodeWithText("Wi-Fi Direct").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(HostShareMode.WIFI_DIRECT), selected)
    }

    @Test
    fun errorState_surfacesTheMessage() {
        renderHost(
            HostServiceState(
                status = ServiceStatus.ERROR,
                errorMessage = "No se detectó ninguna interfaz de tethering",
            ),
        )

        composeRule.onNodeWithText("Error de inicio").assertIsDisplayed()
        composeRule.onNodeWithText("No se detectó ninguna interfaz de tethering", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun trafficCounters_renderLiveSpeed() {
        renderHost(
            HostServiceState(
                status = ServiceStatus.RUNNING,
                shareMode = HostShareMode.NATIVE_TETHERING,
                traffic = TrafficSnapshot(
                    activeConnections = 3,
                    totalConnections = 42,
                    bytesUp = 2L * 1024 * 1024,
                    bytesDown = 8L * 1024 * 1024,
                    uploadBytesPerSec = 12_000,
                    downloadBytesPerSec = 4_800_000,
                    startedAtEpochMs = 1_000L,
                ),
            ),
        )
        // Scroll the LazyColumn to bring the stats card into composition.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Conexiones activas", substring = true))
        // "Conexiones activas" appears in both the metric label and footer.
        composeRule.onAllNodesWithText("Conexiones activas", substring = true)
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun wifiDirect_blankPassphrase_disablesQrButtonAndShowsGeneratingPlaceholder() {
        renderHost(
            state = HostServiceState(status = ServiceStatus.STOPPED),
            settings = RouterSettings(hostShareMode = HostShareMode.WIFI_DIRECT, passphrase = ""),
        )

        composeRule.onNodeWithText("Mostrar código QR Wi-Fi")
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Mostrar u ocultar")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("Generando…").assertIsDisplayed()
    }

    @Test
    fun wifiDirect_validPassphrase_enablesQrButton() {
        renderHost(
            state = HostServiceState(status = ServiceStatus.STOPPED),
            settings = RouterSettings(
                hostShareMode = HostShareMode.WIFI_DIRECT,
                passphrase = "ValidPass#2026",
            ),
        )

        composeRule.onNodeWithText("Mostrar código QR Wi-Fi")
            .performScrollTo()
            .assertIsEnabled()
    }

    @Test
    fun modeSelector_switchesBackToWifiDirectAfterStoppingAndRecomposition() {
        var hostState by mutableStateOf(
            HostServiceState(
                status = ServiceStatus.RUNNING,
                shareMode = HostShareMode.NATIVE_TETHERING,
            ),
        )
        var settings by mutableStateOf(
            RouterSettings(hostShareMode = HostShareMode.NATIVE_TETHERING),
        )
        val selected = mutableListOf<HostShareMode>()
        val messages = mutableListOf<String>()

        composeRule.setContent {
            DirectRouterTheme(themeMode = AppThemeMode.LIGHT, dynamicColor = false) {
                HostScreen(
                    hostState = hostState,
                    settings = settings,
                    onStartRouter = {},
                    onStopRouter = {},
                    onSelectShareMode = { mode ->
                        selected += mode
                        settings = settings.copy(hostShareMode = mode)
                    },
                    onShowMessage = { messages += it },
                )
            }
        }

        // Blocked while running
        composeRule.onNodeWithText("Wi-Fi Direct").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<HostShareMode>(), selected)
        assertEquals(listOf("Apaga el router para cambiar de modo"), messages)

        // Stop router -> recomposition must update the click closure (BUG-13)
        hostState = HostServiceState(
            status = ServiceStatus.STOPPED,
            shareMode = HostShareMode.NATIVE_TETHERING,
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Wi-Fi Direct").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(HostShareMode.WIFI_DIRECT), selected)

        // Switch to Native Tethering and back to Wi-Fi Direct after recompositions
        composeRule.onNodeWithText("Tethering Nativo").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Wi-Fi Direct").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                HostShareMode.WIFI_DIRECT,
                HostShareMode.NATIVE_TETHERING,
                HostShareMode.WIFI_DIRECT,
            ),
            selected,
        )
    }

    @Test
    fun runningHost_usesLiveHostStateForSecurityBadgesInsteadOfPendingSettings() {
        renderHost(
            state = HostServiceState(
                status = ServiceStatus.RUNNING,
                shareMode = HostShareMode.NATIVE_TETHERING,
                isBoundAllInterfaces = true,
                isProxyAuthEnabled = true,
                isAntiSsrfEnabled = false,
            ),
            settings = RouterSettings(
                hostShareMode = HostShareMode.NATIVE_TETHERING,
                bindMode = BindMode.AUTO_LOCAL,
                proxyAuthEnabled = false,
                proxyAuthPassword = "",
                blockLocalhostAccess = true,
            ),
        )

        composeRule.onAllNodesWithText("0.0.0.0 — Todas las interfaces").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Auth activa").onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText("Anti-SSRF").fetchSemanticsNodes().let { nodes ->
            assertEquals(0, nodes.size)
        }
    }

    @Test
    fun wifiDirect_blankPassphrase_disablesPassphraseCopyButton() {
        renderHost(
            state = HostServiceState(status = ServiceStatus.STOPPED),
            settings = RouterSettings(hostShareMode = HostShareMode.WIFI_DIRECT, passphrase = ""),
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Credenciales Wi-Fi Direct y Proxy"))
        val copyButtons = composeRule.onAllNodesWithContentDescription("Copiar")
        copyButtons[0].assertIsEnabled()
        copyButtons[1].assertIsNotEnabled()
    }

    @Test
    fun quickEditDialogContent_whenRunning_showsApplyAndRestartAndInvokesCallback() {
        var applyAndRestartClicks = 0
        composeRule.setContent {
            DirectRouterTheme(themeMode = AppThemeMode.LIGHT, dynamicColor = false) {
                QuickPortAndBindDialogContent(
                    isRunning = true,
                    portInput = "8080",
                    onPortInputChange = {},
                    bindMode = BindMode.AUTO_LOCAL,
                    onBindModeChange = {},
                    customIpInput = "",
                    onCustomIpInputChange = {},
                    onApplyAndRestart = { applyAndRestartClicks++ },
                )
            }
        }

        composeRule.onNodeWithText("Aplicar y reiniciar")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, applyAndRestartClicks)
    }

    @Test
    fun prerequisitesCard_showsOpenAppSettingsFallback() {
        renderHost(
            state = HostServiceState(status = ServiceStatus.STOPPED),
            settings = RouterSettings(hostShareMode = HostShareMode.NATIVE_TETHERING),
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Abrir ajustes de la app"))
        composeRule.onNodeWithText("Abrir ajustes de la app").assertIsDisplayed()
    }

    @Test
    fun resolveQuickEditEffectiveIp_ignoresStaleInvalidDraftWhenNotSpecificIp() {
        assertEquals(
            "",
            resolveQuickEditEffectiveIp(
                bindMode = BindMode.AUTO_LOCAL,
                trimmedIp = "bad-ip",
                fallbackCustomIp = "",
            ),
        )
        assertEquals(
            "192.168.43.1",
            resolveQuickEditEffectiveIp(
                bindMode = BindMode.ALL_INTERFACES,
                trimmedIp = "bad-ip",
                fallbackCustomIp = "192.168.43.1",
            ),
        )
        assertEquals(
            "192.168.43.5",
            resolveQuickEditEffectiveIp(
                bindMode = BindMode.AUTO_LOCAL,
                trimmedIp = "192.168.43.5",
                fallbackCustomIp = "",
            ),
        )
        assertEquals(
            "bad-ip",
            resolveQuickEditEffectiveIp(
                bindMode = BindMode.SPECIFIC_IP,
                trimmedIp = "bad-ip",
                fallbackCustomIp = "192.168.43.1",
            ),
        )
    }
}
