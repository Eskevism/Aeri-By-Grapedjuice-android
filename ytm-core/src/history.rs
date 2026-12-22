//! Listening history kept on the phone, ported from upstream `ytm-rs/src/history.rs`.
//!
//! Each play has a row: song, account, where it came from, when it started, how much
//! was heard, and how it ended (`open`, `done`, `changed`, `stopped`, `quit`, `crash`).
//! Rows still `open` at the next launch become `crash`. Whether a play counts
//! (`counts`) and whether it was a skip (`skipped`) are worked out when reading.
//!
//! Upstream uses SQLite; Android keeps the same data model in `history.json` with
//! atomic writes, a weekly backup (`history-backup.json`) and damaged-file recovery
//! (`history-damaged-<unix>.json`).

use std::path::{Path, PathBuf};
use std::sync::Mutex;

use serde::{Deserialize, Serialize};

use crate::ffi::types::{HistoryEntry, Track};

/// How many plays are kept in the local file.
const MAX_PLAYS: usize = 2000;
const FILE_VERSION: u32 = 1;
const BACKUP_EVERY_SECS: i64 = 7 * 24 * 3600;
const DAMAGED_PREFIX: &str = "history-damaged-";

/// Whether a play counts as one, the way scrobbles do: a song of at least 30 seconds,
/// heard for half its length or four minutes, whichever is less. Unknown length counts
/// after four minutes.
pub fn counts(heard_ms: u64, length_ms: Option<u64>) -> bool {
    const MIN_LEN: u64 = 30_000;
    const ENOUGH: u64 = 240_000;
    match length_ms.filter(|&l| l > 0) {
        Some(len) => len >= MIN_LEN && heard_ms >= (len / 2).min(ENOUGH),
        None => heard_ms >= ENOUGH,
    }
}

/// A skip: moved on from it within 30 seconds of hearing it (`changed` end).
pub fn skipped(heard_ms: u64, ended: &str) -> bool {
    ended == "changed" && heard_ms < 30_000
}

#[derive(Default, Serialize, Deserialize)]
struct FileData {
    #[serde(default)]
    version: u32,
    #[serde(default)]
    entries: Vec<HistoryEntry>,
}

fn default_ended() -> String {
    "done".to_owned()
}

fn ensure_entry_defaults(entry: &mut HistoryEntry) {
    if entry.ended.is_empty() {
        entry.ended = default_ended();
    }
}

pub struct HistoryStore {
    file: PathBuf,
    backup: PathBuf,
    dir: PathBuf,
    lock: Mutex<()>,
}

impl HistoryStore {
    pub fn new(data_dir: &Path) -> Self {
        let store = Self {
            file: data_dir.join("history.json"),
            backup: data_dir.join("history-backup.json"),
            dir: data_dir.to_owned(),
            lock: Mutex::new(()),
        };
        store.recover_on_open();
        store.backup_if_due();
        store
    }

