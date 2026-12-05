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
@Composable
internal fun AudioFxSettingsPage(
    active: Boolean,
    playbackSettings: PlaybackSettings,
    onClose: () -> Unit,
    onAudioFxPresetChange: (AudioFxPreset) -> Unit,
    onAudioFxCustomGainDbPointsChange: (List<Float>) -> Unit,
    modifier: Modifier = Modifier,
) {
    // [1.4.20·摒弃开关] 没有开关状态，它用什么就是什么：当前预设即 audioFxPreset。
    // 原声对应全平曲线，天然「原声就是原声」，不再靠隐藏总闸兜回 Original。
    val preset = playbackSettings.audioFxPreset
    // [1.4.18·均衡器] 选中的耳机预设 key（V4/AutoEQ），非空时优先于内置 preset。
    val selectedEqKey = playbackSettings.eqPresetKey
    // [1.4.12·S05] 混响强度：沿用本文件已有的"Composable 直接构造 PlaybackSettingsStore"模式，
    // 不必穿过 4 层回调签名。读写都走 store，settings flow 会把新值推回 PcmDsp.configure。
    val reverbContext = androidx.compose.ui.platform.LocalContext.current
    val reverbScope = rememberCoroutineScope()
    val reverbStore = remember(reverbContext) {
        runCatching { com.smartisan.music.data.settings.PlaybackSettingsStore(reverbContext) }.getOrNull()
    }
    val reverbModes = AudioFxReverbMode.entries
    // [1.4.18·切引擎即时生效] 系统直读（DIRECT）引擎下 App 拿不到 PCM，自研音效全部失效：
    // 整个均衡器页置灰并给出明确说明。必须用 collectAsState 订阅引擎 flow，
    // 切完引擎退回本页立即刷新，不再需要退到主界面再进。
    val engineModeHere by com.smartisan.music.data.settings.EngineModeStore.mode.collectAsState()
    val directEngine = engineModeHere == com.smartisan.music.data.settings.EngineModeStore.Mode.DIRECT
    // [v20·零损失] EQ 会破坏逐字节直传，零损失开启时整页 EQ 置灰。
    val zeroLossEq by com.smartisan.music.data.settings.UsbZeroLossStore.enabled.collectAsState()
    // [1.4.20·摒弃开关] fxUsable 不再依赖隐藏总闸（该字段已彻底删除），
    // 由引擎能力 + 零损失共同决定：DIRECT 无 PCM 或零损失模式下置灰并给出说明。
    val fxUsable = !directEngine && !zeroLossEq

    // [1.4.23·弹窗改造] 压限强度/声道平衡/ReplayGain增益/变速 从"点击循环数值"改为
    // 点开输入弹窗（复用下方 EQ dB 弹窗同款 SmartisanModal）。editingFx 非空时展示对应弹窗。
    var editingFx by remember { mutableStateOf<Int?>(null) }
    var fxInput by rememberSaveable { mutableStateOf("") }
    // 0=压限强度(0..100) 1=声道平衡(-100..100) 2=ReplayGain增益(-6..6) 3=变速(50..200)
    val fxTitle = when (editingFx) {
        0 -> stringResource(R.string.fx_compressor_strength)
        1 -> stringResource(R.string.fx_channel_balance)
        2 -> stringResource(R.string.fx_replaygain_gain)
        3 -> stringResource(R.string.fx_speed)
        else -> ""
    }
    val fxRangeHint = when (editingFx) {
        0 -> "0 ~ 100（%）"
        1 -> "-100（全左） ~ +100（全右）"
        2 -> "-6 ~ +6 dB"
        3 -> "0.50x ~ 2.00x（输入 50~200）"
        else -> ""
    }

    // 动态小字：像 Salt Player 一样显示「N 个滤波器 ±X.X dB」，不再千篇一律。
    @Composable
    fun eqSummary(key: String?): String {
        // [1.4.23·修假空壳] 直接按 key 查三个数据源，不再用 startsWith("v4_") 前缀猜测——
        // V4 预设的真实 key 是 akg_k240_mk2 / bose_qc35 等（无前缀），旧判断导致 20 个
        // V4 预设一律查不到→显示"原声"，用户误以为"预设是空壳"。band.id 里才有 v4_ 前缀。
        val bands = key?.let {
            com.smartisan.music.data.settings.SaltEqPresets.bands[it]
                ?: com.smartisan.music.data.settings.SaltEqCatalog.v4Bands[it]
                ?: com.smartisan.music.data.settings.SaltEqCatalog.autoEqBands[it]
        } ?: return stringResource(R.string.audio_fx_original_summary)
        if (bands.isEmpty()) return stringResource(R.string.audio_fx_original_summary)
        val peak = bands.maxOf { kotlin.math.abs(it.gainDb) }
        val sign = if (bands.sumOf { it.gainDb.toDouble() } >= 0) "+" else "-"
        return "${bands.size} 个滤波器 $sign${"%.1f".format(peak)} dB"
    }

    SettingsScaffold(
        active,
        stringResource(R.string.equalizer),
        onClose,
        modifier,
        pinnedHeader = {
            // [1.4.23·EQ固定频响] 频响卡片钉在顶部，下方预设/音效选项滚动时它不动。
            SettingsGap()
            // [v20·零损失] 明确告知为何整页 EQ 置灰。
            if (zeroLossEq) {
                BasicText(
                    stringResource(R.string.usb_zero_loss_locked),
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
                    style = settingsTextStyle(summary = true),
                )
            }
            Column(
                Modifier.fillMaxWidth()
                    .height(188.dp)
                    .smartisanShadowBackground(RowShape.Single.background, RowShape.Single.shadow)
                    .padding(start = 18.dp, top = 10.dp, end = 18.dp, bottom = 12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .height(34.dp)
                        .alpha(if (fxUsable) 1f else 0.72f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(
                        stringResource(R.string.audio_fx_curve),
                        Modifier.weight(1f),
                        style = settingsTextStyle(),
                    )
                    BasicText(
                        preset.labelText(),
                        style = settingsTextStyle(summary = true),
                    )
                }
                AudioFxCurve(
                    preset,
                    fxUsable,
                    playbackSettings.audioFxCustomGainDbPoints,
                    onAudioFxCustomGainDbPointsChange,
                    Modifier.fillMaxWidth().weight(1f),
                    eqPresetKey = selectedEqKey,
                )
            }
            SettingsGap()
        },
    ) {
        // [1.4.20·摒弃开关] 没有独立的「启用音效」开关：原声即默认、选原声即全平曲线，
        // 其它预设即对应 DSP，自己调即自定义曲线；开关概念整体移除。
        if (directEngine) {
            BasicText(
                stringResource(R.string.audio_fx_direct_note),
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 8.dp),
                style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
            )
        }
        // [1.4.18·均衡器] 按 Salt Player 的方式分类：内置 / V4 耳机 / AutoEQ 耳机。
        // 内置预设（原声 + 5 个场景）；选中即关闭耳机预设 key。
        SettingsSection(R.string.eq_section_builtin) {
            Column(Modifier.selectableGroup()) {
                AudioFxPreset.entries.forEachIndexed { index, item ->
                    val source = remember { MutableInteractionSource() }
                    val pressed by source.collectSmartisanPressedAsState()
                    val selected = selectedEqKey.isBlank() && item == preset
                    SettingsRow(
                        R.string.equalizer,
                        if (item == AudioFxPreset.Original) eqSummary(null)
                        else item.saltKey?.let { eqSummary(it) } ?: item.summaryText(),
                        RowShape.at(index, AudioFxPreset.entries.size),
                        fxUsable,
                        source,
                        Modifier.selectable(
                            selected,
                            source,
                            null,
                            enabled = fxUsable,
                            role = Role.RadioButton,
                            onClick = smartisanClick { onAudioFxPresetChange(item) },
                        ),
                        titleAccessoryGap = 10.dp,
                        titleText = item.labelText(),
                    ) {
                        EqRadio(selected, fxUsable, pressed)
                    }
                }
            }
        }
        // V4 耳机预设（Salt V4 tab 精确参数）——[1.4.23·长列表折叠] 默认收起
        val v4Keys = com.smartisan.music.data.settings.SaltEqCatalog.v4Bands.keys.toList()
        val v4Selected = selectedEqKey in com.smartisan.music.data.settings.SaltEqCatalog.v4Bands
        CollapsibleSettingsSection(
            R.string.eq_section_v4,
            summary = if (v4Selected) eqSummary(selectedEqKey) else "",
            expandedByDefault = v4Selected,
        ) {
            Column(Modifier.selectableGroup()) {
                v4Keys.forEachIndexed { index, key ->
                    val source = remember { MutableInteractionSource() }
                    val pressed by source.collectSmartisanPressedAsState()
                    val selected = selectedEqKey == key
                    SettingsRow(
                        R.string.equalizer,
                        eqSummary(key),
                        RowShape.at(index, v4Keys.size),
                        fxUsable,
                        source,
                        Modifier.selectable(
                            selected, source, null, enabled = fxUsable, role = Role.RadioButton,
                            onClick = smartisanClick { reverbScope.launch { reverbStore?.setEqPresetKey(key) } },
                        ),
                        titleAccessoryGap = 10.dp,
                        titleText = com.smartisan.music.data.settings.SaltEqCatalog.v4Names[key] ?: key,
                    ) {
                        EqRadio(selected, fxUsable, pressed)
                    }
                }
            }
        }
        // AutoEQ 耳机预设（Salt AutoEQ tab，从 8850 个中精选知名型号）——默认收起
        val autoEqKeys = com.smartisan.music.data.settings.SaltEqCatalog.autoEqBands.keys.toList()
        val autoEqSelected = selectedEqKey in com.smartisan.music.data.settings.SaltEqCatalog.autoEqBands
        CollapsibleSettingsSection(
            R.string.eq_section_autoeq,
            summary = if (autoEqSelected) eqSummary(selectedEqKey) else "",
            expandedByDefault = autoEqSelected,
        ) {
            Column(Modifier.selectableGroup()) {
                autoEqKeys.forEachIndexed { index, key ->
                    val source = remember { MutableInteractionSource() }
                    val pressed by source.collectSmartisanPressedAsState()
                    val selected = selectedEqKey == key
                    SettingsRow(
                        R.string.equalizer,
                        eqSummary(key),
                        RowShape.at(index, autoEqKeys.size),
                        fxUsable,
                        source,
                        Modifier.selectable(
                            selected, source, null, enabled = fxUsable, role = Role.RadioButton,
                            onClick = smartisanClick { reverbScope.launch { reverbStore?.setEqPresetKey(key) } },
                        ),
                        titleAccessoryGap = 10.dp,
                        titleText = com.smartisan.music.data.settings.SaltEqCatalog.autoEqNames[key] ?: key,
                    ) {
                        EqRadio(selected, fxUsable, pressed)
                    }
                }
            }
        }
        // [1.4.12·S05] 混响强度独立入口：用户此前在音效页找不到混响——它只被写死在预设
        // 配比里（人声/清澈 0.13，其余 0.05），无从调节。这里给出可见、可选的四档 + 跟随预设。
        // [1.4.25·R48] 去掉混响卡片前多余的 SettingsGap——它让混响标题上方间距达 75px，
        // 而 V4/AutoEQ 标题上方仅 33px，同一类标题却不对齐。去掉后与其它标题一致。
        SettingsSection(R.string.audio_fx_reverb) {
            val currentReverb = playbackSettings.audioFxReverbMode
            reverbModes.forEachIndexed { index, mode ->
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectSmartisanPressedAsState()
                SettingsRow(
                    reverbModeLabelRes(mode),
                    stringResource(reverbModeSummaryRes(mode)),
                    RowShape.at(index, reverbModes.size),
                    fxUsable,
                    source,
                    Modifier.selectable(
                        mode == currentReverb,
                        source,
                        null,
                        enabled = fxUsable,
                        role = Role.RadioButton,
                        onClick = smartisanClick {
                            reverbScope.launch { reverbStore?.setAudioFxReverbMode(mode) }
                        },
                    ),
                    titleAccessoryGap = 10.dp,
                ) {
                    Box(
                        Modifier.padding(end = 6.dp)
                            .size(28.dp)
                            .alpha(if (fxUsable) 1f else 0.62f)
                    ) {
                        if (mode == currentReverb)
                            Image(
                                rememberSmartisanDrawablePainter(
                                    R.drawable.selector_radio_choice,
                                    enabled = fxUsable,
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
        // ===== [1.4.20·P0/P1/P2] 音效增强全家桶：全部用户可见可开关 =====
        SettingsGap()
        // [1.4.21] DIRECT 引擎无 PCM，这些音效无法生效，给出如实说明（不静默挂羊头）
        if (directEngine) {
            BasicText(
                stringResource(R.string.audio_fx_direct_note),
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 8.dp),
                style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
            )
        }
        SettingsSection(R.string.eq_section_effects) {
            val s = playbackSettings
            // P0 播放/暂停淡入淡出
            SettingsSwitchDialogRow(
                R.string.fx_playpause_fade,
                s.playPauseFadeEnabled,
                RowShape.Top,
                { reverbScope.launch { reverbStore?.setPlayPauseFadeEnabled(it) } },
                descOn = R.string.fx_playpause_fade_on,
                descOff = R.string.fx_playpause_fade_off,
            )
            // P1 压限器 [v20·零损失置灰]
            SettingsSwitchDialogRow(
                R.string.fx_compressor,
                s.compressorEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setCompressorEnabled(it) } },
                descOn = R.string.fx_compressor_on,
                descOff = R.string.fx_compressor_off,
                enabled = !zeroLossEq,
                lockedSummary = if (zeroLossEq) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            SettingsValueRow(
                R.string.fx_compressor_strength,
                stringResource(R.string.fx_compressor_strength_value, s.compressorStrength),
                true,
                RowShape.Middle,
                onClick = { editingFx = 0; fxInput = s.compressorStrength.toString() },
            )
            // P1 音乐厅 [v20·零损失置灰]
            SettingsSwitchDialogRow(
                R.string.fx_concert_hall,
                s.concertHallEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setConcertHallEnabled(it) } },
                descOn = R.string.fx_concert_hall_on,
                descOff = R.string.fx_concert_hall_off,
                enabled = !zeroLossEq,
                lockedSummary = if (zeroLossEq) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            // P1 V3 增强混响 [v20·零损失置灰]
            SettingsSwitchDialogRow(
                R.string.fx_v3_reverb,
                s.v3ReverbEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setV3ReverbEnabled(it) } },
                descOn = R.string.fx_v3_reverb_on,
                descOff = R.string.fx_v3_reverb_off,
                enabled = !zeroLossEq,
                lockedSummary = if (zeroLossEq) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            // P1 声道平衡
            val balanceLabel = when {
                s.channelBalance < 0 -> stringResource(R.string.fx_channel_balance_left, -s.channelBalance)
                s.channelBalance > 0 -> stringResource(R.string.fx_channel_balance_right, s.channelBalance)
                else -> stringResource(R.string.fx_channel_balance_center)
            }
            SettingsValueRow(
                R.string.fx_channel_balance,
                stringResource(R.string.fx_channel_balance_value, balanceLabel),
                true,
                RowShape.Middle,
                onClick = { editingFx = 1; fxInput = s.channelBalance.toString() },
            )
            // P1 ReplayGain [v20·零损失置灰]
            SettingsSwitchDialogRow(
                R.string.fx_replaygain,
                s.replayGainEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setReplayGainEnabled(it) } },
                descOn = R.string.fx_replaygain_on,
                descOff = R.string.fx_replaygain_off,
                enabled = !zeroLossEq,
                lockedSummary = if (zeroLossEq) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            SettingsSwitchDialogRow(
                R.string.fx_replaygain_fallback,
                s.replayGainFallbackEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setReplayGainFallbackEnabled(it) } },
                descOn = R.string.fx_replaygain_fallback_on,
                descOff = R.string.fx_replaygain_fallback_off,
                enabled = !zeroLossEq,
                lockedSummary = if (zeroLossEq) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            SettingsValueRow(
                R.string.fx_replaygain_gain,
                stringResource(R.string.fx_replaygain_gain_value, s.replayGainGainDb),
                true,
                RowShape.Middle,
                onClick = { editingFx = 2; fxInput = s.replayGainGainDb.toString() },
            )
            // P0 增益可视化
            SettingsSwitchDialogRow(
                R.string.fx_gain_meter,
                s.gainMeterEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setGainMeterEnabled(it) } },
                descOn = R.string.fx_gain_meter_on,
                descOff = R.string.fx_gain_meter_off,
            )
            // P2 倒放 [v20·零损失置灰]
            SettingsSwitchDialogRow(
                R.string.fx_reverse,
                s.reverseEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setReverseEnabled(it) } },
                descOn = R.string.fx_reverse_on,
                descOff = R.string.fx_reverse_off,
                enabled = !zeroLossEq,
                lockedSummary = if (zeroLossEq) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            // P2 变速 [v20·零损失置灰]
            SettingsSwitchDialogRow(
                R.string.fx_varispeed,
                s.variSpeedEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setVariSpeedEnabled(it) } },
                descOn = R.string.fx_varispeed_on,
                descOff = R.string.fx_varispeed_off,
                enabled = !zeroLossEq,
                lockedSummary = if (zeroLossEq) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            SettingsValueRow(
                R.string.fx_speed,
                stringResource(R.string.fx_speed_value, s.playbackSpeedX100 / 100f),
                true,
                RowShape.Middle,
                onClick = { editingFx = 3; fxInput = s.playbackSpeedX100.toString() },
            )
            // 3A 回退开关（修审计#8 死开关）
            SettingsSwitchDialogRow(
                R.string.fx_bass_dsp,
                s.bassDspEnabled,
                RowShape.Middle,
                { reverbScope.launch { reverbStore?.setBassDspEnabled(it) } },
                descOn = R.string.fx_bass_dsp_on,
                descOff = R.string.fx_bass_dsp_off,
            )
            // [1.4.21·P2] 软件音量平滑接力+读回
            SettingsSwitchDialogRow(
                R.string.fx_smooth_volume,
                s.smoothVolumeHandoffEnabled,
                RowShape.Bottom,
                { reverbScope.launch { reverbStore?.setSmoothVolumeHandoffEnabled(it) } },
                descOn = R.string.fx_smooth_volume_on,
                descOff = R.string.fx_smooth_volume_off,
            )
        }
        SettingsGap()

        // [1.4.23·弹窗改造] 四项数值输入弹窗，复用 EQ dB 弹窗同款 SmartisanModal 结构。
        val fxEditing = editingFx
        if (fxEditing != null) {
            val fxFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            SmartisanModal(
                { editingFx = null },
                Modifier.widthIn(max = dimensionResource(R.dimen.revone_global_dialog_content_width))
                    .fillMaxWidth(),
            ) {
                // [v19·键盘修正] 请求焦点显示光标（停在末尾）后立刻 hide 输入法——
                // 只开光标不弹键盘；用户主动点输入框时才弹（联网核对的标准做法）。
                val keyboardController = LocalSoftwareKeyboardController.current
                LaunchedEffect(Unit) {
                    delay(250)
                    fxFocus.requestFocus()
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
                        BasicText(
                            fxTitle,
                            style = TextStyle(
                                color = colorResource(R.color.title_color),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth()
                            .cardTextureMonet(R.drawable.revone_global_dialog_message_background)
                            .padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().height(44.dp)
                                .smartisanPainterBackground(rememberSmartisanDrawablePainter(R.drawable.edit_text_bg))
                                    .border(
                                        1.dp,
                                        colorResource(R.color.setting_item_summary_text_color).copy(alpha = 0.25f),
                                        RoundedCornerShape(4.dp),
                                    ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val fxField = rememberCursorEndField(fxInput) { fxInput = it }
                            BasicTextField(
                                fxField.first,
                                fxField.second,
                                Modifier.weight(1f)
                                    .padding(horizontal = 12.dp)
                                    .focusRequester(fxFocus),
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = colorResource(R.color.editor_text_color),
                                    fontSize = 15.sp,
                                ),
                                cursorBrush = SolidColor(colorResource(R.color.editor_text_color)),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = {
                                    applyFxValue(fxEditing, fxInput, reverbStore, reverbScope)
                                    editingFx = null
                                }),
                                decorationBox = { field ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (fxInput.isEmpty())
                                            BasicText(
                                                fxRangeHint,
                                                style = settingsTextStyle(summary = true),
                                            )
                                        field()
                                    }
                                },
                            )
                        }
                        BasicText(
                            "输入范围：$fxRangeHint",
                            Modifier.padding(top = 8.dp),
                            style = settingsTextStyle(summary = true).copy(fontSize = 12.sp),
                        )
                    }
                    SmartisanDialogButton(
                        stringResource(R.string.done),
                        {
                            applyFxValue(fxEditing, fxInput, reverbStore, reverbScope)
                            editingFx = null
                        },
                        Modifier.fillMaxWidth()
                            .height(dimensionResource(R.dimen.revone_dialog_button_height)),
                        backgroundRes = R.drawable.revone_dialog_button_bg_selector,
                        textColorRes = R.color.blue_btn_text_color_selector,
                    )
                }
            }
        }
    }
}

