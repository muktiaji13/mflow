package com.mukutist.mflow.ui.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.model.NodeSpec
import com.mukutist.mflow.model.ParamKind
import com.mukutist.mflow.model.ValidationIssue
import com.mukutist.mflow.ui.theme.MFlowColors
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InspectorSheet(
    node: NodeInstance,
    spec: NodeSpec?,
    allNodes: List<NodeInstance>,
    issues: List<ValidationIssue>,
    onUpdateNode: (NodeInstance) -> Unit,
    onDuplicateNode: (NodeInstance) -> Unit,
    onDeleteNode: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val helperTokens = allNodes
        .filter { it.id != node.id }
        .take(5)
        .map { "{{${it.id}.output}}" } + listOf("{{prev.output}}", "{{vars.result}}")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MFlowColors.SurfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Configure ${spec?.displayName ?: node.typeId}",
                style = MaterialTheme.typography.titleLarge,
                color = MFlowColors.TextPrimary,
            )
            Text(
                text = "${node.typeId} (${node.id})",
                style = MaterialTheme.typography.labelMedium,
                color = MFlowColors.SoftBlue,
            )
            if (spec != null) {
                Text(
                    text = spec.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MFlowColors.TextMuted,
                )
            }

            if (issues.isNotEmpty()) {
                Surface(
                    color = MFlowColors.Warning.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MFlowColors.Warning),
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        issues.forEach { issue ->
                            Text(
                                text = issue.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MFlowColors.TextPrimary,
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = node.name,
                onValueChange = { onUpdateNode(node.copy(name = it)) },
                label = { Text("Node Label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            spec?.params?.forEach { param ->
                val curElem = node.params[param.key] ?: param.defaultValue
                when (param.kind) {
                    ParamKind.BOOLEAN -> {
                        val checked = (curElem as? JsonPrimitive)?.booleanOrNull ?: false
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(param.label, color = MFlowColors.TextPrimary)
                                if (param.hint.isNotBlank()) {
                                    Text(
                                        param.hint,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MFlowColors.TextMuted,
                                    )
                                }
                            }
                            Switch(
                                checked = checked,
                                onCheckedChange = { next ->
                                    onUpdateNode(
                                        node.copy(
                                            params = node.params + (param.key to JsonPrimitive(next)),
                                        ),
                                    )
                                },
                            )
                        }
                    }

                    ParamKind.SELECT -> {
                        val current = displayParam(curElem)
                        Column {
                            Text(param.label, color = MFlowColors.TextPrimary)
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                param.options.forEach { opt ->
                                    FilterChip(
                                        selected = current == opt,
                                        onClick = {
                                            onUpdateNode(
                                                node.copy(
                                                    params = node.params + (param.key to JsonPrimitive(opt)),
                                                ),
                                            )
                                        },
                                        label = { Text(opt.ifEmpty { "Plain" }) },
                                    )
                                }
                            }
                        }
                    }

                    ParamKind.NUMBER -> {
                        val strVal = displayParam(curElem)
                        OutlinedTextField(
                            value = strVal,
                            onValueChange = { next ->
                                val clean = next.filter { it.isDigit() || it == '-' }
                                val num = clean.toLongOrNull()
                                val jsonVal = if (num != null) JsonPrimitive(num) else JsonPrimitive(clean)
                                onUpdateNode(node.copy(params = node.params + (param.key to jsonVal)))
                            },
                            label = { Text(param.label) },
                            supportingText = if (param.hint.isNotBlank()) {
                                { Text(param.hint) }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    else -> {
                        val strVal = displayParam(curElem)
                        val isSecret = param.kind == ParamKind.SECRET
                        OutlinedTextField(
                            value = strVal,
                            onValueChange = { next ->
                                onUpdateNode(
                                    node.copy(
                                        params = node.params + (param.key to JsonPrimitive(next)),
                                    ),
                                )
                            },
                            label = { Text(param.label) },
                            supportingText = if (param.hint.isNotBlank()) {
                                { Text(param.hint) }
                            } else null,
                            visualTransformation = if (isSecret) {
                                PasswordVisualTransformation()
                            } else {
                                VisualTransformation.None
                            },
                            minLines = if (param.kind == ParamKind.MULTILINE) 3 else 1,
                            maxLines = when {
                                param.kind == ParamKind.MULTILINE -> 6
                                isSecret -> 1
                                else -> 2
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            Text(
                text = "Quick variable tokens",
                style = MaterialTheme.typography.labelMedium,
                color = MFlowColors.TextMuted,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                helperTokens.forEach { token ->
                    AssistChip(
                        onClick = {
                            val firstTextKey = spec?.params?.firstOrNull {
                                it.kind == ParamKind.TEXT || it.kind == ParamKind.MULTILINE
                            }?.key
                            if (firstTextKey != null) {
                                val existing = displayParam(node.params[firstTextKey])
                                onUpdateNode(
                                    node.copy(
                                        params = node.params + (firstTextKey to JsonPrimitive("$existing$token")),
                                    ),
                                )
                            }
                        },
                        label = { Text(token) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Continue workflow if node fails", color = MFlowColors.TextPrimary)
                Switch(
                    checked = node.continueOnError,
                    onCheckedChange = { onUpdateNode(node.copy(continueOnError = it)) },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onDuplicateNode(node) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text("Duplicate")
                }
                OutlinedButton(
                    onClick = { onDeleteNode(node.id) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MFlowColors.Error),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text("Delete")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun displayParam(elem: JsonElement?): String = when (elem) {
    null -> ""
    is JsonPrimitive -> elem.content
    else -> elem.toString()
}
