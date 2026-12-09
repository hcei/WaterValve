package com.hgu.watervalve.ui.glass

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** 容器转场模式：App 图标整体缩放展开 vs 列表卡片双面融变展开。 */
enum class ContainerMorphMode {
    /** 类 ColorOS / iOS 启动相机 App：整屏画面随圆角窗口等比缩放并居中飞出/飞回图标。 */
    AppLaunch,

    /** Material / App Store 容器变形：列表卡片与目标详情页在共享裁剪窗内像素级 1:1 双面融变。 */
    CardTransform,
}

/**
 * 容器变形在单帧内的确定性几何与双面融变透明度快照（纯 JVM 可测）。
 *
 * 全程驱动 draw-phase `graphicsLayer` 裁剪与矩阵变换，零布局重测、零重组。
 */
@Immutable
data class ContainerMorphGeometry(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val cornerRadiusPx: Float,
    val effectiveProgress: Float,
    val dragShiftX: Float,
    val dragShiftY: Float,
    /** 目标全屏页整体可见度（含页面背景），用于与源卡片/源按钮双面交叉融变。 */
    val pageAlpha: Float,
    /** 目标全屏页等比缩放倍率（AppLaunch 严格跟宽等比；CardTransform 柔和微缩）。 */
    val pageScale: Float,
    /** 目标全屏页相对屏幕中心的水平偏移（px），使整页画布始终锁定在运动窗口中心。 */
    val pageTranslationX: Float,
    /** 目标全屏页相对屏幕中心的垂直偏移（px）。 */
    val pageTranslationY: Float,
    /** 目标页内部次级元素渐显透明度（晚于背景，增强层次）。 */
    val contentAlpha: Float,
    /** 源卡片 / 源按钮 1:1 复刻层透明度（收束末段达到 1.0，实现零切换感归位）。 */
    val sourceGhostAlpha: Float,
    val backdropScale: Float,
    val backdropDimAlpha: Float,
    val shellChromeAlpha: Float,
    val settledExpanded: Boolean,
)

/**
 * 计算容器变形在进度 [progress]（`0f` = 源锚点矩形，`1f` = 全屏铺满）下的精确几何与双面透明度。
 */
