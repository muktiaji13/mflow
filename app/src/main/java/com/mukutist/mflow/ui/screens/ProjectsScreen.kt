package com.mukutist.mflow.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mukutist.mflow.model.RunProgress
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.storage.StoredFlowSummary
import com.mukutist.mflow.ui.theme.MFlowColors
import com.mukutist.mflow.worker.BotListenerState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(
    flows: List<StoredFlowSummary>,
    templates: List<WorkflowDocument>,
    workspaceDisplayPath: String,
    usingSaf: Boolean,
    runProgress: RunProgress,
    onPickSafFolder: () -> Unit,
    onCreateBlankFlow: () -> Unit,
    onCreateFromTemplate: (WorkflowDocument) -> Unit,
    onImportFlow: () -> Unit,
    onOpenFlow: (WorkflowDocument) -> Unit,
    onRunFlow: (WorkflowDocument) -> Unit,
    onExportFlow: (WorkflowDocument) -> Unit,
    onDeleteFlow: (WorkflowDocument) -> Unit,
    onOpenSettings: () -> Unit,
    botListenerState: BotListenerState = BotListenerState(),
    firstMissingTokenFlow: WorkflowDocument? = null,
    onToggleBotListener: (Boolean) -> Unit = {},
    onToggleWorkflowEnabled: (WorkflowDocument, Boolean) -> Unit = { _, _ -> },
    onConfigureTokens: (WorkflowDocument) -> Unit = {},
) {
    var pendingDelete by remember { mutableStateOf<WorkflowDocument?>(null) }

    Scaffold(
        containerColor = MFlowColors.CanvasBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MFlowColors.SurfaceElevated,
                    titleContentColor = MFlowColors.TextPrimary,
                ),
                title = {
                    Column {
                        Text("MFlow", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Mukutist Flow Visual Automation",
                            style = MaterialTheme.typography.labelMedium,
                            color = MFlowColors.SoftBlue,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onImportFlow) {
                        Icon(
                            Icons.Default.UploadFile,
                            contentDescription = "Import .flow",
                            tint = MFlowColors.WireIceBlue,
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            Icons.Default.Settings,
                            contentDescription = "Settings",
                            tint = MFlowColors.TextPrimary,
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onCreateBlankFlow,
                containerColor = MFlowColors.SoftBlue,
                contentColor = MFlowColors.CanvasBg,
            ) {
                Icon(Icons.Default.Add, contentDescription = "New Flow")
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // SAF Workspace Folder Permission Card
            item {
                Surface(
                    color = MFlowColors.SurfaceElevated,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.dp,
                        if (usingSaf) MFlowColors.SoftBlue.copy(alpha = 0.6f) else MFlowColors.Warning,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (usingSaf) MFlowColors.Success else MFlowColors.Warning),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (usingSaf) "Project Folder Active" else "Select MFlow Project Folder",
                                style = MaterialTheme.typography.titleMedium,
                                color = MFlowColors.TextPrimary,
                            )
                        }
                        Text(
                            text = if (usingSaf) {
                                workspaceDisplayPath
                            } else {
                                "Grant SAF folder access (e.g. Documents/MFlow) so file.* nodes and .flow exports write to your chosen folder."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MFlowColors.TextMuted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onPickSafFolder) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (usingSaf) "Change Folder" else "Choose Folder")
                            }
                            OutlinedButton(onClick = onImportFlow) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import .flow")
                            }
                        }
                    }
                }
            }

            // Telegram Bot Listener Control Card
            item {
                val dotColor = when {
                    botListenerState.isRunning && botListenerState.skippedMissingTokenCount > 0 -> MFlowColors.Warning
                    botListenerState.isRunning -> MFlowColors.Success
                    botListenerState.lastError != null -> MFlowColors.Error
                    else -> MFlowColors.TextMuted
                }
                val statusSummary = when {
                    botListenerState.isRunning && botListenerState.skippedMissingTokenCount > 0 ->
                        "Active: ${botListenerState.activeBotCount} bot (${botListenerState.skippedMissingTokenCount} need token)"
                    botListenerState.isRunning ->
                        "Active: listening ${botListenerState.activeBotCount} Telegram bot flow${if (botListenerState.activeBotCount == 1) "" else "s"}"
                    botListenerState.lastError != null ->
                        botListenerState.lastError
                    firstMissingTokenFlow != null ->
                        "Token needed for '${firstMissingTokenFlow.name}'"
                    else ->
                        "Stopped (foreground polling off)"
                }
                Surface(
                    color = MFlowColors.SurfaceElevated,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Telegram Bot Listener",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MFlowColors.TextPrimary,
                                )
                                Text(
                                    text = statusSummary,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (botListenerState.isRunning) MFlowColors.WireIceBlue else MFlowColors.TextMuted,
                                )
                            }
                            Switch(
                                checked = botListenerState.isRunning,
                                onCheckedChange = onToggleBotListener,
                            )
                        }
                        if (firstMissingTokenFlow != null) {
                            OutlinedButton(onClick = { onConfigureTokens(firstMissingTokenFlow) }) {
                                Icon(Icons.Default.VpnKey, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Setup Token (${firstMissingTokenFlow.name})")
                            }
                        }
                    }
                }
            }

            if (runProgress.isRunning || runProgress.finishedAtMs != null) {
                item {
                    Surface(
                        color = MFlowColors.NodeCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Last Run: ${runProgress.workflowName}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MFlowColors.TextPrimary,
                                )
                                Text(
                                    text = "${runProgress.logs.size} steps logged",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MFlowColors.TextMuted,
                                )
                            }
                            Text(
                                text = runProgress.overallStatus,
                                style = MaterialTheme.typography.labelMedium,
                                color = when (runProgress.overallStatus) {
                                    "SUCCESS" -> MFlowColors.Success
                                    "FAILED" -> MFlowColors.Error
                                    else -> MFlowColors.SoftBlue
                                },
                            )
                        }
                    }
                }
            }

            // Starter Templates
            item {
                Text(
                    text = "Starter Templates",
                    style = MaterialTheme.typography.titleMedium,
                    color = MFlowColors.TextPrimary,
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(templates, key = { it.id }) { tpl ->
                        Surface(
                            color = MFlowColors.NodeCard,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                            modifier = Modifier
                                .width(225.dp)
                                .clickable { onCreateFromTemplate(tpl) },
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = tpl.categoryGroup,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MFlowColors.WireIceBlue,
                                )
                                Text(
                                    text = tpl.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MFlowColors.TextPrimary,
                                )
                                Text(
                                    text = tpl.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MFlowColors.TextMuted,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
            }

            // Saved Flows
            item {
                Text(
                    text = "Your Workflows (${flows.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MFlowColors.TextPrimary,
                )
            }

            if (flows.isEmpty()) {
                item {
                    Surface(
                        color = MFlowColors.SurfaceElevated,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Tap + New Flow or pick a Starter Template above to start automating.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MFlowColors.TextMuted,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(flows, key = { it.document.id }) { item ->
                    val doc = item.document
                    val hasSchedule = doc.nodes.any { it.typeId == "trigger.schedule" }
                    val hasTelegram = doc.nodes.any { it.typeId == "trigger.telegram_message" || it.typeId.startsWith("telegram.") }
                    Surface(
                        color = MFlowColors.NodeCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenFlow(doc) },
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = doc.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MFlowColors.TextPrimary,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = buildString {
                                            append("${doc.nodes.size} nodes, ${doc.connections.size} wires")
                                            if (hasTelegram) append(" | Telegram Bot")
                                            if (hasSchedule) append(" | Scheduled")
                                            if (!doc.enabled) append(" | Disabled")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (hasTelegram || hasSchedule) MFlowColors.WireIceBlue else MFlowColors.TextMuted,
                                    )
                                }
                                Switch(
                                    checked = doc.enabled,
                                    onCheckedChange = { enabled -> onToggleWorkflowEnabled(doc, enabled) },
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (hasTelegram || doc.variables.values.any { it.secret }) {
                                    IconButton(onClick = { onConfigureTokens(doc) }) {
                                        Icon(
                                            Icons.Default.VpnKey,
                                            contentDescription = "Configure Tokens",
                                            tint = MFlowColors.WireIceBlue,
                                        )
                                    }
                                }
                                IconButton(onClick = { onRunFlow(doc) }) {
                                    Icon(
                                        Icons.Default.PlayArrow,
                                        contentDescription = "Run",
                                        tint = MFlowColors.Success,
                                    )
                                }
                                IconButton(onClick = { onExportFlow(doc) }) {
                                    Icon(
                                        Icons.Default.Download,
                                        contentDescription = "Export .flow",
                                        tint = MFlowColors.SoftBlue,
                                    )
                                }
                                IconButton(onClick = { pendingDelete = doc }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete",
                                        tint = MFlowColors.Error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = MFlowColors.SurfaceElevated,
            title = { Text("Delete Workflow?") },
            text = { Text("Delete '${target.name}' (${target.id}.flow) from workspace storage?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteFlow(target)
                        pendingDelete = null
                    },
                ) {
                    Text("Delete", color = MFlowColors.Error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}
