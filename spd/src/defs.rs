use const_format::concatcp;

pub const ADB_DIR: &str = "/data/adb/";
pub const WORKING_DIR: &str = concatcp!(ADB_DIR, "ap/");
pub const BINARY_DIR: &str = concatcp!(WORKING_DIR, "bin/");
pub const APATCH_LOG_FOLDER: &str = concatcp!(WORKING_DIR, "log/");

pub const AP_RC_PATH: &str = concatcp!(WORKING_DIR, ".aprc");
pub const GLOBAL_NAMESPACE_FILE: &str = concatcp!(ADB_DIR, ".global_namespace_enable");
pub const DAEMON_PATH: &str = concatcp!(ADB_DIR, "apd");

pub const MODULE_DIR: &str = concatcp!(ADB_DIR, "modules/");

pub const MODULE_UPDATE_DIR: &str = concatcp!(ADB_DIR, "modules_update/");

pub const TEMP_DIR: &str = "/debug_ramdisk";
pub const TEMP_DIR_LEGACY: &str = "/sbin";

pub const MODULE_WEB_DIR: &str = "webroot";
pub const MODULE_ACTION_SH: &str = "action.sh";
pub const DISABLE_FILE_NAME: &str = "disable";
pub const UPDATE_FILE_NAME: &str = "update";
pub const REMOVE_FILE_NAME: &str = "remove";

pub const METAMODULE_MOUNT_SCRIPT: &str = "metamount.sh";
pub const METAMODULE_METAINSTALL_SCRIPT: &str = "metainstall.sh";
pub const METAMODULE_METAUNINSTALL_SCRIPT: &str = "metauninstall.sh";
pub const METAMODULE_DIR: &str = concatcp!(ADB_DIR, "metamodule/");

pub const MODULE_CONFIG_DIR: &str = concatcp!(WORKING_DIR, "module_configs/");
pub const MODULE_STATE_DIR: &str = concatcp!(WORKING_DIR, "module_state/");
pub const PERSIST_CONFIG_NAME: &str = "persist.config";
pub const TEMP_CONFIG_NAME: &str = "tmp.config";

pub const PTS_NAME: &str = "pts";

pub const SPROOT_DIR: &str = concatcp!(ADB_DIR, "sproot/");
pub const SPROOT_KEY_FILE: &str = concatcp!(SPROOT_DIR, "key");
pub const SPROOT_RC_FILE: &str = concatcp!(SPROOT_DIR, "init.sproot.rc");
pub const SPROOT_SAFEMODE_FILE: &str = concatcp!(SPROOT_DIR, "safemode");
pub const SPROOT_BOOT_COUNT_FILE: &str = concatcp!(SPROOT_DIR, "boot_count");
pub const SPROOT_STATE_FILE: &str = concatcp!(SPROOT_DIR, "state.json");

pub const SPROOT_HANDOFF_COMPAT_TOKEN: &str =
    "SPROOTAutoAuthManagerToken000000000000000000000";

const _: () = assert!(SPROOT_HANDOFF_COMPAT_TOKEN.len() == 47);

pub const DEPLOY_INCOMPLETE_FILE: &str = concatcp!(SPROOT_DIR, "deploy_incomplete");

pub const AVB_BOOT_CANDIDATES: [&str; 4] = [
    "/dev/block/by-name/boot",
    "/dev/block/bootdevice/by-name/boot",
    "/dev/block/by-name/boot_a",
    "/dev/block/bootdevice/by-name/boot_a",
];
pub const AVB_SCAN_ROOTS: [&str; 2] = ["/dev/block/by-name", "/dev/block/platform"];

pub const AVB_SCAN_ALIASES: [&str; 2] = ["boot", "boot_a"];

pub const AVB_SCAN_MAX_ENTRIES: usize = 256;

pub const AVB_SCAN_MAX_DIRS: usize = 32;

pub const AVB_BOOT_OVERRIDE_ENV: &str = "SPROOT_AVB_BOOT_IMAGE";

