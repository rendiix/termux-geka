use alacritty_terminal::grid::Dimensions;
use alacritty_terminal::index::{Column, Line};
use alacritty_terminal::term::cell::Flags;
use alacritty_terminal::vte::ansi::{Color, NamedColor};

use crate::engine::{EngineState, TerminalEngine};

pub const SNAPSHOT_MAGIC: u32 = 0x544D5831; // "TMX1"
pub const SNAPSHOT_VERSION: u32 = 1;
pub const HEADER_BYTES: usize = 64;
pub const CELL_BYTES: usize = 16;

// Cell flags in snapshot word1:
// bits 0..15 mirror TextStyle CHARACTER_ATTRIBUTE_*
pub const CELL_FLAG_WIDE_CHAR: u32 = 1 << 16;
pub const CELL_FLAG_WIDE_SPACER: u32 = 1 << 17;
pub const CELL_FLAG_HAS_COMBINING: u32 = 1 << 18;
pub const CELL_FLAG_FG_DEFAULT: u32 = 1 << 19;
pub const CELL_FLAG_BG_DEFAULT: u32 = 1 << 20;
pub const CELL_FLAG_BLINK_RAPID: u32 = 1 << 21;
pub const CELL_FLAG_HAS_UNDERLINE_COLOR: u32 = 1 << 22;

pub const EXTRA_FLAG_SYNC_ACTIVE: u32 = 1 << 0;
pub const EXTRA_FLAG_AUTO_SCROLL_DISABLED: u32 = 1 << 1;
pub const EXTRA_FLAG_HAS_GRAPHICS: u32 = 1 << 2;
pub const EXTRA_FLAG_HAS_UNDERLINE_COLORS: u32 = 1 << 3;

// Snapshot header mode_flags (word offset 36):
pub const SNAPSHOT_MODE_FLAG_CURSOR_VISIBLE: u32 = 1 << 0;
pub const SNAPSHOT_MODE_FLAG_ALT_SCREEN: u32 = 1 << 1;
pub const SNAPSHOT_MODE_FLAG_REVERSE_VIDEO: u32 = 1 << 2;
pub const SNAPSHOT_MODE_FLAG_MOUSE_TRACKING: u32 = 1 << 3;
pub const SNAPSHOT_MODE_FLAG_APP_CURSOR: u32 = 1 << 4;
pub const SNAPSHOT_MODE_FLAG_APP_KEYPAD: u32 = 1 << 5;
pub const SNAPSHOT_MODE_FLAG_BRACKETED_PASTE: u32 = 1 << 6;
pub const SNAPSHOT_MODE_FLAG_CURSOR_BLINK_STATE: u32 = 1 << 7;

#[inline]
fn write_u32_le(dst: &mut [u8], offset: usize, val: u32) {
    dst[offset..offset + 4].copy_from_slice(&val.to_le_bytes());
}

#[inline]
fn write_i32_le(dst: &mut [u8], offset: usize, val: i32) {
    dst[offset..offset + 4].copy_from_slice(&val.to_le_bytes());
}

#[cfg(test)]
pub fn write_viewport_snapshot_if_changed(
    engine: &mut TerminalEngine,
    dst: &mut [u8],
    known_version: u64,
) -> Result<Option<(usize, u64)>, usize> {
    engine.expire_sync_update_if_needed();
    write_viewport_snapshot_if_changed_no_expire(engine, dst, known_version)
}

#[inline]
pub(crate) fn write_viewport_snapshot_if_changed_no_expire(
    engine: &mut TerminalEngine,
    dst: &mut [u8],
    known_version: u64,
) -> Result<Option<(usize, u64)>, usize> {
    if known_version != 0 && known_version == engine.snapshot_version {
        return Ok(None);
    }
    let sync_active = engine.is_sync_update_active();
    let written = write_viewport_snapshot_with_sync(&mut engine.state, dst, sync_active)?;
    Ok(Some((written, engine.snapshot_version)))
}

