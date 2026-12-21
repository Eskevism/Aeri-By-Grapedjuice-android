//! In-process lyrics fetching & parsing for Aeri Android.
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/lyrics.rs` without spawning any separate
//! `lyrics-server` or Turnstile WebView:
//! - Better Lyrics caching proxy (`https://lyrics.aerimusic.app/v2/lyrics`) SSE stream
//!   (Better Lyrics TTML, BiniLyrics TTML, LRCLib, KuGou/Legato LRC, QQ/Portato QRC).
//! - Unison community API (`https://unison.betterlyrics.org/lyrics`).
//! - YouTube Music's own plain Lyrics tab (supplied by caller via `ytm::lyrics`).
//! - LRCLib direct search (`https://lrclib.net/api/search`) + speed-edit retiming.

use std::collections::{HashMap, VecDeque};
use std::future::Future;
use std::sync::Mutex;
use std::time::{Duration, Instant};

use serde_json::Value;

const LYRICS_PROXY: &str = "https://lyrics.aerimusic.app/";
const UNISON_API: &str = "https://unison.betterlyrics.org/lyrics";
const LRCLIB_SEARCH: &str = "https://lrclib.net/api/search";
const USER_AGENT: &str = concat!(
    "ytm-rs/",
    env!("CARGO_PKG_VERSION"),
    " (+https://github.com/grapedjuice/ytm-rs)"
);
const LRCLIB_UA: &str = concat!(
    "Aeri/",
    env!("CARGO_PKG_VERSION"),
    " (https://github.com/grapedjuice/ytm-rs)"
);

const PROXY_RETRY_ALONE: Duration = Duration::from_secs(60);
const RECENT_LIMIT: usize = 16;
const INSTRUMENTAL_GAP_MS: i32 = 5000;

#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
pub enum Provider {
    BLyricsRich,
    UnisonRich,
    BinimumRich,
    UnisonWord,
    PortatoRich,
    BLyricsSynced,
    UnisonSynced,
    BinimumSynced,
    LrclibSynced,
    LegatoSynced,
    OriginalRetimed,
    UnisonPlain,
    LrclibPlain,
    YoutubePlain,
}

impl Provider {
    pub const ALL: [Provider; 14] = [
        Provider::BLyricsRich,
        Provider::UnisonRich,
        Provider::BinimumRich,
        Provider::UnisonWord,
        Provider::PortatoRich,
        Provider::BLyricsSynced,
        Provider::UnisonSynced,
        Provider::BinimumSynced,
        Provider::LrclibSynced,
        Provider::LegatoSynced,
        Provider::OriginalRetimed,
        Provider::UnisonPlain,
        Provider::LrclibPlain,
        Provider::YoutubePlain,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Provider::BLyricsRich | Provider::BLyricsSynced => "Better Lyrics",
            Provider::UnisonRich
            | Provider::UnisonWord
            | Provider::UnisonSynced
            | Provider::UnisonPlain => "Unison",
            Provider::BinimumRich | Provider::BinimumSynced => "BiniLyrics",
            Provider::PortatoRich => "QQ Music (Portato)",
            Provider::LrclibSynced | Provider::LrclibPlain => "LRCLib",
            Provider::LegatoSynced => "KuGou (Legato)",
            Provider::OriginalRetimed => "Original (Retimed)",
            Provider::YoutubePlain => "YouTube Music",
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Debug)]
pub enum Sync {
    None,
    Line,
    Word,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Part {
    pub start: i32,
    pub dur: i32,
    pub text: String,
    pub bg: bool,
}

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Line {
    pub start: i32,
    pub dur: i32,
    pub text: String,
    pub parts: Vec<Part>,
    pub agent: Option<String>,
    pub instrumental: bool,
    pub section: Option<String>,
}

impl Line {
    pub fn end(&self) -> i32 {
        self.start.saturating_add(self.dur)
    }

    pub fn display_text(&self) -> String {
        if self.instrumental {
            return String::new();
        }
        let joined = |bg: bool| -> String {
            self.parts
                .iter()
                .filter(|p| p.bg == bg)
                .map(|p| p.text.as_str())
                .collect::<String>()
                .split_whitespace()
                .collect::<Vec<_>>()
                .join(" ")
        };
        let main = joined(false);
        if main.is_empty() {
            return self.text.trim().to_owned();
        }
        let bg = joined(true);
        if bg.is_empty() {
            main
        } else {
            format!("{main} {bg}")
        }
    }
}

#[derive(Clone, Debug)]
pub struct Lyrics {
    pub lines: Vec<Line>,
    pub sync: Sync,
    pub provider: Provider,
    pub language: Option<String>,
    pub songwriters: Vec<String>,
}

impl Lyrics {
    fn new(
        provider: Provider,
        lines: Vec<Line>,
        language: Option<String>,
        songwriters: Vec<String>,
    ) -> Option<Self> {
        if lines.is_empty() {
            return None;
        }
        let sync = derive_sync(&lines);
        let l = Self {
            lines,
            sync,
            provider,
            language,
            songwriters,
        };
        usable(&l).then_some(l)
    }
}

fn derive_sync(lines: &[Line]) -> Sync {
    if lines
        .iter()
        .any(|l| !l.instrumental && l.parts.iter().any(|p| p.dur != 0))
    {
        Sync::Word
    } else if lines.iter().all(|l| l.start == 0) {
        Sync::None
    } else {
        Sync::Line
    }
}

pub fn usable(l: &Lyrics) -> bool {
    l.lines
        .iter()
        .any(|x| !x.instrumental && !x.text.trim().is_empty())
}

pub struct Query<'a> {
    pub video_id: &'a str,
    pub song: &'a str,
    pub artist: &'a str,
    pub album: Option<&'a str>,
    pub duration: Option<u32>,
    pub bare_song: &'a str,
    pub main_artist: &'a str,
}

#[derive(Default)]
pub struct Client {
    proxy_down: Mutex<Option<Instant>>,
    recent: Mutex<VecDeque<(String, Option<Lyrics>)>>,
}

impl Client {
    pub fn new() -> Self {
        Self::default()
    }

