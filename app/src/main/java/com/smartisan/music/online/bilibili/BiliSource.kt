package com.smartisan.music.online.bilibili

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.*
import com.smartisan.music.online.OnlineSource.Capability
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * [在线音乐·B站] 原生适配器，实现 [OnlineSource]。
 *
 * API 移植自 MIT 开源插件 kumthor/lazer-plugin-bilibili（v0.6.1），
 * 用 OkHttp+Gson 重写，避免引入 Lua 运行时的启动/内存开销；与插件系统共用
 * 同一 OnlineSource 契约，未来可无缝被 Lua 插件替换/扩展。
 *
 * 亮点：playlists() 调 created/list-all 列出**全部**收藏夹（解决用户"选别的收藏夹"），
 * 不再只显示默认收藏夹。
 */
class BiliSource(private val context: Context) : OnlineSource {
    override val sourceId = "bilibili"
    override val displayName = "哔哩哔哩"
    override val capabilities = setOf(
        Capability.SEARCH,
        Capability.LOGIN_QR,
        Capability.LOGIN_COOKIE,
        Capability.PLAYLISTS,
        Capability.FAVORITES,
        Capability.LYRICS,
        Capability.ARTISTS,
        Capability.COLLECTION_MANAGE,
        Capability.COLLECTION_SORT,
        Capability.COLLECTION_EDIT,
    )

    companion object {
        private const val TAG = "BiliSource"
        private const val API = "https://api.bilibili.com"
        private const val PASSPORT = "https://passport.bilibili.com"
        private const val REFERER = "https://www.bilibili.com"

        /**
         * [V169·403 根治] B站 CDN（upos-*）对 DASH 音频流做 **UA 白名单**校验：
         * 实测（2026-12-06，日志 BV1jSudzfEAV 等 5 首真实曲目）——
         *  · 仅 Android UA（旧 DEFAULT_UA）→ 403，6 个 CDN 节点全拒，带 Cookie/Origin/Range 也 403；
         *  · 桌面 Chrome UA + 视频页 Referer → 200/206，5 首 ×3 次全部成功。
         * 旧实现 v1.4.52→v1.4.56 反复加 Cookie/Origin/备用节点/退避重试全无效，方向错在 UA。
         * 只在「取流 + 下载流」用桌面 UA；API（view/playurl/搜索）仍用 Android UA，避免动已调通的风控面。
         */
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val CRED_KEY = "bili_cred"

        // [V157·412根治] B站 WAF 要求访客指纹 Cookie（buvid3/buvid4），缺失直接回 HTTP 412。
        // 匿名即可从 /x/frontend/finger/spi 获取，无需登录；内存缓存 12h，进程内复用。
        @Volatile
        private var visitorCookie: String = ""
        private var visitorFetchedAtMs = 0L
        private const val VISITOR_TTL_MS = 12L * 60 * 60 * 1000

        /**
         * [V164] 秒（可含小数，B站字幕 from 为浮点秒）→ LRC 时间标签 `[mm:ss.xx]`。
         * xx 为百分秒（两位），与 NowPlayingLyricsRepository.parseOnlineLyricLine 正则及
         * LrcTimestampRegex 兼容，静态实现便于纯 JVM 契约测试直接调用。
         */
        internal fun formatLrcTimestamp(seconds: Double): String {
            val totalMs = (seconds * 1000.0).toLong().coerceAtLeast(0L)
            val min = totalMs / 60_000L
            val sec = (totalMs % 60_000L) / 1000L
            val centis = (totalMs % 1000L) / 10L
            return "[%02d:%02d.%02d]".format(min, sec, centis)
        }
    }

    /**
     * [V157] 确保拿到 B站访客指纹（buvid3/buvid4），写进内存缓存。
     * 失败不阻塞主流程——只是这次请求可能仍被风控，下次会重试。
     */
    private suspend fun ensureVisitorCookie() {
        if (visitorCookie.isNotEmpty() && System.currentTimeMillis() - visitorFetchedAtMs < VISITOR_TTL_MS) return
        val resp = OnlineHttpClient.get("$API/x/frontend/finger/spi", referer = REFERER)
        if (resp is OnlineResult.Success) {
            runCatching {
                val d = JSONObject(resp.data.body).optJSONObject("data") ?: return
                val b3 = d.optString("b_3")
                val b4 = d.optString("b_4")
                if (b3.isNotEmpty() && b4.isNotEmpty()) {
                    visitorCookie = "buvid3=$b3; buvid4=$b4"
                    visitorFetchedAtMs = System.currentTimeMillis()
                    AppLog.i(TAG, "访客指纹已更新")
                }
            }.onFailure { AppLog.w(TAG, "访客指纹解析失败: ${it.message}") }
        }
    }

    /** 登录 Cookie + 访客指纹合并，供所有 B站请求的 Cookie 头使用。 */
    private fun requestCookie(): String =
        listOf(visitorCookie, loadCred()?.cookie.orEmpty()).filter { it.isNotBlank() }.joinToString("; ")

    // ---- 凭据（Cookie + mid） ----
    private data class Cred(val cookie: String, val mid: String, val nickname: String, val avatar: String)
    private fun loadCred(): Cred? = OnlineCredentialStore.load(context, CRED_KEY)?.let { raw ->
        runCatching {
            val j = JSONObject(raw)
            Cred(j.optString("cookie"), j.optString("mid"), j.optString("nickname"), j.optString("avatar"))
        }.getOrNull()
    }
    private fun saveCred(c: Cred) {
        val j = JSONObject().apply {
            put("cookie", c.cookie); put("mid", c.mid); put("nickname", c.nickname); put("avatar", c.avatar)
        }
        OnlineCredentialStore.save(context, CRED_KEY, j.toString())
    }
    private fun cookieHeader(): String = loadCred()?.cookie.orEmpty()

    /**
     * [1.4.47·-400根治] WBI 签名请求。salt（mixin key）过期时 B站可能回 -400/-403/-412，
     * 旧代码只在 -403/-412 清缓存，导致 -400 一直用失效 salt → 搜索永远失败。
     * 这里统一：命中签名相关错误码时清 salt 重试一次（成本极低，且不改变正常路径）。
     */
    private suspend fun signedGet(
        path: String,
        params: Map<String, String>,
        referer: String = REFERER,
    ): OnlineResult<JSONObject> {
        val first = signedGetOnce(path, params, referer)
        if (first is OnlineResult.Error && isSignRelatedError(first.reason)) {
            BiliWbiSigner.invalidate()
            return signedGetOnce(path, params, referer)
        }
        return first
    }

