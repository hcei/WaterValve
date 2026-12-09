package com.hgu.watervalve.data.repository

import com.hgu.watervalve.data.local.datastore.DeviceSyncStateStore
import com.hgu.watervalve.data.local.db.DeviceDao
import com.hgu.watervalve.data.remote.api.DeviceSyncApiService
import com.hgu.watervalve.domain.model.Device
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class DeviceSyncRepositoryTest {

    private class FakeDeviceDao(initial: List<Device> = emptyList()) : DeviceDao {
        private val items = LinkedHashMap<String, Device>().apply {
            initial.forEach { put(it.id, it) }
        }
        private val flow = MutableStateFlow(initial)

        private fun emit() {
            flow.value = items.values.sortedWith(
                compareByDescending<Device> { it.isFavorite }.thenBy { it.displayOrder }
            )
        }

        override fun observeAll(): Flow<List<Device>> = flow

        override fun observeFavorites(): Flow<List<Device>> = flow

        override suspend fun getById(id: String): Device? = items[id]

        override suspend fun upsert(device: Device) {
            items[device.id] = device
            emit()
        }

        override suspend fun upsertAll(devices: List<Device>) {
            devices.forEach { items[it.id] = it }
            emit()
        }

        override suspend fun update(device: Device) {
            if (items.containsKey(device.id)) {
                items[device.id] = device
                emit()
            }
        }

        override suspend fun delete(device: Device) {
            items.remove(device.id)
            emit()
        }

        override suspend fun getMaxDisplayOrder(): Int? = items.values.maxOfOrNull { it.displayOrder }

        override suspend fun updateFavoriteDisplayOrder(id: String, displayOrder: Int) {
            val existing = items[id] ?: return
            if (existing.isFavorite) {
                items[id] = existing.copy(displayOrder = displayOrder)
                emit()
            }
        }

        override suspend fun getAllSync(): List<Device> =
            items.values.sortedBy { it.displayOrder }

        override suspend fun deleteAll() {
            items.clear()
            emit()
        }
    }

    private class FakeSyncStateStore(
        var dirty: Boolean = false,
        var banned: Boolean = false,
        var banReason: String = "",
    ) : DeviceSyncStateStore {
        override suspend fun isDevicesDirty(): Boolean = dirty
        override suspend fun setDevicesDirty(dirty: Boolean) { this.dirty = dirty }
        override suspend fun setBanned(banned: Boolean, reason: String) {
            this.banned = banned
            this.banReason = reason
        }
    }

    private lateinit var server: MockWebServer
    private lateinit var api: DeviceSyncApiService

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(DeviceSyncApiService::class.java)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `markDirtyAndPush reads latest dao state and sends student id`() = runBlocking {
        val dao = FakeDeviceDao(
            listOf(Device(id = "d1", name = "3号楼", customName = "宿舍门口", isFavorite = true))
        )
        val store = FakeSyncStateStore()
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok","count":1}"""))

        val res = repo.markDirtyAndPush(userId = "1001", studentId = "20230101")
        assertTrue(res.isSuccess)
        assertFalse(store.dirty)
        assertFalse(store.banned)

        val req = server.takeRequest()
        assertEquals("/api/devices/1001", req.path)
        assertEquals("20230101", req.getHeader("X-Student-Id"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("宿舍门口"))
    }

    @Test
    fun `failed push keeps dirty flag and pull merges then repushes`() = runBlocking {
        val localOnly = Device(id = "d_local", name = "本地新增", isFavorite = true, displayOrder = 0)
        val dao = FakeDeviceDao(listOf(localOnly))
        val store = FakeSyncStateStore()
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(MockResponse().setResponseCode(500))
        val pushFail = repo.markDirtyAndPush("1001", "20230101")
        assertTrue(pushFail.isFailure)
        assertTrue(store.dirty)

        // 下次登录/拉取：云端已有 d_cloud，本地仍有 dirty=true 的 d_local
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("X-Sync-Initialized", "true")
                .setBody("""[{"id":"d_cloud","name":"云端老设备","isFavorite":false,"displayOrder":1}]""")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok","count":2}"""))

        val pullRes = repo.pullFromCloud("1001", "20230101")
        assertTrue(pullRes.isSuccess)
        assertEquals(2, pullRes.getOrNull())
        assertFalse(store.dirty)
        assertEquals(2, dao.getAllSync().size)

        server.takeRequest() // 失败的那次 POST
        val getReq = server.takeRequest()
        assertEquals("GET", getReq.method)
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        val mergedBody = postReq.body.readUtf8()
        assertTrue(mergedBody.contains("d_local"))
        assertTrue(mergedBody.contains("d_cloud"))
    }

    @Test
    fun `pullFromCloud replaces local with authoritative cloud list when clean`() = runBlocking {
        val dao = FakeDeviceDao(
            listOf(
                Device(id = "d1", name = "旧名字"),
                Device(id = "d_deleted_on_other_phone", name = "将被删除"),
            )
        )
        val store = FakeSyncStateStore(dirty = false)
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("X-Sync-Initialized", "true")
                .setBody("""[{"id":"d1","name":"旧名字","customName":"新名称","isFavorite":true}]""")
        )

        val res = repo.pullFromCloud("1001", "20230101")
        assertTrue(res.isSuccess)
        assertEquals(1, res.getOrNull())
        val current = dao.getAllSync()
        assertEquals(1, current.size)
        assertEquals("新名称", current[0].customName)
    }

    @Test
    fun `uninitialized cloud protects legacy local devices by pushing them up`() = runBlocking {
        val dao = FakeDeviceDao(listOf(Device(id = "legacy1", name = "老用户本地设备")))
        val store = FakeSyncStateStore(dirty = false)
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("X-Sync-Initialized", "false")
                .setBody("[]")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok","count":1}"""))

        val res = repo.pullFromCloud("1001", "20230101")
        assertTrue(res.isSuccess)
        assertEquals(1, dao.getAllSync().size)
        assertEquals("GET", server.takeRequest().method)
        val pushReq = server.takeRequest()
        assertEquals("POST", pushReq.method)
        assertTrue(pushReq.body.readUtf8().contains("legacy1"))
    }

    @Test
    fun `403 banned persists reason and recovers on subsequent 200`() = runBlocking {
        val dao = FakeDeviceDao()
        val store = FakeSyncStateStore()
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"error":"banned","reason":"刷水异常"}""")
        )

        val bannedRes = repo.pullFromCloud("1001", "20230101")
        assertTrue(bannedRes.isFailure)
        assertTrue(bannedRes.exceptionOrNull() is DeviceSyncRepository.BannedException)
        assertEquals("刷水异常", bannedRes.exceptionOrNull()?.message)
        assertTrue(store.banned)
        assertEquals("刷水异常", store.banReason)

        // 管理员解封后重拉自动恢复
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("X-Sync-Initialized", "true")
                .setBody("[]")
        )
        val okRes = repo.pullFromCloud("1001", "20230101")
        assertTrue(okRes.isSuccess)
        assertFalse(store.banned)
        assertEquals("", store.banReason)
    }

    @Test
    fun `reportWaterUsage handles success and 403 banned`() = runBlocking {
        val dao = FakeDeviceDao()
        val store = FakeSyncStateStore()
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        val ok = repo.reportWaterUsage("1001", "20230101", "d1", "东区1层")
        assertTrue(ok.isSuccess)

        val req = server.takeRequest()
        assertEquals("/api/usage/1001", req.path)
        assertEquals("20230101", req.getHeader("X-Student-Id"))
        assertTrue(req.body.readUtf8().contains("东区1层"))

        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"error":"banned","reason":"已被封禁"}""")
        )
        val fail = repo.reportWaterUsage("1001", "20230101", "d1", "东区1层")
        assertTrue(fail.isFailure)
        assertTrue(fail.exceptionOrNull() is DeviceSyncRepository.BannedException)
        assertTrue(store.banned)
    }

    @Test
    fun `verifyNotBanned checks account status endpoint and persists ban`() = runBlocking {
        val dao = FakeDeviceDao()
        val store = FakeSyncStateStore()
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"banned":false,"userId":"1001"}"""))
        val ok = repo.verifyNotBanned("1001", "20230101")
        assertTrue(ok.isSuccess)
        assertFalse(store.banned)

        val statusReq = server.takeRequest()
        assertEquals("/api/account/1001/status", statusReq.path)
        assertEquals("20230101", statusReq.getHeader("X-Student-Id"))

        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"banned","reason":"禁止使用"}"""))
        val banned = repo.verifyNotBanned("1001", "20230101")
        assertTrue(banned.isFailure)
        assertTrue(banned.exceptionOrNull() is DeviceSyncRepository.BannedException)
        assertTrue(store.banned)
        assertEquals("禁止使用", store.banReason)
    }

    @Test
    fun `reportWaterUsageAsync retries once after transient failure`() = runBlocking {
        val dao = FakeDeviceDao()
        val store = FakeSyncStateStore()
        val repo = DeviceSyncRepository(api, dao, store)
        val asyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        server.enqueue(MockResponse().setResponseCode(502))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))

        try {
            repo.reportWaterUsageAsync(
                userId = "1001",
                studentId = "20230101",
                deviceId = "d1",
                deviceName = "东区1层",
                scope = asyncScope,
                retryDelayMs = 20L,
            )

            val first = server.takeRequest(3, TimeUnit.SECONDS)
            assertNotNull(first)
            assertEquals("/api/usage/1001", first?.path)
            val second = server.takeRequest(3, TimeUnit.SECONDS)
            assertNotNull(second)
            assertEquals("/api/usage/1001", second?.path)
        } finally {
            asyncScope.cancel()
        }
    }

    @Test
    fun `pullFromCloud filters malformed null or blank device id without NPE`() = runBlocking {
        val dao = FakeDeviceDao()
        val store = FakeSyncStateStore(dirty = false)
        val repo = DeviceSyncRepository(api, dao, store)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("X-Sync-Initialized", "true")
                .setBody("""[{"name":"损坏无ID"},{"id":"   ","name":"空白ID"},{"id":"d_ok","name":"正常设备"}]""")
        )

        val res = repo.pullFromCloud("1001", "20230101")
        assertTrue(res.isSuccess)
        assertEquals(1, res.getOrNull())
        val saved = dao.getAllSync()
        assertEquals(1, saved.size)
        assertEquals("d_ok", saved[0].id)
    }

    @Test
    fun `concurrent local mutation during push keeps dirty flag true so newer edit is not lost`() = runBlocking {
        val dao = FakeDeviceDao(listOf(Device(id = "d1", name = "设备1", isFavorite = true)))
        val store = FakeSyncStateStore(dirty = false)
        val firstPushStarted = CompletableDeferred<Unit>()
        val allowFirstPushFinish = CompletableDeferred<Unit>()
        val recordingApi = object : DeviceSyncApiService {
            override suspend fun getDevices(userId: String, studentId: String?): retrofit2.Response<List<Device>> =
                retrofit2.Response.success(emptyList())

            override suspend fun saveDevices(
                userId: String,
                body: com.hgu.watervalve.data.remote.api.SyncDevicesRequest,
                studentId: String?,
            ): retrofit2.Response<Map<String, Any>> {
                if (!firstPushStarted.isCompleted) {
                    firstPushStarted.complete(Unit)
                    allowFirstPushFinish.await()
                }
                return retrofit2.Response.success(
                    mapOf("status" to "ok", "count" to body.devices.size),
                )
            }

            override suspend fun reportUsage(
                userId: String,
                body: com.hgu.watervalve.data.remote.api.UsageReportRequest,
                studentId: String?,
            ): retrofit2.Response<Map<String, Any>> = retrofit2.Response.success(emptyMap())

            override suspend fun getAccountStatus(userId: String, studentId: String?): retrofit2.Response<Map<String, Any>> =
                retrofit2.Response.success(mapOf("banned" to false))
        }
        val repo = DeviceSyncRepository(recordingApi, dao, store)

        val push1 = async { repo.markDirtyAndPush("1001", "20230101") }
        withTimeoutOrNull(2_000) { firstPushStarted.await() }
        // 第一次推送仍在途时本地又新增一台设备并触发第二次 markDirtyAndPush（其在锁外自增 localMutationSeq）
        dao.upsert(Device(id = "d2", name = "并发新设备"))
        val push2 = async { repo.markDirtyAndPush("1001", "20230101") }
        // 等足够短时间让 push2 先执行完 localMutationSeq.incrementAndGet() 并阻塞在 syncMutex 上
        kotlinx.coroutines.delay(50)
        allowFirstPushFinish.complete(Unit)

        assertTrue(push1.await().isSuccess)
        assertTrue(push2.await().isSuccess)
        assertFalse(store.dirty)
        assertEquals(2, dao.getAllSync().size)
    }
}
