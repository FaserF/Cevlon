// SPDX-License-Identifier: GPL-3.0-only
//! Native Windows Service supervisor (`CevlonService.exe`) for pre-login headless execution.
//!
//! Launches `<exe> --headless --data-dir <dir>` inside a Windows Job Object configured with
//! `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE`. When an interactive GUI session signals
//! `Global\CevlonInteractiveActive` or writes `<data-dir>\interactive.lock` with a live PID,
//! the headless child is terminated within ~1s so ports `:8765`, `:8766`, and `:8000` hand off
//! cleanly. When the GUI exits, headless mode restarts automatically within ~2s.

use std::path::{Path, PathBuf};
use std::time::Duration;

const DEFAULT_SERVICE_NAME: &str = "CevlonService";
const DEFAULT_DATA_DIR: &str = r"C:\ProgramData\FaserF\Cevlon";
const DEFAULT_EXE_NAME: &str = "Cevlon.exe";
const LOCK_FILE_NAME: &str = "interactive.lock";
const POLL_INTERVAL: Duration = Duration::from_millis(400);
const RESTART_DELAY: Duration = Duration::from_millis(1500);

#[derive(Debug, Clone, PartialEq, Eq)]
struct ServiceConfig {
    service_name: String,
    exe_path: PathBuf,
    data_dir: PathBuf,
    run_foreground: bool,
}

impl ServiceConfig {
    fn parse(args: impl IntoIterator<Item = String>) -> Self {
        let mut service_name = DEFAULT_SERVICE_NAME.to_string();
        let mut exe_path: Option<PathBuf> = None;
        let mut data_dir = PathBuf::from(DEFAULT_DATA_DIR);
        let mut run_foreground = false;

        let mut iter = args.into_iter();
        while let Some(arg) = iter.next() {
            match arg.as_str() {
                "--service-name" => {
                    if let Some(v) = iter.next() {
                        service_name = v;
                    }
                }
                "--exe" => {
                    if let Some(v) = iter.next() {
                        exe_path = Some(PathBuf::from(v));
                    }
                }
                "--data-dir" => {
                    if let Some(v) = iter.next() {
                        data_dir = PathBuf::from(v);
                    }
                }
                "--run-foreground" => run_foreground = true,
                _ => {}
            }
        }

        let exe_path = exe_path.unwrap_or_else(|| {
            std::env::current_exe()
                .ok()
                .and_then(|p| p.parent().map(|d| d.join(DEFAULT_EXE_NAME)))
                .unwrap_or_else(|| PathBuf::from(DEFAULT_EXE_NAME))
        });

        Self {
            service_name,
            exe_path,
            data_dir,
            run_foreground,
        }
    }
}

fn interactive_lock_path(data_dir: &Path) -> PathBuf {
    data_dir.join(LOCK_FILE_NAME)
}

fn build_headless_args(data_dir: &Path) -> Vec<String> {
    vec![
        "--headless".to_string(),
        "--data-dir".to_string(),
        data_dir.to_string_lossy().to_string(),
    ]
}

fn parse_lock_pid(content: &str) -> Option<u32> {
    content.lines().next()?.trim().parse::<u32>().ok().filter(|&pid| pid > 0)
}

fn is_interactive_lock_active(data_dir: &Path, pid_alive: impl Fn(u32) -> bool) -> bool {
    let lock_path = interactive_lock_path(data_dir);
    let Ok(content) = std::fs::read_to_string(&lock_path) else {
        return false;
    };
    match parse_lock_pid(&content) {
        Some(pid) => pid_alive(pid),
        None => false,
    }
}

fn restart_backoff(consecutive_failures: u32) -> Duration {
    if consecutive_failures == 0 {
        RESTART_DELAY
    } else {
        Duration::from_secs(u64::from(consecutive_failures.min(5)) * 2)
    }
}

