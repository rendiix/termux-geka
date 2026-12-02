package com.termux.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.automirrored.filled.Subject
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AdsClick
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.EditAttributes
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PanToolAlt
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwipeVertical
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.R
import com.termux.app.terminal.split.SplitLayoutPreset
import com.termux.app.ui.components.StatusPill
import com.termux.app.ui.terminal.SnapLayoutWireframePreview
import com.termux.shared.logger.Logger

@Composable
internal fun MainSettingsContent(
    appVersion: String,
    navigation: TermuxSettingsNavigationCallbacks,
    onNavigateRoute: (SettingsRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = "Terminal & Kontrol")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Terminal,
                title = "Tampilan & Terminal",
                subtitle = "Kursor, layar penuh, bell, riwayat & margin",
                onClick = { onNavigateRoute(SettingsRoute.APPEARANCE_TERMINAL) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Palette,
                title = "Tema & Font Terminal",
                subtitle = "Pilih tema warna & font terminal bawaan",
                onClick = navigation.onOpenStyling
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Keyboard,
                title = "Keyboard & Tombol",
                subtitle = "Soft keyboard, tombol back, volume & pintasan",
                onClick = { onNavigateRoute(SettingsRoute.KEYBOARD_INPUT) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.GridView,
                title = "Extra Keys",
                subtitle = stringResource(R.string.extra_keys_settings_subtitle),
                onClick = navigation.onOpenExtraKeysEditor
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.GridView,
                title = "Multi-Window & Pane",
                subtitle = "Pilih preset layout (maks 6), gaya toolbar & drag tukar panel",
                onClick = { onNavigateRoute(SettingsRoute.EXTRA_KEYS_SPLIT_PANE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.TouchApp,
                title = "Gesture & Sentuhan",
                subtitle = "Aksi ketukan, responsivitas, zoom & haptic",
                onClick = { onNavigateRoute(SettingsRoute.GESTURES) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.BugReport,
                title = "Diagnostik & Notifikasi",
                subtitle = "Level log, key logging, notifikasi & toast",
                onClick = { onNavigateRoute(SettingsRoute.DIAGNOSTICS) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Informasi & Bantuan")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.HelpOutline,
                title = "Bantuan & Dokumentasi",
                subtitle = "Buka panduan & Termux Wiki",
                onClick = navigation.onOpenHelp
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Extension,
                title = "System Report",
                subtitle = "Log diagnostik crash, environment & package info",
                onClick = navigation.onOpenReport
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Info,
                title = "Tentang Termux",
                subtitle = "Versi $appVersion, lisensi GPLv3 & kontributor",
                onClick = navigation.onOpenAbout
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.VolunteerActivism,
                title = "Donasi & Komunitas",
                subtitle = "Dukung pengembangan Termux",
                onClick = navigation.onOpenDonate
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxAppearanceSettingsContent(
    corePrefs: TermuxCorePreferencesState,
    callbacks: TermuxCoreSettingsCallbacks,
    onPickTarget: (AppearancePickerTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val props = corePrefs.properties
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = "Tampilan & Kursor")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.EditAttributes,
                title = "Gaya Kursor",
                subtitle = cursorStyleLabel(props.cursorStyle),
                onClick = { onPickTarget(AppearancePickerTarget.CURSOR_STYLE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Timer,
                title = "Kedipan Kursor",
                subtitle = cursorBlinkRateLabel(props.cursorBlinkRate),
                onClick = { onPickTarget(AppearancePickerTarget.CURSOR_BLINK_RATE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.BrightnessMedium,
                title = "Tema Antarmuka",
                subtitle = nightModeLabel(props.nightMode),
                onClick = { onPickTarget(AppearancePickerTarget.NIGHT_MODE) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Fullscreen,
                title = "Mode Layar Penuh",
                subtitle = "Sembunyikan bilah status saat terminal aktif",
                checked = props.fullscreen,
                onCheckedChange = callbacks.onToggleFullscreen
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.BrightnessHigh,
                title = "Layar Tetap Menyala",
                subtitle = "Cegah layar tidur otomatis saat terminal dibuka",
                checked = corePrefs.keepScreenOn,
                onCheckedChange = callbacks.onToggleKeepScreenOn
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Tune,
                title = "Penyesuaian Margin Terminal",
                subtitle = "Sesuaikan margin bawah agar extra keys tidak tertutup keyboard",
                checked = corePrefs.terminalMarginAdjustment,
                onCheckedChange = callbacks.onToggleTerminalMarginAdjustment
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Perilaku Terminal")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Vibration,
                title = "Karakter Bell",
                subtitle = bellBehaviourLabel(props.bellBehaviour),
                onClick = { onPickTarget(AppearancePickerTarget.BELL_BEHAVIOUR) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.History,
                title = "Kapasitas Riwayat Baris",
                subtitle = transcriptRowsLabel(props.transcriptRows),
                onClick = { onPickTarget(AppearancePickerTarget.TRANSCRIPT_ROWS) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Link,
                title = "Buka URL Langsung saat Ketuk",
                subtitle = "Buka tautan di transkrip tanpa perlu seleksi manual",
                checked = props.onClickUrlOpen,
                onCheckedChange = callbacks.onToggleOnClickUrlOpen
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Pemulihan")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = "Reset Tampilan & Terminal ke Default",
                subtitle = "Kursor Bar, 500ms, Ikuti Sistem, Getar, 2.000 baris",
                onClick = callbacks.onResetAppearanceDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxKeyboardSettingsContent(
    corePrefs: TermuxCorePreferencesState,
    callbacks: TermuxCoreSettingsCallbacks,
    onPickTarget: (KeyboardPickerTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val props = corePrefs.properties
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = "Keyboard Virtual")
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.Keyboard,
                title = "Aktifkan Soft Keyboard",
                subtitle = "Tampilkan keyboard virtual saat terminal disentuh",
                checked = corePrefs.softKeyboardEnabled,
                onCheckedChange = callbacks.onToggleSoftKeyboard
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Keyboard,
                title = "Hanya Jika Tanpa Keyboard Fisik",
                subtitle = "Nonaktifkan soft keyboard otomatis saat keyboard eksternal terhubung",
                checked = corePrefs.softKeyboardOnlyIfNoHardware,
                onCheckedChange = callbacks.onToggleSoftKeyboardOnlyIfNoHardware
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.KeyboardHide,
                title = "Sembunyikan Keyboard saat Mulai",
                subtitle = "Jangan buka keyboard virtual otomatis ketika Termux diluncurkan",
                checked = props.hideSoftKeyboardOnStartup,
                onCheckedChange = callbacks.onToggleHideSoftKeyboardOnStartup
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Code,
                title = "Input Berbasis Karakter",
                subtitle = "Kirim karakter langsung tanpa buffering kata IME (cocok untuk TUI/Vim)",
                checked = props.enforceCharBasedInput,
                onCheckedChange = callbacks.onToggleEnforceCharBasedInput
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Tune,
                title = "Perilaku Toggle Keyboard",
                subtitle = softKeyboardToggleLabel(props.softKeyboardToggleBehaviour),
                onClick = { onPickTarget(KeyboardPickerTarget.SOFT_KEYBOARD_TOGGLE) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Tombol Fisik & Pintasan")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.KeyboardReturn,
                title = "Fungsi Tombol Back",
                subtitle = backKeyLabel(props.backKeyBehaviour),
                onClick = { onPickTarget(KeyboardPickerTarget.BACK_KEY) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.VolumeUp,
                title = "Fungsi Tombol Volume",
                subtitle = volumeKeysLabel(props.volumeKeysBehaviour),
                onClick = { onPickTarget(KeyboardPickerTarget.VOLUME_KEYS) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.DoNotDisturbOn,
                title = "Nonaktifkan Pintasan Keyboard Fisik",
                subtitle = "Matikan shortcut Ctrl+Alt internal agar aplikasi terminal menangani sendiri",
                checked = props.disableHardwareKeyboardShortcuts,
                onCheckedChange = callbacks.onToggleDisableHardwareKeyboardShortcuts
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Terminal,
                title = "Workaround Ctrl+Space",
                subtitle = "Perbaiki pengiriman karakter NUL dari Ctrl+Space pada beberapa keyboard",
                checked = props.ctrlSpaceWorkaround,
                onCheckedChange = callbacks.onToggleCtrlSpaceWorkaround
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Pemulihan")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = "Reset Keyboard & Tombol ke Default",
                subtitle = "Soft keyboard aktif, Back standar, Volume kontrol terminal",
                onClick = callbacks.onResetKeyboardDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxGestureSettingsContent(
    gesturePrefs: TermuxGesturePreferencesState,
    callbacks: TermuxGestureSettingsCallbacks,
    onPickGestureAction: (GestureActionTarget) -> Unit,
    onPickTapResponseMode: () -> Unit,
    onPickMouseTarget: (MousePickerTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = "Aksi Ketukan Terminal")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.TouchApp,
                title = "Single Tap (1x Ketuk)",
                subtitle = "${gestureActionLabel(gesturePrefs.singleTapAction)} (link/path tetap prioritas)",
                onClick = { onPickGestureAction(GestureActionTarget.SINGLE_TAP) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.AdsClick,
                title = "Double Tap (2x Ketuk)",
                subtitle = gestureActionLabel(gesturePrefs.doubleTapAction),
                onClick = { onPickGestureAction(GestureActionTarget.DOUBLE_TAP) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.AutoMirrored.Filled.Subject,
                title = "Triple Tap (3x Ketuk)",
                subtitle = gestureActionLabel(gesturePrefs.tripleTapAction),
                onClick = { onPickGestureAction(GestureActionTarget.TRIPLE_TAP) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.PanToolAlt,
                title = "Two-Finger Tap (Ketuk 2 Jari)",
                subtitle = gestureActionLabel(gesturePrefs.twoFingerTapAction),
                onClick = { onPickGestureAction(GestureActionTarget.TWO_FINGER_TAP) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Respons & Navigasi")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Speed,
                title = "Responsivitas Ketukan",
                subtitle = tapResponseModeLabel(gesturePrefs.tapResponseMode),
                onClick = onPickTapResponseMode
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.ZoomIn,
                title = "Pinch-to-Zoom",
                subtitle = "Cubitan 2 jari untuk memperbesar/memperkecil ukuran font",
                checked = gesturePrefs.pinchZoomEnabled,
                onCheckedChange = callbacks.onTogglePinchZoom
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.SwipeVertical,
                title = "Scroll 2 Jari",
                subtitle = "Geser vertikal 2 jari untuk scroll cepat atau wheel mouse tracking",
                checked = gesturePrefs.twoFingerScrollEnabled,
                onCheckedChange = callbacks.onToggleTwoFingerScroll
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Vibration,
                title = "Haptic Feedback Gesture",
                subtitle = "Getaran halus saat seleksi, batas scroll, scrollbar & pinch zoom",
                checked = gesturePrefs.hapticFeedbackEnabled,
                onCheckedChange = callbacks.onToggleGestureHaptics
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Simulasi Mouse (Mode TUI)")
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.Mouse,
                title = "Aktifkan Simulasi Mouse Sentuh",
                subtitle = "Ubah ketukan menjadi klik mouse saat aplikasi seperti nvim, tmux, atau htop aktif",
                checked = gesturePrefs.touchMouseEnabled,
                onCheckedChange = callbacks.onToggleTouchMouseEnabled
            )
            if (gesturePrefs.touchMouseEnabled) {
                SettingsRowDivider()
                SettingsItemRow(
                    icon = Icons.Default.AdsClick,
                    title = "Tap 1 Jari (Mode Mouse)",
                    subtitle = mouseClickActionLabel(gesturePrefs.mouseSingleTapAction),
                    onClick = { onPickMouseTarget(MousePickerTarget.MOUSE_SINGLE_TAP) }
                )
                SettingsRowDivider()
                SettingsItemRow(
                    icon = Icons.Default.PanToolAlt,
                    title = "Ketuk 2 Jari (Mode Mouse)",
                    subtitle = mouseClickActionLabel(gesturePrefs.mouseTwoFingerTapAction),
                    onClick = { onPickMouseTarget(MousePickerTarget.MOUSE_TWO_FINGER_TAP) }
                )
                SettingsRowDivider()
                SettingsItemRow(
                    icon = Icons.Default.MyLocation,
                    title = "Titik Klik 2 Jari",
                    subtitle = mouseTwoFingerAnchorLabel(gesturePrefs.mouseTwoFingerAnchor),
                    onClick = { onPickMouseTarget(MousePickerTarget.MOUSE_TWO_FINGER_ANCHOR) }
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Scroll & Navigasi (Mode TUI)")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.SwipeVertical,
                title = "Scroll 1 Jari (TUI)",
                subtitle = tuiOneFingerScrollModeLabel(gesturePrefs.tuiScrollMode),
                onClick = { onPickMouseTarget(MousePickerTarget.TUI_SCROLL_MODE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.PanToolAlt,
                title = "Scroll 2 Jari (TUI)",
                subtitle = tuiTwoFingerScrollModeLabel(gesturePrefs.tuiTwoFingerScrollMode),
                onClick = { onPickMouseTarget(MousePickerTarget.TUI_TWO_FINGER_SCROLL_MODE) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Speed,
                title = "Kecepatan Scroll TUI",
                subtitle = tuiScrollSpeedLabel(gesturePrefs.tuiScrollSpeed),
                onClick = { onPickMouseTarget(MousePickerTarget.TUI_SCROLL_SPEED) }
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Tune,
                title = "Balik Arah Scroll TUI",
                subtitle = "Tukar arah geser ke atas/bawah saat menggulir di aplikasi TUI",
                checked = gesturePrefs.tuiScrollInvert,
                onCheckedChange = callbacks.onToggleTuiScrollInvert
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Pemulihan")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = "Reset Gesture ke Default",
                subtitle = "1x Keyboard, 2x Select Word, 3x Select Line, 2 Jari Paste / Klik Kanan",
                onClick = callbacks.onResetDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxDiagnosticsSettingsContent(
    corePrefs: TermuxCorePreferencesState,
    callbacks: TermuxCoreSettingsCallbacks,
    onOpenLogLevelPicker: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val logLevelLabel = remember(corePrefs.logLevel, context) {
        Logger.getLogLevelLabel(context, corePrefs.logLevel, true)
    }
    val props = corePrefs.properties

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = "Logging")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.BugReport,
                title = "Level Log",
                subtitle = logLevelLabel,
                onClick = onOpenLogLevelPicker
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Code,
                title = "Log Input Tombol Terminal",
                subtitle = "Catat event keyboard & IME ke logcat untuk debugging",
                checked = corePrefs.terminalViewKeyLogging,
                onCheckedChange = callbacks.onToggleTerminalViewKeyLogging
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Notifikasi & Toast")
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.Notifications,
                title = "Notifikasi Error Plugin",
                subtitle = "Tampilkan notifikasi saat perintah plugin gagal",
                checked = corePrefs.pluginErrorNotifications,
                onCheckedChange = callbacks.onTogglePluginErrorNotifications
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.Notifications,
                title = "Notifikasi Laporan Crash",
                subtitle = "Beri tahu jika terjadi crash pada sesi sebelumnya",
                checked = corePrefs.crashReportNotifications,
                onCheckedChange = callbacks.onToggleCrashReportNotifications
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                icon = Icons.Default.NotificationsOff,
                title = "Sembunyikan Toast Ganti Sesi",
                subtitle = "Jangan tampilkan popup singkat saat berpindah sesi terminal",
                checked = props.disableSessionChangeToast,
                onCheckedChange = callbacks.onToggleDisableSessionChangeToast
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Pemulihan")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = "Reset Diagnostik & Notifikasi ke Default",
                subtitle = "Level log Normal, key logging mati, semua notifikasi aktif",
                onClick = callbacks.onResetDiagnosticsDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
internal fun TermuxSplitPaneSettingsContent(
    splitPanePrefs: TermuxSplitPanePreferencesState,
    callbacks: TermuxSplitPaneSettingsCallbacks,
    onPickTarget: (SplitPanePickerTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedIds = splitPanePrefs.enabledPresetIds
        .distinct()
        .take(SplitLayoutPreset.MAX_ENABLED_PRESETS)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        SettingsSectionHeader(title = "Toolbar Panel Split")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.Tune,
                title = "Tampilan Toolbar",
                subtitle = splitToolbarVisibilityLabel(splitPanePrefs.toolbarVisibility),
                onClick = { onPickTarget(SplitPanePickerTarget.TOOLBAR_VISIBILITY) }
            )
            SettingsRowDivider()
            SettingsItemRow(
                icon = Icons.Default.Palette,
                title = "Gaya Toolbar",
                subtitle = splitToolbarStyleLabel(splitPanePrefs.toolbarStyle),
                onClick = { onPickTarget(SplitPanePickerTarget.TOOLBAR_STYLE) }
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Interaksi Panel")
        SettingsGroupCard {
            SettingsSwitchRow(
                icon = Icons.Default.TouchApp,
                title = "Drag & Drop Tukar Posisi",
                subtitle = "Seret header panel (⋮⋮) ke panel lain untuk menukar posisi",
                checked = splitPanePrefs.dragSwapEnabled,
                onCheckedChange = callbacks.onToggleDragSwap
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp)
        ) {
            Text(
                text = "Layout di Snap Picker",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            StatusPill(
                label = "${selectedIds.size} / ${SplitLayoutPreset.MAX_ENABLED_PRESETS} dipilih",
                badgeColor = if (selectedIds.size >= SplitLayoutPreset.MAX_ENABLED_PRESETS) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }

        SettingsGroupCard {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp)
            ) {
                Text(
                    text = "Pilih hingga ${SplitLayoutPreset.MAX_ENABLED_PRESETS} posisi layout yang ditampilkan saat membuka menu Split.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SplitLayoutPreset.entries.chunked(2).forEach { rowPresets ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowPresets.forEach { preset ->
                            val isSelected = preset.id in selectedIds
                            val canAdd = selectedIds.size < SplitLayoutPreset.MAX_ENABLED_PRESETS
                            val canRemove = selectedIds.size > 1
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val next = if (isSelected) {
                                            if (canRemove) selectedIds.filter { it != preset.id } else selectedIds
                                        } else {
                                            if (canAdd) selectedIds + preset.id else selectedIds
                                        }
                                        if (next != selectedIds) {
                                            callbacks.onUpdateEnabledPresets(next)
                                        }
                                    }
                            ) {
                                SnapLayoutWireframePreview(
                                    preset = preset,
                                    isSelectedCard = isSelected,
                                    height = 68.dp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = if (isSelected) "✓ ${preset.label}" else preset.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (rowPresets.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        SettingsSectionHeader(title = "Pemulihan")
        SettingsGroupCard {
            SettingsItemRow(
                icon = Icons.Default.RestartAlt,
                title = "Reset Pengaturan Pane ke Default",
                subtitle = "6 preset standar, toolbar selalu tampil, gaya solid, drag aktif",
                onClick = callbacks.onResetDefaults
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
