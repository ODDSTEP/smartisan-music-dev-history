package com.smartisan.music.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V160·真机反馈根治] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 用户装 v1.4.51（已含 WBI+buvid+Referer 三修）后仍反馈 5 项问题，附真机日志
 * melodify-logs-20261205-114543.zip。本测试锁定本轮源码级根治判据：
 * ① B站播放 -400（缺 cid） ② 选择操作菜单遮挡 ③ 底栏图标尺寸
 * ④ 关于卡片按标准重做 ⑤ 原生源/插件源架构纠偏。
 */
class V160ContractTest {
    private fun read(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()

    // ---- ① B站 playurl 补 cid（真机日志 18 首全 -400 根因）----
    @Test
    fun `B站stream须在缺cid时按bvid补取真实cid`() {
        val bili = read("online/bilibili/BiliSource.kt")
        assertTrue("stream 须解析 idCid", bili.contains("val (bvid, idCid) = parseId(track.id)"))
        assertTrue("缺 cid 须调 view 补取", bili.contains("plainGet(\"/x/web-interface/view\", \"bvid=\$bvid\")"))
        assertTrue("cid 为 0 须视为无效", bili.contains("if (c == \"0\" || c.isEmpty())"))
        assertTrue("playurl 参数须强制带 cid", bili.contains("\"bvid\" to bvid, \"cid\" to cid"))
        assertTrue("补 cid 须有可观测日志", bili.contains("view 补 cid 成功"))
    }

    // ---- ② 选择操作菜单改独立窗口（上轮漏改的 TrackActionsOverlay）----
    @Test
    fun `选择操作菜单须用独立Dialog窗口根治遮挡`() {
        val overlay = read("ui/components/TrackActionsOverlay.kt")
        assertTrue("须改用 SmartisanModal", overlay.contains("SmartisanModal(onDismiss = onDismissRequest"))
        assertTrue("须为底部弹窗", overlay.contains("bottom = true"))
        assertTrue("不得再用页面内 AnimatedSheet", !overlay.contains("SmartisanAnimatedSheet("))
        assertTrue("不可见时直接返回不占合成", overlay.contains("if (!visible) return"))
    }

    // ---- ③ 底栏图标尺寸统一 ----
    @Test
    fun `底栏本地与在线图标须统一尺寸且不得放大`() {
        val item = read("ui/shell/tabs/SmartisanBottomTabItem.kt")
        // [V171] tabbar_*.png 在 xxhdpi 为 80px = 26.7dp；V160 误用 36dp 放大 35%，用户要求恢复。
        assertTrue("图标 Image 须加固定 size",
            item.contains("Modifier.size(dimensionResource(R.dimen.bottom_bar_icon_size))"))
        assertTrue("尺寸须用底栏专用 token bottom_bar_icon_size", item.contains("bottom_bar_icon_size"))
        assertFalse("不得再用 standard_icon_size(36dp)——会把图标放大 35%",
            item.contains("Modifier.size(dimensionResource(R.dimen.standard_icon_size))"))
    }

    // ---- ④ 关于卡片按标准 SettingsRow 重做 ----
    @Test
    fun `关于卡片须复用标准SettingsRow而非自建UpdateInfoRow`() {
        val page = read("updater/UpdateSettingsPage.kt")
        // AboutSectionRows 函数体范围内须用标准组件
        // [V167] AboutSectionRows 签名加了 onSponsorClick 参数，锚点改为不带括号的精确前缀
        val start = page.indexOf("fun AboutSectionRows(")
        val end = page.indexOf("@Composable", start + 10)
        val body = page.substring(start, if (end > start) end else page.length)
        assertTrue("须复用 SettingsRow", body.contains("SettingsRow("))
        assertTrue("须复用 RowShape", body.contains("RowShape.at("))
        assertTrue("须复用 StandardRowValue", body.contains("StandardRowValue("))
        assertTrue("不得再用自建 UpdateInfoRow", !body.contains("UpdateInfoRow("))
    }

    // ---- ⑤ 原生源/插件源架构纠偏（不再把 lazer 插件冒充原生源）----
    @Test
    fun `插件市场不得把lazer插件标成原生源`() {
        val ui = read("online/ui/PluginMarketPage.kt")
        assertTrue("自有仓库组须如实标为 Lazer 兼容插件",
            ui.contains("自有仓库托管 · Lazer 兼容插件"))
        assertTrue("说明须澄清原生源是内置 Kotlin",
            ui.contains("原生源是随 App 内置"))
        assertTrue("不得再出现把插件标原生源的旧标题",
            !ui.contains("原生源 · 本项目 GitHub 仓库"))
        val market = read("online/plugin/PluginMarket.kt")
        assertTrue("日志不得再称插件为原生源",
            !market.contains("个原生源\""))
    }
}
