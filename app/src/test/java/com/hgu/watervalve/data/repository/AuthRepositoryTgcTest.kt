package com.hgu.watervalve.data.repository

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CachedRsaKey
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.cas.CasAuthClient
import com.hgu.watervalve.data.remote.cas.CasEndpoints
import com.hgu.watervalve.data.remote.cookie.SessionCookieJar
import com.hgu.watervalve.data.remote.crypto.UwcCrypto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** Phase 2 纯 JVM 单测：验证 Compare-And-Refresh 单飞/顶号穿透、sessionEpoch 防幽灵写回、Gson Double(1.0) 与 TGC 边界。 */
class AuthRepositoryTgcTest {

    private class InMemoryAuthStore(
        initialUis: String? = null,
        initialUwc: String? = null,
        initialTgc: String? = null,
    ) : AuthSessionStore {
        val uis = MutableStateFlow(initialUis)
        val uwc = MutableStateFlow(initialUwc)
        val cookie = MutableStateFlow<String?>(null)
        val tgc = MutableStateFlow(initialTgc)
        val casSessionFlow = MutableStateFlow<String?>(null)
        val casDouble = MutableStateFlow<String?>(null)
        val unhealthy = MutableStateFlow(false)
        val studentId = MutableStateFlow<String?>(null)
        var rsaKey: CachedRsaKey? = null

        override val uisToken: Flow<String?> = uis
        override val uwcToken: Flow<String?> = uwc
        override val sessionCookie: Flow<String?> = cookie
        override val casTgc: Flow<String?> = tgc
        override val casSession: Flow<String?> = casSessionFlow
        override val casDoubleLogin: Flow<String?> = casDouble
        override val casTgcUnhealthy: Flow<Boolean> = unhealthy
        override val rememberedStudentId: Flow<String?> = studentId

        override suspend fun saveUisToken(token: String) { uis.value = token }
        override suspend fun saveUwcToken(token: String) { uwc.value = token }
        override suspend fun saveSessionCookie(cookie: String) { this.cookie.value = cookie }
        override suspend fun saveCasCookies(tgc: String?, session: String?, doubleLogin: String?) {
            if (!tgc.isNullOrBlank()) {
                this.tgc.value = tgc
                unhealthy.value = false
            }
            if (!session.isNullOrBlank()) casSessionFlow.value = session
            if (!doubleLogin.isNullOrBlank()) casDouble.value = doubleLogin
        }
        override suspend fun setCasTgcUnhealthy(unhealthy: Boolean) { this.unhealthy.value = unhealthy }
        override suspend fun saveUserInfo(accNum: String, epId: String, userId: String, perCode: String) {
            if (perCode.isNotBlank()) studentId.value = perCode
        }
        override suspend fun saveRememberedStudentId(studentId: String) { this.studentId.value = studentId }
        override suspend fun getCachedRsaPublicKey(): CachedRsaKey? = rsaKey
        override suspend fun saveRsaPublicKey(exponentHex: String, modulusHex: String, updatedAtMillis: Long) {
            rsaKey = CachedRsaKey(exponentHex, modulusHex, updatedAtMillis)
        }
        override suspend fun clearAuthSession(keepStudentId: Boolean) {
            uis.value = null
            uwc.value = null
            cookie.value = null
            tgc.value = null
            casSessionFlow.value = null
            casDouble.value = null
            unhealthy.value = false
            if (!keepStudentId) studentId.value = null
        }
    }

