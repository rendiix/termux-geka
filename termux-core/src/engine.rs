use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Instant;

use alacritty_terminal::grid::{Dimensions, Scroll};
use alacritty_terminal::term::cell::Flags;
use alacritty_terminal::term::{Config, Osc52, Term, TermMode};
use alacritty_terminal::vte::ansi::{
    self, Attr, CharsetIndex, Color, CursorShape, CursorStyle, Handler, Hyperlink, KeyboardModes,
    KeyboardModesApplyBehavior, NamedPrivateMode, PrivateMode, Rgb, StandardCharset, Timeout,
};
use parking_lot::Mutex;

use crate::events::TermuxEventProxy;
use crate::graphics::{
    handle_iterm_osc, handle_kitty_apc, handle_sixel_dcs, kitty::kitty_diacritic_index,
    GraphicsActionResult, GraphicsStore, PlacementEnv, StreamAction, StreamInterceptor,
    KITTY_PLACEHOLDER_CHAR, PLACEMENT_STRIDE_INTS,
};

pub const SYNC_UPDATE_TIMEOUT_MS: u128 = 250;
pub const SYNC_BUFFER_MAX_BYTES: usize = 16 * 1024 * 1024;
const BSU_SEQ: &[u8] = b"\x1b[?2026h";
const ESU_SEQ: &[u8] = b"\x1b[?2026l";

#[inline]
fn find_subslice(haystack: &[u8], needle: &[u8]) -> Option<usize> {
    let (&first, rest) = needle.split_first()?;
    if haystack.len() < needle.len() {
        return None;
    }
    let limit = haystack.len() - needle.len() + 1;
    let mut pos = 0;
    while let Some(rel) = memchr::memchr(first, &haystack[pos..limit]) {
        let idx = pos + rel;
        if haystack[idx + 1..idx + needle.len()] == *rest {
            return Some(idx);
        }
        pos = idx + 1;
    }
    None
}

#[inline]
fn is_csi_sync_breaking_query(rest: &[u8]) -> bool {
    const SHORT: &[&[u8]] = &[
        b"6n",
        b"?6n",
        b"5n",
        b"c",
        b"0c",
        b">c",
        b">0c",
        b">q",
        b">0q",
        b"14t",
        b"16t",
        b"18t",
        b"?u",
        b"?996n",
    ];
    if SHORT.iter().any(|p| rest.starts_with(p)) {
        return true;
    }
    // DECRQM (`CSI [?] <digits> $p`) or XTSMGRAPHICS (`CSI ? <item>;<action>[;<val>] S`)
    let scan_len = rest.len().min(26);
    let is_private = rest.first() == Some(&b'?');
    let mut i = usize::from(is_private);
    let param_start = i;
    let mut has_semi = false;
    while i < scan_len {
        let b = rest[i];
        if b.is_ascii_digit() {
            i += 1;
        } else if b == b';' {
            has_semi = true;
            i += 1;
        } else {
            break;
        }
    }
    if i > param_start {
        if i + 1 < rest.len() && rest[i] == b'$' && rest[i + 1] == b'p' {
            return true;
        }
        if is_private && has_semi && i < rest.len() && rest[i] == b'S' {
            return true;
        }
    }
    false
}

#[inline]
fn has_osc_terminator(bytes: &[u8]) -> bool {
    let mut pos = 0usize;
    while let Some(rel) = memchr::memchr2(0x07, 0x1b, &bytes[pos..]) {
        let idx = pos + rel;
        if bytes[idx] == 0x07 || bytes.get(idx + 1) == Some(&b'\\') {
            return true;
        }
        pos = idx + 1;
    }
    false
}

#[inline]
fn is_osc_sync_breaking_query(rest: &[u8]) -> bool {
    if let Some(after) = rest
        .strip_prefix(b"10;?")
        .or_else(|| rest.strip_prefix(b"11;?"))
        .or_else(|| rest.strip_prefix(b"12;?"))
    {
        return has_osc_terminator(after);
    }
    if let Some(after4) = rest.strip_prefix(b"4;") {
        let mut i = 0usize;
        let limit = after4.len().min(4);
        while i < limit && after4[i].is_ascii_digit() {
            i += 1;
        }
        if i > 0 {
            if let Some(after_q) = after4[i..].strip_prefix(b";?") {
                return has_osc_terminator(after_q);
            }
        }
    }
    false
}

#[inline]
fn is_kitty_apc_query(rest: &[u8]) -> bool {
    let Some(header) = rest.strip_prefix(b"G") else {
        return false;
    };
    let max_hdr = header.len().min(128);
    let hdr = &header[..max_hdr];
    let mut pos = 0usize;
    let mut found_query = false;
    while pos < hdr.len() {
        let b = hdr[pos];
        if b == b';' || b == 0x1b {
            break;
        }
        if hdr[pos..].starts_with(b"a=q") {
            let after = hdr.get(pos + 3).copied();
            if matches!(after, None | Some(b',') | Some(b';') | Some(0x1b)) {
                found_query = true;
                break;
            }
        }
        match memchr::memchr3(b',', b';', 0x1b, &hdr[pos..]) {
            Some(rel) => {
                if hdr[pos + rel] == b',' {
                    pos += rel + 1;
                } else {
                    break;
                }
            }
            None => break,
        }
    }
    found_query && find_subslice(header, b"\x1b\\").is_some()
}

#[inline]
fn contains_sync_breaking_query(bytes: &[u8]) -> bool {
    let mut pos = 0usize;
    while let Some(rel) = memchr::memchr(0x1b, &bytes[pos..]) {
        let idx = pos + rel;
        let Some(&next) = bytes.get(idx + 1) else {
            break;
        };
        let rest = &bytes[idx + 2..];
        let matched = match next {
            b'[' => is_csi_sync_breaking_query(rest),
            b']' => is_osc_sync_breaking_query(rest),
            b'P' => rest.starts_with(b"+q") && find_subslice(&rest[2..], b"\x1b\\").is_some(),
            b'_' => is_kitty_apc_query(rest),
            _ => false,
        };
        if matched {
            return true;
        }
        pos = idx + 1;
    }
    false
}

#[inline]
fn esu_trailing_prefix_len(buf: &[u8]) -> usize {
    let max_check = buf.len().min(ESU_SEQ.len() - 1);
    for len in (1..=max_check).rev() {
        if buf.ends_with(&ESU_SEQ[..len]) {
            return len;
        }
    }
    0
}
/// Bit 15 in `alacritty_terminal::term::cell::Flags` (u16) is unused by upstream alacritty_terminal.
pub const FLAG_BLINK: Flags = Flags::from_bits_retain(0x8000);
/// Sentinel underline color value marking rapid blink (SGR 6).
/// `vte` SGR 58 only ever parses `Color::Spec` or `Color::Indexed`, never `NamedColor::Cursor`.
pub(crate) const RAPID_BLINK_SENTINEL: Color = Color::Named(ansi::NamedColor::Cursor);

#[inline]
pub fn is_cell_rapid_blink(cell: &alacritty_terminal::term::cell::Cell) -> bool {
    cell.flags.contains(FLAG_BLINK) && cell.underline_color() == Some(RAPID_BLINK_SENTINEL)
}

#[derive(Debug, Clone)]
pub struct CommandBlock {
    #[allow(dead_code)]
    pub prompt_row: i64,
    pub output_start_row: Option<i64>,
    pub output_end_row: Option<i64>,
    pub exit_code: Option<i32>,
    pub started_at: Option<Instant>,
    pub duration_ms: Option<u64>,
}

pub struct TerminalSize {
    pub cols: usize,
    pub screen_lines: usize,
}

impl Dimensions for TerminalSize {
    fn total_lines(&self) -> usize {
        self.screen_lines
    }

    fn screen_lines(&self) -> usize {
        self.screen_lines
    }

    fn columns(&self) -> usize {
        self.cols
    }
}

pub fn default_xterm_palette() -> [u32; 259] {
    let mut c = [0u32; 259];
    // Standard 16 ANSI colors matching Catppuccin Mocha default
    let ansi16: [u32; 16] = [
        0xFF45475A, 0xFFF38BA8, 0xFFA6E3A1, 0xFFF9E2AF,
        0xFF89B4FA, 0xFFF5C2E7, 0xFF94E2D5, 0xFFBAC2DE,
        0xFF585B70, 0xFFF38BA8, 0xFFA6E3A1, 0xFFF9E2AF,
        0xFF89B4FA, 0xFFF5C2E7, 0xFF94E2D5, 0xFFA6ADC8,
    ];
    c[..16].copy_from_slice(&ansi16);

    // 6x6x6 color cube (16..232)
    let cube_steps = [0u32, 95, 135, 175, 215, 255];
    for i in 0..216 {
        let r = cube_steps[(i / 36) % 6];
        let g = cube_steps[(i / 6) % 6];
        let b = cube_steps[i % 6];
        c[16 + i] = 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    // 24-step grayscale ramp (232..256)
    for i in 0..24 {
        let v = (8 + i * 10) as u32;
        c[232 + i] = 0xFF000000 | (v << 16) | (v << 8) | v;
    }

    c[16] = 0xFFFAB387; // color16 (peach)
    c[17] = 0xFFF5E0DC; // color17 (rosewater)

    // Special indices: Foreground, Background, Cursor
    c[256] = 0xFFCDD6F4;
    c[257] = 0xFF1E1E2E;
    c[258] = 0xFFF5E0DC;
    c
}

pub struct EngineState {
    pub term: Term<TermuxEventProxy>,
    pub event_proxy: TermuxEventProxy,
    pub cols: usize,
    pub rows: usize,
    pub cell_width: u16,
    pub cell_height: u16,
    pub reverse_video: bool,
    pub sync_update_since: Option<Instant>,
    pub sync_frozen_snapshot: Vec<u8>,
    pub sync_frozen_len: usize,
    pub sync_frozen_top_row: i32,
    sync_buffer: Vec<u8>,
    pub auto_scroll_disabled: bool,
    pub scroll_counter: i32,
    pub primary_scroll_total: i64,
    scroll_region_top: usize,
    scroll_region_bottom: usize,
    pub cursor_blink_enabled: bool,
    pub cursor_blink_state: bool,
    default_cursor_shape: CursorShape,
    transcript_rows: usize,
    pub base_palette: [u32; 259],
    pub merged_palette: [u32; 259],
    palette_shared: Arc<Mutex<[u32; 259]>>,
    pub snapshot_version: u64,
    shared_snapshot_version: Option<Arc<AtomicU64>>,
    shared_sync_active: Option<Arc<AtomicBool>>,
    foreground: bool,
    pub(crate) combining_meta: Vec<(u32, u32, u32)>,
    pub(crate) combining_cps: Vec<u32>,
    pub(crate) underline_colors: Vec<(u32, u32)>,
    pub prompt_markers: std::collections::VecDeque<i64>,
    pub command_blocks: std::collections::VecDeque<CommandBlock>,
    pub grapheme_cluster_mode: bool,
    pub color_scheme_mode: bool,
    osc99_pending: Option<(String, String, String)>,
    pub bold_as_bright: bool,
    pub visible_placements_scratch: Vec<i32>,
    pub graphics: GraphicsStore,
}

pub struct TerminalEngine {
    pub state: EngineState,
    parser: ansi::Processor,
    stream_interceptor: StreamInterceptor,
}

impl std::ops::Deref for TerminalEngine {
    type Target = EngineState;
    #[inline]
    fn deref(&self) -> &Self::Target {
        &self.state
    }
}

impl std::ops::DerefMut for TerminalEngine {
    #[inline]
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.state
    }
}

impl TerminalEngine {
    pub fn new(
        cols: usize,
        rows: usize,
        cell_width: u16,
        cell_height: u16,
        transcript_rows: usize,
        event_proxy: TermuxEventProxy,
        palette_shared: Arc<Mutex<[u32; 259]>>,
    ) -> Self {
        let cols = cols.max(2);
        let rows = rows.max(1);
        let transcript_rows = transcript_rows.clamp(100, 50_000);
        let default_cursor_shape = CursorShape::Block;
        let config = Config {
            scrolling_history: transcript_rows,
            osc52: Osc52::OnlyCopy,
            kitty_keyboard: true,
            default_cursor_style: CursorStyle {
                shape: default_cursor_shape,
                blinking: false,
            },
            ..Config::default()
        };
        let dims = TerminalSize {
            cols,
            screen_lines: rows,
        };
        let term = Term::new(config, &dims, event_proxy.clone());
        let base_palette = default_xterm_palette();
        *palette_shared.lock() = base_palette;

        Self {
            state: EngineState {
                term,
                event_proxy,
                cols,
                rows,
                cell_width,
                cell_height,
                reverse_video: false,
                sync_update_since: None,
                sync_frozen_snapshot: Vec::new(),
                sync_frozen_len: 0,
                sync_frozen_top_row: 0,
                sync_buffer: Vec::new(),
                auto_scroll_disabled: false,
                scroll_counter: 0,
                primary_scroll_total: 0,
                scroll_region_top: 0,
                scroll_region_bottom: rows,
                cursor_blink_enabled: false,
                cursor_blink_state: true,
                default_cursor_shape,
                transcript_rows,
                base_palette,
                merged_palette: base_palette,
                palette_shared,
                snapshot_version: 1,
                shared_snapshot_version: None,
                shared_sync_active: None,
                foreground: true,
                combining_meta: Vec::new(),
                combining_cps: Vec::new(),
                underline_colors: Vec::new(),
                prompt_markers: std::collections::VecDeque::new(),
                command_blocks: std::collections::VecDeque::new(),
                grapheme_cluster_mode: false,
                color_scheme_mode: false,
                osc99_pending: None,
                bold_as_bright: true,
                visible_placements_scratch: Vec::new(),
                graphics: GraphicsStore::new(),
            },
            parser: ansi::Processor::new(),
            stream_interceptor: StreamInterceptor::new(),
        }
    }

    pub fn attach_shared_atomics(
        &mut self,
        snapshot_version: Arc<AtomicU64>,
        sync_active: Arc<AtomicBool>,
    ) {
        snapshot_version.store(self.state.snapshot_version, Ordering::Release);
        sync_active.store(self.is_sync_update_active(), Ordering::Release);
        self.state.shared_snapshot_version = Some(snapshot_version);
        self.state.shared_sync_active = Some(sync_active);
    }

    #[inline]
    pub fn set_foreground(&mut self, fg: bool) {
        self.state.foreground = fg;
    }

    #[inline]
    fn update_shared_sync_active(&self) {
        self.state
            .update_shared_sync_active(self.parser.sync_timeout().pending_timeout());
    }

    pub fn set_cursor_style_code(&mut self, style_code: i32, clear_override: bool) -> i32 {
        self.state.set_cursor_style_code(style_code, clear_override)
    }

    pub fn set_transcript_rows(&mut self, transcript_rows: usize) {
        self.state.set_transcript_rows(transcript_rows);
    }

    #[inline]
    pub fn bump_snapshot_version(&mut self) {
        self.state.bump_snapshot_version();
    }

    #[inline]
    pub fn set_cursor_blinking_enabled(&mut self, enabled: bool) {
        self.state.set_cursor_blinking_enabled(enabled);
    }

    #[inline]
    pub fn set_cursor_blink_state(&mut self, visible: bool) {
        self.state.set_cursor_blink_state(visible);
    }

    #[cfg(test)]
    #[inline]
    pub fn set_auto_scroll_disabled(&mut self, disabled: bool) {
        self.state.set_auto_scroll_disabled(disabled);
    }

    #[inline]
    pub fn toggle_auto_scroll_disabled(&mut self) -> bool {
        self.state.toggle_auto_scroll_disabled()
    }

    #[inline]
    pub fn clear_scroll_counter(&mut self) {
        self.state.scroll_counter = 0;
    }

    #[cfg(test)]
    #[inline]
    pub fn viewport_abs_top(&self) -> i64 {
        self.state.viewport_abs_top()
    }

