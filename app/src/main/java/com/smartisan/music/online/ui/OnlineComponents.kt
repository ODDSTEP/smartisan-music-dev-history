package com.smartisan.music.online.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.smartisan.music.ui.components.smartisanMarquee
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.ui.components.SmartisanTitleBar
import com.smartisan.music.ui.components.SmartisanTitleBarAction
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanPainterBackground
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanStateColor
import com.smartisan.music.ui.components.smartisanTextSize
import com.smartisan.music.ui.theme.monetSurfaceContainer
import com.smartisan.music.ui.theme.monetBackgroundEnabled
import com.smartisan.music.ui.theme.monetSeparatorLetterColor
import com.smartisan.music.ui.theme.currentThemePalette
import com.smartisan.music.ui.theme.themedListRowBackground

/** 在线页标题栏：返回箭头 + 标题，布局/阴影沿用全局 SmartisanTitleBar。 */
@Composable
internal fun OnlineTitleBar(
    title: String,
    onBack: () -> Unit,
    actions: List<SmartisanTitleBarAction> = emptyList(),
) {
    SmartisanTitleBar(
        title = title,
        navigationIcon = SmartisanTitleBarAction(
            R.drawable.standard_icon_back_selector,
            "返回",
            onBack,
        ),
        action = actions.firstOrNull(),
    )
}

/** 分组标题：复用歌曲页首字母分隔栏视觉（灰底 + 莫奈容器色 + 左内边距）。 */
@Composable
internal fun OnlineSectionHeader(title: String) {
    val container = monetSurfaceContainer()
    // [V161·列表式UI] 图1"小标题没有标题栏"根因：旧代码无莫奈时 else 直接 Modifier（无背景），
    // 而图2「更多」页的 MoreSectionHeader 无莫奈时回退 smartlist_header_bg 灰底。
    // 这里完全对齐：标题栏必有背景（莫奈容器色 or 原厂灰底）、固定 26dp、13.5sp、左内边距。
    Box(
        Modifier.fillMaxWidth().height(26.dp)
            .then(
                if (container != null) {
                    Modifier.background(container)
                } else {
                    Modifier.smartisanPainterBackground(
                        rememberSmartisanDrawablePainter(R.drawable.smartlist_header_bg)
                    )
                }
            )
            .padding(start = dimensionResource(R.dimen.listview_items_margin_left)),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicText(
            title,
            style = TextStyle(
                color = monetSeparatorLetterColor(container) ?: colorResource(R.color.title_text_color),
                fontSize = 13.5.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = true),
            ),
        )
    }
}

