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
}

impl Filter {
    fn params(&self) -> &'static str {
        match self {
            Filter::Songs => "EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D",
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

#[derive(Clone, Debug, Default)]
pub struct MoodItem {
    pub title: String,
    pub browse_id: String,
    pub params: Option<String>,
    pub stripe_color: Option<u32>,
}

#[derive(Clone, Debug, Default)]
pub struct ExplorePage {
    pub moods: Vec<MoodItem>,
    pub shelves: Vec<Shelf>,
}

#[derive(Clone, Debug, Default)]
pub struct LibraryPage {
    pub playlists: Vec<Card>,
    pub albums: Vec<Card>,
    pub artists: Vec<Card>,
}

#[derive(Clone, Debug)]
pub enum CollectionKind {
    Playlist,
    Album,
    Artist,
}

#[derive(Clone, Debug)]
pub struct CollectionDetail {
    pub id: String,
    pub kind: CollectionKind,
    pub title: String,
    pub subtitle: String,
    pub description: Option<String>,
    pub thumbs: Vec<Thumb>,
    pub tracks: Vec<Track>,
}

#[derive(Clone, Debug, Default)]
pub struct ArtistPage {
    pub id: String,
    pub name: String,
    pub subscribers: Option<String>,
    pub description: Option<String>,
    pub thumbs: Vec<Thumb>,
    pub top_songs: Vec<Track>,
    pub albums: Vec<Card>,
    pub singles: Vec<Card>,
    pub similar_artists: Vec<Card>,
}

/// Fetches YouTube Music Explore (`FEmusic_explore`): moods/genres, charts, and new releases.
pub async fn explore(api: &Api, auth: bool) -> anyhow::Result<ExplorePage> {
    let v = api
        .call("browse", json!({ "browseId": "FEmusic_explore" }), auth)
        .await?;
    Ok(parse_explore(&v))
}

fn parse_explore(v: &Value) -> ExplorePage {
    let sec = &v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]
        ["content"]["sectionListRenderer"];
    let contents = arr(&sec["contents"]);
    let mut moods = Vec::new();
    let mut shelf_items: Vec<Value> = Vec::new();

    for section in contents {
        let nav_grid = &section["gridRenderer"]["items"];
        if nav_grid.is_array() {
            for item in arr(nav_grid) {
                let btn = &item["musicNavigationButtonRenderer"];
                if let Some(m) = parse_mood_button(btn) {
                    moods.push(m);
                }
            }
        }
        let carousel = &section["musicCarouselShelfRenderer"];
        if carousel.is_object() {
            let mut found_mood_in_carousel = false;
            for item in arr(&carousel["contents"]) {
                let btn = &item["musicNavigationButtonRenderer"];
                if btn.is_object() {
                    if let Some(m) = parse_mood_button(btn) {
                        moods.push(m);
                        found_mood_in_carousel = true;
                    }
                }
            }
            if !found_mood_in_carousel {
                shelf_items.push(section.clone());
            }
            continue;
        }
        shelf_items.push(section.clone());
    }

    let shelves_val = Value::Array(shelf_items);
    let parsed_shelves = shelves(&shelves_val, false);
    ExplorePage {
        moods,
        shelves: parsed_shelves,
    }
}

fn parse_mood_button(btn: &Value) -> Option<MoodItem> {
    let title = text(&btn["buttonText"])?;
    let ep = &btn["clickCommand"]["browseEndpoint"];
    let browse_id = ep["browseId"].as_str()?.to_owned();
    let params = ep["params"].as_str().map(str::to_owned);
    let stripe_color = btn["solid"]["leftStripeColor"]
        .as_u64()
        .map(|c| c as u32);
    Some(MoodItem {
        title,
        browse_id,
        params,
        stripe_color,
    })
}

/// Fetches shelves for a mood/genre/charts/new-releases destination.
pub async fn mood_page(
    api: &Api,
    browse_id: &str,
    params: Option<&str>,
    auth: bool,
) -> anyhow::Result<Vec<Shelf>> {
    let mut body = json!({ "browseId": browse_id });
    if let Some(p) = params.filter(|s| !s.is_empty()) {
        body["params"] = json!(p);
    }
    let v = api.call("browse", body, auth).await?;
    let sec = &v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]
        ["content"]["sectionListRenderer"];
    let mut out = shelves(&sec["contents"], false);
    // Some mood/genre pages use `gridRenderer` of two-row cards directly.
    for section in arr(&sec["contents"]) {
        if let Some(grid) = section["gridRenderer"].as_object() {
            let cards: Vec<Card> = arr(grid.get("items").unwrap_or(&Value::Null))
                .iter()
                .filter_map(|i| two_row(&i["musicTwoRowItemRenderer"]))
                .collect();
            if !cards.is_empty() {
                let title = text(&section["gridRenderer"]["header"]["gridHeaderRenderer"]["title"])
                    .unwrap_or_else(|| "Pilihan".to_owned());
                out.push(Shelf {
                    title,
                    strapline: None,
                    strap_thumb: None,
                    own: false,
                    speed_dial: false,
                    kind: ShelfKind::Cards(cards),
                });
            }
        }
        if let Some(ms) = section["musicShelfRenderer"].as_object() {
            let tracks: Vec<Track> = arr(ms.get("contents").unwrap_or(&Value::Null))
                .iter()
                .filter_map(|i| list_item(&i["musicResponsiveListItemRenderer"]))
                .collect();
            if !tracks.is_empty() {
                let title = text(&section["musicShelfRenderer"]["title"])
                    .unwrap_or_else(|| "Lagu".to_owned());
                let rows = tracks.len();
                out.push(Shelf {
                    title,
                    strapline: None,
                    strap_thumb: None,
                    own: false,
                    speed_dial: false,
                    kind: ShelfKind::Songs {
                        tracks,
                        rows,
                        episodes: false,
                    },
                });
            }
        }
    }
    Ok(out)
}

