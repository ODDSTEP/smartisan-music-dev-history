package com.smartisan.music.ui.settings

import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.theme.monetContentBackground
import com.smartisan.music.ui.theme.themedAccent
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.ui.library.cardTextureMonet
import com.smartisan.music.data.memory.insight
import com.smartisan.music.data.settings.*
import com.smartisan.music.ui.components.*
import com.smartisan.music.ui.navigation.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import com.smartisan.music.ui.theme.themedInkRes
// 1.4.11 · S12 播放引擎选择页（放进本文件以复用 private SettingsRow 等组件）。
// 三套真实引擎已编进单包；引擎是播放器地基，切换需重建 Player，故提示「重启生效」。
@Composable
internal fun EngineSettingsPage(
    active: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val current by com.smartisan.music.data.settings.EngineModeStore.mode.collectAsState()
    val modes = com.smartisan.music.data.settings.EngineModeStore.Mode.entries
    SettingsScaffold(active, stringResource(R.string.playback_engine), onClose, modifier) {
        SettingsGap()
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            modes.forEachIndexed { index, mode ->
                val source = remember { MutableInteractionSource() }
                SettingsRow(
                    mode.labelRes,
                    stringResource(mode.summaryRes),
                    RowShape.at(index, modes.size),
                    true,
                    source,
                    Modifier.selectable(
                        selected = mode == current,
                        enabled = true,
                        role = Role.RadioButton,
                        onClick = {
                            if (mode != current) {
                                com.smartisan.music.data.settings.EngineModeStore.set(context, mode)
                            }
                        },
                    ),
                    titleAccessoryGap = 10.dp,
                ) {
                    val pressed by source.collectSmartisanPressedAsState()
                    Box(Modifier.padding(end = 6.dp).size(28.dp), contentAlignment = Alignment.Center) {
                        if (mode == current) {
                            Image(
                                rememberSmartisanDrawablePainter(
                                    R.drawable.selector_radio_choice,
                                    pressed = pressed,
                                ),
                                null,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Inside,
                            )
                        }
                    }
                }
            }
        }
        SettingsGap()
        // [1.4.25·R67a] 切引擎恢复后是否自动播放，默认暂停（EngineModeStore）。
        val scope = rememberCoroutineScope()
        val restoreAutoPlay by
            com.smartisan.music.data.settings.EngineModeStore.restoreAutoPlay.collectAsState()
        SettingsSwitchDialogRow(
            R.string.engine_restore_autoplay,
            restoreAutoPlay,
            RowShape.Single,
            { enabled ->
                com.smartisan.music.data.settings.EngineModeStore.setRestoreAutoPlay(context, enabled)
            },
            descOn = R.string.engine_restore_autoplay_desc_on,
            descOff = R.string.engine_restore_autoplay_desc_off,
        )
        SettingsGap()
        // [1.4.17·引擎能力可见] 切换前一眼看清各引擎的能力差异与失效功能。
        // [1.4.25·R67] 原底部 engine_restart_note 那段「会中断当前播放」提示已删除——
        // R66 修好后切引擎会恢复原歌原进度、默认暂停待播，不再"中断"，那段提示失去意义。
        BasicText(
            stringResource(R.string.engine_capability_note),
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 4.dp),
            style = settingsTextStyle(summary = true).copy(lineHeight = 20.sp),
        )
        SettingsGap()
    }
}
