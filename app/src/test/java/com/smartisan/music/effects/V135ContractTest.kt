package com.smartisan.music.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [1.4.35·真机反馈全量整改] 源码级防回归契约测试。
 *
 * 注意：本测试只验证"改动的结构与方向没被回退"，**不等同于真机效果验收**。
 * 用户可见效果（开关是否真变色/混音听感/音量/进度/动画/桌面图标）必须以真机为准，
 * 见 `锤子音乐-v1.4.35-验收清单`。每个断言尽量锚到"最终可见量的取色/写入端"，
 * 而不是仅断言字段存在（AGENTS.md 护栏③）。
 */
class V135ContractTest {
    private val root = File("src/main/java/com/smartisan/music")
    private fun read(rel: String): String = File(root, rel).readText()

    // ① 播放栏按钮莫奈化：真正独立，取色源必须脱离莫奈主开关闸门 currentThemePalette。
    @Test
    fun `播放栏按钮莫奈化取色源脱离主开关`() {
        val c = read("ui/library/SmartisanLibraryComponents.kt")
        assertTrue("按钮染色须用不吃主开关的 activePalette", c.contains("if (playbackButtonMonet) activePalette()"))
        assertFalse("不得再用 currentThemePalette(strictAccent=true) 染色按钮",
            c.contains("if (playbackButtonMonet) currentThemePalette(strictAccent = true)"))
    }

    // ③ 更多页设置组：背景莫奈化生效时也进主题态分支，且列表背景取色用 activePalette。
    @Test
    fun `更多页设置组响应背景莫奈化`() {
        val more = read("ui/more/SmartisanMoreRootPage.kt")
        assertTrue("进主题态分支须看背景莫奈化", more.contains("currentThemePalette() == null && !monetBackgroundEnabled()"))
        assertTrue("须传 respectBackgroundMonet", more.contains("respectBackgroundMonet = true"))
        val acc = read("ui/theme/ThemeAccents.kt")
        // [1.4.36] 放行逻辑已内化到函数里全局生效（不再靠调用点传 respectBackgroundMonet），
        // 断言更新为新实现：彩色+只开背景莫奈化时 palette 走 activePalette。
        assertTrue("themedListRowBackground 全局放行须用 activePalette 兜底",
            acc.contains("if (monetBackgroundEnabled()) activePalette() else null"))
    }

    // ④ 编辑态选中行灰字：脱离主开关，用 activePalette().onPrimaryContainer。
    @Test
    fun `编辑态选中行灰字脱离主开关`() {
        val lib = read("ui/library/SmartisanLibraryComponents.kt")
        assertTrue("歌曲/列表灰字用 activePalette", lib.contains("activePalette().onPrimaryContainer"))
        val song = read("ui/songs/SmartisanSongRow.kt")
        assertTrue("歌曲行灰字用 activePalette", song.contains("activePalette().onPrimaryContainer"))
    }

    // ⑤ 眼睛连点：每次点击先 cancel 旧协程，只最后一次落库（三页）。
    @Test
    fun `眼睛连点写库终态只取最后一次`() {
        for (f in listOf("ui/songs/SmartisanSongRow.kt", "ui/library/SmartisanAlbumCollection.kt", "ui/folder/FolderPage.kt")) {
            val s = read(f)
            assertTrue("$f 须 cancel 旧动画协程", s.contains("eyeJob?.cancel()"))
        }
    }

    // ② 专辑残影：sharedBounds 只在布局切换时启用，隐藏收起不挂。
    @Test
    fun `专辑隐藏补位不挂sharedBounds`() {
        val a = read("ui/library/SmartisanAlbumCollection.kt")
        assertTrue("sharedBounds 须受 isRunning 门控", a.contains("if (!modeTransition.isRunning) return Modifier"))
    }

    // ⑮ 专辑网格白框：垫底扣掉封面 padding，不再铺满格子露白边。
    @Test
    fun `专辑网格垫底不露白框`() {
        val a = read("ui/library/SmartisanAlbumCollection.kt")
        assertTrue("垫底须扣掉 gridview_padding 再铺 surface_card",
            a.contains(".padding(dimensionResource(R.dimen.gridview_padding))") &&
                a.contains(".background(colorResource(R.color.surface_card))"))
    }

