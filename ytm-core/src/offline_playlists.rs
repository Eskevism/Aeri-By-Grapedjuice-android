//! Keeps the last complete copy of every playlist opened in the app, so playlists stay
//! browsable from the Library tab without a network connection (`offline_playlists.json`).

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use crate::ffi::types::{CollectionDetail, CollectionKind};

const MAX_PLAYLISTS: usize = 50;

pub struct OfflinePlaylists {
    file: PathBuf,
    map: Mutex<BTreeMap<String, CollectionDetail>>,
}

impl OfflinePlaylists {
    pub fn new(data_dir: &Path) -> Self {
        let file = data_dir.join("offline_playlists.json");
        let map = std::fs::read(&file)
            .ok()
            .and_then(|b| serde_json::from_slice::<BTreeMap<String, CollectionDetail>>(&b).ok())
            .unwrap_or_default();
        Self {
            file,
            map: Mutex::new(map),
        }
    }

    fn persist(&self, map: &BTreeMap<String, CollectionDetail>) {
        if let Some(parent) = self.file.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        let Ok(bytes) = serde_json::to_vec(map) else {
            return;
        };
        let tmp = self.file.with_extension("json.tmp");
        if std::fs::write(&tmp, &bytes).is_ok() {
            let _ = std::fs::rename(&tmp, &self.file);
        }
    }

    /// Saves a playlist snapshot. Albums and artist pages are left out.
    pub fn save(&self, detail: &CollectionDetail) {
        if !matches!(detail.kind, CollectionKind::Playlist) || detail.tracks.is_empty() {
            return;
        }
        let mut map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        if map.get(&detail.id) == Some(detail) {
            return;
        }
        map.insert(detail.id.clone(), detail.clone());
        while map.len() > MAX_PLAYLISTS {
            let Some(first) = map.keys().next().cloned() else {
                break;
            };
            map.remove(&first);
        }
        self.persist(&map);
    }

    pub fn list(&self) -> Vec<CollectionDetail> {
        self.map
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .values()
            .cloned()
            .collect()
    }

    pub fn remove(&self, id: &str) {
        let mut map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        if map.remove(id).is_some() {
            self.persist(&map);
        }
    }

    pub fn clear(&self) {
        let mut map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        if map.is_empty() {
            return;
        }
        map.clear();
        if let Err(e) = std::fs::remove_file(&self.file)
            && e.kind() != std::io::ErrorKind::NotFound
        {
            log::warn!("offline playlists clear failed: {e}");
        }
    }
}

impl std::fmt::Debug for OfflinePlaylists {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("OfflinePlaylists").field("file", &self.file).finish()
    }
}
