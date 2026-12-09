package com.hgu.watervalve.data.repository

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CasCookieBundle
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.cas.CasAuthClient
import com.hgu.watervalve.data.remote.cas.TgcExchangeResult
import com.hgu.watervalve.data.remote.cookie.SessionCookieJar
import com.hgu.watervalve.data.remote.crypto.UwcCrypto
import com.hgu.watervalve.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 认证仓库：CAS ticket → UIS Token → UWC Token 完整链路与两级静默续签。
 *
 * ## 并发与代次保护
 * - `refreshMutex` + `staleToken` **Compare-And-Refresh**：并发携同一旧票只发一次刷新；
 *   学校单会话被异地顶号传入新 `staleToken` 时准确穿透重刷；
 * - `sessionEpoch`：退登时立即自增，阻断飞行中的刷新/认证响应幽灵写回本地存储；
 * - **两级自愈边界**：`IOException`/超时/HTTP `5xx` 绝不触发 Level 0-B，也绝不判废 `CASTGC`；
 *   仅 `uisJwt` 缺失、HTTP `401/403` 或业务码非 `1` 时才进入 Level 0-B（`CASTGC` 静默换票）。
 */
@Singleton
class AuthRepository internal constructor(
    private val api: UwcApiService,
    private val sessionStore: AuthSessionStore,
    private val cookieJar: SessionCookieJar,
    private val casAuthClient: CasAuthClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val logoutScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    @Inject
    constructor(
        api: UwcApiService,
        sessionStore: AuthSessionStore,
        cookieJar: SessionCookieJar,
        casAuthClient: CasAuthClient,
    ) : this(
        api = api,
        sessionStore = sessionStore,
        cookieJar = cookieJar,
        casAuthClient = casAuthClient,
        ioDispatcher = Dispatchers.IO,
    )

    private val refreshMutex = Mutex()
    private val sessionEpoch = AtomicLong(0L)

    /**
     * 执行完整认证链（三步：`casLogin` → `getUisToken` → `loginByToken`）。
     *
     * @param ticket CAS 回调返回的 `ST-xxxxx` 一次性 ticket
     * @param casCookies 可选：随登录/WebView 回收的 CAS 长期票据三元组
     * @param onProgress 可选：每步开始时的进度回调
     */
    suspend fun authenticate(
        ticket: String,
        casCookies: CasCookieBundle? = null,
        onProgress: ((AuthStage) -> Unit)? = null,
    ): AuthResult = withContext(ioDispatcher) {
        val expectedEpoch = sessionEpoch.get()
        // 与 refreshUwcToken 共用互斥锁，避免后台刷新与前台登录并发互顶单会话
        refreshMutex.withLock {
            if (sessionEpoch.get() != expectedEpoch) {
                return@withLock AuthResult.Error(
                    stage = AuthStage.UNKNOWN,
                    message = "会话已退出，认证已取消",
                    cause = SessionEpochChangedException(),
                )
            }
            authenticateInternal(
                ticket = ticket,
                casCookies = casCookies,
                expectedEpoch = expectedEpoch,
                onProgress = onProgress,
            )
        }
    }

    private suspend fun authenticateInternal(
        ticket: String,
        casCookies: CasCookieBundle?,
        expectedEpoch: Long,
        onProgress: ((AuthStage) -> Unit)?,
    ): AuthResult = withContext(ioDispatcher) {
        try {
            // ── 第 1 步：CAS ticket → UIS SESSION ──
            onProgress?.invoke(AuthStage.CAS_LOGIN)
            val service = Constants.CAS_SERVICE_URL
            val nonce = UwcCrypto.generateNonce()
            val timestamp = UwcCrypto.generateTimestamp().toString()
            val signData = "service=$service&ticket=$ticket"
            val sign = UwcCrypto.signUis(signData)

            val casResponse = api.casLogin(
                ticket = ticket,
                service = service,
                auth = Constants.UIS_AUTHORIZATION,
                sign = sign,
                nonce = nonce,
                timestamp = timestamp,
            )

            if (!casResponse.isSuccessful) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.CAS_LOGIN,
                    message = "CAS 认证失败 (HTTP ${casResponse.code()})",
                    cause = HttpStatusException(casResponse.code(), "CAS 认证失败"),
                )
            }

            // ── 第 2 步：SESSION → UIS JWT ──
            onProgress?.invoke(AuthStage.GET_UIS_TOKEN)
            val uisResponse = api.getUisToken()

            if (!uisResponse.isSuccessful) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.GET_UIS_TOKEN,
                    message = "获取 UIS Token 失败 (HTTP ${uisResponse.code()})",
                    cause = HttpStatusException(uisResponse.code(), "获取 UIS Token 失败"),
                )
            }

            val uisBody = uisResponse.body()
            val uisData = uisBody?.get("data")
            val uisJwt: String = when (uisData) {
                is Map<*, *> -> uisData["value"] as? String ?: ""
                else -> ""
            }

            if (uisJwt.isBlank()) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.GET_UIS_TOKEN,
                    message = "UIS 响应中未找到 Token",
                )
            }

            if (sessionEpoch.get() != expectedEpoch) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.GET_UIS_TOKEN,
                    message = "会话已退出，认证已取消",
                    cause = SessionEpochChangedException(),
                )
            }

            // ── 第 3 步：UIS JWT → UWC Token ──
            onProgress?.invoke(AuthStage.LOGIN_BY_TOKEN)
            val paramStr = UwcCrypto.buildParamStr(mapOf("uiastoken" to uisJwt))

            val uwcResponse = api.loginByToken(
                token = uisJwt,
                timestamp = UwcCrypto.generateTimestamp().toString(),
                nonce = UwcCrypto.generateNonce(),
                paramStr = paramStr,
            )

            if (!uwcResponse.isSuccessful) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.LOGIN_BY_TOKEN,
                    message = "换取 UWC Token 失败 (HTTP ${uwcResponse.code()})",
                    cause = HttpStatusException(uwcResponse.code(), "换取 UWC Token 失败"),
                )
            }

            val uwcBody = uwcResponse.body()
            val resultMap = uwcBody?.get("resultMap") as? String
            if (resultMap.isNullOrBlank()) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.LOGIN_BY_TOKEN,
                    message = "UWC 响应中未找到 resultMap",
                )
            }

            val decrypted = UwcCrypto.decryptResponse(resultMap)
            if (!isBusinessCodeSuccess(decrypted)) {
                val msg = decrypted["msg"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: "换取 UWC Token 被拒绝"
                return@withContext AuthResult.Error(
                    stage = AuthStage.LOGIN_BY_TOKEN,
                    message = msg,
                )
            }
            val data = UwcCrypto.parseDataField(decrypted)

            val uwcToken = data["token"] as? String ?: ""
            if (uwcToken.isBlank()) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.LOGIN_BY_TOKEN,
                    message = "解密后未找到 UWC Token",
                )
            }

            // 写入前二次核对代次，防止退登后飞行中响应幽灵写回
            if (sessionEpoch.get() != expectedEpoch) {
                return@withContext AuthResult.Error(
                    stage = AuthStage.LOGIN_BY_TOKEN,
                    message = "会话已退出，认证结果已丢弃",
                    cause = SessionEpochChangedException(),
                )
            }

            val accNum = (data["accNum"] as? Number)?.toLong()?.toString() ?: data["accNum"]?.toString() ?: ""
            val epId = (data["epId"] as? Number)?.toInt()?.toString() ?: data["epId"]?.toString() ?: "1"
            val userId = (data["userId"] as? Number)?.toLong()?.toString() ?: data["userId"]?.toString() ?: ""
            val perCode = (data["perCode"] as? Number)?.toLong()?.toString() ?: data["perCode"]?.toString() ?: ""

            sessionStore.saveAuthenticatedSession(
                uisToken = uisJwt,
                uwcToken = uwcToken,
                sessionCookie = cookieJar.currentCookie(),
                accNum = accNum,
                epId = epId,
                userId = userId,
                perCode = perCode,
                casCookies = casCookies,
            )

            AuthResult.Success(
                uisToken = uisJwt,
                uwcToken = uwcToken,
                accNum = accNum,
                epId = epId,
                userId = userId,
                perCode = perCode,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AuthResult.Error(
                stage = AuthStage.UNKNOWN,
                message = e.message ?: "认证过程发生未知错误",
                cause = e,
            )
        }
    }

    /**
     * 刷新 UWC Token（Compare-And-Refresh + `sessionEpoch` + Level 0-A/0-B 两级自愈）。
     *
     * @param staleToken 调用方持有的失效旧票；并发协程若已将其替换为新票，直接复用返回避免互顶。
     * @param forceTgcFallback Level 0-A（UIS JWT）明确失效时是否尝试 Level 0-B（`CASTGC` 静默换票）。
     */
    suspend fun refreshUwcToken(
        staleToken: String? = null,
        forceTgcFallback: Boolean = true,
    ): Result<String> = withContext(ioDispatcher) {
        val startEpoch = sessionEpoch.get()
        refreshMutex.withLock {
            if (sessionEpoch.get() != startEpoch) {
                return@withLock Result.failure(SessionEpochChangedException())
            }

            val latestToken = sessionStore.uwcToken.first()
            if (staleToken != null && !latestToken.isNullOrBlank() && latestToken != staleToken) {
                return@withLock Result.success(latestToken)
            }

            // ── Level 0-A：使用 UIS JWT 刷新 UWC Token ──
            val uisJwt = sessionStore.uisToken.first()
            var uisDefinitivelyInvalid = uisJwt.isNullOrBlank()

            if (!uisJwt.isNullOrBlank()) {
                try {
                    val paramStr = UwcCrypto.buildParamStr(mapOf("uiastoken" to uisJwt))
                    val uwcResponse = api.loginByToken(
                        token = uisJwt,
                        timestamp = UwcCrypto.generateTimestamp().toString(),
                        nonce = UwcCrypto.generateNonce(),
                        paramStr = paramStr,
                    )
                    val httpCode = uwcResponse.code()
                    when {
                        httpCode == 401 || httpCode == 403 -> {
                            uisDefinitivelyInvalid = true
                        }
                        httpCode >= 500 -> {
                            // 服务端瞬态异常：绝不走 Level 0-B，绝不判废 CASTGC
                            return@withLock Result.failure(
                                HttpStatusException(httpCode, "刷新 UWC Token 失败 (HTTP $httpCode)"),
                            )
                        }
                        !uwcResponse.isSuccessful -> {
                            return@withLock Result.failure(
                                HttpStatusException(httpCode, "刷新 UWC Token 失败 (HTTP $httpCode)"),
                            )
                        }
                        else -> {
                            val resultMap = uwcResponse.body()?.get("resultMap") as? String
                            if (resultMap.isNullOrBlank()) {
                                uisDefinitivelyInvalid = true
                            } else {
                                val decrypted = UwcCrypto.decryptResponse(resultMap)
                                if (!isBusinessCodeSuccess(decrypted)) {
                                    uisDefinitivelyInvalid = true
                                } else {
                                    val data = UwcCrypto.parseDataField(decrypted)
                                    val newToken = data["token"] as? String ?: ""
                                    if (newToken.isBlank()) {
                                        uisDefinitivelyInvalid = true
                                    } else {
                                        if (sessionEpoch.get() != startEpoch) {
                                            return@withLock Result.failure(SessionEpochChangedException())
                                        }
                                        sessionStore.saveUwcToken(newToken)
                                        return@withLock Result.success(newToken)
                                    }
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    // 瞬态网络异常：绝不触发 Level 0-B，绝不判废 CASTGC
                    return@withLock Result.failure(e)
                } catch (e: Exception) {
                    return@withLock Result.failure(e)
                }
            }

            // ── Level 0-B：使用健康 CASTGC 静默换取 ST-ticket ──
            if (!uisDefinitivelyInvalid || !forceTgcFallback) {
                return@withLock Result.failure(UisTokenMissingException("UIS Token 不存在或已失效，需要重新登录"))
            }

            val tgc = sessionStore.casTgc.first()
            val tgcUnhealthy = sessionStore.casTgcUnhealthy.first()
            if (tgc.isNullOrBlank() || tgcUnhealthy) {
                return@withLock Result.failure(UisTokenMissingException("登录凭证已失效，需要重新登录"))
            }

            val seedBundle = CasCookieBundle(
                tgc = tgc,
                session = sessionStore.casSession.first(),
                doubleLogin = sessionStore.casDoubleLogin.first(),
            )

            when (val tgcResult = casAuthClient.exchangeTicketByTgc(seedBundle)) {
                is TgcExchangeResult.Success -> {
                    if (sessionEpoch.get() != startEpoch) {
                        return@withLock Result.failure(SessionEpochChangedException())
                    }
                    when (val authRes = authenticateInternal(
                        ticket = tgcResult.ticket,
                        casCookies = tgcResult.refreshedCookies,
                        expectedEpoch = startEpoch,
                        onProgress = null,
                    )) {
                        is AuthResult.Success -> Result.success(authRes.uwcToken)
                        is AuthResult.Error -> {
                            val cause = authRes.cause
                            when {
                                cause is SessionEpochChangedException -> Result.failure(cause)
                                isTransientError(cause) -> Result.failure(cause ?: IOException(authRes.message))
                                else -> {
                                    // 业务明确拒票，标废 TGC
                                    if (sessionEpoch.get() == startEpoch) {
                                        sessionStore.setCasTgcUnhealthy(true)
                                    }
                                    Result.failure(UisTokenMissingException(authRes.message))
                                }
                            }
                        }
                    }
                }
                TgcExchangeResult.TgcExpired -> {
                    if (sessionEpoch.get() == startEpoch) {
                        sessionStore.setCasTgcUnhealthy(true)
                    }
                    Result.failure(UisTokenMissingException("校园通行证已过期，请重新登录"))
                }
                is TgcExchangeResult.NeedManualLogin -> {
                    Result.failure(UisTokenMissingException(tgcResult.reason))
                }
                is TgcExchangeResult.NetworkError -> {
                    // 保持 CASTGC 健康
                    Result.failure(IOException(tgcResult.message))
                }
            }
        }
    }

    /**
     * 纯认证层退登（与 Android SDK / Room / WorkManager 解耦，可纯 JVM 单测）。
     *
     * 1. 采集当前持久化的 CAS Cookie 快照（合并可选 WebView 快照）；
     * 2. 立即递增 [sessionEpoch]，屏蔽飞行中的 `refreshUwcToken` / `authenticate` 写回；
     * 3. 在独立作用域（2 秒超时、失败静默）异步发 `GET CAS_LOGOUT_URL`；
     * 4. 清空内存 Cookie 容器与加密认证键（按 [keepStudentId] 决定是否保留学号）。
     */
    suspend fun logoutFromAuth(
        keepStudentId: Boolean,
        extraWebViewCookies: CasCookieBundle? = null,
    ) = withContext(ioDispatcher) {
        val currentBundle = CasCookieBundle(
            tgc = sessionStore.casTgc.first()?.takeIf { it.isNotBlank() } ?: extraWebViewCookies?.tgc,
            session = sessionStore.casSession.first()?.takeIf { it.isNotBlank() } ?: extraWebViewCookies?.session,
            doubleLogin = sessionStore.casDoubleLogin.first()?.takeIf { it.isNotBlank() }
                ?: extraWebViewCookies?.doubleLogin,
        )

        // 先推进代次，确保正在飞行中的刷新协程无法再写回旧会话
        sessionEpoch.incrementAndGet()

        if (currentBundle.hasAny()) {
            logoutScope.launch {
                withTimeoutOrNull(LOGOUT_NETWORK_TIMEOUT_MS) {
                    casAuthClient.sendLogoutRequest(currentBundle)
                }
            }
        }

        cookieJar.clearCookie()
        casAuthClient.clearForegroundState()
        sessionStore.clearAuthSession(keepStudentId = keepStudentId)
    }

    /** 判断某错误是否属于瞬态网络/服务端异常（不判废 CASTGC，可保留断网重连横幅）。 */
    fun isTransientFailure(throwable: Throwable?): Boolean = isTransientError(throwable)

    companion object {
        private const val LOGOUT_NETWORK_TIMEOUT_MS: Long = 2_000L

        /** Gson 常将 JSON 整数 `1` 反序列化为 `Double(1.0)`；统一按数值/字符串安全判定。 */
        internal fun isBusinessCodeSuccess(decrypted: Map<String, Any?>): Boolean {
            if (!decrypted.containsKey("code")) return true
            val code = decrypted["code"] ?: return true
            return (code as? Number)?.toInt() == 1 || code.toString().trim() == "1"
        }

        internal fun isTransientError(throwable: Throwable?): Boolean = when (throwable) {
            is IOException -> true
            is HttpStatusException -> throwable.code >= 500
            else -> false
        }
    }
}

/** 携带 HTTP 状态码的认证异常，用于精确区分 401/403 业务失效与 5xx 瞬态异常。 */
class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

/** 退登导致会话代次变更，用于阻断飞行中响应写回。 */
class SessionEpochChangedException : CancellationException("会话已变更，忽略过期认证写回")

/** UIS Token 缺失（需重新登录）：后台刷新 Worker 据此区分「终止」与「重试」 */
class UisTokenMissingException(message: String) : IllegalStateException(message)

/** 认证结果 */
sealed class AuthResult {
    data class Success(
        val uisToken: String,
        val uwcToken: String,
        val accNum: String,
        val epId: String,
        val userId: String,
        val perCode: String,
    ) : AuthResult()

    data class Error(
        val stage: AuthStage,
        val message: String,
        val cause: Throwable? = null,
    ) : AuthResult()
}

/** 认证失败阶段 */
enum class AuthStage {
    CAS_LOGIN,
    GET_UIS_TOKEN,
    LOGIN_BY_TOKEN,
    UNKNOWN,
}
