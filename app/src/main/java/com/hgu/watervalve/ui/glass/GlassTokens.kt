package com.hgu.watervalve.ui.glass

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.min

/** 三级玻璃光学材质语义等级（动静分离）。 */
enum class GlassMaterial {
    /** 全透明光学透镜：扫码页悬浮按钮/分段器、Lifted Lens 激活态 */
    Clear,

    /** 常驻半透磨砂：顶栏、底部 Tab 底座、弹窗、菜单、抽屉 */
    Regular,

    /** 语义主色或破坏红强着色胶囊按钮 */
    Tinted,
}

/** 根据系统能力与用户偏好决定的渲染管线档位。 */
enum class GlassRenderTier {
    /** API 33+：Haze 实时模糊 + 按需 AGSL 边缘折射/色散 */
    FullAgsl,

    /** API 31–32 / 简化模式 / 热节流：Haze 实时模糊 + 预缓存高光 */
    BackdropBlur,

    /** API 26–30 / 系统禁模糊 / 省电模式：高对比半透明渐变材质 */
    HighContrastFallback,
}

/** 运行时玻璃光学与动效配置（由 [WaterValveTheme] 注入）。 */
@Immutable
data class GlassSettings(
    val simplified: Boolean = false,
    val reduceMotion: Boolean = false,
    val systemBlurDisabled: Boolean = false,
    val thermalThrottled: Boolean = false,
    val renderTier: GlassRenderTier = GlassRenderTier.BackdropBlur,
)

/**
 * 确定性玻璃渲染档位决策纯函数（独立可测，不依赖 Android 运行时）。
 *
 * 优先级：`HighContrastFallback` > `BackdropBlur` > `FullAgsl`。
 */
fun resolveGlassRenderTier(
    sdkInt: Int,
    simplified: Boolean,
    systemBlurDisabled: Boolean,
    thermalThrottled: Boolean,
): GlassRenderTier = when {
    sdkInt < 31 || systemBlurDisabled -> GlassRenderTier.HighContrastFallback
    simplified || sdkInt < 33 || thermalThrottled -> GlassRenderTier.BackdropBlur
    else -> GlassRenderTier.FullAgsl
}

/** 仅 Debug 构建允许通过连击版本号解锁及展示开发者选项，防止正式版被残留持久化开关误触发。 */
fun isDeveloperOptionsAvailable(isDebugBuild: Boolean, persistedEnabled: Boolean): Boolean =
    isDebugBuild && persistedEnabled

/** 仅 Debug 构建从持久化 ui_prefs 水合调参，正式版始终严格使用代码固化的默认 UI 参数。 */
fun shouldHydrateGlassTuning(isDebugBuild: Boolean): Boolean = isDebugBuild

val LocalGlassSettings = staticCompositionLocalOf { GlassSettings() }

/** Liquid Glass 几何、间距与物理阻尼常量。 */
object GlassTokens {
    // ── 圆角阶梯 ──
    val DialogRadius: Dp = 36.dp
    val CardRadius: Dp = 28.dp
    val SheetRadius: Dp = 26.dp
    val ListCardRadius: Dp = 24.dp
    val ToastRadius: Dp = 22.dp
    val TileRadius: Dp = 18.dp

    // ── 预置共享连续曲率形状（避免每次重组新建实例导致 Path 缓存失效） ──
    val DialogShape: Shape = SquircleShape(DialogRadius)
    val CardShape: Shape = SquircleShape(CardRadius)
    val SheetShape: Shape = SquircleShape(SheetRadius)
    val ListCardShape: Shape = SquircleShape(ListCardRadius)
    val ToastShape: Shape = SquircleShape(ToastRadius)
    val TileShape: Shape = SquircleShape(TileRadius)

    // ── 控件高度阶梯 ──
    val ControlSm: Dp = 32.dp
    val ControlMd: Dp = 40.dp
    val ControlLg: Dp = 48.dp
    val ControlXl: Dp = 56.dp
    val BottomBarHeight: Dp = 62.dp
    val BottomContentClearance: Dp = 88.dp

    // ── 防黏连排布间距 ──
    val MinGlassGap: Dp = 10.dp
    val TabBarScanGap: Dp = 12.dp
    val PopupOffset: Dp = 10.dp

