//! App-side data types, parsed from YouTube Music's responses in `ytm.rs`.
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/model.rs` with `egui::Rect` replaced
//! by a plain `CropRect` record suitable for UniFFI/Android.

use crate::core::locale;
use crate::ffi::types::CropRect;

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub struct Thumb {
    pub url: String,
    pub width: u32,
    pub height: u32,
}

impl Thumb {
    /// UV rect that shows a centred square of this image, trimming the letterboxing of
    /// 4:3 video thumbnails and the sides of 16:9 ones.
    pub fn square_crop(&self) -> CropRect {
        let ratio = if self.height > 0 {
            self.width as f32 / self.height as f32
        } else {
            1.0
        };
        if ratio > 1.6 {
            let w = 1.0 / ratio;
            CropRect {
                left: 0.5 - w / 2.0,
                top: 0.0,
                right: 0.5 + w / 2.0,
                bottom: 1.0,
            }
        } else if ratio > 1.2 {
            // 16:9 picture inside a 4:3 frame: content is the middle 75% vertically.
            let w = 0.75 / ratio;
            CropRect {
                left: 0.5 - w / 2.0,
                top: 0.125,
                right: 0.5 + w / 2.0,
                bottom: 0.875,
            }
        } else {
            CropRect {
                left: 0.0,
                top: 0.0,
                right: 1.0,
                bottom: 1.0,
            }
        }
    }

    /// UV rect of the centered 16:9 part of an image `width × height` pixels.
    pub fn wide_crop_for(width: u32, height: u32) -> CropRect {
        const TARGET: f32 = 16.0 / 9.0;
        let ratio = if width > 0 && height > 0 {
            width as f32 / height as f32
        } else {
            TARGET
        };
        if ratio > TARGET {
            let w = TARGET / ratio;
            CropRect {
                left: 0.5 - w / 2.0,
                top: 0.0,
                right: 0.5 + w / 2.0,
                bottom: 1.0,
            }
        } else {
            let h = ratio / TARGET;
            CropRect {
                left: 0.0,
                top: 0.5 - h / 2.0,
                right: 1.0,
                bottom: 0.5 + h / 2.0,
            }
        }
    }

    pub fn wide_crop(&self) -> CropRect {
        Self::wide_crop_for(self.width, self.height)
    }
}

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub struct Link {
    pub name: String,
    /// Browse id (artist channel / album) when the name is clickable.
    pub id: Option<String>,
}

#[derive(Clone, Debug, Default, PartialEq, serde::Serialize, serde::Deserialize)]
pub struct Track {
    pub id: String,
    pub title: String,
    pub artists: Vec<Link>,
    pub album: Option<Link>,
    /// Seconds; unknown for some home-feed items until playback reports it.
    pub duration: Option<u32>,
    pub thumbs: Vec<Thumb>,
    pub track_nr: Option<u16>,
    /// Play count, as YouTube Music shows it on artist pages and in search.
    pub plays: Option<u64>,
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub music_video: bool,
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub video: bool,
    #[serde(default, skip_serializing_if = "std::ops::Not::not")]
    pub explicit: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub stands_for: Option<String>,
}

impl Track {
    pub fn artist_line(&self) -> String {
        self.artists
            .iter()
            .map(|a| a.name.as_str())
            .collect::<Vec<_>>()
            .join(", ")
    }

    pub fn has_video(&self) -> bool {
        self.video || self.music_video
    }

    pub fn first_artist_id(&self) -> Option<&str> {
        self.artists.iter().find_map(|a| a.id.as_deref())
    }
}

/// Smallest thumbnail at least `min_px` wide (falls back to the largest).
pub fn pick_thumb(thumbs: &[Thumb], min_px: u32) -> Option<&Thumb> {
    let square_side = |t: &&Thumb| {
        square_crop_px(t.width, t.height).map_or(t.width, |(_, _, side)| side)
    };
    thumbs
        .iter()
        .filter(|t| square_side(t) >= min_px)
        .min_by_key(square_side)
        .or_else(|| thumbs.iter().max_by_key(square_side))
}

/// Square region `(x, y, side)` in pixels matching [`Thumb::square_crop`].
pub fn square_crop_px(w: u32, h: u32) -> Option<(u32, u32, u32)> {
    let ratio = if h > 0 { w as f32 / h as f32 } else { 1.0 };
    let side = if ratio > 1.6 {
        h
    } else if ratio > 1.2 {
        (h as f32 * 0.75) as u32
    } else {
        return None;
    };
    Some(((w - side) / 2, (h - side) / 2, side.max(1)))
}

pub fn pick(thumbs: &[Thumb], min_px: u32) -> Option<&str> {
    pick_thumb(thumbs, min_px).map(|t| t.url.as_str())
}

/// A YouTube video thumbnail's largest size (1280×720), for one listed smaller.
pub fn ytimg_max(url: &str) -> Option<String> {
    let id = url
        .split_once("i.ytimg.com/vi/")?
        .1
        .split('/')
        .next()
        .filter(|id| !id.is_empty())?;
    Some(format!("https://i.ytimg.com/vi/{id}/maxresdefault.jpg"))
}

/// Ask Google's image CDN for a specific size (`=w226-h226…` / `=s120` suffixes).
pub fn sized(url: &str, px: u32) -> String {
    sized_for(url, px, false)
}

/// [`sized`], omitting `-p` square cropping when `wide`.
pub fn sized_for(url: &str, px: u32, wide: bool) -> String {
    if url.contains("googleusercontent.com") || url.contains("ggpht.com") {
        if let Some(i) = url.rfind('=') {
            let crop = !wide && square_crop(&url[i + 1..]);
            return format!(
                "{}=w{px}-h{px}{}-l90-rj",
                &url[..i],
                if crop { "-p" } else { "" }
            );
        }
    }
    url.to_owned()
}

fn square_crop(opts: &str) -> bool {
    let parts: Vec<&str> = opts.split('-').collect();
    if !parts.iter().any(|p| *p == "p" || *p == "c") {
        return false;
    }
    let num = |prefix: char| {
        parts
            .iter()
            .find_map(|p| p.strip_prefix(prefix)?.parse::<u32>().ok())
    };
    parts
        .iter()
        .any(|p| p.strip_prefix('s').is_some_and(|n| n.parse::<u32>().is_ok()))
        || matches!((num('w'), num('h')), (Some(w), Some(h)) if w == h)
}

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub enum Target {
    Song(Track),
    Album(String),
    Playlist(String),
    Artist(String),
}

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub struct Card {
    pub title: String,
    pub subtitle: String,
    pub thumbs: Vec<Thumb>,
    pub target: Target,
    pub round: bool,
    pub links: Vec<Link>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub album: Option<String>,
}

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub enum ShelfKind {
    Cards(Vec<Card>),
    Songs {
        tracks: Vec<Track>,
        rows: usize,
        #[serde(default)]
        episodes: bool,
    },
}

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub struct Shelf {
    pub title: String,
    pub strapline: Option<String>,
    pub strap_thumb: Option<String>,
    #[serde(default)]
    pub own: bool,
    #[serde(default)]
    pub speed_dial: bool,
    pub kind: ShelfKind,
}

pub fn quick_picks(shelves: &[Shelf], hl: &str) -> Option<usize> {
    let rows = |s: &Shelf| matches!(s.kind, ShelfKind::Songs { .. });
    if hl == locale::ENGLISH.hl {
        return shelves.iter().position(|s| s.title == "Quick picks");
    }
    shelves.iter().position(rows)
}

#[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
pub struct Chip {
    pub title: String,
    pub params: Option<String>,
    pub selected: bool,
}
