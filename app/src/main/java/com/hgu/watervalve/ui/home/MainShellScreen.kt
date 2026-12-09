package com.hgu.watervalve.ui.home

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessTimeFilled
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hgu.watervalve.domain.model.Device
import com.hgu.watervalve.ui.glass.ContainerMorphMode
import com.hgu.watervalve.ui.glass.GlassButton
import com.hgu.watervalve.ui.glass.GlassContainerMorphOverlay
import com.hgu.watervalve.ui.glass.GlassDialog
import com.hgu.watervalve.ui.glass.GlassFloatingTabBar
import com.hgu.watervalve.ui.glass.GlassIconButton
import com.hgu.watervalve.ui.glass.GlassLiquidCircleButton
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassOverlayController
import com.hgu.watervalve.ui.glass.GlassOverlayHost
import com.hgu.watervalve.ui.glass.GlassTabItem
import com.hgu.watervalve.ui.glass.GlassTokens
import com.hgu.watervalve.ui.glass.GlassTopBarScrim
import com.hgu.watervalve.ui.SessionStatus
import com.hgu.watervalve.ui.glass.LocalGlassOverlayController
import com.hgu.watervalve.ui.glass.LocalGlassSettings
import com.hgu.watervalve.ui.glass.LocalHazeState
import com.hgu.watervalve.ui.glass.ModalGlassTuning
import com.hgu.watervalve.ui.glass.SessionRestoringPill
import com.hgu.watervalve.ui.glass.TransitionGlassTuning
import com.hgu.watervalve.ui.glass.BackdropBlurEffectHolder
import com.hgu.watervalve.ui.glass.glassHazeSource
import com.hgu.watervalve.ui.glass.rememberGlassContainerTransitionState
import com.hgu.watervalve.ui.glass.rememberGlassHazeState
import com.hgu.watervalve.ui.glass.rememberGlassModalBackdropController
import com.hgu.watervalve.ui.login.LoginModalOverlay
import com.hgu.watervalve.ui.record.RecordViewModel
import com.hgu.watervalve.ui.record.RecordsTabContent
import com.hgu.watervalve.ui.theme.GlacierAmbientBackground
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import com.hgu.watervalve.ui.update.UpdateDialog
import com.hgu.watervalve.ui.update.UpdateViewModel
import com.hgu.watervalve.ui.valve.NativeValveControlPage
import com.hgu.watervalve.ui.valve.ValveViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

private enum class MainTab(val title: String) {
    Devices("我的设备"),
    Records("开阀记录"),
    Settings("设置"),
}

