package com.smartisan.music.online

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * [在线平台跳转工具] 查看 UP 主主页，UI 层唯一入口（收藏夹菜单 + 大播放页都走这里）。
 *
 * [V174·根治"该曲目没有可用的UP主信息"]：B站收藏夹列表接口（x/v3/fav/resource/list）
 * 返回的 media 不带 owner，导致 track 的 mid/name 全空，旧实现直接弹 toast——
 * 但每个 B站视频都有 bvid，可经 /x/web-interface/view 反查到 owner.mid。
 * 现在先走 source.resolveUploader(track)（B站重写为 bvid 反查），拿到 mid/name 后：
 *   有 mid   → B站 App scheme（bilibili://space/{mid}）→ 网页 space.bilibili.com/{mid}
 *   仅名字   → B站 UP 主搜索
 *   都没有   → 按名字在站点搜索；再无 → toast 明确告知，不静默。
 * 跳转优先级与平台细节都在本文件，各平台反查逻辑留在各自 source，避免两处各写一套。
 */
object OnlineIntents {
    suspend fun openUploader(
        context: Context,
        track: OnlineTrack,
        sourceId: String = track.sourceId,
    ): Boolean {
        // 先让平台补全发布者账号（B站用 bvid 反查 mid；其它平台用曲目自带字段）
        var mid = track.artistId
        var name = track.artist
        runCatching {
            val source = SourceRegistry.get(sourceId)
            if (source != null) {
                when (val r = source.resolveUploader(track)) {
                    is OnlineResult.Success -> {
                        mid = r.data.first.ifBlank { mid }
                        name = r.data.second.ifBlank { name }
                    }
                    is OnlineResult.Error -> Unit // 反查失败就用曲目自带字段继续兜底
                }
            }
        }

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
            candidates += Uri.parse("https://www.baidu.com/s?wd=" + java.net.URLEncoder.encode("$name $sourceId"))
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
