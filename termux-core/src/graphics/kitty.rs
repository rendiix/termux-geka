use std::borrow::Cow;
use std::io::Read;
use std::sync::Arc;
use std::time::{Duration, Instant};

use flate2::read::ZlibDecoder;

use super::iterm::sniff_image_dimensions;
use super::{
    decode_base64_flex, effective_animation_gap_ms, parse_ascii_i32, parse_ascii_u32,
    parse_ascii_u64, trim_ascii_ws, AnimationFrame, AnimationState, GraphicsActionResult,
    GraphicsStore, ImageAnimation, ImagePlacement, PlacementEnv, VirtualPlacement,
    IMAGE_FORMAT_ENCODED, IMAGE_FORMAT_RGBA8888, MAX_ANIMATION_FRAMES, MAX_IMAGE_BYTES,
    MAX_IMAGE_DIM, MAX_SEQUENCE_BYTES, PLACEMENT_FLAG_REPLACE_OCCLUDED,
};

/// Official 297 Kitty Graphics Protocol Unicode Placeholder diacritics
/// (from Kitty `gen/rowcolumn-diacritics.txt`), strictly sorted ascending for binary search.
pub const KITTY_DIACRITICS: [u32; 297] = [
    0x0305, 0x030D, 0x030E, 0x0310, 0x0312, 0x033D, 0x033E, 0x033F,
    0x0346, 0x034A, 0x034B, 0x034C, 0x0350, 0x0351, 0x0352, 0x0357,
    0x035B, 0x0363, 0x0364, 0x0365, 0x0366, 0x0367, 0x0368, 0x0369,
    0x036A, 0x036B, 0x036C, 0x036D, 0x036E, 0x036F, 0x0483, 0x0484,
    0x0485, 0x0486, 0x0487, 0x0592, 0x0593, 0x0594, 0x0595, 0x0597,
    0x0598, 0x0599, 0x059C, 0x059D, 0x059E, 0x059F, 0x05A0, 0x05A1,
    0x05A8, 0x05A9, 0x05AB, 0x05AC, 0x05AF, 0x05C4, 0x0610, 0x0611,
    0x0612, 0x0613, 0x0614, 0x0615, 0x0616, 0x0617, 0x0657, 0x0658,
    0x0659, 0x065A, 0x065B, 0x065D, 0x065E, 0x06D6, 0x06D7, 0x06D8,
    0x06D9, 0x06DA, 0x06DB, 0x06DC, 0x06DF, 0x06E0, 0x06E1, 0x06E2,
    0x06E4, 0x06E7, 0x06E8, 0x06EB, 0x06EC, 0x0730, 0x0732, 0x0733,
    0x0735, 0x0736, 0x073A, 0x073D, 0x073F, 0x0740, 0x0741, 0x0743,
    0x0745, 0x0747, 0x0749, 0x074A, 0x07EB, 0x07EC, 0x07ED, 0x07EE,
    0x07EF, 0x07F0, 0x07F1, 0x07F3, 0x0816, 0x0817, 0x0818, 0x0819,
    0x081B, 0x081C, 0x081D, 0x081E, 0x081F, 0x0820, 0x0821, 0x0822,
    0x0823, 0x0825, 0x0826, 0x0827, 0x0829, 0x082A, 0x082B, 0x082C,
    0x082D, 0x0951, 0x0953, 0x0954, 0x0F82, 0x0F83, 0x0F86, 0x0F87,
    0x135D, 0x135E, 0x135F, 0x17DD, 0x193A, 0x1A17, 0x1A75, 0x1A76,
    0x1A77, 0x1A78, 0x1A79, 0x1A7A, 0x1A7B, 0x1A7C, 0x1B6B, 0x1B6D,
    0x1B6E, 0x1B6F, 0x1B70, 0x1B71, 0x1B72, 0x1B73, 0x1CD0, 0x1CD1,
    0x1CD2, 0x1CDA, 0x1CDB, 0x1CE0, 0x1DC0, 0x1DC1, 0x1DC3, 0x1DC4,
    0x1DC5, 0x1DC6, 0x1DC7, 0x1DC8, 0x1DC9, 0x1DCB, 0x1DCC, 0x1DD1,
    0x1DD2, 0x1DD3, 0x1DD4, 0x1DD5, 0x1DD6, 0x1DD7, 0x1DD8, 0x1DD9,
    0x1DDA, 0x1DDB, 0x1DDC, 0x1DDD, 0x1DDE, 0x1DDF, 0x1DE0, 0x1DE1,
    0x1DE2, 0x1DE3, 0x1DE4, 0x1DE5, 0x1DE6, 0x1DFE, 0x20D0, 0x20D1,
    0x20D4, 0x20D5, 0x20D6, 0x20D7, 0x20DB, 0x20DC, 0x20E1, 0x20E7,
    0x20E9, 0x20F0, 0x2CEF, 0x2CF0, 0x2CF1, 0x2DE0, 0x2DE1, 0x2DE2,
    0x2DE3, 0x2DE4, 0x2DE5, 0x2DE6, 0x2DE7, 0x2DE8, 0x2DE9, 0x2DEA,
    0x2DEB, 0x2DEC, 0x2DED, 0x2DEE, 0x2DEF, 0x2DF0, 0x2DF1, 0x2DF2,
    0x2DF3, 0x2DF4, 0x2DF5, 0x2DF6, 0x2DF7, 0x2DF8, 0x2DF9, 0x2DFA,
    0x2DFB, 0x2DFC, 0x2DFD, 0x2DFE, 0x2DFF, 0xA66F, 0xA67C, 0xA67D,
    0xA6F0, 0xA6F1, 0xA8E0, 0xA8E1, 0xA8E2, 0xA8E3, 0xA8E4, 0xA8E5,
    0xA8E6, 0xA8E7, 0xA8E8, 0xA8E9, 0xA8EA, 0xA8EB, 0xA8EC, 0xA8ED,
    0xA8EE, 0xA8EF, 0xA8F0, 0xA8F1, 0xAAB0, 0xAAB2, 0xAAB3, 0xAAB7,
    0xAAB8, 0xAABE, 0xAABF, 0xAAC1, 0xFE20, 0xFE21, 0xFE22, 0xFE23,
    0xFE24, 0xFE25, 0xFE26, 0x10A0F, 0x10A38, 0x1D185, 0x1D186, 0x1D187,
    0x1D188, 0x1D189, 0x1D1AA, 0x1D1AB, 0x1D1AC, 0x1D1AD, 0x1D242, 0x1D243,
    0x1D244,
];

