package com.smartisan.music.online.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.smartisan.music.R
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.*
import com.smartisan.music.online.OnlineSource.Capability
import com.smartisan.music.playback.LocalPlaybackController
import com.smartisan.music.ui.library.cardTextureMonet
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 播放模式中文标签。 */
private val com.smartisan.music.online.OnlinePlaybackBridge.PlayMode.label: String
    get() = when (this) {
        com.smartisan.music.online.OnlinePlaybackBridge.PlayMode.SEQUENTIAL -> "顺序"
        com.smartisan.music.online.OnlinePlaybackBridge.PlayMode.SHUFFLE -> "随机"
        com.smartisan.music.online.OnlinePlaybackBridge.PlayMode.SINGLE -> "单曲"
        com.smartisan.music.online.OnlinePlaybackBridge.PlayMode.LOOP -> "循环"
    }

/** 播放一批在线曲目（经播放桥：stream→缓存→队列）。controller/context 由 Composable 层传入。
 *  [V153·点击播放失灵] 返回桥结果供 UI 出提示：controller 空 / 取流失败不再静默吞掉。 */
internal suspend fun playTracks(
    tracks: List<OnlineTrack>,
    source: OnlineSource,
    context: android.content.Context,
    controller: androidx.media3.session.MediaController?,
    startIndex: Int = 0,
    mode: OnlinePlaybackBridge.PlayMode = OnlinePlaybackBridge.PlayMode.SEQUENTIAL,
): OnlineResult<Int> {
    if (controller == null) return OnlineResult.Error("播放器未就绪，请稍后重试")
    return OnlinePlaybackBridge.play(
        context = context.applicationContext,
        controller = controller,
        request = OnlinePlaybackBridge.PlayRequest(tracks, startIndex, source, mode),
        // [V167] 被点曲目失败但已顺延播放其它曲目时，明确 toast 告知用户（不静默）。
        onNotice = { msg -> android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show() },
    )
}

