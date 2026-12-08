use std::fs;
use std::path::Path;

use parking_lot::Mutex;
use ttf_parser::Face;

const CONSTRAINT_CACHE_SETS: usize = 1024;
const CONSTRAINT_CACHE_MASK: usize = CONSTRAINT_CACHE_SETS - 1;

#[derive(Debug, Clone, Copy)]
pub struct FontProfile {
    pub is_monospace: bool,
    pub nerd_variant: u8, // 0 = None, 1 = Mono (NFM), 2 = NonMono (NF)
    pub units_per_em: u16,
    pub ref_cell_width: u16,
    pub ascender: i16,
    pub descender: i16,
    pub cap_height: i16,
}

struct OwnedFace {
    // Drop order invariant: `face` MUST be declared before `_bytes` so `face` drops first.
    face: Face<'static>,
    _bytes: Box<[u8]>,
}

impl OwnedFace {
    fn parse(bytes: Vec<u8>) -> Option<Self> {
        let boxed = bytes.into_boxed_slice();
        let ptr = boxed.as_ptr();
        let len = boxed.len();
        // SAFETY: `boxed` lives at a stable heap address for the lifetime of `Self` and drops after `face`.
        let static_slice: &'static [u8] = unsafe { std::slice::from_raw_parts(ptr, len) };
        let face = Face::parse(static_slice, 0).ok()?;
        Some(Self {
            face,
            _bytes: boxed,
        })
    }

    #[inline]
    fn as_face(&self) -> &Face<'_> {
        &self.face
    }
}

#[derive(Clone, Copy, Default)]
struct ConstraintSlot {
    key: u64, // 0 = empty sentinel; valid keys set bit 40 so key != 0
    has_value: bool,
    value: [f32; 8],
}

#[derive(Clone, Copy, Default)]
struct ConstraintSet {
    slots: [ConstraintSlot; 2],
    lru_victim: u8,
}

struct ActiveFont {
    signature: u64,
    owned_face: OwnedFace,
    profile: FontProfile,
    ascii_scale: [f32; 95],
    ascii_dx_cells: [f32; 95],
    constraint_cache: Box<[ConstraintSet]>,
}

static ACTIVE_FONT: Mutex<Option<ActiveFont>> = Mutex::new(None);

#[inline]
pub fn is_seam_or_box(cp: u32) -> bool {
    (0x2500..=0x259F).contains(&cp)
        || (0x2800..=0x28FF).contains(&cp)
        || (0xE0B0..=0xE0CE).contains(&cp)
        || cp == 0xE0D2
        || cp == 0xE0D4
        || cp == 0xE0D6
        || cp == 0xE0D7
        || (0xEE00..=0xEE05).contains(&cp)
}

#[inline]
pub fn is_icon_or_symbol(cp: u32) -> bool {
    if is_seam_or_box(cp) {
        return false;
    }
    (0xE000..=0xF8FF).contains(&cp)
        || (0xF0000..=0x10FFFF).contains(&cp)
        || (0x2300..=0x2BFF).contains(&cp)
        || (0x1F000..=0x1FAFF).contains(&cp)
}