/// Fetches the signed-in user's Library: Liked Music + Playlists, Saved Albums, Saved Artists.
pub async fn library(api: &Api, auth: bool) -> anyhow::Result<LibraryPage> {
    if !auth {
        return Ok(LibraryPage::default());
    }
    let (pl_res, al_res, ar_res) = tokio::join!(
        browse_grid_cards(api, "FEmusic_liked_playlists"),
        browse_grid_cards(api, "FEmusic_liked_albums"),
        browse_artist_cards(api, "FEmusic_library_corpus_track_artists"),
    );

    let mut playlists = pl_res.unwrap_or_default();
    // Ensure Liked Music (`LM`) is always accessible at the top when signed in.
    let has_liked = playlists.iter().any(|c| {
        matches!(&c.target, Target::Playlist(id) if id == "LM" || id == "VLLM")
    });
    if !has_liked {
        playlists.insert(
            0,
            Card {
                title: "Lagu yang Disukai".to_owned(),
                subtitle: "Koleksi otomatis".to_owned(),
                thumbs: Vec::new(),
                target: Target::Playlist("LM".to_owned()),
                round: false,
                links: Vec::new(),
                album: None,
            },
        );
    }

    Ok(LibraryPage {
        playlists,
        albums: al_res.unwrap_or_default(),
        artists: ar_res.unwrap_or_default(),
    })
}

async fn browse_grid_cards(api: &Api, browse_id: &str) -> anyhow::Result<Vec<Card>> {
    let v = api
        .call("browse", json!({ "browseId": browse_id }), true)
        .await?;
    let sec = &v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]
        ["content"]["sectionListRenderer"];
    let mut cards = Vec::new();
    for section in arr(&sec["contents"]) {
        for item in arr(&section["gridRenderer"]["items"]) {
            if let Some(c) = two_row(&item["musicTwoRowItemRenderer"]) {
                cards.push(c);
            }
        }
        for item in arr(&section["musicShelfRenderer"]["contents"]) {
            if let Some(c) = list_card(&item["musicResponsiveListItemRenderer"]) {
                cards.push(c);
            }
        }
    }
    Ok(cards)
}

