package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V163·真机反馈根治] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 真机日志 melodify-logs-20261205-143240.zip：用户已装 1.4.53/117，
 * B站仍报「流请求 HTTP 403」「取 cid 失败 HTTP 412」，且反馈：
 *  ① 播的跟点的不一样  ② 延迟高  ③ 点其他首乱变化/很久才反应  ④ 加入队列后队列里没有。
 * ①②⑨ 根因是播放桥架构缺陷（与取流成败无关）：
 *  - 错歌：旧 play() 用原始 startIndex 定位，失败曲目被跳过后 mediaItems 收缩 → 起点错位。
 *  - 延迟：逐首串行取流，N 首 = N×往返。
 *  - 乱变化：多次点击并发重入，多个 play() 抢 setMediaItems。
 *  - 不入队：addNext() 取流失败直接 return，队列看不到在线曲目。
 * UI 三项：诊断卡片重排到「插件管理」与「关于」之间；转码缓存迁入关于卡片；
 *         诊断卡片新增「日志缓存」行（蓝字显示大小 + 二次确认清除）。
 */
class V163ContractTest {
    // 测试 JVM 工作目录为 app 模块根。
    private fun readMain(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()
    private fun readRoot(rel: String): String = File(".", rel).readText()

    private val bridge: String get() = readMain("online/OnlinePlaybackBridge.kt")
    private val settings: String get() = readMain("ui/settings/SettingsPages.kt")
    private val about: String get() = readMain("updater/UpdateSettingsPage.kt")
    private val appLog: String get() = readMain("diagnostics/AppLog.kt")

    // ---------- B站播放四宗罪 ----------

    @Test
    fun `错歌根治_起播点按成功项原索引映射`() {
        // [V166 架构升级] V163 的 indexOfFirst 映射被真机证明是表因——被点曲目在并发批次里
        // 失败被跳过后 map 仍顺延播了别的歌。V166 改为「被点曲目独占取流+恒占队首 index0」。
        // 断言随真相源更新（V163 的 Prepared.originalIndex 仍用于其余曲目并发补队，保留）。
        assertTrue("须保留原始索引 Prepared.originalIndex（其余曲目补队用）",
            bridge.contains("originalIndex"))
        assertTrue("V166 起播点须恒为 0",
            bridge.contains("controller.setMediaItems(items, 0, 0L)"))
        assertTrue("V166 被点曲目须独占取流",
            bridge.contains("val targetItem = prepareItem("))
        // [V167] 失败即整批停止翻车（在线队列起播=0），改为顺延其它可播曲目 + onNotice 明确通知。
        assertTrue("V167 被点曲目失败须顺延且明确通知",
            bridge.contains("onNotice?.invoke") && bridge.contains("已为你播放其它可播曲目"))
    }

    @Test
    fun `延迟根治_并发限流取流`() {
        assertTrue("须有并发协程 async", bridge.contains("async(Dispatchers.IO)"))
        assertTrue("须 awaitAll 汇总并发结果", bridge.contains("awaitAll()"))
        assertTrue("须并发限流避免打爆B站接口", bridge.contains("Semaphore(4)"))
        assertTrue("须 withPermit 限流", bridge.contains("withPermit"))
    }

    @Test
    fun `乱变化根治_playEpoch去重过期请求`() {
        assertTrue("须有单调递增 epoch", bridge.contains("playEpoch"))
        assertTrue("取流完成后须校验 epoch 一致性", bridge.contains("epoch != playEpoch.get()"))
        assertTrue("过期请求须整批丢弃不碰controller", bridge.contains("过期播放请求丢弃"))
    }

    @Test
    fun `队列可见根治_addNext先插占位项`() {
        assertTrue("addNext 须先插占位项保证即时可见",
            bridge.contains("controller.addMediaItems(insertAt, listOf(buildPlaceholderMediaItem(track)))"))
        assertTrue("占位项须后台替换为真实项", bridge.contains("controller.replaceMediaItem"))
        assertTrue("失败须保留占位而非直接 return",
            bridge.contains("播放时再加载音源"))
    }

    // ---------- UI 三项 ----------

    @Test
    fun `诊断卡片重排到插件管理与关于之间`() {
        val diag = settings.indexOf("SettingsSection(R.string.settings_section_diagnostics)")
        val plugin = settings.indexOf("SettingsSection(R.string.online_plugin_manage)")
        val about = settings.indexOf("SettingsSection(R.string.update_about_group)")
        assertTrue("诊断卡片须在设置根页", diag > 0 && plugin > 0 && about > 0)
        assertTrue("诊断卡片须排在插件管理之后", diag > plugin)
        assertTrue("诊断卡片须排在关于之前", diag < about)
    }

    @Test
    fun `转码缓存项迁入关于卡片`() {
        assertTrue("关于卡片 AboutSectionRows 须含转码缓存行",
            about.contains("R.string.transcode_cache"))
        assertTrue("关于卡片须有转码缓存清理确认", about.contains("transcode_cache_clear_confirm"))
        assertTrue("诊断卡片不得再含转码缓存项",
            !settings.contains("R.string.transcode_cache"))
        // [V170] 新增「联系开发者」；「支持开发者」可被用户永久关闭，rowCount 随两件事变化。
        assertTrue("关于卡片行数须含转码缓存+赞助行+联系开发者（V170 常规7行/关闭赞助后6行）",
            about.contains("val rowCount = 6 + 1 + (if (available != null) 2 else 0) - (if (sponsorHidden) 1 else 0)"))
        assertTrue("关于卡片须含联系开发者行", about.contains("R.string.contact_developer"))
    }

    @Test
    fun `日志缓存行显示大小且二次确认清除`() {
        assertTrue("诊断卡片须含日志缓存行", settings.contains("R.string.log_cache"))
        assertTrue("日志缓存行须显示动态大小",
            settings.contains("Formatter.formatShortFileSize(context, logCacheSize)"))
        assertTrue("日志缓存行须二次确认", settings.contains("R.string.log_cache_clear_confirm"))
        assertTrue("确认后须调用 clearLogs", settings.contains("AppLog.clearLogs()"))
    }

    @Test
    fun `AppLog须提供日志大小与清理能力`() {
        assertTrue("须有 logsSizeBytes 统计日志占用", appLog.contains("fun logsSizeBytes()"))
        assertTrue("须有 clearLogs 清空日志", appLog.contains("fun clearLogs()"))
        assertTrue("清理后须重置 writtenToday 否则日志静默失效",
            appLog.contains("writtenToday.set(0)"))
    }

    @Test
    fun `中英文字符串齐备`() {
        val zh = readRoot("src/main/res/values/music_strings.xml")
        val en = readRoot("src/main/res/values-en/music_strings.xml")
        for (name in listOf("log_cache", "log_cache_clear_confirm", "log_cache_cleared")) {
            assertTrue("中文缺 $name", zh.contains("name=\"$name\""))
            assertTrue("英文缺 $name", en.contains("name=\"$name\""))
        }
    }
}
