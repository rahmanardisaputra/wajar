package com.woka.waserver.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class WaStatusSnapshot(
    val status: String,
    val userLabel: String?,
    val pairingCode: String?,
    val activeCallsCount: Int,
    val lastError: String?
)

data class PairingCodeResult(
    val pairingCode: String,
    val rawCode: String,
    val phoneNumber: String
)

object LocalBridgeClient {
    private const val BASE_URL = "http://127.0.0.1:3000"

    suspend fun fetchWaStatus(pin: String): Result<WaStatusSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            val (code, body) = executeRequest("GET", "/api/wa-status", pin, null, timeoutMs = 4_000)
            val json = JSONObject(body)
            if (code !in 200..299 || !json.optBoolean("ok", false)) {
                error(json.optString("error", "HTTP $code"))
            }
            val userObj = json.optJSONObject("user")
            val userLabel = if (userObj != null) {
                val name = userObj.optString("name", "").trim()
                val phone = userObj.optString("id", "").substringBefore('@').substringBefore(':')
                when {
                    name.isNotEmpty() && phone.isNotEmpty() && name != phone -> "$name ($phone)"
                    name.isNotEmpty() -> name
                    phone.isNotEmpty() -> phone
                    else -> null
                }
            } else {
                null
            }
            val calls = json.optJSONArray("activeCalls")
            WaStatusSnapshot(
                status = json.optString("status", "disconnected"),
                userLabel = userLabel,
                pairingCode = json.optString("pairingCode", "").ifBlank { null },
                activeCallsCount = calls?.length() ?: 0,
                lastError = json.optString("lastError", "").ifBlank { null }
            )
        }
    }

    suspend fun requestPairingCode(pin: String, phoneNumber: String): Result<PairingCodeResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().put("phoneNumber", phoneNumber).toString()
                val (code, body) = executeRequest("POST", "/api/pair", pin, payload, timeoutMs = 35_000)
                val json = JSONObject(body)
                if (code !in 200..299 || !json.optBoolean("ok", false)) {
                    error(json.optString("error", "Gagal meminta pairing code (HTTP $code)"))
                }
                PairingCodeResult(
                    pairingCode = json.optString("pairingCode", ""),
                    rawCode = json.optString("rawCode", ""),
                    phoneNumber = json.optString("phoneNumber", phoneNumber)
                )
            }
        }

    suspend fun logoutSession(pin: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val (code, body) = executeRequest("POST", "/api/logout", pin, "{}", timeoutMs = 15_000)
            val json = JSONObject(body)
            if (code !in 200..299 || !json.optBoolean("ok", false)) {
                error(json.optString("error", "Gagal memutus sesi (HTTP $code)"))
            }
            json.optString("message", "Sesi WhatsApp berhasil diputus.")
        }
    }

    private fun executeRequest(
        method: String,
        path: String,
        pin: String,
        jsonBody: String?,
        timeoutMs: Int
    ): Pair<Int, String> {
        val conn = (URL("$BASE_URL$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = timeoutMs
            useCaches = false
            setRequestProperty("x-nokia-pin", pin)
            setRequestProperty("Accept", "application/json")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        return try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val statusCode = conn.responseCode
            val stream = if (statusCode in 200..399) conn.inputStream else conn.errorStream
            val text = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                """{"ok":false,"error":"Empty response (HTTP $statusCode)"}"""
            }
            statusCode to text
        } finally {
            conn.disconnect()
        }
    }
}