    fn feed_unsynced(&mut self, bytes: &[u8]) -> bool {
        if bytes.is_empty() {
            return false;
        }
        let mut changed = false;
        let state = &mut self.state;
        let parser = &mut self.parser;
        let interceptor = &mut self.stream_interceptor;

        interceptor.feed(bytes, |act| match act {
            StreamAction::PassThrough(slice) => {
                let mut handler = TermHandler { engine: state };
                parser.advance(&mut handler, slice);
                changed = true;
            }
            StreamAction::KittyApc(data) => {
                let env = state.placement_env();
                let res = handle_kitty_apc(&mut state.graphics, &data, env);
                changed |= res.mutated;
                state.apply_graphics_result(res);
            }
            StreamAction::KittyApcSlice(slice) => {
                let env = state.placement_env();
                let res = handle_kitty_apc(&mut state.graphics, slice, env);
                changed |= res.mutated;
                state.apply_graphics_result(res);
            }
            StreamAction::SixelDcs { params, data } => {
                let env = state.placement_env();
                let res = handle_sixel_dcs(&mut state.graphics, &params, &data, env);
                changed |= res.mutated;
                state.apply_graphics_result(res);
            }
            StreamAction::ITermOsc(data) => {
                let env = state.placement_env();
                let res = handle_iterm_osc(&mut state.graphics, &data, env);
                changed |= res.mutated;
                state.apply_graphics_result(res);
            }
            StreamAction::QueryCellSize => {
                let reply = format!(
                    "\x1b[6;{};{}t",
                    state.cell_height.max(1),
                    state.cell_width.max(1)
                );
                state
                    .event_proxy
                    .events
                    .lock()
                    .push_pty_write(reply.as_bytes());
            }
            StreamAction::QuerySixelGraphics { item, action, value } => {
                let reply = match (item, action) {
                    (1, 1 | 2) => "\x1b[?1;0;1024S".to_string(),
                    (2, 1 | 2) => {
                        let w = (state.cols * state.cell_width.max(1) as usize)
                            .clamp(64, crate::graphics::MAX_IMAGE_DIM as usize);
                        let h = (state.rows * state.cell_height.max(1) as usize)
                            .clamp(64, crate::graphics::MAX_IMAGE_DIM as usize);
                        format!("\x1b[?2;0;{w};{h}S")
                    }
                    _ => {
                        let _ = value;
                        format!("\x1b[?{item};3;0S")
                    }
                };
                state
                    .event_proxy
                    .events
                    .lock()
                    .push_pty_write(reply.as_bytes());
            }
            StreamAction::Osc7Cwd(data) => {
                if let Some(path) = parse_osc7_cwd_path(&data) {
                    state.event_proxy.set_osc7_cwd(path);
                }
            }
            StreamAction::Osc9ProgressOrNotify(data) => {
                handle_osc9_payload(&state.event_proxy, &data);
            }
            StreamAction::Osc133Marker(data) => {
                if !state.term.mode().contains(TermMode::ALT_SCREEN) {
                    let abs_row = state
                        .primary_scroll_total
                        .saturating_add(state.term.grid().cursor.point.line.0 as i64);
                    match data.first() {
                        Some(&b'A') => {
                            if state.prompt_markers.back().copied() != Some(abs_row) {
                                if state.prompt_markers.len() >= 512 {
                                    state.prompt_markers.pop_front();
                                }
                                state.prompt_markers.push_back(abs_row);
                            }
                            if state.command_blocks.len() >= 256 {
                                state.command_blocks.pop_front();
                            }
                            state.command_blocks.push_back(CommandBlock {
                                prompt_row: abs_row,
                                output_start_row: None,
                                output_end_row: None,
                                exit_code: None,
                                started_at: None,
                                duration_ms: None,
                            });
                        }
                        Some(&b'B') => {}
                        Some(&b'C') => {
                            let need_new = state
                                .command_blocks
                                .back()
                                .is_none_or(|b| b.output_end_row.is_some());
                            if need_new {
                                if state.command_blocks.len() >= 256 {
                                    state.command_blocks.pop_front();
                                }
                                state.command_blocks.push_back(CommandBlock {
                                    prompt_row: abs_row,
                                    output_start_row: Some(abs_row),
                                    output_end_row: None,
                                    exit_code: None,
                                    started_at: Some(Instant::now()),
                                    duration_ms: None,
                                });
                            } else if let Some(block) = state.command_blocks.back_mut() {
                                block.output_start_row = Some(abs_row);
                                block.started_at = Some(Instant::now());
                            }
                        }
                        Some(&b'D') => {
                            let exit_code = data
                                .split(|&b| b == b';')
                                .nth(1)
                                .and_then(|s| std::str::from_utf8(s).ok())
                                .and_then(|s| s.trim().parse::<i32>().ok());
                            if let Some(block) = state.command_blocks.back_mut() {
                                block.output_end_row = Some(abs_row);
                                block.exit_code = exit_code;
                                let dur = block.started_at.map(|t| t.elapsed().as_millis() as u64);
                                block.duration_ms = dur;
                                if !state.foreground && dur.unwrap_or(0) >= 10_000 {
                                    let secs = dur.unwrap_or(0) / 1000;
                                    let title = match exit_code {
                                        Some(0) | None => "Command finished".to_string(),
                                        Some(code) => format!("Command failed (exit {code})"),
                                    };
                                    state
                                        .event_proxy
                                        .push_notification(title, format!("Completed in {secs}s"));
                                }
                            }
                        }
                        _ => {}
                    }
                }
            }
            StreamAction::Osc777Notify(data) => {
                handle_osc777_payload(&state.event_proxy, &data);
            }
            StreamAction::Osc99Notify(data) => {
                handle_osc99_payload(&mut state.osc99_pending, &state.event_proxy, &data);
            }
            StreamAction::QueryXtVersion => {
                let reply = format!("\x1bP>|termux-geka {}\x1b\\", env!("CARGO_PKG_VERSION"));
                state
                    .event_proxy
                    .events
                    .lock()
                    .push_pty_write(reply.as_bytes());
            }
            StreamAction::QueryTermcap(data) => {
                handle_xtgettcap(&state.event_proxy, &data);
            }
            StreamAction::QueryColorScheme => {
                state.push_color_scheme_dsr();
            }
        });
        changed
    }

    #[inline]
    fn drain_parser_sync_if_pending(&mut self) {
        if self.parser.sync_timeout().pending_timeout() {
            let mut handler = TermHandler {
                engine: &mut self.state,
            };
            self.parser.stop_sync(&mut handler);
            self.state.sync_update_since = None;
            self.state.sync_frozen_len = 0;
            self.update_shared_sync_active();
        }
    }

    #[inline]
    pub fn force_end_sync_update(&mut self) -> bool {
        let was_active = self.state.sync_update_since.is_some()
            || !self.state.sync_buffer.is_empty()
            || self.parser.sync_timeout().pending_timeout();
        if !was_active {
            return false;
        }
        self.state.sync_update_since = None;
        self.state.sync_frozen_len = 0;
        let buffered = std::mem::take(&mut self.state.sync_buffer);
        if !buffered.is_empty() {
            self.feed_unsynced(&buffered);
        }
        self.drain_parser_sync_if_pending();
        self.state.sync_update_since = None;
        self.state.sync_frozen_len = 0;
        self.update_shared_sync_active();
        self.bump_snapshot_version();
        self.state.event_proxy.mark_screen_dirty();
        true
    }

    #[inline]
    pub fn expire_sync_update_if_needed(&mut self) -> bool {
        if self.state.sync_update_since.is_some() && !self.is_sync_update_active() {
            return self.force_end_sync_update();
        }
        false
    }

    #[inline]
    fn recycle_sync_buffer(&mut self, mut buf: Vec<u8>) {
        if self.state.sync_buffer.is_empty() && self.state.sync_buffer.capacity() == 0 {
            buf.clear();
            if buf.capacity() > 65_536 {
                buf.shrink_to(65_536);
            }
            self.state.sync_buffer = buf;
        }
    }

    fn flush_sync_buffer_for_query(&mut self) {
        if self.state.sync_frozen_len == 0 && self.state.foreground {
            self.state.capture_sync_snapshot();
        }
        let flushed = std::mem::take(&mut self.state.sync_buffer);
        // Preserve any trailing partial ESU sequence prefix so the arriving suffix still terminates sync mode.
        let hold_back = esu_trailing_prefix_len(&flushed);
        let feed_len = flushed.len() - hold_back;
        if feed_len > 0 {
            let _ = self.feed_unsynced(&flushed[..feed_len]);
            // If a nested BSU inside the sync frame triggered vte's internal sync buffer,
            // drain vte immediately so the query is answered and the held-back ESU prefix is not stranded,
            // while preserving our outer sync state and frozen snapshot until the real ESU arrives.
            if self.parser.sync_timeout().pending_timeout() {
                let saved_since = self.state.sync_update_since;
                let saved_frozen_len = self.state.sync_frozen_len;
                let mut handler = TermHandler {
                    engine: &mut self.state,
                };
                self.parser.stop_sync(&mut handler);
                self.state.sync_update_since = saved_since;
                self.state.sync_frozen_len = saved_frozen_len;
                self.update_shared_sync_active();
            }
        }
        if hold_back > 0 {
            self.state
                .sync_buffer
                .extend_from_slice(&flushed[feed_len..]);
        } else {
            self.recycle_sync_buffer(flushed);
        }
    }

    pub fn process_bytes(&mut self, bytes: &[u8]) {
        let _ = self.process_bytes_visible_change(bytes);
    }

    pub fn process_bytes_visible_change(&mut self, bytes: &[u8]) -> bool {
        let mut visible_change = self.expire_sync_update_if_needed();
        if bytes.is_empty() {
            return visible_change;
        }

        // Fallback if vte itself entered sync mode via split BSU sequence.
        if self.parser.sync_timeout().pending_timeout() {
            let prev_vte_deadline = self.parser.sync_timeout().sync_timeout();
            let prev_sync_len = self.parser.sync_bytes_count();
            let _ = self.feed_unsynced(bytes);
            let new_vte_deadline = self.parser.sync_timeout().sync_timeout();
            let new_sync_len = self.parser.sync_bytes_count();
            if new_vte_deadline.is_none() {
                self.state.sync_update_since = None;
                self.state.sync_frozen_len = 0;
                self.update_shared_sync_active();
                self.bump_snapshot_version();
                self.state.event_proxy.mark_screen_dirty();
                return true;
            }
            if new_sync_len < prev_sync_len.saturating_add(bytes.len()) {
                if self.state.foreground {
                    self.state.capture_sync_snapshot();
                } else {
                    self.state.sync_frozen_len = 0;
                }
                self.state.sync_update_since = Some(Instant::now());
                self.update_shared_sync_active();
                self.bump_snapshot_version();
                self.state.event_proxy.mark_screen_dirty();
                return true;
            }
            if new_vte_deadline != prev_vte_deadline {
                self.state.sync_update_since = Some(Instant::now());
                self.update_shared_sync_active();
            }
            return visible_change;
        }

        let mut remaining = bytes;

        while !remaining.is_empty() {
            if self.state.sync_update_since.is_some() {
                let prev_len = self.state.sync_buffer.len();
                self.state.sync_buffer.extend_from_slice(remaining);
                remaining = &[];

                let search_start = prev_len.saturating_sub(ESU_SEQ.len() - 1);
                if let Some(rel_pos) = find_subslice(&self.state.sync_buffer[search_start..], ESU_SEQ) {
                    let esu_pos = search_start + rel_pos;
                    let tail_start = esu_pos + ESU_SEQ.len();
                    let full_buf = std::mem::take(&mut self.state.sync_buffer);
                    self.state.sync_update_since = None;
                    self.state.sync_frozen_len = 0;
                    self.update_shared_sync_active();
                    self.feed_unsynced(&full_buf[..esu_pos]);
                    self.drain_parser_sync_if_pending();
                    self.bump_snapshot_version();
                    self.state.event_proxy.mark_screen_dirty();
                    visible_change = true;

                    let tail = &full_buf[tail_start..];
                    if !tail.is_empty() {
                        // Process tail after ESU (which may contain another BSU).
                        let mut tail_slice = tail;
                        while !tail_slice.is_empty() {
                            if let Some(bsu_pos) = find_subslice(tail_slice, BSU_SEQ) {
                                if bsu_pos > 0 {
                                    self.feed_unsynced(&tail_slice[..bsu_pos]);
                                    self.bump_snapshot_version();
                                    self.state.event_proxy.mark_screen_dirty();
                                }
                                let after_bsu = &tail_slice[bsu_pos + BSU_SEQ.len()..];
                                if let Some(next_esu) = find_subslice(after_bsu, ESU_SEQ) {
                                    self.state.sync_update_since = None;
                                    self.state.sync_frozen_len = 0;
                                    self.update_shared_sync_active();
                                    self.feed_unsynced(&after_bsu[..next_esu]);
                                    self.drain_parser_sync_if_pending();
                                    self.bump_snapshot_version();
                                    self.state.event_proxy.mark_screen_dirty();
                                    tail_slice = &after_bsu[next_esu + ESU_SEQ.len()..];
                                } else {
                                    // `self.term` still holds the committed frame untouched while buffering BSU.
                                    self.state.sync_frozen_len = 0;
                                    self.state.sync_update_since = Some(Instant::now());
                                    self.update_shared_sync_active();
                                    self.state.sync_buffer.extend_from_slice(after_bsu);
                                    if self.state.sync_buffer.len() >= SYNC_BUFFER_MAX_BYTES {
                                        self.force_end_sync_update();
                                    } else if contains_sync_breaking_query(&self.state.sync_buffer) {
                                        self.flush_sync_buffer_for_query();
                                    }
                                    tail_slice = &[];
                                }
                            } else {
                                self.feed_unsynced(tail_slice);
                                self.bump_snapshot_version();
                                self.state.event_proxy.mark_screen_dirty();
                                tail_slice = &[];
                            }
                        }
                    }
                    self.recycle_sync_buffer(full_buf);
                } else if self.state.sync_buffer.len() >= SYNC_BUFFER_MAX_BYTES {
                    self.force_end_sync_update();
                    visible_change = true;
                } else {
                    let query_start = prev_len.saturating_sub(512);
                    if contains_sync_breaking_query(&self.state.sync_buffer[query_start..]) {
                        self.flush_sync_buffer_for_query();
                    }
                }
            } else if let Some(bsu_pos) = find_subslice(remaining, BSU_SEQ) {
                if bsu_pos > 0 && self.feed_unsynced(&remaining[..bsu_pos]) {
                    self.bump_snapshot_version();
                    self.state.event_proxy.mark_screen_dirty();
                    visible_change = true;
                }
                let after_bsu = &remaining[bsu_pos + BSU_SEQ.len()..];
                if let Some(esu_pos) = find_subslice(after_bsu, ESU_SEQ) {
                    // Complete BSU..ESU frame in the same chunk: feed inner slice directly
                    // without serializing an expensive throwaway frozen snapshot.
                    let _ = self.feed_unsynced(&after_bsu[..esu_pos]);
                    self.drain_parser_sync_if_pending();
                    self.bump_snapshot_version();
                    self.state.event_proxy.mark_screen_dirty();
                    visible_change = true;
                    remaining = &after_bsu[esu_pos + ESU_SEQ.len()..];
                } else {
                    // `self.term` stays untouched until ESU arrives; skip eager frozen snapshot & dirty bump.
                    self.state.sync_frozen_len = 0;
                    self.state.sync_update_since = Some(Instant::now());
                    self.update_shared_sync_active();
                    remaining = after_bsu;
                }
            } else {
                if self.feed_unsynced(remaining) {
                    self.bump_snapshot_version();
                    self.state.event_proxy.mark_screen_dirty();
                    visible_change = true;
                }
                remaining = &[];
            }
        }

        visible_change
    }

    pub fn resize(&mut self, cols: usize, rows: usize, cell_width: u16, cell_height: u16) {
        let cols = cols.max(2);
        let rows = rows.max(1);
        let size_changed = cols != self.state.cols || rows != self.state.rows;
        self.state.cols = cols;
        self.state.rows = rows;
        self.state.cell_width = cell_width;
        self.state.cell_height = cell_height;
        self.state.event_proxy.window_size.store(
            TermuxEventProxy::pack_window_size(
                cols.min(u16::MAX as usize) as u16,
                rows.min(u16::MAX as usize) as u16,
                cell_width,
                cell_height,
            ),
            Ordering::Relaxed,
        );
        if size_changed {
            self.force_end_sync_update();
            if self.state.sync_buffer.capacity() > 65_536 {
                self.state.sync_buffer.shrink_to(65_536);
            }
            let old_hist = self.state.term.grid().history_size();
            let was_alt = self.is_alt_screen();
            self.state.term.resize(TerminalSize {
                cols,
                screen_lines: rows,
            });
            if !was_alt {
                let new_hist = self.state.term.grid().history_size();
                let delta = new_hist as i64 - old_hist as i64;
                if delta != 0 {
                    self.state.primary_scroll_total = self.state.primary_scroll_total.saturating_add(delta);
                }
            }
            self.state.scroll_region_top = 0;
            self.state.scroll_region_bottom = rows;
            self.bump_snapshot_version();
            self.state.event_proxy.mark_screen_dirty();
        }
    }

    pub fn reset(&mut self) {
        self.parser = ansi::Processor::new();
        self.stream_interceptor.reset();
        self.state.reset_state_inner(false);
    }
}

impl EngineState {
    #[inline]
    fn update_shared_sync_active(&self, parser_sync_pending: bool) {
        if let Some(ref flag) = self.shared_sync_active {
            let active = self.sync_update_since.is_some() || parser_sync_pending;
            flag.store(active, Ordering::Release);
        }
    }

    fn apply_term_config(&mut self) {
        let config = Config {
            scrolling_history: self.transcript_rows,
            osc52: Osc52::OnlyCopy,
            kitty_keyboard: true,
            default_cursor_style: CursorStyle {
                shape: self.default_cursor_shape,
                blinking: false,
            },
            ..Config::default()
        };
        // Term::set_options emits Event::Title/ResetTitle and marks metadata_dirty; preserve existing state.
        let (prev_title, prev_current_title) = {
            let ev = self.event_proxy.events.lock();
            (ev.title.clone(), ev.current_title.clone())
        };
        let prev_metadata = self.event_proxy.flags.metadata_dirty.load(Ordering::Acquire);
        self.term.set_options(config);
        {
            let mut ev = self.event_proxy.events.lock();
            ev.title = prev_title;
            ev.current_title = prev_current_title;
        }
        self.event_proxy
            .flags
            .metadata_dirty
            .store(prev_metadata, Ordering::Release);
    }

    pub fn set_cursor_style_code(&mut self, style_code: i32, clear_override: bool) -> i32 {
        let new_shape = match style_code {
            1 => CursorShape::Underline,
            2 => CursorShape::Beam,
            _ => CursorShape::Block,
        };
        let prev_effective = self.cursor_style_code();
        if self.default_cursor_shape != new_shape {
            self.default_cursor_shape = new_shape;
            self.apply_term_config();
        }
        if clear_override {
            Handler::set_cursor_style(&mut self.term, None);
        }
        let now_effective = self.cursor_style_code();
        if now_effective != prev_effective || clear_override {
            self.bump_snapshot_version();
        }
        now_effective
    }

    pub fn set_transcript_rows(&mut self, transcript_rows: usize) {
        let clamped = transcript_rows.clamp(100, 50_000);
        if clamped != self.transcript_rows {
            self.transcript_rows = clamped;
            self.apply_term_config();
            self.bump_snapshot_version();
        }
    }

    #[inline]
    pub fn bump_snapshot_version(&mut self) {
        self.snapshot_version = self.snapshot_version.wrapping_add(1);
        if self.snapshot_version == 0 {
            self.snapshot_version = 1;
        }
        if let Some(ref shared) = self.shared_snapshot_version {
            shared.store(self.snapshot_version, Ordering::Release);
        }
    }

    #[inline]
    pub fn set_cursor_blinking_enabled(&mut self, enabled: bool) {
        if self.cursor_blink_enabled != enabled {
            self.cursor_blink_enabled = enabled;
            self.bump_snapshot_version();
        }
    }

    #[inline]
    pub fn set_cursor_blink_state(&mut self, visible: bool) {
        if self.cursor_blink_state != visible {
            self.cursor_blink_state = visible;
            self.bump_snapshot_version();
        }
    }

    #[cfg(test)]
    #[inline]
    pub fn set_auto_scroll_disabled(&mut self, disabled: bool) {
        if self.auto_scroll_disabled != disabled {
            self.auto_scroll_disabled = disabled;
            self.bump_snapshot_version();
        }
    }

    #[inline]
    pub fn toggle_auto_scroll_disabled(&mut self) -> bool {
        self.auto_scroll_disabled = !self.auto_scroll_disabled;
        self.bump_snapshot_version();
        self.auto_scroll_disabled
    }

    #[inline]
    pub fn viewport_abs_top(&self) -> i64 {
        if self.is_alt_screen() {
            0
        } else {
            self.primary_scroll_total.saturating_add(self.top_row() as i64)
        }
    }

    #[inline]
    pub fn cursor_abs_row(&self) -> i64 {
        let crow = self.cursor_row() as i64;
        if self.is_alt_screen() {
            crow
        } else {
            self.primary_scroll_total.saturating_add(crow)
        }
    }

