package com.hgu.watervalve.widget

import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

/**
 * 直开小组件广播接收器 —— 系统通过它更新小组件内容。
 */
class ValveDirectWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ValveDirectWidget()
}
