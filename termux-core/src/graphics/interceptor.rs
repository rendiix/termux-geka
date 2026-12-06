use super::MAX_SEQUENCE_BYTES;

pub enum StreamAction<'a> {
    PassThrough(&'a [u8]),
    KittyApc(Vec<u8>),
    KittyApcSlice(&'a [u8]),
    SixelDcs { params: Vec<u8>, data: Vec<u8> },
    ITermOsc(Vec<u8>),
    QueryCellSize,
    QuerySixelGraphics { item: i32, action: i32, value: i32 },
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum InterceptorState {
    Normal,
    Esc,
    Csi,
    DcsParams,
    DcsSixelData { params: Vec<u8>, data: Vec<u8>, esc_seen: bool },
    DcsPassThrough(bool),
    ApcStart,
    ApcKitty { data: Vec<u8>, esc_seen: bool },
    ApcPassThrough(bool),
    OscPrefix,
    OscITerm { data: Vec<u8>, esc_seen: bool },
    OscPassThrough(bool),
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
                        if bytes[i] == 0x1B {
                            if i + 2 < bytes.len()
                                && bytes[i + 1] == b'['
                                && bytes[i + 2] != b'?'
                                && bytes[i + 2] != b'1'
                            {
                                // Normal CSI (e.g. SGR color / cursor move) cannot be 16t or ?...S.
                                i += 3;
                                continue;
                            }
                            if i + 1 < bytes.len()
                                && !matches!(bytes[i + 1], b'[' | b'P' | b'_' | b']' | 0x1B)
                            {
                                // 2-byte ESC sequence unrelated to CSI/DCS/APC/OSC.
                                i += 2;
                                continue;
                            }
                            break;
                        }
                        i += 1;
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
                        // Flush partial CSI before ESC and immediately enter Esc state for the new sequence.
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::Esc;
                        if len > 0 {
                            emit(StreamAction::PassThrough(&self.scratch[..len]));
                        }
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
                        let params = self.scratch[2..self.scratch_len].to_vec();
                        self.scratch_len = 0;
                        self.state = InterceptorState::DcsSixelData {
                            params,
                            data: Vec::with_capacity(4096),
                            esc_seen: false,
                        };
                    } else if (0x30..=0x3F).contains(&b) && self.scratch_len < 64 {
                        self.scratch_push(b);
                    } else if b == 0x18 || b == 0x1A {
                        self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::Normal;
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    } else {
                        let esc_seen = b == 0x1B;
                        let _ = self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::DcsPassThrough(esc_seen);
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    }
                }
                InterceptorState::DcsSixelData { params, data, esc_seen } => {
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let p = std::mem::take(params);
                                let d = std::mem::take(data);
                                self.state = InterceptorState::Normal;
                                emit(StreamAction::SixelDcs { params: p, data: d });
                                break;
                            } else if b == 0x1B {
                                if data.len() < MAX_SEQUENCE_BYTES {
                                    data.push(0x1B);
                                }
                                // Keep *esc_seen = true so 0x1B 0x1B \ terminates cleanly.
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    params.clear();
                                    data.clear();
                                    self.state = InterceptorState::Normal;
                                    break;
                                }
                                if data.len() < MAX_SEQUENCE_BYTES {
                                    data.push(0x1B);
                                    if data.len() < MAX_SEQUENCE_BYTES {
                                        data.push(b);
                                    }
                                }
                            }
                        } else if let Some(rel) = bytes[i..].iter().position(|&b| b == 0x1B || b == 0x18 || b == 0x1A) {
                            let chunk = &bytes[i..i + rel];
                            let avail = MAX_SEQUENCE_BYTES.saturating_sub(data.len());
                            if avail > 0 {
                                data.extend_from_slice(&chunk[..chunk.len().min(avail)]);
                            }
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                // CAN / SUB aborts active DCS string in ECMA-48 / vte.
                                params.clear();
                                data.clear();
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            let chunk = &bytes[i..];
                            let avail = MAX_SEQUENCE_BYTES.saturating_sub(data.len());
                            if avail > 0 {
                                data.extend_from_slice(&chunk[..chunk.len().min(avail)]);
                            }
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::DcsPassThrough(esc_seen) => {
                    let start = i;
                    let mut ended = false;
                    while i < bytes.len() {
                        let b = bytes[i];
                        i += 1;
                        if *esc_seen {
                            if b == b'\\' {
                                *esc_seen = false;
                                ended = true;
                                break;
                            } else if b == 0x1B {
                                *esc_seen = true;
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    ended = true;
                                    break;
                                }
                            }
                        } else if b == 0x1B {
                            *esc_seen = true;
                        } else if b == 0x18 || b == 0x1A {
                            ended = true;
                            break;
                        }
                    }
                    emit(StreamAction::PassThrough(&bytes[start..i]));
                    if ended {
                        self.state = InterceptorState::Normal;
                    }
                }
                InterceptorState::ApcStart => {
                    let b = bytes[i];
                    i += 1;
                    if b == b'G' {
                        self.scratch_len = 0;
                        let rest = &bytes[i..];
                        let found_clean_end = rest
                            .iter()
                            .position(|&ch| ch == 0x1B || ch == 0x18 || ch == 0x1A)
                            .filter(|&esc_idx| {
                                rest[esc_idx] == 0x1B
                                    && esc_idx + 1 < rest.len()
                                    && rest[esc_idx + 1] == b'\\'
                            });
                        if let Some(end_off) = found_clean_end {
                            let slice_end = (i + end_off).min(i + MAX_SEQUENCE_BYTES);
                            let slice = &bytes[i..slice_end];
                            i += end_off + 2;
                            self.state = InterceptorState::Normal;
                            emit(StreamAction::KittyApcSlice(slice));
                        } else {
                            self.state = InterceptorState::ApcKitty {
                                data: Vec::with_capacity(rest.len().clamp(4096, MAX_SEQUENCE_BYTES)),
                                esc_seen: false,
                            };
                        }
                    } else if b == 0x18 || b == 0x1A {
                        let _ = self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::Normal;
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    } else {
                        let _ = self.scratch_push(b);
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = InterceptorState::ApcPassThrough(b == 0x1B);
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    }
                }
                InterceptorState::ApcKitty { data, esc_seen } => {
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let d = std::mem::take(data);
                                self.state = InterceptorState::Normal;
                                emit(StreamAction::KittyApc(d));
                                break;
                            } else if b == 0x1B {
                                if data.len() < MAX_SEQUENCE_BYTES {
                                    data.push(0x1B);
                                }
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    data.clear();
                                    self.state = InterceptorState::Normal;
                                    break;
                                }
                                if data.len() < MAX_SEQUENCE_BYTES {
                                    data.push(0x1B);
                                    if data.len() < MAX_SEQUENCE_BYTES {
                                        data.push(b);
                                    }
                                }
                            }
                        } else if let Some(rel) = bytes[i..].iter().position(|&b| b == 0x1B || b == 0x18 || b == 0x1A) {
                            let chunk = &bytes[i..i + rel];
                            let avail = MAX_SEQUENCE_BYTES.saturating_sub(data.len());
                            if avail > 0 {
                                data.extend_from_slice(&chunk[..chunk.len().min(avail)]);
                            }
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                data.clear();
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            let chunk = &bytes[i..];
                            let avail = MAX_SEQUENCE_BYTES.saturating_sub(data.len());
                            if avail > 0 {
                                data.extend_from_slice(&chunk[..chunk.len().min(avail)]);
                            }
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::ApcPassThrough(esc_seen) => {
                    let start = i;
                    let mut ended = false;
                    while i < bytes.len() {
                        let b = bytes[i];
                        i += 1;
                        if *esc_seen {
                            if b == b'\\' {
                                *esc_seen = false;
                                ended = true;
                                break;
                            } else if b == 0x1B {
                                *esc_seen = true;
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    ended = true;
                                    break;
                                }
                            }
                        } else if b == 0x1B {
                            *esc_seen = true;
                        } else if b == 0x18 || b == 0x1A {
                            ended = true;
                            break;
                        }
                    }
                    emit(StreamAction::PassThrough(&bytes[start..i]));
                    if ended {
                        self.state = InterceptorState::Normal;
                    }
                }
                InterceptorState::OscPrefix => {
                    let b = bytes[i];
                    i += 1;
                    let _ = self.scratch_push(b);
                    let suffix = &self.scratch[2..self.scratch_len];
                    if suffix == b"1337;" {
                        self.scratch_len = 0;
                        self.state = InterceptorState::OscITerm {
                            data: Vec::with_capacity(4096),
                            esc_seen: false,
                        };
                    } else if !b"1337;".starts_with(suffix) || b == 0x07 || b == 0x18 || b == 0x1A {
                        let esc_seen = b == 0x1B;
                        let ended = b == 0x07 || b == 0x18 || b == 0x1A;
                        let len = self.scratch_len;
                        self.scratch_len = 0;
                        self.state = if ended {
                            InterceptorState::Normal
                        } else {
                            InterceptorState::OscPassThrough(esc_seen)
                        };
                        emit(StreamAction::PassThrough(&self.scratch[..len]));
                    }
                }
                InterceptorState::OscITerm { data, esc_seen } => {
                    while i < bytes.len() {
                        if *esc_seen {
                            let b = bytes[i];
                            i += 1;
                            if b == b'\\' {
                                *esc_seen = false;
                                let d = std::mem::take(data);
                                self.state = InterceptorState::Normal;
                                emit(StreamAction::ITermOsc(d));
                                break;
                            } else if b == 0x1B {
                                if data.len() < MAX_SEQUENCE_BYTES {
                                    data.push(0x1B);
                                }
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    data.clear();
                                    self.state = InterceptorState::Normal;
                                    break;
                                }
                                if data.len() < MAX_SEQUENCE_BYTES {
                                    data.push(0x1B);
                                    if data.len() < MAX_SEQUENCE_BYTES {
                                        data.push(b);
                                    }
                                }
                            }
                        } else if let Some(rel) = bytes[i..].iter().position(|&b| b == 0x1B || b == 0x07 || b == 0x18 || b == 0x1A) {
                            let chunk = &bytes[i..i + rel];
                            let avail = MAX_SEQUENCE_BYTES.saturating_sub(data.len());
                            if avail > 0 {
                                data.extend_from_slice(&chunk[..chunk.len().min(avail)]);
                            }
                            let term = bytes[i + rel];
                            i += rel + 1;
                            if term == 0x07 {
                                let d = std::mem::take(data);
                                self.state = InterceptorState::Normal;
                                emit(StreamAction::ITermOsc(d));
                                break;
                            } else if term == 0x1B {
                                *esc_seen = true;
                            } else {
                                data.clear();
                                self.state = InterceptorState::Normal;
                                break;
                            }
                        } else {
                            let chunk = &bytes[i..];
                            let avail = MAX_SEQUENCE_BYTES.saturating_sub(data.len());
                            if avail > 0 {
                                data.extend_from_slice(&chunk[..chunk.len().min(avail)]);
                            }
                            i = bytes.len();
                        }
                    }
                }
                InterceptorState::OscPassThrough(esc_seen) => {
                    let start = i;
                    let mut ended = false;
                    while i < bytes.len() {
                        let b = bytes[i];
                        i += 1;
                        if *esc_seen {
                            if b == b'\\' {
                                *esc_seen = false;
                                ended = true;
                                break;
                            } else if b == 0x1B {
                                *esc_seen = true;
                            } else {
                                *esc_seen = false;
                                if b == 0x18 || b == 0x1A {
                                    ended = true;
                                    break;
                                }
                            }
                        } else if b == 0x1B {
                            *esc_seen = true;
                        } else if b == 0x07 || b == 0x18 || b == 0x1A {
                            ended = true;
                            break;
                        }
                    }
                    emit(StreamAction::PassThrough(&bytes[start..i]));
                    if ended {
                        self.state = InterceptorState::Normal;
                    }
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
