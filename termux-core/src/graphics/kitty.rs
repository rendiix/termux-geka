use std::borrow::Cow;
use std::collections::HashSet;
use std::io::Read;

use flate2::read::ZlibDecoder;

use super::iterm::sniff_image_dimensions;
use super::{
    decode_base64_flex, parse_ascii_i32, parse_ascii_u32, parse_ascii_u64, trim_ascii_ws,
    GraphicsActionResult, GraphicsStore, ImagePlacement, PlacementEnv, IMAGE_FORMAT_ENCODED,
    IMAGE_FORMAT_RGBA8888, MAX_IMAGE_BYTES, MAX_IMAGE_DIM, MAX_SEQUENCE_BYTES,
    PLACEMENT_FLAG_REPLACE_OCCLUDED,
};

#[derive(Debug, Clone, Copy, Default)]
struct KittyParams {
    action: Option<u8>,
    transmission: Option<u8>,
    compression: Option<u8>,
    format: Option<u32>,
    more: bool,
    client_id: Option<u32>,
    placement_id: Option<u32>,
    width: Option<u32>,
    height: Option<u32>,
    src_x: Option<i32>,
    src_y: Option<i32>,
    src_w: Option<i32>,
    src_h: Option<i32>,
    cols: Option<i32>,
    rows: Option<i32>,
    x_offset: Option<i32>,
    y_offset: Option<i32>,
    z_index: Option<i32>,
    quiet: Option<u32>,
    no_cursor: Option<bool>,
    file_offset: Option<u64>,
    file_size: Option<usize>,
    delete_mode: Option<u8>,
}

impl KittyParams {
    fn parse(header_bytes: &[u8]) -> Self {
        let mut p = Self::default();
        if header_bytes.is_empty() {
            return p;
        }
        for kv in header_bytes.split(|&b| b == b',') {
            let Some(eq) = kv.iter().position(|&b| b == b'=') else {
                continue;
            };
            let key = trim_ascii_ws(&kv[..eq]);
            let val = trim_ascii_ws(&kv[eq + 1..]);
            match key {
                b"a" => p.action = Some(if val.len() == 1 { val[0] } else { 0 }),
                b"t" => p.transmission = Some(if val.len() == 1 { val[0] } else { 0 }),
                b"o" => p.compression = Some(if val.len() == 1 { val[0] } else { 0 }),
                b"d" => p.delete_mode = Some(if val.len() == 1 { val[0] } else { 0 }),
                b"m" => p.more = val == b"1",
                b"f" => p.format = parse_ascii_u32(val),
                b"i" => p.client_id = parse_ascii_u32(val),
                b"p" => p.placement_id = parse_ascii_u32(val),
                b"s" => p.width = parse_ascii_u32(val),
                b"v" => p.height = parse_ascii_u32(val),
                b"x" => p.src_x = parse_ascii_i32(val),
                b"y" => p.src_y = parse_ascii_i32(val),
                b"w" => p.src_w = parse_ascii_i32(val),
                b"h" => p.src_h = parse_ascii_i32(val),
                b"c" => p.cols = parse_ascii_i32(val),
                b"r" => p.rows = parse_ascii_i32(val),
                b"X" => p.x_offset = parse_ascii_i32(val),
                b"Y" => p.y_offset = parse_ascii_i32(val),
                b"z" => p.z_index = parse_ascii_i32(val),
                b"q" => p.quiet = parse_ascii_u32(val),
                b"C" => p.no_cursor = parse_ascii_u32(val).map(|n| n == 1),
                b"O" => p.file_offset = parse_ascii_u64(val),
                b"S" => p.file_size = parse_ascii_u32(val).map(|n| n as usize),
                _ => {}
            }
        }
        p
    }