    private suspend fun signedGetOnce(
        path: String,
        params: Map<String, String>,
        referer: String = REFERER,
    ): OnlineResult<JSONObject> {
        // [V157] WBI 签名 + 访客指纹双保险：签名防 -352、指纹防 HTTP 412。
        ensureVisitorCookie()
        val signed = when (val r = BiliWbiSigner.sign(params)) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return OnlineResult.Error(r.reason)
        }
        val resp = when (val r = OnlineHttpClient.get(
            "$API$path?$signed",
            referer = referer,
            headers = listOf("Cookie: ${requestCookie()}"),
        )) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return OnlineResult.Error(r.reason)
        }
        return parseBiliBody(resp.body)
    }

    /** 纯函数：错误文案里的 B站码是否属于"签名/salt 失效"族（-400/-403/-412/-352）。 */
    internal fun isSignRelatedError(reason: String): Boolean =
        listOf("-400", "-403", "-412", "-352").any { reason.contains(it) }

    private suspend fun plainGet(path: String, query: String = ""): OnlineResult<JSONObject> {
        ensureVisitorCookie()
        val url = "$API$path" + if (query.isEmpty()) "" else "?$query"
        val resp = when (val r = OnlineHttpClient.get(
            url, referer = REFERER, headers = listOf("Cookie: ${requestCookie()}"),
        )) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return OnlineResult.Error(r.reason)
        }
        return parseBiliBody(resp.body)
    }

    private fun parseBiliBody(body: String): OnlineResult<JSONObject> = runCatching {
        val j = JSONObject(body)
        val code = j.optInt("code", -1)
        if (code != 0) {
            if (code == -403 || code == -412) BiliWbiSigner.invalidate()
            OnlineResult.Error("B站接口错误 $code: ${j.optString("message", "")}")
        } else OnlineResult.Success(j.optJSONObject("data") ?: JSONObject())
    }.getOrElse { OnlineResult.Error("解析失败: ${it.message}") }

    // ---- 登录 ----
    override suspend fun loginState(): OnlineResult<LoginState> = withContext(Dispatchers.IO) {
        val cred = loadCred()
        if (cred == null || cred.cookie.isEmpty()) {
            OnlineResult.Success(LoginState(false))
        } else {
            // 用 nav 校验 Cookie 是否仍有效
            val resp = OnlineHttpClient.get(
                "$API/x/web-interface/nav", referer = REFERER,
                headers = listOf("Cookie: ${cred.cookie}"),
            )
            val valid = when (resp) {
                is OnlineResult.Success -> runCatching {
                    val j = JSONObject(resp.data.body)
                    j.optInt("code", -1) == 0 && j.optJSONObject("data")?.optBoolean("isLogin") == true
                }.getOrDefault(false)
                else -> false
            }
            if (!valid) {
                OnlineCredentialStore.clear(context, CRED_KEY)
                OnlineResult.Success(LoginState(false))
            } else {
                OnlineResult.Success(LoginState(true, cred.nickname, cred.avatar))
            }
        }
    }

    override suspend fun logout() {
        OnlineCredentialStore.clear(context, CRED_KEY)
        BiliWbiSigner.invalidate()
    }

    override suspend fun loginCookie(cookie: String): OnlineResult<LoginState> = withContext(Dispatchers.IO) {
        if (!cookie.contains("SESSDATA")) {
            return@withContext OnlineResult.Error("Cookie 需包含 SESSDATA")
        }
        val resp = OnlineHttpClient.get(
            "$API/x/web-interface/nav", referer = REFERER,
            headers = listOf("Cookie: $cookie"),
        )
        when (resp) {
            is OnlineResult.Success -> runCatching {
                val j = JSONObject(resp.data.body)
                if (j.optInt("code", -1) != 0) {
                    OnlineResult.Error("Cookie 无效: ${j.optString("message")}")
                } else {
                    val data = j.optJSONObject("data") ?: JSONObject()
                    val mid = data.optLong("mid").toString()
                    saveCred(Cred(cookie, mid, data.optString("uname"), data.optString("face")))
                    OnlineResult.Success(LoginState(true, data.optString("uname"), data.optString("face")))
                }
            }.getOrElse { OnlineResult.Error(it.message ?: "登录失败") }
            is OnlineResult.Error -> OnlineResult.Error(resp.reason)
        }
    }

    override suspend fun qrKey(): OnlineResult<QrSession> = withContext(Dispatchers.IO) {
        val resp = when (val r = OnlineHttpClient.get(
            "$PASSPORT/x/passport-login/web/qrcode/generate", referer = REFERER,
        )) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        runCatching {
            val j = JSONObject(resp.body)
            val apiCode = j.optInt("code", -1)
            AppLog.i(TAG, "qrKey 返回 code=$apiCode bodyLen=${resp.body.length}")
            if (apiCode != 0) return@runCatching OnlineResult.Error("二维码获取失败(code=$apiCode)")
            val data = j.optJSONObject("data") ?: return@runCatching OnlineResult.Error("无二维码数据")
            val url = data.optString("url")
            AppLog.i(TAG, "qrKey 成功: urlLen=${url.length} keyLen=${data.optString("qrcode_key").length}")
            OnlineResult.Success(QrSession(data.optString("qrcode_key"), url, url))
        }.getOrElse { OnlineResult.Error(it.message ?: "二维码失败") }
    }

    override suspend fun qrCheck(key: String): OnlineResult<QrCheckResult> = withContext(Dispatchers.IO) {
        val resp = when (val r = OnlineHttpClient.get(
            "$PASSPORT/x/passport-login/web/qrcode/poll?qrcode_key=$key", referer = REFERER,
        )) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        runCatching {
            val j = JSONObject(resp.body)
            val topCode = j.optInt("code", -1)
            val data = j.optJSONObject("data") ?: return@runCatching OnlineResult.Error("轮询无数据(code=$topCode)")
            // [V158·可观测] 轮询每次的业务 code 落盘：86101未扫/86090已扫待确认/86038过期/0成功。
            AppLog.i(TAG, "qrCheck code=${data.optInt("code")} top=$topCode")
            when (data.optInt("code")) {
                0 -> {
                    val url = data.optString("url")
                    // 合并所有 Set-Cookie（B站扫码返回多个：SESSDATA/bili_jct/DedeUserID…），
                    // 每个只取 name=value 段，去掉 Path/Domain/Expires 等属性。
                    val cookie = resp.headers.filterKeys { it.equals("Set-Cookie", true) }
                        .values.flatten()
                        .joinToString("; ") { it.substringBefore(';').trim() }
                    // poll 成功后需再取一次 nav 拿用户信息
                    val state = if (cookie.isNotEmpty()) {
                        val nav = OnlineHttpClient.get(
                            "$API/x/web-interface/nav", referer = REFERER,
                            headers = listOf("Cookie: $cookie"),
                        )
                        var nick = ""; var face = ""; var mid = ""
                        if (nav is OnlineResult.Success) runCatching {
                            val nd = JSONObject(nav.data.body).optJSONObject("data") ?: JSONObject()
                            nick = nd.optString("uname"); face = nd.optString("face"); mid = nd.optLong("mid").toString()
                        }
                        saveCred(Cred(cookie, mid, nick, face))
                        LoginState(true, nick, face)
                    } else LoginState(true)
                    OnlineResult.Success(QrCheckResult.Success(state))
                }
                86101 -> OnlineResult.Success(QrCheckResult.Pending) // 未扫码
                86090 -> OnlineResult.Success(QrCheckResult.Pending) // 已扫码未确认
                86038 -> OnlineResult.Success(QrCheckResult.Expired)
                else -> OnlineResult.Success(QrCheckResult.Error(data.optString("message", "二维码异常")))
            }
        }.getOrElse { OnlineResult.Error(it.message ?: "轮询失败") }
    }

    // ---- 搜索 ----
    override suspend fun search(query: String, page: Int): OnlineResult<OnlineSearchResult> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext OnlineResult.Success(OnlineSearchResult())
            // [1.4.47·-400根治] web_location 是 wbi/search/type 必备参数（缺了部分环境回 -400）；
            // page_size 对 search/type 用默认 20，不额外放大以免触发风控。
            val data = when (val r = signedGet(
                "/x/web-interface/wbi/search/type",
                mapOf(
                    "search_type" to "video",
                    "keyword" to query,
                    "page" to (page + 1).toString(), // B站页码从 1 起
                    "web_location" to "333.1142",
                ),
            )) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            }
            // [1.4.47·搜索修复] wbi/search/type 的 data.result 直接就是视频数组（不是对象）。
            // 旧代码把它当 JSONObject 取 optJSONObject("result") → 永远 null → 搜索永远空。
            // 兼容两种形态：直接数组 / 包在 result 对象里（个别 search_type）。
            val songs = mutableListOf<OnlineTrack>()
            val arr = data.optJSONArray("result")
                ?: data.optJSONObject("result")?.let { r ->
                    r.optJSONArray("data") ?: r.optJSONArray("video")
                } ?: JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val bvid = item.optString("bvid")
                if (bvid.isEmpty()) continue
                songs += OnlineTrack(
                    id = bvid,
                    title = unescape(item.optString("title")),
                    artist = item.optString("author"),
                    artistId = item.optLong("mid").takeIf { it > 0 }?.toString() ?: "",
                    artworkUrl = item.optString("pic").takeIf { it.startsWith("http") },
                    durationMs = parseDuration(item.optString("duration")),
                    sourceId = sourceId,
                )
            }
            OnlineResult.Success(OnlineSearchResult(tracks = songs))
        }

    // ---- 收藏夹（全部，用户可选） ----
    override suspend fun playlists(page: Int): OnlineResult<PageResult<OnlineCollection>> =
        withContext(Dispatchers.IO) {
            val mid = loadCred()?.mid
            if (mid.isNullOrEmpty()) return@withContext OnlineResult.Error("请先登录 B站")
            // [V152·收藏夹根治] 只列「自己创建的收藏夹」（created/list-all，含默认夹/私密夹）。
            // 删除 collected/list——那是「收藏的别人的收藏夹/系列」，用户明确不要出现。
            // id 字段用 "id"（mlid 完整 id），不是 "media_id"；默认夹也必须在这里。
            val items = mutableListOf<OnlineCollection>()
            val seenIds = mutableSetOf<String>()
            fun appendFrom(arr: org.json.JSONArray?) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val f = arr.optJSONObject(i) ?: continue
                    val mlid = f.optLong("id").takeIf { it > 0 }?.toString()
                        ?: f.optLong("media_id").takeIf { it > 0 }?.toString()
                        ?: continue
                    if (!seenIds.add(mlid)) continue
                    val title = f.optString("title")
                    if (title.isEmpty()) continue
                    items += OnlineCollection(
                        id = mlid,
                        title = title,
                        description = f.optString("intro"),
                        artworkUrl = f.optString("cover").takeIf { it.startsWith("http") },
                        trackCount = f.optInt("media_count"),
                        sourceId = sourceId,
                        privacy = f.optInt("privacy", 1), // [V173] 撤销编辑收藏夹需恢复原可见范围
                    )
                }
            }
            when (val r = OnlineHttpClient.get(
                "$API/x/v3/fav/folder/created/list-all?up_mid=$mid&type=2",
                referer = REFERER, headers = listOf("Cookie: ${cookieHeader()}"),
            )) {
                is OnlineResult.Success -> when (val p = parseBiliBody(r.data.body)) {
                    is OnlineResult.Success -> {
                        val d = p.data
                        appendFrom(d.optJSONArray("list"))
                        // 个别返回结构把列表放在 info
                        if (items.isEmpty()) appendFrom(d.optJSONObject("info")?.optJSONArray("list"))
                    }
                    else -> Unit
                }
                else -> Unit
            }
            if (items.isEmpty()) return@withContext OnlineResult.Error("未获取到收藏夹，请检查登录态")
            OnlineResult.Success(PageResult(items, hasMore = false))
        }

    override suspend fun collectionTracks(
        collectionId: String,
        page: Int,
        keyword: String,
    ): OnlineResult<PageResult<OnlineTrack>> = withContext(Dispatchers.IO) {
        // [V152] keyword 走资源搜索 URL 编码；只在该收藏夹内过滤，绝不查本地库。
        val kw = java.net.URLEncoder.encode(keyword, "UTF-8")
        val resp = when (val r = OnlineHttpClient.get(
            // [1.4.47·夹内空修复] ps 定义域 1~20，旧值超出上限被 B站拒（-400/空）→ 收藏夹显示空。
            // [V152·分页] pn 从 1 起（page+1），has_more 驱动上拉加载；keyword 仅夹内过滤。
            "$API/x/v3/fav/resource/list?media_id=$collectionId&pn=${page + 1}&ps=20&keyword=$kw&order=mtime&type=0&tid=0&platform=web",
            referer = REFERER, headers = listOf("Cookie: ${cookieHeader()}"),
        )) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        val data = when (val r = parseBiliBody(resp.body)) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        val arr = data.optJSONArray("medias") ?: JSONArray()
        val tracks = mutableListOf<OnlineTrack>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            tracks += trackFromFavItem(m)
        }
        val hasMore = data.optBoolean("has_more", false)
        OnlineResult.Success(PageResult(tracks, hasMore, page + 1))
    }

    override suspend fun favorites(page: Int): OnlineResult<PageResult<OnlineTrack>> = withContext(Dispatchers.IO) {
        // B站"我喜欢的"是特殊收藏夹，media_id 需从 space 拿；这里用 uid 拼
        val mid = loadCred()?.mid ?: return@withContext OnlineResult.Error("请先登录")
        collectionTracks("$mid", page) // 兜底：实际路由由 playlists 里的 rid 区分，见实现注释
    }

    private fun trackFromFavItem(m: JSONObject): OnlineTrack {
        val bvid = m.optString("bvid")
        val cid = m.optLong("cid").toString()
        val owner = m.optJSONObject("owner")
        return OnlineTrack(
            id = if (cid != "0") "$bvid:$cid" else bvid,
            title = m.optString("title"),
            artist = owner?.optString("name") ?: m.optString("author"),
            artistId = owner?.optLong("mid")?.takeIf { it > 0 }?.toString() ?: "",
            artworkUrl = m.optString("cover").takeIf { it.startsWith("http") },
            durationMs = m.optInt("duration") * 1000L,
            sourceId = sourceId,
        )
    }

    /**
     * [V174·查看UP主] 收藏夹列表（x/v3/fav/resource/list）的 media 不带 owner，
     * 所以 track.artistId/artist 恒空，点"查看UP主"只会弹"没有信息"。
     * 用 bvid 调官方详情接口 /x/web-interface/view 反查 data.owner.mid/name（该接口无需 WBI 签名，
     * 2026-12-06 联网核对：返回 owner.mid/name/face）。有 midpoint 就直接用，省一次请求。
     */
    override suspend fun resolveUploader(track: OnlineTrack): OnlineResult<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            // 只有 mid 已经拿到才省请求；仅有名字（收藏夹 author 字段常见）仍要反查 mid，
            // 否则会退化成"按名字搜索"而不是直达 UP 主主页。
            if (track.artistId.isNotBlank()) {
                return@withContext OnlineResult.Success(track.artistId to track.artist)
            }
            val bvid = track.id.substringBefore(':')
            if (bvid.isBlank()) return@withContext OnlineResult.Success("" to "")
            val resp = when (val r = OnlineHttpClient.get(
                "$API/x/web-interface/view?bvid=$bvid",
                referer = REFERER,
                headers = listOf("Cookie: ${cookieHeader()}"),
            )) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            }
            val data = when (val r = parseBiliBody(resp.body)) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            }
            val owner = data.optJSONObject("owner")
            val mid = owner?.optLong("mid")?.takeIf { it > 0 }?.toString().orEmpty()
            val name = owner?.optString("name").orEmpty()
            OnlineResult.Success(mid to name)
        }

    // ---- 播放直链（DASH 音频，FLAC 优先） ----
    override suspend fun stream(track: OnlineTrack, quality: Int): OnlineResult<OnlineTrack> = withContext(Dispatchers.IO) {
        val (bvid, idCid) = parseId(track.id)
        if (bvid.isEmpty()) return@withContext OnlineResult.Error("无效视频 ID")
        // [V160·-400根治] playurl 强制需要 cid。收藏夹列表接口 /x/v3/fav/resource/list 返回的
        // medias[].cid 常为 0，trackFromFavItem 只能生成纯 bvid（无 ":cid"）；旧 stream 只带 bvid
        // 不带 cid → B站直接回 {"code":-400,"message":"请求错误"}，全部曲目被跳过（真机日志铁证
        // 18 首全 -400/成功 0，尽管已装 v1.4.51 的 WBI+buvid+Referer 三修）。
        // lazer/PiliPlus 的取流都先按 bvid 调 view 拿真实 cid 再 playurl，这里对齐。
        // [V173] 抽成公共方法，历史/心跳上报同样需要 cid（/x/v2/history/report 必传）。
        val cid = when (val r = resolveCid(bvid, idCid)) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        // [V157·412根治] playurl 改走 WBI 签名（signedGet 内含访客指纹+失效重试），
        // 旧代码用裸 GET 无 w_rid/wts + 无 buvid → B站 WAF 直接 HTTP 412，收藏夹曲目全被跳过。
        val params = mutableMapOf(
            "bvid" to bvid, "cid" to cid, "qn" to "80", "fnval" to "4048", "fnver" to "0", "fourk" to "1",
        )
        // Referer 精确到视频页（WAF 校验 Referer 与目标视频一致，只到主域部分环境回 412）
        val videoReferer = "$REFERER/video/$bvid"
        val data = when (val r = signedGet("/x/player/playurl", params, referer = videoReferer)) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        val dash = data.optJSONObject("dash")
        var url = ""
        var mime = "audio/mp4"
        // [V167] 备用 CDN 节点：B站 dash.audio[] 的 backup_url 是其它 upos/mcdn 节点。
        // 真机日志铁证（v1.4.55）：主节点 xy58x222x46x26xy.mcdn.bilivideo.cn:8082 连接失败/403，
        // 而 backup_url 里通常还有可用节点。旧代码只读 baseUrl、丢掉 backup_url → 主节点一挂全挂。
        val backups = mutableListOf<String>()
        fun collectBackups(a: JSONObject?) {
            if (a == null) return
            val arr = a.optJSONArray("backup_url") ?: a.optJSONArray("backupUrl")
            if (arr != null) for (i in 0 until arr.length()) {
                val u = arr.optString(i).takeIf { it.isNotBlank() } ?: continue
                val normalized = if (u.startsWith("//")) "https:$u" else u
                if (normalized !in backups) backups.add(normalized)
            }
        }
        // [V173·下载品质] quality=0(最高可用) 走 FLAC 无损 + 最高码率；其余档跳过 FLAC 按需降码率。
        val flac = dash?.optJSONObject("flac")?.optJSONObject("audio")
        if (quality == 0 && flac != null) {
            url = flac.optString("baseUrl", flac.optString("base_url"))
            mime = "audio/flac"
            collectBackups(flac)
        }
        if (url.isEmpty()) {
            val audios = dash?.optJSONArray("audio")
            if (audios != null && audios.length() > 0) {
                // 目标码率：高=最高(不限)、中=132K 档、省空间=64K 档；按 id 优先，找不到再退回最高。
                val targetId =
                    when (quality) {
                        2 -> 30232 // 132K
                        3 -> 30216 // 64K
                        else -> null // 最高/高：取码率最高
                    }
                var best: JSONObject? = null
                var bestBitrate = -1
                for (i in 0 until audios.length()) {
                    val a = audios.optJSONObject(i) ?: continue
                    val br = a.optInt("bandwidth", 0)
                    val id = a.optInt("id")
                    if (targetId != null && id == targetId) { best = a; break }
                    if (targetId == null && br > bestBitrate) { bestBitrate = br; best = a }
                }
                best?.let {
                    url = it.optString("baseUrl", it.optString("base_url"))
                    collectBackups(it)
                }
            }
        }
        // DURL 兜底（老接口 mp4）
        if (url.isEmpty()) {
            val durl = data.optJSONArray("durl")
            if (durl != null && durl.length() > 0) {
                url = durl.optJSONObject(0)?.optString("url").orEmpty()
            }
        }
        if (url.isEmpty()) return@withContext OnlineResult.Error("无可用音频流（可能需要大会员）")
        if (url.startsWith("//")) url = "https:$url"
        // [V161·流403根治] 真机日志铁证（v1.4.52）：view 补 cid 成功、playurl 也拿到音频 URL，
        // 但最后一步下载流时 CDN 回 403（"跳过缓存失败曲目 xxx (流请求 HTTP 403)"）——根因是
        // 这里返回的 headers 只有 Referer+UA，缺 Cookie（buvid3/buvid4 访客指纹 + 登录 Cookie）。
        // B站 upos CDN 校验会话指纹：取流 URL 虽带鉴权参数，但下载时仍要求与 playurl 同款 Cookie，
        // 缺失即 403 防盗链。lazer 插件能播正是因为它下载流时带全 header。这里对齐：Cookie + Referer + UA 全套带上。
        // [V167·可观测] 打点主节点域名 + 备用节点数：以后日志能直接看出「主节点是谁、有没有备用可切」。
        val mainHost = runCatching { java.net.URI(url).host }.getOrDefault(url.take(48))
        AppLog.i(TAG, "音频流已解析 bvid=$bvid cid=$cid mainHost=$mainHost 备用节点=${backups.size} 带Cookie下载")
        OnlineResult.Success(
            track.copy(
                streamUrl = url,
                backupStreamUrls = backups,
                streamMime = mime,
                headers = listOf(
                    "Referer: $videoReferer",
                    // [V169·403 根治] 必用桌面 UA：Android UA 被 upos CDN 全节点 403（实测见 DESKTOP_UA）
                    "User-Agent: $DESKTOP_UA",
                    "Cookie: ${requestCookie()}",
                    "Origin: $REFERER",
                ),
            ),
        )
    }

    override suspend fun lyrics(track: OnlineTrack): OnlineResult<List<String>> = withContext(Dispatchers.IO) {
        // B站字幕接口需先拿 cid → /x/player/v2 取 subtitle.subtitles → 下载 ai-zh ass/json
        val (bvid, cidStr) = parseId(track.id)
        if (bvid.isEmpty()) return@withContext OnlineResult.Success(emptyList())
        var videoDurationSec = 0L
        val cid = if (cidStr.isNotEmpty()) cidStr else {
            val view = when (val r = plainGet("/x/web-interface/view", "bvid=$bvid")) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Success(emptyList())
            }
            videoDurationSec = view.optLong("duration")
            view.optLong("cid").toString()
        }
        // [V171] 必须走 wbi 签名接口；无签名版会返回空 url 或别的视频的字幕。
        var v2 = when (val r = plainGet("/x/player/wbi/v2", wbiQuery(mapOf("bvid" to bvid, "cid" to cid)))) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> null
        }
        if (v2 == null || v2.optJSONObject("subtitle")?.optJSONArray("subtitles")?.length() == 0) {
            // 降级：签名失败时退回旧接口（可能拿不到字幕，但不要因此完全无歌词）
            v2 = when (val r = plainGet("/x/player/v2", "bvid=$bvid&cid=$cid")) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Success(emptyList())
            }
        }
        val subs = v2.optJSONObject("subtitle")?.optJSONArray("subtitles") ?: return@withContext OnlineResult.Success(emptyList())
        // [V170·对齐 B站「听视频」] 选轨优先级：UP主上传的中文 > AI 中文 > 其他人工 > 其他。
        // 旧实现无脑优先 ai-zh：视频同时有人工字幕时，会把 AI 识别的整段口播当歌词（实测 438 行），
        // 与听视频模式显示的字幕不一致 —— 用户看到的就是「歌词全是错的」。
        var subUrl = ""
        var pickedLan = ""
        var bestScore = -1
        for (i in 0 until subs.length()) {
            val s = subs.optJSONObject(i) ?: continue
            val lan = s.optString("lan").lowercase()
            val aiStatus = s.optInt("ai_status", 0)
            val isAi = lan.startsWith("ai-") || aiStatus != 0
            val isZh = lan.contains("zh")
            val u0 = s.optString("subtitle_url")
            if (u0.isEmpty()) continue
            val score = when {
                isZh && !isAi -> 40   // UP主上传的中文字幕：与听视频默认显示一致
                isZh && isAi -> 30    // AI 中文
                !isAi -> 20           // 其他人工字幕
                else -> 10
            }
            if (score > bestScore) {
                bestScore = score
                pickedLan = lan
                subUrl = if (u0.startsWith("//")) "https:$u0" else u0
            }
        }
        if (subUrl.isEmpty()) return@withContext OnlineResult.Success(emptyList())
        AppLog.i(TAG, "字幕轨选择: 共${subs.length()}轨 选中=$pickedLan")
        val resp = OnlineHttpClient.get(subUrl, referer = REFERER)
        when (resp) {
            is OnlineResult.Success -> {
                val lines = runCatching {
                    val j = JSONObject(resp.data.body)
                    val body = j.optJSONArray("body") ?: JSONArray()
                    // [V164·听视频字幕歌词] 旧实现只取 content 丢掉 from 时间轴 →
                    // NowPlayingLyricsRepository 解析成 isTimeSynced=false，歌词不会随时间滚动。
                    // 对齐 B站「听视频」效果：把每行 from（视频时间轴秒，与 DASH 音频共用 PTS）
                    // 转成 [mm:ss.xx]content，现有在线歌词管道会解析成带 timestampMs 的同步行，
                    // 大播放页歌词据此逐行高亮滚动。缺 from 的行回退为纯文本（不破坏无字幕时间轴视频）。
                    (0 until body.length()).mapNotNull { i ->
                        val item = body.optJSONObject(i) ?: return@mapNotNull null
                        val raw = item.optString("content").takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        // [V171] 用户对照 B站 App 截图确认：AI 字幕原样就带「♪ … ♪」，
                        // 所以**一个字都不许改**。这里只跳过「整行只有符号/空白」的空行，
                        // 绝不裁剪 ♪ —— 上一版把 ♪ 修掉了，等于篡改用户要的字幕原文。
                        val content = raw.trim()
                        if (content.isEmpty() || content.all { it in "♪♫.。…·-—~～、,， \u00A0" }) {
                            return@mapNotNull null
                        }
                        val fromSec = item.optDouble("from", -1.0)
                        if (fromSec < 0) content // 无时间戳 → 纯文本行兜底
                        else "${formatLrcTimestamp(fromSec)}$content"
                    }
                }.getOrDefault(emptyList())
                // [V171·排障增强] 用户要求日志能直接核对「点开的是哪个视频、取到的是什么字幕」：
                // 记录完整链接、cid、总行数与前/后各 3 行原文，不再只打第一行。
                // [V171] 错配防守：B站会把别的视频的 AI 字幕挂到这个视频上
                //（实测同一视频返回过 590 行 iPhone 评测，末行 1346s，而视频只有 252s）。
                val stats = runCatching {
                    val j = JSONObject(resp.data.body)
                    val arr = j.optJSONArray("body") ?: JSONArray()
                    val last = (0 until arr.length())
                        .maxOfOrNull { arr.optJSONObject(it)?.optDouble("from", 0.0) ?: 0.0 } ?: 0.0
                    last to arr.length()
                }.getOrDefault(0.0 to 0)
                val lastFrom = stats.first
                val rowCount = stats.second
                val density = if (videoDurationSec > 0) rowCount.toDouble() / videoDurationSec else 0.0
                if (videoDurationSec > 0 && (lastFrom > videoDurationSec * 1.15 || density > 1.5)) {
                    AppLog.w(
                        TAG,
                        "字幕与视频明显不符，判定错配丢弃: 字幕末行=${lastFrom}s 视频=${videoDurationSec}s " +
                            "行数=$rowCount 密度=${"%.2f".format(density)} bvid=$bvid",
                    )
                    return@withContext OnlineResult.Success(emptyList())
                }
                AppLog.i(
                    TAG,
                    "字幕转歌词: ${lines.size} 行 bvid=$bvid cid=$cid " +
                        "链接=https://www.bilibili.com/video/$bvid",
                )
                AppLog.i(
                    TAG,
                    "字幕样本: 前3=${lines.take(3)} | 后3=${lines.takeLast(3)}",
                )
                OnlineResult.Success(lines)
            }
            is OnlineResult.Error -> OnlineResult.Success(emptyList())
        }
    }

    // ---- 收藏夹写操作（严格移植 PiliPlus，aid 映射错会删错数据，全部走 BiliIdConverter） ----

    /** POST 表单到 B站 API，自动带 Cookie + csrf 由调用方填入 data。返回解析后的 data 节点。 */
    private suspend fun postForm(path: String, fields: Map<String, String>): OnlineResult<JSONObject> {
        val body = fields.entries.joinToString("&") { (k, v) ->
            "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }
        val mediaType = "application/x-www-form-urlencoded".toMediaTypeOrNull()
        val resp = OnlineHttpClient.post(
            "$API$path",
            body.toRequestBody(mediaType),
            headers = listOf("Cookie: ${cookieHeader()}", "Content-Type: application/x-www-form-urlencoded"),
            referer = REFERER,
        )
        val data = when (resp) {
            is OnlineResult.Success -> resp.data
            is OnlineResult.Error -> return OnlineResult.Error(resp.reason)
        }
        return runCatching {
            val j = JSONObject(data.body)
            val code = j.optInt("code", -1)
            if (code != 0) OnlineResult.Error("B站接口错误 $code: ${j.optString("message", "")}")
            else OnlineResult.Success(j.optJSONObject("data") ?: JSONObject())
        }.getOrElse { OnlineResult.Error("解析失败: ${it.message}") }
    }

    /** 该曲目在哪些收藏夹（fav_state=1）。 rid=aid, type=2（UGC 视频）。 */
    override suspend fun favoriteState(track: OnlineTrack): OnlineResult<FavoriteState> = withContext(Dispatchers.IO) {
        val mid = loadCred()?.mid
        if (mid.isNullOrEmpty()) return@withContext OnlineResult.Error("请先登录 B站")
        val aid = BiliIdConverter.bv2av(parseId(track.id).first)
            ?: return@withContext OnlineResult.Error("无法解析视频 aid")
        val resp = OnlineHttpClient.get(
            "$API/x/v3/fav/folder/created/list-all?up_mid=$mid&rid=$aid&type=2",
            referer = REFERER, headers = listOf("Cookie: ${cookieHeader()}"),
        )
        val data = when (resp) {
            is OnlineResult.Success -> when (val r = parseBiliBody(resp.data.body)) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            }
            is OnlineResult.Error -> return@withContext OnlineResult.Error(resp.reason)
        }
        val arr = data.optJSONArray("list") ?: JSONArray()
        val ids = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            if (f.optInt("fav_state") != 1) continue
            // [V156·默认勾选根治] playlists() 用 created/list-all 的 "id"(mlid) 作 collection.id，
            // 而本接口带 rid/type 时既有 "id" 也有 "media_id"。旧代码只收 media_id，
            // 若两者口径不同，FavoriteManagerSheet 里 `col.id in checked` 永远 false →
            // 打开收藏夹面板时当前所在夹一个都不勾（用户实测图2）。两种 id 都收，UI 侧交集匹配即稳。
            val mlid = f.optLong("id").takeIf { it > 0 }?.toString()
            val mid = f.optLong("media_id").takeIf { it > 0 }?.toString()
            mlid?.let { if (it !in ids) ids += it }
            mid?.let { if (it !in ids) ids += it }
        }
        OnlineResult.Success(FavoriteState(ids))
    }

    /** 批量加入/移出收藏夹。resources="$aid:2"，add/del_media_ids 逗号分隔，csrf=bili_jct。 */
    override suspend fun setFavorite(
        track: OnlineTrack,
        addIds: List<String>,
        delIds: List<String>,
    ): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        if (addIds.isEmpty() && delIds.isEmpty()) return@withContext OnlineResult.Success(Unit)
        val fields = BiliIdConverter.batchDealFields(
            parseId(track.id).first, addIds, delIds, BiliIdConverter.csrfFromCookie(cookieHeader()),
        ) ?: return@withContext OnlineResult.Error("aid 或登录态无效，拒绝修改收藏夹")
        val r = postForm("/x/v3/fav/resource/batch-deal", fields)
        if (r is OnlineResult.Error) OnlineResult.Error(r.reason) else OnlineResult.Success(Unit)
    }

    /** 换夹：从源收藏夹移到目标收藏夹。严格用 src/tar media_id + resources="$aid:2"。 */
    override suspend fun moveFavorite(
        track: OnlineTrack,
        srcCollectionId: String,
        dstCollectionId: String,
    ): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        val fields = BiliIdConverter.moveFields(
            parseId(track.id).first, srcCollectionId, dstCollectionId,
            BiliIdConverter.csrfFromCookie(cookieHeader()),
        ) ?: return@withContext OnlineResult.Error("aid 或登录态无效，拒绝移动收藏")
        val r = postForm("/x/v3/fav/resource/move", fields)
        if (r is OnlineResult.Error) OnlineResult.Error(r.reason) else OnlineResult.Success(Unit)
    }

    // ---- [V172] 点赞（喜欢） ----
    override suspend fun likeState(track: OnlineTrack): OnlineResult<Boolean> = withContext(Dispatchers.IO) {
        val bvid = parseId(track.id).first
        if (bvid.isEmpty()) return@withContext OnlineResult.Error("无效视频 ID")
        val resp = OnlineHttpClient.get(
            "$API/x/web-interface/archive/relation?bvid=$bvid",
            referer = REFERER, headers = listOf("Cookie: ${cookieHeader()}"),
        )
        val data = when (resp) {
            is OnlineResult.Success -> when (val r = parseBiliBody(resp.data.body)) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            }
            is OnlineResult.Error -> return@withContext OnlineResult.Error(resp.reason)
        }
        OnlineResult.Success(data.optInt("is_liked", 0) == 1)
    }

    override suspend fun setLike(track: OnlineTrack, liked: Boolean): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        val aid = BiliIdConverter.bv2av(parseId(track.id).first)
            ?: return@withContext OnlineResult.Error("无法解析视频 aid")
        val csrf = BiliIdConverter.csrfFromCookie(cookieHeader())
            ?: return@withContext OnlineResult.Error("请先登录 B站")
        val r = postForm(
            "/x/web-interface/archive/like",
            mapOf("aid" to aid.toString(), "like" to if (liked) "1" else "0", "csrf" to csrf),
        )
        if (r is OnlineResult.Error) OnlineResult.Error(r.reason) else OnlineResult.Success(Unit)
    }

    // ---- [1.4.47] 收藏夹排序/编辑（严格按 PiliPlus：csrf=bili_jct，media_id=收藏夹 id） ----

    /**
     * 收藏夹内曲目排序：POST /x/v3/fav/resource/sort {media_id, sort, csrf}。
     * sort 取 mtime(最近收藏)/view(最多播放)/pubtime(最近投稿)，见 PiliPlus FavOrderType。
     */
    override suspend fun sortCollectionTracks(
        collectionId: String,
        order: String,
    ): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        val csrf = BiliIdConverter.csrfFromCookie(cookieHeader())
        if (csrf.isEmpty() || collectionId.isEmpty()) {
            return@withContext OnlineResult.Error("登录态无效，拒绝排序")
        }
        val safeOrder = order.takeIf { it in setOf("mtime", "view", "pubtime") }
            ?: return@withContext OnlineResult.Error("不支持的排序方式")
        val r = postForm(
            "/x/v3/fav/resource/sort",
            mapOf("media_id" to collectionId, "sort" to safeOrder, "csrf" to csrf),
        )
        if (r is OnlineResult.Error) OnlineResult.Error(r.reason) else OnlineResult.Success(Unit)
    }

    /**
     * 编辑收藏夹：POST /x/v3/fav/folder/edit {title, intro, privacy, cover, csrf, media_id}。
     * privacy: 1=公开, 0=私密。cover 留空则保留原封面（PiliPlus 允许空）。
     */
    override suspend fun updateCollection(
        collectionId: String,
        title: String,
        intro: String,
        privacy: Int,
    ): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        val csrf = BiliIdConverter.csrfFromCookie(cookieHeader())
        if (csrf.isEmpty() || collectionId.isEmpty()) {
            return@withContext OnlineResult.Error("登录态无效，拒绝编辑")
        }
        val safeTitle = title.trim().takeIf { it.isNotEmpty() }
            ?: return@withContext OnlineResult.Error("标题不能为空")
        val r = postForm(
            "/x/v3/fav/folder/edit",
            mapOf(
                "title" to safeTitle,
                "intro" to intro.trim(),
                "privacy" to (if (privacy == 0) "0" else "1"),
                "cover" to "",
                "csrf" to csrf,
                "media_id" to collectionId,
            ),
        )
        if (r is OnlineResult.Error) OnlineResult.Error(r.reason) else OnlineResult.Success(Unit)
    }

    /** 收藏夹列表排序偏好：POST /x/v3/fav/folder/sort {sort, csrf}（PiliPlus sortFavFolder）。 */
    override suspend fun sortCollectionsList(order: String): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        val csrf = BiliIdConverter.csrfFromCookie(cookieHeader())
        if (csrf.isEmpty()) return@withContext OnlineResult.Error("登录态无效，拒绝排序")
        val safeOrder = order.takeIf { it in setOf("mtime", "view", "pubtime") }
            ?: return@withContext OnlineResult.Error("不支持的排序方式")
        val r = postForm("/x/v3/fav/folder/sort", mapOf("sort" to safeOrder, "csrf" to csrf))
        if (r is OnlineResult.Error) OnlineResult.Error(r.reason) else OnlineResult.Success(Unit)
    }

    // ---- 播放历史（PiliPlus: historyReport + heartbeat） ----

    /**
     * [V173] 解析视频 cid：track.id 里带 ":cid" 直接用，否则调 /x/web-interface/view 补。
     * stream / reportHistory / reportProgress 共用，保证三者 cid 口径一致。
     */
    private suspend fun resolveCid(bvid: String, idCid: String): OnlineResult<String> {
        if (idCid.isNotEmpty() && idCid != "0") return OnlineResult.Success(idCid)
        val view = when (val r = plainGet("/x/web-interface/view", "bvid=$bvid")) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> {
                AppLog.w(TAG, "取 cid 失败 bvid=$bvid reason=${r.reason}")
                return OnlineResult.Error(r.reason)
            }
        }
        val c = view.optLong("cid").toString()
        if (c == "0" || c.isEmpty()) {
            AppLog.w(TAG, "view 无有效 cid bvid=$bvid")
            return OnlineResult.Error("无法获取视频 cid（$bvid）")
        }
        AppLog.i(TAG, "view 补 cid 成功 bvid=$bvid")
        return OnlineResult.Success(c)
    }

    /**
     * 播放开始：POST /x/v2/history/report {aid, cid, progress, platform, csrf}。
     * [V173·历史不出现根治] 旧实现漏传 cid + 用了不存在的 type=2 → 服务端 -400；
     * 且吞掉 postForm 返回值照打"已提交"，日志假成功。现在必传 cid 并据返回值记日志。
     */
    override suspend fun reportHistory(track: OnlineTrack): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        val (bvid, idCid) = parseId(track.id)
        val csrf = BiliIdConverter.csrfFromCookie(cookieHeader())
        if (csrf.isEmpty()) return@withContext OnlineResult.Success(Unit) // 未登录静默跳过
        val cid = when (val r = resolveCid(bvid, idCid)) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Success(Unit) // 补 cid 失败不打断播放
        }
        val fields = BiliIdConverter.historyReportFields(bvid, cid, csrf)
            ?: return@withContext OnlineResult.Success(Unit)
        return@withContext when (val r = postForm("/x/v2/history/report", fields)) {
            is OnlineResult.Success -> {
                AppLog.i(TAG, "历史上报成功 aid=${fields["aid"]} cid=$cid bvid=$bvid")
                OnlineResult.Success(Unit)
            }
            is OnlineResult.Error -> {
                AppLog.w(TAG, "历史上报失败 bvid=$bvid reason=${r.reason}")
                OnlineResult.Error(r.reason)
            }
        }
    }

    /** 进度心跳：POST /x/click-interface/web/heartbeat {bvid,cid,played_time,type=3,csrf}。 */
    override suspend fun reportProgress(track: OnlineTrack, playedSeconds: Int): OnlineResult<Unit> =
        withContext(Dispatchers.IO) {
            val (bvid, cidStr) = parseId(track.id)
            val cid = when (val r = resolveCid(bvid, cidStr)) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Success(Unit)
            }
            val fields = BiliIdConverter.heartbeatFields(
                bvid, cid, playedSeconds, BiliIdConverter.csrfFromCookie(cookieHeader()),
            ) ?: return@withContext OnlineResult.Success(Unit)
            when (val r = postForm("/x/click-interface/web/heartbeat", fields)) {
                is OnlineResult.Error -> AppLog.w(TAG, "心跳上报失败 bvid=$bvid reason=${r.reason}")
                else -> Unit
            }
            OnlineResult.Success(Unit) // 心跳失败静默，不影响播放
        }

    // ---- 工具 ----
    // ================= [V171·字幕错配根治] wbi 签名 =================
    // 实测同一视频（BV1js4y1y7hD）三种请求结果完全不同：
    //   /x/player/v2        无签名 → subtitle_url 为空（或返回 590 行 iPhone 评测的错配字幕）
    //   /x/player/wbi/v2    带签名 → 55 行正确歌词（首行「♪ 无所谓该放就放」，末行 226s）
    // 所以字幕必须走 wbi 签名接口，并叠加时长/密度校验，防止 B站把别的视频字幕挂过来。
    private val WbiMixinTab = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
        27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
        22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
    )

    @Volatile private var wbiMixinKey: String = ""
    @Volatile private var wbiKeyAtMs: Long = 0L

    private suspend fun wbiMixinKey(): String {
        val cached = wbiMixinKey
        if (cached.isNotEmpty() && System.currentTimeMillis() - wbiKeyAtMs < 10 * 60_000L) return cached
        val nav = when (val r = plainGet("/x/web-interface/nav", "")) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return cached
        }
        val img = nav.optJSONObject("wbi_img") ?: return cached
        val ik = img.optString("img_url").substringAfterLast('/').substringBefore('.')
        val sk = img.optString("sub_url").substringAfterLast('/').substringBefore('.')
        if (ik.isEmpty() || sk.isEmpty()) return cached
        val mix = buildString { WbiMixinTab.forEach { append((ik + sk).getOrNull(it) ?: ' ') } }
        wbiMixinKey = mix.replace(" ", "").take(32)
        wbiKeyAtMs = System.currentTimeMillis()
        return wbiMixinKey
    }

    /** 生成带 wts + w_rid 的 wbi 查询串；key 取不到时返回普通查询串（降级可用）。 */
    private suspend fun wbiQuery(params: Map<String, String>): String {
        val key = wbiMixinKey()
        val withTs = params.toMutableMap().apply {
            put("wts", (System.currentTimeMillis() / 1000L).toString())
        }
        val query = withTs.toSortedMap().entries.joinToString("&") { (k, v) ->
            "$k=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }
        if (key.isEmpty()) return query
        val rid = java.security.MessageDigest.getInstance("MD5")
            .digest((query + key).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$query&w_rid=$rid"
    }
    // ================= wbi 签名结束 =================

    private fun parseId(id: String): Pair<String, String> {
        val parts = id.split(":", limit = 2)
        return parts[0] to (parts.getOrNull(1) ?: "")
    }

    private fun unescape(s: String): String =
        s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'")

    private fun parseDuration(s: String): Long = runCatching {
        val parts = s.split(":")
        when (parts.size) {
            2 -> (parts[0].toLong() * 60 + parts[1].toLong()) * 1000
            3 -> (parts[0].toLong() * 3600 + parts[1].toLong() * 60 + parts[2].toLong()) * 1000
            else -> s.toLongOrNull()?.times(1000) ?: 0L
        }
    }.getOrDefault(0L)
}
