package com.smartisan.music.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V156·第二批真机反馈整改] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 用户反馈：①未播放时列表底部留小播放栏空白；②小播放栏盖住在线歌曲操作菜单；
 * ③收藏夹弹窗是谷歌原生风格且打开时不勾选当前所在夹；④在线搜索栏原生风格；
 * ⑤一堆弹窗全是安卓原生格式；⑥只有 Lazer 插件源、找不到原生源安装入口。
 */
class V156ContractTest {
    private fun read(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()

    // ---- ① 列表铺满：在线列表页不得写死 61dp 底部占位 ----
    @Test
    fun `在线列表不再写死小播放栏底部占位`() {
        val platform = read("online/ui/OnlinePlatformPage.kt")
        val detail = read("online/ui/CollectionDetailPage.kt")
        assertFalse("OnlinePlatformPage 不得写死 realtabcontent 底部占位",
            platform.contains(".padding(bottom = dimensionResource(R.dimen.realtabcontent_margin_bottom))"))
        assertFalse("CollectionDetailPage 不得写死 realtabcontent 底部占位",
            detail.contains(".padding(bottom = dimensionResource(R.dimen.realtabcontent_margin_bottom))"))
        assertTrue("须注明列表铺满理由", platform.contains("V156·列表铺满"))
    }

    // ---- ② 菜单遮挡：在线浮层改独立 Dialog 窗口 ----
    @Test
    fun `在线浮层改独立Dialog窗口不再被小播放栏盖住`() {
        val fav = read("online/ui/FavoriteManagerSheet.kt")
        val login = read("online/ui/OnlineLoginAndCollection.kt")
        val edit = read("online/ui/CollectionEditSheet.kt")
        assertTrue("收藏夹面板须用 SmartisanModal 独立窗口", fav.contains("SmartisanModal("))
        assertFalse("收藏夹面板不得再用 ModalBottomSheet", fav.contains("ModalBottomSheet("))
        assertTrue("登录面板须用 SmartisanModal", login.contains("SmartisanModal("))
        assertTrue("编辑收藏夹须用 SmartisanModal", edit.contains("SmartisanModal("))
    }

    // ---- ③ 收藏夹默认勾选：B站 favoriteState 双口径 + App 风格勾选框 ----
    @Test
    fun `收藏夹默认勾选与App风格`() {
        val bili = read("online/bilibili/BiliSource.kt")
        val fav = read("online/ui/FavoriteManagerSheet.kt")
        assertTrue("favoriteState 须同时收 mlid(id)", bili.contains("f.optLong(\"id\")"))
        assertTrue("favoriteState 须同时收 media_id", bili.contains("f.optLong(\"media_id\")"))
        assertTrue("勾选框须用 App 现成 check_box_selector", fav.contains("R.drawable.check_box_selector"))
        assertTrue("勾选框须传 checked 状态", fav.contains("check_box_selector, checked = isChecked"))
        assertTrue("收藏夹列表行须用标准列表背景", fav.contains("themedListRowBackground("))
        assertFalse("不得再用 Material Checkbox", fav.contains("Checkbox("))
    }

    // ---- ④ 搜索栏复用现成 SearchField ----
    @Test
    fun `在线搜索栏复用App现成SearchField`() {
        val cards = read("online/ui/OnlineCards.kt")
        assertTrue("OnlineSearchCard 须复用 SearchField", cards.contains("ui.search.SearchField("))
        assertFalse("不得再用 Material 紫色 Button", cards.contains("Button("))
        assertFalse("不得再自造 BasicTextField 搜索框", cards.contains("BasicTextField("))
    }

    // ---- ⑤ 弹窗风格：在线模块无 Material3 原生控件 ----
    @Test
    fun `在线模块弹窗控件全部App风格`() {
        val files = listOf(
            "online/ui/FavoriteManagerSheet.kt",
            "online/ui/OnlineLoginAndCollection.kt",
            "online/ui/OnlineAccountsSection.kt",
            "online/ui/CollectionEditSheet.kt",
            "online/ui/OnlinePlatformPage.kt",
        ).map { read(it) }
        val all = files.joinToString("\n")
        assertFalse("不得有 ModalBottomSheet", all.contains("ModalBottomSheet("))
        assertFalse("不得有 Material AlertDialog", all.contains("material3.AlertDialog("))
        assertFalse("不得有 Material FilterChip", all.contains("FilterChip("))
        assertFalse("不得有 Material TextButton", all.contains("TextButton("))
        assertTrue("须有 App 确认框", read("online/ui/OnlineConfirmDialog.kt").contains("SmartisanModal("))
        assertTrue("须有 App 胶囊选择组件", read("online/ui/OnlineChoiceChip.kt").contains("selector_small_btn_filter_middle"))
    }

    // ---- ⑥ 原生源/插件源分组 + 原生源入口 ----
    @Test
    fun `原生源与插件源分组且补原生源入口`() {
        val registry = read("online/SourceRegistry.kt")
        val page = read("online/ui/OnlineMusicPage.kt")
        assertTrue("SourceRegistry 须暴露原生源判断", registry.contains("fun isNativeSource("))
        assertTrue("平台列表须分原生源组", page.contains("原生源 · 本项目 GitHub 仓库"))
        assertTrue("平台列表须分插件源组", page.contains("插件源 · Lazer 社区市场"))
        assertTrue("须有原生源仓库入口", page.contains("原生源仓库（GitHub）"))
        // [V161] 卡片式 RowShape 连卡已改平铺 OnlinePlatformRow（用户要列表式 UI）。
        assertTrue("分组行须用平铺 OnlinePlatformRow", page.contains("OnlinePlatformRow("))
        assertTrue("不得再用 RowShape.at 连卡", !page.contains("RowShape.at("))
    }
}
