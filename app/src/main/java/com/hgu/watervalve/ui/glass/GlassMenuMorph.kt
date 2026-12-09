package com.hgu.watervalve.ui.glass

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/** Glisse 水滴垂坠弧度查找表（21 点分段线性插值）。 */
private val MENU_DROP_Y_CURVE = floatArrayOf(
    0f, .02f, .07f, .13f, .21f, .30f, .38f, .47f, .56f, .65f,
    .73f, .82f, .89f, .95f, .99f, 1f, .98f, .92f, .78f, .50f, 0f,
)

/** Glisse 横向甩动偏移查找表。 */
private val MENU_THROW_X_CURVE = floatArrayOf(
    0f, .07f, .24f, .46f, .69f, .88f, 1f, .98f, .89f, .80f,
    .72f, .64f, .57f, .52f, .42f, .31f, .21f, .10f, 0f, 0f, 0f,
)

/** Glisse 水滴倾角曲线（单位 deg，峰值 11.1°）。 */
private val MENU_SWING_DEG_CURVE = floatArrayOf(
    0f, .4f, .8f, 4.5f, 9.5f, 11.1f, 10.1f, 8.4f, 6.8f, 4.9f,
    2.9f, 1.9f, 1.1f, .2f, 0f, 0f, 0f, 0f, 0f, 0f, 0f,
)
private const val MENU_SWING_CURVE_PEAK = 11.1f

internal fun sampleCurve(table: FloatArray, t: Float): Float {
    val clamped = t.coerceIn(0f, 1f)
    val scaled = clamped * (table.size - 1)
    val idx = floor(scaled).toInt().coerceIn(0, table.size - 2)
    val frac = scaled - idx
    return table[idx] + (table[idx + 1] - table[idx]) * frac
}

/** Glisse 指数橡胶阻尼偏移：`sign(d) * maxPull * (1 - exp(-|d| * 0.12 / maxPull))`。 */
internal fun evaluateMenuRubberPull(deltaPx: Float, maxPullPx: Float): Float {
    if (maxPullPx <= 0.01f || abs(deltaPx) < 0.01f) return 0f
    return sign(deltaPx) * maxPullPx * (1f - exp(-abs(deltaPx) * 0.12f / maxPullPx))
}

/** Glisse 菜单水滴变形单帧纯数学几何结果（纯函数可单测）。 */
@Immutable
internal data class MenuMorphGeometry(
    val settled: Boolean,
    val dropLeft: Float,
    val dropTop: Float,
    val dropWidth: Float,
    val dropHeight: Float,
    val centerX: Float,
    val centerY: Float,
    val rotationDeg: Float,
    val radiusX: Float,
    val radiusTopY: Float,
    val radiusBottomY: Float,
    val landed: Float,
    val surfaceAlpha: Float,
    val anchorButtonAlpha: Float,
    val glyphAlpha: Float,
    val glyphScale: Float,
    val glyphBlurPx: Float,
    val contentScale: Float,
    val contentLeft: Float,
    val contentTop: Float,
    val contentAlpha: Float,
    val contentBlurPx: Float,
)

/**
 * 忠实移植 Glisse `Menu` 水滴形态变换算法：
 * 锚点原位收束蓄力 → 垂坠摇摆甩出（梨形不对称圆角）→ 舒展着陆为液态玻璃菜单卡；
 * 收起时优先快速隐去文字，再以水滴回吸方式归位至原按钮。
 */
