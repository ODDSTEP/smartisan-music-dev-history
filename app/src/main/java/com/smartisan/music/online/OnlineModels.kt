package com.smartisan.music.online

/**
 * [在线音乐] 统一领域模型。
 *
 * 原生适配器（B站/网易云）与 Lua 插件都把这些模型作为共同货币，UI 层只认这些类型，
 * 不关心数据来自哪个平台。所有列表分页统一用 [PageResult]。
 */

/** 在线曲目。streamUrl 可为空——需调用 [OnlineSource.stream] 现取（直链常带时效签名+Referer）。 */
data class OnlineTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
    /** 平台标识（bilibili / netease / 插件 id），用于回调正确的 source。 */
    val sourceId: String,
    /** [V172] UP主/歌手在平台侧的用户 id（B站=mid）。用于「查看UP主」直接跳平台主页。 */
    val artistId: String = "",
    /** 可选：直接可播的 URL（已有稳定直链时填，省一次 stream 调用）。 */
    val streamUrl: String? = null,
    /** [V167] 备用流地址（B站 dash.audio[].backup_url 的其它 CDN 节点）。
     * 主节点 403/连接失败时 OnlineStreamCache 逐个切换，根治 mcdn:8082 不可达。 */
    val backupStreamUrls: List<String> = emptyList(),
    /** 播放该曲目需要的 HTTP 请求头（B站需要 Referer）。
     * 形如 ["Referer: https://www.bilibili.com", "User-Agent: ..."]。 */
    val headers: List<String> = emptyList(),
    /** [V169] 流 MIME（如 audio/mp4 / audio/flac）。用于判断能否直接交 Media3 流播：
     * m4a/mp4(AAC) 由 Media3 渐进式解析器直接吃 http 流；flac 容器保守走缓存下载路径。 */
    val streamMime: String = "",
)

/** 在线歌单/收藏夹/专辑（统一为"曲目集合"）。 */
data class OnlineCollection(
    val id: String,
    val title: String,
    val description: String = "",
    val artworkUrl: String? = null,
    val trackCount: Int = 0,
    val sourceId: String,
    /** 是否为"我喜欢的/默认收藏夹"这类规范集合，UI 可优先但用户能选其它。 */
    val isFavorite: Boolean = false,
    /** [V173] 可见范围：1=公开 0=私密（B站 privacy 口径）。用于编辑收藏夹撤销恢复原值。 */
    val privacy: Int = 1,
)

/**
 * 某曲目在当前用户各收藏夹中的收藏状态（用于"选夹/换夹/取消"弹窗）。
 * [inCollectionIds] 是已收藏该曲目的 media_id 列表。
 */
data class FavoriteState(
    val inCollectionIds: List<String> = emptyList(),
)

/** 在线歌手。 */
data class OnlineArtist(
    val id: String,
    val name: String,
    val artworkUrl: String? = null,
    val sourceId: String,
)

/** 搜索聚合结果。 */
data class OnlineSearchResult(
    val tracks: List<OnlineTrack> = emptyList(),
    val albums: List<OnlineCollection> = emptyList(),
    val artists: List<OnlineArtist> = emptyList(),
    val playlists: List<OnlineCollection> = emptyList(),
)

/** 统一分页结果。hasMore=false 时 UI 停止加载。 */
data class PageResult<T>(
    val items: List<T>,
    val hasMore: Boolean = false,
    val offset: Int = 0,
)

/** 登录状态。 */
data class LoginState(
    val loggedIn: Boolean,
    val nickname: String = "",
    val avatarUrl: String? = null,
)

/** 扫码登录会话（二维码内容 + 轮询 key）。 */
data class QrSession(
    val key: String,
    val qrUrl: String,
    /** 二维码展示用内容（可能是链接，扫码后 App 内确认）。 */
    val qrContent: String,
)

sealed class QrCheckResult {
    object Pending : QrCheckResult()
    object Expired : QrCheckResult()
    data class Success(val state: LoginState) : QrCheckResult()
    data class Error(val reason: String) : QrCheckResult()
}

/** 在线操作统一结果（网络错误集中到 Error，UI 只渲染文案）。 */
sealed class OnlineResult<out T> {
    data class Success<T>(val data: T) : OnlineResult<T>()
    data class Error(val reason: String) : OnlineResult<Nothing>()
}

inline fun <T, R> OnlineResult<T>.map(transform: (T) -> R): OnlineResult<R> =
    when (this) {
        is OnlineResult.Success -> OnlineResult.Success(transform(data))
        is OnlineResult.Error -> this
    }
