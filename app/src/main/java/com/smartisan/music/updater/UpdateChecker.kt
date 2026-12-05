package com.smartisan.music.updater

import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

/**
 * [在线更新] 检查 GitHub Releases。
 *
 * 借鉴 Lazer `update_checker.dart`：
 * - 请求 `releases?per_page=100`，8s 超时；
 * - 跳过 draft / 非法 tag / 无 APK 的 release；
 * - 取版本号最大者，且与当前版本比较（仅当远端 > 本地才有更新）；
 * - 国内 GitHub CDN 常连不上，下载走 gh-proxy 镜像（在 [UpdateDownloader]）。
 *
 * 网络异常一律返回 [CheckResult.Error]，由 UI 静默处理，绝不打断播放。
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"
    const val REPOSITORY = "ODDSTEP/SmartisanMusic-Revived"
    const val REPO_URL = "https://github.com/$REPOSITORY"
    const val RELEASES_URL = "https://github.com/$REPOSITORY/releases"

    private const val API_URL = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    sealed class CheckResult {
        data class UpdateAvailable(val release: ReleaseInfo) : CheckResult()
        object UpToDate : CheckResult()
        data class Error(val reason: String) : CheckResult()
    }

    suspend fun check(current: UpdateVersion, currentIsPre: Boolean = false): CheckResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val request =
                    Request.Builder()
                        .url(API_URL)
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "ChuiziMusic-UpdateChecker")
                        .get()
                        .build()
                val body = client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext CheckResult.Error("HTTP ${resp.code}")
                    resp.body?.string() ?: return@withContext CheckResult.Error("空响应")
                }
                val arr = JSONArray(body)
                var best: ReleaseInfo? = null
                for (i in 0 until arr.length()) {
                    val info = ReleaseInfo.fromJson(arr.optJSONObject(i) ?: continue) ?: continue
                    if (info.draft) continue
                    val v = info.version ?: continue
                    // 预发布：当前是正式版时跳过远端的 preRelease
                    if (info.prerelease && !currentIsPre) continue
                    if (v <= current) continue
                    if (info.bestApk(emptyList()) == null) continue // 无 APK 不提示
                    if (best == null || v > (best.version ?: continue)) best = info
                }
                if (best == null) CheckResult.UpToDate else CheckResult.UpdateAvailable(best)
            }.getOrElse { e ->
                AppLog.w(TAG, "检查更新失败: ${e.message}")
                CheckResult.Error(e.message ?: "网络不可用")
            }
        }
}
