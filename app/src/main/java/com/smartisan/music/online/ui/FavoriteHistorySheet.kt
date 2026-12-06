package com.smartisan.music.online.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.online.FavoriteHistoryStore
import com.smartisan.music.online.FavoriteUndoExecutor
import com.smartisan.music.online.OnlineResult
import com.smartisan.music.ui.components.SmartisanDialogButton
import com.smartisan.music.ui.components.SmartisanMenuTitleBar
import com.smartisan.music.ui.components.SmartisanModal
import com.smartisan.music.ui.library.cardTextureMonet
import kotlinx.coroutines.launch

/**
 * [V173] 收藏夹操作历史面板：列出改名/公开私密/取消收藏/更改收藏夹记录，逐条一键撤销。
 * 持久化历史（重启仍在）；撤销调平台写接口恢复原状，成功后标记已撤销。
 */
@Composable
internal fun FavoriteHistorySheet(
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf(FavoriteHistoryStore.all(context)) }

    SmartisanModal(onDismiss = onDismiss, modifier = Modifier.fillMaxWidth(), bottom = true) {
        SmartisanMenuTitleBar(title = "操作记录", onDismiss = onDismiss)
        Column(
            Modifier.fillMaxWidth()
                // [V174·弹窗地基] 纯列表弹窗用灰底直角，与标题栏衔接（非编辑类不用白底圆角）。
                .cardTextureMonet(R.drawable.menu_dialog_background)
                .padding(horizontal = dimensionResource(R.dimen.menu_dialog_horizontal_distance))
                .padding(vertical = 12.dp),
        ) {
            BasicText(
                "可查看并撤销最近的收藏夹操作（改名、公开私密、取消收藏、更改收藏夹）",
                style = TextStyle(fontSize = 12.sp, color = androidx.compose.ui.res.colorResource(R.color.setting_item_summary_text_color)),
            )
            Spacer(Modifier.height(8.dp))
            if (records.isEmpty()) {
                BasicText("暂无操作记录", style = TextStyle(fontSize = 14.sp, color = androidx.compose.ui.res.colorResource(R.color.setting_item_text_colorlist)))
            } else {
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(records, key = { it.id }) { rec ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                BasicText(
                                    FavoriteUndoExecutor.describe(rec),
                                    style = TextStyle(fontSize = 13.sp, color = androidx.compose.ui.res.colorResource(R.color.setting_item_text_colorlist)),
                                )
                                BasicText(
                                    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(rec.timeMs)) +
                                        if (rec.undone) " · 已撤销" else "",
                                    style = TextStyle(fontSize = 11.sp, color = androidx.compose.ui.res.colorResource(R.color.setting_item_summary_text_color)),
                                )
                            }
                            if (!rec.undone) {
                                SmartisanDialogButton(
                                    "撤销",
                                    {
                                        scope.launch {
                                            when (val r = FavoriteUndoExecutor.undo(context, rec)) {
                                                is OnlineResult.Success -> {
                                                    onNotice(r.data)
                                                    records = FavoriteHistoryStore.all(context)
                                                }
                                                is OnlineResult.Error -> onNotice(r.reason)
                                            }
                                        }
                                    },
                                    Modifier.height(36.dp),
                                    // [V177] 底部弹窗列表内的次要按钮：用底部中性样式，
                                    // 不用居中弹窗的 revone_dialog_button_right_bg_selector（圆角/语义都不对）。
                                    // 白底必须配主题色文字，否则默认白字看不见。
                                    backgroundRes = R.drawable.online_login_mode_bg_selector,
                                    textColorRes = R.color.blue_btn_text_color_selector,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
