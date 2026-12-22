//! Playlist mutations on the signed-in account (port of `ytm::create_playlist`,
//! `ytm::add_videos`, `ytm::delete_playlist`).

use serde_json::{json, Value};

use crate::core::ytmapi::Api;

fn bare_id(id: &str) -> &str {
    id.strip_prefix("VL").unwrap_or(id)
}

fn clean_title(title: &str) -> String {
    title.chars().filter(|c| !matches!(c, '<' | '>')).collect()
}

/// Send a signed-in write and fail when YouTube Music does not report success.
async fn write(api: &Api, endpoint: &str, body: Value) -> anyhow::Result<Value> {
    let value = api.call(endpoint, body, true).await?;
    if value["status"]
        .as_str()
        .is_some_and(|s| !s.contains("SUCCEEDED"))
    {
        anyhow::bail!("YouTube Music rejected the change");
    }
    Ok(value)
}

/// Create a private playlist. `video_ids` may be empty or hold initial songs.
pub async fn create(api: &Api, title: &str, video_ids: &[String]) -> anyhow::Result<String> {
    let title = clean_title(title);
    let mut body = json!({
        "title": title,
        "description": "",
        "privacyStatus": "PRIVATE",
    });
    if !video_ids.is_empty() {
        body["videoIds"] = json!(video_ids);
    }
    let value = write(api, "playlist/create", body).await?;
    value["playlistId"]
        .as_str()
        .map(str::to_owned)
        .ok_or_else(|| anyhow::anyhow!("YouTube Music did not return a playlist"))
}

/// Add songs to a playlist. With `skip_duplicates`, songs already in it are left out
/// (`DEDUPE_OPTION_DROP_DUPLICATE`); otherwise they are added again (`DEDUPE_OPTION_SKIP`).
pub async fn add_videos(
    api: &Api,
    playlist_id: &str,
    video_ids: &[String],
    skip_duplicates: bool,
) -> anyhow::Result<()> {
    let option = if skip_duplicates {
        "DEDUPE_OPTION_DROP_DUPLICATE"
    } else {
        "DEDUPE_OPTION_SKIP"
    };
    let actions: Vec<Value> = video_ids
        .iter()
        .map(|v| {
            json!({
                "action": "ACTION_ADD_VIDEO",
                "addedVideoId": v,
                "dedupeOption": option,
            })
        })
        .collect();
    write(
        api,
        "browse/edit_playlist",
        json!({ "playlistId": bare_id(playlist_id), "actions": actions }),
    )
    .await?;
    Ok(())
}

/// Remove songs from a playlist by video id.
pub async fn remove_videos(
    api: &Api,
    playlist_id: &str,
    video_ids: &[String],
) -> anyhow::Result<()> {
    let actions: Vec<Value> = video_ids
        .iter()
        .map(|v| {
            json!({
                "action": "ACTION_REMOVE_VIDEO_BY_VIDEO_ID",
                "removedVideoId": v,
            })
        })
        .collect();
    write(
        api,
        "browse/edit_playlist",
        json!({ "playlistId": bare_id(playlist_id), "actions": actions }),
    )
    .await?;
    Ok(())
}

/// Rename and re-describe a playlist; `privacy` may be e.g. `PRIVATE`, `UNLISTED`, `PUBLIC`.
pub async fn edit(
    api: &Api,
    playlist_id: &str,
    title: &str,
    description: &str,
    privacy: Option<&str>,
) -> anyhow::Result<()> {
    let mut actions = vec![
        json!({ "action": "ACTION_SET_PLAYLIST_NAME", "playlistName": clean_title(title) }),
        json!({ "action": "ACTION_SET_PLAYLIST_DESCRIPTION", "playlistDescription": description }),
    ];
    if let Some(privacy) = privacy {
        actions.push(json!({ "action": "ACTION_SET_PLAYLIST_PRIVACY", "playlistPrivacy": privacy }));
    }
    write(
        api,
        "browse/edit_playlist",
        json!({ "playlistId": bare_id(playlist_id), "actions": actions }),
    )
    .await?;
    Ok(())
}

/// Delete a playlist owned by the signed-in account.
pub async fn delete(api: &Api, playlist_id: &str) -> anyhow::Result<()> {
    write(
        api,
        "playlist/delete",
        json!({ "playlistId": bare_id(playlist_id) }),
    )
    .await?;
    Ok(())
}
