package com.smartisan.music.effects

import com.smartisan.music.online.OnlineSource
import com.smartisan.music.online.plugin.PluginManifest
import com.smartisan.music.online.plugin.PluginSource
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * [1.4.46·在线音乐全修] 源码级 + 纯函数契约测试。
 * 验证「决定用户可见行为的关键判据没被回退」，不等同真机效果（真机需账号/网络回传）。
 */
class V146ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private fun read(rel: String): String = File(root, rel).readText()

    // ① 插件能力映射：官方小写 capabilities 必须正确映射，auth[] 补登录能力。
    @Test
    fun `插件能力映射修复大小写bug`() {
        val manifest = PluginManifest(
            id = "community.bilibili.music", name = "B站", version = "0.6.1",
            entry = "main.lua", apiVersion = 1, description = "",
            capabilities = listOf("search", "playlists", "favorites", "lyrics", "homeFeed", "charts"),
            auth = listOf("qr", "cookie"),
            networkHosts = listOf("api.bilibili.com"), minAppVersion = "",
        )
        val caps = PluginSource.capabilitiesFrom(manifest)
        assertTrue("search→SEARCH", OnlineSource.Capability.SEARCH in caps)
        assertTrue("playlists→PLAYLISTS", OnlineSource.Capability.PLAYLISTS in caps)
        assertTrue("favorites→FAVORITES", OnlineSource.Capability.FAVORITES in caps)
        assertTrue("lyrics→LYRICS", OnlineSource.Capability.LYRICS in caps)
        assertTrue("auth qr→LOGIN_QR", OnlineSource.Capability.LOGIN_QR in caps)
        assertTrue("auth cookie→LOGIN_COOKIE", OnlineSource.Capability.LOGIN_COOKIE in caps)
        assertTrue("homeFeed→RECOMMEND 别名", OnlineSource.Capability.RECOMMEND in caps)
        // 旧实现 replaceFirstChar 会全部映射失败，这条确保不含旧写法
        val src = read("online/plugin/PluginSource.kt")
        assertFalse("不得再用 replaceFirstChar 映射大小写", src.contains("replaceFirstChar { it.uppercase() }"))
    }

    // ② 搜索失败：网络安全配置只放行 music.163.com，且不全局明文。
    @Test
    fun `网络安全配置只放行网易云`() {
        val xml = File("src/main/res/xml/network_security_config.xml").readText()
        assertTrue("须放行 music.163.com", xml.contains("music.163.com"))
        assertTrue("放行须带 includeSubdomains", xml.contains("includeSubdomains=\"true\""))
        assertFalse("绝不能全局明文", xml.contains("cleartextTrafficPermitted=\"true\"/>") && !xml.contains("domain-config"))
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue("manifest 须挂载 networkSecurityConfig", manifest.contains("networkSecurityConfig=\"@xml/network_security_config\""))
    }

    // ③ 返回导航：OnlineMusicPage 须有逐级 BackHandler。
    @Test
    fun `返回导航逐级消费`() {
        val src = read("online/ui/OnlineMusicPage.kt")
        assertTrue("须拦截 collection 级返回", src.contains("BackHandler(enabled = collection != null)"))
        assertTrue("须拦截平台详情级返回", src.contains("collection == null && currentSourceId != null"))
        assertTrue("须拦截插件市场级返回", src.contains("showMarket) { showMarket = false }"))
    }

    // ④ 播放模式：PlayMode 四模式 + controller apply。
    @Test
    fun `播放模式四档与Media3应用`() {
        val src = read("online/OnlinePlaybackBridge.kt")
        assertTrue("顺序", src.contains("SEQUENTIAL"))
        assertTrue("随机", src.contains("SHUFFLE(true"))
        assertTrue("单曲", src.contains("SINGLE(false, Player.REPEAT_MODE_ONE)"))
        assertTrue("循环", src.contains("LOOP(false, Player.REPEAT_MODE_ALL)"))
        assertTrue("shuffle 须应用到 controller", src.contains("controller.shuffleModeEnabled = request.mode.shuffle"))
        assertTrue("repeat 须应用到 controller", src.contains("controller.repeatMode = request.mode.repeat"))
    }

    // ⑤ 在线歌词：NowPlayingLyricsRepository 须有在线分支 + 时间轴解析。
    @Test
    fun `在线歌词接入`() {
        val src = read("playback/NowPlayingLyricsRepository.kt")
        assertTrue("须有在线歌词加载函数", src.contains("loadOnlineLyrics"))
        assertTrue("须通过 SourceRegistry 反查", src.contains("SourceRegistry.get(sourceId)"))
        assertTrue("须解析时间戳歌词", src.contains("parseOnlineLyricLine"))
        assertTrue("在线歌词优先于内嵌", src.indexOf("loadOnlineLyrics(mediaItem)") < src.indexOf("loadEmbeddedLyrics(appContext, mediaItem)"))
    }

    // ⑥ 卡片式 UI：搜索框 + 结果都在卡片内。
    @Test
    fun `卡片式搜索UI`() {
        val cards = File(root, "online/ui/OnlineCards.kt").readText()
        assertTrue("须有搜索卡片", cards.contains("fun OnlineSearchCard"))
        assertTrue("须有曲目卡片", cards.contains("fun OnlineTrackCard"))
        assertTrue("卡片须圆角", cards.contains("RoundedCornerShape(12.dp)"))
        val detail = read("online/ui/PlatformDetailPage.kt")
        assertTrue("详情页须用 OnlineSearchCard", detail.contains("OnlineSearchCard("))
        assertTrue("搜索结果须用 OnlineTrackCard", detail.contains("OnlineTrackCard("))
    }

    // ⑦ 底栏固定项：收藏夹切换栏。
    @Test
    fun `底栏收藏夹切换栏`() {
        val src = read("online/ui/OnlineLoginAndCollection.kt")
        assertTrue("须有兄弟收藏夹状态", src.contains("siblings"))
        assertTrue("须加载 playlists 供切换", src.contains("source.playlists(0)"))
        assertTrue("须有切换回调", src.contains("onSwitchCollection"))
    }

    // ⑧ 关于移入设置卡片：More 入口删除 + 设置卡片 + 可嵌入内容。
    @Test
    fun `关于移入设置卡片`() {
        val more = read("ui/more/SmartisanMoreRootPage.kt")
        assertFalse("More 页不得再有关于入口", more.contains("onShortcutClick(SettingsSecondaryPage.About)"))
        val pages = read("ui/settings/SettingsPages.kt")
        assertTrue("设置主页须有关于卡片", pages.contains("SettingsSection(R.string.update_about_group)"))
        // [审计整改] 关于区调用已加 onSponsorClick 参数并改全限定名；判据改为匹配调用本身，
        // 校验"设置主页须调用 AboutSectionRows 展示关于内容"，强度不变。
        assertTrue("须调用 AboutSectionRows", pages.contains("AboutSectionRows(onSponsorClick"))
        val updater = read("updater/UpdateSettingsPage.kt")
        assertTrue("须有可嵌入的关于内容", updater.contains("fun AboutSectionRows"))
    }

    // ⑨ 平台图标重绘：6 个平台图标存在且被映射。
    @Test
    fun `平台图标重绘`() {
        val dir = File("src/main/res/drawable")
        for (name in listOf("bilibili", "netease", "applemusic", "kugou", "youtube", "spotube")) {
            assertTrue("缺图标 online_icon_${name}_normal.xml", File(dir, "online_icon_${name}_normal.xml").exists())
        }
        // [V156] 平台列表页改为原生源/插件源分组展示，图标不再在列表行内渲染（沿用标准白卡行）。
        // 图标映射统一收敛到 OnlineDock.platformIconFor（selector）供底栏固定项使用，此处只验其存在。
        val dock = read("online/OnlineDock.kt")
        assertTrue("图标映射统一走 platformIconFor", dock.contains("iconRes = platformIconFor(source.sourceId)"))
    }
}