internal fun evaluateMenuMorphGeometry(
    progress: Float,
    isLeaving: Boolean,
    anchorW: Float,
    anchorH: Float,
    menuW: Float,
    menuH: Float,
    cornerRadiusPx: Float,
    alignEnd: Boolean,
    openUp: Boolean,
    squeezeStrength: Float = MenuGlassTuning.DEFAULT_SQUEEZE_STRENGTH,
    dropletDropFactor: Float = MenuGlassTuning.DEFAULT_DROPLET_DROP_FACTOR,
    dropletSwingDeg: Float = MenuGlassTuning.DEFAULT_DROPLET_SWING_DEG,
    horizontalThrow: Float = MenuGlassTuning.DEFAULT_HORIZONTAL_THROW,
    contentBlurMaxPx: Float = 0f,
    glyphBlurMaxPx: Float = 0f,
): MenuMorphGeometry {
    val safeAnchorW = anchorW.coerceAtLeast(1f)
    val safeAnchorH = anchorH.coerceAtLeast(1f)
    val safeMenuW = menuW.coerceAtLeast(safeAnchorW)
    val safeMenuH = menuH.coerceAtLeast(safeAnchorH)

    val l = progress.coerceIn(0f, 1f)
    val settled = !isLeaving && l >= 0.999f

    val f = if (l < 0.4f) {
        val s = sin(PI * l / 0.4).toFloat()
        s * s
    } else {
        0f
    }
    val p = ((l - 0.27f) / 0.73f).coerceIn(0f, 1f).pow(1.45f)

    val sqW = squeezeStrength.coerceIn(0f, 0.55f)
    val sqH = sqW * (0.20f / 0.32f)

    val dropWidth = if (settled) {
        safeMenuW
    } else {
        (safeAnchorW * (1f - sqW * f) + (safeMenuW - safeAnchorW) * p).coerceAtLeast(8f)
    }

    val maxDrop = min(1.85f * safeAnchorH, 0.30f * (safeMenuH - safeAnchorH).coerceAtLeast(0f)) *
        dropletDropFactor.coerceAtLeast(0f)
    val h = if (settled) 0f else maxDrop * sampleCurve(MENU_DROP_Y_CURVE, l)

    val stretchEnvelope = (l / 0.18f).coerceIn(0f, 1f) * ((0.9f - l) / 0.4f).coerceIn(0f, 1f)
    val stretchFloor = min(
        dropWidth * (1f + 0.45f * stretchEnvelope),
        (safeMenuH - h).coerceAtLeast(safeAnchorH * 0.5f),
    )
    val dropHeight = if (settled) {
        safeMenuH
    } else {
        max(safeAnchorH * (1f - sqH * f) + (safeMenuH - safeAnchorH) * p, stretchFloor).coerceAtLeast(8f)
    }

    val throwPx = if (settled) 0f else horizontalThrow * safeAnchorW * sampleCurve(MENU_THROW_X_CURVE, l)
    val dropLeft = if (alignEnd) safeMenuW - dropWidth - throwPx else throwPx
    val dropTop = if (openUp) safeMenuH - h - dropHeight else h

    val swingNorm = if (settled) 0f else sampleCurve(MENU_SWING_DEG_CURVE, l) / MENU_SWING_CURVE_PEAK
    val swingSign = (if (alignEnd) 1f else -1f) * (if (openUp) -1f else 1f)
    val rotationDeg = swingSign * swingNorm * dropletSwingDeg

    val halfMin = min(dropWidth, dropHeight) * 0.5f
    val clampedTargetR = cornerRadiusPx.coerceIn(0f, halfMin)
    val landedRaw = ((l - 0.90f) / 0.09f).coerceIn(0f, 1f)
    val landed = if (settled) 1f else landedRaw * landedRaw
    val radiusX = if (settled) clampedTargetR else halfMin + (clampedTargetR - halfMin) * landed
    val topRatio = if (openUp) 0.38f else 0.62f
    val bottomRatio = if (openUp) 0.62f else 0.38f
    val radiusTopY = if (settled) clampedTargetR else (radiusX + (topRatio * dropHeight - radiusX) * swingNorm).coerceAtLeast(radiusX)
    val radiusBottomY = if (settled) clampedTargetR else (radiusX + (bottomRatio * dropHeight - radiusX) * swingNorm).coerceAtLeast(radiusX)

    val surfaceAlpha = (l / 0.08f).coerceIn(0f, 1f)
    val anchorButtonAlpha = 1f - surfaceAlpha
    val glyphAlpha = 1f - ((l - 0.06f) / 0.16f).coerceIn(0f, 1f)
    val glyphScale = (dropWidth / safeAnchorW).coerceIn(0.2f, 2f)
    val glyphBlurPx = if (l <= 0.001f) 0f else glyphBlurMaxPx * (l / 0.20f).coerceIn(0f, 1f)

    val contentScale = if (settled) 1f else min(1f, 1.3f * dropWidth / safeMenuW).coerceAtLeast(0.1f)
    val contentLeft = if (settled) 0f else dropLeft + (dropWidth - safeMenuW * contentScale) * 0.5f
    val contentTop = if (settled) 0f else if (openUp) dropTop + dropHeight - safeMenuH * contentScale else dropTop
    val contentAlpha = if (isLeaving) {
        ((l - 0.55f) / 0.45f).coerceIn(0f, 1f)
    } else {
        ((l - 0.30f) / 0.40f).coerceIn(0f, 1f)
    }
    val contentBlurPx = if (settled || l < 0.30f) 0f else contentBlurMaxPx * (1f - p)

    return MenuMorphGeometry(
        settled = settled,
        dropLeft = dropLeft,
        dropTop = dropTop,
        dropWidth = dropWidth,
        dropHeight = dropHeight,
        centerX = dropLeft + dropWidth * 0.5f,
        centerY = dropTop + dropHeight * 0.5f,
        rotationDeg = rotationDeg,
        radiusX = radiusX,
        radiusTopY = radiusTopY,
        radiusBottomY = radiusBottomY,
        landed = landed,
        surfaceAlpha = surfaceAlpha,
        anchorButtonAlpha = anchorButtonAlpha,
        glyphAlpha = glyphAlpha,
        glyphScale = glyphScale,
        glyphBlurPx = glyphBlurPx,
        contentScale = contentScale,
        contentLeft = contentLeft,
        contentTop = contentTop,
        contentAlpha = contentAlpha,
        contentBlurPx = contentBlurPx,
    )
}