    pub async fn fetch(
        &self,
        http: &reqwest::Client,
        q: &Query<'_>,
        youtube: impl Future<Output = anyhow::Result<Option<String>>>,
    ) -> anyhow::Result<Option<Lyrics>> {
        if let Some((_, cached)) = self
            .recent
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .iter()
            .find(|(id, _)| id == q.video_id)
        {
            return Ok(cached.clone());
        }

        let (stream, unison, yt) = tokio::join!(
            self.fetch_stream(http, q),
            self.fetch_unison(http, q),
            youtube,
        );

        let mut sources = Vec::new();
        let mut all_ok = true;

        match stream {
            Ok((s, clean)) => {
                all_ok &= clean;
                sources.extend(s);
            }
            Err(e) => {
                all_ok = false;
                log::info!("lyrics proxy failed: {e:#}");
            }
        }
        match unison {
            Ok(s) => sources.extend(s),
            Err(e) => {
                all_ok = false;
                log::info!("unison failed: {e:#}");
            }
        }
        match yt {
            Ok(Some(text)) => {
                if let Some(l) = Lyrics::new(Provider::YoutubePlain, parse_plain(&text), None, vec![]) {
                    sources.push(l);
                }
            }
            Ok(None) => {}
            Err(e) => {
                all_ok = false;
                log::info!("youtube lyrics failed: {e:#}");
            }
        }

        if !sources
            .iter()
            .any(|l| matches!(l.provider, Provider::LrclibSynced | Provider::LrclibPlain))
        {
            match self.fetch_lrclib(http, q).await {
                Ok(s) => sources.extend(s),
                Err(e) => {
                    all_ok = false;
                    log::info!("lrclib failed: {e:#}");
                }
            }
        }

        if let Some((title, edit, duration)) = original_lookup(q, &sources) {
            match self.search_lrclib(http, &title, q.main_artist, None).await {
                Ok(hits) => {
                    if let Some(l) = from_lrclib_original(&hits, &title, q.main_artist, edit, duration) {
                        sources.push(l);
                    }
                }
                Err(e) => {
                    all_ok = false;
                    log::info!("lrclib original failed: {e:#}");
                }
            }
        }

        sources.sort_by_key(|l| Provider::ALL.iter().position(|p| *p == l.provider));
        let best = sources.into_iter().next();

        if all_ok || best.is_some() {
            let mut recent = self.recent.lock().unwrap_or_else(|e| e.into_inner());
            if recent.len() >= RECENT_LIMIT {
                recent.pop_front();
            }
            recent.push_back((q.video_id.to_owned(), best.clone()));
        }

        Ok(best)
    }

    async fn fetch_stream(
        &self,
        http: &reqwest::Client,
        q: &Query<'_>,
    ) -> anyhow::Result<(Vec<Lyrics>, bool)> {
        let down = self
            .proxy_down
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .is_some_and(|at| at.elapsed() < PROXY_RETRY_ALONE);
        if down {
            return Ok((Vec::new(), false));
        }

        let mut form = vec![("videoId", q.video_id.to_owned())];
        if !q.song.is_empty() {
            form.push(("song", q.song.to_owned()));
        }
        if !q.artist.is_empty() {
            form.push(("artist", q.artist.to_owned()));
        }
        if let Some(d) = q.duration.filter(|d| *d > 0) {
            form.push(("duration", d.to_string()));
        }
        if let Some(a) = q.album.filter(|a| !a.is_empty()) {
            form.push(("album", a.to_owned()));
        }
        form.push(("alwaysFetchMetadata", "false".to_owned()));

        let mut enc = url::form_urlencoded::Serializer::new(String::new());
        for (k, v) in &form {
            enc.append_pair(k, v);
        }
        let body = enc.finish();

        let resp = match http
            .post(format!("{LYRICS_PROXY}v2/lyrics"))
            .header(reqwest::header::USER_AGENT, USER_AGENT)
            .header(
                reqwest::header::CONTENT_TYPE,
                "application/x-www-form-urlencoded",
            )
            .body(body)
            .timeout(Duration::from_secs(16))
            .send()
            .await
        {
            Ok(r) => r,
            Err(e) => {
                *self.proxy_down.lock().unwrap_or_else(|e| e.into_inner()) = Some(Instant::now());
                return Err(e.into());
            }
        };

        let status = resp.status();
        if status == reqwest::StatusCode::OK {
            let body = resp.text().await?;
            let clean = stream_clean(&body);
            Ok((from_stream(&body, q), clean))
        } else {
            if status == reqwest::StatusCode::NOT_FOUND || status.is_server_error() {
                *self.proxy_down.lock().unwrap_or_else(|e| e.into_inner()) = Some(Instant::now());
            }
            Ok((Vec::new(), false))
        }
    }

    async fn fetch_unison(
        &self,
        http: &reqwest::Client,
        q: &Query<'_>,
    ) -> anyhow::Result<Vec<Lyrics>> {
        let mut params = vec![
            ("v", q.video_id.to_owned()),
            ("song", q.song.to_owned()),
            ("artist", q.artist.to_owned()),
            ("duration", q.duration.unwrap_or(0).to_string()),
        ];
        if let Some(a) = q.album.filter(|a| !a.is_empty()) {
            params.push(("album", a.to_owned()));
        }
        let url = url::Url::parse_with_params(
            UNISON_API,
            params.iter().map(|(k, v)| (*k, v.as_str())),
        )?;
        let resp = http
            .get(url)
            .timeout(Duration::from_secs(10))
            .send()
            .await?;
        if resp.status() == reqwest::StatusCode::NOT_FOUND {
            return Ok(Vec::new());
        }
        let v: Value = resp.error_for_status()?.json().await?;
        Ok(from_unison(&v["data"], q.duration.unwrap_or(0) as i32 * 1000))
    }

    async fn fetch_lrclib(
        &self,
        http: &reqwest::Client,
        q: &Query<'_>,
    ) -> anyhow::Result<Vec<Lyrics>> {
        if q.bare_song.is_empty() || q.main_artist.is_empty() {
            return Ok(Vec::new());
        }
        let hits = self
            .search_lrclib(http, q.bare_song, q.main_artist, q.album)
            .await?;
        if let Some(d) = q.duration.filter(|d| *d > 0) {
            Ok(from_lrclib(&hits, d.min(86_400) as i32 * 1000))
        } else {
            Ok(from_lrclib_any_duration(&hits))
        }
    }

    async fn search_lrclib(
        &self,
        http: &reqwest::Client,
        title: &str,
        artist: &str,
        album: Option<&str>,
    ) -> anyhow::Result<Vec<Value>> {
        let mut params = vec![("track_name", title)];
        if !artist.is_empty() {
            params.push(("artist_name", artist));
        }
        if let Some(a) = album.filter(|a| !a.is_empty()) {
            params.push(("album_name", a));
        }
        let url = url::Url::parse_with_params(LRCLIB_SEARCH, params)?;
        Ok(http
            .get(url)
            .header(reqwest::header::USER_AGENT, LRCLIB_UA)
            .timeout(Duration::from_secs(10))
            .send()
            .await?
            .error_for_status()?
            .json()
            .await?)
    }
}

