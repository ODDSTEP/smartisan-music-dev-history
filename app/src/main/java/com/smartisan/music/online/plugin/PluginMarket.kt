package com.smartisan.music.online.plugin

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.OnlineHttpClient
import com.smartisan.music.online.OnlineResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * [在线音乐·插件] Lazer 官方插件市场客户端。
 *
 * 数据源：`https://lazer.naominet.dev/plugin/plugins.json`（schemaVersion=1），
 * 字段 id/name(多语)/summary(多语)/author/type/license/repo/download/sha256/
 * platforms[]/tags[]/minAppVersion。客户端按 android 平台过滤，下载 ZIP 后
 * SHA-256 校验（防篡改），再交给 PluginManager 安装。
 *
 * 只列"网关类"(tags 含 gateway)插件到在线平台；主题/桥接类不注册为音源。
 */
object PluginMarket {
    private const val TAG = "PluginMarket"
    const val MARKET_URL = "https://lazer.naominet.dev/plugin/plugins.json"
    // [V159·原生源仓库] 自有 GitHub 源仓库的 catalog（4 平台源 ZIP + 校验信息），与 Lazer 市场并列。
    const val SOURCE_CATALOG_URL =
        "https://raw.githubusercontent.com/ODDSTEP/chuizi-music-sources/master/catalog.json"
    private const val SOURCE_RAW_BASE =
        "https://raw.githubusercontent.com/ODDSTEP/chuizi-music-sources/master/"

    data class Entry(
        val id: String,
        val name: String,
        val summary: String,
        val author: String,
        val version: String,
        val license: String,
        val repo: String,
        val download: String,
        val sha256: String,
        val platforms: List<String>,
        val tags: List<String>,
        val minAppVersion: String,
    ) {
        /** 网关类插件才可作为在线音乐平台；主题/WS 桥接不算。 */
        val isGateway: Boolean get() = tags.any { it.equals("gateway", true) }
        /** 是否支持 Android。 */
        val supportsAndroid: Boolean get() = platforms.any { it.equals("android", true) }
    }

    sealed class FetchResult {
        data class Success(val entries: List<Entry>) : FetchResult()
        data class Failure(val reason: String) : FetchResult()
    }

