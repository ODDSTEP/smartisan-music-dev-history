package com.smartisan.music.online.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.smartisan.music.R
import com.smartisan.music.online.OnlineHttpClient
import com.smartisan.music.online.OnlineResult
import com.smartisan.music.online.plugin.PluginMarket
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanTextSize
import org.json.JSONObject

/**
 * [V161·原生源仓库App内页] 用户吐槽：点「原生源仓库」直接跳外部 GitHub，下载后不知装哪、App 查不到。
 * 改为 App 内页：拉仓库 catalog.json，按列表式 UI 列出全部原生源（名称/类型/能力/内置状态），
 * 点任一源在本页内嵌 WebView 打开其源码目录；底部可在 App 内浏览仓库主页。
 *
 * 架构诚实：原生源是 Kotlin 随包内置、运行时不可下载安装——页面如实标「已内置」，不谎称能装。
 * 真正可下载安装的是 Lazer 社区 Lua 插件，由 PluginMarketPage 负责。
 */
@Composable
internal fun SourceRepoPage(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var sources by remember { mutableStateOf<List<RepoNativeSource>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var webUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        when (val r = OnlineHttpClient.get(PluginMarket.SOURCE_CATALOG_URL)) {
            is OnlineResult.Success -> {
                runCatching {
                    val arr = JSONObject(r.data.body).optJSONArray("nativeSources")
                    val list = mutableListOf<RepoNativeSource>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val caps = o.optJSONArray("capabilities")
                            val capList = mutableListOf<String>()
                            if (caps != null) for (j in 0 until caps.length()) capList += caps.optString(j)
                            list += RepoNativeSource(
                                id = o.optString("id"),
                                name = o.optString("name"),
                                type = o.optString("type"),
                                embedded = o.optBoolean("embedded", true),
                                sourceDir = o.optString("sourceDir"),
                                capabilities = capList,
                            )
                        }
                    }
                    sources = list
                    error = if (list.isEmpty()) "仓库暂无原生源条目" else ""
                }.onFailure { error = "解析失败：${it.message}" }
                loading = false
            }
            is OnlineResult.Error -> {
                error = "仓库连接失败：${r.reason}"
                loading = false
            }
        }
    }

    if (webUrl != null) {
        RepoWebView(url = webUrl!!, onBack = { webUrl = null })
        return
    }

    Column(Modifier.fillMaxSize()) {
        OnlineTitleBar(title = "原生源仓库（GitHub）", onBack = onBack)
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error.isNotEmpty() && sources.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BasicText(error, style = TextStyle(color = colorResource(R.color.setting_item_summary_text_color), fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size)))
            }
            else -> {
                if (error.isNotEmpty()) {
                    BasicText(error, style = TextStyle(color = colorResource(R.color.setting_item_summary_text_color), fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size)), modifier = Modifier.padding(horizontal = dimensionResource(R.dimen.list_item_left_right_margin), vertical = 6.dp))
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    item { OnlineSectionHeader("原生源 · Kotlin 随包内置") }
                    itemsIndexed(sources, key = { _, s -> s.id }) { _, s ->
                        OnlinePlatformRow(
                            label = s.name,
                            value = if (s.embedded) "已内置" else "查看源码",
                        ) {
                            // App 内 WebView 打开该源源码目录，不再跳外部浏览器。
                            webUrl = "$REPO_TREE_URL/${s.sourceDir.trim('/')}"
                        }
                    }
                    item {
                        OnlineSectionHeader("仓库")
                    }
                    item {
                        OnlinePlatformRow(label = "仓库主页（README）", value = "App 内查看") {
                            webUrl = REPO_HOME_URL
                        }
                    }
                    item {
                        OnlineHintText(
                            "原生源为 Kotlin 实现，随 App 编译内置、开箱即用，运行时无需也无法下载安装。" +
                                "本页在 App 内列出仓库托管的原生源代码；如需安装社区插件（Lua），请到「插件市场」。",
                        )
                    }
                }
            }
        }
    }
}

private data class RepoNativeSource(
    val id: String,
    val name: String,
    val type: String,
    val embedded: Boolean,
    val sourceDir: String,
    val capabilities: List<String>,
)

// 复用 OnlineMusicPage 的仓库常量，单一真相源。
private const val REPO_HOME_URL = SOURCE_REPO_URL
private const val REPO_TREE_URL = "$SOURCE_REPO_URL/tree/master"

/** App 内嵌 WebView 浏览仓库页面（避免跳外部浏览器）。 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun RepoWebView(url: String, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        OnlineTitleBar(title = "仓库内容", onBack = onBack)
        AndroidView(
            factory = {
                WebView(it).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    webViewClient = WebViewClient()
                    webChromeClient = WebChromeClient()
                    loadUrl(url)
                }
            },
            update = { it.loadUrl(url) },
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
    }
}
