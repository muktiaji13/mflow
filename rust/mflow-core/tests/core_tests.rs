use mflow_core::catalog::{build_catalog, find_node_spec};
use mflow_core::planner::build_execution_plan;
use mflow_core::schema::{
    CanvasLayout, Connection, ExecutionSettings, NodeInstance, NodePosition, WorkflowDocument,
    WorkflowVariable, FLOW_SCHEMA_VERSION,
};
use mflow_core::templates::default_templates;
use mflow_core::transform::{eval_transform, TransformRequest};
use mflow_core::types::FlowValueType;
use mflow_core::validator::{missing_required_secrets, validate_workflow};
use serde_json::json;
use std::collections::BTreeMap;

fn sample_node(id: &str, type_id: &str, params: serde_json::Value) -> NodeInstance {
    let map = params
        .as_object()
        .cloned()
        .map(|obj| obj.into_iter().collect())
        .unwrap_or_default();
    NodeInstance {
        id: id.to_string(),
        type_id: type_id.to_string(),
        name: id.to_string(),
        params: map,
        continue_on_error: false,
        timeout_secs: None,
        retry_count: 0,
        notes: String::new(),
    }
}

fn conn(id: &str, from: &str, from_port: &str, to: &str, to_port: &str) -> Connection {
    Connection {
        id: id.to_string(),
        from_node: from.to_string(),
        from_port: from_port.to_string(),
        to_node: to.to_string(),
        to_port: to_port.to_string(),
    }
}

#[test]
fn banyux_flow_v1_schema_roundtrips_cleanly() {
    let raw = json!({
        "schema_version": FLOW_SCHEMA_VERSION,
        "id": "wf-1",
        "name": "API Fetcher",
        "workflow_version": "0.1.0",
        "description": "Portable desktop and mobile flow",
        "category_group": "Automation",
        "enabled": true,
        "nodes": [
            {
                "id": "t1",
                "type_id": "trigger.manual",
                "name": "Manual Trigger",
                "params": {"payload": "hello"}
            },
            {
                "id": "w1",
                "type_id": "file.write",
                "name": "Save File",
                "params": {"path": "out.txt", "content": "{{t1.payload}}"}
            }
        ],
        "connections": [
            {
                "id": "c1",
                "from_node": "t1",
                "from_port": "trigger",
                "to_node": "w1",
                "to_port": "in"
            }
        ],
        "variables": {
            "api_token": {
                "value": "super-secret-value",
                "secret": true,
                "description": "API token"
            }
        },
        "settings": {
            "max_loop_iterations": 250,
            "per_node_timeout_secs": 30
        },
        "layout": {
            "positions": {
                "t1": {"x": 80.0, "y": 120.0},
                "w1": {"x": 380.0, "y": 120.0}
            },
            "snap_to_grid": true
        }
    });

    let doc: WorkflowDocument = serde_json::from_value(raw).expect("valid v1 schema");
    assert_eq!(doc.schema_version, 1);
    assert_eq!(doc.nodes.len(), 2);
    assert_eq!(doc.connections.len(), 1);
    assert!(doc.variables["api_token"].secret);
    assert_eq!(doc.settings.max_loop_iterations, 250);
    assert_eq!(
        doc.layout.positions["t1"],
        NodePosition { x: 80.0, y: 120.0 }
    );

    let back = serde_json::to_string(&doc).expect("serialize");
    let reparsed: WorkflowDocument = serde_json::from_str(&back).expect("reparse");
    assert_eq!(reparsed.id, "wf-1");
}

