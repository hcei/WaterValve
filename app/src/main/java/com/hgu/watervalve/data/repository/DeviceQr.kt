package com.hgu.watervalve.data.repository

import java.security.MessageDigest

/**
 * 饮水机设备 QR 码纯工具：合法性校验 / 名称解析 / 设备 id 生成。
 *
 * 逻辑自 [DeviceRepository] 的私有方法平移而来，保持行为不变。
 * 无状态、无 IO，可独立单元测试。
 */
object DeviceQr {

    /**
     * 校验 QR 内容是否为合法的饮水机设备码。
     *
     * 合法格式：
     * - URL 包含 `ykt.hgu.edu.cn/uwc_webapp`（学校饮水机 SPA 地址）
     * - 以 `DEV-` 开头的设备 ID
     */
    fun isValid(qrContent: String): Boolean {
        if (qrContent.isBlank()) return false
        // 学校饮水机 SPA URL
        if (qrContent.contains("ykt.hgu.edu.cn/uwc_webapp", ignoreCase = true)) return true
        // 设备 ID 格式
        if (qrContent.startsWith("DEV-", ignoreCase = true)) return true
        return false
    }

    /** 从 QR 内容中尝试提取可读设备名 */
    fun extractName(qrContent: String): String {
        // 尝试解析 URL 参数中的 deviceName
        val nameParam = Regex("[?&]deviceName=([^&]+)").find(qrContent)?.groupValues?.get(1)
        if (!nameParam.isNullOrBlank()) return nameParam

        // 尝试解析 URL 路径最后一段
        val lastPath = qrContent.substringAfterLast("/").substringBefore("?")
        if (lastPath.isNotBlank() && lastPath.length < 30) return lastPath

        // 直接用 QR 内容的前 20 字符
        return qrContent.take(20) + if (qrContent.length > 20) "..." else ""
    }

    /** 由 QR 内容生成设备 id（MD5，同一内容稳定不变） */
    fun idOf(qrContent: String): String {
        val digest = MessageDigest.getInstance("MD5")
        val hash = digest.digest(qrContent.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }
}
