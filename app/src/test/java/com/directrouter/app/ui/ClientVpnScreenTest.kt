package com.directrouter.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import com.directrouter.app.ConnectionProbeState
import com.directrouter.app.client.ClientVpnState
import com.directrouter.app.data.AppThemeMode
import com.directrouter.app.data.RouterSettings
import com.directrouter.app.host.ServiceStatus
import com.directrouter.app.ui.client.ClientVpnScreen
import com.directrouter.app.ui.theme.DirectRouterTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.CompletableDeferred
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Compose UI tests for the client VPN screen: endpoint editing, probe and auth callbacks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-xhdpi")
class ClientVpnScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderClient(
        clientState: ClientVpnState = ClientVpnState(),
        settings: RouterSettings = RouterSettings(),
        probeState: ConnectionProbeState = ConnectionProbeState.Idle,
        onSaveEndpoint: suspend (String, Int) -> Boolean = { _, _ -> true },
        onProbe: (String, Int) -> Unit = { _, _ -> },
        onConnect: (String, Int) -> Unit = { _, _ -> },
        onUpdateAuth: (String, String) -> Unit = { _, _ -> },
        onShowMessage: (String) -> Unit = {},
    ) {
        composeRule.setContent {
            DirectRouterTheme(themeMode = AppThemeMode.LIGHT, dynamicColor = false) {
                ClientVpnScreen(
                    clientState = clientState,
                    settings = settings,
                    probeState = probeState,
                    onConnectVpn = onConnect,
                    onDisconnectVpn = {},
                    onSaveEndpoint = onSaveEndpoint,
                    onProbeConnection = onProbe,
                    onClearProbe = {},
                    onShowMessage = onShowMessage,
                    onUpdateClientAuth = onUpdateAuth,
                )
            }
        }
    }

    @Test
    fun stoppedClient_showsConnectButtonAndServerCard() {
        renderClient()

        composeRule.onNodeWithText("Conectar VPN").assertIsDisplayed()
        composeRule.onNodeWithText("Servidor Host DirectRouter").assertIsDisplayed()
    }

    @Test
    fun saveEndpoint_persistsEditedIpAndPort() {
        var savedIp: String? = null
        var savedPort: Int? = null
        val messages = mutableListOf<String>()
        renderClient(
            onSaveEndpoint = { ip, port ->
                savedIp = ip
                savedPort = port
                true
            },
            onShowMessage = { messages += it },
        )

        composeRule.onNodeWithText("192.168.49.1").performTextReplacement("192.168.97.1")
        composeRule.onNodeWithText("Guardar").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("192.168.97.1", savedIp)
        assertEquals(8080, savedPort)
        assertEquals(listOf("Servidor guardado"), messages)
    }

    @Test
    fun saveEndpoint_delayedPersistence_waitsBeforeShowingSuccess() {
        val saveDeferred = CompletableDeferred<Boolean>()
        val messages = mutableListOf<String>()
        renderClient(
            onSaveEndpoint = { _, _ -> saveDeferred.await() },
            onShowMessage = { messages += it },
        )

        composeRule.onNodeWithText("Guardar").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue("Success must not be displayed before persistence completes", messages.isEmpty())
        composeRule.onNodeWithText("Guardar").assertIsNotEnabled()

        saveDeferred.complete(true)
        composeRule.waitForIdle()

        assertEquals(listOf("Servidor guardado"), messages)
    }

    @Test
    fun saveEndpoint_persistenceFailure_showsFailureMessage() {
        val messages = mutableListOf<String>()
        renderClient(
            onSaveEndpoint = { _, _ -> false },
            onShowMessage = { messages += it },
        )

        composeRule.onNodeWithText("Guardar").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("No se pudo guardar el servidor"), messages)
    }

    @Test
    fun probeButton_sendsTheConfiguredEndpoint() {
        var probed: Pair<String, Int>? = null
        renderClient(
            settings = RouterSettings(clientHostIp = "10.42.0.1", clientHostPort = 9090),
            onProbe = { ip, port -> probed = ip to port },
        )

        composeRule.onNodeWithText("Probar conexión").performClick()
        composeRule.waitForIdle()

        assertEquals("10.42.0.1" to 9090, probed)
    }

    @Test
    fun probeSuccessBanner_reportsDiscoveredIp() {
        renderClient(
            probeState = ConnectionProbeState.Success(latencyMs = 12L, hostIp = "192.168.97.1"),
        )

        composeRule.onNodeWithText("192.168.97.1", substring = true).assertIsDisplayed()
    }

    @Test
    fun probeSuccessBanner_unsavedHost_omitsEndpointSavedText() {
        renderClient(
            probeState = ConnectionProbeState.Success(
                latencyMs = 12L,
                hostIp = "192.168.97.1",
                saved = false,
            ),
        )

        composeRule.onNodeWithText("Proxy alcanzable en 192.168.97.1 (12 ms).")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Endpoint guardado", substring = true)
            .assertDoesNotExist()
    }

    @Test
    fun probeSuccessBanner_savedHost_showsEndpointSavedText() {
        renderClient(
            probeState = ConnectionProbeState.Success(
                latencyMs = 12L,
                hostIp = "192.168.97.1",
                saved = true,
            ),
        )

        composeRule.onNodeWithText("Proxy alcanzable en 192.168.97.1 (12 ms). Endpoint guardado.")
            .assertIsDisplayed()
    }

    @Test
    fun runningClient_showsDisconnectAndUptime() {
        renderClient(
            clientState = ClientVpnState(
                status = ServiceStatus.RUNNING,
                startedAtEpochMs = System.currentTimeMillis() - 65_000L,
            ),
        )

        composeRule.onNodeWithText("Desconectar VPN").assertIsDisplayed()
    }

    @Test
    fun invalidPort_disablesConnectAndWarns() {
        var connectCalls = 0
        val messages = mutableListOf<String>()
        renderClient(
            settings = RouterSettings(clientHostPort = 80),
            onConnect = { _, _ -> connectCalls++ },
            onShowMessage = { messages += it },
        )

        composeRule.onNodeWithText("Conectar VPN").assertIsDisplayed()
        // Port 80 is below the accepted 1024-65535 range, so Save stays disabled and Connect warns.
        composeRule.onNodeWithText("Guardar").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText("Conectar VPN").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(0, connectCalls)
        assertEquals(
            listOf("Verifica la IP del Host y el Puerto (1024–65535)."),
            messages,
        )
    }

    @Test
    fun probeFailure_invalidEndpoint_showsMessageWithoutUnreachablePrefix() {
        renderClient(
            probeState = ConnectionProbeState.Failure(
                message = "IP o puerto inválido",
                includeUnreachablePrefix = false,
            ),
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("IP o puerto inválido"))
        composeRule.onNodeWithText("IP o puerto inválido").assertIsDisplayed()
    }

    @Test
    fun probeFailure_defaultUnreachableMessage_doesNotDuplicatePrefix() {
        renderClient(
            probeState = ConnectionProbeState.Failure(
                message = "No se pudo alcanzar el host",
                includeUnreachablePrefix = true,
            ),
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("No se pudo alcanzar el host"))
        composeRule.onNodeWithText("No se pudo alcanzar el host").assertIsDisplayed()
    }

    @Test
    fun probeFailure_exceptionDetail_prependsHostUnreachablePrefix() {
        renderClient(
            probeState = ConnectionProbeState.Failure(
                message = "Connection refused",
                includeUnreachablePrefix = true,
            ),
        )

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Sin respuesta del Host: Connection refused"))
        composeRule.onNodeWithText("Sin respuesta del Host: Connection refused").assertIsDisplayed()
    }

    @Test
    fun connectVpn_withInvalidCollapsedAuth_autoExpandsAuthSection() {
        var connectCalls = 0
        val messages = mutableListOf<String>()
        renderClient(
            onConnect = { _, _ -> connectCalls++ },
            onShowMessage = { messages += it },
        )

        // Expand auth, enter invalid username, then collapse auth again
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Autenticación del Proxy (opcional)"))
        composeRule.onNodeWithText("Autenticación del Proxy (opcional)").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Usuario").performScrollTo().performTextReplacement("bad user")
        composeRule.onNodeWithText("Autenticación del Proxy (opcional)").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Requerido (ASCII sin espacios ni ':')").assertDoesNotExist()

        // Tap Connect VPN -> should auto-expand auth to reveal inline field errors
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Conectar VPN"))
        composeRule.onNodeWithText("Conectar VPN").performClick()
        composeRule.waitForIdle()

        assertEquals(0, connectCalls)
        assertTrue(messages.isNotEmpty())
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Requerido (ASCII sin espacios ni ':')"))
        composeRule.onAllNodesWithText("Requerido (ASCII sin espacios ni ':')")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun invalidHostIpAndPort_showSupportingErrorHints() {
        renderClient()

        composeRule.onNodeWithText("192.168.49.1").performTextReplacement("999.999.999.999")
        composeRule.onNodeWithText("8080").performTextReplacement("80")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("IPv4 o hostname válido").assertIsDisplayed()
        composeRule.onNodeWithText("1024–65535").assertIsDisplayed()
    }
}
