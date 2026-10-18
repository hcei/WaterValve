package com.hgu.watervalve.notification

/**
 * 流体云胶囊（ColorOS 16 / Android 16 Live Updates）文案纯函数集。
 *
 * 胶囊所有用户可见文案必须经由本 object 生成，禁止散落在调用方字符串，
 * 便于单测逐字符守护（见 FluidCloudTextsTest）。
 *
 * 文案规则（plan/F4A）：
 * - 新设备：折叠短文本「已绑定」，正文提示命名
 * - 已存在设备：折叠短文本「已绑定：{displayName}」，正文展示当前名称
 * - 命名/重命名提交后：标题「已绑定：{displayName}」，正文区分"新命名"与"重命名"
 */
object FluidCloudTexts {

    private const val FOLD_NEW_DEVICE = "已绑定"

    /**
     * 折叠态短文本（setShortCriticalText）。
     * 已存在设备且名称为空串/空白时回退「已绑定」，避免出现「已绑定：」尾随冒号。
     */
    fun foldText(displayName: String, isNewDevice: Boolean): String {
        if (isNewDevice) return FOLD_NEW_DEVICE
        if (displayName.isBlank()) return FOLD_NEW_DEVICE
        return "已绑定：$displayName"
    }

    /** 胶囊标题：扫码绑定完成 */
    fun title(): String = "设备已绑定"

    /** 胶囊正文：新设备引导命名，已存在设备展示当前名称 */
    fun body(displayName: String, isNewDevice: Boolean): String =
        if (isNewDevice) {
            "给设备起个名字，方便以后使用"
        } else {
            "当前名称：$displayName"
        }

    /** 命名/重命名提交后的胶囊标题 */
    fun namedTitle(displayName: String): String = "已绑定：$displayName"

    /** 命名/重命名提交后的胶囊正文：wasNewDevice 区分"首次命名"与"重命名" */
    fun namedBody(wasNewDevice: Boolean): String =
        if (wasNewDevice) {
            "设备名称已更新"
        } else {
            "设备已重命名"
        }

    // ── 临时设备"已连接"通知（TEMP 模式，无命名入口）──

    /** 临时设备通知折叠短文本 */
    fun tempConnectedFold(): String = "已连接"

    /** 临时设备通知标题 */
    fun tempConnectedTitle(): String = "设备已连接"

    /** 临时设备通知正文（展示设备名便于确认） */
    fun tempConnectedBody(displayName: String): String = displayName
}
