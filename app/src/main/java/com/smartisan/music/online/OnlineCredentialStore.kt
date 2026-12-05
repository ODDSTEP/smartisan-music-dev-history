package com.smartisan.music.online

import android.content.Context

/**
 * [在线音乐] 平台凭据存储。
 *
 * Cookie/token 存应用私有 SharedPreferences（MODE_PRIVATE），不写日志、不进台账、不上传。
 * 每个平台一个 JSON 对象，key 形如 "cred_bilibili"。这是沙箱隔离之外的第二层：
 * 即使 Lua 插件被恶意注入，也拿不到别的平台的 Cookie（插件 storage 按 sourceId 命名空间）。
 */
object OnlineCredentialStore {
    private const val PrefName = "online_credentials"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PrefName, Context.MODE_PRIVATE)

    /** 保存某平台的凭据 JSON（字段由各适配器自定）。 */
    fun save(context: Context, sourceId: String, credentials: String) {
        prefs(context).edit().putString("cred_$sourceId", credentials).apply()
    }

    fun load(context: Context, sourceId: String): String? =
        prefs(context).getString("cred_$sourceId", null)

    fun clear(context: Context, sourceId: String) {
        prefs(context).edit().remove("cred_$sourceId").apply()
    }

    /** 插件的隔离存储：命名空间 = sourceId + 自定义 key，避免跨平台串数据。 */
    fun pluginGet(context: Context, sourceId: String, key: String): String? =
        prefs(context).getString("plug_${sourceId}_$key", null)

    fun pluginSet(context: Context, sourceId: String, key: String, value: String) {
        prefs(context).edit().putString("plug_${sourceId}_$key", value).apply()
    }
}
