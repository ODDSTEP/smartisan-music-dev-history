package com.smartisan.music.online

import com.smartisan.music.diagnostics.AppLog
import java.util.concurrent.ConcurrentHashMap

/**
 * [V169·在线流式播放] 流地址 → 请求头 注册表。
 *
 * 为什么需要：Media3 的 `MediaItem` 不携带 HTTP 请求头，而 B站 CDN 下载必须带
 * 桌面 UA + 视频页 Referer（实测 Android UA 全节点 403）。播放桥取流成功后把
 * 「URL → 头」登记在这里，`TranscodingDataSource.open()` 对 http(s) URI 查表，
 * 用 `DataSpec.setHttpRequestHeaders(...)` 注入给 `DefaultHttpDataSource`，
 * 从而让播放器直接拉流（边下边播、不落盘），而不是先整首下载再播。
 *
 * 生命周期：URL 自带签名与时效（B站约 2 小时），过期即失效；这里按 URL 去重覆盖，
 * 超过 [MAX_ENTRIES] 时清理最早写入项，避免长期驻留。
 */
object OnlineStreamHeaders {
    private const val TAG = "OnlineStreamHeaders"
    private const val MAX_ENTRIES = 128

    private val map = LinkedHashMap<String, Map<String, String>>(16, 0.75f, true)

    /** headers 形如 ["Referer: https://...", "User-Agent: Mozilla/5.0 ..."]，解析成 Map。 */
    fun register(url: String, headers: List<String>) {
        if (url.isBlank()) return
        val parsed = LinkedHashMap<String, String>()
        headers.forEach { h ->
            val idx = h.indexOf(':')
            if (idx > 0) {
                val k = h.substring(0, idx).trim()
                val v = h.substring(idx + 1).trim()
                if (k.isNotEmpty() && v.isNotEmpty()) parsed[k] = v
            }
        }
        if (parsed.isEmpty()) return
        synchronized(map) {
            map[url] = parsed
            while (map.size > MAX_ENTRIES) {
                val first = map.keys.firstOrNull() ?: break
                map.remove(first)
            }
        }
        AppLog.i(TAG, "登记流请求头 host=${OnlineHttpClient.hostOf(url)} 头数=${parsed.size}")
    }

    /** 取该 URL 的请求头；未登记返回空 Map（普通 http 直链照常可播）。 */
    fun headersFor(url: String): Map<String, String> {
        synchronized(map) { return map[url] ?: emptyMap() }
    }
}
