package com.hgu.watervalve.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hgu.watervalve.ui.glass.GlassSettings
import com.hgu.watervalve.ui.glass.LocalGlassSettings
import com.hgu.watervalve.ui.glass.resolveGlassRenderTier

/**
 * 冰川水蓝扩展语义色（不硬塞入 Material 3 ColorScheme）。
 */
@Immutable
data class GlacierExtraColors(
    val isDark: Boolean,
    val background: Color,
    val ambientGlow1: Color,
    val ambientGlow2: Color,
    val ambientGlow3: Color,
    val primary: Color,
    val primaryDeep: Color,
    val secondary: Color,
    val success: Color,
    val destructive: Color,
    val shadow: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val cardSurfaceTop: Color,
    val cardSurfaceBottom: Color,
    val cardBorderTop: Color,
    val cardBorderBottom: Color,
)

private val LightGlacierExtraColors = GlacierExtraColors(
    isDark = false,
    background = GlacierBgLight,
    ambientGlow1 = GlacierGlow1Light,
    ambientGlow2 = GlacierGlow2Light,
    ambientGlow3 = GlacierGlow3Light,
    primary = GlacierPrimaryLight,
    primaryDeep = GlacierPrimaryDeepLight,
    secondary = GlacierSecondaryLight,
    success = GlacierSuccessLight,
    destructive = GlacierDestructiveLight,
    shadow = GlacierShadowLight,
    textPrimary = GlacierTextPrimaryLight,
    textSecondary = GlacierTextSecondaryLight,
    cardSurfaceTop = Color(0xEBFFFFFF),
    cardSurfaceBottom = Color(0xCCEDF5FE),
    cardBorderTop = Color(0xF5FFFFFF),
    cardBorderBottom = Color(0x52B8D4F2),
)

private val DarkGlacierExtraColors = GlacierExtraColors(
    isDark = true,
    background = GlacierBgDark,
    ambientGlow1 = GlacierGlow1Dark,
    ambientGlow2 = GlacierGlow2Dark,
    ambientGlow3 = GlacierGlow3Dark,
    primary = GlacierPrimaryDark,
    primaryDeep = GlacierPrimaryDeepDark,
    secondary = GlacierSecondaryDark,
    success = GlacierSuccessDark,
    destructive = GlacierDestructiveDark,
    shadow = GlacierShadowDark,
    textPrimary = GlacierTextPrimaryDark,
    textSecondary = GlacierTextSecondaryDark,
    cardSurfaceTop = Color(0xB8182336),
    cardSurfaceBottom = Color(0x99101928),
    cardBorderTop = Color(0x47FFFFFF),
    cardBorderBottom = Color(0x1C7BB8FF),
)

val LocalGlacierColors = staticCompositionLocalOf { LightGlacierExtraColors }

private val LightColorScheme = lightColorScheme(
    primary = GlacierPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = GlacierPrimaryContainerLight,
    onPrimaryContainer = GlacierOnPrimaryContainerLight,
    secondary = GlacierSecondaryLight,
    onSecondary = Color.White,
    tertiary = GlacierPrimaryDeepLight,
    background = GlacierBgLight,
    onBackground = GlacierTextPrimaryLight,
    surface = GlacierSurfaceLight,
    onSurface = GlacierTextPrimaryLight,
    surfaceVariant = GlacierSurfaceVariantLight,
    onSurfaceVariant = GlacierTextSecondaryLight,
    outline = GlacierOutlineLight,
    outlineVariant = GlacierOutlineVariantLight,
    error = GlacierDestructiveLight,
    onError = Color.White,
    errorContainer = GlacierErrorContainerLight,
    onErrorContainer = GlacierOnErrorContainerLight,
)

private val DarkColorScheme = darkColorScheme(
    primary = GlacierPrimaryDark,
    onPrimary = Color.White,
    primaryContainer = GlacierPrimaryContainerDark,
    onPrimaryContainer = GlacierOnPrimaryContainerDark,
    secondary = GlacierSecondaryDark,
    onSecondary = Color(0xFF031826),
    tertiary = GlacierPrimaryDeepDark,
    background = GlacierBgDark,
    onBackground = GlacierTextPrimaryDark,
    surface = GlacierSurfaceDark,
    onSurface = GlacierTextPrimaryDark,
    surfaceVariant = GlacierSurfaceVariantDark,
    onSurfaceVariant = GlacierTextSecondaryDark,
    outline = GlacierOutlineDark,
    outlineVariant = GlacierOutlineVariantDark,
    error = GlacierDestructiveDark,
    onError = Color.White,
    errorContainer = GlacierErrorContainerDark,
    onErrorContainer = GlacierOnErrorContainerDark,
)

private data class SystemGlassFlags(
    val reduceMotion: Boolean = false,
    val systemBlurDisabled: Boolean = false,
    val thermalThrottled: Boolean = false,
)

private fun readSystemGlassFlags(context: Context): SystemGlassFlags {
    val reduceMotion = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)

    val powerManager = runCatching { context.getSystemService(PowerManager::class.java) }.getOrNull()
    val windowManager = if (Build.VERSION.SDK_INT >= 31) {
        runCatching { context.getSystemService(WindowManager::class.java) }.getOrNull()
    } else {
        null
    }

    val crossWindowBlurDisabled = if (Build.VERSION.SDK_INT >= 31) {
        runCatching { windowManager?.isCrossWindowBlurEnabled == false }.getOrDefault(false)
    } else {
        false
    }
    val powerSave = runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
    val thermalThrottled = if (Build.VERSION.SDK_INT >= 29) {
        runCatching {
            (powerManager?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_MODERATE
        }.getOrDefault(false)
    } else {
        false
    }

    return SystemGlassFlags(
        reduceMotion = reduceMotion,
        systemBlurDisabled = crossWindowBlurDisabled || powerSave,
        thermalThrottled = thermalThrottled,
    )
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 河滴答主题：默认关闭壁纸动态取色，提供「冰川水蓝」双主题、
 * 实时系统降级标志与状态栏/导航栏明暗适配。
 */
@Composable
fun WaterValveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    simplifiedGlass: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current

    var systemFlags by remember(context) {
        mutableStateOf(readSystemGlassFlags(context))
    }

    LifecycleResumeEffect(context) {
        systemFlags = readSystemGlassFlags(context)
        onPauseOrDispose { }
    }

    val renderTier = resolveGlassRenderTier(
        sdkInt = Build.VERSION.SDK_INT,
        simplified = simplifiedGlass,
        systemBlurDisabled = systemFlags.systemBlurDisabled,
        thermalThrottled = systemFlags.thermalThrottled,
    )
    val glassSettings = remember(simplifiedGlass, systemFlags, renderTier) {
        GlassSettings(
            simplified = simplifiedGlass,
            reduceMotion = systemFlags.reduceMotion,
            systemBlurDisabled = systemFlags.systemBlurDisabled,
            thermalThrottled = systemFlags.thermalThrottled,
            renderTier = renderTier,
        )
    }

    val extraColors = if (darkTheme) DarkGlacierExtraColors else LightGlacierExtraColors
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalGlacierColors provides extraColors,
        LocalGlassSettings provides glassSettings,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content,
        )
    }
}