    /// Puts the backup in place of a damaged file (moving the damaged one aside) and
    /// marks plays left `open` by the last run as `crash`.
    fn recover_on_open(&self) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.load_for_open();
        let mut changed = false;
        for entry in &mut entries {
            ensure_entry_defaults(entry);
            if entry.ended == "open" {
                entry.ended = "crash".to_owned();
                changed = true;
            }
            let counted = counts(entry.heard_ms, entry.length_ms);
            let was_skipped = skipped(entry.heard_ms, &entry.ended);
            if entry.counted != counted {
                entry.counted = counted;
                changed = true;
            }
            if entry.skipped != was_skipped {
                entry.skipped = was_skipped;
                changed = true;
            }
        }
        if changed {
            self.write_entries(&entries);
        }
    }

    fn load_for_open(&self) -> Vec<HistoryEntry> {
        if !self.file.exists() {
            return Vec::new();
        }
        let raw = std::fs::read(&self.file).unwrap_or_default();
        if raw.is_empty() {
            return Vec::new();
        }
        match Self::parse(&raw) {
            Some(data) => data.entries,
            None => {
                // Damaged: move aside and restore the weekly backup if one exists.
                let aside = self.dir.join(format!(
                    "{DAMAGED_PREFIX}{}.json",
                    crate::core::unix_secs()
                ));
                let _ = std::fs::rename(&self.file, &aside);
                log::warn!("history file damaged; moved aside to {}", aside.display());
                if self.backup.exists() {
                    if let Ok(bytes) = std::fs::read(&self.backup) {
                        if let Some(data) = Self::parse(&bytes) {
                            let entries = data.entries;
                            self.write_entries(&entries);
                            return entries;
                        }
                    }
                }
                Vec::new()
            }
        }
    }

    fn parse(bytes: &[u8]) -> Option<FileData> {
        let mut data: FileData = serde_json::from_slice(bytes).ok()?;
        for entry in &mut data.entries {
            ensure_entry_defaults(entry);
        }
        Some(data)
    }

    fn backup_if_due(&self) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let now = crate::core::unix_secs() as i64;
        let due = std::fs::metadata(&self.backup)
            .and_then(|m| m.modified())
            .ok()
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|d| now.saturating_sub(d.as_secs() as i64) >= BACKUP_EVERY_SECS)
            .unwrap_or(true);
        if !due || !self.file.exists() {
            return;
        }
        let entries = self.read_locked();
        if entries.is_empty() {
            return;
        }
        self.write_atomic(&self.backup, &entries);
    }

    fn read_locked(&self) -> Vec<HistoryEntry> {
        std::fs::read(&self.file)
            .ok()
            .and_then(|bytes| Self::parse(&bytes))
            .map(|data| data.entries)
            .unwrap_or_default()
    }

    fn write_atomic(&self, path: &Path, entries: &[HistoryEntry]) {
        if let Some(parent) = path.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        let Ok(bytes) = serde_json::to_vec(&FileData {
            version: FILE_VERSION,
            entries: entries.to_vec(),
        }) else {
            return;
        };
        let tmp = path.with_extension("json.tmp");
        if std::fs::write(&tmp, &bytes).is_ok() {
            if let Err(e) = std::fs::rename(&tmp, path) {
                log::warn!("history write failed: {e}");
            }
        }
    }

    fn write_entries(&self, entries: &[HistoryEntry]) {
        self.write_atomic(&self.file, entries);
    }

    fn next_play_id(entries: &[HistoryEntry]) -> u64 {
        entries.iter().map(|e| e.play_id).max().unwrap_or(0) + 1
    }

    /// Starts a play row (`open`) for `track`, returning its `play_id`.
    pub fn begin(
        &self,
        track: &Track,
        account: Option<String>,
        context_kind: Option<String>,
        context_id: Option<String>,
        started_ms: i64,
        utc_offset_min: i32,
    ) -> u64 {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read_locked();
        let play_id = Self::next_play_id(&entries);
        let previous_count = entries
            .iter()
            .filter(|e| e.video_id == track.video_id)
            .map(|e| e.play_count)
            .max()
            .unwrap_or(0);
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
                played_at_ms: started_ms,
                play_count: previous_count.saturating_add(1),
                heard_ms: 0,
                length_ms: track.duration_secs.map(|d| d as u64 * 1000),
                ended: "open".to_owned(),
                ended_ms: None,
                context: context_kind,
                context_id,
                account,
                utc_offset_min,
                counted: false,
                skipped: false,
                play_id,
            },
        );
        entries.truncate(MAX_PLAYS);
        self.write_entries(&entries);
        play_id
    }

    /// Saves the heard time of a play, unless it already has that value (paused).
    pub fn update_progress(&self, play_id: u64, heard_ms: u64) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read_locked();
        let Some(entry) = entries.iter_mut().find(|e| e.play_id == play_id) else {
            return;
        };
        if entry.heard_ms == heard_ms {
            return;
        }
        entry.heard_ms = heard_ms;
        entry.counted = counts(heard_ms, entry.length_ms);
        entry.skipped = skipped(heard_ms, &entry.ended);
        self.write_entries(&entries);
    }

    /// Finishes a play with `ended` (`done`, `changed`, `stopped`, `quit`, ...).
    pub fn finish(&self, play_id: u64, ended: &str, heard_ms: u64, ended_ms: i64) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read_locked();
        let Some(entry) = entries.iter_mut().find(|e| e.play_id == play_id) else {
            return;
        };
        entry.heard_ms = heard_ms;
        entry.ended = ended.to_owned();
        entry.ended_ms = Some(ended_ms);
        entry.counted = counts(heard_ms, entry.length_ms);
        entry.skipped = skipped(heard_ms, &entry.ended);
        self.write_entries(&entries);
    }

    /// Records a completed play immediately (kept for the simple UI path).
    pub fn record(&self, track: &Track, played_at_ms: i64) -> anyhow::Result<()> {
        let id = self.begin(
            track,
            None,
            None,
            None,
            played_at_ms,
            current_utc_offset_minutes(),
        );
        self.finish(id, "done", 0, played_at_ms);
        Ok(())
    }

    /// Newest plays first, with `counted`/`skipped` worked out.
    pub fn list(&self, limit: u32) -> Vec<HistoryEntry> {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read_locked();
        for entry in &mut entries {
            ensure_entry_defaults(entry);
            entry.counted = counts(entry.heard_ms, entry.length_ms);
            entry.skipped = skipped(entry.heard_ms, &entry.ended);
            entry.length_ms = entry
                .length_ms
                .or_else(|| entry.duration_secs.map(|d| d as u64 * 1000));
        }
        entries.sort_by(|a, b| {
            b.played_at_ms
                .cmp(&a.played_at_ms)
                .then(b.play_id.cmp(&a.play_id))
        });
        entries.truncate(limit.max(1) as usize);
        entries
    }

    pub fn remove(&self, video_id: &str) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read_locked();
        let before = entries.len();
        entries.retain(|e| e.video_id != video_id);
        if entries.len() != before {
            self.write_entries(&entries);
        }
    }

    /// Every play as one line of JSON, oldest first (same fields as upstream export).
    pub fn export_jsonl(&self) -> String {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        let mut entries = self.read_locked();
        entries.sort_by(|a, b| {
            a.played_at_ms
                .cmp(&b.played_at_ms)
                .then(a.play_id.cmp(&b.play_id))
        });
        let mut out = String::new();
        for entry in entries {
            let length = entry
                .length_ms
                .or_else(|| entry.duration_secs.map(|d| d as u64 * 1000));
            let counted = counts(entry.heard_ms, length);
            let skipped = skipped(entry.heard_ms, &entry.ended);
            let artists: Vec<String> = if entry.artist.trim().is_empty() {
                Vec::new()
            } else {
                entry
                    .artist
                    .split(", ")
                    .map(|s| s.trim().to_owned())
                    .filter(|s| !s.is_empty())
                    .collect()
            };
            let line = serde_json::json!({
                "started_ms": entry.played_at_ms,
                "utc_offset_min": entry.utc_offset_min,
                "video_id": entry.video_id,
                "title": entry.title,
                "artists": artists,
                "album": entry.album,
                "heard_ms": entry.heard_ms,
                "length_ms": length,
                "ended": entry.ended,
                "counted": counted,
                "skipped": skipped,
                "context": entry.context,
                "context_id": entry.context_id,
                "account": entry.account,
            });
            if let Ok(s) = serde_json::to_string(&line) {
                out.push_str(&s);
                out.push('\n');
            }
        }
        out
    }

    pub fn clear(&self) {
        let _guard = self.lock.lock().unwrap_or_else(|e| e.into_inner());
        for path in [&self.file, &self.backup] {
            if let Err(e) = std::fs::remove_file(path)
                && e.kind() != std::io::ErrorKind::NotFound
            {
                log::warn!("history clear failed: {e}");
            }
        }
        if let Ok(dir) = std::fs::read_dir(&self.dir) {
            for entry in dir.flatten() {
                if entry
                    .file_name()
                    .to_string_lossy()
                    .starts_with(DAMAGED_PREFIX)
                {
                    let _ = std::fs::remove_file(entry.path());
                }
            }
        }
    }
}

fn current_utc_offset_minutes() -> i32 {
    0
}

impl std::fmt::Debug for HistoryStore {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("HistoryStore")
            .field("file", &self.file)
            .finish()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn counted_and_skipped() {
        assert!(counts(100_000, Some(200_000)));
        assert!(!counts(99_999, Some(200_000)));
        assert!(counts(240_000, Some(3_600_000)));
        assert!(!counts(29_000, Some(29_000)));
        assert!(!counts(239_000, None) && counts(240_000, None));
        assert!(skipped(10_000, "changed") && !skipped(10_000, "done") && !skipped(31_000, "changed"));
    }
}
