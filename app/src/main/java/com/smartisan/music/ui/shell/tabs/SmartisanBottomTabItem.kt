package com.smartisan.music.ui.shell.tabs

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.ui.theme.currentThemePalette
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanStateColor
import com.smartisan.music.ui.navigation.MusicDestination

@Composable
internal fun SmartisanBottomTabItem(
    destination: MusicDestination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    inOverflow: Boolean = false,
    enabled: Boolean = true,
    /** [1.4.47] 在线平台固定项覆盖：非空时用这里的短名/重绘图标，而非 destination 的资源。 */
    overrideLabel: String? = null,
    overrideIconRes: Int? = null,
    /**
     * [V171] 按下变白：文件夹图标的 selector 自带「按下=白」，在线平台是单色 vector 没有状态，
     * 在导航编辑器（深色底）里按下去毫无反馈。此开关只给编辑器用，主底栏不传，行为不变。
     */
    whiteOnPress: Boolean = false,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    // [1.4.25] 主题/莫奈调色板（null=默认彩色零改动），供选中态文字与图标同色。
    val palette = currentThemePalette()
    // 1.3.9：底栏完全恢复 1.3.7 原样（selector 红/灰图标 + 原文字色），
    // 撤销 1.3.8 那套「整框主题色背景 + 全图 SrcIn 压平」。选中图标红色换主题色
    // 由 tabbar_*_selector 的 RED_ONLY 染色在 painter 层完成，只作用于非默认主题。
    val scale by
        animateFloatAsState(
            if (pressed) 1.1f else if (selected) 1f else .9f,
            tween(
                if (pressed) 120 else 200,
                easing = com.smartisan.music.ui.components.SmartisanEaseInOut,
            ),
            label = "tabScale",
        )
    Column(
        modifier
            .semantics { this.selected = selected }
            .combinedClickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                enabled = enabled,
                onClick = smartisanClick(onClick),
                onLongClick = onLongClick,
                onLongClickLabel =
                    if (onLongClick != null) stringResource(R.string.navigation_editor_open_action)
                    else null,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            rememberSmartisanDrawablePainter(
                overrideIconRes
                    ?: if (inOverflow) destination.overflowIconRes else destination.bottomIconRes,
                enabled = enabled,
                pressed = pressed,
                selected = selected,
                checked = selected,
            ),
            contentDescription = null,
            colorFilter =
                // [V173·在线平台按下态跟随主题] 在线平台图标是单色 vector selector（_down 写死 #F4455D），
                // 非默认主题下不会像原生 tabbar_*_selector 那样被 RED_ONLY 染色。这里在选中/按下时
                // 用主题色覆盖，与原生底栏选中态同色；默认彩色主题（palette=null）保持原样零改动。
                if (overrideIconRes != null && palette != null && (selected || pressed)) {
                    ColorFilter.tint(palette.onPrimaryContainer)
                } else if (whiteOnPress && pressed) {
                    ColorFilter.tint(androidx.compose.ui.graphics.Color.White)
                } else {
                    null
                },
            modifier =
                // [V171·恢复原文件原样] 本地 tabbar_*.png 回到 V160 之前的写法：**不加任何 size 约束**，
                // 由 Column 高度自然约束、按 intrinsic 原样绘制（不重采样 → 不糊）。
                // 只有在线平台是 vector（无 intrinsic 尺寸），才单独给一个与本地图标视觉等大的 24dp。
                if (overrideIconRes != null) {
                    Modifier.size(dimensionResource(R.dimen.bottom_bar_icon_size))
                } else {
                    Modifier
                }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
        )
        Spacer(Modifier.height(dimensionResource(R.dimen.smartisan_switch_bar_drawablePadding)))
        BasicText(
            overrideLabel ?: stringResource(destination.labelRes),
            Modifier.fillMaxWidth().graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
            style =
                TextStyle(
                    color =
                        // [1.4.25·底栏文字与图标统一] 选中项图标已被 RED_ONLY 染成 accent 容器，
                        // 选中态文字也用同源 accent 容器与图标同色；未选中保持原灰色
                        // （保持未选中态的弱化层级）；默认彩色 palette=null 零改动。
                        // [v16] surface 已改为近中性背景，accent 容器迁移到 primaryContainer。
                        if (selected && palette != null) {
                            // [v18·M3整改] 选中态文字与图标同用深色前景（M3=onPrimaryContainer，
                            // 非 M3 默认=primaryContainer 零改动），避免极淡容器色落灰底看不清。
                            palette.onPrimaryContainer
                        } else {
                            smartisanStateColor(
                                R.color.tab_bar_text_color,
                                pressed = pressed,
                                selected = selected,
                            )
                        },
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}
