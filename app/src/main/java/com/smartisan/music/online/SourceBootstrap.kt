package com.smartisan.music.online

import android.content.Context
import com.smartisan.music.online.bilibili.BiliSource
import com.smartisan.music.online.netease.NeteaseSource
import com.smartisan.music.online.plugin.PluginManager
import com.smartisan.music.online.plugin.PluginSource

/**
 * [1.4.47·平台底栏固定项] 在线源全局注册入口。
 *
 * 底栏固定项在 App 启动后就要显示已装平台，注册不能等到进在线音乐页才做。
 * 幂等：已有源时不重复注册；插件以「已安装且启用」为准。
 */
object SourceBootstrap {
    @Volatile
    private var bootstrapped = false

    /**
     * [1.4.47·全平台原生化] 内置到 assets 的官方源（酷狗/YouTube Music/Spotube/Apple Music）。
     * 它们随 App 发布、开箱即用，用户无需从市场安装——这就是"原生化"的交付形态：
     * 所有平台内置可用，同时仍保留 Lazer 插件体系供用户自选装第三方源。
     */
    private val BUNDLED_PLUGINS = listOf(
        "lazer.kugou",
        "lazer.youtube",
        "community.spotube.music",
        "chuxuehaocai.lazer.applemusic",
    )

    suspend fun ensureRegistered(context: Context) {
        if (bootstrapped && SourceRegistry.sources.value.isNotEmpty()) return
        // 每次启动只调一次（Application.onCreate），register 本身幂等（按 sourceId 去重）。
        val app = context.applicationContext
        // 1) 原生内置源（Kotlin 直连，最稳）
        SourceRegistry.register(BiliSource(app))
        SourceRegistry.register(NeteaseSource(app))
        // 2) 释放并注册内置官方源（首次启动/升级时复制 assets）
        PluginManager.installBundled(app, BUNDLED_PLUGINS)
        PluginManager.refreshInstalled(app)
        val installed = PluginManager.installed.value
        var okCount = 0
        installed
            .filter { PluginManager.isEnabled(app, it.id) }
            .forEach { manifest ->
                val src = PluginSource.create(app, manifest)
                if (src != null) {
                    SourceRegistry.register(src)
                    okCount++
                } else {
                    // [V171] 装了却看不到入口时，靠这一行判断是「没装」还是「Lua 加载失败」
                    com.smartisan.music.diagnostics.AppLog.w(
                        "SourceBootstrap",
                        "插件加载失败未注册: id=${manifest.id} name=${manifest.name}",
                    )
                }
            }
        com.smartisan.music.diagnostics.AppLog.i(
            "SourceBootstrap",
            "在线源注册完成: 已装插件=${installed.size} 启用并加载成功=$okCount " +
                "总源数=${SourceRegistry.sources.value.size} " +
                "列表=${SourceRegistry.sources.value.joinToString { it.sourceId }}",
        )
        bootstrapped = true
    }
}
