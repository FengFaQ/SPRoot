use anyhow::{Context, Result, bail};
use clap::Parser;
use policy::{SePolicy, format_statement_help};
use std::io::{self, Write};
use std::path::PathBuf;

struct WriteAdapter<T>(T);

impl<T: Write> std::fmt::Write for WriteAdapter<T> {
    fn write_str(&mut self, s: &str) -> std::fmt::Result {
        self.0.write_all(s.as_bytes()).map_err(|_| std::fmt::Error)
    }
}

#[derive(Debug, clap::Args)]
#[allow(clippy::struct_excessive_bools)]
pub struct Args {
    #[arg(long = "load", value_name = "FILE")]
    load: Option<PathBuf>,

    #[arg(long = "load-split")]
    load_split: bool,

    #[arg(long = "compile-split")]
    compile_split: bool,

    #[arg(long = "save", value_name = "FILE")]
    save: Option<PathBuf>,

    #[arg(long = "live")]
    live: bool,

    #[arg(long = "magisk")]
    magisk: bool,

    #[arg(long = "apply", value_name = "FILE")]
    apply: Vec<PathBuf>,

    #[arg(long = "print-rules")]
    print_rules: bool,

    #[arg(required = false)]
    policies: Vec<String>,
}

#[derive(Parser)]
#[command(
    name = "magiskpolicy",
    version,
    about = "SELinux Policy Patch Tool",
    disable_help_subcommand = true
)]
struct MagiskPolicyParser {
    #[command(flatten)]
    arg: Args,
}

pub fn policy_main(args: &[String]) -> ! {
    if let Err(err) = run_from_args(args) {
        eprintln!("magiskpolicy: {err:#}");
        std::process::exit(1);
    }
    std::process::exit(0);
}

fn run_from_args(args: &[String]) -> Result<()> {
    let parser = match MagiskPolicyParser::try_parse_from(args) {
        Ok(cli) => cli,
        Err(err) => {
            if err.kind() == clap::error::ErrorKind::DisplayHelp {
                print_usage(args.first().map(|s| s.as_str()).unwrap_or("magiskpolicy"));
                return Ok(());
            }
            if err.kind() == clap::error::ErrorKind::DisplayVersion {
                err.print()?;
                return Ok(());
            }
            return Err(anyhow::anyhow!("{err}"));
        }
    };
    execute(&parser.arg)
}

pub fn get_policy_main(args: &[String]) -> Result<SePolicy> {
    let parser = MagiskPolicyParser::try_parse_from(args)?;
    let cli = parser.arg;

    let load_count = cli.load.iter().count() + cli.compile_split as usize + cli.load_split as usize;
    if load_count > 1 {
        bail!("Multiple load source supplied");
    }

    let mut sepol = if let Some(ref file) = cli.load {
        SePolicy::from_file(file)
            .with_context(|| format!("Cannot load policy from {}", file.display()))?
    } else if cli.load_split {
        SePolicy::from_split().context("Cannot load split policy")?
    } else if cli.compile_split {
        SePolicy::compile_split().context("Cannot compile split policy")?
    } else {
        SePolicy::from_file("/sys/fs/selinux/policy").context("Cannot load live policy")?
    };
    execute_next(&cli, &mut sepol)?;
    Ok(sepol)
}

pub fn apply_sproot_rules(sepol: &mut SePolicy) {
    sepol.magisk_rules();

    // KernelSU / APatch daemon bridge model: the resident daemon and root shells
    // run in `magisk` (mlstrustedsubject + permissive), so an app of any category
    // can connect to its abstract socket without MLS equivalence constraints.
    sepol.typeattribute(&["magisk"], &["mlstrustedsubject"]);
    sepol.permissive(&["magisk"]);
    sepol.allow(&["init"], &["magisk"], &[], &[]);
    sepol.allow(
        &["domain"],
        &["magisk"],
        &["unix_stream_socket"],
        &["read", "write", "connectto", "getopt", "getattr", "setopt", "shutdown"],
    );
    sepol.allow(
        &["domain"],
        &["domain"],
        &["unix_stream_socket"],
        &["read", "write", "getopt", "getattr", "shutdown"],
    );
    sepol.allow(
        &["domain"],
        &["magisk"],
        &["process"],
        &["sigchld", "sigkill", "signal", "getattr", "getpgid"],
    );
    // allow /proc/self/attr/current -> u:r:magisk:s0 (dyntransition) in enforcing mode
    sepol.allow(
        &["domain"],
        &["magisk"],
        &["process"],
        &["dyntransition", "ptrace", "setcurrent"],
    );
    sepol.allow(
        &["magisk"],
        &["domain"],
        &["process"],
        &["dyntransition", "ptrace", "setcurrent"],
    );
    sepol.allow(&["domain"], &["magisk"], &["fd"], &["use"]);
    sepol.allow(
        &["domain"],
        &["magisk"],
        &["fifo_file"],
        &["write", "read", "open", "getattr"],
    );
    sepol.allow(
        &["domain"],
        &["magisk_file"],
        &["file"],
        &["read", "write", "open", "getattr", "map"],
    );

    // Public su client sits at /data/local/tmp/.sproot/su (shell_data_file).
    // untrusted_app_all already grants r_dir_perms on shell_data_file:dir and
    // r_file_perms on shell_data_file:file; what is missing is exec permission.
    sepol.allow(
        &["domain"],
        &["shell_data_file"],
        &["file"],
        &["execute", "execute_no_trans", "read", "open", "getattr", "map"],
    );
    // Allow kernel/overlayfs to traverse our upper/work directories stored
    // inside /data/adb/sproot (0700) when presenting /system/bin/su.
    sepol.allow(
        &["kernel"],
        &["adb_data_file"],
        &["dir"],
        &["search", "read", "open", "getattr"],
    );
    sepol.allow(
        &["domain"],
        &["adb_data_file"],
        &["dir"],
        &["search"],
    );
}

