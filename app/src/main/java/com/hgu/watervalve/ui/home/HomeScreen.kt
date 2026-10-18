package com.hgu.watervalve.ui.home

import android.Manifest
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hgu.watervalve.BuildConfig
import com.hgu.watervalve.R
import com.hgu.watervalve.domain.model.Device
import com.hgu.watervalve.ui.update.UpdateDialog
import com.hgu.watervalve.ui.update.UpdateUiState
import com.hgu.watervalve.ui.update.UpdateViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 主页：设备列表 + 双模式扫码（临时使用 / 收藏设备）。
 *
 * 扫码流程：FAB 打开扫码页（顶部先选模式）→ 扫到码直接进开阀页 →
 * 返回主页后，收藏模式的新设备弹命名对话框（确认才入库并云同步，取消不保存）。
 *
 * @param onDeviceClick 点击设备卡片回调，传入设备 id 和 qrContent
 * @param onRecordsClick 点击记录按钮回调
 * @param onLogout 退出登录回调
 * @param showHelpInitially 首次使用自动弹出帮助页（仅在首次为 true）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onDeviceClick: ((deviceId: String, qrContent: String) -> Unit)? = null,
    onRecordsClick: (() -> Unit)? = null,
    onLogout: (() -> Unit)? = null,
    viewModel: HomeViewModel = hiltViewModel(),
    updateViewModel: UpdateViewModel = hiltViewModel(),
    showHelpInitially: Boolean = false,
) {
    val devices by viewModel.devices.collectAsState()
    val isBanned by viewModel.isBanned.collectAsState()
    val pendingRenameDeviceId by viewModel.pendingRenameDeviceId.collectAsState()
    var showQrScan by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(showHelpInitially) }
    var showDevQr by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // ── 通知权限（API 33+）：FAB 打开扫码页前请求（流体云胶囊前置条件之一） ──
    // 回调留空不干预流程：无权限时胶囊静默不发，扫码/开阀不受影响；
    // 系统对重复请求自动忽略，无需自行记忆已授权状态
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    // ── 收藏设备拖拽排序状态 ──
    // 拖拽期间用本地预览即时重排（Room 未落库），松手才持久化并云同步
    val listState = rememberLazyListState()
    val dragState = remember { DeviceDragState() }
    dragState.currentDevices = devices
    val displayDevices = dragState.previewDevices ?: devices

    // 拖拽松手落库后：Room 新顺序回流与预览一致时清除本地预览（避免闪回旧顺序）；
    // 列表成员变化（增删/收藏切换）时直接放弃预览
    LaunchedEffect(devices) {
        val preview = dragState.previewDevices ?: return@LaunchedEffect
        if (dragState.draggingId != null) return@LaunchedEffect
        val currentIds = devices.map { it.id }
        val previewIds = preview.map { it.id }
        if (currentIds == previewIds || currentIds.toSet() != previewIds.toSet()) {
            dragState.clearPreview()
        }
    }

    // 首次使用自动弹出帮助页，弹出后立即标记已读
    LaunchedEffect(showHelpInitially) {
        if (showHelpInitially) {
            showHelp = true
            viewModel.markOnboardingSeen()
        }
    }

    // 进入主页时检查应用更新
    LaunchedEffect(Unit) {
        updateViewModel.checkForUpdate()
    }

    // ── 返回主页（ON_RESUME）收尾 ──
    // 胶囊使命结束统一取消（幂等）；重命名引导由 DataStore 驱动，无需在此处理
    LifecycleResumeEffect(Unit) {
        viewModel.dismissFluidCloud()
        onPauseOrDispose { }
    }

    // ── 重命名对话框状态 ──
    var renameTarget by remember { mutableStateOf<Device?>(null) }
    var renameText by remember { mutableStateOf("") }

    // ── 收藏设备重命名引导对话框（扫码即入库，返回主页后弹出改名机会） ──
    var namingText by remember { mutableStateOf("") }
    LaunchedEffect(pendingRenameDeviceId) {
        namingText = pendingRenameDeviceId
            ?.let { viewModel.deviceDisplayName(it) }
            .orEmpty()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("河滴答@一键开阀器（Beta)") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                actions = {
                    // ── 帮助/反馈 ──
                    IconButton(onClick = { showHelp = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = "帮助与反馈",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    if (onRecordsClick != null) {
                        IconButton(onClick = onRecordsClick) {
                            Icon(
                                imageVector = Icons.Default.DateRange,
                                contentDescription = "开阀记录",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    if (onLogout != null) {
                        IconButton(onClick = { showLogoutConfirm = true }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                                contentDescription = "退出登录",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    // 先请求通知权限（API 33+）再打开扫码页；授权弹窗不打断扫码流程
                    if (Build.VERSION.SDK_INT >= 33) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    showQrScan = true
                },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = "扫码使用设备")
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (devices.isEmpty()) {
                // ── 空状态 ──
                EmptyState(
                    modifier = Modifier.align(Alignment.Center),
                    onScanClick = { showQrScan = true },
                )
            } else {
                // ── 设备列表 ──
                // 长按收藏设备卡片拖拽排序（未收藏卡片不可拖）；
                // 拖拽期间禁用列表滚动，避免手势冲突。
                // 限制（MVP）：不做拖到列表边缘的自动滚动——设备数量少，一屏内可完成排序。
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    userScrollEnabled = !dragState.isDragging,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp,
                    ),
                ) {
                    item {
                        Text(
                            text = "我的设备 (${devices.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    items(displayDevices, key = { it.id }) { device ->
                        val isDragTarget = dragState.draggingId == device.id
                        DeviceCard(
                            device = device,
                            modifier = Modifier
                                .zIndex(if (isDragTarget) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragTarget) dragState.dragOffsetY else 0f
                                    val scale = if (isDragTarget) 1.02f else 1f
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .then(
                                    if (device.isFavorite) {
                                        // 拖拽手势仅绑定收藏卡片；pointerInput 以 device.id
                                        // 为 key，回调内只读稳定引用，避免闭包过期
                                        Modifier.pointerInput(device.id) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { dragState.startDrag(device.id) },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragState.onDragDelta(dragAmount.y, listState)
                                                },
                                                onDragEnd = {
                                                    dragState.endDrag()
                                                        ?.let(viewModel::updateFavoriteOrder)
                                                },
                                                onDragCancel = {
                                                    dragState.endDrag()
                                                        ?.let(viewModel::updateFavoriteOrder)
                                                },
                                            )
                                        }
                                    } else {
                                        // 非收藏卡片：不挂拖拽手势，长按无响应
                                        Modifier
                                    }
                                ),
                            isDragging = isDragTarget,
                            onClick = {
                                viewModel.markDeviceUsed(device.id)
                                onDeviceClick?.invoke(device.id, device.qrContent)
                            },
                            onToggleFavorite = { viewModel.toggleFavorite(device.id) },
                            onRename = {
                                renameTarget = device
                                renameText = device.customName.ifBlank { device.name }
                            },
                            onDelete = { viewModel.deleteDevice(device) },
                        )
                    }
                }
            }
        }
    }

    // ── 全屏 QR 扫码（双模式：临时使用 / 收藏设备） ──
    // 扫到码统一先进开阀页：临时设备不入库直接用；
    // 收藏模式扫码即入库（v1.1.14），返回主页后弹重命名引导（改名机会）
    if (showQrScan) {
        QrScanScreen(
            modeSelector = true,
            onScannedWithMode = { result, mode ->
                scope.launch {
                    val device = when (mode) {
                        ScanMode.TEMP -> viewModel.onScanForTemp(result)
                        ScanMode.SAVE -> viewModel.onScanForSave(result)
                    }
                    // device 为 null 理论上不会发生（QrScanScreen 已页内拦截非法码），兜底留在扫码页
                    if (device != null) {
                        showQrScan = false
                        // 流体云通知（plan/F4C + F4 用户追加）：收藏模式弹"已绑定"（可命名），
                        // 临时模式弹"已连接"（无命名入口）。收藏模式扫码即入库（v1.1.14），
                        // 入库后挂起 pendingRename——以此判定新绑定（新=命名设备/旧=重命名设备）
                        if (mode == ScanMode.SAVE) {
                            viewModel.onDeviceConnected(
                                device,
                                isNewDevice = viewModel.pendingRenameDeviceId.value == device.id,
                            )
                        } else {
                            viewModel.onTempDeviceConnected(device)
                        }
                        onDeviceClick?.invoke(device.id, device.qrContent)
                    }
                }
            },
            onBack = { showQrScan = false },
        )
    }

    // ── 重命名对话框 ──
    if (renameTarget != null) {
        RenameDialog(
            currentName = renameText,
            onNameChange = { renameText = it },
            onConfirm = {
                val device = renameTarget ?: return@RenameDialog
                viewModel.renameDevice(device.id, renameText.trim())
                renameTarget = null
            },
            onDismiss = { renameTarget = null },
        )
    }

    // ── 收藏设备重命名引导对话框（扫码即入库，返回主页后弹出改名机会；
    //    确认/取消设备均已在列表，持久化于 DataStore 进程被杀也不丢） ──
    if (pendingRenameDeviceId != null) {
        RenameDialog(
            title = "重命名设备",
            currentName = namingText,
            onNameChange = { namingText = it },
            onConfirm = {
                val deviceId = pendingRenameDeviceId ?: return@RenameDialog
                viewModel.confirmRename(deviceId, namingText.trim())
            },
            onDismiss = { viewModel.skipRename() },
        )
    }

    // ── 退出登录确认 ──
    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            title = { Text("退出登录") },
            text = { Text("是否退出登录") },
            confirmButton = {
                TextButton(onClick = {
                    showLogoutConfirm = false
                    scope.launch {
                        viewModel.clearAllAppData()
                        onLogout?.invoke()
                    }
                }) {
                    Text("是")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("否")
                }
            },
        )
    }

    // ── 帮助与反馈 ──
    if (showHelp) {
        HelpSheet(
            onDismiss = { showHelp = false },
            updateViewModel = updateViewModel,
            viewModel = viewModel,
        )
    }

    // ── 应用更新弹窗 ──
    UpdateDialog(viewModel = updateViewModel)

    // ── 封禁提示 ──
    if (isBanned) {
        AlertDialog(
            onDismissRequest = { /* 不允许关闭 */ },
            title = { Text("账号已被封禁") },
            text = {
                Text(
                    "您的账号因违规行为已被管理员封禁，设备同步功能暂时不可用。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        viewModel.clearAllAppData()
                        onLogout?.invoke()
                    }
                }) {
                    Text("退出登录")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDevQr = true }) {
                    Text("联系开发者")
                }
            },
        )
    }

    // ── 开发者二维码弹窗 ──
    if (showDevQr) {
        AlertDialog(
            onDismissRequest = { showDevQr = false },
            icon = {
                Icon(
                    painter = painterResource(R.drawable.wechat_qr),
                    contentDescription = "开发者微信二维码",
                    modifier = Modifier.size(160.dp),
                    tint = Color.Unspecified,
                )
            },
            title = { Text("联系开发者") },
            text = {
                Text(
                    "请扫描二维码添加开发者微信，或发送邮件至：1079648697@qq.com",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { showDevQr = false }) {
                    Text("关闭")
                }
            },
        )
    }
}

