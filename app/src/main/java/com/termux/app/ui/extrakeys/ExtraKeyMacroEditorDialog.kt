package com.termux.app.ui.extrakeys

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SwipeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.termux.R
import com.termux.app.extrakeys.EditableExtraKeySpec
import com.termux.app.extrakeys.ExtraKeyCatalog
import com.termux.app.extrakeys.MacroBuilderKeyGroup
import com.termux.app.extrakeys.MacroPresetGroup
import com.termux.app.extrakeys.appendMacroToken
import com.termux.app.extrakeys.commandToMacroTokens
import com.termux.app.extrakeys.hasDanglingTrailingModifier
import com.termux.app.extrakeys.isModifierToken
import com.termux.app.extrakeys.normalizeSpecValue
import com.termux.app.extrakeys.parseMacroTokens
import com.termux.app.extrakeys.popLastMacroTokenWithMode
import com.termux.app.extrakeys.removeMacroTokenWithMode
import com.termux.app.extrakeys.resolveKeyDisplay
import com.termux.app.extrakeys.validate
import com.termux.app.ui.components.ExpressiveDialogSurface

private enum class MacroEditTarget {
    TAP,
    SWIPE_UP
}

private enum class MacroSourceTab(@androidx.annotation.StringRes val labelRes: Int) {
    PRESETS(R.string.extra_keys_tab_presets),
    KEYS(R.string.extra_keys_tab_keys),
    MANUAL(R.string.extra_keys_tab_manual)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExtraKeyMacroEditorDialog(
    title: String,
    initialTap: EditableExtraKeySpec,
    initialPopup: EditableExtraKeySpec?,
    styleId: String,
    allCaps: Boolean = true,
    onDismiss: () -> Unit,
    onApply: (EditableExtraKeySpec, EditableExtraKeySpec?) -> Unit
) {
    val context = LocalContext.current
    val tapPrefix = stringResource(R.string.extra_keys_target_tap)
    val swipePrefix = stringResource(R.string.extra_keys_target_swipe)
    var activeTarget by remember(initialTap, initialPopup) { mutableStateOf(MacroEditTarget.TAP) }
    var sourceTab by remember(initialTap) {
        mutableStateOf(
            if (initialTap.value.isBlank()) MacroSourceTab.KEYS else MacroSourceTab.PRESETS
        )
    }

    var tapValue by remember(initialTap) { mutableStateOf(initialTap.value) }
    var tapIsMacro by remember(initialTap) { mutableStateOf(initialTap.isMacro) }
    var tapDisplay by remember(initialTap) { mutableStateOf(initialTap.display.orEmpty()) }

    var swipeEnabled by remember(initialPopup) { mutableStateOf(initialPopup != null) }
    var swipeValue by remember(initialPopup) { mutableStateOf(initialPopup?.value.orEmpty()) }
    var swipeIsMacro by remember(initialPopup) { mutableStateOf(initialPopup?.isMacro ?: true) }
    var swipeDisplay by remember(initialPopup) { mutableStateOf(initialPopup?.display.orEmpty()) }

    var selectedBuilderGroup by remember { mutableStateOf(MacroBuilderKeyGroup.MODIFIERS) }
    var selectedPresetGroup by remember { mutableStateOf<MacroPresetGroup?>(null) }
    var shellCommandDraft by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val activeValue = if (activeTarget == MacroEditTarget.TAP) tapValue else swipeValue
    val activeIsMacro = if (activeTarget == MacroEditTarget.TAP) tapIsMacro else swipeIsMacro
    val activeDisplay = if (activeTarget == MacroEditTarget.TAP) tapDisplay else swipeDisplay

    fun setActiveValue(v: String) {
        if (activeTarget == MacroEditTarget.TAP) tapValue = v else swipeValue = v
    }

    fun setActiveIsMacro(m: Boolean) {
        if (activeTarget == MacroEditTarget.TAP) tapIsMacro = m else swipeIsMacro = m
    }

    fun setActiveDisplay(d: String) {
        if (activeTarget == MacroEditTarget.TAP) tapDisplay = d else swipeDisplay = d
    }

    val previewTapSpec = EditableExtraKeySpec(tapValue, tapIsMacro, tapDisplay.takeIf { it.isNotBlank() })
    val previewSwipeSpec = if (swipeEnabled && swipeValue.isNotBlank()) {
        EditableExtraKeySpec(swipeValue, swipeIsMacro, swipeDisplay.takeIf { it.isNotBlank() })
    } else {
        null
    }

    val tapTokens = remember(tapValue) { parseMacroTokens(tapValue) }
    val swipeTokens = remember(swipeValue) { parseMacroTokens(swipeValue) }
    val activeTokens = if (activeTarget == MacroEditTarget.TAP) tapTokens else swipeTokens
    val activeHasDanglingMod = remember(activeValue, activeIsMacro) {
        hasDanglingTrailingModifier(EditableExtraKeySpec(activeValue, activeIsMacro))
    }

    val filteredPresets = remember(selectedPresetGroup) {
        val g = selectedPresetGroup
        if (g == null) {
            ExtraKeyCatalog.macroPresets.filter { it.isPopular }
        } else {
            ExtraKeyCatalog.macroPresets.filter { it.group == g }
        }
    }
    val builderKeys = remember(selectedBuilderGroup) {
        ExtraKeyCatalog.builderKeysFor(selectedBuilderGroup)
    }

    ExpressiveDialogSurface(
        onDismiss = onDismiss,
        widthFraction = 0.94f,
        imeAware = true,
        verticalPadding = 12.dp,
        borderAlpha = 0.5f
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.SwipeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                MacroPreviewTargetRow(
                    tapIsBlank = tapValue.isBlank(),
                    previewTapSpec = previewTapSpec,
                    previewSwipeSpec = previewSwipeSpec,
                    styleId = styleId,
                    allCaps = allCaps,
                    activeTarget = activeTarget,
                    swipeEnabled = swipeEnabled,
                    onSelectTap = {
                        activeTarget = MacroEditTarget.TAP
                        errorMessage = null
                    },
                    onSelectSwipe = {
                        activeTarget = MacroEditTarget.SWIPE_UP
                        if (!swipeEnabled) swipeEnabled = true
                        if (swipeValue.isBlank()) sourceTab = MacroSourceTab.PRESETS
                        errorMessage = null
                    },
                    onToggleSwipeEnabled = { enabled ->
                        swipeEnabled = enabled
                        if (enabled) {
                            activeTarget = MacroEditTarget.SWIPE_UP
                            if (swipeValue.isBlank()) {
                                sourceTab = MacroSourceTab.PRESETS
                            }
                        }
                        errorMessage = null
                    }
                )

                if (activeTarget == MacroEditTarget.SWIPE_UP && !swipeEnabled) {
                    DisabledSwipeBanner(
                        onEnable = {
                            swipeEnabled = true
                            if (swipeValue.isBlank()) sourceTab = MacroSourceTab.PRESETS
                            errorMessage = null
                        }
                    )
                } else {
                    ActiveMacroSequenceStrip(
                        activeTokens = activeTokens,
                        activeHasDanglingMod = activeHasDanglingMod,
                        styleId = styleId,
                        onRemoveToken = { idx ->
                            val (nextVal, nextMacro) = removeMacroTokenWithMode(activeValue, idx)
                            setActiveValue(nextVal)
                            setActiveIsMacro(nextMacro)
                            errorMessage = null
                        },
                        onPopToken = {
                            val (nextVal, nextMacro) = popLastMacroTokenWithMode(activeValue)
                            setActiveValue(nextVal)
                            setActiveIsMacro(nextMacro)
                            errorMessage = null
                        },
                        onResetTokens = {
                            setActiveValue("")
                            setActiveIsMacro(false)
                            errorMessage = null
                        }
                    )

                    MacroSourceTabSwitcher(
                        sourceTab = sourceTab,
                        onSelectTab = { sourceTab = it }
                    )

                    when (sourceTab) {
                        MacroSourceTab.PRESETS -> MacroPresetTabContent(
                            selectedPresetGroup = selectedPresetGroup,
                            filteredPresets = filteredPresets,
                            activeTarget = activeTarget,
                            activeValue = activeValue,
                            activeIsMacro = activeIsMacro,
                            onSelectGroup = { selectedPresetGroup = it },
                            onPickPreset = { preset ->
                                if (activeTarget == MacroEditTarget.SWIPE_UP) {
                                    swipeEnabled = true
                                }
                                setActiveValue(preset.spec.value)
                                setActiveIsMacro(preset.spec.isMacro)
                                setActiveDisplay(preset.spec.display.orEmpty())
                                errorMessage = null
                            }
                        )

                        MacroSourceTab.KEYS -> MacroBuilderKeysTabContent(
                            selectedBuilderGroup = selectedBuilderGroup,
                            builderKeys = builderKeys,
                            styleId = styleId,
                            onSelectGroup = { selectedBuilderGroup = it },
                            onAppendKey = { token ->
                                val (nextVal, _) = appendMacroToken(
                                    currentValue = activeValue,
                                    currentIsMacro = activeIsMacro,
                                    newToken = token
                                )
                                val nextTokens = parseMacroTokens(nextVal)
                                setActiveValue(nextVal)
                                setActiveIsMacro(nextTokens.size > 1)
                                if (activeTarget == MacroEditTarget.SWIPE_UP) {
                                    swipeEnabled = true
                                }
                                errorMessage = null
                            }
                        )

                        MacroSourceTab.MANUAL -> MacroManualTabContent(
                            activeTarget = activeTarget,
                            activeValue = activeValue,
                            activeIsMacro = activeIsMacro,
                            activeDisplay = activeDisplay,
                            shellCommandDraft = shellCommandDraft,
                            onSetIsMacro = ::setActiveIsMacro,
                            onValueChange = {
                                setActiveValue(it)
                                errorMessage = null
                            },
                            onDisplayChange = ::setActiveDisplay,
                            onShellCommandChange = { shellCommandDraft = it },
                            onConvertShellCommand = {
                                val converted = commandToMacroTokens(shellCommandDraft, appendEnter = true)
                                if (converted.isNotEmpty()) {
                                    if (activeTarget == MacroEditTarget.SWIPE_UP) {
                                        swipeEnabled = true
                                    }
                                    setActiveIsMacro(true)
                                    setActiveValue(converted)
                                    if (activeDisplay.isBlank()) {
                                        setActiveDisplay(shellCommandDraft.trim().take(6))
                                    }
                                    errorMessage = null
                                }
                            }
                        )
                    }
                }

                errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            MacroEditorFooterButtons(
                onDismiss = onDismiss,
                onApplyClick = {
                    val normalizedTap = normalizeSpecValue(tapValue, tapIsMacro)
                    val tapResult = EditableExtraKeySpec(
                        value = normalizedTap,
                        isMacro = tapIsMacro,
                        display = tapDisplay.trim().takeIf { it.isNotEmpty() }
                    )
                    val tapError = tapResult.validate(context)
                    if (tapError != null) {
                        activeTarget = MacroEditTarget.TAP
                        errorMessage = "$tapPrefix: $tapError"
                        return@MacroEditorFooterButtons
                    }

                    val popupResult = if (swipeEnabled) {
                        val normalizedSwipe = normalizeSpecValue(swipeValue, swipeIsMacro)
                        val candidate = EditableExtraKeySpec(
                            value = normalizedSwipe,
                            isMacro = swipeIsMacro,
                            display = swipeDisplay.trim().takeIf { it.isNotEmpty() }
                        )
                        val swipeError = candidate.validate(context)
                        if (swipeError != null) {
                            activeTarget = MacroEditTarget.SWIPE_UP
                            errorMessage = "$swipePrefix: $swipeError"
                            return@MacroEditorFooterButtons
                        }
                        candidate
                    } else {
                        null
                    }
                    onApply(tapResult, popupResult)
                }
            )
        }
    }
}

