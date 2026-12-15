package com.woka.waserver.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.woka.waserver.BuildConfig
import com.woka.waserver.MainActivity
import com.woka.waserver.R
import com.woka.waserver.bridge.LocalBridgeClient
import com.woka.waserver.bridge.NativeMediaBridgeServer
import com.woka.waserver.data.AppPreferences
import com.woka.waserver.data.CloudflareLogParser
import com.woka.waserver.data.ServerStateRepository
import com.woka.waserver.data.TunnelMode
import com.woka.waserver.runtime.AssetExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class ServerForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nodeMutex = Mutex()
    private val tunnelMutex = Mutex()

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var mediaBridgeServer: NativeMediaBridgeServer? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val networkRestoredSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var nodeProcess: Process? = null
    @Volatile
    private var cloudflaredProcess: Process? = null
    @Volatile
    private var stoppingNode = false
    @Volatile
    private var desiredTunnelRunning = false
    @Volatile
    private var lastTransportType: Int = -1

    private var statusPollerJob: Job? = null
    private var tunnelWatcherJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerNetworkWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_SERVER
        when (action) {
            ACTION_START_SERVER -> {
                promoteToForeground("Memulai Woka WA Server...")
                acquireWakeLock()
                serviceScope.launch {
                    val started = startNodeServerInternal()
                    if (started) {
                        val prefs = AppPreferences(this@ServerForegroundService)
                        startTunnelWatcherInternal(prefs.getTunnelMode(), prefs.getTunnelToken())
                    } else {
                        stopSelfIfIdle()
                    }
                }
            }

            ACTION_STOP_SERVER, ACTION_STOP_ALL -> {
                serviceScope.launch {
                    stopTunnelWatcherInternal()
                    stopNodeServerInternal()
                    stopSelfIfIdle()
                }
            }

            ACTION_RESTART_SERVER -> {
                promoteToForeground("Memulai ulang Woka WA Server...")
                acquireWakeLock()
                serviceScope.launch {
                    stopTunnelWatcherInternal()
                    stopNodeServerInternal()
                    delay(400)
                    val started = startNodeServerInternal()
                    if (started) {
                        val prefs = AppPreferences(this@ServerForegroundService)
                        startTunnelWatcherInternal(prefs.getTunnelMode(), prefs.getTunnelToken())
                    } else {
                        stopSelfIfIdle()
                    }
                }
            }

            ACTION_START_OR_SWITCH_TUNNEL -> {
                val prefs = AppPreferences(this)
                val mode = TunnelMode.fromPrefValue(
                    intent?.getStringExtra(EXTRA_TUNNEL_MODE) ?: prefs.getTunnelMode().prefValue
                )
                val token = intent?.getStringExtra(EXTRA_TUNNEL_TOKEN)
                    ?.trim()
                    ?: prefs.getTunnelToken()
                promoteToForeground("Menjalankan Cloudflare Tunnel...")
                acquireWakeLock()
                serviceScope.launch {
                    startTunnelWatcherInternal(mode, token)
                }
            }

            ACTION_STOP_TUNNEL -> {
                serviceScope.launch {
                    stopTunnelWatcherInternal()
                    stopSelfIfIdle()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterNetworkWatcher()
        statusPollerJob?.cancel()
        desiredTunnelRunning = false
        tunnelWatcherJob?.cancel()
        stoppingNode = true
        terminateProcessQuietly(cloudflaredProcess)
        cloudflaredProcess = null
        terminateProcessQuietly(nodeProcess)
        nodeProcess = null
        mediaBridgeServer?.stop()
        mediaBridgeServer = null
        releaseWakeLock()
        ServerStateRepository.update {
            it.copy(
                isServerRunning = false,
                isStartingServer = false,
                isExtractingAssets = false,
                isMediaBridgeRunning = false,
                isTunnelRunning = false,
                tunnelStatus = "Mati",
                quickTunnelUrl = null,
                permanentTunnelUrl = null,
                waStatus = "disconnected",
                waUserLabel = null,
                pairingCode = null,
                activeCallsCount = 0
            )
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startNodeServerInternal(): Boolean = nodeMutex.withLock {
        if (nodeProcess?.isAlive == true) {
            ServerStateRepository.appendLog("SYS", "Node.js server sudah berjalan.")
            updateNotification()
            return@withLock true
        }

        val nativeLibDir = applicationInfo.nativeLibraryDir
        val nodeBinary = File(nativeLibDir, "libnode.so")
        if (!nodeBinary.exists()) {
            val msg = "Binary libnode.so tidak ditemukan di $nativeLibDir"
            ServerStateRepository.appendLog("ERR", msg)
            ServerStateRepository.update {
                it.copy(isStartingServer = false, isServerRunning = false, waLastError = msg)
            }
            return@withLock false
        }

        stoppingNode = false
        val currentPin = AppPreferences(this).getPin()
        ServerStateRepository.update {
            it.copy(
                isStartingServer = true,
                isExtractingAssets = true,
                extractionProgressText = "Menyiapkan aset Node.js...",
                activePin = currentPin,
                waLastError = null
            )
        }
        updateNotification("Menyiapkan aset Node.js...")

        val serverDir = try {
            AssetExtractor.extractIfNeeded(
                context = this,
                onProgress = { done, total ->
                    val pct = if (total > 0) (done * 100 / total) else 0
                    val text = if (total > 0) "Mengekstrak aset ($done/$total • $pct%)" else "Mengekstrak aset ($done file)"
                    ServerStateRepository.update {
                        it.copy(isExtractingAssets = true, extractionProgressText = text)
                    }
                },
                onLog = { ServerStateRepository.appendLog("SYS", it) }
            )
        } catch (e: Exception) {
            ServerStateRepository.appendLog("ERR", "Gagal ekstraksi aset: ${e.message}")
            ServerStateRepository.update {
                it.copy(
                    isStartingServer = false,
                    isExtractingAssets = false,
                    extractionProgressText = "",
                    waLastError = "Gagal ekstrak aset: ${e.message}"
                )
            }
            return@withLock false
        }

        ServerStateRepository.update {
            it.copy(isExtractingAssets = false, extractionProgressText = "")
        }

        // Jalankan Native Media Bridge lokal di 127.0.0.1:3001
        try {
            if (mediaBridgeServer == null) {
                mediaBridgeServer = NativeMediaBridgeServer(
                    port = NativeMediaBridgeServer.DEFAULT_PORT,
                    onLog = { ServerStateRepository.appendLog("MEDIA", it) }
                )
            }
            if (mediaBridgeServer?.isRunning() != true) {
                mediaBridgeServer?.start()
            }
            ServerStateRepository.update { it.copy(isMediaBridgeRunning = true) }
        } catch (e: Exception) {
            ServerStateRepository.appendLog("ERR", "Media Bridge gagal: ${e.message}")
        }

        val serverScript = File(serverDir, "server.js")
        val authDir = AssetExtractor.getAuthDir(this).apply { mkdirs() }
        val caCertFile = File(serverDir, "cacert.pem")

        val pb = ProcessBuilder(nodeBinary.absolutePath, serverScript.absolutePath).apply {
            directory(serverDir)
            redirectErrorStream(true)
            environment().apply {
                put("LD_LIBRARY_PATH", nativeLibDir)
                put("HOST", "127.0.0.1")
                put("PORT", "3000")
                put("NOKIA_PIN", currentPin)
                put("FILES_DIR", filesDir.absolutePath)
                put("AUTH_DIR", authDir.absolutePath)
                put("MEDIA_BRIDGE_HOST", NativeMediaBridgeServer.BIND_HOST)
                put("MEDIA_BRIDGE_PORT", NativeMediaBridgeServer.DEFAULT_PORT.toString())
                put("HOME", serverDir.absolutePath)
                put("TMPDIR", cacheDir.absolutePath)
                put("NODE_ENV", "production")
                put("APP_VERSION", BuildConfig.VERSION_NAME)
                put("OPENSSL_CONF", "/dev/null")
                put("SSL_CERT_DIR", "/system/etc/security/cacerts")
                if (caCertFile.exists()) {
                    put("SSL_CERT_FILE", caCertFile.absolutePath)
                }
            }
        }

        try {
            ServerStateRepository.appendLog("SYS", "Menjalankan libnode.so (127.0.0.1:3000)...")
            val process = pb.start()
            nodeProcess = process

            ServerStateRepository.update {
                it.copy(
                    isServerRunning = true,
                    isStartingServer = false,
                    activePin = currentPin
                )
            }
            updateNotification()
            startStatusPoller(currentPin)

            // Stream stdout & stderr + awasi exit process
            serviceScope.launch {
                try {
                    BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            ServerStateRepository.appendLog("NODE", line ?: "")
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
                    if (nodeProcess === process) {
                        nodeProcess = null
                        statusPollerJob?.cancel()
                        if (!stoppingNode) {
                            ServerStateRepository.appendLog("NODE", "Proses Node.js berhenti (exit=$exitCode).")
                        }
                        ServerStateRepository.update {
                            it.copy(
                                isServerRunning = false,
                                isStartingServer = false,
                                waStatus = "disconnected",
                                waUserLabel = null,
                                pairingCode = null,
                                activeCallsCount = 0
                            )
                        }
                        stopSelfIfIdle()
                    }
                }
            }
            true
        } catch (e: Exception) {
            ServerStateRepository.appendLog("ERR", "Gagal menjalankan libnode.so: ${e.message}")
            ServerStateRepository.update {
                it.copy(
                    isStartingServer = false,
                    isServerRunning = false,
                    waLastError = "Gagal jalankan Node.js: ${e.message}"
                )
            }
            false
        }
    }

    private suspend fun stopNodeServerInternal(): Unit = nodeMutex.withLock {
        stoppingNode = true
        statusPollerJob?.cancel()
        statusPollerJob = null

        val proc = nodeProcess
        nodeProcess = null
        if (proc != null) {
            ServerStateRepository.appendLog("SYS", "Menghentikan proses Node.js...")
            terminateProcessQuietly(proc)
        }

        mediaBridgeServer?.stop()
        mediaBridgeServer = null

        ServerStateRepository.update {
            it.copy(
                isServerRunning = false,
                isStartingServer = false,
                isExtractingAssets = false,
                isMediaBridgeRunning = false,
                waStatus = "disconnected",
                waUserLabel = null,
                pairingCode = null,
                activeCallsCount = 0
            )
        }
        updateNotification()
    }

    private fun writeResolvConfig() {
        try {
            val resolvDir = File(filesDir, "r").apply { mkdirs() }
            val resolvFile = File(resolvDir, "resolv.cfg")
            val dnsList = linkedSetOf<String>()

            val cm = connectivityManager ?: (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
            val activeNetwork = cm?.activeNetwork
            val linkProps = if (activeNetwork != null) cm.getLinkProperties(activeNetwork) else null
            linkProps?.dnsServers?.forEach { addr ->
                val host = addr.hostAddress?.substringBefore('%')
                if (!host.isNullOrBlank() && host != "127.0.0.1" && host != "::1") {
                    dnsList.add(host)
                }
            }
            // Selalu sertakan fallback DNS publik yang andal untuk SRV lookup Cloudflare
            dnsList.add("1.1.1.1")
            dnsList.add("8.8.8.8")

            val content = buildString {
                for (dns in dnsList) {
                    append("nameserver ").append(dns).append('\n')
                }
                append("options timeout:3 attempts:2\n")
            }
            resolvFile.writeText(content, Charsets.UTF_8)
        } catch (e: Exception) {
            ServerStateRepository.appendLog("ERR", "Gagal menulis resolv.cfg: ${e.message}")
        }
    }

    /**
     * Menjalankan libcloudflared.so dalam Mode 1 (Quick Tunnel) atau Mode 2 (Token Permanen)
     * lengkap dengan auto-restart watcher saat terputus atau perpindahan jaringan Wi-Fi <-> Seluler.
     */
    private suspend fun startTunnelWatcherInternal(mode: TunnelMode, rawToken: String): Unit = tunnelMutex.withLock {
        val token = rawToken.filterNot { it.isWhitespace() }
        // Hentikan watcher & proses lama jika sedang beralih mode / token
        stopTunnelWatcherUnlocked()

        val nativeLibDir = applicationInfo.nativeLibraryDir
        val cfBinary = File(nativeLibDir, "libcloudflared.so")
        if (!cfBinary.exists()) {
            val msg = "Binary libcloudflared.so tidak ditemukan di $nativeLibDir"
            ServerStateRepository.appendLog("ERR", msg)
            ServerStateRepository.update {
                it.copy(tunnelMode = mode, isTunnelRunning = false, tunnelStatus = "Error", quickTunnelUrl = null)
            }
            return@withLock
        }

        if (mode == TunnelMode.PERMANENT && token.isBlank()) {
            ServerStateRepository.appendLog("CF", "Mode Subdomain Permanen dipilih, tetapi token belum diisi.")
            ServerStateRepository.update {
                it.copy(
                    tunnelMode = mode,
                    isTunnelRunning = false,
                    tunnelStatus = "Token belum diisi",
                    quickTunnelUrl = null
                )
            }
            updateNotification()
            return@withLock
        }

        desiredTunnelRunning = true
        ServerStateRepository.update {
            it.copy(
                tunnelMode = mode,
                isTunnelRunning = true,
                tunnelStatus = "Menghubungkan...",
                quickTunnelUrl = null,
                permanentTunnelUrl = null,
                tunnelRestartCount = 0
            )
        }
        updateNotification()

        val command = when (mode) {
            TunnelMode.QUICK -> listOf(
                cfBinary.absolutePath,
                "tunnel",
                "--no-autoupdate",
                "--no-prechecks",
                "--url",
                "http://127.0.0.1:3000"
            )

            TunnelMode.PERMANENT -> listOf(
                cfBinary.absolutePath,
                "tunnel",
                "--no-autoupdate",
                "--no-prechecks",
                "--retries",
                "0",
                "run",
                "--token",
                token
            )
        }

        val serverDir = AssetExtractor.getServerDir(this)
        val caCertFile = File(serverDir, "cacert.pem")

        tunnelWatcherJob = serviceScope.launch {
            var consecutiveFailures = 0
            var totalRestarts = 0

            while (isActive && desiredTunnelRunning) {
                writeResolvConfig()
                val startedAtMs = System.currentTimeMillis()
                var invalidTokenDetected = false
                var connectedThisRun = false

                val pb = ProcessBuilder(command).apply {
                    directory(filesDir)
                    redirectErrorStream(true)
                    environment().apply {
                        put("LD_LIBRARY_PATH", nativeLibDir)
                        put("HOME", filesDir.absolutePath)
                        put("TMPDIR", cacheDir.absolutePath)
                        put("SSL_CERT_DIR", "/system/etc/security/cacerts")
                        if (caCertFile.exists()) {
                            put("SSL_CERT_FILE", caCertFile.absolutePath)
                        }
                    }
                }

                try {
                    val modeLabel = if (mode == TunnelMode.QUICK) "Quick Tunnel (Gratis)" else "Subdomain Permanen (Token)"
                    ServerStateRepository.appendLog("CF", "Memulai Cloudflare $modeLabel...")
                    val process = pb.start()
                    cloudflaredProcess = process

                    BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val text = line ?: ""
                            ServerStateRepository.appendLog("CF", text)

                            if (mode == TunnelMode.QUICK) {
                                val foundUrl = CloudflareLogParser.extractQuickTunnelUrl(text)
                                if (foundUrl != null) {
                                    connectedThisRun = true
                                    ServerStateRepository.update {
                                        if (it.isTunnelRunning) {
                                            it.copy(quickTunnelUrl = foundUrl, tunnelStatus = "Aktif")
                                        } else it
                                    }
                                    updateNotification()
                                }
                            } else {
                                val foundPermanent = CloudflareLogParser.extractPermanentTunnelUrl(text)
                                if (foundPermanent != null) {
                                    ServerStateRepository.update {
                                        if (it.isTunnelRunning) {
                                            it.copy(permanentTunnelUrl = foundPermanent)
                                        } else it
                                    }
                                    updateNotification()
                                }
                            }

                            if (CloudflareLogParser.isTunnelConnectedLine(text)) {
                                connectedThisRun = true
                                ServerStateRepository.update {
                                    if (it.isTunnelRunning) it.copy(tunnelStatus = "Aktif") else it
                                }
                                updateNotification()
                            }

                            if (mode == TunnelMode.PERMANENT && CloudflareLogParser.isInvalidTokenLine(text)) {
                                invalidTokenDetected = true
                            }
                        }
                    }

                    val exitCode = runCatching { process.waitFor() }.getOrDefault(-1)
                    if (cloudflaredProcess === process) {
                        cloudflaredProcess = null
                    }

                    if (!desiredTunnelRunning || !isActive) {
                        break
                    }

                    if (invalidTokenDetected) {
                        desiredTunnelRunning = false
                        ServerStateRepository.appendLog("ERR", "Token Cloudflare Tunnel tidak valid. Auto-restart dihentikan.")
                        ServerStateRepository.update {
                            it.copy(
                                isTunnelRunning = false,
                                tunnelStatus = "Token tidak valid",
                                quickTunnelUrl = null
                            )
                        }
                        updateNotification()
                        break
                    }

                    // Jika sebelumnya sempat terhubung stabil >25 detik, reset backoff
                    val uptimeMs = System.currentTimeMillis() - startedAtMs
                    if (connectedThisRun && uptimeMs > 25_000L) {
                        consecutiveFailures = 0
                    } else {
                        consecutiveFailures += 1
                    }
                    totalRestarts += 1

                    val delayMs = when (consecutiveFailures) {
                        0, 1 -> 2_000L
                        2 -> 4_000L
                        3 -> 6_000L
                        4 -> 10_000L
                        else -> 15_000L
                    }

                    ServerStateRepository.appendLog(
                        "CF",
                        "Tunnel terputus (exit=$exitCode). Auto-restart #$totalRestarts dalam ${delayMs / 1000} dtk..."
                    )
                    ServerStateRepository.update {
                        it.copy(
                            isTunnelRunning = true,
                            tunnelStatus = "Menghubungkan ulang...",
                            quickTunnelUrl = if (mode == TunnelMode.QUICK) null else it.quickTunnelUrl,
                            tunnelRestartCount = totalRestarts
                        )
                    }
                    updateNotification()

                    // Tunggu backoff atau bangkit segera ketika jaringan baru (Wi-Fi/Seluler) tersedia
                    withTimeoutOrNull(delayMs) {
                        networkRestoredSignal.receive()
                    }
                } catch (ce: CancellationException) {
                    terminateProcessQuietly(cloudflaredProcess)
                    cloudflaredProcess = null
                    throw ce
                } catch (e: Exception) {
                    if (!desiredTunnelRunning || !isActive) break
                    consecutiveFailures += 1
                    totalRestarts += 1
                    ServerStateRepository.appendLog("ERR", "Gagal menjalankan Cloudflared: ${e.message}")
                    ServerStateRepository.update {
                        it.copy(
                            isTunnelRunning = true,
                            tunnelStatus = "Menghubungkan ulang...",
                            tunnelRestartCount = totalRestarts
                        )
                    }
                    withTimeoutOrNull(5_000L) {
                        networkRestoredSignal.receive()
                    }
                }
            }
        }
    }

    private suspend fun stopTunnelWatcherInternal(): Unit = tunnelMutex.withLock {
        stopTunnelWatcherUnlocked()
        ServerStateRepository.update {
            it.copy(
                isTunnelRunning = false,
                tunnelStatus = "Mati",
                quickTunnelUrl = null,
                permanentTunnelUrl = null
            )
        }
        updateNotification()
    }

    private fun stopTunnelWatcherUnlocked() {
        desiredTunnelRunning = false
        val job = tunnelWatcherJob
        tunnelWatcherJob = null
        val proc = cloudflaredProcess
        cloudflaredProcess = null
        if (proc != null) {
            ServerStateRepository.appendLog("CF", "Menghentikan Cloudflare Tunnel...")
            terminateProcessQuietly(proc)
        }
        job?.cancel()
    }

    private fun registerNetworkWatcher() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = cm.getNetworkCapabilities(network)
                val transport = when {
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> NetworkCapabilities.TRANSPORT_WIFI
                    caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> NetworkCapabilities.TRANSPORT_CELLULAR
                    else -> -1
                }
                val switched = lastTransportType != -1 && transport != -1 && transport != lastTransportType
                if (transport != -1) {
                    lastTransportType = transport
                }
                if (desiredTunnelRunning) {
                    writeResolvConfig()
                    if (switched) {
                        val label = if (transport == NetworkCapabilities.TRANSPORT_WIFI) "Wi-Fi" else "Data Seluler"
                        ServerStateRepository.appendLog("NET", "Jaringan berpindah ke $label — menyegarkan Cloudflare Tunnel...")
                        // Putuskan proses lama agar watcher langsung reconnect lewat rute jaringan baru
                        val oldProc = cloudflaredProcess
                        if (oldProc?.isAlive == true) {
                            serviceScope.launch { terminateProcessQuietly(oldProc) }
                        }
                    }
                    networkRestoredSignal.trySend(Unit)
                }
            }

            override fun onLost(network: Network) {
                if (desiredTunnelRunning) {
                    ServerStateRepository.appendLog("NET", "Koneksi jaringan terputus sementara, menunggu jaringan aktif...")
                }
            }
        }
        networkCallback = callback
        runCatching { cm.registerDefaultNetworkCallback(callback) }
    }

    private fun unregisterNetworkWatcher() {
        val cm = connectivityManager
        val cb = networkCallback
        if (cm != null && cb != null) {
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
    }

    private fun startStatusPoller(pin: String) {
        statusPollerJob?.cancel()
        statusPollerJob = serviceScope.launch {
            delay(1_200)
            while (isActive && nodeProcess?.isAlive == true) {
                val res = LocalBridgeClient.fetchWaStatus(pin)
                res.onSuccess { snap ->
                    val prev = ServerStateRepository.state.value
                    ServerStateRepository.update {
                        it.copy(
                            waStatus = snap.status,
                            waUserLabel = snap.userLabel,
                            pairingCode = if (snap.status == "connected") null else (snap.pairingCode ?: it.pairingCode),
                            activeCallsCount = snap.activeCallsCount,
                            waLastError = snap.lastError
                        )
                    }
                    if (prev.waStatus != snap.status || prev.activeCallsCount != snap.activeCallsCount) {
                        updateNotification()
                    }
                }
                delay(3_000)
            }
        }
    }

    private fun stopSelfIfIdle() {
        val nodeAlive = nodeProcess?.isAlive == true
        val tunnelActive = desiredTunnelRunning || cloudflaredProcess?.isAlive == true
        if (!nodeAlive && !tunnelActive) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            updateNotification()
        }
    }

    private fun terminateProcessQuietly(process: Process?) {
        if (process == null) return
        try {
            process.destroy()
            val exited = process.waitFor(2, TimeUnit.SECONDS)
            if (!exited) {
                process.destroyForcibly()
            }
        } catch (_: Exception) {
            runCatching { process.destroyForcibly() }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WokaWaServer:BridgeWakeLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = runCatching {
                wm?.createWifiLock(mode, "WokaWaServer:LowLatencyWifiLock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        } finally {
            wakeLock = null
        }
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Exception) {
        } finally {
            wifiLock = null
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Woka WA Mini-Server",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Status aktif Mini-Server WhatsApp Bridge dan Cloudflare Tunnel"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun promoteToForeground(overrideText: String? = null) {
        val notification = buildNotification(overrideText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(overrideText: String? = null) {
        val nodeAlive = nodeProcess?.isAlive == true
        val tunnelActive = desiredTunnelRunning || cloudflaredProcess?.isAlive == true
        if (!nodeAlive && !tunnelActive && overrideText == null) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(overrideText))
    }

    private fun buildNotification(overrideText: String? = null): Notification {
        val st = ServerStateRepository.state.value
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopAllIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ServerForegroundService::class.java).apply {
                action = ACTION_STOP_ALL
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val waText = when (st.waStatus) {
            "connected" -> "WA: Connected"
            "connecting" -> "WA: Connecting"
            else -> "WA: Disconnected"
        }
        val cfText = when {
            st.tunnelMode == TunnelMode.QUICK && !st.quickTunnelUrl.isNullOrBlank() ->
                "Quick URL: ${st.quickTunnelUrl}"
            st.tunnelMode == TunnelMode.PERMANENT && !st.permanentTunnelUrl.isNullOrBlank() ->
                "Tunnel: ${st.permanentTunnelUrl}"
            st.isTunnelRunning -> "Tunnel: ${st.tunnelStatus}"
            else -> "Tunnel: Mati"
        }
        val contentText = overrideText ?: "Node: ${if (st.isServerRunning) "Aktif" else "Mati"} | $waText | $cfText"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Woka WA Mini-Server")
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Hentikan", stopAllIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "woka_wa_server_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START_SERVER = "com.woka.waserver.action.START_SERVER"
        const val ACTION_STOP_SERVER = "com.woka.waserver.action.STOP_SERVER"
        const val ACTION_RESTART_SERVER = "com.woka.waserver.action.RESTART_SERVER"
        const val ACTION_START_OR_SWITCH_TUNNEL = "com.woka.waserver.action.START_OR_SWITCH_TUNNEL"
        const val ACTION_STOP_TUNNEL = "com.woka.waserver.action.STOP_TUNNEL"
        const val ACTION_STOP_ALL = "com.woka.waserver.action.STOP_ALL"

        const val EXTRA_TUNNEL_MODE = "extra_tunnel_mode"
        const val EXTRA_TUNNEL_TOKEN = "extra_tunnel_token"

        fun startServer(context: Context) {
            val intent = Intent(context, ServerForegroundService::class.java).apply {
                action = ACTION_START_SERVER
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopServer(context: Context) {
            val intent = Intent(context, ServerForegroundService::class.java).apply {
                action = ACTION_STOP_SERVER
            }
            context.startService(intent)
        }

        fun restartServer(context: Context) {
            val intent = Intent(context, ServerForegroundService::class.java).apply {
                action = ACTION_RESTART_SERVER
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startOrSwitchTunnel(context: Context, mode: TunnelMode, token: String) {
            val intent = Intent(context, ServerForegroundService::class.java).apply {
                action = ACTION_START_OR_SWITCH_TUNNEL
                putExtra(EXTRA_TUNNEL_MODE, mode.prefValue)
                putExtra(EXTRA_TUNNEL_TOKEN, token)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopTunnel(context: Context) {
            val intent = Intent(context, ServerForegroundService::class.java).apply {
                action = ACTION_STOP_TUNNEL
            }
            context.startService(intent)
        }
    }
}
