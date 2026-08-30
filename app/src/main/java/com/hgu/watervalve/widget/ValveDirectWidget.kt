package com.hgu.watervalve.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hgu.watervalve.MainActivity
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_CONFIRM
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_ERROR
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENED
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_OPENING
import com.hgu.watervalve.widget.ValveDirectWidgetStore.STATUS_UNBOUND
import dagger.hilt.android.EntryPointAccessors

/**
 * 单设备直开小组件：桌面点两下直接给指定设备开阀，不进 App。
 *
 * 点击分区设计：
 * - 「开阀」按钮 → 透明中转页 [ValveDirectClickActivity]（不走广播，国产桌面必达）
 * - 其他区域 → 深链打开该设备的开阀控制页
 *
 * 布局为紧凑单行（适配 1 格高度）：左侧设备名+状态，右侧按钮。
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
                    deviceId = deviceId,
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
        deviceId: String?,
        deviceName: String?,
        qrContent: String?,
        status: String,
        errorMsg: String?,
    ) {
        // 非按钮区域：深链该设备的开阀控制页（未绑定时进配置页）
        val rootAction: Action = if (qrContent == null || deviceId == null) {
            actionStartActivity(configIntent(context, appWidgetId))
        } else {
            actionStartActivity(
                Intent(context, MainActivity::class.java).apply {
                    putExtra(ValveWidget.EXTRA_DEVICE_ID, deviceId)
                    putExtra(ValveWidget.EXTRA_QR_CONTENT, qrContent)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
        }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(GlanceTheme.colors.surface)
                .padding(start = 10.dp, end = 10.dp, top = 5.dp, bottom = 5.dp)
                .clickable(rootAction),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = deviceName ?: "直开小组件",
                        style = TextStyle(
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = GlanceTheme.colors.onSurface,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = statusText(status, errorMsg, deviceName == null),
                        style = TextStyle(
                            fontSize = 11.sp,
                            color = GlanceTheme.colors.onSurface,
                        ),
                        maxLines = 1,
                    )
                }
                Spacer(modifier = GlanceModifier.width(8.dp))
                Box(
                    modifier = GlanceModifier
                        .width(64.dp)
                        .height(30.dp)
                        .background(buttonColor(status))
                        .clickable(buttonAction(context, appWidgetId, status)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = buttonText(status),
                        style = TextStyle(
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = GlanceTheme.colors.onPrimary,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    private fun configIntent(context: Context, appWidgetId: Int): Intent =
        Intent(context, ValveDirectWidgetConfigActivity::class.java).apply {
            putExtra(ValveDirectWidgetStore.EXTRA_APPWIDGET_ID, appWidgetId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun statusText(status: String, errorMsg: String?, unbound: Boolean): String =
        when (status) {
            STATUS_CONFIRM -> "10 秒内再点一次确认"
            STATUS_OPENING -> "正在下发开阀指令…"
            STATUS_OPENED -> "已开阀，请在饮水机处出水"
            STATUS_ERROR -> (errorMsg ?: "开阀失败")
            STATUS_UNBOUND -> "点击选择设备"
            else -> if (unbound) "点击选择设备" else "点「开阀」直接开阀"
        }

    private fun buttonText(status: String): String = when (status) {
        STATUS_CONFIRM -> "再点确认"
        STATUS_OPENING -> "开阀中…"
        STATUS_OPENED -> "已开阀"
        STATUS_ERROR -> "重试"
        STATUS_UNBOUND -> "选择"
        else -> "开阀"
    }

    /** 未绑定设备时按钮进配置页，其余走点击中转页（Activity 通道，国产桌面必达） */
    private fun buttonAction(
        context: Context,
        appWidgetId: Int,
        status: String,
    ): Action = if (status == STATUS_UNBOUND) {
        actionStartActivity(configIntent(context, appWidgetId))
    } else {
        actionStartActivity(ValveDirectClickActivity.intent(context, appWidgetId))
    }

    @Composable
    private fun buttonColor(status: String): ColorProvider = when (status) {
        STATUS_OPENED -> ColorProvider(Color(0xFF2E7D32))
        STATUS_CONFIRM -> ColorProvider(Color(0xFFB26A00))
        else -> GlanceTheme.colors.primary
    }
}
