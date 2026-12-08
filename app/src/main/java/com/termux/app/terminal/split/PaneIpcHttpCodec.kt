package com.termux.app.terminal.split

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit

internal class PaneIpcHttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray
) {
    fun bodyString(): String = String(body, StandardCharsets.UTF_8)
}

internal sealed class PaneIpcReadResult {
    data class Ok(val request: PaneIpcHttpRequest) : PaneIpcReadResult()
    data class Error(val status: Int, val message: String) : PaneIpcReadResult()
}

internal object PaneIpcHttpCodec {

    private const val MAX_HEADER_BYTES = 32 * 1024
    private const val MAX_BODY_BYTES = 4 * 1024 * 1024
    private const val MAX_TRAILER_LINES = 64
    private const val MAX_TRAILER_BYTES = 16 * 1024
    private const val READ_CHUNK_BYTES = 8 * 1024
    private const val MAX_SOCKET_SO_TIMEOUT_MS = 3_000L

    fun readHttpRequest(input: InputStream): PaneIpcHttpRequest? {
        return when (val res = readHttpRequestResult(input)) {
            is PaneIpcReadResult.Ok -> res.request
            is PaneIpcReadResult.Error -> null
        }
    }

    private fun ensureBudgetBeforeBlockingRead(input: InputStream, socket: Socket?, deadlineNs: Long) {
        val remainingNs = deadlineNs - System.nanoTime()
        if (remainingNs <= 0L) {
            throw SocketTimeoutException("Request deadline exceeded")
        }
        if (socket != null && input.available() == 0) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(remainingNs).coerceIn(1L, MAX_SOCKET_SO_TIMEOUT_MS)
            socket.soTimeout = remainingMs.toInt()
        }
    }

    private fun refreshReadBudget(socket: Socket?, deadlineNs: Long) {
        val remainingNs = deadlineNs - System.nanoTime()
        if (remainingNs <= 0L) {
            throw SocketTimeoutException("Request deadline exceeded")
        }
        if (socket != null) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(remainingNs).coerceIn(1L, MAX_SOCKET_SO_TIMEOUT_MS)
            socket.soTimeout = remainingMs.toInt()
        }
    }

    fun readHttpRequestResult(
        input: InputStream,
        output: OutputStream? = null,
        totalDeadlineMs: Long = 5_000L,
        socket: Socket? = null,
        headerValidator: ((Map<String, String>) -> PaneIpcReadResult.Error?)? = null
    ): PaneIpcReadResult {
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalDeadlineMs.coerceAtLeast(100L))
        return try {
            refreshReadBudget(socket, deadlineNs)
            var headerBuf = ByteArray(1024)
            var headerLen = 0
            var matched = 0
            while (headerLen < MAX_HEADER_BYTES) {
                ensureBudgetBeforeBlockingRead(input, socket, deadlineNs)
                val b = input.read()
                if (b == -1) return PaneIpcReadResult.Error(400, "Bad Request\n")
                if (headerLen == headerBuf.size) {
                    val newCap = minOf(MAX_HEADER_BYTES, headerBuf.size * 2)
                    headerBuf = headerBuf.copyOf(newCap)
                }
                headerBuf[headerLen++] = b.toByte()
                matched = when {
                    (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                    matched == 1 && b == '\n'.code -> 2
                    matched == 3 && b == '\n'.code -> 4
                    b == '\r'.code -> 1
                    else -> 0
                }
                if (matched == 4) break
            }
            if (matched != 4) return PaneIpcReadResult.Error(400, "Bad Request\n")

            val headerStr = String(headerBuf, 0, headerLen, StandardCharsets.ISO_8859_1)
            val lines = headerStr.split("\r\n")
            if (lines.isEmpty()) return PaneIpcReadResult.Error(400, "Bad Request\n")
            val requestLine = lines[0].split(' ')
            if (requestLine.size < 2) return PaneIpcReadResult.Error(400, "Bad Request\n")

            val method = requestLine[0]
            val rawTarget = requestLine[1]
            val qIdx = rawTarget.indexOf('?')
            val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
            val query = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

            val headers = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                        line.substring(colon + 1).trim()
                }
            }

            if (headerValidator != null) {
                val authErr = headerValidator(headers)
                if (authErr != null) return authErr
            }

            val transferEncoding = headers["transfer-encoding"]?.lowercase(Locale.ROOT).orEmpty()
            val isChunked = transferEncoding.split(',').any { it.trim() == "chunked" }
            val rawContentLength = headers["content-length"]?.trim()
            val contentLength: Int = if (isChunked) {
                0
            } else if (rawContentLength != null) {
                val parsed = rawContentLength.toLongOrNull()
                if (parsed == null || parsed < 0L) {
                    return PaneIpcReadResult.Error(400, "Invalid Content-Length\n")
                }
                if (parsed > MAX_BODY_BYTES.toLong()) {
                    return PaneIpcReadResult.Error(413, "Payload Too Large\n")
                }
                parsed.toInt()
            } else {
                0
            }

            if (headers["expect"]?.equals("100-continue", ignoreCase = true) == true && output != null) {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                output.flush()
            }

            val actualBody: ByteArray = if (isChunked) {
                when (val chunkRes = readChunkedBody(input, deadlineNs, socket)) {
                    is ChunkReadResult.Ok -> chunkRes.bytes
                    is ChunkReadResult.Err -> return chunkRes.error
                }
            } else if (contentLength == 0) {
                ByteArray(0)
            } else {
                val bodyBuf = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    refreshReadBudget(socket, deadlineNs)
                    val n = input.read(bodyBuf, offset, contentLength - offset)
                    if (n <= 0) {
                        return PaneIpcReadResult.Error(400, "Incomplete Request Body\n")
                    }
                    offset += n
                }
                bodyBuf
            }

            PaneIpcReadResult.Ok(PaneIpcHttpRequest(method, path, query, headers, actualBody))
        } catch (_: SocketTimeoutException) {
            PaneIpcReadResult.Error(408, "Request Timeout\n")
        }
    }

    private sealed class ChunkReadResult {
        data class Ok(val bytes: ByteArray) : ChunkReadResult()
        data class Err(val error: PaneIpcReadResult.Error) : ChunkReadResult()
    }

    private fun readLineCrlf(input: InputStream, deadlineNs: Long, socket: Socket?, maxLen: Int = 1024): String? {
        val sb = StringBuilder()
        var prevCr = false
        while (sb.length < maxLen) {
            ensureBudgetBeforeBlockingRead(input, socket, deadlineNs)
            val b = input.read()
            if (b == -1) return null
            if (prevCr && b == '\n'.code) {
                sb.setLength(sb.length - 1)
                return sb.toString()
            }
            prevCr = (b == '\r'.code)
            sb.append(b.toChar())
        }
        return null
    }

    private fun readChunkedBody(input: InputStream, deadlineNs: Long, socket: Socket?): ChunkReadResult {
        val out = ByteArrayOutputStream(256)
        val buf = ByteArray(READ_CHUNK_BYTES)
        while (true) {
            val sizeLine = readLineCrlf(input, deadlineNs, socket)
                ?: return ChunkReadResult.Err(PaneIpcReadResult.Error(400, "Malformed chunked body\n"))
            val sizeHex = sizeLine.substringBefore(';').trim()
            val chunkSize = sizeHex.toIntOrNull(16)
            if (chunkSize == null || chunkSize < 0) {
                return ChunkReadResult.Err(PaneIpcReadResult.Error(400, "Invalid chunk size\n"))
            }
            if (chunkSize == 0) {
                var trailerLines = 0
                var trailerBytes = 0
                while (true) {
                    val trailer = readLineCrlf(input, deadlineNs, socket)
                        ?: return ChunkReadResult.Err(PaneIpcReadResult.Error(400, "Malformed chunk trailers\n"))
                    if (trailer.isEmpty()) break
                    trailerLines++
                    trailerBytes += trailer.length + 2
                    if (trailerLines > MAX_TRAILER_LINES || trailerBytes > MAX_TRAILER_BYTES) {
                        return ChunkReadResult.Err(PaneIpcReadResult.Error(400, "Chunk trailers too large\n"))
                    }
                }
                return ChunkReadResult.Ok(out.toByteArray())
            }
            if (out.size().toLong() + chunkSize.toLong() > MAX_BODY_BYTES.toLong()) {
                return ChunkReadResult.Err(PaneIpcReadResult.Error(413, "Payload Too Large\n"))
            }
            var remaining = chunkSize
            while (remaining > 0) {
                ensureBudgetBeforeBlockingRead(input, socket, deadlineNs)
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) {
                    return ChunkReadResult.Err(PaneIpcReadResult.Error(400, "Incomplete chunked body\n"))
                }
                out.write(buf, 0, n)
                remaining -= n
            }
            ensureBudgetBeforeBlockingRead(input, socket, deadlineNs)
            val cr = input.read()
            ensureBudgetBeforeBlockingRead(input, socket, deadlineNs)
            val lf = input.read()
            if (cr != '\r'.code || lf != '\n'.code) {
                return ChunkReadResult.Err(PaneIpcReadResult.Error(400, "Malformed chunk terminator\n"))
            }
        }
    }

    fun writeResponse(
        output: OutputStream,
        status: Int,
        contentType: String,
        body: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            408 -> "Request Timeout"
            409 -> "Conflict"
            413 -> "Payload Too Large"
            500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            else -> "Error"
        }
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
        sb.append("Content-Type: ").append(contentType).append("\r\n")
        sb.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
        sb.append("Connection: close\r\n")
        for ((k, v) in extraHeaders) {
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        val headerBytes = sb.toString().toByteArray(StandardCharsets.ISO_8859_1)
        val combined = ByteArray(headerBytes.size + bodyBytes.size)
        System.arraycopy(headerBytes, 0, combined, 0, headerBytes.size)
        System.arraycopy(bodyBytes, 0, combined, headerBytes.size, bodyBytes.size)
        output.write(combined)
        output.flush()
    }

    fun parseQuery(rawQuery: String): Map<String, String> {
        if (rawQuery.isEmpty()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val k = decodeUrlComponent(if (eq >= 0) pair.substring(0, eq) else pair)
            val v = if (eq >= 0) decodeUrlComponent(pair.substring(eq + 1)) else ""
            map[k] = v
        }
        return map
    }

    private fun decodeUrlComponent(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (_: Throwable) {
        value
    }

    fun jsonString(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format(Locale.ROOT, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
