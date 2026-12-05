package com.smartisan.music.online

import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * [在线音乐] 共享 HTTP 客户端。
 *
 * 所有平台适配器共用一个 OkHttpClient（连接池复用），统一超时、UA。
 * 不持有全局 CookieJar——各平台 Cookie 由 [OnlineCredentialStore] 显式管理，
 * 避免请求串到别的域名（B站 Cookie 绝不能发给网易云）。
 */
object OnlineHttpClient {
    private const val TAG = "OnlineHttp"
    const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    data class Response(val code: Int, val body: String, val headers: Map<String, List<String>>)

    /** GET，headers 为 "Key: Value" 形式（与 OnlineTrack.headers 一致）。 */
    suspend fun get(
        url: String,
        headers: List<String> = emptyList(),
        referer: String? = null,
    ): OnlineResult<Response> = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url(url).header("User-Agent", DEFAULT_UA)
            referer?.let { builder.header("Referer", it) }
            headers.forEach { h ->
                val idx = h.indexOf(':')
                if (idx > 0) builder.header(h.substring(0, idx).trim(), h.substring(idx + 1).trim())
            }
            val resp = client.newCall(builder.get().build()).execute()
            resp.use {
                val hdrs = it.headers.toMultimap()
                Response(it.code, it.body?.string().orEmpty(), hdrs)
            }
        }.fold(
            onSuccess = { r ->
                if (r.code in 200..299) OnlineResult.Success(r)
                else OnlineResult.Error("HTTP ${r.code}")
            },
            onFailure = { e ->
                // [1.4.46] 带 host 诊断：真机 CLEARTEXT/超时/证书问题能一眼定位是哪个平台域名
                AppLog.w(TAG, "GET 失败 host=${hostOf(url)}: ${e.message}")
                OnlineResult.Error(e.message ?: "网络错误")
            },
        )
    }

    suspend fun post(
        url: String,
        body: okhttp3.RequestBody,
        headers: List<String> = emptyList(),
        referer: String? = null,
    ): OnlineResult<Response> = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url(url).header("User-Agent", DEFAULT_UA)
            referer?.let { builder.header("Referer", it) }
            headers.forEach { h ->
                val idx = h.indexOf(':')
                if (idx > 0) builder.header(h.substring(0, idx).trim(), h.substring(idx + 1).trim())
            }
            val resp = client.newCall(builder.post(body).build()).execute()
            resp.use {
                Response(it.code, it.body?.string().orEmpty(), it.headers.toMultimap())
            }
        }.fold(
            onSuccess = { r ->
                if (r.code in 200..299) OnlineResult.Success(r)
                else OnlineResult.Error("HTTP ${r.code}")
            },
            onFailure = { e ->
                AppLog.w(TAG, "POST 失败 host=${hostOf(url)}: ${e.message}")
                OnlineResult.Error(e.message ?: "网络错误")
            },
        )
    }

    /** 仅取 host 用于日志，避免把整条带 token/签名的 URL 写进日志。 */
    internal fun hostOf(url: String): String = runCatching {
        java.net.URI(url).host ?: url.substringAfter("//").substringBefore('/')
    }.getOrDefault(url.substringBefore("//"))
}
