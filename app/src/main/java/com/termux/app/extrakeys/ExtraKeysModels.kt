package com.termux.app.extrakeys

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.termux.R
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

enum class MacroPresetGroup(@StringRes val labelRes: Int, val label: String) {
    SHELL_CONTROL(R.string.extra_keys_preset_group_shell, "Control & Navigation"),
    TMUX(R.string.extra_keys_preset_group_tmux, "Tmux"),
    EDITOR(R.string.extra_keys_preset_group_editor, "Vim & Nano"),
    COMMANDS(R.string.extra_keys_preset_group_commands, "Actions & Commands")
}

enum class MacroBuilderKeyGroup(@StringRes val labelRes: Int, val label: String) {
    MODIFIERS(R.string.extra_keys_builder_group_modifiers, "Modifiers & Controls"),
    TERMUX(R.string.extra_keys_builder_group_termux, "Termux Actions"),
    FUNCTION(R.string.extra_keys_builder_group_function, "F1–F12"),
    NAVIGATION(R.string.extra_keys_builder_group_navigation, "Navigation"),
    LETTERS(R.string.extra_keys_builder_group_letters, "Letters a–z"),
    SYMBOLS(R.string.extra_keys_builder_group_symbols, "Symbols")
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
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
    val label: String,
    val description: String
) {
    DEFAULT("default", R.string.extra_keys_style_default, R.string.extra_keys_style_default_desc, "Default", "Standard Termux symbol & text mix"),
    ARROWS_ALL("arrows-all", R.string.extra_keys_style_arrows_all, R.string.extra_keys_style_arrows_all_desc, "Arrows All", "Use arrow/symbol icons for all special keys"),
    ARROWS_ONLY("arrows-only", R.string.extra_keys_style_arrows_only, R.string.extra_keys_style_arrows_only_desc, "Arrows Only", "Use icons for arrow keys only"),
    ALL("all", R.string.extra_keys_style_all, R.string.extra_keys_style_all_desc, "All Symbols", "Full ISO symbols & arrows"),
    NONE("none", R.string.extra_keys_style_none, R.string.extra_keys_style_none_desc, "Text Only", "Show all keys as plain text")
}

enum class ExtraKeysLayoutPreset(
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
    val title: String,
    val subtitle: String,
    val json: String
) {
    DEFAULT(
        titleRes = R.string.extra_keys_layout_default_title,
        subtitleRes = R.string.extra_keys_layout_default_sub,
        title = "Default Termux",
        subtitle = "Standard 2-row Termux layout",
        json = TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS
    ),
    DEVELOPER(
        titleRes = R.string.extra_keys_layout_dev_title,
        subtitleRes = R.string.extra_keys_layout_dev_sub,
        title = "Coding & Tmux",
        subtitle = "Ctrl, /, |, ~, and swipe-up macro shortcuts",
        json = """[["DRAWER","ESC",{"key":"-","popup":"|"},{"key":"/","popup":"~"},{"key":"CTRL","popup":{"macro":"CTRL c","display":"^C"}},"UP","HOME",{"key":"PGUP","popup":{"macro":"clear ENTER","display":"clr"}}],["KEYBOARD","TAB","ALT",{"key":"QUOTE","popup":"APOSTROPHE"},"LEFT","DOWN","RIGHT","PGDN"]]"""
    ),
    FUNCTION_ROW(
        titleRes = R.string.extra_keys_layout_fn_title,
        subtitleRes = R.string.extra_keys_layout_fn_sub,
        title = "Keyboard + F1–F12",
        subtitle = "3 rows with F1–F12 for htop, mc, gdb",
        json = """[["F1","F2","F3","F4","F5","F6","F7","F8","F9","F10","F11","F12"],["ESC","CTRL","ALT","TAB","HOME","UP","END","PGUP"],["KEYBOARD","-","/","|","LEFT","DOWN","RIGHT","PGDN"]]"""
    ),
    COMPACT(
        titleRes = R.string.extra_keys_layout_compact_title,
        subtitleRes = R.string.extra_keys_layout_compact_sub,
        title = "Compact 1-Row",
        subtitle = "Single compact row of essential keys",
        json = """[["ESC","CTRL","ALT","TAB",{"key":"-","popup":"|"},"LEFT","DOWN","UP","RIGHT","ENTER"]]"""
    ),
    POWER_MACROS(
        titleRes = R.string.extra_keys_layout_macros_title,
        subtitleRes = R.string.extra_keys_layout_macros_sub,
        title = "Combos & Macros",
        subtitle = "Ready-to-use macro row (^C, ^Z, :wq, tmux, Paste+↵)",
        json = """[[{"macro":"CTRL c","display":"^C"},{"macro":"CTRL z","display":"^Z"},{"macro":"CTRL r","display":"^R"},{"macro":"PASTE ENTER","display":"⎘↵"},{"macro":"ESC :wq ENTER","display":":wq"},{"key":"CTRL","popup":{"macro":"CTRL b d","display":"detach"}},"UP","PGUP"],["KEYBOARD","ESC","TAB","ALT",{"key":"-","popup":"|"},{"key":"/","popup":"~"},"LEFT","DOWN","RIGHT","PGDN"]]"""
    )
}

