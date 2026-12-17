use std::ffi::CString;
use std::os::unix::io::RawFd;
use std::ptr;

pub struct PtyProcess {
    pub master_fd: RawFd,
    pub child_pid: libc::pid_t,
}

#[derive(Debug)]
struct OwnedExecArgs {
    _cmd: CString,
    _cwd: CString,
    _argv_cstrs: Vec<CString>,
    _env_cstrs: Vec<CString>,
    argv_ptrs: Vec<*const libc::c_char>,
    env_ptrs: Vec<*const libc::c_char>,
}

fn prepare_exec_args(
    cmd: &str,
    cwd: &str,
    args: &[String],
    env_vars: &[String],
) -> Result<OwnedExecArgs, String> {
    let cmd_cstr = CString::new(cmd).map_err(|_| "NUL byte in cmd".to_string())?;
    let cwd_cstr = CString::new(cwd).map_err(|_| "NUL byte in cwd".to_string())?;

    let mut argv_cstrs = Vec::with_capacity(args.len().max(1));
    if args.is_empty() {
        argv_cstrs.push(cmd_cstr.clone());
    } else {
        for arg in args {
            argv_cstrs.push(CString::new(arg.as_str()).map_err(|_| "NUL byte in arg".to_string())?);
        }
    }

    let mut env_cstrs = Vec::with_capacity(env_vars.len());
    for entry in env_vars {
        env_cstrs.push(CString::new(entry.as_str()).map_err(|_| "NUL byte in env".to_string())?);
    }

    let mut argv_ptrs: Vec<*const libc::c_char> = argv_cstrs.iter().map(|s| s.as_ptr()).collect();
    argv_ptrs.push(ptr::null());

    let mut env_ptrs: Vec<*const libc::c_char> = env_cstrs.iter().map(|s| s.as_ptr()).collect();
    env_ptrs.push(ptr::null());

    Ok(OwnedExecArgs {
        _cmd: cmd_cstr,
        _cwd: cwd_cstr,
        _argv_cstrs: argv_cstrs,
        _env_cstrs: env_cstrs,
        argv_ptrs,
        env_ptrs,
    })
}

extern "C" {
    static mut environ: *mut *mut libc::c_char;
}

fn parse_fd_name(bytes: &[u8]) -> Option<RawFd> {
    if bytes.is_empty() {
        return None;
    }
    let mut val: RawFd = 0;
    for &ch in bytes {
        if ch == 0 {
            break;
        }
        if !ch.is_ascii_digit() {
            return None;
        }
        val = val.checked_mul(10)?.checked_add((ch - b'0') as RawFd)?;
    }
    Some(val)
}

