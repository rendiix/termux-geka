use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
use std::os::unix::io::RawFd;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, OnceLock};
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

use jni::objects::{GlobalRef, JMethodID};
use jni::signature::{Primitive, ReturnType};
use jni::JavaVM;
use parking_lot::{Condvar, Mutex};

use crate::engine::{default_xterm_palette, TerminalEngine, SYNC_UPDATE_TIMEOUT_MS};
use crate::events::{AtomicEventFlags, PendingEvents, TermuxEventProxy};
use crate::pty::{
    kill_child, set_pty_window_size, spawn_pty, wait_child, wait_child_cancellable_with_guard,
};

const DEFAULT_FG_FRAME_INTERVAL_MS: u64 = 16;
const MIN_FG_FRAME_INTERVAL_MS: u64 = 4;
const MAX_FG_FRAME_INTERVAL_MS: u64 = 100;
static FG_FRAME_INTERVAL_MS: AtomicU64 = AtomicU64::new(DEFAULT_FG_FRAME_INTERVAL_MS);

#[inline]
fn clamp_fg_frame_interval_ms(ms: u64) -> u64 {
    ms.clamp(MIN_FG_FRAME_INTERVAL_MS, MAX_FG_FRAME_INTERVAL_MS)
}

pub fn set_fg_frame_interval_ms(ms: u64) {
    FG_FRAME_INTERVAL_MS.store(clamp_fg_frame_interval_ms(ms), Ordering::Relaxed);
}

pub fn fg_frame_interval_ms() -> u128 {
    FG_FRAME_INTERVAL_MS.load(Ordering::Relaxed) as u128
}

const INTERACTIVE_BATCH_MAX_BYTES: usize = 4096;
const INTERACTIVE_INPUT_WINDOW_MS: u64 = 120;
const WRITE_QUEUE_INITIAL_CAP: usize = 4096;
const WRITE_QUEUE_SHRINK_THRESHOLD: usize = 65_536;
const WRITE_QUEUE_MAX_BYTES: usize = 4 * 1024 * 1024;
const PROCESS_CHUNK_BYTES: usize = 32_768;
const PARSE_BATCH_INITIAL_BYTES: usize = 16_384;
const PARSE_BATCH_MAX_BYTES: usize = 262_144;
const PARSE_BATCH_IDLE_SHRINK_MS: u128 = 5_000;

fn maybe_grow_parse_batch(buf: &mut Vec<u8>, bytes_read: usize) {
    if bytes_read == buf.len() && buf.len() < PARSE_BATCH_MAX_BYTES {
        let next_len = (buf.len() * 2).min(PARSE_BATCH_MAX_BYTES);
        buf.resize(next_len, 0);
    }
}

fn maybe_shrink_parse_batch(buf: &mut Vec<u8>) {
    if buf.capacity() > PARSE_BATCH_INITIAL_BYTES {
        buf.resize(PARSE_BATCH_INITIAL_BYTES, 0);
        buf.shrink_to(PARSE_BATCH_INITIAL_BYTES);
    }
}

#[inline]
fn compute_idle_shrink_timeout_ms(timeout_ms: i32, parse_batch_cap: usize, elapsed_ms: u128) -> (i32, bool) {
    if timeout_ms == -1 && parse_batch_cap > PARSE_BATCH_INITIAL_BYTES {
        if elapsed_ms >= PARSE_BATCH_IDLE_SHRINK_MS {
            (-1, true)
        } else {
            let wait_ms = (PARSE_BATCH_IDLE_SHRINK_MS - elapsed_ms)
                .max(1)
                .min(i32::MAX as u128) as i32;
            (wait_ms, false)
        }
    } else {
        (timeout_ms, false)
    }
}

#[inline]
fn monotonic_approx_ms_at(now: Instant) -> u64 {
    static MONOTONIC_START: OnceLock<Instant> = OnceLock::new();
    let start = *MONOTONIC_START.get_or_init(Instant::now);
    // Add 1ms so initial last_user_write_ms differs from 0 sentinel.
    now.saturating_duration_since(start).as_millis() as u64 + 1
}

fn monotonic_approx_ms() -> u64 {
    monotonic_approx_ms_at(Instant::now())
}

#[derive(Default)]
struct WriteQueue {
    buf: Vec<u8>,
    closed: bool,
}

type SharedWriteQueue = Arc<(Mutex<WriteQueue>, Condvar)>;

struct LifecycleHandles {
    master_fd_owner: Option<Arc<OwnedFd>>,
    wake_write_fd: RawFd,
    writer_wake_write_fd: RawFd,
    write_queue: Option<SharedWriteQueue>,
    reader_handle: Option<JoinHandle<()>>,
    writer_handle: Option<JoinHandle<()>>,
}

pub struct NativeSession {
    pub engine: Arc<Mutex<TerminalEngine>>,
    pub events: Arc<Mutex<PendingEvents>>,
    pub flags: Arc<AtomicEventFlags>,
    pub snapshot_version: Arc<AtomicU64>,
    pub sync_active: Arc<AtomicBool>,
    _window_size: Arc<AtomicU64>,
    last_pty_size: Mutex<(u16, u16, u16, u16)>,
    master_fd_owner: Option<Arc<OwnedFd>>,
    pub child_pid: libc::pid_t,
    foreground: Arc<AtomicBool>,
    destroyed: Arc<AtomicBool>,
    eof_reached: Arc<AtomicBool>,
    child_reaped: Arc<AtomicBool>,
    child_reap_lock: Arc<Mutex<bool>>,
    pub ui_waiting: Arc<AtomicUsize>,
    last_user_write_ms: Arc<AtomicU64>,
    write_queue: Option<SharedWriteQueue>,
    lifecycle: Mutex<LifecycleHandles>,
}

struct WakeupTarget {
    jvm: JavaVM,
    callback: GlobalRef,
}

struct AttachedWakeup<'a> {
    env: jni::AttachGuard<'a>,
    callback: &'a GlobalRef,
    method_id: JMethodID,
}

impl WakeupTarget {
    fn attach(&self, child_pid: libc::pid_t) -> Option<AttachedWakeup<'_>> {
        let mut env = self.jvm.attach_current_thread().ok()?;
        // ART overwrites pthread comm with "Thread-N" during attach; restore readable name.
        #[cfg(any(target_os = "linux", target_os = "android"))]
        {
            let tname = format!("termux-pty-r-{child_pid}");
            let mut buf = [0u8; 16];
            let bytes = tname.as_bytes();
            let n = bytes.len().min(15);
            buf[..n].copy_from_slice(&bytes[..n]);
            unsafe {
                libc::prctl(libc::PR_SET_NAME, buf.as_ptr() as libc::c_ulong, 0, 0, 0);
            }
        }
        let cls = env.get_object_class(self.callback.as_obj()).ok()?;
        let method_id = env.get_method_id(&cls, "onNativeWakeup", "()V").ok()?;
        let _ = env.delete_local_ref(cls);
        Some(AttachedWakeup {
            env,
            callback: &self.callback,
            method_id,
        })
    }
}

impl<'a> AttachedWakeup<'a> {
    fn notify(&mut self) {
        unsafe {
            let _ = self.env.call_method_unchecked(
                self.callback.as_obj(),
                self.method_id,
                ReturnType::Primitive(Primitive::Void),
                &[],
            );
        }
        if self.env.exception_check().unwrap_or(false) {
            let _ = self.env.exception_clear();
        }
    }
}

