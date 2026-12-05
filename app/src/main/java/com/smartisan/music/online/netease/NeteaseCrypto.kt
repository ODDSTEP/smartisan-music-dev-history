package com.smartisan.music.online.netease

import org.json.JSONObject
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/**
 * [在线音乐·网易云] WEAPI / EAPI 请求加密。
 *
 * 移植自 NeteaseCloudMusicApi 生态的公开算法：
 * - WEAPI：JSON → AES-CBC(随机16字节密钥) → AES-CBC(固定密钥) → RSA(固定公钥) 出 encSecKey + params
 * - EAPI：path+payload+摘要 → AES-ECB(固定密钥) → hex 出 params
 *
 * 这些是兼容网易客户端协议的固定算法（非安全最佳实践），密钥为公开常量。
 * 纯 JVM 逻辑，可单测。
 */
object NeteaseCrypto {
    private const val WEAPI_KEY = "0CoJUm6Qyw8W8jud"
    private const val WEAPI_IV = "0102030405060708"
    private const val RSA_EXPONENT = "010001"
    private const val RSA_MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"

    private const val EAPI_KEY = "e82ckenh8dichen8"

    /** WEAPI 加密：返回 (params, encSecKey)。 */
    fun weapi(payload: JSONObject): Pair<String, String> = weapi(payload.toString())

    fun weapi(payloadJson: String): Pair<String, String> {
        val secret = randomKey(16)
        var enc = aesCbcEncrypt(payloadJson, WEAPI_KEY, WEAPI_IV)
        enc = aesCbcEncrypt(enc, secret, WEAPI_IV)
        val encSecKey = rsaEncrypt(reverse(secret))
        return enc to encSecKey
    }

    /** EAPI 加密：给定 API path（/api/...）与 payload，返回 params。 */
    fun eapi(path: String, payload: JSONObject): String = eapi(path, payload.toString())

    fun eapi(path: String, payloadJson: String): String {
        val message = "nobody${path}use${payloadJson}md5forencrypt"
        val digest = md5(message)
        val data = "$path-36cd479b6b5-$payloadJson-36cd479b6b5-$digest"
        return aesEcbEncrypt(data, EAPI_KEY).uppercase()
    }

    private fun randomKey(len: Int): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return (0 until len).map { chars[Random.nextInt(chars.length)] }.joinToString("")
    }

    private fun aesCbcEncrypt(data: String, key: String, iv: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(iv.toByteArray(Charsets.UTF_8)),
        )
        return Base64.getEncoder().encodeToString(cipher.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    private fun aesEcbEncrypt(data: String, key: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"))
        return cipher.doFinal(data.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun rsaEncrypt(text: String): String {
        val hex = text.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        val num = java.math.BigInteger(hex, 16)
        val exp = java.math.BigInteger(RSA_EXPONENT, 16)
        val mod = java.math.BigInteger(RSA_MODULUS, 16)
        val result = num.modPow(exp, mod).toString(16)
        return result.padStart(256, '0')
    }

    private fun reverse(s: String): String = s.reversed()

    fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
