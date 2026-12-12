package com.mukutist.mflow.engine

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object SafePath {
    private val CONTROL_CHAR_RANGE = '\u0000'..'\u001F'

    /**
     * Validates and normalizes a relative path within the MFlow workspace.
     * Rejects parent traversals, dot segments, encoded traversals (%2e%2e), backslashes,
     * duplicate slashes, leading slashes, NUL/control characters, and empty paths.
     */
    fun normalizeRelative(rawPath: String): String {
        require(rawPath.isNotBlank()) { "Path cannot be empty." }
        require(rawPath.none { it in CONTROL_CHAR_RANGE || it == '\u007F' }) {
            "Path contains illegal control characters."
        }
        val lower = rawPath.lowercase()
        require(!lower.contains("%2e") && !lower.contains("%2f") && !lower.contains("%5c")) {
            "Encoded path traversal sequences are not allowed."
        }
        val decoded = runCatching {
            URLDecoder.decode(rawPath, StandardCharsets.UTF_8.name())
        }.getOrElse {
            throw IllegalArgumentException("Malformed URL-encoded path.")
        }
        checkSegmentsValid(rawPath)
        checkSegmentsValid(decoded)
        return rawPath.trim()
    }

    fun splitSegments(rawPath: String): List<String> =
        normalizeRelative(rawPath).split('/')

    fun normalizeRelativeDir(rawPath: String): List<String> {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return emptyList()
        return splitSegments(trimmed)
    }

    fun sanitizeFilename(rawName: String, fallback: String = "download.bin"): String {
        val base = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .filter { ch ->
                ch !in CONTROL_CHAR_RANGE &&
                    ch != '\u007F' &&
                    ch != '/' &&
                    ch != '\\' &&
                    ch != ':'
            }
        if (base.isBlank() || base == "." || base == ".." || base.contains("..")) {
            return fallback
        }
        return base.take(120)
    }

    private fun checkSegmentsValid(path: String) {
        val trimmed = path.trim()
        require(!trimmed.startsWith('/')) { "Absolute paths are not permitted." }
        require(!trimmed.endsWith('/')) { "Trailing slashes are not permitted on file paths." }
        require(!trimmed.contains('\\')) { "Backslashes are not permitted in workspace paths." }
        require(!trimmed.contains("//")) { "Empty path segments (//) are not permitted." }
        val segments = trimmed.split('/')
        for (segment in segments) {
            require(segment.isNotEmpty()) { "Empty path segment is not permitted." }
            require(segment != "." && segment != "..") {
                "Relative dot navigation ('.' or '..') is not permitted."
            }
            require(!segment.contains(':')) { "Drive or scheme colons are not permitted in paths." }
        }
    }
}
