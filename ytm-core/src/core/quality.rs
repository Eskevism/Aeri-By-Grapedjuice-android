//! What the playing song's audio is: its codec, bitrate, and origin.
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/quality.rs`. File-header inspection
//! using `lofty` is gated behind `#[cfg(feature = "local-files")]` so MVP Phase 1
//! builds without `lofty`.

/// The audio codec of a stream or file.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Codec {
    Opus,
    Aac,
    Mp3,
    Flac,
    Alac,
    Wav,
    Unknown,
}

impl Codec {
    pub fn from_ext(ext: &str) -> Self {
        match ext.to_ascii_lowercase().as_str() {
            "opus" | "ogg" | "oga" | "webm" | "weba" => Codec::Opus,
            "flac" => Codec::Flac,
            "wav" | "wave" => Codec::Wav,
            "alac" => Codec::Alac,
            "m4a" | "mp4" | "aac" | "m4b" => Codec::Aac,
            "mp3" => Codec::Mp3,
            _ => Codec::Unknown,
        }
    }

    pub fn lossless(self) -> bool {
        matches!(self, Codec::Flac | Codec::Alac | Codec::Wav)
    }

    pub fn from_url(url: &str) -> Self {
        let path = url.split(['?', '#']).next().unwrap_or_default();
        let name = path.rsplit('/').next().unwrap_or_default();
        name.rsplit_once('.')
            .map_or(Codec::Unknown, |(_, ext)| Self::from_ext(ext))
    }

    pub fn name(self) -> Option<&'static str> {
        match self {
            Codec::Opus => Some("Opus"),
            Codec::Aac => Some("AAC"),
            Codec::Mp3 => Some("MP3"),
            Codec::Flac => Some("FLAC"),
            Codec::Alac => Some("ALAC"),
            Codec::Wav => Some("WAV"),
            Codec::Unknown => None,
        }
    }
}

/// Where the playing audio came from.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Origin {
    Stream,
    Premium,
    Downloaded { ext: String },
    Podcast,
    Cached { premium: bool },
    Source { name: String },
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StreamInfo {
    pub codec: Codec,
    pub itag: Option<u32>,
    pub kbps: Option<u32>,
    pub bit_depth: Option<u32>,
    pub sample_rate: Option<u32>,
    pub origin: Origin,
}

/// Average bitrate (kbps) of `bytes` over `duration_ms`, else `fallback_bps`.
pub fn kbps(bytes: u64, duration_ms: u64, fallback_bps: Option<u64>) -> Option<u32> {
    let avg = (bytes > 0 && duration_ms > 0)
        .then(|| (bytes * 8 + duration_ms / 2) / duration_ms);
    avg.or_else(|| fallback_bps.map(|b| (b + 500) / 1000))
        .filter(|&k| k > 0)
        .map(|k| k.min(u32::MAX as u64) as u32)
}

impl StreamInfo {
    pub fn new(codec: Codec, itag: Option<u32>, kbps: Option<u32>, origin: Origin) -> Self {
        Self {
            codec,
            itag,
            kbps: kbps.filter(|&k| k > 0),
            bit_depth: None,
            sample_rate: None,
            origin,
        }
    }

    pub fn short(&self) -> Option<String> {
        join(self.parts(false))
    }

    pub fn full(&self) -> Option<String> {
        join(self.parts(true))
    }

    fn parts(&self, rate: bool) -> Vec<String> {
        let lossless = self.codec.lossless();
        let mut out: Vec<String> = self.codec.name().map(str::to_owned).into_iter().collect();
        if lossless {
            out.extend(self.bit_depth.filter(|&b| b > 0).map(|b| format!("{b}-bit")));
        } else {
            out.extend(self.kbps.filter(|&k| k > 0).map(|k| format!("{k} kbps")));
        }
        if rate || lossless {
            out.extend(
                self.sample_rate
                    .filter(|&r| r > 0)
                    .map(|r| format!("{} kHz", r as f64 / 1000.0)),
            );
        }
        out
    }

    pub fn origin_label(&self) -> String {
        match &self.origin {
            Origin::Stream => "YouTube Music".to_owned(),
            Origin::Premium => "YouTube Music Premium".to_owned(),
            Origin::Downloaded { ext } => format!("Downloaded ({ext})"),
            Origin::Podcast => "Podcast RSS".to_owned(),
            Origin::Cached { premium: false } => "Cached".to_owned(),
            Origin::Cached { premium: true } => "Cached (Premium)".to_owned(),
            Origin::Source { name } => name.clone(),
        }
    }
}

fn join(parts: Vec<String>) -> Option<String> {
    (!parts.is_empty()).then(|| parts.join(" · "))
}

#[cfg(feature = "local-files")]
pub mod local {
    use super::Codec;

    pub struct Content {
        pub codec: Codec,
        pub bit_depth: Option<u32>,
        pub sample_rate: Option<u32>,
        pub duration_ms: u64,
    }

    pub fn content(_data: &[u8]) -> Option<Content> {
        // Phase 2: enable lofty probe once `local-files` feature is turned on.
        None
    }
}
