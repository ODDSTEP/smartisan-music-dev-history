@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.smartisan.music.ui.components

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import com.smartisan.music.R
import com.smartisan.music.ui.library.cardTextureMonet
import com.smartisan.music.data.tags.LyricsOverrideStore
import com.smartisan.music.data.tags.SongTagEditor
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.playback.LocalAudioLibrary
import com.smartisan.music.playback.NowPlayingLyricsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [V165] 歌词设置弹层：为本首歌挂载歌词（应用内覆盖层，不改文件）或嵌入歌词到文件本体
 * （jaudiotagger 写 LYRICS 字段，换任何播放器都能读）。
 *
 * 全部复用现成组件：SmartisanAnimatedSheet / SmartisanMenuTitleBar / SmartisanDialogButton /
 * SmartisanDeleteConfirmation / TagEditField 的 search_field 输入框样式，不另造 UI。
 */
@Composable
internal fun LyricsManageOverlay(
    visible: Boolean,
    item: MediaItem?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var retained by remember { mutableStateOf(item) }
    LaunchedEffect(visible, item) { if (visible) retained = item }
    val track = if (visible) item else retained
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var lyricsText by remember { mutableStateOf("") }
    var resolvedPath by remember { mutableStateOf<String?>(null) }
    var resolvedUri by remember { mutableStateOf<Uri?>(null) }
    var sourceLabel by remember { mutableStateOf("") }
    var mounted by remember { mutableStateOf(false) }
    var hintText by remember { mutableStateOf<String?>(null) }
    var hintIsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pendingEmbedAfterGrant by remember { mutableStateOf(false) }
    var showEmbedConfirm by remember { mutableStateOf(false) }
    var showRemoveConfirm by remember { mutableStateOf(false) }

    val mediaId = track?.mediaId
    val stableKey = track?.mediaMetadata?.extras?.getString(LocalAudioLibrary.StableKeyExtraKey)
    val uriString = track?.localConfiguration?.uri?.toString()

    // 打开时读取来源：挂载歌词 > 文件内嵌歌词 > 空
    LaunchedEffect(visible, mediaId) {
        if (!visible || mediaId.isNullOrBlank()) return@LaunchedEffect
        hintText = null
        hintIsError = false
        busy = false
        resolvedPath = null
        resolvedUri = null
        val loaded =
            withContext(Dispatchers.IO) {
                val resolved = SongTagEditor.resolve(context, mediaId)
                val path = resolved?.second
                val mountedText =
                    LyricsOverrideStore.get(
                        context,
                        mediaId = mediaId,
                        stableKey = stableKey,
                        uri = uriString,
                    )
                val embeddedText = path?.let { SongTagEditor.loadLyrics(it) }
                Triple(resolved, mountedText, embeddedText)
            }
        resolvedUri = loaded.first?.first
        resolvedPath = loaded.first?.second
        val mountedText = loaded.second
        val embeddedText = loaded.third
        if (!mountedText.isNullOrBlank()) {
            lyricsText = mountedText
            mounted = true
            sourceLabel = context.getString(R.string.lyrics_manage_source_mounted)
        } else if (!embeddedText.isNullOrBlank()) {
            lyricsText = embeddedText
            mounted = false
            sourceLabel = context.getString(R.string.lyrics_manage_source_embedded)
        } else {
            lyricsText = ""
            mounted = false
            sourceLabel = context.getString(R.string.lyrics_manage_source_none)
        }
    }

    // SAF 选歌词文件：读 .lrc/.txt 文本
    val chooseLyricsLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val text =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                input.readBytes().toString(Charsets.UTF_8)
                            }
                        }.getOrNull()
                    }
                if (text.isNullOrBlank()) {
                    hintIsError = true
                    hintText = context.getString(R.string.lyrics_manage_read_file_failed)
                } else {
                    lyricsText = text
                    hintIsError = false
                    hintText = null
                }
            }
        }

    // 写权限 launcher（嵌入文件用）：授权后真正写回
    val writeRequestLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK && pendingEmbedAfterGrant) {
                pendingEmbedAfterGrant = false
                embedLyrics(
                    scope = scope,
                    context = context,
                    path = resolvedPath,
                    mediaId = mediaId,
                    stableKey = stableKey,
                    uriString = uriString,
                    text = lyricsText,
                    onBusy = { busy = it },
                    onResult = { ok, msg ->
                        hintIsError = !ok
                        hintText = msg
                        if (ok) onDismiss()
                    },
                )
            } else {
                pendingEmbedAfterGrant = false
            }
        }
    val legacyWritePermissionLauncher =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted && pendingEmbedAfterGrant) {
                pendingEmbedAfterGrant = false
                embedLyrics(
                    scope = scope,
                    context = context,
                    path = resolvedPath,
                    mediaId = mediaId,
                    stableKey = stableKey,
                    uriString = uriString,
                    text = lyricsText,
                    onBusy = { busy = it },
                    onResult = { ok, msg ->
                        hintIsError = !ok
                        hintText = msg
                        if (ok) onDismiss()
                    },
                )
            } else {
                pendingEmbedAfterGrant = false
            }
        }

    fun requestEmbedWithGrant() {
        val path = resolvedPath ?: return
        if (SongTagEditor.needsInAppOnly(path.substringAfterLast('/', path))) {
            hintIsError = true
            hintText = context.getString(R.string.lyrics_manage_unsupported)
            return
        }
        val isFileBackfill = mediaId?.let { it.toLongOrNull() == null } == true
        if (android.os.Build.VERSION.SDK_INT >= 29 && !isFileBackfill) {
            val uri = resolvedUri ?: run {
                embedLyrics(
                    scope, context, path, mediaId, stableKey, uriString, lyricsText,
                    { busy = it },
                    { ok, msg -> hintIsError = !ok; hintText = msg; if (ok) onDismiss() },
                )
                return
            }
            pendingEmbedAfterGrant = true
            runCatching {
                val pender =
                    android.provider.MediaStore.createWriteRequest(
                        context.contentResolver,
                        listOf(uri),
                    )
                writeRequestLauncher.launch(
                    androidx.activity.result.IntentSenderRequest.Builder(pender.intentSender).build()
                )
            }.onFailure {
                pendingEmbedAfterGrant = false
                hintIsError = true
                hintText = context.getString(R.string.lyrics_manage_failed, it.message ?: "—")
            }
        } else {
            embedLyrics(
                scope, context, path, mediaId, stableKey, uriString, lyricsText,
                { busy = it },
                { ok, msg -> hintIsError = !ok; hintText = msg; if (ok) onDismiss() },
            )
        }
    }

    SmartisanAnimatedSheet(
        visible,
        onDismiss,
        scrim = colorResource(R.color.transparent_black),
        hiddenPanelAlpha = 0.92f,
    ) {
        SmartisanMenuTitleBar(stringResource(R.string.lyrics_manage_title), onDismiss)
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .cardTextureMonet(R.drawable.revone_global_dialog_shape_background)
                .padding(horizontal = dimensionResource(R.dimen.menu_dialog_horizontal_distance))
                .padding(top = 10.dp, bottom = 18.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // 当前来源
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    stringResource(R.string.lyrics_manage_source),
                    Modifier.width(92.dp),
                    style =
                        TextStyle(
                            color = colorResource(R.color.playing_subtitle_text),
                            fontSize = 12.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
                        ),
                )
                BasicText(
                    sourceLabel,
                    Modifier.weight(1f),
                    style =
                        TextStyle(
                            color = colorResource(R.color.playing_subtitle_text),
                            fontSize = 12.sp,
                        ),
                )
            }
            Spacer(Modifier.height(10.dp))
            // [V172] 选择操作菜单已去掉「歌词」按键，这里提示用户改用唱盘切换歌词
            BasicText(
                stringResource(R.string.lyrics_manage_tap_disc_hint),
                Modifier.fillMaxWidth(),
                style =
                    TextStyle(
                        color = colorResource(R.color.setting_item_summary_text_color),
                        fontSize = 11.sp,
                    ),
            )
            Spacer(Modifier.height(10.dp))
            // 选择歌词文件
            SmartisanDialogButton(
                stringResource(R.string.lyrics_manage_import),
                { chooseLyricsLauncher.launch("*/*") },
                Modifier.fillMaxWidth().height(40.dp),
                enabled = !busy,
                backgroundRes = R.drawable.search_field,
                textColorRes = R.color.playing_subtitle_text,
            )
            Spacer(Modifier.height(6.dp))
            // 歌词文本编辑框（复用 search_field 背景）
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 140.dp, max = 260.dp)
                    .smartisanPainterBackground(
                        rememberSmartisanDrawablePainter(R.drawable.search_field)
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = lyricsText,
                    onValueChange = { lyricsText = it },
                    textStyle =
                        TextStyle(
                            color = colorResource(R.color.playing_subtitle_text),
                            fontSize = 13.sp,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (lyricsText.isEmpty()) {
                            Text(
                                stringResource(R.string.lyrics_manage_import_hint),
                                style =
                                    TextStyle(
                                        color = colorResource(R.color.add_nav_text_color),
                                        fontSize = 12.sp,
                                    ),
                            )
                        }
                        inner()
                    },
                )
            }
            Spacer(Modifier.height(10.dp))
            // 挂载到本应用
            SmartisanDialogButton(
                stringResource(R.string.lyrics_manage_mount),
                {
                    if (lyricsText.isBlank()) {
                        hintIsError = true
                        hintText = context.getString(R.string.lyrics_manage_no_text)
                    } else {
                        mountLyrics(
                            context = context,
                            mediaId = mediaId,
                            stableKey = stableKey,
                            uriString = uriString,
                            text = lyricsText,
                            track = track,
                            onResult = { ok, msg ->
                                hintIsError = !ok
                                hintText = msg
                                if (ok) {
                                    mounted = true
                                    sourceLabel =
                                        context.getString(R.string.lyrics_manage_source_mounted)
                                }
                            },
                        )
                    }
                },
                Modifier.fillMaxWidth().height(44.dp),
                enabled = !busy,
            )
            Spacer(Modifier.height(8.dp))
            // 嵌入到文件
            SmartisanDialogButton(
                stringResource(R.string.lyrics_manage_embed),
                {
                    if (lyricsText.isBlank()) {
                        hintIsError = true
                        hintText = context.getString(R.string.lyrics_manage_no_text)
                    } else {
                        showEmbedConfirm = true
                    }
                },
                Modifier.fillMaxWidth().height(44.dp),
                enabled = !busy,
                backgroundRes = R.drawable.search_field,
                textColorRes = R.color.playing_subtitle_text,
            )
            if (mounted) {
                Spacer(Modifier.height(8.dp))
                SmartisanDialogButton(
                    stringResource(R.string.lyrics_manage_remove),
                    { showRemoveConfirm = true },
                    Modifier.fillMaxWidth().height(44.dp),
                    enabled = !busy,
                    backgroundRes = R.drawable.search_field,
                    textColorRes = R.color.playing_red,
                )
            }
            if (hintText != null) {
                BasicText(
                    hintText!!,
                    Modifier.padding(top = 10.dp),
                    style =
                        TextStyle(
                            color =
                                if (hintIsError) colorResource(R.color.playing_red)
                                else colorResource(R.color.add_nav_text_color),
                            fontSize = 12.sp,
                        ),
                )
            }
        }
    }

    if (showEmbedConfirm) {
        SmartisanDeleteConfirmation(
            stringResource(R.string.lyrics_manage_embed_desc),
            { showEmbedConfirm = false },
            {
                showEmbedConfirm = false
                requestEmbedWithGrant()
            },
        )
    }
    if (showRemoveConfirm) {
        SmartisanDeleteConfirmation(
            stringResource(R.string.lyrics_manage_remove_confirm),
            { showRemoveConfirm = false },
            {
                showRemoveConfirm = false
                mountLyrics(
                    context = context,
                    mediaId = mediaId,
                    stableKey = stableKey,
                    uriString = uriString,
                    text = "",
                    track = track,
                    onResult = { ok, msg ->
                        hintIsError = !ok
                        hintText = msg
                        if (ok) {
                            mounted = false
                            lyricsText = ""
                            sourceLabel =
                                context.getString(R.string.lyrics_manage_source_none)
                        }
                    },
                )
            },
        )
    }
}

