use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::path::Path;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::UNIX_EPOCH;

include!(concat!(env!("OUT_DIR"), "/bundled_themes.rs"));

pub const STYLING_DEFAULT_ID: &str = "Default";
pub const STYLING_CUSTOM_ID: &str = "__custom__";

pub const FILTER_ALL: i32 = 0;
pub const FILTER_DARK: i32 = 1;
pub const FILTER_LIGHT: i32 = 2;

const COLORS_FILE_NAME: &str = "colors.properties";
const FONT_FILE_NAME: &str = "font.ttf";
const FONT_BOLD_FILE_NAME: &str = "font-bold.ttf";
const FONT_ITALIC_FILE_NAME: &str = "font-italic.ttf";
const FONT_BOLD_ITALIC_FILE_NAME: &str = "font-bold-italic.ttf";
const FONT_THIN_FILE_NAME: &str = "font-thin.ttf";
const FONT_LIGHT_FILE_NAME: &str = "font-light.ttf";
const STYLING_STATE_FILE_NAME: &str = ".styling_state";

static COLOR_GENERATION: AtomicU64 = AtomicU64::new(0);
static FONT_GENERATION: AtomicU64 = AtomicU64::new(0);
static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

#[derive(Debug, Clone, Default)]
pub struct FontDiskState {
    pub signature: u64,
    pub has_custom_font: bool,
    pub is_variable_font: bool,
    pub regular_path: Option<String>,
    pub bold_path: Option<String>,
    pub italic_path: Option<String>,
    pub bold_italic_path: Option<String>,
    pub thin_path: Option<String>,
}

#[derive(Debug, Clone, Default)]
struct StylingStateRecord {
    color_id: Option<String>,
    color_mtime_ns: i128,
    color_size: u64,
    font_id: Option<String>,
    font_mtime_ns: i128,
    font_size: u64,
}

pub fn get_color_generation() -> i64 {
    COLOR_GENERATION.load(Ordering::Acquire) as i64
}

pub fn notify_colors_changed() -> i64 {
    (COLOR_GENERATION.fetch_add(1, Ordering::AcqRel) + 1) as i64
}

pub fn get_font_generation() -> i64 {
    FONT_GENERATION.load(Ordering::Acquire) as i64
}

pub fn notify_font_changed() -> i64 {
    (FONT_GENERATION.fetch_add(1, Ordering::AcqRel) + 1) as i64
}

const fn build_xterm_cube_palette(ansi16: [u32; 16], fg: u32, bg: u32, cursor: u32) -> [u32; 259] {
    let mut c = [0u32; 259];
    let mut i = 0;
    while i < 16 {
        c[i] = ansi16[i];
        i += 1;
    }

    let cube_steps: [u32; 6] = [0, 95, 135, 175, 215, 255];
    let mut idx = 0usize;
    while idx < 216 {
        let r = cube_steps[(idx / 36) % 6];
        let g = cube_steps[(idx / 6) % 6];
        let b = cube_steps[idx % 6];
        c[16 + idx] = 0xff000000 | (r << 16) | (g << 8) | b;
        idx += 1;
    }

    let mut g = 0usize;
    while g < 24 {
        let v = (8 + g * 10) as u32;
        c[232 + g] = 0xff000000 | (v << 16) | (v << 8) | v;
        g += 1;
    }

    c[256] = fg;
    c[257] = bg;
    c[258] = cursor;
    c
}

pub const fn default_termux_palette() -> [u32; 259] {
    let ansi16: [u32; 16] = [
        0xff45475a, // color0 (surface1)
        0xfff38ba8, // color1 (red)
        0xffa6e3a1, // color2 (green)
        0xfff9e2af, // color3 (yellow)
        0xff89b4fa, // color4 (blue)
        0xfff5c2e7, // color5 (pink)
        0xff94e2d5, // color6 (teal)
        0xffbac2de, // color7 (subtext1)
        0xff585b70, // color8 (surface2)
        0xfff38ba8, // color9 (bright red)
        0xffa6e3a1, // color10 (bright green)
        0xfff9e2af, // color11 (bright yellow)
        0xff89b4fa, // color12 (bright blue)
        0xfff5c2e7, // color13 (bright pink)
        0xff94e2d5, // color14 (bright teal)
        0xffa6adc8, // color15 (subtext0)
    ];
    let mut c = build_xterm_cube_palette(ansi16, 0xffcdd6f4, 0xff1e1e2e, 0xfff5e0dc);
    c[16] = 0xfffab387; // color16 (peach)
    c[17] = 0xfff5e0dc; // color17 (rosewater)
    c
}

