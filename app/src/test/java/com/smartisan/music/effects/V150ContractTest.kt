package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * [V150·扫码/搜索报错根治 + 插件开关 + 同名去重] 源码级契约测试。
 * 只验源码关键判据没被回退，不等同真机效果（真机需各平台账号 + 回传）。
 */
class V150ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()
    private val bili = read("java/com/smartisan/music/online/bilibili/BiliSource.kt")
    private val netease = read("java/com/smartisan/music/online/netease/NeteaseSource.kt")
    private val runtime = read("java/com/smartisan/music/online/plugin/PluginRuntime.kt")
    private val pluginSource = read("java/com/smartisan/music/online/plugin/PluginSource.kt")
    private val registry = read("java/com/smartisan/music/online/SourceRegistry.kt")
    private val accounts = read("java/com/smartisan/music/online/ui/OnlineAccountsSection.kt")
    private val settings = read("java/com/smartisan/music/ui/settings/SettingsPages.kt")

    // ① B站搜索 -400：签名失效族触发 salt 刷新重试 + 必备参数。
    @Test
    fun `B站搜索400根治`() {
        assertTrue("须有签名失效重试", bili.contains("isSignRelatedError"))
        assertTrue("-400 须纳入失效族", bili.contains("\"-400\""))
        assertTrue("须 invalidate 后重试", bili.contains("BiliWbiSigner.invalidate()\n            return signedGetOnce"))
        assertTrue("search/type 须带 web_location", bili.contains("web_location") && bili.contains("333.1142"))
        assertTrue("B站页码须从 1 起", bili.contains("(page + 1).toString()"))
    }

    // ② 网易扫码 HTML：补 Referer + HTML 识别友好提示。
    @Test
    fun `网易扫码HTML根治`() {
        assertTrue("qrKey 须带 Referer", netease.contains("referer = \"\$BASE/\""))
        assertTrue("须识别 DOCTYPE HTML", netease.contains("startsWith(\"<!DOCTYPE\""))
        assertTrue("须给友好提示", netease.contains("网易返回了网页而非数据"))
    }

    // ③ 酷狗扫码返回值非法：nil/标量容错 + 多字段取 key。
    @Test
    fun `酷狗扫码返回值容错`() {
        assertTrue("nil 返回须转空 map", runtime.contains("OnlineResult.Success(emptyMap())"))
        assertTrue("标量须包装进 value", runtime.contains("mapOf(\"value\" to fromLuaAny(result))"))
        assertTrue("qrKey 须从 value 兜底", pluginSource.contains("data[\"value\"]"))
        // [V153] 旧断言"插件未实现扫码登录"已作废：插件其实实现了扫码，真实问题是
        // qrCheck 只读 status 文本、漏了 Lazer 标量状态码（803/800）。文案改为更准确的
        // "未取到二维码…请用 Cookie 登录"，并新增标量码映射（见 V153ContractTest）。
        assertTrue("须给 Cookie 登录提示", pluginSource.contains("请用 Cookie 登录"))
    }

    // ④ 同名去重 + 原生优先：避免「两个哔哩哔哩」。
    @Test
    fun `同名去重原生优先`() {
        assertTrue("须有平台归一函数", registry.contains("platformKeyOf"))
        assertTrue("须识别原生源", registry.contains("isNative"))
        assertTrue("原生优先规则", registry.contains("hasNative && !incomingNative"))
        assertTrue("同平台须去重", registry.contains("platformKeyOf(existing) == key"))
    }

    // ⑤ 插件管理 UI：启用/停用/卸载入口 + 字符串资源。
    @Test
    fun `插件开关UI`() {
        assertTrue("须有插件管理区", accounts.contains("fun OnlinePluginManageSection"))
        assertTrue("须写回启用状态", accounts.contains("PluginManager.setEnabled"))
        assertTrue("停用须反注册", accounts.contains("SourceRegistry.unregister"))
        assertTrue("启用须重新注册", accounts.contains("PluginSource.create"))
        assertTrue("须有卸载确认", accounts.contains("AlertDialog"))
        assertTrue("设置页须接入", settings.contains("OnlinePluginManageSection"))
        assertTrue("字符串资源须存在", File("src/main/res/values/strings.xml").readText().contains("name=\"online_plugin_manage\""))
    }
}
