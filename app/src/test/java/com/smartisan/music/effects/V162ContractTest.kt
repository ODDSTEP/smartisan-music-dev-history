package com.smartisan.music.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V162·解析软件包根治] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 真机日志 melodify-logs-20261205-141749.zip 铁证：
 * 14:17:36.318 拉起系统安装器 update-ChuiziMusic-1.4.53.apk (18073405 bytes，完整)，
 * 14:17:36.519 SecurityException：
 *   "The authority cn.chuizi.music.update_fileprovider does not match the one of
 *    the contentProvider: cn.chuizi.music.logfileprovider"
 * 根因=App 声明了三个同为 androidx.core.content.FileProvider 的实例（不同 authority），
 * 系统安装器打开安装 URI 时把 update_fileprovider 路由到 logfileprovider → 校验失败 →
 * 系统读不到 APK → "解析软件包时出现问题"。
 * 根治=合并为全 App 唯一 FileProvider（.fileprovider），三处代码统一引用同一 authority。
 */
class V162ContractTest {
    private fun read(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()
    // 测试 JVM 工作目录为 app 模块根，故相对路径不带 app/ 前缀。
    private fun readRoot(rel: String): String = File(".", rel).readText()

    @Test
    fun `Manifest只保留一个FileProvider`() {
        val manifest = readRoot("src/main/AndroidManifest.xml")
        val providerNodes = Regex("""<\s*provider\b""").findAll(manifest).count()
        assertEquals("Manifest 应只剩 1 个 provider 节点（含 startup 则另计），FileProvider 类实例须唯一",
            1, Regex("""android:name="androidx\.core\.content\.FileProvider"""").findAll(manifest).count())
        assertTrue("须使用统一 authority .fileprovider", manifest.contains("\${applicationId}.fileprovider"))
        assertTrue("须指向合并后的 shared_file_paths", manifest.contains("@xml/shared_file_paths"))
    }

    @Test
    fun `Manifest不得再声明旧的三个独立authority`() {
        val manifest = readRoot("src/main/AndroidManifest.xml")
        // 断言 android:authorities 行里不再有旧 authority（注释里保留根因说明是允许的，故只匹配 authorities 属性行）
        val authorityLines = manifest.lines().filter { it.contains("android:authorities=") }
        assertTrue("authorities 属性行不得含 logfileprovider",
            authorityLines.none { it.contains("logfileprovider") })
        assertTrue("authorities 属性行不得含 diagnostics_fileprovider",
            authorityLines.none { it.contains("diagnostics_fileprovider") })
        assertTrue("authorities 属性行不得含 update_fileprovider",
            authorityLines.none { it.contains("update_fileprovider") })
    }

    @Test
    fun `安装器须用统一authority后缀`() {
        val installer = read("updater/UpdateInstaller.kt")
        assertTrue("AUTHORITY_SUFFIX 须为 .fileprovider",
            installer.contains("AUTHORITY_SUFFIX = \".fileprovider\""))
        assertTrue("不得再有 .update_fileprovider 作为生效值",
            !installer.contains("AUTHORITY_SUFFIX = \".update_fileprovider\""))
        assertTrue("须有 V162 根治注释", installer.contains("V162·解析软件包根治"))
    }

    @Test
    fun `日志导出须用统一authority`() {
        val exporter = read("diagnostics/LogExporter.kt")
        assertTrue("日志导出须用 .fileprovider",
            exporter.contains("FileProvider.getUriForFile(context, \"\${context.packageName}.fileprovider\", zip)"))
        assertTrue("不得再用 .logfileprovider 作为生效调用",
            !exporter.contains("\${context.packageName}.logfileprovider\""))
    }

    @Test
    fun `合并paths须覆盖三类目录且旧xml已删`() {
        val shared = readRoot("src/main/res/xml/shared_file_paths.xml")
        assertTrue("须覆盖 cache 根（日志zip/诊断/update APK）", shared.contains("""cache-path"""))
        assertTrue("须覆盖 files/logs（应用日志）", shared.contains("""files-path"""))
        assertTrue("旧 log_file_paths.xml 须删除", !File("src/main/res/xml/log_file_paths.xml").exists())
        assertTrue("旧 diagnostics_file_paths.xml 须删除", !File("src/main/res/xml/diagnostics_file_paths.xml").exists())
        assertTrue("旧 update_file_paths.xml 须删除", !File("src/main/res/xml/update_file_paths.xml").exists())
    }
}
