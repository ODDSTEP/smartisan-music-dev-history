package com.smartisan.music.online.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.smartisan.music.ui.components.smartisanMarquee
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.online.*
import com.smartisan.music.online.OnlineSource.Capability
import com.smartisan.music.playback.LocalPlaybackController
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanTextSize
import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.theme.themedListRowBackground
import kotlinx.coroutines.launch

/**
 * [1.4.47·平台底栏固定项] 平台主页：走「歌曲页同构」的列表 UI。
 *
 * 打开即显示当前平台收藏夹列表（不是先搜索/先登录）；可排序、可编辑收藏夹信息；
 * 点进收藏夹后顶部有「列表播放 / 随机播放」按钮栏，以听视频形式播放整夹。
 * 账号登录/退出已移到设置页，本页保持简洁。
 */
@Composable
internal fun OnlinePlatformPage(
    source: OnlineSource,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = LocalPlaybackController.current

    var collections by remember { mutableStateOf<List<OnlineCollection>>(emptyList()) }
    var message by remember { mutableStateOf("加载中…") }
    var order by remember { mutableStateOf("mtime") }
    var activeCollection by remember { mutableStateOf<OnlineCollection?>(null) }
    var editingCollection by remember { mutableStateOf<OnlineCollection?>(null) }
    var refreshTick by remember { mutableStateOf(0) }

    // 收藏夹列表（登录态下）
    LaunchedEffect(source.sourceId, refreshTick) {
        val state = when (val r = source.loginState()) {
            is OnlineResult.Success -> r.data
            is OnlineResult.Error -> LoginState(false)
        }
        if (!state.loggedIn) {
            collections = emptyList()
            message = "尚未登录 ${source.displayName}，请到「设置 → 在线音乐账号」登录"
            return@LaunchedEffect
        }
        if (Capability.PLAYLISTS in source.capabilities) {
            when (val r = source.playlists(0)) {
                is OnlineResult.Success -> {
                    collections = sortCollections(r.data.items, order)
                    message = if (collections.isEmpty()) "该平台暂无收藏夹" else ""
                }
                is OnlineResult.Error -> message = "加载失败：${r.reason}"
            }
        } else {
            message = "该平台不支持收藏夹列表"
        }
    }

    // 排序切换：支持 COLLECTION_SORT 的平台走服务端收藏夹列表排序偏好（PiliPlus folder/sort），
    // 并重新拉列表反映新顺序；不支持的平台只做本地排序。
    fun applyOrder(next: String) {
        order = next
        collections = sortCollections(collections, next)
        if (Capability.COLLECTION_SORT in source.capabilities) {
            scope.launch {
                source.sortCollectionsList(next) // 失败静默，本地顺序已生效
                refreshTick += 1
            }
        }
    }

    // 返回键：详情先退详情，再退平台页（底栏切回上一目的地由外层处理）
    BackHandler(enabled = activeCollection != null) { activeCollection = null }

    Box(modifier.fillMaxSize().libraryTexture(pageDeep = true)) {
        if (activeCollection != null) {
            CollectionDetailPage(
                source = source,
                collection = activeCollection!!,
                controller = controller,
                onBack = { activeCollection = null },
                onSwitch = { activeCollection = it },
                onEdit = { editingCollection = it },
                message = message,
                onMessage = { message = it },
            )
        } else {
            Column(Modifier.fillMaxSize()) {
                OnlineTitleBar(title = source.displayName, onBack = onBack)
                // [V156·列表铺满] 去掉写死的 61dp 底部占位：外层 destinationSurface 已为底栏留位，
                // 小播放栏是浮动覆盖层（出现时自己浮到内容上方），列表无需再为它预留空白。
                // 旧代码未播放时也留一大块空白纹理，用户实测图1即此。
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                ) {
                    // 排序栏（仅支持排序的平台显示）
                    if (Capability.COLLECTION_SORT in source.capabilities) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(
                                    horizontal = dimensionResource(R.dimen.list_item_left_right_margin),
                                    vertical = 6.dp,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                collectionOrders.forEach { (value, label) ->
                                    // [V156·控件App风格] FilterChip → 复用歌曲页排序栏同款胶囊。
                                    OnlineChoiceChip(
                                        label = label,
                                        selected = order == value,
                                        onClick = { applyOrder(value) },
                                    )
                                }
                            }
                        }
                    }
                    itemsIndexed(collections, key = { _, c -> c.id }) { index, col ->
                        CollectionRow(
                            index = index + 1,
                            collection = col,
                            editable = Capability.COLLECTION_EDIT in source.capabilities,
                            onClick = { activeCollection = col },
                            onEdit = { editingCollection = col },
                        )
                    }
                    if (message.isNotEmpty()) item { OnlineHintText(message) }
                }
            }
        }
    }

    editingCollection?.let { col ->
        CollectionEditSheet(
            source = source,
            collection = col,
            onDismiss = { editingCollection = null },
            onDone = { msg ->
                message = msg
                refreshTick += 1 // 重新拉列表（标题/简介变更即时反映）
            },
        )
    }
}

private val collectionOrders = listOf(
    "mtime" to "最近收藏",
    "view" to "最多播放",
    "pubtime" to "最近投稿",
)

/** 本地排序；服务端排序由 sortCollectionTracks 持久化，这里同步反映当前顺序口径。 */
private fun sortCollections(items: List<OnlineCollection>, order: String): List<OnlineCollection> =
    when (order) {
        "view" -> items.sortedByDescending { it.trackCount }
        else -> items // mtime/pubtime 由接口 order 参数决定，默认顺序即最近收藏
    }

@Composable
private fun CollectionRow(
    index: Int,
    collection: OnlineCollection,
    editable: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    // [V153·列表式UI] 去掉自造淡蓝圆角卡片，改复用歌曲页同款标准列表行背景。
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = dimensionResource(R.dimen.listview_item_height))
            .themedListRowBackground(pressed = pressed)
            .clickable(interactionSource = interactions, indication = null, onClick = smartisanClick(onClick))
            .padding(horizontal = dimensionResource(R.dimen.listview_items_margin_left)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            "$index.",
            style = TextStyle(color = colorResource(R.color.setting_item_summary_text_color), fontSize = 13.sp),
            modifier = Modifier.padding(end = 10.dp),
        )
        Column(Modifier.fillMaxWidth().weight(1f)) {
            BasicText(
                collection.title,
                modifier = Modifier.smartisanMarquee(),
                style = TextStyle(
                    color = colorResource(R.color.setting_item_text_colorlist),
                    fontSize = smartisanTextSize(R.dimen.primary_text_size),
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
            if (collection.trackCount > 0) {
                BasicText(
                    "${collection.trackCount} 首",
                    style = TextStyle(color = colorResource(R.color.setting_item_summary_text_color), fontSize = 12.sp),
                )
            }
        }
        if (editable) {
            Box(
                Modifier.size(40.dp).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = smartisanClick(onEdit),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = rememberSmartisanDrawablePainter(R.drawable.more_select_icon_song_info),
                    contentDescription = "编辑收藏夹",
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}
