//! ID3v2 tags for downloaded audio files (MP3, and MP4/Ogg containers that carry an
//! ID3 header). Kept small and dependency-free: read the first ID3v2 tag, write a
//! fresh ID3v2.3 tag in front of the audio frames.

use std::fs;
use std::path::Path;

const HEADER: &[u8; 10] = b"ID3\x03\x00\x00\x00\x00\x00\x00";
const FRAME_ID3: [&str; 11] = [
    "TIT2", "TPE1", "TALB", "TCON", "TDRC", "TYER", "TRCK", "TPE2", "TCOM", "TBPM", "TPOS",
];

/// True when the file starts with an ID3v2 header (MP3 and some MP4/Ogg files).
pub fn has_id3(bytes: &[u8]) -> bool {
    bytes.len() >= 10 && &bytes[0..3] == b"ID3"
}

/// The editable title/artist/album/genre/year fields of a downloaded file.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct FileTags {
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album: Option<String>,
    pub genre: Option<String>,
    pub year: Option<String>,
}

fn syncsafe(b: &[u8]) -> usize {
    ((b[0] as usize) << 21) | ((b[1] as usize) << 14) | ((b[2] as usize) << 7) | (b[3] as usize)
}

fn syncsafe_bytes(n: usize) -> [u8; 4] {
    [
        ((n >> 21) & 0x7f) as u8,
        ((n >> 14) & 0x7f) as u8,
        ((n >> 7) & 0x7f) as u8,
        (n & 0x7f) as u8,
    ]
}

/// Reads the ID3v2 tag at the start of `bytes`, if there is one.
fn parse(bytes: &[u8]) -> Option<FileTags> {
    if bytes.len() < 10 || &bytes[0..3] != b"ID3" {
        return None;
    }
    let version = bytes[3];
    let flags = bytes[5];
    let size = syncsafe(&bytes[6..10]);
    let body_end = (10 + size).min(bytes.len());
    let mut at = 10;
    // Skip an extended header when present.
    if flags & 0x40 != 0 && at + 4 <= body_end {
        let ext = if version == 4 {
            syncsafe(&bytes[at..at + 4])
        } else {
            u32::from_be_bytes([bytes[at], bytes[at + 1], bytes[at + 2], bytes[at + 3]]) as usize
        };
        at += ext;
    }
    let mut tags = FileTags::default();
    while at + 10 <= body_end {
        let id = &bytes[at..at + 4];
        if id.iter().all(|&c| c == 0) {
            break;
        }
        let frame_size = if version == 4 {
            syncsafe(&bytes[at + 4..at + 8])
        } else {
            u32::from_be_bytes([bytes[at + 4], bytes[at + 5], bytes[at + 6], bytes[at + 7]])
                as usize
        };
        if frame_size == 0 || at + 10 + frame_size > body_end {
            break;
        }
        let data = &bytes[at + 10..at + 10 + frame_size];
        if !FRAME_ID3.contains(&std::str::from_utf8(id).unwrap_or("")) {
            at += 10 + frame_size;
            continue;
        }
        let text = decode_text(data);
        let slot = match std::str::from_utf8(id).unwrap_or("") {
            "TIT2" => Some(&mut tags.title),
            "TPE1" => Some(&mut tags.artist),
            "TALB" => Some(&mut tags.album),
            "TCON" => Some(&mut tags.genre),
            "TDRC" | "TYER" => Some(&mut tags.year),
            _ => None,
        };
        if let (Some(slot), Some(text)) = (slot, text) {
            if slot.is_none() {
                *slot = Some(text);
            }
        }
        at += 10 + frame_size;
    }
    Some(tags)
}

