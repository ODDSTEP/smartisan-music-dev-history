package com.smartisan.music.ui.components

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.ui.theme.themedInkRes

internal data class TrackActionItem(
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val iconRes: Int,
    @param:DrawableRes val pressedIconRes: Int = iconRes,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 歌曲“选择操作”菜单。
 *
 * [V160·菜单遮挡根治] 旧实现用页面内 SmartisanAnimatedSheet，面板是调用方布局的子 View；
 * 在线收藏夹页嵌在 PageStackTransition 内，而小播放栏在 shell 根 Box 末尾、永远后绘制在上层，
 * 页面内 zIndex(6f) 只在同父布局比较、跨不过去——真机截图里菜单只露出标题、内容被小播放栏盖住。
 * 上轮 V156 只把收藏夹/登录/编辑三个面板改成了独立窗口，漏了本菜单自身。
 *
 * 根治：改用 App 现成 SmartisanModal(bottom=true) 独立 Dialog 窗口，天然位于所有页面内容
 * （含小播放栏/底栏）之上，与全局其它弹窗同款；对本地曲目菜单（MusicAppShell）同样生效。
 * 返回键关闭由 Dialog 的 onDismissRequest 统一处理。
 */
@Composable
internal fun TrackActionsOverlay(
    visible: Boolean,
    actions: List<TrackActionItem>,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    SmartisanModal(onDismiss = onDismissRequest, modifier = modifier, bottom = true) {
        SmartisanMenuTitleBar(stringResource(R.string.select_action), onDismissRequest)
        val columns = actions.size.coerceIn(1, 4)
        actions.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { action -> ActionCell(action, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f).height(72.dp)) }
            }
        }
        Spacer(
            Modifier.fillMaxWidth()
                .height(1.dp)
                .background(colorResource(R.color.bottom_line))
        )
    }
}

@Composable
private fun ActionCell(action: TrackActionItem, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectSmartisanPressedAsState()
    Column(
        modifier
            .height(72.dp)
            .alpha(if (action.enabled) 1f else 0.35f)
            .smartisanPainterBackground(
                rememberSmartisanDrawablePainter(
                    R.drawable.menu_item_selector,
                    enabled = action.enabled,
                    pressed = pressed,
                )
            )
            .clickable(
                interaction,
                null,
                enabled = action.enabled,
                onClick = smartisanClick(action.onClick),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            rememberSmartisanDrawablePainter(
                if (pressed) action.pressedIconRes else action.iconRes,
                enabled = action.enabled,
            ),
            null,
        )
        BasicText(
            stringResource(action.labelRes),
            Modifier.padding(start = 7.dp, end = 7.dp, top = 1.dp),
            style =
                TextStyle(
                    color =
                        themedInkRes(
                            if (action.selected) R.color.btn_text_color_blue
                            else R.color.add_nav_text_color
                        ),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
            maxLines = 1,
        )
    }
}
