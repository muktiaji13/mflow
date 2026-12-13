package com.mukutist.mflow.engine

import androidx.test.core.app.ApplicationProvider
import com.mukutist.mflow.model.Connection
import com.mukutist.mflow.model.ExecutionSettings
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.model.NodeRunState
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.model.WorkflowVariable
import com.mukutist.mflow.storage.ExecutionHistoryStore
import com.mukutist.mflow.storage.WorkspaceStorage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class WorkflowRunnerTest {
    @Test
    fun executesApiIfElseAndWritesWorkspaceFileEndToEndWithRedaction() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":{"message":"Android Rust JNI Ready"}}"""),
        )
        server.start()

        val tempDir = Files.createTempDirectory("mflow-run").toFile()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "runner_test_${System.nanoTime()}.db"
        val historyStore = ExecutionHistoryStore(ctx, dbName)
        try {
            val ws = WorkspaceStorage.forLocalDir(tempDir)
            val executor = AndroidNodeExecutor(ctx, ws)
            val runner = WorkflowRunner(executor, historyStore)

            val doc = WorkflowDocument(
                id = "wf-e2e",
                name = "HTTP to File Flow",
                nodes = listOf(
                    NodeInstance(id = "t1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "h1",
                        typeId = "http.request",
                        name = "Fetch",
                        params = mapOf(
                            "method" to JsonPrimitive("GET"),
                            "url" to JsonPrimitive(server.url("/status").toString()),
                            "headers" to JsonPrimitive("""{"Authorization":"Bearer {{vars.api_token}}"}"""),
                        ),
                    ),
                    NodeInstance(
                        id = "e1",
                        typeId = "data.object_op",
                        name = "Extract Message",
                        params = mapOf(
                            "source" to JsonPrimitive("{{h1.json}}"),
                            "path" to JsonPrimitive("data.message"),
                        ),
                    ),
                    NodeInstance(
                        id = "i1",
                        typeId = "logic.if",
                        name = "Check HTTP 200",
                        params = mapOf(
                            "left" to JsonPrimitive("{{h1.status}}"),
                            "operator" to JsonPrimitive("equals"),
                            "right" to JsonPrimitive("200"),
                        ),
                    ),
                    NodeInstance(
                        id = "w1",
                        typeId = "file.write",
                        name = "Write True Branch",
                        params = mapOf(
                            "path" to JsonPrimitive("result.txt"),
                            "content" to JsonPrimitive("OK: {{e1.output}} / {{vars.api_token}}"),
                        ),
                    ),
                    NodeInstance(
                        id = "w2",
                        typeId = "file.write",
                        name = "Skipped False Branch",
                        params = mapOf(
                            "path" to JsonPrimitive("fail.txt"),
                            "content" to JsonPrimitive("FAIL"),
                        ),
                    ),
                ),
                connections = listOf(
                    Connection("c1", "t1", "trigger", "h1", "in"),
                    Connection("c2", "h1", "json", "e1", "object"),
                    Connection("c3", "e1", "value", "i1", "value"),
                    Connection("c4", "i1", "true_out", "w1", "in"),
                    Connection("c5", "i1", "false_out", "w2", "in"),
                ),
                variables = mapOf(
                    "api_token" to WorkflowVariable(
                        value = JsonPrimitive("secret-bearer-token-999"),
                        secret = true,
                    ),
                ),
            )

            val progress = runner.runBlockingSuspend(doc)
            assertEquals("SUCCESS", progress.overallStatus)
            assertEquals(NodeRunState.SUCCESS, progress.nodeStates["w1"])
            assertEquals(NodeRunState.SKIPPED, progress.nodeStates["w2"])

            val written = ws.readText("result.txt")
            assertEquals("OK: Android Rust JNI Ready / secret-bearer-token-999", written)
            assertEquals(1, historyStore.countRuns())

            val savedRun = historyStore.recentRuns(limit = 1).first()
            assertFalse(savedRun.summaryJson.contains("secret-bearer-token-999"))
        } finally {
            server.shutdown()
            historyStore.close()
            ctx.deleteDatabase(dbName)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun blocksOpenUrlJavascriptInjectionAndHonorsHttpsOnly() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("plain"))
        server.start()

        val tempDir = Files.createTempDirectory("mflow-sec").toFile()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "runner_sec_${System.nanoTime()}.db"
        val historyStore = ExecutionHistoryStore(ctx, dbName)
        try {
            val ws = WorkspaceStorage.forLocalDir(tempDir)
            val runner = WorkflowRunner(AndroidNodeExecutor(ctx, ws), historyStore)

            val doc = WorkflowDocument(
                id = "wf-sec",
                name = "Security Guard",
                nodes = listOf(
                    NodeInstance(id = "t1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "u1",
                        typeId = "android.open_url",
                        name = "Bad URI",
                        params = mapOf("url" to JsonPrimitive("javascript:alert(1)")),
                    ),
                ),
                connections = listOf(Connection("c1", "t1", "trigger", "u1", "in")),
                settings = ExecutionSettings(httpsOnly = true),
            )

            val progress = runner.runBlockingSuspend(doc)
            assertEquals("FAILED", progress.overallStatus)
            assertEquals(NodeRunState.FAILED, progress.nodeStates["u1"])
            assertTrue(progress.logs.last().error?.contains("Blocked") == true)
        } finally {
            server.shutdown()
            historyStore.close()
            ctx.deleteDatabase(dbName)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun hashesBinaryBytesAccuratelyRunsForEachLoopAndPostsWebhook() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        server.start()

        val tempDir = Files.createTempDirectory("mflow-loop").toFile()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "runner_loop_${System.nanoTime()}.db"
        val historyStore = ExecutionHistoryStore(ctx, dbName)
        try {
            val ws = WorkspaceStorage.forLocalDir(tempDir)
            val rawBinary = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x01)
            ws.writeBytes("raw.bin", rawBinary, append = false)

            val runner = WorkflowRunner(AndroidNodeExecutor(ctx, ws), historyStore)
            val doc = WorkflowDocument(
                id = "wf-bin-loop",
                name = "Binary Hash, ForEach & Webhook",
                nodes = listOf(
                    NodeInstance(id = "t1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "h1",
                        typeId = "file.hash",
                        name = "Hash Binary",
                        params = mapOf("path" to JsonPrimitive("raw.bin")),
                    ),
                    NodeInstance(
                        id = "fe1",
                        typeId = "logic.for_each",
                        name = "Iterate Items",
                        params = mapOf("items_expr" to JsonPrimitive("""["alpha","beta"]""")),
                    ),
                    NodeInstance(
                        id = "w1",
                        typeId = "file.write",
                        name = "Append Item",
                        params = mapOf(
                            "path" to JsonPrimitive("loop_items.txt"),
                            "content" to JsonPrimitive("{{fe1.index}}:{{fe1.item}}\n"),
                            "append" to JsonPrimitive(true),
                        ),
                    ),
                    NodeInstance(
                        id = "wh1",
                        typeId = "notify.webhook",
                        name = "Notify Webhook",
                        params = mapOf(
                            "preset" to JsonPrimitive("discord"),
                            "url" to JsonPrimitive(server.url("/webhook").toString()),
                            "secret_token" to JsonPrimitive("hook-secret-abc"),
                            "message" to JsonPrimitive("sha={{h1.sha256}}"),
                        ),
                    ),
                ),
                connections = listOf(
                    Connection("c1", "t1", "trigger", "h1", "in"),
                    Connection("c2", "h1", "sha256", "fe1", "items"),
                    Connection("c3", "fe1", "item", "w1", "in"),
                    Connection("c4", "fe1", "done", "wh1", "in"),
                ),
            )

            val progress = runner.runBlockingSuspend(doc)
            assertEquals("SUCCESS", progress.overallStatus)
            assertEquals("0:alpha\n1:beta\n", ws.readText("loop_items.txt"))

            // Expected SHA-256 of raw byte array [FF, FE, 00, 01] (NOT UTF-8 replacement bytes!)
            val expectedHex = java.security.MessageDigest.getInstance("SHA-256")
                .digest(rawBinary)
                .joinToString("") { "%02x".format(it) }
            val req = server.takeRequest()
            val reqBody = req.body.readUtf8()
            assertTrue("Expected exact binary SHA-256 in webhook body, got $reqBody", reqBody.contains(expectedHex))
            assertEquals("Bearer hook-secret-abc", req.getHeader("Authorization"))
            val savedRun = historyStore.recentRuns(limit = 1).first()
            assertFalse(savedRun.summaryJson.contains("hook-secret-abc"))
        } finally {
            server.shutdown()
            historyStore.close()
            ctx.deleteDatabase(dbName)
            tempDir.deleteRecursively()
        }
    }
}
