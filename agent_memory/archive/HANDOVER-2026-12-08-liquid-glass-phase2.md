# 交接文档 — Liquid Glass UI 重构 Phase 2（接 Phase 1 收官基线）

> **交接日期**：2026-12-08
> **当前分支**：`refactor/liquid-glass-ui`（基于 `master@574228b`，工作区改动**尚未 `git commit` / `git push`**）
> **基线版本号**：`1.1.16-beta` / `versionCode 22`（`app/build.gradle.kts` 未改）
> **一期收官产物**：`app/build/outputs/apk/debug/app-debug.apk`（`46,714,718` 字节，已通过全量单测与构建）
> **主设计文档**：[plan/UI-liquid-glass-refactor.md](plan/UI-liquid-glass-refactor.md)
> **阅读顺序**：本文档 → [AGENTS.md](AGENTS.md) → [agent_memory/context.md](agent_memory/context.md) / [progress.md](agent_memory/progress.md) / [bugs.md](agent_memory/bugs.md) → [plan/UI-liquid-glass-refactor.md](plan/UI-liquid-glass-refactor.md) §5.2 & §6

---

## 0. 三十秒摘要

Liquid Glass（河滴答·冰川水蓝）UI 重构的 **Step 0 + Phase 1 已全部开发完成并验证通过**：
1. 已锁定 `dev.chrisbanes.haze:haze:1.6.10`（Kotlin Metadata `[2,1,0]`，兼容 Kotlin `2.0.21` + Compose BOM `2024.12.01`），并由 [GlassOpticalLayer.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassOpticalLayer.kt) 单点封装。
2. 已完成 `ui_prefs` 独立持久化、`MainActivity` 同步预读、浅/深「冰川水蓝」主题与静态弥散底景、`ui/glass/` 设计系统、`MainShellScreen` 4-Sibling 兄弟拓扑、重构后「我的设备」Tab、无头 `RecordsTabContent` 过渡集成、全屏单手热区 `QrScanScreen`，以及底部 3-Tab 与右下角扫码圆钮的真机精修（常驻 AGSL 液态玻璃底栏 + 同步微放大 + `HorizontalPager` 双向划屏联动 + 版本号 5 连击开发者选项 + 扫码圆钮液态玻璃切换）。
3. **本窗口未改任何 Phase 2 目标文件**（`RecordScreen` 卡片精修、`SettingsTab` 拆分重排、`ValveScreen`、`LoginScreen`、`UpdateDialog` 及 `GlassSheetAndInputs` 均留待 Phase 2），桌面小组件 `widget/` 保持零改动。

**新窗口接手后**：确认是否先在真机（OnePlus Ace 3 / Android 16 / ColorOS 16）跑完一期验收清单（见第 6 节），随后严格按本文第 4 节推进 **Phase 2**，切勿丢失 Phase 1 在过渡设置 Tab 落地的「扫码按钮液态玻璃开关」和「5 连击版本号开发者选项」！

---

## 1. 基线、环境与构建验证

| 项目 | 真实状态 / 值 |
|---|---|
| Git 分支与工作区 | `refactor/liquid-glass-ui`（从 `master@574228b` 切出）；**所有修改均为未暂存工作区变更** |
| 工具链版本（严禁擅自升级） | Kotlin `2.0.21`、Compose BOM `2024.12.01`、`compileSdk 36`、`minSdk 26`、`targetSdk 36`、`Haze 1.6.10` |
| JDK 21 路径 | `C:\Users\ceiii\AppData\Roaming\.minecraft\runtime\java-runtime-delta`（已写入 `.bat` 脚本） |
| Gradle 缓存目录 | `GRADLE_USER_HOME=D:\Android\gradle_home` |
| 仓库排序提醒（`settings.gradle.kts`） | 已将 `google()` / `mavenCentral()` / `gradlePluginPortal()` 置前、阿里云镜像置后兜底（绕过 `maven.aliyun.com` 对 KSP marker `.jar` 的 `502 Bad Gateway` 熔断）。发版/提交前让用户决定是否保留 |
| 一期单测结果（最新） | `.\run_tests_phase2.bat` → **BUILD SUCCESSFUL**，11 个测试类共 **113 条用例，0 失败 0 错误 0 跳过**（含新增 `GlassSettingsTest` 7 条） |
| 一期 APK 构建（最新） | `.\build_phase1.bat` → **BUILD SUCCESSFUL**，产出 `D:\Reasonix\Reasonix_project\WaterValve\app\build\outputs\apk\debug\app-debug.apk`（`46,714,718` 字节） |
| 隔离核查（最新） | `dev.chrisbanes.haze` 全仓仅命中 `GlassOpticalLayer.kt`；`widget/`、`ui/valve/`、`ui/login/`、`ui/update/` `git diff` 均为空 |

