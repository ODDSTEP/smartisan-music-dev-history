package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [1.4.45·数字音量延迟/后台擅切进度/图1图2布局] 源码级契约测试。
 *
 * 只验证「决定用户可见行为的关键判据没被回退」（AGENTS 护栏③——断到最终可见量），
 * 不等同真机效果：USB 独占、DAC 增益、后台卡死须以真机日志/截图验收，本测试不谎称修好。
 */
class V145ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private val cpp = File("src/main/cpp")
    private fun read(rel: String): String = File(root, rel).readText()
    private fun native(rel: String): String = File(cpp, rel).readText()

    // ① 数字音量延迟：native 增益 ramp 必须在 got>0 判断之外推进（ring 空也追目标）。
    @Test
    fun `native增益ramp与got解耦`() {
        val src = native("usbdac.cpp")
        // ramp 块（含 S03_GAIN_STEP）必须出现在 ring_read 之前，即不再被 if(got>0) 包住
        val rampIdx = src.indexOf("if (step > S03_GAIN_STEP)")
        val ringReadIdx = src.indexOf("ring_read(s, p + total")
        assertTrue("ramp 须存在", rampIdx >= 0)
        assertTrue("ring_read 须存在", ringReadIdx >= 0)
        assertTrue(
            "增益 ramp 必须在 ring_read 之前（解耦 got>0），否则 ring 空时音量卡住滞后",
            rampIdx < ringReadIdx,
        )
        assertTrue("须保留 1.4.45 解耦说明", src.contains("1.4.45·数字音量延迟根治"))
        // apply_gain 仍只在 got>0 时对样本施加，避免对零样本做无效运算
        val applyIdx = src.indexOf("apply_gain(s, p + total, got, s->gain)")
        assertTrue("apply_gain 须在 ramp 之后", applyIdx > rampIdx)
    }

    // ② 后台擅切进度：rebuild 用最后有效进度保底恢复，杜绝被误判的 0。
    @Test
    fun `rebuild位置保底禁止回到开头`() {
        val svc = read("playback/PlaybackService.kt")
        assertTrue("须有最后有效进度字段", svc.contains("lastGoodPosMs"))
        assertTrue("心跳须记录有效进度", svc.contains("lastGoodPosMs = hbPos"))
        // [审计整改·阶段三#15] rebuildOutput 方法体迁至 PlaybackUsbRouteDelegate，判据随迁（强度不变）。
        val usb = read("playback/PlaybackUsbRouteDelegate.kt")
        assertTrue(
            "position 须用保底值替换被误判的 0",
            usb.contains("val position = if (rawPosition > 0L) rawPosition else fallbackPos"),
        )
        assertTrue("保底须校验同曲 mediaId", usb.contains("currentMid == lastGoodPosMediaId"))
        assertTrue("须记录保底日志", usb.contains("stuck recover 位置保底"))
        // 必须保留 seekTo 恢复曲目索引（否则 stop+prepare 后退回第 0 首更糟）
        assertTrue("须保留 seekTo 恢复索引", usb.contains("playbackPlayer.seekTo(index, position)"))
    }

    // ③ 看门狗 SINK_REPORT_FAULT 与 G-06 均不得 seekTo(0)。
    @Test
    fun `看门狗故障不seekTo零位置`() {
        val svc = read("playback/PlaybackService.kt")
        assertTrue("SINK_REPORT_FAULT 须用 rescuePos 保底", svc.contains("val rescuePos"))
        assertTrue("G-06 须用 g06Rescue 保底", svc.contains("val g06Rescue"))
        assertTrue(
            "两处保底都须 >0 才 seek",
            svc.contains("if (rescuePos > 0L)") && svc.contains("if (g06Rescue > 0L)"),
        )
    }

    // ④ 图1：状态文字移到进度条下方且固定高度占位。
    @Test
    fun `缓冲文字移到进度条下方固定占位`() {
        val screen = read("ui/playback/PlaybackScreen.kt")
        val tokens = read("ui/playback/PlaybackScreenTokens.kt")
        assertTrue("须有固定占位常量", tokens.contains("PlaybackStatusTextSlotHeight"))
        assertTrue("占位 Box 须用固定高度", screen.contains(".height(PlaybackStatusTextSlotHeight)"))
        assertTrue("须有状态文字聚合", screen.contains("val statusText: String?"))
        // 关键：进度条之前不再有「正在转换/正在缓冲」的 BasicText 绘制（已下移）
        // 用函数调用处的行（排除注释里提到的 "见 PlaybackTimeSeekBar 之后"）
        val seekBarIdx = screen.indexOf("            PlaybackTimeSeekBar(")
        val convertingDrawIdx = screen.indexOf("stringResource(R.string.playback_converting,")
        assertTrue("转换文字绘制须在进度条之后", seekBarIdx >= 0 && convertingDrawIdx > seekBarIdx)
    }

    // ⑤ 图2：常亮键去 scale 动画、与 more 键同构轴对称。
    @Test
    fun `常亮键与more键同构无缩放`() {
        val stage = read("ui/playback/PlaybackTurntableStage.kt")
        // 常亮键 AnimatedVisibility 块（从 isLyricsPage 起）内不得再有 scaleIn/scaleOut
        val blockStart = stage.indexOf("visible = isLyricsPage")
        val blockEnd = stage.indexOf("PressedDrawableButton(", blockStart)
        val block = stage.substring(blockStart, blockEnd)
        assertTrue("常亮键不得再带 scaleIn 缩放", !block.contains("scaleIn("))
        assertTrue("常亮键不得再带 scaleOut 缩放", !block.contains("scaleOut("))
        assertTrue("常亮键对齐链须带 size（与 more 键同构）", block.contains(".size(actionButtonSize)"))
        assertTrue("内层按钮须 fillMaxSize 填满外层（不再双重 size）", stage.contains("modifier = Modifier.fillMaxSize()"))
        assertTrue("须保留 1.4.45 图2 说明", stage.contains("1.4.45·图2 布局"))
    }
}
