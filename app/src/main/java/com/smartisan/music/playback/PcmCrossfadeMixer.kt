@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.smartisan.music.playback

import android.content.Context
import android.net.Uri
import com.smartisan.music.diagnostics.AppLog
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

/**
 * [1.4.41] ffmpeg 字节流真交叉淡化混音器（不依赖 BASS native）。
 *
 * 为什么需要：真混音 [BassCrossfadeMixer] 深度依赖 BASS handle/channel/mixer，只能挂在
 * [BassPcmDataSource] 上；但用户实际播放的冷格式/高解析曲目被 isBassUnsafe 挡出 BASS、
 * 走 [StreamingPcmDataSource]（ffmpeg 字节流），于是真混音永远不激活，只剩 envelope 包络
 * ——这正是"智能过渡听不到衔接、第2首从头播"的根因。
 *
 * 本类把 BASS 的等功率双曲淡化搬到 s16le 字节流：当前曲尾段(A)与预取的下一曲头段(B)
 * 各读一帧，按 A=cos(t·π/2)、B=sin(t·π/2) 缩放后相加（等功率，音量恒定），输出混合 PCM。
 * 与 BASS 版同一套契约：混音流读完 DataSource 返回 END_OF_INPUT，下一曲 DataSource 通过
 * [BassCrossfadeQueue] 的 skip 跳过已混过的 intro，避免第2首"从头播/重复开头"。
 *
 * 硬边界（如实保留）：倒放/变速时调用方不启用本混音器（字节流无法做变速叠加），回退 envelope。
 */
internal class PcmCrossfadeMixer(
    private val context: Context,
    private val nextUri: Uri,
    private val fadeSeconds: Float,
) {
    companion object {
        private const val SAMPLE_RATE = 44100
        private const val CHANNELS = 2
        private const val BYTES_PER_FRAME = SAMPLE_RATE * CHANNELS * 2 // s16le stereo
    }

    private var nextProcess: Process? = null
    private var nextInput: InputStream? = null
    private var nextPfd: android.os.ParcelFileDescriptor? = null
    private var fadeBytesTotal: Long = 0L
    private var fadeBytesRead: Long = 0L
    private var finished = false

    /** 下一曲已提前播出的字节数（回跳 seek 用，避免重复开头）。 */
    val consumedBytes: Long get() = fadeBytesRead

    /** 启动下一曲的 ffmpeg 流式管道。返回是否成功。 */
    fun start(): Boolean {
        val bin = File(context.applicationInfo.nativeLibraryDir, "libffmpegbin.so")
        if (!bin.exists() || !bin.canExecute()) return false
        val path = resolvePath(nextUri) ?: return false
        val cmd = arrayOf(
            bin.absolutePath,
            "-hide_banner", "-loglevel", "error",
            "-i", path,
            "-map", "0:a:0",
            "-c:a", "pcm_s16le", "-ar", SAMPLE_RATE.toString(), "-ac", CHANNELS.toString(),
            "-f", "s16le", "pipe:1",
        )
        val proc = runCatching { ProcessBuilder(*cmd).start() }.getOrElse { return false }
        nextProcess = proc
        Thread({ runCatching { proc.errorStream.use { it.readBytes() } } }, "pcm-xfade-stderr")
            .apply { isDaemon = true }.start()
        val ins = BufferedInputStream(proc.inputStream, 64 * 1024)
        // 跳过 s16le 无头，但要丢弃前 0 帧不需要；直接从 0 读
        nextInput = ins
        fadeBytesTotal = (fadeSeconds * BYTES_PER_FRAME).toLong().coerceAtLeast(BYTES_PER_FRAME.toLong())
        AppLog.i(
            "PcmXfade",
            "真混音已启动 next=${nextUri.toString().takeLast(40)} fade=${fadeSeconds}s fadeBytes=$fadeBytesTotal",
        )
        return true
    }

    /**
     * 读混合 PCM 到 [out]。@param currentTail 当前曲尾部InputStream（已定位到窗口起点）。
     * 返回写入字节数，0 或负表示混音结束。
     */
    fun read(out: ByteArray, offset: Int, length: Int, currentTail: InputStream): Int {
        if (finished || fadeBytesRead >= fadeBytesTotal) return -1
        val want = minOf(length, (fadeBytesTotal - fadeBytesRead).toInt()).coerceAtLeast(2)
        val aBuf = ByteArray(want)
        val bBuf = ByteArray(want)
        val aN = readFully(currentTail, aBuf, want)
        val bN = readFully(nextInput ?: return -1, bBuf, want)
        val frames = minOf(aN, bN) / 2 // 每采样 2 字节
        if (frames <= 0) return -1
        // 等功率包络：A cos、B sin，位置按已读进度归一
        for (i in 0 until frames) {
            val t = ((fadeBytesRead + i * 2L).toFloat() / fadeBytesTotal.toFloat()).coerceIn(0f, 1f)
            val ga = cos(t * Math.PI.toFloat() / 2f)
            val gb = sin(t * Math.PI.toFloat() / 2f)
            val ai = (aBuf[i * 2].toInt() and 0xFF) or (aBuf[i * 2 + 1].toInt() shl 8)
            val bi = (bBuf[i * 2].toInt() and 0xFF) or (bBuf[i * 2 + 1].toInt() shl 8)
            val aSigned = if (ai and 0x8000 != 0) ai - 0x10000 else ai
            val bSigned = if (bi and 0x8000 != 0) bi - 0x10000 else bi
            var mixed = (aSigned * ga + bSigned * gb).roundToInt().coerceIn(-32768, 32767)
            if (mixed and 0x8000 != 0) mixed = mixed and 0xFFFF
            out[offset + i * 2] = (mixed and 0xFF).toByte()
            out[offset + i * 2 + 1] = ((mixed shr 8) and 0xFF).toByte()
        }
        val written = frames * 2
        fadeBytesRead += written
        return written
    }

    private fun readFully(src: InputStream, dst: ByteArray, want: Int): Int {
        var total = 0
        while (total < want) {
            val n = runCatching { src.read(dst, total, want - total) }.getOrElse { break }
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun resolvePath(uri: Uri): String? {
        runCatching {
            val path = context.contentResolver
                .query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DATA), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            if (!path.isNullOrBlank()) {
                val f = File(path)
                if (f.exists() && f.canRead() && f.length() > 0L) return path
            }
        }
        return runCatching {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching null
            nextPfd = pfd
            "/proc/self/fd/${pfd.fd}"
        }.getOrNull()
    }

    fun finish() {
        finished = true
        AppLog.i("PcmXfade", "真混音结束 consumedBytes=$fadeBytesRead")
        runCatching { nextInput?.close() }
        runCatching { nextPfd?.close() }
        nextProcess?.let { proc ->
            Thread({ runCatching { proc.destroyForcibly() } }, "pcm-xfade-reap")
                .apply { isDaemon = true }.start()
        }
        nextProcess = null
        nextInput = null
        nextPfd = null
    }
}
