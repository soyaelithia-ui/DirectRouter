package com.directrouter.app.host

import android.app.Application
import android.app.Notification
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.directrouter.app.client.ClientVpnState
import com.directrouter.app.client.ClientVpnStateHolder
import com.directrouter.app.client.DirectVpnService
import com.directrouter.app.data.HostShareMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-rES")
class ServiceLifecycleNotificationTest {

    @After
    fun tearDown() {
        HostStateHolder.reset()
        ClientVpnStateHolder.reset()
    }

    @Test
    fun hostRouterService_duplicateStartWhileRunning_preservesLiveStateNotification() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        HostStateHolder.update {
            HostServiceState(
                status = ServiceStatus.RUNNING,
                shareMode = HostShareMode.NATIVE_TETHERING,
                ipAddress = "192.168.43.1",
                port = 8080,
                boundAddress = "192.168.43.1",
            )
        }

        val controller = Robolectric.buildService(
            HostRouterService::class.java,
            Intent(context, HostRouterService::class.java).apply {
                action = HostRouterService.ACTION_START
            },
        ).create().startCommand(0, 0)

        val service = controller.get()
        val notification = shadowOf(service).lastForegroundNotification
        assertNotNull(notification)
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Expected live IP:port in notification text, got: $text", text.contains("192.168.43.1:8080"))
        assertEquals(ServiceStatus.RUNNING, HostStateHolder.state.value.status)

        HostStateHolder.reset()
        controller.destroy()
    }

    @Test
    fun directVpnService_duplicateConnectWhileRunning_preservesLiveStateNotification() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        ClientVpnStateHolder.update {
            ClientVpnState(
                status = ServiceStatus.RUNNING,
                hostIp = "192.168.49.1",
                hostPort = 9090,
            )
        }

        val controller = Robolectric.buildService(
            DirectVpnService::class.java,
            Intent(context, DirectVpnService::class.java).apply {
                action = DirectVpnService.ACTION_CONNECT
            },
        ).create().startCommand(0, 0)

        val service = controller.get()
        val notification = shadowOf(service).lastForegroundNotification
        assertNotNull(notification)
        val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        assertTrue("Expected live endpoint in notification title, got: $title", title.contains("192.168.49.1:9090"))
        assertEquals(ServiceStatus.RUNNING, ClientVpnStateHolder.state.value.status)

        ClientVpnStateHolder.reset()
        controller.destroy()
    }
}
