package com.hgu.watervalve.data.remote.cas

import java.math.BigInteger
import java.util.Locale

/**
 * 校园 CAS `RSAUtils.js` 精确对等实现（UTF-8 小端 16-bit 分块 + 固定 hex 补零）。
 *
 * 绝不硬编码学校公钥、绝不明文回退；公钥缺失或解析失败时由调用方引导进入网页兜底。
 */
object CasRsaCipher {

    /** 持久化 RSA 公钥缓存有效期（7 天）。 */
    const val PUBLIC_KEY_TTL_MS: Long = 7L * 24 * 60 * 60 * 1000L

    private val KEY_PAIR_REGEX = Regex(
        """RSAUtils\.getKeyPair\(\s*["']([0-9a-fA-F]+)["']\s*,\s*["']["']\s*,\s*["']([0-9a-fA-F]+)["']""",
    )

    /** 从 `login.js` 或页面内联 `<script>` 提取 `(exponentHex, modulusHex)`。 */
    fun extractKeyPair(source: String): Pair<String, String>? {
        val match = KEY_PAIR_REGEX.find(source) ?: return null
        val exp = match.groupValues[1].trim()
        val mod = match.groupValues[2].trim()
        if (exp.isEmpty() || mod.isEmpty()) return null
        return exp to mod
    }

    /**
     * 按 `RSAUtils.encryptedString` 算法加密密码：
     * - UTF-8 字节序列尾部补 `0` 至 `chunkSize` 倍数；
     * - 每块内按 2 字节小端组合 `(b0 + (b1 shl 8)) shl (pairIndex * 16)` 求和；
     * - `blockInt.modPow(exponent, modulus)` 输出小写 16 进制并左侧补零至 `chunkHexLen`；
     * - 多块之间用单个空格 `" "` 拼接。
     */
    fun encryptPassword(
        password: String,
        exponentHex: String,
        modulusHex: String,
    ): String {
        val exponent = BigInteger(exponentHex.trim(), 16)
        val modulus = BigInteger(modulusHex.trim(), 16)
        require(exponent > BigInteger.ZERO && modulus > BigInteger.ONE) {
            "非法 RSA 公钥参数"
        }
        val limbs = (modulus.bitLength() + 15) / 16
        val chunkSize = (limbs - 1) * 2
        val chunkHexLen = limbs * 4
        require(chunkSize > 0) { "RSA 模数位数过短: ${modulus.bitLength()}" }

        val rawBytes = password.toByteArray(Charsets.UTF_8)
        val paddedLen = if (rawBytes.isEmpty()) {
            chunkSize
        } else {
            ((rawBytes.size + chunkSize - 1) / chunkSize) * chunkSize
        }
        val bytes = IntArray(paddedLen) { idx ->
            if (idx < rawBytes.size) rawBytes[idx].toInt() and 0xFF else 0
        }

        val blocks = ArrayList<String>(paddedLen / chunkSize)
        var offset = 0
        while (offset < paddedLen) {
            var blockInt = BigInteger.ZERO
            var pairIndex = 0
            while (pairIndex * 2 < chunkSize) {
                val b0 = bytes[offset + pairIndex * 2]
                val b1 = bytes[offset + pairIndex * 2 + 1]
                val limbValue = b0 + (b1 shl 8)
                if (limbValue != 0) {
                    blockInt = blockInt.add(BigInteger.valueOf(limbValue.toLong()).shiftLeft(pairIndex * 16))
                }
                pairIndex++
            }
            val encryptedHex = blockInt
                .modPow(exponent, modulus)
                .toString(16)
                .lowercase(Locale.ROOT)
                .padStart(chunkHexLen, '0')
            blocks.add(encryptedHex)
            offset += chunkSize
        }
        return blocks.joinToString(" ")
    }
}
