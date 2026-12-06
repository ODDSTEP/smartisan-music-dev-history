package com.smartisan.music.online.bilibili

/**
 * [在线音乐·B站] BV 号 ↔ AV 号互转 + 收藏夹/历史接口的资源标识构造。
 *
 * 算法严格移植自 PiliPlus `lib/utils/id_utils.dart`（IdUtils.bv2av/av2bv），
 * 这是社区公认的 BV↔AV 标准实现。收藏夹写接口（batch-deal/move）与历史
 * 上报接口都要求 aid 作为资源 id——**绝不能用 bvid 或列表位置索引**，
 * 否则会把别的视频加入/移出收藏夹（Lazer 官方插件正是因映射含糊而故意
 * 不实现 removeFromPlaylist）。所有写操作必须先经过这里得到确定的 aid。
 */
object BiliIdConverter {
    private const val XOR_CODE = 23442827791579L
    private const val MASK_CODE = 2251799813685247L
    private const val MAX_AID = 1L shl 51
    private const val BASE = 58L
    private const val TABLE = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"
    private val INV = TABLE.indices.associate { TABLE[it] to it.toLong() }

    /** BV 号转 AV 号（aid）。非法字符/长度返回 null，调用方必须处理，不得猜。 */
    fun bv2av(bvid: String): Long? {
        val s = bvid.trim()
        if (s.length != 12 || !s.startsWith("bv1", ignoreCase = true)) return null
        val arr = s.substring(3).toCharArray()
        if (arr.any { it !in INV }) return null
        swap(arr, 0, 6)
        swap(arr, 1, 4)
        var tmp = 0L
        for (c in arr) {
            // 用 Long 累加，BASE^9 < 58^9 ≈ 1.0e16 < Long.MAX，安全
            tmp = tmp * BASE + (INV[c] ?: return null)
        }
        return (tmp and MASK_CODE) xor XOR_CODE
    }

    /** AV 号转 BV 号（用于校验/展示，写操作不需要）。 */
    fun av2bv(aid: Long): String {
        val bytes = "BV1000000000".toCharArray() // 12 位
        var index = bytes.size - 1
        var tmp = (MAX_AID or aid) xor XOR_CODE
        while (tmp > 0) {
            bytes[index--] = TABLE[(tmp % BASE).toInt()]
            tmp /= BASE
        }
        swap(bytes, 3, 9)
        swap(bytes, 4, 7)
        return String(bytes)
    }

    /** 视频资源在收藏夹写接口的标识：`"$aid:2"`（UGC 视频 type=2）。
     *  PiliPlus UGC controller: getFavRidType => (aid, 2)。 */
    fun favResource(bvid: String): String? = bv2av(bvid)?.let { "$it:2" }

    /**
     * 收藏夹批量操作字段（PiliPlus http/fav.dart favVideo）。
     * resources="$aid:2"；add/del 为 media_id 列表；csrf 来自 bili_jct。
     * 返回 null 表示 aid 或 csrf 无效——调用方必须拒绝写操作。
     */
    fun batchDealFields(
        bvid: String,
        addIds: List<String>,
        delIds: List<String>,
        csrf: String,
    ): Map<String, String>? {
        val resource = favResource(bvid) ?: return null
        if (csrf.isEmpty()) return null
        return mapOf(
            "resources" to resource,
            "add_media_ids" to addIds.joinToString(","),
            "del_media_ids" to delIds.joinToString(","),
            "csrf" to csrf,
        )
    }

    /** 换夹字段（PiliPlus http/fav.dart copyOrMoveFav isCopy=false）。 */
    fun moveFields(
        bvid: String,
        srcMediaId: String,
        dstMediaId: String,
        csrf: String,
    ): Map<String, String>? {
        val resource = favResource(bvid) ?: return null
        if (csrf.isEmpty() || srcMediaId.isEmpty() || dstMediaId.isEmpty()) return null
        return mapOf(
            "src_media_id" to srcMediaId,
            "tar_media_id" to dstMediaId,
            "resources" to resource,
            "platform" to "web",
            "csrf" to csrf,
        )
    }

    /**
     * 历史上报字段（bilibili-API-collect video/report.md：/x/v2/history/report）。
     * [V173·历史不出现根治] 该接口 **aid 与 cid 都是必传**（cid 识别分P），且没有 type 参数。
     * 旧实现只传 aid + type=2、漏传 cid → 服务端 -400，但调用方吞掉返回值照打"已提交"，
     * 用户表现=播放了却没有历史记录。此处 cid 必填，缺失则返回 null 拒绝上报。
     */
    fun historyReportFields(bvid: String, cid: String, csrf: String): Map<String, String>? {
        val aid = bv2av(bvid) ?: return null
        if (cid.isEmpty() || csrf.isEmpty()) return null
        return mapOf(
            "aid" to aid.toString(), "cid" to cid,
            "progress" to "1", "platform" to "android", "csrf" to csrf,
        )
    }

    /** 进度心跳字段（PiliPlus http/video.dart heartBeat，UGC type=3）。 */
    fun heartbeatFields(bvid: String, cid: String, playedSeconds: Int, csrf: String): Map<String, String>? {
        if (bvid.isEmpty() || cid.isEmpty() || playedSeconds <= 0 || csrf.isEmpty()) return null
        return mapOf(
            "bvid" to bvid, "cid" to cid,
            "played_time" to playedSeconds.toString(), "type" to "3", "csrf" to csrf,
        )
    }

    /** 从 Cookie 提取 bili_jct（写接口 csrf）。缺失返回空串，调用方须据此拒绝写操作。 */
    fun csrfFromCookie(cookie: String): String = cookieField(cookie, "bili_jct")

    /** 从 Cookie 提取指定字段值。 */
    fun cookieField(cookie: String, name: String): String {
        cookie.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0 && part.substring(0, idx).trim() == name) {
                return part.substring(idx + 1).trim()
            }
        }
        return ""
    }

    private fun swap(arr: CharArray, a: Int, b: Int) {
        val t = arr[a]; arr[a] = arr[b]; arr[b] = t
    }
}
