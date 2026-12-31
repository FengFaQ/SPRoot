#[cfg(unix)]
use std::os::unix::process::CommandExt;
use std::{
    env,
    ffi::{CStr, CString},
    path::PathBuf,
    process::Command,
};

use anyhow::{Ok, Result};
#[cfg(unix)]
use getopts::Options;
use rustix::thread::{Gid, Uid, set_thread_groups, set_thread_res_gid, set_thread_res_uid};

#[cfg(target_os = "android")]
use crate::pty::prepare_pty;
use crate::{
    defs,
    utils::{self, umask},
};

fn print_usage(opts: &Options) {
    let brief = "APatch\n\nUsage: <command> [options] [-] [user [argument...]]".to_string();
    print!("{}", opts.usage(&brief));
}

fn parse_gid(g: &str) -> Result<u32, std::num::ParseIntError> {
    g.parse::<u32>()
}

fn set_identity(uid: u32, gid: u32, groups: &[u32]) -> rustix::io::Result<()> {
    #[cfg(any(target_os = "linux", target_os = "android"))]
    let gid = Gid::from_raw(gid);
    let uid = Uid::from_raw(uid);
    #[cfg(any(target_os = "linux", target_os = "android"))]
    {
        let groups: Vec<Gid> = groups.iter().map(|&g| Gid::from_raw(g)).collect();
        set_thread_groups(&groups)?;
    }
    set_thread_res_gid(gid, gid, gid)?;
    set_thread_res_uid(uid, uid, uid)?;
    rustix::io::Result::Ok(())
}

#[cfg(not(unix))]
pub fn root_shell() -> Result<()> {
    unimplemented!()
}

