use std::sync::OnceLock;

use alacritty_terminal::grid::{Dimensions, Grid};
use alacritty_terminal::index::{Column, Line};
use alacritty_terminal::term::cell::{Cell, Flags};
use regex_lite::Regex;

use super::gutter::{
    classify_gutter_row, detect_editor_gutter, GutterCandidate, GutterInfo, GutterRowKind,
};
use super::{
    extract_row_slice_meta, is_tui_border, is_word_char, row_is_wrapped, DetectedTarget,
};
use crate::engine::TerminalEngine;

fn url_regex() -> &'static Regex {
    static URL_RE: OnceLock<Regex> = OnceLock::new();
    URL_RE.get_or_init(|| {
        Regex::new(
            r#"(?i)(?:(?:dav|dict|dns|file|finger|ftps?|git|gemini|gopher|https?|imaps?|irc[6s]?|ip[fn]s|ldaps?|pop3s?|rediss?|rsync|rtsp[su]?|sftp|smbs?|smtps?|ssh|svn(?:\+ssh)?|tcp|telnet|tftp|udp|vnc|wss?)://|mailto:|www\.)[^\s<>"'`{}\[\]|\\^]+"#,
        )
        .expect("valid url regex")
    })
}

fn path_regex() -> &'static Regex {
    static PATH_RE: OnceLock<Regex> = OnceLock::new();
    PATH_RE.get_or_init(|| {
        Regex::new(r#"(?:~|(?:\.\.?))?/[^\s<>"'`{}\[\]|\\^*?;,]+(?::\d+(?::\d+)?)?"#)
            .expect("valid path regex")
    })
}

fn trim_trailing_url_punct(raw: &str) -> &str {
    let mut open_paren = 0usize;
    let mut close_paren = 0usize;
    let mut open_bracket = 0usize;
    let mut close_bracket = 0usize;
    for b in raw.bytes() {
        match b {
            b'(' => open_paren += 1,
            b')' => close_paren += 1,
            b'[' => open_bracket += 1,
            b']' => close_bracket += 1,
            _ => {}
        }
    }

    let mut s = raw;
    while let Some(&last) = s.as_bytes().last() {
        if matches!(last, b'.' | b',' | b';' | b':' | b'!' | b'?' | b'\'' | b'"') {
            s = &s[..s.len() - 1];
            continue;
        }
        if last == b')' && close_paren > open_paren {
            close_paren -= 1;
            s = &s[..s.len() - 1];
            continue;
        }
        if last == b']' && close_bracket > open_bracket {
            close_bracket -= 1;
            s = &s[..s.len() - 1];
            continue;
        }
        break;
    }
    s
}

#[inline]
fn token_looks_like_url_or_path(tok: &str) -> (bool, bool) {
    let is_url = tok.contains("://") || tok.starts_with("www.");
    let is_path = tok.starts_with('/')
        || tok.starts_with("~/")
        || tok.starts_with("./")
        || tok.starts_with("../");
    (is_url, is_path)
}

#[inline]
fn starts_with_url_scheme(tok: &str) -> bool {
    let bytes = tok.as_bytes();
    if bytes.get(..7).is_some_and(|p| p.eq_ignore_ascii_case(b"mailto:"))
        || bytes.get(..4).is_some_and(|p| p.eq_ignore_ascii_case(b"www."))
    {
        return true;
    }
    if let Some((scheme, _)) = tok.split_once("://") {
        let s = scheme.to_ascii_lowercase();
        return matches!(
            s.as_str(),
            "dav"
                | "dict"
                | "dns"
                | "file"
                | "finger"
                | "ftp"
                | "ftps"
                | "git"
                | "gemini"
                | "gopher"
                | "http"
                | "https"
                | "imap"
                | "imaps"
                | "irc"
                | "irc6"
                | "ircs"
                | "ipfs"
                | "ipns"
                | "ldap"
                | "ldaps"
                | "pop3"
                | "pop3s"
                | "redis"
                | "rediss"
                | "rsync"
                | "rtsp"
                | "rtsps"
                | "rtspu"
                | "sftp"
                | "smb"
                | "smbs"
                | "smtp"
                | "smtps"
                | "ssh"
                | "svn"
                | "svn+ssh"
                | "tcp"
                | "telnet"
                | "tftp"
                | "udp"
                | "vnc"
                | "ws"
                | "wss"
        );
    }
    false
}

