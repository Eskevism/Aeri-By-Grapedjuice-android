//! Panic-safe UniFFI facade (`CoreHandle`) exposed to Kotlin.
//!
//! Every exported method wraps execution with `std::panic::catch_unwind` because the
//! workspace release profile keeps `panic = "unwind"`.

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::path::PathBuf;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, RwLock};

use tokio::runtime::Runtime;

use crate::core::backend::Backend;
use crate::core::ytmapi::Api;
use crate::core::{i18n, jsc, link, locale};
use crate::ffi::callbacks::{EventListener, SecretStore};
use crate::ffi::types::*;
use crate::platform::{
    clock::ClockInfo,
    proxy::{BotCheck, HttpConfig},
    vault::Vault,
};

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
            self.rt
                .block_on(self.backend.open_collection(&browse_id))
                .map_err(map_err)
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
            self.rt
                .block_on(self.backend.fetch_lyrics(
                    &video_id,
                    &title,
                    &artist,
                    album.as_deref(),
                    duration_secs,
                ))
                .map_err(map_err)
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
}
