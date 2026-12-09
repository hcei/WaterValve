package com.hgu.watervalve.data.repository

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CachedRsaKey
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.crypto.UwcCrypto
import com.hgu.watervalve.ui.valve.isValveAlreadyStoppedMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

/**
 * 在线开/关阀仓库单元测试：覆盖加密解析、Gson Double(1.0) 兼容、单会话刷新重试与容错边界。
 */
class ValveControlRepositoryTest {

    private class FakeSessionStore(
        initialToken: String? = "uwc-token-1",
        initialAccNum: String? = "1001",
    ) : AuthSessionStore {
        val uis = MutableStateFlow<String?>(null)
        val uwc = MutableStateFlow(initialToken)
        val cookie = MutableStateFlow<String?>(null)
        val tgc = MutableStateFlow<String?>(null)
        val casSessionFlow = MutableStateFlow<String?>(null)
        val casDouble = MutableStateFlow<String?>(null)
        val unhealthy = MutableStateFlow(false)
        val studentId = MutableStateFlow<String?>(null)
        val accNumFlow = MutableStateFlow(initialAccNum)

        override val uisToken: Flow<String?> = uis
        override val uwcToken: Flow<String?> = uwc
        override val sessionCookie: Flow<String?> = cookie
        override val casTgc: Flow<String?> = tgc
        override val casSession: Flow<String?> = casSessionFlow
        override val casDoubleLogin: Flow<String?> = casDouble
        override val casTgcUnhealthy: Flow<Boolean> = unhealthy
        override val rememberedStudentId: Flow<String?> = studentId
        override val userAccNum: Flow<String?> = accNumFlow

        override suspend fun saveUisToken(token: String) { uis.value = token }
        override suspend fun saveUwcToken(token: String) { uwc.value = token }
        override suspend fun saveSessionCookie(cookie: String) { this.cookie.value = cookie }
        override suspend fun saveCasCookies(tgc: String?, session: String?, doubleLogin: String?) {}
        override suspend fun setCasTgcUnhealthy(unhealthy: Boolean) {}
        override suspend fun saveUserInfo(accNum: String, epId: String, userId: String, perCode: String) {
            accNumFlow.value = accNum
        }
        override suspend fun saveRememberedStudentId(studentId: String) {}
        override suspend fun getCachedRsaPublicKey(): CachedRsaKey? = null
        override suspend fun saveRsaPublicKey(exponentHex: String, modulusHex: String, updatedAtMillis: Long) {}
        override suspend fun clearAuthSession(keepStudentId: Boolean) {
            uwc.value = null
            accNumFlow.value = null
        }
    }

