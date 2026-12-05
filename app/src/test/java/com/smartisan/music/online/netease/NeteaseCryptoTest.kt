package com.smartisan.music.online.netease

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [在线音乐·网易云] 加密契约测试。
 * 验证 WEAPI 产出 encSecKey=256位hex、EAPI 产出确定性的 hex params，防止算法抄错。
 */
class NeteaseCryptoTest {

    @Test
    fun `md5 向量正确`() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", NeteaseCrypto.md5("abc"))
    }

    @Test
    fun `WEAPI 产出合法 params 与 256位 encSecKey`() {
        val payload = JSONObject().apply {
            put("s", "测试")
            put("type", 1)
            put("offset", 0)
            put("limit", 30)
        }
        val (params, encSecKey) = NeteaseCrypto.weapi(payload)
        assertTrue("params 应为 base64", params.isNotBlank() && !params.contains(" "))
        assertEquals(256, encSecKey.length)
        assertTrue("encSecKey 应为 hex", encSecKey.all { it.isDigit() || it in 'a'..'f' })
    }

    @Test
    fun `EAPI 产出确定性 hex`() {
        val payload = JSONObject().apply {
            put("ids", org.json.JSONArray().put(123456L))
            put("level", "exhigh")
        }
        val a = NeteaseCrypto.eapi("/api/song/enhance/player/url/v1", payload)
        val b = NeteaseCrypto.eapi("/api/song/enhance/player/url/v1", payload)
        assertEquals("EAPI 对相同输入应确定性", a, b)
        assertTrue("EAPI 应为大写 hex", a.all { it.isDigit() || it in 'A'..'F' })
    }

    @Test
    fun `不同输入产出不同密文`() {
        val a = NeteaseCrypto.eapi("/api/song/url", JSONObject().put("id", "1"))
        val b = NeteaseCrypto.eapi("/api/song/url", JSONObject().put("id", "2"))
        assertTrue(a != b)
    }
}
