//! UniFFI records and enums shared between `ytm-core` (Rust) and Android (Kotlin).
//!
//! Deliberately avoids any desktop types (`egui::Rect`, `std::process::Child`, etc.).
//! Error variants use `detail` instead of `message` so they do not clash with
//! Kotlin's `Throwable.message`.

#[derive(Debug, Clone, uniffi::Error, thiserror::Error)]
pub enum CoreError {
    #[error("network error: {detail}")]
    Network { detail: String },
    #[error("bot check triggered: please complete verification")]
    BotCheck,
    #[error("not signed in")]
    NotSignedIn,
    #[error("not implemented yet in skeleton: {detail}")]
    NotImplemented { detail: String },
    #[error("invalid argument: {detail}")]
    InvalidArgument { detail: String },
    #[error("storage error: {detail}")]
    Storage { detail: String },
    #[error("solver error: {detail}")]
    Solver { detail: String },
    #[error("internal panic: {detail}")]
    Internal { detail: String },
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct CoreConfig {
    /// App-private directory for cached QuickJS player scripts (`context.filesDir`).
    pub data_dir: String,
    /// Optional preferred UI language code (e.g. `"id-ID"`, `"en-US"`).
    pub ui_language: Option<String>,
    /// System language tags from Android `LocaleList.getDefault()`.
    pub system_locales: Vec<String>,
    /// YouTube content language (`hl`, e.g. `"en"`, `"id"`).
    pub content_hl: Option<String>,
    /// YouTube content region (`gl`, e.g. `"US"`, `"ID"`).
    pub content_gl: Option<String>,
    /// IANA timezone ID from `TimeZone.getDefault().id` (e.g. `"Asia/Jakarta"`).
    pub tz_name: String,
    /// Current UTC offset in minutes from `TimeZone.getDefault()`.
    pub utc_offset_minutes: i32,
    /// Optional proxy URL shared with ExoPlayer's `OkHttpClient`.
    pub proxy_url: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AudioCodec {
    Opus,
    Aac,
    Unknown,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum StreamOrigin {
    VisionOs,
    VisionOsHls,
    IosProducer,
    WebRemix,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AudioQualityPref {
    Play,
    Opus,
    Aac,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct CropRect {
    pub left: f32,
    pub top: f32,
    pub right: f32,
    pub bottom: f32,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Thumb {
    pub url: String,
    pub width: u32,
    pub height: u32,
    pub crop: Option<CropRect>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct Track {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub artist_id: Option<String>,
    pub album: Option<String>,
    pub album_id: Option<String>,
    pub duration_secs: Option<u32>,
    pub thumbnail_url: Option<String>,
    pub explicit: bool,
    pub is_video: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum, serde::Serialize, serde::Deserialize)]
pub enum LinkTarget {
    Album { browse_id: String },
    Artist { browse_id: String },
    Playlist { playlist_id: String },
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum ParsedLink {
    Song {
        id: String,
        list: Option<String>,
        start_secs: Option<u32>,
    },
    Page {
        target: LinkTarget,
    },
    Resolve {
        url: String,
    },
    /// External link whose title is known: search YouTube Music for `query`.
    Search {
        query: String,
        service: String,
    },
    /// External link that needs a metadata lookup before searching.
    External {
        service: String,
        kind: String,
        url: String,
    },
}

#[derive(Debug, Clone, PartialEq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct Card {
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
    pub video_id: Option<String>,
    pub target: Option<LinkTarget>,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum ShelfKind {
    QuickPicks,
    Carousel,
    List,
    Charts,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Shelf {
    pub title: String,
    pub kind: ShelfKind,
    pub cards: Vec<Card>,
    pub tracks: Vec<Track>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ResolvedAudio {
    pub video_id: String,
    pub url: String,
    pub user_agent: String,
    pub mime_type: String,
    pub codec: AudioCodec,
    pub bitrate_bps: u32,
    pub origin: StreamOrigin,
    pub is_hls: bool,
    /// Relative to -14 LUFS, forwarded to Android `LoudnessController`.
    pub loudness_db: Option<f32>,
    /// Epoch seconds when the signed URL is expected to expire.
    pub expires_at_secs: Option<i64>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct MoodItem {
    pub title: String,
    pub browse_id: String,
    pub params: Option<String>,
    pub stripe_color: Option<u32>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ExplorePage {
    pub moods: Vec<MoodItem>,
    pub shelves: Vec<Shelf>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LibraryPage {
    pub playlists: Vec<Card>,
    pub albums: Vec<Card>,
    pub artists: Vec<Card>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum, serde::Serialize, serde::Deserialize)]
pub enum CollectionKind {
    Playlist,
    Album,
    Artist,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct CollectionDetail {
    pub id: String,
    pub kind: CollectionKind,
    pub title: String,
    pub subtitle: String,
    pub description: Option<String>,
    pub thumbnail_url: Option<String>,
    pub tracks: Vec<Track>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ArtistPage {
    pub id: String,
    pub name: String,
    pub subscribers: Option<String>,
    pub description: Option<String>,
    pub thumbnail_url: Option<String>,
    pub top_songs: Vec<Track>,
    pub albums: Vec<Card>,
    pub singles: Vec<Card>,
    pub similar_artists: Vec<Card>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum, serde::Serialize, serde::Deserialize)]
pub enum LyricsSync {
    None,
    Line,
    Word,
}

#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct LyricPart {
    pub start_ms: i32,
    pub end_ms: i32,
    pub text: String,
    pub background: bool,
}

#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct LyricLine {
    pub start_ms: i32,
    pub end_ms: i32,
    pub text: String,
    pub instrumental: bool,
    #[serde(default)]
    pub parts: Vec<LyricPart>,
}

#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct LyricsResult {
    pub provider_name: String,
    pub sync: LyricsSync,
    pub lines: Vec<LyricLine>,
    pub songwriters: Vec<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SkipSegment {
    pub start_ms: u64,
    pub end_ms: u64,
    pub video_duration_secs: f64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct CoreStatus {
    pub version: String,
    pub ui_language: String,
    pub content_hl: String,
    pub content_gl: String,
    pub signed_in: bool,
    pub solver_ready: bool,
    pub visionos_hls_sticky: bool,
    pub proxy_configured: bool,
    pub tz_name: String,
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum CoreEvent {
    SessionChanged { signed_in: bool, account_name: Option<String> },
    SolverReady { player_id: String, sts: u32 },
    VisionOsHlsSticky { enabled: bool },
    RateLimited { retry_after_secs: u32 },
    ErrorNotice { message: String },
}

/// Local like/dislike rating for a song.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SongRating {
    None,
    Like,
    Dislike,
}

/// A played song in the on-device listening history.
#[derive(Debug, Clone, uniffi::Record, serde::Serialize, serde::Deserialize)]
pub struct HistoryEntry {
    pub video_id: String,
    pub title: String,
    pub artist: String,
    pub artist_id: Option<String>,
    pub album: Option<String>,
    pub duration_secs: Option<u32>,
    pub thumbnail_url: Option<String>,
    pub played_at_ms: i64,
    pub play_count: u32,
    /// Milliseconds of the song actually heard.
    #[serde(default)]
    pub heard_ms: u64,
    /// Song length in ms, when known.
    #[serde(default)]
    pub length_ms: Option<u64>,
    /// `open`, `done`, `changed`, `stopped`, `quit` or `crash`.
    #[serde(default)]
    pub ended: String,
    #[serde(default)]
    pub ended_ms: Option<i64>,
    #[serde(default)]
    pub counted: bool,
    #[serde(default)]
    pub skipped: bool,
    #[serde(default)]
    pub play_id: u64,
    #[serde(default)]
    pub context: Option<String>,
    #[serde(default)]
    pub context_id: Option<String>,
    #[serde(default)]
    pub account: Option<String>,
    #[serde(default)]
    pub utc_offset_min: i32,
}

/// Reverb room size shared between Rust DSP and Android.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ReverbRoom {
    Room,
    Hall,
    BigHall,
}

/// Playback speed/pitch state reported to Android.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TempoState {
    pub speed: f32,
    pub keep_pitch: bool,
    pub pitch_semitones: i32,
    pub pitch_ratio: f32,
}

/// The stretch/resample stages the speed setting is split into.
#[derive(Debug, Clone, uniffi::Record)]
pub struct TempoStages {
    pub stretch: f32,
    pub resample: f32,
}

/// One comment on a song.
#[derive(Debug, Clone, uniffi::Record)]
pub struct SongComment {
    pub author: String,
    pub text: String,
    pub like_count: String,
    pub published: String,
}

/// One page of a song's comments, with whether another page follows.
#[derive(Debug, Clone, uniffi::Record)]
pub struct CommentsPage {
    pub comments: Vec<SongComment>,
    pub has_more: bool,
}

/// Editable ID3v2 fields of a downloaded audio file.
#[derive(Debug, Clone, uniffi::Record)]
pub struct FileTags {
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album: Option<String>,
    pub genre: Option<String>,
    pub year: Option<String>,
}

/// A song saved for offline playback in the app's private `downloads/` folder.
#[derive(Debug, Clone, uniffi::Record)]
pub struct OfflineTrack {
    pub track: Track,
    pub file_path: String,
    pub mime_type: String,
    pub size_bytes: u64,
    pub downloaded_at_ms: i64,
}