    #[cfg(test)]
    #[inline]
    pub fn viewport_has_placeholder(&self) -> bool {
        if !self.graphics.has_virtual_placements() {
            return false;
        }
        use alacritty_terminal::index::{Column, Line};
        let grid = self.term.grid();
        let cols = grid.columns();
        let rows = grid.screen_lines();
        let top_row = -(grid.display_offset() as i32);
        for r in 0..rows {
            let row_slice = &grid[Line(top_row + r as i32)];
            for cell in &row_slice[..Column(cols)] {
                if cell.c == KITTY_PLACEHOLDER_CHAR {
                    return true;
                }
            }
        }
        false
    }

    #[cfg(test)]
    #[inline]
    pub fn has_visible_graphics(&self) -> bool {
        self.graphics.has_visible_placements(
            self.is_alt_screen(),
            self.viewport_abs_top(),
            self.rows as i32,
        ) || self.viewport_has_placeholder()
    }

    pub fn advance_animations_at(&mut self, now: Instant) -> bool {
        if self.graphics.advance_animations_at(now) {
            self.bump_snapshot_version();
            self.event_proxy.mark_screen_dirty();
            true
        } else {
            false
        }
    }

    pub fn advance_animations(&mut self) -> bool {
        self.advance_animations_at(Instant::now())
    }

    pub fn next_animation_delay_ms(&self) -> Option<u32> {
        self.graphics.next_animation_delay_ms(Instant::now())
    }

    pub fn collect_visible_placements(&self, out: &mut Vec<i32>) -> usize {
        let regular_count = self.graphics.collect_visible_placements(
            self.is_alt_screen(),
            self.viewport_abs_top(),
            self.rows as i32,
            out,
        );
        if !self.graphics.has_virtual_placements() {
            return regular_count;
        }
        let virtual_count = self.collect_virtual_placeholder_placements(out);
        let total = regular_count + virtual_count;
        if virtual_count > 0 && total > 1 {
            // Ensure painter's z_index order across regular + virtual placements.
            let mut needs_sort = false;
            let mut prev_z = i32::MIN;
            for i in 0..total {
                let z = out[i * PLACEMENT_STRIDE_INTS + 13];
                if z < prev_z {
                    needs_sort = true;
                    break;
                }
                prev_z = z;
            }
            if needs_sort {
                let mut order: Vec<(i32, usize)> = (0..total)
                    .map(|i| (out[i * PLACEMENT_STRIDE_INTS + 13], i))
                    .collect();
                order.sort_by_key(|&(z, _)| z);
                let mut sorted = Vec::with_capacity(out.len());
                for (_, idx) in order {
                    let start = idx * PLACEMENT_STRIDE_INTS;
                    sorted.extend_from_slice(&out[start..start + PLACEMENT_STRIDE_INTS]);
                }
                *out = sorted;
            }
        }
        total
    }

    fn collect_virtual_placeholder_placements(&self, out: &mut Vec<i32>) -> usize {
        use alacritty_terminal::index::{Column, Line};
        #[inline]
        fn color_to_u24(color: Color) -> Option<u32> {
            match color {
                Color::Spec(rgb) => {
                    Some(((rgb.r as u32) << 16) | ((rgb.g as u32) << 8) | (rgb.b as u32))
                }
                Color::Indexed(idx) => Some(idx as u32),
                Color::Named(named) => {
                    let idx = named as u32;
                    if idx < 16 { Some(idx) } else { None }
                }
            }
        }

        struct PlaceholderRect {
            image_id: u32,
            placement_id: u32,
            rel_row: i32,
            col: i32,
            cols: i32,
            rows: i32,
            ph_row: i32,
            ph_col: i32,
        }

        let grid = self.term.grid();
        let cols = grid.columns();
        let rows = grid.screen_lines();
        let top_row = -(grid.display_offset() as i32);

        let mut rects: Vec<PlaceholderRect> = Vec::new();
        let mut row_runs: Vec<PlaceholderRect> = Vec::new();

        for r in 0..rows {
            row_runs.clear();
            let row_slice = &grid[Line(top_row + r as i32)];
            let mut prev: Option<(u32, u32, i32, i32)> = None;

            for c in 0..cols {
                let cell = &row_slice[Column(c)];
                if cell.c != KITTY_PLACEHOLDER_CHAR {
                    prev = None;
                    continue;
                }
                let Some(id_low24) = color_to_u24(cell.fg) else {
                    prev = None;
                    continue;
                };
                let placement_id = cell
                    .underline_color()
                    .filter(|&uc| uc != RAPID_BLINK_SENTINEL)
                    .and_then(color_to_u24)
                    .unwrap_or(0);

                let mut diac = [None::<u32>; 3];
                let mut dn = 0usize;
                if let Some(zw) = cell.zerowidth() {
                    for &ch in zw {
                        if let Some(idx) = kitty_diacritic_index(ch) {
                            diac[dn] = Some(idx);
                            dn += 1;
                            if dn == 3 {
                                break;
                            }
                        }
                    }
                }

                let (image_id, ph_row, ph_col) = match (diac[0], diac[1], diac[2]) {
                    (Some(dr), Some(dc), Some(msb)) => {
                        (((msb & 0xFF) << 24) | id_low24, dr as i32, dc as i32)
                    }
                    (Some(dr), Some(dc), None) => {
                        let id = match prev {
                            Some((pid_img, ppid, _, _))
                                if (pid_img & 0x00FF_FFFF) == id_low24
                                    && ppid == placement_id =>
                            {
                                pid_img
                            }
                            _ => id_low24,
                        };
                        (id, dr as i32, dc as i32)
                    }
                    (Some(dr), None, _) => match prev {
                        Some((pid_img, ppid, pr, pc))
                            if (pid_img & 0x00FF_FFFF) == id_low24
                                && ppid == placement_id
                                && pr == dr as i32 =>
                        {
                            (pid_img, dr as i32, pc + 1)
                        }
                        _ => (id_low24, dr as i32, 0),
                    },
                    (None, _, _) => match prev {
                        Some((pid_img, ppid, pr, pc))
                            if (pid_img & 0x00FF_FFFF) == id_low24 && ppid == placement_id =>
                        {
                            (pid_img, pr, pc + 1)
                        }
                        _ => (id_low24, 0, 0),
                    },
                };

                let Some(vp) = self.graphics.get_virtual_placement(image_id, placement_id) else {
                    prev = None;
                    continue;
                };
                if ph_row < 0 || ph_col < 0 || ph_row >= vp.rows || ph_col >= vp.cols {
                    prev = None;
                    continue;
                }

                prev = Some((image_id, placement_id, ph_row, ph_col));

                if let Some(last) = row_runs.last_mut() {
                    if last.image_id == image_id
                        && last.placement_id == placement_id
                        && last.ph_row == ph_row
                        && last.col + last.cols == c as i32
                        && last.ph_col + last.cols == ph_col
                    {
                        last.cols += 1;
                        continue;
                    }
                }
                row_runs.push(PlaceholderRect {
                    image_id,
                    placement_id,
                    rel_row: r as i32,
                    col: c as i32,
                    cols: 1,
                    rows: 1,
                    ph_row,
                    ph_col,
                });
            }

            for run in row_runs.drain(..) {
                let mut merged = false;
                for existing in rects.iter_mut().rev() {
                    if existing.rel_row + existing.rows == run.rel_row
                        && existing.image_id == run.image_id
                        && existing.placement_id == run.placement_id
                        && existing.col == run.col
                        && existing.cols == run.cols
                        && existing.ph_col == run.ph_col
                        && existing.ph_row + existing.rows == run.ph_row
                    {
                        existing.rows += 1;
                        merged = true;
                        break;
                    }
                }
                if !merged {
                    rects.push(run);
                }
            }
        }

        if rects.is_empty() {
            return 0;
        }

        out.reserve(rects.len() * PLACEMENT_STRIDE_INTS);
        let mut emitted = 0usize;
        for rect in rects {
            let Some(vp) = self
                .graphics
                .get_virtual_placement(rect.image_id, rect.placement_id)
            else {
                continue;
            };
            let img_w = vp.pixel_w.max(1);
            let img_h = vp.pixel_h.max(1);
            let base_sx = vp.src_x.max(0);
            let base_sy = vp.src_y.max(0);
            let base_sw = if vp.src_w > 0 {
                vp.src_w
            } else {
                (img_w - base_sx).max(1)
            };
            let base_sh = if vp.src_h > 0 {
                vp.src_h
            } else {
                (img_h - base_sy).max(1)
            };
            let vp_cols = vp.cols.max(1) as i64;
            let vp_rows = vp.rows.max(1) as i64;

            let (sub_sx, sub_sy, sub_sw, sub_sh) =
                if rect.ph_col == 0
                    && rect.ph_row == 0
                    && rect.cols == vp.cols
                    && rect.rows == vp.rows
                {
                    (vp.src_x, vp.src_y, vp.src_w, vp.src_h)
                } else {
                    let sx = base_sx + ((rect.ph_col as i64 * base_sw as i64) / vp_cols) as i32;
                    let sy = base_sy + ((rect.ph_row as i64 * base_sh as i64) / vp_rows) as i32;
                    let ex = base_sx
                        + (((rect.ph_col + rect.cols) as i64 * base_sw as i64) / vp_cols) as i32;
                    let ey = base_sy
                        + (((rect.ph_row + rect.rows) as i64 * base_sh as i64) / vp_rows) as i32;
                    (sx, sy, (ex - sx).max(1), (ey - sy).max(1))
                };

            out.push(vp.image_id as i32);
            out.push((vp.generation & 0xFFFF_FFFF) as i32);
            out.push(((vp.generation >> 32) & 0xFFFF_FFFF) as i32);
            out.push(rect.rel_row);
            out.push(rect.col);
            out.push(rect.cols);
            out.push(rect.rows);
            out.push(if rect.ph_col == 0 { vp.x_offset } else { 0 });
            out.push(if rect.ph_row == 0 { vp.y_offset } else { 0 });
            out.push(sub_sx);
            out.push(sub_sy);
            out.push(sub_sw);
            out.push(sub_sh);
            out.push(vp.z_index);
            out.push(vp.pixel_w);
            out.push(vp.pixel_h);
            out.push(vp.flags);
            emitted += 1;
        }
        emitted
    }

    fn placement_env(&self) -> PlacementEnv {
        PlacementEnv {
            is_alt_screen: self.is_alt_screen(),
            active_screen_abs_top: if self.is_alt_screen() {
                0
            } else {
                self.primary_scroll_total
            },
            cursor_abs_row: self.cursor_abs_row(),
            cursor_col: self.cursor_col(),
            screen_cols: self.cols as i32,
            screen_rows: self.rows as i32,
            cell_w: self.cell_width as i32,
            cell_h: self.cell_height as i32,
        }
    }

    fn apply_graphics_result(&mut self, res: GraphicsActionResult) {
        if let Some(reply) = res.reply {
            self.event_proxy.events.lock().push_pty_write(&reply);
        }
        if let Some((start_col, cols, rows, move_to_next_line)) = res.advance_cursor {
            self.advance_cursor_for_image(start_col, cols, rows, move_to_next_line);
        }
        if res.mutated {
            self.bump_snapshot_version();
            self.event_proxy.mark_screen_dirty();
        }
    }

    fn advance_cursor_for_image(
        &mut self,
        start_col: i32,
        cols: i32,
        rows: i32,
        move_to_next_line: bool,
    ) {
        let rows = rows.max(1);
        let screen_cols = self.cols.max(1) as i32;
        if move_to_next_line {
            let mut handler = TermHandler { engine: self };
            for _ in 0..rows {
                handler.linefeed();
            }
            handler.carriage_return();
        } else {
            let end_col = start_col.saturating_add(cols);
            let newlines = (rows - 1).max(0);
            let mut handler = TermHandler { engine: self };
            for _ in 0..newlines {
                handler.linefeed();
            }
            if end_col < screen_cols {
                handler.goto_col(end_col.max(0) as usize);
            } else {
                handler.linefeed();
                handler.carriage_return();
            }
        }
    }

    fn reset_state_inner(&mut self, parser_sync_pending: bool) {
        self.sync_buffer.clear();
        if self.sync_buffer.capacity() > 65_536 {
            self.sync_buffer.shrink_to(65_536);
        }
        Handler::reset_state(&mut self.term);
        for i in 0..259 {
            Handler::reset_color(&mut self.term, i);
        }
        self.reverse_video = false;
        self.sync_update_since = None;
        self.sync_frozen_snapshot.clear();
        self.sync_frozen_snapshot.shrink_to(0);
        self.sync_frozen_len = 0;
        self.update_shared_sync_active(parser_sync_pending);
        self.scroll_counter = 0;
        self.primary_scroll_total = 0;
        self.prompt_markers.clear();
        self.command_blocks.clear();
        self.grapheme_cluster_mode = false;
        self.color_scheme_mode = false;
        self.osc99_pending = None;
        self.graphics.clear_all();
        self.scroll_region_top = 0;
        self.scroll_region_bottom = self.rows;
        {
            let mut ev = self.event_proxy.events.lock();
            let mut meta_changed = false;
            if !ev.current_title.is_empty() {
                ev.current_title.clear();
                ev.title = Some(String::new());
                meta_changed = true;
            }
            if !ev.current_osc7_cwd.is_empty() {
                ev.current_osc7_cwd.clear();
                ev.osc7_cwd = Some(String::new());
                meta_changed = true;
            }
            if ev.progress_state != 0 || ev.progress_value != 0 {
                ev.progress_state = 0;
                ev.progress_value = 0;
                meta_changed = true;
            }
            ev.notification = None;
            if meta_changed {
                self.event_proxy
                    .flags
                    .metadata_dirty
                    .store(true, Ordering::Release);
            }
        }
        self.sync_merged_palette();
        self.bump_snapshot_version();
        self.event_proxy.mark_colors_dirty();
        self.event_proxy.mark_screen_dirty();
    }

    pub fn trim_memory(&mut self, aggressive: bool) {
        self.graphics.trim_memory(aggressive);
        if !self.is_sync_update_active() && self.sync_frozen_len == 0 {
            self.sync_frozen_snapshot.clear();
            self.sync_frozen_snapshot.shrink_to(0);
        }
        if aggressive {
            self.combining_meta.clear();
            self.combining_meta.shrink_to(0);
            self.visible_placements_scratch.clear();
            self.visible_placements_scratch.shrink_to(0);
            self.combining_cps.clear();
            self.combining_cps.shrink_to(0);
            self.underline_colors.clear();
            self.underline_colors.shrink_to(0);
            if self.sync_buffer.is_empty() && self.sync_buffer.capacity() > 0 {
                self.sync_buffer.shrink_to(0);
            }
        }
    }

    pub fn set_base_palette(&mut self, argb: &[u32; 259]) {
        let was_dark = self.is_dark_theme();
        self.base_palette = *argb;
        self.sync_merged_palette();
        self.bump_snapshot_version();
        if self.color_scheme_mode && was_dark != self.is_dark_theme() {
            self.push_color_scheme_dsr();
        }
    }

    #[inline]
    pub fn is_dark_theme(&self) -> bool {
        let bg = self.merged_palette[257];
        let r = (bg >> 16) & 0xFF;
        let g = (bg >> 8) & 0xFF;
        let b = bg & 0xFF;
        (r * 299 + g * 587 + b * 114) < 128_000
    }

    #[inline]
    pub fn push_color_scheme_dsr(&self) {
        let seq: &[u8] = if self.is_dark_theme() {
            b"\x1b[?997;1n"
        } else {
            b"\x1b[?997;2n"
        };
        self.event_proxy.events.lock().push_pty_write(seq);
    }

    pub fn extract_last_command_output(&self) -> Option<String> {
        use alacritty_terminal::grid::Dimensions;
        use alacritty_terminal::index::{Column, Line};
        if self.is_alt_screen() {
            return None;
        }
        let block = self
            .command_blocks
            .iter()
            .rev()
            .find(|b| b.output_start_row.is_some())?;
        let start_abs = block.output_start_row?;
        let end_abs = block.output_end_row.unwrap_or_else(|| {
            self.primary_scroll_total
                .saturating_add(self.term.grid().cursor.point.line.0 as i64)
        });

        let grid = self.term.grid();
        let cols = grid.columns();
        if cols == 0 {
            return None;
        }
        let min_row = -(grid.history_size() as i32);
        let max_row = (grid.screen_lines() as i32) - 1;
        let min_valid_abs = self.primary_scroll_total.saturating_sub(grid.history_size() as i64);
        let last_abs = if end_abs > start_abs {
            end_abs - 1
        } else {
            start_abs
        };
        if last_abs < min_valid_abs {
            return None;
        }
        let start_rel = (start_abs - self.primary_scroll_total).clamp(min_row as i64, max_row as i64) as i32;
        let raw_end_rel = (end_abs - self.primary_scroll_total).clamp(min_row as i64, max_row as i64) as i32;
        let last_rel = if raw_end_rel > start_rel {
            raw_end_rel - 1
        } else {
            start_rel
        };
        if last_rel < start_rel {
            return None;
        }

        let mut lines: Vec<String> = Vec::new();
        let mut current = String::new();
        for row in start_rel..=last_rel {
            let row_cells = &grid[Line(row)];
            let mut prev_was_wide = false;
            for c in 0..cols {
                let cell = &row_cells[Column(c)];
                if cell.flags.contains(Flags::LEADING_WIDE_CHAR_SPACER) {
                    prev_was_wide = false;
                    continue;
                }
                if cell.flags.contains(Flags::WIDE_CHAR_SPACER) {
                    if prev_was_wide {
                        prev_was_wide = false;
                        continue;
                    }
                    current.push(' ');
                    prev_was_wide = false;
                    continue;
                }
                let is_wide = cell.flags.contains(Flags::WIDE_CHAR);
                current.push(cell.c);
                if let Some(extra) = cell.zerowidth() {
                    for &ch in extra {
                        current.push(ch);
                    }
                }
                prev_was_wide = is_wide;
            }
            let wrapped = row < last_rel && row_cells[Column(cols - 1)].flags.contains(Flags::WRAPLINE);
            if !wrapped {
                lines.push(current.trim_end_matches(' ').to_string());
                current.clear();
            }
        }
        if !current.is_empty() {
            lines.push(current.trim_end_matches(' ').to_string());
        }
        while lines.first().is_some_and(|l| l.is_empty()) {
            lines.remove(0);
        }
        while lines.last().is_some_and(|l| l.is_empty()) {
            lines.pop();
        }
        if lines.is_empty() {
            None
        } else {
            Some(lines.join("\n"))
        }
    }

