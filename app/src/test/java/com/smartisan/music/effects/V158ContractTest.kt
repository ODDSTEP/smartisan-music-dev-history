package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V158·日志可观测] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 用户指出：日志里没有扫码动作不是没做，而是日志根本不记——正确做法是改日志功能，
 * 而不是让用户重抓。本轮给扫码全链路（qrKey→渲染→轮询→结果）与在线入队补结构化打点。
 */
class V158ContractTest {
    private fun read(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()

    // ---- ① 扫码 UI 全链路打点 ----
    @Test
    fun `扫码UI全链路须结构化打点`() {
        val ui = read("online/ui/OnlineLoginAndCollection.kt")
        assertTrue("须引入 AppLog", ui.contains("import com.smartisan.music.diagnostics.AppLog"))
        assertTrue("发起扫码须打点", ui.contains("扫码登录发起"))
        assertTrue("qrKey 结果须打点", ui.contains("二维码key获取成功"))
        assertTrue("二维码渲染须打点", ui.contains("二维码渲染"))
        assertTrue("轮询状态须打点", ui.contains("扫码等待"))
        assertTrue("扫码成功须打点", ui.contains("扫码登录成功"))
        assertTrue("扫码失败须打点", ui.contains("二维码获取失败"))
        assertTrue("轮询出错须打点", ui.contains("扫码轮询出错"))
        // 凭据隔离：key 只记长度，不得把 key 明文写进日志
        assertTrue("key 只记长度不记明文", ui.contains("keyLen"))
    }

    // ---- ② 插件 qrKey/qrCheck 打点 ----
    @Test
    fun `插件扫码内部须打点`() {
        val src = read("online/plugin/PluginSource.kt")
        assertTrue("qrKey 成功须打点", src.contains("qrKey[") && src.contains("成功"))
        assertTrue("qrCheck 原始码须打点", src.contains("qrCheck[") && src.contains("raw="))
        assertTrue("未取到 key 仍保留详细日志", src.contains("未取到 key，插件原始返回"))
    }

    // ---- ③ B站扫码打点 ----
    @Test
    fun `B站扫码内部须打点`() {
        val bili = read("online/bilibili/BiliSource.kt")
        assertTrue("B站 qrKey 返回码须打点", bili.contains("qrKey 返回 code="))
        assertTrue("B站 qrCheck 轮询码须打点", bili.contains("qrCheck code="))
    }

    // ---- ④ 在线入队打点 ----
    @Test
    fun `在线入队须打点`() {
        val bridge = read("online/OnlinePlaybackBridge.kt")
        assertTrue("入队请求须打点", bridge.contains("在线入队请求"))
        assertTrue("取流失败跳过须打点", bridge.contains("在线入队-取流失败跳过"))
        assertTrue("取流汇总须打点", bridge.contains("在线入队-取流汇总"))
    }
}
