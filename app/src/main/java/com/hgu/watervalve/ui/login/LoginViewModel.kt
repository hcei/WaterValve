package com.hgu.watervalve.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CasCookieBundle
import com.hgu.watervalve.data.local.security.GuardDecision
import com.hgu.watervalve.data.local.security.LoginAttemptGuard
import com.hgu.watervalve.data.remote.cas.CasAuthClient
import com.hgu.watervalve.data.remote.cas.CasLoginResult
import com.hgu.watervalve.data.remote.cas.SecondAuthInfo
import com.hgu.watervalve.data.remote.cas.SmsSendResult
import com.hgu.watervalve.data.remote.cas.SmsSubmitResult
import com.hgu.watervalve.data.repository.AuthRepository
import com.hgu.watervalve.data.repository.AuthResult
import com.hgu.watervalve.data.repository.AuthStage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 悬浮登录 Modal 内部步骤。 */
enum class LoginStep {
    /** 账密（及按需内联图形验证码）主表单 */
    Credentials,

    /** 短信二次认证内联步骤（同 Modal 平滑切步，不套双层弹窗） */
    SmsVerify,

    /** 校园网页登录兜底（大尺寸圆角悬浮 Modal） */
    WebFallback,
}

/** 原生登录 Modal 不可变状态快照。 */
data class LoginFormState(
    val step: LoginStep = LoginStep.Credentials,
    val studentId: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val captchaRequired: Boolean = false,
    val captchaCode: String = "",
    val captchaBytes: ByteArray? = null,
    val captchaLoading: Boolean = false,
    val isAuthenticating: Boolean = false,
    val authenticatingText: String = "正在安全登录…",
    val errorMessage: String? = null,
    val suggestWebFallback: Boolean = false,
    val samePasswordBlocked: Boolean = false,
    val cooldownSeconds: Int = 0,
    val networkRetryBanner: Boolean = false,
    val smsInfo: SecondAuthInfo? = null,
    val smsCode: String = "",
    val smsCountdownSeconds: Int = 0,
    val smsSending: Boolean = false,
    val smsError: String? = null,
    val authSuccessVersion: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LoginFormState) return false
        return step == other.step &&
            studentId == other.studentId &&
            password == other.password &&
            passwordVisible == other.passwordVisible &&
            captchaRequired == other.captchaRequired &&
            captchaCode == other.captchaCode &&
            captchaBytes.contentEquals(other.captchaBytes) &&
            captchaLoading == other.captchaLoading &&
            isAuthenticating == other.isAuthenticating &&
            authenticatingText == other.authenticatingText &&
            errorMessage == other.errorMessage &&
            suggestWebFallback == other.suggestWebFallback &&
            samePasswordBlocked == other.samePasswordBlocked &&
            cooldownSeconds == other.cooldownSeconds &&
            networkRetryBanner == other.networkRetryBanner &&
            smsInfo == other.smsInfo &&
            smsCode == other.smsCode &&
            smsCountdownSeconds == other.smsCountdownSeconds &&
            smsSending == other.smsSending &&
            smsError == other.smsError &&
            authSuccessVersion == other.authSuccessVersion
    }

    override fun hashCode(): Int {
        var result = step.hashCode()
        result = 31 * result + studentId.hashCode()
        result = 31 * result + password.hashCode()
        result = 31 * result + passwordVisible.hashCode()
        result = 31 * result + captchaRequired.hashCode()
        result = 31 * result + captchaCode.hashCode()
        result = 31 * result + (captchaBytes?.contentHashCode() ?: 0)
        result = 31 * result + captchaLoading.hashCode()
        result = 31 * result + isAuthenticating.hashCode()
        result = 31 * result + authenticatingText.hashCode()
        result = 31 * result + (errorMessage?.hashCode() ?: 0)
        result = 31 * result + suggestWebFallback.hashCode()
        result = 31 * result + samePasswordBlocked.hashCode()
        result = 31 * result + cooldownSeconds
        result = 31 * result + networkRetryBanner.hashCode()
        result = 31 * result + (smsInfo?.hashCode() ?: 0)
        result = 31 * result + smsCode.hashCode()
        result = 31 * result + smsCountdownSeconds
        result = 31 * result + smsSending.hashCode()
        result = 31 * result + (smsError?.hashCode() ?: 0)
        result = 31 * result + authSuccessVersion
        return result
    }
}

