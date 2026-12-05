package com.smartisan.music.online.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.smartisan.music.R
import com.smartisan.music.ui.components.SmartisanMenuTitleBar
import com.smartisan.music.ui.components.SmartisanModal
import com.smartisan.music.ui.components.smartisanTextSize
import com.smartisan.music.ui.library.cardTextureMonet

/**
 * [V156·弹窗App风格] 在线模块通用二次确认框：Material3 AlertDialog → App 现成
 * SmartisanModal(独立窗口，不被小播放栏遮挡) + SmartisanMenuTitleBar(右勾=确认) +
 * menu_dialog_background 卡片，与全局弹窗视觉一致。
 */
@Composable
internal fun OnlineConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    SmartisanModal(onDismiss = onDismiss, modifier = Modifier.fillMaxWidth(), bottom = true) {
        SmartisanMenuTitleBar(
            title = title,
            onDismiss = onDismiss,
            onConfirm = {
                onConfirm()
                onDismiss()
            },
        )
        Column(
            Modifier.fillMaxWidth()
                .cardTextureMonet(R.drawable.menu_dialog_background)
                .padding(horizontal = dimensionResource(R.dimen.menu_dialog_horizontal_distance))
                .padding(vertical = 18.dp),
        ) {
            BasicText(
                message,
                style = TextStyle(
                    color = colorResource(R.color.setting_item_text_colorlist),
                    fontSize = smartisanTextSize(R.dimen.primary_text_size),
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
            )
        }
    }
}