const fn properties_base_palette() -> [u32; 259] {
    let ansi16: [u32; 16] = [
        0xff000000, // black
        0xffcd0000, // dim red
        0xff00cd00, // dim green
        0xffcdcd00, // dim yellow
        0xff6495ed, // dim blue
        0xffcd00cd, // dim magenta
        0xff00cdcd, // dim cyan
        0xffe5e5e5, // dim white
        0xff7f7f7f, // medium grey
        0xffff0000, // bright red
        0xff00ff00, // bright green
        0xffffff00, // bright yellow
        0xff5c5cff, // light blue
        0xffff00ff, // bright magenta
        0xff00ffff, // bright cyan
        0xffffffff, // bright white
    ];
    build_xterm_cube_palette(ansi16, 0xffcdd6f4, 0xff1e1e2e, 0xfff5e0dc)
}

pub fn perceived_brightness(argb: u32) -> i32 {
    let r = ((argb >> 16) & 0xff) as f64;
    let g = ((argb >> 8) & 0xff) as f64;
    let b = (argb & 0xff) as f64;
    (r * r * 0.241 + g * g * 0.691 + b * b * 0.068).sqrt().floor() as i32
}

pub fn parse_color_value(raw: &str) -> Option<u32> {
    let c = raw.trim();
    let (skip_initial, skip_between) = if c.starts_with('#') {
        (1usize, 0usize)
    } else if c.starts_with("rgb:") {
        (4usize, 1usize)
    } else {
        return None;
    };

    let body = c.get(skip_initial..)?;
    let total_chars = body.len();
    if total_chars < 2 * skip_between {
        return None;
    }
    let chars_for_colors = total_chars - 2 * skip_between;
    if chars_for_colors == 0 || chars_for_colors % 3 != 0 {
        return None;
    }
    let comp_len = chars_for_colors / 3;
    if comp_len == 0 || comp_len > 4 {
        return None;
    }

    let r_str = body.get(0..comp_len)?;
    let g_start = comp_len + skip_between;
    let g_str = body.get(g_start..g_start + comp_len)?;
    let b_start = g_start + comp_len + skip_between;
    let b_str = body.get(b_start..b_start + comp_len)?;

    let mult = 255.0f64 / (((1u32 << (comp_len * 4)) - 1) as f64);
    let r = (u32::from_str_radix(r_str, 16).ok()? as f64 * mult) as u32;
    let g = (u32::from_str_radix(g_str, 16).ok()? as f64 * mult) as u32;
    let b = (u32::from_str_radix(b_str, 16).ok()? as f64 * mult) as u32;

    Some(0xff000000 | ((r & 0xff) << 16) | ((g & 0xff) << 8) | (b & 0xff))
}

pub fn parse_properties_to_palette(content: &str) -> Result<[u32; 259], String> {
    let mut colors = properties_base_palette();
    let mut cursor_exists = false;
    let mut has_entries = false;

    for raw_line in content.lines() {
        let line = raw_line.trim_start();
        if line.is_empty() || line.starts_with('#') || line.starts_with('!') {
            continue;
        }

        let sep_pos = line.find(['=', ':']);
        let (key_raw, val_raw) = match sep_pos {
            Some(pos) => (&line[..pos], &line[pos + 1..]),
            None => (line, ""),
        };
        let key = key_raw.trim();
        let val = val_raw.trim();
        if key.is_empty() {
            continue;
        }
        has_entries = true;

        let color_idx = if key == "foreground" {
            256usize
        } else if key == "background" {
            257usize
        } else if key == "cursor" {
            cursor_exists = true;
            258usize
        } else if let Some(rest) = key.strip_prefix("color") {
            let idx: usize = rest
                .parse()
                .map_err(|_| format!("Invalid color property: '{key}'"))?;
            if idx >= 256 {
                return Err(format!("Invalid color index: {idx}"));
            }
            idx
        } else {
            return Err(format!("Invalid property: '{key}'"));
        };

        let parsed = parse_color_value(val)
            .ok_or_else(|| format!("Property '{key}' has invalid color: '{val}'"))?;
        colors[color_idx] = parsed;
    }

    if !has_entries {
        return Ok(default_termux_palette());
    }

    if !cursor_exists {
        let brightness = perceived_brightness(colors[257]);
        if brightness > 0 {
            colors[258] = if brightness < 130 {
                0xffffffff
            } else {
                0xff000000
            };
        }
    }

    Ok(colors)
}

