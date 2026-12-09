package com.hgu.watervalve.ui.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.hgu.watervalve.data.camera.QrCodeScanner
import com.hgu.watervalve.data.camera.QrScanResult
import com.hgu.watervalve.data.repository.DeviceQr
import com.hgu.watervalve.ui.glass.GlassIconButton
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassSegmentedControl
import com.hgu.watervalve.ui.glass.GlassSurface
import com.hgu.watervalve.ui.glass.GlassSwapText
import com.hgu.watervalve.ui.glass.GlassTokens
import com.hgu.watervalve.ui.glass.LocalGlassSettings
import com.hgu.watervalve.ui.glass.LocalHazeState
import com.hgu.watervalve.ui.glass.glassHazeSource
import com.hgu.watervalve.ui.glass.rememberGlassHazeState
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import com.hgu.watervalve.ui.theme.findActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 主页扫码模式：临时使用（不入库）/ 收藏设备（扫码即入库，返回主页可改名）。 */
enum class ScanMode {
    /** 临时使用：不入库，直接进开阀页，退出无痕迹 */
    TEMP,

    /** 收藏设备：扫码即入库，返回主页后弹重命名引导 */
    SAVE,
}

private val DeepIceBackdrop = Color(0xFF07111F)

/**
 * 全屏沉浸式 Liquid Glass QR 码扫描界面。
 *
 * 保持与 [ValveScreen]（`modeSelector = false`）及 [MainShellScreen]（`modeSelector = true`）完全兼容。
 */