    /** 拉取并解析插件市场列表。纯解析逻辑在 [parse]，便于测试。 */
    suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val resp = when (val r = OnlineHttpClient.get(MARKET_URL)) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> return@withContext FetchResult.Failure(r.reason)
        }
        val parsed = parse(resp.body)
        if (parsed.isEmpty()) FetchResult.Failure("插件市场列表为空或格式错误")
        else FetchResult.Success(parsed)
    }

    /** 可测试的纯解析：支持 name/summary 为字符串或多语对象（取 zh-CN→en→首个）。 */
    fun parse(json: String): List<Entry> = runCatching {
        val root = JSONObject(json)
        val arr = root.optJSONArray("plugins") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val j = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = j.optString("id", "")
            val download = j.optString("download", "")
            if (id.isEmpty() || download.isEmpty()) return@mapNotNull null
            Entry(
                id = id,
                name = localized(j.opt("name"), j.optString("name", id)),
                summary = localized(j.opt("summary"), ""),
                author = j.optString("author", ""),
                version = j.optString("version", "0"),
                license = j.optString("license", ""),
                repo = j.optString("repo", ""),
                download = download,
                sha256 = j.optString("sha256", ""),
                platforms = j.optJSONArray("platforms")?.toStringList() ?: emptyList(),
                tags = j.optJSONArray("tags")?.toStringList() ?: emptyList(),
                minAppVersion = j.optString("minAppVersion", ""),
            )
        }
    }.getOrDefault(emptyList())

    /**
     * [V160·架构纠偏] 拉取自有 GitHub 源仓库的 catalog。这里托管的是 Lazer 兼容社区插件 ZIP，
     * 不是 Kotlin 原生源（原生源=随 App 内置的 BiliSource/NeteaseSource）。与 Lazer 市场 schema 基本一致，
     * 复用 [parse]；条目已带 download(绝对 URL)/sha256/platforms/tags，校验与安装逻辑不变。
     * 失败返回空列表（不阻断 Lazer 市场）。
     */
    suspend fun fetchFromSourceRepo(): List<Entry> = withContext(Dispatchers.IO) {
        val resp = when (val r = OnlineHttpClient.get(SOURCE_CATALOG_URL)) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> {
                AppLog.w(TAG, "自有源仓库 catalog 拉取失败: ${r.reason}")
                return@withContext emptyList()
            }
        }
        val entries = parse(resp.body)
        AppLog.i(TAG, "自有源仓库 catalog: ${entries.size} 个 Lazer 兼容社区插件（非 Kotlin 原生源）")
        entries
    }

    /** 只看支持 Android 的网关插件。 */
    fun androidGateways(entries: List<Entry>): List<Entry> =
        entries.filter { it.isGateway && it.supportsAndroid }

    /** 下载 + SHA256 校验 + 安装。校验失败绝不安装。 */
    sealed class InstallMarketResult {
        data class Success(val manifest: PluginManifest) : InstallMarketResult()
        data class Failure(val reason: String) : InstallMarketResult()
    }

    suspend fun install(context: Context, entry: Entry): InstallMarketResult = withContext(Dispatchers.IO) {
        // ZIP 是二进制，必须用原始字节下载（OnlineHttpClient.get 会把 body 按字符串解码，不可用）
        val bytes = downloadBytes(entry.download)
            ?: return@withContext InstallMarketResult.Failure("下载插件失败")
        if (entry.sha256.isNotBlank()) {
            val actual = sha256(bytes)
            if (!actual.equals(entry.sha256, true)) {
                AppLog.w(TAG, "SHA256 不匹配 ${entry.id}: expect=${entry.sha256} actual=$actual")
                return@withContext InstallMarketResult.Failure("SHA256 校验失败，拒绝安装")
            }
        }
        when (val r = PluginManager.installFromZip(context, bytes)) {
            is PluginManager.InstallResult.Success -> InstallMarketResult.Success(r.manifest)
            is PluginManager.InstallResult.Failure -> InstallMarketResult.Failure(r.reason)
        }
    }

    /** 用 OkHttp 原始字节下载（不经字符串解码）。 */
    private fun downloadBytes(url: String): ByteArray? = runCatching {
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", OnlineHttpClient.DEFAULT_UA).build()
        OnlineHttpClient.client.newCall(req).execute().use { resp ->
            if (resp.code !in 200..299) return null
            val bytes = resp.body?.bytes() ?: return null
            // [V151] 插件 ZIP 合法性闸门：lazer 下载链接偶发返回 HTML 错误页/302 登录页，
            // 旧代码把它当 ZIP 送去 installFromZip 导致"解析失败"。非 ZIP 魔数直接判下载失败。
            if (!isZipBytes(bytes)) {
                AppLog.w(TAG, "插件下载内容非 ZIP: $url (${bytes.size} bytes, head=${bytes.take(8)}）")
                return null
            }
            bytes
        }
    }.getOrNull()

    /** ZIP 本地文件头魔数 PK\x03\x04 / PK\x05\x06 / PK\x07\x08（可单测的纯逻辑）。 */
    fun isZipBytes(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte()) &&
            (bytes[3] == 0x04.toByte() || bytes[3] == 0x06.toByte() || bytes[3] == 0x08.toByte())

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun localized(field: Any?, fallback: String): String = when (field) {
        is String -> field
        is JSONObject -> field.optString("zh-CN", field.optString("en", field.optString("zh-Hant", fallback)))
        else -> fallback
    }
}

private fun JSONArray.toStringList(): List<String> =
    (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotEmpty() } }
