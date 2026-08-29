package com.hgu.watervalve.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DeviceQr 纯函数单元测试：合法性校验 / 名称解析 / 设备 id 生成。
 *
 * 逻辑自 DeviceRepository 私有方法平移，本测试守护行为不变：
 * - 合法码 = 含 `ykt.hgu.edu.cn/uwc_webapp`（学校饮水机 SPA）或 `DEV-` 前缀
 * - 设备 id = md5(qrContent)，同一内容稳定
 */
class DeviceQrTest {

    // ═══════════════════════════════════════════════════════════
    // isValid：合法码
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `valid spa url`() {
        assertTrue(
            DeviceQr.isValid("https://ykt.hgu.edu.cn/uwc_webapp/index.html#/scan?deviceName=A")
        )
    }

    @Test
    fun `valid spa url case insensitive`() {
        assertTrue(DeviceQr.isValid("HTTPS://YKT.HGU.EDU.CN/UWC_WEBAPP/page"))
    }

    @Test
    fun `valid DEV prefix`() {
        assertTrue(DeviceQr.isValid("DEV-00123"))
    }

    @Test
    fun `valid dev prefix lowercase`() {
        assertTrue(DeviceQr.isValid("dev-00123"))
    }

    // ═══════════════════════════════════════════════════════════
    // isValid：非法码
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `invalid blank content`() {
        assertFalse(DeviceQr.isValid(""))
        assertFalse(DeviceQr.isValid("   "))
    }

    @Test
    fun `invalid random text`() {
        assertFalse(DeviceQr.isValid("hello world"))
        assertFalse(DeviceQr.isValid("https://example.com/page"))
    }

    @Test
    fun `invalid api path with underscore is not spa url`() {
        // uwc_web_app（API 后端，有下划线）≠ uwc_webapp（SPA 前端），不得误判
        assertFalse(DeviceQr.isValid("https://ykt.hgu.edu.cn/uwc_web_app/api/query"))
    }

    @Test
    fun `invalid spa path on other domain`() {
        // 域名必须是 ykt.hgu.edu.cn
        assertFalse(DeviceQr.isValid("https://evil.example.com/uwc_webapp/page"))
    }

    @Test
    fun `invalid dev-like prefix without dash`() {
        assertFalse(DeviceQr.isValid("DEVICE-00123"))
    }

    // ═══════════════════════════════════════════════════════════
    // extractName：名称解析
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `name from deviceName param`() {
        val qr = "https://ykt.hgu.edu.cn/uwc_webapp/scan?epId=1&deviceName=教学楼1号机"
        assertEquals("教学楼1号机", DeviceQr.extractName(qr))
    }

    @Test
    fun `deviceName param has priority over path segment`() {
        val qr = "https://ykt.hgu.edu.cn/uwc_webapp/device/DEV-00123?deviceName=水房2号"
        assertEquals("水房2号", DeviceQr.extractName(qr))
    }

    @Test
    fun `name from last path segment when no deviceName param`() {
        assertEquals(
            "DEV-00123",
            DeviceQr.extractName("https://ykt.hgu.edu.cn/uwc_webapp/device/DEV-00123"),
        )
    }

    @Test
    fun `path segment strips query string`() {
        assertEquals(
            "DEV-00123",
            DeviceQr.extractName("https://ykt.hgu.edu.cn/uwc_webapp/device/DEV-00123?x=1"),
        )
    }

    @Test
    fun `pure DEV id used as name`() {
        assertEquals("DEV-00123", DeviceQr.extractName("DEV-00123"))
    }

    @Test
    fun `fallback truncates long content with ellipsis`() {
        val long = "DEV-abcdefghijklmnopqrstuvwxyz0123456789" // 41 字符，末段 >= 30
        assertEquals("DEV-abcdefghijklmnop...", DeviceQr.extractName(long))
    }

    @Test
    fun `fallback for content without path separators`() {
        // 无 "/"、无 deviceName、末段超长 → 前 20 字符 + "..."
        val content = "ykt.hgu.edu.cn-uwc_webapp-abcdefghijklmnopqrst"
        assertEquals("ykt.hgu.edu.cn-uwc_w...", DeviceQr.extractName(content))
    }

    // ═══════════════════════════════════════════════════════════
    // idOf：设备 id 生成（md5）
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `idOf is stable for same content`() {
        assertEquals(DeviceQr.idOf("DEV-00123"), DeviceQr.idOf("DEV-00123"))
    }

    @Test
    fun `idOf matches known md5 vectors`() {
        assertEquals("098f6bcd4621d373cade4e832627b4f6", DeviceQr.idOf("test"))
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", DeviceQr.idOf(""))
    }

    @Test
    fun `idOf is 32 lowercase hex chars`() {
        val id = DeviceQr.idOf("https://ykt.hgu.edu.cn/uwc_webapp/device/DEV-00123")
        assertEquals(32, id.length)
        assertTrue(id.matches(Regex("[0-9a-f]{32}")))
    }

    @Test
    fun `idOf differs for different content`() {
        assertNotEquals(DeviceQr.idOf("DEV-00123"), DeviceQr.idOf("DEV-00124"))
    }
}
