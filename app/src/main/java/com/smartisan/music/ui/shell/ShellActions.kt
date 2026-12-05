package com.smartisan.music.ui.shell

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import com.smartisan.music.ExternalAudioLaunchRequest
import com.smartisan.music.ShortcutDestinationRequest
import com.smartisan.music.R
import com.smartisan.music.data.favorite.FavoriteSongsRepository
import com.smartisan.music.data.library.LibraryExclusions
import com.smartisan.music.data.library.LibraryExclusionsStore
import com.smartisan.music.data.library.normalizedDirectoryKey
import com.smartisan.music.data.playlist.PlaylistCreateResult
import com.smartisan.music.data.playlist.PlaylistRepository
import com.smartisan.music.data.settings.ArtistSettings
import com.smartisan.music.data.settings.FileScanSettings
import com.smartisan.music.data.settings.FileScanSettingsStore
import com.smartisan.music.data.settings.isHiddenByFileScan
import com.smartisan.music.data.settings.ArtistSettingsStore
import com.smartisan.music.data.settings.LibraryDisplaySettings
import com.smartisan.music.data.settings.LibraryDisplaySettingsStore
import com.smartisan.music.data.settings.NavigationSettings
import com.smartisan.music.data.settings.NavigationSettingsStore
import com.smartisan.music.data.settings.PlaybackSettings
import com.smartisan.music.data.settings.PlaybackSettingsStore
import com.smartisan.music.data.settings.ThemeMode
import com.smartisan.music.data.settings.ThemeSettingsStore
import com.smartisan.music.data.settings.UiSettingsStore
import com.smartisan.music.data.settings.restoredDestination
import com.smartisan.music.isExternalAudioLaunchItem
import com.smartisan.music.platform.media.audioMediaItemUri
import com.smartisan.music.playback.LocalPlaybackController
import com.smartisan.music.playback.PlaybackIntentAudit
import com.smartisan.music.playback.ProvidePlaybackController
import com.smartisan.music.playback.artworkRequestKey
import com.smartisan.music.playback.await
import com.smartisan.music.playback.deduplicateQueueCandidates
import com.smartisan.music.playback.invalidateLibrary
import com.smartisan.music.playback.refreshLibrary
import com.smartisan.music.playback.removeMediaItemsByMediaIds
import com.smartisan.music.playback.updateQueuedTrackMetadata
import com.smartisan.music.playback.withPlaybackRating
import com.smartisan.music.resolveExternalAudioArtist
import android.provider.MediaStore
import com.smartisan.music.playback.LocalAudioLibrary
import com.smartisan.music.resolveExternalAudioMediaStoreIds
import com.smartisan.music.ui.library.libraryTexture
import com.smartisan.music.ui.playback.tryShareAudio
import java.util.Locale
import com.smartisan.music.ui.album.AlbumViewMode
import com.smartisan.music.ui.album.albumGroupingIdOf
import com.smartisan.music.ui.artist.ArtistTarget
import com.smartisan.music.ui.artist.ArtistTitleStack
import com.smartisan.music.ui.artist.artistNormalizedKey
import com.smartisan.music.ui.artist.parentTarget
import com.smartisan.music.ui.components.AudioOutputOverlay
import com.smartisan.music.ui.components.IconNameHintController
import com.smartisan.music.ui.components.IconNameHintLayer
import com.smartisan.music.ui.components.LocalIconHintController
import com.smartisan.music.ui.components.LocalIconNameHintEnabled
import com.smartisan.music.ui.components.MediaStoreDeleteItem
import com.smartisan.music.ui.components.TrackActionItem
import com.smartisan.music.ui.components.TrackActionsOverlay
import com.smartisan.music.ui.components.TrackInfoOverlay
import com.smartisan.music.ui.components.SavedTrackTags
import com.smartisan.music.ui.components.rememberMediaStoreDeleteCoordinator
import com.smartisan.music.ui.components.withSelection
import com.smartisan.music.ui.library.rememberLibraryMediaState
import com.smartisan.music.ui.navigation.MusicDestination
import com.smartisan.music.ui.playlist.PlaybackPlaylistPickerOverlay
import com.smartisan.music.ui.playlist.PlaylistNameDialogOverlay
import com.smartisan.music.ui.playlist.PlaylistNameDialogRequest
import com.smartisan.music.ui.search.SearchDrilldownTarget
import com.smartisan.music.ui.search.SearchOverlay
import com.smartisan.music.ui.shell.dialogs.SongDeleteConfirmOverlay
import com.smartisan.music.ui.shell.playback.PlaybackBar
import com.smartisan.music.ui.shell.playback.PlaybackBarSnapshot
import com.smartisan.music.ui.shell.playback.loadArtworkBitmap
import com.smartisan.music.ui.shell.playback.peekArtworkBitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.LocalDensity
import com.smartisan.music.ui.shell.playback.playbackBarSnapshot
import com.smartisan.music.ui.shell.playback.toExternalAudioMediaItem
import com.smartisan.music.ui.shell.tabs.MusicBottomBar
import com.smartisan.music.ui.shell.tabs.MusicTabContent
import com.smartisan.music.ui.shell.tabs.NavigationEditorOverlay
import com.smartisan.music.online.OnlineDockStore
import com.smartisan.music.online.OnlineDockTab
import com.smartisan.music.online.SourceRegistry
import com.smartisan.music.online.onlineDockTabOf
import com.smartisan.music.ui.shell.titlebar.MainTitleBar
import com.smartisan.music.ui.shell.titlebar.TitleBarShadow
import com.smartisan.music.ui.shell.titlebar.TitleBarTransition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class TrackActionSource {
    Library,
    Loved,
    Playlist,
}

internal fun List<MediaItem>.withRatingOverrides(
    ratingOverrides: Map<String, Int>
): List<MediaItem> {
    if (isEmpty() || ratingOverrides.isEmpty()) {
        return this
    }
    return map { item ->
        val score = ratingOverrides[item.mediaId] ?: return@map item
        item.withPlaybackRating(score)
    }
}
