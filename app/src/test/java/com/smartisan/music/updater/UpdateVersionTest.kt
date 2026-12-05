package com.smartisan.music.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [在线更新] UpdateVersion 语义化解析/比较契约测试（纯 JVM）。
 * 借鉴 Lazer release_version 的做法：非法 tag 不参与比较、正式版 > 预发布。
 */
class UpdateVersionTest {

    @Test
    fun `解析标准tag与v前缀`() {
        assertEquals(UpdateVersion(1, 4, 44), UpdateVersion.parse("1.4.44"))
        assertEquals(UpdateVersion(1, 4, 44), UpdateVersion.parse("v1.4.44"))
        assertEquals(UpdateVersion(2, 0, 0), UpdateVersion.parse("v2.0.0+build123"))
    }

    @Test
    fun `解析预发布版本`() {
        val v = UpdateVersion.parse("v2.0.0-beta.1")
        assertEquals(UpdateVersion(2, 0, 0, listOf("beta", "1")), v)
        assertTrue(v!!.isPreRelease)
        assertEquals("2.0.0-beta.1", v.toString())
    }

    @Test
    fun `非法tag返回null`() {
        assertNull(UpdateVersion.parse("main"))
        assertNull(UpdateVersion.parse("v1.4"))
        assertNull(UpdateVersion.parse("1.4.x"))
        assertNull(UpdateVersion.parse(""))
        assertNull(UpdateVersion.parse("v1.4.44-"))
    }

    @Test
    fun `版本号大小比较`() {
        assertTrue(UpdateVersion.parse("1.4.45")!! > UpdateVersion.parse("1.4.44")!!)
        assertTrue(UpdateVersion.parse("1.5.0")!! > UpdateVersion.parse("1.4.99")!!)
        assertTrue(UpdateVersion.parse("2.0.0")!! > UpdateVersion.parse("1.99.99")!!)
        assertEquals(UpdateVersion.parse("1.4.44"), UpdateVersion.parse("v1.4.44"))
    }

    @Test
    fun `正式版大于预发布且预发布逐段比较`() {
        assertTrue(UpdateVersion.parse("2.0.0")!! > UpdateVersion.parse("2.0.0-beta.1")!!)
        assertTrue(UpdateVersion.parse("2.0.0-beta.2")!! > UpdateVersion.parse("2.0.0-beta.1")!!)
        assertTrue(UpdateVersion.parse("2.0.0-rc.1")!! > UpdateVersion.parse("2.0.0-beta.9")!!)
        // 数字标识符 < 字母标识符（semver 规则）
        assertTrue(UpdateVersion.parse("2.0.0-1")!! < UpdateVersion.parse("2.0.0-alpha")!!)
    }

    @Test
    fun `release模型解析与APK选择`() {
        val json = org.json.JSONObject(
            """{"tag_name":"v1.4.45","name":"锤子音乐 1.4.45","draft":false,"prerelease":false,
               "html_url":"https://github.com/x/y/releases/tag/v1.4.45","published_at":"2026-12-03",
               "body":"fix","assets":[
                 {"name":"ChuiziMusic-1.4.45.apk","browser_download_url":"https://x/arm64.apk","size":100,"digest":"sha256:abc"},
                 {"name":"ChuiziMusic-1.4.45.apk.sha256","browser_download_url":"https://x/a.sha256","size":10,"digest":""}
               ]}""",
        )
        val info = ReleaseInfo.fromJson(json)!!
        assertEquals("v1.4.45", info.tag)
        assertEquals(UpdateVersion(1, 4, 45), info.version)
        assertTrue(info.bestApk(listOf("arm64-v8a"))!!.isApk)
        assertEquals("abc", info.assets.first().sha256Hex)
    }
}
