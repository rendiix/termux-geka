use super::{
    GraphicsActionResult, GraphicsStore, ImagePlacement, PlacementEnv, IMAGE_FORMAT_RGBA8888,
    MAX_IMAGE_BYTES, MAX_IMAGE_DIM, PLACEMENT_FLAG_REPLACE_OCCLUDED,
};

const fn build_default_sixel_palette() -> [[u8; 4]; 1024] {
    let mut pal = [[0u8, 0u8, 0u8, 0xFF]; 1024];
    let vt340: [[u8; 3]; 16] = [
        [0, 0, 0],
        [51, 51, 204],
        [204, 33, 33],
        [51, 204, 51],
        [204, 51, 204],
        [51, 204, 204],
        [204, 204, 51],
        [135, 135, 135],
        [66, 66, 66],
        [84, 84, 255],
        [255, 66, 66],
        [84, 255, 84],
        [255, 84, 255],
        [84, 255, 255],
        [255, 255, 84],
        [204, 204, 204],
    ];
    let mut i = 0usize;
    while i < 16 {
        let rgb = vt340[i];
        pal[i] = [rgb[0], rgb[1], rgb[2], 0xFF];
        i += 1;
    }
    pal
}

const DEFAULT_SIXEL_PALETTE: [[u8; 4]; 1024] = build_default_sixel_palette();

fn sixel_hls_to_rgb(h: u32, l: u32, s: u32) -> [u8; 3] {
    let l = (l.min(100) as f64) / 100.0;
    let s = (s.min(100) as f64) / 100.0;
    if s == 0.0 {
        let v = (l * 255.0).round() as u8;
        return [v, v, v];
    }
    // VT340 HLS: H=0 is Blue (240 deg standard), 120 is Red (0 deg), 240 is Green (120 deg)
    let hue = ((h + 240) % 360) as f64 / 360.0;
    let q = if l < 0.5 {
        l * (1.0 + s)
    } else {
        l + s - l * s
    };
    let p = 2.0 * l - q;
    let hue_to_rgb = |t: f64| -> f64 {
        let t = t.rem_euclid(1.0);
        if t < 1.0 / 6.0 {
            p + (q - p) * 6.0 * t
        } else if t < 0.5 {
            q
        } else if t < 2.0 / 3.0 {
            p + (q - p) * (2.0 / 3.0 - t) * 6.0
        } else {
            p
        }
    };
    let r = (hue_to_rgb(hue + 1.0 / 3.0) * 255.0).round().clamp(0.0, 255.0) as u8;
    let g = (hue_to_rgb(hue) * 255.0).round().clamp(0.0, 255.0) as u8;
    let b = (hue_to_rgb(hue - 1.0 / 3.0) * 255.0).round().clamp(0.0, 255.0) as u8;
    [r, g, b]
}

fn parse_num(bytes: &[u8], idx: &mut usize) -> u32 {
    let mut val = 0u32;
    while *idx < bytes.len() && bytes[*idx].is_ascii_digit() {
        val = val.saturating_mul(10).saturating_add((bytes[*idx] - b'0') as u32);
        *idx += 1;
    }
    val
}

#[inline]
fn skip_num_and_opt_semi(bytes: &[u8], idx: &mut usize) {
    while *idx < bytes.len() && bytes[*idx].is_ascii_digit() {
        *idx += 1;
    }
    if *idx < bytes.len() && bytes[*idx] == b';' {
        *idx += 1;
    }
}

