package com.smartisan.music.online

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * [在线音乐] 在线曲目流式缓存代理。
 *
 * 设计取舍（为什么不改 ExoPlayer 的 DataSource 链）：
 * 本工程的 upstream 链挂着转码拦截 + USB 独占 + 三引擎门面，动它风险极高（历史 1004/静音/
 * 转码坑都在这一带）。因此在线曲目走「OkHttp 带正确 Referer/UA 流式下载到本地缓存 →
 * 本地文件 URI 交现有播放队列」——完全不碰播放深水区，B站/网易云的防盗链头都能正确带上。
 *
 * - 缓存按 track.id 命名，命中直接返回（同一首二次播放零等待）；
 * - 只缓存音频流，下载失败清理残file；
 * - 缓存落在 cache/online/，系统低存储时可回收，且不计入"转码缓存"统计（互不干扰）。
 */
object OnlineStreamCache {
    private const val TAG = "OnlineStreamCache"
    private const val MAX_CACHE_BYTES = 100L * 1024 * 1024 // [V173] 100MB 上限（在线曲多为一次性播放，收紧缓存），超出淘汰最旧
    // [V166] CDN 风控退避重试：最多 3 次，间隔 250/500ms，避免瞬时并发自踩 412/403。
    private const val STREAM_RETRY_TIMES = 3
    private const val STREAM_RETRY_DELAY_MS = 250L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun cacheDir(context: Context): File =
        File(context.cacheDir, "online").apply { if (!exists()) mkdirs() }

    private fun fileFor(context: Context, track: OnlineTrack): File {
        val safe = track.id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
        return File(cacheDir(context), "$safe.stream")
    }

    /**
     * 确保曲目已缓存，返回本地文件。调用方拿 file.toUri() 交给播放队列。
     */
    suspend fun ensure(
        context: Context,
        track: OnlineTrack,
        streamUrl: String,
        onProgress: ((Int) -> Unit)? = null,
    ): OnlineResult<File> = withContext(Dispatchers.IO) {
        val dest = fileFor(context, track)
        if (dest.exists() && dest.length() > 0) {
            return@withContext OnlineResult.Success(dest)
        }
        // [V167·403/连接失败根治] 真机日志铁证（v1.4.55，18:02 段）：两条失败路径——
        //  ① 主节点 `*.mcdn.bilivideo.cn:8082` 直接 Failed to connect（该网络下此 CDN 节点不可达）；
        //  ② 回 HTTP 403。V166 对同一 URL 退避重试 3 次毫无意义（同一不可达节点重试还是不可达），
        //     且每次重试无打点 → 日志只看到最终 403，无从判断。V167 改为：
        //  主 URL + track.backupStreamUrls（B站 dash.audio[].backup_url）逐个尝试，每次都打点
        //  「第几个节点/域名/状态码/结果」，让日志一次说清「哪个节点能用」。
        val urls = buildList {
            add(streamUrl)
            track.backupStreamUrls.forEach { if (it !in this) add(it) }
        }
        var lastErr = "未知错误"
        for ((nodeIdx, url) in urls.withIndex()) {
            val host = runCatching { java.net.URI(url).host }.getOrDefault(url.take(48))
            var nodePermanentFail = false
            repeat(STREAM_RETRY_TIMES) { attempt ->
                if (nodePermanentFail) return@repeat
                if (attempt > 0) kotlinx.coroutines.delay(STREAM_RETRY_DELAY_MS * attempt)
                val result = downloadOnce(track, url, dest, onProgress)
                when (result) {
                    is OnlineResult.Success -> {
                        AppLog.i(TAG, "流下载成功 node=$nodeIdx/${urls.size} host=$host attempt=$attempt")
                        trim(context) // [V173] 新缓存落地即按上限淘汰最旧，避免单曲缓存无限累积
                        return@withContext result
                    }
                    is OnlineResult.Error -> {
                        lastErr = result.reason
                        AppLog.w(TAG, "流下载失败 node=$nodeIdx/${urls.size} host=$host attempt=$attempt reason=${result.reason}")
                        if (!isRetryable(result.reason)) nodePermanentFail = true
                    }
                }
            }
        }
        AppLog.w(TAG, "所有流节点失败: ${urls.size} 个节点, 最后错误=$lastErr")
        return@withContext OnlineResult.Error(lastErr)
    }

    /** 不可重试（4xx 中除 408/425/429 外都是永久性鉴权错误），避免无意义重试拖慢。 */
    private fun isRetryable(reason: String): Boolean {
        // [V167] 连接失败（Failed to connect / timeout / 空流）必须切下一个备用节点，不能当永久错误。
        if (reason.contains("Failed to connect", true) ||
            reason.contains("connect", true) ||
            reason.contains("timeout", true) ||
            reason.contains("空流") ||
            reason == "未知错误"
        ) return true
        val m = Regex("HTTP (\\d{3})").find(reason) ?: return false
        return when (m.groupValues[1].toIntOrNull()) {
            408, 425, 429, 500, 502, 503, 504 -> true
            412, 403 -> true // B站 CDN 风控/防盗链，切节点或退避常可恢复
            else -> false
        }
    }

    /** 单次下载尝试；失败会清理 .part 残file，不污染下次重试。 */
    private fun downloadOnce(
        track: OnlineTrack,
        streamUrl: String,
        dest: File,
        onProgress: ((Int) -> Unit)?,
    ): OnlineResult<File> = runCatching {
            val builder = Request.Builder()
                .url(streamUrl)
                .header("User-Agent", OnlineHttpClient.DEFAULT_UA)
            track.headers.forEach { h ->
                val idx = h.indexOf(':')
                if (idx > 0) builder.header(h.substring(0, idx).trim(), h.substring(idx + 1).trim())
            }
            val resp = client.newCall(builder.get().build()).execute()
            resp.use {
                if (!it.isSuccessful) return@runCatching OnlineResult.Error("流请求 HTTP ${it.code}")
                val total = it.body?.contentLength() ?: -1L
                val stream = it.body?.byteStream()
                    ?: return@runCatching OnlineResult.Error("空流")
                var downloaded = 0L
                var lastPct = -1
                val tmp = File(dest.parentFile, dest.name + ".part")
                stream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            if (total > 0 && onProgress != null) {
                                val pct = (downloaded * 100 / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                            }
                        }
                    }
                }
                if (tmp.length() == 0L) {
                    tmp.delete()
                    return@runCatching OnlineResult.Error("流为空")
                }
                if (tmp.renameTo(dest)) OnlineResult.Success(dest)
                else {
                    tmp.delete()
                    OnlineResult.Error("缓存写入失败")
                }
            }
        }.getOrElse { e ->
            AppLog.w(TAG, "缓存失败: ${e.message}")
            File(dest.parentFile, dest.name + ".part").delete()
            OnlineResult.Error(e.message ?: "网络错误")
        }

    /** 清理超限缓存（按 mtime 淘汰最旧），在播放空闲时调用。 */
    fun trim(context: Context) {
        val files = cacheDir(context).listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_CACHE_BYTES) return
        files.sortedBy { it.lastModified() }.forEach { f ->
            if (total <= MAX_CACHE_BYTES) return@forEach
            total -= f.length()
            f.delete()
        }
    }

    fun clear(context: Context) {
        cacheDir(context).listFiles()?.forEach { it.delete() }
    }
}
