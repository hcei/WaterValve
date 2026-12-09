package com.hgu.watervalve.ui.glass

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 同 Window 底部悬浮玻璃抽屉（挂载至 [GlassOverlayHost]）：
 * 左右悬浮留白 `10.dp`、`SheetRadius = 26.dp` 连续曲率 `SquircleShape`、顶部抓手条与下拉关闭。
 *
 * 注意：抽屉内部所有交互按钮应显式传 `useBackdropBlur = false` 以避免嵌套模糊。
 */
@Composable
fun GlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    dismissible: Boolean = true,
    title: String? = null,
    icon: (@Composable () -> Unit)? = null,
    scrimAlpha: Float = 0.24f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismissRequest)

    val dismissThresholdPx = with(density) { 72.dp.toPx() }
    val enterOffsetPx = with(density) { 44.dp.toPx() }
    val dragOffsetY = remember { Animatable(if (settings.reduceMotion) 0f else enterOffsetPx) }
    val enterAlpha = remember { Animatable(if (settings.reduceMotion) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (settings.reduceMotion) {
            dragOffsetY.snapTo(0f)
            enterAlpha.snapTo(1f)
        } else {
            launch { enterAlpha.animateTo(1f, tween(180)) }
            launch { dragOffsetY.animateTo(0f, spring(dampingRatio = 0.78f, stiffness = 360f)) }
        }
    }

    GlassOverlayPortal(
        dismissible = dismissible,
        scrimAlpha = scrimAlpha,
        onDismiss = onDismissRequest,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            GlassSurface(
                modifier = modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationY = dragOffsetY.value.coerceAtLeast(0f)
                        alpha = enterAlpha.value
                    }
                    .pointerInput(Unit) { detectTapGestures { /* 拦截防点透 */ } }
                    .pointerInput(dismissible, dismissThresholdPx) {
                        if (!dismissible) return@pointerInput
                        detectVerticalDragGestures(
                            onVerticalDrag = { change, dragAmount ->
                                val next = (dragOffsetY.value + dragAmount).coerceAtLeast(0f)
                                if (next > 0f || dragAmount > 0f) {
                                    change.consume()
                                    scope.launch { dragOffsetY.snapTo(next) }
                                }
                            },
                            onDragEnd = {
                                if (dragOffsetY.value >= dismissThresholdPx) {
                                    latestOnDismiss()
                                } else {
                                    scope.launch {
                                        dragOffsetY.animateTo(0f, GlassTokens.SlideSpring)
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    dragOffsetY.animateTo(0f, GlassTokens.SlideSpring)
                                }
                            },
                        )
                    },
                material = GlassMaterial.Regular,
                shape = GlassTokens.SheetShape,
                cornerRadiusHint = GlassTokens.SheetRadius,
                shadowElevation = 20.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp)
                        .padding(top = 10.dp, bottom = 22.dp),
                ) {
                    // 顶部抓手条
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = 38.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(
                                if (glacier.isDark) Color.White.copy(alpha = 0.28f)
                                else glacier.textSecondary.copy(alpha = 0.30f),
                            ),
                    )
                    Spacer(Modifier.height(16.dp))

                    if (icon != null) {
                        Box(modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            icon()
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    if (!title.isNullOrBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = glacier.textPrimary,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = if (icon != null) TextAlign.Center else TextAlign.Start,
                        )
                        Spacer(Modifier.height(10.dp))
                    }

                    content()
                }
            }
        }
    }
}

