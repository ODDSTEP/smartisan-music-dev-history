package com.smartisan.music.online.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.smartisan.music.R
import com.smartisan.music.online.*
import com.smartisan.music.online.bilibili.BiliSource
import com.smartisan.music.online.netease.NeteaseSource
import com.smartisan.music.online.plugin.PluginManager
import com.smartisan.music.online.plugin.PluginSource
import com.smartisan.music.playback.LocalPlaybackController
import com.smartisan.music.ui.components.SmartisanTitleBar
import com.smartisan.music.ui.components.SmartisanTitleBarAction
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanStateColor
import com.smartisan.music.ui.components.smartisanTextSize
import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.settings.RowShape
import com.smartisan.music.ui.settings.SettingsRow
import com.smartisan.music.ui.theme.monetSurfaceContainer
import kotlinx.coroutines.launch

/** [V159] 原生源仓库：4 平台源 ZIP + catalog.json 的托管地（区别于 App 本体源码主仓库）。 */
internal const val SOURCE_REPO_URL = "https://github.com/ODDSTEP/chuizi-music-sources"

/**
 * [在线音乐] 在线音乐全屏页。
 *
 * 视觉语言完全复用 More 页/设置页：SmartisanTitleBar + libraryTexture +
 * themedListRowBackground/smartisanStateColor/smartisanClick + 分组标题栏。
 * 内部用轻量状态栈路由：平台列表 → 平台详情（登录/搜索/收藏夹）→ 歌单歌曲。
 */
@Composable
internal fun OnlineMusicPage(
    active: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentSourceId by remember { mutableStateOf<String?>(null) }
    var collection by remember { mutableStateOf<OnlineCollection?>(null) }
    var showMarket by remember { mutableStateOf(false) }
    // [V161·原生源仓库App内页] 点「原生源仓库」不再跳外部浏览器，改为 App 内页列出仓库原生源。
    var showSourceRepo by remember { mutableStateOf(false) }

    // 初始化平台：原生 B站/网易云 + 已启用的插件
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        if (SourceRegistry.sources.value.isEmpty()) {
            // [1.4.47·全平台原生化] 走统一 Bootstrap：释放内置源 + 注册原生 + 已装插件。
            com.smartisan.music.online.SourceBootstrap.ensureRegistered(context.applicationContext)
        }
    }

    if (!active) return

    // [1.4.46·返回导航根治] 本页内部有 3 级状态栈，必须逐级消费系统返回键，
    // 否则会被外层 MorePage/SettingsPage 的 BackHandler 一次吃回主界面。
    // 子 BackHandler 比父级后注册、优先级更高，enabled 时先于外层触发。
    BackHandler(enabled = collection != null) { collection = null }
    BackHandler(enabled = collection == null && currentSourceId != null) { currentSourceId = null }
    BackHandler(enabled = collection == null && currentSourceId == null && showMarket) { showMarket = false }
    BackHandler(enabled = collection == null && currentSourceId == null && !showMarket && showSourceRepo) { showSourceRepo = false }

    Box(modifier.fillMaxSize().libraryTexture(pageDeep = true)) {
        when {
            collection != null -> {
                CollectionPage(
                    source = SourceRegistry.get(collection!!.sourceId),
                    collection = collection!!,
                    onBack = { collection = null },
                    onSwitchCollection = { collection = it },
                )
            }
            currentSourceId != null -> {
                val source = SourceRegistry.get(currentSourceId!!)
                if (source == null) {
                    currentSourceId = null
                } else {
                    PlatformDetailPage(
                        source = source,
                        onBack = { currentSourceId = null },
                        onOpenCollection = { collection = it },
                    )
                }
            }
            else -> {
                if (showSourceRepo) {
                    SourceRepoPage(onBack = { showSourceRepo = false })
                } else if (showMarket) {
                    PluginMarketPage(
                        onBack = { showMarket = false },
                        onInstalled = { /* 新插件已在注册表，返回平台列表即刷新 */ showMarket = false },
                    )
                } else {
                    PlatformListPage(
                        onBack = onClose,
                        onOpenSource = { currentSourceId = it },
                        onOpenMarket = { showMarket = true },
                        onOpenSourceRepo = { showSourceRepo = true },
                    )
                }
            }
        }
    }
}

/** 平台列表页。 */
@Composable
private fun PlatformListPage(
    onBack: () -> Unit,
    onOpenSource: (String) -> Unit,
    onOpenMarket: () -> Unit,
    onOpenSourceRepo: () -> Unit,
) {
    val sources by SourceRegistry.sources.collectAsState(initial = emptyList())
    // [V161·列表式UI] 平台行改平铺 OnlinePlatformRow（对齐「更多」页），分组标题改灰底标题栏。
    // [V156·原生源/插件源分组] 用户反馈"只有 Lazer 插件源、找不到原生源入口"。按架构铁律把两类
    // 来源分开列：原生源（本项目 GitHub 仓库内置）=isNativeSource；插件源（Lazer 市场安装）=其余。
    // 并补「原生源仓库」入口，直达本项目 GitHub Releases 查看/下载内置源随包版本。
    val nativeSources = remember(sources) { sources.filter(SourceRegistry::isNativeSource) }
    val pluginSources = remember(sources) { sources.filterNot(SourceRegistry::isNativeSource) }
    Column(Modifier.fillMaxSize()) {
        OnlineTitleBar(title = stringResource(R.string.online_music), onBack = onBack)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f).libraryTexture(pageDeep = true),
        ) {
            item { OnlineSectionHeader("原生源 · 本项目 GitHub 仓库") }
            itemsIndexed(nativeSources, key = { _, s -> s.sourceId }) { _, source ->
                // [V161·列表式UI] 卡片式 SettingsRow+RowShape → 平铺 OnlinePlatformRow。
                OnlinePlatformRow(label = source.displayName, value = capabilitySummary(source)) {
                    onOpenSource(source.sourceId)
                }
            }
            // [V161·原生源仓库App内页] 不再跳外部浏览器（用户吐槽"下载了不知道装哪、App 查不到"），
            // 改为 App 内 SourceRepoPage：列出仓库原生源、点击校验 SHA-256 安装、装完注册表可查。
            item {
                OnlinePlatformRow(label = "原生源仓库（GitHub）", value = "查看/下载/安装") {
                    onOpenSourceRepo()
                }
            }
            item {
                Spacer(Modifier.height(16.dp))
                OnlineSectionHeader("插件源 · Lazer 社区市场")
            }
            itemsIndexed(pluginSources, key = { _, s -> s.sourceId }) { _, source ->
                OnlinePlatformRow(label = source.displayName, value = capabilitySummary(source)) {
                    onOpenSource(source.sourceId)
                }
            }
            item {
                OnlinePlatformRow(label = "插件市场", value = "Lazer 官方", onClick = onOpenMarket)
            }
            item {
                Spacer(Modifier.height(16.dp))
                OnlineHintText(
                    "在线音乐为实验功能：登录与播放依赖第三方接口，版权/会员权益以平台为准。" +
                        "账号凭据仅保存在本机，不上传。原生源随 App 内置、来自本项目 GitHub 仓库；" +
                        "插件来自 Lazer 社区市场，安装前校验 SHA-256。",
                )
            }
        }
    }
}

private fun capabilitySummary(source: OnlineSource): String = buildString {
    if (OnlineSource.Capability.SEARCH in source.capabilities) append("搜索 ")
    if (OnlineSource.Capability.PLAYLISTS in source.capabilities) append("收藏夹 ")
    if (OnlineSource.Capability.LOGIN_QR in source.capabilities) append("扫码登录")
}
