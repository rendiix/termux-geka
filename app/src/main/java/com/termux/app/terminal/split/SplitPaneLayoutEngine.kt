package com.termux.app.terminal.split

import java.util.Locale

/**
 * Immutable snapshot of the active multi-pane layout and session mapping.
 */
data class SplitPaneState @JvmOverloads constructor(
    val preset: SplitLayoutPreset = SplitLayoutPreset.SINGLE,
    val paneSessionHandles: List<String> = emptyList(),
    val activeSlotIndex: Int = 0,
    val primaryRatio: Float = Float.NaN,
    val secondaryRatio: Float = Float.NaN
) {
    val activeSessionHandle: String?
        get() = paneSessionHandles.getOrNull(activeSlotIndex)

    val isSplitMode: Boolean
        get() = preset != SplitLayoutPreset.SINGLE && paneSessionHandles.size > 1
}

/**
 * Intermediate plan produced before creating missing sessions for empty slots.
 */
data class SplitPlanResult(
    val preset: SplitLayoutPreset,
    val slotHandles: List<String?>,
    val activeSlotIndex: Int,
    val missingSlotsCount: Int
)

/**
 * Pure, deterministic state planner for multi-pane terminal windows.
 *
 * Guarantees that no two visible panes ever reference the same TerminalSession handle,
 * preventing competing PTY resize updates (`updateSize`) across differently sized views.
 */
object SplitPaneLayoutEngine {

    @JvmStatic
    fun planSnapLayout(
        preset: SplitLayoutPreset,
        targetSessionHandle: String,
        targetSlotIndex: Int,
        currentState: SplitPaneState,
        availableRunningHandles: List<String>,
        availableOtherHandles: List<String>
    ): SplitPlanResult {
        val slotCount = preset.slotCount
        val clampedSlot = targetSlotIndex.coerceIn(0, slotCount - 1)
        val slots = MutableList<String?>(slotCount) { null }
        slots[clampedSlot] = targetSessionHandle

        val used = HashSet<String>(slotCount).apply { add(targetSessionHandle) }
        val candidates = ArrayList<String>()

        fun appendCandidates(source: List<String>) {
            for (handle in source) {
                if (handle.isNotEmpty() && used.add(handle)) {
                    candidates.add(handle)
                }
            }
        }

        // Preserve existing open panes first, then other running sessions, then exited sessions.
        appendCandidates(currentState.paneSessionHandles)
        appendCandidates(availableRunningHandles)
        appendCandidates(availableOtherHandles)

        var candidateCursor = 0
        var missingCount = 0
        for (i in 0 until slotCount) {
            if (slots[i] == null) {
                if (candidateCursor < candidates.size) {
                    slots[i] = candidates[candidateCursor++]
                } else {
                    missingCount++
                }
            }
        }

        return SplitPlanResult(
            preset = preset,
            slotHandles = slots,
            activeSlotIndex = clampedSlot,
            missingSlotsCount = missingCount
        )
    }

    @JvmStatic
    fun finalizeWithCreatedHandles(
        plan: SplitPlanResult,
        createdHandles: List<String>
    ): SplitPaneState {
        val filled = plan.slotHandles.toMutableList()
        val existingSet = filled.filterNotNull().toHashSet()
        var createdCursor = 0

        for (i in filled.indices) {
            if (filled[i] == null) {
                while (createdCursor < createdHandles.size) {
                    val candidate = createdHandles[createdCursor++]
                    if (candidate.isNotEmpty() && existingSet.add(candidate)) {
                        filled[i] = candidate
                        break
                    }
                }
            }
        }

        val targetHandle = filled.getOrNull(plan.activeSlotIndex)
            ?: plan.slotHandles.getOrNull(plan.activeSlotIndex)
        val nonNull = filled.filterNotNull().distinct()
        if (nonNull.isEmpty()) {
            return SplitPaneState(SplitLayoutPreset.SINGLE, emptyList(), 0)
        }

        val finalPreset = if (nonNull.size < plan.preset.slotCount) {
            SplitLayoutPreset.downgradeForPaneCount(nonNull.size, plan.preset)
        } else {
            plan.preset
        }

        val boundedHandles = nonNull.take(finalPreset.slotCount)
        val finalActiveIndex = targetHandle?.let { boundedHandles.indexOf(it) }?.takeIf { it >= 0 } ?: 0

        return SplitPaneState(
            preset = finalPreset,
            paneSessionHandles = boundedHandles,
            activeSlotIndex = finalActiveIndex
        )
    }