fn compute_profile_and_ascii(face: &Face<'_>) -> (FontProfile, [f32; 95], [f32; 95]) {
    let raw_upem = face.units_per_em();
    let units_per_em = if raw_upem == 0 { 1000 } else { raw_upem };
    let ascender = face.ascender();
    let descender = face.descender();

    let cap_height = face
        .capital_height()
        .filter(|&h| h > 0)
        .or_else(|| {
            face.glyph_index('H')
                .and_then(|gid| face.glyph_bounding_box(gid))
                .map(|b| b.y_max)
                .filter(|&h| h > 0)
        })
        .or_else(|| {
            face.glyph_index('X')
                .and_then(|gid| face.glyph_bounding_box(gid))
                .map(|b| b.y_max)
                .filter(|&h| h > 0)
        })
        .unwrap_or_else(|| ((ascender as f32) * 0.72).round() as i16);

    let mut min_adv = u16::MAX;
    let mut max_adv = 0u16;
    let mut count = 0u32;
    for b in 33u8..=126u8 {
        if let Some(gid) = face.glyph_index(b as char) {
            if let Some(adv) = face.glyph_hor_advance(gid) {
                if adv > 0 {
                    min_adv = min_adv.min(adv);
                    max_adv = max_adv.max(adv);
                    count += 1;
                }
            }
        }
    }

    let is_monospace =
        face.is_monospaced() || (count > 0 && min_adv > 0 && max_adv.saturating_sub(min_adv) <= 2);

    let adv_x = face
        .glyph_index('X')
        .and_then(|gid| face.glyph_hor_advance(gid))
        .unwrap_or(0);
    let adv_zero = face
        .glyph_index('0')
        .and_then(|gid| face.glyph_hor_advance(gid))
        .unwrap_or(0);

    let ref_cell_width = if is_monospace {
        if adv_x > 0 {
            adv_x
        } else if count > 0 && min_adv > 0 {
            min_adv
        } else {
            ((units_per_em as f32) * 0.60).round() as u16
        }
    } else {
        let best = adv_x.max(adv_zero);
        if best > 0 {
            best
        } else {
            ((units_per_em as f32) * 0.60).round() as u16
        }
    }
    .max(1);

    let sample_nerd: [u32; 6] = [0xF015, 0xF07B, 0xF120, 0xE702, 0xE5FF, 0xF024B];
    let mut mapped_nerd = 0u32;
    let mut has_wide_nerd = false;
    let wide_threshold = (ref_cell_width as i32 * 105) / 100;
    for &cp in &sample_nerd {
        if let Some(ch) = char::from_u32(cp) {
            if let Some(gid) = face.glyph_index(ch) {
                mapped_nerd += 1;
                if let Some(bbox) = face.glyph_bounding_box(gid) {
                    let ink_w = bbox.x_max as i32 - bbox.x_min as i32;
                    if bbox.x_max as i32 > wide_threshold || ink_w > wide_threshold {
                        has_wide_nerd = true;
                    }
                }
            }
        }
    }
    let nerd_variant = if has_wide_nerd {
        2
    } else if mapped_nerd > 0 {
        1
    } else {
        0
    };

    let profile = FontProfile {
        is_monospace,
        nerd_variant,
        units_per_em,
        ref_cell_width,
        ascender,
        descender,
        cap_height,
    };

    let mut ascii_scale = [1.0f32; 95];
    let mut ascii_dx_cells = [0.0f32; 95];

    if !is_monospace {
        let cell_w = ref_cell_width as f32;
        let upem_f = units_per_em as f32;
        let font_h = ((ascender as i32 - descender as i32) as f32).max(upem_f);

        for idx in 1usize..95usize {
            let ch = (32 + idx as u8) as char;
            let Some(gid) = face.glyph_index(ch) else {
                continue;
            };
            let Some(bbox) = face.glyph_bounding_box(gid) else {
                continue;
            };
            let x_min = bbox.x_min as f32;
            let x_max = bbox.x_max as f32;
            let y_min = bbox.y_min as f32;
            let y_max = bbox.y_max as f32;
            let ink_w = (x_max - x_min).max(0.0);
            let ink_h = (y_max - y_min).max(0.0);
            if ink_w <= 0.0 {
                continue;
            }
            let adv = face
                .glyph_hor_advance(gid)
                .map(|a| a as f32)
                .unwrap_or(ink_w);

            if ink_w <= cell_w * 0.96 {
                let centered = 0.5 * (cell_w - adv);
                let min_dx = -x_min;
                let max_dx = cell_w - x_max;
                let dx = if min_dx <= max_dx {
                    centered.clamp(min_dx, max_dx)
                } else {
                    0.5 * (cell_w - ink_w) - x_min
                };
                ascii_scale[idx] = 1.0;
                ascii_dx_cells[idx] = dx / cell_w;
            } else {
                let s = ((cell_w * 0.95) / ink_w)
                    .min((font_h * 0.95) / ink_h.max(1.0))
                    .min(1.0);
                let dx = 0.5 * (cell_w - s * ink_w) - s * x_min;
                ascii_scale[idx] = s;
                ascii_dx_cells[idx] = dx / cell_w;
            }
        }
    }

    (profile, ascii_scale, ascii_dx_cells)
}