@Composable
fun QrScanScreen(
    onScanned: (QrScanResult) -> Unit = {},
    onBack: () -> Unit,
    modeSelector: Boolean = false,
    onScannedWithMode: ((QrScanResult, ScanMode) -> Unit)? = null,
    isClosing: Boolean = false,
    contentAlphaProvider: (() -> Float)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val darkTheme = isSystemInDarkTheme()
    val glacier = LocalGlacierColors.current
    val scope = rememberCoroutineScope()

    val scanHazeState = rememberGlassHazeState()
    var scanned by remember { mutableStateOf(false) }
    var scanner by remember { mutableStateOf<QrCodeScanner?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }

    var scanMode by remember { mutableStateOf(ScanMode.TEMP) }
    var invalidHint by remember { mutableStateOf<String?>(null) }
    val useModeFlow = modeSelector && onScannedWithMode != null
    var albumBusy by remember { mutableStateOf(false) }

    // ── 系统返回键拦截（收束期间不再重复触发） ──
    BackHandler(enabled = !isClosing) { onBack() }

    // ── 临时切换浅色（白色）状态栏/导航栏图标，开始收束或退出立即恢复 ──
    if (!view.isInEditMode) {
        DisposableEffect(view, darkTheme, isClosing) {
            val window = context.findActivity()?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            if (!isClosing) {
                controller?.isAppearanceLightStatusBars = false
                controller?.isAppearanceLightNavigationBars = false
            } else {
                controller?.isAppearanceLightStatusBars = !darkTheme
                controller?.isAppearanceLightNavigationBars = !darkTheme
            }
            onDispose {
                controller?.isAppearanceLightStatusBars = !darkTheme
                controller?.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    // ── 相机权限先检后申（修复首次授权竞态黑屏） ──
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val camPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) onBack()
    }
    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            camPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun acceptDecoded(result: QrScanResult): Boolean {
        if (scanned || isClosing) return false
        if (useModeFlow) {
            if (DeviceQr.isValid(result.content)) {
                scanned = true
                invalidHint = null
                onScannedWithMode?.invoke(result, scanMode)
                return true
            }
            return false
        }
        scanned = true
        onScanned(result)
        return true
    }

    val albumPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                albumBusy = true
                try {
                    val result = decodeQrFromUri(context, uri)
                    when {
                        result == null ->
                            invalidHint = "未在图片中识别到二维码，请换一张试试"
                        !acceptDecoded(result) ->
                            invalidHint = "不是有效的饮水机设备码，请扫描饮水机机身上的二维码"
                    }
                } catch (e: Exception) {
                    Log.w("QrScanScreen", "相册图片识别失败: ${e.message}")
                    invalidHint = "图片识别失败，请换一张试试"
                } finally {
                    albumBusy = false
                }
            }
        }
    }

    LaunchedEffect(invalidHint) {
        if (invalidHint != null) {
            delay(3000)
            invalidHint = null
        }
    }

    // ── 首帧预览流状态监听（200ms 淡出防黑闪） ──
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var isStreamReady by remember { mutableStateOf(false) }

    DisposableEffect(previewViewRef, lifecycleOwner) {
        val pv = previewViewRef
        if (pv == null) {
            onDispose { }
        } else {
            val observer = Observer<PreviewView.StreamState> { state ->
                if (state == PreviewView.StreamState.STREAMING) {
                    isStreamReady = true
                }
            }
            pv.previewStreamState.observe(lifecycleOwner, observer)
            onDispose {
                pv.previewStreamState.removeObserver(observer)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            scanner?.stop()
        }
    }

    val coverAlpha by animateFloatAsState(
        targetValue = if (isStreamReady) 0f else 1f,
        animationSpec = tween(durationMillis = 200),
        label = "scanCoverFade",
    )

    // 隔离父级 shellHazeState，使用扫码页专属 scanHazeState
    CompositionLocalProvider(LocalHazeState provides scanHazeState) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(DeepIceBackdrop)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            val density = LocalDensity.current
            val statusTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val frameSize = 246.dp
            val rawFrameTop = (maxHeight - frameSize) * 0.5f - 28.dp
            val minFrameTop = statusTopDp + 72.dp
            val maxFrameTop = (maxHeight - frameSize - 178.dp).coerceAtLeast(minFrameTop)
            val frameTopDp = rawFrameTop.coerceIn(minFrameTop, maxFrameTop)
            val frameTopPx = with(density) { frameTopDp.toPx() }
            val frameSizePx = with(density) { frameSize.toPx() }
            val controlsTopDp = (frameTopDp + frameSize + 24.dp).coerceAtMost(maxHeight - 156.dp)

            // ── 第 1 层 Sibling：相机预览像素采样源（COMPATIBLE TextureView 模式） ──
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .glassHazeSource(scanHazeState),
            ) {
                if (hasCameraPermission) {
                    AndroidView(
                        factory = { ctx ->
                            PreviewView(ctx).apply {
                                // 必须设为 COMPATIBLE（TextureView），否则 Haze 无法采集像素
                                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                            }.also { previewView ->
                                previewViewRef = previewView
                                scanner = QrCodeScanner(
                                    previewView = previewView,
                                    lifecycleOwner = lifecycleOwner,
                                    onCameraBound = { flash ->
                                        hasFlashUnit = flash
                                        if (!flash) torchOn = false
                                    },
                                    onScanned = { result ->
                                        if (!scanned && !acceptDecoded(result)) {
                                            invalidHint = "不是有效的饮水机设备码，请扫描饮水机机身上的二维码"
                                            scope.launch {
                                                delay(1200)
                                                scanner?.resumeScanning()
                                            }
                                        }
                                    },
                                )
                                previewView.post {
                                    scanner?.start()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                if (coverAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = coverAlpha }
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0xFF0A1628), Color(0xFF081423)),
                                ),
                            ),
                    )
                }
            }

            // ── 第 2 层 Sibling：静态镂空遮罩 + Edge Scrim + 独立扫描线（置于 hazeSource 之上） ──
            if (!scanned) {
                ScanOverlay(
                    frameTopPx = frameTopPx,
                    frameSizePx = frameSizePx,
                    accentColor = glacier.primary,
                    active = hasCameraPermission && !isClosing && !albumBusy,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = contentAlphaProvider?.invoke() ?: 1f
                        },
                )
            }

            // ── 第 3 层 Sibling：顶部 Clear 悬浮按钮栏（返回 + 标题 + 相册） ──
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .graphicsLayer {
                        val a = contentAlphaProvider?.invoke() ?: 1f
                        alpha = a
                        translationY = (1f - a) * (-14f)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(
                    onClick = onBack,
                    size = 44.dp,
                    material = GlassMaterial.Clear,
                    forceDarkSurface = true,
                    shadowElevation = 6.dp,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White,
                    )
                }

                Text(
                    text = "扫描二维码",
                    style = MaterialTheme.typography.titleMedium.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.55f),
                            offset = Offset(0f, 1.5f),
                            blurRadius = 6f,
                        ),
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )

                if (!scanned) {
                    GlassIconButton(
                        onClick = {
                            albumPickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        },
                        size = 44.dp,
                        material = GlassMaterial.Clear,
                        forceDarkSurface = true,
                        shadowElevation = 6.dp,
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoLibrary,
                            contentDescription = "从相册选择",
                            tint = Color.White,
                        )
                    }
                } else {
                    Spacer(Modifier.size(44.dp))
                }
            }

            // ── 单手拇指热区：双模式分段器（Lifted Lens）+ 手电筒按钮 ──
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = controlsTopDp, start = 24.dp, end = 24.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val a = contentAlphaProvider?.invoke() ?: 1f
                        alpha = a
                        translationY = (1f - a) * 16f
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (modeSelector) {
                    GlassSegmentedControl(
                        options = listOf("临时使用", "收藏设备"),
                        selectedIndex = if (scanMode == ScanMode.TEMP) 0 else 1,
                        onSelect = { index ->
                            scanMode = if (index == 0) ScanMode.TEMP else ScanMode.SAVE
                            invalidHint = null
                        },
                        forceDarkSurface = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                }

                GlassIconButton(
                    onClick = {
                        val next = !torchOn
                        torchOn = next
                        scanner?.setTorchEnabled(next)
                    },
                    enabled = hasFlashUnit,
                    size = GlassTokens.ControlLg,
                    material = if (torchOn) GlassMaterial.Tinted else GlassMaterial.Clear,
                    tintColor = if (torchOn) glacier.primary else null,
                    forceDarkSurface = true,
                    shadowElevation = 8.dp,
                ) {
                    Icon(
                        imageVector = if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = if (torchOn) "关闭手电筒" else "打开手电筒",
                        tint = Color.White,
                    )
                }
            }

            // ── 底部玻璃状态胶囊（GlassSwapText） ──
            val hintText = when {
                !hasCameraPermission -> "请授予相机权限以扫描二维码"
                albumBusy -> "正在识别图片…"
                invalidHint != null -> invalidHint ?: ""
                scanned -> "扫码成功！"
                else -> "将二维码放入框内，自动识别"
            }
            val hintColor = if (invalidHint != null) Color(0xFFFFCA62) else Color.White

            GlassSurface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 22.dp)
                    .graphicsLayer {
                        val a = contentAlphaProvider?.invoke() ?: 1f
                        alpha = a
                        translationY = (1f - a) * 20f
                    },
                material = GlassMaterial.Clear,
                shape = CircleShape,
                cornerRadiusHint = 999.dp,
                forceDarkSurface = true,
                shadowElevation = 6.dp,
            ) {
                GlassSwapText(
                    text = hintText,
                    color = hintColor,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.55f),
                            offset = Offset(0f, 1.5f),
                            blurRadius = 4f,
                        ),
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
            }
        }
    }
}

