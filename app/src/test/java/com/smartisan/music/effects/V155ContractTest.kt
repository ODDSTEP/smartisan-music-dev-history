package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V155·四项真机反馈整改] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 用户强烈反馈：①除 B站外二维码全失败；②在线列表 UI 没抄项目现成标准卡片行；
 * ③关于卡片被"已是最新版本"裸灰字拦腰截断；④平台图标全歪且右侧/下方被裁。
 */
class V155ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()

    // ---- ① 二维码：host.http 必须可调用（Lazer 插件用 host.http(reqSpec) 单参调用）----
    @Test
    fun `host_http可被插件直接调用`() {
        val src = read("java/com/smartisan/music/online/plugin/PluginHostApi.kt")
        assertTrue("须注册 __call 元方法让 host.http(table) 可调用", src.contains("set(\"__call\", callable)"))
        assertTrue("__call 须指向 httpRequest", src.contains("override fun call(args: LuaValue): LuaValue = httpRequest(args.arg1())"))
        assertTrue("须保留 setmetatable", src.contains("setmetatable("))
        assertTrue("兼容旧插件 get/post/request", src.contains("set(\"get\"") && src.contains("set(\"post\"") && src.contains("set(\"request\""))
    }

    @Test
    fun `qrKey失败有可观测日志带出插件原始返回`() {
        val src = read("java/com/smartisan/music/online/plugin/PluginSource.kt")
        assertTrue("qrKey 调用失败须打日志", src.contains("qrKey[\$sourceId] 调用失败"))
        assertTrue("取不到 key 须打出插件原始返回", src.contains("qrKey[\$sourceId] 未取到 key，插件原始返回"))
    }

    // ---- ② 在线列表 UI：复用设置页标准白卡行，不再自造 OnlineRow ----
    @Test
    fun `在线平台列表改用标准列表行`() {
        val src = read("java/com/smartisan/music/online/ui/OnlineMusicPage.kt")
        // [V161] 用户明确要「列表式 UI、不要卡片圆角」：平台行从卡片式 SettingsRow+RowShape
        // 改为平铺 OnlinePlatformRow（与「更多」页同款 group_list_item_bg + divider）。
        assertTrue("平台行须用平铺 OnlinePlatformRow", src.contains("OnlinePlatformRow("))
        assertTrue("不得再用卡片式 SettingsRow", !src.contains("SettingsRow("))
        assertTrue("不得再用 RowShape.at 连卡", !src.contains("RowShape.at("))
        assertTrue("右侧值须用能力摘要", src.contains("capabilitySummary(source)"))
        assertTrue("平台列表页不再用自造 OnlineRow", !src.contains("OnlineRow("))
    }

    @Test
    fun `标准蓝字值组件已提为internal供跨文件复用`() {
        val src = read("java/com/smartisan/music/online/ui/OnlineAccountsSection.kt")
        assertTrue("StandardRowValue 须为 internal", src.contains("internal fun RowScope.StandardRowValue"))
    }

    // ---- ③ 关于卡片：状态并入蓝字，不再插裸灰字劈开卡片 ----
    @Test
    fun `关于卡片状态并入蓝字且不插裸灰字`() {
        val src = read("java/com/smartisan/music/updater/UpdateSettingsPage.kt")
        assertTrue("updateLabel 须有两处并入 statusText",
            src.split("statusText.isNotEmpty() -> statusText").size - 1 >= 2)
        assertTrue("不能再有 BasicText(statusText) 裸灰字", !src.contains("BasicText(\n            statusText"))
        assertTrue("不能再有 statusText 裸块的 padding 特征", !src.contains("modifier = Modifier.padding(vertical = 6.dp),\n                )\n            }\n            // 跳过"))
    }

    // ---- ④ 图标：去 translate 偏移 + viewport 40，pathData 按 40×40 绘制不裁切 ----
    @Test
    fun `12个在用图标全部去掉偏移且视口为40`() {
        val platforms = listOf("bilibili", "netease", "applemusic", "spotube", "kugou", "youtube")
        platforms.forEach { p ->
            listOf("normal", "down").forEach { state ->
                val src = read("res/drawable/online_icon_${p}_${state}.xml")
                assertTrue("$p/$state 视口须为 40", src.contains("android:viewportWidth=\"40\"") && src.contains("android:viewportHeight=\"40\""))
                assertTrue("$p/$state 不得再有 translate 偏移", !src.contains("translateX") && !src.contains("translateY"))
                assertTrue("$p/$state 不得再有 scale 缩放", !src.contains("android:scaleX"))
                assertTrue("$p/$state 须保留 pathData", src.contains("android:pathData="))
            }
        }
    }

    @Test
    fun `无后缀死图标已清理且selector只引用normal与down`() {
        // [V172] 以前仓库里同时存在 online_icon_x.xml（无人引用）和 online_icon_x_normal/down.xml
        // （selector 实际引用），改图标时极易改错文件。死文件已删除，这里锁住「只有一套真相源」。
        listOf("bilibili", "netease", "applemusic", "spotube", "kugou", "youtube").forEach { p ->
            assertTrue(
                "$p 不得再有无人引用的无后缀图标",
                !File("src/main/res/drawable/online_icon_$p.xml").exists(),
            )
            val sel = read("res/drawable/online_icon_${p}_selector.xml")
            assertTrue("$p selector 须引用 _normal", sel.contains("@drawable/online_icon_${p}_normal"))
            assertTrue("$p selector 须引用 _down", sel.contains("@drawable/online_icon_${p}_down"))
        }
    }
}
