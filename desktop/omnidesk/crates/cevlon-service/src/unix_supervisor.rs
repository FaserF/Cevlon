// SPDX-License-Identifier: GPL-3.0-only
//! Foreground child-process supervisor for non-Windows hosts (`--run-foreground`).
//!
//! Spawns `<exe> --headless --data-dir <dir>` with bounded crash-restart backoff, pauses
//! while `<data-dir>/interactive.lock` references a live PID, and shuts the child down
//! cleanly on `SIGTERM` / `SIGINT`.

use std::process::{Child, Command, Stdio};
use std::time::{Duration, Instant};

use crate::{
    POLL_INTERVAL, ServiceConfig, build_headless_args, is_interactive_lock_active, restart_backoff,
};

const STABLE_RUNTIME: Duration = Duration::from_secs(10);
const SLEEP_SLICE: Duration = Duration::from_millis(100);
const GRACEFUL_SHUTDOWN_TIMEOUT: Duration = Duration::from_secs(2);
const SHUTDOWN_POLL: Duration = Duration::from_millis(50);

#[cfg(unix)]
mod sig {
    use std::ffi::c_int;
    use std::process::Child;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::time::Instant;

    use super::{GRACEFUL_SHUTDOWN_TIMEOUT, SHUTDOWN_POLL};

    const SIGINT: c_int = 2;
    const SIGTERM: c_int = 15;
    const EPERM: i32 = 1;

    type Sighandler = extern "C" fn(c_int);

    unsafe extern "C" {
        fn signal(signum: c_int, handler: Sighandler) -> usize;
        fn kill(pid: c_int, sig: c_int) -> c_int;
    }

    static STOP_REQUESTED: AtomicBool = AtomicBool::new(false);

    extern "C" fn handle_stop_signal(_sig: c_int) {
        STOP_REQUESTED.store(true, Ordering::SeqCst);
    }

    pub fn install() {
        STOP_REQUESTED.store(false, Ordering::SeqCst);
        unsafe {
            let _ = signal(SIGINT, handle_stop_signal);
            let _ = signal(SIGTERM, handle_stop_signal);
        }
    }

    pub fn stop_requested() -> bool {
        STOP_REQUESTED.load(Ordering::SeqCst)
    }

    pub fn is_pid_alive(pid: u32) -> bool {
        let Ok(raw_pid) = c_int::try_from(pid) else {
            return false;
        };
        let rc = unsafe { kill(raw_pid, 0) };
        if rc == 0 {
            return true;
        }
        std::io::Error::last_os_error().raw_os_error() == Some(EPERM)
    }

    pub fn terminate_child(child: &mut Child) {
        if let Ok(raw_pid) = c_int::try_from(child.id()) {
            let _ = unsafe { kill(raw_pid, SIGTERM) };
        }
        let deadline = Instant::now() + GRACEFUL_SHUTDOWN_TIMEOUT;
        while Instant::now() < deadline {
            match child.try_wait() {
                Ok(Some(_)) => return,
                Ok(None) => std::thread::sleep(SHUTDOWN_POLL),
                Err(_) => break,
            }
        }
        let _ = child.kill();
        let _ = child.wait();
    }
}

#[cfg(not(unix))]
mod sig {
    use std::process::Child;

    pub fn install() {}

    pub fn stop_requested() -> bool {
        false
    }

    pub fn is_pid_alive(_pid: u32) -> bool {
        false
    }

    pub fn terminate_child(child: &mut Child) {
        let _ = child.kill();
        let _ = child.wait();
    }
}

fn sleep_interruptible(duration: Duration, stop_fn: impl Fn() -> bool) {
    let mut remaining = duration;
    while !remaining.is_zero() {
        if stop_fn() {
            return;
        }
        let step = remaining.min(SLEEP_SLICE);
        std::thread::sleep(step);
        remaining = remaining.saturating_sub(step);
    }
}

pub fn run_foreground(cfg: &ServiceConfig) -> anyhow::Result<()> {
    sig::install();
    let _ = std::fs::create_dir_all(&cfg.data_dir);

    let mut child: Option<Child> = None;
    let mut last_spawn: Option<Instant> = None;
    let mut consecutive_failures: u32 = 0;

    while !sig::stop_requested() {
        if is_interactive_lock_active(&cfg.data_dir, sig::is_pid_alive) {
            if let Some(mut c) = child.take() {
                sig::terminate_child(&mut c);
            }
            sleep_interruptible(POLL_INTERVAL, sig::stop_requested);
            continue;
        }

        if let Some(c) = child.as_mut() {
            match c.try_wait() {
                Ok(Some(_)) => {
                    child = None;
                    let ran_briefly = last_spawn
                        .map(|t| t.elapsed() < STABLE_RUNTIME)
                        .unwrap_or(true);
                    consecutive_failures = if ran_briefly {
                        consecutive_failures.saturating_add(1)
                    } else {
                        0
                    };
                    sleep_interruptible(restart_backoff(consecutive_failures), sig::stop_requested);
                    continue;
                }
                Ok(None) => {
                    sleep_interruptible(POLL_INTERVAL, sig::stop_requested);
                    continue;
                }
                Err(_) => {
                    child = None;
                }
            }
        }

        if cfg.exe_path.is_file() {
            let spawned = Command::new(&cfg.exe_path)
                .args(build_headless_args(&cfg.data_dir))
                .stdin(Stdio::null())
                .stdout(Stdio::inherit())
                .stderr(Stdio::inherit())
                .spawn();
            match spawned {
                Ok(c) => {
                    last_spawn = Some(Instant::now());
                    child = Some(c);
                }
                Err(_) => {
                    consecutive_failures = consecutive_failures.saturating_add(1);
                    sleep_interruptible(restart_backoff(consecutive_failures), sig::stop_requested);
                    continue;
                }
            }
        } else {
            eprintln!("cevlon-service: target binary missing: {}", cfg.exe_path.display());
        }
        sleep_interruptible(POLL_INTERVAL, sig::stop_requested);
    }

    if let Some(mut c) = child.take() {
        sig::terminate_child(&mut c);
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sleep_interruptible_exits_immediately_when_stopped() {
        let start = Instant::now();
        sleep_interruptible(Duration::from_secs(5), || true);
        assert!(start.elapsed() < Duration::from_millis(200));
    }
}
