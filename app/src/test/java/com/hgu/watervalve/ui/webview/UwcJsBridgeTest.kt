package com.hgu.watervalve.ui.webview

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

/**
 * UwcJsBridge 单元测试。
 *
 * 包含：
 * - buildTokenInjectionJs：token/userInfo 值含 ' " \ 和换行时，
 *   注入脚本中的值必须是 gson 生成的合法 JSON 字面量（setItem 语句结构完整）；
 * - parseUrl：畸形输入（不匹配前缀、畸形 JSON）返回 null 不抛异常；
 * - parseUrl：正常解析 com.hzsun.h5call://?paramjson=... 得到 action/callback。
 */
class UwcJsBridgeTest {

    private val gson = Gson()

    // ═══════════════════════════════════════════════════════════
    // buildTokenInjectionJs：特殊字符转义
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `token with single quote is injected as gson escaped JSON literal`() {
        val token = "it's"
        val js = UwcJsBridge.buildTokenInjectionJs(uwcToken = token)

        // Gson 默认 HTML-safe 转义：' → \u0027，输出中不应出现原始单引号形式的值
        assertTrue(js.contains("\\u0027"))

        // setItem 语句结构完整：key 与 value 均为 gson 生成的 JSON 字面量
        val expected = "localStorage.setItem(${gson.toJson("uwcToken")},${gson.toJson(token)});"
        assertTrue(js.contains(expected))
    }

    @Test
    fun `token with double quote backslash and newline does not break script`() {
        val token = "a\"b\\c\nd"
        val js = UwcJsBridge.buildTokenInjectionJs(uwcToken = token)

        // 值必须以 gson 转义后的形式出现（\" \\ \n）
        assertTrue(js.contains(gson.toJson(token)))

        // 换行必须被转义，注入脚本中不允许出现原始换行符
        assertFalse(js.contains('\n'))

        // setItem 语句结构完整
        val expected = "localStorage.setItem(${gson.toJson("uwcToken")},${gson.toJson(token)});"
        assertTrue(js.contains(expected))
    }

    @Test
    fun `all special chars in token produce single complete setItem statement`() {
        val token = "'\"\\\n"
        val js = UwcJsBridge.buildTokenInjectionJs(uwcToken = token)

        // 语句完整且只出现一次
        val expected = "localStorage.setItem(${gson.toJson("uwcToken")},${gson.toJson(token)});"
        assertEquals(1, js.split(expected).size - 1)

        // 脚本框架完整（IIFE + try/catch 收尾）
        assertTrue(js.startsWith("(function(){try{"))
        assertTrue(js.endsWith("})();"))
    }

    @Test
    fun `userInfo keys and values are injected as gson JSON literals`() {
        val js = UwcJsBridge.buildTokenInjectionJs(
            uwcToken = "t",
            userInfo = mapOf("uwcAccNum" to "v'lu\"e\\x"),
        )

        val expected =
            "localStorage.setItem(${gson.toJson("uwcAccNum")},${gson.toJson("v'lu\"e\\x")});"
        assertTrue(js.contains(expected))
    }

    @Test
    fun `uisToken wxMark isSdk statements remain intact`() {
        val js = UwcJsBridge.buildTokenInjectionJs(uwcToken = "t", uisToken = "u\"i's")

        assertTrue(js.contains("localStorage.setItem(${gson.toJson("uisToken")},${gson.toJson("u\"i's")});"))
        assertTrue(js.contains("localStorage.setItem(${gson.toJson("uiastoken")},${gson.toJson("u\"i's")});"))
        assertTrue(js.contains("localStorage.setItem(${gson.toJson("wxMark")},${gson.toJson("1")});"))
        assertTrue(js.contains("localStorage.setItem(${gson.toJson("isSdk")},${gson.toJson("true")});"))
    }

    @Test
    fun `wx mock logic remains untouched`() {
        val js = UwcJsBridge.buildTokenInjectionJs(uwcToken = "t")
        assertTrue(js.contains("window.wx={ready:function(cb){if(cb)cb()},"))
        assertTrue(js.contains("console.log('[UwcJsBridge] wx mock installed');"))
    }

    // ═══════════════════════════════════════════════════════════
    // parseUrl：畸形输入容错
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `parseUrl returns null for non h5call prefix`() {
        assertNull(UwcJsBridge.parseUrl("https://ykt.hgu.edu.cn/uwc_webapp/?paramjson=%7B%7D"))
        assertNull(UwcJsBridge.parseUrl("http://example.com/?paramjson=%7B%7D"))
        assertNull(UwcJsBridge.parseUrl("com.hzsun.other://?paramjson=%7B%7D"))
        assertNull(UwcJsBridge.parseUrl(""))
    }

    @Test
    fun `parseUrl returns null for malformed json in paramjson`() {
        // 解码后为 "{bad"（截断的 JSON）
        val truncated = "com.hzsun.h5call://?paramjson=" + URLEncoder.encode("{bad", "UTF-8")
        assertNull(UwcJsBridge.parseUrl(truncated))

        // 解码后为 "not json"（非对象）
        val notJson = "com.hzsun.h5call://?paramjson=" + URLEncoder.encode("not json", "UTF-8")
        assertNull(UwcJsBridge.parseUrl(notJson))
    }

    @Test
    fun `parseUrl returns null when paramjson missing`() {
        assertNull(UwcJsBridge.parseUrl("com.hzsun.h5call://?foo=bar"))
        assertNull(UwcJsBridge.parseUrl("com.hzsun.h5call://"))
    }

    // ═══════════════════════════════════════════════════════════
    // parseUrl：正常解析
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `parseUrl extracts action and callback from valid h5call url`() {
        val json = """{"action":"openScan","callback":"sendWaterResult","data":{}}"""
        val url = "com.hzsun.h5call://?paramjson=" + URLEncoder.encode(json, "UTF-8")

        val result = UwcJsBridge.parseUrl(url)

        assertNotNull(result)
        assertEquals("openScan", result!!.action)
        assertEquals("sendWaterResult", result.callback)
        assertTrue(result.data.isEmpty())
        assertEquals(json, result.rawJson)
    }
}
