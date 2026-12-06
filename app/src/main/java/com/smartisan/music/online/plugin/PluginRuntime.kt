package com.smartisan.music.online.plugin

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.OnlineResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.VarArgFunction
import java.io.File

/**
 * [在线音乐·插件] Lua 插件运行时。
 *
 * 加载插件目录里的 Lua 脚本（require 从插件根目录解析），执行插件导出的
 * `call(operation, args)`，把返回值（Lua table）转成 Map 供上层解析。
 * 所有执行在后台线程；host API 由 [PluginHostApi] 注入并沙箱化。
 */
class PluginRuntime(
    private val context: Context,
    val manifest: PluginManifest,
    private val pluginDir: File,
) {
    private var globals: org.luaj.vm2.Globals? = null
    /** Lazer 官方插件统一 `return { call = function(...) }`；本字段保存该返回值。 */
    private var pluginTable: LuaValue = LuaValue.NIL
    private val hostApi = PluginHostApi(context, manifest)

    /** 初始化：加载 main 脚本。require 路径指向插件目录。 */
    suspend fun load(): OnlineResult<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val g = hostApi.createGlobals()
            // 注入 require 搜索路径：插件根目录 + ?.lua / ?/init.lua
            val packageTable = g.get("package").checktable()
            val oldPath = packageTable.get("path").optjstring("")
            packageTable.set("path", "${pluginDir.absolutePath}/?.lua;${pluginDir.absolutePath}/?/init.lua;$oldPath")
            // Lua 5.3→5.2 位运算转写：把插件目录所有 .lua 就地转写（bit32），
            // 让酷狗 krc.lua / YouTube cookie.lua 的 `<< >> & | ~` 能在 luaj-jse 3.0.1 跑。
            // 用"就地写回"而非重写 loader，保留 luaj 默认 require 机制（最稳）。
            pluginDir.walkTopDown().filter { it.isFile && it.extension == "lua" }.forEach { f ->
                runCatching {
                    val src = f.readText(Charsets.UTF_8)
                    val translated = Lua53Compat.translate(src)
                    if (translated != src) f.writeText(translated, Charsets.UTF_8)
                }
            }
            val entry = File(pluginDir, manifest.entry)
            if (!entry.exists()) return@withContext OnlineResult.Error("插件入口不存在: ${manifest.entry}")
            // Lazer 插件是 `return {call=...}`，返回值即插件表；兼容旧的全局 call 写法。
            pluginTable = g.loadfile(entry.absolutePath).call()
            globals = g
            val hasCall = (pluginTable.istable() && !pluginTable.get("call").isnil()) || !g.get("call").isnil()
            if (!hasCall) return@withContext OnlineResult.Error("插件未导出 call")
            OnlineResult.Success(Unit)
        }.getOrElse { e ->
            AppLog.w("PluginRuntime", "加载插件 ${manifest.id} 失败: ${e.message}")
            OnlineResult.Error(e.message ?: "插件加载失败")
        }
    }

    /** 调用插件 operation，返回 Lua table 转成的 Map<String, Any?>。 */
    suspend fun call(operation: String, args: Map<String, Any?> = emptyMap()): OnlineResult<Map<String, Any?>> =
        withContext(Dispatchers.IO) {
            val g = globals ?: return@withContext OnlineResult.Error("插件未加载")
            runCatching {
                val fn = if (pluginTable.istable()) pluginTable.get("call") else g.get("call")
                if (fn.isnil()) return@withContext OnlineResult.Error("插件未导出 call")
                val luaArgs = LuaTable()
                args.forEach { (k, v) -> luaArgs.set(k, toLua(v)) }
                val result = fn.call(LuaValue.valueOf(operation), luaArgs)
                if (result is LuaTable) {
                    OnlineResult.Success(fromLua(result))
                } else if (result.isnil()) {
                    // [1.4.47·扫码容错] 插件未实现该 operation 返回 nil（如酷狗早期 qrKey），
                    // 交给上层判空给友好提示，不再抛"插件返回值非法"。
                    OnlineResult.Success(emptyMap())
                } else {
                    // 标量返回值（字符串/number/bool）包装进 value 字段，兼容 Lazer 官方
                    // 部分插件直接 return key 字符串而非 {key=...} table 的写法。
                    OnlineResult.Success(mapOf("value" to fromLuaAny(result)))
                }
            }.getOrElse { e ->
                AppLog.w("PluginRuntime", "插件调用 $operation 失败: ${e.message}")
                OnlineResult.Error(e.message ?: "插件调用失败")
            }
        }

    private fun toLua(v: Any?): LuaValue = when (v) {
        null -> LuaValue.NIL
        is String -> LuaValue.valueOf(v)
        is Number -> LuaValue.valueOf(v.toDouble())
        is Boolean -> LuaValue.valueOf(v)
        is Map<*, *> -> LuaTable().apply {
            v.forEach { (k, value) -> if (k is String) set(k, toLua(value)) }
        }
        is List<*> -> LuaTable().apply { v.forEachIndexed { i, item -> set(i + 1, toLua(item)) } }
        else -> LuaValue.valueOf(v.toString())
    }

    private fun fromLua(t: LuaTable): Map<String, Any?> {
        val out = mutableMapOf<String, Any?>()
        var k: LuaValue = LuaValue.NIL
        while (true) {
            val pair: Varargs = t.next(k)
            if (pair.arg1().isnil()) break
            k = pair.arg1()
            out[k.tojstring()] = fromLuaAny(pair.arg(2))
        }
        return out
    }

    /**
     * Lua 值 → Kotlin。数组型 table（连续正整数键 1..n 且无非数字键）转 List，
     * 对象型转 Map——Lazer 官方插件的 describe.providers / search.songs / capabilities
     * 都是数组，必须转 List，否则 PluginSource 的 `as? List<*>` 全部落空。
     */
    private fun fromLuaAny(v: LuaValue): Any? = when {
        v.isnil() -> null
        v.isboolean() -> v.toboolean()
        v.isnumber() -> v.todouble()
        v.isstring() -> v.tojstring()
        v.istable() -> {
            val t = v.checktable()
            var k: LuaValue = LuaValue.NIL
            var maxIndex = 0
            var count = 0
            var hasNonNumeric = false
            while (true) {
                val pair: Varargs = t.next(k)
                if (pair.arg1().isnil()) break
                k = pair.arg1()
                count++
                if (k.isnumber() && k.todouble() == Math.floor(k.todouble()) && k.todouble() >= 1) {
                    maxIndex = maxIndex.coerceAtLeast(k.toint())
                } else hasNonNumeric = true
            }
            if (!hasNonNumeric && maxIndex > 0 && count == maxIndex) {
                (1..maxIndex).map { i -> fromLuaAny(t.get(i)) }
            } else {
                fromLua(t)
            }
        }
        else -> v.tojstring()
    }
}
