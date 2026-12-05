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
import androidx.compose.foundation.border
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
/** [v15] 新引擎开启风险提示弹窗：确认/取消双按钮。 */
@Composable
internal fun NewEngineRiskDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .monetContentBackground(colorResource(R.color.surface_card))
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            BasicText(
                stringResource(R.string.usb_new_engine_risk_title),
                style = settingsTextStyle().copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
            )
            Spacer(Modifier.height(12.dp))
            BasicText(
                stringResource(R.string.usb_new_engine_risk_message),
                Modifier.fillMaxWidth(),
                style = settingsTextStyle(summary = true).copy(lineHeight = 21.sp),
            )
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(
                    stringResource(R.string.usb_new_engine_risk_cancel),
                    Modifier
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    style = TextStyle(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = colorResource(R.color.setting_item_text_colorlist),
                    ),
                )
                BasicText(
                    stringResource(R.string.usb_new_engine_risk_confirm),
                    Modifier
                        .clickable(onClick = onConfirm)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    style = TextStyle(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = themedAccent(colorResource(R.color.btn_text_color_red)),
                    ),
                )
            }
        }
    }
}

/** 设置项说明弹窗：白色圆角卡片、标题加正文、右下角红色确认（与整体风格统一） */
@Composable
internal fun SettingsDescDialog(title: String, text: String, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .monetContentBackground(colorResource(R.color.surface_card))
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            BasicText(
                title,
                style = settingsTextStyle().copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
            )
            Spacer(Modifier.height(12.dp))
            BasicText(
                text,
                Modifier.fillMaxWidth(),
                style = settingsTextStyle(summary = true).copy(lineHeight = 21.sp),
            )
            Spacer(Modifier.height(18.dp))
            BasicText(
                stringResource(R.string.settings_desc_dialog_button),
                Modifier
                    .align(Alignment.End)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                style = TextStyle(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = themedAccent(colorResource(R.color.btn_text_color_red)),
                ),
            )
        }
    }
}

/**
 * [1.4.32·A2/A4] 硬件音量音频域闭环验证弹窗。
 * 引导用户播放 -20dB 测试音并确认音量写入是否真的改变响度——补 App 无法自动测的 DAC 模拟输出。
 */
@Composable
internal fun UsbVolumeVerifyDialog(
    onPlay: () -> Unit,
    onPass: () -> Unit,
    onFail: () -> Unit,
    onDismiss: () -> Unit,
) {
    // [1.4.41·按钮不出现根治] 弹窗在自己这一层直接收集 StateFlow：测试音播完（6秒后）
    // state 从 PLAYING→AWAIT_CONFIRM 时，本组合必定重组，"通过/不通过"按钮必然出现。
    // 旧实现靠外部设置页传 state 快照，Dialog 独立 Composition 下传参不刷新 → 按钮不出现。
    val state by com.smartisan.music.playback.UsbVolumeProbe.state.collectAsState()
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .monetContentBackground(colorResource(R.color.surface_card))
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            BasicText(
                stringResource(R.string.usb_hw_verify_title),
                style = settingsTextStyle().copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
            )
            Spacer(Modifier.height(12.dp))
            BasicText(
                stringResource(R.string.usb_hw_verify_desc),
                Modifier.fillMaxWidth(),
                style = settingsTextStyle(summary = true).copy(lineHeight = 21.sp),
            )
            Spacer(Modifier.height(10.dp))
            val statusText =
                when (state) {
                    com.smartisan.music.playback.UsbVolumeProbe.L3State.PLAYING ->
                        stringResource(R.string.usb_hw_verify_playing)
                    com.smartisan.music.playback.UsbVolumeProbe.L3State.AWAIT_CONFIRM ->
                        stringResource(R.string.usb_hw_verify_await)
                    com.smartisan.music.playback.UsbVolumeProbe.L3State.VERIFIED -> "已验证通过 ✅"
                    com.smartisan.music.playback.UsbVolumeProbe.L3State.FAILED -> "验证失败：音量不可控 ⚠"
                    else -> ""
                }
            if (statusText.isNotEmpty()) {
                BasicText(
                    statusText,
                    style = settingsTextStyle().copy(color = themedAccent(colorResource(R.color.btn_text_color_red))),
                )
                Spacer(Modifier.height(8.dp))
            }
            BasicText(
                stringResource(R.string.usb_hw_verify_play),
                Modifier.clickable(onClick = onPlay).padding(horizontal = 8.dp, vertical = 8.dp),
                style = TextStyle(
                    fontSize = 15.sp, fontWeight = FontWeight.Medium,
                    color = themedAccent(colorResource(R.color.btn_text_color_red)),
                ),
            )
            // [1.4.35·验证体系架空修复] 「通过/不通过」只在测试音真的播完（AWAIT_CONFIRM）
            // 后出现：测试音没播（PLAYING/NOT_DONE，如没有活跃 UAC sink）时根本不给确认入口，
            // 从 UI 层杜绝「验证音频播不出声却能空点通过开零损失」。confirmL3 也加了状态校验兜底。
            if (state == com.smartisan.music.playback.UsbVolumeProbe.L3State.AWAIT_CONFIRM) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    BasicText(
                        stringResource(R.string.usb_hw_verify_fail),
                        Modifier.clickable(onClick = onFail).padding(horizontal = 4.dp, vertical = 8.dp),
                        style = TextStyle(fontSize = 14.sp, color = themedAccent(colorResource(R.color.btn_text_color_red))),
                    )
                    BasicText(
                        stringResource(R.string.usb_hw_verify_pass),
                        Modifier.clickable(onClick = onPass).padding(horizontal = 4.dp, vertical = 8.dp),
                        style = TextStyle(
                            fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            color = themedAccent(colorResource(R.color.btn_text_color_red)),
                        ),
                    )
                }
            }
        }
    }
}