/** [1.4.23·弹窗改造] 把输入串解析、钳制到对应范围并写回 store。 */
internal fun applyFxValue(
    field: Int,
    input: String,
    store: com.smartisan.music.data.settings.PlaybackSettingsStore?,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    if (store == null) return
    val v = input.trim().toIntOrNull() ?: return
    scope.launch {
        when (field) {
            0 -> store.setCompressorStrength(v.coerceIn(0, 100))
            1 -> store.setChannelBalance(v.coerceIn(-100, 100))
            2 -> store.setReplayGainGainDb(v.coerceIn(-6, 6))
            3 -> store.setPlaybackSpeedX100(v.coerceIn(50, 200))
        }
    }
}

/** [1.4.18·均衡器] 预设选中态的单选圆点，复用系统现成 selector 资源。 */
@Composable
internal fun EqRadio(selected: Boolean, enabled: Boolean, pressed: Boolean) {
    Box(
        Modifier.padding(end = 6.dp)
            .size(28.dp)
            .alpha(if (enabled) 1f else 0.62f),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Image(
                rememberSmartisanDrawablePainter(
                    R.drawable.selector_radio_choice,
                    enabled = enabled,
                    pressed = pressed,
                ),
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Inside,
            )
        }
    }
}

internal fun reverbModeLabelRes(mode: AudioFxReverbMode): Int = when (mode) {
    AudioFxReverbMode.FollowPreset -> R.string.audio_fx_reverb_follow
    AudioFxReverbMode.Off -> R.string.audio_fx_reverb_off
    AudioFxReverbMode.Weak -> R.string.audio_fx_reverb_weak
    AudioFxReverbMode.Medium -> R.string.audio_fx_reverb_medium
    AudioFxReverbMode.Strong -> R.string.audio_fx_reverb_strong
}

