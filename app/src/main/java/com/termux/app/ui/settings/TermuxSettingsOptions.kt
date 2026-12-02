package com.termux.app.ui.settings

import androidx.compose.runtime.Immutable
import com.termux.shared.termux.settings.preferences.TermuxPreferenceConstants.TERMUX_APP
import com.termux.shared.termux.settings.properties.TermuxPropertyConstants

@Immutable
internal data class SettingsPickerOption<T>(
    val value: T,
    val label: String,
    val description: String = ""
)

internal enum class SettingsRoute {
    MAIN,
    APPEARANCE_TERMINAL,
    KEYBOARD_INPUT,
    EXTRA_KEYS_SPLIT_PANE,
    GESTURES,
    DIAGNOSTICS
}

internal enum class GestureActionTarget(val title: String) {
    SINGLE_TAP("Single Tap (1x Ketuk)"),
    DOUBLE_TAP("Double Tap (2x Ketuk)"),
    TRIPLE_TAP("Triple Tap (3x Ketuk)"),
    TWO_FINGER_TAP("Two-Finger Tap (Ketuk 2 Jari)")
}

internal enum class AppearancePickerTarget {
    CURSOR_STYLE,
    CURSOR_BLINK_RATE,
    NIGHT_MODE,
    BELL_BEHAVIOUR,
    TRANSCRIPT_ROWS
}

internal enum class KeyboardPickerTarget {
    SOFT_KEYBOARD_TOGGLE,
    BACK_KEY,
    VOLUME_KEYS
}

internal enum class MousePickerTarget {
    MOUSE_SINGLE_TAP,
    MOUSE_TWO_FINGER_TAP,
    MOUSE_TWO_FINGER_ANCHOR,
    TUI_SCROLL_MODE,
    TUI_TWO_FINGER_SCROLL_MODE,
    TUI_SCROLL_SPEED
}

internal enum class SplitPanePickerTarget {
    TOOLBAR_VISIBILITY,
    TOOLBAR_STYLE
}

internal val splitToolbarVisibilityOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_ALWAYS,
        "Selalu Tampil",
        "Header panel selalu terlihat di bagian atas setiap panel split"
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_AUTO_HIDE,
        "Auto-Hide (2,5 detik)",
        "Tampil saat pindah/sentuh tepi atas panel, lalu tersembunyi otomatis"
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_VISIBILITY_HIDDEN,
        "Sembunyikan Total",
        "Hemat ruang maksimal — tidak menampilkan header panel (hanya border aktif)"
    )
)

internal val splitToolbarStyleOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_SOLID,
        "Normal (Solid)",
        "Bar penuh di atas panel dengan judul & tombol aksi"
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_COMPACT,
        "Kecil / Ringkas",
        "Bar lebih tipis (18dp) dan tombol lebih kecil agar ruang terminal lebih lega"
    ),
    SettingsPickerOption(
        TERMUX_APP.SPLIT_PANE_TOOLBAR_STYLE_TRANSPARENT,
        "Transparan (Floating)",
        "Pill mini transparan melayang di tengah atas panel tanpa memotong baris terminal"
    )
)

internal fun splitToolbarVisibilityLabel(mode: String): String =
    splitToolbarVisibilityOptions.firstOrNull { it.value == mode }?.label ?: "Selalu Tampil"

internal fun splitToolbarStyleLabel(style: String): String =
    splitToolbarStyleOptions.firstOrNull { it.value == style }?.label ?: "Normal (Solid)"

internal val mouseClickActionOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_LEFT_CLICK, "Klik Kiri Mouse", "Kirim event klik kiri mouse standar ke aplikasi TUI"),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_RIGHT_CLICK, "Klik Kanan Mouse", "Kirim event klik kanan (menu konteks / split / opsi di nvim/tmux)"),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_MIDDLE_CLICK, "Klik Tengah Mouse", "Kirim event klik tengah mouse"),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_SHELL_GESTURE, "Ikuti Gestur Shell Biasa", "Jangan kirim klik mouse; jalankan aksi gestur shell normal"),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ACTION_NONE, "Nonaktif", "Abaikan ketukan ini saat mode mouse tracking aktif")
)

internal val mouseTwoFingerAnchorOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ANCHOR_PRIMARY_FINGER, "Posisi Jari Pertama (Presisi)", "Klik jatuh tepat di posisi jari pertama yang menyentuh layar"),
    SettingsPickerOption(TERMUX_APP.GESTURE_MOUSE_ANCHOR_MIDPOINT, "Titik Tengah 2 Jari", "Klik jatuh di titik tengah antara kedua jari")
)

internal fun mouseClickActionLabel(action: String): String =
    mouseClickActionOptions.firstOrNull { it.value == action }?.label ?: "Nonaktif"

internal fun mouseTwoFingerAnchorLabel(anchor: String): String =
    mouseTwoFingerAnchorOptions.firstOrNull { it.value == anchor }?.label ?: "Posisi Jari Pertama (Presisi)"

internal val tuiOneFingerScrollModeOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, "Otomatis (Wheel Mouse / Panah)", "Kirim wheel jika mouse tracking aktif, atau tombol panah di alternate screen"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS, "Selalu Panah Atas/Bawah", "Geser 1 jari selalu mengirim panah atas/bawah di TUI (cocok untuk pager/menu)"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE, "Halaman (PageUp / PageDown)", "Gulir per halaman di less, man, vim, htop, atau tmux"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY, "Paksa Scroll History Terminal", "Abaikan mouse wheel di shell biasa agar scrollback tetap berjalan")
)

internal val tuiTwoFingerScrollModeOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_AUTO, "Otomatis (Wheel / PageUp-Down / History)", "Scroll history di shell biasa, wheel saat mouse tracking, PageUp/Down di TUI"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_PAGE, "Halaman (PageUp / PageDown)", "Selalu kirim PageUp/PageDown di TUI (tanpa Shift+Panah yang sering diabaikan)"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_ARROWS, "Panah Atas/Bawah", "Kirim tombol panah atas/bawah saat menggeser 2 jari di TUI"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_MODE_HISTORY, "Scroll History Terminal", "Selalu gulir riwayat terminal utama jika tersedia")
)

internal val tuiScrollSpeedOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_SLOW, "Lambat (Presisi)", "Langkah scroll lebih halus untuk daftar/editor padat (0.6x)"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_NORMAL, "Normal", "Kecepatan seimbang standar (1.0x)"),
    SettingsPickerOption(TERMUX_APP.GESTURE_TUI_SCROLL_SPEED_FAST, "Cepat", "Lebih responsif untuk log & dokumen panjang di TUI (1.65x)")
)

internal fun tuiOneFingerScrollModeLabel(mode: String): String =
    tuiOneFingerScrollModeOptions.firstOrNull { it.value == mode }?.label ?: "Otomatis (Wheel Mouse / Panah)"

internal fun tuiTwoFingerScrollModeLabel(mode: String): String =
    tuiTwoFingerScrollModeOptions.firstOrNull { it.value == mode }?.label ?: "Otomatis (Wheel / PageUp-Down / History)"

internal fun tuiScrollSpeedLabel(speed: String): String =
    tuiScrollSpeedOptions.firstOrNull { it.value == speed }?.label ?: "Normal"

internal val gestureActionOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_SHOW_KEYBOARD, "Tampilkan Keyboard", "Membuka atau memfokuskan keyboard virtual"),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_SELECT_WORD, "Pilih Kata (Select Word)", "Menandai satu kata penuh di posisi ketukan"),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_SELECT_LINE, "Pilih Baris Penuh (Select Line)", "Menandai satu baris logis lengkap"),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_PASTE, "Tempel Clipboard (Paste)", "Menempelkan isi clipboard langsung ke terminal"),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_CONTEXT_MENU, "Menu Konteks Terminal", "Membuka sheet kontrol sesi aktif"),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_TOGGLE_TOOLBAR, "Toggle Toolbar Extra Keys", "Tampilkan atau sembunyikan bar extra keys"),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_RESET_ZOOM, "Reset Zoom ke Ukuran Default", "Kembalikan ukuran font terminal ke bawaan"),
    SettingsPickerOption(TERMUX_APP.GESTURE_ACTION_NONE, "Tidak Ada Aksi", "Abaikan ketukan ini di area terminal")
)

internal val tapResponseModeOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TAP_RESPONSE_BALANCED,
        "Seimbang (~200ms)",
        "Menunggu sebentar agar double/triple tap tidak memicu single tap lebih dulu. Aplikasi mouse tracking (nvim/tmux) otomatis tetap 0ms."
    ),
    SettingsPickerOption(
        TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT,
        "Instan (0ms)",
        "Single tap langsung diproses tanpa jeda. Double/triple tap dapat memicu single tap lebih dulu."
    )
)

internal val cursorStyleOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BAR, "Garis (Bar)", "Garis vertikal tipis — nyaman untuk editing kode"),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_BLOCK, "Blok (Block)", "Kotak penuh yang menyorot seluruh sel karakter"),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_TERMINAL_CURSOR_STYLE_UNDERLINE, "Garis Bawah (Underline)", "Garis datar di bawah karakter aktif")
)

internal val cursorBlinkRateOptions: List<SettingsPickerOption<Int>> = listOf(
    SettingsPickerOption(0, "Mati (Statis)", "Kursor selalu menyala tanpa berkedip"),
    SettingsPickerOption(300, "Cepat (300ms)", "Interval kedipan cepat untuk visibilitas tinggi"),
    SettingsPickerOption(500, "Normal (500ms)", "Interval kedipan standar terminal"),
    SettingsPickerOption(800, "Lambat (800ms)", "Interval kedipan lebih tenang dan hemat daya")
)