> **并发分支协调提醒**：仓库内同时存在已定稿的登录加固方案 [plan/AUTH-native-cas-login-hardening.md](plan/AUTH-native-cas-login-hardening.md)（计划在 `feat/auth-native-cas-hardening` 实施）。推进 Phase 2 第 23 项修改 `LoginScreen.kt` 前，先向用户确认或 `git branch` 核对是否已在并行改动 `LoginScreen.kt`，避免合并冲突或覆盖登录逻辑。

---

## 2. Phase 1 完整交付地图

### 2.1 新建文件（8 个 + 1 单测）
- [ui/glass/GlassTokens.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassTokens.kt)：
  - `GlassMaterial`（`Clear` / `Regular` / `Tinted`）、`GlassRenderTier`（`FullAgsl` / `BackdropBlur` / `HighContrastFallback`）、`GlassSettings`、`resolveGlassRenderTier(...)`、`LocalGlassSettings`、`GlassTokens`（含 `SlideSpring(0.65f, 245f)` 与各圆角/高度阶梯）、`SquircleShape`（按尺寸密度缓存 `Path`）。
  - `TabBarGlassTuning`：14 项实机固化参数 + `Locale.US` 序列化/反序列化/规范化/首次 `hydrateOnce` 防 `onNewIntent` 覆盖未保存预览。
- [ui/glass/GlassShader.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassShader.kt)：
  - `LIQUID_GLASS_AGSL` / `rememberGlassRefractionEffect`（按钮/局部透明层用）；
  - `LIQUID_GLASS_LENS_AGSL` / `rememberTabLensRefractionEffect` / `rememberCapsuleLiquidGlassEffect`（统一支撑滑块水滴、常驻底栏大胶囊与常驻液态玻璃扫码圆钮：全 `dp.toPx()` 参数、陡峭无 `NaN` 弧面 Bevel、3-tap RGB 色散、对角双向镜面高光、Light/Dark 分色、可选 `shadowScale` / `glowIntensity`）。
- [ui/glass/GlassOpticalLayer.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassOpticalLayer.kt)：
  - 全仓**唯一** `import dev.chrisbanes.haze.*` 文件；暴露 `GlassBackdropState`、`rememberGlassHazeState`、`LocalHazeState`、`Modifier.glassHazeSource`、`Modifier.glassBackdropBlur`（钳制 `>= 0.25.dp`）、`GlassSurface`（三层光学解耦）、`GlassTopBarScrim`（顶部渐隐模糊）、`Modifier.glassListCard`（禁用 `hazeEffect`/`RuntimeShader`/`glassPressStretch`）。
- [ui/glass/GlassPhysics.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassPhysics.kt)：
  - `GlassPressState`、`rememberGlassPressState`、`Modifier.glassPressStretch`（`PointerEventPass.Initial` 不消费 down/up，兼容 `clickable`）。
- [ui/glass/GlassOverlayHost.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassOverlayHost.kt)：
  - `GlassOverlayController`、`LocalGlassOverlayController`、`GlassOverlayHost`（同 Window 栈式浮层、指针拦截、`BackHandler` 尊重 `dismissible`、无障碍 `isTraversalGroup = true`）。
- [ui/glass/GlassControls.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassControls.kt)：
  - `GlassButton`、`GlassIconButton`、`GlassLiquidCircleButton`（与底栏同款常驻液态玻璃圆钮）、`GlassFloatingTabBar`（常驻液态玻璃底座 + 离屏 `GraphicsLayer` AGSL 凸透镜 + `barLiftScale` 底栏同步放大 + 双向划屏联动 + 速度果冻形变 + 越界橡皮筋）、`GlassSegmentedControl`、`GlassDropdownMenu`、`GlassDialog`、`GlassSwapText`。
