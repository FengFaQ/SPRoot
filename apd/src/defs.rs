use const_format::concatcp;

pub const ADB_DIR: &str = "/data/adb/";
pub const WORKING_DIR: &str = concatcp!(ADB_DIR, "ap/");
pub const BINARY_DIR: &str = concatcp!(WORKING_DIR, "bin/");
pub const APATCH_LOG_FOLDER: &str = concatcp!(WORKING_DIR, "log/");

pub const AP_RC_PATH: &str = concatcp!(WORKING_DIR, ".aprc");
pub const GLOBAL_NAMESPACE_FILE: &str = concatcp!(ADB_DIR, ".global_namespace_enable");
/// Daemon path. The binary keeps the APatch-era path so module scripts, the
/// manager and the injected init rc all reference one stable location.
pub const DAEMON_PATH: &str = concatcp!(ADB_DIR, "apd");

pub const MODULE_DIR: &str = concatcp!(ADB_DIR, "modules/");

// warning: this directory should not change, or you need to change the code in module_installer.sh!!!
pub const MODULE_UPDATE_DIR: &str = concatcp!(ADB_DIR, "modules_update/");

pub const TEMP_DIR: &str = "/debug_ramdisk";
pub const TEMP_DIR_LEGACY: &str = "/sbin";

pub const MODULE_WEB_DIR: &str = "webroot";
pub const MODULE_ACTION_SH: &str = "action.sh";
pub const DISABLE_FILE_NAME: &str = "disable";
pub const UPDATE_FILE_NAME: &str = "update";
pub const REMOVE_FILE_NAME: &str = "remove";

// Metamodule support
pub const METAMODULE_MOUNT_SCRIPT: &str = "metamount.sh";
pub const METAMODULE_METAINSTALL_SCRIPT: &str = "metainstall.sh";
pub const METAMODULE_METAUNINSTALL_SCRIPT: &str = "metauninstall.sh";
pub const METAMODULE_DIR: &str = concatcp!(ADB_DIR, "metamodule/");

// Module config
pub const MODULE_CONFIG_DIR: &str = concatcp!(WORKING_DIR, "module_configs/");
/// Per-module install state (audit trail written by `module install --json`).
pub const MODULE_STATE_DIR: &str = concatcp!(WORKING_DIR, "module_state/");
pub const PERSIST_CONFIG_NAME: &str = "persist.config";
pub const TEMP_CONFIG_NAME: &str = "tmp.config";

pub const PTS_NAME: &str = "pts";

// ---------------------------------------------------------------------------
// SPRoot (SK) private state. Contract v1.1 §4 + NEW-DOC-05 §3.1.3: the key
// file is 0600 root-only and the only carrier of the root key outside the
// patched kernel. Content = 47-char escalation token, plain text, no NUL.
// ---------------------------------------------------------------------------
pub const SPROOT_DIR: &str = concatcp!(ADB_DIR, "sproot/");
/// Canonical key file — the exact path the injected `init.sproot.rc` passes to
/// `--superkey-file` (NEW-DOC-05 §3.1.3). 0600 root:root. The AP-side content
/// is the 47-char escalation token as plain text (no NUL); the kernel-side
/// shellcode format (47 chars + NUL) is a different thing and is never this
/// file. `secret` still strips a stray NUL on read, defensively.
pub const SPROOT_KEY_FILE: &str = concatcp!(SPROOT_DIR, "key");
/// Audit copy of the rc template written by `deploy`; the ramdisk
/// `/init.sproot.rc` is the copy init actually consumes.
pub const SPROOT_RC_FILE: &str = concatcp!(SPROOT_DIR, "init.sproot.rc");
/// Presence means safe mode (contract v1.1 §3.5, third detection path).
pub const SPROOT_SAFEMODE_FILE: &str = concatcp!(SPROOT_DIR, "safemode");
/// Boot-loop guard counter (NEW-DOC-05 §5.5): incremented on every
/// post-fs-data, cleared on boot-completed; >= 2 forces safe mode.
pub const SPROOT_BOOT_COUNT_FILE: &str = concatcp!(SPROOT_DIR, "boot_count");
/// Deployment state, machine readable, never contains the key or its prefix.
pub const SPROOT_STATE_FILE: &str = concatcp!(SPROOT_DIR, "state.json");