fn is_valid_url_path_cont_token(tok: &str) -> bool {
    if tok.is_empty() {
        return false;
    }
    let trimmed = trim_trailing_url_punct(tok);
    if trimmed.is_empty() {
        return false;
    }
    !trimmed.chars().any(|c| {
        c.is_whitespace() || matches!(c, '<' | '>' | '"' | '\'' | '`' | '{' | '}' | '|' | '\\' | '^')
    })
}

pub(super) fn is_broken_url_continuation(
    prev_trimmed_end: &str,
    next_trimmed_start: &str,
    prev_remaining_cols: i32,
) -> bool {
    if prev_trimmed_end.is_empty() || next_trimmed_start.is_empty() {
        return false;
    }
    let Some(first_next) = next_trimmed_start.chars().next() else {
        return false;
    };
    if first_next.is_whitespace()
        || is_tui_border(first_next)
        || matches!(first_next, '•' | '·' | '$' | '%' | '<' | '>' | '"' | '\'' | '`')
    {
        return false;
    }
    // Check last char before newline wasn't whitespace
    if prev_trimmed_end.chars().last().is_some_and(char::is_whitespace) {
        return false;
    }

    let last_tok = prev_trimmed_end
        .split_whitespace()
        .last()
        .unwrap_or(prev_trimmed_end);
    let (is_url, is_path) = token_looks_like_url_or_path(last_tok);
    if !is_url && !is_path {
        return false;
    }

    let next_tok = next_trimmed_start
        .split_whitespace()
        .next()
        .unwrap_or(next_trimmed_start);
    if !is_valid_url_path_cont_token(next_tok) {
        return false;
    }
    // Stacked separate URLs or stacked separate `/` paths in lists must not merge blindly
    if starts_with_url_scheme(next_tok) && !last_tok.ends_with('=') {
        return false;
    }
    if is_path && !is_url && next_tok.starts_with('/') && prev_remaining_cols > 2 {
        return false;
    }

    if prev_remaining_cols <= 6 {
        return true;
    }
    let breakable_tail = is_url
        || last_tok.ends_with('/')
        || last_tok.ends_with('-')
        || last_tok.ends_with('_')
        || last_tok.ends_with('=')
        || last_tok.ends_with('&')
        || last_tok.ends_with('?');
    let next_len = next_tok.chars().count() as i32;
    breakable_tail && next_len > prev_remaining_cols
}


const MAX_LOGICAL_SPAN_HALF_ROWS: i32 = 64;

struct LogicalSpan {
    text: String,
    char_starts: Vec<usize>,
    char_coords: Vec<(i32, i32)>,
    cursor_char_idx: usize,
}

fn find_row_horizontal_pane(grid: &Grid<Cell>, col: i32, row: i32, cols: i32) -> (i32, i32) {
    let row_cells = &grid[Line(row)];
    let mut pane_left = 0i32;
    for c in (0..col).rev() {
        if is_tui_border(row_cells[Column(c as usize)].c) {
            pane_left = c + 1;
            break;
        }
    }
    let mut pane_right = cols - 1;
    for c in (col + 1)..cols {
        if is_tui_border(row_cells[Column(c as usize)].c) {
            pane_right = c - 1;
            break;
        }
    }
    (pane_left, pane_right)
}

fn row_respects_walls(grid: &Grid<Cell>, row: i32, pane_left: i32, pane_right: i32) -> bool {
    let row_cells = &grid[Line(row)];
    if pane_left > 0 && !is_tui_border(row_cells[Column((pane_left - 1) as usize)].c) {
        return false;
    }
    if pane_right + 1 < grid.columns() as i32
        && !is_tui_border(row_cells[Column((pane_right + 1) as usize)].c)
    {
        return false;
    }
    !(pane_left..=pane_right).any(|c| is_tui_border(row_cells[Column(c as usize)].c))
}

fn can_join_logical_rows(
    engine: &TerminalEngine,
    upper_row: i32,
    lower_row: i32,
    pane_left: i32,
    content_left: i32,
    pane_right: i32,
    gutter: Option<GutterInfo>,
) -> Option<bool> {
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;

    if pane_left == 0 && pane_right == cols - 1 && gutter.is_none() && row_is_wrapped(engine, upper_row) {
        return Some(false); // hardware wrap: keep raw cells across full row
    }

    if !row_respects_walls(grid, upper_row, pane_left, pane_right)
        || !row_respects_walls(grid, lower_row, pane_left, pane_right)
    {
        return None;
    }

    if let Some(g) = gutter {
        let cand = GutterCandidate {
            content_start_col: g.content_start_col,
            sep_bar_col: g.sep_bar_col,
        };
        if classify_gutter_row(grid, lower_row, pane_left, pane_right, cand, true)
            == GutterRowKind::BlankContinuation
        {
            return Some(true);
        }
    }

    let (u_raw, u_last_non_space) = extract_row_slice_meta(engine, upper_row, content_left, pane_right);
    let (l_raw, _) = extract_row_slice_meta(engine, lower_row, content_left, pane_right);
    let u_trimmed = u_raw.trim_end_matches(' ');
    let l_trimmed = l_raw.trim_start_matches(' ').trim_end_matches(' ');
    let u_remaining = u_last_non_space
        .map(|lc| (pane_right - lc).max(0))
        .unwrap_or(pane_right - content_left + 1);
    if is_broken_url_continuation(u_trimmed, l_trimmed, u_remaining) {
        return Some(true);
    }

    None
}

