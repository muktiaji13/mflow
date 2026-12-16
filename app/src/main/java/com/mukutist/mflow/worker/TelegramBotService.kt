package com.mukutist.mflow.worker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mukutist.mflow.MFlowApp
import com.mukutist.mflow.MainActivity
import com.mukutist.mflow.R
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.storage.AppPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlin.coroutines.coroutineContext

data class BotListenerState(
    val isRunning: Boolean = false,
    val activeBotCount: Int = 0,
    val skippedMissingTokenCount: Int = 0,
    val lastError: String? = null,
)

class TelegramBotService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val poller = TelegramPoller()
    private val activeTokenJobs = mutableMapOf<String, Job>()
    private val activeJobsLock = Any()
    private val groupedWorkflowsLock = Any()
    private var workflowsByTokenHash: Map<String, Pair<String, List<WorkflowDocument>>> = emptyMap()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildNotification("Syncing Telegram bot listener..."))
        when (intent?.action) {
            ACTION_STOP -> {
                stopAllAndExit()
                return START_NOT_STICKY
            }
            ACTION_START, ACTION_SYNC -> {
                serviceScope.launch { syncListenersAsync() }
                return START_NOT_STICKY
            }
            else -> {
                stopAllAndExit()
                return START_NOT_STICKY
            }
        }
    }

    private fun syncListenersAsync() {
        val app = application as MFlowApp
        val prefs = app.preferences
        val allFlows = runCatching { app.workspaceStorage.listFlows().map { it.document } }
            .getOrDefault(emptyList())

        val enabledTelegramFlows = allFlows.filter { doc ->
            doc.enabled && doc.nodes.any { it.typeId == "trigger.telegram_message" }
        }

        var missingCount = 0
        val grouped = linkedMapOf<String, Pair<String, MutableList<WorkflowDocument>>>()
        for (doc in enabledTelegramFlows) {
            val token = TelegramPoller.resolveWorkflowToken(doc, prefs)
            if (token.isEmpty()) {
                missingCount++
                continue
            }
            val hash = TelegramPoller.tokenHash(token)
            val entry = grouped.getOrPut(hash) { token to mutableListOf() }
            entry.second.add(doc)
        }

        if (grouped.isEmpty()) {
            stopAllAndExit(skippedMissingTokenCount = missingCount)
            return
        }

        prefs.telegramBotListeningEnabled = true
        val activeFlowCount = grouped.values.sumOf { it.second.size }
        synchronized(groupedWorkflowsLock) {
            workflowsByTokenHash = grouped.mapValues { (_, v) -> v.first to v.second.toList() }
        }

        val currentStatusText = if (missingCount > 0) {
            "Listening $activeFlowCount bot flow ($missingCount need token)"
        } else {
            "Listening $activeFlowCount Telegram bot flow${if (activeFlowCount == 1) "" else "s"}"
        }
        startForegroundCompat(buildNotification(currentStatusText))
        _listenerState.value = BotListenerState(
            isRunning = true,
            activeBotCount = activeFlowCount,
            skippedMissingTokenCount = missingCount,
            lastError = null,
        )

        val desiredHashes = grouped.keys.toSet()
        synchronized(activeJobsLock) {
            val stale = activeTokenJobs.keys.filter { it !in desiredHashes }
            for (h in stale) {
                activeTokenJobs.remove(h)?.cancel()
            }
            for (hash in desiredHashes) {
                if (activeTokenJobs[hash]?.isActive == true) continue
                activeTokenJobs[hash] = serviceScope.launch {
                    runTokenLoop(hash)
                }
            }
        }
    }

    private suspend fun runTokenLoop(tokenHash: String) {
        val app = application as MFlowApp
        var errStreak = 0

        while (serviceScope.isActive) {
            val pair = synchronized(groupedWorkflowsLock) { workflowsByTokenHash[tokenHash] }
                ?: break
            val token = pair.first
            val storedOffset = app.preferences.getTelegramOffset(tokenHash)

            val res = poller.pollBatchCancellable(
                token = token,
                currentOffset = storedOffset,
                timeoutSecs = 25,
            )
            coroutineContext.ensureActive()

            if (storedOffset == null && res.error == null && res.nextOffset != null) {
                app.preferences.setTelegramOffset(tokenHash, res.nextOffset)
            }

            if (res.error != null) {
                errStreak = (errStreak + 1).coerceAtMost(5)
                _listenerState.value = _listenerState.value.copy(lastError = res.error)
                delay((2_000L shl (errStreak - 1)).coerceAtMost(60_000L))
                continue
            }

            if (errStreak > 0) {
                errStreak = 0
                if (_listenerState.value.lastError != null) {
                    _listenerState.value = _listenerState.value.copy(lastError = null)
                }
            }

            val liveDocs = synchronized(groupedWorkflowsLock) {
                workflowsByTokenHash[tokenHash]?.second
            } ?: break

            for (evt in res.events) {
                coroutineContext.ensureActive()
                val msgText = (evt.payloadJson["text"] as? JsonPrimitive)?.content.orEmpty()
                val chatId = (evt.payloadJson["chat_id"] as? JsonPrimitive)?.content.orEmpty()
                for (doc in liveDocs) {
                    coroutineContext.ensureActive()
                    val trig = doc.nodes.firstOrNull { it.typeId == "trigger.telegram_message" } ?: continue
                    val cmdFilter = (trig.params["command_filter"] as? JsonPrimitive)?.content.orEmpty()
                    val allowedChats = (trig.params["allowed_chat_ids"] as? JsonPrimitive)?.content.orEmpty()
                    if (!TelegramPoller.matchesFilters(cmdFilter, allowedChats, msgText, chatId)) {
                        continue
                    }
                    try {
                        app.runner.runBlockingSuspend(
                            doc = doc,
                            triggerKind = "telegram_message",
                            triggerPayloadJson = evt.payloadJson,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        _listenerState.value = _listenerState.value.copy(
                            lastError = t.message ?: "Telegram flow execution failed",
                        )
                    }
                }
                app.preferences.setTelegramOffset(tokenHash, evt.updateId + 1L)
            }
            if (res.events.isEmpty() && res.nextOffset != null && res.nextOffset != storedOffset) {
                app.preferences.setTelegramOffset(tokenHash, res.nextOffset)
            }
        }
    }

    private fun stopAllAndExit(skippedMissingTokenCount: Int = 0) {
        synchronized(activeJobsLock) {
            activeTokenJobs.values.forEach { it.cancel() }
            activeTokenJobs.clear()
        }
        val app = application as MFlowApp
        app.preferences.telegramBotListeningEnabled = false
        _listenerState.value = BotListenerState(
            isRunning = false,
            activeBotCount = 0,
            skippedMissingTokenCount = skippedMissingTokenCount,
            lastError = null,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Telegram Bot Listener",
                NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, TelegramBotService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("MFlow Telegram Listener")
            .setContentText(statusText)
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        _listenerState.value = _listenerState.value.copy(isRunning = false)
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "mflow_telegram_bot"
        const val NOTIFICATION_ID = 4102
        const val ACTION_START = "com.mukutist.mflow.action.TG_START"
        const val ACTION_STOP = "com.mukutist.mflow.action.TG_STOP"
        const val ACTION_SYNC = "com.mukutist.mflow.action.TG_SYNC"

        private val _listenerState = MutableStateFlow(BotListenerState())
        val listenerState: StateFlow<BotListenerState> = _listenerState.asStateFlow()

        fun startOrSync(context: Context) {
            val intent = Intent(context, TelegramBotService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun syncIfRunning(context: Context) {
            if (_listenerState.value.isRunning) {
                val intent = Intent(context, TelegramBotService::class.java).apply {
                    action = ACTION_SYNC
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            AppPreferences(context).telegramBotListeningEnabled = false
            _listenerState.value = BotListenerState(isRunning = false)
            context.stopService(Intent(context, TelegramBotService::class.java))
        }
    }
}
