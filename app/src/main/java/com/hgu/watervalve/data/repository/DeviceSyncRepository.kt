package com.hgu.watervalve.data.repository

import android.util.Log
import com.google.gson.Gson
import com.hgu.watervalve.data.local.datastore.DeviceSyncStateStore
import com.hgu.watervalve.data.local.db.DeviceDao
import com.hgu.watervalve.data.remote.api.DeviceSyncApiService
import com.hgu.watervalve.data.remote.api.SyncDevicesRequest
import com.hgu.watervalve.data.remote.api.UsageReportRequest
import com.hgu.watervalve.domain.model.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.Response
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 设备云端同步与用水上报仓库。
 *
 * 负责在本地 Room DB 和云端 sync_server 之间同步设备列表，以及上报 App 内原生开阀记录。
 *
 * ## 同步语义
 * - 全部拉取/推送操作由 [syncMutex] 串行化，推送时直接从 [DeviceDao.getAllSync] 读取最新快照，
 *   避免读取滞后的 UI Flow 状态。
 * - 写本地库后先标记脏标记（`devicesDirty = true`）再推云端；推送成功清脏标记，失败保留，
 *   下次启动登录或网络恢复时自动合并补推。
 * - 无本地脏改动且云端已初始化（`X-Sync-Initialized: true`）时以云端为权威覆盖同步本地
 *   （支持跨端/重登同步新增、改名、收藏、排序与删除）。
 * - 老用户首次上云保护：云端 `X-Sync-Initialized: false` 且本地已有设备时，不覆盖清空，
 *   反向推送本地设备到云端建档。
 */
