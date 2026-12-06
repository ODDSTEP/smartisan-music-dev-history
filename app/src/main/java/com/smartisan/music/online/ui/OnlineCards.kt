package com.smartisan.music.online.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.smartisan.music.ui.components.smartisanMarquee
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanShadowBackground
import com.smartisan.music.ui.components.smartisanTextSize

/**
 * [1.4.46·卡片式UI] 在线音乐卡片组件。
 * 搜索框 + 搜索结果都放进圆角卡片里，视觉语言沿用工程 Surface/莫奈容器色，
 * 不引入网络图片（避免明文/流量问题），封面用带首字的占位方块。
 */

/**
 * 卡片容器：统一走项目标准卡片底图（`group_list_item_bg_single` + 阴影，10dp 圆角）。
 * [V178·卡片统一] 旧版用 Material `Surface(RoundedCornerShape(12.dp), tonalElevation)` 自造了一套
 * 12dp 卡片，与设置页/更多页的标准卡片不是一套；现统一为标准卡，禁止再另起一套。
 */
@Composable
internal fun OnlineCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(
                horizontal = dimensionResource(R.dimen.list_item_left_right_margin),
                vertical = 5.dp,
            )
            .smartisanShadowBackground(
                R.drawable.group_list_item_bg_single,
                R.drawable.list_content_item_single_shadow,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content,
    )
}

/** [V156·复用现成搜索框] 直接复用全局搜索同款 SearchField（胶囊搜索框），
 *  与 App 其它页面搜索栏视觉完全一致；旧代码是 BasicTextField + Material 紫色 Button，
 *  与系统原生风格雷同、和 App 格格不入（用户实测图4）。 */
@Composable
internal fun OnlineSearchCard(
    value: String,
    onChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    Box(
        Modifier.fillMaxWidth()
            .padding(
                horizontal = dimensionResource(R.dimen.list_item_left_right_margin),
                vertical = 6.dp,
            ),
    ) {
        com.smartisan.music.ui.search.SearchField(
            value = value,
            onValueChange = onChange,
            onSearch = onSearch,
        )
    }
}

/** 卡片式曲目行：封面占位方块 + 标题 + 歌手 + 可选收藏按钮。 */
@Composable
internal fun OnlineTrackCard(
    title: String,
    subtitle: String?,
    actionIconRes: Int? = null,
    onAction: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    // [V178·卡片统一] 容器改标准卡片底图（10dp + 阴影），不再用 Surface(12dp)；
    // 卡片内部结构元素（封面方块）不加圆角，圆角只属于整卡最外圈。
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                horizontal = dimensionResource(R.dimen.list_item_left_right_margin),
                vertical = 4.dp,
            )
            .smartisanShadowBackground(
                R.drawable.group_list_item_bg_single,
                R.drawable.list_content_item_single_shadow,
                pressed = pressed,
            )
            .clickable(interactionSource = interactions, indication = null, onClick = smartisanClick(onClick))
            .heightIn(min = 62.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 封面占位：首字方块（无网络图片，避免明文/流量；直角，卡内不加圆角）
        Box(
            Modifier.size(44.dp).background(colorResource(R.color.btn_text_color_blue)),
            contentAlignment = Alignment.Center,
        ) {
                BasicText(
                    title.take(1).ifEmpty { "♪" },
                    style = TextStyle(color = Color.White, fontSize = 20.sp),
                )
            }
            Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)) {
                BasicText(
                    title,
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
                if (!subtitle.isNullOrEmpty()) {
                    BasicText(
                        subtitle,
                        modifier = Modifier.smartisanMarquee(),
                        style = TextStyle(
                            color = colorResource(R.color.setting_item_summary_text_color),
                            fontSize = 12.sp,
                            platformStyle = PlatformTextStyle(includeFontPadding = true),
                        ),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                    )
                }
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
                    androidx.compose.foundation.Image(
                        painter = com.smartisan.music.ui.components.rememberSmartisanDrawablePainter(actionIconRes),
                        contentDescription = "收藏管理",
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
}
