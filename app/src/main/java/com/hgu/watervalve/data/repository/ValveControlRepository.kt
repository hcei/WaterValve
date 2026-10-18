package com.hgu.watervalve.data.repository

import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.crypto.UwcCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** 在线开阀结果 */
sealed interface ValveOpenResult {
    /** 开阀成功，[serverTimestamp] 为服务器返回的时间戳（关阀接口需回传，暂存备用） */
    data class Success(val serverTimestamp: String?) : ValveOpenResult

    /**
     * 开阀失败。
     * @param shouldOpenApp true 时由调用方自动拉起 App 开阀页走原流程（如未登录/Token 失效）
     */
    data class Failure(val message: String, val shouldOpenApp: Boolean = false) : ValveOpenResult
}

/**
 * 开阀控制仓库：在线开阀（服务器下发指令，无需蓝牙）。
 *
 * 协议来源：SPA openValve 页 chunk-0a8d96bb 逆向（见 agent_memory/bugs.md 关键事实）。
 * 请求封装与登录链路完全一致（paramStr 加密体 + sign + token/timestamp/nonceStr 头）。
 */
@Singleton
class ValveControlRepository @Inject constructor(
    private val api: UwcApiService,
    private val authRepository: AuthRepository,
    private val sessionManager: SessionManager,
) {

    /** 在线开阀。[deviceSn] 为设备序列号（QR 内容中 sn 参数，即 SPA 侧 device.BleID） */
    suspend fun openValveOnline(deviceSn: String): ValveOpenResult = withContext(Dispatchers.IO) {
        val accNum = sessionManager.userAccNum.first() ?: ""
        val uwcToken = sessionManager.uwcToken.first() ?: ""
        if (uwcToken.isBlank() || accNum.isBlank()) {
            return@withContext ValveOpenResult.Failure("未登录或登录已过期", shouldOpenApp = true)
        }

        var result = doOpen(uwcToken, accNum, deviceSn)
        // 服务器按单会话校验：App 每次启动自动登录都会换发新 token，
        // 小组件持有的本地 token 可能已被顶掉（"账号已在别处登录"/"登录失效"）。
        // 此时刷新 token（与 App 启动同路径）并重试一次，重试用的新 token 即活跃会话。
        if (result is ValveOpenResult.Failure && result.message.contains("登录")) {
            val refreshed = authRepository.refreshUwcToken()
            if (refreshed.isFailure) {
                return@withContext ValveOpenResult.Failure(
                    "登录状态已过期，请先打开 App", shouldOpenApp = true,
                )
            }
            val freshToken = sessionManager.uwcToken.first() ?: ""
            result = doOpen(freshToken, accNum, deviceSn)
            // 刷新后仍报登录类错误：token 无法自愈，回落 App 走原流程
            if (result is ValveOpenResult.Failure && result.message.contains("登录")) {
                result = result.copy(shouldOpenApp = true)
            }
        }
        result
    }

    private suspend fun doOpen(uwcToken: String, accNum: String, deviceSn: String): ValveOpenResult =
        withContext(Dispatchers.IO) {
            try {
                val paramStr = UwcCrypto.buildParamStr(
                    mapOf("seqNo" to deviceSn, "accNum" to accNum)
                )
                val response = api.openValueOnline(
                    uwcToken = uwcToken,
                    timestamp = UwcCrypto.generateTimestamp().toString(),
                    nonce = UwcCrypto.generateNonce(),
                    paramStr = paramStr,
                )

                if (!response.isSuccessful) {
                    return@withContext ValveOpenResult.Failure("服务器错误 (HTTP ${response.code()})")
                }

                val resultMap = response.body()?.get("resultMap") as? String
                if (resultMap.isNullOrBlank()) {
                    return@withContext ValveOpenResult.Failure("响应数据异常")
                }

                val decrypted = UwcCrypto.decryptResponse(resultMap)
                if ("${decrypted["code"]}" == "1") {
                    val data = UwcCrypto.parseDataField(decrypted)
                    ValveOpenResult.Success(serverTimestamp = data["timestamp"]?.toString())
                } else {
                    val message = decrypted["msg"] as? String
                        ?: decrypted["errMsg"] as? String
                        ?: "开阀失败"
                    // 服务器侧鉴权失效（如"登录失效"/"账号已在别处登录"）：
                    // 触发上层刷新 token 重试或回落 App
                    ValveOpenResult.Failure(message = message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ValveOpenResult.Failure("网络异常: ${e.message ?: e.javaClass.simpleName}")
            }
        }

    companion object {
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
