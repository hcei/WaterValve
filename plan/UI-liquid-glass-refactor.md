# WaterValve（河滴答@一键开阀器）Apple Liquid Glass UI 重构实施计划

> **状态**：已定稿（EGM Round 1 审议修订完成，供新窗口直接执行）  
> **基线提交**：`master@574228b`（`v1.1.16-beta` / `versionCode 22`）  
> **目标分支**：`refactor/liquid-glass-ui`（从 `master@574228b` 切出）  
> **适用范围**：应用内主流程 6 处界面（`HomeScreen`、`QrScanScreen`、`ValveScreen`、`RecordScreen`、`LoginScreen`、`UpdateDialog`）；**严禁改动** `widget/` 下的配置页、添加引导页与桌面 Glance 小组件。

---

## 新窗口快速启动指南

1. **前置核查**：先读取 `AGENTS.md` 及 `agent_memory/context.md`、`progress.md`、`bugs.md`。
2. **分支切换**：从 `master@574228b` 创建并切换分支 `git checkout -b refactor/liquid-glass-ui`（主工作区如需并发，按 `AGENTS.md` 使用独立 worktree）。
3. **执行顺序**：严格按 **Step 0（Haze 依赖编译冒烟校验）→ Phase 1（基座 + 主题 + 主壳层/设备页/全屏扫码页 + 无头过渡 Tab）→ 真机调优（手感/光学/120Hz）→ Phase 2（二期组件 + 剩余页面全量精修）** 推进。
4. **验证基线**：每期收尾运行 `.\run_tests_phase2.bat`（确保既有 106+ 用例与新增用例 0 失败 0 跳过）及 `.\build_phase1.bat`，并同步更新 `agent_memory/`。

---

## 1. 背景、核心决策与方案权衡

### 1.1 项目基线与痛点
当前客户端基线为 Kotlin `2.0.21` + Jetpack Compose BOM `2024.12.01`（Compose UI `1.7.6`）+ Material 3 + Hilt + Navigation3 + Room + DataStore + CameraX/ML Kit，`minSdk = 26`、`targetSdk = 34`、`compileSdk = 36`。

现有界面采用标准 Material 3 动态取色与纯色卡片/黑条顶栏（如 `HomeScreen` 实心 `TopAppBar` + 平铺三按钮 `DeviceCard`、`QrScanScreen` 顶部黑色实心栏且手电筒未绑定相机控制），视觉层次扁平、缺少统一物理动效语言。

