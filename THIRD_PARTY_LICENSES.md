# Third-Party Licenses and Attributions

**Termux Geka (`termux-geka`)** is an unofficial personal fork of [`termux/termux-app`](https://github.com/termux/termux-app), distributed under the **[GNU General Public License v3.0 only (GPLv3)](COPYING)**.

This document lists upstream components, bundled fonts, built-in color schemes, Android/Kotlin/Gradle dependencies, and Rust crates used by this fork.

---

## 1. Upstream Projects & Core Components

| Component | Source / Author | License | Notes |
| :--- | :--- | :--- | :--- |
| Termux (`termux-app`) | Termux Contributors (`https://github.com/termux/termux-app`) | GPLv3 only | Upstream base application |
| Termux:Styling (`termux-styling`) | Termux Contributors (`https://github.com/termux/termux-styling`) | GPLv3 only | Color scheme collection basis |
| Android Terminal Emulator | Jack Palevich (`https://github.com/jackpal/Android-Terminal-Emulator`) | Apache-2.0 | Used in `terminal-emulator` and `terminal-view` |
| `termux-shared` (`com.termux.shared.*`) | Termux Contributors | MIT / GPLv3 / GPLv2+CE / Apache-2.0 | See [`termux-shared/LICENSE.md`](termux-shared/LICENSE.md) |
| `libcore/ojluni` filesystem code | OpenJDK / Android (`termux-shared/src/main/java/com/termux/shared/file/filesystem/*`) | GPLv2 only with Classpath Exception | See `termux-shared/LICENSE.md` |
| `libsuperuser` (`StreamGobbler.java`) | Chainfire (`https://github.com/Chainfire/libsuperuser`) | Apache-2.0 | Used in `termux-shared` |

---

## 2. Bundled Font (`app/src/main/assets/fonts/`)

| Asset | Copyright & Source | License |
| :--- | :--- | :--- |
| **JetBrains Mono** (`JetBrainsMonoNerdFont-Regular.ttf`) | Copyright 2020 The JetBrains Mono Project Authors (`https://github.com/JetBrains/JetBrainsMono`) | **SIL Open Font License 1.1** — full text in [`app/src/main/assets/fonts/OFL.txt`](app/src/main/assets/fonts/OFL.txt) |
| **Nerd Fonts** glyph patch (`JetBrainsMonoNerdFont-Regular.ttf`) | Copyright (c) 2014 Ryan L McIntyre (`https://github.com/ryanoasis/nerd-fonts`) | **MIT License** (patched icon sets include Powerline, Font Awesome, Devicons, Octicons, Material Design Icons, Codicons, Weather Icons, Seti-UI under their respective open-source licenses) |

*OFL 1.1 summary*: The font software may be used, studied, modified, and redistributed freely when bundled with software, provided the font itself is not sold by itself and the copyright notice + [`OFL.txt`](app/src/main/assets/fonts/OFL.txt) remain intact.

---

## 3. Built-in Color Schemes (`termux-core/assets/colors/`)

Built-in terminal color palettes are adapted from [`termux/termux-styling`](https://github.com/termux/termux-styling) (GPLv3) and their respective upstream authors. Preserved license texts (`.txt`) and header comments live in [`termux-core/assets/colors/`](termux-core/assets/colors):

| Color Scheme Family | Source / Author | License |
| :--- | :--- | :--- |
| Base16 palettes (`base16-*.properties`, `tomorrow-night`) | Chris Kempson (`https://github.com/chriskempson/base16-xresources`), Materia by Defman21 (`base16-materia.txt`) | MIT |
| Catppuccin (`catppuccin-*.properties`) | Catppuccin (`https://github.com/catppuccin/catppuccin`) — see `catppuccin*.txt` | MIT |
| Nord (`nord.properties`) | Arctic Ice Studio (`https://git.io/nord`) — see `nord.txt` | Apache-2.0 |
| Dracula (`dracula.properties`) | Dracula Theme (`https://draculatheme.com/`) | MIT |
| Gruvbox & Gruvbox Material (`gruvbox-*.properties`) | Pavel Pertsev / Sainnhe Park | MIT |
| Tokyo Night (`tokyonight-*.properties`) | Enkia (`tokyonight`) | MIT |
| Rosé Pine (`rose-pine*.properties`) | Rosé Pine (`http://rosepinetheme.com`), port by ThatOneCalculator | MIT |
| Solarized (`solarized-*.properties`) | Ethan Schoonover (`https://github.com/altercation/solarized`) | MIT |
| Smyck (`smyck.properties`) | John-Paul Bader (`http://color.smyck.org/`) — see `smyck.txt` | MIT |
| Gogh / Argonaut / Ubuntu (`argonaut`, `ubuntu`) | Mayccoll Gogh (`https://github.com/Mayccoll/Gogh`) | MIT |
| Iceberg (`iceberg.properties`) | cocopon (`https://github.com/cocopon/iceberg.vim`) | MIT |
| Other classic palettes (`gotham`, `wild-cherry`, `zenburn`, `gnometerm*`, `e-ink*`, `material`, `nancy`, `neon`, `rydgel`, `spacemacs`, `black-on-white`, `white-on-black`) | Respective upstream contributors & `termux-styling` | MIT / GPLv3 / Public Domain |

---

## 4. Android, Kotlin & Gradle Dependencies

| Library / Artifact | Vendor / Source | License |
| :--- | :--- | :--- |
| AndroidX (`annotation`, `core`, `appcompat`, `drawerlayout`, `viewpager`, `window`, `activity-compose`, `lifecycle-*`) | Google / AOSP (`https://developer.android.com/jetpack/androidx`) | Apache-2.0 |
| Jetpack Compose BOM & Material 3 (`ui`, `material3`, `material-icons-extended`, `ui-test-*`) | Google / AOSP | Apache-2.0 |
| Material Components for Android (`com.google.android.material:material`) | Google (`https://github.com/material-components/material-components-android`) | Apache-2.0 |
| Kotlin & `kotlinx-coroutines-android` | JetBrains (`https://github.com/JetBrains/kotlin`, `kotlinx.coroutines`) | Apache-2.0 |
| Guava (`com.google.guava:guava`) | Google (`https://github.com/google/guava`) | Apache-2.0 |
| Markwon (`io.noties.markwon:*`) | Dimitry Ivanov (`https://github.com/noties/Markwon`) | Apache-2.0 |
| HiddenApiBypass (`org.lsposed.hiddenapibypass:hiddenapibypass`) | LSPosed (`https://github.com/LSPosed/AndroidHiddenApiBypass`) | Apache-2.0 |
| Apache Commons IO (`commons-io:commons-io`) | Apache Software Foundation | Apache-2.0 |
| `desugar_jdk_libs` (`com.android.tools:desugar_jdk_libs`) | Google / OpenJDK | GPLv2 with Classpath Exception |
| `termux-am-library` (`com.termux:termux-am-library`) | Termux (`https://github.com/termux/termux-am-library`) | GPLv3 / Apache-2.0 |
| Robolectric & JUnit (test-only) | Robolectric / JUnit (`junit:junit:4.13.2`) | MIT / EPL-1.0 |

---

## 5. Rust Crates (`termux-core`)

Generated from `cargo metadata --manifest-path termux-core/Cargo.toml`. All direct and transitive crates use GPLv3-compatible permissive licenses (`Apache-2.0`, `MIT`, `0BSD`, `Zlib`, `Unlicense`, `Unicode-3.0`, `LLVM-exception`).

### Direct Dependencies (9 packages)

| Crate | Version | License | Repository |
| :--- | :--- | :--- | :--- |
| `alacritty_terminal` | `0.26.0` | Apache-2.0 | https://github.com/alacritty/alacritty |
| `base64` | `0.22.1` | MIT OR Apache-2.0 | https://github.com/marshallpierce/rust-base64 |
| `flate2` | `1.1.11` | MIT OR Apache-2.0 | https://github.com/rust-lang/flate2-rs |
| `jni` | `0.21.1` | MIT/Apache-2.0 | https://github.com/jni-rs/jni-rs |
| `libc` | `0.2.191` | MIT OR Apache-2.0 | https://github.com/rust-lang/libc |
| `parking_lot` | `0.12.5` | MIT OR Apache-2.0 | https://github.com/Amanieu/parking_lot |
| `parking_lot` | `0.13.0` | MIT OR Apache-2.0 | https://github.com/Amanieu/parking_lot |
| `regex-lite` | `0.1.9` | MIT OR Apache-2.0 | https://github.com/rust-lang/regex |
| `ttf-parser` | `0.25.1` | MIT OR Apache-2.0 | https://github.com/harfbuzz/ttf-parser |

### Transitive Dependencies (76 packages)

| Crate | Version | License | Repository |
| :--- | :--- | :--- | :--- |
| `adler2` | `2.0.1` | 0BSD OR MIT OR Apache-2.0 | https://github.com/oyvindln/adler2 |
| `aho-corasick` | `1.1.5` | Unlicense OR MIT | https://github.com/BurntSushi/aho-corasick |
| `arrayvec` | `0.7.8` | MIT OR Apache-2.0 | https://github.com/bluss/arrayvec |
| `atomic-waker` | `1.1.2` | Apache-2.0 OR MIT | https://github.com/smol-rs/atomic-waker |
| `bitflags` | `2.13.2` | MIT OR Apache-2.0 | https://github.com/bitflags/bitflags |
| `bytes` | `1.12.2` | MIT | https://github.com/tokio-rs/bytes |
| `cesu8` | `1.1.0` | Apache-2.0/MIT | https://github.com/emk/cesu8-rs |
| `cfg-if` | `1.0.5` | MIT OR Apache-2.0 | https://github.com/rust-lang/cfg-if |
| `combine` | `4.6.9` | MIT | https://github.com/Marwes/combine |
| `concurrent-queue` | `2.5.0` | Apache-2.0 OR MIT | https://github.com/smol-rs/concurrent-queue |
| `crc32fast` | `1.5.6` | MIT OR Apache-2.0 | https://github.com/srijs/rust-crc32fast |
| `crossbeam-utils` | `0.8.23` | MIT OR Apache-2.0 | https://github.com/crossbeam-rs/crossbeam |
| `cursor-icon` | `1.2.0` | MIT OR Apache-2.0 OR Zlib | https://github.com/rust-windowing/cursor-icon |
| `errno` | `0.3.15` | MIT OR Apache-2.0 | https://github.com/lambda-fairy/rust-errno |
| `fastrand` | `2.5.0` | Apache-2.0 OR MIT | https://github.com/smol-rs/fastrand |
| `futures-io` | `0.3.34` | MIT OR Apache-2.0 | https://github.com/rust-lang/futures-rs |
| `hermit-abi` | `0.5.3` | MIT OR Apache-2.0 | https://github.com/hermit-os/hermit-rs |
| `home` | `0.5.12` | MIT OR Apache-2.0 | https://github.com/rust-lang/cargo |
| `jni-sys` | `0.3.1` | MIT OR Apache-2.0 | https://github.com/jni-rs/jni-sys |
| `jni-sys` | `0.4.1` | MIT OR Apache-2.0 | https://github.com/jni-rs/jni-sys |
| `jni-sys-macros` | `0.4.1` | MIT OR Apache-2.0 | https://github.com/jni-rs/jni-sys |
| `linux-raw-sys` | `0.12.1` | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT | https://github.com/sunfishcode/linux-raw-sys |
| `lock_api` | `0.4.14` | MIT OR Apache-2.0 | https://github.com/Amanieu/parking_lot |
| `lock_api` | `0.5.0` | MIT OR Apache-2.0 | https://github.com/Amanieu/parking_lot |
| `log` | `0.4.35` | MIT OR Apache-2.0 | https://github.com/rust-lang/log |
| `memchr` | `2.8.3` | Unlicense OR MIT | https://github.com/BurntSushi/memchr |
| `miniz_oxide` | `0.9.1` | MIT OR Zlib OR Apache-2.0 | https://github.com/Frommi/miniz_oxide/tree/master/miniz_oxide |
| `miow` | `0.6.1` | MIT OR Apache-2.0 | https://github.com/yoshuawuyts/miow |
| `parking_lot_core` | `0.10.0` | MIT OR Apache-2.0 | https://github.com/Amanieu/parking_lot |
| `parking_lot_core` | `0.9.12` | MIT OR Apache-2.0 | https://github.com/Amanieu/parking_lot |
| `pin-project-lite` | `0.2.18` | Apache-2.0 OR MIT | https://github.com/taiki-e/pin-project-lite |
| `piper` | `0.2.5` | MIT OR Apache-2.0 | https://github.com/smol-rs/piper |
| `polling` | `3.11.0` | Apache-2.0 OR MIT | https://github.com/smol-rs/polling |
| `proc-macro2` | `1.0.107` | MIT OR Apache-2.0 | https://github.com/dtolnay/proc-macro2 |
| `quote` | `1.0.47` | MIT OR Apache-2.0 | https://github.com/dtolnay/quote |
| `redox_syscall` | `0.5.18` | MIT | https://gitlab.redox-os.org/redox-os/syscall |
| `redox_syscall` | `0.9.5` | MIT | https://gitlab.redox-os.org/redox-os/kernel |
| `regex-automata` | `0.4.19` | MIT OR Apache-2.0 | https://github.com/rust-lang/regex |
| `regex-syntax` | `0.8.12` | MIT OR Apache-2.0 | https://github.com/rust-lang/regex |
| `rustix` | `1.1.6` | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT | https://github.com/bytecodealliance/rustix |
| `rustix-openpty` | `0.2.0` | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT | https://github.com/sunfishcode/rustix-openpty |
| `same-file` | `1.0.6` | Unlicense/MIT | https://github.com/BurntSushi/same-file |
| `scopeguard` | `1.2.0` | MIT OR Apache-2.0 | https://github.com/bluss/scopeguard |
| `signal-hook` | `0.4.6` | MIT OR Apache-2.0 | https://github.com/vorner/signal-hook |
| `signal-hook-registry` | `1.4.8` | MIT OR Apache-2.0 | https://github.com/vorner/signal-hook |
| `simd-adler32` | `0.3.10` | MIT | https://github.com/mcountryman/simd-adler32 |
| `smallvec` | `1.16.6` | MIT OR Apache-2.0 | https://github.com/smallvec/smallvec |
| `syn` | `2.0.119` | MIT OR Apache-2.0 | https://github.com/dtolnay/syn |
| `thiserror` | `1.0.69` | MIT OR Apache-2.0 | https://github.com/dtolnay/thiserror |
| `thiserror-impl` | `1.0.69` | MIT OR Apache-2.0 | https://github.com/dtolnay/thiserror |
| `unicode-ident` | `1.0.27` | (MIT OR Apache-2.0) AND Unicode-3.0 | https://github.com/dtolnay/unicode-ident |
| `unicode-width` | `0.2.3` | MIT OR Apache-2.0 | https://github.com/unicode-rs/unicode-width |
| `vte` | `0.15.0` | Apache-2.0 OR MIT | https://github.com/alacritty/vte |
| `walkdir` | `2.5.1` | Unlicense/MIT | https://github.com/BurntSushi/walkdir |
| `winapi-util` | `0.1.11` | Unlicense OR MIT | https://github.com/BurntSushi/winapi-util |
| `windows-link` | `0.2.1` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows-sys` | `0.45.0` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows-sys` | `0.59.0` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows-sys` | `0.61.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows-targets` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows-targets` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_aarch64_gnullvm` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_aarch64_gnullvm` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_aarch64_msvc` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_aarch64_msvc` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_i686_gnu` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_i686_gnu` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_i686_gnullvm` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_i686_msvc` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_i686_msvc` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_x86_64_gnu` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_x86_64_gnu` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_x86_64_gnullvm` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_x86_64_gnullvm` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_x86_64_msvc` | `0.42.2` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
| `windows_x86_64_msvc` | `0.52.6` | MIT OR Apache-2.0 | https://github.com/microsoft/windows-rs |