/// Decodes an ID3 text frame: encoding byte (0 latin-1, 1 utf-16, 2 utf-16be, 3 utf-8),
/// optional BOM, and NUL-separated values (only the first is used).
fn decode_text(data: &[u8]) -> Option<String> {
    let (&enc, rest) = data.split_first()?;
    let cut = rest
        .windows(if enc == 0 || enc == 3 { 1 } else { 2 })
        .position(|w| {
            if enc == 0 || enc == 3 {
                w[0] == 0
            } else {
                w[0] == 0 && w[1] == 0
            }
        })
        .map(|p| &rest[..p])
        .unwrap_or(rest);
    let text = match enc {
        0 => cut.iter().map(|&b| b as char).collect::<String>(),
        1 => {
            let (bom, body) = if cut.len() >= 2 && cut[0] == 0xFF && cut[1] == 0xFE {
                (true, &cut[2..])
            } else if cut.len() >= 2 && cut[0] == 0xFE && cut[1] == 0xFF {
                (false, &cut[2..])
            } else {
                (true, cut)
            };
            let units: Vec<u16> = body
                .chunks_exact(2)
                .map(|c| {
                    if bom {
                        u16::from_le_bytes([c[0], c[1]])
                    } else {
                        u16::from_be_bytes([c[0], c[1]])
                    }
                })
                .collect();
            String::from_utf16_lossy(&units)
        }
        2 => {
            let units: Vec<u16> = cut
                .chunks_exact(2)
                .map(|c| u16::from_be_bytes([c[0], c[1]]))
                .collect();
            String::from_utf16_lossy(&units)
        }
        _ => String::from_utf8_lossy(cut).into_owned(),
    };
    let text = text.trim_end_matches('\0').trim().to_owned();
    (!text.is_empty()).then_some(text)
}

fn text_frame(id: &str, value: &str) -> Vec<u8> {
    let mut body = vec![3u8]; // UTF-8
    body.extend_from_slice(value.as_bytes());
    let mut frame = Vec::with_capacity(10 + body.len());
    frame.extend_from_slice(id.as_bytes());
    frame.extend_from_slice(&(body.len() as u32).to_be_bytes());
    frame.extend_from_slice(&[0, 0]);
    frame.extend_from_slice(&body);
    frame
}

/// Builds a full ID3v2.3 tag (header + frames) for `tags`.
fn build(tags: &FileTags) -> Vec<u8> {
    let mut frames = Vec::new();
    let pairs = [
        ("TIT2", tags.title.as_deref()),
        ("TPE1", tags.artist.as_deref()),
        ("TALB", tags.album.as_deref()),
        ("TCON", tags.genre.as_deref()),
        ("TDRC", tags.year.as_deref()),
    ];
    for (id, value) in pairs {
        if let Some(v) = value.map(str::trim).filter(|v| !v.is_empty()) {
            frames.extend_from_slice(&text_frame(id, v));
        }
    }
    let mut out = Vec::with_capacity(10 + frames.len());
    out.extend_from_slice(&HEADER[..3]); // "ID3"
    out.push(3); // v2.3
    out.push(0); // revision
    out.push(0); // flags
    out.extend_from_slice(&syncsafe_bytes(frames.len()));
    out.extend_from_slice(&frames);
    out
}

fn id3_len(bytes: &[u8]) -> usize {
    if bytes.len() >= 10 && &bytes[0..3] == b"ID3" {
        10 + syncsafe(&bytes[6..10])
    } else {
        0
    }
}

/// Reads the tags of `path`. Returns an empty tag set for files without ID3.
pub fn read(path: &Path) -> anyhow::Result<FileTags> {
    let bytes = fs::read(path)?;
    Ok(parse(&bytes).unwrap_or_default())
}

/// Replaces (or adds) the ID3v2 tag of `path`. The audio bytes after any old ID3
/// tag are kept byte-for-byte.
pub fn write(path: &Path, tags: &FileTags) -> anyhow::Result<()> {
    let bytes = fs::read(path)?;
    let skip = id3_len(&bytes).min(bytes.len());
    let audio = &bytes[skip..];
    let mut out = build(tags);
    out.extend_from_slice(audio);
    let tmp = path.with_extension("tagtmp");
    fs::write(&tmp, &out)?;
    fs::rename(&tmp, path)?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrips_tags() {
        let t = FileTags {
            title: Some("Lagu".into()),
            artist: Some("Artis".into()),
            album: Some("Album".into()),
            genre: Some("Pop".into()),
            year: Some("2024".into()),
        };
        let raw = build(&t);
        assert_eq!(parse(&raw), Some(t));
    }

    #[test]
    fn skips_old_tag_when_rewriting() {
        let old = build(&FileTags { title: Some("Lama".into()), ..Default::default() });
        let mut file = old.clone();
        file.extend_from_slice(b"\xff\xfb\x90\x00audio");
        let skip = id3_len(&file);
        assert_eq!(&file[skip..], b"\xff\xfb\x90\x00audio");
    }
}