fn build_pane_logical_span(
    engine: &TerminalEngine,
    col: i32,
    row: i32,
) -> Option<LogicalSpan> {
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if cols <= 0 || row < min_row || row > max_row || col < 0 || col >= cols {
        return None;
    }
    if is_tui_border(grid[Line(row)][Column(col as usize)].c) {
        return None;
    }

    let (pane_left, pane_right) = find_row_horizontal_pane(grid, col, row, cols);
    if pane_left > pane_right || col < pane_left || col > pane_right {
        return None;
    }

    let gutter = detect_editor_gutter(engine, pane_left, pane_right, row, row)
        .filter(|g| col >= g.content_start_col);
    let content_left = gutter.map(|g| g.content_start_col).unwrap_or(pane_left);

    let span_min_row = min_row.max(row.saturating_sub(MAX_LOGICAL_SPAN_HALF_ROWS));
    let span_max_row = max_row.min(row.saturating_add(MAX_LOGICAL_SPAN_HALF_ROWS));

    let mut start_row = row;
    let mut soft_joins: Vec<bool> = Vec::new();
    while start_row > span_min_row {
        if let Some(soft) = can_join_logical_rows(
            engine,
            start_row - 1,
            start_row,
            pane_left,
            content_left,
            pane_right,
            gutter,
        ) {
            soft_joins.push(soft);
            start_row -= 1;
        } else {
            break;
        }
    }
    soft_joins.reverse();

    let mut end_row = row;
    while end_row < span_max_row {
        if let Some(soft) = can_join_logical_rows(
            engine,
            end_row,
            end_row + 1,
            pane_left,
            content_left,
            pane_right,
            gutter,
        ) {
            soft_joins.push(soft);
            end_row += 1;
        } else {
            break;
        }
    }

    let span_rows = (end_row - start_row + 1).max(0) as usize;
    let est_cells = span_rows.saturating_mul((pane_right - content_left + 1).max(0) as usize);
    let mut text = String::with_capacity(est_cells);
    let mut char_starts = Vec::with_capacity(est_cells);
    let mut char_coords = Vec::with_capacity(est_cells);
    let mut cursor_char_idx = 0usize;
    let mut found_cursor = false;

    for r in start_row..=end_row {
        let idx = (r - start_row) as usize;
        let soft_joined_prev = idx > 0 && soft_joins.get(idx - 1).copied().unwrap_or(false);
        let soft_joined_next = soft_joins.get(idx).copied().unwrap_or(false);

        let row_cells = &grid[Line(r)];
        let mut c_lo = content_left;
        let mut c_hi = pane_right;

        if soft_joined_prev && gutter.is_none() {
            while c_lo <= c_hi && row_cells[Column(c_lo as usize)].c == ' ' {
                c_lo += 1;
            }
        }
        if soft_joined_next {
            while c_hi >= c_lo && row_cells[Column(c_hi as usize)].c == ' ' {
                c_hi -= 1;
            }
        }
        if c_lo > c_hi {
            continue;
        }

        let mut prev_wide = false;
        for c in c_lo..=c_hi {
            let cell = &row_cells[Column(c as usize)];
            if cell.flags.contains(Flags::LEADING_WIDE_CHAR_SPACER) {
                prev_wide = false;
                continue;
            }
            if cell.flags.contains(Flags::WIDE_CHAR_SPACER) && prev_wide {
                prev_wide = false;
                if r == row && c == col && c > c_lo && !char_coords.is_empty() {
                    cursor_char_idx = char_coords.len() - 1;
                    found_cursor = true;
                }
                continue;
            }
            if is_tui_border(cell.c) {
                prev_wide = false;
                if r == row && c == col {
                    return None;
                }
                continue;
            }
            let start_byte = text.len();
            if r == row && c == col {
                cursor_char_idx = char_starts.len();
                found_cursor = true;
            }
            let ch_out = if cell.flags.contains(Flags::WIDE_CHAR_SPACER) {
                ' '
            } else {
                cell.c
            };
            text.push(ch_out);
            char_starts.push(start_byte);
            char_coords.push((c, r));
            if let Some(extra) = cell.zerowidth() {
                for &z in extra {
                    let sb = text.len();
                    text.push(z);
                    char_starts.push(sb);
                    char_coords.push((c, r));
                }
            }
            prev_wide = cell.flags.contains(Flags::WIDE_CHAR);
        }
    }

    if !found_cursor || char_coords.is_empty() {
        return None;
    }

    Some(LogicalSpan {
        text,
        char_starts,
        char_coords,
        cursor_char_idx,
    })
}

