package com.smartisan.music.online

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

/**
 * [V172·在线曲目与本地歌单同列表] 在线曲目的元数据缓存。
 *
 * 本地播放列表 / 「我喜欢的歌曲」只存 mediaId，解析曲目靠本地音频库。
 * 在线曲目加入了歌单后，本地库里没有它，必须在这里留一份可重建的元数据快照，
 * 歌单详情/我喜欢页才能把它显示成一行、并在点击时走在线取流播放。
 * 用 DataStore + JSON（数据量小、无需 Room 迁移，重启后仍在）。
 */
object OnlineTrackCache {
    private val Context.store by preferencesDataStore("online_track_cache")
    private val KEY = stringPreferencesKey("tracks_v1")

    fun observeAll(context: Context): Flow<Map<String, OnlineTrack>> =
        context.store.data.map { prefs -> parse(prefs[KEY]) }

    suspend fun upsert(context: Context, track: OnlineTrack) {
        context.store.edit { prefs ->
            val map = parse(prefs[KEY]).toMutableMap()
            map[OnlinePlaybackBridge.onlineMediaId(track)] = track
            prefs[KEY] = serialize(map)
        }
    }

    suspend fun remove(context: Context, mediaId: String) {
        context.store.edit { prefs ->
            val map = parse(prefs[KEY]).toMutableMap()
            map.remove(mediaId)
            prefs[KEY] = serialize(map)
        }
    }

    private fun parse(raw: String?): Map<String, OnlineTrack> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            val result = mutableMapOf<String, OnlineTrack>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val sourceId = o.optString("sourceId")
                if (id.isEmpty() || sourceId.isEmpty()) continue
                val track =
                    OnlineTrack(
                        id = id,
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        artworkUrl = o.optString("cover").takeIf { it.startsWith("http") },
                        durationMs = o.optLong("durationMs"),
                        sourceId = sourceId,
                        artistId = o.optString("artistId"),
                    )
                result[OnlinePlaybackBridge.onlineMediaId(track)] = track
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun serialize(map: Map<String, OnlineTrack>): String {
        val arr = JSONArray()
        map.values.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("artist", t.artist)
                    put("album", t.album)
                    put("cover", t.artworkUrl ?: "")
                    put("durationMs", t.durationMs)
                    put("sourceId", t.sourceId)
                    put("artistId", t.artistId)
                }
            )
        }
        return arr.toString()
    }
}
