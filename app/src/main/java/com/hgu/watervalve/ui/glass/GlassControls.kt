package com.hgu.watervalve.ui.glass

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

/** 底部 3-Tab 条目定义。 */
@Immutable
data class GlassTabItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
)

/** 同 Window 玻璃菜单项定义。 */
@Immutable
data class GlassMenuItem(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false,
    val tintColor: Color? = null,
    val dividerBefore: Boolean = false,
    val onClick: () -> Unit,
)

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun Modifier.overflowLayout(overflowXPx: Int, overflowYPx: Int): Modifier = layout { measurable, c ->
    val w = (c.maxWidth + overflowXPx * 2).coerceAtLeast(1)
    val h = (c.maxHeight + overflowYPx * 2).coerceAtLeast(1)
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout(c.maxWidth, c.maxHeight) { placeable.place(-overflowXPx, -overflowYPx) }
}

private fun Path.setCapsule(left: Float, top: Float, width: Float, height: Float) {
    rewind()
    val r = height * 0.5f
    addRoundRect(RoundRect(left, top, left + width, top + height, CornerRadius(r, r)))
}

// ═══════════════════════════════════════════════════════════
// 按钮与常驻液态玻璃胶囊背景
// ═══════════════════════════════════════════════════════════

/** Liquid Glass 按钮（弹窗/卡片子树内必须传 `useBackdropBlur = false`）。 */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    material: GlassMaterial = GlassMaterial.Tinted,
    tintColor: Color? = null,
    contentColor: Color? = null,
    shape: Shape = CircleShape,
    cornerRadiusHint: Dp = 999.dp,
    shadowElevation: Dp = 6.dp,
    forceDarkSurface: Boolean = false,
    useBackdropBlur: Boolean = true,
    blurRadiusOverride: Dp? = null,
    tintAlphaOverride: Float? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val pressState = rememberGlassPressState()
    val resolvedColor = contentColor ?: when (material) {
        GlassMaterial.Tinted -> Color.White
        GlassMaterial.Clear -> if (forceDarkSurface || glacier.isDark) Color.White else glacier.textPrimary
        GlassMaterial.Regular -> glacier.textPrimary
    }

    GlassSurface(
        modifier = modifier
            .glassPressStretch(pressState, enabled = enabled)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        material = material,
        shape = shape,
        cornerRadiusHint = cornerRadiusHint,
        tintColor = tintColor,
        shadowElevation = if (enabled) shadowElevation else 0.dp,
        liftProgressProvider = { pressState.liftProgress },
        touchOffsetProvider = { pressState.touchOffset },
        forceDarkSurface = forceDarkSurface,
        useBackdropBlur = useBackdropBlur,
        blurRadiusOverride = blurRadiusOverride,
        tintAlphaOverride = tintAlphaOverride,
    ) {
        CompositionLocalProvider(LocalContentColor provides resolvedColor) {
            Row(
                modifier = Modifier.align(Alignment.Center).padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/** Liquid Glass 圆形图标按钮（直接复用 [GlassButton]）。 */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 44.dp,
    material: GlassMaterial = GlassMaterial.Regular,
    tintColor: Color? = null,
    contentColor: Color? = null,
    shadowElevation: Dp = 6.dp,
    forceDarkSurface: Boolean = false,
    useBackdropBlur: Boolean = true,
    blurRadiusOverride: Dp? = null,
    tintAlphaOverride: Float? = null,
    content: @Composable () -> Unit,
) {
    GlassButton(
        onClick = onClick,
        modifier = modifier.size(size),
        enabled = enabled,
        material = material,
        tintColor = tintColor,
        contentColor = contentColor,
        shape = CircleShape,
        cornerRadiusHint = 999.dp,
        shadowElevation = shadowElevation,
        forceDarkSurface = forceDarkSurface,
        useBackdropBlur = useBackdropBlur,
        blurRadiusOverride = blurRadiusOverride,
        tintAlphaOverride = tintAlphaOverride,
        contentPadding = PaddingValues(0.dp),
    ) {
        content()
    }
}

/**
 * 复用型常驻液态玻璃胶囊/正圆背景（`shadow` → `onSizeChanged` → `clip` → `graphicsLayer(renderEffect)` → `glassBackdropBlur`）：
 * 使用长生命周期 [LensShaderHolder] 在绘制阶段更新 `renderEffect`，调参或按压零重组。
 */
@Composable
internal fun LiquidGlassCapsuleBackdrop(
    modifier: Modifier = Modifier,
    shadowElevation: Dp,
    blurDp: Float,
    tintAlpha: Float,
    bevelWidthDp: Float,
    refractionDp: Float,
    dispersionDp: Float,
    centerZoom: Float = 1f,
    touchOffsetProvider: () -> Offset = { Offset.Zero },
    glowIntensityProvider: () -> Float = { 0f },
) {
    val settings = LocalGlassSettings.current
    val glacier = LocalGlacierColors.current
    val backdrop = LocalHazeState.current
    val density = LocalDensity.current
    val shaderHolder = rememberLensShaderHolder()

    val isBlurAvailable = backdrop != null && settings.renderTier != GlassRenderTier.HighContrastFallback
    val useAgsl = isBlurAvailable &&
        settings.renderTier == GlassRenderTier.FullAgsl &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    val resolvedTintAlpha = if (isBlurAvailable) {
        if (glacier.isDark) (tintAlpha * 0.96f).coerceIn(0.05f, 0.85f) else tintAlpha.coerceIn(0f, 0.85f)
    } else {
        0.88f
    }
    val shadowColor = if (glacier.isDark) Color.Black.copy(alpha = 0.55f) else Color(0xFF0A2444).copy(alpha = 0.22f)
    val shadowMod = if (shadowElevation > 0.dp) {
        Modifier.shadow(shadowElevation, CircleShape, clip = false, ambientColor = shadowColor, spotColor = shadowColor)
    } else {
        Modifier
    }

    if (useAgsl) {
        var boxSize by remember { mutableStateOf(IntSize.Zero) }
        val bevelPx = with(density) { bevelWidthDp.dp.toPx() }
        val refractPx = with(density) { refractionDp.dp.toPx() }
        val dispPx = with(density) { dispersionDp.dp.toPx() }
        val d = density.density
        val isDark = glacier.isDark

        Box(
            modifier = modifier
                .then(shadowMod)
                .onSizeChanged { boxSize = it }
                .clip(CircleShape)
                .graphicsLayer {
                    val w = boxSize.width
                    val h = boxSize.height
                    if (w > 0 && h > 0) {
                        val touch = touchOffsetProvider()
                        renderEffect = shaderHolder.obtain(
                            w, h, w * 0.5f, h * 0.5f, w * 0.5f, h * 0.5f,
                            bevelPx, refractPx, dispPx, centerZoom, 1f,
                            touch.x, touch.y, isDark, resolvedTintAlpha, d, 0f, glowIntensityProvider(),
                        )
                    }
                }
                .glassBackdropBlur(blurRadius = blurDp.dp, inputScale = 0.38f),
        )
    } else {
        Box(
            modifier = modifier
                .then(shadowMod)
                .clip(CircleShape)
                .glassBackdropBlur(blurRadius = blurDp.dp, inputScale = 0.38f)
                .drawWithCache {
                    val topC = if (glacier.isDark) Color(0xFF142034) else Color.White
                    val botC = if (glacier.isDark) Color(0xFF0D1524) else Color(0xFFF4F8FE)
                    val tintBrush = Brush.verticalGradient(
                        listOf(
                            topC.copy(alpha = (resolvedTintAlpha + 0.06f).coerceAtMost(0.95f)),
                            botC.copy(alpha = (resolvedTintAlpha - 0.04f).coerceAtLeast(0.02f)),
                        ),
                    )
                    val borderBrush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (glacier.isDark) 0.26f else 0.90f),
                            if (glacier.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                        ),
                    )
                    val strokePx = 1.dp.toPx()
                    onDrawBehind {
                        drawRect(brush = tintBrush)
                        drawRoundRect(borderBrush, cornerRadius = CornerRadius(size.height * 0.5f), style = Stroke(strokePx))
                    }
                },
        )
    }
}

