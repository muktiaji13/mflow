package com.mukutist.mflow.worker

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class TelegramPollerTest {
    @Test
    fun probesLatestOffsetHandlesBotSuffixFilteringAndPreservesOffsetOnEmptyAnd401() {
        val server = MockWebServer()
        val token = "123456:POLLER_SECRET_ABC"

        // 1. Initial probe (offset=-1&limit=1&timeout=0) with historical update 50
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"result":[{"update_id":50,"message":{"message_id":10,"chat":{"id":999,"type":"private"},"from":{"id":42,"first_name":"Mukti","username":"mukti"},"text":"old backlog"}}]}""",
            ),
        )
        // 2. Subsequent poll (offset=51&timeout=25) with edited_message (51), sticker without text (52), and real command (53)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"result":[
                    {"update_id":51,"edited_message":{"message_id":11,"chat":{"id":999},"text":"edited"}},
                    {"update_id":52,"message":{"message_id":12,"chat":{"id":999},"sticker":{"file_id":"abc"}}},
                    {"update_id":53,"message":{"message_id":13,"chat":{"id":999,"type":"private"},"from":{"id":42,"first_name":"Mukti","username":"mukti"},"text":"/Ping@MyMFlowBot payload"}}
                ]}""",
            ),
        )
        // 3. Subsequent poll (offset=54) returns empty result -> must preserve nextOffset = 54
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"ok":true,"result":[]}"""),
        )
        // 4. HTTP 401 unauthorized -> preserves nextOffset = 54 and masks token
        server.enqueue(
            MockResponse().setResponseCode(401).setBody("""{"ok":false,"error_code":401,"description":"Unauthorized"}"""),
        )
        server.start()

        try {
            val poller = TelegramPoller(
                client = OkHttpClient(),
                apiBaseUrl = server.url("").toString().trimEnd('/'),
            )

            // Step 1: initial probe skips backlog update 50
            val r1 = poller.pollBatch(token, currentOffset = null, timeoutSecs = 25)
            assertNull(r1.error)
            assertTrue("Initial probe must skip historical backlog", r1.events.isEmpty())
            assertEquals(51L, r1.nextOffset)
            val req1 = server.takeRequest()
            assertTrue(req1.path!!.contains("/bot$token/getUpdates"))
            assertTrue(req1.path!!.contains("offset=-1"))
            assertTrue(req1.path!!.contains("limit=1"))
            assertTrue(req1.path!!.contains("timeout=0"))

            // Step 2: polls offset=51&timeout=25, ignores edited_message and sticker, keeps update 53
            val r2 = poller.pollBatch(token, currentOffset = r1.nextOffset, timeoutSecs = 25)
            assertNull(r2.error)
            assertEquals(54L, r2.nextOffset)
            assertEquals(1, r2.events.size)
            val req2 = server.takeRequest()
            assertTrue(req2.path!!.contains("offset=51"))
            assertTrue(req2.path!!.contains("timeout=25"))

            val evt = r2.events[0]
            assertEquals(53L, evt.updateId)
            assertEquals("/ping", evt.payloadJson["command"]?.jsonPrimitive?.content)
            assertEquals("payload", evt.payloadJson["args"]?.jsonPrimitive?.content)
            assertEquals("999", evt.payloadJson["chat_id"]?.jsonPrimitive?.content)
            assertEquals("mukti", evt.payloadJson["username"]?.jsonPrimitive?.content)

            // Filtering verification
            val msgText = evt.payloadJson["text"]?.jsonPrimitive?.content.orEmpty()
            val chatId = evt.payloadJson["chat_id"]?.jsonPrimitive?.content.orEmpty()
            assertTrue(TelegramPoller.matchesFilters("/ping,/status", "999,111", msgText, chatId))
            assertTrue(TelegramPoller.matchesFilters("/ping@myotherbot", "999", msgText, chatId))
            assertFalse(TelegramPoller.matchesFilters("/status", "999", msgText, chatId))
            assertFalse(TelegramPoller.matchesFilters("/ping", "111,222", msgText, chatId))

            // Step 3: empty result preserves offset=54
            val r3 = poller.pollBatch(token, currentOffset = r2.nextOffset, timeoutSecs = 25)
            assertNull(r3.error)
            assertTrue(r3.events.isEmpty())
            assertEquals(54L, r3.nextOffset)
            server.takeRequest()

            // Step 4: HTTP 401 masks token and preserves offset=54
            val r4 = poller.pollBatch(token, currentOffset = r3.nextOffset, timeoutSecs = 25)
            assertEquals(54L, r4.nextOffset)
            assertTrue(r4.error != null && r4.error!!.contains("401"))
            assertFalse("Error leaked bot token: ${r4.error}", r4.error!!.contains(token))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cancellablePollAbortsBlockedOkHttpCallImmediatelyOnCoroutineCancel() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ok":true,"result":[]}""")
                .setHeadersDelay(3, TimeUnit.SECONDS),
        )
        server.start()
        try {
            val poller = TelegramPoller(
                client = OkHttpClient(),
                apiBaseUrl = server.url("").toString().trimEnd('/'),
            )
            val startMs = System.currentTimeMillis()
            val job = launch {
                poller.pollBatchCancellable("123:CANCEL", currentOffset = 1L, timeoutSecs = 25)
            }
            delay(150)
            job.cancel()
            job.join()
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected immediate OkHttp cancellation (< 1500ms), took ${elapsedMs}ms", elapsedMs < 1500L)
        } finally {
            server.shutdown()
        }
    }
}
