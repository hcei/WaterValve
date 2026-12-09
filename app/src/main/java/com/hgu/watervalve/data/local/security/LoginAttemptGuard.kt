package com.hgu.watervalve.data.local.security

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ceil
import kotlin.math.max

/** 极简键值存储抽象（生产走 SharedPreferences，纯 JVM 单测可注入内存实现）。 */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getInt(key: String, default: Int = 0): Int
    fun putInt(key: String, value: Int)
    fun getLong(key: String, default: Long = 0L): Long
    fun putLong(key: String, value: Long)
    fun remove(key: String)
    fun clear()
}

@Singleton
class SharedPreferencesKeyValueStore @Inject constructor(
    @ApplicationContext context: Context,
) : KeyValueStore {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)

    override fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)

    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        const val PREFS_NAME: String = "watervalve_login_guard"
    }
}

/** 防锁号闸门判定结果。 */
sealed interface GuardDecision {
    data object Allowed : GuardDecision
    data class SameRejectedPassword(val message: String) : GuardDecision
    data class Cooldown(val remainingSeconds: Int, val message: String) : GuardDecision
    data class WindowLimitExceeded(val remainingSeconds: Int, val message: String) : GuardDecision
}

/**
 * 原生 CAS 防锁号闸门。
 *
 * 设计要点：
 * - 按 `sha256(studentId)` 分桶隔离不同学号的风控计数；
 * - 使用 32B 随机密钥 + `HMAC-SHA256` 存储最近一次被拒密码摘要（密钥经 [SecretCipher] 加密存储）；
 * - 遇 [CorruptedKeystoreException] 时**仅重置自身存储与 HMAC 密钥**，绝不反删 Keystore Alias；
 * - Keystore 硬件不可用时仅生成进程内临时随机密钥，绝不明文落盘；
 * - **仅当服务端明确返回 `isCredentialError = true` 时**调用 [recordCredentialRejection] 计次；
 *   纯图形验证码错误、短信错误与瞬态网络错误均不计入窗口、不触发冷却。
 */
