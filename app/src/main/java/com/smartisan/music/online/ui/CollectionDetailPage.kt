package com.smartisan.music.online.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.media3.session.MediaController
import com.smartisan.music.R
import com.smartisan.music.online.*
import com.smartisan.music.online.OnlinePlaybackBridge.PlayMode
import com.smartisan.music.ui.components.SmartisanTitleBarAction
import com.smartisan.music.ui.components.TrackActionItem
import com.smartisan.music.ui.components.TrackActionsOverlay
import com.smartisan.music.ui.songs.SmartisanSongRow
import kotlinx.coroutines.launch

/**
 * [V152·收藏夹详情] 列表式 UI：曲目以歌曲页同构的 SmartisanSongRow（白色列表背景）呈现，
 * 支持夹内搜索（只搜本平台本收藏夹，不碰本地库）、上拉分页加载（has_more 驱动），
 * 每首曲目"更多"弹出在线专用菜单（加到下一首/更改收藏夹/取消收藏/查看UP主）。
 */
@Composable
internal fun CollectionDetailPage(
    source: OnlineSource,
    collection: OnlineCollection,
    controller: MediaController?,
    onBack: () -> Unit,
    onSwitch: (OnlineCollection) -> Unit,
    onEdit: (OnlineCollection) -> Unit,
    message: String,
    onMessage: (String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var tracks by remember { mutableStateOf<List<OnlineTrack>>(emptyList()) }
    var localMessage by remember { mutableStateOf("加载中…") }
    var keyword by remember { mutableStateOf("") }
    var page by remember { mutableStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    // 在线菜单状态
    var menuTrack by remember { mutableStateOf<OnlineTrack?>(null) }
    var manageTrack by remember { mutableStateOf<OnlineTrack?>(null) }
    var favoriteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // [V152·查看UP主] 非空时列表显示该UP主在本平台的搜索结果（不是收藏夹内容）
    var artistQuery by remember { mutableStateOf<String?>(null) }

    // 加载/重载（换夹或改 keyword 都从第 0 页开始）；查看UP主时改走平台搜索
    LaunchedEffect(collection.id, keyword, artistQuery) {
        page = 0
        hasMore = false
        loading = true
        if (artistQuery != null) {
            when (val r = source.search(artistQuery!!, 0)) {
                is OnlineResult.Success -> {
                    tracks = r.data.tracks
                    hasMore = false // 平台搜索首屏聚合，无统一分页游标
                    localMessage = if (tracks.isEmpty()) "未找到该UP主的视频" else ""
                }
                is OnlineResult.Error -> localMessage = "搜索失败：${r.reason}"
            }
            loading = false
            return@LaunchedEffect
        }
        when (val r = source.collectionTracks(collection.id, 0, keyword)) {
            is OnlineResult.Success -> {
                tracks = r.data.items
                hasMore = r.data.hasMore
                localMessage = if (tracks.isEmpty()) {
                    if (keyword.isNotEmpty()) "本收藏夹内没有匹配的歌曲" else "该收藏夹为空"
                } else ""
            }
            is OnlineResult.Error -> localMessage = "加载失败：${r.reason}"
        }
        loading = false
    }

    fun loadNextPage() {
        if (loading || !hasMore) return
        loading = true
        val next = page + 1
        scope.launch {
            when (val r = source.collectionTracks(collection.id, next, keyword)) {
                is OnlineResult.Success -> {
                    if (r.data.items.isNotEmpty()) {
                        val existing = tracks.map { it.id }.toSet()
                        tracks = tracks + r.data.items.filterNot { it.id in existing }
                        page = next
                    }
                    hasMore = r.data.hasMore && r.data.items.isNotEmpty()
                }
                else -> Unit
            }
            loading = false
        }
    }

    // 打开菜单时查一次收藏状态（默认勾选=当前所在夹），供"更改收藏夹"用
    LaunchedEffect(menuTrack?.id) {
        val t = menuTrack ?: return@LaunchedEffect
        favoriteIds = when (val r = source.favoriteState(t)) {
            is OnlineResult.Success -> r.data.inCollectionIds.toSet()
            else -> emptySet()
        }
    }

    // 在线专用操作菜单项
    val onlineActions = remember(menuTrack, favoriteIds) {
        val t = menuTrack
        if (t == null) emptyList() else buildList {
            add(
                TrackActionItem(
                    labelRes = R.string.online_add_next,
                    iconRes = R.drawable.more_select_icon_addplay,
                    pressedIconRes = R.drawable.more_select_icon_addplay_down,
                ) {
                    menuTrack = null
                    scope.launch {
                        if (controller == null) {
                            onMessage("播放器未就绪")
                        } else {
                            onMessage(
                                when (val r = OnlinePlaybackBridge.addNext(context, controller, t, source)) {
                                    is OnlineResult.Success -> r.data
                                    is OnlineResult.Error -> "添加失败：${r.reason}"
                                }
                            )
                        }
                    }
                },
            )
            val canManage = com.smartisan.music.online.OnlineSource.Capability.COLLECTION_MANAGE in source.capabilities
            add(
                TrackActionItem(
                    labelRes = R.string.online_change_collection,
                    iconRes = R.drawable.more_select_icon_favorite_add,
                    pressedIconRes = R.drawable.more_select_icon_favorite_add_down,
                    enabled = canManage,
                ) {
                    menuTrack = null
                    manageTrack = t
                },
            )
            add(
                TrackActionItem(
                    labelRes = R.string.online_cancel_favorite,
                    iconRes = R.drawable.more_select_icon_favorite_cancel,
                    pressedIconRes = R.drawable.more_select_icon_favorite_cancel_down,
                    enabled = canManage && favoriteIds.isNotEmpty(),
                ) {
                    menuTrack = null
                    scope.launch {
                        val del = favoriteIds.toList()
                        onMessage(
                            when (val r = source.setFavorite(t, emptyList(), del)) {
                                is OnlineResult.Success -> "已取消收藏，正在刷新列表"
                                is OnlineResult.Error -> "取消收藏失败：${r.reason}"
                            }
                        )
                        // 取消后从当前列表移除该曲（若在夹内）
                        tracks = tracks.filterNot { it.id == t.id }
                    }
                },
            )
            if (t.artist.isNotBlank()) {
                add(
                    TrackActionItem(
                        labelRes = R.string.online_view_uploader,
                        iconRes = R.drawable.more_select_icon_artist,
                    ) {
                        artistQuery = t.artist
                        menuTrack = null
                    },
                )
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        OnlineTitleBar(
            title = if (artistQuery != null) "UP主：${artistQuery}" else collection.title,
            onBack = {
                if (artistQuery != null) artistQuery = null else onBack()
            },
            actions = if (artistQuery == null && com.smartisan.music.online.OnlineSource.Capability.COLLECTION_EDIT in source.capabilities) {
                listOf(
                    SmartisanTitleBarAction(
                        iconRes = R.drawable.more_select_icon_song_info,
                        contentDescription = "编辑收藏夹",
                        onClick = { onEdit(collection) },
                    ),
                )
            } else emptyList(),
        )
        // 夹内搜索框（只搜本平台本收藏夹）；查看UP主模式下隐藏
        if (artistQuery == null) {
            OnlineCollectionSearchBar(
                keyword = keyword,
                onKeywordChange = { keyword = it },
            )
        }
        // [1.4.47·复用现成栏] 直接用歌曲页同款 LibraryPlayActions。
        com.smartisan.music.ui.library.LibraryPlayActions(
            enabled = tracks.isNotEmpty(),
            onPlay = {
                if (tracks.isNotEmpty()) {
                    scope.launch {
                        onMessage(
                            when (val r = playTracks(tracks, source, context, controller, mode = PlayMode.SEQUENTIAL)) {
                                is OnlineResult.Success -> "已开始播放 ${r.data} 首"
                                is OnlineResult.Error -> "播放失败：${r.reason}"
                            }
                        )
                    }
                }
            },
            onShuffle = {
                if (tracks.isNotEmpty()) {
                    scope.launch {
                        onMessage(
                            when (val r = playTracks(tracks, source, context, controller, mode = PlayMode.SHUFFLE)) {
                                is OnlineResult.Success -> "已随机播放 ${r.data} 首"
                                is OnlineResult.Error -> "播放失败：${r.reason}"
                            }
                        )
                    }
                }
            },
        )
        // [V156·列表铺满] 去掉写死的 61dp 底部占位：外层 destinationSurface 已为底栏留位，
        // 小播放栏是浮动覆盖层（出现时自己浮到内容上方），列表无需再为它预留空白。
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
        ) {
            itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
                SmartisanSongRow(
                    item = OnlinePlaybackBridge.buildPlaceholderMediaItem(track),
                    onClick = {
                        scope.launch {
                            onMessage("正在解析播放地址…")
                            onMessage(
                                when (val r = playTracks(
                                    listOf(track) + tracks.drop(index + 1),
                                    source, context, controller, mode = PlayMode.SEQUENTIAL,
                                )) {
                                    is OnlineResult.Success -> "正在播放：${track.title}"
                                    is OnlineResult.Error -> "播放失败：${r.reason}（可试试 Cookie 登录或换一首）"
                                }
                            )
                        }
                    },
                    onMoreClick = { menuTrack = track },
                    showVisibilityEye = false,
                    subtitle = track.artist,
                )
            }
            // 上拉加载更多
            if (hasMore) {
                item {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        LaunchedEffect(Unit) { loadNextPage() }
                        BasicText(
                            if (loading) "加载中…" else "上拉加载更多",
                            style = TextStyle(
                                color = androidx.compose.ui.res.colorResource(R.color.setting_item_summary_text_color),
                                fontSize = 12.sp,
                                platformStyle = PlatformTextStyle(includeFontPadding = true),
                            ),
                        )
                    }
                }
            }
            if (localMessage.isNotEmpty()) item { OnlineHintText(localMessage) }
            if (message.isNotEmpty() && message != localMessage) item { OnlineHintText(message) }
        }
    }

    // 在线曲目操作菜单
    TrackActionsOverlay(
        visible = menuTrack != null,
        actions = onlineActions,
        onDismissRequest = { menuTrack = null },
        // [V153·菜单被挡] 与 MusicAppShell 的外壳调用一致：必须 fillMaxSize + zIndex 抬到
        // 播放栏/底栏之上，否则菜单面板被压在下面只露出标题。
        modifier = Modifier.fillMaxSize().zIndex(6f),
    )
    // 更改收藏夹面板
    manageTrack?.let { t ->
        FavoriteManagerSheet(
            source = source,
            track = t,
            onDismiss = { manageTrack = null },
            onDone = { msg ->
                onMessage("$msg，正在刷新列表")
                // 刷新当前列表以反映收藏变化
                scope.launch {
                    when (val r = source.collectionTracks(collection.id, 0, keyword)) {
                        is OnlineResult.Success -> tracks = r.data.items
                        else -> Unit
                    }
                }
            },
        )
    }
}

/** [V153·复用现成胶囊搜索框] 用全局搜索同款 SearchField，只把关键字交给 collectionTracks 做夹内过滤。 */
@Composable
private fun OnlineCollectionSearchBar(
    keyword: String,
    onKeywordChange: (String) -> Unit,
) {
    var text by remember { mutableStateOf(keyword) }
    Box(
        Modifier.fillMaxWidth()
            .padding(horizontal = dimensionResource(R.dimen.list_item_left_right_margin), vertical = 6.dp),
    ) {
        com.smartisan.music.ui.search.SearchField(
            value = text,
            onValueChange = { text = it },
            onSearch = { onKeywordChange(text.trim()) },
        )
    }
}
