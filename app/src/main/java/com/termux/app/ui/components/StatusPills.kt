package com.termux.app.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private fun readReduceMotionState(context: Context): Boolean {
    val powerSave = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isPowerSaveMode == true
    } catch (_: RuntimeException) {
        false
    }
    val animDisabled = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    } catch (_: RuntimeException) {
        false
    }
    return powerSave || animDisabled
}

private object SharedReduceMotionObserver {
    var reduceMotion by mutableStateOf(false)
        private set

    private var refCount = 0
    private var receiver: BroadcastReceiver? = null
    private var lastRefreshUptimeMs = -1L

    fun retain(context: Context) {
        val appContext = context.applicationContext ?: context
        if (refCount == 0) {
            refreshNow(appContext)
            val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            val rx = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (PowerManager.ACTION_POWER_SAVE_MODE_CHANGED == intent?.action) {
                        refreshNow(appContext)
                    }
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appContext.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    appContext.registerReceiver(rx, filter)
                }
                receiver = rx
            } catch (_: RuntimeException) {
                receiver = null
            }
        }
        refCount++
    }

    fun release(context: Context) {
        if (refCount <= 0) return
        refCount--
        if (refCount == 0) {
            val appContext = context.applicationContext ?: context
            val rx = receiver
            receiver = null
            if (rx != null) {
                try {
                    appContext.unregisterReceiver(rx)
                } catch (_: RuntimeException) {
                }
            }
        }
    }

    fun refreshIfStale(context: Context) {
        val now = SystemClock.uptimeMillis()
        if (lastRefreshUptimeMs < 0L || now - lastRefreshUptimeMs >= 100L) {
            refreshNow(context.applicationContext ?: context)
        }
    }

    private fun refreshNow(appContext: Context) {
        lastRefreshUptimeMs = SystemClock.uptimeMillis()
        val next = readReduceMotionState(appContext)
        if (reduceMotion != next) {
            reduceMotion = next
        }
    }
}

/**
 * Live pulse indicator showing process running state with smooth breathing animation.
 */
@Composable
fun LivePulseIndicator(
    isRunning: Boolean,
    modifier: Modifier = Modifier
) {
    if (isRunning) {
        val context = LocalContext.current
        val lifecycleOwner = LocalLifecycleOwner.current
        var isResumed by remember(lifecycleOwner) {
            mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }

        DisposableEffect(context) {
            SharedReduceMotionObserver.retain(context)
            onDispose {
                SharedReduceMotionObserver.release(context)
            }
        }

        DisposableEffect(lifecycleOwner, context) {
            val observer = LifecycleEventObserver { _, _ ->
                val resumedNow = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                isResumed = resumedNow
                if (resumedNow) {
                    SharedReduceMotionObserver.refreshIfStale(context)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }

        val reduceMotion = SharedReduceMotionObserver.reduceMotion

        if (reduceMotion || !isResumed) {
            Box(
                modifier = modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF00E676))
            )
        } else {
            val infiniteTransition = rememberInfiniteTransition(label = "pulse")
            val alphaState = infiniteTransition.animateFloat(
                initialValue = 0.4f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1200, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "alpha"
            )
            Box(
                modifier = modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = alphaState.value }
                    .clip(CircleShape)
                    .background(Color(0xFF00E676))
            )
        }
    } else {
        Box(
            modifier = modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.8f))
        )
    }
}

/**
 * High-density Status Pill for Material 3 Expressive UI.
 */
@Composable
fun StatusPill(
    label: String,
    modifier: Modifier = Modifier,
    badgeColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = if (
        MaterialTheme.colorScheme.surface.luminance() > 0.5f && badgeColor.luminance() > 0.12f
    ) {
        lerp(badgeColor, Color.Black, 0.35f)
    } else {
        badgeColor
    }
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = badgeColor.copy(alpha = 0.14f),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
