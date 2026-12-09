package com.hgu.watervalve.data.remote.cas

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.CachedRsaKey
import com.hgu.watervalve.util.Constants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.net.URLDecoder

/** Phase 2 纯 JVM 单测：验证 CasHtmlParser、CasRsaCipher、CasCookieHarvester 与 CasAuthClient（MockWebServer）。 */
class CasProtocolTest {

    private class FakeSessionStore : AuthSessionStore {
        private val _uis = MutableStateFlow<String?>(null)
        private val _uwc = MutableStateFlow<String?>(null)
        private val _cookie = MutableStateFlow<String?>(null)
        private val _tgc = MutableStateFlow<String?>(null)
        private val _casSession = MutableStateFlow<String?>(null)
        private val _casDouble = MutableStateFlow<String?>(null)
        private val _unhealthy = MutableStateFlow(false)
        private val _studentId = MutableStateFlow<String?>(null)
        var rsaKey: CachedRsaKey? = null

        override val uisToken: Flow<String?> = _uis
        override val uwcToken: Flow<String?> = _uwc
        override val sessionCookie: Flow<String?> = _cookie
        override val casTgc: Flow<String?> = _tgc
        override val casSession: Flow<String?> = _casSession
        override val casDoubleLogin: Flow<String?> = _casDouble
        override val casTgcUnhealthy: Flow<Boolean> = _unhealthy
        override val rememberedStudentId: Flow<String?> = _studentId

        override suspend fun saveUisToken(token: String) { _uis.value = token }
        override suspend fun saveUwcToken(token: String) { _uwc.value = token }
        override suspend fun saveSessionCookie(cookie: String) { _cookie.value = cookie }
        override suspend fun saveCasCookies(tgc: String?, session: String?, doubleLogin: String?) {
            if (!tgc.isNullOrBlank()) {
                _tgc.value = tgc
                _unhealthy.value = false
            }
            if (!session.isNullOrBlank()) _casSession.value = session
            if (!doubleLogin.isNullOrBlank()) _casDouble.value = doubleLogin
        }
        override suspend fun setCasTgcUnhealthy(unhealthy: Boolean) { _unhealthy.value = unhealthy }
        override suspend fun saveUserInfo(accNum: String, epId: String, userId: String, perCode: String) {}
        override suspend fun saveRememberedStudentId(studentId: String) { _studentId.value = studentId }
        override suspend fun getCachedRsaPublicKey(): CachedRsaKey? = rsaKey
        override suspend fun saveRsaPublicKey(exponentHex: String, modulusHex: String, updatedAtMillis: Long) {
            rsaKey = CachedRsaKey(exponentHex, modulusHex, updatedAtMillis)
        }
        override suspend fun clearAuthSession(keepStudentId: Boolean) {
            _uis.value = null
            _uwc.value = null
            _cookie.value = null
            _tgc.value = null
            _casSession.value = null
            _casDouble.value = null
            _unhealthy.value = false
            if (!keepStudentId) _studentId.value = null
        }
    }

    // 有效 64-bit 教学/测试 RSA 密钥对（p=0xD5E7B1C3, q=0xE1F3A7D9, e=0x10001），便于精确验证小端分块与解密还原
    private val testP = BigInteger("3588731331") // prime check below via probablePrime
    private val testKeyPair: Triple<String, String, BigInteger> by lazy {
        val p = BigInteger.probablePrime(64, java.util.Random(42L))
        val q = BigInteger.probablePrime(64, java.util.Random(99L))
        val n = p.multiply(q)
        val phi = p.subtract(BigInteger.ONE).multiply(q.subtract(BigInteger.ONE))
        val e = BigInteger.valueOf(65537L)
        val d = e.modInverse(phi)
        Triple(e.toString(16), n.toString(16), d)
    }

