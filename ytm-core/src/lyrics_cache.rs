//! Local on-device lyrics cache for Aeri Android.
//!
//! One small JSON file per song inside `lyrics_cache/`, so a replay, a restart or a
//! song with no lyrics answers instantly without spending mobile data. An entry that
//! is unreadable or from an older version is treated as a miss and removed.
//! Least-recently-used entries are evicted once the folder passes `CAP`.

use std::path::{Path, PathBuf};
use std::time::SystemTime;

use serde::{Deserialize, Serialize};

use crate::ffi::types::LyricsResult;

/// Bumped when the stored shape changes, so old entries read as misses.
const VERSION: u32 = 1;
/// How long found lyrics and "no lyrics" entries are trusted (seconds).
const TTL_FOUND_SECS: u64 = 14 * 24 * 3600;
const TTL_NONE_SECS: u64 = 24 * 3600;
/// Folder size past which the least recently used entries are removed.
const CAP_BYTES: u64 = 50 * 1024 * 1024;

#[derive(Serialize, Deserialize)]
struct Entry {
    version: u32,
    saved: u64,
    video_id: String,
    /// `None` means the lookup completed and found no lyrics.
    result: Option<LyricsResult>,
}

pub struct LyricsCache {
    dir: PathBuf,
    ttl_found: u64,
    ttl_none: u64,
    cap: u64,
}

impl LyricsCache {
    pub fn new(dir: PathBuf) -> Self {
        Self {
            dir,
            ttl_found: TTL_FOUND_SECS,
            ttl_none: TTL_NONE_SECS,
            cap: CAP_BYTES,
        }
    }

    fn safe_video_id(video_id: &str) -> bool {
        !video_id.is_empty()
            && video_id.len() <= 32
            && video_id
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    }

    fn file(&self, video_id: &str) -> Option<PathBuf> {
        Self::safe_video_id(video_id).then(|| self.dir.join(format!("{video_id}.json")))
    }

    /// Returns `Some(Some(lyrics))` for cached lyrics, `Some(None)` for a cached
    /// "no lyrics" answer, and `None` for a miss or expired entry.
    pub fn load(&self, video_id: &str) -> Option<Option<LyricsResult>> {
        let now = crate::core::unix_secs();
        let path = self.file(video_id)?;
        let bytes = std::fs::read(&path).ok()?;
        let entry: Entry = match serde_json::from_slice(&bytes) {
            Ok(e) => e,
            Err(_) => {
                let _ = std::fs::remove_file(&path);
                return None;
            }
        };
        if entry.version != VERSION || entry.video_id != video_id {
            let _ = std::fs::remove_file(&path);
            return None;
        }
        let ttl = if entry.result.is_some() {
            self.ttl_found
        } else {
            self.ttl_none
        };
        if now.saturating_sub(entry.saved) >= ttl {
            let _ = std::fs::remove_file(&path);
            return None;
        }
        touch(&path);
        Some(entry.result)
    }

    /// Stores a fetched result (or lack of one). Blocking IO: call from a worker thread.
    pub fn store(&self, video_id: &str, result: &Option<LyricsResult>) {
        let Some(path) = self.file(video_id) else {
            return;
        };
        if std::fs::create_dir_all(&self.dir).is_err() {
            return;
        }
        let entry = Entry {
            version: VERSION,
            saved: crate::core::unix_secs(),
            video_id: video_id.to_owned(),
            result: result.clone(),
        };
        let Ok(bytes) = serde_json::to_vec(&entry) else {
            return;
        };
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, &bytes).is_ok() {
            let _ = std::fs::rename(&tmp, &path);
        }
        self.sweep();
    }

    /// Removes every cached song. Missing folder is not an error.
    pub fn clear(&self) {
        if let Err(e) = std::fs::remove_dir_all(&self.dir)
            && e.kind() != std::io::ErrorKind::NotFound
        {
            log::warn!("lyrics cache clear failed: {e}");
        }
    }

    /// Removes expired entries, then least recently used ones to stay under `cap`.
    fn sweep(&self) {
        let now = crate::core::unix_secs();
        let Ok(entries) = std::fs::read_dir(&self.dir) else {
            return;
        };
        let mut kept: Vec<(SystemTime, PathBuf, u64)> = Vec::new();
        for entry in entries.flatten() {
            let path = entry.path();
            if path.extension().and_then(|e| e.to_str()) != Some("json") {
                continue;
            }
            let meta = match entry.metadata() {
                Ok(m) => m,
                Err(_) => continue,
            };
            let mut expired = false;
            if let Ok(bytes) = std::fs::read(&path)
                && let Ok(en) = serde_json::from_slice::<Entry>(&bytes)
            {
                let ttl = if en.result.is_some() {
                    self.ttl_found
                } else {
                    self.ttl_none
                };
                expired = en.version != VERSION || now.saturating_sub(en.saved) >= ttl;
            }
            if expired {
                let _ = std::fs::remove_file(&path);
            } else {
                kept.push((meta.modified().unwrap_or(SystemTime::UNIX_EPOCH), path, meta.len()));
            }
        }
        let mut total: u64 = kept.iter().map(|(_, _, len)| *len).sum();
        if total <= self.cap {
            return;
        }
        kept.sort_by_key(|(modified, _, _)| *modified);
        for (_, path, len) in kept {
            if total <= self.cap {
                break;
            }
            if std::fs::remove_file(&path).is_ok() {
                total = total.saturating_sub(len);
            }
        }
    }
}

impl std::fmt::Debug for LyricsCache {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LyricsCache").field("dir", &self.dir).finish()
    }
}

fn touch(path: &Path) {
    if let Ok(file) = std::fs::OpenOptions::new().write(true).open(path) {
        let _ = file.set_modified(SystemTime::now());
    }
}
