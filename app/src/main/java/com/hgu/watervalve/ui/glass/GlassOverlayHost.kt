package com.hgu.watervalve.ui.glass

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics

@Stable
internal class GlassOverlayEntry(
    val id: Any,
    dismissible: Boolean,
    scrimAlpha: Float,
    interceptPointer: Boolean,
    onDismiss: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    var dismissible: Boolean by mutableStateOf(dismissible)
    var scrimAlpha: Float by mutableFloatStateOf(scrimAlpha)
    var interceptPointer: Boolean by mutableStateOf(interceptPointer)
    var onDismiss: () -> Unit by mutableStateOf(onDismiss)
    var content: @Composable BoxScope.() -> Unit by mutableStateOf(content)
}

/**
 * 同 Window 顶层玻璃浮层栈控制器，支持弹窗叠加（例如封禁弹窗再弹微信二维码弹窗）。
 */
@Stable
class GlassOverlayController {
    internal val entries = mutableStateListOf<GlassOverlayEntry>()

    internal fun register(entry: GlassOverlayEntry) {
        if (entries.none { it.id == entry.id }) {
            entries.add(entry)
        }
    }

    internal fun unregister(id: Any) {
        entries.removeAll { it.id == id }
    }

    val hasActiveOverlay: Boolean
        get() = entries.any { it.interceptPointer }
}

val LocalGlassOverlayController = compositionLocalOf<GlassOverlayController?> { null }

/**
 * 将弹窗/菜单/抽屉声明式注册到当前页面根部的同 Window [GlassOverlayHost]。
 *
 * @param interceptPointer 退场动画期可设为 `false`，立即释放底层交互与返回键，防止动画尾段卡手。
 */
@Composable
fun GlassOverlayPortal(
    dismissible: Boolean = true,
    scrimAlpha: Float = 0.34f,
    interceptPointer: Boolean = true,
    onDismiss: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val controller = LocalGlassOverlayController.current
    if (controller == null) {
        // 无宿主时的兜底：直接当前树就地全屏渲染
        BackHandler(enabled = interceptPointer) {
            if (dismissible) onDismiss()
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .semantics { isTraversalGroup = true },
        ) {
            if (interceptPointer || scrimAlpha > 0.001f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = scrimAlpha))
                        .then(
                            if (interceptPointer) {
                                Modifier.pointerInput(dismissible) {
                                    detectTapGestures { if (dismissible) onDismiss() }
                                }
                            } else {
                                Modifier
                            },
                        ),
                )
            }
            content()
        }
        return
    }

    val token = remember { Any() }
    val entry = remember(token) {
        GlassOverlayEntry(
            id = token,
            dismissible = dismissible,
            scrimAlpha = scrimAlpha,
            interceptPointer = interceptPointer,
            onDismiss = onDismiss,
            content = content,
        )
    }

    SideEffect {
        entry.dismissible = dismissible
        entry.scrimAlpha = scrimAlpha
        entry.interceptPointer = interceptPointer
        entry.onDismiss = onDismiss
        entry.content = content
    }

    DisposableEffect(controller, token) {
        controller.register(entry)
        onDispose { controller.unregister(token) }
    }
}

/**
 * 页面根部同 Window 浮层宿主（位于 `hazeSource` 之上、同层兄弟树最顶层）。
 */
@Composable
fun GlassOverlayHost(
    controller: GlassOverlayController,
    modifier: Modifier = Modifier,
) {
    val entries = controller.entries
    if (entries.isEmpty()) return

    val hasInteractive = entries.any { it.interceptPointer }
    BackHandler(enabled = hasInteractive) {
        val top = entries.lastOrNull { it.interceptPointer } ?: return@BackHandler
        if (top.dismissible) {
            top.onDismiss()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        entries.forEach { entry ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { isTraversalGroup = true },
            ) {
                // 全屏拦截指针层（防点击/滑动穿透到底层列表与底栏；退场期自动释放）
                if (entry.interceptPointer || entry.scrimAlpha > 0.001f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = entry.scrimAlpha))
                            .then(
                                if (entry.interceptPointer) {
                                    Modifier.pointerInput(entry.id, entry.dismissible) {
                                        detectTapGestures {
                                            if (entry.dismissible) {
                                                entry.onDismiss()
                                            }
                                        }
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
                entry.content(this)
            }
        }
    }
}