/** 动态梨形水滴轮廓，用于硬件级 `graphicsLayer` 实时裁剪与轮廓阴影。 */
private data class DropletOutlineShape(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val radiusX: Float,
    val radiusTopY: Float,
    val radiusBottomY: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (width <= 0.5f || height <= 0.5f) {
            return Outline.Rectangle(Rect.Zero)
        }
        val topCorner = CornerRadius(radiusX, radiusTopY)
        val bottomCorner = CornerRadius(radiusX, radiusBottomY)
        return Outline.Rounded(
            RoundRect(
                left = left,
                top = top,
                right = left + width,
                bottom = top + height,
                topLeftCornerRadius = topCorner,
                topRightCornerRadius = topCorner,
                bottomRightCornerRadius = bottomCorner,
                bottomLeftCornerRadius = bottomCorner,
            ),
        )
    }
}

private enum class MenuPhase { Closed, Open, Leaving }

private class DecalBlurEffectHolder {
    private var cachedBucket: Int = -1
    private var cachedEffect: RenderEffect? = null

    fun getOrNull(radiusPx: Float): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || radiusPx <= 0.5f) {
            return null
        }
        val bucket = (radiusPx * 2f).roundToInt().coerceAtLeast(1)
        if (bucket == cachedBucket) {
            return cachedEffect
        }
        val q = bucket * 0.5f
        val effect = BlurEffect(radiusX = q, radiusY = q, edgeTreatment = TileMode.Decal)
        cachedBucket = bucket
        cachedEffect = effect
        return effect
    }
}

/**
 * Glisse 风格液态水滴下拉菜单（挂载至同 Window [GlassOverlayHost]）：
 * - 从触发按钮原位水滴变形展开（先收束蓄力、垂坠摇摆、梨形圆角、图标模糊融出、内容焦散浮现）；
 * - 退场采用 Glisse 欠阻尼回吸曲线，过零即净收尾，且退场期立即释放全屏指针拦截；
 * - 支持手指在菜单上按压微抬、指数橡胶漂移与滑选高亮底板（Scrubbing Plate）；
 * - 全部关键动效与光学参数直连 [MenuGlassTuning]，可在开发者选项实时调节。
 */