/** 与底部 3-Tab 同款常驻液态玻璃材质的悬浮圆形按钮（右下角扫码入口可选样式）。 */
@Composable
fun GlassLiquidCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = GlassTokens.ControlXl,
    shadowElevation: Dp = 14.dp,
    contentColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val tuning = TabBarGlassTuning
    val pressState = rememberGlassPressState()
    val resolvedColor = contentColor ?: if (glacier.isDark) Color(0xFFE8EEF7) else Color(0xFF111827)

    Box(
        modifier = modifier
            .size(size)
            .glassPressStretch(pressState, enabled = enabled)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCapsuleBackdrop(
            modifier = Modifier.matchParentSize(),
            shadowElevation = if (enabled) shadowElevation else 0.dp,
            blurDp = tuning.barBlurDp,
            tintAlpha = tuning.barTintAlpha,
            bevelWidthDp = tuning.bevelWidthDp,
            refractionDp = tuning.refractionDp,
            dispersionDp = tuning.dispersionDp,
            touchOffsetProvider = { pressState.touchOffset },
            glowIntensityProvider = { pressState.liftProgress },
        )
        CompositionLocalProvider(LocalContentColor provides resolvedColor) { content() }
    }
}

// ═══════════════════════════════════════════════════════════
// 底部悬浮 3-Tab Liquid Glass 导航栏（Draw-Phase 零重组状态机）
// ═══════════════════════════════════════════════════════════

private enum class TabInteraction { Idle, BarDragging, PagerPaging }

