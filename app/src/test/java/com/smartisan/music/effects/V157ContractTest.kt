package com.smartisan.music.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [V157·日志定位整改] 契约测试（只锁源码判据，不等同真机效果）。
 *
 * 用户提供的真机日志（melodify-logs-20261205-010110.zip）铁证：
 * - B站收藏夹曲目全部因 HTTP 412 被跳过：playurl 裸 GET 无 WBI 签名 + 无 buvid 访客指纹 + Referer 只到主域。
 * - 平台详情页点账号直接 logout 无二次确认（设置页有），全局两处入口性质不一致。
 */
class V157ContractTest {
    private fun read(rel: String): String = File("src/main/java/com/smartisan/music", rel).readText()

    // ---- ① 登出入口全局对齐：平台详情页也走二次确认 ----
    @Test
    fun `平台详情页登出须二次确认且与设置页同款`() {
        val detail = read("online/ui/PlatformDetailPage.kt")
        val settings = read("online/ui/OnlineAccountsSection.kt")
        assertTrue("平台详情页须有 confirmLogout 状态", detail.contains("confirmLogout"))
        assertTrue("平台详情页须用 OnlineConfirmDialog", detail.contains("OnlineConfirmDialog("))
        assertTrue("登出确认文案须与设置页一致（退出后需重新扫码）",
            detail.contains("退出后需重新扫码或粘贴 Cookie 登录"))
        // onClick 只置 confirmLogout=true，真正的 logout 只在确认框 onConfirm 内（全文件恰好一处）
        assertTrue("账号行点击改为置确认状态", detail.contains("confirmLogout = true"))
        val logoutOccurrences = detail.windowed("source.logout()".length) { it == "source.logout()" }.count { it }
        assertTrue("全文件仅一处 source.logout()（在确认框 onConfirm 内）", logoutOccurrences == 1)
        assertTrue("设置页同样用 OnlineConfirmDialog", settings.contains("OnlineConfirmDialog("))
    }

    // ---- ② B站 412 根治：buvid 访客指纹 ----
    @Test
    fun `B站请求须带buvid访客指纹`() {
        val bili = read("online/bilibili/BiliSource.kt")
        assertTrue("须有访客指纹获取入口 /finger/spi", bili.contains("/x/frontend/finger/spi"))
        assertTrue("须解析 b_3 buvid3", bili.contains("b_3"))
        assertTrue("须解析 b_4 buvid4", bili.contains("b_4"))
        assertTrue("须拼 buvid3/buvid4 Cookie", bili.contains("buvid3=") && bili.contains("buvid4="))
        assertTrue("须有 ensureVisitorCookie 缓存", bili.contains("ensureVisitorCookie"))
        assertTrue("请求 Cookie 须用 requestCookie（合并访客指纹+登录态）", bili.contains("requestCookie()"))
    }

    // ---- ③ stream playurl 走 WBI 签名 + 精确 Referer ----
    @Test
    fun `playurl须走WBI签名与精确Referer`() {
        val bili = read("online/bilibili/BiliSource.kt")
        assertTrue("playurl 须走 signedGet（WBI 签名+失效重试）",
            bili.contains("signedGet(\"/x/player/playurl\""))
        assertFalse("playurl 不得再用裸 GET 拼 query", bili.contains("\"\$API/x/player/playurl?\$query\""))
        assertTrue("Referer 须精确到视频页", bili.contains("\$REFERER/video/\$bvid"))
        assertTrue("音频流下载 Referer 也须视频页级", bili.contains("Referer: \$videoReferer"))
        assertTrue("signedGetOnce 须调用 ensureVisitorCookie", bili.contains("ensureVisitorCookie()"))
    }
}