#[inline]
pub fn kitty_diacritic_index(ch: char) -> Option<u32> {
    KITTY_DIACRITICS.binary_search(&(ch as u32)).ok().map(|i| i as u32)
}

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
    bg_color_u32: Option<u32>,
    z_index: Option<i32>,
    quiet: Option<u32>,
    no_cursor: Option<bool>,
    unicode_placeholder: Option<bool>,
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
                b"Y" => {
                    p.y_offset = parse_ascii_i32(val);
                    p.bg_color_u32 = parse_ascii_u32(val);
                }
                b"z" => p.z_index = parse_ascii_i32(val),
                b"q" => p.quiet = parse_ascii_u32(val),
                b"C" => p.no_cursor = parse_ascii_u32(val).map(|n| n == 1),
                b"U" => p.unicode_placeholder = parse_ascii_u32(val).map(|n| n == 1),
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
        if self.bg_color_u32.is_none() { self.bg_color_u32 = next.bg_color_u32; }
        if self.z_index.is_none() { self.z_index = next.z_index; }
        if self.quiet.is_none() { self.quiet = next.quiet; }
        if self.no_cursor.is_none() { self.no_cursor = next.no_cursor; }
        if self.unicode_placeholder.is_none() { self.unicode_placeholder = next.unicode_placeholder; }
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

struct RgbaSurface<'a> {
    pixels: &'a [u8],
    width: usize,
    height: usize,
}

struct RgbaSurfaceMut<'a> {
    pixels: &'a mut [u8],
    width: usize,
    height: usize,
}

struct ComposeRect {
    dst_x: usize,
    dst_y: usize,
    src_x: usize,
    src_y: usize,
    width: usize,
    height: usize,
    overwrite: bool,
}

