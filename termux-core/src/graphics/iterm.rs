use super::{
    decode_base64_flex, GraphicsActionResult, GraphicsStore, ImagePlacement, PlacementEnv,
    IMAGE_FORMAT_ENCODED, MAX_IMAGE_BYTES, MAX_IMAGE_DIM, MAX_SEQUENCE_BYTES,
    PLACEMENT_FLAG_PRESERVE_ASPECT, PLACEMENT_FLAG_REPLACE_OCCLUDED,
};

#[derive(Debug, Clone, Default)]
pub(super) struct ITermMultipart {
    args: String,
    payload: Vec<u8>,
}

pub fn sniff_image_dimensions(bytes: &[u8]) -> Option<(u32, u32)> {
    // PNG
    if bytes.len() >= 24 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" && &bytes[12..16] == b"IHDR" {
        let w = u32::from_be_bytes([bytes[16], bytes[17], bytes[18], bytes[19]]);
        let h = u32::from_be_bytes([bytes[20], bytes[21], bytes[22], bytes[23]]);
        if w > 0 && h > 0 {
            return Some((w, h));
        }
    }
    // GIF
    if bytes.len() >= 10 && (&bytes[0..6] == b"GIF87a" || &bytes[0..6] == b"GIF89a") {
        let w = u16::from_le_bytes([bytes[6], bytes[7]]) as u32;
        let h = u16::from_le_bytes([bytes[8], bytes[9]]) as u32;
        if w > 0 && h > 0 {
            return Some((w, h));
        }
    }
    // BMP
    if bytes.len() >= 26 && &bytes[0..2] == b"BM" {
        let dib_size = u32::from_le_bytes([bytes[14], bytes[15], bytes[16], bytes[17]]);
        if dib_size >= 12 {
            let w = i32::from_le_bytes([bytes[18], bytes[19], bytes[20], bytes[21]]).unsigned_abs();
            let h = i32::from_le_bytes([bytes[22], bytes[23], bytes[24], bytes[25]]).unsigned_abs();
            if w > 0 && h > 0 {
                return Some((w, h));
            }
        }
    }
    // WebP
    if bytes.len() >= 30 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        match &bytes[12..16] {
            b"VP8X" if bytes.len() >= 30 => {
                let w = 1 + (bytes[24] as u32 | ((bytes[25] as u32) << 8) | ((bytes[26] as u32) << 16));
                let h = 1 + (bytes[27] as u32 | ((bytes[28] as u32) << 8) | ((bytes[29] as u32) << 16));
                return Some((w, h));
            }
            b"VP8L" if bytes.len() >= 25 => {
                let b0 = bytes[21] as u32;
                let b1 = bytes[22] as u32;
                let b2 = bytes[23] as u32;
                let b3 = bytes[24] as u32;
                let packed = b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
                let w = (packed & 0x3FFF) + 1;
                let h = ((packed >> 14) & 0x3FFF) + 1;
                return Some((w, h));
            }
            b"VP8 " if bytes.len() >= 30 && bytes[23] == 0x9D && bytes[24] == 0x01 && bytes[25] == 0x2A => {
                let w = (u16::from_le_bytes([bytes[26], bytes[27]]) & 0x3FFF) as u32;
                let h = (u16::from_le_bytes([bytes[28], bytes[29]]) & 0x3FFF) as u32;
                if w > 0 && h > 0 {
                    return Some((w, h));
                }
            }
            _ => {}
        }
    }
    // JPEG SOF markers
    if bytes.len() >= 4 && bytes[0] == 0xFF && bytes[1] == 0xD8 {
        let mut idx = 2usize;
        while idx + 4 < bytes.len() {
            if bytes[idx] != 0xFF {
                idx += 1;
                continue;
            }
            while idx < bytes.len() && bytes[idx] == 0xFF {
                idx += 1;
            }
            if idx >= bytes.len() {
                break;
            }
            let marker = bytes[idx];
            idx += 1;
            if marker == 0xD8
                || marker == 0xD9
                || marker == 0x00
                || marker == 0x01
                || (0xD0..=0xD7).contains(&marker)
            {
                continue;
            }
            if idx + 2 > bytes.len() {
                break;
            }
            let seg_len = u16::from_be_bytes([bytes[idx], bytes[idx + 1]]) as usize;
            if seg_len < 2 || idx + seg_len > bytes.len() {
                break;
            }
            let is_sof = matches!(
                marker,
                0xC0 | 0xC1 | 0xC2 | 0xC3 | 0xC5 | 0xC6 | 0xC7 | 0xC9 | 0xCA | 0xCB | 0xCD | 0xCE | 0xCF
            );
            if is_sof && seg_len >= 7 {
                let h = u16::from_be_bytes([bytes[idx + 3], bytes[idx + 4]]) as u32;
                let w = u16::from_be_bytes([bytes[idx + 5], bytes[idx + 6]]) as u32;
                if w > 0 && h > 0 {
                    return Some((w, h));
                }
            }
            idx += seg_len;
        }
    }
    None
}

fn parse_iterm_dim_px(spec: Option<&str>, cell_px: i32, screen_cells: i32) -> Option<f64> {
    let s = spec?.trim();
    if s.is_empty() || s.eq_ignore_ascii_case("auto") {
        return None;
    }
    if let Some(num) = s.strip_suffix("px") {
        num.trim().parse::<f64>().ok().filter(|v| *v > 0.0)
    } else if let Some(num) = s.strip_suffix('%') {
        num.trim()
            .parse::<f64>()
            .ok()
            .filter(|v| *v > 0.0)
            .map(|pct| (pct / 100.0) * (screen_cells.max(1) as f64) * (cell_px.max(1) as f64))
    } else {
        s.parse::<f64>()
            .ok()
            .filter(|v| *v > 0.0)
            .map(|cells| cells * (cell_px.max(1) as f64))
    }
}

