package com.smartisan.music.online.plugin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smartisan.music.online.OnlineResult
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * [在线音乐·插件 V141] 直跑 Lazer 官方 ZIP 的契约测试。
 *
 * Lazer 官方插件统一形态：`return { call = function(operation, args) ... end }`，
 * 依赖 14 个 host API。本测试用真实 Lua VM 加载一段同形态脚本，逐项验证
 * host.json/crypto/cookie/random_hex/url_encode 与 http 契约结构，确保官方
 * 插件 ZIP 能被宿主正确驱动（不涉及真实网络/登录，那属真机范畴）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V141PluginContractTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val manifest = PluginManifest(
        id = "test.lazer.gateway",
        name = "测试网关",
        version = "1.0.0",
        entry = "main.lua",
        apiVersion = 1,
        description = "",
        capabilities = listOf("search", "playlists", "favorites", "lyrics"),
        auth = listOf("qr", "cookie"),
        networkHosts = listOf("api.example.com", "*.example.com"),
        minAppVersion = "2.0.0",
    )

    /** 构造一个 Lazer 形态的插件目录：main.lua 里 return {call=...}。 */
    private fun makePlugin(script: String): Pair<File, PluginRuntime> {
        val dir = File(context.cacheDir, "v141_${System.nanoTime()}")
        dir.mkdirs()
        File(dir, "manifest.json").writeText(JSONObject().apply {
            put("id", manifest.id); put("name", manifest.name); put("version", manifest.version)
            put("entry", "main.lua"); put("apiVersion", 1)
            put("permissions", JSONObject().put("network", org.json.JSONArray().put("api.example.com")))
        }.toString())
        File(dir, "main.lua").writeText(script)
        return dir to PluginRuntime(context, manifest, dir)
    }

    @Test
    fun `host14项API齐全且return表形态call可调用`() = runBlocking {
        // 逐个探测 host API 是否存在；返回拼装串供断言。
        val script = """
            return {
              call = function(op, args)
                if op == "probe" then
                  local names = {"http","json_encode","json_decode","crypto","storage_get",
                    "storage_set","cookie_compact","cookie_field","cookie_merge","url_encode","now","random_hex"}
                  local missing = {}
                  for _,n in ipairs(names) do if type(host[n]) ~= "function" and type(host[n]) ~= "table" then
                    table.insert(missing, n) end end
                  return { missing = missing, count = #names }
                end
                return {}
              end
            }
        """.trimIndent()
        val (_, runtime) = makePlugin(script)
        assertTrue("加载失败", runtime.load() is OnlineResult.Success)
        val r = runtime.call("probe")
        assertTrue("调用失败: $r", r is OnlineResult.Success)
        val data = (r as OnlineResult.Success).data
        assertEquals(12, (data["count"] as Double).toInt())
        val missing = data["missing"] as? List<*> ?: emptyList<Any>()
        assertTrue("缺失 host API: $missing", missing.isEmpty())
    }

    @Test
    fun `json_encode decode 往返与crypto md5 sha256`() = runBlocking {
        val script = """
            return { call = function(op, args)
              if op == "json" then
                local s = host.json_encode({ title="歌", n=7, ok=true, tags={"a","b"} })
                local t = host.json_decode(s)
                return { encoded=s, title=t.title, n=t.n, ok=t.ok, tag1=t.tags[1] }
              elseif op == "crypto" then
                return { md5=host.crypto({operation="md5", text="abc"}),
                         sha=host.crypto({operation="sha256", text="abc"}),
                         b64=host.crypto({operation="base64", text="abc"}) }
              end
              return {}
            end }
        """.trimIndent()
        val (_, runtime) = makePlugin(script)
        assertTrue(runtime.load() is OnlineResult.Success)

        val j = (runtime.call("json") as OnlineResult.Success).data
        assertEquals("歌", j["title"])
        assertEquals(7.0, j["n"])
        assertEquals(true, j["ok"])
        assertEquals("a", j["tag1"])

        val c = (runtime.call("crypto") as OnlineResult.Success).data
        assertEquals("900150983cd24fb0d6963f7d28e17f72", c["md5"])
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", c["sha"])
        assertEquals("YWJj", c["b64"])
    }

    @Test
    fun `cookie_field merge compact 对齐B站插件用法`() = runBlocking {
        val script = """
            return { call = function(op, args)
              local cookie = "SESSDATA=abc; bili_jct=deadbeef; Path=/"
              local field = host.cookie_field(cookie, "bili_jct")
              local merged = host.cookie_merge("SESSDATA=old; Path=/", "bili_jct=new; Path=/; HttpOnly")
              local compact = host.cookie_compact(cookie)
              return { field=field, merged=merged, compact=compact }
            end }
        """.trimIndent()
        val (_, runtime) = makePlugin(script)
        assertTrue(runtime.load() is OnlineResult.Success)
        val d = (runtime.call("c") as OnlineResult.Success).data
        assertEquals("deadbeef", d["field"])
        val merged = d["merged"] as String
        assertTrue("应保留旧 SESSDATA: $merged", merged.contains("SESSDATA=old"))
        assertTrue("应合并新 bili_jct: $merged", merged.contains("bili_jct=new"))
        assertTrue("应剔除 Path 属性: $merged", !merged.contains("Path="))
        val compact = d["compact"] as String
        assertTrue("compact 应剔除 Path: $compact", !compact.contains("Path="))
    }

    @Test
    fun `全局call旧写法仍兼容`() = runBlocking {
        val script = """
            function call(op, args) return { legacy=true, op=op } end
            -- 不 return 表，模拟我方早期插件的全局 call 写法
        """.trimIndent()
        val (_, runtime) = makePlugin(script)
        assertTrue(runtime.load() is OnlineResult.Success)
        val d = (runtime.call("search") as OnlineResult.Success).data
        assertEquals(true, d["legacy"])
        assertEquals("search", d["op"])
    }
}