    @Test
    fun `rsa cipher uses utf8 little-endian 16-bit chunks with zero-padded hex`() {
        @Suppress("UNUSED_VARIABLE")
        val ignored = testP
        val (eHex, nHex, d) = testKeyPair
        val n = BigInteger(nHex, 16)
        val limbs = (n.bitLength() + 15) / 16
        val expectedHexLen = limbs * 4
        val chunkSize = (limbs - 1) * 2

        val plain = "Hgu@2026!中文密码长文本测试_1234567890"
        val cipherText = CasRsaCipher.encryptPassword(plain, eHex, nHex)
        val blocks = cipherText.split(" ")
        assertTrue(blocks.size >= 2)
        for (b in blocks) {
            assertEquals(expectedHexLen, b.length)
            assertEquals(b.lowercase(), b)
        }

        // 用私钥逆向解块并按 16-bit 小端还原 UTF-8 原文
        val recovered = ArrayList<Byte>()
        for (hexBlock in blocks) {
            val m = BigInteger(hexBlock, 16).modPow(d, n)
            for (pair in 0 until chunkSize / 2) {
                val limb = m.shiftRight(pair * 16).and(BigInteger.valueOf(0xFFFF)).toInt()
                recovered.add((limb and 0xFF).toByte())
                recovered.add(((limb ushr 8) and 0xFF).toByte())
            }
        }
        val trimmed = recovered.dropLastWhile { it == 0.toByte() }.toByteArray()
        assertEquals(plain, String(trimmed, Charsets.UTF_8))

        // 验证 getKeyPair 正则提取
        val js = """var key = RSAUtils.getKeyPair("$eHex", '', "$nHex");"""
        val extracted = CasRsaCipher.extractKeyPair(js)
        assertEquals(eHex to nHex, extracted)
    }

    @Test
    fun `html parser strips comments, handles arbitrary attribute order, and finds dynamic login js`() {
        val html = """
            <html>
            <!-- <input name="execution" value="COMMENTED_OLD" /> -->
            <!-- <input name="authcode" type="text" /> -->
            <head>
              <script type="text/javascript" src="/cas/themes/sudy_hgu/js/login.v2.js?v=9&amp;t=1"></script>
            </head>
            <body>
              <span id="msg1"><b>用户名</b>或密码错误&amp;重试</span>
              <input value='e1s1&#39;ok' type=hidden name="execution" />
              <input value="LT-123" name='lt' type="hidden" />
              <input name="_eventId" value="submit" />
            </body>
            </html>
        """.trimIndent()

        val form = CasHtmlParser.parseLoginForm(html)
        assertNotNull(form)
        assertEquals("e1s1'ok", form!!.execution)
        assertEquals("LT-123", form.lt)
        assertEquals("https://cas.hgu.edu.cn/cas/themes/sudy_hgu/js/login.v2.js?v=9&t=1", form.loginJsUrl)
        assertFalse(form.captchaRequired)

        val err = CasHtmlParser.extractErrorMessage(html)
        assertEquals("用户名 或密码错误&重试", err)
        assertTrue(CasHtmlParser.isCredentialErrorMessage(err))
        assertFalse(CasHtmlParser.isCredentialErrorMessage("图形验证码错误，请重新输入"))
    }

    @Test
    fun `html parser selects fm1 password form over fm2 sms form and prioritizes login_js over wlQrcodeLogin_js`() {
        val realLikeHtml = """
            <html>
            <head>
              <script src="/themes/sudy_hgu/js/wlQrcodeLogin.js"></script>
              <script src="/cas/js/cas.js"></script>
              <script src="/cas/themes/sudy_hgu/js/login.js"></script>
            </head>
            <body>
              <form id="fm2" action="/cas/login?service=https://ykt.hgu.edu.cn/uwc_web_app/" method="post">
                <input name="username" id="request_username" type="text" />
                <input name="smscode" type="text" />
                <input type="hidden" name="execution" value="exec-sms" />
                <input type="hidden" name="_eventId" value="submit" />
                <input type="hidden" name="loginType" value="2" />
                <input type="submit" name="submit" value="登 录" />
              </form>
              <form id="fm1" action="/cas/login?service=https://ykt.hgu.edu.cn/uwc_web_app/" method="post">
                <input id="username" name="username" type="text" />
                <input id="passwordShow" type="password" />
                <input id="password" name="password" type="hidden" />
                <input type="hidden" name="execution" value="exec-pwd" />
                <input type="hidden" id="encrypted" name="encrypted" value="true" />
                <input type="hidden" name="_eventId" value="submit" />
                <input type="hidden" name="loginType" value="1" />
                <input type="submit" name="submit" value="登 录" />
              </form>
            </body>
            </html>
        """.trimIndent()

        val form = CasHtmlParser.parseLoginForm(realLikeHtml)
        assertNotNull(form)
        form!!
        assertEquals("exec-pwd", form.execution)
        assertEquals("1", form.loginType)
        assertEquals("登 录", form.submit)
        assertEquals("true", form.hiddenExtras["encrypted"])
        assertEquals("https://cas.hgu.edu.cn/cas/themes/sudy_hgu/js/login.js", form.loginJsUrl)
        assertTrue(form.loginJsUrls.contains("https://cas.hgu.edu.cn/themes/sudy_hgu/js/wlQrcodeLogin.js"))
    }