/// Async-signal-safe FD cleanup for the forked child before `execvp`:
/// never calls `opendir`/`malloc` (which can deadlock after `fork()` in a multithreaded JVM).
fn close_inherited_fds(keep_below: RawFd) {
    unsafe {
        let first_close = (keep_below.max(0) as libc::c_uint).saturating_add(1);
        #[cfg(all(target_os = "linux", not(target_os = "android")))]
        {
            if libc::syscall(
                libc::SYS_close_range,
                first_close as libc::c_long,
                libc::c_uint::MAX as libc::c_long,
                0 as libc::c_long,
            ) == 0
            {
                return;
            }
        }

        let dir_fd = libc::open(
            c"/proc/self/fd".as_ptr().cast::<libc::c_char>(),
            libc::O_RDONLY | libc::O_DIRECTORY | libc::O_CLOEXEC,
        );
        if dir_fd >= 0 {
            let mut buf = [0u8; 4096];
            let mut fds_to_close = [0 as RawFd; 256];
            // Re-scan after closing each batch because closing FDs mutates /proc/self/fd
            // mid-traversal and can otherwise skip entries on >150-FD processes.
            for _ in 0..32 {
                let mut closed_any = false;
                if libc::lseek(dir_fd, 0, libc::SEEK_SET) < 0 {
                    break;
                }
                loop {
                    let nread = libc::syscall(
                        libc::SYS_getdents64,
                        dir_fd as libc::c_long,
                        buf.as_mut_ptr() as libc::c_long,
                        buf.len() as libc::c_long,
                    );
                    if nread <= 0 {
                        break;
                    }
                    let nread = nread as usize;
                    let mut pos = 0usize;
                    let mut batch_count = 0usize;
                    while pos + 19 < nread {
                        let reclen = u16::from_ne_bytes([buf[pos + 16], buf[pos + 17]]) as usize;
                        if reclen < 20 || pos + reclen > nread {
                            break;
                        }
                        let name_slice = &buf[pos + 19..pos + reclen];
                        let nul_pos = name_slice
                            .iter()
                            .position(|&b| b == 0)
                            .unwrap_or(name_slice.len());
                        if let Some(fd_val) = parse_fd_name(&name_slice[..nul_pos]) {
                            if fd_val > keep_below && fd_val != dir_fd && batch_count < fds_to_close.len() {
                                fds_to_close[batch_count] = fd_val;
                                batch_count += 1;
                            }
                        }
                        pos += reclen;
                    }
                    for &fd_val in &fds_to_close[..batch_count] {
                        libc::close(fd_val);
                        closed_any = true;
                    }
                    if batch_count >= fds_to_close.len() {
                        break;
                    }
                }
                if !closed_any {
                    break;
                }
            }
            libc::close(dir_fd);
            return;
        }

        let max_fd = libc::sysconf(libc::_SC_OPEN_MAX);
        let limit = if max_fd > 0 {
            (max_fd as RawFd).min(4096)
        } else {
            1024
        };
        let mut fd = first_close as RawFd;
        while fd < limit {
            libc::close(fd);
            fd += 1;
        }
    }
}

#[allow(clippy::too_many_arguments)]
pub fn spawn_pty(
    cmd: &str,
    cwd: &str,
    args: &[String],
    env_vars: &[String],
    rows: u16,
    cols: u16,
    cell_width: u16,
    cell_height: u16,
) -> Result<PtyProcess, String> {
    let owned = prepare_exec_args(cmd, cwd, args, env_vars)?;

    unsafe {
        let ptm = libc::posix_openpt(libc::O_RDWR | libc::O_CLOEXEC);
        if ptm < 0 {
            return Err("posix_openpt failed".to_string());
        }

        let mut pts_name = [0 as libc::c_char; 256];
        if libc::grantpt(ptm) != 0
            || libc::unlockpt(ptm) != 0
            || libc::ptsname_r(ptm, pts_name.as_mut_ptr(), pts_name.len()) != 0
        {
            libc::close(ptm);
            return Err("pts setup failed".to_string());
        }

        let mut tio: libc::termios = std::mem::zeroed();
        if libc::tcgetattr(ptm, &mut tio) == 0 {
            tio.c_iflag |= libc::IUTF8;
            tio.c_iflag &= !(libc::IXON | libc::IXOFF);
            libc::tcsetattr(ptm, libc::TCSANOW, &tio);
        }

        let ws = libc::winsize {
            ws_row: rows.max(1),
            ws_col: cols.max(1),
            ws_xpixel: cols.saturating_mul(cell_width),
            ws_ypixel: rows.saturating_mul(cell_height),
        };
        libc::ioctl(ptm, libc::TIOCSWINSZ as _, &ws);

        let pid = libc::fork();
        if pid < 0 {
            libc::close(ptm);
            return Err("fork failed".to_string());
        }

        if pid == 0 {
            // Child side: async-signal-safe calls only, no heap allocation or locks.
            let mut empty_mask: libc::sigset_t = std::mem::zeroed();
            libc::sigemptyset(&mut empty_mask);
            libc::sigprocmask(libc::SIG_SETMASK, &empty_mask, ptr::null_mut());

            for sig in [
                libc::SIGPIPE,
                libc::SIGINT,
                libc::SIGQUIT,
                libc::SIGTERM,
                libc::SIGCHLD,
                libc::SIGHUP,
                libc::SIGTSTP,
                libc::SIGTTIN,
                libc::SIGTTOU,
            ] {
                libc::signal(sig, libc::SIG_DFL);
            }

            libc::setsid();

            let pts = libc::open(pts_name.as_ptr(), libc::O_RDWR);
            if pts < 0 {
                libc::_exit(127);
            }
            libc::close(ptm);

            libc::ioctl(pts, libc::TIOCSCTTY as _, 0);
            libc::dup2(pts, 0);
            libc::dup2(pts, 1);
            libc::dup2(pts, 2);
            if pts > 2 {
                libc::close(pts);
            }

            close_inherited_fds(2);

            // Async-signal-safe environment replacement (avoids clearenv/putenv heap locks after fork).
            environ = owned.env_ptrs.as_ptr() as *mut *mut libc::c_char;

            if !cwd.is_empty() {
                libc::chdir(owned._cwd.as_ptr());
            }

            libc::ioctl(0, libc::TIOCSWINSZ as _, &ws);
            libc::execvp(owned._cmd.as_ptr(), owned.argv_ptrs.as_ptr());
            libc::_exit(127);
        }

        Ok(PtyProcess {
            master_fd: ptm,
            child_pid: pid,
        })
    }
}

