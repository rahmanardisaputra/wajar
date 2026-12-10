package com.woka.wabt

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class BridgeService : Service() {

    companion object {
        const val ACTION_START = "com.woka.wabt.START"
        const val ACTION_STOP = "com.woka.wabt.STOP"
        const val EXTRA_SERVER_URL = "server_url"
        private const val CHANNEL_ID = "nokia_wa_bridge"
        private const val NOTIF_ID = 1001
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        private val _running = MutableStateFlow(false)
        val running = _running.asStateFlow()

        private val _statusText = MutableStateFlow("Bridge belum berjalan")
        val statusText = _statusText.asStateFlow()

        private val _logs = MutableStateFlow<List<String>>(emptyList())
        val logs = _logs.asStateFlow()

        private val logBuffer = CopyOnWriteArrayList<String>()

        fun addLog(msg: String) {
            logBuffer.add(0, msg)
            while (logBuffer.size > 30) {
                logBuffer.removeAt(logBuffer.size - 1)
            }
            _logs.value = logBuffer.toList()
        }
    }

    @Volatile
    private var keepRunning = false
    private var serverSocket: BluetoothServerSocket? = null
    private var acceptThread: Thread? = null
    private var serverBaseUrl: String = "https://your-server.example.com"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopBridge()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val url = intent?.getStringExtra(EXTRA_SERVER_URL)?.trim()?.trimEnd('/')
                if (!url.isNullOrEmpty()) {
                    serverBaseUrl = url
                } else {
                    val prefs = getSharedPreferences("wabt_prefs", MODE_PRIVATE)
                    serverBaseUrl = prefs.getString("server_url", "https://your-server.example.com") ?: "https://your-server.example.com"
                }
                startForeground(NOTIF_ID, buildNotification("Menunggu koneksi Nokia X2-02..."))
                startBridge()
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        stopBridge()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "NokiaWA Bluetooth Bridge", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NokiaWA Bluetooth Bridge")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    @SuppressLint("MissingPermission")
    private fun startBridge() {
        if (keepRunning) return
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter: BluetoothAdapter? = btManager.adapter
        if (adapter == null || !adapter.isEnabled) {
            _statusText.value = "Bluetooth Android tidak aktif!"
            addLog("Error: Bluetooth mati")
            _running.value = false
            return
        }

        keepRunning = true
        _running.value = true
        _statusText.value = "Menunggu Nokia X2-02 ($serverBaseUrl)"
        addLog("Bridge dimulai -> $serverBaseUrl")

        acceptThread = Thread {
            while (keepRunning) {
                try {
                    if (serverSocket == null) {
                        serverSocket = adapter.listenUsingInsecureRfcommWithServiceRecord("NokiaWA", SPP_UUID)
                        addLog("SPP Insecure aktif (menunggu Nokia...)")
                    }
                    val socket = serverSocket?.accept() ?: break
                    handleClientAsync(socket)
                } catch (e: Exception) {
                    if (keepRunning) {
                        addLog("Retry accept: ${e.message}")
                        try { serverSocket?.close() } catch (_: Exception) {}
                        serverSocket = null
                        try { Thread.sleep(1000) } catch (_: Exception) {}
                    }
                }
            }
            _running.value = false
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun stopBridge() {
        keepRunning = false
        _running.value = false
        _statusText.value = "Bridge dihentikan"
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        addLog("Bridge dihentikan")
    }

    @SuppressLint("MissingPermission")
    private fun handleClientAsync(socket: BluetoothSocket) {
        Thread {
            val devName = try { socket.remoteDevice?.name ?: socket.remoteDevice?.address ?: "Nokia" } catch (_: Exception) { "Nokia" }
            _statusText.value = "Terhubung: $devName"
            updateNotification("Terhubung ke $devName")
            addLog("Terhubung: $devName")
            try {
                val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                val out: OutputStream = socket.outputStream
                while (keepRunning) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    val parts = trimmed.split("|", limit = 4)
                    val cmd = parts[0].uppercase()

                    if (cmd == "IMG" && parts.size >= 3) {
                        val bytes = fetchMediaBytes(parts[1], parts[2])
                        val header = "BYTES|${bytes.size}\n".toByteArray(Charsets.UTF_8)
                        out.write(header)
                        if (bytes.isNotEmpty()) out.write(bytes)
                        out.flush()
                        addLog("IMG ${parts[2]} -> ${bytes.size} bytes")
                    } else {
                        val resp = dispatchCommand(cmd, parts)
                        val lines = resp.lines().let { if (it.isEmpty()) listOf("ERR|Respon kosong") else it }
                        val payload = "LEN|${lines.size}\n" + lines.joinToString("\n") + "\n"
                        out.write(payload.toByteArray(Charsets.UTF_8))
                        out.flush()
                        addLog("$cmd -> ${lines.firstOrNull()}")
                    }
                }
            } catch (e: Exception) {
                addLog("Terputus ($devName): ${e.message}")
            } finally {
                try { socket.close() } catch (_: Exception) {}
                if (keepRunning) {
                    _statusText.value = "Menunggu Nokia X2-02 ($serverBaseUrl)"
                    updateNotification("Menunggu koneksi Nokia X2-02...")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun dispatchCommand(cmd: String, parts: List<String>): String {
        return when {
            cmd == "STATUS" && parts.size >= 2 ->
                httpGet("/j2me/status?pin=${enc(parts[1])}")
            cmd == "CHATS" && parts.size >= 2 ->
                httpGet("/j2me/chats?pin=${enc(parts[1])}")
            cmd == "CONTACTS" && parts.size >= 2 ->
                httpGet("/j2me/contacts?pin=${enc(parts[1])}")
            cmd == "MSGS" && parts.size >= 3 ->
                httpGet("/j2me/messages?pin=${enc(parts[1])}&jid=${enc(parts[2])}")
            cmd == "SEND" && parts.size >= 4 ->
                httpPost("/j2me/send", "pin=${enc(parts[1])}&to=${enc(parts[2])}&text=${enc(parts[3])}")
            else -> "ERR|Perintah tidak dikenal"
        }
    }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    private fun httpGet(path: String): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$serverBaseUrl$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
            }
            val stream = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
            stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "ERR|HTTP ${conn.responseCode}"
        } catch (e: Exception) {
            "ERR|Gagal ke server (${e.message})"
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPost(path: String, formBody: String): String {
        var conn: HttpURLConnection? = null
        return try {
            val bytes = formBody.toByteArray(Charsets.UTF_8)
            conn = (URL("$serverBaseUrl$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Content-Length", bytes.size.toString())
            }
            conn.outputStream.use { it.write(bytes) }
            val stream = if (conn.responseCode >= 400) conn.errorStream else conn.inputStream
            stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "ERR|HTTP ${conn.responseCode}"
        } catch (e: Exception) {
            "ERR|Gagal kirim (${e.message})"
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchMediaBytes(pin: String, mediaId: String): ByteArray {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$serverBaseUrl/j2me/media/${enc(mediaId)}?pin=${enc(pin)}").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { it.readBytes() }
            } else {
                ByteArray(0)
            }
        } catch (_: Exception) {
            ByteArray(0)
        } finally {
            conn?.disconnect()
        }
    }
}
