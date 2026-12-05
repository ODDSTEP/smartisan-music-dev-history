package com.smartisan.music.data.tags

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import org.json.JSONObject

/**
 * [V165] 外挂歌词（用户手动挂载的 .lrc 文本）的**应用内覆盖层**。
 *
 * 与 [TagOverrideStore] 同构：把用户选择的歌词文本按 stableKey（优先，跨重扫稳定）
 * + mediaId（回退）+ uri（再回退）持久化到 SharedPreferences，不改动音频文件本体。
 * [com.smartisan.music.playback.NowPlayingLyricsRepository.load] 在在线歌词之后、
 * 内嵌歌词之前读取本覆盖层——用户手动挂载的歌词优先于文件内嵌歌词。
 *
 * 存的是原始 LRC 文本，交给 [com.smartisan.music.playback.parseEmbeddedLyricsText]
 * 统一解析（支持 [mm:ss.xx] / 增强 LRC / YRC），不另造解析器。
 */
internal object LyricsOverrideStore {

    private const val PREFS_NAME = "lyrics_overrides"
    private const val KEY_ENTRIES = "entries"

    /** 用户挂载的一条歌词 */
    data class LyricsOverride(val text: String)

    private val lock = Any()
    private var cache: Map<String, String>? = null

    /**
     * 挂载歌词。三个键都写：stableKey / mediaId / uri，最大化命中率。
     * 传空文本等价于移除。
     */
    fun put(
        context: Context,
        mediaId: String?,
        stableKey: String?,
        uri: String?,
        lrcText: String,
    ) {
        synchronized(lock) {
            val current = loadLocked(context).toMutableMap()
            val keys = listOf(
                stableKey?.trim()?.takeIf(String::isNotEmpty)?.let { "sk:$it" },
                mediaId?.trim()?.takeIf(String::isNotEmpty)?.let { "id:$it" },
                uri?.trim()?.takeIf(String::isNotEmpty)?.let { "uri:$it" },
            ).filterNotNull()
            if (lrcText.isBlank()) {
                keys.forEach { current.remove(it) }
                AppLog.i("Lyrics", "移除挂载歌词: $keys")
            } else {
                keys.forEach { current[it] = lrcText }
                AppLog.i("Lyrics", "挂载歌词: $keys (${lrcText.length} 字符)")
            }
            saveLocked(context, current)
        }
    }

    /** 查找歌词：stableKey → mediaId → uri 依次回退。 */
    fun get(context: Context, mediaId: String?, stableKey: String?, uri: String?): String? {
        synchronized(lock) {
            val entries = loadLocked(context)
            if (entries.isEmpty()) return null
            stableKey?.trim()?.takeIf(String::isNotEmpty)?.let { entries["sk:$it"]?.let { v -> return v } }
            mediaId?.trim()?.takeIf(String::isNotEmpty)?.let { entries["id:$it"]?.let { v -> return v } }
            uri?.trim()?.takeIf(String::isNotEmpty)?.let { entries["uri:$it"]?.let { v -> return v } }
            return null
        }
    }

    /** 是否已挂载（用于 UI 显示"已挂载/更换/移除"）。 */
    fun has(context: Context, mediaId: String?, stableKey: String?, uri: String?): Boolean =
        get(context, mediaId, stableKey, uri) != null

    private fun loadLocked(context: Context): Map<String, String> {
        cache?.let { return it }
        val json =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ENTRIES, null)
        val parsed = mutableMapOf<String, String>()
        if (!json.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(json)
                obj.keys().forEach { key ->
                    parsed[key] = obj.optString(key)
                }
            }.onFailure {
                AppLog.w("Lyrics", "读取挂载歌词失败: ${it.message}")
            }
        }
        cache = parsed
        return parsed
    }

    private fun saveLocked(context: Context, entries: Map<String, String>) {
        val obj = JSONObject()
        entries.forEach { (key, value) -> obj.put(key, value) }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENTRIES, obj.toString())
            .apply()
        cache = entries
    }
}
