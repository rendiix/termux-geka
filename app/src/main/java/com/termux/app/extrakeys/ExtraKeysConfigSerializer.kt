package com.termux.app.extrakeys

import com.termux.app.settings.TermuxPropertiesRepository
import com.termux.shared.termux.extrakeys.ExtraKeyButton
import com.termux.shared.termux.extrakeys.ExtraKeysConstants
import com.termux.shared.termux.extrakeys.ExtraKeysInfo
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Lossless parser, validator, JSON serializer, and `termux.properties` updater for `extra-keys`.
 */
object ExtraKeysConfigSerializer {

    data class ParseResult(
        val rows: List<List<EditableExtraKey>>,
        val warningMessage: String? = null
    )

    /**
     * Parses raw `extra-keys` property text using [ExtraKeysInfo] so aliases and Termux syntax rules
     * stay 100% consistent with runtime terminal rendering. Falls back to the default layout on error.
     */
    fun parse(rawJson: String?, styleId: String): ParseResult {
        val trimmed = rawJson?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return ParseResult(
                rows = parseValidMatrix(
                    TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS,
                    styleId
                )
            )
        }

        return try {
            // Validate against ExtraKeysInfo first (same parser used by ExtraKeysView).
            ExtraKeysInfo(trimmed, styleId, ExtraKeysConstants.CONTROL_CHARS_ALIASES)
            val rows = parseRawJsonArray(JSONArray(trimmed))
            ParseResult(rows = rows.ifEmpty { listOf(emptyList()) })
        } catch (e: Exception) {
            ParseResult(
                rows = parseValidMatrix(
                    TermuxPropertyConstants.DEFAULT_IVALUE_EXTRA_KEYS,
                    styleId
                ),
                warningMessage = "Previous extra-keys configuration was invalid (${e.message ?: "parse error"}); showing default layout."
            )
        }
    }

    private fun parseValidMatrix(json: String, styleId: String): List<List<EditableExtraKey>> {
        val array = JSONArray(json)
        return parseRawJsonArray(array)
    }

    private fun parseRawJsonArray(matrixJson: JSONArray): List<List<EditableExtraKey>> {
        val rows = ArrayList<List<EditableExtraKey>>(matrixJson.length())
        for (r in 0 until matrixJson.length()) {
            val rawRow = matrixJson.optJSONArray(r)
            if (rawRow == null) {
                // Single cell row form supported by ExtraKeysInfo.
                val cellObj = matrixJson.opt(r)
                if (cellObj != null && cellObj != JSONObject.NULL) {
                    rows.add(listOf(parseCell(cellObj)))
                }
                continue
            }
            val row = ArrayList<EditableExtraKey>(rawRow.length())
            for (c in 0 until rawRow.length()) {
                val cellObj = rawRow.opt(c) ?: continue
                if (cellObj == JSONObject.NULL) continue
                row.add(parseCell(cellObj))
            }
            rows.add(row)
        }
        return rows
    }

    @Throws(JSONException::class)
    private fun parseCell(rawCell: Any): EditableExtraKey {
        return when (rawCell) {
            is String -> EditableExtraKey(
                tap = EditableExtraKeySpec(value = rawCell, isMacro = false, display = null),
                popup = null
            )
            is JSONObject -> {
                val tap = parseSpecObject(rawCell)
                val popupObj = if (rawCell.has(ExtraKeyButton.KEY_POPUP)) rawCell.opt(ExtraKeyButton.KEY_POPUP) else null
                val popup = when (popupObj) {
                    null, JSONObject.NULL -> null
                    is String -> EditableExtraKeySpec(value = popupObj, isMacro = false, display = null)
                    is JSONObject -> parseSpecObject(popupObj)
                    else -> null
                }
                EditableExtraKey(tap = tap, popup = popup)
            }
            else -> throw JSONException("Unsupported extra-key item: $rawCell")
        }
    }

    @Throws(JSONException::class)
    private fun parseSpecObject(obj: JSONObject): EditableExtraKeySpec {
        val hasKey = obj.has(ExtraKeyButton.KEY_KEY_NAME)
        val hasMacro = obj.has(ExtraKeyButton.KEY_MACRO)
        if (hasKey && hasMacro) {
            throw JSONException("Both key and macro cannot be set simultaneously")
        }
        val isMacro = hasMacro
        val value = when {
            hasKey -> obj.getString(ExtraKeyButton.KEY_KEY_NAME)
            hasMacro -> obj.getString(ExtraKeyButton.KEY_MACRO)
            else -> throw JSONException("Missing key or macro attribute")
        }
        val display = if (obj.has(ExtraKeyButton.KEY_DISPLAY_NAME)) {
            obj.optString(ExtraKeyButton.KEY_DISPLAY_NAME, "").takeIf { it.isNotEmpty() }
        } else {
            null
        }
        return EditableExtraKeySpec(value = value, isMacro = isMacro, display = display)
    }

    /**
     * Serializes editable rows into compact valid JSON accepted by [ExtraKeysInfo].
     */
    fun toJson(rows: List<List<EditableExtraKey>>): String {
        val root = JSONArray()
        for (row in rows) {
            if (row.isEmpty()) continue
            val rowArray = JSONArray()
            for (cell in row) {
                rowArray.put(cellToJsonElement(cell))
            }
            root.put(rowArray)
        }
        return root.toString()
    }

    private fun cellToJsonElement(cell: EditableExtraKey): Any {
        val hasDisplay = !cell.tap.display.isNullOrBlank()
        val popup = cell.popup?.takeIf { it.value.isNotBlank() }
        if (!cell.tap.isMacro && !hasDisplay && popup == null) {
            return cell.tap.value
        }

        val obj = JSONObject()
        writeSpecToObject(obj, cell.tap)
        if (popup != null) {
            obj.put(ExtraKeyButton.KEY_POPUP, popupToJsonElement(popup))
        }
        return obj
    }

    private fun popupToJsonElement(popup: EditableExtraKeySpec): Any {
        val hasDisplay = !popup.display.isNullOrBlank()
        if (!popup.isMacro && !hasDisplay) {
            return popup.value
        }
        val obj = JSONObject()
        writeSpecToObject(obj, popup)
        return obj
    }

    private fun writeSpecToObject(obj: JSONObject, spec: EditableExtraKeySpec) {
        val normalized = normalizeSpecValue(spec.value, spec.isMacro)
        if (spec.isMacro) {
            obj.put(ExtraKeyButton.KEY_MACRO, normalized)
        } else {
            obj.put(ExtraKeyButton.KEY_KEY_NAME, normalized)
        }
        val customDisplay = spec.display?.trim()
        if (!customDisplay.isNullOrEmpty()) {
            obj.put(ExtraKeyButton.KEY_DISPLAY_NAME, customDisplay)
        }
    }

    /**
     * Escapes a property value so Java `java.util.Properties.load(...)` reads back the exact string.
     */
    fun escapeForPropertiesValue(rawValue: String): String {
        val sb = StringBuilder(rawValue.length + 16)
        rawValue.forEachIndexed { index, ch ->
            when {
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                index == 0 && ch == ' ' -> sb.append("\\ ")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Replaces or appends `extra-keys` and `extra-keys-style` in an existing `termux.properties`
     * text while preserving comments, blank lines, and unrelated properties (including multiline
     * `\` continuation lines).
     */
    fun upsertPropertiesContent(
        existingContent: String,
        extraKeysJson: String,
        extraKeysStyle: String
    ): String {
        return TermuxPropertiesRepository.upsertPropertiesContent(
            existingContent = existingContent,
            updates = linkedMapOf(
                TermuxPropertyConstants.KEY_EXTRA_KEYS to extraKeysJson,
                TermuxPropertyConstants.KEY_EXTRA_KEYS_STYLE to extraKeysStyle
            )
        )
    }
}
