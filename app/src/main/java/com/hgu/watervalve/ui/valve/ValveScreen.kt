package com.hgu.watervalve.ui.valve

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.hilt.navigation.compose.hiltViewModel
import com.hgu.watervalve.ui.glass.ContainerMorphGeometry
import com.hgu.watervalve.ui.glass.GlassIconButton
import com.hgu.watervalve.ui.glass.GlassMaterial
import com.hgu.watervalve.ui.glass.GlassSurface
import com.hgu.watervalve.ui.glass.GlassSwapText
import com.hgu.watervalve.ui.glass.GlassTokens
import com.hgu.watervalve.ui.glass.LocalGlassSettings
import com.hgu.watervalve.ui.glass.LocalHazeState
import com.hgu.watervalve.ui.glass.SquircleShape
import com.hgu.watervalve.ui.glass.glassHazeSource
import com.hgu.watervalve.ui.glass.rememberGlassHazeState
import com.hgu.watervalve.ui.theme.GlacierAmbientBackground
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * 独立路由开阀页（供桌面列表小组件 `ValveRoute` Deep-Link 进入）。
 * 完全采用纯原生 API 控制与冰川液态玻璃界面，不再展示 WebView。
 */
@Composable
fun ValveScreen(
    deviceId: String,
    qrContent: String = "",
    onBack: () -> Unit,
    viewModel: ValveViewModel = hiltViewModel(),
) {
    LaunchedEffect(deviceId, qrContent) {
        viewModel.bindDevice(deviceId = deviceId, qrContent = qrContent)
    }
    DisposableEffect(viewModel) {
        onDispose { viewModel.resetSession() }
    }

    NativeValveControlPage(
        viewModel = viewModel,
        onBack = {
            viewModel.resetSession()
            onBack()
        },
        showDragHandle = false,
    )
}

/**
 * 独立原生液态玻璃开阀页核心界面（同时被主壳层卡片容器变形展开层与 [ValveScreen] 复用）。
 *
 * 整页的缩放、居中对齐及双面交叉融变由外层 [GlassContainerMorphOverlay] 统一驱动，
 * 避免与内部坐标叠加冲突，确保展开与收束全过程精准对齐、零跳变。
 */
