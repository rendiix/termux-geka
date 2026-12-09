use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;

use alacritty_terminal::event::{Event, EventListener, WindowSize};
use alacritty_terminal::vte::ansi::Rgb;
use parking_lot::Mutex;

pub const MAX_TITLE_BYTES: usize = 4096;
pub const MAX_CLIPBOARD_BYTES: usize = 1024 * 1024;
pub const MAX_PTY_WRITES_BYTES: usize = 256 * 1024;

#[inline]
fn floor_char_boundary(s: &str, max_bytes: usize) -> usize {
    if s.len() <= max_bytes {
        return s.len();
    }
    let mut end = max_bytes;
    while end > 0 && !s.is_char_boundary(end) {
        end -= 1;
    }
    end
}

#[derive(Default, Debug)]
pub struct AtomicEventFlags {
    pub screen_dirty: AtomicBool,
    pub colors_dirty: AtomicBool,
    pub bell_count: AtomicU32,
    pub wakeup_in_flight: AtomicBool,
    pub urgent_dirty: AtomicBool,
    pub metadata_dirty: AtomicBool,
}

#[derive(Default, Debug)]
pub struct PendingEvents {
    pub title: Option<String>,
    pub current_title: String,
    pub clipboard_text: Option<String>,
    pub osc7_cwd: Option<String>,
    pub current_osc7_cwd: String,
    pub progress_state: u8,
    pub progress_value: u8,
    pub notification: Option<(String, String)>,
    pub pty_writes: Vec<u8>,
    pub cursor_blinking: Option<bool>,
    pub exit_status: Option<i32>,
}

impl PendingEvents {
    /// Appends a terminal reply atomically up to `MAX_PTY_WRITES_BYTES`,
    /// dropping oversized/overflowing replies rather than truncating mid-sequence.
    #[inline]
    pub fn push_pty_write(&mut self, bytes: &[u8]) {
        if bytes.is_empty() {
            return;
        }
        if self.pty_writes.len().saturating_add(bytes.len()) <= MAX_PTY_WRITES_BYTES {
            self.pty_writes.extend_from_slice(bytes);
        }
    }
}

#[derive(Clone)]
pub struct TermuxEventProxy {
    pub events: Arc<Mutex<PendingEvents>>,
    pub flags: Arc<AtomicEventFlags>,
    pub window_size: Arc<AtomicU64>,
    pub palette: Arc<Mutex<[u32; 259]>>,
}

impl TermuxEventProxy {
    pub fn new(
        events: Arc<Mutex<PendingEvents>>,
        flags: Arc<AtomicEventFlags>,
        window_size: Arc<AtomicU64>,
        palette: Arc<Mutex<[u32; 259]>>,
    ) -> Self {
        Self {
            events,
            flags,
            window_size,
            palette,
        }
    }

    pub fn pack_window_size(cols: u16, rows: u16, cell_w: u16, cell_h: u16) -> u64 {
        (cols as u64)
            | ((rows as u64) << 16)
            | ((cell_w as u64) << 32)
            | ((cell_h as u64) << 48)
    }

    pub fn unpack_window_size(packed: u64) -> WindowSize {
        WindowSize {
            num_cols: (packed & 0xffff) as u16,
            num_lines: ((packed >> 16) & 0xffff) as u16,
            cell_width: ((packed >> 32) & 0xffff) as u16,
            cell_height: ((packed >> 48) & 0xffff) as u16,
        }
    }

    #[inline]
    pub fn mark_screen_dirty(&self) {
        self.flags.screen_dirty.store(true, Ordering::Release);
    }

    #[inline]
    pub fn mark_colors_dirty(&self) {
        self.flags.colors_dirty.store(true, Ordering::Release);
        self.flags.metadata_dirty.store(true, Ordering::Release);
    }

    pub fn set_cursor_blinking(&self, blinking: bool) {
        self.events.lock().cursor_blinking = Some(blinking);
    }

    pub fn set_osc7_cwd(&self, mut cwd: String) {
        if cwd.len() > MAX_TITLE_BYTES {
            let end = floor_char_boundary(&cwd, MAX_TITLE_BYTES);
            cwd.truncate(end);
        }
        let changed = {
            let mut ev = self.events.lock();
            if ev.current_osc7_cwd == cwd {
                false
            } else {
                ev.current_osc7_cwd.clone_from(&cwd);
                ev.osc7_cwd = Some(cwd);
                true
            }
        };
        if changed {
            self.flags.metadata_dirty.store(true, Ordering::Release);
        }
    }

