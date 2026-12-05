package com.smartisan.music.playback

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import androidx.media3.common.MediaItem
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal object NowPlayingLyricsRepository {
    /**
     * [V165] 歌词内容版本号：挂载/嵌入/移除歌词后自增，大播放页据此强制重载歌词。
     * 否则 produceState 的 key（mediaId/uri/trackLyrics）在挂载后不变，歌词不会刷新。
     */
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision

    private val cache = object : LruCache<LyricsRequestKey, EmbeddedLyrics>(MaxCachedLyricsLines) {
        override fun sizeOf(key: LyricsRequestKey, value: EmbeddedLyrics): Int {
            return value.lines.size.coerceAtLeast(1)
        }
    }
    private val missingKeys = LruCache<LyricsRequestKey, Long>(MissingLyricsCacheSize)
    private val inFlightLoads = ConcurrentHashMap<LyricsRequestKey, Deferred<EmbeddedLyrics?>>()
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun peek(mediaItem: MediaItem): EmbeddedLyrics? {
        return cache.get(mediaItem.lyricsRequestKey())
    }

    suspend fun load(
        context: Context,
        mediaItem: MediaItem,
        rememberMissing: Boolean = true,
    ): EmbeddedLyrics? {
        val appContext = context.applicationContext
        val key = mediaItem.lyricsRequestKey()
        cache.get(key)?.let { return it }
        if (isRecentlyMissing(key)) {
            return null
        }

        val lyrics = loadCoalesced(key) {
            // [1.4.46·在线歌词] 在线曲目（mediaId=online|sourceId|trackId）内嵌歌词拿不到，
            // 走 SourceRegistry 反查在线源 → source.lyrics()（官方插件/B站 AI 字幕）。
            // [V165] 优先级：在线歌词 > 用户手动挂载歌词 > 文件内嵌歌词。
            // 挂载歌词是用户挑过、确认正确的，故优先于文件自带歌词。
            val onlineLyrics = loadOnlineLyrics(mediaItem)
            onlineLyrics
                ?: loadExternalLyrics(appContext, mediaItem)
                ?: loadEmbeddedLyrics(appContext, mediaItem)
        }
        if (lyrics != null) {
            cache.put(key, lyrics)
            missingKeys.remove(key)
        } else if (rememberMissing) {
            missingKeys.put(key, SystemClock.elapsedRealtime())
        }
        return lyrics
    }

    /**
     * [V165] 挂载/嵌入歌词后立即失效缓存，让大播放页下次读到新歌词。
     * 同时清掉 in-flight，避免旧的并发加载把空结果回吐覆盖。
     */
    fun invalidate(mediaItem: MediaItem) {
        val key = mediaItem.lyricsRequestKey()
        cache.remove(key)
        missingKeys.remove(key)
        inFlightLoads.remove(key)
        _revision.value += 1
    }

    private fun isRecentlyMissing(key: LyricsRequestKey): Boolean {
        val missingAtMs = missingKeys.get(key) ?: return false
        return SystemClock.elapsedRealtime() - missingAtMs < MissingLyricsCooldownMs
    }

    private suspend fun loadCoalesced(
        key: LyricsRequestKey,
        loader: suspend () -> EmbeddedLyrics?,
    ): EmbeddedLyrics? {
        val newLoad = loadScope.async(start = CoroutineStart.LAZY) {
            cache.get(key) ?: loader()
        }
        val activeLoad = inFlightLoads.putIfAbsent(key, newLoad)
        val load = activeLoad ?: newLoad.also { pendingLoad ->
            pendingLoad.invokeOnCompletion {
                inFlightLoads.remove(key, pendingLoad)
            }
            pendingLoad.start()
        }
        if (activeLoad != null) {
            newLoad.cancel()
        }
        return load.await()
    }
}