    pub fn sync_merged_palette(&mut self) {
        let colors = self.term.colors();
        for i in 0..259 {
            self.merged_palette[i] = match colors[i] {
                Some(Rgb { r, g, b }) => {
                    0xFF000000 | ((r as u32) << 16) | ((g as u32) << 8) | (b as u32)
                },
                None => self.base_palette[i],
            };
        }
        *self.palette_shared.lock() = self.merged_palette;
    }

    pub fn top_row(&self) -> i32 {
        -(self.term.grid().display_offset() as i32)
    }

    pub fn set_top_row(&mut self, top_row: i32) {
        let max_hist = self.term.grid().history_size() as i32;
        let target_offset = (-top_row).clamp(0, max_hist);
        let current_offset = self.term.grid().display_offset() as i32;
        let delta = target_offset - current_offset;
        if delta != 0 {
            self.term.scroll_display(Scroll::Delta(delta));
            self.bump_snapshot_version();
        }
    }

    pub fn scroll_display(&mut self, delta_rows: i32) {
        if delta_rows != 0 {
            self.term.scroll_display(Scroll::Delta(delta_rows));
            self.bump_snapshot_version();
        }
    }

    pub fn active_transcript_rows(&self) -> i32 {
        self.term.grid().history_size() as i32
    }

    fn clear_preceding_row_wrapline(&mut self, line: alacritty_terminal::index::Line) {
        if self.is_alt_screen() {
            return;
        }
        let grid = self.term.grid_mut();
        let cols = grid.columns();
        if cols == 0 {
            return;
        }
        let prev_i32 = line.0.saturating_sub(1);
        let min_line = -(grid.history_size() as i32);
        if prev_i32 >= min_line {
            let last_col = alacritty_terminal::index::Column(cols - 1);
            grid[alacritty_terminal::index::Line(prev_i32)][last_col]
                .flags
                .remove(Flags::WRAPLINE);
        }
    }

    pub fn cursor_col(&self) -> i32 {
        self.term.grid().cursor.point.column.0 as i32
    }

    pub fn cursor_row(&self) -> i32 {
        self.term.grid().cursor.point.line.0
    }

    pub fn cursor_style_code(&self) -> i32 {
        match self.term.cursor_style().shape {
            CursorShape::Block | CursorShape::HollowBlock | CursorShape::Hidden => 0,
            CursorShape::Underline => 1,
            CursorShape::Beam => 2,
        }
    }

    pub fn should_cursor_be_visible(&self) -> bool {
        self.term.mode().contains(TermMode::SHOW_CURSOR)
            && (!self.cursor_blink_enabled || self.cursor_blink_state)
    }

    pub fn is_cursor_enabled(&self) -> bool {
        self.term.mode().contains(TermMode::SHOW_CURSOR)
    }

    pub fn is_alt_screen(&self) -> bool {
        self.term.mode().contains(TermMode::ALT_SCREEN)
    }

    pub fn is_mouse_tracking(&self) -> bool {
        self.term.mode().intersects(TermMode::MOUSE_MODE)
    }

    pub fn is_app_cursor(&self) -> bool {
        self.term.mode().contains(TermMode::APP_CURSOR)
    }

    pub fn is_app_keypad(&self) -> bool {
        self.term.mode().contains(TermMode::APP_KEYPAD)
    }

    pub fn is_bracketed_paste(&self) -> bool {
        self.term.mode().contains(TermMode::BRACKETED_PASTE)
    }

    pub fn is_focus_reporting(&self) -> bool {
        self.term.mode().contains(TermMode::FOCUS_IN_OUT)
    }

    pub fn kitty_keyboard_flags(&self) -> u32 {
        let m = self.term.mode();
        let mut bits = 0u32;
        if m.contains(TermMode::DISAMBIGUATE_ESC_CODES) {
            bits |= 1 << 0;
        }
        if m.contains(TermMode::REPORT_EVENT_TYPES) {
            bits |= 1 << 1;
        }
        if m.contains(TermMode::REPORT_ALTERNATE_KEYS) {
            bits |= 1 << 2;
        }
        if m.contains(TermMode::REPORT_ALL_KEYS_AS_ESC) {
            bits |= 1 << 3;
        }
        if m.contains(TermMode::REPORT_ASSOCIATED_TEXT) {
            bits |= 1 << 4;
        }
        bits
    }

    pub fn set_bold_as_bright(&mut self, enabled: bool) {
        if self.bold_as_bright != enabled {
            self.bold_as_bright = enabled;
            self.bump_snapshot_version();
        }
    }

    pub fn jump_to_prompt(&self, current_top_row: i32, direction: i32) -> Option<i32> {
        if self.is_alt_screen() || direction == 0 || self.prompt_markers.is_empty() {
            return None;
        }
        let max_hist = self.term.grid().history_size() as i64;
        let min_valid_abs = self.primary_scroll_total.saturating_sub(max_hist);
        let max_valid_abs = self
            .primary_scroll_total
            .saturating_add(self.rows.saturating_sub(1) as i64);
        let current_abs = self.primary_scroll_total.saturating_add(current_top_row.min(0) as i64);

        let target_abs = if direction < 0 {
            self.prompt_markers
                .iter()
                .copied()
                .rfind(|&row| row >= min_valid_abs && row < current_abs)
        } else {
            self.prompt_markers
                .iter()
                .copied()
                .find(|&row| row > current_abs && row <= max_valid_abs)
        }?;

        let rel = (target_abs - self.primary_scroll_total).clamp(-max_hist, 0) as i32;
        Some(rel)
    }

    pub fn sync_update_remaining_ms(&self) -> Option<u32> {
        let since = self.sync_update_since?;
        let elapsed = since.elapsed().as_millis();
        if elapsed < SYNC_UPDATE_TIMEOUT_MS {
            Some((SYNC_UPDATE_TIMEOUT_MS - elapsed) as u32)
        } else {
            None
        }
    }

    pub fn is_sync_update_active(&self) -> bool {
        self.sync_update_remaining_ms().is_some()
    }

    pub fn capture_sync_snapshot(&mut self) {
        let min_bytes = crate::snapshot::HEADER_BYTES + self.cols * self.rows * crate::snapshot::CELL_BYTES;
        let mut buf = std::mem::take(&mut self.sync_frozen_snapshot);
        if buf.len() < min_bytes {
            buf.resize(min_bytes, 0);
        }
        let written = match crate::snapshot::write_live_viewport_snapshot_state(self, &mut buf) {
            Ok(w) => w,
            Err(needed) => {
                buf.resize(needed, 0);
                crate::snapshot::write_live_viewport_snapshot_state(self, &mut buf).unwrap_or(0)
            },
        };
        self.sync_frozen_snapshot = buf;
        self.sync_frozen_len = written;
        self.sync_frozen_top_row = self.top_row();
    }

    pub fn paste_bytes(&self, text: &str) -> Vec<u8> {
        let mut sanitized = String::with_capacity(text.len());
        let mut prev_was_cr = false;
        for ch in text.chars() {
            match ch {
                '\r' => {
                    sanitized.push('\r');
                    prev_was_cr = true;
                },
                '\n' => {
                    if !prev_was_cr {
                        sanitized.push('\r');
                    }
                    prev_was_cr = false;
                },
                '\t' => {
                    sanitized.push('\t');
                    prev_was_cr = false;
                },
                '\x00'..='\x1f' | '\x7f'..='\u{9f}' => {
                    prev_was_cr = false;
                },
                _ => {
                    sanitized.push(ch);
                    prev_was_cr = false;
                },
            }
        }
        if self.is_bracketed_paste() {
            let mut out = Vec::with_capacity(sanitized.len() + 12);
            out.extend_from_slice(b"\x1b[200~");
            out.extend_from_slice(sanitized.as_bytes());
            out.extend_from_slice(b"\x1b[201~");
            out
        } else {
            sanitized.into_bytes()
        }
    }

    pub fn encode_mouse_event(
        &self,
        mouse_button: i32,
        col_one_based: i32,
        row_one_based: i32,
        pressed: bool,
    ) -> Option<Vec<u8>> {
        let mode = *self.term.mode();
        if !mode.intersects(TermMode::MOUSE_MODE) {
            return None;
        }
        // Check drag/motion gating
        let is_moved = mouse_button == 32;
        if is_moved && !mode.intersects(TermMode::MOUSE_DRAG | TermMode::MOUSE_MOTION) {
            return None;
        }

        let x = col_one_based.clamp(1, self.cols as i32);
        let y = row_one_based.clamp(1, self.rows as i32);

        if mode.contains(TermMode::SGR_MOUSE) {
            use std::io::Write;
            let suffix = if pressed { 'M' } else { 'm' };
            let mut out = Vec::with_capacity(24);
            let _ = write!(out, "\x1b[<{mouse_button};{x};{y}{suffix}");
            return Some(out);
        }

        let cb = if !pressed && mouse_button < 64 {
            3
        } else {
            mouse_button
        };

        if mode.contains(TermMode::UTF8_MOUSE) {
            let mut out = vec![0x1bu8, b'[', b'M'];
            let encode_coord = |v: i32, buf: &mut Vec<u8>| {
                let code = (v + 32).clamp(32, 2047) as u32;
                if let Some(ch) = char::from_u32(code) {
                    let mut tmp = [0u8; 4];
                    let s = ch.encode_utf8(&mut tmp);
                    buf.extend_from_slice(s.as_bytes());
                }
            };
            encode_coord(cb, &mut out);
            encode_coord(x, &mut out);
            encode_coord(y, &mut out);
            Some(out)
        } else {
            if x > 223 || y > 223 {
                return None;
            }
            Some(vec![
                0x1bu8,
                b'[',
                b'M',
                ((cb + 32) & 0xff) as u8,
                ((x + 32) & 0xff) as u8,
                ((y + 32) & 0xff) as u8,
            ])
        }
    }

    pub fn encode_mouse_event_repeated(
        &self,
        mouse_button: i32,
        col_one_based: i32,
        row_one_based: i32,
        pressed: bool,
        count: usize,
    ) -> Option<Vec<u8>> {
        let count = count.clamp(1, 64);
        let single = self.encode_mouse_event(mouse_button, col_one_based, row_one_based, pressed)?;
        if count == 1 {
            return Some(single);
        }
        let mut out = Vec::with_capacity(single.len() * count);
        for _ in 0..count {
            out.extend_from_slice(&single);
        }
        Some(out)
    }

    pub fn encode_text_style(&self, cell: &alacritty_terminal::term::cell::Cell) -> i64 {
        let mut effect: i64 = 0;
        let flags = cell.flags;
        if flags.contains(Flags::BOLD) {
            effect |= 1 << 0;
        }
        if flags.contains(Flags::ITALIC) {
            effect |= 1 << 1;
        }
        if flags.contains(Flags::UNDERLINE) {
            effect |= 1 << 2;
        }
        if flags.contains(FLAG_BLINK) {
            effect |= 1 << 3;
        }
        if flags.contains(Flags::INVERSE) {
            effect |= 1 << 4;
        }
        if flags.contains(Flags::HIDDEN) {
            effect |= 1 << 5;
        }
        if flags.contains(Flags::STRIKEOUT) {
            effect |= 1 << 6;
        }
        if flags.contains(Flags::DIM) {
            effect |= 1 << 8;
        }
        if flags.contains(Flags::UNDERCURL) {
            effect |= 1 << 11;
        }
        if flags.contains(Flags::DOUBLE_UNDERLINE) {
            effect |= 1 << 12;
        }
        if flags.contains(Flags::DOTTED_UNDERLINE) {
            effect |= 1 << 13;
        }
        if flags.contains(Flags::DASHED_UNDERLINE) {
            effect |= 1 << 14;
        }
        if cell.hyperlink().is_some() {
            effect |= 1 << 15;
        }

        let (fg_bits, fg_tc): (i64, bool) = match cell.fg {
            Color::Spec(Rgb { r, g, b }) => {
                (((r as i64) << 16) | ((g as i64) << 8) | (b as i64), true)
            },
            Color::Indexed(idx) => (idx as i64, false),
            Color::Named(n) => ((n as i64).clamp(0, 258), false),
        };
        let (bg_bits, bg_tc): (i64, bool) = match cell.bg {
            Color::Spec(Rgb { r, g, b }) => {
                (((r as i64) << 16) | ((g as i64) << 8) | (b as i64), true)
            },
            Color::Indexed(idx) => (idx as i64, false),
            Color::Named(n) => ((n as i64).clamp(0, 258), false),
        };

        if fg_tc {
            effect |= 1 << 9;
        }
        if bg_tc {
            effect |= 1 << 10;
        }

        ((fg_bits & 0xffffff) << 40) | ((bg_bits & 0xffffff) << 16) | (effect & 0xffff)
    }

    fn note_scrolled_lines_after(&mut self, count: usize, offset_before: usize) {
        if count == 0 {
            return;
        }
        self.scroll_counter = self.scroll_counter.saturating_add(count as i32);
        self.primary_scroll_total = self.primary_scroll_total.saturating_add(count as i64);
        let hist_limit = self.term.grid().history_size() as i64;
        let min_primary = self.primary_scroll_total.saturating_sub(hist_limit);
        self.graphics.prune_scrollback(min_primary);
        if self.auto_scroll_disabled && offset_before == 0 {
            // Anchor viewport only when not already shifted by alacritty's Grid::scroll_up.
            self.term.scroll_display(Scroll::Delta(count as i32));
        }
    }
}

struct TermHandler<'a> {
    engine: &'a mut EngineState,
}

impl<'a> TermHandler<'a> {
    #[inline]
    fn should_count_line_scroll(&self) -> bool {
        if self.engine.term.mode().contains(TermMode::ALT_SCREEN) {
            return false;
        }
        let cursor_line = self.engine.term.grid().cursor.point.line.0;
        let bottom = self.engine.scroll_region_bottom as i32;
        self.engine.scroll_region_top == 0
            && bottom == self.engine.rows as i32
            && cursor_line + 1 == bottom
    }
}

impl<'a> Handler for TermHandler<'a> {
    #[inline]
    fn input(&mut self, c: char) {
        let mode = *self.engine.term.mode();
        if mode.contains(TermMode::ALT_SCREEN) {
            self.engine.term.input(c);
            return;
        }
        let grid = self.engine.term.grid();
        if grid.cursor.point.column.0 + 2 < self.engine.cols {
            self.engine.term.input(c);
            return;
        }
        let hist_before = grid.history_size();
        let offset_before = grid.display_offset();
        let col_before = grid.cursor.point.column.0;
        let line_wrap = mode.contains(TermMode::LINE_WRAP);
        let at_edge = col_before + 1 >= self.engine.cols;
        let cursor_line = grid.cursor.point.line.0;
        let bottom = self.engine.scroll_region_bottom as i32;
        let at_bottom = self.engine.scroll_region_top == 0
            && bottom == self.engine.rows as i32
            && cursor_line + 1 == bottom;

        self.engine.term.input(c);

        let grid_after = self.engine.term.grid();
        let hist_after = grid_after.history_size();
        if hist_after > hist_before {
            self.engine
                .note_scrolled_lines_after(hist_after - hist_before, offset_before);
        } else if line_wrap
            && at_edge
            && at_bottom
            && !self.engine.term.mode().contains(TermMode::ALT_SCREEN)
            && grid_after.cursor.point.column.0 < col_before
        {
            self.engine.note_scrolled_lines_after(1, offset_before);
        }
    }

    fn decaln(&mut self) {
        self.engine.term.decaln();
    }

    fn goto(&mut self, line: i32, col: usize) {
        self.engine.term.goto(line, col);
    }

    fn goto_line(&mut self, line: i32) {
        self.engine.term.goto_line(line);
    }

    fn goto_col(&mut self, col: usize) {
        self.engine.term.goto_col(col);
    }

    fn insert_blank(&mut self, count: usize) {
        self.engine.term.insert_blank(count);
    }

    fn move_up(&mut self, lines: usize) {
        self.engine.term.move_up(lines);
    }

    fn move_down(&mut self, lines: usize) {
        self.engine.term.move_down(lines);
    }

    fn move_forward(&mut self, cols: usize) {
        self.engine.term.move_forward(cols);
    }

    fn move_backward(&mut self, cols: usize) {
        self.engine.term.move_backward(cols);
    }

    fn identify_terminal(&mut self, intermediate: Option<char>) {
        if intermediate.is_none() {
            // Advertise VT220 + Sixel (4) + ANSI color (22) in Primary Device Attributes (DA1).
            self.engine
                .event_proxy
                .events
                .lock()
                .push_pty_write(b"\x1b[?62;4;22c");
        } else {
            self.engine.term.identify_terminal(intermediate);
        }
    }

    fn report_keyboard_mode(&mut self) {
        self.engine.term.report_keyboard_mode();
    }

    fn push_keyboard_mode(&mut self, mode: KeyboardModes) {
        self.engine.term.push_keyboard_mode(mode);
    }

    fn pop_keyboard_modes(&mut self, to_pop: u16) {
        self.engine.term.pop_keyboard_modes(to_pop);
    }

    fn set_keyboard_mode(&mut self, mode: KeyboardModes, apply: KeyboardModesApplyBehavior) {
        self.engine.term.set_keyboard_mode(mode, apply);
    }

    fn device_status(&mut self, arg: usize) {
        self.engine.term.device_status(arg);
    }

    fn move_down_and_cr(&mut self, lines: usize) {
        self.engine.term.move_down_and_cr(lines);
    }

    fn move_up_and_cr(&mut self, lines: usize) {
        self.engine.term.move_up_and_cr(lines);
    }

    fn put_tab(&mut self, count: u16) {
        self.engine.term.put_tab(count);
    }

    fn backspace(&mut self) {
        self.engine.term.backspace();
    }

    fn carriage_return(&mut self) {
        self.engine.term.carriage_return();
    }

    fn linefeed(&mut self) {
        let count_scroll = self.should_count_line_scroll();
        let offset_before = self.engine.term.grid().display_offset();
        self.engine.term.linefeed();
        if count_scroll {
            self.engine.note_scrolled_lines_after(1, offset_before);
        }
    }

    fn bell(&mut self) {
        self.engine.term.bell();
    }

    fn substitute(&mut self) {
        self.engine.term.substitute();
    }

    fn newline(&mut self) {
        let count_scroll = self.should_count_line_scroll();
        let offset_before = self.engine.term.grid().display_offset();
        self.engine.term.newline();
        if count_scroll {
            self.engine.note_scrolled_lines_after(1, offset_before);
        }
    }

    fn set_horizontal_tabstop(&mut self) {
        self.engine.term.set_horizontal_tabstop();
    }