    pub fn set_progress(&self, state: u8, value: u8) {
        let clamped_state = state.min(4);
        let clamped_val = if clamped_state == 0 { 0 } else { value.min(100) };
        let changed = {
            let mut ev = self.events.lock();
            if ev.progress_state == clamped_state && ev.progress_value == clamped_val {
                false
            } else {
                ev.progress_state = clamped_state;
                ev.progress_value = clamped_val;
                true
            }
        };
        if changed {
            self.flags.metadata_dirty.store(true, Ordering::Release);
            self.flags.screen_dirty.store(true, Ordering::Release);
        }
    }

    pub fn push_notification(&self, mut title: String, mut body: String) {
        if title.len() > 256 {
            let end = floor_char_boundary(&title, 256);
            title.truncate(end);
        }
        if body.len() > 1024 {
            let end = floor_char_boundary(&body, 1024);
            body.truncate(end);
        }
        if title.is_empty() && body.is_empty() {
            return;
        }
        self.events.lock().notification = Some((title, body));
        self.flags.urgent_dirty.store(true, Ordering::Release);
    }
}

impl EventListener for TermuxEventProxy {
    fn send_event(&self, event: Event) {
        match event {
            Event::Wakeup => {
                self.flags.screen_dirty.store(true, Ordering::Release);
            },
            Event::Bell => {
                self.flags.bell_count.fetch_add(1, Ordering::Relaxed);
                self.flags.urgent_dirty.store(true, Ordering::Release);
            },
            Event::Title(mut title) => {
                if title.len() > MAX_TITLE_BYTES {
                    let end = floor_char_boundary(&title, MAX_TITLE_BYTES);
                    title.truncate(end);
                }
                let changed = {
                    let mut ev = self.events.lock();
                    if ev.current_title == title {
                        false
                    } else {
                        ev.current_title.clone_from(&title);
                        ev.title = Some(title);
                        true
                    }
                };
                if changed {
                    self.flags.metadata_dirty.store(true, Ordering::Release);
                }
            },
            Event::ResetTitle => {
                let changed = {
                    let mut ev = self.events.lock();
                    if ev.current_title.is_empty() {
                        false
                    } else {
                        ev.current_title.clear();
                        ev.title = Some(String::new());
                        true
                    }
                };
                if changed {
                    self.flags.metadata_dirty.store(true, Ordering::Release);
                }
            },
            Event::ClipboardStore(_, text) => {
                if text.len() <= MAX_CLIPBOARD_BYTES {
                    self.events.lock().clipboard_text = Some(text);
                    self.flags.urgent_dirty.store(true, Ordering::Release);
                }
            },
            Event::PtyWrite(text) => {
                self.events.lock().push_pty_write(text.as_bytes());
            },
            Event::ColorRequest(index, formatter) => {
                let argb = {
                    let pal = self.palette.lock();
                    pal[index.min(258)]
                };
                let rgb = Rgb {
                    r: ((argb >> 16) & 0xff) as u8,
                    g: ((argb >> 8) & 0xff) as u8,
                    b: (argb & 0xff) as u8,
                };
                let reply = formatter(rgb);
                self.events.lock().push_pty_write(reply.as_bytes());
            },
            Event::TextAreaSizeRequest(formatter) => {
                let packed = self.window_size.load(Ordering::Relaxed);
                let ws = Self::unpack_window_size(packed);
                let reply = formatter(ws);
                self.events.lock().push_pty_write(reply.as_bytes());
            },
            Event::CursorBlinkingChange => {
                self.flags.screen_dirty.store(true, Ordering::Release);
            },
            Event::MouseCursorDirty => {},
            Event::ClipboardLoad(_, _) => {},
            Event::ChildExit(_) => {},
            Event::Exit => {},
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_pending_events_pty_write_bounded_atomically() {
        let mut ev = PendingEvents::default();
        let big = vec![b'A'; MAX_PTY_WRITES_BYTES - 4];
        ev.push_pty_write(&big);
        assert_eq!(ev.pty_writes.len(), MAX_PTY_WRITES_BYTES - 4);

        // 10-byte reply would exceed MAX_PTY_WRITES_BYTES -> dropped atomically, not truncated
        ev.push_pty_write(b"\x1b[?2026;1$y");
        assert_eq!(ev.pty_writes.len(), MAX_PTY_WRITES_BYTES - 4);

        // 4-byte reply fits exact remaining capacity
        ev.push_pty_write(b"1234");
        assert_eq!(ev.pty_writes.len(), MAX_PTY_WRITES_BYTES);
    }
}
