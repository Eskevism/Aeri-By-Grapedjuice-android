//! Link parser shared by the Android UI (`parse_link`) and the backend
//! (`resolve_external_link`).
//!
//! Supports YouTube / YouTube Music links (songs, albums, playlists, artists, handles)
//! and links from other music services (Spotify, Deezer, Tidal, SoundCloud, Apple Music,
//! Bandcamp). External links become an async metadata lookup + YouTube Music search in
//! `Backend::resolve_external_link`, or a direct search when the URL already carries the
//! song title (Apple Music, SoundCloud, Bandcamp).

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
    /// External link whose title is already in the URL: search YouTube Music for it.
    Search { query: String, service: String },
    /// External link that needs a metadata lookup before searching YouTube Music.
    External {
        service: String,
        kind: String,
        url: String,
    },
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
            Link::Search { query, service } => ParsedLink::Search { query, service },
            Link::External {
                service,
                kind,
                url,
            } => ParsedLink::External {
                service,
                kind,
                url,
            },
        }
    }
}

/// The first supported music link in `text`.
pub fn parse(text: &str) -> Option<Link> {
    text.split_whitespace().find_map(parse_one)
}

fn parse_one(word: &str) -> Option<Link> {
    let word = word.trim_matches(['<', '>', '(', ')', '"', '\'', ',', '.', '!', ';']);
    // Spotify URI: spotify:track:ID
    if let Some(rest) = word.strip_prefix("spotify:") {
        let mut parts = rest.split(':');
        let kind = parts.next()?;
        let id = parts.next()?;
        if matches!(kind, "track" | "album" | "playlist" | "artist") && is_id(id) {
            return Some(Link::External {
                service: "spotify".to_owned(),
                kind: kind.to_owned(),
                url: format!("https://open.spotify.com/{kind}/{id}"),
            });
        }
        return None;
    }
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
        _ => external_link(host, address, query),
    }
}

fn path_segments(address: &str) -> Vec<&str> {
    address
        .split('/')
        .skip(1)
        .filter(|s| !s.is_empty())
        .collect()
}

fn host_ends(host: &str, suffix: &str) -> bool {
    host == suffix || host.ends_with(&format!(".{suffix}"))
}

fn external_link(host: &str, address: &str, query: &str) -> Option<Link> {
    let segments = path_segments(address);
    if host == "open.spotify.com" || host == "play.spotify.com" {
        let kind = *segments.first()?;
        let id = segments.get(1)?.split('?').next()?;
        if matches!(kind, "track" | "album" | "playlist" | "artist") && is_id(id) {
            return Some(Link::External {
                service: "spotify".to_owned(),
                kind: kind.to_owned(),
                url: format!("https://open.spotify.com/{kind}/{id}"),
            });
        }
        return None;
    }
    if host_ends(host, "deezer.com") {
        let (kind, id) = kind_and_id(&segments, |s| s.bytes().all(|b| b.is_ascii_digit()))?;
        return Some(Link::External {
            service: "deezer".to_owned(),
            kind: kind.to_owned(),
            url: format!("https://www.deezer.com/{kind}/{id}"),
        });
    }
    if host == "listen.tidal.com" || host_ends(host, "tidal.com") {
        if let Some((kind, id)) = kind_and_id(&segments, |s| s.bytes().all(|b| b.is_ascii_digit())) {
            return Some(Link::External {
                service: "tidal".to_owned(),
                kind: kind.to_owned(),
                url: format!("https://listen.tidal.com/{kind}/{id}"),
            });
        }
        if let Some(kind) = segments.first().copied().filter(|k| {
            matches!(*k, "track" | "album" | "playlist" | "artist" | "video")
        }) {
            return Some(Link::External {
                service: "tidal".to_owned(),
                kind: kind.to_owned(),
                url: format!("https://{host}{address}"),
            });
        }
        return None;
    }
    if host == "on.soundcloud.com" {
        return None;
    }
    if host_ends(host, "soundcloud.com") {
        let words: Vec<&str> = segments
            .iter()
            .filter(|s| !matches!(**s, "discover" | "you" | "stream" | "sets" | "likes" | "tracks" | "popular"))
            .take(2)
            .copied()
            .collect();
        if words.is_empty() {
            return None;
        }
        let q = words
            .iter()
            .map(|s| s.replace('-', " "))
            .collect::<Vec<_>>()
            .join(" ");
        return (!q.trim().is_empty()).then(|| Link::Search {
            query: q,
            service: "SoundCloud".to_owned(),
        });
    }
    if host_ends(host, "music.apple.com") || host_ends(host, "itunes.apple.com") {
        let kind_pos = segments
            .iter()
            .position(|s| matches!(*s, "album" | "song" | "playlist" | "artist" | "music-video"));
        if let Some(pos) = kind_pos {
            let slug = segments.get(pos + 1).copied().unwrap_or("");
            let mut words: Vec<String> = slug
                .split('-')
                .filter(|w| !w.is_empty() && !w.chars().all(|c| c.is_ascii_digit()))
                .map(str::to_owned)
                .collect();
            if slug.is_empty() {
                if let Some(song_id) = query.split('&').find_map(|p| p.strip_prefix("i=")) {
                    words.push(song_id.to_owned());
                }
            }
            let q = words.join(" ");
            if !q.trim().is_empty() {
                return Some(Link::Search {
                    query: q,
                    service: "Apple Music".to_owned(),
                });
            }
        }
        return None;
    }
    if host_ends(host, "bandcamp.com") {
        let artist = host.strip_suffix(".bandcamp.com").unwrap_or(host);
        let slug = segments.get(1).copied().unwrap_or("");
        let q = format!("{artist} {}", slug.replace('-', " "));
        if !q.trim().is_empty() {
            return Some(Link::Search {
                query: q.trim().to_owned(),
                service: "Bandcamp".to_owned(),
            });
        }
        return None;
    }
    None
}

fn kind_and_id<'a>(
    segments: &[&'a str],
    is_number: impl Fn(&str) -> bool,
) -> Option<(&'a str, &'a str)> {
    for pair in segments.windows(2) {
        if matches!(pair[0], "track" | "album" | "playlist" | "artist" | "video") && is_number(pair[1])
        {
            return Some((pair[0], pair[1]));
        }
    }
    None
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
            total = total
                .checked_add(n.parse::<u32>().ok()?.checked_mul(scale)?)?;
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
        assert_eq!(
            parse("https://youtube.com.evil.example/watch?v=lYBUbBu4W08"),
            None
        );
    }

    #[test]
    fn parses_other_music_services() {
        assert!(matches!(
            parse("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT"),
            Some(Link::External { kind, .. }) if kind == "track"
        ));
        assert!(matches!(
            parse("spotify:album:1DFixLWuPkv3KT3TnV35m3"),
            Some(Link::External { kind, .. }) if kind == "album"
        ));
        assert!(matches!(
            parse("https://www.deezer.com/track/3135556"),
            Some(Link::External { service, kind, .. }) if service == "deezer" && kind == "track"
        ));
        assert!(matches!(
            parse("https://music.apple.com/us/album/random-access-memories/617154241"),
            Some(Link::Search { query, .. }) if query.contains("random access memories")
        ));
        assert!(matches!(
            parse("https://soundcloud.com/forss/flickermood"),
            Some(Link::Search { query, .. }) if query.contains("flickermood")
        ));
    }
}