@Composable
private fun MacroPreviewTargetRow(
    tapIsBlank: Boolean,
    previewTapSpec: EditableExtraKeySpec,
    previewSwipeSpec: EditableExtraKeySpec?,
    styleId: String,
    allCaps: Boolean,
    activeTarget: MacroEditTarget,
    swipeEnabled: Boolean,
    onSelectTap: () -> Unit,
    onSelectSwipe: () -> Unit,
    onToggleSwipeEnabled: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    ) {
        GridKeyTile(
            displayLabel = if (tapIsBlank) "?" else resolveKeyDisplay(previewTapSpec, styleId),
            popupLabel = previewSwipeSpec?.let { resolveKeyDisplay(it, styleId) },
            allCaps = allCaps,
            isSelected = true,
            isDraggingGhost = false,
            modifier = Modifier.width(56.dp)
        )

        val tapSelected = activeTarget == MacroEditTarget.TAP
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (tapSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                width = if (tapSelected) 1.2.dp else 0.8.dp,
                color = if (tapSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onSelectTap)
                .testTag("macro_target_tap")
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.extra_keys_target_tap),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (tapSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }
        }

        val swipeSelected = activeTarget == MacroEditTarget.SWIPE_UP
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (swipeSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                width = if (swipeSelected) 1.2.dp else 0.8.dp,
                color = if (swipeSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier
                .weight(1.25f)
                .height(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onSelectSwipe)
                .testTag("macro_target_swipe")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.padding(start = 10.dp, end = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.extra_keys_target_swipe),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (swipeSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Switch(
                    checked = swipeEnabled,
                    onCheckedChange = onToggleSwipeEnabled,
                    modifier = Modifier
                        .scale(0.8f)
                        .testTag("swipe_enable_switch")
                )
            }
        }
    }
}

