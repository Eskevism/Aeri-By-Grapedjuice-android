//! Panic-safe UniFFI facade (`CoreHandle`) exposed to Kotlin.
//!
//! Every exported method wraps execution with `std::panic::catch_unwind` because the
//! workspace release profile keeps `panic = "unwind"`.

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU32, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock};

use tokio::runtime::Runtime;

use crate::audio::limiter::Limiter;
use crate::audio::reverb::{Reverb, ReverbParams, RoomSize};
use crate::audio::spectrum::{Bars, BARS, Spectrum};
use crate::audio::tempo::Speed;
use crate::core::backend::Backend;
use crate::core::ytmapi::Api;
use crate::core::{i18n, jsc, link, locale};
use crate::downloads::DownloadStore;
use crate::ffi::callbacks::{EventListener, SecretStore};
use crate::ffi::types::*;
use crate::history::HistoryStore;
use crate::lyrics_cache::LyricsCache;
use crate::offline_playlists::OfflinePlaylists;
use crate::platform::{
    clock::ClockInfo,
    proxy::{BotCheck, HttpConfig},
    vault::Vault,
};
use crate::ratings::RatingStore;

fn to_song_comments(list: Vec<crate::comments::Comment>) -> Vec<SongComment> {
    list.into_iter()
        .map(|c| SongComment {
            author: c.author,
            text: c.text,
            like_count: c.like_count,
            published: c.published,
        })
        .collect()
}

fn catch<T>(f: impl FnOnce() -> Result<T, CoreError>) -> Result<T, CoreError> {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or_else(|payload| {
        let detail = payload
            .downcast_ref::<&str>()
            .map(|s| (*s).to_owned())
            .or_else(|| payload.downcast_ref::<String>().cloned())
            .unwrap_or_else(|| "unknown panic".to_owned());
        log::error!("UniFFI boundary caught panic: {detail}");
        Err(CoreError::Internal { detail })
    })
}

fn map_err(e: anyhow::Error) -> CoreError {
    if e.is::<BotCheck>() {
        CoreError::BotCheck
    } else {
        CoreError::Network {
            detail: format!("{e:#}"),
        }
    }
}

struct SpectrumState {
    rate: u32,
    channels: u16,
    spectrum: Spectrum,
    bars: Bars,
}

impl SpectrumState {
    fn new(rate: u32, channels: u16) -> Self {
        Self {
            rate,
            channels,
            spectrum: Spectrum::new(rate, channels),
            bars: std::array::from_fn(|_| AtomicU32::new(0)),
        }
    }

    fn values(&self) -> Vec<f32> {
        self.bars
            .iter()
            .map(|b| f32::from_bits(b.load(Ordering::Relaxed)))
            .collect()
    }
}

#[derive(uniffi::Object)]
pub struct CoreHandle {
    rt: Runtime,
    vault: Vault,
    listener: Arc<dyn EventListener>,
    backend: Arc<Backend>,
    http_config: RwLock<HttpConfig>,
    locale_state: RwLock<locale::Locale>,
    clock: RwLock<ClockInfo>,
    cookie: Mutex<Option<String>>,
    epoch: AtomicU64,
    lyrics_cache: LyricsCache,
    history: HistoryStore,
    offline: OfflinePlaylists,
    downloads: DownloadStore,
    ratings: RatingStore,
    tempo: Arc<Speed>,
    tempo_semitones: AtomicI32,
    spectrum: Mutex<Option<SpectrumState>>,
    /// The song id and continuation token of the next comments page.
    comments_next: Mutex<Option<(String, String)>>,
}

#[uniffi::export]
impl CoreHandle {
    #[uniffi::constructor]
    pub fn new(
        config: CoreConfig,
        secrets: Box<dyn SecretStore>,
        listener: Box<dyn EventListener>,
    ) -> Result<Arc<Self>, CoreError> {
        crate::init_logging();
        catch(|| {
            let rt = tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .enable_all()
                .thread_name("ytm-rt")
                .build()
                .map_err(|e| CoreError::Internal {
                    detail: format!("failed to start tokio runtime: {e}"),
                })?;

            i18n::init(config.ui_language.as_deref(), &config.system_locales);
            let loc = locale::Locale::from_codes(
                config.content_hl.as_deref(),
                config.content_gl.as_deref(),
            );

            let vault = Vault::new(Arc::from(secrets));
            let listener: Arc<dyn EventListener> = Arc::from(listener);

            let stored_proxy = config.proxy_url.clone().or_else(|| vault.get_proxy());
            let http_config = HttpConfig::from_url(stored_proxy.as_deref()).map_err(|e| {
                CoreError::InvalidArgument {
                    detail: e.to_string(),
                }
            })?;
            let http_client = http_config.build_client().map_err(|e| CoreError::Network {
                detail: format!("failed to build rustls client: {e}"),
            })?;

            let stored_cookie = vault.get_google_session();
            let data_dir = PathBuf::from(&config.data_dir);
            let solver = Arc::new(jsc::Solver::new(&data_dir));
            let clock = ClockInfo::new(config.tz_name, config.utc_offset_minutes);

            let lyrics_cache = LyricsCache::new(
                data_dir.join("lyrics_cache"),
                data_dir.join("lyrics_custom"),
            );
            let history = HistoryStore::new(&data_dir);
            let offline = OfflinePlaylists::new(&data_dir);
            let downloads = DownloadStore::new(&data_dir);
            offline.set_scope(
                if stored_cookie.is_some() { "google" } else { "guest" },
                "default",
            );
            let ratings = RatingStore::new(&data_dir);

            let api = Arc::new(Api::new(
                &data_dir,
                http_client,
                clock.clone(),
                loc,
                stored_cookie.clone(),
            ));
            let backend = Arc::new(Backend::new(api, solver));

            log::info!(
                "ytm-core initialized (version={}, lang={}, hl={}, gl={}, signed_in={})",
                env!("CARGO_PKG_VERSION"),
                i18n::current(),
                loc.hl,
                loc.gl,
                stored_cookie.is_some()
            );

            Ok(Arc::new(Self {
                rt,
                vault,
                listener,
                backend,
                http_config: RwLock::new(http_config),
                locale_state: RwLock::new(loc),
                clock: RwLock::new(clock),
                cookie: Mutex::new(stored_cookie),
                epoch: AtomicU64::new(1),
                lyrics_cache,
                history,
                offline,
                downloads,
                ratings,
                tempo: Arc::new(Speed::default()),
                tempo_semitones: AtomicI32::new(0),
                spectrum: Mutex::new(None),
                comments_next: Mutex::new(None),
            }))
        })
    }

