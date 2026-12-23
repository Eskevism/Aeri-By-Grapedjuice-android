//! Essential backend coordinator for Aeri MVP Phase 1 (Guest Home, Search, Audio Playback).
//!
//! Distilled from upstream `ytm-rs` v0.5.0 `src/backend.rs`:
//! - Manages `Api`, `jsc::Solver`, 10-minute `Refusals` cache, and sticky `visionos_hls` flag.
//! - Resolves guest audio via `VISIONOS` (progressive Opus/AAC), `IOS_PRODUCER` (Made for Kids),
//!   and `VISIONOS_HLS` (AAC-LC `.m3u8` manifest URL for Media3 when progressive hits ~1 MiB 403).

use std::sync::Arc;
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use crate::core::innertube::{self, Refused, Want};
use crate::core::jsc;
use crate::core::lyrics;
use crate::core::model;
use crate::core::sponsorblock;
use crate::core::stream_net;
use crate::core::ytm;
use crate::core::ytmapi::Api;
use crate::ffi::types::{
    ArtistPage, AudioCodec, AudioQualityPref, Card, CollectionDetail, CollectionKind, ExplorePage,
    LibraryPage, LinkTarget, LyricLine, LyricPart, LyricsResult, LyricsSync, MoodItem, ResolvedAudio,
    Shelf, ShelfKind, SkipSegment, SongRating, StreamOrigin, Track,
};

const REFUSAL_KEPT: Duration = Duration::from_secs(10 * 60);

#[derive(Default)]
struct Refusals(Mutex<Vec<(String, StreamOrigin, Instant)>>);

impl Refusals {
    fn add(&self, video_id: &str, origin: StreamOrigin) {
        let now = Instant::now();
        let mut list = self.0.lock().unwrap_or_else(|e| e.into_inner());
        list.retain(|(_, _, at)| now.duration_since(*at) < REFUSAL_KEPT);
        list.push((video_id.to_owned(), origin, now));
    }

    fn has(&self, video_id: &str, origin: StreamOrigin) -> bool {
        let now = Instant::now();
        self.0
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .iter()
            .any(|(id, o, at)| id == video_id && *o == origin && now.duration_since(*at) < REFUSAL_KEPT)
    }
}

pub struct Backend {
    pub api: Arc<Api>,
    pub solver: Arc<jsc::Solver>,
    lyrics_client: lyrics::Client,
    visionos_hls: AtomicBool,
    refusals: Refusals,
}

impl Backend {
    pub fn new(api: Arc<Api>, solver: Arc<jsc::Solver>) -> Self {
        Self {
            api,
            solver,
            lyrics_client: lyrics::Client::new(),
            visionos_hls: AtomicBool::new(false),
            refusals: Refusals::default(),
        }
    }

    pub fn is_visionos_hls_sticky(&self) -> bool {
        self.visionos_hls.load(Ordering::Relaxed)
    }

    pub fn mark_visionos_hls(&self) -> bool {
        !self.visionos_hls.swap(true, Ordering::AcqRel)
    }

    pub fn clear_visionos_hls(&self) {
        self.visionos_hls.store(false, Ordering::Relaxed);
    }

    pub fn mark_stream_refused(&self, video_id: &str, origin: StreamOrigin) {
        self.refusals.add(video_id, origin);
    }

    pub async fn home_shelves(&self) -> anyhow::Result<Vec<Shelf>> {
        let auth = self.api.account().is_some();
        let page = ytm::home(&self.api, None, auth, false).await?;
        Ok(page.shelves.into_iter().map(shelf_to_ffi).collect())
    }

    pub async fn search_tracks(&self, query: &str) -> anyhow::Result<Vec<Track>> {
        let q = query.trim();
        if q.is_empty() {
            return Ok(Vec::new());
        }
        let auth = self.api.account().is_some();
        let tracks = ytm::search_songs(&self.api, q, auth).await?;
        Ok(tracks.into_iter().map(track_to_ffi).collect())
    }

    pub async fn explore_page(&self) -> anyhow::Result<ExplorePage> {
        let auth = self.api.account().is_some();
        let page = ytm::explore(&self.api, auth).await?;
        Ok(ExplorePage {
            moods: page
                .moods
                .into_iter()
                .map(|m| MoodItem {
                    title: m.title,
                    browse_id: m.browse_id,
                    params: m.params,
                    stripe_color: m.stripe_color,
                })
                .collect(),
            shelves: page.shelves.into_iter().map(shelf_to_ffi).collect(),
        })
    }

