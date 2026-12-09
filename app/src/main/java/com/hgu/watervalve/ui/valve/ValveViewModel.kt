package com.hgu.watervalve.ui.valve

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.local.db.WaterRecordDao
import com.hgu.watervalve.data.repository.DeviceRepository
import com.hgu.watervalve.data.repository.DeviceSyncRepository
import com.hgu.watervalve.data.repository.ValveCloseResult
import com.hgu.watervalve.data.repository.ValveControlRepository
import com.hgu.watervalve.data.repository.ValveOpenResult
import com.hgu.watervalve.domain.model.WaterRecord
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** 独立开阀页控制状态机阶段 */
sealed interface ValveControlPhase {
    /** 就绪态：等待用户主动点击开阀 */
    data object Ready : ValveControlPhase

    /** 正在下发开阀指令 */
    data object Opening : ValveControlPhase

    /** 已开阀出水（停留在开阀页期间计时，退出即复位） */
    data class Open(
        val startedAtMs: Long,
        val serverTimestamp: String?,
    ) : ValveControlPhase

    /** 正在下发关阀指令 */
    data class Closing(
        val startedAtMs: Long,
        val serverTimestamp: String?,
    ) : ValveControlPhase
}

/** 独立原生开阀页 UI 状态快照 */
data class ValveControlUiState(
    val deviceId: String = "",
    val deviceName: String = "饮水机设备",
    val deviceSn: String? = null,
    val isFavorite: Boolean = false,
    val openCount: Int = 0,
    val phase: ValveControlPhase = ValveControlPhase.Ready,
    val feedbackMessage: String? = null,
    val feedbackIsError: Boolean = false,
)

/**
 * 独立原生开阀页 ViewModel：纯 Kotlin 原生调用 `openValueOnline` / `closeValueOnline`，
 * 不再依赖 WebView / h5call，并实时统计该设备的本地成功开阀次数。
 */
