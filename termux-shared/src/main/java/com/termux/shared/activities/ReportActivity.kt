package com.termux.shared.activities

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import androidx.core.graphics.drawable.toDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.shared.R
import com.termux.shared.data.DataUtils
import com.termux.shared.errors.Error
import com.termux.shared.file.FileUtils
import com.termux.shared.file.filesystem.FileType
import com.termux.shared.interact.ShareUtils
import com.termux.shared.logger.Logger
import com.termux.shared.models.ReportInfo
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.ui.ExpressiveToastHost
import com.termux.shared.ui.SharedTermuxTheme
import com.termux.shared.ui.isSharedDarkThemeActive
import com.termux.shared.ui.shouldUseSharedDarkTheme

/**
 * Modern Material 3 Expressive Compose activity to show reports in markdown format based on [ReportInfo].
 */
open class ReportActivity : ComponentActivity() {

    private var mReportInfo: ReportInfo? = null
    private var mReportInfoFilePath: String? = null
    private var mBundle: Bundle? = null

    private var uiReportTitle by mutableStateOf("")
    private var uiReportMarkdown by mutableStateOf("")
    private var uiCanSaveToFile by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Logger.logVerbose(LOG_TAG, "onCreate")

        val initialDark = isSharedDarkThemeActive(resources.configuration, this)
        window.setBackgroundDrawable((if (initialDark) 0xFF000000.toInt() else 0xFFFAFAFA.toInt()).toDrawable())
        val initialStyle = if (initialDark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initialStyle, navigationBarStyle = initialStyle)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishAndRemoveTask()
            }
        })

        mBundle = intent?.extras ?: savedInstanceState
        if (!loadReportData()) {
            finish()
            return
        }

        setContent {
            val darkTheme = shouldUseSharedDarkTheme()
            LaunchedEffect(darkTheme) {
                window.setBackgroundDrawable((if (darkTheme) 0xFF000000.toInt() else 0xFFFAFAFA.toInt()).toDrawable())
                val style = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            SharedTermuxTheme(darkTheme = darkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ReportScreen(
                        title = uiReportTitle,
                        markdown = uiReportMarkdown,
                        canSaveToFile = uiCanSaveToFile,
                        onNavigateBack = { finishAndRemoveTask() },
                        onCopyAll = {
                            mReportInfo?.let { info ->
                                ShareUtils.copyTextToClipboard(
                                    this@ReportActivity,
                                    ReportInfo.getReportInfoMarkdownString(info),
                                    null
                                )
                            }
                        },
                        onShareAll = {
                            mReportInfo?.let { info ->
                                ShareUtils.shareText(
                                    this@ReportActivity,
                                    getString(R.string.title_report_text),
                                    ReportInfo.getReportInfoMarkdownString(info)
                                )
                            }
                        },
                        onSaveToFile = {
                            mReportInfo?.let { info ->
                                ShareUtils.saveTextToFile(
                                    this@ReportActivity,
                                    info.reportSaveFileLabel,
                                    info.reportSaveFilePath,
                                    ReportInfo.getReportInfoMarkdownString(info),
                                    true,
                                    REQUEST_GRANT_STORAGE_PERMISSION_FOR_SAVE_FILE
                                )
                            }
                        },
                        onCopySnippet = { snippet ->
                            ShareUtils.copyTextToClipboard(this@ReportActivity, snippet, null)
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
        setIntent(intent)

        deleteReportInfoFile(this, mReportInfoFilePath)
        mBundle = intent.extras
        if (!loadReportData()) {
            finish()
        }
    }

    private fun loadReportData(): Boolean {
        val bundle = mBundle ?: return false

        mReportInfo = null
        mReportInfoFilePath = null

        if (bundle.containsKey(EXTRA_REPORT_INFO_OBJECT_FILE_PATH)) {
            val filePath = bundle.getString(EXTRA_REPORT_INFO_OBJECT_FILE_PATH)
            mReportInfoFilePath = filePath
            Logger.logVerbose(
                LOG_TAG,
                "${ReportInfo::class.java.simpleName} serialized object will be read from file at path \"$filePath\""
            )
            if (filePath != null) {
                val reportInfoDirectoryPath = getReportInfoDirectoryPath(this)
                val canonicalPath = FileUtils.getCanonicalPath(filePath, null)
                if (canonicalPath == reportInfoDirectoryPath || !canonicalPath.startsWith("$reportInfoDirectoryPath/")) {
                    Logger.logError(
                        LOG_TAG,
                        "Refusing to read ${ReportInfo::class.java.simpleName} from unconfined path \"$canonicalPath\""
                    )
                    return false
                }
                try {
                    val result = FileUtils.readSerializableObjectFromFile(
                        ReportInfo::class.java.simpleName,
                        canonicalPath,
                        ReportInfo::class.java,
                        false
                    )
                    if (result.error != null) {
                        Logger.logErrorExtended(LOG_TAG, result.error.toString())
                        Logger.showToast(this, Error.getMinimalErrorString(result.error), true)
                        return false
                    } else if (result.serializableObject != null) {
                        mReportInfo = result.serializableObject as? ReportInfo
                    }
                } catch (e: Exception) {
                    Logger.logErrorAndShowToast(this, LOG_TAG, e.message)
                    Logger.logStackTraceWithMessage(
                        LOG_TAG,
                        "Failure while getting ${ReportInfo::class.java.simpleName} serialized object from file at path \"$filePath\"",
                        e
                    )
                }
            }
        } else {
            @Suppress("DEPRECATION")
            mReportInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                bundle.getSerializable(EXTRA_REPORT_INFO_OBJECT, ReportInfo::class.java)
            } else {
                bundle.getSerializable(EXTRA_REPORT_INFO_OBJECT) as? ReportInfo
            }
        }

        val info = mReportInfo ?: return false
        uiReportTitle = info.reportTitle ?: "${TermuxConstants.TERMUX_APP_NAME} App Report"
        uiCanSaveToFile = info.reportSaveFilePath != null
        uiReportMarkdown = generateReportActivityMarkdownString(info)
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val bundle = mBundle
        if (bundle != null && bundle.containsKey(EXTRA_REPORT_INFO_OBJECT_FILE_PATH)) {
            outState.putString(EXTRA_REPORT_INFO_OBJECT_FILE_PATH, mReportInfoFilePath)
        } else if (mReportInfo != null) {
            outState.putSerializable(EXTRA_REPORT_INFO_OBJECT, mReportInfo)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Logger.logVerbose(LOG_TAG, "onDestroy")
        if (!isChangingConfigurations) {
            deleteReportInfoFile(this, mReportInfoFilePath)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            Logger.logInfo(LOG_TAG, "Storage permission granted by user on request.")
            if (requestCode == REQUEST_GRANT_STORAGE_PERMISSION_FOR_SAVE_FILE) {
                mReportInfo?.let { info ->
                    ShareUtils.saveTextToFile(
                        this,
                        info.reportSaveFileLabel,
                        info.reportSaveFilePath,
                        ReportInfo.getReportInfoMarkdownString(info),
                        true,
                        -1
                    )
                }
            }
        } else {
            Logger.logInfo(LOG_TAG, "Storage permission denied by user on request.")
        }
    }

    private fun generateReportActivityMarkdownString(info: ReportInfo): String {
        val reportString = StringBuilder()

        if (info.reportStringPrefix != null) {
            reportString.append(info.reportStringPrefix)
        }

        var reportMarkdownString: String? = ReportInfo.getReportInfoMarkdownString(info)
        val reportMarkdownStringSize = utf8ByteLength(reportMarkdownString!!)
        var truncated = false
        if (reportMarkdownStringSize > ACTIVITY_TEXT_SIZE_LIMIT_IN_BYTES) {
            Logger.logVerbose(
                LOG_TAG,
                "${info.reportTitle} report string size $reportMarkdownStringSize is greater than $ACTIVITY_TEXT_SIZE_LIMIT_IN_BYTES and will be truncated"
            )
            reportString.append(
                DataUtils.getTruncatedCommandOutput(
                    reportMarkdownString,
                    ACTIVITY_TEXT_SIZE_LIMIT_IN_BYTES,
                    true,
                    false,
                    true
                )
            )
            truncated = true
        } else {
            reportString.append(reportMarkdownString)
        }

        @Suppress("UNUSED_VALUE")
        reportMarkdownString = null

        if (info.reportStringSuffix != null) {
            reportString.append(info.reportStringSuffix)
        }

        val reportStringSize = reportString.length
        return when {
            reportStringSize > ACTIVITY_TEXT_SIZE_LIMIT_IN_BYTES -> {
                Logger.logVerbose(
                    LOG_TAG,
                    "${info.reportTitle} report string total size $reportStringSize is greater than $ACTIVITY_TEXT_SIZE_LIMIT_IN_BYTES and will be truncated"
                )
                getString(R.string.msg_report_truncated) +
                    DataUtils.getTruncatedCommandOutput(
                        reportString.toString(),
                        ACTIVITY_TEXT_SIZE_LIMIT_IN_BYTES,
                        true,
                        false,
                        false
                    )
            }
            truncated -> getString(R.string.msg_report_truncated) + reportString.toString()
            else -> reportString.toString()
        }
    }

    class NewInstanceResult internal constructor(
        @JvmField val contentIntent: Intent?,
        @JvmField val deleteIntent: Intent?
    )

    class ReportActivityBroadcastReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent == null) return
            val action = intent.action
            Logger.logVerbose(RECEIVER_LOG_TAG, "onReceive: \"$action\" action")

            if (ACTION_DELETE_REPORT_INFO_OBJECT_FILE == action) {
                val bundle = intent.extras ?: return
                if (bundle.containsKey(EXTRA_REPORT_INFO_OBJECT_FILE_PATH)) {
                    deleteReportInfoFile(context, bundle.getString(EXTRA_REPORT_INFO_OBJECT_FILE_PATH))
                }
            }
        }

        companion object {
            private const val RECEIVER_LOG_TAG = "ReportActivityBroadcastReceiver"
        }
    }

    companion object {
        private val CLASS_NAME = ReportActivity::class.java.canonicalName!!
        private val ACTION_DELETE_REPORT_INFO_OBJECT_FILE = "$CLASS_NAME.ACTION_DELETE_REPORT_INFO_OBJECT_FILE"

        private val EXTRA_REPORT_INFO_OBJECT = "$CLASS_NAME.EXTRA_REPORT_INFO_OBJECT"
        private val EXTRA_REPORT_INFO_OBJECT_FILE_PATH = "$CLASS_NAME.EXTRA_REPORT_INFO_OBJECT_FILE_PATH"

        private const val CACHE_DIR_BASENAME = "report_activity"
        private const val CACHE_FILE_BASENAME_PREFIX = "report_info_"

        const val REQUEST_GRANT_STORAGE_PERMISSION_FOR_SAVE_FILE = 1000
        const val ACTIVITY_TEXT_SIZE_LIMIT_IN_BYTES = 1000 * 1024 // 1MB

        private const val LOG_TAG = "ReportActivity"

        @JvmStatic
        fun startReportActivity(context: Context, reportInfo: ReportInfo) {
            val result = newInstance(context, reportInfo)
            val contentIntent = result.contentIntent ?: return
            context.startActivity(contentIntent)
        }

        @JvmStatic
        fun newInstance(context: Context, reportInfo: ReportInfo): NewInstanceResult {
            val size = DataUtils.getSerializedSize(reportInfo)
            return if (size > DataUtils.TRANSACTION_SIZE_LIMIT_IN_BYTES) {
                val reportInfoDirectoryPath = getReportInfoDirectoryPath(context)
                val reportInfoFilePath = "$reportInfoDirectoryPath/$CACHE_FILE_BASENAME_PREFIX${reportInfo.reportTimestamp}"
                Logger.logVerbose(
                    LOG_TAG,
                    "${reportInfo.reportTitle} ${ReportInfo::class.java.simpleName} serialized object size $size is greater than ${DataUtils.TRANSACTION_SIZE_LIMIT_IN_BYTES} and it will be written to file at path \"$reportInfoFilePath\""
                )
                val error = FileUtils.writeSerializableObjectToFile(
                    ReportInfo::class.java.simpleName,
                    reportInfoFilePath,
                    reportInfo
                )
                if (error != null) {
                    Logger.logErrorExtended(LOG_TAG, error.toString())
                    Logger.showToast(context, Error.getMinimalErrorString(error), true)
                    return NewInstanceResult(null, null)
                }

                NewInstanceResult(
                    createContentIntent(context, null, reportInfoFilePath),
                    createDeleteIntent(context, reportInfoFilePath)
                )
            } else {
                NewInstanceResult(createContentIntent(context, reportInfo, null), null)
            }
        }

        private fun createContentIntent(
            context: Context,
            reportInfo: ReportInfo?,
            reportInfoFilePath: String?
        ): Intent {
            val intent = Intent(context, ReportActivity::class.java)
            val bundle = Bundle()
            if (reportInfoFilePath != null) {
                bundle.putString(EXTRA_REPORT_INFO_OBJECT_FILE_PATH, reportInfoFilePath)
            } else {
                bundle.putSerializable(EXTRA_REPORT_INFO_OBJECT, reportInfo)
            }
            intent.putExtras(bundle)
            intent.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NEW_DOCUMENT
            return intent
        }

        private fun createDeleteIntent(context: Context, reportInfoFilePath: String?): Intent? {
            if (reportInfoFilePath == null) return null
            return Intent(context, ReportActivityBroadcastReceiver::class.java).apply {
                action = ACTION_DELETE_REPORT_INFO_OBJECT_FILE
                putExtras(Bundle().apply {
                    putString(EXTRA_REPORT_INFO_OBJECT_FILE_PATH, reportInfoFilePath)
                })
            }
        }

        private fun getReportInfoDirectoryPath(context: Context): String {
            return "${FileUtils.getCanonicalPath(context.cacheDir.absolutePath, null)}/$CACHE_DIR_BASENAME"
        }

        private fun deleteReportInfoFile(context: Context?, reportInfoFilePath: String?) {
            if (context == null || reportInfoFilePath == null) return

            val reportInfoDirectoryPath = getReportInfoDirectoryPath(context)
            val canonicalPath = FileUtils.getCanonicalPath(reportInfoFilePath, null)
            if (canonicalPath != reportInfoDirectoryPath && canonicalPath.startsWith("$reportInfoDirectoryPath/")) {
                Logger.logVerbose(
                    LOG_TAG,
                    "Deleting ${ReportInfo::class.java.simpleName} serialized object file at path \"$canonicalPath\""
                )
                val error = FileUtils.deleteRegularFile(ReportInfo::class.java.simpleName, canonicalPath, true)
                if (error != null) {
                    Logger.logErrorExtended(LOG_TAG, error.toString())
                }
            } else {
                Logger.logError(
                    LOG_TAG,
                    "Not deleting ${ReportInfo::class.java.simpleName} serialized object file at path \"$canonicalPath\" since its not under \"$reportInfoDirectoryPath\""
                )
            }
        }

        @JvmStatic
        fun deleteReportInfoFilesOlderThanXDays(
            context: Context,
            days: Int,
            isSynchronous: Boolean
        ): Error? {
            return if (isSynchronous) {
                deleteReportInfoFilesOlderThanXDaysInner(context, days)
            } else {
                Thread {
                    val error = deleteReportInfoFilesOlderThanXDaysInner(context, days)
                    if (error != null) {
                        Logger.logErrorExtended(LOG_TAG, error.toString())
                    }
                }.start()
                null
            }
        }

        private fun deleteReportInfoFilesOlderThanXDaysInner(context: Context, days: Int): Error? {
            val reportInfoDirectoryPath = getReportInfoDirectoryPath(context)
            Logger.logVerbose(
                LOG_TAG,
                "Deleting ${ReportInfo::class.java.simpleName} serialized object files under directory path \"$reportInfoDirectoryPath\" older than $days days"
            )
            return FileUtils.deleteFilesOlderThanXDays(
                ReportInfo::class.java.simpleName,
                reportInfoDirectoryPath,
                null,
                days,
                true,
                FileType.REGULAR.value
            )
        }
    }
}

private sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Bullet(val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data object Divider : MarkdownBlock
}

private fun parseMarkdownBlocks(markdown: String): List<MarkdownBlock> {
    if (markdown.isEmpty()) return emptyList()
    val blocks = ArrayList<MarkdownBlock>()
    val lines = markdown.replace("\r\n", "\n").split('\n')
    var index = 0
    val paragraphBuffer = StringBuilder()

    fun flushParagraph() {
        val text = paragraphBuffer.toString().trim()
        if (text.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(text))
        }
        paragraphBuffer.setLength(0)
    }

    while (index < lines.size) {
        val line = lines[index]
        val trimmed = line.trim()

        if (trimmed.startsWith("```")) {
            flushParagraph()
            val lang = trimmed.removePrefix("```").trim()
            val codeBuf = StringBuilder()
            index++
            while (index < lines.size && !lines[index].trim().startsWith("```")) {
                if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                codeBuf.append(lines[index])
                index++
            }
            blocks.add(MarkdownBlock.CodeBlock(lang, codeBuf.toString()))
            index++
            continue
        }

        when {
            trimmed.isEmpty() -> flushParagraph()
            trimmed == "---" || trimmed == "***" || trimmed == "##" -> {
                flushParagraph()
                blocks.add(MarkdownBlock.Divider)
            }
            trimmed.startsWith("### ") -> {
                flushParagraph()
                blocks.add(MarkdownBlock.Heading(3, trimmed.removePrefix("### ").trim()))
            }
            trimmed.startsWith("## ") -> {
                flushParagraph()
                blocks.add(MarkdownBlock.Heading(2, trimmed.removePrefix("## ").trim()))
            }
            trimmed.startsWith("# ") -> {
                flushParagraph()
                blocks.add(MarkdownBlock.Heading(1, trimmed.removePrefix("# ").trim()))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushParagraph()
                blocks.add(MarkdownBlock.Bullet(trimmed.drop(2).trim()))
            }
            else -> {
                if (paragraphBuffer.isNotEmpty()) paragraphBuffer.append('\n')
                paragraphBuffer.append(line)
            }
        }
        index++
    }
    flushParagraph()
    return blocks
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReportScreen(
    title: String,
    markdown: String,
    canSaveToFile: Boolean,
    onNavigateBack: () -> Unit,
    onCopyAll: () -> Unit,
    onShareAll: () -> Unit,
    onSaveToFile: () -> Unit,
    onCopySnippet: (String) -> Unit
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    IconButton(onClick = onCopyAll) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_shared_content_copy),
                            contentDescription = stringResource(R.string.action_copy)
                        )
                    }
                    IconButton(onClick = onShareAll) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = stringResource(R.string.action_share)
                        )
                    }
                    if (canSaveToFile) {
                        IconButton(onClick = onSaveToFile) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_shared_save),
                                contentDescription = stringResource(R.string.action_save_to_file)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        SelectionContainer {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                itemsIndexed(
                    items = blocks,
                    key = { index, block -> "${index}_${block.javaClass.simpleName}" }
                ) { _, block ->
                    val linkColor = MaterialTheme.colorScheme.primary
                    val codeBgColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    when (block) {
                        is MarkdownBlock.Heading -> {
                            val style = when (block.level) {
                                1 -> MaterialTheme.typography.headlineSmall
                                2 -> MaterialTheme.typography.titleMedium
                                else -> MaterialTheme.typography.titleSmall
                            }
                            val annotated = remember(block.text, linkColor, codeBgColor) {
                                formatInlineMarkdown(block.text, linkColor, codeBgColor)
                            }
                            Text(
                                text = annotated,
                                style = style,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        is MarkdownBlock.CodeBlock -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 2.dp)
                                    ) {
                                        Text(
                                            text = block.language.ifEmpty { "output" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { onCopySnippet(block.code) },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = ImageVector.vectorResource(R.drawable.ic_shared_content_copy),
                                                contentDescription = stringResource(R.string.action_copy),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = block.code,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .horizontalScroll(rememberScrollState())
                                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                    )
                                }
                            }
                        }
                        is MarkdownBlock.Bullet -> {
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                val bulletAnnotated = remember(block.text, linkColor, codeBgColor) {
                                    formatInlineMarkdown(block.text, linkColor, codeBgColor)
                                }
                                Text(
                                    text = bulletAnnotated,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        is MarkdownBlock.Paragraph -> {
                            val paraAnnotated = remember(block.text, linkColor, codeBgColor) {
                                formatInlineMarkdown(block.text, linkColor, codeBgColor)
                            }
                            Text(
                                text = paraAnnotated,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        MarkdownBlock.Divider -> {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }
}

private val INLINE_TOKEN_REGEX = Regex("""(\*\*[^*]+\*\*|`[^`]+`|\[[^\]]+\]\([^)]+\)|https?://\S+)""")

private fun formatInlineMarkdown(
    text: String,
    linkColor: androidx.compose.ui.graphics.Color,
    codeBgColor: androidx.compose.ui.graphics.Color
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(token.substring(2, token.length - 2))
                pop()
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = codeBgColor
                    )
                )
                append(" ${token.substring(1, token.length - 1)} ")
                pop()
            }
            token.startsWith("[") && token.contains("](") && token.endsWith(")") -> {
                val sep = token.indexOf("](")
                val label = token.substring(1, sep)
                val url = token.substring(sep + 2, token.length - 1)
                if (url.startsWith("http://", ignoreCase = true) ||
                    url.startsWith("https://", ignoreCase = true)
                ) {
                    pushLink(
                        LinkAnnotation.Url(
                            url = url,
                            styles = TextLinkStyles(
                                SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline
                                )
                            )
                        )
                    )
                    append(label)
                    pop()
                } else {
                    append(label)
                }
            }
            token.startsWith("http://") || token.startsWith("https://") -> {
                val cleaned = token.trimEnd('.', ',', ')', ';')
                val trailing = token.substring(cleaned.length)
                pushLink(
                    LinkAnnotation.Url(
                        url = cleaned,
                        styles = TextLinkStyles(
                            SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline
                            )
                        )
                    )
                )
                append(cleaned)
                pop()
                if (trailing.isNotEmpty()) append(trailing)
            }
            else -> append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

private fun utf8ByteLength(s: String): Int {
    var count = 0
    var i = 0
    val len = s.length
    while (i < len) {
        val ch = s[i]
        when {
            ch.code <= 0x7F -> count += 1
            ch.code <= 0x7FF -> count += 2
            Character.isHighSurrogate(ch) && i + 1 < len && Character.isLowSurrogate(s[i + 1]) -> {
                count += 4
                i++
            }
            else -> count += 3
        }
        i++
    }
    return count
}
