package com.hgu.watervalve.data.remote.cas

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CasCookieBundle
import com.hgu.watervalve.di.CasClient
import com.hgu.watervalve.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** 原生账密登录结果契约。 */
sealed class CasLoginResult {
    data class Success(
        val ticket: String,
        val casCookies: CasCookieBundle,
    ) : CasLoginResult()

    class NeedCaptcha(
        val message: String?,
        val captchaBytes: ByteArray?,
    ) : CasLoginResult()

    data class NeedSmsAuth(
        val secondAuthInfo: SecondAuthInfo,
    ) : CasLoginResult()

    data class NeedWebFallback(
        val reason: String,
    ) : CasLoginResult()

    class Failure(
        val message: String,
        val isCredentialError: Boolean,
        val isNetworkError: Boolean,
        val captchaRequired: Boolean = false,
        val captchaBytes: ByteArray? = null,
    ) : CasLoginResult()
}

/** 预热登录表单上下文结果。 */
class CasPrefetchResult(
    val ready: Boolean,
    val captchaRequired: Boolean = false,
    val captchaBytes: ByteArray? = null,
    val hitWebVpn: Boolean = false,
    val message: String? = null,
)

/** 发送二次认证短信结果。 */
sealed class SmsSendResult {
    data class Success(val message: String? = null) : SmsSendResult()
    data class Error(val message: String) : SmsSendResult()
}

/** 提交二次认证短信验证码结果。 */
sealed class SmsSubmitResult {
    data class Success(
        val ticket: String,
        val casCookies: CasCookieBundle,
    ) : SmsSubmitResult()

    data class Error(
        val message: String,
        val updatedInfo: SecondAuthInfo?,
    ) : SmsSubmitResult()
}

/** 使用持久化 CASTGC 静默换票结果。 */
sealed class TgcExchangeResult {
    data class Success(
        val ticket: String,
        val refreshedCookies: CasCookieBundle,
    ) : TgcExchangeResult()

    data class NeedManualLogin(val reason: String) : TgcExchangeResult()
    data object TgcExpired : TgcExchangeResult()
    data class NetworkError(val message: String) : TgcExchangeResult()
}

/** CAS 端点配置（生产用 `Constants.*`，纯 JVM `MockWebServer` 单测可注入本地端口）。 */
internal data class CasEndpoints(
    val loginUrl: String = Constants.CAS_LOGIN_URL,
    val serviceUrl: String = Constants.CAS_SERVICE_URL,
    val captchaUrl: String = Constants.CAS_CAPTCHA_URL,
    val smsSendUrl: String = Constants.CAS_SMS_SEND_URL,
    val logoutUrl: String = Constants.CAS_LOGOUT_URL,
    val defaultLoginJsUrl: String = Constants.CAS_LOGIN_JS_URL,
    val casHost: String = Constants.CAS_HOST,
    val allowedHosts: Set<String> = setOf(Constants.CAS_HOST, Constants.YKT_HOST),
    val webVpnHost: String = Constants.WEBVPN_HOST,
    val allowHttpForTest: Boolean = false,
)

private data class PreparedCasContext(
    val form: CasLoginForm,
    val postUrl: HttpUrl,
    val rawHtml: String,
    val fetchedAtMillis: Long,
)

