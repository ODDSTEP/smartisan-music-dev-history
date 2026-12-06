package com.smartisan.music.online

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smartisan.music.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [1.4.47·平台底栏固定项] 用户勾选固定到主底栏的在线平台。
 *
 * 独立于本地导航布局（NavigationLayout 管 7 个可移动本地目的地 + More），
 * 平台是动态安装的，不能塞进 MusicDestination enum，因此用本存储单独管理。
 * 默认固定两个内置原生平台（B站/网易云），用户可在导航编辑器里增删。
 */
class OnlineDockStore(private val context: Context) {
    val dockedSourceIds: Flow<List<String>> =
        context.onlineDockDataStore.data.map { prefs ->
            (prefs[DockedKey] ?: DefaultDocked).toList()
        }

    suspend fun setDocked(ids: Collection<String>) {
        context.onlineDockDataStore.edit { prefs ->
            prefs[DockedKey] = ids.toSet()
        }
    }

    companion object {
        val DefaultDocked = setOf("bilibili", "netease")
    }
}

private val Context.onlineDockDataStore by preferencesDataStore(name = "online_dock")
private val DockedKey = stringSetPreferencesKey("docked_source_ids_v1")

/** 底栏上的一个在线平台固定项。 */
data class OnlineDockTab(
    val sourceId: String,
    val label: String,
    val iconRes: Int,
)

/**
 * 由 source 生成底栏项：**名称必须用平台显示名**（与设置-在线音乐卡片一致），
 * 不得自造「B站/网易」这类短名（用户明确要求：卡片里叫什么，底栏就叫什么）。
 */
internal fun onlineDockTabOf(source: OnlineSource): OnlineDockTab =
    OnlineDockTab(
        sourceId = source.sourceId,
        label = source.displayName,
        iconRes = platformIconFor(source.sourceId),
    )

/** 底栏短名：图标下 9sp 一行放得下；长名用通用简称。 */
internal fun platformShortLabel(sourceId: String, displayName: String): String {
    val id = sourceId.lowercase()
    return when {
        id.contains("bilibili") -> "B站"
        id.contains("netease") || id.contains("cloudmusic") -> "网易"
        id.contains("kugou") -> "酷狗"
        id.contains("youtube") || id.contains("ytm") -> "YT"
        id.contains("applemusic") || id.contains("apple") -> "Apple"
        id.contains("spotube") || id.contains("spotify") -> "Spotify"
        else -> displayName.take(4)
    }
}

/**
 * [1.4.47·图标按底栏风格重绘] 返回平台图标 selector（常态灰 #D0D0D0 / 选中红 #F4455D，
 * 与底栏 tabbar_*_selector 完全同构），元素取自各平台 LOGO，线条/大小对齐底栏。
 * 选中态由 rememberSmartisanDrawablePainter 的 state 驱动自动切到 down 图。
 */
internal fun platformIconFor(sourceId: String): Int {
    val id = sourceId.lowercase()
    return when {
        id.contains("bilibili") -> R.drawable.online_icon_bilibili_selector
        id.contains("netease") || id.contains("cloudmusic") -> R.drawable.online_icon_netease_selector
        id.contains("kugou") -> R.drawable.online_icon_kugou_selector
        id.contains("youtube") || id.contains("ytm") -> R.drawable.online_icon_youtube_selector
        id.contains("applemusic") || id.contains("apple") -> R.drawable.online_icon_applemusic_selector
        id.contains("spotube") || id.contains("spotify") -> R.drawable.online_icon_spotube_selector
        else -> R.drawable.morepage_playlist_selector
    }
}
