package com.mukutist.mflow.ui.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mukutist.mflow.model.NodeRunState
import com.mukutist.mflow.model.RunHistoryEntry
import com.mukutist.mflow.model.RunProgress
import com.mukutist.mflow.ui.theme.MFlowColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExecutionLogSheet(
    progress: RunProgress,
    history: List<RunHistoryEntry>,
    onDismiss: () -> Unit,
) {
    var tabIdx by remember { mutableIntStateOf(0) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MFlowColors.SurfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Execution Console",
                    style = MaterialTheme.typography.titleLarge,
                    color = MFlowColors.TextPrimary,
                )
                Text(
                    text = progress.overallStatus,
                    style = MaterialTheme.typography.labelMedium,
                    color = when (progress.overallStatus) {
                        "SUCCESS" -> MFlowColors.Success
                        "FAILED" -> MFlowColors.Error
                        "RUNNING" -> MFlowColors.SoftBlue
                        else -> MFlowColors.TextMuted
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            TabRow(selectedTabIndex = tabIdx, containerColor = MFlowColors.NodeCard) {
                Tab(
                    selected = tabIdx == 0,
                    onClick = { tabIdx = 0 },
                    text = { Text("Live Run (${progress.logs.size})") },
                )
                Tab(
                    selected = tabIdx == 1,
                    onClick = { tabIdx = 1 },
                    text = { Text("History (${history.size})") },
                )
            }
            Spacer(Modifier.height(10.dp))

            if (tabIdx == 0) {
                if (progress.logs.isEmpty()) {
                    Text(
                        text = "No execution logs yet. Tap Run to execute this workflow.",
                        color = MFlowColors.TextMuted,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(progress.logs) { log ->
                            val statusColor = when (log.state) {
                                NodeRunState.SUCCESS -> MFlowColors.Success
                                NodeRunState.FAILED -> MFlowColors.Error
                                NodeRunState.RUNNING -> MFlowColors.SoftBlue
                                else -> MFlowColors.TextMuted
                            }
                            Surface(
                                color = MFlowColors.NodeCard,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "${log.nodeName} (${log.typeId})",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MFlowColors.TextPrimary,
                                        )
                                        Text(
                                            text = "${log.state.name} ${log.durationMs}ms",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = statusColor,
                                        )
                                    }
                                    if (log.error != null) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = log.error,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MFlowColors.Error,
                                        )
                                    } else if (log.outputPreview.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = log.outputPreview,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                            ),
                                            color = MFlowColors.TextMuted,
                                        )
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(history, key = { it.runId }) { entry ->
                        Surface(
                            color = MFlowColors.NodeCard,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "${entry.workflowName} (${entry.triggerKind})",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MFlowColors.TextPrimary,
                                    )
                                    Text(
                                        text = "${entry.status} ${entry.durationMs}ms",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (entry.status == "SUCCESS") {
                                            MFlowColors.Success
                                        } else {
                                            MFlowColors.Error
                                        },
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = entry.summaryJson.take(260),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = MFlowColors.TextMuted,
                                )
                            }
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}