/** 挂载/移除歌词：写应用内覆盖层 + 让大播放页立即重载。 */
private fun mountLyrics(
    context: android.content.Context,
    mediaId: String?,
    stableKey: String?,
    uriString: String?,
    text: String,
    track: MediaItem?,
    onResult: (Boolean, String) -> Unit,
) {
    runCatching {
        LyricsOverrideStore.put(
            context.applicationContext,
            mediaId = mediaId,
            stableKey = stableKey,
            uri = uriString,
            lrcText = text,
        )
        track?.let { NowPlayingLyricsRepository.invalidate(it) }
        val msg =
            if (text.isBlank()) context.getString(R.string.lyrics_manage_removed_ok)
            else context.getString(R.string.lyrics_manage_mounted_ok)
        onResult(true, msg)
    }.onFailure {
        AppLog.w("Lyrics", "mount failed: ${it.message}")
        onResult(false, context.getString(R.string.lyrics_manage_failed, it.message ?: "—"))
    }
}

/** 嵌入歌词到文件本体 + 同步覆盖层 + 立即重载。 */
private fun embedLyrics(
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
    path: String?,
    mediaId: String?,
    stableKey: String?,
    uriString: String?,
    text: String,
    onBusy: (Boolean) -> Unit,
    onResult: (Boolean, String) -> Unit,
) {
    if (path.isNullOrBlank()) {
        onResult(false, context.getString(R.string.lyrics_manage_failed, "no path"))
        return
    }
    onBusy(true)
    scope.launch {
        val result =
            withContext(Dispatchers.IO) {
                SongTagEditor.writeLyrics(path, text)
            }
        if (result.isSuccess) {
            // 同时写覆盖层，保证即使文件内嵌歌词尚未被 Media3 重新探测到，也立即生效
            runCatching {
                LyricsOverrideStore.put(
                    context.applicationContext,
                    mediaId = mediaId,
                    stableKey = stableKey,
                    uri = uriString,
                    lrcText = text,
                )
            }
            runCatching {
                android.media.MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
            }
        }
        onBusy(false)
        result
            .onSuccess { onResult(true, context.getString(R.string.lyrics_manage_embed_ok)) }
            .onFailure {
                AppLog.w("Lyrics", "embed failed: ${it.message}")
                onResult(false, context.getString(R.string.lyrics_manage_failed, it.message ?: "—"))
            }
    }
}
