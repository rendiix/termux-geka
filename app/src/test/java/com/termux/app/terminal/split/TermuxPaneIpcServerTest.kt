package com.termux.app.terminal.split

import com.termux.app.terminal.split.TermuxPaneIpcServer.PaneIpcBridge
import com.termux.app.terminal.split.TermuxPaneIpcServer.PaneIpcBridge.SessionInfo
import com.termux.app.terminal.split.TermuxPaneIpcServer.ShellFlavor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Paths

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TermuxPaneIpcServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var prefixDir: File
    private lateinit var procDir: File
    private lateinit var server: TermuxPaneIpcServer
    private lateinit var fakeBridge: FakePaneBridge

    private class FakePaneBridge : PaneIpcBridge {
        val sessions = mutableListOf(
            SessionInfo(1, 1, isActive = true, handle = "h1", pid = 1001, isRunning = true, name = "agy", title = "agy", mode = "shell", inputEnabled = true, slot = 1),
            SessionInfo(2, 2, isActive = false, handle = "h2", pid = 1002, isRunning = true, name = "runner", title = "bash", mode = "shell", inputEnabled = true, slot = 2),
            SessionInfo(3, -1, isActive = false, handle = "h3", pid = 1003, isRunning = true, name = "logs", title = "tail", mode = "shell", inputEnabled = true, slot = -1)
        )
        val sentPayloads = mutableListOf<Pair<String, String>>()
        val transcripts = ConcurrentHashMap<String, String>(
            mapOf(
                "h1" to "agy> ready",
                "h2" to "line1\nline2\nline3\nline4",
                "h3" to "bg-log-1\nbg-log-2"
            )
        )
        val directWrites = ConcurrentHashMap<String, MutableList<Triple<String, Boolean, String>>>()
        var lastSplit: Triple<SplitLayoutPreset, String?, Int>? = null
        var lastSplitOptions: List<Any?>? = null
        var lastFocused: String? = null
        var lastCreateOrEnsureRequest: PaneIpcBridge.CreateOrEnsureRequest? = null
        var simulateRunEcho = false
        var simulateRunExitMidFlight = false
        var simulateRunScrolledTail = false
        private var nextHandleSeq = 4

        @Synchronized
        override fun listSessions(): List<SessionInfo> = sessions.toList()

        @Synchronized
        override fun isSessionRunning(handle: String): Boolean =
            sessions.any { it.handle == handle && it.isRunning }

        override fun sendText(handle: String, text: String): Boolean {
            sentPayloads.add(handle to text)
            if (simulateRunExitMidFlight && text.contains("'__TP_S_'")) {
                synchronized(this) {
                    val idx = sessions.indexOfFirst { it.handle == handle }
                    if (idx >= 0) {
                        sessions[idx] = sessions[idx].copy(isRunning = false)
                    }
                }
                return true
            }
            if (simulateRunScrolledTail && text.contains("'__TP_S_'")) {
                val id = Regex("'__TP_S_'\\s+'([a-f0-9]+)'").find(text)?.groupValues?.getOrNull(1)
                if (id != null) {
                    transcripts[handle] = "__TP_S_${id}__\nfirst-line\nlast-line\n__TP_E_${id}:7__\n"
                }
            } else if (simulateRunEcho && text.contains("'__TP_S_'")) {
                val id = Regex("'__TP_S_'\\s+'([a-f0-9]+)'").find(text)?.groupValues?.getOrNull(1)
                if (id != null) {
                    val startM = "__TP_S_${id}__"
                    transcripts[handle] = (transcripts[handle] ?: "") +
                        "\n$startM\nhello from pane 2\nline two\n__TP_E_${id}:0__\n"
                }
            }
            return sessions.any { it.handle == handle && it.isRunning }
        }

        override fun readTranscript(handle: String, lines: Int, joined: Boolean): String? =
            transcripts[handle]

        override fun readTranscriptTail(handle: String, lines: Int, joined: Boolean): String? {
            val full = transcripts[handle] ?: return null
            if (simulateRunScrolledTail && full.contains("__TP_E_")) {
                // Simulate start marker having scrolled out of the tail window while end marker remains
                return full.substringAfter("first-line\n")
            }
            return full
        }

        override fun applySplitOptions(
            preset: SplitLayoutPreset?,
            autoSplit: Boolean,
            targetHandle: String?,
            slotIndex: Int?,
            focus: Boolean
        ): SplitLayoutPreset? {
            lastSplitOptions = listOf(preset, autoSplit, targetHandle, slotIndex, focus)
            if (preset != null && !autoSplit) {
                lastSplit = Triple(preset, targetHandle, slotIndex ?: 0)
                return preset
            }
            return SplitLayoutPreset.autoForPaneCount(sessions.count { it.paneNumber > 0 }.coerceAtLeast(1))
        }

        override fun focusTarget(handle: String): Boolean {
            lastFocused = handle
            return true
        }

        @Synchronized
        override fun createSession(request: PaneIpcBridge.CreateOrEnsureRequest): SessionInfo {
            lastCreateOrEnsureRequest = request
            val handle = "h${nextHandleSeq++}"
            val slot = (request.slotIndex ?: sessions.count { it.paneNumber > 0 }).coerceIn(0, 3) + 1
            val paneNum = if (request.splitPreset != null || request.autoSplit || request.slotIndex != null) slot else -1
            val created = SessionInfo(
                index = sessions.size + 1,
                paneNumber = paneNum,
                isActive = request.focus && request.inputEnabled,
                handle = handle,
                pid = if (request.mode == "viewer") -1 else 1000 + nextHandleSeq,
                isRunning = true,
                name = request.name ?: "",
                title = request.title ?: if (request.mode == "viewer") "" else "bash",
                mode = request.mode,
                inputEnabled = request.inputEnabled,
                slot = paneNum
            )
            sessions.add(created)
            return created
        }

        @Synchronized
        override fun ensureSession(request: PaneIpcBridge.CreateOrEnsureRequest): SessionInfo {
            lastCreateOrEnsureRequest = request
            val existingIdx = sessions.indexOfFirst {
                !request.name.isNullOrBlank() && it.name.equals(request.name, ignoreCase = true)
            }
            if (existingIdx >= 0) {
                val cur = sessions[existingIdx]
                val updated = cur.copy(
                    title = request.title ?: cur.title,
                    paneNumber = if (cur.paneNumber > 0) cur.paneNumber else 2,
                    slot = if (cur.slot > 0) cur.slot else 2
                )
                sessions[existingIdx] = updated
                return updated
            }
            return createSession(request)
        }

        override fun writeDirect(
            handle: String,
            data: ByteArray,
            clear: Boolean,
            title: String?,
            scrollMode: String
        ): Boolean {
            if (!sessions.any { it.handle == handle && it.isRunning }) return false
            val text = String(data, StandardCharsets.UTF_8)
            directWrites.computeIfAbsent(handle) { mutableListOf() }.add(Triple(text, clear, scrollMode))
            val cur = if (clear) "" else (transcripts[handle] ?: "")
            transcripts[handle] = cur + text
            if (!title.isNullOrEmpty()) {
                synchronized(this) {
                    val idx = sessions.indexOfFirst { it.handle == handle }
                    if (idx >= 0) {
                        sessions[idx] = sessions[idx].copy(title = title)
                    }
                }
            }
            return true
        }

        @Synchronized
        override fun closeSessions(handles: List<String>): Int {
            val before = sessions.size
            sessions.removeAll { it.handle in handles }
            return before - sessions.size
        }
    }

    @Before
    fun setUp() {
        prefixDir = tempFolder.newFolder("usr")
        procDir = tempFolder.newFolder("proc")
        File(prefixDir, "bin").mkdirs()
        fakeBridge = FakePaneBridge()
        server = TermuxPaneIpcServer(prefixDir, fakeBridge, procDir)
        assertTrue(server.start())
    }

    private fun createFakeProc(
        pid: Int,
        tpgid: Int = pid,
        comm: String? = null,
        cmdline: String? = null,
        exeTarget: String? = null,
        statComm: String = comm ?: "proc"
    ) {
        val dir = File(procDir, pid.toString()).apply { mkdirs() }
        File(dir, "stat").writeText(
            "$pid ($statComm) S 1 $pid $pid 34816 $tpgid 4194304 0 0 0 0 0 0 0 0 20 0 1 0 100 0 0",
            StandardCharsets.UTF_8
        )
        if (comm != null) {
            File(dir, "comm").writeText("$comm\n", StandardCharsets.UTF_8)
        }
        if (cmdline != null) {
            File(dir, "cmdline").writeBytes(cmdline.toByteArray(StandardCharsets.UTF_8))
        }
        if (exeTarget != null) {
            Files.createSymbolicLink(File(dir, "exe").toPath(), Paths.get(exeTarget))
        }
    }

    @After
    fun tearDown() {
        server.stop()
    }

    private fun http(
        method: String,
        pathAndQuery: String,
        body: String? = null,
        token: String? = server.getToken()
    ): Triple<Int, String, Map<String, String>> {
        val url = URL("http://127.0.0.1:${server.port}$pathAndQuery")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 2000
            readTimeout = 3000
            if (token != null) {
                setRequestProperty("X-Termux-Pane-Token", token)
            }
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
        }
        val code = conn.responseCode
        val stream = if (code >= 400) conn.errorStream else conn.inputStream
        val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
        val headers = conn.headerFields.entries
            .filter { it.key != null && it.value.isNotEmpty() }
            .associate { it.key.lowercase() to it.value.last() }
        conn.disconnect()
        return Triple(code, text, headers)
    }

    @Test
    fun unauthorizedRequests_areRejectedWith401() {
        val (noTokenCode, _, _) = http("GET", "/v1/list", token = null)
        assertEquals(401, noTokenCode)

        val (badTokenCode, _, _) = http("GET", "/v1/list", token = "wrong-token")
        assertEquals(401, badTokenCode)
    }

    @Test
    fun listAndRead_returnExpectedSessionsAndTailLines() {
        val (listCode, listBody, _) = http("GET", "/v1/list")
        assertEquals(200, listCode)
        assertTrue(listBody.contains("P1*\t1\t1001\tRUN\tagy"))
        assertTrue(listBody.contains("P2\t2\t1002\tRUN\trunner"))

        val (jsonCode, jsonBody, _) = http("GET", "/v1/list?format=json")
        assertEquals(200, jsonCode)
        assertTrue(jsonBody.contains("\"pane\": \"P2\""))
        assertTrue(jsonBody.contains("\"mode\": \"shell\""))
        assertTrue(jsonBody.contains("\"inputEnabled\": true"))
        assertTrue(jsonBody.contains("\"slot\": 2"))

        val (readCode, readBody, _) = http("GET", "/v1/read?target=other&lines=2")
        assertEquals(200, readCode)
        assertEquals("line3\nline4\n", readBody)
    }

    @Test
    fun sendCtrlSplitFocusNew_resolveTargetsAndDelegateCorrectly() {
        val (sendCode, _, _) = http("POST", "/v1/send?target=P2", body = "npm run dev")
        assertEquals(200, sendCode)
        assertEquals("h2" to "npm run dev\r", fakeBridge.sentPayloads.last())

        val (noEnterCode, _, _) = http("POST", "/v1/send?target=logs&enter=0", body = "abc")
        assertEquals(200, noEnterCode)
        assertEquals("h3" to "abc", fakeBridge.sentPayloads.last())

        val (ctrlCode, _, _) = http("POST", "/v1/send?target=other&ctrl=c")
        assertEquals(200, ctrlCode)
        assertEquals("h2" to "\u0003", fakeBridge.sentPayloads.last())

        val (splitCode, splitBody, _) = http("POST", "/v1/split?preset=2h&target=runner&slot=2")
        assertEquals(200, splitCode)
        assertEquals("split_2_h\n", splitBody)
        assertEquals(Triple(SplitLayoutPreset.SPLIT_2_HORIZONTAL, "h2", 1), fakeBridge.lastSplit)

        val (focusCode, _, _) = http("POST", "/v1/focus?target=3")
        assertEquals(200, focusCode)
        assertEquals("h3", fakeBridge.lastFocused)

        val (newCode, newBody, _) = http("POST", "/v1/new?name=worker&split=3t")
        assertEquals(200, newCode)
        assertTrue(newBody.startsWith("4\th4"))
    }

    @Test
    fun runEndpoint_capturesMarkedOutputAndExitCode() {
        fakeBridge.simulateRunEcho = true
        val (code, body, headers) = http("POST", "/v1/run?target=P2&timeout=5", body = "echo hello")
        assertEquals(200, code)
        assertEquals("0", headers["x-termux-exit-code"])
        assertEquals("hello from pane 2\nline two\n", body)
    }

    @Test
    fun envAndCliScript_areGeneratedWithValidBashSyntax() {
        val envFile = File(prefixDir, "var/run/termux-pane.env")
        val cliFile = File(prefixDir, "bin/termux-pane")
        assertTrue(envFile.isFile)
        assertTrue(cliFile.isFile)

        val cliText = cliFile.readText(StandardCharsets.UTF_8)
        assertEquals("#!${prefixDir.absolutePath}/bin/bash", cliFile.readLines(StandardCharsets.UTF_8).first())
        assertFalse(cliText.contains("#!/usr/bin/env bash"))
        assertTrue(cliText.contains("--shell auto|posix|fish"))
        assertTrue(cliText.contains("ensure --name"))
        assertTrue(cliText.contains("write <target>"))
        assertTrue(cliText.contains("close <target | --prefix PREFIX>"))
        assertTrue(cliText.contains("local LC_ALL=C"))
        assertTrue(
            TermuxPaneIpcServer.buildCliScript().startsWith("#!/data/data/com.termux/files/usr/bin/bash\n")
        )

        val envText = envFile.readText(StandardCharsets.UTF_8)
        assertTrue(envText.contains("TERMUX_PANE_PORT=${server.port}"))
        assertTrue(envText.contains("TERMUX_PANE_TOKEN=${server.getToken()}"))

        // Validate bash syntax on host if bash is available
        val bashBin = File("/bin/bash")
        if (bashBin.exists()) {
            val proc = ProcessBuilder(bashBin.absolutePath, "-n", cliFile.absolutePath)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            assertEquals("bash -n failed: $out", 0, proc.waitFor())
        }

        server.stop()
        assertFalse(envFile.exists())
        assertNotNull(TermuxPaneIpcServer.parsePreset("2v"))
        assertEquals(SplitLayoutPreset.SPLIT_3_BOTTOM_WIDE, TermuxPaneIpcServer.parsePreset("3b"))
        assertEquals(SplitLayoutPreset.SPLIT_3_COLS, TermuxPaneIpcServer.parsePreset("3cols"))
        assertEquals(SplitLayoutPreset.SPLIT_2_LEFT_BIG, TermuxPaneIpcServer.parsePreset("2lb"))
    }

    @Test
    fun detectShellFlavorForPid_handlesSymlinkedShellSubshellsAndWeirdComm() {
        // ~/.termux/shell symlinked to fish: comm is "shell", cmdline is ~/.termux/shell, exe points to fish
        createFakeProc(
            pid = 1001,
            comm = "shell",
            cmdline = "/data/data/com.termux/files/home/.termux/shell\u0000-l\u0000",
            exeTarget = "/data/data/com.termux/files/usr/bin/fish"
        )
        assertEquals(ShellFlavor.FISH, TermuxPaneIpcServer.detectShellFlavorForPid(1001, procDir))

        // Bash subshell foregrounded inside a fish pane (tpgid != pid)
        createFakeProc(pid = 1002, tpgid = 2002, comm = "fish", exeTarget = "/usr/bin/fish")
        createFakeProc(pid = 2002, tpgid = 2002, comm = "bash", exeTarget = "/usr/bin/bash")
        assertEquals(ShellFlavor.POSIX, TermuxPaneIpcServer.detectShellFlavorForPid(1002, procDir))

        // Fish subshell foregrounded inside a bash pane
        createFakeProc(pid = 1003, tpgid = 2003, comm = "bash", exeTarget = "/usr/bin/bash")
        createFakeProc(pid = 2003, tpgid = 2003, comm = "fish", exeTarget = "/usr/bin/fish")
        assertEquals(ShellFlavor.FISH, TermuxPaneIpcServer.detectShellFlavorForPid(1003, procDir))

        // Process comm with spaces and ')' in /proc/<pid>/stat still extracts tpgid
        createFakeProc(
            pid = 1004,
            tpgid = 2004,
            comm = "my ) odd ) proc",
            statComm = "my ) odd ) proc",
            exeTarget = "/usr/bin/bash"
        )
        createFakeProc(pid = 2004, tpgid = 2004, comm = "fish", exeTarget = "/usr/bin/fish")
        assertEquals(ShellFlavor.FISH, TermuxPaneIpcServer.detectShellFlavorForPid(1004, procDir))

        // Invalid or missing PID safely defaults to POSIX
        assertEquals(ShellFlavor.POSIX, TermuxPaneIpcServer.detectShellFlavorForPid(-1, procDir))
        assertEquals(ShellFlavor.POSIX, TermuxPaneIpcServer.detectShellFlavorForPid(999999, procDir))
    }

    @Test
    fun runEndpoint_usesFishWrapperWhenDetectedOrOverridden_andValidatesShellParam() {
        fakeBridge.simulateRunEcho = true
        createFakeProc(
            pid = 1002,
            comm = "shell",
            exeTarget = "/data/data/com.termux/files/usr/bin/fish"
        )

        val (fishCode, fishBody, fishHeaders) = http("POST", "/v1/run?target=P2&timeout=5", body = "echo hello")
        assertEquals(200, fishCode)
        assertEquals("0", fishHeaders["x-termux-exit-code"])
        assertEquals("hello from pane 2\nline two\n", fishBody)

        val fishSent = fakeBridge.sentPayloads.last().second
        val fishId = Regex("'__TP_S_'\\s+'([a-f0-9]+)'").find(fishSent)?.groupValues?.getOrNull(1)
        assertNotNull(fishId)
        assertTrue(fishSent.contains("begin; echo hello; end; set -l __tp_rc \$status"))
        assertFalse(fishSent.contains("__TP_S_${fishId}__"))
        assertFalse(fishSent.contains("__TP_E_${fishId}:"))

        val (posixOverrideCode, _, _) = http(
            "POST",
            "/v1/run?target=P2&timeout=5&shell=posix",
            body = "echo hello"
        )
        assertEquals(200, posixOverrideCode)
        val posixSent = fakeBridge.sentPayloads.last().second
        assertTrue(posixSent.contains("{ echo hello ; }; __tp_rc=\$?"))

        val (fishOverrideCode, _, _) = http(
            "POST",
            "/v1/run?target=P1&timeout=5&shell=fish",
            body = "echo hi"
        )
        assertEquals(200, fishOverrideCode)
        assertTrue(fakeBridge.sentPayloads.last().second.contains("begin; echo hi; end; set -l __tp_rc \$status"))

        val (badShellCode, badShellBody, _) = http(
            "POST",
            "/v1/run?target=P2&shell=bogus",
            body = "echo hello"
        )
        assertEquals(400, badShellCode)
        assertTrue(badShellBody.contains("Invalid shell"))
    }

    @Test
    fun buildRunWrapper_avoidsDoubleSemicolonAndPreservesEscapedSemicolon() {
        val fishSemi = TermuxPaneIpcServer.buildRunWrapper("echo hi;", "abc123", ShellFlavor.FISH)
        assertTrue(fishSemi.contains("begin; echo hi; end;"))

        val posixSemi = TermuxPaneIpcServer.buildRunWrapper("echo hi;", "abc123", ShellFlavor.POSIX)
        assertTrue(posixSemi.contains("{ echo hi; };"))

        val fishEscaped = TermuxPaneIpcServer.buildRunWrapper("find . -exec echo {} \\;", "abc123", ShellFlavor.FISH)
        assertTrue(fishEscaped.contains("begin; find . -exec echo {} \\;; end;"))

        val posixEscaped = TermuxPaneIpcServer.buildRunWrapper("find . -exec echo {} \\;", "abc123", ShellFlavor.POSIX)
        assertTrue(posixEscaped.contains("{ find . -exec echo {} \\; ; };"))

        val fishComment = TermuxPaneIpcServer.buildRunWrapper("echo hi # cmt", "abc123", ShellFlavor.FISH)
        assertTrue(fishComment.contains("begin; echo hi # cmt\nend;"))

        val posixComment = TermuxPaneIpcServer.buildRunWrapper("echo hi # cmt", "abc123", ShellFlavor.POSIX)
        assertTrue(posixComment.contains("{ echo hi # cmt\n};"))
    }

    @Test
    fun buildRunWrapper_executesCleanlyInRealFishAndBashIfInstalled() {
        val fishBin = File("/usr/bin/fish")
        if (fishBin.exists()) {
            val id1 = "fishok1234"
            val w1 = TermuxPaneIpcServer.buildRunWrapper("uname -m; echo RUN_FISH_OK", id1, ShellFlavor.FISH)
            val p1 = ProcessBuilder(fishBin.absolutePath, "--no-config", "-c", w1)
                .redirectErrorStream(true)
                .start()
            val out1 = p1.inputStream.bufferedReader().readText()
            assertEquals(0, p1.waitFor())
            val parsed1 = TermuxPaneIpcServer.extractMarkedOutput(out1, "__TP_S_${id1}__", "__TP_E_${id1}:", "__")
            assertNotNull("Unexpected fish output: $out1", parsed1)
            assertEquals(0, parsed1!!.exitCode)
            assertTrue(parsed1.output.contains("RUN_FISH_OK"))

            val id2 = "fishrc42ab"
            val w2 = TermuxPaneIpcServer.buildRunWrapper("sh -c 'exit 42'", id2, ShellFlavor.FISH)
            val p2 = ProcessBuilder(fishBin.absolutePath, "--no-config", "-c", w2)
                .redirectErrorStream(true)
                .start()
            val out2 = p2.inputStream.bufferedReader().readText()
            assertEquals(0, p2.waitFor())
            val parsed2 = TermuxPaneIpcServer.extractMarkedOutput(out2, "__TP_S_${id2}__", "__TP_E_${id2}:", "__")
            assertNotNull("Unexpected fish output: $out2", parsed2)
            assertEquals(42, parsed2!!.exitCode)
        }

        val bashBin = File("/bin/bash")
        if (bashBin.exists()) {
            val id1 = "bashok1234"
            val w1 = TermuxPaneIpcServer.buildRunWrapper("uname -m; echo RUN_BASH_OK", id1, ShellFlavor.POSIX)
            val p1 = ProcessBuilder(bashBin.absolutePath, "--norc", "--noprofile", "-c", w1)
                .redirectErrorStream(true)
                .start()
            val out1 = p1.inputStream.bufferedReader().readText()
            assertEquals(0, p1.waitFor())
            val parsed1 = TermuxPaneIpcServer.extractMarkedOutput(out1, "__TP_S_${id1}__", "__TP_E_${id1}:", "__")
            assertNotNull("Unexpected bash output: $out1", parsed1)
            assertEquals(0, parsed1!!.exitCode)
            assertTrue(parsed1.output.contains("RUN_BASH_OK"))

            val id2 = "bashrc42ab"
            val w2 = TermuxPaneIpcServer.buildRunWrapper("sh -c 'exit 42'", id2, ShellFlavor.POSIX)
            val p2 = ProcessBuilder(bashBin.absolutePath, "--norc", "--noprofile", "-c", w2)
                .redirectErrorStream(true)
                .start()
            val out2 = p2.inputStream.bufferedReader().readText()
            assertEquals(0, p2.waitFor())
            val parsed2 = TermuxPaneIpcServer.extractMarkedOutput(out2, "__TP_S_${id2}__", "__TP_E_${id2}:", "__")
            assertNotNull("Unexpected bash output: $out2", parsed2)
            assertEquals(42, parsed2!!.exitCode)
        }
    }

    @Test
    fun ensureWriteStreamClose_supportMultiPaneViewerAndConcurrentWrites() {
        val (ensure1Code, ensure1Body, _) = http(
            "POST",
            "/v1/ensure?name=agy-editor&split=auto&slot=auto&mode=viewer&focus=0&input=0&title=Main.kt"
        )
        assertEquals(200, ensure1Code)
        val editorHandle = ensure1Body.trim().substringAfter('\t')

        // Idempotent ensure reuses same handle
        val (ensure1AgainCode, ensure1AgainBody, _) = http(
            "POST",
            "/v1/ensure?name=agy-editor&split=auto&mode=viewer"
        )
        assertEquals(200, ensure1AgainCode)
        assertEquals(editorHandle, ensure1AgainBody.trim().substringAfter('\t'))

        val (ensure2Code, ensure2Body, _) = http(
            "POST",
            "/v1/ensure?name=agy-cmd&split=auto&slot=auto&mode=viewer&focus=0&input=0&title=test"
        )
        assertEquals(200, ensure2Code)
        val cmdHandle = ensure2Body.trim().substringAfter('\t')
        assertTrue(editorHandle != cmdHandle)

        val (listCode, listJson, _) = http("GET", "/v1/list?format=json")
        assertEquals(200, listCode)
        assertTrue(listJson.contains("\"mode\": \"viewer\""))
        assertTrue(listJson.contains("\"inputEnabled\": false"))

        // Write with clear & title + incremental stream + concurrent writes to both panes
        val (wCode, _, _) = http(
            "POST",
            "/v1/write?target=agy-editor&clear=1&scroll=top&title=src%2FApp.kt",
            body = "\u001b[32m+ line 1\u001b[0m\n"
        )
        assertEquals(200, wCode)

        val (sCode, _, _) = http(
            "POST",
            "/v1/stream?target=agy-cmd&scroll=bottom&title=gradle%20%E2%9C%93",
            body = "BUILD SUCCESSFUL\n"
        )
        assertEquals(200, sCode)

        val pool = Executors.newFixedThreadPool(2)
        val latch = CountDownLatch(2)
        pool.submit {
            try {
                http("POST", "/v1/write?target=agy-editor&scroll=keep", body = "concurrent-editor\n")
            } finally {
                latch.countDown()
            }
        }
        pool.submit {
            try {
                http("POST", "/v1/stream?target=agy-cmd&scroll=bottom", body = "concurrent-cmd\n")
            } finally {
                latch.countDown()
            }
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        pool.shutdown()

        assertTrue(fakeBridge.transcripts[editorHandle]!!.contains("concurrent-editor"))
        assertTrue(fakeBridge.transcripts[cmdHandle]!!.contains("concurrent-cmd"))

        // Invalid mode / scroll / missing name return 400
        assertEquals(400, http("POST", "/v1/ensure?mode=viewer").first)
        assertEquals(400, http("POST", "/v1/new?mode=bogus").first)
        assertEquals(400, http("POST", "/v1/write?target=agy-cmd&scroll=sideways", body = "x").first)

        // Close by prefix removes both agy-editor and agy-cmd
        val (closePrefixCode, closePrefixBody, _) = http("POST", "/v1/close?prefix=agy-")
        assertEquals(200, closePrefixCode)
        assertEquals("closed 2\n", closePrefixBody)

        // Re-closing empty prefix is idempotent
        val (closeEmptyCode, closeEmptyBody, _) = http("POST", "/v1/close?prefix=agy-")
        assertEquals(200, closeEmptyCode)
        assertEquals("closed 0\n", closeEmptyBody)
    }

    @Test
    fun tailLines_handlesEmptyTrailingNewlinesAndBounds() {
        assertEquals("", PaneIpcShellInspector.tailLines("", 5))
        assertEquals("", PaneIpcShellInspector.tailLines("\n\r\n", 5))
        assertEquals("", PaneIpcShellInspector.tailLines("a\nb", 0))
        assertEquals("a\nb", PaneIpcShellInspector.tailLines("a\nb\n", 5))
        assertEquals("b\nc", PaneIpcShellInspector.tailLines("a\r\nb\r\nc\r\n", 2))
        assertEquals("c", PaneIpcShellInspector.tailLines("a\nb\nc\n", 1))
        assertEquals("line1\nline2", PaneIpcShellInspector.tailLines("line1\nline2", 2))
    }

    @Test
    fun httpCodecAndSplitRunEdgeCases_areHandledSafely() {
        // 1. Pre-auth oversized Content-Length must still return 401 (auth before body/size)
        java.net.Socket("127.0.0.1", server.port).use { sock ->
            sock.soTimeout = 2000
            val out = sock.getOutputStream()
            out.write(
                ("POST /v1/send?target=P1 HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "Content-Length: 4194304\r\n\r\n").toByteArray(StandardCharsets.ISO_8859_1)
            )
            out.flush()
            val resp = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8).readText()
            assertTrue(resp.startsWith("HTTP/1.1 401"))
        }

        // 2. Truncated body must be rejected with 400 and never executed
        val payloadsBefore = fakeBridge.sentPayloads.size
        java.net.Socket("127.0.0.1", server.port).use { sock ->
            sock.soTimeout = 2000
            val out = sock.getOutputStream()
            out.write(
                ("POST /v1/send?target=P1 HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "X-Termux-Pane-Token: ${server.getToken()}\r\n" +
                    "Content-Length: 20\r\n\r\npartial").toByteArray(StandardCharsets.ISO_8859_1)
            )
            out.flush()
            sock.shutdownOutput()
            val resp = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8).readText()
            assertTrue(resp.startsWith("HTTP/1.1 400"))
        }
        assertEquals(payloadsBefore, fakeBridge.sentPayloads.size)

        // 3. Chunked Transfer-Encoding is decoded cleanly
        java.net.Socket("127.0.0.1", server.port).use { sock ->
            sock.soTimeout = 2000
            val out = sock.getOutputStream()
            out.write(
                ("POST /v1/send?target=P2 HTTP/1.1\r\n" +
                    "Host: 127.0.0.1\r\n" +
                    "X-Termux-Pane-Token: ${server.getToken()}\r\n" +
                    "Transfer-Encoding: chunked\r\n\r\n" +
                    "5\r\nhello\r\n0\r\n\r\n").toByteArray(StandardCharsets.ISO_8859_1)
            )
            out.flush()
            val resp = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8).readText()
            assertTrue(resp.startsWith("HTTP/1.1 200"))
        }
        assertEquals("h2" to "hello\r", fakeBridge.sentPayloads.last())

        // 4. Nonexistent target on /v1/split returns 404; --no-focus omits slot 0 overwrite
        assertEquals(404, http("POST", "/v1/split?preset=2v&target=nonexistent").first)
        assertEquals(200, http("POST", "/v1/split?preset=2v&target=P2&focus=0").first)
        assertEquals(null, fakeBridge.lastSplitOptions?.get(3))

        // 5. CLI uses --data-binary @- instead of "$payload" for send and run
        val cliText = File(prefixDir, "bin/termux-pane").readText(StandardCharsets.UTF_8)
        assertFalse(cliText.contains("--data-binary \"\$payload\""))
        assertTrue(cliText.contains("--data-binary @-"))
    }

    @Test
    fun httpCodec_rejectsExcessiveTrailersAndEnforcesSlowlorisDeadline() {
        // Excessive chunked trailers (> 64 lines) must return 400
        val trailers = (1..70).joinToString("") { "X-T$it: v\r\n" }
        val req = ("POST /v1/send?target=P1 HTTP/1.1\r\n" +
            "Host: 127.0.0.1\r\n" +
            "Transfer-Encoding: chunked\r\n\r\n" +
            "0\r\n$trailers\r\n").toByteArray(StandardCharsets.ISO_8859_1)
        val res = PaneIpcHttpCodec.readHttpRequestResult(java.io.ByteArrayInputStream(req))
        assertTrue(res is PaneIpcReadResult.Error && res.status == 400)

        // Slow drip below totalDeadlineMs must time out with 408 without looping past deadline
        val slowStream = object : java.io.InputStream() {
            override fun read(): Int {
                Thread.sleep(60)
                return 'A'.code
            }
        }
        val t0 = System.nanoTime()
        val slowRes = PaneIpcHttpCodec.readHttpRequestResult(
            input = slowStream,
            totalDeadlineMs = 150L
        )
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
        assertTrue(slowRes is PaneIpcReadResult.Error && slowRes.status == 408)
        assertTrue("Expected timeout near 150ms, took ${elapsedMs}ms", elapsedMs < 1_000L)
    }

    @Test
    fun startBeforeBootstrapBinExists_skipsCreatingPrefixVarRunUntilBinReady() {
        val unbootstrappedPrefix = tempFolder.newFolder("usr-empty")
        val server2 = TermuxPaneIpcServer(unbootstrappedPrefix, fakeBridge, procDir)
        try {
            assertTrue(server2.start())
            assertFalse(File(unbootstrappedPrefix, "var").exists())
            assertFalse(File(unbootstrappedPrefix, "var/run/termux-pane.env").exists())

            assertTrue(File(unbootstrappedPrefix, "bin").mkdirs())
            server2.ensureFilesInstalled(unbootstrappedPrefix)

            assertTrue(File(unbootstrappedPrefix, "var/run/termux-pane.env").isFile)
            assertTrue(File(unbootstrappedPrefix, "bin/termux-pane").isFile)
        } finally {
            server2.stop()
        }
    }

    @Test
    fun mediaMode_createEnsureUrlAndImageDetection() {
        val (code, body, _) = http(
            "POST",
            "/v1/ensure?name=yt-pane&mode=media&split=2v&url=https%3A%2F%2Fexample.com%2Fvideo.mp4"
        )
        assertEquals(200, code)
        assertTrue(body.contains("\t"))
        val req = fakeBridge.lastCreateOrEnsureRequest!!
        assertEquals("media", req.mode)
        assertEquals("yt-pane", req.name)
        assertEquals(false, req.inputEnabled)
        assertEquals(false, req.focus)
        assertEquals("https://example.com/video.mp4", req.execCommand)

        // Verify MediaPaneView image extension detection
        assertTrue(MediaPaneView.isImageSource("/sdcard/photo.png"))
        assertTrue(MediaPaneView.isImageSource("https://cdn.example.com/cat.GIF?size=large"))
        assertTrue(MediaPaneView.isImageSource("/tmp/anim.webp#frag"))
        assertFalse(MediaPaneView.isImageSource("/sdcard/movie.mp4"))
        assertFalse(MediaPaneView.isImageSource("https://example.com/stream.m3u8"))
        assertFalse(MediaPaneView.isImageSource("/sdcard/noext"))

        // Verify generated CLI script supports --url, relative path resolution, and unconditional YouTube yt-dlp resolution
        val cliFile = File(prefixDir, "bin/termux-pane")
        val cliText = cliFile.readText(StandardCharsets.UTF_8)
        assertTrue(cliText.contains("--mode shell|viewer|exec|media"))
        assertTrue(cliText.contains("--url"))
        assertTrue(cliText.contains("yt-dlp"))
        assertTrue(cliText.contains("music.youtube.com"))
        assertTrue(cliText.contains("realpath"))

        // Execute generated CLI with a relative file path from a temp working dir -> server must receive absolute path!
        val bashPath = listOf("/data/data/com.termux/files/usr/bin/bash", "/bin/bash", "/usr/bin/bash")
            .firstOrNull { File(it).canExecute() }
        if (bashPath != null) {
            val workDir = File(prefixDir, "work_media").apply { mkdirs() }
            val p1 = ProcessBuilder(
                bashPath, cliFile.absolutePath,
                "new", "--mode", "media", "--split", "2v", "--url", "./clip.mp4"
            ).apply {
                directory(workDir)
                environment()["PREFIX"] = prefixDir.absolutePath
                redirectErrorStream(true)
            }.start()
            val out1 = p1.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
            assertEquals("relative path CLI failed: $out1", 0, p1.waitFor())
            val expectedAbs = File(workDir, "clip.mp4").canonicalPath
            assertEquals(expectedAbs, fakeBridge.lastCreateOrEnsureRequest?.execCommand)

            // Execute `ensure --name yt-pane --url https://youtu.be/abc` WITHOUT repeating `--mode media`
            // with a fake yt-dlp in PATH -> must resolve YouTube URL!
            val fakeBin = File(prefixDir, "fakebin").apply { mkdirs() }
            val fakeYtdlp = File(fakeBin, "yt-dlp").apply {
                writeText("#!$bashPath\necho 'https://cdn.googlevideo.com/resolved.mp4'\n", StandardCharsets.UTF_8)
                setExecutable(true)
            }
            assertTrue(fakeYtdlp.canExecute())
            val p2 = ProcessBuilder(
                bashPath, cliFile.absolutePath,
                "ensure", "--name", "yt-pane", "--url", "https://youtu.be/dQw4w9WgXcQ"
            ).apply {
                directory(workDir)
                environment()["PREFIX"] = prefixDir.absolutePath
                environment()["PATH"] = "${fakeBin.absolutePath}:${System.getenv("PATH") ?: ""}"
                redirectErrorStream(true)
            }.start()
            val out2 = p2.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
            assertEquals("youtube ensure CLI failed: $out2", 0, p2.waitFor())
            assertEquals("https://cdn.googlevideo.com/resolved.mp4", fakeBridge.lastCreateOrEnsureRequest?.execCommand)
        }
    }

    @Test
    fun targetResolutionCtrlValidationTsvSanitizationAndRunResilience() {
        // 1. Nonexistent P4 or numeric index 9 must NOT substring-match titles containing "p4" or "9"
        fakeBridge.sessions[0] = fakeBridge.sessions[0].copy(
            name = "work\tname\n",
            title = "~/app4/python9\tdir\r\n"
        )
        assertEquals(404, http("POST", "/v1/send?target=P4", body = "oops").first)
        assertEquals(404, http("POST", "/v1/send?target=9", body = "oops").first)

        // 2. TSV list output must sanitize tabs and newlines so every row keeps 7 columns
        val (listCode, listBody, _) = http("GET", "/v1/list")
        assertEquals(200, listCode)
        val rows = listBody.trimEnd('\n').split('\n')
        assertEquals(4, rows.size) // header + 3 sessions
        for (row in rows) {
            assertEquals("TSV row should have 7 columns: $row", 7, row.split('\t').size)
        }

        // 3. Multi-character ctrl key must be rejected with 400 (never silently send Ctrl+C)
        val payloadsBefore = fakeBridge.sentPayloads.size
        assertEquals(400, http("POST", "/v1/send?target=P2&ctrl=clear").first)
        assertEquals(400, http("POST", "/v1/send?target=P2&ctrl=cc").first)
        assertEquals(payloadsBefore, fakeBridge.sentPayloads.size)

        // 4. /v1/run recovers immediately when startMarker scrolled out of tail window
        fakeBridge.simulateRunScrolledTail = true
        val (scrollCode, scrollBody, scrollHeaders) = http("POST", "/v1/run?target=P2&timeout=5", body = "big-output")
        fakeBridge.simulateRunScrolledTail = false
        assertEquals(200, scrollCode)
        assertEquals("7", scrollHeaders["x-termux-exit-code"])
        assertEquals("first-line\nlast-line\n", scrollBody)

        // 5. /v1/run returns 409 immediately if target session exits mid-command (no 5s timeout hang)
        fakeBridge.simulateRunExitMidFlight = true
        val t0 = System.nanoTime()
        val (exitCode, _, _) = http("POST", "/v1/run?target=P2&timeout=5", body = "exit 0")
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
        fakeBridge.simulateRunExitMidFlight = false
        assertEquals(409, exitCode)
        assertTrue("Expected immediate 409 on session exit, took ${elapsedMs}ms", elapsedMs < 2000L)
    }

    @Test
    fun cliScript_handlesMultiLineYtdlpFailingYtdlpPipedRunLiteralDashAndCustomIfs() {
        val cliFile = File(prefixDir, "bin/termux-pane")
        val bashPath = listOf("/data/data/com.termux/files/usr/bin/bash", "/bin/bash", "/usr/bin/bash")
            .firstOrNull { File(it).canExecute() } ?: return
        val workDir = File(prefixDir, "work_cli_edge").apply { mkdirs() }
        val fakeBin = File(prefixDir, "fakebin_edge").apply { mkdirs() }

        // 1. Multi-line yt-dlp output (previously triggered SIGPIPE 141 under pipefail + head -n1)
        val fakeYtdlp = File(fakeBin, "yt-dlp").apply {
            writeText(
                "#!$bashPath\necho 'https://cdn.example.com/video.mp4'\n" +
                    "for i in \$(seq 1 200); do echo \"https://cdn.example.com/audio-\$i.m4a\"; done\n",
                StandardCharsets.UTF_8
            )
            setExecutable(true)
        }
        assertTrue(fakeYtdlp.canExecute())
        val p1 = ProcessBuilder(
            bashPath, cliFile.absolutePath,
            "ensure", "--name", "yt-multi", "--url", "https://youtu.be/multiLine"
        ).apply {
            directory(workDir)
            environment()["PREFIX"] = prefixDir.absolutePath
            environment()["PATH"] = "${fakeBin.absolutePath}:${System.getenv("PATH") ?: ""}"
            redirectErrorStream(true)
        }.start()
        val out1 = p1.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        assertEquals("multi-line yt-dlp CLI failed: $out1", 0, p1.waitFor())
        assertEquals("https://cdn.example.com/video.mp4", fakeBridge.lastCreateOrEnsureRequest?.execCommand)

        // 2. Failing yt-dlp (exit 1) must fall back to original URL instead of aborting under set -e
        fakeYtdlp.writeText("#!$bashPath\nexit 1\n", StandardCharsets.UTF_8)
        val p2 = ProcessBuilder(
            bashPath, cliFile.absolutePath,
            "ensure", "--name", "yt-fail", "--url", "https://youtu.be/fallbackUrl"
        ).apply {
            directory(workDir)
            environment()["PREFIX"] = prefixDir.absolutePath
            environment()["PATH"] = "${fakeBin.absolutePath}:${System.getenv("PATH") ?: ""}"
            redirectErrorStream(true)
        }.start()
        val out2 = p2.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        assertEquals("failing yt-dlp CLI failed: $out2", 0, p2.waitFor())
        assertEquals("https://youtu.be/fallbackUrl", fakeBridge.lastCreateOrEnsureRequest?.execCommand)

        // 3. `echo cmd | termux-pane run P2` works without requiring `-` argument
        fakeBridge.simulateRunEcho = true
        val p3 = ProcessBuilder(bashPath, cliFile.absolutePath, "run", "P2").apply {
            directory(workDir)
            environment()["PREFIX"] = prefixDir.absolutePath
            redirectErrorStream(true)
        }.start()
        p3.outputStream.use { it.write("echo from-stdin\n".toByteArray(StandardCharsets.UTF_8)) }
        val out3 = p3.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        assertEquals("piped run CLI failed: $out3", 0, p3.waitFor())
        assertTrue(out3.contains("hello from pane 2"))
        fakeBridge.simulateRunEcho = false

        // 4. `send P2 -- -` sends literal "-" (not stdin) and custom IFS does not break "$*"
        val p4 = ProcessBuilder(bashPath, cliFile.absolutePath, "send", "P2", "--", "-", "arg2").apply {
            directory(workDir)
            environment()["PREFIX"] = prefixDir.absolutePath
            environment()["IFS"] = ":"
            redirectErrorStream(true)
        }.start()
        val out4 = p4.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        assertEquals("send -- literal dash failed: $out4", 0, p4.waitFor())
        assertEquals("h2" to "- arg2\r", fakeBridge.sentPayloads.last())

        // 5. `write P2 -- -` writes literal "-" instead of reading stdin
        val p5 = ProcessBuilder(bashPath, cliFile.absolutePath, "write", "P2", "--", "-").apply {
            directory(workDir)
            environment()["PREFIX"] = prefixDir.absolutePath
            redirectErrorStream(true)
        }.start()
        val out5 = p5.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        assertEquals("write -- literal dash failed: $out5", 0, p5.waitFor())
        assertEquals("-", fakeBridge.directWrites["h2"]?.last()?.first)

        // 6. Multibyte UTF-8 (emoji, accents, CJK) in --name/--title/--url must round-trip cleanly
        val p6 = ProcessBuilder(
            bashPath, cliFile.absolutePath,
            "ensure", "--name", "🔥 Logs", "--title", "café 日本語", "--url", "vidéo 1.mp4"
        ).apply {
            directory(workDir)
            environment()["PREFIX"] = prefixDir.absolutePath
            redirectErrorStream(true)
        }.start()
        val out6 = p6.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
        assertEquals("UTF-8 urlencode CLI failed: $out6", 0, p6.waitFor())
        assertEquals("🔥 Logs", fakeBridge.lastCreateOrEnsureRequest?.name)
        assertEquals("café 日本語", fakeBridge.lastCreateOrEnsureRequest?.title)
        assertEquals("${workDir.canonicalPath}/vidéo 1.mp4", fakeBridge.lastCreateOrEnsureRequest?.execCommand)
    }
}
