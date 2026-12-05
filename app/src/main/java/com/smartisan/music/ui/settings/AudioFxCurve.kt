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
internal fun AudioFxCurve(
    preset: AudioFxPreset,
    enabled: Boolean,
    customGains: List<Float>,
    onChange: (List<Float>) -> Unit,
    modifier: Modifier,
    eqPresetKey: String = "",
) {
    // [1.4.6·10段EQ] 10 个控制点，横轴显示标准 10 段频率数字。
    val labels = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    val bandLast = AudioFxBandCount - 1  // 9
    // [1.4.22·修频响预览] V4/AutoEQ 耳机预设用的是任意频率的 biquad bands，
    // 与内置 10 段频点不重合。按对数频率把每个频点附近 band 的增益做加权平均，
    // 映射到 10 个标准频点上，让选中耳机预设时曲线真实反映其形状（不再纹丝不动）。
    fun bandsToCurve(key: String): List<Float>? {
        if (key.isBlank()) return null
        // [1.4.23·修假空壳] 与 eqSummary 一致：直接按 key 查三个数据源。
        // 旧的前缀判断让 V4 预设（key 无 v4_ 前缀）查不到→曲线全平→"预设没用"错觉。
        val bands = (com.smartisan.music.data.settings.SaltEqPresets.bands[key]
            ?: com.smartisan.music.data.settings.SaltEqCatalog.v4Bands[key]
            ?: com.smartisan.music.data.settings.SaltEqCatalog.autoEqBands[key]) ?: return null
        if (bands.isEmpty()) return null
        return AudioFxControlFrequenciesHz.mapIndexed { idx, fHz ->
            val logF = kotlin.math.ln(fHz.toDouble())
            var wsum = 0.0
            var gsum = 0.0
            bands.forEach { b ->
                // 对数域距离，sigma 取 0.6 个倍频程（ln2*0.6≈0.416）。
                val d = (kotlin.math.ln(b.frequencyHz.toDouble().coerceAtLeast(1.0)) - logF) / 0.416
                val w = kotlin.math.exp(-d * d)
                wsum += w
                gsum += w * b.gainDb
            }
            val g = if (wsum > 0.0) (gsum / wsum).toFloat() else 0f
            g.coerceIn(AudioFxMinGainDb, AudioFxMaxGainDb)
        }
    }
    val measurer = rememberTextMeasurer()
    val labelStyle =
        TextStyle(
            color = colorResource(R.color.setting_item_summary_text_color),
            fontSize = 9.5.sp,
        )
    val labelLayouts = labels.map { measurer.measure(it, labelStyle) }
    // 纵轴 dB 刻度文字（+12 / +6 / 0 / -6 / -12），画在每条水平网格线左端。
    val dbLabels = listOf("+12", "+6", "0", "-6", "-12")
    val dbLabelLayouts = dbLabels.map { measurer.measure(it, labelStyle) }
    val gridColor = colorResource(R.color.input_border)
    val handleBorder = colorResource(R.color.surface_card)
    val curveColor = if (enabled) themedAccent(Color(0xffdb3b3b)) else Color(0xffa6a6a6)
    var values by
        remember(preset, customGains, eqPresetKey) {
            mutableStateOf(
                bandsToCurve(eqPresetKey)
                    // [1.4.23·修假空壳] 内置 Salt 预设的 eqPresetKey 为空，旧代码直接回退到
                    // equalizerGainDbPoints()——它对 Salt 预设返回全 0，于是 29 个 Salt 预设
                    // 曲线纹丝不动。这里优先按 preset.saltKey 查真实参数化 band。
                    ?: preset.saltKey?.let { bandsToCurve(it) }
                    ?: if (preset == AudioFxPreset.Custom) normalizeAudioFxGainDbPoints(customGains)
                    else preset.equalizerGainDbPoints().toList()
            )
        }
    val currentValues by rememberUpdatedState(values)
    val callback by rememberUpdatedState(onChange)
    val editable = enabled && preset == AudioFxPreset.Custom
    val maxLabelWidth = labelLayouts.maxOf { it.size.width }.toFloat()
    // 纵轴刻度让出的左边距（原来只按频率标签半宽算，现在把 dB 文字宽度也算进来）。
    val maxDbLabelWidth = dbLabelLayouts.maxOf { it.size.width }.toFloat()
    val density = LocalDensity.current
    val yAxisInset = with(density) { maxDbLabelWidth + 4.dp.toPx() }
    // [1.4.6] 正在编辑的频段索引：非 null 时弹出「输入该点 dB」弹窗。
    var editingBand by remember { mutableStateOf<Int?>(null) }
    var inputDb by rememberSaveable { mutableStateOf("") }

    fun applyGain(index: Int, gain: Float) {
        val snapped = (gain.coerceIn(AudioFxMinGainDb, AudioFxMaxGainDb) * 2)
            .roundToInt() / 2f
        values = currentValues.toMutableList().also { it[index] = snapped }
        callback(values)
    }

    Box(modifier) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(editable, maxLabelWidth, yAxisInset) {
                if (!editable) return@pointerInput
                val insetLeft = yAxisInset
                val insetRight = maxOf(maxLabelWidth / 2f, 5.6.dp.toPx()) + 2.dp.toPx()
                val top = 4.dp.toPx()
                val bottom = size.height - 24.dp.toPx()
                val graphHeight = bottom - top
                val left = insetLeft
                val right = size.width - insetRight
                if (graphHeight <= 0 || right <= left) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = 22.dp.toPx()
                    if (
                        down.position.x !in (left - slop)..(right + slop) ||
                            down.position.y !in (top - slop)..(bottom + slop)
                    )
                        return@awaitEachGesture
                    down.consume()
                    val band =
                        (((down.position.x - left) / (right - left)) * bandLast)
                            .roundToInt()
                            .coerceIn(0, bandLast)
                    fun update(y: Float) {
                        val raw = ((top + bottom) / 2f - y) / (graphHeight / 2f) * AudioFxMaxGainDb
                        val gain =
                            (raw.coerceIn(AudioFxMinGainDb, AudioFxMaxGainDb) * 2).roundToInt() / 2f
                        if (gain != currentValues[band]) {
                            values = currentValues.toMutableList().also { it[band] = gain }
                            callback(values)
                        }
                    }
                    update(down.position.y)
                    do {
                        val change =
                            awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        update(change.position.y)
                        change.consume()
                    } while (change.pressed)
                }
            }
        ) {
            val insetRight = maxOf(maxLabelWidth / 2f, 5.6.dp.toPx()) + 2.dp.toPx()
            val left = yAxisInset
            val right = size.width - insetRight
            val top = 4.dp.toPx()
            val bottom = size.height - 24.dp.toPx()
            if (right <= left || bottom <= top) return@Canvas
            // 竖直网格线 + 横轴频率数字
            labels.indices.forEach { index ->
                val x = left + (right - left) * index / bandLast
                drawLine(gridColor, Offset(x, top), Offset(x, bottom), 1.dp.toPx())
                val label = labelLayouts[index]
                drawText(
                    label,
                    topLeft =
                        Offset(
                            (x - label.size.width / 2f).coerceAtLeast(0f),
                            size.height - 7.dp.toPx() - label.firstBaseline,
                        ),
                )
            }
            // 水平网格线 + 纵轴 dB 刻度（每条网格线旁标一个 dB 值）
            (0..4).forEach { i ->
                val y = top + (bottom - top) * i / 4
                drawLine(gridColor, Offset(left, y), Offset(right, y), 1.dp.toPx())
                val dbLabel = dbLabelLayouts[i]
                drawText(
                    dbLabel,
                    topLeft = Offset(
                        (left - dbLabel.size.width - 2.dp.toPx()).coerceAtLeast(0f),
                        (y - dbLabel.size.height / 2f).coerceAtLeast(0f),
                    ),
                )
            }
            drawLine(
                Color(0xffd8d8d8),
                Offset(left, (top + bottom) / 2),
                Offset(right, (top + bottom) / 2),
                1.2.dp.toPx(),
            )
            val points = values.mapIndexed { index, gain ->
                Offset(
                    left + (right - left) * index / bandLast,
                    (top + bottom) / 2 -
                        gain.coerceIn(AudioFxMinGainDb, AudioFxMaxGainDb) / AudioFxMaxGainDb *
                            (bottom - top) / 2,
                )
            }
            val path =
                Path().apply {
                    points.forEachIndexed { i, point ->
                        if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
                    }
                }
            drawPath(
                path,
                curveColor,
                style =
                    Stroke(
                        2.1.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                    ),
            )
            if (preset == AudioFxPreset.Custom)
                points.forEach { point ->
                    drawCircle(curveColor, 5.6.dp.toPx(), point)
                    drawCircle(handleBorder, 5.6.dp.toPx(), point, style = Stroke(1.4.dp.toPx()))
                }
        }
        // [1.4.6] 横轴频率数字的可点击热区：10 等分，点任意一个弹「输入该点 dB」。
        // 与拖动并存（拖动在 Canvas 上、点击热区只在底部 24dp 标签带），互不冲突。
        if (editable)
            Row(Modifier.fillMaxWidth().fillMaxHeight()) {
                labels.forEachIndexed { index, label ->
                    Spacer(
                        Modifier.weight(1f).fillMaxHeight().semantics {
                            contentDescription = "$label Hz"
                            progressBarRangeInfo =
                                ProgressBarRangeInfo(
                                    values[index],
                                    AudioFxMinGainDb..AudioFxMaxGainDb,
                                )
                            setProgress { value ->
                                applyGain(index, value)
                                true
                            }
                        }
                    )
                }
            }
        // 底部标签带：10 个可点频率数字（覆盖在 Canvas 绘制的数字之上，专供点击输入）
        if (editable)
            Row(
                Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(bottom = 2.dp),
            ) {
                labels.forEachIndexed { index, label ->
                    Box(
                        Modifier.weight(1f).height(22.dp)
                            .clickable {
                                editingBand = index
                                inputDb = currentValues[index].toString()
                            },
                        contentAlignment = Alignment.Center,
                    ) { /* 透明命中区，文字由 Canvas 绘制，避免重复 */ }
                }
            }
    }

    // [1.4.6] 点频率数字弹出的 dB 输入弹窗（复用 SmartisanModal + BasicTextField）。
    val band = editingBand
    if (band != null) {
        val bi: Int = band  // 委托属性的智能转换在 lambda 里不稳，先固化成局部 Int
        val focus = remember { FocusRequester() }
        SmartisanModal(
            { editingBand = null },
            Modifier.widthIn(max = dimensionResource(R.dimen.revone_global_dialog_content_width))
                .fillMaxWidth(),
        ) {
            // [v19·键盘修正] 请求焦点显示光标后立刻 hide 输入法，只开光标不弹键盘。
            val keyboardController = LocalSoftwareKeyboardController.current
            LaunchedEffect(Unit) {
                delay(250)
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
                    BasicText(
                        // 例如「第 3 段 · 125 Hz」
                        "第 ${bi + 1} 段 · ${labels[bi]} Hz",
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
                        val dbField = rememberCursorEndField(inputDb) { inputDb = it }
                        BasicTextField(
                            dbField.first,
                            dbField.second,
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
                                val v = inputDb.toFloatOrNull() ?: 0f
                                applyGain(bi, v)
                                editingBand = null
                            }),
                            decorationBox = { field ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (inputDb.isEmpty())
                                        BasicText(
                                            "-12 ~ +12 dB",
                                            style = settingsTextStyle(summary = true),
                                        )
                                    field()
                                }
                            },
                        )
                    }
                    BasicText(
                        "可直接输入该频段的增益（-12 ~ +12 dB，按 0.5 取整）",
                        Modifier.padding(top = 8.dp),
                        style = settingsTextStyle(summary = true).copy(fontSize = 12.sp),
                    )
                }
                SmartisanDialogButton(
                    stringResource(R.string.done),
                    {
                        val v = inputDb.toFloatOrNull() ?: 0f
                        applyGain(bi, v)
                        editingBand = null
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

