package com.hgu.watervalve.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [applyDragReorder] 纯函数单元测试：上移 / 下移 / 跨多位 / 相同位置 / 越界 / 空表。
 */
class DeviceDragSortTest {

    // ═══════════════════════════════════════════════════════════
    // 正常重排
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `move down by one`() {
        assertEquals(
            listOf("b", "a", "c"),
            applyDragReorder(listOf("a", "b", "c"), 0, 1),
        )
    }

    @Test
    fun `move up by one`() {
        assertEquals(
            listOf("a", "c", "b"),
            applyDragReorder(listOf("a", "b", "c"), 2, 1),
        )
    }

    @Test
    fun `move down across multiple positions`() {
        // 首位拖到中间偏后，中间元素整体前移
        assertEquals(
            listOf("b", "c", "d", "a", "e"),
            applyDragReorder(listOf("a", "b", "c", "d", "e"), 0, 3),
        )
    }

    @Test
    fun `move up across multiple positions`() {
        // 末位拖到第 2 位，中间元素整体后移
        assertEquals(
            listOf("a", "e", "b", "c", "d"),
            applyDragReorder(listOf("a", "b", "c", "d", "e"), 4, 1),
        )
    }

    @Test
    fun `move within middle swaps neighbors`() {
        assertEquals(
            listOf("a", "c", "b", "d"),
            applyDragReorder(listOf("a", "b", "c", "d"), 1, 2),
        )
    }

    // ═══════════════════════════════════════════════════════════
    // 边界：相同位置 / 越界 / 空表 / 单元素
    // ═══════════════════════════════════════════════════════════

    @Test
    fun `same position returns original order`() {
        val ids = listOf("a", "b", "c")
        assertEquals(ids, applyDragReorder(ids, 0, 0))
        assertEquals(ids, applyDragReorder(ids, 1, 1))
        assertEquals(ids, applyDragReorder(ids, 2, 2))
    }

    @Test
    fun `out of range from index returns original order`() {
        val ids = listOf("a", "b", "c")
        assertEquals(ids, applyDragReorder(ids, -1, 0))
        assertEquals(ids, applyDragReorder(ids, -5, 2))
        assertEquals(ids, applyDragReorder(ids, 3, 0))
        assertEquals(ids, applyDragReorder(ids, 100, 1))
    }

    @Test
    fun `out of range to index returns original order`() {
        val ids = listOf("a", "b", "c")
        assertEquals(ids, applyDragReorder(ids, 0, -1))
        assertEquals(ids, applyDragReorder(ids, 2, -3))
        assertEquals(ids, applyDragReorder(ids, 0, 3))
        assertEquals(ids, applyDragReorder(ids, 1, 100))
    }

    @Test
    fun `empty list returns original`() {
        assertEquals(emptyList<String>(), applyDragReorder(emptyList(), 0, 1))
        assertEquals(emptyList<String>(), applyDragReorder(emptyList(), 0, 0))
    }

    @Test
    fun `single element unchanged`() {
        assertEquals(listOf("a"), applyDragReorder(listOf("a"), 0, 0))
    }

    @Test
    fun `original list is not mutated`() {
        val ids = listOf("a", "b", "c")
        applyDragReorder(ids, 0, 2)
        assertEquals(listOf("a", "b", "c"), ids)
    }
}