fn compose_rgba_rect(dst: &mut RgbaSurfaceMut<'_>, src: &RgbaSurface<'_>, rect: ComposeRect) {
    if rect.dst_x >= dst.width
        || rect.dst_y >= dst.height
        || rect.src_x >= src.width
        || rect.src_y >= src.height
    {
        return;
    }
    let w = rect
        .width
        .min(dst.width - rect.dst_x)
        .min(src.width - rect.src_x);
    let h = rect
        .height
        .min(dst.height - rect.dst_y)
        .min(src.height - rect.src_y);
    if w == 0 || h == 0 {
        return;
    }
    for row in 0..h {
        let src_row_off = ((rect.src_y + row) * src.width + rect.src_x) * 4;
        let dst_row_off = ((rect.dst_y + row) * dst.width + rect.dst_x) * 4;
        if rect.overwrite {
            let byte_w = w * 4;
            dst.pixels[dst_row_off..dst_row_off + byte_w]
                .copy_from_slice(&src.pixels[src_row_off..src_row_off + byte_w]);
        } else {
            for col in 0..w {
                let si = src_row_off + col * 4;
                let di = dst_row_off + col * 4;
                let sr = src.pixels[si] as u32;
                let sg = src.pixels[si + 1] as u32;
                let sb = src.pixels[si + 2] as u32;
                let sa = src.pixels[si + 3] as u32;
                if sa == 0 {
                    continue;
                }
                if sa == 255 {
                    dst.pixels[di] = sr as u8;
                    dst.pixels[di + 1] = sg as u8;
                    dst.pixels[di + 2] = sb as u8;
                    dst.pixels[di + 3] = 255;
                    continue;
                }
                let dr = dst.pixels[di] as u32;
                let dg = dst.pixels[di + 1] as u32;
                let db = dst.pixels[di + 2] as u32;
                let da = dst.pixels[di + 3] as u32;
                let inv_sa = 255 - sa;
                let da_scaled = (da * inv_sa + 127) / 255;
                // `sa` is in 1..=254 here, so `out_a` is strictly positive.
                let out_a = sa + da_scaled;
                let r = (sr * sa + dr * da_scaled + out_a / 2) / out_a;
                let g = (sg * sa + dg * da_scaled + out_a / 2) / out_a;
                let b = (sb * sa + db * da_scaled + out_a / 2) / out_a;
                dst.pixels[di] = r.min(255) as u8;
                dst.pixels[di + 1] = g.min(255) as u8;
                dst.pixels[di + 2] = b.min(255) as u8;
                dst.pixels[di + 3] = out_a.min(255) as u8;
            }
        }
    }
}

fn ensure_animation_initialized(store: &mut GraphicsStore, image_id: u32) -> bool {
    let Some(img) = store.images.get_mut(&image_id) else {
        return false;
    };
    if img.animation.is_none() {
        let root_frame = AnimationFrame {
            format: img.format,
            width: img.width,
            height: img.height,
            bytes: Arc::clone(&img.bytes),
            gap_ms: 0,
        };
        img.animation = Some(ImageAnimation {
            frames: vec![root_frame],
            current_frame: 0,
            state: AnimationState::Stopped,
            max_loops: 0,
            completed_loops: 0,
            next_advance_at: None,
        });
    }
    true
}