fn byte_range_to_char_indices(
    span: &LogicalSpan,
    b_start: usize,
    b_end: usize,
) -> Option<(usize, usize)> {
    let cs = span.char_starts.partition_point(|&b| b < b_start);
    let ce = span.char_starts.partition_point(|&b| b < b_end);
    if cs < ce && ce <= span.char_coords.len() {
        Some((cs, ce - 1))
    } else {
        None
    }
}

fn find_link_or_path_with_span(
    engine: &TerminalEngine,
    col: i32,
    row: i32,
    span_opt: Option<&LogicalSpan>,
) -> Option<DetectedTarget> {
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if cols <= 0 || row < min_row || row > max_row || col < 0 || col >= cols {
        return None;
    }

    // 1. Check explicit OSC 8 hyperlink on tapped cell
    let tapped = &grid[Line(row)][Column(col as usize)];
    if let Some(hl) = tapped.hyperlink() {
        let target_id = hl.id().to_string();
        let target_uri = hl.uri().to_string();
        let owned_span;
        let span_ref = match span_opt {
            Some(s) => Some(s),
            None => {
                owned_span = build_pane_logical_span(engine, col, row);
                owned_span.as_ref()
            }
        };
        if let Some(span) = span_ref {
            let mut cs = span.cursor_char_idx;
            while cs > 0 {
                let (pc, pr) = span.char_coords[cs - 1];
                if grid[Line(pr)][Column(pc as usize)]
                    .hyperlink()
                    .is_some_and(|h| h.id() == target_id)
                {
                    cs -= 1;
                } else {
                    break;
                }
            }
            let mut ce = span.cursor_char_idx;
            while ce + 1 < span.char_coords.len() {
                let (nc, nr) = span.char_coords[ce + 1];
                if grid[Line(nr)][Column(nc as usize)]
                    .hyperlink()
                    .is_some_and(|h| h.id() == target_id)
                {
                    ce += 1;
                } else {
                    break;
                }
            }
            let (x1, y1) = span.char_coords[cs];
            let (x2, y2) = span.char_coords[ce];
            return Some(DetectedTarget {
                kind: 0,
                target: target_uri,
                start_col: x1,
                start_row: y1,
                end_col: x2,
                end_row: y2,
            });
        }
        return Some(DetectedTarget {
            kind: 0,
            target: target_uri,
            start_col: col,
            start_row: row,
            end_col: col,
            end_row: row,
        });
    }

    // 2. Scan logical pane span for URL first, then File Path
    let owned_span;
    let span = match span_opt {
        Some(s) => s,
        None => {
            owned_span = build_pane_logical_span(engine, col, row)?;
            &owned_span
        }
    };
    let cursor_byte = span.char_starts[span.cursor_char_idx];

    for m in url_regex().find_iter(&span.text) {
        if m.start() > cursor_byte {
            break;
        }
        let trimmed = trim_trailing_url_punct(m.as_str());
        let end_byte = m.start() + trimmed.len();
        if cursor_byte >= m.start() && cursor_byte < end_byte {
            if let Some((cs, ce)) = byte_range_to_char_indices(span, m.start(), end_byte) {
                let target = if trimmed.starts_with("www.") {
                    format!("https://{trimmed}")
                } else {
                    trimmed.to_string()
                };
                let (x1, y1) = span.char_coords[cs];
                let (x2, y2) = span.char_coords[ce];
                return Some(DetectedTarget {
                    kind: 0,
                    target,
                    start_col: x1,
                    start_row: y1,
                    end_col: x2,
                    end_row: y2,
                });
            }
        }
    }

    for m in path_regex().find_iter(&span.text) {
        if m.start() > cursor_byte {
            break;
        }
        let trimmed = trim_trailing_url_punct(m.as_str());
        if trimmed.len() <= 1 || trimmed == "//" {
            continue;
        }
        let end_byte = m.start() + trimmed.len();
        if cursor_byte >= m.start() && cursor_byte < end_byte {
            if let Some((cs, ce)) = byte_range_to_char_indices(span, m.start(), end_byte) {
                let (x1, y1) = span.char_coords[cs];
                let (x2, y2) = span.char_coords[ce];
                return Some(DetectedTarget {
                    kind: 1,
                    target: trimmed.to_string(),
                    start_col: x1,
                    start_row: y1,
                    end_col: x2,
                    end_row: y2,
                });
            }
        }
    }

    None
}

