package com.smartisan.music.online

/**
 * [在线音乐] 平台适配器统一契约。
 *
 * 原生平台（B站/网易云）与各 Lua 插件都实现此接口；UI 与播放层只依赖它。
 * 每个方法返回 [OnlineResult]，网络/解析异常在适配器内部转成 Error，不抛出。
 *
 * 能力差别用 [capabilities] 声明——UI 按能力显示入口（如不支持扫码就不显示扫码）。
 */
interface OnlineSource {
    val sourceId: String
    val displayName: String
    val capabilities: Set<Capability>

    enum class Capability {
        SEARCH,
        LOGIN_QR,
        LOGIN_COOKIE,
        PLAYLISTS,      // 收藏夹列表（用户要在多个收藏夹间选择）
        FAVORITES,      // "我喜欢的"
        LYRICS,
        ARTISTS,
        RECOMMEND,
        COLLECTION_MANAGE,  // 选夹/换夹/取消指定夹（写操作）
        COLLECTION_SORT,    // [1.4.47] 收藏夹内曲目排序（mtime/view/pubtime）
        COLLECTION_EDIT,    // [1.4.47] 编辑收藏夹信息（标题/简介/公开私密）
    }

    suspend fun loginState(): OnlineResult<LoginState>
    suspend fun logout()

    /** Cookie 登录（能力含 LOGIN_COOKIE 时可用）。 */
    suspend fun loginCookie(cookie: String): OnlineResult<LoginState>

    /** 扫码登录（能力含 LOGIN_QR 时可用）。 */
    suspend fun qrKey(): OnlineResult<QrSession>
    suspend fun qrCheck(key: String): OnlineResult<QrCheckResult>

    suspend fun search(query: String, page: Int = 0): OnlineResult<OnlineSearchResult>

    /** 当前登录用户的全部收藏夹/歌单——支持"选别的收藏夹"。 */
    suspend fun playlists(page: Int = 0): OnlineResult<PageResult<OnlineCollection>>
    suspend fun collectionTracks(
        collectionId: String,
        page: Int = 0,
        /** [V152] 夹内搜索关键字（只在该在线收藏夹内过滤，不碰本地库）；空=不过滤。 */
        keyword: String = "",
    ): OnlineResult<PageResult<OnlineTrack>>

    suspend fun favorites(page: Int = 0): OnlineResult<PageResult<OnlineTrack>>

    /** 现取播放直链（带时效签名/Referer），每次播放前调用。 */
    /**
     * 取可播流。quality 为下载品质档（0=最高可用 1=高 2=中 3=省空间，见 DownloadQualityStore）；
     * 播放调用不传（默认 0=最高），下载按用户设置传入以选择合适码率。各平台实现可忽略该参数。
     */
    suspend fun stream(track: OnlineTrack, quality: Int = 0): OnlineResult<OnlineTrack>

    suspend fun lyrics(track: OnlineTrack): OnlineResult<List<String>>

    /**
     * 收藏夹写操作（能力含 COLLECTION_MANAGE 时可用）。默认实现=不支持，避免破坏其它适配器。
     * 查询曲目当前在哪些收藏夹——选夹弹窗据此勾选。
     */
    suspend fun favoriteState(track: OnlineTrack): OnlineResult<FavoriteState> =
        OnlineResult.Error("该平台不支持收藏夹管理")

    /** 批量加入/移出收藏夹。[addIds]/[delIds] 为收藏夹 media_id。 */
    suspend fun setFavorite(
        track: OnlineTrack,
        addIds: List<String>,
        delIds: List<String>,
    ): OnlineResult<Unit> = OnlineResult.Error("该平台不支持收藏夹管理")

    /** 把曲目从源收藏夹移到目标收藏夹。 */
    suspend fun moveFavorite(
        track: OnlineTrack,
        srcCollectionId: String,
        dstCollectionId: String,
    ): OnlineResult<Unit> = OnlineResult.Error("该平台不支持收藏夹管理")

    /** 历史上报：播放开始/续播时把该曲目计入平台历史。默认=不支持。 */
    suspend fun reportHistory(track: OnlineTrack): OnlineResult<Unit> = OnlineResult.Success(Unit)

    /** [V172] 点赞状态查询（B站=点赞/取消赞）。默认=不支持。 */
    suspend fun likeState(track: OnlineTrack): OnlineResult<Boolean> =
        OnlineResult.Error("该平台不支持点赞")

    /** [V172] 点赞 / 取消点赞。默认=不支持。 */
    suspend fun setLike(track: OnlineTrack, liked: Boolean): OnlineResult<Unit> =
        OnlineResult.Error("该平台不支持点赞")

    /** 播放进度心跳（秒）。播放中周期性调用，暂停后由调用方停止。默认=空操作。 */
    suspend fun reportProgress(track: OnlineTrack, playedSeconds: Int): OnlineResult<Unit> =
        OnlineResult.Success(Unit)

    /**
     * [V174·查看UP主] 解析曲目的发布者账号（mid + 名字）。
     * 收藏夹列表接口通常不带 UP 主信息，默认实现只能返回曲目自带的字段；
     * 支持反查的平台（B站）重写它，用 bvid 调详情接口补出 mid，供跳转主页使用。
     * 返回 Pair(mid, name)，任一可为空，由 UI 决定跳转/兜底。
     */
    suspend fun resolveUploader(track: OnlineTrack): OnlineResult<Pair<String, String>> =
        OnlineResult.Success(track.artistId to track.artist)

    // ---- [1.4.47·收藏夹列表页] 收藏夹排序/编辑（参考 PiliPlus，默认=不支持，避免破坏插件源） ----

    /**
     * 收藏夹内曲目排序方式（PiliPlus sortFav：mtime=最近收藏/view=最多播放/pubtime=最近投稿）。
     * 默认=不支持，UI 据此决定是否显示排序栏。
     */
    suspend fun sortCollectionTracks(
        collectionId: String,
        order: String,
    ): OnlineResult<Unit> = OnlineResult.Error("该平台不支持收藏夹排序")

    /** 重命名/编辑收藏夹信息（PiliPlus editFolder：title/intro/privacy[0私密|1公开]）。 */
    suspend fun updateCollection(
        collectionId: String,
        title: String,
        intro: String,
        privacy: Int,
    ): OnlineResult<Unit> = OnlineResult.Error("该平台不支持编辑收藏夹")

    /**
     * [1.4.47] 收藏夹列表的排序偏好（PiliPlus sortFavFolder：folder/sort {sort,csrf}，无 media_id）。
     * 与 [sortCollectionTracks]（夹内曲目排序）不同，这是对账号下收藏夹的排序偏好。
     */
    suspend fun sortCollectionsList(order: String): OnlineResult<Unit> =
        OnlineResult.Error("该平台不支持收藏夹列表排序")
}
