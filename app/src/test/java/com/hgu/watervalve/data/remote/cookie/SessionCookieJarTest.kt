package com.hgu.watervalve.data.remote.cookie

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CachedRsaKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCookieJarTest {

    private class RecordingAuthStore(initialCookie: String? = null) : AuthSessionStore {
        var saveSessionCookieCount = 0
        private val cookieFlow = MutableStateFlow(initialCookie)

        override val uisToken: Flow<String?> = MutableStateFlow(null)
        override val uwcToken: Flow<String?> = MutableStateFlow(null)
        override val sessionCookie: Flow<String?> = cookieFlow
        override val casTgc: Flow<String?> = MutableStateFlow(null)
        override val casSession: Flow<String?> = MutableStateFlow(null)
        override val casDoubleLogin: Flow<String?> = MutableStateFlow(null)
        override val casTgcUnhealthy: Flow<Boolean> = MutableStateFlow(false)
        override val rememberedStudentId: Flow<String?> = MutableStateFlow(null)

        override suspend fun saveUisToken(token: String) = Unit
        override suspend fun saveUwcToken(token: String) = Unit
        override suspend fun saveSessionCookie(cookie: String) {
            saveSessionCookieCount++
            cookieFlow.value = cookie
        }
        override suspend fun saveCasCookies(tgc: String?, session: String?, doubleLogin: String?) = Unit
        override suspend fun setCasTgcUnhealthy(unhealthy: Boolean) = Unit
        override suspend fun saveUserInfo(accNum: String, epId: String, userId: String, perCode: String) = Unit
        override suspend fun saveRememberedStudentId(studentId: String) = Unit
        override suspend fun getCachedRsaPublicKey(): CachedRsaKey? = null
        override suspend fun saveRsaPublicKey(exponentHex: String, modulusHex: String, updatedAtMillis: Long) = Unit
        override suspend fun clearAuthSession(keepStudentId: Boolean) = Unit
    }

    @Test
    fun `strict host check rejects lookalike domain and avoids async store write`() {
        val store = RecordingAuthStore()
        val jar = SessionCookieJar(store)
        val yktUrl = "https://ykt.hgu.edu.cn/uwc_web_app/".toHttpUrl()
        val evilUrl = "https://ykt.hgu.edu.cn.evil.com/steal".toHttpUrl()

        val evilCookie = Cookie.Builder().name("SESSION").value("bad").domain(evilUrl.host).build()
        jar.saveFromResponse(evilUrl, listOf(evilCookie))
        assertEquals(null, jar.currentCookie())

        val validCookie = Cookie.Builder().name("SESSION").value("good-session").domain(yktUrl.host).build()
        jar.saveFromResponse(yktUrl, listOf(validCookie))
        assertEquals("good-session", jar.currentCookie())
        // 不再在 saveFromResponse 中发起孤立异步写盘
        Thread.sleep(50)
        assertEquals(0, store.saveSessionCookieCount)

        // 注入请求仅命中精确 ykt.hgu.edu.cn 域名
        assertEquals(1, jar.loadForRequest(yktUrl).size)
        assertTrue(jar.loadForRequest(evilUrl).isEmpty())
    }
}
