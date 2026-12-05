package com.smartisan.music.online.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * [在线音乐·插件] 插件清单（manifest.json）解析。
 *
 * 兼容 Lazer 插件格式：id / name / version / entry / apiVersion / capabilities /
 * auth / permissions.network（域名白名单）。未知字段忽略，缺关键字段拒绝安装。
 */
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val entry: String,
    val apiVersion: Int,
    val description: String,
    val capabilities: List<String>,
    val auth: List<String>,
    val networkHosts: List<String>,
    val minAppVersion: String,
) {
    /** 校验：关键字段必须存在，entry 必须是 .lua 且不能是路径穿越。 */
    fun validate(): String? = when {
        id.isBlank() -> "缺 id"
        name.isBlank() -> "缺 name"
        entry.isBlank() -> "缺 entry"
        !entry.endsWith(".lua", true) -> "entry 必须是 .lua"
        entry.contains("..") || entry.contains("/") || entry.contains("\\") -> "entry 非法路径"
        apiVersion !in 1..2 -> "apiVersion 不支持: $apiVersion"
        else -> null
    }

    companion object {
        fun parse(json: String): PluginManifest? = runCatching {
            val j = JSONObject(json)
            val nameField = j.opt("name")
            val name = when (nameField) {
                is String -> nameField
                is JSONObject -> nameField.optString("zh-CN", nameField.optString("en", ""))
                else -> ""
            }
            val perms = j.optJSONObject("permissions")
            val hosts = mutableListOf<String>()
            perms?.optJSONArray("network")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotEmpty() }?.let(hosts::add)
            }
            PluginManifest(
                id = j.optString("id", ""),
                name = name,
                version = j.optString("version", "0"),
                entry = j.optString("entry", "main.lua"),
                apiVersion = j.optInt("apiVersion", 1),
                description = j.optString("description", ""),
                capabilities = j.optJSONArray("capabilities")?.toStringList() ?: emptyList(),
                auth = j.optJSONArray("auth")?.toStringList() ?: emptyList(),
                networkHosts = hosts,
                minAppVersion = j.optString("minAppVersion", ""),
            )
        }.getOrNull()
    }
}

private fun JSONArray.toStringList(): List<String> =
    (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotEmpty() } }
