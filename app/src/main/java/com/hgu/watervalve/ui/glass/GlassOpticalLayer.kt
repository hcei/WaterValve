package com.hgu.watervalve.ui.glass

import androidx.compose.animation.core.EaseIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt

/**
 * Haze 单点隔离包装：业务页面严禁直接依赖 `dev.chrisbanes.haze.*`。
 */
@Stable
class GlassBackdropState internal constructor(
    internal val hazeState: HazeState,
)

@Composable
fun rememberGlassHazeState(): GlassBackdropState {
    val state = rememberHazeState()
    return remember(state) { GlassBackdropState(state) }
}

val LocalHazeState = compositionLocalOf<GlassBackdropState?> { null }

/** 标记底层背景与可滚动内容为玻璃采样源（必须与消费端保持同层兄弟节点关系）。 */
fun Modifier.glassHazeSource(state: GlassBackdropState): Modifier = this.hazeSource(state.hazeState)

/**
 * 轻量背景模糊采样封装（维持 Haze 单点隔离，供底部 3-Tab 底座及离屏折射扩展底景复用）。
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
internal fun Modifier.glassBackdropBlur(
    blurRadius: Dp,
    inputScale: Float = 0.5f,
    noiseFactor: Float = 0.015f,
): Modifier {
    val settings = LocalGlassSettings.current
    val backdrop = LocalHazeState.current
    if (backdrop == null || settings.renderTier == GlassRenderTier.HighContrastFallback) {
        return this
    }
    val safeBlur = if (blurRadius < 0.25.dp) 0.25.dp else blurRadius
    val hazeStyle = remember(safeBlur, noiseFactor) {
        HazeStyle(
            backgroundColor = Color.Transparent,
            tint = HazeTint.Unspecified,
            blurRadius = safeBlur,
            noiseFactor = noiseFactor,
            fallbackTint = HazeTint.Unspecified,
        )
    }
    return this.hazeEffect(state = backdrop.hazeState, style = hazeStyle) {
        this.inputScale = HazeInputScale.Fixed(inputScale)
    }
}

internal fun Outline.toStrokePathSafe(): Path = when (this) {
    is Outline.Generic -> path
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
    is Outline.Rectangle -> Path().apply { addRect(rect) }
}

/**
 * 动静分离的三层光学解耦玻璃容器：
 * 1A. 背景模糊采样（`hazeEffect` 内 tint 设透明，避免高浓度底色进入折射源）；
 * 1B. 按需 AGSL 边缘折射与色散（仅 `Clear` 或 `liftProgress > 0.01f` 的 `Lifted Lens` 激活）；
 * 1C. 表面着色叠层（在模糊/折射结果之上绘制渐变 `tint`）；
 * 2.  预缓存 `1dp` 方向性 `Rim Shine` 高光描边 + 按压触点弧；
 * 3.  前景锐利内容层。
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    material: GlassMaterial = GlassMaterial.Regular,
    shape: Shape = GlassTokens.CardShape,
    cornerRadiusHint: Dp = GlassTokens.CardRadius,
    tintColor: Color? = null,
    shadowElevation: Dp = 0.dp,
    liftProgress: Float = 0f,
    touchOffset: Offset = Offset.Zero,
    forceDarkSurface: Boolean = false,
    useBackdropBlur: Boolean = true,
    blurRadiusOverride: Dp? = null,
    tintAlphaOverride: Float? = null,
    liftProgressProvider: (() -> Float)? = null,
    touchOffsetProvider: (() -> Offset)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val settings = LocalGlassSettings.current
    val glacier = LocalGlacierColors.current
    val backdrop = if (useBackdropBlur) LocalHazeState.current else null
    val density = LocalDensity.current

    val isDarkSurface = forceDarkSurface || glacier.isDark
    val useBlur = backdrop != null && settings.renderTier != GlassRenderTier.HighContrastFallback
    val allowAgsl = useBlur && settings.renderTier == GlassRenderTier.FullAgsl
    val cornerRadiusPx = with(density) { cornerRadiusHint.toPx() }
    val refractionPx = if (material == GlassMaterial.Clear) 10f else 8.5f
    val dispersionPx = if (material == GlassMaterial.Clear) 1.0f else 0.7f
    val shaderHolder = remember { GlassRefractionShaderHolder() }
    val effectiveLiftProvider: () -> Float = liftProgressProvider ?: { liftProgress }
    val effectiveTouchProvider: () -> Offset = touchOffsetProvider ?: { touchOffset }

    val blurRadius = blurRadiusOverride ?: when (material) {
        GlassMaterial.Clear -> 3.dp
        GlassMaterial.Regular -> 16.dp
        GlassMaterial.Tinted -> 4.dp
    }
    val scaleFactor = when (material) {
        GlassMaterial.Clear -> 0.45f
        GlassMaterial.Regular -> 0.30f
        GlassMaterial.Tinted -> 0.38f
    }

    val shadowMod = if (shadowElevation > 0.dp) {
        val shadowTint = glacier.shadow.copy(alpha = if (isDarkSurface) 0.42f else 0.14f)
        Modifier.shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = shadowTint,
            spotColor = shadowTint,
        )
    } else {
        Modifier
    }

    val blurMod = if (backdrop != null && settings.renderTier != GlassRenderTier.HighContrastFallback) {
        val hazeStyle = remember(blurRadius) {
            HazeStyle(
                backgroundColor = Color.Transparent,
                tint = HazeTint.Unspecified,
                blurRadius = blurRadius,
                noiseFactor = 0.025f,
                fallbackTint = HazeTint.Unspecified,
            )
        }
        Modifier.hazeEffect(state = backdrop.hazeState, style = hazeStyle) {
            inputScale = HazeInputScale.Fixed(scaleFactor)
        }
    } else {
        Modifier
    }

    val agslMod = if (allowAgsl) {
        Modifier.graphicsLayer {
            val lift = effectiveLiftProvider().coerceIn(0f, 1f)
            val active = material == GlassMaterial.Clear || lift > 0.01f
            renderEffect = if (active) {
                shaderHolder.getOrNull(
                    enabled = true,
                    size = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                    cornerRadiusPx = cornerRadiusPx,
                    refractionPx = refractionPx,
                    dispersionPx = dispersionPx,
                    touchOffset = effectiveTouchProvider(),
                    liftProgress = lift,
                )
            } else {
                null
            }
        }
    } else {
        Modifier
    }

    val baseTint = tintColor ?: glacier.primary

    Box(
        modifier = modifier
            .then(shadowMod)
            .clip(shape),
    ) {
        // 层 1A + 1B：按需 AGSL 边缘折射包裹背景模糊采样（agslMod 在外、blurMod 在内）
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(agslMod)
                .then(blurMod),
        )

        // 层 1C：表面着色叠层（在折射结果之上绘制，避免高浓度 tint 被折射偏色）
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val surfaceBrush = when (material) {
                        GlassMaterial.Clear -> {
                            val topA = when {
                                !useBlur && isDarkSurface -> 0.34f
                                !useBlur -> 0.46f
                                isDarkSurface -> 0.16f
                                else -> 0.26f
                            }
                            val bottomA = when {
                                !useBlur && isDarkSurface -> 0.22f
                                !useBlur -> 0.30f
                                isDarkSurface -> 0.09f
                                else -> 0.16f
                            }
                            val base = if (isDarkSurface) Color(0xFF142236) else Color.White
                            Brush.verticalGradient(
                                colors = listOf(base.copy(alpha = topA), base.copy(alpha = bottomA)),
                            )
                        }

                        GlassMaterial.Regular -> {
                            val defaultTopA = when {
                                !useBlur && isDarkSurface -> 0.88f
                                !useBlur -> 0.94f
                                isDarkSurface -> 0.66f
                                else -> 0.84f
                            }
                            val defaultBottomA = when {
                                !useBlur && isDarkSurface -> 0.78f
                                !useBlur -> 0.86f
                                isDarkSurface -> 0.56f
                                else -> 0.74f
                            }
                            val override = tintAlphaOverride?.coerceIn(0.12f, 0.98f)
                            val topA = if (override != null) {
                                if (useBlur) override else override.coerceAtLeast(if (isDarkSurface) 0.86f else 0.92f)
                            } else {
                                defaultTopA
                            }
                            val bottomA = if (override != null) {
                                (topA - 0.08f).coerceIn(0.08f, 0.96f)
                            } else {
                                defaultBottomA
                            }
                            val topC = if (isDarkSurface) Color(0xFF131E30) else Color(0xFFFCFEFF)
                            val bottomC = if (isDarkSurface) Color(0xFF0D1523) else Color(0xFFEAF3FD)
                            Brush.verticalGradient(
                                colors = listOf(topC.copy(alpha = topA), bottomC.copy(alpha = bottomA)),
                            )
                        }

                        GlassMaterial.Tinted -> {
                            val baseAlpha = tintAlphaOverride ?: if (useBlur) 0.90f else 0.94f
                            val topA = baseAlpha.coerceIn(0.10f, 1f)
                            val bottomA = (baseAlpha - 0.08f).coerceIn(0.10f, 1f)
                            Brush.verticalGradient(
                                colors = listOf(
                                    baseTint.copy(alpha = topA),
                                    baseTint.copy(alpha = bottomA),
                                ),
                            )
                        }
                    }

                    onDrawBehind {
                        drawRect(brush = surfaceBrush)
                    }
                },
        )

        // 层 2：预缓存 1dp 方向性 Rim Shine 高光描边 + 触点散射弧
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val strokeWidthPx = 1.dp.toPx()
                    val outlinePath = shape.createOutline(size, layoutDirection, this).toStrokePathSafe()
                    val rimAlphaTop = when {
                        material == GlassMaterial.Tinted -> 0.52f
                        isDarkSurface -> 0.34f
                        else -> 0.92f
                    }
                    val rimAlphaBottom = when {
                        material == GlassMaterial.Tinted -> 0.16f
                        isDarkSurface -> 0.10f
                        else -> 0.34f
                    }
                    val rimBrush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = rimAlphaTop),
                            glacier.secondary.copy(alpha = rimAlphaBottom),
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                    val interactiveRadius = (size.minDimension * 0.85f).coerceAtLeast(24f)

                    onDrawBehind {
                        drawPath(
                            path = outlinePath,
                            brush = rimBrush,
                            style = Stroke(width = strokeWidthPx),
                        )
                        val lift = effectiveLiftProvider().coerceIn(0f, 1f)
                        if (lift > 0.01f) {
                            val touch = effectiveTouchProvider()
                            val touchCenter = Offset(
                                x = (size.width * 0.5f + touch.x).coerceIn(0f, size.width),
                                y = (size.height * 0.5f + touch.y).coerceIn(0f, size.height),
                            )
                            drawPath(
                                path = outlinePath,
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.72f * lift),
                                        Color.Transparent,
                                    ),
                                    center = touchCenter,
                                    radius = interactiveRadius,
                                ),
                                style = Stroke(width = strokeWidthPx * 1.4f),
                            )
                        }
                    }
                },
        )

        // 层 3：锐利前景内容层
        content()
    }
}

/**
 * 顶部渐隐穿透玻璃底栏：消费 `statusBarsPadding()`，列表滚入其下方时逐步模糊淡出。
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun GlassTopBarScrim(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val settings = LocalGlassSettings.current
    val glacier = LocalGlacierColors.current
    val backdrop = LocalHazeState.current
    val useBlur = backdrop != null && settings.renderTier != GlassRenderTier.HighContrastFallback

    val blurMod = if (backdrop != null && settings.renderTier != GlassRenderTier.HighContrastFallback) {
        val hazeStyle = remember {
            HazeStyle(
                backgroundColor = Color.Transparent,
                tint = HazeTint.Unspecified,
                blurRadius = 14.dp,
                noiseFactor = 0.02f,
                fallbackTint = HazeTint.Unspecified,
            )
        }
        Modifier.hazeEffect(state = backdrop.hazeState, style = hazeStyle) {
            inputScale = HazeInputScale.Fixed(0.25f)
            progressive = HazeProgressive.verticalGradient(
                easing = EaseIn,
                startY = 0f,
                startIntensity = 1f,
                endY = 1f,
                endIntensity = 0f,
                preferPerformance = true,
            )
        }
    } else {
        Modifier
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .then(blurMod)
                .drawWithCache {
                    val topAlpha = if (useBlur) {
                        if (glacier.isDark) 0.76f else 0.82f
                    } else {
                        if (glacier.isDark) 0.94f else 0.96f
                    }
                    val midAlpha = if (useBlur) {
                        if (glacier.isDark) 0.42f else 0.50f
                    } else {
                        if (glacier.isDark) 0.72f else 0.78f
                    }
                    val scrimBrush = Brush.verticalGradient(
                        0.0f to glacier.background.copy(alpha = topAlpha),
                        0.72f to glacier.background.copy(alpha = midAlpha),
                        1.0f to Color.Transparent,
                    )
                    onDrawBehind {
                        drawRect(brush = scrimBrush)
                    }
                },
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding(),
            content = content,
        )
    }
}

/**
 * 列表普通卡片专用轻量玻璃修饰器（`DeviceCard` / `RecordCard`）：
 * 仅含连续曲率 `Squircle` 投影、渐进半透明底色与 `1dp` 高光描边；
 * 严格禁用 `hazeEffect`、逐项 `RuntimeShader` 与 `glassPressStretch`。
 */
