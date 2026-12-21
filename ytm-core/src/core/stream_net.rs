//! Pure stream networking helpers extracted from upstream `stream.rs`.
//!
//! Android hands actual HTTP range requests and HLS segment fetching to Media3/ExoPlayer's
//! `OkHttpDataSource` (`YtmOkHttpFactory.kt`), while keeping URL failover, expiry parsing,
//! and mid-stream PO-token cut detection helpers here.

/// Bytes past which a sudden HTTP 403 on progressive `VISIONOS` URLs indicates
/// YouTube's ~1 MiB PO-token cutoff experiment.
pub const MIDSTREAM_POT_CUT_BYTES: u64 = 900 * 1024;

/// How long a signed googlevideo URL is considered safe before refreshing (seconds).
pub const EXPIRY_SAFETY_MARGIN_SECS: i64 = 120;

fn host_of(url: &str) -> Option<&str> {
    let rest = url.split_once("://")?.1;
    rest.split(['/', ':', '?']).next()
}

/// The same googlevideo URL on the second CDN host named in `mn` + `fvip`,
/// mirroring upstream `stream::second_host`.
pub fn second_host(url: &str) -> Option<String> {
    let host = host_of(url)?;
    if !host.ends_with(".googlevideo.com") {
        return None;
    }
    let param = |name: &str| {
        let (path, query) = url.split_once('?').unwrap_or((url, ""));
        query
            .split('&')
            .find_map(|p| p.strip_prefix(name)?.strip_prefix('='))
            .or_else(|| {
                let mut parts = path.split('/');
                parts.find(|p| *p == name)?;
                parts.next()
            })
    };
    let mn = param("mn")?.replace("%2C", ",").replace("%2c", ",");
    let cluster = mn.split(',').nth(1)?;
    let server = param("fvip")?;
    let fits = |s: &str, ok: fn(char) -> bool| !s.is_empty() && s.chars().all(ok);
    if !cluster.starts_with("sn-")
        || !fits(cluster, |c| c.is_ascii_alphanumeric() || c == '-')
        || !fits(server, |c| c.is_ascii_digit())
    {
        return None;
    }
    let next = format!("rr{server}---{cluster}.googlevideo.com");
    (next != host).then(|| url.replacen(&format!("//{host}"), &format!("//{next}"), 1))
}

/// Extracts the `expire=<unix_secs>` query or HLS path parameter from a googlevideo URL.
pub fn expires_at_secs(url: &str) -> Option<i64> {
    let (path, query) = url.split_once('?').unwrap_or((url, ""));
    let raw = query
        .split('&')
        .find_map(|p| p.strip_prefix("expire="))
        .or_else(|| {
            let mut parts = path.split('/');
            parts.find(|p| *p == "expire")?;
            parts.next()
        })?;
    raw.parse::<i64>().ok()
}

pub fn is_googlevideo(url: &str) -> bool {
    host_of(url).is_some_and(|h| h.ends_with(".googlevideo.com"))
}

pub fn with_range(start: u64, end_inclusive: u64) -> String {
    format!("bytes={start}-{end_inclusive}")
}

pub fn is_midstream_pot_cut(status: u16, bytes_transferred: u64) -> bool {
    status == 403 && bytes_transferred >= MIDSTREAM_POT_CUT_BYTES
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn computes_second_host_query_and_hls_path() {
        let url = "https://rr1---sn-u15hn5-5n.googlevideo.com/videoplayback?expire=1700000000&mvi=1&mn=sn-u15hn5-5n%2Csn-oj5hn5-5g&fvip=3&sig=AB";
        let next = "https://rr3---sn-oj5hn5-5g.googlevideo.com/videoplayback?expire=1700000000&mvi=1&mn=sn-u15hn5-5n%2Csn-oj5hn5-5g&fvip=3&sig=AB";
        assert_eq!(second_host(url).as_deref(), Some(next));
        assert_eq!(second_host(next), None);
        assert_eq!(expires_at_secs(url), Some(1_700_000_000));
    }
}