/** 线程安全的轻量内存 Cookie 容器（按 domain/path 隔离，前后台互不污染）。 */
internal class InMemoryCasCookieJar(
    private val clock: () -> Long,
) {
    private val cookies = LinkedHashMap<String, Cookie>()

    @Synchronized
    fun clear() {
        cookies.clear()
    }

    @Synchronized
    fun saveFromResponse(url: HttpUrl, responseCookies: List<Cookie>) {
        val now = clock()
        for (c in responseCookies) {
            val key = "${c.name.lowercase()}|${c.domain.lowercase()}|${c.path}"
            if (c.expiresAt <= now || c.value.isEmpty()) {
                cookies.remove(key)
            } else {
                cookies[key] = c
            }
        }
    }

    @Synchronized
    fun seedCasCookies(casHost: String, bundle: CasCookieBundle, secure: Boolean) {
        fun put(name: String, value: String?, path: String) {
            val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return
            val builder = Cookie.Builder()
                .name(name)
                .value(v)
                .hostOnlyDomain(casHost)
                .path(path)
            if (secure) builder.secure()
            val cookie = builder.build()
            cookies["${name.lowercase()}|${casHost.lowercase()}|$path"] = cookie
        }
        put("CASTGC", bundle.tgc, "/cas/")
        put("SESSION", bundle.session, "/")
        put("sudy_doubleLogin", bundle.doubleLogin, "/")
    }

    @Synchronized
    fun buildCookieHeader(url: HttpUrl): String? {
        val now = clock()
        val iter = cookies.entries.iterator()
        val matched = ArrayList<Cookie>()
        while (iter.hasNext()) {
            val c = iter.next().value
            if (c.expiresAt <= now) {
                iter.remove()
            } else if (c.matches(url)) {
                matched.add(c)
            }
        }
        if (matched.isEmpty()) return null
        // 路径更长者排在前面（符合 RFC 6265）
        matched.sortByDescending { it.path.length }
        return matched.joinToString("; ") { "${it.name}=${it.value}" }
    }

    @Synchronized
    fun extractCasCookies(casHost: String): CasCookieBundle {
        val now = clock()
        val casCookies = cookies.values
            .filter { c ->
                c.expiresAt > now &&
                    c.value.isNotBlank() &&
                    (c.domain.equals(casHost, ignoreCase = true) ||
                        casHost.endsWith(".${c.domain}", ignoreCase = true))
            }
            .sortedByDescending { it.path.length }

        val tgc = casCookies.firstOrNull { it.name.equals("CASTGC", ignoreCase = true) }?.value
        val session = casCookies.firstOrNull { it.name.equals("SESSION", ignoreCase = true) }?.value
        val doubleLogin = casCookies.firstOrNull { it.name.equals("sudy_doubleLogin", ignoreCase = true) }?.value
        return CasCookieBundle(tgc = tgc, session = session, doubleLogin = doubleLogin)
    }
}

private sealed class RedirectStep {
    data class TicketCaptured(val ticket: String, val cookies: CasCookieBundle) : RedirectStep()
    data class HtmlResponse(val code: Int, val finalUrl: HttpUrl, val body: String) : RedirectStep()
    data object HitWebVpn : RedirectStep()
    data class UnsafeRedirect(val reason: String) : RedirectStep()
    data object TooManyRedirects : RedirectStep()
}

/**
 * 零依赖校园 CAS 原生认证客户端。
 *
 * - 前台登录态（[foregroundCookieJar] + [preparedContext]，TTL 180s）与后台 TGC 静默换票（每次新建局部一次性
 *   [InMemoryCasCookieJar]）严格隔离；
 * - 所有请求强制携带 `Constants.USER_AGENT`（Chrome Android UA，绝不用微信 UA）；
 * - 手动跟踪多跳相对重定向并做 scheme/host 白名单校验，一旦在 `Location` 发现 `?ticket=ST-` 立即截断返回；
 * - 任何停留在 `/cas/login` 的 HTTP 200 响应均强制刷新 Spring Web Flow `execution`；
 * - 进入短信二次认证或离开短信页时必须置空 [preparedContext]。
 */
