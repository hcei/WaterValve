package com.hgu.watervalve.widget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.lifecycleScope
import com.hgu.watervalve.MainActivity
import com.hgu.watervalve.data.local.datastore.SessionManager
import com.hgu.watervalve.data.repository.DeviceSyncRepository
import com.hgu.watervalve.data.repository.ValveControlRepository
import com.hgu.watervalve.data.repository.ValveOpenResult
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_CONFIRM
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_ERROR
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENED
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENING
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_READY
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * 直开小组件的点击中转页（透明、无 UI、即开即关）。
 *
 * 为什么不用 Glance 的 actionRunCallback（广播机制）：
 * ColorOS/MIUI 等国产系统会拦截或延迟小组件触发的后台广播，
 * 实测点击无任何响应；而拉起 Activity 是所有桌面都保证送达的通道。
 *
 * 状态机：ready/error/opened → confirm（3 秒窗口）→ opening → opened/error。
 * 网络请求移入应用级协程（广播/页面窗口都不能承载长请求），
 * 服务器报登录失效时自动深链 App 开阀页兜底。
 */
@AndroidEntryPoint
class ValveDirectClickActivity : ComponentActivity() {

    @Inject
    lateinit var repo: ValveControlRepository

    @Inject
    lateinit var deviceDao: com.hgu.watervalve.data.local.db.DeviceDao

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var deviceSyncRepository: DeviceSyncRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)

        val appWidgetId = intent?.extras?.getInt(ValveDirectWidgetStore.EXTRA_APPWIDGET_ID, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        if (appWidgetId == Int.MIN_VALUE) {
            finish()
            return
        }

        val appContext = applicationContext
        lifecycleScope.launch {
            handleTap(appContext, appWidgetId)
            finish()
        }
    }

    private suspend fun handleTap(context: Context, appWidgetId: Int) {
        val deviceId = ValveDirectWidgetStore.getBoundDevice(context, appWidgetId)
        if (deviceId == null) {
            openConfig(context, appWidgetId)
            return
        }

        val (status, _) = ValveDirectWidgetStore.getStatus(context, appWidgetId)

        when (status) {
            STATUS_OPENING -> return // 指令下发中，防重复点击

            STATUS_CONFIRM -> {
                if (System.currentTimeMillis() > ValveDirectWidgetStore.getConfirmUntil(context, appWidgetId)) {
                    ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_READY)
                    runCatching { ValveDirectWidget().updateAll(context) }
                    return
                }
                // 二次确认通过 → 转入 opening，网络请求移出本页面生命周期
                val device = deviceDao.getById(deviceId)
                if (device == null) {
                    ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, "设备已删除")
                    runCatching { ValveDirectWidget().updateAll(context) }
                    scheduleReset(context, appWidgetId, ValveDirectWidgetStore.ERROR_RESET_MS)
                    return
                }
                val sn = ValveControlRepository.extractDeviceSn(device.qrContent)
                if (sn == null) {
                    ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, "设备缺少序列号")
                    runCatching { ValveDirectWidget().updateAll(context) }
                    scheduleReset(context, appWidgetId, ValveDirectWidgetStore.ERROR_RESET_MS)
                    return
                }
                ValveDirectWidgetStore.setLastQrContent(context, appWidgetId, device.qrContent)
                ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_OPENING)
                runCatching { ValveDirectWidget().updateAll(context) }

                workerScope.launch {
                    if (sessionManager.isBanned.first()) {
                        val reason = sessionManager.banReason.first()
                        val msg = if (reason.isNotBlank()) "账号已被封禁：$reason" else "账号已被封禁，暂时无法开阀"
                        ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, msg)
                        toastMain(context, msg)
                        runCatching { ValveDirectWidget().updateAll(context) }
                        scheduleReset(context, appWidgetId, ValveDirectWidgetStore.ERROR_RESET_MS)
                        return@launch
                    }

                    val userId = sessionManager.userId.first()?.takeIf { it.isNotBlank() }
                    val studentId = sessionManager.resolveStudentId()

                    if (userId != null) {
                        val check = withTimeoutOrNull(1_500L) {
                            deviceSyncRepository.verifyNotBanned(userId, studentId)
                        }
                        val err = check?.exceptionOrNull()
                        if (err is DeviceSyncRepository.BannedException) {
                            val msg = err.message?.takeIf { it.isNotBlank() } ?: "账号已被封禁，暂时无法开阀"
                            ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, msg)
                            toastMain(context, msg)
                            runCatching { ValveDirectWidget().updateAll(context) }
                            scheduleReset(context, appWidgetId, ValveDirectWidgetStore.ERROR_RESET_MS)
                            return@launch
                        }
                    }

                    var openAppFallback = false
                    when (val result = repo.openValveOnline(sn)) {
                        is ValveOpenResult.Success -> {
                            Log.i(TAG, "在线开阀成功 sn=$sn")
                            ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_OPENED)
                            toastMain(context, "开阀成功，请在饮水机处出水")
                            if (userId != null) {
                                val displayName = device.customName.ifBlank { device.name }
                                deviceSyncRepository.reportWaterUsageAsync(
                                    userId = userId,
                                    studentId = studentId,
                                    deviceId = device.id.ifBlank { sn },
                                    deviceName = displayName,
                                )
                            }
                        }
                        is ValveOpenResult.Failure -> {
                            Log.w(TAG, "在线开阀失败 sn=$sn: ${result.message}")
                            ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, result.message)
                            toastMain(context, "开阀失败：${result.message}")
                            openAppFallback = result.shouldOpenApp
                        }
                    }
                    runCatching { ValveDirectWidget().updateAll(context) }
                    val finalStatus = ValveDirectWidgetStore.getStatus(context, appWidgetId).first
                    scheduleReset(context, appWidgetId, resetMsFor(finalStatus))
                    if (openAppFallback) {
                        delay(1_500)
                        openApp(context, appWidgetId, deviceId)
                    }
                }
            }

            else -> {
                // ready / opened / error → 进入确认态（Toast 兜底：不依赖小组件画面刷新）
                ValveDirectWidgetStore.setConfirmPending(
                    context,
                    appWidgetId,
                    System.currentTimeMillis() + ValveDirectWidgetStore.CONFIRM_WINDOW_MS,
                )
                runCatching { ValveDirectWidget().updateAll(context) }
                toastMain(context, "已就绪：10 秒内再点一次「开阀」确认")
                scheduleConfirmTimeout(context, appWidgetId)
            }
        }
    }

    /** 主线程 Toast（ColorOS 上小组件画面可能刷新滞后，Toast 是最可靠的即时反馈） */
    private fun toastMain(context: Context, message: String) {
        runCatching {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun resetMsFor(status: String): Long = when (status) {
        STATUS_OPENED -> ValveDirectWidgetStore.OPENED_RESET_MS
        else -> ValveDirectWidgetStore.ERROR_RESET_MS
    }

    /** 确认窗口超时后复位为 ready（若仍处于 confirm） */
    private fun scheduleConfirmTimeout(context: Context, appWidgetId: Int) {
        workerScope.launch {
            delay(ValveDirectWidgetStore.CONFIRM_WINDOW_MS + 200)
            val (status, _) = ValveDirectWidgetStore.getStatus(context, appWidgetId)
            if (status == STATUS_CONFIRM) {
                ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_READY)
                runCatching { ValveDirectWidget().updateAll(context) }
            }
        }
    }

    /** 成功/失败状态展示一段时间后复位为 ready */
    private fun scheduleReset(context: Context, appWidgetId: Int, delayMs: Long) {
        workerScope.launch {
            delay(delayMs)
            val (status, _) = ValveDirectWidgetStore.getStatus(context, appWidgetId)
            if (status == STATUS_OPENED || status == STATUS_ERROR) {
                ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_READY)
                runCatching { ValveDirectWidget().updateAll(context) }
            }
        }
    }

    private fun openConfig(context: Context, appWidgetId: Int) {
        context.startActivity(
            Intent(context, ValveDirectWidgetConfigActivity::class.java).apply {
                putExtra(ValveDirectWidgetStore.EXTRA_APPWIDGET_ID, appWidgetId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }

    /** 失败兜底：拉起 App 开阀页（与列表 Widget deep-link 同参数） */
    private suspend fun openApp(context: Context, appWidgetId: Int, deviceId: String) {
        val qrContent = ValveDirectWidgetStore.getLastQrContent(context, appWidgetId) ?: ""
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java).apply {
                    putExtra(ValveWidget.EXTRA_DEVICE_ID, deviceId)
                    putExtra(ValveWidget.EXTRA_QR_CONTENT, qrContent)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
        }
    }

    companion object {
        private const val TAG = "ValveDirectClick"

        /** 页面即开即关，延迟复位/网络请求由应用级作用域承接 */
        private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun intent(context: Context, appWidgetId: Int): Intent =
            Intent(context, ValveDirectClickActivity::class.java).apply {
                putExtra(ValveDirectWidgetStore.EXTRA_APPWIDGET_ID, appWidgetId)
            }
    }
}
