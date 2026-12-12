package com.mukutist.mflow.engine

import com.mukutist.mflow.model.NodeExecutionLog
import com.mukutist.mflow.model.NodeRunState
import com.mukutist.mflow.model.RunHistoryEntry
import com.mukutist.mflow.model.RunProgress
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.nativebridge.MFlowCoreBridge
import com.mukutist.mflow.storage.AppPreferences
import com.mukutist.mflow.storage.ExecutionHistoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

class WorkflowRunner(
    private val nodeExecutor: AndroidNodeExecutor,
    private val historyStore: ExecutionHistoryStore,
    private val preferences: AppPreferences? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _progress = MutableStateFlow(RunProgress())
    val progress: StateFlow<RunProgress> = _progress.asStateFlow()

    fun launch(
        doc: WorkflowDocument,
        triggerKind: String = "manual",
        sharedTriggerText: String? = null,
    ): Job {
        activeJob?.cancel()
        val job = scope.launch {
            runBlockingSuspend(doc, triggerKind, sharedTriggerText)
        }
        activeJob = job
        return job
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
    }

    suspend fun runBlockingSuspend(
        doc: WorkflowDocument,
        triggerKind: String = "manual",
        sharedTriggerText: String? = null,
    ): RunProgress = withContext(Dispatchers.IO) {
        val runId = "run-${UUID.randomUUID().toString().take(8)}"
        val startedAt = System.currentTimeMillis()
        val nodeStates = doc.nodes.associate { it.id to NodeRunState.IDLE }.toMutableMap()
        val logs = mutableListOf<NodeExecutionLog>()

        fun emitProgress(isRunning: Boolean, status: String, finishedAt: Long? = null): RunProgress {
            val snap = RunProgress(
                runId = runId,
                workflowId = doc.id,
                workflowName = doc.name,
                isRunning = isRunning,
                overallStatus = status,
                nodeStates = nodeStates.toMap(),
                logs = logs.toList(),
                startedAtMs = startedAt,
                finishedAtMs = finishedAt,
            )
            _progress.value = snap
            return snap
        }

        emitProgress(isRunning = true, status = "RUNNING")

        val planEnv = MFlowCoreBridge.buildExecutionPlan(doc)
        if (!planEnv.ok || planEnv.plan == null) {
            val msg = planEnv.error ?: "Workflow validation failed."
            logs.add(
                NodeExecutionLog(
                    nodeId = "validation",
                    nodeName = "Validator",
                    typeId = "validator",
                    state = NodeRunState.FAILED,
                    durationMs = 0L,
                    outputPreview = "",
                    error = msg,
                ),
            )
            val failed = emitProgress(isRunning = false, status = "FAILED", finishedAt = System.currentTimeMillis())
            persistHistory(runId, doc, triggerKind, "FAILED", startedAt, failed, emptyList())
            return@withContext failed
        }

        val plan = planEnv.plan
        val nodeMap = doc.nodes.associateBy { it.id }
        val secretValues = mutableListOf<String>()
        val runtimeVars = mutableMapOf<String, JsonElement>()

        for ((name, variable) in doc.variables) {
            val overrideSecret = if (variable.secret) {
                preferences?.getWorkflowSecret(doc.id, name)
            } else {
                null
            }
            val effectiveVal = if (!overrideSecret.isNullOrEmpty()) {
                JsonPrimitive(overrideSecret)
            } else {
                variable.value ?: JsonPrimitive("")
            }
            runtimeVars[name] = effectiveVal
            if (variable.secret && effectiveVal is JsonPrimitive && effectiveVal.content.isNotEmpty()) {
                secretValues.add(effectiveVal.content)
            }
        }
        for (node in doc.nodes) {
            if (node.typeId == "data.set_var") {
                val isSec = (node.params["secret"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
                val rawVal = (node.params["value"] as? JsonPrimitive)?.content.orEmpty()
                if (isSec && rawVal.isNotEmpty() && !rawVal.contains("{{")) {
                    secretValues.add(rawVal)
                }
            }
        }

        val nodeOutputs = mutableMapOf<String, JsonObject>()
        var lastOutput: JsonObject = buildJsonObject {}
        val activeNodes = plan.entry_nodesSet(plan.entryNodes)
        var overallStatus = "SUCCESS"

        try {
            for (nodeId in plan.orderedNodes) {
                val node = nodeMap[nodeId] ?: continue
                if (nodeId !in activeNodes) {
                    nodeStates[nodeId] = NodeRunState.SKIPPED
                    logs.add(
                        NodeExecutionLog(
                            nodeId = node.id,
                            nodeName = node.name,
                            typeId = node.typeId,
                            state = NodeRunState.SKIPPED,
                            durationMs = 0L,
                            outputPreview = "Branch skipped",
                        ),
                    )
                    emitProgress(isRunning = true, status = "RUNNING")
                    continue
                }

                nodeStates[nodeId] = NodeRunState.RUNNING
                emitProgress(isRunning = true, status = "RUNNING")

                val stepStart = System.currentTimeMillis()
                val ctxJson = buildJsonObject {
                    nodeOutputs.forEach { (k, v) -> put(k, v) }
                    put("prev", lastOutput)
                    put("vars", JsonObject(runtimeVars))
                }

                val timeoutSecs = node.timeoutSecs ?: doc.settings.perNodeTimeoutSecs
                var attempt = 0
                var outcome: NodeExecutionOutcome? = null
                var lastErr: Throwable? = null

                while (attempt <= node.retryCount) {
                    try {
                        outcome = withTimeout(timeoutSecs.coerceIn(1L, 300L) * 1000L) {
                            nodeExecutor.executeNode(
                                node = node,
                                contextJson = ctxJson,
                                variables = runtimeVars,
                                settings = doc.settings,
                                sharedTriggerText = sharedTriggerText,
                            )
                        }
                        lastErr = null
                        break
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        lastErr = t
                        attempt++
                    }
                }

                val duration = System.currentTimeMillis() - stepStart
                if (outcome != null && lastErr == null) {
                    nodeOutputs[nodeId] = outcome.output
                    lastOutput = outcome.output
                    nodeStates[nodeId] = NodeRunState.SUCCESS

                    // Track newly stored secret variable values dynamically
                    if (node.typeId == "data.set_var") {
                        val isSec = (node.params["secret"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
                        val vName = (node.params["name"] as? JsonPrimitive)?.content.orEmpty()
                        val stored = (runtimeVars[vName] as? JsonPrimitive)?.content.orEmpty()
                        if (isSec && stored.isNotEmpty()) {
                            secretValues.add(stored)
                        }
                    }

                    val redactedOut = MFlowCoreBridge.redactSecrets(outcome.output, secretValues).toString()
                    logs.add(
                        NodeExecutionLog(
                            nodeId = node.id,
                            nodeName = node.name,
                            typeId = node.typeId,
                            state = NodeRunState.SUCCESS,
                            durationMs = duration,
                            outputPreview = redactedOut.take(360),
                        ),
                    )

                    if (!outcome.shouldStopBranch) {
                        val edges = plan.outgoingEdges[nodeId].orEmpty()
                        for (edge in edges) {
                            if (outcome.activeOutPort == null || edge.fromPort == outcome.activeOutPort) {
                                activeNodes.add(edge.toNode)
                            }
                        }
                    }
                } else {
                    val errMsg = redactPlainText(lastErr?.message ?: "Node execution error", secretValues)
                    nodeStates[nodeId] = NodeRunState.FAILED
                    logs.add(
                        NodeExecutionLog(
                            nodeId = node.id,
                            nodeName = node.name,
                            typeId = node.typeId,
                            state = NodeRunState.FAILED,
                            durationMs = duration,
                            outputPreview = "",
                            error = errMsg,
                        ),
                    )
                    if (!node.continueOnError) {
                        overallStatus = "FAILED"
                        break
                    }
                }
                emitProgress(isRunning = true, status = "RUNNING")
            }
        } catch (ce: CancellationException) {
            overallStatus = "CANCELLED"
        }

        val finished = System.currentTimeMillis()
        val finalProgress = emitProgress(isRunning = false, status = overallStatus, finishedAt = finished)
        persistHistory(runId, doc, triggerKind, overallStatus, startedAt, finalProgress, secretValues)
        finalProgress
    }

    private fun persistHistory(
        runId: String,
        doc: WorkflowDocument,
        triggerKind: String,
        status: String,
        startedAt: Long,
        progress: RunProgress,
        secretValues: List<String>,
    ) {
        val summary = buildJsonObject {
            put("status", status)
            put("node_count", doc.nodes.size)
            put(
                "logs",
                buildJsonArray {
                    progress.logs.forEach { log ->
                        add(
                            buildJsonObject {
                                put("node_id", log.nodeId)
                                put("name", log.nodeName)
                                put("state", log.state.name)
                                put("duration_ms", log.durationMs)
                                put("output", log.outputPreview)
                                if (log.error != null) put("error", log.error)
                            },
                        )
                    }
                },
            )
        }
        historyStore.recordRun(
            RunHistoryEntry(
                runId = runId,
                workflowId = doc.id,
                workflowName = doc.name,
                triggerKind = triggerKind,
                status = status,
                startedAtMs = startedAt,
                durationMs = (progress.finishedAtMs ?: System.currentTimeMillis()) - startedAt,
                summaryJson = summary.toString(),
            ),
            secretValues = secretValues,
        )
    }

    private fun redactPlainText(text: String, secrets: List<String>): String {
        var out = text
        for (sec in secrets) {
            if (sec.isNotEmpty()) out = out.replace(sec, "[REDACTED]")
        }
        return out
    }

    private fun com.mukutist.mflow.model.ExecutionPlan.entry_nodesSet(items: List<String>): MutableSet<String> =
        items.toMutableSet()
}
