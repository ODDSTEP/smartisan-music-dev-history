@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.smartisan.music.playback

import android.Manifest
import android.app.PendingIntent
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.core.content.ContextCompat
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.smartisan.music.MainActivity
import com.smartisan.music.MusicApplication
import com.smartisan.music.R
import com.smartisan.music.data.favorite.FavoriteSongsRepository
import com.smartisan.music.data.library.LibraryExclusions
import com.smartisan.music.data.library.LibraryExclusionsStore
import com.smartisan.music.data.memory.ListeningMemoryStore
import com.smartisan.music.data.memory.TrackMemory
import com.smartisan.music.data.playback.PlaybackStatsRepository
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.hardware.usb.UsbManager
import com.smartisan.music.data.settings.FileScanSettings
import com.smartisan.music.data.settings.FileScanSettingsStore
import com.smartisan.music.data.settings.isHiddenByFileScan
import com.smartisan.music.data.settings.PlaybackSettings
import com.smartisan.music.data.settings.PlaybackSettingsStore
import com.smartisan.music.data.settings.UiSettingsStore
import com.smartisan.music.data.settings.EngineModeStore
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.diagnostics.DecodeDiagnostics
import com.smartisan.music.diagnostics.PlaybackDiagnostics
import com.smartisan.music.platform.media.AudioFormatProbe
import com.smartisan.music.platform.media.FormatCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

internal class PlaybackStartFadePlayer(
    private val playbackPlayer: Player,
    private val fadeController: PlaybackStartFadeController,
    private val crossfadeController: SmartCrossfadeController,
) : ForwardingPlayer(playbackPlayer) {

    override fun play() {
        fadeController.protectResumeIfNeeded(playbackPlayer)
        super.play()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) {
            fadeController.protectResumeIfNeeded(playbackPlayer)
        }
        super.setPlayWhenReady(playWhenReady)
    }

    /**
     * [1.4.19·S07] 用户主动「下一曲」：智能过渡开启时淡出当前曲 → 切歌 → 淡入下一曲。
     * 关闭时 [SmartCrossfadeController.crossfadeOnUserSkip] 直接透传，行为与旧版一致。
     * 这里调用 delegate 的 seekToNext 与 super 等价（ForwardingPlayer 本就转发给 delegate）。
     */
    override fun seekToNext() {
        crossfadeController.crossfadeOnUserSkip(playbackPlayer) { playbackPlayer.seekToNext() }
    }

    /** [1.4.19·S07] 淡出途中用户拖进度：撤销淡出恢复音量，不改变 seek 本身。 */
    override fun seekTo(positionMs: Long) {
        crossfadeController.cancel(playbackPlayer)
        super.seekTo(positionMs)
    }

    /**
     * 1.2.6 起：独占音量走系统音量（LOCAL 设备类型）。
     * 音量键由系统接管，弹的是手机自带的音量条；软件音量（PCM 增益）跟随系统媒体音量。
     * 自定义音量弹窗与硬件音量调节已移除，故不再把会话报成 REMOTE，也不再接管音量键。
     */
}

