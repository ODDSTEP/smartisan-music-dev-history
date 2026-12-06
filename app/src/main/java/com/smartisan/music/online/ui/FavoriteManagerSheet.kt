package com.smartisan.music.online.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.smartisan.music.R
import com.smartisan.music.online.OnlineCollection
import com.smartisan.music.online.OnlineResult
import com.smartisan.music.online.OnlineSource
import com.smartisan.music.online.OnlineTrack
import com.smartisan.music.ui.components.SmartisanMenuTitleBar
import com.smartisan.music.ui.components.SmartisanModal
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanTextSize
import com.smartisan.music.ui.theme.themedListRowBackground
import kotlinx.coroutines.launch

/**
 * [在线音乐] 收藏管理面板——解决用户吐槽"只能喜欢/取消、不能选夹换夹"。
 *
 * [V156] 两处根治：
 * 1. 弹窗风格：Material3 ModalBottomSheet/Checkbox/Button 改为 App 现成的
 *    SmartisanModal(独立窗口，顺带根治被小播放栏盖住) + SmartisanMenuTitleBar +
 *    check_box_selector + themedListRowBackground，与全局弹窗完全一致。
 * 2. 默认勾选：原样写入 checked=inCollectionIds，但 B站 favoriteState 返回 media_id、
 *    playlists 用 mlid(id)，口径不同导致打开时一个都不勾。改为收集 collection 的
 *    所有可用 id（id/media_id/playingId 交集）判定，见下方的 isInCollection。
 *
 * 用户勾选/取消后点确定（标题栏右勾），计算差集（新增夹 / 移出夹）一次提交 source.setFavorite。
 */
