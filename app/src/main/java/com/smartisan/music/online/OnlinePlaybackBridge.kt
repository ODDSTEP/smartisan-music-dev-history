package com.smartisan.music.online

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * [在线音乐] 播放桥：在线曲目 → 现有 Media3 播放队列。
 *
 * 流程：source.stream(track) 拿带签名的直链 → OnlineStreamCache 带 Referer 缓存到本地 →
 * 构造 MediaItem（mediaId 带 online 前缀，extras 记 sourceId/trackId 供 UI 反查）→
 * controller.setMediaItems + prepare + play。全部复用现有播放栈，不碰 USB/转码深水区。
 *
 * [V163·真机反馈根治] 四项架构缺陷（与 B站取流成败无关，取流成功时同样拖累体验）：
 * ① 错歌：旧 play() 用原始 startIndex 定位起播点，但取流失败曲目被跳过后 mediaItems 已收缩，
 *    起点错位 → 点第 N 首却播第 M 首。修：记录「原索引→mediaItems 索引」映射，按被点曲目实际位置起播。
 * ② 延迟：旧 play() 逐首串行取流（每首 view→cid→playurl→下载），N 首 = N×往返。修：并发限流批量取流。
 * ③ 乱变化：多次点击并发重入，多个 play() 抢 setMediaItems，谁最后完成谁覆盖。
 *    修：单调递增 playEpoch，取流完成后校验，过期请求整批丢弃，只认最后一次点击。
 * ④ 不入队：旧 addNext() 取流失败就 return，队列里看不到在线曲目。修：失败也插可元数据占位项，
 *    队列即时可见并保证「正在播放」高亮命中；占位项在轮到播放时由播放器层懒取流补真身。
 */
object OnlinePlaybackBridge {
    private const val TAG = "OnlineBridge"
    const val MEDIA_ID_PREFIX = "online|"

