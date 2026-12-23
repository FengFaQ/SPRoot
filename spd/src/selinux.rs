
use std::ffi::CString;
use std::io;

const PROC_CURRENT: &str = "/proc/self/attr/current";

pub unsafe fn setcon_raw(con: &std::ffi::CStr) -> io::Result<()> {
    let path = CString::new(PROC_CURRENT)
        .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "bad proc path"))?;
    let fd = unsafe { libc::open(path.as_ptr(), libc::O_WRONLY | libc::O_CLOEXEC) };
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    let bytes = con.to_bytes_with_nul();
    let mut off = 0usize;
    while off < bytes.len() {
        let n = unsafe {
            libc::write(
                fd,
                bytes[off..].as_ptr() as *const libc::c_void,
                bytes.len() - off,
            )
        };
        if n < 0 {
            let err = io::Error::last_os_error();
            unsafe { libc::close(fd) };
            return Err(err);
        }
        off += n as usize;
    }
    unsafe { libc::close(fd) };
    Ok(())
}

pub fn setcon(context: &str) -> io::Result<()> {
    let con = CString::new(context)
        .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "context contains NUL"))?;
    unsafe { setcon_raw(&con) }
}

pub fn current_context() -> Option<String> {
    std::fs::read_to_string(PROC_CURRENT)
        .ok()
        .map(|s| s.trim_end_matches('\0').trim().to_string())
        .filter(|s| !s.is_empty())
}

pub fn selinux_present() -> bool {
    std::path::Path::new("/sys/fs/selinux/enforce").exists()
}

