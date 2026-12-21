pub mod backend;
pub mod i18n;
pub mod innertube;
pub mod jsc;
pub mod link;
pub mod locale;
pub mod lyrics;
pub mod model;
pub mod quality;
pub mod sponsorblock;
pub mod stream_net;
pub mod webmusic;
pub mod ytm;
pub mod ytmapi;

use std::time::{SystemTime, UNIX_EPOCH};

pub(crate) fn unix_secs() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

pub(crate) fn unix_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}