#[cfg(windows)]
mod win_service {
    use super::*;
    use std::ffi::c_void;
    use std::os::windows::ffi::OsStrExt;
    use std::os::windows::io::AsRawHandle;
    use std::process::{Child, Command, Stdio};
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::{Mutex, OnceLock};
    use std::time::Instant;
    use windows::Win32::Foundation::{
        CloseHandle, ERROR_SUCCESS, HANDLE, WAIT_OBJECT_0, WAIT_TIMEOUT,
    };
    use windows::Win32::System::JobObjects::{
        AssignProcessToJobObject, CreateJobObjectW, JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
        JOBOBJECT_EXTENDED_LIMIT_INFORMATION, JobObjectExtendedLimitInformation,
        SetInformationJobObject,
    };
    use windows::Win32::System::Services::{
        RegisterServiceCtrlHandlerExW, SERVICE_ACCEPT_SHUTDOWN, SERVICE_ACCEPT_STOP,
        SERVICE_CONTROL_INTERROGATE, SERVICE_CONTROL_SHUTDOWN, SERVICE_CONTROL_STOP,
        SERVICE_RUNNING, SERVICE_START_PENDING, SERVICE_STATUS, SERVICE_STATUS_HANDLE,
        SERVICE_STOP_PENDING, SERVICE_STOPPED, SERVICE_TABLE_ENTRYW, SERVICE_WIN32_OWN_PROCESS,
        SetServiceStatus, StartServiceCtrlDispatcherW,
    };
    use windows::Win32::System::Threading::{
        OpenEventW, OpenProcess, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SYNCHRONIZE,
        SYNCHRONIZATION_SYNCHRONIZE, WaitForSingleObject,
    };
    use windows::core::{PCWSTR, PWSTR};

    const INTERACTIVE_EVENT_NAME: &str = r"Global\CevlonInteractiveActive";

    static CONFIG: OnceLock<ServiceConfig> = OnceLock::new();
    static STOP_REQUESTED: AtomicBool = AtomicBool::new(false);
    static STATUS_HANDLE: Mutex<usize> = Mutex::new(0);

    fn to_wide(s: &str) -> Vec<u16> {
        std::ffi::OsStr::new(s).encode_wide().chain(std::iter::once(0)).collect()
    }

    fn is_pid_alive(pid: u32) -> bool {
        unsafe {
            let Ok(handle) =
                OpenProcess(PROCESS_SYNCHRONIZE | PROCESS_QUERY_LIMITED_INFORMATION, false, pid)
            else {
                return false;
            };
            let wait = WaitForSingleObject(handle, 0);
            let _ = CloseHandle(handle);
            wait == WAIT_TIMEOUT
        }
    }

    fn is_interactive_event_signaled() -> bool {
        let wide = to_wide(INTERACTIVE_EVENT_NAME);
        unsafe {
            let Ok(handle) = OpenEventW(SYNCHRONIZATION_SYNCHRONIZE, false, PCWSTR(wide.as_ptr()))
            else {
                return false;
            };
            let wait = WaitForSingleObject(handle, 0);
            let _ = CloseHandle(handle);
            wait == WAIT_OBJECT_0
        }
    }

    fn is_interactive_active(data_dir: &Path) -> bool {
        is_interactive_event_signaled() || is_interactive_lock_active(data_dir, is_pid_alive)
    }

    fn create_kill_on_close_job() -> Option<HANDLE> {
        unsafe {
            let job = CreateJobObjectW(None, PCWSTR::null()).ok()?;
            let mut info = JOBOBJECT_EXTENDED_LIMIT_INFORMATION::default();
            info.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
            let ok = SetInformationJobObject(
                job,
                JobObjectExtendedLimitInformation,
                &info as *const _ as *const c_void,
                std::mem::size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32,
            );
            if ok.is_ok() {
                Some(job)
            } else {
                let _ = CloseHandle(job);
                None
            }
        }
    }

