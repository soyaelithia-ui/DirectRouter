package com.directrouter.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.directrouter.app.ConnectionProbeState
import com.directrouter.app.MainViewModel
import com.directrouter.app.R
import com.directrouter.app.client.RouterEndpointDiscovery
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
            val result = withTimeout(5_000L) {
                viewModel.probeState.first {
                    it !is ConnectionProbeState.Idle && it !is ConnectionProbeState.Probing
                }
            }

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
        val result = withTimeout(5_000L) {
            viewModel.probeState.first {
                it !is ConnectionProbeState.Idle && it !is ConnectionProbeState.Probing
            }
        }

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
        val result = withTimeout(5_000L) {
            viewModel.probeState.first {
                it !is ConnectionProbeState.Idle && it !is ConnectionProbeState.Probing
            }
        }

        assertEquals(
            ConnectionProbeState.Success(latencyMs = 20L, hostIp = discoveredIp, saved = false),
            result,
        )
        val persisted = repository.getCurrentSettings()
        assertEquals("192.168.50.10", persisted.clientHostIp)
        assertEquals(8080, persisted.clientHostPort)
    }
}
