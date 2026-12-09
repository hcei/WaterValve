package com.hgu.watervalve.data.local.security

/**
 * Keystore 密钥损坏、密文篡改或载荷格式非法异常。
 *
 * 抛出前底层实现已尝试删除并重建主密钥 Alias，调用方应仅清理自身关联密文并复位状态，
 * 严禁反向删除共享 Keystore Alias（避免多调用方循环清库）。
 */
class CorruptedKeystoreException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/** 敏感会话与风控秘钥加解密抽象（纯 Kotlin，便于 JVM 单测注入 Fake 实现）。 */
interface SecretCipher {
    @Throws(CorruptedKeystoreException::class)
    fun encrypt(plaintext: String): String

    @Throws(CorruptedKeystoreException::class)
    fun decrypt(payload: String): String

    fun isHardwareAvailable(): Boolean

    companion object {
        const val PAYLOAD_PREFIX: String = "v1:"

        fun isEncryptedPayload(value: String?): Boolean =
            !value.isNullOrEmpty() && value.startsWith(PAYLOAD_PREFIX)
    }
}
