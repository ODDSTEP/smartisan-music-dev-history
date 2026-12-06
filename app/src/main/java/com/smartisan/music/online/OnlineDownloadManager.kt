package com.smartisan.music.online

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.MediaStore
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlin.coroutines.resume

/**
 * [V173] 在线曲目下载：把在线歌曲以本地音频文件形式下载到公共 Music 目录，
 * 登记 MediaStore 后即可在「歌曲」等本地列表播放（播的是本地文件，不再走网络）。
 * 取流复用各平台 stream() 的最高/指定品质结果，带全套鉴权头（Referer/Cookie/UA）。
 */
object OnlineDownloadManager {
    private const val TAG = "OnlineDownload"
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
    }

    /** 下载单曲；quality 来自 DownloadQualityStore（0=最高）。返回 MediaStore 展示名。 */
    suspend fun download(
        context: Context,
        track: OnlineTrack,
        source: OnlineSource,
        quality: Int,
        onProgress: ((Int) -> Unit)? = null,
    ): OnlineResult<String> = withContext(Dispatchers.IO) {
        runCatching {
            AppLog.i(TAG, "开始下载 bvid/id=${track.id} title=${track.title} quality=$quality")
            val streamed = when (val r = source.stream(track, quality)) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> return@withContext OnlineResult.Error("取流失败：${r.reason}")
            }
            val url = streamed.streamUrl
                ?: return@withContext OnlineResult.Error("无可用下载地址")
            val ext = if (streamed.streamMime == "audio/flac") "flac" else "m4a"
            val safeName = (track.title + " - " + track.artist)
                .replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100)
            val displayName = "$safeName.$ext"

            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.TITLE, track.title)
                put(MediaStore.Audio.Media.ARTIST, track.artist.ifBlank { "未知" })
                put(MediaStore.Audio.Media.MIME_TYPE, if (ext == "flac") "audio/flac" else "audio/mpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/锤子音乐下载")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext OnlineResult.Error("无法创建下载文件")

            val out = context.contentResolver.openOutputStream(uri)
                ?: return@withContext OnlineResult.Error("无法写入下载文件")
            var done = 0L
            try {
                val builder = Request.Builder().url(url).header("User-Agent", OnlineHttpClient.DEFAULT_UA)
                streamed.headers.forEach { h ->
                    val i = h.indexOf(':')
                    if (i > 0) builder.header(h.substring(0, i).trim(), h.substring(i + 1).trim())
                }
                val resp = client.newCall(builder.get().build()).execute()
                resp.use {
                    if (!it.isSuccessful) return@withContext OnlineResult.Error("下载失败 HTTP ${it.code}")
                    val total = it.body?.contentLength() ?: -1L
                    val input = it.body?.byteStream() ?: return@withContext OnlineResult.Error("空流")
                    var lastPct = -1
                    input.use { ins -> out.use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf); if (n <= 0) break
                            o.write(buf, 0, n); done += n
                            if (total > 0 && onProgress != null) {
                                val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                            }
                        }
                    } }
                    if (done == 0L) return@withContext OnlineResult.Error("下载内容为空")
                }
            } finally {
                out.close()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear(); values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            // 触发扫描，让本地库立刻收录
            val path = queryPath(context, uri)
            if (path != null) {
                suspendCancellableCoroutine<Unit> { cont ->
                    MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf(if (ext == "flac") "audio/flac" else "audio/mpeg")) { _, _ ->
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
            AppLog.i(TAG, "下载完成 $displayName (${done} bytes)")
            OnlineResult.Success(displayName)
        }.getOrElse { e ->
            AppLog.w(TAG, "下载失败 ${track.id}: ${e.message}")
            OnlineResult.Error(e.message ?: "下载失败")
        }
    }

    private fun queryPath(context: Context, uri: android.net.Uri): String? {
        val projection = arrayOf(MediaStore.Audio.Media.DATA)
        return context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(MediaStore.Audio.Media.DATA)
                if (i >= 0) c.getString(i) else null
            } else null
        }
    }
}
