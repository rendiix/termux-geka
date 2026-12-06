package com.termux.app.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.ui.components.ExpressiveDialogHeader
import com.termux.app.ui.components.ExpressiveDialogSurface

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
                .padding(18.dp)
        ) {
            ExpressiveDialogHeader(
                icon = Icons.Default.Link,
                iconTint = MaterialTheme.colorScheme.primary,
                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                title = stringResource(R.string.dialog_urls_title),
                subtitle = if (urls.isEmpty()) null else stringResource(R.string.dialog_urls_subtitle_hint),
                badgeText = if (urls.isNotEmpty()) "${urls.size}" else null
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (urls.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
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
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        itemsIndexed(urls) { index, url ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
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
                                    tint = MaterialTheme.colorScheme.primary,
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
                                        tint = MaterialTheme.colorScheme.primary,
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

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                    Text(text = stringResource(R.string.common_close), fontWeight = FontWeight.Medium)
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
                .padding(20.dp)
        ) {
            ExpressiveDialogHeader(
                icon = Icons.Default.Warning,
                iconTint = MaterialTheme.colorScheme.error,
                iconContainer = MaterialTheme.colorScheme.errorContainer,
                title = stringResource(R.string.dialog_kill_process_title),
                subtitle = if (pid > 0) stringResource(R.string.dialog_kill_process_subtitle_pid, sessionTitle, pid) else sessionTitle
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.dialog_kill_process_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                    Text(text = stringResource(R.string.common_cancel))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        onConfirm()
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(text = stringResource(R.string.dialog_kill_process_confirm), fontWeight = FontWeight.SemiBold)
                }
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
                .padding(20.dp)
        ) {
            ExpressiveDialogHeader(
                icon = Icons.Default.AddCircleOutline,
                iconTint = MaterialTheme.colorScheme.primary,
                iconContainer = MaterialTheme.colorScheme.primaryContainer,
                title = stringResource(R.string.dialog_create_session_title)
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
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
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

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(text = stringResource(R.string.common_cancel))
                }
                FilledTonalButton(
                    onClick = {
                        val cleaned = text.trim().ifEmpty { null }
                        onConfirmFailsafe(cleaned)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(text = stringResource(R.string.dialog_create_session_failsafe), fontWeight = FontWeight.Medium)
                }
                Button(
                    onClick = {
                        val cleaned = text.trim().ifEmpty { null }
                        onConfirmNormal(cleaned)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(text = stringResource(R.string.common_create), fontWeight = FontWeight.SemiBold)
                }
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
                .padding(20.dp)
        ) {
            ExpressiveDialogHeader(
                icon = Icons.Default.BugReport,
                iconTint = MaterialTheme.colorScheme.tertiary,
                iconContainer = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                title = stringResource(R.string.dialog_report_issue_title)
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.dialog_report_issue_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(text = stringResource(R.string.common_cancel))
                }
                FilledTonalButton(
                    onClick = {
                        onIncludeDebugInfo(false)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(text = stringResource(R.string.dialog_report_without_debug))
                }
                Button(
                    onClick = {
                        onIncludeDebugInfo(true)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(text = stringResource(R.string.dialog_report_include_debug), fontWeight = FontWeight.SemiBold)
                }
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
                .padding(20.dp)
        ) {
            ExpressiveDialogHeader(
                icon = Icons.Default.Warning,
                iconTint = MaterialTheme.colorScheme.tertiary,
                iconContainer = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                title = stringResource(R.string.dialog_max_sessions_title),
                subtitle = stringResource(R.string.dialog_max_sessions_subtitle, maxSessions)
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.dialog_max_sessions_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) {
                    Text(text = stringResource(R.string.common_ok_got_it), fontWeight = FontWeight.SemiBold)
                }
            }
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
                .padding(horizontal = 22.dp, vertical = 20.dp)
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
                    fontWeight = FontWeight.Bold,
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
                .padding(20.dp)
        ) {
            ExpressiveDialogHeader(
                icon = if (canRetry) Icons.Default.Download else Icons.Default.ErrorOutline,
                iconTint = MaterialTheme.colorScheme.error,
                iconContainer = MaterialTheme.colorScheme.errorContainer,
                title = title
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (canRetry && onRetry != null) {
                    TextButton(
                        onClick = onDismissOrAbort,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(text = stringResource(R.string.bootstrap_error_abort))
                    }
                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.bootstrap_error_try_again),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else {
                    Button(
                        onClick = onDismissOrAbort,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = stringResource(android.R.string.ok),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
