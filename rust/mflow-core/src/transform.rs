use regex::Regex;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};

const SENSITIVE_KEY_TOKENS: &[&str] = &[
    "authorization",
    "x-api-key",
    "api-key",
    "api_key",
    "apikey",
    "cookie",
    "set-cookie",
    "password",
    "secret",
    "token",
    "private_key",
];

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum TransformRequest {
    TemplateRender {
        template: String,
        context: Value,
    },
    JsonParse {
        text: String,
    },
    JsonExtract {
        value: Value,
        path: String,
    },
    RegexMatch {
        input: String,
        pattern: String,
        replacement: Option<String>,
    },
    Sha256 {
        input: String,
    },
    Compare {
        left: Value,
        operator: String,
        right: Value,
    },
    RedactSecrets {
        payload: Value,
        #[serde(default)]
        secret_values: Vec<String>,
    },
    StripExportSecrets {
        workflow: Value,
    },
}

/// Evaluates pure deterministic JSON/text/crypto/redaction transforms.
pub fn eval_transform(req: TransformRequest) -> Result<Value, String> {
    match req {
        TransformRequest::TemplateRender { template, context } => {
            Ok(Value::String(render_template(&template, &context)))
        }
        TransformRequest::JsonParse { text } => {
            serde_json::from_str::<Value>(&text).map_err(|e| format!("Invalid JSON: {e}"))
        }
        TransformRequest::JsonExtract { value, path } => Ok(extract_dot_path(&value, &path)
            .cloned()
            .unwrap_or(Value::Null)),
        TransformRequest::RegexMatch {
            input,
            pattern,
            replacement,
        } => {
            if pattern.len() > 1024 {
                return Err("Regex pattern exceeds 1024 characters.".to_string());
            }
            let re = Regex::new(&pattern).map_err(|e| format!("Invalid regex: {e}"))?;
            if let Some(repl) = replacement {
                let replaced = re.replace_all(&input, repl.as_str()).into_owned();
                return Ok(json!({
                    "matched": re.is_match(&input),
                    "replaced": replaced,
                }));
            }
            if let Some(caps) = re.captures(&input) {
                let full = caps.get(0).map(|m| m.as_str()).unwrap_or("");
                let items: Vec<Value> = caps
                    .iter()
                    .map(|m| match m {
                        Some(seg) => Value::String(seg.as_str().to_string()),
                        None => Value::Null,
                    })
                    .collect();
                Ok(json!({
                    "matched": true,
                    "match_text": full,
                    "captures": items,
                }))
            } else {
                Ok(json!({
                    "matched": false,
                    "match_text": "",
                    "captures": [],
                }))
            }
        }
        TransformRequest::Sha256 { input } => {
            let mut hasher = Sha256::new();
            hasher.update(input.as_bytes());
            let hex: String = hasher
                .finalize()
                .iter()
                .map(|byte| format!("{byte:02x}"))
                .collect();
            Ok(Value::String(hex))
        }
        TransformRequest::Compare {
            left,
            operator,
            right,
        } => Ok(Value::Bool(eval_compare(&left, &operator, &right)?)),
        TransformRequest::RedactSecrets {
            mut payload,
            secret_values,
        } => {
            redact_value(&mut payload, &secret_values);
            Ok(payload)
        }
        TransformRequest::StripExportSecrets { mut workflow } => {
            strip_export_secrets(&mut workflow);
            Ok(workflow)
        }
    }
}

fn value_to_display(val: &Value) -> String {
    match val {
        Value::Null => String::new(),
        Value::String(s) => s.clone(),
        Value::Bool(b) => b.to_string(),
        Value::Number(n) => n.to_string(),
        other => serde_json::to_string(other).unwrap_or_default(),
    }
}

