use alacritty_terminal::grid::Dimensions;
use alacritty_terminal::index::{Column, Line};
use alacritty_terminal::term::cell::Flags;
use regex_lite::RegexBuilder;

use crate::engine::TerminalEngine;

enum SearchMatcher<'a> {
    LiteralExact(Box<memchr::memmem::Finder<'a>>),
    LiteralAsciiFold {
        needle: &'a [u8],
        first_lo: u8,
        first_hi: u8,
    },
    Regex(regex_lite::Regex),
}

impl<'a> SearchMatcher<'a> {
    fn new(query: &'a str, case_sensitive: bool, use_regex: bool) -> Option<Self> {
        if !use_regex {
            if case_sensitive {
                return Some(Self::LiteralExact(Box::new(memchr::memmem::Finder::new(
                    query.as_bytes(),
                ))));
            }
            if query.is_ascii() {
                let needle = query.as_bytes();
                let first = needle[0];
                return Some(Self::LiteralAsciiFold {
                    needle,
                    first_lo: first.to_ascii_lowercase(),
                    first_hi: first.to_ascii_uppercase(),
                });
            }
        }
        let pattern = if use_regex {
            query.to_string()
        } else {
            regex_lite::escape(query)
        };
        RegexBuilder::new(&pattern)
            .case_insensitive(!case_sensitive)
            .build()
            .ok()
            .map(Self::Regex)
    }

    /// Invokes `on_match(start_byte, end_byte)` for each non-empty, non-overlapping match.
    /// Stops early and returns `false` if `on_match` returns `false`.
    #[inline]
    fn for_each_match<F>(&self, haystack: &str, mut on_match: F) -> bool
    where
        F: FnMut(usize, usize) -> bool,
    {
        match self {
            Self::LiteralExact(finder) => {
                let hay = haystack.as_bytes();
                let nlen = finder.needle().len();
                if nlen == 0 || hay.len() < nlen {
                    return true;
                }
                let mut pos = 0usize;
                while pos + nlen <= hay.len() {
                    let Some(rel) = finder.find(&hay[pos..]) else {
                        break;
                    };
                    let s = pos + rel;
                    let e = s + nlen;
                    if !on_match(s, e) {
                        return false;
                    }
                    pos = e;
                }
                true
            }
            Self::LiteralAsciiFold {
                needle,
                first_lo,
                first_hi,
            } => {
                let hay = haystack.as_bytes();
                let nlen = needle.len();
                if nlen == 0 || hay.len() < nlen {
                    return true;
                }
                let limit = hay.len() - nlen + 1;
                let mut pos = 0usize;
                while pos < limit {
                    let Some(rel) = (if first_lo == first_hi {
                        memchr::memchr(*first_lo, &hay[pos..limit])
                    } else {
                        memchr::memchr2(*first_lo, *first_hi, &hay[pos..limit])
                    }) else {
                        break;
                    };
                    let idx = pos + rel;
                    if hay[idx..idx + nlen].eq_ignore_ascii_case(needle) {
                        if !on_match(idx, idx + nlen) {
                            return false;
                        }
                        pos = idx + nlen;
                    } else {
                        pos = idx + 1;
                    }
                }
                true
            }
            Self::Regex(re) => {
                for m in re.find_iter(haystack) {
                    if m.is_empty() {
                        continue;
                    }
                    if !on_match(m.start(), m.end()) {
                        return false;
                    }
                }
                true
            }
        }
    }
}

fn collect_logical_line_spans(
    grid: &alacritty_terminal::Grid<alacritty_terminal::term::cell::Cell>,
    cols: usize,
    start_row: i32,
    end_row_inclusive: i32,
    spans: &mut Vec<(usize, usize, i32, i32, i32)>,
) {
    spans.clear();
    let mut byte_pos = 0usize;
    for r in start_row..=end_row_inclusive {
        let row_cells = &grid[Line(r)];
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
                let sb = byte_pos;
                byte_pos += 1;
                spans.push((sb, byte_pos, r, c as i32, c as i32));
                prev_was_wide = false;
                continue;
            }
            let is_wide = cell.flags.contains(Flags::WIDE_CHAR);
            let sb = byte_pos;
            byte_pos += cell.c.len_utf8();
            if let Some(extra) = cell.zerowidth() {
                for &ch in extra {
                    byte_pos += ch.len_utf8();
                }
            }
            let end_col = if is_wide && c + 1 < cols { c + 1 } else { c };
            spans.push((sb, byte_pos, r, c as i32, end_col as i32));
            prev_was_wide = is_wide;
        }
    }
}

