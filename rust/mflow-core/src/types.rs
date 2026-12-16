use serde::{Deserialize, Serialize};

/// Supported data types passed across workflow node ports.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum FlowValueType {
    #[default]
    Any,
    Trigger,
    String,
    Number,
    Boolean,
    Null,
    Array,
    Object,
    FileRef,
    BinaryRef,
}

impl FlowValueType {
    /// Returns whether an output port of type `self` may connect to `target`.
    pub fn can_connect_to(self, target: FlowValueType) -> bool {
        if self == FlowValueType::Any || target == FlowValueType::Any {
            return true;
        }
        if self == FlowValueType::Trigger && target == FlowValueType::Trigger {
            return true;
        }
        matches!(
            (self, target),
            (FlowValueType::String, FlowValueType::String)
                | (FlowValueType::Number, FlowValueType::Number)
                | (FlowValueType::Boolean, FlowValueType::Boolean)
                | (FlowValueType::Null, FlowValueType::Null)
                | (FlowValueType::Array, FlowValueType::Array)
                | (FlowValueType::Object, FlowValueType::Object)
                | (FlowValueType::FileRef, FlowValueType::FileRef)
                | (FlowValueType::FileRef, FlowValueType::String)
                | (FlowValueType::BinaryRef, FlowValueType::BinaryRef)
                | (FlowValueType::Number, FlowValueType::String)
                | (FlowValueType::Boolean, FlowValueType::String)
                | (FlowValueType::Object, FlowValueType::String)
                | (FlowValueType::Array, FlowValueType::String)
        )
    }
}

/// High-level palette category displayed in the MFlow node library.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum NodeCategory {
    Triggers,
    Files,
    Http,
    Logic,
    Data,
    Android,
    Telegram,
}

/// Input or output port descriptor on a node specification.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PortDef {
    pub id: String,
    pub label: String,
    pub value_type: FlowValueType,
    #[serde(default)]
    pub required: bool,
}

impl PortDef {
    pub fn new(id: &str, label: &str, value_type: FlowValueType, required: bool) -> Self {
        Self {
            id: id.to_string(),
            label: label.to_string(),
            value_type,
            required,
        }
    }
}

/// UI control hint for rendering node parameter editors cleanly.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ParamKind {
    Text,
    Multiline,
    Number,
    Boolean,
    Select,
    Secret,
}

/// Parameter descriptor inside a node specification.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ParamSpec {
    pub key: String,
    pub label: String,
    pub kind: ParamKind,
    #[serde(default)]
    pub default_value: serde_json::Value,
    #[serde(default)]
    pub required: bool,
    #[serde(default)]
    pub options: Vec<String>,
    #[serde(default)]
    pub hint: String,
}

/// Full metadata describing an MFlow v1 node type.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct NodeSpec {
    pub type_id: String,
    pub display_name: String,
    pub description: String,
    pub category: NodeCategory,
    pub inputs: Vec<PortDef>,
    pub outputs: Vec<PortDef>,
    pub params: Vec<ParamSpec>,
}