fn prescan_sixel_bounds(data: &[u8], transparent_bg: bool) -> Option<(usize, usize)> {
    let max_dim = MAX_IMAGE_DIM as usize;
    let mut x = 0usize;
    let mut y = 0usize;
    let mut max_x = 0usize;
    let mut max_y = 0usize;
    let mut raster_w = 0usize;
    let mut raster_h = 0usize;
    let mut i = 0usize;

    while i < data.len() {
        let b = data[i];
        match b {
            b'$' => {
                x = 0;
                i += 1;
            }
            b'-' => {
                x = 0;
                y = y.saturating_add(6);
                i += 1;
            }
            b'"' => {
                i += 1;
                skip_num_and_opt_semi(data, &mut i);
                skip_num_and_opt_semi(data, &mut i);
                let ph = parse_num(data, &mut i) as usize;
                if i < data.len() && data[i] == b';' {
                    i += 1;
                }
                let pv = parse_num(data, &mut i) as usize;
                if ph > 0 && pv > 0 {
                    let rw = ph.min(max_dim);
                    let rh = pv.min(max_dim);
                    raster_w = raster_w.max(rw);
                    raster_h = raster_h.max(rh);
                    max_x = max_x.max(rw);
                    max_y = max_y.max(rh);
                }
            }
            b'#' => {
                i += 1;
                let _ = parse_num(data, &mut i);
                if i < data.len() && data[i] == b';' {
                    i += 1;
                    skip_num_and_opt_semi(data, &mut i);
                    skip_num_and_opt_semi(data, &mut i);
                    skip_num_and_opt_semi(data, &mut i);
                    let _ = parse_num(data, &mut i);
                }
            }
            b'!' => {
                i += 1;
                let repeat = (parse_num(data, &mut i) as usize).clamp(1, max_dim);
                if i < data.len() && (0x3F..=0x7E).contains(&data[i]) {
                    let bits = data[i] - 0x3F;
                    i += 1;
                    if x < max_dim && y < max_dim {
                        let span = repeat.min(max_dim.saturating_sub(x));
                        if bits != 0 || !transparent_bg {
                            max_x = max_x.max(x + span);
                            if bits != 0 {
                                let top_bit = 7 - (bits & 0x3F).leading_zeros() as usize;
                                max_y = max_y.max((y + top_bit + 1).min(max_dim));
                            } else {
                                max_y = max_y.max((y + 6).min(max_dim));
                            }
                        }
                        x = x.saturating_add(span);
                    }
                }
            }
            0x3F..=0x7E => {
                let bits = b - 0x3F;
                i += 1;
                if x < max_dim && y < max_dim {
                    if bits != 0 || !transparent_bg {
                        max_x = max_x.max(x + 1);
                        if bits != 0 {
                            let top_bit = 7 - (bits & 0x3F).leading_zeros() as usize;
                            max_y = max_y.max((y + top_bit + 1).min(max_dim));
                        } else {
                            max_y = max_y.max((y + 6).min(max_dim));
                        }
                    }
                    x = x.saturating_add(1);
                }
            }
            _ => {
                i += 1;
            }
        }
    }

    let final_w = if raster_w > 0 { raster_w.max(max_x) } else { max_x };
    let final_h = if raster_h > 0 { raster_h.max(max_y) } else { max_y };
    if final_w == 0 || final_h == 0 {
        return None;
    }
    if final_w.saturating_mul(final_h).saturating_mul(4) > MAX_IMAGE_BYTES {
        return None;
    }
    Some((final_w, final_h))
}

