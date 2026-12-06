package com.smartisan.music.online.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.smartisan.music.R
import com.smartisan.music.online.*
import com.smartisan.music.online.OnlineSource.Capability
import com.smartisan.music.ui.components.SmartisanSwitch
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanStateColor
import com.smartisan.music.ui.settings.RowShape
import com.smartisan.music.ui.settings.SettingsRow
import com.smartisan.music.ui.settings.settingsTextStyle
import kotlinx.coroutines.launch

/**
 * [1.4.47·账号集中管理] 设置页「在线音乐账号」卡：各平台登录/退出统一在此，
 * 平台页保持简洁（不再显示登录行）。登录能力按平台 capability 决定扫码/Cookie。
 * [V152·标准卡片返工] 行渲染改为复用设置页标准 SettingsRow/RowShape/settingsTextStyle，
 * 与「界面/关于」等卡的行完全一致（固定行高/统一边距/状态色/跑马灯/置灰），修手绘截字。
 */
@Composable
internal fun OnlineAccountsSection() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by SourceRegistry.sources.collectAsState(initial = emptyList())
    var loginStates by remember { mutableStateOf<Map<String, LoginState>>(emptyMap()) }
    var loginSourceId by remember { mutableStateOf<String?>(null) }
    // [V153·登出二次确认] 已登录行点击不再直接 logout，先弹确认框，避免误触掉登录态。
    var confirmLogout by remember { mutableStateOf<OnlineSource?>(null) }

    LaunchedEffect(sources.map { it.sourceId }) {
        val states = mutableMapOf<String, LoginState>()
        sources.forEach { source ->
            states[source.sourceId] = when (val r = source.loginState()) {
                is OnlineResult.Success -> r.data
                is OnlineResult.Error -> LoginState(false)
            }
        }
        loginStates = states
    }

    if (sources.isEmpty()) {
        OnlineHintText("暂无在线音乐平台，请先在「在线音乐」中安装插件。")
        return
    }

    sources.forEachIndexed { index, source ->
        val state = loginStates[source.sourceId]
        val loggedIn = state?.loggedIn == true
        val nickname = state?.nickname.orEmpty()
        val canLogin = Capability.LOGIN_QR in source.capabilities ||
            Capability.LOGIN_COOKIE in source.capabilities
        val sourceRef = remember { MutableInteractionSource() }
        SettingsRow(
            R.string.online_music, // 占位；titleText 非空优先，不会取该资源
            if (loggedIn && nickname.isNotEmpty()) "已登录：$nickname" else null,
            RowShape.at(index, sources.size),
            canLogin || loggedIn,
            sourceRef,
            Modifier.clickable(
                sourceRef,
                null,
                enabled = canLogin || loggedIn,
                onClick = smartisanClick(if (loggedIn) {
                    { confirmLogout = source }
                } else {
                    { loginSourceId = source.sourceId }
                }),
            ),
            titleText = source.displayName,
        ) {
            StandardRowValue(
                if (loggedIn) "退出" else if (canLogin) "登录" else "不支持",
                arrow = canLogin || loggedIn,
            )
        }
    }

    // [V156·弹窗App风格] 登出二次确认：Material AlertDialog → App 现成确认框。
    confirmLogout?.let { source ->
        OnlineConfirmDialog(
            title = "退出登录",
            message = "确定退出「${source.displayName}」？退出后需重新扫码或粘贴 Cookie 登录。",
            confirmLabel = "退出",
            onConfirm = {
                scope.launch {
                    source.logout()
                    loginStates = loginStates + (source.sourceId to LoginState(false))
                }
            },
            onDismiss = { confirmLogout = null },
        )
    }

    loginSourceId?.let { id ->
        val source = sources.firstOrNull { it.sourceId == id }
        if (source != null) {
            LoginSheet(
                source = source,
                onDismiss = { loginSourceId = null },
                onLoggedIn = { state ->
                    loginStates = loginStates + (source.sourceId to state)
                    loginSourceId = null
                },
            )
        }
    }
}

/**
 * 标准设置行的右侧值：蓝色文字（+可选箭头），与 SettingsValueRow 同款视觉。
 * [V174·主题色] 必须走 smartisanStateColor——它内部对 blue_btn_text_color_selector
 * 做 themedInk 染色，换色彩主题时蓝字跟着变。旧版直接 colorResource 读 selector 默认色，
 * 跳过 themedInk，导致这几个新设置项在别的主题下不变色，与其他设置项"性质不一样"。
 */
