package com.hgu.watervalve.data.remote.cas

import com.hgu.watervalve.util.Constants

/** CAS 主登录表单解析结果。 */
data class CasLoginForm(
    val execution: String,
    val lt: String? = null,
    val eventId: String = "submit",
    val loginType: String = "1",
    val submit: String = "登录",
    val loginJsUrl: String = Constants.CAS_LOGIN_JS_URL,
    val loginJsUrls: List<String> = listOf(loginJsUrl),
    val captchaRequired: Boolean = false,
    val formAction: String? = null,
    val hiddenExtras: Map<String, String> = emptyMap(),
)

/** CAS 短信二次认证表单解析结果。 */
data class SecondAuthInfo(
    val execution: String,
    val username: String,
    val phone: String,
    val type: String = "1",
    val serviceUrl: String = Constants.CAS_SERVICE_URL,
    val lt: String? = null,
    val eventId: String = "doubleSubmit",
    val loginType: String = "2",
    val submit: String = Constants.CAS_SMS_SUBMIT_VALUE,
    val codeFieldName: String = "smsCode",
    val formAction: String? = null,
    val hiddenExtras: Map<String, String> = emptyMap(),
)

/**
 * 零依赖、属性顺序无关的 CAS HTML 正则解析器。
 *
 * 所有入口均先剥离 `<!-- ... -->` HTML 注释，避免被服务端注释掉的旧表单字段干扰。
 */
object CasHtmlParser {

