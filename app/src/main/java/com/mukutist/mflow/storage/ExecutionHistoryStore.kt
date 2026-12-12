package com.mukutist.mflow.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.mukutist.mflow.model.RunHistoryEntry
import com.mukutist.mflow.nativebridge.MFlowCoreBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

class ExecutionHistoryStore(
    context: Context,
    dbName: String = DB_NAME,
) : SQLiteOpenHelper(context, dbName, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS execution_runs (
                run_id TEXT PRIMARY KEY,
                workflow_id TEXT NOT NULL,
                workflow_name TEXT NOT NULL,
                trigger_kind TEXT NOT NULL,
                status TEXT NOT NULL,
                started_at_ms INTEGER NOT NULL,
                duration_ms INTEGER NOT NULL,
                summary_json TEXT NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_runs_started ON execution_runs(started_at_ms DESC)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS execution_runs")
        onCreate(db)
    }

    fun recordRun(entry: RunHistoryEntry, secretValues: List<String>) {
        val redactedSummary = redactSummary(entry.summaryJson, secretValues)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("run_id", entry.runId)
                put("workflow_id", entry.workflowId)
                put("workflow_name", entry.workflowName)
                put("trigger_kind", entry.triggerKind)
                put("status", entry.status)
                put("started_at_ms", entry.startedAtMs)
                put("duration_ms", entry.durationMs)
                put("summary_json", redactedSummary)
            }
            db.insertWithOnConflict("execution_runs", null, values, SQLiteDatabase.CONFLICT_REPLACE)

            db.execSQL(
                """
                DELETE FROM execution_runs
                WHERE run_id NOT IN (
                    SELECT run_id FROM execution_runs
                    ORDER BY started_at_ms DESC
                    LIMIT ?
                )
                """.trimIndent(),
                arrayOf(MAX_HISTORY_ROWS.toString()),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun recentRuns(workflowId: String? = null, limit: Int = 50): List<RunHistoryEntry> {
        val db = readableDatabase
        val bounded = limit.coerceIn(1, MAX_HISTORY_ROWS)
        val cursor = if (workflowId != null) {
            db.rawQuery(
                """
                SELECT run_id, workflow_id, workflow_name, trigger_kind, status, started_at_ms, duration_ms, summary_json
                FROM execution_runs
                WHERE workflow_id = ?
                ORDER BY started_at_ms DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(workflowId, bounded.toString()),
            )
        } else {
            db.rawQuery(
                """
                SELECT run_id, workflow_id, workflow_name, trigger_kind, status, started_at_ms, duration_ms, summary_json
                FROM execution_runs
                ORDER BY started_at_ms DESC
                LIMIT ?
                """.trimIndent(),
                arrayOf(bounded.toString()),
            )
        }
        cursor.use { c ->
            val items = mutableListOf<RunHistoryEntry>()
            while (c.moveToNext()) {
                items.add(
                    RunHistoryEntry(
                        runId = c.getString(0),
                        workflowId = c.getString(1),
                        workflowName = c.getString(2),
                        triggerKind = c.getString(3),
                        status = c.getString(4),
                        startedAtMs = c.getLong(5),
                        durationMs = c.getLong(6),
                        summaryJson = c.getString(7),
                    ),
                )
            }
            return items
        }
    }

    fun countRuns(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM execution_runs", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun redactSummary(summaryJson: String, secretValues: List<String>): String {
        val parsed = runCatching { Json.parseToJsonElement(summaryJson) }.getOrNull()
        return if (parsed != null) {
            MFlowCoreBridge.redactSecrets(parsed, secretValues).toString()
        } else {
            var cleaned = summaryJson
            for (secret in secretValues) {
                if (secret.isNotEmpty()) {
                    cleaned = cleaned.replace(secret, "[REDACTED]")
                }
            }
            cleaned
        }
    }

    companion object {
        const val DB_NAME = "mflow_history.db"
        const val DB_VERSION = 1
        const val MAX_HISTORY_ROWS = 200
    }
}
