package com.hgu.watervalve.ui.home

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.hgu.watervalve.data.camera.QrScanResult
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.local.db.WaterRecordDao
import com.hgu.watervalve.data.remote.cookie.SessionCookieJar
import com.hgu.watervalve.data.repository.DeviceRepository
import com.hgu.watervalve.data.repository.DeviceQr
import com.hgu.watervalve.data.repository.DeviceSaveResult
import com.hgu.watervalve.data.repository.DeviceSyncRepository
import com.hgu.watervalve.domain.model.Device
import com.hgu.watervalve.data.repository.DeviceSyncRepository.BannedException
import com.hgu.watervalve.notification.FluidCloudNotifier
import com.hgu.watervalve.worker.TokenRefreshWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/**
 * 主页 ViewModel：管理设备列表、QR 扫码添加、收藏/删除。
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val deviceRepository: DeviceRepository,
    private val sessionManager: SessionManager,
    private val cookieJar: SessionCookieJar,
    private val deviceSyncRepository: DeviceSyncRepository,
    private val waterRecordDao: WaterRecordDao,
    private val notifier: FluidCloudNotifier,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    /** 设备列表（来自 Room，Flow 自动更新） */
    val devices: StateFlow<List<Device>> = deviceRepository.observeAll()
        .let { flow ->
            val state = MutableStateFlow<List<Device>>(emptyList())
            viewModelScope.launch { flow.collect { state.value = it } }
            state.asStateFlow()
        }

    /** 用户是否已被封禁 */
    private val _isBanned = MutableStateFlow(false)
    val isBanned: StateFlow<Boolean> = _isBanned.asStateFlow()

    /**
     * 待重命名引导（收藏设备模式，v1.1.14 起扫码即入库）：持久化于 DataStore，
     * 返回主页后非空即弹重命名对话框（确认改名 / 取消跳过，设备均已在列表）；
     * 流体云胶囊内命名提交（Receiver）也会清除，避免重复弹框。
     */
    val pendingRenameDeviceId: StateFlow<String?> = sessionManager.pendingRenameDeviceId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init {
        // 进入主页时从云端拉取设备
        pullFromCloud()
    }

    // ═══════════════════════════════════════════════════════════
    // QR 扫描
    // ═══════════════════════════════════════════════════════════

    /**
     * 处理 QR 码扫描结果：保存为新设备。
     *
     * @return 保存成功时返回设备 id，重复时返回 null
     */
    @Deprecated("使用 saveQrResult 替代", ReplaceWith("saveQrResult(result)"))
    @Suppress("DEPRECATION")
    fun onQrScanned(result: QrScanResult): String? {
        var deviceId: String? = null
        viewModelScope.launch {
            when (val saveResult = deviceRepository.saveFromQrScan(result)) {
                is DeviceSaveResult.Success -> deviceId = saveResult.device.id
                is DeviceSaveResult.AlreadyExists -> deviceId = saveResult.device.id
                is DeviceSaveResult.InvalidQr -> { /* 无效码，不保存 */ }
            }
        }
        return deviceId
    }

    /** 保存 QR 扫描结果（挂起版本，由 Composable 调用） */
    @Deprecated("主页扫码已改为双模式（临时使用/收藏设备），不再扫码即入库", ReplaceWith("onScanForTemp(result) / onScanForSave(result)"))
    @Suppress("DEPRECATION")
    suspend fun saveQrResult(result: QrScanResult): DeviceSaveResult {
        return deviceRepository.saveFromQrScan(result)
    }

    // ═══════════════════════════════════════════════════════════
    // 双模式扫码（临时使用 / 收藏设备）
    // ═══════════════════════════════════════════════════════════

    /**
     * 临时使用：扫码后不入库，直接构建临时设备进开阀页，退出无痕迹。
     *
     * @return 合法时返回未入库的临时 Device，非法码返回 null
     */
    suspend fun onScanForTemp(result: QrScanResult): Device? {
        return deviceRepository.buildTempDevice(result)
    }

    /**
     * 收藏设备模式：扫码即入库（v1.1.14 起语义变更——设备立即出现在列表，
     * 退出开阀页后的重命名对话框仅为改名引导，取消不影响保存）。
     *
     * - 新设备 → 入库（isFavorite=true、名=解析名）+ 挂起重命名引导
     *   （[pendingRenameDeviceId]）+ 云同步
     * - 已在库 → 直接返回已有设备，不挂引导（流体云胶囊可改名）
     * - 非法码 → 返回 null（QrScanScreen 已页内拦截，此为兜底）
     */
    suspend fun onScanForSave(result: QrScanResult): Device? {
        val temp = deviceRepository.buildTempDevice(result) ?: return null
        deviceRepository.getById(temp.id)?.let { return it }
        // customName 传空 → saveNamedDevice 回退解析名
        val saved = deviceRepository.saveNamedDevice(result, "")
        return when (saved) {
            is DeviceSaveResult.Success -> {
                sessionManager.setPendingRename(temp.id, result.content)
                pushToCloud()
                saved.device
            }
            else -> null
        }
    }

    /** 确认重命名引导：改名并云同步，清除引导状态 */
    fun confirmRename(deviceId: String, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            deviceRepository.updateCustomName(deviceId, newName)
            sessionManager.clearPendingRename()
            pushToCloud()
        }
    }

    /** 跳过重命名引导：保留解析名，清除引导状态 */
    fun skipRename() {
        viewModelScope.launch { sessionManager.clearPendingRename() }
    }

    /** 设备显示名（重命名对话框预填用）；设备不存在返回 null */
    suspend fun deviceDisplayName(deviceId: String): String? {
        val device = deviceRepository.getById(deviceId) ?: return null
        return device.customName.ifBlank { device.name }
    }

    // ═══════════════════════════════════════════════════════════
    // 流体云胶囊（plan/F4C：扫码绑定后挂出，返回主页时收尾）
    // ═══════════════════════════════════════════════════════════

    /**
     * 是否应发送流体云胶囊：Android 16（API 36）+ 用户开关开启。
     * 通知权限等系统级前置由 [FluidCloudNotifier.postBinding] 内部兜底。
     */
    suspend fun shouldPostFluidCloud(): Boolean =
        Build.VERSION.SDK_INT >= 36 && sessionManager.fluidCloudEnabled.first()

    /**
     * 扫码绑定成功后发送流体云胶囊（仅收藏模式 SAVE 调用）。
     *
     * 开关关闭或 SDK < 36 时静默跳过；发送失败由 notifier 吞掉记日志，
     * 不影响后续开阀导航。显示名沿用惯例：customName 空白回退 name。
     */
    fun onDeviceConnected(device: Device, isNewDevice: Boolean) {
        viewModelScope.launch {
            if (!shouldPostFluidCloud()) return@launch
            val display = device.customName.ifBlank { device.name }
            notifier.postBinding(device.id, device.qrContent, display, isNewDevice)
        }
    }

    /**
     * 临时设备连接后发送"已连接"通知（TEMP 模式调用，无命名入口，用户确认需求）。
     * 门控与取消时机与 [onDeviceConnected] 一致（返回主页由 ON_RESUME 统一取消）。
     */
    fun onTempDeviceConnected(device: Device) {
        viewModelScope.launch {
            if (!shouldPostFluidCloud()) return@launch
            val display = device.customName.ifBlank { device.name }
            notifier.postConnected(device.id, display)
        }
    }

    /** 取消流体云胶囊（返回主页后胶囊使命结束，幂等） */
    fun dismissFluidCloud() = notifier.cancel()

    // ═══════════════════════════════════════════════════════════
    // 流体云通知开关（设置区）
    // ═══════════════════════════════════════════════════════════

    /** 流体云通知开关（DataStore 持久化，默认开）：控制扫码绑定时是否挂流体云胶囊 */
    private val _fluidCloudEnabled = sessionManager.fluidCloudEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val fluidCloudEnabled: StateFlow<Boolean> = _fluidCloudEnabled

    /** 切换流体云通知开关（即时写入 DataStore，[onDeviceConnected] 门控读同一字段） */
    fun setFluidCloudEnabled(enabled: Boolean) {
        viewModelScope.launch {
            sessionManager.setFluidCloudEnabled(enabled)
        }
    }

    /** 运行流体云诊断：逐项检查胶囊显示条件并发送测试胶囊，返回人读结果（诊断对话框用） */
    suspend fun runFluidCloudDiagnostics(): String = notifier.runSelfDiagnostics()

    // ═══════════════════════════════════════════════════════════
    // 设备操作
    // ═══════════════════════════════════════════════════════════

    /** 切换收藏 */
    fun toggleFavorite(deviceId: String) {
        viewModelScope.launch {
            deviceRepository.toggleFavorite(deviceId)
            pushToCloud()
        }
    }

    /** 删除设备 */
    fun deleteDevice(device: Device) {
        viewModelScope.launch {
            deviceRepository.delete(device)
            pushToCloud()
        }
    }

    /** 更新设备使用时间 */
    fun markDeviceUsed(deviceId: String) {
        viewModelScope.launch {
            deviceRepository.updateLastUsed(deviceId)
        }
    }

    /** 重命名设备 */
    fun renameDevice(deviceId: String, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            deviceRepository.updateCustomName(deviceId, newName)
            pushToCloud()
        }
    }

    /**
     * 保存收藏设备拖拽排序结果：按 0..n-1 重写收藏区 displayOrder 落库，
     * 完成后推送云端同步（pushToCloud 全量推送含 displayOrder）。
     */
    fun updateFavoriteOrder(orderedIds: List<String>) {
        viewModelScope.launch {
            deviceRepository.updateFavoriteOrder(orderedIds)
            pushToCloud()
        }
    }

    /**
     * 清除 App 全部本地数据（相当于重新安装）。
     *
     * 清除范围：
     * - Room 数据库（设备 + 用水记录）
     * - DataStore（Token、用户信息、偏好设置）
     * - OkHttp Cookie 缓存
     * - WebView 数据（Cookie、Storage、Cache）
     * - App 内部缓存目录
     *
     * 设备列表存储在服务端，重新登录后会自动从云端拉回。
     */
    suspend fun clearAllAppData() {
        withContext(Dispatchers.IO) {
            // 1. 清除 Room 数据库
            deviceRepository.deleteAll()
            waterRecordDao.deleteAll()

            // 2. 清除 DataStore
            sessionManager.clearAll()

            // 3. 清除 OkHttp Cookie 缓存
            cookieJar.clearCookie()

            // 4. 清除 WebView 数据
            val cookieManager = android.webkit.CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
            android.webkit.WebStorage.getInstance().deleteAllData()

            // 5. 清除 App 内部缓存目录
            try {
                appContext.cacheDir.deleteRecursively()
            } catch (_: Exception) {
                // 缓存目录清理失败不影响核心功能
            }
        }

        // 取消周期刷新，重启后自动恢复
        WorkManager.getInstance(appContext).cancelUniqueWork(TokenRefreshWorker.WORK_NAME)
    }

    // ═══════════════════════════════════════════════════════════
    // 云端同步
    // ═══════════════════════════════════════════════════════════

    /** 从云端拉取设备并合并到本地 */
    private fun pullFromCloud() {
        viewModelScope.launch {
            val userId = sessionManager.userId.first() ?: return@launch
            deviceSyncRepository.pullFromCloud(userId)
                .onFailure { e ->
                    if (e is BannedException) {
                        _isBanned.value = true
                        sessionManager.setBanned(true)
                    }
                }
        }
    }

    /** 推送当前设备列表到云端 */
    fun pushToCloud() {
        viewModelScope.launch {
            val userId = sessionManager.userId.first() ?: return@launch
            val currentDevices = devices.value
            deviceSyncRepository.pushToCloud(userId, currentDevices)
                .onFailure { e ->
                    if (e is BannedException) {
                        _isBanned.value = true
                        sessionManager.setBanned(true)
                    }
                }
        }
    }

    /** 标记首次引导已查看 */
    fun markOnboardingSeen() {
        viewModelScope.launch {
            sessionManager.markOnboardingSeen()
        }
    }
}
