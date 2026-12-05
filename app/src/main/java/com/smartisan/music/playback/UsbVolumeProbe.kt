package com.smartisan.music.playback

import android.os.SystemClock
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * [1.4.32·A2/A4/R153-补③/R161②] 硬件音量的"音频域闭环"验证探针。
 *
 * 为什么需要它：probe 双电平写回读（L2）只能证明"控制传输写进去、回读跟随"，
 * 证明不了"DAC 真的把这个音量作用在播放输出上"——TEARS DSP 那类假阳性 DAC 回读跟随
 * 但输出不变（R156/R161）。唯一能证伪的手段是**播一个已知电平的测试音，让人耳/测量确认
 * 音量写入真的改变了响度**，即台账 R161② 的"音频域闭环 L3"。
 *
 * 实现约束（防错优先）：
 *  - 只在**暂停态**注入测试音：此时 ExoPlayer 不写 Sink，避免两个线程并发写同一 native
 *    handle / 共享 pcmBuf（LoudnessEnhancer 之外的又一处并发陷阱）。
 *  - 测试音固定 440Hz 正弦、-20 dBFS（台账 A2 指定），时长 6 秒（1.4.36 统一），前后 flush，不残留。
 *  - 写入走现有 [UsbDac.Sink.write]，按 sink 的 bytesPerSample 生成左对齐 PCM，
 *    软件增益置满（测的是硬件音量，不让软件增益干扰）。
 *
 * L3 结论由用户确认（App 无法自动测 DAC 模拟输出电平）——这正是"音频域闭环"里
 * '测输出电平'这一步在纯软件侧的落地：用户耳朵或外接测量就是那个 detector。
 * 确认通过后 [markL3Verified] 才把硬件音量升级为可支撑零损失直传的级别。
 */
object UsbVolumeProbe {

    private const val TAG = "UsbVolProbe"
    private const val TONE_HZ = 440.0
    private const val TONE_DB = -20f
    // [1.4.35] 用户实测「两秒实在太短了」——延长到 6 秒，留足时间边听边调音量判断响度是否变化。
    private const val TONE_SECONDS = 6

    /** 音频域闭环验证状态。 */
    enum class L3State {
        /** 本会话未做 L3 验证。 */
        NOT_DONE,
        /** 测试音正在播放。 */
        PLAYING,
        /** 已播放，等待用户确认"音量写入是否真的改变了响度"。 */
        AWAIT_CONFIRM,
        /** 用户确认音量写入真实生效。 */
        VERIFIED,
        /** 用户确认音量没变化（假阳性 DAC）。 */
        FAILED,
    }

    private val _state = MutableStateFlow(L3State.NOT_DONE)
    val state: StateFlow<L3State> = _state

    /**
     * [1.4.39·④] L3 验证通过时记住"是哪台 DAC 通过的"（用 deviceName 当设备指纹）。
     * 切歌 / rebuild 会短暂释放 UAC 会话再重建，那是同一台 DAC，验证结论不该被清掉；
     * 只有真的换了一台 DAC（deviceName 变了）才需要重验——这正是 R161②"换设备必须重验"的语义。
     */
    @Volatile
    private var verifiedDeviceName: String? = null

    @Volatile
    private var toneJob: Job? = null

    /**
     * [1.4.41·测试音弹窗按钮不出现] 每次播放测试音自增，用于识别"这次测试音有没有被取消/重入"。
     * 播完时只有 generation 仍是自己且状态未被 reset 才置 AWAIT_CONFIRM，
     * 既修旧的脆弱 `if(state==PLAYING)`（被会话关闭重入打断就永不进 AWAIT、按钮不出现），
     * 又避免"已取消的旧测试音迟到置 AWAIT 弹幽灵按钮"。
     */
    @Volatile
    private var toneGeneration = 0

    /**
     * [1.4.43·验证自动暂停] 由 PlaybackService 注入的"暂停当前歌曲"回调。
     * 用户在播放中点硬件音量验证时，先自动暂停歌曲（触发 G-15 把 userExplicitlyPaused
     * 置 true → G-51 挡歌曲 PCM），再播测试音，避免两路 PCM 并发噪音。
     * 不再要求用户手动退回先暂停。
     */
    @Volatile
    var requestPause: (() -> Unit)? = null

