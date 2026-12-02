package com.termux.app.extrakeys

import androidx.compose.runtime.Immutable
import com.termux.shared.termux.extrakeys.ExtraKeysConstants
import com.termux.shared.termux.extrakeys.ExtraKeysInfo
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import java.util.UUID

/**
 * Editable definition for either a primary tap action or a swipe-up popup action.
 */
@Immutable
data class EditableExtraKeySpec(
    val value: String,
    val isMacro: Boolean = false,
    val display: String? = null
)

/**
 * Editable cell inside the extra keys grid. Each cell owns a stable [id] for
 * Compose keys and drag-and-drop hit-testing.
 */
@Immutable
data class EditableExtraKey(
    val id: String = UUID.randomUUID().toString(),
    val tap: EditableExtraKeySpec,
    val popup: EditableExtraKeySpec? = null
)

enum class ExtraKeyCategory {
    MODIFIERS,
    NAVIGATION,
    FUNCTION,
    TERMUX,
    MACROS,
    SYMBOLS
}

enum class MacroPresetGroup(val label: String) {
    SHELL_CONTROL("Kontrol & Navigasi"),
    TMUX("Tmux"),
    EDITOR("Vim & Nano"),
    COMMANDS("Aksi & Command")
}

enum class MacroBuilderKeyGroup(val label: String) {
    MODIFIERS("Modifier & Kontrol"),
    TERMUX("Aksi Termux"),
    FUNCTION("F1–F12"),
    NAVIGATION("Navigasi"),
    LETTERS("Huruf a–z"),
    SYMBOLS("Simbol")
}

@Immutable
data class PaletteKeyTemplate(
    val key: String,
    val isMacro: Boolean = false,
    val customDisplay: String? = null,
    val defaultPopup: EditableExtraKeySpec? = null,
    val description: String,
    val category: ExtraKeyCategory
)

@Immutable
data class SwipeUpMacroPreset(
    val title: String,
    val subtitle: String,
    val spec: EditableExtraKeySpec,
    val group: MacroPresetGroup = MacroPresetGroup.SHELL_CONTROL,
    val isPopular: Boolean = false
)

enum class ExtraKeysStyleOption(
    val styleId: String,
    val label: String,
    val description: String
) {
    DEFAULT("default", "Default", "Kombinasi simbol & teks standar Termux"),
    ARROWS_ALL("arrows-all", "Arrows All", "Semua tombol spesial memakai ikon panah/simbol"),
    ARROWS_ONLY("arrows-only", "Arrows Only", "Hanya tombol panah yang memakai ikon"),
    ALL("all", "All Symbols", "Gaya simbol lengkap ISO + panah"),
    NONE("none", "Text Only", "Tampilkan semua tombol sebagai teks mentah")
}

enum class ExtraKeysLayoutPreset(
    val title: String,
    val subtitle: String,
    val json: String
) {
    DEFAULT(
        title = "Default Termux",
        subtitle = "2 baris standar bawaan Termux",
        json = TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS
    ),
    DEVELOPER(
        title = "Coding & Tmux",
        subtitle = "Lengkap dengan Ctrl, /, |, ~, dan shortcut makro swipe-up",
        json = """[["DRAWER","ESC",{"key":"-","popup":"|"},{"key":"/","popup":"~"},{"key":"CTRL","popup":{"macro":"CTRL c","display":"^C"}},"UP","HOME",{"key":"PGUP","popup":{"macro":"clear ENTER","display":"clr"}}],["KEYBOARD","TAB","ALT",{"key":"QUOTE","popup":"APOSTROPHE"},"LEFT","DOWN","RIGHT","PGDN"]]"""
    ),
    FUNCTION_ROW(
        title = "Keyboard + F1–F12",
        subtitle = "3 baris lengkap termasuk F1–F12 untuk htop, mc, gdb",
        json = """[["F1","F2","F3","F4","F5","F6","F7","F8","F9","F10","F11","F12"],["ESC","CTRL","ALT","TAB","HOME","UP","END","PGUP"],["KEYBOARD","-","/","|","LEFT","DOWN","RIGHT","PGDN"]]"""
    ),
    COMPACT(
        title = "Ringkas 1 Baris",
        subtitle = "Hemat ruang layar, fokus tombol penting",
        json = """[["ESC","CTRL","ALT","TAB",{"key":"-","popup":"|"},"LEFT","DOWN","UP","RIGHT","ENTER"]]"""
    ),
    POWER_MACROS(
        title = "Kombinasi & Makro",
        subtitle = "Baris makro siap pakai (^C, ^Z, :wq, tmux, Paste+↵) + navigasi",
        json = """[[{"macro":"CTRL c","display":"^C"},{"macro":"CTRL z","display":"^Z"},{"macro":"CTRL r","display":"^R"},{"macro":"PASTE ENTER","display":"⎘↵"},{"macro":"ESC :wq ENTER","display":":wq"},{"key":"CTRL","popup":{"macro":"CTRL b d","display":"detach"}},"UP","PGUP"],["KEYBOARD","ESC","TAB","ALT",{"key":"-","popup":"|"},{"key":"/","popup":"~"},"LEFT","DOWN","RIGHT","PGDN"]]"""
    )
}

