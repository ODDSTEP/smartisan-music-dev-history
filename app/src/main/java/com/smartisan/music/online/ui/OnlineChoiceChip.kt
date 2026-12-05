package com.smartisan.music.online.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.smartisan.music.R
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanPainterBackground
import com.smartisan.music.ui.components.smartisanPressedTextColor
import com.smartisan.music.ui.components.smartisanTextSize

/**
 * [V156·弹窗/控件App风格] 在线模块通用胶囊选择按钮：复用歌曲页排序栏同款
 * selector_small_btn_filter_middle + activated 选中态，替代 Material3 FilterChip 原生风格。
 */
@Composable
internal fun OnlineChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    val activated = selected || pressed
    Box(
        modifier
            .height(32.dp)
            .smartisanPainterBackground(
                rememberSmartisanDrawablePainter(
                    R.drawable.selector_small_btn_filter_middle,
                    activated = activated,
                )
            )
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = smartisanClick(onClick),
            ),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            label,
            style = TextStyle(
                color = smartisanPressedTextColor(
                    colorResource(R.color.setting_item_text_colorlist),
                    pressed,
                ),
                fontSize = smartisanTextSize(R.dimen.primary_text_size),
                platformStyle = PlatformTextStyle(includeFontPadding = true),
            ),
            modifier = Modifier.padding(horizontal = 12.dp),
            maxLines = 1,
        )
    }
}