    fn merge_from_chunk(&mut self, next: &KittyParams) {
        if self.action.is_none() { self.action = next.action; }
        if self.transmission.is_none() { self.transmission = next.transmission; }
        if self.compression.is_none() { self.compression = next.compression; }
        if self.format.is_none() { self.format = next.format; }
        if self.client_id.is_none() { self.client_id = next.client_id; }
        if self.placement_id.is_none() { self.placement_id = next.placement_id; }
        if self.width.is_none() { self.width = next.width; }
        if self.height.is_none() { self.height = next.height; }
        if self.src_x.is_none() { self.src_x = next.src_x; }
        if self.src_y.is_none() { self.src_y = next.src_y; }
        if self.src_w.is_none() { self.src_w = next.src_w; }
        if self.src_h.is_none() { self.src_h = next.src_h; }
        if self.cols.is_none() { self.cols = next.cols; }
        if self.rows.is_none() { self.rows = next.rows; }
        if self.x_offset.is_none() { self.x_offset = next.x_offset; }
        if self.y_offset.is_none() { self.y_offset = next.y_offset; }
        if self.z_index.is_none() { self.z_index = next.z_index; }
        if self.quiet.is_none() { self.quiet = next.quiet; }
        if self.no_cursor.is_none() { self.no_cursor = next.no_cursor; }
        if self.file_offset.is_none() { self.file_offset = next.file_offset; }
        if self.file_size.is_none() { self.file_size = next.file_size; }
        if self.delete_mode.is_none() { self.delete_mode = next.delete_mode; }
    }
}

#[derive(Debug, Clone)]
pub(super) struct KittyPendingChunk {
    params: KittyParams,
    payload: Vec<u8>,
}


fn format_kitty_reply(id: u32, placement_id: u32, ok: bool, msg: &str, quiet: u32) -> Option<Vec<u8>> {
    if quiet >= 2 || (ok && quiet >= 1) || id == 0 {
        return None;
    }
    let mut out = if placement_id > 0 {
        format!("\x1b_Gi={id},p={placement_id};")
    } else {
        format!("\x1b_Gi={id};")
    };
    if ok {
        out.push_str("OK");
    } else {
        out.push_str("EINVAL:");
        out.push_str(msg);
    }
    out.push_str("\x1b\\");
    Some(out.into_bytes())
}

fn is_sensitive_kitty_path(path: &str) -> bool {
    if path.is_empty() || path.contains('\0') {
        return true;
    }
    let normalized = std::path::Path::new(path);
    let canon = std::fs::canonicalize(normalized).ok();
    let check_str = |s: &str| -> bool {
        s.starts_with("/proc/")
            || s == "/proc"
            || s.starts_with("/sys/")
            || s == "/sys"
            || s.starts_with("/dev/")
            || s == "/dev"
            || s.contains("/shared_prefs/")
            || s.contains("/databases/")
            || s.contains("/code_cache/")
            || s.contains("/usr/var/run/")
            || s.contains("/.ssh/")
            || s.contains("/.gnupg/")
            || s.contains("/.aws/")
    };
    if check_str(path) {
        return true;
    }
    if let Some(ref c) = canon {
        if let Some(cs) = c.to_str() {
            if check_str(cs) {
                return true;
            }
        }
    }
    false
}

