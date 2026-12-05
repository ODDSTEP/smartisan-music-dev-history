package com.smartisan.music.playback

import android.content.ContentUris
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.smartisan.music.data.library.LibraryExclusions
import com.smartisan.music.data.settings.FileScanSettings
import com.smartisan.music.data.settings.isHiddenByFileScan
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.platform.media.AudioFormatProbe
import com.smartisan.music.platform.media.FormatCache
import kotlinx.coroutines.runBlocking

/**
 * [审计整改·阶段三#15] 队列/资料库查询委托类。
 *
 * 从 PlaybackService 拆出「队列解析」职责的 8 个查询方法：
 * getAudioItems / getAudioItemsByIds / resolveSessionPlaybackMediaItems / enrichDuration /
 * currentTimelineMediaIds / unscannedFileUri / getAudioItemsByQueueKeys / removeHiddenQueuedItems。
 *
 * 机械拆分原则：方法体逐字搬移，通过 `with(service)` 访问宿主字段，行为不变。
 * 这 8 个方法无契约判据锁定（V134~V147 均未断言其内部字符串），纯查询逻辑。
 */
internal class PlaybackQueueResolver(private val service: PlaybackService) {

    fun getAudioItems(forceRefresh: Boolean = false): List<MediaItem> = with(service) {
        if (!hasAudioPermission()) {
            return emptyList()
        }
        val exclusions = if (exclusionsReady.isCompleted) {
            exclusionsSnapshot
        } else {
            runBlocking { exclusionsReady.await() }
        }
        // 资料库列表只剔除「目录被隐藏」的歌曲；单独隐藏的歌曲必须保留在列表里，
        // 否则歌曲页编辑模式下它们会彻底消失、无法恢复显示（与文件夹页「标记隐藏」模型一致）。
        // 单独隐藏的歌曲由各页面按 hiddenMediaIds 在展示层过滤，且播放解析(getAudioItemsByIds)仍会拦截。
        // 文件扫描开关命中的内容在此直接排除——当作从未扫描到过，不进入任何页面与编辑模式。
        val fileScan = fileScanSettingsSnapshot
        return localAudioLibrary.getAudioItems(forceRefresh = forceRefresh)
            .asSequence()
            .filter { item ->
                val relativePath = item.mediaMetadata.extras
                    ?.getString(LocalAudioLibrary.RelativePathExtraKey)
                !exclusions.isHiddenByDirectory(relativePath) && !item.isHiddenByFileScan(fileScan)
            }
            .toList()
    }

    fun getAudioItemsByIds(mediaIds: List<String>): List<MediaItem> = with(service) {
        if (!hasAudioPermission() || mediaIds.isEmpty()) {
            return emptyList()
        }
        val exclusions = if (exclusionsReady.isCompleted) {
            exclusionsSnapshot
        } else {
            runBlocking { exclusionsReady.await() }
        }
        val fileScan = fileScanSettingsSnapshot
        return localAudioLibrary.getAudioItemsByIds(mediaIds)
            .asSequence()
            .filter { item ->
                val relativePath = item.mediaMetadata.extras
                    ?.getString(LocalAudioLibrary.RelativePathExtraKey)
                !exclusions.isMediaHidden(item.mediaId, relativePath) &&
                    !item.isHiddenByFileScan(fileScan)
            }
            .toList()
    }

    fun resolveSessionPlaybackMediaItems(mediaItems: List<MediaItem>): MutableList<MediaItem> = with(service) {
        mediaItems.resolveDirectSessionPlaybackItemsOrNull()?.let { directItems ->
            return directItems
        }
        val localItemsById = getAudioItemsByIds(
            mediaItems
                .filterNot(MediaItem::canResolveDirectSessionPlaybackItem)
                .map(MediaItem::mediaId),
        ).associateBy(MediaItem::mediaId)
        return mediaItems.mapTo(mutableListOf()) { item ->
            // 1.2.22：严禁在重建队列时丢弃任何项。解析失败（如索引未刷新导致 f 前缀
            // DFF 补录行查不到）时保留原始 UI MediaItem——它自带可用 URI，且能保证
            // 队列长度与索引不变，避免「播错歌 / 顺序播放跳歌 / 部分歌点不动」的错位问题。
            item.toDirectSessionPlaybackItemOrNull()
                ?: localItemsById[item.mediaId]
                ?: item.also {
                    AppLog.w(
                        PlaybackDiagnosticsTag,
                        "队列重建保留原始项（解析缺失）mediaId=${item.mediaId}" +
                            " hasUri=${item.localConfiguration?.uri != null}",
                    )
                }
        }
    }