async fn browse_artist_cards(api: &Api, browse_id: &str) -> anyhow::Result<Vec<Card>> {
    let v = api
        .call("browse", json!({ "browseId": browse_id }), true)
        .await?;
    let sec = &v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]
        ["content"]["sectionListRenderer"];
    let mut cards = Vec::new();
    for section in arr(&sec["contents"]) {
        for item in arr(&section["musicShelfRenderer"]["contents"]) {
            if let Some(c) = list_card(&item["musicResponsiveListItemRenderer"]) {
                cards.push(c);
            }
        }
        for item in arr(&section["gridRenderer"]["items"]) {
            if let Some(c) = two_row(&item["musicTwoRowItemRenderer"]) {
                cards.push(c);
            }
        }
    }
    Ok(cards)
}

fn list_card(r: &Value) -> Option<Card> {
    let cols = arr(&r["flexColumns"]);
    let title = text(
        cols.first()
            .map(|c| &c["musicResponsiveListItemFlexColumnRenderer"]["text"])?,
    )?;
    let subtitle = cols
        .get(1)
        .and_then(|c| text(&c["musicResponsiveListItemFlexColumnRenderer"]["text"]))
        .unwrap_or_default();
    let nav = &r["navigationEndpoint"];
    let tgt = target(nav)?;
    let round = matches!(tgt, Target::Artist(_));
    Some(Card {
        title,
        subtitle,
        thumbs: thumbs(&r["thumbnail"]["musicThumbnailRenderer"]),
        target: tgt,
        round,
        links: Vec::new(),
        album: None,
    })
}

/// Fetches a playlist (`VL...` or raw id), album (`MPREb_...`), or artist (`UC...`) detail page.
pub async fn collection(api: &Api, raw_id: &str, auth: bool) -> anyhow::Result<CollectionDetail> {
    let clean = raw_id.trim();
    let (browse_id, kind) = if clean.starts_with("UC") {
        (clean.to_owned(), CollectionKind::Artist)
    } else if clean.starts_with("MPLA") {
        (
            clean.strip_prefix("MPLA").unwrap_or(clean).to_owned(),
            CollectionKind::Artist,
        )
    } else if clean.starts_with("MPRE") || clean.starts_with("OLAK") {
        (clean.to_owned(), CollectionKind::Album)
    } else if clean.starts_with("VL") {
        (clean.to_owned(), CollectionKind::Playlist)
    } else if clean == "LM" || clean.starts_with("PL") || clean.starts_with("RD") {
        (format!("VL{clean}"), CollectionKind::Playlist)
    } else {
        (clean.to_owned(), CollectionKind::Playlist)
    };

    let v = api
        .call("browse", json!({ "browseId": browse_id }), auth)
        .await?;
    let mut detail = parse_collection(&browse_id, kind, &v);

    // Follow up to 3 continuation pages so larger playlists load cleanly.
    let mut next_token = collection_continuation(&v);
    let mut pages = 0u8;
    while let Some(tok) = next_token.take() {
        if pages >= 3 {
            break;
        }
        pages += 1;
        let Ok(more) = api
            .call("browse", json!({ "continuation": tok }), auth)
            .await
        else {
            break;
        };
        let extra = parse_collection_tracks(&more);
        if extra.is_empty() {
            break;
        }
        detail.tracks.extend(extra);
        next_token = collection_continuation(&more);
    }

    Ok(detail)
}

