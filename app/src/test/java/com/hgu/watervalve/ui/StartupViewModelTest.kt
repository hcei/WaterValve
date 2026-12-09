package com.hgu.watervalve.ui

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CachedRsaKey
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.cas.CasAuthClient
import com.hgu.watervalve.data.remote.cookie.SessionCookieJar
import com.hgu.watervalve.data.remote.crypto.UwcCrypto
import com.hgu.watervalve.data.repository.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class StartupViewModelTest {

    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeAuthStore(
        initialUwc: String? = null,
        initialUis: String? = null,
        initialTgc: String? = null,
        initialTgcUnhealthy: Boolean = false,
    ) : AuthSessionStore {
        val uis = MutableStateFlow(initialUis)
        val uwc = MutableStateFlow(initialUwc)
        val cookie = MutableStateFlow<String?>(null)
        val tgc = MutableStateFlow(initialTgc)
        val casSessionFlow = MutableStateFlow<String?>(null)
        val casDouble = MutableStateFlow<String?>(null)
        val unhealthy = MutableStateFlow(initialTgcUnhealthy)
        val studentId = MutableStateFlow<String?>("20230001")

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
        }
        override suspend fun setCasTgcUnhealthy(unhealthy: Boolean) { this.unhealthy.value = unhealthy }
        override suspend fun saveUserInfo(accNum: String, epId: String, userId: String, perCode: String) {}
        override suspend fun saveRememberedStudentId(studentId: String) { this.studentId.value = studentId }
        override suspend fun getCachedRsaPublicKey(): CachedRsaKey? = null
        override suspend fun saveRsaPublicKey(exponentHex: String, modulusHex: String, updatedAtMillis: Long) {}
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
        var onLoginByToken: suspend () -> Response<Map<String, Any>> = {
            val json = """{"code":1,"data":{"token":"uwc-new","accNum":"1001","epId":1,"userId":"99","perCode":"20230001"}}"""
            Response.success(mapOf("resultMap" to UwcCrypto.encrypt(json)))
        },
    ) : UwcApiService {
        override suspend fun casLogin(
            ticket: String, service: String, auth: String, sign: String,
            nonce: String, timestamp: String, charset: String,
        ): Response<Unit> = Response.success(Unit)
        override suspend fun getUisToken(): Response<Map<String, Any>> =
            Response.success(mapOf("data" to mapOf("value" to "uis-jwt")))
        override suspend fun loginByToken(
            token: String, timestamp: String, nonceStr: String, paramStr: String,
        ): Response<Map<String, Any>> = onLoginByToken()
        override suspend fun queryCustom(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> = error("unused")
        override suspend fun getSysInfo(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> = error("unused")
        override suspend fun openValueOnline(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> = error("unused")
        override suspend fun closeValueOnline(uwcToken: String, timestamp: String, nonceStr: String, paramStr: String): Response<Map<String, Any>> = error("unused")
    }

    private fun buildAuthRepo(store: AuthSessionStore, api: UwcApiService): AuthRepository {
        val client = OkHttpClient()
        val jar = SessionCookieJar(store)
        val casClient = CasAuthClient(
            client = client,
            sessionStore = store,
        )
        return AuthRepository(api, store, jar, casClient, Dispatchers.IO)
    }

    private suspend fun awaitStatus(vm: StartupViewModel, predicate: (SessionStatus) -> Boolean) {
        repeat(60) {
            if (predicate(vm.sessionStatus.value)) return
            delay(20)
        }
    }

    @Test
    fun `cold start with uwcToken immediately authenticates without opening login modal`() = runBlocking {
        val store = FakeAuthStore(initialUwc = "uwc-ready")
        val vm = StartupViewModel(store, buildAuthRepo(store, FakeUwcApi()))

        awaitStatus(vm) { it is SessionStatus.Authenticated }
        assertEquals(SessionStatus.Authenticated, vm.sessionStatus.value)
        assertFalse(vm.isLoginModalOpen.value)
    }

    @Test
    fun `cold start without tickets enters unauthenticated and opens login modal`() = runBlocking {
        val store = FakeAuthStore()
        val vm = StartupViewModel(store, buildAuthRepo(store, FakeUwcApi()))

        awaitStatus(vm) { it is SessionStatus.Unauthenticated }
        assertEquals(SessionStatus.Unauthenticated(networkRetryBanner = false), vm.sessionStatus.value)
        assertTrue(vm.isLoginModalOpen.value)
    }

    @Test
    fun `cold start with uisToken restores silently and authenticates`() = runBlocking {
        val store = FakeAuthStore(initialUis = "valid-uis-jwt")
        val vm = StartupViewModel(store, buildAuthRepo(store, FakeUwcApi()))

        awaitStatus(vm) { it !is SessionStatus.Checking && it !is SessionStatus.Restoring }
        assertEquals(SessionStatus.Authenticated, vm.sessionStatus.value)
        assertEquals("uwc-new", store.uwc.value)
        assertFalse(vm.isLoginModalOpen.value)
    }

    @Test
    fun `transient network failure during restore sets networkRetryBanner true`() = runBlocking {
        val store = FakeAuthStore(initialUis = "valid-uis-jwt")
        val api = FakeUwcApi(onLoginByToken = { throw IOException("offline") })
        val vm = StartupViewModel(store, buildAuthRepo(store, api))

        awaitStatus(vm) { it is SessionStatus.Unauthenticated }
        assertEquals(SessionStatus.Unauthenticated(networkRetryBanner = true), vm.sessionStatus.value)
        assertTrue(vm.isLoginModalOpen.value)
    }

    @Test
    fun `onLoggedOut clears pending deep link and increments loginResetTick`() = runBlocking {
        val store = FakeAuthStore()
        val vm = StartupViewModel(store, buildAuthRepo(store, FakeUwcApi()))
        awaitStatus(vm) { it is SessionStatus.Unauthenticated }

        vm.emitDeepLink("dev-1", "qr-1")
        assertNotNull(vm.pendingDeepLink.value)
        val prevTick = vm.loginResetTick.value

        vm.onLoggedOut()
        assertNull(vm.pendingDeepLink.value)
        assertEquals(prevTick + 1, vm.loginResetTick.value)
        assertTrue(vm.isLoginModalOpen.value)
    }
}
