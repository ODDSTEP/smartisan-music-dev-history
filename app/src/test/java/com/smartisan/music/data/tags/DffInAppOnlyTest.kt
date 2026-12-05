package com.smartisan.music.data.tags

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [1.4.45·DFF编辑保存] 锁死「哪些容器只能应用内保存标签」判据。
 *
 * 真机日志实证：DFF 文件调 jaudiotagger 的 `getTagOrCreateDefault()` 抛
 * `Unable to create default tag for this file format`。判据一旦放宽（把可写格式误判应用内）
 * 会让用户以为改了文件其实没改；一旦收紧（DFF 误判可写）会再次崩溃。故用单测锁死。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DffInAppOnlyTest {

    @Test
    fun `DFF系列判应用内保存`() {
        assertTrue(SongTagEditor.needsInAppOnly("03.烟花易冷.dff"))
        assertTrue(SongTagEditor.needsInAppOnly("album.DSD"))
        assertTrue(SongTagEditor.needsInAppOnly("/storage/emulated/0/DSD/04.花海.dst"))
        // 大小写不敏感
        assertTrue(SongTagEditor.needsInAppOnly("track.DfF"))
    }

    @Test
    fun `jaudiotagger可写格式不判应用内`() {
        // DSF 有 DsfFileWriter + Dsf.createDefaultTag()，可写回文件本体
        assertFalse(SongTagEditor.needsInAppOnly("歌.dsf"))
        assertFalse(SongTagEditor.needsInAppOnly("song.mp3"))
        assertFalse(SongTagEditor.needsInAppOnly("song.flac"))
        assertFalse(SongTagEditor.needsInAppOnly("song.m4a"))
        assertFalse(SongTagEditor.needsInAppOnly("song.wav"))
    }

    @Test
    fun `空值与无扩展名安全返回false`() {
        assertFalse(SongTagEditor.needsInAppOnly(null))
        assertFalse(SongTagEditor.needsInAppOnly(""))
        assertFalse(SongTagEditor.needsInAppOnly("no_extension"))
    }
}
