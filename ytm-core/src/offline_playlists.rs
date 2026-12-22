//! The last complete copies of playlists opened in the app, grouped by sign-in and
//! channel, ported from upstream `ytm-rs/src/offline_playlists.rs`.
//!
//! On Android the snapshots live in `offline_playlists.json`; albums and artist pages
//! are left out, playlists with no tracks are ignored, at most `MAX_PLAYLISTS` are
//! kept, and a change of account scope clears stale snapshots.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use serde::{Deserialize, Serialize};

use crate::ffi::types::{CollectionDetail, CollectionKind};

const FILE: &str = "offline_playlists.json";
const VERSION: u32 = 1;
const MAX_PLAYLISTS: usize = 50;

#[derive(Clone, Default, Serialize, Deserialize)]
struct Snapshots {
    #[serde(default)]
    version: u32,
    #[serde(default)]
    login: String,
    #[serde(default)]
    channels: BTreeMap<String, BTreeMap<String, CollectionDetail>>,
}

pub struct OfflinePlaylists {
    file: PathBuf,
    state: Mutex<Snapshots>,
}

impl OfflinePlaylists {
    pub fn new(data_dir: &Path) -> Self {
        let file = data_dir.join(FILE);
        let state = load_file(&file);
        Self {
            file,
            state: Mutex::new(state),
        }
    }

    fn persist(file: &Path, snapshots: &Snapshots) {
        if let Some(parent) = file.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        if snapshots.channels.is_empty() {
            if let Err(e) = std::fs::remove_file(file)
                && e.kind() != std::io::ErrorKind::NotFound
            {
                log::warn!("couldn't remove offline playlist snapshots: {e}");
            }
            return;
        }
        let Ok(bytes) = serde_json::to_vec(snapshots) else {
            return;
        };
        let tmp = file.with_extension("json.tmp");
        if let Err(e) = std::fs::write(&tmp, bytes).and_then(|()| std::fs::rename(&tmp, file)) {
            log::warn!("couldn't save offline playlist snapshots: {e}");
        }
    }

    /// Switches account scope (`login` id + channel). A new login drops old snapshots,
    /// like upstream clearing its cache on sign-out/sign-in.
    pub fn set_scope(&self, login: &str, channel: &str) {
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        if state.login.is_empty() {
            // Migrated flat file: adopt the first scope without dropping snapshots.
            state.login = login.to_owned();
        } else if state.login != login {
            state.login = login.to_owned();
            state.channels.clear();
            Self::persist(&self.file, &state);
        }
        state.channels.entry(channel.to_owned()).or_default();
        state.version = VERSION;
    }

    /// Saves a playlist snapshot. Albums and artist pages are left out.
    pub fn save(&self, detail: &CollectionDetail) {
        if !matches!(detail.kind, CollectionKind::Playlist) || detail.tracks.is_empty() {
            return;
        }
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        state.version = VERSION;
        let channel = state.channels.entry("default".to_owned()).or_default();
        if channel.get(&detail.id) == Some(detail) {
            return;
        }
        channel.insert(detail.id.clone(), detail.clone());
        // Keep the total under the cap, dropping the oldest playlist ids first.
        let mut total: usize = state.channels.values().map(|c| c.len()).sum();
        while total > MAX_PLAYLISTS {
            let Some((first_channel, first_id)) = state
                .channels
                .iter()
                .find_map(|(name, list)| list.keys().next().map(|id| (name.clone(), id.clone())))
            else {
                break;
            };
            if let Some(list) = state.channels.get_mut(&first_channel) {
                list.remove(&first_id);
                if list.is_empty() {
                    state.channels.remove(&first_channel);
                }
            }
            total = total.saturating_sub(1);
        }
        Self::persist(&self.file, &state);
    }

    pub fn list(&self) -> Vec<CollectionDetail> {
        let state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        state
            .channels
            .values()
            .flat_map(|c| c.values().cloned())
            .collect()
    }

    pub fn remove(&self, id: &str) {
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        let mut changed = false;
        for list in state.channels.values_mut() {
            changed |= list.remove(id).is_some();
        }
        state.channels.retain(|_, list| !list.is_empty());
        if changed {
            Self::persist(&self.file, &state);
        }
    }

    pub fn clear(&self) {
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        if state.channels.is_empty() {
            return;
        }
        state.channels.clear();
        Self::persist(&self.file, &state);
    }
}

/// Loads either the current scoped format or the older flat `{id: detail}` map.
fn load_file(file: &Path) -> Snapshots {
    let Ok(bytes) = std::fs::read(file) else {
        return Snapshots {
            version: VERSION,
            ..Default::default()
        };
    };
    if let Ok(snapshots) = serde_json::from_slice::<Snapshots>(&bytes) {
        return snapshots;
    }
    if let Ok(flat) = serde_json::from_slice::<BTreeMap<String, CollectionDetail>>(&bytes) {
        let mut channels = BTreeMap::new();
        channels.insert("default".to_owned(), flat);
        return Snapshots {
            version: VERSION,
            login: String::new(),
            channels,
        };
    }
    log::warn!("offline playlist snapshots unreadable; starting fresh");
    Snapshots {
        version: VERSION,
        ..Default::default()
    }
}

impl std::fmt::Debug for OfflinePlaylists {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("OfflinePlaylists")
            .field("file", &self.file)
            .finish()
    }
}
