use std::sync::atomic::Ordering;

use alacritty_terminal::grid::Dimensions;
use alacritty_terminal::index::{Column, Line};
use jni::objects::{
    JByteArray, JByteBuffer, JClass, JIntArray, JLongArray, JObject, JObjectArray, JString,
};
use jni::sys::{jboolean, jbyteArray, jint, jintArray, jlong, jobjectArray, jstring};
use jni::JNIEnv;

use super::{
    jni_catch, jstring_opt, jstring_vec, read_engine_state, register_session, session_get,
    string_class, to_jstring_or_null, unregister_session, with_engine, with_session, UiWaitGuard,
    MAX_TERM_COLS, MAX_TERM_ROWS,
};
use crate::selection::{
    expand_selection, find_link_or_path_at, get_hyperlink_at, get_screen_line_raw,
    get_screen_line_text, get_selected_text, get_transcript_tail_text, get_transcript_text,
    search_transcript,
};
use crate::session::NativeSession;
use crate::snapshot::{write_viewport_snapshot, write_viewport_snapshot_if_changed_no_expire};

fn with_jbyte_array_slice(
    env: &JNIEnv,
    handle: jlong,
    data: &JByteArray,
    offset: jint,
    len: jint,
    f: impl FnOnce(&NativeSession, &[u8]),
) {
    with_session(handle, (), |s| {
        if data.is_null() || len <= 0 || offset < 0 {
            return;
        }
        let Ok(arr_len) = env.get_array_length(data) else {
            let _ = env.exception_clear();
            return;
        };
        let arr_len = arr_len.max(0) as usize;
        let start = offset as usize;
        let end = start.saturating_add(len as usize).min(arr_len);
        if start >= end {
            return;
        }
        let slice_len = end - start;
        if slice_len <= 1024 {
            let mut stack = [0i8; 1024];
            if env
                .get_byte_array_region(data, start as jint, &mut stack[..slice_len])
                .is_ok()
            {
                let bytes = unsafe {
                    std::slice::from_raw_parts(stack.as_ptr().cast::<u8>(), slice_len)
                };
                f(s, bytes);
            } else {
                let _ = env.exception_clear();
            }
        } else {
            let mut heap = vec![0i8; slice_len];
            if env.get_byte_array_region(data, start as jint, &mut heap).is_ok() {
                let bytes = unsafe {
                    std::slice::from_raw_parts(heap.as_ptr().cast::<u8>(), slice_len)
                };
                f(s, bytes);
            } else {
                let _ = env.exception_clear();
            }
        }
    });
}

