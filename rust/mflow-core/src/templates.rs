use crate::schema::{
    CanvasLayout, Connection, ExecutionSettings, NodeInstance, NodePosition, WorkflowDocument,
    FLOW_SCHEMA_VERSION,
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
        description: "Reads Android battery & network telemetry and archives a JSON report.".to_string(),
        category_group: "Device".to_string(),
        enabled: true,
        nodes: vec![
            make_node("d1", "trigger.manual", "Manual Check", json!({})),
            make_node("d2", "android.device_info", "Read Telemetry", json!({})),
            make_node("d3", "file.write", "Save Snapshot", json!({
                "path": "device-snapshot.json",
                "content": "{{d2.info}}",
                "append": false
            })),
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

    vec![api_flow, share_flow, device_flow]
}