@Composable
fun NativeValveControlPage(
    viewModel: ValveViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    showDragHandle: Boolean = true,
    interceptBackHandler: Boolean = true,
    morphGeometryProvider: (() -> ContainerMorphGeometry)? = null,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val haptics = LocalHapticFeedback.current
    val uiState by viewModel.uiState.collectAsState()
    val valveHazeState = rememberGlassHazeState()

    if (interceptBackHandler) {
        BackHandler { onBack() }
    }

    // 出水实时秒级计时器（仅在 Open / Closing 态运行，Ready 态零协程、Zero Idle Cost）
    val activeStartedAtMs = when (val p = uiState.phase) {
        is ValveControlPhase.Open -> p.startedAtMs
        is ValveControlPhase.Closing -> p.startedAtMs
        else -> null
    }
    var elapsedSec by remember(activeStartedAtMs) { mutableLongStateOf(0L) }
    LaunchedEffect(activeStartedAtMs) {
        val started = activeStartedAtMs ?: return@LaunchedEffect
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - started) / 1000L).coerceAtLeast(0L)
            delay(500L)
        }
    }

    val isOpen = uiState.phase is ValveControlPhase.Open
    val isBusy = uiState.phase is ValveControlPhase.Opening || uiState.phase is ValveControlPhase.Closing

    CompositionLocalProvider(LocalHazeState provides valveHazeState) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            // ── 第 1 层 Sibling：冰川蓝弥散底景（作为当前开阀页专属 hazeSource） ──
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .glassHazeSource(valveHazeState),
            ) {
                GlacierAmbientBackground()
                // 出水态柔和环境氛围微光（仅在开启时温和点亮，无离屏 FBO）
                if (isOpen) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        glacier.primary.copy(alpha = if (glacier.isDark) 0.16f else 0.10f),
                                        Color.Transparent,
                                    ),
                                    radius = 900f,
                                ),
                            ),
                    )
                }
            }

            // ── 第 2 层 Sibling：独立开阀控制主体（外层转场已统一缩放居中，此处零双重叠加） ──
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 顶部栏：返回按钮 + 居中下滑把手
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .graphicsLayer {
                            val g = morphGeometryProvider?.invoke()
                            if (g != null && !settings.reduceMotion) {
                                alpha = g.contentAlpha
                                translationY = (1f - g.contentAlpha) * (-12f)
                            }
                        },
                ) {
                    GlassIconButton(
                        onClick = onBack,
                        size = 40.dp,
                        material = GlassMaterial.Regular,
                        shadowElevation = 4.dp,
                        modifier = Modifier.align(Alignment.CenterStart),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回设备列表",
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    if (showDragHandle) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 8.dp)
                                .width(38.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(
                                    glacier.textSecondary.copy(alpha = if (glacier.isDark) 0.34f else 0.24f),
                                ),
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // ── 头部水滴徽标 ──
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .drawBehind {
                            val highlight = uiState.isFavorite || isOpen
                            val bgAlpha = if (glacier.isDark) 0.26f else 0.16f
                            drawCircle(
                                brush = Brush.linearGradient(
                                    colors = if (highlight) {
                                        listOf(
                                            glacier.primary.copy(alpha = bgAlpha),
                                            glacier.secondary.copy(alpha = bgAlpha * 0.65f),
                                        )
                                    } else {
                                        listOf(
                                            if (glacier.isDark) Color.White.copy(alpha = 0.09f) else glacier.primary.copy(alpha = 0.09f),
                                            if (glacier.isDark) Color.White.copy(alpha = 0.05f) else glacier.secondary.copy(alpha = 0.06f),
                                        )
                                    },
                                ),
                            )
                            drawCircle(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        glacier.primary.copy(alpha = if (highlight) 0.78f else 0.36f),
                                        glacier.secondary.copy(alpha = if (highlight) 0.45f else 0.20f),
                                    ),
                                ),
                                radius = size.minDimension * 0.5f - 0.8.dp.toPx(),
                                style = Stroke(width = 1.4.dp.toPx()),
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isOpen) Icons.Filled.WaterDrop else Icons.Outlined.WaterDrop,
                        contentDescription = null,
                        tint = if (uiState.isFavorite || isOpen) glacier.primary else glacier.textSecondary,
                        modifier = Modifier.size(32.dp),
                    )
                }

                Spacer(Modifier.height(14.dp))

                // ── 头部设备名称 ──
                Text(
                    text = uiState.deviceName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = glacier.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )

                Spacer(Modifier.height(10.dp))

                // ── SN 编号 + 本设备开阀次数统计胶囊（随展开后半程浮现） ──
                Row(
                    modifier = Modifier.graphicsLayer {
                        val g = morphGeometryProvider?.invoke()
                        if (g != null && !settings.reduceMotion) {
                            alpha = g.contentAlpha
                            translationY = (1f - g.contentAlpha) * 10f
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val snLabel = uiState.deviceSn?.let { "SN $it" }
                        ?: "设备 #${uiState.deviceId.take(8).uppercase()}"
                    MetaGlassChip(text = snLabel)
                    MetaGlassChip(
                        text = "已开阀 ${uiState.openCount} 次",
                        accent = true,
                    )
                }

                // ── 中央视觉焦点：大号液态玻璃开关阀主圆钮 ──
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .graphicsLayer {
                            val g = morphGeometryProvider?.invoke()
                            if (g != null && !settings.reduceMotion) {
                                alpha = g.contentAlpha
                                val s = lerp(0.84f, 1f, g.contentAlpha)
                                scaleX = s
                                scaleY = s
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        ValveControlOrbButton(
                            phase = uiState.phase,
                            elapsedSec = elapsedSec,
                            onClick = {
                                haptics.performHapticFeedback(
                                    if (isOpen) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
                                )
                                viewModel.onPrimaryActionClick()
                            },
                        )

                        Spacer(Modifier.height(22.dp))

                        // 物理实体按钮停水兼容入口（仅在已开阀且未关阀请求中轻量显示）
                        if (isOpen && !isBusy) {
                            TextButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.resetLocalPhase()
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = glacier.textSecondary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "已在饮水机手动停水？重置状态",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = glacier.textSecondary,
                                )
                            }
                        } else {
                            Spacer(Modifier.height(48.dp))
                        }
                    }
                }

                // ── 底部状态反馈胶囊 ──
                ValveStatusPill(
                    phase = uiState.phase,
                    feedbackMessage = uiState.feedbackMessage,
                    feedbackIsError = uiState.feedbackIsError,
                    modifier = Modifier
                        .padding(bottom = 26.dp)
                        .graphicsLayer {
                            val g = morphGeometryProvider?.invoke()
                            if (g != null && !settings.reduceMotion) {
                                alpha = g.contentAlpha
                                translationY = (1f - g.contentAlpha) * 18f
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun MetaGlassChip(
    text: String,
    accent: Boolean = false,
) {
    val glacier = LocalGlacierColors.current
    val bgColor = if (accent) {
        glacier.primary.copy(alpha = if (glacier.isDark) 0.20f else 0.12f)
    } else {
        if (glacier.isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.56f)
    }
    val borderColor = if (accent) {
        glacier.primary.copy(alpha = if (glacier.isDark) 0.45f else 0.30f)
    } else {
        glacier.cardBorderTop.copy(alpha = if (glacier.isDark) 0.24f else 0.72f)
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bgColor)
            .border(0.8.dp, borderColor, CircleShape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (accent) {
            Icon(
                imageVector = Icons.Filled.WaterDrop,
                contentDescription = null,
                tint = glacier.primary,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
            color = if (accent) glacier.primary else glacier.textSecondary,
            maxLines = 1,
        )
    }
}

/**
 * 中央大号液态玻璃开关阀控制球：
 * - 就绪态：冰川水蓝通透液态玻璃球 + 点击开阀；
 * - 出水态：3 圈同心冰川水波纹呼吸光环 + 等宽计时器 + 点击关阀；
 * - 请求中：环形加载弧防误触重入；
 * - 静止态零无限动画协程（Zero Idle Cost）。
 */
@Composable
private fun ValveControlOrbButton(
    phase: ValveControlPhase,
    elapsedSec: Long,
    onClick: () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val isOpen = phase is ValveControlPhase.Open
    val isBusy = phase is ValveControlPhase.Opening || phase is ValveControlPhase.Closing

    val pressScale = remember { Animatable(1f) }
    LaunchedEffect(isPressed, settings.reduceMotion) {
        val target = if (isPressed && !isBusy) 0.94f else 1f
        if (settings.reduceMotion) {
            pressScale.snapTo(target)
        } else {
            pressScale.animateTo(target, spring(dampingRatio = 0.62f, stiffness = 460f))
        }
    }

    val orbPrimary by animateColorAsState(
        targetValue = when (phase) {
            ValveControlPhase.Ready, ValveControlPhase.Opening -> glacier.primary
            is ValveControlPhase.Open, is ValveControlPhase.Closing -> Color(0xFF0284C7)
        },
        animationSpec = tween(260),
        label = "orbPrimaryColor",
    )
    val orbSecondary by animateColorAsState(
        targetValue = when (phase) {
            ValveControlPhase.Ready, ValveControlPhase.Opening -> glacier.secondary
            is ValveControlPhase.Open, is ValveControlPhase.Closing -> Color(0xFF38BDF8)
        },
        animationSpec = tween(260),
        label = "orbSecondaryColor",
    )

    Box(
        modifier = Modifier.size(276.dp),
        contentAlignment = Alignment.Center,
    ) {
        // 仅在出水态运行水波纹扩散动画，就绪态严格 0 后台帧开销
        if (isOpen && !settings.reduceMotion) {
            WaterRippleRings(
                color = orbSecondary,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 外环冰川微光底座
        Box(
            modifier = Modifier
                .size(214.dp)
                .graphicsLayer {
                    val s = pressScale.value
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            orbPrimary.copy(alpha = if (glacier.isDark) 0.24f else 0.14f),
                            Color.Transparent,
                        ),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            // 核心 188dp 液态玻璃圆钮
            Box(
                modifier = Modifier
                    .size(188.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                orbSecondary.copy(alpha = if (glacier.isDark) 0.88f else 0.92f),
                                orbPrimary.copy(alpha = if (glacier.isDark) 0.96f else 0.98f),
                            ),
                        ),
                    )
                    .border(
                        width = 1.5.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.68f),
                                Color.White.copy(alpha = 0.18f),
                                orbSecondary.copy(alpha = 0.45f),
                            ),
                        ),
                        shape = CircleShape,
                    )
                    .clickable(
                        enabled = !isBusy,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                // 顶部玻璃弧形高光反射
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .width(106.dp)
                        .height(42.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.34f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    when (phase) {
                        ValveControlPhase.Ready -> {
                            Icon(
                                imageVector = Icons.Filled.PowerSettingsNew,
                                contentDescription = "开启水阀",
                                tint = Color.White,
                                modifier = Modifier.size(48.dp),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "开启水阀",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "轻触即刻出水",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.82f),
                            )
                        }

                        ValveControlPhase.Opening -> {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "正在开阀…",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }

                        is ValveControlPhase.Open -> {
                            Text(
                                text = formatElapsedTimer(elapsedSec),
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp,
                                ),
                                color = Color.White,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.22f))
                                    .padding(horizontal = 14.dp, vertical = 5.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Stop,
                                    contentDescription = "关闭水阀",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "点击关阀",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                )
                            }
                        }

                        is ValveControlPhase.Closing -> {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(40.dp),
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "正在关阀…",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WaterRippleRings(
    color: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "valveWaterRipples")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ripplePhase",
    )

    Box(
        modifier = modifier.drawBehind {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val minR = 94.dp.toPx()
            val maxR = size.minDimension * 0.5f
            for (i in 0 until 3) {
                val t = (phase + i / 3f) % 1f
                val radius = lerp(minR, maxR, t)
                val alpha = (1f - t) * (1f - t) * 0.36f
                if (alpha > 0.005f) {
                    drawCircle(
                        color = color.copy(alpha = alpha),
                        radius = radius,
                        center = center,
                        style = Stroke(width = lerp(2.2.dp.toPx(), 0.6.dp.toPx(), t)),
                    )
                }
            }
        },
    )
}

@Composable
private fun ValveStatusPill(
    phase: ValveControlPhase,
    feedbackMessage: String?,
    feedbackIsError: Boolean,
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    val text = feedbackMessage ?: when (phase) {
        ValveControlPhase.Ready -> "放好水杯后点击按钮即可在线开阀"
        ValveControlPhase.Opening -> "正在连接饮水机下发开阀指令…"
        is ValveControlPhase.Open -> "正在出水中 · 接水完毕可点击关阀或按机身按钮"
        is ValveControlPhase.Closing -> "正在通知饮水机停止出水…"
    }

    val accent = when {
        feedbackIsError -> glacier.destructive
        phase is ValveControlPhase.Open || (!feedbackMessage.isNullOrBlank() && !feedbackIsError) -> glacier.success
        else -> glacier.primary
    }

    GlassSurface(
        modifier = modifier,
        material = GlassMaterial.Regular,
        shape = SquircleShape(GlassTokens.ToastRadius),
        cornerRadiusHint = GlassTokens.ToastRadius,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .background(
                    if (feedbackIsError) {
                        glacier.destructive.copy(alpha = if (glacier.isDark) 0.16f else 0.08f)
                    } else {
                        Color.Transparent
                    },
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                feedbackIsError -> Icon(
                    imageVector = Icons.Filled.Error,
                    contentDescription = "错误",
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )

                phase is ValveControlPhase.Opening || phase is ValveControlPhase.Closing ->
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = accent,
                    )

                phase is ValveControlPhase.Open || !feedbackMessage.isNullOrBlank() -> Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "状态正常",
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )

                else -> Icon(
                    imageVector = Icons.Outlined.WaterDrop,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            GlassSwapText(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = if (feedbackIsError) glacier.destructive else glacier.textPrimary,
                maxLines = 2,
            )
        }
    }
}

internal fun formatElapsedTimer(elapsedSec: Long): String {
    val safe = elapsedSec.coerceAtLeast(0L)
    val mins = safe / 60L
    val secs = safe % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}
