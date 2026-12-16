package com.directrouter.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollToNode
import com.directrouter.app.client.ClientVpnState
import com.directrouter.app.data.AppThemeMode
import com.directrouter.app.data.HostShareMode
import com.directrouter.app.data.RouterSettings
import com.directrouter.app.host.HostServiceState
import com.directrouter.app.host.ServiceStatus
import com.directrouter.app.proxy.TrafficSnapshot
import com.directrouter.app.ui.client.ClientVpnScreen
import com.directrouter.app.ui.host.HostScreen
import com.directrouter.app.ui.theme.DirectRouterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Real UI tests: the composables are inflated, laid out and clicked for actual, on the JVM via
 * Robolectric (no emulator, no KVM). These cover the host power flow and the client screen's
 * callbacks, which is where a tethering regression would show up first.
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
        // The hero card renders without crashing on non-zero stats; connection count is shown.
        // HostScreen's root is a LazyColumn: off-screen items are not composed, so scroll the
        // list itself until the stats card exists.
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Conexiones activas", substring = true))
        // "Conexiones activas" appears in both the metric tile subtitle and the footer, so
        // assert on the list of matches rather than a single node.
        composeRule.onAllNodesWithText("Conexiones activas", substring = true)
            .onFirst()
            .assertIsDisplayed()
    }
}
