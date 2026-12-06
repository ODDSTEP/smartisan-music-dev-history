package com.smartisan.music.ui.playback

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import com.smartisan.music.playback.PlaybackSleepTimerState

@Composable
internal fun PlaybackMoreActionOverlays(
    showMorePanel: Boolean,
    favoriteEnabled: Boolean,
    currentVisualPage: PlaybackVisualPage,
    scratchEnabled: Boolean,
    sleepTimerActive: Boolean,
    addToPlaylistEnabled: Boolean,
    shareEnabled: Boolean,
    showSleepTimerDialog: Boolean,
    sleepTimerState: PlaybackSleepTimerState,
    bottomInsetPx: Int,
    onAddToPlaylistClick: () -> Unit,
    onAudioOutputClick: () -> Unit,
    onFavoriteToggle: () -> Unit,
    onShareClick: () -> Unit,
    onSleepTimerClick: () -> Unit,
    onLyricsToggle: () -> Unit,
    // [V165] 本地曲目：打开歌词设置
    onLyricsManage: () -> Unit = {},
    onScratchToggle: () -> Unit,
    onDeleteClick: () -> Unit,
    onDismissMorePanel: () -> Unit,
    onSleepTimerDismiss: () -> Unit,
    onSleepTimerDurationSelected: (Long) -> Unit,
    // [V152·大播放页在线专用菜单]
    onlineMode: Boolean = false,
    onlineLiked: Boolean = false,
    onOnlineAddNext: () -> Unit = {},
    onOnlineChangeCollection: () -> Unit = {},
    onOnlineCancelFavorite: () -> Unit = {},
    onOnlineViewArtist: () -> Unit = {},
    onOnlineDownload: () -> Unit = {},
    onOnlineLikeToggle: () -> Unit = {},
) {
    PlaybackMoreActionsOverlay(
        visible = showMorePanel,
        favoriteEnabled = favoriteEnabled,
        visualPage = currentVisualPage,
        scratchEnabled = scratchEnabled,
        sleepTimerActive = sleepTimerActive,
        addToPlaylistEnabled = addToPlaylistEnabled,
        shareEnabled = shareEnabled,
        onlineMode = onlineMode,
        onlineLiked = onlineLiked,
        callbacks =
            PlaybackMoreActionCallbacks(
                onAddToPlaylistClick = onAddToPlaylistClick,
                onAudioOutputClick = onAudioOutputClick,
                onFavoriteToggle = onFavoriteToggle,
                onShareClick = onShareClick,
                onLyricsToggle = onLyricsToggle,
                onLyricsManage = onLyricsManage,
                onSleepTimerClick = onSleepTimerClick,
                onScratchToggle = onScratchToggle,
                onDeleteClick = onDeleteClick,
                onDismissRequest = onDismissMorePanel,
                onOnlineAddNext = onOnlineAddNext,
                onOnlineChangeCollection = onOnlineChangeCollection,
                onOnlineCancelFavorite = onOnlineCancelFavorite,
                onOnlineViewArtist = onOnlineViewArtist,
                onOnlineDownload = onOnlineDownload,
                onOnlineLikeToggle = onOnlineLikeToggle,
            ),
        modifier = Modifier.fillMaxSize().zIndex(8f),
    )

    PlaybackSleepTimerDialog(
        visible = showSleepTimerDialog,
        state = sleepTimerState,
        bottomInsetPx = bottomInsetPx,
        onDismissRequest = onSleepTimerDismiss,
        onDurationSelected = onSleepTimerDurationSelected,
        modifier = Modifier.fillMaxSize().zIndex(9f),
    )
}
