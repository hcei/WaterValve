package com.hgu.watervalve.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationManagerCompat
import com.hgu.watervalve.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 流体云胶囊通知器（ColorOS 16 / Android 16 Live Updates，plan/F4A）。
 *
 * 职责：扫码绑定后发送/更新/取消单条 Live Update 胶囊（固定 id，重复发送覆盖同一条）。
 * 三要素：ProgressStyle（不确定进度）+ setOngoing(true) + setShortCriticalText。
 *
 * 边界：
 * - 仅基础设施，不在本模块触发（F4C 才挂接扫码流程）；开关读取也在 F4C 调用方完成。
 * - 所有 API 36 引用都包在 SDK_INT >= 36 分支内（[buildNotification] 标注
 *   [RequiresApi]），旧系统不会加载新类。
 * - 任何公共方法不向调用方抛异常（SecurityException 等一律吞掉记日志）；
 *   CancellationException 例外，保持协程取消语义透传（沿用 M2 约定）。
 * - androidx.core 1.15.0 的 NotificationCompat 不识别 ProgressStyle，
 *   故 SDK>=36 分支直接用框架 [Notification.Builder] 构建，保证样式真实生效。
 *
 * @property context 应用上下文（Hilt 注入）
 */
@Singleton
class FluidCloudNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    companion object {
        const val TAG = "FluidCloudNotifier"
        const val NOTIFICATION_ID = 2101
        const val CHANNEL_ID = "fluid_cloud_channel"

        /** 绑定胶囊默认存活时长：60s 后自动取消 */
        private const val TIMEOUT_POST_MS = 60_000L

        /** 命名/重命名反馈胶囊存活时长：2s 后自动取消 */
        private const val TIMEOUT_NAMED_MS = 2_000L

        /** 通知内命名按钮的 PendingIntent requestCode（plan/F4B 固定 2101，同通知 id） */
        private const val RENAME_REQUEST_CODE = 2101

        /** 通知内忽略按钮的 PendingIntent requestCode（与命名按钮区分） */
        private const val DISMISS_REQUEST_CODE = 2102

        // 按钮文案为胶囊用户可见文案，本应入 FluidCloudTexts；
        // F4B 白名单不含该文件，按模块规范内联于此（避免越权改白名单外文件）
        private const val RENAME_NEW_DEVICE_LABEL = "命名设备"
        private const val RENAME_EXISTING_LABEL = "重命名设备"
        private const val DISMISS_BUTTON_LABEL = "忽略"
        private const val REMOTE_INPUT_LABEL = "设备名称"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timeoutJob: Job? = null

    /** 当前胶囊是否已发出（updateNamed 的前置条件） */
    private var posted = false

    /** 当前绑定中的设备，供后续命名/更新流程（F4B）使用 */
    private var currentDeviceId: String? = null
    private var currentQrContent: String? = null

    /**
     * 发送"设备已绑定"胶囊。
     *
     * 前置任一不满足即静默返回 false：SDK < 36 / 通知权限未授权 /
     * [NotificationManager.canPostPromotedNotifications] 为 false。
     *
     * @param deviceId 设备 ID（存入成员变量供 F4B 后续流程使用）
     * @param qrContent 扫码原始内容（同上）
     * @param displayName 设备显示名
     * @param isNewDevice 是否首次绑定的设备（决定文案分支）
     * @return 胶囊是否成功发出
     */
    suspend fun postBinding(
        deviceId: String,
        qrContent: String,
        displayName: String,
        isNewDevice: Boolean,
    ): Boolean {
        try {
            ensureChannel()

            // 前置检查 1：Live Updates（ProgressStyle）需要 Android 16（API 36）
            if (Build.VERSION.SDK_INT < 36) return false

            // 前置检查 2：通知总开关（用户关闭了本应用通知）
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false

            // 前置检查 3：系统是否允许常驻进展类通知（API 36，ColorOS 流体云入口）
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!notificationManager.canPostPromotedNotifications()) return false

            currentDeviceId = deviceId
            currentQrContent = qrContent

            val notification = buildNotification(
                title = FluidCloudTexts.title(),
                body = FluidCloudTexts.body(displayName, isNewDevice),
                foldText = FluidCloudTexts.foldText(displayName, isNewDevice),
                isNewDevice = isNewDevice,
                deviceId = deviceId,
                qrContent = qrContent,
            )

            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)