    pub async fn browse_mood(
        &self,
        browse_id: &str,
        params: Option<&str>,
    ) -> anyhow::Result<Vec<Shelf>> {
        let auth = self.api.account().is_some();
        let shelves = ytm::mood_page(&self.api, browse_id, params, auth).await?;
        Ok(shelves.into_iter().map(shelf_to_ffi).collect())
    }

    pub async fn library_page(&self) -> anyhow::Result<LibraryPage> {
        let auth = self.api.account().is_some();
        let page = ytm::library(&self.api, auth).await?;
        Ok(LibraryPage {
            playlists: page.playlists.into_iter().map(card_to_ffi).collect(),
            albums: page.albums.into_iter().map(card_to_ffi).collect(),
            artists: page.artists.into_iter().map(card_to_ffi).collect(),
        })
    }

    pub async fn open_collection(&self, browse_id: &str) -> anyhow::Result<CollectionDetail> {
        let auth = self.api.account().is_some();
        let detail = ytm::collection(&self.api, browse_id, auth).await?;
        let kind = match detail.kind {
            ytm::CollectionKind::Playlist => CollectionKind::Playlist,
            ytm::CollectionKind::Album => CollectionKind::Album,
            ytm::CollectionKind::Artist => CollectionKind::Artist,
        };
        Ok(CollectionDetail {
            id: detail.id,
            kind,
            title: detail.title,
            subtitle: detail.subtitle,
            description: detail.description,
            thumbnail_url: best_thumb_url(&detail.thumbs, 544),
            tracks: detail.tracks.into_iter().map(track_to_ffi).collect(),
        })
    }

    pub async fn open_artist(&self, browse_id: &str) -> anyhow::Result<ArtistPage> {
        let auth = self.api.account().is_some();
        let page = ytm::artist_page(&self.api, browse_id, auth).await?;
        Ok(ArtistPage {
            id: page.id,
            name: page.name,
            subscribers: page.subscribers,
            description: page.description,
            thumbnail_url: best_thumb_url(&page.thumbs, 720),
            top_songs: page.top_songs.into_iter().map(track_to_ffi).collect(),
            albums: page.albums.into_iter().map(card_to_ffi).collect(),
            singles: page.singles.into_iter().map(card_to_ffi).collect(),
            similar_artists: page.similar_artists.into_iter().map(card_to_ffi).collect(),
        })
    }

    pub async fn find_artist(&self, name: &str) -> anyhow::Result<Option<String>> {
        let auth = self.api.account().is_some();
        ytm::find_artist(&self.api, name, auth).await
    }

    pub async fn fetch_lyrics(
        &self,
        video_id: &str,
        title: &str,
        artist: &str,
        album: Option<&str>,
        duration_secs: Option<u32>,
    ) -> anyhow::Result<Option<LyricsResult>> {
        let bare = lyrics::bare_song_title(title);
        let main = lyrics::main_artist_name(artist);
        let query = lyrics::Query {
            video_id,
            song: title,
            artist,
            album,
            duration: duration_secs,
            bare_song: &bare,
            main_artist: &main,
        };
        let auth = self.api.account().is_some();
        let http = self.api.http();
        let result = self
            .lyrics_client
            .fetch(&http, &query, ytm::lyrics(&self.api, video_id, auth))
            .await?;
        Ok(result.map(lyrics_to_ffi))
    }

    pub async fn skip_segments(&self, video_id: &str) -> anyhow::Result<Vec<SkipSegment>> {
        let http = self.api.http();
        let segs = sponsorblock::segments(&http, video_id).await?;
        Ok(segs
            .into_iter()
            .map(|s| SkipSegment {
                start_ms: (s.start.max(0.0) * 1000.0).round() as u64,
                end_ms: (s.end.max(0.0) * 1000.0).round() as u64,
                video_duration_secs: s.video_duration,
            })
            .collect())
    }

