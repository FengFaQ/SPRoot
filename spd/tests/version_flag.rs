
use std::process::Command;

#[test]
fn version_flag_is_apatch_compatible() {
    let output = Command::new(env!("CARGO_BIN_EXE_apd"))
        .arg("-V")
        .output()
        .expect("apd -V must be runnable");
    assert!(
        output.status.success(),
        "apd -V exited with {:?}: {}",
        output.status,
        String::from_utf8_lossy(&output.stderr)
    );
    let stdout = String::from_utf8_lossy(&output.stdout);
    let version = stdout
        .split_whitespace()
        .nth(1)
        .expect("apd -V must print '<name> <version>'")
        .parse::<i32>()
        .expect("second token must parse as i32 (NeoZygisk/Versions parser)");
    assert!(
        version >= 10762,
        "advertised APatch version {version} < minAPatchVersion 10762 → Zygisk would report TooOld"
    );
    assert_eq!(
        stdout.lines().next().map(str::trim),
        Some(format!("apd {version}").as_str()),
        "first line must be `apd <int>`; got {stdout:?}"
    );
}

