@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.smartisan.music.playback

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 真实送给播放设备的输出流参数。
 *
 * 数据来自 AudioTrack 初始化回调（AudioSink.Listener#onAudioTrackInitialized），
 * 反映的是系统最终写入硬件的采样率 / 声道 / PCM 编码，而不是歌曲文件自身的参数。
 */
data class AudioOutputSpec(
    /** 实际输出采样率（Hz）。系统做重采样时，这里是重采样后的值。 */
    val sampleRateHz: Int,
    /** 实际输出声道数。 */
    val channelCount: Int,
    /** 输出位深描述，如 "16bit"、"32bit 浮点"。 */
    val bitDepthLabel: String,
    /** AudioFormat 编码常量（原始值，供高级界面展示）。 */
    val encoding: Int,
    /** 是否为硬件直通（offload）模式。 */
    val offload: Boolean,
    /** 输出缓冲区字节数。 */
    val bufferSizeBytes: Int,
) {
    val isCompressedPassthrough: Boolean
        get() = offload || encoding == AudioFormat.ENCODING_AC3 || encoding == AudioFormat.ENCODING_E_AC3
}

/**
 * 全局输出参数监视器。播放服务侧写入，界面侧（音频输出面板）读取。
 */
object AudioOutputMonitor {

    private val _spec = MutableStateFlow<AudioOutputSpec?>(null)

    /** 最近一次建立的输出流参数；尚未播放或无法探测时为 null。 */
    val spec: StateFlow<AudioOutputSpec?> = _spec.asStateFlow()

    /**
     * [1.4.40] 播放开始时打印系统音频环境快照所需的 Context。
     * 由 PlaybackService.onCreate 调一次 attach，避免在这里持有 Activity。
     */
    private var appContext: Context? = null
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    fun onAudioTrackInitialized(config: AudioSink.AudioTrackConfig) {
        val spec = AudioOutputSpec(
            sampleRateHz = config.sampleRate,
            channelCount = channelCountOf(config.channelConfig),
            bitDepthLabel = bitDepthLabelOf(config.encoding),
            encoding = config.encoding,
            offload = config.offload,
            bufferSizeBytes = config.bufferSize,
        )
        _spec.value = spec
        AppLog.i(
            "AudioOut",
            "output: ${spec.sampleRateHz}Hz ${spec.channelCount}ch ${spec.bitDepthLabel}" +
                " bytes=${spec.bufferSizeBytes} offload=${spec.offload}",
        )
        // [1.4.40·m4a 无声日志完善] 用户反馈"播放 m4a 没声音"，日志里此前只有输出规格、
        // 没有播放瞬间的系统音量/静音态/路由，导致无法判定是 App 解码还是系统静音。
        // 这里在每次 AudioTrack 建立（每首歌开播）打一帧完整环境快照，供下次复测定位。
        logAudioEnvironment()
    }

    /**
     * [1.4.40] 打印播放瞬间的系统音频环境：媒体音量、静音模式、是否在出声、输出路由设备。
     * 全部 runCatching 包裹，任何一项取不到都不影响播放。
     */
    private fun logAudioEnvironment() {
        val ctx = appContext ?: return
        val am = runCatching {
            ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull() ?: return
        runCatching {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
            @Suppress("DEPRECATION")
            val muted = runCatching { am.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false)
            val ringer = runCatching { am.ringerMode }.getOrDefault(-1)
            val musicActive = runCatching { am.isMusicActive }.getOrDefault(false)
            // 输出路由：列出当前连接的输出设备类型（外放/耳机/蓝牙/UAC），
            // 用于判定 m4a 无声是否因为路由到了非预期设备。每个设备打印 type + 是否已连接。
            val outputDevices = runCatching {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .map { it.type.toString() }
                    .take(8)
            }.getOrDefault(emptyList())
            AppLog.i(
                "AudioOut",
                "ENV ringer=$ringer streamMusic=$cur/$max streamMute=$muted" +
                    " musicActive=$musicActive outputs=$outputDevices" +
                    " appVolume=${"%.3f".format(UsbVolume.playerVolume)}" +
                    " softGain=${"%.3f".format(UsbVolume.softwareGain())}",
            )
        }
    }

    fun clear() {
        _spec.value = null
    }

    /** 声道掩码 → 声道数。优先使用标准布局，未知掩码按置位数量统计。 */
    fun channelCountOf(channelConfig: Int): Int = when (channelConfig) {
        AudioFormat.CHANNEL_OUT_MONO -> 1
        AudioFormat.CHANNEL_OUT_STEREO -> 2
        AudioFormat.CHANNEL_OUT_QUAD -> 4
        AudioFormat.CHANNEL_OUT_5POINT1, AudioFormat.CHANNEL_OUT_5POINT1POINT2 -> 6
        AudioFormat.CHANNEL_OUT_7POINT1_SURROUND, AudioFormat.CHANNEL_OUT_7POINT1POINT4 -> 8
        else -> Integer.bitCount(channelConfig).coerceAtLeast(1)
    }

    /** PCM 编码 → 位深描述。 */
    fun bitDepthLabelOf(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_8BIT -> "8bit"
        AudioFormat.ENCODING_PCM_16BIT -> "16bit"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24bit"
        AudioFormat.ENCODING_PCM_32BIT -> "32bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "32bit 浮点"
        else -> "压缩直通"
    }
}