fn parse_collection(id: &str, kind: CollectionKind, v: &Value) -> CollectionDetail {
    // Support both twoColumnBrowseResultsRenderer (modern WEB_REMIX) and singleColumn.
    let two_col = &v["contents"]["twoColumnBrowseResultsRenderer"];
    let header_resp = &two_col["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]
        ["contents"][0]["musicResponsiveHeaderRenderer"];
    let header_editable = &two_col["tabs"][0]["tabRenderer"]["content"]["sectionListRenderer"]
        ["contents"][0]["musicEditablePlaylistDetailHeaderRenderer"]["header"]
        ["musicResponsiveHeaderRenderer"];
    let header_legacy = &v["header"]["musicDetailHeaderRenderer"];
    let header_immersive = &v["header"]["musicImmersiveHeaderRenderer"];

    let header = if header_resp.is_object() {
        header_resp
    } else if header_editable.is_object() {
        header_editable
    } else if header_legacy.is_object() {
        header_legacy
    } else {
        header_immersive
    };

    let title = text(&header["title"]).unwrap_or_else(|| "Koleksi".to_owned());
    let subtitle = text(&header["subtitle"])
        .or_else(|| text(&header["secondSubtitle"]))
        .unwrap_or_default();
    let description = text(&header["description"]["musicDescriptionShelfRenderer"]["description"])
        .or_else(|| text(&header["description"]));
    let header_thumbs = thumbs(&header["thumbnail"]["musicThumbnailRenderer"])
        .into_iter()
        .chain(thumbs(&header["thumbnail"]["croppedSquareThumbnailRenderer"]))
        .collect::<Vec<_>>();
    let header_thumbs = if header_thumbs.is_empty() {
        thumbs(&v["header"]["musicImmersiveHeaderRenderer"]["thumbnail"]["musicThumbnailRenderer"])
    } else {
        header_thumbs
    };

    let tracks = parse_collection_tracks(v);
    CollectionDetail {
        id: id.to_owned(),
        kind,
        title,
        subtitle,
        description,
        thumbs: header_thumbs,
        tracks,
    }
}

fn parse_collection_tracks(v: &Value) -> Vec<Track> {
    let mut tracks = Vec::new();
    let secondary = arr(
        &v["contents"]["twoColumnBrowseResultsRenderer"]["secondaryContents"]
            ["sectionListRenderer"]["contents"],
    );
    let primary = arr(
        &v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]
            ["content"]["sectionListRenderer"]["contents"],
    );
    let cont_items = arr(&v["continuationContents"]["musicPlaylistShelfContinuation"]["contents"]);
    let cont_shelf = arr(&v["continuationContents"]["musicShelfContinuation"]["contents"]);
    let appended = arr(
        &v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]["continuationItems"],
    );

    for section in secondary.iter().chain(primary.iter()) {
        for item in arr(&section["musicPlaylistShelfRenderer"]["contents"])
            .iter()
            .chain(arr(&section["musicShelfRenderer"]["contents"]).iter())
        {
            if let Some(t) = list_item(&item["musicResponsiveListItemRenderer"]) {
                tracks.push(t);
            }
        }
    }
    for item in cont_items.iter().chain(cont_shelf.iter()).chain(appended.iter()) {
        if let Some(t) = list_item(&item["musicResponsiveListItemRenderer"]) {
            tracks.push(t);
        }
    }
    tracks
}

fn collection_continuation(v: &Value) -> Option<String> {
    let sec = arr(
        &v["contents"]["twoColumnBrowseResultsRenderer"]["secondaryContents"]
            ["sectionListRenderer"]["contents"],
    );
    for section in sec {
        let ps = &section["musicPlaylistShelfRenderer"];
        if let Some(t) = continuation(ps).or_else(|| item_token(arr(&ps["contents"]))) {
            return Some(t);
        }
        let ms = &section["musicShelfRenderer"];
        if let Some(t) = continuation(ms).or_else(|| item_token(arr(&ms["contents"]))) {
            return Some(t);
        }
    }
    let ps_cont = &v["continuationContents"]["musicPlaylistShelfContinuation"];
    continuation(ps_cont)
        .or_else(|| item_token(arr(&ps_cont["contents"])))
        .or_else(|| {
            item_token(arr(
                &v["onResponseReceivedActions"][0]["appendContinuationItemsAction"]
                    ["continuationItems"],
            ))
        })
}

