package com.mukutist.mflow.ui.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mukutist.mflow.model.MissingSecretReq
import com.mukutist.mflow.ui.theme.MFlowColors

@Composable
fun SecretTokenDialog(
    workflowName: String,
    missingSecrets: List<MissingSecretReq>,
    alreadyStoredKeys: Set<String> = emptySet(),
    onSave: (Map<String, String>, Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val values = remember(workflowName, missingSecrets) {
        mutableStateMapOf<String, String>().apply {
            missingSecrets.forEach { put(it.varName, "") }
        }
    }
    val visibleMap = remember(workflowName, missingSecrets) {
        mutableStateMapOf<String, Boolean>()
    }
    val clearedKeys = remember(workflowName, missingSecrets) {
        mutableStateOf<Set<String>>(emptySet())
    }
    val hasTelegram = missingSecrets.any { it.isTelegramToken }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MFlowColors.SurfaceElevated,
        title = {
            Text(
                text = "Token Setup: $workflowName",
                color = MFlowColors.TextPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasTelegram) {
                    Text(
                        text = "Buat bot di @BotFather di Telegram lalu paste token-nya di sini. Token disimpan terpisah di device dan otomatis dihapus saat Export .flow.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MFlowColors.WireIceBlue,
                    )
                } else {
                    Text(
                        text = "Configure required secret variables for this workflow.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MFlowColors.TextMuted,
                    )
                }

                missingSecrets.forEach { req ->
                    val currentVal = values[req.varName].orEmpty()
                    val isVisible = visibleMap[req.varName] == true
                    val isStored = req.varName in alreadyStoredKeys
                    val markedClear = req.varName in clearedKeys.value
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (isStored) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (markedClear) "Will clear saved token" else "Saved locally",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (markedClear) MFlowColors.Warning else MFlowColors.Success,
                                )
                                TextButton(
                                    onClick = {
                                        clearedKeys.value = if (markedClear) {
                                            clearedKeys.value - req.varName
                                        } else {
                                            values[req.varName] = ""
                                            clearedKeys.value + req.varName
                                        }
                                    },
                                ) {
                                    Text(if (markedClear) "Undo" else "Clear")
                                }
                            }
                        }
                        OutlinedTextField(
                            value = currentVal,
                            onValueChange = { next ->
                                values[req.varName] = next
                                if (next.isNotBlank() && markedClear) {
                                    clearedKeys.value = clearedKeys.value - req.varName
                                }
                            },
                            label = { Text(req.varName) },
                            supportingText = {
                                val hintText = when {
                                    isStored && !markedClear -> "Leave blank to keep existing token"
                                    req.description.isNotBlank() -> req.description
                                    else -> ""
                                }
                                if (hintText.isNotEmpty()) Text(hintText)
                            },
                            placeholder = {
                                if (req.isTelegramToken) Text("123456789:AA...") else Text("Enter secret value")
                            },
                            singleLine = true,
                            visualTransformation = if (isVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingIcon = {
                                IconButton(onClick = { visibleMap[req.varName] = !isVisible }) {
                                    Icon(
                                        imageVector = if (isVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (isVisible) "Hide token" else "Show token",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            val nonEmpty = values.filterValues { it.trim().isNotEmpty() }
            Button(
                enabled = nonEmpty.isNotEmpty() || clearedKeys.value.isNotEmpty(),
                onClick = {
                    onSave(nonEmpty.mapValues { it.value.trim() }, clearedKeys.value)
                },
            ) {
                Text("Save Token")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Later")
            }
        },
    )
}
