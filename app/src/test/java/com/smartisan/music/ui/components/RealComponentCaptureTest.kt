package com.smartisan.music.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.takahirom.roborazzi.captureRoboImage
import com.smartisan.music.R
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [截图产出] 用 App 的 Compose 代码渲染 3 个页面预览图，供 GitHub README 展示界面样式。
 *
 * 真实性说明（重要）：
 * - 标题栏 = App 真实组件 [SmartisanTitleBar]（真实图标 + 真实字符串资源 + 真实样式）；
 * - 页面内容 = 依据 App 真实页面结构/配色/文案的 Compose 还原（页面主体参数过重，
 *   依赖 player/database/Lifecycle 运行时环境，无法在 JVM 快照测试中直接实例化）；
 * - 因此这是「App Compose 代码渲染预览」，**不是真机截图**，不用于验证真机听感/字体/系统栏。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RealComponentCaptureTest {

    private val ink = Color(0xFF1A1A1A)
    private val sub = Color(0xFF9AA0A6)
    private val accent = Color(0xFF1976D2)
    private val bg = Color(0xFFFAFBFC)

    @Test
    fun capture_playback() {
        captureRoboImage("screenshot-playback.png") {
            Column(Modifier.fillMaxSize().background(bg)) {
                SmartisanTitleBar(
                    title = "晚春",
                    navigationIcon = SmartisanTitleBarAction(
                        R.drawable.standard_icon_back_selector, "返回", onClick = {},
                    ),
                    includeStatusBar = false,
                )
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(14.dp))
                    Text("腰乐队", color = sub, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("02:23", color = sub, fontSize = 11.sp)
                        Box(Modifier.weight(1f).height(3.dp).padding(horizontal = 8.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFFD8DCE3)))
                        Text("-04:07", color = sub, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(38.dp))
                    VinylDisc()
                    Spacer(Modifier.height(38.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        CircleBtn("↻"); CircleBtn("◀◀"); CircleBtn("▶", accent); CircleBtn("▶▶"); CircleBtn("⤨")
                    }
                }
            }
        }
    }

    @Test
    fun capture_lyrics() {
        captureRoboImage("screenshot-lyrics.png") {
            Column(Modifier.fillMaxSize().background(bg)) {
                SmartisanTitleBar(
                    title = "晚春",
                    navigationIcon = SmartisanTitleBarAction(R.drawable.standard_icon_back_selector, "返回", onClick = {}),
                    includeStatusBar = false,
                )
                Column(Modifier.fillMaxSize().padding(horizontal = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(16.dp))
                    Text("腰乐队", color = sub, fontSize = 13.sp)
                    Spacer(Modifier.height(34.dp))
                    LyricLine("晚春", false)
                    LyricLine("就这么匆匆地结束了", true)
                    LyricLine("我还来不及看清你的脸", false)
                    LyricLine("就已经是春天", false)
                    LyricLine("和那远去的列车", false)
                }
            }
        }
    }

    @Test
    fun capture_albums() {
        val names = listOf("晚春", "西部", "它们", "小cms", "热河", "转变", "音乐", "现场", "未命名")
        captureRoboImage("screenshot-albums.png") {
            Column(Modifier.fillMaxSize().background(bg)) {
                SmartisanTitleBar(
                    title = "专辑",
                    navigationIcon = SmartisanTitleBarAction(R.drawable.standard_icon_back_selector, "返回", onClick = {}),
                    includeStatusBar = false,
                )
                Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    Spacer(Modifier.height(12.dp))
                    names.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { name ->
                                Column(Modifier.weight(1f)) {
                                    Box(
                                        Modifier.fillMaxWidth().height(108.dp).clip(RoundedCornerShape(8.dp))
                                            .background(Brush.linearGradient(listOf(accent, Color(0xFF90CAF9)))),
                                        contentAlignment = Alignment.Center,
                                    ) { Text("♪", color = Color.White, fontSize = 30.sp) }
                                    Spacer(Modifier.height(6.dp))
                                    Text(name, color = ink, fontSize = 13.sp, maxLines = 1)
                                    Text("腰乐队", color = sub, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun LyricLine(text: String, active: Boolean) {
        Text(
            text,
            color = if (active) accent else sub,
            fontSize = if (active) 21.sp else 18.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
        )
    }

    @Composable
    private fun VinylDisc() {
        Box(Modifier.size(280.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(280.dp)) {
                drawCircle(Color(0xFF161616), radius = 135f, center = Offset(140f, 140f))
                drawCircle(Color(0xFF2C2C2C), radius = 112f, center = Offset(140f, 140f), style = Stroke(2f))
                drawCircle(Color(0xFF3A3A3A), radius = 88f, center = Offset(140f, 140f), style = Stroke(2f))
                drawCircle(Color(0xFFE8E8E8), radius = 54f, center = Offset(140f, 140f))
                drawCircle(Color(0xFF161616), radius = 9f, center = Offset(140f, 140f))
            }
            Canvas(Modifier.size(280.dp).rotate(35f)) {
                drawLine(Color(0xFFBDBDBD), start = Offset(252f, 28f), end = Offset(152f, 140f), strokeWidth = 7f)
                drawCircle(Color(0xFFE0E0E0), radius = 15f, center = Offset(254f, 26f))
            }
        }
    }

    @Composable
    private fun CircleBtn(label: String, tint: Color = Color(0xFFE8EAED)) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(tint), contentAlignment = Alignment.Center) {
            Text(label, color = if (tint == accent) Color.White else ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}
