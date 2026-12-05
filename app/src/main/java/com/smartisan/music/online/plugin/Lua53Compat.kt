package com.smartisan.music.online.plugin

/**
 * [在线音乐·插件] Lua 5.3 位运算符 → Lua 5.2/bit32 源码转写。
 *
 * Lazer 部分官方插件（酷狗 krc.lua、YouTube cookie.lua）为兼容 Dart 的
 * lua_dardo_plus 用了 Lua 5.3 位运算符 `<< >> & | ~ //`，而我方 luaj-jse 3.0.1
 * 是 Lua 5.2 语法（有 bit32 库但无这些运算符）。加载前转写：
 *   a << n        -> bit32.lshift(a, n)
 *   a >> n        -> bit32.rshift(a, n)
 *   a & b         -> bit32.band(a, b)
 *   a | b         -> bit32.bor(a, b)
 *   ~a            -> bit32.bnot(a)       （一元；`~=` 不转）
 *   a // b        -> math.floor(a / b)
 *
 * 用字符状态机跳过字符串/长字符串/注释（URL 里大量 `&`、注释里的运算符不得误伤），
 * operand 提取按"括号/方括号配平 或 单个 token"取边界。仅当检测到 5.3 运算符
 * 才转写，纯 5.2 源码（如 B站插件）原样返回。
 */
object Lua53Compat {

    fun translate(source: String): String {
        if (!hasBitOp(source)) return source
        val out = StringBuilder(source)
        // 从后往前替换，避免前面的替换改变后面已扫描的下标。
        // 多轮：每轮从右到左收集所有运算符位置并替换最右的一个，直到无 5.3 运算符。
        var guard = 0
        while (guard++ < 2000) {
            val ops = findBitOps(out.toString())
            if (ops.isEmpty()) break
            val op = ops.last() // 最右
            val (ls, le) = leftOperandBounds(out, op.start)
            val (rs, re) = rightOperandBounds(out, op.end)
            if (ls < 0 || rs < 0) break // 解析失败，停止避免死循环/错乱
            val left = out.substring(ls, le).trim()
            val right = out.substring(rs, re).trim()
            val replacement = when (op.kind) {
                Kind.SHL -> "bit32.lshift($left, $right)"
                Kind.SHR -> "bit32.rshift($left, $right)"
                Kind.AND -> "bit32.band($left, $right)"
                Kind.OR -> "bit32.bor($left, $right)"
                Kind.BNOT -> "bit32.bnot($right)" // 一元取反的操作数在右侧
                Kind.XOR -> "bit32.bxor($left, $right)"
                Kind.IDIV -> "math.floor($left / $right)"
            }
            val replaceStart = if (op.unary) op.start else ls
            out.replace(replaceStart, re, replacement)
        }
        return out.toString()
    }

    private enum class Kind { SHL, SHR, AND, OR, BNOT, XOR, IDIV }
    private data class Op(val start: Int, val end: Int, val kind: Kind, val unary: Boolean)

    /** 是否有 5.3 位运算符（快速判断，跳过字符串/注释）。 */
    private fun hasBitOp(s: String): Boolean = findBitOps(s).isNotEmpty()