/// Marker written at the start of `deploy` and removed once `state.json` is in
/// place (APD-3 ③-1). While it exists, a deployment was interrupted after it had
/// already written files — the "binary present but state says not deployed"
/// inconsistency. 0644: no secrets, and QA/`version --json` must read it.
pub const DEPLOY_INCOMPLETE_FILE: &str = concatcp!(SPROOT_DIR, "deploy_incomplete");

// ---------------------------------------------------------------------------
// AVB audit (2026-11-10 S1 fix). The previous `avb_untouched` check wrote the
// literal `"vbmeta_untouched"` into state.json and then compared it back to the
// same literal — a self-referential assertion that could never fail (the exact
// AVB-3 anti-pattern recorded in HANDOFF-2026-11-08 §"教训"). The replacement
// reads the real boot partition: AVB footer magic + the vbmeta section digest.
// ---------------------------------------------------------------------------
/// Boot partition block devices probed for the AVB footer, in priority order.
/// `boot_a` covers A/B devices whose `by-name/boot` link is absent; the
/// `bootdevice`/`platform/soc` forms cover pre-GKI vendor layouts.
pub const AVB_BOOT_CANDIDATES: [&str; 4] = [
    "/dev/block/by-name/boot",
    "/dev/block/bootdevice/by-name/boot",
    "/dev/block/by-name/boot_a",
    "/dev/block/bootdevice/by-name/boot_a",
];
/// Directories scanned (one level deep, bounded) for a `boot`/`boot_a` entry
/// when none of [`AVB_BOOT_CANDIDATES`] opens (2026-11-11 P0-4).
///
/// Why a scan on top of a fixed list (and why it is not a wildcard): the
/// `by-name` directories live at SoC-specific paths (`/dev/block/platform/<soc>/
/// by-name`, sometimes `<soc>/<bus>/by-name`, occasionally
/// `/dev/block/mapper`-only under dynamic partitions), so any fixed list is a
/// guess that fails silently on an unlisted vendor. The scan is deliberately
/// **not** recursive — Android's real layouts are at most
/// `/dev/block/platform/<soc>/by-name`, and a recursive walk into `/dev/block`
/// would be unbounded in theory and expensive on devices with many dm devices.
/// Each root is read one level deep, entries are capped (see
/// [`AVB_SCAN_MAX_ENTRIES`]), and every failure is recorded rather than
/// propagated, because a scan that cannot run must degrade to "did not find it",
/// never to a panic.
pub const AVB_SCAN_ROOTS: [&str; 2] = ["/dev/block/by-name", "/dev/block/platform"];

/// Alias names to look for inside a discovered `by-name` directory, in priority
/// order. `boot` first: on A/B devices both links usually exist and `boot` is
/// the slot-suffixed one the user actually flashes. `boot_a` is the fallback for
/// layouts that only publish the slot links.
pub const AVB_SCAN_ALIASES: [&str; 2] = ["boot", "boot_a"];

/// Cap on directory entries examined per scanned directory. A real `by-name`
/// holds ~30 partitions; the cap only matters on malformed/mocked layouts, and
/// it exists so a pathological `/dev/block` can never turn the probe into a
/// long scan (the probe runs inside `deploy` and `selftest`).
pub const AVB_SCAN_MAX_ENTRIES: usize = 256;

/// Cap on how many `.../by-name` directories are visited while descending one
/// level under each of [`AVB_SCAN_ROOTS`]. Guards against a mocked/sparse
/// `/dev/block/platform` with tens of thousands of entries.
pub const AVB_SCAN_MAX_DIRS: usize = 32;

