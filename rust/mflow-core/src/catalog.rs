use crate::types::{FlowValueType, NodeCategory, NodeSpec, ParamKind, ParamSpec, PortDef};
use serde_json::json;
use std::sync::OnceLock;

static CATALOG: OnceLock<Vec<NodeSpec>> = OnceLock::new();

fn param_text(key: &str, label: &str, default_val: &str, required: bool, hint: &str) -> ParamSpec {
    ParamSpec {
        key: key.to_string(),
        label: label.to_string(),
        kind: ParamKind::Text,
        default_value: json!(default_val),
        required,
        options: Vec::new(),
        hint: hint.to_string(),
    }
}

fn param_secret(key: &str, label: &str, required: bool, hint: &str) -> ParamSpec {
    param_secret_with_default(key, label, "", required, hint)
}

fn param_secret_with_default(
    key: &str,
    label: &str,
    default_val: &str,
    required: bool,
    hint: &str,
) -> ParamSpec {
    ParamSpec {
        key: key.to_string(),
        label: label.to_string(),
        kind: ParamKind::Secret,
        default_value: json!(default_val),
        required,
        options: Vec::new(),
        hint: hint.to_string(),
    }
}

fn param_multiline(
    key: &str,
    label: &str,
    default_val: &str,
    required: bool,
    hint: &str,
) -> ParamSpec {
    ParamSpec {
        key: key.to_string(),
        label: label.to_string(),
        kind: ParamKind::Multiline,
        default_value: json!(default_val),
        required,
        options: Vec::new(),
        hint: hint.to_string(),
    }
}

fn param_number(key: &str, label: &str, default_val: i64, required: bool, hint: &str) -> ParamSpec {
    ParamSpec {
        key: key.to_string(),
        label: label.to_string(),
        kind: ParamKind::Number,
        default_value: json!(default_val),
        required,
        options: Vec::new(),
        hint: hint.to_string(),
    }
}

fn param_bool(key: &str, label: &str, default_val: bool, hint: &str) -> ParamSpec {
    ParamSpec {
        key: key.to_string(),
        label: label.to_string(),
        kind: ParamKind::Boolean,
        default_value: json!(default_val),
        required: false,
        options: Vec::new(),
        hint: hint.to_string(),
    }
}

fn param_select(
    key: &str,
    label: &str,
    default_val: &str,
    options: &[&str],
    hint: &str,
) -> ParamSpec {
    ParamSpec {
        key: key.to_string(),
        label: label.to_string(),
        kind: ParamKind::Select,
        default_value: json!(default_val),
        required: true,
        options: options.iter().map(|s| (*s).to_string()).collect(),
        hint: hint.to_string(),
    }
}

fn spec(
    type_id: &str,
    display_name: &str,
    description: &str,
    category: NodeCategory,
    inputs: Vec<PortDef>,
    outputs: Vec<PortDef>,
    params: Vec<ParamSpec>,
) -> NodeSpec {
    NodeSpec {
        type_id: type_id.to_string(),
        display_name: display_name.to_string(),
        description: description.to_string(),
        category,
        inputs,
        outputs,
        params,
    }
}