    // ── 物理阻尼弹簧参数 ──
    val PressSpring: SpringSpec<Float> = spring(dampingRatio = 0.60f, stiffness = 400f)
    val SlideSpring: SpringSpec<Float> = spring(dampingRatio = 0.65f, stiffness = 245f)
    val DragSpring: SpringSpec<Float> = spring(dampingRatio = 1.0f, stiffness = 1200f)
    const val StretchDamping: Float = 0.55f
    val StretchMaxDp: Dp = 8.dp
    const val QuickDurationMs: Int = 250
}

/**
 * 单个浮点光学/动效参数规格，供 [GlassTuningGroup] 统一驱动序列化、边界裁剪、复制输出与设置页滑块渲染。
 */
@Immutable
class FloatTuningSpec(
    val key: String,
    val label: String,
    val defaultValue: Float,
    val parseRange: ClosedFloatingPointRange<Float>,
    val decimals: Int,
    val getter: () -> Float,
    val setter: (Float) -> Unit,
    val sliderRange: ClosedFloatingPointRange<Float> = parseRange,
) {
    internal fun formatValue(value: Float): String = String.format(Locale.US, "%.${decimals}f", value)
}

/**
 * 声明式调参组基类，消除 4 组 43 项参数的重复 Snapshot / parse / format / hydrate 样板代码。
 */
@Stable
abstract class GlassTuningGroup(private val copyPrefix: String) {
    abstract val specs: List<FloatTuningSpec>

    @Volatile
    private var hydrated: Boolean = false

    fun resetToDefaults() {
        specs.forEach { it.setter(it.defaultValue) }
    }

    fun formatForCopy(): String = buildString {
        specs.forEachIndexed { index, spec ->
            if (index > 0) append('\n')
            append(copyPrefix).append(spec.key).append(" = ").append(spec.formatValue(spec.getter()))
        }
    }

    fun serialize(): String = formatValues { it.getter() }

    fun defaultSerialized(): String = formatValues { it.defaultValue }

    fun canonicalize(raw: String?): String {
        val parsed = parsePairs(raw)
        return formatValues { spec ->
            (parsed[spec.key] ?: spec.defaultValue).coerceIn(spec.parseRange.start, spec.parseRange.endInclusive)
        }
    }

    fun restoreFromSerialized(raw: String?) {
        val parsed = parsePairs(raw)
        specs.forEach { spec ->
            val value = (parsed[spec.key] ?: spec.defaultValue)
                .coerceIn(spec.parseRange.start, spec.parseRange.endInclusive)
            spec.setter(value)
        }
    }

    fun hydrateOnce(raw: String?) {
        if (hydrated) return
        synchronized(this) {
            if (hydrated) return
            hydrated = true
            restoreFromSerialized(raw)
        }
    }

    private fun parsePairs(raw: String?): Map<String, Float> {
        if (raw.isNullOrBlank()) return emptyMap()
        val pairs = HashMap<String, Float>(specs.size + 4)
        raw.split(';', '\n').forEach { token ->
            val idx = token.indexOf('=')
            if (idx > 0) {
                val rawKey = token.substring(0, idx).trim()
                val k = if (copyPrefix.isNotEmpty()) rawKey.removePrefix(copyPrefix) else rawKey
                val v = token.substring(idx + 1).trim().toFloatOrNull()
                if (v != null && v.isFinite()) {
                    pairs[k] = v
                }
            }
        }
        return pairs
    }

    private inline fun formatValues(valueSelector: (FloatTuningSpec) -> Float): String = buildString {
        specs.forEachIndexed { index, spec ->
            if (index > 0) append(';')
            append(spec.key).append('=').append(spec.formatValue(valueSelector(spec)))
        }
    }
}

/**
 * 底部 3-Tab Liquid Glass 实时光学与物理参数中心（由开发者选项持久化并实时驱动底栏）。
 */