    private class FakeUwcApi(
        var onCasLogin: suspend (String) -> Response<Unit> = { Response.success(Unit) },
        var onGetUisToken: suspend () -> Response<Map<String, Any>> = {
            Response.success(mapOf("data" to mapOf("value" to "new-uis-jwt")))
        },
        var onLoginByToken: suspend (String) -> Response<Map<String, Any>> = {
            encryptedLoginResponse(codeJson = "1", token = "uwc-refreshed")
        },
    ) : UwcApiService {
        override suspend fun casLogin(
            ticket: String, service: String, auth: String, sign: String,
            nonce: String, timestamp: String, charset: String,
        ): Response<Unit> = onCasLogin(ticket)

        override suspend fun getUisToken(): Response<Map<String, Any>> = onGetUisToken()

        override suspend fun loginByToken(
            token: String, timestamp: String, nonceStr: String, paramStr: String,
        ): Response<Map<String, Any>> = onLoginByToken(token)

        override suspend fun queryCustom(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> =
            error("unused")
        override suspend fun getSysInfo(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> =
            error("unused")
        override suspend fun openValueOnline(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> =
            error("unused")
        override suspend fun closeValueOnline(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> =
            error("unused")
    }

    companion object {
        private fun encryptedLoginResponse(
            codeJson: String,
            token: String,
            perCode: String = "20230001",
        ): Response<Map<String, Any>> {
            val json = """{"code":$codeJson,"data":{"token":"$token","accNum":"1001","epId":1,"userId":"99","perCode":"$perCode"}}"""
            return Response.success(mapOf("resultMap" to UwcCrypto.encrypt(json)))
        }
    }

    private fun buildCasClient(server: MockWebServer, store: AuthSessionStore): CasAuthClient {
        val base = server.url("/").toString().trimEnd('/')
        return CasAuthClient(
            client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
            sessionStore = store,
            endpoints = CasEndpoints(
                loginUrl = "$base/cas/login",
                serviceUrl = "$base/uwc_web_app/",
                captchaUrl = "$base/cas/captcha.jpg",
                smsSendUrl = "$base/cas/sms",
                logoutUrl = "$base/cas/logout",
                defaultLoginJsUrl = "$base/cas/js/login.js",
                casHost = server.hostName,
                allowedHosts = setOf(server.hostName),
                allowHttpForTest = true,
            ),
            clock = { 100_000L },
        )
    }

    @Test
    fun `compare-and-refresh coalesces 5 concurrent callers with same staleToken and penetrates for new staleToken`() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            val store = InMemoryAuthStore(initialUis = "uis-1", initialUwc = "old-token")
            val calls = AtomicInteger(0)
            val gate = CompletableDeferred<Unit>()
            val api = FakeUwcApi(
                onLoginByToken = {
                    val c = calls.incrementAndGet()
                    if (c == 1) gate.await()
                    // 整数 1 会被 Gson 反序列化为 Double(1.0)
                    encryptedLoginResponse(codeJson = "1.0", token = "fresh-$c")
                },
            )
            val repo = AuthRepository(api, store, SessionCookieJar(store), buildCasClient(server, store), Dispatchers.IO)

            val deferreds = (1..5).map {
                async(Dispatchers.IO) { repo.refreshUwcToken(staleToken = "old-token") }
            }
            // 等待首个协程进入网络调用后放行
            while (calls.get() == 0) Thread.sleep(5)
            gate.complete(Unit)

            val results = deferreds.awaitAll()
            assertEquals(1, calls.get())
            assertTrue(results.all { it.getOrNull() == "fresh-1" })

            // 模拟单会话被异地顶号：传入刚拿到的 fresh-1 作为新的 staleToken，必须穿透重刷
            val second = repo.refreshUwcToken(staleToken = "fresh-1")
            assertEquals(2, calls.get())
            assertEquals("fresh-2", second.getOrNull())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `sessionEpoch blocks in-flight refresh from writing back after logout`() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setResponseCode(200)) // logout request
            val store = InMemoryAuthStore(initialUis = "uis-1", initialUwc = "old-token", initialTgc = "TGT-1")
            store.studentId.value = "20230001"
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val api = FakeUwcApi(
                onLoginByToken = {
                    started.complete(Unit)
                    release.await()
                    encryptedLoginResponse(codeJson = "1", token = "ghost-token")
                },
            )
            val repo = AuthRepository(api, store, SessionCookieJar(store), buildCasClient(server, store), Dispatchers.IO)

            val inFlight = async(Dispatchers.IO) { repo.refreshUwcToken(staleToken = "old-token") }
            started.await()

            // 飞行途中用户退出登录（保留学号）
            repo.logoutFromAuth(keepStudentId = true)
            release.complete(Unit)

            val res = inFlight.await()
            assertTrue(res.isFailure)
            // 本地不能被幽灵写回
            assertNull(store.uwcToken.first())
            assertNull(store.casTgc.first())
            assertEquals("20230001", store.rememberedStudentId.first())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `network exception never triggers TGC fallback or marks CASTGC unhealthy`() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            val store = InMemoryAuthStore(initialUis = "uis-1", initialTgc = "TGT-HEALTHY")
            val api = FakeUwcApi(onLoginByToken = { throw IOException("timeout") })
            val repo = AuthRepository(api, store, SessionCookieJar(store), buildCasClient(server, store), Dispatchers.IO)

            val res = repo.refreshUwcToken(staleToken = null, forceTgcFallback = true)
            assertTrue(res.isFailure)
            assertTrue(repo.isTransientFailure(res.exceptionOrNull()))
            assertEquals(0, server.requestCount)
            assertFalse(store.casTgcUnhealthy.first())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `401 UIS triggers TGC recovery on success and marks unhealthy on TgcExpired`() = runBlocking {
        val server = MockWebServer().apply { start() }
        try {
            val base = server.url("/").toString().trimEnd('/')
            val store = InMemoryAuthStore(initialUis = "expired-uis", initialTgc = "TGT-GOOD")
            val api = FakeUwcApi(
                onLoginByToken = { token ->
                    if (token == "expired-uis") {
                        Response.error(401, "unauthorized".toResponseBody("text/plain".toMediaType()))
                    } else {
                        encryptedLoginResponse(codeJson = "1", token = "uwc-via-tgc", perCode = "20238888")
                    }
                },
            )
            val repo = AuthRepository(api, store, SessionCookieJar(store), buildCasClient(server, store), Dispatchers.IO)

            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Set-Cookie", "CASTGC=TGT-ROTATED; Path=/cas/")
                    .addHeader("Location", "$base/uwc_web_app/?ticket=ST-SILENT"),
            )

            val recovered = repo.refreshUwcToken(forceTgcFallback = true)
            assertEquals("uwc-via-tgc", recovered.getOrNull())
            assertEquals("TGT-ROTATED", store.casTgc.first())
            assertEquals("20238888", store.rememberedStudentId.first())
            assertFalse(store.casTgcUnhealthy.first())

            // 模拟 UIS 业务 code=0 且 TGC 停留在登录页 -> 标废 cas_tgc_unhealthy
            store.uis.value = "bad-uis"
            api.onLoginByToken = { encryptedLoginResponse(codeJson = "0", token = "") }
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""<input name="execution" value="e1s1"/>"""),
            )
            val expired = repo.refreshUwcToken(forceTgcFallback = true)
            assertTrue(expired.exceptionOrNull() is UisTokenMissingException)
            assertTrue(store.casTgcUnhealthy.first())
        } finally {
            server.shutdown()
        }
    }
}
