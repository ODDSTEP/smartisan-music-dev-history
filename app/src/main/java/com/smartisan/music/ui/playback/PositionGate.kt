package com.smartisan.music.ui.playback

/**
 * 1.3.4 / 问题 13：进度条显示位置单调门。
 * 后端状态快照偶尔会回吐一个比上一帧更小的 currentPositionMs（转码就绪、
 * 队列重建、异步 seek 落地时），进度条就会「自己往回跳一下」。
 * 这里保证同一首歌、非 seek 期间显示位置只前进不后退；切歌时自动归零，
 * seek 落地时用 [reseat] 把基准放到新位置（所以手动往回拖依然正常）。
 */
internal class PositionGate {
    private var mediaId: String? = null
    private var floorMs = 0L
    private var rollbackFrames = 0
    // [1.4.36·第10点切歌进度非零修复] 切歌 reseat(0, newId) 后，后端首帧常回吐上一首的
    // 残留大位置（如 PLAYLIST_CHANGED 的 7623ms），此时 mediaId 已是新歌 → accept 把
    // 7623 当新歌真实进度、进度条非零。用一个短保护窗把"切歌后的头几帧大回吐"丢弃。
    private var transitionGuardFrames = 0

    fun accept(next: Long, currentMediaId: String?, seeking: Boolean): Long {
        if (seeking) {
            mediaId = currentMediaId
            floorMs = next
            rollbackFrames = 0
            transitionGuardFrames = 0
            return next
        }
        if (mediaId != currentMediaId) {
            mediaId = currentMediaId
            floorMs = 0L
            rollbackFrames = 0
        }
        // 切歌保护窗内：回吐值比阈值大得多（明显是上一首残留）就丢弃，保持 0 起点。
        // 正常从 0 起播的小值（<阈值）照常放行，不影响真实进度累加。
        if (transitionGuardFrames > 0) {
            transitionGuardFrames--
            if (next > TransitionGuardMaxMs) return floorMs
        }
        // [1.4.32·验收13] 同一首歌自然播完后重播：服务端 seekToDefaultPosition() 把位置
        // 拉回 0，但 mediaId 没变、UI 侧也没进 seek 保护期，单调门会把 reported≈0 用满格
        // floorMs 顶住 → 「从头播了但进度条不动」。判据：真值比门低超过阈值且连续多帧
        // （排除后端偶发回吐一帧），认定为外部重置，把门 reseat 到真值。
        if (floorMs - next > RestartRollbackThresholdMs) {
            rollbackFrames++
            if (rollbackFrames >= RestartRollbackFrames) {
                floorMs = next
                rollbackFrames = 0
                return next
            }
        } else {
            rollbackFrames = 0
        }
        val value = if (next > floorMs) next else floorMs
        floorMs = value
        return value
    }

    fun reseat(value: Long) {
        floorMs = value
        rollbackFrames = 0
        transitionGuardFrames = 0
    }

    /**
     * [1.4.35·SYSTEM切歌进度非零修复] 切歌时连同 mediaId 一起重置。
     * 旧 [reseat] 只清 floor、不清 mediaId：SYSTEM/打碟切歌时若 state.mediaItem 尚未
     * 同步到新歌，下一帧 accept(reported, 旧id) 会认为还是同一首，用旧 floor 顶住
     * → 进度条停在"千奇百怪"的非零值（用户实测）。切歌时把 mediaId 也设为新歌，
     * 后续 accept 才是干净的新歌起点。
     */
    fun reseat(value: Long, mediaId: String?) {
        this.mediaId = mediaId
        floorMs = value
        rollbackFrames = 0
        // 切歌归零（value==0）开启保护窗；seek 落地（value>0）不开，避免压制正常拖动。
        transitionGuardFrames = if (value == 0L) TransitionGuardFrames else 0
    }

    private companion object {
        /** 回退超过 2 秒才算「重置」而非抖动。 */
        const val RestartRollbackThresholdMs = 2_000L
        /** 连续 3 帧（约 0.3~3 秒）都回退才 reseat，避免偶发回吐误伤。 */
        const val RestartRollbackFrames = 3
        /** [1.4.36] 切歌后保护帧数（约几帧），丢弃上一首残留大回吐。 */
        const val TransitionGuardFrames = 4
        /** [1.4.36] 保护窗内超过此值视为残留（新歌刚起播不可能到这么大）。 */
        const val TransitionGuardMaxMs = 3_000L
    }
}
