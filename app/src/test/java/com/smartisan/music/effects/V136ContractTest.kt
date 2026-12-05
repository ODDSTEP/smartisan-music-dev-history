package com.smartisan.music.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [1.4.36·真机反馈二次整改] 源码级防回归契约测试。
 *
 * 注意：本测试只验证"改动的关键逻辑判据/取色源/调用链没被回退"，**不等同于真机效果验收**。
 * 用户可见效果（弹窗是否弹/通知第1次点是否出声/渐变 seamless/列表变色/分组对齐/进度落点/
 * 切歌有声/音量验证闭环）必须以真机为准，见 `锤子音乐-v1.4.36-验收清单`。
 * 每个断言尽量锚到"决定可见效果的判据/写入端"（AGENTS.md 护栏③），而非仅字段存在。
 */
class V136ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private fun read(rel: String): String = File(root, rel).readText()

    // ① 第16点 空白区加深弹窗：descText 必须绑进 switchState 持有的回调（不能是被忽略的死 lambda）。
    @Test
    fun `空白区弹窗descText绑定state回调同源`() {
        val c = read("ui/settings/ColorThemeSettingsPage.kt")
        assertTrue("须有一个统一 handleCheckedChange 并含 descText 设置",
            c.contains("val handleCheckedChange: (Boolean) -> Unit = { now ->") &&
            c.contains("if (text != null) descText = text"))
        assertTrue("switchState 必须绑定 handleCheckedChange（而非原始 onCheckedChange）",
            c.contains("rememberSmartisanSwitchState(checked, enabled, handleCheckedChange)"))
        assertTrue("SmartisanSwitch 也须传同一 handleCheckedChange（单一真值）",
            c.contains("SmartisanSwitch(\n            checked,\n            handleCheckedChange,"))
        // 不得再有旧的死代码模式：显式 state + 另一个带 descText 的 lambda 参数。
        assertFalse("不得再把带 descText 的 lambda 作为 SmartisanSwitch 独立参数另写",
            c.contains("{ now ->\n                onCheckedChange(now)\n                val text = if (now) descOn else descOff"))
    }

    // ② 第11点 通知栏播放键：复核判据用 token 相等，不得再用 2000ms 墙钟窗口。
    @Test
    fun `通知焦点恢复改用token判据`() {
        // [审计整改·阶段三#15] 焦点恢复方法体迁至 PlaybackFocusDelegate，判据随迁（强度不变）。
        val s = read("playback/PlaybackFocusDelegate.kt")
        assertTrue("复核须捕获 requestToken", s.contains("val requestToken = notificationPlayRequestedAtMs"))
        assertTrue("恢复判据须用 token 相等", s.contains("notificationPlayRequestedAtMs == requestToken"))
        assertFalse("不得再用 sinceRequest<=2000ms 把延迟复核判出局",
            s.contains("SystemClock.elapsedRealtime() - notificationPlayRequestedAtMs <= 2_000L"))
    }

    // ③ [1.4.40 三态接缝根治] 方案A收口色改为与底栏完全同口径的 monetSurface，
    //    消除"只开背景莫奈化时收口蓝、底栏白"的图3底断。主体用 monetContentBackground。
    //    1.4.38 的 monetPlaybackGradientEnd 收口（三开关任一）已被本版取代。
    @Test
    fun `播放栏渐变收口与底栏同口径`() {
        val p = read("ui/shell/playback/PlaybackBar.kt")
        assertTrue("方案A收口色须与底栏同口径 monetSurface(bottom_bar_gradient_top,0.12f)",
            p.contains("monetSurface(R.color.bottom_bar_gradient_top, 0.12f)"))
        assertTrue("方案A主体须用 surface_card 渐变底",
            p.contains("monetContentBackground(") && p.contains("colorResource(R.color.surface_card)"))
        assertFalse("方案A收口不得再用 1.4.38 的 monetPlaybackGradientEnd 收口",
            p.contains("monetPlaybackGradientEnd(R.color.bottom_bar_gradient_top, 0.12f)"))
    }

    // ③b 方案B纯色底：取色须用 activePalette（吃背景莫奈化），不得用 currentThemePalette。
    @Test
    fun `方案B纯色底取色脱离主开关`() {
        val m = read("ui/theme/MonetSurface.kt")
        val fn = m.substringAfter("fun monetPlaybackSurface").substringBefore("fun monetPlaybackGradientEnd")
        assertTrue("方案B取色须用 activePalette", fn.contains("val palette = activePalette()"))
        assertFalse("方案B不得再用 currentThemePalette 取色", fn.contains("currentThemePalette() ?: return base"))
    }

    // ④ 彩色列表行：放行逻辑内化到函数（monetBackgroundEnabled 全局放行），不靠调用点传参。
    @Test
    fun `彩色列表行全局放行背景莫奈化`() {
        val a = read("ui/theme/ThemeAccents.kt")
        assertTrue("themedListRowBackground 须按 monetBackgroundEnabled 全局放行 activePalette",
            a.contains("if (monetBackgroundEnabled()) activePalette() else null"))
    }

    // ⑤ 专辑字母栏：改为实时从 sectionRows 算 index（onLetterIndex 回调），不持有预计算 map。
    @Test
    fun `专辑字母栏实时算index`() {
        val c = read("ui/library/SmartisanAlbumCollection.kt")
        assertTrue("须用 onLetterIndex 实时回调重载", c.contains("onLetterIndex = { letter ->"))
        assertTrue("实时回调须从 sectionRows 算 Header index",
            c.contains("sectionRows.indexOfFirst"))
        assertFalse("不得再传预计算 sectionIndices map 给字母栏",
            c.contains("headerIndices = sectionIndices"))
        assertTrue("Header 行须挂 animateItem 与 Item 一起补位",
            c.contains("Box(Modifier.fillMaxWidth().animateItem()) {\n                                    SectionLetterHeader(row.letter)"))
    }

    // ⑥ 第9点 拖进度：settled 也锚定用户目标 dragTarget，不再用可能漂移的 reported。
    @Test
    fun `拖进度settled锚定目标值`() {
        val s = read("ui/playback/PlaybackScreen.kt")
        assertTrue("settled 分支须锚定 dragTarget", s.contains("if (settled) {\n                                dragTarget"))
    }

    // ⑥b 第10点 切歌归零：PositionGate 的切歌保护窗，丢弃上一首残留大回吐。
    @Test
    fun `切歌进度保护窗`() {
        val g = read("ui/playback/PositionGate.kt")
        assertTrue("须有切歌保护帧计数", g.contains("transitionGuardFrames"))
        assertTrue("保护窗内须丢弃大回吐", g.contains("if (next > TransitionGuardMaxMs) return floorMs"))
        assertTrue("reseat(0,mediaId) 须开启保护窗", g.contains("transitionGuardFrames = if (value == 0L) TransitionGuardFrames else 0"))
    }

    // ⑦ 第12点 自动切歌无声：envelope 淡入从非零下限起步（不拉 0 重爬），且真混音/envelope 两链都恢复音量。
    @Test
    fun `自动切歌envelope淡入非零起步`() {
        val c = read("playback/SmartCrossfadeController.kt")
        assertTrue("须有非零淡入下限", c.contains("private val envelopeFadeInFloor: Float = 0.5f"))
        assertTrue("envelope 淡入须从下限起步（不再 player.volume=0）",
            c.contains("fade(player, envelopeFadeInFloor, 1f, halfFadeMs)"))
        assertTrue("autoTransition envelope 分支须恢复音量", c.contains("restoreVolumeIfNeeded(player, \"autoTransitionEnvelope\")"))
        assertTrue("transition envelope 分支须恢复音量", c.contains("restoreVolumeIfNeeded(player, \"transitionEnvelope\")"))
    }

    // ⑧ DAC①时长：TONE_SECONDS=6 且 PCM 帧数不再被 coerceAtMost(rate*4) 砍。
    @Test
    fun `试音时长统一6秒`() {
        val p = read("playback/UsbVolumeProbe.kt")
        assertTrue("TONE_SECONDS 须为 6", p.contains("TONE_SECONDS = 6"))
        assertTrue("PCM 帧数须为 rate*TONE_SECONDS", p.contains("val frames = rate * TONE_SECONDS"))
        assertFalse("不得再有 coerceAtMost(rate*4) 砍成 4 秒", p.contains("coerceAtMost(rate * 4)"))
        val r = File("src/main/res/values/strings.xml").readText()
        assertTrue("文案须为 6 秒", r.contains("usb_hw_verify_play\">播放测试音（6 秒）"))
    }

    // ⑧ DAC② 弹窗按钮：验证进行中会话 lost 不得重置 L3 态。
    @Test
    fun `验证中会话丢失不重置L3`() {
        val v = read("playback/UsbVolume.kt")
        assertTrue("onSessionClosed 须判断 isVerifying 后跳过 reset",
            v.contains("if (UsbVolumeProbe.isVerifying())"))
        val p = read("playback/UsbVolumeProbe.kt")
        assertTrue("须提供 isVerifying 判定", p.contains("fun isVerifying(): Boolean"))
    }

    // ⑧ DAC③ 验证悖论：试音期间音量键强制走硬件写入（作用于 DAC 控件），不再走数字增益自证陷阱。
    @Test
    fun `试音期间音量键作用于硬件`() {
        val v = read("playback/UsbVolume.kt")
        assertTrue("applyFraction 须在试音期强制 mode=HARDWARE",
            v.contains("val verifyingTone = UsbVolumeProbe.isVerifying()") &&
            v.contains("if (verifyingTone) mode = UsbVolumeMode.HARDWARE"))
        val p = read("playback/UsbVolumeProbe.kt")
        assertTrue("须提供 isVerifying 判定（覆盖 PLAYING/AWAIT_CONFIRM/VERIFIED，1.4.42 修复弹窗里按键无声）",
            p.contains("fun isVerifying(): Boolean") && p.contains("fun isPlayingTone(): Boolean"))
    }

    // ⑨ 图标：无 adaptive mask（mipmap-anydpi-v26 下无 launcher xml），普通 PNG 原样。
    @Test
    fun `桌面图标无自适应mask`() {
        val anydpi = File("src/main/res/mipmap-anydpi-v26")
        val hasAdaptive = anydpi.exists() && anydpi.listFiles()?.any { it.name.contains("ic_launcher") && it.extension == "xml" } == true
        assertFalse("不得有 adaptive-icon xml 遭系统 mask 裁切", hasAdaptive)
    }
}