    fn assign_child_to_job(job: HANDLE, child: &Child) {
        let raw = child.as_raw_handle();
        unsafe {
            let _ = AssignProcessToJobObject(job, HANDLE(raw));
        }
    }

    fn set_status(state: windows::Win32::System::Services::SERVICE_STATUS_CURRENT_STATE, controls: u32) {
        let raw = *STATUS_HANDLE.lock().unwrap_or_else(|e| e.into_inner());
        if raw == 0 {
            return;
        }
        let status = SERVICE_STATUS {
            dwServiceType: SERVICE_WIN32_OWN_PROCESS,
            dwCurrentState: state,
            dwControlsAccepted: controls,
            dwWin32ExitCode: ERROR_SUCCESS.0,
            dwServiceSpecificExitCode: 0,
            dwCheckPoint: 0,
            dwWaitHint: 5000,
        };
        unsafe {
            let _ = SetServiceStatus(SERVICE_STATUS_HANDLE(raw as *mut c_void), &status);
        }
    }

    unsafe extern "system" fn control_handler(
        control: u32,
        _event_type: u32,
        _event_data: *mut c_void,
        _context: *mut c_void,
    ) -> u32 {
        match control {
            SERVICE_CONTROL_STOP | SERVICE_CONTROL_SHUTDOWN => {
                STOP_REQUESTED.store(true, Ordering::SeqCst);
                set_status(SERVICE_STOP_PENDING, 0);
                ERROR_SUCCESS.0
            }
            SERVICE_CONTROL_INTERROGATE => ERROR_SUCCESS.0,
            _ => ERROR_SUCCESS.0,
        }
    }