fn handle_kitty_animation_control(
    store: &mut GraphicsStore,
    params: &KittyParams,
    client_id: u32,
    placement_id: u32,
    quiet: u32,
) -> GraphicsActionResult {
    if client_id == 0 || !store.images.contains_key(&client_id) {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "ENOENT", quiet),
            ..Default::default()
        };
    }
    ensure_animation_initialized(store, client_id);

    let mut frame_changed: Option<(i32, u32, u32)> = None;
    let now = Instant::now();

    if let Some(img) = store.images.get_mut(&client_id) {
        if let Some(ref mut anim) = img.animation {
            // Update frame gap (z=) for target frame r= (1-based, defaults to frame 1)
            if let Some(gap) = params.z_index {
                let target_idx = params.rows.unwrap_or(1).max(1) as usize - 1;
                if target_idx < anim.frames.len() {
                    anim.frames[target_idx].gap_ms = gap;
                }
            }

            // Set loop count (v=): 0 = ignored, 1 = infinite, N > 1 = N - 1 extra loops (total N)
            if let Some(v) = params.height {
                if v == 1 {
                    anim.max_loops = 0;
                    anim.completed_loops = 0;
                } else if v > 1 {
                    anim.max_loops = v - 1;
                    anim.completed_loops = 0;
                }
            }

            // Immediately select current frame (c=, 1-based)
            if let Some(c) = params.cols {
                if c >= 1 {
                    let target_idx = (c as usize) - 1;
                    if target_idx < anim.frames.len() && target_idx != anim.current_frame {
                        anim.current_frame = target_idx;
                        let f = &anim.frames[target_idx];
                        img.format = f.format;
                        img.width = f.width;
                        img.height = f.height;
                        img.bytes = Arc::clone(&f.bytes);
                        frame_changed = Some((f.format, f.width, f.height));
                    }
                }
            }

            // Animation playback state (s=): 1 = stop, 2 = loading, 3 = running
            if let Some(state_code) = params.width {
                match state_code {
                    1 => {
                        anim.state = AnimationState::Stopped;
                        anim.next_advance_at = None;
                    }
                    2 => {
                        anim.state = AnimationState::Loading;
                        if anim.frames.len() > 1 {
                            let cur_gap = anim.frames[anim.current_frame].gap_ms;
                            let ms = effective_animation_gap_ms(cur_gap);
                            anim.next_advance_at = Some(now + Duration::from_millis(ms as u64));
                        } else {
                            anim.next_advance_at = None;
                        }
                    }
                    3 => {
                        anim.state = AnimationState::Running;
                        anim.completed_loops = 0;
                        if anim.frames.len() > 1 {
                            let cur_gap = anim.frames[anim.current_frame].gap_ms;
                            let ms = effective_animation_gap_ms(cur_gap);
                            anim.next_advance_at = Some(now + Duration::from_millis(ms as u64));
                        } else {
                            anim.next_advance_at = None;
                        }
                    }
                    _ => {}
                }
            } else if frame_changed.is_some()
                && matches!(anim.state, AnimationState::Running | AnimationState::Loading)
                && anim.frames.len() > 1
            {
                let cur_gap = anim.frames[anim.current_frame].gap_ms;
                let ms = effective_animation_gap_ms(cur_gap);
                anim.next_advance_at = Some(now + Duration::from_millis(ms as u64));
            }
        }
    }

    store.recompute_running_animations();
    let mutated = if let Some((fmt, w, h)) = frame_changed {
        let gen = store.bump_generation();
        let access = store.bump_access();
        if let Some(img) = store.images.get_mut(&client_id) {
            img.generation = gen;
            img.last_access = access;
        }
        store.sync_image_placements(client_id, gen, fmt, w, h);
        true
    } else {
        false
    };

    GraphicsActionResult {
        reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
        mutated,
        ..Default::default()
    }
}