pub(super) fn read_kitty_file(path: &str, offset: u64, size: Option<usize>, delete_after: bool) -> Result<Vec<u8>, String> {
    use std::io::{Seek, SeekFrom};
    use std::os::unix::fs::{MetadataExt, OpenOptionsExt};

    if is_sensitive_kitty_path(path) {
        return Err("access denied".to_string());
    }

    let mut file = std::fs::OpenOptions::new()
        .read(true)
        .custom_flags(libc::O_NONBLOCK | libc::O_NOFOLLOW)
        .open(path)
        .map_err(|_| "failed to open file".to_string())?;
    let meta = file.metadata().map_err(|_| "stat failed".to_string())?;
    if !meta.file_type().is_file() {
        return Err("not a regular file".to_string());
    }
    if offset > 0 {
        file.seek(SeekFrom::Start(offset))
            .map_err(|_| "seek failed".to_string())?;
    }
    let avail = meta.len().saturating_sub(offset).min(MAX_IMAGE_BYTES as u64) as usize;
    let init_cap = match size {
        Some(req_size) => {
            if req_size > MAX_IMAGE_BYTES {
                return Err("image file too large".to_string());
            }
            req_size.min(avail.max(req_size))
        }
        None => avail.saturating_add(1).min(MAX_IMAGE_BYTES + 1),
    };
    let mut buf = Vec::with_capacity(init_cap);
    match size {
        Some(req_size) => {
            file.take(req_size as u64)
                .read_to_end(&mut buf)
                .map_err(|_| "read failed".to_string())?;
        }
        None => {
            file.take((MAX_IMAGE_BYTES + 1) as u64)
                .read_to_end(&mut buf)
                .map_err(|_| "read failed".to_string())?;
            if buf.len() > MAX_IMAGE_BYTES {
                return Err("image file too large".to_string());
            }
        }
    }
    if delete_after && path.contains("tty-graphics-protocol") {
        if let (Ok(link_meta), Ok(canon)) = (std::fs::symlink_metadata(path), std::fs::canonicalize(path)) {
            if link_meta.file_type().is_file()
                && link_meta.dev() == meta.dev()
                && link_meta.ino() == meta.ino()
            {
                let mut allowed = false;
                for dir in [
                    std::env::var_os("TMPDIR").map(std::path::PathBuf::from),
                    Some(std::env::temp_dir()),
                    Some(std::path::PathBuf::from("/data/data/com.termux/files/usr/tmp")),
                    Some(std::path::PathBuf::from("/tmp")),
                ]
                .into_iter()
                .flatten()
                {
                    if let Ok(canon_dir) = std::fs::canonicalize(dir) {
                        if canon.starts_with(&canon_dir) {
                            allowed = true;
                            break;
                        }
                    }
                }
                if allowed {
                    let _ = std::fs::remove_file(&canon);
                }
            }
        }
    }
    Ok(buf)
}

fn decompress_zlib_bounded(data: &[u8], capacity_hint: usize) -> Result<Vec<u8>, String> {
    let decoder = ZlibDecoder::new(data);
    let mut out = Vec::with_capacity(capacity_hint.min(MAX_IMAGE_BYTES));
    decoder
        .take((MAX_IMAGE_BYTES + 1) as u64)
        .read_to_end(&mut out)
        .map_err(|_| "zlib decompression failed".to_string())?;
    if out.len() > MAX_IMAGE_BYTES {
        return Err("decompressed image exceeds limit".to_string());
    }
    Ok(out)
}

fn decode_kitty_pixels(
    mut raw: Vec<u8>,
    format_code: u32,
    width_param: u32,
    height_param: u32,
) -> Result<(i32, u32, u32, Vec<u8>), String> {
    match format_code {
        100 => {
            let (w, h) = sniff_image_dimensions(&raw)
                .ok_or_else(|| "invalid PNG payload".to_string())?;
            if w == 0
                || h == 0
                || w > MAX_IMAGE_DIM
                || h > MAX_IMAGE_DIM
                || (w as u64).saturating_mul(h as u64).saturating_mul(4) > MAX_IMAGE_BYTES as u64
            {
                return Err("PNG dimensions out of range".to_string());
            }
            Ok((IMAGE_FORMAT_ENCODED, w, h, raw))
        }
        24 => {
            let w = width_param;
            let h = height_param;
            if w == 0 || h == 0 || w > MAX_IMAGE_DIM || h > MAX_IMAGE_DIM {
                return Err("invalid RGB dimensions".to_string());
            }
            let expected = (w as usize)
                .checked_mul(h as usize)
                .and_then(|px| px.checked_mul(3))
                .ok_or_else(|| "overflow".to_string())?;
            if raw.len() < expected {
                return Err("truncated RGB pixel data".to_string());
            }
            let rgba_len = (w as usize) * (h as usize) * 4;
            if rgba_len > MAX_IMAGE_BYTES {
                return Err("image exceeds memory limit".to_string());
            }
            let mut rgba = Vec::with_capacity(rgba_len);
            let spare = &mut rgba.spare_capacity_mut()[..rgba_len];
            let (src_chunks, _) = raw[..expected].as_chunks::<3>();
            let (dst_chunks, _) = spare.as_chunks_mut::<4>();
            for (src, dst) in src_chunks.iter().zip(dst_chunks.iter_mut()) {
                dst[0].write(src[0]);
                dst[1].write(src[1]);
                dst[2].write(src[2]);
                dst[3].write(0xFF);
            }
            // SAFETY: every element in `0..rgba_len` was written above (`rgba_len == src_chunks.len() * 4`).
            unsafe {
                rgba.set_len(rgba_len);
            }
            Ok((IMAGE_FORMAT_RGBA8888, w, h, rgba))
        }
        32 => {
            let w = width_param;
            let h = height_param;
            if w == 0 || h == 0 || w > MAX_IMAGE_DIM || h > MAX_IMAGE_DIM {
                return Err("invalid RGBA dimensions".to_string());
            }
            let expected = (w as usize)
                .checked_mul(h as usize)
                .and_then(|px| px.checked_mul(4))
                .ok_or_else(|| "overflow".to_string())?;
            if raw.len() < expected {
                return Err("truncated RGBA pixel data".to_string());
            }
            if expected > MAX_IMAGE_BYTES {
                return Err("image exceeds memory limit".to_string());
            }
            raw.truncate(expected);
            Ok((IMAGE_FORMAT_RGBA8888, w, h, raw))
        }
        _ => Err("unsupported format".to_string()),
    }
}

