package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * [1.4.47·在线音乐 UI 返工 + 三个功能 bug 根治] 源码级契约测试。
 * 只验源码关键判据没被回退，不等同真机效果（真机需 B站账号 + 切后台回传）。
 *
 * 用户实证来源：截图 5 张（图1收藏夹空/图2只默认夹/图3导航栏固定项/图4-5设置页灰字）
 */
class V149ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()
    private val bili = read("java/com/smartisan/music/online/bilibili/BiliSource.kt")
    private val dock = read("java/com/smartisan/music/online/OnlineDock.kt")
    private val settings = read("java/com/smartisan/music/ui/settings/SettingsPages.kt")
    // [审计整改] SettingsPages 拆分后，SettingsSwitchRow 定义迁入 SettingsComponents.kt，
    // 判据随定义迁移；校验目标仍是"设置页开关行支持动态标题"，判据强度不变。
    private val settingsComponents = read("java/com/smartisan/music/ui/settings/SettingsComponents.kt")
    private val accounts = read("java/com/smartisan/music/online/ui/OnlineAccountsSection.kt")
    private val about = read("java/com/smartisan/music/updater/UpdateSettingsPage.kt")
    private val detail = read("java/com/smartisan/music/online/ui/CollectionDetailPage.kt")

    // ① 搜索修复：data.result 是数组，不能再当 JSONObject 取。
    @Test
    fun `搜索数组解析修复`() {
        assertTrue("须把 data.result 当数组取", bili.contains("data.optJSONArray(\"result\")"))
        assertTrue("不得再有旧的错误写法", !bili.contains("data.optJSONObject(\"result\") ?: return"))
    }

    // ② 夹内空修复：ps 上限 20（旧的 40 被 B站拒）。
    @Test
    fun `夹内ps上限修复`() {
        assertTrue("resource/list 须 ps=20", bili.contains("ps=20&keyword="))
        assertFalse("不得再用 ps=40", bili.contains("ps=40"))
    }

    // ③ 只显示默认夹修复：用 id(mlid) 字段 + 去重。
    // [V152·需求变更] 用户明确不要「收藏的别人的收藏夹」，collected/list 已移除；
    // 此处改为断言不再调用它，并由 V152 契约测试锁定。
    @Test
    fun `收藏夹全量拉取修复`() {
        assertTrue("须用 id(mlid) 字段", bili.contains("optLong(\"id\")"))
        assertFalse("V152 起不得再拉收藏的收藏夹", bili.contains("folder/collected/list"))
        assertTrue("须去重", bili.contains("seenIds.add"))
        assertTrue("created/list-all 须带 type=2", bili.contains("created/list-all?up_mid=\$mid&type=2"))
    }

    // ④ 图标 selector：底栏选中态红/常态灰，与 tabbar 同构。
    @Test
    fun `图标selector对齐底栏`() {
        val res = File("src/main/res/drawable")
        for (p in listOf("bilibili", "netease", "applemusic", "kugou", "spotube", "youtube")) {
            assertTrue("$p 须有 selector", File(res, "online_icon_${p}_selector.xml").exists())
            assertTrue("$p selector 须引用 down 态",
                File(res, "online_icon_${p}_selector.xml").readText().contains("state_selected=\"true\""))
        }
        assertTrue("platformIconFor 须返回 selector", dock.contains("online_icon_bilibili_selector"))
    }

    // ⑤ 导航栏固定项：在线平台开关进卡片，不在导航编辑器 chips。
    @Test
    fun `在线平台开关进导航栏固定项卡片`() {
        assertTrue("导航栏固定项页须读源注册表", settings.contains("SourceRegistry.sources.collectAsState"))
        assertTrue("须读固定项存储", settings.contains("OnlineDockStore(dockContext)"))
        assertTrue("开关须写回 dockStore", settings.contains("dockStore.setDocked(next)"))
        assertTrue("平台名用动态标题", settings.contains("titleText = com.smartisan.music.online.platformShortLabel"))
        assertTrue("SettingsSwitchRow 须支持动态标题", settingsComponents.contains("titleText: String? = null"))
    }

    // ⑥ 设置页卡片式 UI：账号行/关于行用白底+阴影（非裸行）。
    // [V152·标准返工] 账号行改复用 SettingsRow/RowShape，阴影由 RowShape 统一定义，
    // 源码不再显式写 smartisanShadowBackground；由 V152 契约测试锁定标准组件复用。
    @Test
    fun `设置页卡片式UI`() {
        assertTrue("账号行须用标准 RowShape", accounts.contains("RowShape.at("))
        assertTrue("账号行须用标准 SettingsRow", accounts.contains("SettingsRow("))
        assertTrue("关于行须用卡片阴影背景", about.contains("smartisanShadowBackground("))
        assertTrue("关于行须用 group_list_item_bg", about.contains("group_list_item_bg_top"))
    }

    // ⑦ 播放栏复用：收藏夹详情直接用 LibraryPlayActions，不自己重绘。
    @Test
    fun `播放栏复用现成组件`() {
        assertTrue("须调用 LibraryPlayActions", detail.contains("LibraryPlayActions("))
        assertFalse("不得再有自绘 OnlinePlayActions", detail.contains("fun OnlinePlayActions"))
        assertFalse("不得再有自绘 OnlineRedAction", detail.contains("fun OnlineRedAction"))
    }
}
