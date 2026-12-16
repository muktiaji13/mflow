use crate::schema::{
    CanvasLayout, Connection, ExecutionSettings, NodeInstance, NodePosition, WorkflowDocument,
    WorkflowVariable, FLOW_SCHEMA_VERSION,
};
use serde_json::json;
use std::collections::BTreeMap;

fn make_node(id: &str, type_id: &str, name: &str, params: serde_json::Value) -> NodeInstance {
    let map = params
        .as_object()
        .cloned()
        .map(|o| o.into_iter().collect())
        .unwrap_or_default();
    NodeInstance {
        id: id.to_string(),
        type_id: type_id.to_string(),
        name: name.to_string(),
        params: map,
        continue_on_error: false,
        timeout_secs: None,
        retry_count: 0,
        notes: String::new(),
    }
}

fn edge(id: &str, from: &str, fp: &str, to: &str, tp: &str) -> Connection {
    Connection {
        id: id.to_string(),
        from_node: from.to_string(),
        from_port: fp.to_string(),
        to_node: to.to_string(),
        to_port: tp.to_string(),
    }
}

fn layout_from(coords: &[(&str, f64, f64)]) -> CanvasLayout {
    let mut positions = BTreeMap::new();
    for (id, x, y) in coords {
        positions.insert((*id).to_string(), NodePosition { x: *x, y: *y });
    }
    CanvasLayout {
        positions,
        ..CanvasLayout::default()
    }
}