fn compute_kitty_cell_span(
    params: &KittyParams,
    img_w: u32,
    img_h: u32,
    env: PlacementEnv,
) -> (i32, i32, i32, i32, i32, i32) {
    let cw = env.cell_w.max(1);
    let ch = env.cell_h.max(1);
    let src_x = params.src_x.unwrap_or(0).max(0);
    let src_y = params.src_y.unwrap_or(0).max(0);
    let src_w = params.src_w.unwrap_or(0).max(0);
    let src_h = params.src_h.unwrap_or(0).max(0);

    let eff_w = if src_w > 0 {
        src_w
    } else {
        (img_w.min(MAX_IMAGE_DIM) as i32 - src_x).max(1)
    }
    .clamp(1, MAX_IMAGE_DIM as i32);
    let eff_h = if src_h > 0 {
        src_h
    } else {
        (img_h.min(MAX_IMAGE_DIM) as i32 - src_y).max(1)
    }
    .clamp(1, MAX_IMAGE_DIM as i32);

    let req_cols = params.cols.unwrap_or(0);
    let req_rows = params.rows.unwrap_or(0);

    let (cols, rows) = if req_cols > 0 && req_rows > 0 {
        (req_cols, req_rows)
    } else if req_cols > 0 {
        let target_w_px = (req_cols as f64) * (cw as f64);
        let scaled_h_px = target_w_px * (eff_h as f64) / (eff_w.max(1) as f64);
        let r = (scaled_h_px / (ch as f64)).ceil().max(1.0) as i32;
        (req_cols, r)
    } else if req_rows > 0 {
        let target_h_px = (req_rows as f64) * (ch as f64);
        let scaled_w_px = target_h_px * (eff_w as f64) / (eff_h.max(1) as f64);
        let c = (scaled_w_px / (cw as f64)).ceil().max(1.0) as i32;
        (c, req_rows)
    } else {
        let c = ((eff_w as i64 + cw as i64 - 1) / cw as i64).max(1) as i32;
        let r = ((eff_h as i64 + ch as i64 - 1) / ch as i64).max(1) as i32;
        (c, r)
    };

    (
        cols.clamp(1, env.screen_cols.max(1) * 4),
        rows.clamp(1, 1024),
        src_x,
        src_y,
        src_w,
        src_h,
    )
}

