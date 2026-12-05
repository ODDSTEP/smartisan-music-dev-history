package com.smartisan.music.online.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.smartisan.music.R
import com.smartisan.music.online.SourceRegistry
import com.smartisan.music.online.plugin.PluginManager
import com.smartisan.music.online.plugin.PluginMarket
import com.smartisan.music.online.plugin.PluginSource
import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.components.smartisanTextSize
import kotlinx.coroutines.launch

/**
 * [在线音乐] Lazer 官方插件市场页。
 *
 * 拉取 https://lazer.naominet.dev/plugin/plugins.json，只列支持 Android 的网关插件
 * （酷狗/YouTube Music/B站等），点击安装：下载 ZIP → SHA-256 校验 → 解压安装 →
 * 注册为在线平台。主题/WS 桥接等非网关插件不在此列（它们不是音源）。
 */
@Composable
internal fun PluginMarketPage(
    onBack: () -> Unit,
    onInstalled: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sourceEntries by remember { mutableStateOf<List<PluginMarket.Entry>>(emptyList()) }
    var lazerEntries by remember { mutableStateOf<List<PluginMarket.Entry>>(emptyList()) }
    var message by remember { mutableStateOf("加载源市场…") }
    var busyId by remember { mutableStateOf<String?>(null) }
    var installedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(Unit) {
        PluginManager.refreshInstalled(context.applicationContext)
        installedIds = PluginManager.installed.value.map { it.id }.toSet()
        // [V159] 自有 GitHub 源仓库优先（原生源·sha256 校验），Lazer 社区市场作补充。
        val sourceIds: Set<String>
        val own = PluginMarket.fetchFromSourceRepo().let(PluginMarket::androidGateways)
        sourceEntries = own
        sourceIds = own.map { it.id }.toSet()
        when (val r = PluginMarket.fetch()) {
            is PluginMarket.FetchResult.Success -> {
                // 自有仓库已提供的平台不再重复列在 Lazer 组
                lazerEntries = PluginMarket.androidGateways(r.entries).filterNot { it.id in sourceIds }
                message = if (own.isEmpty() && lazerEntries.isEmpty()) "暂无支持 Android 的音源" else ""
            }
            is PluginMarket.FetchResult.Failure ->
                message = if (own.isNotEmpty()) "" else "加载失败：${r.reason}"
        }
    }

    // [V159] 两组共用同一安装逻辑（下载+SHA256+注册），仅来源不同。
    fun installEntry(entry: PluginMarket.Entry) {
        if (entry.id in installedIds || busyId != null) return
        busyId = entry.id
        message = "正在安装 ${entry.name}…"
        scope.launch {
            when (val r = PluginMarket.install(context.applicationContext, entry)) {
                is PluginMarket.InstallMarketResult.Success -> {
                    PluginSource.create(context.applicationContext, r.manifest)
                        ?.let(SourceRegistry::register)
                    installedIds = installedIds + entry.id
                    message = "${entry.name} 安装成功，已加入在线平台"
                    busyId = null
                    onInstalled()
                }
                is PluginMarket.InstallMarketResult.Failure -> {
                    message = "安装失败：${r.reason}"
                    busyId = null
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        OnlineTitleBar(title = "源市场", onBack = onBack)
        LazyColumn(Modifier.fillMaxWidth().weight(1f).libraryTexture(pageDeep = true)) {
            // [V160·架构纠偏] 自有仓库托管的其实是 Lazer 兼容的社区插件 ZIP（Lua 网关），
            // 不是 Kotlin 原生源——原生源是随 App 内置的 BiliSource/NeteaseSource，
            // 已在平台列表页单独成组展示。旧文案把插件标成「原生源」是错的，如实改正。
            if (sourceEntries.isNotEmpty()) {
                item { OnlineSectionHeader("自有仓库托管 · Lazer 兼容插件") }
                itemsIndexed(sourceEntries, key = { _, e -> "src_" + e.id }) { _, entry ->
                    val installed = entry.id in installedIds
                    val status = when {
                        busyId == entry.id -> "安装中…"
                        installed -> "已安装"
                        else -> "v${entry.version} · 自有仓库"
                    }
                    OnlineRow(
                        iconRes = R.drawable.morepage_playlist_selector,
                        label = entry.name,
                        value = status,
                        onClick = { installEntry(entry) },
                    )
                }
            }
            // 第二组：Lazer 社区插件（去重后）
            if (lazerEntries.isNotEmpty()) {
                item { Spacer(Modifier.height(12.dp)); OnlineSectionHeader("插件源 · Lazer 社区市场") }
                itemsIndexed(lazerEntries, key = { _, e -> "lazer_" + e.id }) { _, entry ->
                    val installed = entry.id in installedIds
                    val status = when {
                        busyId == entry.id -> "安装中…"
                        installed -> "已安装"
                        else -> "v${entry.version} · ${entry.license.ifEmpty { entry.author }}"
                    }
                    OnlineRow(
                        iconRes = R.drawable.morepage_playlist_selector,
                        label = entry.name,
                        value = status,
                        onClick = { installEntry(entry) },
                    )
                }
            }
            item {
                Spacer(Modifier.height(12.dp))
                Column(Modifier.padding(horizontal = dimensionResource(R.dimen.listview_items_margin_left))) {
                    BasicText(
                        "原生源是随 App 内置的哔哩哔哩/网易云（Kotlin 直连，见平台列表「原生源」分组），" +
                            "源码托管在 GitHub 仓库 chuizi-music-sources，不通过本市场下载安装；" +
                            "本页仅列 Lazer 社区市场（lazer.naominet.dev）的 Lua 插件，安装前校验 SHA-256。",
                        style = TextStyle(
                            color = colorResource(R.color.setting_item_summary_text_color),
                            fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size),
                            platformStyle = PlatformTextStyle(includeFontPadding = true),
                        ),
                    )
                    BasicText(
                        message,
                        style = TextStyle(
                            color = colorResource(R.color.setting_item_summary_text_color),
                            fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size),
                            platformStyle = PlatformTextStyle(includeFontPadding = true),
                        ),
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
