package com.smartisan.music.ui.settings

import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.theme.monetContentBackground
import com.smartisan.music.ui.theme.themedAccent
import kotlinx.coroutines.flow.first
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

/**
 * [v18·数值输入弹窗] 把外部 String 状态包装成「进入弹窗光标停在文本末尾」的 TextFieldValue。
 * - 外部 text 变化（打开弹窗时填入初值，如 "+0"/"0"）→ 光标重置到末尾；
 * - 用户自己键入 → 保留其光标位置（不强制末尾），符合 Compose 最佳实践。
 * 返回一个 [TextFieldValue, (TextFieldValue) -> Unit] 对，直接喂给 BasicTextField。
 */
@Composable
internal fun rememberCursorEndField(
    text: String,
    onTextChange: (String) -> Unit,
): Pair<TextFieldValue, (TextFieldValue) -> Unit> {
    var fieldValue by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    // 外部文本变化（初值注入/重置）时把光标挪到末尾。
    LaunchedEffect(text) {
        if (fieldValue.text != text) {
            fieldValue = TextFieldValue(text, TextRange(text.length))
        }
    }
    val onValue: (TextFieldValue) -> Unit = { v ->
        fieldValue = v
        if (v.text != text) onTextChange(v.text)
    }
    return fieldValue to onValue
}

