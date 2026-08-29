package com.hgu.watervalve.util

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Constants 关键 URL 常量基线测试。
 *
 * 守护项目高频事故点（见 AGENTS.md 关键规则）：
 * - SPA 前端路径 `uwc_webapp/`（无下划线）
 * - API 后端路径 `uwc_web_app/`（有下划线）
 * - 服务地址必须为 https
 */
class ConstantsTest {

    // ═══════════════════════════════════════════════════════════
    // SPA 前端路径：uwc_webapp（无下划线）
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `SPA_URL contains uwc_webapp without underscore`() {
        assertTrue(Constants.SPA_URL.contains("uwc_webapp"))
    }

    @Test
    fun `H5_OPEN_VALVE contains uwc_webapp without underscore`() {
        assertTrue(Constants.H5_OPEN_VALVE.contains("uwc_webapp"))
    }

    @Test
    fun `H5_DEVICE_LIST contains uwc_webapp without underscore`() {
        assertTrue(Constants.H5_DEVICE_LIST.contains("uwc_webapp"))
    }

    // ═══════════════════════════════════════════════════════════
    // API 后端路径：uwc_web_app（有下划线）
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `CAS_SERVICE_URL contains uwc_web_app with underscore`() {
        assertTrue(Constants.CAS_SERVICE_URL.contains("uwc_web_app"))
    }

    @Test
    fun `CAS_LOGIN_URL contains uwc_web_app with underscore`() {
        assertTrue(Constants.CAS_LOGIN_URL.contains("uwc_web_app"))
    }

    // ═══════════════════════════════════════════════════════════
    // 服务地址必须为 https
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `BASE_URL starts with https`() {
        assertTrue(Constants.BASE_URL.startsWith("https://"))
    }

    @Test
    fun `SYNC_SERVER_URL starts with https`() {
        assertTrue(Constants.SYNC_SERVER_URL.startsWith("https://"))
    }
}
