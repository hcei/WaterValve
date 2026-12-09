package com.hgu.watervalve.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.tanh

/**
 * 独立悬浮玻璃控件按压/微拉伸物理状态，驱动外层形变与内层 Interactive Rim Shine。
 * 全部弹簧与拖拽偏移基于 [Animatable] 仅在 draw/graphicsLayer 阶段读取，实现按压过程零重组。
 */
@Stable
class GlassPressState {
    internal val liftAnim = Animatable(0f)
    internal val dragXAnim = Animatable(0f)
    internal val dragYAnim = Animatable(0f)
    internal var useLiveDrag by mutableStateOf(false)
    internal var liveDragX by mutableFloatStateOf(0f)
    internal var liveDragY by mutableFloatStateOf(0f)

    var touchOffset: Offset by mutableStateOf(Offset.Zero)
        internal set

    val liftProgress: Float
        get() = liftAnim.value
}

@Composable
fun rememberGlassPressState(): GlassPressState = remember { GlassPressState() }

/**
 * 独立悬浮按钮/胶囊按压物理动效（阻尼 0.55f、限幅 8dp、正交面积守恒拉伸）。
 *
 * 注意：仅作视觉追踪而不消耗 down/up 指针事件，以保留外部 `clickable` 语义与点击触发；
 * 列表卡片（`DeviceCard` / `RecordCard`）禁用此修饰器。
 */
fun Modifier.glassPressStretch(
    state: GlassPressState,
    enabled: Boolean = true,
    maxDragDp: Dp = GlassTokens.StretchMaxDp,
): Modifier = composed {
    val settings = LocalGlassSettings.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val maxDragPx = with(density) { maxDragDp.toPx() }.coerceAtLeast(1f)
    val allowMotion = enabled && !settings.reduceMotion && !settings.simplified

    LaunchedEffect(enabled, state) {
        if (!enabled) {
            state.useLiveDrag = false
            state.liveDragX = 0f
            state.liveDragY = 0f
            state.liftAnim.snapTo(0f)
            state.dragXAnim.snapTo(0f)
            state.dragYAnim.snapTo(0f)
        }
    }

    this
        .graphicsLayer {
            if (!allowMotion) {
                translationX = 0f
                translationY = 0f
                scaleX = 1f
                scaleY = 1f
            } else {
                val dragX = if (state.useLiveDrag) state.liveDragX else state.dragXAnim.value
                val dragY = if (state.useLiveDrag) state.liveDragY else state.dragYAnim.value
                val lift = state.liftAnim.value
                translationX = dragX
                translationY = dragY
                val baseScale = 1f + 0.055f * lift
                val nx = abs(dragX) / maxDragPx
                val ny = abs(dragY) / maxDragPx
                val stretchX = 1f + 0.042f * nx - 0.020f * ny
                val stretchY = 1f + 0.042f * ny - 0.020f * nx
                scaleX = baseScale * stretchX
                scaleY = baseScale * stretchY
            }
        }
        .pointerInput(enabled, allowMotion, maxDragPx, state) {
            if (!enabled) {
                return@pointerInput
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val startPos = down.position
                state.touchOffset = startPos - center
                val liftJob = scope.launch {
                    state.liftAnim.animateTo(1f, GlassTokens.PressSpring)
                }
                if (allowMotion) {
                    state.liveDragX = 0f
                    state.liveDragY = 0f
                    state.useLiveDrag = true
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                        val tracked = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                        if (tracked == null || !tracked.pressed) {
                            break
                        }
                        state.touchOffset = tracked.position - center
                        if (allowMotion) {
                            val raw = tracked.position - startPos
                            val dist = hypot(raw.x, raw.y)
                            if (dist > 0.5f) {
                                val damped = maxDragPx * tanh((dist * GlassTokens.StretchDamping) / maxDragPx)
                                val scale = damped / dist
                                state.liveDragX = raw.x * scale
                                state.liveDragY = raw.y * scale
                            } else {
                                state.liveDragX = 0f
                                state.liveDragY = 0f
                            }
                        }
                    }
                } finally {
                    liftJob.cancel()
                    val endDragX = state.liveDragX
                    val endDragY = state.liveDragY
                    scope.launch {
                        launch { state.liftAnim.animateTo(0f, GlassTokens.PressSpring) }
                        if (allowMotion) {
                            state.dragXAnim.snapTo(endDragX)
                            state.dragYAnim.snapTo(endDragY)
                            state.useLiveDrag = false
                            launch { state.dragXAnim.animateTo(0f, GlassTokens.PressSpring) }
                            launch { state.dragYAnim.animateTo(0f, GlassTokens.PressSpring) }
                        }
                    }
                }
            }
        }
}
