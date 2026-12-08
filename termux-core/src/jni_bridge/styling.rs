use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray, JLongArray, JObject, JString};
use jni::sys::{jboolean, jint, jlong, jobjectArray, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use super::{jni_catch, jstring_opt, string_class, to_jstring_or_null};
use crate::font_metrics;
use crate::styling;

fn write_palette_to_jint_array(env: &mut JNIEnv, out: &JIntArray, palette: &[u32; 259]) -> bool {
    if out.is_null() {
        return false;
    }
    let Ok(arr_len) = env.get_array_length(out) else {
        let _ = env.exception_clear();
        return false;
    };
    let n = (arr_len.max(0) as usize).min(259);
    if n == 0 {
        return false;
    }
    let mut tmp = [0i32; 259];
    for i in 0..n {
        tmp[i] = palette[i] as i32;
    }
    if env.set_int_array_region(out, 0, &tmp[..n]).is_ok() {
        true
    } else {
        let _ = env.exception_clear();
        false
    }
}

fn write_floats_to_jfloat_array(env: &JNIEnv, out: &JFloatArray, values: &[f32]) -> jboolean {
    let len = match env.get_array_length(out) {
        Ok(l) => l.max(0) as usize,
        Err(_) => {
            let _ = env.exception_clear();
            return JNI_FALSE;
        }
    };
    let copy_len = len.min(values.len());
    if copy_len > 0 {
        if env.set_float_array_region(out, 0, &values[..copy_len]).is_ok() {
            JNI_TRUE
        } else {
            let _ = env.exception_clear();
            JNI_FALSE
        }
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_getColorGeneration(
    _env: JNIEnv,
    _cls: JClass,
) -> jlong {
    styling::get_color_generation()
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_getFontGeneration(
    _env: JNIEnv,
    _cls: JClass,
) -> jlong {
    styling::get_font_generation()
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_getColorThemeCount(
    _env: JNIEnv,
    _cls: JClass,
) -> jint {
    styling::BUNDLED_COLOR_THEMES.len() as jint
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_loadActivePalette(
    mut env: JNIEnv,
    _cls: JClass,
    termux_dir: JString,
    out_argb259: JIntArray,
) -> jboolean {
    jni_catch(JNI_FALSE, || {
        if out_argb259.is_null() {
            return JNI_FALSE;
        }
        let palette = match jstring_opt(&mut env, &termux_dir) {
            Some(dir) => styling::load_active_palette(std::path::Path::new(&dir)),
            None => styling::default_termux_palette(),
        };
        if write_palette_to_jint_array(&mut env, &out_argb259, &palette) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_parseColorPalette(
    mut env: JNIEnv,
    _cls: JClass,
    content: JString,
    out_argb259: JIntArray,
) -> jboolean {
    jni_catch(JNI_FALSE, || {
        if out_argb259.is_null() {
            return JNI_FALSE;
        }
        let Some(text) = jstring_opt(&mut env, &content) else {
            return JNI_FALSE;
        };
        let Ok(palette) = styling::parse_properties_to_palette(&text) else {
            return JNI_FALSE;
        };
        if write_palette_to_jint_array(&mut env, &out_argb259, &palette) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_queryColorThemes(
    mut env: JNIEnv,
    _cls: JClass,
    query: JString,
    filter_mode: jint,
    out_flat_ints: JIntArray,
) -> jobjectArray {
    jni_catch(std::ptr::null_mut(), || {
        let q = jstring_opt(&mut env, &query).unwrap_or_default();
        let matches = styling::query_color_themes(&q, filter_mode);

        if !out_flat_ints.is_null() && !matches.is_empty() {
            let cap = env.get_array_length(&out_flat_ints).unwrap_or(0).max(0) as usize;
            let stride = 22usize;
            let fit_count = matches.len().min(cap / stride);
            if fit_count > 0 {
                let mut flat = Vec::with_capacity(fit_count * stride);
                for theme in &matches[..fit_count] {
                    flat.push(theme.is_default as i32);
                    flat.push(theme.is_dark as i32);
                    flat.push(theme.license.is_some() as i32);
                    for &c in &theme.preview_19 {
                        flat.push(c as i32);
                    }
                }
                if env.set_int_array_region(&out_flat_ints, 0, &flat).is_err() {
                    let _ = env.exception_clear();
                }
            }
        }

        let Some(str_cls) = string_class(&mut env) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        let Ok(arr) = env.new_object_array((matches.len() * 2) as i32, str_cls, JObject::null()) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        for (i, theme) in matches.iter().enumerate() {
            for (slot, val) in [(i * 2, theme.id), (i * 2 + 1, theme.display_name)] {
                match env.new_string(val) {
                    Ok(js) => {
                        let err = env.set_object_array_element(&arr, slot as i32, &js).is_err();
                        let _ = env.delete_local_ref(js);
                        if err {
                            let _ = env.exception_clear();
                            return arr.into_raw();
                        }
                    }
                    Err(_) => {
                        let _ = env.exception_clear();
                        return arr.into_raw();
                    }
                }
            }
        }
        arr.into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_getColorThemeLicense(
    mut env: JNIEnv,
    _cls: JClass,
    theme_id: JString,
) -> jstring {
    jni_catch(std::ptr::null_mut(), || {
        let Some(id) = jstring_opt(&mut env, &theme_id) else {
            return std::ptr::null_mut();
        };
        match styling::get_color_license(&id) {
            Some(lic) => to_jstring_or_null(&mut env, lic),
            None => std::ptr::null_mut(),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_detectActiveColorId(
    mut env: JNIEnv,
    _cls: JClass,
    termux_dir: JString,
) -> jstring {
    jni_catch(std::ptr::null_mut(), || {
        let dir = jstring_opt(&mut env, &termux_dir).unwrap_or_default();
        let active = styling::detect_active_color_id(std::path::Path::new(&dir));
        to_jstring_or_null(&mut env, &active)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_applyColorTheme(
    mut env: JNIEnv,
    _cls: JClass,
    termux_dir: JString,
    theme_id: JString,
    out_argb259: JIntArray,
) -> jstring {
    jni_catch(std::ptr::null_mut(), || {
        let Some(dir) = jstring_opt(&mut env, &termux_dir) else {
            return to_jstring_or_null(&mut env, "Missing termuxDir");
        };
        let Some(id) = jstring_opt(&mut env, &theme_id) else {
            return to_jstring_or_null(&mut env, "Missing themeId");
        };

        match styling::apply_color_theme(std::path::Path::new(&dir), &id) {
            Ok(palette) => {
                let _ = write_palette_to_jint_array(&mut env, &out_argb259, &palette);
                std::ptr::null_mut()
            }
            Err(err) => to_jstring_or_null(&mut env, &err),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_inspectFontState(
    mut env: JNIEnv,
    _cls: JClass,
    termux_dir: JString,
    out_meta3: JLongArray,
) -> jobjectArray {
    jni_catch(std::ptr::null_mut(), || {
        let dir = jstring_opt(&mut env, &termux_dir).unwrap_or_default();
        let state = styling::inspect_font_state(std::path::Path::new(&dir));

        if !out_meta3.is_null() {
            let meta: [jlong; 3] = [
                state.signature as jlong,
                state.has_custom_font as jlong,
                state.is_variable_font as jlong,
            ];
            let arr_len = env.get_array_length(&out_meta3).unwrap_or(0).max(0) as usize;
            let n = arr_len.min(meta.len());
            if n > 0 && env.set_long_array_region(&out_meta3, 0, &meta[..n]).is_err() {
                let _ = env.exception_clear();
            }
        }

        let Some(str_cls) = string_class(&mut env) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        let Ok(arr) = env.new_object_array(5, str_cls, JObject::null()) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        let slots = [
            state.regular_path,
            state.bold_path,
            state.italic_path,
            state.bold_italic_path,
            state.thin_path,
        ];
        for (idx, maybe_path) in slots.iter().enumerate() {
            if let Some(p) = maybe_path {
                match env.new_string(p) {
                    Ok(js) => {
                        if env.set_object_array_element(&arr, idx as i32, &js).is_err() {
                            let _ = env.exception_clear();
                            let _ = env.delete_local_ref(js);
                            break;
                        }
                        let _ = env.delete_local_ref(js);
                    }
                    Err(_) => {
                        let _ = env.exception_clear();
                        break;
                    }
                }
            }
        }
        arr.into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_detectActiveFontId(
    mut env: JNIEnv,
    _cls: JClass,
    termux_dir: JString,
) -> jstring {
    jni_catch(std::ptr::null_mut(), || {
        let dir = jstring_opt(&mut env, &termux_dir).unwrap_or_default();
        let active = styling::detect_active_font_id(std::path::Path::new(&dir));
        to_jstring_or_null(&mut env, &active)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_applyFontFiles(
    mut env: JNIEnv,
    _cls: JClass,
    termux_dir: JString,
    font_id: JString,
    regular: JByteArray,
    bold: JByteArray,
    italic: JByteArray,
    bold_italic: JByteArray,
    thin: JByteArray,
) -> jstring {
    jni_catch(std::ptr::null_mut(), || {
        let Some(dir) = jstring_opt(&mut env, &termux_dir) else {
            return to_jstring_or_null(&mut env, "Missing termuxDir");
        };
        let Some(id) = jstring_opt(&mut env, &font_id) else {
            return to_jstring_or_null(&mut env, "Missing fontId");
        };

        let convert_opt = |env: &mut JNIEnv, arr: &JByteArray| -> Option<Vec<u8>> {
            if arr.is_null() {
                return None;
            }
            match env.convert_byte_array(arr) {
                Ok(v) => Some(v),
                Err(_) => {
                    let _ = env.exception_clear();
                    None
                }
            }
        };

        let reg_bytes = convert_opt(&mut env, &regular);
        let bold_bytes = convert_opt(&mut env, &bold);
        let italic_bytes = convert_opt(&mut env, &italic);
        let bold_italic_bytes = convert_opt(&mut env, &bold_italic);
        let thin_bytes = convert_opt(&mut env, &thin);

        match styling::apply_font_files(
            std::path::Path::new(&dir),
            &id,
            reg_bytes.as_deref(),
            bold_bytes.as_deref(),
            italic_bytes.as_deref(),
            bold_italic_bytes.as_deref(),
            thin_bytes.as_deref(),
        ) {
            Ok(()) => std::ptr::null_mut(),
            Err(err) => to_jstring_or_null(&mut env, &err),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_formatDisplayName(
    mut env: JNIEnv,
    _cls: JClass,
    file_name: JString,
) -> jstring {
    jni_catch(std::ptr::null_mut(), || {
        let Some(name) = jstring_opt(&mut env, &file_name) else {
            return std::ptr::null_mut();
        };
        let formatted = styling::format_display_name(&name);
        to_jstring_or_null(&mut env, &formatted)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_loadFontMetricsFromFile(
    mut env: JNIEnv,
    _cls: JClass,
    font_path: JString,
    signature: jlong,
    out_profile198: JFloatArray,
) -> jboolean {
    jni_catch(JNI_FALSE, || {
        if out_profile198.is_null() {
            return JNI_FALSE;
        }
        let Some(path) = jstring_opt(&mut env, &font_path) else {
            return JNI_FALSE;
        };
        let mut buf = [0.0f32; 198];
        if !font_metrics::load_from_file(std::path::Path::new(&path), signature as u64, &mut buf) {
            return JNI_FALSE;
        }
        write_floats_to_jfloat_array(&env, &out_profile198, &buf)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_loadFontMetricsFromBytes(
    env: JNIEnv,
    _cls: JClass,
    font_bytes: JByteArray,
    signature: jlong,
    out_profile198: JFloatArray,
) -> jboolean {
    jni_catch(JNI_FALSE, || {
        if font_bytes.is_null() || out_profile198.is_null() {
            return JNI_FALSE;
        }
        let mut buf = [0.0f32; 198];
        if font_metrics::is_signature_loaded(signature as u64, &mut buf) {
            return write_floats_to_jfloat_array(&env, &out_profile198, &buf);
        }
        let Ok(bytes) = env.convert_byte_array(&font_bytes) else {
            let _ = env.exception_clear();
            return JNI_FALSE;
        };
        if !font_metrics::load_from_bytes(bytes, signature as u64, &mut buf) {
            return JNI_FALSE;
        }
        write_floats_to_jfloat_array(&env, &out_profile198, &buf)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_clearFontMetrics(
    _env: JNIEnv,
    _cls: JClass,
) {
    jni_catch((), font_metrics::clear_active_font);
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeStyling_computeGlyphConstraint(
    env: JNIEnv,
    _cls: JClass,
    code_point: jint,
    w_cols: jint,
    out_constraint8: JFloatArray,
) -> jboolean {
    jni_catch(JNI_FALSE, || {
        if out_constraint8.is_null() || code_point < 0 {
            return JNI_FALSE;
        }
        let mut buf = [0.0f32; 8];
        if !font_metrics::compute_glyph_constraint(
            code_point as u32,
            w_cols.clamp(1, u8::MAX as i32) as u8,
            &mut buf,
        ) {
            return JNI_FALSE;
        }
        write_floats_to_jfloat_array(&env, &out_constraint8, &buf)
    })
}