    // ⑨ 零损失闸门：去掉会话前提，假独占期也拦。
    @Test
    fun `零损失假独占期也拦`() {
        val s = read("data/settings/UsbZeroLossStore.kt")
        assertTrue("闸门不得再要求 sessionActiveFlow", !s.contains("enabled && UsbVolume.sessionActiveFlow.value"))
        assertTrue("未验证一律拦", s.contains("if (enabled && unverified &&"))
    }

    // ⑩ L3 验证：测试音未播完不得确认；试音时长加长。
    @Test
    fun `L3验证不得空点通过`() {
        val p = read("playback/UsbVolumeProbe.kt")
        assertTrue("confirmL3 须校验 AWAIT_CONFIRM", p.contains("if (prev != L3State.AWAIT_CONFIRM)"))
        assertTrue("试音时长须加长", p.contains("TONE_SECONDS = 6"))
    }

    // ⑪ 硬件音量模式：未验证不得走 HARDWARE 满档。
    @Test
    fun `硬件音量未验证回退数字`() {
        val v = read("playback/UsbVolume.kt")
        assertTrue("走 HARDWARE 须验证过", v.contains("hardwareTrusted = hardwareSupported && hardwareVerifiedForZeroLoss()"))
    }

    // ⑫⑬ 进度条：UAC 超时补发 seekTo、切歌连同 mediaId 重置门。
    @Test
    fun `进度条UAC超时补发与切歌归零`() {
        val scr = read("ui/playback/PlaybackScreen.kt")
        assertTrue("UAC 超时补发 seekTo", scr.contains("超时补发 seekTo"))
        assertTrue("切歌 reseat 带 mediaId", scr.contains("positionGate.reseat(0L, mediaItem?.mediaId)"))
        val gate = read("ui/playback/PositionGate.kt")
        assertTrue("PositionGate 须有带 mediaId 的 reseat", gate.contains("fun reseat(value: Long, mediaId: String?)"))
    }

    // ⑭ 通知栏播放键：焦点恢复不依赖 playWhenReady（死代码修复）。
    @Test
    fun `通知焦点恢复不依赖playWhenReady`() {
        // [审计整改·阶段三#15] 焦点恢复方法体迁至 PlaybackFocusDelegate，判据随迁（强度不变）。
        val svc = read("playback/PlaybackFocusDelegate.kt")
        // [1.4.36] marker 注释更新为新版本标记；断言恢复判据不含 p.playWhenReady。
        val marker = svc.indexOf("[1.4.36·第11点修复]")
        assertTrue("须有 1.4.36 焦点恢复修复", marker >= 0)
        val block = svc.substring(marker, marker + 1600)
        assertTrue("恢复条件不得含 p.playWhenReady", !block.contains("p.playWhenReady &&"))
        assertTrue("须以通知play时间戳为真值", block.contains("notificationPlayRequestedAtMs == requestToken"))
    }

    // ⑭ 智能过渡自动切歌无声：真混音分支恢复 player.volume。
    @Test
    fun `自动切歌真混音分支恢复音量`() {
        val smc = read("playback/SmartCrossfadeController.kt")
        assertTrue("须有恢复音量方法", smc.contains("private fun restoreVolumeIfNeeded"))
        assertTrue("两个真混音 return 分支都须恢复", smc.contains("restoreVolumeIfNeeded(player, \"autoTransitionRealMix\")"))
    }

    // ⑧ 空白区加深弹窗：点开关按钮也要弹（挂进真实回调）。
    @Test
    fun `空白区加深点开关也弹窗`() {
        val c = read("ui/settings/ColorThemeSettingsPage.kt")
        assertTrue("开关真实回调须设 descText", c.contains("if (text != null) descText = text"))
    }

    // ⑦ 图标：桌面走普通 PNG，无自适应 mask 裁切。
    @Test
    fun `桌面图标去掉自适应mask`() {
        val res = File("src/main/res")
        assertFalse("不得再有 mipmap-anydpi-v26 自适应图标定义",
            File(res, "mipmap-anydpi-v26/ic_launcher_modern.xml").exists())
        assertTrue("须有普通 PNG 现代图标", File(res, "mipmap-xxxhdpi/ic_launcher_modern.png").exists())
    }

    // ⑥ 打包脚本：签名校验闸门。
    @Test
    fun `打包脚本有签名校验闸门`() {
        val f = File("package_release.sh").takeIf { it.exists() } ?: File("../package_release.sh")
        val sh = f.readText()
        assertTrue("须拒绝 debug 签名", sh.contains("Android Debug"))
        assertTrue("须确认正式签名", sh.contains("Chuizi"))
    }
}
