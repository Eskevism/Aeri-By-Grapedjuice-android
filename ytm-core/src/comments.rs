//! A song's comments (now playing's Comments panel), ported from `ytm::comments`
//! and the backend's comment actions.

use serde_json::{json, Value};

use crate::core::ytmapi::Api;

fn arr<'a>(v: &'a Value) -> &'a [Value] {
    v.as_array().map(Vec::as_slice).unwrap_or(&[])
}

fn first_string(v: &Value, key: &str) -> Option<String> {
    match v {
        Value::Object(m) => m
            .get(key)
            .and_then(Value::as_str)
            .map(str::to_owned)
            .or_else(|| m.values().find_map(|x| first_string(x, key))),
        Value::Array(a) => a.iter().find_map(|x| first_string(x, key)),
        _ => None,
    }
}

/// The continuation token of a song's comments tab (`None` when comments are off).
pub async fn comments_token(api: &Api, video_id: &str, auth: bool) -> anyhow::Result<Option<String>> {
    let watch = api.call("next", json!({ "videoId": video_id }), auth).await?;
    let tabs = &watch["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]
        ["watchNextTabbedResultsRenderer"]["tabs"];
    let list = arr(tabs);
    let tab = list
        .iter()
        .find(|t| t["tabRenderer"]["title"] == "Comments")
        .or_else(|| {
            list.iter().find(|t| {
                !t["tabRenderer"]["content"]["sectionListRenderer"].is_null()
            })
        });
    Ok(tab.and_then(|t| first_string(&t["tabRenderer"]["content"], "continuation")))
}

/// The raw first page of comments (`None` when comments are turned off).
pub async fn comments(api: &Api, video_id: &str, auth: bool) -> anyhow::Result<Option<Value>> {
    let Some(token) = comments_token(api, video_id, auth).await? else {
        return Ok(None);
    };
    let page = api.call("next", json!({ "continuation": token }), auth).await?;
    Ok(Some(page))
}

/// One rendered comment.
#[derive(Debug, Clone)]
pub struct Comment {
    pub author: String,
    pub text: String,
    pub like_count: String,
    pub published: String,
}

/// Pulls the comments out of a `next` continuation response.
/// Handles both the entity payloads (`commentEntityPayload`) and the older
/// `commentRenderer` shape.
pub fn parse_comment_page(page: &Value) -> Vec<Comment> {
    let mut out = Vec::new();
    fn walk(v: &Value, out: &mut Vec<Comment>) {
        match v {
            Value::Object(m) => {
                if let Some(entity) = m.get("commentEntityPayload") {
                    let props = &entity["properties"];
                    let author = &entity["author"];
                    let toolbar = &entity["toolbar"];
                    let text = props["content"]["content"]
                        .as_str()
                        .map(str::to_owned)
                        .unwrap_or_else(|| props["content"]["toString"].as_str().unwrap_or_default().to_owned());
                    if !text.is_empty() {
                        out.push(Comment {
                            author: author["displayName"].as_str().unwrap_or_default().to_owned(),
                            text,
                            like_count: toolbar["likeCountNotliked"].as_str().unwrap_or_default().to_owned(),
                            published: props["publishedTime"].as_str().unwrap_or_default().to_owned(),
                        });
                    }
                    return;
                }
                if m.get("commentRenderer").is_some() {
                    let r = &m["commentRenderer"];
                    let text: String = arr(&r["contentText"]["runs"])
                        .iter()
                        .filter_map(|x| x["text"].as_str())
                        .collect();
                    if !text.is_empty() {
                        let author = arr(&r["authorText"]["runs"])
                            .first()
                            .and_then(|x| x["text"].as_str())
                            .unwrap_or_default()
                            .to_owned();
                        out.push(Comment {
                            author,
                            text,
                            like_count: r["voteCount"]["simpleText"].as_str().unwrap_or_default().to_owned(),
                            published: r["publishedTimeText"]["runs"]
                                .as_array()
                                .and_then(|a| a.first())
                                .and_then(|x| x["text"].as_str())
                                .unwrap_or_default()
                                .to_owned(),
                        });
                    }
                    return;
                }
                for x in m.values() {
                    walk(x, out);
                }
            }
            Value::Array(a) => {
                for x in a {
                    walk(x, out);
                }
            }
            _ => {}
        }
    }
    walk(page, &mut out);
    out
}

/// The continuation token for the next page of a comments list, if any.
pub fn next_page_token(page: &Value) -> Option<String> {
    fn walk(v: &Value) -> Option<String> {
        match v {
            Value::Object(m) => {
                if let Some(tok) = m
                    .get("continuationCommand")
                    .and_then(|c| c["token"].as_str())
                {
                    return Some(tok.to_owned());
                }
                m.values().find_map(walk)
            }
            Value::Array(a) => a.iter().find_map(walk),
            _ => None,
        }
    }
    walk(page)
}

/// Next page of comments through a continuation token.
pub async fn comments_page(api: &Api, token: &str, auth: bool) -> anyhow::Result<Value> {
    api.call("next", json!({ "continuation": token }), auth).await
}

/// A comment action as the signed-in account (reply, like, delete, ...).
pub async fn comment_action(
    api: &Api,
    endpoint: &str,
    body: Value,
) -> anyhow::Result<Value> {
    api.call(endpoint, body, true).await
}
