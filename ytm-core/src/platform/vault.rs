//! Android replacement for desktop `vault.rs` (`keyring` + Windows DPAPI).
//!
//! All secrets are persisted via Kotlin's `AndroidSecretStore` backed by Android
//! Keystore (`AES/GCM/NoPadding`).

use std::sync::Arc;

use crate::ffi::callbacks::SecretStore;

pub const KEY_GOOGLE_SESSION: &str = "google session";
pub const KEY_PROXY: &str = "proxy";

#[derive(Clone)]
pub struct Vault {
    store: Arc<dyn SecretStore>,
}

impl Vault {
    pub fn new(store: Arc<dyn SecretStore>) -> Self {
        Self { store }
    }

    pub fn get_google_session(&self) -> Option<String> {
        self.store
            .get_secret(KEY_GOOGLE_SESSION.to_owned())
            .filter(|s| !s.trim().is_empty())
    }

    pub fn set_google_session(&self, cookie: &str) -> bool {
        self.store
            .set_secret(KEY_GOOGLE_SESSION.to_owned(), cookie.to_owned())
    }

    pub fn delete_google_session(&self) {
        let _ = self.store.delete_secret(KEY_GOOGLE_SESSION.to_owned());
    }

    pub fn get_proxy(&self) -> Option<String> {
        self.store
            .get_secret(KEY_PROXY.to_owned())
            .filter(|s| !s.trim().is_empty())
    }

    pub fn set_proxy(&self, url: &str) -> bool {
        self.store.set_secret(KEY_PROXY.to_owned(), url.to_owned())
    }

    pub fn delete_proxy(&self) {
        let _ = self.store.delete_secret(KEY_PROXY.to_owned());
    }
}
