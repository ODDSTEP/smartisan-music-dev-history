package com.smartisan.music.playback

import android.content.Context
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.SystemClock
import android.widget.Toast
import androidx.media3.exoplayer.ExoPlayer
import com.smartisan.music.MusicApplication
import com.smartisan.music.R
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * [审计整改·阶段三#15] USB 路由/独占委托类。
 * 从 PlaybackService 拆出「USB 输出路由」职责的 8 个方法（方法体逐字搬移，with(service) 访问宿主字段）。
 * V140 判据 findDac(it) 随方法体迁移到本文件。
 */
internal class PlaybackUsbRouteDelegate(private val service: PlaybackService) {

        fun refreshUsbRoute(prefChanged: Boolean = false): Unit {
        with(service) {
        val manager = getSystemService(Context.USB_SERVICE) as? UsbManager
        val enabled = usbExclusivePref
        val dac = manager?.let { UsbDac.findDac(it) }
        // 1.3.3：USB 独占开关 / 插拔 / 权限授予是绝大多数问题的前提条件，
        // 每次都留一帧，明确「开关值、是否检测到 DAC、是否由设置触发」。
        logState(
            op = "刷新 USB 输出路由",
            source = "refreshUsbRoute",
            extra = mapOf(
                "prefExclusive" to enabled,
                "dacFound" to (dac != null),
                "prefChanged" to prefChanged,
            ),
        )

        // [v10·独占熔断] 用户开关的变化优先于熔断态：关→清熔断；手动重开→清熔断并给新机会。
        // 这样"点了开关没反应"不再发生——每次手动操作都真正生效。
        if (prefChanged) {
            usbGuardCleanupDone = false
            if (!enabled) {
                exclusiveDegraded = false
                exclusiveLostAtMs.clear()
                exclusiveSessionOpenedAtMs = 0L
                AppLog.i("Usb", "用户关闭独占：清除熔断态，下次开启重新尝试")
            } else {
                // 手动重新打开：无条件清熔断，给一次新的机会（尊重用户意图）
                exclusiveDegraded = false
                exclusiveLostAtMs.clear()
                exclusiveSessionOpenedAtMs = 0L
                AppLog.i("Usb", "用户重新打开独占：清除熔断态，重新尝试独占通道")
            }
        }
        // 已熔断且开关仍处于开、但本次不是用户主动重开：保持共享输出，绝不自动重试独占。
        // 这是止损的核心——后台/切歌/重枚举都不会再把坏通道拖进重建风暴。
        if (enabled && exclusiveDegraded && !prefChanged) {
            AppLog.w("Usb", "独占处于熔断降级态，保持共享输出（用户手动重开开关可重试）")
            // [v11·关独占后无声根治] native 崩溃重启后，声卡可能残留在"内核已认领但 ALSA
            // 状态脏 / 旧 preferredDevice 仍指向已崩 UAC 通道"的半占用态，导致共享输出
            // 没声音。这里在熔断态下做一次性的 USB 复位 + 清路由 + 共享输出重建，把声卡
            // 干净地还给系统（等效重新插拔）。进程内只做一次，绝不反复重建。
            if (!usbGuardCleanupDone) {
                usbGuardCleanupDone = true
                AppLog.i("Usb", "熔断态首次清理：USB 复位 + 清路由 + 重建共享输出（恢复关独占后无声）")
                usbExclusiveActive = false
                usbRouteLogged = false
                usbPermissionRequested = false
                UsbDac.closeQuietly(reset = true)
                setNoisySuppression(true)
                AudioOutputRouter.setPreferredDevice(null)
                rebuildOutput("exclusive guard cleanup", delayMs = ExclusiveRebindDelayMs)
            }
            return
        }

        if (!enabled) {
            // [1.4.24·R38] 关掉独占时作废看门狗，避免 3 秒后误报"假独占"。
            exclusiveWatchdogToken++
            if (usbExclusiveActive || usbRouteLogged) {
                AppLog.i("Usb", "exclusive off -> release dac and rebuild shared output")
                usbExclusiveActive = false
                usbRouteLogged = false
                usbPermissionRequested = false
                // 1.2.4：用户手动关闭独占时对设备做一次 USB 复位（等效重新插拔），
                // 让内核重新认领全部接口——否则带麦耳机的麦克风会一直失效，必须重新插拔。
                UsbDac.closeQuietly(reset = true)
                setNoisySuppression(true)
                AudioOutputRouter.setPreferredDevice(null)
                // 内核驱动要重新 probe 才会把声卡还给系统，立刻重建会落到扬声器
                rebuildOutput("exclusive off", delayMs = ExclusiveRebindDelayMs)
            } else if (prefChanged) {
                // [v24·R20-a] 重启后独占开关记忆为开、但会话因首曲 3001 错误没建立成功时，
                // usbExclusiveActive/usbRouteLogged 都是 false，上面的 reset 分支整个被跳过，
                // 上一进程 force-stop 残留的内核半占用态没清 → 关了开关 USB 仍被独占、麦克风
                // 失效。用户手动关开关（prefChanged）时，即使本次没有活动会话，也做一次
                // 不依赖进程内 active 状态的设备复位（claim+USBDEVFS_RESET），把声卡干净地
                // 还给系统。只在开关真正由开→关时触发，避免每次启动/插拔都重置声卡。
                AppLog.i("Usb", "exclusive off (no active session) -> resetOrphanedDevice (clear kernel residue)")
                UsbDac.resetOrphanedDevice(this)
                setNoisySuppression(true)
                AudioOutputRouter.setPreferredDevice(null)
            }
            return
        }

        if (dac == null) {
            // 没插 DAC：保持共享输出；若刚才是独占状态说明真拔线了
            if (usbExclusiveActive) {
                usbExclusiveActive = false
                usbRouteLogged = false
                // [1.4.24·USB释放重连] 非手动关闭（掉线/切引擎等）也必须像手动关闭一样
                // 复位设备并清除输出路由偏好，否则内核驱动不重绑、系统媒体/麦克风仍被占用，
                // 用户得手动开关一次独占才恢复。closeQuietly(reset=true) 内部对已拔设备
                // 会安全失败（closeQuietly 吞异常），不会引发新问题。
                UsbDac.closeQuietly(reset = true)
                setNoisySuppression(true)
                AudioOutputRouter.setPreferredDevice(null)
                if (player?.isPlaying == true) {
                    PlaybackIntentAudit.trace("USB DAC 物理掉线（独占中）") { player?.pause() }
                    runCatching {
                        Toast.makeText(this, R.string.usb_device_lost, Toast.LENGTH_SHORT).show()
                    }
                    AppLog.w("Usb", "usb dac detached while exclusive: paused, not rerouted")
                }
            }
            return
        }

        if (!UsbDac.hasPermission(this)) {
            if (usbPermissionRequested) return
            usbPermissionRequested = true
            AppLog.i("Usb", "requesting usb permission for ${dac.productName}")
            UsbDac.ensure(this) { device ->
                usbPermissionRequested = false
                if (device != null) {
                    AppLog.i("Usb", "usb permission granted -> build exclusive output")
                    // claim 之前先抑制误报的 NOISY（此回调不在主线程，统一经主线程下发）
                    setNoisySuppression(false)
                    rebuildOutput("permission granted")
                } else {
                    AppLog.w("Usb", "usb permission denied, exclusive unavailable")
                }
            }
            return
        }

        // [1.4.24·R38 假独占根治] 关键改动：不再把 AudioTrack 的 preferredDevice 指到 USB。
        //
        // 旧实现的顺序是「先设 preferredDevice=USB，再 rebuildOutput」。当 UAC 会话实际
        // 没建起来时，共享 AudioTrack 会被路由到一个未被激活的 USB 端点：数据被静默丢弃，
        // 进度条照走、耳机没声，只有走独立 SoundPool 通道的爆豆音能响（2026-11-24 03:08
        // 用户实测）。USB DAC 插着时系统本来就会把媒体路由过去，强制指定反而制造了这个坑。
        //
        // 正确顺序：先主动把 UAC 会话开起来；开不起来就老老实实走系统共享输出（系统自己
        // 选路由），并明确告知用户"未建立独占"，绝不允许出现"开关显示已开、实际没独占"。
        val currentSink = UsbExclusiveSinkRef.current
        val opened = currentSink?.forceReopen(player?.playWhenReady == true) == true
        if (opened) {
            usbExclusiveActive = true
            usbRouteLogged = true
            usbExclusiveRequestedAtMs = 0L
            // 会话已直连 UAC，共享 AudioTrack 不再参与放音；清掉之前可能残留的
            // preferredDevice（指向已被系统摘除的 USB 端点会让 AudioTrack 静默丢数据）。
            AudioOutputRouter.setPreferredDevice(null)
            // claim 之前先抑制误报的 NOISY，否则系统会把它当成"拔耳机"直接暂停
            setNoisySuppression(false)
            AppLog.i("Usb", "exclusive on -> 已主动建立 UAC 会话（未重建输出、未改 preferredDevice）")
        } else if (!UsbDac.isActive && (prefChanged || !usbRouteLogged)) {
            AudioOutputRouter.setPreferredDevice(usbDevices.firstOrNull()?.audioDeviceInfo)
            AppLog.i("Usb", "exclusive on -> 主动开会话失败，rebuild output 兜底（等 configure）")
            usbRouteLogged = true
            usbExclusiveActive = true
            setNoisySuppression(false)
            rebuildOutput("exclusive on")
            startExclusiveWatchdog()
        } else if (UsbDac.isActive) {
            usbExclusiveActive = true
        }
        }
    }

        fun startExclusiveWatchdog(): Unit {
        with(service) {
        val token = ++exclusiveWatchdogToken
        exclusiveWatchdogRequestedAtMs = SystemClock.elapsedRealtime()
        mainHandler.postDelayed({
            if (token != exclusiveWatchdogToken) return@postDelayed
            if (!usbExclusivePref) return@postDelayed
            val active = UsbDac.isActive
            val elapsed = SystemClock.elapsedRealtime() - exclusiveWatchdogRequestedAtMs
            if (!active) {
                AppLog.audit(
                    "Usb",
                    "独占看门狗：开关已开但 UAC 会话仍未建立（假独占）",
                    "PlaybackService.startExclusiveWatchdog",
                    mapOf(
                        "elapsedMs" to elapsed,
                        "isActive" to false,
                        "sinkUsbOpen" to (UsbExclusiveSinkRef.current?.usbSessionActive() ?: false),
                        "degraded" to exclusiveDegraded,
                    ),
                )
                UsbExclusiveSinkRef.setFallbackReason(
                    "USB 独占未建立：DAC 未响应或输出格式未变化，当前为系统共享输出（非独占、非零损失）",
                )
            } else {
                AppLog.i("Usb", "独占看门狗：会话正常（elapsedMs=$elapsed）")
            }
        }, 3_000L)
        }
    }

        fun setNoisySuppression(suppress: Boolean): Unit {
        with(service) {
        mainHandler.post { (player as? ExoPlayer)?.setHandleAudioBecomingNoisy(!suppress) }
        }
    }

        fun handleUsbExclusiveOpened(): Unit {
        with(service) {
        // 此回调来自 AudioSink.configure()，在 ExoPlayer 播放线程执行，
        // 所有 Player 方法必须切回主线程，否则会抛 "wrong thread" 致命错误。
        mainHandler.post {
            usbExclusiveActive = true
            // [v10·健康度] 记录本次会话建立时刻，配合 lost 时间窗判断"会话存活多久就死了"
            exclusiveSessionOpenedAtMs = SystemClock.elapsedRealtime()
            // 独占建立时系统会发一条误报的 NOISY（因为USB 输出"消失"了），必须抑制。
            // claim 之前 refreshUsbRoute 已经设过一次，这里再确认一次。
            (player as? ExoPlayer)?.setHandleAudioBecomingNoisy(false)
            AppLog.i("Usb", "uac active, suppressing audio-becoming-noisy")
        }
        }
    }

        fun handleUsbExclusiveLost(): Unit {
        with(service) {
        // 同样来自播放线程（AudioSink.handleBuffer），必须切回主线程再操作 Player。
        mainHandler.post {
            if (!usbExclusiveActive) return@post
            usbExclusiveActive = false
            usbRouteLogged = false
            AppLog.w("Usb", "uac session lost")
            val dac = (getSystemService(Context.USB_SERVICE) as? UsbManager)
                ?.let { UsbDac.findDac(it) }
            if (dac == null) {
                // 真拔线：恢复"音频断开自动暂停"并暂停，绝不偷偷切回扬声器续播
                setNoisySuppression(true)
                if (player?.isPlaying == true) {
                    PlaybackIntentAudit.trace("UAC 会话丢失后设备已拔线") { player?.pause() }
                    runCatching {
                        Toast.makeText(this, R.string.usb_device_lost, Toast.LENGTH_SHORT).show()
                    }
                }
                AppLog.w("Usb", "dac gone after uac loss: paused")
            } else {
                // 设备还在、只是会话挂了。
                // [v10·换思路·会话健康度熔断] 旧实现无条件 rebuild("uac retry")：坏通道会
                // 1~2 秒丢一次、4 秒节流吞掉救命重建 → 无限缓冲 → native 崩溃。这里改为先
                // 统计滑动窗口内的丢失次数：偶发 1 次仍重建（保留正常设备/切歌的自愈能力）；
                // 短时间内反复丢失即判定通道不可靠，透明降级到共享输出，彻底止损。
                val now = SystemClock.elapsedRealtime()
                exclusiveLostAtMs.addLast(now)
                while (exclusiveLostAtMs.isNotEmpty() && now - exclusiveLostAtMs.first() > ExclusiveLostWindowMs) {
                    exclusiveLostAtMs.removeFirst()
                }
                val lostCount = exclusiveLostAtMs.size
                val survivedMs =
                    if (exclusiveSessionOpenedAtMs > 0L) now - exclusiveSessionOpenedAtMs else -1L
                AppLog.state(
                    "State", "UAC 会话健康度", "PlaybackService.handleUsbExclusiveLost",
                    mapOf(
                        "lostInWindow" to lostCount,
                        "windowMs" to ExclusiveLostWindowMs,
                        "sessionSurvivedMs" to survivedMs,
                        "willDegrade" to (lostCount >= ExclusiveLostThreshold),
                    ),
                )
                if (lostCount >= ExclusiveLostThreshold) {
                    degradeExclusiveToShared("UAC 会话 $ExclusiveLostWindowMs/60s 内丢失 $lostCount 次，判定通道不可靠")
                } else {
                    AppLog.i("Usb", "dac still present, retry exclusive output (lost $lostCount/$ExclusiveLostThreshold)")
                    // 首次丢失（lostCount==1）用 "uac retry first" 绕过 4 秒节流：
                    // 旧实现首次救命重建常被上一次 stuck recover 的节流窗口吞掉，会话再也回不来
                    // → 无限缓冲。只有第 2 次起才走节流的 "uac retry"，配合熔断止损。
                    val rebuildReason = if (lostCount == 1) "uac retry first" else "uac retry"
                    rebuildOutput(rebuildReason, delayMs = ExclusiveRebindDelayMs)
                }
            }
        }
        }
    }

        fun degradeExclusiveToShared(reason: String): Unit {
        with(service) {
        if (exclusiveDegraded) return
        exclusiveDegraded = true
        // [v11] 熔断持久化：判定通道不可靠即落盘，进程重启后 direct 读取，绝不自动重试坏通道。
        UsbExclusiveGuard.disableAfterNativeCrash(applicationContext)
        usbGuardCleanupDone = false
        AppLog.w("Usb", "独占通道熔断降级：$reason；切回共享 USB 输出（DSP 音效保留）")
        AppLog.state(
            "State", "独占熔断降级", "PlaybackService.degradeExclusiveToShared",
            mapOf("reason" to reason, "dspKept" to true),
        )
        // 归还 DAC（带复位，恢复系统对声卡的认领）+ 清路由偏好 + 恢复 NOISY 处理
        UsbDac.closeQuietly(reset = true)
        usbExclusiveActive = false
        usbRouteLogged = false
        usbPermissionRequested = false
        setNoisySuppression(true)
        AudioOutputRouter.setPreferredDevice(null)
        exclusiveLostAtMs.clear()
        exclusiveSessionOpenedAtMs = 0L
        // 重建为共享输出；reason 用非节流名，确保这次一定能执行（熔断降级必须落地）
        rebuildOutput("exclusive degraded", delayMs = ExclusiveRebindDelayMs)
        runCatching {
            Toast.makeText(this, R.string.usb_exclusive_degraded, Toast.LENGTH_LONG).show()
        }
        }
    }

        fun maybeAutoResumeOnPlug(source: String): Unit {
        with(service) {
        // 1.3.3：1.3.2 日志里出现过「明明关了『插入设备自动续播』，插 USB 开独占后
        // 还是莫名自动播放」。这里无论开关是否打开都留一帧，明确记录当时的开关值和
        // 播放器状态，避免事后靠用户回忆到底开没开。
        logState(
            op = "插入音频设备",
            source = "maybeAutoResumeOnPlug($source)",
            extra = mapOf(
                "plugSource" to source,
                "autoResumeEnabled" to plugAutoResumePref,
            ),
        )
        if (!plugAutoResumePref) return
        val playbackPlayer = player ?: return
        if (playbackPlayer.currentMediaItem == null) return
        if (playbackPlayer.isPlaying || playbackPlayer.playWhenReady) return
        playbackPlayer.play()
        AppLog.i("Player", "auto resume on audio device plugged ($source)")
        logState(
            op = "自动续播已触发",
            source = "maybeAutoResumeOnPlug($source)",
            extra = mapOf("plugSource" to source),
        )
        }
    }

        fun rebuildOutput(reason: String, delayMs: Long = 0L): Unit {
        with(service) {
        // 1.4.3：自动重试类重建（卡死自愈 / UAC 掉线重试）加节流。后台/独占卡顿时
        // 每次 1003 都会 rebuild → stop/prepare → DataSource.open() 重新读源，
        // 转码曲目被打回 0% 重新转（日志「0%→99%→0%」反复重启），越重建越卡。
        // 用户主动开关独占 / 授权回调不受此限制（reason 不同，不拦）。
        if (reason == "stuck recover" || reason == "uac retry") {
            val now = SystemClock.elapsedRealtime()
            // 1.4.4 清单 5：前后台**切换窗口内**（3 秒）冻结自动重建。切前后台瞬间系统
            // 回收 / 重建 Activity，此时自动重试类 rebuild 会叠加 stop/prepare 把转码打回 0%，
            // 正是 B/C「开独占切后台卡」的放大器。收紧：窗口内直接跳过，不排队、不延后。
            // 用切换时间戳而非「整个后台期间」——窗口外后台稳定播放时掉线自救仍必须可用，
            // 冻结整个后台会误伤断线恢复（这是与护栏台账门禁一致的收紧判断，不是放宽）。
            val sinceFgChange = now - MusicApplication.lastForegroundChangeAtMs
            if (MusicApplication.lastForegroundChangeAtMs > 0L && sinceFgChange < 3_000L) {
                AppLog.w(
                    "Usb",
                    "自动重建冻结：距前后台切换 ${sinceFgChange}ms < 3000ms，跳过 $reason" +
                        "（避免切换瞬间反复 prepare 打断转码/独占；3 秒后掉线自救恢复可用）",
                )
                return
            }
            if (now - lastAutoRebuildAtMs < 4_000L) {
                AppLog.w(
                    "Usb",
                    "自动重建节流：距上次 ${now - lastAutoRebuildAtMs}ms < 4000ms，跳过 $reason，" +
                        "避免反复 prepare 打断转码/独占",
                )
                return
            }
            lastAutoRebuildAtMs = now
        }
        val playbackPlayer = player ?: return
        val index = playbackPlayer.currentMediaItemIndex.takeIf { it >= 0 } ?: 0
        val currentMid = runCatching { playbackPlayer.currentMediaItem?.mediaId }.getOrNull()
        val rawPosition = playbackPlayer.currentPosition
        // [1.4.45·后台擅切进度根治] stuck 时 currentPosition 会退化成 TIME_UNSET 或 0，
        // 旧代码据 0 直接 seekTo(index,0) → 从头播（日志 12 次 stuck recover 6 次 pos=0）。
        // 现在：无效位置用「本曲心跳记录到的最后有效进度」保底后仍照常 seekTo——
        // 必须 seekTo 才能恢复曲目索引（stop()+prepare() 后不 seek 会退回第 0 首，更糟），
        // 关键是传入的 position 取保底值而非被误判的 0。只有连保底都没有（刚开播就 stuck）
        // 才是真的 0，那一刻本来就在开头，seekTo(index,0) 无害。
        val fallbackPos = if (currentMid == lastGoodPosMediaId) lastGoodPosMs else 0L
        val position = if (rawPosition > 0L) rawPosition else fallbackPos
        if (reason == "stuck recover" && rawPosition <= 0L && fallbackPos > 0L) {
            AppLog.w(
                "Usb",
                "stuck recover 位置保底：currentPosition=$rawPosition 无效，" +
                    "改用最后有效进度 fallback=$fallbackPos 恢复，避免从头播",
            )
        }
        // [1.4.5·清单 2·G-16] 重建「前」捕获真实播放意图，后续全程只用这一个值，
        // 不再在 stop()/prepare() 之后重新读 playWhenReady（1.4.4 就是在这里读到 false，
        // 日志 "output rebuilt (permission granted) playing=false 已把 App 播放意图(false)
        // 写入 sink"，成为 C 满 ring 死循环的起点）。
        val wasPlaying = playbackPlayer.playWhenReady
        val gen = ++rebuildGeneration
        serviceScope.launch(Dispatchers.Main.immediate) {
            outputRebuilding = true
            try {
            // 立即 stop：旧 UAC 会话已死或待释放，先掐断渲染，
            // 避免延迟窗口内 handleBuffer 持续打在失效 sink 上（"关独占后播放键失灵"的诱因）
            runCatching { playbackPlayer.stop() }
            if (delayMs > 0) delay(delayMs)
            // single-flight：期间若发起了更新的重建请求，本次直接作废，防止两次 stop/prepare 重叠
            if (gen != rebuildGeneration) return@launch
            runCatching {
                playbackPlayer.prepare()
                // [1.4.45] 照常 seekTo 恢复曲目索引（不 seek 会退回第 0 首）；
                // position 已在上方用心跳保底值替换了被误判的 0，不再从头播。
                if (index > 0 || position > 0) playbackPlayer.seekTo(index, position)
                playbackPlayer.playWhenReady = wasPlaying
                if (wasPlaying) playbackPlayer.play()
            }.onFailure { error ->
                AppLog.e("Usb", "rebuild output ($reason) failed", error)
            }
            // [1.4.4 C 独占缓冲极久正解·不拆护栏] 重建换了 AudioSink：
            // playWhenReady 若重建前后都为 true，不会触发 onEvents 播放态变化事件，
            // ExoPlayer 也可能不再回调 AudioSink.play()——这是 1.4.2「重建后 worker
            // 永不启动、ring 灌满、一直缓冲」的根因。
            // 这里只把 App 真实播放意图记进 sink 的真值 appWantsPlayback（不直接 start）；
            // 新会话 configure() 完成后会由 sink 的 reconcileWorker() 按该真值确定性对齐，
            // 不赌 ExoPlayer 回调时序、不 post 猜测帧。收紧：传的是真实 playWhenReady，
            // 暂停重建记 false 绝不会误出声（幽灵播放）。
            // 这条路径用 configure-rebuild 的 START 日志即可在实机证明被触发（台账门禁 6）。
            // [1.4.5·清单 2·G-16] 用重建前捕获的 wasPlaying，不读重建中间态的
            // playWhenReady（那会是 false 假意图）。这是收紧：暂停重建仍写 false，
            // 绝不凭空出声（防幽灵播放）；播放重建写 true，worker 确定性启动（防缓冲极久）。
            UsbExclusiveSinkRef.current?.setPlayerPlaying(wasPlaying)
            AppLog.i(
                "Usb",
                "output rebuilt ($reason) idx=$index pos=$position playing=$wasPlaying" +
                    " 已把重建前捕获的 App 播放意图($wasPlaying)写入 sink，待 configure 后 reconcile 对齐",
            )
            } finally {
                // single-flight：只有最后一次重建才关窗，避免先结束的重叠请求
                // 提前把标志置 false 让 onEvents 的假意图漏进来。
                if (gen == rebuildGeneration) {
                    outputRebuilding = false
                    // [护栏 G-25·1.4.6 落地] 真值防污染：重建窗口关闭必须补一次真值对齐
                    // [1.4.6·G-20/G-21 根治·死锁真凶] 窗口内 onEvents 的播放态翻转被跳过
                    // （防假意图污染 sink），但窗口关闭后 1.4.5 没补对齐：重建前捕获的
                    // false 若是中间态，真值就永久卡住 -> C frames=0 2m42s / B 丢 2165 帧。
                    // 这里按「窗口关闭时的当前真实 playWhenReady」补一次真值对齐，把窗口内
                    // 被吞掉的翻转补回来。收紧：传的仍是真实值，暂停重建写 false 绝不出声，
                    // 不 post 猜测帧、不赌 ExoPlayer 回调时序。
                    val nowPlaying = playbackPlayer.playWhenReady
                    UsbExclusiveSinkRef.current?.setPlayerPlaying(nowPlaying)
                    AppLog.i(
                        "Usb",
                        "1.4.6(G-20) 重建窗口关闭(gen=$gen)：按当前 playWhenReady=$nowPlaying 补一次真值对齐，恢复 onEvents 同步",
                    )
                }
            }
        }
        }
    }
}
