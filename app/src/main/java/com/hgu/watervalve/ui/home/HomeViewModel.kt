package com.hgu.watervalve.ui.home

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hgu.watervalve.data.camera.QrScanResult
import com.hgu.watervalve.data.local.AppSessionCleaner
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.repository.DeviceRepository
import com.hgu.watervalve.data.repository.DeviceSaveResult
import com.hgu.watervalve.data.repository.DeviceSyncRepository
import com.hgu.watervalve.data.repository.DeviceSyncRepository.BannedException
import com.hgu.watervalve.domain.model.Device
import com.hgu.watervalve.notification.FluidCloudNotifier
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 主页 ViewModel：管理设备列表、QR 扫码添加、收藏/删除。
 */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val deviceRepository: DeviceRepository,
    private val sessionManager: SessionManager,
    private val deviceSyncRepository: DeviceSyncRepository,
    private val appSessionCleaner: AppSessionCleaner,
    private val notifier: FluidCloudNotifier,
) : ViewModel() {

    /** 设备列表（来自 Room，按 5s 宽限期订阅，避免后台常驻收集） */
    val devices: StateFlow<List<Device>> = deviceRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 用户是否已被封禁（持久化订阅，防止杀进程绕过） */
    val isBanned: StateFlow<Boolean> = sessionManager.isBanned
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 服务端返回的封禁原因 */
    val banReason: StateFlow<String> = sessionManager.banReason
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    /**
     * 待重命名引导（收藏设备模式，v1.1.14 起扫码即入库）：持久化于 DataStore，
     * 返回主页后非空即弹重命名对话框（确认改名 / 取消跳过，设备均已在列表）；
     * 流体云胶囊内命名提交（Receiver）也会清除，避免重复弹框。
     */
    val pendingRenameDeviceId: StateFlow<String?> = sessionManager.pendingRenameDeviceId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 一次性退登完成事件（在 [AppSessionCleaner] 全部落盘完成后发射） */
    private val _logoutCompleted = Channel<Unit>(Channel.BUFFERED)
    val logoutCompleted: Flow<Unit> = _logoutCompleted.receiveAsFlow()

    /** 是否正在执行原子退登清理 */
    private val _isLoggingOut = MutableStateFlow(false)
    val isLoggingOut: StateFlow<Boolean> = _isLoggingOut.asStateFlow()

    private var lastCloudPullAtMs: Long = 0L

    /** 认证进入已登录态后触发云端设备拉取（未登录/续签期不发请求）。 */
    fun onAuthenticated() {
        pullFromCloud(force = true)
    }

    /** 切回前台时按最小 5 秒节流刷新云端设备与封禁状态。 */
    fun onForegroundResume() {
        pullFromCloud(force = false)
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
                syncLatestToCloud()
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
            syncLatestToCloud()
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

    /** 简化玻璃开关（独立 ui_prefs 持久化，默认关，退出登录不重置） */
    val simplifiedGlass: StateFlow<Boolean> = sessionManager.simplifiedGlass
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** 切换简化玻璃开关（关闭 AGSL 边缘折射与弹性拉伸，保留基础模糊） */
    fun setSimplifiedGlass(enabled: Boolean) {
        viewModelScope.launch {
            sessionManager.setSimplifiedGlass(enabled)
        }
    }

    /** 开发者选项解锁状态（独立 ui_prefs 持久化，退出登录不重置） */
    val developerOptionsEnabled: StateFlow<Boolean> = sessionManager.developerOptionsEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), sessionManager.cachedDeveloperOptionsEnabled)

    fun setDeveloperOptionsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            sessionManager.setDeveloperOptionsEnabled(enabled)
        }
    }

    /** 右下角扫码按钮液态玻璃开关（默认关闭即冰川蓝，退出登录不重置） */
    val scanButtonLiquidGlass: StateFlow<Boolean> = sessionManager.scanButtonLiquidGlass
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), sessionManager.cachedScanButtonLiquidGlass)

    fun setScanButtonLiquidGlass(enabled: Boolean) {
        viewModelScope.launch {
            sessionManager.setScanButtonLiquidGlass(enabled)
        }
    }

    /** 已保存的底栏 3-Tab 调参序列化文本 */
    val savedTabBarTuning: StateFlow<String> = sessionManager.tabBarTuning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), sessionManager.cachedTabBarTuning)

    fun saveTabBarTuning(serialized: String) {
        viewModelScope.launch {
            sessionManager.saveTabBarTuning(serialized)
        }
    }

    /** 已保存的下拉菜单动效调参序列化文本 */
    val savedMenuTuning: StateFlow<String> = sessionManager.menuTuning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), sessionManager.cachedMenuTuning)

    fun saveMenuTuning(serialized: String) {
        viewModelScope.launch {
            sessionManager.saveMenuTuning(serialized)
        }
    }

    /** 已保存的扫码/开阀转场动效调参序列化文本 */
    val savedTransitionTuning: StateFlow<String> = sessionManager.transitionTuning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), sessionManager.cachedTransitionTuning)

    fun saveTransitionTuning(serialized: String) {
        viewModelScope.launch {
            sessionManager.saveTransitionTuning(serialized)
        }
    }

    /** 已保存的悬浮登录 Modal 调参序列化文本 */
    val savedModalTuning: StateFlow<String> = sessionManager.modalTuning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), sessionManager.cachedModalTuning)

    fun saveModalTuning(serialized: String) {
        viewModelScope.launch {
            sessionManager.saveModalTuning(serialized)
        }
    }

    /** 单事务保存全部 4 组液态玻璃与动效调参 */
    fun saveAllGlassTuning(
        tabBar: String,
        menu: String,
        transition: String,
        modal: String,
    ) {
        viewModelScope.launch {
            sessionManager.saveAllGlassTuning(
                tabBar = tabBar,
                menu = menu,
                transition = transition,
                modal = modal,
            )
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
            syncLatestToCloud()
        }
    }

    /** 删除设备 */
    fun deleteDevice(device: Device) {
        viewModelScope.launch {
            deviceRepository.delete(device)
            syncLatestToCloud()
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
            syncLatestToCloud()
        }
    }

    /**
     * 保存收藏设备拖拽排序结果：按 0..n-1 重写收藏区 displayOrder 落库，
     * 完成后推送云端同步（直接读取 Room 最新状态）。
     */
    fun updateFavoriteOrder(orderedIds: List<String>) {
        viewModelScope.launch {
            deviceRepository.updateFavoriteOrder(orderedIds)
            syncLatestToCloud()
        }
    }

    /**
     * 原子退登清理（不可取消）：全部存储与 WebView Cookie 落盘完成后发射 [logoutCompleted]。
     *
     * **刻意保留** `LoginAttemptGuard` 防锁号计数，且 **永远不清空 `ui_prefs`**。
     *
     * @param keepStudentId `true` 保留已记住的学号；`false` 同时清除学号。
     */
    fun logout(keepStudentId: Boolean = true) {
        if (_isLoggingOut.value) return
        _isLoggingOut.value = true
        viewModelScope.launch {
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    appSessionCleaner.clearSession(keepStudentId = keepStudentId)
                }
                _logoutCompleted.trySend(Unit)
            } finally {
                _isLoggingOut.value = false
            }
        }
    }

    // ═══════════════════════════════════════════════════════════
    // 云端同步
    // ═══════════════════════════════════════════════════════════

    /** 从云端拉取设备并按脏标记/权威策略同步到本地 */
    private fun pullFromCloud(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCloudPullAtMs < 5_000L) return
        lastCloudPullAtMs = now
        viewModelScope.launch {
            val userId = sessionManager.userId.first() ?: return@launch
            val studentId = sessionManager.resolveStudentId()
            deviceSyncRepository.pullFromCloud(userId, studentId)
        }
    }

    /** 挂起同步：标记脏标记后立即从 Room 读取最新设备列表推上云端 */
    private suspend fun syncLatestToCloud() {
        val userId = sessionManager.userId.first() ?: return
        val studentId = sessionManager.resolveStudentId()
        deviceSyncRepository.markDirtyAndPush(userId, studentId)
    }

    /** 推送当前设备列表到云端 */
    fun pushToCloud() {
        viewModelScope.launch {
            syncLatestToCloud()
        }
    }

    /** 标记首次引导已查看 */
    fun markOnboardingSeen() {
        viewModelScope.launch {
            sessionManager.markOnboardingSeen()
        }
    }
}
