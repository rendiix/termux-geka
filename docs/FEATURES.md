# Termux Geka — Features & Architecture Guide

**Termux Geka (`termux-geka`)** extends upstream [`termux/termux-app`](https://github.com/termux/termux-app) with a native Rust terminal core, pixel-accurate terminal graphics protocols, a Windows 11-style split-pane layout engine with local IPC, a hardware-accelerated native Media Pane, and a Material 3 Jetpack Compose UI.

All screenshots in this guide were captured on a **Realme GT 2 Pro (`RMX3301`)** running a release `arm64-v8a` build.

---

## Table of Contents

1. [Native Rust Terminal Core (`termux-core`)](#1-native-rust-terminal-core-termux-core)
2. [Terminal Graphics Engine (Kitty, Sixel, iTerm2)](#2-terminal-graphics-engine-kitty-sixel-iterm2)
3. [Split-Pane Layout Engine & Local IPC (`termux-pane`)](#3-split-pane-layout-engine--local-ipc-termux-pane)
4. [Native Hardware Media Pane (`--mode media`)](#4-native-hardware-media-pane---mode-media)
5. [Material 3 Jetpack Compose UI](#5-material-3-jetpack-compose-ui)
6. [Preconfigured Offline Shell Experience](#6-preconfigured-offline-shell-experience)
7. [Recommended CLI Media Setup (`mpv` & `yt-dlp`)](#7-recommended-cli-media-setup-mpv--yt-dlp)
8. [Building from Source](#8-building-from-source)

---

## 1. Native Rust Terminal Core (`termux-core`)

`termux-core` (`termux-core/src/`) replaces the legacy Java terminal buffer and PTY management with a native Rust engine built on [`alacritty_terminal`](https://github.com/alacritty/alacritty):

- **Engine & Snapshot Pipeline (`engine.rs`, `snapshot.rs`)**: Fast VT parsing, alternate screen buffer, scrollback history, and binary snapshot serialization across JNI (`NativeTerminal.java`) to avoid per-cell Java object allocations.
- **Native PTY & Session Lifecycle (`pty.rs`, `session.rs`)**: Non-blocking wakeup loop with foreground/background awareness (`set_foreground`) and clean child wait/teardown.
- **Font Metrics & Glyph Layout (`font_metrics.rs`)**: Precise cell width/height calculation, monospace centering, and wide-glyph overflow handling.
- **Smart Selection, Links & In-Terminal Search (`selection/links.rs`, `selection/search.rs`, `TerminalSearchBar.kt`)**:
  - Automatic URL/hyperlink hit-testing and tap/selection support.
  - Interactive in-terminal search bar (`TerminalSearchBar`) with match navigation.

<p align="center">
  <img src="assets/screenshots/01-main-terminal.png" alt="Termux Geka Main Terminal" width="320" />
</p>

---

## 2. Terminal Graphics Engine (Kitty, Sixel, iTerm2)

`termux-geka` implements inline terminal graphics in Rust (`termux-core/src/graphics/`) paired with a pooled Android renderer (`TerminalGraphicsRenderer.java`):

### Supported Protocols
- **Kitty Graphics Protocol (`kitty.rs`)**:
  - Direct (`t=d`), file (`t=f`), and temp-file (`t=t`) transmissions; PNG (`f=100`), RGB (`f=24`), RGBA (`f=32`), chunked (`m=1`/`m=0`), and zlib-compressed (`o=z`) payloads.
  - **Animations (`a=f`, `a=a`, `a=d,d=f`)**: Multi-frame animation composition with alpha blending (`X=0`), frame timing, loop control, and automatic wake/resume across Android background → foreground transitions.
  - **Unicode Placeholders (`U=1` / `U+10EEEE`)**: Virtual placements rendered across grid cells with vertical rect merging and ascending `z_index` painter ordering — enabling image previews inside `tmux`, `neovim`, and `yazi`.
- **Sixel (`sixel.rs`)**: `DCS q` palette and pixel decoding to RGBA8888.
- **iTerm2 Inline Images (`iterm.rs`)**: `OSC 1337;File=...` multipart and encoded image support.

### Zero-Copy JNI & Render Performance
- **Zero-Copy Pixel Upload (`copyImagePixelsToBitmap` in `jni_bridge/terminal.rs`)**:
  - Uses `libjnigraphics.so` (`AndroidBitmap_getInfo`, `AndroidBitmap_lockPixels`, `AndroidBitmap_unlockPixels`) with a cached `android/graphics/Bitmap` `GlobalRef` to copy decoded RGBA frames directly into a pooled Android `Bitmap` without an intermediate `ByteBuffer` + `Bitmap.copyPixelsFromBuffer` pass.
  - Includes an opaque fast-path (`memcpy`) for video streams (`mpv` `f=24`) and stride-safe alpha premultiplication for transparent Kitty `f=32` images.
- **Multi-Threaded Image Decode & Bitmap Pooling (`TerminalGraphicsRenderer.java`)**:
  - Bounded reusable `Bitmap` pool (`BITMAP_POOL_MAX_ENTRIES`, `BITMAP_POOL_MAX_BYTES`) and multi-threaded `sSharedDecodeExecutor` for concurrent encoded image decoding across panes.

<p align="center">
  <img src="assets/screenshots/03-inline-graphics.png" alt="Kitty Inline Graphics Rendering" width="320" />
</p>

---

## 3. Split-Pane Layout Engine & Local IPC (`termux-pane`)

`termux-geka` includes a Windows 11-style split-pane container (`TerminalSplitContainerView.kt`, `SplitPaneLayoutEngine.kt`) controlled both visually (Snap Layout picker, drag-to-swap, pane zoom, floating status pills) and programmatically via a token-authenticated loopback HTTP server (`TermuxPaneIpcServer.kt`).

### Split Presets

| CLI Shorthand | Preset ID | Layout |
|---|---|---|
| `1` | `single` | Single full-screen pane |
| `2v` | `split_2_v` | 2 stacked panes (top / bottom) |
| `2h` | `split_2_h` | 2 side-by-side panes (left / right) |
| `3t` | `split_3_top` | 1 wide top + 2 bottom panes |
| `3l` | `split_3_left` | 1 tall left + 2 right panes |
| `4` | `split_4_grid` | 2×2 4-pane grid |
| `auto` | — | Automatically chooses preset by active pane count |

*(Additional UI presets in `SplitLayoutPreset.kt` include `2T+`, `2L+`, `2+1`, `2|1`, `3V`, and `3H`.)*

### `termux-pane` CLI Reference

`TermuxService` automatically writes `$PREFIX/bin/termux-pane` and connection credentials to `$PREFIX/var/run/termux-pane.env`:

```bash
termux-pane list [--json]
termux-pane ensure --name NAME [--split PRESET|auto] [--slot 1..4|auto] \
  [--mode shell|viewer|exec|media] [--url URL_OR_PATH] [--no-focus] [--no-input] [--title TITLE]
termux-pane new [--name NAME] [--split PRESET|auto] [--slot 1..4|auto] \
  [--mode shell|viewer|exec|media] [--url URL_OR_PATH] [--no-focus] [--no-input] [--title TITLE]
termux-pane split <1|2v|2h|3t|3l|4|auto> [target] [slot|auto] [--no-focus]
termux-pane focus <target>
termux-pane close <target | --prefix PREFIX>
termux-pane send <target> [--no-enter] <cmd..>
termux-pane ctrl <target> <c|d|z|l|a-z>
termux-pane read [target] [lines]
termux-pane run <target> [--timeout N] [--shell auto|posix|fish] <cmd..>
termux-pane write <target> [--clear] [--title TITLE] [--scroll bottom|top|keep] [<text...> | -]
termux-pane stream <target> [--title TITLE] [--scroll bottom|top|keep] [<text...> | -]
```

**Targets**: `active`, `other`, `next`, `prev`, `P1`..`P4`, `1`..`N`, or `<session-name>`.

**Pane Modes**:
- `shell`: Interactive PTY shell session.
- `viewer`: Read-only UTF-8/ANSI screen updated via `write` / `stream`.
- `exec`: Command execution pane.
- `media`: Native hardware-accelerated video/image pane (`MediaPaneView`).

<p align="center">
  <img src="assets/screenshots/02-split-pane.png" alt="Split Pane Layout and IPC" width="320" />
</p>

---

## 4. Native Hardware Media Pane (`--mode media`)

For smooth, battery-efficient playback alongside active terminal work, `termux-pane` supports `--mode media` backed by `MediaPaneView.kt`:

- **Hardware Video & Audio Playback**: Uses Android `TextureView` + `MediaPlayer` with aspect-ratio matrix scaling, tap-to-toggle overlay controls (`«10`, play/pause, `10»`, interactive seek bar, duration/position clock, mute toggle).
- **Lifecycle & Layout Resilience**: Automatically pauses on `Activity.onStop()`, resumes on `onStart()`, blocks background auto-start during `prepareAsync()`, and preserves playback position across split-layout rebuilds, drag-swaps, and pane zoom.
- **Image & Animated GIF/WebP Support**: Renders local/remote/content-URI images via `ImageView` and `ImageDecoder` (`AnimatedImageDrawable` on Android 9+ / API 28+), with memory-safe subsampling.
- **Smart `--url` Resolution**:
  - Relative local paths (e.g. `./clip.mp4`) are resolved against the caller's `$PWD`.
  - YouTube URLs (`youtube.com`, `youtu.be`, `music.youtube.com`) are automatically resolved to playable stream URLs when `yt-dlp` is installed.

```bash
# Play a local video in a bottom split pane
termux-pane ensure --name media --mode media --split 2v --title "Media" --url ./video.mp4

# Play a YouTube video in a split pane (requires yt-dlp installed)
termux-pane new --name yt --mode media --split 2v --title "YouTube" --url "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
```

<p align="center">
  <img src="assets/screenshots/04-media-pane.png" alt="Native Hardware Media Pane" width="320" />
</p>

---

## 5. Material 3 Jetpack Compose UI

`termux-geka` replaces legacy XML preference screens and dialogs with Material 3 Jetpack Compose surfaces (`app/src/main/java/com/termux/app/ui/`):

- **Session Drawer (`TermuxSessionDrawer.kt`)**: Quick session switching, creation, rename/close actions, keyboard toggle, and direct settings access.
- **Expressive Settings & Config Backup (`TermuxExpressiveSettings.kt`, `TermuxConfigBackupManager.kt`)**: Categorized terminal, display, gesture, and multi-window preferences plus one-tap **ZIP backup & restore** for `termux.properties`, color schemes, fonts, and preferences.
- **Theme & Font Studio (`TermuxExpressiveStylingScreen.kt`, `TermuxStylingManager.kt`)**: Live terminal preview card, search + dark/light filters across **114+ built-in color schemes** (`Catppuccin Mocha` default), bundled `JetBrainsMonoNerdFont-Regular.ttf`, and custom theme/font import.
- **Visual Extra Keys & Macro Editor (`ExtraKeysEditorScreen.kt`, `ExtraKeyMacroEditorDialog.kt`)**: Row/key arrangement editor, swipe-up/alternative action bindings, presets, and custom macro buttons.
- **Context Sheet, Floating Pills & Clipboard Image Paste (`TerminalContextSheet.kt`, `TerminalFloatingPills.kt`, `TermuxClipboardImageHelper.kt`)**: Paste image paths/contents from the Android clipboard directly into terminal sessions, open split-layout pickers, and trigger terminal search.

<p align="center">
  <img src="assets/screenshots/05-session-drawer.png" alt="Session Drawer" width="230" />
  <img src="assets/screenshots/06-styling-themes.png" alt="Theme and Font Studio" width="230" />
  <img src="assets/screenshots/07-settings.png" alt="Expressive Settings and Backup" width="230" />
  <img src="assets/screenshots/08-extrakeys-editor.png" alt="Extra Keys Editor" width="230" />
</p>

---

## 6. Preconfigured Offline Shell Experience

On first launch, `TermuxPreconfigInstaller.kt` sets up a ready-to-use shell environment offline:

- Multi-architecture standalone **Zsh** + **Powerlevel10k** prompt (`~/.p10k.zsh`, `~/.zshrc`).
- Default **Catppuccin Mocha** styling and **JetBrainsMono Nerd Font**.
- Two-row productivity Extra Keys layout (`ESC`, `|`, `/`, keyboard toggle, `HOME`, arrows, `END`, `F1`, `TAB`, `CTRL`, `ALT`, drawer menu `☰`, `\`).

---

## 7. Recommended CLI Media Setup (`mpv` & `yt-dlp`)

If you want terminal-native playback (including adaptive DASH YouTube streams and keyboard seeking inside a shell pane via Kitty Graphics), install the Termux packages and configure `~/.config/mpv/mpv.conf`:

```bash
pkg install -y mpv timg python-yt-dlp yt-dlp-ejs nodejs
```

Example `~/.config/mpv/mpv.conf`:

```ini
vid=auto
vo=kitty
vo-kitty-use-shm=no
ao=aaudio,opensles,pulse
ytdl-format=bestvideo[height<=480][fps<=30]+bestaudio/best[height<=480]/bestvideo[height<=720][fps<=30]+bestaudio/best[height<=720]/best
framedrop=vo
sws-fast=yes
cache=yes
```

Example `~/.config/yt-dlp/config`:

```ini
--js-runtimes node
```

Then play directly in a new pane:

```bash
termux-pane ensure --name yt --split 2v --title "YouTube"
termux-pane send yt 'mpv "https://www.youtube.com/watch?v=VIDEO_ID"'
```

---

## 8. Building from Source

```bash
# Run Rust core unit tests & lints
cargo test --manifest-path termux-core/Cargo.toml --lib
cargo clippy --manifest-path termux-core/Cargo.toml --all-targets -- -D warnings

# Run Android unit tests
./gradlew -PndkVersion=31.0.16996043 :terminal-emulator:testDebugUnitTest :terminal-view:testDebugUnitTest :app:testDebugUnitTest

# Build debug or release arm64-v8a APK
./gradlew -PndkVersion=31.0.16996043 :app:assembleDebug
./gradlew -PndkVersion=31.0.16996043 :app:assembleRelease
```

Release signing uses `TERMUX_RELEASE_KEYSTORE` (or `release.storeFile` in `local.properties`) when provided, and falls back to `app/testkey_untrusted.jks` when omitted.