    pub async fn resolve_audio(
        &self,
        video_id: &str,
        pref: AudioQualityPref,
    ) -> anyhow::Result<ResolvedAudio> {
        let want = match pref {
            AudioQualityPref::Play => Want::Play,
            AudioQualityPref::Opus => Want::Opus,
            AudioQualityPref::Aac => Want::Aac,
        };

        // 1. If progressive VISIONOS already hit the ~1 MiB 403 cutoff this session, prefer HLS.
        let mut tried_hls = false;
        if self.is_visionos_hls_sticky() && !self.refusals.has(video_id, StreamOrigin::VisionOsHls)
        {
            tried_hls = true;
            match self.visionos_hls(video_id).await {
                Ok(h) => return Ok(hls_to_ffi(video_id, h)),
                Err(e) if needs_account(&e) => return Err(e),
                Err(e) => {
                    log::warn!("HLS stream failed for {video_id} ({e:#}); trying progressive");
                }
            }
        }

        // 2. Standard guest path: VISIONOS progressive (Opus 251 -> AAC 140 -> HE-AAC 139).
        if !self.refusals.has(video_id, StreamOrigin::VisionOs) {
            match self.visionos_stream(video_id, want).await {
                Ok(s) => return Ok(stream_to_ffi(video_id, s, innertube::UA, StreamOrigin::VisionOs)),
                Err(e) if needs_account(&e) => {
                    anyhow::bail!("Lagu ini memerlukan akun Google/Premium: {e}");
                }
                Err(e) if not_available(&e) => {
                    // Try IOS_PRODUCER (Made for Kids songs refused by VISIONOS).
                    if !self.refusals.has(video_id, StreamOrigin::IosProducer) {
                        let vd = self.api.visitor_data(false).await?;
                        match innertube::ios_producer_audio_stream(&self.api.http(), video_id, &vd)
                            .await
                        {
                            Ok(s) => {
                                log::info!("{video_id}: visionOS refused ({e}); iOS Producer plays it");
                                return Ok(stream_to_ffi(
                                    video_id,
                                    s,
                                    innertube::IOS_PRODUCER_UA,
                                    StreamOrigin::IosProducer,
                                ));
                            }
                            Err(ios) => {
                                log::info!("{video_id}: iOS Producer refused too ({ios:#})");
                            }
                        }
                    }
                    return Err(e);
                }
                Err(e) => {
                    log::warn!("visionOS progressive failed for {video_id}: {e:#}");
                    if !tried_hls && !self.refusals.has(video_id, StreamOrigin::VisionOsHls) {
                        if let Ok(h) = self.visionos_hls(video_id).await {
                            return Ok(hls_to_ffi(video_id, h));
                        }
                    }
                    return Err(e);
                }
            }
        }

        // 3. Fallback when VISIONOS progressive is temporarily refused.
        if !tried_hls && !self.refusals.has(video_id, StreamOrigin::VisionOsHls) {
            if let Ok(h) = self.visionos_hls(video_id).await {
                return Ok(hls_to_ffi(video_id, h));
            }
        }
        if !self.refusals.has(video_id, StreamOrigin::IosProducer) {
            let vd = self.api.visitor_data(false).await?;
            let s = innertube::ios_producer_audio_stream(&self.api.http(), video_id, &vd).await?;
            return Ok(stream_to_ffi(
                video_id,
                s,
                innertube::IOS_PRODUCER_UA,
                StreamOrigin::IosProducer,
            ));
        }
        anyhow::bail!("Stream ditolak sementara oleh YouTube Music. Coba lagi nanti.")
    }

    async fn visionos_stream(&self, video_id: &str, want: Want) -> anyhow::Result<innertube::Stream> {
        let http = self.api.http();
        let vd = self.api.visitor_data(false).await?;
        match innertube::audio_stream(&http, video_id, &vd, want).await {
            Ok(s) => Ok(s),
            Err(e) if needs_account(&e) || not_available(&e) => Err(e),
            Err(e) => {
                log::info!("visionOS stream failed ({e:#}); retrying with fresh visitorData");
                let vd = self.api.visitor_data(true).await?;
                innertube::audio_stream(&http, video_id, &vd, want).await
            }
        }
    }

    async fn visionos_hls(&self, video_id: &str) -> anyhow::Result<innertube::HlsManifest> {
        let http = self.api.http();
        let vd = self.api.visitor_data(false).await?;
        match innertube::hls_audio(&http, video_id, &vd).await {
            Ok(h) => Ok(h),
            Err(e) if needs_account(&e) || not_available(&e) => Err(e),
            Err(e) => {
                log::info!("visionOS HLS failed ({e:#}); retrying with fresh visitorData");
                let vd = self.api.visitor_data(true).await?;
                innertube::hls_audio(&http, video_id, &vd).await
            }
        }
    }

