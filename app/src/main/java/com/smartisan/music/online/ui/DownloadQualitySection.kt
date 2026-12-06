package com.smartisan.music.online.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.data.settings.DownloadQualityStore
import com.smartisan.music.ui.components.SmartisanMenuTitleBar
import com.smartisan.music.ui.components.SmartisanModal
import com.smartisan.music.ui.library.cardTextureMonet
import com.smartisan.music.ui.settings.RowShape
import com.smartisan.music.ui.settings.SettingsValueRow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

/**
 * [V173] 设置→在线音乐里的「下载品质」：全局默认 + 每平台覆盖。
 * 默认「最高可用」；点开选全局档，下面列出各已装平台可单独覆盖（跟随全局=不覆盖）。
 */
@Composable
internal fun DownloadQualitySection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var global by remember { mutableStateOf(DownloadQualityStore.HIGHEST) }
    var show by remember { mutableStateOf(false) }
    val platforms = com.smartisan.music.online.SourceRegistry.sources.value

    LaunchedEffect(Unit) {
        global = DownloadQualityStore.globalFlow(context).firstOrNull() ?: DownloadQualityStore.HIGHEST
    }

    SettingsValueRow(
        R.string.download_quality,
        DownloadQualityStore.labels.getOrNull(global) ?: DownloadQualityStore.labels[0],
        true,
        RowShape.Single, // [V173] 自成一张卡，不接在账号列表卡后面
        onClick = { show = true },
    )

    if (show) {
        SmartisanModal(onDismiss = { show = false }, modifier = Modifier.fillMaxWidth(), bottom = true) {
            SmartisanMenuTitleBar(title = stringResource(R.string.download_quality), onDismiss = { show = false })
            Column(
                Modifier.fillMaxWidth()
                    // [V174·弹窗地基] 与标准弹窗（SmartisanDeleteConfirmation/TrackInfoOverlay）一致：
                    // 内容套 menu_dialog_background（灰底直角），与标题栏同色衔接。
                    // 旧版用 revone_global_dialog_shape_background（白底圆角）→ 左右上角冒圆角、与标题栏断层。
                    .cardTextureMonet(R.drawable.menu_dialog_background)
                    .padding(horizontal = dimensionResource(R.dimen.menu_dialog_horizontal_distance))
                    .padding(vertical = 12.dp),
            ) {
                BasicText("全局默认（所有在线平台）", style = TextStyle(fontSize = 13.sp, color = colorResource(R.color.setting_item_summary_text_color)))
                QualityChoices(global) { q ->
                    scope.launch { DownloadQualityStore.setGlobal(context, q); global = q }
                }
                if (platforms.isNotEmpty()) {
                    BasicText("单独设置某平台（可选）", style = TextStyle(fontSize = 13.sp, color = colorResource(R.color.setting_item_summary_text_color)))
                    // [V177·卡片衔接] 多个平台项属于**同一张卡**：必须用 RowShape.at(index,count)
                    // → 首项 Top(上圆下直)、中间 Middle(全直)、末项 Bottom(下圆上直)，相邻项之间直角衔接。
                    // 旧代码每项都 Single（四角圆）→ 两项之间冒圆角，像两张互不相干的卡。
                    platforms.forEachIndexed { index, src ->
                        var per by remember(src.sourceId) { mutableStateOf<Int?>(null) }
                        LaunchedEffect(src.sourceId) {
                            per = DownloadQualityStore.platformFlow(context, src.sourceId).firstOrNull()
                        }
                        SettingsValueRow(
                            title = R.string.download_quality,
                            value = (src.displayName + "：" + (per?.let { DownloadQualityStore.labels.getOrNull(it) } ?: "跟随全局")),
                            arrow = true,
                            shape = RowShape.at(index, platforms.size),
                            onClick = {
                                // 循环切换：跟随全局 → 最高 → 高 → 中 → 省空间 → 跟随全局
                                val next = when (per) { null -> 0; 0 -> 1; 1 -> 2; 2 -> 3; else -> null }
                                scope.launch { DownloadQualityStore.setPlatform(context, src.sourceId, next); per = next }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QualityChoices(current: Int, onSelect: (Int) -> Unit) {
    Column {
        // [V177·卡片圆角] 整组档位是一张卡：首项 Top(上圆) / 中间 Middle(全直) / 末项 Bottom(下圆)。
        // 旧代码每项都写死 mid（全直角）→ 整组没有外圈圆角，不成一张卡。
        DownloadQualityStore.labels.forEachIndexed { i, label ->
            val shape = RowShape.at(i, DownloadQualityStore.labels.size)
            com.smartisan.music.ui.settings.ChoiceRowShell(
                selected = current == i,
                backgroundRes = shape.background,
                shadowRes = shape.shadow,
                onClick = { onSelect(i) },
            ) { _, _ ->
                BasicText(label, modifier = Modifier.padding(start = 12.dp), style = TextStyle(fontSize = 14.sp, color = colorResource(R.color.setting_item_text_colorlist)))
            }
        }
    }
}