/**
 * [v22·音量] USB 独占音量模式选择弹窗：自动 / 数字音量 / DAC 硬件音量。
 * 每个选项带一句"它到底改了什么、对 bit-perfect 有没有影响"，避免用户只知道名字。
 */
@Composable
internal fun UsbBufferProfileDialog(
    current: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .monetContentBackground(colorResource(R.color.surface_card))
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            BasicText(
                stringResource(R.string.usb_buffer_profile),
                style = settingsTextStyle().copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
            )
            Spacer(Modifier.height(6.dp))
            VolumeModeOption(
                R.string.usb_buffer_profile_low,
                R.string.usb_buffer_profile_low_desc,
                current == com.smartisan.music.playback.UsbBufferProfile.MODE_LOW_LATENCY,
            ) { onSelect(com.smartisan.music.playback.UsbBufferProfile.MODE_LOW_LATENCY) }
            VolumeModeOption(
                R.string.usb_buffer_profile_balanced,
                R.string.usb_buffer_profile_balanced_desc,
                current == com.smartisan.music.playback.UsbBufferProfile.MODE_BALANCED,
            ) { onSelect(com.smartisan.music.playback.UsbBufferProfile.MODE_BALANCED) }
            VolumeModeOption(
                R.string.usb_buffer_profile_stability,
                R.string.usb_buffer_profile_stability_desc,
                current == com.smartisan.music.playback.UsbBufferProfile.MODE_STABILITY,
            ) { onSelect(com.smartisan.music.playback.UsbBufferProfile.MODE_STABILITY) }
            VolumeModeOption(
                R.string.usb_buffer_profile_smart,
                R.string.usb_buffer_profile_smart_desc,
                current == com.smartisan.music.playback.UsbBufferProfile.MODE_SMART,
            ) { onSelect(com.smartisan.music.playback.UsbBufferProfile.MODE_SMART) }
            Spacer(Modifier.height(14.dp))
            BasicText(
                stringResource(R.string.settings_desc_dialog_button),
                Modifier
                    .align(Alignment.End)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                style = TextStyle(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = themedAccent(colorResource(R.color.btn_text_color_red)),
                ),
            )
        }
    }
}