    /// Resolves a pasted link from another music service by looking up its title
    /// (oEmbed / public metadata API) and searching YouTube Music for it.
    pub async fn resolve_external_link(
        &self,
        service: &str,
        kind: &str,
        url: &str,
    ) -> anyhow::Result<Vec<Track>> {
        let http = self.api.http();
        let ua = crate::core::webmusic::UA;
        let query = match service.to_ascii_lowercase().as_str() {
            "spotify" => {
                check_url(url, "open.spotify.com", &["open.spotify.com", "play.spotify.com"])?;
                let encoded: String = url::form_urlencoded::byte_serialize(url.as_bytes()).collect();
                let v: serde_json::Value = http
                    .get(format!("https://open.spotify.com/oembed?url={encoded}"))
                    .header(reqwest::header::USER_AGENT, ua)
                    .timeout(Duration::from_secs(10))
                    .send()
                    .await?
                    .error_for_status()?
                    .json()
                    .await?;
                let title = v["title"].as_str().unwrap_or_default().trim();
                let author = v["author_name"].as_str().unwrap_or_default().trim();
                if title.is_empty() {
                    anyhow::bail!("Judul tautan Spotify tidak dapat dibaca.");
                }
                format!("{title} {author}").trim().to_owned()
            }
            "deezer" => {
                check_url(url, "deezer.com", &["deezer.com", "www.deezer.com"] )?;
                let id = url
                    .split('?')
                    .next()
                    .unwrap_or_default()
                    .rsplit('/')
                    .find(|s| !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit()))
                    .ok_or_else(|| anyhow::anyhow!("ID tautan Deezer tidak valid."))?;
                let kind_path = match kind {
                    "album" | "playlist" | "artist" => kind,
                    _ => "track",
                };
                let v: serde_json::Value = http
                    .get(format!("https://api.deezer.com/{kind_path}/{id}"))
                    .timeout(Duration::from_secs(10))
                    .send()
                    .await?
                    .error_for_status()?
                    .json()
                    .await?;
                let title = v["title"].as_str().unwrap_or_default().trim();
                let artist = v["artist"]["name"].as_str().unwrap_or_default().trim();
                if title.is_empty() {
                    anyhow::bail!("Judul tautan Deezer tidak dapat dibaca.");
                }
                format!("{title} {artist}").trim().to_owned()
            }
            "tidal" | "soundcloud" | "apple music" | "bandcamp" => {
                let host = url::Url::parse(url)
                    .ok()
                    .and_then(|u| u.host_str().map(str::to_owned))
                    .unwrap_or_default();
                anyhow::ensure!(
                    url.starts_with("https://") && !host.is_empty(),
                    "Tautan tidak valid"
                );
                let html = http
                    .get(url)
                    .header(reqwest::header::USER_AGENT, ua)
                    .timeout(Duration::from_secs(12))
                    .send()
                    .await?
                    .error_for_status()?
                    .text()
                    .await?;
                let mut title = meta_content(&html, "og:title")
                    .or_else(|| meta_content(&html, "twitter:title"))
                    .unwrap_or_default();
                if let Some(desc) = meta_content(&html, "og:description") {
                    if !title.is_empty() && !title.to_lowercase().contains(&desc.to_lowercase()) {
                        title.push(' ');
                        title.push_str(&desc);
                    }
                }
                if title.trim().is_empty() {
                    anyhow::bail!("Judul halaman musik tidak dapat dibaca.");
                }
                title.trim().to_owned()
            }
            _ => anyhow::bail!("Layanan musik belum didukung: {service}"),
        };
        let tracks = self.search_tracks(&query).await?;
        anyhow::ensure!(
            !tracks.is_empty(),
            "Tidak ada hasil YouTube Music untuk tautan ini."
        );
        Ok(tracks)
    }

    /// Related songs, radio mix, and recommendations for a playing song.
    pub async fn related_shelves(&self, video_id: &str) -> anyhow::Result<Vec<Shelf>> {
        let auth = self.api.account().is_some();
        let shelves = ytm::related(&self.api, video_id, auth).await?;
        Ok(shelves.into_iter().map(shelf_to_ffi).collect())
    }

    /// Syncs a rating to YouTube Music for signed-in accounts. Guest accounts keep
    /// the rating locally only.
    pub async fn set_rating(&self, video_id: &str, rating: SongRating) -> anyhow::Result<()> {
        if self.api.account().is_none() {
            return Ok(());
        }
        let word = match rating {
            SongRating::Like => "LIKE",
            SongRating::Dislike => "DISLIKE",
            SongRating::None => "INDIFFERENT",
        };
        self.api
            .call(
                "like/like",
                serde_json::json!({ "target": { "videoId": video_id }, "rating": word }),
                true,
            )
            .await?;
        Ok(())
    }
}