fn fill_profile_output(active: &ActiveFont, out_198: &mut [f32]) {
    if out_198.len() < 198 {
        return;
    }
    let p = active.profile;
    out_198[0] = 1.0;
    out_198[1] = if p.is_monospace { 1.0 } else { 0.0 };
    out_198[2] = p.nerd_variant as f32;
    out_198[3] = p.units_per_em as f32;
    out_198[4] = p.ref_cell_width as f32;
    out_198[5] = p.ascender as f32;
    out_198[6] = p.descender as f32;
    out_198[7] = p.cap_height as f32;
    out_198[8..103].copy_from_slice(&active.ascii_scale);
    out_198[103..198].copy_from_slice(&active.ascii_dx_cells);
}

pub fn is_signature_loaded(signature: u64, out_198: &mut [f32]) -> bool {
    if signature == 0 || out_198.len() < 198 {
        return false;
    }
    let guard = ACTIVE_FONT.lock();
    if let Some(ref active) = *guard {
        if active.signature == signature {
            fill_profile_output(active, out_198);
            return true;
        }
    }
    false
}

pub fn load_from_bytes(bytes: Vec<u8>, signature: u64, out_198: &mut [f32]) -> bool {
    if out_198.len() < 198 || bytes.is_empty() {
        return false;
    }

    if is_signature_loaded(signature, out_198) {
        return true;
    }

    let Some(owned_face) = OwnedFace::parse(bytes) else {
        return false;
    };
    let (profile, ascii_scale, ascii_dx_cells) = compute_profile_and_ascii(owned_face.as_face());
    let active = ActiveFont {
        signature,
        owned_face,
        profile,
        ascii_scale,
        ascii_dx_cells,
        constraint_cache: vec![ConstraintSet::default(); CONSTRAINT_CACHE_SETS].into_boxed_slice(),
    };
    fill_profile_output(&active, out_198);
    *ACTIVE_FONT.lock() = Some(active);
    true
}

pub fn load_from_file(path: &Path, signature: u64, out_198: &mut [f32]) -> bool {
    if out_198.len() < 198 {
        return false;
    }

    if is_signature_loaded(signature, out_198) {
        return true;
    }

    let Ok(bytes) = fs::read(path) else {
        return false;
    };
    let Some(owned_face) = OwnedFace::parse(bytes) else {
        return false;
    };
    let (profile, ascii_scale, ascii_dx_cells) = compute_profile_and_ascii(owned_face.as_face());
    let active = ActiveFont {
        signature,
        owned_face,
        profile,
        ascii_scale,
        ascii_dx_cells,
        constraint_cache: vec![ConstraintSet::default(); CONSTRAINT_CACHE_SETS].into_boxed_slice(),
    };
    fill_profile_output(&active, out_198);
    *ACTIVE_FONT.lock() = Some(active);
    true
}

pub fn clear_active_font() {
    *ACTIVE_FONT.lock() = None;
}

fn clamp_target_cy(
    target_cy: f32,
    scaled_half_h: f32,
    ascender: f32,
    descender: f32,
) -> f32 {
    let min_cy = descender + scaled_half_h;
    let max_cy = ascender - scaled_half_h;
    if min_cy <= max_cy {
        target_cy.clamp(min_cy, max_cy)
    } else {
        0.5 * (ascender + descender)
    }
}