@Composable
internal fun UsbVolumeModeDialog(
    current: com.smartisan.music.playback.UsbVolumeMode,
    /** [1.4.30·R170] 三态：DETECTED 只能说"检测到"，不能说"可用"。 */
    hwVerification: com.smartisan.music.playback.UsbVolume.HardwareVerification,
    zeroLoss: Boolean,
    onSelect: (com.smartisan.music.playback.UsbVolumeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val hardwareSupported =
        hwVerification != com.smartisan.music.playback.UsbVolume.HardwareVerification.UNAVAILABLE
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .monetContentBackground(colorResource(R.color.surface_card))
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            BasicText(
                stringResource(R.string.usb_volume_mode),
                style = settingsTextStyle().copy(fontWeight = FontWeight.Bold, fontSize = 17.sp),
            )
            Spacer(Modifier.height(6.dp))
            VolumeModeOption(
                R.string.usb_volume_mode_auto,
                R.string.usb_volume_mode_desc_auto,
                current == com.smartisan.music.playback.UsbVolumeMode.AUTO,
            ) { onSelect(com.smartisan.music.playback.UsbVolumeMode.AUTO) }
            VolumeModeOption(
                R.string.usb_volume_mode_digital,
                R.string.usb_volume_mode_desc_digital,
                current == com.smartisan.music.playback.UsbVolumeMode.DIGITAL,
            ) { onSelect(com.smartisan.music.playback.UsbVolumeMode.DIGITAL) }
            VolumeModeOption(
                R.string.usb_volume_mode_dac,
                R.string.usb_volume_mode_desc_hardware,
                current == com.smartisan.music.playback.UsbVolumeMode.HARDWARE,
            ) { onSelect(com.smartisan.music.playback.UsbVolumeMode.HARDWARE) }
            // [1.4.26·R79-c] 选了「DAC 硬件音量」但本机 DAC 不支持时，UsbVolume 会静默
            // 回退数字音量（HARDWARE -> DIGITAL）。旧版 UI 不给任何提示，用户以为在用
            // 硬件音量，实际走的是软件音量。这里把真实情况直接写在选项下面。
            if (current == com.smartisan.music.playback.UsbVolumeMode.HARDWARE && !hardwareSupported) {
                Spacer(Modifier.height(6.dp))
                BasicText(
                    stringResource(R.string.usb_volume_mode_hw_unsupported),
                    Modifier.fillMaxWidth(),
                    style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
                )
            } else if (
                current == com.smartisan.music.playback.UsbVolumeMode.HARDWARE &&
                hwVerification ==
                    com.smartisan.music.playback.UsbVolume.HardwareVerification.DETECTED
            ) {
                // [1.4.30·R170] 中间态：不拦着用户用，但必须说清"没验证过"。
                // 硬拦成数字音量是倒退（R161 的假阴性就是被硬拦的后果），
                // 所以这里只提示，运行期由 onHardwareWriteFailed 兜底降级。
                Spacer(Modifier.height(6.dp))
                BasicText(
                    stringResource(R.string.usb_volume_mode_hw_detected),
                    Modifier.fillMaxWidth(),
                    style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
                )
            }
            if (zeroLoss) {
                Spacer(Modifier.height(6.dp))
                BasicText(
                    stringResource(
                        if (hardwareSupported) R.string.usb_volume_mode_zero_loss_forced
                        else R.string.usb_volume_mode_zero_loss_no_hw
                    ),
                    Modifier.fillMaxWidth(),
                    style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
                )
            }
            Spacer(Modifier.height(14.dp))
            BasicText(
                stringResource(R.string.settings_desc_dialog_button),
                Modifier
                    .align(Alignment.End)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                style = TextStyle(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = themedAccent(colorResource(R.color.btn_text_color_red)),
                ),
            )
        }
    }
}

@Composable
internal fun VolumeModeOption(
    title: Int,
    desc: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(
                stringResource(title),
                style =
                    settingsTextStyle().copy(
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
                    ),
            )
            BasicText(
                stringResource(desc),
                Modifier.fillMaxWidth(),
                style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
            )
        }
        if (selected) {
            BasicText(
                "✓",
                Modifier.padding(start = 10.dp, top = 1.dp),
                style =
                    settingsTextStyle().copy(
                        fontWeight = FontWeight.Bold,
                        color = themedAccent(colorResource(R.color.btn_text_color_red)),
                    ),
            )
        }
    }
}