pub fn handle_kitty_apc(
    store: &mut GraphicsStore,
    raw_apc: &[u8],
    env: PlacementEnv,
) -> GraphicsActionResult {
    // raw_apc starts after 'G'
    let (header_bytes, payload_bytes) = match raw_apc.iter().position(|&b| b == b';') {
        Some(pos) => (&raw_apc[..pos], &raw_apc[pos + 1..]),
        None => (raw_apc, &[][..]),
    };

    let cur_params = KittyParams::parse(header_bytes);
    let more = cur_params.more;
    let is_unrelated_command = store.kitty_chunk.as_ref().is_some_and(|pending| {
        matches!(cur_params.action, Some(b'd' | b'p' | b'q' | b'a'))
            || (cur_params.action.is_some()
                && cur_params.client_id.is_some()
                && cur_params.client_id != pending.params.client_id)
    });
    if is_unrelated_command {
        store.kitty_chunk = None;
    }
    let (params, full_payload): (KittyParams, Cow<'_, [u8]>) = if let Some(mut pending) = store.kitty_chunk.take() {
        pending.params.merge_from_chunk(&cur_params);
        if pending.payload.len().saturating_add(payload_bytes.len()) > MAX_SEQUENCE_BYTES {
            let id = pending.params.client_id.unwrap_or(0);
            let pid = pending.params.placement_id.unwrap_or(0);
            let quiet = pending.params.quiet.unwrap_or(0);
            return GraphicsActionResult {
                reply: format_kitty_reply(id, pid, false, "chunk buffer overflow", quiet),
                ..Default::default()
            };
        }
        pending.payload.extend_from_slice(payload_bytes);
        if more {
            store.kitty_chunk = Some(pending);
            return GraphicsActionResult::default();
        }
        (pending.params, Cow::Owned(pending.payload))
    } else if more {
        if payload_bytes.len() > MAX_SEQUENCE_BYTES {
            return GraphicsActionResult::default();
        }
        let cap = payload_bytes.len().max(16 * 1024).saturating_mul(4).min(262_144);
        let mut payload = Vec::with_capacity(cap.max(payload_bytes.len()));
        payload.extend_from_slice(payload_bytes);
        store.kitty_chunk = Some(KittyPendingChunk {
            params: cur_params,
            payload,
        });
        return GraphicsActionResult::default();
    } else {
        (cur_params, Cow::Borrowed(payload_bytes))
    };

    let action = params.action.unwrap_or(b't');
    let quiet = params.quiet.unwrap_or(0);
    let placement_id = params.placement_id.unwrap_or(0);
    let client_id = params.client_id.unwrap_or(0);
    if action == b't' && client_id == 0 {
        return GraphicsActionResult {
            reply: format_kitty_reply(0, placement_id, false, "missing image id", quiet),
            ..Default::default()
        };
    }

    match action {
        b'a' => {
            // Animation control frames acknowledged cleanly.
            return GraphicsActionResult {
                reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
                ..Default::default()
            };
        }
        b'd' => {
            let d_mode = params.delete_mode.unwrap_or(b'a');
            let delete_unreferenced = d_mode.is_ascii_uppercase();
            let before_p = store.placements.len();
            let before_i = store.images.len();
            match d_mode.to_ascii_lowercase() {
                b'a' => store.placements.retain(|p| p.is_alt_screen != env.is_alt_screen),
                b'i' => {
                    if client_id != 0 {
                        store.placements.retain(|p| {
                            !(p.image_id == client_id
                                && (placement_id == 0 || p.placement_id == placement_id))
                        });
                    }
                }
                b'c' => {
                    store.placements.retain(|p| {
                        !(p.is_alt_screen == env.is_alt_screen
                            && env.cursor_abs_row >= p.abs_row
                            && env.cursor_abs_row < p.abs_row + p.rows as i64
                            && env.cursor_col >= p.col
                            && env.cursor_col < p.col + p.cols)
                    });
                }
                b'p' => {
                    let x = params.src_x.unwrap_or(1).saturating_sub(1);
                    let y = params.src_y.unwrap_or(1).saturating_sub(1);
                    let target_abs = env.active_screen_abs_top.saturating_add(y as i64);
                    store.placements.retain(|p| {
                        !(p.is_alt_screen == env.is_alt_screen
                            && x >= p.col
                            && x < p.col + p.cols
                            && target_abs >= p.abs_row
                            && target_abs < p.abs_row + p.rows as i64)
                    });
                }
                b'x' => {
                    let x = params.src_x.unwrap_or(1).saturating_sub(1);
                    store.placements.retain(|p| {
                        !(p.is_alt_screen == env.is_alt_screen && x >= p.col && x < p.col + p.cols)
                    });
                }
                b'y' => {
                    let y = params.src_y.unwrap_or(1).saturating_sub(1);
                    let target_abs = env.active_screen_abs_top.saturating_add(y as i64);
                    store.placements.retain(|p| {
                        !(p.is_alt_screen == env.is_alt_screen
                            && target_abs >= p.abs_row
                            && target_abs < p.abs_row + p.rows as i64)
                    });
                }
                b'z' => {
                    let z = params.z_index.unwrap_or(0);
                    store
                        .placements
                        .retain(|p| !(p.is_alt_screen == env.is_alt_screen && p.z_index == z));
                }
                _ => {}
            }
            if delete_unreferenced {
                if d_mode.eq_ignore_ascii_case(&b'i') {
                    if client_id != 0
                        && !store.placements.iter().any(|p| p.image_id == client_id)
                    {
                        if let Some(img) = store.images.remove(&client_id) {
                            store.total_bytes = store.total_bytes.saturating_sub(img.bytes.len());
                        }
                    }
                } else {
                    let referenced: HashSet<u32> = store.placements.iter().map(|p| p.image_id).collect();
                    let to_rm: Vec<u32> = store
                        .images
                        .keys()
                        .copied()
                        .filter(|id| !referenced.contains(id))
                        .collect();
                    for id in to_rm {
                        if let Some(img) = store.images.remove(&id) {
                            store.total_bytes = store.total_bytes.saturating_sub(img.bytes.len());
                        }
                    }
                }
            } else {
                store.trim_orphan_auto_images();
            }
            let mutated = store.placements.len() != before_p || store.images.len() != before_i;
            return GraphicsActionResult {
                reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
                mutated,
                ..Default::default()
            };
        }
        b'p' => {
            let Some((img_w, img_h, img_gen)) = store
                .images
                .get(&client_id)
                .map(|img| (img.width, img.height, img.generation))
            else {
                return GraphicsActionResult {
                    reply: format_kitty_reply(client_id, placement_id, false, "ENOENT", quiet),
                    ..Default::default()
                };
            };
            let (cols, rows, src_x, src_y, src_w, src_h) =
                compute_kitty_cell_span(&params, img_w, img_h, env);
            let x_offset = params.x_offset.unwrap_or(0);
            let y_offset = params.y_offset.unwrap_or(0);
            let z_index = params.z_index.unwrap_or(0);
            let no_cursor = params.no_cursor.unwrap_or(false);
            store.add_placement(ImagePlacement {
                image_id: client_id,
                placement_id,
                generation: img_gen,
                is_alt_screen: env.is_alt_screen,
                abs_row: env.cursor_abs_row,
                col: env.cursor_col,
                cols,
                rows,
                x_offset,
                y_offset,
                src_x,
                src_y,
                src_w,
                src_h,
                z_index,
                pixel_w: img_w as i32,
                pixel_h: img_h as i32,
                flags: if placement_id == 0 {
                    PLACEMENT_FLAG_REPLACE_OCCLUDED
                } else {
                    0
                },
            });
            return GraphicsActionResult {
                reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
                advance_cursor: if no_cursor {
                    None
                } else {
                    Some((env.cursor_col, cols, rows, false))
                },
                mutated: true,
            };
        }
        b'q' | b't' | b'T' | b'f' => {}
        _ => {
            return GraphicsActionResult {
                reply: format_kitty_reply(client_id, placement_id, false, "unsupported action", quiet),
                ..Default::default()
            };
        }
    }

    // Actions requiring payload decode: "q", "t", "T", "f"
    let transmission = params.transmission.unwrap_or(b'd');
    if action == b'q' && (transmission == b'f' || transmission == b't') {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "unsupported query transmission", quiet),
            ..Default::default()
        };
    }
    let decoded_payload = match transmission {
        b'd' => match decode_base64_flex(&full_payload) {
            Ok(b) => b,
            Err(e) => {
                return GraphicsActionResult {
                    reply: format_kitty_reply(client_id, placement_id, false, &e, quiet),
                    ..Default::default()
                };
            }
        },
        b'f' | b't' => {
            let path_bytes = match decode_base64_flex(&full_payload) {
                Ok(b) => b,
                Err(e) => {
                    return GraphicsActionResult {
                        reply: format_kitty_reply(client_id, placement_id, false, &e, quiet),
                        ..Default::default()
                    };
                }
            };
            let path_str = match std::str::from_utf8(&path_bytes) {
                Ok(s) => s,
                Err(_) => {
                    return GraphicsActionResult {
                        reply: format_kitty_reply(client_id, placement_id, false, "invalid path", quiet),
                        ..Default::default()
                    };
                }
            };
            let off = params.file_offset.unwrap_or(0);
            let sz = params.file_size;
            match read_kitty_file(path_str, off, sz, transmission == b't') {
                Ok(b) => b,
                Err(e) => {
                    return GraphicsActionResult {
                        reply: format_kitty_reply(client_id, placement_id, false, &e, quiet),
                        ..Default::default()
                    };
                }
            }
        }
        _ => {
            return GraphicsActionResult {
                reply: format_kitty_reply(client_id, placement_id, false, "unsupported t=", quiet),
                ..Default::default()
            };
        }
    };
    drop(full_payload);

    let format_code = params.format.unwrap_or(32);
    let width_param = params.width.unwrap_or(0);
    let height_param = params.height.unwrap_or(0);

    let raw_pixels = if params.compression == Some(b'z') {
        let cap_hint = match format_code {
            24 if width_param > 0 && height_param > 0 => {
                (width_param as usize).saturating_mul(height_param as usize).saturating_mul(3)
            }
            32 if width_param > 0 && height_param > 0 => {
                (width_param as usize).saturating_mul(height_param as usize).saturating_mul(4)
            }
            _ => decoded_payload.len().saturating_mul(4),
        };
        let decompressed = match decompress_zlib_bounded(&decoded_payload, cap_hint) {
            Ok(b) => b,
            Err(e) => {
                return GraphicsActionResult {
                    reply: format_kitty_reply(client_id, placement_id, false, &e, quiet),
                    ..Default::default()
                };
            }
        };
        drop(decoded_payload);
        decompressed
    } else {
        decoded_payload
    };

    let (img_fmt, img_w, img_h, img_bytes) =
        match decode_kitty_pixels(raw_pixels, format_code, width_param, height_param) {
            Ok(v) => v,
            Err(e) => {
                return GraphicsActionResult {
                    reply: format_kitty_reply(client_id, placement_id, false, &e, quiet),
                    ..Default::default()
                };
            }
        };

    if action == b'q' {
        let reply_id = if client_id != 0 { client_id } else { 1 };
        return GraphicsActionResult {
            reply: format_kitty_reply(reply_id, placement_id, true, "", quiet),
            ..Default::default()
        };
    }

    let image_id = if client_id != 0 {
        client_id
    } else {
        store.alloc_auto_id()
    };

    let had_placement = store.placements.iter().any(|p| p.image_id == image_id);
    let gen = store.store_image(image_id, img_fmt, img_w, img_h, img_bytes);
    if gen == 0 {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "image too large", quiet),
            ..Default::default()
        };
    }

    if action == b'f' || action == b't' {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
            mutated: action == b'f' || had_placement,
            ..Default::default()
        };
    }

    // Default / "T": store + display at cursor
    let (cols, rows, src_x, src_y, src_w, src_h) =
        compute_kitty_cell_span(&params, img_w, img_h, env);
    let x_offset = params.x_offset.unwrap_or(0);
    let y_offset = params.y_offset.unwrap_or(0);
    let z_index = params.z_index.unwrap_or(0);
    let no_cursor = params.no_cursor.unwrap_or(false);
    store.add_placement(ImagePlacement {
        image_id,
        placement_id,
        generation: gen,
        is_alt_screen: env.is_alt_screen,
        abs_row: env.cursor_abs_row,
        col: env.cursor_col,
        cols,
        rows,
        x_offset,
        y_offset,
        src_x,
        src_y,
        src_w,
        src_h,
        z_index,
        pixel_w: img_w as i32,
        pixel_h: img_h as i32,
        flags: if placement_id == 0 {
            PLACEMENT_FLAG_REPLACE_OCCLUDED
        } else {
            0
        },
    });

    GraphicsActionResult {
        reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
        advance_cursor: if no_cursor {
            None
        } else {
            Some((env.cursor_col, cols, rows, false))
        },
        mutated: true,
    }
}
