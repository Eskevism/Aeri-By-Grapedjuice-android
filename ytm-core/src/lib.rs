//! Android core library for Aeri (port of `ytm-rs` v0.5.0, GPL-3.0-only).
//!
//! Exposes a panic-safe UniFFI surface (`CoreHandle`, `SecretStore`, `EventListener`)
//! for Kotlin/Jetpack Compose and Media3/ExoPlayer. No desktop UI, audio-output,
//! WebView subprocess, keyring, or `yt-dlp` dependencies are linked here.

pub mod core;
pub mod ffi;
pub mod platform;

uniffi::setup_scaffolding!();

/// Initializes Android Logcat forwarding once per process.
pub(crate) fn init_logging() {
    #[cfg(target_os = "android")]
    {
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Info)
                .with_tag("AeriCore"),
        );
    }
}
