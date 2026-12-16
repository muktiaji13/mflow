package com.mukutist.mflow.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.mukutist.mflow.engine.SafePath
import com.mukutist.mflow.model.WorkflowDocument
import com.mukutist.mflow.nativebridge.MFlowCoreBridge
import java.io.File
import java.nio.charset.StandardCharsets

data class WorkspaceEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
)

data class StoredFlowSummary(
    val filename: String,
    val document: WorkflowDocument,
)

/**
 * Unified workspace storage backed by a user-selected Android SAF tree (`DocumentFile`)
 * with automatic fallback to app-private `filesDir/workspaces` (and unit-test temp dirs).
 */
class WorkspaceStorage private constructor(
    private val appContext: Context?,
    private val contentResolver: ContentResolver?,
    private val internalRoot: File,
    private val safUriProvider: () -> String?,
) {
    constructor(context: Context, preferences: AppPreferences) : this(
        appContext = context.applicationContext,
        contentResolver = context.contentResolver,
        internalRoot = File(context.filesDir, "workspaces").apply { mkdirs() },
        safUriProvider = { preferences.safTreeUri },
    )

    companion object {
        private const val FLOW_DIR = "flows"
        private const val MAX_TEXT_READ_BYTES = 4 * 1024 * 1024
        private const val FLOW_MIME = "application/octet-stream"

        fun forLocalDir(rootDir: File): WorkspaceStorage {
            rootDir.mkdirs()
            return WorkspaceStorage(
                appContext = null,
                contentResolver = null,
                internalRoot = rootDir,
                safUriProvider = { null },
            )
        }
    }

    fun isUsingSaf(): Boolean = activeSafRoot() != null

    fun listFlows(): List<StoredFlowSummary> {
        val byId = linkedMapOf<String, StoredFlowSummary>()

        // Always read internal app-private flows FIRST so stored secrets are preserved cleanly
        val localFlowsDir = File(internalRoot, FLOW_DIR)
        if (localFlowsDir.isDirectory) {
            localFlowsDir.listFiles()?.forEach { file ->
                if (file.isFile && file.extension == "flow") {
                    runCatching {
                        val raw = file.readText(StandardCharsets.UTF_8)
                        MFlowCoreBridge.json.decodeFromString(WorkflowDocument.serializer(), raw)
                    }.getOrNull()?.let { doc ->
                        byId[doc.id] = StoredFlowSummary(file.name, doc)
                    }
                }
            }
        }

        // Only import externally added .flow documents from SAF when absent internally
        val safRoot = activeSafRoot()
        if (safRoot != null && contentResolver != null) {
            val flowsDir = safRoot.findFile(FLOW_DIR)
            if (flowsDir != null && flowsDir.isDirectory) {
                for (child in flowsDir.listFiles()) {
                    val name = child.name ?: continue
                    if (child.isFile && name.endsWith(".flow")) {
                        val raw = runCatching { readSafStream(child.uri) }.getOrNull() ?: continue
                        runCatching {
                            MFlowCoreBridge.json.decodeFromString(WorkflowDocument.serializer(), raw)
                        }.getOrNull()?.let { doc ->
                            if (doc.id !in byId) {
                                byId[doc.id] = StoredFlowSummary(name, doc)
                            }
                        }
                    }
                }
            }
        }

        return byId.values.sortedBy { it.document.name.lowercase() }
    }

    fun saveFlow(doc: WorkflowDocument): String {
        val fileName = safeFlowFileName(doc.id)
        val rawFull = MFlowCoreBridge.json.encodeToString(WorkflowDocument.serializer(), doc)

        // Persist full doc in app-private workspace first so runtime variables never get lost.
        val localDir = File(internalRoot, FLOW_DIR).apply { mkdirs() }
        File(localDir, fileName).writeText(rawFull, StandardCharsets.UTF_8)

        // If user enabled SAF workspace, mirror a secret-stripped .flow file for safe sharing/editing.
        val safRoot = activeSafRoot()
        if (safRoot != null && contentResolver != null) {
            val strippedDoc = MFlowCoreBridge.stripExportSecrets(doc)
            val rawStripped = MFlowCoreBridge.json.encodeToString(
                WorkflowDocument.serializer(),
                strippedDoc,
            )
            val flowsDir = safRoot.findFile(FLOW_DIR) ?: safRoot.createDirectory(FLOW_DIR)
            if (flowsDir != null && flowsDir.isDirectory) {
                writeSafFile(flowsDir, fileName, rawStripped.toByteArray(StandardCharsets.UTF_8), false)
            }
        }
        return fileName
    }

    fun exportFlowStrippedJson(doc: WorkflowDocument): String {
        val stripped = MFlowCoreBridge.stripExportSecrets(doc)
        return MFlowCoreBridge.json.encodeToString(WorkflowDocument.serializer(), stripped)
    }

    fun deleteFlow(flowId: String): Boolean {
        val fileName = safeFlowFileName(flowId)
        var deletedAny = false
        val localFile = File(File(internalRoot, FLOW_DIR), fileName)
        if (localFile.isFile) {
            deletedAny = localFile.delete() || deletedAny
        }
        val safRoot = activeSafRoot()
        if (safRoot != null) {
            val flowsDir = safRoot.findFile(FLOW_DIR)
            val target = flowsDir?.findFile(fileName)
            if (target != null && target.isFile) {
                deletedAny = target.delete() || deletedAny
            }
        }
        return deletedAny
    }

    fun listDir(relativeDir: String): List<WorkspaceEntry> {
        val segments = SafePath.normalizeRelativeDir(relativeDir)
        val safRoot = activeSafRoot()
        if (safRoot != null) {
            val dir = resolveSafDir(safRoot, segments, createMissing = false)
                ?: return emptyList()
            val prefix = if (segments.isEmpty()) "" else segments.joinToString("/") + "/"
            return dir.listFiles().mapNotNull { child ->
                val name = child.name ?: return@mapNotNull null
                WorkspaceEntry(
                    name = name,
                    relativePath = "$prefix$name",
                    isDirectory = child.isDirectory,
                    sizeBytes = child.length(),
                )
            }.sortedWith(compareBy<WorkspaceEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
        }

        val dir = resolveLocalDir(segments, createMissing = false)
        if (!dir.isDirectory) return emptyList()
        val prefix = if (segments.isEmpty()) "" else segments.joinToString("/") + "/"
        return (dir.listFiles()?.toList() ?: emptyList()).map { file ->
            WorkspaceEntry(
                name = file.name,
                relativePath = "$prefix${file.name}",
                isDirectory = file.isDirectory,
                sizeBytes = if (file.isFile) file.length() else 0L,
            )
        }.sortedWith(compareBy<WorkspaceEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
    }

    fun readText(relativePath: String): String {
        val segments = SafePath.splitSegments(relativePath)
        val safRoot = activeSafRoot()
        if (safRoot != null && contentResolver != null) {
            val file = findSafFile(safRoot, segments)
                ?: throw IllegalArgumentException("Workspace file not found: $relativePath")
            require(!file.isDirectory) { "Cannot read directory as text: $relativePath" }
            val len = file.length()
            require(len <= MAX_TEXT_READ_BYTES) {
                "File exceeds 4 MiB read limit ($len bytes)."
            }
            val text = readSafStream(file.uri)
                ?: throw IllegalStateException("Unable to open workspace file: $relativePath")
            return text
        }

        val target = resolveLocalFile(segments)
        require(target.exists() && target.isFile) { "Workspace file not found: $relativePath" }
        require(target.length() <= MAX_TEXT_READ_BYTES) {
            "File exceeds 4 MiB read limit (${target.length()} bytes)."
        }
        return target.readText(StandardCharsets.UTF_8)
    }

    fun writeText(relativePath: String, content: String, append: Boolean = false): String {
        return writeBytes(relativePath, content.toByteArray(StandardCharsets.UTF_8), append)
    }

    fun writeBytes(relativePath: String, bytes: ByteArray, append: Boolean = false): String {
        val normalized = SafePath.normalizeRelative(relativePath)
        val segments = normalized.split('/')
        val fileName = segments.last()
        val dirSegments = segments.dropLast(1)

        val safRoot = activeSafRoot()
        if (safRoot != null && contentResolver != null) {
            val parent = resolveSafDir(safRoot, dirSegments, createMissing = true)
                ?: throw IllegalStateException("Cannot create workspace directory for $normalized")
            writeSafFile(parent, fileName, bytes, append)
            return normalized
        }

        val target = resolveLocalFile(segments)
        target.parentFile?.mkdirs()
        if (append && target.exists()) {
            target.appendBytes(bytes)
        } else {
            target.writeBytes(bytes)
        }
        return normalized
    }

    fun copyFile(sourcePath: String, destinationPath: String): String {
        val srcNorm = SafePath.normalizeRelative(sourcePath)
        val dstNorm = SafePath.normalizeRelative(destinationPath)
        require(srcNorm != dstNorm) { "Source and destination paths must differ." }

        val bytes = readBytes(srcNorm)
        return writeBytes(dstNorm, bytes, append = false)
    }

    fun deleteFile(relativePath: String, confirmDelete: Boolean): Boolean {
        require(confirmDelete) { "confirm_delete must be true to delete a workspace file." }
        val segments = SafePath.splitSegments(relativePath)

        val safRoot = activeSafRoot()
        if (safRoot != null) {
            val target = findSafFile(safRoot, segments) ?: return false
            require(!target.isDirectory) { "Directory deletion is not allowed in file.delete." }
            return target.delete()
        }

        val target = resolveLocalFile(segments)
        if (!target.exists()) return false
        require(target.isFile && !target.isDirectory) {
            "Directory deletion is not allowed in file.delete."
        }
        return target.delete()
    }

    fun readBytes(relativePath: String, maxBytes: Long = 16L * 1024L * 1024L): ByteArray {
        val segments = SafePath.splitSegments(relativePath)
        val safRoot = activeSafRoot()
        if (safRoot != null && contentResolver != null) {
            val file = findSafFile(safRoot, segments)
                ?: throw IllegalArgumentException("Workspace file not found: $relativePath")
            require(!file.isDirectory) { "Cannot read directory bytes: $relativePath" }
            require(file.length() <= maxBytes) {
                "File exceeds $maxBytes byte limit."
            }
            contentResolver.openInputStream(file.uri)?.use {
                return readBoundedStreamBytes(it, maxBytes)
            } ?: throw IllegalStateException("Unable to open file stream: $relativePath")
        }

        val target = resolveLocalFile(segments)
        require(target.exists() && target.isFile) { "Workspace file not found: $relativePath" }
        require(target.length() <= maxBytes) { "File exceeds $maxBytes byte limit." }
        return target.readBytes()
    }

    private fun safeFlowFileName(id: String): String {
        val clean = id.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "workflow" }
        return "$clean.flow"
    }

    private fun activeSafRoot(): DocumentFile? {
        val raw = safUriProvider() ?: return null
        val ctx = appContext ?: return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val doc = DocumentFile.fromTreeUri(ctx, uri) ?: return null
        return if (doc.exists() && doc.isDirectory && doc.canWrite()) doc else null
    }

    private fun resolveSafDir(
        root: DocumentFile,
        segments: List<String>,
        createMissing: Boolean,
    ): DocumentFile? {
        var cur: DocumentFile = root
        for (seg in segments) {
            val existing = cur.findFile(seg)
            cur = if (existing != null) {
                if (!existing.isDirectory) return null
                existing
            } else if (createMissing) {
                cur.createDirectory(seg) ?: return null
            } else {
                return null
            }
        }
        return cur
    }

    private fun findSafFile(root: DocumentFile, segments: List<String>): DocumentFile? {
        val dir = resolveSafDir(root, segments.dropLast(1), createMissing = false) ?: return null
        return dir.findFile(segments.last())
    }

    private fun readSafStream(uri: Uri): String? {
        val resolver = contentResolver ?: return null
        return resolver.openInputStream(uri)?.use { stream ->
            val bytes = readBoundedStreamBytes(stream, MAX_TEXT_READ_BYTES.toLong())
            bytes.toString(StandardCharsets.UTF_8)
        }
    }

    private fun readBoundedStreamBytes(stream: java.io.InputStream, maxBytes: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            require(total <= maxBytes) {
                "File exceeds maximum read limit of $maxBytes bytes."
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun writeSafFile(parent: DocumentFile, fileName: String, bytes: ByteArray, append: Boolean) {
        val resolver = contentResolver ?: return
        val existing = parent.findFile(fileName)
        if (existing != null && existing.isDirectory) {
            throw IllegalArgumentException("Target path is a directory: $fileName")
        }
        val target = existing ?: parent.createFile(FLOW_MIME, fileName)
            ?: throw IllegalStateException("Failed to create SAF document: $fileName")
        val mode = if (append && existing != null) "wa" else "wt"
        resolver.openOutputStream(target.uri, mode)?.use { out ->
            out.write(bytes)
            out.flush()
        } ?: throw IllegalStateException("Unable to open SAF output stream in '$mode' mode.")
    }

    private fun resolveLocalDir(segments: List<String>, createMissing: Boolean): File {
        var cur = internalRoot.canonicalFile
        for (seg in segments) {
            cur = File(cur, seg)
        }
        val canonical = cur.canonicalFile
        val rootCanonical = internalRoot.canonicalFile
        require(
            canonical == rootCanonical ||
                canonical.path.startsWith(rootCanonical.path + File.separator),
        ) {
            "Resolved directory escapes workspace root."
        }
        if (createMissing && !canonical.exists()) {
            canonical.mkdirs()
        }
        return canonical
    }

    private fun resolveLocalFile(segments: List<String>): File {
        val dir = resolveLocalDir(segments.dropLast(1), createMissing = false)
        val target = File(dir, segments.last()).canonicalFile
        val rootCanonical = internalRoot.canonicalFile
        require(target.path.startsWith(rootCanonical.path + File.separator)) {
            "Resolved file escapes workspace root."
        }
        return target
    }
}
