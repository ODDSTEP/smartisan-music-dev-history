package com.smartisan.music.updater

/**
 * [在线更新] 语义化版本解析与比较（借鉴 Lazer `release_version.dart`）。
 *
 * GitHub 上的 tag 形如 `v1.4.44` / `v2.0.0-beta.1`。本类：
 * - 接受可选 `v` 前缀、`+build` 后缀、`-preRelease` 段；
 * - 非法 tag（分支名、乱写）解析为 null，绝不参与比较；
 * - 遵循 semver：先比 major/minor/patch，再比 preRelease（正式版 > 预发布）。
 *
 * 纯 JVM 逻辑，不依赖 Android，便于契约测试。
 */
data class UpdateVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<UpdateVersion> {

    val isPreRelease: Boolean get() = preRelease.isNotEmpty()

    override fun compareTo(other: UpdateVersion): Int {
        val core = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
        if (core != 0) return core
        // 正式版 > 预发布版
        if (!isPreRelease && !other.isPreRelease) return 0
        if (!isPreRelease) return 1
        if (!other.isPreRelease) return -1
        // 逐段比较 preRelease 标识符
        val n = minOf(preRelease.size, other.preRelease.size)
        for (i in 0 until n) {
            val c = compareIdentifier(preRelease[i], other.preRelease[i])
            if (c != 0) return c
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    override fun toString(): String =
        "$major.$minor.$patch" + if (isPreRelease) "-${preRelease.joinToString(".")}" else ""

    companion object {
        private val TAG_REGEX = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$""")

        /** 解析 tag；非法返回 null。 */
        fun parse(raw: String): UpdateVersion? {
            val m = TAG_REGEX.matchEntire(raw.trim()) ?: return null
            val pre = m.groupValues[4]
            val parts = if (pre.isEmpty()) emptyList() else pre.split(".")
            // preRelease 每段的标识符只允许 [0-9A-Za-z-]
            if (parts.any { it.isEmpty() || !it.all { c -> c.isLetterOrDigit() || c == '-' } }) {
                return null
            }
            return UpdateVersion(
                major = m.groupValues[1].toInt(),
                minor = m.groupValues[2].toInt(),
                patch = m.groupValues[3].toInt(),
                preRelease = parts,
            )
        }

        private fun compareIdentifier(a: String, b: String): Int {
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            return when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1 // 数字标识符 < 字母标识符
                bNum != null -> 1
                else -> a.compareTo(b)
            }
        }
    }
}
