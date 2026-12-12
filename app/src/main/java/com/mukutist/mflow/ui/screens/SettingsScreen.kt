package com.mukutist.mflow.ui.screens

import android.os.Build
import android.os.Environment
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mukutist.mflow.BuildConfig
import com.mukutist.mflow.ui.theme.MFlowColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    workspacePath: String,
    usingSaf: Boolean,
    notificationsGranted: Boolean,
    httpsOnlyDefault: Boolean,
    snapToGridDefault: Boolean,
    onPickSafFolder: () -> Unit,
    onResetSafToInternal: () -> Unit,
    onOpenAllFilesAccess: () -> Unit,
    onRequestNotifications: () -> Unit,
    onToggleHttpsOnly: (Boolean) -> Unit,
    onToggleSnapToGrid: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val hasAllFilesAccess = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        true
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
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("MFlow Settings") },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = MFlowColors.SurfaceElevated,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Workspace Project Folder (SAF)", style = MaterialTheme.typography.titleMedium)
                    Text(workspacePath, color = MFlowColors.TextMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onPickSafFolder) {
                            Text("Choose Folder")
                        }
                        if (usingSaf) {
                            OutlinedButton(onClick = onResetSafToInternal) {
                                Text("Use Internal")
                            }
                        }
                    }
                }
            }

            Surface(
                color = MFlowColors.SurfaceElevated,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Android Permissions", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (notificationsGranted) {
                            "Notifications: Granted"
                        } else {
                            "Notifications: Optional (needed for android.notification)"
                        },
                        color = if (notificationsGranted) MFlowColors.Success else MFlowColors.Warning,
                    )
                    if (!notificationsGranted) {
                        OutlinedButton(onClick = onRequestNotifications) {
                            Text("Grant Notification Permission")
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (hasAllFilesAccess) {
                            "All Files Access (Optional): Granted"
                        } else {
                            "All Files Access (Optional): Not granted (SAF folder used safely by default)"
                        },
                        color = if (hasAllFilesAccess) MFlowColors.Success else MFlowColors.TextMuted,
                    )
                    OutlinedButton(onClick = onOpenAllFilesAccess) {
                        Text("Open Android All Files Access Settings")
                    }
                }
            }

            Surface(
                color = MFlowColors.SurfaceElevated,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Editor & Security Defaults", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Snap Nodes to Grid")
                            Text("Align dragged cards to 20dp canvas grid", style = MaterialTheme.typography.labelMedium, color = MFlowColors.TextMuted)
                        }
                        Switch(checked = snapToGridDefault, onCheckedChange = onToggleSnapToGrid)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enforce HTTPS Only")
                            Text("Block http:// requests and HTTPS->HTTP redirects", style = MaterialTheme.typography.labelMedium, color = MFlowColors.TextMuted)
                        }
                        Switch(checked = httpsOnlyDefault, onCheckedChange = onToggleHttpsOnly)
                    }
                }
            }

            Surface(
                color = MFlowColors.NodeCard,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MFlowColors.NodeBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("MFlow (Mukutist Flow)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Version ${BuildConfig.VERSION_NAME} | Rust mflow-core JNI + Jetpack Compose",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MFlowColors.SoftBlue,
                    )
                    Text(
                        "Schema v1 compatible with BANYUX Flow (.flow). GPL-3.0-or-later.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MFlowColors.TextMuted,
                    )
                }
            }
        }
    }
}
