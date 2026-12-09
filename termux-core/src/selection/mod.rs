use alacritty_terminal::grid::Dimensions;
use alacritty_terminal::index::{Column, Line};
use alacritty_terminal::term::cell::{Cell, Flags};

use crate::engine::TerminalEngine;

mod gutter;
mod links;
mod search;

use gutter::{classify_gutter_row, detect_editor_gutter, GutterCandidate, GutterInfo, GutterRowKind};
use links::is_broken_url_continuation;
pub use links::{expand_selection, find_link_or_path_at, get_hyperlink_at};
pub use search::search_transcript;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DetectedTarget {
    pub kind: i32, // 0 = URL / OSC 8, 1 = File Path
    pub target: String,
    pub start_col: i32,
    pub start_row: i32,
    pub end_col: i32,
    pub end_row: i32,
}


#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum JoinMode {
    Direct { trim_curr_start: bool },
    Space,
    Newline,
}

#[inline]
pub fn is_tui_border(c: char) -> bool {
    matches!(c, '\u{2500}'..='\u{259F}' | '|')
}

#[inline]
fn is_vertical_wall(c: char) -> bool {
    matches!(c, '│' | '┃' | '║' | '┆' | '┊' | '┇' | '┋' | '|')
}

#[inline]
fn is_vertical_wall_cap(c: char) -> bool {
    matches!(
        c,
        '┌' | '┐'
            | '└'
            | '┘'
            | '╭'
            | '╮'
            | '╰'
            | '╯'
            | '├'
            | '┤'
            | '┠'
            | '┨'
            | '┣'
            | '┫'
            | '╟'
            | '╢'
            | '╠'
            | '╣'
            | '┏'
            | '┓'
            | '┗'
            | '┛'
            | '╔'
            | '╗'
            | '╚'
            | '╝'
    )
}

#[inline]
pub(super) fn is_word_char(c: char) -> bool {
    c.is_alphanumeric() || c == '_' || c == '-'
}


pub(super) fn row_is_wrapped(engine: &TerminalEngine, line_idx: i32) -> bool {
    let grid = engine.term.grid();
    let cols = grid.columns();
    if cols == 0 {
        return false;
    }
    let last_cell = &grid[Line(line_idx)][Column(cols - 1)];
    last_cell.flags.contains(Flags::WRAPLINE)
}

pub(super) fn push_cell_text_with_prev(out: &mut String, cell: &Cell, prev_was_wide: &mut bool) {
    if cell.flags.contains(Flags::LEADING_WIDE_CHAR_SPACER) {
        *prev_was_wide = false;
        return;
    }
    if cell.flags.contains(Flags::WIDE_CHAR_SPACER) {
        if *prev_was_wide {
            *prev_was_wide = false;
            return;
        }
        // Orphaned WIDE_CHAR_SPACER (e.g. after DCH): emit width-1 space
        out.push(' ');
        *prev_was_wide = false;
        return;
    }
    out.push(cell.c);
    if let Some(extra) = cell.zerowidth() {
        for &ch in extra {
            out.push(ch);
        }
    }
    *prev_was_wide = cell.flags.contains(Flags::WIDE_CHAR);
}

fn detect_selection_pane_bounds(
    engine: &TerminalEngine,
    sx: i32,
    sy: i32,
    ex: i32,
    ey: i32,
) -> (i32, i32) {
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if cols <= 1 {
        return (0, (cols - 1).max(0));
    }

    let min_x = sx.min(ex).clamp(0, cols - 1);
    let max_x = sx.max(ex).clamp(0, cols - 1);

    let has_wall_col = |c: i32| -> bool {
        let top_ch = grid[Line(sy)][Column(c as usize)].c;
        let bot_ch = grid[Line(ey)][Column(c as usize)].c;
        if !(is_vertical_wall(top_ch) || is_vertical_wall_cap(top_ch))
            || !(is_vertical_wall(bot_ch) || is_vertical_wall_cap(bot_ch))
        {
            return false;
        }
        if sy < ey {
            let sel_len = (ey - sy + 1) as usize;
            let mut hits = 0usize;
            let mut has_real_wall = false;
            for r in sy..=ey {
                let ch = grid[Line(r)][Column(c as usize)].c;
                if is_vertical_wall(ch) {
                    hits += 1;
                    has_real_wall = true;
                } else if (r == sy || r == ey) && is_vertical_wall_cap(ch) {
                    hits += 1;
                }
            }
            has_real_wall && (hits == sel_len || (sel_len >= 4 && hits * 100 >= sel_len * 85))
        } else {
            let above = sy > min_row && is_vertical_wall(grid[Line(sy - 1)][Column(c as usize)].c);
            let below = sy < max_row && is_vertical_wall(grid[Line(sy + 1)][Column(c as usize)].c);
            above || below
        }
    };

    let mut pane_left = 0i32;
    let left_scan_start = if min_x < max_x && has_wall_col(min_x) {
        pane_left = min_x + 1;
        -1
    } else {
        min_x - 1
    };
    if left_scan_start >= 0 {
        for c in (0..=left_scan_start).rev() {
            if has_wall_col(c) {
                pane_left = c + 1;
                break;
            }
        }
    }

    let mut pane_right = cols - 1;
    let right_scan_start = if min_x < max_x && has_wall_col(max_x) {
        pane_right = max_x - 1;
        cols
    } else {
        max_x + 1
    };
    for c in right_scan_start..cols {
        if has_wall_col(c) {
            pane_right = c - 1;
            break;
        }
    }

    if pane_left > pane_right {
        (0, cols - 1)
    } else {
        (pane_left, pane_right)
    }
}


