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
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.online.OnlineCollection
import com.smartisan.music.online.OnlineResult
import com.smartisan.music.online.OnlineSource
import com.smartisan.music.ui.components.SmartisanDialogButton
import com.smartisan.music.ui.components.SmartisanMenuTitleBar
import com.smartisan.music.ui.components.SmartisanModal
import com.smartisan.music.ui.components.collectSmartisanPressedAsState
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanClick
import com.smartisan.music.ui.components.smartisanPainterBackground
import com.smartisan.music.ui.library.cardTextureMonet
import com.smartisan.music.ui.theme.themedListRowBackground
import kotlinx.coroutines.launch

/**
 * [1.4.47·编辑收藏夹信息] 参考 PiliPlus addOrEditFolder：改标题/简介/公开私密。
 * 只有 capability 含 COLLECTION_EDIT 的平台才调用；写操作失败原地提示。
 * [V156] 弹窗改 App 现成 SmartisanModal + 标题栏右勾保存，FilterChip 改现成勾选行；
 * 独立 Dialog 窗口同时根治被小播放栏遮挡。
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

    SmartisanModal(onDismiss = onDismiss, modifier = Modifier.fillMaxWidth(), bottom = true) {
        SmartisanMenuTitleBar(
            title = "编辑收藏夹",
            onDismiss = onDismiss,
            onConfirm = {
                if (busy) return@SmartisanMenuTitleBar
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
            },
            confirmEnabled = !busy,
        )
        Column(
            Modifier.fillMaxWidth()
                .cardTextureMonet(R.drawable.revone_global_dialog_shape_background)
                .padding(horizontal = dimensionResource(R.dimen.menu_dialog_horizontal_distance))
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FieldBox(label = "标题", value = title, onChange = { title = it })
            Spacer(Modifier.height(10.dp))
            FieldBox(label = "简介", value = intro, onChange = { intro = it }, singleLine = false)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    "可见范围",
                    style = TextStyle(color = colorResource(R.color.setting_item_text_colorlist), fontSize = 14.sp),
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
                Modifier.fillMaxWidth().height(40.dp),
                backgroundRes = R.drawable.revone_dialog_button_left_bg_selector,
            )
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
        BasicText(label, style = TextStyle(color = colorResource(R.color.setting_item_text_colorlist), fontSize = 13.sp))
    }
}

/**
 * [V161·弹窗按标准样式] 图4那两个浅蓝紫色圆角文本框（Surface+RoundedCornerShape+
 * list_selection_background）与「编辑歌曲信息」弹窗 TagEditField 完全不是一套，用户要求照它改。
 * 这里对齐：Row 横排（左标签 84dp + 右输入框）+ search_field 原厂输入框背景，与全局编辑弹窗同构。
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
            Modifier.width(84.dp),
            style = TextStyle(color = colorResource(R.color.playing_subtitle_text), fontSize = 12.sp),
        )
        Box(
            Modifier.weight(1f).heightIn(min = 36.dp).smartisanPainterBackground(
                rememberSmartisanDrawablePainter(R.drawable.search_field)
            ).padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = singleLine,
                maxLines = if (singleLine) 1 else 3,
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(
                    color = colorResource(R.color.setting_item_text_colorlist),
                    fontSize = 14.sp,
                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                ),
            )
        }
    }
}
