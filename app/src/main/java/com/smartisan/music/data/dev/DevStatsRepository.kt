package com.smartisan.music.data.dev

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * [研发数据展示] 支持开发者页的统计数据来源。
 *
 * 策略（用户拍板）：
 * 1. 冷启动先读 assets 内置 JSON 打底 —— 离线也有数据，永远不空白；
 * 2. 然后异步拉 GitHub 公开仓库的 raw JSON 更新（带超时，失败静默保留本地）；
 * 3. 用户可在页面手动点「刷新」，重新拉取并实时更新显示。
 *
 * 数据源：锤子音乐-研发数据可视化报告（累加版）。数字是可复现的静态统计，
 * 不估算、不冒充真机验证。
 */
internal data class DevStats(
    val days: String = "—",
    val activeDays: String = "—",
    val codeLines: String = "—",
    val versions: String = "—",
    val fixRounds: String = "—",
    val feedback: String = "—",
    val toolCalls: String = "—",
    val updated: String = "",
) {
    /** 6 个数字卡（顺序与 strings.xml 文案一一对应）。 */
    val cards: List<Pair<String, String>>
        get() = listOf(
            days to "天开发跨度",
            activeDays to "天实际投入",
            codeLines to "行代码",
            versions to "个版本迭代",
            fixRounds to "轮迭代打磨",
            feedback to "条用户反馈",
        )
}

internal object DevStatsRepository {
    private const val AssetName = "dev_stats.json"
    /** 公开数据仓库 raw 地址（App 无需 token，只读公开文件）。 */
    const val RemoteUrl =
        "https://raw.githubusercontent.com/ODDSTEP/smartisan-music-dev-stats/main/dev_stats.json"
    private const val TimeoutMs = 6000

    /** 本地 assets 打底。任何异常都返回空 DevStats，绝不崩溃。 */
    fun loadLocal(context: Context): DevStats = runCatching {
        val text = context.applicationContext.assets.open(AssetName).bufferedReader().use { it.readText() }
        parse(JSONObject(text))
    }.getOrDefault(DevStats()).also {
        AppLog.i("DevStats", "本地研发数据加载: updated=${it.updated}")
    }

    /** 从 GitHub raw 拉取（IO 线程调用）。失败返回 null，由调用方保留本地数据。 */
    suspend fun fetchRemote(): DevStats? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = URL(RemoteUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = TimeoutMs
            conn.readTimeout = TimeoutMs
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "application/json")
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    AppLog.w("DevStats", "远端返回 HTTP $code，保留本地数据")
                    return@withContext null
                }
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                parse(JSONObject(text))
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            AppLog.w("DevStats", "远端拉取失败: ${it.javaClass.simpleName}，保留本地数据")
            null
        }
    }

    private fun parse(o: JSONObject): DevStats = DevStats(
        days = o.optString("days", "—"),
        activeDays = o.optString("active_days", "—"),
        codeLines = o.optString("code_lines", "—"),
        versions = o.optString("versions", "—"),
        fixRounds = o.optString("fix_rounds", "—"),
        feedback = o.optString("feedback", "—"),
        toolCalls = o.optString("tool_calls", "—"),
        updated = o.optString("updated", ""),
    )
}
