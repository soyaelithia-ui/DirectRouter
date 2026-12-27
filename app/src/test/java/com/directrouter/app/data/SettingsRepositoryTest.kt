package com.directrouter.app.data

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.directrouter.app.ConnectionProbeState
import com.directrouter.app.MainViewModel
import com.directrouter.app.R
import com.directrouter.app.client.RouterEndpointDiscovery
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES")
class SettingsRepositoryTest {

    @Test
    fun getCurrentSettings_initializesAndPersistsRandomPassphrase() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)

        val first = repository.getCurrentSettings()
        assertTrue(ValidationUtils.isValidPassphrase(first.passphrase))
        assertNotEquals("Direct1234", first.passphrase)

        val second = repository.getCurrentSettings()
        assertEquals(first.passphrase, second.passphrase)
    }

    @Test
    fun probeHostConnection_invalidEndpoint_emitsLocalizedFailureWithoutUnreachablePrefix() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = MainViewModel(context, SettingsRepository(context))

        viewModel.probeHostConnection("invalid host", 80)

        val expected = ConnectionProbeState.Failure(
            message = context.getString(R.string.probe_invalid_endpoint),
            includeUnreachablePrefix = false,
        )
        assertEquals(expected, viewModel.probeState.value)
    }

    private suspend fun awaitProbeResult(viewModel: MainViewModel): ConnectionProbeState {
        val deadlineNs = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadlineNs) {
            shadowOf(Looper.getMainLooper()).idle()
            val state = viewModel.probeState.value
            if (state !is ConnectionProbeState.Idle && state !is ConnectionProbeState.Probing) {
                return state
            }
            delay(10L)
        }
        shadowOf(Looper.getMainLooper()).idle()
        return viewModel.probeState.value
    }

    @Test
    fun probeHostConnection_directSuccess_doesNotOverwriteEndpointAndMarksUnsaved() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)
        assertTrue(repository.updateClientEndpoint("192.168.50.10", 8080))

        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val viewModel = MainViewModel(
                appContext = context,
                settingsRepository = repository,
                fallbackProbe = { _, _ ->
                    throw AssertionError("fallbackProbe should not be called on direct success")
                },
            )

            viewModel.probeHostConnection("127.0.0.1", server.localPort)
            val result = awaitProbeResult(viewModel)

            assertTrue(result is ConnectionProbeState.Success)
            val success = result as ConnectionProbeState.Success
            assertEquals("127.0.0.1", success.hostIp)
            assertFalse(success.saved)

            val persisted = repository.getCurrentSettings()
            assertEquals("192.168.50.10", persisted.clientHostIp)
            assertEquals(8080, persisted.clientHostPort)
        }
    }

    @Test
    fun probeHostConnection_fallbackSuccess_persistsEndpointAndMarksSaved() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)
        assertTrue(repository.updateClientEndpoint("192.168.50.10", 8080))

        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val discoveredIp = "192.168.97.2"
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = repository,
            fallbackProbe = { _, _ ->
                RouterEndpointDiscovery.ReachableHost(ip = discoveredIp, latencyMs = 15L)
            },
        )

        viewModel.probeHostConnection("127.0.0.1", closedPort)
        val result = awaitProbeResult(viewModel)

        assertEquals(
            ConnectionProbeState.Success(latencyMs = 15L, hostIp = discoveredIp, saved = true),
            result,
        )
        val persisted = repository.getCurrentSettings()
        assertEquals(discoveredIp, persisted.clientHostIp)
        assertEquals(closedPort, persisted.clientHostPort)
    }

    @Test
    fun probeHostConnection_fallbackSuccessWithPersistFailure_marksUnsaved() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)
        assertTrue(repository.updateClientEndpoint("192.168.50.10", 8080))

        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val discoveredIp = "192.168.97.3"
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = repository,
            fallbackProbe = { _, _ ->
                RouterEndpointDiscovery.ReachableHost(ip = discoveredIp, latencyMs = 20L)
            },
            persistClientEndpoint = { _, _ -> false },
        )

        viewModel.probeHostConnection("127.0.0.1", closedPort)
        val result = awaitProbeResult(viewModel)

        assertEquals(
            ConnectionProbeState.Success(latencyMs = 20L, hostIp = discoveredIp, saved = false),
            result,
        )
        val persisted = repository.getCurrentSettings()
        assertEquals("192.168.50.10", persisted.clientHostIp)
        assertEquals(8080, persisted.clientHostPort)
    }

    @Test
    fun saveClientEndpoint_invalidEndpoint_returnsFalseWithoutPersisting() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        var persistCalled = false
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistClientEndpoint = { _, _ ->
                persistCalled = true
                true
            },
        )

        val saved = viewModel.saveClientEndpoint("invalid host", 80)

        assertFalse(saved)
        assertFalse(persistCalled)
    }

    @Test
    fun saveClientEndpoint_awaitsDelayedPersistenceAndPropagatesSuccess() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val persistenceGate = CompletableDeferred<Boolean>()
        var savedArgs: Pair<String, Int>? = null
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistClientEndpoint = { ip, port ->
                savedArgs = ip to port
                persistenceGate.await()
            },
        )

        val deferredResult = async { viewModel.saveClientEndpoint("192.168.97.1", 9090) }
        val waitDeadlineNs = System.nanoTime() + 2_000_000_000L
        while (savedArgs == null && System.nanoTime() < waitDeadlineNs) {
            shadowOf(Looper.getMainLooper()).idle()
            delay(10L)
        }
        assertEquals("192.168.97.1" to 9090, savedArgs)
        assertFalse("saveClientEndpoint must not complete before persistence returns", deferredResult.isCompleted)

        persistenceGate.complete(true)
        val resultDeadlineNs = System.nanoTime() + 2_000_000_000L
        while (!deferredResult.isCompleted && System.nanoTime() < resultDeadlineNs) {
            shadowOf(Looper.getMainLooper()).idle()
            delay(10L)
        }
        assertTrue(deferredResult.await())
    }

    @Test
    fun saveClientEndpoint_persistenceFailure_returnsFalse() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistClientEndpoint = { _, _ -> false },
        )

        val deferredResult = async { viewModel.saveClientEndpoint("192.168.97.2", 8080) }
        val deadlineNs = System.nanoTime() + 2_000_000_000L
        while (!deferredResult.isCompleted && System.nanoTime() < deadlineNs) {
            shadowOf(Looper.getMainLooper()).idle()
            delay(10L)
        }

        assertFalse(deferredResult.await())
    }

    @Test
    fun updateProxyAuth_disableWithInvalidDraftCredentials_persistsDisabledAndPreservesStoredCreds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)
        assertTrue(repository.updateProxyAuth(true, "routerAdmin", "SecretPass123"))

        val disabledOk = repository.updateProxyAuth(false, "bad user:", "bad: pass")
        assertTrue(disabledOk)

        val afterDisable = repository.getCurrentSettings()
        assertFalse(afterDisable.proxyAuthEnabled)
        assertEquals("routerAdmin", afterDisable.proxyAuthUsername)
        assertEquals("SecretPass123", afterDisable.proxyAuthPassword)

        val disabledWithBlank = repository.updateProxyAuth(false, "", "")
        assertTrue(disabledWithBlank)
        val afterBlank = repository.getCurrentSettings()
        assertFalse(afterBlank.proxyAuthEnabled)
        assertEquals("routerAdmin", afterBlank.proxyAuthUsername)
        assertEquals("SecretPass123", afterBlank.proxyAuthPassword)
    }

    @Test
    fun updateProxyAuth_disableWithValidCredentials_persistsDisabledAndUpdatesCreds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)
        assertTrue(repository.updateProxyAuth(true, "routerAdmin", "SecretPass123"))

        assertTrue(repository.updateProxyAuth(false, " updatedUser ", " NewValidPass99 "))

        val persisted = repository.getCurrentSettings()
        assertFalse(persisted.proxyAuthEnabled)
        assertEquals("updatedUser", persisted.proxyAuthUsername)
        assertEquals("NewValidPass99", persisted.proxyAuthPassword)
    }

    @Test
    fun updateProxyAuth_enableWithInvalidCredentials_returnsFalseWithoutChangingState() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)
        assertTrue(repository.updateProxyAuth(false, "routerAdmin", "SecretPass123"))

        assertFalse(repository.updateProxyAuth(true, "routerAdmin", "bad pass"))
        assertFalse(repository.updateProxyAuth(true, "bad:user", "ValidPass123"))

        val persisted = repository.getCurrentSettings()
        assertFalse(persisted.proxyAuthEnabled)
        assertEquals("routerAdmin", persisted.proxyAuthUsername)
        assertEquals("SecretPass123", persisted.proxyAuthPassword)
    }

    @Test
    fun viewModelUpdateProxyAuth_disableWithInvalidDraft_returnsTrueAndDisablesAuth() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)
        assertTrue(repository.updateProxyAuth(true, "routerAdmin", "SecretPass123"))

        val authPersisted = CompletableDeferred<Boolean>()
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = repository,
            persistProxyAuth = { enabled, user, pass ->
                val result = repository.updateProxyAuth(enabled, user, pass)
                authPersisted.complete(result)
                result
            },
        )
        assertTrue(viewModel.updateProxyAuth(false, "bad user", "bad:pass"))

        for (attempt in 0 until 200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (authPersisted.isCompleted) break
            delay(10L)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("viewModel.updateProxyAuth should complete persistence", authPersisted.isCompleted)
        assertTrue(authPersisted.await())

        val persisted = repository.getCurrentSettings()
        assertFalse(persisted.proxyAuthEnabled)
        assertEquals("routerAdmin", persisted.proxyAuthUsername)
        assertEquals("SecretPass123", persisted.proxyAuthPassword)
        assertFalse(viewModel.updateProxyAuth(true, "routerAdmin", "bad:pass"))
    }

    @Test
    fun updateHostNetworkConfig_atomicallyPersistsValidConfigAndRejectsInvalid() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)

        assertTrue(repository.updateHostNetworkConfig(9090, BindMode.SPECIFIC_IP, " 192.168.43.1 "))
        val saved = repository.getCurrentSettings()
        assertEquals(9090, saved.proxyPort)
        assertEquals(BindMode.SPECIFIC_IP, saved.bindMode)
        assertEquals("192.168.43.1", saved.customBindIp)

        assertFalse(repository.updateHostNetworkConfig(80, BindMode.AUTO_LOCAL, ""))
        assertFalse(repository.updateHostNetworkConfig(8080, BindMode.SPECIFIC_IP, ""))
        assertFalse(repository.updateHostNetworkConfig(8080, BindMode.SPECIFIC_IP, "999.1.1.1"))
        assertFalse(repository.updateHostNetworkConfig(8080, BindMode.AUTO_LOCAL, "not-an-ip"))

        val unchanged = repository.getCurrentSettings()
        assertEquals(9090, unchanged.proxyPort)
        assertEquals(BindMode.SPECIFIC_IP, unchanged.bindMode)
        assertEquals("192.168.43.1", unchanged.customBindIp)
    }

    @Test
    fun saveHostNetworkConfig_invalidInputs_returnsFalseWithoutPersistingOrRestarting() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        var persistCalled = false
        var restartCalled = false
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistHostNetworkConfig = { _, _, _ ->
                persistCalled = true
                true
            },
            restartHostAction = { restartCalled = true },
        )

        assertFalse(viewModel.saveHostNetworkConfig(context, 80, BindMode.AUTO_LOCAL, "", true))
        assertFalse(viewModel.saveHostNetworkConfig(context, 8080, BindMode.SPECIFIC_IP, "bad-ip", true))
        assertFalse(persistCalled)
        assertFalse(restartCalled)
    }

    @Test
    fun saveHostNetworkConfig_restartsOnlyAfterDelayedPersistenceSucceeds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val persistenceGate = CompletableDeferred<Boolean>()
        var persistedArgs: Triple<Int, BindMode, String>? = null
        var restartCount = 0
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistHostNetworkConfig = { port, mode, ip ->
                persistedArgs = Triple(port, mode, ip)
                persistenceGate.await()
            },
            restartHostAction = { restartCount++ },
        )

        val deferredResult = async {
            viewModel.saveHostNetworkConfig(context, 9191, BindMode.SPECIFIC_IP, " 192.168.49.1 ", true)
        }
        for (attempt in 0 until 200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (persistedArgs != null) break
            delay(10L)
        }
        assertEquals(Triple(9191, BindMode.SPECIFIC_IP, "192.168.49.1"), persistedArgs)
        assertEquals(0, restartCount)
        assertFalse("saveHostNetworkConfig must await persistence", deferredResult.isCompleted)

        persistenceGate.complete(true)
        for (attempt in 0 until 200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (deferredResult.isCompleted) break
            delay(10L)
        }

        assertTrue(deferredResult.isCompleted)
        assertTrue(deferredResult.await())
        assertEquals(1, restartCount)
    }

    @Test
    fun saveHostNetworkConfig_persistenceFailureOrNoRestartFlag_doesNotRestart() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        var restartCount = 0

        val failingVm = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistHostNetworkConfig = { _, _, _ -> false },
            restartHostAction = { restartCount++ },
        )
        assertFalse(failingVm.saveHostNetworkConfig(context, 8080, BindMode.ALL_INTERFACES, "", true))
        assertEquals(0, restartCount)

        val noRestartVm = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistHostNetworkConfig = { _, _, _ -> true },
            restartHostAction = { restartCount++ },
        )
        assertTrue(noRestartVm.saveHostNetworkConfig(context, 8080, BindMode.ALL_INTERFACES, "", false))
        assertEquals(0, restartCount)
    }

    @Test
    fun updateHostNetworkConfig_enforcesPortAndSpecificIpBoundaries() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repository = SettingsRepository(context)

        // Minimum and maximum valid ports
        assertTrue(repository.updateHostNetworkConfig(1024, BindMode.ALL_INTERFACES, ""))
        assertEquals(1024, repository.getCurrentSettings().proxyPort)
        assertEquals(BindMode.ALL_INTERFACES, repository.getCurrentSettings().bindMode)

        assertTrue(repository.updateHostNetworkConfig(65535, BindMode.AUTO_LOCAL, " 192.168.1.50 "))
        assertEquals(65535, repository.getCurrentSettings().proxyPort)
        assertEquals(BindMode.AUTO_LOCAL, repository.getCurrentSettings().bindMode)
        assertEquals("192.168.1.50", repository.getCurrentSettings().customBindIp)

        // Out-of-range ports and whitespace-only / leading-zero IPv4 must fail atomically
        assertFalse(repository.updateHostNetworkConfig(1023, BindMode.AUTO_LOCAL, ""))
        assertFalse(repository.updateHostNetworkConfig(65536, BindMode.AUTO_LOCAL, ""))
        assertFalse(repository.updateHostNetworkConfig(8080, BindMode.SPECIFIC_IP, "   "))
        assertFalse(repository.updateHostNetworkConfig(8080, BindMode.SPECIFIC_IP, "192.168.01.1"))
        assertFalse(repository.updateHostNetworkConfig(8080, BindMode.ALL_INTERFACES, "bad-ip"))

        val unchanged = repository.getCurrentSettings()
        assertEquals(65535, unchanged.proxyPort)
        assertEquals(BindMode.AUTO_LOCAL, unchanged.bindMode)
        assertEquals("192.168.1.50", unchanged.customBindIp)
    }

    @Test
    fun saveHostNetworkConfig_acceptsBoundaryPortsAndRejectsOutOfRangeOrWhitespaceSpecificIp() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val persisted = mutableListOf<Triple<Int, BindMode, String>>()
        var restarts = 0
        val viewModel = MainViewModel(
            appContext = context,
            settingsRepository = SettingsRepository(context),
            persistHostNetworkConfig = { port, mode, ip ->
                persisted += Triple(port, mode, ip)
                true
            },
            restartHostAction = { restarts++ },
        )

        assertTrue(viewModel.saveHostNetworkConfig(context, 1024, BindMode.AUTO_LOCAL, "", false))
        assertTrue(viewModel.saveHostNetworkConfig(context, 65535, BindMode.SPECIFIC_IP, " 10.0.0.1 ", true))
        assertFalse(viewModel.saveHostNetworkConfig(context, 1023, BindMode.AUTO_LOCAL, "", true))
        assertFalse(viewModel.saveHostNetworkConfig(context, 65536, BindMode.AUTO_LOCAL, "", true))
        assertFalse(viewModel.saveHostNetworkConfig(context, 8080, BindMode.SPECIFIC_IP, "   ", true))
        assertFalse(viewModel.saveHostNetworkConfig(context, 8080, BindMode.ALL_INTERFACES, "bad-ip", true))

        assertEquals(
            listOf(
                Triple(1024, BindMode.AUTO_LOCAL, ""),
                Triple(65535, BindMode.SPECIFIC_IP, "10.0.0.1"),
            ),
            persisted,
        )
        assertEquals(1, restarts)
    }
}
