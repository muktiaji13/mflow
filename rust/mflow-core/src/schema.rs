use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeMap;

/// Current `.flow` JSON schema version shared with BANYUX Flow.
pub const FLOW_SCHEMA_VERSION: u32 = 1;

/// Workflow-level variable or secret reference.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct WorkflowVariable {
    pub value: Value,
    pub secret: bool,
    pub description: String,
}

/// Runtime execution limits persisted inside `.flow` documents.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct ExecutionSettings {
    pub max_loop_iterations: usize,
    pub per_node_timeout_secs: u64,
    pub https_only: bool,
    pub max_download_bytes: u64,
    pub allow_background_execution: bool,
}

impl Default for ExecutionSettings {
    fn default() -> Self {
        Self {
            max_loop_iterations: 1000,
            per_node_timeout_secs: 30,
            https_only: false,
            max_download_bytes: 16 * 1024 * 1024,
            allow_background_execution: false,
        }
    }
}

/// 2D node coordinate on the visual editor canvas.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct NodePosition {
    pub x: f64,
    pub y: f64,
}

/// Optional visual node group bounding box.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct CanvasGroup {
    pub id: String,
    #[serde(alias = "title", alias = "name")]
    pub label: String,
    #[serde(alias = "color_hex")]
    pub color: String,
    #[serde(alias = "w")]
    pub width: f64,
    #[serde(alias = "h")]
    pub height: f64,
    pub x: f64,
    pub y: f64,
    pub node_ids: Vec<String>,
}

/// Persisted visual canvas layout metadata.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct CanvasLayout {
    pub positions: BTreeMap<String, NodePosition>,
    pub groups: Vec<CanvasGroup>,
    pub snap_to_grid: bool,
    pub grid_size: f64,
    pub zoom: f64,
    pub pan_x: f64,
    pub pan_y: f64,
}

impl Default for CanvasLayout {
    fn default() -> Self {
        Self {
            positions: BTreeMap::new(),
            groups: Vec::new(),
            snap_to_grid: true,
            grid_size: 20.0,
            zoom: 1.0,
            pan_x: 0.0,
            pan_y: 0.0,
        }
    }
}

/// Individual configured node instance within a workflow graph.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct NodeInstance {
    pub id: String,
    pub type_id: String,
    pub name: String,
    pub params: BTreeMap<String, Value>,
    pub continue_on_error: bool,
    pub timeout_secs: Option<u64>,
    pub retry_count: u32,
    pub notes: String,
}

/// Directed edge connecting an output port to a target input port.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(default)]
pub struct Connection {
    pub id: String,
    pub from_node: String,
    pub from_port: String,
    pub to_node: String,
    pub to_port: String,
}

/// Versioned `.flow` document root structure compatible with `banyux-flow`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct WorkflowDocument {
    pub schema_version: u32,
    pub id: String,
    pub name: String,
    pub workflow_version: String,
    pub description: String,
    pub category_group: String,
    pub enabled: bool,
    pub nodes: Vec<NodeInstance>,
    pub connections: Vec<Connection>,
    pub variables: BTreeMap<String, WorkflowVariable>,
    pub settings: ExecutionSettings,
    pub layout: CanvasLayout,
}

impl Default for WorkflowDocument {
    fn default() -> Self {
        Self {
            schema_version: FLOW_SCHEMA_VERSION,
            id: "flow-new".to_string(),
            name: "Untitled Flow".to_string(),
            workflow_version: "0.1.0".to_string(),
            description: String::new(),
            category_group: "General".to_string(),
            enabled: true,
            nodes: Vec::new(),
            connections: Vec::new(),
            variables: BTreeMap::new(),
            settings: ExecutionSettings::default(),
            layout: CanvasLayout::default(),
        }
    }
}

impl WorkflowDocument {
    /// Creates a blank v1 workflow document with the provided display name.
    pub fn new(name: impl Into<String>) -> Self {
        let name = name.into();
        let slug: String = name
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() {
                    c.to_ascii_lowercase()
                } else {
                    '-'
                }
            })
            .collect();
        Self {
            id: format!("flow-{}", slug.trim_matches('-')),
            name,
            ..Self::default()
        }
    }
}