/// Cleans YouTube-style song titles for better LRCLib matching.
pub fn bare_song_title(title: &str) -> String {
    let mut s = title.trim().to_owned();
    for marker in [
        "(Official Music Video)",
        "(Official Video)",
        "(Official Audio)",
        "(Lyrics)",
        "(Lyric Video)",
        "[Official Music Video]",
        "[Official Video]",
        "[Official Audio]",
        "[Lyrics]",
        "(Audio)",
        "(Visualizer)",
        "(Music Video)",
    ] {
        if let Some(idx) = s.to_ascii_lowercase().find(&marker.to_ascii_lowercase()) {
            let end = idx + marker.len();
            s.replace_range(idx..end, "");
        }
    }
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// Picks the primary artist name from a comma/feat-separated artist string.
pub fn main_artist_name(artist: &str) -> String {
    let trimmed = artist.trim();
    for sep in [", ", " & ", " feat. ", " ft. ", " Feat. ", " Ft. ", " x ", " X "] {
        if let Some((first, _)) = trimmed.split_once(sep) {
            let f = first.trim();
            if !f.is_empty() {
                return f.to_owned();
            }
        }
    }
    trimmed.to_owned()
}

fn stream_clean(body: &str) -> bool {
    let mut answered = false;
    let mut error = false;
    for line in body.lines() {
        if let Some(ev) = line.strip_prefix("event:").map(str::trim) {
            match ev {
                "metadata" | "done" => answered = true,
                "error" => error = true,
                _ => {}
            }
        }
    }
    answered && !error
}

fn from_stream(body: &str, q: &Query<'_>) -> Vec<Lyrics> {
    let mut out: Vec<Lyrics> = Vec::new();
    let mut dur_ms = q.duration.unwrap_or(0).min(86_400) as i32 * 1000;
    let mut title = q.song.to_owned();
    let mut artist = q.artist.to_owned();

    for block in body.split("\n\n").flat_map(|b| b.split("\r\n\r\n")) {
        let mut event = "";
        let mut data = String::new();
        for line in block.lines() {
            if let Some(e) = line.strip_prefix("event:") {
                event = e.trim();
            } else if let Some(d) = line.strip_prefix("data:") {
                data.push_str(d.trim());
            }
        }
        if data.is_empty() || data == "[DONE]" {
            continue;
        }
        let Ok(v) = serde_json::from_str::<Value>(&data) else {
            continue;
        };
        if event == "metadata" {
            if let Some(d) = v["duration"]
                .as_str()
                .and_then(|d| d.parse::<f64>().ok())
                .or_else(|| v["duration"].as_f64())
            {
                dur_ms = (d * 1000.0).round() as i32;
            }
            if let Some(s) = v["song"].as_str() {
                title = s.to_owned();
            }
            if let Some(a) = v["artist"].as_str() {
                artist = a.to_owned();
            }
            continue;
        }
        let r = &v["results"];
        let s = |k: &str| r[k].as_str().filter(|s| !s.is_empty());
        let mut push = |p: Provider, lines: Vec<Line>, lang: Option<String>, writers: Vec<String>| {
            if let Some(l) = Lyrics::new(p, lines, lang, writers) {
                out.retain(|o| o.provider != p);
                out.push(l);
            }
        };
        match v["provider"].as_str().unwrap_or_default() {
            "lrclib" => {
                if let Some(t) = s("synced") {
                    push(Provider::LrclibSynced, parse_lrc(t, dur_ms), None, lrc_songwriters(t));
                }
                if let Some(t) = s("plain") {
                    push(Provider::LrclibPlain, parse_plain(t), None, vec![]);
                }
            }
            "kugou" => {
                if let Some(t) = s("lyrics")
                    .and_then(|t| serde_json::from_str::<Value>(t).ok())
                    .and_then(|j| j["lyrics"].as_str().map(str::to_owned))
                {
                    push(Provider::LegatoSynced, parse_lrc(&t, dur_ms), None, lrc_songwriters(&t));
                }
            }
            "qq" => {
                if let Some(t) = s("lyrics")
                    .and_then(|t| serde_json::from_str::<Value>(t).ok())
                    .and_then(|j| j["lyrics"].as_str().map(str::to_owned))
                {
                    push(
                        Provider::PortatoRich,
                        parse_qrc(&t, dur_ms, Some((&title, &artist))),
                        None,
                        qrc_songwriters(&t),
                    );
                }
            }
            "golyrics" => {
                if let Some(raw) = s("lyrics") {
                    let ttml = serde_json::from_str::<Value>(raw)
                        .ok()
                        .and_then(|j| j["ttml"].as_str().map(str::to_owned))
                        .unwrap_or_else(|| raw.to_owned());
                    let t = parse_ttml(&ttml, dur_ms);
                    let p = if t.word_synced {
                        Provider::BLyricsRich
                    } else {
                        Provider::BLyricsSynced
                    };
                    push(p, t.lines, t.language, t.songwriters);
                }
            }
            "binimum" => {
                if let Some(raw) = s("lyrics") {
                    let t = parse_ttml(raw, dur_ms);
                    let word = match r["timingType"].as_str() {
                        Some("syllable") => true,
                        Some("line") => false,
                        _ => t.word_synced,
                    };
                    let p = if word {
                        Provider::BinimumRich
                    } else {
                        Provider::BinimumSynced
                    };
                    push(p, t.lines, t.language, t.songwriters);
                }
            }
            _ => {}
        }
    }
    out
}

fn from_unison(data: &Value, dur_ms: i32) -> Vec<Lyrics> {
    let (Some(format), Some(text)) = (data["format"].as_str(), data["lyrics"].as_str()) else {
        return Vec::new();
    };
    let lyrics = match format {
        "ttml" => {
            let t = parse_ttml(text, dur_ms);
            let p = if t.word_synced {
                Provider::UnisonRich
            } else {
                Provider::UnisonSynced
            };
            Lyrics::new(p, t.lines, t.language, t.songwriters)
        }
        "lrc" => {
            let p = if data["syncType"] == "richsync" {
                Provider::UnisonWord
            } else {
                Provider::UnisonSynced
            };
            Lyrics::new(
                p,
                parse_lrc(text, dur_ms),
                data["language"].as_str().map(str::to_owned),
                lrc_songwriters(text),
            )
        }
        "plain" => Lyrics::new(Provider::UnisonPlain, parse_plain(text), None, vec![]),
        _ => None,
    };
    lyrics.into_iter().collect()
}

fn from_lrclib(hits: &[Value], dur_ms: i32) -> Vec<Lyrics> {
    let off = |h: &Value| {
        h["duration"]
            .as_f64()
            .map_or(i32::MAX, |d| ((d * 1000.0) as i32 - dur_ms).abs())
    };
    let text = |h: &Value, k: &str| {
        h[k].as_str()
            .filter(|t| !t.trim().is_empty())
            .map(str::to_owned)
    };
    let Some(best) = hits
        .iter()
        .filter(|h| h["instrumental"] != true && off(h) <= 3000)
        .min_by_key(|h| (text(h, "syncedLyrics").is_none(), off(h)))
    else {
        return Vec::new();
    };
    let mut out = Vec::new();
    if let Some(t) = text(best, "syncedLyrics") {
        if let Some(l) = Lyrics::new(
            Provider::LrclibSynced,
            parse_lrc(&t, dur_ms),
            None,
            lrc_songwriters(&t),
        ) {
            out.push(l);
        }
    }
    if let Some(t) = text(best, "plainLyrics") {
        if let Some(l) = Lyrics::new(Provider::LrclibPlain, parse_plain(&t), None, vec![]) {
            out.push(l);
        }
    }
    out
}

fn from_lrclib_any_duration(hits: &[Value]) -> Vec<Lyrics> {
    let text = |h: &Value, k: &str| {
        h[k].as_str()
            .filter(|t| !t.trim().is_empty())
            .map(str::to_owned)
    };
    let Some(best) = hits
        .iter()
        .filter(|h| {
            h["instrumental"] != true
                && (text(h, "syncedLyrics").is_some() || text(h, "plainLyrics").is_some())
        })
        .min_by_key(|h| text(h, "syncedLyrics").is_none())
    else {
        return Vec::new();
    };
    let dur_ms = (best["duration"].as_f64().unwrap_or(0.0) * 1000.0) as i32;
    let mut out = Vec::new();
    if let Some(t) = text(best, "syncedLyrics") {
        if let Some(l) = Lyrics::new(
            Provider::LrclibSynced,
            parse_lrc(&t, dur_ms),
            None,
            lrc_songwriters(&t),
        ) {
            out.push(l);
        }
    }
    if let Some(t) = text(best, "plainLyrics") {
        if let Some(l) = Lyrics::new(Provider::LrclibPlain, parse_plain(&t), None, vec![]) {
            out.push(l);
        }
    }
    out
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum SpeedEdit {
    Slowed,
    SpedUp,
}

impl SpeedEdit {
    fn from_marker(marker: &str) -> Option<Self> {
        let m = normalize_name(&marker.replace('-', " "));
        let m = m
            .split_once('+')
            .filter(|(_, rest)| rest.trim() == "reverb")
            .map_or(m.as_str(), |(speed, _)| speed);
        match m.trim() {
            "slowed down" | "slowed" | "super slowed" | "daycore" => Some(Self::Slowed),
            "sped up" | "speed up" | "nightcore" => Some(Self::SpedUp),
            _ => None,
        }
    }

    fn ratio(self, duration: f64, original: f64) -> Option<f64> {
        let ratio = duration / original;
        let range = match self {
            Self::Slowed => 1.02..=2.0,
            Self::SpedUp => 0.5..=0.98,
        };
        range.contains(&ratio).then_some(ratio)
    }
}

fn original_title(title: &str) -> Option<(String, SpeedEdit)> {
    const BRACKETS: &[(char, char)] = &[
        ('(', ')'),
        ('[', ']'),
        ('{', '}'),
        ('<', '>'),
        ('（', '）'),
        ('［', '］'),
        ('【', '】'),
    ];
    for (i, c) in title.char_indices() {
        if let Some((_, close)) = BRACKETS.iter().find(|(open, _)| *open == c) {
            if let Some((marker, after)) = title[i + c.len_utf8()..].split_once(*close) {
                if let Some(edit) = SpeedEdit::from_marker(marker) {
                    let original = [title[..i].trim(), after.trim()]
                        .into_iter()
                        .filter(|t| !t.is_empty())
                        .collect::<Vec<_>>()
                        .join(" ");
                    return (!original.is_empty()).then_some((original, edit));
                }
            }
        }
    }
    for (i, dash) in title.match_indices(['-', '–', '—']) {
        let (lead, tail) = (title[..i].trim(), title[i + dash.len()..].trim());
        if lead.is_empty() || tail.is_empty() {
            continue;
        }
        if let Some(edit) = SpeedEdit::from_marker(lead) {
            return Some((tail.to_owned(), edit));
        }
        if let Some(edit) = SpeedEdit::from_marker(tail) {
            return Some((lead.to_owned(), edit));
        }
    }
    None
}

fn original_lookup(q: &Query<'_>, sources: &[Lyrics]) -> Option<(String, SpeedEdit, f64)> {
    let duration = q.duration.filter(|d| *d > 0)?;
    if q.main_artist.trim().is_empty()
        || sources.iter().any(|l| l.sync != Sync::None && usable(l))
    {
        return None;
    }
    let (title, edit) = original_title(q.bare_song)?;
    Some((title, edit, f64::from(duration)))
}

fn normalize_name(name: &str) -> String {
    name.to_lowercase()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

fn from_lrclib_original(
    hits: &[Value],
    title: &str,
    artist: &str,
    edit: SpeedEdit,
    duration: f64,
) -> Option<Lyrics> {
    let (title, artist) = (normalize_name(title), normalize_name(artist));
    let candidates: Vec<_> = hits
        .iter()
        .filter_map(|h| {
            if h["instrumental"] == true
                || normalize_name(h["trackName"].as_str()?) != title
                || normalize_name(h["artistName"].as_str()?) != artist
            {
                return None;
            }
            let length = h["duration"].as_f64().filter(|d| *d > 0.0)?;
            let text = h["syncedLyrics"].as_str()?;
            let lines = parse_lrc(text, (length * 1000.0).round() as i32);
            let lyrics =
                Lyrics::new(Provider::OriginalRetimed, lines, None, lrc_songwriters(text))?;
            (lyrics.sync != Sync::None).then_some((length, lyrics))
        })
        .collect();
    let near = |a: f64, b: f64| (a - b).abs() <= 1.0;
    let (centre, _) = candidates.iter().rev().max_by_key(|(length, _)| {
        candidates.iter().filter(|(d, _)| near(*length, *d)).count()
    })?;
    let centre = *centre;
    let (length, mut lyrics) = candidates.into_iter().find(|(len, _)| near(centre, *len))?;
    let ratio = edit.ratio(duration, length)?;
    for line in &mut lyrics.lines {
        line.start = (f64::from(line.start) * ratio).round() as i32;
        line.dur = (f64::from(line.dur) * ratio).round() as i32;
        for p in &mut line.parts {
            p.start = (f64::from(p.start) * ratio).round() as i32;
            p.dur = (f64::from(p.dur) * ratio).round() as i32;
        }
    }
    Some(lyrics)
}

fn insert_instrumentals(mut lines: Vec<Line>, song_ms: i32) -> Vec<Line> {
    if lines.is_empty() {
        return lines;
    }
    for i in 0..lines.len() {
        if lines[i].dur < 0 {
            let until = lines.get(i + 1).map_or(song_ms, |n| n.start);
            lines[i].dur = (until - lines[i].start).max(0);
        }
    }
    let gap = |start: i32, dur: i32| Line {
        start,
        dur,
        instrumental: true,
        ..Default::default()
    };
    let mut out = Vec::with_capacity(lines.len() + 4);
    if lines[0].start > INSTRUMENTAL_GAP_MS {
        out.push(gap(0, lines[0].start));
    }
    let last_end = lines.iter().map(Line::end).max().unwrap_or(0);
    for i in 0..lines.len() {
        out.push(lines[i].clone());
        if i + 1 < lines.len() {
            let end = lines[i].end();
            let diff = lines[i + 1].start - end;
            if diff > INSTRUMENTAL_GAP_MS {
                out.push(gap(end, diff));
            }
        }
    }
    if song_ms - last_end > INSTRUMENTAL_GAP_MS {
        out.push(gap(last_end, song_ms - last_end));
    }
    out
}

const WRITER_TAGS: &[&str] = &[
    "词", "詞", "作词", "作詞", "曲", "作曲", "词曲", "詞曲", "作词作曲", "作詞作曲",
    "writtenby", "lyricsby", "composedby", "lyricist", "composer",
];
const CREDIT_TAGS: &[&str] = &[
    "编曲", "編曲", "和声", "和聲", "混音", "吉他", "制作人", "製作人", "演唱", "原唱",
    "翻唱", "后期", "後期", "和音", "录音", "錄音", "策划", "策劃", "伴奏", "美工",
    "海报", "海報", "旁白", "producedby", "arrangedby", "mixing", "mastering", "vocal",
    "vocals", "guitar", "bass", "drums", "producer", "arranger",
];
const CREDIT_SUFFIXES: &[char] = &['词', '詞', '曲', '声', '聲', '音'];

fn norm_tag(t: &str) -> String {
    t.to_lowercase().split_whitespace().collect()
}

fn is_credit_tag(t: &str) -> bool {
    WRITER_TAGS.contains(&t)
        || CREDIT_TAGS.contains(&t)
        || (t.chars().count() <= 4 && t.ends_with(CREDIT_SUFFIXES))
}

fn tag_pieces(n: &str) -> Vec<String> {
    let no_latin: String = n.chars().filter(|c| !c.is_ascii_lowercase()).collect();
    no_latin
        .split(['/', '&', '、', ',', '，', '・', '·'])
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .collect()
}

fn is_credit_label(t: &str) -> bool {
    let n = norm_tag(t);
    if WRITER_TAGS.contains(&n.as_str()) || CREDIT_TAGS.contains(&n.as_str()) {
        return true;
    }
    let pieces = tag_pieces(&n);
    !pieces.is_empty() && pieces.iter().all(|p| is_credit_tag(p))
}

fn is_writer_label(t: &str) -> bool {
    let n = norm_tag(t);
    WRITER_TAGS.contains(&n.as_str())
        || (is_credit_label(t)
            && tag_pieces(&n)
                .iter()
                .any(|p| WRITER_TAGS.contains(&p.as_str())))
}

fn split_label(t: &str) -> Option<(&str, &str)> {
    let i = t.find([':', '：'])?;
    let sep = t[i..].chars().next()?.len_utf8();
    let (name, rest) = (&t[..i], t[i + sep..].trim_start());
    (!name.is_empty() && !rest.is_empty()).then_some((name, rest))
}

fn is_credit_line(t: &str) -> bool {
    split_label(t.trim()).is_some_and(|(name, _)| is_credit_label(name))
}

fn split_names(t: &str) -> Vec<String> {
    t.split(['/', '、', '，', ','])
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(str::to_owned)
        .collect()
}

fn writers_on(t: &str) -> Vec<String> {
    match split_label(t.trim()) {
        Some((name, rest)) if is_writer_label(name) => split_names(rest),
        _ => Vec::new(),
    }
}

fn dedup(names: Vec<String>) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for n in names {
        let n = n.trim().to_owned();
        if !n.is_empty() && !out.contains(&n) {
            out.push(n);
        }
    }
    out
}

fn lrc_time(t: &str) -> i32 {
    let p: Vec<&str> = t.split(':').collect();
    let s = match p.len() {
        1 => p[0].parse::<f64>().unwrap_or(0.0) * 1000.0,
        2 => {
            p[0].parse::<f64>().unwrap_or(0.0).trunc() * 60_000.0
                + p[1].parse::<f64>().unwrap_or(0.0) * 1000.0
        }
        3 => {
            p[0].parse::<f64>().unwrap_or(0.0).trunc() * 3_600_000.0
                + p[1].parse::<f64>().unwrap_or(0.0).trunc() * 60_000.0
                + p[2].parse::<f64>().unwrap_or(0.0) * 1000.0
        }
        _ => 0.0,
    };
    s.round() as i32
}

const LRC_META_TAGS: &[&str] = &[
    "ti", "ar", "al", "au", "lr", "length", "by", "offset", "re", "tool", "ve", "#",
];

fn line_stamps(s: &str) -> Vec<(std::ops::Range<usize>, &str)> {
    stamps(s, '[', ']')
}

fn word_stamps(s: &str) -> Vec<(std::ops::Range<usize>, &str)> {
    stamps(s, '<', '>')
}

fn stamps(s: &str, open: char, close: char) -> Vec<(std::ops::Range<usize>, &str)> {
    let mut out = Vec::new();
    let mut i = 0;
    while let Some(o) = s[i..].find(open) {
        let o = i + o;
        let Some(c) = s[o + 1..].find(close) else {
            break;
        };
        let inner = &s[o + 1..o + 1 + c];
        let is_time = inner.split_once(':').is_some_and(|(m, sec)| {
            !m.is_empty()
                && m.bytes().all(|b| b.is_ascii_digit())
                && sec.split_once('.').is_some_and(|(a, b)| {
                    !a.is_empty()
                        && !b.is_empty()
                        && a.bytes().chain(b.bytes()).all(|b| b.is_ascii_digit())
                })
        });
        if is_time {
            out.push((o..o + c + 2, inner));
            i = o + c + 2;
        } else {
            i = o + open.len_utf8();
        }
    }
    out
}

fn split_stamps(s: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut at = 0;
    for (r, t) in word_stamps(s) {
        out.push(&s[at..r.start]);
        out.push(t);
        at = r.end;
    }
    out.push(&s[at..]);
    out
}

fn remove_ranges(s: &str, ranges: &[(std::ops::Range<usize>, &str)]) -> String {
    let mut out = String::with_capacity(s.len());
    let mut at = 0;
    for (r, _) in ranges {
        out.push_str(&s[at..r.start]);
        at = r.end;
    }
    out.push_str(&s[at..]);
    out
}

pub fn parse_lrc(text: &str, song_ms: i32) -> Vec<Line> {
    let mut lines: Vec<Line> = Vec::new();
    let mut meta: HashMap<String, String> = HashMap::new();
    for raw in text.split('\n') {
        let a = raw.trim();
        if let Some(inner) = a.strip_prefix('[').and_then(|r| r.strip_suffix(']')) {
            if let Some((tag, val)) = inner.split_once(':') {
                if !tag.is_empty()
                    && tag.chars().all(|c| c.is_alphanumeric() || c == '_')
                    && LRC_META_TAGS.contains(&tag)
                {
                    meta.insert(tag.to_owned(), val.to_owned());
                    continue;
                }
            }
        }
        let ls = line_stamps(a);
        if ls.is_empty() {
            continue;
        }
        let times: Vec<i32> = ls.iter().map(|(_, t)| lrc_time(t)).collect();
        let (c, u) = (*times.iter().min().unwrap(), *times.iter().max().unwrap());
        let g = remove_ranges(a, &ls).trim().to_owned();
        let (main, bg) = match g.rfind("[bg:") {
            Some(i) if g[i..].trim_end().ends_with(']') => {
                let inner = g[i + 4..].trim_end();
                (g[..i].to_owned(), Some(inner[..inner.len() - 1].to_owned()))
            }
            _ => (g.clone(), None),
        };
        let o = split_stamps(&main);
        let spaced = o.iter().enumerate().any(|(e, w)| {
            e % 2 == 0 && e > 0 && e < o.len() - 1 && !w.is_empty() && w.trim().is_empty()
        });
        let mut parts: Vec<Part> = Vec::new();
        let mut prev: Option<i32> = None;
        let mut b = String::new();
        let mut walk = |w: &str, is_bg: bool, parts: &mut Vec<Part>, b: &mut String| {
            for (m, seg) in split_stamps(w).into_iter().enumerate() {
                if m % 2 == 0 {
                    let mut d = seg.to_owned();
                    if spaced {
                        let t = d.trim();
                        d = if t.is_empty() && !d.is_empty() {
                            " ".to_owned()
                        } else {
                            t.to_owned()
                        };
                    }
                    b.push_str(&d);
                    if let Some(last) = parts.last_mut() {
                        last.text.push_str(&d);
                    }
                } else {
                    let d = lrc_time(seg);
                    if let (Some(p), Some(last)) = (prev, parts.last_mut()) {
                        last.dur = d.saturating_sub(p);
                    }
                    parts.push(Part {
                        start: d,
                        dur: 0,
                        text: String::new(),
                        bg: is_bg,
                    });
                    prev = Some(d);
                }
            }
        };
        walk(&main, false, &mut parts, &mut b);
        if let Some(bg) = &bg {
            walk(bg, true, &mut parts, &mut b);
        }
        let plain: String = remove_ranges(&main, &word_stamps(&main));
        if is_credit_line(&plain) {
            continue;
        }
        lines.push(Line {
            start: c,
            dur: u.saturating_sub(c),
            text: b.trim().to_owned(),
            parts,
            ..Default::default()
        });
    }
    let n = lines.len();
    for l in 0..n {
        if l + 1 < n {
            let next_start = lines[l + 1].start;
            let a = &mut lines[l];
            if a.dur == 0 {
                a.dur = (next_start - a.start).max(0);
            }
            if !a.parts.is_empty() {
                let mut c = next_start;
                for f in &a.parts {
                    c = c.max(f.start);
                }
                if let Some(last) = a.parts.last_mut() {
                    last.dur = (next_start - last.start).max(0);
                }
                a.dur = (c - a.start).max(0);
            }
        } else {
            let a = &mut lines[l];
            let i = song_ms - a.start;
            if a.dur == 0 && i > 0 {
                a.dur = i;
            }
            if let Some(last) = a.parts.last_mut() {
                let u = song_ms - last.start;
                if u > 0 {
                    last.dur = u;
                }
            }
        }
    }
    if let Some(off) = meta.get("offset") {
        let off = (off.trim().parse::<f64>().unwrap_or(0.0) * 1000.0) as i32;
        for a in &mut lines {
            a.start = a.start.saturating_sub(off);
            for p in &mut a.parts {
                p.start = p.start.saturating_sub(off);
            }
        }
    }
    lines
}

fn lrc_songwriters(text: &str) -> Vec<String> {
    let mut n = Vec::new();
    for s in text.split('\n') {
        let e = s.trim();
        if let Some(inner) = e.strip_prefix('[').and_then(|r| r.strip_suffix(']')) {
            if let Some((tag, val)) = inner.split_once(':') {
                if tag == "au" || tag == "lr" {
                    n.extend(split_names(val));
                    continue;
                }
            }
        }
        let ls = line_stamps(e);
        if !ls.is_empty() {
            let o = remove_ranges(e, &ls);
            let o = match o.rfind("[bg:") {
                Some(i) => o[..i].to_owned(),
                None => o,
            };
            n.extend(writers_on(&remove_ranges(&o, &word_stamps(&o))));
        }
    }
    dedup(n)
}

pub fn parse_plain(text: &str) -> Vec<Line> {
    text.split('\n')
        .map(|s| Line {
            text: s.trim_end_matches('\r').to_owned(),
            ..Default::default()
        })
        .collect()
}

struct QrcLine {
    time: i32,
    duration: i32,
    text: String,
    syllables: Vec<(String, i32, i32)>,
    agent: Option<String>,
}

struct Singers {
    aliases: HashMap<String, String>,
    next: u32,
    current: Option<String>,
}

fn qrc_content(t: &str) -> String {
    let Some(i) = t.find("LyricContent=\"") else {
        return t.to_owned();
    };
    let rest = &t[i + 14..];
    let mut end = None;
    for (j, _) in rest.match_indices('"') {
        let after = rest[j + 1..].trim_start();
        if after.starts_with("/>")
            || after.starts_with('>')
            || after
                .split_once('=')
                .is_some_and(|(k, _)| !k.is_empty() && k.chars().all(|c| c.is_ascii_alphabetic()))
        {
            end = Some(j);
            break;
        }
    }
    let Some(end) = end else {
        return t.to_owned();
    };
    rest[..end]
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
}

fn qrc_header(t: &str) -> Option<(i32, i32, &str)> {
    let inner = t.strip_prefix('[')?;
    let close = inner.find(']')?;
    let (a, b) = inner[..close].split_once(',')?;
    Some((a.parse().ok()?, b.parse().ok()?, &inner[close + 1..]))
}

fn qrc_syllables(t: &str) -> Vec<(String, i32, i32)> {
    let mut out = Vec::new();
    let mut s = 0;
    let mut i = 0;
    while let Some(o) = t[i..].find('(') {
        let o = i + o;
        let parsed = t[o + 1..].find(')').and_then(|c| {
            let (a, b) = t[o + 1..o + 1 + c].split_once(',')?;
            let ok = |x: &str| !x.is_empty() && x.bytes().all(|b| b.is_ascii_digit());
            (ok(a) && ok(b)).then(|| (a.parse::<i32>().ok(), b.parse::<i32>().ok(), o + 2 + c))
        });
        match parsed {
            Some((Some(a), Some(b), end)) => {
                out.push((t[s..o].to_owned(), a, b));
                s = end;
                i = end;
            }
            _ => i = o + 1,
        }
    }
    out
}

fn assign_singer(name: &str, line: &mut QrcLine, st: &mut Singers) {
    if !st.aliases.contains_key(name) {
        let up = name.to_uppercase();
        let group = up == "合" || up == "ALL" || up == "合唱";
        let id = if group {
            "v1000".to_owned()
        } else {
            let id = format!("v{}", st.next);
            st.next += 1;
            id
        };
        st.aliases.insert(name.to_owned(), id);
    }
    line.agent = st.aliases.get(name).cloned();
}

fn retime(line: &mut QrcLine) {
    if let (Some(f), Some(l)) = (line.syllables.first(), line.syllables.last()) {
        line.time = f.1;
        line.duration = (l.1 + l.2 - f.1).max(0);
    }
}

fn similarity(a: &str, b: &str) -> f32 {
    let (a, b): (Vec<char>, Vec<char>) = (
        a.to_lowercase().chars().collect(),
        b.to_lowercase().chars().collect(),
    );
    if a.len() < 2 || b.len() < 2 {
        return 0.0;
    }
    let mut map: HashMap<(char, char), i32> = HashMap::new();
    for w in a.windows(2) {
        *map.entry((w[0], w[1])).or_default() += 1;
    }
    let mut hits = 0;
    for w in b.windows(2) {
        if let Some(c) = map.get_mut(&(w[0], w[1])) {
            if *c > 0 {
                *c -= 1;
                hits += 1;
            }
        }
    }
    hits as f32 * 2.0 / (a.len() + b.len() - 2) as f32
}

fn keep_qrc_line(
    t: &mut QrcLine,
    st: &mut Singers,
    early: bool,
    meta: Option<(&str, &str)>,
) -> bool {
    if t.syllables.is_empty() {
        if let Some(c) = &st.current {
            t.agent = Some(c.clone());
        }
        return true;
    }
    if early {
        if let Some((title, artist)) = meta {
            if !title.is_empty() || !artist.is_empty() {
                let b = |p: &str| {
                    p.to_lowercase()
                        .chars()
                        .filter(|c| {
                            c.is_ascii_lowercase()
                                || c.is_ascii_digit()
                                || ('\u{3000}'..='\u{9fff}').contains(c)
                                || ('\u{ac00}'..='\u{d7af}').contains(c)
                        })
                        .collect::<String>()
                };
                let (h, tt, r) = (b(&t.text), b(title), b(artist));
                if (!tt.is_empty() && h.contains(&tt) && !r.is_empty() && h.contains(&r))
                    || (!tt.is_empty()
                        && h.contains(&tt)
                        && r.is_empty()
                        && h.chars().count() < tt.chars().count() + 15)
                    || (!r.is_empty() && h == r)
                {
                    return false;
                }
                if similarity(&t.text, &format!("{title} {artist}")) > 0.5 {
                    return false;
                }
            }
        }
        if t.syllables.len() > 2
            && t.syllables
                .iter()
                .all(|s| (s.2 - t.syllables[0].2).abs() < 10)
        {
            return false;
        }
    }
    if let Some(c) = &st.current {
        t.agent = Some(c.clone());
    }
    let mut r = String::new();
    let mut o = 0;
    for p in &t.syllables {
        r.push_str(&p.0);
        o += 1;
        if r.contains(':') || r.contains('：') {
            break;
        }
        if r.chars().count() > 40 {
            return true;
        }
    }
    let Some(ci) = r.find([':', '：']) else {
        return true;
    };
    let name = r[..ci].trim().to_owned();
    let after = &r[ci + r[ci..].chars().next().unwrap().len_utf8()..];
    if name.is_empty() {
        return true;
    }
    if after.trim().is_empty() {
        if is_credit_label(&name) {
            return false;
        }
        if name.chars().count() <= 30 {
            t.syllables.drain(..o);
            t.text = t.text.get(r.len()..).unwrap_or_default().to_owned();
            assign_singer(&name, t, st);
            st.current = st.aliases.get(&name).cloned();
            retime(t);
        }
        return true;
    }
    if is_credit_label(&name) {
        return false;
    }
    if name.chars().count() > 20 {
        return true;
    }
    let rest = after.trim_start().to_owned();
    let u = o - 1;
    let tail = t.syllables[u]
        .0
        .find([':', '：'])
        .map(|i| {
            t.syllables[u].0[i..]
                .chars()
                .skip(1)
                .collect::<String>()
                .trim_start()
                .to_owned()
        })
        .unwrap_or_default();
    if !tail.is_empty() {
        t.syllables[u].0 = tail;
        t.syllables.drain(..u);
    } else {
        t.syllables.drain(..o);
    }
    assign_singer(&name, t, st);
    st.current = st.aliases.get(&name).cloned();
    t.text = rest;
    retime(t);
    true
}

pub fn parse_qrc(text: &str, song_ms: i32, meta: Option<(&str, &str)>) -> Vec<Line> {
    if text.is_empty() {
        return Vec::new();
    }
    let content = qrc_content(text);
    let mut r: Vec<QrcLine> = Vec::new();
    let mut st = Singers {
        aliases: HashMap::new(),
        next: 1,
        current: None,
    };
    for a in content.split('\n') {
        let i = a.trim();
        if i.is_empty()
            || (i.starts_with('[')
                && i[1..]
                    .find(':')
                    .is_some_and(|c| c > 0 && i[1..1 + c].chars().all(|ch| ch.is_ascii_alphabetic())))
        {
            continue;
        }
        let Some((time, duration, rest)) = qrc_header(i) else {
            continue;
        };
        let syllables = qrc_syllables(rest);
        let text = syllables.iter().map(|s| s.0.as_str()).collect::<String>();
        let mut g = QrcLine {
            time,
            duration,
            text,
            syllables,
            agent: None,
        };
        let early = r.len() < 5;
        if keep_qrc_line(&mut g, &mut st, early, meta) {
            r.push(g);
        }
    }
    if r.is_empty() {
        return Vec::new();
    }
    let n = r.len();
    let lines = (0..n)
        .map(|i| {
            let a = &r[i];
            let mut parts: Vec<Part> = a
                .syllables
                .iter()
                .map(|(t, s, d)| Part {
                    start: *s,
                    dur: *d,
                    text: t.clone(),
                    bg: false,
                })
                .collect();
            let mut u = a.duration;
            if u == 0 && i + 1 < n {
                u = (r[i + 1].time - a.time).max(0);
            } else if u == 0 {
                u = (song_ms - a.time).max(0);
            }
            if let Some(f) = parts.last_mut() {
                if f.dur == 0 {
                    f.dur = if i + 1 < n {
                        (r[i + 1].time - f.start).max(0)
                    } else {
                        (song_ms - f.start).max(0)
                    };
                }
            }
            Line {
                start: a.time,
                dur: u,
                text: a.text.clone(),
                parts,
                agent: a.agent.clone(),
                ..Default::default()
            }
        })
        .collect();
    insert_instrumentals(lines, song_ms)
}

fn qrc_songwriters(text: &str) -> Vec<String> {
    let mut n = Vec::new();
    for s in qrc_content(text).split('\n') {
        if let Some((_, _, rest)) = qrc_header(s.trim()) {
            let t: String = qrc_syllables(rest).into_iter().map(|s| s.0).collect();
            n.extend(writers_on(&t));
        }
    }
    dedup(n)
}

pub struct Ttml {
    pub lines: Vec<Line>,
    pub word_synced: bool,
    pub language: Option<String>,
    pub songwriters: Vec<String>,
}

pub fn ttml_time(t: &str) -> i32 {
    let t = t.trim();
    if t.is_empty() {
        return 0;
    }
    for (suffix, mul) in [
        ("ms", 1.0),
        ("h", 3_600_000.0),
        ("m", 60_000.0),
        ("s", 1000.0),
    ] {
        if let Some(n) = t.strip_suffix(suffix) {
            if !n.is_empty() && n.bytes().all(|b| b.is_ascii_digit() || b == b'.') {
                return (n.parse::<f64>().unwrap_or(0.0) * mul).round() as i32;
            }
        }
    }
    let s: Vec<f64> = t
        .split(':')
        .map(|p| {
            p.chars()
                .filter(|c| c.is_ascii_digit() || *c == '.')
                .collect::<String>()
                .parse::<f64>()
                .unwrap_or(0.0)
        })
        .collect();
    let ms = match s.len() {
        1 => s[0] * 1000.0,
        2 => s[0].trunc() * 60_000.0 + s[1] * 1000.0,
        3 => s[0].trunc() * 3_600_000.0 + s[1].trunc() * 60_000.0 + s[2] * 1000.0,
        _ => 0.0,
    };
    ms.round() as i32
}

fn bind_prefixes(t: &str) -> String {
    let Some(start) = t.find("<tt") else {
        return t.to_owned();
    };
    let Some(len) = t[start..].find('>') else {
        return t.to_owned();
    };
    let tag = &t[start..start + len + 1];
    let mut declared: Vec<String> = vec!["xml".into(), "xmlns".into()];
    for (i, _) in tag.match_indices("xmlns:") {
        let name: String = tag[i + 6..]
            .chars()
            .take_while(|c| c.is_alphanumeric() || matches!(c, '_' | '.' | '-'))
            .collect();
        declared.push(name);
    }
    let mut used: Vec<String> = Vec::new();
    let chars: Vec<char> = t.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let at_tag = chars[i] == '<' || (chars[i] == '/' && i > 0 && chars[i - 1] == '<');
        let at_attr = chars[i].is_whitespace();
        if at_tag || at_attr {
            let mut j = i + 1;
            let mut name = String::new();
            while j < chars.len()
                && (chars[j].is_alphanumeric() || matches!(chars[j], '_' | '.' | '-'))
            {
                name.push(chars[j]);
                j += 1;
            }
            if !name.is_empty()
                && name.starts_with(|c: char| c.is_ascii_alphabetic())
                && j < chars.len()
                && chars[j] == ':'
            {
                let ok = if at_attr {
                    let mut k = j + 1;
                    while k < chars.len()
                        && (chars[k].is_alphanumeric() || matches!(chars[k], '_' | '.' | '-'))
                    {
                        k += 1;
                    }
                    while k < chars.len() && chars[k].is_whitespace() {
                        k += 1;
                    }
                    k < chars.len() && chars[k] == '='
                } else {
                    true
                };
                if ok && !used.contains(&name) {
                    used.push(name);
                }
            }
        }
        i += 1;
    }
    let missing: Vec<&String> = used.iter().filter(|u| !declared.contains(u)).collect();
    if missing.is_empty() {
        return t.to_owned();
    }
    let extra: String = missing
        .iter()
        .map(|m| format!(" xmlns:{m}=\"urn:braccato:unbound:{m}\""))
        .collect();
    let new_tag = format!("{}{}>", &tag[..tag.len() - 1], extra);
    t.replacen(tag, &new_tag, 1)
}

fn attr<'a>(n: roxmltree::Node<'a, '_>, name: &str) -> Option<&'a str> {
    n.attributes().find(|a| a.name() == name).map(|a| a.value())
}

fn span_text(n: roxmltree::Node) -> String {
    let mut s = String::new();
    for c in n.children() {
        if let Some(t) = c.text().filter(|_| c.is_text()) {
            s.push_str(t);
        } else if c.is_element() && c.tag_name().name() == "span" {
            s.push_str(&span_text(c));
        }
    }
    s
}

fn ttml_parts(node: roxmltree::Node, line_start: i32) -> (Vec<Part>, String, bool) {
    let mut s = String::new();
    let mut e: Vec<Part> = Vec::new();
    let mut timed = false;
    for u in node.children() {
        let bg = u.is_element() && attr(u, "role") == Some("x-bg");
        let group: Vec<roxmltree::Node> = if bg { u.children().collect() } else { vec![u] };
        for m in group {
            if m.is_text() {
                let t = m.text().unwrap_or_default();
                if t.is_empty() {
                    continue;
                }
                s.push_str(t);
                let start = e.last().map_or(line_start, |p| p.start + p.dur);
                e.push(Part {
                    start,
                    dur: 0,
                    text: t.to_owned(),
                    bg,
                });
            } else if m.is_element() && m.tag_name().name() == "span" {
                let p = span_text(m);
                if p.is_empty() {
                    continue;
                }
                let b = ttml_time(attr(m, "begin").unwrap_or_default());
                let h = ttml_time(attr(m, "end").unwrap_or_default());
                e.push(Part {
                    start: b,
                    dur: (h - b).max(0),
                    text: p.clone(),
                    bg,
                });
                s.push_str(&p);
                timed = true;
            }
        }
    }
    if !timed {
        e.clear();
    }
    (e, s, timed)
}

pub fn parse_ttml(text: &str, song_ms: i32) -> Ttml {
    let empty = |language| Ttml {
        lines: Vec::new(),
        word_synced: false,
        language,
        songwriters: Vec::new(),
    };
    let src = bind_prefixes(&text.replace("\\\"", "\""));
    let Ok(doc) = roxmltree::Document::parse_with_options(
        &src,
        roxmltree::ParsingOptions {
            allow_dtd: true,
            ..Default::default()
        },
    ) else {
        return empty(None);
    };
    let tt = doc.root_element();
    if tt.tag_name().name() != "tt" {
        return empty(None);
    }
    let body = tt.children().find(|n| n.tag_name().name() == "body");
    let language = attr(tt, "lang")
        .or_else(|| body.and_then(|b| attr(b, "lang")))
        .map(str::to_owned);
    let Some(body) = body else {
        return empty(language);
    };
    let head_meta = tt
        .children()
        .find(|n| n.tag_name().name() == "head")
        .and_then(|h| h.children().find(|n| n.tag_name().name() == "metadata"));
    let mut agents: HashMap<String, String> = HashMap::new();
    if let Some(m) = head_meta {
        let mut k = 0;
        for a in m.children().filter(|n| n.tag_name().name() == "agent") {
            let Some(id) = attr(a, "id") else {
                continue;
            };
            let kind = attr(a, "type").unwrap_or_default();
            if kind == "person" || kind == "character" {
                k += 1;
                agents.insert(id.to_owned(), format!("v{k}"));
            } else {
                agents.insert(id.to_owned(), "v1000".to_owned());
            }
        }
    }
    let ps: Vec<(roxmltree::Node, Option<&str>)> = body
        .children()
        .filter(|n| n.tag_name().name() == "div")
        .flat_map(|d| {
            d.children()
                .filter(|n| n.tag_name().name() == "p")
                .map(move |p| (p, attr(d, "songPart")))
        })
        .collect();
    if ps.is_empty() {
        return empty(language);
    }
    let mut lines: Vec<Line> = Vec::new();
    let mut word_synced = false;
    for (p, section) in ps {
        let Some(begin) = attr(p, "begin") else {
            continue;
        };
        let start = ttml_time(begin);
        let end = ttml_time(attr(p, "end").unwrap_or_default());
        let (parts, text, timed) = ttml_parts(p, start);
        word_synced |= timed;
        let agent =
            attr(p, "agent").map(|a| agents.get(a).cloned().unwrap_or_else(|| a.to_owned()));
        lines.push(Line {
            start,
            dur: end - start,
            text,
            parts,
            agent,
            section: section.map(str::to_owned),
            ..Default::default()
        });
    }
    let song = attr(body, "dur").map(ttml_time).unwrap_or(song_ms);
    let songwriters = {
        let mut n = Vec::new();
        if let Some(m) = head_meta {
            if let Some(sw) = m.descendants().find(|n| n.tag_name().name() == "songwriters") {
                for w in sw.children().filter(|n| n.tag_name().name() == "songwriter") {
                    n.push(span_text(w));
                }
            }
            for meta in m.children().filter(|n| n.tag_name().name() == "meta") {
                if matches!(attr(meta, "key"), Some("songwriter" | "songwriters")) {
                    if let Some(v) = attr(meta, "value") {
                        n.push(v.to_owned());
                    }
                }
            }
        }
        dedup(n)
    };
    Ttml {
        lines: insert_instrumentals(lines, song),
        word_synced,
        language,
        songwriters,
    }
}
