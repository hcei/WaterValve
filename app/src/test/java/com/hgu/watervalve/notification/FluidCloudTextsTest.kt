package com.hgu.watervalve.notification

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 流体云胶囊文案纯函数测试（plan/F4A）。
 *
 * 逐字符断言新设备/已存在/命名后三类文案；
 * 含 displayName 空串边界：foldText 已存在分支空名不得出现「已绑定：」尾随冒号。
 */
class FluidCloudTextsTest {

    // ═══════════════════════════════════════════════════════════
    // foldText：折叠态短文本（setShortCriticalText）
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `foldText new device is plain bound without name`() {
        assertEquals("已绑定", FluidCloudTexts.foldText("饮水机一号", isNewDevice = true))
    }

    @Test
    fun `foldText existing device includes display name`() {
        assertEquals("已绑定：饮水机一号", FluidCloudTexts.foldText("饮水机一号", isNewDevice = false))
    }

    @Test
    fun `foldText existing device with empty name falls back to plain bound`() {
        assertEquals("已绑定", FluidCloudTexts.foldText("", isNewDevice = false))
    }

    @Test
    fun `foldText existing device with blank name falls back to plain bound`() {
        assertEquals("已绑定", FluidCloudTexts.foldText("   ", isNewDevice = false))
    }

    @Test
    fun `foldText new device with empty name is plain bound`() {
        assertEquals("已绑定", FluidCloudTexts.foldText("", isNewDevice = true))
    }

    // ═══════════════════════════════════════════════════════════
    // title / body：绑定完成胶囊
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `title is constant`() {
        assertEquals("设备已绑定", FluidCloudTexts.title())
    }

    @Test
    fun `body new device prompts naming`() {
        assertEquals("给设备起个名字，方便以后使用", FluidCloudTexts.body("饮水机一号", isNewDevice = true))
    }

    @Test
    fun `body existing device shows current name`() {
        assertEquals("当前名称：饮水机一号", FluidCloudTexts.body("饮水机一号", isNewDevice = false))
    }

    // ═══════════════════════════════════════════════════════════
    // namedTitle / namedBody：命名提交后的反馈胶囊
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `namedTitle includes display name`() {
        assertEquals("已绑定：饮水机一号", FluidCloudTexts.namedTitle("饮水机一号"))
    }

    @Test
    fun `namedBody for new device says name updated`() {
        assertEquals("设备名称已更新", FluidCloudTexts.namedBody(wasNewDevice = true))
    }

    @Test
    fun `namedBody for existing device says renamed`() {
        assertEquals("设备已重命名", FluidCloudTexts.namedBody(wasNewDevice = false))
    }
}