pub fn set_pty_window_size(
    fd: RawFd,
    rows: u16,
    cols: u16,
    cell_width: u16,
    cell_height: u16,
) {
    if fd < 0 {
        return;
    }
    let ws = libc::winsize {
        ws_row: rows.max(1),
        ws_col: cols.max(1),
        ws_xpixel: cols.saturating_mul(cell_width),
        ws_ypixel: rows.saturating_mul(cell_height),
    };
    unsafe {
        libc::ioctl(fd, libc::TIOCSWINSZ as _, &ws);
    }
}

pub fn kill_child(pid: libc::pid_t, signal: i32) {
    if pid > 0 {
        unsafe {
            if libc::kill(-pid, signal) != 0 {
                libc::kill(pid, signal);
            }
        }
    }
}

#[allow(dead_code)]
pub fn wait_child_cancellable(
    pid: libc::pid_t,
    cancelled: &std::sync::atomic::AtomicBool,
) -> Option<i32> {
    wait_child_cancellable_with_wake(pid, cancelled, None)
}

#[cfg(target_os = "android")]
fn android_pidfd_open_allowed() -> bool {
    use std::sync::OnceLock;
    static ALLOWED: OnceLock<bool> = OnceLock::new();
    *ALLOWED.get_or_init(|| unsafe {
        let sym = libc::dlsym(
            libc::RTLD_DEFAULT,
            c"android_get_device_api_level".as_ptr(),
        );
        if sym.is_null() {
            return false;
        }
        let get_api: extern "C" fn() -> libc::c_int = std::mem::transmute(sym);
        get_api() >= 31
    })
}

#[cfg(all(target_os = "linux", not(target_os = "android")))]
#[inline]
fn android_pidfd_open_allowed() -> bool {
    true
}

pub fn wait_child_cancellable_with_wake(
    pid: libc::pid_t,
    cancelled: &std::sync::atomic::AtomicBool,
    wake_read_fd: Option<libc::c_int>,
) -> Option<i32> {
    wait_child_cancellable_with_guard(pid, cancelled, wake_read_fd, None)
}

