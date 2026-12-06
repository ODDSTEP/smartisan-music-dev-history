package com.smartisan.music.online.bilibili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [在线音乐·B站] BV↔AV 与收藏夹/历史资源标识契约测试。
 *
 * 这是收藏夹写操作的"安全地基"：映射错会把别的视频加入/移出收藏夹，
 * 因此必须用往返+已知样例双向锁死算法，且与 PiliPlus 的 type=2 常量对齐。
 */
class BiliIdConverterTest {

    @Test
    fun `bv2av av2bv 往返一致`() {
        listOf(170001L, 1L, 99999999L, 803000000L, 2251799813685247L).forEach { aid ->
            val bv = BiliIdConverter.av2bv(aid)
            assertEquals("aid=$aid bv=$bv 长度应为12", 12, bv.length)
            assertEquals("往返应回到 $aid", aid, BiliIdConverter.bv2av(bv))
        }
    }

    @Test
    fun `已知BV号映射官方AV号`() {
        // 基准值由 PiliPlus IdUtils 原算法实算得出：av170001 = BV17x411w7KC
        assertEquals(170001L, BiliIdConverter.bv2av("BV17x411w7KC"))
        assertEquals("BV17x411w7KC", BiliIdConverter.av2bv(170001L))
        // 大小写不敏感前缀
        assertEquals(170001L, BiliIdConverter.bv2av("bv17x411w7KC"))
        // BV1xx411c7mD 实算对应 av2（避免凭记忆写错基准）
        assertEquals(2L, BiliIdConverter.bv2av("BV1xx411c7mD"))
    }

    @Test
    fun `非法BV号返回null不猜测`() {
        assertNull(BiliIdConverter.bv2av(""))
        assertNull(BiliIdConverter.bv2av("BV1"))           // 长度不足
        assertNull(BiliIdConverter.bv2av("AV1xx411c7mD"))  // 前缀错误
        assertNull(BiliIdConverter.bv2av("BV1xx411c7m!"))  // 非法字符
    }

    @Test
    fun `收藏夹资源标识用aid冒号2绝不用bvid`() {
        val res = BiliIdConverter.favResource("BV17x411w7KC")
        assertEquals("170001:2", res)
        assertEquals(null, BiliIdConverter.favResource("bad"))
    }

    @Test
    fun `csrf从cookie提取bili_jct`() {
        val cookie = "SESSDATA=abc%2Fdef; bili_jct=deadbeef1234; DedeUserID=42; Path=/"
        assertEquals("deadbeef1234", BiliIdConverter.csrfFromCookie(cookie))
        assertEquals("", BiliIdConverter.csrfFromCookie("SESSDATA=abc"))
        assertEquals("42", BiliIdConverter.cookieField(cookie, "DedeUserID"))
    }

    // ---- 写操作参数契约（安全关键：映射错会删错用户数据，全部锁死） ----

    private val bv = "BV17x411w7KC" // = av170001

    @Test
    fun `batch-deal字段严格对齐PiliPlus`() {
        val f = BiliIdConverter.batchDealFields(bv, listOf("111", "222"), listOf("333"), "csrfX")!!
        assertEquals("170001:2", f["resources"])       // aid:2，绝不能是 bvid 或 :3
        assertEquals("111,222", f["add_media_ids"])
        assertEquals("333", f["del_media_ids"])
        assertEquals("csrfX", f["csrf"])
        assertEquals(4, f.size)
    }

    @Test
    fun `换夹字段src tar方向正确且带platform`() {
        val f = BiliIdConverter.moveFields(bv, "srcId", "dstId", "csrfX")!!
        assertEquals("srcId", f["src_media_id"])
        assertEquals("dstId", f["tar_media_id"])
        assertEquals("170001:2", f["resources"])
        assertEquals("web", f["platform"])
        assertEquals("csrfX", f["csrf"])
    }

    @Test
    fun `历史上报字段按权威文档含aid与cid且无type`() {
        // [V173] /x/v2/history/report 必传 aid + cid（识别分P），没有 type 参数；
        // 旧实现传 type=2 漏 cid → 服务端 -400，用户播放了却不进历史。
        val f = BiliIdConverter.historyReportFields(bv, "12345", "csrfX")!!
        assertEquals("170001", f["aid"])
        assertEquals("12345", f["cid"])
        assertEquals("1", f["progress"])
        assertEquals("android", f["platform"])
        assertEquals("csrfX", f["csrf"])
        assertEquals(null, f["type"])
        assertEquals(5, f.size)
    }

    @Test
    fun `心跳字段type等于3UGC且bvid cid原样`() {
        val f = BiliIdConverter.heartbeatFields(bv, "12345", 15, "csrfX")!!
        assertEquals(bv, f["bvid"])
        assertEquals("12345", f["cid"])
        assertEquals("15", f["played_time"])
        assertEquals("3", f["type"])
        assertEquals("csrfX", f["csrf"])
    }

    @Test
    fun `写操作缺csrf或缺aid一律拒绝不猜测`() {
        assertEquals(null, BiliIdConverter.batchDealFields(bv, listOf("1"), emptyList(), ""))
        assertEquals(null, BiliIdConverter.batchDealFields("bad", listOf("1"), emptyList(), "csrfX"))
        assertEquals(null, BiliIdConverter.moveFields(bv, "", "dst", "csrfX"))
        assertEquals(null, BiliIdConverter.moveFields(bv, "src", "dst", ""))
        assertEquals(null, BiliIdConverter.historyReportFields("bad", "cid", "csrfX"))
        assertEquals(null, BiliIdConverter.historyReportFields(bv, "", "csrfX")) // 缺 cid 拒绝
        assertEquals(null, BiliIdConverter.heartbeatFields(bv, "cid", 0, "csrfX"))
        assertEquals(null, BiliIdConverter.heartbeatFields(bv, "", 15, "csrfX"))
    }
}