/// Packs current viewport rows (starting at `mTopRow = -display_offset`) into `dst`.
/// While synchronized output (`CSI ? 2026 h`) is active and the scroll offset matches,
/// returns the frozen pre-update snapshot (patching only live cursor blink flags) so UI redraws
/// never tear mid-clear frames.
pub fn write_viewport_snapshot(engine: &mut TerminalEngine, dst: &mut [u8]) -> Result<usize, usize> {
    let sync_active = engine.is_sync_update_active();
    write_viewport_snapshot_with_sync(&mut engine.state, dst, sync_active)
}

#[inline]
fn write_viewport_snapshot_with_sync(
    engine: &mut EngineState,
    dst: &mut [u8],
    sync_active: bool,
) -> Result<usize, usize> {
    if sync_active
        && engine.sync_frozen_len >= HEADER_BYTES
        && engine.top_row() == engine.sync_frozen_top_row
    {
        let len = engine.sync_frozen_len;
        if dst.len() < len {
            return Err(len);
        }
        dst[..len].copy_from_slice(&engine.sync_frozen_snapshot[..len]);
        let mut mode_flags = u32::from_le_bytes(dst[36..40].try_into().unwrap());
        mode_flags &= !(SNAPSHOT_MODE_FLAG_CURSOR_VISIBLE | SNAPSHOT_MODE_FLAG_CURSOR_BLINK_STATE);
        if engine.should_cursor_be_visible() {
            mode_flags |= SNAPSHOT_MODE_FLAG_CURSOR_VISIBLE;
        }
        if engine.cursor_blink_state {
            mode_flags |= SNAPSHOT_MODE_FLAG_CURSOR_BLINK_STATE;
        }
        write_u32_le(dst, 36, mode_flags);
        let prev_extra = u32::from_le_bytes(dst[60..64].try_into().unwrap());
        let extra_flags: u32 =
            EXTRA_FLAG_SYNC_ACTIVE
            | (if engine.auto_scroll_disabled { EXTRA_FLAG_AUTO_SCROLL_DISABLED } else { 0 })
            | (prev_extra & (EXTRA_FLAG_HAS_GRAPHICS | EXTRA_FLAG_HAS_UNDERLINE_COLORS));
        write_i32_le(dst, 56, engine.scroll_counter);
        write_u32_le(dst, 60, extra_flags);
        return Ok(len);
    }
    write_live_viewport_snapshot_state_with_sync(engine, dst, sync_active)
}

/// Packs current live viewport rows (starting at `mTopRow = -display_offset`) into `dst`.
/// Returns `Ok(bytes_written)` or `Err(required_bytes)` if `dst` is too small.
#[cfg(test)]
pub fn write_live_viewport_snapshot(engine: &mut TerminalEngine, dst: &mut [u8]) -> Result<usize, usize> {
    write_live_viewport_snapshot_state(&mut engine.state, dst)
}

#[inline]
pub(crate) fn write_live_viewport_snapshot_state(
    engine: &mut EngineState,
    dst: &mut [u8],
) -> Result<usize, usize> {
    let sync_active = engine.is_sync_update_active();
    write_live_viewport_snapshot_state_with_sync(engine, dst, sync_active)
}