#[test]
fn catalog_exposes_compatible_mobile_nodes() {
    let catalog = build_catalog();
    for required in [
        "trigger.manual",
        "trigger.schedule",
        "trigger.share_in",
        "file.list_dir",
        "file.read",
        "file.write",
        "file.copy",
        "file.delete",
        "file.hash",
        "http.request",
        "http.download",
        "logic.if",
        "logic.switch",
        "logic.delay",
        "logic.for_each",
        "logic.stop",
        "data.variable",
        "data.set_var",
        "data.get_var",
        "data.json_parse",
        "data.object_op",
        "data.text_transform",
        "data.regex",
        "android.notification",
        "android.toast",
        "android.clipboard_write",
        "android.clipboard_read",
        "android.open_url",
        "android.share_text",
        "android.device_info",
        "android.send_intent",
        "notify.webhook",
        "trigger.telegram_message",
        "telegram.send_message",
        "telegram.send_document",
    ] {
        assert!(
            find_node_spec(required).is_some(),
            "missing node spec: {required}"
        );
    }
    assert!(catalog.len() >= 35);

    let logic_if = find_node_spec("logic.if").unwrap();
    assert!(logic_if.inputs.iter().any(|p| p.id == "value"));
    assert!(logic_if.inputs.iter().any(|p| p.id == "compare_to"));
    assert!(logic_if.outputs.iter().any(|p| p.id == "true_out"));
    assert!(logic_if.outputs.iter().any(|p| p.id == "false_out"));

    assert!(FlowValueType::Trigger.can_connect_to(FlowValueType::Any));
    assert!(FlowValueType::String.can_connect_to(FlowValueType::String));
    assert!(!FlowValueType::Object.can_connect_to(FlowValueType::Number));
}

#[test]
fn validator_catches_cycles_missing_triggers_and_clamps_short_schedules() {
    let mut doc = WorkflowDocument::new("Cycle Test");
    doc.nodes = vec![
        sample_node("n1", "data.text_transform", json!({"template": "a"})),
        sample_node("n2", "data.text_transform", json!({"template": "b"})),
    ];
    doc.connections = vec![
        conn("c1", "n1", "out", "n2", "in"),
        conn("c2", "n2", "out", "n1", "in"),
    ];

    let report = validate_workflow(&doc);
    assert!(!report.ok);
    assert!(report
        .errors
        .iter()
        .any(|e| e.message.to_lowercase().contains("cycle")));
    assert!(report
        .errors
        .iter()
        .any(|e| e.message.to_lowercase().contains("trigger")));

    let mut sched_doc = WorkflowDocument::new("Short Schedule");
    sched_doc.nodes = vec![sample_node(
        "s1",
        "trigger.schedule",
        json!({"mode": "interval", "interval_secs": 120}),
    )];
    let sched_report = validate_workflow(&sched_doc);
    assert!(sched_report.ok);
    assert!(
        sched_report
            .warnings
            .iter()
            .any(|w| w.message.contains("900") || w.message.contains("15")),
        "expected Android WorkManager 15-min clamp warning, got {:?}",
        sched_report.warnings
    );
}

#[test]
fn planner_builds_deterministic_topological_order() {
    let mut doc = WorkflowDocument::new("Pipeline");
    doc.nodes = vec![
        sample_node("t1", "trigger.manual", json!({})),
        sample_node("h1", "http.request", json!({"url": "https://example.com"})),
        sample_node(
            "i1",
            "logic.if",
            json!({"operator": "equals", "right": "200"}),
        ),
        sample_node(
            "w1",
            "file.write",
            json!({"path": "ok.txt", "content": "yes"}),
        ),
    ];
    doc.connections = vec![
        conn("c1", "t1", "trigger", "h1", "in"),
        conn("c2", "h1", "status", "i1", "value"),
        conn("c3", "i1", "true_out", "w1", "in"),
    ];

    let plan = build_execution_plan(&doc).expect("valid plan");
    assert_eq!(plan.entry_nodes, vec!["t1".to_string()]);
    assert_eq!(plan.ordered_nodes, vec!["t1", "h1", "i1", "w1"]);
    assert_eq!(plan.outgoing_edges["i1"][0].from_port, "true_out");
}

