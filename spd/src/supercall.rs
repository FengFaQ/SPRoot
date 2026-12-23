
use anyhow::{Result, bail, ensure};
use log::{info, warn};

use crate::secret;

pub const REQUEST_UID_ENV: &str = "SPROOT_REQUEST_UID";

pub const KERNEL_KEY_LEN: usize = 47;
const _: () = assert!(KERNEL_KEY_LEN == 47);

pub fn escalation_token(key: &str) -> Result<&str> {
    let key = key.trim();
    ensure!(
        !key.is_empty(),
        "no key: escalation needs the 47-char token"
    );
    ensure!(
        key.is_ascii(),
        "key is not ASCII: the 47-char ABI is [A-Za-z0-9]"
    );
    match key.len() {
        KERNEL_KEY_LEN => Ok(key),
        n if n == KERNEL_KEY_LEN + 1 => {
            warn!(
                "[supercall] 输入 {n} 位（管理器 48 位展示格式，第 48 位仅供展示）：按 47 字节 ABI 取前 {KERNEL_KEY_LEN}"
            );
            Ok(&key[..KERNEL_KEY_LEN])
        }
        n if n < KERNEL_KEY_LEN => bail!(
            "key too short for the {KERNEL_KEY_LEN}-char ABI ({n} < {KERNEL_KEY_LEN}): \
             内核按 47 字符比对，短串必然失配，拒绝透传"
        ),
        n => bail!(
            "key is {n} bytes but the ABI is {KERNEL_KEY_LEN} (48 at most, 1 display position): \
             疑似两套密钥 ABI 混用（Skroot-Next 48 字节无 NUL），拒绝截断"
        ),
    }
}

pub fn escalate(key: &str) -> bool {
    if unsafe { libc::getuid() } == 0 {
        return true;
    }
    let token = match escalation_token(key) {
        Ok(token) => token,
        Err(e) => {
            warn!("[supercall] escalation key rejected: {e}");
            return false;
        }
    };
    debug_assert_eq!(token.len(), KERNEL_KEY_LEN);
    if token.as_bytes().contains(&0) {
        return false;
    }
    let mut bytes = token.as_bytes().to_vec();
    bytes.push(0);
    unsafe {
        libc::execve(
            bytes.as_ptr() as *const libc::c_char,
            std::ptr::null(),
            std::ptr::null(),
        );
    }
    let ok = unsafe { libc::getuid() == 0 };
    unsafe { secret::wipe_bytes(bytes.as_mut_ptr(), bytes.len()) };
    ok
}

pub fn privilege_apd_profile(superkey: Option<&str>) {
    let _ = superkey;
    if escalate_manager() {
        info!("[privilege_apd_profile] manager-UID auth succeeded (uid is now 0)");
    } else {
        warn!("[privilege_apd_profile] manager-UID auth rejected, staying unprivileged");
    }
}

pub fn escalate_manager() -> bool {
    if unsafe { libc::getuid() } == 0 { return true; }
    let token = b"SPROOTAutoAuthMa\0";
    unsafe {
        libc::execve(
            token.as_ptr() as *const libc::c_char,
            std::ptr::null(),
            std::ptr::null(),
        );
    }
    unsafe { libc::getuid() == 0 }
}

pub fn is_root() -> bool {
    unsafe { libc::getuid() == 0 }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn key(n: usize) -> String {
        "a".repeat(n)
    }

    #[test]
    fn escalation_token_is_exactly_47_or_an_error() {
        assert_eq!(escalation_token(&key(47)).unwrap(), key(47));
        assert_eq!(escalation_token(&key(48)).unwrap(), key(47));
        for n in [0, 1, 16, 46] {
            assert!(
                escalation_token(&key(n)).is_err(),
                "{n} chars must be rejected, not passed through"
            );
        }
        for n in [49, 50, 96] {
            assert!(escalation_token(&key(n)).is_err(), "{n} chars must be rejected");
        }
        assert!(escalation_token(&"é".repeat(47)).is_err());
        assert_eq!(escalation_token(&format!("  {}\n", key(47))).unwrap(), key(47));
    }

    #[test]
    fn key_file_to_escalation_token_stays_47() {
        let path = std::env::temp_dir().join(format!("sproot-key-abi-{}", std::process::id()));
        std::fs::write(&path, key(47)).unwrap();
        let stored = secret::read_key_file(&path).expect("47-byte key file must load");
        assert_eq!(stored.len(), KERNEL_KEY_LEN);
        assert_eq!(escalation_token(stored.as_str()).unwrap(), key(47));

        std::fs::write(&path, format!("{}\0", key(47))).unwrap();
        let stored = secret::read_key_file(&path).expect("47+NUL key file must still load");
        assert_eq!(stored.len(), KERNEL_KEY_LEN);
        assert_eq!(escalation_token(stored.as_str()).unwrap(), key(47));

        std::fs::write(&path, key(48)).unwrap();
        let stored = secret::read_key_file(&path).expect("48-byte key file must still load");
        assert_eq!(stored.len(), 48);
        assert_eq!(escalation_token(stored.as_str()).unwrap(), key(47));

        let _ = std::fs::remove_file(&path);
    }
}

