package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V166·B站播错歌/切本地后无反应根治] 契约测试。
 *
 * 真机日志铁证（melodify-logs-20261205-165522.zip）：
 * - 14:20 段 stream() 已解析出音频 URL，但下载阶段大批 403/412 →
 *   「成功=0 跳过=N」，被点曲目在并发批次里被跳过后 start=0 顺延播了别的歌。
 * - 16:52/16:54 段全是本地 WAV，切本地后再点在线无反应（引擎重建窗口命令丢失）。
 *
 * 本测试锁源码判据（不冒充真机）：
 * ① 被点曲目优先单独取流 ② 失败明确报错不静默顺延 ③ 被点曲目恒占队首 start=0
 * ④ 切引擎重建窗口未落地重发 ⑤ 流下载 403/412 退避重试 ⑥理解记忆记"分享铺满底部"设计。
 */
class V166ContractTest {
    private fun readMain(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()
    private val bridge get() = readMain("online/OnlinePlaybackBridge.kt")
    private val cache get() = readMain("online/OnlineStreamCache.kt")

    @Test
    fun `被点曲目须优先单独取流且不参与并发批次`() {
        assertTrue("须有被点曲目优先取流段", bridge.contains("被点曲目优先取流"))
        val targetSeg = bridge.substringAfter("val targetIdx =", "val items = buildList")
        assertTrue("被点曲目须单独 prepareItem（不 async）",
            targetSeg.contains("val targetItem = prepareItem("))
        assertTrue("被点曲目取流须在并发补队之前",
            bridge.indexOf("val targetItem = prepareItem(") < bridge.indexOf("restTracks.mapIndexed"))
    }

    @Test
    fun `被点曲目取流失败处理（V167已从停止改为顺延+明确通知）`() {
        // V166 原设计：失败即整批停止。V167 真机翻车（在线队列起播=0，点啥都不播）后改为
        // 顺延其它可播曲目 + onNotice 明确通知，见 V167ContractTest。此处断言演进后的源码形态。
        assertTrue("须有被点失败标志", bridge.contains("val targetFailed = targetItem == null"))
        assertTrue("失败须明确通知用户（非静默）", bridge.contains("onNotice?.invoke"))
        assertTrue("顺延打点须保留", bridge.contains("被点曲目取流失败-顺延其它"))
    }

    @Test
    fun `被点曲目须恒占队首使起点恒为零`() {
        // [V169] 起播架构升级：被点曲目单独 setMediaItems 立即起播，其余曲目后台 addMediaItems 追加。
        // 契约本身不变且更强——队首只有被点曲目、起点恒 0；补队只能 append，无法抢起点。
        assertTrue("被点曲目须单独成队并起点为 0",
            bridge.contains("controller.setMediaItems(listOf(targetItem), 0, 0L)"))
        // 精确取「后台补队」代码段（substringAfter 第二参是缺失返回值，不是结束标记，须用 indexOf 截断）
        val segStart = bridge.indexOf("// 后台补队：")
        val segEnd = bridge.indexOf("return OnlineResult.Success(1)", segStart)
        assertTrue("须能定位后台补队段", segStart >= 0 && segEnd > segStart)
        val backfill = bridge.substring(segStart, segEnd)
        assertTrue("后台补队只能 append（addMediaItems），不得再次 setMediaItems 抢队首",
            backfill.contains("addMediaItems") && !backfill.contains("setMediaItems("))
        // [V167] 被点曲目失败时由第一个成功项顶队首（顺延路径保留）。
        assertTrue("须说明队首为被点项或首个成功项",
            bridge.contains("第一个成功项顶上") || bridge.contains("被点曲目成功则恒占队首") ||
                bridge.contains("被点曲目失败 → 保持 V167 的顺延逻辑"))
    }

    @Test
    fun `切引擎重建窗口队列未落地须重发`() {
        assertTrue("须检测队列落地", bridge.contains("controller.currentMediaItem == null"))
        assertTrue("须等待重建窗口", bridge.contains("kotlinx.coroutines.delay(300L)"))
        val retrySeg = bridge.substringAfter("切引擎重建窗口", "OnlineScrobbler.attach")
        assertTrue("须重发 setMediaItems", retrySeg.contains("controller.setMediaItems(items, 0, 0L)"))
    }

    @Test
    fun `流下载须对403与412退避重试`() {
        assertTrue("须有重试次数常量", cache.contains("STREAM_RETRY_TIMES"))
        assertTrue("须有重试间隔常量", cache.contains("STREAM_RETRY_DELAY_MS"))
        assertTrue("须用 repeat 重试", cache.contains("repeat(STREAM_RETRY_TIMES)"))
        val retry = cache.substringAfter("private fun isRetryable", "private fun downloadOnce")
        assertTrue("412 须可重试", retry.contains("412"))
        assertTrue("403 须可重试", retry.contains("403"))
        assertTrue("下载须拆成单次函数供重试", cache.contains("private fun downloadOnce("))
    }

    @Test
    fun `理解记忆须记录分享铺满底部设计`() {
        val mainDoc = File("../../锤子音乐-资料中心/③给开发者看-理解记忆/锤子音乐-理解记忆（错题集+流水线+复盘主线）.md")
        assertTrue("须有自带理解记忆主文档", mainDoc.exists())
        val c = mainDoc.readText()
        assertTrue("须记录菜单铺满设计", c.contains("铺满"))
        assertTrue("须记录设计被用户认可", c.contains("分享") && c.contains("满宽底栏"))
    }
}
