
#[cfg(feature = "resetprop")]
#[path = "resetprop_prop_rs.rs"]
mod imp;

#[cfg(not(feature = "resetprop"))]
#[path = "resetprop_disabled.rs"]
mod imp;

#[allow(unused_imports)]
pub use imp::{load_system_prop_file, resetprop_main, set_prop};