pub fn decode_sixel(params: &[u8], data: &[u8]) -> Option<(u32, u32, Vec<u8>)> {
    let p_str = std::str::from_utf8(params).unwrap_or("");
    let mut p_iter = p_str.split(';');
    let _p1 = p_iter.next();
    let p2 = p_iter.next().and_then(|s| s.parse::<u32>().ok()).unwrap_or(0);
    let transparent_bg = p2 == 1;

    let (target_w, target_h) = prescan_sixel_bounds(data, transparent_bg)?;

    let mut palette = DEFAULT_SIXEL_PALETTE;
    let mut color_idx: usize = 0;

    let mut raster_w = 0usize;
    let mut raster_h = 0usize;
    let mut width = 0usize;
    let mut height = 0usize;
    let mut max_x = 0usize;
    let mut max_y = 0usize;
    let mut pixels: Vec<u8> = Vec::new();

    let mut bg_color = if transparent_bg {
        [0u8, 0u8, 0u8, 0u8]
    } else {
        palette[0]
    };

    let ensure_size = |pixels: &mut Vec<u8>,
                       cur_w: &mut usize,
                       cur_h: &mut usize,
                       need_w: usize,
                       need_h: usize,
                       exact: bool,
                       fill: [u8; 4]|
     -> bool {
        let clamped_w = need_w.min(MAX_IMAGE_DIM as usize);
        let clamped_h = need_h.min(MAX_IMAGE_DIM as usize);
        if clamped_w <= *cur_w && clamped_h <= *cur_h {
            return true;
        }
        if pixels.is_empty() && clamped_w <= target_w && clamped_h <= target_h {
            let total = target_w * target_h * 4;
            pixels.resize(total, 0);
            if fill != [0, 0, 0, 0] {
                let (chunks, _) = pixels.as_chunks_mut::<4>();
                for px in chunks {
                    px.copy_from_slice(&fill);
                }
            }
            *cur_w = target_w;
            *cur_h = target_h;
            return true;
        }
        let exact_w = (*cur_w).max(clamped_w);
        let exact_h = (*cur_h).max(clamped_h);
        let (mut next_w, mut next_h) = if exact {
            (exact_w, exact_h)
        } else {
            let gw = if clamped_w > *cur_w {
                clamped_w.max((*cur_w).saturating_mul(2)).max(64).min(MAX_IMAGE_DIM as usize)
            } else {
                *cur_w
            };
            let gh = if clamped_h > *cur_h {
                clamped_h.max((*cur_h).saturating_mul(2)).max(64).min(MAX_IMAGE_DIM as usize)
            } else {
                *cur_h
            };
            (gw, gh)
        };
        let mut total = next_w.saturating_mul(next_h).saturating_mul(4);
        if total > MAX_IMAGE_BYTES {
            next_w = exact_w;
            next_h = exact_h;
            total = next_w.saturating_mul(next_h).saturating_mul(4);
            if total > MAX_IMAGE_BYTES {
                return false;
            }
        }
        if next_w == *cur_w {
            let old_len = pixels.len();
            pixels.resize(total, 0);
            if fill != [0, 0, 0, 0] {
                let (chunks, _) = pixels[old_len..].as_chunks_mut::<4>();
                for px in chunks {
                    px.copy_from_slice(&fill);
                }
            }
        } else {
            let mut next = vec![0u8; total];
            if fill != [0, 0, 0, 0] {
                let (chunks, _) = next.as_chunks_mut::<4>();
                for px in chunks {
                    px.copy_from_slice(&fill);
                }
            }
            for row in 0..*cur_h {
                let src_start = row * (*cur_w) * 4;
                let dst_start = row * next_w * 4;
                let copy_len = (*cur_w).min(next_w) * 4;
                next[dst_start..dst_start + copy_len]
                    .copy_from_slice(&pixels[src_start..src_start + copy_len]);
            }
            *pixels = next;
        }
        *cur_w = next_w;
        *cur_h = next_h;
        true
    };

    let mut x = 0usize;
    let mut y = 0usize;
    let mut i = 0usize;

    while i < data.len() {
        let b = data[i];
        match b {
            b'$' => {
                x = 0;
                i += 1;
            }
            b'-' => {
                x = 0;
                y = y.saturating_add(6);
                i += 1;
            }
            b'"' => {
                i += 1;
                let _pan = parse_num(data, &mut i);
                if i < data.len() && data[i] == b';' {
                    i += 1;
                }
                let _pad = parse_num(data, &mut i);
                if i < data.len() && data[i] == b';' {
                    i += 1;
                }
                let ph = parse_num(data, &mut i) as usize;
                if i < data.len() && data[i] == b';' {
                    i += 1;
                }
                let pv = parse_num(data, &mut i) as usize;
                if ph > 0 && pv > 0 {
                    let rw = ph.min(MAX_IMAGE_DIM as usize);
                    let rh = pv.min(MAX_IMAGE_DIM as usize);
                    raster_w = rw;
                    raster_h = rh;
                    if !ensure_size(&mut pixels, &mut width, &mut height, rw, rh, true, bg_color) {
                        return None;
                    }
                    max_x = max_x.max(rw);
                    max_y = max_y.max(rh);
                }
            }
            b'#' => {
                i += 1;
                let reg = (parse_num(data, &mut i) as usize) % palette.len();
                if i < data.len() && data[i] == b';' {
                    i += 1;
                    let cspace = parse_num(data, &mut i);
                    if i < data.len() && data[i] == b';' {
                        i += 1;
                    }
                    let c1 = parse_num(data, &mut i);
                    if i < data.len() && data[i] == b';' {
                        i += 1;
                    }
                    let c2 = parse_num(data, &mut i);
                    if i < data.len() && data[i] == b';' {
                        i += 1;
                    }
                    let c3 = parse_num(data, &mut i);
                    let rgb = if cspace == 2 {
                        [
                            ((c1.min(100) * 255 + 50) / 100) as u8,
                            ((c2.min(100) * 255 + 50) / 100) as u8,
                            ((c3.min(100) * 255 + 50) / 100) as u8,
                        ]
                    } else if cspace == 1 {
                        sixel_hls_to_rgb(c1, c2, c3)
                    } else {
                        [0, 0, 0]
                    };
                    palette[reg] = [rgb[0], rgb[1], rgb[2], 0xFF];
                    if reg == 0 && !transparent_bg {
                        bg_color = palette[0];
                    }
                }
                color_idx = reg;
            }
            b'!' => {
                i += 1;
                let repeat = (parse_num(data, &mut i) as usize)
                    .clamp(1, MAX_IMAGE_DIM as usize);
                if i < data.len() && (0x3F..=0x7E).contains(&data[i]) {
                    let bits = data[i] - 0x3F;
                    i += 1;
                    if x < MAX_IMAGE_DIM as usize && y < MAX_IMAGE_DIM as usize {
                        let span = repeat.min((MAX_IMAGE_DIM as usize).saturating_sub(x));
                        let need_w = x + span;
                        let need_h = (y + 6).min(MAX_IMAGE_DIM as usize);
                        if bits != 0 || !transparent_bg {
                            if !ensure_size(&mut pixels, &mut width, &mut height, need_w, need_h, false, bg_color) {
                                return None;
                            }
                            if bits != 0 {
                                let rgba = palette[color_idx];
                                let row_stride = width * 4;
                                let mut row_base = (y * width + x) * 4;
                                let span_bytes = span * 4;
                                for bit in 0..6 {
                                    if (bits & (1 << bit)) != 0 {
                                        let py = y + bit;
                                        if py < height {
                                            for dst in pixels[row_base..row_base + span_bytes].as_chunks_mut::<4>().0 {
                                                *dst = rgba;
                                            }
                                            max_y = max_y.max(py + 1);
                                        }
                                    }
                                    row_base += row_stride;
                                }
                            } else {
                                max_y = max_y.max(need_h);
                            }
                            max_x = max_x.max(need_w);
                        }
                        x = x.saturating_add(span);
                    }
                }
            }
            0x3F..=0x7E => {
                let bits = b - 0x3F;
                i += 1;
                if x < MAX_IMAGE_DIM as usize && y < MAX_IMAGE_DIM as usize {
                    if bits != 0 || !transparent_bg {
                        let need_w = x + 1;
                        let need_h = (y + 6).min(MAX_IMAGE_DIM as usize);
                        if !ensure_size(&mut pixels, &mut width, &mut height, need_w, need_h, false, bg_color) {
                            return None;
                        }
                        if bits != 0 {
                            let rgba = palette[color_idx];
                            let row_stride = width * 4;
                            let mut off = (y * width + x) * 4;
                            for bit in 0..6 {
                                if (bits & (1 << bit)) != 0 {
                                    let py = y + bit;
                                    if py < height {
                                        pixels[off..off + 4].copy_from_slice(&rgba);
                                        max_y = max_y.max(py + 1);
                                    }
                                }
                                off += row_stride;
                            }
                        } else {
                            max_y = max_y.max(need_h);
                        }
                        max_x = max_x.max(need_w);
                    }
                    x = x.saturating_add(1);
                }
            }
            _ => {
                i += 1;
            }
        }
    }

    let final_w = if raster_w > 0 { raster_w.max(max_x) } else { max_x };
    let final_h = if raster_h > 0 { raster_h.max(max_y) } else { max_y };
    if final_w == 0 || final_h == 0 || pixels.is_empty() {
        return None;
    }

    let out_w = final_w.min(width);
    let out_h = final_h.min(height);
    if out_w == width {
        pixels.truncate(out_w * out_h * 4);
        Some((out_w as u32, out_h as u32, pixels))
    } else {
        let mut tight = vec![0u8; out_w * out_h * 4];
        for r in 0..out_h {
            let src_s = r * width * 4;
            let dst_s = r * out_w * 4;
            tight[dst_s..dst_s + out_w * 4].copy_from_slice(&pixels[src_s..src_s + out_w * 4]);
        }
        Some((out_w as u32, out_h as u32, tight))
    }
}

pub fn handle_sixel_dcs(
    store: &mut GraphicsStore,
    params: &[u8],
    data: &[u8],
    env: PlacementEnv,
) -> GraphicsActionResult {
    let Some((w, h, rgba)) = decode_sixel(params, data) else {
        return GraphicsActionResult::default();
    };
    let cw = env.cell_w.max(1);
    let ch = env.cell_h.max(1);
    let cols = ((w as i32 + cw - 1) / cw).clamp(1, env.screen_cols.max(1) * 4);
    let rows = ((h as i32 + ch - 1) / ch).clamp(1, 1024);

    let id = store.alloc_auto_id();
    let gen = store.store_image(id, IMAGE_FORMAT_RGBA8888, w, h, rgba);
    if gen == 0 {
        return GraphicsActionResult::default();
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
        pixel_w: w as i32,
        pixel_h: h as i32,
        flags: PLACEMENT_FLAG_REPLACE_OCCLUDED,
    });
    GraphicsActionResult {
        reply: None,
        advance_cursor: Some((env.cursor_col, cols, rows, true)),
        mutated: true,
    }
}
