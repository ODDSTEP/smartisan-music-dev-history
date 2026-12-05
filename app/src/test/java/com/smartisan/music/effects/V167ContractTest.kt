package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V167·B站403/连接失败根治 + 赞助页/导航/歌词键整改] 契约测试。
 *
 * 真机日志铁证（melodify-logs-20261205-180338.zip，v1.4.55）：
 * - 25 次「流请求 HTTP 403」+ 多次「Failed to connect to *.mcdn.bilivideo.cn:8082」；
 * - 6 次「被点曲目取流失败-停止」，在线队列起播=0 → 用户点哪首都不播；
 * - V166 的 3 次重试对同一不可达节点重试无意义、且**无任何重试打点**。
 *
 * 本测试锁源码判据（不冒充真机）：
 * ① 解析并保存 backup_url 备用节点 ② 主节点失败逐个切备用节点
 * ③ 每次节点尝试都 AppLog 打点 ④ 被点曲目失败顺延其它可播曲目（不整批停止）
 * ⑤ 付款 deep-link 用二维码真值直达收款页 ⑥ 唱盘歌词键仅歌词页生效
 * ⑦ 在线导航项样式对齐且可拖拽 ⑧ 理解记忆记 V167 教训。
 */
class V167ContractTest {
    private fun readMain(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()
    private val bridge get() = readMain("online/OnlinePlaybackBridge.kt")
    private val cache get() = readMain("online/OnlineStreamCache.kt")
    private val models get() = readMain("online/OnlineModels.kt")
    private val bili get() = readMain("online/bilibili/BiliSource.kt")
    private val sponsor get() = readMain("ui/settings/SponsorOverlay.kt")

    @Test
    fun `须保存并解析B站备用CDN节点`() {
        assertTrue("OnlineTrack 须有备用流地址字段", models.contains("backupStreamUrls"))
        assertTrue("BiliSource 须解析 backup_url", bili.contains("backup_url") || bili.contains("backupUrl"))
        assertTrue("stream 返回须写入备用节点", bili.contains("backupStreamUrls = backups"))
        assertTrue("须打点备用节点数", bili.contains("备用节点="))
    }

    @Test
    fun `主节点失败须逐个切备用节点`() {
        assertTrue("须构造主+备用URL列表", cache.contains("track.backupStreamUrls.forEach"))
        assertTrue("须遍历所有节点", cache.contains("for ((nodeIdx, url) in urls.withIndex())"))
        assertTrue("须有永久失败标志避免同节点空转", cache.contains("nodePermanentFail"))
        val retry = cache.substringAfter("private fun isRetryable", "private fun downloadOnce")
        assertTrue("连接失败须可切节点", retry.contains("Failed to connect"))
    }

    @Test
    fun `每次节点尝试须打点供日志复盘`() {
        assertTrue("成功须打点节点/域名", cache.contains("流下载成功 node=") && cache.contains("host="))
        assertTrue("失败须打点节点/域名/状态", cache.contains("流下载失败 node=") && cache.contains("reason="))
        assertTrue("全失败须汇总打点", cache.contains("所有流节点失败"))
    }

    @Test
    fun `被点曲目失败须顺延其它可播曲目不得整批停止`() {
        assertTrue("须有失败标志", bridge.contains("val targetFailed = targetItem == null"))
        assertTrue("须记录顺延打点", bridge.contains("被点曲目取流失败-顺延其它"))
        assertTrue("须明确通知用户", bridge.contains("onNotice?.invoke") && bridge.contains("已为你播放其它可播曲目"))
        val itemsSeg = bridge.substringAfter("val items = buildList", "controller.setMediaItems")
        assertTrue("被点项为空时不得 add null", itemsSeg.contains("if (targetItem != null) add(targetItem)"))
        assertTrue("整批全失败才报错", itemsSeg.contains("items.isEmpty()"))
        assertTrue("错误文案须可操作", itemsSeg.contains("登录 Cookie") || itemsSeg.contains("换网络"))
    }

    @Test
    fun `付款入口须保存收款码到相册而非拉起收款页`() {
        // [V170] 赞助是「别人给开发者钱」，任何把用户带到「我的收款页」的跳转都是方向错误。
        assertTrue("微信收款码图须存在", sponsor.contains("R.drawable.sponsor_wechat_qr"))
        assertTrue("支付宝收款码图须存在", sponsor.contains("R.drawable.sponsor_alipay_qr"))
        assertTrue("须有保存到相册的实现", sponsor.contains("saveQrToGallery"))
        assertTrue("须写入系统相册（MediaStore）", sponsor.contains("MediaStore.Images.Media"))
        assertTrue("须给出扫一扫-相册的扫码路径", sponsor.contains("扫一扫"))
        assertTrue("不得再有拉起收款页/付款页的函数", !sponsor.contains("openAlipayPayment"))
        assertTrue("须有二级页面（非Dialog）", sponsor.contains("SponsorPage") || sponsor.contains("fun SponsorScreen"))
        assertTrue("须支持永久关闭该页面", sponsor.contains("setSponsorHidden"))
    }

    @Test
    fun `唱盘歌词键须仅歌词页生效`() {
        val stage = readMain("ui/playback/PlaybackTurntableStage.kt")
        val screen = readMain("ui/playback/PlaybackScreen.kt")
        assertTrue("唱盘组件须有歌词页判断", stage.contains("isLyricsPage"))
        assertTrue("图标选择须带歌词页条件", stage.contains("moreIconAsLyrics && isLyricsPage") || stage.contains("isLyricsPage && moreIconAsLyrics"))
        val clickSeg = screen.substringAfter("onMoreClick = {", "onVisualPageToggle")
        assertTrue("点击行为须带歌词页条件", clickSeg.contains("isLyricsPage") || clickSeg.contains("currentVisualPage"))
    }

    @Test
    fun `理解记忆须记V167教训`() {
        val mainDoc = File("../../锤子音乐-资料中心/③给开发者看-理解记忆/锤子音乐-理解记忆（错题集+流水线+复盘主线）.md")
        assertTrue("须有自带理解记忆主文档", mainDoc.exists())
        val c = mainDoc.readText()
        assertTrue("须记录403重试无打点教训", c.contains("V167") && c.contains("打点"))
        assertTrue("须记录backup_url教训", c.contains("backup_url"))
    }
}