fn list_marker_prefix_len(s: &str) -> Option<usize> {
    let mut chars = s.chars();
    let first = chars.next()?;
    if matches!(first, '-' | '*' | '+' | '•' | '·' | '▸' | '▾')
        && chars.next().is_some_and(|c| c == ' ')
    {
        return Some(2);
    }
    if first.is_ascii_digit() {
        let mut digits = 1usize;
        for ch in chars.by_ref() {
            if ch.is_ascii_digit() {
                digits += 1;
                if digits > 4 {
                    return None;
                }
                continue;
            }
            if (ch == '.' || ch == ')') && chars.next().is_some_and(|c| c == ' ') {
                return Some(digits + 2);
            }
            return None;
        }
    }
    None
}

fn has_columnar_gap(s: &str) -> bool {
    let trimmed = s.trim();
    let mut space_run = 0usize;
    for ch in trimmed.chars() {
        if ch == ' ' {
            space_run += 1;
            if space_run >= 3 {
                return true;
            }
        } else {
            space_run = 0;
        }
    }
    false
}

#[inline]
fn strip_leading_spaces(s: &str, max_strip: usize) -> &str {
    if max_strip == 0 {
        return s;
    }
    let count = s.bytes().take(max_strip).take_while(|&b| b == b' ').count();
    &s[count..]
}

fn starts_with_list_or_block_marker(s: &str) -> bool {
    let mut chars = s.chars();
    let Some(first) = chars.next() else {
        return false;
    };
    if is_tui_border(first) || matches!(first, '•' | '·' | '▸' | '▾' | '`' | '$') {
        return true;
    }
    if matches!(first, '-' | '*' | '+' | '>' | '#' | '%')
        && chars.next().is_some_and(|c| c == ' ' || c == '#')
    {
        return true;
    }
    // Numbered list item like `1. Foo` or `2) Bar`
    if first.is_ascii_digit() {
        for ch in chars {
            if ch.is_ascii_digit() {
                continue;
            }
            return ch == '.' || ch == ')';
        }
    }
    false
}

struct ProseWrapCheck<'a> {
    prev_trimmed_end: &'a str,
    next_trimmed_start: &'a str,
    prev_fill_cols: i32,
    effective_width: i32,
    prev_remaining_cols: i32,
    prev_indent: usize,
    next_indent: usize,
    min_fill_pct: i32,
}

fn is_tui_soft_wrapped_prose(ctx: &ProseWrapCheck<'_>) -> bool {
    if ctx.effective_width < 20 || ctx.prev_trimmed_end.is_empty() || ctx.next_trimmed_start.is_empty() {
        return false;
    }
    if has_columnar_gap(ctx.prev_trimmed_end) || has_columnar_gap(ctx.next_trimmed_start) {
        return false;
    }
    if ctx.prev_fill_cols * 100 < ctx.effective_width * ctx.min_fill_pct {
        return false;
    }
    let prev_trimmed_start = ctx.prev_trimmed_end.trim_start_matches(' ');
    let hanging_bullet_match = list_marker_prefix_len(prev_trimmed_start)
        .is_some_and(|marker_len| ctx.next_indent == ctx.prev_indent + marker_len);
    if ctx.next_indent > ctx.prev_indent + 1 && !hanging_bullet_match {
        return false;
    }
    if starts_with_list_or_block_marker(ctx.next_trimmed_start) {
        return false;
    }
    let Some(last_prev) = ctx.prev_trimmed_end.chars().last() else {
        return false;
    };
    let good_wrap_end = last_prev.is_alphanumeric()
        || matches!(last_prev, ',' | '-' | '—' | '/' | ')' | ']' | '"' | '\'');
    let sentence_wrap_end = matches!(last_prev, '.' | '!' | '?' | ':' | ';')
        && !ctx.prev_trimmed_end.ends_with("->")
        && !ctx.prev_trimmed_end.ends_with("=>")
        && !ctx.prev_trimmed_end.ends_with("::")
        && ctx.prev_fill_cols * 100 >= ctx.effective_width * 75
        && (ctx.next_indent == ctx.prev_indent || hanging_bullet_match);
    if !good_wrap_end && !sentence_wrap_end {
        return false;
    }
    let first_word_len = ctx
        .next_trimmed_start
        .split_whitespace()
        .next()
        .map(|w| w.chars().count() as i32)
        .unwrap_or(0);
    first_word_len > 0 && (first_word_len + 1) > ctx.prev_remaining_cols
}

