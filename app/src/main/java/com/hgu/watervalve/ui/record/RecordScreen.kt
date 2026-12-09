package com.hgu.watervalve.ui.record

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.hgu.watervalve.domain.model.WaterRecord
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassSurface
import com.hgu.watervalve.ui.glass.glassListCard
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 无头开阀记录内容体（供主壳层「记录」Tab 复用）。
 */
@Composable
fun RecordsTabContent(
    topPadding: Dp = 8.dp,
    bottomPadding: Dp = 16.dp,
    viewModel: RecordViewModel = hiltViewModel(),
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    val records by viewModel.records.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()

    Box(modifier = modifier.fillMaxSize()) {
        if (isLoading) {
            CircularProgressIndicator(
                color = glacier.primary,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = topPadding, bottom = bottomPadding),
            )
        } else if (records.isEmpty()) {
            RecordEmptyState(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = topPadding, bottom = bottomPadding),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = topPadding,
                    bottom = bottomPadding,
                ),
            ) {
                item(key = "record_count_header") {
                    Text(
                        text = "共 ${records.size} 条记录",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = glacier.textSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                items(records, key = { it.id }, contentType = { "water_record" }) { record ->
                    RecordCard(record)
                }
            }
        }
    }
}

@Composable
private fun RecordEmptyState(modifier: Modifier = Modifier) {
    val glacier = LocalGlacierColors.current
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GlassSurface(
            modifier = Modifier.size(86.dp),
            material = GlassMaterial.Regular,
            shape = CircleShape,
            cornerRadiusHint = 999.dp,
            shadowElevation = 10.dp,
            useBackdropBlur = false,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                glacier.primary.copy(alpha = 0.16f),
                                Color.Transparent,
                            ),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.WaterDrop,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = glacier.primary,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = "暂无开阀记录",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = glacier.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "每次打开控制页或开阀都会记录在这里",
            style = MaterialTheme.typography.bodyMedium,
            color = glacier.textSecondary,
        )
    }
}

/**
 * 开阀记录卡片：仅使用轻量 [glassListCard]（`ListCardRadius = 24.dp`），
 * 严禁挂 `hazeEffect`、`RuntimeShader` 或 `glassPressStretch`。
 */
@Composable
private fun RecordCard(record: WaterRecord) {
    val glacier = LocalGlacierColors.current
    val isSuccess = record.result == "success"
    val statusColor = if (isSuccess) glacier.success else glacier.destructive
    val actionText = when (record.action) {
        "open" -> "开阀"
        "close" -> "关阀"
        "access" -> "打开控制页"
        else -> record.action
    }
    val timeText = remember(record.timestamp) { formatRecordTime(record.timestamp) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassListCard(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左侧状态图标圆环
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(statusColor.copy(alpha = if (glacier.isDark) 0.18f else 0.12f))
                    .border(
                        width = 1.dp,
                        color = statusColor.copy(alpha = if (glacier.isDark) 0.36f else 0.24f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isSuccess) Icons.Filled.CheckCircle else Icons.Filled.Error,
                    contentDescription = if (isSuccess) "成功" else "失败",
                    modifier = Modifier.size(21.dp),
                    tint = statusColor,
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.deviceName.ifBlank { "饮水机设备" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = glacier.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = actionText,
                        style = MaterialTheme.typography.bodySmall,
                        color = glacier.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (record.message.isNotBlank()) {
                        Text(
                            text = " · ${record.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = glacier.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = glacier.textSecondary.copy(alpha = 0.72f),
                )
            }

            Spacer(Modifier.width(10.dp))

            // 右侧玻璃状态微章
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(statusColor.copy(alpha = if (glacier.isDark) 0.20f else 0.12f))
                    .border(
                        width = 0.8.dp,
                        color = statusColor.copy(alpha = if (glacier.isDark) 0.42f else 0.30f),
                        shape = CircleShape,
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (isSuccess) "成功" else "失败",
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private val RECORD_DATE_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
}

private fun formatRecordTime(timestamp: Long): String =
    RECORD_DATE_FORMAT.get()?.format(Date(timestamp)) ?: ""