pub fn wait_child_cancellable_with_guard(
    pid: libc::pid_t,
    cancelled: &std::sync::atomic::AtomicBool,
    wake_read_fd: Option<libc::c_int>,
    child_reap_lock: Option<&parking_lot::Mutex<bool>>,
) -> Option<i32> {
    if pid <= 0 {
        return Some(0);
    }
    let mut status: libc::c_int = 0;

    let try_wait_nonblocking = |status: &mut libc::c_int| -> Result<libc::pid_t, Option<i32>> {
        if let Some(lock) = child_reap_lock {
            let mut reaped = lock.lock();
            if *reaped {
                return Err(Some(0));
            }
            let rc = unsafe { libc::waitpid(pid, status, libc::WNOHANG) };
            if rc == pid {
                *reaped = true;
                return Ok(rc);
            }
            if rc < 0 {
                let err = std::io::Error::last_os_error().raw_os_error();
                if err == Some(libc::EINTR) {
                    return Ok(-1); // retry
                }
                *reaped = true;
                return Err(Some(0));
            }
            Ok(rc)
        } else {
            let rc = unsafe { libc::waitpid(pid, status, libc::WNOHANG) };
            if rc < 0 {
                let err = std::io::Error::last_os_error().raw_os_error();
                if err == Some(libc::EINTR) {
                    return Ok(-1);
                }
                return Err(Some(0));
            }
            Ok(rc)
        }
    };

    #[cfg(any(target_os = "linux", target_os = "android"))]
    if android_pidfd_open_allowed() {
        if let Some(wfd) = wake_read_fd {
            if wfd >= 0 {
                let pidfd = unsafe { libc::syscall(libc::SYS_pidfd_open, pid, 0 as libc::c_uint) as libc::c_int };
                if pidfd >= 0 {
                    loop {
                        if cancelled.load(std::sync::atomic::Ordering::Acquire) {
                            unsafe { libc::close(pidfd); }
                            return None;
                        }
                        match try_wait_nonblocking(&mut status) {
                            Ok(rc) if rc == pid => {
                                unsafe { libc::close(pidfd); }
                                return Some(decode_wait_status(status));
                            }
                            Ok(-1) => continue,
                            Ok(_) => {}
                            Err(res) => {
                                unsafe { libc::close(pidfd); }
                                return res;
                            }
                        }
                        let mut pfds = [
                            libc::pollfd {
                                fd: pidfd,
                                events: libc::POLLIN,
                                revents: 0,
                            },
                            libc::pollfd {
                                fd: wfd,
                                events: libc::POLLIN,
                                revents: 0,
                            },
                        ];
                        let poll_rc = unsafe { libc::poll(pfds.as_mut_ptr(), 2, -1) };
                        if poll_rc < 0 {
                            let err = std::io::Error::last_os_error().raw_os_error();
                            if err == Some(libc::EINTR) {
                                continue;
                            }
                            break;
                        }
                        if (pfds[1].revents & (libc::POLLIN | libc::POLLHUP | libc::POLLERR)) != 0 {
                            if cancelled.load(std::sync::atomic::Ordering::Acquire) {
                                unsafe { libc::close(pidfd); }
                                return None;
                            }
                            if (pfds[1].revents & libc::POLLIN) != 0 {
                                let mut drain = [0u8; 64];
                                loop {
                                    let r = unsafe { libc::read(wfd, drain.as_mut_ptr().cast(), drain.len()) };
                                    if r <= 0 {
                                        break;
                                    }
                                }
                            }
                        }
                        if (pfds[0].revents & (libc::POLLIN | libc::POLLERR | libc::POLLHUP)) != 0 {
                            continue;
                        }
                    }
                    unsafe { libc::close(pidfd); }
                }
            }
        }
    }

    let mut sleep_ms = 5u64;
    loop {
        if cancelled.load(std::sync::atomic::Ordering::Acquire) {
            return None;
        }
        match try_wait_nonblocking(&mut status) {
            Ok(rc) if rc == pid => break,
            Ok(-1) => continue,
            Ok(_) => {}
            Err(res) => return res,
        }
        if let Some(wfd) = wake_read_fd.filter(|&fd| fd >= 0) {
            let mut pfd = libc::pollfd {
                fd: wfd,
                events: libc::POLLIN,
                revents: 0,
            };
            let poll_rc = unsafe { libc::poll(&mut pfd, 1, sleep_ms as libc::c_int) };
            if poll_rc > 0 && cancelled.load(std::sync::atomic::Ordering::Acquire) {
                return None;
            }
        } else {
            std::thread::sleep(std::time::Duration::from_millis(sleep_ms));
        }
        sleep_ms = (sleep_ms * 2).min(2000);
    }
    Some(decode_wait_status(status))
}