pub fn apply_sproot_policy_live() -> Result<()> {
    // Do not pass --live here: execute_next would write the unmodified policy
    // back to /sys/fs/selinux/load before our rules are added.
    let mut sepol = get_policy_main(&["magiskpolicy".to_string()])
        .context("Cannot load policy")?;
    apply_sproot_rules(&mut sepol);
    sepol
        .to_file("/sys/fs/selinux/load")
        .context("Cannot apply policy")?;
    Ok(())
}

pub fn apply_magisk_policy_live() -> Result<()> {
    apply_sproot_policy_live()
}

pub fn execute(cli: &Args) -> Result<()> {
    let load_count = cli.load.iter().count() + cli.compile_split as usize + cli.load_split as usize;
    if load_count > 1 {
        bail!("Multiple load source supplied");
    }

    let mut sepol = if let Some(ref file) = cli.load {
        SePolicy::from_file(file)
            .with_context(|| format!("Cannot load policy from {}", file.display()))?
    } else if cli.load_split {
        SePolicy::from_split().context("Cannot load split policy")?
    } else if cli.compile_split {
        SePolicy::compile_split().context("Cannot compile split policy")?
    } else {
        SePolicy::from_file("/sys/fs/selinux/policy").context("Cannot load live policy")?
    };

    execute_next(cli, &mut sepol)?;
    Ok(())
}
fn execute_next(cli: &Args, sepol: &mut SePolicy) -> Result<()> {
    if cli.print_rules {
        if cli.magisk
            || !cli.apply.is_empty()
            || !cli.policies.is_empty()
            || cli.live
            || cli.save.is_some()
        {
            bail!("Cannot print rules with other options");
        }
        sepol.print_rules();
        return Ok(());
    }

    if cli.magisk {
        apply_sproot_rules(sepol);
    }

    for file in &cli.apply {
        sepol
            .load_rule_file(file)
            .with_context(|| format!("Cannot load rule file {}", file.display()))?;
    }

    for statement in &cli.policies {
        sepol.load_rules(statement);
    }

    if cli.live {
        sepol
            .to_file("/sys/fs/selinux/load")
            .context("Cannot apply policy")?;
    }

    if let Some(ref file) = cli.save {
        sepol
            .to_file(file)
            .with_context(|| format!("Cannot dump policy to {}", file.display()))?;
    }
    Ok(())
}

fn print_usage(cmd: &str) {
    eprintln!(
        r#"MagiskPolicy - SELinux Policy Patch Tool

Usage: {cmd} [--options...] [policy statements...]

Options:
   --help            show help message for policy statements
   --load FILE       load monolithic sepolicy from FILE
   --load-split      load from precompiled sepolicy or compile
                     split cil policies
   --compile-split   compile split cil policies
   --save FILE       dump monolithic sepolicy to FILE
   --live            immediately load sepolicy into the kernel
   --magisk          apply built-in Magisk sepolicy rules
   --apply FILE      apply rules from FILE, read and parsed
                     line by line as policy statements
                     (multiple --apply are allowed)
   --print-rules     print all rules in the loaded sepolicy

If neither --load, --load-split, nor --compile-split is specified,
it will load from current live policies (/sys/fs/selinux/policy)
"#
    );

    let _ = format_statement_help(&mut WriteAdapter(io::stderr()));
    eprintln!();
}

