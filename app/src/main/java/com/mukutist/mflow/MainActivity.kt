package com.mukutist.mflow

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mukutist.mflow.model.MissingSecretReq
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.model.NodePosition
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.model.WorkflowVariable
import kotlinx.serialization.json.JsonPrimitive
import com.mukutist.mflow.nativebridge.MFlowCoreBridge
import com.mukutist.mflow.ui.screens.EditorScreen
import com.mukutist.mflow.ui.screens.ProjectsScreen
import com.mukutist.mflow.ui.screens.SettingsScreen
import com.mukutist.mflow.ui.sheets.SecretTokenDialog
import com.mukutist.mflow.ui.theme.MFlowTheme
import com.mukutist.mflow.worker.FlowScheduler
import com.mukutist.mflow.worker.TelegramBotService
import com.mukutist.mflow.worker.TelegramPoller
import java.nio.charset.StandardCharsets
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val app: MFlowApp
        get() = application as MFlowApp

    private val refreshTrigger = mutableStateOf(0)
    private var pendingExportDoc: WorkflowDocument? = null
    private val pendingSharePrompt = mutableStateOf<Pair<WorkflowDocument, String>?>(null)
    private val pendingTokenPrompt = mutableStateOf<TokenPromptState?>(null)

    private data class TokenPromptState(
        val doc: WorkflowDocument,
        val missing: List<MissingSecretReq>,
        val afterSaveAction: ((WorkflowDocument) -> Unit)? = null,
    )

    private val pickSafTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                contentResolver.takePersistableUriPermission(uri, flags)
            }
            app.preferences.safTreeUri = uri.toString()
            app.preferences.safDisplayPath = uri.lastPathSegment ?: uri.toString()
            refreshTrigger.value++
        }
    }

    private val importFlowLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val raw = runCatching {
                contentResolver.openInputStream(uri)?.use { stream ->
                    readBoundedStream(stream, MAX_IMPORT_FLOW_BYTES).toString(StandardCharsets.UTF_8)
                }
            }.getOrNull()
            if (raw != null) {
                val doc = runCatching {
                    MFlowCoreBridge.json.decodeFromString(WorkflowDocument.serializer(), raw)
                }.getOrNull()
                if (doc != null) {
                    app.workspaceStorage.saveFlow(doc)
                    FlowScheduler.scheduleWorkflow(this, doc)
                    refreshTrigger.value++
                    Toast.makeText(this, "Imported '${doc.name}'", Toast.LENGTH_SHORT).show()
                    promptMissingTokensIfAny(doc)
                    TelegramBotService.syncIfRunning(this)
                } else {
                    Toast.makeText(this, "Invalid .flow file format.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private val exportFlowLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val doc = pendingExportDoc
        pendingExportDoc = null
        if (uri != null && doc != null) {
            val stripped = app.workspaceStorage.exportFlowStrippedJson(doc)
            runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use {
                    it.write(stripped.toByteArray(StandardCharsets.UTF_8))
                }
            }
            Toast.makeText(this, "Exported '${doc.name}' (secrets stripped)", Toast.LENGTH_SHORT).show()
        }
    }

    private val requestNotifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshTrigger.value++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleIncomingShareIntent(intent)
        }

        setContent {
            MFlowTheme {
                val navController = rememberNavController()
                val catalog = remember { MFlowCoreBridge.loadCatalog() }
                val templates = remember { MFlowCoreBridge.loadDefaultTemplates() }
                val triggerTick by refreshTrigger
                val flows = remember(triggerTick) { app.workspaceStorage.listFlows() }
                val botListenerState by TelegramBotService.listenerState.collectAsState()
                val firstMissingTokenFlow = remember(flows, triggerTick) {
                    flows.map { it.document }.firstOrNull { doc ->
                        doc.enabled && inspectMissingSecrets(doc).isNotEmpty()
                    }
                }
                val runProgress by app.runner.progress.collectAsState()
                val history = remember(triggerTick, runProgress.finishedAtMs) {
                    app.historyStore.recentRuns(limit = 50)
                }

                var activeDoc by remember { mutableStateOf<WorkflowDocument?>(null) }
                var httpsOnly by remember { mutableStateOf(app.preferences.httpsOnlyDefault) }
                var snapToGrid by remember { mutableStateOf(app.preferences.snapToGridDefault) }

                val sharePrompt = pendingSharePrompt.value
                if (sharePrompt != null) {
                    val (targetDoc, sharedText) = sharePrompt
                    AlertDialog(
                        onDismissRequest = { pendingSharePrompt.value = null },
                        title = { Text("Run Shared Workflow?") },
                        text = {
                            Text(
                                "Run '${targetDoc.name}' with incoming shared content?\n\n${sharedText.take(240)}",
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    pendingSharePrompt.value = null
                                    ensureNotifIfNeeded(targetDoc)
                                    app.runner.launch(
                                        targetDoc,
                                        triggerKind = "share_in",
                                        sharedTriggerText = sharedText,
                                    )
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Running '${targetDoc.name}'",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            ) {
                                Text("Run")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingSharePrompt.value = null }) {
                                Text("Cancel")
                            }
                        },
                    )
                }

                val tokenPrompt = pendingTokenPrompt.value
                if (tokenPrompt != null) {
                    val storedKeysForDoc = remember(tokenPrompt.doc.id, refreshTrigger.value) {
                        app.preferences.listWorkflowSecretKeys(tokenPrompt.doc.id).toSet()
                    }
                    SecretTokenDialog(
                        workflowName = tokenPrompt.doc.name,
                        missingSecrets = tokenPrompt.missing,
                        alreadyStoredKeys = storedKeysForDoc,
                        onSave = { enteredSecrets, clearedKeys ->
                            val targetDoc = tokenPrompt.doc
                            clearedKeys.forEach { k ->
                                app.preferences.clearWorkflowSecret(targetDoc.id, k)
                            }
                            enteredSecrets.forEach { (key, value) ->
                                app.preferences.setWorkflowSecret(targetDoc.id, key, value)
                            }
                            val savedDoc = if (enteredSecrets.isNotEmpty()) {
                                val nextVars = targetDoc.variables.toMutableMap()
                                enteredSecrets.keys.forEach { k ->
                                    if (!nextVars.containsKey(k)) {
                                        nextVars[k] = WorkflowVariable(
                                            value = JsonPrimitive(""),
                                            secret = true,
                                            description = "Telegram bot token from @BotFather",
                                        )
                                    }
                                }
                                val primaryVar = enteredSecrets.keys.firstOrNull {
                                    it.contains("telegram") || it.contains("bot_token")
                                }
                                val updatedNodes = if (primaryVar != null) {
                                    targetDoc.nodes.map { n ->
                                        if (n.typeId == "trigger.telegram_message" || n.typeId.startsWith("telegram.")) {
                                            val curTok = (n.params["bot_token"] as? JsonPrimitive)?.content?.trim().orEmpty()
                                            if (curTok.isEmpty()) {
                                                n.copy(params = n.params + ("bot_token" to JsonPrimitive("{{vars.$primaryVar}}")))
                                            } else {
                                                n
                                            }
                                        } else {
                                            n
                                        }
                                    }
                                } else {
                                    targetDoc.nodes
                                }
                                val updatedDoc = targetDoc.copy(variables = nextVars, nodes = updatedNodes)
                                app.workspaceStorage.saveFlow(updatedDoc)
                                if (activeDoc?.id == updatedDoc.id) {
                                    activeDoc = updatedDoc
                                }
                                updatedDoc
                            } else {
                                targetDoc
                            }
                            refreshTrigger.value++
                            TelegramBotService.syncIfRunning(this@MainActivity)
                            val callback = tokenPrompt.afterSaveAction
                            pendingTokenPrompt.value = null
                            Toast.makeText(
                                this@MainActivity,
                                if (enteredSecrets.isEmpty() && clearedKeys.isNotEmpty()) {
                                    "Cleared token(s) for '${targetDoc.name}'"
                                } else {
                                    "Saved token for '${targetDoc.name}'"
                                },
                                Toast.LENGTH_SHORT,
                            ).show()
                            callback?.invoke(savedDoc)
                        },
                        onDismiss = { pendingTokenPrompt.value = null },
                    )
                }

                val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                } else {
                    true
                }

                NavHost(navController = navController, startDestination = "projects") {
                    composable("projects") {
                        ProjectsScreen(
                            flows = flows,
                            templates = templates,
                            workspaceDisplayPath = app.preferences.safDisplayPath,
                            usingSaf = app.workspaceStorage.isUsingSaf(),
                            runProgress = runProgress,
                            onPickSafFolder = { pickSafTreeLauncher.launch(null) },
                            onCreateBlankFlow = {
                                val id = "flow-${UUID.randomUUID().toString().take(6)}"
                                val blank = WorkflowDocument(
                                    id = id,
                                    name = "New Automation",
                                    nodes = listOf(
                                        NodeInstance(
                                            id = "n1",
                                            typeId = "trigger.manual",
                                            name = "Manual Run",
                                        ),
                                    ),
                                    layout = com.mukutist.mflow.model.CanvasLayout(
                                        positions = mapOf("n1" to NodePosition(80.0, 120.0)),
                                    ),
                                )
                                app.workspaceStorage.saveFlow(blank)
                                activeDoc = blank
                                refreshTrigger.value++
                                navController.navigate("editor")
                            },
                            onCreateFromTemplate = { tpl ->
                                val cloned = tpl.copy(
                                    id = "${tpl.id}-${UUID.randomUUID().toString().take(4)}",
                                )
                                app.workspaceStorage.saveFlow(cloned)
                                activeDoc = cloned
                                refreshTrigger.value++
                                navController.navigate("editor")
                                promptMissingTokensIfAny(cloned)
                                TelegramBotService.syncIfRunning(this@MainActivity)
                            },
                            onImportFlow = {
                                importFlowLauncher.launch(arrayOf("*/*"))
                            },
                            onOpenFlow = { doc ->
                                activeDoc = doc
                                navController.navigate("editor")
                            },
                            onRunFlow = { doc ->
                                launchWorkflowWithTokenCheck(doc)
                            },
                            onExportFlow = { doc ->
                                pendingExportDoc = doc
                                exportFlowLauncher.launch("${doc.id}.flow")
                            },
                            onDeleteFlow = { doc ->
                                FlowScheduler.cancelWorkflow(this@MainActivity, doc.id)
                                app.workspaceStorage.deleteFlow(doc.id)
                                app.preferences.clearWorkflowSecretsForFlow(doc.id)
                                if (activeDoc?.id == doc.id) {
                                    activeDoc = null
                                }
                                refreshTrigger.value++
                                TelegramBotService.syncIfRunning(this@MainActivity)
                            },
                            onOpenSettings = { navController.navigate("settings") },
                            botListenerState = botListenerState,
                            firstMissingTokenFlow = firstMissingTokenFlow,
                            onToggleBotListener = { enabled ->
                                if (enabled) {
                                    startTelegramListenerWithCheck()
                                } else {
                                    TelegramBotService.stop(this@MainActivity)
                                }
                            },
                            onToggleWorkflowEnabled = { doc, enabled ->
                                val updated = doc.copy(enabled = enabled)
                                app.workspaceStorage.saveFlow(updated)
                                FlowScheduler.scheduleWorkflow(this@MainActivity, updated)
                                refreshTrigger.value++
                                TelegramBotService.syncIfRunning(this@MainActivity)
                            },
                            onConfigureTokens = { doc ->
                                openTokensDialogForWorkflow(doc)
                            },
                        )
                    }

                    composable("editor") {
                        val currentDoc = activeDoc ?: flows.firstOrNull()?.document
                        if (currentDoc != null) {
                            EditorScreen(
                                initialDoc = currentDoc,
                                catalog = catalog,
                                snapToGrid = snapToGrid,
                                runProgress = runProgress,
                                history = history,
                                onSaveWorkflow = { updated ->
                                    app.workspaceStorage.saveFlow(updated)
                                    FlowScheduler.scheduleWorkflow(this@MainActivity, updated)
                                    activeDoc = updated
                                    refreshTrigger.value++
                                    TelegramBotService.syncIfRunning(this@MainActivity)
                                },
                                onRunWorkflow = { updated ->
                                    launchWorkflowWithTokenCheck(updated)
                                },
                                onCancelRun = { app.runner.cancel() },
                                onStoreSecret = { wfId, k, v ->
                                    app.preferences.setWorkflowSecret(wfId, k, v)
                                    refreshTrigger.value++
                                    TelegramBotService.syncIfRunning(this@MainActivity)
                                },
                                onBack = { navController.popBackStack() },
                                onConfigureTokens = { doc ->
                                    openTokensDialogForWorkflow(doc)
                                },
                            )
                        }
                    }

                    composable("settings") {
                        SettingsScreen(
                            workspacePath = app.preferences.safDisplayPath,
                            usingSaf = app.workspaceStorage.isUsingSaf(),
                            notificationsGranted = notifGranted,
                            httpsOnlyDefault = httpsOnly,
                            snapToGridDefault = snapToGrid,
                            onPickSafFolder = { pickSafTreeLauncher.launch(null) },
                            onResetSafToInternal = {
                                app.preferences.clearSafTree()
                                refreshTrigger.value++
                            },
                            onOpenAllFilesAccess = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    val i = Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:$packageName"),
                                    )
                                    startActivity(i)
                                }
                            },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onToggleHttpsOnly = {
                                httpsOnly = it
                                app.preferences.httpsOnlyDefault = it
                            },
                            onToggleSnapToGrid = {
                                snapToGrid = it
                                app.preferences.snapToGridDefault = it
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND) return
        val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)
        incoming.action = null
        if (sharedText.isNullOrEmpty()) return
        val target = app.workspaceStorage.listFlows().firstOrNull { summary ->
            summary.document.enabled && summary.document.nodes.any { it.typeId == "trigger.share_in" }
        }?.document
        if (target != null) {
            pendingSharePrompt.value = target to sharedText
        } else {
            Toast.makeText(this, "Create a flow with Share Input trigger first", Toast.LENGTH_LONG).show()
        }
    }

    private fun readBoundedStream(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            require(total <= maxBytes) { "Flow file exceeds ${maxBytes / 1024} KiB limit." }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_IMPORT_FLOW_BYTES = 2 * 1024 * 1024
    }

    private fun inspectMissingSecrets(doc: WorkflowDocument): List<MissingSecretReq> {
        val storedKeys = app.preferences.listWorkflowSecretKeys(doc.id)
        return MFlowCoreBridge.missingRequiredSecrets(doc, storedKeys)
    }

    private fun promptMissingTokensIfAny(
        doc: WorkflowDocument,
        afterSaveAction: ((WorkflowDocument) -> Unit)? = null,
    ): Boolean {
        val missing = inspectMissingSecrets(doc)
        if (missing.isEmpty()) return false
        pendingTokenPrompt.value = TokenPromptState(
            doc = doc,
            missing = missing,
            afterSaveAction = afterSaveAction,
        )
        return true
    }

    private fun openTokensDialogForWorkflow(doc: WorkflowDocument) {
        val missing = inspectMissingSecrets(doc).associateBy { it.varName }.toMutableMap()
        doc.variables.forEach { (k, v) ->
            if (v.secret && !missing.containsKey(k)) {
                missing[k] = MissingSecretReq(
                    varName = k,
                    description = v.description.ifBlank { "Secret variable (saved locally on device)" },
                    isTelegramToken = k.contains("telegram") || k.contains("bot_token"),
                    nodeIds = emptyList(),
                )
            }
        }
        if (doc.nodes.any { it.typeId.contains("telegram") } && !missing.containsKey("telegram_bot_token")) {
            missing["telegram_bot_token"] = MissingSecretReq(
                varName = "telegram_bot_token",
                description = "Telegram bot token from @BotFather",
                isTelegramToken = true,
                nodeIds = doc.nodes.filter { it.typeId.contains("telegram") }.map { it.id },
            )
        }
        if (missing.isEmpty()) {
            missing["telegram_bot_token"] = MissingSecretReq(
                varName = "telegram_bot_token",
                description = "Add or update a secret token variable for this workflow",
                isTelegramToken = true,
                nodeIds = emptyList(),
            )
        }
        pendingTokenPrompt.value = TokenPromptState(
            doc = doc,
            missing = missing.values.toList(),
        )
    }

    private fun launchWorkflowWithTokenCheck(doc: WorkflowDocument) {
        if (promptMissingTokensIfAny(doc) { savedDoc -> launchWorkflowWithTokenCheck(savedDoc) }) {
            return
        }
        ensureNotifIfNeeded(doc)
        app.runner.launch(doc, triggerKind = "manual")
    }

    private fun startTelegramListenerWithCheck() {
        ensureForegroundNotifPermission()
        val tgFlows = app.workspaceStorage.listFlows()
            .map { it.document }
            .filter { it.enabled && it.nodes.any { n -> n.typeId == "trigger.telegram_message" } }

        if (tgFlows.isEmpty()) {
            Toast.makeText(this, "Enable at least one Telegram Bot workflow first.", Toast.LENGTH_LONG).show()
            return
        }

        val ready = tgFlows.filter { TelegramPoller.resolveWorkflowToken(it, app.preferences).isNotEmpty() }
        val missing = tgFlows.filter { TelegramPoller.resolveWorkflowToken(it, app.preferences).isEmpty() }

        if (ready.isEmpty() && missing.isNotEmpty()) {
            val target = missing.first()
            if (!promptMissingTokensIfAny(target) { _ -> startTelegramListenerWithCheck() }) {
                openTokensDialogForWorkflow(target)
            }
            return
        }

        TelegramBotService.startOrSync(this)
    }

    private fun ensureForegroundNotifPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun ensureNotifIfNeeded(doc: WorkflowDocument) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            doc.nodes.any { it.typeId == "android.notification" }
        ) {
            ensureForegroundNotifPermission()
        }
    }
}