@Stable
object TabBarGlassTuning : GlassTuningGroup(copyPrefix = "") {
    const val DEFAULT_REFRACTION_DP: Float = 11.02f
    const val DEFAULT_DISPERSION_DP: Float = 2.37f
    const val DEFAULT_BEVEL_WIDTH_DP: Float = 16.46f
    const val DEFAULT_CENTER_ZOOM: Float = 1.03f
    const val DEFAULT_LIFT_SCALE_X: Float = 1.21f
    const val DEFAULT_LIFT_SCALE_Y: Float = 1.34f
    const val DEFAULT_BAR_LIFT_SCALE: Float = 1.06f
    const val DEFAULT_BAR_BLUR_DP: Float = 0.83f
    const val DEFAULT_BAR_TINT_ALPHA: Float = 0.06f
    const val DEFAULT_PILL_ALPHA: Float = 0.084f
    const val DEFAULT_LENS_TINT_ALPHA: Float = 0.14f
    const val DEFAULT_SLIDE_DAMPING: Float = 0.70f
    const val DEFAULT_SLIDE_STIFFNESS: Float = 245f
    const val DEFAULT_SQUASH_STRENGTH: Float = 0.26f

    var refractionDp: Float by mutableFloatStateOf(DEFAULT_REFRACTION_DP)
    var dispersionDp: Float by mutableFloatStateOf(DEFAULT_DISPERSION_DP)
    var bevelWidthDp: Float by mutableFloatStateOf(DEFAULT_BEVEL_WIDTH_DP)
    var centerZoom: Float by mutableFloatStateOf(DEFAULT_CENTER_ZOOM)
    var liftScaleX: Float by mutableFloatStateOf(DEFAULT_LIFT_SCALE_X)
    var liftScaleY: Float by mutableFloatStateOf(DEFAULT_LIFT_SCALE_Y)
    var barLiftScale: Float by mutableFloatStateOf(DEFAULT_BAR_LIFT_SCALE)
    var barBlurDp: Float by mutableFloatStateOf(DEFAULT_BAR_BLUR_DP)
    var barTintAlpha: Float by mutableFloatStateOf(DEFAULT_BAR_TINT_ALPHA)
    var pillAlpha: Float by mutableFloatStateOf(DEFAULT_PILL_ALPHA)
    var lensTintAlpha: Float by mutableFloatStateOf(DEFAULT_LENS_TINT_ALPHA)
    var slideDamping: Float by mutableFloatStateOf(DEFAULT_SLIDE_DAMPING)
    var slideStiffness: Float by mutableFloatStateOf(DEFAULT_SLIDE_STIFFNESS)
    var squashStrength: Float by mutableFloatStateOf(DEFAULT_SQUASH_STRENGTH)

    override val specs: List<FloatTuningSpec> = listOf(
        FloatTuningSpec("refractionDp", "折射偏移 (dp)", DEFAULT_REFRACTION_DP, 0f..28f, 2, { refractionDp }, { refractionDp = it }, 0f..22f),
        FloatTuningSpec("dispersionDp", "RGB 色散 (dp)", DEFAULT_DISPERSION_DP, 0f..8f, 2, { dispersionDp }, { dispersionDp = it }, 0f..6f),
        FloatTuningSpec("bevelWidthDp", "棱边宽度 (dp)", DEFAULT_BEVEL_WIDTH_DP, 2f..32f, 2, { bevelWidthDp }, { bevelWidthDp = it }, 4f..28f),
        FloatTuningSpec("centerZoom", "中心放大 (x)", DEFAULT_CENTER_ZOOM, 0.85f..1.40f, 2, { centerZoom }, { centerZoom = it }, 1.00f..1.25f),
        FloatTuningSpec("liftScaleX", "激活膨胀宽 (x)", DEFAULT_LIFT_SCALE_X, 1.00f..1.55f, 2, { liftScaleX }, { liftScaleX = it }, 1.05f..1.45f),
        FloatTuningSpec("liftScaleY", "激活膨胀高 (x)", DEFAULT_LIFT_SCALE_Y, 1.00f..1.55f, 2, { liftScaleY }, { liftScaleY = it }, 1.05f..1.45f),
        FloatTuningSpec("barLiftScale", "底栏同步放大 (x)", DEFAULT_BAR_LIFT_SCALE, 1.00f..1.16f, 2, { barLiftScale }, { barLiftScale = it }, 1.00f..1.12f),
        FloatTuningSpec("barBlurDp", "底座模糊 (dp)", DEFAULT_BAR_BLUR_DP, 0f..24f, 2, { barBlurDp }, { barBlurDp = it }, 0f..16f),
        FloatTuningSpec("barTintAlpha", "底座底色透明", DEFAULT_BAR_TINT_ALPHA, 0.00f..0.85f, 2, { barTintAlpha }, { barTintAlpha = it }, 0.00f..0.75f),
        FloatTuningSpec("pillAlpha", "静止凹槽透明", DEFAULT_PILL_ALPHA, 0.00f..0.30f, 3, { pillAlpha }, { pillAlpha = it }, 0.00f..0.18f),
        FloatTuningSpec("lensTintAlpha", "透镜染色透明", DEFAULT_LENS_TINT_ALPHA, 0.00f..0.60f, 2, { lensTintAlpha }, { lensTintAlpha = it }, 0.00f..0.45f),
        FloatTuningSpec("slideDamping", "滑动阻尼比", DEFAULT_SLIDE_DAMPING, 0.30f..1.20f, 2, { slideDamping }, { slideDamping = it }, 0.35f..0.90f),
        FloatTuningSpec("slideStiffness", "滑动刚度", DEFAULT_SLIDE_STIFFNESS, 80f..800f, 0, { slideStiffness }, { slideStiffness = it }, 140f..480f),
        FloatTuningSpec("squashStrength", "果冻形变强度", DEFAULT_SQUASH_STRENGTH, 0.00f..0.40f, 2, { squashStrength }, { squashStrength = it }, 0.00f..0.32f),
    )
}