    /**
     * 注入 -20dB 测试音 6 秒。若当前在播放，会先自动暂停歌曲再播测试音。
     * @return true=已开始播放（结果需用户确认）；false=无 sink / 已在播放测试音 / 暂停失败。
     */
    fun playTestTone(scope: CoroutineScope): Boolean {
        if (_state.value == L3State.PLAYING) return false
        val sink = UsbDacSinkRef.current
        if (sink == null) {
            AppLog.w(TAG, "L3 测试音无法播放：没有活跃 UAC sink（需先开 USB 独占）")
            return false
        }
        // [1.4.39·②] 播放态：歌曲 PCM 与测试音会同时写 ring → 并发噪音 + 音量波动。
        // [1.4.43] 不再直接拒绝让用户手动暂停，而是自动暂停后再播：
        // native 暂停态 fill_urb 不读 ring，测试音写进去也不出声，需 resume；但 G-51 闸
        // （userExplicitlyPaused=true）仍挡歌曲 PCM，故只有测试音独占输出、零并发。
        val wantsPlayback = runCatching {
            UsbExclusiveSinkRef.current?.wantsPlayback ?: false
        }.getOrDefault(false)
        if (wantsPlayback) {
            val pause = requestPause
            if (pause == null) {
                AppLog.w(TAG, "L3 测试音拒绝：歌曲正在播放且无暂停回调，请先暂停歌曲再验证")
                AppLog.state("SET", "l3ToneRejected", "UsbVolumeProbe.playTestTone", mapOf("reason" to "PLAYING_NO_CALLBACK"))
                return false
            }
            AppLog.i(TAG, "L3 测试音：检测到歌曲正在播放，自动暂停后再验证")
            AppLog.state("SET", "l3AutoPause", "UsbVolumeProbe.playTestTone", mapOf("reason" to "PLAYING"))
            pause() // 触发播放器暂停 → G-15 翻转 userExplicitlyPaused=true
        }
        // 生成 -20dBFS 440Hz 正弦 PCM，按 sink 位深左对齐。
        val bps = sink.bytesPerSample
        val rate = sink.sampleRate
        val channels = sink.channels
        val amp = (10.0.pow(TONE_DB / 20.0)).toFloat() // 0.1 (-20dBFS)
        // [1.4.36·DAC问题①时长统一] 1.4.35 这里 coerceAtMost(rate*4) 把 6 秒 PCM 砍成 4 秒，
        // 但下方 delay 等满 6 秒 → 后 2 秒静音，文案还写 2 秒（三处矛盾，用户实测）。去掉上限，
        // PCM 时长与 TONE_SECONDS/delay/文案统一为 6 秒。
        val frames = rate * TONE_SECONDS
        val pcm = ByteArray(frames * channels * bps)
        val phaseStep = 2.0 * PI * TONE_HZ / rate
        for (f in 0 until frames) {
            val s16 = (sin(f * phaseStep) * amp * 32767.0).toInt()
            for (c in 0 until channels) {
                val off = (f * channels + c) * bps
                when (bps) {
                    2 -> {
                        pcm[off] = (s16 and 0xFF).toByte()
                        pcm[off + 1] = ((s16 shr 8) and 0xFF).toByte()
                    }
                    3 -> {
                        val s24 = s16 shl 8
                        pcm[off] = (s24 and 0xFF).toByte()
                        pcm[off + 1] = ((s24 shr 8) and 0xFF).toByte()
                        pcm[off + 2] = ((s24 shr 16) and 0xFF).toByte()
                    }
                    else -> {
                        val s32 = s16 shl 16
                        pcm[off] = (s32 and 0xFF).toByte()
                        pcm[off + 1] = ((s32 shr 8) and 0xFF).toByte()
                        pcm[off + 2] = ((s32 shr 16) and 0xFF).toByte()
                        pcm[off + 3] = ((s32 shr 24) and 0xFF).toByte()
                    }
                }
            }
        }
        _state.value = L3State.PLAYING
        // [1.4.41] 本次测试音代号：取消/重入/reset 会让它失效，结束时据此决定是否置 AWAIT
        val myGeneration = ++toneGeneration
        AppLog.state(
            "SET", "l3ToneStart", "UsbVolumeProbe.playTestTone",
            mapOf("db" to TONE_DB, "hz" to TONE_HZ, "seconds" to TONE_SECONDS, "rate" to rate, "bps" to bps, "ch" to channels, "gen" to myGeneration),
        )
        toneJob?.cancel()
        toneJob = scope.launch(Dispatchers.IO) {
            // [1.4.43·验证自动暂停] 若刚才是从播放态自动暂停的，等 G-15 把 wantsPlayback
            // 翻成 false（播放器暂停生效、G-51 闸挡住歌曲 PCM）后再 flush/写测试音，
            // 否则测试音 PCM 仍会和尚未停下的歌曲 PCM 混在一起出噪音。最多等 1.5s。
            if (wantsPlayback) {
                var waited = 0L
                while (waited < 1_500L) {
                    val stillPlaying = runCatching {
                        UsbExclusiveSinkRef.current?.wantsPlayback ?: false
                    }.getOrDefault(false)
                    if (!stillPlaying) break
                    kotlinx.coroutines.delay(50)
                    waited += 50
                }
                AppLog.i(TAG, "L3 测试音：等待歌曲暂停生效耗时 ${waited}ms")
            }
            runCatching {
                sink.flush()
                // [1.4.39·②] 解除 native paused：暂停态 native 不读 ring，测试音写进去也不出声。
                // resume 只改 native paused；G-51 闸（userExplicitlyPaused=true）仍挡歌曲 PCM，
                // 故此刻只有测试音独占输出。
                sink.resume()
                // 软件增益置满：这一步测的是硬件音量写入，不能被软件增益掩盖。
                sink.setSoftwareGain(1f)
                val chunk = 4096 * channels * bps
                var off = 0
                // [1.4.42·测试音后段无声+按钮延迟] nativeWrite 写满 ring 会阻塞、由 worker 以
                // 实时速度消费：写 6 秒 PCM 本身往往就耗时约 6 秒（边写边播）。旧实现写完又
                // 固定 delay(6000) 再等 6 秒 → 前 6 秒有声、后 6 秒空 ring 静音、按钮晚 6~10 秒
                // 才弹（用户实测）。改为记录写入开始时刻，只补"剩余未播完"的时间：
                // 写入耗时久(背压实时)→几乎不额外等、按钮及时弹；ring 够大写入飞快→补足等待
                // 让测试音真正播满 6 秒。两种情况都不会多出静音尾巴。
                val toneStartMs = android.os.SystemClock.elapsedRealtime()
                while (off < pcm.size) {
                    val n = minOf(chunk, pcm.size - off)
                    val wrote = sink.write(pcm, off, n)
                    if (wrote <= 0) break
                    off += wrote
                }
                val elapsedMs = android.os.SystemClock.elapsedRealtime() - toneStartMs
                val remainMs = (TONE_SECONDS * 1000L - elapsedMs).coerceAtLeast(0L)
                if (remainMs > 0L) delay(remainMs)
            }
            runCatching { sink.flush() }
            // 测试音结束：恢复 native paused 暂停态（清 ring、worker 只发静音保活），
            // 避免空 ring 长期 underrun 空转。
            runCatching { sink.pause() }
            // [1.4.41·按钮不出现根治] 只要本次测试音没被取消/重入（generation 未变），播完就
            // 无条件进 AWAIT_CONFIRM——去掉旧的 `if(_state==PLAYING)` 脆弱前置：会话关闭重入、
            // reset 竞态都会让状态不再是 PLAYING，导致按钮永不出现（用户"播完按钮根本不出来"）。
            if (toneGeneration == myGeneration) {
                _state.value = L3State.AWAIT_CONFIRM
                AppLog.i(TAG, "L3 测试音播放结束，等待用户确认音量写入是否改变响度 gen=$myGeneration")
            } else {
                AppLog.i(TAG, "L3 测试音已结束但已被取消/重开(gen=$myGeneration→$toneGeneration)，不置 AWAIT")
            }
        }
        return true
    }

