package com.smartisan.music.online.bilibili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [在线音乐·B站] WBI 签名契约测试。
 * 用固定 wts + 已知 mixinKey 验证重排表与 MD5，防止 64 位索引表抄错导致全接口 -403。
 */
class BiliWbiSignerTest {

    @Test
    fun `MD5 向量正确`() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", BiliWbiSigner.md5("abc"))
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", BiliWbiSigner.md5(""))
    }

    @Test
    fun `签名参数排序与过滤特殊字符`() {
        // 固定 wts 保证可复现；mixinKey 用 32 位已知串
        val mixin = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
        val result = BiliWbiSigner.signWithFixedWts(
            mapOf("foo" to "114", "bar" to "514", "title" to "a b*c'd(e)f!g"),
            mixin,
            "1700000000",
        )
        // !'()* 被过滤 → "a bcdefg"（空格保留为 %20）
        assertTrue(result.contains("title=a%20bcdefg"))
        // 参数按 key 升序：bar, foo, title, wts
        assertTrue(result.startsWith("bar=514&foo=114&title="))
        assertTrue(result.contains("&wts=1700000000&w_rid="))
        // w_rid 是 32 位 hex
        val wRid = result.substringAfter("w_rid=")
        assertEquals(32, wRid.length)
        assertTrue(wRid.all { it.isDigit() || it in 'a'..'f' })
    }

    @Test
    fun `签名结果可复现`() {
        val mixin = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
        val p = mapOf("keyword" to "烟花易冷", "search_type" to "video", "page" to "1")
        val a = BiliWbiSigner.signWithFixedWts(p, mixin, "1700000000")
        val b = BiliWbiSigner.signWithFixedWts(p, mixin, "1700000000")
        assertEquals(a, b)
        // 中文被 URL 编码
        assertTrue(a.contains("keyword=%E7%83%9F%E8%8A%B1%E6%98%93%E5%86%B7"))
    }

    @Test
    fun `重排表长度为64且索引合法`() {
        // 通过反射拿私有表校验（防止手抄时漏项/越界）
        val field = BiliWbiSigner::class.java.getDeclaredField("MIXIN_KEY_ENC_TAB")
        field.isAccessible = true
        val table = field.get(null) as IntArray
        assertEquals(64, table.size)
        assertTrue(table.indices.all { table[it] in 0..63 })
        assertEquals(table.toSet().size, 64) // 无重复
    }
}
