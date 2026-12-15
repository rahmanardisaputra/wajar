package com.woka.waserver.data

import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ServerUiState(
    val isServerRunning: Boolean = false,
    val isStartingServer: Boolean = false,
    val isExtractingAssets: Boolean = false,
    val extractionProgressText: String = "",
    val isMediaBridgeRunning: Boolean = false,
    val tunnelMode: TunnelMode = TunnelMode.QUICK,
    val isTunnelRunning: Boolean = false,
    val tunnelStatus: String = "Mati",
    val quickTunnelUrl: String? = null,
    val permanentTunnelUrl: String? = null,
    val tunnelRestartCount: Int = 0,
    val waStatus: String = "disconnected", // disconnected | connecting | connected
    val waUserLabel: String? = null,
    val pairingCode: String? = null,
    val isRequestingPairing: Boolean = false,
    val isLoggingOut: Boolean = false,
    val activeCallsCount: Int = 0,
    val waLastError: String? = null,
    val activePin: String = AppPreferences.DEFAULT_PIN,
    val isBatteryOptimizationIgnored: Boolean = false,
    val logs: List<String> = emptyList()
)

object CloudflareLogParser {
    val QUICK_TUNNEL_URL_REGEX = Regex("https://[a-zA-Z0-9-]+\\.trycloudflare\\.com(?![a-zA-Z0-9.-])")
    private val PERMANENT_HOSTNAME_REGEX = Regex("""\\?"hostname\\?"\s*:\s*\\?"([a-zA-Z0-9.-]+\.[a-zA-Z]{2,})\\?"""")

    fun extractQuickTunnelUrl(line: String): String? {
        return QUICK_TUNNEL_URL_REGEX.find(line)?.value
    }

    fun extractPermanentTunnelUrl(line: String): String? {
        val host = PERMANENT_HOSTNAME_REGEX.find(line)?.groupValues?.getOrNull(1) ?: return null
        return "https://$host"
    }

    fun isTunnelConnectedLine(line: String): Boolean {
        return line.contains("Registered tunnel connection", ignoreCase = true)
    }

    fun isInvalidTokenLine(line: String): Boolean {
        val lower = line.lowercase(Locale.US)
        return lower.contains("not a valid token") ||
            lower.contains("provided tunnel token is not valid") ||
            lower.contains("failed to parse tunnel token") ||
            lower.contains("unauthorized: invalid tunnel")
    }
}

object ServerStateRepository {
    const val MAX_LOG_LINES = 20

    private val _state = MutableStateFlow(ServerUiState())
    val state: StateFlow<ServerUiState> = _state.asStateFlow()

    private val logLock = Any()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun update(transform: (ServerUiState) -> ServerUiState) {
        _state.update(transform)
    }

    fun appendLog(tag: String, rawLine: String) {
        val cleaned = rawLine.replace("\r", "").trimEnd()
        if (cleaned.isBlank()) return
        val formatted = synchronized(logLock) {
            val alreadyStamped = cleaned.startsWith("[") && cleaned.length > 10 && cleaned[9] == ']'
            if (alreadyStamped) "[$tag] $cleaned"
            else "[${timeFormat.format(Date())}] [$tag] $cleaned"
        }
        _state.update { current ->
            val next = (current.logs + formatted).takeLast(MAX_LOG_LINES)
            current.copy(logs = next)
        }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
    }

    fun refreshDeviceInfo(context: Context) {
        val batteryIgnored = checkBatteryOptimizationIgnored(context)
        val prefs = AppPreferences(context)
        val savedPin = prefs.getPin()
        val savedMode = prefs.getTunnelMode()
        _state.update { current ->
            current.copy(
                isBatteryOptimizationIgnored = batteryIgnored,
                tunnelMode = if (current.isTunnelRunning) current.tunnelMode else savedMode,
                activePin = if (current.isServerRunning) current.activePin else savedPin
            )
        }
    }

    fun checkBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }
}
