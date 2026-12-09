package com.hgu.watervalve.ui.theme

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap

/**
 * 预生成可平铺的 96×96 静态蓝噪点纹理（全局复用，零逐帧分配）。
 */
private val glacierBlueNoiseBitmap: ImageBitmap by lazy {
    val size = 96
    val pixels = IntArray(size * size)
    var seed = 0x5A17C931
    for (i in pixels.indices) {
        // Xorshift32 确定性抖动，偏向冷蓝/冰白通道消除 8-bit OLED 色带
        seed = seed xor (seed shl 13)
        seed = seed xor (seed ushr 17)
        seed = seed xor (seed shl 5)
        val n = (seed ushr 24) and 0xFF
        val r = (n * 0.72f).toInt().coerceIn(0, 255)
        val g = (n * 0.88f).toInt().coerceIn(0, 255)
        val b = n
        pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * 「河滴答·冰川水蓝」静态弥散光晕底景。
 *
 * 在 [drawWithCache] 内缓存 3 处静态径向光晕与微细蓝噪点（0.024–0.032 透明度）
 * 以消除 8-bit 屏幕渐变色带，静止状态 Zero Idle Cost。
 */
@Composable
fun GlacierAmbientBackground(
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    val noiseAlpha = if (glacier.isDark) 0.032f else 0.024f

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)

                val glow1 = Brush.radialGradient(
                    colors = listOf(glacier.ambientGlow1, Color.Transparent),
                    center = Offset(w * 0.14f, h * 0.12f),
                    radius = w * 0.92f,
                )
                val glow2 = Brush.radialGradient(
                    colors = listOf(glacier.ambientGlow2, Color.Transparent),
                    center = Offset(w * 0.88f, h * 0.34f),
                    radius = w * 0.84f,
                )
                val glow3 = Brush.radialGradient(
                    colors = listOf(
                        glacier.ambientGlow3.copy(alpha = if (glacier.isDark) 0.82f else 0.92f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.48f, h * 0.90f),
                    radius = w * 0.98f,
                )
                val noiseBrush = ShaderBrush(
                    ImageShader(
                        image = glacierBlueNoiseBitmap,
                        tileModeX = TileMode.Repeated,
                        tileModeY = TileMode.Repeated,
                    ),
                )

                onDrawBehind {
                    drawRect(color = glacier.background)
                    drawRect(brush = glow1)
                    drawRect(brush = glow2)
                    drawRect(brush = glow3)
                    drawRect(brush = noiseBrush, alpha = noiseAlpha)
                }
            },
    )
}
