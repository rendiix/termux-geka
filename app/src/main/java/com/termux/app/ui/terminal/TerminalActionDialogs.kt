package com.termux.app.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.ui.components.CompactActionMenuDialog
import com.termux.app.ui.components.CompactMenuAction
import com.termux.app.ui.components.ExpressiveDialogSurface
import com.termux.app.ui.components.ObsidianDialogTitle
import com.termux.app.ui.components.ObsidianPrimaryButton
import com.termux.app.ui.components.ObsidianSecondaryButton

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UrlSelectionDialog(
    urls: List<String>,
    onCopyUrl: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onShareUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ExpressiveDialogSurface(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.dialog_urls_title),
                subtitle = if (urls.isEmpty()) null else stringResource(R.string.dialog_urls_subtitle_hint),
                badgeText = if (urls.isNotEmpty()) "${urls.size}" else null,
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_close)
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (urls.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.dialog_urls_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        itemsIndexed(urls) { index, url ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    thickness = 0.6.dp,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { onCopyUrl(url) },
                                        onLongClick = { onOpenUrl(url) }
                                    )
                                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = url,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onOpenUrl(url) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                        contentDescription = stringResource(R.string.dialog_urls_open_cd),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onShareUrl(url) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Share,
                                        contentDescription = stringResource(R.string.dialog_urls_share_cd),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun KillProcessConfirmDialog(
    pid: Int,
    sessionTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    ExpressiveDialogSurface(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.dialog_kill_process_title),
                subtitle = if (pid > 0) stringResource(R.string.dialog_kill_process_subtitle_pid, sessionTitle, pid) else sessionTitle,
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_cancel)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.dialog_kill_process_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                ObsidianSecondaryButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                ObsidianPrimaryButton(
                    text = stringResource(R.string.dialog_kill_process_confirm),
                    destructive = true,
                    onClick = {
                        onConfirm()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun CreateNamedSessionDialog(
    onConfirmNormal: (String?) -> Unit,
    onConfirmFailsafe: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var text by rememberSaveable { mutableStateOf("") }

    ExpressiveDialogSurface(onDismiss = onDismiss, imeAware = true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.dialog_create_session_title),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_cancel)
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.dialog_create_session_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        val cleaned = text.trim().ifEmpty { null }
                        onConfirmNormal(cleaned)
                        onDismiss()
                    }
                ),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedBorderColor = MaterialTheme.colorScheme.outline,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                ),
                trailingIcon = {
                    if (text.isNotEmpty()) {
                        IconButton(onClick = { text = "" }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = stringResource(R.string.common_clear),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                ObsidianSecondaryButton(
                    text = stringResource(R.string.dialog_create_session_failsafe),
                    onClick = {
                        val cleaned = text.trim().ifEmpty { null }
                        onConfirmFailsafe(cleaned)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
                ObsidianPrimaryButton(
                    text = stringResource(R.string.common_create),
                    onClick = {
                        val cleaned = text.trim().ifEmpty { null }
                        onConfirmNormal(cleaned)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun ReportIssueConfirmDialog(
    onIncludeDebugInfo: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ExpressiveDialogSurface(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.dialog_report_issue_title),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_cancel)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.dialog_report_issue_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                ObsidianSecondaryButton(
                    text = stringResource(R.string.dialog_report_without_debug),
                    onClick = {
                        onIncludeDebugInfo(false)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
                ObsidianPrimaryButton(
                    text = stringResource(R.string.dialog_report_include_debug),
                    onClick = {
                        onIncludeDebugInfo(true)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun MaxSessionsReachedDialog(
    maxSessions: Int,
    onDismiss: () -> Unit
) {
    ExpressiveDialogSurface(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.dialog_max_sessions_title),
                subtitle = stringResource(R.string.dialog_max_sessions_subtitle, maxSessions),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_close)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.dialog_max_sessions_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            ObsidianPrimaryButton(
                text = stringResource(R.string.common_ok_got_it),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun BootstrapProgressDialog(message: String) {
    ExpressiveDialogSurface(
        onDismiss = {},
        widthFraction = 0.86f,
        dismissOnBackPress = false,
        dismissOnClickOutside = false
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {
            CircularProgressIndicator(
                strokeWidth = 3.dp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(R.string.application_name),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun BootstrapErrorDialog(
    title: String,
    message: String,
    canRetry: Boolean,
    onRetry: (() -> Unit)?,
    onDismissOrAbort: () -> Unit
) {
    ExpressiveDialogSurface(
        onDismiss = onDismissOrAbort,
        dismissOnBackPress = !canRetry,
        dismissOnClickOutside = false
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = title,
                onClose = if (!canRetry) onDismissOrAbort else null,
                closeContentDescription = stringResource(R.string.common_close)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            if (canRetry && onRetry != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ObsidianSecondaryButton(
                        text = stringResource(R.string.bootstrap_error_abort),
                        onClick = onDismissOrAbort,
                        modifier = Modifier.weight(1f)
                    )
                    ObsidianPrimaryButton(
                        text = stringResource(R.string.bootstrap_error_try_again),
                        onClick = onRetry,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                ObsidianPrimaryButton(
                    text = stringResource(android.R.string.ok),
                    onClick = onDismissOrAbort,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
fun ClosePaneOptionsDialog(
    sessionIndex: Int,
    sessionTitle: String,
    isRunning: Boolean,
    onClosePaneOnly: () -> Unit,
    onCloseAndKillSession: () -> Unit,
    onDismiss: () -> Unit
) {
    CompactActionMenuDialog(
        title = stringResource(R.string.dialog_close_pane_title),
        actions = listOf(
            CompactMenuAction(
                label = stringResource(R.string.dialog_close_pane_only_title),
                onClick = {
                    onClosePaneOnly()
                    onDismiss()
                }
            ),
            CompactMenuAction(
                label = stringResource(
                    if (isRunning) {
                        R.string.dialog_close_pane_kill_title
                    } else {
                        R.string.dialog_close_pane_remove_title
                    }
                ),
                destructive = true,
                onClick = {
                    onCloseAndKillSession()
                    onDismiss()
                }
            )
        ),
        dismissLabel = stringResource(R.string.common_cancel),
        onDismiss = onDismiss
    )
}