/// Diagnostic/test override: point the AVB auditor at a regular file (an
/// unpacked `boot.img` or a copy of the partition). Written by nobody in
/// production; when it is in effect the check detail says so, so an overridden
/// run can never be mistaken for a real device measurement.
pub const AVB_BOOT_OVERRIDE_ENV: &str = "SPROOT_AVB_BOOT_IMAGE";

// ---------------------------------------------------------------------------
// Authorisation table (contract v1.1 §3.2/§3.6, E4): ONE csv file
// (pkg,exclude,allow,uid,to_uid,sctx). `exclude` is a row field — the separate
// `exclude_list` file of v1.0 §3.6 is deliberately NOT implemented.
// ---------------------------------------------------------------------------
pub const ALLOW_LIST_FILE: &str = concatcp!(WORKING_DIR, "allow_list");
pub const ALLOW_LIST_TMP_FILE: &str = concatcp!(WORKING_DIR, "allow_list.tmp");
/// flock target serialising every writer (daemon, uid-listener, `auth` CLI).
pub const ALLOW_LIST_LOCK_FILE: &str = concatcp!(WORKING_DIR, "allow_list.lock");

/// Single-instance lock for the resident daemon (`apd daemon`).
pub const DAEMON_LOCK_FILE: &str = concatcp!(WORKING_DIR, "daemon.lock");

/// Subsystem health published by the daemon for out-of-process readers
/// (`apd selftest` runs in a different process, so it cannot read the daemon's
/// atomics). 0644 — contains state names and counters, never secrets.
///
/// Written by `daemon::publish_subsystem_state()`; absence means "not
/// published", which `selftest` reports as `unknown`, never as a pass.
pub const DAEMON_SUBSYSTEM_STATE_FILE: &str = concatcp!(WORKING_DIR, "daemon_subsystems.json");

// ---------------------------------------------------------------------------
// Three-state authorisation store + audit log (NEW-DOC-05 §13, 2026-11-10).
// The legacy csv above stays on disk as the one-way **migration source**; the
// JSON document below is authoritative for every decision since the tri-state
// upgrade (`allow | deny | ask`). One writer (flock), tmp+rename for readers.
// ---------------------------------------------------------------------------
pub const AUTH_LIST_FILE: &str = concatcp!(SPROOT_DIR, "auth_list.json");
pub const AUTH_LIST_TMP_FILE: &str = concatcp!(SPROOT_DIR, "auth_list.json.tmp");
/// Append-only JSONL audit trail for grant/deny/ask events (0600, capped).
pub const AUTH_LOG_FILE: &str = concatcp!(SPROOT_DIR, "auth_log.jsonl");
pub const AUTH_LOG_TMP_FILE: &str = concatcp!(SPROOT_DIR, "auth_log.jsonl.tmp");
/// Over this size the log is rewritten down to the newest 500 events.
pub const AUTH_LOG_MAX_BYTES: u64 = 256 * 1024;
/// Interactive `ask` prompt spool (root-only directory). The daemon writes one
/// `<id>.json` per waiting request; the manager writes `<id>.decision` after the
/// user taps Allow/Deny. Nothing here is ever exposed to the requesting app.
pub const AUTH_PENDING_DIR: &str = concatcp!(WORKING_DIR, "auth_pending/");
/// How long an `ask` request waits for a manager decision before the daemon
/// records `ask_pending` and denies it. Long enough for foreground polling.
pub const AUTH_PROMPT_TIMEOUT_SECS: u64 = 60;
/// Prompt display cap for the command text (audit log stays fully sanitised).
pub const AUTH_PROMPT_MAX_COMMAND_CHARS: usize = 512;

