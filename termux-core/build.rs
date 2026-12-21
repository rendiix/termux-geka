use std::collections::{BTreeMap, HashMap};
use std::env;
use std::fs;
use std::path::Path;

const DEFAULT_COLORSCHEME: [u32; 259] = build_default_colorscheme();
const PROPERTIES_BASE_COLORSCHEME: [u32; 259] = build_properties_base_colorscheme();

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

const fn build_default_colorscheme() -> [u32; 259] {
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

const fn build_properties_base_colorscheme() -> [u32; 259] {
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

fn perceived_brightness(argb: u32) -> i32 {
    let r = ((argb >> 16) & 0xff) as f64;
    let g = ((argb >> 8) & 0xff) as f64;
    let b = (argb & 0xff) as f64;
    (r * r * 0.241 + g * g * 0.691 + b * b * 0.068).sqrt().floor() as i32
}

fn parse_color_value(raw: &str) -> Option<u32> {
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

fn parse_properties(content: &str) -> Result<[u32; 259], String> {
    let mut colors = PROPERTIES_BASE_COLORSCHEME;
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
                .map_err(|_| format!("Invalid color index key: {key}"))?;
            if idx >= 256 {
                return Err(format!("Color index out of bounds: {idx}"));
            }
            idx
        } else {
            return Err(format!("Invalid property key: {key}"));
        };

        let parsed = parse_color_value(val)
            .ok_or_else(|| format!("Invalid color value for {key}: {val}"))?;
        colors[color_idx] = parsed;
    }

    if !has_entries {
        return Ok(DEFAULT_COLORSCHEME);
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

fn format_display_name(file_name: &str) -> String {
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

fn escape_rust_str(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 8);
    out.push('"');
    for ch in s.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c => out.push(c),
        }
    }
    out.push('"');
    out
}

struct ThemeEntry {
    id: String,
    display_name: String,
    display_name_lower: String,
    is_default: bool,
    is_dark: bool,
    preview_19: [u32; 19],
    raw_properties: String,
    license: Option<String>,
}

fn preview_from_palette(p: &[u32; 259]) -> [u32; 19] {
    [
        p[257], p[256], p[258], p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], p[8], p[9], p[10],
        p[11], p[12], p[13], p[14], p[15],
    ]
}

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=assets/colors");

    let colors_dir = Path::new("assets/colors");
    let mut licenses: HashMap<String, String> = HashMap::new();
    let mut prop_files: BTreeMap<String, String> = BTreeMap::new();

    if colors_dir.is_dir() {
        for entry in fs::read_dir(colors_dir).expect("read assets/colors") {
            let entry = entry.expect("dir entry");
            let path = entry.path();
            if !path.is_file() {
                continue;
            }
            let name = entry.file_name().to_string_lossy().into_owned();
            if let Some(base) = name.strip_suffix(".txt") {
                let text = fs::read_to_string(&path).expect("read color license");
                licenses.insert(base.to_string(), text);
            } else if name.ends_with(".properties") {
                let text = fs::read_to_string(&path).expect("read color properties");
                prop_files.insert(name, text);
            }
        }
    }

    let mut themes: Vec<ThemeEntry> = Vec::with_capacity(prop_files.len() + 1);
    for (file_name, raw) in prop_files {
        let base = file_name.strip_suffix(".properties").unwrap_or(&file_name);
        let palette = parse_properties(&raw)
            .unwrap_or_else(|e| panic!("Failed to compile color theme {file_name}: {e}"));
        let display_name = format_display_name(&file_name);
        let display_name_lower = display_name.to_lowercase();
        let is_dark = perceived_brightness(palette[257]) < 130;
        let license = licenses.get(base).cloned();

        themes.push(ThemeEntry {
            id: file_name,
            display_name,
            display_name_lower,
            is_default: false,
            is_dark,
            preview_19: preview_from_palette(&palette),
            raw_properties: raw,
            license,
        });
    }

    themes.sort_by(|a, b| a.display_name_lower.cmp(&b.display_name_lower));

    let default_preview = preview_from_palette(&DEFAULT_COLORSCHEME);
    let default_entry = ThemeEntry {
        id: "Default".to_string(),
        display_name: "Default (Catppuccin Mocha)".to_string(),
        display_name_lower: "default (catppuccin mocha)".to_string(),
        is_default: true,
        is_dark: true,
        preview_19: default_preview,
        raw_properties: "# Using default color theme.\n".to_string(),
        license: licenses.get("catppuccin-mocha").cloned(),
    };
    themes.insert(0, default_entry);

    let mut code = String::with_capacity(themes.len() * 512);
    code.push_str("pub struct BundledColorTheme {\n");
    code.push_str("    pub id: &'static str,\n");
    code.push_str("    pub id_lower: &'static str,\n");
    code.push_str("    pub display_name: &'static str,\n");
    code.push_str("    pub display_name_lower: &'static str,\n");
    code.push_str("    pub is_default: bool,\n");
    code.push_str("    pub is_dark: bool,\n");
    code.push_str("    pub preview_19: [u32; 19],\n");
    code.push_str("    pub raw_properties: &'static str,\n");
    code.push_str("    pub license: Option<&'static str>,\n");
    code.push_str("}\n\n");
    code.push_str("pub static BUNDLED_COLOR_THEMES: &[BundledColorTheme] = &[\n");

    for t in &themes {
        code.push_str("    BundledColorTheme {\n");
        code.push_str(&format!("        id: {},\n", escape_rust_str(&t.id)));
        code.push_str(&format!(
            "        id_lower: {},\n",
            escape_rust_str(&t.id.to_lowercase())
        ));
        code.push_str(&format!(
            "        display_name: {},\n",
            escape_rust_str(&t.display_name)
        ));
        code.push_str(&format!(
            "        display_name_lower: {},\n",
            escape_rust_str(&t.display_name_lower)
        ));
        code.push_str(&format!("        is_default: {},\n", t.is_default));
        code.push_str(&format!("        is_dark: {},\n", t.is_dark));
        code.push_str("        preview_19: [");
        for (idx, c) in t.preview_19.iter().enumerate() {
            if idx > 0 {
                code.push_str(", ");
            }
            code.push_str(&format!("0x{c:08x}"));
        }
        code.push_str("],\n");
        code.push_str(&format!(
            "        raw_properties: {},\n",
            escape_rust_str(&t.raw_properties)
        ));
        match &t.license {
            Some(lic) => code.push_str(&format!(
                "        license: Some({}),\n",
                escape_rust_str(lic)
            )),
            None => code.push_str("        license: None,\n"),
        }
        code.push_str("    },\n");
    }
    code.push_str("];\n");

    let out_dir = env::var("OUT_DIR").expect("OUT_DIR");
    let dest = Path::new(&out_dir).join("bundled_themes.rs");
    fs::write(&dest, code).expect("write bundled_themes.rs");
}