            posted = true
            scheduleTimeout(TIMEOUT_POST_MS)
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "发送绑定胶囊失败: ${e.message}")
            return false
        }
    }

    /**
     * 命名/重命名提交后更新同一条胶囊：标题换成已命名形式，2s 后自动取消。
     * 仅在 SDK>=36 且胶囊已发出的前提下生效。
     */
    fun updateNamed(displayName: String, wasNewDevice: Boolean) {
        try {
            if (Build.VERSION.SDK_INT < 36) return
            if (!posted) return

            val notification = buildNotification(
                title = FluidCloudTexts.namedTitle(displayName),
                body = FluidCloudTexts.namedBody(wasNewDevice),
                foldText = FluidCloudTexts.foldText(displayName, isNewDevice = false),
                isNewDevice = wasNewDevice,
                deviceId = currentDeviceId,
                qrContent = currentQrContent,
            )

            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)

            scheduleTimeout(TIMEOUT_NAMED_MS)
        } catch (e: Exception) {
            Log.w(TAG, "更新命名胶囊失败: ${e.message}")
        }
    }

    /** 取消胶囊并重置超时计时 */
    fun cancel() {
        timeoutJob?.cancel()
        timeoutJob = null
        posted = false
        try {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        } catch (e: Exception) {
            Log.w(TAG, "取消绑定胶囊失败: ${e.message}")
        }
    }

    /**
     * 流体云诊断（v1.1.6-beta 临时排查入口）：逐项检查胶囊显示的每个前置条件，
     * 最后发送一条测试胶囊，返回人读结果文本供诊断对话框直接展示。
     */
    suspend fun runSelfDiagnostics(): String {
        val lines = mutableListOf<String>()
        lines += "① 系统版本：Android SDK ${Build.VERSION.SDK_INT}" +
            if (Build.VERSION.SDK_INT >= 36) "（Android 16，满足）" else "（低于 36，本机不会出现流体云）"

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notifEnabled = try {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (e: Exception) {
            Log.w(TAG, "诊断: 通知权限查询失败 ${e.message}")
            false
        }
        lines += "② 通知权限：${if (notifEnabled) "已允许" else "未允许（设置→应用→小河滴答→通知，设为允许）"}"

        if (Build.VERSION.SDK_INT >= 36) {
            val promoted = try {
                nm.canPostPromotedNotifications()
            } catch (e: Throwable) {
                Log.w(TAG, "诊断: 实时更新查询异常 ${e.message}")
                lines += "②b 实时更新查询异常：${e.message}"
                false
            }
            lines += "③ 实时更新（Live updates）许可：${if (promoted) "已允许" else "未允许——胶囊不显示的最常见原因，去 系统设置→通知→小河滴答 找「实时更新/流体云」开关打开"}"
        }

        val testSent = try {
            postBinding(
                deviceId = "diagnostic-test",
                qrContent = "",
                displayName = "诊断测试",
                isNewDevice = true,
            )
        } catch (e: Exception) {
            Log.w(TAG, "诊断: 测试胶囊异常 ${e.message}")
            false
        }
        lines += "④ 发送测试胶囊：${if (testSent) "已发出——看状态栏/通知中心是否出现胶囊或通知" else "失败（原因见上方未通过项）"}"

        return lines.joinToString("\n")
    }

    /** 重排超时协程：先取消旧计时，到点自动 [cancel] */
    private fun scheduleTimeout(delayMillis: Long) {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(delayMillis)
            cancel()
        }
    }

    /** 通知渠道不存在则创建（同 UpdateCheckWorker 模式，IMPORTANCE_LOW 静默展示） */
    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "设备绑定动态",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "扫码绑定设备的流体云动态"
            }
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    /**
     * 构建胶囊通知（仅 SDK>=36 路径调用）。
     * 用框架 Builder 而非 NotificationCompat：core 1.15.0 不识别 ProgressStyle。
     *
     * 附带两个 Action 按钮（plan/F4B，命名在前）：命名/重命名（RemoteInput 文本
     * 输入，提交后由 [FluidCloudActionReceiver] 入库/改名/云同步）+ 忽略（仅取消）。
     */
    @RequiresApi(36)
    private fun buildNotification(
        title: String,
        body: String,
        foldText: String,
        isNewDevice: Boolean,
        deviceId: String?,
        qrContent: String?,
    ): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(pendingIntent)
            .setStyle(Notification.ProgressStyle().setProgressIndeterminate(true))
            .setShortCriticalText(foldText)
            .addAction(buildRenameAction(deviceId, qrContent, isNewDevice))
            .addAction(buildDismissAction())
            .build()
    }

    /**
     * 命名/重命名按钮：RemoteInput 文本输入，提交后由 [FluidCloudActionReceiver]
     * 处理。携带 RemoteInput 结果的 PendingIntent 必须 FLAG_MUTABLE（系统需回填输入）。
     */
    private fun buildRenameAction(
        deviceId: String?,
        qrContent: String?,
        isNewDevice: Boolean,
    ): Notification.Action {
        val remoteInput = RemoteInput.Builder(FluidCloudActionReceiver.EXTRA_DEVICE_NAME)
            .setLabel(REMOTE_INPUT_LABEL)
            .build()

        val renameIntent = Intent(context, FluidCloudActionReceiver::class.java).apply {
            action = FluidCloudActionReceiver.ACTION_RENAME
            putExtra(FluidCloudActionReceiver.EXTRA_DEVICE_ID, deviceId)
            putExtra(FluidCloudActionReceiver.EXTRA_QR_CONTENT, qrContent)
            putExtra(FluidCloudActionReceiver.EXTRA_IS_NEW, isNewDevice)
        }
        val renamePendingIntent = PendingIntent.getBroadcast(
            context,
            RENAME_REQUEST_CODE,
            renameIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return Notification.Action
            .Builder(null as Icon?, renameButtonLabel(isNewDevice), renamePendingIntent)
            .addRemoteInput(remoteInput)
            .build()
    }

    /** 忽略按钮：通知 Receiver 取消胶囊，无结果回填，FLAG_IMMUTABLE 即可 */
    private fun buildDismissAction(): Notification.Action {
        val dismissIntent = Intent(context, FluidCloudActionReceiver::class.java).apply {
            action = FluidCloudActionReceiver.ACTION_DISMISS
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            DISMISS_REQUEST_CODE,
            dismissIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return Notification.Action
            .Builder(null as Icon?, DISMISS_BUTTON_LABEL, dismissPendingIntent)
            .build()
    }

    /** 命名按钮文案：新设备「命名设备」/ 已在库「重命名设备」 */
    private fun renameButtonLabel(isNewDevice: Boolean) =
        if (isNewDevice) RENAME_NEW_DEVICE_LABEL else RENAME_EXISTING_LABEL
}