/// Fetches a full YouTube Music Artist catalog: banner, subscribers, top songs,
/// albums, singles/EPs, and similar artists (audio-only).
pub async fn artist_page(api: &Api, raw_id: &str, auth: bool) -> anyhow::Result<ArtistPage> {
    let clean = raw_id.trim();
    let browse_id = clean.strip_prefix("MPLA").unwrap_or(clean).to_owned();
    let v = api
        .call("browse", json!({ "browseId": browse_id }), auth)
        .await?;
    Ok(parse_artist_page(&browse_id, &v))
}

fn parse_artist_page(id: &str, v: &Value) -> ArtistPage {
    let header_immersive = &v["header"]["musicImmersiveHeaderRenderer"];
    let header_visual = &v["header"]["musicVisualHeaderRenderer"];
    let header_detail = &v["header"]["musicDetailHeaderRenderer"];
    let header = if header_immersive.is_object() {
        header_immersive
    } else if header_visual.is_object() {
        header_visual
    } else {
        header_detail
    };

    let name = text(&header["title"]).unwrap_or_else(|| "Artis".to_owned());
    let sub_btn = &header["subscriptionButton"]["subscribeButtonRenderer"];
    let subscribers = text(&header["monthlyListenerCount"])
        .or_else(|| text(&sub_btn["subscriberCountText"]))
        .or_else(|| text(&sub_btn["longSubscriberCountText"]))
        .or_else(|| text(&sub_btn["shortSubscriberCountText"]))
        .or_else(|| text(&sub_btn["subscriberCountWithSubscribeText"]));
    let description = text(&header["description"]);

    let mut header_thumbs = thumbs(&header["thumbnail"]["musicThumbnailRenderer"]);
    if header_thumbs.is_empty() {
        header_thumbs = thumbs(&header["foregroundThumbnail"]["musicThumbnailRenderer"]);
    }
    if header_thumbs.is_empty() {
        header_thumbs = thumbs(&header_visual["thumbnail"]["musicThumbnailRenderer"]);
    }

    let sections = arr(
        &v["contents"]["singleColumnBrowseResultsRenderer"]["tabs"][0]["tabRenderer"]
            ["content"]["sectionListRenderer"]["contents"],
    );

    let mut top_songs = Vec::new();
    let mut albums = Vec::new();
    let mut singles = Vec::new();
    let mut similar_artists = Vec::new();

    for section in sections {
        let music_shelf = &section["musicShelfRenderer"];
        if music_shelf.is_object() {
            for item in arr(&music_shelf["contents"]) {
                if let Some(t) = list_item(&item["musicResponsiveListItemRenderer"]) {
                    top_songs.push(t);
                }
            }
            continue;
        }

        let carousel = &section["musicCarouselShelfRenderer"];
        if !carousel.is_object() {
            continue;
        }
        let shelf_title = text(&carousel["header"]["musicCarouselShelfBasicHeaderRenderer"]["title"])
            .unwrap_or_default()
            .to_lowercase();

        // Skip video-only carousels so Aeri stays strictly audio-only.
        if shelf_title.contains("video") {
            continue;
        }

        let items = arr(&carousel["contents"]);
        if items
            .iter()
            .any(|i| !i["musicResponsiveListItemRenderer"].is_null())
        {
            if top_songs.is_empty() {
                for item in items {
                    if let Some(t) = list_item(&item["musicResponsiveListItemRenderer"]) {
                        top_songs.push(t);
                    }
                }
            }
            continue;
        }

        let is_singles = shelf_title.contains("single") || shelf_title.contains("ep");
        for item in items {
            let Some(card) = two_row(&item["musicTwoRowItemRenderer"]) else {
                continue;
            };
            match card.target {
                Target::Artist(_) => similar_artists.push(card),
                Target::Album(_) => {
                    if is_singles {
                        singles.push(card);
                    } else {
                        albums.push(card);
                    }
                }
                Target::Playlist(_) => {
                    // Only keep playlists if they aren't videos.
                    if !shelf_title.contains("video") && !shelf_title.contains("featured") {
                        albums.push(card);
                    }
                }
                Target::Song(_) => {}
            }
        }
    }

    ArtistPage {
        id: id.to_owned(),
        name,
        subscribers,
        description,
        thumbs: header_thumbs,
        top_songs,
        albums,
        singles,
        similar_artists,
    }
}

