package com.hgu.watervalve.data.repository

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.crypto.UwcCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

/** 在线开阀结果 */
sealed interface ValveOpenResult {
    /** 开阀成功，[serverTimestamp] 为服务器返回的时间戳（关阀接口需回传） */
    data class Success(val serverTimestamp: String?) : ValveOpenResult

    /**
     * 开阀失败。
     * @param shouldOpenApp true 时由调用方自动拉起 App 开阀页走原流程（如未登录/Token 失效）
     */
    data class Failure(val message: String, val shouldOpenApp: Boolean = false) : ValveOpenResult
}

/** 在线关阀结果 */
sealed interface ValveCloseResult {
    data object Success : ValveCloseResult

    data class Failure(val message: String, val shouldOpenApp: Boolean = false) : ValveCloseResult
}

/**
 * 开阀控制仓库：在线开阀（服务器下发指令，无需蓝牙）。
 *
 * 协议来源：SPA openValve 页 chunk-0a8d96bb 逆向（见 agent_memory/bugs.md 关键事实）。
 * 请求封装与登录链路完全一致（paramStr 加密体 + sign + token/timestamp/nonceStr 头）。
 */
@Singleton
class ValveControlRepository internal constructor(
    private val api: UwcApiService,
    private val sessionStore: AuthSessionStore,
    private val refreshToken: suspend (staleToken: String) -> Result<Unit>,
) {

    @Inject
    constructor(
        api: UwcApiService,
        authRepository: AuthRepository,
        sessionManager: SessionManager,
    ) : this(
        api = api,
        sessionStore = sessionManager,
        refreshToken = { staleToken -> authRepository.refreshUwcToken(staleToken = staleToken).map { } },
    )

    private data class AttemptOutcome<T>(
        val result: T,
        val shouldRefreshAuth: Boolean,
    )

    /** 在线开阀。[deviceSn] 为设备序列号（QR 内容中 sn 参数，即 SPA 侧 device.BleID） */
    suspend fun openValveOnline(deviceSn: String): ValveOpenResult = withContext(Dispatchers.IO) {
        val accNum = sessionStore.userAccNum.first().orEmpty()
        if (accNum.isBlank()) {
            return@withContext ValveOpenResult.Failure("未登录或登录已过期", shouldOpenApp = true)
        }
        executeEncryptedWithRetry(
            params = mapOf("seqNo" to deviceSn, "accNum" to accNum),
            defaultErrorMessage = "开阀失败",
            refreshErrorMessage = "登录状态已过期，请先打开 App",
            callApi = { token, ts, nonce, paramStr ->
                api.openValueOnline(
                    uwcToken = token,
                    timestamp = ts,
                    nonce = nonce,
                    paramStr = paramStr,
                )
            },
            onSuccess = { decrypted ->
                val data = UwcCrypto.parseDataField(decrypted)
                ValveOpenResult.Success(
                    serverTimestamp = normalizeServerTimestamp(data["timestamp"]),
                )
            },
            onFailure = { message, shouldOpenApp ->
                ValveOpenResult.Failure(message = message, shouldOpenApp = shouldOpenApp)
            },
        )
    }

    /**
     * 在线关阀。[deviceSn] 为设备序列号，[serverTimestamp] 为本次开阀响应返回的时间戳。
     * 同样支持单会话失效自动刷新 Token 重试一次。
     */
    suspend fun closeValveOnline(
        deviceSn: String,
        serverTimestamp: String?,
    ): ValveCloseResult = withContext(Dispatchers.IO) {
        val tsLong = parseServerTimestampLong(serverTimestamp)
            ?: return@withContext ValveCloseResult.Failure("缺少本次开阀凭证，如水阀已停请重置状态")
        executeEncryptedWithRetry(
            params = mapOf("seqNo" to deviceSn, "timestamp" to tsLong),
            defaultErrorMessage = "关阀失败",
            refreshErrorMessage = "登录状态已过期，请重新登录",
            callApi = { token, ts, nonce, paramStr ->
                api.closeValueOnline(
                    uwcToken = token,
                    timestamp = ts,
                    nonce = nonce,
                    paramStr = paramStr,
                )
            },
            onSuccess = { ValveCloseResult.Success },
            onFailure = { message, shouldOpenApp ->
                ValveCloseResult.Failure(message = message, shouldOpenApp = shouldOpenApp)
            },
        )
    }

    private suspend fun <T> executeEncryptedWithRetry(
        params: Map<String, Any>,
        defaultErrorMessage: String,
        refreshErrorMessage: String,
        callApi: suspend (token: String, timestamp: String, nonce: String, paramStr: String) -> Response<Map<String, Any>>,
        onSuccess: (Map<String, Any?>) -> T,
        onFailure: (message: String, shouldOpenApp: Boolean) -> T,
    ): T {
        val uwcToken = sessionStore.uwcToken.first().orEmpty()
        if (uwcToken.isBlank()) {
            return onFailure("未登录或登录已过期", true)
        }

        // 服务器按单会话校验：本地 token 可能已被他端或后台启动登录顶掉，遇鉴权失败先刷新并重试一次。
        val firstAttempt = executeEncryptedOnce(
            uwcToken = uwcToken,
            params = params,
            defaultErrorMessage = defaultErrorMessage,
            callApi = callApi,
            onSuccess = onSuccess,
            onFailure = onFailure,
        )
        if (!firstAttempt.shouldRefreshAuth) {
            return firstAttempt.result
        }

        val refreshed = refreshToken(uwcToken)
        if (refreshed.isFailure) {
            return onFailure(refreshErrorMessage, true)
        }
        val freshToken = sessionStore.uwcToken.first().orEmpty()
        if (freshToken.isBlank()) {
            return onFailure(refreshErrorMessage, true)
        }
        val retryAttempt = executeEncryptedOnce(
            uwcToken = freshToken,
            params = params,
            defaultErrorMessage = defaultErrorMessage,
            callApi = callApi,
            onSuccess = onSuccess,
            onFailure = { message, _ -> onFailure(message, true) },
        )
        return retryAttempt.result
    }

    private suspend fun <T> executeEncryptedOnce(
        uwcToken: String,
        params: Map<String, Any>,
        defaultErrorMessage: String,
        callApi: suspend (token: String, timestamp: String, nonce: String, paramStr: String) -> Response<Map<String, Any>>,
        onSuccess: (Map<String, Any?>) -> T,
        onFailure: (message: String, shouldOpenApp: Boolean) -> T,
    ): AttemptOutcome<T> {
        return try {
            val paramStr = UwcCrypto.buildParamStr(params)
            val response = callApi(
                uwcToken,
                UwcCrypto.generateTimestamp().toString(),
                UwcCrypto.generateNonce(),
                paramStr,
            )

            if (!response.isSuccessful) {
                val httpCode = response.code()
                return AttemptOutcome(
                    result = onFailure("服务器错误 (HTTP $httpCode)", false),
                    shouldRefreshAuth = httpCode == 401 || httpCode == 403,
                )
            }

            val resultMap = response.body()?.get("resultMap") as? String
            if (resultMap.isNullOrBlank()) {
                return AttemptOutcome(
                    result = onFailure("响应数据异常", false),
                    shouldRefreshAuth = false,
                )
            }

            val decrypted = UwcCrypto.decryptResponse(resultMap)
            if (isSuccessCode(decrypted["code"])) {
                AttemptOutcome(
                    result = onSuccess(decrypted),
                    shouldRefreshAuth = false,
                )
            } else {
                val message = decrypted["msg"] as? String
                    ?: decrypted["errMsg"] as? String
                    ?: defaultErrorMessage
                AttemptOutcome(
                    result = onFailure(message, false),
                    shouldRefreshAuth = isSessionExpiredMessage(message),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AttemptOutcome(
                result = onFailure("网络异常: ${e.message ?: e.javaClass.simpleName}", false),
                shouldRefreshAuth = false,
            )
        }
    }

    companion object {
        internal fun isSuccessCode(raw: Any?): Boolean = when (raw) {
            is Number -> raw.toInt() == 1 && raw.toDouble() == 1.0
            is String -> raw.trim().let { it == "1" || it == "1.0" }
            else -> false
        }

        internal fun isSessionExpiredMessage(message: String): Boolean {
            if (message.contains("登录")) return true
            val lower = message.lowercase()
            return lower.contains("token失效") ||
                lower.contains("token过期") ||
                lower.contains("token无效")
        }
        /**
         * 规范化服务器返回的时间戳，规避 Gson 将长整型反序列化为 `Double` 后
         * `.toString()` 变成科学计数法（如 `1.73366E12`）导致关阀验签失败。
         */
        fun normalizeServerTimestamp(raw: Any?): String? = when (raw) {
            null -> null
            is Long -> raw.toString()
            is Int -> raw.toLong().toString()
            is Number -> {
                val d = raw.toDouble()
                if (d.isFinite()) d.toLong().toString() else null
            }
            is String -> {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) {
                    null
                } else {
                    trimmed.toLongOrNull()?.toString()
                        ?: trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()?.toString()
                        ?: trimmed
                }
            }
            else -> raw.toString().trim().takeIf { it.isNotEmpty() }
        }

        /** 将开阀返回的服务器时间戳解析为精确整数，供 `closeValueOnline` 传入。 */
        fun parseServerTimestampLong(raw: String?): Long? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            return trimmed.toLongOrNull()
                ?: trimmed.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
        }

        /**
         * 从 QR 内容中提取设备序列号 sn。
         *
         * 收藏设备的 qrContent 形如
         * `https://ykt.hgu.edu.cn/uwc_webapp/#/?sn=10B7FB1322F5`。
         * 纯字符串解析，不依赖 android.net.Uri，便于单元测试。
         */
        fun extractDeviceSn(qrContent: String): String? {
            val idx = qrContent.indexOf("sn=")
            if (idx < 0) return null
            val rest = qrContent.substring(idx + 3)
            val end = rest.indexOfFirst { it == '&' || it == '#' }
            val sn = if (end < 0) rest else rest.substring(0, end)
            return sn.takeIf { it.isNotBlank() }
        }
    }
}