internal class PlaybackStartFadeController(
    private val scope: CoroutineScope,
) {
    private var fadeJob: Job? = null
    private var fadeArmTimeoutJob: Job? = null
    private var fadeArmed = false
    private var lastPausedAtMs: Long = 0L
    private var lastPausedMediaId: String? = null
    private var hasPlayed = false
    /** [1.4.20·P0] 播放/暂停淡入淡出开关；关闭时不压低音量、直接播放。默认开。 */
    @Volatile private var fadeEnabled: Boolean = true

    fun setEnabled(enabled: Boolean, playbackPlayer: Player?) {
        if (fadeEnabled == enabled) return
        fadeEnabled = enabled
        if (!enabled) cancel(playbackPlayer, resetVolumeToFull = true)
    }

    fun onPlayWhenReadyChanged(playbackPlayer: Player, playWhenReady: Boolean) {
        if (playWhenReady) {
            protectResumeIfNeeded(playbackPlayer)
            return
        }
        cancel(playbackPlayer, resetVolumeToFull = true)
        val currentMediaItem = playbackPlayer.currentMediaItem
        if (hasPlayed && currentMediaItem != null) {
            lastPausedAtMs = SystemClock.elapsedRealtime()
            lastPausedMediaId = currentMediaItem.mediaId
        }
    }

    fun onIsPlayingChanged(playbackPlayer: Player, isPlaying: Boolean) {
        if (isPlaying) {
            hasPlayed = true
            startFadeIfArmed(playbackPlayer)
        }
    }

    fun protectResumeIfNeeded(playbackPlayer: Player) {
        // [1.4.20·P0] 开关关闭：不施加任何淡入，直接播放。
        if (!fadeEnabled) return
        if (fadeJob != null || fadeArmed || !shouldProtectResume(playbackPlayer)) {
            return
        }
        lastPausedAtMs = 0L
        lastPausedMediaId = null
        armFade(playbackPlayer, startImmediatelyIfPlaying = true)
    }

    fun protectNextPlayback(playbackPlayer: Player) {
        lastPausedAtMs = 0L
        lastPausedMediaId = null
        hasPlayed = false
        if (!fadeEnabled) return
        armFade(playbackPlayer, startImmediatelyIfPlaying = false)
    }

    fun release(playbackPlayer: Player?) {
        cancel(playbackPlayer, resetVolumeToFull = true)
    }

    private fun shouldProtectResume(playbackPlayer: Player): Boolean {
        val currentMediaItem = playbackPlayer.currentMediaItem ?: return false
        if (lastPausedAtMs <= 0L) {
            return false
        }
        val pausedMediaId = lastPausedMediaId
        if (!pausedMediaId.isNullOrBlank() && currentMediaItem.mediaId != pausedMediaId) {
            return false
        }
        return SystemClock.elapsedRealtime() - lastPausedAtMs >= ResumeFadeThresholdMs
    }

    private fun armFade(
        playbackPlayer: Player,
        startImmediatelyIfPlaying: Boolean,
    ) {
        cancel(playbackPlayer = null, resetVolumeToFull = false)
        fadeArmed = true
        playbackPlayer.volume = 0f
        fadeArmTimeoutJob = scope.launch {
            delay(StartFadeArmTimeoutMs)
            if (fadeArmed && fadeJob == null) {
                playbackPlayer.volume = 1f
                fadeArmed = false
                fadeArmTimeoutJob = null
            }
        }
        // [1.4.9·G-48] 修复「暂停拖音量后点播放没反应」：armFade 把音量压到 0，
        // 但渐入要等 onIsPlayingChanged(isPlaying=true) 才启动；若该事件在音量回调
        // 竞态下缺失，音量保持 0 直到 5 秒超时——表现为点播放无声。改为「请求播放时
        // 若已在播就立即启动渐入，并把兜底超时从 5s 缩到 800ms」，不给长静默窗口。
        if (startImmediatelyIfPlaying && playbackPlayer.isPlaying) {
            startFadeIfArmed(playbackPlayer)
        }
    }

    private fun startFadeIfArmed(playbackPlayer: Player) {
        if (!fadeArmed || fadeJob != null) {
            return
        }
        fadeArmTimeoutJob?.cancel()
        fadeArmTimeoutJob = null
        val steps = (ResumeFadeDurationMs / ResumeFadeStepIntervalMs)
            .toInt()
            .coerceIn(ResumeFadeMinSteps, ResumeFadeMaxSteps)
        val stepDelay = (ResumeFadeDurationMs / steps).coerceAtLeast(1L)
        fadeJob = scope.launch {
            repeat(steps) { step ->
                delay(stepDelay)
                playbackPlayer.volume = ((step + 1).toFloat() / steps).coerceAtMost(1f)
            }
            playbackPlayer.volume = 1f
            fadeJob = null
            fadeArmed = false
            lastPausedMediaId = null
        }
    }

    private fun cancel(
        playbackPlayer: Player?,
        resetVolumeToFull: Boolean,
    ) {
        val shouldRestoreVolume = resetVolumeToFull &&
            (fadeArmed || fadeJob?.isActive == true || fadeArmTimeoutJob?.isActive == true)
        fadeJob?.cancel()
        fadeJob = null
        fadeArmTimeoutJob?.cancel()
        fadeArmTimeoutJob = null
        fadeArmed = false
        if (shouldRestoreVolume) {
            playbackPlayer?.volume = 1f
        }
    }

    private companion object {
        private const val ResumeFadeThresholdMs = 800L
        private const val ResumeFadeDurationMs = 120L
        private const val ResumeFadeStepIntervalMs = 20L
        // [1.4.9·G-48] 兜底静默窗口 5s -> 800ms：极端情况下事件缺失也不再长时间无声。
        private const val StartFadeArmTimeoutMs = 800L
        private const val ResumeFadeMinSteps = 8
        private const val ResumeFadeMaxSteps = 60
    }
}
