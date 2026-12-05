package com.smartisan.music.data.settings

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import org.json.JSONObject

/**
 * [审计整改] Salt Player V4 / AutoEQ 预设数据从 1054 行 Kotlin 字面量迁到
 * `assets/salt_eq_catalog.json`，本文件只保留一次性加载与原有只读 API。
 *
 * 数据与类型不变：frequency=Hz、gain=dB、q=品质因数；滤波类型按 AutoEQ 惯例
 * 首段 LowShelf、末段 HighShelf、其余 Peaking。调用方无需改动。
 */
internal object SaltEqCatalog {
    private const val AssetName = "salt_eq_catalog.json"

    @Volatile private var cached: Catalog? = null

    fun initialize(context: Context) {
        if (cached != null) return
        val loaded =
            runCatching {
                val text =
                    context.applicationContext.assets.open(AssetName).bufferedReader().use {
                        it.readText()
                    }
                parse(text)
            }.onFailure { AppLog.e("SaltEq", "EQ 数据表 assets/$AssetName 加载失败", it) }
                .getOrNull()
        if (loaded != null) cached = loaded
    }

    private data class Catalog(
        val autoEqBands: Map<String, List<EqBand>>,
        val v4Bands: Map<String, List<EqBand>>,
        val autoEqNames: Map<String, String>,
        val v4Names: Map<String, String>,
    )

    private fun parse(text: String): Catalog {
        val root = JSONObject(text)

        fun readBands(name: String): Map<String, List<EqBand>> {
            val obj = root.getJSONObject(name)
            return obj.keys().asSequence().associate { key ->
                val arr = obj.getJSONArray(key)
                val bands =
                    (0 until arr.length()).map { i ->
                        val b = arr.getJSONObject(i)
                        EqBand(
                            id = b.getString("id"),
                            type = EqFilterType.valueOf(b.getString("type")),
                            frequencyHz = b.getDouble("frequencyHz").toFloat(),
                            gainDb = b.getDouble("gainDb").toFloat(),
                            q = b.getDouble("q").toFloat(),
                        )
                    }
                key to bands
            }
        }

        fun readNames(name: String): Map<String, String> {
            val obj = root.getJSONObject(name)
            return obj.keys().asSequence().associate { key -> key to obj.getString(key) }
        }

        return Catalog(
            autoEqBands = readBands("autoEqBands"),
            v4Bands = readBands("v4Bands"),
            autoEqNames = readNames("autoEqNames"),
            v4Names = readNames("v4Names"),
        )
    }

    /** 未初始化时返回空表而不是崩溃：冷启动早期查询不会打断播放链路。 */
    private fun catalog(): Catalog =
        cached ?: Catalog(emptyMap(), emptyMap(), emptyMap(), emptyMap())

    val autoEqBands: Map<String, List<EqBand>> get() = catalog().autoEqBands
    val v4Bands: Map<String, List<EqBand>> get() = catalog().v4Bands
    val autoEqNames: Map<String, String> get() = catalog().autoEqNames
    val v4Names: Map<String, String> get() = catalog().v4Names
}
