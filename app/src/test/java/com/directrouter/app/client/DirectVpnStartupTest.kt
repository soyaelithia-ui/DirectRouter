package com.directrouter.app.client

import com.directrouter.app.host.HostRouterService
import com.directrouter.app.host.ServiceStatus
import com.directrouter.app.host.WifiDirectManager
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DirectVpnStartupTest {

    @Test
    fun disconnectDuringStartupProbe_propagatesCancellationWithoutError() = runTest {
        val stopping = AtomicBoolean(false)
        val generation = AtomicLong(0L)
        val probeEntered = CompletableDeferred<Unit>()
        val probeRelease = CompletableDeferred<Unit>()
        val failureCalls = AtomicInteger(0)
        var status = ServiceStatus.STARTING
        var errorMessage: String? = null

        val attemptId = generation.incrementAndGet()
        val job = launch {
            DirectVpnService.runVpnStartupAttempt(
                attemptId = attemptId,
                currentGeneration = generation::get,
                isStopping = stopping::get,
                body = {
                    probeEntered.complete(Unit)
                    probeRelease.await()
                    status = ServiceStatus.RUNNING
                },
                onFailure = { msg, _ ->
                    failureCalls.incrementAndGet()
                    status = ServiceStatus.ERROR
                    errorMessage = msg
                },
            )
        }

        probeEntered.await()

        // Simulate user disconnect while startup is suspended in the endpoint probe.
        stopping.set(true)
        generation.incrementAndGet()
        job.cancel()
        status = ServiceStatus.STOPPED
        errorMessage = null

        probeRelease.complete(Unit)
        advanceUntilIdle()

        assertTrue("Startup coroutine should be cancelled cleanly", job.isCancelled)
        assertEquals(0, failureCalls.get())
        assertEquals(ServiceStatus.STOPPED, status)
        assertNull(errorMessage)
    }

    @Test
    fun realProbeFailure_reportsErrorOnce() = runTest {
        val stopping = AtomicBoolean(false)
        val generation = AtomicLong(0L)
        val failures = mutableListOf<String>()

        val attemptId = generation.incrementAndGet()
        DirectVpnService.runVpnStartupAttempt(
            attemptId = attemptId,
            currentGeneration = generation::get,
            isStopping = stopping::get,
            body = {
                throw IOException("Connection timed out")
            },
            onFailure = { msg, _ ->
                failures += msg
            },
        )

        assertEquals(listOf("Connection timed out"), failures)
    }

    @Test
    fun staleAttemptFailureAfterDisconnectAndRestart_doesNotClobberNewSession() = runTest {
        val stopping = AtomicBoolean(false)
        val generation = AtomicLong(0L)
        val probeEntered = CompletableDeferred<Unit>()
        val releaseStaleFailure = CompletableDeferred<Unit>()
        val failures = mutableListOf<Pair<String, Long>>()
        var status = ServiceStatus.STARTING

        // Attempt 1 starts and suspends inside the probe.
        val attempt1 = generation.incrementAndGet()
        val job1 = launch {
            DirectVpnService.runVpnStartupAttempt(
                attemptId = attempt1,
                currentGeneration = generation::get,
                isStopping = stopping::get,
                body = {
                    probeEntered.complete(Unit)
                    releaseStaleFailure.await()
                    throw IOException("stale probe error")
                },
                onFailure = { msg, id ->
                    failures += msg to id
                    status = ServiceStatus.ERROR
                },
            )
        }

        probeEntered.await()

        // Disconnect invalidates attempt 1.
        stopping.set(true)
        generation.incrementAndGet()
        status = ServiceStatus.STOPPED

        // Immediate restart starts attempt 2 before attempt 1's I/O returns.
        stopping.set(false)
        val attempt2 = generation.incrementAndGet()
        status = ServiceStatus.STARTING
        val job2 = launch {
            DirectVpnService.runVpnStartupAttempt(
                attemptId = attempt2,
                currentGeneration = generation::get,
                isStopping = stopping::get,
                body = { isCurrent ->
                    assertTrue(isCurrent())
                    status = ServiceStatus.RUNNING
                },
                onFailure = { msg, id ->
                    failures += msg to id
                },
            )
        }

        releaseStaleFailure.complete(Unit)
        advanceUntilIdle()

        assertTrue(job1.isCompleted)
        assertTrue(job2.isCompleted)
        assertTrue("Stale attempt must not report failure", failures.isEmpty())
        assertEquals(ServiceStatus.RUNNING, status)
    }

    @Test
    fun nonCancelExceptionAfterDisconnect_isSuppressed() = runTest {
        val stopping = AtomicBoolean(false)
        val generation = AtomicLong(0L)
        val failures = mutableListOf<String>()

        val attemptId = generation.incrementAndGet()
        DirectVpnService.runVpnStartupAttempt(
            attemptId = attemptId,
            currentGeneration = generation::get,
            isStopping = stopping::get,
            body = {
                stopping.set(true)
                generation.incrementAndGet()
                throw IOException("TUN closed during teardown")
            },
            onFailure = { msg, _ ->
                failures += msg
            },
        )

        assertTrue(failures.isEmpty())
    }

    @Test
    fun tunnelThreadStartedOk_doesNotFailOrStopActiveTunnel() {
        val generation = AtomicLong(1L)
        val stopping = AtomicBoolean(false)
        var failedStartCount = 0

        DirectVpnService.handleTunnelThreadExit(
            startedOk = true,
            isCurrentAttempt = { !stopping.get() && generation.get() == 1L },
            onFailedStart = { failedStartCount++ },
        )

        assertEquals(0, failedStartCount)
    }

    @Test
    fun tunnelThreadFailedStartWhileActive_triggersErrorHandler() {
        val generation = AtomicLong(1L)
        val stopping = AtomicBoolean(false)
        var failedStartCount = 0

        DirectVpnService.handleTunnelThreadExit(
            startedOk = false,
            isCurrentAttempt = { !stopping.get() && generation.get() == 1L },
            onFailedStart = { failedStartCount++ },
        )

        assertEquals(1, failedStartCount)
    }

    @Test
    fun tunnelThreadExitWhenStoppingOrStale_isSuppressed() {
        var failedStartCount = 0

        DirectVpnService.handleTunnelThreadExit(
            startedOk = true,
            isCurrentAttempt = { false },
            onFailedStart = { failedStartCount++ },
        )
        DirectVpnService.handleTunnelThreadExit(
            startedOk = false,
            isCurrentAttempt = { false },
            onFailedStart = { failedStartCount++ },
        )

        assertEquals(0, failedStartCount)
    }

    @Test
    fun tunnelPollUnexpectedExitDetection_respectsSawRunningAndStoppingState() {
        assertFalse(
            DirectVpnService.shouldStopAfterTunnelPoll(
                sawRunning = false,
                isRunningNow = false,
                isStopping = false,
            ),
        )
        assertFalse(
            DirectVpnService.shouldStopAfterTunnelPoll(
                sawRunning = true,
                isRunningNow = true,
                isStopping = false,
            ),
        )
        assertTrue(
            DirectVpnService.shouldStopAfterTunnelPoll(
                sawRunning = true,
                isRunningNow = false,
                isStopping = false,
            ),
        )
        assertFalse(
            DirectVpnService.shouldStopAfterTunnelPoll(
                sawRunning = true,
                isRunningNow = false,
                isStopping = true,
            ),
        )
    }

    @Test
    fun serviceMessages_respectLocaleAndPreserveSpanishStrings() = runTest {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("es", "ES"))
            assertEquals("Error al iniciar el túnel VPN.", DirectVpnService.defaultStartupErrorMessage())
            assertEquals("Conectando túnel VPN...", DirectVpnService.tr("Conectando túnel VPN...", "Connecting VPN tunnel..."))
            assertEquals(
                "No se detectó ninguna interfaz de tethering",
                HostRouterService.tr("No se detectó ninguna interfaz de tethering", "No active tethering interface"),
            )
            assertEquals("Falta el permiso", WifiDirectManager.tr("Falta el permiso", "Permission missing"))

            val esFailures = mutableListOf<String>()
            DirectVpnService.runVpnStartupAttempt(
                attemptId = 1L,
                currentGeneration = { 1L },
                isStopping = { false },
                body = { throw IllegalStateException() },
                onFailure = { msg, _ -> esFailures += msg },
            )
            assertEquals(listOf("Error al iniciar el túnel VPN."), esFailures)

            Locale.setDefault(Locale.US)
            assertEquals("Failed to start the VPN tunnel.", DirectVpnService.defaultStartupErrorMessage())
            assertEquals("Connecting VPN tunnel...", DirectVpnService.tr("Conectando túnel VPN...", "Connecting VPN tunnel..."))
            assertEquals(
                "No active tethering interface",
                HostRouterService.tr("No se detectó ninguna interfaz de tethering", "No active tethering interface"),
            )
            assertEquals("Permission missing", WifiDirectManager.tr("Falta el permiso", "Permission missing"))

            val enFailures = mutableListOf<String>()
            DirectVpnService.runVpnStartupAttempt(
                attemptId = 2L,
                currentGeneration = { 2L },
                isStopping = { false },
                body = { throw IllegalStateException() },
                onFailure = { msg, _ -> enFailures += msg },
            )
            assertEquals(listOf("Failed to start the VPN tunnel."), enFailures)
        } finally {
            Locale.setDefault(originalLocale)
        }
    }
}