pub(super) fn extract_row_slice_into(
    engine: &TerminalEngine,
    row: i32,
    c_start: i32,
    c_end: i32,
    row_buf: &mut String,
) -> Option<i32> {
    row_buf.clear();
    let grid = engine.term.grid();
    let row_cells = &grid[Line(row)];
    let mut prev_wide = false;
    let mut last_non_space_col = None;

    for c in c_start..=c_end {
        let mut cell = &row_cells[Column(c as usize)];
        if c == c_start && cell.flags.contains(Flags::WIDE_CHAR_SPACER) && c > 0 {
            let prev = &row_cells[Column((c - 1) as usize)];
            if prev.flags.contains(Flags::WIDE_CHAR) {
                cell = prev;
            }
        }
        if !cell
            .flags
            .intersects(Flags::WIDE_CHAR_SPACER | Flags::LEADING_WIDE_CHAR_SPACER)
            && (cell.c != ' ' || cell.zerowidth().is_some_and(|z| !z.is_empty()))
        {
            let right_col = if cell.flags.contains(Flags::WIDE_CHAR) && c < c_end {
                c + 1
            } else {
                c
            };
            last_non_space_col = Some(right_col);
        }
        push_cell_text_with_prev(row_buf, cell, &mut prev_wide);
    }

    last_non_space_col
}

pub(super) fn extract_row_slice_meta(
    engine: &TerminalEngine,
    row: i32,
    c_start: i32,
    c_end: i32,
) -> (String, Option<i32>) {
    let mut row_buf = String::with_capacity((c_end - c_start + 1).max(0) as usize);
    let last_non_space_col = extract_row_slice_into(engine, row, c_start, c_end, &mut row_buf);
    (row_buf, last_non_space_col)
}

pub fn get_screen_line_text(engine: &TerminalEngine, row: i32) -> String {
    let grid = engine.term.grid();
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if row < min_row || row > max_row {
        return String::new();
    }
    let cols = grid.columns();
    let row_cells = &grid[Line(row)];
    let mut line = String::with_capacity(cols);
    let mut prev_wide = false;
    for c in 0..cols {
        push_cell_text_with_prev(&mut line, &row_cells[Column(c)], &mut prev_wide);
    }
    while line.ends_with(' ') {
        line.pop();
    }
    line
}

pub fn get_screen_line_raw(engine: &TerminalEngine, row: i32) -> String {
    let grid = engine.term.grid();
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if row < min_row || row > max_row {
        return String::new();
    }
    let cols = grid.columns();
    let row_cells = &grid[Line(row)];
    let mut line = String::with_capacity(cols);
    let mut prev_wide = false;
    for c in 0..cols {
        let cell = &row_cells[Column(c)];
        if cell.flags.contains(Flags::LEADING_WIDE_CHAR_SPACER) {
            line.push(' ');
            prev_wide = false;
        } else {
            push_cell_text_with_prev(&mut line, cell, &mut prev_wide);
        }
    }
    line
}

struct RowSegment {
    raw: String,
    last_non_space_col: Option<i32>,
    pane_right: i32,
    gutter_kind: GutterRowKind,
    hw_wrapped: bool,
    leading_spaces: usize,
    screen_indent: usize,
    fill_cols: i32,
}

