package com.hgu.watervalve.notification

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.hgu.watervalve.data.camera.QrScanResult
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.repository.DeviceRepository
import com.hgu.watervalve.data.repository.DeviceSyncRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 流体云胶囊通知内动作接收器（plan/F4B）。
 *
 * 承接胶囊两个 Action 按钮（Manifest 注册，exported=false，仅应用自身触发）：
 * - 命名/重命名（[ACTION_RENAME]）：读取 RemoteInput 提交文本 → 按设备是否在库
 *   分派入库（saveNamedDevice，与 HomeViewModel.confirmNaming 同参：format=0、
 *   "QR_CODE"）/ 改名（updateCustomName）→ 云端推送（userId 为空跳过，与
 *   HomeViewModel.pushToCloud 行为一致）→ 胶囊文案反馈（updateNamed，其内部
 *   2s 后自动取消）
 * - 忽略（[ACTION_DISMISS]）：仅取消胶囊，不动数据
 *
 * 线程与生命周期：RENAME 走 [goAsync] + IO 协程（Room/DataStore/网络均为挂起
 * 调用），finally 中 [android.content.BroadcastReceiver.PendingResult.finish]
 * 收尾；异常全吞（Log.w 记录），Receiver 全程不崩。
 *
 * 动作类型分派由纯函数 [FluidCloudRenameAction.resolve] 完成（单测见
 * FluidCloudRenameActionTest）。
 */
@AndroidEntryPoint
class FluidCloudActionReceiver : BroadcastReceiver() {

    @Inject lateinit var deviceRepository: DeviceRepository
    @Inject lateinit var deviceSyncRepository: DeviceSyncRepository
    @Inject lateinit var sessionManager: SessionManager
    @Inject lateinit var notifier: FluidCloudNotifier

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_DISMISS -> notifier.cancel()
            ACTION_RENAME -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        handleRename(intent)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "通知内命名处理失败: ${e.message}")
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    /** 命名/重命名主流程（IO 协程内执行） */
    private suspend fun handleRename(intent: Intent) {
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
        val qrContent = intent.getStringExtra(EXTRA_QR_CONTENT)
        if (deviceId.isNullOrBlank() || qrContent.isNullOrBlank()) {
            // extras 缺失（理论不可达）：保守只取消胶囊，不落库不推送
            notifier.cancel()
            return
        }

        val input = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(EXTRA_DEVICE_NAME)?.toString()?.trim()

        // 存在性以入库实时查询为准（不信任胶囊附带的 extra_is_new 标记）
        val exists = deviceRepository.getById(deviceId) != null

        val action = FluidCloudRenameAction.resolve(input, exists)
        val name = when (action) {
            FluidCloudRenameAction.CANCEL_ONLY -> {
                // 空输入：只取消胶囊，不改任何数据
                notifier.cancel()
                return
            }
            // resolve 通过即 input 必非空，elvis 仅为编译器兜底
            FluidCloudRenameAction.CREATE -> input ?: return
            FluidCloudRenameAction.RENAME -> input ?: return
        }
        // wasNewDevice 判定：入库路径 true，改名路径 false
        val wasNewDevice = action == FluidCloudRenameAction.CREATE

        if (wasNewDevice) {
            deviceRepository.saveNamedDevice(
                QrScanResult(content = qrContent, format = 0, formatName = "QR_CODE"),
                name,
            )
        } else {
            deviceRepository.updateCustomName(deviceId, name)
        }

        // 云同步：标记脏标记并串行读取 Room 最新列表推送云端
        val userId = sessionManager.userId.first()
        if (!userId.isNullOrBlank()) {
            val studentId = sessionManager.resolveStudentId()
            deviceSyncRepository.markDirtyAndPush(userId, studentId)
        }

        // 胶囊内已完成命名 → 清除待重命名引导（v1.1.14 起 DataStore 持久化），
        // 用户返回主页时不再重复弹重命名对话框
        sessionManager.clearPendingRename()

        notifier.updateNamed(name, wasNewDevice)
    }

    companion object {
        const val TAG = "FluidCloudActionReceiver"

        const val ACTION_RENAME = "com.hgu.watervalve.action.FLUID_CLOUD_RENAME"
        const val ACTION_DISMISS = "com.hgu.watervalve.action.FLUID_CLOUD_DISMISS"

        /** RemoteInput 结果键（与 Notifier 侧 RemoteInput.Builder 同键） */
        const val EXTRA_DEVICE_NAME = "extra_device_name"
        const val EXTRA_DEVICE_ID = "extra_device_id"
        const val EXTRA_QR_CONTENT = "extra_qr_content"
        const val EXTRA_IS_NEW = "extra_is_new"
    }
}
