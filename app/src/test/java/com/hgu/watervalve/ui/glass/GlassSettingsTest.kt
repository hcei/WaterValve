package com.hgu.watervalve.ui.glass

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [resolveGlassRenderTier] 确定性渲染降级决策矩阵单元测试：
 * 覆盖 API 26–36 全部关键阶梯及 simplified / systemBlurDisabled / thermalThrottled 全布尔组合。
 */
class GlassSettingsTest {

    @Test
    fun `api below 31 always falls back to HighContrastFallback regardless of flags`() {
        val sdks = listOf(26, 28, 29, 30)
        for (sdk in sdks) {
            for (simplified in listOf(false, true)) {
                for (sysBlurDisabled in listOf(false, true)) {
                    for (thermal in listOf(false, true)) {
                        assertEquals(
                            "sdk=$sdk simplified=$simplified sysBlurDisabled=$sysBlurDisabled thermal=$thermal",
                            GlassRenderTier.HighContrastFallback,
                            resolveGlassRenderTier(sdk, simplified, sysBlurDisabled, thermal),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `systemBlurDisabled always falls back to HighContrastFallback even on API 33 plus`() {
        for (sdk in listOf(31, 32, 33, 34, 35, 36)) {
            for (simplified in listOf(false, true)) {
                for (thermal in listOf(false, true)) {
                    assertEquals(
                        "sdk=$sdk simplified=$simplified thermal=$thermal",
                        GlassRenderTier.HighContrastFallback,
                        resolveGlassRenderTier(
                            sdkInt = sdk,
                            simplified = simplified,
                            systemBlurDisabled = true,
                            thermalThrottled = thermal,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun `api 31 and 32 with blur enabled resolve to BackdropBlur`() {
        for (sdk in listOf(31, 32)) {
            for (simplified in listOf(false, true)) {
                for (thermal in listOf(false, true)) {
                    assertEquals(
                        "sdk=$sdk simplified=$simplified thermal=$thermal",
                        GlassRenderTier.BackdropBlur,
                        resolveGlassRenderTier(
                            sdkInt = sdk,
                            simplified = simplified,
                            systemBlurDisabled = false,
                            thermalThrottled = thermal,
                        ),
                    )
                }
            }
        }
    }

    @Test
    fun `api 33 plus resolves FullAgsl only when simplified, systemBlurDisabled, thermalThrottled are all false`() {
        for (sdk in listOf(33, 34, 35, 36)) {
            assertEquals(
                GlassRenderTier.FullAgsl,
                resolveGlassRenderTier(
                    sdkInt = sdk,
                    simplified = false,
                    systemBlurDisabled = false,
                    thermalThrottled = false,
                ),
            )
            assertEquals(
                GlassRenderTier.BackdropBlur,
                resolveGlassRenderTier(
                    sdkInt = sdk,
                    simplified = true,
                    systemBlurDisabled = false,
                    thermalThrottled = false,
                ),
            )
            assertEquals(
                GlassRenderTier.BackdropBlur,
                resolveGlassRenderTier(
                    sdkInt = sdk,
                    simplified = false,
                    systemBlurDisabled = false,
                    thermalThrottled = true,
                ),
            )
            assertEquals(
                GlassRenderTier.BackdropBlur,
                resolveGlassRenderTier(
                    sdkInt = sdk,
                    simplified = true,
                    systemBlurDisabled = false,
                    thermalThrottled = true,
                ),
            )
        }
    }

    @Test
    fun `exhaustive 144 combinations match precedence rule`() {
        val sdks = listOf(26, 29, 30, 31, 32, 33, 34, 35, 36)
        val bools = listOf(false, true)

        for (sdk in sdks) {
            for (simplified in bools) {
                for (sysDisabled in bools) {
                    for (thermal in bools) {
                        val expected = when {
                            sdk < 31 || sysDisabled -> GlassRenderTier.HighContrastFallback
                            simplified || sdk < 33 || thermal -> GlassRenderTier.BackdropBlur
                            else -> GlassRenderTier.FullAgsl
                        }
                        assertEquals(
                            expected,
                            resolveGlassRenderTier(sdk, simplified, sysDisabled, thermal),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `tab bar tuning defaults match solidified real-device parameters`() {
        TabBarGlassTuning.resetToDefaults()
        try {
            assertEquals(11.02f, TabBarGlassTuning.refractionDp, 1e-4f)
            assertEquals(2.37f, TabBarGlassTuning.dispersionDp, 1e-4f)
            assertEquals(16.46f, TabBarGlassTuning.bevelWidthDp, 1e-4f)
            assertEquals(1.03f, TabBarGlassTuning.centerZoom, 1e-4f)
            assertEquals(1.21f, TabBarGlassTuning.liftScaleX, 1e-4f)
            assertEquals(1.34f, TabBarGlassTuning.liftScaleY, 1e-4f)
            assertEquals(1.06f, TabBarGlassTuning.barLiftScale, 1e-4f)
            assertEquals(0.83f, TabBarGlassTuning.barBlurDp, 1e-4f)
            assertEquals(0.06f, TabBarGlassTuning.barTintAlpha, 1e-4f)
            assertEquals(0.084f, TabBarGlassTuning.pillAlpha, 1e-4f)
            assertEquals(0.14f, TabBarGlassTuning.lensTintAlpha, 1e-4f)
            assertEquals(0.70f, TabBarGlassTuning.slideDamping, 1e-4f)
            assertEquals(245f, TabBarGlassTuning.slideStiffness, 1e-4f)
            assertEquals(0.26f, TabBarGlassTuning.squashStrength, 1e-4f)
        } finally {
            TabBarGlassTuning.resetToDefaults()
        }
    }

    @Test
    fun `tab bar tuning serialize restore and clamp safely`() {
        TabBarGlassTuning.resetToDefaults()
        try {
            TabBarGlassTuning.refractionDp = 14.5f
            TabBarGlassTuning.barLiftScale = 1.08f
            TabBarGlassTuning.pillAlpha = 0.075f
            val saved = TabBarGlassTuning.serialize()

            TabBarGlassTuning.resetToDefaults()
            assertEquals(11.02f, TabBarGlassTuning.refractionDp, 1e-4f)

            TabBarGlassTuning.restoreFromSerialized(saved)
            assertEquals(14.5f, TabBarGlassTuning.refractionDp, 1e-4f)
            assertEquals(1.08f, TabBarGlassTuning.barLiftScale, 1e-4f)
            assertEquals(0.075f, TabBarGlassTuning.pillAlpha, 1e-4f)

            // 越界钳制与非法字段回落默认值
            TabBarGlassTuning.restoreFromSerialized("refractionDp=999;barBlurDp=-5;barLiftScale=abc;")
            assertEquals(28f, TabBarGlassTuning.refractionDp, 1e-4f)
            assertEquals(0f, TabBarGlassTuning.barBlurDp, 1e-4f)
            assertEquals(1.06f, TabBarGlassTuning.barLiftScale, 1e-4f)

            assertEquals(TabBarGlassTuning.defaultSerialized(), TabBarGlassTuning.canonicalize(""))
            assertEquals(TabBarGlassTuning.defaultSerialized(), TabBarGlassTuning.canonicalize(null))
        } finally {
            TabBarGlassTuning.resetToDefaults()
        }
    }

    @Test
    fun `menu glass tuning defaults match solidified real-device parameters`() {
        MenuGlassTuning.resetToDefaults()
        try {
            assertEquals(387f, MenuGlassTuning.openStiffness, 1e-4f)
            assertEquals(1.07f, MenuGlassTuning.openDampingRatio, 1e-4f)
            assertEquals(269f, MenuGlassTuning.closeStiffness, 1e-4f)
            assertEquals(1.01f, MenuGlassTuning.closeDampingRatio, 1e-4f)
            assertEquals(0.26f, MenuGlassTuning.squeezeStrength, 1e-4f)
            assertEquals(1.04f, MenuGlassTuning.dropletDropFactor, 1e-4f)
            assertEquals(15.44f, MenuGlassTuning.dropletSwingDeg, 1e-4f)
            assertEquals(0.53f, MenuGlassTuning.horizontalThrow, 1e-4f)
            assertEquals(6.09f, MenuGlassTuning.contentBlurDp, 1e-4f)
            assertEquals(11.48f, MenuGlassTuning.pressLiftDp, 1e-4f)
            assertEquals(9.66f, MenuGlassTuning.rubberPullDp, 1e-4f)
            assertEquals(7.49f, MenuGlassTuning.menuBlurDp, 1e-4f)
            assertEquals(0.25f, MenuGlassTuning.menuTintAlpha, 1e-4f)
        } finally {
            MenuGlassTuning.resetToDefaults()
        }
    }

    @Test
    fun `menu glass tuning serialize restore and clamp safely`() {
        MenuGlassTuning.resetToDefaults()
        try {
            MenuGlassTuning.openStiffness = 740f
            MenuGlassTuning.dropletSwingDeg = 15.5f
            MenuGlassTuning.menuBlurDp = 16.0f
            val saved = MenuGlassTuning.serialize()

            MenuGlassTuning.resetToDefaults()
            assertEquals(387f, MenuGlassTuning.openStiffness, 1e-4f)

            MenuGlassTuning.restoreFromSerialized(saved)
            assertEquals(740f, MenuGlassTuning.openStiffness, 1e-4f)
            assertEquals(15.5f, MenuGlassTuning.dropletSwingDeg, 1e-4f)
            assertEquals(16.0f, MenuGlassTuning.menuBlurDp, 1e-4f)

            // 越界钳制、非法值回落与 menu. 前缀兼容
            MenuGlassTuning.restoreFromSerialized("menu.openStiffness=9999;closeDampingRatio=0.1;menuTintAlpha=bad;")
            assertEquals(1000f, MenuGlassTuning.openStiffness, 1e-4f)
            assertEquals(0.45f, MenuGlassTuning.closeDampingRatio, 1e-4f)
            assertEquals(0.25f, MenuGlassTuning.menuTintAlpha, 1e-4f)

            assertEquals(MenuGlassTuning.defaultSerialized(), MenuGlassTuning.canonicalize(""))
            assertEquals(MenuGlassTuning.defaultSerialized(), MenuGlassTuning.canonicalize(null))
        } finally {
            MenuGlassTuning.resetToDefaults()
        }
    }

    @Test
    fun `menu morph geometry follows Glisse squeeze swing settle and leaving curves`() {
        val start = evaluateMenuMorphGeometry(
            progress = 0f,
            isLeaving = false,
            anchorW = 120f,
            anchorH = 120f,
            menuW = 600f,
            menuH = 420f,
            cornerRadiusPx = 60f,
            alignEnd = true,
            openUp = false,
            contentBlurMaxPx = 18f,
            glyphBlurMaxPx = 15f,
        )
        assertFalse(start.settled)
        assertEquals(0f, start.surfaceAlpha, 1e-4f)
        assertEquals(1f, start.anchorButtonAlpha, 1e-4f)
        assertEquals(1f, start.glyphAlpha, 1e-4f)
        assertEquals(0f, start.contentAlpha, 1e-4f)
        assertEquals(120f, start.dropWidth, 1e-3f)

        // l = 0.2：处于蓄力收束与摇摆阶段，水滴宽小于原按钮宽、有正倾角且上下圆角不对称
        val midSqueeze = evaluateMenuMorphGeometry(
            progress = 0.20f,
            isLeaving = false,
            anchorW = 120f,
            anchorH = 120f,
            menuW = 600f,
            menuH = 420f,
            cornerRadiusPx = 60f,
            alignEnd = true,
            openUp = false,
            contentBlurMaxPx = 18f,
            glyphBlurMaxPx = 15f,
        )
        assertTrue("蓄力期水滴应向内收束", midSqueeze.dropWidth < 120f)
        assertTrue("展开中应产生倾角摇摆", midSqueeze.rotationDeg > 1f)
        assertTrue("向下展开时顶部梨形 Y 半径应大于底部", midSqueeze.radiusTopY > midSqueeze.radiusBottomY)

        // l = 1.0：稳态完全对齐目标菜单尺寸，无倾角、无内容模糊
        val settled = evaluateMenuMorphGeometry(
            progress = 1f,
            isLeaving = false,
            anchorW = 120f,
            anchorH = 120f,
            menuW = 600f,
            menuH = 420f,
            cornerRadiusPx = 60f,
            alignEnd = true,
            openUp = false,
            contentBlurMaxPx = 18f,
            glyphBlurMaxPx = 15f,
        )
        assertTrue(settled.settled)
        assertEquals(600f, settled.dropWidth, 1e-3f)
        assertEquals(420f, settled.dropHeight, 1e-3f)
        assertEquals(0f, settled.dropLeft, 1e-3f)
        assertEquals(0f, settled.dropTop, 1e-3f)
        assertEquals(0f, settled.rotationDeg, 1e-4f)
        assertEquals(1f, settled.contentAlpha, 1e-4f)
        assertEquals(0f, settled.contentBlurPx, 1e-4f)

        // 退场阶段 l = 0.50：文字应已优先归零隐去，避免收拢压扁内容
        val leavingMid = evaluateMenuMorphGeometry(
            progress = 0.50f,
            isLeaving = true,
            anchorW = 120f,
            anchorH = 120f,
            menuW = 600f,
            menuH = 420f,
            cornerRadiusPx = 60f,
            alignEnd = true,
            openUp = false,
        )
        assertFalse(leavingMid.settled)
        assertEquals(0f, leavingMid.contentAlpha, 1e-4f)

        // 橡胶拖拽偏移对称且严格有界
        val pullPos = evaluateMenuRubberPull(500f, 21f)
        val pullNeg = evaluateMenuRubberPull(-500f, 21f)
        assertTrue(pullPos in 0f..21f)
        assertEquals(-pullPos, pullNeg, 1e-4f)
        assertEquals(0f, evaluateMenuRubberPull(0f, 21f), 1e-4f)
    }

    @Test
    fun `transition glass tuning defaults serialize restore and clamp safely`() {
        TransitionGlassTuning.resetToDefaults()
        try {
            assertEquals(293f, TransitionGlassTuning.openStiffness, 1e-4f)
            assertEquals(1.09f, TransitionGlassTuning.openDampingRatio, 1e-4f)
            assertEquals(277f, TransitionGlassTuning.closeStiffness, 1e-4f)
            assertEquals(1.17f, TransitionGlassTuning.closeDampingRatio, 1e-4f)
            assertEquals(0.85f, TransitionGlassTuning.backdropScale, 1e-4f)
            assertEquals(0.25f, TransitionGlassTuning.backdropDimAlpha, 1e-4f)
            assertEquals(10.4f, TransitionGlassTuning.backdropBlurDp, 1e-4f)
            assertEquals(0.15f, TransitionGlassTuning.contentFadeStart, 1e-4f)
            assertEquals(79f, TransitionGlassTuning.dragDismissThresholdDp, 1e-4f)

            TransitionGlassTuning.openStiffness = 540f
            TransitionGlassTuning.backdropScale = 0.91f
            TransitionGlassTuning.backdropBlurDp = 16f
            TransitionGlassTuning.dragDismissThresholdDp = 140f
            val saved = TransitionGlassTuning.serialize()

            TransitionGlassTuning.resetToDefaults()
            assertEquals(293f, TransitionGlassTuning.openStiffness, 1e-4f)
            assertEquals(10.4f, TransitionGlassTuning.backdropBlurDp, 1e-4f)

            TransitionGlassTuning.restoreFromSerialized(saved)
            assertEquals(540f, TransitionGlassTuning.openStiffness, 1e-4f)
            assertEquals(0.91f, TransitionGlassTuning.backdropScale, 1e-4f)
            assertEquals(16f, TransitionGlassTuning.backdropBlurDp, 1e-4f)
            assertEquals(140f, TransitionGlassTuning.dragDismissThresholdDp, 1e-4f)

            // 越界钳制与 transition. 前缀兼容
            TransitionGlassTuning.restoreFromSerialized(
                "transition.openStiffness=9999;openDampingRatio=0.2;backdropScale=0.1;backdropBlurDp=99;dragDismissThresholdDp=bad;",
            )
            assertEquals(900f, TransitionGlassTuning.openStiffness, 1e-4f)
            assertEquals(0.70f, TransitionGlassTuning.openDampingRatio, 1e-4f)
            assertEquals(0.85f, TransitionGlassTuning.backdropScale, 1e-4f)
            assertEquals(24f, TransitionGlassTuning.backdropBlurDp, 1e-4f)
            assertEquals(79f, TransitionGlassTuning.dragDismissThresholdDp, 1e-4f)

            assertEquals(TransitionGlassTuning.defaultSerialized(), TransitionGlassTuning.canonicalize(""))
            assertEquals(TransitionGlassTuning.defaultSerialized(), TransitionGlassTuning.canonicalize(null))
        } finally {
            TransitionGlassTuning.resetToDefaults()
        }
    }

    @Test
    fun `container morph geometry interpolates anchor to fullscreen and supports drag dismiss`() {
        val anchor = androidx.compose.ui.geometry.Rect(left = 48f, top = 400f, right = 1032f, bottom = 610f)
        val atStart = evaluateContainerMorphGeometry(
            progress = 0f,
            isClosing = false,
            sourceRect = anchor,
            containerWidth = 1080f,
            containerHeight = 2400f,
            sourceCornerRadiusPx = 72f,
        )
        assertFalse(atStart.settledExpanded)
        assertEquals(48f, atStart.left, 1e-3f)
        assertEquals(400f, atStart.top, 1e-3f)
        assertEquals(984f, atStart.width, 1e-3f)
        assertEquals(210f, atStart.height, 1e-3f)
        assertEquals(72f, atStart.cornerRadiusPx, 1e-3f)
        assertEquals(0f, atStart.contentAlpha, 1e-4f)
        assertEquals(1f, atStart.sourceGhostAlpha, 1e-4f)
        assertEquals(1f, atStart.backdropScale, 1e-4f)
        assertEquals(1f, atStart.shellChromeAlpha, 1e-4f)

        val atFull = evaluateContainerMorphGeometry(
            progress = 1f,
            isClosing = false,
            sourceRect = anchor,
            containerWidth = 1080f,
            containerHeight = 2400f,
            sourceCornerRadiusPx = 72f,
        )
        assertTrue(atFull.settledExpanded)
        assertEquals(0f, atFull.left, 1e-3f)
        assertEquals(0f, atFull.top, 1e-3f)
        assertEquals(1080f, atFull.width, 1e-3f)
        assertEquals(2400f, atFull.height, 1e-3f)
        assertEquals(0f, atFull.cornerRadiusPx, 1e-3f)
        assertEquals(1f, atFull.contentAlpha, 1e-4f)
        assertEquals(0f, atFull.sourceGhostAlpha, 1e-4f)
        assertEquals(0.85f, atFull.backdropScale, 1e-4f)
        assertEquals(0f, atFull.shellChromeAlpha, 1e-4f)

        // 跟手下拉时容器圆角恢复、有效进度降低且向下平移
        val dragging = evaluateContainerMorphGeometry(
            progress = 1f,
            isClosing = false,
            sourceRect = anchor,
            containerWidth = 1080f,
            containerHeight = 2400f,
            sourceCornerRadiusPx = 72f,
            dragOffsetY = 240f,
            dragProgress = evaluateDragDismissProgress(240f, 300f),
        )
        assertFalse(dragging.settledExpanded)
        assertTrue(dragging.cornerRadiusPx > 10f)
        assertTrue(dragging.top > 80f)
        assertTrue(dragging.backdropScale > 0.85f)

        // 下拉释放判定（位移超阈值或高速下甩均触发收束）
        assertFalse(shouldDismissOnDragRelease(dragOffsetY = 80f, velocityYPxPerSec = 200f, thresholdPx = 300f))
        assertTrue(shouldDismissOnDragRelease(dragOffsetY = 320f, velocityYPxPerSec = 0f, thresholdPx = 300f))
        assertTrue(shouldDismissOnDragRelease(dragOffsetY = 90f, velocityYPxPerSec = 1400f, thresholdPx = 300f))

        // AppLaunch（对标 ColorOS 相机）与 CardTransform 收束末段像素级融变校验
        val scanBtn = androidx.compose.ui.geometry.Rect(left = 880f, top = 2160f, right = 1034f, bottom = 2314f)
        val appMid = evaluateContainerMorphGeometry(
            progress = 0.5f,
            isClosing = false,
            sourceRect = scanBtn,
            containerWidth = 1080f,
            containerHeight = 2400f,
            sourceCornerRadiusPx = 77f,
            mode = ContainerMorphMode.AppLaunch,
            midScreenCornerRadiusPx = 126f,
        )
        assertTrue("AppLaunch 中段应按宽等比缩小整屏画面", appMid.pageScale in 0.45f..0.70f)
        assertTrue("AppLaunch 中段应保持饱满屏幕大圆角", appMid.cornerRadiusPx >= 120f)
        assertTrue("AppLaunch 中段相机画面应已清晰可见", appMid.pageAlpha >= 0.95f)

        val cardClosingTail = evaluateContainerMorphGeometry(
            progress = 0.08f,
            isClosing = true,
            sourceRect = anchor,
            containerWidth = 1080f,
            containerHeight = 2400f,
            sourceCornerRadiusPx = 72f,
            mode = ContainerMorphMode.CardTransform,
        )
        assertEquals("收束末段 10% 前景开阀页应已完全淡隐", 0f, cardClosingTail.pageAlpha, 1e-4f)
        assertEquals("收束末段 10% 1:1 复刻卡片应已 100% 显形实现零切换感", 1f, cardClosingTail.sourceGhostAlpha, 1e-4f)
    }

    @Test
    fun `modal glass tuning defaults, serialization, prefix parsing, and clamping work`() {
        ModalGlassTuning.resetToDefaults()
        try {
            assertEquals(18.0f, ModalGlassTuning.backdropBlurDp, 1e-4f)
            assertEquals(0.20f, ModalGlassTuning.backdropDimAlpha, 1e-4f)
            assertEquals(0.95f, ModalGlassTuning.backdropScale, 1e-4f)
            assertEquals(28.0f, ModalGlassTuning.panelBlurDp, 1e-4f)
            assertEquals(0.84f, ModalGlassTuning.panelTintAlpha, 1e-4f)
            assertEquals(520f, ModalGlassTuning.openStiffness, 1e-4f)
            assertEquals(0.92f, ModalGlassTuning.openDampingRatio, 1e-4f)

            ModalGlassTuning.backdropBlurDp = 24.5f
            ModalGlassTuning.panelTintAlpha = 0.72f
            ModalGlassTuning.openStiffness = 640f
            val saved = ModalGlassTuning.serialize()

            ModalGlassTuning.resetToDefaults()
            ModalGlassTuning.restoreFromSerialized(saved)
            assertEquals(24.5f, ModalGlassTuning.backdropBlurDp, 1e-4f)
            assertEquals(0.72f, ModalGlassTuning.panelTintAlpha, 1e-4f)
            assertEquals(640f, ModalGlassTuning.openStiffness, 1e-4f)

            // 越界钳制与 modal. 前缀兼容
            ModalGlassTuning.restoreFromSerialized("modal.backdropBlurDp=99;backdropDimAlpha=-1;panelTintAlpha=0.01;openDampingRatio=bad")
            assertEquals(36f, ModalGlassTuning.backdropBlurDp, 1e-4f)
            assertEquals(0f, ModalGlassTuning.backdropDimAlpha, 1e-4f)
            assertEquals(0.20f, ModalGlassTuning.panelTintAlpha, 1e-4f)
            assertEquals(0.92f, ModalGlassTuning.openDampingRatio, 1e-4f)

            assertEquals(ModalGlassTuning.defaultSerialized(), ModalGlassTuning.canonicalize(""))
            assertEquals(ModalGlassTuning.defaultSerialized(), ModalGlassTuning.canonicalize(null))
        } finally {
            ModalGlassTuning.resetToDefaults()
        }
    }

    @Test
    fun `glisse modal motion matches 0_92 scale ramp, 0_6 alpha ramp, overshoot and unmount threshold`() {
        val start = evaluateGlisseModalMotion(0f, isClosing = false)
        assertEquals(0.92f, start.scale, 1e-4f)
        assertEquals(0f, start.cardAlpha, 1e-4f)
        assertEquals(0f, start.backdropProgress, 1e-4f)
        assertFalse(start.shouldUnmount)

        val alphaFull = evaluateGlisseModalMotion(0.6f, isClosing = false)
        assertEquals(1f, alphaFull.cardAlpha, 1e-4f)
        assertEquals(0.968f, alphaFull.scale, 1e-4f)

        val overshoot = evaluateGlisseModalMotion(1.05f, isClosing = false)
        assertTrue(overshoot.scale > 1.0f)
        assertEquals(1f, overshoot.cardAlpha, 1e-4f)
        assertEquals(1f, overshoot.backdropProgress, 1e-4f)

        assertFalse(evaluateGlisseModalMotion(0.03f, isClosing = true).shouldUnmount)
        assertTrue(evaluateGlisseModalMotion(0.015f, isClosing = true).shouldUnmount)
    }

    @Test
    fun `release build hides developer options and skips persisted tuning hydration`() {
        assertFalse(isDeveloperOptionsAvailable(isDebugBuild = false, persistedEnabled = true))
        assertFalse(isDeveloperOptionsAvailable(isDebugBuild = false, persistedEnabled = false))
        assertTrue(isDeveloperOptionsAvailable(isDebugBuild = true, persistedEnabled = true))
        assertFalse(isDeveloperOptionsAvailable(isDebugBuild = true, persistedEnabled = false))
        assertFalse(shouldHydrateGlassTuning(isDebugBuild = false))
        assertTrue(shouldHydrateGlassTuning(isDebugBuild = true))
    }

    @Test
    fun `modal backdrop controller aggregates max progress and updates visibility only on boundary`() {
        val controller = GlassModalBackdropController()
        assertFalse(controller.isVisible)
        assertEquals(0f, controller.progress, 1e-4f)

        val keyA = Any()
        val keyB = Any()
        controller.updateChannel(keyA, 0.35f)
        assertTrue(controller.isVisible)
        assertEquals(0.35f, controller.progress, 1e-4f)

        controller.updateChannel(keyB, 0.90f)
        assertTrue(controller.isVisible)
        assertEquals(0.90f, controller.progress, 1e-4f)

        // 越界钳制与移出通道后回落剩余最大值
        controller.updateChannel(keyB, 1.5f)
        assertEquals(1.0f, controller.progress, 1e-4f)
        controller.clearChannel(keyB)
        assertTrue(controller.isVisible)
        assertEquals(0.35f, controller.progress, 1e-4f)

        controller.clearChannel(keyA)
        assertFalse(controller.isVisible)
        assertEquals(0f, controller.progress, 1e-4f)

        controller.updateChannel(keyA, 0.6f)
        controller.reset()
        assertFalse(controller.isVisible)
        assertEquals(0f, controller.progress, 1e-4f)
    }

    @Test
    fun `squircle shape is immutable value object with structural equality`() {
        val a = SquircleShape(cornerRadius = 24.dp, smoothing = 0.6f)
        val b = SquircleShape(cornerRadius = 24.dp, smoothing = 0.6f)
        val c = SquircleShape(cornerRadius = 20.dp, smoothing = 0.6f)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
    }

    @Test
    fun `all 43 tuning defaults match canonical serialized snapshots and copy prefixes`() {
        assertEquals(
            "refractionDp=11.02;dispersionDp=2.37;bevelWidthDp=16.46;centerZoom=1.03;liftScaleX=1.21;liftScaleY=1.34;barLiftScale=1.06;barBlurDp=0.83;barTintAlpha=0.06;pillAlpha=0.084;lensTintAlpha=0.14;slideDamping=0.70;slideStiffness=245;squashStrength=0.26",
            TabBarGlassTuning.defaultSerialized(),
        )
        assertEquals(
            "openStiffness=387;openDampingRatio=1.07;closeStiffness=269;closeDampingRatio=1.01;squeezeStrength=0.26;dropletDropFactor=1.04;dropletSwingDeg=15.44;horizontalThrow=0.53;contentBlurDp=6.09;pressLiftDp=11.48;rubberPullDp=9.66;menuBlurDp=7.49;menuTintAlpha=0.25",
            MenuGlassTuning.defaultSerialized(),
        )
        assertEquals(
            "openStiffness=293;openDampingRatio=1.09;closeStiffness=277;closeDampingRatio=1.17;backdropScale=0.85;backdropDimAlpha=0.25;backdropBlurDp=10.4;contentFadeStart=0.15;dragDismissThresholdDp=79",
            TransitionGlassTuning.defaultSerialized(),
        )
        assertEquals(
            "backdropBlurDp=18.0;backdropDimAlpha=0.20;backdropScale=0.95;panelBlurDp=28.0;panelTintAlpha=0.84;openStiffness=520;openDampingRatio=0.92",
            ModalGlassTuning.defaultSerialized(),
        )
        assertEquals(43, TabBarGlassTuning.specs.size + MenuGlassTuning.specs.size + TransitionGlassTuning.specs.size + ModalGlassTuning.specs.size)
        assertTrue(TabBarGlassTuning.formatForCopy().startsWith("refractionDp = 11.02"))
        assertTrue(MenuGlassTuning.formatForCopy().startsWith("menu.openStiffness = 387"))
        assertTrue(TransitionGlassTuning.formatForCopy().startsWith("transition.openStiffness = 293"))
        assertTrue(ModalGlassTuning.formatForCopy().startsWith("modal.backdropBlurDp = 18.0"))
    }
}
