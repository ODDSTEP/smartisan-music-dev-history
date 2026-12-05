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
 * 数据（真实口径，非估算；与 assets/dev_stats.json 同源，改数据必须同时改两处）：
 * - 47.7 天跨度 / 39 活跃天：首次对话 2026-10-19 13:48 起算；
 * - 82,570 行源码：app/src/main 源集 .kt+.java 实测（wc -l）；
 * - 122 个版本迭代：Android versionCode 累计（每次发版 +1）；
 * - 15 轮迭代打磨：本阶段 V155–V169（台账实测）；
 * - 807 条用户反馈：剔除系统注入/会话摘要后的真实发言条数。
 *
 * 付款（V170 定稿）：两个渠道都只做一件事 —— **把收款码存进相册**，对方用微信/支付宝
 * 「扫一扫 → 相册」选中即可付款。不拉起任何支付 App、不猜协议、不需要经营码。
 * 页底提供「不再显示这个页面」，二次确认后永久隐藏设置页入口。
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
    var showHideConfirm by remember { mutableStateOf(false) }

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

            // ===== 一路走来：6 个数字卡（版本数=versionCode，打磨轮次=近期集中整改段）=====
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

            // 二维码卡片自己带渠道名，不需要额外 section 标题（V170 删：多造标题反而突兀）
            SponsorChannelCard(
                channelName = stringResource(R.string.sponsor_wechat),
                qrRes = R.drawable.sponsor_wechat_qr,
                openLabel = stringResource(R.string.sponsor_open_wechat),
                accent = accent, ink = ink, summary = summary,
                onQrClick = { qrBig = R.drawable.sponsor_wechat_qr },
                onOpen = { saveQrToGallery(context, R.drawable.sponsor_wechat_qr, "微信") },
            )
            Spacer(Modifier.height(12.dp))
            SponsorChannelCard(
                channelName = stringResource(R.string.sponsor_alipay),
                qrRes = R.drawable.sponsor_alipay_qr,
                openLabel = stringResource(R.string.sponsor_open_alipay),
                accent = accent, ink = ink, summary = summary,
                onQrClick = { qrBig = R.drawable.sponsor_alipay_qr },
                onOpen = { saveQrToGallery(context, R.drawable.sponsor_alipay_qr, "支付宝") },
            )
            // [V170] 永久关闭入口：二次确认，确认后写入 UiPrefsStore，设置页「支持开发者」一并隐藏。
            Spacer(Modifier.height(28.dp))
            Text(
                stringResource(R.string.sponsor_hide_forever),
                color = summary,
                fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showHideConfirm = true }
                    .padding(vertical = 12.dp),
            )
            Spacer(Modifier.height(20.dp))
        }
    }

    if (showHideConfirm) {
        com.smartisan.music.ui.components.SmartisanDeleteConfirmation(
            stringResource(R.string.sponsor_hide_confirm),
            { showHideConfirm = false },
            {
                showHideConfirm = false
                scope.launch {
                    com.smartisan.music.data.settings.UiPrefsStore.setSponsorHidden(context, true)
                    onClose()
                }
            },
        )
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

/**
 * [V170] 赞助 = 别人给开发者钱，所以**绝不能**把用户带到「我的收款页/经营码」。
 * 个人收款码在第三方 App 里的现实约束：
 * - 微信 `wxp://`：微信官方明确不支持外部 App 拉起收银台（需厂商白名单），强行拉起只会失败；
 * - 支付宝 `alipays://...saId=10000007&qrcode=` 是「扫一扫」再进付款流程，方向错、且个人码不走经营码通道。
 * 唯一 100% 可用且零门槛的路径：**把收款码存进相册** → 对方用微信/支付宝「扫一扫 → 相册」
 * 选中这张图即可付款。不申请额外权限（API 29+ 走 MediaStore，27–28 走旧 insertImage）。
 */
private fun saveQrToGallery(context: Context, resId: Int, channel: String) {
    val bmp = android.graphics.BitmapFactory.decodeResource(context.resources, resId)
    if (bmp == null) {
        android.widget.Toast.makeText(context, "二维码加载失败，请点二维码看大图后截图", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    val ok = runCatching {
        val resolver = context.contentResolver
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "锤子音乐-${channel}收款码.png")
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    android.provider.MediaStore.Images.Media.RELATIVE_PATH,
                    android.os.Environment.DIRECTORY_PICTURES + "/锤子音乐",
                )
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            resolver.openOutputStream(uri)?.use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            values.clear()
            values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            android.provider.MediaStore.Images.Media.insertImage(
                resolver, bmp, "锤子音乐-${channel}收款码", "锤子音乐收款码",
            ) != null
        }
    }.getOrDefault(false)
    android.widget.Toast.makeText(
        context,
        if (ok) "已存到相册「锤子音乐」：打开$channel → 扫一扫 → 右上角相册 → 选这张图"
        else "保存失败，可点二维码看大图后截图",
        android.widget.Toast.LENGTH_LONG,
    ).show()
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