fun evaluateContainerMorphGeometry(
    progress: Float,
    isClosing: Boolean,
    sourceRect: Rect?,
    containerWidth: Float,
    containerHeight: Float,
    sourceCornerRadiusPx: Float,
    mode: ContainerMorphMode = ContainerMorphMode.CardTransform,
    midScreenCornerRadiusPx: Float = 0f,
    targetCornerRadiusPx: Float = 0f,
    contentFadeStart: Float = TransitionGlassTuning.DEFAULT_CONTENT_FADE_START,
    backdropScaleMin: Float = TransitionGlassTuning.DEFAULT_BACKDROP_SCALE,
    backdropDimMax: Float = TransitionGlassTuning.DEFAULT_BACKDROP_DIM_ALPHA,
    dragOffsetX: Float = 0f,
    dragOffsetY: Float = 0f,
    dragProgress: Float = 0f,
): ContainerMorphGeometry {
    val safeW = containerWidth.coerceAtLeast(1f)
    val safeH = containerHeight.coerceAtLeast(1f)
    val clampedP = progress.coerceIn(0f, 1f)
    val clampedDrag = dragProgress.coerceIn(0f, 1f)

    // 有效形态进度：跟手下拉时平滑降低有效展开度，呈现悬浮卡片脱离屏幕边缘的立体感
    val effectiveP = (clampedP * (1f - clampedDrag * 0.24f)).coerceIn(0f, 1f)

    // 无锚点时（如临时扫码进入开阀页或卡片已滚出视口）退化为屏幕中央轻盈缩放框
    val resolvedSource = sourceRect?.takeIf { it.width > 1f && it.height > 1f }
        ?: Rect(
            left = safeW * 0.14f,
            top = safeH * 0.28f,
            right = safeW * 0.86f,
            bottom = safeH * 0.56f,
        )

    val srcCx = resolvedSource.center.x
    val srcCy = resolvedSource.center.y
    val dstCx = safeW * 0.5f
    val dstCy = safeH * 0.5f

    val curW = lerp(resolvedSource.width, safeW, effectiveP).coerceAtLeast(1f)
    val curH = lerp(resolvedSource.height, safeH, effectiveP).coerceAtLeast(1f)
    val baseCx = lerp(srcCx, dstCx, effectiveP)
    val baseCy = lerp(srcCy, dstCy, effectiveP)

    // 下拉跟手时叠加指尖微位移（水平阻尼 0.38x，垂直阻尼 0.52x）
    val dragShiftX = dragOffsetX * 0.38f * clampedP
    val dragShiftY = dragOffsetY * 0.52f * clampedP

    val curCx = baseCx + dragShiftX
    val curCy = baseCy + dragShiftY
    val curLeft = curCx - curW * 0.5f
    val curTop = curCy - curH * 0.5f

    // 饱满屏幕大圆角曲线（对标 ColorOS / iOS 相机 App 启动/关闭：中段圆润饱满，末 15% 顺滑贴边）
    val resolvedMidCorner = if (midScreenCornerRadiusPx > 0f) {
        max(sourceCornerRadiusPx, midScreenCornerRadiusPx)
    } else {
        max(sourceCornerRadiusPx, minOf(safeW, safeH) * 0.088f)
    }
    val baseCorner = when {
        effectiveP <= 0.18f -> lerp(sourceCornerRadiusPx, resolvedMidCorner, effectiveP / 0.18f)
        effectiveP <= 0.85f -> resolvedMidCorner
        else -> lerp(resolvedMidCorner, targetCornerRadiusPx, (effectiveP - 0.85f) / 0.15f)
    }
    val dragCorner = max(sourceCornerRadiusPx, minOf(safeW, safeH) * 0.088f)
    val corner = lerp(baseCorner, dragCorner, clampedDrag).coerceAtLeast(0f)

    // 前景整页画布的缩放与中心对齐平移
    val pageScale: Float
    val pageTranslationX: Float
    val pageTranslationY: Float
    val pageAlpha: Float
    val sourceGhostAlpha: Float

    when (mode) {
        ContainerMorphMode.AppLaunch -> {
            // 严格按宽度等比缩放整屏相机/扫码画布，中心始终对齐运动窗口中心（彻底告别钥匙孔裁剪右下角）
            pageScale = (curW / safeW).coerceIn(0.10f, 1f)
            pageTranslationX = curCx - dstCx
            pageTranslationY = curCy - dstCy
            if (isClosing) {
                pageAlpha = ((effectiveP - 0.10f) / 0.28f).coerceIn(0f, 1f)
                sourceGhostAlpha = (1f - ((effectiveP - 0.08f) / 0.34f)).coerceIn(0f, 1f)
            } else {
                pageAlpha = ((effectiveP - 0.05f) / 0.24f).coerceIn(0f, 1f)
                sourceGhostAlpha = (1f - ((effectiveP - 0.02f) / 0.24f)).coerceIn(0f, 1f)
            }
        }

        ContainerMorphMode.CardTransform -> {
            // 卡片变形：全屏开阀页随窗口温和缩放并追踪窗口中心，同时与 1:1 复刻列表卡片严格双面交叉融变
            pageScale = lerp(0.84f, 1f, effectiveP)
            pageTranslationX = (curCx - dstCx) * (1f - effectiveP) + dragShiftX * 0.18f
            pageTranslationY = (curCy - dstCy) * (1f - effectiveP) + dragShiftY * 0.18f
            if (isClosing) {
                // 收束：开阀页在 0.72 -> 0.24 退场；1:1 列表卡片在窗口临近原卡尺寸的 0.38 -> 0.08 显形，避免中段露出多余白框
                pageAlpha = ((effectiveP - 0.24f) / 0.48f).coerceIn(0f, 1f)
                sourceGhostAlpha = (1f - ((effectiveP - 0.08f) / 0.30f)).coerceIn(0f, 1f)
            } else {
                // 展开：1:1 列表卡片前 22% 柔和融出，开阀页 0.06 -> 0.40 顺滑接棒
                pageAlpha = ((effectiveP - 0.06f) / 0.34f).coerceIn(0f, 1f)
                sourceGhostAlpha = (1f - ((effectiveP - 0.02f) / 0.20f)).coerceIn(0f, 1f)
            }
        }
    }

    val fadeStart = contentFadeStart.coerceIn(0f, 0.65f)
    val contentAlpha = if (isClosing) {
        // 收束初期优先淡出顶栏与底部状态胶囊，避免窗口收窄时将其拦腰裁切
        ((effectiveP - 0.54f) / 0.38f).coerceIn(0f, 1f)
    } else {
        ((effectiveP - fadeStart) / 0.42f).coerceIn(0f, 1f)
    }

    val backdropScale = lerp(1f, backdropScaleMin.coerceIn(0.85f, 1f), effectiveP)
    val backdropDimAlpha = effectiveP * backdropDimMax.coerceIn(0f, 0.65f)
    val shellChromeAlpha = (1f - (effectiveP / 0.38f)).coerceIn(0f, 1f)

    return ContainerMorphGeometry(
        left = curLeft,
        top = curTop,
        width = curW,
        height = curH,
        cornerRadiusPx = corner,
        effectiveProgress = effectiveP,
        dragShiftX = dragShiftX,
        dragShiftY = dragShiftY,
        pageAlpha = pageAlpha,
        pageScale = pageScale,
        pageTranslationX = pageTranslationX,
        pageTranslationY = pageTranslationY,
        contentAlpha = contentAlpha,
        sourceGhostAlpha = sourceGhostAlpha,
        backdropScale = backdropScale,
        backdropDimAlpha = backdropDimAlpha,
        shellChromeAlpha = shellChromeAlpha,
        settledExpanded = !isClosing && clampedP >= 0.996f && clampedDrag <= 0.001f,
    )
}

