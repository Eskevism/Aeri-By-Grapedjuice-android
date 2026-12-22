//! On-device lyrics cache ported from upstream `ytm-rs/src/lyrics_cache.rs`.
//!
//! One small JSON file per song inside `lyrics_cache/`, with `version`, `saved` and
//! `video_id` checks. Found lyrics are trusted for two weeks, "no lyrics" for a day;
//! unreadable or old entries are dropped. Least-recently-used entries are evicted when
//! the folder passes `CAP` (50 MB), checked every `SWEEP_EVERY` writes. User-saved
//! custom lyrics live in their own `lyrics_custom/` folder and never expire.

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::SystemTime;

use serde::{Deserialize, Serialize};

use crate::ffi::types::LyricsResult;

/// Bumped when the stored shape changes, so old entries read as misses.
const VERSION: u32 = 1;
/// Custom lyrics are the user's own data: their own version, never evicted.
const CUSTOM_VERSION: u32 = 1;
/// How long found lyrics and "no lyrics" entries are trusted (seconds).
const TTL_FOUND_SECS: u64 = 14 * 24 * 3600;
const TTL_NONE_SECS: u64 = 24 * 3600;
/// Folder size past which the least recently used entries are removed.
const CAP_BYTES: u64 = 50 * 1024 * 1024;
/// The folder is checked for size after this many writes, and when the app starts.
const SWEEP_EVERY: u32 = 25;

/// Whether a result may be kept: only when every source answered and the song's length
/// was known. Otherwise what came back is a stopgap that would stay for days.
pub fn cacheable(all_ok: bool, duration: Option<u32>) -> bool {
    all_ok && duration.is_some_and(|d| d > 0)
}

#[derive(Serialize, Deserialize)]
struct Entry {
    version: u32,
    saved: u64,
    video_id: String,
    /// `None` means the lookup completed and found no lyrics.
    result: Option<LyricsResult>,
}

#[derive(Serialize, Deserialize)]
struct CustomEntry {
    version: u32,
    video_id: String,
    result: LyricsResult,
}

pub struct LyricsCache {
    dir: PathBuf,
    custom_dir: PathBuf,
    ttl_found: u64,
    ttl_none: u64,
    cap: u64,
    writes: AtomicU32,
}

impl LyricsCache {
    pub fn new(dir: PathBuf, custom_dir: PathBuf) -> Self {
        let cache = Self {
            dir,
            custom_dir,
            ttl_found: TTL_FOUND_SECS,
            ttl_none: TTL_NONE_SECS,
            cap: CAP_BYTES,
            writes: AtomicU32::new(0),
        };
        // Trim an oversized folder once at startup, like upstream.
        cache.sweep();
        cache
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

    fn custom_file(&self, video_id: &str) -> Option<PathBuf> {
        Self::safe_video_id(video_id).then(|| self.custom_dir.join(format!("{video_id}.json")))
    }

    /// Load user-saved custom lyrics, if any. Never expires and an unreadable file is
    /// left alone (it is the user's own data, not a disposable cache).
    pub fn load_custom(&self, video_id: &str) -> Option<LyricsResult> {
        let path = self.custom_file(video_id)?;
        let bytes = std::fs::read(&path).ok()?;
        match serde_json::from_slice::<CustomEntry>(&bytes) {
            Ok(e) if e.version == CUSTOM_VERSION && e.video_id == video_id => Some(e.result),
            _ => {
                log::warn!("lyrics custom: {video_id} unreadable or other version, kept");
                None
            }
        }
    }

    pub fn has_custom(&self, video_id: &str) -> bool {
        self.custom_file(video_id).is_some_and(|p| p.is_file())
    }

    /// Atomically save user-chosen custom lyrics outside the TTL/LRU cache.
    pub fn save_custom(&self, video_id: &str, result: &LyricsResult) -> anyhow::Result<()> {
        let path = self
            .custom_file(video_id)
            .ok_or_else(|| anyhow::anyhow!("invalid video id"))?;
        let entry = CustomEntry {
            version: CUSTOM_VERSION,
            video_id: video_id.to_owned(),
            result: result.clone(),
        };
        let bytes = serde_json::to_vec(&entry)?;
        write_atomic(&path, &bytes)?;
        Ok(())
    }

    /// Remove saved custom lyrics; none saved counts as success.
    pub fn clear_custom(&self, video_id: &str) -> std::io::Result<()> {
        let Some(path) = self.custom_file(video_id) else {
            return Ok(());
        };
        match std::fs::remove_file(&path) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(e),
            _ => Ok(()),
        }
    }

    /// Returns `Some(Some(lyrics))` for cached lyrics, `Some(None)` for a cached
    /// "no lyrics" answer, and `None` for a miss or expired entry.
    pub fn load(&self, video_id: &str) -> Option<Option<LyricsResult>> {
        if let Some(custom) = self.load_custom(video_id) {
            return Some(Some(custom));
        }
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
        if self.writes.fetch_add(1, Ordering::Relaxed) + 1 >= SWEEP_EVERY {
            self.writes.store(0, Ordering::Relaxed);
            self.sweep();
        }
    }

    /// Removes every cached song (custom lyrics are kept: they are user data).
    pub fn clear(&self) {
        if let Err(e) = std::fs::remove_dir_all(&self.dir)
            && e.kind() != std::io::ErrorKind::NotFound
        {
            log::warn!("lyrics cache clear failed: {e}");
        }
    }

    /// Removes expired entries, then least recently used ones to stay under `cap`.
    pub fn sweep(&self) {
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
                kept.push((
                    meta.modified().unwrap_or(SystemTime::UNIX_EPOCH),
                    path,
                    meta.len(),
                ));
            }
        }
        let mut total: u64 = kept.iter().map(|(_, _, len)| *len).sum();
        if total <= self.cap {
            return;
        }
        kept.sort_by_key(|(modified, _, _)| *modified);
        let mut evicted = 0usize;
        for (_, path, len) in kept {
            if total <= self.cap {
                break;
            }
            if std::fs::remove_file(&path).is_ok() {
                total = total.saturating_sub(len);
                evicted += 1;
            }
        }
        if evicted > 0 {
            log::info!(
                "lyrics cache: evicted {evicted} least recently used entries, {total} bytes left"
            );
        }
    }
}

impl std::fmt::Debug for LyricsCache {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LyricsCache").field("dir", &self.dir).finish()
    }
}

fn write_atomic(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    let tmp = path.with_extension("json.tmp");
    std::fs::write(&tmp, bytes)?;
    std::fs::rename(&tmp, path)
}

fn touch(path: &Path) {
    if let Ok(file) = std::fs::OpenOptions::new().write(true).open(path) {
        let _ = file.set_modified(SystemTime::now());
    }
}
