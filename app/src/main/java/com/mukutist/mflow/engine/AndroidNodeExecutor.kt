package com.mukutist.mflow.engine

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mukutist.mflow.R
import com.mukutist.mflow.model.ExecutionSettings
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.nativebridge.MFlowCoreBridge
import com.mukutist.mflow.storage.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

data class NodeExecutionOutcome(
    val output: JsonObject,
    val activeOutPort: String? = null,
    val shouldStopBranch: Boolean = false,
)

class AndroidNodeExecutor(
    private val context: Context,
    private val workspace: WorkspaceStorage,
    private val httpExecutor: HttpExecutor = HttpExecutor(),
) {
    private val notifCounter = AtomicInteger(1000)

    suspend fun executeNode(
        node: NodeInstance,
        contextJson: JsonObject,
        variables: MutableMap<String, JsonElement>,
        settings: ExecutionSettings,
        sharedTriggerText: String?,
    ): NodeExecutionOutcome {
        val canonicalType = when (node.typeId) {
            "file.list" -> "file.list_dir"
            "file.read_text" -> "file.read"
            "file.write_text" -> "file.write"
            "data.json_extract" -> "data.object_op"
            "data.template" -> "data.text_transform"
            else -> node.typeId
        }

        return when (canonicalType) {
            "trigger.manual" -> {
                val payload = resolveParamString(node, "payload", contextJson)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("trigger", true)
                        put("payload", payload)
                        put("output", payload)
                    },
                )
            }
            "trigger.schedule" -> {
                val mode = resolveParamString(node, "mode", contextJson).ifBlank { "interval" }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("trigger", true)
                        put("mode", mode)
                        put("output", "scheduled:$mode")
                    },
                )
            }
            "trigger.share_in" -> {
                val text = sharedTriggerText ?: resolveParamString(node, "fallback_text", contextJson)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("trigger", true)
                        put("shared_text", text)
                        put("output", text)
                    },
                )
            }
            "file.list_dir" -> {
                val dirPath = resolveParamString(node, "path", contextJson)
                val entries = workspace.listDir(dirPath)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put(
                            "entries",
                            buildJsonArray {
                                entries.forEach { entry ->
                                    add(
                                        buildJsonObject {
                                            put("name", entry.name)
                                            put("path", entry.relativePath)
                                            put("is_dir", entry.isDirectory)
                                            put("size", entry.sizeBytes)
                                        },
                                    )
                                }
                            },
                        )
                        put("count", entries.size)
                        put("output", entries.joinToString("\n") { it.relativePath })
                    },
                )
            }
            "file.read" -> {
                val path = resolveParamString(node, "path", contextJson)
                val content = workspace.readText(path)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("content", content)
                        put("output", content)
                    },
                )
            }
            "file.write" -> {
                val path = resolveParamString(node, "path", contextJson)
                val content = resolveParamString(node, "content", contextJson)
                val append = node.params["append"]?.jsonPrimitive?.booleanOrNull ?: false
                val written = workspace.writeText(path, content, append)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("path", written)
                        put("output", written)
                    },
                )
            }
            "file.copy" -> {
                val src = resolveParamString(node, "source", contextJson)
                val dst = resolveParamString(node, "destination", contextJson)
                val copied = workspace.copyFile(src, dst)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("path", copied)
                        put("output", copied)
                    },
                )
            }
            "file.delete" -> {
                val path = resolveParamString(node, "path", contextJson)
                val confirm = node.params["confirm_delete"]?.jsonPrimitive?.booleanOrNull ?: false
                val deleted = workspace.deleteFile(path, confirm)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("deleted", deleted)
                        put("output", deleted.toString())
                    },
                )
            }
            "file.hash" -> {
                val path = resolveParamString(node, "path", contextJson)
                val bytes = workspace.readBytes(path)
                val hash = MessageDigest.getInstance("SHA-256")
                    .digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("sha256", hash)
                        put("output", hash)
                    },
                )
            }
            "http.request" -> {
                val method = resolveParamString(node, "method", contextJson).ifBlank { "GET" }
                val url = resolveParamString(node, "url", contextJson)
                val headers = resolveParamString(node, "headers", contextJson)
                val body = resolveParamString(node, "body", contextJson)
                val timeout = node.params["timeout_secs"]?.jsonPrimitive?.longOrNull
                    ?: settings.perNodeTimeoutSecs
                val res = httpExecutor.executeRequest(
                    method = method,
                    url = url,
                    headersJson = headers,
                    bodyText = body,
                    timeoutSecs = timeout,
                    httpsOnly = settings.httpsOnly,
                )
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("status", res.statusCode)
                        put("body", res.bodyText)
                        put("json", res.parsedJson ?: JsonNull)
                        put("final_url", res.finalUrl)
                        put("output", res.bodyText)
                    },
                )
            }
            "http.download" -> {
                val url = resolveParamString(node, "url", contextJson)
                val path = resolveParamString(node, "path", contextJson)
                val timeout = node.params["timeout_secs"]?.jsonPrimitive?.longOrNull
                    ?: settings.perNodeTimeoutSecs
                val dl = httpExecutor.downloadToWorkspace(
                    url = url,
                    destRelativePath = path,
                    workspace = workspace,
                    timeoutSecs = timeout,
                    httpsOnly = settings.httpsOnly,
                    maxDownloadBytes = settings.maxDownloadBytes,
                )
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("path", dl.savedPath)
                        put("bytes", dl.bytesWritten)
                        put("status", dl.statusCode)
                        put("output", dl.savedPath)
                    },
                )
            }
            "notify.webhook" -> {
                val url = resolveParamString(node, "url", contextJson).trim()
                val preset = resolveParamString(node, "preset", contextJson)
                    .trim()
                    .lowercase()
                    .ifBlank { "custom" }
                val token = resolveParamString(node, "secret_token", contextJson).trim()
                val message = resolveParamString(node, "message", contextJson)
                val extraRaw = resolveParamString(node, "extra_json", contextJson).trim().ifBlank { "{}" }
                val extraObj = runCatching { Json.parseToJsonElement(extraRaw) as? JsonObject }.getOrNull()
                val payloadMap = linkedMapOf<String, JsonElement>()
                when (preset) {
                    "discord" -> payloadMap["content"] = JsonPrimitive(message)
                    "slack", "telegram" -> payloadMap["text"] = JsonPrimitive(message)
                    "ntfy" -> {
                        payloadMap["message"] = JsonPrimitive(message)
                        payloadMap["title"] = JsonPrimitive("MFlow")
                    }
                    else -> payloadMap["message"] = JsonPrimitive(message)
                }
                extraObj?.forEach { (k, v) -> payloadMap[k] = v }
                val headersMap = linkedMapOf<String, JsonElement>(
                    "Content-Type" to JsonPrimitive("application/json"),
                )
                if (token.isNotEmpty()) {
                    headersMap["Authorization"] = JsonPrimitive("Bearer $token")
                }
                val timeout = node.params["timeout_secs"]?.jsonPrimitive?.longOrNull
                    ?: settings.perNodeTimeoutSecs
                val res = httpExecutor.executeRequest(
                    method = "POST",
                    url = url,
                    headersJson = JsonObject(headersMap).toString(),
                    bodyText = JsonObject(payloadMap).toString(),
                    timeoutSecs = timeout,
                    httpsOnly = settings.httpsOnly,
                )
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("status", res.statusCode)
                        put("body", res.bodyText)
                        put("output", res.bodyText)
                    },
                )
            }
            "logic.if" -> {
                val leftStr = resolveParamString(node, "left", contextJson).ifBlank {
                    contextJson["prev"]?.jsonObject?.get("output")?.let { displayElement(it) } ?: ""
                }
                val op = resolveParamString(node, "operator", contextJson).ifBlank { "equals" }
                val rightStr = resolveParamString(node, "right", contextJson)
                val matched = MFlowCoreBridge.compareValues(
                    JsonPrimitive(leftStr),
                    op,
                    JsonPrimitive(rightStr),
                )
                val port = if (matched) "true_out" else "false_out"
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("matched", matched)
                        put("branch", port)
                        put("output", matched.toString())
                    },
                    activeOutPort = port,
                )
            }
            "logic.switch" -> {
                val value = resolveParamString(node, "expression", contextJson)
                val case1 = resolveParamString(node, "case_1_value", contextJson)
                val case2 = resolveParamString(node, "case_2_value", contextJson)
                val branch = when {
                    case1.isNotEmpty() && value == case1 -> "case_1"
                    case2.isNotEmpty() && value == case2 -> "case_2"
                    else -> "default"
                }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("branch", branch)
                        put("value", value)
                        put("output", value)
                    },
                    activeOutPort = branch,
                )
            }
            "logic.delay" -> {
                val rawMs = node.params["delay_ms"]?.jsonPrimitive?.longOrNull ?: 0L
                val bounded = rawMs.coerceIn(0L, 60_000L)
                delay(bounded)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("delayed_ms", bounded)
                        put("output", bounded.toString())
                    },
                )
            }
            "logic.for_each" -> {
                val expr = resolveParamString(node, "items_expr", contextJson)
                val arr = runCatching { Json.parseToJsonElement(expr) as? JsonArray }.getOrNull()
                    ?: (contextJson["prev"]?.jsonObject?.get("json") as? JsonArray)
                    ?: buildJsonArray {}
                val limit = settings.maxLoopIterations.coerceIn(1, 50_000)
                val truncated = arr.size > limit
                val sliced = arr.take(limit)
                val first = sliced.firstOrNull() ?: JsonNull
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("count", sliced.size)
                        put("truncated", truncated)
                        put("item", first)
                        put("items", JsonArray(sliced))
                        put("output", sliced.size.toString())
                    },
                )
            }
            "logic.stop" -> {
                val reason = resolveParamString(node, "reason", contextJson).ifBlank { "Stopped" }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("stopped", true)
                        put("reason", reason)
                        put("output", reason)
                    },
                    shouldStopBranch = true,
                )
            }
            "data.variable" -> {
                val name = resolveParamString(node, "name", contextJson)
                val defaultVal = resolveParamString(node, "default_value", contextJson)
                val current = variables[name] ?: JsonPrimitive(defaultVal)
                if (name.isNotBlank() && name !in variables) {
                    variables[name] = current
                }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("value", current)
                        put("output", displayElement(current))
                    },
                )
            }
            "data.set_var" -> {
                val name = resolveParamString(node, "name", contextJson)
                val valStr = resolveParamString(node, "value", contextJson)
                if (name.isNotBlank()) {
                    variables[name] = JsonPrimitive(valStr)
                }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("name", name)
                        put("value", valStr)
                        put("output", valStr)
                    },
                )
            }
            "data.get_var" -> {
                val name = resolveParamString(node, "name", contextJson)
                val found = variables[name] ?: JsonNull
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("value", found)
                        put("output", displayElement(found))
                    },
                )
            }
            "data.json_parse" -> {
                val raw = resolveParamString(node, "input", contextJson)
                val env = MFlowCoreBridge.jsonParse(raw)
                require(env.ok && env.result != null) { env.error ?: "Invalid JSON input." }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("json", env.result)
                        put("output", env.result.toString())
                    },
                )
            }
            "data.object_op" -> {
                val sourceRaw = resolveParamString(node, "source", contextJson)
                val path = resolveParamString(node, "path", contextJson)
                val sourceElem = runCatching { Json.parseToJsonElement(sourceRaw) }.getOrNull()
                    ?: contextJson["prev"]?.jsonObject?.get("json")
                    ?: JsonNull
                val extracted = MFlowCoreBridge.jsonExtract(sourceElem, path) ?: JsonNull
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("value", extracted)
                        put("output", displayElement(extracted))
                    },
                )
            }
            "data.text_transform" -> {
                val op = resolveParamString(node, "op", contextJson).ifBlank { "template" }
                val raw = resolveParamString(node, "template", contextJson)
                val out = when (op) {
                    "trim" -> raw.trim()
                    "upper" -> raw.uppercase()
                    "lower" -> raw.lowercase()
                    else -> raw
                }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("out", out)
                        put("output", out)
                    },
                )
            }
            "data.regex" -> {
                val input = resolveParamString(node, "input", contextJson)
                val pattern = resolveParamString(node, "pattern", contextJson)
                val replacement = resolveParamString(node, "replacement", contextJson).ifEmpty { null }
                val env = MFlowCoreBridge.regexMatch(input, pattern, replacement)
                require(env.ok && env.result != null) { env.error ?: "Regex evaluation failed." }
                val obj = env.result.jsonObject
                val matched = obj["matched"]?.jsonPrimitive?.booleanOrNull ?: false
                val outputStr = obj["replaced"]?.jsonPrimitive?.content
                    ?: obj["captures"]?.let { elem ->
                        (elem as? JsonArray)?.getOrNull(1)?.jsonPrimitive?.content
                    }
                    ?: obj["match_text"]?.jsonPrimitive?.content
                    ?: ""
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("matched", matched)
                        put("out", outputStr)
                        put("output", outputStr)
                    },
                )
            }
            "android.notification" -> {
                val title = resolveParamString(node, "title", contextJson).ifBlank { "MFlow" }
                val body = resolveParamString(node, "body", contextJson)
                val sent = postNotification(title, body)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("sent", sent)
                        put("title", title)
                        put("output", if (sent) "Notification posted" else "Notification permission missing")
                    },
                )
            }
            "android.toast" -> {
                val msg = resolveParamString(node, "message", contextJson)
                withContext(Dispatchers.Main) {
                    runCatching {
                        Toast.makeText(context.applicationContext, msg, Toast.LENGTH_SHORT).show()
                    }
                }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("out", msg)
                        put("output", msg)
                    },
                )
            }
            "android.clipboard_write" -> {
                val text = resolveParamString(node, "text", contextJson)
                val copied = withContext(Dispatchers.Main) {
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("MFlow", text))
                        true
                    }.getOrDefault(false)
                }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("copied", copied)
                        put("output", text)
                    },
                )
            }
            "android.clipboard_read" -> {
                val text = withContext(Dispatchers.Main) {
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() ?: ""
                    }.getOrDefault("")
                }
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("text", text)
                        put("output", text)
                    },
                )
            }
            "android.open_url" -> {
                val rawUrl = resolveParamString(node, "url", contextJson).trim()
                val parsed = runCatching { Uri.parse(rawUrl) }.getOrNull()
                val scheme = parsed?.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") {
                    throw SecurityException("Blocked non-HTTP(S) URI in android.open_url: $rawUrl")
                }
                val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("opened", true)
                        put("url", rawUrl)
                        put("output", rawUrl)
                    },
                )
            }
            "android.share_text" -> {
                val text = resolveParamString(node, "text", contextJson)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                val chooser = Intent.createChooser(sendIntent, "Share via MFlow").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("shared", true)
                        put("output", text)
                    },
                )
            }
            "android.device_info" -> {
                val info = collectDeviceInfo()
                val battery = info["battery_pct"]?.jsonPrimitive?.intOrNull ?: -1
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("info", info)
                        put("battery_pct", battery)
                        put("output", info.toString())
                    },
                )
            }
            "android.send_intent" -> {
                val actionType = resolveParamString(node, "action", contextJson)
                    .trim()
                    .uppercase()
                    .ifBlank { "VIEW" }
                val customAction = resolveParamString(node, "custom_action", contextJson).trim()
                val targetUri = resolveParamString(node, "target_uri", contextJson).trim()
                val targetPkg = resolveParamString(node, "target_package", contextJson).trim()
                val mimeType = resolveParamString(node, "mime_type", contextJson).trim()
                val extrasRaw = resolveParamString(node, "extras_json", contextJson).trim().ifBlank { "{}" }

                val parsedUri = if (targetUri.isNotEmpty()) Uri.parse(targetUri) else null
                val scheme = parsedUri?.scheme?.lowercase()
                if (scheme in setOf("file", "javascript", "content", "android.resource")) {
                    throw SecurityException("Blocked unsafe URI scheme in android.send_intent: $scheme")
                }

                val intent = when (actionType) {
                    "SEND" -> Intent(Intent.ACTION_SEND).apply {
                        type = mimeType.ifBlank { "text/plain" }
                        if (targetUri.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, targetUri)
                    }
                    "CUSTOM" -> {
                        require(customAction.isNotEmpty()) {
                            "custom_action must not be empty when action=CUSTOM"
                        }
                        Intent(customAction)
                    }
                    else -> Intent(Intent.ACTION_VIEW)
                }
                if (actionType != "SEND" && parsedUri != null) {
                    if (mimeType.isNotEmpty()) {
                        intent.setDataAndType(parsedUri, mimeType)
                    } else {
                        intent.data = parsedUri
                    }
                }
                if (targetPkg.isNotEmpty()) {
                    intent.setPackage(targetPkg)
                }
                val extrasObj = runCatching { Json.parseToJsonElement(extrasRaw) as? JsonObject }.getOrNull()
                extrasObj?.forEach { (k, v) ->
                    if (v is JsonPrimitive) {
                        when {
                            v.booleanOrNull != null -> intent.putExtra(k, v.booleanOrNull!!)
                            v.longOrNull != null -> intent.putExtra(k, v.longOrNull!!)
                            else -> intent.putExtra(k, v.content)
                        }
                    }
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                NodeExecutionOutcome(
                    output = buildJsonObject {
                        put("launched", true)
                        put("uri", targetUri)
                        put("output", targetUri.ifEmpty { actionType })
                    },
                )
            }
            else -> throw UnsupportedOperationException("Unsupported node type: ${node.typeId}")
        }
    }

    private fun resolveParamString(
        node: NodeInstance,
        key: String,
        contextJson: JsonObject,
    ): String {
        val raw = node.params[key]?.let { displayElement(it) } ?: ""
        return if (raw.contains("{{")) {
            MFlowCoreBridge.renderTemplate(raw, contextJson)
        } else {
            raw
        }
    }

    private fun postNotification(title: String, body: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MFlow Automations",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        manager.notify(notifCounter.incrementAndGet(), notification)
        return true
    }

    private fun collectDeviceInfo(): JsonObject {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val charging = bm?.isCharging ?: false

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val netCaps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val networkType = when {
            netCaps == null -> "offline"
            netCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            netCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            netCaps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }

        return buildJsonObject {
            put("battery_pct", pct)
            put("charging", charging)
            put("network", networkType)
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("android_release", Build.VERSION.RELEASE)
            put("sdk_int", Build.VERSION.SDK_INT)
        }
    }

    private fun displayElement(el: JsonElement): String = when (el) {
        is JsonNull -> ""
        is JsonPrimitive -> el.content
        else -> el.toString()
    }

    companion object {
        const val CHANNEL_ID = "mflow_automation"
    }
}
