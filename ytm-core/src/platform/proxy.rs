//! Android HTTP client & proxy configuration built on `reqwest` + `rustls-tls`.
//!
//! Drops desktop Windows Registry lookup, local CONNECT relay, `ytdlp_*` helpers,
//! and WebView proxy injection. Preserves the `/sorry/` bot-check redirect guard
//! and `CONNECT = 15s` timeout from upstream `proxy.rs`.

use std::time::Duration;

use reqwest::redirect::Policy;

pub const CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
pub const REQUEST_TIMEOUT: Duration = Duration::from_secs(30);

/// Returned by the redirect guard when Google redirects a request to `/sorry/`.
#[derive(Debug, Clone, Copy)]
pub struct BotCheck;

#[derive(Debug, Clone, Default)]
pub struct HttpConfig {
    proxy_url: Option<String>,
}

impl HttpConfig {
    pub fn from_url(raw: Option<&str>) -> anyhow::Result<Self> {
        let Some(raw) = raw.map(str::trim).filter(|s| !s.is_empty()) else {
            return Ok(Self { proxy_url: None });
        };
        let parsed = url::Url::parse(raw)
            .map_err(|e| anyhow::anyhow!("invalid proxy URL: {e}"))?;
        match parsed.scheme() {
            "http" | "https" | "socks5" | "socks5h" => {}
            other => anyhow::bail!("unsupported proxy scheme: {other}"),
        }
        anyhow::ensure!(parsed.host_str().is_some(), "proxy URL missing host");
        Ok(Self {
            proxy_url: Some(raw.to_owned()),
        })
    }

    pub fn proxy_url(&self) -> Option<&str> {
        self.proxy_url.as_deref()
    }

    pub fn build_client(&self) -> reqwest::Result<reqwest::Client> {
        let mut builder = reqwest::Client::builder()
            .connect_timeout(CONNECT_TIMEOUT)
            .timeout(REQUEST_TIMEOUT)
            .gzip(true)
            .redirect(Policy::custom(|attempt| {
                if attempt.url().path().starts_with("/sorry/") {
                    return attempt.error(BotCheck);
                }
                if attempt.previous().len() >= 10 {
                    return attempt.stop();
                }
                attempt.follow()
            }));

        if let Some(proxy_url) = &self.proxy_url {
            builder = builder.proxy(reqwest::Proxy::all(proxy_url)?);
        }

        builder.build()
    }
}

impl std::fmt::Display for BotCheck {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Google redirected to /sorry/ bot check")
    }
}

impl std::error::Error for BotCheck {}
