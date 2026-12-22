//! Saves a playlist's track metadata in its original order as CSV or JSON.
//!
//! Ported from upstream `ytm-rs/src/playlist_export.rs`; Android gets the text back
//! through UniFFI and shares it with the system share sheet instead of a desktop
//! file dialog.

use serde::Serialize;

use crate::ffi::types::{CollectionDetail, Track};

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Row {
    position: usize,
    title: String,
    artists: Vec<String>,
    album: Option<String>,
    duration_seconds: Option<u32>,
    video_id: String,
    url: String,
}

fn artists_of(track: &Track) -> Vec<String> {
    track
        .artist
        .split(", ")
        .map(|s| s.trim().to_owned())
        .filter(|s| !s.is_empty())
        .collect()
}

fn rows(tracks: &[Track]) -> Vec<Row> {
    tracks
        .iter()
        .enumerate()
        .map(|(index, track)| Row {
            position: index + 1,
            title: track.title.clone(),
            artists: artists_of(track),
            album: track.album.clone(),
            duration_seconds: track.duration_secs,
            video_id: track.video_id.clone(),
            url: format!("https://music.youtube.com/watch?v={}", track.video_id),
        })
        .collect()
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct Playlist {
    name: String,
    id: String,
    description: Option<String>,
    track_count: usize,
    tracks: Vec<Row>,
}

/// Strips the browse-id prefix so the export holds the playlist id, like upstream.
fn list_id(id: &str) -> &str {
    id.strip_prefix("VL").unwrap_or(id)
}

/// Whether a spreadsheet would read the cell as a formula (`=SUM(…)`, `+1`, `-2`, `@x`,
/// or one after a tab or line break). A `'` before it keeps it text.
fn formula_like(cell: &str) -> bool {
    cell.starts_with(['=', '+', '-', '@', '\t', '\r', '\n'])
}

/// The whole playlist as pretty JSON (same camelCase fields as upstream).
pub fn export_json(detail: &CollectionDetail) -> String {
    let playlist = Playlist {
        name: detail.title.clone(),
        id: list_id(&detail.id).to_owned(),
        description: detail.description.clone(),
        track_count: detail.tracks.len(),
        tracks: rows(&detail.tracks),
    };
    serde_json::to_string_pretty(&playlist).unwrap_or_else(|_| "{}".to_owned())
}

/// The whole playlist as CSV with a UTF-8 BOM and CRLF rows, matching upstream.
pub fn export_csv(detail: &CollectionDetail) -> String {
    let mut out = String::from("\u{feff}position,title,artists,album,durationSeconds,videoId,url\r\n");
    for row in rows(&detail.tracks) {
        out.push_str(&row.position.to_string());
        let artists = row.artists.join(", ");
        for field in [
            row.title.as_str(),
            artists.as_str(),
            row.album.as_deref().unwrap_or(""),
        ] {
            out.push_str(",\"");
            if formula_like(field) {
                out.push('\'');
            }
            out.push_str(&field.replace('"', "\"\""));
            out.push('"');
        }
        out.push(',');
        if let Some(seconds) = row.duration_seconds {
            out.push_str(&seconds.to_string());
        }
        out.push_str(&format!(
            ",\"{}\",\"{}\"\r\n",
            row.video_id.replace('"', "\"\""),
            row.url.replace('"', "\"\"")
        ));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample() -> CollectionDetail {
        CollectionDetail {
            id: "VLabc".into(),
            kind: crate::ffi::types::CollectionKind::Playlist,
            title: "Mix".into(),
            subtitle: String::new(),
            description: None,
            thumbnail_url: None,
            tracks: vec![Track {
                video_id: "abc".into(),
                title: "東京, \"live\"\nEncore".into(),
                artist: "Björk, Sigur Rós".into(),
                artist_id: None,
                album: None,
                album_id: None,
                duration_secs: Some(125),
                thumbnail_url: None,
                explicit: false,
                is_video: false,
            }],
        }
    }

    #[test]
    fn csv_preserves_unicode_quotes_commas_and_line_breaks() {
        let csv = export_csv(&sample());
        assert_eq!(
            csv,
            concat!(
                "\u{feff}position,title,artists,album,durationSeconds,videoId,url\r\n",
                "1,\"東京, \"\"live\"\"\nEncore\",\"Björk, Sigur Rós\",\"\",125,\"abc\",",
                "\"https://music.youtube.com/watch?v=abc\"\r\n"
            )
        );
    }

    #[test]
    fn json_uses_camel_case_and_strips_vl_prefix() {
        let json = export_json(&sample());
        let v: serde_json::Value = serde_json::from_str(&json).unwrap();
        assert_eq!(v["id"], "abc");
        assert_eq!(v["trackCount"], 1);
        assert_eq!(v["tracks"][0]["videoId"], "abc");
        assert_eq!(v["tracks"][0]["durationSeconds"], 125);
    }
}
