package com.hgu.watervalve.ui.glass

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.IntSize
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 通用边缘折射与色散着色器（API 33+，供按钮/分段器局部透明层使用）。
 */
private const val LIQUID_GLASS_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float cornerRadius;
uniform float bevelWidth;
uniform float refractionPx;
uniform float dispersionPx;
uniform float2 touchOffset;
uniform float liftProgress;

float2 nzSign(float2 v) { return mix(float2(-1.0), float2(1.0), step(float2(0.0), v)); }

half4 main(float2 fragCoord) {
    float2 halfSize = max(resolution * 0.5, float2(1.0));
    float r = clamp(cornerRadius, 0.0, min(halfSize.x, halfSize.y));
    float2 p = fragCoord - halfSize;
    float2 q = abs(p) - (halfSize - float2(r));
    float2 mq = max(q, float2(0.0));
    float mqLen = length(mq);
    float sd = mqLen + min(max(q.x, q.y), 0.0) - r;
    float d = max(-sd, 0.0);

    float2 sgn = nzSign(p);
    float2 grad = (mqLen > 1e-4)
        ? (mq / mqLen) * sgn
        : ((q.x > q.y) ? float2(sgn.x, 0.0) : float2(0.0, sgn.y));

    float t = clamp(1.0 - d / max(bevelWidth, 1.0), 0.0, 1.0);
    float weight = t * sqrt(max(t, 1e-4));

    float lp = clamp(liftProgress, 0.0, 1.0);
    float2 basePos = (lp > 0.001) ? (halfSize + p / mix(1.0, 1.06, lp)) : fragCoord;

    float2 safeMax = max(resolution - float2(1.0), float2(1.0));
    float2 rShift = -grad * (weight * refractionPx);
    float2 dShift = -grad * (weight * dispersionPx);

    half4 cR = content.eval(clamp(basePos + rShift + dShift, float2(1.0), safeMax));
    half4 cG = content.eval(clamp(basePos + rShift, float2(1.0), safeMax));
    half4 cB = content.eval(clamp(basePos + rShift - dShift, float2(1.0), safeMax));
    half4 color = half4(cR.r, cG.g, cB.b, cG.a);

    if (lp > 0.001) {
        float glow = exp(-length(p - touchOffset) / max(min(halfSize.x, halfSize.y) * 0.9, 12.0));
        color.rgb += half3(0.055 * lp * glow) * color.a;
    }
    return color;
}
"""

/**
 * 统一 Liquid Glass 胶囊/透镜离屏折射着色器（API 33+）：
 * - AABB 快速剔除：直接跳过水滴外 ~70% 空白像素，零冗余 SDF 计算；
 * - 阴影分支剪枝：仅在 `fgA < 0.999` 外沿计算 `sdShadow`，水滴内部零多余开销；
 * - `nzSign` 消除 `p.x == 0 / p.y == 0` 中轴 1px 折射接缝。
 */
private const val LIQUID_GLASS_LENS_AGSL = """
uniform shader content;
uniform float2 resolution;
uniform float2 lensCenter;
uniform float2 lensHalfSize;
uniform float bevelWidth;
uniform float refractionPx;
uniform float dispersionPx;
uniform float centerZoom;
uniform float liftProgress;
uniform float2 touchOffset;
uniform float isDark;
uniform float tintAlpha;
uniform float density;
uniform float shadowScale;
uniform float glowIntensity;

float2 nzSign(float2 v) { return mix(float2(-1.0), float2(1.0), step(float2(0.0), v)); }