    fn scroll_up(&mut self, lines: usize) {
        let count_scroll = self.engine.scroll_region_top == 0
            && self.engine.scroll_region_bottom == self.engine.rows
            && !self.engine.term.mode().contains(TermMode::ALT_SCREEN);
        let offset_before = self.engine.term.grid().display_offset();
        let region_rows = self
            .engine
            .scroll_region_bottom
            .saturating_sub(self.engine.scroll_region_top)
            .max(1);
        let effective_lines = lines.min(region_rows);
        self.engine.term.scroll_up(lines);
        if count_scroll {
            self.engine
                .note_scrolled_lines_after(effective_lines, offset_before);
        }
    }

    fn scroll_down(&mut self, lines: usize) {
        self.engine.term.scroll_down(lines);
    }

    fn insert_blank_lines(&mut self, lines: usize) {
        self.engine.term.insert_blank_lines(lines);
    }

    fn delete_lines(&mut self, lines: usize) {
        self.engine.term.delete_lines(lines);
    }

    fn erase_chars(&mut self, count: usize) {
        self.engine.term.erase_chars(count);
    }

    fn delete_chars(&mut self, count: usize) {
        self.engine.term.delete_chars(count);
    }

    fn move_backward_tabs(&mut self, count: u16) {
        self.engine.term.move_backward_tabs(count);
    }

    fn move_forward_tabs(&mut self, count: u16) {
        self.engine.term.move_forward_tabs(count);
    }

    fn save_cursor_position(&mut self) {
        self.engine.term.save_cursor_position();
    }

    fn restore_cursor_position(&mut self) {
        self.engine.term.restore_cursor_position();
    }

    fn clear_line(&mut self, mode: ansi::LineClearMode) {
        let cursor = self.engine.term.grid().cursor.point;
        let clear_preceding = matches!(mode, ansi::LineClearMode::All)
            || (matches!(mode, ansi::LineClearMode::Right) && cursor.column.0 == 0);
        self.engine.term.clear_line(mode);
        if clear_preceding {
            self.engine.clear_preceding_row_wrapline(cursor.line);
        }
    }

    fn set_color(&mut self, index: usize, color: Rgb) {
        let was_dark = self.engine.is_dark_theme();
        self.engine.term.set_color(index, color);
        let changed = if index < 259 {
            let argb = 0xFF000000
                | ((color.r as u32) << 16)
                | ((color.g as u32) << 8)
                | (color.b as u32);
            if self.engine.merged_palette[index] != argb {
                self.engine.merged_palette[index] = argb;
                self.engine.palette_shared.lock()[index] = argb;
                true
            } else {
                false
            }
        } else {
            true
        };
        if changed {
            if index == 257
                && self.engine.color_scheme_mode
                && was_dark != self.engine.is_dark_theme()
            {
                self.engine.push_color_scheme_dsr();
            }
            self.engine.event_proxy.mark_colors_dirty();
        }
    }

    fn dynamic_color_sequence(&mut self, prefix: String, index: usize, terminator: &str) {
        self.engine
            .term
            .dynamic_color_sequence(prefix, index, terminator);
    }

    fn reset_color(&mut self, index: usize) {
        let was_dark = self.engine.is_dark_theme();
        self.engine.term.reset_color(index);
        let changed = if index < 259 {
            let argb = self.engine.base_palette[index];
            if self.engine.merged_palette[index] != argb {
                self.engine.merged_palette[index] = argb;
                self.engine.palette_shared.lock()[index] = argb;
                true
            } else {
                false
            }
        } else {
            true
        };
        if changed {
            if index == 257
                && self.engine.color_scheme_mode
                && was_dark != self.engine.is_dark_theme()
            {
                self.engine.push_color_scheme_dsr();
            }
            self.engine.event_proxy.mark_colors_dirty();
        }
    }

    fn clipboard_store(&mut self, clipboard: u8, base64: &[u8]) {
        self.engine.term.clipboard_store(clipboard, base64);
    }

    fn clipboard_load(&mut self, clipboard: u8, terminator: &str) {
        self.engine.term.clipboard_load(clipboard, terminator);
    }

    fn clear_screen(&mut self, mode: ansi::ClearMode) {
        let is_saved = matches!(mode, ansi::ClearMode::Saved);
        let is_all = matches!(mode, ansi::ClearMode::All);
        if is_saved {
            self.engine.term.scroll_display(Scroll::Bottom);
        }
        if is_all || is_saved {
            self.engine
                .graphics
                .clear_screen(self.engine.is_alt_screen());
        }
        let primary_clear_scroll = if is_all && !self.engine.is_alt_screen() {
            use alacritty_terminal::grid::GridCell;
            use alacritty_terminal::index::{Column, Line};
            let grid = self.engine.term.grid();
            let offset_before = grid.display_offset();
            let cols = grid.columns();
            let rows = grid.screen_lines();
            let mut positions = 0usize;
            'scan: for r in (0..rows).rev() {
                let row_cells = &grid[Line(r as i32)];
                for c in (0..cols).rev() {
                    if !GridCell::is_empty(&row_cells[Column(c)]) {
                        positions = r + 1;
                        break 'scan;
                    }
                }
            }
            Some((positions, offset_before))
        } else {
            None
        };
        let cursor = self.engine.term.grid().cursor.point;
        let is_below_at_col0 =
            matches!(mode, ansi::ClearMode::Below) && cursor.column.0 == 0;
        self.engine.term.clear_screen(mode);
        if is_below_at_col0 {
            self.engine.clear_preceding_row_wrapline(cursor.line);
        } else if is_all {
            self.engine
                .clear_preceding_row_wrapline(alacritty_terminal::index::Line(0));
        }
        if let Some((positions, offset_before)) = primary_clear_scroll {
            if positions > 0 {
                self.engine.note_scrolled_lines_after(positions, offset_before);
            }
        }
        if is_saved && !self.engine.is_alt_screen() {
            let min_abs = self.engine.primary_scroll_total;
            while self.engine.prompt_markers.front().is_some_and(|&r| r < min_abs) {
                self.engine.prompt_markers.pop_front();
            }
            while self.engine.command_blocks.front().is_some_and(|b| {
                if let Some(end_abs) = b.output_end_row {
                    let last_abs = match b.output_start_row {
                        Some(start_abs) if end_abs > start_abs => end_abs - 1,
                        Some(start_abs) => start_abs,
                        None => end_abs,
                    };
                    last_abs < min_abs
                } else {
                    // Never prune an in-progress command block (e.g. `clear && echo hi`).
                    b.output_start_row.is_none() && b.prompt_row < min_abs
                }
            }) {
                self.engine.command_blocks.pop_front();
            }
        }
    }

    fn clear_tabs(&mut self, mode: ansi::TabulationClearMode) {
        self.engine.term.clear_tabs(mode);
    }

    fn reset_state(&mut self) {
        self.engine.reset_state_inner(false);
    }

    fn reverse_index(&mut self) {
        self.engine.term.reverse_index();
    }

    fn set_hyperlink(&mut self, hyperlink: Option<Hyperlink>) {
        self.engine.term.set_hyperlink(hyperlink);
    }

    fn terminal_attribute(&mut self, attr: Attr) {
        match attr {
            Attr::BlinkSlow => {
                let template = &mut self.engine.term.grid_mut().cursor.template;
                template.flags.insert(FLAG_BLINK);
                if template.underline_color() == Some(RAPID_BLINK_SENTINEL) {
                    template.set_underline_color(None);
                }
            },
            Attr::BlinkFast => {
                let template = &mut self.engine.term.grid_mut().cursor.template;
                template.flags.insert(FLAG_BLINK);
                if template.underline_color().is_none() {
                    template.set_underline_color(Some(RAPID_BLINK_SENTINEL));
                }
            },
            Attr::CancelBlink => {
                let template = &mut self.engine.term.grid_mut().cursor.template;
                template.flags.remove(FLAG_BLINK);
                if template.underline_color() == Some(RAPID_BLINK_SENTINEL) {
                    template.set_underline_color(None);
                }
            },
            Attr::UnderlineColor(None) => {
                if self.engine.term.grid().cursor.template.underline_color() != Some(RAPID_BLINK_SENTINEL) {
                    self.engine.term.terminal_attribute(Attr::UnderlineColor(None));
                }
            },
            other => {
                self.engine.term.terminal_attribute(other);
            },
        }
    }

    fn set_private_mode(&mut self, mode: PrivateMode) {
        match mode {
            PrivateMode::Named(NamedPrivateMode::SyncUpdate) => {
                if !self.engine.is_sync_update_active() && self.engine.foreground {
                    self.engine.capture_sync_snapshot();
                }
                self.engine.sync_update_since = Some(Instant::now());
                self.engine.update_shared_sync_active(true);
            },
            PrivateMode::Unknown(5) => {
                self.engine.reverse_video = true;
                self.engine.event_proxy.mark_screen_dirty();
            },
            PrivateMode::Unknown(2027) => {
                self.engine.grapheme_cluster_mode = true;
            },
            PrivateMode::Unknown(2031) => {
                self.engine.color_scheme_mode = true;
            },
            other => {
                let was_alt = self.engine.term.mode().contains(TermMode::ALT_SCREEN);
                self.engine.term.set_private_mode(other);
                let is_alt = self.engine.term.mode().contains(TermMode::ALT_SCREEN);
                if was_alt != is_alt {
                    self.engine.graphics.clear_screen(true);
                }
                if matches!(other, PrivateMode::Named(NamedPrivateMode::BlinkingCursor)) {
                    let blinking = self.engine.term.cursor_style().blinking;
                    self.engine.event_proxy.set_cursor_blinking(blinking);
                }
            },
        }
    }

    fn unset_private_mode(&mut self, mode: PrivateMode) {
        match mode {
            PrivateMode::Named(NamedPrivateMode::SyncUpdate) => {
                self.engine.sync_update_since = None;
                self.engine.sync_frozen_len = 0;
                self.engine.update_shared_sync_active(false);
                self.engine.event_proxy.mark_screen_dirty();
            },
            PrivateMode::Unknown(5) => {
                self.engine.reverse_video = false;
                self.engine.event_proxy.mark_screen_dirty();
            },
            PrivateMode::Unknown(2027) => {
                self.engine.grapheme_cluster_mode = false;
            },
            PrivateMode::Unknown(2031) => {
                self.engine.color_scheme_mode = false;
            },
            other => {
                let was_alt = self.engine.term.mode().contains(TermMode::ALT_SCREEN);
                self.engine.term.unset_private_mode(other);
                let is_alt = self.engine.term.mode().contains(TermMode::ALT_SCREEN);
                if was_alt != is_alt {
                    self.engine.graphics.clear_screen(true);
                }
                if matches!(other, PrivateMode::Named(NamedPrivateMode::BlinkingCursor)) {
                    let blinking = self.engine.term.cursor_style().blinking;
                    self.engine.event_proxy.set_cursor_blinking(blinking);
                }
            },
        }
    }

    fn report_private_mode(&mut self, mode: PrivateMode) {
        match mode {
            PrivateMode::Named(NamedPrivateMode::SyncUpdate) => {
                if self.engine.sync_update_since.is_some() && !self.engine.is_sync_update_active() {
                    self.engine.sync_update_since = None;
                    self.engine.sync_frozen_len = 0;
                    self.engine.update_shared_sync_active(false);
                }
                let state = if self.engine.is_sync_update_active() {
                    1
                } else {
                    2
                };
                self.engine
                    .event_proxy
                    .events
                    .lock()
                    .push_pty_write(format!("\x1b[?2026;{state}$y").as_bytes());
            },
            PrivateMode::Unknown(5) => {
                let state = if self.engine.reverse_video { 1 } else { 2 };
                self.engine
                    .event_proxy
                    .events
                    .lock()
                    .push_pty_write(format!("\x1b[?5;{state}$y").as_bytes());
            },
            PrivateMode::Unknown(2027) => {
                let state = if self.engine.grapheme_cluster_mode { 1 } else { 2 };
                self.engine
                    .event_proxy
                    .events
                    .lock()
                    .push_pty_write(format!("\x1b[?2027;{state}$y").as_bytes());
            },
            PrivateMode::Unknown(2031) => {
                let state = if self.engine.color_scheme_mode { 1 } else { 2 };
                self.engine
                    .event_proxy
                    .events
                    .lock()
                    .push_pty_write(format!("\x1b[?2031;{state}$y").as_bytes());
            },
            other => self.engine.term.report_private_mode(other),
        }
    }

    fn set_mode(&mut self, mode: ansi::Mode) {
        self.engine.term.set_mode(mode);
    }

    fn unset_mode(&mut self, mode: ansi::Mode) {
        self.engine.term.unset_mode(mode);
    }

    fn report_mode(&mut self, mode: ansi::Mode) {
        self.engine.term.report_mode(mode);
    }

    fn set_scrolling_region(&mut self, top: usize, bottom: Option<usize>) {
        let top_val = top.max(1);
        let raw_bottom = bottom.unwrap_or(self.engine.rows);
        if top_val < raw_bottom {
            self.engine.scroll_region_top = top_val.saturating_sub(1).min(self.engine.rows);
            self.engine.scroll_region_bottom = raw_bottom.min(self.engine.rows);
        }
        self.engine.term.set_scrolling_region(top, bottom);
    }

    fn set_keypad_application_mode(&mut self) {
        self.engine.term.set_keypad_application_mode();
    }

    fn unset_keypad_application_mode(&mut self) {
        self.engine.term.unset_keypad_application_mode();
    }

    fn configure_charset(&mut self, index: CharsetIndex, charset: StandardCharset) {
        self.engine.term.configure_charset(index, charset);
    }

    fn set_active_charset(&mut self, index: CharsetIndex) {
        self.engine.term.set_active_charset(index);
    }

    fn set_cursor_style(&mut self, style: Option<CursorStyle>) {
        self.engine.term.set_cursor_style(style);
        let blinking = self.engine.term.cursor_style().blinking;
        self.engine.event_proxy.set_cursor_blinking(blinking);
    }

    fn set_cursor_shape(&mut self, shape: CursorShape) {
        self.engine.term.set_cursor_shape(shape);
    }

    fn set_title(&mut self, title: Option<String>) {
        self.engine.term.set_title(title);
    }

    fn push_title(&mut self) {
        self.engine.term.push_title();
    }

    fn pop_title(&mut self) {
        self.engine.term.pop_title();
    }

    fn text_area_size_pixels(&mut self) {
        self.engine.term.text_area_size_pixels();
    }

    fn text_area_size_chars(&mut self) {
        self.engine.term.text_area_size_chars();
    }
}

fn decode_percent_bytes(raw: &[u8]) -> Option<String> {
    let mut out = Vec::with_capacity(raw.len());
    let mut i = 0;
    while i < raw.len() {
        if raw[i] == b'%' && i + 2 < raw.len() {
            let h1 = (raw[i + 1] as char).to_digit(16);
            let h2 = (raw[i + 2] as char).to_digit(16);
            if let (Some(a), Some(b)) = (h1, h2) {
                out.push(((a << 4) | b) as u8);
                i += 3;
                continue;
            }
        }
        out.push(raw[i]);
        i += 1;
    }
    String::from_utf8(out).ok()
}

fn parse_osc7_cwd_path(data: &[u8]) -> Option<String> {
    let s = std::str::from_utf8(data).ok()?.trim();
    let after_scheme = s.strip_prefix("file://").or_else(|| s.strip_prefix("FILE://"))?;
    let slash_idx = after_scheme.find('/')?;
    let raw_path = &after_scheme[slash_idx..];
    let decoded = decode_percent_bytes(raw_path.as_bytes())?;
    if decoded.starts_with('/') && !decoded.contains('\0') {
        Some(decoded)
    } else {
        None
    }
}

fn handle_osc9_payload(proxy: &TermuxEventProxy, data: &[u8]) {
    if let Some(rest) = data.strip_prefix(b"4;") {
        let Ok(s) = std::str::from_utf8(rest) else {
            return;
        };
        let mut parts = s.split(';');
        let Some(state_str) = parts.next() else {
            return;
        };
        let Ok(state) = state_str.trim().parse::<u8>() else {
            return;
        };
        let value = parts
            .next()
            .and_then(|v| v.trim().parse::<u8>().ok())
            .unwrap_or(0);
        proxy.set_progress(state, value);
    } else if !data.is_empty() {
        if let Ok(msg) = std::str::from_utf8(data) {
            let trimmed = msg.trim();
            if !trimmed.is_empty() {
                proxy.push_notification(String::new(), trimmed.to_string());
            }
        }
    }
}

fn handle_osc777_payload(proxy: &TermuxEventProxy, data: &[u8]) {
    let Ok(s) = std::str::from_utf8(data) else {
        return;
    };
    let Some(rest) = s.strip_prefix("notify;") else {
        return;
    };
    let mut parts = rest.splitn(2, ';');
    let title = parts.next().unwrap_or("").trim().to_string();
    let body = parts.next().unwrap_or("").trim().to_string();
    proxy.push_notification(title, body);
}

fn decode_hex_bytes(hex: &[u8]) -> Option<Vec<u8>> {
    if hex.is_empty() || !hex.len().is_multiple_of(2) {
        return None;
    }
    let mut out = Vec::with_capacity(hex.len() / 2);
    for pair in hex.as_chunks::<2>().0 {
        let hi = match pair[0] {
            b'0'..=b'9' => pair[0] - b'0',
            b'a'..=b'f' => pair[0] - b'a' + 10,
            b'A'..=b'F' => pair[0] - b'A' + 10,
            _ => return None,
        };
        let lo = match pair[1] {
            b'0'..=b'9' => pair[1] - b'0',
            b'a'..=b'f' => pair[1] - b'a' + 10,
            b'A'..=b'F' => pair[1] - b'A' + 10,
            _ => return None,
        };
        out.push((hi << 4) | lo);
    }
    Some(out)
}

fn encode_hex_bytes(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0F) as usize] as char);
    }
    out
}

fn handle_xtgettcap(proxy: &TermuxEventProxy, data: &[u8]) {
    let mut events = proxy.events.lock();
    for token in data.split(|&b| b == b';') {
        if token.is_empty() {
            continue;
        }
        let Ok(token_str) = std::str::from_utf8(token) else {
            continue;
        };
        let Some(name_bytes) = decode_hex_bytes(token) else {
            events.push_pty_write(format!("\x1bP0+r{token_str}\x1b\\").as_bytes());
            continue;
        };
        let Ok(name) = std::str::from_utf8(&name_bytes) else {
            events.push_pty_write(format!("\x1bP0+r{token_str}\x1b\\").as_bytes());
            continue;
        };
        let reply = match name {
            "TN" | "name" => format!("\x1bP1+r{token_str}={}\x1b\\", encode_hex_bytes(b"xterm-256color")),
            "colors" | "Co" => format!("\x1bP1+r{token_str}={}\x1b\\", encode_hex_bytes(b"256")),
            "Smulx" => format!("\x1bP1+r{token_str}={}\x1b\\", encode_hex_bytes(b"\x1b[4:%p1%dm")),
            "Setulc" => format!(
                "\x1bP1+r{token_str}={}\x1b\\",
                encode_hex_bytes(b"\x1b[58:2::%p1%{65536}%/%d:%p1%{256}%/%{255}%&%d:%p1%{255}%&%d%;m")
            ),
            "Ms" => format!("\x1bP1+r{token_str}={}\x1b\\", encode_hex_bytes(b"\x1b]52;%p1%s;%p2%s\x07")),
            "Smxx" => format!("\x1bP1+r{token_str}={}\x1b\\", encode_hex_bytes(b"\x1b[9m")),
            "Rmxx" => format!("\x1bP1+r{token_str}={}\x1b\\", encode_hex_bytes(b"\x1b[29m")),
            "RGB" | "Tc" | "Su" | "Sync" | "fullkbd" => format!("\x1bP1+r{token_str}\x1b\\"),
            _ => format!("\x1bP0+r{token_str}\x1b\\"),
        };
        events.push_pty_write(reply.as_bytes());
    }
}