### 1.2 参考规范与最终拍板的 6 项核心决策
本方案吸收了 [Liquid Glass UI v3.2](https://liquidglass.onemorethink.dev/docs)（边缘 Bevel 折射、RGB 微色散、阻尼弹簧参数、橡皮筋微拉伸、`>=8dp` 防黏连排布纪律、`GlassSwap` 模糊置换）与 [Glisse](https://glisse.kelvinzhang.com/)（`Clear / Regular / Tinted` 三级材质、按压态透镜化 Lifted Lens、ScrollArea 滚动渐隐穿透、Sheet 分档渐进遮罩、无障碍/性能降级矩阵）的设计精华，并结合 EGM Round 1 审议结果最终锁定如下：

| 维度 | 最终定稿决策 |
| :--- | :--- |
| **重构范围** | 仅重构应用内主流程 6 处界面（主页/扫码/开阀/记录/登录/更新弹窗），`widget/` 相关界面与桌面小组件保持现状 |
| **底层渲染路线** | `dev.chrisbanes.haze`（单点封装于 `ui/glass/`）+ 自研 API 33+ **AGSL `RuntimeShader`**，采用 **“动静分离”** 策略（常驻 `Regular` 用下采样 `Haze` + 预缓存 `1dp` 渐变高光；仅 `Clear` 控件与 `Lifted Lens` 激活态按需启用 AGSL 边缘折射与微色散） |
| **主题与氛围底景** | 定制专属 **「河滴答·冰川水蓝」** 浅/深双主题 + 极淡静态弥散光晕底景（含微细蓝噪点消色带），关闭 Android 12+ 系统壁纸动态取色 |
| **信息架构与布局** | **主 3 副 1**：iOS 26 底部悬浮玻璃 3-Tab 导航栏（**设备 / 记录 / 设置**，双层裁剪 Lifted Lens 滑动透镜）+ 右侧间隔 `10–12dp` 独立悬浮扫码玻璃圆钮；精简顶栏；设备卡片保留收藏星标，将重命名/删除收纳进同 Window 玻璃弹出菜单（删除加二次确认，保留长按收藏拖拽排序）；扫码页全屏沉浸 + 单手拇指区玻璃分段器与手电筒 |
| **光学与性能策略** | 完整 Liquid Glass 体验 + 3 档自动分层降级（API 33+ / API 31–32 / API 26–30 & 系统跨窗模糊/省电/热节流）+ 设置 Tab 内置 **「简化玻璃」** DataStore 持久化熔断开关 |
| **分支与分期节奏** | 新建 `refactor/liquid-glass-ui` 分支，**分两期交付**：Phase 0 冒烟锁依赖 → Phase 1 落地引擎/主题/主壳层/设备页/扫码页（含无壳过渡 Tab），真机调优后再推进 Phase 2 全量精修 |

### 1.3 备选方案权衡（Alternatives Considered）

| 决策点 | 采纳方案 | 被拒绝备选方案 | 拒绝理由 |
| :--- | :--- | :--- | :--- |
| **光学渲染管线** | `Haze` 下采样模糊 + 按需 AGSL（动静分离） | ① 全时 `Haze + 外层 AGSL`；② 纯静态渐变伪玻璃（无实时模糊与折射） | 全时双倍离屏 FBO 极易突破 120Hz `8.3ms` 预算且常驻高 `tint` 下折射无效；纯静态伪玻璃无法还原扫码页/滚动列表穿透时的 Apple Liquid Glass 通透折射感 |
| **一级导航架构** | 底部悬浮 3-Tab（设备/记录/设置）+ 右侧独立扫码圆钮 | 保留 M3 单主屏 `TopAppBar` + 右下角矩形 FAB | 顶部平铺多个图标 + 实心 FAB 缺乏现代 iOS 26 悬浮呼吸感；3-Tab + 独立扫码圆钮将最高频扫码保留在右手黄金热区，同时收编分散的记录与 `HelpSheet` |
| **浮层弹窗载体** | 主 Window 根部 `GlassOverlayHost`（同 Window Overlay） | 沿用 M3 `AlertDialog` / `DropdownMenu` / `ModalBottomSheet` | M3 弹窗均创建独立 Android `Window`，`Haze` 无法跨 Window 采样主画面，会导致全部玻璃弹窗背景模糊失效 |

---

## 2. 核心约束与防回归红线

1. **Step 0 Gradle 冒烟先导与依赖隔离**：
   - 在修改任何业务页面前，先在 `libs.versions.toml` 与 `app/build.gradle.kts` 试引入 `dev.chrisbanes.haze:haze:1.6.10`，立即运行 `.\build_phase1.bat` 验证与 Kotlin `2.0.21` / Compose BOM `2024.12.01` 的兼容性。若出现元数据时序/API 冲突，立即回退试验证 `1.5.4`（或 `1.3.1`）锁定确定可编译版本号与 `HazeProgressive` 实际签名并向用户汇报，**严禁擅自升级 Kotlin 或 Compose 版本**。
   - `Haze` 仅允许由 `ui/glass/GlassOpticalLayer.kt` 单点引入与封装，业务页面严禁直接导入 Haze 类型。
2. **Haze 同层兄弟树拓扑红线**：
   - `Modifier.hazeSource(hazeState)` **仅包裹**背景画布与可滚动主体内容（如 `GlacierAmbientBackground` + Tab 滚动列表主体）。
   - 所有消费 `Modifier.hazeEffect(hazeState)` 的悬浮顶栏、悬浮底栏、扫码圆钮及 `GlassOverlayHost` **必须作为 `hazeSource` 容器的上层兄弟节点**，严禁将 `hazeEffect` 放在 `hazeSource` 子树内部（否则触发自采样空白/异常），亦严禁在 `hazeEffect` 内部再嵌套另一层 `hazeEffect`。
3. **同 Window 浮层宿主与键盘避让红线**：
   - 需要呈现背景玻璃模糊的 `GlassDialog`、`GlassDropdownMenu`、`GlassSheet` **禁止使用** M3 `AlertDialog` / `DropdownMenu` / `ModalBottomSheet`（跨 Window 导致模糊失效），统一挂载至页面根部同 Window 顶层 `GlassOverlayHost`。
   - `GlassOverlayHost` 必须配套：全屏拦截指针层、`semantics { isTraversalGroup = true }` 无障碍隔离、`BackHandler` 返回拦截（`GlassDialog` 显式支持 `dismissible: Boolean = true`，强更/下载中/封禁态设为 `false` 禁关）。
   - 因 `AndroidManifest.xml` 中 `MainActivity` 配置了 `android:windowSoftInputMode="adjustResize"`，含文本输入的弹窗需叠加 `imePadding()`，且 `MainShellScreen` 底部悬浮 3-Tab 与扫码圆钮必须监听 `WindowInsets.isImeVisible`，软键盘弹出时自动平滑下移隐藏，防止被顶起遮挡弹窗。
4. **WebView 严禁挂 `hazeSource`**：
   - `ValveScreen` 与 `LoginScreen` 均包含原生硬件加速 `android.webkit.WebView`（`UwcWebView` / `CasWebView`）。**严禁**对 `WebView` 挂载 `hazeSource`（易在厂商 ROM 产生黑块/闪烁），两页顶栏保持紧凑占位布局（不遮挡学校 SPA/CAS 交互区）。
5. **相机预览纹理采集与手电筒状态同步**：
   - `QrScanScreen.kt` 的 `PreviewView` 必须设为 `PreviewView.ImplementationMode.COMPATIBLE`（`TextureView`），否则 `SurfaceView` 会导致 `Haze` 采不到像素呈纯黑。
   - `QrScanScreen` 仅在 `CAMERA` 权限已授予后渲染并启动相机（修复首次授权竞态）；使用独立 `CompositionLocalProvider(LocalHazeState provides scanHazeState)` 隔离外层 `shellHazeState`，补充 `BackHandler { onBack() }` 与状态栏浅色图标临时切换。
   - `QrCodeScanner.kt` 缓存 `camera` 引用与 `desiredTorchEnabled: Boolean`，在 `bindUseCases()` 绑定完成后立即同步开关灯状态（修复异步重绑丢失手电筒），暴露 `hasFlashUnit(): Boolean`，并在 `stop()` 时置空 `camera`。
6. **收藏拖拽排序与手势防冲突**：
   - `DeviceDragSort.kt` 强依赖 `LazyColumn` 可见项 `key == device.id` 且所有收藏设备卡片连续排列，**严禁在收藏卡片之间插入分隔 Header 或非设备项**。
   - 显式**禁止**在 `DeviceCard` 与 `RecordCard` 上挂载 `Modifier.glassPressStretch`（避免与收藏卡片 `detectDragGesturesAfterLongPress` 及列表垂直滑动发生指针事件争抢）。
7. **列表性能与 Zero Idle Cost（含扫码页豁免说明）**：
   - `LazyColumn` 普通行项（`DeviceCard` / `RecordCard`）**禁止挂载 `hazeEffect` 或逐项 `RuntimeShader`**，仅使用轻量半透明渐进底色 + `drawWithCache` `1dp` 高光描边 + 轻投影。
   - 静止状态下不得存在持续轮询动画或逐帧重建 `Brush`（**唯一豁免**：`QrScanScreen` 相机实时取景激活期间的扫描线往复动画，且必须拆为独立子 Composable 由 `graphicsLayer { translationY }` 驱动，全屏静态暗角镂空遮罩放 `drawWithCache` 并置于 `hazeSource` 之上）。
8. **业务与架构兼容性红线**：
   - 严禁改动 Chrome UA（`Constants.USER_AGENT`）、`uwc_webapp/` vs `uwc_web_app/`、`UwcJsBridge`、`CasWebViewClient`、`FluidCloudNotifier` 四要件与 `HomeViewModel` 云同步/重命名引导持久化逻辑；保留 `AppNavigation.kt` `RecordRoute` 注册及 `HomeScreen` 默认兼容性参数签名。

---

## 3. 视觉与光学 Design Tokens 规格

### 3.1 三级玻璃材质（`GlassMaterial` — 动静分离版）

| 材质等级 | 适用场景 | 模糊采样配置 | 表面着色不透明度 (`tint`) | AGSL 折射 / 色散 | 边缘高光 (`rimShine`) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`Clear`** | 扫码页悬浮按钮与分段器、按压/滑动时的 **Lifted Lens 透镜** | `2 – 4 dp`（局部区域，低开销采样） | Light `0.18–0.30` / Dark `0.10–0.18` | **启用 AGSL**：边缘 Bevel 折射 + 微 RGB 色散（`0.06–0.10`）；仅 `liftProgress > 0` 时启用中心 `1.06x` 透镜放大 | `0.85`（按压/触点弧 `1.00`） |
| **`Regular`** | 常驻悬浮顶栏、底部 3-Tab 底座、`GlassDialog`、`GlassSheet`、`GlassDropdownMenu`、`StatusOverlay` | `14 – 18 dp`（`Haze` 下采样约 `0.35x` 渲染） | Light `0.74–0.85` / Dark `0.56–0.68` | **关闭 AGSL**（省双倍 FBO，保 120Hz 与中心文本绝对锐利），仅靠 `Haze` 饱和度增益 `1.25x` + 细微噪点 | `0.70–0.80`（`drawWithCache` 预缓存） |
| **`Tinted`** | 主 CTA（右下角扫码圆钮、立即更新/安装、破坏性删除/退出） | `0 – 6 dp`（或轻量模糊） | 语义主色/破坏红 `0.84–0.92` | 仅外沿微弱高光变薄透亮 + 触点散射高亮 | `0.80–0.95` |

### 3.2 几何与排布阶梯（含连续曲率 `Squircle`）

| 类别 | 规范值（`GlassTokens`） | 说明 |
| :--- | :--- | :--- |
| **圆角阶梯** | `DialogRadius = 36.dp` · `CardRadius = 28.dp` · `SheetRadius = 26.dp` · `ListCardRadius = 24.dp` · `ToastRadius = 22.dp` · `TileRadius = 18.dp` · `Capsule = CircleShape` | 大圆角容器统一使用缓存 `Path` 的连续曲率 **`SquircleShape`**，消除标准圆角折角感；`ListCardRadius` 统一用于 `DeviceCard` 与 `RecordCard` |
| **控件高度阶梯** | `ControlSm = 32.dp` · `ControlMd = 40.dp` · `ControlLg = 48.dp` · `ControlXl = 56.dp` | `56.dp` 用于独立悬浮扫码圆钮 |
| **防黏连间距** | `MinGlassGap = 10.dp`（严格 `≥ 8.dp`） | 底部 3-Tab 胶囊与右侧独立扫码圆钮间隔 `12.dp` |
| **浮层颈部留白** | `PopupOffset = 10.dp` | 触发按钮与 `GlassDropdownMenu` 之间的视觉分离间距 |

### 3.3 「河滴答·冰川水蓝」双主题色板与 `GlacierExtraColors`

扩展语义色不硬塞入 M3 `ColorScheme`，统一在 `Theme.kt` 通过 `@Immutable data class GlacierExtraColors` + `LocalGlacierColors` 提供：

| 语义角色 | Light 模式 | Dark 模式 | 说明 |
| :--- | :--- | :--- | :--- |
| **底色背景** | `#F2F7FD` | `#070B12` | 清透冰川浅蓝 / 深邃墨黑 |
| **弥散光晕色点 (`AmbientGlow`)** | `#D8ECFF` / `#E0F7FA` / `#FFFFFF` | `#0D2542` / `#0B3040` / `#131C2E` | 静态径向光晕 + `0.02–0.04` 微细蓝噪点抖动（消除 8-bit OLED 色带） |
| **主水蓝 (`Primary`)** | `#0A84FF`（深水蓝 `#0066CC`） | `#3898FF` | 主 CTA、选中点亮图标、扫描光束 |
| **辅冰青 (`Secondary`)** | `#0EA5E9` | `#38BDF8` | 水滴渐变、收藏头像微光环 |
| **状态成功 (`Success`)** | `#16A34A` | `#30D158` | 开阀成功胶囊、记录成功微章 |
| **破坏操作 (`Destructive`)** | `#FF3B30` | `#FF453A` | 删除设备、清空记录、退出登录 |
| **弥散阴影色** | `#0A4A8A`（`6%–8%` 透明） | `#000000`（`35%–45%` 透明） | Light 模式用冷蓝空气感柔影替代生硬灰黑影 |
| **玻璃文字主/次 (`TextPrimary/Secondary`)** | `#0B1320` / `#53647A` | `#F5F8FC` / `#94A3B8` | 强对比可读性；相机浅底加 `1.5dp` 微阴影保护 |

### 3.4 阻尼弹簧与物理微动效参数

| 动效场景 | Compose `spring()` / 时序参数 | 物理行为 |
| :--- | :--- | :--- |
| **按压弹性 (`PressSpring`)** | `dampingRatio = 0.60f, stiffness = 400f` | 按住抬升 `1.05x–1.06x` 并点亮 `Interactive Rim Shine`（触点高光弧），松手轻过冲回弹 |
| **透镜滑动 (`SlideSpring`)** | `dampingRatio = 0.75f, stiffness = 300f` | TabBar / SegmentedControl 透镜滑动，**双层矢量裁剪**（底层暗色 + 顶层高亮水蓝按 `lensRect` 裁剪同步光学点亮） |
| **跟手拖拽 (`DragSpring`)** | `dampingRatio = 1.0f, stiffness = 1200f` | 临界阻尼紧跟手指拖动，无滞后抖动 |
| **橡皮筋拉伸 (`Pull & Stretch`)** | 阻尼 `0.55f`，限幅 `8.dp`；沿手势微拉伸并正交面积守恒微缩 | 仅用于独立悬浮玻璃按钮/胶囊（**列表卡片禁用**）；`reduceMotion` 或开启「简化玻璃」时自动退回纯透明高亮 |
| **文字置换 (`GlassSwapText`)** | `QuickDurationMs = 250` | 旧文案微缩淡出，新文案清晰浮现 |

---

## 4. 整体架构、光学管线与系统降级契约

### 4.1 架构与同层兄弟树拓扑

```mermaid
flowchart TD
    subgraph Shell["MainShellScreen（同层兄弟树结构）"]
        Source["第1层 Sibling: Modifier.hazeSource(shellHazeState)<br/>[GlacierAmbientBackground + SaveableStateHolder(Devices / Records / Settings 滚动主体)]"]
        TopChrome["第2层 Sibling: GlassTopBarScrim (hazeEffect(shellHazeState))"]
        BottomChrome["第3层 Sibling: 悬浮底栏 (GlassFloatingTabBar + 12dp + 扫码圆钮, imeVisible时自动隐藏)"]
        Portal["第4层 Sibling: GlassOverlayHost (GlassDialog / GlassDropdownMenu / GlassSheet / UpdateDialog)"]
    end

    subgraph GlassSystem["可复用设计系统 ui/glass/"]
        Tokens["GlassTokens (SquircleShape / ListCardRadius / resolveGlassRenderTier)"]
        Optical["GlassOpticalLayer (三层解耦 + Haze 单点封装)"]
        Shader["GlassShader (API 33+ AGSL Uniform 契约与 NaN 安全公式)"]
        Physics["GlassPhysics (glassPressStretch / Interactive Rim Shine)"]
        Controls["GlassControls & GlassSheetAndInputs"]
    end

    Source -.像素采样.-> TopChrome & BottomChrome & Portal
    TopChrome & BottomChrome & Portal --> Controls
```

### 4.2 修正后的三层光学叠加规范（解决叠层顺序与双倍 RenderPass）

所有 `GlassSurface` 在内部严格分离背板、锐利描边与内容层（`glassPressStretch` 缩放/位移动画挂载在最外层容器上，不破坏光学背板原始坐标）：

1. **层 1A — 背景采集与模糊层（仅承接底层像素，不含文字与高浓度底色）**：
   - `Tier 1 (FullAgsl)` 与 `Tier 2 (BackdropBlur)` 调用 `Modifier.hazeEffect(hazeState, style)`（`Regular` 配置下采样低开销半径，**不叠 `tint` 实底进折射源**）。
2. **层 1B — 按需 AGSL 边缘折射层（仅 `Clear` 或 `liftProgress > 0.01f` 的 `Lifted Lens` 激活，Tier 1 专属）**：
   - 将层 1A 包裹在 `Modifier.graphicsLayer { renderEffect = cachedComposeRenderEffect }` 中。**常驻 `Regular` 容器跳过此步**，消除 2–3 次离屏 FBO 切换。
3. **层 1C — 表面着色层（叠在折射结果之上）**：
   - 在背景模糊/折射完成**之后**，叠加 `surfaceTintBrush`（确保 `tint` 不被边缘折射拉扯偏色）；Tier 3 直接渲染高对比半透明渐变底色。
4. **层 2 — 锐利渐变高光描边层**：
   - `drawWithCache` 预缓存 `1dp` 方向性 `Rim Shine`（左上冷白 + 右下淡环境反光），并按 `touchOffset` 与 `liftProgress` 叠加 **Interactive Rim Shine**（沿 `Squircle` 边缘的触点局部高亮弧）。
5. **层 3 — 锐利前景内容层**：文字与图标零畸变、高对比度渲染。

### 4.3 `GlassShader`（AGSL）Uniform 契约与 GPU 安全边界

- **Uniform 签名与单位**：
  - `resolution: float2`（像素 `px`）
  - `cornerRadius: float`（像素 `px`，必先执行 `min(cornerRadius, min(w, h) * 0.5f)` 钳制）
  - `bevelWidth: float`（像素 `px`，取短边 `12%–16%`）
  - `refractionPx: float`（边缘最大折射偏移量，`Clear` 默认 `8f..12f`）
  - `dispersionPx: float`（RGB 通道色散差，`0.6f..1.5f`）
  - `touchOffset: float2`（归一化/像素相对中心触点坐标，驱动触点散射微光）
  - `liftProgress: float`（`0f..1f`；`0f` 时中心严格 `samplePos == fragCoord` 零畸变，`> 0f` 时围绕中心执行 `lerp(1.0f, 1.06f, liftProgress)` 透镜微放大）
- **GPU 安全公式**：
  - 边界坐标强制钳制：`samplePos = clamp(samplePos, vec2(1.0), resolution - vec2(1.0))`；
  - 边缘衰减禁用 `pow(0.0, 1.6)`（防部分 Adreno/Mali 产生 `NaN` 黑斑），改为：`float t = clamp(1.0 - d / max(bevelWidth, 1.0), 0.0, 1.0); float weight = t * sqrt(max(t, 1e-4));`；
  - 组件尺寸 `width <= 0 || height <= 0` 时跳过创建 `RenderEffect`；仅在 `(size, liftProgress, touchOffset, activeTier)` 变化时刷新 Uniform 并重建缓存 `RenderEffect`，静止态零重建。

### 4.4 跨设备自动降级与 Android 真实 API 映射

`Theme.kt` 通过 `LifecycleResumeEffect` 在每次回到前台时实时采集系统状态，彻底替代不可用的通用 `reduceTransparency` 假名：
- `reduceMotion`：`Settings.Global.getFloat(cr, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f`
- `systemBlurDisabled`：`(Build.VERSION.SDK_INT >= 31 && context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == false) || (context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true)`
- `thermalThrottled`：`Build.VERSION.SDK_INT >= 29 && (context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_MODERATE`

**`resolveGlassRenderTier(sdkInt, simplified, systemBlurDisabled, thermalThrottled)` 确定性真值优先级**：
1. `sdkInt < 31 || systemBlurDisabled` → `GlassRenderTier.HighContrastFallback`（Tier 3：无模糊/无 Shader 高对比材质）
2. `simplified || sdkInt < 33 || thermalThrottled` → `GlassRenderTier.BackdropBlur`（Tier 2：仅实时模糊 + 1dp 高光）
3. 其余（API 33+ 且未简化/未禁用模糊/未过热）→ `GlassRenderTier.FullAgsl`（Tier 1：动静分离完整光学态）

---

## 5. 分期实施方案与文件改动清单

### 5.0 Step 0：分支与 Gradle 依赖冒烟（编码前置门禁）
1. 从 `master@574228b` 切出并切换到新分支 `refactor/liquid-glass-ui`。
2. **`[MODIFY]` [libs.versions.toml](file:///d:/Reasonix/Reasonix_project/WaterValve/gradle/libs.versions.toml)** 与 **`[MODIFY]` [app/build.gradle.kts](file:///d:/Reasonix/Reasonix_project/WaterValve/app/build.gradle.kts)**：试引入 `dev.chrisbanes.haze:haze:1.6.10` 并立即运行 `.\build_phase1.bat`。若与 Kotlin `2.0.21` / Compose BOM `2024.12.01` 冲突，则回退测试 `1.5.4` / `1.3.1` 锁定可编版本及 `HazeProgressive` 实际签名后再进入 Phase 1。

---

### 5.1 第一期（Phase 1）：基座 + 主题 + 主壳层 / 设备页 / 全屏扫码页（含无壳过渡 Tab）

#### A. 玻璃偏好独立持久化与 Activity 预读
1. **偏好存储隔离（防退出登录抹除设置）**：
   - **`[NEW]` 或拆分于 [SessionManager.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/data/local/datastore/SessionManager.kt)**：新增独立 UI 偏好 DataStore（`ui_prefs`）或在 `SessionManager.clearAll()` 中显式保留 `SIMPLIFIED_GLASS` 键，确保用户退出登录 / 封禁退出调用 `clearAllAppData()` 时不会重置「简化玻璃」开关且退登前不闪烁。
2. **`[MODIFY]` [HomeViewModel.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/home/HomeViewModel.kt)**：
   - 暴露 `val simplifiedGlass: StateFlow<Boolean>` 与 `fun setSimplifiedGlass(enabled: Boolean)`。
3. **`[MODIFY]` [MainActivity.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/MainActivity.kt)**：
   - 抽取私有 `@Composable` 根内容函数同时服务 `onCreate` 与 `onNewIntent`（修复 Widget `singleTop` 启动丢失配置）；
   - 使用 `runBlocking` 随 `hasToken` 同步预读 `simplifiedGlass` 初值再 `collectAsState`，消除开启简化玻璃时冷启动首帧闪烁。

#### B. 专属主题与弥散底景
4. **`[MODIFY]` [Color.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/theme/Color.kt)**：定义「河滴答·冰川水蓝」浅/深双色板及 `AmbientGlow` / `Success` / `Destructive`。
5. **`[MODIFY]` [Theme.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/theme/Theme.kt)**：关闭 `dynamicColor`（默认 `false`），注入 `LocalGlacierColors` 与 `LocalGlassSettings`（`LifecycleResumeEffect` 动态更新系统状态），同步适配系统栏图标明暗。
6. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/theme/GlacierBackground.kt`**：在 `drawWithCache` 中绘制 3 处静态径向弥散光晕并叠 `0.02–0.04` 极微细静态蓝噪点防 8-bit 色带。

#### C. 可复用 Liquid Glass 设计系统（`ui/glass/`）
7. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/glass/GlassTokens.kt`**：`GlassMaterial`、`GlassRenderTier`、`GlassSettings`、`resolveGlassRenderTier(...)`、`LocalGlassSettings`、`LocalHazeState`、缓存 `Path` 的连续曲率 `SquircleShape`、`ListCardRadius = 24.dp` 及弹簧常量。
8. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/glass/GlassShader.kt`**：API 33+ AGSL 着色器及 Uniform/RenderEffect 缓存封装（按 §4.3 契约实现无 `NaN` 衰减、边界钳制、RGB 微色散与按需透镜微放大）。
9. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/glass/GlassOpticalLayer.kt`**：单点封装 `Haze`，实现三层光学解耦 `GlassSurface` 与顶部渐隐穿透 `GlassTopBarScrim`（消费 `WindowInsets.statusBars`）。
10. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/glass/GlassPhysics.kt`**：`Modifier.glassPressStretch`（阻尼 `0.55` 限幅 `8dp`、正交面积守恒拉伸、输出 `touchOffset` 与 `liftProgress` 驱动 Interactive Rim Shine）。
11. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/glass/GlassOverlayHost.kt`**：同 Window 浮层宿主（承载 `GlassDialog`、`GlassDropdownMenu`、`GlassSheet`，配套底层点击拦截、无障碍 `isTraversalGroup`、`BackHandler` 与锚点 `boundsInRoot()` 屏幕边界钳制）。
12. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/glass/GlassControls.kt`**：
    - `GlassButton` / `GlassIconButton`；
    - `GlassFloatingTabBar`（`Regular` 底座 + `Clear` 双层矢量裁剪 **Lifted Lens** 滑动指示器，支持点击与横向手势拖拽，按住立即激活 AGSL 折射与中心微放大）；
    - `GlassSegmentedControl`（同样支持双层裁剪 Lifted Lens）；
    - `GlassDropdownMenu`、`GlassDialog(..., dismissible: Boolean = true)`（含输入弹窗 `imePadding()`）、`GlassSwapText`。

#### D. 一期核心页面与无壳过渡 Tab 落地
13. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/home/MainShellScreen.kt`**：
    - **同层兄弟树拓扑**：底层 `GlacierAmbientBackground` + `Modifier.hazeSource(shellHazeState)` 内容区（使用 `rememberSaveable` + `SaveableStateHolder` 保持 **设备 / 记录 / 设置** 3 个 Tab 状态）；上层兄弟依次为 `GlassTopBarScrim`、底部悬浮栏（左侧 `GlassFloatingTabBar` + 间隔 `12dp` 右侧 `56dp` 独立扫码圆钮，监听 `WindowInsets.isImeVisible` 软键盘弹出时平滑隐藏）及顶层 `GlassOverlayHost`。
    - 提取共用 `launchQrScan()`（API 33+ 请求 `POST_NOTIFICATIONS` 后打开 `QrScanScreen`，并切回设备 Tab 以确保 `pendingRenameDeviceId` 正确弹在设备页）供右下角圆钮与 `EmptyState` 共用；非设备 Tab 挂 `BackHandler` 回到设备 Tab。
    - 唯一持有 `UpdateViewModel` 并渲染 `UpdateDialog`（位于底栏与 `showQrScan` 之上），完整承接 `ON_RESUME` 取消流体云胶囊、`pendingRenameDeviceId` 重命名 `GlassDialog`、`isBanned` 封禁 `GlassDialog` 与关联的 **`showDevQr` 微信二维码 `GlassDialog`**、以及一期 `showHelpInitially` 轻量欢迎 `GlassDialog`。
14. **`[MODIFY]` [AppNavigation.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/navigation/AppNavigation.kt)**：
    - `HomeRoute` 移除向 `HomeScreen` 传 `onRecordsClick`（避免与底部 3-Tab 产生双栈冲突），保留 `RecordRoute` 注册兼容历史调用。
15. **`[MODIFY]` [RecordScreen.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/record/RecordScreen.kt)（无头体抽离前置至一期）**：
    - 提前抽离无头内容函数 `RecordsTabContent`（一期保留旧卡片样式、仅传顶部与底部动态 Insets 留白），消除一期嵌套 `Scaffold/TopAppBar` 冲突，同时保留 `RecordScreen(onBack)` 兼容壳。
16. **`[MODIFY]` [HomeScreen.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/home/HomeScreen.kt)**：
    - `HomeScreen(...)` 保持默认兼容性参数签名并委托给 `MainShellScreen`；抽离原 `HelpSheet` 无壳滚动内容体 + 简化玻璃开关 + 退出登录入口供一期「设置」Tab 直接可用。
    - 重构 **`DevicesTab` / `DeviceCard`**：
      - 顶部无实心底色大标题 + 设备计数微章，列表底部动态留白 `88.dp + navigationBarsBottomPadding`；
      - `DeviceCard` 采用 `ListCardRadius (24.dp)` `SquircleShape` 轻透描边卡片（**禁用 `glassPressStretch`**）；**剔除 40 字符原始 URL 噪声**（改为精简设备标识/上次使用时间）；收藏设备（`isFavorite == true`）左侧水滴图标赋予**冰川水蓝渐变微光环**以在不破坏 `LazyColumn` 连续结构的前提下区分收藏区；
      - 右侧仅保留高频 **收藏星标** + **`MoreVert` 按钮**触发同 Window `GlassDropdownMenu`（收纳「重命名」与红色「删除」；删除触发 `GlassDialog` 二次确认：标题 `"删除设备"`、正文 `"确定删除「${name}」吗？"`、红色 `"删除"` 按钮）；
      - 完整保留 `DeviceDragState` 长按收藏拖拽排序，拖拽起浮态抬升至 `1.03x` + 强冷白高光描边；重构 `EmptyState`（液态水滴玻璃徽标 + 共用 `launchQrScan()` 按钮）与 `RenameDialog`（`GlassDialog` + `imePadding()`）。
17. **`[MODIFY]` [QrCodeScanner.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/data/camera/QrCodeScanner.kt)**：
    - 缓存 `camera: Camera?` 与 `desiredTorchEnabled: Boolean`，在 `bindUseCases()` 绑定成功后立即同步补灯，暴露 `hasFlashUnit(): Boolean` 与 `setTorchEnabled(enabled: Boolean)`，并在 `stop()` 中置空 `camera`。
18. **`[MODIFY]` [QrScanScreen.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/home/QrScanScreen.kt)**：
    - `CompositionLocalProvider(LocalHazeState provides scanHazeState)` 隔离父级状态，补充 `BackHandler { onBack() }`，进入时临时切换浅色状态栏图标（`onDispose` 恢复），保持 `if (modeSelector)` 兼容 `ValveScreen` 调用；
    - 仅在相机权限授予后渲染并启动 `PreviewView(ImplementationMode.COMPATIBLE)` + `hazeSource(scanHazeState)`；下方垫深冰蓝磨砂底垫，监听 `previewStreamState == STREAMING` 200ms 淡出防首帧黑闪；
    - **`ScanOverlay` 置于 `hazeSource` 之上**：静态镂空遮罩放 `drawWithCache`，扫描线拆为独立 `graphicsLayer { translationY }`；全屏顶部/底部叠加极淡边缘保护暗角（Edge Scrim）保证强光瓷砖下文字锐利可读；
    - **单手热区下沉**：顶部（`statusBarsPadding()`）仅留左「返回」+ 右「相册」`Clear` 圆钮；取景框中心微上移 `24–32dp`，将**「临时使用 / 收藏设备」`GlassSegmentedControl`（Lifted Lens）与「手电筒」`Clear` 圆钮下沉至取景框下方拇指热区**（仅在 `hasFlashUnit()` 时可用）；最底部（`navigationBarsPadding()`）布置 `GlassSwapText` 状态胶囊。

---

### 5.2 第二期（Phase 2）：剩余页面全量精修与收尾验收

> **二期前提**：基于一期真机反馈调优 `GlassTokens`、下采样比例与 AGSL 参数后推进。

#### A. 补充二期通用玻璃组件
19. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/glass/GlassSheetAndInputs.kt`**：
    - `GlassSheet`（挂载至 `GlassOverlayHost`，左右悬浮留白 `10dp`、`SheetRadius = 26.dp`、`SquircleShape`、抓手条、半展开保持底层清亮）；
    - `GlassSwitch`（按住/拖动滑块转 `Clear` 级 Lifted Lens 折射轨道）；
    - `GlassAccordion`（`TileRadius = 18.dp` + `10dp` 间距折叠面板）；
    - 轻量 `GlassProgressBar`（直接基于原生 M3 `LinearProgressIndicator` 做胶囊裁剪与水蓝渐变着色，显式支持 `progress < 0f` 不确定态动效，不堆额外 Shader）。

#### B. 精修「记录」与「设置」一级 Tab
20. **`[MODIFY]` [RecordScreen.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/record/RecordScreen.kt)**：
    - 精修 `RecordsTabContent`：大标题「开阀记录」与右侧圆形玻璃清空按钮移入兄弟顶栏节点，主体滚入 `shellHazeState` 下方并动态预留底部空间；`RecordCard` 升级为 `ListCardRadius (24.dp)` 轻盈描边卡片（禁用 `glassPressStretch`）+ 成功绿/失败红玻璃状态微章；清空确认改用 `GlassDialog`。
21. **`[NEW]` `app/src/main/java/com/hgu/watervalve/ui/home/SettingsTab.kt`**：
    - 按 Apple 设置风格重组 6 组玻璃卡片（复用 `MainShellScreen` 透传的 `UpdateViewModel` 实例）：
      - **显示与体验**：「简化玻璃效果（省电/防折射）」`GlassSwitch`；
      - **功能与通知**：「自动检测更新」`GlassSwitch`、「流体云胶囊通知」`GlassSwitch`、「流体云诊断」入口（诊断弹窗改用 `GlassDialog`）；
      - **使用帮助**：`GlassAccordion` 折叠展示更新后的使用指南；
      - **版本与更新**：当前版本 + `GlassButton` 检查更新 + `GlassSwapText` 即时反馈（补全 `UpdateUiState.Error` 错误提示）；
      - **开发者与反馈**：圆角玻璃卡展示微信二维码（`R.drawable.wechat_qr`）+ 邮箱复制；
      - **账号安全**：仅在 `onLogout != null` 时渲染底部 `Destructive` 玻璃「退出登录」按钮（触发 `GlassDialog` 二次确认）。
    - 同步提供 `OnboardingGlassSheet`（`GlassSheet`），替换一期首次引导 `GlassDialog`。

#### C. 精修 WebView 壳层与更新弹窗
22. **`[MODIFY]` [ValveScreen.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/valve/ValveScreen.kt)**：
    - 独立 `HazeState`（**严禁**对 `UwcWebView` 挂 `hazeSource`）；顶栏改为紧凑 `44–48dp` 占位冰川玻璃栏（背衬 `GlacierAmbientBackground`，不遮挡学校 SPA）；
    - `StatusOverlay` **上移至顶部安全区下方 `8dp` 处**（左右留 `56dp` 避开返回钮，避免遮挡 WebView 底部开阀交互按钮），改用 `ToastRadius` 玻璃胶囊 + `GlassSwapText`，并修复按 `ValveUiState` 区分 Loading 转圈与 Success 绿勾/Error 红叹号图标；美化调试 `h5CallLog` 浮窗。
23. **`[MODIFY]` [LoginScreen.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/login/LoginScreen.kt)**：
    - 独立 `HazeState`（**严禁**对 `CasWebView` 挂 `hazeSource`）；紧凑占位冰川顶栏；`AuthenticatingOverlay` 改为柔和冰川半透明底罩 + 居中玻璃认证卡（液态水滴徽标 + `GlassSwapText` 3 步文案 + `GlassProgressBar`）；失败弹窗改用 `GlassDialog`。
24. **`[MODIFY]` [UpdateDialog.kt](file:///d:/Reasonix/Reasonix_project/WaterValve/app/src/main/java/com/hgu/watervalve/ui/update/UpdateDialog.kt)**：
    - 6 种更新弹窗统一收敛至同 Window `GlassDialog`（`ForcedUpdateDialog` 与 `DownloadingDialog` 显式设 `dismissible = false` 拦截返回键）+ `GlassProgressBar`（支持未知进度 `progress < 0f`）+ 去除 emoji 前缀换精致图标徽章 + 次按钮玻璃/主按钮实心锚点。

---

## 6. 验证、量化性能基线与真机验收

### 6.1 自动化测试与构建（每期收尾必跑）
1. **新增单元测试**：`app/src/test/java/com/hgu/watervalve/ui/glass/GlassSettingsTest.kt`，完整覆盖 `resolveGlassRenderTier(sdkInt, simplified, systemBlurDisabled, thermalThrottled)` 全真值组合。
2. **全量单元测试**（要求 0 失败 0 跳过，覆盖既有 106 个用例与新增用例）：
   ```powershell
   .\run_tests_phase2.bat
   ```
3. **Debug 包全量编译**：
   ```powershell
   .\build_phase1.bat
   ```
   确认产出 `app/build/outputs/apk/debug/app-debug.apk`。

### 6.2 120Hz 量化性能 Profiling 基线
在连接真机连续滚动设备/记录列表或横滑 3-Tab 后执行：
```powershell
adb shell dumpsys gfxinfo com.hgu.watervalve framestats
```
- **目标基线**：95th 帧耗时 `< 8.3ms`（120Hz 满帧预算内），Janky frames 占比 `< 1%`；静止状态无掉帧/无持续渲染唤醒。

### 6.3 真机手动验收清单

**第一期真机验收**：
- [ ] **主题与无色带**：深/浅色切换时冰川水蓝光晕顺滑无 8-bit 色带，无系统壁纸动态取色污染。
- [ ] **光学动静分离与兄弟拓扑**：滚动设备列表经顶栏与底部 3-Tab/扫码圆钮下方时模糊顺滑、高光锐利、中心文字零畸变；按住/横滑底栏 3-Tab 与扫码分段器时，`Lifted Lens` 实时激活边缘折射、中心微放大与双层矢量点亮，松手弹簧回弹流畅（`Janky < 1%`）。
- [ ] **同 Window 浮层与软键盘避让**：点击设备卡片更多菜单弹出 `GlassDropdownMenu`（可见背面模糊）、触发重命名 `GlassDialog` 弹出软键盘时，底部悬浮 3-Tab 自动隐藏，输入区不被顶栏/底栏遮挡；删除触发二次确认弹窗生效。
- [ ] **全屏扫码页**：首次授权相机权限即刻出图无黑屏、进入过渡无黑闪；单手拇指轻松够到取景框下方的双模式分段器与手电筒；手电筒在非法码重扫后保持点亮；强光纯白背景图标仍清晰可读。
- [ ] **退登设置保留 & Widget 启动**：切换「简化玻璃」并在测试验证退登清理后确认偏好保留或冷启无首帧闪变；`onNewIntent`（Widget 启动）同步生效。

**第二期真机验收**：
- [ ] **「简化玻璃」与系统状态**：设置页开启后立即关闭 AGSL；切换系统省电模式/关闭系统动画后回 App 自动降级；冷启偏好持久生效。
- [ ] **设置 Tab 全功能**：复用 `UpdateViewModel` 状态同步（含 `Error` 提示）、流体云开关/诊断、折叠帮助、二维码/邮箱复制、退出登录确认均正常；首次欢迎 `GlassSheet` 仅弹一次。
- [ ] **WebView 壳层与更新弹窗**：开阀/登录页顶部零遮挡、无黑块闪烁，开阀顶部 `StatusOverlay` 不挡底部开阀按钮，更新弹窗强更与下载中不可按返回关闭，桌面小组件与流体云胶囊零回归。
- [ ] **记忆维护**：两期收尾均按 `AGENTS.md` 同步更新 `agent_memory/context.md` 与 `progress.md`。
