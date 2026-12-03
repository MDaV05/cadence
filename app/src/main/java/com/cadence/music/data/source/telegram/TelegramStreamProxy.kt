package com.cadence.music.data.source.telegram

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

class TelegramStreamProxy internal constructor(
    private val manager: TelegramManager,
    private val serverSocketFactory: () -> ServerSocket = {
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    },
) {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            runCatching { Log.e(TAG, "Unhandled proxy coroutine error: ${throwable.message}", throwable) }
        }
    )
    private val isRunning = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null

    // Per-instance bearer token: the port is ephemeral per process start, so
    // rotation per start is automatic. Required on every /stream and /thumb
    // request — loopback is reachable by any app on the device.
    private val authToken: String = generateAuthToken()

    val port: Int
        get() = serverSocket?.localPort ?: 0

    @Synchronized
    fun start() {
        if (isRunning.getAndSet(true)) return

        try {
            val ss = serverSocketFactory()
            serverSocket = ss
            scope.launch {
                try {
                    while (isRunning.get() && !ss.isClosed) {
                        try {
                            val client = ss.accept()
                            scope.launch { handleClient(client) }
                        } catch (_: Exception) {
                            if (!isRunning.get() || ss.isClosed) break
                        }
                    }
                } finally {
                    if (serverSocket === ss) isRunning.set(false)
                }
            }
        } catch (e: Exception) {
            runCatching { Log.e(TAG, "Failed to start local Telegram stream proxy: ${e.message}", e) }
            runCatching { serverSocket?.close() }
            serverSocket = null
            isRunning.set(false)
        }
    }

    internal fun stop() {
        isRunning.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope.coroutineContext[Job]?.cancelChildren()
    }

    private fun buildUrl(endpoint: String, remoteFileId: String): String? {
        start()
        val activePort = port
        if (!isRunning.get() || activePort <= 0) return null
        return "http://127.0.0.1:$activePort/$endpoint?remoteId=" +
            URLEncoder.encode(remoteFileId, "UTF-8") +
            "&auth=" + authToken
    }

    fun streamUrl(remoteFileId: String): String? = buildUrl("stream", remoteFileId)

    fun thumbUrl(remoteFileId: String): String? = buildUrl("thumb", remoteFileId)

    private sealed interface RequestHead {
        data object Empty : RequestHead
        data object TooLarge : RequestHead
        data object Malformed : RequestHead
        data class Ok(val requestLine: String, val headers: List<String>) : RequestHead
    }

    private fun readRequestHead(input: InputStream): RequestHead {
        val lineBuf = ByteArrayOutputStream(256)
        var totalBytes = 0

        // Returns null on EOF with 0 bytes read, or throws HeaderLimitException on byte limit.
        fun nextLine(): String? {
            lineBuf.reset()
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (lineBuf.size() == 0) null else lineBuf.toString(Charsets.ISO_8859_1.name())
                }
                totalBytes++
                if (totalBytes > MAX_HEADER_BYTES) throw HeaderLimitException()
                if (b == '\n'.code) {
                    val bytes = lineBuf.toByteArray()
                    val len = if (bytes.isNotEmpty() && bytes[bytes.size - 1] == '\r'.code.toByte()) {
                        bytes.size - 1
                    } else {
                        bytes.size
                    }
                    return String(bytes, 0, len, Charsets.ISO_8859_1)
                }
                lineBuf.write(b)
            }
        }

        return try {
            val requestLine = nextLine() ?: return RequestHead.Empty
            if (requestLine.isBlank()) return RequestHead.Malformed
            val headers = mutableListOf<String>()
            while (true) {
                val line = nextLine() ?: break
                if (line.isEmpty()) break
                if (headers.size >= MAX_HEADER_LINES) return RequestHead.TooLarge
                headers.add(line)
            }
            RequestHead.Ok(requestLine, headers)
        } catch (_: HeaderLimitException) {
            RequestHead.TooLarge
        }
    }

    private class HeaderLimitException : Exception()

    private suspend fun handleClient(socket: Socket) {
        val reg = currentCoroutineContext()[Job]?.invokeOnCompletion {
            runCatching { socket.close() }
        }
        try {
            socket.use { s ->
                s.soTimeout = 30_000
                val input = BufferedInputStream(s.getInputStream(), 2048)
                val output = s.getOutputStream()

                when (val head = readRequestHead(input)) {
                    RequestHead.Empty -> return
                    RequestHead.TooLarge, RequestHead.Malformed -> {
                        sendStatus(output, "400 Bad Request")
                        return
                    }
                    is RequestHead.Ok -> {
                        val parts = head.requestLine.split(' ')
                        if (parts.size < 2) {
                            sendStatus(output, "400 Bad Request")
                            return
                        }
                        val method = parts[0]
                        val path = parts[1]
                        val route = path.substringBefore('?')

                        if (!method.equals("GET", ignoreCase = true) && !method.equals("HEAD", ignoreCase = true)) {
                            sendStatus(output, "405 Method Not Allowed")
                            return
                        }

                        when (route) {
                            "/stream" -> {
                                // Missing/wrong token → 404, same as unknown path (no oracle).
                                if (!authOk(path)) { sendStatus(output, "404 Not Found"); return }
                                handleStreamRequest(s, input, method, path, head.headers, output)
                            }
                            "/thumb" -> {
                                if (!authOk(path)) { sendStatus(output, "404 Not Found"); return }
                                handleThumbRequest(path, output)
                            }
                            else -> sendStatus(output, "404 Not Found")
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Socket timeouts, malformed URLs, or closed client pipes must not crash the process.
        } finally {
            reg?.dispose()
        }
    }

    private fun resolveKnownTotalSize(file: TdApi.File): Long? {
        if (file.size > 0L) return file.size
        if (file.expectedSize > 0L) return file.expectedSize
        val path = file.local?.path.orEmpty()
        if (file.local?.isDownloadingCompleted == true && path.isNotEmpty()) {
            val f = File(path)
            if (f.exists()) return f.length()
        }
        return null
    }

    private suspend fun handleStreamRequest(
        socket: Socket,
        input: InputStream,
        method: String,
        path: String,
        headers: List<String>,
        output: OutputStream,
    ) {
        val remoteId = parseQueryParam(path, "remoteId")
        if (remoteId.isNullOrEmpty()) {
            sendStatus(output, "400 Bad Request")
            return
        }
        try {
            var file = manager.getRemoteFile(remoteId)
            val fileId = file.id

            var totalSize = resolveKnownTotalSize(file)
            if (totalSize == null) {
                // Wait briefly for TDLib to fetch metadata
                file = manager.downloadFile(fileId, priority = 32, offset = 0, limit = 1, synchronous = true)
                totalSize = resolveKnownTotalSize(file)
            }

            val rangeStart: Long
            val rangeEnd: Long? // null when totalSize is genuinely unknown (stream until TDLib EOF)
            val isRange: Boolean

            if (totalSize != null) {
                when (val parsedRange = parseByteRange(headers, totalSize)) {
                    ByteRangeResult.None -> {
                        rangeStart = 0L
                        rangeEnd = totalSize - 1
                        isRange = false
                    }
                    ByteRangeResult.Unsatisfiable -> {
                        sendStatus(output, "416 Range Not Satisfiable", "Content-Range: bytes */$totalSize\r\n")
                        return
                    }
                    is ByteRangeResult.Satisfiable -> {
                        rangeStart = parsedRange.start
                        rangeEnd = parsedRange.end
                        isRange = true
                    }
                }
            } else {
                val hasSuffix = headers.firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim()
                    ?.let { it.startsWith("bytes=", ignoreCase = true) && it.substringAfter("=").trim().startsWith("-") } == true
                if (hasSuffix) {
                    sendStatus(output, "416 Range Not Satisfiable", "Content-Range: bytes */*\r\n")
                    return
                }
                rangeStart = 0L
                rangeEnd = null
                isRange = false
            }

            // Request TDLib to start downloading from rangeStart
            manager.downloadFile(fileId, priority = 32, offset = rangeStart, limit = 0, synchronous = false)

            val contentLength = if (rangeEnd != null) rangeEnd - rangeStart + 1 else null
            val statusLine = if (isRange) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n"
            val responseHeaders = buildString {
                append(statusLine)
                append("Content-Type: audio/mpeg\r\n")
                if (totalSize != null) append("Accept-Ranges: bytes\r\n")
                if (contentLength != null) append("Content-Length: $contentLength\r\n")
                if (isRange && rangeEnd != null && totalSize != null) {
                    append("Content-Range: bytes $rangeStart-$rangeEnd/$totalSize\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            output.write(responseHeaders.toByteArray(Charsets.ISO_8859_1))
            output.flush()

            if (method.equals("HEAD", ignoreCase = true)) return

            // Stream audio bytes progressively as TDLib downloads them
            var position = rangeStart
            val buffer = ByteArray(64 * 1024)
            var deadline = System.currentTimeMillis() + STALL_TIMEOUT_MS
            val ctx = currentCoroutineContext()

            while (ctx.isActive && isRunning.get() && !socket.isClosed && (rangeEnd == null || position <= rangeEnd)) {
                val currentFile = manager.getFile(fileId)
                val localPath = currentFile.local?.path.orEmpty()
                val downloadedPrefix = manager.getDownloadedPrefix(fileId, position)

                if (downloadedPrefix > 0 && localPath.isNotEmpty()) {
                    val maxAllowed = if (rangeEnd != null) minOf(downloadedPrefix, rangeEnd - position + 1) else downloadedPrefix
                    val written = streamAvailableChunk(localPath, position, maxAllowed, buffer, output, socket)
                    if (written > 0) {
                        position += written
                        deadline = System.currentTimeMillis() + STALL_TIMEOUT_MS
                        continue
                    }
                }

                if (currentFile.local?.isDownloadingCompleted == true && localPath.isNotEmpty()) {
                    val remaining = if (rangeEnd != null) rangeEnd - position + 1 else Long.MAX_VALUE
                    val written = streamAvailableChunk(localPath, position, remaining, buffer, output, socket)
                    if (written > 0) {
                        position += written
                        deadline = System.currentTimeMillis() + STALL_TIMEOUT_MS
                        continue
                    }
                    break
                }

                if (System.currentTimeMillis() > deadline) {
                    runCatching { Log.w(TAG, "Streaming timed out waiting for TDLib chunk at offset $position") }
                    break
                }
                if (!waitForPollOrDisconnect(socket, input, POLL_INTERVAL_MS)) {
                    break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Socket closed by ExoPlayer or client skipped — expected
        }
    }

    private suspend fun streamAvailableChunk(
        localPath: String,
        startPos: Long,
        maxBytes: Long,
        buffer: ByteArray,
        output: OutputStream,
        socket: Socket,
    ): Long {
        if (maxBytes <= 0L) return 0L
        var written = 0L
        val ctx = currentCoroutineContext()
        RandomAccessFile(localPath, "r").use { raf ->
            raf.seek(startPos)
            while (written < maxBytes && ctx.isActive && isRunning.get() && !socket.isClosed) {
                val toRead = minOf(buffer.size.toLong(), maxBytes - written).toInt()
                val n = raf.read(buffer, 0, toRead)
                if (n <= 0) break
                output.write(buffer, 0, n)
                output.flush()
                written += n
            }
        }
        return written
    }

    private suspend fun waitForPollOrDisconnect(socket: Socket, input: InputStream, intervalMs: Int): Boolean {
        if (!currentCoroutineContext().isActive || !isRunning.get() || socket.isClosed) return false
        return try {
            socket.soTimeout = intervalMs
            val b = input.read()
            if (b == -1) {
                false
            } else {
                delay(intervalMs.toLong())
                true
            }
        } catch (_: SocketTimeoutException) {
            true
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun handleThumbRequest(path: String, output: OutputStream) {
        val remoteId = parseQueryParam(path, "remoteId")
        val fileIdStr = parseQueryParam(path, "fileId")
        val localPath: String? = when {
            remoteId != null -> runCatching { manager.downloadThumbnail(remoteId) }.getOrNull()
            fileIdStr != null -> {
                val fileId = fileIdStr.toIntOrNull() ?: return sendStatus(output, "404 Not Found")
                runCatching {
                    val file = manager.getFile(fileId)
                    if (file.local?.isDownloadingCompleted == true && File(file.local.path).exists()) {
                        file.local.path
                    } else {
                        val dl = manager.downloadFile(fileId, priority = 32, synchronous = true)
                        dl.local?.path?.takeIf { File(it).exists() }
                    }
                }.getOrNull()
            }
            else -> null
        }

        val thumbFile = localPath?.let(::File)?.takeIf { it.exists() }
        if (thumbFile != null) {
            val mime = if (thumbFile.name.endsWith(".png", ignoreCase = true)) "image/png" else "image/jpeg"
            val header = "HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nContent-Length: ${thumbFile.length()}\r\nConnection: close\r\n\r\n"
            output.write(header.toByteArray(Charsets.ISO_8859_1))
            thumbFile.inputStream().use { it.copyTo(output) }
            output.flush()
        } else {
            sendStatus(output, "404 Not Found")
        }
    }

    private fun sendStatus(output: OutputStream, status: String, extraHeaders: String = "") {
        val resp = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append(extraHeaders)
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(resp.toByteArray(Charsets.ISO_8859_1))
        output.flush()
    }

    private fun authOk(path: String): Boolean =
        authMatches(parseQueryParam(path, "auth"), authToken)

    private fun parseQueryParam(url: String, name: String): String? {
        val query = url.substringAfter("?", "").substringBefore("#")
        if (query.isEmpty()) return null
        for (pair in query.split("&")) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq) == name) {
                return runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull()
            }
        }
        return null
    }

    companion object {
        private const val TAG = "TelegramStreamProxy"
        internal const val MAX_HEADER_LINES = 64
        internal const val MAX_HEADER_BYTES = 8 * 1024
        private const val POLL_INTERVAL_MS = 60
        private const val STALL_TIMEOUT_MS = 120_000L

        @Volatile private var instance: TelegramStreamProxy? = null

        internal sealed interface ByteRangeResult {
            data object None : ByteRangeResult
            data object Unsatisfiable : ByteRangeResult
            data class Satisfiable(val start: Long, val end: Long) : ByteRangeResult
        }

        internal fun parseByteRange(headers: List<String>, totalSize: Long): ByteRangeResult {
            val rangeHeader = headers.firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                ?.substringAfter(":")
                ?.trim()
                ?: return ByteRangeResult.None
            if (!rangeHeader.startsWith("bytes=", ignoreCase = true)) return ByteRangeResult.None
            val rawSpec = rangeHeader.substringAfter("=").trim()
            if (rawSpec.isEmpty() || rawSpec.contains(',')) return ByteRangeResult.None
            val dash = rawSpec.indexOf('-')
            if (dash == -1 || rawSpec.indexOf('-', dash + 1) != -1) return ByteRangeResult.None

            val startPart = rawSpec.substring(0, dash).trim()
            val endPart = rawSpec.substring(dash + 1).trim()
            if (startPart.isEmpty() && endPart.isEmpty()) return ByteRangeResult.None

            if (startPart.isEmpty()) {
                if (!endPart.all { it.isDigit() }) return ByteRangeResult.None
                val suffix = endPart.toLongOrNull() ?: Long.MAX_VALUE
                if (suffix <= 0L || totalSize <= 0L) return ByteRangeResult.Unsatisfiable
                val start = if (suffix >= totalSize) 0L else totalSize - suffix
                return ByteRangeResult.Satisfiable(start, totalSize - 1)
            }

            if (!startPart.all { it.isDigit() }) return ByteRangeResult.None
            val start = startPart.toLongOrNull() ?: return ByteRangeResult.Unsatisfiable

            if (endPart.isEmpty()) {
                if (totalSize <= 0L || start >= totalSize) return ByteRangeResult.Unsatisfiable
                return ByteRangeResult.Satisfiable(start, totalSize - 1)
            }

            if (!endPart.all { it.isDigit() }) return ByteRangeResult.None
            val end = endPart.toLongOrNull() ?: Long.MAX_VALUE
            if (totalSize <= 0L || start >= totalSize || start > end) return ByteRangeResult.Unsatisfiable
            return ByteRangeResult.Satisfiable(start, minOf(end, totalSize - 1))
        }

        fun generateAuthToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        // Pure token compare for tests; constant-time, false on missing.
        internal fun authMatches(supplied: String?, expected: String): Boolean {
            if (supplied == null) return false
            return MessageDigest.isEqual(
                supplied.toByteArray(Charsets.UTF_8),
                expected.toByteArray(Charsets.UTF_8),
            )
        }

        fun get(context: Context): TelegramStreamProxy =
            instance ?: synchronized(this) {
                instance ?: TelegramStreamProxy(TelegramManager.get(context)).also {
                    instance = it
                    it.start()
                }
            }
    }
}