/**
 * [1.4.46·在线歌词] 在线曲目的歌词走在线源（官方插件的 B站 AI 字幕/网易云歌词等）。
 * mediaId 形如 `online|<sourceId>|<trackId>`；从 SourceRegistry 反查 source 后调 lyrics()。
 * 每行若是 `[mm:ss.xx]xxx` 则解析成时间同步行，否则作为纯文本行（isTimeSynced=false）。
 * 任一环节失败都返回 null，交回内嵌歌词加载链路兜底。
 */
private suspend fun loadOnlineLyrics(mediaItem: MediaItem): EmbeddedLyrics? {
    val mediaId = mediaItem.mediaId ?: return null
    if (!mediaId.startsWith("online|")) return null
    val parts = mediaId.split("|", limit = 3)
    if (parts.size < 3) return null
    val sourceId = parts[1]
    val trackId = parts[2]
    val source = com.smartisan.music.online.SourceRegistry.get(sourceId) ?: return null
    val track = com.smartisan.music.online.OnlineTrack(id = trackId, title = "", artist = "", sourceId = sourceId)
    val result = source.lyrics(track)
    val lines = when (result) {
        is com.smartisan.music.online.OnlineResult.Success -> result.data
        is com.smartisan.music.online.OnlineResult.Error -> return null
    }
    if (lines.isEmpty()) return null
    val parsed = lines.mapNotNull { line -> parseOnlineLyricLine(line) }
    return EmbeddedLyrics(
        lines = parsed.ifEmpty { lines.map { EmbeddedLyricsLine(text = it) } },
        isTimeSynced = parsed.isNotEmpty() && parsed.size == lines.size,
    )
}

/**
 * [V165] 读取用户手动挂载的歌词文本（外挂覆盖层），用与文件内嵌歌词同一套
 * [parseEmbeddedLyricsText] 解析（LRC / 增强 LRC / YRC 全支持），保证时间轴一致。
 * 仅本地曲目有意义；在线曲目走 [loadOnlineLyrics]。无挂载返回 null 交回内嵌歌词兜底。
 */
private fun loadExternalLyrics(context: Context, mediaItem: MediaItem): EmbeddedLyrics? {
    val mediaId = mediaItem.mediaId?.takeIf { it.isNotBlank() && !it.startsWith("online|") }
    val uri = mediaItem.localConfiguration?.uri?.toString()
    if (mediaId.isNullOrEmpty() && uri.isNullOrEmpty()) return null
    val raw =
        com.smartisan.music.data.tags.LyricsOverrideStore.get(
            context,
            mediaId = mediaId,
            stableKey = null,
            uri = uri,
        ) ?: return null
    return parseEmbeddedLyricsText(rawText = raw, hintedByKey = true)
}

/** 解析 `[mm:ss.xx]歌词` 或 `[mm:ss]歌词`；失败返回 null（当纯文本行处理）。 */
private fun parseOnlineLyricLine(line: String): EmbeddedLyricsLine? {
    val m = Regex("""^\[(\d{1,3}):(\d{2}(?:\.\d{1,3})?)\](.*)$""").matchEntire(line) ?: return null
    val min = m.groupValues[1].toLongOrNull() ?: return null
    val sec = m.groupValues[2].toDoubleOrNull() ?: return null
    val ms = (min * 60_000 + sec * 1000).toLong()
    return EmbeddedLyricsLine(text = m.groupValues[3], timestampMs = ms)
}

private data class LyricsRequestKey(
    val mediaId: String?,
    val mediaUri: String?,
)

private fun MediaItem.lyricsRequestKey(): LyricsRequestKey {
    return LyricsRequestKey(
        mediaId = mediaId.trim().takeIf(String::isNotEmpty),
        mediaUri = localConfiguration?.uri?.toString(),
    )
}

private const val MaxCachedLyricsLines = 8_000
private const val MissingLyricsCacheSize = 128
private const val MissingLyricsCooldownMs = 5 * 60 * 1000L
