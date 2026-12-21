//! Signed-in `/player` and session header helper for `WEB_REMIX` (`music.youtube.com`).
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/webmusic.rs` without desktop `vault` file I/O
//! or `uuid` dependency. Secret storage is handled by `platform::vault::Vault` (Android Keystore).

use std::sync::Arc;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use serde_json::{Value, json};
use sha1::{Digest, Sha1};
use url::Url;

use crate::core::innertube::{self, Refused, Stream, Want};
use crate::core::jsc::Solver;
use crate::core::locale::ENGLISH;

pub const UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
const VERSION: &str = "1.20260707.12.00";

fn new_login() -> u64 {
    static NEXT: AtomicU64 = AtomicU64::new(1);
    NEXT.fetch_add(1, Ordering::Relaxed)
}

#[derive(Clone)]
pub struct Session {
    pub cookie: String,
    pub session_index: u32,
    pub page_id: Option<String>,
    pub visitor_data: Option<String>,
    replaced: Arc<Mutex<Vec<String>>>,
    login: u64,
}

impl Session {
    pub fn new(cookie: String, session_index: u32, page_id: Option<String>) -> Self {
        Self {
            cookie,
            session_index,
            page_id,
            visitor_data: None,
            replaced: Default::default(),
            login: new_login(),
        }
    }

    pub fn channel(&self) -> Option<&str> {
        self.page_id.as_deref()
    }

    pub fn on_channel(&self, page_id: Option<String>) -> Self {
        Self {
            page_id,
            ..self.clone()
        }
    }

    pub fn same_login(&self, other: &Self) -> bool {
        self.login == other.login
    }

    fn get(&self, name: &str) -> Option<&str> {
        self.cookie
            .split(';')
            .find_map(|kv| kv.trim().strip_prefix(name)?.strip_prefix('='))
    }

    pub fn has_auth_cookie(&self) -> bool {
        ["SAPISID", "__Secure-1PAPISID"]
            .iter()
            .any(|name| self.get(name).is_some_and(|v| !v.trim().is_empty()))
    }

    fn authorization(&self, origin: &str) -> anyhow::Result<String> {
        let ts = SystemTime::now().duration_since(UNIX_EPOCH)?.as_secs();
        let parts: Vec<String> = [
            ("SAPISIDHASH", "SAPISID"),
            ("SAPISID1PHASH", "__Secure-1PAPISID"),
            ("SAPISID3PHASH", "__Secure-3PAPISID"),
        ]
        .iter()
        .filter_map(|(scheme, cookie)| {
            let sid = self.get(cookie)?;
            let hash = Sha1::digest(format!("{ts} {sid} {origin}"));
            Some(format!("{scheme} {ts}_{hash:x}"))
        })
        .collect();
        anyhow::ensure!(!parts.is_empty(), "signed-in session has no SAPISID cookie");
        Ok(parts.join(" "))
    }

    pub fn sign(
        &self,
        req: reqwest::RequestBuilder,
        origin: &str,
    ) -> anyhow::Result<reqwest::RequestBuilder> {
        let mut req = req
            .header("Cookie", &self.cookie)
            .header("Authorization", self.authorization(origin)?)
            .header("X-Goog-AuthUser", self.session_index.to_string());
        if let Some(p) = &self.page_id {
            req = req.header("X-Goog-PageId", p);
        }
        Ok(req)
    }

    pub fn updated<'a>(&self, set_cookies: impl IntoIterator<Item = &'a str>) -> Option<Self> {
        let year = 1970 + crate::core::unix_secs() / 31_556_952;
        let mut jar: Vec<(String, String)> = self
            .cookie
            .split(';')
            .filter_map(|kv| {
                kv.trim()
                    .split_once('=')
                    .map(|(k, v)| (k.to_owned(), v.to_owned()))
            })
            .collect();
        let mut changed = false;
        for line in set_cookies {
            let mut parts = line.split(';');
            let Some((name, value)) = parts.next().and_then(|kv| kv.trim().split_once('='))
            else {
                continue;
            };
            let attr = |key: &str| {
                parts.clone().find_map(|a| {
                    a.trim()
                        .split_once('=')
                        .filter(|(k, _)| k.eq_ignore_ascii_case(key))
                        .map(|(_, v)| v.trim())
                })
            };
            let wide = attr("domain")
                .is_some_and(|d| d.trim_start_matches('.').eq_ignore_ascii_case("youtube.com"));
            let gone = value.is_empty()
                || attr("max-age").is_some_and(|a| a.parse::<i64>().is_ok_and(|a| a <= 0))
                || attr("expires")
                    .and_then(|e| {
                        e.split(|c: char| !c.is_ascii_digit())
                            .find(|t| t.len() == 4)?
                            .parse::<u64>()
                            .ok()
                    })
                    .is_some_and(|y| y < year);
            if !wide || gone {
                continue;
            }
            match jar.iter_mut().find(|(k, _)| k == name) {
                Some((_, v)) if v == value => {}
                Some((_, v)) => {
                    *v = value.to_owned();
                    changed = true;
                }
                None => {
                    jar.push((name.to_owned(), value.to_owned()));
                    changed = true;
                }
            }
        }
        changed.then(|| Self {
            cookie: jar
                .iter()
                .map(|(k, v)| format!("{k}={v}"))
                .collect::<Vec<_>>()
                .join("; "),
            ..self.clone()
        })
    }

    pub fn take_replaced(&self) -> Vec<String> {
        std::mem::take(&mut *self.replaced.lock().unwrap_or_else(|e| e.into_inner()))
    }

    #[allow(dead_code)]
    async fn player(
        &self,
        http: &reqwest::Client,
        video_id: &str,
        sts: u32,
    ) -> anyhow::Result<Value> {
        let origin = "https://music.youtube.com";
        let body = json!({
            "context": {"client": {"clientName": "WEB_REMIX", "clientVersion": VERSION, "hl": ENGLISH.hl, "gl": ENGLISH.gl}},
            "videoId": video_id,
            "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS", "signatureTimestamp": sts}},
            "contentCheckOk": true,
            "racyCheckOk": true,
        });
        let req = http
            .post(format!("{origin}/youtubei/v1/player?prettyPrint=false"))
            .header("User-Agent", UA)
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", VERSION)
            .header("Origin", origin)
            .header("X-Origin", origin)
            .timeout(std::time::Duration::from_secs(12));
        let resp = self.sign(req, origin)?.json(&body).send().await?;
        let lines: Vec<String> = resp
            .headers()
            .get_all("set-cookie")
            .iter()
            .filter_map(|c| c.to_str().ok().map(str::to_owned))
            .collect();
        if !lines.is_empty() {
            self.replaced
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .extend(lines);
        }
        let v: Value = resp.error_for_status()?.json().await?;
        let status = &v["playabilityStatus"];
        if status["status"] != "OK" {
            return Err(Refused {
                status: status["status"].as_str().unwrap_or("UNPLAYABLE").to_owned(),
                reason: status["reason"]
                    .as_str()
                    .unwrap_or("no reason given")
                    .to_owned(),
            }
            .into());
        }
        Ok(v)
    }

    #[allow(dead_code)]
    pub async fn audio_stream(
        &self,
        http: &reqwest::Client,
        solver: &Solver,
        video_id: &str,
        want: Want,
    ) -> anyhow::Result<Stream> {
        let player = solver.player(http).await?;
        let resp = self.player(http, video_id, player.sts).await?;
        let formats = resp["streamingData"]["adaptiveFormats"]
            .as_array()
            .map(Vec::as_slice)
            .unwrap_or_default();
        let f = pick_format(formats, want)
            .ok_or_else(|| anyhow::anyhow!("no audio stream in web player response"))?;
        let size = f["contentLength"]
            .as_str()
            .and_then(|s| s.parse().ok())
            .unwrap_or(0);
        let duration_ms = f["approxDurationMs"]
            .as_str()
            .and_then(|d| d.parse().ok())
            .unwrap_or(0);
        let loudness_db = innertube::loudness(&resp, f);

        let (raw, cipher) = match f["url"].as_str() {
            Some(u) => (u.to_owned(), None),
            None => {
                let c = f["signatureCipher"]
                    .as_str()
                    .ok_or_else(|| anyhow::anyhow!("format has no URL"))?;
                let q: Vec<(String, String)> = Url::parse(&format!("http://x/?{c}"))?
                    .query_pairs()
                    .into_owned()
                    .collect();
                let get = |k: &str| q.iter().find(|(key, _)| key == k).map(|(_, v)| v.clone());
                let url = get("url").ok_or_else(|| anyhow::anyhow!("cipher has no url"))?;
                let s = get("s").ok_or_else(|| anyhow::anyhow!("cipher has no signature"))?;
                (url, Some((s, get("sp").unwrap_or_else(|| "signature".into()))))
            }
        };
        let mut url = Url::parse(&raw)?;
        let mut pairs: Vec<(String, String)> = url.query_pairs().into_owned().collect();
        let n = pairs.iter().find(|(k, _)| k == "n").map(|(_, v)| v.clone());
        let (n_out, sig_out) = solver
            .solve(&player, n, cipher.as_ref().map(|(s, _)| s.clone()))
            .await?;
        if let Some(n) = n_out {
            pairs
                .iter_mut()
                .filter(|(k, _)| k == "n")
                .for_each(|(_, v)| *v = n.clone());
        }
        if let (Some(sig), Some((_, sp))) = (sig_out, cipher) {
            pairs.push((sp, sig));
        }
        url.query_pairs_mut().clear().extend_pairs(pairs);
        let itag = f["itag"].as_u64().unwrap_or(0) as u32;
        let opus = is_opus(f);
        let mime_type = f["mimeType"]
            .as_str()
            .and_then(|m| m.split(';').next())
            .unwrap_or(if opus { "audio/webm" } else { "audio/mp4" })
            .trim()
            .to_owned();
        Ok(Stream {
            url: url.into(),
            size,
            duration_ms,
            loudness_db,
            opus,
            itag,
            bitrate: innertube::bitrate(f),
            mime_type,
        })
    }
}

fn pick_format(formats: &[Value], want: Want) -> Option<&Value> {
    let itags: &[u64] = match want {
        Want::Play => &[774, 141, 251, 140, 139],
        Want::Aac => &[141, 140, 139],
        Want::Opus => &[774, 251, 141, 140, 139],
    };
    itags
        .iter()
        .find_map(|itag| innertube::audio_format(formats, *itag))
}

fn is_opus(format: &Value) -> bool {
    format["mimeType"]
        .as_str()
        .is_some_and(|m| m.starts_with("audio/webm") && m.contains("opus"))
}
