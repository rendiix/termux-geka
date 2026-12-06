package com.termux.shared.ui

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Semantic visual tone for floating Material 3 Expressive pill toasts.
 */
enum class ToastTone {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

/**
 * Immutable payload for a single floating pill toast.
 */
@Immutable
data class TermuxToastMessage(
    val id: Long,
    val message: String,
    val longDuration: Boolean = false,
    val tone: ToastTone = ToastTone.INFO
)

/**
 * Process-wide reactive toast bus backed by StateFlow.
 * Replaces legacy Android boxy Toast popups whenever a Compose UI host is active.
 */
object TermuxToastBus {

    fun interface ToastStateListener {
        fun onToastChanged(toast: TermuxToastMessage?)
    }

    private val nextId = AtomicLong(0L)
    private val activeHostCount = AtomicInteger(0)
    private val listeners = CopyOnWriteArraySet<ToastStateListener>()

    private val _currentToast = MutableStateFlow<TermuxToastMessage?>(null)
    val currentToast: StateFlow<TermuxToastMessage?> = _currentToast.asStateFlow()

    @JvmStatic
    fun addListener(listener: ToastStateListener) {
        listeners.add(listener)
    }

    @JvmStatic
    fun removeListener(listener: ToastStateListener) {
        listeners.remove(listener)
    }

    private fun notifyListeners(toast: TermuxToastMessage?) {
        for (listener in listeners) {
            listener.onToastChanged(toast)
        }
    }

    @JvmStatic
    fun registerHost() {
        activeHostCount.incrementAndGet()
    }

    @JvmStatic
    fun unregisterHost() {
        activeHostCount.updateAndGet { count -> if (count > 0) count - 1 else 0 }
    }

    @JvmStatic
    fun hasActiveHost(): Boolean = activeHostCount.get() > 0

    @JvmStatic
    @JvmOverloads
    fun show(
        message: String?,
        longDuration: Boolean = false,
        tone: ToastTone = ToastTone.INFO
    ) {
        val text = message?.trim()
        if (text.isNullOrEmpty()) return
        val next = TermuxToastMessage(
            id = nextId.incrementAndGet(),
            message = text,
            longDuration = longDuration,
            tone = tone
        )
        _currentToast.value = next
        notifyListeners(next)
    }

    @JvmStatic
    @JvmOverloads
    fun dismiss(id: Long? = null) {
        if (id == null) {
            _currentToast.value = null
            notifyListeners(null)
            return
        }
        val current = _currentToast.value
        if (current != null && current.id == id) {
            if (_currentToast.compareAndSet(current, null)) {
                notifyListeners(null)
            }
        }
    }
}
