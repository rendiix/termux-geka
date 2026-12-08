use alacritty_terminal::grid::{Dimensions, Grid};
use alacritty_terminal::index::{Column, Line};
use alacritty_terminal::term::cell::{Cell, Flags};

use crate::engine::TerminalEngine;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) struct GutterInfo {
    pub(super) content_start_col: i32,
    pub(super) sep_bar_col: Option<i32>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum GutterRowKind {
    Numbered(u32),
    BlankContinuation,
    TildeEof,
    NonMatching,
}

#[derive(Debug, Clone, Copy)]
pub(super) struct GutterCandidate {
    pub(super) content_start_col: i32,
    pub(super) sep_bar_col: Option<i32>,
}

#[inline]
fn is_gutter_bar(c: char) -> bool {
    matches!(c, '│' | '┃' | '║' | '┆' | '┊' | '┇' | '┋' | '|' | '▏' | '▎' | '▍')
}

fn row_has_non_space_after(grid: &Grid<Cell>, row: i32, start_col: i32, end_col: i32) -> bool {
    let row_cells = &grid[Line(row)];
    for c in start_col..=end_col {
        let cell = &row_cells[Column(c as usize)];
        if !cell.flags.intersects(Flags::WIDE_CHAR_SPACER | Flags::LEADING_WIDE_CHAR_SPACER)
            && (cell.c != ' ' || cell.zerowidth().is_some_and(|z| !z.is_empty()))
        {
            return true;
        }
    }
    false
}

fn is_single_sign_marker(c: char) -> bool {
    if c.is_ascii_digit() || c == ' ' {
        return false;
    }
    if matches!(
        c,
        '.' | ',' | ';' | ':' | '(' | ')' | '[' | ']' | '{' | '}' | '"' | '\'' | '`' | '/'
            | '\\' | '<' | '>' | '=' | '@' | '$' | '%' | '#'
    ) {
        return false;
    }
    if is_gutter_bar(c) || matches!(c, '+' | '-' | '~' | '>' | '?' | '!') {
        return true;
    }
    !c.is_ascii()
}

fn is_sign_prefix_only(
    grid: &Grid<Cell>,
    row: i32,
    start_col: i32,
    end_excl: i32,
) -> bool {
    let row_cells = &grid[Line(row)];
    let mut non_space_count = 0usize;
    let mut skip_spacer = false;
    for c in start_col..end_excl {
        let cell = &row_cells[Column(c as usize)];
        if cell.flags.intersects(Flags::WIDE_CHAR_SPACER | Flags::LEADING_WIDE_CHAR_SPACER) {
            if skip_spacer {
                skip_spacer = false;
                continue;
            }
            return false;
        }
        skip_spacer = cell.flags.contains(Flags::WIDE_CHAR);
        if cell.c == ' ' {
            continue;
        }
        if non_space_count > 0 {
            return false;
        }
        let next_is_space = (c + if skip_spacer { 2 } else { 1 }) < end_excl
            && row_cells[Column((c + if skip_spacer { 2 } else { 1 }) as usize)].c == ' ';
        let is_diag_letter = c_char_as_diag(cell.c).is_some() && next_is_space;
        if is_single_sign_marker(cell.c) || is_diag_letter {
            non_space_count += 1;
        } else {
            return false;
        }
    }
    true
}

#[inline]
fn c_char_as_diag(c: char) -> Option<char> {
    if matches!(c, 'E' | 'W' | 'I' | 'H' | 'D' | 'M' | 'A' | 'R' | 'U') {
        Some(c)
    } else {
        None
    }
}

/// Parses optional sign prefix + digits ending at `num_end`, returning
/// `(number, num_start, num_end, leading_spaces_before_digits, valid_prefix)`.
fn parse_gutter_digits(
    grid: &Grid<Cell>,
    row: i32,
    pane_left: i32,
    max_col_incl: i32,
) -> Option<(u32, i32, i32, usize, bool)> {
    let row_cells = &grid[Line(row)];
    let scan_end = (pane_left + 12).min(max_col_incl + 1);
    let mut c = pane_left;
    let mut used_sign = false;

    while c < scan_end {
        let cell = &row_cells[Column(c as usize)];
        if cell.flags.intersects(Flags::WIDE_CHAR_SPACER | Flags::LEADING_WIDE_CHAR_SPACER) {
            c += 1;
            continue;
        }
        if cell.c == ' ' {
            c += 1;
            continue;
        }
        if cell.c.is_ascii_digit() {
            break;
        }
        if used_sign {
            return None;
        }
        let width = if cell.flags.contains(Flags::WIDE_CHAR) {
            2
        } else {
            1
        };
        let next_c = c + width;
        let next_is_space_or_digit = next_c < scan_end && {
            let nc = row_cells[Column(next_c as usize)].c;
            nc == ' ' || nc.is_ascii_digit()
        };
        let diag = c_char_as_diag(cell.c).is_some()
            && next_c < scan_end
            && row_cells[Column(next_c as usize)].c == ' ';
        if !(is_single_sign_marker(cell.c) && next_is_space_or_digit) && !diag {
            return None;
        }
        used_sign = true;
        c += width;
    }

    if c >= scan_end || !row_cells[Column(c as usize)].c.is_ascii_digit() {
        return None;
    }

    let num_start = c;
    let leading_spaces = (num_start - pane_left) as usize;
    let mut val: u32 = 0;
    let mut digits = 0;
    while c < scan_end && digits < 6 {
        let cell = &row_cells[Column(c as usize)];
        if !cell.c.is_ascii_digit() {
            break;
        }
        val = val * 10 + (cell.c as u32 - '0' as u32);
        digits += 1;
        c += 1;
    }
    if digits == 0 || (c < max_col_incl + 1 && row_cells[Column(c as usize)].c.is_ascii_digit()) {
        return None;
    }
    Some((val, num_start, c, leading_spaces, !used_sign))
}

fn collect_gutter_candidates(
    grid: &Grid<Cell>,
    ctx_lo: i32,
    ctx_hi: i32,
    pane_left: i32,
    pane_right: i32,
) -> Vec<GutterCandidate> {
    let mut out = Vec::new();
    for r in ctx_lo..=ctx_hi {
        let Some((_, _, num_end, _, _)) = parse_gutter_digits(grid, r, pane_left, pane_right) else {
            continue;
        };
        if num_end > pane_right {
            continue;
        }
        let ch_after = grid[Line(r)][Column(num_end as usize)].c;
        if ch_after != ' ' && !is_gutter_bar(ch_after) {
            continue;
        }

        // Check bar separator within 0..=1 spaces after digits
        let mut bar_col = None;
        if is_gutter_bar(ch_after) {
            bar_col = Some(num_end);
        } else if num_end < pane_right && is_gutter_bar(grid[Line(r)][Column((num_end + 1) as usize)].c) {
            bar_col = Some(num_end + 1);
        }

        let cand = if let Some(bc) = bar_col {
            // See if there is a separator space after bar on this row
            let cs = if bc < pane_right && grid[Line(r)][Column((bc + 1) as usize)].c == ' ' {
                bc + 2
            } else {
                bc + 1
            };
            GutterCandidate {
                content_start_col: cs.min(pane_right + 1),
                sep_bar_col: Some(bc),
            }
        } else {
            // Space separator: consume exactly 1 space after right-aligned digits
            GutterCandidate {
                content_start_col: (num_end + 1).min(pane_right + 1),
                sep_bar_col: None,
            }
        };

        if cand.content_start_col <= pane_right
            && !out.iter().any(|x: &GutterCandidate| {
                x.content_start_col == cand.content_start_col && x.sep_bar_col == cand.sep_bar_col
            })
        {
            out.push(cand);
        }
    }
    out
}

pub(super) fn classify_gutter_row(
    grid: &Grid<Cell>,
    row: i32,
    pane_left: i32,
    pane_right: i32,
    cand: GutterCandidate,
    allow_blank_continuation: bool,
) -> GutterRowKind {
    let cs = cand.content_start_col;
    if cs > pane_right {
        return GutterRowKind::NonMatching;
    }

    let row_cells = &grid[Line(row)];
    if let Some((num, num_start, num_end, _, plain_spaces_only)) =
        parse_gutter_digits(grid, row, pane_left, pane_right)
    {
        if let Some(bc) = cand.sep_bar_col {
            if num_end <= bc
                && bc - num_end <= 2
                && is_gutter_bar(row_cells[Column(bc as usize)].c)
                && (num_end..bc).all(|c| row_cells[Column(c as usize)].c == ' ')
                && (bc + 1..cs).all(|c| row_cells[Column(c as usize)].c == ' ')
            {
                return GutterRowKind::Numbered(num);
            }
        } else if num_end == cs - 1
            && row_cells[Column((cs - 1) as usize)].c == ' '
        {
            return GutterRowKind::Numbered(num);
        } else if num_end < cs
            && cs - num_end <= 4
            && (num_start == pane_left || !plain_spaces_only)
            && (num_end..cs).all(|c| row_cells[Column(c as usize)].c == ' ')
        {
            // Hybrid number + relativenumber left-aligned current line (e.g. `42  code`)
            return GutterRowKind::Numbered(num);
        }
    }

    // Check Vim/Neovim `~` EOF line
    let first_non_space = (pane_left..=pane_right)
        .find(|&c| row_cells[Column(c as usize)].c != ' ');
    if let Some(tc) = first_non_space {
        if tc < cs
            && row_cells[Column(tc as usize)].c == '~'
            && !row_has_non_space_after(grid, row, tc + 1, pane_right)
        {
            return GutterRowKind::TildeEof;
        }
    }

    if allow_blank_continuation {
        let gutter_ok = if let Some(bc) = cand.sep_bar_col {
            is_gutter_bar(row_cells[Column(bc as usize)].c)
                && is_sign_prefix_only(grid, row, pane_left, bc)
                && (bc + 1..cs).all(|c| row_cells[Column(c as usize)].c == ' ')
        } else {
            is_sign_prefix_only(grid, row, pane_left, cs)
        };
        if gutter_ok && row_has_non_space_after(grid, row, cs, pane_right) {
            return GutterRowKind::BlankContinuation;
        }
    }

    GutterRowKind::NonMatching
}

fn score_gutter_candidate(
    engine: &TerminalEngine,
    pane_left: i32,
    pane_right: i32,
    sy: i32,
    ey: i32,
    cand: GutterCandidate,
) -> Option<(usize, usize)> {
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    let ctx_lo = (sy - 6).max(min_row);
    let ctx_hi = (ey + 6).min(max_row);

    let mut nums = Vec::new();
    let mut tilde_rows = 0usize;
    let mut prev_was_editor = false;
    let mut sel_non_empty = 0usize;
    let mut sel_matched = 0usize;

    for r in ctx_lo..=ctx_hi {
        let kind = classify_gutter_row(grid, r, pane_left, pane_right, cand, prev_was_editor);
        prev_was_editor = matches!(kind, GutterRowKind::Numbered(_) | GutterRowKind::BlankContinuation);
        match kind {
            GutterRowKind::Numbered(n) => nums.push(n),
            GutterRowKind::TildeEof => tilde_rows += 1,
            GutterRowKind::BlankContinuation | GutterRowKind::NonMatching => {},
        }
        if r >= sy && r <= ey && row_has_non_space_after(grid, r, pane_left, pane_right) {
            sel_non_empty += 1;
            if !matches!(kind, GutterRowKind::NonMatching) {
                sel_matched += 1;
            }
        }
    }

    if nums.len() < 2 {
        return None;
    }

    let mut consistent_pairs = 0usize;
    let mut diff_one_pairs = 0usize;
    let total_pairs = nums.len().saturating_sub(1);
    for w in nums.windows(2) {
        let (a, b) = (w[0], w[1]);
        if b == a + 1 || a == b + 1 {
            consistent_pairs += 1;
            diff_one_pairs += 1;
        } else if (a == 1 && b > 1) || (a > 1 && b == 1) {
            // Hybrid relativenumber transition around cursor line
            consistent_pairs += 1;
        } else if b > a && b - a <= 50 {
            // Folded lines gap
            consistent_pairs += 1;
        }
    }

    if total_pairs == 0 || diff_one_pairs == 0 || consistent_pairs * 4 < total_pairs * 3 {
        return None;
    }

    let in_tui_or_split = engine.is_alt_screen() || pane_left > 0 || pane_right < cols - 1;
    let enough_rows = if in_tui_or_split {
        nums.len() >= 3 || (nums.len() >= 2 && (cand.sep_bar_col.is_some() || tilde_rows >= 1))
    } else {
        (cand.sep_bar_col.is_some() && nums.len() >= 3)
            || (nums.len() >= 5 && diff_one_pairs >= 4 && tilde_rows >= 1)
    };
    if !enough_rows {
        return None;
    }

    if sel_non_empty > 0 && sel_matched * 100 < sel_non_empty * 70 {
        return None;
    }

    Some((nums.len(), if cand.sep_bar_col.is_some() { 1 } else { 0 }))
}

pub(super) fn detect_editor_gutter(
    engine: &TerminalEngine,
    pane_left: i32,
    pane_right: i32,
    sy: i32,
    ey: i32,
) -> Option<GutterInfo> {
    let grid = engine.term.grid();
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    let ctx_lo = (sy - 6).max(min_row);
    let ctx_hi = (ey + 6).min(max_row);

    let candidates = collect_gutter_candidates(grid, ctx_lo, ctx_hi, pane_left, pane_right);
    if candidates.is_empty() {
        return None;
    }

    let mut best: Option<((usize, usize), GutterCandidate)> = None;
    for cand in candidates {
        // When without bar separator, ensure a space exists right at content_start_col - 1 across rows
        if let Some(score) = score_gutter_candidate(engine, pane_left, pane_right, sy, ey, cand) {
            let better = match best {
                None => true,
                Some((best_score, best_cand)) => {
                    score > best_score
                        || (score == best_score
                            && cand.content_start_col < best_cand.content_start_col)
                },
            };
            if better {
                best = Some((score, cand));
            }
        }
    }

    best.map(|(_, cand)| GutterInfo {
        content_start_col: cand.content_start_col,
        sep_bar_col: cand.sep_bar_col,
    })
}