    /** 扫描代码区（跳过字符串/注释）里的位运算符位置。 */
    private fun findBitOps(s: String): List<Op> {
        val ops = mutableListOf<Op>()
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            when {
                c == '-' && i + 1 < n && s[i + 1] == '-' -> {
                    i += 2
                    if (i + 1 < n && s[i] == '[' && (s[i + 1] == '[' || s[i + 1] == '=')) {
                        i = skipLongBracket(s, i) // 长注释
                    } else {
                        while (i < n && s[i] != '\n') i++
                    }
                }
                c == '"' || c == '\'' -> i = skipQuoted(s, i, c)
                c == '[' && i + 1 < n && (s[i + 1] == '[' || s[i + 1] == '=') -> i = skipLongBracket(s, i)
                c == '<' && i + 1 < n && s[i + 1] == '<' -> { ops += Op(i, i + 2, Kind.SHL, false); i += 2 }
                c == '>' && i + 1 < n && s[i + 1] == '>' -> { ops += Op(i, i + 2, Kind.SHR, false); i += 2 }
                c == '/' && i + 1 < n && s[i + 1] == '/' -> { ops += Op(i, i + 2, Kind.IDIV, false); i += 2 }
                c == '&' -> { ops += Op(i, i + 1, Kind.AND, false); i++ }
                c == '|' -> { ops += Op(i, i + 1, Kind.OR, false); i++ }
                c == '~' && !(i + 1 < n && s[i + 1] == '=') -> {
                    // 向前跳过空白看前一个非空白字符：是操作数(=字母/数字/)]/引号)则二元异或，
                    // 否则一元取反。空格本身不能作为判据（`5 ~ 3` 的 ~ 前就是空格）。
                    var p = i - 1
                    while (p >= 0 && s[p].isWhitespace()) p--
                    val prev = if (p >= 0) s[p] else '\u0000'
                    val prevIsOperand = prev.isLetterOrDigit() || prev == ')' || prev == ']' || prev == '"' || prev == '\''
                    val unary = !prevIsOperand
                    ops += Op(i, i + 1, if (unary) Kind.BNOT else Kind.XOR, unary); i++
                }
                else -> i++
            }
        }
        return ops
    }

    private fun skipQuoted(s: String, start: Int, quote: Char): Int {
        var i = start + 1
        while (i < s.length) {
            if (s[i] == '\\') { i += 2; continue }
            if (s[i] == quote) return i + 1
            i++
        }
        return s.length
    }

    /** 跳过 [[...]] / [=[...]=] 长字符串或长注释，返回结束后的下标。 */
    private fun skipLongBracket(s: String, start: Int): Int {
        var j = start + 1
        var eq = 0
        while (j < s.length && s[j] == '=') { eq++; j++ }
        if (j >= s.length || s[j] != '[') return start + 1
        val close = "]" + "=".repeat(eq) + "]"
        val idx = s.indexOf(close, j + 1)
        return if (idx < 0) s.length else idx + close.length
    }

    /** 向左取操作数 [start,end)。 */
    private fun leftOperandBounds(s: CharSequence, opStart: Int): Pair<Int, Int> {
        var i = opStart - 1
        while (i >= 0 && s[i].isWhitespace()) i--
        if (i < 0) return -1 to -1
        return when (s[i]) {
            ')' -> {
                var depth = 0; var j = i
                while (j >= 0) {
                    when (s[j]) { ')' -> depth++; '(' -> { depth--; if (depth == 0) break } }
                    j--
                }
                // 括号前若紧跟标识符（函数调用 f(x)），把它并入左边界
                var k = j - 1
                while (k >= 0 && (s[k].isLetterOrDigit() || s[k] in "._")) k--
                if (k + 1 < j && s[k + 1].isLetter()) k + 1 to i + 1 else j to i + 1
            }
            ']' -> {
                var depth = 0; var j = i
                while (j >= 0) {
                    when (s[j]) { ']' -> depth++; '[' -> { depth--; if (depth == 0) break } }
                    j--
                }
                // 方括号前若紧跟标识符（bytes[idx]），把它并入左边界
                var k = j - 1
                while (k >= 0 && (s[k].isLetterOrDigit() || s[k] in "._")) k--
                if (k + 1 < j && s[k + 1].isLetter()) k + 1 to i + 1 else j to i + 1
            }
            else -> {
                var j = i
                while (j >= 0 && (s[j].isLetterOrDigit() || s[j] in "._")) j--
                // 吞掉左侧紧邻的后缀：前面的 idx[...] / f(...) 已在 ) ] 分支处理，
                // 这里只处理标识符本身（后缀在其右侧，不影响左边界）
                (j + 1) to i + 1
            }
        }
    }

    /**
     * 从基础 token 的右端继续吞掉紧邻后缀：`[expr]` / `.name` / `(args)`（无空格）。
     * 处理 bytes[idx+1]、t.a.b、f(x) 这类作为操作数的表达式。返回新的右边界。
     */
    private fun extendPostfix(s: CharSequence, end: Int): Int {
        var e = end
        while (e < s.length) {
            when {
                s[e] == '[' -> {
                    var depth = 0; var j = e
                    while (j < s.length) {
                        when (s[j]) { '[' -> depth++; ']' -> { depth--; if (depth == 0) break } }
                        j++
                    }
                    e = j + 1
                }
                s[e] == '(' -> {
                    var depth = 0; var j = e
                    while (j < s.length) {
                        when (s[j]) { '(' -> depth++; ')' -> { depth--; if (depth == 0) break } }
                        j++
                    }
                    e = j + 1
                }
                s[e] == '.' && e + 1 < s.length && (s[e + 1].isLetter() || s[e + 1] == '_') -> {
                    var j = e + 1
                    while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    e = j
                }
                else -> break
            }
        }
        return e
    }

    /** 向右取操作数 [start,end)。 */
    private fun rightOperandBounds(s: CharSequence, opEnd: Int): Pair<Int, Int> {
        var i = opEnd
        while (i < s.length && s[i].isWhitespace()) i++
        if (i >= s.length) return -1 to -1
        return when (s[i]) {
            '(' -> {
                var depth = 0; var j = i
                while (j < s.length) {
                    when (s[j]) { '(' -> depth++; ')' -> { depth--; if (depth == 0) break } }
                    j++
                }
                i to j + 1
            }
            '[' -> {
                var depth = 0; var j = i
                while (j < s.length) {
                    when (s[j]) { '[' -> depth++; ']' -> { depth--; if (depth == 0) break } }
                    j++
                }
                i to j + 1
            }
            '"', '\'' -> {
                var j = i + 1
                while (j < s.length) {
                    if (s[j] == '\\') { j += 2; continue }
                    if (s[j] == s[i]) { j++; break }
                    j++
                }
                i to j
            }
            else -> {
                var j = i
                while (j < s.length && (s[j].isLetterOrDigit() || s[j] in "._")) j++
                if (j == i) -1 to -1 else i to extendPostfix(s, j)
            }
        }
    }
}