/**
 * 评估跟手下拉进度与是否触发收束退出（纯函数，便于单测）。
 */
fun evaluateDragDismissProgress(
    dragOffsetY: Float,
    thresholdPx: Float,
): Float {
    if (dragOffsetY <= 0f || thresholdPx <= 1f) return 0f
    return (dragOffsetY / (thresholdPx * 1.9f)).coerceIn(0f, 1f)
}

fun shouldDismissOnDragRelease(
    dragOffsetY: Float,
    velocityYPxPerSec: Float,
    thresholdPx: Float,
): Boolean = dragOffsetY >= thresholdPx || (dragOffsetY > thresholdPx * 0.25f && velocityYPxPerSec >= 1150f)

/**
 * 构建 API 31+ 动态高斯景深模糊 [androidx.compose.ui.graphics.RenderEffect]；
 * 静止态（`radiusPx <= 0.5f`）返回 `null` 保证 Zero Idle Cost。
 */
fun createBackdropBlurEffectOrNull(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || radiusPx <= 0.5f) return null
    val r = radiusPx.coerceIn(0.5f, 64f)
    return RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP).asComposeRenderEffect()
}

/**
 * 量化步进缓存持有者：按 `0.5px` 步进复用 `RenderEffect`，避免 120Hz 转场/Modal 动画期逐帧分配 JNI 模糊管线。
 */
@Stable
class BackdropBlurEffectHolder {
    private var cachedBucket: Int = -1
    private var cachedEffect: androidx.compose.ui.graphics.RenderEffect? = null

    fun getOrNull(radiusPx: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || radiusPx <= 0.5f) {
            return null
        }
        val r = radiusPx.coerceIn(0.5f, 64f)
        val bucket = (r * 2f).roundToInt()
        if (bucket == cachedBucket) {
            return cachedEffect
        }
        val quantized = bucket * 0.5f
        val effect = RenderEffect.createBlurEffect(quantized, quantized, Shader.TileMode.CLAMP)
            .asComposeRenderEffect()
        cachedBucket = bucket
        cachedEffect = effect
        return effect
    }
}

/**
 * 矩形偏移裁剪形状：在 RenderNode 层直接按动态 [RoundRect] 裁剪，全程零 re-layout。
 */
@Immutable
private data class MorphClipRectShape(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadiusPx: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val clampedL = left.coerceIn(0f, size.width)
        val clampedT = top.coerceIn(0f, size.height)
        val clampedR = right.coerceIn(clampedL + 1f, max(clampedL + 1f, size.width))
        val clampedB = bottom.coerceIn(clampedT + 1f, max(clampedT + 1f, size.height))
        val r = cornerRadiusPx.coerceIn(0f, minOf(clampedR - clampedL, clampedB - clampedT) * 0.5f)
        return Outline.Rounded(
            RoundRect(
                left = clampedL,
                top = clampedT,
                right = clampedR,
                bottom = clampedB,
                cornerRadius = CornerRadius(r, r),
            ),
        )
    }
}

/**
 * 容器变形控制器：封装可打断临界阻尼弹簧动画与跟手下拉收束状态。
 */