pub fn find_link_or_path_at(
    engine: &TerminalEngine,
    col: i32,
    row: i32,
) -> Option<DetectedTarget> {
    find_link_or_path_with_span(engine, col, row, None)
}

pub fn get_hyperlink_at(engine: &TerminalEngine, col: i32, row: i32) -> Option<String> {
    let target = find_link_or_path_at(engine, col, row)?;
    if target.kind == 0 {
        Some(target.target)
    } else {
        None
    }
}

/// Expands selection around (col, row):
/// - mode 0: semantic word / OSC 8 hyperlink / URL / file path inside TUI pane bounds
/// - mode 1: full logical line inside TUI pane bounds (trimmed of outer spaces)
pub fn expand_selection(engine: &TerminalEngine, col: i32, row: i32, mode: i32) -> [i32; 4] {
    let grid = engine.term.grid();
    let cols = grid.columns() as i32;
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;
    if cols <= 0 || row < min_row || row > max_row || col < 0 || col >= cols {
        return [col, row, col, row];
    }

    if is_tui_border(grid[Line(row)][Column(col as usize)].c) {
        return [col, row, col, row];
    }

    let Some(span) = build_pane_logical_span(engine, col, row) else {
        return [col, row, col, row];
    };

    if mode == 1 {
        let mut cs = 0usize;
        while cs < span.char_coords.len()
            && span.text[span.char_starts[cs]..]
                .chars()
                .next()
                .is_some_and(|c| c == ' ')
        {
            cs += 1;
        }
        let mut ce = span.char_coords.len().saturating_sub(1);
        while ce > cs
            && span.text[span.char_starts[ce]..]
                .chars()
                .next()
                .is_some_and(|c| c == ' ')
        {
            ce -= 1;
        }
        if cs <= ce {
            let (x1, y1) = span.char_coords[cs];
            let (x2, y2) = span.char_coords[ce];
            return [x1, y1, x2, y2];
        }
        return [col, row, col, row];
    }

    // Prefer full URL / file path / OSC 8 when tapping inside one (reusing already-built span).
    if let Some(target) = find_link_or_path_with_span(engine, col, row, Some(&span)) {
        return [
            target.start_col,
            target.start_row,
            target.end_col,
            target.end_row,
        ];
    }

    let char_count = span.char_starts.len();
    let idx = span.cursor_char_idx;
    if char_count == 0 || idx >= char_count {
        return [col, row, col, row];
    }
    let char_at = |ci: usize| -> char {
        let start = span.char_starts[ci];
        let end = span.char_starts.get(ci + 1).copied().unwrap_or(span.text.len());
        span.text[start..end].chars().next().unwrap_or(' ')
    };
    if !is_word_char(char_at(idx)) {
        return [col, row, col, row];
    }

    let mut cs = idx;
    while cs > 0 && is_word_char(char_at(cs - 1)) {
        cs -= 1;
    }
    let mut ce = idx;
    while ce + 1 < char_count && is_word_char(char_at(ce + 1)) {
        ce += 1;
    }
    let (x1, y1) = span.char_coords[cs];
    let (x2, y2) = span.char_coords[ce];
    [x1, y1, x2, y2]
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::tests::make_test_engine;

    #[test]
    fn test_modern_url_schemes_and_trailing_punct() {
        let mut engine = make_test_engine(80, 4);
        engine.process_bytes(b"(wss://example.com/ws?a=1.) sftp://host/path, https://en.wikipedia.org/wiki/Rust_(lang).");

        let wss = find_link_or_path_at(&engine, 5, 0).expect("wss url");
        assert_eq!(wss.target, "wss://example.com/ws?a=1");

        let sftp = find_link_or_path_at(&engine, 32, 0).expect("sftp url");
        assert_eq!(sftp.target, "sftp://host/path");

        let wiki = find_link_or_path_at(&engine, 55, 0).expect("wiki balanced paren url");
        assert_eq!(wiki.target, "https://en.wikipedia.org/wiki/Rust_(lang)");
    }
}

