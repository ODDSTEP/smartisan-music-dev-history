package com.smartisan.music.updater

/**
 * [在线更新] GitHub Releases 数据模型。
 *
 * 只保留更新流程真正需要的字段，避免把整个 GitHub API 响应搬进来。
 * 解析在 [ReleaseInfo.fromJson] 中完成，用 org.json（工程已依赖）。
 */
data class ReleaseInfo(
    val tag: String,
    val version: UpdateVersion?,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val publishedAt: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val assets: List<ReleaseAsset>,
) {
    /** 选出当前设备可安装的 APK：group 的版本若带ABI后缀，优先匹配 abi；否则取第一个 apk。 */
    fun bestApk(supportedAbis: List<String>): ReleaseAsset? {
        val apks = assets.filter { it.isApk }
        if (apks.isEmpty()) return null
        // 优先匹配 arm64-v8a（文件名含 arm64），其次 universal，最后第一个
        apks.firstOrNull { a -> supportedAbis.any { abi -> a.name.contains(abi, ignoreCase = true) } }
            ?.let { return it }
        apks.firstOrNull { it.name.contains("universal", ignoreCase = true) }?.let { return it }
        return apks.first()
    }

    companion object {
        fun fromJson(obj: org.json.JSONObject): ReleaseInfo? {
            val tag = obj.optString("tag_name", "")
            if (tag.isEmpty()) return null
            val assetsObj = obj.optJSONArray("assets")
            val assets = mutableListOf<ReleaseAsset>()
            if (assetsObj != null) {
                for (i in 0 until assetsObj.length()) {
                    ReleaseAsset.fromJson(assetsObj.optJSONObject(i) ?: continue)?.let(assets::add)
                }
            }
            return ReleaseInfo(
                tag = tag,
                version = UpdateVersion.parse(tag),
                name = obj.optString("name", ""),
                body = obj.optString("body", ""),
                htmlUrl = obj.optString("html_url", ""),
                publishedAt = obj.optString("published_at", ""),
                draft = obj.optBoolean("draft", false),
                prerelease = obj.optBoolean("prerelease", false),
                assets = assets,
            )
        }
    }
}

/** GitHub Release 附件（APK 或校验文件）。 */
data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val size: Long,
    val digest: String, // GitHub 提供的 "sha256:xxx"，可为空串
) {
    val isApk: Boolean get() = name.endsWith(".apk", ignoreCase = true)
    val isChecksum: Boolean get() = name.endsWith(".sha256", ignoreCase = true) ||
        name.endsWith(".txt", ignoreCase = true) && name.contains("checksum", ignoreCase = true)

    /** digest 字段里的纯 hex（去掉 sha256: 前缀）。 */
    val sha256Hex: String get() = digest.removePrefix("sha256:").trim()

    companion object {
        fun fromJson(obj: org.json.JSONObject): ReleaseAsset? {
            val name = obj.optString("name", "")
            val url = obj.optString("browser_download_url", "")
            if (name.isEmpty() || url.isEmpty()) return null
            return ReleaseAsset(
                name = name,
                downloadUrl = url,
                size = obj.optLong("size", 0L),
                digest = obj.optString("digest", ""),
            )
        }
    }
}