/**
 * Glisse 风格液态水滴下拉菜单实时动效与光学参数中心（由开发者选项持久化并实时驱动菜单）。
 *
 * 默认值已固化为真机实测调优参数。
 */
@Stable
object MenuGlassTuning : GlassTuningGroup(copyPrefix = "menu.") {
    const val DEFAULT_OPEN_STIFFNESS: Float = 387f
    const val DEFAULT_OPEN_DAMPING_RATIO: Float = 1.07f
    const val DEFAULT_CLOSE_STIFFNESS: Float = 269f
    const val DEFAULT_CLOSE_DAMPING_RATIO: Float = 1.01f
    const val DEFAULT_SQUEEZE_STRENGTH: Float = 0.26f
    const val DEFAULT_DROPLET_DROP_FACTOR: Float = 1.04f
    const val DEFAULT_DROPLET_SWING_DEG: Float = 15.44f
    const val DEFAULT_HORIZONTAL_THROW: Float = 0.53f
    const val DEFAULT_CONTENT_BLUR_DP: Float = 6.09f
    const val DEFAULT_PRESS_LIFT_DP: Float = 11.48f
    const val DEFAULT_RUBBER_PULL_DP: Float = 9.66f
    const val DEFAULT_MENU_BLUR_DP: Float = 7.49f
    const val DEFAULT_MENU_TINT_ALPHA: Float = 0.25f

    var openStiffness: Float by mutableFloatStateOf(DEFAULT_OPEN_STIFFNESS)
    var openDampingRatio: Float by mutableFloatStateOf(DEFAULT_OPEN_DAMPING_RATIO)
    var closeStiffness: Float by mutableFloatStateOf(DEFAULT_CLOSE_STIFFNESS)
    var closeDampingRatio: Float by mutableFloatStateOf(DEFAULT_CLOSE_DAMPING_RATIO)
    var squeezeStrength: Float by mutableFloatStateOf(DEFAULT_SQUEEZE_STRENGTH)
    var dropletDropFactor: Float by mutableFloatStateOf(DEFAULT_DROPLET_DROP_FACTOR)
    var dropletSwingDeg: Float by mutableFloatStateOf(DEFAULT_DROPLET_SWING_DEG)
    var horizontalThrow: Float by mutableFloatStateOf(DEFAULT_HORIZONTAL_THROW)
    var contentBlurDp: Float by mutableFloatStateOf(DEFAULT_CONTENT_BLUR_DP)
    var pressLiftDp: Float by mutableFloatStateOf(DEFAULT_PRESS_LIFT_DP)
    var rubberPullDp: Float by mutableFloatStateOf(DEFAULT_RUBBER_PULL_DP)
    var menuBlurDp: Float by mutableFloatStateOf(DEFAULT_MENU_BLUR_DP)
    var menuTintAlpha: Float by mutableFloatStateOf(DEFAULT_MENU_TINT_ALPHA)

