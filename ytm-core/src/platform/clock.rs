//! Timezone info supplied by Kotlin (`TimeZone.getDefault()`).
//! Replaces `localzone` + `libc::localtime_r` on Android.

#[derive(Debug, Clone)]
pub struct ClockInfo {
    pub tz_name: String,
    pub utc_offset_minutes: i32,
}

impl ClockInfo {
    pub fn new(tz_name: String, utc_offset_minutes: i32) -> Self {
        let clean = if tz_name.trim().is_empty() {
            "UTC".to_owned()
        } else {
            tz_name
        };
        Self {
            tz_name: clean,
            utc_offset_minutes,
        }
    }
}
