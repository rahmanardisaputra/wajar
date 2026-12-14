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
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class BridgeService : Service() {

    private class ClientSession(val socket: BluetoothSocket, val out: OutputStream) {
        private val writeLock = Any()

        fun writeUtf8(text: String): Boolean {
            return synchronized(writeLock) {
                try {
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
    }

    companion object {
        const val ACTION_START = "com.woka.wabt.START"
        const val ACTION_STOP = "com.woka.wabt.STOP"
        private const val CHANNEL_ID = "nokia_wa_smartwatch"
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
    private val sessions = CopyOnWriteArrayList<ClientSession>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        WaNotificationStore.init(applicationContext)
        when (intent?.action) {
            ACTION_STOP -> {
                stopBridge()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("Menunggu HP Nokia / J2ME..."))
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
            val ch = NotificationChannel(CHANNEL_ID, "NokiaWA Smartwatch Bridge", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NokiaWA Smartwatch Bridge")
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

    private fun broadcastPush(key: String, name: String, preview: String) {
        if (sessions.isEmpty()) {
            addLog("Push dilewati (Nokia tidak terhubung)")
            return
        }
        addLog("Push -> Nokia (${sessions.size}): $name")
        val line = "PUSH|MSG|$key|$name|$preview\n"
        Thread {
            for (s in sessions) {
                if (!s.writeUtf8(line)) {
                    sessions.remove(s)
                    try { s.socket.close() } catch (_: Exception) {}
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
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
        _statusText.value = "Siap — menunggu koneksi Bluetooth Nokia"
        addLog("Smartwatch Bridge aktif (Push + Riwayat Lokal)")

        WaNotificationStore.setOnNewMessageListener { key, name, preview ->
            broadcastPush(key, name, preview)
        }

        acceptThread = Thread {
            while (keepRunning) {
                try {
                    if (serverSocket == null) {
                        serverSocket = adapter.listenUsingInsecureRfcommWithServiceRecord("NokiaWABT", SPP_UUID)
                        addLog("SPP aktif (menunggu perangkat J2ME...)")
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
        WaNotificationStore.setOnNewMessageListener(null)
        for (s in sessions) {
            try { s.socket.close() } catch (_: Exception) {}
        }
        sessions.clear()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        addLog("Bridge dihentikan")
    }

    @SuppressLint("MissingPermission")
    private fun handleClientAsync(socket: BluetoothSocket) {
        Thread {
            val devName = try {
                socket.remoteDevice?.name ?: socket.remoteDevice?.address ?: "Nokia"
            } catch (_: Exception) {
                "Nokia"
            }
            val session = ClientSession(socket, socket.outputStream)
            sessions.add(session)
            _statusText.value = "Terhubung: $devName (Push aktif)"
            updateNotification("Terhubung ke $devName")
            addLog("Terhubung: $devName")
            try {
                val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                while (keepRunning) {
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    val resp = dispatchCommand(trimmed)
                    val lines = resp.lines().let { if (it.isEmpty()) listOf("ERR|Respon kosong") else it }
                    val payload = "LEN|${lines.size}\n" + lines.joinToString("\n") + "\n"
                    if (!session.writeUtf8(payload)) break
                }
            } catch (e: Exception) {
                addLog("Terputus ($devName): ${e.message}")
            } finally {
                sessions.remove(session)
                try { socket.close() } catch (_: Exception) {}
                if (keepRunning && sessions.isEmpty()) {
                    _statusText.value = "Siap — menunggu koneksi Bluetooth Nokia"
                    updateNotification("Menunggu HP Nokia / J2ME...")
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun dispatchCommand(rawLine: String): String {
        val parts = rawLine.split("|", limit = 4)
        val cmd = parts[0].trim().uppercase()
        return when (cmd) {
            "STATUS" -> {
                if (!WaNotificationStore.listenerConnected.value) {
                    "OK|need_notif|Aktifkan Akses Notifikasi di Android"
                } else {
                    "OK|ready|${WaNotificationStore.chatCount.value} chat"
                }
            }
            "CHATS" -> {
                val tab = parts.getOrNull(1)?.trim().orEmpty().ifEmpty { "chat" }
                val page = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 1
                val limit = parts.getOrNull(3)?.trim()?.toIntOrNull() ?: 6
                WaNotificationStore.getChatsPage(tab, page, limit)
            }
            "MSGS" -> {
                val key = parts.getOrNull(1)?.trim().orEmpty()
                val limit = parts.getOrNull(2)?.trim()?.toIntOrNull() ?: 8
                val offset = parts.getOrNull(3)?.trim()?.toIntOrNull() ?: 0
                if (key.isEmpty()) "ERR|Chat kosong"
                else WaNotificationStore.getMessagesPage(key, limit, offset)
            }
            "SEND" -> {
                val sendParts = rawLine.split("|", limit = 3)
                val key = sendParts.getOrNull(1)?.trim().orEmpty()
                val text = sendParts.getOrNull(2)?.trim().orEmpty()
                WaNotificationStore.sendReply(this, key, text)
            }
            "CLEAR" -> {
                WaNotificationStore.clearAll()
                "OK|Dibersihkan"
            }
            else -> "ERR|Perintah tidak dikenal"
        }
    }
}