private suspend fun decodeQrFromUri(context: Context, uri: Uri): QrScanResult? =
    withContext(Dispatchers.IO) {
        val image = InputImage.fromFilePath(context, uri)
        val albumScanner = BarcodeScanning.getClient()
        try {
            val barcodes = Tasks.await(albumScanner.process(image))
            barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.let { barcode ->
                QrScanResult(
                    content = barcode.rawValue ?: "",
                    format = barcode.format,
                    formatName = if (barcode.format == Barcode.FORMAT_QR_CODE) "QR_CODE" else "UNKNOWN",
                )
            }
        } finally {
            runCatching { albumScanner.close() }
        }
    }

/**
 * 扫码取景覆盖层：静态镂空遮罩与 Edge Scrim 置于 [drawWithCache]，
 * 扫描线拆为独立子 Composable 以 `graphicsLayer { translationY }` 驱动。
 */
@Composable
private fun ScanOverlay(
    frameTopPx: Float,
    frameSizePx: Float,
    accentColor: Color,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val cornerRadius = 22.dp
    val strokeWidth = 2.dp

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val left = (size.width - frameSizePx) * 0.5f
                    val top = frameTopPx
                    val radius = cornerRadius.toPx()

                    val maskPath = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(Rect(0f, 0f, size.width, size.height))
                        addRoundRect(
                            RoundRect(
                                left = left,
                                top = top,
                                right = left + frameSizePx,
                                bottom = top + frameSizePx,
                                cornerRadius = CornerRadius(radius, radius),
                            ),
                        )
                    }

                    val topEdgeScrim = Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.42f), Color.Transparent),
                        startY = 0f,
                        endY = (size.height * 0.24f).coerceAtLeast(1f),
                    )
                    val bottomEdgeScrim = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.48f)),
                        startY = (size.height * 0.68f).coerceAtLeast(0f),
                        endY = size.height.coerceAtLeast(1f),
                    )
                    val frameBrush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.92f),
                            accentColor.copy(alpha = 0.72f),
                            Color.White.copy(alpha = 0.92f),
                        ),
                        start = Offset(left, top),
                        end = Offset(left + frameSizePx, top + frameSizePx),
                    )
                    val strokePx = strokeWidth.toPx()

                    onDrawBehind {
                        drawPath(maskPath, color = Color.Black.copy(alpha = 0.46f))
                        drawRect(brush = topEdgeScrim)
                        drawRect(brush = bottomEdgeScrim)
                        drawRoundRect(
                            brush = frameBrush,
                            topLeft = Offset(left, top),
                            size = Size(frameSizePx, frameSizePx),
                            cornerRadius = CornerRadius(radius, radius),
                            style = Stroke(width = strokePx),
                        )
                    }
                },
        )

        ScanBeamLine(
            frameTopPx = frameTopPx,
            frameSizePx = frameSizePx,
            accentColor = accentColor,
            active = active,
        )
    }
}