// ---------------------------------------------------------------------------
// APatch / Zygisk compatibility layer (external ecosystem signal source).
//
// NeoZygisk (GPL-3.0) and OnyxZygisk (AGPL-3.0) integrate with APatch through
// exactly two signals (`zygiskd/src/root_impl/apatch.rs`):
//   1. `apd -V` → the **second whitespace token** is parsed as `i32` and must be
//      >= `minAPatchVersion = 10762` (NeoZygisk build.gradle.kts:21);
//   2. `/data/adb/ap/package_config` → csv `pkg,exclude,allow,uid,to_uid,sctx`;
//      a row with `exclude == 1` means "exclude from modifications" (umount).
//
// SPRoot therefore deliberately advertises APatch lineage for that ecosystem.
// **This is a compatibility layer, not a bug** (Lead 2026-11-10, human-approved
// direction): the authoritative authorisation store remains
// `auth_list.json`; the csv below is a derived, apd-written artifact only.
// ---------------------------------------------------------------------------
/// Numeric APatch version advertised to Zygisk implementations. Must stay
/// >= `minAPatchVersion` (10762) or NeoZygisk reports `TooOld` and aborts.
pub const APATCH_COMPAT_VERSION: i32 = 10762;
/// `-V` version string: clap prints `<name> <version>` → `apd 10762`.
pub const APATCH_COMPAT_VERSION_STR: &str = "10762";
/// APatch version code handed to **module install scripts** as `$APATCH_VER_CODE`.
///
/// This is deliberately **not** [`APATCH_COMPAT_VERSION`] (the `-V` value): the
/// two are different compatibility surfaces with different thresholds, and
/// conflating them is a real bug rather than tidiness.
///
/// Both built-in modules in `app/src/main/assets/builtin/` gate on this env var:
///
/// * `neozygisk-v2.4/customize.sh` → `MIN_APATCH_VERSION=10762`; below it it
///   prints `APatch version is too old!` and `abort`s.
/// * `mountify-205/customize.sh` → the sparse-backed-overlayfs guard requires
///   `>= 11170` **unless** `$APATCH_BIND_MOUNT=true`, and the metamodule branch
///   (`mv post-fs-data.sh metamount.sh`) requires `>= 11170` unconditionally.
///   Mountify is SPRoot's chosen metamodule (ARCHIVE-2026-11-10 §3.5), so
///   reporting anything below 11170 makes it install as a plain module — or
///   abort outright.
///
/// Why `11170` and not something higher: it is the highest threshold the two
/// packaged modules actually test for, so it buys their metamodule path without
/// advertising APatch features SPRoot does not have. The `-V` value stays
/// `10762` because that is what external Zygisk implementations compare against
/// (`minAPatchVersion`), and raising it there would claim newer host behaviour
/// (e.g. kernel-side umount) that this kernel patch does not implement.
///
/// Before this constant existed the scripts received `VERSION_CODE`, which is
/// `git rev-list --count HEAD` (179 at the time of writing) — every install of
/// either built-in module aborted on device.
pub const APATCH_SCRIPT_VER_CODE: &str = "11170";

/// Derived APatch-compatible signal file read by NeoZygisk/OnyxZygisk.
pub const APATCH_PACKAGE_CONFIG: &str = concatcp!(WORKING_DIR, "package_config");
pub const APATCH_PACKAGE_CONFIG_TMP: &str = concatcp!(WORKING_DIR, "package_config.tmp");
/// Header must match the APatch csv layout byte for byte: external parsers rely
/// on positional columns (`parts[1]` = exclude, `parts[2]` = allow,
/// `parts[3]` = uid), so a missing/renamed column silently breaks them.
pub const APATCH_PACKAGE_CONFIG_HEADER: &str = "pkg,exclude,allow,uid,to_uid,sctx";

/// File holding the abstract unix socket name used by the su authorisation
/// channel (`@sproot-<12 hex>`). World readable so the client library can find
/// the daemon; the name itself carries no key material (contract v1.1 §0.4).
pub const AUTH_SOCK_FILE: &str = concatcp!(BINARY_DIR, ".su.sock");

/// Default timeout for a single module/common script run, seconds. Module
/// scripts run inline with init's post-fs-data, so an unbounded script is a
/// boot hang; the plan (NEW-DOC-05 §5.2/§5.5) requires a per-script budget.
pub const SCRIPT_TIMEOUT_SECS: u64 = 60;