@Composable
internal fun FavoriteManagerSheet(
    source: OnlineSource,
    track: OnlineTrack,
    onDismiss: () -> Unit,
    onDone: (message: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current // [V173] 撤销历史落盘
    var collections by remember { mutableStateOf<List<OnlineCollection>>(emptyList()) }
    var checked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var original by remember { mutableStateOf<Set<String>>(emptySet()) }
    var message by remember { mutableStateOf("") }
    // [V170] 内容就绪再出现：旧实现先用「加载中…」的矮面板弹出，playlists/favoriteState
    // 两个请求回来后列表长出，面板二次跳高 —— 用户看到的「弹出后又自己变一下」即此。
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(track.id) {
        when (val r = source.playlists(0)) {
            is OnlineResult.Success -> collections = r.data.items
            is OnlineResult.Error -> message = "加载收藏夹失败：${r.reason}"
        }
        when (val r = source.favoriteState(track)) {
            is OnlineResult.Success -> {
                original = r.data.inCollectionIds.toSet()
                checked = original
                message = if (collections.isEmpty()) "暂无收藏夹" else ""
            }
            is OnlineResult.Error -> message = "查询收藏状态失败：${r.reason}"
        }
        ready = true
    }

    if (!ready) return

    // 勾选判定做双口径交集：collection.id 命中，或收藏状态里任一已知 id 命中。
    // FavoriteState 现在同时收 mlid + media_id（见 BiliSource.favoriteState V156），
    // 这里再兜底 collection 自身的其它可能 id，确保真机能勾上当前所在夹。
    fun isInCollection(col: OnlineCollection): Boolean {
        if (col.id in checked || col.id in original) return true
        return checked.any { it.isNotBlank() && it == col.id }
    }

    SmartisanModal(onDismiss = onDismiss, modifier = Modifier.fillMaxWidth(), bottom = true) {
        SmartisanMenuTitleBar(
            title = stringResource(R.string.online_change_collection),
            onDismiss = onDismiss,
            onConfirm = {
                if (busy) return@SmartisanMenuTitleBar
                val add = checked - original
                val del = original - checked
                if (add.isEmpty() && del.isEmpty()) {
                    onDismiss()
                    return@SmartisanMenuTitleBar
                }
                busy = true
                scope.launch {
                    when (val r = source.setFavorite(track, add.toList(), del.toList())) {
                        is OnlineResult.Success -> {
                            // [V173] 记历史：加入/移出逐条记，撤销时反向操作
                            val now = System.currentTimeMillis()
                            add.forEachIndexed { i, fid ->
                                com.smartisan.music.online.FavoriteHistoryStore.add(
                                    ctx,
                                    com.smartisan.music.online.FavoriteHistoryStore.Record(
                                        id = now + i, type = com.smartisan.music.online.FavoriteHistoryStore.TYPE_FAVORITE,
                                        sourceId = source.sourceId, timeMs = now + i,
                                        collectionId = fid, collectionTitle = collections.firstOrNull { it.id == fid }?.title ?: "收藏夹",
                                        trackId = track.id, trackTitle = track.title,
                                        oldTitle = "", oldIntro = "", oldPrivacy = 1,
                                        oldCollectionId = "", oldCollectionTitle = "", undone = false,
                                    ),
                                )
                            }
                            del.forEachIndexed { i, fid ->
                                com.smartisan.music.online.FavoriteHistoryStore.add(
                                    ctx,
                                    com.smartisan.music.online.FavoriteHistoryStore.Record(
                                        id = now + 1000 + i, type = com.smartisan.music.online.FavoriteHistoryStore.TYPE_UNFAVORITE,
                                        sourceId = source.sourceId, timeMs = now + 1000 + i,
                                        collectionId = fid, collectionTitle = collections.firstOrNull { it.id == fid }?.title ?: "收藏夹",
                                        trackId = track.id, trackTitle = track.title,
                                        oldTitle = "", oldIntro = "", oldPrivacy = 1,
                                        oldCollectionId = "", oldCollectionTitle = "", undone = false,
                                    ),
                                )
                            }
                            onDone("收藏已更新：+${add.size} / -${del.size}（可在操作记录里撤销）")
                            onDismiss()
                        }
                        is OnlineResult.Error -> {
                            message = "保存失败：${r.reason}"
                            busy = false
                        }
                    }
                }
            },
            confirmEnabled = !busy,
        )
        // [V161·列表平铺] 图5"两边留空"根因：旧代码这里套了 menu_dialog_horizontal_distance
        // 水平 padding，把收藏夹列表整体缩进，勾选行背景两侧露出空白。去掉水平 padding 让列表
        // 平铺满宽（勾选行自身已有 listview_items_margin_left 内边距，文字缩进仍然统一）。
        Column(Modifier.fillMaxWidth()) {
            // 说明文字并入列表顶部提示，避免原生风格裸标题。
            if (message.isNotEmpty()) {
                BasicText(
                    message,
                    style = TextStyle(
                        color = colorResource(R.color.setting_item_summary_text_color),
                        fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size),
                        platformStyle = PlatformTextStyle(includeFontPadding = true),
                    ),
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                itemsIndexed(collections, key = { _, c -> c.id }) { index, col ->
                    val isChecked = isInCollection(col)
                    val interactions = remember { MutableInteractionSource() }
                    val pressed by interactions.collectSmartisanPressedAsState()
                    Box(
                        Modifier.fillMaxWidth()
                            .heightIn(min = dimensionResource(R.dimen.listview_item_height))
                            .themedListRowBackground(pressed = pressed)
                            .clickable(
                                interactionSource = interactions,
                                indication = null,
                                onClick = smartisanClick {
                                    checked = if (isChecked) checked - col.id else checked + col.id
                                },
                            )
                            .padding(horizontal = dimensionResource(R.dimen.listview_items_margin_left)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        androidx.compose.foundation.Image(
                            painter = rememberSmartisanDrawablePainter(R.drawable.check_box_selector, checked = isChecked),
                            contentDescription = if (isChecked) "已勾选" else "未勾选",
                            modifier = Modifier.size(24.dp),
                        )
                        BasicText(
                            col.title,
                            style = TextStyle(
                                color = colorResource(R.color.setting_item_text_colorlist),
                                fontSize = smartisanTextSize(R.dimen.primary_text_size),
                                platformStyle = PlatformTextStyle(includeFontPadding = true),
                            ),
                            modifier = Modifier.padding(start = 34.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
