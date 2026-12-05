package com.smartisan.music.playback

import android.content.Context
import android.hardware.usb.UsbManager
import com.smartisan.music.data.memory.ListeningMemoryStore
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [审计整改·阶段三#15] 引擎切换/独占重建委托类。
 *
 * 从 PlaybackService 拆出「引擎切换」职责：
 * - observeEngineModeChanges：监听引擎模式变化
 * - rebuildPlayerForEngineChange：重建 player 图（保存队列/进度 → 拆旧图 → 建新内核 → 恢复）
 * - restoreExclusiveAfterEngineChange：切引擎后轮询 DAC 重枚举 + 重弹授权框重建独占
 *
 * 机械拆分原则：方法体逐字搬移，通过 `with(service)` 访问宿主字段，行为不变。
 * 真机时序敏感区，契约测试判据随方法体迁移到本文件（V140）。
 */
internal class PlaybackEngineDelegate(private val service: PlaybackService) {

    /** 切引擎后独占重建：轮询 DAC 重枚举 + 权限丢失时重弹授权框（V140 判据锁定） */
    fun restoreExclusiveAfterEngineChange() = with(service) {
        val token = ++engineExclusiveRestoreToken
        var attempts = 0
        val maxAttempts = 14 // 14 * 300ms ≈ 4.2s
        fun poll() {
            mainHandler.postDelayed({
                if (token != engineExclusiveRestoreToken) return@postDelayed
                if (!usbExclusivePref) return@postDelayed
                if (usbExclusiveActive) return@postDelayed // 已被别的路径重建，收工
                attempts++
                val mgr = getSystemService(Context.USB_SERVICE) as? UsbManager
                val dac = mgr?.let { UsbDac.findDac(it) }
                if (dac == null) {
                    if (attempts < maxAttempts) poll()
                    else AppLog.w("Usb", "1.4.43 切引擎独占重建：等 DAC 重枚举 ${attempts}次仍未见设备，放弃")
                    return@postDelayed
                }
                // DAC 回来了：确认权限（没有则重弹授权框让用户点确定）
                val granted = UsbDac.hasPermission(applicationContext)
                if (!granted) {
                    AppLog.i("Usb", "1.4.43 切引擎独占重建：DAC 已回来但权限丢失，重弹 USB 授权框")
                    UsbDac.ensure(applicationContext) { dev ->
                        if (token != engineExclusiveRestoreToken) return@ensure
                        if (dev != null) {
                            AppLog.i("Usb", "1.4.43 USB 授权已重新授予，重建独占")
                            refreshUsbRoute(prefChanged = true)
                        } else {
                            AppLog.w("Usb", "1.4.43 USB 授权被拒/失败，独占保持关闭")
                        }
                    }
                } else {
                    AppLog.i("Usb", "1.4.43 切引擎独占重建：DAC 已回来且权限有效，重建独占")
                    refreshUsbRoute(prefChanged = true)
                }
            }, if (attempts == 0) ExclusiveRebindDelayMs else 300L)
        }
        poll()
    }

        fun observeEngineModeChanges(): Unit {
        with(service) {
        serviceScope.launch {
            var lastMode = com.smartisan.music.data.settings.EngineModeStore.current()
            com.smartisan.music.data.settings.EngineModeStore.mode.collect { mode ->
                if (mode != lastMode) {
                    lastMode = mode
                    withContext(Dispatchers.Main.immediate) {
                        rebuildPlayerForEngineChange(mode)
                    }
                }
            }
        }
        }
    }

        suspend fun rebuildPlayerForEngineChange(mode: com.smartisan.music.data.settings.EngineModeStore.Mode): Unit {
        with(service) {
        if (rebuildingForEngine) return
        rebuildingForEngine = true
        AppLog.i("Player", "1.4.18 开始重建播放内核 -> ${mode.id}")
        try {
            val renderers = engineRenderersFactory ?: return
            val sourceFactory = engineMediaSourceFactory ?: return
            val attrs = engineAudioAttributes ?: return
            // [1.4.43·切引擎1004根治] 绝不能把旧的 LoadControl 实例复用给新 player：
            // ExoPlayer 的 DefaultLoadControl 在 onPrepared 时绑定创建它的 player 的 playback
            // looper，同一个 LoadControl 给两个 looper 不同的 player 用会抛
            // "Players that share the same LoadControl must share the same playback thread"
            // → error 1004 → 弹"播放失败"+暂停（真机 03:18/03:20/03:24 各一次）。
            // 新 player 配全新的 allocator + LoadControl，旧的随 oldPlayer.release() 一起废弃。
            val newAllocator =
                androidx.media3.exoplayer.upstream.DefaultAllocator(
                    true,
                    androidx.media3.common.C.DEFAULT_BUFFER_SEGMENT_SIZE,
                )
            val loadControl = TunableLoadControl(newAllocator)
            val oldPlayer = player ?: return

            // 1) 保存当前队列、索引、进度、播放意图
            val savedIndex = oldPlayer.currentMediaItemIndex
            val savedPosition = oldPlayer.currentPosition
            val savedPlaying = oldPlayer.playWhenReady
            val savedRepeat = oldPlayer.repeatMode
            val savedShuffle = oldPlayer.shuffleModeEnabled
            // [1.4.25·R66] 直接把旧 player 的 MediaItem 列表抓在手里。
            // 原因：旧实现只调 coordinator.restoreIfQueueEmpty()，而它是 scope.launch 异步的，
            // 返回时 newPlayer.mediaItemCount 还是 0 → seekTo/play 全被 if 拦掉，
            // 用户看到的就是"切引擎后歌没了、进度也没了"。MediaItem 是不可变值对象，
            // oldPlayer.release() 之后依然可用，这里同步 setMediaItems 才能真正接上。
            val savedItems = ArrayList<androidx.media3.common.MediaItem>(oldPlayer.mediaItemCount)
            for (i in 0 until oldPlayer.mediaItemCount) {
                savedItems.add(oldPlayer.getMediaItemAt(i))
            }
            runCatching { playbackSessionStateCoordinator?.saveNow() }

            // [1.4.20·问题3] 切引擎前彻底归还 USB 设备：oldPlayer.release() 只走 close(reset=false)，
            // 内核驱动不会重绑 → 带麦声卡的麦克风/其它 App 媒体声一直失效。切引擎是独占会话的
            // 真实终点，必须做一次 USB reset（等效重新插拔），把声卡完整还给系统。
            // 新引擎若仍需独占，会在 configure 时重新 open，不受影响。
            if (UsbDac.isActive) {
                AppLog.i("Usb", "1.4.20 切引擎：归还 USB 设备并复位（恢复麦克风/系统媒体声）")
                UsbDac.closeQuietly(reset = true)
                usbExclusiveActive = false
                usbRouteLogged = false
                setNoisySuppression(true)
                AudioOutputRouter.setPreferredDevice(null)
            }

            // 2) 拆除依赖组件
            playbackMetadataPreloader?.stop()
            playbackMetadataPreloader = null
            // [1.4.28] 必须抓局部引用再置 null：旧写法 launch 后才置 null，
            // 协程真正执行时字段已是 null，未满阈值的时长/次数根本没 flush。
            val trackerToFlush = playbackPlayCountTracker
            playbackPlayCountTracker = null
            if (trackerToFlush != null) {
                // [1.4.29·R127] 必须回主线程：stopAndFlush() 第一行 syncPlaybackClock()
                // 就读 player.currentMediaItem / isPlaying，末尾还要 removeListener。
                // 1.4.28 为修「协程执行时字段已置 null」额外加的 Dispatchers.IO 把这段挪到
                // worker 线程，ExoPlayer 线程校验直接抛 IllegalStateException → 切任意引擎必崩。
                // serviceScope 本身是 Main.immediate；flushCountsSynchronously 里的 Room
                // 事务内部自带 IO executor，不会卡主线程。
                runCatching {
                    serviceScope.launch { trackerToFlush.stopAndFlush() }
                }
            }
            playbackSessionStateCoordinator?.stop()
            playbackSessionStateCoordinator = null
            listeningMemoryStore?.let { oldPlayer.removeListener(memoryListener) }
            oldPlayer.removeListener(audioFxPlayerListener)
            oldPlayer.removeListener(playbackPolicyPlayerListener)
            oldPlayer.removeListener(playbackStartFadePlayerListener)
            oldPlayer.removeListener(durationBackfillListener)
            runCatching { playbackStartFadeController.release(oldPlayer) }
            playbackAudioFxController?.release()
            playbackAudioFxController = null
            oldPlayer.release()

            // 3) 按新引擎重建 player
            val newPlayer = FlavorPlaybackEngine.buildPlayer(
                context = this,
                renderersFactory = renderers,
                mediaSourceFactory = sourceFactory,
                loadControl = loadControl,
                audioAttributes = attrs,
            )
            // 字段指向新内核的 LoadControl（后续 setRelaxedForTranscode 等按新 player 生效）
            playbackLoadControl = loadControl
            player = newPlayer
            newPlayer.repeatMode = savedRepeat
            newPlayer.shuffleModeEnabled = savedShuffle

            // 4) 重新绑定 listener 与音效控制器
            newPlayer.addListener(audioFxPlayerListener)
            newPlayer.addListener(playbackPolicyPlayerListener)
            newPlayer.addListener(playbackStartFadePlayerListener)
            newPlayer.addListener(usbDiagnosticsPlayerListener) // [v19·USB日志补全] 状态机/config快照观测
            newPlayer.addListener(durationBackfillListener)
            newPlayer.addListener(smartCrossfadePlayerListener)
            playbackAudioFxController = PlaybackAudioFxController().also { controller ->
                controller.setAudioSessionId(newPlayer.audioSessionId)
            }
            (newPlayer as? androidx.media3.exoplayer.ExoPlayer)
                ?.addAnalyticsListener(PlaybackDiagnosticsListener { this })

            // 5) 重建依赖组件
            listeningMemoryStore = ListeningMemoryStore(this)
            newPlayer.addListener(memoryListener)
            startMemoryPlayTimeTicker()
            playbackMetadataPreloader = PlaybackMetadataPreloader(
                context = this, player = newPlayer, scope = serviceScope,
            ).also { it.start() }
            playbackPlayCountTracker = PlaybackPlayCountTracker(
                player = newPlayer, repository = playbackStatsRepository, scope = serviceScope,
                onPlayCountChanged = { scheduleStatsLibraryRefresh() },
            ).also { it.start() }
            playbackSessionStateCoordinator = PlaybackSessionStateCoordinator(
                player = newPlayer,
                stateStore = playbackSessionStateStore,
                scope = serviceScope,
                canLoadLibraryItems = { hasAudioPermission() },
                loadLibraryItemsByQueueKeys = { keys -> getAudioItemsByQueueKeys(keys) },
            ).also { it.start() }

            // 6) 会话换到新 player（通知/控制面无感）
            mediaLibrarySession?.setPlayer(
                PlaybackStartFadePlayer(newPlayer, playbackStartFadeController, smartCrossfadeController),
            )
            refreshNotificationButtons()

            // 7) 恢复队列与播放意图
            // [1.4.25·R66] 优先用第 1 步抓下来的 MediaItem 列表做同步恢复：
            // setMediaItems + prepare 都是同步生效的，紧接着 seekTo 才有对象可 seek。
            // 队列真的空（比如启动即切引擎、快照还没加载）时才退回 coordinator 的异步快照恢复。
            var restoredSynchronously = false
            if (savedItems.isNotEmpty()) {
                val idx = savedIndex.coerceIn(0, savedItems.lastIndex)
                val pos = if (idx == savedIndex) savedPosition.coerceAtLeast(0L) else 0L
                runCatching {
                    newPlayer.pause()
                    newPlayer.setMediaItems(savedItems, idx, pos)
                    newPlayer.prepare()
                    restoredSynchronously = true
                }.onFailure {
                    AppLog.w("Player", "1.4.25 切引擎同步恢复队列失败，退回快照恢复: ${it.message}")
                }
            }
            if (!restoredSynchronously && newPlayer.mediaItemCount == 0 && savedIndex >= 0 && savedPosition >= 0) {
                runCatching {
                    playbackSessionStateCoordinator?.restoreIfQueueEmpty()
                    if (newPlayer.mediaItemCount > 0) {
                        val idx = savedIndex.coerceAtMost(newPlayer.mediaItemCount - 1)
                        newPlayer.seekTo(idx, savedPosition)
                    }
                }
            }
            // [1.4.25·R67a] 恢复后是否自动续播由设置项决定，默认"暂停"（保持用户手动点播放）。
            // 只有用户在设置里打开"切引擎后自动续播"，且切之前本来就在放，才继续播。
            val autoPlayAfterRestore =
                com.smartisan.music.data.settings.EngineModeStore.restoreAutoPlay.value
            if (newPlayer.mediaItemCount > 0) {
                if (savedPlaying && autoPlayAfterRestore) {
                    newPlayer.play()
                    AppLog.i("Player", "1.4.25 切引擎恢复后自动续播（设置已开启）")
                } else {
                    AppLog.i(
                        "Player",
                        "1.4.25 切引擎恢复后保持暂停 autoPlay=$autoPlayAfterRestore savedPlaying=$savedPlaying",
                    )
                }
            }
            AppLog.i(
                "Player",
                "1.4.18 播放内核重建完成 engine=${mode.id} items=${newPlayer.mediaItemCount}" +
                    " idx=$savedIndex pos=$savedPosition playing=$savedPlaying" +
                    " syncRestored=$restoredSynchronously autoPlay=$autoPlayAfterRestore",
            )
        } catch (t: Throwable) {
            AppLog.w("Player", "1.4.18 播放内核重建失败，保留现状: ${t.message}")
        } finally {
            rebuildingForEngine = false
            // [1.4.42·切引擎独占掉] 切引擎前主动 reset 归还 USB 设备（2184 行）会把独占关掉，
            // usbExclusiveActive 置 false；新内核 configure 时并未自动重开 UAC（日志实证
            // 切完停在 route=SHARED、开关 exclusivePref 仍 true）。延迟一个重绑窗口后，若用户
            // 仍开着独占开关却没真独占，复用 refreshUsbRoute 的完整恢复逻辑（forceReopen +
            // rebuild 兜底 + watchdog），把独占重建回来。延迟是等 X03 reset 窗口稳定，避开
            // 刚 reset 时的 NO_DEVICE；prefChanged=true 让它走"用户开关"路径强制重算。
            if (usbExclusivePref && !usbExclusiveActive) {
                // [1.4.43] 旧的 600ms 一次性 refreshUsbRoute 在真机上失败：reset 后 DAC 重枚举
                // 窗口更长，600ms 时 deviceList 仍空（dacFound=false → NO_DEVICE → 独占没重建）。
                // 改为轮询等待 DAC 重新出现，必要时重弹 USB 授权框，拿到后再重建独占。
                restoreExclusiveAfterEngineChange()
            }
        }
        }
    }
}
