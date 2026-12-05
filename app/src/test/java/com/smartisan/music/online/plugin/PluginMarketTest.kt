package com.smartisan.music.online.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [在线音乐·插件市场] 解析契约：多语字段、网关过滤、Android 平台过滤。 */
class PluginMarketTest {

    private val sample = """
    {
      "schemaVersion": 1,
      "updatedAt": "2026-12-02T00:00:00+08:00",
      "plugins": [
        {
          "id": "lazer.kugou",
          "name": {"zh-CN":"酷狗音乐","en":"Kugou Music"},
          "summary": {"zh-CN":"酷狗网关插件","en":"Kugou gateway"},
          "author": "VincentZyu", "version": "0.2.1", "license": "MIT",
          "download": "https://x/kugou.zip", "sha256": "abc123",
          "platforms": ["windows","android","ios"],
          "tags": ["gateway","kugou","lua"], "minAppVersion": "2.0.0"
        },
        {
          "id": "lazer.theme.endfield",
          "name": "Endfield",
          "download": "https://x/theme.zip", "sha256": "def456",
          "platforms": ["windows"], "tags": ["theme","ui","wasm"]
        },
        {
          "id": "lazer.youtube",
          "name": {"en":"YouTube Music"},
          "download": "https://x/yt.zip", "sha256": "",
          "platforms": ["android"], "tags": ["gateway","youtube","lua"]
        }
      ]
    }
    """.trimIndent()

    @Test
    fun `解析多语字段取zh-CN否则en`() {
        val entries = PluginMarket.parse(sample)
        assertEquals(3, entries.size)
        assertEquals("酷狗音乐", entries[0].name)
        assertEquals("酷狗网关插件", entries[0].summary)
        assertEquals("Endfield", entries[1].name)   // 字符串型 name
        assertEquals("YouTube Music", entries[2].name) // 只有 en
    }

    @Test
    fun `只保留支持Android的网关插件`() {
        val gateways = PluginMarket.androidGateways(PluginMarket.parse(sample))
        assertEquals(2, gateways.size) // 酷狗 + YouTube；主题不是网关、且不支持 Android
        assertEquals(setOf("lazer.kugou", "lazer.youtube"), gateways.map { it.id }.toSet())
    }

    @Test
    fun `gateway与platform标志正确`() {
        val e = PluginMarket.parse(sample)
        assertTrue(e[0].isGateway)
        assertTrue(e[0].supportsAndroid)
        assertFalse(e[1].isGateway)
        assertFalse(e[1].supportsAndroid)
    }

    @Test
    fun `畸形输入返回空列表不抛`() {
        assertTrue(PluginMarket.parse("not json").isEmpty())
        assertTrue(PluginMarket.parse("""{"plugins":[]}""").isEmpty())
        assertTrue(PluginMarket.parse("""{"plugins":[{"id":"x"}]}""").isEmpty()) // 无 download
    }
}