fn render_template(template: &str, context: &Value) -> String {
    let mut out = String::with_capacity(template.len());
    let mut rest = template;
    while let Some(start) = rest.find("{{") {
        out.push_str(&rest[..start]);
        let after_open = &rest[start + 2..];
        if let Some(end) = after_open.find("}}") {
            let expr = after_open[..end].trim();
            if let Some(found) = extract_dot_path(context, expr) {
                out.push_str(&value_to_display(found));
            }
            rest = &after_open[end + 2..];
        } else {
            out.push_str("{{");
            rest = after_open;
        }
    }
    out.push_str(rest);
    out
}

fn extract_dot_path<'a>(mut current: &'a Value, path: &str) -> Option<&'a Value> {
    let trimmed = path.trim();
    if trimmed.is_empty() {
        return Some(current);
    }
    for segment in trimmed.split('.') {
        match current {
            Value::Object(map) => {
                current = map.get(segment)?;
            }
            Value::Array(items) => {
                let idx: usize = segment.parse().ok()?;
                current = items.get(idx)?;
            }
            _ => return None,
        }
    }
    Some(current)
}

fn eval_compare(left: &Value, operator: &str, right: &Value) -> Result<bool, String> {
    let l_str = value_to_display(left);
    let r_str = value_to_display(right);
    match operator {
        "equals" => Ok(l_str == r_str),
        "not_equals" => Ok(l_str != r_str),
        "contains" => Ok(l_str.contains(&r_str)),
        "starts_with" => Ok(l_str.starts_with(&r_str)),
        "is_empty" => Ok(l_str.trim().is_empty()),
        "not_empty" => Ok(!l_str.trim().is_empty()),
        "gt" => {
            let ln: f64 = l_str.trim().parse().unwrap_or(0.0);
            let rn: f64 = r_str.trim().parse().unwrap_or(0.0);
            Ok(ln > rn)
        }
        "lt" => {
            let ln: f64 = l_str.trim().parse().unwrap_or(0.0);
            let rn: f64 = r_str.trim().parse().unwrap_or(0.0);
            Ok(ln < rn)
        }
        "regex" => {
            let re = Regex::new(&r_str).map_err(|e| format!("Invalid compare regex: {e}"))?;
            Ok(re.is_match(&l_str))
        }
        other => Err(format!("Unsupported compare operator: {other}")),
    }
}

fn is_sensitive_key(key: &str) -> bool {
    let lower = key.to_ascii_lowercase();
    SENSITIVE_KEY_TOKENS.iter().any(|tok| lower.contains(tok))
}

fn mask_telegram_bot_tokens(input: &str) -> String {
    let bytes = input.as_bytes();
    let lower = input.to_ascii_lowercase();
    let mut out = String::with_capacity(input.len());
    let mut cursor = 0usize;

    while let Some(rel_idx) = lower[cursor..].find("bot") {
        let bot_idx = cursor + rel_idx;
        let boundary_ok = bot_idx == 0
            || matches!(
                bytes[bot_idx - 1],
                b'/' | b' ' | b'\t' | b'\n' | b'\r' | b'"' | b'\'' | b'(' | b'='
            );
        let after_bot = bot_idx + 3;
        if boundary_ok && after_bot < bytes.len() && bytes[after_bot].is_ascii_digit() {
            let mut digit_end = after_bot;
            while digit_end < bytes.len() && bytes[digit_end].is_ascii_digit() {
                digit_end += 1;
            }
            if digit_end > after_bot
                && digit_end + 1 < bytes.len()
                && bytes[digit_end] == b':'
            {
                let mut tok_end = digit_end + 1;
                while tok_end < bytes.len()
                    && (bytes[tok_end].is_ascii_alphanumeric()
                        || matches!(bytes[tok_end], b'_' | b'-'))
                {
                    tok_end += 1;
                }
                if tok_end > digit_end + 1 {
                    out.push_str(&input[cursor..bot_idx]);
                    out.push_str("bot[REDACTED]");
                    cursor = tok_end;
                    continue;
                }
            }
        }
        out.push_str(&input[cursor..after_bot]);
        cursor = after_bot;
    }

    if cursor < input.len() {
        out.push_str(&input[cursor..]);
    }
    out
}