@Singleton
class LoginAttemptGuard internal constructor(
    private val store: KeyValueStore,
    private val secretCipher: SecretCipher,
    private val clock: () -> Long,
) {

    @Inject
    constructor(
        store: KeyValueStore,
        secretCipher: SecretCipher,
    ) : this(store, secretCipher, System::currentTimeMillis)

    private val lock = Any()
    private val random = SecureRandom()

    @Volatile
    private var inMemoryHmacKey: ByteArray? = null

    /** 提交账密前检查防锁号闸门。 */
    fun checkBeforeSubmit(studentId: String, password: String): GuardDecision {
        val normalizedId = studentId.trim()
        if (normalizedId.isEmpty()) return GuardDecision.Allowed
        return synchronized(lock) {
            val now = clock()
            val prefix = bucketPrefix(normalizedId)

            val lastRejected = store.getString(prefix + KEY_LAST_REJECTED)
            if (!lastRejected.isNullOrEmpty()) {
                val candidate = computePasswordHmac(normalizedId, password)
                if (MessageDigest.isEqual(candidate.toByteArray(Charsets.UTF_8), lastRejected.toByteArray(Charsets.UTF_8))) {
                    return@synchronized GuardDecision.SameRejectedPassword(
                        "该密码刚刚被拒绝，请修改密码后再试或改用校园网页登录",
                    )
                }
            }

            val windowRemaining = computeWindowRemainingSeconds(prefix, now)
            if (windowRemaining > 0) {
                return@synchronized GuardDecision.WindowLimitExceeded(
                    remainingSeconds = windowRemaining,
                    message = "30 分钟内密码错误已达 $WINDOW_MAX_FAILURES 次，请 ${formatSeconds(windowRemaining)} 后再试，或使用校园网页登录",
                )
            }

            val cooldownRemaining = computeCooldownRemainingSeconds(prefix, now)
            if (cooldownRemaining > 0) {
                return@synchronized GuardDecision.Cooldown(
                    remainingSeconds = cooldownRemaining,
                    message = "为防账号被锁定，请 ${formatSeconds(cooldownRemaining)} 后重试",
                )
            }

            GuardDecision.Allowed
        }
    }

    /** 仅在服务端明确返回 `isCredentialError = true` 时记录被拒凭据与阶梯冷却。 */
    fun recordCredentialRejection(studentId: String, password: String) {
        val normalizedId = studentId.trim()
        if (normalizedId.isEmpty()) return
        synchronized(lock) {
            val now = clock()
            val prefix = bucketPrefix(normalizedId)
            val digest = computePasswordHmac(normalizedId, password)
            val nextCount = store.getInt(prefix + KEY_REJECTED_COUNT, 0) + 1
            val cooldownMs = cooldownMillisForCount(nextCount)

            val recent = readActiveWindowTimestamps(prefix, now).toMutableList()
            recent.add(now)

            store.putString(prefix + KEY_LAST_REJECTED, digest)
            store.putInt(prefix + KEY_REJECTED_COUNT, nextCount)
            store.putLong(prefix + KEY_COOLDOWN_UNTIL, now + cooldownMs)
            store.putString(prefix + KEY_WINDOW_TIMESTAMPS, recent.joinToString(","))
        }
    }

    /** 任意路径（原生账密 / 短信 / 网页兜底 / TGC）成功获取 ticket 后清空当前学号风控状态。 */
    fun recordLoginSuccess(studentId: String) {
        val normalizedId = studentId.trim()
        if (normalizedId.isEmpty()) return
        synchronized(lock) {
            val prefix = bucketPrefix(normalizedId)
            store.remove(prefix + KEY_LAST_REJECTED)
            store.remove(prefix + KEY_REJECTED_COUNT)
            store.remove(prefix + KEY_COOLDOWN_UNTIL)
            store.remove(prefix + KEY_WINDOW_TIMESTAMPS)
        }
    }

    /** 查询指定学号当前剩余限制秒数（冷却与滑动窗口取较大值），用于 UI 实时倒计时。 */
    fun remainingBlockSeconds(studentId: String): Int {
        val normalizedId = studentId.trim()
        if (normalizedId.isEmpty()) return 0
        return synchronized(lock) {
            val now = clock()
            val prefix = bucketPrefix(normalizedId)
            max(
                computeCooldownRemainingSeconds(prefix, now),
                computeWindowRemainingSeconds(prefix, now),
            )
        }
    }

    /** 判断指定学号+密码是否命中上次被拒摘要（不触发网络请求）。 */
    fun isSameRejectedPassword(studentId: String, password: String): Boolean {
        val normalizedId = studentId.trim()
        if (normalizedId.isEmpty() || password.isEmpty()) return false
        return synchronized(lock) {
            val last = store.getString(bucketPrefix(normalizedId) + KEY_LAST_REJECTED)
                ?: return@synchronized false
            val candidate = computePasswordHmac(normalizedId, password)
            MessageDigest.isEqual(candidate.toByteArray(Charsets.UTF_8), last.toByteArray(Charsets.UTF_8))
        }
    }

    private fun computeCooldownRemainingSeconds(prefix: String, now: Long): Int {
        val until = store.getLong(prefix + KEY_COOLDOWN_UNTIL, 0L)
        val diff = until - now
        if (diff <= 0L) return 0
        return ceil(diff / 1000.0).toInt().coerceAtLeast(1)
    }

    private fun computeWindowRemainingSeconds(prefix: String, now: Long): Int {
        val active = readActiveWindowTimestamps(prefix, now)
        if (active.size < WINDOW_MAX_FAILURES) return 0
        val oldestBlocking = active[active.size - WINDOW_MAX_FAILURES]
        val unlockAt = oldestBlocking + WINDOW_DURATION_MS
        val diff = unlockAt - now
        if (diff <= 0L) return 0
        return ceil(diff / 1000.0).toInt().coerceAtLeast(1)
    }

    private fun readActiveWindowTimestamps(prefix: String, now: Long): List<Long> {
        val raw = store.getString(prefix + KEY_WINDOW_TIMESTAMPS).orEmpty()
        if (raw.isBlank()) return emptyList()
        val parsed = raw.split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { ts -> ts <= now + CLOCK_SKEW_TOLERANCE_MS && now - ts < WINDOW_DURATION_MS }
            .sorted()
        val serialized = parsed.joinToString(",")
        if (serialized != raw) {
            if (serialized.isEmpty()) {
                store.remove(prefix + KEY_WINDOW_TIMESTAMPS)
            } else {
                store.putString(prefix + KEY_WINDOW_TIMESTAMPS, serialized)
            }
        }
        return parsed
    }

    private fun computePasswordHmac(studentId: String, password: String): String {
        val keyBytes = getOrCreateHmacKey()
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(keyBytes, HMAC_ALGORITHM))
        val digest = mac.doFinal("$studentId\u0000$password".toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().withoutPadding().encodeToString(digest)
    }

    private fun getOrCreateHmacKey(): ByteArray {
        inMemoryHmacKey?.let { return it }
        if (!secretCipher.isHardwareAvailable()) {
            return generateRandomKey().also { inMemoryHmacKey = it }
        }
        val encrypted = store.getString(KEY_HMAC_SECRET)
        if (!encrypted.isNullOrBlank()) {
            try {
                val decodedBase64 = secretCipher.decrypt(encrypted)
                val keyBytes = Base64.getDecoder().decode(decodedBase64)
                if (keyBytes.size == HMAC_KEY_BYTES) {
                    inMemoryHmacKey = keyBytes
                    return keyBytes
                }
            } catch (_: CorruptedKeystoreException) {
                // 仅重置自身风控记录与 HMAC 密钥，绝不反删 Keystore Alias
                store.clear()
                inMemoryHmacKey = null
            } catch (_: IllegalArgumentException) {
                store.clear()
                inMemoryHmacKey = null
            }
        }

        val fresh = generateRandomKey()
        val encoded = Base64.getEncoder().withoutPadding().encodeToString(fresh)
        try {
            store.putString(KEY_HMAC_SECRET, secretCipher.encrypt(encoded))
        } catch (_: CorruptedKeystoreException) {
            // 降级为当前进程临时密钥，绝不明文落盘
            store.remove(KEY_HMAC_SECRET)
        }
        inMemoryHmacKey = fresh
        return fresh
    }

    private fun generateRandomKey(): ByteArray =
        ByteArray(HMAC_KEY_BYTES).also { random.nextBytes(it) }

    companion object {
        private const val HMAC_ALGORITHM = "HmacSHA256"
        private const val HMAC_KEY_BYTES = 32
        private const val KEY_HMAC_SECRET = "hmac_secret_v1"
        private const val KEY_LAST_REJECTED = "_last_rej"
        private const val KEY_REJECTED_COUNT = "_rej_cnt"
        private const val KEY_COOLDOWN_UNTIL = "_cooldown"
        private const val KEY_WINDOW_TIMESTAMPS = "_win_ts"

        const val WINDOW_DURATION_MS: Long = 30 * 60 * 1000L
        const val WINDOW_MAX_FAILURES: Int = 5
        private const val CLOCK_SKEW_TOLERANCE_MS: Long = 5_000L

        internal fun cooldownMillisForCount(count: Int): Long = when {
            count <= 1 -> 8_000L
            count == 2 -> 60_000L
            else -> 300_000L
        }

        internal fun bucketPrefix(studentId: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(studentId.trim().toByteArray(Charsets.UTF_8))
            val hex = StringBuilder(digest.size * 2)
            for (b in digest) {
                hex.append(Character.forDigit((b.toInt() ushr 4) and 0xF, 16))
                hex.append(Character.forDigit(b.toInt() and 0xF, 16))
            }
            return "b_${hex}"
        }

        internal fun formatSeconds(seconds: Int): String {
            val safe = seconds.coerceAtLeast(1)
            val m = safe / 60
            val s = safe % 60
            return when {
                m <= 0 -> "${s} 秒"
                s == 0 -> "${m} 分钟"
                else -> "${m} 分 ${s} 秒"
            }
        }
    }
}
