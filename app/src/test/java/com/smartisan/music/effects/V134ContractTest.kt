package com.smartisan.music.effects

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [1.4.34·台账全量整改] 源码级契约测试（防回归）。
 *
 * 注意：本测试只验证"改动的结构与方向没被回退"，**不等同于真机效果验收**。
 * 用户可见效果（噪音/音量/混音听感/动画/置灰）必须以真机验证为准，见验收清单。
 */
class V134ContractTest {
    private val root = File("src/main/java/com/smartisan/music")

    private fun read(rel: String): String = File(root, rel).readText()

    @Test
    fun `第1点 假阳性DAC闸门从L2收紧到L3`() {
        val vol = read("playback/UsbVolume.kt")
        // VERIFIED 只由 L3 试音赋值，不再由 level>=2（L2 写回读）放行。
        assertTrue("hardwareVerification 必须认 L3", vol.contains("UsbVolumeProbe.isL3Verified()"))
        assertTrue("VERIFIED 分支不能再用 level>=2", !vol.contains("level >= 2 ||"))
        val store = read("data/settings/UsbZeroLossStore.kt")
        assertTrue("零损失闸门需保留 L3 复核", store.contains("isL3Verified()"))
    }

    @Test
    fun `第14点 手动切歌去掉3秒淡出 且 seek后校正bytesRead激活真混音`() {
        val smc = read("playback/SmartCrossfadeController.kt")
        assertTrue("手动切歌应即时切+淡入", smc.contains("XFD ev=skip-fast"))
        val bass = read("playback/BassPcmDataSource.kt")
        assertTrue("seek 后须校正 bytesRead", bass.contains("bytesRead = (sec *"))
    }

    @Test
    fun `第8点 进度条超时用目标非后端旧值 且切歌UI归零`() {
        val scr = read("ui/playback/PlaybackScreen.kt")
        // [1.4.35] 超时锚点改为 when 优先级：transcodeTarget → dragTarget → reported；
        // 并新增 UAC 独占路径超时补发 seekTo。断言新版结构（旧断言的 if 单分支已移除）。
        assertTrue("超时锚点优先用拖动目标而非后端旧值", scr.contains("dragTarget >= 0L -> dragTarget"))
        assertTrue("UAC 路径超时补发 seekTo", scr.contains("1.4.35(UAC) 超时补发 seekTo"))
        assertTrue("切歌时 livePositionMs 归零", scr.contains("livePositionMs = 0L"))
    }

    @Test
    fun `队列清空批量删除替代逐首删`() {
        val page = read("ui/playback/PlaybackPage.kt")
        assertTrue("须一次批量删除", page.contains("removeMediaItems(fromIndex, itemCount)"))
        assertTrue("不得再逐首 removeMediaItem", !page.contains("upcomingIndexes.forEach"))
    }

    @Test
    fun `通知播放键焦点丢失有延迟恢复`() {
        val svc = read("playback/PlaybackService.kt")
        assertTrue("须记录通知 play 时刻", svc.contains("notificationPlayRequestedAtMs"))
        assertTrue("须处理 AUDIO_FOCUS_LOSS", svc.contains("PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS"))
    }

    @Test
    fun `更多页设置组四项走莫奈背景`() {
        val more = read("ui/more/SmartisanMoreRootPage.kt")
        assertTrue("ShortcutRow 须用 themedListRowBackground", more.contains("Modifier.themedListRowBackground("))
    }

    @Test
    fun `v34 莫奈新开关默认关且完全独立`() {
        val store = read("data/settings/MonetStore.kt")
        assertTrue("新开关字段默认关", store.contains("_playbackButtonMonetEnabled = MutableStateFlow(false)"))
        assertTrue("删掉主关自动关背景联动", !store.contains("「莫奈取色」关闭 → 「背景莫奈化」自动关闭"))
    }

    @Test
    fun `v34 眼睛连点无吞点击门槛`() {
        val song = read("ui/songs/SmartisanSongRow.kt")
        assertTrue("眼睛目标以 pendingHidden 取反", song.contains("val base = pendingHidden ?: displayedHidden"))
        val swipe = read("ui/songs/SmartisanSwipeDeleteRow.kt")
        assertTrue("SwipeRow 去掉 pendingHidden 禁用门槛", !swipe.contains("enabled = openKey == key && pendingHidden == null"))
    }

    @Test
    fun `v34 专辑分界线align到底部边界且网格垫不透明底`() {
        val album = read("ui/library/SmartisanAlbumCollection.kt")
        assertTrue("分界线 align BottomCenter", album.contains("HiddenRunDivider("))
        assertTrue("网格卡垫不透明 surface_card", album.contains("background(colorResource(R.color.surface_card))"))
    }

    @Test
    fun `v34 选中行灰字自适应变色`() {
        val lib = read("ui/library/SmartisanLibraryComponents.kt")
        assertTrue("选中行副标题用 onPrimaryContainer", lib.contains("currentThemePalette()?.onPrimaryContainer"))
        val song = read("ui/songs/SmartisanSongRow.kt")
        assertTrue("歌曲行选中态换次级文字色", song.contains("val secondaryTextColor"))
    }
}
