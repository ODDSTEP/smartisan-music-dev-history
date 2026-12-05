package com.smartisan.music.playback

import android.content.Context
import com.smartisan.music.data.library.LibraryIndexEntity
import com.smartisan.music.data.tags.SongTagEditor
import com.smartisan.music.diagnostics.AppLog

/**
 * [1.4.41·列表首次就对] 疑似错乱行的 title/artist 后台回填。
 *
 * 背景（用户 2026-11-30 反馈）：列表常把「歌手名识别成歌曲名、歌曲名识别成歌手名、专辑名识别错」，
 * 但「编辑歌曲信息」弹窗里三者都对（弹窗走 jaudiotagger 读文件内嵌标签，列表走 MediaStore 索引）。
 * 原因：列表用 MediaStore 索引（近零成本），MediaStore 对 WAV/DFF/APE/ALAC 等冷格式标签极脏，
 * 而 MetadataSanitizer 的启发式清洗只能覆盖「artist 未知 + title 形如甲-乙」这一种，
 * 遇到 MediaStore 把 title/artist 直接填反（artist 非占位）就无能为力。
 *
 * 本类让「首次就对」：曲库索引 reconcile 后，后台批量对【疑似错乱行】读文件内嵌标签，
 * 用文件真值回填 title/artist/album（[1.4.43] album 此前被丢弃——一诺千年歌名/歌手对了但专辑仍错，
 * 根因就是这里读了内嵌 album 却只 copy title/artist），写回索引并清内存缓存，下一次列表读取即
 * 显示正确值——用户不再需要手动进编辑弹窗点确定。
 *
 * 护栏：
 *  - 只处理 [MetadataSanitizer.needsFileTagBackfill] 命中的行，正常行一律不读、不覆盖；
 *  - 读出的文件标签也要过 [MetadataSanitizer.cleanFileTag]，不把另一份脏值救回来；
 *  - 单轮上限 [MaxFilesPerRun]（扫描期 I/O，与 R64/UnscannedTagBackfill 同口径）；
 *  - 只在后台线程（formatProbeExecutor）执行，单文件异常静默跳过，绝不阻塞曲库装载。
 */
internal object SuspiciousTagBackfill {

    private const val TAG = "MetaTagBackfill"
    private const val MaxFilesPerRun = 400

    /**
     * @param indexes 当前全部有效索引行
     * @param upsert 写回索引（与 R64 同一条 dao 通道）
     * @param onBackfilled [1.4.42] 每回填成功一行回调（调用方据此同步写 TagOverrideStore 覆盖层，
     *   让列表立即显示正确值，且不被 MediaStore 脏值在索引重建时冲掉）。
     *   第二参 [1.4.43] = 确由文件内嵌标签回填成功的可信 album；null 表示本行没有可信内嵌专辑，
     *   调用方**不要**用它覆盖 album（否则把 MediaStore 脏专辑固化进 override）。默认空实现保持兼容。
     * @return 本轮修改的行数（>0 时调用方应清内存缓存触发重载）
     */
    fun run(
        context: Context,
        indexes: List<LibraryIndexEntity>,
        upsert: (List<LibraryIndexEntity>) -> Unit,
        onBackfilled: (LibraryIndexEntity, String?) -> Unit = { _, _ -> },
    ): Int {
        // 补录行（f 前缀）由 UnscannedTagBackfill 全量回填，这里只处理 MediaStore 数字 id 行
        val candidates =
            indexes.filter { entity ->
                entity.mediaId.toLongOrNull() != null &&
                    MetadataSanitizer.needsFileTagBackfill(
                        entity.title,
                        entity.artist,
                        entity.album,
                    )
            }
        if (candidates.isEmpty()) return 0

        val updated = ArrayList<LibraryIndexEntity>()
        var scanned = 0
        for (entity in candidates) {
            if (scanned++ >= MaxFilesPerRun) break
            runCatching { backfillOne(context, entity) }
                .onSuccess { result ->
                    if (result != null) {
                        updated += result.entity
                        // [1.4.42/1.4.43] 同步写覆盖层：列表 toMediaItem 优先读 TagOverride，
                        // 这样即使 MediaStore 原值仍脏、索引重建按 matches() 用脏值覆盖，
                        // UI 也始终显示回填后的正确 title/artist/album（根治"改了跟没改一样"）。
                        // [1.4.43] 第二参只传确由内嵌标签回填的可信 album，避免脏专辑被固化。
                        runCatching { onBackfilled(result.entity, result.albumFromTag) }
                    }
                }
                .onFailure { AppLog.d(TAG, "回填失败 mediaId=${entity.mediaId}: ${it.message}") }
        }
        if (updated.isNotEmpty()) {
            runCatching { upsert(updated) }
                .onFailure { AppLog.w(TAG, "写回索引失败: ${it.message}") }
        }
        AppLog.i(TAG, "疑似错乱行标签回填: 命中 ${updated.size}/${candidates.size}（本轮读 ${scanned} 个文件）")
        return updated.size
    }

    /** 一行回填结果：[entity]=写回索引的整行；[albumFromTag]=确由内嵌 album 回填的可信值，null=无可信内嵌专辑。 */
    private data class BackfillResult(
        val entity: LibraryIndexEntity,
        val albumFromTag: String?,
    )

    private fun backfillOne(context: Context, entity: LibraryIndexEntity): BackfillResult? {
        val path = SongTagEditor.resolve(context, entity.mediaId)?.second ?: return null
        val tags = SongTagEditor.load(path) ?: return null
        var next = entity
        // 文件内嵌标签是真值；过一遍判脏，避免把另一份脏标签救回来
        MetadataSanitizer.cleanFileTag(tags.title, MetadataSanitizer.Kind.TITLE)
            ?.takeIf { it != entity.title }
            ?.let { next = next.copy(title = it) }
        MetadataSanitizer.cleanFileTag(tags.artist, MetadataSanitizer.Kind.ARTIST)
            ?.takeIf { it != entity.artist }
            ?.let { next = next.copy(artist = it) }
        // [1.4.43 专辑名根因] 内嵌 album 此前读了却丢弃 → 一诺千年歌名/歌手对了但专辑仍错。
        // 与 title/artist 同口径过 cleanFileTag(ALBUM) 判脏；只有可信且与索引不同的才回填。
        // albumFromTag 只记「内嵌标签里可信的专辑」，供 override 回调精确覆盖，不碰 MediaStore 脏值。
        val albumFromTag = MetadataSanitizer.cleanFileTag(tags.album, MetadataSanitizer.Kind.ALBUM)
        if (albumFromTag != null && albumFromTag != entity.album) {
            next = next.copy(album = albumFromTag)
        }
        // title/artist/album 任一变了才写回；排序键随标题变（Section 由 UI 侧按 titleSection 重算，
        // 这里仅同步 titleSortKey，避免搜索/排序用旧键）。
        return if (next == entity) {
            null
        } else {
            AppLog.i(
                TAG,
                "回填成功: ${entity.displayName} ｜ ${entity.artist}/${entity.title}/${entity.album} → " +
                    "${next.artist}/${next.title}/${next.album}",
            )
            BackfillResult(next.copy(titleSortKey = sortKeyOf(next.title)), albumFromTag)
        }
    }

    /** 与索引既有 titleSortKey 同口径（小写去空格），仅标题变更时同步。 */
    private fun sortKeyOf(title: String): String =
        title.trim().lowercase(java.util.Locale.ROOT).filter { !it.isWhitespace() }
}
