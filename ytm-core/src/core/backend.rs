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
use crate::core::model;
use crate::core::stream_net;
use crate::core::ytm;
use crate::core::ytmapi::Api;
use crate::ffi::types::{
    AudioCodec, AudioQualityPref, Card, LinkTarget, ResolvedAudio, Shelf, ShelfKind, StreamOrigin,
    Track,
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
    visionos_hls: AtomicBool,
    refusals: Refusals,
}

impl Backend {
    pub fn new(api: Arc<Api>, solver: Arc<jsc::Solver>) -> Self {
        Self {
            api,
            solver,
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
        let mut tracks = ytm::search_songs(&self.api, q, auth).await?;
        if tracks.is_empty() {
            tracks = ytm::search_videos(&self.api, q, auth).await?;
        }
        Ok(tracks.into_iter().map(track_to_ffi).collect())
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
                        tried_hls = true;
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
