package com.hgu.watervalve.ui.update

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hgu.watervalve.domain.model.AppRelease
import com.hgu.watervalve.ui.glass.GlassButton
import com.hgu.watervalve.ui.glass.GlassDialog
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassProgressBar
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 更新对话框（6 种状态统一收敛至同 Window [GlassDialog]，弹窗内按钮均 `useBackdropBlur = false`）：
 * - FORCED: 强制更新（`dismissible = false`），仅「立即更新」
 * - OPTIONAL: 可选更新，「先不更新」+「立即更新」
 * - DOWNLOADING: 下载进度（`dismissible = false`，支持 `progress < 0f` 不确定态动效）
 * - COMPLETED: 下载完成，「稍后」+「立即安装」
 * - FAILED: 下载失败，「跳过」+「重新下载」
 * - SUGGEST_ENABLE: 建议开启自动更新检测
 */
@Composable
fun UpdateDialog(
    viewModel: UpdateViewModel,
) {
    val state by viewModel.uiState.collectAsState()

    when (val s = state) {
        is UpdateUiState.Available -> {
            if (s.isForced) {
                ForcedUpdateDialog(
                    release = s.release,
                    onUpdateClick = { viewModel.downloadUpdate() },
                )
            } else {
                OptionalUpdateDialog(
                    release = s.release,
                    onUpdateClick = { viewModel.downloadUpdate() },
                    onNotNowClick = { viewModel.dismissUpdate() },
                )
            }
        }

        is UpdateUiState.Downloading -> {
            DownloadingDialog(
                release = s.release,
                progress = s.progress,
            )
        }

        is UpdateUiState.DownloadCompleted -> {
            DownloadCompletedDialog(
                release = s.release,
                onInstallClick = { viewModel.installApk(s.apkFile) },
                onLaterClick = { viewModel.reset() },
            )
        }

        is UpdateUiState.DownloadFailed -> {
            DownloadFailedDialog(
                errorMessage = s.message,
                onRetryClick = { viewModel.downloadUpdate() },
                onSkipClick = { viewModel.skipAfterDownloadFailed() },
            )
        }

        is UpdateUiState.SuggestEnable -> {
            SuggestEnableDialog(
                release = s.release,
                onEnableClick = { viewModel.enableAndRecheck() },
                onDismiss = { viewModel.reset() },
            )
        }

        // Idle / Checking / AlreadyLatest / Error → 不显示弹窗（设置页通过 GlassSwapText 反馈）
        is UpdateUiState.Idle,
        is UpdateUiState.Checking,
        is UpdateUiState.AlreadyLatest,
        is UpdateUiState.Error,
            -> Unit
    }
}

// ═══════════════════════════════════════════════════════════
// 1. 强制更新（不可关闭）
// ═══════════════════════════════════════════════════════════

@Composable
private fun ForcedUpdateDialog(
    release: AppRelease,
    onUpdateClick: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val notes = cleanReleaseNotes(release.body)

    GlassDialog(
        onDismissRequest = { /* 强制更新不可关闭 */ },
        dismissible = false,
        title = "发现新版本 ${release.versionName}",
        icon = {
            UpdateIconBadge(icon = Icons.Filled.SystemUpdate, tint = glacier.primary)
        },
        content = {
            if (notes.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = glacier.textSecondary,
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
            Text(
                text = "此版本为强制更新，请立即更新后继续使用。",
                style = MaterialTheme.typography.bodySmall,
                color = glacier.destructive,
                fontWeight = FontWeight.Medium,
            )
        },
        confirmButton = {
            GlassButton(
                onClick = onUpdateClick,
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text("立即更新")
            }
        },
    )
}

// ═══════════════════════════════════════════════════════════
// 2. 可选更新
// ═══════════════════════════════════════════════════════════

@Composable
private fun OptionalUpdateDialog(
    release: AppRelease,
    onUpdateClick: () -> Unit,
    onNotNowClick: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val notes = cleanReleaseNotes(release.body)

    GlassDialog(
        onDismissRequest = onNotNowClick,
        dismissible = true,
        title = "发现新版本 ${release.versionName}",
        icon = {
            UpdateIconBadge(icon = Icons.Filled.SystemUpdate, tint = glacier.primary)
        },
        content = {
            if (notes.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = glacier.textSecondary,
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = "建议更新以获得最新体验与修复。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = glacier.textSecondary,
                )
            }
        },
        dismissButton = {
            GlassButton(
                onClick = onNotNowClick,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("先不更新")
            }
        },
        confirmButton = {
            GlassButton(
                onClick = onUpdateClick,
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text("立即更新")
            }
        },
    )
}

// ═══════════════════════════════════════════════════════════
// 3. 下载中（不可关闭，支持 progress < 0f 不确定态）
// ═══════════════════════════════════════════════════════════

