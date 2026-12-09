package com.termux.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.termux.shared.R
import kotlinx.coroutines.delay

/**
 * Floating Material 3 Expressive pill toast overlay.
 * Anchored cleanly below the status bar, pill-shaped, and dismissible on tap.
 */
@Composable
fun ExpressiveToastHost(modifier: Modifier = Modifier) {
    DisposableEffect(Unit) {
        TermuxToastBus.registerHost()
        onDispose {
            TermuxToastBus.unregisterHost()
        }
    }

    class ToastRef<T>(var value: T)

    val currentToast by TermuxToastBus.currentToast.collectAsState()
    val lastToastRef = remember { ToastRef(currentToast) }
    if (currentToast != null) {
        lastToastRef.value = currentToast
    }

    LaunchedEffect(currentToast?.id) {
        val toast = currentToast ?: return@LaunchedEffect
        delay(if (toast.longDuration) 3400L else 2000L)
        TermuxToastBus.dismiss(toast.id)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 12.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        AnimatedVisibility(
            visible = currentToast != null,
            enter = fadeIn(tween(140)) +
                slideInVertically(tween(180)) { -it / 2 } +
                scaleIn(
                    initialScale = 0.92f,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 550f)
                ),
            exit = fadeOut(tween(110)) +
                slideOutVertically(tween(120)) { -it / 3 } +
                scaleOut(targetScale = 0.95f, animationSpec = tween(110))
        ) {
            val active = lastToastRef.value
            if (active != null) {
                ExpressiveToastPill(
                    toast = active,
                    onDismiss = { TermuxToastBus.dismiss(active.id) }
                )
            }
        }
    }
}

@Composable
private fun ExpressiveToastPill(
    toast: TermuxToastMessage,
    onDismiss: () -> Unit
) {
    val (accentColor, icon) = when (toast.tone) {
        ToastTone.INFO -> MaterialTheme.colorScheme.primary to Icons.Rounded.Info
        ToastTone.SUCCESS -> Color(0xFF00E676) to Icons.Rounded.CheckCircle
        ToastTone.WARNING -> Color(0xFFFFB74D) to Icons.Rounded.Warning
        ToastTone.ERROR -> MaterialTheme.colorScheme.error to ImageVector.vectorResource(R.drawable.ic_shared_error_outline)
    }
    val pillShape = RoundedCornerShape(24.dp)

    Surface(
        shape = pillShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 10.dp,
        border = BorderStroke(0.8.dp, accentColor.copy(alpha = 0.35f)),
        modifier = Modifier
            .widthIn(min = 120.dp, max = 340.dp)
            .clip(pillShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f))
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = toast.message,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