pub fn load_active_palette(termux_dir: &Path) -> [u32; 259] {
    let path = termux_dir.join(COLORS_FILE_NAME);
    if !path.is_file() {
        return default_termux_palette();
    }
    match fs::read_to_string(&path) {
        Ok(content) => parse_properties_to_palette(&content).unwrap_or_else(|_| default_termux_palette()),
        Err(_) => default_termux_palette(),
    }
}

pub fn query_color_themes(query: &str, filter_mode: i32) -> Vec<&'static BundledColorTheme> {
    let trimmed = query.trim().to_lowercase();
    BUNDLED_COLOR_THEMES
        .iter()
        .filter(|theme| {
            let tone_ok = match filter_mode {
                FILTER_DARK => theme.is_dark,
                FILTER_LIGHT => !theme.is_dark,
                FILTER_ALL => true,
                _ => true,
            };
            if !tone_ok {
                return false;
            }
            if trimmed.is_empty() {
                return true;
            }
            theme.display_name_lower.contains(&trimmed) || theme.id_lower.contains(&trimmed)
        })
        .collect()
}

pub fn get_color_license(theme_id: &str) -> Option<&'static str> {
    BUNDLED_COLOR_THEMES
        .iter()
        .find(|t| t.id == theme_id)
        .and_then(|t| t.license)
}

pub fn apply_color_theme(termux_dir: &Path, theme_id: &str) -> Result<[u32; 259], String> {
    let theme = BUNDLED_COLOR_THEMES
        .iter()
        .find(|t| t.id == theme_id)
        .ok_or_else(|| format!("Unknown color theme: {theme_id}"))?;

    let palette = if theme.is_default {
        default_termux_palette()
    } else {
        parse_properties_to_palette(theme.raw_properties)?
    };
    let target = termux_dir.join(COLORS_FILE_NAME);
    write_file_atomic(&target, theme.raw_properties.as_bytes())?;

    let (mtime_ns, size) = file_mtime_and_size(&target);
    let mut state = load_state_record(termux_dir);
    state.color_id = Some(theme.id.to_string());
    state.color_mtime_ns = mtime_ns;
    state.color_size = size;
    let _ = save_state_record(termux_dir, &state);

    notify_colors_changed();
    Ok(palette)
}

pub fn detect_active_color_id(termux_dir: &Path) -> String {
    let path = termux_dir.join(COLORS_FILE_NAME);
    if !path.is_file() {
        return STYLING_DEFAULT_ID.to_string();
    }
    let (mtime_ns, size) = file_mtime_and_size(&path);
    if size == 0 {
        return STYLING_DEFAULT_ID.to_string();
    }

    let state = load_state_record(termux_dir);
    if let Some(saved_id) = state.color_id {
        if state.color_mtime_ns == mtime_ns && state.color_size == size {
            return saved_id;
        }
    }

    let has_active_entries = fs::read_to_string(&path)
        .map(|content| {
            content.lines().any(|raw| {
                let s = raw.trim_start();
                !s.is_empty() && !s.starts_with('#') && !s.starts_with('!')
            })
        })
        .unwrap_or(false);

    if has_active_entries {
        STYLING_CUSTOM_ID.to_string()
    } else {
        STYLING_DEFAULT_ID.to_string()
    }
}

pub fn is_variable_font_file(path: &Path) -> bool {
    let Ok(mut file) = File::open(path) else {
        return false;
    };
    let Ok(meta) = file.metadata() else {
        return false;
    };
    if meta.len() < 12 {
        return false;
    }

    let mut header = [0u8; 12];
    if file.read_exact(&mut header).is_err() {
        return false;
    }
    let num_tables = u16::from_be_bytes([header[4], header[5]]).min(128) as usize;
    let byte_len = num_tables * 16;
    if byte_len == 0 || meta.len() < (12 + byte_len) as u64 {
        return false;
    }
    let mut table_buf = [0u8; 128 * 16];
    if file.read_exact(&mut table_buf[..byte_len]).is_err() {
        return false;
    }
    let (chunks, _) = table_buf[..byte_len].as_chunks::<16>();
    for chunk in chunks {
        if &chunk[0..4] == b"fvar" {
            return true;
        }
    }
    false
}

