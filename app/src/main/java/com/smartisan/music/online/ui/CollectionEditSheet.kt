package com.smartisan.music.online.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.online.OnlineCollection
import com.smartisan.music.online.OnlineResult
import com.smartisan.music.online.OnlineSource
import com.smartisan.music.ui.components.SmartisanDialogButton
import com.smartisan.music.ui.components.SmartisanModal
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanPainterBackground
import com.smartisan.music.ui.components.smartisanStateColor
import com.smartisan.music.ui.library.cardTextureMonet
import com.smartisan.music.ui.theme.themedListRowBackground
import kotlinx.coroutines.launch

/**
 * [1.4.47·编辑收藏夹信息] 参考 PiliPlus addOrEditFolder：改标题/简介/公开私密。
 * 只有 capability 含 COLLECTION_EDIT 的平台才调用；写操作失败原地提示。
 *
 * [V176·弹窗地基返工] 照用户指定的样板结构，不再自己拼：
 *  - 底部 SmartisanModal(bottom=true) + SmartisanMenuTitleBar（标题栏左右上角圆角、下缘直角）；
 *  - 内容用**直角**背景 revone_global_dialog_message_background（白），与标题栏下缘无缝衔接。
 *    绝不用 revone_global_dialog_shape_background（四角圆角）贴在标题栏下——那会让内容左右上角
 *    冒出圆角、与直角标题栏断层，就是用户反复骂的"左右两边的圆角"。V175 我做成了居中四角圆角卡，
 *    V176 按用户纠正改回「直角内容 + 上圆角标题栏衔接」。
 *  - 文本框 edit_text_bg（灰底圆角描边）+ editor_text_color 文字；
 *  - 选项/按钮文字走 blue_btn_text_color_selector（经 smartisanStateColor 随主题变）；
 *  - 次要按钮用底部弹窗中性样式 online_login_mode_bg_selector（白底+浅灰边框）；
 *    保存走标题栏右勾，内容里不再放「完成」按钮；绝不用居中弹窗的 revone_dialog_button_*。
 */