@Composable
fun Modifier.glassListCard(
    isDragging: Boolean = false,
): Modifier {
    val glacier = LocalGlacierColors.current
    val shape = GlassTokens.ListCardShape
    val elevation = if (isDragging) 12.dp else 3.dp
    val shadowTint = glacier.shadow.copy(
        alpha = when {
            glacier.isDark && isDragging -> 0.50f
            glacier.isDark -> 0.34f
            isDragging -> 0.18f
            else -> 0.08f
        },
    )

    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = shadowTint,
            spotColor = shadowTint,
        )
        .clip(shape)
        .drawWithCache {
            val outlinePath = shape.createOutline(size, layoutDirection, this).toStrokePathSafe()
            val surfaceBrush = Brush.verticalGradient(
                colors = listOf(glacier.cardSurfaceTop, glacier.cardSurfaceBottom),
            )
            val borderStroke = (if (isDragging) 1.5.dp else 1.dp).toPx()
            val borderBrush = if (isDragging) {
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (glacier.isDark) 0.72f else 1f),
                        glacier.primary.copy(alpha = 0.78f),
                    ),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(glacier.cardBorderTop, glacier.cardBorderBottom),
                )
            }

            onDrawBehind {
                drawRect(brush = surfaceBrush)
                drawPath(
                    path = outlinePath,
                    brush = borderBrush,
                    style = Stroke(width = borderStroke),
                )
            }
        }
}
