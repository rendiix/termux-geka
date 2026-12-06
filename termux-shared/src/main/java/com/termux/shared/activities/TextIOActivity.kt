package com.termux.shared.activities

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.shared.R
import com.termux.shared.interact.ShareUtils
import com.termux.shared.logger.Logger
import com.termux.shared.models.TextIOInfo
import com.termux.shared.ui.ExpressiveToastHost
import com.termux.shared.ui.SharedTermuxTheme
import com.termux.shared.ui.isSharedDarkThemeActive
import com.termux.shared.ui.shouldUseSharedDarkTheme
import java.util.Locale

/**
 * Modern Material 3 Expressive Compose activity to edit or view text based on [TextIOInfo].
 */
open class TextIOActivity : ComponentActivity() {

    private var mTextIOInfo: TextIOInfo? = null
    private var mBundle: Bundle? = null
    private var currentText by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Logger.logVerbose(LOG_TAG, "onCreate")

        val initialDark = isSharedDarkThemeActive(resources.configuration)
        val initialStyle = if (initialDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initialStyle, navigationBarStyle = initialStyle)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                confirm()
            }
        })

        mBundle = intent?.extras ?: savedInstanceState
        if (!loadTextIOInfo()) {
            finish()
            return
        }

        val info = mTextIOInfo ?: return

        setContent {
            val darkTheme = shouldUseSharedDarkTheme()
            LaunchedEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            SharedTermuxTheme(darkTheme = darkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    TextIOScreen(
                        info = info,
                        text = currentText,
                        onTextChange = { updated ->
                            val limit = info.textLengthLimit
                            currentText = if (updated.length > limit) updated.take(limit) else updated
                        },
                        onConfirm = { confirm() },
                        onCancel = { cancel() },
                        onCopy = {
                            ShareUtils.copyTextToClipboard(this@TextIOActivity, currentText, null)
                        },
                        onShare = {
                            ShareUtils.shareText(this@TextIOActivity, info.title, currentText)
                        }
                    )
                    ExpressiveToastHost()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Logger.logVerbose(LOG_TAG, "onNewIntent")
        finish()
        startActivity(intent)
    }

    private fun loadTextIOInfo(): Boolean {
        val bundle = mBundle ?: return false
        @Suppress("DEPRECATION")
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            bundle.getSerializable(EXTRA_TEXT_IO_INFO_OBJECT, TextIOInfo::class.java)
        } else {
            bundle.getSerializable(EXTRA_TEXT_IO_INFO_OBJECT) as? TextIOInfo
        }
        mTextIOInfo = info
        if (info == null) return false
        currentText = info.text ?: ""
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        updateTextIOInfoText()
        outState.putSerializable(EXTRA_TEXT_IO_INFO_OBJECT, mTextIOInfo)
    }

    private fun updateTextIOInfoText() {
        mTextIOInfo?.let { info ->
            info.text = currentText
        }
    }

    private fun confirm() {
        updateTextIOInfoText()
        setResult(Activity.RESULT_OK, getResultIntent())
        finish()
    }

    private fun cancel() {
        setResult(Activity.RESULT_CANCELED, getResultIntent())
        finish()
    }

    private fun getResultIntent(): Intent = Intent().apply {
        putExtras(Bundle().apply {
            putSerializable(EXTRA_TEXT_IO_INFO_OBJECT, mTextIOInfo)
        })
    }

    companion object {
        private val CLASS_NAME = ReportActivity::class.java.canonicalName!!
        @JvmField
        val EXTRA_TEXT_IO_INFO_OBJECT = "$CLASS_NAME.EXTRA_TEXT_IO_INFO_OBJECT"

        private const val LOG_TAG = "TextIOActivity"

        @JvmStatic
        fun newInstance(context: Context, textIOInfo: TextIOInfo): Intent {
            return Intent(context, TextIOActivity::class.java).apply {
                putExtras(Bundle().apply {
                    putSerializable(EXTRA_TEXT_IO_INFO_OBJECT, textIOInfo)
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextIOScreen(
    info: TextIOInfo,
    text: String,
    onTextChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit
) {
    val isMono = info.textTypeFaceFamily?.contains("mono", ignoreCase = true) == true
    val textFontFamily = if (isMono) FontFamily.Monospace else FontFamily.Default
    val textSizeSp = info.textSize.coerceIn(10, 28).sp

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                navigationIcon = {
                    if (info.shouldShowBackButtonInActionBar()) {
                        IconButton(onClick = onConfirm) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_cancel)
                            )
                        }
                    }
                },
                title = {
                    Text(
                        text = info.title ?: "Text Input",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    IconButton(onClick = onCopy) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = stringResource(R.string.action_copy)
                        )
                    }
                    IconButton(onClick = onShare) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.action_share)
                        )
                    }
                    if (!info.isEditingTextDisabled) {
                        IconButton(onClick = onCancel) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_cancel)
                            )
                        }
                        IconButton(onClick = onConfirm) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = stringResource(android.R.string.ok)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            if (info.isLabelEnabled && !info.label.isNullOrEmpty()) {
                Text(
                    text = info.label.take(TextIOInfo.LABEL_SIZE_LIMIT_IN_BYTES),
                    style = MaterialTheme.typography.labelLarge,
                    fontSize = info.labelSize.coerceIn(11, 24).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (info.isEditingTextDisabled) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(
                        0.8.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val vScroll = rememberScrollState()
                    val hScrollModifier = if (info.isHorizontallyScrollable) {
                        Modifier.horizontalScroll(rememberScrollState())
                    } else {
                        Modifier
                    }
                    SelectionContainer {
                        Text(
                            text = text,
                            style = TextStyle(
                                fontFamily = textFontFamily,
                                fontSize = textSizeSp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(vScroll)
                                .then(hScrollModifier)
                                .padding(14.dp)
                        )
                    }
                }
            } else {
                val hScrollModifier = if (info.isHorizontallyScrollable) {
                    Modifier.horizontalScroll(rememberScrollState())
                } else {
                    Modifier
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    textStyle = TextStyle(
                        fontFamily = textFontFamily,
                        fontSize = textSizeSp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(hScrollModifier)
                )
            }

            if (info.shouldShowTextCharacterUsage()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = String.format(
                            Locale.getDefault(),
                            "%1\$d/%2\$d",
                            text.length,
                            info.textLengthLimit
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
