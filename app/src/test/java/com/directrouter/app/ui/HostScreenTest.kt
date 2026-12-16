package com.directrouter.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.directrouter.app.data.AppThemeMode
import com.directrouter.app.data.HostShareMode
import com.directrouter.app.data.RouterSettings
import com.directrouter.app.host.HostServiceState
import com.directrouter.app.host.ServiceStatus
import com.directrouter.app.proxy.TrafficSnapshot
import com.directrouter.app.ui.host.HostScreen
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
}
