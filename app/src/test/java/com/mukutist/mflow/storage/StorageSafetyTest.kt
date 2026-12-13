package com.mukutist.mflow.storage

import androidx.test.core.app.ApplicationProvider
import com.mukutist.mflow.engine.SafePath
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.model.RunHistoryEntry
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.model.WorkflowVariable
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class StorageSafetyTest {
    @Test
    fun safePathBlocksTraversalAndEncodedBypass() {
        assertEquals("reports/out.txt", SafePath.normalizeRelative("reports/out.txt"))
        assertEquals("notes.txt", SafePath.normalizeRelative("notes.txt"))
        assertEquals("reports/discount_50%.txt", SafePath.normalizeRelative("reports/discount_50%.txt"))

        val invalid = listOf(
            "",
            "../secret.txt",
            "sub/../../secret.txt",
            "./file.txt",
            "/etc/passwd",
            "dir//file.txt",
            "dir\\file.txt",
            "dir/%2e%2e/secret.txt",
            "dir/%2Fsecret.txt",
            "bad\u0000.txt",
            "C:evil.txt",
        )
        for (bad in invalid) {
            assertThrows("Expected rejection for '$bad'", IllegalArgumentException::class.java) {
                SafePath.normalizeRelative(bad)
            }
        }
        assertEquals("download.bin", SafePath.sanitizeFilename("../.."))
        assertEquals("report.json", SafePath.sanitizeFilename("https://host/a/b/report.json"))
    }

    @Test
    fun workspaceStorageRoundtripsFlowsStripsExportSecretsAndGuardsDelete() {
        val tempRoot = Files.createTempDirectory("mflow-ws").toFile()
        try {
            val ws = WorkspaceStorage.forLocalDir(tempRoot)
            val doc = WorkflowDocument(
                id = "wf-storage",
                name = "Storage Flow",
                nodes = listOf(NodeInstance(id = "t1", typeId = "trigger.manual", name = "Start")),
                variables = mapOf(
                    "token" to WorkflowVariable(value = JsonPrimitive("sk-live-secret"), secret = true),
                ),
            )
            ws.saveFlow(doc)
            val listed = ws.listFlows()
            assertEquals(1, listed.size)
            assertEquals("Storage Flow", listed.first().document.name)

            val exported = ws.exportFlowStrippedJson(doc)
            assertFalse("Exported SAF .flow must strip secret values", exported.contains("sk-live-secret"))

            ws.writeText("sub/test.txt", "first", append = false)
            ws.writeText("sub/test.txt", "second", append = false)
            assertEquals("second", ws.readText("sub/test.txt"))
            ws.writeText("sub/test.txt", "-more", append = true)
            assertEquals("second-more", ws.readText("sub/test.txt"))

            ws.copyFile("sub/test.txt", "sub/copy.txt")
            assertEquals("second-more", ws.readText("sub/copy.txt"))

            // Requires confirm_delete = true
            assertThrows(IllegalArgumentException::class.java) {
                ws.deleteFile("sub/copy.txt", confirmDelete = false)
            }
            // Refuses directory deletion
            assertThrows(IllegalArgumentException::class.java) {
                ws.deleteFile("sub", confirmDelete = true)
            }
            assertTrue(ws.deleteFile("sub/copy.txt", confirmDelete = true))
            assertFalse(File(tempRoot, "sub/copy.txt").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun historyStoreRedactsSecretsAndBoundsRetentionTo200() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "test_history_${System.nanoTime()}.db"
        val store = ExecutionHistoryStore(ctx, dbName)
        try {
            for (i in 1..205) {
                store.recordRun(
                    RunHistoryEntry(
                        runId = "run-$i",
                        workflowId = "wf-1",
                        workflowName = "Demo",
                        triggerKind = "manual",
                        status = "SUCCESS",
                        startedAtMs = i.toLong(),
                        durationMs = 12L,
                        summaryJson = """{"Authorization":"Bearer jwt-$i","secret":"my-secret-val","ok":true}""",
                    ),
                    secretValues = listOf("my-secret-val"),
                )
            }

            assertEquals(ExecutionHistoryStore.MAX_HISTORY_ROWS, store.countRuns())
            val latest = store.recentRuns(limit = 5)
            assertEquals("run-205", latest.first().runId)
            assertFalse(latest.first().summaryJson.contains("my-secret-val"))
            assertFalse(latest.first().summaryJson.contains("jwt-205"))
            assertTrue(latest.first().summaryJson.contains("[REDACTED]"))
        } finally {
            store.close()
            ctx.deleteDatabase(dbName)
        }
    }
}
