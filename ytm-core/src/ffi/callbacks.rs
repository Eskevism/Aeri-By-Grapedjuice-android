//! Foreign callback interfaces implemented in Kotlin on Android.

use crate::ffi::types::CoreEvent;

/// Secure key-value secret store backed by Android Keystore (`AES/GCM/NoPadding`).
/// Replaces desktop `keyring` and Windows DPAPI.
#[uniffi::export(callback_interface)]
pub trait SecretStore: Send + Sync {
    fn get_secret(&self, key: String) -> Option<String>;
    fn set_secret(&self, key: String, value: String) -> bool;
    fn delete_secret(&self, key: String) -> bool;
}

/// Pushes background session, solver, and error events from Rust to Kotlin UI/ViewModel.
#[uniffi::export(callback_interface)]
pub trait EventListener: Send + Sync {
    fn on_event(&self, event: CoreEvent);
}
