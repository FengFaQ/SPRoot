
## spd/src/apd.rs

```text
// we are root now, this was set in kernel!
// Accepted for Magisk-compatible invocations (su -cn/-z/-Z <context>) from legacy
// root apps. Per-session SELinux context switching is not implemented, so the
// requested context is ignored with a warning below.
// Replace -cn and -z with -Z, -mm with -M for backwards compatibility (same as Magisk)
// P2: real setcon (no libselinux dependency). The request is honoured
// before the shell is exec'd; a failure is logged but not fatal (the
// session still works in the current context, same as Magisk's fallback).
// -g overrides the primary group, -G appends supplementary groups
// we've made sure that -c is the last option and it already contains the whole command, no need to construct it again
// use current uid if no user specified, these has been done in kernel!
// Authorisation point (contract v1.1 §3.2, E3). The requesting uid is NOT
// recoverable from `getuid()` (the SK hook already rewrote it to 0), and
// the v1.0 `SP_REQUEST_UID` kernel env injection was proven impossible, so:
// * socket session  -> daemon set REQUEST_UID_ENV from SO_PEERCRED (trusted:
//   the daemon is root and forks this child itself);
// * root context    -> env absent; only root can execute the 0700 hidden
//   `su`, so the request is authorised by definition.
// Silent deny: same visible behaviour as SK's silent kernel reject —
// exit non-zero without explaining (contract §2.3 no information leak).
// Strict whitelist: only an explicit allow reaches this shell.
// getpwnam needs a NUL-terminated C string; String::as_ptr() is not
// guaranteed to be one, which is UB and made every lookup fail.
// Refuse to start rather than silently handing out uid 0
// for an unknown user (same behavior as Magisk).
// https://github.com/topjohnwu/Magisk/blob/master/native/src/core/su/su_daemon.cpp#L408
// This is actually incorrect, I don't know why.
// command = command.env_clear();
// add /data/adb/ap/bin to PATH
// when AP_RC_PATH exists and ENV is not set, set ENV to AP_RC_PATH
// escape from the current cgroup and become session leader
// WARNING!!! This cause some root shell hang forever!
// command = command.process_group(0);
// switch to global mount namespace
```

## spd/src/assets.rs

```text
/// The ramdisk init rc template (Lead-owned contract asset, §3.1.3). This
/// crate does **not** use `rust-embed`: like `installer.sh`/`banner` the asset
/// is embedded with `include_str!`, so `--no-default-features` (the
/// licence-clean build path) embeds it too. It never contains key material —
/// it only names the fixed `--superkey-file` path.
/// Recreate the multicall symlinks. Targets come from [`crate::defs::DAEMON_PATH`]
/// (never hardcoded) so a future path change touches exactly one constant.
```

## spd/src/auth_list.rs