/**
 * 冰川液态玻璃开关（零 `hazeEffect` 自采样，可安全放置于 `glassHazeSource` 子树内）：
 * - 轨道为冰川水蓝渐变；
 * - 按住或横向拖动时滑块平滑切换为 `Clear` 级半透明拉伸高光胶囊。
 */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val density = LocalDensity.current

    val latestChecked by rememberUpdatedState(checked)
    val latestOnCheckedChange by rememberUpdatedState(onCheckedChange)

    val trackWidth = 52.dp
    val trackHeight = GlassTokens.ControlSm // 32.dp
    val trackPadding = 3.dp
    val thumbHeight = 26.dp
    val thumbIdleWidth = 26.dp
    val thumbStretchWidth = 32.dp

    val allowMotion = enabled && !settings.reduceMotion && !settings.simplified

    var isPressed by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(if (checked) 1f else 0f) }

    val targetFraction = when {
        isDragging -> dragFraction
        checked -> 1f
        else -> 0f
    }
    val fractionState = animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (isDragging || settings.reduceMotion) {
            GlassTokens.DragSpring
        } else {
            spring(dampingRatio = 0.68f, stiffness = 420f)
        },
        label = "glassSwitchFraction",
    )
    val liftState = animateFloatAsState(
        targetValue = if (isPressed && allowMotion) 1f else 0f,
        animationSpec = GlassTokens.PressSpring,
        label = "glassSwitchLift",
    )

    val offTrackTop = if (glacier.isDark) Color(0xFF283447).copy(alpha = 0.85f) else Color(0xFFC5D5E8).copy(alpha = 0.68f)
    val offTrackBottom = if (glacier.isDark) Color(0xFF1E293B).copy(alpha = 0.90f) else Color(0xFFD5E2F1).copy(alpha = 0.78f)
    val offBorderTop = if (glacier.isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.82f)
    val onBorderTop = Color.White.copy(alpha = 0.48f)

    val padPx = with(density) { trackPadding.toPx() }
    val trackWidthPx = with(density) { trackWidth.toPx() }
    val thumbIdleWidthPx = with(density) { thumbIdleWidth.toPx() }.coerceAtLeast(1f)
    val stretchScaleXMax = (thumbStretchWidth.value / thumbIdleWidth.value).coerceAtLeast(1f)
    val shadowMinPx = with(density) { 3.dp.toPx() }
    val shadowMaxPx = with(density) { 7.dp.toPx() }
    val dragSpanPx = with(density) { (trackWidth - trackPadding * 2 - thumbIdleWidth).toPx() }
        .coerceAtLeast(1f)

    Box(
        modifier = modifier
            .size(width = trackWidth, height = trackHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
                if (enabled) {
                    onClick {
                        latestOnCheckedChange(!latestChecked)
                        true
                    }
                }
            }
            .pointerInput(enabled, dragSpanPx) {
                if (!enabled) {
                    isPressed = false
                    isDragging = false
                    return@pointerInput
                }
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startX = down.position.x
                    val startFrac = if (latestChecked) 1f else 0f
                    isPressed = true
                    isDragging = false
                    dragFraction = startFrac
                    var maxDx = 0f
                    var cancelled = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (change == null) {
                                cancelled = true
                                break
                            }
                            if (!change.pressed) {
                                break
                            }
                            val dx = change.position.x - startX
                            if (abs(dx) > maxDx) maxDx = abs(dx)
                            if (maxDx > touchSlop) {
                                isDragging = true
                                // 消费横向拖动，避免触发外层 HorizontalPager 翻页
                                change.consume()
                                dragFraction = (startFrac + dx / dragSpanPx).coerceIn(0f, 1f)
                            }
                        }
                    } finally {
                        val wasDragging = isDragging
                        val endFrac = dragFraction
                        isPressed = false
                        isDragging = false
                        if (!cancelled) {
                            val nextChecked = if (wasDragging) endFrac >= 0.5f else !latestChecked
                            if (nextChecked != latestChecked) {
                                latestOnCheckedChange(nextChecked)
                            }
                        }
                    }
                }
            }
            .drawBehind {
                val frac = fractionState.value.coerceIn(0f, 1f)
                val trackStart = lerp(offTrackTop, glacier.primary, frac)
                val trackEnd = lerp(offTrackBottom, glacier.secondary, frac)
                val trackBorderTop = lerp(offBorderTop, onBorderTop, frac)
                val radius = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                drawRoundRect(
                    brush = Brush.horizontalGradient(colors = listOf(trackStart, trackEnd)),
                    cornerRadius = radius,
                )
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(trackBorderTop, Color.White.copy(alpha = 0.08f)),
                    ),
                    cornerRadius = radius,
                    style = Stroke(width = 1.dp.toPx()),
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // 滑块：静止为洁白圆球，按住/拖动转为 Clear 级半透折射高光胶囊（固定布局尺寸，纯 GPU 矩阵位移与缩放）
        val shadowTint = glacier.shadow.copy(alpha = if (glacier.isDark) 0.45f else 0.20f)
        Box(
            modifier = Modifier
                .size(width = thumbIdleWidth, height = thumbHeight)
                .graphicsLayer {
                    val frac = fractionState.value.coerceIn(0f, 1f)
                    val lift = liftState.value.coerceIn(0f, 1f)
                    val stretchX = lerp(1f, stretchScaleXMax, lift)
                    val curW = thumbIdleWidthPx * stretchX
                    val extraHalf = (curW - thumbIdleWidthPx) * 0.5f
                    val travel = (trackWidthPx - padPx * 2f - curW).coerceAtLeast(0f)
                    translationX = padPx + extraHalf + travel * frac
                    scaleX = stretchX
                    scaleY = 1f + 0.08f * lift
                    shadowElevation = lerp(shadowMinPx, shadowMaxPx, lift)
                    shape = CircleShape
                    clip = true
                    ambientShadowColor = shadowTint
                    spotShadowColor = shadowTint
                }
                .drawBehind {
                    val lift = liftState.value.coerceIn(0f, 1f)
                    val topAlpha = lerp(1f, if (glacier.isDark) 0.48f else 0.60f, lift)
                    val bottomAlpha = lerp(0.95f, if (glacier.isDark) 0.22f else 0.30f, lift)
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = topAlpha),
                                Color(0xFFEAF4FF).copy(alpha = bottomAlpha),
                            ),
                        ),
                    )
                    if (lift > 0.01f) {
                        // 模拟 Lifted Clear 透镜顶部镜面弧与边缘折射亮环
                        drawOval(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.65f * lift),
                                    Color.Transparent,
                                ),
                                center = Offset(size.width * 0.36f, size.height * 0.26f),
                                radius = size.minDimension * 0.65f,
                            ),
                        )
                    }
                    val rimAlpha = lerp(0.55f, 0.96f, lift)
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = rimAlpha),
                                glacier.secondary.copy(alpha = lerp(0.12f, 0.50f, lift)),
                            ),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        ),
                        cornerRadius = CornerRadius(size.height * 0.5f, size.height * 0.5f),
                        style = Stroke(width = lerp(0.8f, 1.35f, lift).dp.toPx()),
                    )
                },
        )
    }
}

