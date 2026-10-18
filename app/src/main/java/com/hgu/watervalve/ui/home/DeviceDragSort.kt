package com.hgu.watervalve.ui.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hgu.watervalve.domain.model.Device

/**
 * 收藏设备拖拽排序的工具集。
 *
 * 排序原理：`DeviceDao.observeAll` 固定 `ORDER BY isFavorite DESC, displayOrder ASC`——
 * 收藏设备天然置顶、组内按 displayOrder 升序。拖拽只需在 UI 层即时重排预览，
 * 松手时把最终顺序交 [DeviceRepository.updateFavoriteOrder] 重写收藏区 displayOrder，
 * 列表 Flow 与桌面 Widget 自动刷新。
 */

/**
 * 纯函数：把 [ids] 中 fromIndex 位置的元素移动到 toIndex 位置（中间元素依次让位）。
 *
 * 边界约定：空表 / fromIndex == toIndex / 任一下标越界时原样返回原列表。
 *
 * @param ids 设备 id 列表（收藏设备顺序）
 * @param fromIndex 被拖元素当前位置
 * @param toIndex 目标位置
 * @return 重排后的列表；边界情形原样返回
 */
fun applyDragReorder(ids: List<String>, fromIndex: Int, toIndex: Int): List<String> {
    if (ids.isEmpty() || fromIndex == toIndex) return ids
    if (fromIndex !in ids.indices || toIndex !in ids.indices) return ids
    val result = ids.toMutableList()
    result.add(toIndex, result.removeAt(fromIndex))
    return result
}

/**
 * 长按拖拽排序的 UI 状态（仅 HomeScreen 使用，remember 保持跨重组）。
 *
 * 拖拽期间用 [previewDevices] 本地即时重排预览（Room 尚未落库），松手时由 [endDrag]
 * 交出最终顺序供落库 + 云同步。手势回调存在闭包过期问题：pointerInput 块不会随重组
 * 重启，因此回调内只读本状态对象（引用稳定）与 Compose 状态，不读快照值。
 */
internal class DeviceDragState {

    /** 最新设备列表，由 HomeScreen 每次重组时同步（非 Compose 状态，不触发重组） */
    var currentDevices: List<Device> = emptyList()

    /** 正在拖拽的设备 id；null = 未在拖拽 */
    var draggingId: String? by mutableStateOf(null)
        private set

    /** 被拖卡片相对其布局位置的 Y 偏移（px），仅绘制层使用 */
    var dragOffsetY: Float by mutableStateOf(0f)
        private set

    /**
     * 拖拽中的本地预览列表（收藏子序列即时重排，非收藏不动）。
     * 松手落库后由 HomeScreen 在 Room 回流一致时清除。
     */
    var previewDevices: List<Device>? by mutableStateOf(null)
        private set

    val isDragging: Boolean get() = draggingId != null

    /** 长按开始：记录拖拽目标并以当前显示顺序建立本地预览 */
    fun startDrag(deviceId: String) {
        draggingId = deviceId
        dragOffsetY = 0f
        // 上次拖拽的预览若尚未被 Room 回流清除（落库在途），以其为基底，避免顺序回跳
        previewDevices = previewDevices ?: currentDevices
    }

    /** Room 回流后由 HomeScreen 调用：非拖拽状态下清除本地预览，回显 Room 数据 */
    fun clearPreview() {
        if (draggingId == null) previewDevices = null
    }

    /**
     * 处理一次拖拽位移：累计偏移；被拖卡片中心越过相邻收藏卡片中点时交换位置。
     *
     * 交换后按相邻卡片高度 + 项间距补偿 [dragOffsetY]，保持卡片贴手不跳动。
     * 布局一致性守卫：仅当 LazyColumn 布局已反映当前预览顺序（被拖项的相邻可见项
     * 就是目标交换项）时才交换，防止同一帧内多次位移读到旧布局导致来回震荡。
     *
     * 限制：不做拖到列表边缘的自动滚动（设备数量少，一屏内可完成排序）。
     */
    fun onDragDelta(deltaY: Float, listState: LazyListState) {
        val dragId = draggingId ?: return
        dragOffsetY += deltaY

        val current = previewDevices ?: return
        val favoriteIds = current.filter { it.isFavorite }.map { it.id }
        val favIndex = favoriteIds.indexOf(dragId)
        if (favIndex == -1) return // 仅收藏卡片可拖拽，理论不发生

        val layoutInfo = listState.layoutInfo
        val visible = layoutInfo.visibleItemsInfo.sortedBy { it.offset }
        val draggedIndex = visible.indexOfFirst { it.key == dragId }
        if (draggedIndex == -1) return
        val dragged = visible[draggedIndex]
        val draggedCenter = dragged.offset + dragged.size / 2f + dragOffsetY
        val spacing = layoutInfo.mainAxisItemSpacing.toFloat()

        // 与上方相邻收藏卡片交换
        if (favIndex > 0) {
            val aboveId = favoriteIds[favIndex - 1]
            val above = visible.firstOrNull { it.key == aboveId }
            val layoutConsistent = draggedIndex > 0 && visible[draggedIndex - 1].key == aboveId
            if (above != null && layoutConsistent && draggedCenter < above.offset + above.size / 2f) {
                swapPreview(current, favoriteIds, favIndex, favIndex - 1)
                dragOffsetY += above.size + spacing
                return
            }
        }

        // 与下方相邻收藏卡片交换
        if (favIndex < favoriteIds.size - 1) {
            val belowId = favoriteIds[favIndex + 1]
            val below = visible.firstOrNull { it.key == belowId }
            val layoutConsistent = draggedIndex < visible.lastIndex &&
                visible[draggedIndex + 1].key == belowId
            if (below != null && layoutConsistent && draggedCenter > below.offset + below.size / 2f) {
                swapPreview(current, favoriteIds, favIndex, favIndex + 1)
                dragOffsetY -= below.size + spacing
            }
        }
    }

    /** 按新收藏顺序重建预览列表：仅重排收藏子序列，非收藏设备位置不动 */
    private fun swapPreview(current: List<Device>, favoriteIds: List<String>, from: Int, to: Int) {
        val newIds = applyDragReorder(favoriteIds, from, to)
        val byId = current.associateBy { it.id }
        val newFavorites = newIds.mapNotNull { byId[it] }
        var favSlot = 0
        previewDevices = current.map { device ->
            if (device.isFavorite) newFavorites[favSlot++] else device
        }
    }

    /**
     * 结束拖拽（松手或取消）。
     *
     * @return 顺序有变化时返回最终收藏顺序（供 updateFavoriteOrder 落库 + 云同步），
     *         此时保留预览等待 Room 回流；顺序未变或未在拖拽时返回 null 并立即清除预览
     */
    fun endDrag(): List<String>? {
        if (draggingId == null) return null
        draggingId = null
        dragOffsetY = 0f
        val preview = previewDevices ?: return null
        val finalIds = preview.filter { it.isFavorite }.map { it.id }
        val originalIds = currentDevices.filter { it.isFavorite }.map { it.id }
        return if (finalIds == originalIds) {
            previewDevices = null // 顺序未变：直接回退显示 Room 数据
            null
        } else {
            finalIds
        }
    }
}
