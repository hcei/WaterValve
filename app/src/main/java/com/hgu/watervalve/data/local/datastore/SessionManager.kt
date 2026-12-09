package com.hgu.watervalve.data.local.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hgu.watervalve.data.local.security.CorruptedKeystoreException
import com.hgu.watervalve.data.local.security.SecretCipher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "session",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
private val Context.uiPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ui_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * 单一数据源会话与偏好存储。
 *
 * - 6 个敏感认证键（`uis_token`、`uwc_token`、`session_cookie`、`cas_tgc`、`cas_session`、`cas_double_login`）
 *   经 [SecretCipher] 加密为 `v1:` AES-256-GCM 密文落盘；
 * - 首次读取到存量明文时立即返回有效明文，并在后台单事务原子加密迁移同时删除冗余键 `cas_ticket`；
 * - 遇 [CorruptedKeystoreException] 时仅清理自身加密认证键与内存旁路（绝不反删 Keystore Alias）；
 * - 硬件 Keystore 不可用时走进程内存旁路维持当次开阀，**绝不明文落盘**且拒绝保存 `cas_tgc`；
 * - 独立 `ui_prefs` DataStore 存放外观与液态玻璃调参，**永远不清空**。
 */
@Singleton
class SessionManager internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val uiPrefsStore: DataStore<Preferences>,
    private val secretCipher: SecretCipher,
    private val maintenanceScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AuthSessionStore, DeviceSyncStateStore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        secretCipher: SecretCipher,
    ) : this(
        dataStore = context.sessionDataStore,
        uiPrefsStore = context.uiPrefsDataStore,
        secretCipher = secretCipher,
    )

    private val migrationMutex = Mutex()
    private val cleanupMutex = Mutex()
    private val migrationScheduled = AtomicBoolean(false)
    private val cleanupKeysScheduled = ConcurrentHashMap.newKeySet<String>()
    private val inMemoryFallbackMap = MutableStateFlow<Map<String, String>>(emptyMap())

    companion object Keys {
        // 加密会话凭证键（6 个）
        val UIS_TOKEN = stringPreferencesKey("uis_token")
        val UWC_TOKEN = stringPreferencesKey("uwc_token")
        val SESSION_COOKIE = stringPreferencesKey("session_cookie")
        val CAS_TGC = stringPreferencesKey("cas_tgc")
        val CAS_SESSION = stringPreferencesKey("cas_session")
        val CAS_DOUBLE_LOGIN = stringPreferencesKey("cas_double_login")

        // 历史冗余键（迁移或清理时移除）
        val CAS_TICKET = stringPreferencesKey("cas_ticket")

        // 账号关联非敏感元数据
        val REMEMBERED_STUDENT_ID = stringPreferencesKey("remembered_student_id")
        val CAS_TGC_UNHEALTHY = booleanPreferencesKey("cas_tgc_unhealthy")

        // CAS RSA 公钥持久化缓存（非秘密）
        val CAS_RSA_EXPONENT = stringPreferencesKey("cas_rsa_exponent")
        val CAS_RSA_MODULUS = stringPreferencesKey("cas_rsa_modulus")
        val CAS_RSA_UPDATED_AT = longPreferencesKey("cas_rsa_updated_at")

        // 用户与应用偏好元数据
        val USER_ACC_NUM = stringPreferencesKey("user_acc_num")
        val USER_EP_ID = stringPreferencesKey("user_ep_id")
        val USER_ID = stringPreferencesKey("user_id")
        val USER_PER_CODE = stringPreferencesKey("user_per_code")
        val HAS_SEEN_ONBOARDING = booleanPreferencesKey("has_seen_onboarding")
        val AUTO_CHECK_UPDATE = booleanPreferencesKey("auto_check_update")
        val LAST_UPDATE_CHECK_TIME = longPreferencesKey("last_update_check_time")
        val PENDING_UPDATE_REMINDER = booleanPreferencesKey("pending_update_reminder")
        val IS_BANNED = booleanPreferencesKey("is_banned")
        val BAN_REASON = stringPreferencesKey("ban_reason")
        val DEVICES_DIRTY = booleanPreferencesKey("devices_dirty")
        val FLUID_CLOUD_ENABLED = booleanPreferencesKey("fluid_cloud_enabled")
        val PENDING_RENAME_DEVICE_ID = stringPreferencesKey("pending_rename_device_id")
        val PENDING_RENAME_QR = stringPreferencesKey("pending_rename_qr")

        // 独立 ui_prefs 键（永不清空）
        val SIMPLIFIED_GLASS = booleanPreferencesKey("simplified_glass")
        val DEVELOPER_OPTIONS_ENABLED = booleanPreferencesKey("developer_options_enabled")
        val SCAN_BUTTON_LIQUID_GLASS = booleanPreferencesKey("scan_button_liquid_glass")
        val TAB_BAR_TUNING = stringPreferencesKey("tab_bar_tuning")
        val MENU_TUNING = stringPreferencesKey("menu_tuning")
        val TRANSITION_TUNING = stringPreferencesKey("transition_tuning")
        val MODAL_TUNING = stringPreferencesKey("modal_tuning")

        private val ENCRYPTED_KEYS: List<Preferences.Key<String>> = listOf(
            UIS_TOKEN,
            UWC_TOKEN,
            SESSION_COOKIE,
            CAS_TGC,
            CAS_SESSION,
            CAS_DOUBLE_LOGIN,
        )
    }

    @Volatile
    var cachedDeveloperOptionsEnabled: Boolean = false

    @Volatile
    var cachedScanButtonLiquidGlass: Boolean = false

    @Volatile
    var cachedTabBarTuning: String = ""

    @Volatile
    var cachedMenuTuning: String = ""

    @Volatile
    var cachedTransitionTuning: String = ""

    @Volatile
    var cachedModalTuning: String = ""

    override val uisToken: Flow<String?> = secretFlow(UIS_TOKEN, allowInMemoryFallback = true)
    override val uwcToken: Flow<String?> = secretFlow(UWC_TOKEN, allowInMemoryFallback = true)
    override val sessionCookie: Flow<String?> = secretFlow(SESSION_COOKIE, allowInMemoryFallback = true)
    override val casTgc: Flow<String?> = secretFlow(CAS_TGC, allowInMemoryFallback = false)
    override val casSession: Flow<String?> = secretFlow(CAS_SESSION, allowInMemoryFallback = true)
    override val casDoubleLogin: Flow<String?> = secretFlow(CAS_DOUBLE_LOGIN, allowInMemoryFallback = true)
    override val casTgcUnhealthy: Flow<Boolean> = dataStore.data.map { it[CAS_TGC_UNHEALTHY] ?: false }
    override val rememberedStudentId: Flow<String?> = dataStore.data.map {
        it[REMEMBERED_STUDENT_ID]?.takeIf { s -> s.isNotBlank() }
    }

    override val userAccNum: Flow<String?> = dataStore.data.map { it[USER_ACC_NUM] }
    val userEpId: Flow<String?> = dataStore.data.map { it[USER_EP_ID] }
    val userId: Flow<String?> = dataStore.data.map { it[USER_ID] }
    override val userPerCode: Flow<String?> = dataStore.data.map { it[USER_PER_CODE] }
    val hasSeenOnboarding: Flow<Boolean> = dataStore.data.map { it[HAS_SEEN_ONBOARDING] ?: false }
    val autoCheckUpdate: Flow<Boolean> = dataStore.data.map { it[AUTO_CHECK_UPDATE] ?: true }
    val lastUpdateCheckTime: Flow<Long> = dataStore.data.map { it[LAST_UPDATE_CHECK_TIME] ?: 0L }
    val pendingUpdateReminder: Flow<Boolean> = dataStore.data.map { it[PENDING_UPDATE_REMINDER] ?: false }
    val isBanned: Flow<Boolean> = dataStore.data.map { it[IS_BANNED] ?: false }
    val banReason: Flow<String> = dataStore.data.map { it[BAN_REASON] ?: "" }
    val devicesDirty: Flow<Boolean> = dataStore.data.map { it[DEVICES_DIRTY] ?: false }
    val fluidCloudEnabled: Flow<Boolean> = dataStore.data.map { it[FLUID_CLOUD_ENABLED] ?: true }
    val pendingRenameDeviceId: Flow<String?> = dataStore.data.map { it[PENDING_RENAME_DEVICE_ID]?.ifBlank { null } }
    val pendingRenameQr: Flow<String?> = dataStore.data.map { it[PENDING_RENAME_QR]?.ifBlank { null } }

    val simplifiedGlass: Flow<Boolean> = uiPrefsStore.data.map { it[SIMPLIFIED_GLASS] ?: false }
    val developerOptionsEnabled: Flow<Boolean> = uiPrefsStore.data.map { it[DEVELOPER_OPTIONS_ENABLED] ?: false }
    val scanButtonLiquidGlass: Flow<Boolean> = uiPrefsStore.data.map { it[SCAN_BUTTON_LIQUID_GLASS] ?: false }
    val tabBarTuning: Flow<String> = uiPrefsStore.data.map { it[TAB_BAR_TUNING] ?: "" }
    val menuTuning: Flow<String> = uiPrefsStore.data.map { it[MENU_TUNING] ?: "" }
    val transitionTuning: Flow<String> = uiPrefsStore.data.map { it[TRANSITION_TUNING] ?: "" }
    val modalTuning: Flow<String> = uiPrefsStore.data.map { it[MODAL_TUNING] ?: "" }

    private fun secretFlow(
        key: Preferences.Key<String>,
        allowInMemoryFallback: Boolean,
    ): Flow<String?> {
        val diskRawFlow = dataStore.data
            .map { it[key] }
            .distinctUntilChanged()
        val memValFlow = inMemoryFallbackMap
            .map { if (allowInMemoryFallback) it[key.name] else null }
            .distinctUntilChanged()
        return combine(diskRawFlow, memValFlow) { raw, memVal ->
            decodeSecretValue(key = key, raw = raw, memVal = memVal)
        }.distinctUntilChanged()
    }

    private fun decodeSecretValue(
        key: Preferences.Key<String>,
        raw: String?,
        memVal: String?,
    ): String? {
        if (!memVal.isNullOrBlank()) return memVal
        if (raw.isNullOrBlank()) return null
        if (!SecretCipher.isEncryptedPayload(raw)) {
            if (secretCipher.isHardwareAvailable()) {
                scheduleLegacyMigration()
            }
            return raw
        }
        if (!secretCipher.isHardwareAvailable()) {
            return null
        }
        return try {
            secretCipher.decrypt(raw)
        } catch (_: CorruptedKeystoreException) {
            scheduleCorruptedKeyCleanup(key)
            null
        }
    }

    override suspend fun readColdStartSnapshot(): ColdStartSessionSnapshot {
        val prefs = dataStore.data.first()
        val mem = inMemoryFallbackMap.value
        val uwc = decodeSecretValue(UWC_TOKEN, prefs[UWC_TOKEN], mem[UWC_TOKEN.name])
            ?.takeIf { it.isNotBlank() }
        if (uwc != null) {
            return ColdStartSessionSnapshot(
                uwcToken = uwc,
                uisToken = null,
                casTgc = null,
                casTgcUnhealthy = false,
            )
        }
        val uis = decodeSecretValue(UIS_TOKEN, prefs[UIS_TOKEN], mem[UIS_TOKEN.name])
            ?.takeIf { it.isNotBlank() }
        val tgc = decodeSecretValue(CAS_TGC, prefs[CAS_TGC], null)
            ?.takeIf { it.isNotBlank() }
        return ColdStartSessionSnapshot(
            uwcToken = null,
            uisToken = uis,
            casTgc = tgc,
            casTgcUnhealthy = prefs[CAS_TGC_UNHEALTHY] ?: false,
        )
    }

    private fun scheduleLegacyMigration() {
        if (migrationScheduled.compareAndSet(false, true)) {
            maintenanceScope.launch {
                try {
                    ensureLegacyKeysEncrypted()
                } finally {
                    migrationScheduled.set(false)
                }
            }
        }
    }

    private fun scheduleCorruptedKeyCleanup(key: Preferences.Key<String>) {
        if (cleanupKeysScheduled.add(key.name)) {
            maintenanceScope.launch {
                try {
                    clearCorruptedKey(key)
                } finally {
                    cleanupKeysScheduled.remove(key.name)
                }
            }
        }
    }

    /**
     * 单事务原子惰性迁移：将存量明文敏感键加密为 `v1:` 密文并顺带删除冗余 `cas_ticket`。
     * 逐键复核 `!isEncryptedPayload(prefs[key])`，避免覆盖并发刚刷新出的新密文。
     */
    internal suspend fun ensureLegacyKeysEncrypted() {
        migrationMutex.withLock {
            if (!secretCipher.isHardwareAvailable()) return
            try {
                dataStore.edit { prefs ->
                    var removedLegacyTicket = false
                    if (prefs.contains(CAS_TICKET)) {
                        prefs.remove(CAS_TICKET)
                        removedLegacyTicket = true
                    }
                    for (key in ENCRYPTED_KEYS) {
                        val current = prefs[key]
                        if (!current.isNullOrBlank() && !SecretCipher.isEncryptedPayload(current)) {
                            prefs[key] = secretCipher.encrypt(current)
                        }
                    }
                    @Suppress("UNUSED_VARIABLE")
                    val unused = removedLegacyTicket
                }
            } catch (_: CorruptedKeystoreException) {
                // Keystore 异常时不做明文覆写，保持安全失败
            }
        }
    }

    internal suspend fun clearCorruptedKey(key: Preferences.Key<String>) {
        cleanupMutex.withLock {
            inMemoryFallbackMap.update { it - key.name }
            dataStore.edit { prefs ->
                val value = prefs[key]
                if (SecretCipher.isEncryptedPayload(value)) {
                    prefs.remove(key)
                }
            }
        }
    }

    internal suspend fun clearCorruptedEncryptedKeys() {
        cleanupMutex.withLock {
            inMemoryFallbackMap.value = emptyMap()
            dataStore.edit { prefs ->
                for (key in ENCRYPTED_KEYS) {
                    val value = prefs[key]
                    if (SecretCipher.isEncryptedPayload(value)) {
                        prefs.remove(key)
                    }
                }
                prefs.remove(CAS_TICKET)
            }
        }
    }

    private suspend fun writeSecret(
        key: Preferences.Key<String>,
        value: String,
        allowInMemoryFallback: Boolean,
    ) {
        if (value.isBlank()) {
            inMemoryFallbackMap.update { it - key.name }
            dataStore.edit { it.remove(key) }
            return
        }
        if (!secretCipher.isHardwareAvailable()) {
            if (allowInMemoryFallback) {
                inMemoryFallbackMap.update { it + (key.name to value) }
            } else {
                inMemoryFallbackMap.update { it - key.name }
            }
            // 严禁将敏感凭据以明文落盘
            dataStore.edit { it.remove(key) }
            return
        }

        val encrypted = encryptWithSingleRetry(value)
        if (encrypted != null) {
            inMemoryFallbackMap.update { it - key.name }
            dataStore.edit { it[key] = encrypted }
        } else {
            if (allowInMemoryFallback) {
                inMemoryFallbackMap.update { it + (key.name to value) }
            } else {
                inMemoryFallbackMap.update { it - key.name }
            }
            dataStore.edit { it.remove(key) }
        }
    }

    private fun encryptWithSingleRetry(plaintext: String): String? {
        return try {
            secretCipher.encrypt(plaintext)
        } catch (_: CorruptedKeystoreException) {
            if (!secretCipher.isHardwareAvailable()) return null
            runCatching { secretCipher.encrypt(plaintext) }.getOrNull()
        }
    }

    override suspend fun saveUisToken(token: String) {
        writeSecret(UIS_TOKEN, token, allowInMemoryFallback = true)
    }

    override suspend fun saveUwcToken(token: String) {
        writeSecret(UWC_TOKEN, token, allowInMemoryFallback = true)
    }

    override suspend fun saveSessionCookie(cookie: String) {
        writeSecret(SESSION_COOKIE, cookie, allowInMemoryFallback = true)
    }

    override suspend fun saveCasCookies(
        tgc: String?,
        session: String?,
        doubleLogin: String?,
    ) {
        val validTgc = tgc?.takeIf { it.isNotBlank() }
        val validSession = session?.takeIf { it.isNotBlank() }
        val validDoubleLogin = doubleLogin?.takeIf { it.isNotBlank() }
        if (validTgc == null && validSession == null && validDoubleLogin == null) return

        if (!secretCipher.isHardwareAvailable()) {
            // 无硬件 Keystore 时拒绝持久化与旁路保存 CASTGC
            inMemoryFallbackMap.update { current ->
                buildMap {
                    putAll(current)
                    remove(CAS_TGC.name)
                    if (validSession != null) put(CAS_SESSION.name, validSession)
                    if (validDoubleLogin != null) put(CAS_DOUBLE_LOGIN.name, validDoubleLogin)
                }
            }
            dataStore.edit { prefs ->
                prefs.remove(CAS_TGC)
                if (validSession != null) prefs.remove(CAS_SESSION)
                if (validDoubleLogin != null) prefs.remove(CAS_DOUBLE_LOGIN)
            }
            return
        }

        val encTgc = validTgc?.let(::encryptWithSingleRetry)
        val encSession = validSession?.let(::encryptWithSingleRetry)
        val encDoubleLogin = validDoubleLogin?.let(::encryptWithSingleRetry)

        inMemoryFallbackMap.update { current ->
            buildMap {
                putAll(current)
                if (encTgc != null) remove(CAS_TGC.name)
                if (validSession != null) {
                    if (encSession != null) remove(CAS_SESSION.name) else put(CAS_SESSION.name, validSession)
                }
                if (validDoubleLogin != null) {
                    if (encDoubleLogin != null) remove(CAS_DOUBLE_LOGIN.name) else put(CAS_DOUBLE_LOGIN.name, validDoubleLogin)
                }
            }
        }

        dataStore.edit { prefs ->
            if (encTgc != null) {
                prefs[CAS_TGC] = encTgc
                prefs[CAS_TGC_UNHEALTHY] = false
            } else if (validTgc != null) {
                prefs.remove(CAS_TGC)
            }
            if (encSession != null) {
                prefs[CAS_SESSION] = encSession
            } else if (validSession != null) {
                prefs.remove(CAS_SESSION)
            }
            if (encDoubleLogin != null) {
                prefs[CAS_DOUBLE_LOGIN] = encDoubleLogin
            } else if (validDoubleLogin != null) {
                prefs.remove(CAS_DOUBLE_LOGIN)
            }
        }
    }

    override suspend fun setCasTgcUnhealthy(unhealthy: Boolean) {
        dataStore.edit { it[CAS_TGC_UNHEALTHY] = unhealthy }
    }

    override suspend fun saveUserInfo(accNum: String, epId: String, userId: String, perCode: String) {
        dataStore.edit {
            it[USER_ACC_NUM] = accNum
            it[USER_EP_ID] = epId
            it[USER_ID] = userId
            it[USER_PER_CODE] = perCode
            if (perCode.isNotBlank()) {
                it[REMEMBERED_STUDENT_ID] = perCode.trim()
            }
        }
    }

    override suspend fun saveAuthenticatedSession(
        uisToken: String,
        uwcToken: String,
        sessionCookie: String?,
        accNum: String,
        epId: String,
        userId: String,
        perCode: String,
        casCookies: CasCookieBundle?,
    ) {
        val hardwareAvailable = secretCipher.isHardwareAvailable()
        val validCookie = sessionCookie?.takeIf { it.isNotBlank() }
        val validTgc = casCookies?.tgc?.takeIf { it.isNotBlank() }
        val validCasSession = casCookies?.session?.takeIf { it.isNotBlank() }
        val validDoubleLogin = casCookies?.doubleLogin?.takeIf { it.isNotBlank() }

        val encUis = if (hardwareAvailable) encryptWithSingleRetry(uisToken) else null
        val encUwc = if (hardwareAvailable) encryptWithSingleRetry(uwcToken) else null
        val encCookie = if (hardwareAvailable && validCookie != null) encryptWithSingleRetry(validCookie) else null
        val encTgc = if (hardwareAvailable && validTgc != null) encryptWithSingleRetry(validTgc) else null
        val encCasSession = if (hardwareAvailable && validCasSession != null) encryptWithSingleRetry(validCasSession) else null
        val encDoubleLogin = if (hardwareAvailable && validDoubleLogin != null) encryptWithSingleRetry(validDoubleLogin) else null

        inMemoryFallbackMap.update { current ->
            buildMap {
                putAll(current)
                applySecretFallback(UIS_TOKEN.name, uisToken, encUis, allowInMemoryFallback = true)
                applySecretFallback(UWC_TOKEN.name, uwcToken, encUwc, allowInMemoryFallback = true)
                if (validCookie != null) {
                    applySecretFallback(SESSION_COOKIE.name, validCookie, encCookie, allowInMemoryFallback = true)
                }
                if (validTgc != null) {
                    applySecretFallback(CAS_TGC.name, validTgc, encTgc, allowInMemoryFallback = false)
                }
                if (validCasSession != null) {
                    applySecretFallback(CAS_SESSION.name, validCasSession, encCasSession, allowInMemoryFallback = true)
                }
                if (validDoubleLogin != null) {
                    applySecretFallback(CAS_DOUBLE_LOGIN.name, validDoubleLogin, encDoubleLogin, allowInMemoryFallback = true)
                }
            }
        }

        dataStore.edit { prefs ->
            writePreparedSecret(prefs, UIS_TOKEN, encUis)
            writePreparedSecret(prefs, UWC_TOKEN, encUwc)
            if (validCookie != null) {
                writePreparedSecret(prefs, SESSION_COOKIE, encCookie)
            }
            if (validTgc != null) {
                if (encTgc != null) {
                    prefs[CAS_TGC] = encTgc
                    prefs[CAS_TGC_UNHEALTHY] = false
                } else {
                    prefs.remove(CAS_TGC)
                }
            }
            if (validCasSession != null) {
                writePreparedSecret(prefs, CAS_SESSION, encCasSession)
            }
            if (validDoubleLogin != null) {
                writePreparedSecret(prefs, CAS_DOUBLE_LOGIN, encDoubleLogin)
            }
            prefs[USER_ACC_NUM] = accNum
            prefs[USER_EP_ID] = epId
            prefs[USER_ID] = userId
            prefs[USER_PER_CODE] = perCode
            if (perCode.isNotBlank()) {
                prefs[REMEMBERED_STUDENT_ID] = perCode.trim()
            }
        }
    }

    private fun MutableMap<String, String>.applySecretFallback(
        keyName: String,
        plaintext: String,
        encrypted: String?,
        allowInMemoryFallback: Boolean,
    ) {
        if (encrypted != null) {
            remove(keyName)
        } else if (allowInMemoryFallback) {
            put(keyName, plaintext)
        } else {
            remove(keyName)
        }
    }

    private fun writePreparedSecret(
        prefs: MutablePreferences,
        key: Preferences.Key<String>,
        encrypted: String?,
    ) {
        if (encrypted != null) {
            prefs[key] = encrypted
        } else {
            prefs.remove(key)
        }
    }

    override suspend fun saveRememberedStudentId(studentId: String) {
        val trimmed = studentId.trim()
        dataStore.edit {
            if (trimmed.isEmpty()) {
                it.remove(REMEMBERED_STUDENT_ID)
            } else {
                it[REMEMBERED_STUDENT_ID] = trimmed
            }
        }
    }

    override suspend fun getCachedRsaPublicKey(): CachedRsaKey? {
        val prefs = dataStore.data.first()
        val exp = prefs[CAS_RSA_EXPONENT]?.takeIf { it.isNotBlank() } ?: return null
        val mod = prefs[CAS_RSA_MODULUS]?.takeIf { it.isNotBlank() } ?: return null
        val updatedAt = prefs[CAS_RSA_UPDATED_AT] ?: 0L
        return CachedRsaKey(exponentHex = exp, modulusHex = mod, updatedAtMillis = updatedAt)
    }

    override suspend fun saveRsaPublicKey(exponentHex: String, modulusHex: String, updatedAtMillis: Long) {
        dataStore.edit {
            it[CAS_RSA_EXPONENT] = exponentHex
            it[CAS_RSA_MODULUS] = modulusHex
            it[CAS_RSA_UPDATED_AT] = updatedAtMillis
        }
    }

    /**
     * 清理认证会话与用户元数据；**永远不清空独立 `ui_prefs`**。
     *
     * @param keepStudentId 为 `true` 时保留 `remembered_student_id` 方便下次登录预填。
     */
    override suspend fun clearAuthSession(keepStudentId: Boolean) {
        inMemoryFallbackMap.value = emptyMap()
        dataStore.edit { prefs ->
            for (key in ENCRYPTED_KEYS) {
                prefs.remove(key)
            }
            prefs.remove(CAS_TICKET)
            prefs.remove(CAS_TGC_UNHEALTHY)
            prefs.remove(USER_ACC_NUM)
            prefs.remove(USER_EP_ID)
            prefs.remove(USER_ID)
            prefs.remove(USER_PER_CODE)
            prefs.remove(IS_BANNED)
            prefs.remove(BAN_REASON)
            prefs.remove(DEVICES_DIRTY)
            prefs.remove(PENDING_RENAME_DEVICE_ID)
            prefs.remove(PENDING_RENAME_QR)
            if (!keepStudentId) {
                prefs.remove(REMEMBERED_STUDENT_ID)
            }
        }
    }

    /**
     * 清空 `session` DataStore 与内存旁路（**永远不清空 `ui_prefs`**）。
     * 供旧链路过渡使用；Phase 3 退登统一经 `AppSessionCleaner` 调 [clearAuthSession]。
     */
    suspend fun clearAll() {
        inMemoryFallbackMap.value = emptyMap()
        dataStore.edit { it.clear() }
    }

    /** 标记用户已看过首次引导 */
    suspend fun markOnboardingSeen() {
        dataStore.edit { it[HAS_SEEN_ONBOARDING] = true }
    }

    /** 设置自动检测更新开关 */
    suspend fun setAutoCheckUpdate(enabled: Boolean) {
        dataStore.edit { it[AUTO_CHECK_UPDATE] = enabled }
    }

    /** 记录上次检查更新时间 */
    suspend fun setLastUpdateCheckTime(time: Long) {
        dataStore.edit { it[LAST_UPDATE_CHECK_TIME] = time }
    }

    /** 设置待提醒标记（下载失败后下次启动立即提醒） */
    suspend fun setPendingUpdateReminder(pending: Boolean) {
        dataStore.edit { it[PENDING_UPDATE_REMINDER] = pending }
    }

    /** 查询是否存在尚未推上云端的本地设备改动。 */
    override suspend fun isDevicesDirty(): Boolean = dataStore.data.first()[DEVICES_DIRTY] ?: false

    /** 标记或清除本地设备未推送脏标记。 */
    override suspend fun setDevicesDirty(dirty: Boolean) {
        dataStore.edit { it[DEVICES_DIRTY] = dirty }
    }

    /** 设置用户是否被封禁及封禁原因 */
    override suspend fun setBanned(banned: Boolean, reason: String) {
        dataStore.edit {
            it[IS_BANNED] = banned
            if (banned) {
                it[BAN_REASON] = reason
            } else {
                it.remove(BAN_REASON)
            }
        }
    }

    /** 设置流体云胶囊开关（Android 16 Live Updates，默认开） */
    suspend fun setFluidCloudEnabled(enabled: Boolean) {
        dataStore.edit { it[FLUID_CLOUD_ENABLED] = enabled }
    }

    /**
     * 待重命名引导（收藏设备模式，v1.1.14 起扫码即入库）：持久化于 DataStore，
     * 进程被杀后返回主页仍会弹出重命名对话框；流体云胶囊内命名提交后由
     * Receiver 清除，避免重复弹框。
     */
    suspend fun setPendingRename(deviceId: String, qrContent: String) {
        dataStore.edit {
            it[PENDING_RENAME_DEVICE_ID] = deviceId
            it[PENDING_RENAME_QR] = qrContent
        }
    }

    /** 清除待重命名引导 */
    suspend fun clearPendingRename() {
        dataStore.edit {
            it.remove(PENDING_RENAME_DEVICE_ID)
            it.remove(PENDING_RENAME_QR)
        }
    }

    /** 设置简化玻璃开关（独立存于 ui_prefs，永不清空） */
    suspend fun setSimplifiedGlass(enabled: Boolean) {
        uiPrefsStore.edit { it[SIMPLIFIED_GLASS] = enabled }
    }

    /** 设置开发者选项开关（独立存于 ui_prefs，永不清空） */
    suspend fun setDeveloperOptionsEnabled(enabled: Boolean) {
        cachedDeveloperOptionsEnabled = enabled
        uiPrefsStore.edit { it[DEVELOPER_OPTIONS_ENABLED] = enabled }
    }

    /** 设置右下角扫码按钮液态玻璃开关（独立存于 ui_prefs，永不清空） */
    suspend fun setScanButtonLiquidGlass(enabled: Boolean) {
        cachedScanButtonLiquidGlass = enabled
        uiPrefsStore.edit { it[SCAN_BUTTON_LIQUID_GLASS] = enabled }
    }

    /**
     * 轻量冷启动预读：仅读取极小的 `ui_prefs`（零 Keystore/网络开销），消除玻璃参数与主题首帧闪跳。
     *
     * @return 初始 `simplifiedGlass` 状态
     */
    suspend fun preloadUiPrefs(): Boolean {
        val ui = uiPrefsStore.data.first()
        cachedDeveloperOptionsEnabled = ui[DEVELOPER_OPTIONS_ENABLED] ?: false
        cachedScanButtonLiquidGlass = ui[SCAN_BUTTON_LIQUID_GLASS] ?: false
        cachedTabBarTuning = ui[TAB_BAR_TUNING].orEmpty()
        cachedMenuTuning = ui[MENU_TUNING].orEmpty()
        cachedTransitionTuning = ui[TRANSITION_TUNING].orEmpty()
        cachedModalTuning = ui[MODAL_TUNING].orEmpty()
        return ui[SIMPLIFIED_GLASS] ?: false
    }

    /**
     * 兼容过渡入口：并行读取登录态与 `ui_prefs`（Phase 3 切换为 [preloadUiPrefs] + `StartupViewModel`）。
     */
    suspend fun preloadStartupState(): Pair<Boolean, Boolean> = coroutineScope {
        val tokenDeferred = async { uwcToken.first() }
        val uiDeferred = async { preloadUiPrefs() }
        val hasToken = !tokenDeferred.await().isNullOrBlank()
        hasToken to uiDeferred.await()
    }

    /** 保存底部 3-Tab 调参序列化文本（独立存于 ui_prefs，永不清空） */
    suspend fun saveTabBarTuning(serialized: String) {
        cachedTabBarTuning = serialized
        uiPrefsStore.edit {
            if (serialized.isBlank()) it.remove(TAB_BAR_TUNING) else it[TAB_BAR_TUNING] = serialized
        }
    }

    /** 保存下拉菜单动效调参序列化文本（独立存于 ui_prefs，永不清空） */
    suspend fun saveMenuTuning(serialized: String) {
        cachedMenuTuning = serialized
        uiPrefsStore.edit {
            if (serialized.isBlank()) it.remove(MENU_TUNING) else it[MENU_TUNING] = serialized
        }
    }

    /** 保存扫码/开阀转场动效调参序列化文本（独立存于 ui_prefs，永不清空） */
    suspend fun saveTransitionTuning(serialized: String) {
        cachedTransitionTuning = serialized
        uiPrefsStore.edit {
            if (serialized.isBlank()) it.remove(TRANSITION_TUNING) else it[TRANSITION_TUNING] = serialized
        }
    }

    /** 保存悬浮登录 Modal 调参序列化文本（独立存于 ui_prefs，永不清空） */
    suspend fun saveModalTuning(serialized: String) {
        cachedModalTuning = serialized
        uiPrefsStore.edit {
            if (serialized.isBlank()) it.remove(MODAL_TUNING) else it[MODAL_TUNING] = serialized
        }
    }

    /** 单事务原子保存全部 4 组液态玻璃与动效调参（避免并发写 DataStore 覆盖）。 */
    suspend fun saveAllGlassTuning(
        tabBar: String,
        menu: String,
        transition: String,
        modal: String,
    ) {
        cachedTabBarTuning = tabBar
        cachedMenuTuning = menu
        cachedTransitionTuning = transition
        cachedModalTuning = modal
        uiPrefsStore.edit { prefs ->
            if (tabBar.isBlank()) prefs.remove(TAB_BAR_TUNING) else prefs[TAB_BAR_TUNING] = tabBar
            if (menu.isBlank()) prefs.remove(MENU_TUNING) else prefs[MENU_TUNING] = menu
            if (transition.isBlank()) prefs.remove(TRANSITION_TUNING) else prefs[TRANSITION_TUNING] = transition
            if (modal.isBlank()) prefs.remove(MODAL_TUNING) else prefs[MODAL_TUNING] = modal
        }
    }
}