- [ui/theme/GlacierBackground.kt](app/src/main/java/com/hgu/watervalve/ui/theme/GlacierBackground.kt)：`GlacierAmbientBackground`（3 处静态光晕 + 96×96 静态蓝噪点消色带）。
- [ui/home/MainShellScreen.kt](app/src/main/java/com/hgu/watervalve/ui/home/MainShellScreen.kt)：4-Sibling 兄弟拓扑主壳层（`HorizontalPager` 3-Tab + 顶栏 `AnimatedContent` 标题 + 底部 3-Tab / 动态切换扫码圆钮 + IME 自动隐藏 + 同 Window 弹窗与 `UpdateDialog` 唯一挂载 + 全屏 `QrScanScreen`）。
- [app/src/test/java/com/hgu/watervalve/ui/glass/GlassSettingsTest.kt](app/src/test/java/com/hgu/watervalve/ui/glass/GlassSettingsTest.kt)：7 个纯 JVM 单测。

### 2.2 修改文件（13 个源码/配置，外加记忆与 `.gitignore`）
- `gradle/libs.versions.toml`、`app/build.gradle.kts`、`settings.gradle.kts`
- `data/local/datastore/SessionManager.kt`：独立 `uiPrefsStore`（`ui_prefs`），含 4 个 key（退登 `clearAll()` 不清理）及 `@Volatile cached*` 冷启同步缓存：
  - `SIMPLIFIED_GLASS`（默认 `false`）
  - `DEVELOPER_OPTIONS_ENABLED`（默认 `false`，5 连击版本号解锁）
  - `SCAN_BUTTON_LIQUID_GLASS`（默认 `false`，即默认冰川蓝）
  - `TAB_BAR_TUNING`（默认 `""` → 回落 14 项固化参数）
- `MainActivity.kt`：抽取 `renderContent` / `MainAppContent` 兼容 `onCreate` & `onNewIntent`；`runBlocking` 同步预读登录态及 4 项 UI 偏好并调用 `TabBarGlassTuning.hydrateOnce(...)`。
- `ui/theme/Color.kt`、`ui/theme/Theme.kt`：冰川水蓝浅/深双色板（保留兼容旧 M3 token）、关闭默认 `dynamicColor`、`LifecycleResumeEffect` 实时采集系统 `reduceMotion` / `systemBlurDisabled` / `thermalThrottled` 并注入 `LocalGlacierColors` / `LocalGlassSettings`。
- `ui/home/HomeViewModel.kt`：暴露 `simplifiedGlass`、`developerOptionsEnabled`、`scanButtonLiquidGlass`、`savedTabBarTuning` 及写方法。
- `ui/home/HomeScreen.kt`：`HomeScreen(...)` 委托 `MainShellScreen`；精修 `DevicesTabContent` / `DeviceCard` / `EmptyState` / `RenameGlassDialog`；提供 `SettingsTabTransitionContent`（过渡设置页：简化玻璃、扫码按钮液态玻璃、版本号 5 连击解锁 `DeveloperOptionsCard` 含 14 项滑块 + 「保存参数 / 还原上次 / 重置默认 / 复制参数 / 关闭开发者选项」、流体云开关/诊断、帮助与反馈、退出登录）。
- `ui/record/RecordScreen.kt`：抽离无头 `RecordsTabContent`（卡片样式暂保留原 M3，Phase 2 精修），保留 `RecordScreen(onBack)`。
- `ui/navigation/AppNavigation.kt`：`HomeRoute` 移除 `onRecordsClick`，保留 `RecordRoute`。
- `data/camera/QrCodeScanner.kt`、`ui/home/QrScanScreen.kt`：隔离 `scanHazeState`、授权后渲染 `COMPATIBLE` TextureView、首帧 `STREAMING` 淡出、`ScanOverlay` 居中镂空微上移、手电筒重绑同步与单手拇指热区下沉。

---

## 3. 已固化参数与关键架构红线

