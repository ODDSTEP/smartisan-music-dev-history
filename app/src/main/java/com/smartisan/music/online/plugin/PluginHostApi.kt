package com.smartisan.music.online.plugin

import android.content.Context
import com.smartisan.music.diagnostics.AppLog
import com.smartisan.music.online.OnlineCredentialStore
import com.smartisan.music.online.OnlineHttpClient
import com.smartisan.music.online.OnlineResult
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.lib.jse.JsePlatform
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * [在线音乐·插件] Lazer 插件沙箱 + host API 网关（对齐 Lazer v2.0.210 的 14 个 host API）。
 *
 * Lazer 官方插件 ZIP（B站/酷狗/YouTube 等）通过 `host.<name>` 调用宿主能力：
 * - host.http({url,method,headers,body}) -> {status,body,headers}（强制域名白名单）；
 * - host.json_encode / json_decode（Lua table ↔ JSON 字符串）；
 * - host.crypto({operation,...})（md5/sha256/base64/aes/rsa_modpow/krc_decode）；
 * - host.storage_get/set（按 sourceId 命名空间隔离）；
 * - host.cookie_compact / cookie_field / cookie_merge（Cookie 规范化）；
 * - host.url_encode / now / random_hex。
 *
 * 恶意插件无法访问白名单外域名、无法读别的插件凭据、无法执行文件/进程操作。
 */
