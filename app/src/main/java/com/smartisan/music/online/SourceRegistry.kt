package com.smartisan.music.online

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [在线音乐] 平台注册表。
 *
 * 进程内注册所有可用 OnlineSource（原生内置 + 已启用的 Lua 插件）。
 * UI 从 [sources] 取列表渲染平台入口；播放层按 sourceId 反查 source 现取直链。
 */
object SourceRegistry {
    private val _sources = MutableStateFlow<List<OnlineSource>>(emptyList())
    val sources: StateFlow<List<OnlineSource>> = _sources

    /**
     * [1.4.47·同名去重+原生优先] 原生源（BiliSource/NeteaseSource 等内置适配器）
     * 的 canonical id 见 [NATIVE_IDS]。插件若声明了与之"同平台"的 id（如 bilibili-plugin、
     * plugin_bilibili），按平台归一，避免底栏出现「两个哔哩哔哩」。
     *
     * 规则：
     * 1. 精确同 sourceId → 后来者覆盖（保留原有幂等语义）。
     * 2. 平台 key 相同但 id 不同 → 原生源胜出；两个插件源时先注册者胜出。
     * 3. 平台 key 不同 → 共存（酷狗/网易/B站本来就是不同平台）。
     */
    private val NATIVE_IDS = setOf("bilibili", "netease", "kugou", "qq", "youtube", "spotify")
    private val NATIVE_CLASS_NAMES = setOf("BiliSource", "NeteaseSource", "KugouSource", "QQMusicSource", "YouTubeSource", "SpotifySource")

    internal fun platformKeyOf(source: OnlineSource): String {
        val id = source.sourceId.lowercase()
        val native = listOf("bilibili", "netease", "kugou", "qqmusic", "youtube", "spotify")
            .firstOrNull { id.contains(it) }
        if (native != null) return native
        // 从 displayName 兜底识别（插件 id 可能是 plugin_xxx）
        val name = source.displayName
        return when {
            name.contains("哔哩") || name.contains("bilibili", true) -> "bilibili"
            name.contains("网易") -> "netease"
            name.contains("酷狗") -> "kugou"
            name.contains("QQ音乐") -> "qqmusic"
            name.contains("YouTube", true) -> "youtube"
            name.contains("Spotify", true) -> "spotify"
            else -> id
        }
    }

    private fun isNative(source: OnlineSource): Boolean = isNativeSource(source)

    /**
     * [V156·原生源/插件源分组] 供 UI 区分两类来源展示：
     * 原生源=本项目内置（Kotlin 直连 B站/网易云 + 随包内置官方适配器），来自本项目 GitHub 仓库；
     * 插件源=从 Lazer 社区市场安装的 Lua 网关插件。
     */
    fun isNativeSource(source: OnlineSource): Boolean =
        source::class.java.simpleName in NATIVE_CLASS_NAMES || source.sourceId.lowercase() in NATIVE_IDS

    fun register(source: OnlineSource) {
        val key = platformKeyOf(source)
        val incomingNative = isNative(source)
        val kept = _sources.value.filterNot { existing ->
            existing.sourceId == source.sourceId || platformKeyOf(existing) == key
        }.toMutableList()
        // 若已有原生源且来的是插件，保留原生源
        val hasNative = _sources.value.any { platformKeyOf(it) == key && isNative(it) }
        if (hasNative && !incomingNative) return
        kept += source
        _sources.value = kept
    }

    fun unregister(sourceId: String) {
        _sources.value = _sources.value.filterNot { it.sourceId == sourceId }
    }

    fun get(sourceId: String): OnlineSource? = _sources.value.firstOrNull { it.sourceId == sourceId }

    fun clear() {
        _sources.value = emptyList()
    }
}
