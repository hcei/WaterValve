package com.hgu.watervalve.data.local.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.security.NoSuchProviderException
import java.security.UnrecoverableEntryException
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 无状态 AndroidKeyStore AES-256-GCM 加解密器。
 *
 * - 不依赖 `SessionManager` 或 `LoginAttemptGuard`，避免 Hilt 循环依赖；
 * - 显式使用 `java.util.Base64`（无 padding），密文格式：`v1:<Base64(iv)>:<Base64(ciphertextWithTag)>`；
 * - 解密异常或载荷非法时删除并重建主密钥 Alias 后抛出 [CorruptedKeystoreException]，交由调用方就地自愈；
 * - 极端 ROM 无法初始化 Keystore 时，[isHardwareAvailable] 返回 `false`，由调用方走纯内存旁路。
 */
@Singleton
class KeystoreCrypto @Inject constructor() : SecretCipher {

    private val keyLock = Any()

    @Volatile
    private var cachedAvailability: Boolean? = null

    private var cachedSecretKey: SecretKey? = null

    override fun isHardwareAvailable(): Boolean {
        cachedAvailability?.let { return it }
        return synchronized(keyLock) {
            cachedAvailability?.let { return@synchronized it }
            val ok = runCatching { getOrCreateSecretKey() }.isSuccess
            cachedAvailability = ok
            ok
        }
    }

    override fun encrypt(plaintext: String): String {
        val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
        return synchronized(keyLock) {
            try {
                val key = getOrCreateSecretKey()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                // AndroidKeyStore 开启 randomizedEncryptionRequired 时必须由系统生成随机 12B IV
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                if (iv == null || iv.size != GCM_IV_LENGTH_BYTES) {
                    throw CorruptedKeystoreException("Keystore 生成了非法 GCM IV 长度: ${iv?.size ?: -1}")
                }
                val cipherBytes = cipher.doFinal(plainBytes)
                val encoder = Base64.getEncoder().withoutPadding()
                "${SecretCipher.PAYLOAD_PREFIX}${encoder.encodeToString(iv)}:${encoder.encodeToString(cipherBytes)}"
            } catch (e: CorruptedKeystoreException) {
                throw e
            } catch (e: Exception) {
                if (isPermanentKeyInvalidation(e)) {
                    resetKeyAliasSafely()
                    throw CorruptedKeystoreException("Keystore 主密钥已永久失效，已重建", e)
                }
                if (isPermanentHardwareUnavailable(e)) {
                    cachedAvailability = false
                }
                throw CorruptedKeystoreException("Keystore 加密不可用", e)
            }
        }
    }

    override fun decrypt(payload: String): String {
        // 载荷格式校验失败绝不牵连重建共享主密钥
        val (iv, cipherBytes) = parsePayload(payload)
        return synchronized(keyLock) {
            try {
                val key = getExistingSecretKey()
                    ?: throw CorruptedKeystoreException("Keystore 主密钥缺失")
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
                val plainBytes = cipher.doFinal(cipherBytes)
                String(plainBytes, Charsets.UTF_8)
            } catch (e: CorruptedKeystoreException) {
                throw e
            } catch (e: Exception) {
                // 仅当密钥本身永久失效时重建 Alias；单条密文损坏(AEADBadTagException)或瞬态 IPC 异常只清理损坏字段
                if (isPermanentKeyInvalidation(e)) {
                    resetKeyAliasSafely()
                    throw CorruptedKeystoreException("Keystore 主密钥已永久失效，已重建", e)
                }
                throw CorruptedKeystoreException("Keystore 解密失败", e)
            }
        }
    }

    private fun parsePayload(payload: String): Pair<ByteArray, ByteArray> {
        if (!SecretCipher.isEncryptedPayload(payload)) {
            throw CorruptedKeystoreException("密文缺少 v1: 前缀")
        }
        val body = payload.removePrefix(SecretCipher.PAYLOAD_PREFIX)
        val sepIndex = body.indexOf(':')
        if (sepIndex <= 0 || sepIndex >= body.lastIndex || body.indexOf(':', sepIndex + 1) >= 0) {
            throw CorruptedKeystoreException("密文载荷段结构非法")
        }
        val decoder = Base64.getDecoder()
        val iv = try {
            decoder.decode(body.substring(0, sepIndex))
        } catch (e: IllegalArgumentException) {
            throw CorruptedKeystoreException("密文 IV Base64 非法", e)
        }
        val cipherBytes = try {
            decoder.decode(body.substring(sepIndex + 1))
        } catch (e: IllegalArgumentException) {
            throw CorruptedKeystoreException("密文数据 Base64 非法", e)
        }
        if (iv.size != GCM_IV_LENGTH_BYTES || cipherBytes.size < GCM_TAG_LENGTH_BYTES) {
            throw CorruptedKeystoreException("密文 IV 或认证标签长度非法")
        }
        return iv to cipherBytes
    }

    private fun getExistingSecretKey(): SecretKey? {
        cachedSecretKey?.let { return it }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.also {
            cachedSecretKey = it
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        return generateSecretKey().also { cachedSecretKey = it }
    }

    private fun generateSecretKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun resetKeyAliasSafely() {
        cachedSecretKey = null
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }
        cachedAvailability = runCatching { generateSecretKey() }.isSuccess
    }

    private fun isPermanentKeyInvalidation(e: Throwable): Boolean =
        e is KeyPermanentlyInvalidatedException ||
            e is UnrecoverableKeyException ||
            e is UnrecoverableEntryException

    private fun isPermanentHardwareUnavailable(e: Throwable): Boolean =
        e is NoSuchProviderException || e is NoSuchAlgorithmException

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "watervalve_master_aes_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_SIZE_BITS = 256
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val GCM_TAG_LENGTH_BYTES = GCM_TAG_LENGTH_BITS / 8
    }
}