    /**
     * 用户确认 L3 结果。pass=true 表示"播放中调音量确实改变了响度"→ 音频域闭环通过。
     */
    fun confirmL3(pass: Boolean, deviceName: String? = null): Boolean {
        val prev = _state.value
        // [1.4.35·验证体系架空修复] 旧实现无视当前状态直接置 VERIFIED——即使测试音因
        // 「没有活跃 UAC sink」根本没播（状态仍是 NOT_DONE），用户点「通过」也能把
        // 硬件音量升成 VERIFIED、进而开零损失，验证结果与实际播放完全脱钩（实测日志）。
        // 修法：只有测试音真的播完进入 AWAIT_CONFIRM 才允许确认；否则拒绝并记日志。
        if (prev != L3State.AWAIT_CONFIRM) {
            AppLog.w(TAG, "L3 确认被拒：测试音未成功播放完（state=${prev.name}），不能凭空确认")
            AppLog.state(
                "SET", "l3ConfirmRejected", "UsbVolumeProbe.confirmL3",
                mapOf("old" to prev.name, "pass" to pass),
            )
            return false
        }
        _state.value = if (pass) L3State.VERIFIED else L3State.FAILED
        // [1.4.39·④] 通过时记下设备指纹；同设备切歌重建会话时据此保留结论。
        if (pass) verifiedDeviceName = deviceName
        AppLog.state(
            "SET", "l3Confirm", "UsbVolumeProbe.confirmL3",
            mapOf("old" to prev.name, "pass" to pass, "new" to _state.value.name, "device" to (deviceName ?: "-")),
        )
        return true
    }

