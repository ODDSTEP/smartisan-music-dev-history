package com.smartisan.music.online.bilibili

import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.OnlineHttpClient
import com.smartisan.music.online.OnlineResult
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * [在线音乐·B站] WBI 请求签名（移植自 B站插件 wbi.lua / BiliMusic）。
 *
 * 算法：
 * 1. GET /x/web-interface/nav 取 wbi_img.img_url/sub_url 文件名(去扩展名) = imgKey+subKey；
 * 2. 按 64 位重排表 MIXIN_KEY_ENC_TAB 取前 32 字符 = mixinKey（缓存 30min）；
 * 3. 参数加 wts(秒级) → 按 key 排序 → value 过滤 !'()* → URL 编码 → 拼 query；
 * 4. w_rid = MD5(query + mixinKey)；请求带 wts & w_rid。
 *
 * -403 / 网络抖动时失效 salt 重试一次（salt 是唯一会过期的环节）。
 */
object BiliWbiSigner {
    private const val TAG = "BiliWbi"
    private val MIXIN_KEY_ENC_TAB = intArrayOf(
        46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49, 33, 9, 42, 19, 29, 28,
        14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21,
        56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
    )

    @Volatile
    private var salt: String? = null
    @Volatile
    private var saltAtMs = 0L
    private const val SALT_TTL_MS = 30L * 60 * 1000

    /** 供单元测试注入已知 salt，避免依赖网络。 */
    internal fun setSaltForTest(value: String?) {
        salt = value
        saltAtMs = System.currentTimeMillis()
    }

    private suspend fun getSalt(): OnlineResult<String> {
        val cached = salt
        if (!cached.isNullOrEmpty() && System.currentTimeMillis() - saltAtMs < SALT_TTL_MS) {
            return OnlineResult.Success(cached)
        }
        // nav 匿名访问返回 code=-101 但带 wbi_img，属正常
        val resp = OnlineHttpClient.get("https://api.bilibili.com/x/web-interface/nav")
        val body = when (resp) {
            is OnlineResult.Success -> resp.data.body
            is OnlineResult.Error -> return OnlineResult.Error(resp.reason)
        }
        return runCatching {
            val json = JSONObject(body)
            val wbi = json.optJSONObject("data")?.optJSONObject("wbi_img")
                ?: return OnlineResult.Error("nav 无 wbi_img")
            val imgKey = basename(wbi.optString("img_url", ""))
            val subKey = basename(wbi.optString("sub_url", ""))
            val raw = imgKey + subKey
            if (raw.length < 64) return OnlineResult.Error("wbi key 过短")
            val sb = StringBuilder(32)
            for (i in 0 until 32) sb.append(raw[MIXIN_KEY_ENC_TAB[i]])
            val value = sb.toString()
            salt = value
            saltAtMs = System.currentTimeMillis()
            OnlineResult.Success(value)
        }.getOrElse { OnlineResult.Error(it.message ?: "salt 解析失败") }
    }

    /** 生成签名后的 query 串（不含 ?）。 */
    suspend fun sign(params: Map<String, String>): OnlineResult<String> {
        val mixinKey = when (val r = getSalt()) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return OnlineResult.Error(r.reason)
        }
        return OnlineResult.Success(signWith(params, mixinKey))
    }

    /** 纯函数签名（供单测，用官方向量）。 */
    internal fun signWith(params: Map<String, String>, mixinKey: String): String {
        val all = LinkedHashMap(params)
        all["wts"] = (System.currentTimeMillis() / 1000).toString()
        val keys = all.keys.sorted()
        val parts = keys.mapNotNull { k ->
            all[k]?.let { v -> "${encode(k)}=${encode(v)}" }
        }
        val query = parts.joinToString("&")
        val wRid = md5(query + mixinKey)
        return "$query&w_rid=$wRid"
    }

    /** 明确指定 wts 的签名（单测用，保证可复现）。 */
    internal fun signWithFixedWts(
        params: Map<String, String>,
        mixinKey: String,
        wts: String,
    ): String {
        val all = LinkedHashMap(params)
        all["wts"] = wts
        val keys = all.keys.sorted()
        val query = keys.mapNotNull { k -> all[k]?.let { v -> "${encode(k)}=${encode(v)}" } }
            .joinToString("&")
        return "$query&w_rid=${md5(query + mixinKey)}"
    }

    fun invalidate() {
        salt = null
        saltAtMs = 0L
    }

    /** URL 编码：过滤 !'()* ，空格→%20（Java URLEncoder 把空格编成 +，需替换）。 */
    private fun encode(value: String): String {
        val filtered = value.filter { it !in "!'()*" }
        return java.net.URLEncoder.encode(filtered, "UTF-8")
            .replace("+", "%20")
            .replace("%7E", "~", ignoreCase = true)
    }

    private fun basename(url: String): String {
        var s = url.substringBefore('?')
        s = s.substringAfterLast('/')
        return s.substringBefore('.')
    }

    internal fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
