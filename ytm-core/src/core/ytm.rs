//! YouTube Music Home and Search parsing for MVP Phase 1.
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/ytm.rs`, preserving the InnerTube JSON
//! paths for `musicGridCarouselShelfViewModel`, `musicCarouselShelfRenderer`,
//! `musicTwoRowItemRenderer`, and `musicResponsiveListItemRenderer`.

use serde_json::{Value, json};

use crate::core::model::{Card, Chip, Link, Shelf, ShelfKind, Target, Thumb, Track};
use crate::core::ytmapi::Api;

const UPLOADS: &str = "FEmusic_library_privately_owned_";

pub struct HomePage {
    pub chips: Vec<Chip>,
    pub shelves: Vec<Shelf>,
    pub continuation: Option<String>,
}

pub async fn home(api: &Api, params: Option<&str>, auth: bool, include_videos: bool) -> anyhow::Result<HomePage> {
    let mut body = json!({ "browseId": "FEmusic_home" });
    if let Some(p) = params {
        body["params"] = json!(p);
    }
    Ok(parse_home(&api.call("browse", body, auth).await?, include_videos))
}

fn parse_home(v: &Value, include_videos: bool) -> HomePage {
    let sec = &v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"];
    let chips = arr(&sec["header"]["chipCloudRenderer"]["chips"])
        .iter()
        .map(|c| &c["chipCloudChipRenderer"])
        .filter(|c| !podcasts_chip(c))
        .filter_map(|c| {
            let selected = c["isSelected"].as_bool().unwrap_or(false);
            let ep = if selected {
                &c["onDeselectedCommand"]
            } else {
                &c["navigationEndpoint"]
            };
            Some(Chip {
                title: text(&c["text"])?,
                params: ep["browseEndpoint"]["params"].as_str().map(str::to_owned),
                selected,
            })
        })
        .collect();
    HomePage {
        chips,
        shelves: shelves(&sec["contents"], include_videos),
        continuation: continuation(sec),
    }
}

fn podcasts_chip(c: &Value) -> bool {
    let params = c["navigationEndpoint"]["browseEndpoint"]["params"]
        .as_str()
        .unwrap_or_default();
    text(&c["text"]).as_deref() == Some("Podcasts")
        || params
            .strip_prefix("ggNC")
            .is_some_and(|p| p.as_bytes().chunks(8).any(|e| e == b"SgQIDBAD"))
}

pub enum Filter {
    Songs,
    Videos,
}

impl Filter {
    fn params(&self) -> &'static str {
        match self {
            Filter::Songs => "EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D",
            Filter::Videos => "EgWKAQIQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D",
        }
    }
}

#[derive(Default)]
pub struct SearchPage {
    pub tracks: Vec<Track>,
    pub continuation: Option<String>,
}

pub async fn search_songs_page(api: &Api, query: &str, auth: bool) -> anyhow::Result<SearchPage> {
    let v = api
        .call(
            "search",
            json!({ "query": query, "params": Filter::Songs.params() }),
            auth,
        )
        .await?;
    Ok(track_page(&v))
}

pub async fn search_songs(api: &Api, query: &str, auth: bool) -> anyhow::Result<Vec<Track>> {
    Ok(search_songs_page(api, query, auth).await?.tracks)
}

pub async fn search_videos(api: &Api, query: &str, auth: bool) -> anyhow::Result<Vec<Track>> {
    let v = api
        .call(
            "search",
            json!({ "query": query, "params": Filter::Videos.params() }),
            auth,
        )
        .await?;
    Ok(track_page(&v).tracks)
}

fn track_page(v: &Value) -> SearchPage {
    let (rows, continuation) = search_page_rows(v);
    SearchPage {
        tracks: rows
            .iter()
            .filter_map(|i| list_item(&i["musicResponsiveListItemRenderer"]))
            .collect(),
        continuation,
    }
}

fn search_page_rows(v: &Value) -> (Vec<Value>, Option<String>) {
    let mut rows = Vec::new();
    let mut token = None;
    let sections = arr(&v["contents"]["tabbedSearchResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]["contents"]);
    if !sections.is_empty() {
        for s in sections {
            let shelf = &s["musicShelfRenderer"];
            if shelf.is_null() {
                continue;
            }
            let items = arr(&shelf["contents"]);
            rows.extend(items.iter().cloned());
            token = token
                .or_else(|| continuation(shelf))
                .or_else(|| item_token(items));
        }
        return (rows, token);
    }
    let appended = arr(&v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]["continuationItems"]);
    if !appended.is_empty() {
        rows.extend(appended.iter().cloned());
        return (rows, item_token(appended));
    }
    let shelf = &v["continuationContents"]["musicShelfContinuation"];
    if !shelf.is_null() {
        let items = arr(&shelf["contents"]);
        rows.extend(items.iter().cloned());
        return (
            rows,
            continuation(shelf).or_else(|| item_token(items)),
        );
    }
    let sec = &v["continuationContents"]["sectionListContinuation"];
    for s in arr(&sec["contents"]) {
        let shelf = &s["musicShelfRenderer"];
        let items = arr(&shelf["contents"]);
        rows.extend(items.iter().cloned());
        token = token
            .or_else(|| continuation(shelf))
            .or_else(|| item_token(items));
    }
    (rows, token.or_else(|| continuation(sec)))
}

fn continuation(sec: &Value) -> Option<String> {
    sec["continuations"][0]["nextContinuationData"]["continuation"]
        .as_str()
        .map(str::to_owned)
}

fn item_token(items: &[Value]) -> Option<String> {
    items.iter().find_map(|i| {
        let more = &i["continuationItemRenderer"]["continuationEndpoint"];
        let commands = arr(&more["commandExecutorCommand"]["commands"]);
        std::iter::once(more)
            .chain(commands)
            .find_map(|c| c["continuationCommand"]["token"].as_str())
            .map(str::to_owned)
    })
}

fn shelves(contents: &Value, include_videos: bool) -> Vec<Shelf> {
    let parsed: Vec<(bool, Shelf)> = arr(contents)
        .iter()
        .filter_map(|s| {
            let g = &s["musicGridCarouselShelfViewModel"];
            let grid = g.is_object();
            let sh = if grid {
                grid_shelf(g, include_videos)
            } else {
                shelf(s, include_videos)
            };
            sh.map(|sh| (grid, sh))
        })
        .collect();
    let grid_speed_dial = parsed.iter().any(|(grid, s)| *grid && s.speed_dial);
    parsed
        .into_iter()
        .filter(|(grid, s)| *grid || !(grid_speed_dial && s.speed_dial))
        .map(|(_, s)| s)
        .collect()
}

fn grid_is_speed_dial(g: &Value) -> bool {
    let headline = g["header"]["sectionHeaderViewModel"]["headline"]["content"]
        .as_str()
        .unwrap_or_default();
    headline.eq_ignore_ascii_case("speed dial")
        || arr(&g["contents"]).iter().any(|i| {
            i["lockupViewModel"]["contentType"].as_str() == Some("LOCKUP_CONTENT_TYPE_SPEED_DIAL")
        })
}

fn grid_shelf(g: &Value, include_videos: bool) -> Option<Shelf> {
    let speed_dial = grid_is_speed_dial(g);
    let headline = g["header"]["sectionHeaderViewModel"]["headline"]["content"]
        .as_str()
        .filter(|t| !t.is_empty());
    let title = headline
        .unwrap_or(if speed_dial {
            "Speed dial"
        } else {
            return None;
        })
        .to_owned();
    let cards: Vec<Card> = arr(&g["contents"])
        .iter()
        .filter_map(|i| lockup_card(&i["lockupViewModel"]))
        .collect();
    let cards = if include_videos {
        cards
    } else {
        let kept: Vec<Card> = cards
            .iter()
            .filter(|c| !matches!(&c.target, Target::Song(t) if t.has_video()))
            .cloned()
            .collect();
        if !kept.is_empty() || !speed_dial {
            kept
        } else {
            cards
        }
    };
    (!cards.is_empty()).then_some(Shelf {
        title,
        strapline: None,
        strap_thumb: None,
        own: false,
        speed_dial,
        kind: ShelfKind::Cards(cards),
    })
}

fn lockup_card(r: &Value) -> Option<Card> {
    let title = r["metadata"]["lockupMetadataViewModel"]["title"]["content"]
        .as_str()
        .filter(|t| !t.is_empty())?;
    let tap = &r["rendererContext"]["commandContext"]["onTap"]["innertubeCommand"];
    if tap.is_null() {
        return None;
    }
    let parts: Vec<&Value> = arr(
        &r["metadata"]["lockupMetadataViewModel"]["metadata"]["contentMetadataViewModel"]
            ["metadataRows"],
    )
    .iter()
    .flat_map(|row| arr(&row["metadataParts"]))
    .collect();
    let subtitle = parts
        .iter()
        .filter_map(|p| p["text"]["content"].as_str())
        .filter(|t| !t.is_empty())
        .collect::<Vec<_>>()
        .join(" • ");
    let links: Vec<Link> = parts.iter().flat_map(|p| lockup_links(&p["text"])).collect();
    let thumbs = lockup_thumbs(r);
    let target = lockup_target(tap, title, &thumbs, &links, lockup_explicit(&r["metadata"]))?;
    let round = matches!(target, Target::Artist(_));
    Some(Card {
        title: title.to_owned(),
        subtitle,
        thumbs,
        target,
        round,
        links,
        album: None,
    })
}

fn lockup_links(text_v: &Value) -> Vec<Link> {
    let Some(content) = text_v["content"].as_str() else {
        return Vec::new();
    };
    let runs = arr(&text_v["commandRuns"]);
    runs.iter()
        .filter_map(|run| {
            let be = &run["onTap"]["innertubeCommand"]["browseEndpoint"];
            let pt = be["browseEndpointContextSupportedConfigs"]
                ["browseEndpointContextMusicConfig"]["pageType"]
                .as_str();
            if !matches!(
                pt,
                Some("MUSIC_PAGE_TYPE_ARTIST" | "MUSIC_PAGE_TYPE_USER_CHANNEL")
            ) {
                return None;
            }
            let name = run_text(content, run)
                .or_else(|| (runs.len() == 1).then(|| content.to_owned()))?;
            Some(Link {
                name,
                id: be["browseId"].as_str().map(str::to_owned),
            })
        })
        .collect()
}

fn run_text(content: &str, run: &Value) -> Option<String> {
    let at = |key: &str| run[key].as_u64().and_then(|n| usize::try_from(n).ok());
    let start = at("startIndex")?;
    let end = start.checked_add(at("length")?)?;
    let units: Vec<u16> = content.encode_utf16().collect();
    String::from_utf16(units.get(start..end)?)
        .ok()
        .filter(|name| !name.is_empty())
}

fn lockup_explicit(metadata: &Value) -> bool {
    match metadata {
        Value::String(s) => s == "MUSIC_EXPLICIT_BADGE",
        Value::Object(m) => m.values().any(lockup_explicit),
        Value::Array(a) => a.iter().any(lockup_explicit),
        _ => false,
    }
}

fn lockup_thumbs(r: &Value) -> Vec<Thumb> {
    let image = &r["contentImage"];
    let sources = image["thumbnailViewModel"]["image"]["sources"]
        .as_array()
        .or_else(|| {
            image["collectionThumbnailViewModel"]["primaryThumbnail"]["thumbnailViewModel"]
                ["image"]["sources"]
                .as_array()
        });
    sources
        .into_iter()
        .flatten()
        .filter_map(|t| {
            Some(Thumb {
                url: t["url"].as_str()?.to_owned(),
                width: t["width"].as_u64().unwrap_or(0) as u32,
                height: t["height"].as_u64().unwrap_or(0) as u32,
            })
        })
        .collect()
}

fn lockup_target(
    tap: &Value,
    title: &str,
    thumbs: &[Thumb],
    artists: &[Link],
    is_explicit: bool,
) -> Option<Target> {
    if let Some(id) = tap["watchEndpoint"]["videoId"]
        .as_str()
        .filter(|id| !id.is_empty())
    {
        return Some(Target::Song(Track {
            id: id.to_owned(),
            title: title.to_owned(),
            artists: artists.to_vec(),
            album: None,
            duration: None,
            thumbs: thumbs.to_vec(),
            track_nr: None,
            plays: None,
            music_video: music_video(&[tap]),
            video: has_video(&[tap]),
            explicit: is_explicit,
            stands_for: None,
        }));
    }
    if let Some(id) = tap["watchPlaylistEndpoint"]["playlistId"]
        .as_str()
        .filter(|id| !id.is_empty())
    {
        return Some(Target::Playlist(id.to_owned()));
    }
    target(tap)
}

fn shelf(s: &Value, include_videos: bool) -> Option<Shelf> {
    let r = &s["musicCarouselShelfRenderer"];
    if r.is_null() {
        return None;
    }
    let h = &r["header"]["musicCarouselShelfBasicHeaderRenderer"];
    let title = text(&h["title"])?;
    let strapline = text(&h["strapline"]);
    let strap_thumb = thumbs(&h["thumbnail"]["musicThumbnailRenderer"])
        .into_iter()
        .next()
        .map(|t| t.url);
    let own =
        page_type(&h["thumbnail"]["musicThumbnailRenderer"]["onTap"]) == Some("MUSIC_PAGE_TYPE_USER_CHANNEL");
    let listen_again = |ep: &Value| ep["browseEndpoint"]["browseId"].as_str() == Some("FEmusic_listen_again");
    let speed_dial = own
        || listen_again(&h["moreContentButton"]["buttonRenderer"]["navigationEndpoint"])
        || listen_again(&h["title"]["runs"][0]["navigationEndpoint"]);

    let raw = arr(&r["contents"]);
    let mut items: Vec<&Value> = raw
        .iter()
        .filter(|i| {
            include_videos || !is_video(i) || !i["musicResponsiveListItemRenderer"].is_null()
        })
        .collect();
    if items.is_empty() && speed_dial {
        items = raw.iter().collect();
    }
    let kind = if items
        .iter()
        .any(|i| !i["musicResponsiveListItemRenderer"].is_null())
    {
        let tracks: Vec<Track> = items
            .iter()
            .filter_map(|i| list_item(&i["musicResponsiveListItemRenderer"]))
            .collect();
        let rows = r["numItemsPerColumn"]
            .as_str()
            .and_then(|n| n.parse().ok())
            .unwrap_or(4);
        ShelfKind::Songs {
            tracks,
            rows,
            episodes: false,
        }
    } else {
        ShelfKind::Cards(
            items
                .iter()
                .filter_map(|i| two_row(&i["musicTwoRowItemRenderer"]))
                .collect(),
        )
    };
    let empty = match &kind {
        ShelfKind::Cards(c) => c.is_empty(),
        ShelfKind::Songs { tracks, .. } => tracks.is_empty(),
    };
    let speed_dial = speed_dial && matches!(&kind, ShelfKind::Cards(_));
    (!empty).then_some(Shelf {
        title,
        strapline,
        strap_thumb,
        own,
        speed_dial,
        kind,
    })
}

fn two_row(r: &Value) -> Option<Card> {
    let title = text(&r["title"])?;
    let subtitle = text(&r["subtitle"]).unwrap_or_default();
    let thumbs_list = thumbs(&r["thumbnailRenderer"]["musicThumbnailRenderer"]);
    let nav = &r["navigationEndpoint"];
    let tgt = if let Some(video_id) = nav["watchEndpoint"]["videoId"].as_str() {
        Target::Song(Track {
            id: video_id.to_owned(),
            title: title.clone(),
            artists: artist_links(&r["subtitle"]),
            album: None,
            duration: None,
            thumbs: thumbs_list.clone(),
            track_nr: None,
            plays: None,
            music_video: music_video(&[nav]),
            video: has_video(&[nav]),
            explicit: explicit(&r["subtitleBadges"]),
            stands_for: None,
        })
    } else if let Some(playlist) = nav["watchPlaylistEndpoint"]["playlistId"].as_str() {
        Target::Playlist(playlist.to_owned())
    } else {
        target(nav)?
    };
    let round = matches!(tgt, Target::Artist(_));
    Some(Card {
        title,
        subtitle,
        thumbs: thumbs_list,
        target: tgt,
        round,
        links: artist_links(&r["subtitle"]),
        album: None,
    })
}

fn target(nav: &Value) -> Option<Target> {
    let id = nav["browseEndpoint"]["browseId"].as_str()?.to_owned();
    if id.starts_with(UPLOADS) {
        return match upload_kind(&id)? {
            "MUSIC_PAGE_TYPE_ALBUM" => Some(Target::Album(id)),
            _ => Some(Target::Artist(id)),
        };
    }
    Some(match page_type(nav)? {
        "MUSIC_PAGE_TYPE_ALBUM" | "MUSIC_PAGE_TYPE_AUDIOBOOK" => Target::Album(id),
        "MUSIC_PAGE_TYPE_ARTIST" | "MUSIC_PAGE_TYPE_USER_CHANNEL" => Target::Artist(id),
        "MUSIC_PAGE_TYPE_LIBRARY_ARTIST" => {
            Target::Artist(id.strip_prefix("MPLA").unwrap_or(&id).to_owned())
        }
        "MUSIC_PAGE_TYPE_PLAYLIST" => {
            Target::Playlist(id.strip_prefix("VL").unwrap_or(&id).to_owned())
        }
        _ => return None,
    })
}

fn list_item(r: &Value) -> Option<Track> {
    let cols = arr(&r["flexColumns"]);
    let col = |i: usize| cols.get(i).map(|c| &c["musicResponsiveListItemFlexColumnRenderer"]["text"]);
    let title = text(col(0)?)?;
    let id = r["playlistItemData"]["videoId"]
        .as_str()
        .or_else(|| {
            runs(col(0)?).find_map(|run| run["navigationEndpoint"]["watchEndpoint"]["videoId"].as_str())
        })?
        .to_owned();

    let mut artists = Vec::new();
    let mut album = None;
    let mut duration = None;
    let mut plays = None;
    let mut in_artists = true;
    let parts = [&r["overlay"], &r["flexColumns"][0]];
    let (mv, video) = (music_video(&parts), has_video(&parts));

    for c in 1..cols.len() {
        let Some(col_val) = col(c) else {
            continue;
        };
        let column = arr(&col_val["runs"]);
        for (i, run) in column.iter().enumerate() {
            let name = run["text"].as_str().unwrap_or_default();
            let (kind, run_id) = (page_type(run), browse_id(run));
            if c == 1 && in_artists {
                match name.trim() {
                    "•" => in_artists = false,
                    _ if joins_names(column, i) => {}
                    "Song" | "Video" | "Episode" if i == 0 => {}
                    n if kind.is_none_or(|k| {
                        k == "MUSIC_PAGE_TYPE_ARTIST" || k == "MUSIC_PAGE_TYPE_USER_CHANNEL"
                    }) && !looks_like_duration(n)
                        && !ends_with_plays(n) =>
                    {
                        artists.push(Link {
                            name: n.to_owned(),
                            id: run_id.clone(),
                        });
                    }
                    _ => {}
                }
                if in_artists {
                    continue;
                }
            }
            match kind {
                Some("MUSIC_PAGE_TYPE_ARTIST" | "MUSIC_PAGE_TYPE_USER_CHANNEL") => {
                    if let Some(known) = artists
                        .iter_mut()
                        .find(|artist| artist.name == name && artist.id.is_none())
                    {
                        known.id = run_id;
                    } else if !artists
                        .iter()
                        .any(|artist| artist.name == name && artist.id == run_id)
                    {
                        artists.push(Link {
                            name: name.to_owned(),
                            id: run_id,
                        });
                    }
                }
                Some("MUSIC_PAGE_TYPE_ALBUM") => {
                    album = Some(Link {
                        name: name.to_owned(),
                        id: run_id,
                    });
                }
                _ if duration.is_none() && looks_like_duration(name) => {
                    duration = parse_duration(name);
                }
                _ if ends_with_plays(name) => plays = count(name),
                None if plays.is_none() && run_id.is_none() && (c >= 2 || !video) => {
                    plays = lone_count(name);
                }
                _ => {}
            }
        }
        in_artists = false;
    }

    if let Some(d) = r["fixedColumns"][0]["musicResponsiveListItemFixedColumnRenderer"]["text"]
        ["runs"][0]["text"]
        .as_str()
        .and_then(parse_duration)
    {
        duration = Some(d);
    }
    let track_nr = text(&r["index"]).and_then(|n| n.parse().ok());
    Some(Track {
        id,
        title,
        artists,
        album,
        duration,
        thumbs: thumbs(&r["thumbnail"]["musicThumbnailRenderer"]),
        track_nr,
        plays,
        music_video: mv,
        video,
        explicit: explicit(&r["badges"]),
        stands_for: None,
    })
}

fn artist_links(v: &Value) -> Vec<Link> {
    runs(v)
        .filter(|run| {
            matches!(
                page_type(run),
                Some("MUSIC_PAGE_TYPE_ARTIST" | "MUSIC_PAGE_TYPE_USER_CHANNEL")
            )
        })
        .map(|run| Link {
            name: run["text"].as_str().unwrap_or_default().to_owned(),
            id: browse_id(run),
        })
        .collect()
}

fn joins_names(all: &[Value], i: usize) -> bool {
    let linked = |j: usize| all.get(j).is_some_and(|r| !r["navigationEndpoint"].is_null());
    let txt = all[i]["text"].as_str().unwrap_or_default();
    let italian = txt.trim() == "e"
        && txt.starts_with(char::is_whitespace)
        && txt.ends_with(char::is_whitespace);
    !linked(i)
        && (!txt.chars().any(char::is_alphanumeric)
            || (i > 0 && (linked(i - 1) && linked(i + 1) || (italian && i + 1 < all.len()))))
}

fn is_video(item: &Value) -> bool {
    let (two, row) = (
        &item["musicTwoRowItemRenderer"],
        &item["musicResponsiveListItemRenderer"],
    );
    let own = [
        &two["navigationEndpoint"],
        &row["overlay"],
        &row["flexColumns"][0],
        &item["navigationEndpoint"],
    ];
    has_video(&own)
}

fn has_video(parts: &[&Value]) -> bool {
    matches!(
        video_type(parts),
        Some("MUSIC_VIDEO_TYPE_OMV" | "MUSIC_VIDEO_TYPE_UGC" | "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC")
    )
}

fn video_type<'a>(parts: &[&'a Value]) -> Option<&'a str> {
    fn find(v: &Value) -> Option<&str> {
        match v {
            Value::Object(m) => m
                .get("musicVideoType")
                .and_then(Value::as_str)
                .or_else(|| m.values().find_map(find)),
            Value::Array(a) => a.iter().find_map(find),
            _ => None,
        }
    }
    parts.iter().find_map(|p| find(p))
}

fn music_video(parts: &[&Value]) -> bool {
    video_type(parts) == Some("MUSIC_VIDEO_TYPE_OMV")
}

fn explicit(badges: &Value) -> bool {
    arr(badges)
        .iter()
        .any(|b| b["musicInlineBadgeRenderer"]["icon"]["iconType"] == "MUSIC_EXPLICIT_BADGE")
}

fn ends_with_plays(s: &str) -> bool {
    s.strip_suffix("plays")
        .is_some_and(|head| head.ends_with(char::is_whitespace))
}

fn looks_like_duration(s: &str) -> bool {
    s.contains(':')
        && s.split(':')
            .all(|p| !p.is_empty() && p.bytes().all(|b| b.is_ascii_digit()))
}

fn parse_duration(s: &str) -> Option<u32> {
    s.split(':')
        .try_fold(0u32, |acc, p| Some(acc * 60 + p.trim().parse::<u32>().ok()?))
}

fn count(s: &str) -> Option<u64> {
    count_and_rest(s).map(|(n, _)| n)
}

fn lone_count(s: &str) -> Option<u64> {
    count_and_rest(s)
        .filter(|(_, rest)| !rest.contains(|c: char| c.is_ascii_digit()))
        .map(|(n, _)| n)
}

fn is_bidi(c: char) -> bool {
    matches!(c, '\u{200e}' | '\u{200f}' | '\u{202a}'..='\u{202e}' | '\u{2066}'..='\u{2069}')
}

fn count_and_rest(orig: &str) -> Option<(u64, &str)> {
    let start = orig.find(|c: char| c.is_ascii_digit())?;
    let (_, s) = orig.split_at(start);
    let (mut num, mut fraction, mut i) = (String::new(), false, 0);
    while let Some(c) = s[i..].chars().next() {
        let next = i + c.len_utf8();
        let digits_after = s[next..].bytes().take_while(|d| d.is_ascii_digit()).count();
        match c {
            '0'..='9' => num.push(c),
            ',' | '.' | '\u{a0}' | '\u{202f}' if !fraction && digits_after == 3 => {}
            ',' | '.' if !fraction && digits_after > 0 => {
                fraction = true;
                num.push('.');
            }
            _ => break,
        }
        i = next;
    }
    let unit = s[i..].trim_start_matches(|c: char| c.is_whitespace() || is_bidi(c));
    let mut words = unit
        .split(|c: char| c.is_whitespace() || is_bidi(c))
        .filter(|w| !w.is_empty());
    let raw_word = words.next().unwrap_or_default();
    let next_word = words.next();
    let word = raw_word.trim_end_matches('.');
    let mult = match word {
        "M" if matches!(
            next_word,
            Some("pemutaran" | "ditonton" | "kali" | "x" | "pendengar" | "subscriber" | "audiens")
        ) =>
        {
            1e9
        }
        "K" | "k" | "rb" | "Rb" | "Tsd" | "tys" => 1e3,
        "M" | "m" | "jt" | "Jt" | "Mio" | "mio" | "mln" | "mn" => 1e6,
        "B" | "bn" | "Mrd" | "mrd" => 1e9,
        _ if fraction => return None,
        _ => 1.0,
    };
    Some(((num.parse::<f64>().ok()? * mult).round() as u64, &s[i..]))
}

fn arr(v: &Value) -> &[Value] {
    v.as_array().map(Vec::as_slice).unwrap_or_default()
}

fn runs(v: &Value) -> impl Iterator<Item = &Value> {
    arr(&v["runs"]).iter()
}

fn text(v: &Value) -> Option<String> {
    let s: String = runs(v).filter_map(|r| r["text"].as_str()).collect();
    (!s.is_empty()).then_some(s)
}

fn thumbs(r: &Value) -> Vec<Thumb> {
    arr(&r["thumbnail"]["thumbnails"])
        .iter()
        .filter_map(|t| {
            Some(Thumb {
                url: t["url"].as_str()?.to_owned(),
                width: t["width"].as_u64().unwrap_or(0) as u32,
                height: t["height"].as_u64().unwrap_or(0) as u32,
            })
        })
        .collect()
}

fn page_type(v: &Value) -> Option<&str> {
    let nav = if v["navigationEndpoint"].is_null() {
        v
    } else {
        &v["navigationEndpoint"]
    };
    nav["browseEndpoint"]["browseEndpointContextSupportedConfigs"]
        ["browseEndpointContextMusicConfig"]["pageType"]
        .as_str()
}

fn browse_id(run: &Value) -> Option<String> {
    run["navigationEndpoint"]["browseEndpoint"]["browseId"]
        .as_str()
        .map(str::to_owned)
}

fn upload_kind(id: &str) -> Option<&'static str> {
    let rest = id.strip_prefix(UPLOADS)?;
    if rest.starts_with("artist_detail") {
        Some("MUSIC_PAGE_TYPE_ARTIST")
    } else if rest.starts_with("release_detail") {
        Some("MUSIC_PAGE_TYPE_ALBUM")
    } else {
        None
    }
}