use parking_lot::Mutex;

static VARIABLE_FONT_CACHE: Mutex<Option<(String, u64, i128, bool)>> = Mutex::new(None);

fn is_variable_font_file_cached(path: &Path, len: u64, mtime_ns: i128) -> bool {
    let key_path = path.to_string_lossy();
    {
        let guard = VARIABLE_FONT_CACHE.lock();
        if let Some((ref p, l, m, res)) = *guard {
            if p.as_str() == key_path.as_ref() && l == len && m == mtime_ns {
                return res;
            }
        }
    }
    let res = is_variable_font_file(path);
    *VARIABLE_FONT_CACHE.lock() = Some((key_path.into_owned(), len, mtime_ns, res));
    res
}

pub fn inspect_font_state(termux_dir: &Path) -> FontDiskState {
    let files = [
        termux_dir.join(FONT_FILE_NAME),
        termux_dir.join(FONT_BOLD_FILE_NAME),
        termux_dir.join(FONT_ITALIC_FILE_NAME),
        termux_dir.join(FONT_BOLD_ITALIC_FILE_NAME),
        termux_dir.join(FONT_THIN_FILE_NAME),
        termux_dir.join(FONT_LIGHT_FILE_NAME),
    ];

    // 64-bit FNV-1a signature over font generation + (exists, len, mtime_ns) of all 6 font files
    let mut hash: u64 = 0xcbf29ce484222325;
    let fnv_feed = |h: &mut u64, bytes: &[u8]| {
        for &b in bytes {
            *h ^= b as u64;
            *h = h.wrapping_mul(0x100000001b3);
        }
    };

    fnv_feed(&mut hash, &FONT_GENERATION.load(Ordering::Acquire).to_le_bytes());
    let mut sizes = [0u64; 6];
    let mut mtimes = [0i128; 6];
    let mut exists_flags = [false; 6];

    for (idx, p) in files.iter().enumerate() {
        if let Ok(meta) = fs::metadata(p) {
            if meta.is_file() {
                exists_flags[idx] = true;
                let len = meta.len();
                sizes[idx] = len;
                let mtime_ns = meta
                    .modified()
                    .ok()
                    .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                    .map(|d| d.as_nanos() as i128)
                    .unwrap_or(0);
                mtimes[idx] = mtime_ns;
                fnv_feed(&mut hash, &[1u8]);
                fnv_feed(&mut hash, &len.to_le_bytes());
                fnv_feed(&mut hash, &mtime_ns.to_le_bytes());
                continue;
            }
        }
        fnv_feed(&mut hash, &[0u8]);
    }

    let has_custom = exists_flags[0] && sizes[0] > 0;
    if !has_custom {
        return FontDiskState {
            signature: hash,
            has_custom_font: false,
            is_variable_font: false,
            ..Default::default()
        };
    }

    let path_if_nonempty = |idx: usize| -> Option<String> {
        if exists_flags[idx] && sizes[idx] > 0 {
            Some(files[idx].to_string_lossy().into_owned())
        } else {
            None
        }
    };

    let thin_path = path_if_nonempty(4).or_else(|| path_if_nonempty(5));

    FontDiskState {
        signature: hash,
        has_custom_font: true,
        is_variable_font: is_variable_font_file_cached(&files[0], sizes[0], mtimes[0]),
        regular_path: Some(files[0].to_string_lossy().into_owned()),
        bold_path: path_if_nonempty(1),
        italic_path: path_if_nonempty(2),
        bold_italic_path: path_if_nonempty(3),
        thin_path,
    }
}