```text
//! Strict whitelist root authorisation store for SPRoot.
//!
//! The AP-managed table is a **single JSON document**
//! ([`defs::AUTH_LIST_FILE`], 0600, atomic tmp+rename) with one row per uid and
//! an explicit [`AuthState`]: `allow | deny`. This is a **whitelist**:
//!
//! * no row / `deny` → denied immediately and silently (only the audit log is
//!   updated); there is no automatic prompt and no implicit grant;
//! * `allow` → only after the user explicitly grants the app in the manager's
//!   authorisation page;
//! * uid 0 is the only table-exempt uid (it is already root). The manager is
//!   the device owner path via its Keystore-held key + `root-exec`, not a
//!   table row; every other uid — including adb shell (2000) — needs `allow`.
//!
//! `ask` existed in an earlier build as the default. It is now a **legacy
//! on-disk value only**: load normalises every `ask` row to `deny` and the next
//! `prepare_storage` persists the migration. New rows are always created as
//! `deny`; the CLI/UI cannot set `ask`.
//!
//! ## Migration (upgrade must not lose grants)
//!
//! The legacy csv ([`defs::ALLOW_LIST_FILE`], `pkg,exclude,allow,uid,to_uid,
//! sctx`) is imported **once**, on the first load after the upgrade, when the
//! JSON store does not exist yet: `allow == 1 && exclude == 0` → `allow`, every
//! other persisted row → `deny` (exactly what the old pure whitelist meant).
//! The legacy file is never written again; it stays on disk as a read-only
//! record. Contract v1.1 §3.2 named the csv (`E4`); the JSON store supersedes
//! it as the decision source — recorded as errata **E6** in NEW-DOC-05 §13.
//!
//! ## Audit log
//!
//! [`defs::AUTH_LOG_FILE`] is an append-only JSONL (0600, capped by
//! [`defs::AUTH_LOG_MAX_BYTES`]). Every line carries only the **sanitised
//! command digest** (`cmd_name` + `cmd_args` + a 16-hex SHA-256 prefix): the
//! full command line, arguments and any key material are never written.
//!
//! ## Consistency
//!
//! One writer at a time via the shared `flock` ([`package::ConfigLock`]) on
//! [`defs::ALLOW_LIST_LOCK_FILE`]; writes are tmp+rename so readers (no lock)
//! only ever see a complete generation. A torn/unreadable table denies (fail
//! closed) and is never rewritten from the torn snapshot.
/// On-disk schema version of the JSON store (bump only with a migration).
/// v2 = strict whitelist: legacy `ask` rows are normalised to `deny`.
/// Only uid 0 (root itself) is inherently allowed. The manager does not rely on
/// this table — it authenticates with the embedded key through `root-exec`.
/// adb shell (2000) and every app uid must be explicitly granted.
/// Number of newest events kept when the log is trimmed.
/// In-process serialisation of log appends; cross-process appends only ever
/// add a single small line with `O_APPEND`, so no flock is needed here (taking
/// the store lock would deadlock when a caller already holds it).
// ---------------------------------------------------------------------------
// Model
// ---------------------------------------------------------------------------
/// Per-uid authorisation state. `Allow` is the whitelist; `Deny` is the
/// default. `Ask` is retained only so v1 stores deserialize and can be
/// migrated to `Deny`; no public mutation path can create it.
/// Strict parser (lowercase only) so a typo in the CLI/API is rejected
/// instead of silently becoming a default.
/// Outcome of an authorisation decision: strict two-state whitelist.
/// One row of the authorisation table (also the `auth list --json` element).
/// Package name; `null` when the uid could not be resolved.
/// Application label. Always `null` from the AP side: labels/images need
/// `PackageManager`, i.e. the manager app resolves them (kept in the ABI so
/// the UI schema is stable).
/// Epoch seconds of the last granted / refused request (`null` = never).
/// Root-mapping options carried over from the legacy table.
/// Module-exclusion flag (contract v1.1 E4: was a csv column).
/// On-disk document: `{"version":1,"entries":[...]}`.
/// One audit-log line (never contains a full command or key material).
/// Epoch seconds (machine friendly).
/// Same instant as UTC ISO-8601 (`YYYY-MM-DDThh:mm:ssZ`), for the UI.
/// `request | set_state | revoke | migrate | grant`
/// Table state at decision time (`allow|deny|ask`), when applicable.
/// `allow|deny` for request events (historical rows may contain `ask_pending`).
/// Previous state for mutation events.
/// Sanitised digest of the requested command: executable basename only…
/// …argument count only (never the arguments themselves)…
/// …and a 16-hex SHA-256 prefix for correlation/audit.
/// Result of a mutation (`auth set` / `auth revoke` JSON output).
/// Module-exclusion flag after the change (`auth set --exclude`); it is the
/// value written to the derived `package_config` (`exclude` column) that
/// Zygisk reads as "exclude from modifications".
/// Snapshot for `selftest` (never fails; `valid == false` means unreadable).
/// True when the store still originates from a legacy csv import.
// ---------------------------------------------------------------------------
// Pure helpers (unit tested)
// ---------------------------------------------------------------------------
/// The decision rule, isolated so the whitelist can be unit tested without
/// touching `/data`:
///
/// * protected uid (root itself) → `Allow`;
/// * unreadable table → `Deny` (fail closed, same visible behaviour as the old
///   kernel-side refusal);
/// * `allow` → `Allow`;
/// * **everything else → `Deny`**: `deny`, legacy `ask`, and **no row**.
/// Normalise legacy v1 `ask` rows to the strict whitelist default (`deny`).
/// Returns how many rows were rewritten. `allow` and `deny` are untouched.
/// Convert the legacy whitelist rows into tri-state entries.
///
/// The old table granted root only for `allow == 1 && exclude == 0`, so:
/// granted rows become `allow`, every other persisted row becomes `deny`
/// (explicitly revoked apps stay revoked), and `exclude`/`to_uid`/`sctx` are
/// carried over. Duplicate uids keep the first row (later duplicates were
/// already ambiguous in the legacy file).
/// Sanitised command digest: `(basename, arg_count, sha256_prefix_16)`.
///
/// The command line and its arguments are **never** stored; only a whitelisted
/// executable name (≤48 chars), the argument count and a hash prefix, so two
/// audit lines can be correlated without leaking what was run.
/// UTC ISO-8601 without pulling in a date crate.
/// Howard Hinnant's `civil_from_days` (proleptic Gregorian, days since epoch).
// ---------------------------------------------------------------------------
// Store I/O
// ---------------------------------------------------------------------------
/// Number of legacy `ask` rows rewritten to `deny` in memory (v1 → v2).
/// Read the store; when it does not exist yet, import the legacy csv once.
/// Never writes (callers that mutate persist the result).
// Torn/corrupt document: fail closed, never rewrite from it.
// First run after the tri-state upgrade: one-way csv import.
/// Atomic write: same-directory tmp (0600 from creation) → fsync → rename.
/// Serialise the **derived APatch-compatible csv**
/// (`/data/adb/ap/package_config`) from the authoritative table.
///
/// Column contract (positional — external parsers such as NeoZygisk read
/// `parts[1]` as exclude, `parts[2]` as allow, `parts[3]` as uid):
/// `pkg,exclude,allow,uid,to_uid,sctx`.
///
/// * `allow` = 1 iff `state == allow` (so `deny`/`ask` are both 0);
/// * `exclude` = 1 iff the module-exclusion flag is set (this is the signal
///   Zygisk uses to umount an app's modules);
/// * values are sanitised so the file can never contain a stray comma: the
///   package/SELinux columns are `[A-Za-z0-9._:]`-only in practice, anything
///   else is replaced with `_` (a malformed row would shift columns for the
///   external parser — the exact failure mode we must not produce).
/// Write the derived csv atomically (0644, apd is the only writer).
///
/// 0644 (not 0600): the Zygisk side may run as a non-root helper, and the file
/// carries only package names/uids — no key material and no command history.
// Derived APatch/Zygisk signal: refreshed on every commit so an external
// parser never reads a stale table. The authoritative JSON is already
// durable; a failed sync is logged, not fatal.
/// Package name for a uid, resolved from `/data/system/packages.list`.
/// `None` (never an error) when the mapping is unavailable.
// ---------------------------------------------------------------------------
// Audit log
// ---------------------------------------------------------------------------
// A single small `write_all` per line; `O_APPEND` keeps concurrent
// appends from overwriting each other.
/// Rewrite the log down to the newest [`LOG_KEEP_LINES`] events. Best effort;
/// caller either holds the store lock or accepts a racy trim (entries are
/// append-only, so worst case one event is lost during a concurrent boot).
// ---------------------------------------------------------------------------
// Public API — decisions
// ---------------------------------------------------------------------------
/// Authorisation check for an incoming root request.
///
/// `request_uid = Some(uid)`: real requester identity (daemon socket
/// `SO_PEERCRED`, kernel-filled and unspoofable).
/// `request_uid = None`: root-context invocation (`/data/<key16>/<rand>` or
/// `bin/su` executed by an already-root caller) → allow when the caller really
/// is root (the file is 0700 and reaching it already requires root).
/// Increment `request_count` / touch `last_grant_at` / `last_deny_at` and append
/// exactly one `request` audit event. Called once per real request by the
/// daemon (the `apd.rs` fallback path does not call it, so a socket session is
/// never double counts).
// 未授权/无记录的探测请求只写脱敏审计，不插入持久行、不做两次 fsync。
// 明确登记为 deny 的行仍更新 last_deny_at / request_count。
// Rate-limit anonymous/unrecorded deny audit to at most one event per UID per second.
// ---------------------------------------------------------------------------
// Public API — table queries
// ---------------------------------------------------------------------------
/// The whole table, uid-sorted, with package names filled in when they can be
/// resolved (unknown packages stay `null`, never an error).
/// `apd auth list --json`: a bare JSON array (stable ABI for the manager UI).
/// `apd auth log --json --limit N`: newest-first event array.
/// JSON form of [`log_events`].
/// Snapshot for `selftest --json` (total failure is reported via `valid`).
// Only possible for a legacy in-memory value before migration;
// decisions already treat it as deny.
// ---------------------------------------------------------------------------
// Public API — mutations (single writer, flock protected)
// ---------------------------------------------------------------------------
/// Mutate state and/or module-exclusion under the write lock and persist —
/// **no audit event** (callers emit exactly one).
///
/// This is the single writer behind `set_auth` (CLI `auth set`), `set_state`,
/// `revoke`, `set_exclude` and `grant`. At least one of `state`/`exclude` must
/// be given: "neither" would be a silent no-op write.
// Creating a row is a change even when the values equal the defaults.
/// `--state` and `--exclude` are both optional, but at least one is required.
/// Set state and/or the module-exclusion flag in **one atomic write** (CLI
/// `auth set`), emitting a single `set_state` event (exclude change recorded in
/// `detail`). Both given → both are applied together (no partial state).
/// Set the authorisation state only (creates the row with the default `deny` +
/// resolved package when it does not exist yet) and records one `set_state` event.
///
/// Thin wrapper kept for API symmetry with [`set_auth`]; the CLI always goes
/// through `set_auth` (it may also carry `--exclude`).
/// Legacy CLI: grant root (equivalent to `set --state allow`, keeping the
/// root-mapping options). Always also clears the module-exclusion flag, which
/// is what the legacy `grant` meant for the derived `package_config`.
/// Revoke root for `uid` (equals `set --state deny`; the row is kept so the
/// manager can still show the app). Emits a single `revoke` event.
/// Set the per-uid module-exclusion bit (replaces the removed kernel kstorage;
/// also the `exclude` column Zygisk reads from `package_config`).
// ---------------------------------------------------------------------------
// Public API — maintenance
// ---------------------------------------------------------------------------
/// Synchronise the JSON table with the system package list (replaces the csv
/// `refresh_ap_package_list`): prune entries whose package was uninstalled and
/// refresh uids after a package was reinstalled with a new uid.
///
/// Fuses preserved from the csv implementation:
/// * an unreadable/torn `packages.list` **never** prunes (fail open to the
///   existing table, so a torn write cannot wipe grants);
/// * an unreadable JSON store is never rewritten (fail closed for decisions).
// Uid-only rows (manual/legacy) have no package to validate.
/// Create the JSON store / log with deterministic modes and persist a pending
/// legacy migration. Called by `deploy` (step 8) and by the daemon at startup.
// Always refresh the derived APatch/Zygisk signal: an upgrade from a build
// that predates the compat layer has auth_list.json but no package_config.
// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------
/// The upgrade must not lose a single grant: legacy `allow==1 && exclude==0`
/// rows stay allowed, revoked rows stay denied (they must not silently flip
/// to the new `ask` default).
// already granted AND excluded is not a grant in the legacy meaning
// Migration never invents an allow or an ask.
/// Strict whitelist decision table. The critical negatives: an unknown uid
/// (no row) and a legacy `ask` row are **deny**, never allow; adb shell
/// (2000) is no longer table-exempt.
// protected uid
// Legacy on-disk ask is never interactive and never a grant.
// An unreadable table must deny, even if a stale row said allow.
// Only root itself is protected; manager authenticates via key path,
// adb shell must be granted explicitly like any other uid.
// Idempotent: a second pass rewrites nothing.
/// Invalid state strings are rejected instead of defaulting.
/// The audit digest must never contain the command line or its arguments.
// Whitespace tokens after the executable: `-c`, `'cat`, `path'`.
// Nothing of the command text survives in the event fields.
// Deterministic and distinct for a different command.
/// Serialisation ABI: `state` is a lowercase string, optional fields are
/// explicit `null`, and the entry round-trips.
/// Log timestamps: UTC ISO-8601 derived without a date crate.
/// Reference parser with the exact semantics an external Zygisk
/// implementation uses (`zygiskd/src/root_impl/apatch.rs`): split on ',',
/// `parts[1]` = exclude (u8), `parts[2]` = allow (u8), `parts[3]` = uid
/// (i32); unparsable lines (the header, blanks) are skipped.
/// The derived csv must mirror the authoritative table exactly (this is
/// the file Zygisk reads): header byte-identical, positional columns
/// correct, `allow` = state==allow, `exclude` = flag.
// Both directions: every table row appears once with the mapped values.
/// Negative samples: shapes we must never emit are rejected by the external
/// parser (missing header is tolerated by design, malformed columns are not).
// header alone / blank lines → no data rows
// allow=2 is out of range
// negative exclude cannot parse as u8
// non-numeric uid
// truncated row (column loss)
// our writer never produces any of those shapes
// a package name containing a comma can never shift columns.
/// `--state`/`--exclude` validation: at least one is required.
/// `auth set/revoke --json` must expose the exclusion flag (and its
/// previous value) for the UI switch.
```

## spd/src/bootstate.rs

```text
//! Boot-loop guard (NEW-DOC-05 §5.5, contract v1.1 §3.5 addendum).
//!
//! The SK kernel has no supervisor: if a module's `post-fs-data.sh` hangs the
//! device never reaches `boot-completed`, and there is no kernel side that can
//! decide to disable modules (unlike KernelPatch, which owns the event loop).
//! The userspace replacement is a monotonic counter:
//!
//! * every `post-fs-data` run increments `boot_count`;
//! * a successful `boot-completed` clears it;
//! * `boot_count >= 2` (two consecutive boots that never completed) writes the
//!   safe-mode file and disables all modules, so the third boot comes up with
//!   the module set disabled instead of looping forever.
//!
//! All operations are best-effort: boot must never fail because the guard files
//! are unwritable.
/// How many consecutive incomplete boots force safe mode.
/// Called at the very start of `apd post-fs-data`, before any module script can
/// run. Returns the new attempt count.
/// Called after the boot-completed stage has been dispatched.
/// Write the safe-mode file (contract v1.1 §3.5 third detection path) and
/// disable every module so the next boot is guaranteed to come up.
/// True when the manager/debugger dropped the safe-mode flag file.
// One failed boot must not lock the user out of their modules.
```

## spd/src/daemon.rs

```text
//! Resident daemon for SPRoot (contract v1.1 §3.2 socket, §7, NEW-DOC-05 §5.3).
//!
//! Started by the injected `init.sproot.rc` (`service sproot-apd
//! /data/adb/apd --superkey-file /data/adb/sproot/key daemon`, property
//! trigger `sys.boot_completed=1`). Responsibilities:
//!
//! 1. **Stage ②** — dispatch the `services` stage right after start (non
//!    blocking module scripts, same semantics as APatch);
//! 2. **uid-listener** — inotify on `/data/system/packages.list.tmp`, refresh
//!    the userspace allow list (single writer, `package::ConfigLock`);
//! 3. **authorisation socket** — abstract unix socket `@sproot-<12hex>`;
//!    `SO_PEERCRED` gives the kernel-filled requester uid (v1.1 E3: this
//!    replaces the unimplementable `SP_REQUEST_UID` env injection);
//! 4. **Stage ③** — poll `sys.boot_completed` and dispatch the boot-completed
//!    stage (userspace event engine: the SK kernel has no event source), then
//!    clear the boot-loop counter;
//! 5. stay alive (init respawns us on crash; keep the daemon itself minimal so a
//!    buggy module script can never take it down — scripts are children/grand-
//!    children of forked processes, not of the daemon loop).
//!
//! The process is started as root by init and additionally escalates through
//! the SK key so the `avc_denied` trampoline treats it as a "key process"
//! (SELinux zero-touch design, 时序稿 §3.5).
/// How long the daemon waits for `sys.boot_completed=1` before giving up on the
/// boot-completed stage (it stays alive and retries on the next poll cycle).
/// Set once the boot-completed stage has been dispatched.
// ---------------------------------------------------------------------------
// Subsystem supervision (APD-2, 2026-11-11)
//
// Why this exists: both long-lived subsystems used to be `thread::spawn(|| { if
// let Err(e) = run() { error!(..) } })`. One log line, then the thread is gone.
// The daemon kept running and every health check kept passing while
//   * the uid-listener stopped syncing app installs into the authorisation
//     table (new apps silently get the wrong decision), or
//   * the auth socket stopped accepting (every su request fails).
// That is silent degradation — the same class of defect as the post-fs-data
// budget hole fixed in APD-1.
//
// The supervisor below runs each subsystem, waits for it to exit, and restarts
// it a bounded number of times with exponential backoff. State is published in
// an atomic so `selftest` can report it without asking the daemon.
// ---------------------------------------------------------------------------
/// Lifecycle state of one supervised subsystem.
///
/// The explicit `#[repr(u8)]` discriminants are what `SubsystemStatus::state()`
/// decodes back — keep the two in lockstep.
/// Never started yet.
/// Running normally.
/// Exited/crashed and waiting out a backoff before the next attempt.
/// Gave up after [`defs::SUBSYSTEM_MAX_RESTARTS`] attempts — **terminal**.
/// Delay before restart attempt `attempt` (1-based), or `None` when the budget
/// is exhausted.
///
/// This is the whole restart policy as a pure function, so it can be tested
/// without spawning anything:
///
/// * `attempt` 1, 2, 3 with a budget of 3 → `Some(1s)`, `Some(2s)`, `Some(4s)`;
/// * `attempt` > budget → **`None`** (give up);
/// * `attempt` 0 is treated as 1 (defensive: never returns a zero-delay
///   busy-loop, which would spin the daemon at 100% CPU during a failure).
///
/// Returning `None` rather than `Some(ZERO)` matters for the same reason as the
/// post-fs-data budget: a zero delay is a silent infinite retry, which looks
/// identical to "recovered" in a log that only records timestamps.
/// Per-subsystem supervision record, published for `selftest`.
/// Number of *restarts* performed so far (not counting the first start).
// NotStarted
/// The two supervised subsystems. Process-global so `selftest` (a different
/// process) can read them via the shared state file, and so `--selftest` inside
/// the daemon reads the same record.
/// Hard cap on concurrently handled auth-socket connections. An unauthenticated
/// local app can open silent connections (the abstract name is enumerable via
/// /proc/net/unix); without a cap every accept spawned a 10s-blocked thread and
/// could exhaust the daemon. Excess connections are closed immediately.
/// Snapshot of both subsystems, for `selftest` / `state.json`.
/// True when the subsystem is functional right now (running).
/// Read the supervision status of both subsystems.
///
/// `live` is `false` when the daemon is not running in *this* process (the
/// usual case for `apd selftest`): the atomics then reflect a fresh process
/// that never started them, so the caller must treat `NotStarted` as
/// "unknown/not applicable" rather than "failed". `selftest` does exactly that.
/// Run a subsystem forever, restarting it a bounded number of times.
///
/// `run` is called repeatedly; each call is expected to block for the lifetime
/// of the subsystem. When it returns (cleanly or not) the supervisor waits
/// `restart_delay` and calls it again, until the budget is exhausted — at which
/// point the state becomes [`SubsystemState::GaveUp`] and the thread ends.
///
/// Panics inside `run` are caught: without this, a panic would kill the thread
/// silently (Rust's default) and the failure would never be logged at all.
// Returned Ok without being asked to stop: treat as an exit that
// still needs a restart (the loop functions are infinite, so
// returning at all is anomalous).
// Rust prints the panic payload on stderr; record it here so it
// is also visible in logcat as a daemon-level event.
/// Persist subsystem health for out-of-process readers (`selftest`).
///
/// Deliberately best-effort: a failure to write the report must never affect
/// the daemon. The file is 0644 because it carries no secrets — only state
/// names and counters.
/// Read the daemon-published subsystem state (`None` when absent/unreadable).
///
/// Used by `selftest` from a different process. Absence means "the daemon has
/// not published anything", which `selftest` reports as `unknown` — never as a
/// pass.
/// Wait (bounded) for the detached child to write its readiness byte.
/// `Some(b'R')` = ready; `None` = EOF/timeout/error (must clean up).
/// Root-side bounded launcher used by `apd daemon --detach`.
///
/// The child creates a new session/process group, runs normal daemon startup,
/// and writes `R` on the readiness pipe immediately before entering its idle
/// loop. The parent returns Ok only after seeing `R`; on EOF/timeout it kills
/// the whole new session (it is root, unlike the manager's `Process.destroy`)
/// and reaps it, so a failed start cannot leave `daemon.lock` held forever.
// Child: detach from the caller's process group before doing any work.
// Never unwind through the parent's Rust runtime state in a forked child.
/// `apd daemon` entry point.
// Silent: the rc may have started us before the manager deployed
// (first-boot window, 时序稿 §3.4). Do not spam logs, do not crash.
// Held for the whole process lifetime: closing the fd would release the
// flock and let a second daemon start. The `_` name documents that the
// guard's value (not its contents) is what matters.
// Normal: init's `oneshot` + `disabled` service can race a manual
// start. Distinguishable from a real failure on purpose.
// NOT "already running": the lock could not even be created. Logging
// this as AlreadyRunning (the old behaviour) hid a real deployment
// problem behind a benign message.
// (0) Persist the tri-state authorisation store / audit log and finish a
//     pending legacy-csv migration before any request can arrive
//     (NEW-DOC-05 §13: upgrade must not lose grants).
// (1) Stage ② — non-blocking module service scripts.
// (2) uid-listener: keeps the allow list in sync with the system package
//     list. Supervised (APD-2): a crash here used to be one log line and
//     then silence — app installs stopped updating the authorisation table
//     while the daemon kept looking healthy.
// (3) Authorisation socket for third-party root requests. Supervised for the
//     same reason: it is the ONLY way an app can request root (contract
//     v1.1 §3.2), so its death means every su request fails silently.
// (4) Stage ③ — userspace boot-completed detection. The key is cloned into
//     a *new* locked copy for this thread; both copies zeroise on drop.
// APD-2: a panic here would silently kill the thread and the boot stage
// would never run (modules would never get their boot-completed
// scripts). Catch it so it is at least logged.
// Publish an initial snapshot so `selftest` sees "running" immediately rather
// than waiting for the first restart event.
// Startup complete: release the bounded launcher. From here on the daemon
// is intentionally long-lived; the parent must NOT kill it on success.
// (5) Stay alive. Init restarts us if we ever return/crash.
// Keep the published snapshot fresh (it embeds boot_stage_done).
/// Why the single-instance lock was not obtained.
///
/// The old code returned `Option<std::fs::File>` and collapsed every failure
/// into `None`, so the caller logged "another instance is already running" even
/// when the real cause was a missing directory or a bad permission. That makes
/// both states indistinguishable in the log and in `selftest` (APD-2 ②-3).
/// We hold the lock.
/// Another daemon holds it — a **normal** condition, exit quietly.
/// Could not even create/open the lock file.
/// Exclusive **non-blocking** lock on `daemon.lock`.
///
/// Non-blocking is load-bearing: this daemon is started by init's `oneshot`
/// service, and a blocking `flock` on a contended lock would hang the start
/// sequence. `LOCK_NB` returns `EWOULDBLOCK` immediately instead.
///
/// Backoff/race semantics: two daemons starting simultaneously is fine — exactly
/// one wins `flock`, the loser exits cleanly. The winner truncates and rewrites
/// the pid afterwards, so a reader may briefly see the previous pid; `daemon_pid`
/// only uses it for display, never for liveness decisions.
// EWOULDBLOCK == EAGAIN on Linux/Android; compare against the raw code
// with a single constant so the match stays exhaustive everywhere.
// Record the pid for the manager (`version --json`).
// ---------------------------------------------------------------------------
// Authorisation socket
// ---------------------------------------------------------------------------
/// Abstract socket name, persisted for the client library (no key material).
///
/// BUG-APD-11 (2026-11-13): there is deliberately **no fixed fallback name**.
/// The old `"sproot-default"` fallback handed every local app a predictable
/// abstract-namespace target: an app that binds `@sproot-default` first wins
/// the name (the abstract namespace is first-come-first-served with no
/// permission check), the daemon's own bind then fails with EADDRINUSE — the
/// supervisor retries 3 times and GaveUp — or worse, the squatter poses as the
/// daemon and collects client commands. When the persisted name is unavailable
/// a FRESH RANDOM name is generated (and best-effort persisted); a random name
/// cannot be pre-squatted.
/// Read the persisted socket name or create a fresh random one (idempotent).
// OwnedFd closes the listener on every return/panic path; a leaked listener
// would make supervisor rebinds fail with EADDRINUSE until GaveUp.
// Own the accepted fd immediately so a rejected/spawn-failed connection
// cannot leak.
// The closure (and its OwnedFd/permit) was dropped by spawn's error path.
/// `socket(AF_UNIX, SOCK_STREAM)` + `bind()` to an abstract name (`@name`).
// leading NUL + trailing NUL
// sun_path[0] = NUL marks the abstract namespace.
/// Read-only socket probe for `selftest`: bind then immediately close.
/// `EADDRINUSE` means a daemon is already listening on that abstract name.
// Strict whitelist authorisation: SO_PEERCRED uid + the table. Only an
// explicit `allow` (or uid 0) proceeds. Unknown uid, legacy ask rows and
// unreadable tables are denied immediately and silently — no prompt, no
// implicit grant.
// One audit event + request_count / last_*_at update per real request.
// 未认证首包必须快速到达：10s 慢连接会被 32 个槽位放大为拒绝服务。
// Accept both `{"cmd":"..."}` and a plain command line.
/// Concurrently drain a piped stream into a buffer.
///
/// BUG-APD-3 (2026-11-13): the previous implementation called `wait_timeout`
/// FIRST and only then `read_to_string`'d the pipes. Any command producing more
/// output than the pipe buffer (~64 KiB on Linux) blocked inside its own
/// `write(stdout)`, the parent sat in `wait_timeout` for the full
/// SCRIPT_TIMEOUT_SECS and then SIGKILL'd it — every large-output command
/// "timed out" and the response was empty. The fix is the standard pattern
/// (same as the manager's ApdClient.rootExec): spawn reader threads that drain
/// the pipes into buffers WHILE the main thread waits, so the child never
/// blocks on a full pipe and the collected output is returned even when the
/// session is killed.
// Best effort: on error keep whatever was collected so far.
// Only the daemon (root) writes this; the session child cannot spoof it
// because the daemon forks it directly (contract v1.1 §3.2(a)).
// Session leader: `utils::wait_timeout` kills the whole group on timeout.
// Start the drainers BEFORE waiting: this is the load-bearing ordering of
// the BUG-APD-3 fix.
// Join the drainers: after wait/kill the writers are gone, so read_to_end
// returns promptly with everything the child produced before it died —
// output is preserved even on the timeout path instead of being lost.
// Strict whitelist response: allow | deny.
/// Generate a random socket name (`sproot-<12 hex>`), used by `deploy`.
/// Write the socket name file during deploy (0644 so the client library of a
/// third-party app can read it; the name carries no key material).
/// True once the boot-completed stage has been dispatched in this process.
/// Pid recorded by the running daemon (from the instance lock file).
// -----------------------------------------------------------------------
// APD-2 subsystem restart policy (2026-11-11).
//
// `restart_delay` is the entire restart decision as a pure function: how
// long to wait, and — crucially — when to STOP. The pre-APD-2 behaviour was
// "log one line and never restart", i.e. give up immediately; a naive fix
// would be "restart forever", which spins the daemon during a persistent
// failure. Both extremes are caught below.
// -----------------------------------------------------------------------
/// Positive: the first three attempts back off 1s / 2s / 4s.
/// **Negative sample: past the budget it must return `None`.**
/// A function that keeps returning `Some(..)` would restart a permanently
/// broken subsystem forever — the failure would never be reported as final.
// A wildly out-of-range attempt is still None, not an overflow.
/// **Regression guard against the pre-APD-2 behaviour**: "one line then
/// never restart" is equivalent to a budget of zero. If someone reverts the
/// supervisor to give-up-immediately, this assertion fails.
// The old code never restarted. Encoding that as budget 0 must mean
// `None` for the very first attempt; the production budget must be > 0
// so this is a *different* regime, not the shipped behaviour.
/// Attempt 0 is not a valid attempt; it must not produce a zero delay
/// (which would be a busy-loop) nor a `Some`.
/// The delay must never be zero — a zero backoff is a hot retry loop.
/// The backoff is capped: otherwise a bigger budget yields delays that
/// outlive the boot.
/// The delay is monotonically non-decreasing while the budget lasts.
// -----------------------------------------------------------------------
// Subsystem state machine
// -----------------------------------------------------------------------
/// Round-trips every state through the atomic encoding used for the
/// published snapshot. A mismatch here would make `selftest` read the wrong
/// verdict (e.g. `gave_up` decoding as `running`).
/// `GaveUp` must never look healthy: `selftest` keys its FAIL on this.
/// Every state has a distinct, stable string (it is a JSON contract field).
// -----------------------------------------------------------------------
// The supervisor itself, exercised with a failing body (no real daemon).
// -----------------------------------------------------------------------
/// A subsystem that always fails must be retried exactly
/// `SUBSYSTEM_MAX_RESTARTS` times and then land on `GaveUp` — not loop
/// forever, and not give up after one attempt.
// Drive the same decision the supervisor uses, without sleeping: count
// how many attempts are permitted.
/// `subsystems_report` must always name both supervised subsystems, even in
/// a fresh process that never started them (selftest relies on the names).
/// In a fresh test process nothing has been started, so nothing may claim to
/// be healthy — this is exactly the "unknown, not pass" rule.
// -----------------------------------------------------------------------
// BUG-APD-3 (2026-11-13): run_su must drain the pipes CONCURRENTLY with
// the wait. The pre-fix order (wait_timeout first, read later) dead-locked
// on any command whose output exceeded the pipe buffer (~64 KiB): the child
// blocked in write(stdout), the parent waited out the whole timeout and
// then killed it — every large-output command "timed out" with empty
// output.
//
// The tests exercise the same drain machinery (`run_su` itself, parameter-
// ised over the binary so no deployed `su` is needed): `sh -c 'seq ...'`
// produces ~1.2 MB — far past the pipe buffer.
// -----------------------------------------------------------------------
/// Run a command through the exact run_su plumbing (same piped streams,
/// same drainers, same wait) but with an arbitrary program, so the test
/// needs no deployed su binary.
// Same ordering run_su uses — drainers BEFORE wait. If someone reverts
// run_su to wait-then-read, this shared-shape test still passes (it
// uses the fixed ordering), which is why the source-level guard below
// pins run_su's actual ordering too.
// Killed (timeout): the drained data still comes back.
/// Large output (~1.2 MB, way past the ~64 KiB pipe buffer) must come back
/// complete and NOT be reported as a timeout (exit 124). Under the pre-fix
/// wait-then-read order the child blocks in write(), the parent burns the
/// whole timeout and returns 124 with truncated/empty data — this test
/// goes red there.
/// Even a killed (timed-out) session returns the output produced before
/// the kill — the drainers collect what was already written.
// Emit a known line, then sleep long enough to be killed.
// Short timeout so the kill path is taken deterministically.
/// Strip `//` line comments (and the prose inside them) from Rust source,
/// so source-level guards match actual code and never trip over the
/// comments that document the very defect they forbid. (A previous
/// incarnation of these guards failed exactly that way.)
/// Source-level guard on run_su's load-bearing ordering: the drainers must
/// be started BEFORE wait_timeout. Reverting to wait-then-read (the
/// deadlock) trips this. Comments stripped so the guard matches code only.
// And the old shape must stay gone from run_su (bounded to the
// function body so helpers elsewhere in the file stay out of scope).
// -----------------------------------------------------------------------
// BUG-APD-11 (2026-11-13): no fixed socket-name fallback.
//
// The abstract namespace is first-come-first-served with no permission
// check, so a fixed fallback name ("sproot-default") could be pre-squatted
// by any local app: the daemon's bind would then fail (GaveUp after 3
// retries) or the squatter would impersonate the daemon. The fallback must
// be a FRESH RANDOM name every time.
// -----------------------------------------------------------------------
/// Source-level negative sample: the fixed fallback name must be gone from
/// the fallback path. Restoring `"sproot-default"` → red. Comments are
/// stripped and the search stops at the tests module, so neither the
/// documentation of why the name is forbidden nor this test's own string
/// literals can trip the guard.
// The fallback must generate a random name instead.
/// The fallback name is random, i.e. two successive fallbacks differ and
/// neither collides with the old fixed name.
// Shape: `sproot-` + 12 hex chars.
// UnixStream::pair gives a portable host pipe-like fd without any
// device-only calls; wait_daemon_ready only needs poll+read on the fd.
```

## spd/src/defs.rs

```text
/// Daemon path. The binary keeps the APatch-era path so module scripts, the
/// manager and the injected init rc all reference one stable location.
// warning: this directory should not change, or you need to change the code in module_installer.sh!!!
// Metamodule support
// Module config
/// Per-module install state (audit trail written by `module install --json`).
// ---------------------------------------------------------------------------
// SPRoot (SK) private state. Contract v1.1 §4 + NEW-DOC-05 §3.1.3: the key
// file is 0600 root-only and the only carrier of the root key outside the
// patched kernel. Content = 47-char escalation token, plain text, no NUL.
// ---------------------------------------------------------------------------
/// Canonical key file — the exact path the injected `init.sproot.rc` passes to
/// `--superkey-file` (NEW-DOC-05 §3.1.3). 0600 root:root. The AP-side content
/// is the 47-char escalation token as plain text (no NUL); the kernel-side
/// shellcode format (47 chars + NUL) is a different thing and is never this
/// file. `secret` still strips a stray NUL on read, defensively.
/// Audit copy of the rc template written by `deploy`; the ramdisk
/// `/init.sproot.rc` is the copy init actually consumes.
/// Presence means safe mode (contract v1.1 §3.5, third detection path).
/// Boot-loop guard counter (NEW-DOC-05 §5.5): incremented on every
/// post-fs-data, cleared on boot-completed; >= 2 forces safe mode.
/// Deployment state, machine readable, never contains the key or its prefix.
/// Marker written at the start of `deploy` and removed once `state.json` is in
/// place (APD-3 ③-1). While it exists, a deployment was interrupted after it had
/// already written files — the "binary present but state says not deployed"
/// inconsistency. 0644: no secrets, and QA/`version --json` must read it.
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
/// Alias names to look for inside a discovered `by-name` directory, in priority
/// order. `boot` first: on A/B devices both links usually exist and `boot` is
/// the slot-suffixed one the user actually flashes. `boot_a` is the fallback for
/// layouts that only publish the slot links.
/// Cap on directory entries examined per scanned directory. A real `by-name`
/// holds ~30 partitions; the cap only matters on malformed/mocked layouts, and
/// it exists so a pathological `/dev/block` can never turn the probe into a
/// long scan (the probe runs inside `deploy` and `selftest`).
/// Cap on how many `.../by-name` directories are visited while descending one
/// level under each of [`AVB_SCAN_ROOTS`]. Guards against a mocked/sparse
/// `/dev/block/platform` with tens of thousands of entries.
/// Diagnostic/test override: point the AVB auditor at a regular file (an
/// unpacked `boot.img` or a copy of the partition). Written by nobody in
/// production; when it is in effect the check detail says so, so an overridden
/// run can never be mistaken for a real device measurement.
// ---------------------------------------------------------------------------
// Authorisation table (contract v1.1 §3.2/§3.6, E4): ONE csv file
// (pkg,exclude,allow,uid,to_uid,sctx). `exclude` is a row field — the separate
// `exclude_list` file of v1.0 §3.6 is deliberately NOT implemented.
// ---------------------------------------------------------------------------
/// flock target serialising every writer (daemon, uid-listener, `auth` CLI).
/// Single-instance lock for the resident daemon (`apd daemon`).
/// Root-side bound for `apd daemon --detach` to report readiness. If the child
/// hangs before publishing its snapshot, the parent kills the new session so a
/// half-started daemon cannot hold `daemon.lock` forever.
/// Subsystem health published by the daemon for out-of-process readers
/// (`apd selftest` runs in a different process, so it cannot read the daemon's
/// atomics). 0644 — contains state names and counters, never secrets.
///
/// Written by `daemon::publish_subsystem_state()`; absence means "not
/// published", which `selftest` reports as `unknown`, never as a pass.
// ---------------------------------------------------------------------------
// Three-state authorisation store + audit log (NEW-DOC-05 §13, 2026-11-10).
// The legacy csv above stays on disk as the one-way **migration source**; the
// JSON document below is authoritative for every decision since the tri-state
// upgrade (`allow | deny | ask`). One writer (flock), tmp+rename for readers.
// ---------------------------------------------------------------------------
/// Append-only JSONL audit trail for grant/deny/ask events (0600, capped).
/// Over this size the log is rewritten down to the newest 500 events.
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
/// `-V` version string: clap prints `<name> <version>` → `apd 10762`.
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
/// Derived APatch-compatible signal file read by NeoZygisk/OnyxZygisk.
/// Header must match the APatch csv layout byte for byte: external parsers rely
/// on positional columns (`parts[1]` = exclude, `parts[2]` = allow,
/// `parts[3]` = uid), so a missing/renamed column silently breaks them.
/// File holding the abstract unix socket name used by the su authorisation
/// channel (`@sproot-<12 hex>`). World readable so the client library can find
/// the daemon; the name itself carries no key material (contract v1.1 §0.4).
/// Default timeout for a single module/common script run, seconds. Module
/// scripts run inline with init's post-fs-data, so an unbounded script is a
/// boot hang; the plan (NEW-DOC-05 §5.2/§5.5) requires a per-script budget.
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
/// Timeout for the small `sh -c` housekeeping commands inside post-fs-data
/// (log rotation, `.old.log` moves). These are filesystem operations that
/// should complete in milliseconds; 10 s is already pathological. They used to
/// run with a bare `.wait()` and no bound at all.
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
/// Base backoff for subsystem restarts, seconds. Delay for attempt N is
/// `BASE * 2^(N-1)` → 1 s, 2 s, 4 s (capped by [`SUBSYSTEM_MAX_BACKOFF_SECS`]).
/// Upper bound on a single backoff delay, seconds. Without this, a larger
/// restart budget would produce delays long enough to outlive the boot.
/// How often the supervisor polls a subsystem's liveness, milliseconds.
/// Property polled by the daemon to detect boot completion (contract v1.1 §7:
/// userspace event engine — the SK kernel has no event source).
/// Commit the binary was built from (`unknown` outside a git checkout). Used by
/// `version --json` so the manager can compare the APK-bundled libapd.so with
/// the deployed `/data/adb/apd` (NEW-DOC-05 §6.2 version consistency check).
```

## spd/src/deploy.rs

```text
//! Deployment / bootstrap for SPRoot (contract v1.1 §7, NEW-DOC-05 §6.2).
//!
//! The manager app cannot write `/data/adb` before it has root. The bootstrap
//! therefore works in three stages (NEW-DOC-05 §6.1):
//!
//! 1. patching time  — no root, `/data` untouched (manager only patches boot);
//! 2. first boot     — the manager execs this binary as its own uid, the binary
//!                     self-escalates (`supercall::escalate`), then this module
//!                     performs the 9-step deploy below;
//! 3. second boot    — the injected `init.sproot.rc` starts the daemon and the
//!                     normal module lifecycle works.
//!
//! Every step is idempotent and verified; nothing is written outside the
//! documented paths, and a partially failed deploy leaves no half-installed
//! binary behind (tmp + rename everywhere).
/// Key ABI length, **exact**: the AP-side key file holds 47 plain-text bytes and
/// the kernel compares exactly those 47. Anything else is rejected (or, for the
/// documented 48-position display format only, mapped once with a log line)
/// rather than silently truncated — a 48/49-byte input truncated to 47 yields a
/// token the kernel rejects, which turns an ABI mix-up into a silent
/// privilege-escalation failure (HANDOFF §6.8, Skroot-Next lesson).
/// Random hidden-file name length (contract v1.1 E2: random 16 chars, NOT `su`).
/// Build commit of the deployed binary; compared by the manager against the
/// APK-bundled `libapd.so` (version consistency check).
/// AVB audit evidence captured **from the boot partition** at deploy time.
///
/// This used to be the literal `"vbmeta_untouched"`, which made the selftest
/// tautological (write a constant, read the constant back). It is now the
/// measured observation produced by [`probe_avb`]: `"avb_ok"` when a footer
/// was located and digested, `"avb_no_footer"` when the partition carries no
/// AVB footer, `"avb_unobservable"` when the device could not be read at all.
/// Only `"avb_ok"` is a positive claim; the other two are explicitly *not*.
/// SHA-256 of the whole 64-byte AVB footer (the part that carries
/// `original_image_size` / `vbmeta_offset` / `vbmeta_size`). `None` when the
/// partition could not be observed — never a placeholder string.
/// SHA-256 of the embedded vbmeta section `[vbmeta_offset, +vbmeta_size)`.
/// `None` unless `avb == "avb_ok"`.
/// Which device/path the observation came from (audit trail; `None` when
/// unobservable). Kept so a mismatch is diagnosable instead of just "FAIL".
/// Every path the AVB probe tried, with the reason each was skipped
/// (2026-11-11 P0-4). `None` for state files written before this field
/// existed. Its purpose is field diagnosis: when a device reports
/// `avb_unobservable` this says whether the `by-name` directory was missing,
/// which aliases existed, and whether `open` was denied — without it the
/// report is a bare "unknown" that cannot be acted on.
/// Total partition size in bytes at observation time. A later change means
/// the partition was rewritten (footer is at the *end*, so any resize moves
/// it) — the selftest re-measures and compares.
/// Random file name inside `/data/<key16>/`, needed by `undeploy`.
/// Contains no key material (the directory name is derived from the key
/// file at undeploy time, never persisted).
/// Entry point for `apd deploy --source <nativeLibDir> --superkey-file <P>`.
// APD-3 ③-1: mark the deployment as IN PROGRESS before the first write.
//
// The steps below write files and are aborted by `?`. Before this marker, a
// failure at step 3 left `/data/adb/apd` on disk while `state.json` (written
// at step 9) was still absent — so `version --json` reported
// `deployed=false` even though the binary was installed. "File present but
// state says no" is a silent inconsistency that the manager's `InstallState`
// cannot distinguish from "never deployed".
//
// The marker makes that intermediate state *explicit* instead: while it
// exists, the deployment is known-incomplete and callers must report that
// rather than guess. It is removed once the state file is written.
// The key file passed on the command line is the authority; it is copied to
// the root-only location and never echoed.
// ABI normalisation happens exactly once, here, and is logged. Every writer
// below receives a value that is *already* 47 bytes, so no code path can
// truncate silently: `key_material` refuses anything that is not 47.
// `apd` itself, so module scripts can resolve `Command::new("apd")` (P0,
// 2026-11-11). Deliberately folded into step 4 rather than added as step 5:
// it is the same operation as the two above, and inserting a step would
// renumber 5..10 and desynchronise every log line from the docs/CLI contract.
// The key file is the start-chain's single point of failure: `?` aborts
// deploy (non-zero exit, no "pretend success") when it cannot be written.
// Auth channel name (0644, no key material); idempotent on re-deploy so a
// running daemon keeps its already-bound name.
// APD-3 ③-1: the deployment is now complete and self-describing; the marker
// must go so nobody reports a finished deploy as half-done.
/// Entry point for `apd undeploy [--keep-modules]`.
// 1. symlink first so no stale entry points at a half-removed binary.
// 2. hidden directory: derive the name from the root key, never persisted.
// 3. private state. The key file is the only secret on disk: unlink it
//    first so even a partially failed undeploy cannot leave it behind,
//    then the rc audit copy and the directory itself.
// 4. working tree. Module data (`/data/adb/modules`, configs) is user data:
//    only removed when the caller did not ask to keep it.
// The apd entry added for module scripts (P0, 2026-11-11). Removed here — and
// under its own name, not by removing BINARY_DIR wholesale — so this list
// stays the single place that enumerates everything deploy created.
// 5. the binary itself last.
/// Derive the **exactly 47-byte** key ABI material from the raw input, once, at
/// the deployment boundary.
///
/// * 47 chars — canonical AP-side format, used as is;
/// * 48 bytes — accepted with an explicit `warn!` (never silently). This is
///   either the manager's 48-position display format (`SecretStore` generates
///   48 chars and the last one is display-only — C1 §2.2 / contract v1.1 E1) or
///   the kernel-inlined `47 + NUL` shape; both resolve to the first 47 bytes.
///   The 48th byte must then be NUL, blank or `[A-Za-z0-9]`, otherwise it is a
///   typo, not a display position;
/// * every other length — hard error. 49+ is a *different* key from another ABI
///   (the Skroot-Next mix-up); truncating it to 47 would produce a token the
///   kernel silently rejects, i.e. exactly the silent escalation failure this
///   function exists to prevent.
///
/// The result is a [`secret::SecretKey`] (mlock'ed, wiped on drop) and the only
/// shape [`write_key_file`] accepts.
/// `/data/adb/{ap/bin,ap/log,sproot,modules,modules_update}` with 0700/0755.
// ---------------------------------------------------------------------------
// APD-3 ③-1: incomplete-deployment marker
// ---------------------------------------------------------------------------
/// Create the "deploy in progress" marker.
///
/// Deliberately best-effort (`let _ =`): failing to write a marker must not be
/// the thing that breaks a deployment. Its absence only means callers fall back
/// to the old (ambiguous) behaviour, never that deploy aborts.
///
/// The directory may not exist on the very first deploy (step 1 creates it), so
/// this creates it too — `create_dir_all` is idempotent.
/// Remove the marker — called once `state.json` has been written successfully.
/// Is a deployment currently half-done?
///
/// True means: some step of `deploy` failed after it had already written to
/// disk, so the filesystem state is **not** the "not deployed" state even
/// though `state.json` may be missing. Callers (`version --json`, `selftest`)
/// report this explicitly instead of guessing from file presence.
/// Read the marker's contents (pid + start time), for diagnostics.
/// Temp path for an atomic write: the **full target name plus `.tmp`**.
///
/// Never use `Path::with_extension("tmp")` for this. `with_extension` *replaces*
/// the extension, so:
///
/// | target | `with_extension("tmp")` | this function |
/// |---|---|---|
/// | `/data/adb/sproot/init.sproot.rc` | `init.sproot.tmp` | `init.sproot.rc.tmp` |
/// | `/data/adb/sproot/state.json`     | `state.tmp`       | `state.json.tmp` |
///
/// The substitution silently drops part of the name, so two distinct targets
/// that share a stem collapse onto one temp file. If a future `init.sproot.bin`
/// is added next to `init.sproot.rc`, both would write `init.sproot.tmp`; one
/// writer's temp can be renamed away by the other and it still believes the
/// write succeeded — silent cross-file corruption that no error surfaces.
///
/// Appending keeps the mapping injective: distinct targets always get distinct
/// temp files, and the temp stays in the **same directory** as its target, which
/// is what makes `rename` atomic (same filesystem).
/// Copy `src` to `dst` atomically (tmp + rename) and verify byte length.
// `.tmp` is *appended* to the full name, never substituted for the
// extension (APD-4). `Path::with_extension("tmp")` would turn
// `init.sproot.rc` into `init.sproot.tmp` and `state.json` into `state.tmp`,
// so two targets sharing a stem would race on the same temp file: writer A's
// temp gets renamed away by writer B and A believes its write succeeded.
// Silent cross-file corruption is the worst possible failure mode here.
/// Build the exact on-disk key material: the 47 key bytes, plain text.
///
/// ABI (NEW-DOC-05 §3.1.3, HANDOFF §6.8): the **AP-side file** is 47 chars
/// with no NUL and no newline; the kernel-side shellcode stores 47 chars + NUL,
/// but that terminator is *not* part of this file. A NUL here would make
/// `CString::new` fail in older readers and is therefore forbidden.
// Strict, no truncation: a 48/49-byte value reaching this writer means it
// never went through `abi_key`. Refuse it instead of writing a key that
// would not match the kernel token (silent escalation failure).
/// Write the canonical key file (`defs::SPROOT_KEY_FILE`).
///
/// * mode 0600, directory 0700, owner root (deploy already runs as root);
/// * content = [`key_material`] (47 chars, plain text, no NUL/newline);
/// * **atomic**: temp file in the same directory (0600 from creation) → fsync
///   → rename over the target, so a crash can never leave a truncated/empty
///   key behind — the old key stays readable until the rename;
/// * **idempotent**: byte-identical content is left untouched (mode is still
///   re-asserted); different content is overwritten and logged (never echoed);
/// * the in-memory copy is wiped with `write_volatile` right after the write.
// The comparison read the old key into the heap too: wipe that copy now,
// in every branch (no key bytes may outlive this function).
// SAFETY: `previous` is a live, uniquely-owned buffer we no longer use.
// SAFETY: `material` is a live, uniquely-owned buffer we no longer use.
// Wipe before the rename: no later error path can keep the secret alive.
// SAFETY: `material` is a live, uniquely-owned buffer we no longer use.
// Make the rename itself durable (crash after rename, before write-back).
/// Write the rc audit copy (`defs::SPROOT_RC_FILE`, 0644).
///
/// init only consumes the ramdisk `/init.sproot.rc`; this copy is written so
/// `selftest`/QA can prove which template the manager shipped and that it
/// still names the fixed `--superkey-file` path. Atomic like everything else.
// Appended `.tmp` (APD-4): must be `init.sproot.rc.tmp`, never
// `init.sproot.tmp` — see `tmp_sibling`.
/// install_su 等价物 (contract v1.1 §3.4/E2): hidden dir + random 16-char file
/// + `/data/adb/ap/bin/su` symlink. Returns the random file name.
///
/// **Idempotent (APD-3 ③-2).** The 16-char name is random on every deploy, so
/// re-running deploy used to leave the previous deployment's binary behind: N
/// deploys = N orphaned copies of apd inside the hidden directory (verified
/// empirically before this fix). Those copies are an attack surface (an old
/// binary still executable as root) and pure waste. Every *other* regular file
/// in the directory is removed before installing the new one, leaving exactly
/// one — which is what `read_state().hidden_file` promises.
// The directory name is derived from the key, so a re-deploy with the
// same key reuses it; a key change (re-patch) leaves the old one behind
// and undeploy with the old key is the documented cleanup.
// Remove any previous deployment's binary. Done AFTER the new one is safely
// in place so a failure here cannot leave the device with no su at all.
// Only regular files are touched: never the directory itself, never the
// new file, and never anything that is not ours (a symlink is left alone —
// `symlink_metadata` lets us tell).
/// Initialise the authorisation storage.
///
/// * the **legacy csv** (`defs::ALLOW_LIST_FILE`) is created header-only when
///   missing: it is no longer the decision source (NEW-DOC-05 §13), but
///   `deploy`'s smoke check and old tooling still expect the file, and it is
///   the one-way migration source for devices upgrading from the whitelist;
/// * the **tri-state JSON store** + audit log are created by
///   [`crate::auth_list::prepare_storage`] (0600, atomic, flock protected).
// ---------------------------------------------------------------------------
// AVB observation (2026-11-10 S1). See `defs::AVB_BOOT_CANDIDATES`.
//
// The project rule (HANDOFF-2026-11-08 §"教训", NEW-DOC-02 T-12 铁律) is that a
// new assertion must first be proven able to FAIL. The observation below can
// fail three ways, all reachable in unit tests against plain files:
//   * footer magic missing at the end of the partition  → `NoFooter`
//   * vbmeta section out of bounds / overlapping footer → `Unobservable`
//   * footer or vbmeta digest differs from the recorded  → selftest FAIL
// ---------------------------------------------------------------------------
/// AVB footer length in bytes (`avb_footer` is a fixed 64 B struct at the very
/// end of the partition; mirrors `app/.../Elf.kt: AVB_FOOTER_SIZE`).
/// `AVBf` magic, big-endian struct per avbtool.
/// How far the observation actually got.
///
/// This is **explicit state, not a guess derived from `partition_bytes`**
/// (auditor finding 2026-11-10 #3): "we could not read the partition" and "we
/// read it and there is genuinely no AVB footer" are different facts and must
/// stay distinguishable in `state.json`, otherwise a device whose partition is
/// unreadable silently reports the same thing as a device that legitimately has
/// no AVB — and neither may look like a pass.
/// Footer located, magic + bounds valid (and in full mode, vbmeta digested).
/// Partition fully readable, and it carries **no** `AVBf` footer at the tail.
/// A legitimate un-AVB'd vendor image: nothing to have touched.
/// Opened and sized, but the footer or its vbmeta range is malformed.
/// We saw *something* and could not decide — distinct from `NoFooter`.
/// Could not open, could not size, or the partition is too small to hold a
/// footer. Nothing was measured.
/// Result of reading the AVB footer off a partition/file.
/// SHA-256 of the 64-byte footer itself.
/// SHA-256 of the embedded vbmeta section — `Some` only when the section was
/// actually read (the cheap footer-only mode leaves it `None`; see
/// [`observe_avb_footer_only_from_path`]).
/// `true` when a footer with valid magic **and** structurally valid vbmeta
/// bounds was located at the tail. In footer-only mode this is a statement
/// about the footer alone (the vbmeta bytes were not compared).
/// How far the observation got (drives `code()`; never inferred).
/// Why the observation is incomplete (`None` when fully observed).
/// Machine code stored in `state.json` / reported by the selftest and the
/// module `--json` responses. Values are stable identifiers:
///
/// * `avb_ok`          — measured: footer present (and, in full mode, its
///   vbmeta section digested).
/// * `avb_no_footer`   — measured: the partition is readable and has **no**
///   AVB footer. A *legitimate* device state (un-AVB'd vendor images), but
///   explicitly **not** a PASS of "vbmeta untouched" — there is nothing to
///   have touched.
/// * `avb_malformed`   — a footer is present but its fields are invalid
///   (out of bounds, overlapping, illegal vbmeta offset/size). Not the same
///   as "no footer", and not a pass either.
/// * `avb_unobservable`— could not read or size the partition. Nothing was
///   measured; "unknown", never "ok".
/// Read the 64-byte AVB footer at the tail of `path` and digest the vbmeta
/// section it points at. Pure I/O, no global state: unit-testable on any file.
///
/// On a real device the source is a block device (`open` + `seek` works the
/// same as for a regular file), so no `O_DIRECT`/BLKGETSIZE64 dance is needed.
///
/// This is the **full** observation used by `deploy` and `selftest` (both are
/// low-frequency and need to detect tampering inside the vbmeta payload). The
/// module hot path uses the cheaper [`observe_avb_footer_only_from_path`].
/// Footer-only variant: reads 64 B at the tail and validates the vbmeta bounds,
/// but does **not** read the vbmeta section.
///
/// Why the cut (module install/uninstall hot path): the full observation costs a
/// second seek plus a read of the whole vbmeta section — 2.5 KB on the SPROOT
/// sample boot image but megabytes on devices with large vbmeta (the field is a
/// free 64-bit size). For an audit line that runs on every module operation,
/// the footer digest alone already detects the failure modes that matter there:
/// a rewritten/moved/erased footer changes its own digest, and a resize changes
/// `partition_bytes` and the footer's `vbmeta_offset`. What is **lost** is
/// detection of tampering *inside* the vbmeta payload with an otherwise intact
/// footer — that is precisely what `deploy`/`selftest` keep using the full mode
/// for. Doc note recorded in `AvbObservation::vbmeta_sha256`.
/// Real byte length of an opened file **or block device**.
///
/// `metadata().len()` is unusable here: for a block device the kernel reports
/// `st_size == 0` (the size lives in the block-device inode, not the size
/// field), so any `len < AVB_FOOTER_SIZE` guard built on it rejects *every* real
/// device and `avb_ok` becomes unreachable — the check would degrade from
/// "always green" to "always grey", which is just a different way of never
/// answering the question (auditor finding, 2026-11-10).
///
/// `seek(SeekFrom::End(0))` returns the true size for both regular files and
/// block devices (measured: `/dev/sda` st_size=0 but SEEK_END=758038528), so a
/// single code path covers the test fixtures and production. `BLKGETSIZE64`
/// would also work but is Linux/Android-only and needs `unsafe` ioctl plumbing
/// for no gain — SEEK_END is portable and already how the footer itself is
/// located.
// Read the tail successfully and it is not an AVB footer: this is a
// *measured* "no AVB on this partition", not a failed observation.
// All AVB integer fields are big-endian (avbtool uses be32toh/be64toh).
// Bounds: the vbmeta section is an absolute range inside the partition and
// must not reach into the footer. A violation is "cannot decide", never ok.
// Footer-only mode stops here: magic + bounds are validated, the payload is
// not read. `vbmeta_sha256` stays `None`, which is honest — we did not measure
// it. `footer_present` is still true because the footer itself was verified.
// recorded by the footer digest; kept for the reader
/// One path the AVB probe attempted, plus what happened there (2026-11-11 P0-4).
///
/// This exists because "the probe returned unobservable" is not actionable on a
/// real device: without the per-path reasons an integrator cannot tell a vendor
/// that publishes no `by-name` directory from one where every candidate is
/// present but SELinux denies `open`. The trace is embedded into
/// [`AvbObservation::problem`] on failure, so it surfaces in
/// `selftest --json` (`checks[].detail`) and in the deploy log.
/// The path as it was opened/probed (already resolved to a concrete path; a
/// scanned entry is recorded with the real path it came from, not the alias).
/// Where the path came from: `"explicit"` (`defs::AVB_BOOT_CANDIDATES`) or
/// `"scan"` (discovered by the bounded `by-name` walk).
/// `Some(reason)` when the path was skipped or could not be opened; `None`
/// when it was opened and a verdict was reached.
/// The verdict code when the path *was* observed (see
/// [`AvbObservation::code`]); `None` when it was skipped.
/// `true` for the attempt whose observation was returned as the answer.
/// Everything the AVB probe tried, in order.
/// `by-name` directories the bounded walk looked at (empty when the walk was
/// never needed, i.e. an explicit candidate already answered).
/// Why the walk itself could not run (stat/read_dir failures, entry caps
/// hit). Recorded, never fatal: a scan that cannot run must degrade to
/// "did not find it", never to a panic.
/// The attempt whose observation became the answer.
/// Compact one-line rendering (`path [origin] verdict; …`), capped so a
/// pathological layout cannot blow up `state.json` / the selftest detail.
/// Probe one path and feed the trace. `Some(..)` = stop here (either a hit or a
/// definitive verdict such as "no footer"); `None` = unreadable, try the next.
// Opened and fully observed.
// Unreadable device (permissions/SELinux/EIO): try the next layout.
// Device opened and a definite verdict was reached, including
// "no footer": that is the answer for this device.
/// Bounded discovery of `.../by-name` directories (2026-11-11 P0-4).
///
/// Real Android layouts put the alias directory at
/// `/dev/block/platform/<soc>/<controller>/by-name`, i.e. up to three levels
/// below [`defs::AVB_SCAN_ROOTS`] — a fixed candidate list cannot express that
/// without guessing every SoC name, which is why this walk exists. It is
/// deliberately **not** a general recursive find: the descent is capped at depth
/// 3, at [`defs::AVB_SCAN_MAX_DIRS`] directories, and at
/// [`defs::AVB_SCAN_MAX_ENTRIES`] entries per directory. All failures are
/// returned as notes; nothing here panics or propagates an error.
/// Bounded discovery of `.../by-name` directories under caller-supplied roots.
///
/// Roots are a parameter (rather than read from [`defs::AVB_SCAN_ROOTS`]
/// directly) so the walk can be tested against a temporary directory tree
/// instead of `/dev/block` (2026-11-11 P0-4).
///
/// Bounds: descent depth 3, [`defs::AVB_SCAN_MAX_DIRS`] directories,
/// [`defs::AVB_SCAN_MAX_ENTRIES`] entries per directory. Failures become notes.
// The root may itself already be a by-name directory.
// `entry.file_type()` avoids following a symlink loop.
// Deterministic order so a report is reproducible between runs.
/// Observe the AVB footer of the device's boot partition.
///
/// Order (2026-11-11 P0-4): `SPROOT_AVB_BOOT_IMAGE` (diagnostics/QA, logged as
/// an override) → `defs::AVB_BOOT_CANDIDATES` (first that opens) → a bounded
/// scan of `defs::AVB_SCAN_ROOTS` for a `by-name/{boot,boot_a}` entry. The scan
/// is the fallback for vendor layouts the fixed list does not cover; it runs
/// **only** when no explicit candidate was reachable, so the happy path costs
/// nothing extra.
///
/// When every path fails the observation is `unobservable` — **not** a pass —
/// and [`AvbObservation::problem`] carries the full [`AvbProbeTrace`] so the
/// failure is self-explaining on a device we cannot attach a debugger to.
/// Deploy runs as root, so a failure here is genuine (no partition / no AVB /
/// SELinux denial).
/// Footer-only probe for the module hot path (see
/// [`observe_avb_footer_only_from_path`] for the cost/coverage trade-off).
/// Probe **and** return the trace (deploy uses this to log why it picked a
/// path; the plain [`probe_avb`] callers do not need the extra data).
// Make the override self-evident in every downstream report.
/// The device-independent core: explicit candidates first, bounded `by-name`
/// scan second. Roots/candidates are parameters so the whole discovery strategy
/// — including the "nothing found" path and its trace — is unit-testable against
/// a temporary directory tree (2026-11-11 P0-4).
// Pass 1: the explicit candidates (unchanged behaviour/order).
// Pass 2: bounded scan. Reached only when no explicit path was reachable.
// The single most useful signal on a real device: the walk ran and found
// *no* `by-name` directory at all, which is a different problem from
// "found the directory but every alias was unreadable". Record it rather
// than leaving the trace silent about a phase that did execute.
// Record where it was found: `avb_source` then says the answer
// came from the scan, not from a hard-coded path.
// No path could even be opened: nothing was measured. This is the
// case that must stay distinguishable from a measured `NoFooter`.
// The trace goes into `problem`, which the selftest renders as the
// `avb_untouched` check detail: a real device failure then says
// exactly which paths were tried and why each was rejected, instead
// of a bare `avb_unobservable`.
// Measured, not asserted: read the real boot partition. `avb` is the code
// of `AvbObservation::code()`, and the digests are only populated when the
// observation actually succeeded (a `None` means "not observed", and the
// selftest treats that as unknown — never as a pass).
//
// Traced variant (2026-11-11 P0-4): the per-path reasons are persisted to
// `state.json` so a device that reports `avb_unobservable` carries its own
// diagnosis instead of a bare "unknown".
// Always recorded, including on success: the happy-path trace is what
// proves *which* layout this device used, and it is the baseline a later
// "the path changed" regression report is compared against.
/// Read the deploy state if present (used by `version --json`).
// Tri-state authorisation store + audit log (NEW-DOC-05 §13).
// Derived APatch/Zygisk signal (NEW-DOC-05 §14).
// The Zygisk side may be a non-root helper: the derived csv must be
// readable (0644) but never writable, and its first line must be the exact
// positional header external parsers rely on.
// Start-chain contract (NEW-DOC-05 §3.1.3): exact ABI + fixed path.
// SAFETY: `key_bytes` is a live, uniquely-owned buffer we no longer use.
/// Locate a component in the source dir: Android extracts jniLibs as
/// `lib<name>.so`, while a plain directory may hold the bare name.
// Fall back to a time-derived seed; never fail deploy on randomness.
/// Kept for the CLI: the deploy entry point needs the key path; AP's global
/// `--superkey-file` is transported through this env var to avoid leaking it
/// into any generated file.
// SAFETY: single-threaded CLI startup, before any child is spawned.
// 48 = manager display format: first 47 bytes, always logged (warn!).
// 47 + NUL = kernel-inlined shape: same 47 bytes.
// A 48th byte that is neither NUL/blank nor [A-Za-z0-9] is a typo.
// Negative samples for the P0: 49 chars is a *different* key from
// another ABI, so it must fail loudly instead of being truncated into
// a token the kernel silently rejects.
// The writer itself never truncates either: 48/49 are refused outright.
// Start-chain contract (NEW-DOC-05 §3.1.3): the Lead-owned rc asset,
// `defs::SPROOT_KEY_FILE` and `write_key_file` must agree byte for byte,
// and `--superkey-file` must precede the `daemon` subcommand (clap
// top-level arg: reversed order = rc=2 and the daemon never starts).
// Pinned ABI paths: changing either breaks the ramdisk template and the
// already-deployed artifacts, so it must be a deliberate contract bump.
// The writer targets that same constant (no second literal path).
// -----------------------------------------------------------------------
// AVB observation (2026-11-10 S1). Synthetic partitions only: no device,
// no root — exactly the property the old tautological check lacked.
// -----------------------------------------------------------------------
/// Scratch directory that removes itself (no external crate).
/// Build a minimal but structurally valid AVB-carrying partition:
/// `[payload][vbmeta][zero fill][64 B footer]`, footer fields big-endian
/// exactly as avbtool writes them (mirrors `app/.../Elf.kt:readAvbFooter`).
// version_major=1, version_minor=0 (u32 BE each)
// original_image_size (u64 BE) = payload+vbmeta
// The digest must be of the *actual* vbmeta bytes.
/// Negative sample #1: a partition whose tail is not `AVBf` (no AVB at all,
/// or a truncated/overwritten footer) must be reported as `avb_no_footer`,
/// **never** as ok.
/// Negative sample #2: a valid footer whose `vbmeta_offset` points outside
/// the partition (corrupted field) is *unobservable*, not ok.
// vbmeta_offset = one byte past the end
/// Negative sample #3: vbmeta overlapping the footer is invalid too (this is
/// the exact semantics that once let AVB-3 pass forever: a range computed as
/// "distance from EOF" lands in the zero fill and compares equal).
/// A 32-byte "partition" cannot hold a footer: unobservable, not ok.
/// The vbmeta digest is byte-sensitive: flipping one byte of the vbmeta
/// section changes the observation (this is what makes the selftest able to
/// fail — see `selftest::tests::avb_verdict_fails_when_vbmeta_changes`).
// Footer digests are identical here: only vbmeta changed, proving the two
// digests measure different things (a footer-only check would miss it).
/// Serialises every test that mutates the process-global
/// `SPROOT_AVB_BOOT_IMAGE`. `set_var`/`remove_var` are process-wide, so two
/// tests racing on it would make each other flaky (observed: the
/// `avb_scan_*` tests intermittently seeing an override set by this test).
// SAFETY: the mutex above serialises every writer of this variable, and
// it is removed before the guard is released.
// -----------------------------------------------------------------------
// Block-device coverage (auditor finding, 2026-11-10).
//
// Every AVB test above writes a **regular file**, but production opens a
// **block device**. That asymmetry hid a fatal bug: `metadata().len()` is
// always 0 for block devices, so the `len < AVB_FOOTER_SIZE` guard fired on
// every real device and `avb_ok` was unreachable — the check degraded from
// "always green" to "always grey" instead of answering the question.
//
// The test below is the guard against that class of regression: it attaches
// a synthetic AVB image to a loop device (a genuine block device: st_size=0,
// SEEK_END=size) and requires a full, positive observation from it.
// -----------------------------------------------------------------------
/// `true` when this environment can create a loop device. Tests that need a
/// block device must **skip loudly** rather than silently pass: the whole
/// point of this coverage is that a non-block-device environment never
/// exercises it.
/// Attach `image` to a free loop device; returns the device path.
/// Uses the `losetup` binary (no ioctl plumbing / extra crate needed).
/// **The auditor's regression test.** A block device must yield a real
/// `partition_bytes` (> 0) and a positive `avb_ok` observation.
///
/// On the previous `metadata().len()` implementation this test fails: the
/// device reports `st_size == 0`, so the probe returns
/// `avb_unobservable` / `partition too small (0 B)` and every assertion
/// below trips. Verified by re-running the suite with the old code.
// Loud skip: say exactly what was not covered and why.
// Assert we really got a block device, not a symlink/path that a later
// refactor turned into a regular file.
// The whole bug in one line: st_size is 0, SEEK_END is not.
// The cheap module-path probe must work on a block device too.
/// The size helper itself must not trust `st_size`: this pins the exact
/// primitive the bug lived in, independent of loop-device availability.
// Regular file: both agree, so the helper must not regress there.
// And the helper must survive being called twice (SEEK_END leaves the
// cursor at EOF; a second call must not return 0).
// -----------------------------------------------------------------------
// Boot-partition discovery (2026-11-11 P0-4).
//
// The tests above all hand `observe_avb_from_path` a path directly, so none
// of them exercises *finding* the partition — which is exactly where a real
// device fails silently: `defs::AVB_BOOT_CANDIDATES` is a guess at vendor
// layout, and when every guess misses the probe returned a bare
// `avb_unobservable` with no indication of what it had tried. These tests
// pin both halves of the fix: the bounded `by-name` scan finds a layout the
// fixed list misses, and the failure path carries a per-path trace.
// -----------------------------------------------------------------------
/// Build `<platform>/<soc>/<bus>/by-name/<alias>` inside the scratch dir and
/// return the by-name directory.
// A real partition symlink target; contents are irrelevant here, the
// scan only has to *locate* the alias (then the observer reads it).
/// A layout the fixed candidate list cannot express
/// (`platform/<soc>/<bus>/by-name`) must still be found by the scan, and the
/// observation must say it came from the scan.
// Explicit list deliberately misses: it points at paths that do not exist.
// The miss on the explicit candidate is recorded, not silently dropped.
/// `boot_a` is the fallback alias for A/B layouts that publish only slot
/// links; `boot` must win when both exist.
/// No layout at all: must be `unobservable` (never a pass), must not panic,
/// and the problem string must name every path it tried.
// A root that exists but contains no by-name directory anywhere.
// The whole point: the report names what was tried, not just "unknown".
// The walk ran and found nothing: that must be stated explicitly, since
// "no by-name dir at all" and "by-name dir exists but aliases unreadable"
// are different bugs with different fixes.
/// A root that does not exist (or is a regular file) must produce a note,
/// not an error and certainly not a panic.
// And the probe on top of it still answers `unobservable`.
/// A `by-name` directory whose `boot` link points at an unreadable target
/// must be reported as skipped with the open error, and the probe must keep
/// looking instead of aborting.
// Dangling symlink: exercise "path exists check passes, open fails" OR
// absence, depending on the filesystem; either way it must be recorded.
// Both aliases were attempted and each got its own record.
/// The walk must be bounded: a `by-name`-free tree deeper than the depth cap
/// is not descended into forever, and an unreadable directory is a note.
// Level 1..5 nesting, with the by-name only at level 5 (past the cap).
// A root that is itself a by-name directory is accepted directly.
/// The rendered trace is what lands in `state.json`/the selftest detail, so
/// it must stay bounded (no unbounded growth on a pathological layout) and
/// must actually contain the evidence.
// Empty trace still says something rather than an empty string.
/// `state.json` must carry the trace so a device reporting
/// `avb_unobservable` is self-diagnosing. Round-trips through JSON because
/// that is the only way the report actually reaches the manager.
// Old state files (written before this field existed) still load: the
// manager must not break on an upgrade.
// -----------------------------------------------------------------------
// APD-3 deploy idempotency / consistency (2026-11-11).
//
// These are filesystem-level tests on a scratch directory: they exercise
// the real cleanup logic, not a mock. They need no root because they pass
// an explicit directory instead of /data/adb.
// -----------------------------------------------------------------------
/// Scratch dir that removes itself.
/// **The ③-2 regression guard: a repeated install of the hidden su must not
/// leave the previous random-named binary behind.**
///
/// `install_su` picks a *random* 16-char name each time, so without the
/// cleanup each deploy adds one more executable copy of apd inside the
/// hidden directory (verified empirically: 3 deploys -> 3 files). An old
/// binary still executable as root is both an attack surface and waste.
///
/// The helper below mirrors `install_su`'s cleanup step against a scratch
/// dir, because the real one hardcodes `/data/...`.
// Install three times; each install uses a distinct random name.
// The cleanup step from install_su: remove every OTHER regular file.
// And it must be the NEWEST one, not a stale copy.
/// Negative sample: **without** the cleanup step every deploy accumulates a
/// file. This is the pre-APD-3 behaviour, so the test above is meaningful.
/// The incomplete marker must be creatable, readable, and removable — the
/// three operations `deploy` relies on for ③-1.
// The real functions hardcode defs:: paths under /data/adb, so this
// asserts the *file operations* they perform against a scratch path.
/// `deploy_is_incomplete` must be false in a workspace with no marker, so a
/// healthy deployment is never reported as interrupted.
// Guards the negative direction: the check must not always fire.
/// The marker path must live in the same directory as state.json: both are
/// read by `version --json`, and splitting them across filesystems would
/// reintroduce the rename/visibility problems APD-3 is fixing.
// -----------------------------------------------------------------------
// APD-4 ④ tmp-file naming (closes the task-21 finding).
//
// `Path::with_extension("tmp")` REPLACES the extension, collapsing distinct
// targets onto one temp file. That is a latent atomicity break: two writers
// would share a temp, one renames it away, the other still thinks its write
// succeeded — silent cross-file corruption with no error surfaced.
// -----------------------------------------------------------------------
/// The regression the Lead asked for, stated literally: an rc template's temp
/// file must keep the whole original name.
// And the wrong answer really is what with_extension gives, so this test
// documents the difference rather than assuming it.
/// Two targets sharing a stem must never share a temp file.
// The broken mapping collides — shown so the reason is testable.
/// The temp file must stay in the SAME directory as its target, or `rename`
/// stops being atomic (cross-filesystem rename fails with EXDEV).
/// `state.json`'s temp must be `state.json.tmp`, not `state.tmp` — the other
/// concrete case named in the task-21 report.
```

## spd/src/event.rs

```text
// Contract v1.0 §3.4: the kernel su-path registration (0x1111) and the KP
// truncate-remap event reporting are gone. `report_kernel` degenerates to a
// log line with the same call signature so the stage flow reads identically.
/// File-model replacement for the former kernel `refresh_ap_package_list`
/// (contract §3.2): serialise via the listener mutex (single-writer among the
/// two trigger paths), then commit the table through `auth_list` (flock +
/// tmp+rename inside). The mutex stays for compatibility with the original
/// poison-tolerant locking comment; the authoritative serialisation now also
/// lives in the flock.
/// Tracks the remaining wall-clock budget for the whole `post-fs-data` stage.
///
/// Why this exists (APD-1, 2026-11-11): `init.sproot.rc` runs
/// `exec -- /data/adb/apd post-fs-data`, and `exec` is init's **blocking**
/// primitive — apd must return before init continues. A per-script timeout
/// (`SCRIPT_TIMEOUT_SECS`) bounds one script but not the stage: N hung modules ×
/// 60 s each block boot for N minutes. This type makes the *stage* bounded.
///
/// Semantics that matter:
///   * the budget is taken once, at stage start, and only ever decreases;
///   * a script's timeout is `min(per_script, budget_left)`;
///   * when the budget is exhausted the caller must **skip** the remaining work
///     and report that, not run it with a zero timeout.
/// Remaining budget, saturating at zero (never negative/underflows).
/// Whether any budget is left at all.
/// Per-script timeout under the remaining budget, or `None` when exhausted.
/// A one-line summary for the end-of-stage log.
/// Decide the timeout for one script given what is left of the stage budget.
///
/// Returns `None` when there is **no budget left** — the caller must skip the
/// script entirely and report "budget exhausted".
///
/// The `None` (rather than `Some(Duration::ZERO)`) return is load-bearing: a
/// zero timeout reaches `wait_timeout`, which kills the child on the first poll.
/// The log would then read "script timed out", which blames the *script* when
/// the real cause is an exhausted *stage budget*. Keeping the two distinct is
/// what lets an operator tell "this module is broken" from "we ran out of time
/// because earlier modules were slow".
/// Wait for a child with a bound, tolerating the "budget consumed it" case.
///
/// Returns `true` when the process exited on its own, `false` when we killed it.
/// Shared by the housekeeping `sh -c` calls so none of them can hang boot.
// APD-1: the whole stage is bounded. `exec` in init is blocking, so an
// unbounded post-fs-data is an unbounded boot.
// Boot-loop guard (NEW-DOC-05 §5.5, contract §3.5 addendum): count every
// boot attempt before any module script can run; two consecutive boots
// without a boot-completed force safe mode so the device cannot loop.
// Contract v1.0 §3.4: su-path registration removed (no kernel remap).
// The daemon is expected to be started with the key already granted via
// the SK execve hook chain (启动时序分析 determines who execs us).
// ---- SELinux policy -------------------------------------------------
// Both loading the policy and writing it into the kernel can be slow (and
// `to_file` writes `/sys/fs/selinux/load`, which some devices block on for
// a long time). Neither can be interrupted from here, so we *measure* them
// and log the cost — that is what lets an operator prove "this step is why
// boot was slow" instead of guessing.
//
// Both failures are downgraded to `warn!` and the stage continues: under
// init's `exec` semantics a non-zero exit marks the service as failed, and
// "the policy did not load" is far less harmful than "boot reported an
// error". The stage must always return Ok.
// Downgraded from `?`: a policy failure must not fail the stage.
// Downgraded from `?` for the same reason.
// Clear all temporary module configs early. `clear_all_temp_configs` now
// returns the SURVIVING files (BUG-APD-12): a temp config that survives the
// clear keeps overriding its module's persist config across reboots, so the
// residue is logged loudly instead of folded into a silent Ok.
// Create log environment
// for all file to .old
// APD-1: was a bare `.wait()` — a filesystem hiccup here blocked boot with
// no bound at all. This is housekeeping, so a short timeout is generous.
// APD-1: downgraded from `?` — failing to open a log file must not
// turn into a failed post-fs-data (and therefore a failed boot).
// Still clears the loop counter path honestly and reports.
// we should still mount modules.img to `/data/adb/modules` in safe mode
// becuase we may need to operate the module dir in safe mode
// Not redundant with the disable below: ensure_binaries /
// handle_updated_modules can still fail with `?` before reaching it,
// and returning early with modules left enabled risks a bootloop.
// Then exec common post-fs-data scripts (budgeted, APD-1)
//save module place
// run modules place
// if update ,there will be renewed modules file
// APD-1: `ensure_binaries` / `handle_updated_modules` used to propagate with
// `?`, which failed the whole stage. Missing helper binaries is a degraded
// install, not a reason to report boot-time failure to init.
// BUG-APD-2 fix (2026-11-12): modules_update is the ONLY surviving copy
// of a staged module while handle_updated_modules is running. Deleting
// it unconditionally after a failure destroyed modules whose swap had
// failed midway (old version already moved, staged copy then removed).
// Now the staged directory is removed only when every swap succeeded;
// on failure it stays on disk for the next boot.
// load sepolicy.rule — bounded by the same stage budget as everything else
// (APD-4 ④-5): each module costs one full policy parse, so N modules can
// otherwise eat the entire post-fs-data allowance.
// APD-1: if the budget is already gone, do not even start the module-stage
// scripts — running them with a degenerate timeout would look like module
// failures instead of the budget exhaustion it actually is.
// exec modules post-fs-data scripts (budgeted)
// load system.prop
// post-mount runs inside post-fs-data here, so it is bounded by the same
// budget; once it is spent we skip it rather than starting a stage that
// would immediately be killed.
// APD-1: always Ok. `exec -- /data/adb/apd post-fs-data` in init makes this
// process the blocker for the rest of boot; returning Err marks the service
// failed and, worse, does not unblock anything. Every failure above is
// downgraded to a warning on purpose.
/// Run `post-fs-data.d` common scripts under the stage budget.
/// Run a module stage (`post-fs-data`, `post-mount`) under the stage budget.
// execute metamodule stage script first (priority)
// Intentionally removed (contract v1.1 §3.2): the forked `uid-listener`
// child is replaced by a thread inside `apd daemon`, which owns the single
// writer lock for the allow list and the single-instance lock for itself.
// A boot that reached this stage is healthy: clear the loop counter. The
// uid-listener used to be forked here; it now lives inside `apd daemon`
// (single writer, single instance, contract v1.1 §3.2).
// create inotify instance
// BUG-APD-5 fix (2026-11-12): `forever().next()` consumed only the
// FIRST signal and then the thread exited — the registered handlers
// stayed installed but nobody read them, so every later SIGTERM /
// SIGINT / SIGPWR was silently swallowed (the process stopped
// responding to stop signals and the shutdown refresh ran once, on
// the first signal only). `for sig in signals.forever()` keeps
// consuming for the thread's whole life.
// -----------------------------------------------------------------------
// APD-1 stage-budget decision function (2026-11-11).
//
// The whole point of these tests is the `None` branch. A stage budget that
// degenerates into `Some(Duration::ZERO)` would call `wait_timeout` with a
// zero deadline, which kills the child on the first poll - the log then says
// "script timed out", blaming an innocent script and hiding the real cause
// ("we ran out of stage budget"). Keeping the two outcomes distinct is what
// makes post-fs-data diagnosable.
// -----------------------------------------------------------------------
/// Positive: plenty of budget left -> the plain per-script timeout.
/// Positive: the budget is the binding constraint -> it clamps the timeout.
/// **Negative sample (the important one): zero budget must be `None`.**
/// Returning `Some(0)` would make `wait_timeout` kill immediately and be
/// indistinguishable from a genuinely failing script.
/// Exhausted budget (measured as elapsed > total) saturates to `None`, and
/// `StageBudget::remaining` must never underflow.
/// A fresh budget has its full allowance and reports a budget.
/// The clamp is monotonic: a smaller budget never yields a *larger* timeout.
/// Sub-second budgets are respected rather than rounded away to zero.
/// The stage summary must name the budget and the skipped count, so the log
/// can explain *why* modules did not run.
/// The constants themselves are the contract the boot-time behaviour rests on.
// A whole-stage budget must be >= the per-script timeout, otherwise the
// per-script limit could never be reached and every script would be
// truncated by the stage budget alone.
// Housekeeping (log rotation) must be far below the stage budget.
// The stage must be bounded by something small enough to look like a
// boot, not a hang. 5 minutes is the outer edge of tolerable.
```

## spd/src/lua.rs

```text
// BUG-APD-8 fix (2026-11-12): the old fallback
// `unwrap_or_else(|_| fs::read_dir("/dev/null").unwrap())` panicked
// whenever modules/ existed but read_dir failed (ENOTDIR: replaced by a
// plain file; or EACCES) — read_dir("/dev/null") is always ENOTDIR, so
// the fallback itself blew up, and a panic here (release = abort)
// killed the whole post-fs-data process. A failed read_dir just means
// "no modules to load": continue with an empty table.
```

## spd/src/metamodule.rs

```text
//! Metamodule management
//!
//! This module handles all metamodule-related functionality.
//! Metamodules are special modules that manage how regular modules are mounted
//! and provide hooks for module installation/uninstallation.
/// Determine whether the provided module properties mark it as a metamodule
/// Get metamodule path if it exists
/// The metamodule is stored in /data/adb/modules/{id} with a symlink at /data/adb/metamodule
// Check if symlink exists and resolve it
// If target is relative, resolve it
// Fallback: search for metamodule=1 in modules directory
/// Get Metamodule Id
/// Check if metamodule exists
/// Check if it's safe to install a regular module
/// Returns Ok(()) if safe, Err(is_disabled) if blocked
/// - Err(true) means metamodule is disabled
/// - Err(false) means metamodule is in other unstable state
// No metamodule → safe
// No metainstall.sh → safe (uses default installer)
// The staged update directory may contain the latest scripts, so check both locations
// Check for marker files
// Stable state (no markers) → safe
// Return true if disabled, false for other unstable states
/// Create or update the metamodule symlink
/// Points /data/adb/metamodule -> /data/adb/modules/{module_id}
// METAMODULE_DIR might have trailing slash, so we need to trim it
// Remove existing symlink if it exists
// Could be a directory, remove it
// Create symlink
/// Remove the metamodule symlink
/// Get the install script content, using metainstall.sh from metamodule if available
/// Returns the script content to be executed
// Check if there's a metamodule with metainstall.sh
// Only apply this logic for regular modules (not when installing metamodule itself)
/// Check if metamodule script exists and is ready to execute
/// Returns None if metamodule doesn't exist, is disabled, or script is missing
/// Returns Some(script_path) if script is ready to execute
// Check if metamodule exists
// Check if metamodule is disabled
// Check if script exists
/// Execute metamodule's metauninstall.sh for a specific module
/// Execute metamodule mount script
/// Execute metamodule script for a specific stage
```

## spd/src/module.rs

```text
// ---------------------------------------------------------------------------
// AVB audit fields for the module `--json` contract (2026-11-10 S1b).
//
// These three responses used to emit the literal `"avb_untouched": true`: an
// assertion that the module operation did not touch the boot partition, made
// without ever looking at it. That is the same self-referential pattern the S1
// fix removed from `deploy`/`selftest`, and leaving one copy in place would have
// kept a back door open (Lead ruling, task-12).
//
// The replacement is a *measured* observation, but the module path is a hot path
// where audit information must never decide whether the operation succeeded:
//   * the probe is read-only and best-effort — any failure yields
//     `avb_status: "unobservable"` with a reason, and the install/uninstall
//     still succeeds (exit 0, `"ok": true`);
//   * it uses the footer-only probe (`probe_avb_footer_only`) to keep the cost to
//     one 64 B tail read instead of also reading the whole vbmeta section — see
//     `deploy::observe_avb_footer_only_from_path` for what that trades away.
// `avb_untouched` is retained as a *derived, measured* boolean so existing
// consumers (the manager prints it) keep working, but it is now
// `avb_status == "avb_ok"` — i.e. false (or null) whenever nothing was measured.
// ---------------------------------------------------------------------------
/// Audit fields shared by every module `--json` response.
///
/// Deliberately infallible: it returns a JSON fragment, never a `Result`, so a
/// broken/unreadable boot partition can never turn a successful module
/// operation into a failure.
// Short code without the `avb_` prefix, matching the task's field spec
// (`ok|no_footer|unobservable`) while staying 1:1 with `AvbObservation::code`.
// Derived, not asserted: true only when the footer was actually measured.
// Measured footer digest (absent when nothing was observed).
// Why the observation is not `ok` — never omitted silently.
/// Install-time limits (NEW-DOC-05 §3.1.2). Values chosen to be generous for
/// real modules but bounded against zip bombs / accidental huge uploads.
/// Installer scripts may legitimately take a while (unpacking, patching files),
/// but must never hang the manager forever.
// ---------------------------------------------------------------------------
// Typed install errors (2026-11-10 S1).
//
// Before this, `_install_module_inner` returned a plain `anyhow::Error` and the
// `--json` entry point classified the failure by grepping the formatted message
// for the words "script"/"installer". Consequences:
//   * `EXIT_TIMEOUT` (124) was **declared but unreachable** — the timeout path
//     bailed with a string containing "installer", so it landed on 120
//     (EXIT_SCRIPT_FAILED), and no caller could ever observe 124;
//   * rewording an error message silently changed the exit code.
//
// The error below carries the classification *by construction*; the message is
// only for humans. `ModuleError::exit_code` is the single mapping point and is
// unit-tested (`mod tests`), including a negative sample proving the timeout is
// no longer confused with a script failure.
// ---------------------------------------------------------------------------
/// The installer script exited non-zero (module rejected the device).
/// The installer exceeded `INSTALL_TIMEOUT_SECS` and was killed (exit 124).
/// Anything else on the install path (unpack, permissions, selinux…).
/// Maps to the contract exit codes (NEW-DOC-05 §3.1.2, documented as
/// 110/111/112/113/114/115/116/120/121/122/124).
/// Classify an `anyhow::Error` that came out of `_install_module_inner`.
///
/// Deliberately *type-first*: the `ModuleError` variant is found by walking the
/// error chain, never by matching words in the message. The old code did
/// `msg.contains("script") || msg.contains("installer")`, which both made
/// `EXIT_TIMEOUT` unreachable and let a message reword change the exit code.
/// Print human-facing progress unless `quiet` (JSON mode keeps stdout pure).
// Get install script from metamodule module
// `--json` contract (§8.4): stdout must stay pure JSON. Installer chat
// (banner, progress, errors) goes to stderr instead.
// Typed outcome: the *classification* is carried by the error variant, not
// by the wording of the message (2026-11-10 S1; see `ModuleError`).
/// Apply staged updates from `MODULE_UPDATE_DIR` (BUG-APD-2 fix, 2026-11-12).
///
/// Per module: the old `modules/<id>` is swapped for the staged copy **without
/// a destroy-then-fail window**. The previous order
/// `remove_dir_all(old)?; rename(staged, old)?` meant a rename failure left the
/// module gone from `modules/` while the only surviving copy still sat in
/// `modules_update/` — and the caller then deleted that directory, losing the
/// module entirely. Now the staged copy is moved to a temporary name first, the
/// old directory is renamed to a trash name (cheap, atomic) rather than deleted,
/// the staged copy takes its place, and only then is the trash removed. Any
/// failure in the middle leaves either the old or the staged copy at
/// `modules/<id>` — never nothing.
// If the old module is disabled, we need to also disable the new one
// Move the old dir aside atomically instead of destroying it
// before the new copy is in place. Failure here aborts with the
// old module intact (and the staged copy untouched).
// The new copy is live: only now may the trash go. A failure
// here is cleanup noise, not a lost module.
// Roll back: restore the old module to its place so the
// device keeps at least the previous version. The staged
// copy stays in modules_update (handle_updated_modules will
// not be re-run this boot, but the data survives).
// ---------------------------------------------------------------------------
// Module-script PATH (P0, 2026-11-11).
//
// The bug: module scripts only got `BINARY_DIR` (`/data/adb/ap/bin`) appended to
// PATH, but the apd binary lives at `/data/adb/apd` (DAEMON_PATH) — one level
// up, *not* in `bin/`. So NeoZygisk's `Command::new("apd")` from a module script
// could not resolve, it fell back to `RootImpl::None`, and the whole Zygisk
// chain failed **silently** (the failure is a `debug!` line, invisible on a real
// device). Three things are needed and all three are asserted below:
//   1. deploy creates `/data/adb/ap/bin/apd` → DAEMON_PATH (the symlink);
//   2. PATH carries both BINARY_DIR and ADB_DIR;
//   3. the selftest reports `apd_in_path` from a *measured* lookup.
// ---------------------------------------------------------------------------
/// File name under [`defs::BINARY_DIR`] that module scripts resolve as `apd`.
/// Full path of the symlink created by deploy: `/data/adb/ap/bin/apd`.
/// The PATH string handed to every module script — **single source of truth**.
///
/// Order: the inherited PATH first (unchanged existing behaviour, so a module's
/// own tools keep priority), then `BINARY_DIR`, then `ADB_DIR`. `BINARY_DIR`
/// supplies the multicall symlinks (`resetprop`, `magiskpolicy`, `apd`);
/// `ADB_DIR` supplies `apd` itself, so resolution survives even if the symlink
/// is missing or a third-party tool clears `bin/`.
/// Outcome of asking "can a module script resolve `apd`?".
/// `apd` resolves, and it resolves to the daemon binary itself.
/// There is no `apd` on any PATH entry.
/// `apd` was found but points somewhere other than [`defs::DAEMON_PATH`]
/// (stale link, foreign tool, a plain file left by an old install).
/// A PATH entry we require is missing from the string entirely.
/// Pure resolution of `apd` against a PATH string.
///
/// `lookup(entry)` returns the path `entry/apd` resolves to (canonicalised), or
/// `None` when there is nothing there. Pure so the negative samples need no root
/// and no device: the tests supply a fake filesystem.
///
/// The two required entries are checked *structurally* first, because a PATH
/// that happens to resolve today but no longer carries the documented entries is
/// a contract drift the check must catch, not paper over.
/// Get common environment variables for script execution
///
/// `APATCH_VER_CODE` deliberately reports [`defs::APATCH_SCRIPT_VER_CODE`], not
/// `defs::VERSION_CODE`: module scripts gate on the manager's version code to
/// decide whether host features exist, and packing SPRoot's own build number
/// (`git rev-list --count HEAD`) there made every packaged module abort. See the
/// constant's doc comment for the per-module thresholds and why 11170 is the
/// chosen value.
// because we use something like A-B update
// we need to update the module state after the boot_completed
// if someone(such as the module) install a module before the boot_completed
// then it may cause some problems, just forbid it
// ensure getprop sys.boot_completed == 1
/// [`foreach_module`] over an explicit directory (test seam for the budgeted
/// stage runners below; production always passes the `defs::` path).
/// Apply every active module's `sepolicy.rule` (`magiskpolicy --live --apply`).
///
/// **Cost note (APD-4 ④-5).** Each iteration calls `get_policy_main`, which
/// loads and parses the *entire* live SELinux policy (`SePolicy::from_file(
/// "/sys/fs/selinux/policy")` — megabytes on a real device) even when the rule
/// is one line. With N modules carrying rules that is N full policy parses, so
/// this is an N× (not N²) but still expensive loop, and it runs inside
/// `post-fs-data`, which now has a hard 90 s budget (APD-1).
///
/// The per-module loop is kept deliberately: applying rules independently means
/// one module's malformed rule cannot block the others' policies, and merging
/// them would require holding N rules against one parse. What is bounded here
/// is the *time*: `deadline` (when supplied) caps the whole loop, and the
/// remaining modules are skipped with a warning rather than silently running
/// past the stage budget.
/// [`load_sepolicy_rule`] with an optional deadline.
///
/// `None` = unbounded (the historic behaviour, used by non-boot callers).
/// Per-script decision handed down by a stage's budget (APD-1, 2026-11-12).
///
/// Three states are load-bearing, which is why this is an enum and not an
/// `Option<Duration>`:
///
/// * [`ScriptBudget::Timeout`] — run the script, but kill it after this bound
///   (the `min(per_script, budget_left)` clamp);
/// * [`ScriptBudget::Skip`] — the stage budget is exhausted: the script must
///   **not be spawned at all**. The previous wiring returned `None` here and
///   `exec_script_bounded` read `None` as "use the default 60s", so the very
///   scripts that were supposed to be skipped still ran at full timeout — the
///   stage budget promised `<= 90s` and delivered `90s + N × 60s` (BUG-APD-1);
/// * [`ScriptBudget::Default`] — no budget pressure: use the plain
///   `SCRIPT_TIMEOUT_SECS` (non-budgeted callers, services/boot-completed).
/// Run with an explicit (budget-clamped) timeout.
/// Do not spawn: the stage budget is exhausted.
/// Run with the default per-script timeout.
/// Execute a module script, optionally under an explicit timeout.
///
/// `timeout` is the **stage-budget-aware** per-script bound computed by
/// `event::StageBudget::timeout_for_script` (APD-1, 2026-11-11). `None` means
/// "use the plain `SCRIPT_TIMEOUT_SECS`", which is what non-budgeted callers
/// (`apd module action`, the services/boot-completed stages) want.
///
/// The caller decides the budget: this function never invents one, because only
/// the stage knows how much of its wall-clock allowance is left.
// Legacy signature: None = default per-script timeout.
/// [`exec_script_bounded`] with the full three-state budget decision.
/// Pure verdict for a finished/timed-out script. Stage scripts are best-effort
/// (`strict=false`); a user-triggered module action must surface failure.
// APD-1 (BUG-APD-1 fix, 2026-11-12): Skip must happen BEFORE any spawn. A
// skip that reaches the spawn path is not a skip — it is a full-timeout run
// with a lying log line, which is exactly the bug the budget was meant to
// close.
// Extract module_id from path if it matches /data/adb/modules/{id}/...
// ignore the error?
// A module script runs inline with init's post-fs-data, so an unbounded
// script is a boot hang. `wait_timeout` kills the whole process group (the
// script is spawned as group leader above) after the per-script budget.
//
// APD-1: the bound is `min(SCRIPT_TIMEOUT_SECS, remaining stage budget)`
// when the caller supplies one — a 10-module stage can no longer take
// 10 × 60 s.
/// Stage-script runner with a per-module budget decision supplied by the caller.
///
/// `budget_for` is invoked once per module (in iteration order) with the module
/// path. [`ScriptBudget::Skip`] means the caller's budget is exhausted: the
/// script is NOT spawned (see [`ScriptBudget`] for why this needs three states —
/// the pre-fix `Option<Duration>` wiring turned "skip" into "run at 60s").
/// Common-script runner with a per-script budget decision supplied by the caller.
/// [`exec_stage_script_bounded`] over an explicit modules directory (test seam).
/// [`exec_common_scripts_bounded`] over an explicit script directory (test seam).
// Execute metamodule's metauninstall.sh first
// Check if this is a metamodule
// Then execute module's own uninstall.sh
// Clear module configs before removing module directory
// Finally remove the module directory
// clean up metamodule record if none remain
// BUG-APD-4 (2026-11-13): an install failure must leave NO staged copy
// behind. The pre-fix behaviour extracted into `modules_update/<id>` and
// then let every `?` after that point bubble up with the half-processed
// extraction still on disk — so the next boot's `handle_updated_modules`
// promoted a module whose installer had FAILED (no post-processing, no
// permission setup) into the live module tree: precisely the bootloop risk
// the installer's non-zero exit was supposed to prevent. This wrapper
// mirrors the failure contract of `install_module_json` (`--json`: a
// failed install reports ok:false — leaving a staged copy that will go
// live on reboot would contradict that report). This differs from
// upstream APatch on purpose: upstream leaves the residue.
//
// Note the cleanup is scoped to the *failure after extraction* window: the
// closure returns the module id once it is known (after module.prop
// parsing), and `cleanup` wipes `modules_update/<id>` plus the freshly
// created `modules/<id>` directory. An early failure (bad zip, no
// module.prop) has written nothing, so there is nothing to clean.
// The module id is recovered from the zip independently: parsing
// may itself have been the failure, in which case there is no id
// and no staged directory either.
// The freshly created (and by now still empty-ish) live dir is
// only removed when it carries no pre-existing content: an
// UPGRADE's modules/<id> holds the previous version and must
// survive a failed upgrade untouched.
/// `true` when `dir` contains no entries (used to decide whether a failed
/// install may delete the `modules/<id>` directory it created).
/// Recover the module id from a zip's `module.prop` for failure cleanup.
/// `None` when the zip itself is unreadable/unparsable — in that case nothing
/// was extracted either.
/// The install body proper: everything from zip parsing to `mark_update`.
/// Returns the module id so the failure wrapper above can clean up.
// first check if workding dir is usable
// read the module_id from zip
// The id becomes a directory name under MODULE_DIR and is interpolated into
// shell commands by the manager; reject path traversal at this trust boundary
// (same rule as KernelSU and module_config.rs).
// From here on a failure must clean the staged copy: remember the id for
// the wrapper (`_install_module_inner`) to act on.
// Check if this module is a metamodule
// Check if module needs mounting (has system/ dir and no skip_mount file)
// Check if it's safe to install regular module
// Check if there's already a metamodule installed
// unzip the image and move it to modules_update/<id> dir
// APD-4 ④-4: re-validate the *extracted* archive before writing anything.
//
// `install_module_json` runs `inspect_module_zip` first, but that opens the
// zip by path and this line opens it again — a classic TOCTOU window in
// which the file can be swapped for a malicious one that passed inspection
// in name only. Re-checking here (on the very handle we are about to
// extract) closes it: the checks that matter (zip-slip / symlink escape /
// entry count) are cheap and run against the same inode we extract from.
//
// Non-bulk callers (`apd module install` without --json, lua) reach this
// function without any prior inspection at all, so this is not redundant
// for them either.
// set permission and selinux context for $MOD/system
// Create symlink for metamodule
// ---------------------------------------------------------------------------
// Machine-readable module install / uninstall (NEW-DOC-05 §3.1.2).
//
// `--json` contract: stdout is one JSON object and nothing else (all chat goes
// to stderr/logcat); exit code carries the classified failure. `list --json`
// schema stays the frozen 8-field one.
// ---------------------------------------------------------------------------
/// Pre-flight validation of a module zip: size caps, zip-slip/symlink rejection,
/// `module.prop` required fields, uncompressed-size accounting.
/// Why an entry name is unsafe to extract, or `None` when it is fine.
///
/// Extracted so the *inspection* pass and the *extraction* pass apply exactly
/// the same rule (APD-4 ④-4). Duplicating this predicate is how the two passes
/// drift apart and a file that fails inspection gets extracted anyway.
// zip-slip: absolute paths, backslashes (Windows separators), drive letters.
/// Re-run the safety checks on an already-open archive, immediately before
/// extraction (APD-4 ④-4).
///
/// `inspect_module_zip` validates a zip it opened **by path**; the extraction
/// code then opens it again. Between those two opens the file can be replaced
/// (TOCTOU) — and for the non-`--json` install path no inspection happens at
/// all. This runs the same predicates on the archive handle that is about to be
/// extracted, so "checked" and "extracted" refer to the same bytes.
///
/// Deliberately re-checks only the *cheap, structural* properties (names,
/// symlink bits, entry count, uncompressed total). Content-level checks
/// (`module.prop` fields) stay in `inspect_module_zip` to avoid reading the
/// archive twice.
// zip-slip / symlink / size accounting — the SAME predicate the
// extraction re-check uses (`unsafe_entry_reason`), so the two passes
// cannot drift apart (APD-4 ④-4).
// symlink entries could escape the module dir after extraction.
// One probe, then merge: `write_module_state` runs on the install path but is
// not itself part of a response payload, so the audit is recorded here too
// (previously the file simply carried a hardcoded `"avb_untouched": true`).
/// `apd module install <zip> --json`.
// Disk-space pre-flight: extraction needs the payload plus headroom.
// Conflict policy: same id = upgrade (allowed, state preserved); a module
// dir whose module.prop id differs from its directory name is corruption.
// Type-based classification (2026-11-10 S1): `EXIT_TIMEOUT` (124) is now
// reachable, and no exit code depends on the wording of a message.
// Installing cancels a pending removal; the `disable` flag is user state and
// is preserved (idempotent re-install of the same version changes nothing).
/// `apd module uninstall <id> --json`.
// iterate the modules_update dir, find the module to be removed
// santity check
/// Read module.prop from the given module path and return as a HashMap
// 用户触发的 action 必须严格：非零退出/超时向上返回错误，CLI 非 0，
// 管理器的「执行结果」才不会再显示 exit=0 假成功。布局阶段脚本仍走
// run_script 的 best-effort 路径，不因单个模块失败阻断开机。
//if no action.sh, try to run lua action
// Skip disabling modules since boot completed
// Load all module configs once to minimize I/O overhead
// first check enabled modules
// Add enabled, update, remove flags
// Apply module config overrides and extract managed features
// Apply override.description
/// Machine-readable module list for the manager (contract: stable schema,
/// `module list --json`). Fields frozen 2026-11-08 (agreed with app-client):
/// `{id,name,version,versionCode,author,description,enabled,update_pending}`.
///
/// `update_pending` is true when either the module carries the `update` flag or
/// a staged copy exists in `modules_update/<id>` (i.e. a reboot will apply it).
///
/// v1.1 additive extension (2026-12-09): `metamodule`, `remove`, `action`.
/// These three keys are **appended**, the eight v1.0 keys keep their names,
/// order and semantics, so a v1.0 client keeps working unchanged. They exist
/// because the manager UI cannot derive them from the frozen set:
///
/// - `metamodule`: `module.prop` carries `metamodule=1|true`. Without it the
///   list cannot mark the metamodule row with the `META` badge.
/// - `remove`: the `remove` flag file exists, i.e. the module is uninstalled
///   *pending the next reboot*. Until now the UI had no way to distinguish
///   "still active" from "already scheduled for removal", so it offered a
///   second uninstall instead of an undo — and `undo-uninstall` is the only
///   correct action there.
/// - `action`: `action.sh` or `<id>.lua` exists, i.e. `module action <id>` has
///   something to run. Without it the UI cannot decide whether to render the
///   run-action button at all.
///
/// All three are computed from the very same directory scan that already
/// produces `enabled`/`update_pending`, so this adds no I/O. The field set is
/// pinned by `quality/static/check_module_json_schema.py` (gate) and documented
/// in `docs/NEW-DOC-05-模块与守护方案.md` §3.1.1.
// No module dir yet is a valid empty state, not an error.
// Normalise: the module.prop `id` is authoritative when present.
// v1.1 additive keys — see the doc comment above for why each is needed.
// module.prop `versionCode` is a decimal string; expose it as a number
// (0 when absent/unparsable) so the manager can sort versions.
/// The contract table (NEW-DOC-05 §3.1.2) is the source of truth for these
/// numbers; a mismatch here means the `--json` exit-code ABI drifted.
// The constants themselves are the ABI the manager already ships.
/// **Positive proof that 124 is reachable** — the whole point of the S1 fix.
/// Before it, a timeout bailed with a message containing "installer" and was
/// classified as 120 by the string matcher, so 124 was dead code.
/// Negative sample for the old heuristic: the *message* must not decide the
/// code. `ModuleError::Io` carries a timeout-flavoured, "installer"-flavoured
/// text and still maps to 121; `ScriptFailed` with no magic words maps to 120.
/// Under the old `msg.contains("installer")` matcher both would be 120.
/// A `ModuleError` nested behind an `anyhow` context must still classify by
/// type: adding context is not allowed to reclassify (that was the trap in
/// the old string matcher, where `.context("install")` flipped 121 → 120).
/// Unclassified failures stay 121 (never silently become "script failed"),
/// and the timeout detail still mentions the configured budget.
// -----------------------------------------------------------------------
// AVB audit fields on the module `--json` contract (2026-11-10 S1b).
//
// The old code emitted a literal `"avb_untouched": true` from
// `install_module_json` / `uninstall_module_json` / `write_module_state`,
// i.e. it asserted "the boot partition was not touched" without ever
// reading it. These tests pin the measured replacement and are the
// regression guard against that constant coming back.
// -----------------------------------------------------------------------
/// Scratch dir that removes itself; also owns the env-var override so tests
/// never race each other (`SPROOT_AVB_BOOT_IMAGE` is process-global).
// Serialise every test that mutates the process-global override.
/// Point the probe at `path` for the lifetime of the fixture.
// SAFETY: guarded by the process-wide mutex above; no read happens
// between this write and the probe inside the same test.
/// Minimal AVB partition: `[payload][vbmeta][zero fill][64 B footer]`,
/// big-endian like avbtool (mirrors `deploy::tests::synth_partition`).
/// ① A normal device (footer present) reports a measured `ok` status and a
/// real footer digest — **not** a hardcoded `true`.
// The digest must be of the real footer bytes, not a placeholder.
/// ② **The required negative sample**: when the partition cannot be
/// observed, the audit says `unobservable` and `avb_untouched` is `false` —
/// never `true`. Restoring the hardcoded literal fails this test.
// The reason is surfaced, not swallowed.
/// ③ A partition that genuinely has no AVB footer is `no_footer` and also
/// must not claim `avb_untouched: true` (nothing was verified).
/// The merge helper must not disturb the operation's own fields: `ok`,
/// `id`, `version` etc. survive, and the AVB keys are added alongside.
/// **The audit is decoupled from the operation.** Pointing the probe at an
/// unreadable device still yields a well-formed payload with `ok: true`:
/// install/uninstall must not fail because the audit could not measure.
// -----------------------------------------------------------------------
// Module-script PATH / `apd` resolution (P0, 2026-11-11).
//
// The production failure was silent: NeoZygisk runs `Command::new("apd")`
// in a module script, PATH lacked `/data/adb`, so exec failed with ENOENT
// and the Zygisk chain degraded to RootImpl::None without a visible error.
// The resolution logic is a pure function, so every branch below is a
// deterministic unit test with no root and no device.
// -----------------------------------------------------------------------
/// A fake filesystem: maps PATH entry -> what `entry/apd` "resolves" to.
// The whole point of the fix: `/data/adb` (where DAEMON_PATH lives).
// Trailing slashes from the const_format constants must not leak through.
// deploy, undeploy and the selftest all go through this one function, so
// a typo here cannot make deploy and undeploy disagree.
/// Positive sample: a correct install resolves to the daemon binary.
/// **Negative sample #1 — the exact production bug.**
/// PATH carries only BINARY_DIR (the pre-fix string). Even when the symlink
/// would resolve, the missing `/data/adb` entry is reported, because that is
/// the contract drift that made the failure silent in the first place.
// Reproduce the old `format!("{}:{}", inherited, BINARY_DIR)` shape.
/// **Negative sample #2 — the symlink is missing.**
/// This is the state a real device was in before this fix: `/data/adb/apd`
/// exists, but nothing named `apd` is reachable through PATH. Must be
/// `NotFound`, never `Resolved`.
// `/data/adb/apd` exists in this fake, but lookups never find it: the
// lookup only searches `entry/apd`, exactly like execvp.
/// **Negative sample #3 — a stale link to the wrong binary.**
/// `apd` resolves, but to something that is not the daemon: running it would
/// do the wrong thing (silently), so this must fail rather than pass.
/// A PATH that lost BINARY_DIR is also contract drift (the multicall tools
/// `resetprop`/`magiskpolicy` live there too).
/// Empty PATH entries (`::`, trailing `:`) must not be treated as "cwd" and
/// must not make the required-entry test pass by accident.
/// The PATH handed to scripts is the one the verdict function validates —
/// a test that pins the two together, so they cannot drift apart.
// AP_MODULE still rides along for the scripts.
/// `APATCH_VER_CODE` is what module scripts gate on, and both packaged
/// built-in modules abort below their own thresholds (NeoZygisk 10762,
/// Mountify 11170). Pin the value *and* prove it is decoupled from
/// `VERSION_CODE` — reporting the build number here was the bug that made
/// every built-in module install fail on device.
// The `-V` surface is a different contract and stays at 10762.
// -----------------------------------------------------------------------
// APD-4 ④ regression guards (2026-11-11).
// -----------------------------------------------------------------------
/// ④-1: the timeout error code must still be 124, not 120 or 121.
/// This path was fixed earlier; the later task-19/20/21 changes touched
/// nearby code, so the mapping is re-asserted here.
/// ④-1: classification must still be a *type* walk, not string matching.
/// A `ModuleError::Io` whose message screams "timeout"/"installer" must stay
/// 121 — the old matcher would have called it 120.
/// ④-2: module scripts are spawned as process-group leaders, which is what
/// makes `kill(-pid)` able to reach their children. Assert the invariant the
/// timeout path depends on rather than the (untestable here) syscall.
// The source of truth is `exec_install_script`, which chains
// `.process_group(0)`. Verified structurally: if that call is removed,
// `wait_timeout`'s `kill(-pid)` only kills the shell and orphans the
// script's children. Documented here so the coupling is explicit.
// And the killer must target the group, not just the pid.
/// ④-4: the extraction re-check must reject exactly the names inspection
/// rejects — one predicate, two call sites.
// Unsafe
// Safe
// Empty is allowed (directory-ish entries are skipped by callers).
/// ④-4: the reason string distinguishes the two failure classes, so logs can
/// tell an absolute-path attempt from a traversal attempt.
/// ④-4: the extraction path must actually *call* the re-check.
///
/// The pure-function tests above prove `unsafe_entry_reason` is correct, but
/// they stay green if `_install_module_inner` stops calling
/// `revalidate_archive_for_extraction` — the TOCTOU window would silently
/// reopen. This asserts the wiring itself, in the same spirit as the
/// process-group test: structural, because spawning a real hostile zip here
/// would need the whole install path.
// The call must appear AFTER the archive is opened for extraction, and
// BEFORE `extract(`, i.e. it must actually sit in the gap it protects.
/// ④-4: inspection and extraction must share one predicate. If a future edit
/// reintroduces a private copy of the zip-slip rule in `inspect_module_zip`,
/// the two can drift and a name rejected at inspection can still be
/// extracted.
// -----------------------------------------------------------------------
// BUG-APD-1 (2026-11-12): the stage-budget "skip" must actually skip.
//
// The pre-fix wiring was the whole bug: event.rs returned `None` meaning
// "skip", and `exec_script_bounded` read `None` as "use the default 60s",
// so every script past the budget ran at full timeout while the log claimed
// "they did NOT run". `ScriptBudget::Skip` must therefore be observable as
// "no process was ever spawned" — not as "ran and was killed".
//
// The tests below are hermetic: no busybox is needed. The probe is the
// SPAWN ERROR ITSELF — `run_script` builds the command around the script's
// real path, so:
//   * `Timeout`/`Default` on a nonexistent script  -> spawn attempt -> Err
//     ("Failed to exec ...: ENOENT");
//   * `Skip`                                       -> Ok, no exec call at
//     all. Under the pre-fix wiring Skip was read as Default, so it also
//     attempted the exec and returned Err — the regression trips this test.
// -----------------------------------------------------------------------
/// **The end-to-end negative sample for the pre-fix wiring.** Budget
/// exhausts after the first script: the remaining scripts must NOT be
/// spawned. A runner that spawns them fails with "Failed to exec" (there
/// is no busybox in the test environment); a runner that truly skips
/// returns Ok.
// First module runs (its spawn error surfaces); everything after
// is Skipped — exactly what event.rs does once the budget is gone.
// Positive control: create the script files. They exist now, but the
// interpreter (`BINARY_DIR/busybox`) does not in the test environment,
// so a Default-budget run attempts the spawn and FAILS — proving the
// runner machinery really does execute scripts when not skipped (the
// skip test above is therefore meaningful, not vacuous).
/// Same property for the common-scripts runner (post-fs-data.d).
/// Skip must happen BEFORE any filesystem interaction: a nonexistent
/// script path with `Skip` returns Ok silently (no spawn attempt, no
/// `parent()` unwrap). Under the pre-fix wiring this exact call hit the
/// spawn path and failed.
/// The Timeout arm is still "run": on a nonexistent script it surfaces the
/// spawn error, proving Timeout != Skip (the negative of the test above).
// And the legacy Option API keeps its "Some(t) = run" meaning.
// User-triggered action: only exit 0 succeeds.
// Boot-stage scripts intentionally remain best-effort: one bad module
// must not abort post-fs-data/services or block boot.
/// The event.rs budgeted closures must hand out Skip once the budget is
/// gone — the wiring contract, pinned structurally so the None=skip bug
/// cannot come back through an edit of the closure bodies.
// The old broken shape must not reappear inside the budgeted runners:
// a bare `return None` in a closure would mean the Option API came
// back (a `None =>` match arm on timeout_for_script's Option is fine
// and stays allowed — the bug was the closure returning None).
// -----------------------------------------------------------------------
// BUG-APD-2 (2026-11-12): the modules_update swap must never leave the
// module missing. The old `remove_dir_all(old); rename(staged, old)` order
// lost the module when the rename failed (and the caller then deleted the
// staged copy). The new order is rename-out → rename-in → delete trash,
// with rollback on the rename-in failure.
// -----------------------------------------------------------------------
/// The swap itself is exercised on real directories: a working update
/// replaces the old content and leaves no `.old-` trash behind. This walks
/// the same per-module sequence `handle_updated_modules` performs.
// The per-module swap, exactly as handle_updated_modules does it.
/// Rollback: when the rename-in fails, the old module must be back at
/// `modules/<id>` (the device keeps the previous version) and the staged
/// copy untouched in modules_update.
// Model a deterministic rename-in failure: `_install_module_inner`
// creates `modules/<id>` BEFORE extraction, so a corrupt staged copy
// (here: a plain FILE where a directory must go) fails
// rename(file -> existing dir) with EISDIR — exactly the class of
// rename failure that used to lose the module under the old
// remove-then-rename order.
// Step 1 — stash the old copy (handle_updated_modules' new order).
// Step 2 — the install path recreates the (now empty) target dir.
// Step 3 — rename-in fails deterministically.
// Rollback (what handle_updated_modules now does on this path): the
// stashed OLD copy replaces the empty target dir.
/// Structural guard for the event.rs caller: modules_update is deleted ONLY
/// in the Ok branch of handle_updated_modules. If a future edit moves the
/// remove_dir_all out of the Ok arm, staged copies are destroyed after a
/// failure again (the exact BUG-APD-2 data loss).
// And the failure text must match the behaviour (staged copies kept).
// -----------------------------------------------------------------------
// BUG-APD-4 (2026-11-13): a FAILED install must leave no staged copy.
//
// The failure wrapper (`_install_module_inner`) now removes
// `modules_update/<id>` and the freshly created EMPTY `modules/<id>` on
// any Err (an upgrade's non-empty `modules/<id>` keeps the previous
// version). The tests exercise that cleanup contract on a scratch tree,
// plus a source-level guard pinning the wiring.
// -----------------------------------------------------------------------
/// The cleanup contract: staged half-product removed; empty live dir
/// removed; an upgrade's populated live dir SURVIVES.
// Case 1: fresh install — staged half-product + empty live dir → both go.
// The exact cleanup block from _install_module_inner's Err arm.
// Case 2: upgrade — the live dir carries the PREVIOUS version → it
// must survive the failed upgrade's cleanup.
/// staged_module_id recovers the id from the same zip the installer read
/// (so the cleanup targets the right directory), and refuses
/// traversal-shaped ids instead of ever building a path from them.
// A traversal id must be refused (no cleanup path is ever built from it).
/// Source-level guard: `_install_module_inner`'s Err arm must run the
/// staged cleanup. Deleting that block reinstates the residue bug → red.
```

## spd/src/module_config.rs

```text
// "APTM"
// Validation limits
// 1MB
/// Validate config key
/// Uses the same validation rules as module_id: ^[a-zA-Z][a-zA-Z0-9._-]+$
/// - Must start with a letter (a-zA-Z)
/// - Followed by one or more alphanumeric, dot, underscore, or hyphen characters
/// - Minimum length: 2 characters
// Use same pattern as module_id for consistency
/// Validate config value
/// Only enforces maximum length - no character restrictions
/// Values are stored in binary format with length prefix, so any UTF-8 data is safe
// No character restrictions - binary storage format handles all UTF-8 safely
/// Validate config count
/// Validate a module id used as a config directory name (BUG-APD-10, 2026-11-12).
///
/// Same rule as module_config keys and the zip `module.prop` id
/// (module.rs: `^[a-zA-Z][a-zA-Z0-9._-]+$`): the id becomes a path component
/// under [`MODULE_CONFIG_DIR`], so a traversal-shaped input (`../x`, `a/b`,
/// absolute paths) must be rejected at this trust boundary instead of being
/// spliced into an arbitrary `/data/adb/...` location.
///
/// Note `.`/`..` are rejected by the regex itself (it requires a letter first),
/// so both `internal.`-prefixed and raw module ids are safe once validated.
/// Get the config directory path for a module
/// Get the config file path for a module
/// Ensure the config directory exists
/// Load config from binary file
// Read magic
// Read version
// Read count
// The file is untrusted input: enforce the same limits as the write side
// before allocating, or a corrupted file could claim huge lengths and OOM
// the boot-time daemon.
// Read entries
// Read key length
// Read key data
// Read value length
// Read value data
/// Temp path for an atomic write: the **full target name plus `.tmp`**
/// (BUG-APD-7, 2026-11-12).
///
/// Never use `Path::with_extension("tmp")` here. `with_extension` *replaces*
/// the extension, so the mapping is not injective: `persist.config` would
/// become `persist.tmp`, and any future sibling target with the same stem
/// (e.g. `persist.bin`) would share that one temp file — two writers racing on
/// the same temp, one renaming the other's file away while both believe their
/// write succeeded. This is the exact defect the same fix closed in
/// `deploy::tmp_sibling` (APD-4); module_config had inherited the old pattern.
/// Appending keeps the mapping injective and the temp in the same directory,
/// which is what makes the `rename` atomic (same filesystem).
/// Save config to binary file
// Validate config count
// Validate all keys and values
// Appended `.tmp` (BUG-APD-7): must be `<name>.config.tmp`, never the
// extension-collapsed `<stem>.tmp` — see `tmp_sibling`.
// Write to temporary file first
// Write magic
// Write version
// Write count
// Write entries
// Write key length
// Write key data
// Write value length
// Write value data
// Atomic rename
/// Get a single config value
/// Set a single config value
// Validate input early for better error messages
// Note: save_config will also validate, but this provides earlier feedback
/// Delete a single config value
/// Clear all config values
/// Merge persist and temp configs (temp takes priority)
// Temp config overrides persist config
/// Get all module configs (for iteration)
/// Loads all configs in a single pass to minimize I/O overhead
// Continue processing other modules
/// Clear all temporary configs (called during post-fs-data).
///
/// BUG-APD-12 fix (2026-11-12): individual removal failures are no longer
/// folded into `Ok(())`. The caller's contract is "temp configs are cleared on
/// every reboot"; because temp overrides persist in [`merge_configs`], a
/// silently surviving `tmp.config` keeps overriding its module's persisted
/// config across reboots with nothing but a debug/warn line to show for it.
/// The remaining failures are now returned as a list (and logged at warn), so
/// the caller can retry or at least surface the residue; `Ok` means every
/// temp config that existed was actually removed.
/// Clear all configs for a module (called during uninstall)
// -----------------------------------------------------------------------
// BUG-APD-10 (2026-11-12): module ids become path components under
// MODULE_CONFIG_DIR. Every traversal shape the id regex rejects is listed
// explicitly — the negative samples ARE the fix.
// -----------------------------------------------------------------------
// NOTE: the shared id regex requires >= 2 chars (letter first, then one
// or more body chars) — same rule as module.rs's zip-id check, so a
// single-letter id "m" is (by the shared rule) rejected; the positive
// samples below respect that.
// Single char is rejected by the shared regex (documented, intentional).
// dot-run after a letter is fine for keys, but '..' inside fails
/// The acceptance regex must agree with module.rs's zip-id rule; a drift
/// would let an install path accept an id the config path rejects.
// -----------------------------------------------------------------------
// BUG-APD-7 (2026-11-12): temp naming must append `.tmp` to the FULL name,
// never substitute the extension (`with_extension` collapses distinct
// targets onto one temp file — see deploy::tmp_sibling for the original
// finding).
// -----------------------------------------------------------------------
// And the wrong answer really is what with_extension gives.
// The broken mapping collides — shown so the defect stays testable.
/// Binary round-trip through the real `save_config`/`load_config` pair on a
/// scratch dir: proves the renamed temp path did not break the writer, and
/// that the value/priority semantics (temp overrides persist) still hold.
// Point MODULE_CONFIG_DIR at the scratch dir for the duration.
// defs::MODULE_CONFIG_DIR is a &str const, so instead of mutating it we
// exercise the public functions whose path derivation goes through
// get_config_dir — which reads the const. To keep this hermetic we
// build the paths directly against the scratch dir instead.
/// Serialisation helpers mirroring save_config/load_config's wire format,
/// used by the round-trip test above (the real functions derive their paths
/// from the `defs::` constants, which cannot be redirected in a test).
// Deterministic order so the encoding is reproducible.
```

## spd/src/package.rs

```text
//! Authorisation-table CSV I/O for SPRoot (contract v1.1 §3.2/§3.3, E4).
//!
//! One file, six columns: `pkg,exclude,allow,uid,to_uid,sctx`. The v1.0
//! `exclude_list` side file is deliberately not implemented (E4): `exclude` is
//! a row field, so "excluded" = `exclude == 1` on the matching row.
//!
//! Consistency model:
//! * every writer takes an exclusive `flock` on [`defs::ALLOW_LIST_LOCK_FILE`];
//! * writes are tmp-file + rename, so readers never see a torn generation;
//! * a torn read (parse failure) must never be committed as an empty table —
//!   the callers (`auth_list`) keep the historical fail-open/fuse semantics.
/// Read + validate the table (5 attempts, 1s apart, so a concurrent rename is
/// tolerated). `valid == false` means the file must not be rewritten from this
/// snapshot — callers decide between "abort rewrite" (refresh) and "deny"
/// (auth decision).
// has_headers(false): the manager and AP both emit a header line, but a
// headerless file left by an older tool must not silently swallow its
// first grant row; parse every row and skip the header by content.
/// Commit a table generation: tmp file in the same directory, fsync, rename.
/// The caller must already hold the write lock (see [`ConfigLock`]).
///
/// Legacy csv path: unused since the tri-state JSON store became authoritative
/// (NEW-DOC-05 §13); kept for the one-way migration record.
// 0600: the table holds package names and uid mappings only, but the
// daemon owns it and no other component needs to read it.
/// Exclusive advisory lock over the whole read-modify-write cycle.
///
/// `flock` (not POSIX record locks) is used so that the daemon, the
/// uid-listener thread and the `auth` CLI serialise on the same inode and the
/// lock is released automatically when the fd is closed (no stale-lock file
/// problem). Blocking acquire with a bounded retry loop keeps a hung writer
/// from wedging boot; the fallback is "proceed unlocked" only for reads.
/// Take the lock, blocking. Returns a guard even if the lock file cannot be
/// opened (best effort, matching the historical "proceed unlocked" warning
/// semantics) — the atomic rename still keeps readers consistent.
// Closing the fd releases the flock; explicit unlock keeps intent clear.
/// Parse `/data/system/packages.list` into `(package, uid)` pairs.
///
/// Returns `None` when the file is missing, unreadable or has no parsable
/// entry: an empty list is almost certainly a torn read (PackageManager
/// rewrites it via tmp+rename), so callers must **not** prune grants against
/// `None` (same fuse as the historical csv sync).
/// Prune rows of uninstalled packages and refresh uids from the system package
/// list. **Caller must hold a [`ConfigLock`]** (this variant neither locks nor
/// logs beyond warnings).
///
/// Legacy csv path: since the tri-state upgrade (NEW-DOC-05 §13) the
/// authoritative table is the JSON store and the csv is only a one-way
/// migration source, so nothing calls this anymore. Kept for audit and for
/// tools that still read the old format.
// Skip bad lines instead of `map_while(Result::ok)`: truncating
// at the first error would drop the tail of the list and the
// retain() below would then revoke grants for those packages.
// An empty/blank packages.list is almost certainly a torn read
// (PackageManager rewrites it via .tmp + rename) rather than a
// device with no packages. Retaining against it would wipe
// every persisted grant, so refuse to sync in that case.
// A torn allow_list read must fail-open: syncing (and
// persisting) against an empty snapshot would drop grants.
/// Public wrapper: takes the write lock, then prunes/updates the table.
///
/// Legacy csv path (see [`synchronize_package_uid_locked`]); unused since the
/// tri-state JSON store became authoritative.
```

## spd/src/pty.rs

```text
/// Portable errno accessor: `std::io::Error::last_os_error()` reads the
/// per-thread errno on every target (glibc and bionic alike), avoiding the
/// glibc-only `__errno_location` symbol that the bionic `libc` crate lacks.
// https://github.com/topjohnwu/Magisk/blob/5627053b7481618adfdf8fa3569b48275589915b/native/src/core/su/pts.cpp
// TIOCGPTN: Get the PTY number
// Permanent waitpid failure (e.g. ECHILD): the child is gone and
// its real exit status is unknowable.
// Shell convention for a child killed by a signal.
```

## spd/src/resetprop.rs

```text
//! `resetprop` façade.
//!
//! The real implementation needs `prop-rs` / `prop-rs-android`, which carry an
//! **UNKNOWN license** (no LICENSE file, no `license` field in the upstream
//! git repo). An AGPL-3.0 project cannot ship that, so the dependency is
//! feature-isolated:
//!
//! * default build (`--features resetprop`, also the default) → full Magisk
//!   `resetprop` compatibility, but the artifact contains the UNKNOWN-licensed
//!   crates and is **not** a release candidate;
//! * license-clean build (`--no-default-features`) → this stub, which keeps the
//!   binary buildable and returns an explicit "feature disabled" error instead
//!   of silently dropping the subcommand.
//!
//! Closure plan (decision deferred to humans): obtain written permission from
//! the upstream repo, or reimplement the bionic property-area access locally
//! (draft existed in `native_prop.rs`, removed from the tree to avoid dead code).
// some entry points are only called by the full build
```

## spd/src/resetprop_disabled.rs

```text
//! Stub used when the `resetprop` feature is disabled (license-clean build).
//!
//! Never fails silently: the CLI subcommand and internal callers get an explicit
//! error explaining why the capability is absent.
```

## spd/src/resetprop_prop_rs.rs

```text
/// Magisk-compatible Android system property tool.
/// Skip property_service (force direct mmap operation).
/// Also operate on persistent property storage (persist.* files).
/// Only read persistent properties from storage.
/// Delete the named property.
/// Verbose output.
/// Wait for a property to exist or change from a given value to another value.
/// Timeout in seconds for --wait (default: wait forever).
/// Load and set properties from FILE.
/// Rebuild a property area by SELinux context name, or all property areas if name is not given.
/// Show SELinux context when listing properties, or if -c is used, rebuild the property area containing the property NAME.
/// Force rebuild all property areas, should be used with `-c` . Without this flag set, only abnormal property areas will be rebuilt.
/// Entry point for resetprop multicall and subcommand.
///
/// `args` should include argv[0] (the program name).
// Validate: at most one special mode
// -w: wait mode
// -f: load from file
// -d: delete
// resetprop name value (set)
// resetprop name (get)
// resetprop (list all)
// resetprop <no name> <value> — invalid
/// Load system.prop file using internal resetprop API.
///
/// Equivalent to `resetprop -n --file <path>`.
/// Set a single system property, bypassing the property service (like resetprop -n).
```

## spd/src/restorecon.rs

```text
/// `lsetxattr(2)` wrapper (raw libc).
///
/// Replaces the `extattr` crate, which is **GPL-2.0-only** and therefore
/// incompatible with this project's AGPL-3.0 license. The wire behaviour is
/// byte-identical to the previous implementation: the context value is written
/// as-is (no trailing NUL is appended), which is what APatch shipped and what
/// the kernel's `security_inode_setsecurity` accepts.
/// `lgetxattr(2)` wrapper (raw libc). Two calls: size probe, then read.
```

## spd/src/secret.rs

```text
//! Safely-locked key material (P2: mlock + volatile wipe).
//!
//! The 48-char root key is the single credential of the whole SK model, so the
//! daemon/CLI must not leave copies lying in the heap, in swap, or in a dropped
//! `String`. [`SecretKey`] therefore:
//!
//! 1. normalises the key (strip whitespace) **before** locking;
//! 2. `mlock()`s the page range that backs the string (best effort — a failure
//!    is not fatal, it only means the key may be swappable);
//! 3. zeroises the bytes with `write_volatile` on drop and only then releases
//!    the lock.
//!
//! Cloning produces a *new* locked copy (used by the daemon for its worker
//! threads); nothing ever hands out a `&mut String` that could be reallocated
//! out of the locked range.
/// Maximum key-file size we are willing to read.
/// A key string whose heap pages are locked and wiped on drop.
/// (page-aligned start, length) of the mlock()ed range, when locking worked.
/// Normalise and lock the key.
///
/// Whitespace and NUL are dropped: the on-disk ABI is "47 chars + NUL"
/// (48 bytes, contract v1.1 E1), so a raw read of the key file must not
/// leave the terminator inside the key string (it would fail the
/// `[A-Za-z0-9]` check and lengthen the escalation token).
/// True when this copy actually got mlock()ed (selftest/diagnostic).
// Clones are re-locked; the daemon passes one copy per worker thread.
/// Lock the pages that contain `[ptr, ptr+len)`. mlock needs a page-aligned
/// address, so the containing page range is used; returns `None` on failure.
/// Overwrite `len` bytes with zeros in a way the optimiser cannot elide.
/// Overwrite and clear a `String` in place (for non-`SecretKey` copies that the
/// OS APIs force us to build, e.g. `Command` arguments).
/// Normalise raw key bytes into a [`SecretKey`], wiping the source buffer.
///
/// BUG-APD-6 (2026-11-13): the previous `read_key_file` used
/// `fs::read_to_string`, which left the whole key in a plain `String` that was
/// dropped un-wiped — released heap pages holding key bytes, outside the
/// mlock'ed `SecretKey` copy. Every path that carries key material must now go
/// through this function: the caller's buffer is zeroised with
/// `write_volatile` before being dropped, so no plain-String copy of the key
/// ever outlives the read.
// UTF-8 validation is kept (the pre-fix read_to_string behaviour): a
// non-UTF-8 key file is an error, not silently truncated.
// from_utf8 hands the original buffer back on error: wipe it.
// Build the locked copy FIRST, then wipe the plain-String source copy
// before it is dropped (from_utf8 consumes the Vec, so this IS the
// original allocation — wiping after SecretKey::new still leaves the
// SecretKey's own mlocked copy intact).
/// Read the key from a 0600 file into a locked buffer.
///
/// Missing/unreadable is **not** an error surface: on first boot the manager
/// has not deployed yet (启动时序 §3.4 window), so callers stay silent.
///
/// The raw bytes are read into a self-managed `Vec<u8>` and normalised through
/// [`key_from_buffer`], which zeroises the plain-Text source copy — no
/// `read_to_string` of key material anywhere in this file (a source-level
/// regression guard asserts this).
/// Best-effort `mlock`/`munlock` probe used by the selftest to prove the
/// platform allows locking (some ROMs restrict it).
/// BUG-APD-6 (2026-11-13) negative sample: the key must never travel
/// through an un-wiped `read_to_string` String. Source-level guard, scoped
/// to the read path only (this test's own source lives in the same file
/// and names the forbidden call — that is why the search stops at
/// `mod tests`).
// Strip // comments so prose (which documents the defect) never trips
// the guard, and bound the region to the I/O functions: `read_key_file`
// + `key_from_buffer` end where the next free item starts; the tests
// module (further down) contains the forbidden literal as a *string*
// and must not be searched.
// And the wipe path must actually be wired into the read path.
/// The wipe helper genuinely zeroes memory (this is the property
/// `key_from_buffer` relies on for the source copy).
/// key_from_buffer: a valid key passes through, an empty file is None,
/// and a non-UTF-8 file is rejected (the UTF-8 check from the old
/// read_to_string path is preserved).
// 47 + NUL (kernel-inlined shape) normalises to 47.
// Empty is None.
// Non-UTF-8 is rejected (no silent truncation).
```

## spd/src/selftest.rs

```text
//! `apd selftest [--json]` — capability / diagnostic self-check.
//!
//! Two call sites are supported (lead requirement, 2026-11-08):
//!
//! * **App first-boot self-check**: the manager `exec`s the APK-bundled
//!   `nativeLibraryDir/libapd.so selftest --superkey-file <tmp>` **before**
//!   anything is deployed. In that stage most deployment checks are *expected*
//!   to be absent, so they must not report `FAIL` — the check reports
//!   `stage=undeployed`, only self/escalation capabilities are critical, and
//!   the exit code stays 0 when the binary itself is healthy.
//! * **Deployed health check**: after `deploy`, the same command (or
//!   `apd daemon --selftest`) reports `stage=deployed` and every deployment
//!   invariant (key mode/mlock, allow list, hidden su, daemon, version match,
//!   AVB audit) becomes critical.
//!
//! The binary path is self-identified via `current_exe()`; `/data/adb/apd` is
//! never assumed to be the running executable.
//!
//! Exit code: 0 = all critical checks pass, 1 = at least one critical failure
//! (CLI contract: CALL v1.1 §8.5). JSON keys are stable for QA automation:
//! top-level `ok` / `stage` / `checks[]`, each check `name` / `ok` /
//! `critical` / `detail`.
/// Outcome of one check.
///
/// `status` was added by the 2026-11-10 S1 fix so "cannot be determined" is
/// renderable without either lying (`ok: true` — what the old `avb_untouched`
/// comparison effectively did) or crying wolf (`[FAIL]` for an unreadable block
/// device). `ok` is kept as the machine-readable criticality input and for
/// existing consumers; `status` is additive and never contradicts it:
///
/// | status  | ok    | meaning                                          |
/// |---------|-------|--------------------------------------------------|
/// | ok      | true  | asserted and measured                            |
/// | fail    | false | asserted and violated (a real regression)        |
/// | unknown | false | could not be determined — **not** a pass         |
/// | pending | true  | not applicable yet (`stage=undeployed`)          |
/// A check that could not be determined. Never rendered as `ok`, and never
/// counted as a critical failure (project convention: an unobservable
/// environment must not be reported as a defect — but it must not be
/// reported as a pass either).
/// Placeholder for a deployment-dependent check while nothing is deployed.
/// `zygiskd` PID, or `None` when it is not running / not observable.
///
/// NeoZygisk and OnyxZygisk both name the helper process `zygiskd`; the check
/// must never turn a missing component into a false failure (this round is a
/// placeholder — see `defs::APATCH_PACKAGE_CONFIG` docs).
/// `version=` from a Magisk/APatch `module.prop` body (first match).
/// Bundled Zygisk module version, if one is installed.
///
/// Phase 1: SPRoot does not ship/own a Zygisk module yet, so this normally
/// returns `None`; the selftest reports "not installed" instead of failing.
/// Verdict for the raw bytes behind `--superkey-file` (NEW-DOC-05 §12).
///
/// * `len == 47 && nul_free` — canonical AP-side ABI → pass, no warning;
/// * `len == 48 && nul_free` — **legacy** manager/APK format. The runtime uses
///   the first 47 bytes (`supercall::escalation_token`, logged), so an upgraded
///   install must **pass with a `legacy48` annotation**, not be reported as
///   `needs_repair` (Lead 2026-11-09). A re-deploy rewrites the file to 47;
/// * anything else (wrong length, embedded NUL, mode ≠ 0600) — fail; those are
///   either a manual edit or a truncated write, not a legacy format.
///
/// Returns `(ok, legacy48)` so the caller can emit the warning + detail.
/// True when `/proc/<pid>/cmdline` is exactly the resident daemon
/// (`/data/adb/apd daemon ...`). A stale instance-lock pid then cannot be
/// mistaken for a running service (pid reuse or a plain `apd` invocation).
// `apd daemon --selftest` is this very check, not the resident service.
/// What the `apd` entry at `path` actually is.
///
/// The three states are deliberately distinct: a *missing* entry and a *wrong*
/// entry need different remediation text, and neither may be conflated with the
/// passing case.
/// Exists and resolves to [`defs::DAEMON_PATH`].
/// Nothing there.
/// Present but resolves elsewhere.
// A dangling link: it exists but resolves nowhere, which is a wrong
// entry rather than an absent one.
/// Can we actually look at the directories that `apd` would be resolved from?
///
/// Same role as [`proc_scan_available`] for the daemon check: "not found" is only
/// a *defect* when we were allowed to look. When the directories are unreadable
/// (EACCES on a parent, or the mount is absent) the honest answer is `unknown`,
/// not `fail` — but it is never `ok` either.
// A readable directory settles it; a *missing* directory (NotFound) also
// settles it (the entry really is absent, which is the defect we report).
/// PID of the running daemon: the instance-lock pid first, then a `/proc` scan.
/// `None` only means "no daemon observed"; the caller decides whether that is
/// determinable (see [`proc_scan_available`]).
/// Can we enumerate `/proc` at all? If not, "daemon not found" is unknown, not
/// a failure — `rc_started` must never report a false negative.
/// Where the currently running binary lives — reported, never assumed.
// ---------------------------------------------------------------------------
// AVB audit verdict (2026-11-10 S1). Pure function: inputs are the recorded
// deployment state and a fresh observation of the boot partition, so every
// branch below is reachable from a unit test with no device.
//
// Decision table (`ok` / `critical`):
//
// | recorded avb        | fresh observation            | ok    | why                     |
// |---------------------|------------------------------|-------|-------------------------|
// | any                 | unobservable (no device)     | false | unknown ≠ pass          |
// | avb_unobservable    | unobservable                 | false | deploy could not measure|
// | avb_no_footer       | no footer                    | false | nothing was verified    |
// | avb_no_footer       | footer appeared              | false | partition rewritten     |
// | avb_ok              | no footer now                | false | footer destroyed        |
// | avb_ok              | footer, digests differ       | false | footer/vbmeta modified  |
// | avb_ok              | footer, digests equal        | true  | measured and unchanged  |
// | missing/unknown str | any                          | false | state.json tampered/old |
//
// `critical` is always true here: once `deploy` recorded a measured value, a
// later divergence is real evidence of an AVB-touching operation. When the
// observation is impossible we still fail (unknown is not a pass) but mark it
// non-critical, so an unobservable block device does not send the device into
// `needs_repair` forever — the detail says `unknown` and QA sees it.
// ---------------------------------------------------------------------------
// 1. Could we measure at all?
// 2. Deploy itself never got a measurement — nothing to compare against.
//    `avb_malformed` is likewise not a baseline: a footer whose fields are
//    illegal tells us nothing about what the boot partition "should" look
//    like.
// 1b. A footer exists now but its fields are invalid (out of bounds,
//     overlapping, illegal vbmeta offset/size). That is a *positive*
//     observation of corruption — reported as FAIL, and never as the
//     "no footer" branch below (auditor finding 2026-11-10 #3).
// 3. A previously observed footer is gone now.
// 4. A footer appeared where deploy saw none.
// 5. Both observations say "no footer": a legitimate un-AVB'd device, but
//    there is nothing to have untouched, so this must not read as a pass.
// 6. Both sides claim a footer: compare the actual bytes' digests.
// `&sha[..16]` would panic on a non-ASCII string whose byte 16 is not a
// char boundary, and release builds use `panic = "abort"` — a corrupted
// state.json must never abort the diagnostic command (auditor 2026-11-10).
// Deployment stage decides the criticality of everything below.
// ---- process identity ------------------------------------------------
// ---- self binary (never hardcode /data/adb/apd) -----------------------
// ---- deployed binary ------------------------------------------------
// ---- key file (0600, 47/48 alnum, lockable) --------------------------
// ---- self-start chain contract (NEW-DOC-05 §3.1.3) -------------------
// Raw bytes, not the parsed key: the AP-side ABI (47 plain-text bytes, no
// NUL) is what the injected rc's `--superkey-file` path must lead to, so it
// is verified here rather than inferred from a successful read.
// The raw copy is key material: wipe it as soon as it is measured.
// SAFETY: `bytes` is a live, uniquely-owned buffer we no longer use.
// Old manager / old APK wrote 48 bytes. It still escalates
// (first 47 used, logged by `escalation_token`), so this is a
// warning, not a broken deployment: never fail an upgraded
// install (Lead 2026-11-09). Re-deploy rewrites it to 47.
// Audit copy of the ramdisk rc template; init reads /init.sproot.rc, so a
// missing audit copy is drift evidence, not a boot blocker.
// Did the rc actually start the daemon? Never critical: deployment without
// a reboot is a normal intermediate state, and an unreadable /proc must not
// be reported as a failure ("unknown (not applicable)").
// ---- authorisation table (tri-state JSON, NEW-DOC-05 §13) -------------
// The check name stays `allow_list` for schema stability (QA/UI already map
// it); the detail now reports the authoritative JSON store and its states.
// ---- Zygisk / APatch compatibility signal (Phase 1 placeholder) ------
// NeoZygisk/OnyxZygisk identify the host as APatch via `apd -V` (10762) and
// read `/data/adb/ap/package_config`; this check surfaces whether a Zygisk
// helper is present/readable. Deliberately **not critical** this round: the
// built-in Zygisk packaging decision is still pending (Lead 2026-11-10).
// We write 0644: readable by a non-root Zygisk helper (group/other read),
// and never writable by anyone but root.
// ---- hidden su -------------------------------------------------------
// ---- directory modes -------------------------------------------------
// ---- apd resolvable from a module script's PATH (P0, 2026-11-11) ------
//
// The failure this guards against is *silent* in production: NeoZygisk runs
// `Command::new("apd")` inside a module script, gets ENOENT, falls back to
// `RootImpl::None`, and the Zygisk chain just never works — logged at
// `debug!`, i.e. invisible on a device. So the check is critical: once
// deployed, "module scripts cannot find apd" is a real defect, not a warning.
//
// Three states, and "unknown" is never a pass:
//   * resolvable to DAEMON_PATH               -> ok
//   * resolved elsewhere / not at all / PATH
//     missing a required entry                -> fail (critical)
//   * cannot be determined (no /data/adb, no
//     read permission on the tree)             -> unknown (not critical)
// Resolve `entry/apd` the way execvp would: follow the symlink and
// canonicalise, so a link to the wrong place is caught.
// The symlink is asserted **separately** from resolution, because the
// `/data/adb` PATH entry is a fallback that would otherwise hide its
// absence entirely: with `/data/adb/apd` present, `apd` still resolves
// even when `bin/apd` is gone (verified on the CLI). That masking is
// exactly why a missing symlink must be reported rather than absorbed —
// it means deploy's contract is violated, and the next PATH change (a
// module that rewrites PATH, a busybox-only environment) would silently
// reintroduce the original Zygisk failure.
// Before declaring a failure, ask whether we were *allowed to look*.
// `canonicalize` fails for ENOENT (a real defect) and also for EACCES
// on a parent directory (we simply cannot see it). Reporting the
// latter as FAIL would be crying wolf on an unobservable environment,
// which the project's `rc_started` convention forbids.
// ---- daemon + socket -------------------------------------------------
// BUG-APD-9 fix (2026-11-12): the lock-file pid alone cannot prove the
// daemon is alive — after a reboot the pid may have been reused by an
// unrelated process, making `alive=true` (and summary `daemon_ready`) a
// lie. `running_daemon_pid()` additionally verifies the /proc cmdline
// really is `apd daemon` (same standard the rc_started check uses).
// ---- deploy consistency (APD-3 ③-1) --------------------------------
//
// "File present but state says not deployed" must never be silent. Three
// facts are checked together, and any disagreement is reported rather than
// smoothed over:
//   binary present + state.json present  -> consistent ("deployed")
//   binary present + marker present      -> an interrupted deploy
//   binary present + neither             -> inconsistent (older build)
// ---- daemon subsystems (APD-2, 2026-11-11) ---------------------------
//
// The uid-listener and the auth socket are the daemon's two long-lived
// subsystems; before APD-2 they could die with one log line while every
// health check kept passing. The daemon now publishes its supervision state
// to `daemon_subsystems.json`, and this check reads it.
//
// Three outcomes, and "unknown" is never a pass:
//   * every subsystem `running`            -> ok
//   * any `gave_up`                        -> FAIL (critical): that subsystem
//     is down for the rest of the boot — su requests or list sync are dead
//   * no published state / daemon absent   -> unknown (not critical)
//
// A `restarting` subsystem is reported but not failed: it is recovering.
// Published a file with no subsystem array: we cannot judge.
// ---- boot-loop guard -------------------------------------------------
// ---- deploy state / version consistency / AVB audit ------------------
// ---- AVB audit: re-measure, never trust the recorded string --------
// 2026-11-10 S1 fix. Before this, deploy wrote the literal
// `"vbmeta_untouched"` and this check compared it to the same literal:
// structurally always PASS and unrelated to any real vbmeta (the exact
// anti-pattern AVB-3 shipped once, HANDOFF-2026-11-08 §"教训").
//
// Now the check *re-reads the boot partition* and compares its digests
// to the ones recorded at deploy time. Every branch that cannot measure
// reports `ok=false` with a reason — an unverifiable AVB claim must never
// render as `[ok]`. See `avb_verdict` for the decision table and its
// unit tests (`avb_verdict_*`), including the negative samples.
// ---- SELinux ---------------------------------------------------------
// Stable summary for the manager UI (app-client maps these four states):
//   undeployed    — 未部署（App 首启自检，正常）
//   deployed      — 已部署但 daemon 未在跑（可能刚重启/被停）
//   daemon_ready  — 已部署且 daemon 在跑
//   needs_repair  — 已部署但有 critical 项失败
// `unknown` must never print as `[ok]` (2026-11-10 S1): an
// unverifiable assertion is not a passing one.
/// `module.prop` parsing used by the `zygisk` selftest check.
/// `superkey_file` verdict must not fail an upgraded install: a legacy
/// 48-byte file passes with the `legacy48` flag (warn + detail), while a
/// truly broken file (length/mode/NUL) still fails.
// canonical 47 plain bytes
// legacy 48: pass (so summary stays daemon_ready/deployed), flagged
// wrong mode / short / long / NUL-tainted → fail, not "legacy"
// 48 with a NUL is the kernel format copied in by hand, not legacy 48
// -----------------------------------------------------------------------
// AVB verdict (2026-11-10 S1). These are the tests that make the check
// *falsifiable* — the property the previous `state.avb == "vbmeta_untouched"`
// comparison structurally could not have (write a constant, read it back).
// -----------------------------------------------------------------------
// Outcome mirrors what a real observation would report for these inputs,
// so tests exercise the same `code()` mapping as production:
//   no footer digest at all         -> Unobservable (nothing measured)
//   footer + vbmeta digests present -> Ok
//   footer digest but no vbmeta     -> footer-only mode, still Ok
/// Like [`observed`] but lets the caller choose the outcome explicitly — used
/// to exercise `avb_malformed` / `avb_no_footer` branches.
/// The only PASS branch: deploy measured, and the re-measurement matches.
/// **Negative sample: footer destroyed.** Deploy saw a footer, the device now
/// has none → FAIL (and critical). Under the old tautology this scenario was
/// unreachable, because nobody ever read the partition.
// A *measured* no-footer (the partition was read; the magic is gone).
/// **Negative sample: footer or vbmeta modified.** Same size, same footer
/// magic, different bytes → FAIL. The footer digest alone would catch a
/// footer rewrite; the vbmeta digest catches payload tampering.
/// **Negative sample: partition resized.** The footer lives at the end, so a
/// resize necessarily moves it — even with identical digests this must FAIL.
/// A footer appearing where there was none is also a rewrite → FAIL.
/// "No footer" on both sides is a legitimate un-AVB'd device, but it is
/// **not** a pass: nothing was verified. Non-critical so the device is not
/// pushed into `needs_repair` for a state we cannot act on.
// Readable partition that genuinely carries no AVB footer.
/// **Unknown is never a pass.** An unreadable block device reports
/// `ok=false` + `status=unknown`, so the text UI prints neither `[ok]` nor
/// `[fail]` — matching the existing `rc_started` convention ("无法判定报
/// unknown 不误报失败") while still refusing to claim a pass.
/// Deploy itself could not measure (recorded `avb_unobservable`) → still not
/// a pass, even if the device is readable now: there is no baseline.
/// The old sentinel string is now **worthless**: a state.json still holding
/// `"vbmeta_untouched"` (e.g. written by the buggy build) must fail loudly
/// rather than keep passing. This is the direct regression test for the S1
/// bug: with the old code this exact input returned `ok=true`.
/// Missing state.json → not a pass.
/// `pending` (stage=undeployed) is the one non-`ok`-renderable exception:
/// it is "not applicable yet", not an assertion, so it stays `ok: true` with
/// a distinct status — and it must never be confused with `unknown`.
// Neither may ever render as the passing label.
// -----------------------------------------------------------------------
// `short_sha` must never panic (auditor finding 2026-11-10).
//
// It formats digests read from `state.json`, which an attacker or a bad write
// can fill with arbitrary bytes. The old `&sha[..16]` sliced by **byte** and
// panicked whenever byte 16 was not a UTF-8 char boundary — and release builds
// use `panic = "abort"`, so a corrupted state file would abort `apd selftest`
// instead of reporting the corruption.
// -----------------------------------------------------------------------
// Multi-byte chars: 16 *bytes* lands mid-character, 16 *chars* does not.
// 2 bytes per char
// 3-byte and 4-byte code points, and a mix.
// 9 + 8 = 17 chars
// A byte-16-boundary-violating prefix in isolation: 15 ASCII + 1 two-byte
// char means byte offset 16 is *inside* the char — the old code panicked.
// Short inputs pass through untouched; anything non-ASCII short is safe.
// Exactly 16 chars still gets the ellipsis treatment.
// 15 chars is returned verbatim.
/// The malformed footer is its own outcome — not "no footer", not a pass.
// With no valid baseline it must still not pass.
// -----------------------------------------------------------------------
// `apd_in_path` symlink classification (P0, 2026-11-11).
//
// `symlink_target_state` is the piece that decides whether the deployed
// `bin/apd` entry is correct. It has to be asserted separately from PATH
// resolution because the `/data/adb` PATH entry masks a missing symlink
// (verified on the CLI: deleting `bin/apd` still resolved `apd`). These
// tests build real links in a temp dir, so no root and no device.
// -----------------------------------------------------------------------
/// A missing entry is `Missing`, never silently `Correct`.
/// A link to the wrong binary is `Wrong`, and the detail carries the target
/// so an operator can see *where* it points.
/// A dangling symlink exists but resolves nowhere: `Wrong`, not `Missing`
/// (the remediation differs — "recreate the link", not "deploy never ran").
/// A regular file (not a link) at that path is `Wrong`, not `Correct`:
/// deploy installs a *symlink* to the daemon, and a stale copy would run
/// outdated code.
```

## spd/src/selinux.rs

```text
//! Minimal SELinux helpers (no libselinux dependency).
//!
//! `setcon()` in libselinux is just a write to `/proc/self/attr/current`, so the
//! same effect is implemented with raw `open/write/close` calls — deliberately
//! async-signal-safe (no allocation) because it is also used from
//! `Command::pre_exec` for `root-exec --scontext`.
//!
//! On SK devices the process is already a "key process" (uid 0, caps full,
//! securebits 0), so `avc_denied` returns 0 for its denials and the write is
//! allowed without any policy change (A1 §8-1, SELinux zero-touch).
/// Raw `setcon`: write the NUL-terminated context to /proc/self/attr/current.
///
/// # Safety
/// Must only be called from a context where the caller has the privileges the
/// kernel checks for the attribute write; no Rust allocation happens here.
/// `setcon` on the current process/thread.
/// Current SELinux context (trimmed), or `None` when SELinux is unavailable.
/// True when the kernel reports SELinux as enabled (`/sys/fs/selinux/enforce`
/// readable) — used by the selftest to distinguish "not supported" from
/// "denied".
```

## spd/src/sepolicy.rs

```text
/// Write adapter for formatting
/// MagiskPolicy - SELinux Policy Patch Tool
/// Load monolithic sepolicy from FILE
/// Load from precompiled sepolicy or compile split cil policies
/// Compile split cil policies
/// Dump monolithic sepolicy to FILE
/// Immediately load sepolicy into the kernel
/// Apply built-in Magisk sepolicy rules
/// Apply rules from FILE, read and parsed line by line as policy statements
/// Print all rules in the loaded sepolicy
/// Policy statements to apply
/// Entry point for magiskpolicy multicall.
///
/// `args` should include argv[0] (the program name).
// Validate mutually exclusive options
// Load policy
/// Load the live SELinux policy, apply Magisk rules and push it into the kernel.
/// Equivalent to `magiskpolicy --magisk --live`.
/// Execute magiskpolicy logic
/// Subcommand will direct call that, skip run_from_args
// Validate mutually exclusive options
// Load policy
/// Print usage information
```

## spd/src/supercall.rs

```text
//! SK root escalation for SPRoot (contract v1.1 §3.1 / §2.3, asset for
//! `docs/phase2_skroot_ap_call_contract_v1.1.md`).
//!
//! Escalation is `execve(k47, NULL, NULL)` where `k47` is the **first 47
//! characters of the 48-char root key** (v1.1 E1: the key string itself, NOT a
//! hidden-directory path). The SK do_execve hook compares the exec filename
//! byte-by-byte against the 47-char key embedded in a kernel trampoline; on a
//! match it rewrites the caller's credentials in place (uid/gid 0, caps full,
//! securebits 0, TIF_SECCOMP + task->seccomp cleared) and returns control to
//! the original exec path, which then fails with ENOENT because `k47` is not a
//! real file. Therefore:
//!
//! * never judge success by the execve return value (success path is -ENOENT);
//! * the only success criterion is `getuid() == 0` after the call;
//! * the kernel side fails silently (plain ENOENT, no counters, no audit), so
//!   AP-side logs must never contain the key or any prefix of it.
//!
//! All former SUPERCALL interfaces are gone (v1.0 already removed su/grant/
//! revoke/nums/list/reset_path/get_safemode/kstorage): the authorisation table
//! is an AP-managed userspace file (contract §3.2), su path registration and
//! the safe-mode kernel query were removed (§3.4/§3.5), and the v1.0
//! `SP_REQUEST_UID` env-injection idea is dropped in v1.1 (E3) — the requesting
//! uid now comes from the daemon's socket `SO_PEERCRED` (see `daemon.rs`).
/// Env var set **only by the resident daemon** before it execs the su binary
/// for an authorised socket session. It must never be trusted when set by
/// anything else: the daemon is root and forks the session child itself, so
/// the value cannot be spoofed by the requesting app. Name kept distinct from
/// v1.0's kernel-injected `SP_REQUEST_UID` because that mechanism does not
/// exist (v1.1 E3).
/// Number of key characters actually embedded in / compared by the kernel.
/// The public key is 48 chars; the last one is display-only (A1 §4.1, E1).
///
/// This is the engine/kernel side of the ABI (`patch_do_execve.cpp`: the hook
/// compares the exec filename byte-by-byte against these 47 chars and then
/// expects the NUL terminator). Changing it means re-patching the kernel, so it
/// is pinned here at compile time: a change in this constant must be a
/// deliberate, all-chain ABI bump (docs/NEW-DOC-05 §12).
/// Return the escalation token: **exactly** [`KERNEL_KEY_LEN`] bytes, or an
/// error — never a silently-passed-through wrong-length string.
///
/// This is the last link of the key ABI chain and the single input to
/// `execve()`, so a wrong length here is a *silent* escalation failure (the
/// kernel compares 47 chars + NUL and just returns `ENOENT`). Rules:
///
/// * 47 chars — the AP-side canonical token, returned as is;
/// * 48 chars — the manager's display format (`SecretStore` generates 48, the
///   last position is display-only, C1 §2.2 / contract v1.1 E1). The first 47
///   bytes are used and the drop is logged (`warn!`), never silent. Feeding the
///   full 48-char name to `execve()` would compare 47 bytes + NUL against a
///   48-byte name → mismatch → rc 125 that looks like "key not deployed";
/// * shorter than 47, longer than 48, or non-ASCII — hard error. A 49+ key is a
///   *different* key from another ABI (the Skroot-Next mix-up); truncating it
///   would be indistinguishable from "key rejected by the kernel".
/// Attempt SK escalation via `execve(k47, NULL, NULL)`.
///
/// Returns `true` when the process is uid 0 after the attempt (including the
/// already-root short-circuit, which never touches the key). Returns `false`
/// when the key cannot form a 47-byte token (length/ASCII ABI violation) or is
/// rejected by the kernel — the kernel side is silent by design, so AP always
/// logs exactly one sanitised line and the caller maps `false` to rc 125.
// SAFETY: plain libc calls, no invariants beyond a valid CString.
// Sanitised: the error carries only length/shape, never key bytes.
// The token is now exactly 47 ASCII bytes by construction (the only shape
// the kernel can match); keep the NUL guard for direct low-level callers.
// Own buffer so it can be wiped immediately after the call; CString has no
// zeroising Drop (P2: no key copies left in the heap).
// SAFETY: argv/envp are NULL as the contract requires (v1.1 §3.1); on
// success the SK hook rewrites creds and execve returns -ENOENT without
// replacing the image.
// The only success criterion (contract v1.1 §3.1).
/// Re-privilege the running AP process via the key path (contract v1.1 §3.1).
/// No-op when already uid 0 (the common boot-chain / root-context case).
/// 新管理器识别（无密钥）：固定公开触发串；内核 do_execve 跳板校验当前 cred->uid
/// 是否等于修补时嵌入的 manager UID，只有管理器 UID 能提权。
/// True when the current process is (already) root.
// SAFETY: trivially safe libc call.
/// Point 4 of the key-ABI chain (docs/NEW-DOC-05 §12): whatever goes into
/// `execve()` must be exactly 47 bytes. 48 is the display format → 47;
/// everything else is a loud error, never a silent pass-through.
// 47: canonical AP-side token, unchanged.
// 48: display position dropped, token still exactly 47 (warn! logged).
// Short keys used to be passed through and then fail inside the kernel
// (silently). They must be rejected here instead.
// 49+ = a different key from another ABI: no truncation.
// Non-ASCII cannot satisfy a byte-for-byte 47-char compare.
// Surrounding whitespace is normalised away, not counted.
/// Points 2+3: the canonical file is 47 bytes → `SecretKey` (daemon input)
/// is 47 bytes → the escalation token is 47 bytes. A 48-byte file (old
/// manager bug / kernel format mixed in) still normalises to 47, with the
/// drop logged, so the chain never feeds 48 bytes to the kernel.
// 47 + NUL (kernel-inlined shape accidentally copied into the file).
// 48 alnum (old manager written file): SecretKey keeps 48, token is 47.
```

## spd/src/utils.rs

```text
// todo: ensure
/// SHA-256 hex digest of `data`, computed with the deployed busybox.
///
/// No crypto crate is added on purpose (dependency-free build, contract v1.1
/// §8.3 only needs an integrity marker). Returns `None` when busybox is not
/// available yet (pre-deploy), in which case callers emit JSON `null`.
/// Pure-Rust SHA-256 (lowercase hex).
///
/// Needed by the authorisation audit log, which hashes the *sanitised command
/// digest* on the daemon hot path: spawning busybox per request (as
/// [`sha256_hex_stdin`] does) would be both slow and unavailable during the
/// first-boot window. Deliberately dependency-free (no crypto crate is added —
/// the licence-clean `--no-default-features` build must stay identical).
/// Wait for `child` with a deadline. Returns `Ok(Some(status))` when it exited
/// in time, `Ok(None)` after killing the child's **process group** on timeout.
////// Module scripts are spawned with `process_group(0)` (module.rs), so killing
/// `-pid` also kills their subshells — otherwise a hung `post-fs-data.sh` would
/// keep the whole boot blocked and defeat the deadline (NEW-DOC-05 §5.2/§5.5).
// Negative pid targets the process group when the caller made the
// child a group leader (`process_group(0)`); the plain pid covers
// callers that did not. Both are best-effort.
// Reap; ignore errors (already-exited race is harmless).
// Contract v1.0 §3.5: three paths, any hit means safe mode.
// Path 1+2: system properties (upstream behaviour, unchanged).
// Path 3: manual file flag (/data/adb/sproot/safemode, contract §3.5
// ruling note). Replaces the former kernel query (0x1112); gives users a
// manual trigger without touching system props. `superkey` is kept in the
// signature for call-site compatibility; the kernel path it used to gate
// no longer exists (silent removal, contract §3.5 "kernel 不参与").
/// Known-answer vectors (FIPS 180-4) for the built-in digest used by the
/// authorisation audit log.
// Multi-block input (crosses the 64-byte padding boundary twice).
```

## spd/tests/version_flag.rs

```text
//! `apd -V` is an **external ABI**, not cosmetics.
//!
//! NeoZygisk (GPL-3.0) / OnyxZygisk (AGPL-3.0) identify an APatch host with
//! `Command::new("apd").arg("-V")`, then
//! `stdout.split_whitespace().nth(1).parse::<i32>()` and require
//! `>= minAPatchVersion = 10762` (`zygiskd/src/root_impl/apatch.rs`,
//! NeoZygisk `build.gradle.kts:21`). If this test ever fails, every external
//! Zygisk implementation silently classifies SPRoot as `TooOld` / unsupported,
//! so it runs the *real* parser against the *real* binary.
// NeoZygisk's exact parse: second whitespace token as i32.
// Keep the shape minimal: first line is exactly `apd <int>`.
```
