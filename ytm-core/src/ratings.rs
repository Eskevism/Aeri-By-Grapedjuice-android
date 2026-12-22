//! Local like/dislike state for songs, kept on the phone so ratings show instantly
//! even for guest listeners. Signed-in accounts also sync the rating to YouTube Music
//! through the backend when possible; the local copy stays authoritative offline.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use crate::ffi::types::SongRating;

pub struct RatingStore {
    file: PathBuf,
    map: Mutex<BTreeMap<String, SongRating>>,
}

impl RatingStore {
    pub fn new(data_dir: &Path) -> Self {
        let file = data_dir.join("ratings.json");
        let raw: BTreeMap<String, String> = std::fs::read(&file)
            .ok()
            .and_then(|b| serde_json::from_slice(&b).ok())
            .unwrap_or_default();
        let map = raw
            .into_iter()
            .filter_map(|(id, value)| match value.as_str() {
                "like" => Some((id, SongRating::Like)),
                "dislike" => Some((id, SongRating::Dislike)),
                _ => None,
            })
            .collect();
        Self {
            file,
            map: Mutex::new(map),
        }
    }

    pub fn get(&self, video_id: &str) -> SongRating {
        self.map
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .get(video_id)
            .copied()
            .unwrap_or(SongRating::None)
    }

    pub fn set(&self, video_id: &str, rating: SongRating) {
        let mut map = self.map.lock().unwrap_or_else(|e| e.into_inner());
        match rating {
            SongRating::None => {
                map.remove(video_id);
            }
            _ => {
                map.insert(video_id.to_owned(), rating);
            }
        }
        let wire: BTreeMap<&String, &str> = map
            .iter()
            .map(|(id, value)| {
                let word = match value {
                    SongRating::Like => "like",
                    SongRating::Dislike => "dislike",
                    SongRating::None => "none",
                };
                (id, word)
            })
            .collect();
        if let Some(parent) = self.file.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        if let Ok(bytes) = serde_json::to_vec(&wire) {
            let tmp = self.file.with_extension("json.tmp");
            if std::fs::write(&tmp, &bytes).is_ok() {
                let _ = std::fs::rename(&tmp, &self.file);
            }
        }
    }

    pub fn liked_ids(&self) -> Vec<String> {
        self.map
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .iter()
            .filter(|(_, rating)| **rating == SongRating::Like)
            .map(|(id, _)| id.clone())
            .collect()
    }
}

impl std::fmt::Debug for RatingStore {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("RatingStore").field("file", &self.file).finish()
    }
}
