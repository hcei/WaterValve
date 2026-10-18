package com.hgu.watervalve.ui.home

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.hgu.watervalve.data.camera.QrCodeScanner
import com.hgu.watervalve.data.camera.QrScanResult
import com.hgu.watervalve.data.repository.DeviceQr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 主页扫码模式：临时使用（不入库）/ 收藏设备（返回主页后确认命名入库）。 */
enum class ScanMode {
    /** 临时使用：不入库，直接进开阀页，退出无痕迹 */
    TEMP,

    /** 收藏设备：先直接进开阀页，返回主页后弹命名对话框，确认才入库 */
    SAVE,
}

/**
 * 全屏 QR 码扫描界面。
 *
 * 双模式：[modeSelector]=true 时（主页入口）顶部先选模式再扫，非法码页内提示并停留可继续扫，
 * 结果通过 [onScannedWithMode] 回调；[modeSelector]=false 时（如开阀页内换设备）
 * 行为与 UI 与旧版完全一致，走 [onScanned]。
 *
 * @param onScanned 扫码成功回调（旧路径，modeSelector=false 时使用）
 * @param onBack 返回回调
 * @param modeSelector 是否启用模式选择（默认 false，不启用则旧路径行为不变）
 * @param onScannedWithMode 双模式回调：仅在 modeSelector=true 且扫到合法设备码时触发
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScanScreen(
    onScanned: (QrScanResult) -> Unit = {},
    onBack: () -> Unit,
    modeSelector: Boolean = false,
    onScannedWithMode: ((QrScanResult, ScanMode) -> Unit)? = null,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var scanned by remember { mutableStateOf(false) }
    var scanner by remember { mutableStateOf<QrCodeScanner?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // ── 双模式状态（仅 modeSelector=true 时使用） ──
    var scanMode by remember { mutableStateOf(ScanMode.TEMP) }
    var invalidHint by remember { mutableStateOf<String?>(null) }
    val useModeFlow = modeSelector && onScannedWithMode != null

    // ── 相册选图识别 ──
    val context = LocalContext.current
    var albumBusy by remember { mutableStateOf(false) }

    // 判定并分发识别结果（相机流与相册选图共用）；返回是否已接受（页面即将关闭）
    fun acceptDecoded(result: QrScanResult): Boolean {
        if (scanned) return false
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
        ActivityResultContracts.PickVisualMedia()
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

    // 非法码提示数秒后自动消失
    LaunchedEffect(invalidHint) {
        if (invalidHint != null) {
            delay(3000)
            invalidHint = null
        }
    }

    // 相机权限
    val camPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) onBack()
    }

    DisposableEffect(lifecycleOwner) {
        camPermissionLauncher.launch(Manifest.permission.CAMERA)
        onDispose {
            scanner?.stop()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("扫描二维码") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (!scanned) {
                        IconButton(onClick = {
                            albumPickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        }) {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = "从相册选择",
                            )
                        }
                    }
                    IconButton(onClick = { torchOn = !torchOn }) {
                        Icon(
                            imageVector = if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                            contentDescription = "手电筒",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black.copy(alpha = 0.6f),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White,
                    actionIconContentColor = Color.White,
                ),
            )
        },
        containerColor = Color.Black,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // CameraX PreviewView
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).also { previewView ->
                        scanner = QrCodeScanner(
                            previewView = previewView,
                            lifecycleOwner = lifecycleOwner,
                            onScanned = { result ->
                                if (!scanned && !acceptDecoded(result)) {
                                    // 非法码：页内提示并停留，不关页、不入库；
                                    // 扫码器首次回调后会停止分析，稍候重新启动以继续扫
                                    invalidHint = "不是有效的饮水机设备码，请扫描饮水机机身上的二维码"
                                    scope.launch {
                                        delay(1200)
                                        scanner?.start()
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

            // 扫码框覆盖层
            if (!scanned) {
                ScanOverlay(
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // 模式选择（主页入口：先选模式再扫）
            if (modeSelector) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .fillMaxWidth(0.86f),
                ) {
                    SegmentedButton(
                        selected = scanMode == ScanMode.TEMP,
                        onClick = {
                            scanMode = ScanMode.TEMP
                            invalidHint = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) {
                        Text("临时使用")
                    }
                    SegmentedButton(
                        selected = scanMode == ScanMode.SAVE,
                        onClick = {
                            scanMode = ScanMode.SAVE
                            invalidHint = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) {
                        Text("收藏设备")
                    }
                }
            }

            // 底部提示
            Text(
                text = when {
                    albumBusy -> "正在识别图片…"
                    invalidHint != null -> invalidHint ?: ""
                    scanned -> "扫码成功！"
                    else -> "将二维码放入框内，自动识别"
                },
                color = if (invalidHint != null) Color(0xFFFFB74D) else Color.White,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 64.dp)
                    .fillMaxWidth(),
            )
        }
    }
}

/**
 * 从相册图片解码二维码（ML Kit 静态图识别）；未识别到码返回 null。
 *
 * 无需存储权限：uri 来自 Photo Picker（授予临时读权限）。
 */
private suspend fun decodeQrFromUri(context: Context, uri: Uri): QrScanResult? =
    withContext(Dispatchers.IO) {
        val image = InputImage.fromFilePath(context, uri)
        val barcodes = Tasks.await(BarcodeScanning.getClient().process(image))
        barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.let { barcode ->
            QrScanResult(
                content = barcode.rawValue ?: "",
                format = barcode.format,
                // format/formatName 下游无消费（仅构造存档），非 QR 格式不细分
                formatName = if (barcode.format == Barcode.FORMAT_QR_CODE) "QR_CODE" else "UNKNOWN",
            )
        }
    }

/**
 * 扫码框覆盖层（全屏半透明遮罩 + 居中镂空取景框 + 描边 + 往复扫描线）。
 */
@Composable
private fun ScanOverlay(modifier: Modifier = Modifier) {
    val boxSize = 250.dp
    val cornerRadius = 16.dp
    val strokeWidth = 2.dp
    val scanLineHeight = 2.dp
    val frameColor = Color.White

    // 扫描线进度 0f→1f→0f 无限往复
    val infiniteTransition = rememberInfiniteTransition(label = "scanLine")
    val scanProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "scanProgress",
    )

    Canvas(modifier = modifier) {
        val boxPx = boxSize.toPx()
        val left = (size.width - boxPx) / 2f
        val top = (size.height - boxPx) / 2f
        val radius = cornerRadius.toPx()

        // 全屏遮罩：EvenOdd 全屏矩形 + 中央圆角矩形 → 取景框内镂空全透明
        val maskPath = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(
                RoundRect(
                    left,
                    top,
                    left + boxPx,
                    top + boxPx,
                    CornerRadius(radius, radius),
                ),
            )
        }
        drawPath(maskPath, color = Color.Black.copy(alpha = 0.5f))

        // 取景框描边
        drawRoundRect(
            color = frameColor,
            topLeft = Offset(left, top),
            size = Size(boxPx, boxPx),
            cornerRadius = CornerRadius(radius, radius),
            style = Stroke(width = strokeWidth.toPx()),
        )

        // 扫描线：约 2dp 高、取景框宽，在取景框内上下往复
        val linePx = scanLineHeight.toPx()
        val lineY = top + scanProgress * (boxPx - linePx)
        drawRoundRect(
            color = frameColor,
            topLeft = Offset(left, lineY),
            size = Size(boxPx, linePx),
            cornerRadius = CornerRadius(linePx / 2f, linePx / 2f),
        )
    }
}
