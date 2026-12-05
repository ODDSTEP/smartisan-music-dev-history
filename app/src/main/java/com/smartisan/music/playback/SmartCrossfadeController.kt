package com.smartisan.music.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import com.smartisan.music.data.settings.SmartCrossfadeStore
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * [1.4.19·S07] 智能过渡（自动混音）控制器 —— 方案B：音量包络淡入淡出。
 *
 * 单 Player 无法同时播两首歌做真双曲叠加。这里用现有 `player.volume`（Media3 的 PCM/系统
 * 增益，工程里 [PlaybackStartFadeController] 已验证可用）在切歌前施加淡出、切歌后施加淡入，
 * 听感是平滑过渡；不碰 DSP 核心、不影响稳定性。默认关闭，开了才生效。
 *
 * 只作用于「用户主动下一曲」与「自动播到结尾切下一曲」：
 *  - 主动：由 [PlaybackStartFadePlayer.seekToNext] 调用 [crossfadeOnUserSkip]；
 *  - 自动：由进度 ticker [onProgressTick] 提前淡出 + [onAutoTransition] 切歌后淡入。
 * seek / 暂停 / 点选单曲不经过这些入口；且在暂停、seek 拉回、引擎重建时会 [cancel] 恢复音量，
 * 不会卡在半淡出状态。
 */