    override val specs: List<FloatTuningSpec> = listOf(
        FloatTuningSpec("openStiffness", "展开弹簧刚度", DEFAULT_OPEN_STIFFNESS, 180f..1000f, 0, { openStiffness }, { openStiffness = it }),
        FloatTuningSpec("openDampingRatio", "展开弹簧阻尼比", DEFAULT_OPEN_DAMPING_RATIO, 0.45f..1.20f, 2, { openDampingRatio }, { openDampingRatio = it }),
        FloatTuningSpec("closeStiffness", "收起弹簧刚度", DEFAULT_CLOSE_STIFFNESS, 80f..900f, 0, { closeStiffness }, { closeStiffness = it }),
        FloatTuningSpec("closeDampingRatio", "收起弹簧阻尼比", DEFAULT_CLOSE_DAMPING_RATIO, 0.45f..1.20f, 2, { closeDampingRatio }, { closeDampingRatio = it }),
        FloatTuningSpec("squeezeStrength", "水滴蓄力收束", DEFAULT_SQUEEZE_STRENGTH, 0.00f..0.55f, 2, { squeezeStrength }, { squeezeStrength = it }),
        FloatTuningSpec("dropletDropFactor", "水滴垂坠倍率", DEFAULT_DROPLET_DROP_FACTOR, 0.00f..2.00f, 2, { dropletDropFactor }, { dropletDropFactor = it }),
        FloatTuningSpec("dropletSwingDeg", "水滴摇摆倾角 (°)", DEFAULT_DROPLET_SWING_DEG, 0.00f..22.00f, 2, { dropletSwingDeg }, { dropletSwingDeg = it }),
        FloatTuningSpec("horizontalThrow", "横向甩出幅度", DEFAULT_HORIZONTAL_THROW, 0.00f..1.00f, 2, { horizontalThrow }, { horizontalThrow = it }),
        FloatTuningSpec("contentBlurDp", "内容散焦模糊 (dp)", DEFAULT_CONTENT_BLUR_DP, 0.00f..14.00f, 2, { contentBlurDp }, { contentBlurDp = it }),
        FloatTuningSpec("pressLiftDp", "按压抬升强度 (dp)", DEFAULT_PRESS_LIFT_DP, 0.00f..14.00f, 2, { pressLiftDp }, { pressLiftDp = it }),
        FloatTuningSpec("rubberPullDp", "拖拽橡胶漂移 (dp)", DEFAULT_RUBBER_PULL_DP, 0.00f..18.00f, 2, { rubberPullDp }, { rubberPullDp = it }),
        FloatTuningSpec("menuBlurDp", "菜单模糊半径 (dp)", DEFAULT_MENU_BLUR_DP, 0.00f..24.00f, 2, { menuBlurDp }, { menuBlurDp = it }),
        FloatTuningSpec("menuTintAlpha", "菜单着色透明", DEFAULT_MENU_TINT_ALPHA, 0.10f..0.90f, 2, { menuTintAlpha }, { menuTintAlpha = it }),
    )
}

/**
 * 扫码 App 展开与设备卡片 → 独立开阀页容器变形转场参数中心（由开发者选项持久化并实时驱动）。
 *
 * 默认值为类 iOS / ColorOS 临界阻尼平滑物理弹簧基准（无回弹、先快后缓、可随时打断逆转）。
 */
@Stable
object TransitionGlassTuning : GlassTuningGroup(copyPrefix = "transition.") {
    const val DEFAULT_OPEN_STIFFNESS: Float = 293f
    const val DEFAULT_OPEN_DAMPING_RATIO: Float = 1.09f
    const val DEFAULT_CLOSE_STIFFNESS: Float = 277f
    const val DEFAULT_CLOSE_DAMPING_RATIO: Float = 1.17f
    const val DEFAULT_BACKDROP_SCALE: Float = 0.85f
    const val DEFAULT_BACKDROP_DIM_ALPHA: Float = 0.25f
    const val DEFAULT_BACKDROP_BLUR_DP: Float = 10.4f
    const val DEFAULT_CONTENT_FADE_START: Float = 0.15f
    const val DEFAULT_DRAG_DISMISS_THRESHOLD_DP: Float = 79f

