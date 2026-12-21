package com.termux.app.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Environment
import androidx.core.graphics.drawable.toDrawable
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.termux.BuildConfig
import com.termux.R
import com.termux.app.models.UserAction
import com.termux.app.settings.TermuxConfigBackupManager
import com.termux.app.styling.StylingTab
import com.termux.app.ui.settings.SettingsViewModel
import com.termux.app.ui.settings.TermuxExpressiveSettingsScreen
import com.termux.app.ui.settings.TermuxSettingsNavigationCallbacks
import com.termux.app.ui.theme.TermuxTheme
import com.termux.app.ui.theme.isTermuxDarkThemeActive
import com.termux.app.ui.theme.shouldUseTermuxDarkTheme
import com.termux.shared.activities.ReportActivity
import com.termux.shared.android.AndroidUtils
import com.termux.shared.file.FileUtils
import com.termux.shared.interact.ShareUtils
import com.termux.shared.logger.Logger
import com.termux.shared.models.ReportInfo
import com.termux.shared.termux.TermuxConstants
import com.termux.shared.termux.TermuxUtils
import com.termux.shared.ui.ExpressiveToastHost
import com.termux.shared.ui.TermuxToastBus
import com.termux.shared.ui.ToastTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

class SettingsActivity : ComponentActivity() {

    private val isLaunchingReport = AtomicBoolean(false)
    private lateinit var settingsViewModel: SettingsViewModel
    private var hasResumedOnce = false

