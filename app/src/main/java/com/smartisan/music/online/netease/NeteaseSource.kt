package com.smartisan.music.online.netease

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.*
import com.smartisan.music.online.OnlineSource.Capability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * [在线音乐·网易云] 原生适配器，实现 [OnlineSource]。
 *
 * API 移植自开源 NeteaseCloudMusicApi 生态（weapi/eapi 公开算法），
 * 不走任何 VIP 解锁/版权绕过——能否播放取决于账号权益，如实返回错误。
 *
 * 风控提示（2025+ 网易风控严格）：本实现只做搜索/歌单/播放/扫码等正常用户行为，
 * 不做刷歌/批量拉取，避免账号风险。
 */
class NeteaseSource(private val context: Context) : OnlineSource {
    override val sourceId = "netease"
    override val displayName = "网易云音乐"
    override val capabilities = setOf(
        Capability.SEARCH,
        Capability.LOGIN_QR,
        Capability.LOGIN_COOKIE,
        Capability.PLAYLISTS,
        Capability.FAVORITES,
        Capability.LYRICS,
        Capability.RECOMMEND,
    )

    companion object {
        private const val TAG = "NeteaseSource"
        private const val BASE = "https://music.163.com"
        private const val CRED_KEY = "netease_cred"
        // [V175·二维码风控] 网易对明文扫码接口按 UA + 会话 Cookie 风控：
        // 默认移动端 UA 且无 Cookie 时返回登录页 HTML（日志里排查到"网易返回了网页而非数据"）。
        // 社区通行做法（NeteaseCloudMusicApi / netease-mcp 等）：桌面浏览器 UA + os=pc;appver cookie。
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private val QR_HEADERS = listOf(
            "User-Agent: $DESKTOP_UA",
            "Cookie: os=pc; appver=2.10.13",
            "Accept: application/json, text/plain, */*",
        )
    }

    private data class Cred(val cookie: String, val uid: String, val nickname: String, val avatar: String)
    private fun loadCred(): Cred? = OnlineCredentialStore.load(context, CRED_KEY)?.let { raw ->
        runCatching {
            val j = JSONObject(raw)
            Cred(j.optString("cookie"), j.optString("uid"), j.optString("nickname"), j.optString("avatar"))
        }.getOrNull()
    }
    private fun saveCred(c: Cred) {
        val j = JSONObject().apply {
            put("cookie", c.cookie); put("uid", c.uid); put("nickname", c.nickname); put("avatar", c.avatar)
        }
        OnlineCredentialStore.save(context, CRED_KEY, j.toString())
    }
    private fun csrfToken(): String = loadCred()?.cookie?.let { cookie ->
        Regex("__csrf=([^;]+)").find(cookie)?.groupValues?.get(1)
    }.orEmpty()

