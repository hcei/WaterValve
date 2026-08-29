package com.hgu.watervalve.notification

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 通知内命名/重命名动作解析纯函数测试（plan/F4B）。
 *
 * 覆盖三类判定：空/空白输入 → CANCEL_ONLY（仅取消胶囊）；
 * 输入有效且不在库 → CREATE（saveNamedDevice）；输入有效且在库 → RENAME（updateCustomName）。
 */
class FluidCloudRenameActionTest {

    // ═══════════════════════════════════════════════════════════
    // 空/空白输入：仅取消胶囊（存在与否均不影响）
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `resolve null input is cancel only regardless of existence`() {
        assertEquals(FluidCloudRenameAction.CANCEL_ONLY, FluidCloudRenameAction.resolve(null, exists = false))
        assertEquals(FluidCloudRenameAction.CANCEL_ONLY, FluidCloudRenameAction.resolve(null, exists = true))
    }

    @Test
    fun `resolve empty input is cancel only`() {
        assertEquals(FluidCloudRenameAction.CANCEL_ONLY, FluidCloudRenameAction.resolve("", exists = false))
    }

    @Test
    fun `resolve blank input is cancel only`() {
        assertEquals(FluidCloudRenameAction.CANCEL_ONLY, FluidCloudRenameAction.resolve("   ", exists = false))
    }

    @Test
    fun `resolve blank input wins over existing device`() {
        assertEquals(FluidCloudRenameAction.CANCEL_ONLY, FluidCloudRenameAction.resolve(" \t ", exists = true))
    }

    // ═══════════════════════════════════════════════════════════
    // 有效输入：按在库与否分派
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `resolve valid input with absent device is create`() {
        assertEquals(FluidCloudRenameAction.CREATE, FluidCloudRenameAction.resolve("饮水机一号", exists = false))
    }

    @Test
    fun `resolve valid input with existing device is rename`() {
        assertEquals(FluidCloudRenameAction.RENAME, FluidCloudRenameAction.resolve("饮水机一号", exists = true))
    }

    @Test
    fun `resolve does not trim raw input`() {
        // trim 由调用方（Receiver）负责，resolve 只做空/空白判定：
        // 含非空白字符的原始输入按有效文本处理
        assertEquals(FluidCloudRenameAction.CREATE, FluidCloudRenameAction.resolve(" 饮水机一号 ", exists = false))
    }
}
