package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V159·原生源仓库接入] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 用户诉求：在线音乐要能连自有 GitHub 仓库下载安装原生源，而非只有 Lazer 插件源。
 * 查证：源仓库 chuizi-music-sources 早已建好（4平台源 ZIP + catalog），但 App 插件市场
 * 只连 lazer.naominet.dev，且 V156 的"原生源仓库"入口误指 App 本体主仓库。
 */
class V159ContractTest {
    private fun read(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()

    // ---- ① 原生源仓库入口指向正确的源仓库（V161 起改为 App 内页，不再跳外部浏览器）----
    @Test
    fun `原生源仓库入口指向源仓库而非主仓库`() {
        val page = read("online/ui/OnlineMusicPage.kt")
        assertTrue("须定义源仓库常量", page.contains("chuizi-music-sources"))
        // [V161] 入口改为 App 内页 SourceRepoPage（不再 Uri.parse 跳外部），常量被 SourceRepoPage 复用。
        assertTrue("原生源入口须走 App 内页", page.contains("SourceRepoPage("))
        assertTrue("源仓库常量须为 chuizi-music-sources",
            page.contains("https://github.com/ODDSTEP/chuizi-music-sources"))
    }

    // ---- ② PluginMarket 支持自有源仓库 catalog ----
    @Test
    fun `PluginMarket须支持自有源仓库catalog`() {
        val market = read("online/plugin/PluginMarket.kt")
        assertTrue("须有自有 catalog URL", market.contains("SOURCE_CATALOG_URL"))
        assertTrue("catalog 须指向 chuizi-music-sources", market.contains("chuizi-music-sources/master/catalog.json"))
        assertTrue("须有 fetchFromSourceRepo", market.contains("fetchFromSourceRepo"))
        assertTrue("自有源拉取须复用 parse 保持校验一致", market.contains("val entries = parse(resp.body)"))
    }

    // ---- ③ 插件市场 UI 双源分组展示 ----
    @Test
    fun `源市场UI须分原生源与插件源两组`() {
        val ui = read("online/ui/PluginMarketPage.kt")
        assertTrue("须拉自有源", ui.contains("fetchFromSourceRepo"))
        assertTrue("须拉 Lazer 源", ui.contains("PluginMarket.fetch()"))
        // [V160·架构纠偏] 自有仓库托管的其实是 Lazer 兼容插件，不再是「原生源」标题；
        // 原生源是随 App 内置的 BiliSource/NeteaseSource，在平台列表页单独分组。
        assertTrue("须有自有仓库分组标题", ui.contains("自有仓库托管 · Lazer 兼容插件"))
        assertTrue("须有插件源分组标题", ui.contains("插件源 · Lazer 社区市场"))
        assertTrue("Lazer 组须对自有源去重", ui.contains("filterNot { it.id in sourceIds }"))
        assertTrue("两组共用安装逻辑", ui.contains("fun installEntry("))
    }

    // ---- ④ 源仓库 catalog 带 sha256（App 侧校验依据）----
    @Test
    fun `校验依赖sha256字段而非空校验`() {
        val market = read("online/plugin/PluginMarket.kt")
        assertTrue("安装校验仍读 sha256", market.contains("entry.sha256"))
        assertTrue("sha256 不匹配须拒绝安装", market.contains("SHA256 校验失败，拒绝安装"))
    }
}
