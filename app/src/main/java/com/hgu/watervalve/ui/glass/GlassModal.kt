package com.hgu.watervalve.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hgu.watervalve.ui.theme.LocalGlacierColors
import kotlinx.coroutines.CancellationException

/** Glisse Modal 单帧物理变换快照（纯 JVM 可测）。 */
@Immutable
data class GlisseModalMotion(
    /** 卡片缩放：`0.92 + 0.08 * rawProgress`（允许轻微弹簧过冲）。 */
    val scale: Float,
    /** 卡片透明度：`min(1, clamp(rawProgress, 0, 1) / 0.6)`。 */
    val cardAlpha: Float,
    /** 底层背景暗化/模糊/退后进度（严格钳制于 `0f..1f`）。 */
    val backdropProgress: Float,
    /** 是否应卸载（关闭方向且 `rawProgress < 0.02f`）。 */
    val shouldUnmount: Boolean,
)

/** 忠实还原 Glisse `Modal` JS 弹簧驱动曲线的纯函数。 */
fun evaluateGlisseModalMotion(
    rawProgress: Float,
    isClosing: Boolean,
): GlisseModalMotion {
    val safe = if (rawProgress.isFinite()) rawProgress else 0f
    val clamped = safe.coerceIn(0f, 1f)
    return GlisseModalMotion(
        scale = (0.92f + 0.08f * safe).coerceAtLeast(0.84f),
        cardAlpha = (clamped / 0.6f).coerceIn(0f, 1f),
        backdropProgress = clamped,
        shouldUnmount = isClosing && safe < 0.02f,
    )
}

/**
 * 悬浮 Modal 共享进度控制器（支持原生/网页双 Modal 无缝切换时按最大值聚合，避免模糊闪断或残留）：
 * 仅在边界空↔非空切换时更新 [isVisible]；[progress] 仅供 `graphicsLayer {}` / `drawBehind {}` 在绘制阶段读取，
 * 确保 120Hz 弹窗动画期间主壳层零重组。
 */
@Stable
class GlassModalBackdropController {
    private val channels = HashMap<Any, Float>()

    var progress: Float by mutableFloatStateOf(0f)
        private set

    var isVisible: Boolean by mutableStateOf(false)
        private set

    internal fun updateChannel(key: Any, value: Float) {
        channels[key] = value.coerceIn(0f, 1f)
        recalculate()
    }

    internal fun clearChannel(key: Any) {
        if (channels.remove(key) != null) {
            recalculate()
        }
    }

    fun reset() {
        if (channels.isNotEmpty() || progress != 0f || isVisible) {
            channels.clear()
            progress = 0f
            isVisible = false
        }
    }

    private fun recalculate() {
        var maxVal = 0f
        for (v in channels.values) {
            if (v > maxVal) maxVal = v
        }
        progress = maxVal
        isVisible = channels.isNotEmpty()
    }
}

@Composable
fun rememberGlassModalBackdropController(): GlassModalBackdropController =
    remember { GlassModalBackdropController() }

/**
 * 忠实移植 Glisse `Modal`（`glisse.kelvinzhang.com/docs/components/modal`）的同 Window 三段式悬浮玻璃窗：
 *
 * - **物理弹簧**：打开默认 `stiffness = 520, dampingRatio = 0.92`（对应 Glisse `520 / 42`），
 *   关闭严格临界阻尼 `stiffness = 900, dampingRatio = 1.00`（`progress < 0.02` 自动卸载），
 *   退场期设 `interceptPointer = false` 非阻塞透传底层；
 * - **三段式结构**：
 *   1. `Header`（绝对定位悬浮于滚动区顶部，无 `border-bottom` 分割线，左侧 slot + 标题，右侧正圆 `×` 关闭钮）；
 *   2. `Body`（独立可滚动区，滚动偏移 `> 0` 时顶部启用 `48.dp` 柔化渐隐 `mask`，静止态零额外 `Offscreen` 层）；
 *   3. `Footer`（固定底栏，无 `border-top` 分割线）。
 * - **Haze 防自采样红线**：挂载至同 Window [GlassOverlayHost]，内部所有按钮/控件须传 `useBackdropBlur = false`。
 */
