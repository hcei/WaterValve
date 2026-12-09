package com.hgu.watervalve.data.remote.cas

import android.webkit.CookieManager
import com.hgu.watervalve.data.local.datastore.CasCookieBundle
import com.hgu.watervalve.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 从 WebView `CookieManager` 回收/清理 `cas.hgu.edu.cn` 与 `ykt.hgu.edu.cn` 的 Cookie。
 */
object CasCookieHarvester {

    private const val CAS_ROOT_URL = "https://${Constants.CAS_HOST}/"
    private const val CAS_PATH_URL = "https://${Constants.CAS_HOST}/cas/"

    /**
     * 先 `flush()` 再从 `cas.hgu.edu.cn` 与 `cas.hgu.edu.cn/cas/` 提取 `CASTGC`、`SESSION`、`sudy_doubleLogin`。
     * `/cas/` 路径优先（CAS 的 `CASTGC` 默认 Path 为 `/cas/`）。
     */
    fun harvestFromWebView(): CasCookieBundle = runCatching {
        val cm = CookieManager.getInstance()
        cm.flush()
        parseCookieHeaders(
            cm.getCookie(CAS_PATH_URL),
            cm.getCookie(CAS_ROOT_URL),
        )
    }.getOrDefault(CasCookieBundle())

    /** 纯 Kotlin `Cookie` 头解析（支持多条按优先级靠前者覆盖后者），便于 JVM 单测。 */
    fun parseCookieHeaders(vararg headers: String?): CasCookieBundle {
        var tgc: String? = null
        var session: String? = null
        var doubleLogin: String? = null

        for (header in headers) {
            if (header.isNullOrBlank()) continue
            for (part in header.split(';')) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                val name = part.substring(0, eq).trim()
                val value = part.substring(eq + 1).trim()
                if (value.isEmpty()) continue
                when {
                    name.equals("CASTGC", ignoreCase = true) && tgc == null -> tgc = value
                    name.equals("SESSION", ignoreCase = true) && session == null -> session = value
                    name.equals("sudy_doubleLogin", ignoreCase = true) && doubleLogin == null -> doubleLogin = value
                }
            }
        }
        return CasCookieBundle(tgc = tgc, session = session, doubleLogin = doubleLogin)
    }

    /**
     * 在启动 `CasWebViewFallback` 前清理 WebView 中旧的 CAS / YKT Cookie 并 `flush()`，
     * 防止 TGC 过期或切号时串用旧票据。
     */
    suspend fun clearAllWebViewCookies(timeoutMs: Long = 2_000L) {
        withContext(Dispatchers.Main) {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.removeAllCookies {
                            runCatching { cm.flush() }
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(Unit)
                    }
                }
            }
        }
    }
}