object ExtraKeyCatalog {
    val macroPresets: List<SwipeUpMacroPreset> = listOf(
        // Control & Navigation
        SwipeUpMacroPreset("Ctrl+C (^C)", "Interrupt active process (SIGINT)", EditableExtraKeySpec("CTRL c", isMacro = true, display = "^C"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+D (^D)", "EOF / exit shell", EditableExtraKeySpec("CTRL d", isMacro = true, display = "^D"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+Z (^Z)", "Suspend process to background", EditableExtraKeySpec("CTRL z", isMacro = true, display = "^Z"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+L (^L)", "Clear terminal screen", EditableExtraKeySpec("CTRL l", isMacro = true, display = "^L"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+R (^R)", "Search command history", EditableExtraKeySpec("CTRL r", isMacro = true, display = "^R"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+U (^U)", "Delete to start of line", EditableExtraKeySpec("CTRL u", isMacro = true, display = "^U"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+K (^K)", "Delete to end of line", EditableExtraKeySpec("CTRL k", isMacro = true, display = "^K"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+W (^W)", "Delete previous word", EditableExtraKeySpec("CTRL w", isMacro = true, display = "^W"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+A", "Move to start of line", EditableExtraKeySpec("CTRL a", isMacro = true, display = "^A"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+E", "Move to end of line", EditableExtraKeySpec("CTRL e", isMacro = true, display = "^E"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Ctrl+← Word", "Jump one word left", EditableExtraKeySpec("CTRL LEFT", isMacro = true, display = "^←"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Ctrl+→ Word", "Jump one word right", EditableExtraKeySpec("CTRL RIGHT", isMacro = true, display = "^→"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),
        SwipeUpMacroPreset("Alt+B", "Backward one word (readline)", EditableExtraKeySpec("ALT b", isMacro = true, display = "M-b"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Alt+F", "Forward one word (readline)", EditableExtraKeySpec("ALT f", isMacro = true, display = "M-f"), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Alt+.", "Insert last argument", EditableExtraKeySpec("ALT .", isMacro = true, display = "M-."), MacroPresetGroup.SHELL_CONTROL),
        SwipeUpMacroPreset("Shift+Tab", "Previous autocomplete item", EditableExtraKeySpec("SHIFT TAB", isMacro = true, display = "⇧↹"), MacroPresetGroup.SHELL_CONTROL, isPopular = true),

        // Tmux
        SwipeUpMacroPreset("Tmux Prefix", "Send Ctrl+B", EditableExtraKeySpec("CTRL b", isMacro = true, display = "tmux"), MacroPresetGroup.TMUX, isPopular = true),
        SwipeUpMacroPreset("Tmux Detach", "Send Ctrl+B then d", EditableExtraKeySpec("CTRL b d", isMacro = true, display = "detach"), MacroPresetGroup.TMUX, isPopular = true),
        SwipeUpMacroPreset("Tmux Split |", "Split pane horizontally (Ctrl+B %)", EditableExtraKeySpec("CTRL b %", isMacro = true, display = "sp|"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Split -", "Split pane vertically (Ctrl+B \")", EditableExtraKeySpec("CTRL b QUOTE", isMacro = true, display = "sp-"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux New Window", "New window (Ctrl+B c)", EditableExtraKeySpec("CTRL b c", isMacro = true, display = "t+w"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Next", "Next window (Ctrl+B n)", EditableExtraKeySpec("CTRL b n", isMacro = true, display = "t→"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Prev", "Previous window (Ctrl+B p)", EditableExtraKeySpec("CTRL b p", isMacro = true, display = "t←"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Zoom", "Toggle pane zoom (Ctrl+B z)", EditableExtraKeySpec("CTRL b z", isMacro = true, display = "zoom"), MacroPresetGroup.TMUX),
        SwipeUpMacroPreset("Tmux Copy", "Copy/scroll mode (Ctrl+B [)", EditableExtraKeySpec("CTRL b [", isMacro = true, display = "t-cp"), MacroPresetGroup.TMUX),

        // Vim & Nano
        SwipeUpMacroPreset("Vim :wq", "ESC then :wq + Enter", EditableExtraKeySpec("ESC :wq ENTER", isMacro = true, display = ":wq"), MacroPresetGroup.EDITOR, isPopular = true),
        SwipeUpMacroPreset("Vim :q!", "Force quit without saving", EditableExtraKeySpec("ESC :q! ENTER", isMacro = true, display = ":q!"), MacroPresetGroup.EDITOR),
        SwipeUpMacroPreset("Vim :w", "Save file in Vim", EditableExtraKeySpec("ESC :w ENTER", isMacro = true, display = ":w"), MacroPresetGroup.EDITOR),
        SwipeUpMacroPreset("Nano Save", "Ctrl+O then Enter", EditableExtraKeySpec("CTRL o ENTER", isMacro = true, display = "^O"), MacroPresetGroup.EDITOR),
        SwipeUpMacroPreset("Nano Exit", "Exit Nano (Ctrl+X)", EditableExtraKeySpec("CTRL x", isMacro = true, display = "^X"), MacroPresetGroup.EDITOR),

        // Actions & Commands
        SwipeUpMacroPreset("Paste + Enter", "Paste clipboard then Enter", EditableExtraKeySpec("PASTE ENTER", isMacro = true, display = "⎘↵"), MacroPresetGroup.COMMANDS, isPopular = true),
        SwipeUpMacroPreset("Clear", "Run clear command", EditableExtraKeySpec("clear ENTER", isMacro = true, display = "clr"), MacroPresetGroup.COMMANDS, isPopular = true),
        SwipeUpMacroPreset("ls -la", "Detailed file listing", EditableExtraKeySpec("ls SPACE -la ENTER", isMacro = true, display = "ls-la"), MacroPresetGroup.COMMANDS),
        SwipeUpMacroPreset("git status", "Check Git repository status", EditableExtraKeySpec("git SPACE status ENTER", isMacro = true, display = "git st"), MacroPresetGroup.COMMANDS, isPopular = true),
        SwipeUpMacroPreset("cd ..", "Go up one directory", EditableExtraKeySpec("cd SPACE .. ENTER", isMacro = true, display = "cd.."), MacroPresetGroup.COMMANDS),
        SwipeUpMacroPreset("Pipe (|)", "Single pipe character", EditableExtraKeySpec("|", isMacro = false), MacroPresetGroup.COMMANDS),
        SwipeUpMacroPreset("Tilde (~)", "Home tilde character", EditableExtraKeySpec("~", isMacro = false), MacroPresetGroup.COMMANDS)
    )

    val swipeUpPresets: List<SwipeUpMacroPreset>
        get() = macroPresets

    val allTemplates: List<PaletteKeyTemplate> = buildList {
        // Modifiers & Controls
        add(PaletteKeyTemplate("CTRL", description = "Ctrl modifier", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("ALT", description = "Alt / Meta modifier", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("SHIFT", description = "Shift modifier", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("FN", description = "Fn modifier", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("ESC", description = "Escape", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("TAB", description = "Tab / Autocomplete", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("ENTER", description = "Enter / Return", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("SPACE", customDisplay = "␣", description = "Space", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("BKSP", description = "Backspace", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("DEL", description = "Delete", category = ExtraKeyCategory.MODIFIERS))
        add(PaletteKeyTemplate("INS", description = "Insert", category = ExtraKeyCategory.MODIFIERS))

        // Navigation
        add(PaletteKeyTemplate("LEFT", description = "Left arrow", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("DOWN", description = "Down arrow", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("UP", description = "Up arrow", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("RIGHT", description = "Right arrow", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("HOME", description = "Line start / Home", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("END", description = "Line end / End", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("PGUP", description = "Page Up", category = ExtraKeyCategory.NAVIGATION))
        add(PaletteKeyTemplate("PGDN", description = "Page Down", category = ExtraKeyCategory.NAVIGATION))

        // F1-F12 keys
        for (index in 1..12) {
            add(PaletteKeyTemplate("F$index", description = "Function key F$index", category = ExtraKeyCategory.FUNCTION))
        }

        // Termux Actions & Special Aliases
        add(PaletteKeyTemplate("DRAWER", description = "Session drawer", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("SPLIT", description = "Split / Multi-window", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("KEYBOARD", description = "Toggle keyboard", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("PASTE", description = "Paste clipboard", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("SCROLL", description = "Toggle scroll", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("QUOTE", description = "Quote (\")", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("APOSTROPHE", description = "Apostrophe (')", category = ExtraKeyCategory.TERMUX))
        add(PaletteKeyTemplate("BACKSLASH", description = "Backslash (\\)", category = ExtraKeyCategory.TERMUX))

        // Symbols & Coding
        val symbols = listOf(
            "-" to "Minus",
            "/" to "Slash",
            "|" to "Pipe",
            "~" to "Tilde",
            "$" to "Dollar",
            "&" to "Ampersand",
            "*" to "Asterisk",
            "(" to "Paren (",
            ")" to "Paren )",
            "[" to "Bracket [",
            "]" to "Bracket ]",
            "{" to "Brace {",
            "}" to "Brace }",
            "<" to "Less than <",
            ">" to "Greater than >",
            "=" to "Equals =",
            "+" to "Plus",
            "_" to "Underscore",
            ":" to "Colon",
            ";" to "Semicolon",
            "`" to "Backtick",
            "?" to "Question",
            "!" to "Exclamation",
            "@" to "At",
            "#" to "Hash",
            "%" to "Percent",
            "^" to "Caret",
            "." to "Dot",
            "," to "Comma"
        )
        for ((sym, desc) in symbols) {
            add(PaletteKeyTemplate(sym, description = desc, category = ExtraKeyCategory.SYMBOLS))
        }

        // Multi-Key Macro Presets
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
            description = "Letter $ch",
            category = ExtraKeyCategory.SYMBOLS
        )
    }

    private val templatesByCategory: Map<ExtraKeyCategory, List<PaletteKeyTemplate>> =
        allTemplates.groupBy { it.category }

    fun templatesFor(category: ExtraKeyCategory): List<PaletteKeyTemplate> =
        templatesByCategory[category].orEmpty()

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
    val upper = trimmed.uppercase(java.util.Locale.ROOT)
    if (upper in MACRO_MODIFIER_TOKENS) return true
    val aliased = ExtraKeysConstants.CONTROL_CHARS_ALIASES[trimmed]
        ?: ExtraKeysConstants.CONTROL_CHARS_ALIASES[upper]
    return aliased != null && aliased in MACRO_MODIFIER_TOKENS
}

private val MACRO_WHITESPACE_REGEX = Regex("\\s+")

fun parseMacroTokens(raw: String): List<String> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return emptyList()
    return trimmed.split(MACRO_WHITESPACE_REGEX)
}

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

fun EditableExtraKeySpec.validate(context: Context? = null): String? {
    val normalized = normalizeSpecValue(value, isMacro)
    if (normalized.isEmpty()) {
        return context?.getString(R.string.extra_keys_error_empty_value)
            ?: "Key or macro value cannot be empty"
    }
    if (hasDanglingTrailingModifier(copy(value = normalized))) {
        val lastToken = parseMacroTokens(normalized).last()
        return context?.getString(R.string.extra_keys_error_dangling_modifier, lastToken)
            ?: "Trailing modifier ($lastToken) requires a paired key (e.g. CTRL c, CTRL F2), or switch to Single Key"
    }
    return null
}

fun MutableList<MutableList<EditableExtraKey>>.toImmutableRows(): List<List<EditableExtraKey>> =
    map { row -> row.toList() }
