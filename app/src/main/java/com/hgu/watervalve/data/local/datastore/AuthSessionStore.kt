package com.hgu.watervalve.data.local.datastore

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

/** 冷启动单次快照（避免 4 次串行订阅与已有 `uwcToken` 时的冗余解密）。 */
data class ColdStartSessionSnapshot(
    val uwcToken: String?,
    val uisToken: String?,
    val casTgc: String?,
    val casTgcUnhealthy: Boolean,
)

/** 持久化缓存的 CAS RSA 公钥（非秘密参数，用于冷启动零 RTT 表单加密）。 */
data class CachedRsaKey(
    val exponentHex: String,
    val modulusHex: String,
    val updatedAtMillis: Long,
)

/** 从 CAS 响应或 WebView CookieManager 回收的长期票据三元组。 */
data class CasCookieBundle(
    val tgc: String? = null,
    val session: String? = null,
    val doubleLogin: String? = null,
) {
    fun hasAny(): Boolean =
        !tgc.isNullOrBlank() || !session.isNullOrBlank() || !doubleLogin.isNullOrBlank()
}

/**
 * 认证会话读写抽象（解耦 Hilt 与 Android `Context`，支撑纯 JVM 单测）。
 *
 * 约定：任何实现类的退登清理均**绝不**清空独立 `ui_prefs` 外观与调参偏好。
 */
interface AuthSessionStore {
    val uisToken: Flow<String?>
    val uwcToken: Flow<String?>
    val sessionCookie: Flow<String?>
    val casTgc: Flow<String?>
    val casSession: Flow<String?>
    val casDoubleLogin: Flow<String?>
    val casTgcUnhealthy: Flow<Boolean>
    val rememberedStudentId: Flow<String?>
    val userAccNum: Flow<String?> get() = flowOf(null)
    val userPerCode: Flow<String?> get() = flowOf(null)

    suspend fun resolveStudentId(): String? =
        userPerCode.first()?.trim()?.takeIf { it.isNotEmpty() }
            ?: rememberedStudentId.first()?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun saveUisToken(token: String)
    suspend fun saveUwcToken(token: String)
    suspend fun saveSessionCookie(cookie: String)

    /**
     * 非空合并写入 CAS Cookie：仅当参数非 null 非 blank 时覆写；
     * 写入非空 [tgc] 时同步将 `cas_tgc_unhealthy` 复位为 `false`。
     */
    suspend fun saveCasCookies(
        tgc: String?,
        session: String?,
        doubleLogin: String?,
    )

    suspend fun setCasTgcUnhealthy(unhealthy: Boolean)
    suspend fun saveUserInfo(accNum: String, epId: String, userId: String, perCode: String)
    suspend fun saveRememberedStudentId(studentId: String)

    /**
     * 单事务原子写入完整认证会话（UIS/UWC/SESSION/用户信息/学号/CAS Cookie）。
     * 实现类应在一次存储提交内完成全部字段落盘，防止中途退登残留半截会话。
     */
    suspend fun saveAuthenticatedSession(
        uisToken: String,
        uwcToken: String,
        sessionCookie: String?,
        accNum: String,
        epId: String,
        userId: String,
        perCode: String,
        casCookies: CasCookieBundle?,
    ) {
        saveUisToken(uisToken)
        saveUwcToken(uwcToken)
        if (!sessionCookie.isNullOrBlank()) {
            saveSessionCookie(sessionCookie)
        }
        saveUserInfo(accNum, epId, userId, perCode)
        if (perCode.isNotBlank()) {
            saveRememberedStudentId(perCode)
        }
        if (casCookies != null && casCookies.hasAny()) {
            saveCasCookies(
                tgc = casCookies.tgc,
                session = casCookies.session,
                doubleLogin = casCookies.doubleLogin,
            )
        }
    }

    suspend fun getCachedRsaPublicKey(): CachedRsaKey?
    suspend fun saveRsaPublicKey(exponentHex: String, modulusHex: String, updatedAtMillis: Long)

    /** 单次快照读取冷启动所需的全部会话字段（支持已有 `uwcToken` 时短路）。 */
    suspend fun readColdStartSnapshot(): ColdStartSessionSnapshot = ColdStartSessionSnapshot(
        uwcToken = uwcToken.first()?.takeIf { it.isNotBlank() },
        uisToken = uisToken.first()?.takeIf { it.isNotBlank() },
        casTgc = casTgc.first()?.takeIf { it.isNotBlank() },
        casTgcUnhealthy = casTgcUnhealthy.first(),
    )

    /** 清理认证会话与用户元数据；[keepStudentId] 为 true 时保留 `remembered_student_id`。 */
    suspend fun clearAuthSession(keepStudentId: Boolean)
}