    @Test
    fun `cookie harvester prioritizes cas subpath over root`() {
        val bundle = CasCookieHarvester.parseCookieHeaders(
            "CASTGC=TGT-sub; sudy_doubleLogin=DL-1",
            "CASTGC=TGT-root; SESSION=S-root",
        )
        assertEquals("TGT-sub", bundle.tgc)
        assertEquals("S-root", bundle.session)
        assertEquals("DL-1", bundle.doubleLogin)
    }

    @Test
    fun `cas auth client handles relative redirect, stops immediately on ST ticket, and keeps chrome UA`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val (eHex, nHex, _) = testKeyPair
            val base = server.url("/").toString().trimEnd('/')
            val store = FakeSessionStore()
            val okClient = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val client = CasAuthClient(
                client = okClient,
                sessionStore = store,
                endpoints = CasEndpoints(
                    loginUrl = "$base/cas/login?service=$base/uwc_web_app/",
                    serviceUrl = "$base/uwc_web_app/",
                    captchaUrl = "$base/cas/captcha.jpg",
                    smsSendUrl = "$base/cas/smsLogin/sendSms_double",
                    logoutUrl = "$base/cas/logout",
                    defaultLoginJsUrl = "$base/cas/js/login.js",
                    casHost = server.hostName,
                    allowedHosts = setOf(server.hostName),
                    allowHttpForTest = true,
                ),
                clock = { 100_000L },
            )

