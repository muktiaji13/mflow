pub mod catalog;
pub mod planner;
pub mod schema;
pub mod templates;
pub mod transform;
pub mod types;
pub mod validator;

use crate::catalog::build_catalog;
use crate::planner::build_execution_plan;
use crate::schema::WorkflowDocument;
use crate::templates::default_templates;
use crate::transform::{eval_transform, TransformRequest};
use crate::validator::{missing_required_secrets, validate_workflow};
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::json;
use std::panic::catch_unwind;

/// Serializes the full MFlow v1 node catalog as UTF-8 JSON.
pub fn catalog_json() -> String {
    serde_json::to_string(build_catalog()).unwrap_or_else(|_| "[]".to_string())
}

/// Serializes starter `.flow` templates as UTF-8 JSON.
pub fn default_templates_json() -> String {
    serde_json::to_string(&default_templates()).unwrap_or_else(|_| "[]".to_string())
}

/// Validates a `.flow` JSON string and returns a serialized ValidationReport.
pub fn validate_workflow_json(flow_json: &str) -> String {
    match serde_json::from_str::<WorkflowDocument>(flow_json) {
        Ok(doc) => serde_json::to_string(&validate_workflow(&doc)).unwrap_or_else(|e| {
            json!({
                "ok": false,
                "errors": [{"node_id": null, "message": e.to_string()}],
                "warnings": []
            })
            .to_string()
        }),
        Err(err) => json!({
            "ok": false,
            "errors": [{"node_id": null, "message": format!("Invalid .flow JSON: {err}")}],
            "warnings": []
        })
        .to_string(),
    }
}

/// Builds a topological execution plan JSON payload for a `.flow` document.
pub fn build_execution_plan_json(flow_json: &str) -> String {
    let result = serde_json::from_str::<WorkflowDocument>(flow_json)
        .map_err(|e| format!("Invalid .flow JSON: {e}"))
        .and_then(|doc| build_execution_plan(&doc));

    match result {
        Ok(plan) => json!({ "ok": true, "plan": plan }).to_string(),
        Err(err) => json!({ "ok": false, "error": err }).to_string(),
    }
}

/// Evaluates a JSON-encoded TransformRequest and wraps `{ ok, result | error }`.
pub fn eval_transform_json(op_json: &str) -> String {
    let result = serde_json::from_str::<TransformRequest>(op_json)
        .map_err(|e| format!("Invalid transform request: {e}"))
        .and_then(eval_transform);

    match result {
        Ok(val) => json!({ "ok": true, "result": val }).to_string(),
        Err(err) => json!({ "ok": false, "error": err }).to_string(),
    }
}

/// Identifies missing secret variables or unresolved required node secret parameters as a JSON array.
pub fn missing_secrets_json(flow_json: &str, stored_keys_json: &str) -> String {
    let stored: Vec<String> = serde_json::from_str(stored_keys_json).unwrap_or_default();
    match serde_json::from_str::<WorkflowDocument>(flow_json) {
        Ok(doc) => {
            serde_json::to_string(&missing_required_secrets(&doc, &stored))
                .unwrap_or_else(|_| "[]".to_string())
        }
        Err(_) => "[]".to_string(),
    }
}

fn read_jstring(env: &mut JNIEnv, input: &JString) -> Result<String, String> {
    env.get_string(input)
        .map(String::from)
        .map_err(|e| format!("Failed reading JNI UTF-8 string: {e}"))
}

fn return_jstring(env: JNIEnv, text: String) -> jstring {
    env.new_string(text)
        .map(JString::into_raw)
        .unwrap_or(std::ptr::null_mut())
}

fn run_safe_no_arg<F: FnOnce() -> String + std::panic::UnwindSafe>(env: JNIEnv, f: F) -> jstring {
    let out = catch_unwind(f).unwrap_or_else(|_| {
        json!({"ok": false, "error": "Unexpected panic inside mflow-core"}).to_string()
    });
    return_jstring(env, out)
}

fn run_safe_one_arg<F: FnOnce(&str) -> String + std::panic::UnwindSafe>(
    mut env: JNIEnv,
    input: JString,
    f: F,
) -> jstring {
    let arg = match read_jstring(&mut env, &input) {
        Ok(s) => s,
        Err(err) => return return_jstring(env, json!({"ok": false, "error": err}).to_string()),
    };
    let out = catch_unwind(move || f(&arg)).unwrap_or_else(|_| {
        json!({"ok": false, "error": "Unexpected panic inside mflow-core"}).to_string()
    });
    return_jstring(env, out)
}

fn run_safe_two_args<F: FnOnce(&str, &str) -> String + std::panic::UnwindSafe>(
    mut env: JNIEnv,
    first: JString,
    second: JString,
    f: F,
) -> jstring {
    let a = match read_jstring(&mut env, &first) {
        Ok(s) => s,
        Err(err) => return return_jstring(env, json!({"ok": false, "error": err}).to_string()),
    };
    let b = match read_jstring(&mut env, &second) {
        Ok(s) => s,
        Err(err) => return return_jstring(env, json!({"ok": false, "error": err}).to_string()),
    };
    let out = catch_unwind(move || f(&a, &b)).unwrap_or_else(|_| "[]".to_string());
    return_jstring(env, out)
}

#[no_mangle]
pub extern "system" fn Java_com_mukutist_mflow_nativebridge_MFlowCoreBridge_nativeCatalogJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    run_safe_no_arg(env, catalog_json)
}

#[no_mangle]
pub extern "system" fn Java_com_mukutist_mflow_nativebridge_MFlowCoreBridge_nativeDefaultTemplatesJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    run_safe_no_arg(env, default_templates_json)
}

#[no_mangle]
pub extern "system" fn Java_com_mukutist_mflow_nativebridge_MFlowCoreBridge_nativeValidateWorkflowJson(
    env: JNIEnv,
    _class: JClass,
    flow_json: JString,
) -> jstring {
    run_safe_one_arg(env, flow_json, validate_workflow_json)
}

#[no_mangle]
pub extern "system" fn Java_com_mukutist_mflow_nativebridge_MFlowCoreBridge_nativeBuildExecutionPlanJson(
    env: JNIEnv,
    _class: JClass,
    flow_json: JString,
) -> jstring {
    run_safe_one_arg(env, flow_json, build_execution_plan_json)
}

#[no_mangle]
pub extern "system" fn Java_com_mukutist_mflow_nativebridge_MFlowCoreBridge_nativeEvalTransformJson(
    env: JNIEnv,
    _class: JClass,
    op_json: JString,
) -> jstring {
    run_safe_one_arg(env, op_json, eval_transform_json)
}

#[no_mangle]
pub extern "system" fn Java_com_mukutist_mflow_nativebridge_MFlowCoreBridge_nativeMissingSecretsJson(
    env: JNIEnv,
    _class: JClass,
    flow_json: JString,
    stored_keys_json: JString,
) -> jstring {
    run_safe_two_args(env, flow_json, stored_keys_json, missing_secrets_json)
}