@Singleton
class DeviceSyncRepository @Inject constructor(
    private val syncApi: DeviceSyncApiService,
    private val deviceDao: DeviceDao,
    private val syncStateStore: DeviceSyncStateStore,
) {
    /** 用户在云端已被封禁 */
    class BannedException(message: String) : Exception(message)

    private val syncMutex = Mutex()
    private val localMutationSeq = AtomicLong(0L)
    private val gson = Gson()
    private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private const val TAG = "DeviceSyncRepo"
        private const val HEADER_SYNC_INITIALIZED = "X-Sync-Initialized"
        private const val USAGE_RETRY_DELAY_MS = 1_500L
        private const val DEFAULT_BAN_REASON = "您的账号因违规行为已被管理员封禁，相关功能暂时不可用。"
    }

    /**
     * 标记本地存在未推送改动，并串行读取 Room 最新列表推送至云端。
     */
    suspend fun markDirtyAndPush(
        userId: String,
        studentId: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (userId.isBlank()) {
                return@withContext Result.failure(IllegalStateException("userId 为空"))
            }
            localMutationSeq.incrementAndGet()
            syncMutex.withLock {
                syncStateStore.setDevicesDirty(true)
                val snapshotSeq = localMutationSeq.get()
                val latestDevices = deviceDao.getAllSync()
                pushInternalLocked(
                    userId = userId,
                    studentId = studentId,
                    devices = latestDevices,
                    expectedSeq = snapshotSeq,
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logW("推送到云端失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 从云端拉取设备列表并按同步策略同步到本地。
     *
     * @param userId 当前登录用户 ID
     * @param studentId 学号（可选，非空时随 X-Student-Id 上报服务器档案）
     * @return 本地最终设备数量
     */
    suspend fun pullFromCloud(
        userId: String,
        studentId: String? = null,
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            if (userId.isBlank()) {
                return@withContext Result.failure(IllegalStateException("userId 为空"))
            }

            val finalCount = syncMutex.withLock {
                val normalizedStudentId = studentId?.trim()?.takeIf { it.isNotEmpty() }
                val response = syncApi.getDevices(userId = userId, studentId = normalizedStudentId)
                checkBannedOrHttpError(response)

                val initialized = response.headers()[HEADER_SYNC_INITIALIZED]
                    ?.equals("true", ignoreCase = true) == true
                val cloudDevices = (response.body() ?: emptyList()).mapNotNull { normalizeDevice(it, userId) }
                logD("从云端拉取到 ${cloudDevices.size} 个设备 (initialized=$initialized)")

                // 请求未被 403 拦截，说明当前未被封禁（后台解封后自动恢复）
                syncStateStore.setBanned(false, "")

                val isDirty = syncStateStore.isDevicesDirty()
                val localDevices = deviceDao.getAllSync()

                when {
                    isDirty -> {
                        // 本地存在未推送的增删改：以本地为主，补入云端独有设备，再回推云端
                        val localIds = localDevices.map { it.id }.toSet()
                        val merged = localDevices.toMutableList()
                        var addedFromCloud = 0
                        for (cloudDevice in cloudDevices) {
                            if (cloudDevice.id !in localIds) {
                                merged.add(cloudDevice)
                                addedFromCloud++
                            }
                        }
                        val snapshotSeq = localMutationSeq.get()
                        if (addedFromCloud > 0) {
                            deviceDao.replaceAll(merged)
                        }
                        pushInternalLocked(
                            userId = userId,
                            studentId = normalizedStudentId,
                            devices = merged,
                            expectedSeq = snapshotSeq,
                        )
                        logD("脏数据合并补推完成：合入云端 $addedFromCloud 个，当前共 ${merged.size} 个")
                        merged.size
                    }

                    !initialized && localDevices.isNotEmpty() -> {
                        // 老用户从未上云建档：不清空本地，直接将本地设备推送上云
                        val snapshotSeq = localMutationSeq.get()
                        pushInternalLocked(
                            userId = userId,
                            studentId = normalizedStudentId,
                            devices = localDevices,
                            expectedSeq = snapshotSeq,
                        )
                        logD("老用户首启保护：将本地 ${localDevices.size} 个设备建档上云")
                        localDevices.size
                    }

                    else -> {
                        // 无脏改动且云端已初始化（或本地为空）：以云端为权威全量同步
                        deviceDao.replaceAll(cloudDevices)
                        logD("已按云端权威列表同步本地设备，共 ${cloudDevices.size} 个")
                        cloudDevices.size
                    }
                }
            }
            Result.success(finalCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logW("从云端拉取失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 推送指定设备列表到云端（兼容旧调用方）。
     */
    suspend fun pushToCloud(
        userId: String,
        devices: List<Device>,
        studentId: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (userId.isBlank()) {
                return@withContext Result.failure(IllegalStateException("userId 为空"))
            }
            localMutationSeq.incrementAndGet()
            syncMutex.withLock {
                syncStateStore.setDevicesDirty(true)
                val snapshotSeq = localMutationSeq.get()
                pushInternalLocked(
                    userId = userId,
                    studentId = studentId,
                    devices = devices,
                    expectedSeq = snapshotSeq,
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logW("推送到云端失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 轻量实时核验账号封禁状态并更新学号，命中 403 时持久化封禁并返回 [BannedException]。
     */
    suspend fun verifyNotBanned(
        userId: String,
        studentId: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (userId.isBlank()) {
                return@withContext Result.failure(IllegalStateException("userId 为空"))
            }
            val normalizedStudentId = studentId?.trim()?.takeIf { it.isNotEmpty() }
            val response = syncApi.getAccountStatus(userId = userId, studentId = normalizedStudentId)
            checkBannedOrHttpError(response)
            syncStateStore.setBanned(false, "")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logW("核验账号状态失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * 在应用级作用域内异步上报 App 内原生开阀成功事件（不受 ViewModel 退出销毁影响），
     * 非封禁类的网络/瞬时失败会自动延时重试一次。
     */
    fun reportWaterUsageAsync(
        userId: String,
        studentId: String? = null,
        deviceId: String,
        deviceName: String,
        scope: CoroutineScope = reportScope,
        retryDelayMs: Long = USAGE_RETRY_DELAY_MS,
    ) {
        if (userId.isBlank()) return
        scope.launch {
            val first = reportWaterUsage(
                userId = userId,
                studentId = studentId,
                deviceId = deviceId,
                deviceName = deviceName,
            )
            if (first.isFailure && first.exceptionOrNull() !is BannedException) {
                delay(retryDelayMs)
                reportWaterUsage(
                    userId = userId,
                    studentId = studentId,
                    deviceId = deviceId,
                    deviceName = deviceName,
                )
            }
        }
    }

    /**
     * 上报一次 App 内原生开阀页成功开阀事件（不阻塞主流程）。
     */
    suspend fun reportWaterUsage(
        userId: String,
        studentId: String? = null,
        deviceId: String,
        deviceName: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (userId.isBlank()) {
                return@withContext Result.failure(IllegalStateException("userId 为空"))
            }
            val normalizedStudentId = studentId?.trim()?.takeIf { it.isNotEmpty() }
            val response = syncApi.reportUsage(
                userId = userId,
                body = UsageReportRequest(deviceId = deviceId, deviceName = deviceName),
                studentId = normalizedStudentId,
            )
            checkBannedOrHttpError(response)
            syncStateStore.setBanned(false, "")
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logW("上报用水记录失败: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun pushInternalLocked(
        userId: String,
        studentId: String?,
        devices: List<Device>,
        expectedSeq: Long,
    ) {
        val normalizedStudentId = studentId?.trim()?.takeIf { it.isNotEmpty() }
        val request = SyncDevicesRequest(devices = devices)
        val response = syncApi.saveDevices(
            userId = userId,
            body = request,
            studentId = normalizedStudentId,
        )
        checkBannedOrHttpError(response)
        syncStateStore.setBanned(false, "")
        if (localMutationSeq.get() == expectedSeq) {
            syncStateStore.setDevicesDirty(false)
        }
        logD("推送完成：${devices.size} 个设备已同步到云端")
    }

    private suspend fun checkBannedOrHttpError(response: Response<*>) {
        if (response.isSuccessful) return
        val code = response.code()
        val rawErr = runCatching { response.errorBody()?.string() }.getOrNull().orEmpty()
        if (code == 403) {
            val parsed = runCatching {
                @Suppress("UNCHECKED_CAST")
                gson.fromJson(rawErr, Map::class.java) as? Map<String, Any?>
            }.getOrNull()
            val errType = parsed?.get("error")?.toString()
            if (errType == "banned" || rawErr.contains("banned", ignoreCase = true) || rawErr.isBlank()) {
                val reason = parsed?.get("reason")?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: DEFAULT_BAN_REASON
                syncStateStore.setBanned(true, reason)
                throw BannedException(reason)
            }
        }
        throw IllegalStateException("同步服务请求失败 (HTTP $code)")
    }

    private fun normalizeDevice(device: Device, userId: String): Device? {
        // Gson 反序列化可能将缺失字段设为 null（绕过 Kotlin null-safety），统一兜底并过滤空 id 脏数据
        val safeId = runCatching { (device.id as String?)?.trim() }.getOrNull()
        if (safeId.isNullOrBlank()) return null
        return try {
            Device(
                id = safeId,
                qrContent = (device.qrContent as String?) ?: "",
                name = (device.name as String?) ?: "",
                customName = (device.customName as String?) ?: "",
                macAddress = (device.macAddress as String?) ?: "",
                rssi = device.rssi,
                displayOrder = device.displayOrder,
                isFavorite = device.isFavorite,
                lastUsedAt = device.lastUsedAt,
                userId = userId,
            )
        } catch (_: Exception) {
            Device(id = safeId, userId = userId)
        }
    }

    private fun logD(msg: String) {
        runCatching { Log.d(TAG, msg) }
    }

    private fun logW(msg: String, tr: Throwable? = null) {
        runCatching { Log.w(TAG, msg, tr) }
    }
}