half4 main(float2 fragCoord) {
    float lp = clamp(liftProgress, 0.0, 1.0);
    if (lp <= 0.002) return half4(0.0);

    float2 halfBox = max(lensHalfSize, float2(4.0));
    float2 p = fragCoord - lensCenter;
    float shadowBlur = max(10.0 * density, 2.0);
    float pad = (shadowScale > 0.001) ? (shadowBlur * 2.0 + 3.5 * density) : 2.0;
    if (abs(p.x) > halfBox.x + pad || abs(p.y) > halfBox.y + pad) return half4(0.0);

    float r = min(halfBox.x, halfBox.y);
    float2 b = max(halfBox - float2(r), float2(0.0));
    float2 q = abs(p) - b;
    float2 mq = max(q, float2(0.0));
    float mqLen = length(mq);
    float sd = mqLen + min(max(q.x, q.y), 0.0) - r;

    float fgA = smoothstep(0.9, -0.9, sd) * smoothstep(0.0, 0.22, lp);
    float shadowA = 0.0;
    if (fgA < 0.999 && shadowScale > 0.001) {
        float2 qS = abs(p - float2(0.0, 3.0 * density * lp)) - b;
        float sdS = length(max(qS, float2(0.0))) + min(max(qS.x, qS.y), 0.0) - r;
        float sT = clamp(1.0 - max(sdS, 0.0) / (shadowBlur * 2.0), 0.0, 1.0);
        shadowA = sT * sT * mix(0.18, 0.42, isDark) * lp * shadowScale;
    }

    float3 shadowCol = mix(float3(0.04, 0.12, 0.24), float3(0.0), isDark);
    if (fgA <= 0.001) {
        if (shadowA <= 0.001) return half4(0.0);
        float outA = clamp(shadowA, 0.0, 1.0);
        return half4(half3(shadowCol * outA), half(outA));
    }

    float2 sgn = nzSign(p);
    float2 grad = (mqLen > 1e-4)
        ? (mq / mqLen) * sgn
        : ((q.x > q.y) ? float2(sgn.x, 0.0) : float2(0.0, sgn.y));

    float d = max(-sd, 0.0);
    float bw = clamp(bevelWidth, 2.0, max(r * 0.92, 2.0));
    float s = clamp(1.0 - d / bw, 0.0, 1.0);
    float s2 = s * s;

    float refractWeight = (s2 / sqrt(max(1.0 - s2 * 0.78, 0.22))) * 0.469 * lp;
    float dispWeight = (s2 * s) * lp;

    float2 basePos = lensCenter + p / mix(1.0, max(centerZoom, 0.8), lp);
    float2 rShift = -grad * (refractWeight * refractionPx);
    float2 dShift = -grad * (dispWeight * dispersionPx);
    float2 safeMax = max(resolution - float2(1.0), float2(1.0));

    half4 cR = content.eval(clamp(basePos + rShift + dShift, float2(1.0), safeMax));
    half4 cG = content.eval(clamp(basePos + rShift, float2(1.0), safeMax));
    half4 cB = content.eval(clamp(basePos + rShift - dShift, float2(1.0), safeMax));

    float3 fb = mix(float3(0.95, 0.97, 1.0), float3(0.05, 0.08, 0.14), isDark);
    float3 rgb = float3(
        float(cR.r) + fb.r * (1.0 - float(cR.a)),
        float(cG.g) + fb.g * (1.0 - float(cG.a)),
        float(cB.b) + fb.b * (1.0 - float(cB.a))
    );

    float3 tintCol = mix(float3(1.0), float3(0.07, 0.12, 0.20), isDark);
    rgb = mix(rgb, tintCol, clamp(tintAlpha, 0.0, 0.80) * lp * (1.0 - s * 0.4));
    rgb *= (1.0 - s2 * 0.05 * lp);

    if (dispersionPx > 0.05) {
        float3 prism = mix(float3(0.20, 0.65, 1.0), float3(1.0, 0.42, 0.25), clamp(0.5 + 0.5 * grad.x, 0.0, 1.0));
        rgb += prism * (dispWeight * 0.085 * clamp(dispersionPx / 3.0, 0.0, 1.0));
    }

    float diag = dot(grad, float2(-0.70710678, -0.70710678));
    float rim = smoothstep(max(1.6 * density, 1.5), 0.0, d) * (0.30 + 0.70 * diag * diag) * mix(0.88, 0.65, isDark) * lp;
    rgb += float3(rim);

    if (glowIntensity > 0.001) {
        rgb += float3(0.055 * glowIntensity * exp(-length(p - touchOffset) / max(r * 1.15, 16.0)));
    }

    float outerEdge = smoothstep(max(1.2 * density, 1.0), 0.0, d);
    rgb = clamp(mix(rgb, rgb * 0.90, outerEdge * mix(0.35, 0.0, isDark) * lp), float3(0.0), float3(1.0));

    float outA = fgA + shadowA * (1.0 - fgA);
    float3 outRgb = rgb * fgA + shadowCol * shadowA * (1.0 - fgA);
    return half4(half3(outRgb), half(clamp(outA, 0.0, 1.0)));
}
"""

/**
 * 长生命周期 AGSL 透镜着色器持有者（全生命周期仅编译 1 次 [RuntimeShader]）：
 * 可在 `graphicsLayer {}` 绘制阶段直接调用 [obtain]，零重组、零装箱脏检查。
 */
@Stable
internal class LensShaderHolder {
    private val shader: RuntimeShader? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { RuntimeShader(LIQUID_GLASS_LENS_AGSL) }.getOrNull()
    } else {
        null
    }

    private var cachedEffect: ComposeRenderEffect? = null
    private var kW = -1
    private var kH = -1
    private var kCx = Int.MIN_VALUE
    private var kCy = Int.MIN_VALUE
    private var kHw = Int.MIN_VALUE
    private var kHh = Int.MIN_VALUE
    private var kBevel = Int.MIN_VALUE
    private var kRefract = Int.MIN_VALUE
    private var kDisp = Int.MIN_VALUE
    private var kZoom = Int.MIN_VALUE
    private var kLift = Int.MIN_VALUE
    private var kTx = Int.MIN_VALUE
    private var kTy = Int.MIN_VALUE
    private var kDark = -1
    private var kTint = Int.MIN_VALUE
    private var kDensity = Int.MIN_VALUE
    private var kShadow = Int.MIN_VALUE
    private var kGlow = Int.MIN_VALUE

    fun obtain(
        width: Int,
        height: Int,
        lensCenterX: Float,
        lensCenterY: Float,
        lensHalfW: Float,
        lensHalfH: Float,
        bevelWidthPx: Float,
        refractionPx: Float,
        dispersionPx: Float,
        centerZoom: Float,
        liftProgress: Float,
        touchOffsetX: Float,
        touchOffsetY: Float,
        isDark: Boolean,
        tintAlpha: Float,
        density: Float,
        shadowScale: Float,
        glowIntensity: Float,
    ): ComposeRenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val s = shader ?: return null
        val clampedLift = liftProgress.coerceIn(0f, 1f)
        if (width <= 0 || height <= 0 || clampedLift <= 0.002f) return null

        val qCx = (lensCenterX * 2f).roundToInt()
        val qCy = (lensCenterY * 2f).roundToInt()
        val qHw = (lensHalfW * 2f).roundToInt()
        val qHh = (lensHalfH * 2f).roundToInt()
        val qBevel = (bevelWidthPx * 2f).roundToInt()
        val qRefract = (refractionPx * 2f).roundToInt()
        val qDisp = (dispersionPx * 2f).roundToInt()
        val qZoom = (centerZoom * 100f).roundToInt()
        val qLift = (clampedLift * 200f).roundToInt()
        val qTx = (touchOffsetX * 0.5f).roundToInt()
        val qTy = (touchOffsetY * 0.5f).roundToInt()
        val qDark = if (isDark) 1 else 0
        val qTint = (tintAlpha * 200f).roundToInt()
        val qDensity = (density * 100f).roundToInt()
        val qShadow = (shadowScale * 100f).roundToInt()
        val qGlow = (glowIntensity.coerceIn(0f, 1f) * 100f).roundToInt()

        val existing = cachedEffect
        if (existing != null &&
            kW == width && kH == height &&
            kCx == qCx && kCy == qCy && kHw == qHw && kHh == qHh &&
            kBevel == qBevel && kRefract == qRefract && kDisp == qDisp &&
            kZoom == qZoom && kLift == qLift &&
            kTx == qTx && kTy == qTy && kDark == qDark &&
            kTint == qTint && kDensity == qDensity && kShadow == qShadow && kGlow == qGlow
        ) {
            return existing
        }

        val effect = runCatching {
            s.setFloatUniform("resolution", width.toFloat(), height.toFloat())
            s.setFloatUniform("lensCenter", lensCenterX, lensCenterY)
            s.setFloatUniform("lensHalfSize", lensHalfW, lensHalfH)
            s.setFloatUniform("bevelWidth", bevelWidthPx)
            s.setFloatUniform("refractionPx", refractionPx)
            s.setFloatUniform("dispersionPx", dispersionPx)
            s.setFloatUniform("centerZoom", centerZoom)
            s.setFloatUniform("liftProgress", clampedLift)
            s.setFloatUniform("touchOffset", touchOffsetX, touchOffsetY)
            s.setFloatUniform("isDark", if (isDark) 1f else 0f)
            s.setFloatUniform("tintAlpha", tintAlpha)
            s.setFloatUniform("density", density)
            s.setFloatUniform("shadowScale", shadowScale)
            s.setFloatUniform("glowIntensity", glowIntensity.coerceIn(0f, 1f))
            RenderEffect.createRuntimeShaderEffect(s, "content").asComposeRenderEffect()
        }.getOrNull()

        if (effect != null) {
            kW = width; kH = height
            kCx = qCx; kCy = qCy; kHw = qHw; kHh = qHh
            kBevel = qBevel; kRefract = qRefract; kDisp = qDisp
            kZoom = qZoom; kLift = qLift
            kTx = qTx; kTy = qTy; kDark = qDark
            kTint = qTint; kDensity = qDensity; kShadow = qShadow; kGlow = qGlow
            cachedEffect = effect
        }
        return effect
    }
}

@Composable
internal fun rememberLensShaderHolder(): LensShaderHolder = remember { LensShaderHolder() }

/**
 * 长生命周期 draw-phase 边缘折射/色散持有者：
 * 单次编译 [RuntimeShader]，仅在 `graphicsLayer {}` 阶段按量化键重建 [ComposeRenderEffect]，
 * 避免按压动画期间触发组合层重组。
 */
@Stable
class GlassRefractionShaderHolder {
    private var shaderInitialized = false
    private var shader: RuntimeShader? = null
    private var kSize = IntSize.Zero
    private var kRadius = Int.MIN_VALUE
    private var kRefraction = Float.NaN
    private var kDispersion = Float.NaN
    private var kTx = Int.MIN_VALUE
    private var kTy = Int.MIN_VALUE
    private var kLift = Int.MIN_VALUE
    private var cachedEffect: ComposeRenderEffect? = null

    fun getOrNull(
        enabled: Boolean,
        size: IntSize,
        cornerRadiusPx: Float,
        refractionPx: Float = 9.5f,
        dispersionPx: Float = 1.0f,
        touchOffset: Offset = Offset.Zero,
        liftProgress: Float = 0f,
    ): ComposeRenderEffect? {
        if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || size.width <= 0 || size.height <= 0) {
            return null
        }
        if (!shaderInitialized) {
            shaderInitialized = true
            shader = runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull()
        }
        val activeShader = shader ?: return null
        val qRadius = (cornerRadiusPx * 2f).roundToInt()
        val qTx = (touchOffset.x * 0.5f).roundToInt()
        val qTy = (touchOffset.y * 0.5f).roundToInt()
        val clampedLift = liftProgress.coerceIn(0f, 1f)
        val qLift = (clampedLift * 100f).roundToInt()

        val existing = cachedEffect
        if (
            existing != null &&
            kSize == size &&
            kRadius == qRadius &&
            kRefraction == refractionPx &&
            kDispersion == dispersionPx &&
            kTx == qTx &&
            kTy == qTy &&
            kLift == qLift
        ) {
            return existing
        }

        val effect = runCatching {
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            val minSide = min(w, h).coerceAtLeast(2f)
            activeShader.setFloatUniform("resolution", w, h)
            activeShader.setFloatUniform("cornerRadius", cornerRadiusPx.coerceIn(0f, minSide * 0.5f))
            activeShader.setFloatUniform("bevelWidth", (minSide * 0.14f).coerceAtLeast(1f))
            activeShader.setFloatUniform("refractionPx", refractionPx)
            activeShader.setFloatUniform("dispersionPx", dispersionPx)
            activeShader.setFloatUniform("touchOffset", touchOffset.x, touchOffset.y)
            activeShader.setFloatUniform("liftProgress", clampedLift)
            RenderEffect.createRuntimeShaderEffect(activeShader, "content").asComposeRenderEffect()
        }.getOrNull()

        if (effect != null) {
            kSize = size
            kRadius = qRadius
            kRefraction = refractionPx
            kDispersion = dispersionPx
            kTx = qTx
            kTy = qTy
            kLift = qLift
            cachedEffect = effect
        }
        return effect
    }
}

/**
 * 缓存并按需更新按钮/分段器 AGSL 边缘折射 [ComposeRenderEffect]。
 */
@Composable
fun rememberGlassRefractionEffect(
    enabled: Boolean,
    size: IntSize,
    cornerRadiusPx: Float,
    refractionPx: Float = 9.5f,
    dispersionPx: Float = 1.0f,
    touchOffset: Offset = Offset.Zero,
    liftProgress: Float = 0f,
): ComposeRenderEffect? {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || size.width <= 0 || size.height <= 0) {
        return null
    }
    val shader = remember { runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull() } ?: return null
    val qRadius = (cornerRadiusPx * 2f).roundToInt()
    val qTx = (touchOffset.x * 0.5f).roundToInt()
    val qTy = (touchOffset.y * 0.5f).roundToInt()
    val qLift = (liftProgress.coerceIn(0f, 1f) * 100f).roundToInt()

    return remember(shader, size, qRadius, refractionPx, dispersionPx, qTx, qTy, qLift) {
        runCatching {
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            val minSide = min(w, h).coerceAtLeast(2f)
            shader.setFloatUniform("resolution", w, h)
            shader.setFloatUniform("cornerRadius", cornerRadiusPx.coerceIn(0f, minSide * 0.5f))
            shader.setFloatUniform("bevelWidth", (minSide * 0.14f).coerceAtLeast(1f))
            shader.setFloatUniform("refractionPx", refractionPx)
            shader.setFloatUniform("dispersionPx", dispersionPx)
            shader.setFloatUniform("touchOffset", touchOffset.x, touchOffset.y)
            shader.setFloatUniform("liftProgress", liftProgress.coerceIn(0f, 1f))
            RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
        }.getOrNull()
    }
}
