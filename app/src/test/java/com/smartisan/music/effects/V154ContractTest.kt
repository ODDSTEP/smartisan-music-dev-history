package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V154·在线更新下载可靠性] 契约测试。
 *
 * 真机反馈：App 内在线更新走 gh-proxy + 极慢网络（4.80KB/s），下载被截断却当作成功，
 * 半截 APK 进安装器 → "解析软件包时出现问题"。
 * 两处根治：
 * 1. UpdateDownloader 下载循环后核对实际字节数 == 声明长度，截断判失败；
 * 2. 更新页增加「用浏览器下载」直链入口（系统下载器支持断点续传）。
 * 纯源码判据，不等同真机效果。
 */
class V154ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()

    @Test
    fun `下载循环后有截断检测且失败时删除文件`() {
        val src = read("java/com/smartisan/music/updater/UpdateDownloader.kt")
        assertTrue("须统计实际下载字节数", src.contains("downloaded += n"))
        assertTrue("须有 expectedBytes 判据", src.contains("expectedBytes"))
        assertTrue("total 未知时用 asset.size 兜底", src.contains("if (total > 0) total else asset.size"))
        assertTrue("截断须判失败", src.contains("downloaded != expectedBytes"))
        assertTrue("截断提示须明确", src.contains("下载不完整"))
        assertTrue("截断须删除残包", src.contains("dest.delete()"))
    }

    @Test
    fun `更新页有浏览器直链下载入口`() {
        val src = read("java/com/smartisan/music/updater/UpdateSettingsPage.kt")
        assertTrue("须有 openApkDownload 辅助函数", src.contains("fun openApkDownload"))
        assertTrue("直链须用 asset.downloadUrl", src.contains("asset.downloadUrl"))
        assertTrue("两处更新入口都须接线（独立页+卡片）",
            src.contains("openApkDownload(context, available?.bestApk(supportedAbis()))").let { it }
                && src.split("openApkDownload(context, available?.bestApk(supportedAbis()))").size - 1 >= 2)
        assertTrue("卡片行数须为直链行留位", src.contains("if (available != null) 2 else 0"))
    }

    @Test
    fun `字符串资源有浏览器下载入口文案`() {
        val s = read("res/values/strings.xml")
        assertTrue("须有 update_browser_download 文案", s.contains("update_browser_download"))
    }

    @Test
    fun `原有三道闸门未被削弱`() {
        val src = read("java/com/smartisan/music/updater/UpdateDownloader.kt")
        assertTrue("保留魔数校验", src.contains("0x50.toByte()") && src.contains("0x4B.toByte()"))
        assertTrue("保留声明大小校验", src.contains("declaredSize"))
        assertTrue("保留 SHA-256 校验", src.contains("sha256(dest)"))
        assertTrue("保留 validateApk 调用", src.contains("validateApk(dest, asset.size)"))
    }
}