    @JvmStatic
    fun closePane(state: SplitPaneState, slotIndex: Int): SplitPaneState {
        if (state.paneSessionHandles.size <= 1 || slotIndex !in state.paneSessionHandles.indices) {
            return state
        }
        val remaining = state.paneSessionHandles.toMutableList().apply { removeAt(slotIndex) }
        val newPreset = SplitLayoutPreset.downgradeForPaneCount(remaining.size, state.preset)
        val newActive = when {
            slotIndex == state.activeSlotIndex -> minOf(slotIndex, remaining.lastIndex)
            slotIndex < state.activeSlotIndex -> (state.activeSlotIndex - 1).coerceIn(0, remaining.lastIndex)
            else -> state.activeSlotIndex.coerceIn(0, remaining.lastIndex)
        }
        return SplitPaneState(
            preset = newPreset,
            paneSessionHandles = remaining,
            activeSlotIndex = newActive
        )
    }

    @JvmStatic
    fun removeSession(
        state: SplitPaneState,
        sessionHandle: String,
        fallbackHandle: String?
    ): SplitPaneState {
        val index = state.paneSessionHandles.indexOf(sessionHandle)
        if (index < 0) {
            return state
        }
        if (state.paneSessionHandles.size > 1) {
            return closePane(state, index)
        }
        val nextHandles = if (!fallbackHandle.isNullOrEmpty() && fallbackHandle != sessionHandle) {
            listOf(fallbackHandle)
        } else {
            emptyList()
        }
        return SplitPaneState(
            preset = SplitLayoutPreset.SINGLE,
            paneSessionHandles = nextHandles,
            activeSlotIndex = 0
        )
    }

    @JvmStatic
    fun selectSession(state: SplitPaneState, sessionHandle: String): SplitPaneState {
        if (sessionHandle.isEmpty()) return state
        val existingIndex = state.paneSessionHandles.indexOf(sessionHandle)
        if (existingIndex >= 0) {
            return state.copy(activeSlotIndex = existingIndex)
        }
        if (state.paneSessionHandles.isEmpty()) {
            return SplitPaneState(
                preset = SplitLayoutPreset.SINGLE,
                paneSessionHandles = listOf(sessionHandle),
                activeSlotIndex = 0
            )
        }
        val clampedActive = state.activeSlotIndex.coerceIn(0, state.paneSessionHandles.lastIndex)
        val updated = state.paneSessionHandles.toMutableList()
        updated[clampedActive] = sessionHandle
        return state.copy(paneSessionHandles = updated, activeSlotIndex = clampedActive)
    }

    @JvmStatic
    fun cycleActivePane(state: SplitPaneState, forward: Boolean = true): SplitPaneState {
        val count = state.paneSessionHandles.size
        if (count <= 1) return state
        val next = if (forward) {
            (state.activeSlotIndex + 1) % count
        } else {
            (state.activeSlotIndex - 1 + count) % count
        }
        return state.copy(activeSlotIndex = next)
    }

