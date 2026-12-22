//! Local listening history kept on the phone.
//!
//! Every played song is stored as the newest entry in `history.json` in the app's
//! private data folder. A replay moves the song back to the top and bumps its play
//! count. Nothing here leaves the device.

use std::path::{Path, PathBuf};
use std::sync::Mutex;

use serde::{Deserialize, Serialize};

use crate::ffi::types::{HistoryEntry, Track};

/// Keeps the list compact on phones.
const MAX_ENTRIES: usize = 200;

#[derive(Default, Serialize, Deserialize)]
struct FileData {
    entries: Vec<HistoryEntry>,
}

pub struct HistoryStore {
    file: PathBuf,
    lock: Mutex<()>,
}

impl HistoryStore {
    pub fn new(data_dir: &Path) -> Self {
        Self {
            file: data_dir.join("history.json"),
            lock: Mutex::new(()),
        }
    }

    fn read(&self) -> Vec<HistoryEntry> {
        std::fs::read(&self.file)
            .ok()
            .and_then(|bytes| serde_json::from_slice::<FileData>(&bytes).ok())
            .map(|data| data.entries)
            .unwrap_or_default()
    }

    fn write(&self, entries: &[HistoryEntry]) {
        if let Some(parent) = self.file.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        let Ok(bytes) = serde_json::to_vec(&FileData {
            entries: entries.to_vec(),
        }) else {
            return;
        };
        let tmp = self.file.with_extension("json.tmp");
        if std::fs::write(&tmp, &bytes).is_ok() {
            let _ = std::fs::rename(&tmp, &self.file);
        }
    }

    /// Records a play at the top of the history, keeping the previous play count.
    pub fn record(&self, track: &Track, played_at_ms: i64) -> anyhow::Result<()> {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read();
        let previous = entries
            .iter()
            .find(|e| e.video_id == track.video_id)
            .map(|e| e.play_count)
            .unwrap_or(0);
        entries.retain(|e| e.video_id != track.video_id);
        entries.insert(
            0,
            HistoryEntry {
                video_id: track.video_id.clone(),
                title: track.title.clone(),
                artist: track.artist.clone(),
                artist_id: track.artist_id.clone(),
                album: track.album.clone(),
                duration_secs: track.duration_secs,
                thumbnail_url: track.thumbnail_url.clone(),
                played_at_ms,
                play_count: previous.saturating_add(1),
            },
        );
        entries.truncate(MAX_ENTRIES);
        self.write(&entries);
        Ok(())
    }

    pub fn list(&self, limit: u32) -> Vec<HistoryEntry> {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read();
        entries.truncate(limit.max(1) as usize);
        entries
    }

    pub fn remove(&self, video_id: &str) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read();
        let before = entries.len();
        entries.retain(|e| e.video_id != video_id);
        if entries.len() != before {
            self.write(&entries);
        }
    }

    pub fn clear(&self) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        if let Err(e) = std::fs::remove_file(&self.file)
            && e.kind() != std::io::ErrorKind::NotFound
        {
            log::warn!("history clear failed: {e}");
        }
    }
}

impl std::fmt::Debug for HistoryStore {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("HistoryStore").field("file", &self.file).finish()
    }
}
