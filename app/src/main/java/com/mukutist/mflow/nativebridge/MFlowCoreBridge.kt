package com.mukutist.mflow.nativebridge

import com.mukutist.mflow.model.ExecutionPlanEnvelope
import com.mukutist.mflow.model.MissingSecretReq
import com.mukutist.mflow.model.NodeSpec
import com.mukutist.mflow.model.TransformEnvelope
import com.mukutist.mflow.model.ValidationReport
import com.mukutist.mflow.model.WorkflowDocument
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object MFlowCoreBridge {
    init {
        System.loadLibrary("mflow_core")
    }

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val compactJson: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    external fun nativeCatalogJson(): String
    external fun nativeDefaultTemplatesJson(): String
    external fun nativeValidateWorkflowJson(flowJson: String): String
    external fun nativeBuildExecutionPlanJson(flowJson: String): String
    external fun nativeEvalTransformJson(opJson: String): String
    external fun nativeMissingSecretsJson(flowJson: String, storedKeysJson: String): String

    fun missingRequiredSecrets(
        doc: WorkflowDocument,
        storedKeys: List<String>,
    ): List<MissingSecretReq> {
        val keysJson = buildJsonArray { storedKeys.forEach { add(JsonPrimitive(it)) } }.toString()
        val raw = nativeMissingSecretsJson(
            compactJson.encodeToString(WorkflowDocument.serializer(), doc),
            keysJson,
        )
        return runCatching { compactJson.decodeFromString<List<MissingSecretReq>>(raw) }
            .getOrDefault(emptyList())
    }

    fun loadCatalog(): List<NodeSpec> =
        compactJson.decodeFromString(nativeCatalogJson())

    fun loadDefaultTemplates(): List<WorkflowDocument> =
        compactJson.decodeFromString(nativeDefaultTemplatesJson())

    fun validateWorkflow(doc: WorkflowDocument): ValidationReport {
        val raw = compactJson.encodeToString(WorkflowDocument.serializer(), doc)
        return compactJson.decodeFromString(nativeValidateWorkflowJson(raw))
    }

    fun validateWorkflowRaw(flowJson: String): ValidationReport =
        compactJson.decodeFromString(nativeValidateWorkflowJson(flowJson))

    fun buildExecutionPlan(doc: WorkflowDocument): ExecutionPlanEnvelope {
        val raw = compactJson.encodeToString(WorkflowDocument.serializer(), doc)
        return compactJson.decodeFromString(nativeBuildExecutionPlanJson(raw))
    }

    fun renderTemplate(template: String, context: JsonElement): String {
        val req = buildJsonObject {
            put("op", "template_render")
            put("template", template)
            put("context", context)
        }
        val env = decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
        val str = (env.result as? JsonPrimitive)?.content
        return str ?: ""
    }

    fun jsonExtract(value: JsonElement, path: String): JsonElement? {
        val req = buildJsonObject {
            put("op", "json_extract")
            put("value", value)
            put("path", path)
        }
        val env = decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
        return if (env.ok) env.result else null
    }

    fun jsonParse(text: String): TransformEnvelope {
        val req = buildJsonObject {
            put("op", "json_parse")
            put("text", text)
        }
        return decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
    }

    fun regexMatch(input: String, pattern: String, replacement: String? = null): TransformEnvelope {
        val req = buildJsonObject {
            put("op", "regex_match")
            put("input", input)
            put("pattern", pattern)
            if (replacement != null) {
                put("replacement", replacement)
            }
        }
        return decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
    }

    fun sha256(input: String): String {
        val req = buildJsonObject {
            put("op", "sha256")
            put("input", input)
        }
        val env = decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
        return (env.result as? JsonPrimitive)?.content ?: ""
    }

    fun compareValues(left: JsonElement, operator: String, right: JsonElement): Boolean {
        val req = buildJsonObject {
            put("op", "compare")
            put("left", left)
            put("operator", operator)
            put("right", right)
        }
        val env = decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
        return (env.result as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
    }

    fun redactSecrets(payload: JsonElement, secretValues: List<String>): JsonElement {
        val req = buildJsonObject {
            put("op", "redact_secrets")
            put("payload", payload)
            put(
                "secret_values",
                buildJsonArray {
                    secretValues.forEach { add(JsonPrimitive(it)) }
                },
            )
        }
        val env = decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
        return env.result ?: payload
    }

    fun stripExportSecrets(doc: WorkflowDocument): WorkflowDocument {
        val wfJson = compactJson.encodeToJsonElement(WorkflowDocument.serializer(), doc)
        val req = buildJsonObject {
            put("op", "strip_export_secrets")
            put("workflow", wfJson)
        }
        val env = decodeTransform(nativeEvalTransformJson(compactJson.encodeToString(JsonElement.serializer(), req)))
        return if (env.ok && env.result != null) {
            compactJson.decodeFromJsonElement(WorkflowDocument.serializer(), env.result)
        } else {
            doc
        }
    }

    private fun decodeTransform(raw: String): TransformEnvelope =
        compactJson.decodeFromString(raw)
}