fn collect_selection_segments(
    engine: &TerminalEngine,
    start: (i32, i32),
    end: (i32, i32),
    pane_left: i32,
    pane_right: i32,
    gutter: Option<GutterInfo>,
) -> (Vec<RowSegment>, usize) {
    let (sx, sy) = start;
    let (ex, ey) = end;
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;
    let mut segments: Vec<RowSegment> = Vec::with_capacity((ey - sy + 1).max(1) as usize);
    let mut prev_was_editor = false;
    let mut row0_prefix_spaces = 0usize;

    for r in sy..=ey {
        let mut c_start = if r == sy {
            sx.clamp(pane_left, pane_right)
        } else {
            pane_left
        };
        let c_end = if r == ey {
            ex.clamp(pane_left, pane_right)
        } else {
            pane_right
        };

        let mut g_kind = GutterRowKind::NonMatching;
        let mut screen_content_left = pane_left;
        if let Some(g) = gutter {
            let cand = GutterCandidate {
                content_start_col: g.content_start_col,
                sep_bar_col: g.sep_bar_col,
            };
            g_kind = classify_gutter_row(grid, r, pane_left, pane_right, cand, prev_was_editor);
            prev_was_editor = matches!(
                g_kind,
                GutterRowKind::Numbered(_) | GutterRowKind::BlankContinuation
            );
            if g_kind == GutterRowKind::TildeEof && r > sy {
                continue;
            }
            if !matches!(g_kind, GutterRowKind::NonMatching) {
                c_start = c_start.max(g.content_start_col);
                screen_content_left = g.content_start_col;
            }
        }

        if c_start > c_end {
            continue;
        }

        let row_cells = &grid[Line(r)];
        if r == sy && c_start > screen_content_left {
            let all_spaces = (screen_content_left..c_start).all(|c| {
                let cell = &row_cells[Column(c as usize)];
                cell.c == ' ' && cell.zerowidth().is_none_or(|z| z.is_empty())
            });
            if all_spaces {
                row0_prefix_spaces = (c_start - screen_content_left) as usize;
            }
        }

        let (raw, last_non_space_col) = extract_row_slice_meta(engine, r, c_start, c_end);
        let leading_spaces = raw.bytes().take_while(|&b| b == b' ').count();
        let screen_indent = (screen_content_left..=pane_right)
            .take_while(|&c| row_cells[Column(c as usize)].c == ' ')
            .count();
        let fill_cols = last_non_space_col.map(|c| c - c_start + 1).unwrap_or(0);
        let hw_wrapped = r < ey && c_end == cols - 1 && row_is_wrapped(engine, r);

        segments.push(RowSegment {
            raw,
            last_non_space_col,
            pane_right: c_end,
            gutter_kind: g_kind,
            hw_wrapped,
            leading_spaces,
            screen_indent,
            fill_cols,
        });
    }

    (segments, row0_prefix_spaces)
}

