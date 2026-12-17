# Termux Geka (`termux-geka`)

> [!NOTE]
> **Termux Geka (`termux-geka`)** is an unofficial personal fork of [`termux/termux-app`](https://github.com/termux/termux-app) (modified 2026), licensed under [GNU GPLv3](COPYING).
> For the complete feature walkthrough, architecture notes, and `termux-pane` CLI reference, see **[`docs/FEATURES.md`](docs/FEATURES.md)**.

## Showcase

*Captured on Realme GT 2 Pro (`RMX3301`, `arm64-v8a` release build):*

<table>
  <tr>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/01-main-terminal.png"><img src="docs/assets/screenshots/01-main-terminal.png" alt="Main Terminal" width="200" /></a><br />
      <sub><b>Main Terminal</b><br />Offline Zsh + Powerlevel10k</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/02-split-pane.png"><img src="docs/assets/screenshots/02-split-pane.png" alt="Split Pane" width="200" /></a><br />
      <sub><b>Split-Pane & IPC</b><br />Multi-pane layout via <code>termux-pane</code></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/03-inline-graphics.png"><img src="docs/assets/screenshots/03-inline-graphics.png" alt="Inline Graphics" width="200" /></a><br />
      <sub><b>Inline Graphics</b><br />Kitty / Sixel / iTerm2 zero-copy JNI</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/04-media-pane.png"><img src="docs/assets/screenshots/04-media-pane.png" alt="Native Media Pane" width="200" /></a><br />
      <sub><b>Native Media Pane</b><br />Hardware video via <code>--mode media</code></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/05-session-drawer.png"><img src="docs/assets/screenshots/05-session-drawer.png" alt="Session Drawer" width="200" /></a><br />
      <sub><b>Session Drawer</b><br />Material 3 session switcher</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/06-styling-themes.png"><img src="docs/assets/screenshots/06-styling-themes.png" alt="Theme & Font Studio" width="200" /></a><br />
      <sub><b>Theme & Font Studio</b><br />115 themes + live preview & import</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/07-settings.png"><img src="docs/assets/screenshots/07-settings.png" alt="Expressive Settings" width="200" /></a><br />
      <sub><b>Expressive Settings</b><br />ZIP config backup & restore</sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/assets/screenshots/08-extrakeys-editor.png"><img src="docs/assets/screenshots/08-extrakeys-editor.png" alt="Extra Keys Editor" width="200" /></a><br />
      <sub><b>Extra Keys Editor</b><br />Visual layout, swipe actions & macros</sub>
    </td>
  </tr>
</table>

## Fork Highlights

- **Native Rust Terminal Core (`termux-core`)**: Powered by [`alacritty_terminal`](https://github.com/alacritty/alacritty) (Apache-2.0) with JNI snapshot bridges, PTY/session lifecycle management, glyph metrics, URL/hyperlink detection, and **in-terminal search** (`TerminalSearchBar`).
- **Terminal Graphics Protocols (Zero-Copy JNI)**: Native **Kitty Graphics** (`t=d/f/t`, zlib `o=z`, animations `a=a`/`a=f`/`a=d,d=f` with background→foreground resume, Unicode Placeholders `U=1`), **Sixel (`DCS q`)**, and **iTerm2 (`OSC 1337`)** rendered directly into pooled Android `Bitmap`s via `AndroidBitmap_lockPixels` (`libjnigraphics.so`) with multi-threaded async decoding.
- **Split-Pane Workspace & Local IPC (`termux-pane`)**: Windows 11-style split layout engine (`1`, `2v`, `2h`, `3t`, `3l`, `4`, plus UI presets), drag-to-swap, pane zoom, floating status pills, and an authenticated loopback HTTP IPC server (`termux-pane` CLI).
- **Native Hardware Media Pane (`--mode media`)**: Dedicated `TextureView` + `MediaPlayer` / `ImageDecoder` split pane for hardware-accelerated local/remote video, animated GIF/WebP, and YouTube streams (via `yt-dlp`), complete with playback controls and lifecycle state preservation.
- **Material 3 Jetpack Compose UI**: Expressive Settings with **ZIP configuration backup & restore**, Theme & Font Studio (114+ built-in color schemes, bundled `JetBrainsMonoNerdFont-Regular.ttf`, custom theme/font import), Visual Extra Keys & Macro Editor, Session Drawer, Context Sheet, and **Clipboard Image Paste**.
- **Offline Preconfigured Shell**: Automatic multi-arch standalone **Zsh + Powerlevel10k** setup, **Catppuccin Mocha** theme, and curated two-row Extra Keys out of the box.

## Quick Start (`termux-pane` & Media)

```bash
# Split into 3 panes and run commands in a named pane
termux-pane ensure --name sys --split 3l --slot 2 --title "System"
termux-pane send sys 'uname -srm && uptime'

# Open a hardware-accelerated native Media Pane alongside your shell
termux-pane ensure --name media --mode media --split 2v --title "Media" --url ./video.mp4

# Stream YouTube directly in a terminal pane (requires pkg install mpv python-yt-dlp yt-dlp-ejs)
termux-pane ensure --name yt --split 2v --title "YouTube"
termux-pane send yt 'mpv --vo=kitty --vo-kitty-use-shm=no "https://www.youtube.com/watch?v=VIDEO_ID"'
```

See **[`docs/FEATURES.md`](docs/FEATURES.md)** for full documentation, CLI flags, and build commands.

## License & Attributions

- **Main License**: **[GNU General Public License v3.0 only (GPLv3)](COPYING)** — see [`LICENSE.md`](LICENSE.md).
- **Third-Party, Font & Color Scheme Licenses**: Full inventory of all Rust crates, Android/Kotlin libraries, JetBrains Mono ([`OFL.txt`](app/src/main/assets/fonts/OFL.txt)), Nerd Fonts, and color schemes is documented in [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md).

---

## Upstream Termux

`termux-geka` is forked from [termux/termux-app](https://github.com/termux/termux-app).

- **Upstream Project & Docs**: [termux.dev](https://termux.dev) · [Termux Wiki](https://wiki.termux.com)
- **Upstream Repository**: [github.com/termux/termux-app](https://github.com/termux/termux-app)
- **Upstream Community**: [Termux Reddit](https://www.reddit.com/r/termux) · [Termux Discord](https://discord.gg/HXpF69X)