@Stable
class GlassContainerTransitionState {
    internal val progressAnim = Animatable(0f)
    internal val dragXAnim = Animatable(0f)
    internal val dragYAnim = Animatable(0f)

    var isVisible: Boolean by mutableStateOf(false)
        internal set
    var isTargetExpanded: Boolean by mutableStateOf(false)
        internal set
    var isClosing: Boolean by mutableStateOf(false)
        internal set
    var isDragging: Boolean by mutableStateOf(false)
        internal set
    internal var needsResetOnNextExpand: Boolean = false

    val progress: Float get() = progressAnim.value
    val dragOffsetX: Float get() = dragXAnim.value
    val dragOffsetY: Float get() = dragYAnim.value

    /**
     * 综合跟手下拉后的底层退后进度（`0f` = 主页原位，`1f` = 主页最大退后）。
     * 在 `graphicsLayer {}` 内读取以实现零重组 120Hz 联动。
     */
    fun effectiveBackdropProgress(thresholdPx: Float): Float {
        if (!isVisible) return 0f
        val dragProg = evaluateDragDismissProgress(dragOffsetY, thresholdPx)
        return (progress.coerceIn(0f, 1f) * (1f - dragProg * 0.24f)).coerceIn(0f, 1f)
    }

    fun expand() {
        isVisible = true
        isTargetExpanded = true
        isClosing = false
    }

    fun collapse() {
        if (!isVisible) return
        isTargetExpanded = false
        isClosing = true
    }

    fun resetImmediate() {
        isVisible = false
        isTargetExpanded = false
        isClosing = false
        isDragging = false
        needsResetOnNextExpand = true
    }
}

@Composable
fun rememberGlassContainerTransitionState(): GlassContainerTransitionState =
    remember { GlassContainerTransitionState() }

/**
 * 通用容器变形全屏覆盖层（支持 [ContainerMorphMode.AppLaunch] 扫码整体缩放展开
 * 与 [ContainerMorphMode.CardTransform] 列表卡片像素级双面融变）。
 *
 * @param state 转场控制器（可随时打断逆转）
 * @param mode 转场模式（App 启动缩放 vs 列表卡片双面融变）
 * @param sourceRect 源锚点在 1.0x 原位根坐标系下的坐标
 * @param sourceCornerRadiusPx 源锚点初始圆角（px）
 * @param containerBaseColor 裁剪窗口底层实底色（防止双面交叉融变中段透出底层杂色）
 * @param enableDragToDismiss 是否开启下滑跟手缩回
 * @param onCollapsed 完全收束到锚点后回调
 * @param sourceMirrorContent 1:1 像素级源元素复刻层（置于裁剪窗内最顶层，由 `sourceGhostAlpha` 零重组驱动）
 * @param content 目标全屏页内容（由转场引擎自动施以整体缩放、中心对齐位移与 `pageAlpha` 融变）
 */