    /**
     * [1.4.39·④] 新 UAC 会话建立时调用：若已验证结论来自**另一台** DAC，则清掉要求重验；
     * 同一台 DAC 的切歌 / rebuild 保留 VERIFIED。deviceName 为空时保守不清（避免误伤正在验证）。
     */
    fun onSessionReady(deviceName: String?) {
        if (deviceName.isNullOrBlank()) return
        val verified = verifiedDeviceName
        if (_state.value == L3State.VERIFIED && verified != null && verified != deviceName) {
            AppLog.i(TAG, "L3 换设备重验：已验证=$verified 当前=$deviceName，清 VERIFIED")
            reset()
        }
    }

    /**
     * [1.4.36·DAC问题②弹窗按钮消失] 验证进行中（测试音播放中 / 等用户确认）标记。
     * onSessionClosed 据此跳过重置——否则坏通道 DAC 在测试音 6 秒窗口内反复 uac session lost，
     * 每次都把 PLAYING/AWAIT_CONFIRM 清回 NOT_DONE，协程结束的 `if(state==PLAYING)` 不成立，
     * 永远进不了 AWAIT_CONFIRM → 弹窗「通过/失败」按钮不显示（用户实测"测完弹窗不变、没处点通过"）。
     */
    fun isVerifying(): Boolean =
        _state.value == L3State.PLAYING || _state.value == L3State.AWAIT_CONFIRM ||
            _state.value == L3State.VERIFIED

    /** 测试音正在播放（此期间音量键应作用于 DAC 硬件控件，让验证真实）。 */
    fun isPlayingTone(): Boolean = _state.value == L3State.PLAYING

    /** 会话关闭/引擎切换时重置，避免把上一台 DAC 的 L3 结论带到新设备。 */
    fun reset() {
        toneJob?.cancel()
        toneJob = null
        // [1.4.41] 让正在跑的测试音 generation 失效，避免它播完迟到置 AWAIT 弹幽灵按钮。
        toneGeneration++
        if (_state.value != L3State.NOT_DONE) {
            AppLog.i(TAG, "L3 状态重置：${_state.value} -> NOT_DONE")
        }
        _state.value = L3State.NOT_DONE
        verifiedDeviceName = null
    }

    fun isL3Verified(): Boolean = _state.value == L3State.VERIFIED

    /** [1.4.39·④] 当前 VERIFIED 结论绑定的设备名（诊断/UI 用）。 */
    fun verifiedDevice(): String? = verifiedDeviceName
}
