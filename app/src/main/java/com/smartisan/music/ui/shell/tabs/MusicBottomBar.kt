package com.smartisan.music.ui.shell.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.unit.dp
import com.smartisan.music.R
import com.smartisan.music.online.OnlineDockTab
import com.smartisan.music.ui.components.rememberSmartisanDrawablePainter
import com.smartisan.music.ui.components.smartisanPainterBackground
import com.smartisan.music.ui.navigation.MusicDestination
import com.smartisan.music.ui.theme.monetSurface
import com.smartisan.music.ui.shell.BottomChromeShadow

@Composable
internal fun MusicBottomBar(
    currentDestination: MusicDestination,
    destinations: List<MusicDestination>,
    onDestinationSelected: (MusicDestination) -> Unit,
    onEditRequested: () -> Unit,
    modifier: Modifier = Modifier,
    topChromeVisible: Boolean = true,
    /** [1.4.47] 在线平台固定项（跟本地项同构）。空=保持原有均分布局。 */
    onlineDocks: List<OnlineDockTab> = emptyList(),
    activeOnlineSourceId: String? = null,
    onOnlineDockSelected: (String) -> Unit = {},
) {
    // 底栏由两层构成：外层纯色一直延伸到导航栏底部（含手势条区域），
    // 内容区固定高度并复刻原背景图的纵向渐变。这样无论系统导航栏多高，
    // 底栏内容的位置与大小都完全一致，不再随导航栏高度拉伸背景图。
    Box(
        modifier
            .fillMaxWidth()
            .background(monetSurface(R.color.bottom_bar_surface, 0.12f))
            .windowInsetsPadding(WindowInsets.navigationBars)
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .height(dimensionResource(R.dimen.smartisan_tabswitch_tabbar_height))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            monetSurface(R.color.bottom_bar_gradient_top, 0.12f),
                            monetSurface(R.color.bottom_bar_surface, 0.12f),
                        )
                    )
                )
        ) {
            val total = destinations.size + onlineDocks.size
            // 无在线项时按本地项均分（保持原样）；有在线项时每项至少 56dp，
            // 超过可横向滚动，数量不限（用户拍板「多弄几个没关系」）。
            val itemWidth =
                if (onlineDocks.isEmpty()) {
                    maxWidth / total.coerceAtLeast(1)
                } else {
                    maxOf(56.dp, maxWidth / total.coerceAtLeast(1))
                }
            val scrollable = onlineDocks.isNotEmpty()
            Row(
                Modifier.fillMaxWidth()
                    .then(if (scrollable) Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier)
            ) {
                // [V171] 用户定规：「更多」必须固定最右，其他图标只能在它左边。
                // 所以先渲染除 More 外的本地项，再渲染在线平台项，最后单独渲染 More。
                val (moreDests, normalDests) = destinations.partition { it == MusicDestination.More }
                normalDests.forEach { destination ->
                    SmartisanBottomTabItem(
                        destination,
                        activeOnlineSourceId == null && destination == currentDestination,
                        onClick = {
                            if (destination != currentDestination || activeOnlineSourceId != null) {
                                onDestinationSelected(destination)
                            }
                        },
                        modifier = Modifier.width(itemWidth).fillMaxHeight(),
                        onLongClick = onEditRequested,
                    )
                }
                onlineDocks.forEach { dock ->
                    SmartisanBottomTabItem(
                        destination = MusicDestination.More, // 仅占位：图标/短名由 override 提供
                        selected = activeOnlineSourceId == dock.sourceId,
                        onClick = { if (activeOnlineSourceId != dock.sourceId) onOnlineDockSelected(dock.sourceId) },
                        modifier = Modifier.width(itemWidth).fillMaxHeight(),
                        onLongClick = onEditRequested,
                        overrideLabel = dock.label,
                        overrideIconRes = dock.iconRes,
                    )
                }
                // 「更多」永远排最右（即使它不在 destinations 里也补一个，避免被在线项挤到中间）
                val moreDest = moreDests.firstOrNull() ?: MusicDestination.More
                SmartisanBottomTabItem(
                    moreDest,
                    activeOnlineSourceId == null && moreDest == currentDestination,
                    onClick = {
                        if (moreDest != currentDestination || activeOnlineSourceId != null) {
                            onDestinationSelected(moreDest)
                        }
                    },
                    modifier = Modifier.width(itemWidth).fillMaxHeight(),
                    onLongClick = onEditRequested,
                )
            }
        }
        if (topChromeVisible) {
            // [1.4.25·R49-②] 与小播放栏共用同一份 C 类投影实现（尺寸/翻转/偏移一处维护）。
            BottomChromeShadow(Modifier.align(Alignment.TopCenter))
            Spacer(
                Modifier.align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(dimensionResource(R.dimen.nav_divider_height))
                    .background(colorResource(R.color.nav_list_line))
            )
        }
    }
}
