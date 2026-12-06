package com.smartisan.music.online.plugin

import android.content.Context
import com.smartisan.music.online.*
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.OnlineSource.Capability

/**
 * [在线音乐·插件] 把 Lua 插件包装成 [OnlineSource]。
 *
 * 插件通过 call(operation, args) 返回 Lua table（转成 Map），本类把 Map 映射成统一模型。
 * 这样原生适配器（B站/网易云）与 Lua 插件在 UI/播放层完全等价，可无缝替换。
 */
class PluginSource(
    private val context: Context,
    private val runtime: PluginRuntime,
) : OnlineSource {
    private val manifest = runtime.manifest
    override val sourceId = manifest.id
    override val displayName = manifest.name
    override val capabilities: Set<Capability> = capabilitiesFrom(manifest)

    companion object {
        /**
         * [1.4.46·插件能力映射根治] Lazer 官方 manifest 的 capabilities 是小写
         * （search/playlists/favorites/lyrics/homeFeed/charts…），旧实现用
         * `replaceFirstChar{uppercase}` 得到 "Search"，而 Kotlin 枚举是全大写
         * `SEARCH`，valueOf 大小写敏感抛异常被吞 → 所有插件能力全丢、只剩强制
         * SEARCH（真机截图"所有插件只有搜索"真凶）。这里改 uppercase() 并补：
         * ① auth=["qr","cookie"] → LOGIN_QR/LOGIN_COOKIE（官方 manifest 登录能力
         *    放在 auth 字段，不在 capabilities）；
         * ② Lazer 别名 homeFeed/charts/recommendations/browseAlbums 等映射到现有枚举。
         * 纯函数便于契约测试锁死。
         */
        internal fun capabilitiesFrom(manifest: PluginManifest): Set<Capability> = buildSet {
            manifest.capabilities.forEach { name -> mapCapability(name)?.let(::add) }
            // 官方 manifest 的登录能力声明在 auth 数组里
            manifest.auth.forEach { name ->
                when (name.trim().lowercase()) {
                    "qr", "qrcode", "login_qr" -> add(Capability.LOGIN_QR)
                    "cookie", "login_cookie" -> add(Capability.LOGIN_COOKIE)
                }
            }
            add(Capability.SEARCH)
        }

        private fun mapCapability(raw: String): Capability? {
            val key = raw.trim().uppercase()
            // 先按枚举名精确匹配（SEARCH/PLAYLISTS/FAVORITES/LYRICS/...)
            runCatching { Capability.valueOf(key) }.getOrNull()?.let { return it }
            // 再认 Lazer 官方 manifest 的别名
            return when (key) {
                "HOMEFEED", "RECOMMENDATIONS", "CHARTS", "RADIO" -> Capability.RECOMMEND
                "ALBUM", "ALBUMS", "BROWSEALBUMS", "ALBUMSONGS" -> Capability.ARTISTS
                "PLAYLISTSONGS" -> Capability.PLAYLISTS
                "SETFAVORITE", "ADDTOPLAYLIST", "CREATEPLAYLIST" -> Capability.COLLECTION_MANAGE
                else -> null
            }
        }

        suspend fun create(context: Context, manifest: PluginManifest): OnlineSource? {
            val runtime = PluginRuntime(context, manifest, PluginManager.pluginDir(context, manifest.id))
            if (runtime.load() !is OnlineResult.Success) return null
            return PluginSource(context, runtime)
        }
    }

    private suspend fun call(op: String, args: Map<String, Any?> = emptyMap()): OnlineResult<Map<String, Any?>> =
        runtime.call(op, args)

    /** 统一处理：transport 错误 + 插件返回表里的 error 字段。 */
    private fun OnlineResult<Map<String, Any?>>.clean(): OnlineResult<Map<String, Any?>> = when (this) {
        is OnlineResult.Error -> this
        is OnlineResult.Success -> {
            @Suppress("UNCHECKED_CAST")
            val err = data["error"] as? Map<String, Any?>
            if (err == null) this
            else OnlineResult.Error(err["reason"]?.toString() ?: "插件错误")
        }
    }

    override suspend fun loginState(): OnlineResult<LoginState> {
        val r = call("session").clean()
        if (r is OnlineResult.Error) return OnlineResult.Success(LoginState(false))
        val map = (r as OnlineResult.Success).data
        val user = map["user"] as? Map<*, *>
        val logged = map["loggedIn"] as? Boolean ?: (user != null)
        return OnlineResult.Success(
            LoginState(
                loggedIn = logged,
                nickname = user?.get("nickname")?.toString().orEmpty(),
                avatarUrl = user?.get("avatar")?.toString(),
            ),
        )
    }

    override suspend fun logout() { call("logout") }

    override suspend fun loginCookie(cookie: String): OnlineResult<LoginState> {
        val r = call("loginCookie", mapOf("cookie" to cookie)).clean()
        return if (r is OnlineResult.Error) OnlineResult.Error(r.reason) else loginState()
    }

    override suspend fun qrKey(): OnlineResult<QrSession> {
        val keyMap = call("qrKey").clean()
        if (keyMap is OnlineResult.Error) {
            AppLog.w("PluginSource", "qrKey[$sourceId] 调用失败: ${keyMap.reason}")
            return OnlineResult.Error(keyMap.reason)
        }
        val data = (keyMap as OnlineResult.Success).data
        // [1.4.47·扫码容错] 兼容 {key=...} / 直接 return key（运行时包装成 value）两种形态
        val key = (data["key"] ?: data["value"] ?: data["qrcode_key"]).toString()
            .takeIf { it.isNotEmpty() && it != "null" }.orEmpty()
        if (key.isEmpty()) {
            // [V155·可观测] 把插件原始返回打出来，真机失败时能定位是 host.http 调用失败/
            // 白名单拒绝/接口返回 nil 的哪一环，不再只有一句笼统提示。
            AppLog.w(
                "PluginSource", "qrKey[$sourceId] 未取到 key，插件原始返回=$data",
            )
            return OnlineResult.Error("未取到二维码（登录接口被拦截或未实现），请用 Cookie 登录")
        }
        val urlMap = call("qrUrl", mapOf("key" to key)).clean()
        val url = if (urlMap is OnlineResult.Success) {
            (urlMap.data["url"] ?: urlMap.data["value"])?.toString().orEmpty()
        } else ""
        // [V158·可观测] qrUrl 是否返回、是否回退 key，都要落盘（不写 URL 明文，只记来源）。
        AppLog.i("PluginSource", "qrKey[$sourceId] 成功: keyLen=${key.length} qrUrl=${url.isNotEmpty()} 回退key=${url.isEmpty()}")
        // [V153·二维码空白修复] qrUrl 拿不到时退回 key 本身作为二维码内容，
        // 保证 QRCodeWriter 有非空输入，不再生成空白二维码。
        val qrContent = url.ifEmpty { key }
        return OnlineResult.Success(QrSession(key, qrContent, qrContent))
    }

    override suspend fun qrCheck(key: String): OnlineResult<QrCheckResult> {
        val r = call("qrCheck", mapOf("key" to key)).clean()
        if (r is OnlineResult.Error) return OnlineResult.Success(QrCheckResult.Error(r.reason))
        val map = (r as OnlineResult.Success).data
        // [V153·扫码登录修复] Lazer 插件 qrCheck 返回标量状态码（800=过期/801=等待/802=已扫待确认/803=成功），
        // 经 PluginRuntime 包装进 value；旧实现只读 map["status"] 文本 → 永远 Pending，扫码永远转圈。
        // 这里同时兼容三种形态：Lazer 数值码（value/status）、文本状态、以及带 userInfo 的 table。
        val code = (map["value"] ?: map["status"] ?: map["code"])?.toString()?.trim()
        val numeric = code?.toIntOrNull()
        val text = code?.lowercase()
        // [V158·可观测] 插件 qrCheck 原始返回码落盘，真机失败能判断是码值没识别还是请求失败。
        AppLog.i("PluginSource", "qrCheck[$sourceId] raw=$code keys=${map.keys}")
        val success = numeric == 803 || numeric == 200 ||
            text in setOf("success", "ok", "confirmed", "loggedin", "logged_in") ||
            map["token"] != null || map["userInfo"] != null || map["user"] != null
        val expired = numeric == 800 || numeric == -1 ||
            text in setOf("expired", "invalid", "timeout")
        return OnlineResult.Success(
            when {
                success -> QrCheckResult.Success(
                    LoginState(
                        loggedIn = true,
                        nickname = (map["nickname"] ?: map["userName"])?.toString().orEmpty(),
                    )
                )
                expired -> QrCheckResult.Expired
                else -> QrCheckResult.Pending // 801/802 或其余：继续轮询
            },
        )
    }

    override suspend fun search(query: String, page: Int): OnlineResult<OnlineSearchResult> {
        val r = call("search", mapOf("query" to query, "limit" to 30, "offset" to page * 30)).clean()
        if (r is OnlineResult.Error) return OnlineResult.Error(r.reason)
        val songs = ((r as OnlineResult.Success).data["songs"] as? List<*>) ?: emptyList<Any?>()
        val tracks = songs.mapNotNull { it as? Map<*, *> }.map { m -> trackFrom(m) }
        return OnlineResult.Success(OnlineSearchResult(tracks = tracks))
    }

    override suspend fun playlists(page: Int): OnlineResult<PageResult<OnlineCollection>> {
        val r = call("playlists", mapOf("limit" to 100, "offset" to page * 100)).clean()
        if (r is OnlineResult.Error) return OnlineResult.Error(r.reason)
        val list = ((r as OnlineResult.Success).data["playlists"] as? List<*>) ?: emptyList<Any?>()
        return OnlineResult.Success(
            PageResult(list.mapNotNull { it as? Map<*, *> }.map { m -> collectionFrom(m) }, false),
        )
    }

    override suspend fun collectionTracks(
        collectionId: String,
        page: Int,
        keyword: String,
    ): OnlineResult<PageResult<OnlineTrack>> {
        val r = call("playlistSongs", mapOf("id" to collectionId, "limit" to 100, "offset" to page * 100)).clean()
        if (r is OnlineResult.Error) return OnlineResult.Error(r.reason)
        val list = ((r as OnlineResult.Success).data["songs"] as? List<*>) ?: emptyList<Any?>()
        return OnlineResult.Success(
            PageResult(list.mapNotNull { it as? Map<*, *> }.map { m -> trackFrom(m) }, false),
        )
    }

    override suspend fun favorites(page: Int): OnlineResult<PageResult<OnlineTrack>> =
        collectionTracks("favorites", page)

    override suspend fun stream(track: OnlineTrack, quality: Int): OnlineResult<OnlineTrack> {
        val r = call("stream", mapOf("id" to track.id, "quality" to "high")).clean()
        if (r is OnlineResult.Error) return OnlineResult.Error(r.reason)
        val map = (r as OnlineResult.Success).data
        val url = map["url"]?.toString().orEmpty()
        if (url.isEmpty()) return OnlineResult.Error("插件未返回流地址")
        val headers = (map["headers"] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
        return OnlineResult.Success(track.copy(streamUrl = url, headers = headers))
    }

    override suspend fun lyrics(track: OnlineTrack): OnlineResult<List<String>> {
        val r = call("lyrics", mapOf("id" to track.id)).clean()
        if (r is OnlineResult.Error) return OnlineResult.Success(emptyList())
        val lines = ((r as OnlineResult.Success).data["lines"] as? List<*>)?.mapNotNull { it?.toString() }
            ?: emptyList()
        return OnlineResult.Success(lines)
    }

    private fun trackFrom(m: Map<*, *>): OnlineTrack = OnlineTrack(
        id = m["id"]?.toString().orEmpty(),
        title = m["title"]?.toString() ?: m["name"]?.toString().orEmpty(),
        artist = m["artist"]?.toString() ?: m["subtitle"]?.toString().orEmpty(),
        album = m["album"]?.toString().orEmpty(),
        artworkUrl = m["artwork"]?.toString()?.takeIf { it.startsWith("http") },
        durationMs = (m["duration"] as? Number)?.toLong() ?: 0L,
        sourceId = sourceId,
    )

    private fun collectionFrom(m: Map<*, *>): OnlineCollection = OnlineCollection(
        id = m["id"]?.toString().orEmpty(),
        title = m["title"]?.toString() ?: m["name"]?.toString().orEmpty(),
        description = m["description"]?.toString().orEmpty(),
        artworkUrl = m["artwork"]?.toString()?.takeIf { it.startsWith("http") },
        trackCount = (m["count"] as? Number)?.toInt() ?: 0,
        sourceId = sourceId,
    )
}