    var openStiffness: Float by mutableFloatStateOf(DEFAULT_OPEN_STIFFNESS)
    var openDampingRatio: Float by mutableFloatStateOf(DEFAULT_OPEN_DAMPING_RATIO)
    var closeStiffness: Float by mutableFloatStateOf(DEFAULT_CLOSE_STIFFNESS)
    var closeDampingRatio: Float by mutableFloatStateOf(DEFAULT_CLOSE_DAMPING_RATIO)
    var backdropScale: Float by mutableFloatStateOf(DEFAULT_BACKDROP_SCALE)
    var backdropDimAlpha: Float by mutableFloatStateOf(DEFAULT_BACKDROP_DIM_ALPHA)
    var backdropBlurDp: Float by mutableFloatStateOf(DEFAULT_BACKDROP_BLUR_DP)
    var contentFadeStart: Float by mutableFloatStateOf(DEFAULT_CONTENT_FADE_START)
    var dragDismissThresholdDp: Float by mutableFloatStateOf(DEFAULT_DRAG_DISMISS_THRESHOLD_DP)

    override val specs: List<FloatTuningSpec> = listOf(
        FloatTuningSpec("openStiffness", "展开弹簧刚度", DEFAULT_OPEN_STIFFNESS, 180f..900f, 0, { openStiffness }, { openStiffness = it }),
        FloatTuningSpec("openDampingRatio", "展开弹簧阻尼比", DEFAULT_OPEN_DAMPING_RATIO, 0.70f..1.25f, 2, { openDampingRatio }, { openDampingRatio = it }),
        FloatTuningSpec("closeStiffness", "收束弹簧刚度", DEFAULT_CLOSE_STIFFNESS, 180f..900f, 0, { closeStiffness }, { closeStiffness = it }),
        FloatTuningSpec("closeDampingRatio", "收束弹簧阻尼比", DEFAULT_CLOSE_DAMPING_RATIO, 0.70f..1.25f, 2, { closeDampingRatio }, { closeDampingRatio = it }),
        FloatTuningSpec("backdropScale", "底层主页退后缩放", DEFAULT_BACKDROP_SCALE, 0.85f..1.00f, 2, { backdropScale }, { backdropScale = it }),
        FloatTuningSpec("backdropDimAlpha", "底层暗化透明度", DEFAULT_BACKDROP_DIM_ALPHA, 0.00f..0.60f, 2, { backdropDimAlpha }, { backdropDimAlpha = it }),
        FloatTuningSpec("backdropBlurDp", "底层景深模糊 (dp)", DEFAULT_BACKDROP_BLUR_DP, 0f..24f, 1, { backdropBlurDp }, { backdropBlurDp = it }),
        FloatTuningSpec("contentFadeStart", "前景内容渐显起点", DEFAULT_CONTENT_FADE_START, 0.00f..0.60f, 2, { contentFadeStart }, { contentFadeStart = it }),
        FloatTuningSpec("dragDismissThresholdDp", "下拉收束阈值 (dp)", DEFAULT_DRAG_DISMISS_THRESHOLD_DP, 56f..220f, 0, { dragDismissThresholdDp }, { dragDismissThresholdDp = it }),
    )
}

/**
 * Glisse 悬浮登录 Modal 实时光学与物理参数中心（7 项，独立存于 `ui_prefs` 永不清空）。
 *
 * 默认值对齐 Glisse 官方 `modal` 实测参数（`--lg-blur: 30px`、`--lg-surface: #fafafcdb`、
 * `--lg-scrim: #0003`、JS 弹簧 `stiffness = 520, damping = 42 -> ζ ≈ 0.92`）。
 */
@Stable
object ModalGlassTuning : GlassTuningGroup(copyPrefix = "modal.") {
    const val DEFAULT_BACKDROP_BLUR_DP: Float = 18.0f
    const val DEFAULT_BACKDROP_DIM_ALPHA: Float = 0.20f
    const val DEFAULT_BACKDROP_SCALE: Float = 0.95f
    const val DEFAULT_PANEL_BLUR_DP: Float = 28.0f
    const val DEFAULT_PANEL_TINT_ALPHA: Float = 0.84f
    const val DEFAULT_OPEN_STIFFNESS: Float = 520f
    const val DEFAULT_OPEN_DAMPING_RATIO: Float = 0.92f

