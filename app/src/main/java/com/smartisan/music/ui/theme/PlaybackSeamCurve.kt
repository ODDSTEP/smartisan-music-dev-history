package com.smartisan.music.ui.theme

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.sqrt

/**
 * [1.4.41] 小播放栏「收口曲线」样式 —— 9 种。
 *
 * 用户 2026-11-30 拍板（台账 L100-109）：
 *  9 形状 = 1.4.24 形状（独立第 9 个）+ 现有 4 个 + 这 4 个各倒转 180°。
 *  倒转 180° 定义 = "中间下凹、两边上（凹口朝上）"。
 *
 * ordinal 兼容性：原 4 个保持 0-3 不变（老用户选择不错位），倒转 4 个为 4-7，
 * 1.4.24 原版为 8。UI 显示顺序另按用户语义排（1.4.24 → 原 4 → 倒转 4）。
 *
 * 4 种基础曲线各有视觉/物理/人机工程依据（不是随手画、不主观）：
 *  - [CLASSIC_ARC]     圆弧弓形：曲率恒定，最朴素的弓形。
 *  - [COSINE_EASE]     余弦缓动：y=sin²(πt)，两端一阶导 0（C¹），AccelerateDecelerate 标准。
 *  - [CATENARY]        悬链线：重力场中柔索自然下垂的平衡曲线，高迪等应力拱。
 *  - [BEZIER_TENSION]  三次缓动：Material 标准 ease-in-out cubic-bezier(0.4,0,0.2,1)，C²。
 */
enum class PlaybackSeamCurve(val label: String) {
    CLASSIC_ARC("经典弓形"),          // 0
    COSINE_EASE("余弦舒缓"),          // 1
    CATENARY("悬链拱形"),             // 2
    BEZIER_TENSION("张力曲线"),       // 3
    CLASSIC_ARC_INV("经典弓形 · 倒置"), // 4
    COSINE_EASE_INV("余弦舒缓 · 倒置"), // 5
    CATENARY_INV("悬链拱形 · 倒置"),   // 6
    BEZIER_TENSION_INV("张力曲线 · 倒置"), // 7
    LEGACY_1_4_24("1.4.24 原版"),     // 8
    ;

    /** 是否为某基础曲线的 180° 倒转（中间下凹、两边上）。 */
    val isInverted: Boolean
        get() = ordinal in 4..7

    /** 基础曲线（倒转样式映射回它派生自的原样式）。 */
    val baseCurve: PlaybackSeamCurve
        get() = when (this) {
            CLASSIC_ARC_INV -> CLASSIC_ARC
            COSINE_EASE_INV -> COSINE_EASE
            CATENARY_INV -> CATENARY
            BEZIER_TENSION_INV -> BEZIER_TENSION
            else -> this
        }

    companion object {
        fun fromOrdinal(value: Int): PlaybackSeamCurve =
            entries.getOrNull(value) ?: CLASSIC_ARC

        /** UI 显示顺序：1.4.24 原版 → 原 4 个 → 倒转 4 个。 */
        val displayOrder: List<PlaybackSeamCurve> =
            listOf(
                LEGACY_1_4_24,
                CLASSIC_ARC,
                COSINE_EASE,
                CATENARY,
                BEZIER_TENSION,
                CLASSIC_ARC_INV,
                COSINE_EASE_INV,
                CATENARY_INV,
                BEZIER_TENSION_INV,
            )
    }
}

/**
 * 返回收口带上边界在归一化横坐标 t∈[0,1] 处的「上凸程度」∈[0,1]：
 *  1 = 顶点最高（对齐播放键中点），0 = 收口带基准线（较低）。
 *
 * 调用方按 `y = topAnchor + (bandBase - topAnchor) * (1 - height)` 绘制上边界：
 * 原 4 个中间 height=1 → 中间上凸；倒转 4 个取 `1-height` → 中间下凹、两边上；
 * [LEGACY_1_4_24] 恒 1 → 整条边水平（1.4.24 的水平矩形收口带，渐变起点处处重合最平滑）。
 */
internal fun seamCurveHeight(style: PlaybackSeamCurve, t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    if (style == PlaybackSeamCurve.LEGACY_1_4_24) return 1f
    val base = when (style.baseCurve) {
        PlaybackSeamCurve.CLASSIC_ARC -> {
            // 半椭圆弓形：中间最高、两端光滑收 0。
            val u = 2f * x - 1f
            sqrt((1f - u * u).coerceAtLeast(0f))
        }
        PlaybackSeamCurve.COSINE_EASE -> {
            val s = kotlin.math.sin(PI.toFloat() * x)
            s * s
        }
        PlaybackSeamCurve.CATENARY -> {
            val k = 1.6
            val u = 2f * x - 1f
            val num = cosh(k * u) - 1f
            val den = cosh(k) - 1f
            (1f - (num / den).toFloat()).coerceIn(0f, 1f)
        }
        PlaybackSeamCurve.BEZIER_TENSION ->
            cubicBezierEase(x, 0.4f, 0f, 0.2f, 1f)
        else -> 1f
    }
    return if (style.isInverted) (1f - base).coerceIn(0f, 1f) else base
}

/** 求 cubic-bezier(x1,y1,x2,y2) 在给定进度 x 处的 y（二分法，20 次足够精度）。 */
private fun cubicBezierEase(x: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    fun bez(t: Float, p1: Float, p2: Float): Float {
        val mt = 1f - t
        return 3f * mt * mt * t * p1 + 3f * mt * t * t * p2 + t * t * t
    }
    var lo = 0f
    var hi = 1f
    var t = x
    repeat(20) {
        t = (lo + hi) / 2f
        if (bez(t, x1, x2) < x) lo = t else hi = t
    }
    return bez(t, y1, y2).coerceIn(0f, 1f)
}
