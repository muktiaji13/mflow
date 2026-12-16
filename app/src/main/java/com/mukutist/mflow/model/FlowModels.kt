package com.mukutist.mflow.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
enum class FlowValueType {
    @SerialName("any") ANY,
    @SerialName("trigger") TRIGGER,
    @SerialName("string") STRING,
    @SerialName("number") NUMBER,
    @SerialName("boolean") BOOLEAN,
    @SerialName("null") NULL,
    @SerialName("array") ARRAY,
    @SerialName("object") OBJECT,
    @SerialName("file_ref") FILE_REF,
    @SerialName("binary_ref") BINARY_REF,
}

@Serializable
enum class NodeCategory {
    @SerialName("triggers") TRIGGERS,
    @SerialName("files") FILES,
    @SerialName("http") HTTP,
    @SerialName("logic") LOGIC,
    @SerialName("data") DATA,
    @SerialName("android") ANDROID,
    @SerialName("telegram") TELEGRAM,
}

@Serializable
enum class ParamKind {
    @SerialName("text") TEXT,
    @SerialName("multiline") MULTILINE,
    @SerialName("number") NUMBER,
    @SerialName("boolean") BOOLEAN,
    @SerialName("select") SELECT,
    @SerialName("secret") SECRET,
}

@Serializable
data class PortDef(
    val id: String,
    val label: String,
    @SerialName("value_type") val valueType: FlowValueType = FlowValueType.ANY,
    val required: Boolean = false,
)

@Serializable
data class ParamSpec(
    val key: String,
    val label: String,
    val kind: ParamKind = ParamKind.TEXT,
    @SerialName("default_value") val defaultValue: JsonElement? = null,
    val required: Boolean = false,
    val options: List<String> = emptyList(),
    val hint: String = "",
)

@Serializable
data class NodeSpec(
    @SerialName("type_id") val typeId: String,
    @SerialName("display_name") val displayName: String,
    val description: String = "",
    val category: NodeCategory,
    val inputs: List<PortDef> = emptyList(),
    val outputs: List<PortDef> = emptyList(),
    val params: List<ParamSpec> = emptyList(),
)

@Serializable
data class WorkflowVariable(
    val value: JsonElement? = null,
    val secret: Boolean = false,
    val description: String = "",
)

@Serializable
data class ExecutionSettings(
    @SerialName("max_loop_iterations") val maxLoopIterations: Int = 1000,
    @SerialName("per_node_timeout_secs") val perNodeTimeoutSecs: Long = 30L,
    @SerialName("https_only") val httpsOnly: Boolean = false,
    @SerialName("max_download_bytes") val maxDownloadBytes: Long = 16L * 1024L * 1024L,
    @SerialName("allow_background_execution") val allowBackgroundExecution: Boolean = false,
)

@Serializable
data class MissingSecretReq(
    @SerialName("var_name") val varName: String,
    val description: String = "",
    @SerialName("is_telegram_token") val isTelegramToken: Boolean = false,
    @SerialName("node_ids") val nodeIds: List<String> = emptyList(),
)

@Serializable
data class NodePosition(
    val x: Double = 0.0,
    val y: Double = 0.0,
)

@Serializable
data class CanvasGroup(
    val id: String = "",
    val label: String = "",
    val color: String = "",
    val width: Double = 0.0,
    val height: Double = 0.0,
    val x: Double = 0.0,
    val y: Double = 0.0,
    @SerialName("node_ids") val nodeIds: List<String> = emptyList(),
)

@Serializable
data class CanvasLayout(
    val positions: Map<String, NodePosition> = emptyMap(),
    val groups: List<CanvasGroup> = emptyList(),
    @SerialName("snap_to_grid") val snapToGrid: Boolean = true,
    @SerialName("grid_size") val gridSize: Double = 20.0,
    val zoom: Double = 1.0,
    @SerialName("pan_x") val panX: Double = 0.0,
    @SerialName("pan_y") val panY: Double = 0.0,
)