    private val COMMENT_REGEX = Regex("<!--[\\s\\S]*?-->")
    private val INPUT_TAG_REGEX = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val IMG_TAG_REGEX = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val FORM_TAG_REGEX = Regex("<form\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val FORM_BLOCK_REGEX = Regex("<form\\b[^>]*>[\\s\\S]*?</form>", RegexOption.IGNORE_CASE)
    private val ATTR_REGEX = Regex(
        """([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>"']+))""",
    )
    private val LOGIN_JS_SRC_REGEX = Regex(
        """<script\b[^>]*\bsrc\s*=\s*["']([^"']*login[^"']*\.js[^"']*)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val INLINE_TAG_REGEX = Regex("<[^>]+>")
    private val SCRIPT_OR_STYLE_REGEX = Regex("<(script|style)\\b[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("\\s+")

    private val ERROR_ELEMENT_PATTERNS = listOf(
        Regex("""<([a-zA-Z0-9]+)\b[^>]*\bid\s*=\s*["']msg1["'][^>]*>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE),
        Regex("""<([a-zA-Z0-9]+)\b[^>]*\bid\s*=\s*["']msg2["'][^>]*>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE),
        Regex("""<([a-zA-Z0-9]+)\b[^>]*\bid\s*=\s*["']msg4["'][^>]*>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE),
        Regex("""<([a-zA-Z0-9]+)\b[^>]*\bname\s*=\s*["']error_fm1["'][^>]*>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE),
        Regex("""<([a-zA-Z0-9]+)\b[^>]*\bname\s*=\s*["']error_fm2["'][^>]*>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE),
        Regex("""<([a-zA-Z0-9]+)\b[^>]*\bname\s*=\s*["']error_fm4["'][^>]*>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE),
        Regex("""<([a-zA-Z0-9]+)\b[^>]*\bclass\s*=\s*["'][^"']*form-error[^"']*["'][^>]*>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE),
    )

    private val PHONE_MASK_REGEX = Regex("""1\d{2}\*{2,6}\d{2,4}""")

    private val SMS_CODE_FIELD_CANDIDATES = listOf(
        "smscode",
        "dynamiccode",
        "phonecode",
        "verifycode",
        "checkcode",
        "authcode",
        "code",
    )

    private val PLAIN_TEXT_ERROR_KEYWORDS = listOf(
        "账号或密码错误",
        "用户名或密码错误",
        "短信验证码错误",
        "验证码信息无效",
        "验证码错误",
        "验证码已过期",
        "账户已锁定",
        "账号已被锁定",
        "账号将被锁定",
        "账号已锁定",
        "登录已过期",
    )

    fun stripComments(html: String): String = html.replace(COMMENT_REGEX, "")

    fun unescapeHtml(raw: String): String {
        if (!raw.contains('&')) return raw
        return raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
    }

    internal fun parseTagAttributes(tag: String): Map<String, String> {
        val attrs = LinkedHashMap<String, String>()
        for (match in ATTR_REGEX.findAll(tag)) {
            val key = match.groupValues[1].lowercase()
            val value = match.groups[2]?.value
                ?: match.groups[3]?.value
                ?: match.groups[4]?.value
                ?: ""
            attrs[key] = unescapeHtml(value)
        }
        return attrs
    }

    /**
     * 解析 CAS 账密主登录表单；若缺失非空 `execution` 则返回 `null`。
     *
     * 多 `<form>` 页面（如学校 CAS 依次含 `fm2` 短信 `loginType=2`、`fm1` 账密 `loginType=1`、`fm3` 人脸）
     * 优先锁定 `fm1` / `loginType=1` / 含 `password` 的表单，并收集全部 `login*.js` 候选按精确文件名优先排序。
     */
    fun parseLoginForm(
        html: String,
        baseOrigin: String = "https://${Constants.CAS_HOST}",
        fallbackLoginJsUrl: String = Constants.CAS_LOGIN_JS_URL,
    ): CasLoginForm? {
        val clean = stripComments(html)
        val formBlocks = FORM_BLOCK_REGEX.findAll(clean).map { it.value }.toList()
        val selectedFormHtml = selectPasswordLoginForm(formBlocks) ?: clean
        val inputs = INPUT_TAG_REGEX.findAll(selectedFormHtml).map { parseTagAttributes(it.value) }.toList()

        fun firstInputValue(name: String): String? =
            inputs.firstOrNull { it["name"]?.equals(name, ignoreCase = true) == true }
                ?.get("value")
                ?.takeIf { it.isNotBlank() }

        val execution = firstInputValue("execution") ?: return null
        val lt = firstInputValue("lt")
        val eventId = firstInputValue("_eventId") ?: "submit"
        val loginType = firstInputValue("loginType") ?: "1"
        val submit = firstInputValue("submit") ?: "登录"

        // 保留账密表单内其余 hidden 字段（如 encrypted=true），排除已知字段与 password 占位
        val knownKeys = setOf("execution", "lt", "_eventid", "logintype", "submit", "username", "password", "authcode")
        val hiddenExtras = LinkedHashMap<String, String>()
        for (attrs in inputs) {
            if (attrs["type"]?.equals("hidden", ignoreCase = true) != true) continue
            val name = attrs["name"]?.trim().orEmpty()
            val value = attrs["value"].orEmpty()
            if (name.isNotEmpty() && name.lowercase() !in knownKeys && value.isNotEmpty()) {
                hiddenExtras[name] = value
            }
        }

        val formAction = FORM_TAG_REGEX.find(selectedFormHtml)
            ?.let { parseTagAttributes(it.value)["action"] }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val loginJsUrls = collectLoginJsCandidates(clean, baseOrigin, fallbackLoginJsUrl)
        val captchaRequired = needsCaptchaClean(selectedFormHtml, inputs)

        return CasLoginForm(
            execution = execution,
            lt = lt,
            eventId = eventId,
            loginType = loginType,
            submit = submit,
            loginJsUrl = loginJsUrls.first(),
            loginJsUrls = loginJsUrls,
            captchaRequired = captchaRequired,
            formAction = formAction,
            hiddenExtras = hiddenExtras,
        )
    }

    private fun selectPasswordLoginForm(formBlocks: List<String>): String? {
        if (formBlocks.isEmpty()) return null
        if (formBlocks.size == 1) return formBlocks[0]

        // 1. 优先匹配 id="fm1"
        formBlocks.firstOrNull { block ->
            val openTag = FORM_TAG_REGEX.find(block)?.value ?: return@firstOrNull false
            parseTagAttributes(openTag)["id"]?.equals("fm1", ignoreCase = true) == true
        }?.let { return it }

        // 2. 匹配含 loginType=1 的表单
        formBlocks.firstOrNull { block ->
            INPUT_TAG_REGEX.findAll(block).any { m ->
                val attrs = parseTagAttributes(m.value)
                attrs["name"]?.equals("loginType", ignoreCase = true) == true && attrs["value"]?.trim() == "1"
            }
        }?.let { return it }

        // 3. 匹配含 password / passwordShow 的表单
        formBlocks.firstOrNull { block ->
            INPUT_TAG_REGEX.findAll(block).any { m ->
                val attrs = parseTagAttributes(m.value)
                attrs["name"]?.equals("password", ignoreCase = true) == true ||
                    attrs["id"]?.equals("passwordShow", ignoreCase = true) == true
            }
        }?.let { return it }

        return formBlocks[0]
    }

    private fun collectLoginJsCandidates(
        cleanHtml: String,
        baseOrigin: String,
        fallbackLoginJsUrl: String,
    ): List<String> {
        val rawUrls = LOGIN_JS_SRC_REGEX.findAll(cleanHtml)
            .mapNotNull { m ->
                m.groupValues.getOrNull(1)
                    ?.let(::unescapeHtml)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { src -> resolveScriptUrl(src, baseOrigin) }
            }
            .distinct()
            .toList()

        val sorted = rawUrls.sortedBy { url ->
            val pathNoQuery = url.substringBefore('?').substringBefore('#').lowercase()
            val fileName = pathNoQuery.substringAfterLast('/')
            when {
                fileName == "login.js" || fileName.startsWith("login.") -> 0
                pathNoQuery.contains("/cas/") && fileName.startsWith("login") -> 1
                pathNoQuery.contains("/cas/") -> 2
                else -> 3
            }
        }

        val result = ArrayList<String>(sorted.size + 1)
        for (u in sorted) {
            if (u !in result) result.add(u)
        }
        if (fallbackLoginJsUrl.isNotBlank() && fallbackLoginJsUrl !in result) {
            result.add(fallbackLoginJsUrl)
        }
        return result
    }

    /** 判断页面是否要求输入图形验证码。 */
    fun needsCaptcha(html: String): Boolean {
        val clean = stripComments(html)
        val inputs = INPUT_TAG_REGEX.findAll(clean).map { parseTagAttributes(it.value) }.toList()
        return needsCaptchaClean(clean, inputs)
    }

    private fun needsCaptchaClean(clean: String, inputs: List<Map<String, String>>): Boolean {
        val hasAuthcodeInput = inputs.any { attrs ->
            val type = attrs["type"]?.lowercase().orEmpty()
            if (type == "hidden") return@any false
            val name = attrs["name"]?.lowercase().orEmpty()
            val id = attrs["id"]?.lowercase().orEmpty()
            name == "authcode" || id == "authcode"
        }
        if (hasAuthcodeInput) return true

        val hasCaptchaImg = IMG_TAG_REGEX.findAll(clean).any { match ->
            val attrs = parseTagAttributes(match.value)
            val src = attrs["src"]?.lowercase().orEmpty()
            val id = attrs["id"]?.lowercase().orEmpty()
            val cls = attrs["class"]?.lowercase().orEmpty()
            src.contains("captcha.jpg") ||
                src.contains("validatecode_image") ||
                id.contains("validatecode_image") ||
                cls.contains("validatecode_image")
        }
        if (hasCaptchaImg) return true

        val visibleHtml = clean.replace(SCRIPT_OR_STYLE_REGEX, " ")
        return visibleHtml.contains("validatecode_image", ignoreCase = true) ||
            visibleHtml.contains("captcha.jpg", ignoreCase = true)
    }

    /** 按优先级提取 CAS 登录页错误文案并剥离内联标签。 */
    fun extractErrorMessage(html: String): String? {
        val clean = stripComments(html)
        for (pattern in ERROR_ELEMENT_PATTERNS) {
            for (match in pattern.findAll(clean)) {
                val rawInner = match.groupValues.getOrNull(2).orEmpty()
                val text = unescapeHtml(rawInner.replace(INLINE_TAG_REGEX, " "))
                    .replace(WHITESPACE_REGEX, " ")
                    .trim()
                if (text.isNotEmpty()) return text
            }
        }
        // 部分页面错误元素以 hidden <input name="error_fm1" value="..."> 形式回传
        for (match in INPUT_TAG_REGEX.findAll(clean)) {
            val attrs = parseTagAttributes(match.value)
            val name = attrs["name"]?.lowercase().orEmpty()
            if (name == "error_fm1" || name == "error_fm2" || name == "error_fm4") {
                val v = attrs["value"]?.trim().orEmpty()
                if (v.isNotEmpty()) return v
            }
        }
        // 剥离 script/style 后按已知 CAS 提示词兜底提取，避免标签改版漏报
        val plainText = unescapeHtml(
            clean.replace(SCRIPT_OR_STYLE_REGEX, " ").replace(INLINE_TAG_REGEX, " "),
        ).replace(WHITESPACE_REGEX, " ").trim()
        if (plainText.isNotEmpty()) {
            val hit = PLAIN_TEXT_ERROR_KEYWORDS.firstOrNull { plainText.contains(it) }
            if (hit != null) {
                val idx = plainText.indexOf(hit)
                val prevStop = plainText.lastIndexOf('。', idx)
                val start = if (prevStop >= 0) prevStop + 1 else (idx - 20).coerceAtLeast(0)
                val nextStop = plainText.indexOf('。', idx)
                val end = if (nextStop >= 0) nextStop + 1 else (idx + 80).coerceAtMost(plainText.length)
                val snippet = plainText.substring(start.coerceAtMost(idx), end).trim()
                if (snippet.isNotEmpty()) return snippet
            }
        }
        return null
    }

    /** 解析 CAS 短信二次认证表单；非二次认证页或缺失 `execution` 返回 `null`。 */
    fun parseSecondAuthForm(
        html: String,
        fallbackUsername: String,
        serviceUrl: String = Constants.CAS_SERVICE_URL,
    ): SecondAuthInfo? {
        val clean = stripComments(html)
        val hasDoubleSubmit = clean.contains("doubleSubmit", ignoreCase = true)
        val isSecondAuth = clean.contains("二次认证") ||
            clean.contains("secentIndentity", ignoreCase = true) ||
            hasDoubleSubmit
        if (!isSecondAuth) return null

        val formBlocks = FORM_BLOCK_REGEX.findAll(clean).map { it.value }.toList()
        val selectedFormHtml = selectSecondAuthForm(formBlocks) ?: clean
        val formInputs = INPUT_TAG_REGEX.findAll(selectedFormHtml).map { parseTagAttributes(it.value) }.toList()
        val allInputs = if (selectedFormHtml === clean) {
            formInputs
        } else {
            INPUT_TAG_REGEX.findAll(clean).map { parseTagAttributes(it.value) }.toList()
        }

        // 先按 name、再按 id（兼容 sudy_hgu 仅设 id="request_username"/"phone"/"type" 的隐藏域）
        fun findIn(pool: List<Map<String, String>>, keys: Array<out String>): String? {
            for (k in keys) {
                val byName = pool.firstOrNull { it["name"]?.equals(k, ignoreCase = true) == true }
                    ?.get("value")
                    ?.trim()
                if (!byName.isNullOrEmpty()) return byName
                val byId = pool.firstOrNull { it["id"]?.equals(k, ignoreCase = true) == true }
                    ?.get("value")
                    ?.trim()
                if (!byId.isNullOrEmpty()) return byId
            }
            return null
        }

        fun inputValue(vararg keys: String): String? =
            findIn(formInputs, keys) ?: if (allInputs !== formInputs) findIn(allInputs, keys) else null

        val execution = inputValue("execution") ?: return null
        val username = inputValue("username", "request_username") ?: fallbackUsername.trim()
        val phone = inputValue("phone", "mobile", "tel")
            ?: PHONE_MASK_REGEX.find(clean)?.value
            ?: ""
        val type = inputValue("type") ?: "1"
        val lt = inputValue("lt")
        val rawEventId = findIn(formInputs, arrayOf("_eventId"))
        // sudy_hgu 二次认证实网固定要求 _eventId=doubleSubmit；忽略主表单默认值 submit
        val eventId = rawEventId
            ?.takeIf { it.isNotBlank() && !it.equals("submit", ignoreCase = true) }
            ?: "doubleSubmit"
        val loginType = findIn(formInputs, arrayOf("loginType")) ?: "2"
        val submit = findIn(formInputs, arrayOf("submit")) ?: Constants.CAS_SMS_SUBMIT_VALUE

        // 按候选优先级挑选短信验证码字段（优先 smsCode，避免被前置图形验证码 authcode 抢占）
        val visibleInputs = formInputs.filter { attrs ->
            val inputType = attrs["type"]?.lowercase().orEmpty()
            inputType != "hidden" && inputType != "submit" && inputType != "button"
        }
        val codeFieldName = SMS_CODE_FIELD_CANDIDATES.firstNotNullOfOrNull { candidate ->
            visibleInputs.firstOrNull { attrs ->
                attrs["name"]?.trim()?.equals(candidate, ignoreCase = true) == true
            }?.get("name")?.trim()
        } ?: "smsCode"

        val knownKeys = setOf(
            "execution", "lt", "_eventid", "logintype", "username", "request_username",
            "phone", "mobile", "tel", "type", "submit", codeFieldName.lowercase(),
        )
        val hiddenExtras = LinkedHashMap<String, String>()
        for (attrs in formInputs) {
            if (attrs["type"]?.equals("hidden", ignoreCase = true) != true) continue
            val name = attrs["name"]?.trim().orEmpty()
            val value = attrs["value"].orEmpty()
            if (name.isNotEmpty() && name.lowercase() !in knownKeys) {
                hiddenExtras[name] = value
            }
        }

        val formAction = FORM_TAG_REGEX.find(selectedFormHtml)
            ?.let { parseTagAttributes(it.value)["action"] }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return SecondAuthInfo(
            execution = execution,
            username = username,
            phone = phone,
            type = type,
            serviceUrl = serviceUrl,
            lt = lt,
            eventId = eventId,
            loginType = loginType,
            submit = submit,
            codeFieldName = codeFieldName,
            formAction = formAction,
            hiddenExtras = hiddenExtras,
        )
    }

    private fun selectSecondAuthForm(formBlocks: List<String>): String? {
        if (formBlocks.isEmpty()) return null
        if (formBlocks.size == 1) return formBlocks[0]
        return formBlocks.firstOrNull { block ->
            block.contains("doubleSubmit", ignoreCase = true) ||
                block.contains("secentIndentity", ignoreCase = true) ||
                block.contains("smsCode", ignoreCase = true)
        } ?: formBlocks.firstOrNull { block ->
            block.contains("request_username", ignoreCase = true)
        } ?: formBlocks[0]
    }

    /** 判断 HTML 是否包含主账密表单（用于防止普通登录失败页误入短信二次认证）。 */
    internal fun hasPasswordLoginForm(html: String): Boolean {
        val clean = stripComments(html)
        return INPUT_TAG_REGEX.findAll(clean).any { m ->
            val attrs = parseTagAttributes(m.value)
            val name = attrs["name"]?.lowercase().orEmpty()
            val id = attrs["id"]?.lowercase().orEmpty()
            val type = attrs["type"]?.lowercase().orEmpty()
            name == "password" || id == "passwordshow" || type == "password"
        }
    }

    /**
     * 判断 CAS 200 页面返回的错误文本是否属于「账号/密码错误」。
     *
     * 纯图形验证码错误、短信验证码错误与超时/系统繁忙返回 `false`，不计入防锁号窗口。
     */
    fun isCredentialErrorMessage(message: String?): Boolean {
        val msg = message?.trim().orEmpty()
        if (msg.isEmpty()) return false
        val lower = msg.lowercase()
        val mentionsPasswordOrUser = msg.contains("密码") ||
            msg.contains("用户名") ||
            msg.contains("账号") ||
            msg.contains("帐号") ||
            msg.contains("学号") ||
            msg.contains("工号") ||
            msg.contains("凭证") ||
            lower.contains("credential") ||
            lower.contains("password")

        val isPureCaptchaError = (msg.contains("验证码") || msg.contains("校验码") || lower.contains("captcha") || lower.contains("authcode")) &&
            !mentionsPasswordOrUser
        if (isPureCaptchaError) return false

        val isTransient = msg.contains("繁忙") || msg.contains("超时") || msg.contains("过期") || msg.contains("重新提交")
        if (isTransient && !mentionsPasswordOrUser) return false

        return mentionsPasswordOrUser && (
            msg.contains("错") ||
                msg.contains("误") ||
                msg.contains("不匹配") ||
                msg.contains("不存在") ||
                msg.contains("无效") ||
                msg.contains("失败") ||
                msg.contains("锁定") ||
                lower.contains("invalid") ||
                lower.contains("incorrect")
            )
    }

    private fun resolveScriptUrl(src: String, baseOrigin: String): String {
        val origin = baseOrigin.trimEnd('/')
        return when {
            src.startsWith("https://", ignoreCase = true) || src.startsWith("http://", ignoreCase = true) -> src
            src.startsWith("//") -> "https:$src"
            src.startsWith("/") -> "$origin$src"
            else -> "$origin/cas/$src"
        }
    }
}