### 3.1 `TabBarGlassTuning` 14 项固化默认值
```kotlin
refractionDp   = 11.02f
dispersionDp   = 2.37f
bevelWidthDp   = 16.46f
centerZoom     = 1.03f
liftScaleX     = 1.21f
liftScaleY     = 1.34f
barLiftScale   = 1.04f   // 滑块抬起时底栏胶囊同步放大幅度
barBlurDp      = 5.05f
barTintAlpha   = 0.25f
pillAlpha      = 0.030f
lensTintAlpha  = 0.20f
slideDamping   = 0.65f
slideStiffness = 245f
squashStrength = 0.18f
```

### 3.2 绝对不可违背的红线
1. **Haze 单点隔离**：`dev.chrisbanes.haze.*` 只准出现在 `GlassOpticalLayer.kt`，业务/Phase 2 页面禁止直接 import。
2. **禁止自采样与嵌套模糊**：所有位于 `glassHazeSource` 子树内部或 `GlassDialog` / `GlassOverlayHost` 内部的子控件（如设置页按钮、弹窗按钮、空状态按钮、Sheet 内按钮）**必须**传 `useBackdropBlur = false`。
3. **WebView 禁挂 `hazeSource`**：`ValveScreen.kt`（`UwcWebView`）与 `LoginScreen.kt`（`CasWebView`）**严禁**对 `AndroidView(WebView)` 挂 `Modifier.glassHazeSource`（Phase 2 顶栏/状态卡只背景垫 `GlacierAmbientBackground` 并使用轻量 `GlassSurface(..., useBackdropBlur = false)` 或独立轻背景 `hazeState`）。
4. **列表性能红线**：`RecordCard` 与 `DeviceCard` 同理，只用 `Modifier.glassListCard()`，严禁逐项挂 `hazeEffect`、`RuntimeShader` 或 `glassPressStretch`。
5. **常驻 AGSL 顺序与钳制**：用 `LiquidGlassCapsuleBackdrop` 即可；切勿破坏 `shadow(clip=false)` → `onSizeChanged` → `clip(CircleShape)` → `graphicsLayer(renderEffect)` → `glassBackdropBlur` 顺序；`blurRadius` 不可低于 `0.25.dp`。
6. **禁止改动 `widget/`、Chrome UA、`uwc_webapp/` vs `uwc_web_app/`、FluidCloud 四要件，禁止擅自升级 Kotlin/Compose BOM、改版本号或 `git commit`/`push`**。

---

## 4. Phase 2 精确实施清单（对照 `plan/UI-liquid-glass-refactor.md` §5.2）

### Task 19 — `[NEW]` `ui/glass/GlassSheetAndInputs.kt`
- `GlassSheet`：挂载至 `GlassOverlayHost`（注意使用 `GlassOverlayHost` 时避免底部 Sheet 被父级裁剪，左右留白 `10dp`、`SheetRadius = 26.dp`、`SquircleShape`、抓手条、内部交互按钮 `useBackdropBlur = false`）。
- `GlassSwitch`：冰川水蓝轨道 + 按住/拖动滑块转 `Clear` 级胶囊高光拉伸反馈（注意放在 `SettingsTab` 的 `glassHazeSource` 内时背景切勿自采样 `shellHazeState`，建议纯矢量/`GraphicsLayer` 或 `useBackdropBlur = false` 实现光感与弹簧手感）。
- `GlassAccordion`：`TileRadius = 18.dp`、`10dp` 间距平滑折叠面板。
- `GlassProgressBar`：基于 M3 `LinearProgressIndicator` 做胶囊裁剪与水蓝渐变着色，显式支持 `progress < 0f` 不确定态动效（用于 `UpdateDialog` 与 `LoginScreen`），不堆叠 Shader。

### Task 20 — `[MODIFY]` `ui/record/RecordScreen.kt`
- 精修 `RecordsTabContent`：`RecordCard` 升级为 `glassListCard()`（`ListCardRadius = 24.dp`，禁用 `glassPressStretch`）+ 成功绿（`glacier.success`）/ 失败红（`glacier.destructive`）玻璃状态微章；空状态配水滴玻璃徽标。
- 保留 `RecordScreen(onBack)` 独立路由壳并将其清空确认窗也升级或复用 `GlassDialog`。

