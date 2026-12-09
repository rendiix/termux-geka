use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, OnceLock};

use jni::objects::{GlobalRef, JClass, JObjectArray, JString};
use jni::sys::{jlong, jstring};
use jni::JNIEnv;
use parking_lot::RwLock;

use crate::engine::TerminalEngine;
use crate::session::NativeSession;

pub mod styling;
pub mod terminal;

static JAVA_LANG_STRING_CLASS: OnceLock<GlobalRef> = OnceLock::new();

pub(super) fn string_class<'a>(env: &mut JNIEnv<'a>) -> Option<&'a JClass<'a>> {
    let global = if let Some(g) = JAVA_LANG_STRING_CLASS.get() {
        g
    } else {
        let cls = env.find_class("java/lang/String").ok()?;
        let global_ref = env.new_global_ref(&cls).ok()?;
        let _ = env.delete_local_ref(cls);
        let _ = JAVA_LANG_STRING_CLASS.set(global_ref);
        JAVA_LANG_STRING_CLASS.get()?
    };
    Some(<&JClass>::from(global.as_obj()))
}

pub(super) const MAX_TERM_COLS: i32 = 2048;
pub(super) const MAX_TERM_ROWS: i32 = 2048;

static NEXT_HANDLE_ID: AtomicU64 = AtomicU64::new(1);
static SESSIONS: OnceLock<RwLock<HashMap<u64, Arc<NativeSession>>>> = OnceLock::new();

fn session_registry() -> &'static RwLock<HashMap<u64, Arc<NativeSession>>> {
    SESSIONS.get_or_init(|| RwLock::new(HashMap::new()))
}

pub(super) fn register_session(session: NativeSession) -> jlong {
    let id = NEXT_HANDLE_ID.fetch_add(1, Ordering::Relaxed);
    let id = if id == 0 {
        NEXT_HANDLE_ID.fetch_add(1, Ordering::Relaxed)
    } else {
        id
    };
    session_registry().write().insert(id, Arc::new(session));
    id as jlong
}

pub(super) fn session_get(handle: jlong) -> Option<Arc<NativeSession>> {
    if handle <= 0 {
        return None;
    }
    session_registry().read().get(&(handle as u64)).cloned()
}

pub(super) fn unregister_session(handle: jlong) -> Option<Arc<NativeSession>> {
    if handle <= 0 {
        return None;
    }
    session_registry().write().remove(&(handle as u64))
}

pub(super) struct UiWaitGuard<'a>(&'a NativeSession);

impl<'a> UiWaitGuard<'a> {
    pub(super) fn new(session: &'a NativeSession) -> Self {
        session.ui_waiting.fetch_add(1, Ordering::AcqRel);
        Self(session)
    }
}

impl Drop for UiWaitGuard<'_> {
    fn drop(&mut self) {
        self.0.ui_waiting.fetch_sub(1, Ordering::AcqRel);
    }
}

pub(super) fn jni_catch<T>(default: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(default)
}

pub(super) fn with_session<T: Copy>(
    handle: jlong,
    default: T,
    f: impl FnOnce(&NativeSession) -> T,
) -> T {
    jni_catch(default, || {
        let Some(s) = session_get(handle) else {
            return default;
        };
        f(&s)
    })
}

pub(super) fn with_engine<T: Copy>(
    handle: jlong,
    default: T,
    ui_priority: bool,
    f: impl FnOnce(&mut TerminalEngine) -> T,
) -> T {
    with_session(handle, default, |s| {
        let _wait = ui_priority.then(|| UiWaitGuard::new(s));
        let mut eng = s.engine.lock();
        f(&mut eng)
    })
}

pub(super) fn read_engine_state(eng: &TerminalEngine) -> [i32; 8] {
    let mode_flags: i32 = (eng.should_cursor_be_visible() as i32)
        | ((eng.is_alt_screen() as i32) << 1)
        | ((eng.reverse_video as i32) << 2)
        | ((eng.is_mouse_tracking() as i32) << 3)
        | ((eng.is_app_cursor() as i32) << 4)
        | ((eng.is_app_keypad() as i32) << 5)
        | ((eng.is_bracketed_paste() as i32) << 6)
        | ((eng.auto_scroll_disabled as i32) << 7)
        | ((eng.is_cursor_enabled() as i32) << 8)
        | ((eng.is_focus_reporting() as i32) << 9)
        | (((eng.kitty_keyboard_flags() & 0x1F) as i32) << 10);
    [
        eng.cols as i32,
        eng.rows as i32,
        eng.cursor_col(),
        eng.cursor_row(),
        eng.cursor_style_code(),
        mode_flags,
        eng.active_transcript_rows(),
        eng.top_row(),
    ]
}

pub(super) fn jstring_vec(env: &mut JNIEnv, arr: &JObjectArray) -> Vec<String> {
    let Ok(len) = env.get_array_length(arr) else {
        let _ = env.exception_clear();
        return Vec::new();
    };
    let mut out = Vec::with_capacity(len.max(0) as usize);
    for i in 0..len {
        let Ok(obj) = env.get_object_array_element(arr, i) else {
            let _ = env.exception_clear();
            break;
        };
        if !obj.is_null() {
            let jstr = JString::from(obj);
            match env.get_string(&jstr) {
                Ok(rs) => out.push(rs.into()),
                Err(_) => {
                    let _ = env.exception_clear();
                }
            }
            let _ = env.delete_local_ref(jstr);
        }
    }
    out
}

pub(super) fn jstring_opt(env: &mut JNIEnv, js: &JString) -> Option<String> {
    if js.is_null() {
        return None;
    }
    match env.get_string(js) {
        Ok(s) => Some(s.into()),
        Err(_) => {
            let _ = env.exception_clear();
            None
        }
    }
}

pub(super) fn to_jstring_or_null(env: &mut JNIEnv, s: &str) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => {
            let _ = env.exception_clear();
            std::ptr::null_mut()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_handle_registry_prevents_use_after_free() {
        let session = NativeSession::new_headless(40, 10, 10, 20, 100);
        let handle = register_session(session);
        assert!(handle > 0);

        let arc1 = session_get(handle).expect("session must exist while registered");
        let arc2 = unregister_session(handle).expect("unregister returns Arc");
        assert!(Arc::ptr_eq(&arc1, &arc2));
        assert!(
            session_get(handle).is_none(),
            "subsequent lookups after unregister must return None"
        );
        arc2.destroy();
        // Existing in-flight Arc remains safe to access until dropped
        assert_eq!(arc1.engine.lock().cols, 40);
    }
}