object ExtraKeyCatalog {
    val macroPresets: List<SwipeUpMacroPreset> = listOf(
        // Kontrol & Navigasi
        SwipeUpMacroPreset("Ctrl+C (^C)", "Hentikan proses aktif (SIGINT)", EditableExtraKeySpec("CTRL c", isMacro = true, display = "^C"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+D (^D)", "EOF / keluar shell", EditableExtraKeySpec("CTRL d", isMacro = true, display = "^D"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+Z (^Z)", "Suspend proses ke background", EditableExtraKeySpec("CTRL z", isMacro = true, display = "^Z"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+L (^L)", "Bersihkan layar terminal", EditableExtraKeySpec("CTRL l", isMacro = true, display = "^L"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+R (^R)", "Cari riwayat command", EditableExtraKeySpec("CTRL r", isMacro = true, display = "^R"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+U (^U)", "Hapus teks ke awal baris", EditableExtraKeySpec("CTRL u", isMacro = true, display = "^U"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+K (^K)", "Hapus teks ke akhir baris", EditableExtraKeySpec("CTRL k", isMacro = true, display = "^K"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+W (^W)", "Hapus 1 kata ke belakang", EditableExtraKeySpec("CTRL w", isMacro = true, display = "^W"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+A", "Pindah ke awal baris", EditableExtraKeySpec("CTRL a", isMacro = true, display = "^A"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+E", "Pindah ke akhir baris", EditableExtraKeySpec("CTRL e", isMacro = true, display = "^E"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+← Kata", "Lompat 1 kata ke kiri", EditableExtraKeySpec("CTRL LEFT", isMacro = true, display = "^←"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+→ Kata", "Lompat 1 kata ke kanan", EditableExtraKeySpec("CTRL RIGHT", isMacro = true, display = "^→"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Alt+B", "Mundur 1 kata (readline)", EditableExtraKeySpec("ALT b", isMacro = true, display = "M-b"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Alt+F", "Maju 1 kata (readline)", EditableExtraKeySpec("ALT f", isMacro = true, display = "M-f"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Alt+.", "Sisipkan argumen terakhir", EditableExtraKeySpec("ALT .", isMacro = true, display = "M-."), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Shift+Tab", "Mundur item autocomplete", EditableExtraKeySpec("SHIFT TAB", isMacro = true, display = "⇧↹"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),

        // Tmux
        SwipeUpMacroPreset("Tmux Prefix", "Kirim Ctrl+B", EditableExtraKeySpec("CTRL b", isMacro = true, display = "tmux"), MacroPresetGroup.TMUX, isPopular = true),
        SwipeUpMacroPreset("Tmux Detach", "Kirim Ctrl+B lalu d", EditableExtraKeySpec("CTRL b d", isMacro = true, display = "detach"), MacroPresetGroup.TMUX, isPopular = true),
        SwipeUpMacroPreset("Tmux Split |", "Split panel kanan (Ctrl+B %)", EditableExtraKeySpec("CTRL b %", isMacro = true, display = "sp|"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Split -", "Split panel bawah (Ctrl+B \")", EditableExtraKeySpec("CTRL b QUOTE", isMacro = true, display = "sp-"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Tab Baru", "Window baru (Ctrl+B c)", EditableExtraKeySpec("CTRL b c", isMacro = true, display = "t+w"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Next", "Window berikutnya (Ctrl+B n)", EditableExtraKeySpec("CTRL b n", isMacro = true, display = "t→"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Prev", "Window sebelumnya (Ctrl+B p)", EditableExtraKeySpec("CTRL b p", isMacro = true, display = "t←"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Zoom", "Zoom panel aktif (Ctrl+B z)", EditableExtraKeySpec("CTRL b z", isMacro = true, display = "zoom"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Copy", "Mode scroll/copy (Ctrl+B [)", EditableExtraKeySpec("CTRL b [", isMacro = true, display = "t-cp"), MacroPresetGroup.TMUX),

        // Vim & Nano
        SwipeUpMacroPreset("Vim :wq", "ESC lalu :wq + Enter", EditableExtraKeySpec("ESC :wq ENTER", isMacro = true, display = ":wq"), MacroPresetGroup.EDITOR, isPopular = true),
        SwipeUpMacroPreset("Vim :q!", "Keluar paksa tanpa simpan", EditableExtraKeySpec("ESC :q! ENTER", isMacro = true, display = ":q!"), MacroPresetGroup.EDITOR),
        SwipeUpMacroPreset("Vim :w", "Simpan file di Vim", EditableExtraKeySpec("ESC :w ENTER", isMacro = true, display = ":w"), MacroPresetGroup.EDITOR),
        SwipeUpMacroPreset("Nano Save", "Ctrl+O lalu Enter", EditableExtraKeySpec("CTRL o ENTER", isMacro = true, display = "^O"), MacroPresetGroup.EDITOR),
        SwipeUpMacroPreset("Nano Exit", "Keluar Nano (Ctrl+X)", EditableExtraKeySpec("CTRL x", isMacro = true, display = "^X"), MacroPresetGroup.EDITOR),

        // Aksi & Command
        SwipeUpMacroPreset("Paste + Enter", "Tempel clipboard lalu Enter", EditableExtraKeySpec("PASTE ENTER", isMacro = true, display = "⎘↵"), MacroPresetGroup.COMMANDS, isPopular = true),
        SwipeUpMacroPreset("Clear", "Jalankan perintah clear", EditableExtraKeySpec("clear ENTER", isMacro = true, display = "clr"), MacroPresetGroup.COMMANDS, isPopular = true),
        SwipeUpMacroPreset("ls -la", "Daftar file detail", EditableExtraKeySpec("ls SPACE -la ENTER", isMacro = true, display = "ls-la"), MacroPresetGroup.COMMANDS),
        SwipeUpMacroPreset("git status", "Cek status repositori Git", EditableExtraKeySpec("git SPACE status ENTER", isMacro = true, display = "git st"), MacroPresetGroup.COMMANDS, isPopular = true),
        SwipeUpMacroPreset("cd ..", "Naik satu direktori", EditableExtraKeySpec("cd SPACE .. ENTER", isMacro = true, display = "cd.."), MacroPresetGroup.COMMANDS),
        SwipeUpMacroPreset("Pipe (|)", "Karakter pipe tunggal", EditableExtraKeySpec("|", isMacro = false), MacroPresetGroup.COMMANDS),
        SwipeUpMacroPreset("Tilde (~)", "Karakter home tilde", EditableExtraKeySpec("~", isMacro = false), MacroPresetGroup.COMMANDS)
    )

    val swipeUpPresets: List<SwipeUpMacroPreset>
        get() = macroPresets

    val allTemplates: List<PaletteKeyTemplate> = buildList {
        // Modifier & Kontrol
        add(PaletteKeyTemplate("CTRL", description = "Modifier Ctrl", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("ALT", description = "Modifier Alt / Meta", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("SHIFT", description = "Modifier Shift", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("FN", description = "Modifier Fn", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("ESC", description = "Escape", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("TAB", description = "Tab / Autocomplete", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("ENTER", description = "Enter / Return", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("SPACE", customDisplay = "␣", description = "Spasi", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("BKSP", description = "Backspace", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("DEL", description = "Delete", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("INS", description = "Insert", category = ExtraKeyCategory.MODIFIERS))

        // Navigasi
        add(PaletteKeyTemplate("LEFT", description = "Panah kiri", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("DOWN", description = "Panah bawah", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("UP", description = "Panah atas", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("RIGHT", description = "Panah kanan", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("HOME", description = "Awal baris / Home", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("END", description = "Akhir baris / End", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("PGUP", description = "Page Up", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("PGDN", description = "Page Down", category = ExtraKeyCategory.NAVIGATION))

        // Tombol F1-F12
        for (index in 1..12) {
            add(PaletteKeyTemplate("F$index", description = "Tombol fungsi F$index", category = ExtraKeyCategory.FUNCTION))
        }

        // Aksi Termux & Alias Spesial
        add(PaletteKeyTemplate("DRAWER", description = "Drawer sesi", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("SPLIT", description = "Split / Multi-window", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("KEYBOARD", description = "Toggle keyboard", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("PASTE", description = "Tempel clipboard", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("SCROLL", description = "Toggle scroll", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("QUOTE", description = "Kutipan (\")", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("APOSTROPHE", description = "Kutipan (')", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("BACKSLASH", description = "Backslash (\\)", category = ExtraKeyCategory.TERMUX))

        // Simbol & Coding
        val symbols = listOf(
            "-" to "Minus",
            "/" to "Slash",
            "|" to "Pipe",
            "~" to "Tilde",
            "$" to "Dollar",
            "&" to "Ampersand",
            "*" to "Asterisk",
            "(" to "Kurung (",
            ")" to "Kurung )",
            "[" to "Siku [",
            "]" to "Siku ]",
            "{" to "Kurawal {",
            "}" to "Kurawal }",
            "<" to "Input <",
            ">" to "Output >",
            "=" to "Sama =",
            "+" to "Tambah",
            "_" to "Underscore",
            ":" to "Titik dua",
            ";" to "Titik koma",
            "`" to "Backtick",
            "?" to "Tanya",
            "!" to "Seru",
            "@" to "At",
            "#" to "Hash",
            "%" to "Persen",
            "^" to "Caret",
            "." to "Titik",
            "," to "Koma"
        )
        for ((sym, desc) in symbols) {
            add(PaletteKeyTemplate(sym, description = desc, category = ExtraKeyCategory.SYMBOLS))
        }

        // Preset Makro Multi-Tombol
        for (preset in macroPresets) {
            if (preset.spec.isMacro) {
                add(
                    PaletteKeyTemplate(
                        key = preset.spec.value,
                        isMacro = true,
                        customDisplay = preset.spec.display,
                        description = preset.title,
                        category = ExtraKeyCategory.MACROS
                    )
                )
            }
        }
    }

    private val letterTemplates: List<PaletteKeyTemplate> = ('a'..'z').map { ch ->
        PaletteKeyTemplate(
            key = ch.toString(),
            description = "Huruf $ch",
            category = ExtraKeyCategory.SYMBOLS
        )
    }

    fun templatesFor(category: ExtraKeyCategory): List<PaletteKeyTemplate> =
        allTemplates.filter { it.category == category }

    fun builderKeysFor(group: MacroBuilderKeyGroup): List<PaletteKeyTemplate> = when (group) {
        MacroBuilderKeyGroup.MODIFIERS -> templatesFor(ExtraKeyCategory.MODIFIERS)
        MacroBuilderKeyGroup.TERMUX -> templatesFor(ExtraKeyCategory.TERMUX)
        MacroBuilderKeyGroup.FUNCTION -> templatesFor(ExtraKeyCategory.FUNCTION)
        MacroBuilderKeyGroup.NAVIGATION -> templatesFor(ExtraKeyCategory.NAVIGATION)
        MacroBuilderKeyGroup.LETTERS -> letterTemplates
        MacroBuilderKeyGroup.SYMBOLS -> templatesFor(ExtraKeyCategory.SYMBOLS)
    }
}

val MACRO_MODIFIER_TOKENS: Set<String> = setOf(
    "CTRL", "CONTROL", "ALT", "SHIFT", "SHFT", "FN", "FUNCTION"
)

fun isModifierToken(token: String): Boolean {
    val trimmed = token.trim()
    if (trimmed.isEmpty()) return false
    val upper = trimmed.uppercase()
    if (upper in MACRO_MODIFIER_TOKENS) return true
    val aliased = ExtraKeysConstants.CONTROL_CHARS_ALIASES[trimmed]
        ?: ExtraKeysConstants.CONTROL_CHARS_ALIASES[upper]
    return aliased != null && aliased in MACRO_MODIFIER_TOKENS
}

fun parseMacroTokens(raw: String): List<String> =
    raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

fun normalizeSpecValue(raw: String, isMacro: Boolean): String =
    if (isMacro) parseMacroTokens(raw).joinToString(" ") else raw.trim()

/**
 * Appends a token to the current tap/swipe spec value.
 * Tapping a 1st key keeps the current mode; tapping a 2nd key chains them and enables macro mode.
 */
fun appendMacroToken(currentValue: String, currentIsMacro: Boolean, newToken: String): Pair<String, Boolean> {
    val cleanToken = newToken.trim()
    if (cleanToken.isEmpty()) return currentValue to currentIsMacro
    val existing = if (currentIsMacro) {
        parseMacroTokens(currentValue)
    } else {
        listOfNotNull(currentValue.trim().takeIf { it.isNotEmpty() })
    }
    return if (existing.isEmpty()) {
        cleanToken to currentIsMacro
    } else {
        (existing + cleanToken).joinToString(" ") to true
    }
}

fun removeMacroTokenAt(currentValue: String, index: Int): String {
    val tokens = parseMacroTokens(currentValue)
    if (index !in tokens.indices) return tokens.joinToString(" ")
    return tokens.filterIndexed { i, _ -> i != index }.joinToString(" ")
}

fun popLastMacroToken(currentValue: String): String {
    val tokens = parseMacroTokens(currentValue)
    return if (tokens.isEmpty()) "" else tokens.dropLast(1).joinToString(" ")
}

fun removeMacroTokenWithMode(currentValue: String, index: Int): Pair<String, Boolean> {
    val nextVal = removeMacroTokenAt(currentValue, index)
    return nextVal to (parseMacroTokens(nextVal).size > 1)
}

fun popLastMacroTokenWithMode(currentValue: String): Pair<String, Boolean> {
    val nextVal = popLastMacroToken(currentValue)
    return nextVal to (parseMacroTokens(nextVal).size > 1)
}

fun hasDanglingTrailingModifier(spec: EditableExtraKeySpec): Boolean {
    if (!spec.isMacro) return false
    val tokens = parseMacroTokens(spec.value)
    return tokens.isNotEmpty() && isModifierToken(tokens.last())
}

/**
 * Resolves the human-readable button label for a key spec using Termux's style display map.
 */
fun resolveKeyDisplay(spec: EditableExtraKeySpec, styleId: String): String {
    val custom = spec.display?.trim()
    if (!custom.isNullOrEmpty()) return custom
    val displayMap = ExtraKeysInfo.getCharDisplayMapForStyle(styleId)
    if (spec.isMacro) {
        val tokens = parseMacroTokens(spec.value)
        if (tokens.isEmpty()) return "MACRO"
        return tokens.joinToString(" ") { token ->
            val aliased = ExtraKeysConstants.CONTROL_CHARS_ALIASES[token] ?: token
            displayMap[aliased] ?: aliased
        }
    }
    val aliased = ExtraKeysConstants.CONTROL_CHARS_ALIASES[spec.value] ?: spec.value
    return displayMap[aliased] ?: aliased
}

/**
 * Converts a raw shell command such as `git status` into a Termux extra-keys macro string
 * (`git SPACE status ENTER`), because spaces delimit tokens inside `TerminalExtraKeys`.
 */
fun commandToMacroTokens(command: String, appendEnter: Boolean = true): String {
    val normalized = command.replace("\r\n", "\n").trimEnd('\n', '\r')
    if (normalized.isEmpty()) return ""
    val tokens = mutableListOf<String>()
    val current = StringBuilder()

    fun flushWord() {
        if (current.isNotEmpty()) {
            tokens += current.toString()
            current.clear()
        }
    }

    for (ch in normalized) {
        when (ch) {
            ' ' -> {
                flushWord()
                tokens += "SPACE"
            }
            '\t' -> {
                flushWord()
                tokens += "TAB"
            }
            '\n' -> {
                flushWord()
                tokens += "ENTER"
            }
            else -> current.append(ch)
        }
    }
    flushWord()

    if (appendEnter && tokens.lastOrNull() != "ENTER") {
        tokens += "ENTER"
    }
    return tokens.joinToString(" ")
}

fun EditableExtraKeySpec.validate(): String? {
    val normalized = normalizeSpecValue(value, isMacro)
    if (normalized.isEmpty()) {
        return "Nilai key atau macro tidak boleh kosong"
    }
    if (hasDanglingTrailingModifier(copy(value = normalized))) {
        val lastToken = parseMacroTokens(normalized).last()
        return "Modifier ($lastToken) di akhir makro butuh tombol pasangan (misal CTRL c, CTRL F2, ALT LEFT), atau pilih Single Key untuk modifier tunggal"
    }
    return null
}

fun MutableList<MutableList<EditableExtraKey>>.toImmutableRows(): List<List<EditableExtraKey>> =
    map { row -> row.toList() }