/// **Whole-stage** budget for `post-fs-data`, seconds (APD-1, 2026-11-11).
///
/// A per-script timeout alone does not bound the stage: 10 modules that each
/// hang for the full `SCRIPT_TIMEOUT_SECS` block boot for 10 minutes. The
/// `init.sproot.rc` template runs `exec -- /data/adb/apd post-fs-data`, and
/// `exec` is init's **blocking** primitive — init does not continue until apd
/// returns. So the stage needs its own hard ceiling.
///
/// 90 s is chosen to be comfortably above a healthy boot (typical
/// post-fs-data work is a few seconds) while staying well under the point where
/// init/watchdog behaviour becomes unpredictable. When the budget runs out the
/// remaining scripts are skipped with a warning — "some modules did not run" is
/// strictly better than "the device did not boot".
pub const POST_FS_DATA_BUDGET_SECS: u64 = 90;

/// Timeout for the small `sh -c` housekeeping commands inside post-fs-data
/// (log rotation, `.old.log` moves). These are filesystem operations that
/// should complete in milliseconds; 10 s is already pathological. They used to
/// run with a bare `.wait()` and no bound at all.
pub const HOUSEKEEPING_TIMEOUT_SECS: u64 = 10;

// ---------------------------------------------------------------------------
// Daemon subsystem supervision (APD-2, 2026-11-11).
//
// The daemon hosts two long-lived subsystems in threads: the uid-listener
// (keeps the allow list in sync with `/data/system/packages.list`) and the
// authorisation socket (the ONLY entry point third-party apps have for
// requesting root, contract v1.1 §3.2). Both used to log one line and die:
// silent degradation — the daemon stayed "healthy" while su requests failed or
// app installs stopped updating the authorisation table.
//
// The daemon therefore supervises them with **bounded** restarts and a visible
// counter, so a permanently broken subsystem is reported rather than hidden.
// ---------------------------------------------------------------------------

/// Maximum automatic restarts for a crashed subsystem before giving up.
///
/// 3 is deliberately small: a subsystem that fails 4 times in a row is not
/// transiently unlucky, it is broken, and a restart storm inside a boot-blocking
/// service is worse than a reported failure. After this the daemon marks the
/// subsystem `GaveUp` (visible in `selftest`) and stops trying.
pub const SUBSYSTEM_MAX_RESTARTS: u32 = 3;

/// Base backoff for subsystem restarts, seconds. Delay for attempt N is
/// `BASE * 2^(N-1)` → 1 s, 2 s, 4 s (capped by [`SUBSYSTEM_MAX_BACKOFF_SECS`]).
pub const SUBSYSTEM_RESTART_BASE_SECS: u64 = 1;

/// Upper bound on a single backoff delay, seconds. Without this, a larger
/// restart budget would produce delays long enough to outlive the boot.
pub const SUBSYSTEM_MAX_BACKOFF_SECS: u64 = 8;

/// How often the supervisor polls a subsystem's liveness, milliseconds.
pub const SUBSYSTEM_WATCH_INTERVAL_MS: u64 = 250;

/// Property polled by the daemon to detect boot completion (contract v1.1 §7:
/// userspace event engine — the SK kernel has no event source).
pub const BOOT_COMPLETED_PROP: &str = "sys.boot_completed";

pub const VERSION_CODE: &str = include_str!(concat!(env!("OUT_DIR"), "/VERSION_CODE"));
pub const VERSION_NAME: &str = include_str!(concat!(env!("OUT_DIR"), "/VERSION_NAME"));
/// Commit the binary was built from (`unknown` outside a git checkout). Used by
/// `version --json` so the manager can compare the APK-bundled libapd.so with
/// the deployed `/data/adb/apd` (NEW-DOC-05 §6.2 version consistency check).
pub const VERSION_COMMIT: &str = include_str!(concat!(env!("OUT_DIR"), "/VERSION_COMMIT"));