@Singleton
class CasAuthClient internal constructor(
    private val client: OkHttpClient,
    private val sessionStore: AuthSessionStore,
    private val endpoints: CasEndpoints,
    private val clock: () -> Long,
) {

    @Inject
    constructor(
        @CasClient client: OkHttpClient,
        sessionStore: AuthSessionStore,
    ) : this(
        client = client,
        sessionStore = sessionStore,
        endpoints = CasEndpoints(),
        clock = System::currentTimeMillis,
    )

    private val foregroundMutex = Mutex()
    private val foregroundCookieJar = InMemoryCasCookieJar(clock)

    @Volatile
    private var preparedContext: PreparedCasContext? = null

    /** 仅置空表单上下文（进入/退出短信二次认证时调用，确保返回主表单后重拉全新 execution）。 */
    fun clearPreparedContext() {
        preparedContext = null
    }

    /** 退登或切号时彻底清空前台 Cookie 容器与表单上下文。 */
    fun clearForegroundState() {
        preparedContext = null
        foregroundCookieJar.clear()
    }

    /**
     * 聚焦懒预热 CAS 登录表单（TTL 180 秒内复用缓存，除非 [forceRefresh] 为 true）。
     */
    suspend fun prefetchLoginContext(forceRefresh: Boolean = false): CasPrefetchResult =
        withContext(Dispatchers.IO) {
            foregroundMutex.withLock {
                val existing = preparedContext
                if (!forceRefresh && existing != null && clock() - existing.fetchedAtMillis < CONTEXT_TTL_MS) {
                    val captchaBytes = if (existing.form.captchaRequired) fetchCaptchaInternal(foregroundCookieJar) else null
                    return@withLock CasPrefetchResult(
                        ready = true,
                        captchaRequired = existing.form.captchaRequired,
                        captchaBytes = captchaBytes,
                    )
                }
                fetchFreshLoginContextLocked()
            }
        }

    /** 复用当前前台会话 Cookie 刷新图形验证码字节。 */
    suspend fun refreshCaptcha(): ByteArray? = withContext(Dispatchers.IO) {
        foregroundMutex.withLock {
            if (preparedContext == null) {
                fetchFreshLoginContextLocked()
            }
            fetchCaptchaInternal(foregroundCookieJar)
        }
    }

    /** 提交原生学号/密码（及可选图形验证码）登录 CAS。 */
    suspend fun loginWithPassword(
        studentId: String,
        password: String,
        authcode: String? = null,
    ): CasLoginResult = withContext(Dispatchers.IO) {
        foregroundMutex.withLock {
            try {
                var ctx = preparedContext
                if (ctx == null || clock() - ctx.fetchedAtMillis >= CONTEXT_TTL_MS) {
                    val prefetch = fetchFreshLoginContextLocked()
                    if (prefetch.hitWebVpn) {
                        return@withLock CasLoginResult.NeedWebFallback("检测到校外 WebVPN 网关，请使用校园网页登录")
                    }
                    ctx = preparedContext ?: return@withLock CasLoginResult.Failure(
                        message = prefetch.message ?: "无法获取校园认证表单，请检查网络或改用网页登录",
                        isCredentialError = false,
                        isNetworkError = true,
                    )
                }

                val encryptedPassword = encryptPasswordWithCachedOrRemoteKey(password, ctx)
                    ?: return@withLock CasLoginResult.NeedWebFallback("无法获取校园认证加密公钥，请改用校园网页登录")

                val formBuilder = FormBody.Builder(Charsets.UTF_8)
                    .add("username", studentId.trim())
                    .add("password", encryptedPassword)
                    .add("execution", ctx.form.execution)
                    .add("_eventId", ctx.form.eventId)
                    .add("loginType", ctx.form.loginType)
                    .add("submit", ctx.form.submit)
                ctx.form.lt?.let { formBuilder.add("lt", it) }
                for ((extraKey, extraVal) in ctx.form.hiddenExtras) {
                    formBuilder.add(extraKey, extraVal)
                }
                if (ctx.form.hiddenExtras.keys.none { it.equals("rememberMe", ignoreCase = true) }) {
                    formBuilder.add("rememberMe", "true")
                }
                val trimmedCode = authcode?.trim().orEmpty()
                if (trimmedCode.isNotEmpty()) {
                    formBuilder.add("authcode", trimmedCode)
                }

                val resolvedPostUrl = ctx.form.formAction
                    ?.let { action -> ctx.postUrl.resolve(action) }
                    ?.takeIf(::isAllowedUrl)
                    ?: ctx.postUrl

                val postRequest = Request.Builder()
                    .url(resolvedPostUrl)
                    .header("User-Agent", Constants.USER_AGENT)
                    .header("Referer", ctx.postUrl.toString())
                    .header("Origin", originOf(resolvedPostUrl))
                    .header("Accept", HTML_ACCEPT)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .post(formBuilder.build())
                    .build()

                when (val step = executeWithSafeRedirects(postRequest, foregroundCookieJar)) {
                    is RedirectStep.TicketCaptured -> {
                        preparedContext = null
                        CasLoginResult.Success(step.ticket, step.cookies)
                    }
                    RedirectStep.HitWebVpn -> {
                        preparedContext = null
                        CasLoginResult.NeedWebFallback("检测到校外 WebVPN 验证，请使用校园网页登录")
                    }
                    is RedirectStep.UnsafeRedirect -> {
                        preparedContext = null
                        CasLoginResult.NeedWebFallback(step.reason)
                    }
                    RedirectStep.TooManyRedirects -> {
                        preparedContext = null
                        CasLoginResult.NeedWebFallback("认证重定向次数过多，请改用校园网页登录")
                    }
                    is RedirectStep.HtmlResponse -> {
                        if (step.code >= 500) {
                            return@withLock CasLoginResult.Failure(
                                message = "校园认证服务暂时不可用 (HTTP ${step.code})",
                                isCredentialError = false,
                                isNetworkError = true,
                            )
                        }
                        handleLoginHtmlResponse(step, studentId.trim())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                CasLoginResult.Failure(
                    message = "网络连接失败，请检查网络后重试",
                    isCredentialError = false,
                    isNetworkError = true,
                )
            } catch (e: Exception) {
                CasLoginResult.Failure(
                    message = e.message?.takeIf { it.isNotBlank() } ?: "登录过程发生异常",
                    isCredentialError = false,
                    isNetworkError = false,
                )
            }
        }
    }

    /** 发送二次认证短信验证码（复用前台 Cookie 容器，严格对齐 `sudy_hgu` `sendSms_double` 契约）。 */
    suspend fun sendSmsCode(info: SecondAuthInfo): SmsSendResult = withContext(Dispatchers.IO) {
        foregroundMutex.withLock {
            try {
                val url = endpoints.smsSendUrl.toHttpUrl()
                val referer = buildEncodedLoginReferer(info.serviceUrl)
                val body = FormBody.Builder(Charsets.UTF_8)
                    .add("request_username", info.username)
                    .add("type", info.type)
                    .build()
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", Constants.USER_AGENT)
                    .header("Referer", referer)
                    .header("Origin", originOf(url))
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Accept", AJAX_JSON_ACCEPT)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .post(body)
                foregroundCookieJar.buildCookieHeader(url)?.let { reqBuilder.header("Cookie", it) }

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    foregroundCookieJar.saveFromResponse(url, Cookie.parseAll(url, resp.headers))
                    val text = resp.body?.string().orEmpty().trim()
                    if (resp.code in REDIRECT_CODES) {
                        return@withLock SmsSendResult.Error("登录会话已失效，请返回重新提交账号密码")
                    }
                    if (!resp.isSuccessful) {
                        return@withLock SmsSendResult.Error("短信发送失败 (HTTP ${resp.code})")
                    }
                    if (SMS_SUCCESS_REGEX.containsMatchIn(text)) {
                        SmsSendResult.Success(extractJsonMessage(text))
                    } else {
                        val extractedMsg = extractJsonMessage(text)
                            ?: text.takeIf { it.isNotEmpty() && !it.startsWith("<") }
                                ?.take(100)
                                ?.let { "短信发送失败：$it" }
                            ?: "短信发送失败，请稍后重试"
                        SmsSendResult.Error(extractedMsg)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                SmsSendResult.Error("网络异常，短信验证码发送失败")
            } catch (e: Exception) {
                SmsSendResult.Error(e.message ?: "短信验证码发送失败")
            }
        }
    }

    /** 提交 6 位短信验证码完成二次认证；HTTP 200 错码时自动刷新并返回最新 [SecondAuthInfo]。 */
    suspend fun submitSmsCode(info: SecondAuthInfo, code: String): SmsSubmitResult =
        withContext(Dispatchers.IO) {
            foregroundMutex.withLock {
                try {
                    val referer = buildEncodedLoginReferer(info.serviceUrl)
                    val baseUrl = referer.toHttpUrlOrNull() ?: endpoints.loginUrl.toHttpUrl()
                    val targetUrl = info.formAction?.let { baseUrl.resolve(it) } ?: baseUrl
                    if (!isAllowedUrl(targetUrl)) {
                        return@withLock SmsSubmitResult.Error("二次认证提交地址异常，请改用校园网页登录", null)
                    }

                    val formBuilder = FormBody.Builder(Charsets.UTF_8)
                        .add("phone", info.phone)
                        .add("username", info.username)
                        .add(info.codeFieldName, code.trim())
                        .add("execution", info.execution)
                        .add("_eventId", info.eventId)
                        .add("loginType", info.loginType)
                        .add("type", info.type)
                        .add("submit", info.submit)
                    info.lt?.let { formBuilder.add("lt", it) }
                    for ((k, v) in info.hiddenExtras) {
                        formBuilder.add(k, v)
                    }

                    val req = Request.Builder()
                        .url(targetUrl)
                        .header("User-Agent", Constants.USER_AGENT)
                        .header("Referer", referer)
                        .header("Origin", originOf(targetUrl))
                        .header("Accept", HTML_ACCEPT)
                        .header("Accept-Language", ACCEPT_LANGUAGE)
                        .post(formBuilder.build())
                        .build()

                    when (val step = executeWithSafeRedirects(req, foregroundCookieJar)) {
                        is RedirectStep.TicketCaptured -> {
                            preparedContext = null
                            SmsSubmitResult.Success(step.ticket, step.cookies)
                        }
                        RedirectStep.HitWebVpn -> {
                            preparedContext = null
                            SmsSubmitResult.Error("检测到校外 WebVPN 网关，请改用校园网页登录", null)
                        }
                        is RedirectStep.UnsafeRedirect -> {
                            SmsSubmitResult.Error(step.reason, null)
                        }
                        RedirectStep.TooManyRedirects -> {
                            SmsSubmitResult.Error("认证重定向过多，请改用校园网页登录", null)
                        }
                        is RedirectStep.HtmlResponse -> {
                            val updated = CasHtmlParser.parseSecondAuthForm(
                                html = step.body,
                                fallbackUsername = info.username,
                                serviceUrl = info.serviceUrl,
                            )
                            val errMsg = CasHtmlParser.extractErrorMessage(step.body)
                                ?: if (step.code >= 500) {
                                    "校园认证服务暂时不可用 (HTTP ${step.code})"
                                } else {
                                    "短信验证码错误或已失效，请重新输入"
                                }
                            // 确保主登录上下文保持置空，返回主表单后必重拉全新 execution
                            preparedContext = null
                            SmsSubmitResult.Error(message = errMsg, updatedInfo = updated)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IOException) {
                    SmsSubmitResult.Error("网络连接失败，请检查网络后重试", info)
                } catch (e: Exception) {
                    SmsSubmitResult.Error(e.message ?: "短信验证失败", info)
                }
            }
        }

    /**
     * 使用持久化 `CASTGC` 静默换取一次性 `ST-ticket`（Level 0-B）。
     *
     * **严格隔离**：每次调用内部新建局部一次性 [InMemoryCasCookieJar]，绝不触碰前台 Jar 与 [preparedContext]。
     */
    suspend fun exchangeTicketByTgc(cookies: CasCookieBundle): TgcExchangeResult =
        withContext(Dispatchers.IO) {
            if (cookies.tgc.isNullOrBlank()) {
                return@withContext TgcExchangeResult.NeedManualLogin("缺少 CASTGC 票据")
            }
            val isolatedJar = InMemoryCasCookieJar(clock)
            val loginUrl = endpoints.loginUrl.toHttpUrl()
            isolatedJar.seedCasCookies(
                casHost = endpoints.casHost,
                bundle = cookies,
                secure = !endpoints.allowHttpForTest,
            )

            try {
                val request = Request.Builder()
                    .url(loginUrl)
                    .header("User-Agent", Constants.USER_AGENT)
                    .header("Accept", HTML_ACCEPT)
                    .get()
                    .build()

                when (val step = executeWithSafeRedirects(request, isolatedJar)) {
                    is RedirectStep.TicketCaptured -> {
                        TgcExchangeResult.Success(step.ticket, step.cookies)
                    }
                    RedirectStep.HitWebVpn -> {
                        TgcExchangeResult.NeedManualLogin("检测到校外 WebVPN 网关，需要手动登录")
                    }
                    is RedirectStep.UnsafeRedirect -> {
                        TgcExchangeResult.NeedManualLogin(step.reason)
                    }
                    RedirectStep.TooManyRedirects -> {
                        TgcExchangeResult.NeedManualLogin("静默续签重定向过多，需要手动登录")
                    }
                    is RedirectStep.HtmlResponse -> {
                        when {
                            step.code >= 500 -> TgcExchangeResult.NetworkError("校园认证服务异常 (HTTP ${step.code})")
                            step.finalUrl.encodedPath.contains("/cas/login", ignoreCase = true) ||
                                CasHtmlParser.parseLoginForm(step.body, originOf(step.finalUrl), endpoints.defaultLoginJsUrl) != null -> {
                                // 若是要求二次认证则需手动登录，否则停留在登录页代表 TGC 已失效
                                if (CasHtmlParser.parseSecondAuthForm(step.body, "", endpoints.serviceUrl) != null) {
                                    TgcExchangeResult.NeedManualLogin("需要短信二次认证")
                                } else {
                                    TgcExchangeResult.TgcExpired
                                }
                            }
                            else -> TgcExchangeResult.TgcExpired
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                TgcExchangeResult.NetworkError(e.message ?: "网络连接超时")
            } catch (e: Exception) {
                TgcExchangeResult.NetworkError(e.message ?: "静默续签异常")
            }
        }

    /** 后台通知 CAS 服务端注销（使用独立一次性 CookieJar，失败由调用方静默忽略）。 */
    suspend fun sendLogoutRequest(cookies: CasCookieBundle) = withContext(Dispatchers.IO) {
        if (!cookies.hasAny()) return@withContext
        val isolatedJar = InMemoryCasCookieJar(clock)
        isolatedJar.seedCasCookies(
            casHost = endpoints.casHost,
            bundle = cookies,
            secure = !endpoints.allowHttpForTest,
        )
        val url = endpoints.logoutUrl.toHttpUrlOrNull() ?: return@withContext
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", Constants.USER_AGENT)
            .get()
        isolatedJar.buildCookieHeader(url)?.let { reqBuilder.header("Cookie", it) }
        runCatching {
            client.newCall(reqBuilder.build()).execute().close()
        }
    }

    private fun fetchFreshLoginContextLocked(): CasPrefetchResult {
        return try {
            val req = Request.Builder()
                .url(endpoints.loginUrl.toHttpUrl())
                .header("User-Agent", Constants.USER_AGENT)
                .header("Accept", HTML_ACCEPT)
                .get()
                .build()
            when (val step = executeWithSafeRedirects(req, foregroundCookieJar)) {
                RedirectStep.HitWebVpn -> {
                    preparedContext = null
                    CasPrefetchResult(ready = false, hitWebVpn = true, message = "命中 WebVPN 网关")
                }
                is RedirectStep.HtmlResponse -> {
                    if (step.code >= 500) {
                        preparedContext = null
                        return CasPrefetchResult(ready = false, message = "校园认证服务暂时不可用 (HTTP ${step.code})")
                    }
                    val form = CasHtmlParser.parseLoginForm(
                        html = step.body,
                        baseOrigin = originOf(step.finalUrl),
                        fallbackLoginJsUrl = endpoints.defaultLoginJsUrl,
                    )
                    if (form == null) {
                        preparedContext = null
                        return CasPrefetchResult(ready = false, message = "未能解析校园认证表单")
                    }
                    preparedContext = PreparedCasContext(
                        form = form,
                        postUrl = step.finalUrl,
                        rawHtml = step.body,
                        fetchedAtMillis = clock(),
                    )
                    val captchaBytes = if (form.captchaRequired) fetchCaptchaInternal(foregroundCookieJar) else null
                    CasPrefetchResult(
                        ready = true,
                        captchaRequired = form.captchaRequired,
                        captchaBytes = captchaBytes,
                    )
                }
                is RedirectStep.TicketCaptured -> {
                    // 正常情况下前台 Jar 无旧 TGC；若意外收到 ST-，清空 Jar 防串号
                    preparedContext = null
                    foregroundCookieJar.clear()
                    CasPrefetchResult(ready = false, message = "登录上下文已重置，请重新提交")
                }
                is RedirectStep.UnsafeRedirect -> {
                    preparedContext = null
                    CasPrefetchResult(ready = false, message = step.reason)
                }
                RedirectStep.TooManyRedirects -> {
                    preparedContext = null
                    CasPrefetchResult(ready = false, message = "重定向次数过多")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            preparedContext = null
            CasPrefetchResult(ready = false, message = "网络连接失败: ${e.message.orEmpty()}")
        } catch (e: Exception) {
            preparedContext = null
            CasPrefetchResult(ready = false, message = e.message)
        }
    }

    private fun handleLoginHtmlResponse(step: RedirectStep.HtmlResponse, studentId: String): CasLoginResult {
        val html = step.body
        val errorMsg = CasHtmlParser.extractErrorMessage(html)
        val isCredentialErr = CasHtmlParser.isCredentialErrorMessage(errorMsg)

        // 1. 优先识别短信二次认证页（若同时含密码输入与错误提示，按主表单失败处理防误判），并置空主登录上下文
        val secondAuth = if (!errorMsg.isNullOrBlank() && CasHtmlParser.hasPasswordLoginForm(html)) {
            null
        } else {
            CasHtmlParser.parseSecondAuthForm(
                html = html,
                fallbackUsername = studentId,
                serviceUrl = endpoints.serviceUrl,
            )
        }
        if (secondAuth != null) {
            preparedContext = null
            return CasLoginResult.NeedSmsAuth(secondAuth)
        }

        // 2. 强制刷新 Spring Web Flow execution；若缺失有效 execution 则置空
        val refreshedForm = CasHtmlParser.parseLoginForm(
            html = html,
            baseOrigin = originOf(step.finalUrl),
            fallbackLoginJsUrl = endpoints.defaultLoginJsUrl,
        )
        preparedContext = refreshedForm?.let {
            PreparedCasContext(
                form = it,
                postUrl = step.finalUrl,
                rawHtml = html,
                fetchedAtMillis = clock(),
            )
        }

        val needCaptcha = refreshedForm?.captchaRequired ?: CasHtmlParser.needsCaptcha(html)
        val captchaBytes = if (needCaptcha) fetchCaptchaInternal(foregroundCookieJar) else null

        // 3. 若明确属于账密错误（即使服务端同时要求图形验证码），必返回 Failure(isCredentialError=true) 防绕过防锁号闸门
        if (isCredentialErr) {
            return CasLoginResult.Failure(
                message = errorMsg ?: "学号或密码错误",
                isCredentialError = true,
                isNetworkError = false,
                captchaRequired = needCaptcha,
                captchaBytes = captchaBytes,
            )
        }

        if (needCaptcha) {
            return CasLoginResult.NeedCaptcha(
                message = errorMsg ?: "请输入图形验证码后继续",
                captchaBytes = captchaBytes,
            )
        }

        if (refreshedForm == null) {
            return CasLoginResult.NeedWebFallback(errorMsg ?: "校园认证页面结构异常，请使用校园网页登录")
        }

        return CasLoginResult.Failure(
            message = errorMsg ?: "登录未通过，请核对信息后重试",
            isCredentialError = false,
            isNetworkError = false,
        )
    }

    private suspend fun encryptPasswordWithCachedOrRemoteKey(
        password: String,
        ctx: PreparedCasContext,
    ): String? {
        val now = clock()
        val cached = sessionStore.getCachedRsaPublicKey()
        if (cached != null && (now - cached.updatedAtMillis) in 0 until CasRsaCipher.PUBLIC_KEY_TTL_MS) {
            val encrypted = runCatching {
                CasRsaCipher.encryptPassword(password, cached.exponentHex, cached.modulusHex)
            }.getOrNull()
            if (encrypted != null) return encrypted
        }

        // 依次尝试全部 login*.js 候选（如排除排在前面的 wlQrcodeLogin.js），最后兜底扫描内联 <script>
        val candidates = ctx.form.loginJsUrls.ifEmpty { listOf(ctx.form.loginJsUrl) }
        var fetched: Pair<String, String>? = null
        for (jsUrl in candidates) {
            fetched = fetchRsaKeyPair(jsUrl)
            if (fetched != null) break
        }
        if (fetched == null) {
            fetched = CasRsaCipher.extractKeyPair(ctx.rawHtml)
        }
        val (exp, mod) = fetched ?: return null
        val encrypted = runCatching {
            CasRsaCipher.encryptPassword(password, exp, mod)
        }.getOrNull() ?: return null

        sessionStore.saveRsaPublicKey(exp, mod, now)
        return encrypted
    }

    private fun fetchRsaKeyPair(loginJsUrl: String): Pair<String, String>? {
        val url = loginJsUrl.toHttpUrlOrNull() ?: return null
        if (!isAllowedUrl(url)) return null
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", Constants.USER_AGENT)
                .get()
            foregroundCookieJar.buildCookieHeader(url)?.let { reqBuilder.header("Cookie", it) }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val js = resp.body?.string().orEmpty()
                CasRsaCipher.extractKeyPair(js)
            }
        }.getOrNull()
    }

    private fun fetchCaptchaInternal(jar: InMemoryCasCookieJar): ByteArray? {
        val separator = if (endpoints.captchaUrl.contains('?')) '&' else '?'
        var currentUrl = "${endpoints.captchaUrl}${separator}tt=${clock()}".toHttpUrlOrNull() ?: return null
        val referer = preparedContext?.postUrl?.toString() ?: endpoints.loginUrl
        return runCatching {
            var hops = 0
            while (hops <= 2) {
                val reqBuilder = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", Constants.USER_AGENT)
                    .header("Accept", IMAGE_ACCEPT)
                    .header("Accept-Language", ACCEPT_LANGUAGE)
                    .header("Referer", referer)
                    .get()
                jar.buildCookieHeader(currentUrl)?.let { reqBuilder.header("Cookie", it) }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    jar.saveFromResponse(currentUrl, Cookie.parseAll(currentUrl, resp.headers))
                    val loc = resp.header("Location")
                    if (resp.code in REDIRECT_CODES && !loc.isNullOrBlank()) {
                        val next = currentUrl.resolve(loc)?.takeIf(::isAllowedUrl) ?: return@runCatching null
                        currentUrl = next
                        hops++
                    } else {
                        if (!resp.isSuccessful) return@runCatching null
                        val ct = resp.header("Content-Type")?.lowercase().orEmpty()
                        if (ct.startsWith("text/") || ct.contains("json")) return@runCatching null
                        return@runCatching resp.body?.bytes()?.takeIf { it.isNotEmpty() }
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun executeWithSafeRedirects(
        initialRequest: Request,
        jar: InMemoryCasCookieJar,
    ): RedirectStep {
        var current = initialRequest
        var hops = 0
        while (true) {
            val reqWithCookies = current.newBuilder().apply {
                jar.buildCookieHeader(current.url)?.let { header("Cookie", it) }
                if (current.header("User-Agent") == null) {
                    header("User-Agent", Constants.USER_AGENT)
                }
            }.build()

            client.newCall(reqWithCookies).execute().use { response ->
                jar.saveFromResponse(
                    response.request.url,
                    Cookie.parseAll(response.request.url, response.headers),
                )
                val code = response.code
                val location = response.header("Location")
                if (code in REDIRECT_CODES && !location.isNullOrBlank()) {
                    val resolved = response.request.url.resolve(location)
                        ?: return RedirectStep.UnsafeRedirect("认证返回了无法解析的重定向地址")
                    if (!isAllowedScheme(resolved)) {
                        return RedirectStep.UnsafeRedirect("已拦截非 HTTPS 认证重定向")
                    }
                    if (resolved.host.equals(endpoints.webVpnHost, ignoreCase = true)) {
                        return RedirectStep.HitWebVpn
                    }
                    // 一旦捕获 ?ticket=ST- 立即截断，绝不跟随消耗一次性 ST
                    val ticket = extractServiceTicket(resolved)
                    if (ticket != null) {
                        return RedirectStep.TicketCaptured(
                            ticket = ticket,
                            cookies = jar.extractCasCookies(endpoints.casHost),
                        )
                    }
                    if (!isAllowedHost(resolved.host)) {
                        return RedirectStep.UnsafeRedirect("已拦截白名单外的认证跳转 (${resolved.host})")
                    }
                    if (hops >= MAX_REDIRECT_HOPS) {
                        return RedirectStep.TooManyRedirects
                    }
                    hops++
                    current = if (code == 307 || code == 308) {
                        current.newBuilder()
                            .url(resolved)
                            .removeHeader("Cookie")
                            .build()
                    } else {
                        Request.Builder()
                            .url(resolved)
                            .header("User-Agent", Constants.USER_AGENT)
                            .header("Accept", HTML_ACCEPT)
                            .get()
                            .build()
                    }
                } else {
                    val bodyText = response.body?.string().orEmpty()
                    return RedirectStep.HtmlResponse(
                        code = code,
                        finalUrl = response.request.url,
                        body = bodyText,
                    )
                }
            }
        }
    }

    private fun extractServiceTicket(url: HttpUrl): String? {
        val qp = url.queryParameter("ticket")?.trim()
        if (!qp.isNullOrBlank() && qp.startsWith("ST-")) return qp
        return null
    }

    private fun isAllowedScheme(url: HttpUrl): Boolean =
        url.scheme.equals("https", ignoreCase = true) ||
            (endpoints.allowHttpForTest && url.scheme.equals("http", ignoreCase = true))

    private fun isAllowedHost(host: String): Boolean =
        endpoints.allowedHosts.any { it.equals(host, ignoreCase = true) }

    private fun isAllowedUrl(url: HttpUrl): Boolean =
        isAllowedScheme(url) && isAllowedHost(url.host)

    private fun originOf(url: HttpUrl): String {
        val defaultPort = (url.scheme == "https" && url.port == 443) || (url.scheme == "http" && url.port == 80)
        return if (defaultPort) "${url.scheme}://${url.host}" else "${url.scheme}://${url.host}:${url.port}"
    }

    private fun buildEncodedLoginReferer(serviceUrl: String): String {
        val base = endpoints.loginUrl.substringBefore('?')
        val targetService = serviceUrl.trim().ifEmpty { endpoints.serviceUrl }
        return if (targetService.isNotEmpty()) {
            "$base?service=${URLEncoder.encode(targetService, "UTF-8")}"
        } else {
            endpoints.loginUrl
        }
    }

    private fun extractJsonMessage(raw: String): String? {
        val match = JSON_MSG_REGEX.find(raw) ?: return null
        return decodeJsonEscapes(match.groupValues[1]).trim().takeIf { it.isNotEmpty() }
    }

    private fun decodeJsonEscapes(input: String): String {
        if (!input.contains('\\')) return input
        return UNICODE_ESCAPE_REGEX.replace(input) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
            .replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\n", " ")
            .replace("\\r", "")
            .replace("\\\\", "\\")
    }

    companion object {
        const val CONTEXT_TTL_MS: Long = 180_000L
        const val MAX_REDIRECT_HOPS: Int = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val HTML_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        private const val AJAX_JSON_ACCEPT = "application/json, text/javascript, */*; q=0.01"
        private const val IMAGE_ACCEPT = "image/avif,image/webp,image/png,image/svg+xml,image/*;q=0.8,*/*;q=0.5"
        private const val ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9,en;q=0.5"
        private val SMS_SUCCESS_REGEX = Regex(""""success"\s*:\s*true""", RegexOption.IGNORE_CASE)
        private val JSON_MSG_REGEX = Regex(""""(?:msg|message|info|errMsg|error)"\s*:\s*"((?:\\.|[^"\\])*)"""")
        private val UNICODE_ESCAPE_REGEX = Regex("""\\u([0-9a-fA-F]{4})""")
    }
}