/**
 * 主壳层：严格采用同层 4-Sibling 兄弟树拓扑。
 *
 * 性能设计：
 * - 滑动全程通过 draw-phase `graphicsLayer {}` 与 lambda provider 驱动，主壳层与 3 页内容 0 重组；
 * - 首帧上屏后空闲帧预热全部 3 个 Tab 与 `wechat_qr` 位图，消除冷启首滑突击组合掉帧；
 * - 底栏拖动通过 `Channel.CONFLATED` 节流同步 `HorizontalPager`，松手统一对齐目标页根除卡半屏。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainShellScreen(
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
    recordViewModel: RecordViewModel = hiltViewModel(),
    valveViewModel: ValveViewModel = hiltViewModel(),
    showHelpInitially: Boolean = false,
) {
    val glacier = LocalGlacierColors.current
    val glassSettings = LocalGlassSettings.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val devices by viewModel.devices.collectAsState()
    val records by recordViewModel.records.collectAsState()
    val isBanned by viewModel.isBanned.collectAsState()
    val banReason by viewModel.banReason.collectAsState()
    val pendingRenameDeviceId by viewModel.pendingRenameDeviceId.collectAsState()
    val scanButtonLiquidGlass by viewModel.scanButtonLiquidGlass.collectAsState()

    val selectedTabState = rememberSaveable { mutableStateOf(MainTab.Devices) }
    val initialPage = remember { Snapshot.withoutReadObservation { selectedTabState.value.ordinal } }
    val pagerState = rememberPagerState(initialPage = initialPage) { MainTab.entries.size }
    var beyondPageCount by remember { mutableIntStateOf(1) }

    var isTabBarDragging by remember { mutableStateOf(false) }
    var isDeviceDragging by remember { mutableStateOf(false) }
    var tabBarAnimatingTarget by remember { mutableStateOf<Int?>(null) }
    var pagerScrollJob by remember { mutableStateOf<Job?>(null) }
    val barDragChannel = remember { Channel<Float>(Channel.CONFLATED) }

    fun selectTab(target: MainTab, animate: Boolean = true) {
        selectedTabState.value = target
        val pageIdx = target.ordinal
        tabBarAnimatingTarget = pageIdx
        pagerScrollJob?.cancel()
        pagerScrollJob = scope.launch {
            try {
                if (!animate || glassSettings.reduceMotion) {
                    pagerState.scrollToPage(pageIdx)
                } else {
                    pagerState.animateScrollToPage(
                        page = pageIdx,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 320f),
                    )
                }
            } finally {
                if (tabBarAnimatingTarget == pageIdx) tabBarAnimatingTarget = null
            }
        }
    }

    // 首帧后空闲帧预加载第 3 页与二维码位图，避免首次左滑中途突击组合设置页
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        beyondPageCount = MainTab.entries.size - 1
        WechatQrBitmapCache.preload(context)
    }

    // 单协程 conflated 消费底栏拖动进度，避免 240Hz 触控反复 cancel/launch 协程
    LaunchedEffect(pagerState) {
        for (frac in barDragChannel) {
            val clamped = frac.coerceIn(0f, (MainTab.entries.size - 1).toFloat())
            val targetPage = clamped.roundToInt().coerceIn(0, MainTab.entries.size - 1)
            val offset = (clamped - targetPage).coerceIn(-0.5f, 0.5f)
            pagerState.scrollToPage(targetPage, offset)
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { page ->
            if (!isTabBarDragging && tabBarAnimatingTarget == null) {
                selectedTabState.value = MainTab.entries[page]
            }
        }
    }

    // ── 扫码 App 展开 & 设备卡片变形开阀页转场控制器 ──
    val scanTransition = rememberGlassContainerTransitionState()
    var scanButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var scanAnchorRect by remember { mutableStateOf<Rect?>(null) }
    val scanCircleCornerPx = with(density) { (GlassTokens.ControlXl / 2f).toPx() }
    val scanPillCornerPx = with(density) { 24.dp.toPx() }
    var scanAnchorCornerPx by remember { mutableFloatStateOf(scanCircleCornerPx) }

    val valveTransition = rememberGlassContainerTransitionState()
    var activeValveDevice by remember { mutableStateOf<Device?>(null) }
    var activeValveAnchorRect by remember { mutableStateOf<Rect?>(null) }
    val deviceCardBounds = remember { mutableMapOf<String, Rect>() }
    val cardCornerRadiusPx = with(density) { GlassTokens.ListCardRadius.toPx() }
    val dragDismissThresholdPx = with(density) { TransitionGlassTuning.dragDismissThresholdDp.dp.toPx() }
    val backdropBlurMaxPx = with(density) { TransitionGlassTuning.backdropBlurDp.dp.toPx() }

    var showOnboardingWelcome by remember { mutableStateOf(false) }
    var showDevQr by remember { mutableStateOf(false) }
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var clearRememberedStudentId by remember { mutableStateOf(false) }
    var showClearRecordsConfirm by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Device?>(null) }
    var renameTarget by remember { mutableStateOf<Device?>(null) }
    var renameText by remember { mutableStateOf("") }
    var namingText by remember { mutableStateOf("") }
    val isLoggingOut by viewModel.isLoggingOut.collectAsState()

    val isAuthenticated = sessionStatus is SessionStatus.Authenticated
    val isRestoring = sessionStatus is SessionStatus.Restoring
    val isUnauthenticated = sessionStatus is SessionStatus.Unauthenticated
    val networkRetryBanner = (sessionStatus as? SessionStatus.Unauthenticated)?.networkRetryBanner == true
    val isAnyLoginModalOpen = isPreviewModalOpen || (isUnauthenticated && isLoginModalOpen)

    val shellHazeState = rememberGlassHazeState()
    val overlayController = remember { GlassOverlayController() }
    val modalBackdropController = rememberGlassModalBackdropController()
    var activeNoticeToast by remember { mutableStateOf<Toast?>(null) }

    fun showBriefToast(msg: String) {
        activeNoticeToast?.cancel()
        activeNoticeToast = Toast.makeText(context, msg, Toast.LENGTH_SHORT).also { it.show() }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val launchQrScan: (Rect?) -> Unit = { customAnchor ->
        when {
            isRestoring -> showBriefToast("正在恢复校园会话，请稍候")
            isBanned -> showBriefToast("账号已被封禁，暂时无法扫码")
            !isAuthenticated -> onOpenLoginModal()
            !scanTransition.isTargetExpanded && !valveTransition.isTargetExpanded -> {
                if (Build.VERSION.SDK_INT >= 33) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                scanAnchorRect = customAnchor ?: scanButtonBounds
                scanAnchorCornerPx = if (customAnchor != null) scanPillCornerPx else scanCircleCornerPx
                scanTransition.expand()
            }
        }
    }

    val openNativeValve: (Device, Rect?) -> Unit = { device, anchor ->
        when {
            isRestoring -> showBriefToast("正在恢复校园会话，请稍候")
            isBanned -> showBriefToast("账号已被封禁，暂时无法开阀")
            !isAuthenticated -> onOpenLoginModal()
            !scanTransition.isTargetExpanded && !valveTransition.isTargetExpanded -> {
                viewModel.markDeviceUsed(device.id)
                val displayName = device.customName.ifBlank { device.name }
                valveViewModel.bindDevice(
                    deviceId = device.id,
                    qrContent = device.qrContent,
                    fallbackName = displayName,
                    fallbackFavorite = device.isFavorite,
                )
                activeValveDevice = device
                activeValveAnchorRect = anchor ?: deviceCardBounds[device.id]
                valveTransition.expand()
            }
        }
    }

    val closeNativeValve: () -> Unit = {
        val currentId = activeValveDevice?.id
        // 收束前同步读取该卡片最新位置，确保收束精准落回列表原位（临时设备则自动居中缩隐）
        activeValveAnchorRect = currentId?.let { deviceCardBounds[it] }
        valveTransition.collapse()
    }

    // 仅在真正进入已登录态时拉取云端设备与检查更新（未登录/续签期不发请求、不强弹弹窗）
    LaunchedEffect(isAuthenticated) {
        if (isAuthenticated) {
            viewModel.onAuthenticated()
            updateViewModel.checkForUpdate()
        }
    }
    LaunchedEffect(isAuthenticated, showHelpInitially) {
        if (isAuthenticated && showHelpInitially) {
            showOnboardingWelcome = true
            viewModel.markOnboardingSeen()
        }
    }
    // 原子退登清理落盘完成后平滑切回设备 Tab，再通知上层弹出悬浮登录 Modal（不杀进程）
    LaunchedEffect(viewModel) {
        viewModel.logoutCompleted.collect {
            showOnboardingWelcome = false
            deleteTarget = null
            renameTarget = null
            scanTransition.resetImmediate()
            valveTransition.resetImmediate()
            selectTab(MainTab.Devices, animate = true)
            onLogout?.invoke()
        }
    }
    LifecycleResumeEffect(isAuthenticated) {
        viewModel.dismissFluidCloud()
        if (isAuthenticated) {
            viewModel.onForegroundResume()
        }
        onPauseOrDispose { }
    }
    LaunchedEffect(isBanned) {
        if (isBanned) {
            scanTransition.resetImmediate()
            valveTransition.resetImmediate()
            activeValveDevice = null
            activeValveAnchorRect = null
        }
    }
    LaunchedEffect(pendingRenameDeviceId) {
        namingText = pendingRenameDeviceId?.let { viewModel.deviceDisplayName(it) }.orEmpty()
    }

    MainTabBackHandler(
        selectedTabProvider = { selectedTabState.value },
        hasFullscreenOverlayProvider = { scanTransition.isVisible || valveTransition.isVisible },
        hasActiveOverlayProvider = { overlayController.hasActiveOverlay },
        onBackToDevices = { selectTab(MainTab.Devices) },
    )

    val topContentPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
    val bottomContentPadding = GlassTokens.BottomContentClearance +
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val isImeVisible = WindowInsets.isImeVisible
    val bottomBarVisibilityState = animateFloatAsState(
        targetValue = if (isImeVisible) 0f else 1f,
        animationSpec = tween(200),
        label = "bottomBarImeHide",
    )

    val tabItems = remember {
        listOf(
            GlassTabItem("设备", Icons.Filled.WaterDrop),
            GlassTabItem("记录", Icons.Filled.AccessTimeFilled),
            GlassTabItem("设置", Icons.Filled.Settings),
        )
    }

    // 稳定 lambda provider：将高频滚动偏移下沉到 GlassFloatingTabBar 的 snapshotFlow，主壳层 0 重组
    val pagerActiveProvider = remember(pagerState) {
        { pagerState.isScrollInProgress && !isTabBarDragging && tabBarAnimatingTarget == null }
    }
    val pagerFractionProvider = remember(pagerState) {
        {
            (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                .coerceIn(0f, (MainTab.entries.size - 1).toFloat())
        }
    }

    CompositionLocalProvider(
        LocalHazeState provides shellHazeState,
        LocalGlassOverlayController provides overlayController,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // ── 第 1 层 Sibling：背景采样源（GlacierAmbientBackground + 3-Tab HorizontalPager） ──
            // 展开扫码页、独立开阀页或悬浮登录 Modal 时仅做零离屏 alpha 的矩阵微缩放退后 + API 31+ 动态高斯景深模糊（静止态 null）
            val modalBlurMaxPx = with(density) { ModalGlassTuning.backdropBlurDp.dp.toPx() }
            val backdropBlurHolder = remember { BackdropBlurEffectHolder() }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val tp = if (glassSettings.reduceMotion) {
                            0f
                        } else {
                            maxOf(
                                scanTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                                valveTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                            )
                        }
                        val mp = modalBackdropController.progress
                        if (tp > 0.001f || mp > 0.001f) {
                            if (!glassSettings.reduceMotion) {
                                val sTrans = if (tp > 0.001f) lerp(1f, TransitionGlassTuning.backdropScale, tp) else 1f
                                val sModal = if (mp > 0.001f) lerp(1f, ModalGlassTuning.backdropScale, mp) else 1f
                                val s = minOf(sTrans, sModal)
                                scaleX = s
                                scaleY = s
                            }
                            val blurPx = maxOf(tp * backdropBlurMaxPx, mp * modalBlurMaxPx)
                            renderEffect = if (!glassSettings.simplified && blurPx > 0.5f) {
                                backdropBlurHolder.getOrNull(blurPx)
                            } else {
                                null
                            }
                        } else {
                            renderEffect = null
                        }
                    }
                    .glassHazeSource(shellHazeState),
            ) {
                GlacierAmbientBackground()

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = beyondPageCount,
                    userScrollEnabled = !isDeviceDragging &&
                        !isTabBarDragging &&
                        !overlayController.hasActiveOverlay &&
                        !scanTransition.isVisible &&
                        !valveTransition.isVisible,
                    key = { MainTab.entries[it].name },
                ) { pageIndex ->
                    val tab = MainTab.entries[pageIndex]
                    // 仅保留零离屏开销的矩阵微缩放（禁用 alpha < 1f，避免每页触发 14MB 全屏 saveLayerAlpha FBO）
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                if (!glassSettings.reduceMotion) {
                                    val offset = ((pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction)
                                        .absoluteValue
                                        .coerceIn(0f, 1f)
                                    val s = lerp(1f, 0.985f, offset)
                                    scaleX = s
                                    scaleY = s
                                }
                            },
                    ) {
                        when (tab) {
                            MainTab.Devices -> DevicesTabContent(
                                devices = devices,
                                topPadding = topContentPadding,
                                bottomPadding = bottomContentPadding,
                                onScanClick = launchQrScan,
                                onDeviceClick = openNativeValve,
                                onToggleFavorite = { device ->
                                    if (isAuthenticated) viewModel.toggleFavorite(device.id) else onOpenLoginModal()
                                },
                                onRequestRename = { device ->
                                    if (isAuthenticated) {
                                        renameTarget = device
                                        renameText = device.customName.ifBlank { device.name }
                                    } else {
                                        onOpenLoginModal()
                                    }
                                },
                                onRequestDelete = { device ->
                                    if (isAuthenticated) deleteTarget = device else onOpenLoginModal()
                                },
                                onUpdateFavoriteOrder = { order ->
                                    if (isAuthenticated) viewModel.updateFavoriteOrder(order)
                                },
                                isAuthenticated = isAuthenticated,
                                showPlaceholderBackdrop = !isAuthenticated &&
                                    devices.isEmpty() &&
                                    (isAnyLoginModalOpen || modalBackdropController.isVisible),
                                onLoginClick = onOpenLoginModal,
                                onDraggingChange = { isDeviceDragging = it },
                                hiddenDeviceIdProvider = {
                                    if (valveTransition.isVisible) activeValveDevice?.id else null
                                },
                                allowBoundsCaptureProvider = {
                                    !valveTransition.isVisible && !scanTransition.isVisible && !modalBackdropController.isVisible
                                },
                                onDeviceBoundsUpdated = { id, rect -> deviceCardBounds[id] = rect },
                                onDeviceBoundsDisposed = { id -> deviceCardBounds.remove(id) },
                            )

                            MainTab.Records -> RecordsTabContent(
                                topPadding = topContentPadding,
                                bottomPadding = bottomContentPadding,
                                viewModel = recordViewModel,
                            )

                            MainTab.Settings -> SettingsTabContent(
                                topPadding = topContentPadding,
                                bottomPadding = bottomContentPadding,
                                viewModel = viewModel,
                                updateViewModel = updateViewModel,
                                isAuthenticated = isAuthenticated,
                                onLogoutClick = if (onLogout != null) ({
                                    clearRememberedStudentId = false
                                    showLogoutConfirm = true
                                }) else null,
                                onLoginClick = onOpenLoginModal,
                                onPreviewLoginModal = {
                                    selectTab(MainTab.Devices, animate = true)
                                    onOpenPreviewLoginModal()
                                },
                            )
                        }
                    }
                }
            }

            // ── 第 2 层 Sibling：顶部渐隐穿透玻璃顶栏（独立作用域隔离 selectedTab 重组） ──
            MainTopBar(
                selectedTabProvider = { selectedTabState.value },
                deviceCount = devices.size,
                hasRecords = records.isNotEmpty(),
                showGuestLoginAction = isUnauthenticated && !isAnyLoginModalOpen,
                reduceMotion = glassSettings.reduceMotion,
                onClearRecordsClick = { showClearRecordsConfirm = true },
                onLoginClick = onOpenLoginModal,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        val tp = maxOf(
                            scanTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                            valveTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                        )
                        val mp = modalBackdropController.progress
                        val transAlpha = if (tp > 0.001f) (1f - tp / 0.36f).coerceIn(0f, 1f) else 1f
                        val modalAlpha = if (mp > 0.001f) lerp(1f, 0.25f, mp) else 1f
                        alpha = transAlpha * modalAlpha
                        if (!glassSettings.reduceMotion && tp > 0.001f) {
                            translationY = -tp * 18f
                        }
                    },
            )

            // ── 冷启动静默续签轻量玻璃胶囊（内嵌 Glisse Progress 流动加载条，最长 5 秒） ──
            AnimatedVisibility(
                visible = isRestoring,
                enter = if (glassSettings.reduceMotion) {
                    fadeIn(tween(120))
                } else {
                    fadeIn(tween(200)) + slideInVertically(tween(240)) { -it / 2 }
                },
                exit = if (glassSettings.reduceMotion) {
                    fadeOut(tween(100))
                } else {
                    fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 2 }
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 10.dp),
            ) {
                SessionRestoringPill(text = "正在恢复校园会话…")
            }

            // ── 第 3 层 Sibling：底部悬浮 3-Tab + 12dp + 56dp 独立扫码玻璃圆钮（保持挂载避免 IME 弹起销毁重建 AGSL/FBO） ──
            val bottomHideMaxPx = with(density) { 80.dp.toPx() }
            MainBottomBar(
                tabItems = tabItems,
                selectedIndexProvider = { selectedTabState.value.ordinal },
                scanButtonLiquidGlass = scanButtonLiquidGlass,
                pagerActiveProvider = pagerActiveProvider,
                pagerFractionProvider = pagerFractionProvider,
                onSelectTab = { selectTab(MainTab.entries[it]) },
                onBarDragStart = {
                    isTabBarDragging = true
                    pagerScrollJob?.cancel()
                    tabBarAnimatingTarget = null
                },
                onBarDragFraction = { barDragChannel.trySend(it) },
                onBarDragEnd = { target ->
                    selectTab(MainTab.entries[target], animate = true)
                    isTabBarDragging = false
                },
                onScanClick = { launchQrScan(null) },
                hideScanButtonProvider = { scanTransition.isVisible },
                allowScanBoundsCaptureProvider = { !scanTransition.isVisible && !valveTransition.isVisible && !modalBackdropController.isVisible },
                onScanButtonBoundsChanged = { rect -> scanButtonBounds = rect },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .graphicsLayer {
                        clip = false
                        val vis = bottomBarVisibilityState.value
                        val tp = maxOf(
                            scanTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                            valveTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                        )
                        val mp = modalBackdropController.progress
                        val chromeAlpha = (1f - tp / 0.36f).coerceIn(0f, 1f)
                        val modalAlpha = if (mp > 0.001f) lerp(1f, 0.20f, mp) else 1f
                        alpha = vis * chromeAlpha * modalAlpha
                        val transitionDropY = if (!glassSettings.reduceMotion) tp * 28f else 0f
                        translationY = (1f - vis) * bottomHideMaxPx + transitionDropY
                    },
            )

            // ── 转场暗化景深遮罩（静止态零绘制成本，Zero Idle Cost） ──
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val p = maxOf(
                            scanTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                            valveTransition.effectiveBackdropProgress(dragDismissThresholdPx),
                        )
                        if (p > 0.002f) {
                            drawRect(Color.Black.copy(alpha = p * TransitionGlassTuning.backdropDimAlpha))
                        }
                    },
            )

            // ── 弹窗声明式注册（全部挂载至同 Window GlassOverlayHost） ──

            renameTarget?.let { target ->
                RenameGlassDialog(
                    currentName = renameText,
                    onNameChange = { renameText = it },
                    onConfirm = {
                        viewModel.renameDevice(target.id, renameText.trim())
                        renameTarget = null
                    },
                    onDismiss = { renameTarget = null },
                )
            }

            if (isAuthenticated && pendingRenameDeviceId != null && !scanTransition.isVisible && !valveTransition.isVisible && !isAnyLoginModalOpen) {
                RenameGlassDialog(
                    title = "重命名设备",
                    currentName = namingText,
                    onNameChange = { namingText = it },
                    onConfirm = {
                        val id = pendingRenameDeviceId ?: return@RenameGlassDialog
                        viewModel.confirmRename(id, namingText.trim())
                    },
                    onDismiss = { viewModel.skipRename() },
                )
            }

            deleteTarget?.let { target ->
                val name = target.customName.ifBlank { target.name.ifBlank { "该设备" } }
                ConfirmGlassDialog(
                    title = "删除设备",
                    message = "确定删除「$name」吗？",
                    confirmText = "删除",
                    confirmTint = glacier.destructive,
                    onDismiss = { deleteTarget = null },
                    onConfirm = {
                        viewModel.deleteDevice(target)
                        deleteTarget = null
                    },
                )
            }

            if (showClearRecordsConfirm) {
                ConfirmGlassDialog(
                    title = "清空记录",
                    message = "确定要删除所有开阀记录吗？此操作不可撤销。",
                    confirmText = "清空",
                    confirmTint = glacier.destructive,
                    onDismiss = { showClearRecordsConfirm = false },
                    onConfirm = {
                        recordViewModel.deleteAll()
                        showClearRecordsConfirm = false
                    },
                )
            }

            if (showLogoutConfirm) {
                GlassDialog(
                    onDismissRequest = { if (!isLoggingOut) showLogoutConfirm = false },
                    dismissible = !isLoggingOut,
                    title = "退出登录",
                    content = {
                        Text(
                            text = "确定退出登录吗？本地账号会话与缓存设备将被清除，收藏设备可在重新登录后从云端同步恢复（外观与液态玻璃调参不受影响）。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = glacier.textSecondary,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !isLoggingOut) {
                                    clearRememberedStudentId = !clearRememberedStudentId
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = clearRememberedStudentId,
                                onCheckedChange = { if (!isLoggingOut) clearRememberedStudentId = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = glacier.primary,
                                    uncheckedColor = glacier.textSecondary,
                                ),
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "同时清除已记住的学号",
                                style = MaterialTheme.typography.bodySmall,
                                color = glacier.textPrimary,
                            )
                        }
                    },
                    dismissButton = {
                        GlassButton(
                            onClick = { showLogoutConfirm = false },
                            enabled = !isLoggingOut,
                            material = GlassMaterial.Regular,
                            shadowElevation = 0.dp,
                            useBackdropBlur = false,
                        ) {
                            Text("取消")
                        }
                    },
                    confirmButton = {
                        GlassButton(
                            onClick = {
                                showLogoutConfirm = false
                                viewModel.logout(keepStudentId = !clearRememberedStudentId)
                            },
                            enabled = !isLoggingOut,
                            material = GlassMaterial.Tinted,
                            tintColor = glacier.destructive,
                            shadowElevation = 2.dp,
                            useBackdropBlur = false,
                        ) {
                            Text(if (isLoggingOut) "正在退出…" else "退出登录")
                        }
                    },
                )
            }

            if (showOnboardingWelcome) {
                OnboardingGlassSheet(
                    onViewHelp = {
                        showOnboardingWelcome = false
                        selectTab(MainTab.Settings)
                    },
                    onDismiss = { showOnboardingWelcome = false },
                )
            }

            if (isBanned) {
                val banMsg = if (banReason.isNotBlank()) {
                    "您的账号已被管理员封禁：$banReason\n设备同步、扫码与开阀功能暂时不可用。"
                } else {
                    "您的账号因违规行为已被管理员封禁，设备同步、扫码与开阀功能暂时不可用。"
                }
                ConfirmGlassDialog(
                    title = "账号已被封禁",
                    message = banMsg,
                    confirmText = "退出登录",
                    confirmTint = glacier.destructive,
                    dismissText = "联系开发者",
                    dismissible = false,
                    onDismiss = { showDevQr = true },
                    onConfirm = {
                        viewModel.logout(keepStudentId = true)
                    },
                )
            }

            if (showDevQr) {
                GlassDialog(
                    onDismissRequest = { showDevQr = false },
                    title = "联系开发者",
                    icon = {
                        WechatQrImage(
                            width = 180.dp,
                            modifier = Modifier.clip(GlassTokens.TileShape),
                        )
                    },
                    content = {
                        Text(
                            text = "请扫描二维码添加开发者微信，或发送邮件至：1079648697@qq.com",
                            style = MaterialTheme.typography.bodyMedium,
                            color = glacier.textSecondary,
                        )
                    },
                    confirmButton = {
                        GlassButton(
                            onClick = { showDevQr = false },
                            material = GlassMaterial.Tinted,
                            tintColor = glacier.primary,
                            shadowElevation = 2.dp,
                            useBackdropBlur = false,
                        ) {
                            Text("关闭")
                        }
                    },
                )
            }

            // ── 全屏 QR 扫码（对标 ColorOS 相机 App：整屏随圆角窗口等比缩放飞出/飞回 + 按钮实体融变） ──
            val scanBaseColor = Color(0xFF07111F)
            val scanMirrorFill = if (scanButtonLiquidGlass) {
                if (glacier.isDark) Color(0xFF15253A) else Color(0xFFEAF4FF)
            } else {
                glacier.primary
            }
            val scanMirrorIconTint = if (scanButtonLiquidGlass) glacier.textPrimary else Color.White

            GlassContainerMorphOverlay(
                state = scanTransition,
                mode = ContainerMorphMode.AppLaunch,
                sourceRect = scanAnchorRect ?: scanButtonBounds,
                sourceCornerRadiusPx = scanAnchorCornerPx,
                containerBaseColor = scanBaseColor,
                enableDragToDismiss = false,
                onCollapsed = { },
                sourceMirrorContent = { gProvider ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(scanMirrorFill),
                    ) {
                        val iconSizePx = with(density) { 24.dp.toPx() }
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            tint = scanMirrorIconTint,
                            modifier = Modifier
                                .size(24.dp)
                                .graphicsLayer {
                                    val g = gProvider()
                                    val cx = g.left + g.width * 0.5f
                                    val cy = g.top + g.height * 0.5f
                                    translationX = cx - iconSizePx * 0.5f
                                    translationY = cy - iconSizePx * 0.5f
                                    val s = lerp(1f, 1.55f, g.effectiveProgress)
                                    scaleX = s
                                    scaleY = s
                                },
                        )
                    }
                },
            ) { _, _ ->
                QrScanScreen(
                    modeSelector = true,
                    isClosing = scanTransition.isClosing,
                    onScannedWithMode = { result, mode ->
                        scope.launch {
                            val device = when (mode) {
                                ScanMode.TEMP -> viewModel.onScanForTemp(result)
                                ScanMode.SAVE -> viewModel.onScanForSave(result)
                            }
                            if (device != null) {
                                if (mode == ScanMode.SAVE) {
                                    selectTab(MainTab.Devices, animate = false)
                                    viewModel.onDeviceConnected(
                                        device,
                                        isNewDevice = viewModel.pendingRenameDeviceId.value == device.id,
                                    )
                                } else {
                                    viewModel.onTempDeviceConnected(device)
                                }
                                val displayName = device.customName.ifBlank { device.name }
                                valveViewModel.bindDevice(
                                    deviceId = device.id,
                                    qrContent = device.qrContent,
                                    fallbackName = displayName,
                                    fallbackFavorite = device.isFavorite,
                                )
                                activeValveDevice = device
                                activeValveAnchorRect = null
                                scanTransition.resetImmediate()
                                valveTransition.expand()
                            }
                        }
                    },
                    onBack = { scanTransition.collapse() },
                )
            }

            // ── 独立原生开阀页（1:1 像素级双面融变：展开由列表卡片平滑融成开阀页，退出无缝凝回原卡片） ──
            val currentValveDevice = activeValveDevice
            val resolvedValveAnchor = activeValveAnchorRect ?: currentValveDevice?.let { deviceCardBounds[it.id] }
            val valveCardBaseColor = if (glacier.isDark) Color(0xFF132236) else Color(0xFFF3F8FF)

            GlassContainerMorphOverlay(
                state = valveTransition,
                mode = ContainerMorphMode.CardTransform,
                sourceRect = resolvedValveAnchor,
                sourceCornerRadiusPx = cardCornerRadiusPx,
                containerBaseColor = valveCardBaseColor,
                enableDragToDismiss = true,
                onCollapsed = {
                    valveViewModel.resetSession()
                    activeValveDevice = null
                    activeValveAnchorRect = null
                },
                sourceMirrorContent = { gProvider ->
                    val mirrorDevice = currentValveDevice
                    val mirrorRect = resolvedValveAnchor
                    if (mirrorDevice != null && mirrorRect != null && mirrorRect.width > 1f && mirrorRect.height > 1f) {
                        val cardWidthDp = with(density) { mirrorRect.width.toDp() }
                        val cardHeightDp = with(density) { mirrorRect.height.toDp() }
                        DeviceCardMorphMirror(
                            device = mirrorDevice,
                            modifier = Modifier
                                .size(width = cardWidthDp, height = cardHeightDp)
                                .graphicsLayer {
                                    val g = gProvider()
                                    transformOrigin = TransformOrigin(0f, 0f)
                                    translationX = g.left
                                    translationY = g.top
                                    val widthScale = (g.width / mirrorRect.width).coerceAtLeast(0.5f)
                                    scaleX = widthScale
                                    scaleY = widthScale
                                },
                        )
                    }
                },
            ) { _, geometryProvider ->
                NativeValveControlPage(
                    viewModel = valveViewModel,
                    onBack = closeNativeValve,
                    showDragHandle = true,
                    interceptBackHandler = !valveTransition.isClosing,
                    morphGeometryProvider = geometryProvider,
                )
            }

            // ── 悬浮式 Glisse 登录 Modal（真实未登录态 & 开发者预览态复用同一宿主） ──
            LoginModalOverlay(
                open = isAnyLoginModalOpen,
                networkRetryBanner = networkRetryBanner,
                resetTick = loginResetTick,
                backdropController = modalBackdropController,
                onDismissRequest = onDismissLoginModal,
                onLoginSuccess = onLoginSuccess,
                previewMode = isPreviewModalOpen,
            )

            // ── 第 4 层 Sibling：同 Window 浮层宿主（位于底栏与扫码之上，确保强更/封禁/登录 Modal 可见） ──
            GlassOverlayHost(controller = overlayController)

            // ── 应用更新弹窗（仅已登录态挂载，避免遮挡悬浮登录 Modal） ──
            if (isAuthenticated) {
                UpdateDialog(viewModel = updateViewModel)
            }
        }
    }
}

@Composable
private fun MainTabBackHandler(
    selectedTabProvider: () -> MainTab,
    hasFullscreenOverlayProvider: () -> Boolean,
    hasActiveOverlayProvider: () -> Boolean,
    onBackToDevices: () -> Unit,
) {
    BackHandler(
        enabled = selectedTabProvider() != MainTab.Devices &&
            !hasFullscreenOverlayProvider() &&
            !hasActiveOverlayProvider(),
        onBack = onBackToDevices,
    )
}

@Composable
private fun MainTopBar(
    selectedTabProvider: () -> MainTab,
    deviceCount: Int,
    hasRecords: Boolean,
    showGuestLoginAction: Boolean,
    reduceMotion: Boolean,
    onClearRecordsClick: () -> Unit,
    onLoginClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    val selectedTab = selectedTabProvider()
    GlassTopBarScrim(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(140)) togetherWith fadeOut(tween(100))
                    } else {
                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { dir * (it / 6) })
                            .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(160)) { -dir * (it / 6) })
                    }
                },
                label = "topBarTitle",
            ) { tab ->
                Text(
                    text = tab.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = glacier.textPrimary,
                )
            }

            if (selectedTab == MainTab.Devices && deviceCount > 0) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(glacier.primary.copy(alpha = 0.14f))
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "$deviceCount",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = glacier.primary,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (showGuestLoginAction && selectedTab == MainTab.Devices) {
                GlassButton(
                    onClick = onLoginClick,
                    material = GlassMaterial.Tinted,
                    tintColor = glacier.primary,
                    shadowElevation = 4.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = "登录",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else if (selectedTab == MainTab.Records && hasRecords) {
                GlassIconButton(
                    onClick = onClearRecordsClick,
                    size = 40.dp,
                    material = GlassMaterial.Regular,
                    shadowElevation = 4.dp,
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "清空记录",
                        tint = glacier.destructive,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MainBottomBar(
    tabItems: List<GlassTabItem>,
    selectedIndexProvider: () -> Int,
    scanButtonLiquidGlass: Boolean,
    pagerActiveProvider: () -> Boolean,
    pagerFractionProvider: () -> Float,
    onSelectTab: (Int) -> Unit,
    onBarDragStart: () -> Unit,
    onBarDragFraction: (Float) -> Unit,
    onBarDragEnd: (Int) -> Unit,
    onScanClick: () -> Unit,
    hideScanButtonProvider: () -> Boolean,
    allowScanBoundsCaptureProvider: () -> Boolean,
    onScanButtonBoundsChanged: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        GlassFloatingTabBar(
            items = tabItems,
            selectedIndex = selectedIndexProvider(),
            onSelect = onSelectTab,
            pagerActiveProvider = pagerActiveProvider,
            pagerFractionProvider = pagerFractionProvider,
            onBarDragStart = onBarDragStart,
            onBarDragFraction = onBarDragFraction,
            onBarDragEnd = onBarDragEnd,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(GlassTokens.TabBarScanGap))
        Box(
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    if (allowScanBoundsCaptureProvider()) {
                        val b = coords.boundsInRoot()
                        if (b.width > 1f && b.height > 1f) {
                            onScanButtonBoundsChanged(b)
                        }
                    }
                }
                .graphicsLayer {
                    alpha = if (hideScanButtonProvider()) 0f else 1f
                },
        ) {
            if (scanButtonLiquidGlass) {
                GlassLiquidCircleButton(onClick = onScanClick, size = GlassTokens.ControlXl, shadowElevation = 14.dp) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = "扫码使用设备", modifier = Modifier.size(24.dp))
                }
            } else {
                GlassIconButton(
                    onClick = onScanClick,
                    size = GlassTokens.ControlXl,
                    material = GlassMaterial.Tinted,
                    tintColor = glacier.primary,
                    shadowElevation = 14.dp,
                    blurRadiusOverride = 8.dp,
                    tintAlphaOverride = 0.80f,
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = "扫码使用设备", tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun ConfirmGlassDialog(
    title: String,
    message: String,
    confirmText: String,
    confirmTint: Color,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    dismissText: String = "取消",
    dismissible: Boolean = true,
) {
    val glacier = LocalGlacierColors.current
    GlassDialog(
        onDismissRequest = if (dismissible) onDismiss else ({}),
        dismissible = dismissible,
        title = title,
        content = {
            Text(text = message, style = MaterialTheme.typography.bodyMedium, color = glacier.textSecondary)
        },
        dismissButton = {
            GlassButton(
                onClick = onDismiss,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text(dismissText)
            }
        },
        confirmButton = {
            GlassButton(
                onClick = onConfirm,
                material = GlassMaterial.Tinted,
                tintColor = confirmTint,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text(confirmText)
            }
        },
    )
}