fn join_selection_segments(
    segments: &[RowSegment],
    row0_prefix_spaces: usize,
    pane_left: i32,
    pane_right: i32,
    cols: i32,
    in_tui: bool,
    gutter: Option<GutterInfo>,
) -> String {
    let pane_width = pane_right - pane_left + 1;

    // Detect right-margin soft wrap column for padded CLIs / TUI panes (e.g. Claude/Gemini CLI)
    let effective_wrap_right = if segments.len() >= 2 {
        let max_col = segments.iter().filter_map(|s| s.last_non_space_col).max();
        if let Some(mc) = max_col {
            let near_max_count = segments
                .iter()
                .filter(|s| s.last_non_space_col.is_some_and(|lc| lc >= mc - 6))
                .count();
            if near_max_count >= 2 && mc >= pane_left + (pane_width * 60 / 100) - 1 {
                mc
            } else {
                pane_right
            }
        } else {
            pane_right
        }
    } else {
        pane_right
    };

    // Compute common left-margin / box-padding dedent while preserving relative indentation
    let min_subsequent_indent = segments
        .iter()
        .enumerate()
        .skip(1)
        .filter(|(idx, seg)| !segments[idx - 1].hw_wrapped && !seg.raw.trim().is_empty())
        .map(|(_, seg)| seg.leading_spaces)
        .min()
        .unwrap_or(0);

    let (dedent_row0, dedent_subsequent) = if gutter.is_none() && row0_prefix_spaces > 0 && min_subsequent_indent > 0 {
        (0usize, row0_prefix_spaces.min(min_subsequent_indent))
    } else if pane_left > 0 && gutter.is_none() {
        let min_all_indent = segments
            .iter()
            .enumerate()
            .filter(|(idx, seg)| (*idx == 0 || !segments[idx - 1].hw_wrapped) && !seg.raw.trim().is_empty())
            .map(|(_, seg)| seg.leading_spaces)
            .min()
            .unwrap_or(0);
        (min_all_indent, min_all_indent)
    } else {
        (0usize, 0usize)
    };

    let _ = cols;
    let est_cap = segments.iter().map(|s| s.raw.len() + 1).sum::<usize>();
    let mut out = String::with_capacity(est_cap);

    for (i, seg) in segments.iter().enumerate() {
        if i == 0 {
            if segments.len() == 1 || !seg.hw_wrapped {
                out.push_str(strip_leading_spaces(seg.raw.trim_end_matches(' '), dedent_row0));
            } else {
                out.push_str(strip_leading_spaces(&seg.raw, dedent_row0));
            }
            continue;
        }

        let prev = &segments[i - 1];
        let prev_trimmed = prev.raw.trim_end_matches(' ');
        let curr_trimmed_start = seg.raw.trim_start_matches(' ');
        let curr_trimmed = curr_trimmed_start.trim_end_matches(' ');
        let prev_remaining = prev
            .last_non_space_col
            .map(|lc| (prev.pane_right - lc).max(0))
            .unwrap_or(pane_width);

        let prose_right = if prev.pane_right < pane_right {
            prev.pane_right
        } else {
            effective_wrap_right
        };
        let prose_remaining = prev
            .last_non_space_col
            .map(|lc| (prose_right - lc).max(0))
            .unwrap_or(pane_width);
        let prose_width = (prose_right - pane_left + 1).clamp(1, pane_width);

        let main_screen_prose_aligned = !in_tui
            && (prev.screen_indent == seg.screen_indent
                || list_marker_prefix_len(prev_trimmed.trim_start_matches(' '))
                    .is_some_and(|m| seg.screen_indent == prev.screen_indent + m));

        let join_mode = if prev.hw_wrapped {
            JoinMode::Direct {
                trim_curr_start: false,
            }
        } else if gutter.is_some() && seg.gutter_kind == GutterRowKind::BlankContinuation {
            if prev_remaining <= 1
                || is_broken_url_continuation(prev_trimmed, curr_trimmed, prev_remaining)
            {
                JoinMode::Direct {
                    trim_curr_start: false,
                }
            } else {
                JoinMode::Space
            }
        } else if is_broken_url_continuation(prev_trimmed, curr_trimmed, prev_remaining) {
            JoinMode::Direct {
                trim_curr_start: true,
            }
        } else if in_tui
            && gutter.is_none()
            && prev_remaining == 0
            && seg.leading_spaces == 0
            && !prev_trimmed.is_empty()
            && !curr_trimmed.is_empty()
            && prev_trimmed
                .chars()
                .last()
                .is_some_and(|c| !c.is_whitespace() && !is_tui_border(c))
            && !starts_with_list_or_block_marker(curr_trimmed_start)
        {
            JoinMode::Direct {
                trim_curr_start: false,
            }
        } else if gutter.is_none()
            && (in_tui || main_screen_prose_aligned)
            && is_tui_soft_wrapped_prose(&ProseWrapCheck {
                prev_trimmed_end: prev_trimmed,
                next_trimmed_start: curr_trimmed_start,
                prev_fill_cols: prev.fill_cols,
                effective_width: prose_width,
                prev_remaining_cols: prose_remaining,
                prev_indent: prev.screen_indent,
                next_indent: seg.screen_indent,
                min_fill_pct: if in_tui { 65 } else { 72 },
            })
        {
            JoinMode::Space
        } else {
            JoinMode::Newline
        };

        let is_last = i + 1 == segments.len();
        let piece_raw = if is_last || !seg.hw_wrapped {
            seg.raw.trim_end_matches(' ')
        } else {
            seg.raw.as_str()
        };

        match join_mode {
            JoinMode::Direct { trim_curr_start } => {
                if trim_curr_start {
                    out.push_str(piece_raw.trim_start_matches(' '));
                } else {
                    out.push_str(piece_raw);
                }
            },
            JoinMode::Space => {
                out.push(' ');
                out.push_str(piece_raw.trim_start_matches(' '));
            },
            JoinMode::Newline => {
                out.push('\n');
                out.push_str(strip_leading_spaces(piece_raw, dedent_subsequent));
            },
        }
    }

    out
}