@Composable
private fun DownloadingDialog(
    release: AppRelease,
    progress: Float,
) {
    val glacier = LocalGlacierColors.current
    val hasKnownProgress = progress >= 0f && progress.isFinite()
    val clamped = if (hasKnownProgress) progress.coerceIn(0f, 1f) else -1f

    GlassDialog(
        onDismissRequest = { /* 下载中不可关闭 */ },
        dismissible = false,
        title = "正在下载 ${release.versionName}",
        icon = {
            UpdateIconBadge(icon = Icons.Filled.Download, tint = glacier.primary)
        },
        content = {
            GlassProgressBar(
                progress = clamped,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (hasKnownProgress) "${(clamped * 100).roundToInt()}%" else "正在连接下载源…",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = glacier.primary,
                )
                if (release.apkSize > 0) {
                    val sizeLabel = if (hasKnownProgress) {
                        val downloaded = (release.apkSize * clamped).toLong()
                        "${formatSize(downloaded)} / ${formatSize(release.apkSize)}"
                    } else {
                        "共 ${formatSize(release.apkSize)}"
                    }
                    Text(
                        text = sizeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = glacier.textSecondary,
                    )
                }
            }
        },
        confirmButton = {},
    )
}

// ═══════════════════════════════════════════════════════════
// 4. 下载完成
// ═══════════════════════════════════════════════════════════

@Composable
private fun DownloadCompletedDialog(
    release: AppRelease,
    onInstallClick: () -> Unit,
    onLaterClick: () -> Unit,
) {
    val glacier = LocalGlacierColors.current

    GlassDialog(
        onDismissRequest = onLaterClick,
        dismissible = true,
        title = "下载完成",
        icon = {
            UpdateIconBadge(icon = Icons.Filled.CheckCircle, tint = glacier.success)
        },
        content = {
            Text(
                text = "新版本 ${release.versionName} 已准备就绪，是否立即安装？",
                style = MaterialTheme.typography.bodyMedium,
                color = glacier.textSecondary,
            )
        },
        dismissButton = {
            GlassButton(
                onClick = onLaterClick,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("稍后")
            }
        },
        confirmButton = {
            GlassButton(
                onClick = onInstallClick,
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text("立即安装")
            }
        },
    )
}

// ═══════════════════════════════════════════════════════════
// 5. 下载失败
// ═══════════════════════════════════════════════════════════

@Composable
private fun DownloadFailedDialog(
    errorMessage: String,
    onRetryClick: () -> Unit,
    onSkipClick: () -> Unit,
) {
    val glacier = LocalGlacierColors.current

    GlassDialog(
        onDismissRequest = onSkipClick,
        dismissible = true,
        title = "下载失败",
        icon = {
            UpdateIconBadge(icon = Icons.Filled.ErrorOutline, tint = glacier.destructive)
        },
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = glacier.textSecondary,
                )
            }
        },
        dismissButton = {
            GlassButton(
                onClick = onSkipClick,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("跳过")
            }
        },
        confirmButton = {
            GlassButton(
                onClick = onRetryClick,
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text("重新下载")
            }
        },
    )
}

// ═══════════════════════════════════════════════════════════
// 6. 建议开启更新开关
// ═══════════════════════════════════════════════════════════

@Composable
private fun SuggestEnableDialog(
    release: AppRelease,
    onEnableClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glacier = LocalGlacierColors.current

    GlassDialog(
        onDismissRequest = onDismiss,
        dismissible = true,
        title = "发现新版本 ${release.versionName}",
        icon = {
            UpdateIconBadge(icon = Icons.Filled.NotificationsActive, tint = glacier.primary)
        },
        content = {
            Text(
                text = "自动检测更新已关闭，但检测到较新的版本。\n是否开启自动更新检测？",
                style = MaterialTheme.typography.bodyMedium,
                color = glacier.textSecondary,
            )
        },
        dismissButton = {
            GlassButton(
                onClick = onDismiss,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("暂不开启")
            }
        },
        confirmButton = {
            GlassButton(
                onClick = onEnableClick,
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text("开启并检查")
            }
        },
    )
}

// ═══════════════════════════════════════════════════════════
// 共享徽章与工具
// ═══════════════════════════════════════════════════════════

@Composable
private fun UpdateIconBadge(
    icon: ImageVector,
    tint: Color,
) {
    val glacier = LocalGlacierColors.current
    Box(
        modifier = Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = if (glacier.isDark) 0.20f else 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(28.dp),
        )
    }
}

private val FORCED_TAG_REGEX = Regex("\\[FORCED\\]", RegexOption.IGNORE_CASE)
private val MIN_VER_TAG_REGEX = Regex("\\[MIN_VER:[^]]+]", RegexOption.IGNORE_CASE)

private fun cleanReleaseNotes(body: String): String = body
    .replace(FORCED_TAG_REGEX, "")
    .replace(MIN_VER_TAG_REGEX, "")
    .trim()

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