/**
 * 原生 CAS 悬浮登录 ViewModel：
 * - 聚焦懒预热 `CasAuthClient.prefetchLoginContext()`（打开页面零网络请求）；
 * - 按 `sha256(studentId)` 隔离的语义防锁号闸门与实时倒计时；
 * - 输入修改仅清错误条，**独立保留 `captchaRequired`**（仅切学号或登录成功后清除）；
 * - 短信二次认证在同 Modal 内平滑切步（自动首条、60s 倒计时、错码清输入保倒计时、退出置空上下文）；
 * - 认证超 3 秒文案平滑切为「正在同步校园会话…」；
 * - 兼容 WebView 兜底拦截 `?ticket=ST-` 与 3 枚 CAS Cookie 回收。
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val casAuthClient: CasAuthClient,
    private val sessionStore: AuthSessionStore,
    private val loginAttemptGuard: LoginAttemptGuard,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginFormState())
    val state: StateFlow<LoginFormState> = _state.asStateFlow()

    private var prefetchedOnce = false
    private var prefetchJob: Job? = null
    private var authJob: Job? = null
    private var smsRequestJob: Job? = null
    private var loadStudentIdJob: Job? = null
    private var slowHintJob: Job? = null
    private var cooldownTimerJob: Job? = null
    private var smsTimerJob: Job? = null

    init {
        loadRememberedStudentId(clearExisting = false)
    }

    /** 同步外部下发的断网重连横幅标志（冷启动 5s 续签超时/断网时置 true）。 */
    fun syncNetworkRetryBanner(enabled: Boolean) {
        _state.update { it.copy(networkRetryBanner = enabled) }
    }

    /** 退登后重新初始化登录表单（取消飞行中登录/短信协程、刷新预填学号、清空密码/验证码/错误）。 */
    fun resetForFreshLogin(networkRetryBanner: Boolean = false) {
        authJob?.cancel()
        authJob = null
        smsRequestJob?.cancel()
        smsRequestJob = null
        prefetchJob?.cancel()
        prefetchJob = null
        loadStudentIdJob?.cancel()
        loadStudentIdJob = null
        cancelTimers()
        prefetchedOnce = false
        casAuthClient.clearPreparedContext()
        _state.update {
            LoginFormState(
                networkRetryBanner = networkRetryBanner,
                authSuccessVersion = it.authSuccessVersion,
            )
        }
        loadRememberedStudentId(clearExisting = true)
    }

    private fun loadRememberedStudentId(clearExisting: Boolean) {
        loadStudentIdJob?.cancel()
        loadStudentIdJob = viewModelScope.launch {
            val saved = sessionStore.rememberedStudentId.first().orEmpty()
            _state.update { cur ->
                val targetId = if (clearExisting || cur.studentId.isBlank()) saved else cur.studentId
                cur.copy(studentId = targetId)
            }
            if (saved.isNotBlank()) {
                refreshCooldownForStudent(saved)
            }
        }
    }

    /** 学号或密码框首次获焦时后台静默预热 CAS 表单上下文。 */
    fun onInputFocused() {
        if (prefetchedOnce || prefetchJob?.isActive == true) return
        prefetchedOnce = true
        prefetchJob = viewModelScope.launch {
            val res = casAuthClient.prefetchLoginContext(forceRefresh = false)
            if (res.hitWebVpn) {
                _state.update {
                    it.copy(
                        errorMessage = "检测到校外 WebVPN 网关，建议使用校园网页登录",
                        suggestWebFallback = true,
                    )
                }
            } else if (res.ready && res.captchaRequired) {
                _state.update {
                    it.copy(
                        captchaRequired = true,
                        captchaBytes = res.captchaBytes ?: it.captchaBytes,
                    )
                }
            } else if (!res.ready) {
                // 允许用户稍后重新聚焦或提交时再次拉取
                prefetchedOnce = false
            }
        }
    }

    fun onStudentIdChanged(value: String) {
        val sanitized = value.replace("\n", "").replace("\r", "")
        val previousTrimmed = _state.value.studentId.trim()
        val switchedAccount = previousTrimmed.isNotEmpty() && previousTrimmed != sanitized.trim()
        _state.update { cur ->
            cur.copy(
                studentId = sanitized,
                errorMessage = null,
                samePasswordBlocked = false,
                suggestWebFallback = false,
                // 仅在切换学号时重置图形验证码需求
                captchaRequired = if (switchedAccount) false else cur.captchaRequired,
                captchaCode = if (switchedAccount) "" else cur.captchaCode,
                captchaBytes = if (switchedAccount) null else cur.captchaBytes,
            )
        }
        refreshCooldownForStudent(sanitized)
    }

    fun onPasswordChanged(value: String) {
        // 修改密码仅清除错误条与同错密拦截提示，独立保留 captchaRequired
        _state.update {
            it.copy(
                password = value,
                errorMessage = null,
                samePasswordBlocked = false,
                suggestWebFallback = false,
            )
        }
    }

    fun togglePasswordVisible() {
        _state.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun onCaptchaCodeChanged(value: String) {
        val cleaned = value.filter { !it.isWhitespace() }.take(8)
        _state.update {
            it.copy(
                captchaCode = cleaned,
                errorMessage = null,
            )
        }
    }

    fun refreshCaptcha() {
        if (_state.value.captchaLoading) return
        viewModelScope.launch {
            _state.update { it.copy(captchaLoading = true) }
            val bytes = casAuthClient.refreshCaptcha()
            _state.update {
                it.copy(
                    captchaLoading = false,
                    captchaBytes = bytes ?: it.captchaBytes,
                    captchaCode = "",
                    errorMessage = if (bytes == null) "图形验证码加载失败，请重试" else it.errorMessage,
                )
            }
        }
    }

    /** 提交账密登录（含语义防锁号闸门校验）。 */
    fun submitCredentials() {
        val cur = _state.value
        if (cur.isAuthenticating) return
        val id = cur.studentId.trim()
        val pwd = cur.password
        if (id.isEmpty()) {
            _state.update { it.copy(errorMessage = "请输入学号或工号") }
            return
        }
        if (pwd.isEmpty()) {
            _state.update { it.copy(errorMessage = "请输入统一身份认证密码") }
            return
        }
        if (cur.captchaRequired && cur.captchaCode.isBlank()) {
            _state.update { it.copy(errorMessage = "请输入图形验证码") }
            return
        }

        // 防锁号闸门前置检查（零网络请求）
        when (val decision = loginAttemptGuard.checkBeforeSubmit(id, pwd)) {
            GuardDecision.Allowed -> Unit
            is GuardDecision.SameRejectedPassword -> {
                _state.update {
                    it.copy(
                        errorMessage = decision.message,
                        samePasswordBlocked = true,
                        suggestWebFallback = true,
                    )
                }
                return
            }
            is GuardDecision.Cooldown -> {
                startCooldownTimer(id, decision.remainingSeconds)
                _state.update {
                    it.copy(
                        errorMessage = decision.message,
                        cooldownSeconds = decision.remainingSeconds,
                        suggestWebFallback = decision.remainingSeconds >= 60,
                    )
                }
                return
            }
            is GuardDecision.WindowLimitExceeded -> {
                startCooldownTimer(id, decision.remainingSeconds)
                _state.update {
                    it.copy(
                        errorMessage = decision.message,
                        cooldownSeconds = decision.remainingSeconds,
                        suggestWebFallback = true,
                    )
                }
                return
            }
        }

        startAuthenticatingHint()
        authJob?.cancel()
        authJob = viewModelScope.launch {
            val result = casAuthClient.loginWithPassword(
                studentId = id,
                password = pwd,
                authcode = if (cur.captchaRequired) cur.captchaCode.trim() else null,
            )
            when (result) {
                is CasLoginResult.Success -> {
                    loginAttemptGuard.recordLoginSuccess(id)
                    completeWithTicket(result.ticket, result.casCookies, fallbackStudentId = id)
                }
                is CasLoginResult.NeedCaptcha -> {
                    // 纯验证码要求不计入防锁号窗口
                    stopAuthenticatingHint()
                    _state.update {
                        it.copy(
                            isAuthenticating = false,
                            captchaRequired = true,
                            captchaBytes = result.captchaBytes ?: it.captchaBytes,
                            captchaCode = "",
                            errorMessage = result.message ?: "请输入图形验证码",
                        )
                    }
                }
                is CasLoginResult.NeedSmsAuth -> {
                    stopAuthenticatingHint()
                    casAuthClient.clearPreparedContext()
                    _state.update {
                        it.copy(
                            step = LoginStep.SmsVerify,
                            isAuthenticating = false,
                            errorMessage = null,
                            smsInfo = result.secondAuthInfo,
                            smsCode = "",
                            smsSending = false,
                            smsError = null,
                            smsCountdownSeconds = 0,
                        )
                    }
                    // 首次进入自动发首条短信（发失败则不启倒计时并留手点重发）
                    triggerSendSms(result.secondAuthInfo)
                }
                is CasLoginResult.NeedWebFallback -> {
                    stopAuthenticatingHint()
                    val autoEnterWeb = result.reason.contains("WebVPN", ignoreCase = true)
                    _state.update {
                        it.copy(
                            step = if (autoEnterWeb) LoginStep.WebFallback else LoginStep.Credentials,
                            isAuthenticating = false,
                            errorMessage = result.reason,
                            suggestWebFallback = true,
                        )
                    }
                }
                is CasLoginResult.Failure -> {
                    stopAuthenticatingHint()
                    if (result.isCredentialError) {
                        loginAttemptGuard.recordCredentialRejection(id, pwd)
                        val remaining = loginAttemptGuard.remainingBlockSeconds(id)
                        if (remaining > 0) startCooldownTimer(id, remaining)
                        _state.update {
                            it.copy(
                                isAuthenticating = false,
                                errorMessage = result.message,
                                samePasswordBlocked = true,
                                cooldownSeconds = remaining,
                                suggestWebFallback = remaining >= 60,
                                captchaRequired = it.captchaRequired || result.captchaRequired,
                                captchaBytes = result.captchaBytes ?: it.captchaBytes,
                                captchaCode = if (result.captchaRequired || it.captchaRequired) "" else it.captchaCode,
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                isAuthenticating = false,
                                errorMessage = result.message,
                                suggestWebFallback = !result.isNetworkError,
                            )
                        }
                    }
                }
            }
        }
    }

    /** 断网保留健康 TGC 时一键重试静默重连。 */
    fun retryTgcReconnect() {
        if (_state.value.isAuthenticating) return
        startAuthenticatingHint("正在重连校园通行证…")
        authJob?.cancel()
        authJob = viewModelScope.launch {
            val res = authRepository.refreshUwcToken(staleToken = null, forceTgcFallback = true)
            stopAuthenticatingHint()
            if (res.isSuccess) {
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        password = "",
                        errorMessage = null,
                        networkRetryBanner = false,
                        captchaRequired = false,
                        captchaCode = "",
                        captchaBytes = null,
                        authSuccessVersion = it.authSuccessVersion + 1,
                    )
                }
            } else {
                val err = res.exceptionOrNull()
                val transient = authRepository.isTransientFailure(err)
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        networkRetryBanner = transient,
                        errorMessage = if (transient) {
                            "仍无法连接校园网，请检查网络后重试"
                        } else {
                            "校园通行证已过期，请输入学号和密码登录"
                        },
                    )
                }
            }
        }
    }

    // ── 短信二次认证内联步骤 ──

    private fun triggerSendSms(info: SecondAuthInfo) {
        if (_state.value.smsSending) return
        smsRequestJob?.cancel()
        smsRequestJob = viewModelScope.launch {
            _state.update { it.copy(smsSending = true, smsError = null) }
            when (val res = casAuthClient.sendSmsCode(info)) {
                is SmsSendResult.Success -> {
                    _state.update { it.copy(smsSending = false, smsError = null) }
                    startSmsCountdown()
                }
                is SmsSendResult.Error -> {
                    // 发送失败不启 60s 倒计时，留给用户立即手点重发
                    _state.update { it.copy(smsSending = false, smsError = res.message) }
                }
            }
        }
    }

    fun resendSmsCode() {
        val cur = _state.value
        val info = cur.smsInfo ?: return
        if (cur.smsSending || cur.smsCountdownSeconds > 0) return
        triggerSendSms(info)
    }

    fun onSmsCodeChanged(raw: String) {
        val digits = raw.filter { it.isDigit() }.take(SMS_CODE_LENGTH)
        _state.update { it.copy(smsCode = digits, smsError = null) }
        if (digits.length == SMS_CODE_LENGTH && !_state.value.isAuthenticating) {
            submitSmsCode()
        }
    }

    fun submitSmsCode() {
        val cur = _state.value
        if (cur.isAuthenticating) return
        val info = cur.smsInfo ?: return
        val code = cur.smsCode.trim()
        if (code.length < SMS_CODE_LENGTH) {
            _state.update { it.copy(smsError = "请输入 6 位短信验证码") }
            return
        }

        startAuthenticatingHint()
        authJob?.cancel()
        authJob = viewModelScope.launch {
            when (val res = casAuthClient.submitSmsCode(info, code)) {
                is SmsSubmitResult.Success -> {
                    val sid = cur.studentId.trim().ifBlank { info.username }
                    loginAttemptGuard.recordLoginSuccess(sid)
                    completeWithTicket(res.ticket, res.casCookies, fallbackStudentId = sid)
                }
                is SmsSubmitResult.Error -> {
                    stopAuthenticatingHint()
                    // 错码留在短信步骤、清空 6 格输入、不重置 60s 倒计时，并使用最新 execution
                    _state.update {
                        it.copy(
                            isAuthenticating = false,
                            smsCode = "",
                            smsError = res.message,
                            smsInfo = res.updatedInfo ?: it.smsInfo,
                        )
                    }
                }
            }
        }
    }

    fun backFromSmsToCredentials() {
        smsTimerJob?.cancel()
        // 离开短信页必须置空 PreparedCasContext，确保主表单重拉全新 execution
        casAuthClient.clearPreparedContext()
        prefetchedOnce = false
        _state.update {
            it.copy(
                step = LoginStep.Credentials,
                isAuthenticating = false,
                smsInfo = null,
                smsCode = "",
                smsCountdownSeconds = 0,
                smsSending = false,
                smsError = null,
            )
        }
    }

    // ── 网页登录兜底 ──

    fun openWebFallback() {
        smsTimerJob?.cancel()
        casAuthClient.clearPreparedContext()
        prefetchedOnce = false
        _state.update {
            it.copy(
                step = LoginStep.WebFallback,
                errorMessage = null,
                smsInfo = null,
                smsCode = "",
                smsCountdownSeconds = 0,
                smsSending = false,
                smsError = null,
            )
        }
    }

    fun backFromWebFallback() {
        _state.update {
            it.copy(
                step = LoginStep.Credentials,
                isAuthenticating = false,
            )
        }
    }

    /** 兼容 WebView 拦截 `?ticket=ST-` 与回收的 3 枚 CAS Cookie。 */
    fun onTicketReceived(ticket: String, casCookies: CasCookieBundle? = null) {
        if (_state.value.isAuthenticating) return
        startAuthenticatingHint()
        authJob?.cancel()
        authJob = viewModelScope.launch {
            completeWithTicket(
                ticket = ticket,
                casCookies = casCookies,
                fallbackStudentId = _state.value.studentId.trim(),
            )
        }
    }

    /** Modal 被关闭进入只读预览态时清理临时二次认证/网页状态（保留学号方便再开）。 */
    fun onModalDismissed() {
        if (_state.value.step != LoginStep.Credentials) {
            smsTimerJob?.cancel()
            casAuthClient.clearPreparedContext()
            prefetchedOnce = false
            _state.update {
                it.copy(
                    step = LoginStep.Credentials,
                    smsInfo = null,
                    smsCode = "",
                    smsCountdownSeconds = 0,
                    smsSending = false,
                    smsError = null,
                )
            }
        }
    }

    private suspend fun completeWithTicket(
        ticket: String,
        casCookies: CasCookieBundle?,
        fallbackStudentId: String,
    ) {
        val result = authRepository.authenticate(
            ticket = ticket,
            casCookies = casCookies,
            onProgress = { stage ->
                // 保持稳重克制文案；超过 3 秒由 slowHintJob 切换
                if (stage == AuthStage.LOGIN_BY_TOKEN && _state.value.authenticatingText != SLOW_AUTH_HINT) {
                    _state.update { it.copy(authenticatingText = "正在安全登录…") }
                }
            },
        )
        stopAuthenticatingHint()
        when (result) {
            is AuthResult.Success -> {
                val resolvedId = result.perCode.ifBlank { fallbackStudentId }
                if (resolvedId.isNotBlank()) {
                    loginAttemptGuard.recordLoginSuccess(resolvedId)
                    sessionStore.saveRememberedStudentId(resolvedId)
                }
                smsTimerJob?.cancel()
                cooldownTimerJob?.cancel()
                prefetchedOnce = false
                _state.update {
                    it.copy(
                        step = LoginStep.Credentials,
                        studentId = resolvedId.ifBlank { it.studentId },
                        password = "",
                        captchaRequired = false,
                        captchaCode = "",
                        captchaBytes = null,
                        isAuthenticating = false,
                        errorMessage = null,
                        samePasswordBlocked = false,
                        suggestWebFallback = false,
                        cooldownSeconds = 0,
                        networkRetryBanner = false,
                        smsInfo = null,
                        smsCode = "",
                        smsCountdownSeconds = 0,
                        smsError = null,
                        authSuccessVersion = it.authSuccessVersion + 1,
                    )
                }
            }
            is AuthResult.Error -> {
                val msg = result.message.ifBlank { "会话同步失败，请稍后重试" }
                _state.update { cur ->
                    if (cur.step == LoginStep.SmsVerify) {
                        cur.copy(isAuthenticating = false, smsError = msg, smsCode = "")
                    } else {
                        cur.copy(
                            step = LoginStep.Credentials,
                            isAuthenticating = false,
                            errorMessage = msg,
                            suggestWebFallback = true,
                        )
                    }
                }
            }
        }
    }

    private fun startAuthenticatingHint(initialText: String = "正在安全登录…") {
        slowHintJob?.cancel()
        _state.update {
            it.copy(
                isAuthenticating = true,
                authenticatingText = initialText,
                errorMessage = null,
            )
        }
        slowHintJob = viewModelScope.launch {
            delay(SLOW_HINT_DELAY_MS)
            _state.update { cur ->
                if (cur.isAuthenticating) cur.copy(authenticatingText = SLOW_AUTH_HINT) else cur
            }
        }
    }

    private fun stopAuthenticatingHint() {
        slowHintJob?.cancel()
        slowHintJob = null
    }

    private fun refreshCooldownForStudent(studentId: String) {
        val remaining = loginAttemptGuard.remainingBlockSeconds(studentId)
        if (remaining > 0) {
            startCooldownTimer(studentId, remaining)
        } else {
            cooldownTimerJob?.cancel()
            _state.update { it.copy(cooldownSeconds = 0) }
        }
    }

    private fun startCooldownTimer(studentId: String, initialSeconds: Int) {
        cooldownTimerJob?.cancel()
        val trimmed = studentId.trim()
        _state.update { it.copy(cooldownSeconds = initialSeconds.coerceAtLeast(0)) }
        cooldownTimerJob = viewModelScope.launch {
            while (true) {
                delay(1_000L)
                val left = loginAttemptGuard.remainingBlockSeconds(trimmed)
                if (_state.value.studentId.trim() != trimmed) break
                _state.update { it.copy(cooldownSeconds = left) }
                if (left <= 0) break
            }
        }
    }

    private fun startSmsCountdown() {
        smsTimerJob?.cancel()
        _state.update { it.copy(smsCountdownSeconds = SMS_RESEND_SECONDS) }
        smsTimerJob = viewModelScope.launch {
            var left = SMS_RESEND_SECONDS
            while (left > 0) {
                delay(1_000L)
                left--
                _state.update { it.copy(smsCountdownSeconds = left) }
            }
        }
    }

    private fun cancelTimers() {
        prefetchJob?.cancel()
        slowHintJob?.cancel()
        cooldownTimerJob?.cancel()
        smsTimerJob?.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        cancelTimers()
    }

    companion object {
        const val SMS_CODE_LENGTH: Int = 6
        const val SMS_RESEND_SECONDS: Int = 60
        private const val SLOW_HINT_DELAY_MS: Long = 3_000L
        private const val SLOW_AUTH_HINT: String = "正在同步校园会话…"
    }
}
