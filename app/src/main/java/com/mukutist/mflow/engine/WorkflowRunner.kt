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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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
        triggerPayloadJson: JsonObject? = null,
    ): Job {
        activeJob?.cancel()
        val job = scope.launch {
            runBlockingSuspend(doc, triggerKind, sharedTriggerText, triggerPayloadJson)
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
        triggerPayloadJson: JsonObject? = null,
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
        val effectiveSettings = doc.settings.copy(
            httpsOnly = doc.settings.httpsOnly || (preferences?.httpsOnlyDefault == true),
        )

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
        for (extraKey in preferences?.listWorkflowSecretKeys(doc.id).orEmpty()) {
            if (!runtimeVars.containsKey(extraKey)) {
                val secVal = preferences?.getWorkflowSecret(doc.id, extraKey).orEmpty()
                if (secVal.isNotEmpty()) {
                    runtimeVars[extraKey] = JsonPrimitive(secVal)
                    secretValues.add(secVal)
                }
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
            if (node.typeId == "notify.webhook") {
                val hookToken = (node.params["secret_token"] as? JsonPrimitive)?.content.orEmpty()
                if (hookToken.isNotEmpty() && !hookToken.contains("{{")) {
                    secretValues.add(hookToken)
                }
            }
            if (node.typeId.contains("telegram")) {
                val botToken = (node.params["bot_token"] as? JsonPrimitive)?.content.orEmpty()
                if (botToken.isNotEmpty() && !botToken.contains("{{")) {
                    secretValues.add(botToken)
                }
            }
        }

        val nodeOutputs = mutableMapOf<String, JsonObject>()
        var lastOutput: JsonObject = buildJsonObject {}
        val matchingEntries = doc.nodes
            .filter { it.id in plan.entryNodes && it.typeId == "trigger.$triggerKind" }
            .map { it.id }
        val activeNodes = (if (matchingEntries.isNotEmpty()) matchingEntries else plan.entryNodes).toMutableSet()
        val requiredPortsByNode = doc.connections
            .filter { it.fromPort != "error" }
            .groupBy { it.toNode }
            .mapValues { (_, list) -> list.map { it.toPort }.toSet() }
        val activatedPortsByNode = mutableMapOf<String, MutableSet<String>>()
        val loopHandledNodes = mutableSetOf<String>()
        var overallStatus = "SUCCESS"

        fun isNodeActivated(node: com.mukutist.mflow.model.NodeInstance): Boolean {
            if (node.id !in activeNodes) return false
            if (node.typeId.startsWith("trigger.")) return true
            val required = requiredPortsByNode[node.id].orEmpty()
            return required.isEmpty() || (activatedPortsByNode[node.id]?.containsAll(required) == true)
        }

        suspend fun runSingleNode(node: com.mukutist.mflow.model.NodeInstance): NodeExecutionOutcome? {
            nodeStates[node.id] = NodeRunState.RUNNING
            emitProgress(isRunning = true, status = "RUNNING")

            val stepStart = System.currentTimeMillis()
            val ctxJson = buildJsonObject {
                nodeOutputs.forEach { (k, v) -> put(k, v) }
                put("prev", lastOutput)
                put("vars", JsonObject(runtimeVars))
            }
            val wiredInputs = buildJsonObject {
                for (conn in doc.connections) {
                    if (conn.toNode == node.id) {
                        val srcOut = nodeOutputs[conn.fromNode] ?: continue
                        val valEl = srcOut[conn.fromPort] ?: srcOut["output"] ?: continue
                        put(conn.toPort, valEl)
                    }
                }
            }

            val timeoutSecs = node.timeoutSecs ?: effectiveSettings.perNodeTimeoutSecs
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
                            settings = effectiveSettings,
                            sharedTriggerText = sharedTriggerText,
                            triggerPayloadJson = triggerPayloadJson,
                            wiredInputs = wiredInputs,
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
            return if (outcome != null && lastErr == null) {
                nodeOutputs[node.id] = outcome.output
                lastOutput = outcome.output
                nodeStates[node.id] = NodeRunState.SUCCESS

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
                outcome
            } else {
                val errMsg = redactPlainText(lastErr?.message ?: "Node execution error", secretValues)
                val errorEdges = plan.outgoingEdges[node.id].orEmpty().filter { it.fromPort == "error" }
                val errObj = buildJsonObject {
                    put("error", errMsg)
                    put("node_id", node.id)
                    put("output", errMsg)
                }
                nodeOutputs[node.id] = errObj
                lastOutput = errObj
                nodeStates[node.id] = NodeRunState.FAILED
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
                for (edge in errorEdges) {
                    activeNodes.add(edge.toNode)
                    activatedPortsByNode.getOrPut(edge.toNode) { mutableSetOf() }.add(edge.toPort)
                }
                if (!node.continueOnError && errorEdges.isEmpty()) {
                    overallStatus = "FAILED"
                }
                null
            }
        }

        try {
            for (nodeId in plan.orderedNodes) {
                if (overallStatus == "FAILED") break
                if (nodeId in loopHandledNodes) continue
                val node = nodeMap[nodeId] ?: continue
                if (!isNodeActivated(node)) {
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

                val outcome = runSingleNode(node)
                if (outcome == null) {
                    if (overallStatus == "FAILED") break
                    emitProgress(isRunning = true, status = "RUNNING")
                    continue
                }

                if (node.typeId == "logic.for_each") {
                    val allEdges = plan.outgoingEdges[nodeId].orEmpty()
                    val itemEdges = allEdges.filter { it.fromPort == "item" }
                    val doneEdges = allEdges.filter { it.fromPort == "done" }
                    if (itemEdges.isNotEmpty()) {
                        val doneReachable = collectReachableNodes(
                            doneEdges.map { it.toNode },
                            plan.outgoingEdges,
                            emptySet(),
                        )
                        val bodySet = collectReachableNodes(
                            itemEdges.map { it.toNode },
                            plan.outgoingEdges,
                            doneReachable,
                        )
                        val loopBody = plan.orderedNodes.filter { it in bodySet }
                        loopHandledNodes.addAll(loopBody)

                        val items = (outcome.output["items"] as? JsonArray)?.toList().orEmpty()
                        if (items.isEmpty()) {
                            for (bodyId in loopBody) {
                                nodeMap[bodyId]?.let { bn ->
                                    nodeStates[bodyId] = NodeRunState.SKIPPED
                                    logs.add(
                                        NodeExecutionLog(
                                            nodeId = bn.id,
                                            nodeName = bn.name,
                                            typeId = bn.typeId,
                                            state = NodeRunState.SKIPPED,
                                            durationMs = 0L,
                                            outputPreview = "ForEach empty",
                                        ),
                                    )
                                }
                            }
                        } else {
                            val baseLoopOut = outcome.output.toMutableMap()
                            for ((idx, itemElem) in items.withIndex()) {
                                val iterOut = baseLoopOut.toMutableMap().apply {
                                    put("item", itemElem)
                                    put("index", JsonPrimitive(idx))
                                    put("output", JsonPrimitive(displayElem(itemElem)))
                                }
                                val iterObj = JsonObject(iterOut)
                                nodeOutputs[nodeId] = iterObj
                                lastOutput = iterObj

                                val iterActive = mutableSetOf<String>()
                                val iterPorts = mutableMapOf<String, MutableSet<String>>()
                                for (edge in itemEdges) {
                                    iterActive.add(edge.toNode)
                                    iterPorts.getOrPut(edge.toNode) { mutableSetOf() }.add(edge.toPort)
                                }

                                for (bodyId in loopBody) {
                                    if (overallStatus == "FAILED") break
                                    val bn = nodeMap[bodyId] ?: continue
                                    val req = requiredPortsByNode[bodyId].orEmpty()
                                    val gotPorts = (iterPorts[bodyId] ?: emptySet()) +
                                        (activatedPortsByNode[bodyId] ?: emptySet())
                                    if (bodyId !in iterActive || (req.isNotEmpty() && !gotPorts.containsAll(req))) {
                                        nodeStates[bodyId] = NodeRunState.SKIPPED
                                        continue
                                    }
                                    val bodyOutcome = runSingleNode(bn) ?: continue
                                    if (!bodyOutcome.shouldStopBranch) {
                                        for (edge in plan.outgoingEdges[bodyId].orEmpty()) {
                                            if (bodyOutcome.activeOutPort == null || edge.fromPort == bodyOutcome.activeOutPort) {
                                                if (edge.toNode in bodySet) {
                                                    iterActive.add(edge.toNode)
                                                    iterPorts.getOrPut(edge.toNode) { mutableSetOf() }.add(edge.toPort)
                                                } else {
                                                    activeNodes.add(edge.toNode)
                                                    activatedPortsByNode.getOrPut(edge.toNode) { mutableSetOf() }.add(edge.toPort)
                                                }
                                            }
                                        }
                                    }
                                }
                                if (overallStatus == "FAILED") break
                            }
                        }
                        if (!outcome.shouldStopBranch) {
                            for (edge in doneEdges) {
                                activeNodes.add(edge.toNode)
                                activatedPortsByNode.getOrPut(edge.toNode) { mutableSetOf() }.add(edge.toPort)
                            }
                        }
                    } else if (!outcome.shouldStopBranch) {
                        for (edge in allEdges) {
                            if (edge.fromPort == "error") continue
                            activeNodes.add(edge.toNode)
                            activatedPortsByNode.getOrPut(edge.toNode) { mutableSetOf() }.add(edge.toPort)
                        }
                    }
                } else if (!outcome.shouldStopBranch) {
                    val edges = plan.outgoingEdges[nodeId].orEmpty()
                    for (edge in edges) {
                        if (edge.fromPort == "error") continue
                        if (outcome.activeOutPort == null || edge.fromPort == outcome.activeOutPort) {
                            activeNodes.add(edge.toNode)
                            activatedPortsByNode.getOrPut(edge.toNode) { mutableSetOf() }.add(edge.toPort)
                        }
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
        var out = AndroidNodeExecutor.maskBotTokens(text)
        for (sec in secrets) {
            if (sec.isNotEmpty()) out = out.replace(sec, "[REDACTED]")
        }
        return out
    }

    private fun collectReachableNodes(
        seeds: List<String>,
        outgoing: Map<String, List<com.mukutist.mflow.model.PlannedEdge>>,
        stopSet: Set<String>,
    ): Set<String> {
        val visited = linkedSetOf<String>()
        val queue = ArrayDeque<String>()
        for (s in seeds) {
            if (s !in stopSet && visited.add(s)) queue.addLast(s)
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (edge in outgoing[cur].orEmpty()) {
                if (edge.toNode !in stopSet && visited.add(edge.toNode)) {
                    queue.addLast(edge.toNode)
                }
            }
        }
        return visited
    }

    private fun displayElem(el: JsonElement): String = when (el) {
        is JsonNull -> ""
        is JsonPrimitive -> el.content
        else -> el.toString()
    }
}
