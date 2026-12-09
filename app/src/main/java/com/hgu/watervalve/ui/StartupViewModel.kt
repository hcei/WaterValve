package com.hgu.watervalve.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.repository.AuthRepository
import com.hgu.watervalve.data.repository.SessionEpochChangedException
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** 桌面小组件 Deep-Link 目标载荷（对应 `EXTRA_DEVICE_ID` + `EXTRA_QR_CONTENT`）。 */
data class DeepLinkTarget(
    val deviceId: String?,
    val qrContent: String,
)

/** 全局会话生命周期状态（驱动单主壳层的清晰主页 / 顶部恢复胶囊 / 悬浮登录 Modal）。 */
sealed interface SessionStatus {
    /** 极短暂本地票据检查（仅几毫秒，保持主页清晰不闪弹窗）。 */
    data object Checking : SessionStatus

    /** 无有效 `uwcToken`，正在通过 `uisJwt` 或健康 `CASTGC` 后台静默续签（上限 5 秒）。 */
    data object Restoring : SessionStatus

    /** 已有有效 `uwcToken`，主页全功能可用。 */
    data object Authenticated : SessionStatus

    /** 未登录或凭证已失效；[networkRetryBanner] 为 `true` 表示因断网/超时保留了健康票据。 */
    data class Unauthenticated(
        val networkRetryBanner: Boolean = false,
    ) : SessionStatus
}

/**
 * 应用启动与全局会话协调器：
 * - 在 `Dispatchers.IO` 异步校验本地 `uwcToken`（彻底移除主线程 Keystore/认证 `runBlocking`）；
 * - 缺 `uwcToken` 但有 `uisJwt` 或健康 `CASTGC` 时带 **5 秒总超时** 执行两级静默续签；
 * - 管理悬浮登录 Modal 的开关（支持关闭进入只读预览态）与开发者预览入口；
 * - 通过缓冲 `Channel<DeepLinkTarget>` 统一承接冷/热启动 Widget Deep-Link。
 */
