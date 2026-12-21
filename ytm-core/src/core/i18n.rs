//! Android port of upstream `ytm-rs` v0.5.0 `src/i18n.rs`.
//!
//! Preserves upstream `LANGUAGES`, `choose()`, `count()`, `count_in()`, `decimal()`,
//! `decimal_in()`, and `rtl()`. Drops `fluent_templates`, `sys_locale`, and the
//! `OUT_DIR/locales.rs` build-time include so `ytm-core` compiles on Android without
//! bundling desktop `.ftl` catalogs (Android UI localization lives in `res/values*/strings.xml`).

use std::sync::OnceLock;

pub struct Language {
    pub locale: &'static str,
    pub lyrics: &'static str,
}

const fn language(locale: &'static str, lyrics: &'static str) -> Language {
    Language { locale, lyrics }
}

/// Kept in upstream order so saved preferences and lyrics codes stay compatible.
pub const LANGUAGES: &[Language] = &[
    language("en-US", "en"),
    language("es-ES", "es"),
    language("de-DE", "de"),
    language("ja-JP", "ja"),
    language("fr-FR", "fr"),
    language("pt-BR", "pt"),
    language("pt-PT", "pt-PT"),
    language("ru-RU", "ru"),
    language("it-IT", "it"),
    language("nl-NL", "nl"),
    language("pl-PL", "pl"),
    language("ro-RO", "ro"),
    language("uk-UA", "uk"),
    language("tr-TR", "tr"),
    language("ar", "ar"),
    language("he-IL", "he"),
    language("hi-IN", "hi"),
    language("id-ID", "id"),
    language("vi-VN", "vi"),
    language("th-TH", "th"),
    language("ko-KR", "ko"),
    language("zh-CN", "zh-CN"),
    language("zh-TW", "zh-TW"),
];

static ACTIVE: OnceLock<&'static str> = OnceLock::new();

/// Initializes active language from Kotlin (`picked`, then `LocaleList.getDefault()`).
pub fn init(picked: Option<&str>, system_locales: &[String]) {
    let lang = choose(picked, system_locales);
    log::info!("language: {lang}");
    let _ = ACTIVE.set(lang);
}

fn active() -> &'static str {
    ACTIVE.get().copied().unwrap_or("en-US")
}

/// Active UI language code (one of [`LANGUAGES`]).
pub fn current() -> String {
    active().to_owned()
}

/// Whether the active language reads right-to-left.
pub fn rtl() -> bool {
    matches!(
        primary(),
        "ar" | "fa" | "he" | "ur" | "ps" | "sd" | "ug" | "ckb" | "dv" | "yi"
    )
}

/// Replaces `.` with the active language's decimal mark.
pub fn decimal(n: &str) -> String {
    decimal_in(primary(), n)
}

/// CLDR short count units matching upstream `src/i18n.rs`.
fn count_units(locale: &str) -> &'static [(f64, &'static str)] {
    match locale {
        "zh-TW" => return &[(1e4, "萬"), (1e8, "億"), (1e12, "兆")],
        "pt-PT" => return &[(1e3, " mil"), (1e6, " M"), (1e9, " mM")],
        _ => {}
    }
    match locale.split('-').next().unwrap_or_default() {
        "ar" => &[(1e3, " ألف"), (1e6, " مليون"), (1e9, " مليار")],
        "de" => &[(1e3, " Tsd."), (1e6, " Mio."), (1e9, " Mrd.")],
        "es" => &[(1e3, " mil"), (1e6, " M"), (1e9, " mil M")],
        "fr" => &[(1e3, " k"), (1e6, " M"), (1e9, " Md")],
        "hi" => &[(1e3, " हज़ार"), (1e5, " लाख"), (1e7, " क॰"), (1e9, " अ॰")],
        "id" => &[(1e3, " rb"), (1e6, " jt"), (1e9, " M")],
        "it" => &[(1e6, " Mln"), (1e9, " Mrd")],
        "ja" => &[(1e4, "万"), (1e8, "億"), (1e12, "兆")],
        "ko" => &[(1e3, "천"), (1e4, "만"), (1e8, "억"), (1e12, "조")],
        "nl" => &[(1e3, "K"), (1e6, " mln."), (1e9, " mld.")],
        "pl" => &[(1e3, " tys."), (1e6, " mln"), (1e9, " mld")],
        "pt" => &[(1e3, " mil"), (1e6, " mi"), (1e9, " bi")],
        "ro" => &[(1e3, " K"), (1e6, " mil."), (1e9, " mld.")],
        "ru" => &[(1e3, " тыс."), (1e6, " млн"), (1e9, " млрд")],
        "tr" => &[(1e3, " B"), (1e6, " Mn"), (1e9, " Mr")],
        "uk" => &[(1e3, " тис."), (1e6, " млн"), (1e9, " млрд")],
        "vi" => &[(1e3, " N"), (1e6, " Tr"), (1e9, " T")],
        "zh" => &[(1e4, "万"), (1e8, "亿")],
        _ => &[(1e3, "K"), (1e6, "M"), (1e9, "B")],
    }
}

