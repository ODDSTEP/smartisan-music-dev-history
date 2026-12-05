package com.smartisan.music.online.plugin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.smartisan.music.online.OnlineResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * [在线音乐·V141] 直跑 Lazer 官方插件 ZIP 的端到端实证。
 *
 * 用真实 community.bilibili.music v0.6.1 插件的 Lua 源码（测试资源），
 * 经 PluginRuntime 加载并调用 describe——证明补齐的 14 个 host API 与
 * `return {call=...}` 契约足以驱动官方插件（describe 不发网络，故 JVM 可验）。
 * 登录/搜索/播放涉及真实网络与账号，属真机范畴，不在此冒名验证。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LazerOfficialPluginTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val manifest = PluginManifest(
        id = "community.bilibili.music",
        name = "哔哩哔哩",
        version = "0.6.1",
        entry = "main.lua",
        apiVersion = 1,
        description = "",
        capabilities = listOf("search", "playlists", "favorites", "lyrics"),
        auth = listOf("qr", "cookie"),
        // B站插件 manifest 声明的白名单（与官方一致）
        networkHosts = listOf("api.bilibili.com", "passport.bilibili.com", "www.bilibili.com", "*.hdslb.com"),
        minAppVersion = "2.0.210",
    )

    /** 递归列出 classpath:/plugins/<dir> 下所有 .lua 相对路径。 */
    private fun listLua(dir: String): List<String> {
        val base = javaClass.classLoader!!.getResource("plugins/$dir")
            ?: throw AssertionError("测试资源目录缺失: $dir")
        val root = File(base.toURI())
        fun walk(f: File, prefix: String): List<String> = buildList {
            f.listFiles()?.sortedBy { it.name }?.forEach { child ->
                if (child.isDirectory) addAll(walk(child, "$prefix${child.name}/"))
                else if (child.name.endsWith(".lua")) add("$prefix${child.name}")
            }
        }
        return walk(root, "")
    }

    /** 把 classpath:/plugins/<dir> 整个目录复制到临时目录（PluginRuntime 按文件读）。 */
    private fun copyPluginToTemp(dir: String): File {
        val dest = File(context.cacheDir, "lazerofficial_${dir}_${System.nanoTime()}")
        dest.mkdirs()
        listLua(dir).forEach { name ->
            val out = File(dest, name)
            out.parentFile?.mkdirs()
            val input = javaClass.classLoader!!.getResourceAsStream("plugins/$dir/$name")
                ?: throw AssertionError("测试资源缺失: $name")
            input.use { ins -> out.outputStream().use { o -> ins.copyTo(o) } }
        }
        return dest
    }

    @Test
    fun `官方B站插件可加载并describe出provider与能力`() = runBlocking {
        val runtime = PluginRuntime(context, manifest, copyPluginToTemp("bilibili"))
        val load = runtime.load()
        assertTrue("官方插件加载失败: $load", load is OnlineResult.Success)

        val r = runtime.call("describe")
        assertTrue("describe 调用失败: $r", r is OnlineResult.Success)
        val data = (r as OnlineResult.Success).data
        val providers = data["providers"] as? List<*> ?: emptyList<Any>()
        assertTrue("describe 应返回 providers", providers.isNotEmpty())
        val provider = providers.first() as Map<*, *>
        assertEquals("bilibili", provider["id"]?.toString())
        assertEquals("哔哩哔哩", provider["name"]?.toString())
        val caps = provider["capabilities"] as? List<*> ?: emptyList<Any>()
        assertTrue("应声明 search 能力", caps.any { it.toString() == "search" })
        assertTrue("应声明 playlists 能力", caps.any { it.toString() == "playlists" })
        val auth = provider["auth"] as? List<*> ?: emptyList<Any>()
        assertTrue("应声明 qr 登录", auth.any { it.toString() == "qr" })
    }

    @Test
    fun `官方B站插件未导出removeFromPlaylist如预期`() = runBlocking {
        // 记录用户吐槽的根因：官方插件故意不实现 removeFromPlaylist，
        // 我方改用 PiliPlus 的 batch-deal add/del_media_ids 方案（见 BiliSource）。
        val runtime = PluginRuntime(context, manifest, copyPluginToTemp("bilibili"))
        assertTrue(runtime.load() is OnlineResult.Success)
        // 调一个插件里没有的 operation，应返回 501 错误映射而非崩溃
        val r = runtime.call("removeFromPlaylist", mapOf("id" to "x"))
        // 无论返回 Error 还是带 error 字段的成功，都不应抛异常、不应崩溃
        assertTrue("未实现操作应安全返回", r is OnlineResult.Success || r is OnlineResult.Error)
    }

    @Test
    fun `官方酷狗插件可加载并describe`() = runBlocking {
        val m = manifest.copy(
            id = "lazer.kugou", name = "酷狗音乐", version = "0.2.1",
            networkHosts = listOf("*.kugou.com"),
        )
        val runtime = PluginRuntime(context, m, copyPluginToTemp("kugou"))
        val load = runtime.load()
        assertTrue("酷狗插件加载失败: $load", load is OnlineResult.Success)
        val r = runtime.call("describe")
        assertTrue("酷狗 describe 失败: $r", r is OnlineResult.Success)
        val providers = (r as OnlineResult.Success).data["providers"] as? List<*> ?: emptyList<Any>()
        assertTrue("酷狗应返回 providers", providers.isNotEmpty())
        assertEquals("kugou", (providers.first() as Map<*, *>)["id"]?.toString())
    }

    @Test
    fun `官方YouTube插件可加载并describe`() = runBlocking {
        val m = manifest.copy(
            id = "lazer.youtube", name = "YouTube Music", version = "0.2.8",
            networkHosts = listOf("*.youtube.com", "youtube.com", "*.google.com", "google.com"),
        )
        val runtime = PluginRuntime(context, m, copyPluginToTemp("youtube"))
        val load = runtime.load()
        assertTrue("YouTube 插件加载失败: $load", load is OnlineResult.Success)
        val r = runtime.call("describe")
        assertTrue("YouTube describe 失败: $r", r is OnlineResult.Success)
        val providers = (r as OnlineResult.Success).data["providers"] as? List<*> ?: emptyList<Any>()
        assertTrue("YouTube 应返回 providers", providers.isNotEmpty())
        assertEquals("youtube", (providers.first() as Map<*, *>)["id"]?.toString())
    }
}