#[inline]
fn constraint_set_index(key: u64) -> usize {
    ((key.wrapping_mul(0x9E37_79B9_7F4A_7C15)) >> 54) as usize & CONSTRAINT_CACHE_MASK
}

pub fn compute_glyph_constraint(cp: u32, w_cols: u8, out_8: &mut [f32]) -> bool {
    if out_8.len() < 8 {
        return false;
    }
    let Some(ch) = char::from_u32(cp) else {
        return false;
    };

    let mut guard = ACTIVE_FONT.lock();
    let Some(ref mut active) = *guard else {
        return false;
    };
    let cache_key = ((cp as u64) << 8) | (w_cols as u64) | (1u64 << 40);
    let set_idx = constraint_set_index(cache_key);
    {
        let set = &mut active.constraint_cache[set_idx];
        for w in 0..2 {
            let slot = &set.slots[w];
            if slot.key == cache_key {
                set.lru_victim = (1 - w) as u8;
                if slot.has_value {
                    out_8[0..8].copy_from_slice(&slot.value);
                    return true;
                }
                return false;
            }
        }
    }

    let computed = compute_glyph_constraint_uncached(
        active.owned_face.as_face(),
        active.profile,
        cp,
        ch,
        w_cols,
    );
    let set = &mut active.constraint_cache[set_idx];
    let victim = (set.lru_victim as usize) & 1;
    set.slots[victim] = ConstraintSlot {
        key: cache_key,
        has_value: computed.is_some(),
        value: computed.unwrap_or([0.0; 8]),
    };
    set.lru_victim = (1 - victim) as u8;
    if let Some(arr) = computed {
        out_8[0..8].copy_from_slice(&arr);
        true
    } else {
        false
    }
}