    pub fn status(&self) -> Result<CoreStatus, CoreError> {
        catch(|| {
            let loc = *self.locale_state.read().unwrap_or_else(|e| e.into_inner());
            let clock = self.clock.read().unwrap_or_else(|e| e.into_inner()).clone();
            let signed_in = self
                .cookie
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .is_some();
            let proxy_configured = self
                .http_config
                .read()
                .unwrap_or_else(|e| e.into_inner())
                .proxy_url()
                .is_some();
            Ok(CoreStatus {
                version: env!("CARGO_PKG_VERSION").to_owned(),
                ui_language: i18n::current(),
                content_hl: loc.hl.to_owned(),
                content_gl: loc.gl.to_owned(),
                signed_in,
                solver_ready: self.backend.solver.ready(),
                visionos_hls_sticky: self.backend.is_visionos_hls_sticky(),
                proxy_configured,
                tz_name: clock.tz_name,
            })
        })
    }

    pub fn set_cookie(&self, cookie_header: String) -> Result<(), CoreError> {
        catch(|| {
            let trimmed = cookie_header.trim();
            if !trimmed.contains("SAPISID=") {
                return Err(CoreError::InvalidArgument {
                    detail: "Cookie header missing SAPISID".to_owned(),
                });
            }
            if !self.vault.set_google_session(trimmed) {
                return Err(CoreError::Storage {
                    detail: "SecretStore rejected Google session".to_owned(),
                });
            }
            *self.cookie.lock().unwrap_or_else(|e| e.into_inner()) = Some(trimmed.to_owned());
            self.backend.api.set_cookie(trimmed.to_owned());
            self.offline.set_scope("google", "default");
            self.epoch.fetch_add(1, Ordering::AcqRel);
            self.listener.on_event(CoreEvent::SessionChanged {
                signed_in: true,
                account_name: None,
            });
            Ok(())
        })
    }

    pub fn logout(&self) -> Result<(), CoreError> {
        catch(|| {
            self.vault.delete_google_session();
            *self.cookie.lock().unwrap_or_else(|e| e.into_inner()) = None;
            self.offline.set_scope("guest", "default");
            self.backend.api.sign_out();
            self.backend.clear_visionos_hls();
            self.epoch.fetch_add(1, Ordering::AcqRel);
            self.listener.on_event(CoreEvent::SessionChanged {
                signed_in: false,
                account_name: None,
            });
            Ok(())
        })
    }

    pub fn update_clock(&self, tz_name: String, utc_offset_minutes: i32) -> Result<(), CoreError> {
        catch(|| {
            let clock = ClockInfo::new(tz_name, utc_offset_minutes);
            self.backend.api.set_clock(clock.clone());
            *self.clock.write().unwrap_or_else(|e| e.into_inner()) = clock;
            Ok(())
        })
    }

    pub fn set_content_locale(
        &self,
        hl: Option<String>,
        gl: Option<String>,
    ) -> Result<(), CoreError> {
        catch(|| {
            let loc = locale::Locale::from_codes(hl.as_deref(), gl.as_deref());
            self.backend.api.set_locale(loc);
            *self.locale_state.write().unwrap_or_else(|e| e.into_inner()) = loc;
            Ok(())
        })
    }

    pub fn set_proxy(&self, proxy_url: Option<String>) -> Result<(), CoreError> {
        catch(|| {
            let next_cfg = HttpConfig::from_url(proxy_url.as_deref()).map_err(|e| {
                CoreError::InvalidArgument {
                    detail: e.to_string(),
                }
            })?;
            let next_client = next_cfg.build_client().map_err(|e| CoreError::Network {
                detail: format!("failed to rebuild rustls client: {e}"),
            })?;
            match proxy_url.as_deref() {
                Some(url) if !url.trim().is_empty() => {
                    let _ = self.vault.set_proxy(url.trim());
                }
                _ => {
                    self.vault.delete_proxy();
                }
            }
            self.backend.api.set_http(next_client);
            *self.http_config.write().unwrap_or_else(|e| e.into_inner()) = next_cfg;
            Ok(())
        })
    }