@Composable
internal fun ArtistSeparatorsDialog(
    initialSeparators: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var separators by remember(initialSeparators) { mutableStateOf(initialSeparators) }
    var input by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun addInput(): Set<String> {
        val parsed = parseArtistSeparatorInput(input)
        if (parsed.isNotEmpty()) {
            separators = separators + parsed
            input = ""
        }
        return separators
    }
    SmartisanModal(
        onDismiss,
        Modifier.widthIn(max = dimensionResource(R.dimen.revone_global_dialog_content_width))
            .fillMaxWidth(),
    ) {
        // [v19·键盘修正] 请求焦点显示光标后立刻 hide 输入法，只开光标不弹键盘。
        val keyboardController = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) {
            delay(300)
            focus.requestFocus()
            keyboardController?.hide()
        }
        Column(
            Modifier.fillMaxWidth()
                .cardTextureMonet(R.drawable.revone_global_dialog_shape_background)
        ) {
            Box(
                Modifier.fillMaxWidth()
                    .height(dimensionResource(R.dimen.revone_dialog_button_height)),
                contentAlignment = Alignment.Center,
            ) {
                // [1.4.9·G-49] 弹窗样式统一 token：标题 17 半粗，用主题色资源。
                BasicText(
                    stringResource(R.string.artist_separators),
                    style =
                        TextStyle(
                            color = colorResource(R.color.title_color),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            platformStyle = PlatformTextStyle(includeFontPadding = true),
                        ),
                )
            }
            Column(
                Modifier.fillMaxWidth()
                    .cardTextureMonet(R.drawable.revone_global_dialog_message_background)
                    .padding(horizontal = 18.dp)
            ) {
                // [护栏 G-34·1.4.7 落地] 卡片外孤行的用途说明并进点开的现成弹窗，不再单独挂卡片外。
                BasicText(
                    stringResource(R.string.artist_split_rules_summary),
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
                )
                // [1.4.10·G-57] 「可同时使用多个分隔符」与上一行说明同左对齐、同字号同色，
                // 去掉 1.4.9 的居中 + textAlign.Center（视觉断裂、字号也不一致）。
                BasicText(
                    stringResource(R.string.artist_separators_hint),
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    style = settingsTextStyle(summary = true).copy(fontSize = 13.sp, lineHeight = 19.sp),
                )
                Row(
                    Modifier.fillMaxWidth().height(42.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (separators.isEmpty())
                        BasicText(
                            stringResource(R.string.not_set),
                            style = settingsTextStyle(summary = true).copy(fontSize = 15.sp),
                        )
                    separators.sorted().forEach { separator ->
                        Box(
                            Modifier.padding(end = 8.dp)
                                .height(36.dp)
                                .background(
                                    colorResource(R.color.surface_raised),
                                    RoundedCornerShape(5.dp),
                                )
                                .border(
                                    1.dp,
                                    colorResource(R.color.input_border),
                                    RoundedCornerShape(5.dp),
                                )
                                .clickable { separators = separators - separator }
                                .padding(start = 16.dp, end = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            // [1.4.10·G-57] 删除键从字符串「×」改为带圈小图标按钮：
                            // 1.4.9 用 "$separator ×" 字面量，当分隔符本身是「×」时变成「× ×」，
                            // 两个乘号分不清哪个是删除键。带圈图标与输入框的删除图标同款，
                            // 一眼可辨「这是按钮不是字符」。
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BasicText(
                                    separator,
                                    style =
                                        settingsTextStyle(summary = true)
                                            .copy(fontSize = 15.sp),
                                )
                                Image(
                                    rememberSmartisanDrawablePainter(R.drawable.quick_icon_delete),
                                    stringResource(R.string.delete),
                                    Modifier.size(18.dp).padding(start = 4.dp),
                                    contentScale = ContentScale.Inside,
                                )
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 18.dp).height(44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f)
                            .height(40.dp)
                            .smartisanPainterBackground(rememberSmartisanDrawablePainter(R.drawable.edit_text_bg))
                                .border(
                                    1.dp,
                                    colorResource(R.color.setting_item_summary_text_color).copy(alpha = 0.25f),
                                    RoundedCornerShape(4.dp),
                                ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val sepField = rememberCursorEndField(input) { input = it }
                        BasicTextField(
                            sepField.first,
                            sepField.second,
                            Modifier.weight(1f)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .focusRequester(focus),
                            singleLine = true,
                            textStyle =
                                TextStyle(
                                    color = colorResource(R.color.editor_text_color),
                                    fontSize = 15.sp,
                                    platformStyle = PlatformTextStyle(includeFontPadding = true),
                                ),
                            cursorBrush = SolidColor(colorResource(R.color.editor_text_color)),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { addInput() }),
                            decorationBox = { field ->
                                Box {
                                    if (input.isEmpty())
                                        BasicText(
                                            stringResource(R.string.artist_custom_separator_hint),
                                            style =
                                                TextStyle(
                                                    color =
                                                        colorResource(
                                                            R.color.editor_hint_text_color
                                                        ),
                                                    fontSize = 15.sp,
                                                    platformStyle =
                                                        PlatformTextStyle(
                                                            includeFontPadding = true
                                                        ),
                                                ),
                                        )
                                    field()
                                }
                            },
                        )
                        Image(
                            rememberSmartisanDrawablePainter(R.drawable.quick_icon_delete),
                            stringResource(R.string.delete),
                            Modifier.size(32.dp).clickable { input = "" },
                            contentScale = ContentScale.Inside,
                        )
                    }
                    Box(
                        Modifier.padding(start = 8.dp)
                            .size(64.dp, 40.dp)
                            .background(
                                colorResource(R.color.surface_raised_soft),
                                RoundedCornerShape(7.dp),
                            )
                            // [1.4.9·G-49] 去硬编码边框色，走资源跟随主题。
                            .border(1.dp, colorResource(R.color.input_border), RoundedCornerShape(7.dp))
                            .clickable { addInput() },
                        contentAlignment = Alignment.Center,
                    ) {
                        BasicText(
                            stringResource(R.string.add),
                            style =
                                TextStyle(
                                    // [1.4.9·G-49] 按钮统一 15 主题色。
                                    color = themedInkRes(R.color.btn_text_color_blue),
                                    fontSize = 15.sp,
                                ),
                        )
                    }
                }
            }
            SmartisanDialogButton(
                stringResource(R.string.done),
                { onConfirm(addInput()) },
                Modifier.fillMaxWidth()
                    .height(dimensionResource(R.dimen.revone_dialog_button_height)),
                backgroundRes = R.drawable.revone_dialog_button_bg_selector,
                textColorRes = R.color.blue_btn_text_color_selector,
            )
        }
    }
}

