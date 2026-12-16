package com.mukutist.mflow.ui.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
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
    onSave: (Map<String, String>) -> Unit,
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
                    OutlinedTextField(
                        value = currentVal,
                        onValueChange = { values[req.varName] = it },
                        label = { Text(req.varName) },
                        supportingText = if (req.description.isNotBlank()) {
                            { Text(req.description) }
                        } else null,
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
                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            val nonEmpty = values.filterValues { it.trim().isNotEmpty() }
            Button(
                enabled = nonEmpty.isNotEmpty(),
                onClick = {
                    onSave(nonEmpty.mapValues { it.value.trim() })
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