### Task 21 — `[NEW]` `ui/home/SettingsTab.kt`（⚠️ 必读保留项）
- 按 Apple 设置风格用 6 组玻璃卡（`glassListCard()`）替换 `HomeScreen.kt` 中的过渡 `SettingsTabTransitionContent`（并在 `MainShellScreen.kt` 切换引用，同时清理 `HomeScreen.kt` 中抽走后的死代码，注意 `formatTime` 供 `DeviceCard` 继续使用不要误删！）：
  1. **显示与体验**：
     - 「简化玻璃效果」`GlassSwitch`（`viewModel.simplifiedGlass` / `setSimplifiedGlass`）
     - **【必须完整保留 Phase 1 成果】**「扫码按钮液态玻璃」`GlassSwitch`（`viewModel.scanButtonLiquidGlass` / `setScanButtonLiquidGlass`）
  2. **功能与通知**：「自动检测更新」`GlassSwitch`、「流体云通知」`GlassSwitch`、「流体云诊断」入口（`GlassDialog`）
  3. **使用帮助**：`GlassAccordion` 折叠展示 7 条使用指南
  4. **版本与更新**：
     - 当前版本 + `GlassButton(..., useBackdropBlur = false)`「检查更新」+ `GlassSwapText` 即时反馈（显式补全 `UpdateUiState.Checking` / `AlreadyLatest` / `Error` 展示）
     - **【必须完整保留 Phase 1 成果】**「当前版本：v…」区域 **5 连击解锁 `developerOptionsEnabled`（2s 超时、3–4 次 Toast 倒数、防 Toast 堆积）**，解锁后展示完整 **`DeveloperOptionsCard`**（14 项滑块 + 「保存参数 / 还原上次 / 重置默认 / 复制参数 / 关闭开发者选项」 + 未保存修改提示，全部 `GlassButton` 必须 `useBackdropBlur = false`）
  5. **开发者与反馈**：圆角玻璃卡展示 `R.drawable.wechat_qr` + 邮箱（可配一键复制 `android.content.ClipboardManager`）
  6. **账号安全**：仅 `onLogoutClick != null` 时渲染底部 `Destructive` `GlassButton(..., useBackdropBlur = false)`「退出登录」
- 同步提供 `OnboardingGlassSheet`（`GlassSheet`），替换 `MainShellScreen.kt` 中的一期欢迎 `GlassDialog`。

### Task 22 — `[MODIFY]` `ui/valve/ValveScreen.kt`
- **严禁**对 `UwcWebView` 挂 `hazeSource`。
- 紧凑 `44–48dp` 占位冰川玻璃顶栏（背衬 `GlacierAmbientBackground` 或柔和半透明底条，不遮挡学校 SPA 页面）。
- `StatusOverlay` **上移至顶部安全区下方 `8dp` 处**（左右留 `56dp` 避开返回钮，绝不遮挡网页底部开阀按钮），使用 `ToastRadius (22.dp)` 玻璃胶囊 + `GlassSwapText`，并按 `ValveUiState` 精确区分 Loading 转圈 / Success 绿勾 / Error 红叹号；美化 `h5CallLog` 调试浮窗。

### Task 23 — `[MODIFY]` `ui/login/LoginScreen.kt`
- 先核查并发分支 `feat/auth-native-cas-hardening` 状态后再改。
- **严禁**对 `CasWebView` 挂 `hazeSource`；紧凑占位冰川顶栏；`AuthenticatingOverlay` 改为柔和冰川半透底罩 + 居中玻璃认证卡（水滴徽标 + `GlassSwapText` 3 步文案 + `GlassProgressBar`）；失败弹窗改用 `GlassDialog`。

### Task 24 — `[MODIFY]` `ui/update/UpdateDialog.kt`
- 6 种更新弹窗状态统一收敛至同 Window `GlassDialog`（`ForcedUpdateDialog` 与 `DownloadingDialog` 显式传 `dismissible = false` 拦截返回键）+ `GlassProgressBar`（支持未知进度 `progress < 0f`）+ 去除标题 emoji 前缀改精致图标徽章 + 次按钮 `Regular`/主按钮 `Tinted`（弹窗内全加 `useBackdropBlur = false`）。