@Composable
private fun ScanBeamLine(
    frameTopPx: Float,
    frameSizePx: Float,
    accentColor: Color,
    active: Boolean,
) {
    val settings = LocalGlassSettings.current
    val density = LocalDensity.current
    val beamWidthDp = with(density) { (frameSizePx * 0.88f).toDp() }
    val beamHeightPx = with(density) { 3.dp.toPx() }
    val insetPx = with(density) { 14.dp.toPx() }
    val travelPx = (frameSizePx - insetPx * 2f - beamHeightPx).coerceAtLeast(0f)

    val progressState: State<Float> = if (!active || settings.reduceMotion) {
        remember { mutableFloatStateOf(0.5f) }
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "scanLine")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "scanBeamProgress",
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .width(beamWidthDp)
                .height(3.dp)
                .graphicsLayer {
                    alpha = if (active) 1f else 0f
                    translationY = frameTopPx + insetPx + progressState.value * travelPx
                }
                .drawWithCache {
                    val beamBrush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            accentColor.copy(alpha = 0.92f),
                            Color.White,
                            accentColor.copy(alpha = 0.92f),
                            Color.Transparent,
                        ),
                    )
                    val radius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                    onDrawBehind {
                        drawRoundRect(brush = beamBrush, cornerRadius = radius)
                    }
                },
        )
    }
}