    /** WEAPI POST（搜索/歌单/登录等）。 */
    private suspend fun weapi(path: String, payload: JSONObject): OnlineResult<JSONObject> =
        withContext(Dispatchers.IO) {
            val (params, encSecKey) = NeteaseCrypto.weapi(payload)
            val body = FormBody.Builder()
                .add("params", params)
                .add("encSecKey", encSecKey)
                .add("csrf_token", csrfToken())
                .build()
            val resp = when (val r = OnlineHttpClient.post(
                "$BASE/weapi/$path", body, headers = cookieHeaders(),
            )) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            }
            parseNetease(resp.body)
        }

    /** EAPI POST（播放 URL）。 */
    private suspend fun eapi(path: String, payload: JSONObject): OnlineResult<JSONObject> =
        withContext(Dispatchers.IO) {
            val params = NeteaseCrypto.eapi(path, payload)
            val body = FormBody.Builder().add("params", params).build()
            val resp = when (val r = OnlineHttpClient.post(
                "$BASE$path", body, headers = cookieHeaders(),
            )) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            }
            parseNetease(resp.body)
        }

    private fun cookieHeaders(): List<String> =
        loadCred()?.cookie?.takeIf { it.isNotEmpty() }?.let { listOf("Cookie: $it") } ?: emptyList()

    private fun parseNetease(body: String): OnlineResult<JSONObject> = runCatching {
        val j = JSONObject(body)
        val code = j.optInt("code", j.optInt("code", 200))
        // 网易成功常见 code=200，扫码轮询用 801/802/803/800（由调用方单独处理）
        if (code !in listOf(200, 801, 802, 803, 800) && code < 0) {
            OnlineResult.Error("网易云错误 $code: ${j.optString("msg", j.optString("message", ""))}")
        } else OnlineResult.Success(j)
    }.getOrElse { OnlineResult.Error("解析失败: ${it.message}") }

    // ---- 登录 ----
    override suspend fun loginState(): OnlineResult<LoginState> = withContext(Dispatchers.IO) {
        val cred = loadCred()
        if (cred == null || cred.cookie.isEmpty()) return@withContext OnlineResult.Success(LoginState(false))
        when (val r = weapi("nuser/account/get", JSONObject())) {
            is OnlineResult.Success -> {
                val account = r.data.optJSONObject("account") ?: return@withContext OnlineResult.Success(LoginState(false))
                if (account.optInt("id", 0) == 0) {
                    OnlineCredentialStore.clear(context, CRED_KEY)
                    OnlineResult.Success(LoginState(false))
                } else {
                    val profile = r.data.optJSONObject("profile") ?: JSONObject()
                    saveCred(Cred(cred.cookie, account.optLong("id").toString(), profile.optString("nickname"), profile.optString("avatarUrl")))
                    OnlineResult.Success(LoginState(true, profile.optString("nickname"), profile.optString("avatarUrl")))
                }
            }
            is OnlineResult.Error -> OnlineResult.Success(LoginState(false))
        }
    }

    override suspend fun logout() { OnlineCredentialStore.clear(context, CRED_KEY) }

    override suspend fun loginCookie(cookie: String): OnlineResult<LoginState> = withContext(Dispatchers.IO) {
        if (!cookie.contains("MUSIC_U") && !cookie.contains("__csrf")) {
            return@withContext OnlineResult.Error("Cookie 需包含 MUSIC_U 或 __csrf")
        }
        saveCred(Cred(cookie, "", "", ""))
        loginState()
    }

    /**
     * [1.4.47·扫码HTML根治] 网易风控：明文扫码接口不带 Referer/浏览器 UA 时，
     * 会返回登录页 HTML（`<!DOCTYPE html>`），旧代码直接 JSONObject(body) →
     * "Value <!DOCTYPE of type" 报错。这里补 Referer，并在解析前识别非 JSON 响应，
     * 给出可行动的提示而不是抛底层解析异常。
     */
    private fun guardJson(body: String): OnlineResult.Error? {
        val t = body.trim()
        return when {
            t.isEmpty() -> OnlineResult.Error("服务器无响应，请稍后重试")
            t.startsWith("<!DOCTYPE", true) || t.startsWith("<html", true) ->
                OnlineResult.Error("网易返回了网页而非数据（风控拦截），稍后重试或用 Cookie 登录")
            !t.startsWith("{") && !t.startsWith("[") ->
                OnlineResult.Error("响应格式异常：${t.take(40)}")
            else -> null
        }
    }

    override suspend fun qrKey(): OnlineResult<QrSession> = withContext(Dispatchers.IO) {
        // /login/qr/key 是明文接口（return JSON），二维码内容 = https://music.163.com/login?codekey=xxx
        val resp = when (val r = OnlineHttpClient.get(
            "$BASE/login/qr/key?timestamp=${System.currentTimeMillis()}",
            referer = "$BASE/",
            headers = QR_HEADERS, // [V175] 桌面 UA + os=pc cookie，避免被风控返回登录页 HTML
        )) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        guardJson(resp.body)?.let { return@withContext it }
        runCatching {
            val j = JSONObject(resp.body)
            if (j.optInt("code", -1) != 200) return@runCatching OnlineResult.Error("二维码 key 失败")
            val key = j.optJSONObject("data")?.optString("unikey").orEmpty()
            if (key.isEmpty()) return@runCatching OnlineResult.Error("无 unikey")
            val qrContent = "https://music.163.com/login?codekey=$key"
            OnlineResult.Success(QrSession(key, qrContent, qrContent))
        }.getOrElse { OnlineResult.Error(it.message ?: "二维码失败") }
    }

    override suspend fun qrCheck(key: String): OnlineResult<QrCheckResult> = withContext(Dispatchers.IO) {
        val resp = when (val r = OnlineHttpClient.get(
            "$BASE/login/qr/check?key=$key&timestamp=${System.currentTimeMillis()}",
            referer = "$BASE/",
            headers = QR_HEADERS, // [V175] 同 key 接口，轮询也需桌面 UA + os=pc cookie
        )) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        }
        guardJson(resp.body)?.let { return@withContext OnlineResult.Success(QrCheckResult.Error(it.reason)) }
        runCatching {
            val j = JSONObject(resp.body)
            when (j.optInt("code")) {
                803 -> {
                    val cookie = j.optString("cookie")
                    if (cookie.isNotEmpty()) saveCred(Cred(cookie, j.optString("userId"), j.optString("nickname"), ""))
                    OnlineResult.Success(QrCheckResult.Success(LoginState(true, j.optString("nickname"))))
                }
                801 -> OnlineResult.Success(QrCheckResult.Pending)
                802 -> OnlineResult.Success(QrCheckResult.Pending)
                800 -> OnlineResult.Success(QrCheckResult.Expired)
                else -> OnlineResult.Success(QrCheckResult.Error(j.optString("message", "二维码异常")))
            }
        }.getOrElse { OnlineResult.Error(it.message ?: "轮询失败") }
    }

    // ---- 搜索 ----
    override suspend fun search(query: String, page: Int): OnlineResult<OnlineSearchResult> =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().apply {
                put("s", query)
                put("type", 1) // 单曲
                put("offset", page * 30)
                put("limit", 30)
            }
            val data = when (val r = weapi("search/get", payload)) {
                is OnlineResult.Success -> r.data.optJSONObject("result")
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            } ?: return@withContext OnlineResult.Success(OnlineSearchResult())
            val songs = data.optJSONArray("songs") ?: JSONArray()
            val tracks = mutableListOf<OnlineTrack>()
            for (i in 0 until songs.length()) {
                val s = songs.optJSONObject(i) ?: continue
                tracks += trackFromSong(s)
            }
            OnlineResult.Success(OnlineSearchResult(tracks = tracks))
        }

    // ---- 用户歌单（全部，用户可选） ----
    override suspend fun playlists(page: Int): OnlineResult<PageResult<OnlineCollection>> =
        withContext(Dispatchers.IO) {
            val uid = loadCred()?.uid
            if (uid.isNullOrEmpty()) return@withContext OnlineResult.Error("请先登录网易云")
            val payload = JSONObject().apply {
                put("uid", uid)
                put("offset", page * 30)
                put("limit", 30)
            }
            val data = when (val r = weapi("user/playlist", payload)) {
                is OnlineResult.Success -> r.data.optJSONArray("playlist")
                is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
            } ?: return@withContext OnlineResult.Success(PageResult(emptyList()))
            val items = mutableListOf<OnlineCollection>()
            for (i in 0 until data.length()) {
                val p = data.optJSONObject(i) ?: continue
                items += OnlineCollection(
                    id = p.optLong("id").toString(),
                    title = p.optString("name"),
                    description = p.optString("description"),
                    artworkUrl = p.optString("coverImgUrl").takeIf { it.startsWith("http") },
                    trackCount = p.optInt("trackCount"),
                    sourceId = sourceId,
                )
            }
            OnlineResult.Success(PageResult(items, hasMore = data.length() >= 30, offset = page + 1))
        }

    override suspend fun collectionTracks(
        collectionId: String,
        page: Int,
        keyword: String,
    ): OnlineResult<PageResult<OnlineTrack>> = withContext(Dispatchers.IO) {
        // v6/playlist/detail 一次返回全部 trackIds + 前 N 首 tracks
        val payload = JSONObject().apply {
            put("id", collectionId)
            put("offset", 0)
            put("limit", 1000)
            put("n", 1000)
        }
        val detail = when (val r = weapi("v6/playlist/detail", payload)) {
            is OnlineResult.Success -> r.data.optJSONObject("playlist")
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        } ?: return@withContext OnlineResult.Success(PageResult(emptyList()))
        val tracks = detail.optJSONArray("tracks") ?: JSONArray()
        val result = mutableListOf<OnlineTrack>()
        for (i in 0 until tracks.length()) {
            val t = tracks.optJSONObject(i) ?: continue
            result += trackFromSong(t)
        }
        OnlineResult.Success(PageResult(result, hasMore = false))
    }

    override suspend fun favorites(page: Int): OnlineResult<PageResult<OnlineTrack>> = withContext(Dispatchers.IO) {
        val uid = loadCred()?.uid ?: return@withContext OnlineResult.Error("请先登录")
        val resp = when (val r = weapi("song/like/get", JSONObject().put("uid", uid))) {
            is OnlineResult.Success -> r.data.optJSONArray("ids")
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        } ?: return@withContext OnlineResult.Success(PageResult(emptyList()))
        val ids = (0 until resp.length()).map { resp.optLong(it).toString() }.take(100)
        if (ids.isEmpty()) return@withContext OnlineResult.Success(PageResult(emptyList()))
        // 批量详情（分页，每批 100）
        val payload = JSONObject().apply {
            put("ids", JSONArray(ids))
            put("c", "[${ids.joinToString(",")}]")
        }
        val detail = when (val r = weapi("v3/song/detail", payload)) {
            is OnlineResult.Success -> r.data.optJSONArray("songs")
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        } ?: return@withContext OnlineResult.Success(PageResult(emptyList()))
        val tracks = mutableListOf<OnlineTrack>()
        for (i in 0 until detail.length()) {
            detail.optJSONObject(i)?.let { tracks += trackFromSong(it) }
        }
        OnlineResult.Success(PageResult(tracks, hasMore = false))
    }

    // ---- 播放直链（EAPI /api/song/enhance/player/url/v1） ----
    override suspend fun stream(track: OnlineTrack, quality: Int): OnlineResult<OnlineTrack> = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("ids", JSONArray().put(track.id))
            put("level", "exhigh") // 极高音质，实际取决于账号权益
            put("encodeType", "mp3")
        }
        val data = when (val r = eapi(
            "/api/song/enhance/player/url/v1",
            payload,
        )) {
            is OnlineResult.Success -> r.data.optJSONArray("data")
            is OnlineResult.Error -> return@withContext OnlineResult.Error(r.reason)
        } ?: return@withContext OnlineResult.Error("无播放数据")
        val song = data.optJSONObject(0) ?: return@withContext OnlineResult.Error("无该歌曲播放信息")
        val code = song.optInt("code", 200)
        if (code != 200) return@withContext OnlineResult.Error("该歌曲不可播放（code=$code，可能需会员或无版权）")
        val url = song.optString("url")
        if (url.isEmpty()) return@withContext OnlineResult.Error("无播放直链（可能需会员或无版权）")
        OnlineResult.Success(
            track.copy(
                streamUrl = url,
                headers = listOf("Referer: https://music.163.com", "User-Agent: ${OnlineHttpClient.DEFAULT_UA}"),
            ),
        )
    }

    override suspend fun lyrics(track: OnlineTrack): OnlineResult<List<String>> = withContext(Dispatchers.IO) {
        val data = when (val r = weapi("song/lyric", JSONObject().apply {
            put("id", track.id)
            put("os", "pc")
        })) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext OnlineResult.Success(emptyList())
        }
        val lrc = data.optString("lrc").takeIf { it.isNotBlank() }
            ?: data.optJSONObject("lrc")?.optString("lyric").orEmpty()
        if (lrc.isEmpty()) return@withContext OnlineResult.Success(emptyList())
        val lines = lrc.lineSequence()
            .map { it.replace(Regex("^\\[\\d{2}:\\d{2}(\\.\\d+)?\\]"), "").trim() }
            .filter { it.isNotEmpty() }
            .toList()
        OnlineResult.Success(lines)
    }

    // ---- 工具 ----
    private fun trackFromSong(s: JSONObject): OnlineTrack {
        val artists = s.optJSONArray("ar") ?: s.optJSONArray("artists") ?: JSONArray()
        val artist = (0 until artists.length()).joinToString("/") { artists.optJSONObject(it)?.optString("name").orEmpty() }
        val album = s.optJSONObject("al") ?: s.optJSONObject("album") ?: JSONObject()
        return OnlineTrack(
            id = s.optLong("id").toString(),
            title = s.optString("name"),
            artist = artist.ifEmpty { "未知" },
            album = album.optString("name"),
            artworkUrl = album.optString("picUrl").takeIf { it.startsWith("http") },
            durationMs = s.optLong("duration"),
            sourceId = sourceId,
        )
    }
}
