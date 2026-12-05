package com.smartisan.music.playback

import android.os.SystemClock
import androidx.media3.common.Player
import com.smartisan.music.diagnostics.AppLog

/**
 * [审计整改·阶段三#15] 通知焦点恢复委托类。
 *
 * 从 PlaybackService 的 Player.Listener.onPlayWhenReadyChanged 内抽出「通知 play 后焦点丢失
 * 二次打断」的延迟复核逻辑：由通知 play 发起、期间用户没主动暂停、复核时仍暂停 → 重新 play()。
 *
 * 机械拆分原则：方法体逐字搬移，通过 `with(service)` 访问宿主字段，行为不变。
 * 判据 V135/V136（token 比对真值）随方法体迁移到本文件；V134（字段存在）仍锁 Service 声明。
 */
internal class PlaybackFocusDelegate(private val service: PlaybackService) {

    /**
     * 焦点丢失时排一次 600ms 复核恢复。
     * @param playWhenReady 来自 onPlayWhenReadyChanged 回调
     * @param reason 来自 onPlayWhenReadyChanged 回调
     */
    fun onFocusLossCheck(playWhenReady: Boolean, reason: Int) = with(service) {
        // [v34·第12点残留] 通知栏播放键触发 play 后，冷启后台首次常被系统
        // AUDIO_FOCUS_LOSS(2) 在 20~50ms 内二次打断 → 刚起来的播放被永久暂停，
        // 但通知图标已画成播放态（画在 playWhenReady 中间态）。这里在焦点丢失暂停时
        // 排一次延迟复核：由通知 play 发起、期间用户没主动暂停、复核时仍是暂停态，
        // 就重新 play()（ExoPlayer 重新申请焦点），并刷新通知图标。
        // [1.4.36·第11点修复] 旧实现用 `sinceRequest in 0..2000L` 墙钟窗口判据，但复核
        // postDelayed(600ms) 在 USB 独占/缓冲主线程拥塞下实测延迟到 2490ms 才执行，
        // 延迟本身 >2000ms 把自己判出局 → 从不重新 play（1.4.35 真机铁证）。
        // 正解：用 token 相等判定，不依赖易受拥塞影响的墙钟差值。token 由通知 play
        // 置位（:3098）、用户主动暂停清零（:3092）；只要 token 未被改动且此刻仍未播，
        // 就认为用户仍想播 → 重新 play()。另保留 30s 宽松上限仅防极端陈旧请求。
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
            val requestToken = notificationPlayRequestedAtMs
            val sinceRequest = SystemClock.elapsedRealtime() - requestToken
            if (requestToken > 0L && sinceRequest >= 0L && sinceRequest <= 30_000L) {
                focusLossRecoveryRunnable?.let { mainHandler.removeCallbacks(it) }
                val recover = Runnable {
                    focusLossRecoveryRunnable = null
                    val p = player
                    // 真值：token 未被用户主动暂停清零、期间没新请求（值未变）、此刻仍未播。
                    // 不再用 elapsed<=2000ms —— 那正是延迟自行出局的根因。
                    if (p != null && !p.isPlaying &&
                        notificationPlayRequestedAtMs == requestToken
                    ) {
                        AppLog.i(
                            "Player",
                            "焦点丢失复核：通知 play 后 ${SystemClock.elapsedRealtime() - requestToken}ms" +
                                " 仍被焦点压住，重新 play() 申请焦点 token=$requestToken",
                        )
                        PlaybackIntentAudit.play(p, "通知栏·焦点丢失恢复")?.play()
                        refreshNotificationButtons()
                        // 只恢复一次：清零 token，避免重新 play 后若再焦点丢失无限重排。
                        notificationPlayRequestedAtMs = 0L
                    } else {
                        // token 变了 = 用户主动暂停或有新请求，交给那条路径处理，不动 token。
                        AppLog.i(
                            "Player",
                            "焦点丢失复核：已恢复或用户已主动暂停/新请求，撤销 token=$requestToken" +
                                " current=${notificationPlayRequestedAtMs}",
                        )
                    }
                }
                focusLossRecoveryRunnable = recover
                mainHandler.postDelayed(recover, 600L)
                AppLog.i("Player", "焦点丢失：通知 play 后 ${sinceRequest}ms 被打断，排 600ms 复核恢复 token=$requestToken")
            }
        }
    }
}