fn direct_buffer_mut<'a>(env: &JNIEnv, buf: &JByteBuffer) -> Option<&'a mut [u8]> {
    if buf.is_null() {
        return None;
    }
    let Ok(ptr) = env.get_direct_buffer_address(buf) else {
        let _ = env.exception_clear();
        return None;
    };
    let Ok(cap) = env.get_direct_buffer_capacity(buf) else {
        let _ = env.exception_clear();
        return None;
    };
    if ptr.is_null() || cap == 0 {
        return None;
    }
    Some(unsafe { std::slice::from_raw_parts_mut(ptr, cap) })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_createSession(
    mut env: JNIEnv,
    _cls: JClass,
    cmd: JString,
    cwd: JString,
    args: JObjectArray,
    env_vars: JObjectArray,
    cols: jint,
    rows: jint,
    cell_w: jint,
    cell_h: jint,
    transcript_rows: jint,
    wakeup_callback: JObject,
) -> jlong {
    jni_catch(0, || {
        let cmd_str = jstring_opt(&mut env, &cmd).unwrap_or_default();
        let cwd_str = jstring_opt(&mut env, &cwd).unwrap_or_default();
        let args_vec = if args.is_null() {
            Vec::new()
        } else {
            jstring_vec(&mut env, &args)
        };
        let env_vec = if env_vars.is_null() {
            Vec::new()
        } else {
            jstring_vec(&mut env, &env_vars)
        };

        let jvm = env.get_java_vm().ok();
        let cb_ref = if !wakeup_callback.is_null() {
            match env.new_global_ref(&wakeup_callback) {
                Ok(r) => Some(r),
                Err(_) => {
                    let _ = env.exception_clear();
                    None
                }
            }
        } else {
            None
        };

        match NativeSession::spawn(
            &cmd_str,
            &cwd_str,
            &args_vec,
            &env_vec,
            cols.clamp(2, MAX_TERM_COLS) as usize,
            rows.clamp(1, MAX_TERM_ROWS) as usize,
            cell_w.clamp(0, u16::MAX as i32) as u16,
            cell_h.clamp(0, u16::MAX as i32) as u16,
            transcript_rows.clamp(100, 50_000) as usize,
            jvm,
            cb_ref,
        ) {
            Ok(session) => register_session(session),
            Err(_) => 0,
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_createHeadlessSession(
    _env: JNIEnv,
    _cls: JClass,
    cols: jint,
    rows: jint,
    cell_w: jint,
    cell_h: jint,
    transcript_rows: jint,
) -> jlong {
    jni_catch(0, || {
        let session = NativeSession::new_headless(
            cols.clamp(2, MAX_TERM_COLS) as usize,
            rows.clamp(1, MAX_TERM_ROWS) as usize,
            cell_w.clamp(0, u16::MAX as i32) as u16,
            cell_h.clamp(0, u16::MAX as i32) as u16,
            transcript_rows.clamp(100, 50_000) as usize,
        );
        register_session(session)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_destroySession(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) {
    jni_catch((), || {
        if let Some(session) = unregister_session(handle) {
            session.destroy();
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getChildPid(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jint {
    with_session(handle, -1, |s| s.child_pid as jint)
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setForeground(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    foreground: jboolean,
) {
    with_session(handle, (), |s| s.set_foreground(foreground != 0));
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setDisplayFrameIntervalMs(
    _env: JNIEnv,
    _cls: JClass,
    interval_ms: jint,
) {
    if interval_ms > 0 {
        crate::session::set_fg_frame_interval_ms(interval_ms as u64);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_resize(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    cols: jint,
    rows: jint,
    cell_w: jint,
    cell_h: jint,
) {
    with_session(handle, (), |s| {
        let _wait = UiWaitGuard::new(s);
        s.resize(
            cols.clamp(2, MAX_TERM_COLS) as usize,
            rows.clamp(1, MAX_TERM_ROWS) as usize,
            cell_w.clamp(0, u16::MAX as i32) as u16,
            cell_h.clamp(0, u16::MAX as i32) as u16,
        );
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_resizeWithPty(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    cols: jint,
    rows: jint,
    cell_w: jint,
    cell_h: jint,
    notify_pty: jboolean,
) {
    with_session(handle, (), |s| {
        let _wait = UiWaitGuard::new(s);
        s.resize_with_pty(
            cols.clamp(2, MAX_TERM_COLS) as usize,
            rows.clamp(1, MAX_TERM_ROWS) as usize,
            cell_w.clamp(0, u16::MAX as i32) as u16,
            cell_h.clamp(0, u16::MAX as i32) as u16,
            notify_pty != 0,
        );
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_reset(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) {
    with_engine(handle, (), false, |eng| eng.reset());
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_writeToPty(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    data: JByteArray,
    offset: jint,
    len: jint,
) {
    with_jbyte_array_slice(&env, handle, &data, offset, len, |s, bytes| {
        s.write_to_pty(bytes);
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_appendDirect(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    data: JByteArray,
    offset: jint,
    len: jint,
) {
    with_jbyte_array_slice(&env, handle, &data, offset, len, |s, bytes| {
        s.append_direct(bytes);
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_drainPtyWrites(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jbyteArray {
    with_session(handle, std::ptr::null_mut(), |s| {
        let bytes = s.drain_pty_writes();
        if bytes.is_empty() {
            return std::ptr::null_mut();
        }
        match env.byte_array_from_slice(&bytes) {
            Ok(a) => a.into_raw(),
            Err(_) => {
                let _ = env.exception_clear();
                std::ptr::null_mut()
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_paste(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    text: JString,
) {
    with_session(handle, (), |s| {
        if let Some(raw) = jstring_opt(&mut env, &text) {
            let bytes = s.engine.lock().paste_bytes(&raw);
            s.write_to_pty(&bytes);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_sendMouseEvent(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    button: jint,
    x: jint,
    y: jint,
    pressed: jboolean,
) {
    with_session(handle, (), |s| {
        let encoded = s
            .engine
            .lock()
            .encode_mouse_event(button, x, y, pressed != 0);
        if let Some(bytes) = encoded {
            s.write_to_pty(&bytes);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_sendMouseEventRepeated(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    button: jint,
    x: jint,
    y: jint,
    pressed: jboolean,
    count: jint,
) {
    with_session(handle, (), |s| {
        if count <= 0 {
            return;
        }
        let encoded = s.engine.lock().encode_mouse_event_repeated(
            button,
            x,
            y,
            pressed != 0,
            count as usize,
        );
        if let Some(bytes) = encoded {
            s.write_to_pty(&bytes);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_syncState(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    out_state: JIntArray,
) {
    with_session(handle, (), |s| {
        if out_state.is_null() {
            return;
        }
        let Ok(arr_len) = env.get_array_length(&out_state) else {
            let _ = env.exception_clear();
            return;
        };
        let n = (arr_len.max(0) as usize).min(8);
        if n == 0 {
            return;
        }
        let state = {
            let eng = s.engine.lock();
            read_engine_state(&eng)
        };
        if env.set_int_array_region(&out_state, 0, &state[..n]).is_err() {
            let _ = env.exception_clear();
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_trimMemory(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    aggressive: jboolean,
) {
    with_session(handle, (), |s| s.trim_memory(aggressive != 0));
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setTopRow(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    top_row: jint,
) -> jint {
    with_engine(handle, top_row, true, |eng| {
        eng.set_top_row(top_row);
        eng.top_row()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getTopRow(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jint {
    with_engine(handle, 0, false, |eng| eng.top_row())
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_scrollDisplay(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    delta_rows: jint,
) -> jint {
    with_engine(handle, 0, true, |eng| {
        eng.scroll_display(delta_rows);
        eng.top_row()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getScrollCounter(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jint {
    with_engine(handle, 0, false, |eng| eng.scroll_counter)
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_clearScrollCounter(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) {
    with_engine(handle, (), false, |eng| eng.clear_scroll_counter());
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_toggleAutoScrollDisabled(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jboolean {
    with_engine(handle, 0, false, |eng| {
        eng.toggle_auto_scroll_disabled() as jboolean
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setCursorBlinkingEnabled(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    enabled: jboolean,
) -> jint {
    with_engine(handle, 0, false, |eng| {
        eng.set_cursor_blinking_enabled(enabled != 0);
        read_engine_state(eng)[5]
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setCursorBlinkState(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    visible: jboolean,
) -> jint {
    with_engine(handle, 0, false, |eng| {
        eng.set_cursor_blink_state(visible != 0);
        read_engine_state(eng)[5]
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setCursorStyle(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    style_code: jint,
    clear_override: jboolean,
) -> jint {
    with_engine(handle, 0, false, |eng| {
        eng.set_cursor_style_code(style_code, clear_override != 0)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setTranscriptRows(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    transcript_rows: jint,
) {
    with_engine(handle, (), false, |eng| {
        eng.set_transcript_rows(transcript_rows.clamp(100, 50_000) as usize);
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setPaletteColors(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    colors: JIntArray,
) {
    with_session(handle, (), |s| {
        if colors.is_null() {
            return;
        }
        let Ok(arr_len) = env.get_array_length(&colors) else {
            let _ = env.exception_clear();
            return;
        };
        if arr_len < 259 {
            return;
        }
        let mut tmp = [0i32; 259];
        if env.get_int_array_region(&colors, 0, &mut tmp).is_ok() {
            let mut argb = [0u32; 259];
            for i in 0..259 {
                argb[i] = tmp[i] as u32;
            }
            s.engine.lock().set_base_palette(&argb);
        } else {
            let _ = env.exception_clear();
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getPaletteColors(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    out_colors: JIntArray,
) {
    with_session(handle, (), |s| {
        if out_colors.is_null() {
            return;
        }
        let Ok(arr_len) = env.get_array_length(&out_colors) else {
            let _ = env.exception_clear();
            return;
        };
        let n = (arr_len.max(0) as usize).min(259);
        if n == 0 {
            return;
        }
        let merged = s.engine.lock().merged_palette;
        let mut tmp = [0i32; 259];
        for i in 0..n {
            tmp[i] = merged[i] as i32;
        }
        if env.set_int_array_region(&out_colors, 0, &tmp[..n]).is_err() {
            let _ = env.exception_clear();
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_fillSnapshot(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    direct_buf: JByteBuffer,
) -> jint {
    with_session(handle, 0, |s| {
        let Some(slice) = direct_buffer_mut(&env, &direct_buf) else {
            return 0;
        };
        let (expired, res) = {
            let _wait = UiWaitGuard::new(s);
            let mut eng = s.engine.lock();
            let expired = eng.expire_sync_update_if_needed();
            (expired, write_viewport_snapshot(&mut eng, slice))
        };
        if expired {
            s.flush_pty_writes();
        }
        match res {
            Ok(written) => {
                if written > i32::MAX as usize { 0 } else { written as jint }
            }
            Err(needed) => {
                if needed > i32::MAX as usize { 0 } else { -(needed as jint) }
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_fillSnapshotVersioned(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    direct_buf: JByteBuffer,
    known_version: jlong,
    out_version1: JLongArray,
) -> jint {
    with_session(handle, 0, |s| {
        if direct_buf.is_null() {
            return 0;
        }
        let known_u64 = known_version as u64;
        if known_u64 != 0
            && !s.sync_active.load(Ordering::Acquire)
            && s.snapshot_version.load(Ordering::Acquire) == known_u64
        {
            return 1;
        }
        let Some(slice) = direct_buffer_mut(&env, &direct_buf) else {
            return 0;
        };
        let (expired, res) = {
            let _wait = UiWaitGuard::new(s);
            let mut eng = s.engine.lock();
            let expired = eng.expire_sync_update_if_needed();
            (
                expired,
                write_viewport_snapshot_if_changed_no_expire(&mut eng, slice, known_u64),
            )
        };
        if expired {
            s.flush_pty_writes();
        }
        match res {
            Ok(None) => 1,
            Ok(Some((written, ver))) => {
                if written > i32::MAX as usize {
                    return 0;
                }
                if !out_version1.is_null() {
                    let len = match env.get_array_length(&out_version1) {
                        Ok(l) => l,
                        Err(_) => {
                            let _ = env.exception_clear();
                            0
                        }
                    };
                    if len >= 1 {
                        let v = [ver as jlong];
                        if env.set_long_array_region(&out_version1, 0, &v).is_err() {
                            let _ = env.exception_clear();
                        }
                    }
                }
                written as jint
            },
            Err(needed) => {
                if needed > i32::MAX as usize { 0 } else { -(needed as jint) }
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getVisiblePlacements(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    out_ints: JIntArray,
) -> jint {
    with_session(handle, 0, |s| {
        let mut ints = {
            let _wait = UiWaitGuard::new(s);
            let mut eng = s.engine.lock();
            let mut v = std::mem::take(&mut eng.visible_placements_scratch);
            eng.graphics.collect_visible_placements(
                eng.is_alt_screen(),
                eng.viewport_abs_top(),
                eng.rows as i32,
                &mut v,
            );
            v
        };
        let len = ints.len();
        let ret = if len == 0 || len > i32::MAX as usize {
            0
        } else if out_ints.is_null() {
            -(len as jint)
        } else {
            let arr_len = match env.get_array_length(&out_ints) {
                Ok(l) => l.max(0) as usize,
                Err(_) => {
                    let _ = env.exception_clear();
                    0
                }
            };
            if arr_len < len {
                -(len as jint)
            } else {
                if env.set_int_array_region(&out_ints, 0, &ints).is_err() {
                    let _ = env.exception_clear();
                }
                len as jint
            }
        };
        ints.clear();
        if ints.capacity() > 0 {
            let mut eng = s.engine.lock();
            if eng.visible_placements_scratch.capacity() < ints.capacity() {
                eng.visible_placements_scratch = ints;
            }
        }
        ret
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_copyImagePixels(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    image_id: jint,
    direct_buf: JByteBuffer,
    out_meta4: JIntArray,
) -> jint {
    with_session(handle, 0, |s| {
        let Some(slice) = direct_buffer_mut(&env, &direct_buf) else {
            return 0;
        };
        let img_opt = {
            let _wait = UiWaitGuard::new(s);
            let mut eng = s.engine.lock();
            eng.graphics.get_image_bytes_arc(image_id as u32)
        };
        let Some((fmt, w, h, arc_bytes)) = img_opt else {
            return 0;
        };
        let len = arc_bytes.len();
        if len > i32::MAX as usize {
            return 0;
        }
        if slice.len() < len {
            return -(len as jint);
        }
        slice[..len].copy_from_slice(&arc_bytes);
        if !out_meta4.is_null() {
            let arr_len = match env.get_array_length(&out_meta4) {
                Ok(l) => l.max(0) as usize,
                Err(_) => {
                    let _ = env.exception_clear();
                    0
                }
            };
            let meta = [fmt, w as i32, h as i32, len as i32];
            let n = arr_len.min(meta.len());
            if n > 0 && env.set_int_array_region(&out_meta4, 0, &meta[..n]).is_err() {
                let _ = env.exception_clear();
            }
        }
        len as jint
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getSelectedText(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    x1: jint,
    y1: jint,
    x2: jint,
    y2: jint,
    block_mode: jboolean,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let txt = {
            let eng = s.engine.lock();
            get_selected_text(&eng, x1, y1, x2, y2, block_mode != 0)
        };
        to_jstring_or_null(&mut env, &txt)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getTranscriptText(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    lines_joined: jboolean,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let txt = {
            let eng = s.engine.lock();
            get_transcript_text(&eng, lines_joined != 0)
        };
        to_jstring_or_null(&mut env, &txt)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getTranscriptTailText(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    max_lines: jint,
    lines_joined: jboolean,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let txt = {
            let eng = s.engine.lock();
            get_transcript_tail_text(&eng, max_lines.max(1) as usize, lines_joined != 0)
        };
        to_jstring_or_null(&mut env, &txt)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getSnapshotVersion(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jlong {
    with_session(handle, 0, |s| {
        s.snapshot_version.load(Ordering::Acquire) as jlong
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getHyperlinkAt(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    col: jint,
    row: jint,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let link = {
            let eng = s.engine.lock();
            get_hyperlink_at(&eng, col, row)
        };
        match link {
            Some(l) => to_jstring_or_null(&mut env, &l),
            None => std::ptr::null_mut(),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_expandSelection(
    env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    col: jint,
    row: jint,
    mode: jint,
) -> jintArray {
    jni_catch(std::ptr::null_mut(), || {
        let bounds = if let Some(s) = session_get(handle) {
            let eng = s.engine.lock();
            expand_selection(&eng, col, row, mode)
        } else {
            [col, row, col, row]
        };
        let Ok(arr) = env.new_int_array(4) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        if env.set_int_array_region(&arr, 0, &bounds).is_err() {
            let _ = env.exception_clear();
        }
        arr.into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_searchTranscript(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    query: JString,
    case_sensitive: jboolean,
    use_regex: jboolean,
    max_matches: jint,
) -> jintArray {
    jni_catch(std::ptr::null_mut(), || {
        let Some(q) = jstring_opt(&mut env, &query) else {
            return std::ptr::null_mut();
        };
        if q.is_empty() || max_matches <= 0 {
            return std::ptr::null_mut();
        }
        let matches = if let Some(s) = session_get(handle) {
            let eng = s.engine.lock();
            search_transcript(
                &eng,
                &q,
                case_sensitive != 0,
                use_regex != 0,
                max_matches.min(10_000) as usize,
            )
        } else {
            Vec::new()
        };
        if matches.is_empty() {
            return std::ptr::null_mut();
        }
        let Ok(arr) = env.new_int_array(matches.len() as i32) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        if env.set_int_array_region(&arr, 0, &matches).is_err() {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        }
        arr.into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_detectLinkOrPathAt(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    col: jint,
    row: jint,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let found = {
            let eng = s.engine.lock();
            find_link_or_path_at(&eng, col, row)
        };
        match found {
            Some(t) => {
                let packed = format!(
                    "{}\n{}\n{}\n{}\n{}\n{}",
                    t.kind, t.target, t.start_col, t.start_row, t.end_col, t.end_row
                );
                to_jstring_or_null(&mut env, &packed)
            },
            None => std::ptr::null_mut(),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getScreenLineText(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    row: jint,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let txt = {
            let eng = s.engine.lock();
            get_screen_line_text(&eng, row)
        };
        to_jstring_or_null(&mut env, &txt)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getCellStyle(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    col: jint,
    row: jint,
) -> jlong {
    with_engine(handle, 0, false, |eng| {
        let grid = eng.term.grid();
        let min_row = -(grid.history_size() as i32);
        let max_row = (grid.screen_lines() as i32) - 1;
        if col < 0 || col >= grid.columns() as i32 || row < min_row || row > max_row {
            return 0;
        }
        let cell = &grid[Line(row)][Column(col as usize)];
        eng.encode_text_style(cell)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getTitle(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let title = s.events.lock().current_title.clone();
        if title.is_empty() {
            return std::ptr::null_mut();
        }
        to_jstring_or_null(&mut env, &title)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_killProcess(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
) {
    with_session(handle, (), |s| s.kill_running_child());
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_isLineWrapped(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    row: jint,
) -> jboolean {
    with_engine(handle, 0, false, |eng| {
        let grid = eng.term.grid();
        let cols = grid.columns();
        let min_row = -(grid.history_size() as i32);
        let max_row = (grid.screen_lines() as i32) - 1;
        if cols == 0 || row < min_row || row > max_row {
            return 0;
        }
        let wrapped = grid[Line(row)][Column(cols - 1)]
            .flags
            .contains(alacritty_terminal::term::cell::Flags::WRAPLINE);
        wrapped as jboolean
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_getScreenLineRaw(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    row: jint,
) -> jstring {
    with_session(handle, std::ptr::null_mut(), |s| {
        let txt = {
            let eng = s.engine.lock();
            get_screen_line_raw(&eng, row)
        };
        to_jstring_or_null(&mut env, &txt)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_pollEvents(
    mut env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    out_stats: JIntArray,
) -> jobjectArray {
    with_session(handle, std::ptr::null_mut(), |s| {
        let (
            cols,
            rows,
            c_col,
            c_row,
            c_style,
            mode_flags,
            hist_rows,
            top_row,
            scroll_counter,
            dirty,
            bells,
            colors_dirty,
            blink_changed,
            has_exit,
            exit_code,
            progress_state,
            progress_value,
            title_opt,
            clip_opt,
            osc7_opt,
            notif_opt,
        ) = {
            use std::sync::atomic::Ordering;

            let _wait = UiWaitGuard::new(s);
            let eng = s.engine.lock();
            let mut ev = s.events.lock();
            let dirty = s.flags.screen_dirty.swap(false, Ordering::SeqCst);
            let colors_dirty = s.flags.colors_dirty.swap(false, Ordering::AcqRel);
            let bells = s.flags.bell_count.swap(0, Ordering::Relaxed) as i32;
            s.flags.urgent_dirty.store(false, Ordering::Release);
            s.flags.metadata_dirty.store(false, Ordering::Release);
            let state = read_engine_state(&eng);
            let scroll_counter = eng.scroll_counter;
            let blink_changed = match ev.cursor_blinking.take() {
                Some(true) => 1,
                Some(false) => 0,
                None => -1,
            };
            let (has_exit, exit_code) = match ev.exit_status.take() {
                Some(code) => (1, code),
                None => (0, 0),
            };
            let progress_state = ev.progress_state as i32;
            let progress_value = ev.progress_value as i32;
            let title_opt = ev.title.take();
            let clip_opt = ev.clipboard_text.take();
            let osc7_opt = ev.osc7_cwd.take();
            let notif_opt = ev.notification.take();
            s.flags.wakeup_in_flight.store(false, Ordering::SeqCst);
            (
                state[0], state[1], state[2], state[3], state[4], state[5], state[6], state[7],
                scroll_counter, dirty, bells, colors_dirty, blink_changed, has_exit, exit_code,
                progress_state, progress_value,
                title_opt, clip_opt, osc7_opt, notif_opt,
            )
        };

        if !out_stats.is_null() {
            let stats = [
                dirty as i32,
                bells,
                colors_dirty as i32,
                blink_changed,
                has_exit,
                exit_code,
                cols,
                rows,
                c_col,
                c_row,
                c_style,
                mode_flags,
                hist_rows,
                top_row,
                scroll_counter,
                progress_state,
                progress_value,
            ];
            let arr_len = match env.get_array_length(&out_stats) {
                Ok(l) => l.max(0) as usize,
                Err(_) => {
                    let _ = env.exception_clear();
                    0
                }
            };
            let n = arr_len.min(stats.len());
            if n > 0 && env.set_int_array_region(&out_stats, 0, &stats[..n]).is_err() {
                let _ = env.exception_clear();
            }
        }

        if title_opt.is_none() && clip_opt.is_none() && osc7_opt.is_none() && notif_opt.is_none() {
            return std::ptr::null_mut();
        }

        let Some(str_cls) = string_class(&mut env) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        let Ok(arr) = env.new_object_array(5, str_cls, JObject::null()) else {
            let _ = env.exception_clear();
            return std::ptr::null_mut();
        };
        let (notif_title_opt, notif_body_opt) = match notif_opt {
            Some((t, b)) => (Some(t), Some(b)),
            None => (None, None),
        };
        for (idx, maybe_text) in [
            (0, title_opt),
            (1, clip_opt),
            (2, osc7_opt),
            (3, notif_title_opt),
            (4, notif_body_opt),
        ] {
            if let Some(text) = maybe_text {
                match env.new_string(text) {
                    Ok(js) => {
                        if env.set_object_array_element(&arr, idx, &js).is_err() {
                            let _ = env.exception_clear();
                        }
                        let _ = env.delete_local_ref(js);
                    }
                    Err(_) => {
                        let _ = env.exception_clear();
                    }
                }
            }
        }
        arr.into_raw()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_jumpToPrompt(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    current_top_row: jint,
    direction: jint,
) -> jint {
    with_engine(handle, i32::MIN, false, |eng| {
        eng.jump_to_prompt(current_top_row, direction).unwrap_or(i32::MIN)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_NativeTerminal_setBoldAsBright(
    _env: JNIEnv,
    _cls: JClass,
    handle: jlong,
    enabled: jboolean,
) {
    with_engine(handle, (), false, |eng| {
        eng.set_bold_as_bright(enabled != 0);
    });
}
