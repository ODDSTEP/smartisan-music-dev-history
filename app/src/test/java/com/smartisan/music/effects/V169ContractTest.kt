package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V169·B站收藏夹取流 403 根治 + 真流播 + 支付跳转] 契约测试。
 *
 * 真机日志铁证（melodify-logs-20261206-015948.zip，00:46 段）：
 *  - stream() 解析成功（view 补 cid → playurl 拿到 URL），但下载阶段 3 个 CDN 节点全 403：
 *    `upos-sz-mirrorcos` / `upos-sz-mirrorcosb` 全部「流请求 HTTP 403」→ 全部曲目被跳过。
 *  - 对照实验（5 首真实曲目 ×3 次）证明：Android UA 一律 403；
 *    **桌面 Chrome UA + 视频页 Referer** → 200/206 全成功。旧实现 v1.4.52~v1.4.56
 *    反复加 Cookie/Origin/备用节点/退避重试全无效——方向错在 UA。
 *
 * 本测试锁源码判据（不冒充真机）：
 * ① 取流返回的请求头必须用桌面 UA ② 播放桥走 http 直连（不整首下载）且登记请求头
 * ③ 转码层对 http(s) 直通并注入 DataSpec 头 ④ 支付跳转协议与包可见性声明。
 */
class V169ContractTest {
    private fun readMain(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()

    private val bili get() = readMain("online/bilibili/BiliSource.kt")
    private val bridge get() = readMain("online/OnlinePlaybackBridge.kt")
    private val transcoder get() = readMain("playback/ApeTranscoder.kt")
    private val sponsor get() = readMain("ui/settings/SponsorOverlay.kt")
    private val manifest get() = File("src/main/AndroidManifest.xml").readText()
    private val headersReg get() = readMain("online/OnlineStreamHeaders.kt")

    @Test
    fun `B站取流请求头须用桌面UA`() {
        assertTrue("须定义桌面 UA 常量", bili.contains("DESKTOP_UA"))
        assertTrue("桌面 UA 须为 Windows Chrome 形态", bili.contains("Windows NT 10.0"))
        // 取流返回的 headers 里 User-Agent 必须引用 DESKTOP_UA，而不是 DEFAULT_UA
        val seg = bili.substringAfter("track.copy(", "")
        assertTrue("取流 headers 须用桌面 UA", seg.contains("\"User-Agent: \$DESKTOP_UA\""))
        assertTrue("不得再用 DEFAULT_UA 作为流下载 UA", !seg.contains("\"User-Agent: \${OnlineHttpClient.DEFAULT_UA}\""))
    }

    @Test
    fun `播放桥须登记请求头并直连http流不整首下载`() {
        assertTrue("须有请求头注册表", headersReg.contains("object OnlineStreamHeaders"))
        assertTrue("注册表须能按 URL 取头", headersReg.contains("fun headersFor"))
        assertTrue("播放桥须登记请求头", bridge.contains("OnlineStreamHeaders.register("))
        assertTrue("mp4/aac 须直连 http（Uri.parse(url)）而非先下载",
            bridge.contains("return buildMediaItem(ready, Uri.parse(url))"))
        assertTrue("flac 须保守走缓存路径", bridge.contains("streamMime != \"audio/flac\""))
    }

    @Test
    fun `转码层须对http直通并注入请求头`() {
        val open = transcoder.substringAfter("override fun open(dataSpec: DataSpec): Long {")
            .substringBefore("val plan = FlavorDecodeFrontend.plan")
        assertTrue("http(s) 须在 plan 之前直通", open.contains("uri.scheme == \"http\"") || open.contains("uri.scheme == \"https\""))
        assertTrue("须注入 DataSpec 请求头", open.contains("setHttpRequestHeaders"))
        assertTrue("须跳过转码判定（直通上游）", open.contains("upstreamFactory.createDataSource()"))
    }

    @Test
    fun `支付跳转须用官方协议并声明包可见性`() {
        // 微信：外部 App 无法直接拉起 wxp://，改为复制链接（官方明确不支持）
        assertTrue("微信须改为复制链接", sponsor.contains("copyWechatPayLink"))
        assertTrue("须复制 wxp 链接", sponsor.contains("WECHAT_PAY_URL"))
        // 支付宝：官方 saId=10000007 + qrcode 参数
        assertTrue("支付宝须用 alipays 扫一扫协议", sponsor.contains("alipays://platformapi/startapp?saId=10000007&qrcode="))
        // Manifest 包可见性
        assertTrue("Manifest 须声明 queries", manifest.contains("<queries>"))
        assertTrue("须声明微信包", manifest.contains("com.tencent.mm"))
        assertTrue("须声明支付宝包", manifest.contains("com.eg.android.AlipayGphone"))
        assertTrue("须声明 alipays scheme", manifest.contains("android:scheme=\"alipays\""))
    }
}
