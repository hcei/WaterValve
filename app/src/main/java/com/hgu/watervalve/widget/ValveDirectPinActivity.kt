package com.hgu.watervalve.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * "添加直开小组件"桌面快捷方式的中转页：
 * 长按 App 图标 → 菜单选"添加直开小组件" → 拉起系统的申请固定对话框，
 * 用户确认后桌面直接生成小组件并进入设备选择。
 */
class ValveDirectPinActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)

        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, ValveDirectWidgetReceiver::class.java)
        if (manager.isRequestPinAppWidgetSupported) {
            runCatching { manager.requestPinAppWidget(provider, null, null) }
                .onFailure {
                    Toast.makeText(this, "添加失败，请在桌面小组件列表中添加", Toast.LENGTH_LONG).show()
                }
        } else {
            Toast.makeText(this, "当前桌面不支持一键添加，请在桌面小组件列表中添加", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