// ═══════════════════════════════════════════════════════════
// 空状态
// ═══════════════════════════════════════════════════════════

@Composable
private fun EmptyState(
    modifier: Modifier = Modifier,
    onScanClick: () -> Unit,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Outlined.WaterDrop,
            contentDescription = null,
            modifier = Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "还没有设备",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "扫描饮水机二维码，临时使用或收藏设备",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onScanClick) {
            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("扫码使用设备")
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 设备卡片
// ═══════════════════════════════════════════════════════════

@Composable
private fun DeviceCard(
    device: Device,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    isDragging: Boolean = false,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        elevation = CardDefaults.cardElevation(
            // 拖拽中的卡片抬升阴影，作为视觉反馈
            defaultElevation = if (isDragging) 8.dp else 1.dp,
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 设备图标
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.WaterDrop,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }

            Spacer(Modifier.width(12.dp))

            // 设备信息
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.customName.ifBlank { device.name.ifBlank { "饮水机设备" } },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (device.qrContent.isNotBlank())
                        device.qrContent.take(40) + if (device.qrContent.length > 40) "..." else ""
                    else device.id.take(16) + "...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                if (device.lastUsedAt > 0) {
                    Text(
                        text = "上次使用: ${formatTime(device.lastUsedAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                }
            }

            // 重命名按钮
            IconButton(onClick = onRename) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "重命名",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(20.dp),
                )
            }

            // 收藏按钮
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (device.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = if (device.isFavorite) "取消收藏" else "收藏",
                    tint = if (device.isFavorite) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 删除按钮
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "删除设备",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 工具
// ═══════════════════════════════════════════════════════════

private fun formatTime(timestamp: Long): String {
    if (timestamp <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = now - timestamp
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        else -> SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
    }
}

// ═══════════════════════════════════════════════════════════
// 帮助与反馈
// ═══════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HelpSheet(
    onDismiss: () -> Unit,
    updateViewModel: UpdateViewModel,
    viewModel: HomeViewModel,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val autoCheckUpdate by updateViewModel.autoCheckUpdate.collectAsState()
    val fluidCloudEnabled by viewModel.fluidCloudEnabled.collectAsState()
    val updateState by updateViewModel.uiState.collectAsState()

    // ── 流体云诊断（v1.1.6-beta 排查入口）──
    val context = LocalContext.current
    var showDiag by remember { mutableStateOf(false) }
    var diagText by remember { mutableStateOf<String?>(null) }
    val diagScope = rememberCoroutineScope()
    if (showDiag) {
        AlertDialog(
            onDismissRequest = { showDiag = false },
            title = { Text("流体云诊断") },
            text = {
                Text(
                    diagText ?: "检测中…",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    diagText = null
                    diagScope.launch { diagText = viewModel.runFluidCloudDiagnostics() }
                }) { Text("重新检测") }
                TextButton(onClick = {
                    try {
                        // AOSP 设置入口（文档常量 ACTION_MANAGE_APP_PROMOTED_NOTIFICATIONS 实际不存在，
                        // 真实存在的是 ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS）
                        context.startActivity(
                            Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
                                .putExtra("app_package", context.packageName),
                        )
                    } catch (e: Exception) {
                        Toast.makeText(
                            context,
                            "本系统未提供该设置页，请去 设置→通知与控制中心→流体云 查找小河滴答",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }) { Text("实时更新设置") }
            },
            dismissButton = {
                TextButton(onClick = { showDiag = false }) { Text("关闭") }
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // ── 标题 ──
            Text(
                "帮助与反馈",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(16.dp))

            // ── 使用说明 ──
            Text(
                "使用方法",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))

            val steps = listOf(
                "1. 首次使用需通过校园统一认证登录",
                "2. 点击右下角 ⊕ 按钮扫描饮水机二维码",
                "3. 扫描后设备自动保存到设备列表",
                "4. 点击设备卡片即可进入开阀控制页面",
                "5. 长按或点击 ✏️ 可为设备自定义名称",
                "6. 点击 ⭐ 可收藏常用设备",
                "7. 添加桌面 Widget 可一键直达开阀页",
            )
            steps.forEach { step ->
                Text(
                    step,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }

            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(20.dp))

            // ── 应用更新 ──
            Text(
                "应用更新",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))

            // 自动检测更新开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "自动检测更新",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "开启后每48小时自动检查新版本",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoCheckUpdate,
                    onCheckedChange = { updateViewModel.toggleAutoCheckUpdate(it) },
                )
            }

            Spacer(Modifier.height(8.dp))

            // 流体云通知开关
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "流体云通知",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "扫码绑定设备时在状态栏显示流体云胶囊（仅 Android 16 / ColorOS 16 生效）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = fluidCloudEnabled,
                    onCheckedChange = { viewModel.setFluidCloudEnabled(it) },
                )
            }

            Spacer(Modifier.height(8.dp))

            // 流体云诊断（测试排查用）
            TextButton(onClick = {
                showDiag = true
                if (diagText == null) {
                    diagScope.launch { diagText = viewModel.runFluidCloudDiagnostics() }
                }
            }) {
                Text("流体云诊断（排查胶囊不显示）")
            }

            Spacer(Modifier.height(8.dp))

            // 当前版本 + 手动检查
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "当前版本：v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { updateViewModel.manualCheck() }) {
                    Text("检查更新", style = MaterialTheme.typography.bodySmall)
                }
            }

            // 手动检查的即时反馈（检查中 / 已是最新版本）
            when (updateState) {
                UpdateUiState.Checking -> Text(
                    "正在检查更新…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                UpdateUiState.AlreadyLatest -> Text(
                    "已是最新版本",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                else -> {}
            }

            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(20.dp))

            // ── 联系开发者 ──
            Text(
                "联系开发者",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))

            Image(
                painter = painterResource(R.drawable.wechat_qr),
                contentDescription = "微信二维码",
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "微信扫码添加开发者",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(16.dp))

            // ── 意见反馈 ──
            Text(
                "意见反馈",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Default.Email,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "邮箱：1079648697@qq.com",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "如有问题或建议，请发送邮件至上方邮箱",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 重命名对话框
// ═══════════════════════════════════════════════════════════

@Composable
private fun RenameDialog(
    title: String = "修改设备名称",
    currentName: String,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text(title) },
        text = {
            Column {
                Text(
                    "为设备设置一个便于辨识的名称",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = currentName,
                    onValueChange = onNameChange,
                    label = { Text("设备名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = currentName.isNotBlank(),
            ) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
