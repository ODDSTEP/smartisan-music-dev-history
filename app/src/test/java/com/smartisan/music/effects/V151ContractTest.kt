package com.smartisan.music.effects

import com.smartisan.music.online.plugin.PluginMarket
import com.smartisan.music.updater.UpdateDownloader
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V151·下载内容合法性闸门] 契约测试。
 *
 * 根治真机"解析软件包时出现问题"：下载到 HTML 错误页/截断文件被当 APK 送进安装器。
 * 两处闸门：UpdateDownloader.validateApk（应用更新）+ PluginMarket.isZipBytes（插件市场）。
 * 纯函数可单测，不等同真机效果。
 */
class V151ContractTest {
    private fun read(rel: String): String = File("src/main/", rel).readText()

    @Test
    fun `更新器有APK合法性闸门且在安装前调用`() {
        val src = read("java/com/smartisan/music/updater/UpdateDownloader.kt")
        assertTrue("须有 validateApk 闸门", src.contains("fun validateApk"))
        assertTrue("须校验 ZIP 魔数", src.contains("0x50.toByte()") && src.contains("0x4B.toByte()"))
        assertTrue("须校验声明大小", src.contains("declaredSize") && src.contains("下载不完整"))
        assertTrue("下载后须调用 validateApk", src.contains("validateApk(dest, asset.size)"))
        assertTrue("非法内容须删除文件", src.contains("dest.delete()"))
        // 非 APK 错误提示须明确，便于用户识别不是包的问题
        assertTrue("须给明确错误提示", src.contains("下载到的不是安装包"))
    }

    @Test
    fun `插件下载有ZIP魔数闸门且识别HTML错误页`() {
        val src = read("java/com/smartisan/music/online/plugin/PluginMarket.kt")
        assertTrue("须有 isZipBytes 纯函数", src.contains("fun isZipBytes"))
        assertTrue("下载后须校验字节", src.contains("if (!isZipBytes(bytes))"))
        assertTrue("非 ZIP 须判下载失败", src.contains("插件下载内容非 ZIP"))
        // 安装流程仍在 SHA 校验之后，保持原有纵深防御
        assertTrue("保留 SHA256 校验", src.contains("SHA256 不匹配"))
    }

    @Test
    fun `validateApk识别真ZIP魔数`() {
        val dir = kotlin.io.path.createTempDirectory("v151apk").toFile()
        val apk = File(dir, "app.apk")
        // 标准 APK = ZIP，头 4 字节 50 4B 03 04，后面补一点内容
        apk.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x00, 0x00, 0x00))
        val r = UpdateDownloader.validateApk(apk, apk.length())
        assertTrue("真 ZIP 魔数应通过: $r", r is UpdateDownloader.ApkValidity.Ok)
    }

    @Test
    fun `validateApk拒绝HTML错误页`() {
        val dir = kotlin.io.path.createTempDirectory("v151html").toFile()
        val fake = File(dir, "fake.apk")
        fake.writeText("<!DOCTYPE html><html>302 Found</html>")
        val r = UpdateDownloader.validateApk(fake, fake.length())
        assertTrue("HTML 错误页应被拒绝: $r", r is UpdateDownloader.ApkValidity.Invalid)
        assertTrue("错误提示应说明不是安装包", (r as UpdateDownloader.ApkValidity.Invalid).reason.contains("不是安装包"))
    }

    @Test
    fun `validateApk拒绝截断文件`() {
        val dir = kotlin.io.path.createTempDirectory("v151trunc").toFile()
        val apk = File(dir, "app.apk")
        apk.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02))
        val declared = apk.length() + 1000 // 声明比实际大 => 截断
        val r = UpdateDownloader.validateApk(apk, declared)
        assertTrue("截断文件应被拒绝: $r", r is UpdateDownloader.ApkValidity.Invalid)
        assertTrue("应提示下载不完整", (r as UpdateDownloader.ApkValidity.Invalid).reason.contains("下载不完整"))
    }

    @Test
    fun `isZipBytes识别魔数并拒绝HTML`() {
        assertTrue(PluginMarket.isZipBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00)))
        assertTrue(PluginMarket.isZipBytes(byteArrayOf(0x50, 0x4B, 0x05, 0x06)))
        assertFalse(PluginMarket.isZipBytes("<html>error</html>".toByteArray()))
        assertFalse(PluginMarket.isZipBytes(byteArrayOf(0x50, 0x4B))) // 太短
    }
}
