package com.smartisan.music.ui.settings

import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.theme.monetContentBackground
import com.smartisan.music.ui.theme.themedAccent
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.ui.library.cardTextureMonet
import com.smartisan.music.data.memory.insight
import com.smartisan.music.data.settings.*
import com.smartisan.music.ui.components.*
import com.smartisan.music.ui.navigation.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import com.smartisan.music.ui.theme.themedInkRes
@Composable
internal fun SettingsScaffold(
    active: Boolean,
    title: String,
    onClose: () -> Unit,
    modifier: Modifier,
    complete: Boolean = false,
    // [1.4.23·EQ固定频响] 固定在顶部、不随下方选项滚动的卡片（如均衡器频响曲线）。
    // 渲染在滚动 Column 之外，因此上下滑时纹丝不动。默认空，不影响其它设置页。
    pinnedHeader: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    Column(modifier.fillMaxSize().libraryTexture(pageDeep = true)) {
        if (active) {
            val close =
                SmartisanTitleBarAction(
                    if (complete) R.drawable.standard_icon_complete_selector
                    else R.drawable.standard_icon_back_selector,
                    stringResource(if (complete) R.string.done else R.string.back),
                    onClose,
                )
            SmartisanTitleBar(
                title,
                navigationIcon = if (complete) null else close,
                action = if (complete) close else null,
            )
            // 固定头部：置于滚动容器之外，背景与滚动区一致，保证视觉连续。
            Column(
                Modifier.fillMaxWidth()
                    .libraryTexture(pageDeep = true)
                    .padding(horizontal = dimensionResource(R.dimen.list_item_left_right_margin)),
                content = pinnedHeader,
            )
            Column(
                Modifier.fillMaxWidth()
                    .weight(1f)
                    .libraryTexture(pageDeep = true)
                    .verticalScroll(scroll)
                    .padding(horizontal = dimensionResource(R.dimen.list_item_left_right_margin)),
                content = content,
            )
        }
    }
}

@Composable
internal fun SettingsGap() {
    Spacer(Modifier.height(dimensionResource(R.dimen.list_item_vertical_gap)))
}

/**
 * [v21·设置卡片三角 / v24 形状回退] 标题右侧的实心三角：展开态尖朝下(▼)、收起态尖朝上(▲)。
 * 颜色用标题同款 summary 文字色、紧贴标题尾部。用 Canvas 画实心三角形，
 * [v24 返工] 宽高比对齐 v19 原三角真实比例 1.75:1（CaretAspect），与排序栏三角统一。
 */
@Composable
internal fun ExpandTriangle(expanded: Boolean) {
    val tint = colorResource(R.color.setting_item_summary_text_color)
    val w = 9.dp
    // [v24 返工] 对齐 v19 原三角 1.75:1（原 1.65 是重画时的错误值）
    val h = w / com.smartisan.music.ui.theme.CaretAspect
    // [1.4.24·R22] 形状与 9dp 尺寸完全不变，只把绘制换成统一矢量组件：
    // 三个顶点倒圆 + 极细同色描边压实抗锯齿边缘，解决"密度不够/发虚"的观感。
    // 均衡器等二级页的卡片标题都走 SettingsSection → 这里，一处生效全局一致。
    com.smartisan.music.ui.components.SmartisanCaret(
        pointingDown = expanded,
        contentWidth = w,
        modifier = Modifier.size(w, h),
        color = tint,
    )
}

/**
 * [v19·设置卡片 / v20 返工] 带标题卡片统一入口。
 * - 用户要求：所有「有标题」的卡片都能展开/收起，默认展开，点标题行切换。
 * - [v20 间距返工] 用户指出"调相等不是设为0"：v19 删掉上方间距塌陷=0 是错的。
 *   现在标题上方留 7dp、标题行 bottom 7dp，二者相等且都非 0，标题整体上移。
 * - [v20 折叠记忆] 展开/收起状态按标题 key 落盘 SharedPreferences，下次打开保持。
 */
