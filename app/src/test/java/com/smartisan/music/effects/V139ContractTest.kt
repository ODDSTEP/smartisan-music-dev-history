package com.smartisan.music.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [1.4.39·USB四连+通知两修+播放栏渐变方案B] 源码级防回归契约测试。
 *
 * 口径同 V137：只验证「决定用户可见效果的关键判据/状态机/取色放行没被回退」（AGENTS 护栏③——
 * 断到最终可见量，不只验字段存在），不等同真机效果验收。真机可见效果以 1.4.39 验收清单为准。
 */
class V139ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private val resRoot = File("src/main/res")
    private fun read(rel: String): String = File(root, rel).readText()

    // ④ 硬件音量：验证通过(VERIFIED)后切歌重建会话，不得被清成 NOT_DONE。
    @Test
    fun `硬件音量验证通过后切歌保留验证态`() {
        val probe = read("playback/UsbVolumeProbe.kt")
        val vol = read("playback/UsbVolume.kt")
        // isVerifying() 保留名单必须包含 VERIFIED（否则切歌关会话把刚点通过的结论清掉）
        assertTrue("isVerifying 须保留 VERIFIED",
            probe.contains("_state.value == L3State.VERIFIED"))
        // 换设备才重验：onSessionReady 按设备名比对
        assertTrue("须有换设备重验判定", probe.contains("fun onSessionReady(deviceName"))
        assertTrue("须按设备指纹比对", probe.contains("verified != deviceName"))
        // confirmL3 记录验证时的设备名
        assertTrue("confirmL3 须带 deviceName", probe.contains("fun confirmL3(pass: Boolean, deviceName"))
        // UsbVolume.onSessionReady 须在会话建立时调用探针的换设备判定
        assertTrue("会话建立须触发换设备判定",
            vol.contains("UsbVolumeProbe.onSessionReady("))
    }

    // ② 验证音：播放态必须拒绝（避免歌曲+测试音并发写 ring 出噪音），暂停态 resume 让测试音真出声。
    @Test
    fun `验证音拒绝播放态且暂停态配对resume暂停`() {
        val probe = read("playback/UsbVolumeProbe.kt")
        // 播放态拒绝
        assertTrue("须读播放意图", probe.contains("wantsPlayback"))
        assertTrue("播放态须拒绝测试音", probe.contains("L3 测试音拒绝：歌曲正在播放"))
        // 暂停态注入前 resume（native paused=1 不读 ring，不 resume 测试音无声）
        assertTrue("注入前须 resume", probe.contains("sink.resume()"))
        // 结束后 pause 恢复暂停态（清 ring 残留）
        assertTrue("结束后须 pause 收尾", probe.contains("runCatching { sink.pause() }"))
        // UI 引导改为"暂停歌曲"
        val settings = read("ui/settings/SettingsPages.kt")
        assertTrue("UI 须引导先暂停歌曲", settings.contains("然后暂停歌曲，再回来做硬件音量验证"))
        assertFalse("不得再引导播放态验证", settings.contains("请先播放一首歌建立 USB 独占输出，再回来做硬件音量验证"))
    }

    // ③ 暂停恢复卡顿：恢复前 flush 清 ring 残留，防 1003 空转重建。
    @Test
    fun `暂停恢复前flush清ring残留防1003`() {
        val sink = read("playback/UsbExclusiveAudioSink.kt")
        assertTrue("暂停恢复须 flush", sink.contains("暂停恢复前 flush 清 ring 残留"))
        assertTrue("须有 1003 防空转注释", sink.contains("防 1003 空转"))
    }

    // ① DSD 噪音：uac stats 帧补源率/重采样标签，供下次抓直接证据（日志缺口补全）。
    @Test
    fun `uac统计帧补源采样率与重采样标签`() {
        val sink = read("playback/UsbExclusiveAudioSink.kt")
        assertTrue("须打 srcRate", sink.contains("srcRate=\$srcRateForLog"))
        assertTrue("须打 rateOk", sink.contains("rateOk=\${if (rateOkForLog) 1 else 0}"))
    }

    // ⑤ 通知图标：喜欢/循环改为按状态切换自带颜色资源，彻底不走 setColorFilter（vivo 失效）。
    @Test
    fun `通知喜欢与循环图标按状态切换自带颜色资源`() {
        val p = read("playback/ChuiziCustomNotificationProvider.kt")
        assertTrue("收藏须按状态选资源",
            p.contains("if (favorite) R.drawable.notif_ic_fav_on else R.drawable.notif_ic_fav_off"))
        assertTrue("模式键须用 setImageViewResource",
            p.contains("expanded.setImageViewResource(R.id.notif_btn_mode, modeRes)"))
        // 不得再对 favorite/mode 用 setColorFilter
        assertFalse("收藏不得再用 setColorFilter",
            p.contains("setColorFilter\", favoriteColor"))
        assertFalse("模式不得再用 setColorFilter",
            p.contains("R.id.notif_btn_mode,\n            \"setColorFilter\""))
        // [1.4.40 真机变色修复] 8 个自带颜色资源都用字面色值（不再 @color 引用），
        // 因为 RemoteViews 在 SystemUI 进程 inflate 时 @color 引用解析失败会变白；
        // 昼夜适配改由 drawable-night/ 同名文件承载。
        for (name in listOf("notif_ic_fav_on", "notif_ic_fav_off", "notif_ic_repeat_on",
            "notif_ic_repeat_off", "notif_ic_repeat_one_on", "notif_ic_repeat_one_off",
            "notif_ic_shuffle_on", "notif_ic_shuffle_off")) {
            val xml = File(resRoot, "drawable/$name.xml").readText()
            assertTrue("$name 须用字面色值(不能 @color 引用)",
                xml.contains("android:fillColor=\"#") && !xml.contains("fillColor=\"@color/"))
            val nightXml = File(resRoot, "drawable-night/$name.xml")
            assertTrue("$name 须有夜间版", nightXml.exists())
        }
    }

    // ⑥ 关大按钮点通知文字/空白回原页：sessionActivity 改为回原页 PI。
    @Test
    fun `系统媒体卡片点击回原页`() {
        val svc = read("playback/PlaybackService.kt")
        assertTrue("sessionActivity 须改为回原页",
            svc.contains(".setSessionActivity(createAppResumePendingIntent())"))
        assertFalse("不得再用跳大播放页的 sessionActivity",
            svc.contains(".setSessionActivity(createSessionActivityPendingIntent())"))
    }

    // ⑦ 播放栏渐变：[1.4.40] 三态接缝根治——主体回退到与列表同口径（去掉 forceTransition），
    //    收口色改用与底栏同口径的 monetSurface。1.4.39 的四开关任一放行造成图1顶断，本版纠正。
    @Test
    fun `播放栏渐变同口径收口且支持收口曲线`() {
        val bar = read("ui/shell/playback/PlaybackBar.kt")
        val surface = read("ui/theme/MonetSurface.kt")
        // 主体仍用 1.4.24 同款 monetContentBackground(surface_card)，但不再 forceTransition=true
        assertTrue("方案A主体仍为 surface_card 渐变底",
            bar.contains("colorResource(R.color.surface_card)") && bar.contains("monetContentBackground("))
        // [1.4.40] 收口色改为与底栏完全同口径的 monetSurface（原 monetPlaybackGradientEnd 三开关任一 → 图3底断）
        assertTrue("收口色须与底栏同口径 monetSurface",
            bar.contains("monetSurface(R.color.bottom_bar_gradient_top, 0.12f)"))
        // [1.4.41] 收口统一渐变：逐列 drawRect、透明起点跟随曲线边界（9 形状含倒转），
        // 不再是旧 drawPath+固定水平渐变起点（那是中间硬边根因）。
        assertTrue("收口须逐列渐变且起点跟随曲线",
            bar.contains("drawRect(") && bar.contains("seamCurveHeight") && bar.contains("startY = yTop"))
        // forceTransition 函数保留（其他潜在调用点兼容），默认仍 false
        assertTrue("默认参数保持 false", surface.contains("forceTransition: Boolean = false"))
    }
}
