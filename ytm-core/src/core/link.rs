//! Links to YouTube Music and YouTube parsed inside `ytm-core`.
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/link.rs`:
//! - Dropped `egui::Event` (`pasted`).
//! - Deferred Jam (`deeplink`), shared theme (`themes_site`), and `elsewhere` (Spotify)
//!   links to Phase 2.

use crate::ffi::types::{LinkTarget, ParsedLink};

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Target {
    Album(String),
    Artist(String),
    Playlist(String),
}

impl From<Target> for LinkTarget {
    fn from(value: Target) -> Self {
        match value {
            Target::Album(browse_id) => LinkTarget::Album { browse_id },
            Target::Artist(browse_id) => LinkTarget::Artist { browse_id },
            Target::Playlist(playlist_id) => LinkTarget::Playlist { playlist_id },
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Link {
    /// A song or video, perhaps as one of a playlist's; `start`: seconds offset.
    Song {
        id: String,
        list: Option<String>,
        start: Option<u32>,
    },
    Page(Target),
    /// Only YouTube Music knows what this address stands for (`ytm::resolve`).
    Resolve(String),
}

impl From<Link> for ParsedLink {
    fn from(value: Link) -> Self {
        match value {
            Link::Song { id, list, start } => ParsedLink::Song {
                id,
                list,
                start_secs: start,
            },
            Link::Page(target) => ParsedLink::Page {
                target: target.into(),
            },
            Link::Resolve(url) => ParsedLink::Resolve { url },
        }
    }
}

/// The first supported YouTube/YouTube Music link in `text`.
pub fn parse(text: &str) -> Option<Link> {
    text.split_whitespace().find_map(parse_one)
}

fn parse_one(word: &str) -> Option<Link> {
    let word = word.trim_matches(['<', '>', '(', ')', '"', '\'', ',', '.', '!', ';']);
    let rest = match word.split_once("://") {
        Some((scheme, rest)) => {
            (scheme.eq_ignore_ascii_case("https") || scheme.eq_ignore_ascii_case("http"))
                .then_some(rest)?
        }
        None => word,
    };
    let rest = rest.split('#').next()?;
    let (address, query) = rest.split_once('?').unwrap_or((rest, ""));
    let (host, path) = address.split_once('/')?;
    let host = host.to_ascii_lowercase();
    let host = host
        .strip_prefix("www.")
        .or_else(|| host.strip_prefix("m."))
        .unwrap_or(&host);
    let mut path = path.split('/');
    let (first, second) = (path.next()?, path.next().unwrap_or(""));
    let param = |name: &str| {
        query
            .split('&')
            .find_map(|p| p.strip_prefix(name)?.strip_prefix('='))
    };
    let list = param("list").filter(|id| is_id(id));
    let start = param("t").and_then(seconds);
    match (host, first) {
        ("youtu.be", id) => song(id, list, start),
        ("youtube.com" | "music.youtube.com", "watch") if param("v").is_some() => {
            song(param("v")?, list, start)
        }
        ("youtube.com" | "music.youtube.com", "watch" | "playlist") => list.map(playlist),
        ("youtube.com" | "music.youtube.com", "shorts" | "live" | "embed") => {
            song(second, None, start)
        }
        ("youtube.com" | "music.youtube.com", "browse" | "channel") => {
            page(second).map(Link::Page)
        }
        ("youtube.com" | "music.youtube.com", handle)
            if handle.len() > 1 && handle.starts_with('@') =>
        {
            Some(Link::Resolve(format!("https://music.youtube.com/{handle}")))
        }
        _ => None,
    }
}

/// The page of a browse id.
pub fn page(id: &str) -> Option<Target> {
    if !is_id(id) {
        return None;
    }
    let owned = id.to_owned();
    match id {
        _ if id.starts_with("MPRE") => Some(Target::Album(owned)),
        _ if id.starts_with("UC") => Some(Target::Artist(owned)),
        _ if id.starts_with("MPSP") => Some(Target::Playlist(owned)),
        _ => id
            .strip_prefix("VL")
            .map(|list| Target::Playlist(list.to_owned())),
    }
}

/// What a playlist's id is a link to.
pub fn playlist(id: &str) -> Link {
    if id.starts_with("OLAK5uy_") {
        return Link::Resolve(format!("https://music.youtube.com/playlist?list={id}"));
    }
    Link::Page(Target::Playlist(
        id.strip_prefix("VL").unwrap_or(id).to_owned(),
    ))
}

/// A link's start time: `90`, `90s`, `1m30s`, `1h2m3s`.
fn seconds(t: &str) -> Option<u32> {
    let (mut rest, mut total) = (t, 0u32);
    for (unit, scale) in [('h', 3600), ('m', 60), ('s', 1)] {
        if let Some((n, after)) = rest.split_once(unit) {
            total = total.checked_add(n.parse::<u32>().ok()?.checked_mul(scale)?)?;
            rest = after;
        }
    }
    if !rest.is_empty() {
        total = total.checked_add(rest.parse().ok()?)?;
    }
    (total > 0).then_some(total)
}

fn song(id: &str, list: Option<&str>, start: Option<u32>) -> Option<Link> {
    let list = list.filter(|l| {
        ["PL", "OLAK5uy_", "RDCLAK5uy_"]
            .iter()
            .any(|kind| l.starts_with(kind))
    });
    (id.len() == 11 && is_id(id)).then(|| Link::Song {
        id: id.to_owned(),
        list: list.map(str::to_owned),
        start,
    })
}

fn is_id(s: &str) -> bool {
    !s.is_empty()
        && s.bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_songs_pages_and_start_times() {
        assert_eq!(
            parse("https://music.youtube.com/watch?v=lYBUbBu4W08&list=PLabc_-1&t=1m30s"),
            Some(Link::Song {
                id: "lYBUbBu4W08".into(),
                list: Some("PLabc_-1".into()),
                start: Some(90),
            })
        );
        assert_eq!(
            parse("https://music.youtube.com/browse/MPREb_abc"),
            Some(Link::Page(Target::Album("MPREb_abc".into())))
        );
        assert_eq!(
            parse("https://www.youtube.com/@RickAstleyYT/videos"),
            Some(Link::Resolve("https://music.youtube.com/@RickAstleyYT".into()))
        );
        assert_eq!(parse("https://youtube.com.evil.example/watch?v=lYBUbBu4W08"), None);
    }
}