@Composable
internal fun CollectionEditSheet(
    source: OnlineSource,
    collection: OnlineCollection,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current // [V173] 撤销历史落盘
    var title by remember { mutableStateOf(collection.title) }
    var intro by remember { mutableStateOf(collection.description) }
    var privacy by remember { mutableStateOf(collection.privacy) } // [V173] 用原值初始化，撤销才有正确旧值
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) } // [V173] 操作记录面板

    fun save() {
        if (busy) return
        scope.launch {
            busy = true
            message = "保存中…"
            val r = source.updateCollection(collection.id, title.trim(), intro.trim(), privacy)
            busy = false
            when (r) {
                is OnlineResult.Success -> {
                    // [V173] 记历史：保存编辑前的旧值，供「操作记录」一键撤销
                    com.smartisan.music.online.FavoriteHistoryStore.add(
                        context,
                        com.smartisan.music.online.FavoriteHistoryStore.Record(
                            id = System.currentTimeMillis(),
                            type = com.smartisan.music.online.FavoriteHistoryStore.TYPE_UPDATE_COLLECTION,
                            sourceId = source.sourceId, timeMs = System.currentTimeMillis(),
                            collectionId = collection.id, collectionTitle = collection.title,
                            trackId = "", trackTitle = "",
                            oldTitle = collection.title, oldIntro = collection.description,
                            oldPrivacy = collection.privacy,
                            oldCollectionId = "", oldCollectionTitle = "",
                            undone = false,
                        ),
                    )
                    onDone("已保存收藏夹信息（可在操作记录里撤销）")
                    onDismiss()
                }
                is OnlineResult.Error -> message = "保存失败：${r.reason}"
            }
        }
    }

    SmartisanModal(
        onDismiss = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        bottom = true, // [V176] 样板=底部弹窗：标题栏左右上角圆 + 直角内容，下缘无缝衔接。
    ) {
        // [V176·圆角根治] 标题栏 bottom_sheet_title_bar_bg 左右上角是圆角、下缘直角；
        // 内容必须用**直角**背景 revone_global_dialog_message_background（白），
        // 下缘与标题栏无缝衔接。旧版用 revone_global_dialog_shape_background（四角圆角）
        // 贴在图栏下 → 内容左右上角冒圆角、与标题栏断层，就是用户骂的"左右两边的圆角"。
        // [V178·修复保存入口] 上一版删掉内容区「完成」按钮后，标题栏没传 onConfirm →
        // 右侧变成取消×，保存入口丢失。标题栏右勾=保存（用户截图样板的形态）。
        com.smartisan.music.ui.components.SmartisanMenuTitleBar(
            "编辑收藏夹",
            onDismiss,
            onConfirm = { save() },
            confirmEnabled = !busy,
        )
        Column(
            Modifier.fillMaxWidth()
                .cardTextureMonet(R.drawable.revone_global_dialog_message_background)
                .padding(horizontal = dimensionResource(R.dimen.menu_dialog_horizontal_distance))
                .padding(vertical = 12.dp),
        ) {
            FieldBox(label = "标题", value = title, onChange = { title = it })
            Spacer(Modifier.height(10.dp))
            FieldBox(label = "简介", value = intro, onChange = { intro = it }, singleLine = false)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    "可见范围",
                    style = TextStyle(color = colorResource(R.color.title_color), fontSize = 14.sp),
                    modifier = Modifier.weight(1f),
                )
                PrivacyChoice(label = "公开", checked = privacy == 1) { privacy = 1 }
                Spacer(Modifier.width(8.dp))
                PrivacyChoice(label = "私密", checked = privacy == 0) { privacy = 0 }
            }
            if (message.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                BasicText(
                    message,
                    style = TextStyle(color = colorResource(R.color.setting_item_summary_text_color), fontSize = 13.sp),
                )
            }
            // [V173] 操作记录入口：查看改名/公开私密/取消收藏/更改收藏夹历史，逐条撤销
            Spacer(Modifier.height(12.dp))
            SmartisanDialogButton(
                "操作记录与撤销",
                { showHistory = true },
                Modifier.fillMaxWidth().height(dimensionResource(R.dimen.revone_dialog_button_height)),
                // [V177] 底部弹窗的次要按钮用现成中性样式（白底+浅灰边框），
                // 不再用居中弹窗的 revone_dialog_button_left_bg_selector（透明、只有下两角圆，放进底部弹窗几乎看不见）。
                backgroundRes = R.drawable.online_login_mode_bg_selector,
                textColorRes = R.color.blue_btn_text_color_selector,
            )
            // [V177] 删掉多余的「完成」按钮：底部弹窗的保存走标题栏右勾（与用户截图一致），
            // 且 revone_dialog_button_bg_selector 是**居中弹窗**专用按钮，不该混进底部弹窗。
        }
    }
    if (showHistory) {
        FavoriteHistorySheet(
            onDismiss = { showHistory = false },
            onNotice = { msg -> onDone(msg) },
        )
    }
}

@Composable
private fun PrivacyChoice(label: String, checked: Boolean, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectSmartisanPressedAsState()
    Row(
        Modifier.heightIn(min = 36.dp)
            .themedListRowBackground(pressed = pressed)
            .clickable(interactionSource = interactions, indication = null, onClick = smartisanClick(onClick))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.Image(
            painter = rememberSmartisanDrawablePainter(R.drawable.check_box_selector, checked = checked),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(5.dp))
        // 选项小字走主题色 token（样板行为），随色彩主题变化。
        BasicText(
            label,
            style = TextStyle(
                color = com.smartisan.music.ui.components.smartisanStateColor(R.color.blue_btn_text_color_selector),
                fontSize = 13.sp,
            ),
        )
    }
}

/**
 * [V175] 文本框严格照样板「播放速度」弹窗：edit_text_bg（灰底圆角描边）+
 * editor_text_color 文字 + Row 横排（标签 + 输入框），与全局编辑弹窗同构。
 */
@Composable
private fun FieldBox(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    singleLine: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            label,
            Modifier.width(72.dp),
            style = TextStyle(color = colorResource(R.color.title_color), fontSize = 13.sp),
        )
        Box(
            Modifier.weight(1f).heightIn(min = 44.dp).smartisanPainterBackground(
                rememberSmartisanDrawablePainter(R.drawable.edit_text_bg)
            ).padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 3,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(
                    color = colorResource(R.color.editor_text_color),
                    fontSize = 15.sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
                cursorBrush = SolidColor(colorResource(R.color.editor_text_color)),
            )
        }
    }
}
