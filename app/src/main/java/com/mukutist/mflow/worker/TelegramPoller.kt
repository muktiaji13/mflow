package com.mukutist.mflow.worker

import com.mukutist.mflow.engine.AndroidNodeExecutor
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.storage.AppPreferences
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TelegramParsedCommand(
    val command: String,
    val args: String,
)

data class TelegramUpdateEvent(
    val updateId: Long,
    val payloadJson: JsonObject,
)

data class TelegramPollResult(
    val events: List<TelegramUpdateEvent>,
    val nextOffset: Long?,
    val error: String? = null,
)

class TelegramPoller(
    private val client: OkHttpClient = defaultClient(),
    private val apiBaseUrl: String = "https://api.telegram.org",
) {
    private val jsonParser = Json { ignoreUnknownKeys = true }

    fun pollBatch(
        token: String,
        currentOffset: Long?,
        timeoutSecs: Int = 25,
    ): TelegramPollResult = runBlocking {
        pollBatchCancellable(token, currentOffset, timeoutSecs)
    }

    suspend fun pollBatchCancellable(
        token: String,
        currentOffset: Long?,
        timeoutSecs: Int = 25,
    ): TelegramPollResult {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return TelegramPollResult(emptyList(), currentOffset, "Empty Telegram bot token")
        }

        val isInitialProbe = currentOffset == null
        val effectiveTimeout = if (isInitialProbe) 0 else timeoutSecs.coerceIn(0, 50)
        val allowedEncoded = URLEncoder.encode("""["message"]""", StandardCharsets.UTF_8.name())
        val base = apiBaseUrl.trimEnd('/')
        val url = if (isInitialProbe) {
            "$base/bot$cleanToken/getUpdates?offset=-1&limit=1&timeout=0&allowed_updates=$allowedEncoded"
        } else {
            "$base/bot$cleanToken/getUpdates?offset=$currentOffset&timeout=$effectiveTimeout&allowed_updates=$allowedEncoded"
        }

        val callTimeout = (effectiveTimeout + 10).toLong().coerceIn(10L, 70L)
        val boundedClient = client.newBuilder()
            .connectTimeout(10L, TimeUnit.SECONDS)
            .readTimeout(callTimeout, TimeUnit.SECONDS)
            .callTimeout(callTimeout + 5L, TimeUnit.SECONDS)
            .build()

        val req = Request.Builder().url(url).get().build()
        return try {
            val call = boundedClient.newCall(req)
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(
                    object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) {
                                cont.resumeWithException(e)
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            response.use { resp ->
                                val result = parseResponse(
                                    response = resp,
                                    isInitialProbe = isInitialProbe,
                                    currentOffset = currentOffset,
                                )
                                if (cont.isActive) {
                                    cont.resume(result)
                                }
                            }
                        }
                    },
                )
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (e: IOException) {
            TelegramPollResult(
                events = emptyList(),
                nextOffset = currentOffset,
                error = AndroidNodeExecutor.maskBotTokens(e.message ?: "Telegram network error"),
            )
        } catch (e: Exception) {
            TelegramPollResult(
                events = emptyList(),
                nextOffset = currentOffset,
                error = AndroidNodeExecutor.maskBotTokens(e.message ?: "Telegram poll error"),
            )
        }
    }

    private fun parseResponse(
        response: Response,
        isInitialProbe: Boolean,
        currentOffset: Long?,
    ): TelegramPollResult {
        val bodyStr = response.body?.string().orEmpty()
        val parsedObj = runCatching {
            jsonParser.parseToJsonElement(bodyStr) as? JsonObject
        }.getOrNull()
        val apiOk = parsedObj?.get("ok")?.jsonPrimitive?.booleanOrNull == true

        if (!response.isSuccessful || !apiOk) {
            val desc = parsedObj?.get("description")?.jsonPrimitive?.contentOrNull
                ?: bodyStr.take(200).ifBlank { response.message }
            return TelegramPollResult(
                events = emptyList(),
                nextOffset = currentOffset,
                error = AndroidNodeExecutor.maskBotTokens(
                    "Telegram getUpdates failed (HTTP ${response.code}): $desc",
                ),
            )
        }

        val updates = parsedObj?.get("result") as? JsonArray
            ?: return TelegramPollResult(emptyList(), if (isInitialProbe) 0L else currentOffset)

        var maxUpdateId: Long? = null
        val events = mutableListOf<TelegramUpdateEvent>()

        for (el in updates) {
            val updObj = el as? JsonObject ?: continue
            val uid = updObj["update_id"]?.jsonPrimitive?.longOrNull ?: continue
            if (maxUpdateId == null || uid > maxUpdateId) {
                maxUpdateId = uid
            }
            if (isInitialProbe) {
                continue
            }
            val msg = updObj["message"] as? JsonObject ?: continue
            val text = msg["text"]?.jsonPrimitive?.contentOrNull
                ?: msg["caption"]?.jsonPrimitive?.contentOrNull
                ?: continue
            if (text.isEmpty()) continue

            val chat = msg["chat"] as? JsonObject
            val from = msg["from"] as? JsonObject
            val chatId = chat?.get("id")?.let { rawScalar(it) } ?: continue
            val userId = from?.get("id")?.let { rawScalar(it) }.orEmpty()
            val username = from?.get("username")?.jsonPrimitive?.contentOrNull.orEmpty()
            val firstName = from?.get("first_name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val msgId = msg["message_id"]?.jsonPrimitive?.longOrNull ?: 0L
            val chatType = chat["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val date = msg["date"]?.jsonPrimitive?.longOrNull ?: 0L
            val parsedCmd = parseCommand(text)

            val payload = buildJsonObject {
                put("update_id", uid)
                put("message_id", msgId)
                put("text", text)
                put("command", parsedCmd.command)
                put("args", parsedCmd.args)
                put("chat_id", chatId)
                put("user_id", userId)
                put("username", username)
                put("first_name", firstName)
                put("chat_type", chatType)
                put("date", date)
                put("message", msg)
            }
            events.add(TelegramUpdateEvent(updateId = uid, payloadJson = payload))
        }

        val nextOff = when {
            maxUpdateId != null -> maxUpdateId + 1L
            isInitialProbe -> 0L
            else -> currentOffset
        }
        return TelegramPollResult(events = events, nextOffset = nextOff, error = null)
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        fun parseCommand(text: String): TelegramParsedCommand {
            val trimmed = text.trim()
            if (!trimmed.startsWith("/")) return TelegramParsedCommand("", "")
            val firstWs = trimmed.indexOfFirst { it.isWhitespace() }
            val head = if (firstWs == -1) trimmed else trimmed.substring(0, firstWs)
            val args = if (firstWs == -1) "" else trimmed.substring(firstWs + 1).trim()
            val normalizedCmd = head.substringBefore('@').lowercase()
            return TelegramParsedCommand(command = normalizedCmd, args = args)
        }

        fun matchesFilters(
            commandFilter: String,
            allowedChatIds: String,
            text: String,
            chatId: String,
        ): Boolean {
            val allowedList = allowedChatIds
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (allowedList.isNotEmpty() && chatId.trim() !in allowedList) {
                return false
            }

            val filters = commandFilter
                .split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
            if (filters.isEmpty()) return true

            val parsed = parseCommand(text)
            val lowerText = text.trimStart().lowercase()
            return filters.any { rule ->
                if (rule.startsWith("/")) {
                    val normRule = rule.substringBefore('@')
                    parsed.command == normRule || lowerText.startsWith("$normRule ")
                } else {
                    lowerText.startsWith(rule)
                }
            }
        }

        fun tokenHash(token: String): String {
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest(token.toByteArray(StandardCharsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }.take(24)
        }

        fun resolveWorkflowToken(doc: WorkflowDocument, prefs: AppPreferences): String {
            val trigNode = doc.nodes.firstOrNull { it.typeId == "trigger.telegram_message" }
                ?: doc.nodes.firstOrNull { it.typeId.contains("telegram") }
                ?: return ""
            val raw = (trigNode.params["bot_token"] as? JsonPrimitive)?.content?.trim().orEmpty()
            val varMatch = Regex("\\{\\{\\s*vars\\.([A-Za-z0-9_]+)\\s*\\}\\}").find(raw)
            if (varMatch != null) {
                val varName = varMatch.groupValues[1]
                val stored = prefs.getWorkflowSecret(doc.id, varName)?.trim().orEmpty()
                if (stored.isNotEmpty()) return stored
                val inline = (doc.variables[varName]?.value as? JsonPrimitive)?.content?.trim().orEmpty()
                if (inline.isNotEmpty()) return inline
                return ""
            }
            if (raw.isNotEmpty() && !raw.contains("{{")) {
                return raw
            }
            return prefs.getWorkflowSecret(doc.id, "telegram_bot_token")?.trim().orEmpty()
                .ifBlank {
                    (doc.variables["telegram_bot_token"]?.value as? JsonPrimitive)?.content?.trim().orEmpty()
                }
        }

        private fun rawScalar(el: kotlinx.serialization.json.JsonElement): String? = when (el) {
            is JsonPrimitive -> el.contentOrNull
            else -> null
        }
    }
}
