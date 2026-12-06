package com.smartisan.music.effects

import com.smartisan.music.online.OnlineSource
import com.smartisan.music.online.OnlineDockStore
import com.smartisan.music.online.platformShortLabel
import com.smartisan.music.online.platformIconFor
import com.smartisan.music.online.bilibili.BiliIdConverter
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * [1.4.47·平台底栏固定项 + 收藏夹列表页] 源码级 + 纯函数契约测试。
 * 验证决定用户可见行为的关键判据没被回退，不等同真机效果（真机需账号/网络回传）。
 */
class V147ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private fun read(rel: String): String = File(root, rel).readText()

    // ① 平台短名：底栏 9sp 一行放得下，长名用简称。
    @Test
    fun `平台底栏短名映射`() {
        assertEquals("B站", platformShortLabel("bilibili", "哔哩哔哩"))
        assertEquals("网易", platformShortLabel("netease_cloudmusic", "网易云音乐"))
        assertEquals("酷狗", platformShortLabel("kugou", "酷狗音乐"))
        assertEquals("YT", platformShortLabel("youtube_music", "YouTube Music"))
        assertEquals("Apple", platformShortLabel("applemusic", "Apple Music"))
        assertEquals("Spotify", platformShortLabel("spotube", "Spotube"))
        assertEquals("未知平台", platformShortLabel("unknown_source", "未知平台"))
    }

    // ② 平台图标重绘映射：每个平台指到独立 drawable，未知回退通用图标。
    @Test
    fun `平台图标按sourceId映射`() {
        val bili = platformIconFor("bilibili")
        val netease = platformIconFor("netease")
        val kugou = platformIconFor("kugou")
        assertTrue("各平台图标须彼此不同", setOf(bili, netease, kugou).size == 3)
        assertEquals(bili, platformIconFor("community.bilibili.music"))
        assertTrue("须有重绘的 B站图标资源", File("src/main/res/drawable/online_icon_bilibili_normal.xml").exists())
    }

    // ③ 平台固定项独立于本地导航 enum：不塞进 MusicDestination，不受 bottomCount=4 限制。
    @Test
    fun `平台固定项独立于本地导航`() {
        val dest = read("ui/navigation/MusicDestination.kt")
        assertFalse("平台是动态安装的，不得写死进 MusicDestination enum", dest.contains("OnlinePlatform"))
        val bar = read("ui/shell/tabs/MusicBottomBar.kt")
        assertTrue("底栏须接收在线项", bar.contains("onlineDocks: List<OnlineDockTab>"))
        assertTrue("有在线项时可横向滚动（数量不限）", bar.contains("horizontalScroll"))
        val dock = read("online/OnlineDock.kt")
        assertTrue("平台勾选须持久化", dock.contains("stringSetPreferencesKey"))
        assertTrue("默认固定内置平台", OnlineDockStore.DefaultDocked.contains("bilibili") && OnlineDockStore.DefaultDocked.contains("netease"))
    }

    // ④ 导航编辑器可勾选平台固定项。
    @Test
    fun `导航编辑器可勾选平台`() {
        val editor = read("ui/shell/tabs/NavigationEditorOverlay.kt")
        assertTrue("编辑器须列出可用平台", editor.contains("availableOnlineDocks"))
        assertTrue("编辑器须有勾选回调", editor.contains("onDockToggle"))
        assertTrue("编辑器须传勾选草稿", editor.contains("draftDockedSourceIds"))
        val shell = read("ui/shell/MusicAppShell.kt")
        assertTrue("提交布局时须写回平台勾选", shell.contains("onlineDockStore.setDocked"))
    }

    // ⑤ 平台页列表 UI：打开直接显示收藏夹列表 + 排序 + 编辑 + 顶部播放栏，无登录行。
    @Test
    fun `平台页列表UI与收藏夹管理`() {
        val page = read("online/ui/OnlinePlatformPage.kt")
        assertTrue("打开即拉收藏夹列表", page.contains("source.playlists(0)"))
        assertFalse("收藏夹页不得有排序栏（V171 用户要求整行去掉）", page.contains("collectionOrders"))
        assertTrue("有编辑收藏夹入口", page.contains("editingCollection"))
        assertFalse("平台页不得再放登录行", page.contains("未登录 · 点击登录"))
        val detail = read("online/ui/CollectionDetailPage.kt")
        // [1.4.47] 播放栏改为直接复用歌曲页现成的 LibraryPlayActions（内含播放/随机按钮）。
        assertTrue("详情顶部复用现成播放栏", detail.contains("LibraryPlayActions("))
        assertTrue("听视频走播放桥", detail.contains("playTracks("))
        assertTrue("顺序模式播放", detail.contains("PlayMode.SEQUENTIAL"))
        assertTrue("随机模式播放", detail.contains("PlayMode.SHUFFLE"))
    }

    // ⑥ 账号登录/退出进设置页。
    @Test
    fun `账号管理移入设置页`() {
        val settings = read("ui/settings/SettingsPages.kt")
        assertTrue("设置页须有在线音乐账号卡", settings.contains("OnlineAccountsSection"))
        val accounts = read("online/ui/OnlineAccountsSection.kt")
        assertTrue("账号卡须支持登录", accounts.contains("LoginSheet"))
        assertTrue("账号卡须支持退出", accounts.contains("source.logout()"))
    }

    // ⑦ 收藏夹排序/编辑契约：接口有默认实现，B站按 PiliPlus 端点实现。
    @Test
    fun `收藏夹排序编辑契约`() {
        val iface = read("online/OnlineSource.kt")
        assertTrue("排序能力标记", iface.contains("COLLECTION_SORT"))
        assertTrue("编辑能力标记", iface.contains("COLLECTION_EDIT"))
        assertTrue("排序接口默认实现", iface.contains("sortCollectionTracks"))
        assertTrue("编辑接口默认实现", iface.contains("updateCollection"))
        val bili = read("online/bilibili/BiliSource.kt")
        assertTrue("B站实现夹内排序端点", bili.contains("/x/v3/fav/resource/sort"))
        assertTrue("B站实现收藏夹列表排序端点", bili.contains("/x/v3/fav/folder/sort"))
        assertTrue("接口有列表排序方法", iface.contains("sortCollectionsList"))
        assertTrue("B站实现编辑收藏夹端点", bili.contains("/x/v3/fav/folder/edit"))
        assertTrue("排序值符合 PiliPlus FavOrderType", bili.contains("mtime") && bili.contains("view") && bili.contains("pubtime"))
        assertTrue("编辑走 csrf", bili.contains("csrfFromCookie"))
    }

    // ⑧ 全局源注册：底栏启动即显示平台，不等进在线音乐页。
    @Test
    fun `在线源全局启动注册`() {
        val app = File("src/main/java/com/smartisan/music/MusicApplication.kt").readText()
        assertTrue("Application 启动须注册在线源", app.contains("SourceBootstrap.ensureRegistered"))
        val boot = read("online/SourceBootstrap.kt")
        assertTrue("注册内置 B站", boot.contains("BiliSource"))
        assertTrue("注册内置网易云", boot.contains("NeteaseSource"))
        assertTrue("注册已装插件", boot.contains("PluginSource.create"))
    }

    // ⑨ csrf 提取仍安全（排序/编辑写操作依赖它，不能退化）。
    @Test
    fun `写操作csrf提取不退化`() {
        assertEquals("abc123", BiliIdConverter.csrfFromCookie("bili_jct=abc123; sid=xyz"))
        assertEquals("", BiliIdConverter.csrfFromCookie("sid=xyz"))
    }
}
