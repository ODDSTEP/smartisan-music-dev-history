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
@Composable
internal fun SettingsRow(
    title: Int,
    summary: String?,
    shape: RowShape,
    enabled: Boolean,
    source: MutableInteractionSource,
    modifier: Modifier,
    titleAlpha: Float = if (enabled) 1f else 0.62f,
    titleAccessoryGap: Dp? = null,
    /** [1.4.16·E2] 动态标题（Salt EQ 预设名），非空时优先于 stringResource(title)。 */
    titleText: String? = null,
    accessory: @Composable RowScope.() -> Unit,
) {
    val pressed by source.collectSmartisanPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val localeDirection = LocalLayoutDirection.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth()
                .height(dimensionResource(R.dimen.list_item_min_height))
                .smartisanShadowBackground(
                    shape.background,
                    shape.shadow,
                    enabled,
                    pressed,
                    focused = focused,
                )
                .then(modifier)
                .padding(
                    start = dimensionResource(R.dimen.settings_row_content_margin_start),
                    end = dimensionResource(R.dimen.settings_row_accessory_margin_end),
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f)
                    .padding(
                        end =
                            titleAccessoryGap
                                ?: dimensionResource(R.dimen.settings_row_title_accessory_gap)
                    )
                    .alpha(titleAlpha)
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides localeDirection) {
                    BasicText(
                        titleText ?: stringResource(title),
                        // [V167] 标题也走全局文字滚动开关：以前只有 summary 挂了 smartisanMarquee，
                        // 每加一个新设置项（如「唱盘键直开设置歌词」）用户都要提醒一次"让文字滚动生效"。
                        // 标题统一挂上后，全 App 所有设置项标题/副标题自动受同一个开关控制，无需逐个提醒。
                        Modifier.fillMaxWidth().smartisanMarquee(),
                        style =
                            settingsTextStyle()
                                .copy(
                                    color =
                                        smartisanStateColor(
                                            R.color.setting_item_text_colorlist,
                                            enabled,
                                            pressed,
                                            focused = focused,
                                        )
                                ),
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (summary != null)
                        BasicText(
                            summary,
                            // [1.4.24·R34] 改用全 App 统一的跑马灯参数（见 Marquee.kt），
                            // 与播放栏标题/副标题保持完全一致的速度与停顿。
                            Modifier.fillMaxWidth().smartisanMarquee(),
                            style =
                                settingsTextStyle(summary = true)
                                    .copy(
                                        color =
                                            smartisanStateColor(
                                                R.color.setting_item_summary_text_colorlist,
                                                enabled,
                                                pressed,
                                                focused = focused,
                                            )
                                    ),
                            maxLines = 1,
                            softWrap = false,
                        )
                }
            }
            accessory()
        }
    }
}

@Composable
internal fun settingsTextStyle(summary: Boolean = false) =
    TextStyle(
        fontSize =
            smartisanTextSize(
                if (summary) R.dimen.settings_item_tips_text_size else R.dimen.primary_text_size
            ),
        color =
            colorResource(
                if (summary) R.color.setting_item_summary_text_color
                else R.color.setting_item_text_color
            ),
        platformStyle = PlatformTextStyle(includeFontPadding = true),
    )

internal enum class RowShape(val background: Int, val shadow: Int) {
    Single(R.drawable.group_list_item_bg_single, R.drawable.list_content_item_single_shadow),
    Top(R.drawable.group_list_item_bg_top, R.drawable.list_content_item_top_shadow),
    Middle(R.drawable.group_list_item_bg_mid, R.drawable.list_content_item_middle_shadow),
    Bottom(R.drawable.group_list_item_bg_bottom, R.drawable.list_content_item_bottom_shadow);

    companion object {
        fun at(index: Int, count: Int) =
            when {
                count == 1 -> Single
                index == 0 -> Top
                index == count - 1 -> Bottom
                else -> Middle
            }
    }
}

@Composable
internal fun AudioFxPreset.labelText(): String =
    when (this) {
        AudioFxPreset.Original -> stringResource(R.string.audio_fx_original)
        AudioFxPreset.Bass -> stringResource(R.string.audio_fx_bass)
        AudioFxPreset.Clear -> stringResource(R.string.audio_fx_clear)
        AudioFxPreset.Vocal -> stringResource(R.string.audio_fx_vocal)
        AudioFxPreset.Rock -> stringResource(R.string.audio_fx_rock)
        AudioFxPreset.Custom -> stringResource(R.string.audio_fx_custom)
        else -> saltKey?.let { com.smartisan.music.data.settings.SaltEqPresets.chineseNames[it] }
            ?: preferenceValue
    }

@Composable
internal fun AudioFxPreset.summaryText(): String =
    when (this) {
        AudioFxPreset.Original -> stringResource(R.string.audio_fx_original_summary)
        AudioFxPreset.Bass -> stringResource(R.string.audio_fx_bass_summary)
        AudioFxPreset.Clear -> stringResource(R.string.audio_fx_clear_summary)
        AudioFxPreset.Vocal -> stringResource(R.string.audio_fx_vocal_summary)
        AudioFxPreset.Rock -> stringResource(R.string.audio_fx_rock_summary)
        AudioFxPreset.Custom -> stringResource(R.string.audio_fx_custom_summary)
        else -> stringResource(R.string.audio_fx_salt_summary)
    }

