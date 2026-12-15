package com.woka.waserver.bridge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * HTTP Server internal ringan pada 127.0.0.1:3001 sebagai jembatan media native Android
 * tanpa FFmpeg/ImageMagick.
 *
 * Endpoint:
 * - GET  /native/health
 * - POST /native/resize-image?format=jpeg|png&maxWidth=240&maxHeight=320&quality=78
 */
class NativeMediaBridgeServer(
    private val port: Int = DEFAULT_PORT,
    private val onLog: (String) -> Unit = {}
) {
    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    fun isRunning(): Boolean = running.get()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val socket = ServerSocket(port, 16, InetAddress.getByName(BIND_HOST))
            serverSocket = socket
            val pool = Executors.newFixedThreadPool(4)
            workerPool = pool

            acceptThread = Thread({
                onLog("Native Media Bridge aktif di http://$BIND_HOST:$port")
                while (running.get() && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        client.soTimeout = 15_000
                        pool.execute { handleClient(client) }
                    } catch (e: Exception) {
                        if (running.get()) {
                            onLog("Media Bridge accept error: ${e.message}")
                        }
                    }
                }
            }, "NativeMediaBridge-Accept").apply {
                isDaemon = true
                start()
            }
        } catch (e: Exception) {
            running.set(false)
            onLog("Gagal memulai Native Media Bridge: ${e.message}")
            throw e
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        workerPool?.shutdownNow()
        workerPool = null
        acceptThread?.interrupt()
        acceptThread = null
        onLog("Native Media Bridge dihentikan.")
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            val input = BufferedInputStream(client.getInputStream(), 16 * 1024)
            val output = client.getOutputStream()

            val requestLine = readLineCrlf(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                sendJson(output, 400, "Bad Request", """{"ok":false,"error":"Malformed HTTP request"}""")
                return
            }

            val method = parts[0].uppercase(Locale.US)
            val rawTarget = parts[1]
            val qIdx = rawTarget.indexOf('?')
            val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
            val queryParams = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineCrlf(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase(Locale.US)
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            when {
                method == "GET" && path == "/native/health" -> {
                    sendJson(
                        output,
                        200,
                        "OK",
                        """{"ok":true,"service":"native-media-bridge","host":"$BIND_HOST","port":$port}"""
                    )
                }

                method == "POST" && path == "/native/resize-image" -> {
                    handleResizeImage(input, output, headers, queryParams)
                }

                else -> {
                    sendJson(output, 404, "Not Found", """{"ok":false,"error":"Endpoint tidak ditemukan"}""")
                }
            }
        }
    }

    private fun handleResizeImage(
        input: InputStream,
        output: OutputStream,
        headers: Map<String, String>,
        query: Map<String, String>
    ) {
        val bodyBytes = try {
            readRequestBody(input, headers)
        } catch (e: IllegalArgumentException) {
            sendJson(output, 413, "Payload Too Large", """{"ok":false,"error":"${escapeJson(e.message ?: "Payload terlalu besar")}"}""")
            return
        } catch (e: Exception) {
            sendJson(output, 400, "Bad Request", """{"ok":false,"error":"Gagal membaca body gambar: ${escapeJson(e.message ?: "error")}"}""")
            return
        }

        if (bodyBytes.isEmpty()) {
            sendJson(output, 400, "Bad Request", """{"ok":false,"error":"Body gambar kosong"}""")
            return
        }

        val reqFormat = (query["format"] ?: headers["x-output-format"] ?: "jpeg").lowercase(Locale.US)
        val usePng = reqFormat == "png" || headers["accept"]?.contains("image/png", ignoreCase = true) == true
        val maxWidth = (query["maxWidth"]?.toIntOrNull() ?: MAX_WIDTH).coerceIn(32, MAX_WIDTH)
        val maxHeight = (query["maxHeight"]?.toIntOrNull() ?: MAX_HEIGHT).coerceIn(32, MAX_HEIGHT)
        val quality = (query["quality"]?.toIntOrNull() ?: DEFAULT_JPEG_QUALITY).coerceIn(30, 95)

        val resizedResult = try {
            resizeBitmapBytes(bodyBytes, maxWidth, maxHeight, usePng, quality)
        } catch (e: Exception) {
            sendJson(
                output,
                422,
                "Unprocessable Entity",
                """{"ok":false,"error":"Gagal decode/resize gambar: ${escapeJson(e.message ?: "format tidak didukung")}"}"""
            )
            return
        }

        val contentType = if (usePng) "image/png" else "image/jpeg"
        sendBytes(output, 200, "OK", contentType, resizedResult)
    }

    private fun resizeBitmapBytes(
        rawBytes: ByteArray,
        maxWidth: Int,
        maxHeight: Int,
        usePng: Boolean,
        quality: Int
    ): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("Data bukan gambar valid")
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: throw IllegalArgumentException("BitmapFactory gagal mendekode gambar")

        var scaled: Bitmap? = null
        var flattened: Bitmap? = null
        try {
            val scale = min(
                1.0f,
                min(maxWidth.toFloat() / decoded.width.toFloat(), maxHeight.toFloat() / decoded.height.toFloat())
            )
            val targetW = max(1, (decoded.width * scale).roundToInt())
            val targetH = max(1, (decoded.height * scale).roundToInt())

            val working = if (targetW != decoded.width || targetH != decoded.height) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also { scaled = it }
            } else {
                decoded
            }

            val outputBitmap = if (!usePng && working.hasAlpha()) {
                // Pastikan stiker transparan tidak menjadi hitam saat dikonversi ke JPEG
                val bg = Bitmap.createBitmap(working.width, working.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bg)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(working, 0f, 0f, null)
                flattened = bg
                bg
            } else {
                working
            }

            val baos = ByteArrayOutputStream()
            val compressFormat = if (usePng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val ok = outputBitmap.compress(compressFormat, if (usePng) 100 else quality, baos)
            if (!ok) {
                throw IllegalStateException("Bitmap.compress gagal")
            }
            return baos.toByteArray()
        } finally {
            if (flattened != null && flattened !== scaled && flattened !== decoded) {
                flattened?.recycle()
            }
            if (scaled != null && scaled !== decoded) {
                scaled?.recycle()
            }
            decoded.recycle()
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return max(1, inSampleSize)
    }

    private fun readRequestBody(input: InputStream, headers: Map<String, String>): ByteArray {
        val transferEncoding = headers["transfer-encoding"]?.lowercase(Locale.US)
        if (transferEncoding != null && transferEncoding.contains("chunked")) {
            val baos = ByteArrayOutputStream()
            while (true) {
                val sizeLine = readLineCrlf(input) ?: break
                val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
                if (chunkSize <= 0) {
                    readLineCrlf(input) // trailing CRLF
                    break
                }
                if (baos.size() + chunkSize > MAX_PAYLOAD_BYTES) {
                    throw IllegalArgumentException("Ukuran gambar melebihi batas 15 MB")
                }
                val chunk = readExactBytes(input, chunkSize)
                baos.write(chunk)
                readLineCrlf(input) // CRLF after chunk
            }
            return baos.toByteArray()
        }

        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength <= 0) return ByteArray(0)
        if (contentLength > MAX_PAYLOAD_BYTES) {
            throw IllegalArgumentException("Ukuran gambar melebihi batas 15 MB")
        }
        return readExactBytes(input, contentLength)
    }

    private fun readExactBytes(input: InputStream, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == length) buffer else buffer.copyOf(offset)
    }

    private fun readLineCrlf(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val cur = input.read()
            if (cur == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (cur == '\n'.code) {
                val bytes = baos.toByteArray()
                val end = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, end, Charsets.UTF_8)
            }
            baos.write(cur)
            prev = cur
        }
    }

    private fun parseQuery(queryString: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (pair in queryString.split("&")) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            map[URLDecoder.decode(key, "UTF-8")] = URLDecoder.decode(value, "UTF-8")
        }
        return map
    }

    private fun sendJson(output: OutputStream, status: Int, reason: String, json: String) {
        sendBytes(output, status, reason, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
    }

    private fun sendBytes(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.US_ASCII))
        output.write(body)
        output.flush()
    }

    private fun escapeJson(value: String): String {
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
    }

    companion object {
        const val BIND_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 3001
        const val MAX_WIDTH = 240
        const val MAX_HEIGHT = 320
        const val DEFAULT_JPEG_QUALITY = 78
        const val MAX_PAYLOAD_BYTES = 15 * 1024 * 1024
    }
}