@Composable
internal fun GlisseGlassDropdownMenu(
    expanded: Boolean,
    anchorBounds: Rect?,
    onDismissRequest: () -> Unit,
    items: List<GlassMenuItem>,
    triggerIcon: ImageVector? = null,
    onMorphProgress: ((Float) -> Unit)? = null,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val tuning = MenuGlassTuning
    val scope = rememberCoroutineScope()

    val latestOnDismiss by rememberUpdatedState(onDismissRequest)
    val latestOnMorphProgress by rememberUpdatedState(onMorphProgress)

    var phase by remember { mutableStateOf(MenuPhase.Closed) }
    var renderedItems by remember { mutableStateOf(items) }
    var capturedAnchor by remember { mutableStateOf(anchorBounds) }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }

    val morphAnim = remember { Animatable(0f) }

    // 同步外部 expanded 状态驱动三态机，保留快照避免退场期间文案闪烁
    LaunchedEffect(expanded, items, anchorBounds) {
        if (expanded && items.isNotEmpty()) {
            renderedItems = items
            if (anchorBounds != null) capturedAnchor = anchorBounds
            phase = MenuPhase.Open
        } else if (!expanded && phase == MenuPhase.Open) {
            phase = MenuPhase.Leaving
        }
    }

    DisposableEffect(Unit) {
        onDispose { latestOnMorphProgress?.invoke(0f) }
    }

    if (phase == MenuPhase.Closed || renderedItems.isEmpty()) {
        return
    }

    val isMeasured = menuSize.width > 0 && menuSize.height > 0

    // 驱动展开与收起物理弹簧（收起遵循 Glisse 欠阻尼首次过零即止，无多余振荡）
    LaunchedEffect(phase, isMeasured, settings.reduceMotion) {
        if (!isMeasured) return@LaunchedEffect
        when (phase) {
            MenuPhase.Open -> {
                if (settings.reduceMotion) {
                    morphAnim.snapTo(1f)
                    latestOnMorphProgress?.invoke(1f)
                } else {
                    morphAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = tuning.openDampingRatio,
                            stiffness = tuning.openStiffness,
                            visibilityThreshold = 0.001f,
                        ),
                    ) {
                        latestOnMorphProgress?.invoke(value.coerceIn(0f, 1f))
                    }
                    latestOnMorphProgress?.invoke(1f)
                }
            }

            MenuPhase.Leaving -> {
                if (settings.reduceMotion) {
                    morphAnim.snapTo(0f)
                    latestOnMorphProgress?.invoke(0f)
                    phase = MenuPhase.Closed
                } else {
                    val closeSpec = spring<Float>(
                        dampingRatio = tuning.closeDampingRatio,
                        stiffness = tuning.closeStiffness,
                        visibilityThreshold = 0.001f,
                    )
                    // 欠阻尼收起时朝略负目标趋近并在首次过零（<= 0.004）即刻干净收尾，复刻 Glisse `w && a <= 0`
                    val closeTarget = if (tuning.closeDampingRatio < 0.98f) -0.02f else 0f
                    try {
                        coroutineScope {
                            var closeJob: Job? = null
                            closeJob = launch {
                                morphAnim.animateTo(targetValue = closeTarget, animationSpec = closeSpec) {
                                    latestOnMorphProgress?.invoke(value.coerceIn(0f, 1f))
                                    if (value <= 0.004f) {
                                        closeJob?.cancel()
                                    }
                                }
                            }
                            closeJob.join()
                        }
                    } finally {
                        if (phase == MenuPhase.Leaving) {
                            morphAnim.snapTo(0f)
                            latestOnMorphProgress?.invoke(0f)
                            phase = MenuPhase.Closed
                        }
                    }
                }
            }

            MenuPhase.Closed -> Unit
        }
    }

    // ── 按压抬升、橡胶漂移与滑选高亮底板（Glisse Ai + ji） ──
    var isCardPressed by remember { mutableStateOf(false) }
    var hoveredIndex by remember { mutableStateOf<Int?>(null) }
    val itemRects = remember { mutableStateMapOf<Int, Rect>() }
    val contentPaddingPx = with(density) { 6.dp.toPx() }

    LaunchedEffect(renderedItems.size) {
        itemRects.keys.filter { it >= renderedItems.size }.forEach { itemRects.remove(it) }
    }

    val pressScaleAnim = remember { Animatable(1f) }
    val pullXAnim = remember { Animatable(0f) }
    val pullYAnim = remember { Animatable(0f) }
    var useLivePull by remember { mutableStateOf(false) }
    var livePullX by remember { mutableFloatStateOf(0f) }
    var livePullY by remember { mutableFloatStateOf(0f) }

    val plateTopAnim = remember { Animatable(0f) }
    val plateHeightAnim = remember { Animatable(0f) }
    var plateInitialized by remember { mutableStateOf(false) }
    val plateAlphaState = animateFloatAsState(
        targetValue = if (hoveredIndex != null && phase == MenuPhase.Open) 1f else 0f,
        animationSpec = tween(durationMillis = 80),
        label = "menuPlateAlpha",
    )
    val pressSheenAlphaState = animateFloatAsState(
        targetValue = if (isCardPressed && phase == MenuPhase.Open) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "menuPressSheen",
    )

    LaunchedEffect(hoveredIndex) {
        val idx = hoveredIndex
        if (idx == null) {
            plateInitialized = false
            return@LaunchedEffect
        }
        val rect = itemRects[idx] ?: return@LaunchedEffect
        if (!plateInitialized || settings.reduceMotion) {
            plateTopAnim.snapTo(rect.top)
            plateHeightAnim.snapTo(rect.height)
            plateInitialized = true
        } else {
            launch {
                plateTopAnim.animateTo(
                    rect.top,
                    spring(dampingRatio = 0.82f, stiffness = 900f),
                )
            }
            launch {
                plateHeightAnim.animateTo(
                    rect.height,
                    spring(dampingRatio = 0.82f, stiffness = 900f),
                )
            }
        }
    }

    val marginPx = with(density) { 12.dp.toPx() }
    val cornerRadiusPx = with(density) { 20.dp.toPx() }
    val contentBlurMaxPx = with(density) { tuning.contentBlurDp.dp.toPx() }
    val glyphBlurMaxPx = with(density) { 5.dp.toPx() }
    val pressLiftPx = with(density) { tuning.pressLiftDp.dp.toPx() }
    val maxRubberPullPx = with(density) { tuning.rubberPullDp.dp.toPx() }
    val minPressBasePx = with(density) { 200.dp.toPx() }
    val allowInteractivePhysics = !settings.reduceMotion && !settings.simplified

    val isBlurAvailable = LocalHazeState.current != null &&
        settings.renderTier != GlassRenderTier.HighContrastFallback

    GlassOverlayPortal(
        dismissible = true,
        scrimAlpha = 0f, // 遮罩下沉至内部 drawBehind，避免每帧触发宿主重组
        interceptPointer = (phase == MenuPhase.Open),
        onDismiss = {
            if (phase == MenuPhase.Open) {
                phase = MenuPhase.Leaving
                latestOnDismiss()
            }
        },
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val a = (0.04f * morphAnim.value.coerceIn(0f, 1f)).coerceIn(0f, 0.04f)
                    if (a > 0.001f) {
                        drawRect(Color.Black.copy(alpha = a))
                    }
                },
        ) {
            val rootW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val menuW = menuSize.width.toFloat()
            val menuH = menuSize.height.toFloat()

            val anchor = capturedAnchor
            val anchorW = (anchor?.width ?: with(density) { 40.dp.toPx() }).coerceAtLeast(24f)
            val anchorH = (anchor?.height ?: with(density) { 40.dp.toPx() }).coerceAtLeast(24f)

            // 自动判定向下或向上展开（贴合原按钮角部，与 Glisse 一致）
            val alignEnd = anchor == null || anchor.center.x >= rootW * 0.35f
            val openUp = if (anchor != null && menuH > 0f) {
                val spaceBelow = rootH - anchor.top - marginPx
                val spaceAbove = anchor.bottom - marginPx
                spaceBelow < menuH && spaceAbove > spaceBelow
            } else {
                false
            }

            val menuPos = if (anchor != null && isMeasured) {
                val rawX = if (alignEnd) anchor.right - menuW else anchor.left
                val x = rawX.coerceIn(marginPx, (rootW - menuW - marginPx).coerceAtLeast(marginPx))
                val rawY = if (openUp) anchor.bottom - menuH else anchor.top
                val y = rawY.coerceIn(marginPx, (rootH - menuH - marginPx).coerceAtLeast(marginPx))
                IntOffset(x.roundToInt(), y.roundToInt())
            } else {
                IntOffset(marginPx.roundToInt(), marginPx.roundToInt())
            }

            val geomCache = remember {
                object {
                    var valid = false
                    var lastProgress = Float.NaN
                    var lastLeaving = false
                    var lastAnchorW = Float.NaN
                    var lastAnchorH = Float.NaN
                    var lastMenuW = Float.NaN
                    var lastMenuH = Float.NaN
                    var lastAlignEnd = false
                    var lastOpenUp = false
                    var cached: MenuMorphGeometry? = null
                }
            }

            val evalGeom: () -> MenuMorphGeometry? = {
                if (!isMeasured) {
                    null
                } else {
                    val p = morphAnim.value
                    val leaving = phase == MenuPhase.Leaving
                    if (
                        geomCache.valid &&
                        geomCache.lastProgress == p &&
                        geomCache.lastLeaving == leaving &&
                        geomCache.lastAnchorW == anchorW &&
                        geomCache.lastAnchorH == anchorH &&
                        geomCache.lastMenuW == menuW &&
                        geomCache.lastMenuH == menuH &&
                        geomCache.lastAlignEnd == alignEnd &&
                        geomCache.lastOpenUp == openUp
                    ) {
                        geomCache.cached
                    } else {
                        val g = evaluateMenuMorphGeometry(
                            progress = p,
                            isLeaving = leaving,
                            anchorW = anchorW,
                            anchorH = anchorH,
                            menuW = menuW,
                            menuH = menuH,
                            cornerRadiusPx = cornerRadiusPx,
                            alignEnd = alignEnd,
                            openUp = openUp,
                            squeezeStrength = tuning.squeezeStrength,
                            dropletDropFactor = tuning.dropletDropFactor,
                            dropletSwingDeg = tuning.dropletSwingDeg,
                            horizontalThrow = tuning.horizontalThrow,
                            contentBlurMaxPx = if (settings.reduceMotion || settings.simplified) 0f else contentBlurMaxPx,
                            glyphBlurMaxPx = if (settings.reduceMotion || settings.simplified) 0f else glyphBlurMaxPx,
                        )
                        geomCache.valid = true
                        geomCache.lastProgress = p
                        geomCache.lastLeaving = leaving
                        geomCache.lastAnchorW = anchorW
                        geomCache.lastAnchorH = anchorH
                        geomCache.lastMenuW = menuW
                        geomCache.lastMenuH = menuH
                        geomCache.lastAlignEnd = alignEnd
                        geomCache.lastOpenUp = openUp
                        geomCache.cached = g
                        g
                    }
                }
            }

            val glyphBlurHolder = remember { DecalBlurEffectHolder() }
            val contentBlurHolder = remember { DecalBlurEffectHolder() }
            val shadowTint = glacier.shadow.copy(alpha = if (glacier.isDark) 0.50f else 0.18f)
            val dropPath = remember { Path() }
            val bgBrush = remember(glacier.isDark, isBlurAvailable, tuning.menuTintAlpha) {
                val baseTint = if (isBlurAvailable) {
                    tuning.menuTintAlpha.coerceIn(0.10f, 0.90f)
                } else {
                    if (glacier.isDark) 0.90f else 0.95f
                }
                val topC = if (glacier.isDark) Color(0xFF132034) else Color(0xFFFCFEFF)
                val botC = if (glacier.isDark) Color(0xFF0C1524) else Color(0xFFEAF4FF)
                Brush.verticalGradient(
                    colors = listOf(
                        topC.copy(alpha = (baseTint + 0.08f).coerceAtMost(0.96f)),
                        botC.copy(alpha = (baseTint - 0.04f).coerceAtLeast(0.08f)),
                    ),
                )
            }

            // 整张菜单卡（外层承担按压微放大 + 指数橡胶漂移，内部承担水滴硬件裁剪与旋转）
            Box(
                modifier = Modifier
                    .offset { menuPos }
                    .widthIn(min = 128.dp, max = 220.dp)
                    .onSizeChanged { menuSize = it }
                    .graphicsLayer {
                        val geom = evalGeom()
                        if (!isMeasured || geom == null) {
                            alpha = 0f
                            return@graphicsLayer
                        }
                        clip = false
                        val pressScale = pressScaleAnim.value
                        scaleX = pressScale
                        scaleY = pressScale
                        translationX = if (useLivePull) livePullX else pullXAnim.value
                        translationY = if (useLivePull) livePullY else pullYAnim.value
                    }
                    .graphicsLayer {
                        val geom = evalGeom()
                        if (!isMeasured || geom == null) {
                            alpha = 0f
                            return@graphicsLayer
                        }
                        val pivotX = (geom.centerX / menuW.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val pivotY = (geom.centerY / menuH.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(pivotX, pivotY)
                        rotationZ = geom.rotationDeg
                        alpha = geom.surfaceAlpha
                        shadowElevation = with(density) { 18.dp.toPx() } * geom.surfaceAlpha
                        ambientShadowColor = shadowTint
                        spotShadowColor = shadowTint
                        shape = DropletOutlineShape(
                            left = geom.dropLeft,
                            top = geom.dropTop,
                            width = geom.dropWidth,
                            height = geom.dropHeight,
                            radiusX = geom.radiusX,
                            radiusTopY = geom.radiusTopY,
                            radiusBottomY = geom.radiusBottomY,
                        )
                        clip = true
                    }
                    .then(
                        if (phase == MenuPhase.Open) {
                            Modifier.pointerInput(renderedItems, allowInteractivePhysics, pressLiftPx, maxRubberPullPx, contentPaddingPx) {
                                fun hitTest(pos: Offset): Int? {
                                    val local = Offset(pos.x - contentPaddingPx, pos.y - contentPaddingPx)
                                    for ((idx, rect) in itemRects) {
                                        if (rect.contains(local)) return idx
                                    }
                                    return null
                                }

                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    down.consume()
                                    val startPos = down.position
                                    isCardPressed = true

                                    val initialHit = hitTest(startPos)
                                    hoveredIndex = initialHit
                                    livePullX = 0f
                                    livePullY = 0f
                                    useLivePull = allowInteractivePhysics && maxRubberPullPx > 0.5f

                                    if (allowInteractivePhysics) {
                                        val denom = max(max(size.width.toFloat(), size.height.toFloat()), minPressBasePx)
                                        val targetScale = 1f + pressLiftPx / denom
                                        scope.launch {
                                            pressScaleAnim.animateTo(
                                                targetScale,
                                                spring(dampingRatio = 0.706f, stiffness = 650f),
                                            )
                                        }
                                    }

                                    var lastHit = initialHit
                                    var releasedInside: Int? = null
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                                ?: event.changes.firstOrNull()
                                            if (change == null) break
                                            change.consume()
                                            val currentPos = change.position
                                            val hit = hitTest(currentPos)
                                            if (!change.pressed) {
                                                releasedInside = hit
                                                break
                                            }
                                            if (hit != lastHit) {
                                                lastHit = hit
                                                hoveredIndex = hit
                                                if (hit != null) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                            if (allowInteractivePhysics && maxRubberPullPx > 0.5f) {
                                                livePullX = evaluateMenuRubberPull(currentPos.x - startPos.x, maxRubberPullPx)
                                                livePullY = evaluateMenuRubberPull(currentPos.y - startPos.y, maxRubberPullPx)
                                            }
                                        }
                                    } finally {
                                        isCardPressed = false
                                        hoveredIndex = null
                                        val endPullX = livePullX
                                        val endPullY = livePullY
                                        scope.launch {
                                            launch {
                                                pressScaleAnim.animateTo(
                                                    1f,
                                                    spring(dampingRatio = 0.706f, stiffness = 650f),
                                                )
                                            }
                                            launch {
                                                if (useLivePull) {
                                                    pullXAnim.snapTo(endPullX)
                                                }
                                                pullXAnim.animateTo(
                                                    0f,
                                                    spring(dampingRatio = 0.612f, stiffness = 600f),
                                                )
                                            }
                                            launch {
                                                if (useLivePull) {
                                                    pullYAnim.snapTo(endPullY)
                                                }
                                                useLivePull = false
                                                pullYAnim.animateTo(
                                                    0f,
                                                    spring(dampingRatio = 0.612f, stiffness = 600f),
                                                )
                                            }
                                        }
                                        val selectedIdx = releasedInside
                                        if (selectedIdx != null && selectedIdx in renderedItems.indices && phase == MenuPhase.Open) {
                                            val chosen = renderedItems[selectedIdx]
                                            phase = MenuPhase.Leaving
                                            latestOnDismiss()
                                            chosen.onClick()
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                // ── 层 1：背景模糊采样 + 冰川液态玻璃着色 + 水滴动态高光边缘 ──
                Spacer(
                    modifier = Modifier
                        .matchParentSize()
                        .glassBackdropBlur(blurRadius = tuning.menuBlurDp.dp, inputScale = 0.35f)
                        .drawBehind {
                            val g = evalGeom() ?: return@drawBehind
                            drawRect(brush = bgBrush)

                            // 按压柔亮覆层（复刻 Glisse `lg-menu-card[data-pressed]:after`）
                            val sheenAlpha = pressSheenAlphaState.value
                            if (sheenAlpha > 0.01f) {
                                drawRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.14f * sheenAlpha),
                                            Color.White.copy(alpha = 0.03f * sheenAlpha),
                                        ),
                                        start = Offset.Zero,
                                        end = Offset(size.width, size.height),
                                    ),
                                )
                            }

                            // 构造当前水滴轮廓 Path（复用零分配）
                            dropPath.rewind()
                            val topCorner = CornerRadius(g.radiusX, g.radiusTopY)
                            val botCorner = CornerRadius(g.radiusX, g.radiusBottomY)
                            dropPath.addRoundRect(
                                RoundRect(
                                    left = g.dropLeft,
                                    top = g.dropTop,
                                    right = g.dropLeft + g.dropWidth,
                                    bottom = g.dropTop + g.dropHeight,
                                    topLeftCornerRadius = topCorner,
                                    topRightCornerRadius = topCorner,
                                    bottomRightCornerRadius = botCorner,
                                    bottomLeftCornerRadius = botCorner,
                                ),
                            )

                            // 变形期水滴内壁柔光 + 稳态 1dp 方向性 Rim Shine 描边
                            val dropEdge = 1f - g.landed
                            if (dropEdge > 0.01f) {
                                drawPath(
                                    path = dropPath,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = (if (glacier.isDark) 0.28f else 0.48f) * dropEdge),
                                            Color.White.copy(alpha = 0.08f * dropEdge),
                                        ),
                                        startY = g.dropTop,
                                        endY = g.dropTop + g.dropHeight,
                                    ),
                                    style = Stroke(width = 2.2.dp.toPx()),
                                )
                            }
                            val rimTopAlpha = if (glacier.isDark) 0.34f else 0.92f
                            val rimBotAlpha = if (glacier.isDark) 0.12f else 0.32f
                            drawPath(
                                path = dropPath,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = rimTopAlpha * (0.45f + 0.55f * g.landed)),
                                        glacier.secondary.copy(alpha = rimBotAlpha * (0.45f + 0.55f * g.landed)),
                                    ),
                                    start = Offset(g.dropLeft, g.dropTop),
                                    end = Offset(g.dropLeft + g.dropWidth, g.dropTop + g.dropHeight),
                                ),
                                style = Stroke(width = 1.dp.toPx()),
                            )
                        },
                )

                // ── 层 2：按钮替身图标（水滴变形初段 0..22% 随水滴缩放并模糊融散） ──
                if (triggerIcon != null) {
                    val anchorWDp = with(density) { anchorW.toDp() }
                    val anchorHDp = with(density) { anchorH.toDp() }
                    Box(
                        modifier = Modifier
                            .size(width = anchorWDp, height = anchorHDp)
                            .graphicsLayer {
                                val g = evalGeom()
                                if (g == null || g.glyphAlpha <= 0.01f) {
                                    alpha = 0f
                                    renderEffect = null
                                    return@graphicsLayer
                                }
                                translationX = g.centerX - anchorW * 0.5f
                                translationY = g.centerY - anchorH * 0.5f
                                scaleX = g.glyphScale
                                scaleY = g.glyphScale
                                alpha = g.glyphAlpha
                                renderEffect = glyphBlurHolder.getOrNull(g.glyphBlurPx)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = triggerIcon,
                            contentDescription = null,
                            tint = glacier.textSecondary.copy(alpha = 0.82f),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                // ── 层 3：菜单内容与滑选高亮底板（随水滴居中缩放与焦散清晰浮现） ──
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val g = evalGeom() ?: return@graphicsLayer
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = g.contentLeft
                            translationY = g.contentTop
                            scaleX = g.contentScale
                            scaleY = g.contentScale
                            alpha = g.contentAlpha
                            renderEffect = contentBlurHolder.getOrNull(g.contentBlurPx)
                        }
                        .padding(6.dp),
                ) {
                    // 滑选跟随高亮底板（Glisse `lg-menu-plate`）
                    val activeItem = hoveredIndex?.let { renderedItems.getOrNull(it) }
                    val plateTint = when {
                        activeItem?.isDestructive == true ->
                            glacier.destructive.copy(alpha = if (glacier.isDark) 0.22f else 0.12f)
                        activeItem?.tintColor != null ->
                            activeItem.tintColor.copy(alpha = if (glacier.isDark) 0.20f else 0.12f)
                        glacier.isDark -> Color.White.copy(alpha = 0.12f)
                        else -> glacier.primary.copy(alpha = 0.11f)
                    }
                    Spacer(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                val pa = plateAlphaState.value
                                val ph = plateHeightAnim.value
                                if (pa > 0.005f && ph > 1f) {
                                    val r = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                                    drawRoundRect(
                                        color = plateTint.copy(alpha = plateTint.alpha * pa),
                                        topLeft = Offset(0f, plateTopAnim.value),
                                        size = Size(size.width, ph),
                                        cornerRadius = r,
                                    )
                                }
                            },
                    )

                    Column(modifier = Modifier.fillMaxWidth()) {
                        renderedItems.forEachIndexed { index, item ->
                            if (item.dividerBefore && index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    thickness = 0.5.dp,
                                    color = if (glacier.isDark) {
                                        Color.White.copy(alpha = 0.12f)
                                    } else {
                                        glacier.textSecondary.copy(alpha = 0.16f)
                                    },
                                )
                            }
                            val itemColor = when {
                                item.isDestructive -> glacier.destructive
                                item.tintColor != null -> item.tintColor
                                else -> glacier.textPrimary
                            }
                            val iconTint = when {
                                item.isDestructive -> glacier.destructive
                                item.tintColor != null -> item.tintColor
                                else -> glacier.textPrimary.copy(alpha = 0.85f)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onGloballyPositioned { coords ->
                                        val pos = coords.positionInParent()
                                        val sz = coords.size
                                        val nextRect = Rect(
                                            offset = Offset(pos.x, pos.y),
                                            size = Size(sz.width.toFloat(), sz.height.toFloat()),
                                        )
                                        if (itemRects[index] != nextRect) {
                                            itemRects[index] = nextRect
                                        }
                                    }
                                    .semantics(mergeDescendants = true) {
                                        role = Role.Button
                                        onClick {
                                            if (phase == MenuPhase.Open) {
                                                phase = MenuPhase.Leaving
                                                latestOnDismiss()
                                                item.onClick()
                                            }
                                            true
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = item.label,
                                    color = itemColor,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