@Composable
private fun DisabledSwipeBanner(onEnable: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = stringResource(R.string.extra_keys_swipe_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilledTonalButton(
                onClick = onEnable,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Text(stringResource(R.string.common_enable), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveMacroSequenceStrip(
    activeTokens: List<String>,
    activeHasDanglingMod: Boolean,
    styleId: String,
    onRemoveToken: (Int) -> Unit,
    onPopToken: () -> Unit,
    onResetTokens: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            if (activeTokens.isEmpty()) {
                Text(
                    text = stringResource(R.string.extra_keys_no_keys_selected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        activeTokens.forEachIndexed { idx, token ->
                            val isMod = isModifierToken(token)
                            val tokenDisplay = resolveKeyDisplay(
                                EditableExtraKeySpec(token, isMacro = false),
                                styleId
                            )
                            val pillText = if (tokenDisplay != token) "$tokenDisplay $token" else token
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isMod) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onRemoveToken(idx) }
                                        .testTag("macro_token_$idx")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = pillText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isMod) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.extra_keys_remove_token_cd, token),
                                            modifier = Modifier.size(11.dp),
                                            tint = if (isMod) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                                if (idx < activeTokens.lastIndex) {
                                    Text(
                                        text = if (isMod) "+" else "→",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = onPopToken,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(26.dp)
                                .testTag("macro_pop_token")
                        ) {
                            Text("⌫", style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(
                            onClick = onResetTokens,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier
                                .height(26.dp)
                                .testTag("macro_clear_tokens")
                        ) {
                            Text(stringResource(R.string.common_reset), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            if (activeHasDanglingMod) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.extra_keys_pick_partner_key, activeTokens.last()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

@Composable
private fun MacroSourceTabSwitcher(
    sourceTab: MacroSourceTab,
    onSelectTab: (MacroSourceTab) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            MacroSourceTab.entries.forEach { tab ->
                val selected = sourceTab == tab
                val tag = when (tab) {
                    MacroSourceTab.PRESETS -> "source_tab_presets"
                    MacroSourceTab.KEYS -> "source_tab_keys"
                    MacroSourceTab.MANUAL -> "source_tab_manual"
                }
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelectTab(tab) }
                        .testTag(tag)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(vertical = 7.dp)
                    ) {
                        Text(
                            text = stringResource(tab.labelRes),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MacroPresetTabContent(
    selectedPresetGroup: MacroPresetGroup?,
    filteredPresets: List<com.termux.app.extrakeys.SwipeUpMacroPreset>,
    activeTarget: MacroEditTarget,
    activeValue: String,
    activeIsMacro: Boolean,
    onSelectGroup: (MacroPresetGroup?) -> Unit,
    onPickPreset: (com.termux.app.extrakeys.SwipeUpMacroPreset) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
    ) {
        item {
            FilterChip(
                selected = selectedPresetGroup == null,
                onClick = { onSelectGroup(null) },
                label = { Text(stringResource(R.string.extra_keys_popular), style = MaterialTheme.typography.labelSmall) }
            )
        }
        items(MacroPresetGroup.entries) { group ->
            FilterChip(
                selected = selectedPresetGroup == group,
                onClick = { onSelectGroup(group) },
                label = { Text(stringResource(group.labelRes), style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        filteredPresets.forEach { preset ->
            val tagPrefix = if (activeTarget == MacroEditTarget.SWIPE_UP) "swipe_preset_" else "tap_preset_"
            FilterChip(
                selected = activeValue == preset.spec.value && activeIsMacro == preset.spec.isMacro,
                onClick = { onPickPreset(preset) },
                label = {
                    Text(
                        text = preset.title,
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                modifier = Modifier.testTag("$tagPrefix${preset.title}")
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MacroBuilderKeysTabContent(
    selectedBuilderGroup: MacroBuilderKeyGroup,
    builderKeys: List<com.termux.app.extrakeys.PaletteKeyTemplate>,
    styleId: String,
    onSelectGroup: (MacroBuilderKeyGroup) -> Unit,
    onAppendKey: (String) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
    ) {
        items(MacroBuilderKeyGroup.entries) { group ->
            FilterChip(
                selected = selectedBuilderGroup == group,
                onClick = { onSelectGroup(group) },
                label = {
                    Text(stringResource(group.labelRes), style = MaterialTheme.typography.labelSmall)
                },
                modifier = Modifier.testTag("builder_group_${group.name}")
            )
        }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        builderKeys.forEach { tpl ->
            val keySymbol = resolveKeyDisplay(
                EditableExtraKeySpec(tpl.key, isMacro = false, display = tpl.customDisplay),
                styleId
            )
            val chipLabel = if (keySymbol != tpl.key && selectedBuilderGroup != MacroBuilderKeyGroup.LETTERS) {
                "$keySymbol ${tpl.key}"
            } else {
                tpl.key
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onAppendKey(tpl.key) }
                    .testTag("builder_key_${tpl.key}")
            ) {
                Text(
                    text = chipLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun MacroManualTabContent(
    activeTarget: MacroEditTarget,
    activeValue: String,
    activeIsMacro: Boolean,
    activeDisplay: String,
    shellCommandDraft: String,
    onSetIsMacro: (Boolean) -> Unit,
    onValueChange: (String) -> Unit,
    onDisplayChange: (String) -> Unit,
    onShellCommandChange: (String) -> Unit,
    onConvertShellCommand: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
    ) {
        FilterChip(
            selected = !activeIsMacro,
            onClick = { onSetIsMacro(false) },
            label = {
                Text(
                    text = stringResource(R.string.extra_keys_editor_mode_single),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        )
        FilterChip(
            selected = activeIsMacro,
            onClick = { onSetIsMacro(true) },
            label = {
                Text(
                    text = stringResource(R.string.extra_keys_editor_mode_macro),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        )
    }
    OutlinedTextField(
        value = activeValue,
        onValueChange = onValueChange,
        label = { Text(stringResource(R.string.extra_keys_editor_key_or_macro)) },
        placeholder = {
            Text(
                stringResource(
                    if (activeIsMacro) R.string.extra_keys_manual_macro_hint else R.string.extra_keys_manual_key_hint
                )
            )
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (activeTarget == MacroEditTarget.SWIPE_UP) "swipe_value_input" else "tap_value_input")
    )
    Spacer(modifier = Modifier.height(6.dp))
    OutlinedTextField(
        value = activeDisplay,
        onValueChange = onDisplayChange,
        label = { Text(stringResource(R.string.extra_keys_editor_display_label)) },
        placeholder = { Text(stringResource(R.string.extra_keys_manual_display_hint)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (activeTarget == MacroEditTarget.SWIPE_UP) "swipe_display_input" else "tap_display_input")
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = shellCommandDraft,
            onValueChange = onShellCommandChange,
            label = { Text(stringResource(R.string.extra_keys_editor_shell_command)) },
            placeholder = { Text("git status") },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        FilledTonalButton(
            onClick = onConvertShellCommand,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.testTag("convert_shell_command_button")
        ) {
            Text(
                text = stringResource(R.string.extra_keys_editor_convert_command),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun MacroEditorFooterButtons(
    onDismiss: () -> Unit,
    onApplyClick: () -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.extra_keys_editor_cancel))
        }
        Spacer(modifier = Modifier.width(8.dp))
        Button(
            onClick = onApplyClick,
            colors = ButtonDefaults.buttonColors(),
            modifier = Modifier.testTag("macro_apply_button")
        ) {
            Text(stringResource(R.string.extra_keys_editor_apply))
        }
    }
}
