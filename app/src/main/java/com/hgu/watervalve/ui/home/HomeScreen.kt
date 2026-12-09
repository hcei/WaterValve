package com.hgu.watervalve.ui.home

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import com.hgu.watervalve.data.repository.ValveControlRepository
import com.hgu.watervalve.domain.model.Device
import com.hgu.watervalve.ui.glass.GlassButton
import com.hgu.watervalve.ui.glass.GlassDialog
import com.hgu.watervalve.ui.glass.GlassDropdownMenu
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassMenuItem
import com.hgu.watervalve.ui.glass.GlassSurface
import com.hgu.watervalve.ui.glass.LocalGlassSettings
import com.hgu.watervalve.ui.glass.glassListCard
import com.hgu.watervalve.ui.SessionStatus
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import com.hgu.watervalve.ui.update.UpdateViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 主页入口：委托给同层兄弟拓扑主壳层 [MainShellScreen]。
 *
 * @param onLogout 退出登录回调
 * @param showHelpInitially 首次使用自动弹出引导提示（仅在首次为 true）
 */
@Composable
fun HomeScreen(
    onLogout: (() -> Unit)? = null,
    sessionStatus: SessionStatus = SessionStatus.Authenticated,
    isLoginModalOpen: Boolean = false,
    isPreviewModalOpen: Boolean = false,
    loginResetTick: Int = 0,
    onOpenLoginModal: () -> Unit = {},
    onDismissLoginModal: () -> Unit = {},
    onOpenPreviewLoginModal: () -> Unit = {},
    onLoginSuccess: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
    updateViewModel: UpdateViewModel = hiltViewModel(),
    showHelpInitially: Boolean = false,
) {
    MainShellScreen(
        onLogout = onLogout,
        sessionStatus = sessionStatus,
        isLoginModalOpen = isLoginModalOpen,
        isPreviewModalOpen = isPreviewModalOpen,
        loginResetTick = loginResetTick,
        onOpenLoginModal = onOpenLoginModal,
        onDismissLoginModal = onDismissLoginModal,
        onOpenPreviewLoginModal = onOpenPreviewLoginModal,
        onLoginSuccess = onLoginSuccess,
        viewModel = viewModel,
        updateViewModel = updateViewModel,
        showHelpInitially = showHelpInitially,
    )
}

// ═══════════════════════════════════════════════════════════
// 一期「设备」Tab 内容体
// ═══════════════════════════════════════════════════════════

