package com.termux.app.terminal.split

import android.system.Os
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

internal object PaneIpcShellInspector {

    fun parseShellFlavor(raw: String?): TermuxPaneIpcServer.ShellFlavor? {
        return when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "fish" -> TermuxPaneIpcServer.ShellFlavor.FISH
            "posix", "sh", "bash", "zsh", "dash", "ash", "ksh", "mksh" -> TermuxPaneIpcServer.ShellFlavor.POSIX
            else -> null
        }
    }

    fun buildRunWrapper(
        trimmedCmd: String,
        markerId: String,
        shellFlavor: TermuxPaneIpcServer.ShellFlavor
    ): String {
        // Split marker prefix and id in printf arguments so interactive shell prompt/echo
        // never contains the literal __TP_S_<id>__ or __TP_E_<id>: strings.
        // Leading space also avoids polluting interactive shell history.
        return when (shellFlavor) {
            TermuxPaneIpcServer.ShellFlavor.FISH -> {
                val body = if (endsWithUnescapedSemicolon(trimmedCmd)) trimmedCmd else "$trimmedCmd;"
                " printf '%s%s__\\n' '__TP_S_' '$markerId'; begin; $body end; set -l __tp_rc \$status; printf '\\n%s%s:%d__\\n' '__TP_E_' '$markerId' \$__tp_rc"
            }
            TermuxPaneIpcServer.ShellFlavor.POSIX -> {
                val body = if (endsWithUnescapedSemicolon(trimmedCmd)) trimmedCmd else "$trimmedCmd ;"
                " printf '%s%s__\\n' '__TP_S_' '$markerId'; { $body }; __tp_rc=\$?; printf '\\n%s%s:%d__\\n' '__TP_E_' '$markerId' \"\$__tp_rc\""
            }
        }
    }

    private fun endsWithUnescapedSemicolon(cmd: String): Boolean {
        val trimmed = cmd.trimEnd(' ', '\t')
        if (!trimmed.endsWith(';')) return false
        var backslashes = 0
        var idx = trimmed.length - 2
        while (idx >= 0 && trimmed[idx] == '\\') {
            backslashes++
            idx--
        }
        return backslashes % 2 == 0
    }

    fun detectShellFlavorForPid(
        pid: Int,
        procRoot: File = File("/proc")
    ): TermuxPaneIpcServer.ShellFlavor {
        if (pid <= 0) return TermuxPaneIpcServer.ShellFlavor.POSIX
        val tpgid = readTpgid(File(procRoot, "$pid/stat"))
        val candidates = if (tpgid > 0 && tpgid != pid) listOf(tpgid, pid) else listOf(pid)
        for (candidatePid in candidates) {
            val procEntry = File(procRoot, candidatePid.toString())
            if (!procEntry.isDirectory) continue

            // Check exe before comm/cmdline: Termux launches ~/.termux/shell symlink,
            // so comm can be "shell" while /proc/<pid>/exe resolves to the real shell binary.
            classifyShellBinary(readLinkSafe(File(procEntry, "exe")))?.let { return it }

            val comm = try {
                val f = File(procEntry, "comm")
                if (f.isFile) f.readText(StandardCharsets.UTF_8).trim() else null
            } catch (_: Throwable) {
                null
            }
            classifyShellBinary(comm)?.let { return it }

            val argv0 = try {
                val f = File(procEntry, "cmdline")
                if (f.isFile) {
                    val bytes = f.readBytes()
                    val nul = bytes.indexOf(0)
                    val len = if (nul >= 0) nul else bytes.size
                    String(bytes, 0, len, StandardCharsets.UTF_8)
                } else null
            } catch (_: Throwable) {
                null
            }
            classifyShellBinary(argv0)?.let { return it }
        }
        return TermuxPaneIpcServer.ShellFlavor.POSIX
    }

    private val WHITESPACE_REGEX = Regex("\\s+")

    private fun readTpgid(statFile: File): Int {
        val line = try {
            if (!statFile.isFile) return -1
            statFile.readText(StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            return -1
        }
        val rparen = line.lastIndexOf(')')
        if (rparen < 0 || rparen + 1 >= line.length) return -1
        val fields = line.substring(rparen + 1).trim().split(WHITESPACE_REGEX)
        if (fields.size <= 5) return -1
        return fields[5].toIntOrNull() ?: -1
    }

    private fun classifyShellBinary(rawName: String?): TermuxPaneIpcServer.ShellFlavor? {
        val cleaned = rawName?.trim()
            ?.removeSuffix(" (deleted)")
            ?.substringAfterLast('/')
            ?.trimStart('-')
            ?.lowercase(Locale.ROOT)
            ?: return null
        if (cleaned.isEmpty() || cleaned == "posix") return null
        return parseShellFlavor(cleaned)
    }

    private fun readLinkSafe(file: File): String? {
        try {
            return Os.readlink(file.absolutePath)
        } catch (_: Throwable) {
        }
        try {
            return java.nio.file.Files.readSymbolicLink(file.toPath()).toString()
        } catch (_: Throwable) {
        }
        return try {
            if (file.exists()) file.canonicalPath else null
        } catch (_: Throwable) {
            null
        }
    }

    fun extractMarkedOutput(
        transcript: String,
        startMarker: String,
        endPrefix: String,
        endSuffix: String
    ): TermuxPaneIpcServer.Companion.MarkedOutput? {
        val startIdx = transcript.lastIndexOf(startMarker)
        if (startIdx < 0) return null
        var contentStart = startIdx + startMarker.length
        if (contentStart < transcript.length && transcript[contentStart] == '\r') contentStart++
        if (contentStart < transcript.length && transcript[contentStart] == '\n') contentStart++

        val endIdx = transcript.indexOf(endPrefix, contentStart)
        if (endIdx < 0) {
            return TermuxPaneIpcServer.Companion.MarkedOutput(
                transcript.substring(contentStart).trimEnd('\r', '\n'),
                null
            )
        }
        val codeStart = endIdx + endPrefix.length
        val suffixIdx = transcript.indexOf(endSuffix, codeStart)
        if (suffixIdx < 0) {
            return TermuxPaneIpcServer.Companion.MarkedOutput(
                transcript.substring(contentStart, endIdx).trimEnd('\r', '\n'),
                null
            )
        }
        val rc = transcript.substring(codeStart, suffixIdx).trim().toIntOrNull()
        val body = transcript.substring(contentStart, endIdx).trimEnd('\r', '\n')
        return TermuxPaneIpcServer.Companion.MarkedOutput(body, rc)
    }

    fun tailLines(text: String, maxLines: Int): String {
        if (text.isEmpty() || maxLines <= 0) return ""
        var end = text.length
        while (end > 0 && (text[end - 1] == '\n' || text[end - 1] == '\r')) {
            end--
        }
        if (end == 0) return ""
        var count = 1
        var scan = end - 1
        var start = 0
        while (scan >= 0) {
            if (text[scan] == '\n') {
                if (count >= maxLines) {
                    start = scan + 1
                    break
                }
                count++
            }
            scan--
        }
        val slice = text.substring(start, end)
        if (slice.indexOf('\r') < 0) return slice
        val lines = slice.split('\n')
        return lines.joinToString("\n") { it.trimEnd('\r') }
    }
}
