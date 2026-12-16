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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

    @Test
    fun executesTelegramTriggerAndSendMessageAndNormalizesBotCommand() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ok":true,"result":{"message_id":777}}"""),
        )
        server.start()

        val tempDir = Files.createTempDirectory("mflow-tg").toFile()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "runner_tg_${System.nanoTime()}.db"
        val historyStore = ExecutionHistoryStore(ctx, dbName)
        val secretToken = "123456:FAKE_TOKEN_SECRET"
        try {
            val ws = WorkspaceStorage.forLocalDir(tempDir)
            val executor = AndroidNodeExecutor(
                context = ctx,
                workspace = ws,
                telegramApiBaseUrl = server.url("").toString().trimEnd('/'),
            )
            val runner = WorkflowRunner(executor, historyStore)

            val doc = WorkflowDocument(
                id = "wf-tg-reply",
                name = "Telegram Reply Test",
                nodes = listOf(
                    NodeInstance(
                        id = "n1",
                        typeId = "trigger.telegram_message",
                        name = "Telegram Trigger",
                        params = mapOf(
                            "bot_token" to JsonPrimitive("{{vars.telegram_bot_token}}"),
                            "command_filter" to JsonPrimitive("/status"),
                        ),
                    ),
                    NodeInstance(
                        id = "n2",
                        typeId = "telegram.send_message",
                        name = "Send Reply",
                        params = mapOf(
                            "bot_token" to JsonPrimitive("{{vars.telegram_bot_token}}"),
                            "chat_id" to JsonPrimitive("{{n1.chat_id}}"),
                            "text" to JsonPrimitive("Halo {{n1.username}}: {{n1.args}}"),
                        ),
                    ),
                ),
                connections = listOf(Connection("c1", "n1", "trigger", "n2", "in")),
                variables = mapOf(
                    "telegram_bot_token" to WorkflowVariable(
                        value = JsonPrimitive(secretToken),
                        secret = true,
                    ),
                ),
            )

            val triggerPayload = buildJsonObject {
                put("text", "/Status@MyMFlowBot halo dunia 🚀")
                put("chat_id", "998877")
                put("user_id", "42")
                put("username", "mukti")
                put("first_name", "Mukti")
                put("message_id", 12)
            }

            val progress = runner.runBlockingSuspend(
                doc = doc,
                triggerKind = "telegram_message",
                triggerPayloadJson = triggerPayload,
            )
            assertEquals("SUCCESS", progress.overallStatus)
            assertEquals(NodeRunState.SUCCESS, progress.nodeStates["n1"])
            assertEquals(NodeRunState.SUCCESS, progress.nodeStates["n2"])

            val req = server.takeRequest()
            assertEquals("/bot$secretToken/sendMessage", req.path)
            val body = req.body.readUtf8()
            assertTrue(body.contains("\"chat_id\":\"998877\""))
            assertTrue(body.contains("Halo mukti: halo dunia"))
            val saved = historyStore.recentRuns(limit = 1).first()
            assertFalse(saved.summaryJson.contains(secretToken))
        } finally {
            server.shutdown()
            historyStore.close()
            ctx.deleteDatabase(dbName)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun telegramSendFailsCleanlyOnEmptyChatIdAndHttp401WithTokenRedaction() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"ok":false,"error_code":401,"description":"Unauthorized"}"""),
        )
        server.start()

        val tempDir = Files.createTempDirectory("mflow-tg-err").toFile()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "runner_tg_err_${System.nanoTime()}.db"
        val historyStore = ExecutionHistoryStore(ctx, dbName)
        val secretToken = "999888:ULTRA_SECRET_KEY"
        try {
            val ws = WorkspaceStorage.forLocalDir(tempDir)
            val executor = AndroidNodeExecutor(
                context = ctx,
                workspace = ws,
                telegramApiBaseUrl = server.url("").toString().trimEnd('/'),
            )
            val runner = WorkflowRunner(executor, historyStore)

            val emptyChatDoc = WorkflowDocument(
                id = "wf-tg-empty-chat",
                name = "Empty Chat ID",
                nodes = listOf(
                    NodeInstance(id = "n1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "n2",
                        typeId = "telegram.send_message",
                        name = "Send",
                        params = mapOf(
                            "bot_token" to JsonPrimitive(secretToken),
                            "chat_id" to JsonPrimitive(""),
                            "text" to JsonPrimitive("hello"),
                        ),
                    ),
                ),
                connections = listOf(Connection("c1", "n1", "trigger", "n2", "in")),
            )
            val emptyRes = runner.runBlockingSuspend(emptyChatDoc)
            assertEquals("FAILED", emptyRes.overallStatus)
            assertEquals(NodeRunState.FAILED, emptyRes.nodeStates["n2"])
            assertEquals(0, server.requestCount)

            val authFailDoc = WorkflowDocument(
                id = "wf-tg-401",
                name = "HTTP 401",
                nodes = listOf(
                    NodeInstance(id = "n1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "n2",
                        typeId = "telegram.send_message",
                        name = "Send",
                        params = mapOf(
                            "bot_token" to JsonPrimitive(secretToken),
                            "chat_id" to JsonPrimitive("12345"),
                            "text" to JsonPrimitive("hello"),
                        ),
                    ),
                ),
                connections = listOf(Connection("c1", "n1", "trigger", "n2", "in")),
            )
            val authRes = runner.runBlockingSuspend(authFailDoc)
            assertEquals("FAILED", authRes.overallStatus)
            assertEquals(NodeRunState.FAILED, authRes.nodeStates["n2"])
            val allLogText = authRes.logs.joinToString("\n") { "${it.outputPreview} ${it.error.orEmpty()}" }
            assertFalse("Token leaked in logs: $allLogText", allLogText.contains(secretToken))
        } finally {
            server.shutdown()
            historyStore.close()
            ctx.deleteDatabase(dbName)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun telegramSendDocumentUploadsMultipartWorkspaceFile() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ok":true,"result":{"message_id":888}}"""),
        )
        server.start()

        val tempDir = Files.createTempDirectory("mflow-tg-doc").toFile()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "runner_tg_doc_${System.nanoTime()}.db"
        val historyStore = ExecutionHistoryStore(ctx, dbName)
        val secretToken = "777666:DOC_SECRET"
        try {
            val ws = WorkspaceStorage.forLocalDir(tempDir)
            ws.writeText("report.txt", "hello document", append = false)
            val executor = AndroidNodeExecutor(
                context = ctx,
                workspace = ws,
                telegramApiBaseUrl = server.url("").toString().trimEnd('/'),
            )
            val runner = WorkflowRunner(executor, historyStore)

            val doc = WorkflowDocument(
                id = "wf-tg-doc",
                name = "Send Document",
                nodes = listOf(
                    NodeInstance(id = "n1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "n2",
                        typeId = "telegram.send_document",
                        name = "Send Doc",
                        params = mapOf(
                            "bot_token" to JsonPrimitive(secretToken),
                            "chat_id" to JsonPrimitive("555444"),
                            "file_path" to JsonPrimitive("report.txt"),
                            "caption" to JsonPrimitive("Laporan harian"),
                        ),
                    ),
                ),
                connections = listOf(Connection("c1", "n1", "trigger", "n2", "in")),
            )

            val progress = runner.runBlockingSuspend(doc)
            assertEquals("SUCCESS", progress.overallStatus)
            val req = server.takeRequest()
            assertEquals("/bot$secretToken/sendDocument", req.path)
            val ctype = req.getHeader("Content-Type").orEmpty()
            assertTrue(ctype.contains("multipart/form-data"))
            val multipartBody = req.body.readUtf8()
            assertTrue(multipartBody.contains("555444"))
            assertTrue(multipartBody.contains("filename=\"report.txt\""))
            assertTrue(multipartBody.contains("hello document"))
            assertTrue(multipartBody.contains("Laporan harian"))
        } finally {
            server.shutdown()
            historyStore.close()
            ctx.deleteDatabase(dbName)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun executesErrorBranchOnlyOnFailureAndRespectsMaxDownloadBytesAndWiredPorts() = runBlocking {
        val server = MockWebServer()
        // Call 1: 200 OK (success path must SKIP error handler!)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"ok":true,"result":{"message_id":101}}"""),
        )
        // Call 2: 401 Unauthorized (error path must RUN error handler!)
        server.enqueue(
            MockResponse().setResponseCode(401).setBody("""{"ok":false,"description":"Unauthorized"}"""),
        )
        // Call 3: 200 OK for sendDocument upload when maxDownloadBytes allows it
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"ok":true,"result":{"message_id":202}}"""),
        )
        server.start()

        val tempDir = Files.createTempDirectory("mflow-tg-errport").toFile()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "runner_errport_${System.nanoTime()}.db"
        val historyStore = ExecutionHistoryStore(ctx, dbName)
        try {
            val ws = WorkspaceStorage.forLocalDir(tempDir)
            val executor = AndroidNodeExecutor(
                context = ctx,
                workspace = ws,
                telegramApiBaseUrl = server.url("").toString().trimEnd('/'),
            )
            val runner = WorkflowRunner(executor, historyStore)

            val doc = WorkflowDocument(
                id = "wf-err-port",
                name = "Error Port Routing",
                nodes = listOf(
                    NodeInstance(id = "t1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "s1",
                        typeId = "telegram.send_message",
                        name = "Send",
                        params = mapOf(
                            "bot_token" to JsonPrimitive("123:TOK"),
                            "chat_id" to JsonPrimitive("77"),
                            "text" to JsonPrimitive("ping"),
                        ),
                    ),
                    NodeInstance(
                        id = "ok1",
                        typeId = "file.write",
                        name = "Write OK",
                        params = mapOf(
                            "path" to JsonPrimitive("ok.txt"),
                            "content" to JsonPrimitive("OK"),
                        ),
                    ),
                    NodeInstance(
                        id = "err1",
                        typeId = "file.write",
                        name = "Write Err",
                        params = mapOf(
                            "path" to JsonPrimitive("err.txt"),
                            "content" to JsonPrimitive("ERR={{s1.error}}"),
                        ),
                    ),
                ),
                connections = listOf(
                    Connection("c1", "t1", "trigger", "s1", "in"),
                    Connection("c2", "s1", "message_id", "ok1", "in"),
                    Connection("c3", "s1", "error", "err1", "in"),
                ),
            )

            // 1. Success run -> err1 MUST be SKIPPED, ok1 MUST be SUCCESS
            val resOk = runner.runBlockingSuspend(doc)
            assertEquals("SUCCESS", resOk.overallStatus)
            assertEquals(NodeRunState.SUCCESS, resOk.nodeStates["ok1"])
            assertEquals(NodeRunState.SKIPPED, resOk.nodeStates["err1"])
            assertFalse(tempDir.resolve("err.txt").exists())

            // 2. HTTP 401 run -> ok1 MUST be SKIPPED, err1 MUST run cleanly
            val resErr = runner.runBlockingSuspend(doc)
            assertEquals("SUCCESS", resErr.overallStatus)
            assertEquals(NodeRunState.FAILED, resErr.nodeStates["s1"])
            assertEquals(NodeRunState.SKIPPED, resErr.nodeStates["ok1"])
            assertEquals(NodeRunState.SUCCESS, resErr.nodeStates["err1"])
            assertTrue(ws.readText("err.txt").contains("Unauthorized"))

            // 3. Wired file port from w1 even when unrelated w2 runs in between + maxDownloadBytes limit
            ws.writeText("target_doc.txt", "0123456789".repeat(20), append = false) // 200 bytes
            ws.writeText("wrong_doc.txt", "wrong", append = false)
            val baseDoc = WorkflowDocument(
                id = "wf-wired-limit",
                name = "Wired & Size Limit",
                nodes = listOf(
                    NodeInstance(id = "t1", typeId = "trigger.manual", name = "Start"),
                    NodeInstance(
                        id = "r1",
                        typeId = "file.write",
                        name = "Target",
                        params = mapOf("path" to JsonPrimitive("target_doc.txt"), "content" to JsonPrimitive("A".repeat(200))),
                    ),
                    NodeInstance(
                        id = "r2",
                        typeId = "file.write",
                        name = "Noise",
                        params = mapOf("path" to JsonPrimitive("wrong_doc.txt"), "content" to JsonPrimitive("noise")),
                    ),
                    NodeInstance(
                        id = "d1",
                        typeId = "telegram.send_document",
                        name = "Send Doc",
                        params = mapOf(
                            "bot_token" to JsonPrimitive("123:TOK"),
                            "chat_id" to JsonPrimitive("555"),
                        ),
                    ),
                ),
                connections = listOf(
                    Connection("c1", "t1", "trigger", "r1", "in"),
                    Connection("c2", "r1", "path", "d1", "file"),
                    Connection("c3", "r1", "path", "r2", "in"),
                    Connection("c4", "r2", "path", "d1", "in"),
                ),
                settings = ExecutionSettings(maxDownloadBytes = 100L),
            )

            // Fails because 200 bytes > maxDownloadBytes = 100L (without touching server!)
            val reqCountBeforeLimit = server.requestCount
            val resLimit = runner.runBlockingSuspend(baseDoc)
            assertEquals("FAILED", resLimit.overallStatus)
            assertEquals(reqCountBeforeLimit, server.requestCount)
            repeat(reqCountBeforeLimit) { server.takeRequest() }

            // Succeeds with maxDownloadBytes = 10_000L and uploads target_doc.txt (NOT wrong_doc.txt!)
            val resAllowed = runner.runBlockingSuspend(
                baseDoc.copy(settings = ExecutionSettings(maxDownloadBytes = 10_000L)),
            )
            assertEquals("SUCCESS", resAllowed.overallStatus)
            val docReq = server.takeRequest()
            val body = docReq.body.readUtf8()
            assertTrue("Expected target_doc.txt from wired port, got $body", body.contains("filename=\"target_doc.txt\""))
        } finally {
            server.shutdown()
            historyStore.close()
            ctx.deleteDatabase(dbName)
            tempDir.deleteRecursively()
        }
    }
}