pub fn get_selected_text(
    engine: &TerminalEngine,
    x1: i32,
    y1: i32,
    x2: i32,
    y2: i32,
    block_mode: bool,
) -> String {
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if cols <= 0 || max_row < min_row {
        return String::new();
    }

    if block_mode {
        let r_lo = y1.min(y2).clamp(min_row, max_row);
        let r_hi = y1.max(y2).clamp(min_row, max_row);
        let c_lo = x1.min(x2).clamp(0, cols - 1);
        let c_hi = x1.max(x2).clamp(0, cols - 1);
        let row_count = (r_hi - r_lo + 1).max(0) as usize;
        let col_span = (c_hi - c_lo + 1).max(0) as usize;
        let mut out = String::with_capacity(row_count * (col_span + 1));
        let mut row_buf = String::with_capacity(col_span);
        for r in r_lo..=r_hi {
            if r > r_lo {
                out.push('\n');
            }
            extract_row_slice_into(engine, r, c_lo, c_hi, &mut row_buf);
            while row_buf.ends_with(' ') {
                row_buf.pop();
            }
            out.push_str(&row_buf);
        }
        return out;
    }

    let (sx, sy, ex, ey) = if (y1, x1) <= (y2, x2) {
        (x1, y1, x2, y2)
    } else {
        (x2, y2, x1, y1)
    };
    let sy = sy.clamp(min_row, max_row);
    let ey = ey.clamp(min_row, max_row);

    let (pane_left, pane_right, gutter) = if !engine.is_alt_screen() && ey - sy > 512 {
        (0, cols - 1, None)
    } else {
        let (pl, pr) = detect_selection_pane_bounds(engine, sx, sy, ex, ey);
        let g = detect_editor_gutter(engine, pl, pr, sy, ey).filter(|g| {
            sy < ey || ex.clamp(0, cols - 1) >= g.content_start_col
        });
        (pl, pr, g)
    };

    let (segments, row0_prefix_spaces) =
        collect_selection_segments(engine, (sx, sy), (ex, ey), pane_left, pane_right, gutter);
    if segments.is_empty() {
        return String::new();
    }

    let in_tui = engine.is_alt_screen() || pane_left > 0 || pane_right < cols - 1;
    join_selection_segments(
        &segments,
        row0_prefix_spaces,
        pane_left,
        pane_right,
        cols,
        in_tui,
        gutter,
    )
}

pub fn get_transcript_text(engine: &TerminalEngine, lines_joined: bool) -> String {
    get_transcript_range(engine, None, lines_joined)
}

pub fn get_transcript_tail_text(
    engine: &TerminalEngine,
    max_lines: usize,
    lines_joined: bool,
) -> String {
    get_transcript_range(engine, Some(max_lines.max(1)), lines_joined)
}

fn get_transcript_range(
    engine: &TerminalEngine,
    max_lines: Option<usize>,
    lines_joined: bool,
) -> String {
    let grid = engine.term.grid();
    let cols = grid.columns();
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if cols == 0 || max_row < min_row {
        return String::new();
    }

    let mut last_non_empty = min_row - 1;
    for r in (min_row..=max_row).rev() {
        let row = &grid[Line(r)];
        let has_content = (0..cols).any(|c| {
            let cell = &row[Column(c)];
            cell.c != ' ' || cell.zerowidth().is_some_and(|z| !z.is_empty())
        });
        if has_content {
            last_non_empty = r;
            break;
        }
    }
    if last_non_empty < min_row {
        return String::new();
    }

    let start_row = if let Some(limit) = max_lines {
        if !lines_joined {
            let span = (limit.saturating_sub(1)).min(i32::MAX as usize) as i32;
            last_non_empty.saturating_sub(span).max(min_row)
        } else {
            let mut r = last_non_empty;
            let mut logical_lines = 1usize;
            while r > min_row {
                if !row_is_wrapped(engine, r - 1) {
                    if logical_lines >= limit {
                        break;
                    }
                    logical_lines += 1;
                }
                r -= 1;
            }
            r
        }
    } else {
        min_row
    };

    let row_count = (last_non_empty - start_row + 1).max(0) as usize;
    let mut out = String::with_capacity(row_count.saturating_mul(cols.min(128) + 1));
    let mut row_buf = String::with_capacity(cols);
    for r in start_row..=last_non_empty {
        row_buf.clear();
        let row_cells = &grid[Line(r)];
        let mut prev_wide = false;
        for c in 0..cols {
            push_cell_text_with_prev(&mut row_buf, &row_cells[Column(c)], &mut prev_wide);
        }
        let join = lines_joined && r < last_non_empty && row_is_wrapped(engine, r);
        if !join {
            while row_buf.ends_with(' ') {
                row_buf.pop();
            }
        }
        out.push_str(&row_buf);
        if r < last_non_empty && !join {
            out.push('\n');
        }
    }
    out
}