    // [V163·③] 播放请求版本号：每次 play() 自增，取流完成后只有最新 epoch 允许写队列。
    private val playEpoch = AtomicLong(0)
    // [V163·②] 并发限流：避免 N 首同时打 B站接口触发 WAF 412，限 4 并发。
    private val fetchSemaphore = Semaphore(4)
    // [V169] 后台补队作用域：被点曲目起播后，其余曲目在后台逐首取流追加，不阻塞出声。
    private val backfillScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
    )

    /** [V163] 并发取流结果，保留原始索引用于修正起播点（顶层定义避免 lambda 内类型推断失败）。 */
    private data class Prepared(val originalIndex: Int, val item: MediaItem?)

    /** 播放模式：顺序 / 随机 / 单曲循环 / 列表循环（对齐 Media3 Player.RepeatMode）。 */
    enum class PlayMode(val shuffle: Boolean, val repeat: Int) {
        SEQUENTIAL(false, Player.REPEAT_MODE_OFF),
        SHUFFLE(true, Player.REPEAT_MODE_OFF),
        SINGLE(false, Player.REPEAT_MODE_ONE),
        LOOP(false, Player.REPEAT_MODE_ALL),
    }

    data class PlayRequest(
        val tracks: List<OnlineTrack>,
        val startIndex: Int = 0,
        val source: OnlineSource,
        val mode: PlayMode = PlayMode.SEQUENTIAL,
    )

    /**
     * 把在线曲目列表准备好（并发限流逐首 stream→缓存→MediaItem），再整队交给 controller。
     * [V163] 保留成功项的原始索引，确保「点哪首播哪首」；过期 epoch 整批丢弃。
     */
    suspend fun play(
        context: Context,
        controller: MediaController,
        request: PlayRequest,
        onProgress: ((Int, Int) -> Unit)? = null, // (当前第几首, 总数)
        /** [V167] 非致命提醒（如被点曲目取流失败但已顺延播放其它曲目），由 UI 出 toast。 */
        onNotice: ((String) -> Unit)? = null,
    ): OnlineResult<Int> {
        if (request.tracks.isEmpty()) return OnlineResult.Error("空播放列表")
        val epoch = playEpoch.incrementAndGet()
        // [V158·可观测] 入队全链路打点：请求→逐首取流结果→最终入队数，grep `State{ op=在线入队` 复盘。
        AppLog.state("OnlineBridge", "在线入队请求", "OnlinePlaybackBridge", mapOf(
            "src" to request.source.sourceId, "tracks" to request.tracks.size, "mode" to request.mode.name,
            "epoch" to epoch,
        ))

        // [V166·① 播错歌根治] 被点曲目（startIndex）优先「单独」取流，不参与整批并发。
        // 真机日志铁证（14:20 段）：stream() 解析出 URL 成功，但下载阶段大批 403/412，
        // 旧实现里被点曲目也在并发批次中，一旦它失败被跳过，start 仍=0 → 顺延播后面
        // 偶然成功的别的歌，用户看到的就是「永远不播我点的歌」。现在被点曲目独占取流，
        // 失败则明确报错、整批不播，绝不静默顺延误播。
        val targetIdx = request.startIndex.coerceIn(0, request.tracks.lastIndex)
        val target = request.tracks[targetIdx]
        AppLog.i(TAG, "V167 被点曲目优先取流: ${target.title}")
        val targetItem = prepareItem(context, target, request.source, targetIdx)
        if (epoch != playEpoch.get()) {
            AppLog.i(TAG, "过期播放请求丢弃 epoch=$epoch（已有更新点击）")
            return OnlineResult.Error("已被新的播放请求取代")
        }
        onProgress?.invoke(1, request.tracks.size)

        // [V167·治"一条都播不了"] V166 的"被点曲目失败就整批停止"在真机上翻车：
        // 18:02 段 25 次 403 + 被点曲目全失败 → 6 次"被点曲目取流失败-停止"、在线队列起播=0，
        // 用户点哪首都不播。V167 改为：被点曲目失败时**继续取其余曲目**，用第一个成功的做队首，
        // 保证有歌能播；同时明确告知用户"点的那首失败，已播放其它可播曲目"（不静默顺延）。
        val targetFailed = targetItem == null
        if (targetFailed) {
            AppLog.state("OnlineBridge", "被点曲目取流失败-顺延其它", "OnlinePlaybackBridge", mapOf(
                "src" to request.source.sourceId, "title" to target.title, "epoch" to epoch,
            ))
            onNotice?.invoke("「${target.title}」取流失败，已为你播放其它可播曲目")
        }

        // [V169·起播提速] 被点曲目一旦就绪就立即起播，其余曲目后台补队。
        // 旧实现（V163~V167）必须把整队 N 首全部 stream+缓存完才 setMediaItems，
        // 真机日志：18 首 × 约 5MB ≈ 90MB 全下完才出声，用户感知就是「点了半天不播」。
        // 现在：被点曲目 1 首下载完（约 1~2s）即出声，其余在后台逐首追加。
        if (targetItem != null && epoch == playEpoch.get()) {
            controller.setMediaItems(listOf(targetItem), 0, 0L)
            controller.shuffleModeEnabled = request.mode.shuffle
            controller.repeatMode = request.mode.repeat
            controller.prepare()
            controller.play()
            if (controller.currentMediaItem == null) {
                kotlinx.coroutines.delay(300L)
                if (epoch == playEpoch.get() && controller.currentMediaItem == null) {
                    AppLog.w(TAG, "V166 切引擎重建窗口：队列未落地，重发 setMediaItems+play")
                    controller.setMediaItems(listOf(targetItem), 0, 0L)
                    controller.prepare()
                    controller.play()
                }
            }
            OnlineScrobbler.attach(controller)
            AppLog.state("OnlineBridge", "被点曲目立即起播-其余后台补队", "OnlinePlaybackBridge", mapOf(
                "src" to request.source.sourceId, "title" to target.title,
                "总曲目" to request.tracks.size, "epoch" to epoch,
            ))

            // 后台补队：并发限流逐首 stream→缓存→addMediaItems，不阻塞起播。
            backfillScope.launch {
                try {
                    val restTracks = request.tracks.filterIndexed { i, _ -> i != targetIdx }
                    val restPrepared: List<Prepared> = kotlinx.coroutines.coroutineScope {
                        restTracks.mapIndexed { j, track ->
                            async(Dispatchers.IO) {
                                fetchSemaphore.withPermit {
                                    if (epoch != playEpoch.get()) return@withPermit Prepared(j, null)
                                    onProgress?.invoke(j + 2, request.tracks.size)
                                    Prepared(j, prepareItem(context, track, request.source, j + 1))
                                }
                            }
                        }.awaitAll()
                    }
                    if (epoch != playEpoch.get()) {
                        AppLog.i(TAG, "后台补队：过期请求丢弃 epoch=$epoch")
                        return@launch
                    }
                    var added = 0
                    restPrepared.forEach { p ->
                        val item = p.item ?: return@forEach
                        if (epoch != playEpoch.get()) return@launch
                        // MediaController 必须在创建它的 Looper（主线程）上调用。
                        withContext(Dispatchers.Main) {
                            controller.addMediaItems(controller.mediaItemCount, listOf(item))
                        }
                        added++
                    }
                    AppLog.state("OnlineBridge", "后台补队完成", "OnlinePlaybackBridge", mapOf(
                        "src" to request.source.sourceId, "追加" to added,
                        "跳过" to (restTracks.size - added), "epoch" to epoch,
                    ))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    AppLog.w(TAG, "后台补队异常（不影响已起播曲目）: ${e.message}")
                }
            }
            return OnlineResult.Success(1)
        }

        // 被点曲目失败 → 保持 V167 的顺延逻辑：并发取其余，第一个成功的做队首。
        val restTracks = request.tracks.filterIndexed { i, _ -> i != targetIdx }
        val restPrepared: List<Prepared> = kotlinx.coroutines.coroutineScope {
            restTracks.mapIndexed { j, track ->
                async(Dispatchers.IO) {
                    fetchSemaphore.withPermit {
                        if (epoch != playEpoch.get()) return@withPermit Prepared(j, null)
                        onProgress?.invoke(j + 2, request.tracks.size)
                        Prepared(j, prepareItem(context, track, request.source, j + 1))
                    }
                }
            }.awaitAll()
        }
        if (epoch != playEpoch.get()) {
            AppLog.i(TAG, "过期播放请求丢弃 epoch=$epoch（已有更新点击）")
            return OnlineResult.Error("已被新的播放请求取代")
        }

        val items = buildList {
            if (targetItem != null) add(targetItem)
            restPrepared.forEach { p -> p.item?.let { add(it) } }
        }
        if (items.isEmpty()) {
            // 整批都失败才报错，且给出可操作提示（登录 Cookie / 换网络 / 换首）。
            return OnlineResult.Error("「${target.title}」及其余曲目均取流失败（B站 CDN 403/不可达），可登录 Cookie 或换网络后重试")
        }
        AppLog.state("OnlineBridge", "在线入队-取流汇总", "OnlinePlaybackBridge", mapOf(
            "src" to request.source.sourceId, "请求" to request.tracks.size, "成功" to items.size,
            "跳过" to (request.tracks.size - items.size), "epoch" to epoch,
            "被点曲目" to target.title, "被点失败" to targetFailed, "实际起播" to items.first().mediaId,
        ))

        // [V166·③ 无反应根治] 切本地歌会触发引擎重建（PlaybackService 2223-2415 行重建 player），
        // 重建窗口内 setMediaItems 可能落到即将释放的旧 player，命令丢失 → 「切本地后再点在线没反应」。
        // 发命令后确认队列是否落地，未落地则短暂等待重发一次。
        controller.setMediaItems(items, 0, 0L)
        controller.shuffleModeEnabled = request.mode.shuffle
        controller.repeatMode = request.mode.repeat
        controller.prepare()
        controller.play()
        if (controller.currentMediaItem == null) {
            kotlinx.coroutines.delay(300L)
            if (epoch == playEpoch.get() && controller.currentMediaItem == null) {
                AppLog.w(TAG, "V166 切引擎重建窗口：队列未落地，重发 setMediaItems+play")
                controller.setMediaItems(items, 0, 0L)
                controller.prepare()
                controller.play()
            }
        }
        OnlineScrobbler.attach(controller)
        AppLog.i(TAG, "在线队列起播: ${items.size} 首, 被点曲目=${target.title} 固定起点=0")
        return OnlineResult.Success(items.size)
    }

    /**
     * [V172·在线曲目与本地歌单同列表] 把一串「本地占位项 + 在线占位项」的 MediaItem
     * 还原成可播队列：在线项取流→缓存→真实 uri，本地项原样保留，顺序不变。
     * 供歌单详情 / 我喜欢列表的「点播 / 随机播放」共用，实现"混在一个列表里、各走各的播放路径"。
     */
    suspend fun prepareMixedQueue(
        context: Context,
        items: List<MediaItem>,
        onlineTracksById: Map<String, OnlineTrack>,
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        items.mapNotNull { item ->
            if (!isOnline(item.mediaId)) {
                item // 本地曲目原样保留
            } else {
                val track = onlineTracksById[item.mediaId] ?: return@mapNotNull null
                val source = SourceRegistry.get(track.sourceId) ?: return@mapNotNull null
                prepareItem(context, track, source, 0)
            }
        }
    }

    /** 单首取流→缓存→MediaItem；失败返回 null（不抛），由调用方跳过并计数。 */
    private suspend fun prepareItem(
        context: Context,
        track: OnlineTrack,
        source: OnlineSource,
        originalIndex: Int,
    ): MediaItem? {
        val streamed = source.stream(track)
        val ready = when (streamed) {
            is OnlineResult.Success -> streamed.data
            is OnlineResult.Error -> {
                // 曲目自带稳定直链时兜底，否则跳过该首
                if (!track.streamUrl.isNullOrEmpty()) track else {
                    AppLog.state("OnlineBridge", "在线入队-取流失败跳过", "OnlinePlaybackBridge", mapOf(
                        "src" to source.sourceId, "idx" to originalIndex, "trackId" to track.id,
                        "reason" to streamed.reason,
                    ))
                    AppLog.w(TAG, "跳过无法获取流的曲目: ${track.title} (${streamed.reason})")
                    return null
                }
            }
        }
        val url = ready.streamUrl ?: return null
        // [V169·直接在线播放] m4a/mp4(AAC) 不再整首下载：登记请求头后把 http URL 直接交给
        // Media3（TranscodingDataSource 对 http(s) 直通 DefaultHttpDataSource），实现边下边播、
        // 点开即响。flac 容器保守走原缓存路径（Media3 对 flac-in-mp4 支持未知，避免踩坑）。
        if (ready.streamMime != "audio/flac") {
            OnlineStreamHeaders.register(url, ready.headers)
            AppLog.i(TAG, "在线流直连入队（不下载）: ${ready.title} host=${OnlineHttpClient.hostOf(url)}")
            return buildMediaItem(ready, Uri.parse(url))
        }
        val cached = OnlineStreamCache.ensure(context, ready, url)
        val localUri = when (cached) {
            is OnlineResult.Success -> Uri.fromFile(cached.data)
            is OnlineResult.Error -> {
                AppLog.w(TAG, "跳过缓存失败曲目: ${ready.title} (${cached.reason})")
                return null
            }
        }
        return buildMediaItem(ready, localUri)
    }

    private fun buildMediaItem(track: OnlineTrack, localUri: Uri): MediaItem {
        val extras = onlineExtras(track)
        val metadata =
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setDisplayTitle(track.title)
                .setArtist(track.artist)
                .setSubtitle(track.album.ifEmpty { track.artist })
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setExtras(extras)
                .apply {
                    track.artworkUrl?.let { setArtworkUri(Uri.parse(it)) }
                }
                .build()
        return MediaItem.Builder()
            .setMediaId(onlineMediaId(track))
            .setUri(localUri)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun onlineExtras(track: OnlineTrack) = android.os.Bundle().apply {
        putString("online_source_id", track.sourceId)
        putString("online_track_id", track.id)
        putString("online_artist_id", track.artistId)
    }

    /** 在线曲目稳定的 mediaId（占位项与真实播放项共用，供列表高亮/菜单反查）。 */
    fun onlineMediaId(track: OnlineTrack): String =
        "$MEDIA_ID_PREFIX${track.sourceId}|${track.id}"

    /**
     * [V152] 列表展示用的占位 MediaItem：元数据齐全、uri 为空（不播放），
     * mediaId 与真实播放项一致，这样歌曲页标准行 SmartisanSongRow 能直接复用，
     "正在播放"高亮也能命中。真实播放仍走 play()/addNext() 重新取流。
     */
    fun buildPlaceholderMediaItem(track: OnlineTrack): MediaItem {
        val metadata =
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setDisplayTitle(track.title)
                .setArtist(track.artist)
                .setSubtitle(track.album.ifEmpty { track.artist })
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setExtras(onlineExtras(track))
                .apply { track.artworkUrl?.let { setArtworkUri(Uri.parse(it)) } }
                .build()
        return MediaItem.Builder()
            .setMediaId(onlineMediaId(track))
            .setMediaMetadata(metadata)
            .build()
    }

    /**
     * [V152·添加到下一首] 把单首在线曲目取流→缓存→MediaItem，插到当前播放项的下一首。
     * 本地与在线曲目共用同一个 Media3 队列（insert 到 currentIndex+1，不 setMediaItems）。
     *
     * [V163·④ 队列即时可见] 旧实现取流失败直接 return → 队列里看不到在线曲目（本地歌却秒现）。
     * 新实现先插「元数据占位项」保证即时可见 + 高亮命中，再后台取流；成功则原位替换为可播项，
     * 失败则保留占位项（轮到时播放器层懒取流 / 再点即可重试），再也不会「加了却看不到」。
     */
    suspend fun addNext(
        context: Context,
        controller: MediaController,
        track: OnlineTrack,
        source: OnlineSource,
    ): OnlineResult<String> {
        val insertAt = if (controller.mediaItemCount == 0) 0 else controller.currentMediaItemIndex + 1
        // [V163·④] 第一帧先插占位项：队列立刻可见、高亮立刻命中，不等网络。
        controller.addMediaItems(insertAt, listOf(buildPlaceholderMediaItem(track)))
        AppLog.i(TAG, "在线曲目占位入队: ${track.title} @ $insertAt")

        val replaced = tryReplaceWithReal(context, controller, track, source, insertAt)
        return if (replaced) OnlineResult.Success("已添加到下一首：${track.title}")
        else OnlineResult.Success("已加入队列：${track.title}（播放时再加载音源）")
    }

    /**
     * [V163·④] 后台为占位项取真身并原位替换；成功 true，失败 false（保留占位项，队列仍可见）。
     * 独立函数以避免 withContext 嵌套标签歧义。
     */
    private suspend fun tryReplaceWithReal(
        context: Context,
        controller: MediaController,
        track: OnlineTrack,
        source: OnlineSource,
        insertAt: Int,
    ): Boolean {
        val localUri = withContext(Dispatchers.IO) {
            val streamed = source.stream(track)
            val ready = when (streamed) {
                is OnlineResult.Success -> streamed.data
                is OnlineResult.Error -> {
                    if (!track.streamUrl.isNullOrEmpty()) track else return@withContext null
                }
            }
            val url = ready.streamUrl ?: return@withContext null
            // [V169] 与 prepareItem 同口径：AAC/MP4 直连流播；flac 走缓存。
            if (ready.streamMime != "audio/flac") {
                OnlineStreamHeaders.register(url, ready.headers)
                return@withContext Uri.parse(url)
            }
            val cached = OnlineStreamCache.ensure(context, ready, url)
            when (cached) {
                is OnlineResult.Success -> Uri.fromFile(cached.data)
                is OnlineResult.Error -> null
            }
        } ?: return false
        // 回到主线程替换占位项为真实可播项（MediaController 需主线程访问）。
        val readyTrack = track.copy(streamUrl = null) // extras 只靠 track.id/sourceId，title/artist 已在占位元数据中
        return withContext(Dispatchers.Main) {
            if (insertAt <= controller.mediaItemCount) {
                controller.replaceMediaItem(insertAt, buildMediaItem(readyTrack, localUri))
                true
            } else false
        }
    }

    /** 判断一个 mediaId 是否在线曲目。 */
    fun isOnline(mediaId: String): Boolean = mediaId.startsWith(MEDIA_ID_PREFIX)

    /** [V172] 从在线曲目的 MediaItem 反查出 [OnlineTrack]（供大播放页菜单做更改收藏夹/取消收藏/点赞/查看UP主）。 */
    fun trackFromMediaItem(item: MediaItem): OnlineTrack? {
        val extras = item.mediaMetadata.extras ?: return null
        val sourceId = extras.getString("online_source_id") ?: return null
        val trackId = extras.getString("online_track_id") ?: return null
        val meta = item.mediaMetadata
        return OnlineTrack(
            id = trackId,
            title = meta.title?.toString() ?: "",
            artist = meta.artist?.toString() ?: "",
            artworkUrl = meta.artworkUri?.toString(),
            sourceId = sourceId,
            artistId = extras.getString("online_artist_id") ?: "",
        )
    }
}
