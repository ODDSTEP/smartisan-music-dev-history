package com.smartisan.music.data.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.downloadQualityDataStore by preferencesDataStore("download_quality")

/**
 * [V173] 下载品质：全局默认 + 每平台覆盖。
 * quality: 0=最高可用(默认) 1=高 2=中 3=省空间。
 * 每平台覆盖键 "q_<sourceId>"，未设置(null)时跟随全局。
 */
object DownloadQualityStore {
    private val GlobalKey = intPreferencesKey("global")
    const val HIGHEST = 0
    const val HIGH = 1
    const val MEDIUM = 2
    const val SMALL = 3

    val labels = listOf("最高可用", "高", "中", "省空间")

    fun globalFlow(context: Context): Flow<Int> =
        context.downloadQualityDataStore.data.map { it[GlobalKey] ?: HIGHEST }

    fun platformFlow(context: Context, sourceId: String): Flow<Int?> =
        context.downloadQualityDataStore.data.map { it[intPreferencesKey("q_$sourceId")] }

    suspend fun setGlobal(context: Context, value: Int) {
        context.downloadQualityDataStore.edit { it[GlobalKey] = value.coerceIn(0, 3) }
    }

    suspend fun setPlatform(context: Context, sourceId: String, value: Int?) {
        context.downloadQualityDataStore.edit { prefs ->
            val key = intPreferencesKey("q_$sourceId")
            if (value == null) prefs.remove(key) else prefs[key] = value.coerceIn(0, 3)
        }
    }
}
