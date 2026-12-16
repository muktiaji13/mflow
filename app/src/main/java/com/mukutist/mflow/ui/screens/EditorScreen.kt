package com.mukutist.mflow.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mukutist.mflow.model.Connection
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.model.NodePosition
import com.mukutist.mflow.model.NodeSpec
import com.mukutist.mflow.model.RunHistoryEntry
import com.mukutist.mflow.model.RunProgress
import com.mukutist.mflow.model.ValidationReport
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.model.WorkflowVariable
import com.mukutist.mflow.nativebridge.MFlowCoreBridge
import com.mukutist.mflow.ui.components.FlowCanvas
import com.mukutist.mflow.ui.sheets.ExecutionLogSheet
import com.mukutist.mflow.ui.sheets.InspectorSheet
import com.mukutist.mflow.ui.sheets.NodePaletteSheet
import com.mukutist.mflow.ui.theme.MFlowColors
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    initialDoc: WorkflowDocument,
    catalog: List<NodeSpec>,
    snapToGrid: Boolean,
    runProgress: RunProgress,
    history: List<RunHistoryEntry>,
    onSaveWorkflow: (WorkflowDocument) -> Unit,
    onRunWorkflow: (WorkflowDocument) -> Unit,
    onCancelRun: () -> Unit,
    onStoreSecret: (workflowId: String, key: String, value: String) -> Unit,
    onBack: () -> Unit,
    onConfigureTokens: ((WorkflowDocument) -> Unit)? = null,
) {
    var doc by remember(initialDoc.id) { mutableStateOf(initialDoc) }
    LaunchedEffect(initialDoc) {
        if (initialDoc != doc) {
            doc = initialDoc
        }
    }
    var undoStack by remember(initialDoc.id) { mutableStateOf<List<WorkflowDocument>>(emptyList()) }
    var redoStack by remember(initialDoc.id) { mutableStateOf<List<WorkflowDocument>>(emptyList()) }
    var selectedNodeId by remember(initialDoc.id) { mutableStateOf<String?>(null) }

    var showPalette by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var showValidationDialog by remember { mutableStateOf(false) }
    var showVariablesDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }

    val catalogMap = remember(catalog) { catalog.associateBy { it.typeId } }
    val validation: ValidationReport = remember(doc) { MFlowCoreBridge.validateWorkflow(doc) }

    fun pushEdit(next: WorkflowDocument) {
        undoStack = (undoStack + doc).takeLast(25)
        redoStack = emptyList()
        doc = next
    }

    Scaffold(
        containerColor = MFlowColors.CanvasBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MFlowColors.SurfaceElevated,
                    titleContentColor = MFlowColors.TextPrimary,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = {
                            onSaveWorkflow(doc)
                            onBack()
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column(modifier = Modifier.clickable { showRenameDialog = true }) {
                        Text(
                            text = doc.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                        Text(
                            text = "${doc.nodes.size} nodes | Tap to rename",
                            style = MaterialTheme.typography.labelMedium,
                            color = MFlowColors.TextMuted,
                        )
                    }
                },
                actions = {
                    IconButton(
                        enabled = undoStack.isNotEmpty(),
                        onClick = {
                            val prev = undoStack.lastOrNull() ?: return@IconButton
                            redoStack = redoStack + doc
                            undoStack = undoStack.dropLast(1)
                            doc = prev
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                    }
                    IconButton(
                        enabled = redoStack.isNotEmpty(),
                        onClick = {
                            val next = redoStack.lastOrNull() ?: return@IconButton
                            undoStack = undoStack + doc
                            redoStack = redoStack.dropLast(1)
                            doc = next
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "Redo")
                    }
                    IconButton(
                        onClick = {
                            if (onConfigureTokens != null) {
                                onConfigureTokens(doc)
                            } else {
                                showVariablesDialog = true
                            }
                        },
                    ) {
                        Icon(
                            Icons.Default.VpnKey,
                            contentDescription = "Tokens",
                            tint = MFlowColors.WireIceBlue,
                        )
                    }
                    IconButton(onClick = { onSaveWorkflow(doc) }) {
                        Icon(Icons.Default.Save, contentDescription = "Save", tint = MFlowColors.SoftBlue)
                    }
                    IconButton(onClick = { showValidationDialog = true }) {
                        Icon(
                            imageVector = if (validation.ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                            contentDescription = "Validation",
                            tint = if (validation.ok) MFlowColors.Success else MFlowColors.Error,
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                color = MFlowColors.SurfaceElevated,
                border = BorderStroke(1.dp, MFlowColors.NodeBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { showPalette = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Node")
                    }
                    Button(
                        onClick = { showVariablesDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MFlowColors.NodeCard,
                            contentColor = MFlowColors.TextPrimary,
                        ),
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Variables", modifier = Modifier.size(18.dp))
                    }
                    Button(
                        onClick = { showLogs = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MFlowColors.NodeCard,
                            contentColor = MFlowColors.WireIceBlue,
                        ),
                    ) {
                        Icon(Icons.Default.Terminal, contentDescription = "Logs", modifier = Modifier.size(18.dp))
                    }
                    if (runProgress.isRunning && runProgress.workflowId == doc.id) {
                        Button(
                            onClick = onCancelRun,
                            colors = ButtonDefaults.buttonColors(containerColor = MFlowColors.Error),
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Stop", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Stop")
                        }
                    } else {
                        Button(
                            onClick = {
                                onSaveWorkflow(doc)
                                onRunWorkflow(doc)
                                showLogs = true
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MFlowColors.Success,
                                contentColor = MFlowColors.CanvasBg,
                            ),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Run", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Run")
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            FlowCanvas(
                workflow = doc,
                catalogMap = catalogMap,
                selectedNodeId = selectedNodeId,
                nodeStates = if (runProgress.workflowId == doc.id) runProgress.nodeStates else emptyMap(),
                snapToGrid = snapToGrid && doc.layout.snapToGrid,
                onSelectNode = { id ->
                    selectedNodeId = id
                    if (id != null) {
                        showInspector = true
                    }
                },
                onMoveNode = { nodeId, newPos ->
                    val updatedLayout = doc.layout.copy(
                        positions = doc.layout.positions + (nodeId to newPos),
                    )
                    pushEdit(doc.copy(layout = updatedLayout))
                },
                onConnectPorts = { fromNode, fromPort, toNode, toPort ->
                    val exists = doc.connections.any {
                        it.fromNode == fromNode && it.fromPort == fromPort &&
                            it.toNode == toNode && it.toPort == toPort
                    }
                    if (!exists) {
                        val edge = Connection(
                            id = "c-${UUID.randomUUID().toString().take(6)}",
                            fromNode = fromNode,
                            fromPort = fromPort,
                            toNode = toNode,
                            toPort = toPort,
                        )
                        pushEdit(doc.copy(connections = doc.connections + edge))
                    }
                },
                onDeleteConnection = { connId ->
                    pushEdit(doc.copy(connections = doc.connections.filterNot { it.id == connId }))
                },
            )
        }
    }

    if (showPalette) {
        NodePaletteSheet(
            catalog = catalog,
            onPickNode = { spec ->
                val newId = "n${doc.nodes.size + 1}_${UUID.randomUUID().toString().take(4)}"
                val defaultParams = spec.params.associate { p ->
                    p.key to (p.defaultValue ?: JsonPrimitive(""))
                }
                val newNode = NodeInstance(
                    id = newId,
                    typeId = spec.typeId,
                    name = spec.displayName,
                    params = defaultParams,
                )
                val xOffset = 60.0 + (doc.nodes.size % 3) * 210.0
                val yOffset = 100.0 + (doc.nodes.size / 3) * 150.0
                val nextLayout = doc.layout.copy(
                    positions = doc.layout.positions + (newId to NodePosition(xOffset, yOffset)),
                )
                pushEdit(doc.copy(nodes = doc.nodes + newNode, layout = nextLayout))
                selectedNodeId = newId
                showPalette = false
                showInspector = true
            },
            onDismiss = { showPalette = false },
        )
    }

    val activeNode = doc.nodes.firstOrNull { it.id == selectedNodeId }
    if (showInspector && activeNode != null) {
        val nodeIssues = (validation.errors + validation.warnings).filter {
            it.nodeId == activeNode.id
        }
        InspectorSheet(
            node = activeNode,
            spec = catalogMap[activeNode.typeId],
            allNodes = doc.nodes,
            issues = nodeIssues,
            onUpdateNode = { updated ->
                pushEdit(
                    doc.copy(nodes = doc.nodes.map { if (it.id == updated.id) updated else it }),
                )
            },
            onDuplicateNode = { source ->
                val dupId = "${source.id}_copy_${UUID.randomUUID().toString().take(3)}"
                val dup = source.copy(id = dupId, name = "${source.name} Copy")
                val srcPos = doc.layout.positions[source.id] ?: NodePosition(80.0, 80.0)
                val nextLayout = doc.layout.copy(
                    positions = doc.layout.positions + (dupId to NodePosition(srcPos.x + 40.0, srcPos.y + 40.0)),
                )
                pushEdit(doc.copy(nodes = doc.nodes + dup, layout = nextLayout))
                selectedNodeId = dupId
            },
            onDeleteNode = { delId ->
                pushEdit(
                    doc.copy(
                        nodes = doc.nodes.filterNot { it.id == delId },
                        connections = doc.connections.filterNot {
                            it.fromNode == delId || it.toNode == delId
                        },
                        layout = doc.layout.copy(positions = doc.layout.positions - delId),
                    ),
                )
                selectedNodeId = null
                showInspector = false
            },
            onDismiss = { showInspector = false },
        )
    }

    if (showLogs) {
        ExecutionLogSheet(
            progress = runProgress,
            history = history,
            onDismiss = { showLogs = false },
        )
    }

    if (showValidationDialog) {
        AlertDialog(
            onDismissRequest = { showValidationDialog = false },
            containerColor = MFlowColors.SurfaceElevated,
            title = {
                Text(if (validation.ok) "Validation Passed" else "Validation Issues")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (validation.errors.isEmpty() && validation.warnings.isEmpty()) {
                        Text("Graph topology, ports, and parameters are valid.", color = MFlowColors.Success)
                    }
                    validation.errors.forEach { err ->
                        Text("Error: ${err.message}", color = MFlowColors.Error)
                    }
                    validation.warnings.forEach { warn ->
                        Text("Warning: ${warn.message}", color = MFlowColors.Warning)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showValidationDialog = false }) { Text("Close") }
            },
        )
    }

    if (showRenameDialog) {
        var nextName by remember(doc.name) { mutableStateOf(doc.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = MFlowColors.SurfaceElevated,
            title = { Text("Rename Workflow") },
            text = {
                OutlinedTextField(
                    value = nextName,
                    onValueChange = { nextName = it },
                    singleLine = true,
                    label = { Text("Workflow Name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (nextName.isNotBlank()) {
                            pushEdit(doc.copy(name = nextName.trim()))
                        }
                        showRenameDialog = false
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showVariablesDialog) {
        var varKey by remember { mutableStateOf("") }
        var varVal by remember { mutableStateOf("") }
        var varSecret by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showVariablesDialog = false },
            containerColor = MFlowColors.SurfaceElevated,
            title = { Text("Workflow Variables") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    doc.variables.forEach { (k, v) ->
                        val preview = if (v.secret) "[SECRET]" else (v.value as? JsonPrimitive)?.content.orEmpty()
                        Text("vars.$k = $preview", style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = varKey,
                        onValueChange = { varKey = it },
                        label = { Text("Variable Name") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = varVal,
                        onValueChange = { varVal = it },
                        label = { Text("Value") },
                        singleLine = true,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Mark as Secret (mask logs & exports)")
                        Switch(checked = varSecret, onCheckedChange = { varSecret = it })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val key = varKey.trim()
                        if (key.isNotEmpty()) {
                            if (varSecret) {
                                onStoreSecret(doc.id, key, varVal)
                            }
                            pushEdit(
                                doc.copy(
                                    variables = doc.variables + (
                                        key to WorkflowVariable(
                                            value = JsonPrimitive(varVal),
                                            secret = varSecret,
                                        )
                                    ),
                                ),
                            )
                        }
                        showVariablesDialog = false
                    },
                ) { Text("Add / Update") }
            },
            dismissButton = {
                TextButton(onClick = { showVariablesDialog = false }) { Text("Close") }
            },
        )
    }
}