/** 通用行：图标 + 标题 + 右侧主题色状态小字 + 箭头，按下态用 smartisanClick。 */
@Composable
internal fun OnlineRow(
    iconRes: Int,
    label: String,
    value: String? = null,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val iconArea = dimensionResource(R.dimen.left_icon_area_width)
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = dimensionResource(R.dimen.list_item_min_height))
            // [V153·列表式UI] 复用歌曲页同款标准列表行背景，文字不再直接贴在条纹背景上。
            .themedListRowBackground(pressed = pressed, focused = focused)
            .clickable(
                interactionSource = interactions,
                indication = null,
                onClick = smartisanClick(onClick),
            )
            .padding(vertical = dimensionResource(R.dimen.mid_container_top_bottom_padding)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(iconArea), contentAlignment = Alignment.Center) {
            Image(
                painter = rememberSmartisanDrawablePainter(iconRes, pressed = pressed, focused = focused),
                contentDescription = null,
                modifier = Modifier.sizeIn(maxWidth = 36.dp, maxHeight = 36.dp),
            )
        }
        BasicText(
            label,
            modifier = Modifier.weight(1f).smartisanMarquee(),
            style = TextStyle(
                color = smartisanStateColor(R.color.setting_item_text_colorlist, true, pressed, focused = focused),
                fontSize = smartisanTextSize(R.dimen.primary_text_size),
                platformStyle = PlatformTextStyle(includeFontPadding = true),
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
        if (!value.isNullOrEmpty()) {
            BasicText(
                value,
                modifier = Modifier.smartisanMarquee(),
                style = TextStyle(
                    color = smartisanStateColor(R.color.blue_btn_text_color_selector, true, pressed, focused = focused),
                    fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size),
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
        Image(
            painter = rememberSmartisanDrawablePainter(
                R.drawable.selector_list_content_item_arrow, pressed = pressed, focused = focused,
            ),
            contentDescription = null,
            modifier = Modifier.padding(end = dimensionResource(R.dimen.right_container_margin)),
        )
    }
}

/**
 * [V161·列表式UI] 平台列表平铺行：无图标 + 标题 + 蓝字能力摘要 + 箭头，
 * 背景完全复用「更多」页 SmartisanMoreShortcutRow 的平铺列表样式
 * （group_list_item_bg_mid / themedListRowBackground + divider），不是卡片圆角阴影。
 */
@Composable
internal fun OnlinePlatformRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = dimensionResource(R.dimen.list_item_min_height))
            .then(
                if (currentThemePalette() == null && !monetBackgroundEnabled()) {
                    Modifier.smartisanPainterBackground(
                        rememberSmartisanDrawablePainter(
                            R.drawable.group_list_item_bg_mid,
                            pressed = pressed,
                            focused = focused,
                        )
                    )
                } else {
                    Modifier.themedListRowBackground(
                        pressed = pressed,
                        focused = focused,
                        drawDivider = true,
                        respectBackgroundMonet = true,
                    )
                }
            )
            .clickable(interactionSource = interactions, indication = null, onClick = smartisanClick(onClick))
            .padding(
                start = dimensionResource(R.dimen.list_item_left_right_margin),
                end = dimensionResource(R.dimen.settings_row_accessory_margin_end),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            label,
            modifier = Modifier.weight(1f).smartisanMarquee(),
            style = TextStyle(
                color = smartisanStateColor(R.color.setting_item_text_colorlist, true, pressed, focused = focused),
                fontSize = smartisanTextSize(R.dimen.primary_text_size),
                platformStyle = PlatformTextStyle(includeFontPadding = true),
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
        if (value.isNotEmpty()) {
            BasicText(
                value,
                modifier = Modifier.padding(end = 2.dp).smartisanMarquee(),
                style = TextStyle(
                    color = smartisanStateColor(R.color.blue_btn_text_color_selector, true, pressed, focused = focused),
                    fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size),
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
        Image(
            painter = rememberSmartisanDrawablePainter(
                R.drawable.selector_list_content_item_arrow, pressed = pressed, focused = focused,
            ),
            contentDescription = null,
        )
    }
}

/** 无图标的简洁行（曲目/收藏夹用序号或文字代替图标）。 */
@Composable
internal fun OnlineTextRow(
    title: String,
    subtitle: String? = null,
    trailing: String? = null,
    /** 可选行尾动作按钮（如"收藏管理"）；有则显示，点击不触发 onClick。 */
    actionIconRes: Int? = null,
    onAction: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    Column(
        Modifier.fillMaxWidth()
            .heightIn(min = dimensionResource(R.dimen.list_item_min_height))
            .clickable(
                interactionSource = interactions,
                indication = null,
                onClick = smartisanClick(onClick),
            )
            .padding(
                horizontal = dimensionResource(R.dimen.listview_items_margin_left),
                vertical = dimensionResource(R.dimen.mid_container_top_bottom_padding),
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                title,
                modifier = Modifier.weight(1f).smartisanMarquee(),
                style = TextStyle(
                    color = smartisanStateColor(R.color.setting_item_text_colorlist, true, pressed),
                    fontSize = smartisanTextSize(R.dimen.primary_text_size),
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
            if (!trailing.isNullOrEmpty()) {
                BasicText(
                    trailing,
                    style = TextStyle(
                        color = colorResource(R.color.setting_item_summary_text_color),
                        fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size),
                        platformStyle = PlatformTextStyle(includeFontPadding = true),
                    ),
                )
            }
            if (actionIconRes != null && onAction != null) {
                Box(
                    Modifier.size(40.dp).clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = smartisanClick(onAction),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = rememberSmartisanDrawablePainter(actionIconRes),
                        contentDescription = "收藏管理",
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
        if (!subtitle.isNullOrEmpty()) {
            BasicText(
                subtitle,
                modifier = Modifier.smartisanMarquee(),
                style = TextStyle(
                    color = colorResource(R.color.setting_item_summary_text_color),
                    fontSize = smartisanTextSize(R.dimen.settings_item_tips_text_size),
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

@Composable
internal fun OnlineHintText(text: String) {
    BasicText(
        text,
        style = TextStyle(
            color = colorResource(R.color.setting_item_summary_text_color),
            fontSize = 12.sp,
            lineHeight = 18.sp,
            platformStyle = PlatformTextStyle(includeFontPadding = true),
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.listview_items_margin_left)),
    )
}

