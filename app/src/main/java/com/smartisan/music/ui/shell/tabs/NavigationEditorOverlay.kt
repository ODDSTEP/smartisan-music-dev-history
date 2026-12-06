package com.smartisan.music.ui.shell.tabs

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartisan.music.R
import com.smartisan.music.online.OnlineDockTab
import com.smartisan.music.ui.components.*
import com.smartisan.music.ui.navigation.*
import kotlin.math.roundToInt

@Composable
internal fun NavigationEditorOverlay(
    visible: Boolean,
    layout: NavigationLayout,
    selectedDestination: MusicDestination,
    onDismissRequest: () -> Unit,
    onCommit: (NavigationLayout) -> Unit,
    modifier: Modifier = Modifier,
    /** [V167] 在线平台项：与主底栏同款「图标+名称」、可长按拖拽重排，不再单独 chip 栏。 */
    availableOnlineDocks: List<OnlineDockTab> = emptyList(),
    draftDockedSourceIds: List<String> = emptyList(),
    onDockToggle: (String, Boolean) -> Unit = { _, _ -> },
    onDockReorder: (List<String>) -> Unit = {},
) {
    var draft by remember { mutableStateOf(layout) }
    var dragging by remember { mutableStateOf<MusicDestination?>(null) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var dragAnchor by remember { mutableStateOf(Offset.Zero) }
    var announcement by remember { mutableStateOf("") }
    val bounds = remember { mutableStateMapOf<MusicDestination, Rect>() }
    // [V167] 在线平台项的拖拽命中框（按 sourceId），与本地项 bounds 机制同构。
    val dockBounds = remember { mutableStateMapOf<String, Rect>() }
    var dockPointer by remember { mutableStateOf(Offset.Zero) }
    var dockDraggingId by remember { mutableStateOf<String?>(null) }
    // [V171] 上/下两个区域的整体范围：拖拽落点跨区时改变底栏数量（promote/demote），同区内才换位置。
    var overflowBounds by remember { mutableStateOf<Rect?>(null) }
    var bottomBounds by remember { mutableStateOf<Rect?>(null) }
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(visible) { if (visible) draft = layout else dragging = null }
    fun swap(first: MusicDestination, second: MusicDestination) {
        val next = draft.swap(first, second)
        if (next != draft) {
            draft = next
            announcement =
                resources.getString(
                    R.string.navigation_editor_items_swapped,
                    resources.getString(first.labelRes),
                    resources.getString(second.labelRes),
                )
        }
    }
    Box(modifier.fillMaxSize()) {
        SmartisanAnimatedSheet(
            visible,
            onDismissRequest,
            showDuration = 220,
            hideDuration = 180,
            scrim = colorResource(R.color.transparent_black),
            easing =
                androidx.compose.animation.core.Easing {
                    ((kotlin.math.cos((it + 1) * kotlin.math.PI) / 2.0) + .5).toFloat()
                },
        ) {
            SmartisanMenuTitleBar(
                stringResource(R.string.navigation_editor_title),
                onDismissRequest,
                { onCommit(draft) },
            )
            // [V167·在线平台项对齐] 用与主底栏/本地项同款的「图标+名称」tab 取代旧的 FilterChip
            // 单独栏；点击=放入/移出底栏，长按拖拽=与其它在线平台项互换位置（顺序即底栏顺序）。
            // 与「风格/我喜欢的音乐/文件夹」视觉完全同构，不再自造chip框、不再只能勾选不能调位。
            if (availableOnlineDocks.isNotEmpty()) {
                Column(
                    // [V171·对齐] 去掉水平 padding：旧版 12dp 让在线行整体内缩，
                    // 与下方「更多」区 5 等分的列位置对不上。提示文字自己带 12dp 即可。
                    Modifier.fillMaxWidth()
                        .background(colorResource(R.color.tab_bar_top_background))
                        .padding(vertical = 10.dp),
                ) {
                    BasicText(
                        stringResource(R.string.navigation_editor_online_hint),
                        modifier = Modifier.padding(horizontal = 12.dp),
                        style = androidx.compose.ui.text.TextStyle(
                            color = colorResource(R.color.setting_item_summary_text_color),
                            fontSize = 12.sp,
                        ),
                    )
                    Spacer(Modifier.height(6.dp))
                    // 已固定的平台按 draftDockedSourceIds 顺序渲染（顺序即底栏顺序），可拖拽重排。
                    val dockedTabs = draftDockedSourceIds.mapNotNull { id ->
                        availableOnlineDocks.firstOrNull { it.sourceId == id }
                    }
                    // [V171·对齐] 旧版固定 64dp 宽 + 8dp 间距，与下方「更多」区 5 等分对不齐。
                    // 改为与「更多」区相同的 5 等分列宽，图标逐列对齐；不足 5 个补空位。
                    val undockedDocks =
                        availableOnlineDocks.filter { it.sourceId !in draftDockedSourceIds }
                    Row(Modifier.fillMaxWidth()) {
                        dockedTabs.forEach { dock ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(64.dp)
                                    .onGloballyPositioned { dockBounds[dock.sourceId] = it.boundsInRoot() }
                                    .graphicsLayer { alpha = if (dockDraggingId == dock.sourceId) 0.35f else 1f }
                                    .pointerInput(dock.sourceId) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { dockDraggingId = dock.sourceId },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                dockPointer = (dockBounds[dock.sourceId]?.topLeft ?: Offset.Zero) + change.position
                                            },
                                            onDragEnd = {
                                                // [V173] 落到未固定项上=把自己拖出底栏（移出）；
                                                // 落到已固定项上=交换顺序（真正可调位置，非移队尾）。
                                                dockBounds.entries
                                                    .firstOrNull { it.key != dock.sourceId && it.value.contains(dockPointer) }
                                                    ?.key
                                                    ?.let { targetId ->
                                                        val targetIsDocked = targetId in draftDockedSourceIds
                                                        if (!targetIsDocked) {
                                                            onDockToggle(dock.sourceId, false) // 拖出底栏
                                                        } else {
                                                            val reordered = draftDockedSourceIds.toMutableList()
                                                            val a = reordered.indexOf(dock.sourceId)
                                                            val b = reordered.indexOf(targetId)
                                                            if (a >= 0 && b >= 0) {
                                                                reordered[a] = targetId
                                                                reordered[b] = dock.sourceId
                                                                onDockReorder(reordered.toList())
                                                            }
                                                        }
                                                    }
                                                dockDraggingId = null
                                            },
                                            onDragCancel = { dockDraggingId = null },
                                        )
                                    }
                            ) {
                                SmartisanBottomTabItem(
                                    destination = MusicDestination.More, // 占位：图标/短名由 override 提供
                                    selected = true,
                                    onClick = { onDockToggle(dock.sourceId, false) }, // 点已固定项=移出
                                    modifier = Modifier.width(64.dp).height(64.dp),
                                    overrideLabel = dock.label,
                                    overrideIconRes = dock.iconRes,
                                    whiteOnPress = true,
                                )
                            }
                        }
                        // 未固定的平台：点击加入底栏，长按拖拽到已固定项=加入底栏并插到该位置，
                        // 与原生「更多区项拖到底栏区」交互一致（V173：不再是只能点击）。
                        undockedDocks.forEach { dock ->
                            Box(
                                Modifier.weight(1f)
                                    .height(64.dp)
                                    .onGloballyPositioned { dockBounds[dock.sourceId] = it.boundsInRoot() }
                                    .graphicsLayer { alpha = if (dockDraggingId == dock.sourceId) 0.35f else 1f }
                                    .pointerInput(dock.sourceId) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { dockDraggingId = dock.sourceId },
                                            onDrag = { change, _ ->
                                                change.consume()
                                                dockPointer = (dockBounds[dock.sourceId]?.topLeft ?: Offset.Zero) + change.position
                                            },
                                            onDragEnd = {
                                                // 拖到已固定项上=加入底栏：先 toggle 加入，再把它换到目标位置。
                                                dockBounds.entries
                                                    .firstOrNull { it.key != dock.sourceId && it.value.contains(dockPointer) }
                                                    ?.key
                                                    ?.let { targetId ->
                                                        onDockToggle(dock.sourceId, true)
                                                        // 目标若在底栏，调整顺序使新加入项紧邻目标位置
                                                        val current = draftDockedSourceIds.toMutableList()
                                                        if (targetId in current && dock.sourceId in current) {
                                                            val from = current.indexOf(dock.sourceId)
                                                            val to = current.indexOf(targetId)
                                                            current.removeAt(from)
                                                            current.add(to.coerceAtMost(current.size), dock.sourceId)
                                                            onDockReorder(current.toList())
                                                        }
                                                    }
                                                dockDraggingId = null
                                            },
                                            onDragCancel = { dockDraggingId = null },
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                SmartisanBottomTabItem(
                                    destination = MusicDestination.More,
                                    selected = false,
                                    onClick = { onDockToggle(dock.sourceId, true) },
                                    modifier = Modifier.width(64.dp).height(64.dp),
                                    overrideLabel = dock.label,
                                    overrideIconRes = dock.iconRes,
                                    whiteOnPress = true,
                                )
                            }
                        }
                        // 补空位到 5 列，保证与下方「更多」区逐列对齐
                        repeat((5 - dockedTabs.size - undockedDocks.size).coerceAtLeast(0)) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Spacer(
                    Modifier.fillMaxWidth()
                        .height(dimensionResource(R.dimen.nav_divider_height))
                        .background(colorResource(R.color.nav_list_line))
                )
            }
            @Composable
            fun RowScope.item(destination: MusicDestination, overflow: Boolean) {
                val index = draft.orderedDestinations.indexOf(destination)
                val start = if (overflow) draft.bottomCount else 0
                val end =
                    if (overflow) draft.orderedDestinations.lastIndex else draft.bottomCount - 1
                val actions = buildList {
                    if (destination.movable && index > start)
                        add(
                            CustomAccessibilityAction(
                                resources.getString(R.string.navigation_editor_move_earlier)
                            ) {
                                draft = draft.move(destination, -1)
                                announcement =
                                    resources.getString(
                                        R.string.navigation_editor_item_moved,
                                        resources.getString(destination.labelRes),
                                    )
                                true
                            }
                        )
                    if (destination.movable && index in 0 until end)
                        add(
                            CustomAccessibilityAction(
                                resources.getString(R.string.navigation_editor_move_later)
                            ) {
                                draft = draft.move(destination, 1)
                                announcement =
                                    resources.getString(
                                        R.string.navigation_editor_item_moved,
                                        resources.getString(destination.labelRes),
                                    )
                                true
                            }
                        )
                    if (destination.movable)
                        add(
                            CustomAccessibilityAction(
                                resources.getString(
                                    if (overflow) R.string.navigation_editor_pin_replacing
                                    else R.string.navigation_editor_unpin_replacing
                                )
                            ) {
                                val target =
                                    if (draft.isPinned(destination))
                                        draft.overflowDestinations.firstOrNull()
                                    else draft.bottomDestinations.dropLast(1).lastOrNull()
                                if (target != null) swap(destination, target)
                                target != null
                            }
                        )
                }
                val description =
                    stringResource(
                        if (overflow) R.string.navigation_editor_overflow_item_description
                        else R.string.navigation_editor_bottom_item_description,
                        stringResource(destination.labelRes),
                    )
                val checked =
                    !overflow &&
                        destination ==
                            (selectedDestination.takeIf(draft::isPinned) ?: MusicDestination.More)
                SmartisanBottomTabItem(
                    destination,
                    checked,
                    {},
                    Modifier.weight(1f)
                        .fillMaxHeight()
                        .onGloballyPositioned { bounds[destination] = it.boundsInRoot() }
                        .graphicsLayer { alpha = if (dragging == destination) 0.35f else 1f }
                        .clearAndSetSemantics {
                            contentDescription = description
                            customActions = actions
                        }
                        .then(
                            if (destination.movable)
                                Modifier.pointerInput(destination) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { local ->
                                            dragging = destination
                                            dragAnchor = local
                                            pointer =
                                                (bounds[destination]?.topLeft ?: Offset.Zero) +
                                                    local
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            pointer += amount
                                        },
                                        onDragEnd = {
                                            // [V171] 先判跨区：拖到上方「更多」区=移出底栏(4→3)，
                                            // 拖到下方底栏区=加入底栏(3→4/5)；同区内才交换位置。
                                            val inOverflow = overflowBounds?.contains(pointer) == true
                                            val inBottom = bottomBounds?.contains(pointer) == true
                                            val pinned = draft.isPinned(destination)
                                            when {
                                                inOverflow && pinned && destination != MusicDestination.More -> {
                                                    draft = draft.demote(destination)
                                                    announcement = resources.getString(
                                                        R.string.navigation_editor_item_moved,
                                                        resources.getString(destination.labelRes),
                                                    )
                                                }
                                                inBottom && !pinned -> {
                                                    draft = draft.promote(destination)
                                                    announcement = resources.getString(
                                                        R.string.navigation_editor_item_moved,
                                                        resources.getString(destination.labelRes),
                                                    )
                                                }
                                                else -> bounds.entries
                                                    .firstOrNull {
                                                        it.key.movable &&
                                                            it.key != destination &&
                                                            it.value.contains(pointer)
                                                    }
                                                    ?.let { swap(destination, it.key) }
                                            }
                                            dragging = null
                                        },
                                        onDragCancel = { dragging = null },
                                    )
                                }
                            else Modifier
                        ),
                    inOverflow = overflow,
                )
            }
            Box(
                Modifier.fillMaxWidth()
                    .height(dimensionResource(R.dimen.navigation_editor_overflow_height))
                    .background(colorResource(R.color.tab_bar_top_background))
            ) {
                Row(
                    Modifier.fillMaxSize()
                        .onGloballyPositioned { overflowBounds = it.boundsInRoot() }
                        .windowInsetsPadding(
                            WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)
                        )
                ) {
                    draft.overflowDestinations.forEach { item(it, true) }
                    repeat((5 - draft.overflowDestinations.size).coerceAtLeast(0)) {
                        Spacer(Modifier.weight(1f))
                    }
                }
                Image(
                    rememberSmartisanDrawablePainter(R.drawable.title_bar_shadow),
                    null,
                    Modifier.fillMaxWidth().align(Alignment.TopCenter),
                    contentScale = ContentScale.FillWidth,
                )
            }
            Spacer(
                Modifier.fillMaxWidth()
                    .height(dimensionResource(R.dimen.nav_divider_height))
                    .background(colorResource(R.color.nav_list_line))
            )
            Row(
                Modifier.fillMaxWidth()
                    .smartisanPainterBackground(
                        rememberSmartisanDrawablePainter(R.drawable.sb_repeat_tabbar_bg)
                    )
                    .onGloballyPositioned { bottomBounds = it.boundsInRoot() }
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .height(dimensionResource(R.dimen.smartisan_tabswitch_tabbar_height))
            ) {
                draft.bottomDestinations.forEach { item(it, false) }
            }
        }
        val source = dragging
        val sourceBounds = source?.let(bounds::get)
        if (source != null && sourceBounds != null) {
            val density = LocalDensity.current
            SmartisanBottomTabItem(
                source,
                false,
                {},
                Modifier.offset {
                        IntOffset(
                            (pointer.x - dragAnchor.x).roundToInt(),
                            (pointer.y - dragAnchor.y).roundToInt(),
                        )
                    }
                    .size(
                        with(density) { sourceBounds.width.toDp() },
                        with(density) { sourceBounds.height.toDp() },
                    )
                    .graphicsLayer { alpha = 0.75f }
                    .clearAndSetSemantics {},
                inOverflow = !draft.isPinned(source),
            )
        }
        if (visible)
            BasicText(
                announcement,
                Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = androidx.compose.ui.text.TextStyle(color = Color.Transparent),
            )
    }
}