            // 1) GET /cas/login
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "SESSION=CAS-S0; Path=/")
                    .setBody("""<script src="/cas/js/login.js"></script><input name="execution" value="e1s1"/>"""),
            )
            // 2) GET /cas/js/login.js
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""RSAUtils.getKeyPair("$eHex", "", "$nHex");"""),
            )
            // 3) POST /cas/login -> 302 相对重定向 -> 4) 302 携带 ST-ticket（必须在此截断，绝不请求第 5 次）
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Set-Cookie", "CASTGC=TGT-ABC; Path=/cas/")
                    .addHeader("Location", "/cas/check-hop"),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Set-Cookie", "sudy_doubleLogin=DL-OK; Path=/")
                    .addHeader("Location", "$base/uwc_web_app/?ticket=ST-998877"),
            )

            val result = client.loginWithPassword("20230001", "MyPass123")
            assertTrue(result is CasLoginResult.Success)
            val ok = result as CasLoginResult.Success
            assertEquals("ST-998877", ok.ticket)
            assertEquals("TGT-ABC", ok.casCookies.tgc)
            assertEquals("CAS-S0", ok.casCookies.session)
            assertEquals("DL-OK", ok.casCookies.doubleLogin)
            // 恰好 4 个请求：未跟随 ST-ticket URL 消耗一次性票据
            assertEquals(4, server.requestCount)
            assertEquals(Constants.USER_AGENT, server.takeRequest().getHeader("User-Agent"))
            // RSA 公钥已持久化缓存
            assertNotNull(store.rsaKey)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `cas auth client returns NeedWebFallback when RSA public key missing`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = CasAuthClient(
                client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
                sessionStore = FakeSessionStore(),
                endpoints = CasEndpoints(
                    loginUrl = "$base/cas/login",
                    serviceUrl = "$base/uwc_web_app/",
                    captchaUrl = "$base/cas/captcha.jpg",
                    smsSendUrl = "$base/cas/sms",
                    logoutUrl = "$base/cas/logout",
                    defaultLoginJsUrl = "$base/cas/js/login.js",
                    casHost = server.hostName,
                    allowedHosts = setOf(server.hostName),
                    allowHttpForTest = true,
                ),
                clock = { 100_000L },
            )
            server.enqueue(MockResponse().setBody("""<input name="execution" value="e1s1"/>"""))
            server.enqueue(MockResponse().setResponseCode(404))

            val res = client.loginWithPassword("20230001", "pass")
            assertTrue(res is CasLoginResult.NeedWebFallback)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `cas auth client refreshes execution on HTTP 200 retry, supports refreshCaptcha, and updates sms info`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val (eHex, nHex, _) = testKeyPair
            val base = server.url("/").toString().trimEnd('/')
            val store = FakeSessionStore().apply { rsaKey = CachedRsaKey(eHex, nHex, 100_000L) }
            val client = CasAuthClient(
                client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
                sessionStore = store,
                endpoints = CasEndpoints(
                    loginUrl = "$base/cas/login",
                    serviceUrl = "$base/uwc_web_app/",
                    captchaUrl = "$base/cas/captcha.jpg",
                    smsSendUrl = "$base/cas/sms",
                    logoutUrl = "$base/cas/logout",
                    defaultLoginJsUrl = "$base/cas/js/login.js",
                    casHost = server.hostName,
                    allowedHosts = setOf(server.hostName),
                    allowHttpForTest = true,
                ),
                clock = { 100_000L },
            )

            // 预热拿到 e1s1
            server.enqueue(
                MockResponse()
                    .addHeader("Set-Cookie", "SESSION=S-1; Path=/")
                    .setBody("""<input name="execution" value="e1s1"/>"""),
            )
            assertTrue(client.prefetchLoginContext().ready)

            // 第 1 次 POST 错密且同时要求验证码 -> 必须返回 isCredentialError=true 并刷新 execution=e1s2
            server.enqueue(
                MockResponse().setBody(
                    """
                    <span id="msg1">用户名或密码错误</span>
                    <input name="execution" value="e1s2"/>
                    <input name="authcode" type="text"/>
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(1, 2, 3))))

            val fail = client.loginWithPassword("20230001", "wrong")
            assertTrue(fail is CasLoginResult.Failure)
            fail as CasLoginResult.Failure
            assertTrue(fail.isCredentialError)
            assertTrue(fail.captchaRequired)
            assertArrayEquals(byteArrayOf(1, 2, 3), fail.captchaBytes)

            // 手动刷新验证码复用 foregroundCookieJar
            server.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(9, 8, 7))))
            assertArrayEquals(byteArrayOf(9, 8, 7), client.refreshCaptcha())

            // 第 2 次 POST 必须带上更新后的 execution=e1s2，并进入短信二次认证
            server.enqueue(
                MockResponse().setBody(
                    """
                    <form id="doubleSubmit">
                      <div>二次认证</div>
                      <input type="hidden" name="execution" value="e1s3"/>
                      <input type="hidden" name="request_username" value="20230001"/>
                      <input type="hidden" name="phone" value="138****8888"/>
                      <input type="text" name="authcode"/>
                    </form>
                    """.trimIndent(),
                ),
            )
            val smsStep = client.loginWithPassword("20230001", "right", authcode = "ABCD")
            assertTrue(smsStep is CasLoginResult.NeedSmsAuth)
            val info = (smsStep as CasLoginResult.NeedSmsAuth).secondAuthInfo
            assertEquals("e1s3", info.execution)
            assertEquals("138****8888", info.phone)

            // 校验第 2 次 POST 的 body 含 e1s2
            server.takeRequest() // prefetch
            server.takeRequest() // 1st POST
            server.takeRequest() // auto captcha
            val capReq = server.takeRequest() // manual refreshCaptcha
            assertTrue(capReq.getHeader("Cookie")?.contains("SESSION=S-1") == true)
            val secondPostBody = URLDecoder.decode(server.takeRequest().body.readUtf8(), "UTF-8")
            assertTrue(secondPostBody.contains("execution=e1s2"))
            assertTrue(secondPostBody.contains("authcode=ABCD"))

            // 短信错码 -> 返回 updatedInfo.execution = e1s4
            server.enqueue(
                MockResponse().setBody(
                    """
                    <form id="doubleSubmit">
                      <span id="msg2">短信验证码错误</span>
                      <input type="hidden" name="execution" value="e1s4"/>
                      <input type="hidden" name="username" value="20230001"/>
                      <input type="hidden" name="phone" value="138****8888"/>
                      <input type="text" name="authcode"/>
                    </form>
                    """.trimIndent(),
                ),
            )
            val smsErr = client.submitSmsCode(info, "000000")
            assertTrue(smsErr is SmsSubmitResult.Error)
            smsErr as SmsSubmitResult.Error
            assertEquals("e1s4", smsErr.updatedInfo?.execution)
            assertEquals("短信验证码错误", smsErr.message)

            // 确认 submit 默认值含半角空格 "登 录"，并携带 doubleSubmit / loginType=2 / Origin
            val smsPostReq = server.takeRequest()
            val smsPostBody = URLDecoder.decode(smsPostReq.body.readUtf8(), "UTF-8")
            assertTrue(smsPostBody.contains("submit=登 录"))
            assertTrue(smsPostBody.contains("_eventId=doubleSubmit"))
            assertTrue(smsPostBody.contains("loginType=2"))
            assertEquals(base, smsPostReq.getHeader("Origin"))
            assertNull(CasHtmlParser.parseSecondAuthForm("<div>普通页面</div>", "20230001"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `sendSmsCode uses request_username with strict success flag and parser supports id attributes and validatecode_image class`() = runTest {
        val html = """
            <html>
            <script>var tip = "用户名或密码错误";</script>
            <body>
              <form id="other"><input name="_eventId" value="submit"/><input name="loginType" value="1"/></form>
              <form id="secentIndentity" action="/cas/login?service=https://ykt.hgu.edu.cn/uwc_web_app/">
                <div>二次认证</div>
                <input type="hidden" name="execution" value="e2s1"/>
                <input type="hidden" id="request_username" value="20239999"/>
                <input type="hidden" id="phone" value="139****6666"/>
                <input type="hidden" id="type" value="2"/>
                <input type="hidden" name="_eventId" value="submit"/>
                <input type="text" name="authcode"/>
                <input type="text" name="smsCode"/>
              </form>
            </body>
            </html>
        """.trimIndent()
        // 不得把 <script> 内的提示词误提为页面错误
        assertNull(CasHtmlParser.extractErrorMessage(html))
        val info = CasHtmlParser.parseSecondAuthForm(html, fallbackUsername = "fallback")
        assertNotNull(info)
        info!!
        assertEquals("20239999", info.username)
        assertEquals("139****6666", info.phone)
        assertEquals("2", info.type)
        assertEquals("smsCode", info.codeFieldName)
        assertEquals("2", info.loginType)
        assertEquals("doubleSubmit", info.eventId)

        // 识别 img.validatecode_image（class 属性）
        assertTrue(CasHtmlParser.needsCaptcha("""<img class="validatecode_image" src="/cas/code"/>"""))
        // 纯文本兜底错误提取
        assertEquals("验证码信息无效。", CasHtmlParser.extractErrorMessage("<div>提示。验证码信息无效。请重试</div>"))

        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = CasAuthClient(
                client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build(),
                sessionStore = FakeSessionStore(),
                endpoints = CasEndpoints(
                    loginUrl = "$base/cas/login?service=$base/uwc_web_app/",
                    serviceUrl = "$base/uwc_web_app/",
                    captchaUrl = "$base/cas/captcha.jpg",
                    smsSendUrl = "$base/cas/smsLogin/sendSms_double",
                    logoutUrl = "$base/cas/logout",
                    defaultLoginJsUrl = "$base/cas/js/login.js",
                    casHost = server.hostName,
                    allowedHosts = setOf(server.hostName),
                    allowHttpForTest = true,
                ),
                clock = { 100_000L },
            )

            // 1) 成功：显式 "success":true
            server.enqueue(MockResponse().setBody("""{"success": true, "msg": "\u53d1\u9001\u6210\u529f"}"""))
            val ok = client.sendSmsCode(info.copy(serviceUrl = "$base/uwc_web_app/"))
            assertTrue(ok is SmsSendResult.Success)
            assertEquals("发送成功", (ok as SmsSendResult.Success).message)

            val smsReq = server.takeRequest()
            val decodedBody = URLDecoder.decode(smsReq.body.readUtf8(), "UTF-8")
            assertEquals("request_username=20239999&type=2", decodedBody)
            assertEquals("XMLHttpRequest", smsReq.getHeader("X-Requested-With"))
            assertEquals(base, smsReq.getHeader("Origin"))
            assertTrue(smsReq.getHeader("Accept")?.contains("application/json") == true)
            assertTrue(smsReq.getHeader("Referer")?.contains("service=http%3A%2F%2F") == true)

            // 2) 失败：缺少 success:true 且文案不含黑名单关键字时，绝不误判成功
            server.enqueue(MockResponse().setBody("""{"msg": "\u7528\u6237\u540d\u4e0d\u80fd\u4e3a\u7a7a"}"""))
            val fail = client.sendSmsCode(info)
            assertTrue(fail is SmsSendResult.Error)
            assertEquals("用户名不能为空", (fail as SmsSendResult.Error).message)
            server.takeRequest() // 2nd sendSmsCode

            // 3) 图形验证码若返回 text/html 错误页则拒绝，避免当作图片字节
            server.enqueue(MockResponse().setBody("""<input name="execution" value="e1s1"/>"""))
            server.enqueue(MockResponse().addHeader("Content-Type", "text/html; charset=utf-8").setBody("<html>err</html>"))
            assertNull(client.refreshCaptcha())
            server.takeRequest() // prefetch
            val capReq = server.takeRequest()
            assertTrue(capReq.getHeader("Accept")?.contains("image/") == true)
        } finally {
            server.shutdown()
        }
    }
}
