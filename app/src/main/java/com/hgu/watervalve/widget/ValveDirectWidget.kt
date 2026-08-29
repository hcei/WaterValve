package com.hgu.watervalve.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_CONFIRM
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_ERROR
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENED
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENING
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_UNBOUND
import dagger.hilt.android.EntryPointAccessors

/**
 * 单设备直开小组件：桌面点两下直接给指定设备开阀，不进 App。
 *
 * 绑定关系见 [ValveDirectWidgetStore]（添加时由配置页选择设备）。
 * 点击流程：第一次点 → 进入 3 秒确认态；再点 → 下发在线开阀指令；
 * 成功显示"已开阀"，失败显示原因并自动拉起 App 开阀页兜底。
 */
class ValveDirectWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        val deviceDao = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ValveWidgetEntryPoint::class.java,
        ).deviceDao()

        val deviceId = ValveDirectWidgetStore.getBoundDevice(context, appWidgetId)
        val device = deviceId?.let { deviceDao.getById(it) }
        val (rawStatus, rawErrorMsg) = ValveDirectWidgetStore.getStatus(context, appWidgetId)

        // 绑定的设备已被删除：进入引导重选状态
        val unbound = device == null
        val status = if (unbound) STATUS_UNBOUND else rawStatus
        val errorMsg = if (unbound) null else rawErrorMsg

        provideContent {
            GlanceTheme {
                WidgetContent(
                    context = context,
                    appWidgetId = appWidgetId,
                    deviceName = device?.customName?.ifBlank { null }
                        ?: device?.name?.ifBlank { null },
                    qrContent = device?.qrContent,
                    status = status,
                    errorMsg = errorMsg,
                )
            }
        }
    }

    @Composable
    private fun WidgetContent(
        context: Context,
        appWidgetId: Int,
        deviceName: String?,
        qrContent: String?,
        status: String,
        errorMsg: String?,
    ) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(GlanceTheme.colors.surface)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = deviceName ?: "直开小组件",
                style = TextStyle(
                    fontWeight = FontWeight.Bold,
                    color = GlanceTheme.colors.onSurface,
                ),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(2.dp))

            val statusText = when (status) {
                STATUS_CONFIRM -> "3 秒内再点一次确认开阀"
                STATUS_OPENING -> "正在下发开阀指令…"
                STATUS_OPENED -> "开阀成功，请在饮水机处出水"
                STATUS_ERROR -> (errorMsg ?: "开阀失败")
                STATUS_UNBOUND -> "点击下方按钮选择设备"
                else -> "点下方按钮直接开阀"
            }
            Text(
                text = statusText,
                style = TextStyle(color = GlanceTheme.colors.onSurface),
                maxLines = 2,
            )
            Spacer(modifier = GlanceModifier.height(6.dp))

            val buttonText = when (status) {
                STATUS_CONFIRM -> "再点一次确认"
                STATUS_OPENING -> "开阀中…"
                STATUS_OPENED -> "已开阀 ✓"
                STATUS_ERROR -> "重试"
                STATUS_UNBOUND -> "选择设备"
                else -> "开阀"
            }

            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(buttonColor(status))
                    .clickable(buttonAction(context, appWidgetId, qrContent, status)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = buttonText,
                    style = TextStyle(
                        fontWeight = FontWeight.Bold,
                        color = GlanceTheme.colors.onPrimary,
                    ),
                    maxLines = 1,
                )
            }
        }
    }

    /** 未绑定设备时按钮进配置页，其余状态走开阀 Action */
    private fun buttonAction(
        context: Context,
        appWidgetId: Int,
        qrContent: String?,
        status: String,
    ): Action = if (status == STATUS_UNBOUND) {
        actionStartActivity(
            Intent(context, ValveDirectWidgetConfigActivity::class.java).apply {
                putExtra(ValveDirectWidgetConfigActivity.EXTRA_APPWIDGET_ID, appWidgetId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    } else {
        actionRunCallback<ValveDirectOpenAction>(
            parameters = actionParametersOf(WidgetIdActionKey to appWidgetId),
        )
    }

    @Composable
    private fun buttonColor(status: String): ColorProvider = when (status) {
        STATUS_OPENED -> ColorProvider(Color(0xFF2E7D32))
        STATUS_CONFIRM -> ColorProvider(Color(0xFFB26A00))
        else -> GlanceTheme.colors.primary
    }
}