fn handle_kitty_compose(
    store: &mut GraphicsStore,
    params: &KittyParams,
    client_id: u32,
    placement_id: u32,
    quiet: u32,
) -> GraphicsActionResult {
    if client_id == 0 || !store.images.contains_key(&client_id) {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "ENOENT", quiet),
            ..Default::default()
        };
    }
    ensure_animation_initialized(store, client_id);

    let src_frame_num = params.rows.unwrap_or(1);
    let dst_frame_num = params.cols.unwrap_or(1);
    if src_frame_num < 1 || dst_frame_num < 1 {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "invalid frame index", quiet),
            ..Default::default()
        };
    }
    let src_idx = (src_frame_num - 1) as usize;
    let dst_idx = (dst_frame_num - 1) as usize;

    let Some(img) = store.images.get_mut(&client_id) else {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "ENOENT", quiet),
            ..Default::default()
        };
    };
    let Some(ref mut anim) = img.animation else {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "ENOENT", quiet),
            ..Default::default()
        };
    };
    if src_idx >= anim.frames.len() || dst_idx >= anim.frames.len() {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "frame out of range", quiet),
            ..Default::default()
        };
    }
    let src_frame = anim.frames[src_idx].clone();
    let dst_frame = &mut anim.frames[dst_idx];
    if src_frame.format != IMAGE_FORMAT_RGBA8888 || dst_frame.format != IMAGE_FORMAT_RGBA8888 {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "cannot compose encoded frames", quiet),
            ..Default::default()
        };
    }

    let dst_w = dst_frame.width as usize;
    let dst_h = dst_frame.height as usize;
    let src_w = src_frame.width as usize;
    let src_h = src_frame.height as usize;
    let dst_x = params.src_x.unwrap_or(0).max(0) as usize;
    let dst_y = params.src_y.unwrap_or(0).max(0) as usize;
    let src_x = params.x_offset.unwrap_or(0).max(0) as usize;
    let src_y = params.y_offset.unwrap_or(0).max(0) as usize;
    let copy_w = params
        .src_w
        .filter(|&v| v > 0)
        .map(|v| v as usize)
        .unwrap_or(src_w);
    let copy_h = params
        .src_h
        .filter(|&v| v > 0)
        .map(|v| v as usize)
        .unwrap_or(src_h);
    let overwrite = params.no_cursor.unwrap_or(false);

    let mut dst_buf = (*dst_frame.bytes).clone();
    compose_rgba_rect(
        &mut RgbaSurfaceMut {
            pixels: &mut dst_buf,
            width: dst_w,
            height: dst_h,
        },
        &RgbaSurface {
            pixels: &src_frame.bytes,
            width: src_w,
            height: src_h,
        },
        ComposeRect {
            dst_x,
            dst_y,
            src_x,
            src_y,
            width: copy_w,
            height: copy_h,
            overwrite,
        },
    );
    let new_arc = Arc::new(dst_buf);
    dst_frame.bytes = Arc::clone(&new_arc);
    let is_active = anim.current_frame == dst_idx;
    if is_active {
        img.bytes = new_arc;
    }
    let fmt = img.format;
    let w = img.width;
    let h = img.height;

    let mutated = if is_active {
        let gen = store.bump_generation();
        let access = store.bump_access();
        if let Some(img) = store.images.get_mut(&client_id) {
            img.generation = gen;
            img.last_access = access;
        }
        store.sync_image_placements(client_id, gen, fmt, w, h);
        true
    } else {
        false
    };

    GraphicsActionResult {
        reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
        mutated,
        ..Default::default()
    }
}

struct DecodedFrame {
    format: i32,
    width: u32,
    height: u32,
    bytes: Vec<u8>,
}

