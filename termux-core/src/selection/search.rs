use alacritty_terminal::grid::Dimensions;
use alacritty_terminal::index::{Column, Line};
use alacritty_terminal::term::cell::Flags;
use regex_lite::RegexBuilder;

use crate::engine::TerminalEngine;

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

    let pattern = if use_regex {
        query.to_string()
    } else {
        regex_lite::escape(query)
    };
    let Ok(re) = RegexBuilder::new(&pattern)
        .case_insensitive(!case_sensitive)
        .build()
    else {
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
    // (start_byte, end_byte, row, start_col, end_col_inclusive)
    let mut spans: Vec<(usize, usize, i32, i32, i32)> = Vec::with_capacity(cols);

    let mut row = min_row;
    while row <= max_row {
        line_str.clear();
        spans.clear();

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
                    let sb = line_str.len();
                    line_str.push(' ');
                    let eb = line_str.len();
                    spans.push((sb, eb, row, c as i32, c as i32));
                    prev_was_wide = false;
                    continue;
                }

                let is_wide = cell.flags.contains(Flags::WIDE_CHAR);
                let sb = line_str.len();
                line_str.push(cell.c);
                if let Some(extra) = cell.zerowidth() {
                    for &ch in extra {
                        line_str.push(ch);
                    }
                }
                let eb = line_str.len();
                let end_col = if is_wide && c + 1 < cols { c + 1 } else { c };
                spans.push((sb, eb, row, c as i32, end_col as i32));
                prev_was_wide = is_wide;
            }

            let wrapped = row < max_row
                && row_cells[Column(cols - 1)].flags.contains(Flags::WRAPLINE);
            row += 1;
            if !wrapped {
                break;
            }
        }

        let trimmed = line_str.trim_end_matches(' ');
        if trimmed.is_empty() {
            continue;
        }

        for m in re.find_iter(trimmed) {
            if m.is_empty() {
                continue;
            }
            let start_byte = m.start();
            let last_byte = m.end().saturating_sub(1);

            let start_idx = spans.partition_point(|s| s.1 <= start_byte);
            let end_idx = spans.partition_point(|s| s.1 <= last_byte);
            if start_idx >= spans.len() || end_idx >= spans.len() {
                continue;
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
            if match_count >= max_matches {
                return results;
            }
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
}