@Serializable
data class NodeInstance(
    val id: String,
    @SerialName("type_id") val typeId: String,
    val name: String,
    val params: Map<String, JsonElement> = emptyMap(),
    @SerialName("continue_on_error") val continueOnError: Boolean = false,
    @SerialName("timeout_secs") val timeoutSecs: Long? = null,
    @SerialName("retry_count") val retryCount: Int = 0,
    val notes: String = "",
)

@Serializable
data class Connection(
    val id: String,
    @SerialName("from_node") val fromNode: String,
    @SerialName("from_port") val fromPort: String,
    @SerialName("to_node") val toNode: String,
    @SerialName("to_port") val toPort: String,
)

@Serializable
data class WorkflowDocument(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    @SerialName("workflow_version") val workflowVersion: String = "0.1.0",
    val description: String = "",
    @SerialName("category_group") val categoryGroup: String = "General",
    val enabled: Boolean = true,
    val nodes: List<NodeInstance> = emptyList(),
    val connections: List<Connection> = emptyList(),
    val variables: Map<String, WorkflowVariable> = emptyMap(),
    val settings: ExecutionSettings = ExecutionSettings(),
    val layout: CanvasLayout = CanvasLayout(),
)

@Serializable
data class ValidationIssue(
    @SerialName("node_id") val nodeId: String? = null,
    val message: String,
)

@Serializable
data class ValidationReport(
    val ok: Boolean,
    val errors: List<ValidationIssue> = emptyList(),
    val warnings: List<ValidationIssue> = emptyList(),
)

@Serializable
data class PlannedEdge(
    @SerialName("from_port") val fromPort: String,
    @SerialName("to_node") val toNode: String,
    @SerialName("to_port") val toPort: String,
)

@Serializable
data class ExecutionPlan(
    @SerialName("workflow_id") val workflowId: String,
    @SerialName("entry_nodes") val entryNodes: List<String> = emptyList(),
    @SerialName("ordered_nodes") val orderedNodes: List<String> = emptyList(),
    @SerialName("outgoing_edges") val outgoingEdges: Map<String, List<PlannedEdge>> = emptyMap(),
    @SerialName("incoming_counts") val incomingCounts: Map<String, Int> = emptyMap(),
)

@Serializable
data class ExecutionPlanEnvelope(
    val ok: Boolean,
    val plan: ExecutionPlan? = null,
    val error: String? = null,
)

@Serializable
data class TransformEnvelope(
    val ok: Boolean,
    val result: JsonElement? = null,
    val error: String? = null,
)

enum class NodeRunState {
    IDLE,
    RUNNING,
    SUCCESS,
    FAILED,
    SKIPPED,
}

data class NodeExecutionLog(
    val nodeId: String,
    val nodeName: String,
    val typeId: String,
    val state: NodeRunState,
    val durationMs: Long,
    val outputPreview: String,
    val error: String? = null,
)

data class RunProgress(
    val runId: String = "",
    val workflowId: String = "",
    val workflowName: String = "",
    val isRunning: Boolean = false,
    val overallStatus: String = "IDLE",
    val nodeStates: Map<String, NodeRunState> = emptyMap(),
    val logs: List<NodeExecutionLog> = emptyList(),
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long? = null,
)

data class RunHistoryEntry(
    val runId: String,
    val workflowId: String,
    val workflowName: String,
    val triggerKind: String,
    val status: String,
    val startedAtMs: Long,
    val durationMs: Long,
    val summaryJson: String,
)

@Serializable
data class RegexTransformResult(
    val matched: Boolean = false,
    @SerialName("match_text") val matchText: String = "",
    val captures: List<String?> = emptyList(),
    val replaced: String? = null,
)

fun JsonObject.toMutablePrettyJson(json: kotlinx.serialization.json.Json): String =
    json.encodeToString(JsonObject.serializer(), this)