#[cfg(unix)]
pub fn root_shell() -> Result<()> {
    let env_args: Vec<String> = env::args().collect();
    let args = env_args
        .iter()
        .position(|arg| arg == "-c")
        .map(|i| {
            let rest = env_args[i + 1..].to_vec();
            let mut new_args = env_args[..i].to_vec();
            new_args.push("-c".to_string());
            if !rest.is_empty() {
                new_args.push(rest.join(" "));
            }
            new_args
        })
        .unwrap_or_else(|| env_args.clone());

    let mut opts = Options::new();
    opts.optopt(
        "c",
        "command",
        "pass COMMAND to the invoked shell",
        "COMMAND",
    );
    opts.optflag("h", "help", "display this help message and exit");
    opts.optflag("l", "login", "pretend the shell to be a login shell");
    opts.optflag(
        "p",
        "preserve-environment",
        "preserve the entire environment",
    );
    opts.optopt(
        "s",
        "shell",
        "use SHELL instead of the default /system/bin/sh",
        "SHELL",
    );
    opts.optflag("v", "version", "display version number and exit");
    opts.optflag("V", "", "display version code and exit");
    opts.optflag(
        "M",
        "mount-master",
        "force run in the global mount namespace",
    );
    opts.optopt("g", "group", "Specify the primary group", "GROUP");
    opts.optmulti(
        "G",
        "supp-group",
        "Specify a supplementary group. The first specified supplementary group is also used as a primary group if the option -g is not specified.",
        "GROUP",
    );
    opts.optopt(
        "Z",
        "context",
        "Specify SELinux context (ignored)",
        "CONTEXT",
    );
    opts.optflag("", "no-pty", "Do not allocate a new pseudo terminal.");

    let args = args
        .into_iter()
        .map(|e| {
            if e == "-mm" {
                "-M".to_string()
            } else if e == "-cn" || e == "-z" {
                "-Z".to_string()
            } else {
                e
            }
        })
        .collect::<Vec<String>>();

    let matches = match opts.parse(&args[1..]) {
        Result::Ok(m) => m,
        Err(f) => {
            println!("{f}");
            print_usage(&opts);
            std::process::exit(-1);
        }
    };

    if matches.opt_present("h") {
        print_usage(&opts);
        return Ok(());
    }

    if matches.opt_present("v") {
        println!("{}:APatch", defs::VERSION_NAME);
        return Ok(());
    }

    if matches.opt_present("V") {
        println!("{}", defs::VERSION_CODE);
        return Ok(());
    }

    // Non-root caller: the kernel sucompat redirect sent us here (or the app
    // invoked a copy of apd named `su`). Never trust SPROOT_REQUEST_UID from an
    // unprivileged environment — delegate authorization to the daemon via
    // SO_PEERCRED on the abstract socket.
    if unsafe { libc::getuid() } != 0 {
        let mut cmd: Option<String> = matches.opt_str("c");
        if cmd.is_none() {
            let mut free = matches.free.clone();
            if !free.is_empty() && free[0] == "-" {
                free.remove(0);
            }
            // `su [user] [args...]` positional form (e.g. `su root id`).
            if !free.is_empty() {
                let first_is_user = free[0].parse::<u32>().is_ok() || free[0] == "root";
                if first_is_user {
                    free.remove(0);
                }
                if !free.is_empty() {
                    cmd = Some(free.join(" "));
                }
            }
        }
        if let Some(ref c) = cmd
            && c.trim().is_empty()
        {
            std::process::exit(1);
        }
        match crate::sucompat::client_main(cmd) {
            std::result::Result::Ok(code) => std::process::exit(code),
            Err(_) => std::process::exit(1),
        }
    }

    let shell = matches.opt_str("s").unwrap_or("/system/bin/sh".to_string());
    let mut is_login = matches.opt_present("l");
    let preserve_env = matches.opt_present("p");
    let mount_master = matches.opt_present("M");

    if let Some(context) = matches.opt_str("Z") {
        match crate::selinux::setcon(&context) {
            std::result::Result::Ok(()) => log::info!("su: switched SELinux context to {context}"),
            Err(e) => log::warn!("su: setcon({context}) failed: {e}"),
        }
    }

    let groups = matches
        .opt_strs("G")
        .into_iter()
        .map(|g| {
            parse_gid(&g).unwrap_or_else(|_| {
                println!("Invalid GID: {g}");
                print_usage(&opts);
                std::process::exit(-1);
            })
        })
        .collect::<Vec<u32>>();

    let args = matches
        .opt_str("c")
        .map(|cmd| vec!["-c".to_string(), cmd])
        .unwrap_or_default();

    let mut free_idx = 0;
    if !matches.free.is_empty() && matches.free[free_idx] == "-" {
        is_login = true;
        free_idx += 1;
    }

    let mut uid = unsafe { libc::getuid() };
    let mut gid = unsafe { libc::getgid() };
    let request_uid = std::env::var(crate::supercall::REQUEST_UID_ENV)
        .ok()
        .and_then(|v| v.parse::<i32>().ok());
    let decision = crate::auth_list::authorize(request_uid);
    if decision != crate::auth_list::Decision::Allow {
        log::warn!(
            "[root_shell] unauthorized request (decision={})",
            decision.as_str()
        );
        std::process::exit(1);
    }
    if free_idx < matches.free.len() {
        let name = &matches.free[free_idx];
        let c_name = CString::new(name.as_str())?;
        (uid, gid) = unsafe {
            #[cfg(target_arch = "aarch64")]
            let pw = libc::getpwnam(c_name.as_ptr()).as_ref();
            #[cfg(target_arch = "x86_64")]
            let pw = libc::getpwnam(c_name.as_ptr() as *const i8).as_ref();

            match pw {
                Some(pw) => (pw.pw_uid, pw.pw_gid),
                None => match name.parse::<u32>() {
                    Result::Ok(uid) => (uid, uid),
                    Err(_) => {
                        eprintln!("su: unknown user: {name}");
                        std::process::exit(1);
                    }
                },
            }
        }
    }

    if let Some(g) = matches.opt_str("g").map(|g| {
        parse_gid(&g).unwrap_or_else(|_| {
            println!("Invalid GID: {g}");
            print_usage(&opts);
            std::process::exit(-1);
        })
    }) {
        gid = g;
    } else if !groups.is_empty() {
        gid = groups[0];
    }

    let arg0 = if is_login { "-" } else { &shell };

    let mut command = &mut Command::new(&shell);

    if !preserve_env {

        let pw = unsafe { libc::getpwuid(uid).as_ref() };

        if let Some(pw) = pw {
            let home = unsafe { CStr::from_ptr(pw.pw_dir) };
            let pw_name = unsafe { CStr::from_ptr(pw.pw_name) };

            let home = home.to_string_lossy();
            let pw_name = pw_name.to_string_lossy();

            command = command
                .env("HOME", home.as_ref() as &str)
                .env("USER", pw_name.as_ref() as &str)
                .env("LOGNAME", pw_name.as_ref() as &str)
                .env("SHELL", &shell);
        }
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    add_path_to_env(defs::BINARY_DIR)?;

    if PathBuf::from(defs::AP_RC_PATH).exists() && env::var("ENV").is_err() {
        command = command.env("ENV", defs::AP_RC_PATH);
    }
    #[cfg(target_os = "android")]
    if !matches.opt_present("no-pty")
        && let Err(e) = prepare_pty()
    {
        log::error!("failed to prepare pty: {:?}", e);
    }
    command = unsafe {
        command.pre_exec(move || {
            umask(0o22);
            utils::switch_cgroups();

            #[cfg(any(target_os = "linux", target_os = "android"))]
            let global_namespace_enable =
                std::fs::read_to_string(defs::GLOBAL_NAMESPACE_FILE).unwrap_or("0".to_string());
            if global_namespace_enable.trim() == "1" || mount_master {
                let _ = utils::switch_mnt_ns(1);
            }

            set_identity(uid, gid, &groups)?;

            Result::Ok(())
        })
    };

    command = command.args(args).arg0(arg0);
    Err(command.exec().into())
}

fn add_path_to_env(path: &str) -> Result<()> {
    let mut paths =
        env::var_os("PATH").map_or(Vec::new(), |val| env::split_paths(&val).collect::<Vec<_>>());
    let new_path = PathBuf::from(path.trim_end_matches('/'));
    paths.push(new_path);
    let new_path_env = env::join_paths(paths)?;
    unsafe { env::set_var("PATH", new_path_env) };
    Ok(())
}