    private val backupCreateLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        TermuxConfigBackupManager.exportBackup(this@SettingsActivity, out)
                    } ?: throw IllegalStateException("Cannot write selected destination")
                }
            }
            result.fold(
                onSuccess = { stats ->
                    TermuxToastBus.show(
                        getString(R.string.backup_export_success, stats.filesCount, stats.prefsCount),
                        false,
                        ToastTone.INFO
                    )
                },
                onFailure = { err ->
                    Logger.logStackTraceWithMessage("SettingsActivity", "Backup export failed", err)
                    TermuxToastBus.show(
                        getString(R.string.backup_failed, err.localizedMessage ?: "error"),
                        true,
                        ToastTone.ERROR
                    )
                }
            )
        }
    }

    private val backupRestoreLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { input ->
                        TermuxConfigBackupManager.importBackup(this@SettingsActivity, input)
                    } ?: throw IllegalStateException("Cannot read selected backup archive")
                }
            }
            result.fold(
                onSuccess = { stats ->
                    settingsViewModel.reloadAsync()
                    TermuxToastBus.show(
                        getString(R.string.backup_import_success, stats.filesCount, stats.prefsCount),
                        false,
                        ToastTone.INFO
                    )
                },
                onFailure = { err ->
                    Logger.logStackTraceWithMessage("SettingsActivity", "Backup restore failed", err)
                    TermuxToastBus.show(
                        getString(R.string.backup_failed, err.localizedMessage ?: "error"),
                        true,
                        ToastTone.ERROR
                    )
                }
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialDark = isTermuxDarkThemeActive(resources.configuration, this)
        window.setBackgroundDrawable((if (initialDark) 0xFF000000.toInt() else 0xFFFAFAFA.toInt()).toDrawable())
        val initialStyle = if (initialDark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = initialStyle, navigationBarStyle = initialStyle)

        settingsViewModel = ViewModelProvider(
            this,
            SettingsViewModel.Factory(applicationContext)
        )[SettingsViewModel::class.java]

        setContent {
            val uiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
            val darkTheme = shouldUseTermuxDarkTheme(uiState.corePrefs.properties.nightMode)
            LaunchedEffect(darkTheme) {
                window.setBackgroundDrawable((if (darkTheme) 0xFF000000.toInt() else 0xFFFAFAFA.toInt()).toDrawable())
                val style = if (darkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            val initialRouteName = remember { intent?.getStringExtra(EXTRA_INITIAL_ROUTE) }
            val callbacks = remember(settingsViewModel) {
                settingsViewModel.createCallbacks(
                    TermuxSettingsNavigationCallbacks(
                        onNavigateBack = { finish() },
                        onOpenStyling = { startActivity(TermuxStylingActivity.newIntent(this@SettingsActivity)) },
                        onOpenBackgroundStyling = { startActivity(TermuxStylingActivity.newIntent(this@SettingsActivity, StylingTab.BACKGROUND)) },
                        onOpenExtraKeysEditor = { startActivity(Intent(this@SettingsActivity, ExtraKeysEditorActivity::class.java)) },
                        onBackupConfig = {
                            backupCreateLauncher.launch(TermuxConfigBackupManager.suggestedBackupFileName())
                        },
                        onRestoreConfig = {
                            backupRestoreLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        },
                        onOpenHelp = { startActivity(Intent(this@SettingsActivity, HelpActivity::class.java)) },
                        onOpenAbout = { openAbout() },
                        onOpenReport = { openReport() }
                    )
                )
            }

            TermuxTheme(darkTheme = darkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    TermuxExpressiveSettingsScreen(
                        appVersion = BuildConfig.VERSION_NAME,
                        uiState = uiState,
                        callbacks = callbacks,
                        initialRouteName = initialRouteName
                    )
                    ExpressiveToastHost()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasResumedOnce) {
            settingsViewModel.reloadAsync()
        } else {
            hasResumedOnce = true
        }
    }

    private fun openAbout() {
        if (!isLaunchingReport.compareAndSet(false, true)) return
        lifecycleScope.launch {
            try {
                val reportInfo = withContext(Dispatchers.IO) {
                    val title = getString(R.string.about_preference_title)
                    val aboutString = buildString {
                        append("## Termux Geka\n\n")
                        append("Unofficial personal fork of `termux/termux-app` (modified 2026).\n\n")
                        append("### Licenses & Third-Party Notices\n\n")
                        append("- **Main License**: GNU GPLv3 only (`COPYING`, `LICENSE.md`)\n")
                        append("- **Upstream Termux & Termux:Styling**: GPLv3 only; Android Terminal Emulator: Apache-2.0\n")
                        append("- **Rust Core (`termux-core`)**: `alacritty_terminal` (Apache-2.0) and permissive Rust crates (MIT / Apache-2.0 / 0BSD / Zlib / Unlicense / Unicode-3.0)\n")
                        append("- **Bundled Font**: JetBrains Mono (SIL OFL 1.1, `assets/fonts/OFL.txt`) patched with Nerd Fonts (MIT License)\n")
                        append("- **Built-in Color Schemes**: `termux-styling` (GPLv3) and upstream theme authors (MIT / Apache-2.0)\n")
                        append("- **Android / Kotlin Libraries**: AndroidX, Jetpack Compose, Material 3, Kotlin Coroutines, HiddenApiBypass (Apache-2.0); `desugar_jdk_libs` (GPLv2 with Classpath Exception); see `THIRD_PARTY_LICENSES.md` for full list.\n\n")
                        append(TermuxUtils.getAppInfoMarkdownString(this@SettingsActivity, TermuxUtils.AppInfoMode.TERMUX_AND_PLUGIN_PACKAGES))
                        append("\n\n").append(AndroidUtils.getDeviceInfoMarkdownString(this@SettingsActivity, true))
                        append("\n\n").append(TermuxUtils.getImportantLinksMarkdownString(this@SettingsActivity))
                    }
                    val userActionName = UserAction.ABOUT.getName()
                    ReportInfo(userActionName, TermuxConstants.TERMUX_APP.TERMUX_SETTINGS_ACTIVITY_NAME, title).apply {
                        reportString = aboutString
                        setReportSaveFileLabelAndPath(
                            userActionName,
                            Environment.getExternalStorageDirectory().toString() + "/" +
                                FileUtils.sanitizeFileName(TermuxConstants.TERMUX_APP_NAME + "-" + userActionName + ".log", true, true)
                        )
                    }
                }
                if (!isFinishing && !isDestroyed) {
                    ReportActivity.startReportActivity(this@SettingsActivity, reportInfo)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.logStackTraceWithMessage("SettingsActivity", "Failed to open About report", e)
            } finally {
                isLaunchingReport.set(false)
            }
        }
    }

    private fun openReport() {
        if (!isLaunchingReport.compareAndSet(false, true)) return
        lifecycleScope.launch {
            try {
                val reportInfo = withContext(Dispatchers.IO) {
                    val title = getString(R.string.settings_system_report_title)
                    val userActionName = UserAction.REPORT_ISSUE_FROM_TRANSCRIPT.getName()
                    ReportInfo(userActionName, TermuxConstants.TERMUX_APP.TERMUX_SETTINGS_ACTIVITY_NAME, title).apply {
                        reportString = TermuxUtils.getReportIssueMarkdownString(this@SettingsActivity)
                    }
                }
                if (!isFinishing && !isDestroyed) {
                    ReportActivity.startReportActivity(this@SettingsActivity, reportInfo)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.logStackTraceWithMessage("SettingsActivity", "Failed to open System Report", e)
            } finally {
                isLaunchingReport.set(false)
            }
        }
    }

    companion object {
        const val EXTRA_INITIAL_ROUTE = "extra_initial_route"
        const val ROUTE_SPLIT_PANE = "split_pane"

        @JvmStatic
        fun newIntentForSplitPane(context: Context): Intent =
            Intent(context, SettingsActivity::class.java).putExtra(EXTRA_INITIAL_ROUTE, ROUTE_SPLIT_PANE)
    }
}
