package com.smartisan.music.online

import android.content.Context

/**
 * [V173] 收藏夹操作撤销执行器：把 [FavoriteHistoryStore.Record] 的旧值回写平台，恢复原状。
 * 与历史面板共用；撤销成功后标记 undone，失败保留记录以便重试。
 */
object FavoriteUndoExecutor {
    suspend fun undo(context: Context, record: FavoriteHistoryStore.Record): OnlineResult<String> {
        if (record.undone) return OnlineResult.Error("该操作已撤销")
        val source = SourceRegistry.get(record.sourceId)
            ?: return OnlineResult.Error("平台未加载：${record.sourceId}")

        val result = when (record.type) {
            FavoriteHistoryStore.TYPE_UPDATE_COLLECTION ->
                source.updateCollection(record.collectionId, record.oldTitle, record.oldIntro, record.oldPrivacy)

            FavoriteHistoryStore.TYPE_UNFAVORITE -> {
                // 取消收藏的逆：把曲目加回原收藏夹
                val track = OnlineTrack(
                    id = record.trackId, title = record.trackTitle, artist = "",
                    sourceId = record.sourceId,
                )
                source.setFavorite(track, listOf(record.collectionId), emptyList())
            }

            FavoriteHistoryStore.TYPE_FAVORITE -> {
                // 加入收藏夹的逆：从该收藏夹移除
                val track = OnlineTrack(id = record.trackId, title = record.trackTitle, artist = "", sourceId = record.sourceId)
                source.setFavorite(track, emptyList(), listOf(record.collectionId))
            }

            FavoriteHistoryStore.TYPE_MOVE -> {
                // 更改收藏夹的逆：从当前夹移回原夹
                val track = OnlineTrack(
                    id = record.trackId, title = record.trackTitle, artist = "",
                    sourceId = record.sourceId,
                )
                source.moveFavorite(track, record.collectionId, record.oldCollectionId)
            }

            else -> return OnlineResult.Error("未知操作类型：${record.type}")
        }

        return when (result) {
            is OnlineResult.Success -> {
                FavoriteHistoryStore.markUndone(context, record.id)
                OnlineResult.Success("已撤销：${record.collectionTitle}${record.trackTitle}")
            }
            is OnlineResult.Error -> OnlineResult.Error("撤销失败：${result.reason}")
        }
    }

    fun describe(record: FavoriteHistoryStore.Record): String = when (record.type) {
        FavoriteHistoryStore.TYPE_UPDATE_COLLECTION ->
            "编辑收藏夹「${record.collectionTitle}」→ 标题「${record.oldTitle}」/隐私${if (record.oldPrivacy == 1) "公开" else "私密"}"
        FavoriteHistoryStore.TYPE_UNFAVORITE ->
            "取消收藏「${record.trackTitle}」（来自「${record.collectionTitle}」）"
        FavoriteHistoryStore.TYPE_FAVORITE ->
            "加入收藏「${record.trackTitle}」→「${record.collectionTitle}」"
        FavoriteHistoryStore.TYPE_MOVE ->
            "移动「${record.trackTitle}」→「${record.oldCollectionTitle}」"
        else -> record.type
    }
}
