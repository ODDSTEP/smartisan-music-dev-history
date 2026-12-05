package com.smartisan.music.updater

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [在线更新] 偏好存储（跳过版本 / 自动检查开关）。
 *
 * 沿用工程 SharedPreferences 范式（如 UsbZeroLossStore），进程内 StateFlow 镜像，
 * 冷启动 [initialize] 同步载入。
 *
 * 设计取向（用户拍板"别让用户瞎操心"）：**不提供关闭检查的开关**——检查是静默的、
 * 仅在有更新时提示；"跳过此版本"是唯一的免打扰手段，记下 tag 后同版本不再提示。
 */
object UpdateStore {
    private const val PrefName = "update_settings"
    private const val KeySkippedTag = "skipped_tag"
    private const val KeyLastCheckAt = "last_check_at"

    private val _skippedTag = MutableStateFlow("")
    val skippedTag: StateFlow<String> = _skippedTag

    fun initialize(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PrefName, Context.MODE_PRIVATE)
        _skippedTag.value = prefs.getString(KeySkippedTag, "") ?: ""
    }

    fun isSkipped(tag: String): Boolean = _skippedTag.value == tag

    fun skipThisVersion(context: Context, tag: String) {
        context.applicationContext.getSharedPreferences(PrefName, Context.MODE_PRIVATE)
            .edit().putString(KeySkippedTag, tag).apply()
        _skippedTag.value = tag
    }

    /** 用户点"检查更新"或装了新版本后，清掉跳过标记。 */
    fun clearSkipped(context: Context) {
        context.applicationContext.getSharedPreferences(PrefName, Context.MODE_PRIVATE)
            .edit().remove(KeySkippedTag).apply()
        _skippedTag.value = ""
    }

    fun lastCheckAt(context: Context): Long =
        context.applicationContext.getSharedPreferences(PrefName, Context.MODE_PRIVATE)
            .getLong(KeyLastCheckAt, 0L)

    fun markChecked(context: Context) {
        context.applicationContext.getSharedPreferences(PrefName, Context.MODE_PRIVATE)
            .edit().putLong(KeyLastCheckAt, System.currentTimeMillis()).apply()
    }
}
