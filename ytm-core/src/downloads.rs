//! Offline audio downloads kept in the app's private data folder.
//!
//! Ported for Android from upstream `ytm-rs/src/downloads.rs` (single-song offline
//! cache, no desktop-specific source formats). Each downloaded song is one audio file
//! in `downloads/` plus metadata in `downloads.json`; writes are atomic (temp file then
//! rename) so a killed app never leaves a half file behind.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use serde::{Deserialize, Serialize};

use crate::ffi::types::Track;

const FILE: &str = "downloads.json";
const DIR: &str = "downloads";
const VERSION: u32 = 1;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredDownload {
    pub track: Track,
    pub file_name: String,
    pub mime_type: String,
    pub size_bytes: u64,
    pub downloaded_at_ms: i64,
}

#[derive(Default, Serialize, Deserialize)]
struct FileData {
    #[serde(default)]
    version: u32,
    #[serde(default)]
    entries: BTreeMap<String, StoredDownload>,
}

pub struct DownloadStore {
    dir: PathBuf,
    file: PathBuf,
    map: Mutex<BTreeMap<String, StoredDownload>>,
}

impl DownloadStore {
    pub fn new(data_dir: &Path) -> Self {
        let dir = data_dir.join(DIR);
        let file = data_dir.join(FILE);
        let map = std::fs::read(&file)
            .ok()
            .and_then(|bytes| serde_json::from_slice::<FileData>(&bytes).ok())
            .map(|data| data.entries)
            .unwrap_or_default();
        Self {
            dir,
            file,
            map: Mutex::new(map),
        }
    }

    pub fn audio_dir(&self) -> &Path {
        &self.dir
    }

    /// File extension for a stream MIME type, matching what the audio is really in.
    pub fn extension(mime_type: &str) -> &'static str {
        let mime = mime_type.to_ascii_lowercase();
        if mime.contains("webm") {
            "webm"
        } else if mime.contains("mpeg") || mime.contains("mp3") {
            "mp3"
        } else if mime.contains("ogg") || mime.contains("opus") {
            "opus"
        } else if mime.contains("flac") {
            "flac"
        } else {
            "m4a"
        }
    }

    fn persist(file: &Path, map: &BTreeMap<String, StoredDownload>) {
        if let Some(parent) = file.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        let Ok(bytes) = serde_json::to_vec(&FileData {
            version: VERSION,
            entries: map.clone(),
        }) else {
            return;
        };
        let tmp = file.with_extension("json.tmp");
        if std::fs::write(&tmp, bytes).is_ok() {
            let _ = std::fs::rename(&tmp, file);
        }
    }

    /// Saves an already-downloaded audio buffer atomically and updates the index.
    pub fn save_bytes(
        &self,
        track: &Track,
        mime_type: &str,
        bytes: &[u8],
        downloaded_at_ms: i64,
    ) -> anyhow::Result<StoredDownload> {
        if bytes.is_empty() {
            anyhow::bail!("file audio kosong");
        }
        std::fs::create_dir_all(&self.dir)?;
        let ext = Self::extension(mime_type);
        let file_name = format!("{}.{ext}", track.video_id);
        let path = self.dir.join(&file_name);
        let tmp = self.dir.join(format!("{file_name}.tmp"));
        std::fs::write(&tmp, bytes)?;
        std::fs::rename(&tmp, &path)?;
        let stored = StoredDownload {
            track: track.clone(),
            file_name,
            mime_type: if mime_type.is_empty() {
                "audio/mp4".to_owned()
            } else {
                mime_type.to_owned()
            },
            size_bytes: bytes.len() as u64,
            downloaded_at_ms,
        };
        let mut map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(old) = map.insert(track.video_id.clone(), stored.clone())
            && old.file_name != stored.file_name
        {
            let _ = std::fs::remove_file(self.dir.join(old.file_name));
        }
        Self::persist(&self.file, &map);
        Ok(stored)
    }

    pub fn list(&self) -> Vec<StoredDownload> {
        let map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        let mut out: Vec<StoredDownload> = map.values().cloned().collect();
        out.sort_by(|a, b| b.downloaded_at_ms.cmp(&a.downloaded_at_ms));
        out
    }

    pub fn get(&self, video_id: &str) -> Option<StoredDownload> {
        self.map
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .get(video_id)
            .cloned()
    }

    pub fn path_for(&self, video_id: &str) -> Option<PathBuf> {
        let stored = self.get(video_id)?;
        let path = self.dir.join(&stored.file_name);
        path.is_file().then_some(path)
    }

    pub fn remove(&self, video_id: &str) {
        let mut map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(stored) = map.remove(video_id) {
            let _ = std::fs::remove_file(self.dir.join(&stored.file_name));
            Self::persist(&self.file, &map);
        }
    }

    pub fn clear(&self) {
        let mut map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        map.clear();
        if let Err(e) = std::fs::remove_dir_all(&self.dir)
            && e.kind() != std::io::ErrorKind::NotFound
        {
            log::warn!("downloads clear failed: {e}");
        }
        if let Err(e) = std::fs::remove_file(&self.file)
            && e.kind() != std::io::ErrorKind::NotFound
        {
            log::warn!("downloads index clear failed: {e}");
        }
    }
}

impl std::fmt::Debug for DownloadStore {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("DownloadStore")
            .field("dir", &self.dir)
            .finish()
    }
}