@Stable
private class TabBarPhysicsState(
    initialIndex: Int,
    private val itemCount: Int,
    private val scope: CoroutineScope,
) {
    val indexAnim = Animatable(initialIndex.toFloat())
    val liftAnim = Animatable(0f)
    val barShiftAnim = Animatable(0f)
    val barStretchAnim = Animatable(0f)
    val squashAnim = Animatable(0f)

    var interaction by mutableStateOf(TabInteraction.Idle)
    var dragIndex by mutableFloatStateOf(initialIndex.toFloat())
    var dragShiftPx by mutableFloatStateOf(0f)
    var dragStretch by mutableFloatStateOf(0f)
    var dragSquash by mutableFloatStateOf(0f)
    var touchOffsetInLens by mutableStateOf(Offset.Zero)

    private var motionJob: Job? = null
    private var liftJob: Job? = null
    private var squashJob: Job? = null
    private var lastExtFrac = initialIndex.toFloat()
    private var lastExtNs = 0L

    val currentIndex: Float get() = if (interaction == TabInteraction.BarDragging) dragIndex else indexAnim.value
    val currentBarShiftPx: Float get() = if (interaction == TabInteraction.BarDragging) dragShiftPx else barShiftAnim.value
    val currentBarStretch: Float get() = if (interaction == TabInteraction.BarDragging) dragStretch else barStretchAnim.value
    val currentSquash: Float get() = if (interaction == TabInteraction.BarDragging) dragSquash else squashAnim.value
    val isLensActive: Boolean get() = liftAnim.value > 0.005f

    inline fun withLensRect(
        slotW: Float,
        lensH: Float,
        padPx: Float,
        barH: Float,
        reduceMotion: Boolean,
        block: (cx: Float, cy: Float, w: Float, h: Float, lift: Float) -> Unit,
    ) {
        val lift = liftAnim.value.coerceIn(0f, 1f)
        val sq = currentSquash
        val sx = lerp(1f, if (reduceMotion) 1f else TabBarGlassTuning.liftScaleX, lift) * (1f + sq)
        val sy = lerp(1f, if (reduceMotion) 1f else TabBarGlassTuning.liftScaleY, lift) / (1f + sq * 0.85f)
        block(padPx + (currentIndex + 0.5f) * slotW, barH * 0.5f, slotW * sx, lensH * sy, lift)
    }

    fun startBarPointer(reduceMotion: Boolean) {
        motionJob?.cancel()
        squashJob?.cancel()
        interaction = TabInteraction.BarDragging
        dragIndex = indexAnim.value
        dragShiftPx = barShiftAnim.value
        dragStretch = barStretchAnim.value
        dragSquash = 0f
        if (!reduceMotion) animateLift(1f)
    }

    fun updateBarDrag(
        rawFrac: Float,
        dx: Float,
        innerW: Float,
        velSlotsPerSec: Float,
        barShiftMaxPx: Float,
        reduceMotion: Boolean,
    ): Float {
        val maxIdx = (itemCount - 1).toFloat()
        var overscroll = 0f
        val clamped = when {
            rawFrac < 0f -> { overscroll = -0.22f * tanh(-rawFrac / 0.45f); overscroll }
            rawFrac > maxIdx -> { overscroll = 0.22f * tanh((rawFrac - maxIdx) / 0.45f); maxIdx + overscroll }
            else -> rawFrac
        }
        dragIndex = clamped
        dragShiftPx = (dx / innerW).coerceIn(-1f, 1f) * (barShiftMaxPx * 0.55f) + (overscroll / 0.22f) * barShiftMaxPx
        dragStretch = (overscroll / 0.22f) * 0.015f
        dragSquash = if (reduceMotion) 0f else computeSquash(velSlotsPerSec, overscroll)
        return clamped
    }

    fun endBarPointer(target: Int, releaseVel: Float, didDrag: Boolean, changedTab: Boolean, reduceMotion: Boolean) {
        val sIdx = dragIndex
        val sShift = dragShiftPx
        val sStretch = dragStretch
        val sSquash = dragSquash
        interaction = TabInteraction.Idle
        if (!didDrag && !changedTab) {
            animateLift(0f)
            return
        }
        flyTo(target, releaseVel, reduceMotion, sIdx, sShift, sStretch, sSquash)
    }

    suspend fun onExternalScroll(fraction: Float, reduceMotion: Boolean) {
        if (interaction == TabInteraction.BarDragging) return
        motionJob?.cancel()
        val clamped = fraction.coerceIn(0f, (itemCount - 1).toFloat())
        val nowNs = System.nanoTime()
        val dtSec = (nowNs - lastExtNs) / 1_000_000_000f
        val vel = if (lastExtNs > 0L && dtSec in 0.004f..0.2f) ((clamped - lastExtFrac) / dtSec).coerceIn(-12f, 12f) else 0f
        lastExtFrac = clamped
        lastExtNs = nowNs

        if (interaction != TabInteraction.PagerPaging) {
            interaction = TabInteraction.PagerPaging
            if (!reduceMotion) animateLift(1f)
        }
        indexAnim.snapTo(clamped)
        if (!reduceMotion) squashAnim.snapTo(lerp(squashAnim.value, computeSquash(vel, 0f), 0.35f))
    }

    fun onExternalEnd(settledIndex: Int, reduceMotion: Boolean) {
        if (interaction != TabInteraction.PagerPaging) return
        interaction = TabInteraction.Idle
        lastExtNs = 0L
        motionJob?.cancel()
        motionJob = scope.launch {
            val clamped = settledIndex.coerceIn(0, itemCount - 1).toFloat()
            if (reduceMotion) {
                indexAnim.snapTo(clamped)
                squashAnim.snapTo(0f)
            } else {
                launch { indexAnim.animateTo(clamped, spring(TabBarGlassTuning.slideDamping, TabBarGlassTuning.slideStiffness)) }
                launch { squashAnim.animateTo(0f, spring(0.55f, 420f)) }
            }
        }
        animateLift(0f)
    }

    fun syncSelectedFromExternal(target: Int, reduceMotion: Boolean) {
        if (interaction != TabInteraction.Idle) return
        val clamped = target.coerceIn(0, itemCount - 1)
        if (abs(indexAnim.value - clamped) > 0.01f && abs(indexAnim.targetValue - clamped) > 0.01f) {
            flyTo(clamped, 0f, reduceMotion)
        }
    }

    fun flyTo(
        target: Int,
        initialVelocity: Float,
        reduceMotion: Boolean,
        snapFrom: Float? = null,
        snapShift: Float? = null,
        snapStretch: Float? = null,
        snapSquash: Float? = null,
    ) {
        motionJob?.cancel()
        liftJob?.cancel()
        squashJob?.cancel()
        val clamped = target.coerceIn(0, itemCount - 1)
        motionJob = scope.launch {
            snapFrom?.let { indexAnim.snapTo(it) }
            snapShift?.let { barShiftAnim.snapTo(it) }
            snapStretch?.let { barStretchAnim.snapTo(it) }
            snapSquash?.let { squashAnim.snapTo(it) }

            if (reduceMotion) {
                indexAnim.snapTo(clamped.toFloat())
                liftAnim.snapTo(0f)
                barShiftAnim.snapTo(0f)
                barStretchAnim.snapTo(0f)
                squashAnim.snapTo(0f)
                return@launch
            }

            val liftUp = launch { liftAnim.animateTo(1f, spring(0.55f, 520f)) }
            val slideJob = launch {
                indexAnim.animateTo(
                    clamped.toFloat(),
                    spring(TabBarGlassTuning.slideDamping, TabBarGlassTuning.slideStiffness),
                    initialVelocity,
                )
            }
            launch { barShiftAnim.animateTo(0f, spring(0.62f, 340f)) }
            launch { barStretchAnim.animateTo(0f, spring(0.62f, 340f)) }
            squashJob = launch {
                while (slideJob.isActive) {
                    withFrameNanos { }
                    squashAnim.snapTo(lerp(squashAnim.value, computeSquash(indexAnim.velocity, 0f), 0.30f))
                }
                squashAnim.animateTo(0f, spring(0.55f, 420f))
            }

            val startNs = withFrameNanos { it }
            while (true) {
                val elapsedMs = (withFrameNanos { it } - startNs) / 1_000_000L
                val dist = abs(indexAnim.value - clamped)
                if ((elapsedMs >= 160L && dist < 0.16f) || (!slideJob.isActive && elapsedMs >= 150L) || elapsedMs >= 650L) break
            }
            liftUp.cancel()
            liftAnim.animateTo(0f, spring(0.68f, 380f))
        }
    }

    private fun animateLift(target: Float) {
        liftJob?.cancel()
        liftJob = scope.launch {
            val spec = if (target > 0.5f) spring<Float>(0.55f, 520f) else spring<Float>(0.68f, 380f)
            liftAnim.animateTo(target, spec)
        }
    }

    private fun computeSquash(velSlotsPerSec: Float, overscroll: Float): Float =
        (tanh(abs(velSlotsPerSec) * 0.22f) * TabBarGlassTuning.squashStrength + abs(overscroll) * 0.35f)
            .coerceIn(0f, 0.28f)
}

