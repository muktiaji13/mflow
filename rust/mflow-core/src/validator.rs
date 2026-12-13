use crate::catalog::find_node_spec;
use crate::schema::{WorkflowDocument, FLOW_SCHEMA_VERSION};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet, VecDeque};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ValidationIssue {
    pub node_id: Option<String>,
    pub message: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ValidationReport {
    pub ok: bool,
    pub errors: Vec<ValidationIssue>,
    pub warnings: Vec<ValidationIssue>,
}

/// Validates schema version, node types, port links, parameters, schedule limits, and cycles.
pub fn validate_workflow(doc: &WorkflowDocument) -> ValidationReport {
    let mut errors = Vec::new();
    let mut warnings = Vec::new();

    if doc.schema_version == 0 || doc.schema_version > FLOW_SCHEMA_VERSION {
        errors.push(ValidationIssue {
            node_id: None,
            message: format!(
                "Unsupported schema_version {} (supported up to {}).",
                doc.schema_version, FLOW_SCHEMA_VERSION
            ),
        });
    }

    if doc.nodes.is_empty() {
        errors.push(ValidationIssue {
            node_id: None,
            message: "Workflow has no nodes.".to_string(),
        });
        return ValidationReport {
            ok: false,
            errors,
            warnings,
        };
    }

    let mut node_map = BTreeMap::new();
    let mut trigger_count = 0usize;

    for node in &doc.nodes {
        if node_map.insert(node.id.as_str(), node).is_some() {
            errors.push(ValidationIssue {
                node_id: Some(node.id.clone()),
                message: format!("Duplicate node id '{}'.", node.id),
            });
        }
        if node.type_id.starts_with("trigger.") {
            trigger_count += 1;
        }
        match find_node_spec(&node.type_id) {
            None => errors.push(ValidationIssue {
                node_id: Some(node.id.clone()),
                message: format!("Node type '{}' is not supported in MFlow v1.", node.type_id),
            }),
            Some(spec) => {
                for param in &spec.params {
                    if param.required {
                        let empty = node
                            .params
                            .get(&param.key)
                            .map(|v| v.as_str().map(|s| s.trim().is_empty()).unwrap_or(false))
                            .unwrap_or(true);
                        if empty {
                            warnings.push(ValidationIssue {
                                node_id: Some(node.id.clone()),
                                message: format!(
                                    "Required parameter '{}' on '{}' is empty.",
                                    param.label, node.name
                                ),
                            });
                        }
                    }
                }
            }
        }

        if node.type_id == "trigger.schedule" {
            let secs = node
                .params
                .get("interval_secs")
                .and_then(|v| v.as_i64())
                .unwrap_or(900);
            if secs < 900 {
                warnings.push(ValidationIssue {
                    node_id: Some(node.id.clone()),
                    message: format!(
                        "Android WorkManager enforces >= 900s (15 min) periodic intervals; {}s will be clamped to 900s.",
                        secs
                    ),
                });
            }
        }

        if node.type_id == "android.send_intent" {
            if let Some(uri) = node.params.get("target_uri").and_then(|v| v.as_str()) {
                let lower = uri.trim().to_ascii_lowercase();
                if lower.starts_with("javascript:") || lower.starts_with("file:") {
                    errors.push(ValidationIssue {
                        node_id: Some(node.id.clone()),
                        message: format!(
                            "Blocked unsafe URI scheme in android.send_intent on '{}'.",
                            node.name
                        ),
                    });
                }
            }
        }
    }

    if trigger_count == 0 {
        errors.push(ValidationIssue {
            node_id: None,
            message: "Workflow requires at least one Trigger node.".to_string(),
        });
    }

    // Validate connections and build adjacency for cycle / reachability checks
    let mut adj: BTreeMap<&str, Vec<&str>> = BTreeMap::new();
    let mut in_degree: BTreeMap<&str, usize> = BTreeMap::new();
    for node in &doc.nodes {
        adj.insert(node.id.as_str(), Vec::new());
        in_degree.insert(node.id.as_str(), 0);
    }

    for c in &doc.connections {
        let Some(from_node) = node_map.get(c.from_node.as_str()) else {
            errors.push(ValidationIssue {
                node_id: Some(c.from_node.clone()),
                message: format!("Connection '{}' references missing source node.", c.id),
            });
            continue;
        };
        let Some(to_node) = node_map.get(c.to_node.as_str()) else {
            errors.push(ValidationIssue {
                node_id: Some(c.to_node.clone()),
                message: format!("Connection '{}' references missing target node.", c.id),
            });
            continue;
        };

        if let (Some(from_spec), Some(to_spec)) = (
            find_node_spec(&from_node.type_id),
            find_node_spec(&to_node.type_id),
        ) {
            let from_port = from_spec.outputs.iter().find(|p| p.id == c.from_port);
            let to_port = to_spec.inputs.iter().find(|p| p.id == c.to_port);
            match (from_port, to_port) {
                (None, _) => errors.push(ValidationIssue {
                    node_id: Some(from_node.id.clone()),
                    message: format!("Invalid output port '{}.{}'.", from_node.id, c.from_port),
                }),
                (_, None) => errors.push(ValidationIssue {
                    node_id: Some(to_node.id.clone()),
                    message: format!("Invalid input port '{}.{}'.", to_node.id, c.to_port),
                }),
                (Some(fp), Some(tp)) => {
                    if !fp.value_type.can_connect_to(tp.value_type) {
                        errors.push(ValidationIssue {
                            node_id: Some(to_node.id.clone()),
                            message: format!(
                                "Incompatible port types: {:?} ({}.{}) -> {:?} ({}.{}).",
                                fp.value_type,
                                from_node.id,
                                fp.id,
                                tp.value_type,
                                to_node.id,
                                tp.id
                            ),
                        });
                    }
                }
            }
        }

        adj.entry(from_node.id.as_str())
            .or_default()
            .push(to_node.id.as_str());
        *in_degree.entry(to_node.id.as_str()).or_insert(0) += 1;
    }

    // Kahn topological cycle check
    let mut q: VecDeque<&str> = in_degree
        .iter()
        .filter_map(|(&id, &deg)| if deg == 0 { Some(id) } else { None })
        .collect();
    let mut visited_topo = 0usize;
    while let Some(cur) = q.pop_front() {
        visited_topo += 1;
        if let Some(neighbors) = adj.get(cur) {
            for &next in neighbors {
                if let Some(deg) = in_degree.get_mut(next) {
                    *deg = deg.saturating_sub(1);
                    if *deg == 0 {
                        q.push_back(next);
                    }
                }
            }
        }
    }
    if visited_topo < node_map.len() {
        errors.push(ValidationIssue {
            node_id: None,
            message: "Workflow graph contains a cycle; cycles are not permitted.".to_string(),
        });
    }

    // Reachability check from trigger nodes
    let mut reachable = BTreeSet::new();
    let mut bfs = VecDeque::new();
    for node in &doc.nodes {
        if node.type_id.starts_with("trigger.") {
            reachable.insert(node.id.as_str());
            bfs.push_back(node.id.as_str());
        }
    }
    while let Some(cur) = bfs.pop_front() {
        if let Some(neighbors) = adj.get(cur) {
            for &next in neighbors {
                if reachable.insert(next) {
                    bfs.push_back(next);
                }
            }
        }
    }
    for node in &doc.nodes {
        if !reachable.contains(node.id.as_str()) {
            warnings.push(ValidationIssue {
                node_id: Some(node.id.clone()),
                message: format!("Node '{}' is not reachable from any trigger.", node.name),
            });
        }
    }

    ValidationReport {
        ok: errors.is_empty(),
        errors,
        warnings,
    }
}
