//! YouTube Music InnerTube API transport (`WEB_REMIX`).
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/ytmapi.rs` for Android:
//! - Uses `ClockInfo` supplied by Kotlin instead of `localzone` / `libc::localtime_r`.
//! - Uses `reqwest::Client` passed from `CoreHandle` so proxy changes apply cleanly.
//! - Uses `platform::proxy::BotCheck` redirect guard without leaking challenge URLs.

use std::error::Error as _;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering::Relaxed};
use std::sync::{Arc, RwLock};
use std::time::Duration;

use serde_json::{Value, json};

use crate::core::locale::Locale;
use crate::core::webmusic::{self, Session};
use crate::platform::clock::ClockInfo;
use crate::platform::proxy::BotCheck;

const ORIGIN: &str = "https://music.youtube.com";
const FALLBACK_VERSION: &str = "1.20261006.10.00";
const REFRESH: Duration = Duration::from_secs(24 * 3600);
const CONSENT: &str = "SOCS=CAISAiAD";

#[derive(Default, Clone, serde::Serialize, serde::Deserialize)]
struct Web {
    version: String,
    visitor_data: String,
    at: u64,
}

pub struct Api {
    file: PathBuf,
    http: RwLock<reqwest::Client>,
    web: tokio::sync::Mutex<Option<Web>>,
    account: RwLock<Option<Arc<Session>>>,
    epoch: AtomicU64,
    clock: RwLock<ClockInfo>,
    unavailable: AtomicBool,
    failed_at: AtomicU64,
    signed_out: AtomicBool,
    paused_until: AtomicU64,
    refusals: AtomicU64,
    rotated_at: AtomicU64,
    restricted: AtomicBool,
    locale: RwLock<Locale>,
}

#[derive(Debug)]
pub struct Unavailable;

impl std::fmt::Display for Unavailable {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("YouTube Music tidak tersedia di wilayah koneksi ini")
    }
}

impl std::error::Error for Unavailable {}

#[derive(Debug)]
pub struct ApiError {
    pub status: u16,
    pub msg: String,
}

impl std::fmt::Display for ApiError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match (self.status, self.msg.is_empty()) {
            (401, _) => f.write_str("Sesi berakhir, silakan masuk kembali"),
            (_, true) => write!(f, "HTTP {}", self.status),
            (_, false) => write!(f, "HTTP {}: {}", self.status, self.msg),
        }
    }
}

impl std::error::Error for ApiError {}

fn hit_bot_check(e: &reqwest::Error) -> bool {
    let mut cur: Option<&(dyn std::error::Error + 'static)> = e.source();
    while let Some(err) = cur {
        if err.is::<BotCheck>() {
            return true;
        }
        cur = err.source();
    }
    false
}

fn sent(e: reqwest::Error) -> anyhow::Error {
    if hit_bot_check(&e) {
        anyhow::Error::new(BotCheck)
    } else {
        e.without_url().into()
    }
}

fn short_page(html: &str, consent: bool) -> anyhow::Error {
    let lower = html.to_ascii_lowercase();
    if ["google.com/sorry", "unusual traffic", "recaptcha"]
        .iter()
        .any(|m| lower.contains(m))
    {
        anyhow::Error::new(BotCheck)
    } else if consent {
        anyhow::anyhow!("music.youtube.com asked to accept its cookies first")
    } else if html.trim().is_empty() {
        anyhow::anyhow!("music.youtube.com sent an empty page")
    } else {
        anyhow::Error::new(Unavailable)
    }
}

impl Api {
    pub fn new(
        data_dir: &Path,
        http: reqwest::Client,
        clock: ClockInfo,
        locale: Locale,
        cookie: Option<String>,
    ) -> Self {
        let file = data_dir.join("ytmapi.json");
        let web = std::fs::read(&file)
            .ok()
            .and_then(|b| serde_json::from_slice::<Web>(&b).ok());
        let account = cookie
            .filter(|c| c.contains("SAPISID="))
            .map(|c| Arc::new(Session::new(c, 0, None)));
        Self {
            file,
            http: RwLock::new(http),
            web: tokio::sync::Mutex::new(web),
            account: RwLock::new(account),
            epoch: AtomicU64::new(1),
            clock: RwLock::new(clock),
            unavailable: AtomicBool::new(false),
            failed_at: AtomicU64::new(0),
            signed_out: AtomicBool::new(false),
            paused_until: AtomicU64::new(0),
            refusals: AtomicU64::new(0),
            rotated_at: AtomicU64::new(0),
            restricted: AtomicBool::new(false),
            locale: RwLock::new(locale),
        }
    }

    pub fn http(&self) -> reqwest::Client {
        self.http.read().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn set_http(&self, client: reqwest::Client) {
        *self.http.write().unwrap_or_else(|e| e.into_inner()) = client;
    }

    pub fn set_clock(&self, clock: ClockInfo) {
        *self.clock.write().unwrap_or_else(|e| e.into_inner()) = clock;
    }

    pub fn clock(&self) -> ClockInfo {
        self.clock.read().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn set_locale(&self, locale: Locale) {
        *self.locale.write().unwrap_or_else(|e| e.into_inner()) = locale;
    }

    pub fn locale(&self) -> Locale {
        *self.locale.read().unwrap_or_else(|e| e.into_inner())
    }

    pub fn account(&self) -> Option<Arc<Session>> {
        self.account.read().unwrap_or_else(|e| e.into_inner()).clone()
    }

    pub fn epoch(&self) -> u64 {
        self.epoch.load(Relaxed)
    }

    pub fn set_cookie(&self, cookie: String) {
        let mut slot = self.account.write().unwrap_or_else(|e| e.into_inner());
        *slot = Some(Arc::new(Session::new(cookie, 0, None)));
        self.reset_session_state();
        self.epoch.fetch_add(1, Relaxed);
    }

    pub fn sign_out(&self) {
        let mut slot = self.account.write().unwrap_or_else(|e| e.into_inner());
        *slot = None;
        self.reset_session_state();
        self.epoch.fetch_add(1, Relaxed);
    }

    fn reset_session_state(&self) {
        self.signed_out.store(false, Relaxed);
        self.rotated_at.store(0, Relaxed);
        self.refusals.store(0, Relaxed);
        self.paused_until.store(0, Relaxed);
    }

    pub fn limited(&self) -> bool {
        self.paused_until.load(Relaxed) > crate::core::unix_ms()
    }

    async fn wait_if_paused(&self) {
        loop {
            let (until, now) = (self.paused_until.load(Relaxed), crate::core::unix_ms());
            if until <= now {
                return;
            }
            tokio::time::sleep(Duration::from_millis(until - now)).await;
        }
    }

    fn refused(&self, endpoint: &str) {
        const RUN: u64 = 6;
        let n = self.refusals.fetch_add(1, Relaxed) + 1;
        if n < RUN {
            return;
        }
        let ms = 5_000 << (n - RUN).min(3);
        let until = crate::core::unix_ms() + ms;
        if self.paused_until.fetch_max(until, Relaxed) < until {
            log::info!(
                "{endpoint}: YouTube Music is limiting requests; pausing for {} s",
                ms / 1000
            );
        }
    }

    pub fn keep<'a>(&self, used: &Session, set_cookies: impl IntoIterator<Item = &'a str>) {
        let mut slot = self.account.write().unwrap_or_else(|e| e.into_inner());
        let new = slot
            .as_ref()
            .filter(|s| s.same_login(used))
            .and_then(|s| s.updated(set_cookies));
        if let Some(updated) = new {
            *slot = Some(Arc::new(updated));
        }
    }

    fn take_in_replaced(&self) {
        let Some(account) = self.account() else {
            return;
        };
        let lines = account.take_replaced();
        if !lines.is_empty() {
            self.keep(&account, lines.iter().map(String::as_str));
        }
    }

    async fn web(&self, fresh: bool) -> Web {
        let mut slot = self.web.lock().await;
        let now = crate::core::unix_secs();
        let stale = slot.as_ref().is_none_or(|w| {
            fresh || now.saturating_sub(w.at) > REFRESH.as_secs() || w.visitor_data.is_empty()
        });
        let backing_off = now.saturating_sub(self.failed_at.load(Relaxed)) < 20;
        if stale && (!backing_off || fresh) {
            match self.read_web().await {
                Ok(w) => {
                    if let Some(parent) = self.file.parent() {
                        let _ = std::fs::create_dir_all(parent);
                    }
                    let _ = std::fs::write(&self.file, serde_json::to_vec(&w).unwrap_or_default());
                    *slot = Some(w);
                    self.unavailable.store(false, Relaxed);
                }
                Err(e) if e.is::<Unavailable>() => {
                    log::warn!("{e}");
                    self.unavailable.store(true, Relaxed);
                }
                Err(e) => {
                    log::warn!("couldn't read music.youtube.com: {e:#}");
                    self.failed_at.store(now, Relaxed);
                    if e.is::<BotCheck>() {
                        self.unavailable.store(false, Relaxed);
                    }
                }
            }
        }
        slot.clone().unwrap_or_else(|| Web {
            version: FALLBACK_VERSION.into(),
            ..Default::default()
        })
    }

    async fn read_web(&self) -> anyhow::Result<Web> {
        let resp = self
            .http()
            .get(ORIGIN)
            .header("User-Agent", webmusic::UA)
            .header("Cookie", CONSENT)
            .timeout(Duration::from_secs(20))
            .send()
            .await
            .map_err(sent)?
            .error_for_status()?;
        let consent = resp
            .url()
            .host_str()
            .is_some_and(|h| h.starts_with("consent."));
        let cookie = resp.headers().get_all("set-cookie").iter().find_map(|c| {
            let v = c
                .to_str()
                .ok()?
                .strip_prefix("__Secure-YEC=")?
                .split(';')
                .next()?;
            (!v.is_empty()).then(|| v.to_owned())
        });
        let html = resp.text().await?;
        if !html.contains("\"INNERTUBE_CONTEXT_GL\"") && html.len() < 100_000 {
            return Err(short_page(&html, consent));
        }
        let visitor_data = cookie
            .or_else(|| between(&html, "\"VISITOR_DATA\":\"", "\"").map(str::to_owned))
            .ok_or_else(|| anyhow::anyhow!("no visitor data on the page"))?;
        let version = between(&html, "\"INNERTUBE_CLIENT_VERSION\":\"", "\"")
            .or_else(|| between(&html, "\"INNERTUBE_CONTEXT_CLIENT_VERSION\":\"", "\""))
            .unwrap_or(FALLBACK_VERSION)
            .to_owned();
        log::info!("music.youtube.com client {version}");
        Ok(Web {
            version,
            visitor_data,
            at: crate::core::unix_secs(),
        })
    }

    pub async fn visitor_data(&self, fresh: bool) -> anyhow::Result<String> {
        let w = self.web(fresh).await;
        anyhow::ensure!(
            !w.visitor_data.is_empty(),
            "couldn't get a YouTube visitor ID"
        );
        Ok(w.visitor_data)
    }

    pub async fn call(&self, endpoint: &str, body: Value, auth: bool) -> anyhow::Result<Value> {
        let account = if auth { self.account() } else { None };
        self.call_with(endpoint, body, account.as_deref()).await
    }

    pub async fn call_with(
        &self,
        endpoint: &str,
        body: Value,
        account: Option<&Session>,
    ) -> anyhow::Result<Value> {
        match self.call_once(endpoint, &body, account, false).await {
            Err(e) if account.is_none() && is_retryable(&e) => {
                self.retry_anonymous(endpoint, &body, e).await
            }
            Err(e) if account.is_some() && is_signed_in_retryable(&e) => {
                self.retry_signed_in(endpoint, &body, account, e).await
            }
            r => r,
        }
    }

    async fn retry_anonymous(
        &self,
        endpoint: &str,
        body: &Value,
        e: anyhow::Error,
    ) -> anyhow::Result<Value> {
        let mut last = e;
        for (i, wait) in [500u64, 1_500, 3_000].into_iter().enumerate() {
            let stale = last
                .downcast_ref::<ApiError>()
                .is_some_and(|a| a.status == 400);
            let fresh = stale || i == 2;
            tokio::time::sleep(Duration::from_millis(wait + crate::core::unix_ms() % 300)).await;
            match self.call_once(endpoint, body, None, fresh).await {
                Err(e) if is_retryable(&e) => last = e,
                r => return r,
            }
        }
        Err(last)
    }

    async fn retry_signed_in(
        &self,
        endpoint: &str,
        body: &Value,
        account: Option<&Session>,
        e: anyhow::Error,
    ) -> anyhow::Result<Value> {
        let mut last = e;
        for wait in [700u64, 2_000, 4_000] {
            tokio::time::sleep(Duration::from_millis(wait + crate::core::unix_ms() % 300)).await;
            match self.call_once(endpoint, body, account, false).await {
                Err(e) if is_signed_in_retryable(&e) => last = e,
                r => return r,
            }
        }
        Err(last)
    }

    async fn call_once(
        &self,
        endpoint: &str,
        body: &Value,
        account: Option<&Session>,
        fresh: bool,
    ) -> anyhow::Result<Value> {
        let mut web = self.web(fresh).await;
        if account.is_some() {
            self.wait_if_paused().await;
            self.take_in_replaced();
        }
        let current = account.and_then(|a| {
            let c = self.account().filter(|c| c.same_login(a))?;
            Some(if c.channel() == a.channel() {
                c
            } else {
                Arc::new(c.on_channel(a.channel().map(str::to_owned)))
            })
        });
        let account = current.as_deref().or(account);
        if let Some(v) = account.and_then(|a| a.visitor_data.clone()) {
            web.visitor_data = v;
        }
        anyhow::ensure!(!self.unavailable.load(Relaxed), Unavailable);

        let mut payload = body.clone();
        let shared = self.locale();
        let clock = self.clock();
        let named = |key: &str| body["context"]["client"][key].as_str().map(str::to_owned);
        let hl = named("hl").unwrap_or_else(|| shared.hl.to_owned());
        let gl = named("gl").unwrap_or_else(|| shared.gl.to_owned());

        payload["context"] = json!({
            "client": {
                "clientName": "WEB_REMIX",
                "clientVersion": web.version,
                "platform": "DESKTOP",
                "originalUrl": ORIGIN,
                "visitorData": web.visitor_data,
                "hl": hl,
                "gl": gl,
                "timeZone": clock.tz_name,
                "utcOffsetMinutes": clock.utc_offset_minutes,
            },
            "request": {"useSsl": true},
            "user": {"lockedSafetyMode": false},
        });
        if self.restricted.load(Relaxed) {
            payload["context"]["user"]["enableSafetyMode"] = true.into();
        }

        let mut req = self
            .http()
            .post(format!("{ORIGIN}/youtubei/v1/{endpoint}?prettyPrint=false"))
            .header("User-Agent", webmusic::UA)
            .header("Origin", ORIGIN)
            .header("X-Origin", ORIGIN)
            .header("Referer", ORIGIN)
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", &web.version)
            .timeout(Duration::from_secs(15));
        if !web.visitor_data.is_empty() {
            req = req.header("X-Goog-Visitor-Id", &web.visitor_data);
        }
        req = match account {
            Some(a) => a.sign(req, ORIGIN)?,
            None => req.header("Cookie", CONSENT),
        };

        let resp = req.json(&payload).send().await.map_err(sent)?;
        if let Some(a) = account {
            self.keep(
                a,
                resp.headers()
                    .get_all("set-cookie")
                    .iter()
                    .filter_map(|c| c.to_str().ok()),
            );
        }
        let status = resp.status();
        let text = resp.text().await?;
        if status.is_success() {
            if account.is_some() {
                self.refusals.store(0, Relaxed);
            }
        } else {
            let msg = serde_json::from_str::<Value>(&text)
                .ok()
                .and_then(|v| v["error"]["message"].as_str().map(str::to_owned));
            let e = ApiError {
                status: status.as_u16(),
                msg: msg.unwrap_or_default(),
            };
            if account.is_some() && is_throttled(&e) {
                self.refused(endpoint);
            }
            anyhow::bail!(e);
        }
        let v: Value = serde_json::from_str(&text)?;
        if let Some(a) = account {
            if logged_out(&v) && self.account().is_some_and(|cur| cur.same_login(a)) {
                log::warn!("{endpoint}: signed-in request answered as signed out");
                self.signed_out.store(true, Relaxed);
            }
        }
        Ok(v)
    }
}

pub fn logged_out(v: &Value) -> bool {
    v["responseContext"]["serviceTrackingParams"]
        .as_array()
        .into_iter()
        .flatten()
        .flat_map(|s| s["params"].as_array().into_iter().flatten())
        .any(|p| p["key"] == "logged_in" && p["value"] == "0")
}

fn is_retryable(e: &anyhow::Error) -> bool {
    match e.downcast_ref::<ApiError>() {
        Some(a) => a.status == 400 || a.status == 403 || a.status == 429 || a.status >= 500,
        None => e
            .downcast_ref::<reqwest::Error>()
            .is_some_and(reqwest::Error::is_timeout),
    }
}

fn is_throttled(e: &ApiError) -> bool {
    e.status == 403 && !e.msg.to_ascii_lowercase().contains("permission")
}

fn is_signed_in_retryable(e: &anyhow::Error) -> bool {
    e.downcast_ref::<ApiError>().is_some_and(|a| {
        is_throttled(a) || matches!(a.status, 502..=504)
    })
}

pub fn between<'a>(s: &'a str, start: &str, end: &str) -> Option<&'a str> {
    let i = s.find(start)? + start.len();
    let j = s[i..].find(end)?;
    Some(&s[i..i + j])
}
