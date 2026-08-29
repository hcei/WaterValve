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
import androidx.core.app.NotificationCompat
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

    /** 已发出通知的形态：true=流体云胶囊（实时更新许可已开），false=普通通知降级 */
    private var postedAsPromoted = false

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

            // 前置检查 1：Android 16 以下不发送（保持"旧系统零打扰"设计）
            if (Build.VERSION.SDK_INT < 36) return false

            // 前置检查 2：通知总开关（用户关闭了本应用通知）
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false

            // 前置检查 3：实时更新许可。ColorOS 16 对第三方 App 默认不授予且应用通知页无开关——
            // 此时不再静默，降级为普通进度通知（命名/忽略按钮照用），许可日后放开自动升级回胶囊
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val promotedAllowed = try {
                notificationManager.canPostPromotedNotifications()
            } catch (e: Throwable) {
                Log.w(TAG, "实时更新许可查询失败: ${e.message}")
                false
            }

            currentDeviceId = deviceId
            currentQrContent = qrContent
            postedAsPromoted = promotedAllowed

            val notification = if (promotedAllowed) {
                buildNotification(
                    title = FluidCloudTexts.title(),
                    body = FluidCloudTexts.body(displayName, isNewDevice),
                    foldText = FluidCloudTexts.foldText(displayName, isNewDevice),
                    isNewDevice = isNewDevice,
                    deviceId = deviceId,
                    qrContent = qrContent,
                )
            } else {
                buildFallbackNotification(
                    title = FluidCloudTexts.title(),
                    body = FluidCloudTexts.foldText(displayName, isNewDevice),
                    isNewDevice = isNewDevice,
                    deviceId = deviceId,
                    qrContent = qrContent,
                )
            }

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
     * 命名/重命名提交后更新同一条通知：标题换成已命名形式，2s 后自动取消。
     * 按 [postedAsPromoted] 保持原形态（胶囊/普通通知）。
     */
    fun updateNamed(displayName: String, wasNewDevice: Boolean) {
        try {
            if (Build.VERSION.SDK_INT < 36) return
            if (!posted) return

            val notification = if (postedAsPromoted) {
                buildNotification(
                    title = FluidCloudTexts.namedTitle(displayName),
                    body = FluidCloudTexts.namedBody(wasNewDevice),
                    foldText = FluidCloudTexts.foldText(displayName, isNewDevice = false),
                    isNewDevice = wasNewDevice,
                    deviceId = currentDeviceId,
                    qrContent = currentQrContent,
                )
            } else {
                buildFallbackNotification(
                    title = FluidCloudTexts.namedTitle(displayName),
                    body = FluidCloudTexts.namedBody(wasNewDevice),
                    isNewDevice = wasNewDevice,
                    deviceId = currentDeviceId,
                    qrContent = currentQrContent,
                )
            }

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
            lines += if (promoted) {
                "③ 实时更新（Live updates）许可：已允许（可用流体云胶囊形态）"
            } else {
                "③ 实时更新（Live updates）许可：未允许——本机将显示普通通知（命名功能照常）。开胶囊形态：设置→通知与控制中心→流体云 中查找小河滴答；或点下方「打开实时更新设置」按钮"
            }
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
        lines += "④ 发送测试通知：${
            if (testSent) {
                "已发出（当前形态：" + if (postedAsPromoted) "流体云胶囊" else "普通通知" + "）——看状态栏/通知中心"
            } else {
                "失败（原因见上方未通过项）"
            }
        }"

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

        return Notification.Action
            .Builder(null as Icon?, renameButtonLabel(isNewDevice), renamePendingIntent(deviceId, qrContent, isNewDevice))
            .addRemoteInput(remoteInput)
            .build()
    }

    /** 忽略按钮：通知 Receiver 取消胶囊，无结果回填，FLAG_IMMUTABLE 即可 */
    private fun buildDismissAction(): Notification.Action {
        return Notification.Action
            .Builder(null as Icon?, DISMISS_BUTTON_LABEL, dismissPendingIntent())
            .build()
    }

    /** 命名按钮的 PendingIntent（框架版与 compat 版 action 共用；RemoteInput 必须 FLAG_MUTABLE） */
    private fun renamePendingIntent(deviceId: String?, qrContent: String?, isNewDevice: Boolean): PendingIntent {
        val renameIntent = Intent(context, FluidCloudActionReceiver::class.java).apply {
            action = FluidCloudActionReceiver.ACTION_RENAME
            putExtra(FluidCloudActionReceiver.EXTRA_DEVICE_ID, deviceId)
            putExtra(FluidCloudActionReceiver.EXTRA_QR_CONTENT, qrContent)
            putExtra(FluidCloudActionReceiver.EXTRA_IS_NEW, isNewDevice)
        }
        return PendingIntent.getBroadcast(
            context,
            RENAME_REQUEST_CODE,
            renameIntent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** 忽略按钮的 PendingIntent */
    private fun dismissPendingIntent(): PendingIntent {
        val dismissIntent = Intent(context, FluidCloudActionReceiver::class.java).apply {
            action = FluidCloudActionReceiver.ACTION_DISMISS
        }
        return PendingIntent.getBroadcast(
            context,
            DISMISS_REQUEST_CODE,
            dismissIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /**
     * 普通通知降级版（实时更新许可未开时）：全版本安全的 NotificationCompat 构建，
     * 不引用任何 API 36 类；命名/忽略按钮与胶囊版完全同参。
     */
    private fun buildFallbackNotification(
        title: String,
        body: String,
        isNewDevice: Boolean,
        deviceId: String?,
        qrContent: String?,
    ): Notification {
        val contentIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val remoteInput = androidx.core.app.RemoteInput.Builder(FluidCloudActionReceiver.EXTRA_DEVICE_NAME)
            .setLabel(REMOTE_INPUT_LABEL)
            .build()

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .addAction(
                NotificationCompat.Action.Builder(
                    0,
                    renameButtonLabel(isNewDevice),
                    renamePendingIntent(deviceId, qrContent, isNewDevice),
                ).addRemoteInput(remoteInput).build(),
            )
            .addAction(
                NotificationCompat.Action.Builder(0, DISMISS_BUTTON_LABEL, dismissPendingIntent()).build(),
            )
            .build()
    }

    /** 命名按钮文案：新设备「命名设备」/ 已在库「重命名设备」 */
    private fun renameButtonLabel(isNewDevice: Boolean) =
        if (isNewDevice) RENAME_NEW_DEVICE_LABEL else RENAME_EXISTING_LABEL
}