fn finish_iterm_file(
    store: &mut GraphicsStore,
    args_str: &str,
    b64_payload: &[u8],
    env: PlacementEnv,
) -> GraphicsActionResult {
    let mut inline = false;
    let mut preserve_aspect = true;
    let mut width_spec: Option<&str> = None;
    let mut height_spec: Option<&str> = None;

    for kv in args_str.split(';') {
        if let Some((k, v)) = kv.split_once('=') {
            match k.trim() {
                "inline" => inline = v.trim() == "1",
                "preserveAspectRatio" => preserve_aspect = v.trim() != "0",
                "width" => width_spec = Some(v.trim()),
                "height" => height_spec = Some(v.trim()),
                _ => {}
            }
        }
    }
    if !inline {
        return GraphicsActionResult::default();
    }
    let Ok(bytes) = decode_base64_flex(b64_payload) else {
        return GraphicsActionResult::default();
    };
    if bytes.is_empty() || bytes.len() > MAX_IMAGE_BYTES {
        return GraphicsActionResult::default();
    }
    let Some((img_w, img_h)) = sniff_image_dimensions(&bytes) else {
        return GraphicsActionResult::default();
    };
    if img_w == 0
        || img_h == 0
        || img_w > MAX_IMAGE_DIM
        || img_h > MAX_IMAGE_DIM
        || (img_w as u64)
            .saturating_mul(img_h as u64)
            .saturating_mul(4)
            > MAX_IMAGE_BYTES as u64
    {
        return GraphicsActionResult::default();
    }
    let cw = env.cell_w.max(1);
    let ch = env.cell_h.max(1);

    let req_w_px = parse_iterm_dim_px(width_spec, cw, env.screen_cols);
    let req_h_px = parse_iterm_dim_px(height_spec, ch, env.screen_rows);

    let (target_w_px, target_h_px) = match (req_w_px, req_h_px) {
        (Some(w), Some(h)) => (w, h),
        (Some(w), None) => (w, w * (img_h as f64) / (img_w.max(1) as f64)),
        (None, Some(h)) => (h * (img_w as f64) / (img_h.max(1) as f64), h),
        (None, None) => (img_w as f64, img_h as f64),
    };

    let cols = (target_w_px / (cw as f64)).ceil().max(1.0) as i32;
    let rows = (target_h_px / (ch as f64)).ceil().max(1.0) as i32;
    let cols = cols.clamp(1, env.screen_cols.max(1) * 4);
    let rows = rows.clamp(1, 1024);

    let id = store.alloc_auto_id();
    let gen = store.store_image(id, IMAGE_FORMAT_ENCODED, img_w, img_h, bytes);
    if gen == 0 {
        return GraphicsActionResult::default();
    }
    let mut flags = PLACEMENT_FLAG_REPLACE_OCCLUDED;
    if preserve_aspect {
        flags |= PLACEMENT_FLAG_PRESERVE_ASPECT;
    }
    store.add_placement(ImagePlacement {
        image_id: id,
        placement_id: 0,
        generation: gen,
        is_alt_screen: env.is_alt_screen,
        abs_row: env.cursor_abs_row,
        col: env.cursor_col,
        cols,
        rows,
        x_offset: 0,
        y_offset: 0,
        src_x: 0,
        src_y: 0,
        src_w: 0,
        src_h: 0,
        z_index: 0,
        pixel_w: img_w as i32,
        pixel_h: img_h as i32,
        flags,
    });
    GraphicsActionResult {
        reply: None,
        advance_cursor: Some((env.cursor_col, cols, rows, true)),
        mutated: true,
    }
}

pub fn handle_iterm_osc(
    store: &mut GraphicsStore,
    raw_osc: &[u8],
    env: PlacementEnv,
) -> GraphicsActionResult {
    // raw_osc starts after "1337;"
    if let Some(rest) = raw_osc.strip_prefix(b"File=") {
        store.iterm_multipart = None;
        if let Some(colon) = rest.iter().position(|&b| b == b':') {
            let args = std::str::from_utf8(&rest[..colon]).unwrap_or("");
            let payload = &rest[colon + 1..];
            return finish_iterm_file(store, args, payload, env);
        }
        return GraphicsActionResult::default();
    }
    if let Some(rest) = raw_osc.strip_prefix(b"MultipartFile=") {
        let args = std::str::from_utf8(rest).unwrap_or("").to_string();
        let size_hint = args
            .split(';')
            .find_map(|kv| {
                let (k, v) = kv.split_once('=')?;
                if k.trim() == "size" {
                    v.trim().parse::<usize>().ok()
                } else {
                    None
                }
            })
            .map(|sz| ((sz.saturating_add(2) / 3) * 4).min(MAX_SEQUENCE_BYTES))
            .unwrap_or(0);
        store.iterm_multipart = Some(ITermMultipart {
            args,
            payload: Vec::with_capacity(size_hint),
        });
        return GraphicsActionResult::default();
    }
    if let Some(rest) = raw_osc.strip_prefix(b"FilePart=") {
        if let Some(mp) = store.iterm_multipart.as_mut() {
            if mp.payload.len().saturating_add(rest.len()) <= MAX_SEQUENCE_BYTES {
                mp.payload.extend_from_slice(rest);
            } else {
                store.iterm_multipart = None;
            }
        }
        return GraphicsActionResult::default();
    }
    if raw_osc == b"FileEnd" {
        if let Some(mp) = store.iterm_multipart.take() {
            return finish_iterm_file(store, &mp.args, &mp.payload, env);
        }
    }
    GraphicsActionResult::default()
}
