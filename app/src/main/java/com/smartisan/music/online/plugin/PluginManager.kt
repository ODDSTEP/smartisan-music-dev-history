package com.smartisan.music.online.plugin

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * [在线音乐·插件] 插件管理器。
 *
 * - 插件装到 cache/plugins/<id>/；每个插件独立目录（隔离 require 路径与存储）。
 * - 安装来源：外部导入 ZIP（manifest.json + *.lua）；解压时防路径穿越（../）。
 * - 内置插件（assets）可在首次启动时释放，供社区插件生态冷启动。
 * - 启用状态落 SharedPreferences；停用即不注册到 SourceRegistry。
 */
object PluginManager {
    private const val TAG = "PluginManager"
    private const val PREF = "plugin_settings"
    private const val KEY_ENABLED_PREFIX = "enabled_"

    private val _installed = MutableStateFlow<List<PluginManifest>>(emptyList())
    val installed: StateFlow<List<PluginManifest>> = _installed

    fun pluginsDir(context: Context): File =
        File(context.cacheDir, "plugins").apply { if (!exists()) mkdirs() }

    fun pluginDir(context: Context, id: String): File = File(pluginsDir(context), id)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isEnabled(context: Context, id: String): Boolean = prefs(context).getBoolean("$KEY_ENABLED_PREFIX$id", true)

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        prefs(context).edit().putBoolean("$KEY_ENABLED_PREFIX$id", enabled).apply()
    }

    /** 扫描已安装插件（读各目录的 manifest.json）。 */
    fun refreshInstalled(context: Context) {
        val dirs = pluginsDir(context).listFiles()?.filter { it.isDirectory } ?: emptyList()
        _installed.value = dirs.mapNotNull { dir ->
            val manifestFile = File(dir, "manifest.json")
            if (!manifestFile.exists()) return@mapNotNull null
            runCatching { PluginManifest.parse(manifestFile.readText()) }
                .getOrNull()?.takeIf { it.validate() == null }
        }.sortedBy { it.id }
    }

    sealed class InstallResult {
        data class Success(val manifest: PluginManifest) : InstallResult()
        data class Failure(val reason: String) : InstallResult()
    }

    /** 从 ZIP 安装插件。 */
    suspend fun installFromZip(context: Context, zipBytes: ByteArray): InstallResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val tempDir = File(pluginsDir(context), "_install_${System.currentTimeMillis()}")
                tempDir.mkdirs()
                ZipInputStream(zipBytes.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        // 防路径穿越 + 绝对路径
                        if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                            zis.closeEntry()
                            tempDir.deleteRecursively()
                            return@withContext InstallResult.Failure("插件包含非法路径: $name")
                        }
                        val file = File(tempDir, name)
                        if (entry.isDirectory) {
                            file.mkdirs()
                        } else {
                            file.parentFile?.mkdirs()
                            FileOutputStream(file).use { out ->
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val n = zis.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                val manifestFile = File(tempDir, "manifest.json")
                if (!manifestFile.exists()) {
                    tempDir.deleteRecursively()
                    return@withContext InstallResult.Failure("ZIP 内无 manifest.json")
                }
                val manifest = PluginManifest.parse(manifestFile.readText())
                    ?: run {
                        tempDir.deleteRecursively()
                        return@withContext InstallResult.Failure("manifest.json 解析失败")
                    }
                manifest.validate()?.let {
                    tempDir.deleteRecursively()
                    return@withContext InstallResult.Failure(it)
                }
                val target = pluginDir(context, manifest.id)
                if (target.exists()) target.deleteRecursively()
                if (!tempDir.renameTo(target)) {
                    tempDir.deleteRecursively()
                    return@withContext InstallResult.Failure("插件安装失败")
                }
                setEnabled(context, manifest.id, true)
                refreshInstalled(context)
                AppLog.i(TAG, "插件已安装: ${manifest.id} v${manifest.version}")
                InstallResult.Success(manifest)
            }.getOrElse { e ->
                AppLog.w(TAG, "插件安装异常: ${e.message}")
                InstallResult.Failure(e.message ?: "安装失败")
            }
        }

    /** 卸载插件。 */
    fun uninstall(context: Context, id: String) {
        pluginDir(context, id).deleteRecursively()
        prefs(context).edit().remove("$KEY_ENABLED_PREFIX$id").apply()
        refreshInstalled(context)
    }

    /**
     * 释放 assets 中内置插件（首次启动/版本升级时调用）。
     * [1.4.47·全平台原生化] 递归复制整个目录树（含 kgm/、ytm/ 等子目录的 lua），
     * 旧的只复制根目录 .lua 的实现会漏掉子模块导致插件加载失败。
     */
    suspend fun installBundled(context: Context, assetNames: List<String>) =
        withContext(Dispatchers.IO) {
            assetNames.forEach { name ->
                val dest = File(pluginsDir(context), name)
                if (dest.exists()) return@forEach
                runCatching {
                    val dir = File(pluginsDir(context), name).apply { mkdirs() }
                    copyAssetTree(context, "plugins/$name", dir)
                }.onFailure { AppLog.w(TAG, "释放内置插件 $name 失败: ${it.message}") }
            }
            refreshInstalled(context)
        }

    /** 递归复制 assets 目录树到目标目录。 */
    private fun copyAssetTree(context: Context, assetPath: String, destDir: File) {
        val children = context.assets.list(assetPath) ?: emptyArray()
        if (children.isEmpty()) {
            // 叶子文件
            context.assets.open(assetPath).use { input ->
                File(destDir.parentFile, destDir.name).writeBytes(input.readBytes())
            }
            return
        }
        destDir.mkdirs()
        children.forEach { child ->
            val childRel = "$assetPath/$child"
            val subChildren = context.assets.list(childRel) ?: emptyArray()
            if (subChildren.isEmpty()) {
                context.assets.open(childRel).use { input ->
                    File(destDir, child).writeBytes(input.readBytes())
                }
            } else {
                copyAssetTree(context, childRel, File(destDir, child))
            }
        }
    }
}