@HiltViewModel
class ValveViewModel @Inject constructor(
    private val deviceRepository: DeviceRepository,
    private val valveControlRepository: ValveControlRepository,
    private val waterRecordDao: WaterRecordDao,
    private val deviceSyncRepository: DeviceSyncRepository,
    private val sessionManager: SessionManager,
) : ViewModel() {

    companion object {
        private const val TAG = "ValveViewModel"
        private const val BAN_VERIFY_CACHE_MS = 30_000L
        private const val BAN_VERIFY_TIMEOUT_MS = 1_500L
    }

    private val _uiState = MutableStateFlow(ValveControlUiState())
    val uiState: StateFlow<ValveControlUiState> = _uiState.asStateFlow()

    private var countObserveJob: Job? = null
    private var feedbackClearJob: Job? = null
    private var controlJob: Job? = null
    @Volatile
    private var lastBanVerifiedAtMs: Long = 0L

    /**
     * 绑定当前目标设备并立即同步首帧元数据（避免展开动画前几帧文字闪变）。
     * 每次重新进入设备控制页都会以干净的 [ValveControlPhase.Ready] 就绪态启动。
     */
    fun bindDevice(
        deviceId: String,
        qrContent: String = "",
        fallbackName: String = "",
        fallbackFavorite: Boolean = false,
    ) {
        val sn = ValveControlRepository.extractDeviceSn(qrContent)
        val initialName = fallbackName.ifBlank {
            if (!sn.isNullOrBlank()) "饮水机 ${sn.takeLast(4)}" else "饮水机设备"
        }

        controlJob?.cancel()
        feedbackClearJob?.cancel()
        countObserveJob?.cancel()

        _uiState.value = ValveControlUiState(
            deviceId = deviceId,
            deviceName = initialName,
            deviceSn = sn,
            isFavorite = fallbackFavorite,
            openCount = 0,
            phase = ValveControlPhase.Ready,
            feedbackMessage = null,
            feedbackIsError = false,
        )

        if (deviceId.isBlank()) return

        // 实时订阅该设备本地成功开阀次数
        countObserveJob = viewModelScope.launch {
            waterRecordDao.observeOpenCountByDevice(deviceId).collect { count ->
                _uiState.update { state ->
                    if (state.deviceId == deviceId) state.copy(openCount = count) else state
                }
            }
        }

        // 异步补全 Room 中完整名称、SN 与收藏状态
        viewModelScope.launch {
            val stored = deviceRepository.getById(deviceId) ?: return@launch
            val resolvedName = stored.customName.ifBlank { stored.name.ifBlank { initialName } }
            val resolvedSn = sn ?: ValveControlRepository.extractDeviceSn(stored.qrContent)
            _uiState.update { state ->
                if (state.deviceId != deviceId) {
                    state
                } else {
                    state.copy(
                        deviceName = resolvedName,
                        deviceSn = resolvedSn,
                        isFavorite = stored.isFavorite,
                    )
                }
            }
        }
    }

    /** 主按钮点击：就绪态发起开阀，已开阀态发起关阀，请求进行中忽略防重入。 */
    fun onPrimaryActionClick() {
        when (_uiState.value.phase) {
            ValveControlPhase.Ready -> openValve()
            is ValveControlPhase.Open -> closeValve()
            ValveControlPhase.Opening, is ValveControlPhase.Closing -> Unit
        }
    }

    /** 主动发起在线开阀 */
    fun openValve() {
        val current = _uiState.value
        if (current.phase != ValveControlPhase.Ready) return

        val sn = current.deviceSn
        if (sn.isNullOrBlank()) {
            showFeedback("无法解析设备序列号，请重新扫码", isError = true)
            return
        }

        feedbackClearJob?.cancel()
        _uiState.update {
            it.copy(
                phase = ValveControlPhase.Opening,
                feedbackMessage = null,
                feedbackIsError = false,
            )
        }

        controlJob?.cancel()
        controlJob = viewModelScope.launch {
            if (sessionManager.isBanned.first()) {
                val reason = sessionManager.banReason.first()
                val msg = if (reason.isNotBlank()) "账号已被封禁：$reason" else "账号已被封禁，暂时无法开阀"
                _uiState.update {
                    it.copy(
                        phase = ValveControlPhase.Ready,
                        feedbackMessage = msg,
                        feedbackIsError = true,
                    )
                }
                return@launch
            }
            val userId = sessionManager.userId.first()?.takeIf { it.isNotBlank() }
            val studentId = sessionManager.resolveStudentId()
            val nowMs = System.currentTimeMillis()
            if (userId != null && nowMs - lastBanVerifiedAtMs > BAN_VERIFY_CACHE_MS) {
                val check = withTimeoutOrNull(BAN_VERIFY_TIMEOUT_MS) {
                    deviceSyncRepository.verifyNotBanned(userId, studentId)
                }
                val err = check?.exceptionOrNull()
                if (err is DeviceSyncRepository.BannedException) {
                    _uiState.update {
                        it.copy(
                            phase = ValveControlPhase.Ready,
                            feedbackMessage = err.message ?: "账号已被封禁，暂时无法开阀",
                            feedbackIsError = true,
                        )
                    }
                    return@launch
                }
                if (check?.isSuccess == true) {
                    lastBanVerifiedAtMs = System.currentTimeMillis()
                }
            }
            Log.d(TAG, "openValve: deviceId=${current.deviceId}, sn=$sn")
            when (val result = valveControlRepository.openValveOnline(sn)) {
                is ValveOpenResult.Success -> {
                    val now = System.currentTimeMillis()
                    recordAction(
                        deviceId = current.deviceId,
                        deviceName = current.deviceName,
                        action = "open",
                        result = "success",
                        message = "在线开阀成功",
                    )
                    if (current.deviceId.isNotBlank()) {
                        deviceRepository.updateLastUsed(current.deviceId)
                    }
                    reportUsageAsync(current.deviceId.ifBlank { sn }, current.deviceName)
                    _uiState.update {
                        it.copy(
                            phase = ValveControlPhase.Open(
                                startedAtMs = now,
                                serverTimestamp = result.serverTimestamp,
                            ),
                            feedbackMessage = "水阀已开启，正在出水",
                            feedbackIsError = false,
                        )
                    }
                }

                is ValveOpenResult.Failure -> {
                    recordAction(
                        deviceId = current.deviceId,
                        deviceName = current.deviceName,
                        action = "open",
                        result = "fail",
                        message = result.message,
                    )
                    _uiState.update {
                        it.copy(
                            phase = ValveControlPhase.Ready,
                            feedbackMessage = result.message,
                            feedbackIsError = true,
                        )
                    }
                }
            }
        }
    }

    /** 主动发起在线关阀 */
    fun closeValve() {
        val current = _uiState.value
        val openPhase = current.phase as? ValveControlPhase.Open ?: return

        val sn = current.deviceSn
        if (sn.isNullOrBlank()) {
            resetLocalPhase("设备序列号缺失，已复位状态")
            return
        }

        feedbackClearJob?.cancel()
        _uiState.update {
            it.copy(
                phase = ValveControlPhase.Closing(
                    startedAtMs = openPhase.startedAtMs,
                    serverTimestamp = openPhase.serverTimestamp,
                ),
                feedbackMessage = null,
                feedbackIsError = false,
            )
        }

        controlJob?.cancel()
        controlJob = viewModelScope.launch {
            Log.d(TAG, "closeValve: deviceId=${current.deviceId}, sn=$sn")
            when (val result = valveControlRepository.closeValveOnline(sn, openPhase.serverTimestamp)) {
                ValveCloseResult.Success -> {
                    recordAction(
                        deviceId = current.deviceId,
                        deviceName = current.deviceName,
                        action = "close",
                        result = "success",
                        message = "在线关阀成功",
                    )
                    _uiState.update {
                        it.copy(
                            phase = ValveControlPhase.Ready,
                            feedbackMessage = "水阀已关闭",
                            feedbackIsError = false,
                        )
                    }
                    scheduleClearSuccessFeedback()
                }

                is ValveCloseResult.Failure -> {
                    recordAction(
                        deviceId = current.deviceId,
                        deviceName = current.deviceName,
                        action = "close",
                        result = "fail",
                        message = result.message,
                    )
                    // 饮水机若已通过物理按钮停水，服务端可能返回「已关闭/未开启/无需关闭」类提示，此时直接优雅复位
                    val alreadyStopped = isValveAlreadyStoppedMessage(result.message)
                    if (alreadyStopped) {
                        _uiState.update {
                            it.copy(
                                phase = ValveControlPhase.Ready,
                                feedbackMessage = "检测到水阀已停水，状态已复位",
                                feedbackIsError = false,
                            )
                        }
                        scheduleClearSuccessFeedback()
                    } else {
                        _uiState.update {
                            it.copy(
                                phase = openPhase,
                                feedbackMessage = result.message,
                                feedbackIsError = true,
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * 兼容饮水机物理实体按钮停水：允许用户一键将当前页面状态复位回就绪态。
     */
    fun resetLocalPhase(hint: String = "已重置为就绪态") {
        controlJob?.cancel()
        feedbackClearJob?.cancel()
        _uiState.update {
            it.copy(
                phase = ValveControlPhase.Ready,
                feedbackMessage = hint,
                feedbackIsError = false,
            )
        }
        scheduleClearSuccessFeedback()
    }

    /**
     * 退出开阀页收束回列表时调用：立即取消未完成请求并复位为就绪态，不残留跨页面出水态。
     */
    fun resetSession() {
        controlJob?.cancel()
        feedbackClearJob?.cancel()
        _uiState.update {
            it.copy(
                phase = ValveControlPhase.Ready,
                feedbackMessage = null,
                feedbackIsError = false,
            )
        }
    }

    private fun showFeedback(message: String, isError: Boolean) {
        feedbackClearJob?.cancel()
        _uiState.update {
            it.copy(
                feedbackMessage = message,
                feedbackIsError = isError,
            )
        }
        if (!isError) scheduleClearSuccessFeedback()
    }

    private fun scheduleClearSuccessFeedback() {
        feedbackClearJob?.cancel()
        feedbackClearJob = viewModelScope.launch {
            delay(2600L)
            _uiState.update { state ->
                if (!state.feedbackIsError) state.copy(feedbackMessage = null) else state
            }
        }
    }

    private suspend fun recordAction(
        deviceId: String,
        deviceName: String,
        action: String,
        result: String,
        message: String,
    ) {
        if (deviceId.isBlank()) return
        waterRecordDao.insert(
            WaterRecord(
                deviceId = deviceId,
                deviceName = deviceName,
                action = action,
                result = result,
                message = message,
            ),
        )
    }

    private fun reportUsageAsync(deviceId: String, deviceName: String) {
        viewModelScope.launch {
            val userId = sessionManager.userId.first()?.takeIf { it.isNotBlank() } ?: return@launch
            val studentId = sessionManager.resolveStudentId()
            deviceSyncRepository.reportWaterUsageAsync(
                userId = userId,
                studentId = studentId,
                deviceId = deviceId,
                deviceName = deviceName,
            )
        }
    }
}

/**
 * 收窄「物理停水已复位」判定：排除含失败/连接/超时等网络错误文案，
 * 避免真实关阀失败时误判为已停水并复位界面造成持续扣费风险。
 */
internal fun isValveAlreadyStoppedMessage(message: String): Boolean {
    val trimmed = message.trim()
    if (trimmed.isEmpty()) return false
    val errorKeywords = listOf("失败", "连接", "超时", "异常", "错误", "网络")
    if (errorKeywords.any { trimmed.contains(it) }) return false
    val stoppedPhrases = listOf("已关闭", "已关阀", "未开启", "无需关闭", "已停止", "已结束")
    return stoppedPhrases.any { trimmed.contains(it) }
}
