use crate::schema::WorkflowDocument;
use crate::validator::validate_workflow;
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, VecDeque};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PlannedEdge {
    pub from_port: String,
    pub to_node: String,
    pub to_port: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExecutionPlan {
    pub workflow_id: String,
    pub entry_nodes: Vec<String>,
    pub ordered_nodes: Vec<String>,
    pub outgoing_edges: BTreeMap<String, Vec<PlannedEdge>>,
    pub incoming_counts: BTreeMap<String, usize>,
}

/// Validates and builds a deterministic topological execution plan for a workflow.
pub fn build_execution_plan(doc: &WorkflowDocument) -> Result<ExecutionPlan, String> {
    let report = validate_workflow(doc);
    if !report.ok {
        let joined = report
            .errors
            .iter()
            .map(|e| e.message.as_str())
            .collect::<Vec<_>>()
            .join("; ");
        return Err(joined);
    }

    let mut outgoing_edges: BTreeMap<String, Vec<PlannedEdge>> = BTreeMap::new();
    let mut in_degree: BTreeMap<String, usize> = BTreeMap::new();

    for node in &doc.nodes {
        outgoing_edges.insert(node.id.clone(), Vec::new());
        in_degree.insert(node.id.clone(), 0);
    }

    for conn in &doc.connections {
        outgoing_edges
            .entry(conn.from_node.clone())
            .or_default()
            .push(PlannedEdge {
                from_port: conn.from_port.clone(),
                to_node: conn.to_node.clone(),
                to_port: conn.to_port.clone(),
            });
        *in_degree.entry(conn.to_node.clone()).or_insert(0) += 1;
    }

    let incoming_counts = in_degree.clone();
    let entry_nodes: Vec<String> = doc
        .nodes
        .iter()
        .filter(|n| n.type_id.starts_with("trigger."))
        .map(|n| n.id.clone())
        .collect();

    let mut queue: VecDeque<String> = in_degree
        .iter()
        .filter_map(|(id, &deg)| if deg == 0 { Some(id.clone()) } else { None })
        .collect();

    let mut ordered_nodes = Vec::with_capacity(doc.nodes.len());
    while let Some(node_id) = queue.pop_front() {
        ordered_nodes.push(node_id.clone());
        if let Some(edges) = outgoing_edges.get(&node_id) {
            let mut next_ready = Vec::new();
            for edge in edges {
                if let Some(deg) = in_degree.get_mut(&edge.to_node) {
                    *deg = deg.saturating_sub(1);
                    if *deg == 0 {
                        next_ready.push(edge.to_node.clone());
                    }
                }
            }
            next_ready.sort();
            for id in next_ready {
                queue.push_back(id);
            }
        }
    }

    Ok(ExecutionPlan {
        workflow_id: doc.id.clone(),
        entry_nodes,
        ordered_nodes,
        outgoing_edges,
        incoming_counts,
    })
}