    pub fn mark_visionos_hls(&self) -> Result<(), CoreError> {
        catch(|| {
            if self.backend.mark_visionos_hls() {
                log::warn!(
                    "visionos progressive hit mid-stream 403; sticking to HLS for session"
                );
                self.listener
                    .on_event(CoreEvent::VisionOsHlsSticky { enabled: true });
            }
            Ok(())
        })
    }

    pub fn mark_stream_refused(
        &self,
        video_id: String,
        origin: StreamOrigin,
    ) -> Result<(), CoreError> {
        catch(|| {
            self.backend.mark_stream_refused(&video_id, origin);
            Ok(())
        })
    }

    pub fn parse_link(&self, text: String) -> Result<Option<ParsedLink>, CoreError> {
        catch(|| Ok(link::parse(&text).map(Into::into)))
    }

    pub fn format_count(&self, count: u64) -> Result<String, CoreError> {
        catch(|| Ok(i18n::count(count)))
    }

    /// Pre-warms the embedded QuickJS solver in the background using YouTube's current `base.js`.
    pub fn warm_solver(&self) -> Result<(), CoreError> {
        catch(|| {
            let http = self.backend.api.http();
            let solver = self.backend.solver.clone();
            let listener = self.listener.clone();
            self.rt.spawn(async move {
                match solver.warm(&http).await {
                    Ok((player_id, sts)) => {
                        listener.on_event(CoreEvent::SolverReady { player_id, sts });
                    }
                    Err(e) => {
                        log::warn!("solver warm-up failed: {e:#}");
                        listener.on_event(CoreEvent::ErrorNotice {
                            message: format!("Solver belum siap: {e:#}"),
                        });
                    }
                }
            });
            Ok(())
        })
    }