fn is_template_placeholder(value: &Value) -> bool {
    value.as_str().is_some_and(|raw| {
        let t = raw.trim();
        (t.starts_with("{{") && t.ends_with("}}")) || t.contains("{{vars.")
    })
}

fn redact_string(s: &mut String, secret_values: &[String]) {
    for secret in secret_values {
        if !secret.is_empty() && s.contains(secret.as_str()) {
            *s = s.replace(secret.as_str(), "[REDACTED]");
        }
    }
    *s = mask_telegram_bot_tokens(s);
    let mut search_from = 0usize;
    while let Some(rel_idx) = s[search_from..].to_ascii_lowercase().find("bearer ") {
        let token_start = search_from + rel_idx + 7;
        let token_len = s[token_start..]
            .find(|c: char| c.is_whitespace() || matches!(c, '"' | '\'' | ',' | '}' | ']'))
            .unwrap_or_else(|| s.len() - token_start);
        if token_len > 0 && &s[token_start..token_start + token_len] != "[REDACTED]" {
            s.replace_range(token_start..token_start + token_len, "[REDACTED]");
            search_from = token_start + "[REDACTED]".len();
        } else {
            search_from = token_start + token_len;
        }
    }
}

fn redact_value(value: &mut Value, secret_values: &[String]) {
    match value {
        Value::String(s) => redact_string(s, secret_values),
        Value::Array(items) => {
            for item in items {
                redact_value(item, secret_values);
            }
        }
        Value::Object(map) => {
            for (k, v) in map.iter_mut() {
                if is_sensitive_key(k) {
                    *v = Value::String("[REDACTED]".to_string());
                } else {
                    redact_value(v, secret_values);
                }
            }
        }
        _ => {}
    }
}

fn strip_export_secrets(workflow: &mut Value) {
    if let Some(vars) = workflow
        .get_mut("variables")
        .and_then(|v| v.as_object_mut())
    {
        for (_name, entry) in vars.iter_mut() {
            let is_secret = entry
                .get("secret")
                .and_then(|s| s.as_bool())
                .unwrap_or(false);
            if is_secret {
                if let Some(obj) = entry.as_object_mut() {
                    obj.insert("value".to_string(), Value::String(String::new()));
                }
            }
        }
    }
    if let Some(nodes) = workflow.get_mut("nodes").and_then(|v| v.as_array_mut()) {
        for node in nodes {
            let type_id = node
                .get("type_id")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            if type_id == "data.set_var" {
                let is_secret = node
                    .get("params")
                    .and_then(|p| p.get("secret"))
                    .and_then(|s| s.as_bool())
                    .unwrap_or(false);
                if is_secret {
                    if let Some(params) = node.get_mut("params").and_then(|p| p.as_object_mut()) {
                        params.insert("value".to_string(), Value::String(String::new()));
                    }
                }
            }
            if let Some(params) = node.get_mut("params").and_then(|p| p.as_object_mut()) {
                for (k, v) in params.iter_mut() {
                    if is_sensitive_key(k) && !is_template_placeholder(v) {
                        *v = Value::String(String::new());
                    }
                }
                if type_id == "http.request" {
                    if let Some(raw_headers) = params.get("headers").and_then(|h| h.as_str()) {
                        if let Ok(mut hdr_map) =
                            serde_json::from_str::<serde_json::Map<String, Value>>(raw_headers)
                        {
                            let mut changed = false;
                            for (hk, hv) in hdr_map.iter_mut() {
                                if is_sensitive_key(hk) {
                                    *hv = Value::String(String::new());
                                    changed = true;
                                }
                            }
                            if changed {
                                if let Ok(scrubbed) = serde_json::to_string(&hdr_map) {
                                    params.insert("headers".to_string(), Value::String(scrubbed));
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