@Composable
private fun TabItemsRow(
    items: List<GlassTabItem>,
    selectedIndex: Int,
    isSelectedLayer: Boolean,
    registerSemantics: Boolean,
    onA11ySelect: ((Int) -> Unit)?,
    padDp: Dp,
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    val color = when {
        isSelectedLayer -> glacier.primary
        glacier.isDark -> Color(0xFFE8EEF7)
        else -> Color(0xFF111827)
    }
    val weight = if (isSelectedLayer) FontWeight.SemiBold else FontWeight.Medium

    Row(modifier = modifier.padding(padDp), verticalAlignment = Alignment.CenterVertically) {
        for (i in items.indices) {
            val item = items[i]
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (registerSemantics) {
                            Modifier.semantics(mergeDescendants = true) {
                                role = Role.Tab
                                selected = (i == selectedIndex)
                                if (onA11ySelect != null) onClick { onA11ySelect(i); true }
                            }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(
                        imageVector = if (isSelectedLayer) item.selectedIcon else item.icon,
                        contentDescription = if (registerSemantics) item.label else null,
                        tint = color,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(item.label, color = color, fontSize = 11.sp, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * 底部悬浮 3-Tab Liquid Glass 导航栏（Draw-Phase 零重组 + 长生命周期着色器 + 首帧离屏预热）。
 */
@Composable
fun GlassFloatingTabBar(
    items: List<GlassTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    pagerActiveProvider: (() -> Boolean)? = null,
    pagerFractionProvider: (() -> Float)? = null,
    onBarDragStart: (() -> Unit)? = null,
    onBarDragFraction: ((Float) -> Unit)? = null,
    onBarDragEnd: ((targetIndex: Int) -> Unit)? = null,
) {
    val itemCount = items.size
    if (itemCount <= 0) return

    val settings = LocalGlassSettings.current
    val glacier = LocalGlacierColors.current
    val density = LocalDensity.current
    val tuning = TabBarGlassTuning
    val scope = rememberCoroutineScope()

    val latestSelected by rememberUpdatedState(selectedIndex)
    val latestReduceMotion by rememberUpdatedState(settings.reduceMotion)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnDragStart by rememberUpdatedState(onBarDragStart)
    val latestOnDragFraction by rememberUpdatedState(onBarDragFraction)
    val latestOnDragEnd by rememberUpdatedState(onBarDragEnd)

    val state = remember(itemCount) { TabBarPhysicsState(selectedIndex, itemCount, scope) }
    val lensShaderHolder = rememberLensShaderHolder()
    val refractionSourceLayer = rememberGraphicsLayer()
    val clipPath = remember { Path() }

    val padDp = 4.dp
    val overflowXDp = 20.dp
    val overflowYDp = 16.dp
    val padPx = with(density) { padDp.toPx() }
    val overflowXPx = with(density) { overflowXDp.roundToPx() }
    val overflowYPx = with(density) { overflowYDp.roundToPx() }
    val barShiftMaxPx = with(density) { 3.5.dp.toPx() }
    val agslCapable = settings.renderTier == GlassRenderTier.FullAgsl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    // 首帧后仅录 1 帧离屏纹理热好 FBO（lift == 0f，零视觉变化），后续静止态直接截断 drawContent 保持 Zero Idle Cost
    var warmupFramePending by remember { mutableStateOf(agslCapable) }
    LaunchedEffect(agslCapable) {
        if (!agslCapable) return@LaunchedEffect
        withFrameNanos { }
        warmupFramePending = false
    }

    LaunchedEffect(pagerActiveProvider, pagerFractionProvider, state) {
        val activeProv = pagerActiveProvider ?: return@LaunchedEffect
        val fracProv = pagerFractionProvider ?: return@LaunchedEffect
        snapshotFlow { if (activeProv()) fracProv() else Float.NaN }.collect { frac ->
            if (!frac.isNaN()) state.onExternalScroll(frac, latestReduceMotion)
            else state.onExternalEnd(latestSelected, latestReduceMotion)
        }
    }
    LaunchedEffect(selectedIndex) { state.syncSelectedFromExternal(selectedIndex, latestReduceMotion) }

    val isLensActive by remember { derivedStateOf { state.isLensActive } }
    val a11ySelect = remember(state) {
        { idx: Int ->
            if (idx != latestSelected) {
                state.flyTo(idx, 0f, latestReduceMotion)
                latestOnSelect(idx)
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .zIndex(if (isLensActive) 1f else 0f)
            .height(GlassTokens.BottomBarHeight)
            .graphicsLayer {
                clip = false
                val lift = state.liftAnim.value.coerceIn(0f, 1f)
                val barLift = if (latestReduceMotion) 1f else lerp(1f, tuning.barLiftScale, lift)
                val stretch = abs(state.currentBarStretch)
                translationX = state.currentBarShiftPx
                scaleX = barLift * (1f + stretch)
                scaleY = barLift * (1f - stretch * 0.4f)
            }
            .pointerInput(itemCount) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val innerW = (size.width.toFloat().coerceAtLeast(1f) - padPx * 2f).coerceAtLeast(1f)
                    val slotW = innerW / itemCount
                    val downX = down.position.x
                    val downSlot = ((downX - padPx) / slotW).toInt().coerceIn(0, itemCount - 1)
                    val curSelected = latestSelected
                    val startIndex = state.indexAnim.value
                    val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }

                    state.startBarPointer(latestReduceMotion)
                    var isDragging = false
                    var notifiedStart = false
                    var maxDx = 0f
                    var cancelled = false

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null) { cancelled = true; break }
                            if (!change.pressed) { tracker.addPosition(change.uptimeMillis, change.position); break }
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val dx = change.position.x - downX
                            if (abs(dx) > maxDx) maxDx = abs(dx)
                            if (maxDx > touchSlop) {
                                if (!isDragging) {
                                    isDragging = true
                                    notifiedStart = true
                                    latestOnDragStart?.invoke()
                                }
                                change.consume()
                            }
                            val frac = if (isDragging) {
                                val vel = (tracker.calculateVelocity().x / slotW).coerceIn(-12f, 12f)
                                state.updateBarDrag(startIndex + dx / slotW, dx, innerW, vel, barShiftMaxPx, latestReduceMotion)
                                    .also { latestOnDragFraction?.invoke(it) }
                            } else {
                                state.currentIndex
                            }
                            val cx = padPx + (frac + 0.5f) * slotW
                            state.touchOffsetInLens = Offset(change.position.x - cx, change.position.y - size.height * 0.5f)
                        }
                    } finally {
                        val vel = if (!cancelled && isDragging) (tracker.calculateVelocity().x / slotW).coerceIn(-10f, 10f) else 0f
                        val target = when {
                            cancelled -> curSelected
                            isDragging -> state.dragIndex.roundToInt().coerceIn(0, itemCount - 1)
                            else -> downSlot
                        }
                        val changed = target != curSelected
                        state.endBarPointer(target, vel, isDragging, changed, latestReduceMotion)
                        if (notifiedStart) latestOnDragEnd?.invoke(target)
                        else if (!cancelled && changed) latestOnSelect(target)
                    }
                }
            },
    ) {
        val barW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val barH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val slotW = ((barW - padPx * 2f).coerceAtLeast(1f)) / itemCount
        val lensH = (barH - padPx * 2f).coerceAtLeast(1f)

        LiquidGlassCapsuleBackdrop(
            modifier = Modifier.matchParentSize(),
            shadowElevation = 16.dp,
            blurDp = tuning.barBlurDp,
            tintAlpha = tuning.barTintAlpha,
            bevelWidthDp = tuning.bevelWidthDp,
            refractionDp = tuning.refractionDp,
            dispersionDp = tuning.dispersionDp,
        )

        // 静止态浅冷灰凹槽（纯 drawBehind，零重组）
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val vis = 1f - smoothstep(0f, 0.28f, state.liftAnim.value.coerceIn(0f, 1f))
                    if (vis <= 0.005f) return@drawBehind
                    val left = padPx + state.currentIndex * slotW
                    val darkA = (tuning.pillAlpha / TabBarGlassTuning.DEFAULT_PILL_ALPHA.coerceAtLeast(0.005f) * 0.10f).coerceIn(0f, 0.30f)
                    val pillCol = if (glacier.isDark) Color.White else Color(0xFF0B1524)
                    val r = CornerRadius(lensH * 0.5f)
                    drawRoundRect(pillCol.copy(alpha = (if (glacier.isDark) darkA else tuning.pillAlpha) * vis), Offset(left, padPx), Size(slotW, lensH), r)
                    drawRoundRect(Color.White.copy(alpha = (if (glacier.isDark) 0.20f else 0.48f) * vis), Offset(left, padPx), Size(slotW, lensH), r, Stroke(1.dp.toPx()))
                },
        )

        TabItemsRow(items, selectedIndex, isSelectedLayer = false, registerSemantics = true, onA11ySelect = a11ySelect, padDp = padDp, modifier = Modifier.matchParentSize())

        // 静止态裁剪蓝色高亮层（draw-phase 零重组、零 Path 分配）
        TabItemsRow(
            items, selectedIndex, isSelectedLayer = true, registerSemantics = false, onA11ySelect = null, padDp = padDp,
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    val lift = state.liftAnim.value.coerceIn(0f, 1f)
                    alpha = if (agslCapable) 1f - smoothstep(0f, 0.22f, lift) else 1f - smoothstep(0.05f, 0.28f, lift)
                }
                .drawWithContent {
                    state.withLensRect(slotW, lensH, padPx, barH, latestReduceMotion) { cx, cy, lw, lh, lift ->
                        if (lift > 0.28f) return@drawWithContent
                        clipPath.setCapsule(cx - lw * 0.5f, cy - lh * 0.5f, lw, lh)
                        clipPath(clipPath) { this@drawWithContent.drawContent() }
                    }
                },
        )

        if (agslCapable) {
            val extMod = remember(overflowXPx, overflowYPx) { Modifier.overflowLayout(overflowXPx, overflowYPx) }
            val extW = (barW.roundToInt() + overflowXPx * 2).coerceAtLeast(1)
            val extH = (barH.roundToInt() + overflowYPx * 2).coerceAtLeast(1)

            // Layer B：常驻树上消除按下/松手 attach-detach 卡顿；静止态截断 drawContent，0 模糊 0 绘制
            Box(
                modifier = extMod.drawWithContent {
                    if (state.liftAnim.value > 0.002f || warmupFramePending) {
                        refractionSourceLayer.record { this@drawWithContent.drawContent() }
                    }
                },
            ) {
                Box(modifier = Modifier.matchParentSize().glassBackdropBlur((tuning.barBlurDp * 0.62f).dp, inputScale = 0.25f))
                val sourceTintAlpha = (tuning.barTintAlpha * 0.72f).coerceIn(0.03f, 0.55f)
                Spacer(
                    modifier = Modifier
                        .matchParentSize()
                        .padding(horizontal = overflowXDp, vertical = overflowYDp)
                        .clip(CircleShape)
                        .drawBehind {
                            drawRect((if (glacier.isDark) Color(0xFF132036) else Color.White).copy(alpha = sourceTintAlpha))
                            drawRoundRect(
                                Color.White.copy(alpha = if (glacier.isDark) 0.24f else 0.78f),
                                cornerRadius = CornerRadius(size.height * 0.5f),
                                style = Stroke(0.8.dp.toPx()),
                            )
                        },
                )
                TabItemsRow(
                    items, selectedIndex, isSelectedLayer = true, registerSemantics = false, onA11ySelect = null, padDp = padDp,
                    modifier = Modifier.matchParentSize().padding(horizontal = overflowXDp, vertical = overflowYDp),
                )
            }

            // Layer C：AGSL 凸透镜输出层（常驻 + Draw Phase 更新 RenderEffect，滑动全周期 0 重组）
            val bevelPx = with(density) { tuning.bevelWidthDp.dp.toPx() }
            val refractPx = with(density) { tuning.refractionDp.dp.toPx() }
            val dispPx = with(density) { tuning.dispersionDp.dp.toPx() }
            val d = density.density
            val isDark = glacier.isDark

            Spacer(
                modifier = extMod
                    .graphicsLayer {
                        clip = false
                        state.withLensRect(slotW, lensH, padPx, barH, latestReduceMotion) { cx, cy, lw, lh, lift ->
                            if (lift <= 0.002f) {
                                alpha = 0f
                                renderEffect = null
                            } else {
                                alpha = 1f
                                val touch = state.touchOffsetInLens
                                renderEffect = lensShaderHolder.obtain(
                                    extW, extH, overflowXPx + cx, overflowYPx + cy, lw * 0.5f, lh * 0.5f,
                                    bevelPx, refractPx, dispPx, tuning.centerZoom, lift,
                                    touch.x, touch.y, isDark, tuning.lensTintAlpha, d, 1f, lift,
                                )
                            }
                        }
                    }
                    .drawBehind { if (state.liftAnim.value > 0.002f) drawLayer(refractionSourceLayer) },
            )
        } else if (isLensActive) {
            val extMod = remember(overflowXPx, overflowYPx) { Modifier.overflowLayout(overflowXPx, overflowYPx) }
            val fbClipPath = remember { Path() }
            Box(modifier = extMod) {
                Spacer(
                    modifier = Modifier.matchParentSize().drawBehind {
                        state.withLensRect(slotW, lensH, padPx, barH, latestReduceMotion) { cx, cy, lw, lh, lift ->
                            if (lift <= 0.005f) return@drawBehind
                            val tl = Offset(overflowXPx + cx - lw * 0.5f, overflowYPx + cy - lh * 0.5f)
                            val sz = Size(lw, lh)
                            val r = CornerRadius(lh * 0.5f)
                            val base = if (glacier.isDark) Color(0xFF1D314F) else Color.White
                            drawRoundRect(base.copy(alpha = (if (glacier.isDark) 0.46f else 0.58f) * lift), tl, sz, r)
                            drawRoundRect(Color.White.copy(alpha = 0.80f * lift), tl, sz, r, Stroke(1.2.dp.toPx()))
                        }
                    },
                )
                TabItemsRow(
                    items, selectedIndex, isSelectedLayer = true, registerSemantics = false, onA11ySelect = null, padDp = padDp,
                    modifier = Modifier
                        .matchParentSize()
                        .padding(horizontal = overflowXDp, vertical = overflowYDp)
                        .graphicsLayer { alpha = smoothstep(0f, 0.25f, state.liftAnim.value.coerceIn(0f, 1f)) }
                        .drawWithContent {
                            state.withLensRect(slotW, lensH, padPx, barH, latestReduceMotion) { cx, cy, lw, lh, _ ->
                                fbClipPath.setCapsule(cx - lw * 0.5f, cy - lh * 0.5f, lw, lh)
                                clipPath(fbClipPath) { this@drawWithContent.drawContent() }
                            }
                        },
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 扫码页双模式悬浮分段控制器
// ═══════════════════════════════════════════════════════════

/** 扫码页双模式悬浮分段控制器（双层矢量裁剪 Lifted Lens，实时读取尺寸防旋转错位）。 */
@Composable
fun GlassSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    forceDarkSurface: Boolean = false,
) {
    val itemCount = options.size
    if (itemCount <= 0) return

    val settings = LocalGlassSettings.current
    val glacier = LocalGlacierColors.current
    val density = LocalDensity.current
    val padPx = with(density) { 4.dp.toPx() }
    val darkStyle = forceDarkSurface || glacier.isDark
    val latestSelected by rememberUpdatedState(selectedIndex)
    val latestOnSelect by rememberUpdatedState(onSelect)

    var isGestureActive by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(selectedIndex.toFloat()) }
    var touchOffsetInLens by remember { mutableStateOf(Offset.Zero) }
    val segClipPath = remember { Path() }

    val animatedIndexState = animateFloatAsState(
        targetValue = (if (isDragging) dragFraction else selectedIndex.toFloat()).coerceIn(0f, (itemCount - 1).toFloat()),
        animationSpec = if (isDragging) GlassTokens.DragSpring else GlassTokens.SlideSpring,
        label = "segmentIndex",
    )
    val liftProgressState = animateFloatAsState(
        targetValue = if (isGestureActive) 1f else 0f,
        animationSpec = GlassTokens.PressSpring,
        label = "segmentLift",
    )

    BoxWithConstraints(
        modifier = modifier
            .height(GlassTokens.ControlLg)
            .pointerInput(itemCount) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slotW = ((size.width.toFloat().coerceAtLeast(1f) - padPx * 2f).coerceAtLeast(1f)) / itemCount
                    val downX = down.position.x
                    val downSlot = ((downX - padPx) / slotW).toInt().coerceIn(0, itemCount - 1)
                    isGestureActive = true
                    isDragging = false
                    dragFraction = ((downX - padPx - slotW * 0.5f) / slotW).coerceIn(0f, (itemCount - 1).toFloat())
                    var maxDx = 0f
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.let { cs -> cs.firstOrNull { it.id == down.id } ?: cs.firstOrNull() }
                            if (change == null || !change.pressed) break
                            val dx = abs(change.position.x - downX)
                            if (dx > maxDx) maxDx = dx
                            if (maxDx > touchSlop) { isDragging = true; change.consume() }
                            val curFrac = ((change.position.x - padPx - slotW * 0.5f) / slotW).coerceIn(0f, (itemCount - 1).toFloat())
                            dragFraction = curFrac
                            touchOffsetInLens = Offset(change.position.x - (padPx + (curFrac + 0.5f) * slotW), change.position.y - size.height * 0.5f)
                        }
                    } finally {
                        val finalIndex = if (isDragging) dragFraction.roundToInt().coerceIn(0, itemCount - 1) else downSlot
                        isGestureActive = false
                        isDragging = false
                        if (finalIndex != latestSelected) latestOnSelect(finalIndex)
                    }
                }
            },
    ) {
        val slotW = ((constraints.maxWidth.toFloat().coerceAtLeast(1f) - padPx * 2f).coerceAtLeast(1f)) / itemCount
        val lensH = (constraints.maxHeight.toFloat().coerceAtLeast(1f) - padPx * 2f).coerceAtLeast(1f)

        GlassSurface(Modifier.matchParentSize(), GlassMaterial.Regular, CircleShape, 999.dp, shadowElevation = 10.dp, forceDarkSurface = forceDarkSurface) {}

        Row(Modifier.fillMaxSize().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in 0 until itemCount) {
                Box(Modifier.weight(1f).fillMaxHeight().semantics { selected = (i == selectedIndex) }, contentAlignment = Alignment.Center) {
                    Text(
                        options[i],
                        color = if (forceDarkSurface) Color.White.copy(alpha = 0.78f) else glacier.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        val lensMod = Modifier
            .offset { IntOffset((padPx + animatedIndexState.value * slotW).roundToInt(), padPx.roundToInt()) }
            .size(width = with(density) { slotW.toDp() }, height = with(density) { lensH.toDp() })
            .graphicsLayer {
                val s = if (settings.reduceMotion || settings.simplified) 1f else (1f + 0.06f * liftProgressState.value)
                scaleX = s
                scaleY = s
            }

        GlassSurface(
            modifier = lensMod,
            material = GlassMaterial.Clear,
            shape = CircleShape,
            cornerRadiusHint = 999.dp,
            shadowElevation = 8.dp,
            liftProgressProvider = { liftProgressState.value },
            touchOffsetProvider = { touchOffsetInLens },
            forceDarkSurface = forceDarkSurface,
        ) {
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val fillBrush = Brush.verticalGradient(
                            listOf(
                                if (darkStyle) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.90f),
                                if (darkStyle) glacier.primary.copy(alpha = 0.20f) else Color(0xFFE7F2FF).copy(alpha = 0.78f),
                            ),
                        )
                        val borderBrush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = if (darkStyle) 0.34f else 0.96f),
                                glacier.primary.copy(alpha = if (darkStyle) 0.28f else 0.22f),
                            ),
                        )
                        val strokePx = 1.dp.toPx()
                        onDrawBehind {
                            val idleAlpha = (1f - liftProgressState.value).coerceIn(0f, 1f)
                            if (idleAlpha > 0.01f) {
                                drawRect(fillBrush, alpha = idleAlpha)
                                drawRoundRect(
                                    borderBrush,
                                    alpha = idleAlpha,
                                    cornerRadius = CornerRadius(size.height * 0.5f),
                                    style = Stroke(strokePx),
                                )
                            }
                        }
                    },
            )
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .drawWithContent {
                    val lensLeft = padPx + animatedIndexState.value * slotW
                    val lensScale = if (settings.reduceMotion || settings.simplified) 1f else (1f + 0.06f * liftProgressState.value)
                    val cx = (lensLeft - padPx) + slotW * 0.5f
                    val cy = size.height * 0.5f
                    val hw = slotW * lensScale * 0.5f
                    val hh = size.height * lensScale * 0.5f
                    val l = (cx - hw).coerceIn(0f, size.width)
                    val r = (cx + hw).coerceIn(l, size.width)
                    val t = (cy - hh).coerceIn(0f, size.height)
                    val b = (cy + hh).coerceIn(t, size.height)
                    segClipPath.setCapsule(l, t, r - l, b - t)
                    clipPath(segClipPath) { this@drawWithContent.drawContent() }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in 0 until itemCount) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(
                        options[i],
                        color = if (forceDarkSurface) Color.White else glacier.primary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════
// 同 Window 菜单、对话框与置换文本
// ═══════════════════════════════════════════════════════════

/** 同 Window 玻璃弹出菜单（挂载至 [GlassOverlayHost]，采用 Glisse 水滴形态变换与滑选高亮底板）。 */
@Composable
fun GlassDropdownMenu(
    expanded: Boolean,
    anchorBounds: Rect?,
    onDismissRequest: () -> Unit,
    items: List<GlassMenuItem>,
    triggerIcon: ImageVector? = null,
    onMorphProgress: ((Float) -> Unit)? = null,
) {
    GlisseGlassDropdownMenu(
        expanded = expanded,
        anchorBounds = anchorBounds,
        onDismissRequest = onDismissRequest,
        items = items,
        triggerIcon = triggerIcon,
        onMorphProgress = onMorphProgress,
    )
}

/** 同 Window 玻璃对话框（挂载至 [GlassOverlayHost]，支持强更/封禁禁关与 `imePadding()` 避让）。 */
@Composable
fun GlassDialog(
    onDismissRequest: () -> Unit,
    dismissible: Boolean = true,
    title: String,
    icon: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    extraButton: (@Composable () -> Unit)? = null,
) {
    val glacier = LocalGlacierColors.current
    GlassOverlayPortal(dismissible = dismissible, scrimAlpha = 0.36f, onDismiss = onDismissRequest) {
        Box(
            modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 24.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(
                modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } },
                material = GlassMaterial.Regular,
                shape = GlassTokens.DialogShape,
                cornerRadiusHint = GlassTokens.DialogRadius,
                shadowElevation = 20.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(22.dp)) {
                    if (icon != null) {
                        Box(modifier = Modifier.align(Alignment.CenterHorizontally)) { icon() }
                        Spacer(Modifier.height(12.dp))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = glacier.textPrimary,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = if (icon != null) TextAlign.Center else TextAlign.Start,
                    )
                    Spacer(Modifier.height(12.dp))
                    Column(modifier = Modifier.fillMaxWidth(), content = content)
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        extraButton?.invoke()
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

/** 文案平滑置换控件（250ms 旧文案微缩淡出 + 新文案浮现，`reduceMotion` 时直切）。 */
@Composable
fun GlassSwapText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalGlacierColors.current.textPrimary,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    if (LocalGlassSettings.current.reduceMotion) {
        Text(text, modifier = modifier, color = color, style = style, textAlign = textAlign, maxLines = maxLines)
        return
    }
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (fadeIn(tween(GlassTokens.QuickDurationMs)) + scaleIn(tween(GlassTokens.QuickDurationMs), 0.94f))
                .togetherWith(fadeOut(tween(GlassTokens.QuickDurationMs)) + scaleOut(tween(GlassTokens.QuickDurationMs), 0.94f))
        },
        modifier = modifier,
        label = "glassSwapText",
    ) { currentText ->
        Text(currentText, color = color, style = style, textAlign = textAlign, maxLines = maxLines)
    }
}