    private class FakeValveApi(
        var onOpen: suspend (token: String, paramStr: String) -> Response<Map<String, Any>> = { _, _ ->
            error("unexpected open")
        },
        var onClose: suspend (token: String, paramStr: String) -> Response<Map<String, Any>> = { _, _ ->
            error("unexpected close")
        },
    ) : UwcApiService {
        override suspend fun casLogin(
            ticket: String, service: String, auth: String, sign: String,
            nonce: String, timestamp: String, charset: String,
        ): Response<Unit> = error("unused")
        override suspend fun getUisToken(): Response<Map<String, Any>> = error("unused")
        override suspend fun loginByToken(
            token: String, timestamp: String, nonceStr: String, paramStr: String,
        ): Response<Map<String, Any>> = error("unused")
        override suspend fun queryCustom(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> =
            error("unused")
        override suspend fun getSysInfo(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> =
            error("unused")

        override suspend fun openValueOnline(
            uwcToken: String, timestamp: String, nonceStr: String, paramStr: String,
        ): Response<Map<String, Any>> = onOpen(uwcToken, paramStr)

        override suspend fun closeValueOnline(
            uwcToken: String, timestamp: String, nonceStr: String, paramStr: String,
        ): Response<Map<String, Any>> = onClose(uwcToken, paramStr)
    }

    private fun encryptedResponse(innerJson: String): Response<Map<String, Any>> =
        Response.success(mapOf("resultMap" to UwcCrypto.encrypt(innerJson)))

    @Test
    fun `extractDeviceSn parses sn from standard qr url`() {
        val qr = "https://ykt.hgu.edu.cn/uwc_webapp/#/?sn=10B7FB1322F5"
        assertEquals("10B7FB1322F5", ValveControlRepository.extractDeviceSn(qr))
    }

    @Test
    fun `extractDeviceSn stops at ampersand`() {
        val qr = "https://ykt.hgu.edu.cn/uwc_webapp/#/?sn=ABC123&extra=x"
        assertEquals("ABC123", ValveControlRepository.extractDeviceSn(qr))
    }

    @Test
    fun `extractDeviceSn returns null when sn missing`() {
        assertNull(ValveControlRepository.extractDeviceSn("https://ykt.hgu.edu.cn/uwc_webapp/#/"))
        assertNull(ValveControlRepository.extractDeviceSn(""))
        assertNull(ValveControlRepository.extractDeviceSn("plain-text-device"))
    }

    @Test
    fun `extractDeviceSn returns null when sn blank`() {
        assertNull(ValveControlRepository.extractDeviceSn("https://x/#/?sn=&a=1"))
    }

    @Test
    fun `normalizeServerTimestamp preserves exact integer from Double scientific notation`() {
        val gsonDouble: Any = 1733660123456.0
        assertEquals("1733660123456", ValveControlRepository.normalizeServerTimestamp(gsonDouble))
        assertEquals("1733660123456", ValveControlRepository.normalizeServerTimestamp(1733660123456L))
        assertEquals("1733660123456", ValveControlRepository.normalizeServerTimestamp(" 1733660123456 "))
        assertEquals("1733660123456", ValveControlRepository.normalizeServerTimestamp("1.733660123456E12"))
        assertNull(ValveControlRepository.normalizeServerTimestamp(null))
        assertNull(ValveControlRepository.normalizeServerTimestamp("   "))
    }

    @Test
    fun `parseServerTimestampLong parses normalized strings and rejects invalid inputs`() {
        assertEquals(1733660123456L, ValveControlRepository.parseServerTimestampLong("1733660123456"))
        assertEquals(1733660123456L, ValveControlRepository.parseServerTimestampLong("1.733660123456E12"))
        assertNull(ValveControlRepository.parseServerTimestampLong(null))
        assertNull(ValveControlRepository.parseServerTimestampLong(""))
        assertNull(ValveControlRepository.parseServerTimestampLong("not-a-timestamp"))
    }

    @Test
    fun `isValveAlreadyStoppedMessage rejects network errors and accepts stopped hints`() {
        assertFalse(isValveAlreadyStoppedMessage("连接已关闭"))
        assertFalse(isValveAlreadyStoppedMessage("关闭失败，请稍后重试"))
        assertFalse(isValveAlreadyStoppedMessage("请求超时，水阀关闭未确认"))
        assertFalse(isValveAlreadyStoppedMessage(""))
        assertTrue(isValveAlreadyStoppedMessage("水阀已关闭"))
        assertTrue(isValveAlreadyStoppedMessage("设备未开启，无需关闭"))
        assertTrue(isValveAlreadyStoppedMessage("本次出水已结束"))
    }

    @Test
    fun `openValveOnline succeeds with Gson Double code and normalizes serverTimestamp`() = runBlocking {
        val store = FakeSessionStore(initialToken = "tok-1", initialAccNum = "1001")
        val api = FakeValveApi(
            onOpen = { token, paramStr ->
                assertEquals("tok-1", token)
                val reqJson = UwcCrypto.decrypt(paramStr)
                assertTrue(reqJson.contains("SN123"))
                assertTrue(reqJson.contains("1001"))
                // code 为 1.0，data.timestamp 为长整型数值
                encryptedResponse("""{"code":1.0,"data":{"timestamp":1733660123456}}""")
            },
        )
        val repo = ValveControlRepository(api, store) { Result.success(Unit) }

        val res = repo.openValveOnline("SN123")
        assertTrue(res is ValveOpenResult.Success)
        assertEquals("1733660123456", (res as ValveOpenResult.Success).serverTimestamp)
    }

    @Test
    fun `openValveOnline refreshes single session on login or token error and retries once`() = runBlocking {
        val store = FakeSessionStore(initialToken = "stale-tok", initialAccNum = "1001")
        val seenTokens = mutableListOf<String>()
        val api = FakeValveApi(
            onOpen = { token, _ ->
                seenTokens += token
                if (token == "stale-tok") {
                    encryptedResponse("""{"code":0,"msg":"账号已在别处登录，请重新登录"}""")
                } else {
                    encryptedResponse("""{"code":1,"data":"{\"timestamp\":\"1733660999000\"}"}""")
                }
            },
        )
        var refreshedStale: String? = null
        val repo = ValveControlRepository(api, store) { stale ->
            refreshedStale = stale
            store.saveUwcToken("fresh-tok")
            Result.success(Unit)
        }

        val res = repo.openValveOnline("SN999")
        assertEquals("stale-tok", refreshedStale)
        assertEquals(listOf("stale-tok", "fresh-tok"), seenTokens)
        assertEquals(ValveOpenResult.Success("1733660999000"), res)
    }

    @Test
    fun `openValveOnline refreshes on HTTP 401 and falls back to app when refresh fails`() = runBlocking {
        val store = FakeSessionStore(initialToken = "tok-401", initialAccNum = "1001")
        val api = FakeValveApi(
            onOpen = { _, _ ->
                Response.error(401, "unauthorized".toResponseBody("text/plain".toMediaType()))
            },
        )
        var refreshCalled = false
        val repo = ValveControlRepository(api, store) {
            refreshCalled = true
            Result.failure(IllegalStateException("expired"))
        }

        val res = repo.openValveOnline("SN1")
        assertTrue(refreshCalled)
        assertTrue(res is ValveOpenResult.Failure)
        assertTrue((res as ValveOpenResult.Failure).shouldOpenApp)
    }

    @Test
    fun `openValveOnline returns shouldOpenApp without network when unauthenticated`() = runBlocking {
        val store = FakeSessionStore(initialToken = null, initialAccNum = "1001")
        var called = false
        val api = FakeValveApi(onOpen = { _, _ -> called = true; error("should not call") })
        val repo = ValveControlRepository(api, store) { Result.success(Unit) }

        val res = repo.openValveOnline("SN1")
        assertFalse(called)
        assertTrue(res is ValveOpenResult.Failure)
        assertTrue((res as ValveOpenResult.Failure).shouldOpenApp)
    }

    @Test
    fun `closeValveOnline validates timestamp, retries token失效, and handles bad json`() = runBlocking {
        val store = FakeSessionStore(initialToken = "tok-a", initialAccNum = "1001")
        val api = FakeValveApi(
            onClose = { token, _ ->
                if (token == "tok-a") {
                    encryptedResponse("""{"code":0,"errMsg":"Token失效"}""")
                } else {
                    encryptedResponse("""{"code":1.0}""")
                }
            },
        )
        val repo = ValveControlRepository(api, store) {
            store.saveUwcToken("tok-b")
            Result.success(Unit)
        }

        val missingTs = repo.closeValveOnline("SN1", null)
        assertTrue(missingTs is ValveCloseResult.Failure)
        assertFalse((missingTs as ValveCloseResult.Failure).shouldOpenApp)

        val ok = repo.closeValveOnline("SN1", "1733660123456")
        assertEquals(ValveCloseResult.Success, ok)

        // 坏 JSON 响应不会崩溃且返回可恢复失败
        api.onClose = { _, _ -> encryptedResponse("not-valid-json") }
        val malformed = repo.closeValveOnline("SN1", "1733660123456")
        assertTrue(malformed is ValveCloseResult.Failure)
        assertFalse((malformed as ValveCloseResult.Failure).shouldOpenApp)
    }
}
