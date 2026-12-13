package com.mukutist.mflow.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mukutist.mflow.engine.AndroidNodeExecutor
import com.mukutist.mflow.engine.WorkflowRunner
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.storage.AppPreferences
import com.mukutist.mflow.storage.ExecutionHistoryStore
import com.mukutist.mflow.storage.WorkspaceStorage
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.TimeUnit

class ScheduledFlowWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val workflowId = inputData.getString(KEY_WORKFLOW_ID) ?: return Result.failure()
        val prefs = AppPreferences(applicationContext)
        val workspace = WorkspaceStorage(applicationContext, prefs)
        val historyStore = ExecutionHistoryStore(applicationContext)
        val executor = AndroidNodeExecutor(applicationContext, workspace)
        val runner = WorkflowRunner(executor, historyStore, prefs)

        return try {
            val doc = workspace.listFlows().firstOrNull { it.document.id == workflowId }?.document
                ?: return Result.failure()

            if (!doc.enabled) {
                return Result.success()
            }

            val result = runner.runBlockingSuspend(doc, triggerKind = "schedule")
            if (result.overallStatus == "SUCCESS") {
                Result.success()
            } else {
                Result.failure()
            }
        } finally {
            historyStore.close()
        }
    }

    companion object {
        const val KEY_WORKFLOW_ID = "workflow_id"
        const val MIN_ANDROID_PERIODIC_SECS = 900L
    }
}

object FlowScheduler {
    fun scheduleWorkflow(context: Context, doc: WorkflowDocument) {
        val wm = WorkManager.getInstance(context)
        val uniqueName = "mflow_sched_${doc.id}"
        val trigger = doc.nodes.firstOrNull { it.typeId == "trigger.schedule" }
        if (trigger == null || !doc.enabled) {
            wm.cancelUniqueWork(uniqueName)
            return
        }

        val mode = trigger.params["mode"]?.jsonPrimitive?.content ?: "interval"
        val input = Data.Builder()
            .putString(ScheduledFlowWorker.KEY_WORKFLOW_ID, doc.id)
            .build()

        if (mode == "once") {
            val delaySecs = (trigger.params["interval_secs"]?.jsonPrimitive?.longOrNull ?: 60L)
                .coerceAtLeast(10L)
            val req = OneTimeWorkRequestBuilder<ScheduledFlowWorker>()
                .setInitialDelay(delaySecs, TimeUnit.SECONDS)
                .setInputData(input)
                .addTag("mflow_workflow")
                .build()
            wm.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, req)
        } else {
            val intervalSecs = (trigger.params["interval_secs"]?.jsonPrimitive?.longOrNull
                ?: ScheduledFlowWorker.MIN_ANDROID_PERIODIC_SECS)
                .coerceAtLeast(ScheduledFlowWorker.MIN_ANDROID_PERIODIC_SECS)
            val req = PeriodicWorkRequestBuilder<ScheduledFlowWorker>(
                intervalSecs,
                TimeUnit.SECONDS,
            )
                .setInputData(input)
                .addTag("mflow_workflow")
                .build()
            wm.enqueueUniquePeriodicWork(uniqueName, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }

    fun cancelWorkflow(context: Context, workflowId: String) {
        WorkManager.getInstance(context).cancelUniqueWork("mflow_sched_$workflowId")
    }
}