/// Searches YouTube Music for an artist by name and returns its `UC...` browse ID.
pub async fn find_artist(api: &Api, name: &str, auth: bool) -> anyhow::Result<Option<String>> {
    let q = name.trim();
    if q.is_empty() {
        return Ok(None);
    }
    // InnerTube search filter for Artists.
    let v = api
        .call(
            "search",
            json!({
                "query": q,
                "params": "EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"
            }),
            auth,
        )
        .await?;
    let (rows, _) = search_page_rows(&v);
    for item in rows {
        let r = &item["musicResponsiveListItemRenderer"];
        if let Some(id) = r["navigationEndpoint"]["browseEndpoint"]["browseId"].as_str() {
            let clean = id.strip_prefix("MPLA").unwrap_or(id);
            if clean.starts_with("UC") {
                return Ok(Some(clean.to_owned()));
            }
        }
    }
    Ok(None)
}

/// Fetches YouTube Music's own plain-text Lyrics tab for a track, if available.
pub async fn lyrics(api: &Api, video_id: &str, auth: bool) -> anyhow::Result<Option<String>> {
    let next = api
        .call("next", json!({ "videoId": video_id }), auth)
        .await?;
    let tabs = arr(
        &next["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]
            ["watchNextTabbedResultsRenderer"]["tabs"],
    );
    let browse_id = tabs.iter().find_map(|t| {
        let ep = &t["tabRenderer"]["endpoint"]["browseEndpoint"];
        let page = ep["browseEndpointContextSupportedConfigs"]
            ["browseEndpointContextMusicConfig"]["pageType"]
            .as_str();
        if page == Some("MUSIC_PAGE_TYPE_TRACK_LYRICS") {
            ep["browseId"].as_str().map(str::to_owned)
        } else {
            None
        }
    });
    let Some(bid) = browse_id else {
        return Ok(None);
    };
    let page = api
        .call("browse", json!({ "browseId": bid }), auth)
        .await?;
    let desc = &page["contents"]["sectionListRenderer"]["contents"][0]
        ["musicDescriptionShelfRenderer"]["description"];
    Ok(text(desc))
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

/// Fetches the "Up next" radio queue and related shelves for `video_id` from the
/// InnerTube `next` endpoint.
pub async fn related(api: &Api, video_id: &str, auth: bool) -> anyhow::Result<Vec<Shelf>> {
    let body = json!({
        "videoId": video_id,
        "playlistId": format!("RDAMVM{video_id}"),
        "isAudioOnly": true,
        "tuner": "ATC",
    });
    let v = api.call("next", body, auth).await?;
    let mut out: Vec<Shelf> = Vec::new();
    let mut seen: Vec<String> = Vec::new();

    let panel = &v["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]
        ["watchNextTabbedResultsRenderer"]["tabs"][0]["tabRenderer"]["content"]
        ["musicQueueRenderer"]["content"]["playlistPanelRenderer"]["contents"];
    let mut radio: Vec<Track> = Vec::new();
    for item in arr(panel) {
        if let Some(t) = playlist_panel_track(&item["playlistPanelVideoRenderer"]) {
            if !radio.iter().any(|x| x.id == t.id) {
                radio.push(t);
            }
        }
    }
    if !radio.is_empty() {
        out.push(Shelf {
            title: "Radio & lagu terkait".to_owned(),
            strapline: None,
            strap_thumb: None,
            own: false,
            speed_dial: false,
            kind: ShelfKind::Songs {
                tracks: radio,
                rows: 4,
                episodes: false,
            },
        });
        seen.push("radio & lagu terkait".to_owned());
    }

    collect_shelves(&v, 0, &mut out, &mut seen);
    // Keep the radio shelf first, then the remaining shelves.
    out.truncate(12);
    Ok(out)
}

fn playlist_panel_track(r: &Value) -> Option<Track> {
    if r.is_null() {
        return None;
    }
    let id = r["videoId"].as_str()?.to_owned();
    let title = text(&r["title"]).or_else(|| r["title"]["simpleText"].as_str().map(str::to_owned))?;
    let mut artists = artist_links(&r["longBylineText"]);
    let mut album = None;
    for run in runs(&r["longBylineText"]) {
        if page_type(run) == Some("MUSIC_PAGE_TYPE_ALBUM") {
            album = Some(Link {
                name: run["text"].as_str().unwrap_or_default().to_owned(),
                id: browse_id(run),
            });
        }
    }
    if artists.is_empty() {
        if let Some(line) = text(&r["longBylineText"]) {
            let name = line.split('•').next().unwrap_or(&line).trim();
            if !name.is_empty() {
                artists.push(Link {
                    name: name.to_owned(),
                    id: None,
                });
            }
        }
    }
    let duration = text(&r["lengthText"])
        .or_else(|| r["lengthText"]["simpleText"].as_str().map(str::to_owned))
        .and_then(|s| parse_duration(&s));
    let mut thumbs_list = thumbs(&r["thumbnail"]["musicThumbnailRenderer"]);
    if thumbs_list.is_empty() {
        thumbs_list = thumbs(&r["thumbnail"]);
    }
    Some(Track {
        id,
        title,
        artists,
        album,
        duration,
        thumbs: thumbs_list,
        track_nr: None,
        plays: None,
        music_video: false,
        video: false,
        explicit: false,
        stands_for: None,
    })
}

fn collect_shelves(v: &Value, depth: usize, out: &mut Vec<Shelf>, seen: &mut Vec<String>) {
    if depth > 14 || out.len() >= 12 {
        return;
    }
    match v {
        Value::Object(map) => {
            for (key, val) in map {
                if out.len() >= 12 {
                    return;
                }
                if key == "musicCarouselShelfRenderer" {
                    let wrapper = json!({ "musicCarouselShelfRenderer": val });
                    if let Some(s) = shelf(&wrapper, false) {
                        let k = s.title.to_lowercase();
                        if !seen.contains(&k) {
                            seen.push(k);
                            out.push(s);
                        }
                    }
                } else if key == "musicGridCarouselShelfViewModel" {
                    if let Some(s) = grid_shelf(val, false) {
                        let k = s.title.to_lowercase();
                        if !seen.contains(&k) {
                            seen.push(k);
                            out.push(s);
                        }
                    }
                } else if key == "musicShelfRenderer" {
                    if let Some(s) = music_shelf_renderer(val) {
                        let k = s.title.to_lowercase();
                        if !seen.contains(&k) {
                            seen.push(k);
                            out.push(s);
                        }
                    }
                }
                collect_shelves(val, depth + 1, out, seen);
            }
        }
        Value::Array(items) => {
            for item in items {
                collect_shelves(item, depth + 1, out, seen);
            }
        }
        _ => {}
    }
}

fn music_shelf_renderer(s: &Value) -> Option<Shelf> {
    let tracks: Vec<Track> = arr(&s["contents"])
        .iter()
        .filter_map(|i| list_item(&i["musicResponsiveListItemRenderer"]))
        .collect();
    if tracks.is_empty() {
        return None;
    }
    let title = text(&s["title"]).unwrap_or_else(|| "Lagu terkait".to_owned());
    Some(Shelf {
        title,
        strapline: None,
        strap_thumb: None,
        own: false,
        speed_dial: false,
        kind: ShelfKind::Songs {
            tracks,
            rows: 4,
            episodes: false,
        },
    })
}