@Composable
fun GlassContainerMorphOverlay(
    state: GlassContainerTransitionState,
    mode: ContainerMorphMode,
    sourceRect: Rect?,
    sourceCornerRadiusPx: Float,
    containerBaseColor: Color,
    enableDragToDismiss: Boolean = false,
    onCollapsed: () -> Unit,
    modifier: Modifier = Modifier,
    sourceMirrorContent: (@Composable BoxScope.(geometryProvider: () -> ContainerMorphGeometry) -> Unit)? = null,
    content: @Composable BoxScope.(
        progressProvider: () -> Float,
        geometryProvider: () -> ContainerMorphGeometry,
    ) -> Unit,
) {
    if (!state.isVisible) return

    // 收束过渡期间吞掉连续返回按键，避免前景 BackHandler 禁用后穿透退出 App
    androidx.activity.compose.BackHandler(enabled = state.isClosing) { }

    val settings = LocalGlassSettings.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val tuning = TransitionGlassTuning

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val thresholdPx = with(density) { tuning.dragDismissThresholdDp.dp.toPx() }
    val midCornerPx = with(density) { 42.dp.toPx() }

    LaunchedEffect(state.isTargetExpanded, state.isVisible) {
        if (!state.isVisible) return@LaunchedEffect
        if (state.isTargetExpanded) {
            if (state.needsResetOnNextExpand) {
                state.needsResetOnNextExpand = false
                state.progressAnim.snapTo(0f)
                state.dragXAnim.snapTo(0f)
                state.dragYAnim.snapTo(0f)
            }
            state.isClosing = false
            if (abs(state.dragOffsetX) > 0.5f || abs(state.dragOffsetY) > 0.5f) {
                launch { state.dragXAnim.animateTo(0f, spring(dampingRatio = 0.96f, stiffness = 460f)) }
                launch { state.dragYAnim.animateTo(0f, spring(dampingRatio = 0.96f, stiffness = 460f)) }
            }
            if (settings.reduceMotion) {
                state.progressAnim.animateTo(1f, tween(160))
            } else {
                val spec: SpringSpec<Float> = spring(
                    dampingRatio = tuning.openDampingRatio,
                    stiffness = tuning.openStiffness,
                    visibilityThreshold = 0.0005f,
                )
                state.progressAnim.animateTo(1f, spec)
            }
        } else {
            state.isClosing = true
            launch { state.dragXAnim.animateTo(0f, spring(dampingRatio = 0.98f, stiffness = tuning.closeStiffness)) }
            launch { state.dragYAnim.animateTo(0f, spring(dampingRatio = 0.98f, stiffness = tuning.closeStiffness)) }
            if (settings.reduceMotion) {
                state.progressAnim.animateTo(0f, tween(140))
            } else {
                val spec: SpringSpec<Float> = spring(
                    dampingRatio = tuning.closeDampingRatio,
                    stiffness = tuning.closeStiffness,
                    visibilityThreshold = 0.0005f,
                )
                state.progressAnim.animateTo(0f, spec)
            }
            if (!state.isTargetExpanded) {
                state.resetImmediate()
                onCollapsed()
            }
        }
    }

    val geomCache = remember {
        object {
            var initialized = false
            var lastProgress = Float.NaN
            var lastDragX = Float.NaN
            var lastDragY = Float.NaN
            var lastClosing = false
            var lastWidth = -1
            var lastHeight = -1
            var lastSourceRect: Rect? = null
            lateinit var geom: ContainerMorphGeometry
        }
    }

    val geometryProvider: () -> ContainerMorphGeometry = {
        val p = state.progress
        val dx = state.dragOffsetX
        val dy = state.dragOffsetY
        val closing = state.isClosing
        val cw = containerSize.width
        val ch = containerSize.height
        if (
            geomCache.initialized &&
            geomCache.lastProgress == p &&
            geomCache.lastDragX == dx &&
            geomCache.lastDragY == dy &&
            geomCache.lastClosing == closing &&
            geomCache.lastWidth == cw &&
            geomCache.lastHeight == ch &&
            geomCache.lastSourceRect == sourceRect
        ) {
            geomCache.geom
        } else {
            val w = cw.toFloat().coerceAtLeast(1f)
            val h = ch.toFloat().coerceAtLeast(1f)
            val dragProg = evaluateDragDismissProgress(dy, thresholdPx)
            val computed = evaluateContainerMorphGeometry(
                progress = p,
                isClosing = closing,
                sourceRect = sourceRect,
                containerWidth = w,
                containerHeight = h,
                sourceCornerRadiusPx = sourceCornerRadiusPx,
                mode = mode,
                midScreenCornerRadiusPx = midCornerPx,
                targetCornerRadiusPx = 0f,
                contentFadeStart = tuning.contentFadeStart,
                backdropScaleMin = tuning.backdropScale,
                backdropDimMax = tuning.backdropDimAlpha,
                dragOffsetX = dx,
                dragOffsetY = dy,
                dragProgress = dragProg,
            )
            geomCache.initialized = true
            geomCache.lastProgress = p
            geomCache.lastDragX = dx
            geomCache.lastDragY = dy
            geomCache.lastClosing = closing
            geomCache.lastWidth = cw
            geomCache.lastHeight = ch
            geomCache.lastSourceRect = sourceRect
            geomCache.geom = computed
            computed
        }
    }

    val dragModifier = if (enableDragToDismiss && !settings.reduceMotion) {
        Modifier.pointerInput(thresholdPx, state) {
            val velocityTracker = VelocityTracker()
            detectVerticalDragGestures(
                onDragStart = {
                    if (state.isTargetExpanded && !state.isClosing) {
                        state.isDragging = true
                        velocityTracker.resetTracking()
                    }
                },
                onVerticalDrag = { change, dragAmount ->
                    if (!state.isDragging) return@detectVerticalDragGestures
                    val nextY = (state.dragOffsetY + dragAmount).coerceAtLeast(0f)
                    val deltaX = change.position.x - change.previousPosition.x
                    if (nextY > 0f || dragAmount > 0f) {
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, Offset(change.position.x, change.position.y))
                        scope.launch {
                            state.dragYAnim.snapTo(nextY)
                            state.dragXAnim.snapTo(state.dragOffsetX + deltaX)
                        }
                    }
                },
                onDragEnd = {
                    if (!state.isDragging) return@detectVerticalDragGestures
                    state.isDragging = false
                    val velocityY = velocityTracker.calculateVelocity().y
                    if (shouldDismissOnDragRelease(state.dragOffsetY, velocityY, thresholdPx)) {
                        val dragProg = evaluateDragDismissProgress(state.dragOffsetY, thresholdPx)
                        val startP = (state.progress * (1f - dragProg * 0.24f)).coerceIn(0.2f, 1f)
                        scope.launch {
                            state.progressAnim.snapTo(startP)
                            state.collapse()
                        }
                    } else {
                        scope.launch {
                            launch {
                                state.dragXAnim.animateTo(
                                    0f,
                                    spring(dampingRatio = 0.92f, stiffness = 460f),
                                )
                            }
                            launch {
                                state.dragYAnim.animateTo(
                                    0f,
                                    spring(dampingRatio = 0.92f, stiffness = 460f),
                                )
                            }
                        }
                    }
                },
                onDragCancel = {
                    if (!state.isDragging) return@detectVerticalDragGestures
                    state.isDragging = false
                    scope.launch {
                        launch { state.dragXAnim.animateTo(0f, spring(dampingRatio = 0.92f, stiffness = 460f)) }
                        launch { state.dragYAnim.animateTo(0f, spring(dampingRatio = 0.92f, stiffness = 460f)) }
                    }
                },
            )
        }
    } else {
        Modifier
    }

    // 仅在存在源复刻层且窗口未彻底稳定铺满时挂载复刻层，稳态 0 额外绘制开销
    val showMirror by remember(state) {
        derivedStateOf { state.progress < 0.62f || state.isClosing }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .then(dragModifier)
            .graphicsLayer {
                if (settings.reduceMotion) {
                    alpha = state.progress.coerceIn(0f, 1f)
                    clip = false
                } else {
                    val g = geometryProvider()
                    if (g.settledExpanded) {
                        clip = false
                    } else {
                        clip = true
                        shape = MorphClipRectShape(
                            left = g.left,
                            top = g.top,
                            right = g.left + g.width,
                            bottom = g.top + g.height,
                            cornerRadiusPx = g.cornerRadiusPx,
                        )
                    }
                }
            }
            .drawBehind {
                // 背板在源 1:1 复刻层完全显形时退至透明（避免半透明 glassListCard 与实底叠加产生明暗跳变），
                // 双面交叉融变中段平滑显形兜底防止透出底层杂色。
                val baseAlpha = if (settings.reduceMotion) {
                    state.progress.coerceIn(0f, 1f)
                } else {
                    val g = geometryProvider()
                    if (mode == ContainerMorphMode.CardTransform) {
                        (1f - g.sourceGhostAlpha * 0.96f).coerceIn(0f, 1f) *
                            (g.effectiveProgress / 0.14f).coerceIn(0f, 1f)
                    } else {
                        g.pageAlpha
                    }
                }
                if (baseAlpha > 0.005f) {
                    drawRect(containerBaseColor.copy(alpha = containerBaseColor.alpha * baseAlpha))
                }
            },
    ) {
        // ── 前景目标全屏页（随窗口整体缩放 + 中心对齐跟随 + 双面融变 pageAlpha） ──
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (!settings.reduceMotion) {
                        val g = geometryProvider()
                        if (!g.settledExpanded) {
                            scaleX = g.pageScale
                            scaleY = g.pageScale
                            translationX = g.pageTranslationX
                            translationY = g.pageTranslationY
                            alpha = g.pageAlpha
                        }
                    }
                },
        ) {
            content(
                { state.progress },
                geometryProvider,
            )
        }

        // ── 源元素 1:1 复刻层（展开初段融出、收束末段融回 100%，归位瞬间零像素跳变） ──
        if (sourceMirrorContent != null && !settings.reduceMotion && showMirror) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = geometryProvider().sourceGhostAlpha
                    },
            ) {
                sourceMirrorContent(geometryProvider)
            }
        }
    }
}
