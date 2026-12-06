package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V153·真机反馈整改] 契约测试：锁定源码判据，不等同真机效果。
 * 覆盖：①关于/在线列表置灰根因 ②登出二次确认 ③点击播放错误回传
 * ④菜单遮挡 ⑤列表式UI复用 ⑥搜索框复用 ⑦扫码状态码 ⑧图标重绘 ⑨双播放器预览交接。
 */
class V153ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()

    @Test
    fun `关于卡片不再把pressed误当enabled导致置灰`() {
        val src = read("java/com/smartisan/music/updater/UpdateSettingsPage.kt")
        assertTrue(
            "文字色须 enabled=true",
            src.contains("smartisanStateColor(R.color.setting_item_text_colorlist, true, pressed)"),
        )
        assertTrue(
            "值色须 enabled=true",
            src.contains("smartisanStateColor(R.color.blue_btn_text_color_selector, true, pressed)"),
        )
        assertTrue("不得再有 pressed 当第2参的置灰写法", !src.contains("text_colorlist, pressed, false"))
    }

    @Test
    fun `在线平台列表复用标准列表行背景`() {
        val src = read("java/com/smartisan/music/online/ui/OnlineComponents.kt")
        assertTrue("OnlineRow 须用 themedListRowBackground", src.contains(".themedListRowBackground(pressed = pressed"))
        assertTrue(
            "在线列表文字须 enabled=true",
            src.contains("setting_item_text_colorlist, true, pressed"),
        )
    }

    @Test
    fun `收藏夹列表去掉自造淡蓝圆角卡片`() {
        val src = read("java/com/smartisan/music/online/ui/OnlinePlatformPage.kt")
        val row = src.substringAfter("private fun CollectionRow", "")
        assertTrue("收藏夹行须用标准列表行背景", row.contains(".themedListRowBackground(pressed = pressed)"))
        assertTrue("不得再有自造圆角卡片背景", !row.contains("RoundedCornerShape"))
    }

    @Test
    fun `在线账号登出有二次确认`() {
        val src = read("java/com/smartisan/music/online/ui/OnlineAccountsSection.kt")
        assertTrue("须有 confirmLogout 状态", src.contains("confirmLogout"))
        assertTrue("整行点击不能直连 logout", !src.contains("smartisanClick(if (loggedIn) {\n                    {\n                        scope.launch {\n                            source.logout()"))
        // [V156] Material AlertDialog 改 App 现成 OnlineConfirmDialog（独立窗口，不被小播放栏遮挡）。
        assertTrue("须有退出确认弹窗", src.contains("OnlineConfirmDialog("))
        assertTrue("确认文案须含退出登录", src.contains("确定退出"))
    }

    @Test
    fun `在线播放错误不再静默吞掉`() {
        val src = read("java/com/smartisan/music/online/ui/OnlineLoginAndCollection.kt")
        assertTrue("playTracks 须返回 OnlineResult", src.contains("): OnlineResult<Int> {"))
        assertTrue("controller 空须返回错误而非静默 return", src.contains("return OnlineResult.Error(\"播放器未就绪"))
        assertTrue("不得再有空 controller 直接 return", !src.contains("if (controller == null) return\n"))
    }

    @Test
    fun `收藏夹点击播放有失败提示`() {
        val src = read("java/com/smartisan/music/online/ui/CollectionDetailPage.kt")
        assertTrue("单曲点击须回传失败提示", src.contains("播放失败：\${r.reason}"))
        assertTrue("点击须有正在解析提示", src.contains("正在解析播放地址"))
    }

    @Test
    fun `在线三点菜单zIndex抬高不再被挡`() {
        val src = read("java/com/smartisan/music/online/ui/CollectionDetailPage.kt")
        val overlay = src.substringAfter("TrackActionsOverlay(", "")
        assertTrue("菜单须 fillMaxSize + zIndex", overlay.contains("Modifier.fillMaxSize().zIndex(6f)"))
    }

    @Test
    fun `收藏夹搜索框复用现成胶囊SearchField`() {
        val src = read("java/com/smartisan/music/online/ui/CollectionDetailPage.kt")
        assertTrue("须用现成 SearchField", src.contains("com.smartisan.music.ui.search.SearchField("))
        assertTrue("不得再手搓 M3 TextField", !src.contains("androidx.compose.material3.TextField("))
        val global = read("java/com/smartisan/music/ui/search/GlobalSearchScreen.kt")
        assertTrue("SearchField 须提为 internal", global.contains("internal fun SearchField("))
    }

    @Test
    fun `插件扫码状态码映射修复`() {
        val src = read("java/com/smartisan/music/online/plugin/PluginSource.kt")
        val qr = src.substringAfter("override suspend fun qrCheck", "")
            .substringBefore("override suspend fun search")
        assertTrue("须识别 Lazer 803 成功码", qr.contains("numeric == 803"))
        assertTrue("须识别 800 过期码", qr.contains("numeric == 800"))
        assertTrue("不得再只读 status 文本", !qr.contains("when (map[\"status\"]?.toString())"))
        val key = src.substringAfter("override suspend fun qrKey", "").substringBefore("override suspend fun qrCheck")
        assertTrue("qrKey 空时提示须更准确", key.contains("未取到二维码"))
        assertTrue("qrUrl 须回退 key 作二维码内容", key.contains("url.ifEmpty { key }"))
    }

    @Test
    fun `二维码生成失败有明确引导`() {
        val src = read("java/com/smartisan/music/online/ui/OnlineLoginAndCollection.kt")
        assertTrue("二维码生成失败须提示", src.contains("二维码生成失败，请用 Cookie 登录"))
        assertTrue("qrContent 空须回退 qrUrl", src.contains("r.data.qrContent.ifEmpty { r.data.qrUrl }"))
    }

    @Test
    fun `六个平台图标按官方logo重绘`() {
        val bili = read("res/drawable/online_icon_bilibili_normal.xml")
        assertTrue("B站图标须含天线+电视", bili.contains("天线") && bili.contains("电视"))
        val netease = read("res/drawable/online_icon_netease_normal.xml")
        assertTrue("网易图标须为官方LOGO白色区域实心轮廓+evenOdd", netease.contains("白色区域") && netease.contains("evenOdd"))
        val apple = read("res/drawable/online_icon_applemusic_normal.xml")
        assertTrue("Apple Music 须为双音符", apple.contains("双") && apple.contains("音符"))
        val spotify = read("res/drawable/online_icon_spotube_normal.xml")
        assertTrue("Spotify 须为声波", spotify.contains("声波"))
        val kugou = read("res/drawable/online_icon_kugou_normal.xml")
        assertTrue("酷狗图标须为实心圆盘挖空K", kugou.contains("实心圆盘") && kugou.contains("K") && kugou.contains("evenOdd"))
        val youtube = read("res/drawable/online_icon_youtube_normal.xml")
        assertTrue("YouTube 须为实心圆角矩形挖空三角", youtube.contains("实心") && youtube.contains("三角") && youtube.contains("evenOdd"))
        // 底栏同款灰/红
        assertTrue("常态灰", bili.contains("#D0D0D0"))
        assertTrue(
            "选中红",
            read("res/drawable/online_icon_bilibili_down.xml").contains("#F4455D"),
        )
    }

    @Test
    fun `双播放器预览交接机制存在`() {
        val ctrl = read("java/com/smartisan/music/playback/ScratchSoundController.kt")
        assertTrue("须有自由滑行标志", ctrl.contains("private var freewheel"))
        assertTrue("须有落点交接保持方法", ctrl.contains("fun holdPreviewForHandoff"))
        assertTrue("空闲归零须跳过 freewheel", ctrl.contains("if (scratchActive && !freewheel)"))
        val screen = read("java/com/smartisan/music/ui/playback/PlaybackScreen.kt")
        assertTrue("须有交接状态", screen.contains("previewHandoffActive"))
        assertTrue("READY 时须停预览交接", screen.contains("双播放器预览交接完成"))
        assertTrue("须有交接超时兜底", screen.contains("PreviewHandoffTimeoutMs"))
        assertTrue("打碟落点须启动交接", screen.contains("holdPreviewForHandoff(handoffUri, positionMs)"))
        assertTrue("进度条落点须启动交接", screen.contains("holdPreviewForHandoff(scratchSourceUri, positionMs)"))
    }
}