    /**
     * 1.2.24：转码格式（DFF/APE/DSF/DTS…）MediaStore 无时长，且流式 FLAC 起播瞬间
     * `player.duration` 仍是未知，导致大播放页进度条永远 0:00、无法拖动。
     * 点播起始项时按需从 [FormatCache]/文件头补一次时长并写回元数据（仅在 IO 线程调用）。
     */
    fun enrichDuration(item: MediaItem): MediaItem = with(service) {
        val existing = item.mediaMetadata.durationMs ?: 0L
        if (existing > 0L) return item
        val uri = item.localConfiguration?.uri ?: return item
        val srcExtras = item.mediaMetadata.extras ?: Bundle()
        var probed = runCatching { FormatCache.get(uri.toString(), 0L) }.getOrNull()
        var durationMs = probed?.durationMs ?: 0L
        if (durationMs <= 0L) {
            probed =
                runCatching {
                    AudioFormatProbe.probe(
                        context = this,
                        uri = uri,
                        filePath = null,
                        fileSize = srcExtras.getLong(LocalAudioLibrary.FileSizeExtraKey, 0L),
                        durationMs = 0L,
                        mimeHint = srcExtras.getString(LocalAudioLibrary.MimeTypeExtraKey),
                        container =
                            srcExtras.getString(LocalAudioLibrary.DisplayNameExtraKey)
                                ?.substringAfterLast('.', "")
                                ?.lowercase()
                                .orEmpty(),
                    )
                }.getOrNull()
            durationMs = probed?.durationMs ?: 0L
            if (probed != null) {
                // 就地回填：播过一次后，列表/下次播放即可直接拿到采样率/位深/码率/时长。
                // 1.2.25：同时落盘（旧版只 put 不 save，重启后全丢，每次冷启都得重探一遍）。
                runCatching {
                    FormatCache.put(uri.toString(), 0L, probed)
                    FormatCache.save(this)
                }
            }
        }
        if (durationMs <= 0L) {
            AppLog.i(PlaybackDiagnosticsTag, "起点补时长失败 mediaId=${item.mediaId} uri=${uri}")
            return item
        }
        AppLog.i(PlaybackDiagnosticsTag, "起点补时长 mediaId=${item.mediaId} durationMs=$durationMs")
        // 1.2.25：顺带把采样率/位深/码率/声道写回 extras——「歌曲信息」弹层直接读这几个
        // 字段，旧版只补了 duration，所以那几行一直显示「—」。
        val mergedExtras =
            Bundle(srcExtras).apply {
                probed?.let { spec ->
                    if (spec.sampleRateHz > 0) {
                        putInt(LocalAudioLibrary.SampleRateHzExtraKey, spec.sampleRateHz)
                    }
                    if (spec.bitsPerSample > 0) {
                        putInt(LocalAudioLibrary.BitsPerSampleExtraKey, spec.bitsPerSample)
                    }
                    if (spec.bitrateBps > 0) {
                        putInt(LocalAudioLibrary.BitrateBpsExtraKey, spec.bitrateBps)
                    }
                    if (spec.channelCount > 0) {
                        putInt(LocalAudioLibrary.ChannelCountExtraKey, spec.channelCount)
                    }
                    if (spec.codec.isNotBlank()) {
                        putString(LocalAudioLibrary.FormatExtraKey, spec.codec)
                    }
                }
            }
        val metadata =
            item.mediaMetadata
                .buildUpon()
                .setDurationMs(durationMs)
                .setExtras(mergedExtras)
                .build()
        return item.buildUpon().setMediaMetadata(metadata).build()
    }

    /** 取当前播放队列的 mediaId 序列（用于判断是否「队列已匹配」走秒切快路径）。 */
    fun currentTimelineMediaIds(player: Player): List<String>? {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return null
        val ids = ArrayList<String>(timeline.windowCount)
        val window = androidx.media3.common.Timeline.Window()
        for (i in 0 until timeline.windowCount) {
            timeline.getWindow(i, window)
            val id = window.mediaItem.mediaId
            if (id.isNullOrBlank()) return null
            ids.add(id)
        }
        return ids
    }

    fun unscannedFileUri(mediaId: String): Uri? {
        if (!mediaId.startsWith(LocalAudioLibrary.UnscannedMediaIdPrefix)) {
            return null
        }
        val fileId =
            mediaId
                .removePrefix(LocalAudioLibrary.UnscannedMediaIdPrefix)
                .toLongOrNull()
                ?: return null
        if (fileId <= 0L) return null
        return ContentUris.withAppendedId(
            MediaStore.Files.getContentUri("external"),
            fileId,
        )
    }

    suspend fun getAudioItemsByQueueKeys(queueKeys: List<PlaybackQueueSnapshotItem>): List<MediaItem> = with(service) {
        if (queueKeys.isEmpty()) {
            return emptyList()
        }
        return if (hasAudioPermission()) {
            val exclusions = if (exclusionsReady.isCompleted) {
                exclusionsSnapshot
            } else {
                exclusionsReady.await()
            }
            localAudioLibrary.getAudioItemsByQueueKeys(queueKeys)
                .asSequence()
                .filter { item ->
                    val relativePath = item.mediaMetadata.extras
                        ?.getString(LocalAudioLibrary.RelativePathExtraKey)
                    !exclusions.isMediaHidden(item.mediaId, relativePath)
                }
                .toList()
        } else {
            emptyList()
        }
    }

    fun removeHiddenQueuedItems(exclusions: LibraryExclusions) = with(service) {
        (player as? ExoPlayer)?.removeMediaItemsMatching { item ->
            val relativePath = item.mediaMetadata.extras
                ?.getString(LocalAudioLibrary.RelativePathExtraKey)
            exclusions.isMediaHidden(item.mediaId, relativePath)
        }
    }
}