@Composable
fun GlassModal(
    open: Boolean,
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    headerAction: (@Composable () -> Unit)? = null,
    dismissible: Boolean = true,
    showCloseButton: Boolean = true,
    shape: Shape = GlassTokens.CardShape,
    cornerRadiusHint: Dp = GlassTokens.CardRadius,
    maxWidth: Dp = 392.dp,
    horizontalMargin: Dp = 18.dp,
    verticalMargin: Dp = 16.dp,
    scrollableBody: Boolean = true,
    scrollState: ScrollState = rememberScrollState(),
    backdropController: GlassModalBackdropController? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val glacier = LocalGlacierColors.current
    val settings = LocalGlassSettings.current
    val density = LocalDensity.current

    val channelKey = remember { Any() }
    val latestOpen by rememberUpdatedState(open)
    var mounted by remember { mutableStateOf(open) }
    var isClosing by remember { mutableStateOf(false) }
    val progressAnim = remember { Animatable(if (open && settings.reduceMotion) 1f else 0f) }

    DisposableEffect(backdropController, channelKey) {
        onDispose { backdropController?.clearChannel(channelKey) }
    }

    LaunchedEffect(open, settings.reduceMotion) {
        if (open) {
            mounted = true
            isClosing = false
            if (settings.reduceMotion) {
                progressAnim.snapTo(1f)
                backdropController?.updateChannel(channelKey, 1f)
            } else {
                backdropController?.updateChannel(channelKey, progressAnim.value)
                try {
                    progressAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = ModalGlassTuning.openDampingRatio,
                            stiffness = ModalGlassTuning.openStiffness,
                            visibilityThreshold = 0.001f,
                        ),
                    ) {
                        backdropController?.updateChannel(channelKey, value)
                    }
                    backdropController?.updateChannel(channelKey, 1f)
                } catch (e: CancellationException) {
                    throw e
                }
            }
        } else if (mounted) {
            isClosing = true
            if (settings.reduceMotion) {
                progressAnim.snapTo(0f)
                backdropController?.clearChannel(channelKey)
                mounted = false
                isClosing = false
            } else {
                try {
                    // 对齐 Glisse 关闭弹簧 `.tune(900, 60)`（严格临界阻尼 ζ = 1.0）
                    progressAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = 1.0f,
                            stiffness = 900f,
                            visibilityThreshold = 0.005f,
                        ),
                    ) {
                        backdropController?.updateChannel(channelKey, if (value < 0.02f) 0f else value)
                    }
                } finally {
                    if (!latestOpen) {
                        backdropController?.clearChannel(channelKey)
                        mounted = false
                        isClosing = false
                    }
                }
            }
        }
    }

    if (!mounted) return

    val headerHeight = if (subtitle.isNullOrBlank()) 56.dp else 64.dp
    val edgeFadePx = with(density) { 48.dp.toPx() }
    val activeInteractive = open && !isClosing

    GlassOverlayPortal(
        dismissible = dismissible,
        scrimAlpha = 0f, // 遮罩由内部 drawBehind 零重组驱动
        interceptPointer = activeInteractive,
        onDismiss = onDismissRequest,
    ) {
        // 全屏暗化遮罩层（仅 draw-phase 读 progressAnim.value，零重组）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val m = evaluateGlisseModalMotion(progressAnim.value, isClosing)
                    val a = m.backdropProgress * ModalGlassTuning.backdropDimAlpha
                    if (a > 0.001f) {
                        drawRect(Color.Black.copy(alpha = a))
                    }
                }
                .then(
                    if (activeInteractive) {
                        Modifier.pointerInput(dismissible) {
                            detectTapGestures {
                                if (dismissible) onDismissRequest()
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = horizontalMargin, vertical = verticalMargin),
            contentAlignment = Alignment.Center,
        ) {
            GlassSurface(
                modifier = modifier
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val m = evaluateGlisseModalMotion(progressAnim.value, isClosing)
                        scaleX = m.scale
                        scaleY = m.scale
                        alpha = m.cardAlpha
                    }
                    .pointerInput(Unit) { detectTapGestures { } },
                material = GlassMaterial.Regular,
                shape = shape,
                cornerRadiusHint = cornerRadiusHint,
                shadowElevation = 24.dp,
                blurRadiusOverride = ModalGlassTuning.panelBlurDp.dp,
                tintAlphaOverride = ModalGlassTuning.panelTintAlpha,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // ── 上半部：悬浮无底边 Header 叠加于可滚动 Body 之上 ──
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                    ) {
                        val bodyContainerMod = if (scrollableBody) {
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState)
                                .padding(
                                    start = 20.dp,
                                    end = 20.dp,
                                    top = headerHeight + 8.dp,
                                    bottom = if (footer != null) 14.dp else 20.dp,
                                )
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .padding(top = headerHeight)
                        }

                        Column(
                            modifier = bodyContainerMod,
                            content = body,
                        )

                        // ── 悬浮 Header（无硬分割线，滚动溢出时零离屏渐变柔化托底） ──
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .heightIn(min = headerHeight)
                                .drawBehind {
                                    if (scrollableBody) {
                                        val scrolledPx = scrollState.value.toFloat()
                                        if (scrolledPx > 0.5f) {
                                            val fadeFactor = (scrolledPx / edgeFadePx).coerceIn(0f, 1f)
                                            val tintBase = if (glacier.isDark) Color(0xFF101928) else Color(0xFFF6FAFF)
                                            val extraFadePx = 22.dp.toPx()
                                            val totalH = size.height + extraFadePx
                                            drawRect(
                                                brush = Brush.verticalGradient(
                                                    0f to tintBase.copy(alpha = 0.88f * fadeFactor),
                                                    0.68f to tintBase.copy(alpha = 0.52f * fadeFactor),
                                                    1f to Color.Transparent,
                                                    startY = 0f,
                                                    endY = totalH,
                                                ),
                                                size = Size(size.width, totalH),
                                            )
                                        }
                                    }
                                }
                                .padding(start = 18.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (leading != null) {
                                leading()
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = glacier.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!subtitle.isNullOrBlank()) {
                                    Spacer(Modifier.height(1.dp))
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = glacier.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (headerAction != null) {
                                Spacer(Modifier.width(8.dp))
                                headerAction()
                            }
                            if (showCloseButton) {
                                Spacer(Modifier.width(8.dp))
                                GlisseModalCloseButton(onClick = onDismissRequest)
                            }
                        }
                    }

                    // ── 固定底栏 Footer（无硬分割线） ──
                    if (footer != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 18.dp),
                            content = footer,
                        )
                    }
                }
            }
        }
    }
}

/** Glisse 风格正圆玻璃关闭按钮（`36.dp`，严禁自采样模糊）。 */
@Composable
fun GlisseModalCloseButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "关闭",
) {
    val glacier = LocalGlacierColors.current
    val fill = if (glacier.isDark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.06f)
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(fill)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = contentDescription,
            tint = glacier.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 顶部轻量玻璃状态胶囊（冷启动 UIS/CASTGC 静默续签期展示，内嵌 Glisse `Progress` 流动条）。
 */
@Composable
fun SessionRestoringPill(
    text: String = "正在恢复校园会话…",
    modifier: Modifier = Modifier,
) {
    val glacier = LocalGlacierColors.current
    GlassSurface(
        modifier = modifier.widthIn(min = 210.dp, max = 300.dp),
        material = GlassMaterial.Regular,
        shape = CircleShape,
        cornerRadiusHint = 999.dp,
        shadowElevation = 10.dp,
        blurRadiusOverride = 18.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = glacier.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            GlassProgressBar(
                progress = -1f,
                height = 5.dp,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