#[inline]
fn decode_wait_status(status: libc::c_int) -> i32 {
    if libc::WIFEXITED(status) {
        libc::WEXITSTATUS(status)
    } else if libc::WIFSIGNALED(status) {
        -libc::WTERMSIG(status)
    } else {
        0
    }
}

pub fn wait_child(pid: libc::pid_t) -> i32 {
    if pid <= 0 {
        return 0;
    }
    let mut status: libc::c_int = 0;
    loop {
        let rc = unsafe { libc::waitpid(pid, &mut status, 0) };
        if rc < 0 {
            let err = std::io::Error::last_os_error().raw_os_error();
            if err == Some(libc::EINTR) {
                continue;
            }
            return 0;
        }
        break;
    }
    if libc::WIFEXITED(status) {
        libc::WEXITSTATUS(status)
    } else if libc::WIFSIGNALED(status) {
        -libc::WTERMSIG(status)
    } else {
        0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_parse_fd_name() {
        assert_eq!(parse_fd_name(b"0"), Some(0));
        assert_eq!(parse_fd_name(b"42"), Some(42));
        assert_eq!(parse_fd_name(b"123\0"), Some(123));
        assert_eq!(parse_fd_name(b"."), None);
        assert_eq!(parse_fd_name(b".."), None);
        assert_eq!(parse_fd_name(b""), None);
        assert_eq!(parse_fd_name(b"12a"), None);
    }

    #[test]
    fn test_spawn_pty_replaces_environ_and_closes_extra_fds() {
        let mut pipe_fds = [-1 as RawFd; 2];
        assert_eq!(unsafe { libc::pipe(pipe_fds.as_mut_ptr()) }, 0);
        let extra_fd = 60 as RawFd;
        assert_eq!(unsafe { libc::dup2(pipe_fds[0], extra_fd) }, extra_fd);
        unsafe { libc::close(pipe_fds[0]) };
        let extra_write_fd = pipe_fds[1];

        let cmd = format!(
            "printf 'ENV=%s;FD=%s\\n' \"$TERMUX_TEST_VAR\" \"$(ls /proc/self/fd 2>/dev/null | grep -cx {extra_fd})\""
        );
        let proc = spawn_pty(
            "/bin/sh",
            "/tmp",
            &["sh".to_string(), "-c".to_string(), cmd],
            &[
                "PATH=/bin:/usr/bin".to_string(),
                "TERMUX_TEST_VAR=rust_ok".to_string(),
            ],
            24,
            80,
            10,
            20,
        )
        .expect("spawn_pty");

        let mut out = Vec::new();
        let mut buf = [0u8; 256];
        loop {
            let n = unsafe { libc::read(proc.master_fd, buf.as_mut_ptr().cast(), buf.len()) };
            if n > 0 {
                out.extend_from_slice(&buf[..n as usize]);
                if String::from_utf8_lossy(&out).contains("ENV=rust_ok;FD=0") {
                    break;
                }
            } else {
                break;
            }
        }
        unsafe {
            libc::close(proc.master_fd);
            libc::close(extra_fd);
            libc::close(extra_write_fd);
        }
        let _ = wait_child(proc.child_pid);
        let text = String::from_utf8_lossy(&out);
        assert!(
            text.contains("ENV=rust_ok;FD=0"),
            "expected clean env and closed extra fd, got: {text:?}"
        );
    }
}