internal class SmartCrossfadeController(
    private val scope: CoroutineScope,
) {
    private var fadeJob: Job? = null
    /** 自动淡出针对的 mediaId；非空表示「上一首已淡出」，用于切歌后判定是否需要淡入。 */
    private var fadingOutMediaId: String? = null

    /** [1.4.23] 最近一次已做过淡入的 mediaId，避免同一首被重复淡入。 */
    private var lastFadedInMediaId: String? = null
    /** [1.4.23] 由 seekToNext 主动淡化接管，onTransitionFadeIn 此帧跳过，避免双重淡入。 */
    @Volatile private var skipHandledByUserSkip = false

    /** 淡出/淡入各自的时长基准（毫秒）= 配置秒数的一半。 */
    private val halfFadeMs: Long
        get() = SmartCrossfadeStore.currentDurationSec() * 500L

    /**
     * [1.4.42·方向B行业正解] 是否执行交叉淡化（crossfade）。
     *
     * 行业共识（Melodius/Guayadeque/DJ 社区）：
     *  - **顺序播放 / 专辑 / Live → gapless 无缝衔接**：过渡是艺术家设计好的（歌尾自带
     *    渐弱+静音、歌头自带淡入），播放器再叠一层 crossfade 会把掌声/延续音叠两次、
     *    吃掉原过渡，属帮倒忙。此时即使开关开着也不淡化，尊重原曲。
     *  - **随机播放 / 不相关歌曲 → crossfade 可选**：消除歌曲间死寂，此时才做淡化。
     *
     * 因此 crossfade 生效 = 开关开启 **且** shuffle 开启。顺序播放永远 gapless。
     * 返回 false 时调用方直接走原生切歌（零包络、零叠加）= gapless。
     */
    private fun shouldCrossfade(player: Player, event: String): Boolean {
        if (!SmartCrossfadeStore.currentEnabled()) {
            AppLog.i("BassXfade", "XFD ev=$event decision=gapless reason=switch-off")
            return false
        }
        if (!player.shuffleModeEnabled) {
            AppLog.i(
                "BassXfade",
                "XFD ev=$event decision=gapless reason=sequential(shuffle-off)" +
                    " —— 顺序播放尊重歌曲自带淡入淡出/尾部静音，不叠加不淡化（1.4.42 方向B）",
            )
            return false
        }
        AppLog.i("BassXfade", "XFD ev=$event decision=crossfade reason=shuffle+switch-on")
        return true
    }

    /** [1.4.36·第12点] envelope 淡入起始音量下限：避免从 0 渐入叠加低软件增益(sg)导致切歌后长段无声。 */
    private val envelopeFadeInFloor: Float = 0.5f

    /** 用户主动切下一曲：淡出当前曲 → 切歌 → 淡入下一曲。 */
    fun crossfadeOnUserSkip(player: Player, skipAction: () -> Unit) {
        if (!shouldCrossfade(player, "userSkip")) {
            AppLog.i("BassXfade", "XFD ev=skip-gapless src=userSkip → 直接切（gapless：顺序播放或未开开关）")
            skipAction()
            return
        }
        // [1.4.28] BASS 真双曲混音已经接管时，包络必须完全让位：
        // 再淡出一次会把 mixer 的淡化曲线压成两段，切歌后新曲还会被从 0 音量重拉一遍。
        if (BassCrossfadeQueue.realMixActive()) {
            AppLog.i("BassXfade", "XFD ev=skip-real-mix src=userSkip → 真双曲混音接管，包络让位")
            cancel(player, "realMixActive")
            skipAction()
            return
        }
        // [R152·2026-11-26·用户最痛] 暂停 / 未就绪时不跑淡出，直接切。
        //
        // 旧实现无条件先跑 halfFadeMs（默认 3 秒）淡出，淡出完成才执行 skipAction()。
        // 这 3 秒里任何一次 cancel（暂停时 onPlayWhenReadyChanged、用户 seek、第二次点按）
        // 都会让协程 isActive=false，skipAction() 永不执行 → 点了下一首却卡住不切。
        // 日志铁证：所有 lastUser=onNextClick 的记录 op 都是"播放意图->播放/暂停"，
        // 没有一条真正的切歌 transition；而上一首（seekToPrevious 未套淡出）一直正常。
        if (!player.isPlaying || player.playbackState != Player.STATE_READY) {
            cancel(player, "userSkipNotPlaying")
            if (player.volume <= 0f) player.volume = 1f
            AppLog.i("BassXfade", "用户切歌：非播放态(st=${player.playbackState} playing=${player.isPlaying})，跳过淡出直接切（R152）")
            skipAction()
            return
        }
        // [v34·第14点现象①] 真混音没激活时，手动「下一曲」旧代码要先跑 halfFadeMs
        // （默认 3 秒）淡出才切歌 → 用户看到"跳一下/过一会儿才切"，连点还会 cancel 重启。
        // 行业惯例：手动切歌时当前曲通常在中段、无尾部窗口可重叠，真无缝只用于自动播到结尾；
        // 手动切歌应当像「上一曲」一样即时切歌 + 淡入。这里直接 skipAction() 后淡入，
        // 不再等 3 秒淡出，与 seekToPrevious 对称，消除 3 秒延迟。
        skipHandledByUserSkip = true
        cancel(player, "userSkipRestart")
        if (player.volume <= 0f) player.volume = 1f
        AppLog.i("BassXfade", "XFD ev=skip-fast chain=envelope src=userSkip → 即时切歌+淡入（去掉 3 秒淡出等待）")
        skipAction()
        fadeJob = scope.launch {
            AppLog.i("BassXfade", "XFD ev=fade-in-start chain=envelope src=userSkip ms=$halfFadeMs floor=$envelopeFadeInFloor")
            fade(player, envelopeFadeInFloor, 1f, halfFadeMs)
            AppLog.i("BassXfade", "XFD ev=fade-in-done chain=envelope src=userSkip")
            fadeJob = null
        }
    }

    /**
     * 播放进度 ticker（每 250ms）：歌曲临近结尾（剩余 ≤ 淡出基准）时自动淡出。
     * 若用户在淡出途中把进度拉回或暂停，则撤销淡出并恢复音量，不留下半截静音。
     */
    fun onProgressTick(player: Player) {
        if (!shouldCrossfade(player, "autoEnd")) {
            // gapless：若有上一轮残留的尾部淡出（如用户刚关了随机/开关），恢复满音量。
            if (fadingOutMediaId != null || fadeJob?.isActive == true) cancel(player, "gapless")
            return
        }
        // [1.4.28] 真双曲混音进行中：淡出由 BassCrossfadeMixer 负责，这里不再压音量。
        if (BassCrossfadeQueue.realMixActive()) {
            if (fadingOutMediaId != null) cancel(player, "tickRealMix")
            return
        }
        val item = player.currentMediaItem
        if (item == null) {
            if (fadingOutMediaId != null) cancel(player, "tickNoItem")
            return
        }
        val duration = player.duration
        val remaining = if (duration > 0L && duration != C.TIME_UNSET) {
            duration - player.currentPosition
        } else {
            Long.MAX_VALUE
        }
        if (fadingOutMediaId == item.mediaId) {
            // 已淡出过：进度被拉回窗口外或已暂停 → 撤销
            if (!player.isPlaying || remaining > halfFadeMs || remaining <= 0L) {
                cancel(player, "tickWindowLeft")
            }
            return
        }
        if (fadeJob?.isActive == true || !player.isPlaying) return
        if (remaining <= 0L || remaining > halfFadeMs) return
        fadingOutMediaId = item.mediaId
        AppLog.i(
            "BassXfade",
            "XFD ev=fade-out-start chain=envelope src=autoEnd id=${item.mediaId}" +
                " remaining=$remaining ms=${remaining.coerceAtMost(halfFadeMs)}" +
                " dur=${player.duration} vol=${player.volume}",
        )
        fadeJob = scope.launch {
            fade(player, player.volume.coerceIn(0f, 1f), 0f, remaining.coerceAtMost(halfFadeMs))
            // 不主动切歌，交给播放器自然过渡到下一首。
            fadeJob = null
        }
    }

    /** 自动切歌发生（onMediaItemTransition AUTO）：若上一首走过淡出，则淡入新曲。 */
    fun onAutoTransition(player: Player) {
        if (!shouldCrossfade(player, "autoTransition")) {
            // gapless：顺序播放切歌走原生无缝衔接，恢复满音量（清除可能的尾部淡出残留）。
            restoreVolumeIfNeeded(player, "autoTransitionGapless")
            return
        }
        // [1.4.33·验收第14点] 真混音已负责这一曲开头时，包络绝不二次淡入。
        // 原 realMixJustFinished() 只认"3 秒内 finish"，但用户拖进度条 A 曲被重新 open、
        // 真混音被 abort 后 A 曲继续播到结尾，切歌时早已超窗 → 包络误跑 fade-in，
        // 把真混音播过的 B 曲开头从 0 音量重拉 = "开头突然断掉"听感。
        // 用 isIntroOwnedByMediaId 精确按"这首曲的开头是否真混音负责"判断，直到消费掉。
        if (BassCrossfadeQueue.realMixJustFinished() ||
            BassCrossfadeQueue.isIntroOwnedByMediaId(player.currentMediaItem?.mediaId)
        ) {
            // [1.4.35·自动切歌无声修复] 之前这里直接 return「包络不重复拉」，漏了一件事：
            // 若上一首走的是 envelope fade-out（tick 里 realMixActive() 已 false 时把
            // player.volume 拉到了 0），切到本曲时真混音分支 return 不恢复 → 本曲 volume=0
            // 无声、进度条照走（用户实测「自动切歌后无声、手动拖一下才有声」）。
            // 修法：真混音负责开头淡入时 player.volume 应保持 1，先取消可能残留的
            // envelope fadeJob，再把被拉低的音量恢复满档；mixer 内部的 B 曲淡入不受影响。
            fadeJob?.cancel()
            fadeJob = null
            restoreVolumeIfNeeded(player, "autoTransitionRealMix")
            AppLog.i("BassXfade", "XFD ev=auto-transition-real-mix → 混音已从 0 淡入过，包络不重复拉")
            BassCrossfadeQueue.clearIntroOwner()
            return
        }
        if (skipHandledByUserSkip) skipHandledByUserSkip = false
        if (fadingOutMediaId == null) {
            AppLog.i("BassXfade", "XFD ev=auto-transition-skip 上一首没走淡出（末尾没到窗口），不做淡入")
            return
        }
        val fadedId = fadingOutMediaId
        fadingOutMediaId = null
        fadeJob?.cancel()
        AppLog.i(
            "BassXfade",
            "XFD ev=fade-in-start chain=envelope src=autoTransition from=$fadedId" +
                " to=${player.currentMediaItem?.mediaId ?: "-"} ms=$halfFadeMs",
        )
        // [1.4.36·第12点自动切歌无声修复] 1.4.35 这里 player.volume=0→fade(0→1)：
        // 尾部 fade-out 已把 volume 拉到 0，切歌后再从 0 慢慢爬 halfFadeMs（如 3s），
        // 叠加系统软件增益 sg 被验证流程压到极低（真机 sg=0.001~0.046）→ volume×sg 起始段
        // 近乎无声，用户"自动切歌后无声、手动拖一下才有声"。真机日志证明切歌全走 envelope，
        // 而 1.4.35 的 restoreVolumeIfNeeded 只在真混音分支调用，envelope 完全没覆盖。
        // 修法：切歌瞬间先把 volume 恢复到 1（消除 fade-out 残留的 0），envelope 淡入改为
        // 从非零下限起步，保证任意 sg 下切歌即有声；保留轻微渐入不破坏过渡听感。
        restoreVolumeIfNeeded(player, "autoTransitionEnvelope")
        fadeJob = scope.launch {
            fade(player, envelopeFadeInFloor, 1f, halfFadeMs)
            AppLog.i(
                "BassXfade",
                "XFD ev=fade-in-done chain=envelope src=autoTransition floor=$envelopeFadeInFloor" +
                    " sgNote=volume从非零起步避免叠加低增益无声",
            )
            fadeJob = null
        }
    }

    /**
     * [1.4.23·过渡生效兜底] 任何真实换歌（含 PLAYLIST_CHANGED / SEEK 等非 AUTO reason）都补一次淡入。
     *
     * 真机日志铁证：声音库的切歌 reason 几乎全是 PLAYLIST_CHANGED / SEEK，AUTO 极少，
     * 而旧逻辑只在 AUTO 时淡入 → 用户开了过渡却"跟没开一样"。这里对所有换歌兜底淡入，
     * 并做三重去重：① seekToNext 已主动淡化的跳过；② 同一 mediaId 不重复；③ 首曲不淡入。
     */
    fun onTransitionFadeIn(player: Player, newMediaId: String?) {
        if (!shouldCrossfade(player, "transition")) {
            // gapless：所有换歌走原生无缝衔接，恢复满音量（尊重歌曲自带淡入淡出）。
            restoreVolumeIfNeeded(player, "transitionGapless")
            return
        }
        // [1.4.28] 刚刚结束真混音：下一曲开头已经由 mixer 从 0 淡入并播过一段，
        // 这里再 player.volume=0 重拉一遍会让新曲开头音量掉下去再爬起来。
        // [1.4.33] 追加 isIntroOwnedByMediaId：真混音被拖进度条 abort 后仍认得这首曲，
        // 补上 realMixJustFinished 时间窗失效的漏洞（详见 onAutoTransition 注释）。
        if (BassCrossfadeQueue.realMixJustFinished() ||
            BassCrossfadeQueue.isIntroOwnedByMediaId(newMediaId)
        ) {
            // [1.4.35·自动切歌无声修复] 同 onAutoTransition：真混音分支 return 前必须
            // 恢复被 envelope fade-out 拉低的 player.volume，否则新曲 volume=0 无声。
            fadeJob?.cancel()
            fadeJob = null
            restoreVolumeIfNeeded(player, "transitionRealMix")
            BassCrossfadeQueue.clearIntroOwner()
            return
        }
        if (skipHandledByUserSkip) {
            skipHandledByUserSkip = false
            return
        }
        if (newMediaId.isNullOrBlank() || newMediaId == lastFadedInMediaId) {
            AppLog.i(
                "BassXfade",
                "XFD ev=fade-in-skip src=transition id=$newMediaId" +
                    " reason=${if (newMediaId.isNullOrBlank()) "no-id" else "already-faded"}",
            )
            return
        }
        // 由 onAutoTransition 主导淡入时，fadingOutMediaId 已被清；避免与主动淡化叠加。
        if (fadeJob?.isActive == true) {
            AppLog.i("BassXfade", "XFD ev=fade-in-skip src=transition id=$newMediaId reason=fade-job-active")
            return
        }
        lastFadedInMediaId = newMediaId
        fadeJob?.cancel()
        AppLog.i(
            "BassXfade",
            "XFD ev=fade-in-start chain=envelope src=transition id=$newMediaId ms=$halfFadeMs",
        )
        // [1.4.36·第12点] 同 autoTransition：不把 volume 拉到 0 重爬，从非零下限起步避免无声。
        restoreVolumeIfNeeded(player, "transitionEnvelope")
        fadeJob = scope.launch {
            fade(player, envelopeFadeInFloor, 1f, halfFadeMs)
            AppLog.i("BassXfade", "XFD ev=fade-in-done chain=envelope src=transition id=$newMediaId floor=$envelopeFadeInFloor")
            fadeJob = null
        }
    }

    /** 取消当前的淡入/淡出并恢复满音量（暂停、引擎重建、关闭开关时调用）。 */
    fun cancel(player: Player?, reason: String = "unspecified") {
        val hadJob = fadeJob?.isActive == true
        fadeJob?.cancel()
        fadeJob = null
        val restored = player != null && player.volume < 1f
        fadingOutMediaId = null
        if (player != null && player.volume < 1f) player.volume = 1f
        // [1.4.30·R140] 取消是最容易"静音卡住"的路径：没这条日志就只能看到
        // "音量莫名变 1"或"莫名变 0"，查不出是谁取消的。
        if (hadJob || restored) {
            AppLog.i("BassXfade", "XFD ev=cancel reason=$reason hadJob=$hadJob restoredVol=$restored")
        }
    }

    /**
     * [1.4.35] 真混音接管开头时，若 envelope fade-out 曾把 player.volume 拉低，恢复到满档。
     * 真混音的 B 曲淡入是 mixer 内部包络负责的，player 自身音量必须是 1，否则新曲无声。
     */
    private fun restoreVolumeIfNeeded(player: Player, reason: String) {
        if (player.volume < 1f) {
            AppLog.i("BassXfade", "XFD ev=restore-volume reason=$reason from=${player.volume} to=1.0")
            player.volume = 1f
        }
        fadingOutMediaId = null
    }

    private suspend fun fade(
        player: Player,
        from: Float,
        to: Float,
        durationMs: Long,
    ) {
        val steps = 18
        val stepDelay = (durationMs / steps).coerceAtLeast(1L)
        repeat(steps) { step ->
            if (!currentCoroutineContext().isActive) return
            val frac = (step + 1).toFloat() / steps
            player.volume = (from + (to - from) * frac).coerceIn(0f, 1f)
            delay(stepDelay)
        }
        if (currentCoroutineContext().isActive) player.volume = to
    }
}