pub const ALLOW_LIST_FILE: &str = concatcp!(WORKING_DIR, "allow_list");
pub const ALLOW_LIST_TMP_FILE: &str = concatcp!(WORKING_DIR, "allow_list.tmp");
pub const ALLOW_LIST_LOCK_FILE: &str = concatcp!(WORKING_DIR, "allow_list.lock");

pub const DAEMON_LOCK_FILE: &str = concatcp!(WORKING_DIR, "daemon.lock");
pub const DAEMON_START_TIMEOUT_SECS: u64 = 10;

pub const DAEMON_SUBSYSTEM_STATE_FILE: &str = concatcp!(WORKING_DIR, "daemon_subsystems.json");

pub const AUTH_LIST_FILE: &str = concatcp!(SPROOT_DIR, "auth_list.json");
pub const AUTH_LIST_TMP_FILE: &str = concatcp!(SPROOT_DIR, "auth_list.json.tmp");
pub const AUTH_LOG_FILE: &str = concatcp!(SPROOT_DIR, "auth_log.jsonl");
pub const AUTH_LOG_TMP_FILE: &str = concatcp!(SPROOT_DIR, "auth_log.jsonl.tmp");
pub const AUTH_LOG_MAX_BYTES: u64 = 256 * 1024;

pub const APATCH_COMPAT_VERSION: i32 = 10762;
pub const APATCH_COMPAT_VERSION_STR: &str = "10762";
// Long `--version` banner compatible with KernelSU-family ksud probes (tools
// probe `--version` for `uapi:`/`ksud` before invoking `late-load`).
// `apd -V` stays `apd 10762` for Zygisk/APatch version parsers.
pub const KSUD_COMPAT_LONG_VERSION: &str = "ksud spr-10762 (SPRoot bridge, uapi: 0)";
pub const APATCH_SCRIPT_VER_CODE: &str = "11170";

pub const APATCH_PACKAGE_CONFIG: &str = concatcp!(WORKING_DIR, "package_config");
pub const APATCH_PACKAGE_CONFIG_TMP: &str = concatcp!(WORKING_DIR, "package_config.tmp");
pub const APATCH_PACKAGE_CONFIG_HEADER: &str = "pkg,exclude,allow,uid,to_uid,sctx";

pub const AUTH_SOCK_FILE: &str = concatcp!(BINARY_DIR, ".su.sock");

// Public sucompat client location. Must match engine/src/patch_do_execve.cpp
// kSuClientPath ("/data/local/tmp/.sproot/su"), which is rewritten from
// "/system/bin/su" by the do_execve hook.
pub const SU_CLIENT_DIR: &str = "/data/local/tmp/.sproot/";
pub const SU_CLIENT_PATH: &str = "/data/local/tmp/.sproot/su";
pub const SU_CLIENT_SOCK_FILE: &str = "/data/local/tmp/.sproot/sock";

pub const SCRIPT_TIMEOUT_SECS: u64 = 60;

pub const POST_FS_DATA_BUDGET_SECS: u64 = 90;

pub const HOUSEKEEPING_TIMEOUT_SECS: u64 = 10;


pub const SUBSYSTEM_MAX_RESTARTS: u32 = 3;

pub const SUBSYSTEM_RESTART_BASE_SECS: u64 = 1;

pub const SUBSYSTEM_MAX_BACKOFF_SECS: u64 = 8;

pub const SUBSYSTEM_WATCH_INTERVAL_MS: u64 = 250;

pub const BOOT_COMPLETED_PROP: &str = "sys.boot_completed";

pub const VERSION_CODE: &str = include_str!(concat!(env!("OUT_DIR"), "/VERSION_CODE"));
pub const VERSION_NAME: &str = include_str!(concat!(env!("OUT_DIR"), "/VERSION_NAME"));
pub const VERSION_COMMIT: &str = include_str!(concat!(env!("OUT_DIR"), "/VERSION_COMMIT"));