impl NativeSession {
    pub fn new_headless(
        cols: usize,
        rows: usize,
        cell_w: u16,
        cell_h: u16,
        transcript_rows: usize,
    ) -> Self {
        let events = Arc::new(Mutex::new(PendingEvents::default()));
        let flags = Arc::new(AtomicEventFlags::default());
        let window_size = Arc::new(AtomicU64::new(TermuxEventProxy::pack_window_size(
            cols.min(u16::MAX as usize) as u16,
            rows.min(u16::MAX as usize) as u16,
            cell_w,
            cell_h,
        )));
        let palette = Arc::new(Mutex::new(default_xterm_palette()));
        let proxy = TermuxEventProxy::new(
            events.clone(),
            flags.clone(),
            window_size.clone(),
            palette.clone(),
        );
        let snapshot_version = Arc::new(AtomicU64::new(1));
        let sync_active = Arc::new(AtomicBool::new(false));
        let mut eng = TerminalEngine::new(
            cols,
            rows,
            cell_w,
            cell_h,
            transcript_rows,
            proxy,
            palette.clone(),
        );
        eng.attach_shared_atomics(snapshot_version.clone(), sync_active.clone());
        let engine = Arc::new(Mutex::new(eng));

        let rows_u16 = rows.max(1).min(u16::MAX as usize) as u16;
        let cols_u16 = cols.max(2).min(u16::MAX as usize) as u16;

        Self {
            engine,
            events,
            flags,
            snapshot_version,
            sync_active,
            _window_size: window_size,
            last_pty_size: Mutex::new((rows_u16, cols_u16, cell_w, cell_h)),
            master_fd_owner: None,
            child_pid: -1,
            foreground: Arc::new(AtomicBool::new(true)),
            destroyed: Arc::new(AtomicBool::new(false)),
            eof_reached: Arc::new(AtomicBool::new(false)),
            child_reaped: Arc::new(AtomicBool::new(true)),
            child_reap_lock: Arc::new(Mutex::new(true)),
            ui_waiting: Arc::new(AtomicUsize::new(0)),
            last_user_write_ms: Arc::new(AtomicU64::new(0)),
            write_queue: None,
            lifecycle: Mutex::new(LifecycleHandles {
                master_fd_owner: None,
                wake_write_fd: -1,
                writer_wake_write_fd: -1,
                write_queue: None,
                reader_handle: None,
                writer_handle: None,
            }),
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn spawn(
        cmd: &str,
        cwd: &str,
        args: &[String],
        env_vars: &[String],
        cols: usize,
        rows: usize,
        cell_w: u16,
        cell_h: u16,
        transcript_rows: usize,
        jvm: Option<JavaVM>,
        callback: Option<GlobalRef>,
    ) -> Result<Self, String> {
        let mut wake_fds = [-1 as RawFd; 2];
        let mut writer_wake_fds = [-1 as RawFd; 2];
        unsafe {
            if libc::pipe2(wake_fds.as_mut_ptr(), libc::O_NONBLOCK | libc::O_CLOEXEC) != 0 {
                return Err("pipe2 failed".to_string());
            }
            if libc::pipe2(writer_wake_fds.as_mut_ptr(), libc::O_NONBLOCK | libc::O_CLOEXEC) != 0 {
                libc::close(wake_fds[0]);
                libc::close(wake_fds[1]);
                return Err("writer pipe2 failed".to_string());
            }
        }

        let proc = match spawn_pty(
            cmd,
            cwd,
            args,
            env_vars,
            rows.max(1).min(u16::MAX as usize) as u16,
            cols.max(2).min(u16::MAX as usize) as u16,
            cell_w,
            cell_h,
        ) {
            Ok(p) => p,
            Err(e) => {
                unsafe {
                    libc::close(wake_fds[0]);
                    libc::close(wake_fds[1]);
                    libc::close(writer_wake_fds[0]);
                    libc::close(writer_wake_fds[1]);
                }
                return Err(e);
            },
        };

        let master_fd_owner = Arc::new(unsafe { OwnedFd::from_raw_fd(proc.master_fd) });
        let master_raw = master_fd_owner.as_raw_fd();

        // Set master_fd non-blocking so reader drain loop never blocks past available bytes.
        unsafe {
            let flags = libc::fcntl(master_raw, libc::F_GETFL);
            if flags >= 0 {
                libc::fcntl(master_raw, libc::F_SETFL, flags | libc::O_NONBLOCK);
            }
        }

        let events = Arc::new(Mutex::new(PendingEvents::default()));
        let flags = Arc::new(AtomicEventFlags::default());
        let window_size = Arc::new(AtomicU64::new(TermuxEventProxy::pack_window_size(
            cols.min(u16::MAX as usize) as u16,
            rows.min(u16::MAX as usize) as u16,
            cell_w,
            cell_h,
        )));
        let palette = Arc::new(Mutex::new(default_xterm_palette()));
        let proxy = TermuxEventProxy::new(
            events.clone(),
            flags.clone(),
            window_size.clone(),
            palette.clone(),
        );
        let snapshot_version = Arc::new(AtomicU64::new(1));
        let sync_active = Arc::new(AtomicBool::new(false));
        let mut eng = TerminalEngine::new(
            cols,
            rows,
            cell_w,
            cell_h,
            transcript_rows,
            proxy,
            palette.clone(),
        );
        eng.attach_shared_atomics(snapshot_version.clone(), sync_active.clone());
        let engine = Arc::new(Mutex::new(eng));

        let foreground = Arc::new(AtomicBool::new(true));
        let destroyed = Arc::new(AtomicBool::new(false));
        let eof_reached = Arc::new(AtomicBool::new(false));
        let child_reaped = Arc::new(AtomicBool::new(false));
        let child_reap_lock = Arc::new(Mutex::new(false));
        let ui_waiting = Arc::new(AtomicUsize::new(0));
        let last_user_write_ms = Arc::new(AtomicU64::new(monotonic_approx_ms()));
        let write_queue: SharedWriteQueue = Arc::new((
            Mutex::new(WriteQueue {
                buf: Vec::with_capacity(WRITE_QUEUE_INITIAL_CAP),
                closed: false,
            }),
            Condvar::new(),
        ));

        let child_pid = proc.child_pid;
        let wake_read_fd = wake_fds[0];
        let wake_write_fd = wake_fds[1];
        let writer_wake_read_fd = writer_wake_fds[0];
        let writer_wake_write_fd = writer_wake_fds[1];

        let destroyed_w = destroyed.clone();
        let eof_w = eof_reached.clone();
        let master_w = Arc::clone(&master_fd_owner);
        let wq_w = Arc::clone(&write_queue);
        let writer_handle = match thread::Builder::new()
            .name(format!("termux-pty-w-{child_pid}"))
            .spawn(move || {
                Self::writer_loop(master_w, writer_wake_read_fd, wq_w, destroyed_w, eof_w);
                unsafe {
                    libc::close(writer_wake_read_fd);
                }
            })
        {
            Ok(h) => Some(h),
            Err(e) => {
                destroyed.store(true, Ordering::Release);
                unsafe {
                    libc::close(wake_read_fd);
                    libc::close(wake_write_fd);
                    libc::close(writer_wake_read_fd);
                    libc::close(writer_wake_write_fd);
                }
                drop(master_fd_owner);
                kill_child(child_pid, libc::SIGKILL);
                let _ = wait_child(child_pid);
                return Err(format!("failed to spawn pty writer thread: {e}"));
            },
        };

        let wakeup_target = match (jvm, callback) {
            (Some(jvm), Some(callback)) => Some(WakeupTarget { jvm, callback }),
            _ => None,
        };

        let engine_r = engine.clone();
        let events_r = events.clone();
        let flags_r = flags.clone();
        let fg_r = foreground.clone();
        let destroyed_r = destroyed.clone();
        let eof_r = eof_reached.clone();
        let child_reaped_r = child_reaped.clone();
        let child_reap_lock_r = child_reap_lock.clone();
        let ui_waiting_r = ui_waiting.clone();
        let last_write_r = last_user_write_ms.clone();
        let master_r = Arc::clone(&master_fd_owner);
        let wq_r = Arc::clone(&write_queue);
        let reader_handle = match thread::Builder::new()
            .name(format!("termux-pty-r-{child_pid}"))
            .spawn(move || {
                Self::reader_loop(
                    master_r,
                    wake_read_fd,
                    child_pid,
                    engine_r,
                    events_r,
                    flags_r,
                    fg_r,
                    destroyed_r,
                    eof_r,
                    child_reaped_r,
                    child_reap_lock_r,
                    ui_waiting_r,
                    last_write_r,
                    wq_r,
                    wakeup_target,
                );
                unsafe {
                    libc::close(wake_read_fd);
                }
            }) {
            Ok(h) => Some(h),
            Err(e) => {
                destroyed.store(true, Ordering::Release);
                {
                    let (lock, cvar) = &*write_queue;
                    lock.lock().closed = true;
                    cvar.notify_all();
                }
                unsafe {
                    let b = [1u8; 1];
                    libc::write(writer_wake_write_fd, b.as_ptr().cast(), 1);
                    libc::close(writer_wake_write_fd);
                }
                if let Some(h) = writer_handle {
                    let _ = h.join();
                }
                unsafe {
                    libc::close(wake_read_fd);
                    libc::close(wake_write_fd);
                }
                drop(master_fd_owner);
                kill_child(child_pid, libc::SIGKILL);
                let _ = wait_child(child_pid);
                return Err(format!("failed to spawn pty reader thread: {e}"));
            },
        };

        let rows_u16 = rows.max(1).min(u16::MAX as usize) as u16;
        let cols_u16 = cols.max(2).min(u16::MAX as usize) as u16;

        Ok(Self {
            engine,
            events,
            flags,
            snapshot_version,
            sync_active,
            _window_size: window_size,
            last_pty_size: Mutex::new((rows_u16, cols_u16, cell_w, cell_h)),
            master_fd_owner: Some(Arc::clone(&master_fd_owner)),
            child_pid,
            foreground,
            destroyed,
            eof_reached,
            child_reaped,
            child_reap_lock,
            ui_waiting,
            last_user_write_ms,
            write_queue: Some(Arc::clone(&write_queue)),
            lifecycle: Mutex::new(LifecycleHandles {
                master_fd_owner: Some(master_fd_owner),
                wake_write_fd,
                writer_wake_write_fd,
                write_queue: Some(write_queue),
                reader_handle,
                writer_handle,
            }),
        })
    }

    fn enqueue_write_bytes(wq: &SharedWriteQueue, bytes: &[u8]) {
        if bytes.is_empty() {
            return;
        }
        let (lock, cvar) = &**wq;
        let mut q = lock.lock();
        if q.closed {
            return;
        }
        if q.buf.len().saturating_add(bytes.len()) <= WRITE_QUEUE_MAX_BYTES {
            q.buf.extend_from_slice(bytes);
            cvar.notify_one();
        }
    }

    fn flush_pending_pty_writes(events: &Arc<Mutex<PendingEvents>>, wq: &SharedWriteQueue) {
        let replies = {
            let mut ev = events.lock();
            if ev.pty_writes.is_empty() {
                Vec::new()
            } else {
                std::mem::take(&mut ev.pty_writes)
            }
        };
        if !replies.is_empty() {
            Self::enqueue_write_bytes(wq, &replies);
        }
    }

    pub fn flush_pty_writes(&self) {
        if let Some(ref wq) = self.write_queue {
            if !self.destroyed.load(Ordering::Acquire) && !self.eof_reached.load(Ordering::Acquire) {
                Self::flush_pending_pty_writes(&self.events, wq);
            }
        }
    }

    fn writer_loop(
        master_fd: Arc<OwnedFd>,
        writer_wake_read_fd: RawFd,
        wq: SharedWriteQueue,
        destroyed: Arc<AtomicBool>,
        eof_reached: Arc<AtomicBool>,
    ) {
        let fd = master_fd.as_raw_fd();
        let (lock, cvar) = &*wq;
        let mut local_buf = Vec::with_capacity(WRITE_QUEUE_INITIAL_CAP);
        loop {
            {
                let mut q = lock.lock();
                while q.buf.is_empty()
                    && !q.closed
                    && !destroyed.load(Ordering::Acquire)
                    && !eof_reached.load(Ordering::Acquire)
                {
                    cvar.wait(&mut q);
                }
                if q.buf.is_empty()
                    && (q.closed
                        || destroyed.load(Ordering::Acquire)
                        || eof_reached.load(Ordering::Acquire))
                {
                    break;
                }
                local_buf.clear();
                std::mem::swap(&mut q.buf, &mut local_buf);
            }
            let mut written = 0usize;
            while written < local_buf.len()
                && !destroyed.load(Ordering::Acquire)
                && !eof_reached.load(Ordering::Acquire)
            {
                let rc = unsafe {
                    libc::write(
                        fd,
                        local_buf[written..].as_ptr().cast(),
                        local_buf.len() - written,
                    )
                };
                if rc > 0 {
                    written += rc as usize;
                } else if rc < 0 {
                    let err = std::io::Error::last_os_error().raw_os_error();
                    if err == Some(libc::EINTR) {
                        continue;
                    }
                    if err == Some(libc::EAGAIN) {
                        let mut pfds = [
                            libc::pollfd {
                                fd,
                                events: libc::POLLOUT,
                                revents: 0,
                            },
                            libc::pollfd {
                                fd: writer_wake_read_fd,
                                events: libc::POLLIN,
                                revents: 0,
                            },
                        ];
                        unsafe {
                            libc::poll(pfds.as_mut_ptr(), 2, -1);
                        }
                        if (pfds[1].revents & (libc::POLLIN | libc::POLLHUP | libc::POLLERR)) != 0
                            || (pfds[0].revents & (libc::POLLERR | libc::POLLHUP | libc::POLLNVAL)) != 0
                        {
                            return;
                        }
                        continue;
                    }
                    return;
                } else {
                    break;
                }
            }
            local_buf.clear();
            if local_buf.capacity() > WRITE_QUEUE_SHRINK_THRESHOLD {
                local_buf.shrink_to(WRITE_QUEUE_INITIAL_CAP);
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn reader_loop(
        master_fd: Arc<OwnedFd>,
        wake_read_fd: RawFd,
        child_pid: libc::pid_t,
        engine: Arc<Mutex<TerminalEngine>>,
        events: Arc<Mutex<PendingEvents>>,
        flags: Arc<AtomicEventFlags>,
        foreground: Arc<AtomicBool>,
        destroyed: Arc<AtomicBool>,
        eof_reached: Arc<AtomicBool>,
        child_reaped: Arc<AtomicBool>,
        child_reap_lock: Arc<Mutex<bool>>,
        ui_waiting: Arc<AtomicUsize>,
        last_user_write_ms: Arc<AtomicU64>,
        write_queue: SharedWriteQueue,
        wakeup_target: Option<WakeupTarget>,
    ) {
        let fd = master_fd.as_raw_fd();
        let mut parse_batch = vec![0u8; PARSE_BATCH_INITIAL_BYTES];
        let mut last_read_at = Instant::now();
        let mut last_notify = Instant::now()
            .checked_sub(Duration::from_secs(1))
            .unwrap_or_else(Instant::now);
        let mut attached_wakeup = wakeup_target.as_ref().and_then(|t| t.attach(child_pid));
        let mut sync_remaining_ms: Option<u32> = None;
        let mut anim_remaining_ms: Option<u32> = None;

        'outer: loop {
            if destroyed.load(Ordering::Acquire) {
                break;
            }

            let pre_now = Instant::now();
            let has_pending_wakeup = !flags.wakeup_in_flight.load(Ordering::Acquire);
            let is_foreground = foreground.load(Ordering::Acquire);
            let fg_interval_ms = fg_frame_interval_ms();
            let base_timeout_ms = merge_animation_timeout_ms(
                compute_poll_timeout_ms(
                    has_pending_wakeup,
                    flags.urgent_dirty.load(Ordering::Acquire),
                    flags.metadata_dirty.load(Ordering::Acquire),
                    sync_remaining_ms,
                    flags.screen_dirty.load(Ordering::Acquire),
                    is_foreground,
                    pre_now.saturating_duration_since(last_notify).as_millis(),
                    fg_interval_ms,
                ),
                anim_remaining_ms,
                is_foreground,
            );
            let (timeout_ms, shrink_now) = compute_idle_shrink_timeout_ms(
                base_timeout_ms,
                parse_batch.capacity(),
                pre_now.saturating_duration_since(last_read_at).as_millis(),
            );
            if shrink_now {
                maybe_shrink_parse_batch(&mut parse_batch);
            }

            let mut pfds = [
                libc::pollfd {
                    fd,
                    events: libc::POLLIN,
                    revents: 0,
                },
                libc::pollfd {
                    fd: wake_read_fd,
                    events: libc::POLLIN,
                    revents: 0,
                },
            ];

            let poll_rc = unsafe { libc::poll(pfds.as_mut_ptr(), 2, timeout_ms) };
            if poll_rc < 0 {
                let err = std::io::Error::last_os_error().raw_os_error();
                if err == Some(libc::EINTR) {
                    continue;
                }
                break;
            }

            if (pfds[1].revents & (libc::POLLIN | libc::POLLHUP | libc::POLLERR)) != 0 {
                if (pfds[1].revents & libc::POLLIN) != 0 {
                    let mut drain = [0u8; 64];
                    loop {
                        let r = unsafe { libc::read(wake_read_fd, drain.as_mut_ptr().cast(), drain.len()) };
                        if r <= 0 {
                            break;
                        }
                    }
                }
                if destroyed.load(Ordering::Acquire)
                    || (pfds[1].revents & (libc::POLLHUP | libc::POLLERR)) != 0
                {
                    break;
                }
            }
            if destroyed.load(Ordering::Acquire) {
                break;
            }
            let is_foreground = foreground.load(Ordering::Acquire);

            let mut batch_len = 0usize;
            let mut hit_eof = false;
            let mut committed_sync_frame = false;

            if (pfds[0].revents & (libc::POLLIN | libc::POLLHUP | libc::POLLERR)) != 0 {
                while batch_len < parse_batch.len() {
                    let max_read = parse_batch.len() - batch_len;
                    let rc = unsafe {
                        libc::read(
                            fd,
                            parse_batch[batch_len..].as_mut_ptr().cast(),
                            max_read,
                        )
                    };
                    if rc > 0 {
                        batch_len += rc as usize;
                    } else if rc == 0 {
                        hit_eof = true;
                        break;
                    } else {
                        let err = std::io::Error::last_os_error().raw_os_error();
                        if err == Some(libc::EINTR) {
                            continue;
                        }
                        if err == Some(libc::EAGAIN) {
                            break;
                        }
                        hit_eof = true;
                        break;
                    }
                }
            }

            let mut post_now = Instant::now();
            if batch_len > 0 {
                last_read_at = post_now;
                let mut visible_change = false;
                let mut offset = 0usize;
                while offset < batch_len {
                    if destroyed.load(Ordering::Acquire) {
                        break;
                    }
                    let chunk_end = (offset + PROCESS_CHUNK_BYTES).min(batch_len);
                    let is_last_chunk = chunk_end == batch_len;
                    {
                        let mut eng = engine.lock();
                        eng.set_foreground(is_foreground);
                        if eng.process_bytes_visible_change(&parse_batch[offset..chunk_end]) {
                            visible_change = true;
                        }
                        if is_last_chunk && hit_eof && eng.force_end_sync_update() {
                            sync_remaining_ms = None;
                        } else {
                            sync_remaining_ms = eng.sync_update_remaining_ms();
                        }
                        if is_last_chunk {
                            if is_foreground && eng.advance_animations() {
                                visible_change = true;
                            }
                            anim_remaining_ms = eng.next_animation_delay_ms();
                        }
                    }
                    offset = chunk_end;
                    if !is_last_chunk && ui_waiting.load(Ordering::Acquire) > 0 {
                        std::thread::yield_now();
                    }
                }
                if visible_change || hit_eof {
                    flags.screen_dirty.store(true, Ordering::SeqCst);
                }
                if visible_change && sync_remaining_ms.is_some() {
                    committed_sync_frame = true;
                }

                // Flush any query replies (DA/DSR/OSC10/11) outside of engine lock.
                if !hit_eof {
                    Self::flush_pending_pty_writes(&events, &write_queue);
                }
                if batch_len == parse_batch.len() {
                    maybe_grow_parse_batch(&mut parse_batch, batch_len);
                }
                post_now = Instant::now();
            } else {
                if sync_remaining_ms.is_some() {
                    let expired = {
                        let mut eng = engine.lock();
                        let exp = if hit_eof {
                            eng.force_end_sync_update()
                        } else {
                            eng.expire_sync_update_if_needed()
                        };
                        sync_remaining_ms = eng.sync_update_remaining_ms();
                        exp
                    };
                    if expired {
                        flags.screen_dirty.store(true, Ordering::SeqCst);
                        committed_sync_frame = true;
                        if !hit_eof {
                            Self::flush_pending_pty_writes(&events, &write_queue);
                        }
                    }
                }
                if anim_remaining_ms.is_some() && is_foreground {
                    let advanced = {
                        let mut eng = engine.lock();
                        let adv = eng.advance_animations();
                        anim_remaining_ms = eng.next_animation_delay_ms();
                        adv
                    };
                    if advanced {
                        flags.screen_dirty.store(true, Ordering::SeqCst);
                    }
                }
                if parse_batch.capacity() > PARSE_BATCH_INITIAL_BYTES
                    && post_now.saturating_duration_since(last_read_at).as_millis() >= PARSE_BATCH_IDLE_SHRINK_MS
                {
                    maybe_shrink_parse_batch(&mut parse_batch);
                }
            }

            let should_notify = should_notify_ui(
                flags.urgent_dirty.load(Ordering::Acquire),
                flags.metadata_dirty.load(Ordering::Acquire),
                flags.screen_dirty.load(Ordering::SeqCst),
                hit_eof,
                sync_remaining_ms.is_none(),
                committed_sync_frame,
                batch_len,
                foreground.load(Ordering::Relaxed),
                last_user_write_ms.load(Ordering::Relaxed),
                monotonic_approx_ms_at(post_now),
                post_now.saturating_duration_since(last_notify).as_millis(),
                fg_interval_ms,
            );

            if should_notify {
                if let Some(ref mut target) = attached_wakeup {
                    if !flags.wakeup_in_flight.swap(true, Ordering::SeqCst) {
                        last_notify = post_now;
                        target.notify();
                    }
                }
                if ui_waiting.load(Ordering::Acquire) > 0 {
                    std::thread::yield_now();
                }
            }

            if hit_eof {
                break 'outer;
            }
        }

        eof_reached.store(true, Ordering::Release);
        {
            let (lock, cvar) = &*write_queue;
            lock.lock().closed = true;
            cvar.notify_all();
        }

        if !destroyed.load(Ordering::Acquire) {
            if let Some(exit_code) = wait_child_cancellable_with_guard(
                child_pid,
                &destroyed,
                Some(wake_read_fd),
                Some(&child_reap_lock),
            ) {
                child_reaped.store(true, Ordering::Release);
                {
                    let mut ev = events.lock();
                    ev.exit_status = Some(exit_code);
                }
                flags.screen_dirty.store(true, Ordering::SeqCst);
                flags.urgent_dirty.store(true, Ordering::SeqCst);
                if !flags.wakeup_in_flight.swap(true, Ordering::SeqCst) {
                    if let Some(ref mut target) = attached_wakeup {
                        target.notify();
                    }
                }
            }
        }
    }

    pub fn write_to_pty(&self, data: &[u8]) {
        if data.is_empty()
            || self.destroyed.load(Ordering::Acquire)
            || self.eof_reached.load(Ordering::Acquire)
        {
            return;
        }
        self.last_user_write_ms
            .store(monotonic_approx_ms(), Ordering::Relaxed);
        if let Some(ref wq) = self.write_queue {
            let (lock, cvar) = &**wq;
            let mut q = lock.lock();
            if !q.closed {
                let remaining = WRITE_QUEUE_MAX_BYTES.saturating_sub(q.buf.len());
                if remaining > 0 {
                    let take = data.len().min(remaining);
                    q.buf.extend_from_slice(&data[..take]);
                    cvar.notify_one();
                }
            }
        } else {
            self.events.lock().push_pty_write(data);
        }
    }

    pub fn append_direct(&self, data: &[u8]) {
        if data.is_empty() {
            return;
        }
        let mut eng = self.engine.lock();
        eng.process_bytes(data);
        drop(eng);
        self.flags.screen_dirty.store(true, Ordering::SeqCst);
        if let Some(ref wq) = self.write_queue {
            if !self.eof_reached.load(Ordering::Acquire) {
                Self::flush_pending_pty_writes(&self.events, wq);
            }
        }
    }

    pub fn drain_pty_writes(&self) -> Vec<u8> {
        let mut ev = self.events.lock();
        std::mem::take(&mut ev.pty_writes)
    }

    pub fn resize(&self, cols: usize, rows: usize, cell_w: u16, cell_h: u16) {
        self.resize_with_pty(cols, rows, cell_w, cell_h, true);
    }

    pub fn resize_with_pty(
        &self,
        cols: usize,
        rows: usize,
        cell_w: u16,
        cell_h: u16,
        notify_pty: bool,
    ) {
        {
            let mut eng = self.engine.lock();
            eng.resize(cols, rows, cell_w, cell_h);
        }
        if notify_pty
            && !self.destroyed.load(Ordering::Acquire)
            && !self.eof_reached.load(Ordering::Acquire)
        {
            let target = (
                rows.max(1).min(u16::MAX as usize) as u16,
                cols.max(2).min(u16::MAX as usize) as u16,
                cell_w,
                cell_h,
            );
            let changed = {
                let mut last = self.last_pty_size.lock();
                if *last != target {
                    *last = target;
                    true
                } else {
                    false
                }
            };
            if changed {
                if let Some(ref fd_owner) = self.master_fd_owner {
                    set_pty_window_size(
                        fd_owner.as_raw_fd(),
                        target.0,
                        target.1,
                        target.2,
                        target.3,
                    );
                }
            }
        }
    }

    pub fn set_foreground(&self, fg: bool) {
        let prev = self.foreground.swap(fg, Ordering::AcqRel);
        if fg == prev {
            return;
        }
        let has_pending_dirty = fg
            && !self.flags.wakeup_in_flight.load(Ordering::Acquire)
            && (self.flags.screen_dirty.load(Ordering::Acquire)
                || self.flags.metadata_dirty.load(Ordering::Acquire)
                || self.flags.urgent_dirty.load(Ordering::Acquire));
        let needs_wake = {
            let mut eng = self.engine.lock();
            eng.set_foreground(fg);
            fg && (has_pending_dirty
                || eng.graphics.has_running_animations()
                || eng.sync_update_since.is_some())
        };
        if needs_wake
            && !self.destroyed.load(Ordering::Acquire)
            && !self.eof_reached.load(Ordering::Acquire)
        {
            let handles = self.lifecycle.lock();
            if handles.wake_write_fd >= 0 {
                let b = [1u8; 1];
                unsafe {
                    libc::write(handles.wake_write_fd, b.as_ptr().cast(), 1);
                }
            }
        }
    }

    pub fn trim_memory(&self, aggressive: bool) {
        self.engine.lock().trim_memory(aggressive);
    }

    pub fn kill_running_child(&self) {
        if self.child_pid > 0 {
            let reaped = self.child_reap_lock.lock();
            if !*reaped {
                kill_child(self.child_pid, libc::SIGKILL);
            }
        }
    }

    pub fn destroy(&self) {
        if self.destroyed.swap(true, Ordering::AcqRel) {
            return;
        }
        let (wake_fd, writer_wake_fd, wq, reader_h, writer_h, master_fd) = {
            let mut handles = self.lifecycle.lock();
            let wake_fd = handles.wake_write_fd;
            handles.wake_write_fd = -1;
            let writer_wake_fd = handles.writer_wake_write_fd;
            handles.writer_wake_write_fd = -1;
            (
                wake_fd,
                writer_wake_fd,
                handles.write_queue.take(),
                handles.reader_handle.take(),
                handles.writer_handle.take(),
                handles.master_fd_owner.take(),
            )
        };
        if wake_fd >= 0 {
            let b = [1u8; 1];
            unsafe {
                libc::write(wake_fd, b.as_ptr().cast(), 1);
                libc::close(wake_fd);
            }
        }
        if writer_wake_fd >= 0 {
            let b = [1u8; 1];
            unsafe {
                libc::write(writer_wake_fd, b.as_ptr().cast(), 1);
                libc::close(writer_wake_fd);
            }
        }
        if let Some(wq) = wq {
            let (lock, cvar) = &*wq;
            lock.lock().closed = true;
            cvar.notify_all();
        }
        let child_pid = self.child_pid;
        let already_reaped = if child_pid > 0 {
            let reaped = self.child_reap_lock.lock();
            if !*reaped {
                kill_child(child_pid, libc::SIGHUP);
                false
            } else {
                true
            }
        } else {
            true
        };
        if reader_h.is_none() && writer_h.is_none() && already_reaped {
            drop(master_fd);
            return;
        }
        let child_reaped = self.child_reaped.clone();
        let child_reap_lock = self.child_reap_lock.clone();
        let child_reap_lock_fallback = self.child_reap_lock.clone();
        let child_reaped_fallback = self.child_reaped.clone();
        let reap_fn = move || {
            if let Some(h) = reader_h {
                let _ = h.join();
            }
            if let Some(h) = writer_h {
                let _ = h.join();
            }
            drop(master_fd);
            if child_pid > 0 {
                let mut exited = *child_reap_lock.lock();
                if !exited {
                    let mut status: libc::c_int = 0;
                    for _ in 0..5 {
                        {
                            let mut reaped = child_reap_lock.lock();
                            if *reaped {
                                exited = true;
                                break;
                            }
                            let rc = unsafe { libc::waitpid(child_pid, &mut status, libc::WNOHANG) };
                            if rc == child_pid || rc < 0 {
                                *reaped = true;
                                child_reaped.store(true, Ordering::Release);
                                exited = true;
                                break;
                            }
                        }
                        thread::sleep(Duration::from_millis(10));
                    }
                    if !exited {
                        let mut reaped = child_reap_lock.lock();
                        if !*reaped {
                            kill_child(child_pid, libc::SIGKILL);
                            let _ = wait_child(child_pid);
                            *reaped = true;
                            child_reaped.store(true, Ordering::Release);
                        }
                    }
                }
            }
        };
        if thread::Builder::new()
            .name(format!("termux-reap-{child_pid}"))
            .spawn(reap_fn)
            .is_err()
            && child_pid > 0
        {
            let mut reaped = child_reap_lock_fallback.lock();
            if !*reaped {
                kill_child(child_pid, libc::SIGKILL);
                let _ = wait_child(child_pid);
                *reaped = true;
                child_reaped_fallback.store(true, Ordering::Release);
            }
        }
    }
}

impl Drop for NativeSession {
    fn drop(&mut self) {
        self.destroy();
    }
}

#[inline]
fn merge_animation_timeout_ms(
    base_timeout_ms: i32,
    anim_remaining_ms: Option<u32>,
    foreground: bool,
) -> i32 {
    if !foreground {
        return base_timeout_ms;
    }
    let Some(rem) = anim_remaining_ms else {
        return base_timeout_ms;
    };
    let clamped = rem.clamp(1, i32::MAX as u32) as i32;
    if base_timeout_ms < 0 {
        clamped
    } else {
        base_timeout_ms.min(clamped)
    }
}

#[allow(clippy::too_many_arguments)]
fn compute_poll_timeout_ms(
    has_pending_wakeup: bool,
    urgent_dirty: bool,
    metadata_dirty: bool,
    sync_remaining_ms: Option<u32>,
    screen_dirty: bool,
    foreground: bool,
    elapsed_since_notify_ms: u128,
    fg_interval_ms: u128,
) -> i32 {
    if has_pending_wakeup && urgent_dirty {
        1
    } else if let Some(rem) = sync_remaining_ms {
        rem.clamp(1, SYNC_UPDATE_TIMEOUT_MS as u32) as i32
    } else if has_pending_wakeup && foreground && (screen_dirty || metadata_dirty) {
        if elapsed_since_notify_ms >= fg_interval_ms {
            1
        } else {
            (fg_interval_ms - elapsed_since_notify_ms).max(1) as i32
        }
    } else {
        -1
    }
}

#[allow(clippy::too_many_arguments)]
fn should_notify_ui(
    urgent_dirty: bool,
    metadata_dirty: bool,
    screen_dirty: bool,
    hit_eof: bool,
    sync_inactive: bool,
    committed_sync_frame: bool,
    batch_len: usize,
    foreground: bool,
    last_user_write_ms: u64,
    now_ms: u64,
    elapsed_since_notify_ms: u128,
    fg_interval_ms: u128,
) -> bool {
    if urgent_dirty {
        return true;
    }
    if hit_eof && (screen_dirty || metadata_dirty) {
        return batch_len > 0 || committed_sync_frame;
    }
    if !foreground {
        // Suppress periodic UI wakeups for screen/metadata-only output when session is in background.
        return false;
    }
    if metadata_dirty {
        let recent_input = now_ms.saturating_sub(last_user_write_ms) <= INTERACTIVE_INPUT_WINDOW_MS;
        let is_interactive = recent_input && batch_len > 0 && batch_len <= INTERACTIVE_BATCH_MAX_BYTES;
        if is_interactive || elapsed_since_notify_ms >= fg_interval_ms {
            return true;
        }
    }
    if !screen_dirty || !(sync_inactive || committed_sync_frame) {
        return false;
    }
    let recent_input = now_ms.saturating_sub(last_user_write_ms) <= INTERACTIVE_INPUT_WINDOW_MS;
    let is_interactive = recent_input && batch_len > 0 && batch_len <= INTERACTIVE_BATCH_MAX_BYTES;
    is_interactive || elapsed_since_notify_ms >= fg_interval_ms
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::selection::get_screen_line_text;
    use std::time::Duration;

    #[test]
    fn test_headless_append_sets_atomic_dirty_flags() {
        let session = NativeSession::new_headless(40, 5, 10, 20, 500);
        session.append_direct(b"hello\x07\x1b]4;2;#abcdef\x07");
        assert!(session.flags.screen_dirty.load(Ordering::Acquire));
        assert!(session.flags.colors_dirty.load(Ordering::Acquire));
        assert!(session.flags.metadata_dirty.load(Ordering::Acquire));
        assert!(session.flags.urgent_dirty.load(Ordering::Acquire));
        assert_eq!(session.flags.bell_count.load(Ordering::Acquire), 1);
        assert_eq!(get_screen_line_text(&session.engine.lock(), 0), "hello");
        session.destroy();
    }

    #[test]
    fn test_real_pty_write_queue_and_low_latency_read() {
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &["sh".to_string(), "-c".to_string(), "cat".to_string()],
            &["TERM=xterm-256color".to_string()],
            40,
            5,
            10,
            20,
            500,
            None,
            None,
        )
        .expect("spawn /bin/sh");

        session.write_to_pty(b"rust_fast_ping\n");
        let start = Instant::now();
        let mut found = false;
        while start.elapsed() < Duration::from_secs(2) {
            {
                let eng = session.engine.lock();
                if get_screen_line_text(&eng, 0).contains("rust_fast_ping") {
                    found = true;
                    break;
                }
            }
            thread::sleep(Duration::from_millis(5));
        }
        assert!(found, "PTY echo did not arrive within 2s");
        assert!(session.flags.screen_dirty.load(Ordering::Acquire));
        assert!(!session.flags.wakeup_in_flight.load(Ordering::Acquire));
        session.destroy();
    }

    #[test]
    fn test_real_pty_eof_captures_output_and_exit_status() {
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &[
                "sh".to_string(),
                "-c".to_string(),
                "printf 'eof_payload\\n'; exit 7".to_string(),
            ],
            &["TERM=xterm-256color".to_string()],
            40,
            5,
            10,
            20,
            500,
            None,
            None,
        )
        .expect("spawn /bin/sh");

        let start = Instant::now();
        let mut got_exit = None;
        while start.elapsed() < Duration::from_secs(2) {
            got_exit = session.events.lock().exit_status;
            if got_exit.is_some() {
                break;
            }
            thread::sleep(Duration::from_millis(5));
        }
        assert_eq!(got_exit, Some(7));
        assert_eq!(get_screen_line_text(&session.engine.lock(), 0), "eof_payload");
        assert!(session.flags.urgent_dirty.load(Ordering::Acquire));
        session.destroy();
    }

    #[test]
    fn test_resize_with_pty_defers_and_flushes_tiocswinsz() {
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &["sh".to_string(), "-c".to_string(), "cat".to_string()],
            &["TERM=xterm-256color".to_string()],
            40,
            5,
            10,
            20,
            500,
            None,
            None,
        )
        .expect("spawn /bin/sh");

        let fd = session.master_fd_owner.as_ref().unwrap().as_raw_fd();
        let read_winsize = |fd: RawFd| -> libc::winsize {
            let mut ws = unsafe { std::mem::zeroed::<libc::winsize>() };
            let rc = unsafe { libc::ioctl(fd, libc::TIOCGWINSZ as _, &mut ws) };
            assert_eq!(rc, 0);
            ws
        };

        let ws0 = read_winsize(fd);
        assert_eq!(ws0.ws_col, 40);
        assert_eq!(ws0.ws_row, 5);

        // Defer PTY notification during active pinch-zoom
        session.resize_with_pty(60, 10, 12, 24, false);
        {
            let eng = session.engine.lock();
            assert_eq!(eng.cols, 60);
            assert_eq!(eng.rows, 10);
        }
        let ws1 = read_winsize(fd);
        assert_eq!(ws1.ws_col, 40);
        assert_eq!(ws1.ws_row, 5);

        // Flush PTY notification even though engine cols/rows already match
        session.resize_with_pty(60, 10, 12, 24, true);
        let ws2 = read_winsize(fd);
        assert_eq!(ws2.ws_col, 60);
        assert_eq!(ws2.ws_row, 10);
        assert_eq!(ws2.ws_xpixel, 60 * 12);
        assert_eq!(ws2.ws_ypixel, 10 * 24);

        session.destroy();
    }

    #[test]
    fn test_real_pty_eof_flushes_unclosed_sync_update() {
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &[
                "sh".to_string(),
                "-c".to_string(),
                "printf '\\033[?2026hFinalEofFrame'".to_string(),
            ],
            &["TERM=xterm-256color".to_string()],
            40,
            5,
            10,
            20,
            500,
            None,
            None,
        )
        .expect("spawn /bin/sh");

        let start = Instant::now();
        let mut got_exit = None;
        while start.elapsed() < Duration::from_secs(2) {
            got_exit = session.events.lock().exit_status;
            if got_exit.is_some() {
                break;
            }
            thread::sleep(Duration::from_millis(5));
        }
        assert_eq!(got_exit, Some(0));
        assert_eq!(
            get_screen_line_text(&session.engine.lock(), 0),
            "FinalEofFrame"
        );
        session.destroy();
    }

