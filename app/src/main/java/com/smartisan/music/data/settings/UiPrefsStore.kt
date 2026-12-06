package com.smartisan.music.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

private val Context.uiPrefsDataStore by preferencesDataStore(name = "ui_prefs")

/**
 * [V170] 界面级偏好，与音频/播放设置分开存放，避免把「看不看某个页面」混进音质配置。
 *
 * - [sponsorHidden]：用户在「支持开发者」页点「不再显示」后永久隐藏，设置页入口一并消失。
 * - [logEnabled]：是否记录运行日志。默认开；关闭后 [com.smartisan.music.diagnostics.AppLog]
 *   连 logcat 都不再输出，文件不再增长（省空间，也避免关掉后仍留隐私痕迹）。
 */
object UiPrefsStore {

    private val SponsorHiddenKey = booleanPreferencesKey("sponsor_hidden")
    private val LogEnabledKey = booleanPreferencesKey("log_enabled")

    fun sponsorHidden(context: Context): Flow<Boolean> =
        context.uiPrefsDataStore.data.map { it[SponsorHiddenKey] ?: false }

    suspend fun setSponsorHidden(context: Context, hidden: Boolean) {
        context.uiPrefsDataStore.edit { it[SponsorHiddenKey] = hidden }
    }

    fun logEnabled(context: Context): Flow<Boolean> =
        context.uiPrefsDataStore.data.map { it[LogEnabledKey] ?: true }

    suspend fun setLogEnabled(context: Context, enabled: Boolean) {
        context.uiPrefsDataStore.edit { it[LogEnabledKey] = enabled }
        // [V172·开关立即生效] 旧实现只写预置，不同步 AppLog.enabled（注释说同步、代码没做）：
        // 设置页关掉/打开日志开关，实际写入行为完全不变。这里立即落值。
        com.smartisan.music.diagnostics.AppLog.enabled = enabled
        if (enabled) {
            com.smartisan.music.diagnostics.AppLog.i("AppLog", "运行日志已开启")
        }
    }

    /**
     * 冷启动同步应用一次日志开关。
     *
     * 日志写入是同步热路径（[com.smartisan.music.diagnostics.AppLog.write]），不能每行都走
     * suspend 的 DataStore，所以这里在启动时读一次落进内存标志；之后由设置页切换时同步更新。
     * 只在 Application.onCreate 调用一次，与项目内 StatusBarStyleStore / SongListMemoryStore
     * 的 initialize 同一惯例。
     */
    fun applyLogEnabled(context: Context) {
        val on = runCatching { runBlocking { logEnabled(context).first() } }.getOrDefault(true)
        com.smartisan.music.diagnostics.AppLog.enabled = on
    }
}
