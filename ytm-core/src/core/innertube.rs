//! Direct InnerTube `/player` call using `VISIONOS`, `VISIONOS_HLS`, and `IOS_PRODUCER`.
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/innertube.rs`. On Android, `hls_audio`
//! returns the media playlist `.m3u8` URL (itag 234, AAC-LC) directly so Media3
//! `HlsMediaSource` fetches and decodes segments natively.

use serde_json::{Value, json};

use crate::core::locale::ENGLISH;

pub const UA: &str = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
pub const IOS_PRODUCER_UA: &str =
    "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Want {
    Play,
    Aac,
    Opus,
}

#[derive(Clone, Debug)]
pub struct Stream {
    pub url: String,
    pub size: u64,
    pub duration_ms: u64,
    /// dB above YouTube's -14 LUFS loudness target (positive = louder).
    pub loudness_db: Option<f32>,
    /// Opus in WebM; otherwise AAC in MP4.
    pub opus: bool,
    pub itag: u32,
    pub bitrate: Option<u64>,
    pub mime_type: String,
}

#[derive(Clone, Debug)]
pub struct HlsManifest {
    pub playlist_url: String,
    pub duration_ms: u64,
    pub loudness_db: Option<f32>,
    pub itag: u32,
    pub bitrate: Option<u64>,
}

pub fn bitrate(format: &Value) -> Option<u64> {
    format["averageBitrate"]
        .as_u64()
        .or_else(|| format["bitrate"].as_u64())
        .filter(|&b| b > 0)
}

pub fn loudness(resp: &Value, format: &Value) -> Option<f32> {
    format["loudnessDb"].as_f64().map(|v| v as f32).or_else(|| {
        let a = &resp["playerConfig"]["audioConfig"];
        let track = a["trackAbsoluteLoudnessLkfs"]
            .as_f64()
            .or_else(|| a["perceptualLoudnessDb"].as_f64())?;
        Some((track - a["loudnessTargetLkfs"].as_f64().unwrap_or(-14.0)) as f32)
    })
}

/// Picks the format with `itag` matching the original audio track (avoiding auto-dubs).
pub fn audio_format(formats: &[Value], itag: u64) -> Option<&Value> {
    let same = || formats.iter().filter(move |f| f["itag"] == itag);
    same()
        .find(|f| f["xtags"].as_str().is_some_and(is_original))
        .or_else(|| same().find(|f| f["audioTrack"]["audioIsDefault"] == true))
        .or_else(|| same().next())
}

fn is_original(xtags: &str) -> bool {
    use base64::Engine;
    const PAIR: &[u8] = b"\x05acont\x12\x08original";
    base64::engine::general_purpose::URL_SAFE_NO_PAD
        .decode(xtags.trim_end_matches('='))
        .is_ok_and(|b| b.windows(PAIR.len()).any(|w| w == PAIR))
}

/// Progressive audio stream from `VISIONOS` (prefers Opus 251, then AAC 140, then HE-AAC 139).
pub async fn audio_stream(
    http: &reqwest::Client,
    video_id: &str,
    visitor_data: &str,
    want: Want,
) -> anyhow::Result<Stream> {
    let resp = player_with(http, video_id, visitor_data, &VISIONOS).await?;
    pick_audio(&resp, video_id, want, "visionOS")
}

/// Progressive AAC fallback via `IOS_PRODUCER` (for Made for Kids tracks refused by `VISIONOS`).
pub async fn ios_producer_audio_stream(
    http: &reqwest::Client,
    video_id: &str,
    visitor_data: &str,
) -> anyhow::Result<Stream> {
    let resp = player_with(http, video_id, visitor_data, &IOS_PRODUCER).await?;
    pick_audio(&resp, video_id, Want::Aac, "iOS Producer")
}

/// HLS audio manifest URL (itag 234 AAC-LC rendition when present, falling back to master manifest)
/// for Media3 `HlsMediaSource` when progressive `VISIONOS` hits the ~1 MiB 403 cutoff.
pub async fn hls_audio(
    http: &reqwest::Client,
    video_id: &str,
    visitor_data: &str,
) -> anyhow::Result<HlsManifest> {
    let resp = player_with(http, video_id, visitor_data, &VISIONOS).await?;
    let master_url = resp["streamingData"]["hlsManifestUrl"]
        .as_str()
        .ok_or_else(|| anyhow::anyhow!("no HLS manifest in visionOS player response"))?;
    let formats = resp["streamingData"]["adaptiveFormats"]
        .as_array()
        .map(Vec::as_slice)
        .unwrap_or_default();
    let aac = audio_format(formats, 140);
    let track = aac.and_then(|f| f["audioTrack"]["id"].as_str());

    let playlist_url = match http
        .get(master_url)
        .header("User-Agent", UA)
        .timeout(std::time::Duration::from_secs(8))
        .send()
        .await
    {
        Ok(r) if r.status().is_success() => {
            let master = r.text().await.unwrap_or_default();
            hls_audio_playlist(&master, "234", track).unwrap_or_else(|| master_url.to_owned())
        }
        _ => master_url.to_owned(),
    };

    let duration_ms = aac
        .and_then(|f| f["approxDurationMs"].as_str())
        .and_then(|d| d.parse().ok())
        .or_else(|| {
            resp["videoDetails"]["lengthSeconds"]
                .as_str()
                .and_then(|s| s.parse::<u64>().ok())
                .map(|s| s * 1000)
        })
        .unwrap_or(0);

    log::info!("visionOS HLS: {video_id} itag 234");
    Ok(HlsManifest {
        playlist_url,
        duration_ms,
        loudness_db: loudness(&resp, aac.unwrap_or(&Value::Null)),
        itag: 234,
        bitrate: aac.and_then(bitrate).or(Some(128_000)),
    })
}

fn pick_audio(resp: &Value, video_id: &str, want: Want, client_label: &str) -> anyhow::Result<Stream> {
    let formats = resp["streamingData"]["adaptiveFormats"]
        .as_array()
        .map(Vec::as_slice)
        .unwrap_or_default();
    let itags: &[u64] = match want {
        Want::Aac => &[140, 139],
        Want::Play | Want::Opus => &[251, 140, 139],
    };
    itags
        .iter()
        .find_map(|itag| {
            let f = audio_format(formats, *itag)?;
            let url = f["url"].as_str()?.to_owned();
            let size = f["contentLength"].as_str().and_then(|s| s.parse().ok()).unwrap_or(0);
            let duration_ms = f["approxDurationMs"]
                .as_str()
                .and_then(|d| d.parse().ok())
                .or_else(|| {
                    resp["videoDetails"]["lengthSeconds"]
                        .as_str()
                        .and_then(|s| s.parse::<u64>().ok())
                        .map(|s| s * 1000)
                })
                .unwrap_or(0);
            let br = bitrate(f);
            let opus = *itag == 251;
            let mime_type = f["mimeType"]
                .as_str()
                .and_then(|m| m.split(';').next())
                .unwrap_or(if opus { "audio/webm" } else { "audio/mp4" })
                .trim()
                .to_owned();
            log::info!(
                "{client_label}: {video_id} itag {itag} ({} kbps)",
                br.unwrap_or(0) / 1000
            );
            Some(Stream {
                url,
                size,
                duration_ms,
                loudness_db: loudness(resp, f),
                opus,
                itag: *itag as u32,
                bitrate: br,
                mime_type,
            })
        })
        .ok_or_else(|| anyhow::anyhow!("no audio stream in {client_label} player response"))
}

fn hls_audio_playlist(master: &str, group: &str, track: Option<&str>) -> Option<String> {
    let group_attr = format!("GROUP-ID=\"{group}\"");
    let renditions = || {
        master.lines().filter(|l| {
            l.starts_with("#EXT-X-MEDIA:")
                && l.contains("TYPE=AUDIO")
                && l.contains(&group_attr)
                && l.contains("URI=\"")
        })
    };
    let wanted = track.map(|t| format!("YT-EXT-AUDIO-CONTENT-ID=\"{t}\""));
    let line = wanted
        .and_then(|w| renditions().find(|l| l.contains(&w)))
        .or_else(|| renditions().next())?;
    let start = line.find("URI=\"")? + 5;
    let rest = &line[start..];
    Some(rest[..rest.find('"')?].to_owned())
}

struct Client {
    name: &'static str,
    id: &'static str,
    version: &'static str,
    ua: &'static str,
    model: &'static str,
    os: &'static str,
    os_version: &'static str,
}

const VISIONOS: Client = Client {
    name: "VISIONOS",
    id: "101",
    version: "1.02",
    ua: UA,
    model: "RealityDevice17,1",
    os: "visionOS",
    os_version: "26.5.23O471",
};

const IOS_PRODUCER: Client = Client {
    name: "IOS_PRODUCER",
    id: "92",
    version: "0.147.945",
    ua: IOS_PRODUCER_UA,
    model: "iPhone16,2",
    os: "iPhone",
    os_version: "18.3.2.22D82",
};

async fn player_with(
    http: &reqwest::Client,
    video_id: &str,
    visitor_data: &str,
    client: &Client,
) -> anyhow::Result<Value> {
    let body = json!({
        "context": {
            "client": {
                "clientName": client.name,
                "clientVersion": client.version,
                "deviceMake": "Apple",
                "deviceModel": client.model,
                "userAgent": client.ua,
                "osName": client.os,
                "osVersion": client.os_version,
                "hl": ENGLISH.hl,
                "gl": ENGLISH.gl,
                "visitorData": visitor_data,
            }
        },
        "videoId": video_id,
        "contentCheckOk": true,
        "racyCheckOk": true,
    });
    let resp: Value = http
        .post("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
        .header("User-Agent", client.ua)
        .header("X-YouTube-Client-Name", client.id)
        .header("X-YouTube-Client-Version", client.version)
        .header("X-Goog-Visitor-Id", visitor_data)
        .header("Origin", "https://www.youtube.com")
        .timeout(std::time::Duration::from_secs(10))
        .json(&body)
        .send()
        .await?
        .error_for_status()?
        .json()
        .await?;

    let status = &resp["playabilityStatus"];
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
    Ok(resp)
}

#[derive(Debug)]
pub struct Refused {
    pub status: String,
    pub reason: String,
}

impl std::fmt::Display for Refused {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}: {}", self.status, self.reason)
    }
}

impl std::error::Error for Refused {}