/// Formats `n` in the active language's short form (`"1.3K"`, `"55 jt"`, `"37億"`).
pub fn count(n: u64) -> String {
    count_in(active(), n)
}

pub fn count_in(locale: &str, n: u64) -> String {
    let language = locale.split('-').next().unwrap_or_default();
    let units = count_units(locale);
    let Some(mut at) = units.iter().rposition(|u| n as f64 >= u.0) else {
        let digits = n.to_string();
        let mark = if decimal_in(language, ".") == "," {
            '.'
        } else {
            ','
        };
        let mut s = String::new();
        for (i, c) in digits.chars().enumerate() {
            if i > 0 && (digits.len() - i).is_multiple_of(3) {
                s.push(mark);
            }
            s.push(c);
        }
        return s;
    };
    let rounded = |at: usize| {
        let v = n as f64 / units[at].0;
        if v >= 99.95 {
            format!("{v:.0}")
        } else {
            format!("{v:.1}")
        }
    };
    let mut s = rounded(at);
    if at + 1 < units.len() && s.parse::<f64>().is_ok_and(|v| v * units[at].0 >= units[at + 1].0) {
        at += 1;
        s = rounded(at);
    }
    format!(
        "{}{}",
        decimal_in(language, s.strip_suffix(".0").unwrap_or(&s)),
        units[at].1
    )
}

fn primary() -> &'static str {
    active().split('-').next().unwrap_or_default()
}

fn decimal_in(language: &str, n: &str) -> String {
    if matches!(
        language,
        "de" | "es"
            | "fr"
            | "id"
            | "it"
            | "nl"
            | "pl"
            | "pt"
            | "ro"
            | "ru"
            | "tr"
            | "uk"
            | "vi"
    ) {
        n.replace('.', ",")
    } else {
        n.to_owned()
    }
}

/// Picks `picked`, else the nearest offered locale from `system`, else `"en-US"`.
pub fn choose(picked: Option<&str>, system: &[String]) -> &'static str {
    let locales = || LANGUAGES.iter().map(|lang| lang.locale);
    let offered = |tag: &str| locales().find(|l| l.eq_ignore_ascii_case(tag));
    if let Some(l) = picked.and_then(offered) {
        return l;
    }
    let base = |tag: &str| {
        tag.split(['-', '_'])
            .next()
            .unwrap_or_default()
            .to_ascii_lowercase()
    };
    for want in system {
        let want = want.split('.').next().unwrap_or_default().replace('_', "-");
        if let Some(l) = offered(&want) {
            return l;
        }
        let primary = base(&want);
        if primary == "zh" {
            let second = want.split('-').nth(1).unwrap_or_default().to_ascii_lowercase();
            return match second.as_str() {
                "hant" | "tw" | "hk" | "mo" => "zh-TW",
                _ => "zh-CN",
            };
        }
        if let Some(l) = locales().find(|l| base(l) == primary) {
            return l;
        }
    }
    "en-US"
}

/// Used by `core::locale::language_label`. Returns English name from `locale::LANGUAGES`
/// until Android resource/Fluent catalogs are wired.
pub fn content_language_name(code: &str) -> String {
    crate::core::locale::language(code)
        .map(|l| l.1.to_owned())
        .unwrap_or_else(|| code.to_owned())
}

pub fn country_name(code: &str) -> String {
    crate::core::locale::country(code)
        .map(|c| c.1.to_owned())
        .unwrap_or_else(|| code.to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn indonesian_and_english_counts() {
        assert_eq!(count_in("id-ID", 55_000_000), "55 jt");
        assert_eq!(count_in("en-US", 1_260), "1.3K");
        assert_eq!(count_in("en-US", 999_500), "1M");
        assert_eq!(count_in("ja-JP", 15_000), "1.5万");
    }

    #[test]
    fn chooses_best_locale() {
        let sys = vec!["id_ID".to_owned(), "en_US".to_owned()];
        assert_eq!(choose(None, &sys), "id-ID");
        assert_eq!(choose(Some("ja-JP"), &sys), "ja-JP");
        assert_eq!(choose(None, &["sv-SE".to_owned()]), "en-US");
    }
}