    /// Fetches YouTube Music Home shelves (`FEmusic_home`). Blocking; invoke on `Dispatchers.IO`.
    pub fn home_shelves(&self) -> Result<Vec<Shelf>, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.home_shelves())
                .map_err(map_err)
        })
    }

    /// Searches YouTube Music songs (audio-only). Blocking; invoke on `Dispatchers.IO`.
    pub fn search_tracks(&self, query: String) -> Result<Vec<Track>, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.search_tracks(&query))
                .map_err(map_err)
        })
    }

    /// Fetches YouTube Music Explore (`FEmusic_explore`): moods, genres, charts, and new releases.
    /// Blocking; invoke on `Dispatchers.IO`.
    pub fn explore_page(&self) -> Result<ExplorePage, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.explore_page())
                .map_err(map_err)
        })
    }

    /// Fetches shelves for a mood, genre, charts, or new-releases destination.
    /// Blocking; invoke on `Dispatchers.IO`.
    pub fn browse_mood(
        &self,
        browse_id: String,
        params: Option<String>,
    ) -> Result<Vec<Shelf>, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.browse_mood(&browse_id, params.as_deref()))
                .map_err(map_err)
        })
    }

    /// Fetches signed-in Library (Liked Music, playlists, saved albums, saved artists).
    /// Blocking; invoke on `Dispatchers.IO`.
    pub fn library_page(&self) -> Result<LibraryPage, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.library_page())
                .map_err(map_err)
        })
    }

    /// Fetches a playlist, album, or artist detail page with tracks.
    /// Blocking; invoke on `Dispatchers.IO`.
    pub fn open_collection(&self, browse_id: String) -> Result<CollectionDetail, CoreError> {
        catch(|| {
            let detail = self
                .rt
                .block_on(self.backend.open_collection(&browse_id))
                .map_err(map_err)?;
            self.offline.save(&detail);
            Ok(detail)
        })
    }

    /// Fetches a full artist catalog (top songs, albums, singles, similar artists).
    /// Blocking; invoke on `Dispatchers.IO`.
    pub fn open_artist(&self, browse_id: String) -> Result<ArtistPage, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.open_artist(&browse_id))
                .map_err(map_err)
        })
    }

    /// Finds an artist's `UC...` browse ID by name. Blocking; invoke on `Dispatchers.IO`.
    pub fn find_artist(&self, name: String) -> Result<Option<String>, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.find_artist(&name))
                .map_err(map_err)
        })
    }

    /// Fetches synced or plain lyrics directly inside `ytm-core`.
    /// Blocking; invoke on `Dispatchers.IO`.
    pub fn fetch_lyrics(
        &self,
        video_id: String,
        title: String,
        artist: String,
        album: Option<String>,
        duration_secs: Option<u32>,
    ) -> Result<Option<LyricsResult>, CoreError> {
        catch(|| {
            if let Some(hit) = self.lyrics_cache.load(&video_id) {
                return Ok(hit);
            }
            let result = fetch_lyrics_network(
                self,
                &video_id,
                &title,
                &artist,
                album.as_deref(),
                duration_secs,
            )?;
            if crate::lyrics_cache::cacheable(true, duration_secs) {
                self.lyrics_cache.store(&video_id, &result);
            }
            Ok(result)
        })
    }

    /// Fetches lyrics bypassing the local cache, then refreshes the cached entry.
    pub fn fetch_lyrics_uncached(
        &self,
        video_id: String,
        title: String,
        artist: String,
        album: Option<String>,
        duration_secs: Option<u32>,
    ) -> Result<Option<LyricsResult>, CoreError> {
        catch(|| {
            let result = fetch_lyrics_network(
                self,
                &video_id,
                &title,
                &artist,
                album.as_deref(),
                duration_secs,
            )?;
            if crate::lyrics_cache::cacheable(true, duration_secs) {
                self.lyrics_cache.store(&video_id, &result);
            }
            Ok(result)
        })
    }

    /// Saves user-chosen lyrics outside the cache (never expire, never evicted).
    pub fn save_custom_lyrics(
        &self,
        video_id: String,
        lyrics: LyricsResult,
    ) -> Result<(), CoreError> {
        catch(|| {
            self.lyrics_cache
                .save_custom(&video_id, &lyrics)
                .map_err(|e| CoreError::Storage {
                    detail: format!("{e:#}"),
                })
        })
    }

    pub fn custom_lyrics(&self, video_id: String) -> Result<Option<LyricsResult>, CoreError> {
        catch(|| Ok(self.lyrics_cache.load_custom(&video_id)))
    }

    pub fn has_custom_lyrics(&self, video_id: String) -> Result<bool, CoreError> {
        catch(|| Ok(self.lyrics_cache.has_custom(&video_id)))
    }

    pub fn clear_custom_lyrics(&self, video_id: String) -> Result<(), CoreError> {
        catch(|| {
            self.lyrics_cache
                .clear_custom(&video_id)
                .map_err(|e| CoreError::Storage {
                    detail: format!("{e:#}"),
                })
        })
    }

    /// Returns cached lyrics from the phone without any network request.
    pub fn cached_lyrics(&self, video_id: String) -> Result<Option<LyricsResult>, CoreError> {
        catch(|| Ok(self.lyrics_cache.load(&video_id).flatten()))
    }

    pub fn clear_lyrics_cache(&self) -> Result<(), CoreError> {
        catch(|| {
            self.lyrics_cache.clear();
            Ok(())
        })
    }

    /// Fetches SponsorBlock skip segments for `video_id`. Blocking; invoke on `Dispatchers.IO`.
    pub fn skip_segments(&self, video_id: String) -> Result<Vec<SkipSegment>, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.skip_segments(&video_id))
                .map_err(map_err)
        })
    }

    /// Resolves an audio stream URL using `VISIONOS` / `VISIONOS_HLS` / `IOS_PRODUCER`.
    /// Blocking; invoke on `Dispatchers.IO`.
    pub fn resolve_audio(
        &self,
        video_id: String,
        quality: AudioQualityPref,
    ) -> Result<ResolvedAudio, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.resolve_audio(&video_id, quality))
                .map_err(map_err)
        })
    }

    /// Records a play in the on-device listening history.
    pub fn record_play(&self, track: Track) -> Result<(), CoreError> {
        catch(|| {
            self.history
                .record(&track, crate::core::unix_ms() as i64)
                .map_err(|e| CoreError::Storage {
                    detail: format!("{e:#}"),
                })
        })
    }

    /// Starts a tracked play (`ended = "open"`), returning its `play_id`.
    pub fn begin_play(
        &self,
        track: Track,
        account: Option<String>,
        context_kind: Option<String>,
        context_id: Option<String>,
    ) -> Result<u64, CoreError> {
        catch(|| {
            let offset = self
                .clock
                .read()
                .unwrap_or_else(|e| e.into_inner())
                .utc_offset_minutes;
            Ok(self.history.begin(
                &track,
                account,
                context_kind,
                context_id,
                crate::core::unix_ms() as i64,
                offset,
            ))
        })
    }

    /// Saves the heard time of an active play (every ~30 s and at its end).
    pub fn update_play_progress(&self, play_id: u64, heard_ms: u64) -> Result<(), CoreError> {
        catch(|| {
            self.history.update_progress(play_id, heard_ms);
            Ok(())
        })
    }

    /// Ends a play with `ended` (`done`, `changed`, `stopped`, `quit`).
    pub fn finish_play(
        &self,
        play_id: u64,
        ended: String,
        heard_ms: u64,
    ) -> Result<(), CoreError> {
        catch(|| {
            self.history
                .finish(play_id, &ended, heard_ms, crate::core::unix_ms() as i64);
            Ok(())
        })
    }

    pub fn export_history_jsonl(&self) -> Result<String, CoreError> {
        catch(|| Ok(self.history.export_jsonl()))
    }

    pub fn history_entries(&self, limit: u32) -> Result<Vec<HistoryEntry>, CoreError> {
        catch(|| Ok(self.history.list(limit)))
    }

    pub fn remove_history_entry(&self, video_id: String) -> Result<(), CoreError> {
        catch(|| {
            self.history.remove(&video_id);
            Ok(())
        })
    }

    pub fn clear_history(&self) -> Result<(), CoreError> {
        catch(|| {
            self.history.clear();
            Ok(())
        })
    }

    /// Resolves an external music link (Spotify, Deezer, Tidal, SoundCloud, Apple Music,
    /// Bandcamp) into YouTube Music search results. Blocking; call on `Dispatchers.IO`.
    pub fn resolve_external_link(
        &self,
        service: String,
        kind: String,
        url: String,
    ) -> Result<Vec<Track>, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.resolve_external_link(&service, &kind, &url))
                .map_err(map_err)
        })
    }

    /// Stores a like/dislike locally and syncs it to YouTube Music when signed in.
    pub fn rate_song(&self, video_id: String, rating: SongRating) -> Result<(), CoreError> {
        catch(|| {
            self.ratings.set(&video_id, rating);
            let signed_in = self
                .cookie
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .is_some();
            if signed_in {
                if let Err(e) = self.rt.block_on(self.backend.set_rating(&video_id, rating)) {
                    log::warn!("rating sync failed for {video_id}: {e:#}");
                }
            }
            Ok(())
        })
    }

    pub fn song_rating(&self, video_id: String) -> Result<SongRating, CoreError> {
        catch(|| Ok(self.ratings.get(&video_id)))
    }

    pub fn liked_song_ids(&self) -> Result<Vec<String>, CoreError> {
        catch(|| Ok(self.ratings.liked_ids()))
    }

    /// Dithered shuffle: spreads artists and albums so songs do not clump.
    pub fn shuffle_tracks(
        &self,
        tracks: Vec<Track>,
        current_video_id: Option<String>,
    ) -> Result<Vec<Track>, CoreError> {
        catch(|| {
            let current = current_video_id
                .as_deref()
                .and_then(|id| tracks.iter().find(|t| t.video_id == id).cloned());
            Ok(crate::shuffle::shuffle_tracks(tracks, current.as_ref()))
        })
    }

    /// Fetches related songs, radio queue, and recommendation shelves for a song.
    /// Blocking; call on `Dispatchers.IO`.
    pub fn related_shelves(&self, video_id: String) -> Result<Vec<Shelf>, CoreError> {
        catch(|| {
            self.rt
                .block_on(self.backend.related_shelves(&video_id))
                .map_err(map_err)
        })
    }

    pub fn offline_playlists(&self) -> Result<Vec<CollectionDetail>, CoreError> {
        catch(|| Ok(self.offline.list()))
    }

    pub fn remove_offline_playlist(&self, id: String) -> Result<(), CoreError> {
        catch(|| {
            self.offline.remove(&id);
            Ok(())
        })
    }

    pub fn clear_offline_playlists(&self) -> Result<(), CoreError> {
        catch(|| {
            self.offline.clear();
            Ok(())
        })
    }

    /// Downloads a song's audio stream into the app's offline folder. Blocking;
    /// call on `Dispatchers.IO`. Progressive streams only (HLS is refused).
    pub fn download_track(
        &self,
        track: Track,
        quality: AudioQualityPref,
    ) -> Result<OfflineTrack, CoreError> {
        catch(|| {
            let resolved = self
                .rt
                .block_on(self.backend.resolve_audio(&track.video_id, quality))
                .map_err(map_err)?;
            if resolved.is_hls {
                return Err(CoreError::NotImplemented {
                    detail: "Stream HLS belum bisa diunduh offline. Coba kualitas AAC atau putar streaming."
                        .to_owned(),
                });
            }
            if resolved.url.trim().is_empty() {
                return Err(CoreError::Network {
                    detail: "URL audio kosong".to_owned(),
                });
            }
            let http = self.backend.api.http();
            let user_agent = if resolved.user_agent.trim().is_empty() {
                crate::core::webmusic::UA.to_owned()
            } else {
                resolved.user_agent.clone()
            };
            let url = resolved.url.clone();
            let bytes = self
                .rt
                .block_on(async move {
                    let resp = http
                        .get(url.as_str())
                        .header(reqwest::header::USER_AGENT, user_agent)
                        .timeout(std::time::Duration::from_secs(180))
                        .send()
                        .await
                        .map_err(|e| anyhow::anyhow!("gagal mengunduh audio: {e}"))?;
                    if !resp.status().is_success() {
                        anyhow::bail!("server mengembalikan HTTP {}", resp.status().as_u16());
                    }
                    let data = resp
                        .bytes()
                        .await
                        .map_err(|e| anyhow::anyhow!("unduhan terputus: {e}"))?;
                    if data.is_empty() {
                        anyhow::bail!("file audio kosong");
                    }
                    if data.len() > 200 * 1024 * 1024 {
                        anyhow::bail!("file audio terlalu besar");
                    }
                    Ok::<Vec<u8>, anyhow::Error>(data.to_vec())
                })
                .map_err(map_err)?;
            let stored = self
                .downloads
                .save_bytes(
                    &track,
                    &resolved.mime_type,
                    &bytes,
                    crate::core::unix_ms() as i64,
                )
                .map_err(|e| CoreError::Storage {
                    detail: format!("{e:#}"),
                })?;
            Ok(OfflineTrack {
                track: stored.track,
                file_path: self
                    .downloads
                    .audio_dir()
                    .join(&stored.file_name)
                    .to_string_lossy()
                    .into_owned(),
                mime_type: stored.mime_type,
                size_bytes: stored.size_bytes,
                downloaded_at_ms: stored.downloaded_at_ms,
            })
        })
    }

    /// Exports a playlist's title/artist/album/duration/id rows as JSON.
    pub fn export_playlist_json(&self, detail: CollectionDetail) -> Result<String, CoreError> {
        catch(|| Ok(crate::playlist_export::export_json(&detail)))
    }

    /// Exports a playlist as CSV (UTF-8 BOM, CRLF rows, formulas kept as text).
    pub fn export_playlist_csv(&self, detail: CollectionDetail) -> Result<String, CoreError> {
        catch(|| Ok(crate::playlist_export::export_csv(&detail)))
    }

    /// Creates a private playlist on the signed-in account and returns its id.
    pub fn create_playlist(
        &self,
        title: String,
        video_ids: Vec<String>,
    ) -> Result<String, CoreError> {
        catch(|| {
            self.rt
                .block_on(crate::playlists::create(
                    &self.backend.api,
                    &title,
                    &video_ids,
                ))
                .map_err(map_err)
        })
    }

    /// Adds songs to one of the account's playlists.
    pub fn add_to_playlist(
        &self,
        playlist_id: String,
        video_ids: Vec<String>,
        skip_duplicates: bool,
    ) -> Result<(), CoreError> {
        catch(|| {
            self.rt
                .block_on(crate::playlists::add_videos(
                    &self.backend.api,
                    &playlist_id,
                    &video_ids,
                    skip_duplicates,
                ))
                .map_err(map_err)
        })
    }

    /// Removes songs from one of the account's playlists.
    pub fn remove_from_playlist(
        &self,
        playlist_id: String,
        video_ids: Vec<String>,
    ) -> Result<(), CoreError> {
        catch(|| {
            self.rt
                .block_on(crate::playlists::remove_videos(
                    &self.backend.api,
                    &playlist_id,
                    &video_ids,
                ))
                .map_err(map_err)
        })
    }

    /// Renames and re-describes one of the account's playlists.
    pub fn edit_playlist(
        &self,
        playlist_id: String,
        title: String,
        description: String,
        privacy: Option<String>,
    ) -> Result<(), CoreError> {
        catch(|| {
            self.rt
                .block_on(crate::playlists::edit(
                    &self.backend.api,
                    &playlist_id,
                    &title,
                    &description,
                    privacy.as_deref(),
                ))
                .map_err(map_err)
        })
    }

    /// Deletes one of the account's playlists.
    pub fn delete_playlist(&self, playlist_id: String) -> Result<(), CoreError> {
        catch(|| {
            self.rt
                .block_on(crate::playlists::delete(&self.backend.api, &playlist_id))
                .map_err(map_err)
        })
    }

    /// The first page of a song's comments (`None` when comments are off).
    pub fn song_comments(&self, video_id: String) -> Result<Option<CommentsPage>, CoreError> {
        catch(|| {
            let page = self
                .rt
                .block_on(crate::comments::comments(
                    &self.backend.api,
                    &video_id,
                    true,
                ))
                .map_err(map_err)?;
            let Some(page) = page else {
                *self.comments_next.lock().unwrap_or_else(|e| e.into_inner()) = None;
                return Ok(None);
            };
            let next = crate::comments::next_page_token(&page);
            let comments = to_song_comments(crate::comments::parse_comment_page(&page));
            let has_more = next.is_some();
            *self.comments_next.lock().unwrap_or_else(|e| e.into_inner()) =
                next.map(|token| (video_id, token));
            Ok(Some(CommentsPage { comments, has_more }))
        })
    }

    /// The next page of a song's comments (empty when there is no further page).
    pub fn song_comments_more(&self, video_id: String) -> Result<CommentsPage, CoreError> {
        catch(|| {
            let token = {
                let mut guard = self.comments_next.lock().unwrap_or_else(|e| e.into_inner());
                match guard.take() {
                    Some((owner, token)) if owner == video_id => token,
                    other => {
                        *guard = other;
                        return Ok(CommentsPage {
                            comments: Vec::new(),
                            has_more: false,
                        });
                    }
                }
            };
            let page = self
                .rt
                .block_on(crate::comments::comments_page(
                    &self.backend.api,
                    &token,
                    true,
                ))
                .map_err(map_err)?;
            let next = crate::comments::next_page_token(&page);
            let comments = to_song_comments(crate::comments::parse_comment_page(&page));
            let has_more = next.is_some();
            *self.comments_next.lock().unwrap_or_else(|e| e.into_inner()) =
                next.map(|token| (video_id, token));
            Ok(CommentsPage { comments, has_more })
        })
    }

    /// Reads the ID3v2 tags of a downloaded audio file.
    pub fn read_file_tags(&self, file_path: String) -> Result<FileTags, CoreError> {
        catch(|| {
            let tags = crate::tags::read(std::path::Path::new(&file_path))
                .map_err(|e| CoreError::Storage { detail: format!("{e:#}") })?;
            Ok(FileTags {
                title: tags.title,
                artist: tags.artist,
                album: tags.album,
                genre: tags.genre,
                year: tags.year,
            })
        })
    }

    /// Writes ID3v2.3 tags into a downloaded audio file.
    pub fn write_file_tags(
        &self,
        file_path: String,
        title: Option<String>,
        artist: Option<String>,
        album: Option<String>,
        genre: Option<String>,
        year: Option<String>,
    ) -> Result<(), CoreError> {
        catch(|| {
            let tags = crate::tags::FileTags {
                title,
                artist,
                album,
                genre,
                year,
            };
            crate::tags::write(std::path::Path::new(&file_path), &tags)
                .map_err(|e| CoreError::Storage { detail: format!("{e:#}") })
        })
    }

    /// Lists songs saved for offline playback, newest first.
    pub fn offline_tracks(&self) -> Result<Vec<OfflineTrack>, CoreError> {
        catch(|| {
            Ok(self
                .downloads
                .list()
                .into_iter()
                .map(|stored| OfflineTrack {
                    track: stored.track,
                    file_path: self
                        .downloads
                        .audio_dir()
                        .join(&stored.file_name)
                        .to_string_lossy()
                        .into_owned(),
                    mime_type: stored.mime_type,
                    size_bytes: stored.size_bytes,
                    downloaded_at_ms: stored.downloaded_at_ms,
                })
                .collect())
        })
    }

    /// Absolute path of a downloaded song, if it is on disk.
    pub fn offline_track_path(&self, video_id: String) -> Result<Option<String>, CoreError> {
        catch(|| {
            Ok(self
                .downloads
                .path_for(&video_id)
                .map(|p| p.to_string_lossy().into_owned()))
        })
    }

    /// Deletes one downloaded song and its index entry.
    pub fn remove_download(&self, video_id: String) -> Result<(), CoreError> {
        catch(|| {
            self.downloads.remove(&video_id);
            Ok(())
        })
    }

    /// Deletes every downloaded song.
    pub fn clear_downloads(&self) -> Result<(), CoreError> {
        catch(|| {
            self.downloads.clear();
            Ok(())
        })
    }

    pub fn set_tempo(
        &self,
        speed: f32,
        keep_pitch: bool,
        pitch_semitones: i32,
    ) -> Result<TempoState, CoreError> {
        catch(|| {
            let semitones = pitch_semitones.clamp(-12, 12);
            self.tempo.set(speed);
            self.tempo.set_keep_pitch(keep_pitch);
            self.tempo.set_pitch(semitones);
            self.tempo_semitones.store(semitones, Ordering::Relaxed);
            Ok(TempoState {
                speed: self.tempo.get(),
                keep_pitch: self.tempo.keeps_pitch(),
                pitch_semitones: semitones,
                pitch_ratio: self.tempo.pitch(),
            })
        })
    }

    pub fn tempo_state(&self) -> Result<TempoState, CoreError> {
        catch(|| {
            Ok(TempoState {
                speed: self.tempo.get(),
                keep_pitch: self.tempo.keeps_pitch(),
                pitch_semitones: self.tempo_semitones.load(Ordering::Relaxed),
                pitch_ratio: self.tempo.pitch(),
            })
        })
    }

    pub fn tempo_stages(&self) -> Result<TempoStages, CoreError> {
        catch(|| {
            let (stretch, resample) = self.tempo.stages();
            Ok(TempoStages { stretch, resample })
        })
    }

    pub fn tempo_pitch_ratio_for(&self, semitones: i32) -> Result<f32, CoreError> {
        catch(|| Ok(crate::audio::tempo::pitch_ratio(semitones)))
    }

    pub fn tempo_lowest_semitones(&self, speed: f32, keep_pitch: bool) -> Result<i32, CoreError> {
        catch(|| Ok(crate::audio::tempo::lowest_semitones(speed, keep_pitch)))
    }

    /// Pushes interleaved PCM samples through the spectrum analyzer and returns 24 bars.
    pub fn push_spectrum(
        &self,
        sample_rate: u32,
        channels: u32,
        samples: Vec<f32>,
    ) -> Result<Vec<f32>, CoreError> {
        catch(|| {
            let rate = sample_rate.max(8000);
            let ch = channels.clamp(1, 8) as u16;
            let mut guard = self.spectrum.lock().unwrap_or_else(|e| e.into_inner());
            let needs_new = !matches!(guard.as_ref(), Some(s) if s.rate == rate && s.channels == ch);
            if needs_new {
                *guard = Some(SpectrumState::new(rate, ch));
            }
            let Some(state) = guard.as_mut() else {
                return Ok(vec![0.0; BARS]);
            };
            for sample in samples {
                state.spectrum.push(sample, &state.bars);
            }
            Ok(state.values())
        })
    }
}