/**
 * 轻量玻璃折叠面板（`TileRadius = 18.dp`，零 `hazeEffect` 自采样，建议多项之间使用 `10.dp` 间距）。
 */
@Composable
fun GlassAccordion(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val shape = GlassTokens.TileShape
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (settings.reduceMotion) tween(0) else tween(220),
        label = "glassAccordionArrow",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .drawWithCache {
                val outlinePath = shape.createOutline(size, layoutDirection, this).toStrokePathSafe()
                val bgTop = if (glacier.isDark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.72f)
                val bgBottom = if (glacier.isDark) Color.White.copy(alpha = 0.03f) else Color(0xFFE7F2FE).copy(alpha = 0.52f)
                val bgBrush = Brush.verticalGradient(listOf(bgTop, bgBottom))
                val borderBrush = Brush.linearGradient(
                    colors = listOf(
                        if (glacier.isDark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.90f),
                        if (glacier.isDark) glacier.primary.copy(alpha = 0.12f) else glacier.cardBorderBottom,
                    ),
                )
                val strokePx = 1.dp.toPx()
                onDrawBehind {
                    drawRect(brush = bgBrush)
                    drawPath(path = outlinePath, brush = borderBrush, style = Stroke(width = strokePx))
                }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = glacier.textPrimary,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = glacier.textSecondary,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = glacier.textSecondary,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = arrowRotation },
            )
        }

        if (settings.reduceMotion) {
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    content = content,
                )
            }
        } else {
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(140)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    content = content,
                )
            }
        }
    }
}

private val GlisseProgressDeterminateEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val GlisseProgressIndeterminateEasing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/**
 * Glisse macOS 风格水平进度条（忠实还原 `glisse.kelvinzhang.com/docs/components/progress`）：
 *
 * - 极简纯色半透轨道（`6.dp` 高、全圆角、无描边/无阴影/无模糊）+ 纯色水蓝填充条；
 * - 确定态（`0f..1f`）：`200ms` `cubic-bezier(0.25, 0.1, 0.25, 1)` 平滑位移；
 * - 不确定态（`< 0f`）：`40%` 宽纯色条 `1400ms` `ease-in-out` 单向平移 `-100% → +250%`；
 * - 系统「减弱动画」开启时不确定态降级为 `100%` 宽 `2000ms` 往复呼吸脉冲（`0.35 ↔ 1.0`）。
 */
@Composable
fun GlassProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    startColor: Color = LocalGlacierColors.current.primary,
    trackColor: Color = if (LocalGlacierColors.current.isDark) {
        Color.White.copy(alpha = 0.10f)
    } else {
        Color.Black.copy(alpha = 0.10f)
    },
) {
    val settings = LocalGlassSettings.current
    val isIndeterminate = progress < 0f || !progress.isFinite()
    val clamped = if (isIndeterminate) 0f else progress.coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = clamped,
        animationSpec = if (settings.reduceMotion) {
            tween(0)
        } else {
            tween(durationMillis = 200, easing = GlisseProgressDeterminateEasing)
        },
        label = "glisseProgressDeterminate",
    )

    val indeterminateFractionState = if (isIndeterminate) {
        val infinite = rememberInfiniteTransition(label = "glisseProgressInfinite")
        if (settings.reduceMotion) {
            infinite.animateFloat(
                initialValue = 0.35f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 2000, easing = GlisseProgressIndeterminateEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "glisseProgressPulse",
            )
        } else {
            infinite.animateFloat(
                initialValue = -1.0f,
                targetValue = 2.5f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1400, easing = GlisseProgressIndeterminateEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "glisseProgressSlide",
            )
        }
    } else {
        null
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                progressBarRangeInfo = if (isIndeterminate) {
                    ProgressBarRangeInfo.Indeterminate
                } else {
                    ProgressBarRangeInfo(clamped, 0f..1f)
                }
            }
            .clip(CircleShape)
            .background(trackColor)
            .drawBehind {
                val r = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                if (isIndeterminate) {
                    val v = indeterminateFractionState?.value ?: 0f
                    if (settings.reduceMotion) {
                        drawRoundRect(
                            color = startColor.copy(alpha = v.coerceIn(0.35f, 1f)),
                            size = size,
                            cornerRadius = r,
                        )
                    } else {
                        // bar 宽度为轨道 40%，按自身宽度从 -100% 平移至 +250%（完整穿越 0..trackWidth）
                        val barW = size.width * 0.40f
                        val left = v * barW
                        drawRoundRect(
                            color = startColor,
                            topLeft = Offset(left, 0f),
                            size = Size(barW, size.height),
                            cornerRadius = r,
                        )
                    }
                } else if (animatedProgress > 0.001f) {
                    val fillW = (size.width * animatedProgress).coerceIn(0f, size.width)
                    val offsetX = fillW - size.width
                    drawRoundRect(
                        color = startColor,
                        topLeft = Offset(offsetX, 0f),
                        size = size,
                        cornerRadius = r,
                    )
                }
            },
    )
}
