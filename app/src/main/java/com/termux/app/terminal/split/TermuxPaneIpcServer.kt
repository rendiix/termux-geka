package com.termux.app.terminal.split

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local loopback HTTP/1.1 IPC server inside TermuxService allowing sessions/panes
 * (and AI CLI agents like `agy`) to list, target, drive live commands, read output,
 * and control split layouts across Termux sessions securely using a per-run secret token.
 */
class TermuxPaneIpcServer @JvmOverloads constructor(
    private val prefixDir: File,
    private val bridge: PaneIpcBridge,
    private val procDir: File = File("/proc")
) {

    enum class ShellFlavor {
        POSIX,
        FISH
    }

    interface PaneIpcBridge {
        data class SessionInfo @JvmOverloads constructor(
            val index: Int,
            val paneNumber: Int,
            val isActive: Boolean,
            val handle: String,
            val pid: Int,
            val isRunning: Boolean,
            val name: String,
            val title: String,
            val mode: String = "shell",
            val inputEnabled: Boolean = true,
            val slot: Int = paneNumber
        )

        data class CreateOrEnsureRequest @JvmOverloads constructor(
            val name: String? = null,
            val mode: String = "shell",
            val splitPreset: SplitLayoutPreset? = null,
            val autoSplit: Boolean = false,
            val slotIndex: Int? = null,
            val focus: Boolean = true,
            val inputEnabled: Boolean = true,
            val title: String? = null,
            val remainOnExit: Boolean = false,
            val execCommand: String? = null
        )

        fun listSessions(): List<SessionInfo>
        fun sendText(handle: String, text: String): Boolean
        fun readTranscript(handle: String, lines: Int, joined: Boolean): String?
        fun readTranscriptTail(handle: String, lines: Int, joined: Boolean): String? =
            readTranscript(handle, lines, joined)
        fun getSnapshotVersion(handle: String): Long = 0L
        fun isSessionRunning(handle: String): Boolean = true
        fun applySplitOptions(
            preset: SplitLayoutPreset?,
            autoSplit: Boolean,
            targetHandle: String?,
            slotIndex: Int?,
            focus: Boolean
        ): SplitLayoutPreset? = null
        fun focusTarget(handle: String): Boolean
        fun createSession(request: CreateOrEnsureRequest): SessionInfo? = null
        fun ensureSession(request: CreateOrEnsureRequest): SessionInfo? =
            createSession(request)
        fun getLastCreateFailureReason(): String? = null
        fun writeDirect(
            handle: String,
            data: ByteArray,
            clear: Boolean,
            title: String?,
            scrollMode: String
        ): Boolean = false
        fun closeSessions(handles: List<String>): Int = 0
    }

    private val running = AtomicBoolean(false)
    private val token: String = generateToken()
    private val tokenBytes: ByteArray = token.toByteArray(StandardCharsets.UTF_8)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    @Volatile
    private var workerPool: ExecutorService? = null

    @Volatile
    private var runPool: ExecutorService? = null

    private var lastInstalledPrefixPath: String? = null
    private var lastInstalledPort: Int = -1
    private var lastInstalledToken: String? = null

    val port: Int
        get() = serverSocket?.localPort ?: -1

    fun getToken(): String = token

    @Synchronized
    fun start(): Boolean {
        if (running.get()) return true
        return try {
            val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            val pool = ThreadPoolExecutor(
                2,
                16,
                30L,
                TimeUnit.SECONDS,
                SynchronousQueue()
            ) { r ->
                Thread(r, "TermuxPaneIpcWorker").apply { isDaemon = true }
            }.apply {
                allowCoreThreadTimeOut(true)
            }
            workerPool = pool

            val blockingRunPool = ThreadPoolExecutor(
                0,
                4,
                30L,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(16)
            ) { r ->
                Thread(r, "TermuxPaneIpcRunner").apply { isDaemon = true }
            }.apply {
                allowCoreThreadTimeOut(true)
            }
            runPool = blockingRunPool
            running.set(true)

            ensureFilesInstalled(prefixDir)

            val thread = Thread({ acceptLoop(socket, pool) }, "TermuxPaneIpc").apply {
                isDaemon = true
            }
            acceptThread = thread
            thread.start()
            true
        } catch (_: Throwable) {
            running.set(false)
            try {
                serverSocket?.close()
            } catch (_: Throwable) {
            }
            serverSocket = null
            workerPool?.shutdownNow()
            workerPool = null
            runPool?.shutdownNow()
            runPool = null
            false
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        lastInstalledPrefixPath = null
        lastInstalledPort = -1
        lastInstalledToken = null
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        workerPool?.shutdownNow()
        workerPool = null
        runPool?.shutdownNow()
        runPool = null
        acceptThread = null
        try {
            File(prefixDir, "var/run/termux-pane.env").delete()
        } catch (_: Throwable) {
        }
    }

    @Synchronized
    fun ensureFilesInstalled(targetPrefixDir: File = prefixDir) {
        val currentPort = port
        val prefixPath = targetPrefixDir.absolutePath
        if (currentPort > 0
            && prefixPath == lastInstalledPrefixPath
            && currentPort == lastInstalledPort
            && token == lastInstalledToken
            && File(targetPrefixDir, "var/run/termux-pane.env").isFile
            && File(targetPrefixDir, "bin/termux-pane").isFile
        ) {
            return
        }
        if (currentPort > 0) {
            PaneIpcCliInstaller.writeEnvFile(targetPrefixDir, currentPort, token)
        }
        PaneIpcCliInstaller.writeCliScriptIfReady(targetPrefixDir)
        if (currentPort > 0
            && File(targetPrefixDir, "var/run/termux-pane.env").isFile
            && File(targetPrefixDir, "bin/termux-pane").isFile
        ) {
            lastInstalledPrefixPath = prefixPath
            lastInstalledPort = currentPort
            lastInstalledToken = token
        }
    }

    private fun acceptLoop(socket: ServerSocket, pool: ExecutorService) {
        while (running.get() && !socket.isClosed) {
            try {
                val client = socket.accept()
                if (!running.get()) {
                    client.close()
                    break
                }
                try {
                    client.tcpNoDelay = true
                } catch (_: Throwable) {
                }
                try {
                    pool.execute { handleClient(client) }
                } catch (_: RejectedExecutionException) {
                    try {
                        PaneIpcHttpCodec.writeResponse(
                            client.getOutputStream(),
                            503,
                            "text/plain; charset=utf-8",
                            "Service Unavailable\n"
                        )
                    } catch (_: Throwable) {
                    } finally {
                        try {
                            client.close()
                        } catch (_: Throwable) {
                        }
                    }
                }
            } catch (_: IOException) {
                if (!running.get() || socket.isClosed) break
            } catch (_: Throwable) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClient(client: Socket) {
        var responseWritten = false
        var handoffToRunPool = false
        try {
            client.soTimeout = 3000
            val input = BufferedInputStream(client.getInputStream(), 8192)
            val output = client.getOutputStream()

            val requestResult = PaneIpcHttpCodec.readHttpRequestResult(
                input = input,
                output = output,
                totalDeadlineMs = 5_000L,
                socket = client
            ) { headers ->
                val providedToken = headers["x-termux-pane-token"]
                if (providedToken == null ||
                    !MessageDigest.isEqual(providedToken.toByteArray(StandardCharsets.UTF_8), tokenBytes)
                ) {
                    PaneIpcReadResult.Error(401, "Unauthorized\n")
                } else {
                    null
                }
            }
            val request = when (requestResult) {
                is PaneIpcReadResult.Ok -> requestResult.request
                is PaneIpcReadResult.Error -> {
                    responseWritten = true
                    PaneIpcHttpCodec.writeResponse(
                        output,
                        requestResult.status,
                        "text/plain; charset=utf-8",
                        requestResult.message
                    )
                    return
                }
            }

            if (request.method.equals("POST", ignoreCase = true) && request.path == "/v1/run") {
                val runner = runPool
                if (runner != null) {
                    try {
                        handoffToRunPool = true
                        runner.execute {
                            try {
                                handleRun(request.query, request.bodyString(), output)
                            } catch (_: Exception) {
                                try {
                                    PaneIpcHttpCodec.writeResponse(
                                        output,
                                        500,
                                        "text/plain; charset=utf-8",
                                        "Internal Server Error\n"
                                    )
                                } catch (_: Exception) {
                                }
                            } finally {
                                try {
                                    client.close()
                                } catch (_: Throwable) {
                                }
                            }
                        }
                        return
                    } catch (_: RejectedExecutionException) {
                        handoffToRunPool = false
                        responseWritten = true
                        PaneIpcHttpCodec.writeResponse(output, 503, "text/plain; charset=utf-8", "Server busy\n")
                        return
                    }
                }
            }

            responseWritten = true
            dispatch(request, output)
        } catch (_: Exception) {
            if (!responseWritten) {
                try {
                    PaneIpcHttpCodec.writeResponse(client.getOutputStream(), 500, "text/plain; charset=utf-8", "Internal Server Error\n")
                } catch (_: Exception) {
                }
            }
        } finally {
            if (!handoffToRunPool) {
                try {
                    client.close()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun dispatch(request: PaneIpcHttpRequest, output: OutputStream) {
        val path = request.path
        val query = request.query
        val method = request.method.uppercase(Locale.ROOT)

        when {
            method == "GET" && path == "/v1/list" -> handleList(query, output)
            method == "POST" && path == "/v1/send" -> handleSend(query, request.bodyString(), output)
            method == "GET" && path == "/v1/read" -> handleRead(query, output)
            method == "POST" && path == "/v1/split" -> handleSplit(query, output)
            method == "POST" && path == "/v1/focus" -> handleFocus(query, output)
            method == "POST" && path == "/v1/new" -> handleNew(query, request.bodyString(), output)
            method == "POST" && path == "/v1/ensure" -> handleEnsure(query, request.bodyString(), output)
            method == "POST" && path == "/v1/write" -> handleWrite(query, request.body, output)
            method == "POST" && path == "/v1/stream" -> handleWrite(query, request.body, output)
            method == "POST" && path == "/v1/close" -> handleClose(query, output)
            method == "POST" && path == "/v1/run" -> handleRun(query, request.bodyString(), output)
            else -> PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Not Found: $method $path\n")
        }
    }

    private fun handleList(query: Map<String, String>, output: OutputStream) {
        val sessions = bridge.listSessions()
        if (query["format"] == "json") {
            val sb = StringBuilder(sessions.size * 224 + 16).append("[\n")
            sessions.forEachIndexed { idx, s ->
                sb.append("  {\n")
                sb.append("    \"index\": ").append(s.index).append(",\n")
                sb.append("    \"pane\": ").append(if (s.paneNumber > 0) "\"P${s.paneNumber}\"" else "null").append(",\n")
                sb.append("    \"paneNumber\": ").append(s.paneNumber).append(",\n")
                sb.append("    \"slot\": ").append(if (s.slot > 0) s.slot else "null").append(",\n")
                sb.append("    \"active\": ").append(s.isActive).append(",\n")
                sb.append("    \"handle\": ").append(PaneIpcHttpCodec.jsonString(s.handle)).append(",\n")
                sb.append("    \"pid\": ").append(s.pid).append(",\n")
                sb.append("    \"running\": ").append(s.isRunning).append(",\n")
                sb.append("    \"mode\": ").append(PaneIpcHttpCodec.jsonString(s.mode)).append(",\n")
                sb.append("    \"inputEnabled\": ").append(s.inputEnabled).append(",\n")
                sb.append("    \"name\": ").append(PaneIpcHttpCodec.jsonString(s.name)).append(",\n")
                sb.append("    \"title\": ").append(PaneIpcHttpCodec.jsonString(s.title)).append("\n")
                sb.append("  }")
                if (idx < sessions.lastIndex) sb.append(',')
                sb.append('\n')
            }
            sb.append("]\n")
            PaneIpcHttpCodec.writeResponse(output, 200, "application/json; charset=utf-8", sb.toString())
            return
        }

        val sb = StringBuilder(sessions.size * 64 + 48)
        sb.append("PANE\tIDX\tPID\tSTATUS\tNAME\tTITLE\tHANDLE\n")
        for (s in sessions) {
            val paneLabel = when {
                s.paneNumber > 0 && s.isActive -> "P${s.paneNumber}*"
                s.paneNumber > 0 -> "P${s.paneNumber}"
                s.isActive -> "ACTIVE*"
                else -> "-"
            }
            val status = if (s.isRunning) "RUN" else "EXIT"
            sb.append(paneLabel).append('\t')
                .append(s.index).append('\t')
                .append(s.pid).append('\t')
                .append(status).append('\t')
                .append(sanitizeTsvCell(s.name).ifEmpty { "-" }).append('\t')
                .append(sanitizeTsvCell(s.title).ifEmpty { "-" }).append('\t')
                .append(s.handle).append('\n')
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", sb.toString())
    }

    private fun handleSend(query: Map<String, String>, body: String, output: OutputStream) {
        val sessions = bridge.listSessions()
        val target = resolveTarget(sessions, query["target"])
        if (target == null) {
            PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Target session not found\n")
            return
        }

        val ctrlParam = query["ctrl"]?.trim()?.lowercase(Locale.ROOT)
        val payload = if (!ctrlParam.isNullOrEmpty()) {
            if (ctrlParam.length != 1 || ctrlParam[0] !in 'a'..'z') {
                PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid ctrl key: $ctrlParam\n")
                return
            }
            val ch = ctrlParam[0]
            ((ch.code - 'a'.code) + 1).toChar().toString()
        } else {
            val appendEnter = query["enter"] != "0"
            if (appendEnter && !body.endsWith("\r") && !body.endsWith("\n")) {
                "$body\r"
            } else {
                body
            }
        }

        val ok = bridge.sendText(target.handle, payload)
        if (!ok) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Target session unavailable or exited\n")
            return
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "ok\n")
    }

    private fun handleRead(query: Map<String, String>, output: OutputStream) {
        val sessions = bridge.listSessions()
        val target = resolveTarget(sessions, query["target"])
        if (target == null) {
            PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Target session not found\n")
            return
        }

        val lines = (query["lines"]?.toIntOrNull() ?: 50).coerceIn(1, 5000)
        val joined = query["joined"] != "0"
        val transcript = bridge.readTranscriptTail(target.handle, lines, joined)
        if (transcript == null) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Transcript unavailable\n")
            return
        }
        val tail = tailLines(transcript, lines)
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", if (tail.isEmpty() || tail.endsWith("\n")) tail else "$tail\n")
    }

    private fun handleSplit(query: Map<String, String>, output: OutputStream) {
        val rawPreset = query["preset"]?.trim()
        val autoSplit = rawPreset.equals("auto", ignoreCase = true)
        val preset = if (autoSplit) {
            null
        } else {
            parsePreset(rawPreset) ?: run {
                PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid preset\n")
                return
            }
        }
        val sessions = bridge.listSessions()
        val rawTarget = query["target"]?.trim()
        val target = resolveTarget(sessions, if (rawTarget.isNullOrEmpty()) "active" else rawTarget)
        if (!rawTarget.isNullOrEmpty() && target == null) {
            PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Target session not found\n")
            return
        }
        val focus = parseOptionalBoolean(query["focus"], defaultValue = true) ?: run {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid focus value\n")
            return
        }
        val rawSlot = query["slot"]?.trim()
        val slotIndex: Int? = when {
            rawSlot.isNullOrEmpty() || rawSlot.equals("auto", ignoreCase = true) -> {
                if (autoSplit || rawSlot.equals("auto", ignoreCase = true) || !focus) null else 0
            }
            else -> {
                val parsed = rawSlot.toIntOrNull()
                if (parsed == null || parsed !in 1..4) {
                    PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid slot: $rawSlot\n")
                    return
                }
                (parsed - 1).coerceIn(0, (preset?.slotCount ?: 4) - 1)
            }
        }
        val applied = bridge.applySplitOptions(preset, autoSplit, target?.handle, slotIndex, focus)
        if (applied == null) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Failed to apply split layout\n")
            return
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "${applied.id}\n")
    }

    private fun handleFocus(query: Map<String, String>, output: OutputStream) {
        val sessions = bridge.listSessions()
        val target = resolveTarget(sessions, query["target"])
        if (target == null) {
            PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Target session not found\n")
            return
        }
        val ok = bridge.focusTarget(target.handle)
        if (!ok) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Cannot focus session\n")
            return
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "ok\n")
    }

    private fun handleNew(query: Map<String, String>, body: String, output: OutputStream) {
        val req = parseCreateOrEnsureRequest(query, body, requireName = false, output = output) ?: return
        val created = bridge.createSession(req)
        if (created == null) {
            val reason = bridge.getLastCreateFailureReason() ?: "Failed to create session (limit reached or activity inactive)"
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "$reason\n")
            return
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "${created.index}\t${created.handle}\n")
    }

    private fun handleEnsure(query: Map<String, String>, body: String, output: OutputStream) {
        val req = parseCreateOrEnsureRequest(query, body, requireName = true, output = output) ?: return
        val ensured = bridge.ensureSession(req)
        if (ensured == null) {
            val reason = bridge.getLastCreateFailureReason() ?: "Failed to ensure session (limit reached or activity inactive)"
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "$reason\n")
            return
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "${ensured.index}\t${ensured.handle}\n")
    }

    private fun parseCreateOrEnsureRequest(
        query: Map<String, String>,
        body: String,
        requireName: Boolean,
        output: OutputStream
    ): PaneIpcBridge.CreateOrEnsureRequest? {
        val name = query["name"]?.trim()?.takeIf { it.isNotEmpty() }
        if (requireName && name == null) {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Missing required parameter: name\n")
            return null
        }

        val rawMode = query["mode"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val mode = if (rawMode.isEmpty()) "shell" else rawMode
        if (mode != "shell" && mode != "viewer" && mode != "exec" && mode != "media") {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid mode: $rawMode (expected shell, viewer, exec, or media)\n")
            return null
        }

        val rawSplit = query["split"]?.trim().orEmpty()
        val autoSplit = rawSplit.equals("auto", ignoreCase = true)
        val splitPreset = if (rawSplit.isEmpty() || autoSplit) {
            null
        } else {
            parsePreset(rawSplit) ?: run {
                PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid split preset: $rawSplit\n")
                return null
            }
        }

        val rawSlot = query["slot"]?.trim().orEmpty()
        val slotIndex: Int? = if (rawSlot.isEmpty() || rawSlot.equals("auto", ignoreCase = true)) {
            null
        } else {
            val parsed = rawSlot.toIntOrNull()
            if (parsed == null || parsed !in 1..4) {
                PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid slot: $rawSlot (expected 1..4 or auto)\n")
                return null
            }
            parsed - 1
        }

        val defaultInput = (mode != "viewer" && mode != "media")
        val inputEnabled = parseOptionalBoolean(query["input"], defaultInput) ?: run {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid input value\n")
            return null
        }
        val focus = parseOptionalBoolean(query["focus"], inputEnabled) ?: run {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid focus value\n")
            return null
        }
        val remainOnExit = parseOptionalBoolean(query["remain_on_exit"], false) ?: run {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid remain_on_exit value\n")
            return null
        }
        val title = query["title"]?.trim()?.takeIf { it.isNotEmpty() }
        val execCommand = query["url"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: query["cmd"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: body.trim().takeIf { it.isNotEmpty() }

        return PaneIpcBridge.CreateOrEnsureRequest(
            name = name,
            mode = mode,
            splitPreset = splitPreset,
            autoSplit = autoSplit,
            slotIndex = slotIndex,
            focus = focus,
            inputEnabled = inputEnabled,
            title = title,
            remainOnExit = remainOnExit,
            execCommand = execCommand
        )
    }

    private fun handleWrite(query: Map<String, String>, body: ByteArray, output: OutputStream) {
        val sessions = bridge.listSessions()
        val target = resolveTarget(sessions, query["target"])
        if (target == null) {
            PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Target session not found\n")
            return
        }

        val clear = parseOptionalBoolean(query["clear"], false) ?: run {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid clear value\n")
            return
        }
        val scrollRaw = query["scroll"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val scrollMode = if (scrollRaw.isEmpty()) "bottom" else scrollRaw
        if (scrollMode != "bottom" && scrollMode != "top" && scrollMode != "keep") {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Invalid scroll mode: $scrollRaw (expected bottom, top, or keep)\n")
            return
        }
        val title = query["title"]?.trim()?.takeIf { it.isNotEmpty() }

        val ok = bridge.writeDirect(target.handle, body, clear, title, scrollMode)
        if (!ok) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Target session unavailable or exited\n")
            return
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "ok\n")
    }

    private fun handleClose(query: Map<String, String>, output: OutputStream) {
        val prefix = query["prefix"]?.trim()?.takeIf { it.isNotEmpty() }
        val rawTarget = query["target"]?.trim()?.takeIf { it.isNotEmpty() }
        if (prefix == null && rawTarget == null) {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Missing target or prefix\n")
            return
        }

        val sessions = bridge.listSessions()
        if (prefix != null) {
            val matchingHandles = sessions
                .filter { it.name.startsWith(prefix, ignoreCase = true) }
                .map { it.handle }
            if (matchingHandles.isEmpty()) {
                PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "closed 0\n")
                return
            }
            val closed = bridge.closeSessions(matchingHandles)
            PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "closed $closed\n")
            return
        }

        val target = resolveTarget(sessions, rawTarget)
        if (target == null) {
            PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Target session not found\n")
            return
        }
        val closed = bridge.closeSessions(listOf(target.handle))
        if (closed <= 0) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Cannot close target session\n")
            return
        }
        PaneIpcHttpCodec.writeResponse(output, 200, "text/plain; charset=utf-8", "closed $closed\n")
    }

    private fun parseOptionalBoolean(raw: String?, defaultValue: Boolean): Boolean? {
        if (raw == null || raw.isBlank()) return defaultValue
        return when (raw.trim().lowercase(Locale.ROOT)) {
            "1", "true", "yes", "on" -> true
            "0", "false", "no", "off" -> false
            else -> null
        }
    }

    private fun handleRun(query: Map<String, String>, commandBody: String, output: OutputStream) {
        val trimmedCmd = commandBody.trimEnd('\r', '\n')
        if (trimmedCmd.isBlank()) {
            PaneIpcHttpCodec.writeResponse(output, 400, "text/plain; charset=utf-8", "Empty command\n")
            return
        }
        val sessions = bridge.listSessions()
        val target = resolveTarget(sessions, query["target"])
        if (target == null) {
            PaneIpcHttpCodec.writeResponse(output, 404, "text/plain; charset=utf-8", "Target session not found\n")
            return
        }
        if (!target.isRunning) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Target session is not running\n")
            return
        }
        if (!target.inputEnabled) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Target session does not accept input\n")
            return
        }

        val rawShell = query["shell"]?.trim().orEmpty()
        val shellFlavor = if (rawShell.isEmpty() || rawShell.equals("auto", ignoreCase = true)) {
            detectShellFlavorForPid(target.pid, procDir)
        } else {
            parseShellFlavor(rawShell) ?: run {
                PaneIpcHttpCodec.writeResponse(
                    output,
                    400,
                    "text/plain; charset=utf-8",
                    "Invalid shell: $rawShell (expected auto, posix, or fish)\n"
                )
                return
            }
        }

        val timeoutSec = (query["timeout"]?.toIntOrNull() ?: 30).coerceIn(1, 120)
        val markerId = UUID.randomUUID().toString().replace("-", "").take(10)
        val startMarker = "__TP_S_${markerId}__"
        val endPrefix = "__TP_E_${markerId}:"
        val endSuffix = "__"

        val wrapped = buildRunWrapper(trimmedCmd, markerId, shellFlavor)

        val sent = bridge.sendText(target.handle, "$wrapped\r")
        if (!sent) {
            PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Failed sending command to target\n")
            return
        }

        val deadlineNs = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(timeoutSec.toLong())
        var captured = ""
        var exitCode: Int? = null
        var pollDelayMs = 50L
        var lastTranscriptLen = -1
        var lastTranscriptHash = 0
        var lastSnapVersion = -1L

        while (running.get() && System.nanoTime() < deadlineNs) {
            val sessionStillRunning = bridge.isSessionRunning(target.handle)
            val snapVer = bridge.getSnapshotVersion(target.handle)
            if (sessionStillRunning && snapVer != 0L && snapVer == lastSnapVersion) {
                pollDelayMs = (pollDelayMs + 50L).coerceAtMost(250L)
            } else {
                val text = bridge.readTranscriptTail(target.handle, 2000, true)
                if (text == null) {
                    PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Target session closed or unavailable\n")
                    return
                }
                if (snapVer != 0L) {
                    lastSnapVersion = snapVer
                }
                val textLen = text.length
                val textHash = text.hashCode()
                if (!sessionStillRunning || textLen != lastTranscriptLen || textHash != lastTranscriptHash) {
                    lastTranscriptLen = textLen
                    lastTranscriptHash = textHash
                    pollDelayMs = 50L
                    var parsed = extractMarkedOutput(text, startMarker, endPrefix, endSuffix)
                    if (parsed != null && parsed.exitCode != null && !text.contains(startMarker)) {
                        val fullText = bridge.readTranscript(target.handle, 2000, true)
                        if (fullText != null) {
                            extractMarkedOutput(fullText, startMarker, endPrefix, endSuffix)?.let { fullParsed ->
                                if (fullParsed.exitCode != null) {
                                    parsed = fullParsed
                                }
                            }
                        }
                    }
                    if (parsed != null) {
                        captured = parsed.output
                        exitCode = parsed.exitCode
                        if (exitCode != null) break
                    }
                } else {
                    pollDelayMs = (pollDelayMs + 50L).coerceAtMost(250L)
                }
                if (!sessionStillRunning) {
                    PaneIpcHttpCodec.writeResponse(output, 409, "text/plain; charset=utf-8", "Target session closed or unavailable\n")
                    return
                }
            }
            val remainingMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadlineNs - System.nanoTime())
            if (remainingMs <= 0L) break
            try {
                Thread.sleep(pollDelayMs.coerceAtMost(remainingMs))
            } catch (_: InterruptedException) {
                break
            }
        }

        if (exitCode == null) {
            val text = bridge.readTranscriptTail(target.handle, 2000, true).orEmpty()
            val partial = extractMarkedOutput(text, startMarker, endPrefix, endSuffix)?.output
                ?: tailLines(text, 50)
            val bodyOut = if (partial.isEmpty() || partial.endsWith("\n")) partial else "$partial\n"
            PaneIpcHttpCodec.writeResponse(
                output,
                408,
                "text/plain; charset=utf-8",
                bodyOut,
                mapOf("X-Termux-Exit-Code" to "124")
            )
            return
        }

        val bodyOut = if (captured.isEmpty() || captured.endsWith("\n")) captured else "$captured\n"
        PaneIpcHttpCodec.writeResponse(
            output,
            200,
            "text/plain; charset=utf-8",
            bodyOut,
            mapOf("X-Termux-Exit-Code" to exitCode.toString())
        )
    }

    companion object {
        private val PANE_REGEX = Regex("^p([1-4])$", RegexOption.IGNORE_CASE)

        internal data class MarkedOutput(val output: String, val exitCode: Int?)

        @JvmStatic
        fun parseQuery(rawQuery: String): Map<String, String> =
            PaneIpcHttpCodec.parseQuery(rawQuery)

        @JvmStatic
        fun resolveTarget(
            sessions: List<PaneIpcBridge.SessionInfo>,
            rawTarget: String?
        ): PaneIpcBridge.SessionInfo? {
            if (sessions.isEmpty()) return null
            val target = rawTarget?.trim().orEmpty()
            if (target.isEmpty() || target.equals("active", true) || target.equals("current", true)) {
                return sessions.firstOrNull { it.isActive } ?: sessions.firstOrNull()
            }
            if (target.equals("other", true) || target.equals("next", true)) {
                val visible = sessions.filter { it.paneNumber > 0 }.sortedBy { it.paneNumber }
                if (visible.size > 1) {
                    val activeIdx = visible.indexOfFirst { it.isActive }.coerceAtLeast(0)
                    return visible[(activeIdx + 1) % visible.size]
                }
                val nonActive = sessions.firstOrNull { !it.isActive }
                return nonActive ?: sessions.firstOrNull()
            }
            if (target.equals("prev", true)) {
                val visible = sessions.filter { it.paneNumber > 0 }.sortedBy { it.paneNumber }
                if (visible.size > 1) {
                    val activeIdx = visible.indexOfFirst { it.isActive }.coerceAtLeast(0)
                    return visible[(activeIdx - 1 + visible.size) % visible.size]
                }
                return sessions.lastOrNull { !it.isActive } ?: sessions.firstOrNull()
            }

            PANE_REGEX.matchEntire(target)?.let { match ->
                val paneNum = match.groupValues[1].toInt()
                return sessions.firstOrNull { it.paneNumber == paneNum }
                    ?: sessions.firstOrNull { it.name.equals(target, ignoreCase = true) }
            }

            target.toIntOrNull()?.let { idx ->
                return sessions.firstOrNull { it.index == idx }
                    ?: sessions.firstOrNull { it.name.equals(target, ignoreCase = true) }
            }

            sessions.firstOrNull { it.handle == target }?.let { return it }
            sessions.firstOrNull { it.name.equals(target, ignoreCase = true) }?.let { return it }
            sessions.firstOrNull { it.title.equals(target, ignoreCase = true) }?.let { return it }
            return sessions.firstOrNull {
                it.name.contains(target, ignoreCase = true) || it.title.contains(target, ignoreCase = true)
            }
        }

        private fun sanitizeTsvCell(raw: String): String {
            if (raw.isEmpty()) return ""
            var needsClean = false
            for (ch in raw) {
                if (ch == '\t' || ch == '\r' || ch == '\n') {
                    needsClean = true
                    break
                }
            }
            if (!needsClean) return raw
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                sb.append(if (ch == '\t' || ch == '\r' || ch == '\n') ' ' else ch)
            }
            return sb.toString().trim()
        }

        @JvmStatic
        fun parsePreset(raw: String?): SplitLayoutPreset? {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            return when (normalized) {
                "1", "single", "full" -> SplitLayoutPreset.SINGLE
                "2", "2v", "v", "vertical", "split_2_v" -> SplitLayoutPreset.SPLIT_2_VERTICAL
                "2h", "h", "horizontal", "split_2_h" -> SplitLayoutPreset.SPLIT_2_HORIZONTAL
                "2tb", "2top", "2t+", "split_2_top_big" -> SplitLayoutPreset.SPLIT_2_TOP_BIG
                "2lb", "2left", "2l+", "split_2_left_big" -> SplitLayoutPreset.SPLIT_2_LEFT_BIG
                "3", "3t", "3top", "top", "split_3_top" -> SplitLayoutPreset.SPLIT_3_TOP_WIDE
                "3b", "3bottom", "bottom", "split_3_bottom" -> SplitLayoutPreset.SPLIT_3_BOTTOM_WIDE
                "3l", "3left", "left", "split_3_left" -> SplitLayoutPreset.SPLIT_3_LEFT_WIDE
                "3r", "3right", "right", "split_3_right" -> SplitLayoutPreset.SPLIT_3_RIGHT_WIDE
                "3v", "3rows", "rows", "split_3_rows" -> SplitLayoutPreset.SPLIT_3_ROWS
                "3h", "3cols", "cols", "split_3_cols" -> SplitLayoutPreset.SPLIT_3_COLS
                "4", "grid", "2x2", "split_4_grid" -> SplitLayoutPreset.SPLIT_4_GRID
                else -> null
            }
        }

        @JvmStatic
        fun parseShellFlavor(raw: String?): ShellFlavor? =
            PaneIpcShellInspector.parseShellFlavor(raw)

        @JvmStatic
        fun buildRunWrapper(trimmedCmd: String, markerId: String, shellFlavor: ShellFlavor): String =
            PaneIpcShellInspector.buildRunWrapper(trimmedCmd, markerId, shellFlavor)

        @JvmStatic
        @JvmOverloads
        fun detectShellFlavorForPid(pid: Int, procRoot: File = File("/proc")): ShellFlavor =
            PaneIpcShellInspector.detectShellFlavorForPid(pid, procRoot)

        internal fun extractMarkedOutput(
            transcript: String,
            startMarker: String,
            endPrefix: String,
            endSuffix: String
        ): MarkedOutput? =
            PaneIpcShellInspector.extractMarkedOutput(transcript, startMarker, endPrefix, endSuffix)

        @JvmStatic
        fun tailLines(text: String, maxLines: Int): String =
            PaneIpcShellInspector.tailLines(text, maxLines)

        private fun generateToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            val sb = StringBuilder(64)
            for (b in bytes) {
                sb.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }

        @JvmStatic
        @JvmOverloads
        fun buildCliScript(prefixPath: String = "/data/data/com.termux/files/usr"): String =
            PaneIpcCliInstaller.buildCliScript(prefixPath)
    }
}