pub fn apply_font_files(
    termux_dir: &Path,
    font_id: &str,
    regular: Option<&[u8]>,
    bold: Option<&[u8]>,
    italic: Option<&[u8]>,
    bold_italic: Option<&[u8]>,
    thin: Option<&[u8]>,
) -> Result<(), String> {
    fs::create_dir_all(termux_dir)
        .map_err(|e| format!("Failed to create dir {}: {e}", termux_dir.display()))?;
    let regular_target = termux_dir.join(FONT_FILE_NAME);
    write_file_atomic(&regular_target, regular.unwrap_or(&[]))?;

    let siblings: [(&str, Option<&[u8]>); 4] = [
        (FONT_BOLD_FILE_NAME, bold),
        (FONT_ITALIC_FILE_NAME, italic),
        (FONT_BOLD_ITALIC_FILE_NAME, bold_italic),
        (FONT_LIGHT_FILE_NAME, thin),
    ];
    for (file_name, maybe_bytes) in siblings {
        let p = termux_dir.join(file_name);
        match maybe_bytes {
            Some(bytes) if !bytes.is_empty() => write_file_atomic(&p, bytes)?,
            _ => remove_if_exists(&p)?,
        }
    }
    // Always clear legacy font-thin.ttf so stale weights never bleed across presets.
    let stale_thin = termux_dir.join(FONT_THIN_FILE_NAME);
    remove_if_exists(&stale_thin)?;

    let (mtime_ns, size) = file_mtime_and_size(&regular_target);
    let mut state = load_state_record(termux_dir);
    state.font_id = Some(font_id.to_string());
    state.font_mtime_ns = mtime_ns;
    state.font_size = size;
    let _ = save_state_record(termux_dir, &state);

    notify_font_changed();
    Ok(())
}

pub fn detect_active_font_id(termux_dir: &Path) -> String {
    let path = termux_dir.join(FONT_FILE_NAME);
    let (mtime_ns, size) = file_mtime_and_size(&path);
    if !path.is_file() || size == 0 {
        return STYLING_DEFAULT_ID.to_string();
    }

    let state = load_state_record(termux_dir);
    if let Some(saved_id) = state.font_id {
        if state.font_mtime_ns == mtime_ns && state.font_size == size {
            return saved_id;
        }
    }

    STYLING_CUSTOM_ID.to_string()
}

pub fn format_display_name(file_name: &str) -> String {
    let mut base = file_name.replace(['-', '_'], " ");
    if let Some(dot) = base.rfind('.') {
        base.truncate(dot);
    }
    let mut out = String::with_capacity(base.len());
    let mut last_ws = true;
    for ch in base.chars() {
        if ch.is_alphabetic() {
            if last_ws {
                for up in ch.to_uppercase() {
                    out.push(up);
                }
            } else {
                out.push(ch);
            }
            last_ws = false;
        } else {
            out.push(ch);
            last_ws = ch.is_whitespace();
        }
    }
    out
}

fn write_file_atomic(target: &Path, bytes: &[u8]) -> Result<(), String> {
    let parent = target
        .parent()
        .ok_or_else(|| format!("Invalid target path: {}", target.display()))?;
    fs::create_dir_all(parent)
        .map_err(|e| format!("Cannot create dir {}: {e}", parent.display()))?;

    #[cfg(unix)]
    ensure_writable(target);

    let seq = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
    let file_name = target
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("styling");
    let temp_path = parent.join(format!(".{file_name}.tmp.{}.{seq}", std::process::id()));

    let mut file = OpenOptions::new()
        .create_new(true)
        .write(true)
        .open(&temp_path)
        .map_err(|e| format!("Failed to open temp file {}: {e}", temp_path.display()))?;

    let write_res = (|| -> std::io::Result<()> {
        file.write_all(bytes)?;
        file.sync_all()?;
        Ok(())
    })();

    if let Err(e) = write_res {
        drop(file);
        let _ = fs::remove_file(&temp_path);
        return Err(format!("Failed writing {}: {e}", target.display()));
    }
    drop(file);

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(&temp_path, fs::Permissions::from_mode(0o644));
    }

    if let Err(e) = fs::rename(&temp_path, target) {
        let _ = fs::remove_file(&temp_path);
        return Err(format!("Failed renaming to {}: {e}", target.display()));
    }

    Ok(())
}

fn remove_if_exists(path: &Path) -> Result<(), String> {
    match fs::symlink_metadata(path) {
        Ok(_) => fs::remove_file(path)
            .map_err(|e| format!("Failed removing {}: {e}", path.display())),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(e) => Err(format!("Failed checking {}: {e}", path.display())),
    }
}

