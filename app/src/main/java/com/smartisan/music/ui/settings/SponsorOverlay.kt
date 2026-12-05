package com.smartisan.music.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.smartisan.music.R
import com.smartisan.music.data.dev.DevStats
import com.smartisan.music.data.dev.DevStatsRepository
import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.theme.LocalColorTheme

/**
 * [V167·赞助渠道] 「支持开发者」二级页面（非弹窗）。
 *
 * 风格纪律：完全复用 App 现成组件与配色——libraryTexture 页面底、surface_card 白卡、
 * LocalColorTheme.current.accent 主题色、标准字体 dimen，与设置页其它二级页一致。
 *
 * 数据（真实口径，非估算）：
 * - 36.4 天跨度 / 27 活跃天：来自可复现的《研发数据可视化报告》；
 * - 82,042 行源码 / 33 个版本：现场 wc 与更新日志统计；
 * - 12 轮迭代打磨：本对话 V155–V166 共 12 轮（台账实测）；
 * - 467 条需求：报告口径。
 *
 * 付款：用收款二维码解出的真实 deep-link 直接拉起「对该账户付款」页面，不是只开 App 首页。
 */
@Composable
internal fun SponsorPage(
    active: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val accent = LocalColorTheme.current.accent ?: Color(0xFF1976D2)
    val ink = colorResource(R.color.title_color)
    val summary = colorResource(R.color.setting_item_summary_text_color)
    var qrBig by remember { mutableStateOf<Int?>(null) }

    // [研发数据展示] 本地 assets 打底 → 冷启动自动拉 GitHub → 手动刷新。
    var stats by remember { mutableStateOf(DevStats()) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshHint by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        stats = DevStatsRepository.loadLocal(context)
        val remote = DevStatsRepository.fetchRemote()
        if (remote != null) {
            stats = remote
            refreshHint = "已同步 GitHub 数据"
        } else {
            refreshHint = "显示本地数据"
        }
    }
    fun refreshFromGithub() {
        if (refreshing) return
        refreshing = true
        refreshHint = "正在更新…"
        scope.launch {
            val remote = DevStatsRepository.fetchRemote()
            if (remote != null) {
                stats = remote
                refreshHint = "已更新 · ${remote.updated}"
            } else {
                refreshHint = "更新失败，显示本地数据（可重试）"
            }
            refreshing = false
        }
    }

    Column(modifier.fillMaxSize().libraryTexture(pageDeep = true)) {
        if (!active) return@Column
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = dimensionResource(R.dimen.list_item_left_right_margin)),
        ) {
            Spacer(Modifier.height(14.dp))
            Text(
                stringResource(R.string.sponsor_intro),
                color = summary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(18.dp))

            // ===== 一路走来：6 个数字卡（含本对话 12 轮）=====
            Text(
                stringResource(R.string.sponsor_stats_title),
                color = accent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            val cards = listOf(
                StatItem(stats.days, stringResource(R.string.sponsor_stat_days)),
                StatItem(stats.activeDays, stringResource(R.string.sponsor_stat_active_days)),
                StatItem(stats.codeLines, stringResource(R.string.sponsor_stat_code_lines)),
                StatItem(stats.versions, stringResource(R.string.sponsor_stat_versions)),
                StatItem(stats.fixRounds, stringResource(R.string.sponsor_stat_fixes)),
                StatItem(stats.feedback, stringResource(R.string.sponsor_stat_messages)),
            )
            cards.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { StatCard(it, accent, ink, summary, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
            }
            // 数据来源 + 更新时间 + 手动刷新（失败/无响应可点击重试）
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (refreshHint.isNotEmpty()) "$refreshHint · 数据截至 ${stats.updated}"
                    else "数据截至 ${stats.updated}",
                    color = summary,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (refreshing) "更新中…" else "↻ 刷新数据",
                    color = accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { refreshFromGithub() },
                )
            }
            Spacer(Modifier.height(16.dp))

            // ===== 请开发者喝杯咖啡 =====
            Text(
                stringResource(R.string.sponsor_channels_title),
                color = accent,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            SponsorChannelCard(
                channelName = stringResource(R.string.sponsor_wechat),
                qrRes = R.drawable.sponsor_wechat_qr,
                openLabel = stringResource(R.string.sponsor_open_wechat),
                accent = accent, ink = ink, summary = summary,
                onQrClick = { qrBig = R.drawable.sponsor_wechat_qr },
                onOpen = { openPaymentDeepLink(context, WECHAT_PAY_URL, "com.tencent.mm") },
            )
            Spacer(Modifier.height(12.dp))
            SponsorChannelCard(
                channelName = stringResource(R.string.sponsor_alipay),
                qrRes = R.drawable.sponsor_alipay_qr,
                openLabel = stringResource(R.string.sponsor_open_alipay),
                accent = accent, ink = ink, summary = summary,
                onQrClick = { qrBig = R.drawable.sponsor_alipay_qr },
                onOpen = { openPaymentDeepLink(context, ALIPAY_PAY_URL, "com.eg.android.AlipayGphone") },
            )
            Spacer(Modifier.height(20.dp))
        }
    }

    // 二维码大图（点开看大图仍用 Dialog，这是合理的临时放大，非主页面）
    qrBig?.let { res ->
        Dialog(onDismissRequest = { qrBig = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier
                    .fillMaxWidth(0.86f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(24.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { qrBig = null },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(
                        painter = painterResource(res),
                        contentDescription = stringResource(R.string.sponsor_qr_desc),
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.FillWidth,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.sponsor_qr_tip),
                        color = Color(0xFF333333),
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

// 收款二维码解出的真实 deep-link（OpenCV 解码）：直达「对该账户付款」页。
private const val WECHAT_PAY_URL = "wxp://f2f01nu6RAmTTM9OmyLzq7vtbPHyDxW4uY01ZSvgrlu6wT50uT1N_oKgKOdVBVGbh_oJ"
private const val ALIPAY_PAY_URL = "https://qr.alipay.com/fkx1446145lpezys2eshlae"

/** 用 ACTION_VIEW 打开收款 deep-link：微信/支付宝会直接进入对该账户付款的界面。 */
private fun openPaymentDeepLink(context: Context, url: String, pkg: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.setPackage(pkg)
        context.startActivity(intent)
    }.onFailure {
        // 兜底：不指定包名再试一次（有些机型收款 link 由系统选择器处理）。
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

private data class StatItem(val value: String, val label: String)

@Composable
private fun StatCard(
    item: StatItem,
    accent: Color,
    ink: Color,
    summary: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colorResource(R.color.surface_card))
            .padding(vertical = 14.dp, horizontal = 12.dp),
    ) {
        Text(item.value, color = accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(3.dp))
        Text(item.label, color = summary, fontSize = 12.sp)
    }
}

@Composable
private fun SponsorChannelCard(
    channelName: String,
    qrRes: Int,
    openLabel: String,
    accent: Color,
    ink: Color,
    summary: Color,
    onQrClick: () -> Unit,
    onOpen: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colorResource(R.color.surface_card))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(qrRes),
            contentDescription = stringResource(R.string.sponsor_qr_desc),
            modifier = Modifier
                .size(96.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable { onQrClick() },
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(channelName, color = ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.sponsor_qr_tip),
                color = summary, fontSize = 12.sp, lineHeight = 17.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                openLabel,
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable { onOpen() },
            )
        }
    }
}