/// Searches visible and scrollback rows for `query` and returns flattened
/// `[abs_row, start_col, end_col_inclusive, ...]` triples.
pub fn search_transcript(
    engine: &TerminalEngine,
    query: &str,
    case_sensitive: bool,
    use_regex: bool,
    max_matches: usize,
) -> Vec<i32> {
    if query.is_empty() || max_matches == 0 {
        return Vec::new();
    }

    let Some(matcher) = SearchMatcher::new(query, case_sensitive, use_regex) else {
        return Vec::new();
    };

    let grid = engine.term.grid();
    let cols = grid.columns();
    if cols == 0 {
        return Vec::new();
    }
    let min_row = -(grid.history_size() as i32);
    let max_row = (grid.screen_lines() as i32) - 1;

    let mut results = Vec::new();
    let mut match_count = 0usize;
    let mut line_str = String::with_capacity(cols);
    // (start_byte, end_byte, row, start_col, end_col_inclusive) - populated lazily only on matching lines
    let mut spans: Vec<(usize, usize, i32, i32, i32)> = Vec::new();

    let mut row = min_row;
    while row <= max_row {
        line_str.clear();
        let line_start_row = row;

        loop {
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
                    line_str.push(' ');
                    prev_was_wide = false;
                    continue;
                }

                let is_wide = cell.flags.contains(Flags::WIDE_CHAR);
                line_str.push(cell.c);
                if let Some(extra) = cell.zerowidth() {
                    for &ch in extra {
                        line_str.push(ch);
                    }
                }
                prev_was_wide = is_wide;
            }

            let wrapped = row < max_row
                && row_cells[Column(cols - 1)].flags.contains(Flags::WRAPLINE);
            row += 1;
            if !wrapped {
                break;
            }
        }
        let line_end_row = row - 1;

        let trimmed = line_str.trim_end_matches(' ');
        if trimmed.is_empty() {
            continue;
        }

        let mut spans_built = false;
        let keep_going = matcher.for_each_match(trimmed, |start_byte, end_byte| {
            if !spans_built {
                collect_logical_line_spans(grid, cols, line_start_row, line_end_row, &mut spans);
                spans_built = true;
            }

            let last_byte = end_byte.saturating_sub(1);
            let start_idx = spans.partition_point(|s| s.1 <= start_byte);
            let end_idx = spans.partition_point(|s| s.1 <= last_byte);
            if start_idx >= spans.len() || end_idx >= spans.len() {
                return true;
            }

            let start_span = spans[start_idx];
            let end_span = spans[end_idx];
            if start_span.2 == end_span.2 {
                results.push(start_span.2);
                results.push(start_span.3);
                results.push(end_span.4);
            } else {
                let last_col = (cols - 1) as i32;
                results.push(start_span.2);
                results.push(start_span.3);
                results.push(last_col);
                for mid_row in (start_span.2 + 1)..end_span.2 {
                    results.push(mid_row);
                    results.push(0);
                    results.push(last_col);
                }
                results.push(end_span.2);
                results.push(0);
                results.push(end_span.4);
            }

            match_count += 1;
            match_count < max_matches
        });
        if !keep_going {
            return results;
        }
    }

    results
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engine::tests::make_test_engine;

    #[test]
    fn test_search_plain_case_regex_and_invalid_regex() {
        let mut engine = make_test_engine(40, 4);
        engine.process_bytes(b"Hello World\r\nerror: code 42\r\nHELLO again");

        // Case-insensitive plain search finds both Hello lines
        let ci = search_transcript(&engine, "hello", false, false, 100);
        assert_eq!(ci, vec![0, 0, 4, 2, 0, 4]);

        // Case-sensitive finds only row 0
        let cs = search_transcript(&engine, "Hello", true, false, 100);
        assert_eq!(cs, vec![0, 0, 4]);

        // Regex search finds digits
        let rx = search_transcript(&engine, r"code \d+", true, true, 100);
        assert_eq!(rx, vec![1, 7, 13]);

        // Invalid regex returns empty gracefully without panic
        assert!(search_transcript(&engine, "[unclosed", false, true, 100).is_empty());
    }

    #[test]
    fn test_search_scrollback_history_and_wide_chars() {
        let mut engine = make_test_engine(20, 2);
        engine.process_bytes(b"old-needle\r\nmiddle\r\n\xE4\xB8\xADok");

        // `old-needle` scrolled into history row -1
        let hist = search_transcript(&engine, "needle", false, false, 100);
        assert_eq!(hist, vec![-1, 4, 9]);

        // Wide char '中' occupies cols 0..=1, so "ok" starts at col 2..=3, "中ok" spans 0..=3
        let wide = search_transcript(&engine, "中ok", false, false, 100);
        assert_eq!(wide, vec![1, 0, 3]);
    }

    #[test]
    fn test_search_across_wrapped_lines() {
        let mut engine = make_test_engine(10, 4);
        engine.process_bytes(b"url: https://example.com/path");

        let hits = search_transcript(&engine, "https://example.com/path", false, false, 100);
        assert_eq!(hits, vec![0, 5, 9, 1, 0, 9, 2, 0, 8]);
    }

    #[test]
    fn test_search_literal_non_overlapping_zero_width_regex_and_unicode() {
        let mut engine = make_test_engine(40, 5);
        engine.process_bytes("aaaa AAAA\r\ncafe\u{0301} ok\r\nfoo bar foo".as_bytes());

        // Non-overlapping exact literal search
        let exact = search_transcript(&engine, "aa", true, false, 100);
        assert_eq!(exact, vec![0, 0, 1, 0, 2, 3]);

        // Non-overlapping ASCII case-insensitive search + max_matches cap
        let fold = search_transcript(&engine, "aa", false, false, 3);
        assert_eq!(fold, vec![0, 0, 1, 0, 2, 3, 0, 5, 6]);

        // Zero-width-capable regex must not loop infinitely and must find non-empty matches
        let zw = search_transcript(&engine, "a*", true, true, 10);
        assert_eq!(zw, vec![0, 0, 3, 1, 1, 1, 2, 5, 5]);

        // Combining mark on matching line maps cleanly to single base cell
        let comb = search_transcript(&engine, "cafe\u{0301}", false, false, 10);
        assert_eq!(comb, vec![1, 0, 3]);

        // Anchored regexes must only match at start/end/word boundaries, not mid-line after offset advancement
        let anchored_start = search_transcript(&engine, "^foo", true, true, 10);
        assert_eq!(anchored_start, vec![2, 0, 2]);
        let anchored_end = search_transcript(&engine, "foo$", true, true, 10);
        assert_eq!(anchored_end, vec![2, 8, 10]);
        let anchored_empty = search_transcript(&engine, "^", true, true, 10);
        assert!(anchored_empty.is_empty());
    }
}
