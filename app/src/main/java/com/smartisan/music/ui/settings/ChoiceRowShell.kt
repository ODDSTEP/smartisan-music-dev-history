package com.smartisan.music.ui.settings

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.Role
import com.smartisan.music.R
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanShadowBackground

/**
 * [审计整改] 主题/色彩主题两页的单选行外壳：按压、焦点、卡片底图与选中态只维护一份。
 * 具体文字和右侧标记由调用方提供，避免两页各复制一遍同样的 Box + selectable。
 */
@Composable
internal fun ChoiceRowShell(
    selected: Boolean,
    backgroundRes: Int,
    shadowRes: Int,
    onClick: () -> Unit,
    content: @Composable BoxScope.(pressed: Boolean, focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectSmartisanPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier =
            Modifier.fillMaxWidth()
                .height(dimensionResource(R.dimen.list_item_min_height))
                .smartisanShadowBackground(backgroundRes, shadowRes, pressed = pressed, focused = focused)
                .selectable(
                    selected = selected,
                    interactionSource = interaction,
                    indication = null,
                    role = Role.RadioButton,
                    onClick = smartisanClick(onClick),
                ),
    ) {
        content(pressed, focused)
    }
}