@Composable
internal fun SettingsSection(title: Int, content: @Composable ColumnScope.() -> Unit) {
    val context = LocalContext.current
    val key = remember(title) { context.resources.getResourceEntryName(title) }
    var expanded by rememberSaveable(key) {
        mutableStateOf(
            com.smartisan.music.data.settings.SettingsSectionExpandStore.get(context, key, true)
        )
    }
    // [v20 间距返工] 上方明确 7dp，与标题行 bottom 7dp 相等（都非 0）。
    Spacer(Modifier.height(7.dp))
    Row(
        Modifier.fillMaxWidth()
            .clickable {
                expanded = !expanded
                com.smartisan.music.data.settings.SettingsSectionExpandStore.set(context, key, expanded)
            }
            .padding(start = 18.dp, end = 18.dp, top = 0.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            stringResource(title),
            style = settingsTextStyle(summary = true).copy(fontWeight = FontWeight.Bold),
        )
        Spacer(Modifier.width(5.dp))
        ExpandTriangle(expanded)
    }
    if (expanded) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

/**
 * [1.4.23·长列表折叠] V4/AutoEQ 预设多达 20/59 项，全部摊开让用户"翻着难受"。
 * 默认折叠只显示一行标题 + 当前选中项摘要，点击展开；当前选中项属于本组时默认展开，
 * 避免用户选了却被折叠藏起来看不到高亮。
 * [v20·对齐返工] 标题行内边距与 SettingsSection 完全一致（上方 7dp、top 0、bottom 7dp），
 * 三角改为跟在标题文字后面（不再对齐两行整体居中，否则会飘到标题与摘要之间）。
 * [v20·折叠记忆] 与 SettingsSection 同一套落盘：用户点过就按用户的来，没点过才用
 * expandedByDefault（选中项在本组时自动展开）。
 */
@Composable
internal fun CollapsibleSettingsSection(
    title: Int,
    summary: String,
    expandedByDefault: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val context = LocalContext.current
    val key = remember(title) { context.resources.getResourceEntryName(title) }
    var expanded by rememberSaveable(key) {
        mutableStateOf(
            com.smartisan.music.data.settings.SettingsSectionExpandStore.getOrNull(context, key)
                ?: expandedByDefault
        )
    }
    Spacer(Modifier.height(7.dp))
    Column(
        Modifier.fillMaxWidth()
            .clickable {
                expanded = !expanded
                com.smartisan.music.data.settings.SettingsSectionExpandStore.set(context, key, expanded)
            }
            .padding(start = 18.dp, end = 18.dp, top = 0.dp, bottom = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                stringResource(title),
                style = settingsTextStyle(summary = true).copy(fontWeight = FontWeight.Bold),
            )
            Spacer(Modifier.width(5.dp))
            ExpandTriangle(expanded)
        }
        if (!expanded && summary.isNotBlank()) {
            BasicText(summary, style = settingsTextStyle(summary = true))
        }
    }
    if (expanded) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun SettingsValueRow(
    title: Int,
    value: String,
    arrow: Boolean,
    shape: RowShape,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectSmartisanPressedAsState()
    val focused by source.collectIsFocusedAsState()
    SettingsRow(
        title,
        null,
        shape,
        true,
        source,
        Modifier.clickable(source, null, onClick = smartisanClick(onClick)),
    ) {
        BasicText(
            value,
            Modifier.padding(end = if (arrow) 2.dp else 10.dp),
            style =
                settingsTextStyle(summary = true)
                    .copy(
                        color =
                            smartisanStateColor(
                                R.color.blue_btn_text_color_selector,
                                pressed = pressed,
                                focused = focused,
                            )
                    ),
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
        if (arrow)
            Image(
                rememberSmartisanDrawablePainter(
                    R.drawable.selector_list_content_item_arrow,
                    pressed = pressed,
                    focused = focused,
                ),
                null,
                contentScale = ContentScale.Inside,
            )
    }
}

@Composable
internal fun SettingsChoiceRow(
    title: Int,
    value: String,
    summary: String?,
    shape: RowShape,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectSmartisanPressedAsState()
    val focused by source.collectIsFocusedAsState()
    SettingsRow(
        title,
        summary,
        shape,
        true,
        source,
        Modifier.clickable(source, null, onClick = smartisanClick(onClick)),
    ) {
        BasicText(
            value,
            Modifier.padding(end = 2.dp),
            style =
                settingsTextStyle(summary = true)
                    .copy(
                        color =
                            smartisanStateColor(
                                R.color.blue_btn_text_color_selector,
                                pressed = pressed,
                                focused = focused,
                            )
                    ),
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
        Image(
            rememberSmartisanDrawablePainter(
                R.drawable.selector_list_content_item_arrow,
                pressed = pressed,
                focused = focused,
            ),
            null,
            contentScale = ContentScale.Inside,
        )
    }
}

@Composable
internal fun SettingsSwitchRow(
    title: Int,
    checked: Boolean,
    shape: RowShape,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    lockedSummary: String? = null,
    summary: String? = null,
    /** [1.4.47] 动态标题（在线平台名），非空时优先于 stringResource(title)。 */
    titleText: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val switchState = rememberSmartisanSwitchState(checked, enabled, onChange)
    SettingsRow(
        title,
        summary,
        shape,
        enabled || lockedSummary != null,
        source,
        Modifier.toggleable(
            checked,
            source,
            null,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = { switchState.toggle() },
        ),
        titleAlpha = if (enabled || lockedSummary != null) 1f else 0.55f,
        titleText = titleText,
    ) {
        if (lockedSummary != null)
            BasicText(
                lockedSummary,
                // [1.4.24·R34] 置灰原因也走统一跑马灯：超长时滚动而不是硬切半个字。
                Modifier.padding(end = 2.dp).smartisanMarquee(),
                style = settingsTextStyle(summary = true),
                maxLines = 1,
                softWrap = false,
            )
        SmartisanSwitch(checked, onChange, Modifier.clearAndSetSemantics {}, enabled, switchState)
    }
}

/**
 * 带弹窗说明的开关行（1.2.3）：小字描述太长会被裁剪，观感差，
 * 所以行内不再放描述；切换开关时弹出与 App 风格一致的说明弹窗，
 * 显示"开启后 / 关闭后"的行为描述。
 */
@Composable
internal fun SettingsSwitchDialogRow(
    title: Int,
    checked: Boolean,
    shape: RowShape,
    onChange: (Boolean) -> Unit,
    descOn: Int,
    descOff: Int,
    summary: String? = null,
    // [1.4.9·G-50] 支持按 flavor 置灰（A 版无 UAC 会话，独占性能优先开关是空转假开关）。
    enabled: Boolean = true,
    lockedSummary: String? = null,
) {
    var showDesc by remember { mutableStateOf(false) }
    var lastEnabled by remember { mutableStateOf(checked) }
    SettingsSwitchRow(
        title,
        checked,
        shape,
        { enabled ->
            lastEnabled = enabled
            onChange(enabled)
            showDesc = true
        },
        enabled = enabled,
        lockedSummary = lockedSummary,
        summary = summary,
    )
    if (showDesc) {
        SettingsDescDialog(
            title = stringResource(title),
            text = stringResource(if (lastEnabled) descOn else descOff),
            onDismiss = { showDesc = false },
        )
    }
}

