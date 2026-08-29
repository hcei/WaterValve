package com.hgu.watervalve.notification

/**
 * 流体云胶囊"通知内命名/重命名"动作解析（plan/F4B）。
 *
 * 纯函数，独立可测（见 FluidCloudRenameActionTest）：输入 = 用户在通知
 * RemoteInput 中提交的文本；exists = 设备当前是否在库（Receiver 侧以
 * DeviceRepository.getById 实时查询为准，不信任胶囊附带的标记）。
 *
 * 判定规则：
 * - 输入为 null / 空串 / 空白 → [CANCEL_ONLY]：仅取消胶囊，不动任何数据
 * - 输入有效且设备在库 → [RENAME]：走 updateCustomName 改名
 * - 输入有效且设备不在库 → [CREATE]：走 saveNamedDevice 入库
 */
enum class FluidCloudRenameAction {

    /** 仅取消胶囊，不改数据 */
    CANCEL_ONLY,

    /** 设备不在库：以提交的名称入库 */
    CREATE,

    /** 设备已在库：改名为提交的名称 */
    RENAME;

    companion object {

        /**
         * 解析通知内提交动作。
         *
         * @param input 用户提交的名称文本（调用方应先 trim；本函数不做 trim，
         *        只做空/空白判定）
         * @param exists 设备是否已在库
         */
        fun resolve(input: String?, exists: Boolean): FluidCloudRenameAction = when {
            input.isNullOrBlank() -> CANCEL_ONLY
            exists -> RENAME
            else -> CREATE
        }
    }
}
