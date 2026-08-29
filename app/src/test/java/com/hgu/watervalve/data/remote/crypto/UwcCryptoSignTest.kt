package com.hgu.watervalve.data.remote.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * UwcCrypto 签名与解密容错基线测试。
 *
 * - signUis: HMAC-SHA512 → 64 字节 → 128 位小写 hex
 * - decryptResponse: 非法 Base64 输入必须抛异常而非静默返回
 */
class UwcCryptoSignTest {

    @Test
    fun `signUis of test returns 128 lowercase hex chars`() {
        val sign = UwcCrypto.signUis("test")

        assertEquals("HMAC-SHA512 输出应为 64 字节 = 128 个 hex 字符", 128, sign.length)
        assertTrue(
            "签名应全部为小写 hex [0-9a-f]，实际: $sign",
            sign.matches(Regex("[0-9a-f]+"))
        )
    }

    @Test
    fun `decryptResponse throws on non base64 input`() {
        try {
            UwcCrypto.decryptResponse("not-base64!!")
            fail("decryptResponse 对非法 Base64 输入应抛出异常")
        } catch (expected: IllegalArgumentException) {
            // java.util.Base64 标准解码器遇非法字符抛 IllegalArgumentException，符合预期
        }
    }
}