#[cfg(unix)]
fn ensure_writable(target: &Path) {
    use std::os::unix::fs::PermissionsExt;
    if let Some(parent) = target.parent() {
        if let Ok(meta) = fs::metadata(parent) {
            let mode = meta.permissions().mode();
            if mode & 0o300 != 0o300 {
                let _ = fs::set_permissions(parent, fs::Permissions::from_mode(mode | 0o700));
            }
        }
    }
}

fn file_mtime_and_size(path: &Path) -> (i128, u64) {
    let Ok(meta) = fs::metadata(path) else {
        return (-1, 0);
    };
    let size = meta.len();
    let mtime_ns = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_nanos() as i128)
        .unwrap_or(-1);
    (mtime_ns, size)
}

fn load_state_record(termux_dir: &Path) -> StylingStateRecord {
    let state_path = termux_dir.join(STYLING_STATE_FILE_NAME);
    let Ok(content) = fs::read_to_string(state_path) else {
        return StylingStateRecord::default();
    };
    let mut rec = StylingStateRecord::default();
    for line in content.lines() {
        let Some((k, v)) = line.split_once('=') else {
            continue;
        };
        match k {
            "color_id" if !v.is_empty() => rec.color_id = Some(v.to_string()),
            "color_mtime_ns" => rec.color_mtime_ns = v.parse().unwrap_or(-1),
            "color_size" => rec.color_size = v.parse().unwrap_or(0),
            "font_id" if !v.is_empty() => rec.font_id = Some(v.to_string()),
            "font_mtime_ns" => rec.font_mtime_ns = v.parse().unwrap_or(-1),
            "font_size" => rec.font_size = v.parse().unwrap_or(0),
            _ => {}
        }
    }
    rec
}

