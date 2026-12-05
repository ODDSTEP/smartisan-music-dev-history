package com.smartisan.music.online

import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * [在线音乐] 在线曲目播放历史/心跳上报器。
 *
 * 对齐 PiliPlus：切换在线曲目时 reportHistory（进历史），播放中每 5s reportProgress
 * （心跳进度），暂停/切走/非在线曲目时不报。通过轮询 MediaController 状态实现，
 * 完全自包含——不侵入 PlaybackService 的多处播放回调，避免碰 USB/转码深水区。
 *
 * 所有上报失败静默（不影响播放）；未登录/无 csrf 由 source 内部跳过。
 */
object OnlineScrobbler {
    private const val TAG = "OnlineScrobble"
    private val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    private var job: Job? = null
    private var controller: MediaController? = null
    private var reportedMediaId: String? = null
    private var lastHeartbeatMs = 0L

    /** 起播在线队列后绑定 controller，启动轮询（重复调用会重启）。 */
    fun attach(ctrl: MediaController) {
        controller = ctrl
        if (job?.isActive == true) return
        reportedMediaId = null
        lastHeartbeatMs = 0L
        job = scope.launch {
            while (isActive) {
                runCatching { tick() }
                delay(1000L)
            }
        }
    }

    private suspend fun tick() {
        val pl = controller ?: return
        val item = runCatching { pl.currentMediaItem }.getOrNull() ?: return
        val mediaId = item.mediaId
        if (!OnlinePlaybackBridge.isOnline(mediaId)) {
            reportedMediaId = null // 切到本地曲目，重置
            return
        }
        val extras = item.mediaMetadata.extras ?: return
        val sourceId = extras.getString("online_source_id") ?: return
        val trackId = extras.getString("online_track_id") ?: return
        val source = SourceRegistry.get(sourceId) ?: return

        // 1. 新曲目 → 上报进历史
        if (reportedMediaId != mediaId) {
            reportedMediaId = mediaId
            lastHeartbeatMs = 0L
            val track = findTrack(source, trackId)
            if (track != null) source.reportHistory(track)
        }

        // 2. 播放中每 5s 心跳进度（暂停不报）
        val playing = runCatching { pl.isPlaying }.getOrDefault(false)
        val now = System.currentTimeMillis()
        if (playing && now - lastHeartbeatMs >= 5_000L) {
            lastHeartbeatMs = now
            val posMs = runCatching { pl.currentPosition }.getOrDefault(0L)
            val track = findTrack(source, trackId)
            if (track != null) source.reportProgress(track, (posMs / 1000).toInt())
        }
    }

    /**
     * 从 source 反查曲目对象。优先查不到时用最小对象（id/sourceId）构造——
     * reportHistory/reportProgress 只需要 id 和 sourceId，不依赖标题/封面。
     */
    private fun findTrack(source: OnlineSource, trackId: String): OnlineTrack =
        OnlineTrack(id = trackId, title = "", artist = "", sourceId = source.sourceId)

    fun detach() {
        job?.cancel()
        job = null
        controller = null
        reportedMediaId = null
    }
}