fn check_url(url: &str, suffix: &str, allowed: &[&str]) -> anyhow::Result<()> {
    let parsed = url::Url::parse(url)?;
    let host = parsed.host_str().unwrap_or_default().to_ascii_lowercase();
    let ok = parsed.scheme() == "https"
        && (allowed.contains(&host.as_str()) || host == suffix || host.ends_with(&format!(".{suffix}")));
    anyhow::ensure!(ok, "Tautan tidak valid");
    Ok(())
}

fn meta_content(html: &str, property: &str) -> Option<String> {
    let needle = format!("{property}\"");
    let mut from = 0usize;
    while let Some(rel) = html[from..].find("<meta") {
        let start = from + rel;
        let end = html[start..].find('>')? + start;
        let tag = &html[start..end];
        if tag.contains(&needle) {
            let c = tag.find("content=")? + "content=".len();
            let rest = tag[c..].trim_start();
            let quote = rest.chars().next()?;
            let value = rest[quote.len_utf8()..].split(quote).next()?;
            let cleaned = value
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'");
            if !cleaned.trim().is_empty() {
                return Some(cleaned);
            }
        }
        from = end;
    }
    None
}

fn needs_account(e: &anyhow::Error) -> bool {
    let msg = e.to_string();
    msg.contains("LOGIN_REQUIRED") || msg.contains("Premium")
}

fn not_available(e: &anyhow::Error) -> bool {
    e.downcast_ref::<Refused>()
        .is_some_and(|r| matches!(r.status.as_str(), "ERROR" | "UNPLAYABLE"))
}

fn stream_to_ffi(
    video_id: &str,
    s: innertube::Stream,
    user_agent: &str,
    origin: StreamOrigin,
) -> ResolvedAudio {
    let bitrate_bps = s
        .bitrate
        .map(|b| b.min(u32::MAX as u64) as u32)
        .unwrap_or_else(|| {
            if s.duration_ms > 0 && s.size > 0 {
                ((s.size * 8000) / s.duration_ms).min(u32::MAX as u64) as u32
            } else {
                0
            }
        });
    let expires_at_secs = stream_net::expires_at_secs(&s.url);
    ResolvedAudio {
        video_id: video_id.to_owned(),
        url: s.url,
        user_agent: user_agent.to_owned(),
        mime_type: s.mime_type,
        codec: if s.opus {
            AudioCodec::Opus
        } else {
            AudioCodec::Aac
        },
        bitrate_bps,
        origin,
        is_hls: false,
        loudness_db: s.loudness_db,
        expires_at_secs,
    }
}

fn hls_to_ffi(video_id: &str, h: innertube::HlsManifest) -> ResolvedAudio {
    let expires_at_secs = stream_net::expires_at_secs(&h.playlist_url);
    ResolvedAudio {
        video_id: video_id.to_owned(),
        url: h.playlist_url,
        user_agent: innertube::UA.to_owned(),
        mime_type: "application/x-mpegURL".to_owned(),
        codec: AudioCodec::Aac,
        bitrate_bps: h.bitrate.unwrap_or(128_000).min(u32::MAX as u64) as u32,
        origin: StreamOrigin::VisionOsHls,
        is_hls: true,
        loudness_db: h.loudness_db,
        expires_at_secs,
    }
}

fn best_thumb_url(thumbs: &[model::Thumb], px: u32) -> Option<String> {
    model::pick(thumbs, px).map(|u| model::sized(u, px))
}

fn track_to_ffi(t: model::Track) -> Track {
    let artist = t.artist_line();
    let artist_id = t.first_artist_id().map(str::to_owned);
    let album = t.album.as_ref().map(|a| a.name.clone());
    let album_id = t.album.as_ref().and_then(|a| a.id.clone());
    let thumbnail_url = best_thumb_url(&t.thumbs, 360);
    let is_video = t.has_video();
    Track {
        video_id: t.id,
        title: t.title,
        artist,
        artist_id,
        album,
        album_id,
        duration_secs: t.duration,
        thumbnail_url,
        explicit: t.explicit,
        is_video,
    }
}