fn write_live_viewport_snapshot_state_with_sync(
    engine: &mut EngineState,
    dst: &mut [u8],
    sync_active: bool,
) -> Result<usize, usize> {
    let grid = engine.term.grid();
    let cols = grid.columns();
    let rows = grid.screen_lines();
    let display_offset = grid.display_offset() as i32;
    let top_row = -display_offset;

    let cell_count = cols.checked_mul(rows).ok_or(usize::MAX)?;
    let cells_bytes = cell_count.checked_mul(CELL_BYTES).ok_or(usize::MAX)?;
    let base_bytes = HEADER_BYTES.checked_add(cells_bytes).ok_or(usize::MAX)?;
    if dst.len() < base_bytes {
        return Err(base_bytes);
    }

    let mut combining_meta = std::mem::take(&mut engine.combining_meta);
    let mut combining_cps = std::mem::take(&mut engine.combining_cps);
    let mut underline_colors = std::mem::take(&mut engine.underline_colors);
    combining_meta.clear();
    combining_cps.clear();
    underline_colors.clear();

    let has_virtual_placements = engine.graphics.has_virtual_placements();
    let mut has_placeholder_cells = false;

    {
        let cells_dst = &mut dst[HEADER_BYTES..base_bytes];
        for (r, row_dst) in cells_dst.chunks_exact_mut(cols * CELL_BYTES).enumerate() {
            let line = Line(top_row + r as i32);
            let row_slice = &grid[line];
            let (cell_chunks, _) = row_dst.as_chunks_mut::<CELL_BYTES>();
            for (c, (cell, cell_dst)) in row_slice[..Column(cols)].iter().zip(cell_chunks.iter_mut()).enumerate() {
                if has_virtual_placements && cell.c == crate::graphics::KITTY_PLACEHOLDER_CHAR {
                    has_placeholder_cells = true;
                    let mut packed_flags: u32 = CELL_FLAG_FG_DEFAULT;
                    let bg_argb = match cell.bg {
                        Color::Named(named) => {
                            if matches!(named, NamedColor::Background) {
                                packed_flags |= CELL_FLAG_BG_DEFAULT;
                            }
                            engine.merged_palette[(named as usize).min(258)]
                        }
                        Color::Indexed(idx) => engine.merged_palette[idx as usize],
                        Color::Spec(rgb) => {
                            0xFF000000
                                | ((rgb.r as u32) << 16)
                                | ((rgb.g as u32) << 8)
                                | (rgb.b as u32)
                        }
                    };
                    let fg_argb = engine.merged_palette[256];
                    cell_dst[0..4].copy_from_slice(&(' ' as u32).to_le_bytes());
                    cell_dst[4..8].copy_from_slice(&packed_flags.to_le_bytes());
                    cell_dst[8..12].copy_from_slice(&fg_argb.to_le_bytes());
                    cell_dst[12..16].copy_from_slice(&bg_argb.to_le_bytes());
                    continue;
                }
                let flags = cell.flags;

                let mut packed_flags: u32 = 0;
                if !flags.is_empty() {
                    if flags.contains(Flags::BOLD) {
                        packed_flags |= 1 << 0;
                    }
                    if flags.contains(Flags::ITALIC) {
                        packed_flags |= 1 << 1;
                    }
                    if flags.contains(Flags::UNDERLINE) {
                        packed_flags |= 1 << 2;
                    }
                    if flags.contains(crate::engine::FLAG_BLINK) {
                        packed_flags |= 1 << 3;
                        if crate::engine::is_cell_rapid_blink(cell) {
                            packed_flags |= CELL_FLAG_BLINK_RAPID;
                        }
                    }
                    if flags.contains(Flags::INVERSE) {
                        packed_flags |= 1 << 4;
                    }
                    if flags.contains(Flags::HIDDEN) {
                        packed_flags |= 1 << 5;
                    }
                    if flags.contains(Flags::STRIKEOUT) {
                        packed_flags |= 1 << 6;
                    }
                    if flags.contains(Flags::DIM) {
                        packed_flags |= 1 << 8;
                    }
                    if flags.contains(Flags::UNDERCURL) {
                        packed_flags |= 1 << 11;
                    }
                    if flags.contains(Flags::DOUBLE_UNDERLINE) {
                        packed_flags |= 1 << 12;
                    }
                    if flags.contains(Flags::DOTTED_UNDERLINE) {
                        packed_flags |= 1 << 13;
                    }
                    if flags.contains(Flags::DASHED_UNDERLINE) {
                        packed_flags |= 1 << 14;
                    }
                    if flags.contains(Flags::WIDE_CHAR) {
                        packed_flags |= CELL_FLAG_WIDE_CHAR;
                    }
                    if flags.contains(Flags::WIDE_CHAR_SPACER) {
                        packed_flags |= CELL_FLAG_WIDE_SPACER;
                    }
                }
                if cell.hyperlink().is_some() {
                    packed_flags |= 1 << 15;
                }
                if let Some(extra) = cell.zerowidth() {
                    if !extra.is_empty() {
                        packed_flags |= CELL_FLAG_HAS_COMBINING;
                        let cell_idx = (r * cols + c) as u32;
                        let start = combining_cps.len() as u32;
                        combining_cps.extend(extra.iter().map(|&ch| ch as u32));
                        combining_meta.push((cell_idx, start, extra.len() as u32));
                    }
                }

                let is_bold = flags.contains(Flags::BOLD);
                let bright_bold = engine.bold_as_bright && is_bold;
                let fg_argb = match cell.fg {
                    Color::Named(named) => {
                        if matches!(named, NamedColor::Foreground) {
                            packed_flags |= CELL_FLAG_FG_DEFAULT;
                        }
                        let idx = named as usize;
                        if bright_bold && idx < 8 {
                            engine.merged_palette[idx + 8]
                        } else {
                            engine.merged_palette[idx.min(258)]
                        }
                    },
                    Color::Indexed(idx) => {
                        let eff = if bright_bold && idx < 8 { idx + 8 } else { idx };
                        engine.merged_palette[eff as usize]
                    },
                    Color::Spec(rgb) => {
                        0xFF000000 | ((rgb.r as u32) << 16) | ((rgb.g as u32) << 8) | (rgb.b as u32)
                    },
                };

                let bg_argb = match cell.bg {
                    Color::Named(named) => {
                        if matches!(named, NamedColor::Background) {
                            packed_flags |= CELL_FLAG_BG_DEFAULT;
                        }
                        engine.merged_palette[(named as usize).min(258)]
                    },
                    Color::Indexed(idx) => engine.merged_palette[idx as usize],
                    Color::Spec(rgb) => {
                        0xFF000000 | ((rgb.r as u32) << 16) | ((rgb.g as u32) << 8) | (rgb.b as u32)
                    },
                };

                if let Some(ucolor) = cell.underline_color() {
                    if ucolor != crate::engine::RAPID_BLINK_SENTINEL {
                        let u_argb = match ucolor {
                            Color::Named(named) => engine.merged_palette[(named as usize).min(258)],
                            Color::Indexed(idx) => engine.merged_palette[idx as usize],
                            Color::Spec(rgb) => {
                                0xFF000000
                                    | ((rgb.r as u32) << 16)
                                    | ((rgb.g as u32) << 8)
                                    | (rgb.b as u32)
                            }
                        };
                        packed_flags |= CELL_FLAG_HAS_UNDERLINE_COLOR;
                        underline_colors.push(((r * cols + c) as u32, u_argb));
                    }
                }

                cell_dst[0..4].copy_from_slice(&(cell.c as u32).to_le_bytes());
                cell_dst[4..8].copy_from_slice(&packed_flags.to_le_bytes());
                cell_dst[8..12].copy_from_slice(&fg_argb.to_le_bytes());
                cell_dst[12..16].copy_from_slice(&bg_argb.to_le_bytes());
            }
        }
    }

    let mut offset = base_bytes;
    let combining_count = combining_meta.len();
    let combining_bytes = if combining_count > 0 {
        combining_count
            .checked_mul(8)
            .and_then(|b| b.checked_add(combining_cps.len().checked_mul(4)?))
            .ok_or(usize::MAX)?
    } else {
        0
    };
    let underline_count = underline_colors.len();
    let underline_bytes = if underline_count > 0 {
        underline_count
            .checked_mul(8)
            .and_then(|b| b.checked_add(4))
            .ok_or(usize::MAX)?
    } else {
        0
    };
    let total_needed = base_bytes
        .checked_add(combining_bytes)
        .and_then(|b| b.checked_add(underline_bytes))
        .ok_or(usize::MAX)?;
    if dst.len() < total_needed {
        engine.combining_meta = combining_meta;
        engine.combining_cps = combining_cps;
        engine.underline_colors = underline_colors;
        return Err(total_needed);
    }
    if combining_count > 0 {
        for &(cell_idx, start, len) in &combining_meta {
            write_u32_le(dst, offset, cell_idx);
            write_u32_le(dst, offset + 4, len);
            offset += 8;
            let s = start as usize;
            let e = s + len as usize;
            for &cp in &combining_cps[s..e] {
                write_u32_le(dst, offset, cp);
                offset += 4;
            }
        }
    }
    if underline_count > 0 {
        write_u32_le(dst, offset, underline_count as u32);
        offset += 4;
        for &(cell_idx, argb) in &underline_colors {
            write_u32_le(dst, offset, cell_idx);
            write_u32_le(dst, offset + 4, argb);
            offset += 8;
        }
    }
    engine.combining_meta = combining_meta;
    engine.combining_cps = combining_cps;
    engine.underline_colors = underline_colors;

    let mode_flags: u32 =
        (if engine.should_cursor_be_visible() { SNAPSHOT_MODE_FLAG_CURSOR_VISIBLE } else { 0 })
        | (if engine.is_alt_screen() { SNAPSHOT_MODE_FLAG_ALT_SCREEN } else { 0 })
        | (if engine.reverse_video { SNAPSHOT_MODE_FLAG_REVERSE_VIDEO } else { 0 })
        | (if engine.is_mouse_tracking() { SNAPSHOT_MODE_FLAG_MOUSE_TRACKING } else { 0 })
        | (if engine.is_app_cursor() { SNAPSHOT_MODE_FLAG_APP_CURSOR } else { 0 })
        | (if engine.is_app_keypad() { SNAPSHOT_MODE_FLAG_APP_KEYPAD } else { 0 })
        | (if engine.is_bracketed_paste() { SNAPSHOT_MODE_FLAG_BRACKETED_PASTE } else { 0 })
        | (if engine.cursor_blink_state { SNAPSHOT_MODE_FLAG_CURSOR_BLINK_STATE } else { 0 });

    let has_visible_gfx = has_placeholder_cells
        || engine.graphics.has_visible_placements(
            engine.is_alt_screen(),
            engine.viewport_abs_top(),
            engine.rows as i32,
        );
    let extra_flags: u32 =
        (if sync_active { EXTRA_FLAG_SYNC_ACTIVE } else { 0 })
        | (if engine.auto_scroll_disabled { EXTRA_FLAG_AUTO_SCROLL_DISABLED } else { 0 })
        | (if has_visible_gfx { EXTRA_FLAG_HAS_GRAPHICS } else { 0 })
        | (if underline_count > 0 { EXTRA_FLAG_HAS_UNDERLINE_COLORS } else { 0 });

    write_u32_le(dst, 0, SNAPSHOT_MAGIC);
    write_u32_le(dst, 4, SNAPSHOT_VERSION);
    write_i32_le(dst, 8, cols as i32);
    write_i32_le(dst, 12, rows as i32);
    write_i32_le(dst, 16, top_row);
    write_i32_le(dst, 20, engine.active_transcript_rows());
    write_i32_le(dst, 24, engine.cursor_col());
    write_i32_le(dst, 28, engine.cursor_row());
    write_i32_le(dst, 32, engine.cursor_style_code());
    write_u32_le(dst, 36, mode_flags);
    write_u32_le(dst, 40, engine.merged_palette[256]);
    write_u32_le(dst, 44, engine.merged_palette[257]);
    write_u32_le(dst, 48, engine.merged_palette[258]);
    write_u32_le(dst, 52, combining_count as u32);
    write_i32_le(dst, 56, engine.scroll_counter);
    write_u32_le(dst, 60, extra_flags);

    Ok(offset)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::tests::make_test_engine;

    #[test]
    fn test_snapshot_header_and_cells() {
        let mut engine = make_test_engine(10, 3);
        engine.process_bytes(b"Hi!");
        let mut buf = vec![0u8; 4096];
        let written = write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(written, HEADER_BYTES + 10 * 3 * CELL_BYTES);
        assert_eq!(u32::from_le_bytes(buf[0..4].try_into().unwrap()), SNAPSHOT_MAGIC);
        assert_eq!(i32::from_le_bytes(buf[8..12].try_into().unwrap()), 10);
        assert_eq!(i32::from_le_bytes(buf[12..16].try_into().unwrap()), 3);
        assert_eq!(u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()), 'H' as u32);
    }

    #[test]
    fn test_snapshot_single_pass_with_combining_and_resize_retry() {
        let mut engine = make_test_engine(4, 2);
        engine.process_bytes("e\u{0301}x".as_bytes());
        let base_bytes = HEADER_BYTES + 4 * 2 * CELL_BYTES;

        // Under-sized for combining suffix triggers exact required size Err
        let mut small = vec![0u8; base_bytes];
        let err_needed = write_viewport_snapshot(&mut engine, &mut small).unwrap_err();
        assert_eq!(err_needed, base_bytes + 12);

        let mut exact = vec![0u8; err_needed];
        let written = write_viewport_snapshot(&mut engine, &mut exact).unwrap();
        assert_eq!(written, err_needed);
        assert_eq!(u32::from_le_bytes(exact[52..56].try_into().unwrap()), 1);
        assert_eq!(u32::from_le_bytes(exact[base_bytes..base_bytes + 4].try_into().unwrap()), 0);
        assert_eq!(u32::from_le_bytes(exact[base_bytes + 4..base_bytes + 8].try_into().unwrap()), 1);
        assert_eq!(u32::from_le_bytes(exact[base_bytes + 8..base_bytes + 12].try_into().unwrap()), 0x0301);
    }

    #[test]
    fn test_sync_update_freezes_snapshot_across_clear_and_releases_on_end() {
        use alacritty_terminal::vte::ansi::{ClearMode, Handler};

        let mut engine = make_test_engine(6, 2);
        engine.process_bytes(b"Hello!");
        engine.process_bytes(b"\x1b[?2026h\x1b[H\x1b[J");
        assert!(engine.is_sync_update_active());
        assert_eq!(engine.sync_frozen_len, 0);

        let mut buf = vec![0u8; 4096];
        let written = write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(written, HEADER_BYTES + 6 * 2 * CELL_BYTES);
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            'H' as u32
        );

        // Even if the live grid is cleared explicitly after capture_sync_snapshot(),
        // write_viewport_snapshot continues serving the frozen pre-update frame.
        engine.capture_sync_snapshot();
        assert!(engine.sync_frozen_len >= HEADER_BYTES);
        engine.term.goto(0, 0);
        engine.term.clear_screen(ClearMode::Below);

        let written = write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(written, HEADER_BYTES + 6 * 2 * CELL_BYTES);
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            'H' as u32
        );

        let mut live_buf = vec![0u8; 4096];
        write_live_viewport_snapshot(&mut engine, &mut live_buf).unwrap();
        assert_eq!(
            u32::from_le_bytes(live_buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            ' ' as u32
        );

        engine.process_bytes(b"\x1b[?2026lWorld!");
        assert!(!engine.is_sync_update_active());
        assert_eq!(engine.sync_frozen_len, 0);
        write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            'W' as u32
        );

        // Resize clears any active frozen sync snapshot
        engine.process_bytes(b"\x1b[?2026h");
        engine.term.goto(0, 0);
        engine.term.clear_screen(ClearMode::Below);
        engine.resize(8, 2, 10, 20);
        assert_eq!(engine.sync_frozen_len, 0);
        assert!(!engine.is_sync_update_active());
        write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(i32::from_le_bytes(buf[8..12].try_into().unwrap()), 8);
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            ' ' as u32
        );
    }

    #[test]
    fn test_sync_update_esu_then_bsu_updates_frozen_snapshot_and_refreshes_timer() {
        let mut engine = make_test_engine(12, 3);
        let mut buf = vec![0u8; 4096];

        // Frame 1 starts sync update while grid is empty (Frame 0)
        assert!(!engine.process_bytes_visible_change(b"\x1b[?2026hFRAME1"));
        let v_f0 = engine.snapshot_version;
        let t_f1 = engine.sync_update_since.expect("sync timer active");
        write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            ' ' as u32
        );

        // Simulate elapsed time, then ESU for Frame 1 followed immediately by BSU for Frame 2
        let old_since = t_f1 - std::time::Duration::from_millis(200);
        engine.sync_update_since = Some(old_since);
        assert!(engine.process_bytes_visible_change(b"\x1b[?2026l\r\n\x1b[?2026hFRAME2"));
        assert!(engine.is_sync_update_active());
        assert_ne!(engine.snapshot_version, v_f0);
        assert!(
            engine.sync_update_since.expect("refreshed timer") > old_since,
            "back-to-back ESU+BSU must refresh sync_update_since"
        );

        // Frozen snapshot must now serve committed Frame 1 ("FRAME1"), not stale empty Frame 0
        write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(
            u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()),
            'F' as u32
        );
    }

    #[test]
    fn test_snapshot_packs_slow_and_rapid_blink_flags() {
        let mut engine = make_test_engine(10, 2);
        engine.process_bytes(b"\x1b[5mS\x1b[6mR\x1b[25mN");

        let mut buf = vec![0u8; 4096];
        let written = write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert!(written >= HEADER_BYTES + 3 * CELL_BYTES);

        let flags_at = |col: usize| -> u32 {
            let off = HEADER_BYTES + col * CELL_BYTES + 4;
            u32::from_le_bytes(buf[off..off + 4].try_into().unwrap())
        };

        let slow = flags_at(0);
        let rapid = flags_at(1);
        let normal = flags_at(2);

        assert_ne!(slow & (1 << 3), 0, "SGR 5 must set CHARACTER_ATTRIBUTE_BLINK");
        assert_eq!(slow & CELL_FLAG_BLINK_RAPID, 0, "SGR 5 must not set rapid blink");

        assert_ne!(rapid & (1 << 3), 0, "SGR 6 must set CHARACTER_ATTRIBUTE_BLINK");
        assert_ne!(rapid & CELL_FLAG_BLINK_RAPID, 0, "SGR 6 must set CELL_FLAG_BLINK_RAPID");

        assert_eq!(normal & ((1 << 3) | CELL_FLAG_BLINK_RAPID), 0, "SGR 25 must clear both blink bits");
    }

    #[test]
    fn test_versioned_snapshot_skips_unchanged_and_tracks_mutations() {
        let mut engine = make_test_engine(10, 3);
        let mut buf = vec![0u8; 4096];

        let (written1, v1) = write_viewport_snapshot_if_changed(&mut engine, &mut buf, 0)
            .unwrap()
            .expect("initial snapshot");
        assert_eq!(written1, HEADER_BYTES + 10 * 3 * CELL_BYTES);
        assert_ne!(v1, 0);

        // Unchanged version skips snapshot packing completely
        assert_eq!(
            write_viewport_snapshot_if_changed(&mut engine, &mut buf, v1).unwrap(),
            None
        );

        // Cursor blink state mutation bumps version
        engine.set_cursor_blinking_enabled(true);
        engine.set_cursor_blink_state(false);
        let (_, v2) = write_viewport_snapshot_if_changed(&mut engine, &mut buf, v1)
            .unwrap()
            .expect("cursor blink mutation");
        assert_ne!(v2, v1);
        assert_eq!(
            write_viewport_snapshot_if_changed(&mut engine, &mut buf, v2).unwrap(),
            None
        );

        // Text input bumps version
        engine.process_bytes(b"ok");
        let (_, v3) = write_viewport_snapshot_if_changed(&mut engine, &mut buf, v2)
            .unwrap()
            .expect("process_bytes mutation");
        assert_ne!(v3, v2);
        assert_eq!(u32::from_le_bytes(buf[HEADER_BYTES..HEADER_BYTES + 4].try_into().unwrap()), 'o' as u32);

        // Scrollback + scroll_display / set_top_row / reset bump version
        engine.process_bytes(b"l1\r\nl2\r\nl3\r\nl4\r\nl5");
        let (_, v4) = write_viewport_snapshot_if_changed(&mut engine, &mut buf, v3)
            .unwrap()
            .expect("scrollback output");
        assert_ne!(v4, v3);

        engine.scroll_display(1);
        let (_, v5) = write_viewport_snapshot_if_changed(&mut engine, &mut buf, v4)
            .unwrap()
            .expect("scroll_display mutation");
        assert_ne!(v5, v4);

        engine.set_top_row(0);
        let (_, v6) = write_viewport_snapshot_if_changed(&mut engine, &mut buf, v5)
            .unwrap()
            .expect("set_top_row mutation");
        assert_ne!(v6, v5);

        engine.reset();
        let (_, v7) = write_viewport_snapshot_if_changed(&mut engine, &mut buf, v6)
            .unwrap()
            .expect("reset mutation");
        assert_ne!(v7, v6);
        assert_eq!(write_viewport_snapshot_if_changed(&mut engine, &mut buf, v7).unwrap(), None);
    }

    #[test]
    fn test_sgr_58_underline_color_sparse_table() {
        let mut engine = make_test_engine(6, 2);
        engine.process_bytes(b"\x1b[4:3;58:2::255:0:0mX\x1b[0mY");
        let base_bytes = HEADER_BYTES + 6 * 2 * CELL_BYTES;

        // Under-sized buffer asks for exact size with underline table (4 + 8 bytes)
        let mut small = vec![0u8; base_bytes];
        let needed = write_viewport_snapshot(&mut engine, &mut small).unwrap_err();
        assert_eq!(needed, base_bytes + 12);

        let mut buf = vec![0u8; needed];
        let written = write_viewport_snapshot(&mut engine, &mut buf).unwrap();
        assert_eq!(written, needed);

        let extra_flags = u32::from_le_bytes(buf[60..64].try_into().unwrap());
        assert_ne!(extra_flags & EXTRA_FLAG_HAS_UNDERLINE_COLORS, 0);

        let cell0_flags = u32::from_le_bytes(buf[HEADER_BYTES + 4..HEADER_BYTES + 8].try_into().unwrap());
        let cell1_flags = u32::from_le_bytes(buf[HEADER_BYTES + CELL_BYTES + 4..HEADER_BYTES + CELL_BYTES + 8].try_into().unwrap());
        assert_ne!(cell0_flags & CELL_FLAG_HAS_UNDERLINE_COLOR, 0);
        assert_eq!(cell1_flags & CELL_FLAG_HAS_UNDERLINE_COLOR, 0);

        let count = u32::from_le_bytes(buf[base_bytes..base_bytes + 4].try_into().unwrap());
        let cell_idx = u32::from_le_bytes(buf[base_bytes + 4..base_bytes + 8].try_into().unwrap());
        let argb = u32::from_le_bytes(buf[base_bytes + 8..base_bytes + 12].try_into().unwrap());
        assert_eq!(count, 1);
        assert_eq!(cell_idx, 0);
        assert_eq!(argb, 0xFFFF0000);
    }
}