fn save_state_record(termux_dir: &Path, rec: &StylingStateRecord) -> Result<(), String> {
    let state_path = termux_dir.join(STYLING_STATE_FILE_NAME);
    let content = format!(
        "color_id={}\ncolor_mtime_ns={}\ncolor_size={}\nfont_id={}\nfont_mtime_ns={}\nfont_size={}\n",
        rec.color_id.as_deref().unwrap_or(""),
        rec.color_mtime_ns,
        rec.color_size,
        rec.font_id.as_deref().unwrap_or(""),
        rec.font_mtime_ns,
        rec.font_size
    );
    write_file_atomic(&state_path, content.as_bytes())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn make_temp_dir(label: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "termux_styling_test_{label}_{}_{nanos}",
            std::process::id()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn bundled_themes_count_and_known_entries() {
        assert_eq!(BUNDLED_COLOR_THEMES.len(), 115);
        assert_eq!(BUNDLED_COLOR_THEMES[0].id, STYLING_DEFAULT_ID);
        assert!(BUNDLED_COLOR_THEMES[0].is_default);
        assert!(BUNDLED_COLOR_THEMES.iter().any(|t| t.id == "dracula.properties"));
        assert!(BUNDLED_COLOR_THEMES.iter().any(|t| t.id == "rose-pine.properties"));
        assert!(BUNDLED_COLOR_THEMES.iter().any(|t| t.id == "gnometerm-new.properties"));
        assert!(BUNDLED_COLOR_THEMES.iter().any(|t| t.id == "nancy.properties"));
        assert!(get_color_license("catppuccin-mocha.properties").is_some());
        let default_license = get_color_license(STYLING_DEFAULT_ID);
        assert!(default_license.is_some());
        assert!(default_license.unwrap().contains("Catppuccin"));
    }

    #[test]
    fn non_default_themes_do_not_inherit_catppuccin_ansi_or_cube_overrides() {
        // Empty / comment-only input resolves to the full Catppuccin Mocha default palette.
        assert_eq!(parse_properties_to_palette("").unwrap(), default_termux_palette());
        assert_eq!(
            parse_properties_to_palette("# Using default color theme.\n").unwrap(),
            default_termux_palette()
        );

        // Theme omitting color16/color17 gets standard xterm cube entries (#000000/#00005f).
        let dracula = BUNDLED_COLOR_THEMES
            .iter()
            .find(|t| t.id == "dracula.properties")
            .unwrap();
        let dracula_pal = parse_properties_to_palette(dracula.raw_properties).unwrap();
        assert_eq!(dracula_pal[16], 0xff000000);
        assert_eq!(dracula_pal[17], 0xff00005f);

        // Theme omitting color0 (white-on-black) gets #000000 instead of Catppuccin surface1 (#45475a).
        let wob = BUNDLED_COLOR_THEMES
            .iter()
            .find(|t| t.id == "white-on-black.properties")
            .unwrap();
        let wob_pal = parse_properties_to_palette(wob.raw_properties).unwrap();
        assert_eq!(wob_pal[0], 0xff000000);

        // Omitting bg/fg still falls back to Catppuccin Mocha fg/bg (Option A).
        let partial = parse_properties_to_palette("color1=#ff0000\n").unwrap();
        assert_eq!(partial[0], 0xff000000);
        assert_eq!(partial[16], 0xff000000);
        assert_eq!(partial[17], 0xff00005f);
        assert_eq!(partial[256], 0xffcdd6f4);
        assert_eq!(partial[257], 0xff1e1e2e);
    }

    #[test]
    fn parse_properties_handles_equals_colon_rgb_and_cursor_contrast() {
        let dark = parse_properties_to_palette(
            "background=#0e1019\nforeground=#fffaf4\ncursor=#fffaf4\ncolor1=#ff000f\n",
        )
        .unwrap();
        assert_eq!(dark[257], 0xff0e1019);
        assert_eq!(dark[256], 0xfffffaf4);
        assert_eq!(dark[258], 0xfffffaf4);
        assert_eq!(dark[1], 0xffff000f);

        let light = parse_properties_to_palette("background=#fafafa\nforeground=#1a1c1e\n").unwrap();
        assert!(perceived_brightness(light[257]) >= 130);
        assert_eq!(light[258], 0xff000000);

        let colon = parse_properties_to_palette("color0: #171421\ncolor1: rgb:ff/00/80\n").unwrap();
        assert_eq!(colon[0], 0xff171421);
        assert_eq!(colon[1], 0xffff0080);
        assert_eq!(colon[257], 0xff1e1e2e);
    }

    #[test]
    fn query_color_themes_filters_by_query_and_tone() {
        let all = query_color_themes("", FILTER_ALL);
        assert_eq!(all.len(), 115);

        let dark = query_color_themes("", FILTER_DARK);
        let light = query_color_themes("", FILTER_LIGHT);
        assert!(!dark.is_empty());
        assert!(!light.is_empty());
        assert_eq!(dark.len() + light.len(), 115);

        let rose = query_color_themes("rose pine", FILTER_ALL);
        assert_eq!(rose.len(), 3);
        let rose_light = query_color_themes("rose pine", FILTER_LIGHT);
        assert_eq!(rose_light.len(), 1);
        assert_eq!(rose_light[0].id, "rose-pine-dawn.properties");
    }

    #[test]
    fn apply_color_theme_writes_loads_and_detects_custom() {
        let dir = make_temp_dir("colors");
        assert_eq!(detect_active_color_id(&dir), STYLING_DEFAULT_ID);

        let gen_before = get_color_generation();
        let pal = apply_color_theme(&dir, "dracula.properties").unwrap();
        assert!(get_color_generation() > gen_before);
        assert_eq!(detect_active_color_id(&dir), "dracula.properties");
        assert_eq!(load_active_palette(&dir)[257], pal[257]);

        // Reset to Default
        apply_color_theme(&dir, STYLING_DEFAULT_ID).unwrap();
        assert_eq!(detect_active_color_id(&dir), STYLING_DEFAULT_ID);

        // External custom write invalidates saved mtime/size
        fs::write(dir.join(COLORS_FILE_NAME), "background=#123456\nforeground=#abcdef\n").unwrap();
        assert_eq!(detect_active_color_id(&dir), STYLING_CUSTOM_ID);
        assert_eq!(load_active_palette(&dir)[257], 0xff123456);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn apply_font_files_manages_family_cleanup_default_and_signature() {
        let dir = make_temp_dir("fonts");
        assert_eq!(detect_active_font_id(&dir), STYLING_DEFAULT_ID);
        let initial = inspect_font_state(&dir);
        assert!(!initial.has_custom_font);

        // Apply 5-style family
        let gen_before = get_font_generation();
        apply_font_files(
            &dir,
            "jetbrains-medium",
            Some(b"reg"),
            Some(b"bld"),
            Some(b"itl"),
            Some(b"bi"),
            Some(b"thn"),
        )
        .unwrap();
        assert!(get_font_generation() > gen_before);
        assert_eq!(detect_active_font_id(&dir), "jetbrains-medium");

        let fam = inspect_font_state(&dir);
        assert!(fam.has_custom_font);
        assert!(!fam.is_variable_font);
        assert_ne!(fam.signature, initial.signature);
        assert!(fam.regular_path.is_some());
        assert!(fam.bold_path.is_some());
        assert!(fam.italic_path.is_some());
        assert!(fam.bold_italic_path.is_some());
        assert!(fam.thin_path.is_some());

        // Switch to single-file font -> stale siblings must be deleted
        apply_font_files(&dir, "Fira-Code.ttf", Some(b"fira"), None, None, None, None).unwrap();
        assert_eq!(detect_active_font_id(&dir), "Fira-Code.ttf");
        let single = inspect_font_state(&dir);
        assert!(single.has_custom_font);
        assert!(single.bold_path.is_none());
        assert!(single.italic_path.is_none());
        assert!(single.bold_italic_path.is_none());
        assert!(single.thin_path.is_none());

        // Reset to Default -> 0-byte font.ttf
        apply_font_files(&dir, STYLING_DEFAULT_ID, None, None, None, None, None).unwrap();
        assert_eq!(detect_active_font_id(&dir), STYLING_DEFAULT_ID);
        assert_eq!(fs::metadata(dir.join(FONT_FILE_NAME)).unwrap().len(), 0);
        assert!(!inspect_font_state(&dir).has_custom_font);

        // External custom font.ttf
        fs::write(dir.join(FONT_FILE_NAME), b"customfontbytes").unwrap();
        assert_eq!(detect_active_font_id(&dir), STYLING_CUSTOM_ID);

        #[cfg(unix)]
        {
            let ext_dir = make_temp_dir("fonts_symlink_ext");
            let ext_reg = ext_dir.join("External-Regular.ttf");
            let ext_bold = ext_dir.join("External-Bold.ttf");
            fs::write(&ext_reg, b"extreg").unwrap();
            fs::write(&ext_bold, b"extbold").unwrap();
            let _ = fs::remove_file(dir.join(FONT_FILE_NAME));
            let _ = fs::remove_file(dir.join(FONT_BOLD_FILE_NAME));
            std::os::unix::fs::symlink(&ext_reg, dir.join(FONT_FILE_NAME)).unwrap();
            std::os::unix::fs::symlink(&ext_bold, dir.join(FONT_BOLD_FILE_NAME)).unwrap();

            apply_font_files(&dir, STYLING_DEFAULT_ID, None, None, None, None, None).unwrap();
            assert_eq!(fs::read(&ext_reg).unwrap(), b"extreg");
            assert_eq!(fs::read(&ext_bold).unwrap(), b"extbold");
            assert!(fs::symlink_metadata(dir.join(FONT_BOLD_FILE_NAME)).is_err());
            let _ = fs::remove_dir_all(&ext_dir);
        }

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn variable_font_fvar_detection_works() {
        let dir = make_temp_dir("fvar");
        let static_path = dir.join("static.ttf");
        let mut static_sfnt = vec![0u8; 12 + 16];
        static_sfnt[4..6].copy_from_slice(&1u16.to_be_bytes());
        static_sfnt[12..16].copy_from_slice(b"head");
        fs::write(&static_path, static_sfnt).unwrap();
        assert!(!is_variable_font_file(&static_path));

        let var_path = dir.join("var.ttf");
        let mut var_sfnt = vec![0u8; 12 + 32];
        var_sfnt[4..6].copy_from_slice(&2u16.to_be_bytes());
        var_sfnt[12..16].copy_from_slice(b"head");
        var_sfnt[28..32].copy_from_slice(b"fvar");
        fs::write(&var_path, var_sfnt).unwrap();
        assert!(is_variable_font_file(&var_path));

        let _ = fs::remove_dir_all(&dir);
    }
}
