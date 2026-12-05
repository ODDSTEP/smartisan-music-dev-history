package com.smartisan.music.effects

import com.smartisan.music.online.bilibili.BiliSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V164·听视频字幕歌词] 契约测试。
 *
 * 诉求：B站客户端「听视频」会把视频字幕（带时间轴）显示在画面上；希望锤子音乐播放
 * B站视频时，字幕作为带时间轴的歌词在大播放页逐行滚动，不被 Lazer 反超。
 *
 * 查证结论：工程已有完整在线歌词管道——NowPlayingLyricsRepository.loadOnlineLyrics()
 * 对 online| 曲目反查 source → source.lyrics() → parseOnlineLyricLine 解析 [mm:ss.xx]
 * → EmbeddedLyricsLine(timestampMs) → 大播放页按 currentPositionMs 逐行高亮。
 * 唯一缺口：BiliSource.lyrics() 旧实现只取字幕 content、丢掉 from 时间轴，导致
 * isTimeSynced=false，歌词不滚动。根治=把每行的 from（秒）转成 [mm:ss.xx]content。
 */
class V164ContractTest {
    private fun readMain(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()
    private val bili: String get() = readMain("online/bilibili/BiliSource.kt")
    private val repo: String get() = readMain("playback/NowPlayingLyricsRepository.kt")

    // ---------- 格式化纯函数：真正调用，验证时间轴转换正确 ----------

    @Test
    fun `秒转LRC标签_整秒`() {
        assertEquals("[00:00.00]", BiliSource.formatLrcTimestamp(0.0))
        assertEquals("[00:05.00]", BiliSource.formatLrcTimestamp(5.0))
        assertEquals("[01:23.00]", BiliSource.formatLrcTimestamp(83.0))
    }

    @Test
    fun `秒转LRC标签_带百分秒`() {
        assertEquals("[00:02.50]", BiliSource.formatLrcTimestamp(2.5))
        assertEquals("[01:00.25]", BiliSource.formatLrcTimestamp(60.25))
        assertEquals("[00:00.09]", BiliSource.formatLrcTimestamp(0.099))
    }

    @Test
    fun `秒转LRC标签_分钟进位与负值保护`() {
        assertEquals("[02:00.00]", BiliSource.formatLrcTimestamp(120.0))
        assertEquals("[10:30.75]", BiliSource.formatLrcTimestamp(630.75))
        assertEquals("[00:00.00]", BiliSource.formatLrcTimestamp(-3.0)) // 负秒钳到 0
    }

    @Test
    fun `格式化结果能被现有解析正则识别`() {
        // 与 NowPlayingLyricsRepository.parseOnlineLyricLine 的正则完全一致
        val regex = Regex("""^\[(\d{1,3}):(\d{2}(?:\.\d{1,3})?)\](.*)$""")
        val formatted = BiliSource.formatLrcTimestamp(125.34) + "这是一行字幕"
        val m = regex.matchEntire(formatted)
        assertTrue("格式化行须能被 parseOnlineLyricLine 正则匹配: $formatted", m != null)
        assertEquals("分", "02", m!!.groupValues[1])
        assertEquals("秒", "05.34", m.groupValues[2])
        assertEquals("正文", "这是一行字幕", m.groupValues[3])
        val ms = (m.groupValues[1].toLong() * 60_000 +
            m.groupValues[2].toDouble() * 1000).toLong()
        assertEquals("时间戳毫秒应为 125340", 125340L, ms)
    }

    // ---------- 源码判据：链路接通 ----------

    @Test
    fun `字幕JSON须用from时间轴而非只取content`() {
        assertTrue("须读取 from 字段", bili.contains("optDouble(\"from\""))
        assertTrue("须把时间轴拼进歌词行", bili.contains("formatLrcTimestamp(fromSec)"))
        assertTrue("须保留无时间戳行的纯文本兜底", bili.contains("无时间戳 → 纯文本行兜底"))
        assertTrue("不得再是旧的无时间轴单行 content",
            !bili.contains("body.optJSONObject(i)?.optString(\"content\")?.takeIf"))
    }

    @Test
    fun `在线歌词管道须解析时间轴为同步行`() {
        assertTrue("仓库须解析在线歌词", repo.contains("loadOnlineLyrics"))
        assertTrue("须解析 [mm:ss.xx] 时间戳", repo.contains("Regex(\"\"\"^\\[(\\d{1,3})"))
        assertTrue("须生成带 timestampMs 的行", repo.contains("timestampMs = ms"))
        assertTrue("须按同步行标记 isTimeSynced", repo.contains("isTimeSynced = parsed.isNotEmpty()"))
    }

    @Test
    fun `大播放页歌词滚动依赖时间轴`() {
        val panels = File("src/main/java/com/smartisan/music/ui/playback/PlaybackPanels.kt").readText()
        assertTrue("歌词面板须按时间定位当前行",
            panels.contains("timestampMs ?: Long.MAX_VALUE) <= currentPositionMs"))
    }
}