@Composable
internal fun DevicesTabContent(
    devices: List<Device>,
    topPadding: Dp,
    bottomPadding: Dp,
    onScanClick: (Rect?) -> Unit,
    onDeviceClick: (Device, Rect?) -> Unit,
    onToggleFavorite: (Device) -> Unit,
    onRequestRename: (Device) -> Unit,
    onRequestDelete: (Device) -> Unit,
    onUpdateFavoriteOrder: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    isAuthenticated: Boolean = true,
    showPlaceholderBackdrop: Boolean = false,
    onLoginClick: () -> Unit = {},
    onDraggingChange: (Boolean) -> Unit = {},
    hiddenDeviceIdProvider: () -> String? = { null },
    allowBoundsCaptureProvider: () -> Boolean = { true },
    onDeviceBoundsUpdated: (String, Rect) -> Unit = { _, _ -> },
    onDeviceBoundsDisposed: (String) -> Unit = {},
) {
    // ── 收藏设备拖拽排序状态 ──
    val settings = LocalGlassSettings.current
    val listState = rememberLazyListState()
    val dragState = remember { DeviceDragState() }
    dragState.currentDevices = devices
    val displayDevices = dragState.previewDevices ?: devices

    LaunchedEffect(dragState.isDragging) {
        onDraggingChange(dragState.isDragging)
    }
    DisposableEffect(Unit) {
        onDispose { onDraggingChange(false) }
    }

    LaunchedEffect(devices) {
        val preview = dragState.previewDevices ?: return@LaunchedEffect
        if (dragState.draggingId != null) return@LaunchedEffect
        val currentIds = devices.map { it.id }
        val previewIds = preview.map { it.id }
        if (currentIds == previewIds || currentIds.toSet() != previewIds.toSet()) {
            dragState.clearPreview()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (devices.isEmpty()) {
            Crossfade(
                targetState = showPlaceholderBackdrop,
                animationSpec = if (settings.reduceMotion) tween(0) else tween(220),
                label = "emptyOrPlaceholderDevices",
            ) { usePlaceholder ->
                if (usePlaceholder) {
                    PlaceholderDevicesBackdrop(
                        topPadding = topPadding,
                        bottomPadding = bottomPadding,
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        EmptyState(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(top = topPadding, bottom = bottomPadding),
                            isAuthenticated = isAuthenticated,
                            onScanClick = onScanClick,
                            onLoginClick = onLoginClick,
                        )
                    }
                }
            }
        } else {
            // 严格保持所有收藏设备卡片连续排列，不在其间插入任何 Header，确保 DeviceDragSort 精确重排
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                userScrollEnabled = !dragState.isDragging,
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = topPadding,
                    bottom = bottomPadding,
                ),
            ) {
                items(displayDevices, key = { it.id }) { device ->
                    val isDragTarget = dragState.draggingId == device.id
                    var cardBounds by remember(device.id) { mutableStateOf<Rect?>(null) }
                    DisposableEffect(device.id) {
                        onDispose { onDeviceBoundsDisposed(device.id) }
                    }
                    DeviceCard(
                        device = device,
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = null,
                                fadeOutSpec = null,
                                placementSpec = if (isDragTarget || settings.reduceMotion) {
                                    null
                                } else {
                                    spring(dampingRatio = 0.84f, stiffness = 420f)
                                },
                            )
                            .zIndex(if (isDragTarget) 1f else 0f)
                            .onGloballyPositioned { coords ->
                                // 仅在无转场缩放时记录 1.0x 原位坐标，防止底层退后缩放污染收束落点
                                if (allowBoundsCaptureProvider()) {
                                    val b = coords.boundsInRoot()
                                    if (b.width > 1f && b.height > 1f) {
                                        cardBounds = b
                                        onDeviceBoundsUpdated(device.id, b)
                                    }
                                }
                            }
                            .graphicsLayer {
                                val isHiddenSource = hiddenDeviceIdProvider() == device.id
                                alpha = if (isHiddenSource) 0f else 1f
                                translationY = if (isDragTarget) dragState.dragOffsetY else 0f
                                val scale = if (isDragTarget) 1.03f else 1f
                                scaleX = scale
                                scaleY = scale
                            }
                            .then(
                                if (device.isFavorite) {
                                    Modifier.pointerInput(device.id) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { dragState.startDrag(device.id) },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragState.onDragDelta(dragAmount.y, listState)
                                            },
                                            onDragEnd = {
                                                dragState.endDrag()?.let(onUpdateFavoriteOrder)
                                            },
                                            onDragCancel = {
                                                dragState.endDrag()?.let(onUpdateFavoriteOrder)
                                            },
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                        isDragging = isDragTarget,
                        onClick = { onDeviceClick(device, cardBounds) },
                        onToggleFavorite = { onToggleFavorite(device) },
                        onRename = { onRequestRename(device) },
                        onDelete = { onRequestDelete(device) },
                    )
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 空状态
// ═══════════════════════════════════════════════════════════

@Composable
private fun PlaceholderDevicesBackdrop(
    topPadding: Dp,
    bottomPadding: Dp,
) {
    val glacier = LocalGlacierColors.current
    val titleFill = glacier.textPrimary.copy(alpha = if (glacier.isDark) 0.16f else 0.12f)
    val subFill = glacier.textSecondary.copy(alpha = if (glacier.isDark) 0.13f else 0.10f)
    val widths = remember { listOf(0.56f to 0.36f, 0.48f to 0.42f, 0.62f to 0.32f, 0.44f to 0.38f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = topPadding,
                bottom = bottomPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        widths.forEachIndexed { idx, (titleFraction, subFraction) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassListCard()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (idx < 2) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(glacier.primary.copy(alpha = if (glacier.isDark) 0.28f else 0.22f)),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            glacier.primary.copy(
                                alpha = if (glacier.isDark) {
                                    if (idx < 2) 0.26f else 0.16f
                                } else {
                                    if (idx < 2) 0.18f else 0.11f
                                },
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WaterDrop,
                        contentDescription = null,
                        tint = glacier.primary.copy(alpha = 0.55f),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(titleFraction)
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(titleFill),
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(subFraction)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(subFill),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(subFill),
                )
            }
        }
    }
}

@Composable
private fun EmptyState(
    modifier: Modifier = Modifier,
    isAuthenticated: Boolean = true,
    onScanClick: (Rect?) -> Unit,
    onLoginClick: () -> Unit = {},
) {
    val glacier = LocalGlacierColors.current
    var scanButtonBounds by remember { mutableStateOf<Rect?>(null) }
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GlassSurface(
            modifier = Modifier.size(92.dp),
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
                    modifier = Modifier.size(44.dp),
                    tint = glacier.primary,
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = if (isAuthenticated) "还没有设备" else "尚未登录校园账号",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = glacier.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (isAuthenticated) {
                "扫描饮水机二维码，临时使用或收藏设备"
            } else {
                "登录后即可同步收藏设备并一键开启饮水机"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = glacier.textSecondary,
        )
        Spacer(Modifier.height(24.dp))
        GlassButton(
            onClick = {
                if (isAuthenticated) onScanClick(scanButtonBounds) else onLoginClick()
            },
            modifier = Modifier.onGloballyPositioned { coords ->
                val b = coords.boundsInRoot()
                if (b.width > 1f && b.height > 1f) scanButtonBounds = b
            },
            material = GlassMaterial.Tinted,
            tintColor = glacier.primary,
            useBackdropBlur = false,
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
        ) {
            Icon(
                imageVector = if (isAuthenticated) Icons.Default.QrCodeScanner else Icons.AutoMirrored.Filled.Login,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isAuthenticated) "扫码使用设备" else "登录校园账号",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 设备卡片（禁用 hazeEffect / RuntimeShader / glassPressStretch）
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
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    var menuExpanded by remember { mutableStateOf(false) }
    var menuEverOpened by remember { mutableStateOf(false) }
    var moreAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var menuMorphProgress by remember { mutableFloatStateOf(0f) }

    val favoriteProgress by animateFloatAsState(
        targetValue = if (device.isFavorite) 1f else 0f,
        animationSpec = if (settings.reduceMotion) tween(0) else tween(260),
        label = "deviceFavoriteAvatar",
    )

    val sn = remember(device.qrContent) {
        ValveControlRepository.extractDeviceSn(device.qrContent)
    }
    val subLine = remember(device.id, sn, device.lastUsedAt) {
        val codeLabel = if (!sn.isNullOrBlank()) "SN $sn" else "设备 #${device.id.take(8).uppercase()}"
        if (device.lastUsedAt > 0L) "$codeLabel · ${formatTime(device.lastUsedAt)}" else codeLabel
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassListCard(isDragging = isDragging)
            .clickable(onClick = onClick),
    ) {
        DeviceCardBodyRow(
            device = device,
            subLine = subLine,
            favoriteProgress = favoriteProgress,
            animateStar = true,
            moreSlot = {
                // 收藏/取消收藏、重命名与删除统一收纳至 Glisse 水滴玻璃菜单
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .onGloballyPositioned { coordinates ->
                            moreAnchorBounds = coordinates.boundsInRoot()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(
                        onClick = {
                            menuEverOpened = true
                            menuExpanded = true
                        },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "更多操作",
                            tint = glacier.textSecondary.copy(alpha = 0.78f),
                            modifier = Modifier.graphicsLayer {
                                alpha = 1f - (menuMorphProgress / 0.08f).coerceIn(0f, 1f)
                            },
                        )
                    }
                }
            },
        )
    }

    if (menuEverOpened) {
        val menuItems = remember(device.isFavorite, glacier.primary, onToggleFavorite, onRename, onDelete) {
            listOf(
                if (device.isFavorite) {
                    GlassMenuItem(
                        label = "取消收藏",
                        icon = Icons.Outlined.StarBorder,
                        onClick = onToggleFavorite,
                    )
                } else {
                    GlassMenuItem(
                        label = "收藏设备",
                        icon = Icons.Filled.Star,
                        tintColor = glacier.primary,
                        onClick = onToggleFavorite,
                    )
                },
                GlassMenuItem(
                    label = "重命名",
                    icon = Icons.Default.Edit,
                    onClick = onRename,
                ),
                GlassMenuItem(
                    label = "删除",
                    icon = Icons.Default.Delete,
                    isDestructive = true,
                    dividerBefore = true,
                    onClick = onDelete,
                ),
            )
        }
        GlassDropdownMenu(
            expanded = menuExpanded,
            anchorBounds = moreAnchorBounds,
            onDismissRequest = { menuExpanded = false },
            triggerIcon = Icons.Default.MoreVert,
            onMorphProgress = { menuMorphProgress = it },
            items = menuItems,
        )
    }
}

/**
 * 设备卡片 1:1 像素级静态复刻层（供设备卡片 ↔ 独立开阀页容器变形使用，确保收束末帧零切换跳变）。
 */
@Composable
internal fun DeviceCardMorphMirror(
    device: Device,
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    val sn = remember(device.qrContent) {
        ValveControlRepository.extractDeviceSn(device.qrContent)
    }
    val subLine = remember(device.id, sn, device.lastUsedAt) {
        val codeLabel = if (!sn.isNullOrBlank()) "SN $sn" else "设备 #${device.id.take(8).uppercase()}"
        if (device.lastUsedAt > 0L) "$codeLabel · ${formatTime(device.lastUsedAt)}" else codeLabel
    }

    Box(
        modifier = modifier.glassListCard(isDragging = false),
        contentAlignment = Alignment.CenterStart,
    ) {
        DeviceCardBodyRow(
            device = device,
            subLine = subLine,
            favoriteProgress = if (device.isFavorite) 1f else 0f,
            animateStar = false,
            moreSlot = {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = null,
                        tint = glacier.textSecondary.copy(alpha = 0.78f),
                    )
                }
            },
        )
    }
}

@Composable
private fun DeviceCardBodyRow(
    device: Device,
    subLine: String,
    favoriteProgress: Float,
    animateStar: Boolean,
    moreSlot: @Composable () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 6.dp, top = 13.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (animateStar) {
            FavoriteStarBadge(
                deviceId = device.id,
                isFavorite = device.isFavorite,
            )
        } else if (device.isFavorite) {
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(32.dp)
                    .padding(end = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    tint = glacier.primary,
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        // 左侧水滴徽标：收藏设备平滑点亮冰川水蓝渐变微光环
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .drawBehind {
                    val p = favoriteProgress.coerceIn(0f, 1f)
                    val normalBg = if (glacier.isDark) {
                        Color.White.copy(alpha = 0.08f)
                    } else {
                        glacier.primary.copy(alpha = 0.08f)
                    }
                    if (p < 0.99f) {
                        drawCircle(color = normalBg.copy(alpha = normalBg.alpha * (1f - p)))
                    }
                    if (p > 0.01f) {
                        drawCircle(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    glacier.primary.copy(alpha = (if (glacier.isDark) 0.28f else 0.16f) * p),
                                    glacier.secondary.copy(alpha = (if (glacier.isDark) 0.18f else 0.10f) * p),
                                ),
                            ),
                        )
                        drawCircle(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    glacier.primary.copy(alpha = 0.72f * p),
                                    glacier.secondary.copy(alpha = 0.40f * p),
                                ),
                            ),
                            radius = size.minDimension * 0.5f - 0.6.dp.toPx(),
                            style = Stroke(width = 1.2.dp.toPx()),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.WaterDrop,
                contentDescription = null,
                tint = lerp(glacier.textSecondary, glacier.primary, favoriteProgress.coerceIn(0f, 1f)),
                modifier = Modifier.size(22.dp),
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.customName.ifBlank { device.name.ifBlank { "饮水机设备" } },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = glacier.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = subLine,
                style = MaterialTheme.typography.bodySmall,
                color = glacier.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        moreSlot()
    }
}

/**
 * 收藏标志（仅在已收藏时展示，未收藏时平滑收拢至 0 宽）：
 * - 入场（Telegram 风格）：占位平滑展开 + 星星逆时针俏皮弹跳（轻过冲弹簧）+ 一次性冰川星芒粒子与微光环爆发；
 * - 退场（Telegram 风格）：星星顺时针微旋缩放淡出 + 占位弹簧收拢；
 * - 首次加载与列表复用直落稳态，绝不误播烟花且严格维持 Zero Idle Cost。
 */
@Composable
internal fun FavoriteStarBadge(
    deviceId: String,
    isFavorite: Boolean,
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val haptics = LocalHapticFeedback.current

    var lastFavorite by remember(deviceId) { mutableStateOf(isFavorite) }
    val widthProgress = remember(deviceId) { Animatable(if (isFavorite) 1f else 0f) }
    val starScale = remember(deviceId) { Animatable(if (isFavorite) 1f else 0f) }
    val starAlpha = remember(deviceId) { Animatable(if (isFavorite) 1f else 0f) }
    val starRotation = remember(deviceId) { Animatable(0f) }
    val burstProgress = remember(deviceId) { Animatable(0f) }

    LaunchedEffect(deviceId, isFavorite) {
        if (isFavorite == lastFavorite) return@LaunchedEffect
        lastFavorite = isFavorite

        if (settings.reduceMotion) {
            burstProgress.snapTo(0f)
            starRotation.snapTo(0f)
            widthProgress.snapTo(if (isFavorite) 1f else 0f)
            starScale.snapTo(if (isFavorite) 1f else 0f)
            starAlpha.snapTo(if (isFavorite) 1f else 0f)
            return@LaunchedEffect
        }

        if (isFavorite) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            // 出场：先置初始张力态，再并行展开占位、弹簧弹跳、俏皮回正与一次性星芒粒子
            starScale.snapTo(0.18f)
            starAlpha.snapTo(0f)
            starRotation.snapTo(-42f)
            burstProgress.snapTo(0f)

            launch {
                widthProgress.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 420f))
            }
            launch {
                starAlpha.animateTo(1f, tween(durationMillis = 120, easing = FastOutSlowInEasing))
            }
            launch {
                starScale.animateTo(1f, spring(dampingRatio = 0.46f, stiffness = 540f))
            }
            launch {
                starRotation.animateTo(0f, spring(dampingRatio = 0.54f, stiffness = 460f))
            }
            launch {
                burstProgress.animateTo(1f, tween(durationMillis = 440, easing = FastOutSlowInEasing))
                burstProgress.snapTo(0f)
            }
        } else {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            // 退场：星星顺时针轻旋缩隐，紧接着收拢占位宽让左侧文案舒展回填
            burstProgress.snapTo(0f)
            launch {
                starRotation.animateTo(34f, tween(durationMillis = 190, easing = FastOutLinearInEasing))
                starRotation.snapTo(0f)
            }
            launch {
                starScale.animateTo(0f, tween(durationMillis = 190, easing = FastOutLinearInEasing))
            }
            launch {
                starAlpha.animateTo(0f, tween(durationMillis = 160, easing = FastOutLinearInEasing))
            }
            launch {
                delay(65L)
                widthProgress.animateTo(0f, spring(dampingRatio = 0.86f, stiffness = 440f))
            }
        }
    }

    val widthFrac = widthProgress.value.coerceIn(0f, 1f)
    if (widthFrac <= 0.002f && starAlpha.value <= 0.002f && burstProgress.value <= 0.002f) {
        return
    }

    val targetSlotWidth = 28.dp
    val currentWidth = targetSlotWidth * widthFrac

    Box(
        modifier = modifier
            .width(currentWidth)
            .height(32.dp)
            .padding(end = 6.dp * widthFrac)
            .drawBehind {
                val b = burstProgress.value
                if (b <= 0.002f || b >= 0.998f) return@drawBehind
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f

                // 1. 冰川蓝微光涟漪环（前 65% 完成扩张与消散）
                val ringT = (b / 0.65f).coerceIn(0f, 1f)
                if (ringT < 1f) {
                    val ringRadius = lerp(4.dp.toPx(), 16.dp.toPx(), ringT)
                    val ringAlpha = (1f - ringT) * (1f - ringT) * if (glacier.isDark) 0.55f else 0.42f
                    drawCircle(
                        color = glacier.primary.copy(alpha = ringAlpha),
                        radius = ringRadius,
                        center = Offset(cx, cy),
                        style = Stroke(width = lerp(1.8.dp.toPx(), 0.4.dp.toPx(), ringT)),
                    )
                }

                // 2. Telegram 风格 7 颗错落星芒微粒（径向飞散 + 缩隐）
                val particleCount = 7
                for (i in 0 until particleCount) {
                    val angleRad = (-90.0 + i * (360.0 / particleCount) + if (i % 2 == 0) 8.0 else -6.0) * PI / 180.0
                    val isMajor = (i % 2 == 0)
                    val localT = ((b - if (isMajor) 0f else 0.06f) / 0.88f).coerceIn(0f, 1f)
                    if (localT <= 0f || localT >= 1f) continue
                    val dist = lerp(
                        3.dp.toPx(),
                        (if (isMajor) 17.5.dp else 13.5.dp).toPx(),
                        1f - (1f - localT) * (1f - localT),
                    )
                    val px = cx + (cos(angleRad) * dist).toFloat()
                    val py = cy + (sin(angleRad) * dist).toFloat()
                    val dotScale = if (localT < 0.25f) localT / 0.25f else 1f - (localT - 0.25f) / 0.75f
                    val dotRadius = (if (isMajor) 2.2.dp else 1.5.dp).toPx() * dotScale.coerceIn(0f, 1f)
                    val dotColor = when (i % 3) {
                        0 -> glacier.primary
                        1 -> glacier.secondary
                        else -> if (glacier.isDark) Color(0xFFBFE6FF) else Color(0xFF38BDF8)
                    }
                    if (dotRadius > 0.2f) {
                        drawCircle(
                            color = dotColor.copy(alpha = (1f - localT * 0.9f).coerceIn(0f, 1f)),
                            radius = dotRadius,
                            center = Offset(px, py),
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Star,
            contentDescription = "已收藏",
            tint = glacier.primary,
            modifier = Modifier
                .size(19.dp)
                .graphicsLayer {
                    scaleX = starScale.value.coerceAtLeast(0f)
                    scaleY = starScale.value.coerceAtLeast(0f)
                    rotationZ = starRotation.value
                    alpha = starAlpha.value.coerceIn(0f, 1f)
                },
        )
    }
}

// ═══════════════════════════════════════════════════════════
// 同 Window 重命名玻璃对话框
// ═══════════════════════════════════════════════════════════

@Composable
internal fun RenameGlassDialog(
    title: String = "修改设备名称",
    currentName: String,
    onNameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    GlassDialog(
        onDismissRequest = onDismiss,
        title = title,
        icon = {
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = null,
                tint = glacier.primary,
                modifier = Modifier.size(28.dp),
            )
        },
        content = {
            Text(
                text = "为设备设置一个便于辨识的名称",
                style = MaterialTheme.typography.bodyMedium,
                color = glacier.textSecondary,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = currentName,
                onValueChange = onNameChange,
                label = { Text("设备名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        dismissButton = {
            GlassButton(
                onClick = onDismiss,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("取消")
            }
        },
        confirmButton = {
            GlassButton(
                onClick = onConfirm,
                enabled = currentName.isNotBlank(),
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text("确定")
            }
        },
    )
}

// ═══════════════════════════════════════════════════════════
// 工具
// ═══════════════════════════════════════════════════════════

private val HOME_DATE_FORMAT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
}

private fun formatTime(timestamp: Long): String {
    if (timestamp <= 0) return ""
    val now = System.currentTimeMillis()
    val diff = now - timestamp
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        diff < 86_400_000 -> "${diff / 3_600_000} 小时前"
        else -> HOME_DATE_FORMAT.get()?.format(Date(timestamp)) ?: ""
    }
}
