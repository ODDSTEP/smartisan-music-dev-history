package com.smartisan.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [1.4.45] CD 音质 ALAC 无声根治单测。
 *
 * 真机实证（realme RMX3372，日志 melodify-logs-20261203-101916）：
 * Apple Music/QQ音乐无损是 44.1kHz/16bit/886kbps 的 ALAC，本机无 ALAC 解码器，
 * 旧判据只认 96kHz 高解析 → 放行 SYSTEM_DIRECT → 静默无声。
 * 同时 mp4NeedsTranscode 的 stsd 偏移错 4 字节，导致即便头部 moov 也读不到 alac 采样条目。
 */
class AlacCdQualityProbeTest {

    /** ① 码率判据：高解析 + CD 无损两档都须采信，普通 AAC 不能误伤。 */
    @Test
    fun `码率判据覆盖高解析与CD无损且不误伤AAC`() {
        with(ApeTranscoder) {
            // 高解析 ALAC（96kHz/24bit/3Mbps）— 原判据本就命中
            assertTrue(suspectAlacBySpec(96_000, 3_144_377, 24))
            assertTrue(suspectAlacBySpec(88_200, 1_600_000, 24))
            // CD 音质 ALAC（44.1kHz/16bit/886kbps）— 本次的真机漏判
            assertTrue(suspectAlacBySpec(44_100, 885_826, 16))
            assertTrue(suspectAlacBySpec(48_000, 900_000, 24))
            // 普通 AAC：44.1kHz 320kbps、48kHz 256kbps — 绝不能误伤（误伤=丢掉零缓存点开即播）
            assertFalse(suspectAlacBySpec(44_100, 320_000, 16))
            assertFalse(suspectAlacBySpec(48_000, 256_000, 16))
            // 边界：码率刚好 600kbps 不算（须严格 >600k）
            assertFalse(suspectAlacBySpec(44_100, 600_000, 16))
        }
    }

    /** ② stsd off-by-4 回归：合成 ISO-BMFF 头，alac 采样条目须被识别为需转码。 */
    @Test
    fun `合成MP4头部alac采样条目须判需转码`() {
        val head = synthMp4WithCodec("alac")
        with(ApeTranscoder) {
            assertTrue("头部 moov 的 alac 须识别（off-by-4 修复）",
                head.needsTranscodeByMagic(head.size))
        }
    }

    /** ③ 反向：mp4a（普通 AAC）须判放行，证明修复没有把 AAC 一并误伤。 */
    @Test
    fun `合成MP4头部mp4a采样条目须放行`() {
        val head = synthMp4WithCodec("mp4a")
        with(ApeTranscoder) {
            assertFalse("mp4a 普通 AAC 须放行 SYSTEM_DIRECT",
                head.needsTranscodeByMagic(head.size))
        }
    }

    /** ④ 视频轨在前（avc1）+ 音频轨 alac 在后：扫描候选须找到 alac。 */
    @Test
    fun `视频轨在前的多轨MP4仍须识别alac`() {
        val head = ByteArray(256)
        writeBe32(head, 0, 0x000000F0) // ftyp box size
        copyAscii(head, 4, "ftyp")
        // stsd box 起点 16
        writeBe32(head, 16, 0x000000C0)
        copyAscii(head, 20, "stsd")
        // version/flags(8..11) + entry_count(12..15) 留 0，entry_count 不用关心
        // 第一个采样条目 = 视频轨 avc1：size(16字节) + format
        writeBe32(head, 32, 16)
        copyAscii(head, 36, "avc1")
        // 第二个采样条目 = 音频轨 alac
        writeBe32(head, 48, 16)
        copyAscii(head, 52, "alac")
        with(ApeTranscoder) {
            assertTrue("多轨文件音频 alac 须识别", head.needsTranscodeByMagic(head.size))
        }
    }

    /**
     * 合成一个最小 ISO-BMFF 头：ftyp + stsd（含一个 audio sample entry）。
     * 布局（stsd box 起点=16）：
     *   16..19 box size | 20..23 "stsd" | 24..27 version/flags | 28..31 entry_count
     *   32..35 entry size | 36..39 entry format("alac"/"mp4a")
     * indexOfAscii("stsd") 返回 20（type 字段），修正后 formatOffset=20+16=36 → 正确读到 codec。
     */
    private fun synthMp4WithCodec(codec: String): ByteArray {
        val head = ByteArray(128)
        writeBe32(head, 0, 0x00000010) // ftyp box size
        copyAscii(head, 4, "ftyp")
        writeBe32(head, 16, 0x00000030) // stsd box size
        copyAscii(head, 20, "stsd")
        // 24..27 version/flags = 0; 28..31 entry_count = 1（不参与判定，留 0 亦可）
        writeBe32(head, 32, 16) // sample entry size
        copyAscii(head, 36, codec)
        return head
    }

    private fun writeBe32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v ushr 24).toByte()
        buf[off + 1] = (v ushr 16).toByte()
        buf[off + 2] = (v ushr 8).toByte()
        buf[off + 3] = v.toByte()
    }

    private fun copyAscii(buf: ByteArray, off: Int, s: String) {
        s.toByteArray(Charsets.US_ASCII).copyInto(buf, off)
    }
}
