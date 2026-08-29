package com.hgu.watervalve.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 在线开阀设备序列号提取测试。
 */
class ValveControlRepositoryTest {

    @Test
    fun `extractDeviceSn parses sn from standard qr url`() {
        val qr = "https://ykt.hgu.edu.cn/uwc_webapp/#/?sn=10B7FB1322F5"
        assertEquals("10B7FB1322F5", ValveControlRepository.extractDeviceSn(qr))
    }

    @Test
    fun `extractDeviceSn stops at ampersand`() {
        val qr = "https://ykt.hgu.edu.cn/uwc_webapp/#/?sn=ABC123&extra=x"
        assertEquals("ABC123", ValveControlRepository.extractDeviceSn(qr))
    }

    @Test
    fun `extractDeviceSn returns null when sn missing`() {
        assertNull(ValveControlRepository.extractDeviceSn("https://ykt.hgu.edu.cn/uwc_webapp/#/"))
        assertNull(ValveControlRepository.extractDeviceSn(""))
        assertNull(ValveControlRepository.extractDeviceSn("plain-text-device"))
    }

    @Test
    fun `extractDeviceSn returns null when sn blank`() {
        assertNull(ValveControlRepository.extractDeviceSn("https://x/#/?sn=&a=1"))
    }
}
