
use std::path::Path;

const MAX_KEY_FILE_LEN: u64 = 4096;

pub struct SecretKey {
    key: String,
    locked: Option<(usize, usize)>,
}

impl SecretKey {
    pub fn new(raw: &str) -> Self {
        let key: String = raw
            .chars()
            .filter(|c| !c.is_whitespace() && *c != '\0')
            .collect();
        let locked = unsafe { lock_range(key.as_ptr() as usize, key.len()) };
        SecretKey { key, locked }
    }

    pub fn as_str(&self) -> &str {
        &self.key
    }

    pub fn is_empty(&self) -> bool {
        self.key.is_empty()
    }

    pub fn len(&self) -> usize {
        self.key.len()
    }

    pub fn is_locked(&self) -> bool {
        self.locked.is_some()
    }
}

impl Clone for SecretKey {
    fn clone(&self) -> Self {
        SecretKey::new(self.as_str())
    }
}

impl Drop for SecretKey {
    fn drop(&mut self) {
        unsafe {
            wipe_bytes(self.key.as_mut_ptr(), self.key.len());
            if let Some((start, len)) = self.locked {
                libc::munlock(start as *const libc::c_void, len);
            }
        }
    }
}

unsafe fn lock_range(ptr: usize, len: usize) -> Option<(usize, usize)> {
    if len == 0 {
        return None;
    }
    let page = libc::sysconf(libc::_SC_PAGESIZE);
    if page <= 0 {
        return None;
    }
    let page = page as usize;
    let start = ptr & !(page - 1);
    let end = ptr.checked_add(len)?;
    let page_len = end.checked_sub(start)?;
    if libc::mlock(start as *const libc::c_void, page_len) == 0 {
        Some((start, page_len))
    } else {
        None
    }
}

pub unsafe fn wipe_bytes(ptr: *mut u8, len: usize) {
    for i in 0..len {
        std::ptr::write_volatile(ptr.add(i), 0u8);
    }
    std::sync::atomic::compiler_fence(std::sync::atomic::Ordering::SeqCst);
}

pub fn wipe_string(s: &mut String) {
    unsafe { wipe_bytes(s.as_mut_ptr(), s.len()) };
    s.clear();
}

fn key_from_buffer(bytes: Vec<u8>) -> Option<SecretKey> {
    let text = match String::from_utf8(bytes) {
        Ok(text) => text,
        Err(e) => {
            log::warn!("[key] key file is not valid UTF-8");
            let mut bytes = e.into_bytes();
            unsafe {
                wipe_bytes(bytes.as_mut_ptr(), bytes.len());
            }
            return None;
        }
    };
    let mut text = text;
    let key = SecretKey::new(&text);
    unsafe {
        wipe_bytes(text.as_mut_ptr(), text.len());
    }
    text.clear();
    if key.is_empty() {
        log::warn!("[key] key file empty");
        None
    } else {
        Some(key)
    }
}

pub fn read_key_file(path: &Path) -> Option<SecretKey> {
    match std::fs::metadata(path) {
        Ok(meta) if meta.len() > MAX_KEY_FILE_LEN => {
            log::warn!("[key] key file unexpectedly large, ignoring");
            None
        }
        Ok(_) => match std::fs::read(path) {
            Ok(bytes) => key_from_buffer(bytes),
            Err(e) => {
                log::warn!("[key] key file unavailable ({})", e.kind());
                None
            }
        },
        Err(_) => None,
    }
}

pub fn mlock_supported() -> bool {
    let buf = vec![0u8; 64];
    match unsafe { lock_range(buf.as_ptr() as usize, buf.len()) } {
        Some((start, len)) => {
            unsafe { libc::munlock(start as *const libc::c_void, len) };
            true
        }
        None => false,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn read_key_file_never_uses_read_to_string() {
        let src = include_str!("secret.rs");
        let mut code = String::new();
        for line in src.lines() {
            if line.trim_start().starts_with("mod tests") {
                break;
            }
            let code_part = line.split("//").next().unwrap_or(line);
            code.push_str(code_part);
            code.push('\n');
        }
        assert!(
            !code.contains("read_to_string"),
            "key material must not be read via read_to_string (BUG-APD-6: the \
             plain-String copy was dropped un-wiped); use the self-managed \
             buffer + wipe path"
        );
        assert!(
            code.contains("key_from_buffer"),
            "read_key_file must normalise through key_from_buffer (which wipes)"
        );
        assert!(
            code.contains("fs::read(path)"),
            "read_key_file must use the self-managed byte buffer (fs::read)"
        );
    }

    #[test]
    fn wipe_bytes_zeroes_the_buffer() {
        let mut buf: Vec<u8> = b"secret-key-material".to_vec();
        unsafe {
            wipe_bytes(buf.as_mut_ptr(), buf.len());
        }
        assert!(buf.iter().all(|&b| b == 0), "every byte must be zeroed");
    }

    #[test]
    fn key_from_buffer_validates_and_passes_through() {
        let key = key_from_buffer(b"a".repeat(47)).expect("a 47-byte key must load");
        assert_eq!(key.len(), 47);

        let with_nul: Vec<u8> = {
            let mut v = b"a".repeat(47);
            v.push(0);
            v
        };
        let key = key_from_buffer(with_nul).expect("47+NUL must still load");
        assert_eq!(key.len(), 47);

        assert!(key_from_buffer(Vec::new()).is_none(), "empty key is None");

        let invalid = vec![0xFFu8; 10];
        assert!(
            key_from_buffer(invalid).is_none(),
            "non-UTF-8 key bytes must be rejected"
        );
    }
}

