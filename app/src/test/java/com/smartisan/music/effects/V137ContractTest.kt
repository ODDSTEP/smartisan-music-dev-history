package com.smartisan.music.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [1.4.37·真机反馈三项UI+进度] 源码级防回归契约测试。
 *
 * 与 V136 同口径：只验证「决定用户可见效果的关键判据/取色源/写入端没被回退」（AGENTS 护栏③），
 * 不等同于真机效果验收。真机可见效果（通知小图标是否为唱片剪影/渐变是否只局部不洗白/
 * 专辑字母栏下方分界线是否加粗/同一首歌是否从0开始）以 `锤子音乐-v1.4.37-验收清单` 为准。
 */
class V137ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private val resRoot = File("src/main/res")
    private fun read(rel: String): String = File(root, rel).readText()

    // ① 通知栏 small icon：白音符 → 红胶唱片白色剪影（单色剪影、evenOdd 中心孔、安全边距）。
    @Test
    fun `通知小图标改红胶唱片剪影`() {
        val xml = File(resRoot, "drawable/ic_notification_small.xml").readText()
        // 必须是 24dp viewport（通知 small icon 规范基准）
        assertTrue("still 24dp viewport", xml.contains("android:viewportWidth=\"24\""))
        // 必须含 evenOdd 挖孔（唱片中心孔），不再是旧的实心音符 pathData
        assertTrue("缺口必须用 evenOdd 挖唱片中心孔", xml.contains("fillType=\"evenOdd\""))
        assertFalse("不得再是白色音符 pathData", xml.contains("M12,3v10.55"))
        // 剪影须含唱片外圆 + 唱臂 + 唱头多个子路径（可辨认为唱片，而非白块）
        assertTrue("须含唱片外圆弧", xml.contains("A8,8"))
        assertTrue("须含唱臂", xml.contains("19.5"))
    }

    // ② 播放栏渐变：1.4.38 回退到 v16 最初始视觉机制（surface_card 渐变底 + monetPlaybackGradientEnd 收口
    //    + 底部14dp）。1.4.39 在此基础上按用户拍板把主体放行放宽到四开关任一（forceTransition=true），
    //    视觉机制不变。故断言改为"仍用 surface_card 渐变底"，兼容带 forceTransition 参数的新写法。
    //    撤销 1.4.37 的"主体同源 monetPlaybackSurface 不洗白"方向不变。
    @Test
    fun `播放栏渐变回归最初始实现`() {
        val p = read("ui/shell/playback/PlaybackBar.kt")
        // 方案A主体仍是 surface_card 渐变底（1.4.39 仅加 forceTransition 放行参数，视觉机制不变）
        assertTrue("方案A主体须为 surface_card 渐变底(兼容 forceTransition)",
            p.contains("monetContentBackground(") && p.contains("colorResource(R.color.surface_card)"))
        // [1.4.40] 收口改为与底栏同口径 monetSurface（1.4.38 的 monetPlaybackGradientEnd 已取代）
        assertTrue("方案A收口须与底栏同口径 monetSurface",
            p.contains("monetSurface(R.color.bottom_bar_gradient_top, 0.12f)"))
        // [1.4.41] 收口统一渐变：逐列绘制、透明起点跟随曲线边界(startY=yTop)，范围仍在底部收口带
        assertTrue("渐变须逐列且起点跟随曲线边界",
            p.contains("startY = yTop") && p.contains("topAnchor") && p.contains("bandBase"))
        // 不得残留 1.4.37 的 monetPlaybackSurface 主体 / monetSurface 收口
        assertFalse("不得残留 1.4.37 的 barBodyColor=monetPlaybackSurface 主体",
            p.contains("val barBodyColor =\n                            monetPlaybackSurface(R.color.bottom_bar_gradient_top, 0.12f)"))
        assertFalse("不得残留 1.4.36 的 monetSurface 收口",
            p.contains("val gradientEndColor =\n                            monetSurface(R.color.bottom_bar_gradient_top, 0.12f)"))
    }

    // ③ 专辑分界线：按字母分组分段（遇 Header 断开），分组开头隐藏数落到 Header 行。
    @Test
    fun `专辑分界线按分组分段并落到Header`() {
        val page = read("ui/album/AlbumPage.kt")
        val col = read("ui/library/SmartisanAlbumCollection.kt")
        // 新增 Header 分组开头隐藏数 map
        assertTrue("须有 hiddenRunBelowByHeader map", page.contains("val hiddenRunBelowByHeader ="))
        assertTrue("AlbumPage 须把 header map 传给 Collection", page.contains("hiddenRunBelowByHeader = hiddenRunBelowByHeader"))
        // run 计算遇 Header 断开（不跨组累加）——三条 while 循环都有 Header Item 判据
        assertTrue("run 计算须按含 Header 的有序行分段，遇 Header 断开",
            page.contains("sectionRowsForRun[j] is SectionLetterRow.Item<AlbumSummary>"))
        // Header 行须渲染 HiddenRunDivider（画在字母栏底部）
        assertTrue("Collection 须新增 header map 参数", col.contains("hiddenRunBelowByHeader: Map<String, Int>"))
        assertTrue("Header 行须挂 HiddenRunDivider",
            col.contains("val headerRun = hiddenRunBelowByHeader[row.letter] ?: 0") &&
            col.contains("HiddenRunDivider(\n                                            hiddenRunBelow = headerRun,"))
    }

    // ④ 同一首歌沿用上次进度：flush() 必须清零 pausedPosUs，切断旧进度经锚点门泄漏。
    @Test
    fun `切歌flush清零暂停进度`() {
        val sink = read("playback/UsbExclusiveAudioSink.kt")
        // flush 中在 awaitAnchor=true 之后清零 pausedPosUs
        assertTrue("flush 须清零 pausedPosUs 切断旧进度泄漏",
            sink.contains("pausedPosUs = 0L"))
        // 确认清零就在 flush（framesBase 重置那段）附近，而非别处
        val flushSeg = sink.substringAfter("framesBase = sink.framesPlayed")
            .substringBefore("override fun play()")
        assertTrue("清零须落在 flush 段内", flushSeg.contains("pausedPosUs = 0L"))
        // 不得保留"切歌后仍返回 old pausedPosUs"的裸判据
        assertTrue("getCurrentPositionUs 仍在 awaitAnchor/paused 时冻结（归零后即为0）",
            sink.contains("if (paused || awaitAnchor) return pausedPosUs"))
    }
}