    #[test]
    fn test_sync_update_expiry_flushes_buffered_dsr_reply_to_pty() {
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &[
                "sh".to_string(),
                "-c".to_string(),
                "stty -icanon -echo min 4 time 15; printf '\\033[?2026h\\033[5n'; reply=$(dd bs=4 count=1 2>/dev/null | od -An -tx1 | tr -d ' \\n'); printf 'REPLY=%s\\n' \"$reply\"".to_string(),
            ],
            &["TERM=xterm-256color".to_string()],
            40,
            5,
            10,
            20,
            500,
            None,
            None,
        )
        .expect("spawn /bin/sh");

        let start = Instant::now();
        let mut got_exit = None;
        while start.elapsed() < Duration::from_secs(3) {
            got_exit = session.events.lock().exit_status;
            if got_exit.is_some() {
                break;
            }
            thread::sleep(Duration::from_millis(10));
        }
        assert_eq!(got_exit, Some(0));
        let line0 = get_screen_line_text(&session.engine.lock(), 0);
        assert_eq!(
            line0, "REPLY=1b5b306e",
            "expected DSR reply (ESC[0n) flushed on sync timeout expiry, got: {line0:?}"
        );
        session.destroy();
    }

    #[test]
    fn test_destroy_does_not_deadlock_on_sighup_ignoring_child() {
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &["sh".to_string(), "-c".to_string(), "trap '' HUP; sleep 30".to_string()],
            &["TERM=xterm-256color".to_string()],
            40,
            5,
            10,
            20,
            500,
            None,
            None,
        )
        .expect("spawn /bin/sh");

        let t0 = Instant::now();
        session.destroy();
        assert!(
            t0.elapsed() < Duration::from_millis(500),
            "destroy() must return immediately without blocking on SIGHUP-ignoring child"
        );
    }

    #[test]
    fn test_destroy_skips_kill_after_child_reaped_on_eof() {
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &["sh".to_string(), "-c".to_string(), "exit 0".to_string()],
            &["TERM=xterm-256color".to_string()],
            40,
            5,
            10,
            20,
            500,
            None,
            None,
        )
        .expect("spawn /bin/sh");

        let start = Instant::now();
        while start.elapsed() < Duration::from_secs(2) {
            if session.child_reaped.load(Ordering::Acquire) {
                break;
            }
            thread::sleep(Duration::from_millis(5));
        }
        assert!(session.child_reaped.load(Ordering::Acquire));
        session.destroy();
        assert!(session.child_reaped.load(Ordering::Acquire));
    }

    #[test]
    fn test_background_session_suppresses_screen_only_wakeups() {
        assert_eq!(
            compute_poll_timeout_ms(true, false, false, None, true, false, 1000, 16),
            -1
        );
        assert!(!should_notify_ui(
            false, false, true, false, true, false, 512, false, 100, 110, 1000, 16
        ));

        // Metadata-only events (title, color palette) also suppress background wakeups.
        assert_eq!(
            compute_poll_timeout_ms(true, false, true, None, false, false, 1000, 16),
            -1
        );
        assert!(!should_notify_ui(
            false, true, false, false, true, false, 64, false, 0, 1000, 1000, 16
        ));

        // Urgent events (bell, clipboard, exit) must still wake UI even in background.
        assert_eq!(
            compute_poll_timeout_ms(true, true, false, None, true, false, 1000, 16),
            1
        );
        assert!(should_notify_ui(
            true, false, true, false, true, false, 0, false, 0, 1000, 0, 16
        ));

        // Foreground session respects dynamic frame intervals (60Hz=16ms, 120Hz=8ms, 165Hz=6ms) and interactive fast-path.
        assert_eq!(
            compute_poll_timeout_ms(true, false, false, None, true, true, 2, 16),
            14
        );
        assert_eq!(
            compute_poll_timeout_ms(true, false, false, None, true, true, 2, 8),
            6
        );
        assert_eq!(
            compute_poll_timeout_ms(true, false, false, None, true, true, 2, 6),
            4
        );
        assert!(!should_notify_ui(
            false, false, true, false, true, false, 1024, true, 0, 1000, 7, 8
        ));
        assert!(should_notify_ui(
            false, false, true, false, true, false, 1024, true, 0, 1000, 8, 8
        ));
        assert!(should_notify_ui(
            false, false, true, false, true, false, 1024, true, 990, 1000, 2, 16
        ));
        assert!(should_notify_ui(
            false, false, true, false, true, false, 65_536, true, 0, 1000, 16, 16
        ));

        // Clamp bounds 4..=100ms
        set_fg_frame_interval_ms(1);
        assert_eq!(fg_frame_interval_ms(), 4);
        set_fg_frame_interval_ms(200);
        assert_eq!(fg_frame_interval_ms(), 100);
        set_fg_frame_interval_ms(8);
        assert_eq!(fg_frame_interval_ms(), 8);
        set_fg_frame_interval_ms(DEFAULT_FG_FRAME_INTERVAL_MS);
    }

    #[test]
    fn test_fg_frame_interval_allows_power_save_throttling() {
        assert_eq!(clamp_fg_frame_interval_ms(1), 4);
        assert_eq!(clamp_fg_frame_interval_ms(33), 33);
        assert_eq!(clamp_fg_frame_interval_ms(50), 50);
        assert_eq!(clamp_fg_frame_interval_ms(200), 100);
    }

    #[test]
    fn test_parse_batch_grow_and_shrink() {
        let mut buf = vec![0u8; PARSE_BATCH_INITIAL_BYTES];
        assert_eq!(buf.len(), 16_384);

        // Partial read does not grow
        maybe_grow_parse_batch(&mut buf, 1024);
        assert_eq!(buf.len(), 16_384);

        // Full reads double up to PARSE_BATCH_MAX_BYTES (256 KB)
        while buf.len() < PARSE_BATCH_MAX_BYTES {
            let cur = buf.len();
            maybe_grow_parse_batch(&mut buf, cur);
        }
        assert_eq!(buf.len(), PARSE_BATCH_MAX_BYTES);

        // Further full read stays capped
        maybe_grow_parse_batch(&mut buf, PARSE_BATCH_MAX_BYTES);
        assert_eq!(buf.len(), PARSE_BATCH_MAX_BYTES);

        // Idle shrink returns length and capacity to initial 16 KB
        maybe_shrink_parse_batch(&mut buf);
        assert_eq!(buf.len(), PARSE_BATCH_INITIAL_BYTES);
        assert_eq!(buf.capacity(), PARSE_BATCH_INITIAL_BYTES);
    }

    #[test]
    fn test_idle_shrink_timeout_oneshot() {
        // When already at initial capacity, poll stays -1 indefinitely
        assert_eq!(
            compute_idle_shrink_timeout_ms(-1, PARSE_BATCH_INITIAL_BYTES, 0),
            (-1, false)
        );
        // When expanded and idle < 5s, schedules a single wakeup for the remaining duration
        assert_eq!(
            compute_idle_shrink_timeout_ms(-1, PARSE_BATCH_MAX_BYTES, 1_200),
            (3_800, false)
        );
        // Once elapsed >= 5s, signals immediate shrink and returns -1 poll timeout
        assert_eq!(
            compute_idle_shrink_timeout_ms(-1, PARSE_BATCH_MAX_BYTES, PARSE_BATCH_IDLE_SHRINK_MS),
            (-1, true)
        );
        // Active foreground frame timeout is never overridden
        assert_eq!(
            compute_idle_shrink_timeout_ms(16, PARSE_BATCH_MAX_BYTES, 1_200),
            (16, false)
        );
    }

    #[test]
    fn test_animation_resumes_on_background_to_foreground_transition() {
        use base64::engine::general_purpose::STANDARD;
        use base64::Engine as _;

        // Spawn a quiet child that prints a 2-frame running Kitty animation, then sleeps without writing more bytes
        let f1 = STANDARD.encode([255u8, 0, 0, 255]);
        let f2 = STANDARD.encode([0u8, 255, 0, 255]);
        let script = format!(
            "printf '\\033_Ga=T,f=32,s=1,v=1,i=77,q=2;{f1}\\033\\\\\\033_Ga=f,f=32,s=1,v=1,i=77,z=20,q=2;{f2}\\033\\\\\\033_Ga=a,i=77,s=3,v=1,q=2;\\033\\\\'; sleep 5"
        );
        let session = NativeSession::spawn(
            "/bin/sh",
            "/tmp",
            &["sh".to_string(), "-c".to_string(), script],
            &["TERM=xterm-256color".to_string()],
            80,
            24,
            8,
            16,
            200,
            None,
            None,
        )
        .expect("spawn sh");

        // Wait until the animation is ingested and running
        let deadline = Instant::now() + Duration::from_secs(3);
        while Instant::now() < deadline {
            if session.engine.lock().graphics.has_running_animations() {
                break;
            }
            std::thread::sleep(Duration::from_millis(10));
        }
        assert!(session.engine.lock().graphics.has_running_animations());

        // Move to background: reader_loop enters indefinite poll(-1)
        session.set_foreground(false);
        std::thread::sleep(Duration::from_millis(80));
        let gen_in_bg = session
            .engine
            .lock()
            .graphics
            .get_image(77)
            .expect("image 77")
            .generation;

        // Return to foreground with NO new PTY output: wake pipe must wake reader_loop and advance animation!
        session.set_foreground(true);
        let resume_deadline = Instant::now() + Duration::from_secs(2);
        let mut advanced = false;
        while Instant::now() < resume_deadline {
            let cur_gen = session
                .engine
                .lock()
                .graphics
                .get_image(77)
                .map(|i| i.generation)
                .unwrap_or(0);
            if cur_gen > gen_in_bg {
                advanced = true;
                break;
            }
            std::thread::sleep(Duration::from_millis(15));
        }
        session.destroy();
        assert!(advanced, "animation must resume advancing after background->foreground transition without PTY output");
    }

    #[test]
    fn test_should_notify_ui_on_eof_sync_flush_with_empty_batch() {
        assert!(
            should_notify_ui(
                false,
                false,
                true,
                true,  // hit_eof
                true,  // sync_inactive
                true,  // committed_sync_frame (flushed unclosed BSU on EOF)
                0,     // batch_len == 0
                true,
                0,
                1000,
                0,
                16,
            ),
            "flushing buffered sync frame on EOF must notify UI even when batch_len is 0"
        );
        assert!(
            !should_notify_ui(
                false, false, true, true, true, false, 0, true, 0, 1000, 0, 16
            ),
            "empty EOF without newly committed frame should defer to exit status wakeup"
        );
    }

    #[test]
    fn test_foreground_transition_wakes_reader_when_background_metadata_dirty() {
        let session = NativeSession::new_headless(80, 24, 8, 16, 200);
        let mut fds = [-1 as RawFd; 2];
        assert_eq!(unsafe { libc::pipe(fds.as_mut_ptr()) }, 0);
        unsafe {
            libc::fcntl(fds[0], libc::F_SETFL, libc::O_NONBLOCK);
            libc::fcntl(fds[1], libc::F_SETFL, libc::O_NONBLOCK);
        }
        session.lifecycle.lock().wake_write_fd = fds[1];

        // Clean background -> foreground transition should not spuriously wake reader_loop
        session.set_foreground(false);
        session.flags.screen_dirty.store(false, Ordering::SeqCst);
        session.flags.metadata_dirty.store(false, Ordering::SeqCst);
        session.flags.urgent_dirty.store(false, Ordering::SeqCst);
        session.flags.wakeup_in_flight.store(false, Ordering::SeqCst);
        session.set_foreground(true);
        let mut buf = [0u8; 4];
        let rc_clean = unsafe { libc::read(fds[0], buf.as_mut_ptr().cast(), buf.len()) };
        assert_eq!(rc_clean, -1, "clean foreground transition should not write wake pipe");

        // Background metadata update (e.g. OSC 0 title) sets metadata_dirty; returning to foreground must wake reader_loop
        session.set_foreground(false);
        session.append_direct(b"\x1b]0;BgTitle\x07");
        assert!(session.flags.metadata_dirty.load(Ordering::Acquire));
        session.set_foreground(true);
        let rc_dirty = unsafe { libc::read(fds[0], buf.as_mut_ptr().cast(), buf.len()) };
        assert_eq!(
            rc_dirty, 1,
            "returning to foreground with pending metadata_dirty must wake reader_loop"
        );

        // Clean up pipe fds before destroy
        session.lifecycle.lock().wake_write_fd = -1;
        unsafe {
            libc::close(fds[0]);
            libc::close(fds[1]);
        }
        let title = session.events.lock().title.clone();
        session.destroy();
        assert_eq!(title.as_deref(), Some("BgTitle"));
    }
}
