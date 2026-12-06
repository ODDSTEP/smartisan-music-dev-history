package com.smartisan.music.online

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [V173] 收藏夹操作历史（持久化 + 一键撤销）。
 *
 * 记录三类可逆操作：改收藏夹信息、取消收藏、更改收藏夹。每条含执行前的旧值，
 * 撤销时用旧值调平台写接口恢复原状。持久化到 SharedPreferences（重启仍在），
 * 最多保留 [MaxRecords] 条，用户可在「编辑收藏夹」的历史面板里逐条撤销。
 */
object FavoriteHistoryStore {
    private const val PrefName = "favorite_action_history"
    private const val KeyRecords = "records"
    private const val MaxRecords = 100

    const val TYPE_UPDATE_COLLECTION = "update_collection"
    const val TYPE_UNFAVORITE = "unfavorite"
    const val TYPE_FAVORITE = "favorite" // 加入收藏夹（撤销=从该夹移除）
    const val TYPE_MOVE = "move"

    data class Record(
        val id: Long,
        val type: String,
        val sourceId: String,
        val timeMs: Long,
        val collectionId: String,
        val collectionTitle: String,
        val trackId: String,
        val trackTitle: String,
        // update_collection 旧值
        val oldTitle: String,
        val oldIntro: String,
        val oldPrivacy: Int,
        // move 旧值
        val oldCollectionId: String,
        val oldCollectionTitle: String,
        val undone: Boolean,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id); put("type", type); put("sourceId", sourceId); put("timeMs", timeMs)
            put("collectionId", collectionId); put("collectionTitle", collectionTitle)
            put("trackId", trackId); put("trackTitle", trackTitle)
            put("oldTitle", oldTitle); put("oldIntro", oldIntro); put("oldPrivacy", oldPrivacy)
            put("oldCollectionId", oldCollectionId); put("oldCollectionTitle", oldCollectionTitle)
            put("undone", undone)
        }

        companion object {
            fun fromJson(o: JSONObject): Record = Record(
                id = o.optLong("id"), type = o.optString("type"),
                sourceId = o.optString("sourceId"), timeMs = o.optLong("timeMs"),
                collectionId = o.optString("collectionId"), collectionTitle = o.optString("collectionTitle"),
                trackId = o.optString("trackId"), trackTitle = o.optString("trackTitle"),
                oldTitle = o.optString("oldTitle"), oldIntro = o.optString("oldIntro"),
                oldPrivacy = o.optInt("oldPrivacy", 1),
                oldCollectionId = o.optString("oldCollectionId"), oldCollectionTitle = o.optString("oldCollectionTitle"),
                undone = o.optBoolean("undone"),
            )
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PrefName, Context.MODE_PRIVATE)

    fun all(context: Context): List<Record> {
        val raw = prefs(context).getString(KeyRecords, null) ?: return emptyList()
        return runCatching<List<Record>> {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { Record.fromJson(arr.getJSONObject(it)) }
                .sortedByDescending { it.timeMs }
        }.getOrDefault(emptyList<Record>())
    }

    fun add(context: Context, record: Record) {
        val list = all(context).toMutableList()
        list.add(0, record)
        val arr = JSONArray()
        list.take(MaxRecords).forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(KeyRecords, arr.toString()).apply()
    }

    fun markUndone(context: Context, id: Long) {
        val arr = JSONArray()
        all(context).forEach { arr.put(if (it.id == id) it.copy(undone = true).toJson() else it.toJson()) }
        prefs(context).edit().putString(KeyRecords, arr.toString()).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KeyRecords).apply()
    }
}