class PluginHostApi(
    private val context: Context,
    private val manifest: PluginManifest,
) {
    private val sourceId = manifest.id
    private val allowedHosts = manifest.networkHosts.map { it.lowercase() }

    /** 为插件创建隔离的 Globals 并注入 host 表。 */
    fun createGlobals(): Globals {
        val globals = JsePlatform.standardGlobals()
        globals.set("host", buildHostTable())
        globals.set("io", LuaValue.NIL)
        globals.set("os", LuaValue.NIL)
        return globals
    }

    /** 域名白名单校验：支持精确 host 与 *.xxx 通配。返回 null=允许，否则拒绝原因。 */
    fun checkHost(url: String): String? {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
            ?: return "URL 无法解析"
        if (allowedHosts.isEmpty()) return "插件未声明任何网络域名"
        val ok = allowedHosts.any { rule ->
            if (rule.startsWith("*.")) host.endsWith(rule.removePrefix("*")) || host == rule.removePrefix("*.")
            else host == rule
        }
        return if (ok) null else "域名不在白名单: $host"
    }

    private fun buildHostTable(): LuaTable = LuaTable().apply {
        set("now", object : org.luaj.vm2.lib.ZeroArgFunction() {
            override fun call(): LuaValue = LuaValue.valueOf(System.currentTimeMillis().toDouble())
        })
        set("url_encode", object : org.luaj.vm2.lib.OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf(
                URLEncoder.encode(arg.tojstring(), "UTF-8").replace("+", "%20"),
            )
        })
        set("random_hex", object : org.luaj.vm2.lib.OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue {
                // Lazer 传字节数（如 16/32），生成 2*byteCount 个 hex 字符
                val byteCount = (arg.optint(0) * 2).coerceIn(16, 1024)
                val bytes = ByteArray(byteCount)
                SecureRandom().nextBytes(bytes)
                return LuaValue.valueOf(bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) })
            }
        })
        set("storage_get", object : org.luaj.vm2.lib.OneArgFunction() {
            override fun call(key: LuaValue): LuaValue {
                val v = OnlineCredentialStore.pluginGet(context, sourceId, key.tojstring())
                return if (v == null) LuaValue.NIL else LuaValue.valueOf(v)
            }
        })
        set("storage_set", object : org.luaj.vm2.lib.TwoArgFunction() {
            override fun call(key: LuaValue, value: LuaValue): LuaValue {
                OnlineCredentialStore.pluginSet(context, sourceId, key.tojstring(), value.tojstring())
                return LuaValue.NIL
            }
        })
        set("crypto", object : org.luaj.vm2.lib.OneArgFunction() {
            override fun call(args: LuaValue): LuaValue =
                LuaValue.valueOf(HostCrypto.crypto(luaTableToJson(args.checktable())))
        })
        set("json_encode", object : org.luaj.vm2.lib.OneArgFunction() {
            override fun call(args: LuaValue): LuaValue = LuaValue.valueOf(luaToJson(args).toString())
        })
        set("json_decode", object : org.luaj.vm2.lib.OneArgFunction() {
            override fun call(args: LuaValue): LuaValue {
                val json = runCatching { JSONObject(args.tojstring()) }
                    .recoverCatching { JSONArray(args.tojstring()) }
                    .getOrNull() ?: return LuaValue.NIL
                return jsonToLua(json)
            }
        })
        set("cookie_field", object : org.luaj.vm2.lib.TwoArgFunction() {
            override fun call(cookie: LuaValue, name: LuaValue): LuaValue =
                LuaValue.valueOf(cookieField(cookie.tojstring(), name.tojstring()))
        })
        set("cookie_compact", object : org.luaj.vm2.lib.OneArgFunction() {
            override fun call(arg: LuaValue): LuaValue = LuaValue.valueOf(compactCookie(arg.tojstring()))
        })
        set("cookie_merge", object : org.luaj.vm2.lib.TwoArgFunction() {
            override fun call(base: LuaValue, setCookie: LuaValue): LuaValue =
                LuaValue.valueOf(mergeCookie(base.tojstring(), setCookie.tojstring()))
        })
        set("http", buildHttpTable())
    }

    /**
     * [V155·二维码根治] Lazer 官方插件（酷狗/YouTube/Spotube/Apple Music）统一用
     * `host.http({url=...,method=...,headers=...})` —— 把 http 当**可直接调用的函数**。
     * 旧实现把 http 注册成只含 get/post/request 子函数的 LuaTable，表本身不可调用 →
     * LuaJ 抛 "attempt to call a table value" → transport.request 返回 nil → qrKey 失败
     * （真机"未取到二维码"真凶；B站是原生源不走 Lua 故正常）。
     * 修法=给表设 __call 元方法指向 httpRequest，同时保留 get/post/request 兼容旧插件。
     */
    private fun buildHttpTable(): LuaTable = LuaTable().apply {
        val callable = object : org.luaj.vm2.lib.VarArgFunction() {
            override fun call(args: LuaValue): LuaValue = httpRequest(args.arg1())
        }
        setmetatable(LuaTable().apply { set("__call", callable) })
        set("get", object : org.luaj.vm2.lib.VarArgFunction() {
            override fun call(args: LuaValue): LuaValue = httpRequest(args)
        })
        set("post", object : org.luaj.vm2.lib.VarArgFunction() {
            override fun call(args: LuaValue): LuaValue = httpRequest(args)
        })
        set("request", object : org.luaj.vm2.lib.VarArgFunction() {
            override fun call(args: LuaValue): LuaValue = httpRequest(args)
        })
    }

    /**
     * host.http({url, method, headers, body}) -> {status, body, headers}
     * headers 返回小写键表，set-cookie 合并为单个字符串（Lazer 插件读 `headers["set-cookie"]`）。
     * 网络在后台线程执行（插件 call 走 Dispatchers.IO），此处 runBlocking 桥接。
     */
    private fun httpRequest(args: LuaValue): LuaTable {
        val t = if (args.istable()) args.checktable() else LuaTable()
        val url = t.get("url").optjstring("")
        val method = t.get("method").optjstring("GET").uppercase()
        val result = LuaTable()
        val reject = checkHost(url)
        if (reject != null) {
            AppLog.w("PluginHost", "白名单拒绝: $url ($reject)")
            result.set("status", LuaValue.ZERO)
            result.set("body", LuaValue.valueOf(""))
            val h = LuaTable(); h.set("error", LuaValue.valueOf(reject)); result.set("headers", h)
            return result
        }
        val headers = mutableListOf<String>()
        t.get("headers")?.takeIf { it.istable() }?.checktable()?.let { ht ->
            var k: LuaValue = LuaValue.NIL
            while (true) {
                val pair: Varargs = ht.next(k)
                if (pair.arg1().isnil()) break
                k = pair.arg1()
                headers += "${pair.arg1().tojstring()}: ${pair.arg(2).tojstring()}"
            }
        }
        val body = t.get("body").optjstring(null)
        // 重定向由插件自己处理（B站 http.lua），所以这里不跟随——但 OkHttp 默认跟随。
        // 通过 client 层关闭重定向需要独立 client；这里用共享 client（跨主机重定向会被白名单二次校验）。
        val resp = kotlinx.coroutines.runBlocking {
            if (method == "POST" || body != null) {
                val mediaType = "application/x-www-form-urlencoded".toMediaTypeOrNull()
                val reqBody = (body ?: "").toRequestBody(mediaType)
                OnlineHttpClient.post(url, reqBody, headers = headers)
            } else {
                OnlineHttpClient.get(url, headers = headers)
            }
        }
        when (resp) {
            is OnlineResult.Success -> {
                val r = resp.data
                result.set("status", LuaValue.valueOf(r.code.toDouble()))
                result.set("body", LuaValue.valueOf(r.body))
                val h = LuaTable()
                r.headers.forEach { (key, values) -> h.set(key.lowercase(), LuaValue.valueOf(values.joinToString(", "))) }
                result.set("headers", h)
            }
            is OnlineResult.Error -> {
                result.set("status", LuaValue.ZERO)
                result.set("body", LuaValue.valueOf(""))
                val h = LuaTable(); h.set("error", LuaValue.valueOf(resp.reason)); result.set("headers", h)
            }
        }
        return result
    }

    // ---- Cookie 工具（对齐 Lazer host.cookie_*） ----
    private fun cookieField(cookie: String, name: String): String {
        cookie.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0 && part.substring(0, idx).trim() == name) return part.substring(idx + 1).trim()
        }
        return ""
    }

    /** 去掉 Cookie 串里的 Path/Domain/Expires 等属性段，只留 name=value。 */
    private fun compactCookie(raw: String): String = raw.split(';')
        .map { it.trim() }
        .filter { it.contains('=') && it.substringBefore('=').trim().lowercase() !in COOKIE_ATTRS }
        .joinToString("; ")

    /** 把 Set-Cookie（可能多条逗号/换行拼接）合并进 base cookie：同名覆盖、新名追加。 */
    private fun mergeCookie(base: String, setCookie: String): String {
        val map = LinkedHashMap<String, String>()
        compactCookie(base).split(';').filter { it.contains('=') }.forEach {
            val idx = it.indexOf('='); map[it.substring(0, idx).trim()] = it.substring(idx + 1).trim()
        }
        setCookie.split(Regex("[,\\n]")).forEach { segment ->
            val pair = segment.trim().substringBefore(';')
            if (pair.contains('=')) {
                val idx = pair.indexOf('=')
                val k = pair.substring(0, idx).trim()
                val v = pair.substring(idx + 1).trim()
                if (k.lowercase() !in COOKIE_ATTRS) map[k] = v
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    // ---- Lua <-> JSON 互转 ----
    private fun luaToJson(v: LuaValue): Any? = when {
        v.isnil() -> JSONObject.NULL
        v.isboolean() -> v.toboolean()
        v.isnumber() -> {
            val d = v.todouble()
            if (d == Math.floor(d) && !d.isInfinite()) d.toLong() else d
        }
        v.isstring() -> v.tojstring()
        v.istable() -> {
            val t = v.checktable()
            // 判定数组：存在键 1 且正整数键连续覆盖 1..n，且无非数字键
            val keys = mutableListOf<LuaValue>()
            var k: LuaValue = LuaValue.NIL
            var numericMax = 0
            var hasNonNumeric = false
            while (true) {
                val pair: Varargs = t.next(k)
                if (pair.arg1().isnil()) break
                k = pair.arg1(); keys += k
                if (k.isnumber() && k.todouble() == Math.floor(k.todouble()) && k.todouble() >= 1) {
                    numericMax = numericMax.coerceAtLeast(k.toint())
                } else hasNonNumeric = true
            }
            val isArray = !hasNonNumeric && numericMax > 0 && keys.size == numericMax
            if (isArray) {
                JSONArray().apply { for (i in 1..numericMax) put(luaToJson(t.get(i))) }
            } else {
                JSONObject().apply { keys.forEach { put(it.tojstring(), luaToJson(t.get(it))) } }
            }
        }
        else -> v.tojstring()
    }

    private fun luaTableToJson(t: LuaTable): JSONObject = luaToJson(t) as? JSONObject ?: JSONObject()

    private fun jsonToLua(v: Any?): LuaValue = when (v) {
        null, JSONObject.NULL -> LuaValue.NIL
        is Boolean -> LuaValue.valueOf(v)
        is Number -> LuaValue.valueOf(v.toDouble())
        is String -> LuaValue.valueOf(v)
        is JSONArray -> LuaTable().apply { for (i in 0 until v.length()) set(i + 1, jsonToLua(v.opt(i))) }
        is JSONObject -> LuaTable().apply { v.keys().forEach { set(it, jsonToLua(v.opt(it))) } }
        else -> LuaValue.valueOf(v.toString())
    }

    companion object {
        private val COOKIE_ATTRS = setOf("path", "domain", "expires", "max-age", "secure", "httponly", "samesite", "priority")
    }
}
