package com.smartisan.music.online.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.luaj.vm2.lib.jse.JsePlatform

/** [在线音乐·插件] Lua 5.3 位运算转写契约：转写后能被 luaj 执行且语义正确。 */
class Lua53CompatTest {

    private fun eval(src: String, expr: String): String {
        val translated = Lua53Compat.translate(src)
        val g = JsePlatform.standardGlobals()
        g.load(translated).call()
        return g.load("return $expr").call().tojstring()
    }

    @Test
    fun `移位与位与或转写后语义正确`() {
        // 对应 YouTube rol/签名里的形态
        val src = """
            local function rol(val, n) return (((val << n) | (val >> (32 - n))) & 4294967295) end
            function result() return rol(1, 1) end
        """.trimIndent()
        assertEquals("2", eval(src, "result()"))
    }

    @Test
    fun `方括号后缀操作数完整保留`() {
        // 对应 cookie.lua:44 的 bytes[idx+1] << 24 形态（曾因漏后缀产生孤立 [）
        val src = """
            bytes = {1, 0, 0, 0}
            function result() return ((bytes[1] << 24) | (bytes[2] << 16)) end
        """.trimIndent()
        assertEquals("16777216", eval(src, "result()"))
    }

    @Test
    fun `整数除法与异或转写`() {
        val src = """
            function result() return (7 // 2) + ((5 ~ 3) & 255) end
        """.trimIndent()
        // 7//2=3, 5~3=6, 6&255=6 => 9（bit32 返回整数）
        assertEquals("9", eval(src, "result()"))
    }

    @Test
    fun `字符串与注释里的运算符不误伤`() {
        val src = """
            -- 注释里的 a << b & c 不应被转写
            local url = "https://x.com/?a=1&b=2<<3"
            function result() return url end
        """.trimIndent()
        val translated = Lua53Compat.translate(src)
        assertTrue("字符串原样", translated.contains("a=1&b=2<<3"))
        assertTrue("注释原样", translated.contains("a << b & c"))
        assertEquals("https://x.com/?a=1&b=2<<3", eval(src, "result()"))
    }

    @Test
    fun `纯5_2源码原样返回`() {
        val src = "local x = 1 + 2 -- no bit op\nfunction f() return x end"
        assertEquals(src, Lua53Compat.translate(src))
    }
}
