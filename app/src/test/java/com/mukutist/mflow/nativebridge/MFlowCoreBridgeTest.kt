package com.mukutist.mflow.nativebridge

import com.mukutist.mflow.model.Connection
import com.mukutist.mflow.model.NodeInstance
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.model.WorkflowVariable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MFlowCoreBridgeTest {
    @Test
    fun loadsCatalogAndTemplatesViaRealRustJni() {
        val catalog = MFlowCoreBridge.loadCatalog()
        assertTrue(catalog.size >= 30)
        assertTrue(catalog.any { it.typeId == "logic.if" })
        assertTrue(catalog.any { it.typeId == "file.write" })
        assertTrue(catalog.any { it.typeId == "android.notification" })

        val templates = MFlowCoreBridge.loadDefaultTemplates()
        assertTrue(templates.size >= 3)
        templates.forEach { tpl ->
            val report = MFlowCoreBridge.validateWorkflow(tpl)
            assertTrue("Template ${tpl.name} should validate: ${report.errors}", report.ok)
        }
    }

    @Test
    fun validatesAndPlansAndRedactsViaJni() {
        val wf = WorkflowDocument(
            id = "wf-jni",
            name = "JNI Flow",
            nodes = listOf(
                NodeInstance(id = "t1", typeId = "trigger.manual", name = "Start"),
                NodeInstance(
                    id = "w1",
                    typeId = "file.write",
                    name = "Save",
                    params = mapOf(
                        "path" to JsonPrimitive("out.txt"),
                        "content" to JsonPrimitive("hello"),
                    ),
                ),
            ),
            connections = listOf(
                Connection(
                    id = "c1",
                    fromNode = "t1",
                    fromPort = "trigger",
                    toNode = "w1",
                    toPort = "in",
                ),
            ),
            variables = mapOf(
                "secret_token" to WorkflowVariable(
                    value = JsonPrimitive("top-secret-xyz"),
                    secret = true,
                ),
            ),
        )

        val validation = MFlowCoreBridge.validateWorkflow(wf)
        assertTrue(validation.ok)

        val plan = MFlowCoreBridge.buildExecutionPlan(wf)
        assertTrue(plan.ok)
        assertNotNull(plan.plan)
        assertEquals(listOf("t1", "w1"), plan.plan!!.orderedNodes)

        val rendered = MFlowCoreBridge.renderTemplate(
            "Token={{vars.secret_token}}",
            buildJsonObject {
                put("vars", buildJsonObject { put("secret_token", "top-secret-xyz") })
            },
        )
        assertEquals("Token=top-secret-xyz", rendered)

        val redacted = MFlowCoreBridge.redactSecrets(
            buildJsonObject {
                put("Authorization", "Bearer top-secret-xyz")
                put("note", "token=top-secret-xyz")
            },
            listOf("top-secret-xyz"),
        ).toString()
        assertFalse(redacted.contains("top-secret-xyz"))
        assertTrue(redacted.contains("[REDACTED]"))

        val exported = MFlowCoreBridge.stripExportSecrets(wf)
        assertEquals(JsonPrimitive(""), exported.variables["secret_token"]?.value)
        assertEquals(64, MFlowCoreBridge.sha256("mflow").length)
    }

    @Test
    fun detectsMissingTelegramSecretsAndLoadsTelegramCatalog() {
        val catalog = MFlowCoreBridge.loadCatalog()
        assertTrue(catalog.any { it.typeId == "trigger.telegram_message" })
        assertTrue(catalog.any { it.typeId == "telegram.send_message" })
        assertTrue(catalog.any { it.typeId == "telegram.send_document" })

        val templates = MFlowCoreBridge.loadDefaultTemplates()
        val tgTpl = templates.firstOrNull { it.id == "tpl-telegram-bot" }
        assertNotNull("tpl-telegram-bot template missing", tgTpl)

        val missingBefore = MFlowCoreBridge.missingRequiredSecrets(tgTpl!!, emptyList())
        assertEquals(1, missingBefore.size)
        assertEquals("telegram_bot_token", missingBefore[0].varName)
        assertTrue(missingBefore[0].isTelegramToken)

        val missingAfter = MFlowCoreBridge.missingRequiredSecrets(tgTpl, listOf("telegram_bot_token"))
        assertTrue(missingAfter.isEmpty())
    }
}
