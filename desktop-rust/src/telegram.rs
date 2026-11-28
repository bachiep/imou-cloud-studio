use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::time::Duration;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TelegramTestResult {
    pub ok: bool,
    pub message: String,
}

pub async fn send_message(
    bot_token: &str,
    chat_id: &str,
    topic_id: &str,
    text: &str,
) -> TelegramTestResult {
    let tok = bot_token.trim();
    let cid = chat_id.trim();
    if tok.is_empty() || cid.is_empty() {
        return TelegramTestResult {
            ok: false,
            message: "Bot Token and Chat ID are required.".to_string(),
        };
    }

    let mut body = json!({
        "chat_id": cid,
        "text": text
    });
    if let Ok(tid) = topic_id.trim().parse::<i64>() {
        if tid > 0 {
            body["message_thread_id"] = json!(tid);
        }
    }

    let client = match Client::builder().timeout(Duration::from_secs(10)).build() {
        Ok(c) => c,
        Err(e) => {
            return TelegramTestResult {
                ok: false,
                message: format!("HTTP error: {e}"),
            }
        }
    };

    let url = format!("https://api.telegram.org/bot{tok}/sendMessage");
    match client.post(url).json(&body).send().await {
        Ok(r) => {
            let status = r.status();
            let v: Value = r.json().await.unwrap_or_default();
            if status.is_success() && v.get("ok").and_then(|x| x.as_bool()).unwrap_or(false) {
                TelegramTestResult {
                    ok: true,
                    message: "Message delivered to Telegram!".to_string(),
                }
            } else {
                let desc = v
                    .get("description")
                    .and_then(|x| x.as_str())
                    .unwrap_or("Telegram API rejected request");
                TelegramTestResult {
                    ok: false,
                    message: format!("Telegram error: {desc}"),
                }
            }
        }
        Err(e) => TelegramTestResult {
            ok: false,
            message: format!("Network error contacting Telegram: {e}"),
        },
    }
}

pub async fn send_test_message(
    bot_token: &str,
    chat_id: &str,
    topic_id: &str,
    lang: &str,
) -> TelegramTestResult {
    let text = if lang.eq_ignore_ascii_case("vi") {
        "Imou Cloud Studio đã kết nối thành công với Bot Telegram của bạn! (by pachipdz)"
    } else {
        "Imou Cloud Studio connected successfully to your Telegram Bot! (by pachipdz)"
    };
    send_message(bot_token, chat_id, topic_id, text).await
}