fn fetch_lyrics_network(
    handle: &CoreHandle,
    video_id: &str,
    title: &str,
    artist: &str,
    album: Option<&str>,
    duration_secs: Option<u32>,
) -> Result<Option<LyricsResult>, CoreError> {
    handle
        .rt
        .block_on(handle.backend.fetch_lyrics(
            video_id,
            title,
            artist,
            album,
            duration_secs,
        ))
        .map_err(map_err)
}

/// Stateful brick-wall limiter exposed to Kotlin (`process_interleaved`).
#[derive(uniffi::Object)]
pub struct AudioLimiter {
    on: Arc<AtomicBool>,
    channels: usize,
    inner: Mutex<Limiter>,
}

#[uniffi::export]
impl AudioLimiter {
    #[uniffi::constructor]
    pub fn new(sample_rate: u32, channels: u32) -> Arc<Self> {
        let on = Arc::new(AtomicBool::new(true));
        let ch = channels.clamp(1, 8) as u16;
        let inner = Limiter::new(on.clone(), sample_rate.max(8000), ch);
        Arc::new(Self {
            on,
            channels: ch as usize,
            inner: Mutex::new(inner),
        })
    }

    pub fn set_enabled(&self, enabled: bool) {
        self.on.store(enabled, Ordering::Relaxed);
    }

