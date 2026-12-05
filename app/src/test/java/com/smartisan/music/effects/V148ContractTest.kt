package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * [1.4.46·USB 独占后台卡顿/变音根治 + 智能缓冲] 源码级契约测试。
 * 验证决定用户可见行为的关键判据没被回退；不等同真机效果（真机需 DAC + 切后台回传）。
 *
 * 日志实证来源：melodify-logs-20261203-230331.zip / logcat-20261203-230331.txt
 *  - 卡顿：切后台 worker 冻结，iv=0.03~0.18，ring 满 used≈704000/705600 仍 under 143→367
 *  - 变音：calibrate #0 ratio=0.78 spp 5.51→6.97（+26%），#1 ratio=1.27 →5.60
 */
class V148ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()
    private val native = read("cpp/usbdac.cpp")
    private val usbdac = read("java/com/smartisan/music/playback/UsbDac.kt")
    private val profile = read("java/com/smartisan/music/playback/UsbBufferProfile.kt")
    private val settings = read("java/com/smartisan/music/ui/settings/SettingsPages.kt")
    private val strings = read("res/values/strings.xml")

    // ① 变音根治：spp 单步限幅 ±3%，不再允许 ratio^0.92 的 +26% 突变。
    @Test
    fun `spp单步限幅防变音`() {
        assertTrue("须有 ±3% 单步限幅", native.contains("s->spp * 0.97") && native.contains("s->spp * 1.03"))
        assertTrue("旧的大倍率上限必须移除（+50% 是变音来源）", !native.contains("s->spp * 1.5"))
        assertTrue("限幅注释须声明变音根治", native.contains("变音根治"))
    }

    // ② 变音根治：stall 后校准冷却 + 两次校准最小间隔。
    @Test
    fun `stall后校准冷却`() {
        assertTrue("须有 calCooldownUntilUs 字段", native.contains("calCooldownUntilUs"))
        assertTrue("apply_calibration 须检查冷却期", native.contains("nowCal < s->calCooldownUntilUs"))
        assertTrue("trim_to_nominal 也须在冷却期禁改", native.contains("nowUs() < s->calCooldownUntilUs"))
        assertTrue("两处 stall 检测都须设冷却 2.5s", native.contains("500000LL") || native.contains("2500000LL"))
        assertTrue("须有两次校准最小间隔", native.contains("lastCalAtUs") && native.contains("2000000LL"))
    }

    // ③ 后台卡顿根治：worker 线程实时调度 + nice -20。
    @Test
    fun `worker调度提升抗冻结`() {
        assertTrue("须尝试 SCHED_FIFO", native.contains("pthread_setschedparam") && native.contains("SCHED_FIFO"))
        assertTrue("须有 SCHED_RR 兜底", native.contains("SCHED_RR"))
        assertTrue("须降级到 nice -20", native.contains("setpriority(PRIO_PROCESS, 0, -20)"))
        assertTrue("调度提升须声明抗冻结", native.contains("anti-freeze"))
    }

    // ④ 智能缓冲：nativeOpen 加 bufferMs 参数 + clamp。
    @Test
    fun `nativeOpen带缓冲参数`() {
        assertTrue("native JNI 签名须含 bufferMs", native.contains("jint bufferMs"))
        assertTrue("cap 须按 bufferMs 计算（不再写死 2000）", native.contains("bytesPerMs * (double) bufferMs"))
        assertTrue("bufferMs 须有下限钳制", native.contains("if (bufferMs < 400) bufferMs = 400"))
        assertTrue("bufferMs 须有上限钳制", native.contains("if (bufferMs > 6000) bufferMs = 6000"))
        assertTrue("Kotlin nativeOpen 声明须同步加 bufferMs", usbdac.contains("bufferMs: Int"))
    }

    // ⑤ 缓冲档位枚举 + 前后台自适应解析。
    @Test
    fun `缓冲档位与智能解析`() {
        assertEquals(0, com.smartisan.music.playback.UsbBufferProfile.MODE_LOW_LATENCY)
        assertEquals(1, com.smartisan.music.playback.UsbBufferProfile.MODE_BALANCED)
        assertEquals(2, com.smartisan.music.playback.UsbBufferProfile.MODE_STABILITY)
        assertEquals(3, com.smartisan.music.playback.UsbBufferProfile.MODE_SMART)
        assertEquals(800, com.smartisan.music.playback.UsbBufferProfile.MS_LOW_LATENCY)
        assertEquals(2000, com.smartisan.music.playback.UsbBufferProfile.MS_BALANCED)
        assertEquals(4000, com.smartisan.music.playback.UsbBufferProfile.MS_STABILITY)
        assertTrue("智能档须按前后台选择缓冲", profile.contains("if (foreground) MS_LOW_LATENCY else MS_STABILITY"))
        assertTrue("须记录档位解析日志供真机核对", profile.contains("缓冲档位解析"))
    }

    // ⑥ UsbDac.open 在每次建会话时按档位+前后台解析 bufferMs 并传入。
    @Test
    fun `op en时解析缓冲`() {
        assertTrue("open 须调 resolveBufferMs", usbdac.contains("UsbBufferProfile.resolveBufferMs"))
        assertTrue("须用当前前后台状态", usbdac.contains("MusicApplication.isForeground"))
        assertTrue("attemptOpen 须接收 bufferMs", usbdac.contains("bufferMs: Int = UsbBufferProfile.MS_BALANCED"))
        assertTrue("nativeOpen 调用须传 bufferMs", usbdac.contains("fbEp, fbBytes, bufferMs"))
    }

    // ⑦ 设置页入口 + 四档文案齐全。
    @Test
    fun `设置页缓冲入口`() {
        assertTrue("设置页须有缓冲档位行", settings.contains("R.string.usb_buffer_profile"))
        assertTrue("须有缓冲选择弹窗", settings.contains("UsbBufferProfileDialog"))
        assertTrue("四档都须有文案", strings.contains("usb_buffer_profile_low") &&
            strings.contains("usb_buffer_profile_balanced") &&
            strings.contains("usb_buffer_profile_stability") &&
            strings.contains("usb_buffer_profile_smart"))
        assertTrue("须说明建会话时生效", strings.contains("建立 USB 独占会话时"))
    }

    // ⑧ 历史不退化：给缓冲写操作仍保留（增益 ramp 移出 got>0 的 1.4.45 修复不受影响）。
    @Test
    fun `历史增益ramp不退化`() {
        assertTrue("1.4.45 增益 ramp 须仍在锁内每包推进", native.contains("S03_GAIN_STEP"))
        assertTrue("环形缓冲仍在", native.contains("ring_read") && native.contains("s->cap"))
        assertFalse("不得引入全表/全局明文之类无关改动", settings.contains("CLEARTEXT"))
    }
}
