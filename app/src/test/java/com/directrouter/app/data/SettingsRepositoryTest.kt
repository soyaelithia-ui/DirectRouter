package com.directrouter.app.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.directrouter.app.ConnectionProbeState
import com.directrouter.app.MainViewModel
import com.directrouter.app.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
}
