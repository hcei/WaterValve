package com.hgu.watervalve.ui.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hgu.watervalve.data.camera.QrCodeScanner
import com.hgu.watervalve.data.camera.QrScanResult

/**
 * 全屏 QR 码扫描界面。
 *
 * @param onScanned 扫码成功回调
 * @param onBack 返回回调
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScanScreen(
    onScanned: (QrScanResult) -> Unit,
    onBack: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var scanned by remember { mutableStateOf(false) }
    var scanner by remember { mutableStateOf<QrCodeScanner?>(null) }
    var torchOn by remember { mutableStateOf(false) }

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
                                if (!scanned) {
                                    scanned = true
                                    onScanned(result)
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

            // 底部提示
            Text(
                text = if (scanned) "扫码成功！" else "将二维码放入框内，自动识别",
                color = Color.White,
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