internal val nightModeOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_NIGHT_MODE_SYSTEM, "Ikuti Sistem", "Menyesuaikan tema gelap/terang perangkat"),
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_NIGHT_MODE_TRUE, "Mode Gelap", "Selalu gunakan tema gelap"),
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_NIGHT_MODE_FALSE, "Mode Terang", "Selalu gunakan tema terang")
)

internal val bellBehaviourOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_VIBRATE, "Getar", "Bergetar singkat saat terminal menerima sinyal bell"),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_BEEP, "Bunyi", "Memutar nada peringatan singkat"),
    SettingsPickerOption(TermuxPropertyConstants.VALUE_BELL_BEHAVIOUR_IGNORE, "Abaikan", "Matikan getar dan suara sinyal bell")
)

internal val transcriptRowsOptions: List<SettingsPickerOption<Int>> = listOf(
    SettingsPickerOption(2000, "2.000 baris", "Ringan & hemat memori (bawaan Termux)"),
    SettingsPickerOption(5000, "5.000 baris", "Cukup untuk build dan log harian"),
    SettingsPickerOption(10000, "10.000 baris", "Ideal untuk output panjang atau debugging"),
    SettingsPickerOption(25000, "25.000 baris", "Riwayat scrollback ekstra panjang"),
    SettingsPickerOption(50000, "50.000 baris", "Kapasitas maksimal — butuh RAM lebih besar")
)

internal val softKeyboardToggleOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR_SHOW_HIDE, "Tampilkan / Sembunyikan", "Menutup atau membuka keyboard tanpa menonaktifkannya"),
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_SOFT_KEYBOARD_TOGGLE_BEHAVIOUR_ENABLE_DISABLE, "Aktifkan / Nonaktifkan", "Mematikan pemicu keyboard virtual saat toggle ditekan")
)

internal val backKeyOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_BACK, "Keluar / Tutup", "Tombol Back menutup pill, seleksi, drawer, atau aplikasi"),
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_BACK_KEY_BEHAVIOUR_ESCAPE, "Kirim Escape", "Tombol Back mengirim tombol ESC ke terminal (berguna di Vim)")
)

internal val volumeKeysOptions: List<SettingsPickerOption<String>> = listOf(
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_VOLUME_KEY_BEHAVIOUR_VIRTUAL, "Kontrol Terminal", "Volume Up = Ctrl, Volume Down = tombol fungsi"),
    SettingsPickerOption(TermuxPropertyConstants.IVALUE_VOLUME_KEY_BEHAVIOUR_VOLUME, "Volume Sistem", "Tombol volume tetap mengatur volume media/sistem")
)

internal fun gestureActionLabel(action: String): String =
    gestureActionOptions.firstOrNull { it.value == action }?.label ?: "Tidak Ada Aksi"

internal fun tapResponseModeLabel(mode: String): String = when (mode) {
    TERMUX_APP.GESTURE_TAP_RESPONSE_INSTANT -> "Instan (0ms — selalu kirim cepat)"
    else -> "Seimbang (~200ms — deteksi double/triple tap akurat)"
}

internal fun cursorStyleLabel(style: String): String =
    cursorStyleOptions.firstOrNull { it.value == style }?.label ?: "Garis (Bar)"

internal fun cursorBlinkRateLabel(rate: Int): String =
    cursorBlinkRateOptions.firstOrNull { it.value == rate }?.label ?: "Kustom (${rate}ms)"

internal fun nightModeLabel(mode: String): String =
    nightModeOptions.firstOrNull { it.value == mode }?.label ?: "Ikuti Sistem"

internal fun bellBehaviourLabel(bell: String): String =
    bellBehaviourOptions.firstOrNull { it.value == bell }?.label ?: "Getar"

internal fun transcriptRowsLabel(rows: Int): String =
    transcriptRowsOptions.firstOrNull { it.value == rows }?.label ?: "$rows baris"

internal fun softKeyboardToggleLabel(mode: String): String =
    softKeyboardToggleOptions.firstOrNull { it.value == mode }?.label ?: "Tampilkan / Sembunyikan"

internal fun backKeyLabel(mode: String): String =
    backKeyOptions.firstOrNull { it.value == mode }?.label ?: "Keluar / Tutup"

internal fun volumeKeysLabel(mode: String): String =
    volumeKeysOptions.firstOrNull { it.value == mode }?.label ?: "Kontrol Terminal"

internal fun logLevelDescription(levelInt: Int): String = when (levelInt) {
    0 -> "Nonaktifkan seluruh pencatatan log aplikasi"
    1 -> "Hanya catat error kritis dan kegagalan fatal"
    2 -> "Error serta peringatan penting aplikasi"
    3 -> "Error, peringatan, dan alur kerja normal"
    4 -> "Detail lengkap untuk pelacakan bug dan diagnosis"
    else -> "Log paling rinci termasuk trace internal"
}
