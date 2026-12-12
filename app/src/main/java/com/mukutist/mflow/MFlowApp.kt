package com.mukutist.mflow

import android.app.Application
import com.mukutist.mflow.engine.AndroidNodeExecutor
import com.mukutist.mflow.engine.WorkflowRunner
import com.mukutist.mflow.storage.AppPreferences
import com.mukutist.mflow.storage.ExecutionHistoryStore
import com.mukutist.mflow.storage.WorkspaceStorage

class MFlowApp : Application() {
    lateinit var preferences: AppPreferences
        private set
    lateinit var workspaceStorage: WorkspaceStorage
        private set
    lateinit var historyStore: ExecutionHistoryStore
        private set
    lateinit var runner: WorkflowRunner
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        workspaceStorage = WorkspaceStorage(this, preferences)
        historyStore = ExecutionHistoryStore(this)
        val executor = AndroidNodeExecutor(this, workspaceStorage)
        runner = WorkflowRunner(executor, historyStore, preferences)
    }
}