    fn run_supervisor(cfg: &ServiceConfig) {
        let _ = std::fs::create_dir_all(&cfg.data_dir);
        let job = create_kill_on_close_job();
        let mut child: Option<Child> = None;
        let mut last_spawn: Option<Instant> = None;
        let mut consecutive_failures: u32 = 0;

        while !STOP_REQUESTED.load(Ordering::SeqCst) {
            let interactive = is_interactive_active(&cfg.data_dir);
            if interactive {
                if let Some(mut c) = child.take() {
                    let _ = c.kill();
                    let _ = c.wait();
                }
                std::thread::sleep(POLL_INTERVAL);
                continue;
            }

            if let Some(c) = child.as_mut() {
                match c.try_wait() {
                    Ok(Some(_)) => {
                        child = None;
                        let ran_briefly = last_spawn
                            .map(|t| t.elapsed() < Duration::from_secs(10))
                            .unwrap_or(true);
                        consecutive_failures = if ran_briefly {
                            consecutive_failures.saturating_add(1)
                        } else {
                            0
                        };
                        std::thread::sleep(restart_backoff(consecutive_failures));
                        continue;
                    }
                    Ok(None) => {
                        std::thread::sleep(POLL_INTERVAL);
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
                    .stdout(Stdio::null())
                    .stderr(Stdio::null())
                    .spawn();
                if let Ok(c) = spawned {
                    if let Some(j) = job {
                        assign_child_to_job(j, &c);
                    }
                    last_spawn = Some(Instant::now());
                    child = Some(c);
                } else {
                    consecutive_failures = consecutive_failures.saturating_add(1);
                    std::thread::sleep(restart_backoff(consecutive_failures));
                    continue;
                }
            }
            std::thread::sleep(POLL_INTERVAL);
        }

        if let Some(mut c) = child.take() {
            let _ = c.kill();
            let _ = c.wait();
        }
        if let Some(j) = job {
            unsafe {
                let _ = CloseHandle(j);
            }
        }
    }

    unsafe extern "system" fn service_main(_argc: u32, _argv: *mut PWSTR) {
        let Some(cfg) = CONFIG.get() else {
            return;
        };
        let wide_name = to_wide(&cfg.service_name);
        let handle = unsafe {
            RegisterServiceCtrlHandlerExW(
                PCWSTR(wide_name.as_ptr()),
                Some(control_handler),
                None,
            )
        };
        let Ok(handle) = handle else {
            return;
        };
        *STATUS_HANDLE.lock().unwrap_or_else(|e| e.into_inner()) = handle.0 as usize;
        set_status(SERVICE_START_PENDING, 0);
        set_status(SERVICE_RUNNING, SERVICE_ACCEPT_STOP | SERVICE_ACCEPT_SHUTDOWN);
        run_supervisor(cfg);
        set_status(SERVICE_STOPPED, 0);
    }

    pub fn entry(cfg: ServiceConfig) -> anyhow::Result<()> {
        if cfg.run_foreground {
            run_supervisor(&cfg);
            return Ok(());
        }
        let service_name = cfg.service_name.clone();
        let _ = CONFIG.set(cfg);
        let mut wide_name = to_wide(&service_name);
        let table = [
            SERVICE_TABLE_ENTRYW {
                lpServiceName: PWSTR(wide_name.as_mut_ptr()),
                lpServiceProc: Some(service_main),
            },
            SERVICE_TABLE_ENTRYW {
                lpServiceName: PWSTR::null(),
                lpServiceProc: None,
            },
        ];
        unsafe {
            StartServiceCtrlDispatcherW(table.as_ptr())?;
        }
        Ok(())
    }
}

fn main() -> anyhow::Result<()> {
    let cfg = ServiceConfig::parse(std::env::args().skip(1));
    #[cfg(windows)]
    {
        return win_service::entry(cfg);
    }
    #[cfg(not(windows))]
    {
        if cfg.run_foreground {
            println!(
                "cevlon-service foreground stub: exe={} data_dir={}",
                cfg.exe_path.display(),
                cfg.data_dir.display()
            );
            return Ok(());
        }
        anyhow::bail!("cevlon-service runs as a Windows Service; pass --run-foreground for inspection");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_defaults_and_overrides() {
        let cfg = ServiceConfig::parse([
            "--service-name".to_string(),
            "CevlonTest".to_string(),
            "--exe".to_string(),
            r"C:\Program Files\Cevlon\Cevlon.exe".to_string(),
            "--data-dir".to_string(),
            r"D:\Data\Cevlon".to_string(),
            "--run-foreground".to_string(),
        ]);
        assert_eq!(cfg.service_name, "CevlonTest");
        assert_eq!(cfg.exe_path, PathBuf::from(r"C:\Program Files\Cevlon\Cevlon.exe"));
        assert_eq!(cfg.data_dir, PathBuf::from(r"D:\Data\Cevlon"));
        assert!(cfg.run_foreground);
    }

    #[test]
    fn builds_headless_arguments() {
        let args = build_headless_args(Path::new(r"C:\ProgramData\FaserF\Cevlon"));
        assert_eq!(args, vec!["--headless", "--data-dir", r"C:\ProgramData\FaserF\Cevlon"]);
    }

    #[test]
    fn detects_active_lock_file_pid() {
        let tmp = std::env::temp_dir().join(format!("cevlon-svc-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        assert!(!is_interactive_lock_active(&tmp, |_| true));

        std::fs::write(interactive_lock_path(&tmp), "4242\n").unwrap();
        assert!(is_interactive_lock_active(&tmp, |pid| pid == 4242));
        assert!(!is_interactive_lock_active(&tmp, |pid| pid == 9999));

        std::fs::write(interactive_lock_path(&tmp), "invalid\n").unwrap();
        assert!(!is_interactive_lock_active(&tmp, |_| true));
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn computes_bounded_restart_backoff() {
        assert_eq!(restart_backoff(0), RESTART_DELAY);
        assert_eq!(restart_backoff(1), Duration::from_secs(2));
        assert_eq!(restart_backoff(10), Duration::from_secs(10));
    }
}