fn handle_osc99_payload(
    pending: &mut Option<(String, String, String)>,
    proxy: &TermuxEventProxy,
    data: &[u8],
) {
    use base64::engine::general_purpose::STANDARD;
    use base64::Engine as _;

    let split_pos = data.iter().position(|&b| b == b';');
    let (meta_bytes, payload_bytes) = match split_pos {
        Some(pos) => (&data[..pos], &data[pos + 1..]),
        None => (data, &[][..]),
    };
    let meta_str = std::str::from_utf8(meta_bytes).unwrap_or("");
    let mut id = String::new();
    let mut part = "title";
    let mut done = true;
    let mut b64 = false;

    for kv in meta_str.split(':') {
        if let Some((k, v)) = kv.split_once('=') {
            match k {
                "i" => id = v.to_string(),
                "p" => part = v,
                "d" => done = v != "0",
                "e" => b64 = v == "1",
                _ => {}
            }
        }
    }

    let text = if b64 {
        STANDARD
            .decode(payload_bytes)
            .ok()
            .map(|raw| String::from_utf8_lossy(&raw).into_owned())
            .unwrap_or_default()
    } else {
        String::from_utf8_lossy(payload_bytes).into_owned()
    };

    let needs_reset = match pending {
        Some((cur_id, _, _)) => cur_id != &id,
        None => true,
    };
    if needs_reset {
        *pending = Some((id, String::new(), String::new()));
    }
    if let Some((_, title, body)) = pending.as_mut() {
        if part == "body" {
            body.push_str(&text);
        } else {
            title.push_str(&text);
        }
    }
    if done {
        if let Some((_, title, body)) = pending.take() {
            let t = title.trim().to_string();
            let b = body.trim().to_string();
            if !t.is_empty() || !b.is_empty() {
                proxy.push_notification(t, b);
            }
        }
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::events::{AtomicEventFlags, PendingEvents};
    use std::sync::atomic::AtomicU64;

    pub fn make_test_engine(cols: usize, rows: usize) -> TerminalEngine {
        let events = Arc::new(Mutex::new(PendingEvents::default()));
        let flags = Arc::new(AtomicEventFlags::default());
        let ws = Arc::new(AtomicU64::new(TermuxEventProxy::pack_window_size(
            cols as u16,
            rows as u16,
            10,
            20,
        )));
        let pal = Arc::new(Mutex::new(default_xterm_palette()));
        let proxy = TermuxEventProxy::new(events, flags, ws, pal.clone());
        TerminalEngine::new(cols, rows, 10, 20, 2000, proxy, pal)
    }

    #[test]
    fn test_decscnm_reverse_video() {
        let mut engine = make_test_engine(80, 24);
        assert!(!engine.reverse_video);
        engine.process_bytes(b"\x1b[?5h");
        assert!(engine.reverse_video);
        engine.process_bytes(b"\x1b[?5l");
        assert!(!engine.reverse_video);
    }

    #[test]
    fn test_sync_update_state() {
        let mut engine = make_test_engine(80, 24);
        assert!(!engine.is_sync_update_active());
        engine.process_bytes(b"\x1b[?2026hhello");
        assert!(engine.is_sync_update_active());
        engine.process_bytes(b"\x1b[?2026l");
        assert!(!engine.is_sync_update_active());
    }

    #[test]
    fn test_reflow_behavior() {
        use crate::selection::get_screen_line_raw;
        let mut e = make_test_engine(5, 5);
        e.process_bytes(b"1111\r\n2222\r\n3333\r\n4444\r\n5555");
        e.resize(4, 5, 10, 20);
        assert_eq!(get_screen_line_raw(&e, 0), "1111");
        e.resize(5, 5, 10, 20);
        assert_eq!(get_screen_line_raw(&e, 0), "1111 ");
    }

    #[test]
    fn test_paste_crlf_collapses_to_single_cr() {
        let engine = make_test_engine(40, 5);
        assert_eq!(engine.paste_bytes("a\r\nb\nc\rd"), b"a\rb\rc\rd");
    }

    #[test]
    fn test_sync_update_remaining_ms() {
        let mut engine = make_test_engine(80, 24);
        assert_eq!(engine.sync_update_remaining_ms(), None);
        engine.process_bytes(b"\x1b[?2026hhello");
        let rem = engine.sync_update_remaining_ms().expect("expected active sync update");
        assert!(rem > 100 && rem <= 250, "unexpected remaining ms: {rem}");
        engine.process_bytes(b"\x1b[?2026l");
        assert_eq!(engine.sync_update_remaining_ms(), None);
    }

    #[test]
    fn test_alt_screen_input_fast_path() {
        use crate::selection::get_screen_line_raw;
        let mut engine = make_test_engine(20, 4);
        engine.process_bytes(b"\x1b[?1049hLine1\r\nLine2\r\nLine3\r\nLine4");
        assert!(engine.is_alt_screen());
        assert_eq!(engine.scroll_counter, 0);
        assert!(get_screen_line_raw(&engine, 0).starts_with("Line1"));
        assert!(get_screen_line_raw(&engine, 3).starts_with("Line4"));
    }

    #[test]
    fn test_encode_mouse_event_repeated() {
        let mut engine = make_test_engine(80, 24);
        engine.process_bytes(b"\x1b[?1000h\x1b[?1006h");
        let seq3 = engine.encode_mouse_event_repeated(64, 10, 5, true, 3).unwrap();
        assert_eq!(seq3, b"\x1b[<64;10;5M\x1b[<64;10;5M\x1b[<64;10;5M");

        let seq_capped = engine.encode_mouse_event_repeated(64, 10, 5, true, 100).unwrap();
        let single_len = b"\x1b[<64;10;5M".len();
        assert_eq!(seq_capped.len(), single_len * 64);
    }

    #[test]
    fn test_wrap_and_wide_char_scroll_counter() {
        let mut engine = make_test_engine(6, 2);
        // Line 0: "abcdef", wraps to line 1: "ghijk" (scroll_counter still 0)
        engine.process_bytes(b"abcdefghijk");
        assert_eq!(engine.scroll_counter, 0);
        // Fill last cell and trigger wrap on bottom line -> scrolls 1 line
        engine.process_bytes(b"lM");
        assert!(engine.scroll_counter >= 1);

        // Wide character placed at cols - 1 wraps immediately and increments scroll_counter
        let mut wide_eng = make_test_engine(6, 2);
        wide_eng.process_bytes(b"12345\r\n12345\xe4\xb8\xad");
        assert_eq!(wide_eng.scroll_counter, 1);

        // Wide character placed at cols - 2 fills cols 4..5, then next char triggers wrap/scroll
        let mut wide_eng2 = make_test_engine(6, 2);
        wide_eng2.process_bytes(b"12345\r\n1234\xe4\xb8\xad");
        assert_eq!(wide_eng2.scroll_counter, 0);
        wide_eng2.process_bytes(b"X");
        assert_eq!(wide_eng2.scroll_counter, 1);
    }

    #[test]
    fn test_set_and_reset_color_single_entry_sync() {
        let mut engine = make_test_engine(40, 5);
        let default_c1 = engine.base_palette[1];
        engine.process_bytes(b"\x1b]4;1;#123456\x07");
        assert_eq!(engine.merged_palette[1], 0xFF123456);
        assert_eq!(engine.palette_shared.lock()[1], 0xFF123456);
        assert!(engine.event_proxy.flags.colors_dirty.load(Ordering::Acquire));

        engine.process_bytes(b"\x1b]104;1\x07");
        assert_eq!(engine.merged_palette[1], default_c1);
        assert_eq!(engine.palette_shared.lock()[1], default_c1);
    }

    #[test]
    fn test_sgr_blink_slow_fast_and_cancel() {
        use alacritty_terminal::index::{Column, Line};
        let mut engine = make_test_engine(40, 4);
        engine.process_bytes(b"\x1b[5mA\x1b[6mB\x1b[5mC\x1b[25mD\x1b[6mE\x1b[0mF");

        let cell_at = |col: usize| -> alacritty_terminal::term::cell::Cell {
            engine.term.grid()[Line(0)][Column(col)].clone()
        };

        assert_ne!(engine.encode_text_style(&cell_at(0)) & (1 << 3), 0, "SGR 5 should set blink bit");
        assert!(!is_cell_rapid_blink(&cell_at(0)), "SGR 5 should not be rapid");

        assert_ne!(engine.encode_text_style(&cell_at(1)) & (1 << 3), 0, "SGR 6 should set blink bit");
        assert!(is_cell_rapid_blink(&cell_at(1)), "SGR 6 should be rapid");

        assert_ne!(engine.encode_text_style(&cell_at(2)) & (1 << 3), 0, "SGR 5 after SGR 6 should keep blink bit");
        assert!(!is_cell_rapid_blink(&cell_at(2)), "SGR 5 after SGR 6 should clear rapid flag");

        assert_eq!(engine.encode_text_style(&cell_at(3)) & (1 << 3), 0, "SGR 25 should clear blink bit");
        assert!(!is_cell_rapid_blink(&cell_at(3)), "SGR 25 should clear rapid flag");

        assert_ne!(engine.encode_text_style(&cell_at(4)) & (1 << 3), 0, "SGR 6 after SGR 25 should re-enable blink bit");
        assert!(is_cell_rapid_blink(&cell_at(4)), "SGR 6 after SGR 25 should be rapid");

        assert_eq!(engine.encode_text_style(&cell_at(5)) & (1 << 3), 0, "SGR 0 should reset blink bit");
        assert!(!is_cell_rapid_blink(&cell_at(5)), "SGR 0 should clear rapid flag");
    }

    #[test]
    fn test_sync_update_report_private_mode_and_expiry() {
        use crate::selection::get_screen_line_text;
        let mut engine = make_test_engine(40, 5);
        engine.process_bytes(b"\x1b[?2026$p");
        let reply_off = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert_eq!(reply_off, b"\x1b[?2026;2$y");

        // Begin sync update with buffered content and no ESU
        engine.process_bytes(b"\x1b[?2026hHelloSync");
        assert!(engine.is_sync_update_active());
        assert_eq!(get_screen_line_text(&engine, 0), "");

        // Direct DECRQM report while sync update is active
        {
            let mut handler = TermHandler {
                engine: &mut engine.state,
            };
            handler.report_private_mode(PrivateMode::Named(NamedPrivateMode::SyncUpdate));
        }
        let reply_on = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert_eq!(reply_on, b"\x1b[?2026;1$y");

        // Simulate expired sync update (> SYNC_UPDATE_TIMEOUT_MS): must flush sync buffer
        engine.sync_update_since = Some(Instant::now() - std::time::Duration::from_millis(500));
        assert!(engine.expire_sync_update_if_needed());
        assert!(!engine.is_sync_update_active());
        assert_eq!(get_screen_line_text(&engine, 0), "HelloSync");

        engine.process_bytes(b"\x1b[?2026$p");
        let reply_expired = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert_eq!(reply_expired, b"\x1b[?2026;2$y");

        // Resize while sync update is active must also clear sync buffer state
        engine.process_bytes(b"\x1b[?2026h");
        assert!(engine.is_sync_update_active());
        engine.resize(50, 6, 10, 20);
        assert!(!engine.is_sync_update_active());
        engine.process_bytes(b"\r\nAfterResize");
        assert_eq!(get_screen_line_text(&engine, 1), "AfterResize");
    }

    #[test]
    fn test_sync_update_esu_followed_by_bsu_keeps_sync_active_and_expires() {
        use crate::selection::get_screen_line_text;
        let mut engine = make_test_engine(40, 5);
        engine.process_bytes(b"\x1b[?2026hFRAME1");
        assert!(engine.is_sync_update_active());
        assert_eq!(get_screen_line_text(&engine, 0), "");

        // End first sync frame and immediately begin a second sync frame in the same batch
        engine.process_bytes(b"\x1b[?2026l\r\n\x1b[?2026hFRAME2");
        assert_eq!(get_screen_line_text(&engine, 0), "FRAME1");
        assert_eq!(get_screen_line_text(&engine, 1), "");
        assert!(engine.is_sync_update_active());
        assert!(engine.sync_update_remaining_ms().is_some());

        // Simulate 250ms timeout expiry: FRAME2 must flush cleanly
        engine.sync_update_since = Some(Instant::now() - std::time::Duration::from_millis(500));
        assert!(engine.expire_sync_update_if_needed());
        assert!(!engine.is_sync_update_active());
        assert_eq!(get_screen_line_text(&engine, 1), "FRAME2");
    }

    #[test]
    fn test_reset_clears_event_current_title() {
        let mut engine = make_test_engine(40, 5);
        engine.process_bytes(b"\x1b]0;DemoTitle\x07");
        assert_eq!(engine.event_proxy.events.lock().current_title, "DemoTitle");
        engine.event_proxy.events.lock().title.take();

        engine.reset();
        assert_eq!(engine.event_proxy.events.lock().current_title, "");
        assert_eq!(
            engine.event_proxy.events.lock().title.take(),
            Some(String::new())
        );

        engine.process_bytes(b"\x1b]0;Title2\x07\x1bc");
        assert_eq!(engine.event_proxy.events.lock().current_title, "");
    }

    #[test]
    fn test_graphics_queries_da1_csi16t_and_xtsmgraphics() {
        let mut engine = make_test_engine(80, 24);
        engine.process_bytes(b"\x1b[c");
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?62;4;22c"
        );
        engine.process_bytes(b"\x1b[16t");
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[6;20;10t"
        );
        engine.process_bytes(b"\x1b[?1;1;0S");
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?1;0;1024S"
        );
        engine.process_bytes(b"\x1b[?2;1;0S");
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?2;0;800;480S"
        );
    }

    #[test]
    fn test_kitty_inside_sync_update_and_scrollback_tracking() {
        let mut engine = make_test_engine(20, 4);
        // 2x2 RGBA kitty image inside CSI ?2026h ... ?2026l placed at row 2, col 5 (1-based)
        let seq = b"\x1b[?2026h\x1b[2;5H\x1b_Ga=T,f=32,s=2,v=2,c=2,r=1,i=11,C=1;AAAAAP//AAD///8AAAAAAQ==\x1b\\\x1b[?2026l";
        engine.process_bytes(seq);
        assert!(!engine.is_sync_update_active());
        assert!(engine.has_visible_graphics());
        let mut out = Vec::new();
        assert_eq!(
            engine.graphics.collect_visible_placements(
                engine.is_alt_screen(),
                engine.viewport_abs_top(),
                engine.rows as i32,
                &mut out
            ),
            1
        );
        assert_eq!(out[3], 1); // rel_row = 1 (0-based)
        assert_eq!(out[4], 4); // col = 4 (0-based)

        // Scroll primary screen down by 1 line: placement moves up to rel_row = 0
        engine.process_bytes(b"\x1b[4;1H\r\n");
        assert_eq!(
            engine.graphics.collect_visible_placements(
                engine.is_alt_screen(),
                engine.viewport_abs_top(),
                engine.rows as i32,
                &mut out
            ),
            1
        );
        assert_eq!(out[3], 0);
    }

    #[test]
    fn test_incomplete_graphics_chunk_does_not_mark_visible_change() {
        use base64::Engine as _;
        let mut engine = make_test_engine(40, 10);
        let px = [255u8, 0, 0, 255];
        let b64 = base64::engine::general_purpose::STANDARD.encode(px);
        let full = format!("\x1b_Ga=T,f=32,s=1,v=1,c=1,r=1,i=20;{b64}\x1b\\");
        let bytes = full.as_bytes();
        let split = bytes.len() / 2;

        // First half is still inside ApcKitty -> no screen change yet
        assert!(!engine.process_bytes_visible_change(&bytes[..split]));
        assert!(!engine.has_visible_graphics());

        // Second half completes the Kitty APC -> visible change and placement registered
        assert!(engine.process_bytes_visible_change(&bytes[split..]));
        assert!(engine.has_visible_graphics());
    }

    #[test]
    fn test_incremental_sync_update_scan_with_split_esu() {
        let mut engine = make_test_engine(40, 10);
        // Enter BSU (nothing before BSU, "Hello " buffered inside sync_buffer -> not visible yet)
        assert!(!engine.process_bytes_visible_change(b"\x1b[?2026hHello "));
        assert!(engine.is_sync_update_active());
        // Feed buffered data ending mid-ESU (\x1b[?20)
        assert!(!engine.process_bytes_visible_change(b"World\x1b[?20"));
        assert!(engine.is_sync_update_active());
        // Complete ESU (26l)
        assert!(engine.process_bytes_visible_change(b"26l"));
        assert!(!engine.is_sync_update_active());
        let line0 = crate::selection::get_screen_line_text(&engine, 0);
        assert!(line0.starts_with("Hello World"));
    }

    #[test]
    fn test_ris_reset_keeps_fresh_parser_and_interceptor_state() {
        let mut engine = make_test_engine(40, 10);
        // Feed partial CSI then RIS (\x1bc) followed by normal text
        engine.process_bytes(b"\x1b[31mred\x1bcplain");
        assert_eq!(crate::selection::get_screen_line_text(&engine, 0), "plain");

        // RIS followed by split CSI and split UTF-8 across chunks must preserve post-RIS state
        engine.process_bytes(b"\x1bc\x1b[3");
        engine.process_bytes(b"1mA\xe4\xb8");
        engine.process_bytes(b"\xad");
        assert_eq!(crate::selection::get_screen_line_text(&engine, 0), "A中");
    }

    #[test]
    fn test_nested_sync_update_and_split_bsu_shared_flag() {
        let mut engine = make_test_engine(40, 5);
        let sync_flag = Arc::new(AtomicBool::new(false));
        engine.shared_sync_active = Some(sync_flag.clone());
        // Nested BSU inside outer BSU..ESU must drain cleanly at outer ESU
        engine.process_bytes(b"\x1b[?2026h\x1b[?2026hNestedOK\x1b[?2026l");
        assert!(!engine.is_sync_update_active());
        assert_eq!(crate::selection::get_screen_line_text(&engine, 0), "NestedOK");

        // Split BSU across chunks must update shared_sync_active
        engine.process_bytes(b"\x1b[?20");
        engine.process_bytes(b"26h");
        assert!(engine.is_sync_update_active());
        assert!(sync_flag.load(Ordering::Acquire));
        engine.process_bytes(b"\x1b[?2026l");
        assert!(!sync_flag.load(Ordering::Acquire));
    }

    #[test]
    fn test_scroll_up_clamps_lines_to_screen_height() {
        let mut engine = make_test_engine(20, 4);
        engine.clear_scroll_counter();
        engine.process_bytes(b"\x1b[1000S");
        assert!(engine.scroll_counter <= 4);
        assert!(engine.primary_scroll_total <= 4);
    }

    #[test]
    fn test_full_scrollback_auto_wrap_and_partial_scroll_region_counting() {
        let mut engine = make_test_engine(5, 4); // transcript_rows clamped to 100
        engine.set_auto_scroll_disabled(true);
        // Fill scrollback past 100 lines
        for i in 0..115 {
            engine.process_bytes(format!("L{i:03}\r\n").as_bytes());
        }
        engine.clear_scroll_counter();
        let prev_total = engine.primary_scroll_total;
        // Now write 6 chars on bottom row to trigger auto-wrap scroll while history is full
        engine.process_bytes(b"123456");
        assert!(
            engine.scroll_counter >= 1 && engine.primary_scroll_total > prev_total,
            "expected wrap scroll to increment counters when history is full"
        );

        // Partial scroll region 1..2 should NOT count newline on row 3 (below region)
        engine.process_bytes(b"\x1b[1;2r\x1b[4;1H");
        engine.clear_scroll_counter();
        engine.process_bytes(b"\n");
        assert_eq!(engine.scroll_counter, 0);
    }

    #[test]
    fn test_resize_flushes_pending_sync_update_bytes() {
        let mut engine = make_test_engine(20, 5);
        engine.process_bytes(b"\x1b[?2026hBufferedBeforeResize");
        assert!(engine.is_sync_update_active());
        engine.resize(30, 8, 10, 20);
        assert!(!engine.is_sync_update_active());
        assert_eq!(
            crate::selection::get_screen_line_text(&engine, 0),
            "BufferedBeforeResize"
        );
    }

    #[test]
    fn test_cursor_style_and_transcript_rows_config_updates() {
        let mut engine = make_test_engine(20, 5);
        let initial_ver = engine.snapshot_version;
        assert_eq!(engine.cursor_style_code(), 0);

        // Switching default cursor style to Bar updates effective style and bumps snapshot version
        assert_eq!(engine.set_cursor_style_code(2, false), 2);
        assert_eq!(engine.cursor_style_code(), 2);
        assert!(engine.snapshot_version > initial_ver);

        // Pending events / dirty flags must not be polluted by apply_term_config
        assert!(engine.event_proxy.events.lock().title.is_none());
        assert!(!engine.event_proxy.flags.urgent_dirty.load(Ordering::Acquire));

        // DECSCUSR 4 (steady underline) overrides default Bar
        engine.process_bytes(b"\x1b[4 q");
        assert_eq!(engine.cursor_style_code(), 1);

        // Changing default with clear_override=false keeps active DECSCUSR override,
        // until DECSCUSR 0 resets to the new default (Block)
        assert_eq!(engine.set_cursor_style_code(0, false), 1);
        engine.process_bytes(b"\x1b[0 q");
        assert_eq!(engine.cursor_style_code(), 0);

        // DECSCUSR 6 (steady bar), then clear_override=true forces immediate switch to Underline (1)
        engine.process_bytes(b"\x1b[6 q");
        assert_eq!(engine.cursor_style_code(), 2);
        assert_eq!(engine.set_cursor_style_code(1, true), 1);
        assert_eq!(engine.cursor_style_code(), 1);

        // Verify bell/screen_dirty flags are not drained by config updates
        engine.event_proxy.flags.screen_dirty.store(true, Ordering::Release);
        engine.event_proxy.flags.bell_count.store(2, Ordering::Release);
        let ver_before_rows = engine.snapshot_version;
        engine.set_transcript_rows(5000);
        assert!(engine.snapshot_version > ver_before_rows);
        assert!(engine.event_proxy.flags.screen_dirty.load(Ordering::Acquire));
        assert_eq!(engine.event_proxy.flags.bell_count.load(Ordering::Acquire), 2);
        assert!(engine.event_proxy.events.lock().title.is_none());
    }

    #[test]
    fn test_title_and_color_dedup_suppresses_spurious_dirty_flags() {
        let mut engine = make_test_engine(40, 5);

        // First title change sets metadata_dirty (never urgent_dirty)
        engine.process_bytes(b"\x1b]0;build\x07");
        assert!(engine.event_proxy.flags.metadata_dirty.swap(false, Ordering::AcqRel));
        assert!(!engine.event_proxy.flags.urgent_dirty.load(Ordering::Acquire));
        assert_eq!(engine.event_proxy.events.lock().title.take(), Some("build".to_string()));

        // Identical title sequence is deduplicated completely
        engine.process_bytes(b"\x1b]0;build\x07");
        assert!(!engine.event_proxy.flags.metadata_dirty.load(Ordering::Acquire));
        assert!(!engine.event_proxy.flags.urgent_dirty.load(Ordering::Acquire));
        assert!(engine.event_proxy.events.lock().title.is_none());

        // Setting the same palette color twice only marks dirty on the first change
        engine.process_bytes(b"\x1b]4;2;#112233\x07");
        assert!(engine.event_proxy.flags.colors_dirty.swap(false, Ordering::AcqRel));
        assert!(engine.event_proxy.flags.metadata_dirty.swap(false, Ordering::AcqRel));
        assert!(!engine.event_proxy.flags.urgent_dirty.load(Ordering::Acquire));

        engine.process_bytes(b"\x1b]4;2;#112233\x07");
        assert!(!engine.event_proxy.flags.colors_dirty.load(Ordering::Acquire));
        assert!(!engine.event_proxy.flags.metadata_dirty.load(Ordering::Acquire));
    }

    #[test]
    fn test_aborted_csi_and_osc_do_not_strand_vte_parser() {
        use crate::selection::get_screen_line_text;
        let mut engine = make_test_engine(40, 5);
        // Aborted CSI interrupted by Kitty APC, then unterminated OSC interrupted by Kitty APC, then text
        let payload = b"\x1b[\x1b_Ga=t,f=32,s=1,v=1,i=1;AAAA\x1b\\Hello\x1b]9;msg\x1b_Ga=t,f=32,s=1,v=1,i=2;BBBB\x1b\\World";
        engine.process_bytes(payload);
        assert_eq!(get_screen_line_text(&engine, 0), "HelloWorld");
    }

    #[test]
    fn test_focus_reporting_and_kitty_keyboard_modes() {
        let mut engine = make_test_engine(40, 5);
        assert!(!engine.is_focus_reporting());
        assert_eq!(engine.kitty_keyboard_flags(), 0);

        engine.process_bytes(b"\x1b[?1004h");
        assert!(engine.is_focus_reporting());
        engine.process_bytes(b"\x1b[?1004l");
        assert!(!engine.is_focus_reporting());

        engine.process_bytes(b"\x1b[>1u");
        assert_eq!(engine.kitty_keyboard_flags() & 1, 1);
        engine.process_bytes(b"\x1b[<u");
        assert_eq!(engine.kitty_keyboard_flags(), 0);
    }

    #[test]
    fn test_osc7_cwd_percent_decode() {
        let mut engine = make_test_engine(40, 5);
        engine.process_bytes(b"\x1b]7;file://localhost/data/my%20dir/sub%2B1\x07");
        assert_eq!(
            engine.event_proxy.events.lock().osc7_cwd.as_deref(),
            Some("/data/my dir/sub+1")
        );

        // Identical OSC 7 sequence is deduplicated
        let _ = engine.event_proxy.events.lock().osc7_cwd.take();
        engine.process_bytes(b"\x1b]7;file://localhost/data/my%20dir/sub%2B1\x1b\\");
        assert!(engine.event_proxy.events.lock().osc7_cwd.is_none());
    }

    #[test]
    fn test_osc9_4_progress_and_notifications() {
        let mut engine = make_test_engine(40, 5);
        engine.process_bytes(b"\x1b]9;4;1;65\x07");
        {
            let ev = engine.event_proxy.events.lock();
            assert_eq!(ev.progress_state, 1);
            assert_eq!(ev.progress_value, 65);
        }

        engine.process_bytes(b"\x1b]9;4;0\x1b\\");
        {
            let ev = engine.event_proxy.events.lock();
            assert_eq!(ev.progress_state, 0);
            assert_eq!(ev.progress_value, 0);
        }

        engine.process_bytes(b"\x1b]9;Build finished\x07");
        assert_eq!(
            engine.event_proxy.events.lock().notification.take(),
            Some((String::new(), "Build finished".to_string()))
        );

        engine.process_bytes(b"\x1b]777;notify;Cargo;Compiled ok\x1b\\");
        assert_eq!(
            engine.event_proxy.events.lock().notification.take(),
            Some(("Cargo".to_string(), "Compiled ok".to_string()))
        );
    }

    #[test]
    fn test_osc133_prompt_markers_and_jump() {
        let mut engine = make_test_engine(20, 4);
        engine.process_bytes(b"\x1b]133;A\x07$ cmd1\r\n");
        for _ in 0..8 {
            engine.process_bytes(b"output line\r\n");
        }
        engine.process_bytes(b"\x1b]133;A\x07$ cmd2\r\n");
        for _ in 0..8 {
            engine.process_bytes(b"more output\r\n");
        }
        engine.process_bytes(b"\x1b]133;A\x07$ cmd3");

        let up1 = engine.jump_to_prompt(0, -1).expect("up1");
        assert!(up1 < 0);
        let up2 = engine.jump_to_prompt(up1, -1).expect("up2");
        assert!(up2 < up1);
        let down1 = engine.jump_to_prompt(up2, 1).expect("down1");
        assert_eq!(down1, up1);
    }

    #[test]
    fn test_bold_as_bright_toggle() {
        let mut engine = make_test_engine(10, 2);
        engine.process_bytes(b"\x1b[1;31mX\x1b[0m");
        let mut buf = vec![0u8; 4096];
        let n1 = crate::snapshot::write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert!(n1 >= 76);
        let fg_bright = u32::from_ne_bytes(buf[(16 + 2) * 4..(16 + 2) * 4 + 4].try_into().unwrap());

        engine.set_bold_as_bright(false);
        let n2 = crate::snapshot::write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert!(n2 >= 76);
        let fg_normal = u32::from_ne_bytes(buf[(16 + 2) * 4..(16 + 2) * 4 + 4].try_into().unwrap());
        assert_eq!(fg_bright, engine.merged_palette[9]);
        assert_eq!(fg_normal, engine.merged_palette[1]);
    }

    #[test]
    fn test_kitty_unicode_placeholders_grid_merge_crop_and_snapshot_mask() {
        use base64::engine::general_purpose::STANDARD;
        use base64::Engine as _;
        use crate::graphics::kitty::KITTY_DIACRITICS;
        use crate::snapshot::{EXTRA_FLAG_HAS_GRAPHICS, HEADER_BYTES};

        let mut engine = make_test_engine(12, 5);
        // 8x4 RGBA image with 32-bit image_id = (2 << 24) | 0x010203, placement_id = 5, c=4, r=2
        let image_id: u32 = (2u32 << 24) | 0x010203;
        let px = vec![0xAAu8; 8 * 4 * 4];
        let b64 = STANDARD.encode(&px);
        let cmd = format!(
            "\x1b_Ga=T,U=1,f=32,s=8,v=4,c=4,r=2,i={image_id},p=5,q=2;{b64}\x1b\\"
        );
        engine.process_bytes(cmd.as_bytes());
        assert!(!engine.has_visible_graphics()); // No placeholder cells yet

        let d = |idx: usize| char::from_u32(KITTY_DIACRITICS[idx]).unwrap();
        // Write 2x2 RIGHT HALF (ph_col 2..4, ph_row 0..2) at screen (col=3, row=1) with implicit continuation!
        // FG truecolor = (1, 2, 3), SGR 58 underline color indexed = 5, 3rd diacritic MSB = d(2)
        let mut seq = String::new();
        seq.push_str("\x1b[2;4H"); // 1-based row 2, col 4 => (rel_row=1, col=3)
        seq.push_str("\x1b[38;2;1;2;3m\x1b[58;5;5m");
        // Row 0, col 2 (explicit r=0, c=2, msb=2) + implicit continuation col 3 (no diacritics)
        seq.push('\u{10EEEE}');
        seq.push(d(0));
        seq.push(d(2));
        seq.push(d(2));
        seq.push('\u{10EEEE}');
        // Row 1, col 2 (explicit r=1, c=2, msb=2) + implicit continuation col 3
        seq.push_str("\x1b[3;4H");
        seq.push('\u{10EEEE}');
        seq.push(d(1));
        seq.push(d(2));
        seq.push(d(2));
        seq.push('\u{10EEEE}');
        seq.push_str("\x1b[0m");

        engine.process_bytes(seq.as_bytes());
        assert!(engine.has_visible_graphics());

        // Verify snapshot masks U+10EEEE to space and sets EXTRA_FLAG_HAS_GRAPHICS
        let mut snap = vec![0u8; 8192];
        let _ = crate::snapshot::write_viewport_snapshot(&mut engine, &mut snap).unwrap();
        let extra_flags = u32::from_le_bytes(snap[60..64].try_into().unwrap());
        assert_ne!(extra_flags & EXTRA_FLAG_HAS_GRAPHICS, 0);
        let cell_idx = 12 + 3; // row 1, col 3
        let cp = u32::from_le_bytes(
            snap[HEADER_BYTES + cell_idx * 16..HEADER_BYTES + cell_idx * 16 + 4]
                .try_into()
                .unwrap(),
        );
        assert_eq!(cp, ' ' as u32);
        // Combining table count should be 0 because placeholder diacritics were stripped
        assert_eq!(u32::from_le_bytes(snap[52..56].try_into().unwrap()), 0);

        // Verify collect_visible_placements merged 2x2 into 1 placement with right-half source crop!
        let mut placements = Vec::new();
        let count = engine.collect_visible_placements(&mut placements);
        assert_eq!(count, 1);
        assert_eq!(placements[0], image_id as i32);
        assert_eq!(placements[3], 1); // rel_row
        assert_eq!(placements[4], 3); // col
        assert_eq!(placements[5], 2); // cols
        assert_eq!(placements[6], 2); // rows
        assert_eq!(placements[9], 4); // src_x = half of 8px
        assert_eq!(placements[10], 0); // src_y = 0
        assert_eq!(placements[11], 4); // src_w = 4px (right half)
        assert_eq!(placements[12], 4); // src_h = 4px (full height)
    }

    #[test]
    fn test_kitty_unicode_placeholders_uneven_side_by_side_merge_and_z_sort() {
        use base64::engine::general_purpose::STANDARD;
        use base64::Engine as _;
        use crate::graphics::kitty::KITTY_DIACRITICS;

        let mut engine = make_test_engine(12, 5);
        let px = STANDARD.encode(vec![0xFFu8; 4 * 4 * 4]);
        // Regular placement (id=1) at z=-1
        engine.process_bytes(
            format!("\x1b_Ga=T,f=32,s=4,v=4,c=2,r=1,i=1,z=-1,C=1,q=2;{px}\x1b\\").as_bytes(),
        );
        // Virtual placement A (id=2): 2x3 at z=2 (tall, left side)
        engine.process_bytes(
            format!("\x1b_Ga=T,U=1,f=32,s=4,v=4,c=2,r=3,i=2,z=2,q=2;{px}\x1b\\").as_bytes(),
        );
        // Virtual placement B (id=3): 2x1 at z=-5 (short, right side of A on row 0 only)
        engine.process_bytes(
            format!("\x1b_Ga=T,U=1,f=32,s=4,v=4,c=2,r=1,i=3,z=-5,q=2;{px}\x1b\\").as_bytes(),
        );

        let d = |idx: usize| char::from_u32(KITTY_DIACRITICS[idx]).unwrap();
        let mut seq = String::new();
        // Row 0: A (cols 0..2) and B (cols 5..7)
        seq.push_str(&format!(
            "\x1b[1;1H\x1b[38;5;2m\u{10EEEE}{}\u{10EEEE}\x1b[1;6H\x1b[38;5;3m\u{10EEEE}{}\u{10EEEE}",
            d(0), d(0)
        ));
        // Row 1: A only (cols 0..2)
        seq.push_str(&format!("\x1b[2;1H\x1b[38;5;2m\u{10EEEE}{}\u{10EEEE}", d(1)));
        // Row 2: A only (cols 0..2) — previously broke because B ended at row 1!
        seq.push_str(&format!("\x1b[3;1H\x1b[38;5;2m\u{10EEEE}{}\u{10EEEE}\x1b[0m", d(2)));
        engine.process_bytes(seq.as_bytes());

        let mut placements = Vec::new();
        let count = engine.collect_visible_placements(&mut placements);
        assert_eq!(count, 3, "A must merge into a single 2x3 rect, not split across rows");
        // Verify strict ascending z_index order: B (-5), regular 1 (-1), A (2)
        assert_eq!(placements[0], 3);
        assert_eq!(placements[13], -5);
        assert_eq!(placements[PLACEMENT_STRIDE_INTS], 1);
        assert_eq!(placements[PLACEMENT_STRIDE_INTS + 13], -1);
        assert_eq!(placements[2 * PLACEMENT_STRIDE_INTS], 2);
        assert_eq!(placements[2 * PLACEMENT_STRIDE_INTS + 6], 3); // A merged to full 3 rows!
        assert_eq!(placements[2 * PLACEMENT_STRIDE_INTS + 13], 2);
    }

    #[test]
    fn test_apply_term_config_preserves_kitty_keyboard() {
        let mut engine = make_test_engine(80, 24);
        engine.set_cursor_style_code(2, false);
        engine.set_transcript_rows(5000);
        engine.process_bytes(b"\x1b[>1u");
        assert_eq!(engine.kitty_keyboard_flags(), 1);

        engine.set_cursor_style_code(1, false);
        engine.set_transcript_rows(6000);
        assert_eq!(
            engine.kitty_keyboard_flags(),
            1,
            "apply_term_config must preserve kitty_keyboard mode across cursor/transcript updates"
        );
    }

    #[test]
    fn test_sync_update_answers_mid_frame_query_without_stalling() {
        use crate::snapshot::{write_viewport_snapshot, CELL_BYTES, HEADER_BYTES};

        let mut engine = make_test_engine(10, 2);
        engine.process_bytes(b"OLD");
        engine.process_bytes(b"\x1b[?2026h\x1b[HNEW\x1b[?2026$p");

        let reply = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert_eq!(
            reply, b"\x1b[?2026;1$y",
            "mid-frame DECRQM query must be answered immediately without waiting for ESU"
        );
        assert!(engine.is_sync_update_active());

        let mut buf = vec![0u8; HEADER_BYTES + 10 * 2 * CELL_BYTES + 64];
        write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            'O' as u32,
            "frozen snapshot must keep pre-update frame while sync update is active"
        );

        engine.process_bytes(b"\x1b[?2026l");
        assert!(!engine.is_sync_update_active());
        write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            'N' as u32
        );
    }

    #[test]
    fn test_rapid_blink_with_sgr58_preserves_underline_color() {
        use crate::snapshot::{write_viewport_snapshot, CELL_BYTES, HEADER_BYTES};

        let mut engine = make_test_engine(10, 2);
        // SGR 6 (rapid blink) + SGR 58 (RGB underline color), in both orders
        engine.process_bytes(b"\x1b[6;4;58:2::12:34:56mX\x1b[0m\x1b[4;58:2::12:34:56;6mY\x1b[0m");

        let base_bytes = HEADER_BYTES + 10 * 2 * CELL_BYTES;
        let mut buf = vec![0u8; base_bytes + 64];
        let written = write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        let ucolor_count = u32::from_le_bytes(buf[base_bytes..base_bytes + 4].try_into().unwrap());
        assert_eq!(ucolor_count, 2);
        assert_eq!(written, base_bytes + 4 + 2 * 8);
        for idx in 0..2 {
            let off = base_bytes + 4 + idx * 8;
            let cell_idx = u32::from_le_bytes(buf[off..off + 4].try_into().unwrap());
            let u_argb = u32::from_le_bytes(buf[off + 4..off + 8].try_into().unwrap());
            assert_eq!(cell_idx, idx as u32);
            assert_eq!(u_argb, 0xFF0C2238);
        }
    }

    #[test]
    fn test_xtversion_and_xtgettcap_queries() {
        let mut engine = make_test_engine(80, 24);
        engine.process_bytes(b"\x1b[>q");
        let xtver = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert_eq!(
            String::from_utf8_lossy(&xtver),
            format!("\x1bP>|termux-geka {}\x1b\\", env!("CARGO_PKG_VERSION"))
        );

        // RGB (524742), TN (544e), Smulx (536d756c78), FOO (464f4f)
        engine.process_bytes(b"\x1bP+q524742;544e;536d756c78;464f4f\x1b\\");
        let tcap = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        let tcap_str = String::from_utf8(tcap).expect("utf8 xtgettcap");
        assert!(tcap_str.contains("\x1bP1+r524742\x1b\\"), "RGB should be supported: {tcap_str:?}");
        assert!(
            tcap_str.contains(&format!("\x1bP1+r544e={}\x1b\\", encode_hex_bytes(b"xterm-256color"))),
            "TN should return xterm-256color: {tcap_str:?}"
        );
        assert!(
            tcap_str.contains(&format!("\x1bP1+r536d756c78={}\x1b\\", encode_hex_bytes(b"\x1b[4:%p1%dm"))),
            "Smulx should be returned: {tcap_str:?}"
        );
        assert!(tcap_str.contains("\x1bP0+r464f4f\x1b\\"), "unknown cap FOO should be rejected: {tcap_str:?}");
    }

    #[test]
    fn test_dec_2027_and_dec_2031_color_scheme_sync() {
        let mut engine = make_test_engine(40, 10);
        // DEC 2027 DECRQM off -> enable -> on
        engine.process_bytes(b"\x1b[?2027$p");
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?2027;2$y"
        );
        engine.process_bytes(b"\x1b[?2027h\x1b[?2027$p");
        assert!(engine.grapheme_cluster_mode);
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?2027;1$y"
        );

        // DEC 2031 + CSI ? 996 n
        engine.process_bytes(b"\x1b[?2031h\x1b[?2031$p");
        assert!(engine.color_scheme_mode);
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?2031;1$y"
        );

        // Default bg is black (dark) -> 997;1n
        engine.process_bytes(b"\x1b[?996n");
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?997;1n"
        );

        // Flip base palette background to white (light) -> automatic push 997;2n
        let mut light_pal = engine.base_palette;
        light_pal[257] = 0xFFFFFFFF;
        engine.set_base_palette(&light_pal);
        assert_eq!(
            std::mem::take(&mut engine.event_proxy.events.lock().pty_writes),
            b"\x1b[?997;2n"
        );
    }

    #[test]
    fn test_osc133_command_blocks_extract_last_output_and_background_notify() {
        let mut engine = make_test_engine(40, 6);
        engine.process_bytes(
            b"\x1b]133;A\x07$ ls\r\n\x1b]133;C\x07alpha.txt\r\nbeta.txt\r\n\x1b]133;D;0\x07\x1b]133;A\x07$ ",
        );
        assert_eq!(
            engine.extract_last_command_output().as_deref(),
            Some("alpha.txt\nbeta.txt")
        );

        // Simulate long-running background command completing with non-zero exit
        engine.set_foreground(false);
        engine.process_bytes(b"\x1b]133;C\x07");
        if let Some(last) = engine.command_blocks.back_mut() {
            last.started_at = Some(Instant::now() - std::time::Duration::from_secs(12));
        }
        engine.process_bytes(b"\x1b]133;D;2\x07");
        let notif = engine.event_proxy.events.lock().notification.take().expect("auto notify");
        assert_eq!(notif.0, "Command failed (exit 2)");
        assert!(notif.1.contains("Completed in"));
    }

    #[test]
    fn test_osc99_kitty_notifications_chunked_and_base64() {
        use base64::engine::general_purpose::STANDARD;
        use base64::Engine as _;

        let mut engine = make_test_engine(40, 4);
        let b64_body = STANDARD.encode("Build succeeded");
        let seq = format!(
            "\x1b]99;i=job1:p=title:d=0;Cargo\x1b\\\x1b]99;i=job1:p=body:e=1:d=1;{b64_body}\x1b\\"
        );
        engine.process_bytes(seq.as_bytes());
        let notif = engine.event_proxy.events.lock().notification.take().expect("osc99 notif");
        assert_eq!(notif.0, "Cargo");
        assert_eq!(notif.1, "Build succeeded");
    }

    #[test]
    fn test_prefix_before_bsu_bumps_snapshot_version_and_marks_dirty() {
        let mut engine = make_test_engine(20, 4);
        let ver_before = engine.snapshot_version;
        engine.event_proxy.flags.screen_dirty.store(false, Ordering::SeqCst);

        let visible = engine.process_bytes_visible_change(b"Visible\x1b[?2026hBuffered");
        assert!(visible, "prefix before BSU must report visible change");
        assert!(engine.is_sync_update_active());
        assert_ne!(
            engine.snapshot_version, ver_before,
            "prefix before BSU must bump snapshot_version so versioned snapshots redraw"
        );
        assert!(engine.event_proxy.flags.screen_dirty.load(Ordering::Acquire));

        let mut buf = vec![0u8; 4096];
        let snap = crate::snapshot::write_viewport_snapshot_if_changed(
            &mut engine,
            &mut buf,
            ver_before,
        )
        .unwrap();
        assert!(snap.is_some(), "versioned snapshot must not skip prefix before BSU");
        assert_eq!(
            u32::from_le_bytes(buf[crate::snapshot::HEADER_BYTES..crate::snapshot::HEADER_BYTES + 4].try_into().unwrap()),
            'V' as u32
        );
    }

    #[test]
    fn test_tail_bsu_sync_breaking_query_and_split_esu_holdback() {
        let mut engine = make_test_engine(40, 4);
        // Enter sync mode, then send ESU followed immediately by a second BSU containing a query + partial ESU prefix
        engine.process_bytes(b"\x1b[?2026hF1");
        engine.process_bytes(b"\x1b[?2026l\x1b[?2026hF2\x1b[?996n\x1b[?202");
        assert!(engine.is_sync_update_active());
        let reply = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert_eq!(
            reply, b"\x1b[?997;1n",
            "query inside tail BSU must flush immediately without stalling for 250ms"
        );

        // Arriving ESU suffix must complete cleanly because partial ESU prefix was held back
        engine.process_bytes(b"6l");
        assert!(
            !engine.is_sync_update_active(),
            "split ESU after mid-BSU query flush must still terminate sync mode"
        );
    }

    #[test]
    fn test_clear_screen_all_updates_scroll_accounting_and_saved_prunes_stale_blocks() {
        let mut engine = make_test_engine(40, 5);
        engine.process_bytes(
            b"\x1b]133;A\x07$ echo hi\r\n\x1b]133;C\x07hi\r\n\x1b]133;D;0\x07\x1b]133;A\x07$ ",
        );
        let hist_before = engine.term.grid().history_size();
        engine.clear_scroll_counter();

        // CSI 2 J on primary screen scrolls non-empty viewport rows into scrollback
        engine.process_bytes(b"\x1b[2J\x1b[H");
        let hist_after = engine.term.grid().history_size();
        let scrolled = hist_after - hist_before;
        assert!(scrolled > 0);
        assert_eq!(engine.scroll_counter as usize, scrolled);
        assert_eq!(engine.primary_scroll_total as usize, scrolled);
        // OSC 133 output extraction still finds "hi" in scrollback after CSI 2 J
        assert_eq!(engine.extract_last_command_output().as_deref(), Some("hi"));

        // CSI 3 J clears scrollback; stale command blocks must not falsely extract screen row 0
        engine.process_bytes(b"fresh_row_0");
        engine.process_bytes(b"\x1b[3J");
        assert_eq!(engine.term.grid().history_size(), 0);
        assert_eq!(engine.extract_last_command_output(), None);
    }

    #[test]
    fn test_set_scrolling_region_clamps_bottom_after_comparison() {
        let mut engine = make_test_engine(20, 4);
        // CSI 4;10r: top=4 < raw_bottom=10 is valid in alacritty_terminal, clamping to lines 3..4
        engine.process_bytes(b"\x1b[4;10r");
        assert_eq!(engine.scroll_region_top, 3);
        assert_eq!(engine.scroll_region_bottom, 4);
    }

    #[test]
    fn test_sync_buffer_shrinks_after_large_frame() {
        let mut engine = make_test_engine(40, 4);
        engine.process_bytes(b"\x1b[?2026h");
        let big = vec![b'A'; 128 * 1024];
        engine.process_bytes(&big);
        assert!(engine.sync_buffer.capacity() >= 128 * 1024);
        engine.process_bytes(b"\x1b[?2026l");
        assert!(
            engine.sync_buffer.capacity() <= 65_536,
            "sync_buffer capacity should shrink after large sync frame completes"
        );
    }

    #[test]
    fn test_nested_bsu_query_flush_does_not_strand_vte_sync_or_split_esu() {
        let mut engine = make_test_engine(40, 4);
        // Nested BSU inside an active sync frame before a DSR query and a split ESU prefix
        engine.process_bytes(b"\x1b[?2026h\x1b[?2026hBody\x1b[6n\x1b[?202");
        assert!(engine.is_sync_update_active());
        assert!(
            !engine.parser.sync_timeout().pending_timeout(),
            "nested BSU must not leave vte in internal sync mode after query flush"
        );
        let reply = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert_eq!(
            reply, b"\x1b[1;5R",
            "DSR query after nested BSU must be answered immediately without stalling"
        );

        // Arriving ESU suffix must complete cleanly with held-back prefix
        engine.process_bytes(b"6l");
        assert!(
            !engine.is_sync_update_active(),
            "split ESU suffix must terminate sync mode after nested BSU query flush"
        );
    }

    #[test]
    fn test_sync_breaking_queries_cover_kitty_reordered_keys_xtsmgraphics_and_split_osc() {
        let mut engine = make_test_engine(40, 4);
        // Reordered Kitty graphics query (a=q not first key), split across two chunks
        engine.process_bytes(b"\x1b[?2026h\x1b_Gi=31,s=1,v=1,a=q,t=d,f=24;");
        assert!(
            engine.event_proxy.events.lock().pty_writes.is_empty(),
            "incomplete Kitty query should wait for ST before flushing"
        );
        engine.process_bytes(b"AAAA\x1b\\");
        let kitty_reply = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert!(
            kitty_reply.starts_with(b"\x1b_Gi=31;"),
            "complete reordered Kitty query inside BSU must reply immediately, got {:?}",
            String::from_utf8_lossy(&kitty_reply)
        );

        // XTSMGRAPHICS query inside same sync frame
        engine.process_bytes(b"\x1b[?2;1;0S");
        let sixel_reply = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert!(
            sixel_reply.starts_with(b"\x1b[?2;0;"),
            "XTSMGRAPHICS inside BSU must reply immediately, got {:?}",
            String::from_utf8_lossy(&sixel_reply)
        );

        // Split OSC 12 cursor color query terminated by BEL
        engine.process_bytes(b"\x1b]12;?");
        assert!(engine.event_proxy.events.lock().pty_writes.is_empty());
        engine.process_bytes(b"\x07");
        let osc12_reply = std::mem::take(&mut engine.event_proxy.events.lock().pty_writes);
        assert!(
            osc12_reply.starts_with(b"\x1b]12;rgb:"),
            "split OSC 12 query inside BSU must reply immediately, got {:?}",
            String::from_utf8_lossy(&osc12_reply)
        );
        engine.process_bytes(b"\x1b[?2026l");
        assert!(!engine.is_sync_update_active());
    }

    #[test]
    fn test_csi_3j_preserves_in_progress_command_block_and_alt_screen_guards_extract() {
        let mut engine = make_test_engine(40, 5);
        // Simulate `clear && echo hello`: CSI 2 J + CSI 3 J occur BETWEEN 133;C and 133;D
        engine.process_bytes(b"\x1b]133;A\x07$ clear && echo hello\r\n\x1b]133;C\x07");
        engine.process_bytes(b"\x1b[H\x1b[2J\x1b[3J");
        engine.process_bytes(b"hello\r\n\x1b]133;D;0\x07\x1b]133;A\x07$ ");

        assert_eq!(
            engine.extract_last_command_output().as_deref(),
            Some("hello"),
            "in-progress command block must survive CSI 3 J (clear) and extract output after clear"
        );

        // Entering alt screen must not leak alt-screen cells via extract_last_command_output
        engine.process_bytes(b"\x1b[?1049hALT SCREEN CONTENT");
        assert_eq!(
            engine.extract_last_command_output(),
            None,
            "extract_last_command_output must return None while alt screen is active"
        );
        engine.process_bytes(b"\x1b[?1049l");
        assert_eq!(engine.extract_last_command_output().as_deref(), Some("hello"));

        // Verify finished block whose exclusive output_end_row == min_abs is pruned on CSI 3 J
        engine.process_bytes(b"\x1b[2J\x1b[H\x1b[3J");
        assert_eq!(engine.extract_last_command_output(), None);
        assert!(
            engine.command_blocks.is_empty(),
            "fully evicted completed command blocks must be pruned on CSI 3 J"
        );
    }

    #[test]
    fn test_clear_below_and_clear_line_break_stale_preceding_wrapline() {
        use crate::selection::get_screen_line_text;
        use alacritty_terminal::index::{Column, Line};

        // 1. CSI 0 J at col 0 on a continuation row clears WRAPLINE on the preceding visible row
        let mut engine = make_test_engine(10, 5);
        engine.process_bytes(b"1234567890ABCD");
        assert!(
            engine.term.grid()[Line(0)][Column(9)]
                .flags
                .contains(Flags::WRAPLINE)
        );
        engine.process_bytes(b"\r\x1b[JPROMPT2");
        assert!(
            !engine.term.grid()[Line(0)][Column(9)]
                .flags
                .contains(Flags::WRAPLINE)
        );
        engine.resize(20, 5, 10, 20);
        assert_eq!(get_screen_line_text(&engine, 0), "1234567890");
        assert_eq!(get_screen_line_text(&engine, 1), "PROMPT2");

        // 2. CSI 0 J at col 0 on row 0 also clears WRAPLINE on scrollback Line(-1)
        let mut sb_engine = make_test_engine(20, 3);
        sb_engine.process_bytes(b"ABCDEFGHIJKLMNOP");
        // Shrink width to 10 so Line(0) wraps; push into scrollback by shrinking rows to 1
        sb_engine.resize(10, 1, 10, 20);
        assert!(sb_engine.term.grid().history_size() >= 1);
        assert!(
            sb_engine.term.grid()[Line(-1)][Column(9)]
                .flags
                .contains(Flags::WRAPLINE)
        );
        sb_engine.process_bytes(b"\r\x1b[JNEW");
        assert!(
            !sb_engine.term.grid()[Line(-1)][Column(9)]
                .flags
                .contains(Flags::WRAPLINE)
        );
        sb_engine.resize(20, 3, 10, 20);
        assert_eq!(get_screen_line_text(&sb_engine, 0), "ABCDEFGHIJ");
        assert_eq!(get_screen_line_text(&sb_engine, 1), "NEW");

        // 3. CSI 0 K at col > 0 on a continuation row preserves WRAPLINE on the preceding row
        let mut partial_engine = make_test_engine(10, 5);
        partial_engine.process_bytes(b"1234567890ABCD");
        partial_engine.process_bytes(b"\r\x1b[2C\x1b[KXY");
        assert!(
            partial_engine.term.grid()[Line(0)][Column(9)]
                .flags
                .contains(Flags::WRAPLINE)
        );
        partial_engine.resize(20, 5, 10, 20);
        assert_eq!(get_screen_line_text(&partial_engine, 0), "1234567890ABXY");

        // 4. CSI 2 K on a continuation row clears WRAPLINE on the preceding row
        let mut line_all_engine = make_test_engine(10, 5);
        line_all_engine.process_bytes(b"1234567890ABCD");
        line_all_engine.process_bytes(b"\r\x1b[2C\x1b[2K\rONLY2");
        assert!(
            !line_all_engine.term.grid()[Line(0)][Column(9)]
                .flags
                .contains(Flags::WRAPLINE)
        );
        line_all_engine.resize(20, 5, 10, 20);
        assert_eq!(get_screen_line_text(&line_all_engine, 0), "1234567890");
        assert_eq!(get_screen_line_text(&line_all_engine, 1), "ONLY2");
    }
}
