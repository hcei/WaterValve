package com.hgu.watervalve.ui.home

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hgu.watervalve.BuildConfig
import com.hgu.watervalve.R
import com.hgu.watervalve.ui.glass.FloatTuningSpec
import com.hgu.watervalve.ui.glass.GlassAccordion
import com.hgu.watervalve.ui.glass.GlassButton
import com.hgu.watervalve.ui.glass.GlassDialog
import com.hgu.watervalve.ui.glass.GlassDropdownMenu
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassMenuItem
import com.hgu.watervalve.ui.glass.GlassSheet
import com.hgu.watervalve.ui.glass.GlassSurface
import com.hgu.watervalve.ui.glass.GlassSwapText
import com.hgu.watervalve.ui.glass.GlassSwitch
import com.hgu.watervalve.ui.glass.GlassTokens
import com.hgu.watervalve.ui.glass.LocalGlassSettings
import com.hgu.watervalve.ui.glass.MenuGlassTuning
import com.hgu.watervalve.ui.glass.ModalGlassTuning
import com.hgu.watervalve.ui.glass.TabBarGlassTuning
import com.hgu.watervalve.ui.glass.TransitionGlassTuning
import com.hgu.watervalve.ui.glass.glassListCard
import com.hgu.watervalve.ui.glass.isDeveloperOptionsAvailable
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import com.hgu.watervalve.ui.update.UpdateUiState
import com.hgu.watervalve.ui.update.UpdateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val DEVELOPER_EMAIL = "1079648697@qq.com"

/**
 * 微信二维码异步解码缓存：IO 线程按 `RGB_565` + `inScaled = false` 解码并常驻内存（~1.3 MB），
 * 彻底避免在 560dpi 设备上主线程放大解码 `33.6 MB` 位图导致的滑屏卡顿。
 */
internal object WechatQrBitmapCache {
    @Volatile
    var cached: ImageBitmap? = null
        private set

    suspend fun preload(context: Context): ImageBitmap? {
        cached?.let { return it }
        val appContext = context.applicationContext
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                val opts = BitmapFactory.Options().apply {
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeResource(appContext.resources, R.drawable.wechat_qr, opts)
                    ?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) cached = decoded
        return decoded
    }
}

@Composable
internal fun WechatQrImage(
    width: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val glacier = LocalGlacierColors.current
    val bitmap by produceState(initialValue = WechatQrBitmapCache.cached, context) {
        if (value == null) value = WechatQrBitmapCache.preload(context)
    }

    val bmp = bitmap
    if (bmp != null) {
        val ratio = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1)).coerceIn(0.5f, 2f)
        Image(
            bitmap = bmp,
            contentDescription = "开发者微信二维码",
            contentScale = ContentScale.Fit,
            modifier = modifier
                .width(width)
                .aspectRatio(ratio),
        )
    } else {
        Box(
            modifier = modifier
                .width(width)
                .aspectRatio(942f / 729f)
                .background(glacier.primary.copy(alpha = 0.08f)),
        )
    }
}

/**
 * 「设置」一级 Tab（Apple 设置风格 6 组冰川玻璃卡片）：
 * 1. 显示与体验（简化玻璃 + 扫码按钮液态玻璃开关）
 * 2. 功能与通知（自动检测更新 + 流体云通知 + 流体云诊断）
 * 3. 使用帮助（3 组 [GlassAccordion] 折叠展示全部 7 条使用指南）
 * 4. 版本与更新（检查更新 + [GlassSwapText] 反馈 + 5 连击版本号解锁 [DeveloperOptionsCard]）
 * 5. 开发者与反馈（微信二维码 + 邮箱一键复制）
 * 6. 账号安全（仅 `onLogoutClick != null` 时渲染破坏红「退出登录」按钮）
 *
 * 处于 `glassHazeSource` 子树内部，所有子按钮均显式 `useBackdropBlur = false`。
 */