### Task 25 — 记忆同步与收尾验收
- 运行 `.\run_tests_phase2.bat`（0 失败 0 跳过）与 `.\build_phase1.bat`。
- 按 `plan/UI-liquid-glass-refactor.md` §6.2–§6.3 进行真机 `gfxinfo` 与 Phase 2 全量验收。
- 更新 `agent_memory/context.md`、`agent_memory/progress.md`、`agent_memory/bugs.md`。

---

## 5. Phase 1 真机验收 Checklist（安装当前 APK 验证）

APK 路径：`D:\Reasonix\Reasonix_project\WaterValve\app\build\outputs\apk\debug\app-debug.apk`（`46,714,718` 字节）

- [ ] **常驻液态玻璃底栏 & 同步放大**：列表/设置滚动经过底栏胶囊上下缘与左右圆弧时可见边缘折射与轻微色散；按住或拖动滑块时，水滴向上下溢出膨胀且整个底栏同步按 `barLiftScale (1.04x)` Q 弹放大，右侧扫码圆钮不遮挡底栏。
- [ ] **双向滑屏翻页联动**：左右拖动内容区能在「设备 / 记录 / 设置」间顺滑翻页并实时带动底栏水滴抬起跟随与果冻形变；点击或拖动底栏滑块时内容区同步跟手翻页/弹簧滑过中间页，且在长按收藏设备排序时误触不了横滑翻页。
- [ ] **扫码圆钮样式切换**：默认呈冰川蓝；在「设置 → 显示与体验」开启「扫码按钮液态玻璃」后，右下角 56dp 圆钮立刻切换为与底栏一致的透明液态玻璃+实心深色图标，冷重启后偏好保留、退登不丢失。
- [ ] **5 连击开发者选项 & 独立保存**：连续点击「设置 → 当前版本：v1.1.16-beta」5 次解锁开发者选项；拖滑块可实时预览效果，**不点「保存参数」直接强杀重进**应恢复上次保存值；点击「保存参数」后重进保持新值；「还原上次 / 重置默认 / 复制参数 / 关闭开发者选项」均正常。
- [ ] **120Hz `gfxinfo` 基线**：OnePlus Ace 3 连 adb 后滚动列表及反复横滑 3-Tab，执行 `adb shell dumpsys gfxinfo com.hgu.watervalve framestats`，目标 95th `< 8.3ms`、Janky `< 1%`、静止零重绘。
- [ ] **一期基础项**：主题浅/深切换无色带；`GlassDropdownMenu` / 重命名 `GlassDialog` + IME 隐藏底栏；全屏扫码页授权无黑屏、首帧无黑闪、单手拇指热区与手电筒重绑正常；Widget `onNewIntent` 启动正常。

---

## 6. 新窗口开场 Prompt（直接复制使用）

```text
请先阅读 `HANDOVER-2026-12-08-liquid-glass-phase2.md`、`AGENTS.md`、`agent_memory/context.md`、`agent_memory/progress.md`、`agent_memory/bugs.md` 以及 `plan/UI-liquid-glass-refactor.md` 第 5.2 节与第 6 节。

当前工作区位于分支 `refactor/liquid-glass-ui`（Phase 1 已全部开发完成并通过 113 条单测与 Debug 构建，工作区暂未 commit；另外先用 `git branch` 检查登录加固分支是否涉及 `LoginScreen.kt` 并发修改）。
请严格按计划推进 **Phase 2（`ui/glass/GlassSheetAndInputs.kt` → `RecordScreen.kt` → 新建 `SettingsTab.kt` 替换 `HomeScreen.kt` 的 `SettingsTabTransitionContent` → `ValveScreen.kt` → `LoginScreen.kt` → `UpdateDialog.kt`）**，注意完整保留 Phase 1 已落地的「扫码按钮液态玻璃开关」和「5 连击版本号解锁开发者选项（14 项调参与独立保存）」功能；严禁改动 `widget/`、严禁直接 import `dev.chrisbanes.haze.*`、严禁对 WebView 挂 `hazeSource`、弹窗/卡片子树内按钮显式 `useBackdropBlur = false`。完成后运行 `.\run_tests_phase2.bat` 与 `.\build_phase1.bat` 验证并更新记忆文档。
```
