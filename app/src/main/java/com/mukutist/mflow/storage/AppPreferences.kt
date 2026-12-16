package com.mukutist.mflow.storage

import android.content.Context
import android.content.SharedPreferences

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("mflow_prefs", Context.MODE_PRIVATE)
    private val secretsPrefs: SharedPreferences =
        context.getSharedPreferences("mflow_secrets", Context.MODE_PRIVATE)

    var safTreeUri: String?
        get() = prefs.getString(KEY_SAF_TREE_URI, null)
        set(value) = prefs.edit().putString(KEY_SAF_TREE_URI, value).apply()

    var safDisplayPath: String
        get() = prefs.getString(KEY_SAF_DISPLAY_PATH, "App Workspace (Internal)")
            ?: "App Workspace (Internal)"
        set(value) = prefs.edit().putString(KEY_SAF_DISPLAY_PATH, value).apply()

    var defaultTimeoutSecs: Long
        get() = prefs.getLong(KEY_DEFAULT_TIMEOUT, 30L).coerceIn(5L, 300L)
        set(value) = prefs.edit().putLong(KEY_DEFAULT_TIMEOUT, value.coerceIn(5L, 300L)).apply()

    var maxLoopIterations: Int
        get() = prefs.getInt(KEY_MAX_LOOP, 1000).coerceIn(1, 50_000)
        set(value) = prefs.edit().putInt(KEY_MAX_LOOP, value.coerceIn(1, 50_000)).apply()

    var httpsOnlyDefault: Boolean
        get() = prefs.getBoolean(KEY_HTTPS_ONLY, false)
        set(value) = prefs.edit().putBoolean(KEY_HTTPS_ONLY, value).apply()

    var snapToGridDefault: Boolean
        get() = prefs.getBoolean(KEY_SNAP_TO_GRID, true)
        set(value) = prefs.edit().putBoolean(KEY_SNAP_TO_GRID, value).apply()

    var telegramBotListeningEnabled: Boolean
        get() = prefs.getBoolean(KEY_TELEGRAM_LISTENING, false)
        set(value) = prefs.edit().putBoolean(KEY_TELEGRAM_LISTENING, value).apply()

    fun setWorkflowSecret(workflowId: String, key: String, value: String) {
        secretsPrefs.edit().putString("$workflowId:$key", value).apply()
    }

    fun getWorkflowSecret(workflowId: String, key: String): String? =
        secretsPrefs.getString("$workflowId:$key", null)

    fun listWorkflowSecretKeys(workflowId: String): List<String> {
        val prefix = "$workflowId:"
        return secretsPrefs.all.entries.mapNotNull { (k, v) ->
            val strVal = v as? String
            if (k.startsWith(prefix) && !strVal.isNullOrBlank()) {
                k.removePrefix(prefix)
            } else {
                null
            }
        }
    }

    fun clearWorkflowSecret(workflowId: String, key: String) {
        secretsPrefs.edit().remove("$workflowId:$key").apply()
    }

    fun clearWorkflowSecretsForFlow(workflowId: String) {
        val prefix = "$workflowId:"
        val edit = secretsPrefs.edit()
        secretsPrefs.all.keys.filter { it.startsWith(prefix) }.forEach { edit.remove(it) }
        edit.apply()
    }

    fun getTelegramOffset(tokenHash: String): Long? {
        val k = "$KEY_TELEGRAM_OFFSET_PREFIX$tokenHash"
        return if (prefs.contains(k)) prefs.getLong(k, 0L) else null
    }

    fun setTelegramOffset(tokenHash: String, offset: Long) {
        prefs.edit().putLong("$KEY_TELEGRAM_OFFSET_PREFIX$tokenHash", offset).apply()
    }

    fun clearSafTree() {
        prefs.edit()
            .remove(KEY_SAF_TREE_URI)
            .putString(KEY_SAF_DISPLAY_PATH, "App Workspace (Internal)")
            .apply()
    }

    companion object {
        private const val KEY_SAF_TREE_URI = "saf_tree_uri"
        private const val KEY_SAF_DISPLAY_PATH = "saf_display_path"
        private const val KEY_DEFAULT_TIMEOUT = "default_timeout_secs"
        private const val KEY_MAX_LOOP = "max_loop_iterations"
        private const val KEY_HTTPS_ONLY = "https_only_default"
        private const val KEY_SNAP_TO_GRID = "snap_to_grid_default"
        private const val KEY_TELEGRAM_LISTENING = "telegram_bot_listening_enabled"
        private const val KEY_TELEGRAM_OFFSET_PREFIX = "tg_offset_"
    }
}