internal fun reverbModeSummaryRes(mode: AudioFxReverbMode): Int = when (mode) {
    AudioFxReverbMode.FollowPreset -> R.string.audio_fx_reverb_follow_summary
    AudioFxReverbMode.Off -> R.string.audio_fx_reverb_off_summary
    AudioFxReverbMode.Weak -> R.string.audio_fx_reverb_weak_summary
    AudioFxReverbMode.Medium -> R.string.audio_fx_reverb_medium_summary
    AudioFxReverbMode.Strong -> R.string.audio_fx_reverb_strong_summary
}

@Composable
internal fun MemoryPage(
    active: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context.applicationContext) {
        com.smartisan.music.data.memory.ListeningMemoryStore(context.applicationContext)
    }
    val memory by store.memory.collectAsState(
        initial = com.smartisan.music.data.memory.ListeningMemory()
    )
    SettingsScaffold(active, stringResource(R.string.memory), onClose, modifier) {
        if (memory.totalPlays <= 0L) {
            SettingsSection(R.string.memory) {
                MemoryRow(
                    stringResource(R.string.memory_total_plays),
                    stringResource(R.string.memory_empty),
                    RowShape.Single,
                )
            }
        } else {
            val insight = memory.insight()
            SettingsSection(R.string.memory_total_plays) {
                MemoryRow(
                    stringResource(R.string.memory_total_plays),
                    context.getString(
                        R.string.memory_total_plays_value,
                        insight.totalPlays.toInt(),
                        com.smartisan.music.data.memory.formatListenedDuration(
                            insight.totalPlayedMs
                        ),
                    ),
                    RowShape.Top,
                )
                if (insight.favouriteHourStart >= 0) {
                    MemoryRow(
                        stringResource(R.string.memory_active_hours),
                        context.getString(
                            R.string.memory_hour_range,
                            insight.favouriteHourStart,
                            insight.favouriteHourEnd,
                        ),
                        RowShape.Middle,
                    )
                }
                MemoryRow(
                    stringResource(R.string.memory_hi_res_ratio),
                    "${insight.highResolutionPercent}%",
                    RowShape.Bottom,
                )
            }
            if (insight.topArtists.isNotEmpty()) {
                SettingsSection(R.string.memory_top_artist) {
                    insight.topArtists.forEachIndexed { index, entry ->
                        MemoryRow(
                            entry.first,
                            context.getString(R.string.memory_plays_suffix, entry.second),
                            RowShape.at(index, insight.topArtists.size),
                        )
                    }
                }
            }
            if (insight.topAlbums.isNotEmpty()) {
                SettingsSection(R.string.memory_top_album) {
                    insight.topAlbums.forEachIndexed { index, entry ->
                        MemoryRow(
                            entry.first,
                            context.getString(R.string.memory_plays_suffix, entry.second),
                            RowShape.at(index, insight.topAlbums.size),
                        )
                    }
                }
            }
            if (insight.favouriteTracks.isNotEmpty()) {
                SettingsSection(R.string.memory_recent) {
                    insight.favouriteTracks.forEachIndexed { index, track ->
                        MemoryRow(
                            track.title.ifBlank { track.mediaId },
                            context.getString(R.string.memory_plays_suffix, track.playCount),
                            RowShape.at(index, insight.favouriteTracks.size),
                        )
                    }
                }
            }
            SettingsGap()
            MemoryRow(
                stringResource(R.string.memory_clear),
                "",
                RowShape.Single,
                onClick = {
                    scope.launch {
                        store.clear()
                        android.widget.Toast.makeText(
                            context,
                            R.string.memory_cleared,
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            )
        }
        SettingsGap()
    }
}

@Composable
internal fun MemoryRow(
    label: String,
    value: String,
    shape: RowShape,
    onClick: (() -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth()
            .height(dimensionResource(R.dimen.list_item_min_height))
            .smartisanShadowBackground(shape.background, shape.shadow, true, false)
            .then(
                if (onClick != null)
                    Modifier.clickable(source, null, onClick = smartisanClick(onClick))
                else Modifier
            )
            .padding(
                start = dimensionResource(R.dimen.settings_row_content_margin_start),
                end = dimensionResource(R.dimen.settings_row_accessory_margin_end),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            label,
            Modifier.weight(1f).padding(end = 12.dp),
            style = settingsTextStyle(),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
        if (value.isNotBlank()) {
            BasicText(
                value,
                style = settingsTextStyle(summary = true),
                maxLines = 2,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

