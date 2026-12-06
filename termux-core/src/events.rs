use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;

use alacritty_terminal::event::{Event, EventListener, WindowSize};
use alacritty_terminal::vte::ansi::Rgb;
use parking_lot::Mutex;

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
    pub pty_writes: Vec<Vec<u8>>,
    pub cursor_blinking: Option<bool>,
    pub exit_status: Option<i32>,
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
            Event::Title(title) => {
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
                self.events.lock().clipboard_text = Some(text);
                self.flags.urgent_dirty.store(true, Ordering::Release);
            },
            Event::PtyWrite(text) => {
                self.events.lock().pty_writes.push(text.into_bytes());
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
                self.events.lock().pty_writes.push(reply.into_bytes());
            },
            Event::TextAreaSizeRequest(formatter) => {
                let packed = self.window_size.load(Ordering::Relaxed);
                let ws = Self::unpack_window_size(packed);
                let reply = formatter(ws);
                self.events.lock().pty_writes.push(reply.into_bytes());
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