fn handle_kitty_animation_frame(
    store: &mut GraphicsStore,
    params: &KittyParams,
    client_id: u32,
    placement_id: u32,
    quiet: u32,
    frame: DecodedFrame,
) -> GraphicsActionResult {
    let DecodedFrame {
        format: img_fmt,
        width: img_w,
        height: img_h,
        bytes: img_bytes,
    } = frame;
    if client_id == 0 || !store.images.contains_key(&client_id) {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "ENOENT", quiet),
            ..Default::default()
        };
    }

    let has_anim_keys = params.rows.is_some()
        || params.cols.is_some()
        || params.z_index.is_some()
        || params.src_x.is_some()
        || params.src_y.is_some()
        || params.x_offset.is_some()
        || params.bg_color_u32.is_some();

    let (root_w, root_h, has_existing_anim) = {
        let img = &store.images[&client_id];
        let (rw, rh) = match img.animation {
            Some(ref a) if !a.frames.is_empty() => (a.frames[0].width, a.frames[0].height),
            _ => (img.width, img.height),
        };
        (rw, rh, img.animation.is_some())
    };

    // Preserve legacy single-frame in-place update when a=f is sent without animation keys
    // onto an un-animated image with different dimensions.
    if !has_anim_keys && !has_existing_anim && (img_w != root_w || img_h != root_h) {
        let gen = store.store_image(client_id, img_fmt, img_w, img_h, img_bytes);
        if gen == 0 {
            return GraphicsActionResult {
                reply: format_kitty_reply(client_id, placement_id, false, "image too large", quiet),
                ..Default::default()
            };
        }
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
            mutated: true,
            ..Default::default()
        };
    }

    ensure_animation_initialized(store, client_id);

    let target_frame_opt = params.rows.filter(|&r| r >= 1).map(|r| (r - 1) as usize);
    let base_frame_opt = params.cols.filter(|&c| c >= 1).map(|c| (c - 1) as usize);
    let dst_x = params.src_x.unwrap_or(0).max(0) as usize;
    let dst_y = params.src_y.unwrap_or(0).max(0) as usize;
    let overwrite = params.x_offset.unwrap_or(0) == 1;
    let bg_rgba = params.bg_color_u32.unwrap_or(0);
    let gap_opt = params.z_index;

    let canvas_w = root_w.max(1) as usize;
    let canvas_h = root_h.max(1) as usize;

    // Build the final frame pixel buffer (compositing RGBA sub-rect onto base frame or bg color).
    let (final_fmt, final_w, final_h, final_bytes): (i32, u32, u32, Vec<u8>) =
        if img_fmt == IMAGE_FORMAT_RGBA8888 {
            let canvas_bytes = match canvas_w
                .checked_mul(canvas_h)
                .and_then(|px| px.checked_mul(4))
            {
                Some(b) if b <= MAX_IMAGE_BYTES => b,
                _ => {
                    return GraphicsActionResult {
                        reply: format_kitty_reply(
                            client_id,
                            placement_id,
                            false,
                            "frame exceeds memory limit",
                            quiet,
                        ),
                        ..Default::default()
                    };
                }
            };
            let full_direct_replace = base_frame_opt.is_none()
                && dst_x == 0
                && dst_y == 0
                && img_w as usize == canvas_w
                && img_h as usize == canvas_h
                && (overwrite || (target_frame_opt.is_none() && bg_rgba == 0));
            if full_direct_replace {
                (IMAGE_FORMAT_RGBA8888, root_w, root_h, img_bytes)
            } else {
                let mut canvas = if let Some(base_idx) = base_frame_opt {
                    let base_buf = store
                        .images
                        .get(&client_id)
                        .and_then(|img| img.animation.as_ref())
                        .and_then(|anim| anim.frames.get(base_idx))
                        .filter(|f| {
                            f.format == IMAGE_FORMAT_RGBA8888 && f.bytes.len() == canvas_bytes
                        })
                        .map(|f| (*f.bytes).clone());
                    base_buf.unwrap_or_else(|| vec![0u8; canvas_bytes])
                } else if let Some(edit_idx) = target_frame_opt {
                    // Editing an existing frame in place starts from that frame's existing pixels
                    let existing_buf = store
                        .images
                        .get(&client_id)
                        .and_then(|img| img.animation.as_ref())
                        .and_then(|anim| anim.frames.get(edit_idx))
                        .filter(|f| {
                            f.format == IMAGE_FORMAT_RGBA8888 && f.bytes.len() == canvas_bytes
                        })
                        .map(|f| (*f.bytes).clone());
                    existing_buf.unwrap_or_else(|| vec![0u8; canvas_bytes])
                } else if bg_rgba == 0 {
                    vec![0u8; canvas_bytes]
                } else {
                    let px = [
                        ((bg_rgba >> 24) & 0xFF) as u8,
                        ((bg_rgba >> 16) & 0xFF) as u8,
                        ((bg_rgba >> 8) & 0xFF) as u8,
                        (bg_rgba & 0xFF) as u8,
                    ];
                    let mut buf = Vec::with_capacity(canvas_bytes);
                    for _ in 0..(canvas_w * canvas_h) {
                        buf.extend_from_slice(&px);
                    }
                    buf
                };
                compose_rgba_rect(
                    &mut RgbaSurfaceMut {
                        pixels: &mut canvas,
                        width: canvas_w,
                        height: canvas_h,
                    },
                    &RgbaSurface {
                        pixels: &img_bytes,
                        width: img_w as usize,
                        height: img_h as usize,
                    },
                    ComposeRect {
                        dst_x,
                        dst_y,
                        src_x: 0,
                        src_y: 0,
                        width: img_w as usize,
                        height: img_h as usize,
                        overwrite,
                    },
                );
                (IMAGE_FORMAT_RGBA8888, root_w, root_h, canvas)
            }
        } else {
            (img_fmt, img_w, img_h, img_bytes)
        };

    let added_bytes = final_bytes.len();
    let frame_count = store
        .images
        .get(&client_id)
        .and_then(|img| img.animation.as_ref())
        .map_or(1, |a| a.frames.len());
    if let Some(edit_idx) = target_frame_opt {
        if edit_idx >= frame_count {
            return GraphicsActionResult {
                reply: format_kitty_reply(
                    client_id,
                    placement_id,
                    false,
                    "frame out of range",
                    quiet,
                ),
                ..Default::default()
            };
        }
    } else if frame_count >= MAX_ANIMATION_FRAMES {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "too many animation frames", quiet),
            ..Default::default()
        };
    }

    store.evict_for_space(added_bytes, Some(client_id));

    let mut active_frame_updated = false;
    let now = Instant::now();
    if let Some(img) = store.images.get_mut(&client_id) {
        if let Some(ref mut anim) = img.animation {
            let new_arc = Arc::new(final_bytes);
            if let Some(edit_idx) = target_frame_opt {
                if edit_idx < anim.frames.len() {
                    let old_len = anim.frames[edit_idx].bytes.len();
                    store.total_bytes = store
                        .total_bytes
                        .saturating_sub(old_len)
                        .saturating_add(added_bytes);
                    let keep_gap = gap_opt.unwrap_or(anim.frames[edit_idx].gap_ms);
                    anim.frames[edit_idx] = AnimationFrame {
                        format: final_fmt,
                        width: final_w,
                        height: final_h,
                        bytes: Arc::clone(&new_arc),
                        gap_ms: keep_gap,
                    };
                    if anim.current_frame == edit_idx {
                        img.format = final_fmt;
                        img.width = final_w;
                        img.height = final_h;
                        img.bytes = new_arc;
                        active_frame_updated = true;
                    }
                } else {
                    return GraphicsActionResult {
                        reply: format_kitty_reply(
                            client_id,
                            placement_id,
                            false,
                            "frame out of range",
                            quiet,
                        ),
                        ..Default::default()
                    };
                }
            } else {
                store.total_bytes = store.total_bytes.saturating_add(added_bytes);
                anim.frames.push(AnimationFrame {
                    format: final_fmt,
                    width: final_w,
                    height: final_h,
                    bytes: new_arc,
                    gap_ms: gap_opt.unwrap_or(0),
                });
                // If animation was in Loading or Running state waiting for additional frames, schedule advance.
                if matches!(anim.state, AnimationState::Loading | AnimationState::Running)
                    && anim.next_advance_at.is_none()
                    && anim.frames.len() > 1
                {
                    let cur_gap = anim.frames[anim.current_frame].gap_ms;
                    let ms = effective_animation_gap_ms(cur_gap);
                    anim.next_advance_at = Some(now + Duration::from_millis(ms as u64));
                }
            }
        }
    }

    store.recompute_running_animations();
    if active_frame_updated {
        let gen = store.bump_generation();
        let access = store.bump_access();
        if let Some(img) = store.images.get_mut(&client_id) {
            img.generation = gen;
            img.last_access = access;
        }
        store.sync_image_placements(client_id, gen, final_fmt, final_w, final_h);
    }

    GraphicsActionResult {
        reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
        mutated: active_frame_updated,
        ..Default::default()
    }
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
        matches!(cur_params.action, Some(b'd' | b'p' | b'q' | b'a' | b'c'))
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
            return handle_kitty_animation_control(store, &params, client_id, placement_id, quiet);
        }
        b'c' => {
            return handle_kitty_compose(store, &params, client_id, placement_id, quiet);
        }
        b'd' => {
            let d_mode = params.delete_mode.unwrap_or(b'a');
            let delete_unreferenced = d_mode.is_ascii_uppercase();
            let before_p = store.placements.len();
            let before_vp = store.virtual_placements.len();
            let before_i = store.images.len();
            let mut frames_deleted = false;
            match d_mode.to_ascii_lowercase() {
                b'a' => {
                    store.placements.retain(|p| p.is_alt_screen != env.is_alt_screen);
                    store.virtual_placements.clear();
                }
                b'i' => {
                    if client_id != 0 {
                        store.placements.retain(|p| {
                            !(p.image_id == client_id
                                && (placement_id == 0 || p.placement_id == placement_id))
                        });
                        store.virtual_placements.retain(|&(img_id, pid), _| {
                            !(img_id == client_id && (placement_id == 0 || pid == placement_id))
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
                    store.virtual_placements.retain(|_, vp| vp.z_index != z);
                }
                b'f' => {
                    // Delete animation frames (keep root frame 1 only) for specified image or all images
                    let target_ids: Vec<u32> = if client_id != 0 {
                        vec![client_id]
                    } else {
                        store
                            .images
                            .iter()
                            .filter_map(|(&id, img)| img.animation.as_ref().map(|_| id))
                            .collect()
                    };
                    let mut synced: Vec<(u32, i32, u32, u32)> = Vec::new();
                    for id in target_ids {
                        if let Some(img) = store.images.get_mut(&id) {
                            if let Some(anim) = img.animation.take() {
                                let old_total = anim.total_bytes();
                                let was_non_root = anim.current_frame != 0;
                                if let Some(root) = anim.frames.into_iter().next() {
                                    let root_len = root.bytes.len();
                                    let fmt = root.format;
                                    let w = root.width;
                                    let h = root.height;
                                    img.format = fmt;
                                    img.width = w;
                                    img.height = h;
                                    img.bytes = root.bytes;
                                    store.total_bytes = store
                                        .total_bytes
                                        .saturating_sub(old_total)
                                        .saturating_add(root_len);
                                    if was_non_root {
                                        synced.push((id, fmt, w, h));
                                    }
                                    frames_deleted = true;
                                }
                            }
                        }
                    }
                    for (id, fmt, w, h) in synced {
                        let gen = store.bump_generation();
                        let access = store.bump_access();
                        if let Some(img) = store.images.get_mut(&id) {
                            img.generation = gen;
                            img.last_access = access;
                        }
                        store.sync_image_placements(id, gen, fmt, w, h);
                    }
                    if frames_deleted {
                        store.recompute_running_animations();
                    }
                }
                _ => {}
            }
            if delete_unreferenced {
                if d_mode.eq_ignore_ascii_case(&b'i') {
                    if client_id != 0 && !store.is_image_referenced(client_id) {
                        store.remove_image_and_account(client_id);
                    }
                } else {
                    let referenced = store.referenced_image_ids();
                    let to_rm: Vec<u32> = store
                        .images
                        .keys()
                        .copied()
                        .filter(|id| !referenced.contains(id))
                        .collect();
                    for id in to_rm {
                        store.remove_image_and_account(id);
                    }
                }
            } else {
                store.trim_orphan_auto_images();
            }
            let mutated = frames_deleted
                || store.placements.len() != before_p
                || store.virtual_placements.len() != before_vp
                || store.images.len() != before_i;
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
            if params.unicode_placeholder.unwrap_or(false) {
                store.add_virtual_placement(VirtualPlacement {
                    image_id: client_id,
                    placement_id,
                    generation: img_gen,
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
                    flags: 0,
                });
                return GraphicsActionResult {
                    reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
                    advance_cursor: None,
                    mutated: true,
                };
            }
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

    if action == b'f' {
        return handle_kitty_animation_frame(
            store,
            &params,
            client_id,
            placement_id,
            quiet,
            DecodedFrame {
                format: img_fmt,
                width: img_w,
                height: img_h,
                bytes: img_bytes,
            },
        );
    }

    let image_id = if client_id != 0 {
        client_id
    } else {
        store.alloc_auto_id()
    };

    let had_placement = store.is_image_referenced(image_id);
    let gen = store.store_image(image_id, img_fmt, img_w, img_h, img_bytes);
    if gen == 0 {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, false, "image too large", quiet),
            ..Default::default()
        };
    }

    if action == b't' {
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
            mutated: had_placement,
            ..Default::default()
        };
    }

    // Default / "T": store + display at cursor (or create virtual placement when U=1)
    let (cols, rows, src_x, src_y, src_w, src_h) =
        compute_kitty_cell_span(&params, img_w, img_h, env);
    let x_offset = params.x_offset.unwrap_or(0);
    let y_offset = params.y_offset.unwrap_or(0);
    let z_index = params.z_index.unwrap_or(0);
    if params.unicode_placeholder.unwrap_or(false) {
        store.add_virtual_placement(VirtualPlacement {
            image_id,
            placement_id,
            generation: gen,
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
            flags: 0,
        });
        return GraphicsActionResult {
            reply: format_kitty_reply(client_id, placement_id, true, "", quiet),
            advance_cursor: None,
            mutated: true,
        };
    }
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
