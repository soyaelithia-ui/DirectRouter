package com.directrouter.app.client

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.directrouter.app.DirectRouterApp
import com.directrouter.app.R
import com.directrouter.app.data.RouterSettings
import com.directrouter.app.host.ServiceStatus
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class DirectVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var connectivityManager: ConnectivityManager? = null
    private var wifiNetworkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var activeWifiNetwork: Network? = null

    private var tunInterface: ParcelFileDescriptor? = null
    private var tunnelThread: Thread? = null
    private var settingsJob: Job? = null
    private var connectJob: Job? = null
    private var statsJob: Job? = null

    private val stopping = AtomicBoolean(false)
    private val connectionGeneration = AtomicLong(0L)
    @Volatile
    private var currentSettings: RouterSettings = RouterSettings()

    private var lastNotificationUpdateMs: Long = 0L
    private var lastRxBytesSample: Long = 0L
    private var lastTxBytesSample: Long = 0L
    private var lastStatsSampleMs: Long = 0L
    private var currentRxBytesPerSec: Long = 0L
    private var currentTxBytesPerSec: Long = 0L

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        createNotificationChannel()
        startSettingsObservation()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                disconnectAndStop(preserveError = false)
                return START_NOT_STICKY
            }

            ACTION_CONNECT, null -> {
                val state = ClientVpnStateHolder.state.value
                val notification = if (
                    state.status == ServiceStatus.RUNNING || state.status == ServiceStatus.STARTING
                ) {
                    buildNotificationForState(state, currentSettings)
                } else {
                    buildNotification(
                        title = "DirectRouter VPN",
                        text = tr("Conectando túnel VPN...", "Connecting VPN tunnel..."),
                        settings = currentSettings,
                    )
                }
                startForegroundCompat(notification)
                val requestedIp = intent?.getStringExtra(EXTRA_HOST_IP)
                val requestedPort = intent?.getIntExtra(EXTRA_HOST_PORT, -1) ?: -1
                val requestedAuthUser = intent?.getStringExtra(EXTRA_AUTH_USERNAME)
                val requestedAuthPass = intent?.getStringExtra(EXTRA_AUTH_PASSWORD)
                startVpn(requestedIp, requestedPort, requestedAuthUser, requestedAuthPass)
                return START_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onRevoke() {
        Log.w(TAG, "VPN permission revoked by system/user")
        disconnectAndStop(preserveError = false)
        super.onRevoke()
    }

    override fun onDestroy() {
        settingsJob?.cancel()
        settingsJob = null
        val preserveError = ClientVpnStateHolder.state.value.status == ServiceStatus.ERROR
        teardownVpn(preserveError = preserveError)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startSettingsObservation() {
        settingsJob?.cancel()
        val app = application as DirectRouterApp
        settingsJob = serviceScope.launch {
            app.settingsRepository.settingsFlow.collectLatest { newSettings ->
                val prev = currentSettings
                currentSettings = newSettings
                val notifChanged =
                    prev.notifPrivacyMode != newSettings.notifPrivacyMode ||
                        prev.notifShowLiveSpeed != newSettings.notifShowLiveSpeed ||
                        prev.notifShowStopAction != newSettings.notifShowStopAction
                if (notifChanged) {
                    val status = ClientVpnStateHolder.state.value.status
                    if (status == ServiceStatus.RUNNING || status == ServiceStatus.STARTING) {
                        updateNotification(force = true)
                    }
                }
            }
        }
    }

    private fun startVpn(
        requestedIp: String?,
        requestedPort: Int,
        requestedAuthUser: String?,
        requestedAuthPass: String?,
    ) {
        val currentStatus = ClientVpnStateHolder.state.value.status
        if (currentStatus == ServiceStatus.STARTING || currentStatus == ServiceStatus.RUNNING) {
            return
        }

        stopping.set(false)
        val attemptId = connectionGeneration.incrementAndGet()
        lastRxBytesSample = 0L
        lastTxBytesSample = 0L
        lastStatsSampleMs = 0L
        currentRxBytesPerSec = 0L
        currentTxBytesPerSec = 0L

        connectJob?.cancel()
        connectJob = serviceScope.launch {
            runVpnStartupAttempt(
                attemptId = attemptId,
                currentGeneration = connectionGeneration::get,
                isStopping = stopping::get,
                defaultErrorMessage = defaultStartupErrorMessage(),
                body = { isCurrentAttempt ->
                    val app = application as DirectRouterApp
                    val savedSettings = app.settingsRepository.getCurrentSettings()
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentAttempt()) {
                        throw CancellationException("VPN startup cancelled")
                    }
                    currentSettings = savedSettings

                    var hostIp = requestedIp?.trim()?.takeIf { it.isNotEmpty() }
                        ?: savedSettings.clientHostIp.trim().ifEmpty { DEFAULT_HOST_IP }
                    val hostPort = if (requestedPort in 1..65535) {
                        requestedPort
                    } else {
                        savedSettings.clientHostPort
                    }

                    val authUsername: String
                    val authPassword: String
                    if (requestedAuthPass != null) {
                        authUsername = requestedAuthUser.orEmpty()
                        authPassword = requestedAuthPass
                    } else {
                        authUsername = savedSettings.clientAuthUsername
                        authPassword = savedSettings.clientAuthPassword
                    }

                    val initialWifi = findActiveWifiNetwork()
                    activeWifiNetwork = initialWifi
                    val initialWifiLabel = describeNetwork(initialWifi)

                    ClientVpnStateHolder.update {
                        ClientVpnState(
                            status = ServiceStatus.STARTING,
                            hostIp = hostIp,
                            hostPort = hostPort,
                            wifiConnected = initialWifi != null,
                            wifiNetworkLabel = initialWifiLabel,
                            errorMessage = null,
                        )
                    }
                    updateNotification(force = true)

                    val wifiReadyDeferred = if (initialWifi == null) {
                        CompletableDeferred<Network?>()
                    } else {
                        null
                    }
                    registerWifiNetworkCallback(wifiReadyDeferred)

                    // Pin outbound sockets from this app (hev-socks5-tunnel) to Wi-Fi Direct
                    // even when Android considers the Wi-Fi Direct network "without internet".
                    if (initialWifi != null) {
                        bindProcessToWifi(initialWifi)
                    } else if (wifiReadyDeferred != null) {
                        val discoveredWifi = withTimeoutOrNull(WIFI_DISCOVERY_WAIT_MS) {
                            wifiReadyDeferred.await()
                        } ?: findActiveWifiNetwork()
                        currentCoroutineContext().ensureActive()
                        if (!isCurrentAttempt()) {
                            throw CancellationException("VPN startup cancelled")
                        }
                        if (discoveredWifi != null) {
                            activeWifiNetwork = discoveredWifi
                            bindProcessToWifi(discoveredWifi)
                            ClientVpnStateHolder.update { current ->
                                current.copy(
                                    wifiConnected = true,
                                    wifiNetworkLabel = describeNetwork(discoveredWifi),
                                )
                            }
                        }
                    }

                    // The configured IP may be stale: native tethering rotates its 192.168.x.0/24
                    // subnet between sessions. Probe the known endpoint and, when it does not
                    // answer, resolve the gateway of the network we just joined.
                    val reachableHost = withContext(Dispatchers.IO) {
                        RouterEndpointDiscovery.findReachableHost(
                            candidates = listOf(hostIp),
                            port = hostPort,
                            timeoutMs = ENDPOINT_PROBE_TIMEOUT_MS,
                        ) ?: RouterEndpointDiscovery.findReachableHost(
                            candidates = RouterEndpointDiscovery.resolveCandidates(
                                context = this@DirectVpnService,
                                rememberedIp = hostIp,
                            ),
                            port = hostPort,
                            timeoutMs = ENDPOINT_PROBE_TIMEOUT_MS,
                        )
                    }
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentAttempt()) {
                        throw CancellationException("VPN startup cancelled")
                    }
                    if (reachableHost != null && reachableHost.ip != hostIp) {
                        Log.i(TAG, "Auto-discovered host at ${reachableHost.ip}:$hostPort (was $hostIp)")
                        hostIp = reachableHost.ip
                    }

                    val builder = Builder()
                        .setSession("DirectRouter VPN")
                        .setMtu(TUN_MTU)
                        .addAddress(TUN_IPV4_ADDRESS, 32)
                        .addRoute("0.0.0.0", 0)
                        .addAddress(TUN_IPV6_ADDRESS, 128)
                        .addRoute("::", 0)
                        .addDnsServer(MAPDNS_ADDRESS)

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        builder.setMetered(false)
                    }

                    // Prevent routing loop: hev-socks5-tunnel runs inside our package.
                    try {
                        builder.addDisallowedApplication(packageName)
                    } catch (e: PackageManager.NameNotFoundException) {
                        Log.w(TAG, "Unable to exclude self package from VPN", e)
                    }

                    val pfd = builder.establish()
                    if (pfd == null) {
                        if (isCurrentAttempt()) {
                            failAndStop(
                                message = tr(
                                    "Permiso VPN no concedido o interfaz TUN no disponible.",
                                    "VPN permission not granted or TUN interface unavailable.",
                                ),
                                expectedAttemptId = attemptId,
                            )
                        }
                        return@runVpnStartupAttempt
                    }
                    if (!isCurrentAttempt() || !currentCoroutineContext().isActive) {
                        runCatching { pfd.close() }
                        throw CancellationException("VPN startup cancelled")
                    }
                    tunInterface = pfd

                    // Do NOT bind underlyingNetworks to an unvalidated Wi-Fi Direct network:
                    // on Android 10-15 that causes ConnectivityService to mark the VPN itself as
                    // unvalidated/no-internet. Passing null lets the VPN stay healthy while
                    // bindProcessToNetwork + addDisallowedApplication keep hev sockets on Wi-Fi.
                    try {
                        setUnderlyingNetworks(null)
                    } catch (e: Exception) {
                        Log.w(TAG, "setUnderlyingNetworks(null) failed after establish", e)
                    }

                    val configFile = writeHevConfig(
                        hostIp = hostIp,
                        hostPort = hostPort,
                        authUsername = authUsername,
                        authPassword = authPassword,
                    )
                    if (!isCurrentAttempt() || !currentCoroutineContext().isActive) {
                        if (tunInterface === pfd) {
                            tunInterface = null
                        }
                        runCatching { pfd.close() }
                        throw CancellationException("VPN startup cancelled")
                    }
                    val tunFd = pfd.fd

                    val startedAt = System.currentTimeMillis()
                    ClientVpnStateHolder.update { current ->
                        current.copy(
                            status = ServiceStatus.RUNNING,
                            hostIp = hostIp,
                            hostPort = hostPort,
                            wifiConnected = activeWifiNetwork != null,
                            wifiNetworkLabel = describeNetwork(activeWifiNetwork),
                            startedAtEpochMs = startedAt,
                            errorMessage = null,
                        )
                    }
                    updateNotification(force = true)

                    val worker = Thread(
                        {
                            val ok = HevTunnelBridge.start(configFile.absolutePath, tunFd)
                            handleTunnelThreadExit(
                                startedOk = ok,
                                isCurrentAttempt = isCurrentAttempt,
                                onFailedStart = {
                                    serviceScope.launch {
                                        if (isCurrentAttempt()) {
                                            failAndStop(
                                                message = tr(
                                                    "No se pudo iniciar el motor nativo hev-socks5-tunnel.",
                                                    "Could not start the native hev-socks5-tunnel engine.",
                                                ),
                                                expectedAttemptId = attemptId,
                                            )
                                        }
                                    }
                                },
                            )
                        },
                        "hev-socks5-tunnel",
                    ).apply {
                        isDaemon = true
                        start()
                    }
                    tunnelThread = worker

                    startStatsPolling(attemptId)
                },
                onFailure = { message, failedAttemptId ->
                    Log.e(TAG, "Error establishing DirectVpnService: $message")
                    failAndStop(message = message, expectedAttemptId = failedAttemptId)
                },
            )
        }
    }

    private fun startStatsPolling(attemptId: Long) {
        statsJob?.cancel()
        statsJob = serviceScope.launch {
            var sawTunnelRunning = false
            while (isActive && !stopping.get() && connectionGeneration.get() == attemptId) {
                val tunnelRunningNow = HevTunnelBridge.isRunning()
                if (tunnelRunningNow) {
                    sawTunnelRunning = true
                } else if (
                    shouldStopAfterTunnelPoll(
                        sawRunning = sawTunnelRunning,
                        isRunningNow = false,
                        isStopping = stopping.get() || connectionGeneration.get() != attemptId,
                    )
                ) {
                    Log.w(TAG, "hev-socks5-tunnel stopped unexpectedly while active")
                    disconnectAndStop(preserveError = false)
                    break
                }

                val now = System.currentTimeMillis()
                val stats = HevTunnelBridge.getStats()
                val txPackets = stats.getOrElse(0) { 0L }
                val txBytes = stats.getOrElse(1) { 0L }
                val rxPackets = stats.getOrElse(2) { 0L }
                val rxBytes = stats.getOrElse(3) { 0L }

                if (lastStatsSampleMs > 0L) {
                    val elapsedMs = (now - lastStatsSampleMs).coerceAtLeast(1L)
                    val deltaRx = (rxBytes - lastRxBytesSample).coerceAtLeast(0L)
                    val deltaTx = (txBytes - lastTxBytesSample).coerceAtLeast(0L)
                    currentRxBytesPerSec = (deltaRx * 1000L) / elapsedMs
                    currentTxBytesPerSec = (deltaTx * 1000L) / elapsedMs
                } else {
                    currentRxBytesPerSec = 0L
                    currentTxBytesPerSec = 0L
                }
                lastRxBytesSample = rxBytes
                lastTxBytesSample = txBytes
                lastStatsSampleMs = now

                ClientVpnStateHolder.update { current ->
                    current.copy(
                        txPackets = txPackets,
                        txBytes = txBytes,
                        rxPackets = rxPackets,
                        rxBytes = rxBytes,
                    )
                }
                updateNotification(force = false)
                delay(1000L)
            }
        }
    }

    private fun writeHevConfig(
        hostIp: String,
        hostPort: Int,
        authUsername: String = "",
        authPassword: String = "",
    ): File {
        val sanitizedIp = hostIp
            .replace("\r", "")
            .replace("\n", "")
            .replace("'", "")
            .replace("\"", "")
            .trim()
        val cleanPassword = authPassword
            .replace("\r", "")
            .replace("\n", "")
            .replace("\u0000", "")
            .trim()
        val yaml = buildString {
            appendLine("tunnel:")
            appendLine("  mtu: $TUN_MTU")
            appendLine("  ipv4: '$TUN_IPV4_ADDRESS'")
            appendLine("  ipv6: '$TUN_IPV6_ADDRESS'")
            appendLine("socks5:")
            appendLine("  port: $hostPort")
            appendLine("  address: '$sanitizedIp'")
            appendLine("  udp: 'udp'")
            if (cleanPassword.isNotEmpty()) {
                val safeUser = escapeYamlSingleQuoted(authUsername.trim())
                val safePass = escapeYamlSingleQuoted(cleanPassword)
                appendLine("  username: '$safeUser'")
                appendLine("  password: '$safePass'")
            }
            appendLine("mapdns:")
            appendLine("  address: $MAPDNS_ADDRESS")
            appendLine("  port: $MAPDNS_PORT")
            appendLine("  network: $MAPDNS_NETWORK")
            appendLine("  netmask: $MAPDNS_NETMASK")
            appendLine("  cache-size: $MAPDNS_CACHE_SIZE")
            appendLine("misc:")
            appendLine("  task-stack-size: 81920")
            appendLine("  connect-timeout: 10000")
            appendLine("  tcp-read-write-timeout: 300000")
            appendLine("  udp-read-write-timeout: 60000")
            appendLine("  log-level: warn")
        }
        val configFile = File(filesDir, HEV_CONFIG_FILENAME)
        configFile.writeText(yaml)
        return configFile
    }

    private fun escapeYamlSingleQuoted(value: String): String {
        return value
            .replace("\r", "")
            .replace("\n", "")
            .replace("\u0000", "")
            .replace("'", "''")
    }

    @Suppress("DEPRECATION")
    private fun findActiveWifiNetwork(): Network? {
        val cm = connectivityManager ?: return null
        return try {
            cm.allNetworks.firstOrNull { network ->
                val caps = cm.getNetworkCapabilities(network) ?: return@firstOrNull false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error querying active Wi-Fi networks", e)
            null
        }
    }

    private fun registerWifiNetworkCallback(
        wifiReadyDeferred: CompletableDeferred<Network?>? = null,
    ) {
        val cm = connectivityManager ?: return
        if (wifiNetworkCallback != null) return

        // Request an active OS lease on Wi-Fi without requiring INTERNET or VALIDATED
        // capabilities so Android does not drop the "no-internet" Wi-Fi Direct connection.
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (stopping.get()) return
                val caps = cm.getNetworkCapabilities(network)
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return

                activeWifiNetwork = network
                bindProcessToWifi(network)
                wifiReadyDeferred?.complete(network)
                val label = describeNetwork(network)
                ClientVpnStateHolder.update { current ->
                    current.copy(
                        wifiConnected = true,
                        wifiNetworkLabel = label,
                    )
                }
            }

            override fun onLost(network: Network) {
                if (stopping.get()) return
                if (activeWifiNetwork != network) return
                val fallbackWifi = findActiveWifiNetwork()
                activeWifiNetwork = fallbackWifi
                bindProcessToWifi(fallbackWifi)
                ClientVpnStateHolder.update { current ->
                    current.copy(
                        wifiConnected = fallbackWifi != null,
                        wifiNetworkLabel = describeNetwork(fallbackWifi),
                    )
                }
            }
        }

        try {
            cm.requestNetwork(request, callback)
            wifiNetworkCallback = callback
        } catch (e: SecurityException) {
            Log.w(TAG, "requestNetwork denied by OEM security policy, falling back to registerNetworkCallback", e)
            try {
                cm.registerNetworkCallback(request, callback)
                wifiNetworkCallback = callback
            } catch (fallbackEx: Exception) {
                Log.w(TAG, "Failed to register fallback Wi-Fi NetworkCallback", fallbackEx)
            }
        } catch (e: Exception) {
            Log.w(TAG, "requestNetwork failed, falling back to registerNetworkCallback", e)
            try {
                cm.registerNetworkCallback(request, callback)
                wifiNetworkCallback = callback
            } catch (fallbackEx: Exception) {
                Log.w(TAG, "Failed to register fallback Wi-Fi NetworkCallback", fallbackEx)
            }
        }
    }

    private fun unregisterWifiNetworkCallback() {
        val cm = connectivityManager
        val cb = wifiNetworkCallback
        wifiNetworkCallback = null
        if (cm != null && cb != null) {
            try {
                cm.unregisterNetworkCallback(cb)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unregister Wi-Fi NetworkCallback", e)
            }
        }
    }

    private fun bindProcessToWifi(network: Network?) {
        try {
            connectivityManager?.bindProcessToNetwork(network)
        } catch (e: Exception) {
            Log.w(TAG, "bindProcessToNetwork failed", e)
        }
    }

    private fun describeNetwork(network: Network?): String {
        if (network == null) return ""
        val cm = connectivityManager ?: return "Wi-Fi"
        return try {
            val linkProps = cm.getLinkProperties(network)
            val iface = linkProps?.interfaceName?.takeIf { it.isNotBlank() }
            val ipv4 = linkProps?.linkAddresses
                ?.mapNotNull { it.address?.hostAddress }
                ?.firstOrNull { !it.contains(':') }
            when {
                iface != null && ipv4 != null -> "Wi-Fi ($iface • $ipv4)"
                ipv4 != null -> "Wi-Fi ($ipv4)"
                iface != null -> "Wi-Fi ($iface)"
                else -> "Wi-Fi"
            }
        } catch (_: Exception) {
            "Wi-Fi"
        }
    }

    private fun failAndStop(
        message: String,
        expectedAttemptId: Long? = null,
    ) {
        if (expectedAttemptId != null && (stopping.get() || connectionGeneration.get() != expectedAttemptId)) {
            return
        }
        Log.e(TAG, "DirectVpnService error: $message")
        ClientVpnStateHolder.update { current ->
            current.copy(
                status = ServiceStatus.ERROR,
                errorMessage = message,
            )
        }
        disconnectAndStop(preserveError = true)
    }

    private fun disconnectAndStop(preserveError: Boolean) {
        teardownVpn(preserveError = preserveError)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardownVpn(preserveError: Boolean) {
        stopping.set(true)
        connectionGeneration.incrementAndGet()
        connectJob?.cancel()
        connectJob = null
        statsJob?.cancel()
        statsJob = null

        try {
            if (HevTunnelBridge.isRunning() || tunnelThread != null) {
                HevTunnelBridge.stop()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping HevTunnelBridge", e)
        }
        tunnelThread = null

        try {
            tunInterface?.close()
        } catch (e: IOException) {
            Log.w(TAG, "Error closing TUN interface", e)
        }
        tunInterface = null

        unregisterWifiNetworkCallback()
        bindProcessToWifi(null)
        activeWifiNetwork = null

        if (!preserveError) {
            ClientVpnStateHolder.reset()
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "DirectRouter VPN",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = tr(
                "Estado del túnel VPN Cliente (hev-socks5-tunnel)",
                "Client VPN tunnel status (hev-socks5-tunnel)",
            )
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
                return
            } catch (e: Exception) {
                Log.w(TAG, "SPECIAL_USE FGS startForeground failed, falling back", e)
            }
        }
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateNotification(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationUpdateMs < NOTIFICATION_THROTTLE_MS) {
            return
        }
        lastNotificationUpdateMs = now

        val state = ClientVpnStateHolder.state.value
        if (state.status != ServiceStatus.RUNNING && state.status != ServiceStatus.STARTING) {
            return
        }

        val manager = getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotificationForState(state, currentSettings))
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to update VPN notification", e)
        }
    }

    private fun buildNotificationForState(
        state: ClientVpnState,
        settings: RouterSettings,
    ): Notification {
        val title = if (settings.notifPrivacyMode || state.status == ServiceStatus.STARTING) {
            "DirectRouter VPN"
        } else {
            "DirectRouter VPN • ${state.hostIp}:${state.hostPort}"
        }
        val text = when {
            state.status == ServiceStatus.STARTING ->
                tr("Conectando túnel VPN...", "Connecting VPN tunnel...")
            settings.notifShowLiveSpeed ->
                "↓ ${formatRate(currentRxBytesPerSec)}  ↑ ${formatRate(currentTxBytesPerSec)} • ${formatBytesCompact(state.rxBytes + state.txBytes)}"
            else -> tr("Túnel VPN activo", "VPN tunnel active")
        }

        return buildNotification(title, text, settings)
    }

    private fun buildNotification(
        title: String,
        text: String,
        settings: RouterSettings = currentSettings,
    ): Notification {
        val openPendingIntent = createOpenAppPendingIntent()
        val openAction = openPendingIntent

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vpn_tunnel)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAction)

        if (settings.notifPrivacyMode) {
            val publicVersion = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_vpn_tunnel)
                .setContentTitle("DirectRouter VPN")
                .setContentText(tr("Túnel VPN activo", "VPN tunnel active"))
                .setOngoing(true)
                .build()
            builder
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setPublicVersion(publicVersion)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }

        if (settings.notifShowStopAction) {
            val disconnectIntent = Intent(this, DirectVpnService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            val disconnectPendingIntent = PendingIntent.getService(
                this,
                11,
                disconnectIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                tr("Desconectar", "Disconnect"),
                disconnectPendingIntent,
            )
        }

        return builder.build()
    }

    private fun createOpenAppPendingIntent(): PendingIntent {
        val openIntent = Intent().apply {
            setClassName(this@DirectVpnService, "com.directrouter.app.MainActivity")
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun formatRate(bytesPerSec: Long): String {
        val safe = bytesPerSec.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB/s", safe / 1024.0)
            else -> "$safe B/s"
        }
    }

    private fun formatBytesCompact(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L ->
                String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L ->
                String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L ->
                String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }

    companion object {
        private const val TAG = "DirectVpnService"
        internal const val DEFAULT_STARTUP_ERROR_MESSAGE = "Error al iniciar el túnel VPN."

        internal fun tr(es: String, en: String): String {
            return if (Locale.getDefault().language.equals("en", ignoreCase = true)) en else es
        }

        internal fun defaultStartupErrorMessage(): String = tr(
            DEFAULT_STARTUP_ERROR_MESSAGE,
            "Failed to start the VPN tunnel.",
        )

        internal fun handleTunnelThreadExit(
            startedOk: Boolean,
            isCurrentAttempt: () -> Boolean,
            onFailedStart: () -> Unit,
        ) {
            if (!startedOk && isCurrentAttempt()) {
                onFailedStart()
            }
        }

        internal fun shouldStopAfterTunnelPoll(
            sawRunning: Boolean,
            isRunningNow: Boolean,
            isStopping: Boolean,
        ): Boolean = sawRunning && !isRunningNow && !isStopping

        internal suspend fun runVpnStartupAttempt(
            attemptId: Long,
            currentGeneration: () -> Long,
            isStopping: () -> Boolean,
            defaultErrorMessage: String = defaultStartupErrorMessage(),
            body: suspend (isCurrentAttempt: () -> Boolean) -> Unit,
            onFailure: (message: String, attemptId: Long) -> Unit,
        ) {
            val isCurrentAttempt = { !isStopping() && currentGeneration() == attemptId }
            try {
                body(isCurrentAttempt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isCurrentAttempt()) {
                    onFailure(e.message ?: defaultErrorMessage, attemptId)
                }
            }
        }
        private const val CHANNEL_ID = "directrouter_vpn"
        private const val NOTIFICATION_ID = 1002
        private const val NOTIFICATION_THROTTLE_MS = 2000L

        private const val DEFAULT_HOST_IP = "192.168.49.1"
        private const val TUN_MTU = 1500
        private const val TUN_IPV4_ADDRESS = "198.18.0.1"
        private const val TUN_IPV6_ADDRESS = "fc00::1"
        private const val MAPDNS_ADDRESS = "198.18.0.2"
        private const val MAPDNS_PORT = 53
        private const val MAPDNS_NETWORK = "100.64.0.0"
        private const val MAPDNS_NETMASK = "255.192.0.0"
        private const val MAPDNS_CACHE_SIZE = 10000
        private const val WIFI_DISCOVERY_WAIT_MS = 1200L
        private const val ENDPOINT_PROBE_TIMEOUT_MS = 900
        private const val HEV_CONFIG_FILENAME = "hev_tunnel.yml"

        const val ACTION_CONNECT = "com.directrouter.app.action.VPN_CONNECT"
        const val ACTION_DISCONNECT = "com.directrouter.app.action.VPN_DISCONNECT"
        const val EXTRA_HOST_IP = "extra_host_ip"
        const val EXTRA_HOST_PORT = "extra_host_port"
        const val EXTRA_AUTH_USERNAME = "extra_auth_username"
        const val EXTRA_AUTH_PASSWORD = "extra_auth_password"

        @JvmOverloads
        fun connect(
            context: Context,
            hostIp: String,
            hostPort: Int,
            authUsername: String? = null,
            authPassword: String? = null,
        ) {
            val intent = Intent(context, DirectVpnService::class.java).apply {
                action = ACTION_CONNECT
                putExtra(EXTRA_HOST_IP, hostIp)
                putExtra(EXTRA_HOST_PORT, hostPort)
                if (authPassword != null) {
                    putExtra(EXTRA_AUTH_USERNAME, authUsername.orEmpty())
                    putExtra(EXTRA_AUTH_PASSWORD, authPassword)
                }
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun disconnect(context: Context) {
            val intent = Intent(context, DirectVpnService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            try {
                context.startService(intent)
            } catch (_: IllegalStateException) {
                context.stopService(Intent(context, DirectVpnService::class.java))
            }
        }
    }
}