@Composable
// [护栏 G-31·1.4.6 落地] 设置页卡片顺序；1.4.8 在 G-36 下把外观卡片上移：
// ui→appearance(深色模式/色彩主题/状态栏沉浸)→output→diagnostics→playback→file_scan→memory；
// 资料库整卡取消，分隔符逻辑/存储/弹窗未动
internal fun SettingsRootPage(
    active: Boolean,
    playbackSettings: PlaybackSettings,
    artistSettings: ArtistSettings,
    navigationSettings: NavigationSettings,
    themeMode: ThemeMode,
    onClose: () -> Unit,
    onScratchEnabledChange: (Boolean) -> Unit,
    onHidePlayerAxisEnabledChange: (Boolean) -> Unit,
    onPopcornSoundEnabledChange: (Boolean) -> Unit,
    onAudioFxClick: () -> Unit,
    onColorThemeClick: () -> Unit,
    onArtistSeparatorsClick: () -> Unit,
    onNavigationClick: () -> Unit,
    onThemeClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onEngineClick: () -> Unit,
    onAppIconClick: () -> Unit,
    /** [V167] 支持开发者：走二级页面（非弹窗）。 */
    onSponsorClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val playbackStore = androidx.compose.runtime.remember(context) {
        runCatching { com.smartisan.music.data.settings.PlaybackSettingsStore(context) }.getOrNull()
    }
    // [v20·零损失] 冲突功能置灰 / 透明降级提示的状态源。
    val zeroLoss by com.smartisan.music.data.settings.UsbZeroLossStore.enabled.collectAsState()
    val fallbackReason by
        com.smartisan.music.playback.UsbExclusiveSinkRef.fallbackReason.collectAsState()
    // [V172·摘要口径] 「已固定 N 项」必须与「导航栏固定项」页的开关状态同源：
    // 本地 bottomCount + 已注册且勾选了固定显示的在线平台。此前只算本地 4 项，
    // 用户固定了 B站后设置页仍显示「已固定 4 项」，与固定项页面的 5 个开启开关矛盾。
    val dockStore = remember(context) {
        com.smartisan.music.online.OnlineDockStore(context)
    }
    val dockedIds by dockStore.dockedSourceIds.collectAsState(
        initial = com.smartisan.music.online.OnlineDockStore.DefaultDocked.toList()
    )
    val onlineSources by com.smartisan.music.online.SourceRegistry.sources.collectAsState(
        initial = emptyList()
    )
    val dockedOnlineCount = onlineSources.count { it.sourceId in dockedIds }
    SettingsScaffold(active, stringResource(R.string.setting), onClose, modifier, complete = true) {
        // [1.4.25·R46] 卡内顺序（用户拍板）：沉浸模式→底栏可见数→图标文字提示→
        // 专辑页播放栏→通知栏布局→对调排序/播放栏(R53)→文字滚动(R44)。
        // 前两项「专辑页播放栏/通知栏布局」由外观卡搬入本卡（R46②）。
        SettingsSection(R.string.settings_section_ui) {
            val uiStore = remember(context) {
                com.smartisan.music.data.settings.UiSettingsStore(context)
            }
            val iconNameHint by uiStore.iconNameHintEnabled.collectAsState(initial = true)
            val immersiveMode by uiStore.immersiveModeEnabled.collectAsState(initial = true)
            val albumPlayBarVisible by
                uiStore.albumPlayActionsVisible.collectAsState(initial = true)
            val notificationCustom by uiStore.notificationCustomLayout.collectAsState(initial = true)
            val sortPlayBarSwap by uiStore.sortPlayBarSwap.collectAsState(initial = false)
            val textMarquee by uiStore.textMarquee.collectAsState(initial = true)
            // 1) 沉浸模式
            SettingsSwitchRow(
                R.string.immersive_mode,
                immersiveMode,
                RowShape.Top,
                { enabled -> scope.launch { uiStore.setImmersiveModeEnabled(enabled) } },
            )
            // 2) 底栏可见数
            val pinnedCount = navigationSettings.layout.bottomCount + dockedOnlineCount
            val pinned =
                pluralStringResource(
                    R.plurals.bottom_tab_pinned_count,
                    pinnedCount,
                    pinnedCount,
                )
            val more =
                pluralStringResource(
                    R.plurals.bottom_tab_more_count,
                    navigationSettings.layout.overflowDestinations.size,
                    navigationSettings.layout.overflowDestinations.size,
                )
            SettingsValueRow(
                R.string.bottom_tab_visibility,
                stringResource(R.string.bottom_tab_layout_summary, pinned, more),
                true,
                RowShape.Middle,
                onNavigationClick,
            )
            // 3) 图标文字提示
            SettingsSwitchDialogRow(
                R.string.icon_name_hint,
                iconNameHint,
                RowShape.Middle,
                { enabled -> scope.launch { uiStore.setIconNameHintEnabled(enabled) } },
                descOn = R.string.icon_name_hint_desc_on,
                descOff = R.string.icon_name_hint_desc_off,
            )
            // 4) 专辑页播放栏（R46② 由外观卡搬入）
            SettingsSwitchDialogRow(
                R.string.album_play_bar_visible,
                albumPlayBarVisible,
                RowShape.Middle,
                { visible -> scope.launch { uiStore.setAlbumPlayActionsVisible(visible) } },
                descOn = R.string.album_play_bar_visible_desc_on,
                descOff = R.string.album_play_bar_visible_desc_off,
            )
            // 5) 通知栏布局（R46② 由外观卡搬入）
            SettingsSwitchDialogRow(
                R.string.notification_custom_layout,
                notificationCustom,
                RowShape.Middle,
                { custom -> scope.launch { uiStore.setNotificationCustomLayout(custom) } },
                descOn = R.string.notification_custom_layout_desc_on,
                descOff = R.string.notification_custom_layout_desc_off,
            )
            // 6) [R53] 排序栏与播放栏对调
            SettingsSwitchDialogRow(
                R.string.sort_play_bar_swap,
                sortPlayBarSwap,
                RowShape.Middle,
                { swapped -> scope.launch { uiStore.setSortPlayBarSwap(swapped) } },
                descOn = R.string.sort_play_bar_swap_desc_on,
                descOff = R.string.sort_play_bar_swap_desc_off,
            )
            // 7) [R44] 文字滚动显示总开关
            SettingsSwitchDialogRow(
                R.string.text_marquee,
                textMarquee,
                RowShape.Bottom,
                { enabled -> scope.launch { uiStore.setTextMarquee(enabled) } },
                descOn = R.string.text_marquee_desc_on,
                descOff = R.string.text_marquee_desc_off,
            )
        }
        // [护栏 G-36·1.4.8 落地] 外观卡片上移到「界面」下、「音频输出」上；
        // 色彩主题从界面搬入本卡（Top=深色模式 / Middle=色彩主题 / Bottom=状态栏沉浸）。
        SettingsSection(R.string.settings_section_appearance) {
            val colorTheme by
                com.smartisan.music.data.settings.ColorThemeStore.theme.collectAsState()
            val statusBarImmersive by
                com.smartisan.music.data.settings.StatusBarStyleStore.immersive.collectAsState()
            SettingsValueRow(
                R.string.theme_settings,
                stringResource(themeMode.labelRes),
                true,
                RowShape.Top,
                onThemeClick,
            )
            SettingsValueRow(
                R.string.color_theme,
                stringResource(colorTheme.labelRes),
                true,
                RowShape.Middle,
                onColorThemeClick,
            )
            // [补实现·参考包0.3.0] 桌面图标切换入口
            SettingsValueRow(
                R.string.app_icon,
                stringResource(R.string.app_icon_choose),
                true,
                RowShape.Middle,
                onAppIconClick,
            )
            SettingsSwitchDialogRow(
                R.string.status_bar_immersive,
                statusBarImmersive,
                RowShape.Middle,
                { enabled ->
                    com.smartisan.music.data.settings.StatusBarStyleStore.set(context, enabled)
                },
                descOn = R.string.status_bar_immersive_desc_on,
                descOff = R.string.status_bar_immersive_desc_off,
            )
            // [1.4.14·S08] 真正隐藏状态栏：开=全屏、状态栏消失。此前只有"沉浸"改颜色，
            // 无论怎么切状态栏都显示着，用户找不到"隐藏"入口——这里补上真正的隐藏开关。
            val statusBarHidden by
                com.smartisan.music.data.settings.StatusBarStyleStore.hidden.collectAsState()
            SettingsSwitchDialogRow(
                R.string.status_bar_hidden,
                statusBarHidden,
                RowShape.Bottom,
                { enabled ->
                    com.smartisan.music.data.settings.StatusBarStyleStore.setHidden(context, enabled)
                },
                descOn = R.string.status_bar_hidden_desc_on,
                descOff = R.string.status_bar_hidden_desc_off,
            )
            // [1.4.25·R46②] 专辑页播放栏 / 通知栏布局两开关已搬入「界面」卡；
            // 外观卡只保留纯视觉项（深色模式/色彩主题/状态栏沉浸/状态栏隐藏）。
            // 末项改 Bottom 收口。
        }
        SettingsSection(R.string.settings_section_playback) {
            SettingsValueRow(
                R.string.equalizer,
                // [1.4.20·摒弃开关] 不再显示「关闭」状态，摘要直接显示当前预设
                // （原声 / 耳机名等），用户要求「没有开关状态，它用什么就是什么」。
                when {
                    playbackSettings.eqPresetKey.isNotBlank() ->
                        com.smartisan.music.data.settings.SaltEqCatalog.v4Names[playbackSettings.eqPresetKey]
                            ?: com.smartisan.music.data.settings.SaltEqCatalog.autoEqNames[playbackSettings.eqPresetKey]
                            ?: playbackSettings.eqPresetKey
                    else -> playbackSettings.audioFxPreset.labelText()
                },
                true,
                RowShape.Top,
                onAudioFxClick,
            )
            // [1.4.23·功能去重] 「音量均衡/播放增益」已并入均衡器页的单一「响度均衡(ReplayGain)」
            // 区块（标签+回退+增益三件套），此处不再重复摆放，避免两处同功能重合、双重叠加。
            // [v20·零损失] 打碟音与爆豆音会破坏逐字节直传，零损失开启时置灰并说明。
            SettingsSwitchRow(
                R.string.djing,
                playbackSettings.scratchEnabled,
                RowShape.Middle,
                onScratchEnabledChange,
                enabled = !zeroLoss,
                lockedSummary = if (zeroLoss) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            SettingsSwitchRow(
                R.string.player_axis_enabled,
                playbackSettings.hidePlayerAxisEnabled,
                RowShape.Middle,
                onHidePlayerAxisEnabledChange,
            )
            // [V166] 唱盘左上键直开「设置歌词」：图标换歌词样式、点击直开歌词管理弹层。
            SettingsSwitchRow(
                R.string.more_icon_as_lyrics_title,
                playbackSettings.moreIconAsLyricsEnabled,
                RowShape.Middle,
                { enabled ->
                    scope.launch {
                        playbackStore?.setMoreIconAsLyricsEnabled(enabled)
                    }
                },
                summary = stringResource(R.string.more_icon_as_lyrics_summary),
            )
            SettingsSwitchRow(
                R.string.popcorn_sound,
                playbackSettings.popcornSoundEnabled,
                RowShape.Middle,
                onPopcornSoundEnabledChange,
                enabled = !zeroLoss,
                lockedSummary = if (zeroLoss) stringResource(R.string.usb_zero_loss_locked) else null,
            )
            SettingsSwitchDialogRow(
                R.string.exclude_dsd,
                playbackSettings.excludeDsdEnabled,
                RowShape.Bottom,
                { enabled ->
                    scope.launch {
                        playbackStore?.setExcludeDsdEnabled(enabled)
                    }
                },
                descOn = R.string.exclude_dsd_desc_on,
                descOff = R.string.exclude_dsd_desc_off,
            )
        }
        // 1.4.11 · S12：单包三引擎切换入口（重启生效）。独立成区，不动原输出分区 shape 链。
        SettingsSection(R.string.settings_section_engine) {
            val engineMode by com.smartisan.music.data.settings.EngineModeStore.mode.collectAsState()
            SettingsValueRow(
                R.string.playback_engine,
                stringResource(engineMode.labelRes),
                true,
                RowShape.Single,
                onEngineClick,
            )
        }
        SettingsSection(R.string.settings_section_output) {
            val usbDevices by com.smartisan.music.playback.UsbAudioMonitor.devices.collectAsState(
                initial = emptyList()
            )
            androidx.compose.runtime.LaunchedEffect(Unit) {
                com.smartisan.music.playback.UsbAudioMonitor.start(context.applicationContext)
            }
            val device = usbDevices.firstOrNull()
            val usbActive = com.smartisan.music.playback.UsbDac.isActive
            // [1.4.5·清单 5·护栏 G-17] 观察「真实独占是否建立」：开关开了但 USB 权限没拿到 / 会话未建立时，
            // 不再显示「独占输出中」误导用户，明确标注「USB 权限未授予，当前非独占」。
            // 只加一个 when 分支与一个状态读取，不动主题/配色/外观/开关行为。
            val exclusiveEstablished by
                com.smartisan.music.playback.PlaybackPolicy.usbExclusiveEstablishedFlow
                    .collectAsState(initial = false)
            // 1.4.18·切引擎即时生效：这里必须用 collectAsState 订阅引擎 flow，
            // 不能用 current() 快照——快照不参与重组，切完引擎退回本页不会刷新置灰状态。
            val engineMode by com.smartisan.music.data.settings.EngineModeStore.mode.collectAsState()
            val directEngine = engineMode == com.smartisan.music.data.settings.EngineModeStore.Mode.DIRECT
            val usbSummary: String? =
                when {
                    // [1.4.24·R26] 直读引擎的原因只保留一处：放到开关左边（lockedSummary），
                    // 名称下方不再重复"系统直读版不支持"，也不再用"不可用"这种没信息量的占位。
                    directEngine -> null
                    device == null && !usbActive -> stringResource(R.string.usb_device_none)
                    // [1.4.25·R75] 有明确降级原因时优先显示 sink 写入的真实原因（已按
                    // 熔断/会话未建立/格式不支持细分），避免一律甩"DAC 不支持当前源"误导；
                    // 放在 !exclusiveEstablished 之前，保证重进设置页文案稳定、不再图1→图2跳变。
                    playbackSettings.usbExclusiveEnabled && fallbackReason != null -> fallbackReason
                    playbackSettings.usbExclusiveEnabled && !exclusiveEstablished ->
                        stringResource(R.string.usb_exclusive_permission_pending)
                    playbackSettings.usbExclusiveEnabled ->
                        stringResource(R.string.usb_exclusive_active, device?.name ?: "USB DAC")
                    else -> stringResource(R.string.usb_device_connected, device?.name ?: "USB DAC")
                }
            SettingsSwitchRow(
                R.string.usb_exclusive,
                if (directEngine) false else playbackSettings.usbExclusiveEnabled,
                RowShape.Top,
                { enabled -> scope.launch { playbackStore?.setUsbExclusiveEnabled(enabled) } },
                enabled = !directEngine,
                lockedSummary =
                    if (directEngine) {
                        stringResource(R.string.usb_exclusive_direct_unavailable)
                    } else null,
                summary = usbSummary,
            )
            // [1.4.46·智能缓冲] USB 独占环形缓冲档位：低延迟/均衡/抗抖/智能自适应。
            // DIRECT 引擎无 UAC 会话，选了不生效，summary 里直接说明；选档只写存储，下次建会话生效。
            var bufferModeState by remember {
                mutableIntStateOf(com.smartisan.music.playback.UsbBufferProfile.mode(context))
            }
            var showBufferProfile by remember { mutableStateOf(false) }
            SettingsChoiceRow(
                R.string.usb_buffer_profile,
                value =
                    stringResource(
                        when (bufferModeState) {
                            com.smartisan.music.playback.UsbBufferProfile.MODE_LOW_LATENCY ->
                                R.string.usb_buffer_profile_low
                            com.smartisan.music.playback.UsbBufferProfile.MODE_STABILITY ->
                                R.string.usb_buffer_profile_stability
                            com.smartisan.music.playback.UsbBufferProfile.MODE_SMART ->
                                R.string.usb_buffer_profile_smart
                            else -> R.string.usb_buffer_profile_balanced
                        }
                    ),
                summary = if (directEngine) stringResource(R.string.usb_exclusive_direct_unavailable) else null,
                shape = RowShape.Middle,
                onClick = { showBufferProfile = true },
            )
            if (showBufferProfile) {
                UsbBufferProfileDialog(
                    current = bufferModeState,
                    onSelect = {
                        com.smartisan.music.playback.UsbBufferProfile.setMode(context, it)
                        bufferModeState = it
                        showBufferProfile = false
                    },
                    onDismiss = { showBufferProfile = false },
                )
            }
            // [v20·零损失] bit-perfect 开关：依赖 USB 独占（DIRECT 引擎或独占关时置灰说明）。
            // 禁用态用短标签（长说明放行下，避免被 maxLines=1 截成半句）。
            SettingsSwitchDialogRow(
                R.string.usb_zero_loss,
                zeroLoss,
                RowShape.Middle,
                { enabled ->
                    // [1.4.32·A3] 开启被安全闸门拒绝时给出可见提示，不让用户以为"开关坏了"。
                    val applied = com.smartisan.music.data.settings.UsbZeroLossStore.set(context, enabled)
                    if (!applied) {
                        android.widget.Toast.makeText(
                            context,
                            com.smartisan.music.R.string.usb_zero_loss_rejected_hw,
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                },
                descOn = R.string.usb_zero_loss_desc_on,
                descOff = R.string.usb_zero_loss_desc_off,
                enabled = !directEngine && playbackSettings.usbExclusiveEnabled,
                lockedSummary =
                    when {
                        directEngine -> stringResource(R.string.usb_zero_loss_need_engine)
                        !playbackSettings.usbExclusiveEnabled ->
                            stringResource(R.string.usb_zero_loss_need_usb)
                        else -> null
                    },
            )
            // [v20] 说明与降级提示都不插在行与行之间：设置卡片是 Top/Middle/Bottom 拼成的一整块，
            // 中间插文字会把卡片切断（露出页面底色、方块边角）。说明由开关弹窗承担，
            // 降级短句放进 USB 独占行的 summary（见上）。
            //
            // [v22·音量] 1.2.6 把音量模式整套摘掉了（只留线性 PCM 衰减），这里按 Salt Player
            // 的口径恢复：自动 / 数字音量（-60~0 dB 映射）/ DAC 硬件音量（UAC SET_CUR）。
            val volumeMode by com.smartisan.music.playback.UsbVolumeModeStore.mode.collectAsState()
            // [1.4.30·R170] 改读三态：只读到描述符（DETECTED）时不能说成"硬件可用"，
            // 否则用户看到"可用"却调不动（R156 的假阳性），或者反过来以为坏了。
            val hwVolVerification by com.smartisan.music.playback.UsbVolume
                .hardwareVerificationFlow.collectAsState()
            val hwVolSupported =
                hwVolVerification !=
                    com.smartisan.music.playback.UsbVolume.HardwareVerification.UNAVAILABLE
            val hwVolTextRes =
                when (hwVolVerification) {
                    com.smartisan.music.playback.UsbVolume.HardwareVerification.VERIFIED ->
                        R.string.usb_volume_hw_supported
                    com.smartisan.music.playback.UsbVolume.HardwareVerification.DETECTED ->
                        R.string.usb_volume_hw_detected
                    else -> R.string.usb_volume_hw_unsupported
                }
            val currentDb by com.smartisan.music.playback.UsbVolume.currentDbFlow.collectAsState()
            var showVolumeMode by remember { mutableStateOf(false) }
            SettingsChoiceRow(
                R.string.usb_volume_mode,
                value =
                    stringResource(
                        when (volumeMode) {
                            com.smartisan.music.playback.UsbVolumeMode.AUTO ->
                                R.string.usb_volume_mode_auto
                            com.smartisan.music.playback.UsbVolumeMode.DIGITAL ->
                                R.string.usb_volume_mode_digital
                            com.smartisan.music.playback.UsbVolumeMode.HARDWARE ->
                                R.string.usb_volume_mode_dac
                        }
                    ),
                summary =
                    stringResource(
                        R.string.usb_volume_current,
                        "%.1f dB".format(java.util.Locale.US, currentDb),
                        stringResource(hwVolTextRes),
                    ),
                shape = RowShape.Middle,
                onClick = { showVolumeMode = true },
            )
            if (showVolumeMode) {
                UsbVolumeModeDialog(
                    current = volumeMode,
                    hwVerification = hwVolVerification,
                    zeroLoss = zeroLoss,
                    onSelect = {
                        com.smartisan.music.playback.UsbVolumeModeStore.set(context, it)
                        showVolumeMode = false
                    },
                    onDismiss = { showVolumeMode = false },
                )
            }
            // [1.4.33·验收第1点] 硬件音量音频域闭环验证入口：DETECTED（假阳性嫌疑）与
            // UNAVAILABLE（探测不到控件，但 DAC 可能真的支持、只是 App 探测路径不通，
            // 例如海贝能调的 TEARS DSP）都显示。通过 -20dB 试音 + 用户确认"音量真的能变"，
            // 让这类"App 探测不到但其实是好 DAC"能走 L3 自救、进而放行零损失。
            // playTestTone 只依赖活跃 UAC sink，不依赖 hardwareVerification，UNAVAILABLE 同样可试音。
            val l3State by com.smartisan.music.playback.UsbVolumeProbe.state.collectAsState()
            val l3EntryVisible = hwVolVerification == com.smartisan.music.playback.UsbVolume.HardwareVerification.DETECTED ||
                hwVolVerification == com.smartisan.music.playback.UsbVolume.HardwareVerification.UNAVAILABLE
            if (l3EntryVisible) {
                var showHwVerify by remember { mutableStateOf(false) }
                SettingsChoiceRow(
                    R.string.usb_hw_verify_title,
                    value =
                        stringResource(R.string.usb_hw_verify_entry) +
                            when (l3State) {
                                com.smartisan.music.playback.UsbVolumeProbe.L3State.VERIFIED -> "  ✅"
                                com.smartisan.music.playback.UsbVolumeProbe.L3State.FAILED -> "  ⚠"
                                else -> ""
                            },
                    summary = null,
                    shape = RowShape.Middle,
                    onClick = { showHwVerify = true },
                )
                if (showHwVerify) {
                    // [1.4.41] 不传 state 快照：弹窗内部直接 collectAsState，杜绝 Dialog 独立
                    // Composition 下外部传参不随 StateFlow 更新、播完按钮不出现的重组断裂。
                    UsbVolumeVerifyDialog(
                        // [1.4.35·验证音播不出声修复] 假独占期没有活跃 UAC sink 时 playTestTone
                        // 返回 false、测试音播不出。给出明确指引。
                        // [1.4.39·②] 修并发：播放态点验证会让歌曲+测试音同时写 sink 出噪音，
                        // 改为要求先暂停歌曲再验证（暂停态 G-51 挡住歌曲 PCM，测试音独占输出）。
                        onPlay = {
                            val started = com.smartisan.music.playback.UsbVolumeProbe.playTestTone(scope)
                            if (!started) {
                                android.widget.Toast.makeText(
                                    context,
                                    "请先播放一首歌建立 USB 独占输出，然后暂停歌曲，再回来做硬件音量验证",
                                    android.widget.Toast.LENGTH_LONG,
                                ).show()
                            }
                        },
                        onPass = {
                            // [1.4.39·④] 记下"是哪台 DAC 验证通过的"，同设备切歌重建会话时保留结论。
                            // [1.4.41] 改用 stableId(VID:PID:序列号)，与 onSessionReady 同口径；
                            // 旧 deviceName(/dev/bus/usb/...)重枚举会变，导致同设备被误判换机清 VERIFIED。
                            val devName = com.smartisan.music.playback.UsbDacSinkRef.current?.stableId
                            com.smartisan.music.playback.UsbVolumeProbe.confirmL3(true, devName)
                            showHwVerify = false
                        },
                        onFail = {
                            com.smartisan.music.playback.UsbVolumeProbe.confirmL3(false)
                            showHwVerify = false
                        },
                        onDismiss = { showHwVerify = false },
                    )
                }
            }
            // [v22·TPDF] 数字衰减会等效降位深，量化前加 ±1 LSB 三角分布噪声。
            val dither by com.smartisan.music.playback.UsbVolumeModeStore.dither.collectAsState()
            SettingsSwitchDialogRow(
                R.string.usb_tpdf_dither,
                dither,
                RowShape.Middle,
                { enabled ->
                    com.smartisan.music.playback.UsbVolumeModeStore.setDither(context, enabled)
                },
                descOn = R.string.usb_tpdf_dither_desc_on,
                descOff = R.string.usb_tpdf_dither_desc_off,
                summary = stringResource(R.string.usb_tpdf_dither_summary),
                enabled = !directEngine && !zeroLoss,
                lockedSummary =
                    when {
                        directEngine -> stringResource(R.string.usb_exclusive_direct_locked)
                        zeroLoss -> stringResource(R.string.usb_zero_loss_locked)
                        else -> null
                    },
            )
            // 插入音频设备自动续播：接入有线耳机 / USB 声卡时自动恢复播放
            // （描述较长，行内小字会被裁剪 → 切换时弹窗说明，1.2.3）
            SettingsSwitchDialogRow(
                R.string.plug_auto_resume,
                playbackSettings.plugAutoResumeEnabled,
                RowShape.Middle,
                { enabled -> scope.launch { playbackStore?.setPlugAutoResumeEnabled(enabled) } },
                descOn = R.string.plug_auto_resume_desc_on,
                descOff = R.string.plug_auto_resume_desc_off,
            )
            // [1.4.6·X01/X02/X03] 独占性能优先：默认开，用户可关（略省电）。
            // [护栏 G-34·1.4.7 落地] 就地取材：删除 1.4.6 那行 value 会被 maxLines=1/Clip 截断的
            // 「允许后台活动」长说明行；电池优化白名单引导文字并入本开关的现成 SettingsDescDialog，
            // 不截断、不新增任何行样式。独占性能优先由 Middle 收口为 Bottom。
            var perfPriority by remember(context) {
                mutableStateOf(
                    com.smartisan.music.playback.UsbExclusivePerformance.isEnabled(context)
                )
            }
            SettingsSwitchDialogRow(
                R.string.usb_exclusive_perf_priority,
                perfPriority,
                RowShape.Middle,
                { enabled ->
                    perfPriority = enabled
                    com.smartisan.music.playback.UsbExclusivePerformance.setEnabled(context, enabled)
                },
                descOn = R.string.usb_exclusive_perf_priority_desc_on,
                descOff = R.string.usb_exclusive_perf_priority_desc_off,
                // [1.4.9·G-50] A 版（系统直读）不建 UAC 会话，此开关空转，置灰并说明。
                enabled = !directEngine,
                lockedSummary =
                    if (directEngine) stringResource(R.string.usb_exclusive_perf_priority_locked) else null,
            )
            // [1.4.19·S03] 新开源 USB 独占地基开关（默认关）。开启后独占走 libusb 用户态引擎，
            // 失败会自动回退旧引擎；需实机验证。DIRECT 引擎下无独占，置灰。
            // [v15] 开启前弹风险提示（闪退/杂音），用户确认后才真正开启。
            val useNewUsb by com.smartisan.music.data.settings.UsbEngineStore.useNew.collectAsState()
            var showNewEngineRisk by remember { mutableStateOf(false) }
            // [#93] 改用不带内部说明弹窗的 SettingsSwitchRow：原 SettingsSwitchDialogRow 会在
            // onChange 里无条件再弹一个说明弹窗，与下面的风险弹窗叠加（关掉上层露出下层图1）。
            // 说明文案已并入风险弹窗正文，一次拨动只弹一个窗。
            SettingsSwitchRow(
                R.string.usb_new_engine,
                useNewUsb,
                RowShape.Bottom,
                { enabled ->
                    if (enabled && !useNewUsb) {
                        showNewEngineRisk = true
                    } else {
                        com.smartisan.music.data.settings.UsbEngineStore.set(context, enabled)
                    }
                },
                enabled = !directEngine,
                lockedSummary =
                    if (directEngine) stringResource(R.string.usb_exclusive_direct_locked) else null,
            )
            // [1.4.35·独占提示拍板] 用户拍板不改"必须播一首歌才建立独占"的逻辑，
            // 只在音频输出卡片下方加一行小字说明，消除"开了独占却显示未建立"的困惑。
            // [1.4.36·第17点] 保持"音频输出卡片下方"位置（符合验收标准原文），
            // 与上一条 directEngine 说明同款写法，真机确认可见。
            BasicText(
                stringResource(R.string.usb_exclusive_establish_hint),
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 2.dp),
                style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
            )
            if (showNewEngineRisk) {
                NewEngineRiskDialog(
                    onConfirm = {
                        showNewEngineRisk = false
                        com.smartisan.music.data.settings.UsbEngineStore.set(context, true)
                    },
                    onCancel = { showNewEngineRisk = false },
                )
            }
            if (directEngine) {
                // 开关行的行内小字单行会裁剪，单独给一块多行说明，别让用户对着灰开关猜原因。
                BasicText(
                    stringResource(R.string.usb_exclusive_direct_note),
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 2.dp),
                    style = settingsTextStyle(summary = true).copy(lineHeight = 19.sp),
                )
            }
        }
        // [1.4.19·S07] 智能过渡（自动混音）：独立 section，默认关、开了才生效。
        SettingsSection(R.string.smart_crossfade) {
            val cfEnabled by com.smartisan.music.data.settings.SmartCrossfadeStore.enabled.collectAsState()
            val cfDuration by com.smartisan.music.data.settings.SmartCrossfadeStore.durationSec.collectAsState()
            // [1.4.23] 过渡时长：点击弹出选项列表 + 自定义输入，不再一个个点循环切换。
            var cfDurationPickerOpen by remember { mutableStateOf(false) }
            var cfCustomInput by remember { mutableStateOf("") }
            SettingsSwitchDialogRow(
                R.string.smart_crossfade,
                cfEnabled,
                RowShape.Top,
                { enabled ->
                    com.smartisan.music.data.settings.SmartCrossfadeStore.setEnabled(context, enabled)
                },
                descOn = R.string.smart_crossfade_desc_on,
                descOff = R.string.smart_crossfade_desc_off,
            )
            SettingsValueRow(
                R.string.smart_crossfade_duration,
                stringResource(R.string.smart_crossfade_duration_value, cfDuration),
                true,
                RowShape.Bottom,
                {
                    cfCustomInput = cfDuration.toString()
                    cfDurationPickerOpen = true
                },
            )
            if (cfDurationPickerOpen) {
                val focus = remember { FocusRequester() }
                SmartisanModal(
                    { cfDurationPickerOpen = false },
                    Modifier.widthIn(max = dimensionResource(R.dimen.revone_global_dialog_content_width))
                        .fillMaxWidth(),
                ) {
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
                                stringResource(R.string.smart_crossfade_duration),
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
                            // 预设选项列表 3 / 6 / 10 秒，点选即生效并关闭弹窗。
                            com.smartisan.music.data.settings.SmartCrossfadeStore.supportedDurationSecs
                                .forEach { sec ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .height(44.dp)
                                            .clickable {
                                                com.smartisan.music.data.settings.SmartCrossfadeStore
                                                    .setDurationSec(context, sec)
                                                cfDurationPickerOpen = false
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        BasicText(
                                            stringResource(R.string.smart_crossfade_duration_value, sec),
                                            style = settingsTextStyle().copy(
                                                color = colorResource(
                                                    if (sec == cfDuration) R.color.blue_btn_text_color_selector
                                                    else R.color.title_color
                                                )
                                            ),
                                        )
                                    }
                                }
                            // 自定义秒数输入（1~60 秒）。
                            Row(
                                Modifier.fillMaxWidth().height(44.dp)
                                    .smartisanPainterBackground(rememberSmartisanDrawablePainter(R.drawable.edit_text_bg)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val cfField = rememberCursorEndField(cfCustomInput) { cfCustomInput = it }
                                BasicTextField(
                                    cfField.first,
                                    cfField.second,
                                    Modifier.weight(1f)
                                        .padding(horizontal = 12.dp)
                                        .focusRequester(focus),
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = colorResource(R.color.editor_text_color),
                                        fontSize = 15.sp,
                                    ),
                                    cursorBrush = SolidColor(colorResource(R.color.editor_text_color)),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = {
                                        val v = cfCustomInput.toIntOrNull()
                                        if (v != null) {
                                            com.smartisan.music.data.settings.SmartCrossfadeStore
                                                .setCustomDurationSec(context, v)
                                        }
                                        cfDurationPickerOpen = false
                                    }),
                                    decorationBox = { field ->
                                        Box(contentAlignment = Alignment.CenterStart) {
                                            if (cfCustomInput.isEmpty())
                                                BasicText(
                                                    "自定义秒数 1 ~ 60",
                                                    style = settingsTextStyle(summary = true),
                                                )
                                            field()
                                        }
                                    },
                                )
                            }
                            BasicText(
                                "选择预设，或直接输入 1 ~ 60 秒后按确定",
                                Modifier.padding(top = 8.dp),
                                style = settingsTextStyle(summary = true).copy(fontSize = 12.sp),
                            )
                        }
                        // [R135·2026-11-26] 完成栏移出 message 白底 Column，改用 SmartisanDialogButton
                        // 落在外层 10dp 全圆角淡色卡上：淡色与底部圆角连续，不再是"纯白直角孤条"。
                        // 旧写法把裸 Box 写在 revone_global_dialog_message_background 的白色直角
                        // Column 里，白底盖住外层淡色层、直角切掉底部圆角——图1 与图2 的差别就这一处。
                        SmartisanDialogButton(
                            stringResource(R.string.done),
                            {
                                val v = cfCustomInput.toIntOrNull()
                                if (v != null) {
                                    com.smartisan.music.data.settings.SmartCrossfadeStore
                                        .setCustomDurationSec(context, v)
                                }
                                cfDurationPickerOpen = false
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
        SettingsSection(R.string.settings_section_file_scan) {
            val fileScanStore = remember(context) {
                com.smartisan.music.data.settings.FileScanSettingsStore(context)
            }
            val fileScanSettings by
                fileScanStore.settings.collectAsState(
                    initial = com.smartisan.music.data.settings.FileScanSettings()
                )
            SettingsSwitchRow(
                R.string.settings_filter_non_song,
                fileScanSettings.filterNonSong,
                RowShape.Top,
                onChange = { enabled ->
                    scope.launch { fileScanStore.setFilterNonSong(enabled) }
                },
            )
            SettingsSwitchRow(
                R.string.settings_skip_small_files,
                fileScanSettings.skipSmallFiles,
                RowShape.Middle,
                onChange = { enabled ->
                    scope.launch { fileScanStore.setSkipSmallFiles(enabled) }
                },
            )
            SettingsSwitchRow(
                R.string.settings_skip_short_songs,
                fileScanSettings.skipShortSongs,
                RowShape.Middle,
                onChange = { enabled ->
                    scope.launch { fileScanStore.setSkipShortSongs(enabled) }
                },
            )
            // [护栏 G-34·1.4.7 落地] 艺人拆分规则并入同一张卡片做第 4 行（Top/Middle/Middle/Bottom），
            // 取消单独的 Single 矩形框与卡片外孤行说明；用途说明并进点开的现成 ArtistSeparatorsDialog。
            SettingsValueRow(
                R.string.artist_separators,
                artistSettings.separators.sorted().joinToString(" ").ifEmpty {
                    stringResource(R.string.not_set)
                },
                true,
                RowShape.Bottom,
                onArtistSeparatorsClick,
            )
        }
        SettingsSection(R.string.settings_section_memory) {
            SettingsValueRow(
                R.string.memory,
                stringResource(R.string.memory_summary),
                true,
                RowShape.Top,
                onMemoryClick,
            )
            // 1.4.11 · S16 记忆式首页开关（默认开）。与「理解记忆」统计分开，只管本地列表位置。
            val rememberScroll by
                com.smartisan.music.data.settings.SongListMemoryStore.enabled.collectAsState()
            SettingsSwitchDialogRow(
                R.string.remember_song_scroll,
                rememberScroll,
                RowShape.Bottom,
                { enabled ->
                    com.smartisan.music.data.settings.SongListMemoryStore.set(context, enabled)
                },
                descOn = R.string.remember_song_scroll_desc_on,
                descOff = R.string.remember_song_scroll_desc_off,
            )
        }
        // [1.4.47·账号集中管理] 在线音乐账号（登录/退出）从平台页移入设置页统一区。
        SettingsSection(R.string.online_music) {
            com.smartisan.music.online.ui.OnlineAccountsSection()
            // [V173] 下载品质：全局默认 + 每平台覆盖
            com.smartisan.music.online.ui.DownloadQualitySection()
        }
        // [1.4.47·插件管理] 已装插件的启用/停用/卸载：默认开可关，用户只用原生源时可全关。
        SettingsSection(R.string.online_plugin_manage) {
            com.smartisan.music.online.ui.OnlinePluginManageSection()
        }
        // [V163·卡片重排] 诊断与日志从原位置移到「插件管理」与「关于」之间；
        // 转码缓存项已迁入「关于」卡片；本卡新增「日志缓存」行（见下）。
        SettingsSection(R.string.settings_section_diagnostics) {
            // [V170] 日志记录开关（默认开）：关闭后 AppLog.write 直接返回，不写文件也不再打 logcat。
            var logEnabled by remember { mutableStateOf(true) }
            LaunchedEffect(active) {
                if (active) {
                    logEnabled = runCatching {
                        com.smartisan.music.data.settings.UiPrefsStore.logEnabled(context).first()
                    }.getOrDefault(true)
                }
            }
            SettingsSwitchRow(
                R.string.log_record_enabled,
                logEnabled,
                RowShape.Top,
                onChange = { on ->
                    logEnabled = on
                    scope.launch {
                        com.smartisan.music.data.settings.UiPrefsStore.setLogEnabled(context, on)
                        com.smartisan.music.diagnostics.AppLog.enabled = on
                    }
                },
                summary = stringResource(R.string.log_record_summary),
            )
            SettingsValueRow(
                R.string.export_logs,
                stringResource(R.string.export_logs_summary),
                true,
                RowShape.Middle,
                {
                    // [1.4.25·R71] 导出日志改为后台执行（原来在主线程 waitFor 导致 ANR），
                    // 加 try/catch 兜底——正在导出时会直接返回 true 被忽略，不弹失败提示。
                    scope.launch {
                        val ok = runCatching {
                            com.smartisan.music.diagnostics.LogExporter.exportAndShare(context)
                        }.getOrDefault(false)
                        if (!ok) {
                            android.widget.Toast.makeText(
                                context,
                                R.string.export_logs_failed,
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
            )
            // [V163] 日志缓存：右侧蓝字显示当前日志占用，点击弹二次确认后清空。
            var logCacheSize by remember { mutableStateOf(0L) }
            var logCacheRefresh by remember { mutableStateOf(0) }
            var showLogCacheClear by remember { mutableStateOf(false) }
            LaunchedEffect(logCacheRefresh, active) {
                if (active) {
                    logCacheSize = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.smartisan.music.diagnostics.AppLog.logsSizeBytes()
                    }
                }
            }
            SettingsValueRow(
                R.string.log_cache,
                android.text.format.Formatter.formatShortFileSize(context, logCacheSize),
                true,
                RowShape.Bottom,
                { showLogCacheClear = true },
            )
            if (showLogCacheClear) {
                SmartisanDeleteConfirmation(
                    stringResource(R.string.log_cache_clear_confirm),
                    { showLogCacheClear = false },
                    {
                        showLogCacheClear = false
                        scope.launch {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.smartisan.music.diagnostics.AppLog.clearLogs()
                            }
                            logCacheRefresh++
                            android.widget.Toast.makeText(
                                context,
                                R.string.log_cache_cleared,
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                )
            }
        }
        // [1.4.46·关于移入设置] 原"更多→关于"二级页改为设置主页内的卡片标题，
        // 卡内以选项形式直接放当前版本/检查更新/GitHub，点击即检查或跳仓库。
        SettingsSection(R.string.update_about_group) {
            com.smartisan.music.updater.AboutSectionRows(onSponsorClick = onSponsorClick)
        }
        SettingsGap()
    }
}

@Composable
internal fun NavigationSettingsPage(
    active: Boolean,
    navigationSettings: NavigationSettings,
    onClose: () -> Unit,
    onTabPinnedChange: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // [1.4.47·在线平台固定项] 直接读全局源注册表 + 固定项存储，开关即写回，
    // 不在导航编辑器里做 chips——用户要的是跟本地项同款「导航栏固定项」卡片开关。
    val dockContext = androidx.compose.ui.platform.LocalContext.current
    val dockScope = rememberCoroutineScope()
    val dockStore = remember(dockContext) { com.smartisan.music.online.OnlineDockStore(dockContext) }
    val dockedIds by dockStore.dockedSourceIds.collectAsState(initial = com.smartisan.music.online.OnlineDockStore.DefaultDocked.toList())
    val onlineSources by com.smartisan.music.online.SourceRegistry.sources.collectAsState(initial = emptyList())

    SettingsScaffold(active, stringResource(R.string.bottom_tab_visibility), onClose, modifier) {
        // 1.3.7：二级页左上小标题已去掉（与顶部大标题重复），只保留内容行。
        SettingsGap()
        Column(Modifier.fillMaxWidth()) {
            MusicDestination.movableEntries.forEachIndexed { index, destination ->
                val layout = navigationSettings.layout
                val pinned = layout.isPinned(destination)
                val enabled =
                    if (pinned) layout.bottomCount > MinBottomDestinationCount
                    else layout.bottomCount < MaxBottomDestinationCount
                SettingsSwitchRow(
                    destination.labelRes,
                    pinned,
                    if (index == 0) RowShape.Top else RowShape.Middle,
                    { onTabPinnedChange(destination.route, it) },
                    enabled = enabled,
                )
            }
            SettingsSwitchRow(
                MusicDestination.More.labelRes,
                true,
                RowShape.Bottom,
                {},
                enabled = false,
                lockedSummary = stringResource(R.string.bottom_tab_more_locked),
            )
        }
        // [1.4.47] 在线音乐平台固定项：与本地项同款卡片开关，名称=平台名。
        if (onlineSources.isNotEmpty()) {
            SettingsGap()
            Column(Modifier.fillMaxWidth()) {
                onlineSources.forEachIndexed { index, source ->
                    val checked = source.sourceId in dockedIds
                    SettingsSwitchRow(
                        R.string.online_music,
                        checked,
                        if (index == 0) RowShape.Top else if (index == onlineSources.lastIndex) RowShape.Bottom else RowShape.Middle,
                        { on ->
                            dockScope.launch {
                                val next = dockedIds.toMutableSet()
                                if (on) next.add(source.sourceId) else next.remove(source.sourceId)
                                dockStore.setDocked(next)
                            }
                        },
                        titleText = com.smartisan.music.online.platformShortLabel(source.sourceId, source.displayName),
                    )
                }
            }
        }
        SettingsGap()
    }
}

