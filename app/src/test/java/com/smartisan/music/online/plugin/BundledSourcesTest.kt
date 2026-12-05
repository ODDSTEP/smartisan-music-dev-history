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
 * [在线音乐·V150] 四个内置网关源（酷狗/YouTube/Spotify/Apple Music）加载实证。
 *
 * 这四套 Lua 源码已随 App 内置到 assets/plugins，由 SourceBootstrap 释放并注册为
 * "内置源"（开箱即用，不依赖外部市场/用户安装）。本测试用与内置完全同源的测试资源，
 * 经真实 PluginRuntime 加载并 describe，证明内置源不是空壳、host API 契约足以驱动。
 *
 * 真实网络请求/登录/播放属真机范畴，不在此冒名验证。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BundledSourcesTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private data class Case(
        val dir: String,
        val manifest: PluginManifest,
        val expectProviderId: String,
    )

    private val cases = listOf(
        Case(
            "kugou",
            PluginManifest(
                id = "lazer.kugou", name = "酷狗音乐", version = "0.2.1", entry = "main.lua",
                apiVersion = 1, description = "", capabilities = listOf("search", "playlists", "lyrics"),
                auth = listOf("qr", "cookie"), networkHosts = listOf("*.kugou.com"), minAppVersion = "2.0.210",
            ),
            "kugou",
        ),
        Case(
            "youtube",
            PluginManifest(
                id = "lazer.youtube", name = "YouTube Music", version = "0.2.8", entry = "main.lua",
                apiVersion = 1, description = "", capabilities = listOf("search", "playlists", "lyrics"),
                auth = listOf("qr", "cookie"),
                networkHosts = listOf("*.youtube.com", "youtube.com", "*.google.com", "google.com"),
                minAppVersion = "2.0.210",
            ),
            "youtube",
        ),
        Case(
            "spotube",
            PluginManifest(
                id = "community.spotube.music", name = "Spotube", version = "0.2.4", entry = "main.lua",
                apiVersion = 1, description = "", capabilities = listOf("search", "playlists", "lyrics"),
                auth = listOf("qr", "cookie"),
                networkHosts = listOf("*.spotify.com", "api.spotify.com", "i.scdn.co"), minAppVersion = "2.0.210",
            ),
            "spotube",
        ),
        Case(
            "applemusic",
            PluginManifest(
                id = "chuxuehaocai.lazer.applemusic", name = "Apple Music", version = "1.0.0", entry = "main.lua",
                apiVersion = 1, description = "", capabilities = listOf("search", "playlists", "lyrics"),
                auth = listOf("cookie"),
                networkHosts = listOf("amp-api.music.apple.com", "music.apple.com", "*.mzstatic.com"),
                minAppVersion = "2.0.210",
            ),
            "applemusic",
        ),
    )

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

    private fun copyPluginToTemp(dir: String): File {
        val dest = File(context.cacheDir, "bundled_${dir}_${System.nanoTime()}")
        dest.mkdirs()
        listLua(dir).forEach { name ->
            val out = File(dest, name)
            out.parentFile?.mkdirs()
            val input = javaClass.classLoader!!.getResourceAsStream("plugins/$dir/$name")
                ?: throw AssertionError("测试资源缺失: $dir/$name")
            input.use { ins -> out.outputStream().use { o -> ins.copyTo(o) } }
        }
        return dest
    }

    @Test
    fun `四个内置源均可加载并describe出各自provider`() = runBlocking {
        cases.forEach { c ->
            val lua = listLua(c.dir)
            assertTrue("${c.dir} 应有 Lua 源码", lua.isNotEmpty())
            val runtime = PluginRuntime(context, c.manifest, copyPluginToTemp(c.dir))
            val load = runtime.load()
            assertTrue("${c.dir} 内置源加载失败: $load", load is OnlineResult.Success)

            val r = runtime.call("describe")
            assertTrue("${c.dir} describe 失败: $r", r is OnlineResult.Success)
            val providers = (r as OnlineResult.Success).data["providers"] as? List<*> ?: emptyList<Any>()
            assertTrue("${c.dir} 应返回 providers", providers.isNotEmpty())
            assertEquals(
                "${c.dir} provider id 不符",
                c.expectProviderId,
                (providers.first() as Map<*, *>)["id"]?.toString(),
            )
        }
    }
}