#[test]
fn transforms_render_templates_json_regex_sha256_and_redact_secrets() {
    let ctx = json!({
        "http1": {"body": {"items": [{"title": "MFlow Ready"}]}, "status": 200},
        "vars": {"api_key": "tok_live_98765", "mode": "prod"}
    });

    let rendered = eval_transform(TransformRequest::TemplateRender {
        template: "Status {{http1.status}} on {{vars.mode}}: {{http1.body.items.0.title}}".into(),
        context: ctx.clone(),
    })
    .expect("template render");
    assert_eq!(
        rendered.as_str().unwrap(),
        "Status 200 on prod: MFlow Ready"
    );

    let extracted = eval_transform(TransformRequest::JsonExtract {
        value: ctx["http1"]["body"].clone(),
        path: "items.0.title".into(),
    })
    .expect("json extract");
    assert_eq!(extracted.as_str().unwrap(), "MFlow Ready");

    let matched = eval_transform(TransformRequest::RegexMatch {
        input: "Order #4412 confirmed".into(),
        pattern: "#([0-9]+)".into(),
        replacement: None,
    })
    .expect("regex match");
    assert_eq!(matched["matched"], json!(true));
    assert_eq!(matched["captures"][1], json!("4412"));

    let digest = eval_transform(TransformRequest::Sha256 {
        input: "mflow".into(),
    })
    .expect("sha256");
    assert_eq!(
        digest.as_str().unwrap().len(),
        64,
        "SHA-256 hex digest must be 64 chars"
    );

    let redacted = eval_transform(TransformRequest::RedactSecrets {
        payload: json!({
            "message": "Using tok_live_98765 for Authorization",
            "headers": {
                "Authorization": "Bearer secret-jwt-token",
                "X-API-Key": "abc123",
                "Accept": "application/json"
            }
        }),
        secret_values: vec!["tok_live_98765".into()],
    })
    .expect("redact");
    let serialized = serde_json::to_string(&redacted).unwrap();
    assert!(!serialized.contains("tok_live_98765"));
    assert!(!serialized.contains("secret-jwt-token"));
    assert!(!serialized.contains("abc123"));
    assert!(serialized.contains("[REDACTED]"));
    assert!(serialized.contains("application/json"));

    let mut export_doc = WorkflowDocument::new("Secret Export");
    let mut vars = BTreeMap::new();
    vars.insert(
        "token".to_string(),
        WorkflowVariable {
            value: json!("do-not-leak"),
            secret: true,
            description: "API Key".into(),
        },
    );
    export_doc.variables = vars;
    export_doc.settings = ExecutionSettings::default();
    export_doc.layout = CanvasLayout::default();

    let stripped = eval_transform(TransformRequest::StripExportSecrets {
        workflow: serde_json::to_value(&export_doc).unwrap(),
    })
    .expect("strip export secrets");
    assert_eq!(stripped["variables"]["token"]["value"], json!(""));
    assert_eq!(stripped["variables"]["token"]["secret"], json!(true));

    // Bearer redaction preserves trailing text and only masks the token itself
    let bearer_line = eval_transform(TransformRequest::RedactSecrets {
        payload: json!({"msg": "Authorization: Bearer my-secret-jwt trailing-ok"}),
        secret_values: vec![],
    })
    .expect("bearer redact");
    assert_eq!(
        bearer_line["msg"],
        json!("Authorization: Bearer [REDACTED] trailing-ok")
    );

    // StripExportSecrets scrubs http.request sensitive headers and webhook secret_token
    let mut http_sec_doc = WorkflowDocument::new("Header Secret Export");
    http_sec_doc.nodes = vec![
        sample_node("t1", "trigger.manual", json!({})),
        sample_node(
            "h1",
            "http.request",
            json!({"url": "https://api.example.com", "headers": "{\"Authorization\":\"Bearer secret-1\",\"Accept\":\"application/json\"}"}),
        ),
        sample_node(
            "w1",
            "notify.webhook",
            json!({"url": "https://discord.com/api/webhooks/1/2", "secret_token": "hook-secret"}),
        ),
    ];
    let stripped_http = eval_transform(TransformRequest::StripExportSecrets {
        workflow: serde_json::to_value(&http_sec_doc).unwrap(),
    })
    .expect("strip http headers");
    let h_hdrs = stripped_http["nodes"][1]["params"]["headers"]
        .as_str()
        .unwrap();
    assert!(!h_hdrs.contains("secret-1"));
    assert!(h_hdrs.contains("application/json"));
    assert_eq!(
        stripped_http["nodes"][2]["params"]["secret_token"],
        json!("")
    );
}

