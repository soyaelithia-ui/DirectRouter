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
}