/// Returns built-in starter mobile workflows ready for instant inspection & testing.
pub fn default_templates() -> Vec<WorkflowDocument> {
    let api_flow = WorkflowDocument {
        schema_version: FLOW_SCHEMA_VERSION,
        id: "tpl-api-status-log".to_string(),
        name: "API Health Check to File".to_string(),
        workflow_version: "0.1.0".to_string(),
        description: "Calls an HTTPS JSON endpoint, checks status 200, and saves a timestamped summary in the project folder.".to_string(),
        category_group: "HTTP & Files".to_string(),
        enabled: true,
        nodes: vec![
            make_node("n1", "trigger.manual", "Run Check", json!({"payload": "manual"})),
            make_node("n2", "http.request", "Fetch API", json!({
                "method": "GET",
                "url": "https://httpbin.org/json",
                "headers": "{}",
                "body": "",
                "timeout_secs": 15
            })),
            make_node("n3", "logic.if", "Is HTTP 200?", json!({
                "left": "{{n2.status}}",
                "operator": "equals",
                "right": "200"
            })),
            make_node("n4", "file.write", "Save Report", json!({
                "path": "api-health.txt",
                "content": "Status: {{n2.status}}\nBody: {{n2.body}}",
                "append": false
            })),
            make_node("n5", "android.notification", "Notify Ready", json!({
                "title": "MFlow API Check",
                "body": "Saved report with status {{n2.status}}"
            })),
        ],
        connections: vec![
            edge("c1", "n1", "trigger", "n2", "in"),
            edge("c2", "n2", "status", "n3", "value"),
            edge("c3", "n3", "true_out", "n4", "in"),
            edge("c4", "n4", "path", "n5", "in"),
        ],
        variables: BTreeMap::new(),
        settings: ExecutionSettings::default(),
        layout: layout_from(&[
            ("n1", 40.0, 80.0),
            ("n2", 260.0, 80.0),
            ("n3", 480.0, 80.0),
            ("n4", 700.0, 40.0),
            ("n5", 920.0, 40.0),
        ]),
    };

    let share_flow = WorkflowDocument {
        schema_version: FLOW_SCHEMA_VERSION,
        id: "tpl-share-bookmark".to_string(),
        name: "Save Shared Link Note".to_string(),
        workflow_version: "0.1.0".to_string(),
        description: "Captures text/URLs shared from another Android app, hashes & appends to shared-links.txt.".to_string(),
        category_group: "Android Automation".to_string(),
        enabled: true,
        nodes: vec![
            make_node("s1", "trigger.share_in", "Incoming Share", json!({
                "fallback_text": "https://banyux.org"
            })),
            make_node("s2", "data.text_transform", "Format Entry", json!({
                "op": "trim",
                "template": "{{s1.shared_text}}"
            })),
            make_node("s3", "file.write", "Append Links", json!({
                "path": "shared-links.txt",
                "content": "- {{s2.out}}\n",
                "append": true
            })),
            make_node("s4", "android.toast", "Confirm Saved", json!({
                "message": "Saved link to workspace"
            })),
        ],
        connections: vec![
            edge("sc1", "s1", "shared_text", "s2", "in"),
            edge("sc2", "s2", "out", "s3", "in"),
            edge("sc3", "s3", "path", "s4", "in"),
        ],
        variables: BTreeMap::new(),
        settings: ExecutionSettings::default(),
        layout: layout_from(&[
            ("s1", 40.0, 100.0),
            ("s2", 260.0, 100.0),
            ("s3", 480.0, 100.0),
            ("s4", 700.0, 100.0),
        ]),
    };

    let device_flow = WorkflowDocument {
        schema_version: FLOW_SCHEMA_VERSION,
        id: "tpl-device-snapshot".to_string(),
        name: "Device Telemetry Snapshot".to_string(),
        workflow_version: "0.1.0".to_string(),
        description: "Reads Android battery & network telemetry and archives a JSON report."
            .to_string(),
        category_group: "Device".to_string(),
        enabled: true,
        nodes: vec![
            make_node("d1", "trigger.manual", "Manual Check", json!({})),
            make_node("d2", "android.device_info", "Read Telemetry", json!({})),
            make_node(
                "d3",
                "file.write",
                "Save Snapshot",
                json!({
                    "path": "device-snapshot.json",
                    "content": "{{d2.info}}",
                    "append": false
                }),
            ),
        ],
        connections: vec![
            edge("dc1", "d1", "trigger", "d2", "in"),
            edge("dc2", "d2", "info", "d3", "in"),
        ],
        variables: BTreeMap::new(),
        settings: ExecutionSettings::default(),
        layout: layout_from(&[
            ("d1", 40.0, 100.0),
            ("d2", 260.0, 100.0),
            ("d3", 480.0, 100.0),
        ]),
    };

    let webhook_flow = WorkflowDocument {
        schema_version: FLOW_SCHEMA_VERSION,
        id: "tpl-webhook-alert".to_string(),
        name: "Webhook Alert (Discord / Telegram)".to_string(),
        workflow_version: "0.1.0".to_string(),
        description: "Reads Android battery/network telemetry and sends a formatted Discord, Slack, or Telegram webhook notification.".to_string(),
        category_group: "Integrations & Webhooks".to_string(),
        enabled: true,
        nodes: vec![
            make_node("w1", "trigger.manual", "Manual Trigger", json!({})),
            make_node("w2", "android.device_info", "Read Battery", json!({})),
            make_node("w3", "notify.webhook", "Send Webhook Alert", json!({
                "preset": "discord",
                "url": "https://discord.com/api/webhooks/YOUR_ID/YOUR_TOKEN",
                "secret_token": "",
                "message": "MFlow device status - Battery {{w2.battery_pct}}% | {{w2.info}}",
                "extra_json": "{}"
            })),
            make_node("w4", "android.notification", "Confirm Sent", json!({
                "title": "Webhook Sent",
                "body": "Status {{w3.status}} posted"
            })),
        ],
        connections: vec![
            edge("wc1", "w1", "trigger", "w2", "in"),
            edge("wc2", "w2", "info", "w3", "in"),
            edge("wc3", "w3", "status", "w4", "in"),
        ],
        variables: BTreeMap::new(),
        settings: ExecutionSettings::default(),
        layout: layout_from(&[
            ("w1", 40.0, 90.0),
            ("w2", 260.0, 90.0),
            ("w3", 480.0, 90.0),
            ("w4", 700.0, 90.0),
        ]),
    };

    let intent_flow = WorkflowDocument {
        schema_version: FLOW_SCHEMA_VERSION,
        id: "tpl-api-open-app".to_string(),
        name: "API JSON Extract & Open App Intent".to_string(),
        workflow_version: "0.1.0".to_string(),
        description: "Fetches JSON from GitHub/API, extracts html_url, and opens it via an Android app intent or deep link.".to_string(),
        category_group: "Cross-App Automation".to_string(),
        enabled: true,
        nodes: vec![
            make_node("a1", "trigger.manual", "Fetch Release", json!({})),
            make_node("a2", "http.request", "GET Repo JSON", json!({
                "method": "GET",
                "url": "https://api.github.com/repos/muktiaji13/mflow",
                "headers": "{\"Accept\":\"application/vnd.github+json\"}",
                "body": "",
                "timeout_secs": 15
            })),
            make_node("a3", "data.object_op", "Extract html_url", json!({
                "source": "{{a2.json}}",
                "path": "html_url"
            })),
            make_node("a4", "android.send_intent", "Open in Browser / App", json!({
                "action": "VIEW",
                "target_uri": "{{a3.value}}",
                "target_package": "",
                "mime_type": "",
                "extras_json": "{}"
            })),
        ],
        connections: vec![
            edge("ac1", "a1", "trigger", "a2", "in"),
            edge("ac2", "a2", "json", "a3", "object"),
            edge("ac3", "a3", "value", "a4", "in"),
        ],
        variables: BTreeMap::new(),
        settings: ExecutionSettings::default(),
        layout: layout_from(&[
            ("a1", 40.0, 90.0),
            ("a2", 260.0, 90.0),
            ("a3", 480.0, 90.0),
            ("a4", 700.0, 90.0),
        ]),
    };

    let share_hash_flow = WorkflowDocument {
        schema_version: FLOW_SCHEMA_VERSION,
        id: "tpl-share-hash-note".to_string(),
        name: "Incoming Share -> Hash & Save".to_string(),
        workflow_version: "0.1.0".to_string(),
        description: "Receives text shared from another app, saves it into workspace, computes SHA-256 digest, and copies the hash.".to_string(),
        category_group: "Cross-App Automation".to_string(),
        enabled: true,
        nodes: vec![
            make_node("sh1", "trigger.share_in", "Incoming Share", json!({
                "fallback_text": "Shared note sample"
            })),
            make_node("sh2", "file.write", "Save Shared Text", json!({
                "path": "shared-note.txt",
                "content": "{{sh1.shared_text}}",
                "append": false
            })),
            make_node("sh3", "file.hash", "Hash Saved File", json!({
                "path": "shared-note.txt"
            })),
            make_node("sh4", "android.clipboard_write", "Copy SHA-256", json!({
                "text": "{{sh3.sha256}}"
            })),
        ],
        connections: vec![
            edge("shc1", "sh1", "shared_text", "sh2", "in"),
            edge("shc2", "sh2", "path", "sh3", "in"),
            edge("shc3", "sh3", "sha256", "sh4", "in"),
        ],
        variables: BTreeMap::new(),
        settings: ExecutionSettings::default(),
        layout: layout_from(&[
            ("sh1", 40.0, 90.0),
            ("sh2", 260.0, 90.0),
            ("sh3", 480.0, 90.0),
            ("sh4", 700.0, 90.0),
        ]),
    };

    let mut tg_vars = BTreeMap::new();
    tg_vars.insert(
        "telegram_bot_token".to_string(),
        WorkflowVariable {
            value: json!(""),
            secret: true,
            description: "Telegram Bot token from @BotFather (stored locally outside exported .flow files)"
                .to_string(),
        },
    );
    let telegram_bot_flow = WorkflowDocument {
        schema_version: FLOW_SCHEMA_VERSION,
        id: "tpl-telegram-bot".to_string(),
        name: "Telegram Bot Auto-Reply".to_string(),
        workflow_version: "0.1.0".to_string(),
        description: "Listens for incoming Telegram bot chats/commands via @BotFather token and replies automatically.".to_string(),
        category_group: "Telegram".to_string(),
        enabled: true,
        nodes: vec![
            make_node(
                "n1",
                "trigger.telegram_message",
                "Telegram Trigger",
                json!({
                    "bot_token": "{{vars.telegram_bot_token}}",
                    "command_filter": "",
                    "allowed_chat_ids": "",
                    "sample_text": "/status",
                    "sample_chat_id": ""
                }),
            ),
            make_node(
                "n2",
                "telegram.send_message",
                "Reply to Chat",
                json!({
                    "bot_token": "{{vars.telegram_bot_token}}",
                    "chat_id": "{{n1.chat_id}}",
                    "text": "Halo {{n1.first_name}}! Pesan diterima: {{n1.text}}"
                }),
            ),
        ],
        connections: vec![edge("c1", "n1", "trigger", "n2", "in")],
        variables: tg_vars,
        settings: ExecutionSettings {
            allow_background_execution: true,
            ..ExecutionSettings::default()
        },
        layout: layout_from(&[("n1", 60.0, 120.0), ("n2", 340.0, 120.0)]),
    };

    vec![
        api_flow,
        share_flow,
        device_flow,
        webhook_flow,
        intent_flow,
        share_hash_flow,
        telegram_bot_flow,
    ]
}
