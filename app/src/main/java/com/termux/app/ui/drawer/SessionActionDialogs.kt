package com.termux.app.ui.drawer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.termux.R
import com.termux.app.ui.components.CompactActionMenuDialog
import com.termux.app.ui.components.CompactMenuAction
import com.termux.app.ui.components.ExpressiveDialogSurface
import com.termux.app.ui.components.ObsidianDialogTitle
import com.termux.app.ui.components.ObsidianPrimaryButton
import com.termux.app.ui.components.ObsidianSecondaryButton

/**
 * Minimal Action Menu Dialog for Termux Sessions.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SessionOptionsDialog(
    sessionIndex: Int,
    title: String,
    isRunning: Boolean,
    onDismiss: () -> Unit,
    onRenameClick: () -> Unit,
    onCloseClick: () -> Unit
) {
    CompactActionMenuDialog(
        title = title,
        actions = listOf(
            CompactMenuAction(
                label = stringResource(R.string.session_rename_title),
                onClick = onRenameClick
            ),
            CompactMenuAction(
                label = stringResource(R.string.session_close_title),
                destructive = true,
                onClick = onCloseClick
            )
        ),
        dismissLabel = stringResource(R.string.common_close),
        onDismiss = onDismiss
    )
}

/**
 * Dark Obsidian Rename Session Dialog.
 */
@Composable
fun SessionRenameDialog(
    sessionHandle: String,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by rememberSaveable(sessionHandle) { mutableStateOf(initialName) }

    ExpressiveDialogSurface(
        onDismiss = onDismiss,
        widthFraction = 0.90f,
        imeAware = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.session_rename_title),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_cancel)
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.session_rename_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        onConfirm(text.trim())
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
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                ObsidianPrimaryButton(
                    text = stringResource(R.string.common_save),
                    onClick = {
                        onConfirm(text.trim())
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * Dark Obsidian Close Session Confirmation Dialog.
 */
@Composable
fun SessionCloseConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    ExpressiveDialogSurface(
        onDismiss = onDismiss,
        widthFraction = 0.90f
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
        ) {
            ObsidianDialogTitle(
                title = stringResource(R.string.session_close_confirm_title),
                onClose = onDismiss,
                closeContentDescription = stringResource(R.string.common_cancel)
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.session_close_confirm_body),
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
                    text = stringResource(R.string.session_close_title),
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