/**
 * [在线音乐] 登录面板：扫码（zxing 生成二维码 + 轮询）或 Cookie 粘贴。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun LoginSheet(
    source: OnlineSource,
    onDismiss: () -> Unit,
    onLoggedIn: (LoginState) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mode by remember {
        mutableStateOf(if (Capability.LOGIN_QR in source.capabilities) "qr" else "cookie")
    }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var qrKey by remember { mutableStateOf("") }
    var cookieText by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(mode, source.sourceId) {
        if (mode != "qr") return@LaunchedEffect
        // [V158·日志可观测] 用户点扫码→qrKey→渲染→轮询→结果，全程结构化打点，
        // 字段 grep `State{ op=扫码` 即可串起现场；key 只记长度不记明文（凭据隔离）。
        val opTag = "OnlineQr"
        AppLog.state(opTag, "扫码登录发起", "LoginSheet", mapOf("src" to source.sourceId))
        message = "正在获取二维码…"
        when (val r = source.qrKey()) {
            is OnlineResult.Success -> {
                qrKey = r.data.key
                AppLog.state(opTag, "二维码key获取成功", "LoginSheet", mapOf(
                    "src" to source.sourceId, "keyLen" to r.data.key.length,
                    "contentLen" to r.data.qrContent.length,
                ))
                val content = r.data.qrContent.ifEmpty { r.data.qrUrl }
                val bmp = generateQr(content)
                qrBitmap = bmp
                AppLog.state(opTag, "二维码渲染", "LoginSheet", mapOf(
                    "src" to source.sourceId, "result" to if (bmp == null) "失败" else "成功",
                ))
                if (bmp == null) {
                    // [V153·二维码空白修复] 内容为空/编码失败时给出明确引导，不再留白框。
                    message = "二维码生成失败，请用 Cookie 登录或稍后重试"
                    return@LaunchedEffect
                }
                message = "请用 ${source.displayName} App 扫码"
                // 轮询：Pending 每 5 次打一次心跳（避免每 2 秒刷屏），状态跃迁必打。
                var polls = 0
                var lastState = ""
                while (true) {
                    delay(2000)
                    polls++
                    when (val check = source.qrCheck(qrKey)) {
                        is OnlineResult.Success -> when (val c = check.data) {
                            is QrCheckResult.Success -> {
                                AppLog.state(opTag, "扫码登录成功", "LoginSheet", mapOf(
                                    "src" to source.sourceId, "polls" to polls,
                                ))
                                onLoggedIn(c.state)
                                return@LaunchedEffect
                            }
                            is QrCheckResult.Expired -> {
                                AppLog.state(opTag, "二维码过期刷新", "LoginSheet", mapOf(
                                    "src" to source.sourceId, "polls" to polls,
                                ))
                                message = "二维码已过期，请重新获取"
                                when (val again = source.qrKey()) {
                                    is OnlineResult.Success -> {
                                        qrKey = again.data.key
                                        val againContent = again.data.qrContent.ifEmpty { again.data.qrUrl }
                                        val againBmp = generateQr(againContent)
                                        qrBitmap = againBmp
                                        polls = 0
                                        if (againBmp == null) message = "二维码生成失败，请用 Cookie 登录"
                                    }
                                    is OnlineResult.Error -> {
                                        AppLog.state(opTag, "二维码刷新失败", "LoginSheet", mapOf(
                                            "src" to source.sourceId, "reason" to again.reason,
                                        ))
                                        message = "刷新二维码失败：${again.reason}"
                                    }
                                }
                            }
                            else -> {
                                if (lastState != "Pending" || polls % 5 == 0) {
                                    AppLog.state(opTag, "扫码等待", "LoginSheet", mapOf(
                                        "src" to source.sourceId, "polls" to polls,
                                    ))
                                }
                                lastState = "Pending"
                            }
                        }
                        is OnlineResult.Error -> {
                            if (lastState != "Error") {
                                AppLog.state(opTag, "扫码轮询出错", "LoginSheet", mapOf(
                                    "src" to source.sourceId, "polls" to polls, "reason" to check.reason,
                                ))
                            }
                            lastState = "Error"
                        }
                    }
                }
            }
            is OnlineResult.Error -> {
                AppLog.state(opTag, "二维码获取失败", "LoginSheet", mapOf(
                    "src" to source.sourceId, "reason" to r.reason,
                ))
                message = "二维码获取失败：${r.reason}"
            }
        }
    }

    // [V156·弹窗App风格+解决遮挡] ModalBottomSheet 改 Independent Dialog(SmartisanModal)，
    // 顺带根治登录浮层被小播放栏盖住；Button 改 App 现成 SmartisanDialogButton。
    com.smartisan.music.ui.components.SmartisanModal(
        onDismiss = onDismiss,
        modifier = Modifier.fillMaxWidth(),
        bottom = true,
    ) {
        com.smartisan.music.ui.components.SmartisanMenuTitleBar(
            title = "登录 ${source.displayName}",
            onDismiss = onDismiss,
        )
        Column(
            Modifier.fillMaxWidth()
                // [V176·圆角根治] 标题栏左右上角圆、下缘直角；内容用直角白卡衔接，
                // 不再是四角圆角的 shape_background（会在左右上角冒圆角、与标题栏断层）。
                .cardTextureMonet(R.drawable.revone_global_dialog_message_background)
                .padding(horizontal = dimensionResource(R.dimen.menu_dialog_horizontal_distance))
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (Capability.LOGIN_QR in source.capabilities &&
                Capability.LOGIN_COOKIE in source.capabilities
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // [V173·登录页崩溃修复] 登录方式切换按钮：专用中性背景 + 专用文字色。
                    // 原写法把 btn_text_color_selector（ColorStateList）当 background drawable，
                    // AppCompatResources.getDrawable 解析 <selector> 时 <item> 无 drawable 属性 →
                    // 首帧组合抛 XmlPullParserException 闪退（用户实测 1.5.2 点登录必崩）。
                    com.smartisan.music.ui.components.SmartisanDialogButton(
                        "扫码登录",
                        { mode = "qr" },
                        Modifier.weight(1f),
                        enabled = mode != "qr",
                        backgroundRes = R.drawable.online_login_mode_bg_selector,
                        textColorRes = R.color.online_login_mode_text_selector,
                    )
                    com.smartisan.music.ui.components.SmartisanDialogButton(
                        "Cookie 登录",
                        { mode = "cookie" },
                        Modifier.weight(1f),
                        enabled = mode != "cookie",
                        backgroundRes = R.drawable.online_login_mode_bg_selector,
                        textColorRes = R.color.online_login_mode_text_selector,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
            if (mode == "qr") {
                qrBitmap?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "登录二维码",
                        modifier = Modifier.size(200.dp),
                    )
                } ?: Box(Modifier.size(200.dp))
            } else {
                BasicTextField(
                    value = cookieText,
                    onValueChange = { cookieText = it },
                    modifier = Modifier.fillMaxWidth().height(100.dp)
                        .padding(8.dp),
                    textStyle = TextStyle(
                        color = colorResource(R.color.setting_item_text_colorlist),
                        fontSize = 14.sp,
                    ),
                    decorationBox = { inner ->
                        androidx.compose.material3.Surface(shape = RoundedCornerShape(4.dp)) {
                            Box(Modifier.padding(8.dp)) {
                                inner()
                                if (cookieText.isEmpty()) {
                                    BasicText(
                                        "粘贴网页版完整 Cookie",
                                        style = TextStyle(
                                            color = colorResource(R.color.setting_item_summary_text_color),
                                            fontSize = 14.sp,
                                        ),
                                    )
                                }
                            }
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                com.smartisan.music.ui.components.SmartisanDialogButton(
                    "登录",
                    {
                        scope.launch {
                            message = "登录中…"
                            when (val r = source.loginCookie(cookieText.trim())) {
                                is OnlineResult.Success -> onLoggedIn(r.data)
                                is OnlineResult.Error -> message = "登录失败：${r.reason}"
                            }
                        }
                    },
                    Modifier.fillMaxWidth(),
                )
            }
            if (message.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                BasicText(
                    message,
                    style = TextStyle(
                        color = colorResource(R.color.setting_item_summary_text_color),
                        fontSize = 13.sp,
                        platformStyle = PlatformTextStyle(includeFontPadding = true),
                    ),
                )
            }
        }
    }
}

private fun generateQr(content: String, size: Int = 512): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size) {
        bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
    }
    bmp
}.getOrNull()

/** [在线音乐] 歌单/收藏夹歌曲列表 + 全队列播放。 */
@Composable
internal fun CollectionPage(
    source: OnlineSource?,
    collection: OnlineCollection,
    onBack: () -> Unit,
    onSwitchCollection: ((OnlineCollection) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val controller = LocalPlaybackController.current
    var tracks by remember { mutableStateOf<List<OnlineTrack>>(emptyList()) }
    var message by remember { mutableStateOf("加载中…") }
    var manageTrack by remember { mutableStateOf<OnlineTrack?>(null) }
    var playMode by remember { mutableStateOf(com.smartisan.music.online.OnlinePlaybackBridge.PlayMode.SEQUENTIAL) }
    var siblings by remember { mutableStateOf<List<OnlineCollection>>(emptyList()) }
    // [V152·分页] 上拉加载更多，解决"默认夹几万首只显示 20 首"
    var page by remember { mutableStateOf(0) }
    var hasMore by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(collection.id) {
        if (source == null) { message = "平台不可用"; return@LaunchedEffect }
        page = 0
        hasMore = false
        loading = true
        when (val r = source.collectionTracks(collection.id, 0, "")) {
            is OnlineResult.Success -> {
                tracks = r.data.items
                hasMore = r.data.hasMore
                message = if (tracks.isEmpty()) "该收藏夹为空" else ""
            }
            is OnlineResult.Error -> message = "加载失败：${r.reason}"
        }
        loading = false
        // 底部固定切换栏：同一平台的其它收藏夹/歌单（登录态下）
        if (Capability.PLAYLISTS in source.capabilities) {
            when (val r = source.playlists(0)) {
                is OnlineResult.Success -> siblings = r.data.items
                is OnlineResult.Error -> Unit
            }
        }
    }

    fun loadNextPage() {
        if (loading || !hasMore || source == null) return
        loading = true
        val next = page + 1
        scope.launch {
            when (val r = source.collectionTracks(collection.id, next, "")) {
                is OnlineResult.Success -> {
                    if (r.data.items.isNotEmpty()) {
                        val existing = tracks.map { it.id }.toSet()
                        tracks = tracks + r.data.items.filterNot { it.id in existing }
                        page = next
                    }
                    hasMore = r.data.hasMore && r.data.items.isNotEmpty()
                }
                else -> Unit
            }
            loading = false
        }
    }

    Column(Modifier.fillMaxWidth()) {
        OnlineTitleBar(title = collection.title, onBack = onBack)
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(
                        horizontal = dimensionResource(R.dimen.list_item_left_right_margin),
                        vertical = 8.dp,
                    ),
                ) {
                    com.smartisan.music.ui.components.SmartisanDialogButton(
                        "播放全部（${tracks.size} 首 · ${playMode.label}）",
                        {
                            if (source != null && tracks.isNotEmpty()) {
                                scope.launch {
                                    message = when (val r = playTracks(tracks, source, context, controller, mode = playMode)) {
                                        is OnlineResult.Success -> "已开始播放 ${r.data} 首（${playMode.label}）"
                                        is OnlineResult.Error -> "播放失败：${r.reason}"
                                    }
                                }
                            }
                        },
                        Modifier.fillMaxWidth(),
                    )
                }
            }
            // [1.4.46·播放模式] 顺序/随机/单曲/循环 四选一 chips
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.list_item_left_right_margin)),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.smartisan.music.online.OnlinePlaybackBridge.PlayMode.entries.forEach { mode ->
                        OnlineChoiceChip(
                            label = mode.label,
                            selected = mode == playMode,
                            onClick = { playMode = mode },
                        )
                    }
                }
            }
            itemsIndexed(tracks) { index, track ->
                OnlineTextRow(
                    title = "${index + 1}. ${track.title}",
                    subtitle = track.artist,
                    actionIconRes = if (source != null && Capability.COLLECTION_MANAGE in source.capabilities)
                        R.drawable.btn_favorite_add_selector else null,
                    onAction = { manageTrack = track },
                    onClick = {
                        if (source != null) {
                            scope.launch {
                                val rest = tracks.drop(index + 1)
                                message = when (val r = playTracks(listOf(track) + rest, source, context, controller, mode = playMode)) {
                                    is OnlineResult.Success -> "正在播放：${track.title}"
                                    is OnlineResult.Error -> "播放失败：${r.reason}"
                                }
                            }
                        }
                    },
                )
            }
            // [V152] 上拉加载更多
            if (hasMore) {
                item {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        LaunchedEffect(Unit) { loadNextPage() }
                        BasicText(
                            if (loading) "加载中…" else "上拉加载更多",
                            style = TextStyle(fontSize = 12.sp, color = androidx.compose.ui.res.colorResource(R.color.setting_item_summary_text_color)),
                        )
                    }
                }
            }
            if (message.isNotEmpty()) item { OnlineHintText(message) }
        }
        // [1.4.46·底栏固定项] 本平台收藏夹/歌单切换栏，点选即切换该夹内容
        if (siblings.size > 1 && onSwitchCollection != null) {
            androidx.compose.foundation.lazy.LazyRow(
                Modifier.fillMaxWidth().padding(horizontal = dimensionResource(R.dimen.list_item_left_right_margin), vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(siblings) { _, col ->
                    OnlineChoiceChip(
                        label = col.title,
                        selected = col.id == collection.id,
                        onClick = { if (col.id != collection.id) onSwitchCollection(col) },
                    )
                }
            }
        }
    }

    val activeSource = source
    if (manageTrack != null && activeSource != null) {
        FavoriteManagerSheet(
            source = activeSource,
            track = manageTrack!!,
            onDismiss = { manageTrack = null },
            onDone = { msg -> message = msg },
        )
    }
}