#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::tests::make_test_engine;

    #[test]
    fn test_tui_border_aware_selection() {
        let mut engine = make_test_engine(40, 6);
        engine.process_bytes(b"left pane word \xe2\x94\x82 right pane");
        let sel = expand_selection(&engine, 10, 0, 1);
        let text = get_selected_text(&engine, sel[0], sel[1], sel[2], sel[3], false);
        assert_eq!(text, "left pane word");
    }

    #[test]
    fn test_url_and_path_detection() {
        let mut engine = make_test_engine(80, 5);
        engine.process_bytes(b"open https://example.com/a/b?x=1.\r\nedit /etc/nginx/nginx.conf:42");
        let url = find_link_or_path_at(&engine, 12, 0).expect("url detected");
        assert_eq!(url.kind, 0);
        assert_eq!(url.target, "https://example.com/a/b?x=1");

        let path = find_link_or_path_at(&engine, 10, 1).expect("path detected");
        assert_eq!(path.kind, 1);
        assert_eq!(path.target, "/etc/nginx/nginx.conf:42");
    }

    #[test]
    fn test_block_selection() {
        let mut engine = make_test_engine(20, 4);
        engine.process_bytes(b"aa bb cc\r\n11 22 33\r\nxx yy zz");
        let sel = get_selected_text(&engine, 3, 0, 4, 2, true);
        assert_eq!(sel, "bb\n22\nyy");
    }

    #[test]
    fn test_wrapped_url_detection_and_selection() {
        let mut engine = make_test_engine(20, 4);
        engine.process_bytes(b"https://example.org/very/long/path/index.html");
        let url = find_link_or_path_at(&engine, 5, 1).expect("wrapped url");
        assert_eq!(url.target, "https://example.org/very/long/path/index.html");
        assert_eq!(url.start_row, 0);
        assert!(url.end_row >= 1);
    }

    #[test]
    fn test_nvim_gutter_number_and_wrap_stripping() {
        let mut engine = make_test_engine(40, 8);
        engine.process_bytes(
            concat!(
                "\x1b[?1049h\x1b[H",
                " 10 fn main() {\r\n",
                " 11     let url = \"https://example.com/\r\n",
                "    very/long/endpoint\";\r\n",
                " 12 }"
            )
            .as_bytes(),
        );
        // Drag from gutter edge (col 1 row 0) to end of row 3
        let text = get_selected_text(&engine, 1, 0, 10, 3, false);
        assert_eq!(
            text,
            "fn main() {\n    let url = \"https://example.com/very/long/endpoint\";\n}"
        );
    }

    #[test]
    fn test_nvim_gutter_signcolumn_bar_and_relativenumber() {
        let mut engine = make_test_engine(35, 8);
        engine.process_bytes(
            concat!(
                "\x1b[?1049h\x1b[H",
                "\u{258e} 2 \u{2502} let a = 1;\r\n",
                "E 1 \u{2502}   let b = 2;\r\n",
                " 42 \u{2502}   let c = 3;\r\n",
                "  1 \u{2502}   let wrapped =\r\n",
                "    \u{2502} \"hello world\";\r\n",
                "  2 \u{2502} }"
            )
            .as_bytes(),
        );
        let text = get_selected_text(&engine, 0, 0, 20, 5, false);
        assert_eq!(
            text,
            "let a = 1;\n  let b = 2;\n  let c = 3;\n  let wrapped = \"hello world\";\n}"
        );
    }

    #[test]
    fn test_nvim_vsplit_pane_with_gutter() {
        let mut engine = make_test_engine(45, 5);
        engine.process_bytes(
            concat!(
                "\x1b[?1049h\x1b[H",
                "tree.lua \u{2502} 10 fn alpha() {\r\n",
                "main.rs  \u{2502} 11   return 1;\r\n",
                "lib.rs   \u{2502} 12 }"
            )
            .as_bytes(),
        );
        let text = get_selected_text(&engine, 14, 0, 20, 2, false);
        assert_eq!(text, "fn alpha() {\n  return 1;\n}");
    }

    #[test]
    fn test_no_false_positive_on_numbered_list_and_numbers() {
        let mut engine = make_test_engine(40, 6);
        engine.process_bytes(b"\x1b[?1049h\x1b[H1. First item\r\n2. Second item\r\n3. Third item");
        assert_eq!(
            get_selected_text(&engine, 0, 0, 20, 2, false),
            "1. First item\n2. Second item\n3. Third item"
        );

        let mut primary = make_test_engine(40, 6);
        primary.process_bytes(b"1 apple\r\n2 banana\r\n3 cherry");
        assert_eq!(
            get_selected_text(&primary, 0, 0, 20, 2, false),
            "1 apple\n2 banana\n3 cherry"
        );
    }

    #[test]
    fn test_tui_cup_wrapped_url_detection_and_copy() {
        let mut engine = make_test_engine(50, 6);
        engine.process_bytes(
            concat!(
                "\x1b[?1049h\x1b[H",
                "\u{2502} Open https://example.com/very/long/path/sub/ \u{2502}\r\n",
                "\u{2502} dir/index.html?foo=1&bar=2                   \u{2502}"
            )
            .as_bytes(),
        );
        let url = find_link_or_path_at(&engine, 6, 1).expect("cup wrapped url");
        assert_eq!(
            url.target,
            "https://example.com/very/long/path/sub/dir/index.html?foo=1&bar=2"
        );
        assert_eq!(url.start_row, 0);
        assert_eq!(url.end_row, 1);

        let copied = get_selected_text(&engine, url.start_col, url.start_row, url.end_col, url.end_row, false);
        assert_eq!(
            copied,
            "https://example.com/very/long/path/sub/dir/index.html?foo=1&bar=2"
        );
    }

    #[test]
    fn test_tui_soft_wrapped_prose_vs_bullets_and_code() {
        let mut engine = make_test_engine(30, 8);
        engine.process_bytes(
            concat!(
                "\x1b[?1049h\x1b[H",
                "  Ini kalimat panjang sekali\r\n",
                "  yang terpotong word wrap\r\n",
                "  - Butir satu\r\n",
                "  - Butir dua"
            )
            .as_bytes(),
        );
        let text = get_selected_text(&engine, 2, 0, 20, 3, false);
        assert_eq!(
            text,
            "Ini kalimat panjang sekali yang terpotong word wrap\n- Butir satu\n- Butir dua"
        );
    }

    #[test]
    fn test_tui_box_padding_dedent_preserves_relative_code_indent() {
        let mut engine = make_test_engine(30, 6);
        engine.process_bytes(
            concat!(
                "\x1b[?1049h\x1b[H",
                "\u{2502}  fn main() {          \u{2502}\r\n",
                "\u{2502}      body();          \u{2502}\r\n",
                "\u{2502}  }                    \u{2502}"
            )
            .as_bytes(),
        );
        let from_text = get_selected_text(&engine, 3, 0, 15, 2, false);
        assert_eq!(from_text, "fn main() {\n    body();\n}");
        let from_padding = get_selected_text(&engine, 1, 0, 23, 2, false);
        assert_eq!(from_padding, "fn main() {\n    body();\n}");
        let onto_walls = get_selected_text(&engine, 0, 0, 24, 2, false);
        assert_eq!(onto_walls, "fn main() {\n    body();\n}");
    }

    #[test]
    fn test_tui_rounded_box_corners_excluded() {
        let mut engine = make_test_engine(20, 5);
        engine.process_bytes(
            concat!(
                "\x1b[?1049h\x1b[H",
                "\u{256d}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{256e}\r\n",
                "\u{2502} alpha  \u{2502}\r\n",
                "\u{2502} beta   \u{2502}\r\n",
                "\u{2570}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{2500}\u{256f}"
            )
            .as_bytes(),
        );
        let text = get_selected_text(&engine, 2, 1, 7, 2, false);
        assert_eq!(text, "alpha\nbeta");
    }

    #[test]
    fn test_main_screen_padded_cli_prose_and_hanging_bullet_wrap() {
        let mut engine = make_test_engine(45, 8);
        engine.process_bytes(
            concat!(
                "  Paragraf panjang yang dicetak oleh\r\n",
                "  terminal CLI di main screen.\r\n",
                "  - Item penting yang terbungkus ke\r\n",
                "    baris berikutnya secara otomatis"
            )
            .as_bytes(),
        );
        let text = get_selected_text(&engine, 2, 0, 36, 3, false);
        assert_eq!(
            text,
            "Paragraf panjang yang dicetak oleh terminal CLI di main screen.\n- Item penting yang terbungkus ke baris berikutnya secara otomatis"
        );
    }

    #[test]
    fn test_columnar_table_not_falsely_joined() {
        let mut engine = make_test_engine(60, 5);
        engine.process_bytes(
            concat!(
                "-rw-r--r--   1 user  group    1234  file_alpha.txt\r\n",
                "-rwxr-xr-x   1 user  group    5678  script_beta.sh"
            )
            .as_bytes(),
        );
        let text = get_selected_text(&engine, 0, 0, 55, 1, false);
        assert_eq!(
            text,
            "-rw-r--r--   1 user  group    1234  file_alpha.txt\n-rwxr-xr-x   1 user  group    5678  script_beta.sh"
        );
    }

    #[test]
    fn test_leading_wide_char_spacer_wrap() {
        let mut engine = make_test_engine(6, 4);
        // 5 ASCII chars + wide CJK char forces CJK char to wrap to row 1 with LEADING_WIDE_CHAR_SPACER
        engine.process_bytes("abcde\u{65e5}f".as_bytes());
        let text = get_selected_text(&engine, 0, 0, 5, 1, false);
        assert_eq!(text, "abcde\u{65e5}f");
        // Block selection starting directly at LEADING_WIDE_CHAR_SPACER (col 5, row 0) must NOT duplicate 'e'
        let spacer_only = get_selected_text(&engine, 5, 0, 5, 0, true);
        assert_eq!(spacer_only, "");
    }
}
