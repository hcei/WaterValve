package com.hgu.watervalve.widget

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import com.hgu.watervalve.MainActivity
import com.hgu.watervalve.data.repository.ValveControlRepository
import com.hgu.watervalve.data.repository.ValveOpenResult
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_CONFIRM
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_ERROR
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENED
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENING
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_READY
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 直开小组件的开阀点击处理（状态机）。
 *
 * ready/error/opened → confirm（3 秒窗口）→ opening → opened/error。
 * 失败且 [ValveOpenResult.Failure.shouldOpenApp] 时，短暂展示原因后
 * 自动拉起 App 开阀页（复用 Widget deep-link extras）走原流程。
 */
class ValveDirectOpenAction : ActionCallback {

    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val appWidgetId = parameters[WidgetIdActionKey] ?: return
        val entry = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ValveWidgetEntryPoint::class.java,
        )
        val repo = entry.valveControlRepository()
        val deviceDao = entry.deviceDao()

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
                    ValveDirectWidget().update(context, glanceId)
                    return
                }
                // 二次确认通过 → 下发开阀
                val device = deviceDao.getById(deviceId)
                if (device == null) {
                    ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, "设备已删除")
                    ValveDirectWidget().update(context, glanceId)
                    return
                }
                val sn = ValveControlRepository.extractDeviceSn(device.qrContent)
                if (sn == null) {
                    ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, "设备缺少序列号")
                    ValveDirectWidget().update(context, glanceId)
                    scheduleReset(context, glanceId, appWidgetId, ValveDirectWidgetStore.ERROR_RESET_MS)
                    return
                }
                ValveDirectWidgetStore.setLastQrContent(context, appWidgetId, device.qrContent)
                ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_OPENING)
                ValveDirectWidget().update(context, glanceId)

                when (val result = repo.openValveOnline(sn)) {
                    is ValveOpenResult.Success -> {
                        Log.i(TAG, "在线开阀成功 sn=$sn")
                        ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_OPENED)
                        ValveDirectWidget().update(context, glanceId)
                        scheduleReset(context, glanceId, appWidgetId, ValveDirectWidgetStore.OPENED_RESET_MS)
                    }
                    is ValveOpenResult.Failure -> {
                        Log.w(TAG, "在线开阀失败 sn=$sn: ${result.message}")
                        ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_ERROR, result.message)
                        ValveDirectWidget().update(context, glanceId)
                        scheduleReset(context, glanceId, appWidgetId, ValveDirectWidgetStore.ERROR_RESET_MS)
                        if (result.shouldOpenApp) {
                            // 让用户瞥见失败原因，再自动拉起 App 走原流程
                            delay(1_500)
                            openApp(context, appWidgetId, deviceId)
                        }                    }
                }
            }

            else -> {
                // ready / opened / error → 进入确认态
                ValveDirectWidgetStore.setConfirmPending(
                    context,
                    appWidgetId,
                    System.currentTimeMillis() + ValveDirectWidgetStore.CONFIRM_WINDOW_MS,
                )
                ValveDirectWidget().update(context, glanceId)
                scheduleConfirmTimeout(context, glanceId, appWidgetId)
            }
        }
    }

    /** 确认窗口超时后复位为 ready（若仍处于 confirm） */
    private fun scheduleConfirmTimeout(context: Context, glanceId: GlanceId, appWidgetId: Int) {
        workerScope.launch {
            delay(ValveDirectWidgetStore.CONFIRM_WINDOW_MS + 100)
            val (status, _) = ValveDirectWidgetStore.getStatus(context, appWidgetId)
            if (status == STATUS_CONFIRM) {
                ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_READY)
                runCatching { ValveDirectWidget().update(context, glanceId) }
            }
        }
    }

    /** 成功/失败状态展示一段时间后复位为 ready */
    private fun scheduleReset(
        context: Context,
        glanceId: GlanceId,
        appWidgetId: Int,
        delayMs: Long,
    ) {
        workerScope.launch {
            delay(delayMs)
            val (status, _) = ValveDirectWidgetStore.getStatus(context, appWidgetId)
            if (status == STATUS_OPENED || status == STATUS_ERROR) {
                ValveDirectWidgetStore.setStatus(context, appWidgetId, STATUS_READY)
                runCatching { ValveDirectWidget().update(context, glanceId) }
            }
        }
    }

    private fun openConfig(context: Context, appWidgetId: Int) {
        context.startActivity(
            Intent(context, ValveDirectWidgetConfigActivity::class.java).apply {
                putExtra(ValveDirectWidgetConfigActivity.EXTRA_APPWIDGET_ID, appWidgetId)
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
        private const val TAG = "ValveDirectOpenAction"

        /** Action 里的延迟复位用独立作用域：不能阻塞广播窗口（goAsync 有时限） */
        private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
