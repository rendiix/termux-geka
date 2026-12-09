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
    handle_iterm_osc, handle_kitty_apc, handle_sixel_dcs, GraphicsActionResult, GraphicsStore,
    PlacementEnv, StreamAction, StreamInterceptor,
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
/// Bit 15 in `alacritty_terminal::term::cell::Flags` (u16) is unused by upstream alacritty_terminal.
pub const FLAG_BLINK: Flags = Flags::from_bits_retain(0x8000);
/// Sentinel underline color value marking rapid blink (SGR 6).
/// `vte` SGR 58 only ever parses `Color::Spec` or `Color::Indexed`, never `NamedColor::Cursor`.
pub(crate) const RAPID_BLINK_SENTINEL: Color = Color::Named(ansi::NamedColor::Cursor);

#[inline]
pub fn is_cell_rapid_blink(cell: &alacritty_terminal::term::cell::Cell) -> bool {
    cell.flags.contains(FLAG_BLINK) && cell.underline_color() == Some(RAPID_BLINK_SENTINEL)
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
    // Standard 16 ANSI colors matching Termux TerminalColors::COLOR_SCHEME
    let ansi16: [u32; 16] = [
        0xFF000000, 0xFFCD0000, 0xFF00CD00, 0xFFCDCD00,
        0xFF0000EE, 0xFFCD00CD, 0xFF00CDCD, 0xFFE5E5E5,
        0xFF7F7F7F, 0xFFFF0000, 0xFF00FF00, 0xFFFFFF00,
        0xFF5C5CFF, 0xFFFF00FF, 0xFF00FFFF, 0xFFFFFFFF,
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

    // Special indices: Foreground, Background, Cursor
    c[256] = 0xFFFFFFFF;
    c[257] = 0xFF000000;
    c[258] = 0xFFA0A0A0;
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
                if data.first() == Some(&b'A') && !state.term.mode().contains(TermMode::ALT_SCREEN) {
                    let abs_row = state
                        .primary_scroll_total
                        .saturating_add(state.term.grid().cursor.point.line.0 as i64);
                    if state.prompt_markers.back().copied() != Some(abs_row) {
                        if state.prompt_markers.len() >= 512 {
                            state.prompt_markers.pop_front();
                        }
                        state.prompt_markers.push_back(abs_row);
                    }
                }
            }
            StreamAction::Osc777Notify(data) => {
                handle_osc777_payload(&state.event_proxy, &data);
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
                    let mut full_buf = std::mem::take(&mut self.state.sync_buffer);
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
                    if self.state.sync_buffer.is_empty() && self.state.sync_buffer.capacity() == 0 {
                        full_buf.clear();
                        self.state.sync_buffer = full_buf;
                    }
                } else if self.state.sync_buffer.len() >= SYNC_BUFFER_MAX_BYTES {
                    self.force_end_sync_update();
                    visible_change = true;
                }
            } else if let Some(bsu_pos) = find_subslice(remaining, BSU_SEQ) {
                if bsu_pos > 0 {
                    visible_change |= self.feed_unsynced(&remaining[..bsu_pos]);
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

    #[inline]
    pub fn has_visible_graphics(&self) -> bool {
        self.graphics.has_visible_placements(
            self.is_alt_screen(),
            self.viewport_abs_top(),
            self.rows as i32,
        )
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
        self.base_palette = *argb;
        self.sync_merged_palette();
        self.bump_snapshot_version();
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
        self.engine.term.clear_line(mode);
    }

    fn set_color(&mut self, index: usize, color: Rgb) {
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
            self.engine.event_proxy.mark_colors_dirty();
        }
    }

    fn dynamic_color_sequence(&mut self, prefix: String, index: usize, terminator: &str) {
        self.engine
            .term
            .dynamic_color_sequence(prefix, index, terminator);
    }

    fn reset_color(&mut self, index: usize) {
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
        if matches!(mode, ansi::ClearMode::Saved) {
            self.engine.term.scroll_display(Scroll::Bottom);
        }
        if matches!(mode, ansi::ClearMode::All | ansi::ClearMode::Saved) {
            self.engine
                .graphics
                .clear_screen(self.engine.is_alt_screen());
        }
        self.engine.term.clear_screen(mode);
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
            other => {
                let alt_toggle = matches!(
                    other,
                    PrivateMode::Named(NamedPrivateMode::SwapScreenAndSetRestoreCursor)
                        | PrivateMode::Unknown(47)
                        | PrivateMode::Unknown(1047)
                );
                self.engine.term.set_private_mode(other);
                if alt_toggle {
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
            other => {
                let alt_toggle = matches!(
                    other,
                    PrivateMode::Named(NamedPrivateMode::SwapScreenAndSetRestoreCursor)
                        | PrivateMode::Unknown(47)
                        | PrivateMode::Unknown(1047)
                );
                self.engine.term.unset_private_mode(other);
                if alt_toggle {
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
        let bottom_val = bottom.unwrap_or(self.engine.rows).min(self.engine.rows);
        if top_val < bottom_val {
            self.engine.scroll_region_top = top_val.saturating_sub(1);
            self.engine.scroll_region_bottom = bottom_val;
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
}
