package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * [V152·在线音乐列表UI/收藏夹/操作菜单/下一首] 契约测试。
 *
 * 锁定本轮源码判据：①设置卡片复用标准组件 ②B站只列自建夹+分页+夹内搜索
 * ③在线列表用标准行 ④在线专用菜单 ⑤添加到下一首。纯源码判据，不等同真机效果。
 */
class V152ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()

    @Test
    fun `设置两卡片复用标准SettingsRow不再手绘`() {
        val src = read("java/com/smartisan/music/online/ui/OnlineAccountsSection.kt")
        assertTrue("账号卡须用 SettingsRow", src.contains("SettingsRow("))
        assertTrue("须用 RowShape", src.contains("RowShape.at("))
        assertTrue("须用标准 settingsTextStyle", src.contains("settingsTextStyle("))
        assertTrue("不应再有手绘 shadow 背景", !src.contains("smartisanShadowBackground"))
        // 插件管理在同一文件
        assertTrue("插件管理须用 SettingsRow", src.contains("fun OnlinePluginManageSection"))
    }

    @Test
    fun `B站只列自建夹不再合并收藏别人的夹`() {
        val src = read("java/com/smartisan/music/online/bilibili/BiliSource.kt")
        val playlists = src.substringAfter("override suspend fun playlists", "")
            .substringBefore("override suspend fun collectionTracks")
        assertTrue("playlists 须调 created/list-all", playlists.contains("folder/created/list-all"))
        assertTrue("playlists 不得再调 collected/list 接口", !playlists.contains("folder/collected/list"))
    }

    @Test
    fun `B站夹内曲目支持keyword与分页`() {
        val src = read("java/com/smartisan/music/online/bilibili/BiliSource.kt")
        val tracks = src.substringAfter("override suspend fun collectionTracks", "")
            .substringBefore("override suspend fun favorites")
        assertTrue("须接收 keyword 参数", tracks.contains("keyword: String"))
        assertTrue("URL 须带 keyword 编码", tracks.contains("keyword=\$kw"))
        assertTrue("须按 pn 分页", tracks.contains("pn=\${page + 1}"))
        assertTrue("须返回 hasMore 驱动上拉", tracks.contains("has_more"))
    }

    @Test
    fun `在线收藏夹详情用标准行且支持分页与夹内搜索`() {
        val src = read("java/com/smartisan/music/online/ui/CollectionDetailPage.kt")
        assertTrue("须复用 SmartisanSongRow", src.contains("SmartisanSongRow("))
        assertTrue("须用占位 MediaItem", src.contains("buildPlaceholderMediaItem"))
        assertTrue("须有夹内搜索 keyword", src.contains("var keyword"))
        assertTrue("上拉加载调 collectionTracks 带 keyword", src.contains("collectionTracks(collection.id, next, keyword)"))
        assertTrue("查看UP主走平台搜索不碰本地", src.contains("source.search(artistQuery"))
    }

    @Test
    fun `在线专用操作菜单四项齐全`() {
        val src = read("java/com/smartisan/music/online/ui/CollectionDetailPage.kt")
        assertTrue("须有加到下一首", src.contains("R.string.online_add_next"))
        assertTrue("须有更改收藏夹", src.contains("R.string.online_change_collection"))
        // [V174] 用户要求去掉「取消收藏」：8 项在 4 列网格正好 4+4 排满，不再落单。
        assertFalse("须去掉取消收藏，避免菜单落单", src.contains("R.string.online_cancel_favorite"))
        assertTrue("须有查看UP主", src.contains("R.string.online_view_uploader"))
        val res = read("res/values/strings.xml")
        assertTrue("资源须声明 online_add_next", res.contains("name=\"online_add_next\""))
    }

    @Test
    fun `大播放页在线时切换专用菜单`() {
        val src = read("java/com/smartisan/music/ui/playback/PlaybackDialogs.kt")
        assertTrue("须有在线菜单构造", src.contains("fun buildOnlineMoreActions"))
        assertTrue("Overlay 须支持 onlineMode", src.contains("onlineMode: Boolean"))
        assertTrue("在线菜单含加到下一首", src.contains("R.string.online_add_next"))
        val screen = read("java/com/smartisan/music/ui/playback/PlaybackScreen.kt")
        assertTrue("播放页须按 mediaId 判在线", screen.contains("OnlinePlaybackBridge.isOnline(it)"))
    }

    @Test
    fun `添加到下一首用Media3插入而非整队替换`() {
        val src = read("java/com/smartisan/music/online/OnlinePlaybackBridge.kt")
        assertTrue("须有 addNext 方法", src.contains("suspend fun addNext"))
        assertTrue("须插到 currentMediaItemIndex 之后", src.contains("currentMediaItemIndex + 1"))
        assertTrue("须用 addMediaItems 不是 setMediaItems", src.contains("addMediaItems(insertAt"))
        assertTrue("须有占位 MediaItem 供列表复用", src.contains("fun buildPlaceholderMediaItem"))
    }
}