    pub fn is_enabled(&self) -> bool {
        self.on.load(Ordering::Relaxed)
    }

    pub fn boost(&self) {
        self.inner
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .boost();
    }

    pub fn process_interleaved(&self, samples: Vec<f32>) -> Vec<f32> {
        let mut limiter = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let channels = self.channels.max(1);
        samples
            .into_iter()
            .enumerate()
            .map(|(i, s)| limiter.process(s, i % channels))
            .collect()
    }
}

/// Stateful Freeverb reverb exposed to Kotlin (`process_interleaved`).
#[derive(uniffi::Object)]
pub struct AudioReverb {
    params: Arc<ReverbParams>,
    inner: Mutex<Reverb>,
}

#[uniffi::export]
impl AudioReverb {
    #[uniffi::constructor]
    pub fn new(sample_rate: u32) -> Arc<Self> {
        let params = Arc::new(ReverbParams::default());
        let inner = Reverb::new(params.clone(), sample_rate.max(8000));
        Arc::new(Self {
            params,
            inner: Mutex::new(inner),
        })
    }

    pub fn set_params(&self, amount: u32, room: ReverbRoom) {
        let room = match room {
            ReverbRoom::Room => RoomSize::Room,
            ReverbRoom::Hall => RoomSize::Hall,
            ReverbRoom::BigHall => RoomSize::BigHall,
        };
        self.params.set(amount.min(100) as u8, room);
    }