#[test]
fn starter_templates_validate_cleanly() {
    let templates = default_templates();
    assert_eq!(templates.len(), 7);
    assert!(templates.iter().any(|t| t.id == "tpl-telegram-bot"));
    for tpl in templates {
        let report = validate_workflow(&tpl);
        assert!(
            report.ok,
            "template {} failed validation: {:?}",
            tpl.name, report.errors
        );
    }
}

#[test]
fn telegram_missing_secrets_export_scrub_and_bot_url_redaction() {
    let mut vars = BTreeMap::new();
    vars.insert(
        "telegram_bot_token".to_string(),
        WorkflowVariable {
            value: json!(""),
            secret: true,
            description: "Telegram bot token from @BotFather".to_string(),
        },
    );
    let mut doc: WorkflowDocument = serde_json::from_value(json!({
        "schema_version": FLOW_SCHEMA_VERSION,
        "id": "wf-tg-test",
        "name": "Telegram Secret Test",
        "nodes": [
            sample_node(
                "n1",
                "trigger.telegram_message",
                json!({
                    "bot_token": "{{vars.telegram_bot_token}}",
                    "command_filter": "/status"
                }),
            ),
            sample_node(
                "n2",
                "telegram.send_message",
                json!({
                    "bot_token": "{{vars.telegram_bot_token}}",
                    "chat_id": "{{n1.chat_id}}",
                    "text": "ok"
                }),
            )
        ],
        "connections": [
            conn("c1", "n1", "trigger", "n2", "in")
        ]
    }))
    .expect("deserialize telegram test workflow");
    doc.variables = vars;
    doc.settings.allow_background_execution = true;

    let missing_initial = missing_required_secrets(&doc, &[]);
    assert_eq!(missing_initial.len(), 1);
    assert_eq!(missing_initial[0].var_name, "telegram_bot_token");
    assert!(missing_initial[0].is_telegram_token);
    assert_eq!(missing_initial[0].node_ids, vec!["n1", "n2"]);

    let cleared = missing_required_secrets(&doc, &["telegram_bot_token".to_string()]);
    assert!(cleared.is_empty());

    // Roundtrip settings field allow_background_execution cleanly.
    let doc_json = serde_json::to_string(&doc).expect("serialize doc");
    let decoded: WorkflowDocument = serde_json::from_str(&doc_json).expect("deserialize doc");
    assert!(decoded.settings.allow_background_execution);

    // StripExportSecrets preserves {{vars.*}} placeholders while erasing raw literal bot_token values.
    let mut raw_doc = doc.clone();
    raw_doc.nodes.push(sample_node(
        "n3",
        "telegram.send_document",
        json!({
            "bot_token": "111:SECRET",
            "chat_id": "99",
            "file_path": "out.txt"
        }),
    ));
    let stripped = eval_transform(TransformRequest::StripExportSecrets {
        workflow: serde_json::to_value(&raw_doc).unwrap(),
    })
    .expect("strip export");
    assert_eq!(
        stripped["nodes"][0]["params"]["bot_token"],
        json!("{{vars.telegram_bot_token}}")
    );
    assert_eq!(stripped["nodes"][2]["params"]["bot_token"], json!(""));

    // RedactSecrets masks bot<TOKEN> in URLs even if secret_values is empty.
    let redacted = eval_transform(TransformRequest::RedactSecrets {
        payload: json!({
            "error": "GET https://api.telegram.org/bot111222:AAbbCCdd/getUpdates /bot/bot1:S3cr /bot HTTP 401"
        }),
        secret_values: vec![],
    })
    .expect("redact");
    let err_str = redacted["error"].as_str().unwrap();
    assert!(!err_str.contains("111222:AAbbCCdd"));
    assert!(!err_str.contains("1:S3cr"));
    assert!(err_str.contains("bot[REDACTED]"));
}
