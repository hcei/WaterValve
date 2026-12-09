package com.hgu.watervalve.data.local.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.hgu.watervalve.data.local.datastore.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/** Phase 1 纯 JVM 单测：验证加密往返、单事务惰性迁移、损坏解耦自愈、无硬件内存旁路与防锁号闸门。 */
class SecretCipherAndGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeSecretCipher(
        var hardwareAvailable: Boolean = true,
        var keyVersion: Int = 1,
    ) : SecretCipher {
        var resetCount: Int = 0
        var failNextDecryptAsCorrupted: Boolean = false

        override fun isHardwareAvailable(): Boolean = hardwareAvailable

        override fun encrypt(plaintext: String): String {
            if (!hardwareAvailable) throw CorruptedKeystoreException("hardware unavailable")
            val iv = Base64.getEncoder().withoutPadding().encodeToString("iv-v$keyVersion-1234".toByteArray())
            val body = Base64.getEncoder().withoutPadding()
                .encodeToString("k$keyVersion:$plaintext".toByteArray(Charsets.UTF_8))
            return "${SecretCipher.PAYLOAD_PREFIX}$iv:$body"
        }

        override fun decrypt(payload: String): String {
            if (failNextDecryptAsCorrupted) {
                failNextDecryptAsCorrupted = false
                keyVersion++
                resetCount++
                throw CorruptedKeystoreException("simulated AEADBadTagException")
            }
            if (!SecretCipher.isEncryptedPayload(payload)) {
                throw CorruptedKeystoreException("missing prefix")
            }
            val parts = payload.removePrefix(SecretCipher.PAYLOAD_PREFIX).split(':')
            if (parts.size != 2) throw CorruptedKeystoreException("invalid format")
            val decoded = String(Base64.getDecoder().decode(parts[1]), Charsets.UTF_8)
            val expectedPrefix = "k$keyVersion:"
            if (!decoded.startsWith(expectedPrefix)) {
                keyVersion++
                resetCount++
                throw CorruptedKeystoreException("key mismatch")
            }
            return decoded.removePrefix(expectedPrefix)
        }
    }

    private class InMemoryKeyValueStore : KeyValueStore {
        val map = LinkedHashMap<String, Any>()
        override fun getString(key: String): String? = map[key] as? String
        override fun putString(key: String, value: String) { map[key] = value }
        override fun getInt(key: String, default: Int): Int = (map[key] as? Int) ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        override fun getLong(key: String, default: Long): Long = (map[key] as? Long) ?: default
        override fun putLong(key: String, value: Long) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun clear() { map.clear() }
    }

    private fun createDataStore(name: String, scope: CoroutineScope): DataStore<Preferences> {
        val file = File(tempFolder.newFolder(), "$name.preferences_pb")
        return PreferenceDataStoreFactory.create(scope = scope) { file }
    }

    @Test
    fun `encrypt roundtrip writes v1 payload and preserves ui_prefs on clear`() = runTest {
        val dsScope = CoroutineScope(SupervisorJob() + testScheduler)
        try {
            val sessionStore = createDataStore("session", dsScope)
            val uiStore = createDataStore("ui_prefs", dsScope)
            val cipher = FakeSecretCipher()
            val manager = SessionManager(sessionStore, uiStore, cipher, dsScope)

            manager.saveUisToken("uis-jwt-abc")
            manager.saveUwcToken("uwc-token-xyz")
            manager.saveSessionCookie("SESSION=123")
            manager.saveCasCookies(tgc = "TGT-999", session = "CAS-S1", doubleLogin = "DL-1")
            manager.saveUserInfo("acc1", "ep1", "u1", "20230001")
            manager.saveModalTuning("backdropBlurDp=22.0")
            manager.setSimplifiedGlass(true)

            val raw = sessionStore.data.first()
            assertTrue(SecretCipher.isEncryptedPayload(raw[SessionManager.UIS_TOKEN]))
            assertTrue(SecretCipher.isEncryptedPayload(raw[SessionManager.UWC_TOKEN]))
            assertTrue(SecretCipher.isEncryptedPayload(raw[SessionManager.CAS_TGC]))
            assertNotEquals("uwc-token-xyz", raw[SessionManager.UWC_TOKEN])

            assertEquals("uis-jwt-abc", manager.uisToken.first())
            assertEquals("uwc-token-xyz", manager.uwcToken.first())
            assertEquals("SESSION=123", manager.sessionCookie.first())
            assertEquals("TGT-999", manager.casTgc.first())
            assertEquals("CAS-S1", manager.casSession.first())
            assertEquals("DL-1", manager.casDoubleLogin.first())
            assertEquals("20230001", manager.rememberedStudentId.first())

            // 非空合并写不会清空已有 CAS Cookie，写入新 TGC 自动复位 unhealthy
            manager.setCasTgcUnhealthy(true)
            assertTrue(manager.casTgcUnhealthy.first())
            manager.saveCasCookies(tgc = "TGT-NEW", session = null, doubleLogin = "")
            assertEquals("TGT-NEW", manager.casTgc.first())
            assertEquals("CAS-S1", manager.casSession.first())
            assertEquals("DL-1", manager.casDoubleLogin.first())
            assertFalse(manager.casTgcUnhealthy.first())

            // 退登（保留学号）：清凭据、保学号、绝不清 ui_prefs
            manager.clearAuthSession(keepStudentId = true)
            assertNull(manager.uwcToken.first())
            assertNull(manager.casTgc.first())
            assertEquals("20230001", manager.rememberedStudentId.first())
            assertEquals("backdropBlurDp=22.0", manager.modalTuning.first())
            assertTrue(manager.simplifiedGlass.first())

            // 退登（不保留学号）：连学号清除，但 ui_prefs 依然保留
            manager.clearAuthSession(keepStudentId = false)
            assertNull(manager.rememberedStudentId.first())
            assertEquals("backdropBlurDp=22.0", manager.modalTuning.first())
            assertTrue(manager.simplifiedGlass.first())

            // clearAll 同样绝不清 ui_prefs
            manager.clearAll()
            assertEquals("backdropBlurDp=22.0", manager.modalTuning.first())
            assertTrue(manager.simplifiedGlass.first())
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun `legacy plaintext read returns value immediately and migrates atomically removing cas_ticket`() = runTest {
        val dsScope = CoroutineScope(SupervisorJob() + testScheduler)
        try {
            val sessionStore = createDataStore("session_legacy", dsScope)
            val uiStore = createDataStore("ui_legacy", dsScope)
            val cipher = FakeSecretCipher()
            sessionStore.edit {
                it[SessionManager.UIS_TOKEN] = "legacy-uis"
                it[SessionManager.UWC_TOKEN] = "legacy-uwc"
                it[SessionManager.SESSION_COOKIE] = "legacy-cookie"
                it[SessionManager.CAS_TICKET] = "ST-old-redundant"
            }

            val manager = SessionManager(sessionStore, uiStore, cipher, dsScope)
            // 首次读取立即返回有效明文
            assertEquals("legacy-uwc", manager.uwcToken.first())

            // 显式等待单事务原子迁移
            manager.ensureLegacyKeysEncrypted()

            val raw = sessionStore.data.first()
            assertTrue(SecretCipher.isEncryptedPayload(raw[SessionManager.UIS_TOKEN]))
            assertTrue(SecretCipher.isEncryptedPayload(raw[SessionManager.UWC_TOKEN]))
            assertTrue(SecretCipher.isEncryptedPayload(raw[SessionManager.SESSION_COOKIE]))
            assertFalse(raw.contains(SessionManager.CAS_TICKET))

            // 迁移后解密读取仍与原文一致
            assertEquals("legacy-uis", manager.uisToken.first())
            assertEquals("legacy-uwc", manager.uwcToken.first())
            assertEquals("legacy-cookie", manager.sessionCookie.first())
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun `corrupted keystore cleans only encrypted keys without crashing`() = runTest {
        val dsScope = CoroutineScope(SupervisorJob() + testScheduler)
        try {
            val sessionStore = createDataStore("session_corrupt", dsScope)
            val uiStore = createDataStore("ui_corrupt", dsScope)
            val cipher = FakeSecretCipher()
            val manager = SessionManager(sessionStore, uiStore, cipher, dsScope)

            manager.saveUwcToken("uwc-secret")
            manager.saveRememberedStudentId("20239999")
            manager.saveRsaPublicKey("10001", "abcdef", 123456L)

            // 模拟密钥轮换/损坏
            cipher.failNextDecryptAsCorrupted = true
            assertNull(manager.uwcToken.first())
            manager.clearCorruptedEncryptedKeys()

            assertNull(sessionStore.data.first()[SessionManager.UWC_TOKEN])
            // 非敏感元与 RSA 公钥不受影响
            assertEquals("20239999", manager.rememberedStudentId.first())
            assertEquals("10001", manager.getCachedRsaPublicKey()?.exponentHex)
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun `hardware unavailable uses memory fallback and refuses persisting or holding CASTGC`() = runTest {
        val dsScope = CoroutineScope(SupervisorJob() + testScheduler)
        try {
            val sessionStore = createDataStore("session_no_hw", dsScope)
            val uiStore = createDataStore("ui_no_hw", dsScope)
            val cipher = FakeSecretCipher(hardwareAvailable = false)
            val manager = SessionManager(sessionStore, uiStore, cipher, dsScope)

            manager.saveUwcToken("ephemeral-uwc")
            manager.saveCasCookies(tgc = "TGT-MUST-NOT-SAVE", session = "CAS-MEM", doubleLogin = null)

            // 磁盘绝无明文落盘
            val raw = sessionStore.data.first()
            assertNull(raw[SessionManager.UWC_TOKEN])
            assertNull(raw[SessionManager.CAS_TGC])
            assertNull(raw[SessionManager.CAS_SESSION])

            // 当次会话 UWC/CAS_SESSION 内存可用，但 CASTGC 被拒绝保存
            assertEquals("ephemeral-uwc", manager.uwcToken.first())
            assertEquals("CAS-MEM", manager.casSession.first())
            assertNull(manager.casTgc.first())
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun `login attempt guard isolates by studentId hash, blocks same password, escalates cooldown and window`() {
        var now = 1_000_000L
        val kv = InMemoryKeyValueStore()
        val cipher = FakeSecretCipher()
        val guard = LoginAttemptGuard(kv, cipher) { now }

        assertEquals(GuardDecision.Allowed, guard.checkBeforeSubmit("20230001", "bad1"))

        // 第 1 次账密错：8s 冷却 + 同错密拦截
        guard.recordCredentialRejection("20230001", "bad1")
        assertTrue(guard.checkBeforeSubmit("20230001", "bad1") is GuardDecision.SameRejectedPassword)
        val c1 = guard.checkBeforeSubmit("20230001", "bad2")
        assertTrue(c1 is GuardDecision.Cooldown && c1.remainingSeconds == 8)

        // 不同学号完全隔离
        assertEquals(GuardDecision.Allowed, guard.checkBeforeSubmit("20230002", "bad1"))
        // 原始学号不以明文作为键名出现
        assertTrue(kv.map.keys.none { it.contains("20230001") })

        // 8s 过后：未改密码仍拦截，改密码放行
        now += 8_000L
        assertTrue(guard.checkBeforeSubmit("20230001", "bad1") is GuardDecision.SameRejectedPassword)
        assertEquals(GuardDecision.Allowed, guard.checkBeforeSubmit("20230001", "bad2"))

        // 第 2 次账密错：60s 冷却
        guard.recordCredentialRejection("20230001", "bad2")
        val c2 = guard.checkBeforeSubmit("20230001", "bad3")
        assertTrue(c2 is GuardDecision.Cooldown && c2.remainingSeconds == 60)

        // 第 3、4、5 次账密错：300s 冷却 + 命中 30 分钟 5 次窗口上限
        now += 60_000L
        guard.recordCredentialRejection("20230001", "bad3")
        val c3 = guard.checkBeforeSubmit("20230001", "bad4")
        assertTrue(c3 is GuardDecision.Cooldown && c3.remainingSeconds == 300)

        now += 300_000L
        guard.recordCredentialRejection("20230001", "bad4")
        now += 300_000L
        guard.recordCredentialRejection("20230001", "bad5")
        now += 300_000L // 冷却 300s 已过，但仍在 30 分钟窗口内（共 5 次）
        assertTrue(guard.checkBeforeSubmit("20230001", "bad6") is GuardDecision.WindowLimitExceeded)

        // 登录成功清空当前学号全部风控
        guard.recordLoginSuccess("20230001")
        assertEquals(GuardDecision.Allowed, guard.checkBeforeSubmit("20230001", "bad5"))
        assertEquals(0, guard.remainingBlockSeconds("20230001"))
    }

    @Test
    fun `login attempt guard self-heals on corrupted keystore without crashing`() {
        var now = 10_000L
        val kv = InMemoryKeyValueStore()
        val cipher = FakeSecretCipher()
        val guard = LoginAttemptGuard(kv, cipher) { now }

        guard.recordCredentialRejection("20231234", "wrong")
        cipher.failNextDecryptAsCorrupted = true

        // 模拟重启恢复后读取持久化的 kv：遇到 CorruptedKeystoreException 自动清空自身计数并重建 HMAC 密钥，不抛出异常
        val restartedGuard = LoginAttemptGuard(kv, cipher) { now }
        val decision = restartedGuard.checkBeforeSubmit("20231234", "wrong")
        assertEquals(GuardDecision.Allowed, decision)
        // 后续重新记录仍正常工作
        now += 1000L
        restartedGuard.recordCredentialRejection("20231234", "wrong2")
        assertTrue(restartedGuard.checkBeforeSubmit("20231234", "wrong2") is GuardDecision.SameRejectedPassword)
    }
}
