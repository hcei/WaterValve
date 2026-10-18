package com.hgu.watervalve.data.repository

import com.hgu.watervalve.data.camera.QrScanResult
import com.hgu.watervalve.data.local.db.DeviceDao
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.crypto.UwcCrypto
import com.hgu.watervalve.domain.model.Device
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 设备仓库：管理 Room 本地设备存储 + 系统配置 API。
 *
 * ## 职责
 * - 设备 CRUD（Room DeviceDao 封装）
 * - QR 码扫描结果持久化
 * - queryCustom API 获取用水系统配置
 * - 收藏/排序管理
 */
@Singleton
class DeviceRepository @Inject constructor(
    private val deviceDao: DeviceDao,
    private val api: UwcApiService,
    private val sessionManager: SessionManager,
) {

    /** 观察所有设备（按 displayOrder 排序） */
    fun observeAll(): Flow<List<Device>> = deviceDao.observeAll()

    /** 观察收藏的设备 */
    fun observeFavorites(): Flow<List<Device>> = deviceDao.observeFavorites()

    /** 根据 id 获取设备 */
    suspend fun getById(id: String): Device? = deviceDao.getById(id)

    /**
     * 将 QR 码扫描结果保存为新设备。
     *
     * 以 [DeviceQr.idOf]（QR 内容 MD5）作为设备 id，避免重复。
     * 若已存在同内容设备则不重复添加。
     * **扫描前会校验 QR 内容是否为合法的饮水机设备码**，
     * 非饮水机设备码返回 [DeviceSaveResult.InvalidQr]。
     *
     * @param result QR 码扫描结果
     * @return [DeviceSaveResult.Success] 含 Device，[DeviceSaveResult.AlreadyExists] 已存在，
     *         [DeviceSaveResult.InvalidQr] 非饮水机设备码
     */
    @Deprecated(
        "扫码双模式（临时使用/收藏设备）下主页不再扫码即入库：临时使用用 buildTempDevice，收藏用 saveNamedDevice",
    )
    suspend fun saveFromQrScan(result: QrScanResult): DeviceSaveResult = withContext(Dispatchers.IO) {
        // ── 校验 QR 内容是否为饮水机设备码 ──
        if (!DeviceQr.isValid(result.content)) {
            return@withContext DeviceSaveResult.InvalidQr(result.content)
        }

        val deviceId = DeviceQr.idOf(result.content)
        val existing = deviceDao.getById(deviceId)
        if (existing != null) {
            DeviceSaveResult.AlreadyExists(existing)
        } else {
            val displayName = DeviceQr.extractName(result.content)
            val currentUserId = sessionManager.userId.first() ?: ""
            val device = Device(
                id = deviceId,
                qrContent = result.content,
                name = displayName,
                displayOrder = (deviceDao.getMaxDisplayOrder() ?: 0) + 1,
                userId = currentUserId,
            )
            deviceDao.upsert(device)
            DeviceSaveResult.Success(device)
        }
    }

    /**
     * 构建临时设备（不入库）：用于"临时使用"模式扫码后直接进开阀页。
     *
     * 校验失败返回 null；成功返回的 Device 不写入 Room，退出即无痕迹。
     *
     * @param result QR 码扫描结果
     * @return 合法时返回未入库的 Device，非法码返回 null
     */
    suspend fun buildTempDevice(result: QrScanResult): Device? = withContext(Dispatchers.IO) {
        if (!DeviceQr.isValid(result.content)) return@withContext null
        Device(
            id = DeviceQr.idOf(result.content),
            qrContent = result.content,
            name = DeviceQr.extractName(result.content),
            userId = sessionManager.userId.first() ?: "",
        )
    }

    /**
     * 以用户确认的名称入库设备（"收藏设备"模式，返回主页命名确认后调用）。
     *
     * - 已存在同内容设备 → [DeviceSaveResult.AlreadyExists]（不改动已有设备的收藏状态）
     * - 否则入库：isFavorite=true、displayOrder=末尾追加、
     *   名称取 customName，为空回退 [DeviceQr.extractName] 解析名
     *
     * @param result QR 码扫描结果
     * @param customName 用户在命名对话框中确认的名称（可为空，空则回退解析名）
     */
    suspend fun saveNamedDevice(result: QrScanResult, customName: String): DeviceSaveResult =
        withContext(Dispatchers.IO) {
            if (!DeviceQr.isValid(result.content)) {
                return@withContext DeviceSaveResult.InvalidQr(result.content)
            }

            val deviceId = DeviceQr.idOf(result.content)
            val existing = deviceDao.getById(deviceId)
            if (existing != null) {
                return@withContext DeviceSaveResult.AlreadyExists(existing)
            }

            val displayName = customName.trim().ifBlank { DeviceQr.extractName(result.content) }
            val currentUserId = sessionManager.userId.first() ?: ""
            val device = Device(
                id = deviceId,
                qrContent = result.content,
                name = displayName,
                displayOrder = (deviceDao.getMaxDisplayOrder() ?: 0) + 1,
                isFavorite = true,
                userId = currentUserId,
            )
            deviceDao.upsert(device)
            DeviceSaveResult.Success(device)
        }

    /** 更新设备自定义名称 */
    suspend fun updateCustomName(deviceId: String, customName: String) {
        val device = deviceDao.getById(deviceId) ?: return
        deviceDao.update(device.copy(customName = customName))
    }

    /** 切换收藏状态 */
    suspend fun toggleFavorite(deviceId: String) {
        val device = deviceDao.getById(deviceId) ?: return
        deviceDao.update(device.copy(isFavorite = !device.isFavorite))
    }

    /**
     * 按给定顺序重写收藏设备的 displayOrder（0..n-1）。
     *
     * DAO 层 SQL 限定 `isFavorite = 1`：仅收藏设备被更新，未收藏设备的
     * displayOrder 不受影响；不存在或已取消收藏的 id 会被跳过。
     * 设备量小，循环逐条更新即可。
     *
     * @param orderedFavoriteIds 收藏设备 id，按目标顺序（主页拖拽的最终顺序）
     */
    suspend fun updateFavoriteOrder(orderedFavoriteIds: List<String>) =
        withContext(Dispatchers.IO) {
            orderedFavoriteIds.forEachIndexed { index, id ->
                deviceDao.updateFavoriteDisplayOrder(id, index)
            }
        }

    /** 更新最后使用时间 */
    suspend fun updateLastUsed(deviceId: String) {
        val device = deviceDao.getById(deviceId) ?: return
        deviceDao.update(device.copy(lastUsedAt = System.currentTimeMillis()))
    }

    /** 删除设备 */
    suspend fun delete(device: Device) = deviceDao.delete(device)

    /** 删除所有设备 */
    suspend fun deleteAll() = deviceDao.deleteAll()

    /**
     * 调用 queryCustom API 获取用水系统配置。
     *
     * @return data 字段的 Map（如 allowUseWaterImmediately 等）
     */
    suspend fun fetchSystemConfig(): Result<Map<String, Any?>> = withContext(Dispatchers.IO) {
        try {
            val uwcToken = sessionManager.uwcToken.first() ?: ""
            if (uwcToken.isBlank()) return@withContext Result.failure(
                IllegalStateException("未登录")
            )

            val epId = sessionManager.userEpId.first() ?: "1"

            val paramStr = UwcCrypto.buildParamStr(mapOf("epId" to epId))
            val response = api.queryCustom(
                uwcToken = uwcToken,
                timestamp = UwcCrypto.generateTimestamp().toString(),
                nonce = UwcCrypto.generateNonce(),
                paramStr = paramStr,
            )

            if (!response.isSuccessful) {
                return@withContext Result.failure(
                    IllegalStateException("queryCustom 失败 (HTTP ${response.code()})")
                )
            }

            val body = response.body()
            val resultMap = body?.get("resultMap") as? String
            if (resultMap.isNullOrBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("响应中未找到 resultMap")
                )
            }

            val decrypted = UwcCrypto.decryptResponse(resultMap)
            val data = UwcCrypto.parseDataField(decrypted)
            Result.success(data)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ═══════════════════════════════════════════════════════════
    // 工具方法
    // ═══════════════════════════════════════════════════════════

    // QR 校验/解析/id 生成已平移至 [DeviceQr]（纯函数，独立可测）。
}

/**
 * QR 扫码保存设备的结果。
 */
sealed class DeviceSaveResult {
    /** 保存成功 */
    data class Success(val device: Device) : DeviceSaveResult()

    /** 设备已存在（同 QR 码已扫描过） */
    data class AlreadyExists(val device: Device) : DeviceSaveResult()

    /** 非饮水机设备码，拒绝保存 */
    data class InvalidQr(val qrContent: String) : DeviceSaveResult()
}