fn compute_glyph_constraint_uncached(
    face: &Face<'_>,
    p: FontProfile,
    cp: u32,
    ch: char,
    w_cols: u8,
) -> Option<[f32; 8]> {
    let gid = face.glyph_index(ch)?;

    let adv = face.glyph_hor_advance(gid);
    let Some(bbox) = face.glyph_bounding_box(gid) else {
        if ch.is_whitespace() || adv == Some(0) {
            return Some([2.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0]);
        }
        return None;
    };
    let upem = p.units_per_em as f32;
    let cell_w = p.ref_cell_width as f32;
    let ascender = p.ascender as f32;
    let descender = p.descender as f32;
    let font_h = (ascender - descender).max(upem);
    let cap_h = p.cap_height as f32;

    let x_min = bbox.x_min as f32;
    let x_max = bbox.x_max as f32;
    let y_min = bbox.y_min as f32;
    let y_max = bbox.y_max as f32;
    let ink_w = (x_max - x_min).max(0.0);
    let ink_h = (y_max - y_min).max(0.0);
    let adv_f = adv.map(|a| a as f32).unwrap_or(ink_w);

    if is_seam_or_box(cp) {
        let overflow = w_cols == 1 && (ink_w > cell_w * 1.15 || x_max > cell_w * 1.15);
        return Some([
            1.0,
            1.0,
            0.0,
            0.0,
            1.0,
            0.0,
            0.0,
            if overflow { 1.0 } else { 0.0 },
        ]);
    }

    let base_cols = w_cols.max(1) as f32;
    let base_w = cell_w * base_cols;

    if is_icon_or_symbol(cp) {
        let in_bounds_x = x_min >= -0.02 * cell_w && x_max <= base_w * 1.02;
        let fits_1 = in_bounds_x && ink_h <= font_h * 0.96;
        let (s1, dx1) = if fits_1 {
            let dx = if (adv_f - base_w).abs() <= cell_w * 0.05 {
                0.0
            } else {
                0.5 * (base_w - ink_w) - x_min
            };
            (1.0, dx)
        } else if ink_w <= base_w * 0.96 && ink_h <= font_h * 0.96 {
            (1.0, 0.5 * (base_w - ink_w) - x_min)
        } else {
            let s = ((base_w * 0.94) / ink_w.max(1.0))
                .min((font_h * 0.92) / ink_h.max(1.0))
                .min(1.0);
            (s, 0.5 * (base_w - s * ink_w) - s * x_min)
        };

        let ink_cy = 0.5 * (y_min + y_max);
        let cap_cy = 0.5 * cap_h;
        let raw_target_cy = if (ink_cy - cap_cy).abs() <= 0.25 * upem {
            ink_cy
        } else {
            cap_cy
        };

        let dy1 = if s1 >= 0.999 && y_max <= ascender && y_min >= descender {
            0.0
        } else {
            let clamped_cy = clamp_target_cy(raw_target_cy, 0.5 * s1 * ink_h, ascender, descender);
            -(clamped_cy - s1 * ink_cy)
        };

        let overflow = w_cols == 1 && (ink_w > cell_w * 1.03 || x_max > cell_w * 1.03);
        let (s2, dx2, dy2) = if !overflow {
            (s1, dx1, dy1)
        } else {
            let max_w2 = cell_w * 1.82;
            let s2 = if ink_w <= max_w2 && ink_h <= font_h * 0.96 {
                1.0
            } else {
                (max_w2 / ink_w.max(1.0))
                    .min((font_h * 0.92) / ink_h.max(1.0))
                    .min(1.0)
            };
            let dx2 = if x_min < 0.0 { -s2 * x_min } else { 0.0 };
            let dy2 = if s2 >= 0.999 && y_max <= ascender && y_min >= descender {
                0.0
            } else {
                let clamped_cy =
                    clamp_target_cy(raw_target_cy, 0.5 * s2 * ink_h, ascender, descender);
                -(clamped_cy - s2 * ink_cy)
            };
            (s2, dx2, dy2)
        };

        return Some([
            1.0,
            s1,
            dx1 / cell_w,
            dy1 / upem,
            s2,
            dx2 / cell_w,
            dy2 / upem,
            if overflow { 1.0 } else { 0.0 },
        ]);
    }

    // Non-icon characters (accents, Greek/Cyrillic, CJK, proportional text)
    if p.is_monospace && (adv_f - base_w).abs() <= cell_w * 0.02 && ink_w <= base_w * 1.05 {
        Some([1.0, 1.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0])
    } else if ink_w <= base_w * 0.96 {
        let centered = 0.5 * (base_w - adv_f);
        let min_dx = -x_min;
        let max_dx = base_w - x_max;
        let dx1 = if min_dx <= max_dx {
            centered.clamp(min_dx, max_dx)
        } else {
            0.5 * (base_w - ink_w) - x_min
        };
        let dx_cells = dx1 / cell_w;
        Some([1.0, 1.0, dx_cells, 0.0, 1.0, dx_cells, 0.0, 0.0])
    } else {
        let s1 = ((base_w * 0.95) / ink_w.max(1.0))
            .min((font_h * 0.95) / ink_h.max(1.0))
            .min(1.0);
        let dx1 = 0.5 * (base_w - s1 * ink_w) - s1 * x_min;
        let dx_cells = dx1 / cell_w;
        Some([1.0, s1, dx_cells, 0.0, s1, dx_cells, 0.0, 0.0])
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;
    use std::sync::Mutex as StdMutex;

    static TEST_LOCK: StdMutex<()> = StdMutex::new(());

    fn asset_jetbrains_nf_path() -> PathBuf {
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../app/src/main/assets/fonts/JetBrainsMonoNerdFont-Regular.ttf")
    }

    #[test]
    fn jetbrains_nf_profile_and_constraints() {
        let _guard = TEST_LOCK.lock().unwrap();
        let path = asset_jetbrains_nf_path();
        assert!(path.is_file(), "Expected font asset at {}", path.display());

        let mut profile_out = [0.0f32; 198];
        assert!(load_from_file(&path, 0x123456, &mut profile_out));
        assert_eq!(profile_out[0], 1.0);
        assert_eq!(profile_out[1], 1.0, "JetBrainsMono NF must be monospace");
        assert_eq!(
            profile_out[2], 2.0,
            "JetBrainsMono NF must be classified as Nerd NonMono (NF)"
        );
        assert_eq!(profile_out[3], 1000.0);
        assert_eq!(profile_out[4], 600.0);

        // Wide NF icon: U+F015 (home, xMax=1041)
        let mut c_home = [0.0f32; 8];
        assert!(compute_glyph_constraint(0xF015, 1, &mut c_home));
        assert_eq!(c_home[0], 1.0);
        assert!(c_home[1] < 0.65 && c_home[1] > 0.45, "s1={}", c_home[1]);
        assert_eq!(c_home[4], 1.0, "2-cell home icon must stay unscaled: s2={}", c_home[4]);
        assert_eq!(c_home[7], 1.0, "home icon must flag 2-cell overflow");

        // Wide NF icon: U+F07B (folder, xMax=924)
        let mut c_folder = [0.0f32; 8];
        assert!(compute_glyph_constraint(0xF07B, 1, &mut c_folder));
        assert!(c_folder[1] < 0.70, "folder s1={}", c_folder[1]);
        assert_eq!(c_folder[4], 1.0, "folder s2={}", c_folder[4]);
        assert_eq!(c_folder[7], 1.0);

        // Wide NF icon: U+F120 (terminal, xMax=1038)
        let mut c_term = [0.0f32; 8];
        assert!(compute_glyph_constraint(0xF120, 1, &mut c_term));
        assert!(c_term[1] < 0.65, "terminal s1={}", c_term[1]);
        assert_eq!(c_term[4], 1.0, "terminal s2={}", c_term[4]);
        assert_eq!(c_term[7], 1.0);

        // Narrow NF icon: U+F01DA (docker, bbox 9..591 -> fits 1 cell)
        let mut c_docker = [0.0f32; 8];
        assert!(compute_glyph_constraint(0xF01DA, 1, &mut c_docker));
        assert_eq!(c_docker[1], 1.0);
        assert_eq!(c_docker[7], 0.0);

        // Powerline + Nerd Font v3 progress bar seam glyphs must remain unscaled
        for cp in [0xE0B0u32, 0xE0B8u32, 0xE0C0u32, 0xEE00u32, 0xEE01u32, 0xEE02u32] {
            let mut c_pl = [0.0f32; 8];
            assert!(compute_glyph_constraint(cp, 1, &mut c_pl));
            assert_eq!(c_pl[1], 1.0);
            assert_eq!(c_pl[2], 0.0);
            assert_eq!(c_pl[3], 0.0);
        }

        // Nerd Font v3 asymmetric circle spinner arcs (U+EE06..U+EE0B) must keep designer bearings
        for cp in [0xEE07u32, 0xEE0Bu32] {
            let mut c_spin = [0.0f32; 8];
            assert!(compute_glyph_constraint(cp, 1, &mut c_spin));
            assert_eq!(c_spin[1], 1.0, "spinner U+{cp:04X} s1={}", c_spin[1]);
            assert_eq!(c_spin[2], 0.0, "spinner U+{cp:04X} dx1={}", c_spin[2]);
            assert_eq!(c_spin[3], 0.0, "spinner U+{cp:04X} dy1={}", c_spin[3]);
            assert_eq!(c_spin[7], 0.0);
        }

        // Missing color emoji must return false so Android Paint fallback handles it
        let mut c_emoji = [0.0f32; 8];
        assert!(!compute_glyph_constraint(0x1F680, 2, &mut c_emoji));

        clear_active_font();
    }
}