fn card_to_ffi(c: model::Card) -> Card {
    let thumbnail_url = best_thumb_url(&c.thumbs, 360);
    let (video_id, target) = match c.target {
        model::Target::Song(t) => (Some(t.id), None),
        model::Target::Album(browse_id) => (None, Some(LinkTarget::Album { browse_id })),
        model::Target::Artist(browse_id) => (None, Some(LinkTarget::Artist { browse_id })),
        model::Target::Playlist(playlist_id) => {
            (None, Some(LinkTarget::Playlist { playlist_id }))
        }
    };
    Card {
        title: c.title,
        subtitle: c.subtitle,
        thumbnail_url,
        video_id,
        target,
    }
}

fn shelf_to_ffi(s: model::Shelf) -> Shelf {
    match s.kind {
        model::ShelfKind::Songs { tracks, .. } => Shelf {
            title: s.title,
            kind: ShelfKind::QuickPicks,
            cards: Vec::new(),
            tracks: tracks.into_iter().map(track_to_ffi).collect(),
        },
        model::ShelfKind::Cards(cards) => Shelf {
            title: s.title,
            kind: if s.speed_dial {
                ShelfKind::QuickPicks
            } else {
                ShelfKind::Carousel
            },
            cards: cards.into_iter().map(card_to_ffi).collect(),
            tracks: Vec::new(),
        },
    }
}

fn lyrics_to_ffi(l: lyrics::Lyrics) -> LyricsResult {
    let sync = match l.sync {
        lyrics::Sync::None => LyricsSync::None,
        lyrics::Sync::Line => LyricsSync::Line,
        lyrics::Sync::Word => LyricsSync::Word,
    };
    let starts: Vec<i32> = l.lines.iter().map(|line| line.start).collect();
    let lines = l
        .lines
        .into_iter()
        .enumerate()
        .map(|(i, line)| {
            let end_ms = line.end();
            let text = line.display_text();
            let mut parts: Vec<LyricPart> = line
                .parts
                .iter()
                .map(|p| LyricPart {
                    start_ms: p.start,
                    end_ms: p.start.saturating_add(p.dur.max(0)),
                    text: p.text.clone(),
                    background: p.bg,
                })
                .collect();
            if !line.instrumental && sync != LyricsSync::None && !text.is_empty() {
                let joined: String = parts
                    .iter()
                    .map(|p| p.text.as_str())
                    .collect::<String>()
                    .split_whitespace()
                    .collect::<Vec<_>>()
                    .join(" ");
                if parts.is_empty() || joined != text {
                    // Line-synced lyrics (or parts that do not cover the shown text):
                    // share the line's time between its words by character length.
                    let dur = if line.dur > 0 {
                        line.dur
                    } else {
                        starts
                            .get(i + 1)
                            .map(|next| next - line.start)
                            .filter(|d| *d > 0)
                            .unwrap_or_else(|| {
                                (text.split_whitespace().count() as i32 * 400).max(800)
                            })
                    };
                    parts = spread_parts(&text, line.start, dur);
                }
            } else {
                parts.clear();
            }
            LyricLine {
                start_ms: line.start,
                end_ms,
                text,
                instrumental: line.instrumental,
                parts,
            }
        })
        .collect();
    LyricsResult {
        provider_name: l.provider.name().to_owned(),
        sync,
        lines,
        songwriters: l.songwriters,
    }
}

/// Splits a line's text into word parts across `start..start+dur`, weighted by the
/// characters of each word (spaces stay with the word before them, as upstream does).
fn spread_parts(text: &str, start: i32, dur: i32) -> Vec<LyricPart> {
    let mut words: Vec<String> = Vec::new();
    for w in text.split_inclusive(char::is_whitespace) {
        match words.last_mut() {
            Some(last) if w.trim().is_empty() || last.trim().is_empty() => last.push_str(w),
            _ => words.push(w.to_owned()),
        }
    }
    let weight = |w: &str| w.trim().chars().count() as i64;
    let total = words.iter().map(|w| weight(w)).sum::<i64>().max(1);
    let at = |done: i64| start + ((i64::from(dur.max(0)) * done) / total) as i32;
    let mut done = 0i64;
    words
        .into_iter()
        .map(|w| {
            let from = at(done);
            done += weight(&w);
            let to = at(done).max(from);
            LyricPart {
                start_ms: from,
                end_ms: to,
                text: w,
                background: false,
            }
        })
        .collect()
}
