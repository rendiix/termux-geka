package com.termux.app.ui.terminal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.UUID

data class TerminalSnippet(
    val id: String,
    val title: String,
    val command: String,
    val openInNewSession: Boolean = false
)

object TerminalSnippetsRepository {

    const val SNIPPETS_FILE_NAME = "terminal_snippets.json"

    fun defaultFile(context: Context): File = File(context.filesDir, SNIPPETS_FILE_NAME)

    fun defaultSnippets(): List<TerminalSnippet> = listOf(
        TerminalSnippet(
            id = "builtin-sysinfo",
            title = "System Info",
            command = "uname -a && uptime"
        ),
        TerminalSnippet(
            id = "builtin-pkg-update",
            title = "Update Packages",
            command = "pkg update && pkg upgrade"
        ),
        TerminalSnippet(
            id = "builtin-disk-usage",
            title = "Disk Usage",
            command = "df -h"
        ),
        TerminalSnippet(
            id = "builtin-processes",
            title = "Running Processes",
            command = "ps aux"
        )
    )

    fun load(file: File): List<TerminalSnippet> {
        if (!file.isFile || !file.canRead()) {
            return defaultSnippets()
        }
        return try {
            val raw = file.readText(StandardCharsets.UTF_8)
            val arr = JSONArray(raw)
            val out = ArrayList<TerminalSnippet>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                val title = obj.optString("title").trim()
                val command = obj.optString("command").trim()
                if (id.isEmpty() || title.isEmpty() || command.isEmpty()) continue
                out.add(
                    TerminalSnippet(
                        id = id,
                        title = title,
                        command = command,
                        openInNewSession = obj.optBoolean("openInNewSession", false)
                    )
                )
            }
            out
        } catch (_: Throwable) {
            defaultSnippets()
        }
    }

    fun save(file: File, snippets: List<TerminalSnippet>) {
        file.parentFile?.mkdirs()
        val arr = JSONArray()
        for (item in snippets) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("command", item.command)
                    put("openInNewSession", item.openInNewSession)
                }
            )
        }
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(arr.toString(2), StandardCharsets.UTF_8)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString(2), StandardCharsets.UTF_8)
            tmp.delete()
        }
    }

    fun add(
        file: File,
        title: String,
        command: String,
        openInNewSession: Boolean = false
    ): List<TerminalSnippet> {
        val cleanTitle = title.trim()
        val cleanCommand = command.trim()
        if (cleanTitle.isEmpty() || cleanCommand.isEmpty()) {
            return load(file)
        }
        val current = load(file).toMutableList()
        current.add(
            0,
            TerminalSnippet(
                id = UUID.randomUUID().toString(),
                title = cleanTitle,
                command = cleanCommand,
                openInNewSession = openInNewSession
            )
        )
        save(file, current)
        return current
    }

    fun delete(file: File, id: String): List<TerminalSnippet> {
        val updated = load(file).filterNot { it.id == id }
        save(file, updated)
        return updated
    }
}