    pub fn process_interleaved(&self, samples: Vec<f32>) -> Vec<f32> {
        let mut out = samples;
        let mut reverb = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        let mut i = 0usize;
        while i + 1 < out.len() {
            let mut frame = [out[i], out[i + 1]];
            reverb.process(&mut frame);
            out[i] = frame[0];
            out[i + 1] = frame[1];
            i += 2;
        }
        if i < out.len() {
            let mut frame = [out[i]];
            reverb.process(&mut frame);
            out[i] = frame[0];
        }
        out
    }
}

/// Playback speed/pitch control exposed to Kotlin.
#[derive(uniffi::Object)]
pub struct TempoControl {
    speed: Speed,
}

#[uniffi::export]
impl TempoControl {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            speed: Speed::default(),
        })
    }

    pub fn set_speed(&self, speed: f32) {
        self.speed.set(speed);
    }

    pub fn speed(&self) -> f32 {
        self.speed.get()
    }

    pub fn set_keep_pitch(&self, keep: bool) {
        self.speed.set_keep_pitch(keep);
    }

    pub fn keep_pitch(&self) -> bool {
        self.speed.keeps_pitch()
    }

    pub fn set_pitch_semitones(&self, semitones: i32) {
        self.speed.set_pitch(semitones);
    }

    pub fn pitch_ratio(&self) -> f32 {
        self.speed.pitch()
    }

    pub fn stages(&self) -> TempoStages {
        let (stretch, resample) = self.speed.stages();
        TempoStages { stretch, resample }
    }

    pub fn pitch_ratio_for(&self, semitones: i32) -> f32 {
        crate::audio::tempo::pitch_ratio(semitones)
    }

    pub fn lowest_semitones(&self, speed: f32, keep_pitch: bool) -> i32 {
        crate::audio::tempo::lowest_semitones(speed, keep_pitch)
    }

    pub fn resample(&self, samples: Vec<f32>, channels: u32, ratio: f32) -> Vec<f32> {
        crate::audio::tempo::resample_interleaved(&samples, channels as u16, ratio)
    }

    /// Runs interleaved PCM through the full WSOLA/sinc tempo engine using the
    /// current speed, keep-pitch and transpose settings.
    pub fn process_interleaved(
        &self,
        samples: Vec<f32>,
        channels: u32,
        sample_rate: u32,
    ) -> Vec<f32> {
        let semitones = if self.speed.pitch() > 0.0 {
            (12.0 * self.speed.pitch().log2()).round() as i32
        } else {
            0
        };
        crate::audio::tempo::process_all(
            &samples,
            channels.clamp(1, 8) as u16,
            sample_rate.max(8000),
            self.speed.get(),
            self.speed.keeps_pitch(),
            semitones,
        )
    }
}

/// 24-band spectrum analyzer exposed to Kotlin.
#[derive(uniffi::Object)]
pub struct SpectrumAnalyzer {
    inner: Mutex<Spectrum>,
    bars: Bars,
}

#[uniffi::export]
impl SpectrumAnalyzer {
    #[uniffi::constructor]
    pub fn new(sample_rate: u32, channels: u32) -> Arc<Self> {
        Arc::new(Self {
            inner: Mutex::new(Spectrum::new(
                sample_rate.max(8000),
                channels.clamp(1, 8) as u16,
            )),
            bars: std::array::from_fn(|_| AtomicU32::new(0)),
        })
    }

    pub fn push(&self, samples: Vec<f32>) -> Vec<f32> {
        let mut spectrum = self.inner.lock().unwrap_or_else(|e| e.into_inner());
        for sample in samples {
            spectrum.push(sample, &self.bars);
        }
        self.bars
            .iter()
            .map(|b| f32::from_bits(b.load(Ordering::Relaxed)))
            .collect()
    }

    pub fn bars(&self) -> Vec<f32> {
        self.bars
            .iter()
            .map(|b| f32::from_bits(b.load(Ordering::Relaxed)))
            .collect()
    }
}