@Composable
internal fun RowScope.StandardRowValue(text: String, arrow: Boolean) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectSmartisanPressedAsState()
    val focused by source.collectIsFocusedAsState()
    BasicText(
        text,
        Modifier.padding(end = if (arrow) 2.dp else 10.dp),
        style =
            settingsTextStyle(summary = true)
                .copy(
                    color = smartisanStateColor(
                        R.color.blue_btn_text_color_selector,
                        pressed = pressed,
                        focused = focused,
                    )
                ),
        maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
    )
    if (arrow) {
        androidx.compose.foundation.Image(
            rememberSmartisanDrawablePainterCompat(R.drawable.selector_list_content_item_arrow),
            null,
            contentScale = androidx.compose.ui.layout.ContentScale.Inside,
        )
    }
}

/** 复用组件内的 painter 记忆方法（与设置页同款 selector drawable）。 */
@Composable
private fun rememberSmartisanDrawablePainterCompat(res: Int) =
    com.smartisan.music.ui.components.rememberSmartisanDrawablePainter(res)

/**
 * [1.4.47·插件管理] 设置页「在线音乐」卡内的插件管理区：列出已装插件，
 * 每个可独立启用/停用（默认开可关）+ 卸载。开关写回 PluginManager，
 * 并同步即时生效：停用→从注册表移除；启用→重新加载注册。
 * [V152·标准卡片返工] 行渲染复用设置页标准 SettingsRow/RowShape，修手绘截字。
 */
@Composable
internal fun OnlinePluginManageSection() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val appCtx = context.applicationContext
    var refresh by remember { mutableIntStateOf(0) }
    val installed = remember(refresh) {
        com.smartisan.music.online.plugin.PluginManager.refreshInstalled(appCtx)
        com.smartisan.music.online.plugin.PluginManager.installed.value
    }
    var confirmUninstall by remember { mutableStateOf<com.smartisan.music.online.plugin.PluginManifest?>(null) }

    if (installed.isEmpty()) {
        OnlineHintText("未安装插件。原生平台已内置；插件可在「在线音乐」页的市场安装。")
        return
    }

    installed.forEachIndexed { index, manifest ->
        val enabled = remember(refresh, manifest.id) {
            com.smartisan.music.online.plugin.PluginManager.isEnabled(appCtx, manifest.id)
        }
        fun applyToggle(on: Boolean) {
            com.smartisan.music.online.plugin.PluginManager.setEnabled(appCtx, manifest.id, on)
            scope.launch {
                if (on) {
                    com.smartisan.music.online.plugin.PluginSource.create(appCtx, manifest)
                        ?.let(com.smartisan.music.online.SourceRegistry::register)
                } else {
                    com.smartisan.music.online.SourceRegistry.unregister(manifest.id)
                }
            }
            refresh++
        }
        val sourceRef = remember { MutableInteractionSource() }
        SettingsRow(
            R.string.online_plugin_manage, // 占位；titleText 非空优先
            "v${manifest.version} · ${if (enabled) "已启用" else "已停用"}",
            RowShape.at(index, installed.size),
            true,
            sourceRef,
            Modifier,
            titleText = manifest.name,
        ) {
            BasicText(
                "卸载",
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { confirmUninstall = manifest }.padding(horizontal = 8.dp, vertical = 4.dp),
                style = settingsTextStyle(summary = true)
                    // [V174·主题色] 同样走 smartisanStateColor 让蓝字随主题变，不再 colorResource 绕过 themedInk。
                    .copy(color = smartisanStateColor(R.color.blue_btn_text_color_selector)),
                maxLines = 1,
            )
            SmartisanSwitch(enabled, { applyToggle(it) }, Modifier.clearAndSetSemantics {})
        }
    }

    confirmUninstall?.let { m ->
        OnlineConfirmDialog(
            title = "卸载插件",
            message = "确定卸载「${m.name}」？本地凭据一并清除。",
            confirmLabel = "卸载",
            onConfirm = {
                com.smartisan.music.online.plugin.PluginManager.uninstall(appCtx, m.id)
                com.smartisan.music.online.SourceRegistry.unregister(m.id)
                refresh++
            },
            onDismiss = { confirmUninstall = null },
        )
    }
}
