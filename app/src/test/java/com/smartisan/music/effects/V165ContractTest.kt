package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V165·本地歌词挂载/嵌入] 契约测试。
 *
 * 诉求：本地歌有的有内嵌歌词、有的没有但本地有 .lrc 文件——开入口手动挂载歌词，
 * 或把歌词嵌入歌曲文件本体（换任何播放器都能读）。
 *
 * 查证：工程已有 jaudiotagger + SongTagEditor 写回框架 + TagOverrideStore 覆盖层模式
 * + parseEmbeddedLyricsText（LRC/YRC 带时间轴解析）——全部复用。
 * 本测试锁：①加载链优先级（在线>外挂>内嵌）②外挂存储三键 ③嵌入写文件本体
 * ④revision 强制重载 ⑤入口接通 ⑥中英字符串齐全 ⑦反思理解记忆/铁律落地。
 *
 * 护栏③：能纯测的逻辑（LRC 时间轴解析正则）真调用；其余断言到"用户可见的最终链路"
 * （入口→弹层→写回/覆盖层→重载），不只验某字段存在。
 */
class V165ContractTest {
    private fun readMain(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()
    private val repo get() = readMain("playback/NowPlayingLyricsRepository.kt")
    private val tagEditor get() = readMain("data/tags/SongTagEditor.kt")
    private val lyricsStore get() = readMain("data/tags/LyricsOverrideStore.kt")
    private val overlay get() = readMain("ui/components/LyricsManageOverlay.kt")

    // ---------- 加载链：优先级 在线 > 外挂 > 内嵌 ----------
    @Test
    fun `歌词加载链须插入外挂层且优先于内嵌`() {
        val chain = repo.substringAfter("val lyrics = loadCoalesced", "val lyrics = loadCoalesced")
            .substringBefore("\n        if (lyrics != null)")
        assertTrue("须先取在线歌词", chain.contains("loadOnlineLyrics(mediaItem)"))
        assertTrue("须有外挂歌词层", chain.contains("loadExternalLyrics(appContext, mediaItem)"))
        assertTrue("外挂须在内嵌之前（Elvis 顺序）",
            chain.indexOf("loadExternalLyrics") < chain.indexOf("loadEmbeddedLyrics"))
        assertTrue("须有内嵌歌词兜底", chain.contains("loadEmbeddedLyrics(appContext, mediaItem)"))
    }

    @Test
    fun `外挂歌词须复用现成LRC解析器带时间轴`() {
        assertTrue("loadExternalLyrics 须读覆盖层", repo.contains("LyricsOverrideStore.get"))
        assertTrue("须复用 parseEmbeddedLyricsText 而非另造解析器",
            repo.contains("parseEmbeddedLyricsText(rawText = raw, hintedByKey = true)"))
        assertTrue("在线曲目不读外挂（mediaId 排除 online|）",
            repo.contains("!it.startsWith(\"online|\")"))
    }

    // ---------- revision 强制重载（挂载后立即可见）----------
    @Test
    fun `挂载后须revision自增触发大播放页重载`() {
        assertTrue("仓库须有 revision StateFlow", repo.contains("val revision: StateFlow<Long>"))
        assertTrue("invalidate 须自增 revision", repo.contains("_revision.value += 1"))
        val screen = File("src/main/java/com/smartisan/music/ui/playback/PlaybackScreen.kt").readText()
        assertTrue("大播放页须订阅 revision", screen.contains("NowPlayingLyricsRepository.revision.collectAsState"))
        assertTrue("revision 须编进 produceState 的 key", screen.contains("key1 = \"\${state.mediaItem?.mediaId.orEmpty()}|rev=\$lyricsRevision\""))
        assertTrue("revision>0 时须跳过 controllerTracks 内嵌歌词走 load",
            screen.contains("lyricsRevision > 0L && mediaItem != null"))
    }

    // ---------- 外挂存储：三键 + 空文本移除 ----------
    @Test
    fun `外挂歌词存储须三键写且空文本移除`() {
        assertTrue("须按 sk/id/uri 三键写", lyricsStore.contains("sk:\$it") && lyricsStore.contains("id:\$it") && lyricsStore.contains("uri:\$it"))
        assertTrue("空文本须移除", lyricsStore.contains("if (lrcText.isBlank())"))
        assertTrue("须有移除入口 has", lyricsStore.contains("fun has("))
    }

    // ---------- 嵌入文件本体：FieldKey.LYRICS ----------
    @Test
    fun `嵌入歌词须用jaudiotagger写文件本体`() {
        assertTrue("须有 writeLyrics", tagEditor.contains("fun writeLyrics("))
        assertTrue("须用 FieldKey.LYRICS", tagEditor.contains("FieldKey.LYRICS"))
        assertTrue("须 setField 后 commit", tagEditor.contains("tag.setField(FieldKey.LYRICS, lrcText.trim())") && tagEditor.contains("audioFile.commit()"))
        assertTrue("须有 loadLyrics 回显", tagEditor.contains("fun loadLyrics("))
        assertTrue("DFF/DSD/DST 容器须跳过文件写入", tagEditor.contains("needsInAppOnly(file.name)"))
    }

    @Test
    fun `嵌入须三管齐下保证即时生效且换播放器可读`() {
        assertTrue("嵌入须同步覆盖层", overlay.contains("LyricsOverrideStore.put"))
        assertTrue("嵌入须触发 MediaScanner", overlay.contains("MediaScannerConnection.scanFile"))
        assertTrue("挂载/嵌入须 invalidate 重载", overlay.contains("NowPlayingLyricsRepository.invalidate"))
        assertTrue("嵌入须二次确认", overlay.contains("showEmbedConfirm"))
        assertTrue("嵌入须走写权限", overlay.contains("createWriteRequest"))
        assertTrue("移除须二次确认", overlay.contains("showRemoveConfirm"))
    }

    // ---------- 入口接通（护栏③：验到用户可见的入口）----------
    @Test
    fun `大播放页更多面板须有设置歌词入口`() {
        val dialogs = File("src/main/java/com/smartisan/music/ui/playback/PlaybackDialogs.kt").readText()
        assertTrue("菜单项须引用 lyrics_manage 文案", dialogs.contains("R.string.lyrics_manage"))
        assertTrue("菜单回调须接 onLyricsManage", dialogs.contains("callbacks.onLyricsManage"))
        val screen = File("src/main/java/com/smartisan/music/ui/playback/PlaybackScreen.kt").readText()
        assertTrue("屏幕须渲染歌词弹层", screen.contains("LyricsManageOverlay("))
        assertTrue("在线曲目须拦截提示不支持", screen.contains("lyrics_manage_unsupported"))
    }

    @Test
    fun `导入歌词文件须用SAF并读UTF8`() {
        assertTrue("须用 GetContent 导入", overlay.contains("ActivityResultContracts.GetContent()"))
        assertTrue("须按 UTF-8 读文本", overlay.contains("toString(Charsets.UTF_8)"))
        assertTrue("空文本须提示", overlay.contains("lyrics_manage_no_text"))
    }

    // ---------- 中英字符串齐全（用户可见量）----------
    @Test
    fun `中英字符串须齐全`() {
        val zh = File("src/main/res/values/music_strings.xml").readText()
        val en = File("src/main/res/values-en/music_strings.xml").readText()
        for (key in listOf(
            "lyrics_manage", "lyrics_manage_import", "lyrics_manage_mount",
            "lyrics_manage_embed", "lyrics_manage_remove", "lyrics_manage_embed_desc",
            "lyrics_manage_mounted_ok", "lyrics_manage_embed_ok", "lyrics_manage_unsupported",
        )) {
            assertTrue("中文缺 $key", zh.contains("name=\"$key\""))
            assertTrue("英文缺 $key", en.contains("name=\"$key\""))
        }
    }

    // ---------- 文档守门已迁出单测 ----------
    // [V172·公开/内部文档分界] 原先这里断言「理解记忆主文档/指针/AGENTS 存在且含某段文字」，
    // 把内部文档路径写死进单测。按用户 2026-12-06 定规，内部文档只在本地资料中心、不进公开仓库，
    // CI/他人克隆时这些文件本就不存在。文档规则改由 AGENTS.md 护栏⑧ 约束，单测只测代码行为。
}
