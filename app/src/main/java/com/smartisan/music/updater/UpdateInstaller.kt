package com.smartisan.music.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.smartisan.music.diagnostics.AppLog
import java.io.File

/**
 * [在线更新] 应用内安装 APK。
 *
 * - Android 8+ (O) 起需 REQUEST_INSTALL_PACKAGES 权限（已在 Manifest 声明）；
 * - 通过 FileProvider 生成 content:// URI 授权给系统安装器，避免 file:// 暴露；
 * - 具体是否允许"未知来源安装"由系统在安装界面决定，App 只负责正确发起 intent。
 */
object UpdateInstaller {
    private const val TAG = "UpdateInstaller"
    // [V162·解析软件包根治] 全 App 只用单一 FileProvider（.fileprovider）。
    // 旧值 ".update_fileprovider" 与日志/诊断两个 provider 同为 FileProvider 类，
    // 真机上系统把安装 URI 路由到 logfileprovider → authority 校验失败 → 解析软件包失败。
    const val AUTHORITY_SUFFIX = ".fileprovider"

    sealed class InstallResult {
        object Launched : InstallResult()
        data class Failure(val reason: String) : InstallResult()
    }

    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** 打开系统"允许安装未知应用"设置页（当 canInstall=false 时引导用户）。 */
    fun manageUnknownSourcesIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun install(context: Context, apk: File): InstallResult {
        if (!apk.exists()) return InstallResult.Failure("安装包不存在")
        return try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                context.packageName + AUTHORITY_SUFFIX,
                apk,
            )
            val intent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                    }
                }
            context.startActivity(intent)
            AppLog.i(TAG, "已拉起系统安装器: ${apk.name} (${apk.length()} bytes)")
            InstallResult.Launched
        } catch (e: Exception) {
            AppLog.w(TAG, "安装 intent 失败: ${e.message}")
            InstallResult.Failure(e.message ?: "无法拉起安装")
        }
    }
}