@Composable
internal fun SettingsTabContent(
    topPadding: Dp,
    bottomPadding: Dp,
    viewModel: HomeViewModel,
    updateViewModel: UpdateViewModel,
    onLogoutClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    isAuthenticated: Boolean = true,
    onLoginClick: (() -> Unit)? = null,
    onPreviewLoginModal: (() -> Unit)? = null,
) {
    val glacier = LocalGlacierColors.current
    val simplifiedGlass by viewModel.simplifiedGlass.collectAsState()
    val scanButtonLiquidGlass by viewModel.scanButtonLiquidGlass.collectAsState()
    val developerOptionsEnabled by viewModel.developerOptionsEnabled.collectAsState()
    val savedTabBarTuning by viewModel.savedTabBarTuning.collectAsState()
    val savedMenuTuning by viewModel.savedMenuTuning.collectAsState()
    val savedTransitionTuning by viewModel.savedTransitionTuning.collectAsState()
    val savedModalTuning by viewModel.savedModalTuning.collectAsState()
    val autoCheckUpdate by updateViewModel.autoCheckUpdate.collectAsState()
    val fluidCloudEnabled by viewModel.fluidCloudEnabled.collectAsState()
    val updateState by updateViewModel.uiState.collectAsState()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showDiag by remember { mutableStateOf(false) }
    var diagText by remember { mutableStateOf<String?>(null) }

    // 使用帮助 3 组折叠面板状态
    var expandQuickStart by remember { mutableStateOf(false) }
    var expandDeviceManage by remember { mutableStateOf(false) }
    var expandWidgetGuide by remember { mutableStateOf(false) }

    // 5 连击版本号解锁开发者选项（2s 超时、3-4 次倒数 Toast、防 Toast 堆积）
    var versionTapCount by remember { mutableIntStateOf(0) }
    var lastVersionTapMs by remember { mutableLongStateOf(0L) }
    var activeToast by remember { mutableStateOf<Toast?>(null) }

    fun showToast(msg: String) {
        activeToast?.cancel()
        activeToast = Toast.makeText(context, msg, Toast.LENGTH_SHORT).also { it.show() }
    }

    if (showDiag) {
        FluidCloudDiagDialog(
            diagText = diagText,
            onDismiss = { showDiag = false },
            onRetest = {
                diagText = null
                scope.launch { diagText = viewModel.runFluidCloudDiagnostics() }
            },
            onOpenSystemSettings = {
                try {
                    context.startActivity(
                        Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
                            .putExtra("app_package", context.packageName),
                    )
                } catch (_: Exception) {
                    activeToast?.cancel()
                    activeToast = Toast.makeText(
                        context,
                        "本系统未提供该设置页，请去 设置→通知与控制中心→流体云 查找小河滴答",
                        Toast.LENGTH_LONG,
                    ).also { it.show() }
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = topPadding,
                bottom = bottomPadding,
            ),
    ) {
        // ── 1. 显示与体验 ──
        SettingsSectionGroup(title = "显示与体验") {
            SettingsSwitchRow(
                title = "简化玻璃效果",
                subtitle = "关闭边缘折射与弹性拉伸以省电或提升低端设备帧率（退出登录不重置）",
                checked = simplifiedGlass,
                onCheckedChange = { viewModel.setSimplifiedGlass(it) },
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "扫码按钮液态玻璃",
                subtitle = "将右下角扫码按钮切换为与底栏一致的透明液态玻璃背景（默认冰川蓝）",
                checked = scanButtonLiquidGlass,
                onCheckedChange = { viewModel.setScanButtonLiquidGlass(it) },
            )
        }

        Spacer(Modifier.height(18.dp))

        // ── 2. 功能与通知 ──
        SettingsSectionGroup(title = "功能与通知") {
            SettingsSwitchRow(
                title = "自动检测更新",
                subtitle = "开启后每 48 小时自动检查新版本",
                checked = autoCheckUpdate,
                onCheckedChange = { updateViewModel.toggleAutoCheckUpdate(it) },
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "流体云通知",
                subtitle = "扫码绑定设备时在状态栏显示流体云胶囊（仅 Android 16 / ColorOS 16 生效）",
                checked = fluidCloudEnabled,
                onCheckedChange = { viewModel.setFluidCloudEnabled(it) },
            )
            SettingsDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        showDiag = true
                        if (diagText == null) {
                            scope.launch { diagText = viewModel.runFluidCloudDiagnostics() }
                        }
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconBadge(
                    icon = Icons.Default.BugReport,
                    tint = glacier.primary,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "流体云诊断",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = glacier.textPrimary,
                    )
                    Text(
                        text = "排查状态栏胶囊不显示与权限状态",
                        style = MaterialTheme.typography.bodySmall,
                        color = glacier.textSecondary,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = glacier.textSecondary.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // ── 3. 使用帮助（GlassAccordion 折叠展示全部 7 条指南） ──
        SettingsSectionGroup(title = "使用帮助") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(GlassTokens.MinGlassGap),
            ) {
                GlassAccordion(
                    title = "快速上手（登录与扫码）",
                    subtitle = "第 1–3 步",
                    expanded = expandQuickStart,
                    onToggle = { expandQuickStart = !expandQuickStart },
                    leadingIcon = {
                        SettingsIconBadge(icon = Icons.Default.QrCodeScanner, tint = glacier.primary, size = 32.dp)
                    },
                ) {
                    HelpStepText("1. 首次使用需通过校园统一认证登录")
                    HelpStepText("2. 点击右下角扫码按钮扫描饮水机二维码")
                    HelpStepText("3. 扫描后可选择「临时使用」或「收藏设备」")
                }

                GlassAccordion(
                    title = "开阀与设备管理",
                    subtitle = "第 4–6 步",
                    expanded = expandDeviceManage,
                    onToggle = { expandDeviceManage = !expandDeviceManage },
                    leadingIcon = {
                        SettingsIconBadge(icon = Icons.Outlined.WaterDrop, tint = glacier.secondary, size = 32.dp)
                    },
                ) {
                    HelpStepText("4. 点击设备卡片即可进入开阀控制页面")
                    HelpStepText("5. 长按收藏卡片可拖拽排序，更多菜单可重命名或删除")
                    HelpStepText("6. 在设备右侧更多菜单中可收藏或取消收藏设备")
                }

                GlassAccordion(
                    title = "桌面小组件",
                    subtitle = "第 7 步",
                    expanded = expandWidgetGuide,
                    onToggle = { expandWidgetGuide = !expandWidgetGuide },
                    leadingIcon = {
                        SettingsIconBadge(icon = Icons.Default.Widgets, tint = glacier.primary, size = 32.dp)
                    },
                ) {
                    HelpStepText("7. 添加桌面 Widget 可一键直达开阀")
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        // ── 4. 版本与更新（含 5 连击版本号解锁开发者选项） ──
        SettingsSectionGroup(title = "版本与更新") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val versionColumnModifier = if (BuildConfig.DEBUG) {
                    Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (developerOptionsEnabled) {
                                showToast("已处于开发者选项模式")
                            } else {
                                val now = System.currentTimeMillis()
                                val next = if (now - lastVersionTapMs > 2000L) 1 else versionTapCount + 1
                                lastVersionTapMs = now
                                versionTapCount = next
                                when {
                                    next in 3..4 -> showToast("再点击 ${5 - next} 次解锁开发者选项")
                                    next >= 5 -> {
                                        versionTapCount = 0
                                        viewModel.setDeveloperOptionsEnabled(true)
                                        showToast("已解锁开发者选项")
                                    }
                                }
                            }
                        }
                        .padding(vertical = 4.dp)
                } else {
                    Modifier
                        .weight(1f)
                        .padding(vertical = 4.dp)
                }
                Column(modifier = versionColumnModifier) {
                    Text(
                        text = "当前版本：v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = glacier.textPrimary,
                    )
                    Spacer(Modifier.height(2.dp))
                    val (statusText, statusColor) = when (val state = updateState) {
                        UpdateUiState.Checking -> "正在检查更新…" to glacier.textSecondary
                        UpdateUiState.AlreadyLatest -> "已是最新版本" to glacier.primary
                        is UpdateUiState.Error -> state.message to glacier.destructive
                        else -> "河滴答 · 冰川水蓝" to glacier.textSecondary
                    }
                    GlassSwapText(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColor,
                    )
                }

                Spacer(Modifier.width(12.dp))

                GlassButton(
                    onClick = { updateViewModel.manualCheck() },
                    enabled = updateState !is UpdateUiState.Checking,
                    material = GlassMaterial.Regular,
                    shadowElevation = 0.dp,
                    useBackdropBlur = false,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = glacier.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (updateState is UpdateUiState.Checking) "检查中" else "检查更新",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = glacier.primary,
                    )
                }
            }
        }

        if (isDeveloperOptionsAvailable(BuildConfig.DEBUG, developerOptionsEnabled)) {
            Spacer(Modifier.height(12.dp))
            DeveloperOptionsCard(
                savedTuningRaw = savedTabBarTuning,
                savedMenuTuningRaw = savedMenuTuning,
                savedTransitionTuningRaw = savedTransitionTuning,
                savedModalTuningRaw = savedModalTuning,
                onSaveAllTuning = { tabBar, menu, transition, modal ->
                    viewModel.saveAllGlassTuning(tabBar, menu, transition, modal)
                },
                onPreviewLoginModal = onPreviewLoginModal,
                onDisableDeveloperOptions = {
                    viewModel.setDeveloperOptionsEnabled(false)
                    showToast("已关闭开发者选项")
                },
                onShowToast = ::showToast,
            )
        }

        Spacer(Modifier.height(18.dp))

        // ── 5. 开发者与反馈 ──
        SettingsSectionGroup(title = "开发者与反馈") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WechatQrImage(
                    width = 186.dp,
                    modifier = Modifier.clip(GlassTokens.TileShape),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "微信扫码添加开发者",
                    style = MaterialTheme.typography.bodySmall,
                    color = glacier.textSecondary,
                )
            }

            SettingsDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconBadge(icon = Icons.Default.Email, tint = glacier.primary)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = DEVELOPER_EMAIL,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = glacier.textPrimary,
                    )
                    Text(
                        text = "如有问题或建议，欢迎发送邮件反馈",
                        style = MaterialTheme.typography.bodySmall,
                        color = glacier.textSecondary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                GlassButton(
                    onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("developer_email", DEVELOPER_EMAIL))
                        showToast("已复制开发者邮箱")
                    },
                    material = GlassMaterial.Regular,
                    shadowElevation = 0.dp,
                    useBackdropBlur = false,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentCopy,
                        contentDescription = "复制邮箱",
                        tint = glacier.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "复制",
                        style = MaterialTheme.typography.labelMedium,
                        color = glacier.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // ── 6. 账号安全（已登录：退出登录，弹窗内可选清学号；未登录：登录校园账号；永不清 ui_prefs） ──
        if (isAuthenticated && onLogoutClick != null) {
            Spacer(Modifier.height(18.dp))
            SettingsSectionTitle("账号安全")
            Spacer(Modifier.height(8.dp))
            GlassButton(
                onClick = onLogoutClick,
                modifier = Modifier.fillMaxWidth(),
                material = GlassMaterial.Tinted,
                tintColor = glacier.destructive,
                useBackdropBlur = false,
                contentPadding = PaddingValues(vertical = 13.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "退出登录",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else if (!isAuthenticated && onLoginClick != null) {
            Spacer(Modifier.height(18.dp))
            SettingsSectionTitle("账号安全")
            Spacer(Modifier.height(8.dp))
            GlassButton(
                onClick = onLoginClick,
                modifier = Modifier.fillMaxWidth(),
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                useBackdropBlur = false,
                contentPadding = PaddingValues(vertical = 13.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Login,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "登录校园账号",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * 首次使用欢迎底部玻璃抽屉（挂载至同 Window [GlassOverlayHost]），替换一期欢迎 `GlassDialog`。
 */
@Composable
internal fun OnboardingGlassSheet(
    onViewHelp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    GlassSheet(
        onDismissRequest = onDismiss,
        title = "欢迎使用小河滴答",
        icon = {
            GlassSurface(
                modifier = Modifier.size(64.dp),
                material = GlassMaterial.Regular,
                shape = CircleShape,
                cornerRadiusHint = 999.dp,
                shadowElevation = 6.dp,
                useBackdropBlur = false,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    glacier.primary.copy(alpha = 0.22f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WaterDrop,
                        contentDescription = null,
                        tint = glacier.primary,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        },
    ) {
        Text(
            text = "点击右下角扫码按钮即可扫描饮水机二维码；支持「临时使用」与「收藏设备」，长按收藏卡片可拖拽排序。",
            style = MaterialTheme.typography.bodyMedium,
            color = glacier.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "完整使用指南与流体云设置可在底部「设置」页随时查看。",
            style = MaterialTheme.typography.bodySmall,
            color = glacier.textSecondary.copy(alpha = 0.85f),
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassButton(
                onClick = onViewHelp,
                modifier = Modifier.weight(1f),
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
                contentPadding = PaddingValues(vertical = 12.dp),
            ) {
                Text("查看帮助", fontWeight = FontWeight.Medium)
            }
            GlassButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
                contentPadding = PaddingValues(vertical = 12.dp),
            ) {
                Text("开始使用", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 设置分组与通用行组件
// ═══════════════════════════════════════════════════════════

@Composable
private fun SettingsSectionTitle(title: String) {
    val glacier = LocalGlacierColors.current
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = glacier.textSecondary,
        modifier = Modifier.padding(horizontal = 6.dp),
    )
}

@Composable
private fun SettingsSectionGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    SettingsSectionTitle(title)
    Spacer(Modifier.height(8.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassListCard()
            .padding(16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val glacier = LocalGlacierColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = glacier.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glacier.textSecondary,
            )
        }
        Spacer(Modifier.width(12.dp))
        GlassSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun SettingsDivider() {
    Spacer(Modifier.height(12.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun SettingsIconBadge(
    icon: ImageVector,
    tint: Color,
    size: Dp = 36.dp,
) {
    val glacier = LocalGlacierColors.current
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(tint.copy(alpha = if (glacier.isDark) 0.18f else 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.52f),
        )
    }
}

@Composable
private fun HelpStepText(text: String) {
    val glacier = LocalGlacierColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = glacier.textSecondary,
        modifier = Modifier.padding(vertical = 3.dp),
    )
}

@Composable
private fun FluidCloudDiagDialog(
    diagText: String?,
    onDismiss: () -> Unit,
    onRetest: () -> Unit,
    onOpenSystemSettings: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    GlassDialog(
        onDismissRequest = onDismiss,
        title = "流体云诊断",
        content = {
            Text(
                text = diagText ?: "检测中…",
                style = MaterialTheme.typography.bodySmall,
                color = glacier.textSecondary,
            )
        },
        extraButton = {
            GlassButton(
                onClick = onOpenSystemSettings,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text("实时设置", style = MaterialTheme.typography.labelMedium)
            }
        },
        dismissButton = {
            GlassButton(
                onClick = onDismiss,
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Text("关闭", style = MaterialTheme.typography.labelMedium)
            }
        },
        confirmButton = {
            GlassButton(
                onClick = onRetest,
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text("重测", style = MaterialTheme.typography.labelMedium)
            }
        },
    )
}

// ═══════════════════════════════════════════════════════════
// 开发者选项 · 液态玻璃与动效调参（连击版本号 5 次解锁，独立保存持久化）
// ═══════════════════════════════════════════════════════════

@Composable
private fun DeveloperOptionsCard(
    savedTuningRaw: String,
    savedMenuTuningRaw: String,
    savedTransitionTuningRaw: String,
    savedModalTuningRaw: String,
    onSaveAllTuning: (tabBar: String, menu: String, transition: String, modal: String) -> Unit,
    onPreviewLoginModal: (() -> Unit)?,
    onDisableDeveloperOptions: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val context = LocalContext.current
    val tuning = TabBarGlassTuning
    val menuTuning = MenuGlassTuning
    val transitionTuning = TransitionGlassTuning
    val modalTuning = ModalGlassTuning
    var expanded by remember { mutableStateOf(false) }

    // 菜单动效原地预览状态（在设置页直接验证 Glisse 水滴菜单与 Telegram 星标动效）
    var previewMenuExpanded by remember { mutableStateOf(false) }
    var previewAnchorBounds by remember { mutableStateOf<Rect?>(null) }
    var previewMorphProgress by remember { mutableFloatStateOf(0f) }
    var previewFavorite by remember { mutableStateOf(true) }

    val savedTabCanonical = remember(savedTuningRaw) { TabBarGlassTuning.canonicalize(savedTuningRaw) }
    val savedMenuCanonical = remember(savedMenuTuningRaw) { MenuGlassTuning.canonicalize(savedMenuTuningRaw) }
    val savedTransitionCanonical = remember(savedTransitionTuningRaw) { TransitionGlassTuning.canonicalize(savedTransitionTuningRaw) }
    val savedModalCanonical = remember(savedModalTuningRaw) { ModalGlassTuning.canonicalize(savedModalTuningRaw) }
    val currentTabCanonical = tuning.serialize()
    val currentMenuCanonical = menuTuning.serialize()
    val currentTransitionCanonical = transitionTuning.serialize()
    val currentModalCanonical = modalTuning.serialize()
    val hasUnsavedChanges = currentTabCanonical != savedTabCanonical ||
        currentMenuCanonical != savedMenuCanonical ||
        currentTransitionCanonical != savedTransitionCanonical ||
        currentModalCanonical != savedModalCanonical

    val handleSaveAll = {
        onSaveAllTuning(
            currentTabCanonical,
            currentMenuCanonical,
            currentTransitionCanonical,
            currentModalCanonical,
        )
        onShowToast("已保存全部动效与光学参数")
    }
    val handleRestoreLast = {
        tuning.restoreFromSerialized(savedTuningRaw)
        menuTuning.restoreFromSerialized(savedMenuTuningRaw)
        transitionTuning.restoreFromSerialized(savedTransitionTuningRaw)
        modalTuning.restoreFromSerialized(savedModalTuningRaw)
        onShowToast("已还原为上次保存的参数")
    }
    val handleResetDefaults = {
        tuning.resetToDefaults()
        menuTuning.resetToDefaults()
        transitionTuning.resetToDefaults()
        modalTuning.resetToDefaults()
        onShowToast("已重置为默认参数，点保存生效")
    }
    val handleCopyAll = {
        val combined = buildString {
            appendLine("[TabBar]")
            appendLine(tuning.formatForCopy())
            appendLine()
            appendLine("[Menu]")
            appendLine(menuTuning.formatForCopy())
            appendLine()
            appendLine("[Transition]")
            appendLine(transitionTuning.formatForCopy())
            appendLine()
            appendLine("[Modal]")
            append(modalTuning.formatForCopy())
        }
        val copied = runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("glass_motion_tuning", combined))
            cm != null
        }.getOrDefault(false)
        onShowToast(if (copied) "已复制底栏、菜单、转场与 Modal 参数" else "剪贴板不可用，请重试")
    }
    val handleDisable = {
        tuning.restoreFromSerialized(savedTuningRaw)
        menuTuning.restoreFromSerialized(savedMenuTuningRaw)
        transitionTuning.restoreFromSerialized(savedTransitionTuningRaw)
        modalTuning.restoreFromSerialized(savedModalTuningRaw)
        onDisableDeveloperOptions()
    }

    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (settings.reduceMotion) tween(0) else tween(220),
        label = "devOptionsArrow",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassListCard()
            .padding(16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconBadge(icon = Icons.Default.Tune, tint = glacier.primary)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "开发者选项 · 液态玻璃与动效调参",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = glacier.primary,
                    )
                    Text(
                        text = if (hasUnsavedChanges) {
                            "有未保存修改（点击保存可持久化）"
                        } else {
                            "展开微调参数，或点右侧关闭开关"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasUnsavedChanges) glacier.primary else glacier.textSecondary,
                    )
                }
                TextButton(
                    onClick = handleDisable,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "关闭",
                        style = MaterialTheme.typography.labelMedium,
                        color = glacier.destructive,
                    )
                }
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = glacier.textSecondary,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = arrowRotation },
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = if (settings.reduceMotion) fadeIn(tween(0)) else expandVertically(tween(220)) + fadeIn(tween(180)),
                exit = if (settings.reduceMotion) fadeOut(tween(0)) else shrinkVertically(tween(200)) + fadeOut(tween(140)),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(12.dp))
                    DeveloperTuningActionBar(
                        hasUnsavedChanges = hasUnsavedChanges,
                        onSave = handleSaveAll,
                        onRestore = handleRestoreLast,
                        onReset = handleResetDefaults,
                        onCopy = handleCopyAll,
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "底部 3-Tab 液态玻璃（14 项）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = glacier.primary,
                    )
                    Spacer(Modifier.height(8.dp))
                    TuningSpecSliderList(tuning.specs)

                    SettingsDivider()

                    // ── 下拉菜单 Glisse 水滴动效参数（13 项 + 原地实时预览） ──
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FavoriteStarBadge(
                            deviceId = "dev_menu_preview",
                            isFavorite = previewFavorite,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "下拉菜单 · Glisse 水滴动效（13 项）",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = glacier.primary,
                            )
                            Text(
                                text = "点右侧按钮可原地测试展开、收起、滑选与星标动画",
                                style = MaterialTheme.typography.labelSmall,
                                color = glacier.textSecondary,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .onGloballyPositioned { previewAnchorBounds = it.boundsInRoot() },
                            contentAlignment = Alignment.Center,
                        ) {
                            IconButton(
                                onClick = { previewMenuExpanded = true },
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "预览下拉菜单动效",
                                    tint = glacier.primary,
                                    modifier = Modifier.graphicsLayer {
                                        alpha = 1f - (previewMorphProgress / 0.08f).coerceIn(0f, 1f)
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    TuningSpecSliderList(menuTuning.specs)

                    SettingsDivider()

                    // ── 扫码 App 展开 & 设备卡片变形开阀转场参数（9 项） ──
                    Text(
                        text = "扫码 / 开阀页展开收束转场（9 项）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = glacier.primary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "调整后直接点右下角扫码按钮或列表设备卡片即可实时体验",
                        style = MaterialTheme.typography.labelSmall,
                        color = glacier.textSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    TuningSpecSliderList(transitionTuning.specs)

                    SettingsDivider()

                    // ── Glisse 悬浮登录 Modal 参数（7 项 + 实时预览入口） ──
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "悬浮登录 Modal（7 项）",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = glacier.primary,
                            )
                            Text(
                                text = "自动切回设备 Tab 预览真实高斯模糊与 3 态切换",
                                style = MaterialTheme.typography.labelSmall,
                                color = glacier.textSecondary,
                            )
                        }
                        if (onPreviewLoginModal != null) {
                            Spacer(Modifier.width(8.dp))
                            GlassButton(
                                onClick = onPreviewLoginModal,
                                material = GlassMaterial.Tinted,
                                tintColor = glacier.primary,
                                shadowElevation = 0.dp,
                                useBackdropBlur = false,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text("预览登录 Modal", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    TuningSpecSliderList(modalTuning.specs)

                    Spacer(Modifier.height(10.dp))
                    DeveloperTuningActionBar(
                        hasUnsavedChanges = hasUnsavedChanges,
                        onSave = handleSaveAll,
                        onRestore = handleRestoreLast,
                        onReset = handleResetDefaults,
                        onCopy = handleCopyAll,
                    )

                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = handleDisable,
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(
                            text = "关闭开发者选项",
                            style = MaterialTheme.typography.bodySmall,
                            color = glacier.destructive,
                        )
                    }
                }
            }
        }
    }

    GlassDropdownMenu(
        expanded = previewMenuExpanded,
        anchorBounds = previewAnchorBounds,
        onDismissRequest = { previewMenuExpanded = false },
        triggerIcon = Icons.Default.MoreVert,
        onMorphProgress = { previewMorphProgress = it },
        items = listOf(
            if (previewFavorite) {
                GlassMenuItem(
                    label = "取消收藏",
                    icon = Icons.Outlined.StarBorder,
                    onClick = { previewFavorite = false },
                )
            } else {
                GlassMenuItem(
                    label = "收藏设备",
                    icon = Icons.Filled.Star,
                    tintColor = glacier.primary,
                    onClick = { previewFavorite = true },
                )
            },
            GlassMenuItem(
                label = "重命名",
                icon = Icons.Default.Edit,
                onClick = { onShowToast("已触发预览项：重命名") },
            ),
            GlassMenuItem(
                label = "删除",
                icon = Icons.Default.Delete,
                isDestructive = true,
                dividerBefore = true,
                onClick = { onShowToast("已触发预览项：删除") },
            ),
        ),
    )
}

@Composable
private fun DeveloperTuningActionBar(
    hasUnsavedChanges: Boolean,
    onSave: () -> Unit,
    onRestore: () -> Unit,
    onReset: () -> Unit,
    onCopy: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassButton(
                onClick = onSave,
                enabled = true,
                modifier = Modifier.weight(1f),
                material = GlassMaterial.Tinted,
                tintColor = glacier.primary,
                shadowElevation = 2.dp,
                useBackdropBlur = false,
            ) {
                Text(
                    text = if (hasUnsavedChanges) "保存参数" else "保存当前参数",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            GlassButton(
                onClick = onRestore,
                enabled = hasUnsavedChanges,
                modifier = Modifier.weight(1f),
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("还原上次", style = MaterialTheme.typography.labelMedium)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassButton(
                onClick = onReset,
                modifier = Modifier.weight(1f),
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("重置默认", style = MaterialTheme.typography.labelMedium)
            }
            GlassButton(
                onClick = onCopy,
                modifier = Modifier.weight(1f),
                material = GlassMaterial.Regular,
                shadowElevation = 0.dp,
                useBackdropBlur = false,
            ) {
                Text("复制参数", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun TuningSpecSliderList(specs: List<FloatTuningSpec>) {
    specs.forEach { spec ->
        TuningSliderRow(
            label = spec.label,
            value = spec.getter(),
            valueRange = spec.sliderRange,
            decimals = spec.decimals,
            onValueChange = spec.setter,
        )
    }
}

@Composable
private fun TuningSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    decimals: Int,
    onValueChange: (Float) -> Unit,
) {
    val glacier = LocalGlacierColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = glacier.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(Locale.US, "%.${decimals}f", value),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = glacier.primary,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.height(30.dp),
        )
    }
}