@HiltViewModel
class StartupViewModel @Inject constructor(
    private val sessionStore: AuthSessionStore,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _sessionStatus = MutableStateFlow<SessionStatus>(SessionStatus.Checking)
    val sessionStatus: StateFlow<SessionStatus> = _sessionStatus.asStateFlow()

    /** 真实未登录态下悬浮登录 Modal 是否展开（允许关闭进入只读预览态）。 */
    private val _isLoginModalOpen = MutableStateFlow(false)
    val isLoginModalOpen: StateFlow<Boolean> = _isLoginModalOpen.asStateFlow()

    /** 开发者选项触发的预览态 Modal（已登录时查看真实模糊背景与调参，不改动登录态）。 */
    private val _isPreviewModalOpen = MutableStateFlow(false)
    val isPreviewModalOpen: StateFlow<Boolean> = _isPreviewModalOpen.asStateFlow()

    /** 会话重置递增版本号，用于退登后通知 LoginViewModel 刷新学号与表单。 */
    private val _loginResetTick = MutableStateFlow(0)
    val loginResetTick: StateFlow<Int> = _loginResetTick.asStateFlow()

    private val _pendingDeepLink = MutableStateFlow<DeepLinkTarget?>(null)
    val pendingDeepLink: StateFlow<DeepLinkTarget?> = _pendingDeepLink.asStateFlow()

    private val deepLinkChannel = Channel<DeepLinkTarget>(Channel.BUFFERED)
    val deepLinkEvents: Flow<DeepLinkTarget> = deepLinkChannel.receiveAsFlow()

    init {
        evaluateColdStartSession()
    }

    private fun evaluateColdStartSession() {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                sessionStore.readColdStartSnapshot()
            }
            val uwc = snapshot.uwcToken
            val uis = snapshot.uisToken
            val tgc = snapshot.casTgc
            val tgcUnhealthy = snapshot.casTgcUnhealthy

            if (uwc != null) {
                _sessionStatus.value = SessionStatus.Authenticated
                _isLoginModalOpen.value = false
                return@launch
            }

            val canSilentRestore = uis != null || (tgc != null && !tgcUnhealthy)
            if (!canSilentRestore) {
                _sessionStatus.value = SessionStatus.Unauthenticated(networkRetryBanner = false)
                _isLoginModalOpen.value = true
                return@launch
            }

            // 直接渲染清晰主页 + 顶部恢复胶囊（Glisse Progress），带 5 秒总超时尝试静默续签
            _sessionStatus.value = SessionStatus.Restoring
            val timedResult = withTimeoutOrNull(SILENT_RESTORE_TIMEOUT_MS) {
                authRepository.refreshUwcToken(staleToken = null, forceTgcFallback = true)
            }

            // 防止续签期间发生手动退登覆盖状态
            if (_sessionStatus.value !is SessionStatus.Restoring) return@launch

            when {
                timedResult == null -> {
                    // 超时：保持 CASTGC 健康，弹带「重连校园通行证」横幅的登录 Modal
                    _sessionStatus.value = SessionStatus.Unauthenticated(networkRetryBanner = true)
                    _isLoginModalOpen.value = true
                }
                timedResult.isSuccess -> {
                    _sessionStatus.value = SessionStatus.Authenticated
                    _isLoginModalOpen.value = false
                }
                else -> {
                    val err = timedResult.exceptionOrNull()
                    if (err is SessionEpochChangedException) {
                        _sessionStatus.value = SessionStatus.Unauthenticated(networkRetryBanner = false)
                        _isLoginModalOpen.value = true
                    } else {
                        val transient = authRepository.isTransientFailure(err)
                        _sessionStatus.value = SessionStatus.Unauthenticated(networkRetryBanner = transient)
                        _isLoginModalOpen.value = true
                    }
                }
            }
        }
    }

    /** 推入冷启动或 `onNewIntent` 收到的 Widget Deep-Link。 */
    fun emitDeepLink(deviceId: String?, qrContent: String) {
        if (deviceId.isNullOrBlank()) return
        val target = DeepLinkTarget(deviceId = deviceId, qrContent = qrContent)
        if (_sessionStatus.value is SessionStatus.Authenticated) {
            deepLinkChannel.trySend(target)
        } else {
            _pendingDeepLink.value = target
            if (_sessionStatus.value is SessionStatus.Unauthenticated) {
                _isLoginModalOpen.value = true
            }
        }
    }

    /** 认证成功后消费并清空暂存的 Deep-Link，防止重复跳转。 */
    fun consumePendingDeepLink(): DeepLinkTarget? {
        val current = _pendingDeepLink.value ?: return null
        _pendingDeepLink.value = null
        return current
    }

    /** 重新打开悬浮登录 Modal（只读预览态点击设备/扫码/登录入口时调用）。 */
    fun openLoginModal() {
        if (_sessionStatus.value is SessionStatus.Unauthenticated) {
            _isLoginModalOpen.value = true
        }
    }

    /** 关闭悬浮登录 Modal 进入只读预览态（或退出开发者预览）。 */
    fun dismissLoginModal() {
        _isLoginModalOpen.value = false
        _isPreviewModalOpen.value = false
    }

    /** 开发者选项：打开可关闭的登录 Modal 预览（不影响真实会话）。 */
    fun openPreviewModal() {
        _isPreviewModalOpen.value = true
    }

    /** 原生账密 / 短信 / 网页兜底 / 断网重连任一路径认证成功后调用。 */
    fun onLoginSuccess() {
        _sessionStatus.value = SessionStatus.Authenticated
        _isLoginModalOpen.value = false
        _isPreviewModalOpen.value = false
    }

    /** 原子退登清理完成后调用：清空挂起 Deep-Link、切至未登录态并自动弹出悬浮登录 Modal（不杀进程）。 */
    fun onLoggedOut() {
        _pendingDeepLink.value = null
        while (deepLinkChannel.tryReceive().isSuccess) {
            // 排空退登前残留 Deep-Link，防止换号后跳入旧账号设备
        }
        _isPreviewModalOpen.value = false
        _sessionStatus.value = SessionStatus.Unauthenticated(networkRetryBanner = false)
        _loginResetTick.value = _loginResetTick.value + 1
        _isLoginModalOpen.value = true
    }

    companion object {
        const val SILENT_RESTORE_TIMEOUT_MS: Long = 5_000L
    }
}
