@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.smartisan.music.playback

import android.content.Context
import com.smartisan.music.diagnostics.AppLog

/**
 * [1.4.46·智能缓冲] USB 独占环形缓冲档位。
 *
 * 日志实证（melodify-logs-20261203-230331）：切后台/切 App 会让 worker 线程被 OEM 冻结，
 * URB 完成间隔塌到 iv=0.03~0.18，ring 虽满 DAC 仍断粮（under 143→367）→ 卡顿；
 * 恢复期的坏窗口又会把 spp 拉 ±26% → 变音。缓冲本身是"延迟 ↔ 抗抖"的权衡：
 *  - 小缓冲：操控/拖动响应快，但后台节流时更容易欠载；
 *  - 大缓冲：负载下不易断流，但可闻延迟略增。
 *
 * 四档：低延迟 800ms / 均衡 2000ms（历史默认）/ 抗抖 4000ms / 智能自适应。
 * 智能自适应：前台用低延迟（响应优先），后台用抗抖（断流优先）——由 [resolveBufferMs]
 * 按当前前后台状态选，切前后台时上层重建会话即生效，不重命名历史默认值。
 *
 * 纯 SharedPreferences 存储，与 [UsbExclusivePerformance] 同风格，不引入新依赖。
 */
internal object UsbBufferProfile {
    private const val PREF = "usb_buffer_profile"
    private const val KEY_MODE = "mode"

    const val MODE_LOW_LATENCY = 0
    const val MODE_BALANCED = 1
    const val MODE_STABILITY = 2
    const val MODE_SMART = 3

    const val MS_LOW_LATENCY = 800
    const val MS_BALANCED = 2000
    const val MS_STABILITY = 4000

    fun mode(context: Context): Int =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getInt(KEY_MODE, MODE_BALANCED)

    fun setMode(context: Context, mode: Int) {
        val safe = mode.coerceIn(MODE_LOW_LATENCY, MODE_SMART)
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putInt(KEY_MODE, safe).apply()
        AppLog.i("UsbBuf", "1.4.46 缓冲档位 -> $safe（0低延迟/1均衡/2抗抖/3智能）")
    }

    /**
     * 解析本次 open 实际使用的缓冲毫秒。
     * [foreground] = 建会话瞬间 App 是否在前台；仅智能档用它做自适应。
     */
    fun resolveBufferMs(context: Context, foreground: Boolean): Int {
        val ms = when (mode(context)) {
            MODE_LOW_LATENCY -> MS_LOW_LATENCY
            MODE_STABILITY -> MS_STABILITY
            MODE_SMART -> if (foreground) MS_LOW_LATENCY else MS_STABILITY
            else -> MS_BALANCED
        }
        AppLog.i("UsbBuf", "1.4.46 缓冲档位解析 mode=${mode(context)} fg=$foreground -> ${ms}ms")
        return ms
    }
}
