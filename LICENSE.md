# License

**Termux Geka (`termux-geka`)** is an unofficial personal fork of [`termux/termux-app`](https://github.com/termux/termux-app) (modified 2026), released under the **[GNU General Public License v3.0 only (GPLv3)](COPYING)**.

In accordance with GNU GPLv3 Section 5:
- Prominent notice of modification: This repository contains substantial modifications relative to upstream `termux/termux-app` (including the Rust `termux-core` terminal engine, Material 3 Jetpack Compose UI screens/overlays, split-pane terminal with local IPC, bundled JetBrainsMono Nerd Font, and built-in color schemes).
- The full text of GNU GPLv3 is provided in [`COPYING`](COPYING).
- Complete third-party, dependency, font, and color-scheme license notices are listed in [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md).

### Upstream & Component Exceptions

- **[Terminal Emulator for Android](https://github.com/jackpal/Android-Terminal-Emulator)**: Code used in [`terminal-view`](terminal-view) and [`terminal-emulator`](terminal-emulator) is released under the [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0) license.
- **`termux-shared`**: Check [`termux-shared/LICENSE.md`](termux-shared/LICENSE.md) for `termux-shared` library license terms and exceptions (MIT, GPLv3 only, GPLv2 with Classpath Exception, Apache 2.0).
- **`termux-core`**: Released under [GPLv3 only](COPYING); links [`alacritty_terminal`](https://github.com/alacritty/alacritty) (Apache 2.0) and permissive Rust crates (MIT / Apache-2.0 / 0BSD / Zlib / Unlicense / Unicode-3.0). See [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md) for the full crate inventory.
- **Bundled Font (`app/src/main/assets/fonts/JetBrainsMonoNerdFont-Regular.ttf`)**:
  - **JetBrains Mono** — Copyright 2020 The JetBrains Mono Project Authors (`https://github.com/JetBrains/JetBrainsMono`), licensed under the [SIL Open Font License, Version 1.1](app/src/main/assets/fonts/OFL.txt).
  - **Nerd Fonts** patch — Copyright (c) 2014 Ryan L McIntyre (`https://github.com/ryanoasis/nerd-fonts`), licensed under the MIT License (with patched icon glyph sets under their respective open-source licenses).
- **Built-in Color Schemes (`termux-core/assets/colors/`)**: Adapted from [`termux/termux-styling`](https://github.com/termux/termux-styling) (GPLv3) and respective upstream color-scheme authors (MIT / Apache 2.0). Original scheme license files (`.txt`) and header attributions are preserved inside [`termux-core/assets/colors/`](termux-core/assets/colors).