/// Returns the cached v1 MFlow node specification catalog.
pub fn build_catalog() -> &'static [NodeSpec] {
    CATALOG.get_or_init(|| {
        vec![
            // Triggers
            spec(
                "trigger.manual",
                "Manual Run",
                "Starts the workflow manually with an optional payload.",
                NodeCategory::Triggers,
                vec![],
                vec![
                    PortDef::new("trigger", "Trigger", FlowValueType::Any, false),
                    PortDef::new("payload", "Payload", FlowValueType::String, false),
                ],
                vec![param_multiline("payload", "Initial Payload", "", false, "Text or JSON")],
            ),
            spec(
                "trigger.schedule",
                "Schedule (WorkManager)",
                "Runs periodically in the background via Android WorkManager (>= 15 min).",
                NodeCategory::Triggers,
                vec![],
                vec![PortDef::new("trigger", "Trigger", FlowValueType::Any, false)],
                vec![
                    param_select("mode", "Schedule Mode", "interval", &["interval", "once"], "Periodic or one-shot"),
                    param_number("interval_secs", "Interval (seconds)", 900, true, "Minimum 900s (15 min) on Android"),
                    param_text("daily_hhmm", "Target Time (HH:MM)", "", false, "Optional local time"),
                ],
            ),
            spec(
                "trigger.share_in",
                "Android Share Input",
                "Triggers when text or a URL is shared into MFlow from another app.",
                NodeCategory::Triggers,
                vec![],
                vec![
                    PortDef::new("trigger", "Trigger", FlowValueType::Any, false),
                    PortDef::new("shared_text", "Shared Text", FlowValueType::String, false),
                ],
                vec![param_text("fallback_text", "Test Input Text", "", false, "Used during manual editor tests")],
            ),
            spec(
                "trigger.telegram_message",
                "Telegram Bot Message",
                "Listens for incoming Telegram bot chat messages via lightweight getUpdates long-polling.",
                NodeCategory::Triggers,
                vec![],
                vec![
                    PortDef::new("trigger", "Trigger", FlowValueType::Any, false),
                    PortDef::new("text", "Message Text", FlowValueType::String, false),
                    PortDef::new("command", "Command", FlowValueType::String, false),
                    PortDef::new("args", "Command Args", FlowValueType::String, false),
                    PortDef::new("chat_id", "Chat ID", FlowValueType::String, false),
                    PortDef::new("user_id", "User ID", FlowValueType::String, false),
                    PortDef::new("username", "Username", FlowValueType::String, false),
                    PortDef::new("first_name", "First Name", FlowValueType::String, false),
                    PortDef::new("message_id", "Message ID", FlowValueType::Number, false),
                    PortDef::new("message", "Message Object", FlowValueType::Object, false),
                ],
                vec![
                    param_secret_with_default(
                        "bot_token",
                        "Bot Token",
                        "{{vars.telegram_bot_token}}",
                        true,
                        "Telegram bot token from @BotFather or {{vars.telegram_bot_token}}",
                    ),
                    param_text(
                        "command_filter",
                        "Command Filter",
                        "",
                        false,
                        "Optional comma-separated commands/prefixes (e.g. /start,/status). Empty accepts all text chats.",
                    ),
                    param_text(
                        "allowed_chat_ids",
                        "Allowed Chat IDs",
                        "",
                        false,
                        "Optional comma-separated chat ID allowlist. Empty accepts any chat.",
                    ),
                    param_text(
                        "sample_text",
                        "Sample Text (Manual Run)",
                        "/status",
                        false,
                        "Fallback text when manually clicking Run in the editor.",
                    ),
                    param_text(
                        "sample_chat_id",
                        "Sample Chat ID (Manual Run)",
                        "",
                        false,
                        "Optional fallback chat ID when manually testing sends in the editor.",
                    ),
                ],
            ),
            // Files (SAF workspace)
            spec(
                "file.list_dir",
                "List Workspace Files",
                "Lists files and subfolders in the selected SAF workspace folder.",
                NodeCategory::Files,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![
                    PortDef::new("entries", "Entries", FlowValueType::Array, false),
                    PortDef::new("count", "Count", FlowValueType::Number, false),
                ],
                vec![param_text("path", "Subfolder Path", "", false, "Leave empty for workspace root")],
            ),
            spec(
                "file.read",
                "Read Workspace File",
                "Reads UTF-8 text from a file inside the workspace folder (<= 4 MiB).",
                NodeCategory::Files,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("content", "Content", FlowValueType::String, false)],
                vec![param_text("path", "Relative File Path", "notes.txt", true, "e.g. reports/log.txt")],
            ),
            spec(
                "file.write",
                "Write Workspace File",
                "Writes or appends UTF-8 text safely inside the workspace folder.",
                NodeCategory::Files,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("path", "Written Path", FlowValueType::FileRef, false)],
                vec![
                    param_text("path", "Relative File Path", "output.txt", true, "e.g. output/result.txt"),
                    param_multiline("content", "Content Template", "{{prev.output}}", true, "Supports {{node.field}}"),
                    param_bool("append", "Append if Exists", false, "False truncates and overwrites cleanly"),
                ],
            ),
            spec(
                "file.copy",
                "Copy Workspace File",
                "Copies a file to another relative path inside the workspace.",
                NodeCategory::Files,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("path", "Destination Path", FlowValueType::FileRef, false)],
                vec![
                    param_text("source", "Source Path", "", true, "Relative path"),
                    param_text("destination", "Destination Path", "", true, "Relative path"),
                ],
            ),
            spec(
                "file.delete",
                "Delete Workspace File",
                "Deletes a single file inside the workspace (never directories).",
                NodeCategory::Files,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("deleted", "Deleted", FlowValueType::Boolean, false)],
                vec![
                    param_text("path", "Relative File Path", "", true, "Single file inside workspace"),
                    param_bool("confirm_delete", "Confirm File Delete", false, "Must be enabled to delete"),
                ],
            ),
            spec(
                "file.hash",
                "SHA-256 File Hash",
                "Computes SHA-256 checksum of a workspace file via Rust.",
                NodeCategory::Files,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("sha256", "SHA-256", FlowValueType::String, false)],
                vec![param_text("path", "Relative File Path", "", true, "Relative path inside workspace")],
            ),
            // HTTP / API
            spec(
                "http.request",
                "HTTP Request",
                "Calls a REST API endpoint asynchronously using OkHttp.",
                NodeCategory::Http,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![
                    PortDef::new("body", "Response Body", FlowValueType::String, false),
                    PortDef::new("status", "Status Code", FlowValueType::Number, false),
                    PortDef::new("json", "Parsed JSON", FlowValueType::Any, false),
                ],
                vec![
                    param_select("method", "Method", "GET", &["GET", "POST", "PUT", "PATCH", "DELETE"], "HTTP verb"),
                    param_text("url", "URL", "https://httpbin.org/get", true, "Supports {{node.field}} templates"),
                    param_multiline("headers", "Headers (JSON)", "{}", false, "{\"Authorization\": \"Bearer {{vars.token}}\"}"),
                    param_multiline("body", "Request Body", "", false, "JSON or plain text"),
                    param_number("timeout_secs", "Timeout (seconds)", 20, false, "Network request timeout"),
                ],
            ),
            spec(
                "http.download",
                "HTTP Download to File",
                "Streams an HTTP response directly into a workspace file safely.",
                NodeCategory::Http,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![
                    PortDef::new("path", "Saved File", FlowValueType::FileRef, false),
                    PortDef::new("bytes", "Bytes Written", FlowValueType::Number, false),
                ],
                vec![
                    param_text("url", "Download URL", "", true, "https://..."),
                    param_text("path", "Destination Filename", "download.bin", true, "Sanitized relative path"),
                ],
            ),
            spec(
                "notify.webhook",
                "Webhook Alert (Discord/Slack/Telegram)",
                "Posts formatted JSON alerts to Discord, Slack, Telegram, ntfy, or custom HTTPS webhooks.",
                NodeCategory::Http,
                vec![PortDef::new("in", "Message / Payload", FlowValueType::Any, false)],
                vec![
                    PortDef::new("status", "HTTP Status", FlowValueType::Number, false),
                    PortDef::new("body", "Response Body", FlowValueType::String, false),
                ],
                vec![
                    param_select("preset", "Webhook Service", "discord", &["custom", "discord", "slack", "telegram", "ntfy"], "Payload format"),
                    param_text("url", "Webhook URL", "https://discord.com/api/webhooks/YOUR_ID/YOUR_TOKEN", true, "HTTP/HTTPS endpoint"),
                    param_secret("secret_token", "Bearer Token (Redacted)", false, "Optional Bearer token"),
                    param_multiline("message", "Message Template", "MFlow notification: {{prev.output}}", false, "Supports {{node.field}}"),
                    param_multiline("extra_json", "Extra JSON Fields", "{}", false, "Optional extra JSON fields (e.g. chat_id for Telegram)"),
                ],
            ),
            // Logic
            spec(
                "logic.if",
                "If Condition",
                "Routes execution to true_out or false_out based on comparison.",
                NodeCategory::Logic,
                vec![
                    PortDef::new("value", "Value", FlowValueType::Any, false),
                    PortDef::new("compare_to", "Compare To", FlowValueType::Any, false),
                ],
                vec![
                    PortDef::new("true_out", "True", FlowValueType::Any, false),
                    PortDef::new("false_out", "False", FlowValueType::Any, false),
                ],
                vec![
                    param_text("left", "Left Expression", "{{prev.status}}", false, "Template or literal"),
                    param_select("operator", "Operator", "equals", &["equals", "not_equals", "contains", "starts_with", "gt", "lt", "is_empty", "not_empty", "regex"], "Comparison operator"),
                    param_text("right", "Right Value", "200", false, "Target comparison value"),
                ],
            ),
            spec(
                "logic.switch",
                "Switch Branch",
                "Matches a value against case_1 or case_2 or falls back to default.",
                NodeCategory::Logic,
                vec![PortDef::new("value", "Value", FlowValueType::Any, false)],
                vec![
                    PortDef::new("case_1", "Case 1", FlowValueType::Any, false),
                    PortDef::new("case_2", "Case 2", FlowValueType::Any, false),
                    PortDef::new("default", "Default", FlowValueType::Any, false),
                ],
                vec![
                    param_text("expression", "Value Template", "{{prev.output}}", false, "Evaluated string"),
                    param_text("case_1_value", "Case 1 Match", "", false, "Value matching case_1"),
                    param_text("case_2_value", "Case 2 Match", "", false, "Value matching case_2"),
                ],
            ),
            spec(
                "logic.delay",
                "Delay",
                "Pauses branch execution asynchronously without blocking the UI.",
                NodeCategory::Logic,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("out", "Continue", FlowValueType::Any, false)],
                vec![param_number("delay_ms", "Delay (ms)", 1000, true, "0 to 60000 ms")],
            ),
            spec(
                "logic.for_each",
                "For Each Item",
                "Iterates over an array up to max_loop_iterations and outputs count.",
                NodeCategory::Logic,
                vec![PortDef::new("items", "Items Array", FlowValueType::Any, false)],
                vec![
                    PortDef::new("item", "Current Item", FlowValueType::Any, false),
                    PortDef::new("done", "Completed", FlowValueType::Any, false),
                ],
                vec![param_text("items_expr", "Items Expression", "{{prev.json}}", false, "JSON array expression")],
            ),
            spec(
                "logic.stop",
                "Stop Branch",
                "Stops the current branch cleanly with an optional message.",
                NodeCategory::Logic,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![],
                vec![param_text("reason", "Reason", "Workflow finished", false, "Logged reason")],
            ),
            // Data
            spec(
                "data.variable",
                "Define Variable",
                "Emits a typed workflow variable value.",
                NodeCategory::Data,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("value", "Value", FlowValueType::Any, false)],
                vec![
                    param_text("name", "Variable Name", "item", true, "Identifier"),
                    param_text("default_value", "Value", "", false, "Default value"),
                ],
            ),
            spec(
                "data.set_var",
                "Set Variable",
                "Stores a runtime variable (can be flagged secret for masking).",
                NodeCategory::Data,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("value", "Value", FlowValueType::Any, false)],
                vec![
                    param_text("name", "Variable Name", "result", true, "Key in {{vars.name}}"),
                    param_text("value", "Value Template", "{{prev.output}}", false, "Supports {{node.field}}"),
                    param_bool("secret", "Secret Value (Redact Logs)", false, "Masks value in logs & exports"),
                ],
            ),
            spec(
                "data.get_var",
                "Get Variable",
                "Reads a workflow variable from execution context.",
                NodeCategory::Data,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("value", "Value", FlowValueType::Any, false)],
                vec![param_text("name", "Variable Name", "result", true, "Key in {{vars.name}}")],
            ),
            spec(
                "data.json_parse",
                "JSON Parse",
                "Parses a JSON text string into a structured object or array.",
                NodeCategory::Data,
                vec![PortDef::new("text", "JSON Text", FlowValueType::String, false)],
                vec![PortDef::new("json", "JSON Value", FlowValueType::Any, false)],
                vec![param_multiline("input", "JSON Input", "{{prev.body}}", false, "Template or JSON string")],
            ),
            spec(
                "data.object_op",
                "Object / JSON Extract",
                "Extracts a nested dot-path field (e.g. data.items.0.title) from JSON.",
                NodeCategory::Data,
                vec![PortDef::new("object", "JSON Object", FlowValueType::Any, false)],
                vec![PortDef::new("value", "Extracted Value", FlowValueType::Any, false)],
                vec![
                    param_text("source", "JSON Source", "{{prev.json}}", false, "Template referencing JSON object"),
                    param_text("path", "Dot Path", "url", true, "e.g. items.0.title"),
                ],
            ),
            spec(
                "data.text_transform",
                "Text Transform",
                "Interpolates templates or converts text case / trims whitespace.",
                NodeCategory::Data,
                vec![PortDef::new("in", "Text Input", FlowValueType::Any, false)],
                vec![PortDef::new("out", "Transformed Text", FlowValueType::String, false)],
                vec![
                    param_select("op", "Operation", "template", &["template", "trim", "upper", "lower"], "Text transformation"),
                    param_multiline("template", "Template / Input", "{{prev.output}}", false, "Supports {{node.field}}"),
                ],
            ),
            spec(
                "data.regex",
                "Regex Match / Replace",
                "Applies a Rust regular expression to match, capture, or replace text.",
                NodeCategory::Data,
                vec![PortDef::new("in", "Text Input", FlowValueType::String, false)],
                vec![
                    PortDef::new("out", "Output", FlowValueType::String, false),
                    PortDef::new("matched", "Matched", FlowValueType::Boolean, false),
                ],
                vec![
                    param_text("input", "Input Text", "{{prev.output}}", false, "Template or literal"),
                    param_text("pattern", "Regex Pattern", "([0-9]+)", true, "Rust regex syntax"),
                    param_text("replacement", "Replacement (optional)", "", false, "Leave empty for capture mode"),
                ],
            ),
            // Android
            spec(
                "android.notification",
                "Local Notification",
                "Displays an Android notification (checks POST_NOTIFICATIONS runtime permission).",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("sent", "Sent", FlowValueType::Boolean, false)],
                vec![
                    param_text("title", "Title", "MFlow Update", true, "Notification title"),
                    param_multiline("body", "Message", "{{prev.output}}", true, "Supports {{node.field}}"),
                ],
            ),
            spec(
                "android.toast",
                "Toast Message",
                "Shows a short status toast when MFlow is active in foreground.",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("out", "Message", FlowValueType::String, false)],
                vec![param_text("message", "Message", "{{prev.output}}", true, "Short status text")],
            ),
            spec(
                "android.clipboard_write",
                "Copy to Clipboard",
                "Writes text to the Android system clipboard.",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("copied", "Copied", FlowValueType::Boolean, false)],
                vec![param_multiline("text", "Text to Copy", "{{prev.output}}", true, "Supports {{node.field}}")],
            ),
            spec(
                "android.clipboard_read",
                "Read Clipboard",
                "Reads current plain text from the Android system clipboard.",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("text", "Clipboard Text", FlowValueType::String, false)],
                vec![],
            ),
            spec(
                "android.open_url",
                "Open URL",
                "Opens a validated https:// or http:// link in the default browser.",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("opened", "Opened", FlowValueType::Boolean, false)],
                vec![param_text("url", "URL", "https://example.com", true, "Only http:// and https:// allowed")],
            ),
            spec(
                "android.share_text",
                "Share Text Sheet",
                "Opens the Android Share Sheet with generated output text.",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![PortDef::new("shared", "Shared", FlowValueType::Boolean, false)],
                vec![param_multiline("text", "Share Text", "{{prev.output}}", true, "Text to share")],
            ),
            spec(
                "android.device_info",
                "Device Telemetry",
                "Reads battery percentage, charging state, network type, and device model.",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![
                    PortDef::new("info", "Info JSON", FlowValueType::Object, false),
                    PortDef::new("battery_pct", "Battery %", FlowValueType::Number, false),
                ],
                vec![],
            ),
            spec(
                "android.send_intent",
                "Send App Intent / Deep Link",
                "Launches another Android app, deep link, or share intent cleanly with scheme guards.",
                NodeCategory::Android,
                vec![PortDef::new("in", "Input", FlowValueType::Any, false)],
                vec![
                    PortDef::new("launched", "Launched", FlowValueType::Boolean, false),
                    PortDef::new("uri", "Target URI", FlowValueType::String, false),
                ],
                vec![
                    param_select("action", "Intent Action", "VIEW", &["VIEW", "SEND", "CUSTOM"], "Android intent action"),
                    param_text("custom_action", "Custom Action (when CUSTOM)", "", false, "e.g. org.example.ACTION"),
                    param_text("target_uri", "Target URI / Deep Link", "https://example.com", false, "HTTPS, app:// deep link, mailto:, tel: (file/javascript blocked)"),
                    param_text("target_package", "Target Package (optional)", "", false, "Optional explicit app package ID"),
                    param_text("mime_type", "MIME Type", "text/plain", false, "Optional MIME type for SEND"),
                    param_multiline("extras_json", "Extras (JSON Object)", "{}", false, "Optional JSON extras map"),
                ],
            ),
            // Telegram Bot
            spec(
                "telegram.send_message",
                "Telegram Send Message",
                "Sends a text message or reply through the Telegram Bot API.",
                NodeCategory::Telegram,
                vec![
                    PortDef::new("in", "Trigger", FlowValueType::Any, false),
                    PortDef::new("chat_id", "Chat ID", FlowValueType::Any, false),
                    PortDef::new("text", "Text", FlowValueType::Any, false),
                ],
                vec![
                    PortDef::new("message_id", "Message ID", FlowValueType::Number, false),
                    PortDef::new("ok", "OK", FlowValueType::Boolean, false),
                    PortDef::new("response", "API Response", FlowValueType::Object, false),
                    PortDef::new("error", "Error", FlowValueType::Object, false),
                ],
                vec![
                    param_secret_with_default(
                        "bot_token",
                        "Bot Token",
                        "{{vars.telegram_bot_token}}",
                        true,
                        "Telegram bot token or {{vars.telegram_bot_token}}",
                    ),
                    param_text(
                        "chat_id",
                        "Chat ID",
                        "{{n1.chat_id}}",
                        false,
                        "Target Telegram chat_id or expression (falls back to connected chat_id port)",
                    ),
                    param_multiline(
                        "text",
                        "Message Text",
                        "{{n1.text}}",
                        false,
                        "Message body or template (falls back to connected text port)",
                    ),
                    param_text(
                        "reply_to_message_id",
                        "Reply To Message ID",
                        "",
                        false,
                        "Optional message_id to reply to",
                    ),
                    {
                        let mut p = param_select(
                            "parse_mode",
                            "Parse Mode",
                            "",
                            &["", "Markdown", "HTML"],
                            "Formatting mode (optional)",
                        );
                        p.required = false;
                        p
                    },
                ],
            ),
            spec(
                "telegram.send_document",
                "Telegram Send Document",
                "Uploads and sends a workspace file as a Telegram document.",
                NodeCategory::Telegram,
                vec![
                    PortDef::new("in", "Trigger", FlowValueType::Any, false),
                    PortDef::new("file", "File", FlowValueType::FileRef, false),
                ],
                vec![
                    PortDef::new("message_id", "Message ID", FlowValueType::Number, false),
                    PortDef::new("ok", "OK", FlowValueType::Boolean, false),
                    PortDef::new("response", "API Response", FlowValueType::Object, false),
                    PortDef::new("error", "Error", FlowValueType::Object, false),
                ],
                vec![
                    param_secret_with_default(
                        "bot_token",
                        "Bot Token",
                        "{{vars.telegram_bot_token}}",
                        true,
                        "Telegram bot token or {{vars.telegram_bot_token}}",
                    ),
                    param_text(
                        "chat_id",
                        "Chat ID",
                        "{{n1.chat_id}}",
                        false,
                        "Target Telegram chat_id or expression",
                    ),
                    param_text(
                        "file_path",
                        "File Path",
                        "",
                        false,
                        "Workspace file path to send (falls back to upstream file port)",
                    ),
                    param_text(
                        "caption",
                        "Caption",
                        "",
                        false,
                        "Optional file caption",
                    ),
                ],
            ),
        ]
    })
}

/// Finds a node specification by `type_id`.
pub fn find_node_spec(type_id: &str) -> Option<&'static NodeSpec> {
    let canonical = match type_id {
        "file.list" => "file.list_dir",
        "file.read_text" => "file.read",
        "file.write_text" => "file.write",
        "data.json_extract" => "data.object_op",
        "data.template" => "data.text_transform",
        other => other,
    };
    build_catalog().iter().find(|n| n.type_id == canonical)
}