    @JvmStatic
    @JvmOverloads
    fun placeSessionInLayout(
        currentState: SplitPaneState,
        targetHandle: String,
        requestedPreset: SplitLayoutPreset? = null,
        autoPreset: Boolean = true,
        requestedSlotIndex: Int? = null,
        focusTarget: Boolean = false,
        interactiveAnchorHandle: String? = null
    ): SplitPaneState {
        if (targetHandle.isEmpty()) return currentState

        val handles = currentState.paneSessionHandles.filter { it.isNotEmpty() }.distinct().toMutableList()
        if (handles.isEmpty() && !interactiveAnchorHandle.isNullOrEmpty() && interactiveAnchorHandle != targetHandle) {
            handles.add(interactiveAnchorHandle)
        }

        val previousActiveHandle = currentState.activeSessionHandle
            ?: interactiveAnchorHandle?.takeIf { it.isNotEmpty() }
            ?: handles.firstOrNull()

        val existingIdx = handles.indexOf(targetHandle)
        if (existingIdx >= 0) {
            if (requestedSlotIndex != null) {
                val desired = requestedSlotIndex.coerceIn(0, 3)
                if (desired != existingIdx && desired < handles.size) {
                    val tmp = handles[desired]
                    handles[desired] = handles[existingIdx]
                    handles[existingIdx] = tmp
                }
            }
        } else if (requestedSlotIndex == null) {
            if (handles.size < 4) {
                handles.add(targetHandle)
            } else {
                val activeIdx = previousActiveHandle?.let { handles.indexOf(it) }?.takeIf { it >= 0 } ?: 0
                val replaceIdx = (handles.lastIndex downTo 0).firstOrNull { it != activeIdx && it != 0 } ?: 3
                handles[replaceIdx] = targetHandle
            }
        } else {
            val slot = requestedSlotIndex.coerceIn(0, 3)
            if (slot < handles.size) {
                if (!focusTarget && handles[slot] == previousActiveHandle
                    && handles.size < (requestedPreset?.slotCount ?: 4)
                ) {
                    handles.add(slot, targetHandle)
                } else {
                    handles[slot] = targetHandle
                }
            } else {
                handles.add(targetHandle)
            }
        }

        val effectivePreset: SplitLayoutPreset
        val finalHandles: List<String>
        if (!autoPreset && requestedPreset == SplitLayoutPreset.SINGLE) {
            effectivePreset = SplitLayoutPreset.SINGLE
            val kept = if (focusTarget) targetHandle else (previousActiveHandle ?: targetHandle)
            finalHandles = listOf(kept)
        } else {
            val desiredCount = if (!autoPreset && requestedPreset != null && handles.size > requestedPreset.slotCount) {
                requestedPreset.slotCount
            } else {
                handles.size
            }

            if (handles.size > desiredCount) {
                val keepSet = LinkedHashSet<String>(desiredCount)
                val priority = listOfNotNull(
                    if (!focusTarget) previousActiveHandle else null,
                    targetHandle,
                    handles.firstOrNull()
                ).distinct()
                for (h in priority) {
                    if (h in handles && keepSet.size < desiredCount) {
                        keepSet.add(h)
                    }
                }
                for (h in handles) {
                    if (keepSet.size < desiredCount) {
                        keepSet.add(h)
                    }
                }
                finalHandles = handles.filter { it in keepSet }
            } else {
                finalHandles = handles.toList()
            }

            effectivePreset = when {
                autoPreset -> SplitLayoutPreset.autoForPaneCount(finalHandles.size, currentState.preset)
                requestedPreset == null -> SplitLayoutPreset.autoForPaneCount(finalHandles.size, currentState.preset)
                finalHandles.size < requestedPreset.slotCount ->
                    SplitLayoutPreset.autoForPaneCount(finalHandles.size, requestedPreset)
                else -> requestedPreset
            }
        }

        val activeSlot = if (focusTarget) {
            finalHandles.indexOf(targetHandle).coerceAtLeast(0)
        } else {
            previousActiveHandle?.let { finalHandles.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        }

        val keepRatios = effectivePreset == currentState.preset
        return SplitPaneState(
            preset = effectivePreset,
            paneSessionHandles = finalHandles,
            activeSlotIndex = activeSlot,
            primaryRatio = if (keepRatios) currentState.primaryRatio else Float.NaN,
            secondaryRatio = if (keepRatios) currentState.secondaryRatio else Float.NaN
        )
    }

    @JvmStatic
    fun removeSessionsAutoLayout(
        state: SplitPaneState,
        handlesToRemove: Set<String>,
        fallbackHandle: String?
    ): SplitPaneState {
        if (handlesToRemove.isEmpty()) return state
        val previousActiveHandle = state.activeSessionHandle
        val remaining = state.paneSessionHandles.filter { it.isNotEmpty() && it !in handlesToRemove }
        if (remaining.size == state.paneSessionHandles.size) {
            return state
        }
        if (remaining.isEmpty()) {
            val safeFallback = fallbackHandle?.takeIf { it.isNotEmpty() && it !in handlesToRemove }
            return SplitPaneState(
                preset = SplitLayoutPreset.SINGLE,
                paneSessionHandles = listOfNotNull(safeFallback),
                activeSlotIndex = 0
            )
        }
        val newPreset = SplitLayoutPreset.autoForPaneCount(remaining.size, null)
        val newActive = previousActiveHandle?.let { remaining.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        return SplitPaneState(
            preset = newPreset,
            paneSessionHandles = remaining,
            activeSlotIndex = newActive
        )
    }

    @JvmStatic
    fun swapPanes(state: SplitPaneState, fromSlot: Int, toSlot: Int): SplitPaneState {
        if (fromSlot == toSlot ||
            fromSlot !in state.paneSessionHandles.indices ||
            toSlot !in state.paneSessionHandles.indices
        ) {
            return state
        }
        val swapped = state.paneSessionHandles.toMutableList()
        val temp = swapped[fromSlot]
        swapped[fromSlot] = swapped[toSlot]
        swapped[toSlot] = temp
        val nextActive = when (state.activeSlotIndex) {
            fromSlot -> toSlot
            toSlot -> fromSlot
            else -> state.activeSlotIndex
        }
        return state.copy(paneSessionHandles = swapped, activeSlotIndex = nextActive)
    }

    @JvmStatic
    fun restoreValidState(
        candidate: SplitPaneState?,
        availableHandles: Set<String>
    ): SplitPaneState? {
        if (candidate == null || candidate.paneSessionHandles.isEmpty()) {
            return null
        }
        val validHandles = candidate.paneSessionHandles
            .asSequence()
            .filter { it.isNotEmpty() && it in availableHandles }
            .distinct()
            .toList()
        if (validHandles.isEmpty()) {
            return null
        }
        val effectivePreset = when {
            validHandles.size <= 1 -> SplitLayoutPreset.SINGLE
            validHandles.size == candidate.preset.slotCount -> candidate.preset
            else -> SplitLayoutPreset.downgradeForPaneCount(validHandles.size, candidate.preset)
        }
        val boundedHandles = validHandles.take(effectivePreset.slotCount)
        val activeIndex = candidate.activeSessionHandle
            ?.let { boundedHandles.indexOf(it) }
            ?.takeIf { it >= 0 }
            ?: candidate.activeSlotIndex.coerceIn(0, boundedHandles.lastIndex)
        val keepRatios = effectivePreset == candidate.preset
        return SplitPaneState(
            preset = effectivePreset,
            paneSessionHandles = boundedHandles,
            activeSlotIndex = activeIndex,
            primaryRatio = if (keepRatios) candidate.primaryRatio else Float.NaN,
            secondaryRatio = if (keepRatios) candidate.secondaryRatio else Float.NaN
        )
    }

    private fun formatRatio(ratio: Float): String {
        return if (ratio.isFinite()) String.format(Locale.US, "%.4f", ratio.coerceIn(0.18f, 0.82f)) else "nan"
    }

    private fun parseRatio(raw: String): Float {
        if (raw.equals("nan", ignoreCase = true)) return Float.NaN
        val parsed = raw.toFloatOrNull() ?: return Float.NaN
        return if (parsed.isFinite()) parsed.coerceIn(0.18f, 0.82f) else Float.NaN
    }

    @JvmStatic
    fun serializeState(state: SplitPaneState?): String? {
        if (state == null) return null
        val handles = state.paneSessionHandles
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains('|') && !it.contains(',') }
            .distinct()
            .toList()
        if (handles.isEmpty()) return null
        val activeSlot = state.activeSlotIndex.coerceIn(0, handles.lastIndex)
        if (!state.primaryRatio.isFinite() && !state.secondaryRatio.isFinite()) {
            return "v1|${state.preset.id}|$activeSlot|${handles.joinToString(",")}"
        }
        return "v2|${state.preset.id}|$activeSlot|${handles.joinToString(",")}|${formatRatio(state.primaryRatio)}|${formatRatio(state.secondaryRatio)}"
    }

    @JvmStatic
    fun deserializeState(raw: String?): SplitPaneState? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.trim().split('|')
        val isV1 = parts.size == 4 && parts[0] == "v1"
        val isV2 = parts.size == 6 && parts[0] == "v2"
        if (!isV1 && !isV2) return null
        val preset = SplitLayoutPreset.entries.firstOrNull { it.id == parts[1] } ?: return null
        val activeSlot = parts[2].toIntOrNull() ?: return null
        val handles = parts[3]
            .split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(4)
            .toList()
        if (handles.isEmpty()) return null
        val primary = if (isV2) parseRatio(parts[4]) else Float.NaN
        val secondary = if (isV2) parseRatio(parts[5]) else Float.NaN
        return SplitPaneState(
            preset = preset,
            paneSessionHandles = handles,
            activeSlotIndex = activeSlot.coerceIn(0, handles.lastIndex),
            primaryRatio = primary,
            secondaryRatio = secondary
        )
    }
}
