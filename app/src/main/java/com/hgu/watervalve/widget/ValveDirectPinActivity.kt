package com.hgu.watervalve.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hgu.watervalve.ui.theme.WaterValveTheme

/**
 * "添加直开小组件"桌面快捷方式的落地页：分步引导用户从桌面小组件列表添加。
 *
 * 为什么不用系统的 requestPinAppWidget（申请固定对话框）：
 * ColorOS 15 桌面的确认页（AddItemActivity）对第三方小组件会在 ~130ms 内
 * 自行结束（实测多次，排除了 configure/reconfigurable/预览/调用方存活等变量），
 * 表现为"闪退"。此路不通，改为确定性最高的图文引导。
 */
class ValveDirectPinActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WaterValveTheme {
                GuideScreen(onDone = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GuideScreen(onDone: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("添加直开小组件") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            val steps = listOf(
                "回到手机桌面，在空白处**长按**（或双指捏合）",
                "点击底部弹出的「小组件 / 部件」",
                "列表划到底部，找到「小河滴答」并点开",
                "选择「直开小组件」（3×1，绑定一台设备）",
                "按住预览拖到桌面，松手后在弹出页面选择要绑定的设备",
            )
            steps.forEachIndexed { index, step ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(
                            text = "${index + 1}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = step.replace("**", ""),
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "提示：已放好的直开小组件若未绑定设备，点卡片上的「选择」即可绑定。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Button(onClick = onDone, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("知道了，去桌面添加", fontSize = 15.sp)
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
