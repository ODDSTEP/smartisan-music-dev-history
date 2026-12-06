package com.smartisan.music.online

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * [V173] 在线平台跳转工具：查看 UP 主主页。
 *
 * 统一给收藏夹菜单与大播放页菜单使用，避免两处各写一套导致"没反应/缺键"。
 * 策略：有 mid → 先试 B站 App scheme（bilibili://space/{mid}），失败回退网页；
 *       无 mid 但有名字 → 打开 B站 UP 主搜索；连名字都没有 → toast 明确告知，不静默。
 */
object OnlineIntents {
    fun openUploader(
        context: Context,
        track: OnlineTrack,
        sourceId: String = track.sourceId,
    ): Boolean {
        // 目前只有 B站有明确的 UP 主主页概念；其它平台按名字搜索其站点
        val mid = track.artistId
        val name = track.artist
        val candidates = mutableListOf<Uri>()
        if (sourceId == "bilibili") {
            if (mid.isNotBlank()) {
                candidates += Uri.parse("bilibili://space/$mid")
                candidates += Uri.parse("https://space.bilibili.com/$mid")
            }
            if (name.isNotBlank()) {
                candidates += Uri.parse(
                    "https://search.bilibili.com/upuser?keyword=" +
                        java.net.URLEncoder.encode(name, "UTF-8")
                )
            }
        } else if (name.isNotBlank()) {
            candidates += Uri.parse("https://www.baidu.com/s?wd=" + java.net.URLEncoder.encode("${name} ${sourceId}"))
        }
        if (candidates.isEmpty()) {
            Toast.makeText(context, "该曲目没有可用的 UP 主信息", Toast.LENGTH_SHORT).show()
            return false
        }
        for (uri in candidates) {
            val ok = runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (ok) return true
        }
        Toast.makeText(context, "无法打开 UP 主主页，请确认已安装浏览器", Toast.LENGTH_SHORT).show()
        return false
    }
}
