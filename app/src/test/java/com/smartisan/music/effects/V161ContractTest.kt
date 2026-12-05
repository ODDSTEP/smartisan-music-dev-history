package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V161·真机反馈根治] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 用户装 v1.4.52 后仍反馈，附真机日志 melodify-logs-20261205-132138.zip。日志铁证揭示错误进化：
 * view 补 cid 成功 → playurl 拿到音频 URL → 下载流时 CDN 回 403（"跳过缓存失败曲目 (流请求 HTTP 403)"）。
 * 本测试锁定 5 项源码级根治判据：
 * ① B站流下载 403（缺 Cookie） ② 在线音乐页平铺列表式 UI ③ 原生源仓库 App 内页
 * ④ 编辑收藏夹弹窗按标准样式 ⑤ 更改收藏夹弹窗平铺 + 拖拽误触根治。
 */
class V161ContractTest {
    private fun read(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()

    // ---- ① B站流下载 403：stream 返回 headers 须带 Cookie+Origin ----
    @Test
    fun `B站音频流下载须带Cookie与Origin根治CDN403`() {
        val bili = read("online/bilibili/BiliSource.kt")
        assertTrue("stream 须有流403根治注释", bili.contains("流403根治"))
        assertTrue("headers 须带 Cookie", bili.contains("\"Cookie: \${requestCookie()}\""))
        assertTrue("headers 须带 Origin", bili.contains("\"Origin: \$REFERER\""))
        assertTrue("须有带Cookie下载的可观测日志", bili.contains("带Cookie下载"))
    }

    // ---- ② 在线音乐页平铺列表式 UI（卡片式 → 平铺）----
    @Test
    fun `在线音乐页须用平铺列表行而非卡片圆角`() {
        val page = read("online/ui/OnlineMusicPage.kt")
        assertTrue("平台行须用平铺 OnlinePlatformRow", page.contains("OnlinePlatformRow("))
        assertTrue("不得再用卡片式 SettingsRow", !page.contains("SettingsRow("))
        assertTrue("不得再用 RowShape.at", !page.contains("RowShape.at("))
        val comp = read("online/ui/OnlineComponents.kt")
        assertTrue("OnlinePlatformRow 须用平铺背景 themedListRowBackground",
            comp.contains("themedListRowBackground("))
        assertTrue("OnlinePlatformRow 须用 group_list_item_bg_mid 原厂平铺背景",
            comp.contains("group_list_item_bg_mid"))
        assertTrue("分组标题无莫奈时须回退 smartlist_header_bg 灰底",
            comp.contains("R.drawable.smartlist_header_bg"))
    }

    // ---- ③ 原生源仓库 App 内页（不再跳外部浏览器）----
    @Test
    fun `原生源仓库须在App内页列出而非跳外部浏览器`() {
        val page = read("online/ui/SourceRepoPage.kt")
        assertTrue("须有 SourceRepoPage", page.contains("fun SourceRepoPage"))
        assertTrue("须拉仓库 catalog", page.contains("PluginMarket.SOURCE_CATALOG_URL"))
        assertTrue("须解析 nativeSources", page.contains("optJSONArray(\"nativeSources\")"))
        assertTrue("须 App 内嵌 WebView", page.contains("AndroidView") && page.contains("WebView"))
        assertTrue("须如实标已内置", page.contains("已内置"))
        val music = read("online/ui/OnlineMusicPage.kt")
        assertTrue("入口须导航到 App 内页", music.contains("SourceRepoPage("))
        assertTrue("不得再 startActivity 外部浏览器跳仓库",
            !music.contains("Intent.ACTION_VIEW"))
    }

    // ---- ④ 编辑收藏夹弹窗按标准样式（search_field 而非紫色圆角）----
    @Test
    fun `编辑收藏夹文本框须对齐编辑歌曲信息弹窗样式`() {
        val sheet = read("online/ui/CollectionEditSheet.kt")
        val start = sheet.indexOf("private fun FieldBox")
        val body = sheet.substring(start, sheet.length)
        assertTrue("须用 search_field 原厂输入框背景", body.contains("R.drawable.search_field"))
        assertTrue("须 Row 横排标签+输入框", body.contains("Row(") && body.contains("Modifier.width(84.dp)"))
        assertTrue("不得再用紫色圆角 Surface", !body.contains("RoundedCornerShape"))
        assertTrue("不得再用 list_selection_background", !body.contains("list_selection_background"))
    }

    // ---- ⑤ 更改收藏夹弹窗平铺 + 拖拽误触根治 ----
    @Test
    fun `更改收藏夹弹窗须平铺满宽`() {
        val fav = read("online/ui/FavoriteManagerSheet.kt")
        assertTrue("列表 Column 不得有水平 padding",
            !fav.contains("Column(Modifier.fillMaxWidth().padding(horizontal ="))
    }

    @Test
    fun `拖拽条命中轨道不得跳转须只命中滑块`() {
        val bar = read("ui/components/SmartisanScrollbar.kt")
        assertTrue("须有拖拽误触根治注释", bar.contains("拖拽误触根治"))
        assertTrue("命中非滑块须 continue 不消费", bar.contains("if (!onThumb) continue"))
        assertTrue("须保留 onThumb 判定", bar.contains("val onThumb ="))
        assertTrue("不得再有命中轨道跳转滑块逻辑",
            !bar.contains("if (!onThumb) {"))
    }
}