    var backdropBlurDp: Float by mutableFloatStateOf(DEFAULT_BACKDROP_BLUR_DP)
    var backdropDimAlpha: Float by mutableFloatStateOf(DEFAULT_BACKDROP_DIM_ALPHA)
    var backdropScale: Float by mutableFloatStateOf(DEFAULT_BACKDROP_SCALE)
    var panelBlurDp: Float by mutableFloatStateOf(DEFAULT_PANEL_BLUR_DP)
    var panelTintAlpha: Float by mutableFloatStateOf(DEFAULT_PANEL_TINT_ALPHA)
    var openStiffness: Float by mutableFloatStateOf(DEFAULT_OPEN_STIFFNESS)
    var openDampingRatio: Float by mutableFloatStateOf(DEFAULT_OPEN_DAMPING_RATIO)

    override val specs: List<FloatTuningSpec> = listOf(
        FloatTuningSpec("backdropBlurDp", "背景高斯模糊 (dp)", DEFAULT_BACKDROP_BLUR_DP, 0f..36f, 1, { backdropBlurDp }, { backdropBlurDp = it }),
        FloatTuningSpec("backdropDimAlpha", "背景遮罩暗化", DEFAULT_BACKDROP_DIM_ALPHA, 0f..0.60f, 2, { backdropDimAlpha }, { backdropDimAlpha = it }),
        FloatTuningSpec("backdropScale", "底景退后缩放 (x)", DEFAULT_BACKDROP_SCALE, 0.88f..1.00f, 2, { backdropScale }, { backdropScale = it }),
        FloatTuningSpec("panelBlurDp", "面板模糊半径 (dp)", DEFAULT_PANEL_BLUR_DP, 4f..40f, 1, { panelBlurDp }, { panelBlurDp = it }),
        FloatTuningSpec("panelTintAlpha", "面板底色浓度", DEFAULT_PANEL_TINT_ALPHA, 0.20f..0.96f, 2, { panelTintAlpha }, { panelTintAlpha = it }),
        FloatTuningSpec("openStiffness", "弹出弹簧刚度", DEFAULT_OPEN_STIFFNESS, 150f..900f, 0, { openStiffness }, { openStiffness = it }),
        FloatTuningSpec("openDampingRatio", "弹出弹簧阻尼比", DEFAULT_OPEN_DAMPING_RATIO, 0.55f..1.20f, 2, { openDampingRatio }, { openDampingRatio = it }),
    )
}

/**
 * 连续曲率平滑圆角矩形（Apple Squircle 近似）。
 * 移除全局单槽可变缓存，作为无状态 `@Immutable` 形状交由 Compose 节点级 `drawWithCache`/`RenderNode` 缓存。
 */
@Immutable
data class SquircleShape(
    val cornerRadius: Dp,
    val smoothing: Float = 0.6f,
) : Shape {

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        if (size.width <= 0f || size.height <= 0f) {
            return Outline.Rectangle(androidx.compose.ui.geometry.Rect.Zero)
        }

        val radiusPx = with(density) { cornerRadius.toPx() }
        val minHalf = min(size.width, size.height) * 0.5f
        val r = min(radiusPx, minHalf).coerceAtLeast(0f)

        return when {
            r <= 0.5f -> Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
            r >= minHalf * 0.99f -> Outline.Rounded(
                RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)),
            )
            else -> Outline.Generic(buildSquirclePath(size.width, size.height, r, smoothing.coerceIn(0f, 1f)))
        }
    }

    private fun buildSquirclePath(w: Float, h: Float, r: Float, smooth: Float): Path {
        val minHalf = min(w, h) * 0.5f
        // 延伸直边过渡段长度，使曲率渐进进入拐角（消除标准圆角折角感）
        val ext = min(r * (1f + smooth * 0.28f), minHalf)
        val cp = ext - r * (0.5522848f + smooth * 0.12f)

        return Path().apply {
            moveTo(ext, 0f)
            lineTo(w - ext, 0f)
            cubicTo(w - cp, 0f, w, cp, w, ext)
            lineTo(w, h - ext)
            cubicTo(w, h - cp, w - cp, h, w - ext, h)
            lineTo(ext, h)
            cubicTo(cp, h, 0f, h - cp, 0f, h - ext)
            lineTo(0f, ext)
            cubicTo(0f, cp, cp, 0f, ext, 0f)
            close()
        }
    }
}
