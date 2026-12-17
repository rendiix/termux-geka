use super::MAX_SEQUENCE_BYTES;

const MAX_PASSTHROUGH_BYTES: usize = 2 * 1024 * 1024;
const MAX_OSC_CONTROL_BYTES: usize = 8192;
const MAX_XTGETTCAP_BYTES: usize = 4096;

#[inline]
fn find_esc_can_sub(haystack: &[u8]) -> Option<usize> {
    memchr::memchr3(0x1B, 0x18, 0x1A, haystack)
}

#[inline]
fn find_osc_term(haystack: &[u8]) -> Option<usize> {
    match memchr::memchr3(0x1B, 0x07, 0x18, haystack) {
        Some(pos) => match memchr::memchr(0x1A, &haystack[..pos]) {
            Some(sub_pos) => Some(sub_pos),
            None => Some(pos),
        },
        None => memchr::memchr(0x1A, haystack),
    }
}

pub enum StreamAction<'a> {
    PassThrough(&'a [u8]),
    KittyApc(Vec<u8>),
    KittyApcSlice(&'a [u8]),
    SixelDcs { params: Vec<u8>, data: Vec<u8> },
    ITermOsc(Vec<u8>),
    Osc7Cwd(Vec<u8>),
    Osc9ProgressOrNotify(Vec<u8>),
    Osc133Marker(Vec<u8>),
    Osc777Notify(Vec<u8>),
    Osc99Notify(Vec<u8>),
    QueryCellSize,
    QuerySixelGraphics { item: i32, action: i32, value: i32 },
    QueryXtVersion,
    QueryTermcap(Vec<u8>),
    QueryColorScheme,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum OscCaptureKind {
    Osc7,
    Osc9,
    Osc133,
    Osc777,
    Osc99,
}

impl OscCaptureKind {
    #[inline]
    fn into_action<'a>(self, data: Vec<u8>) -> StreamAction<'a> {
        match self {
            OscCaptureKind::Osc7 => StreamAction::Osc7Cwd(data),
            OscCaptureKind::Osc9 => StreamAction::Osc9ProgressOrNotify(data),
            OscCaptureKind::Osc133 => StreamAction::Osc133Marker(data),
            OscCaptureKind::Osc777 => StreamAction::Osc777Notify(data),
            OscCaptureKind::Osc99 => StreamAction::Osc99Notify(data),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum InterceptorState {
    Normal,
    Esc,
    Csi,
    DcsParams,
    DcsSixelData { params: Vec<u8>, data: Vec<u8>, esc_seen: bool, overflowed: bool },
    DcsXtgettcap { data: Vec<u8>, esc_seen: bool, overflowed: bool },
    DcsPassThrough { esc_seen: bool, len: usize, aborted: bool },
    ApcStart,
    ApcKitty { data: Vec<u8>, esc_seen: bool, overflowed: bool },
    ApcPassThrough { esc_seen: bool, len: usize, aborted: bool },
    OscPrefix,
    OscITerm { data: Vec<u8>, esc_seen: bool, overflowed: bool },
    OscCaptured { kind: OscCaptureKind, data: Vec<u8>, esc_seen: bool, overflowed: bool },
    OscPassThrough { esc_seen: bool, len: usize, aborted: bool },
}

const INTERCEPTOR_SCRATCH_CAP: usize = 72;

#[derive(Debug)]
pub struct StreamInterceptor {
    state: InterceptorState,
    scratch: [u8; INTERCEPTOR_SCRATCH_CAP],
    scratch_len: usize,
}

impl Default for StreamInterceptor {
    fn default() -> Self {
        Self::new()
    }
}

impl StreamInterceptor {
    pub fn new() -> Self {
        Self {
            state: InterceptorState::Normal,
            scratch: [0u8; INTERCEPTOR_SCRATCH_CAP],
            scratch_len: 0,
        }
    }

    pub fn reset(&mut self) {
        self.state = InterceptorState::Normal;
        self.scratch_len = 0;
    }

    #[inline]
    fn scratch_reset_2(&mut self, b0: u8, b1: u8) {
        self.scratch[0] = b0;
        self.scratch[1] = b1;
        self.scratch_len = 2;
    }

    #[inline]
    fn scratch_push(&mut self, b: u8) -> bool {
        if self.scratch_len < INTERCEPTOR_SCRATCH_CAP {
            self.scratch[self.scratch_len] = b;
            self.scratch_len += 1;
            true
        } else {
            false
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn feed_passthrough<F>(
        state: &mut InterceptorState,
        bytes: &[u8],
        i: &mut usize,
        mut esc_seen: bool,
        mut len: usize,
        mut aborted: bool,
        allow_bel: bool,
        emit: &mut F,
    ) where
        F: for<'x> FnMut(StreamAction<'x>),
    {
        while *i < bytes.len() {
            if esc_seen {
                let b = bytes[*i];
                *i += 1;
                if b == b'\\' {
                    if !aborted {
                        emit(StreamAction::PassThrough(b"\x1b\\"));
                    }
                    *state = InterceptorState::Normal;
                    return;
                }
                if b == 0x18 || b == 0x1A {
                    if !aborted {
                        emit(StreamAction::PassThrough(&[b]));
                    }
                    *state = InterceptorState::Normal;
                    return;
                }
                if b == 0x1B {
                    // Consecutive ESC: keep esc_seen = true without emitting prematurely.
                    continue;
                }
                // ESC followed by non-ST: abort vte's active OSC/DCS/APC cleanly via CAN (0x18),
                // then rewind so Esc processes `b` without leaving vte stranded in Escape state.
                if !aborted {
                    emit(StreamAction::PassThrough(&[0x18]));
                }
                *i -= 1;
                *state = InterceptorState::Esc;
                return;
            }

            let rel = if allow_bel {
                find_osc_term(&bytes[*i..])
            } else {
                find_esc_can_sub(&bytes[*i..])
            };
            let chunk_end = match rel {
                Some(r) => *i + r,
                None => bytes.len(),
            };
            let chunk = &bytes[*i..chunk_end];
            if !aborted && !chunk.is_empty() {
                if len.saturating_add(chunk.len()) > MAX_PASSTHROUGH_BYTES {
                    let allow = MAX_PASSTHROUGH_BYTES.saturating_sub(len);
                    if allow > 0 {
                        emit(StreamAction::PassThrough(&chunk[..allow]));
                    }
                    emit(StreamAction::PassThrough(&[0x18]));
                    aborted = true;
                } else {
                    emit(StreamAction::PassThrough(chunk));
                }
            }
            len = len.saturating_add(chunk.len());

            if rel.is_some() {
                let term = bytes[chunk_end];
                *i = chunk_end + 1;
                if term == 0x1B {
                    esc_seen = true;
                } else {
                    if !aborted {
                        emit(StreamAction::PassThrough(&[term]));
                    }
                    *state = InterceptorState::Normal;
                    return;
                }
            } else {
                *i = bytes.len();
                break;
            }
        }

        *state = match *state {
            InterceptorState::DcsPassThrough { .. } => InterceptorState::DcsPassThrough { esc_seen, len, aborted },
            InterceptorState::ApcPassThrough { .. } => InterceptorState::ApcPassThrough { esc_seen, len, aborted },
            _ => InterceptorState::OscPassThrough { esc_seen, len, aborted },
        };
    }

    #[inline]
    fn append_bounded(data: &mut Vec<u8>, overflowed: &mut bool, chunk: &[u8]) {
        if *overflowed || chunk.is_empty() {
            return;
        }
        if data.len().saturating_add(chunk.len()) > MAX_SEQUENCE_BYTES {
            *overflowed = true;
            data.clear();
            data.shrink_to(0);
        } else {
            data.extend_from_slice(chunk);
        }
    }

    pub fn feed<F>(&mut self, bytes: &[u8], mut emit: F)
    where
        F: for<'x> FnMut(StreamAction<'x>),
    {
        let mut i = 0usize;
        while i < bytes.len() {
            match &mut self.state {
                InterceptorState::Normal => {
                    let start = i;
                    while i < bytes.len() {
                        let Some(rel) = memchr::memchr(0x1B, &bytes[i..]) else {
                            i = bytes.len();
                            break;
                        };
                        i += rel;
                        let rem = bytes.len() - i;
                        if rem >= 3 && bytes[i + 1] == b'[' {
                            let b2 = bytes[i + 2];
                            if b2 != b'?'
                                && b2 != b'>'
                                && b2 != 0x1B
                                && (b2 != b'1' || (rem >= 4 && bytes[i + 3] != b'6'))
                            {
                                // Normal CSI (e.g. SGR color / \x1b[1m / cursor move) cannot be 16t or ?...S.
                                i += 3;
                                continue;
                            }
                            if b2 == b'?'
                                && rem >= 6
                                && &bytes[i + 3..i + 5] == b"25"
                                && matches!(bytes[i + 5], b'l' | b'h')
                            {
                                // Fast-skip common cursor visibility toggle (\x1b[?25l / \x1b[?25h).
                                i += 6;
                                continue;
                            }
                        } else if rem >= 2
                            && !matches!(bytes[i + 1], b'[' | b'P' | b'_' | b']' | 0x1B)
                        {
                            // 2-byte ESC sequence unrelated to CSI/DCS/APC/OSC.
                            i += 2;
                            continue;
                        }
                        break;
                    }
                    if i > start {
                        emit(StreamAction::PassThrough(&bytes[start..i]));
                    }
                    if i < bytes.len() {
                        i += 1;
                        self.state = InterceptorState::Esc;
                    }
                }
                InterceptorState::Esc => {
                    let b = bytes[i];
                    i += 1;
                    match b {
                        b'[' => {
                            self.scratch_reset_2(0x1B, b'[');
                            self.state = InterceptorState::Csi;
                        }
                        b'P' => {
                            self.scratch_reset_2(0x1B, b'P');
                            self.state = InterceptorState::DcsParams;
                        }
                        b'_' => {
                            self.scratch_reset_2(0x1B, b'_');
                            self.state = InterceptorState::ApcStart;
                        }
                        b']' => {
                            self.scratch_reset_2(0x1B, b']');
                            self.state = InterceptorState::OscPrefix;
                        }
                        0x1B => {
                            // Double ESC: emit first ESC and stay in Esc so the 2nd ESC starts a valid sequence.
                            self.scratch[0] = 0x1B;
                            self.scratch_len = 0;
                            emit(StreamAction::PassThrough(&self.scratch[..1]));
                        }
                        _ => {
                            self.scratch_reset_2(0x1B, b);
                            self.scratch_len = 0;
                            self.state = InterceptorState::Normal;
                            emit(StreamAction::PassThrough(&self.scratch[..2]));
                        }
                    }
                }
                InterceptorState::Csi => {
                    let b = bytes[i];
                    i += 1;
                    if b == 0x1B {
                        // ECMA-48 ESC cancels an incomplete CSI without leaving vte stranded in CsiEntry/CsiParam.
                        self.scratch_len = 0;
                        self.state = InterceptorState::Esc;
                        continue;
                    }
                    let pushed = self.scratch_push(b);
                    let len = self.scratch_len;
                    if (0x40..=0x7E).contains(&b) {
                        self.scratch_len = 0;
                        self.state = InterceptorState::Normal;
                        let seq = &self.scratch[..len];
                        if seq == b"\x1b[16t" {
                            emit(StreamAction::QueryCellSize);
                        } else if seq == b"\x1b[>q" || seq == b"\x1b[>0q" {
                            emit(StreamAction::QueryXtVersion);
                        } else if seq == b"\x1b[?996n" {
                            emit(StreamAction::QueryColorScheme);
                        } else if let Some(q) = parse_xtsmgraphics(seq) {
                            emit(q);
                        } else {
                            emit(StreamAction::PassThrough(seq));
                        }
                    } else if !pushed || len > 64 || b < 0x20 || b == 0x7F {
                        self.scratch_len = 0;
                        self.state = InterceptorState::Normal;
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    }
                }
                InterceptorState::DcsParams => {
                    let b = bytes[i];
                    i += 1;
                    if b == b'q' {
                        if &self.scratch[2..self.scratch_len] == b"+" {
                            self.scratch_len = 0;
                            self.state = InterceptorState::DcsXtgettcap {
                                data: Vec::with_capacity(64),
                                esc_seen: false,
                                overflowed: false,
                            };
                        } else {
                            let params = self.scratch[2..self.scratch_len].to_vec();
                            self.scratch_len = 0;
                            self.state = InterceptorState::DcsSixelData {
                                params,
                                data: Vec::with_capacity(4096),
                                esc_seen: false,
                                overflowed: false,
                            };
                        }
                    } else if (b == b'+' && self.scratch_len == 2)
                        || ((0x30..=0x3F).contains(&b) && self.scratch_len < 64)
                    {
                        self.scratch_push(b);
                    } else if b == 0x18 || b == 0x1A {
                        self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::Normal;
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    } else if b == 0x1B {
                        // ESC aborts buffered DCS introducer before vte enters Dcs state.
                        self.scratch_len = 0;
                        self.state = InterceptorState::Esc;
                    } else {
                        let _ = self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::DcsPassThrough {
                            esc_seen: false,
                            len,
                            aborted: false,
                        };
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    }
                }
                InterceptorState::DcsSixelData { params, data, esc_seen, overflowed } => {
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let p = std::mem::take(params);
                                let d = std::mem::take(data);
                                let was_overflow = *overflowed;
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                if !was_overflow {
                                    emit(StreamAction::SixelDcs { params: p, data: d });
                                }
                                break;
                            } else if b == 0x1B {
                                continue;
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    params.clear();
                                    data.clear();
                                    *overflowed = false;
                                    self.state = InterceptorState::Normal;
                                    break;
                                }
                                // Aborted Sixel DCS interrupted by another ESC sequence.
                                params.clear();
                                data.clear();
                                *overflowed = false;
                                i -= 1;
                                self.state = InterceptorState::Esc;
                                break;
                            }
                        } else if let Some(rel) = find_esc_can_sub(&bytes[i..]) {
                            let chunk = &bytes[i..i + rel];
                            Self::append_bounded(data, overflowed, chunk);
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                params.clear();
                                data.clear();
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            Self::append_bounded(data, overflowed, &bytes[i..]);
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::DcsXtgettcap { data, esc_seen, overflowed } => {
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let d = std::mem::take(data);
                                let was_overflow = *overflowed;
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                if !was_overflow {
                                    emit(StreamAction::QueryTermcap(d));
                                }
                                break;
                            } else if b == 0x1B {
                                continue;
                            } else {
                                *esc_seen = false;
                                data.clear();
                                *overflowed = false;
                                if b == 0x18 || b == 0x1A {
                                    self.state = InterceptorState::Normal;
                                    break;
                                }
                                i -= 1;
                                self.state = InterceptorState::Esc;
                                break;
                            }
                        } else if let Some(rel) = find_esc_can_sub(&bytes[i..]) {
                            let chunk = &bytes[i..i + rel];
                            if !*overflowed {
                                if data.len().saturating_add(chunk.len()) <= MAX_XTGETTCAP_BYTES {
                                    data.extend_from_slice(chunk);
                                } else {
                                    data.clear();
                                    *overflowed = true;
                                }
                            }
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                data.clear();
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            let chunk = &bytes[i..];
                            if !*overflowed {
                                if data.len().saturating_add(chunk.len()) <= MAX_XTGETTCAP_BYTES {
                                    data.extend_from_slice(chunk);
                                } else {
                                    data.clear();
                                    *overflowed = true;
                                }
                            }
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::DcsPassThrough { esc_seen, len, aborted } => {
                    let (e, l, a) = (*esc_seen, *len, *aborted);
                    Self::feed_passthrough(&mut self.state, bytes, &mut i, e, l, a, false, &mut emit);
                }
                InterceptorState::ApcStart => {
                    let b = bytes[i];
                    i += 1;
                    if b == b'G' {
                        self.scratch_len = 0;
                        let rest = &bytes[i..];
                        let found_clean_end = find_esc_can_sub(rest)
                            .filter(|&esc_idx| {
                                rest[esc_idx] == 0x1B
                                    && esc_idx + 1 < rest.len()
                                    && rest[esc_idx + 1] == b'\\'
                            });
                        if let Some(end_off) = found_clean_end {
                            if end_off <= MAX_SEQUENCE_BYTES {
                                let slice = &bytes[i..i + end_off];
                                i += end_off + 2;
                                self.state = InterceptorState::Normal;
                                emit(StreamAction::KittyApcSlice(slice));
                            } else {
                                i += end_off + 2;
                                self.state = InterceptorState::Normal;
                            }
                        } else {
                            self.state = InterceptorState::ApcKitty {
                                data: Vec::with_capacity(rest.len().clamp(4096, MAX_SEQUENCE_BYTES)),
                                esc_seen: false,
                                overflowed: false,
                            };
                        }
                    } else if b == 0x18 || b == 0x1A {
                        let _ = self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::Normal;
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    } else if b == 0x1B {
                        self.scratch_len = 0;
                        self.state = InterceptorState::Esc;
                    } else {
                        let _ = self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::ApcPassThrough {
                            esc_seen: false,
                            len,
                            aborted: false,
                        };
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    }
                }
                InterceptorState::ApcKitty { data, esc_seen, overflowed } => {
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let d = std::mem::take(data);
                                let was_overflow = *overflowed;
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                if !was_overflow {
                                    emit(StreamAction::KittyApc(d));
                                }
                                break;
                            } else if b == 0x1B {
                                continue;
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    data.clear();
                                    *overflowed = false;
                                    self.state = InterceptorState::Normal;
                                    break;
                                }
                                // Aborted Kitty APC interrupted by another ESC sequence.
                                data.clear();
                                *overflowed = false;
                                i -= 1;
                                self.state = InterceptorState::Esc;
                                break;
                            }
                        } else if let Some(rel) = find_esc_can_sub(&bytes[i..]) {
                            let chunk = &bytes[i..i + rel];
                            Self::append_bounded(data, overflowed, chunk);
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                data.clear();
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            Self::append_bounded(data, overflowed, &bytes[i..]);
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::ApcPassThrough { esc_seen, len, aborted } => {
                    let (e, l, a) = (*esc_seen, *len, *aborted);
                    Self::feed_passthrough(&mut self.state, bytes, &mut i, e, l, a, false, &mut emit);
                }
                InterceptorState::OscPrefix => {
                    let b = bytes[i];
                    i += 1;
                    if b == 0x1B {
                        // ESC interrupts buffered "\x1b]..." before vte entered Osc state.
                        self.scratch_len = 0;
                        self.state = InterceptorState::Esc;
                        continue;
                    }
                    let _ = self.scratch_push(b);
                    let suffix = &self.scratch[2..self.scratch_len];
                    if suffix == b"1337;" {
                        self.scratch_len = 0;
                        self.state = InterceptorState::OscITerm {
                            data: Vec::with_capacity(4096),
                            esc_seen: false,
                            overflowed: false,
                        };
                    } else if suffix == b"7;" {
                        self.scratch_len = 0;
                        self.state = InterceptorState::OscCaptured {
                            kind: OscCaptureKind::Osc7,
                            data: Vec::with_capacity(256),
                            esc_seen: false,
                            overflowed: false,
                        };
                    } else if suffix == b"9;" {
                        self.scratch_len = 0;
                        self.state = InterceptorState::OscCaptured {
                            kind: OscCaptureKind::Osc9,
                            data: Vec::with_capacity(128),
                            esc_seen: false,
                            overflowed: false,
                        };
                    } else if suffix == b"133;" {
                        self.scratch_len = 0;
                        self.state = InterceptorState::OscCaptured {
                            kind: OscCaptureKind::Osc133,
                            data: Vec::with_capacity(32),
                            esc_seen: false,
                            overflowed: false,
                        };
                    } else if suffix == b"777;" {
                        self.scratch_len = 0;
                        self.state = InterceptorState::OscCaptured {
                            kind: OscCaptureKind::Osc777,
                            data: Vec::with_capacity(256),
                            esc_seen: false,
                            overflowed: false,
                        };
                    } else if suffix == b"99;" {
                        self.scratch_len = 0;
                        self.state = InterceptorState::OscCaptured {
                            kind: OscCaptureKind::Osc99,
                            data: Vec::with_capacity(256),
                            esc_seen: false,
                            overflowed: false,
                        };
                    } else {
                        let any_prefix = b"1337;".starts_with(suffix)
                            || b"7;".starts_with(suffix)
                            || b"9;".starts_with(suffix)
                            || b"133;".starts_with(suffix)
                            || b"777;".starts_with(suffix)
                            || b"99;".starts_with(suffix);
                        if !any_prefix || b == 0x07 || b == 0x18 || b == 0x1A {
                            let ended = b == 0x07 || b == 0x18 || b == 0x1A;
                            let len = self.scratch_len;
                            self.scratch_len = 0;
                            self.state = if ended {
                                InterceptorState::Normal
                            } else {
                                InterceptorState::OscPassThrough {
                                    esc_seen: false,
                                    len,
                                    aborted: false,
                                }
                            };
                            emit(StreamAction::PassThrough(&self.scratch[..len]));
                        }
                    }
                }
                InterceptorState::OscCaptured { kind, data, esc_seen, overflowed } => {
                    let cap_kind = *kind;
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let d = std::mem::take(data);
                                let was_overflow = *overflowed;
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                if !was_overflow {
                                    emit(cap_kind.into_action(d));
                                }
                                break;
                            } else if b == 0x1B {
                                continue;
                            } else if b == 0x18 || b == 0x1A {
                                data.clear();
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                break;
                            } else {
                                // Aborted OSC interrupted by another ESC sequence (e.g. APC/CSI).
                                data.clear();
                                *overflowed = false;
                                i -= 1;
                                self.state = InterceptorState::Esc;
                                break;
                            }
                        } else if let Some(rel) = find_osc_term(&bytes[i..]) {
                            let chunk = &bytes[i..i + rel];
                            if !*overflowed {
                                if data.len().saturating_add(chunk.len()) <= MAX_OSC_CONTROL_BYTES {
                                    data.extend_from_slice(chunk);
                                } else {
                                    data.clear();
                                    *overflowed = true;
                                }
                            }
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x07 {
                                let d = std::mem::take(data);
                                let was_overflow = *overflowed;
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                if !was_overflow {
                                    emit(cap_kind.into_action(d));
                                }
                                break;
                            } else if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                data.clear();
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            let chunk = &bytes[i..];
                            if !*overflowed {
                                if data.len().saturating_add(chunk.len()) <= MAX_OSC_CONTROL_BYTES {
                                    data.extend_from_slice(chunk);
                                } else {
                                    data.clear();
                                    *overflowed = true;
                                }
                            }
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::OscITerm { data, esc_seen, overflowed } => {
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let d = std::mem::take(data);
                                let was_overflow = *overflowed;
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                if !was_overflow {
                                    emit(StreamAction::ITermOsc(d));
                                }
                                break;
                            } else if b == 0x1B {
                                continue;
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    data.clear();
                                    *overflowed = false;
                                    self.state = InterceptorState::Normal;
                                    break;
                                }
                                // Aborted iTerm OSC interrupted by another ESC sequence.
                                data.clear();
                                *overflowed = false;
                                i -= 1;
                                self.state = InterceptorState::Esc;
                                break;
                            }
                        } else if let Some(rel) = find_osc_term(&bytes[i..]) {
                            let chunk = &bytes[i..i + rel];
                            Self::append_bounded(data, overflowed, chunk);
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x07 {
                                let d = std::mem::take(data);
                                let was_overflow = *overflowed;
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                if !was_overflow {
                                    emit(StreamAction::ITermOsc(d));
                                }
                                break;
                            } else if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                data.clear();
                                *overflowed = false;
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            Self::append_bounded(data, overflowed, &bytes[i..]);
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::OscPassThrough { esc_seen, len, aborted } => {
                    let (e, l, a) = (*esc_seen, *len, *aborted);
                    Self::feed_passthrough(&mut self.state, bytes, &mut i, e, l, a, true, &mut emit);
                }
            }
        }
    }
}

fn parse_xtsmgraphics<'a>(csi: &[u8]) -> Option<StreamAction<'a>> {
    if !csi.starts_with(b"\x1b[?") || !csi.ends_with(b"S") {
        return None;
    }
    let body = std::str::from_utf8(&csi[3..csi.len() - 1]).ok()?;
    let mut parts = body.split(';');
    let item = parts.next()?.parse::<i32>().ok()?;
    let action = parts.next()?.parse::<i32>().ok()?;
    let value = parts
        .next()
        .and_then(|s| if s.is_empty() { Some(0) } else { s.parse::<i32>().ok() })
        .unwrap_or(0);
    if parts.next().is_some() {
        return None;
    }
    Some(StreamAction::QuerySixelGraphics {
        item,
        action,
        value,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_esc_aborts_incomplete_control_strings_per_ecma48() {
        let cases: &[(&[u8], &str)] = &[
            (b"\x1b_Ga=T,f=32;AAAA\x1b[31mhi", "kitty_apc"),
            (b"\x1bPq#0;2;0;0;0#0!\x1b[31mhi", "sixel_dcs"),
            (b"\x1b]1337;File=inline=1:AAAA\x1b[31mhi", "iterm_osc"),
        ];

        for &(input, label) in cases {
            let mut interceptor = StreamInterceptor::new();
            let mut passthrough = Vec::new();
            let mut got_graphics = false;
            interceptor.feed(input, |action| match action {
                StreamAction::PassThrough(bytes) => passthrough.extend_from_slice(bytes),
                StreamAction::KittyApc(_)
                | StreamAction::KittyApcSlice(_)
                | StreamAction::SixelDcs { .. }
                | StreamAction::ITermOsc(_) => got_graphics = true,
                _ => {}
            });
            assert!(!got_graphics, "{label} must abort without emitting graphics");
            assert_eq!(
                passthrough, b"\x1b[31mhi",
                "{label} must recover to Esc and pass through interrupting CSI"
            );
        }
    }
}
