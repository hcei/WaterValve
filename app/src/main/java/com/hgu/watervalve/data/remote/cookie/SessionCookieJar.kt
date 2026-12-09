package com.hgu.watervalve.data.remote.cookie

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.util.Constants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OkHttp [CookieJar] 实现，用于认证链路中的 `ykt.hgu.edu.cn` SESSION Cookie 管理。
 *
 * 持久化统一由 [AuthRepository] 在 `sessionEpoch` 校验通过后随认证会话单事务落盘，
 * 本类不再在异步响应回调中私自写盘，彻底消除退登后飞行中响应的幽灵写回。
 */
@Singleton
class SessionCookieJar @Inject constructor(
    private val sessionManager: AuthSessionStore,
) : CookieJar {

    private val sessionCookieName = "SESSION"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** 内存缓存，避免每次 loadForRequest 都走 DataStore 的 suspend 读取 */
    @Volatile
    private var cachedCookieValue: String? = null

    /** init 协程是否已完成或已被实时响应/清理覆盖 */
    @Volatile
    private var restoredFromStore = false

    init {
        // 启动时从 DataStore 恢复缓存（不覆盖已到达的新 Cookie 或主动清理）
        scope.launch {
            val stored = runCatching { sessionManager.sessionCookie.first() }.getOrNull()
            synchronized(lock) {
                if (!restoredFromStore && cachedCookieValue == null) {
                    cachedCookieValue = stored
                }
                restoredFromStore = true
            }
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!url.host.equals(Constants.YKT_HOST, ignoreCase = true)) return
        for (cookie in cookies) {
            if (cookie.name.equals(sessionCookieName, ignoreCase = true)) {
                val rawValue = cookie.value
                synchronized(lock) {
                    cachedCookieValue = rawValue
                    restoredFromStore = true
                }
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        // 防冷启动竞态：异步恢复未完成时同步兜底一次（loadForRequest 在 OkHttp IO 线程，可阻塞）
        if (!restoredFromStore) {
            val loaded = runBlocking {
                withTimeoutOrNull(2_000) {
                    sessionManager.sessionCookie.first()
                }
            }
            synchronized(lock) {
                if (!restoredFromStore && cachedCookieValue == null) {
                    cachedCookieValue = loaded
                }
                restoredFromStore = true
            }
        }

        if (!url.host.equals(Constants.YKT_HOST, ignoreCase = true)) return emptyList()

        val value = synchronized(lock) { cachedCookieValue } ?: return emptyList()

        return listOf(
            Cookie.Builder()
                .name(sessionCookieName)
                .value(value)
                .domain(url.host)
                .path("/")
                .build()
        )
    }

    /** 供外部或单测读取当前内存 SESSION Cookie，交由 AuthRepository 同事务落盘 */
    fun currentCookie(): String? = synchronized(lock) { cachedCookieValue }

    /** 供外部手动设置内存 Cookie 值（不私自异步写盘） */
    fun setCookie(value: String) {
        synchronized(lock) {
            cachedCookieValue = value
            restoredFromStore = true
        }
    }

    /**
     * 仅清内存缓存；DataStore 持久化清理由调用方在事务内负责。
     */
    fun clearCookie() {
        synchronized(lock) {
            cachedCookieValue = null
            restoredFromStore = true
        }
    }
}
