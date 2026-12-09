package com.hgu.watervalve.widget

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.glance.action.ActionParameters
import kotlinx.coroutines.flow.first

private val Context.widgetDirectStore by preferencesDataStore(name = "widget_direct")

/**
 * 直开小组件的绑定关系与瞬时状态存储。
 *
 * 按 appWidgetId 隔离（支持桌面放多个、各绑一台设备）。
 * 不用 Glance 自带 stateDefinition：Action 回调里按 appWidgetId 读写普通 DataStore 更直接可控。
 */
object ValveDirectWidgetStore {

    /** 各组件间透传 appWidgetId 的 Intent extra 名（配置页/点击页/小组件共用） */
    const val EXTRA_APPWIDGET_ID = "appWidgetId"

    /** 小组件状态机 */
    const val STATUS_UNBOUND = "unbound"   // 未绑定设备
    const val STATUS_READY = "ready"       // 就绪，等待第一次点击
    const val STATUS_CONFIRM = "confirm"   // 已点一次，等待 3 秒内二次确认
    const val STATUS_OPENING = "opening"   // 开阀指令下发中
    const val STATUS_OPENED = "opened"     // 开阀成功
    const val STATUS_ERROR = "error"       // 失败（errorMsg 展示原因）

    /** 确认窗口与状态自动复位的时长（10 秒：给足两次点击间隔，实测 3 秒真机来不及） */
    const val CONFIRM_WINDOW_MS = 10_000L
    const val OPENED_RESET_MS = 30_000L
    const val ERROR_RESET_MS = 8_000L

    private fun deviceKey(id: Int) = stringPreferencesKey("device_$id")
    private fun statusKey(id: Int) = stringPreferencesKey("status_$id")
    private fun errorMsgKey(id: Int) = stringPreferencesKey("error_$id")
    private fun confirmUntilKey(id: Int) = longPreferencesKey("confirm_until_$id")
    private fun lastQrKey(id: Int) = stringPreferencesKey("last_qr_$id")

    suspend fun setBoundDevice(context: Context, appWidgetId: Int, deviceId: String?) {
        context.widgetDirectStore.edit { prefs ->
            if (deviceId == null) prefs.remove(deviceKey(appWidgetId))
            else prefs[deviceKey(appWidgetId)] = deviceId
            prefs[statusKey(appWidgetId)] = STATUS_READY
            prefs.remove(errorMsgKey(appWidgetId))
        }
    }

    suspend fun getBoundDevice(context: Context, appWidgetId: Int): String? =
        context.widgetDirectStore.data.first()[deviceKey(appWidgetId)]

    /** 记录最近一次使用的 QR 内容，失败回落打开 App 时透传给开阀页 */
    suspend fun setLastQrContent(context: Context, appWidgetId: Int, qrContent: String) {
        context.widgetDirectStore.edit { it[lastQrKey(appWidgetId)] = qrContent }
    }

    suspend fun getLastQrContent(context: Context, appWidgetId: Int): String? =
        context.widgetDirectStore.data.first()[lastQrKey(appWidgetId)]

    suspend fun setStatus(context: Context, appWidgetId: Int, status: String, errorMsg: String? = null) {
        context.widgetDirectStore.edit { prefs ->
            prefs[statusKey(appWidgetId)] = status
            if (errorMsg == null) prefs.remove(errorMsgKey(appWidgetId))
            else prefs[errorMsgKey(appWidgetId)] = errorMsg
            if (status != STATUS_CONFIRM) prefs.remove(confirmUntilKey(appWidgetId))
        }
    }

    suspend fun setConfirmPending(context: Context, appWidgetId: Int, confirmUntil: Long) {
        context.widgetDirectStore.edit { prefs ->
            prefs[statusKey(appWidgetId)] = STATUS_CONFIRM
            prefs[confirmUntilKey(appWidgetId)] = confirmUntil
        }
    }

    /** @return status to errorMsg */
    suspend fun getStatus(context: Context, appWidgetId: Int): Pair<String, String?> {
        val prefs = context.widgetDirectStore.data.first()
        return (prefs[statusKey(appWidgetId)] ?: STATUS_READY) to prefs[errorMsgKey(appWidgetId)]
    }

    suspend fun getConfirmUntil(context: Context, appWidgetId: Int): Long =
        context.widgetDirectStore.data.first()[confirmUntilKey(appWidgetId)] ?: 0L

    /** 退登时清空所有直开小组件绑定与状态，防止切换账号后残留上一账号设备。 */
    suspend fun clearAll(context: Context) {
        context.widgetDirectStore.edit { it.clear() }
    }
}

/** 单小组件状态读写的扩展：把 appWidgetId 打包进 Action 参数 */
val WidgetIdActionKey: ActionParameters.Key<Int> = ActionParameters.Key("widget_id")
