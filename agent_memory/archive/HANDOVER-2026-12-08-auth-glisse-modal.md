# 交接文档 — 登录加固（P1–P3）与 Glisse 悬浮登录 Modal（问题修复 & 性能优化阶段）

> **交接日期**：2026-12-08  
> **当前分支**：`refactor/liquid-glass-ui`（基于 `master@574228b`，工作区改动**尚未 `git commit` / `git push`**）  
> **基线版本号**：`1.1.16-beta` / `versionCode 22`（`app/build.gradle.kts` 版本号未升；正式版 `Latest` 仍为 `v1.1.3`）  
> **最新构建产物**：
> - Release（**帧率/性能验收以此为准**）：`app/build/outputs/apk/release/app-release.apk`（`39,051,631` 字节，`2026/12/8 23:42:31`）
> - Debug：`app/build/outputs/apk/debug/app-debug.apk`（`47,528,065` 字节，`2026/12/8 23:41:34`）
> **上游设计文档**：[plan/AUTH-native-cas-login-hardening.md](plan/AUTH-native-cas-login-hardening.md) · [plan/UI-liquid-glass-refactor.md](plan/UI-liquid-glass-refactor.md)  
> **阅读顺序**：本文档 → [AGENTS.md](AGENTS.md) → [agent_memory/context.md](agent_memory/context.md) / [progress.md](agent_memory/progress.md) / [bugs.md](agent_memory/bugs.md)

---

## 0. 三十秒摘要

`refactor/liquid-glass-ui` 分支此前已完成 Liquid Glass **Step 0 + Phase 1 + Phase 2 + 冷启动首滑性能优化 + Phase 3 第一/二批**（均已真机验收）。**本窗口**将原计划在新分支开发的登录加固方案（[plan/AUTH-native-cas-login-hardening.md](plan/AUTH-native-cas-login-hardening.md)）合入本分支，按 `/grill-me` 对齐的 8 项决策全量落地了 **P1 + P2 + P3**，并将登录 UI 改造为参考 [Glisse Modal](https://glisse.kelvinzhang.com/docs/components/modal) 与 [Glisse Progress](https://glisse.kelvinzhang.com/docs/components/progress) 的**悬浮式玻璃弹窗**（背景为高斯模糊设备列表）。

当前已完成：
- P1（`KeystoreCrypto` AES-256-GCM + 单事务惰性迁移 + 备份排除 + `LoginAttemptGuard` 防锁号闸门）
- P2（零依赖原生 CAS 客户端 + `@CasClient` + Compare-And-Refresh + `sessionEpoch` + TGC 两级自愈）
- P3（`GlassModal` + Glisse `Progress` + `StartupViewModel` 5s 静默续签 + `LoginModalOverlay` + `CasWebViewFallbackModal` + 单主壳层集成 + 7 项 `[Modal]` 开发者调参与 3 态预览 + `AppSessionCleaner` + `UwcWebView` 跨站 Cookie 修复）
- **真机首测 1 轮排查修复**：首测报「无法获取校园认证加密公钥」，已拉取 `cas.hgu.edu.cn/cas/login` 实页一次性修复 **3 处协议偏差**（见第 4 节），并重跑单测与双变体构建全绿。

**新窗口接手目标**：**修复真机实测暴露的问题 + 性能优化**（见第 4、5 节，已提前标出 1 处高置信度的 Modal 动画每帧重组热点与 4 路并发模糊优化点）。

---

## 1. 基线、环境与常用命令

| 项目 | 真实状态 / 值 |
|---|---|
| Git 分支与 HEAD | `refactor/liquid-glass-ui` → `574228b`（`33 files changed, +6189 / -2026` + 1 资源重命名 + 新增目录/文件，**均未 commit / push**） |
| 工具链版本（勿擅自升级） | Kotlin `2.0.21`、Compose BOM `2024.12.01`（Nav3 传递 `compose.ui 1.9.5`）、`compileSdk 36`、`minSdk 26`、`targetSdk 34`、`Haze 1.6.10`、`okhttp 4.12.0` |
| 新增依赖 | **生产零新增**；仅新增 `testImplementation(libs.okhttp.mockwebserver)`（`4.12.0`，已拉取缓存） |
| JDK 21 / ADB | `JAVA_HOME=D:\Android\jdk21` · `D:\Android\Sdk\platform-tools\adb.exe` |
| 仓库镜像提醒 | [settings.gradle.kts](settings.gradle.kts) 已将官方源置前绕过阿里云对 KSP `2.0.21-1.0.28` 的 `502`；提交/发版前由用户决定是否保留 |
| 最新单测结果 | `.\run_tests_phase2.bat` → **14 文件 139 用例，0 失败 0 错误 0 跳过**，本次新增/改动文件**零 Kotlin 警告** |
| 最新构建与 Lint | `.\build_phase1.bat`（Debug `47,528,065` B）& `assembleRelease`（含 `lintVitalRelease` 通过，Release `39,051,631` B）均成功 |
| 静态红线核查 | `dev.chrisbanes.haze` 仅命中 `GlassOpticalLayer.kt`；`widget/`、`notification/`、`sync_server/` `git diff` 为空；`ui/valve/` 零 WebView；`ui/login/` 零 `hazeSource` / `MIXED_CONTENT_ALWAYS_ALLOW`；`ui_prefs` 零 `.clear()`；`finishAffinity` 已移除 |
| 杂项未跟踪文件 | `.kotlin/errors/errors-1796718058646.log`（Phase 1 时 Kotlin daemon 重启日志，提交前可忽略或清理） |

### 常用 PowerShell 5.1 命令（注意禁用 `&&`/`||`）
```powershell
# 单测 & 统计
.\run_tests_phase2.bat

# 构建 Debug / Release APK
.\build_phase1.bat
$env:JAVA_HOME='D:\Android\jdk21'; .\gradlew.bat assembleRelease --no-daemon

# 推送 Release 包至真机（PJE110，性能验收务必用 Release 包）
& 'D:\Android\Sdk\platform-tools\adb.exe' install -r app\build\outputs\apk\release\app-release.apk

# 冷启动耗时 & 帧率采样（对比基线：冷启 339ms，首滑 Janky 4.38% / 热态 1.88%）
& 'D:\Android\Sdk\platform-tools\adb.exe' shell am force-stop com.hgu.watervalve
& 'D:\Android\Sdk\platform-tools\adb.exe' shell am start -W -n com.hgu.watervalve/.MainActivity
& 'D:\Android\Sdk\platform-tools\adb.exe' shell dumpsys gfxinfo com.hgu.watervalve reset
# （操作后采集）
& 'D:\Android\Sdk\platform-tools\adb.exe' shell dumpsys gfxinfo com.hgu.watervalve
```

---

## 2. 已拍板的 8 项产品与交互决策（勿擅自回退）

1. **全量落地 P1 + P2 + P3** 于 `refactor/liquid-glass-ui`（不再另切 `feat/auth-native-cas-hardening`）。
2. **模糊背景设备列表**：常驻复用真实 `MainShellScreen`；本地有设备（Token 过期/断网/预览）时模糊真实列表；本地为空（首装/退登清库）且 Modal 打开时渲染 4 张低对比静态冰川占位设备卡（`PlaceholderDevicesBackdrop`），登录后平滑淡入真实列表。
3. **允许关闭进入只读预览态**：点 `×`、点遮罩或按返回键可关闭登录 Modal。关闭后：本地无设备时占位卡淡出显露真实空状态页（主钮「登录校园账号」）；有旧设备缓存时可浏览，但点击设备/扫码/同步均拦截重新弹出登录 Modal；顶栏右侧显示「登录」胶囊；设置页底部切换为「登录校园账号」。
4. **经典三段式 Glisse Modal**：`Header`（左水滴徽章 + 标题「校园认证」/ 副标题，右 `36.dp` 正圆玻璃 `×`，无底分割线）+ `Body`（独立可滚动表单，滚出顶部 `48.dp` 柔化渐隐）+ `Footer`（无顶分割线，全宽 `52.dp` 冰川蓝胶囊「安全登录」+ 下方弱化「使用校园网页登录 ↗」）。
5. **全流程悬浮统一**：短信二次认证在**同一个 Modal 内平滑切步**（`Header` 出现 `←` 返回、6 格 OTP 不绑 `ContentType.Password`）；网页登录兜底（`CasWebViewFallbackModal`）采用**大尺寸圆角悬浮 Modal**（`RoundedCornerShape(26.dp)` 硬件裁剪，四周留模糊边，严禁挂 `hazeSource`）。
6. **冷启动 5 秒静默续签**：有有效 `uwcToken` 秒进主页；无 `uwcToken` 但有 `uisJwt` 或健康 `CASTGC` 时，**直接显示清晰主页 + 顶部轻量玻璃胶囊**（`SessionRestoringPill`，内嵌 Glisse `Progress` indeterminate 流动条），期间拦截开阀/扫码；成功自动收起，TGC 失效或断网/5s 超时再模糊背景弹 Modal（断网保留 TGC 健康并展示「重连」横幅）。
7. **退登与数据清理边界**：**不单独增加**「清除本机全部数据」按钮；仅在「退出登录」确认弹窗内提供勾选框「同时清除已记住的学号」（默认保留学号）。退登不再 `finishAffinity()` 杀进程，而是原子清理后切回「设备」Tab 弹登录 Modal。封禁弹窗 `isBanned` 同样走 `logout(keepStudentId = true)`。**`ui_prefs` 与 `LoginAttemptGuard` 防锁号计数永远不清空**。
8. **开发者选项预览与调参**：在 `SettingsTab.kt` 开发者选项新增「预览登录 Modal」（自动切回设备 Tab，支持预览 `账密 / 验证码 / 短信` 3 态）+ **7 项 `[Modal]` 实时调参**（支持保存/还原上次/重置默认/复制，存入 `ui_prefs` `MODAL_TUNING`）。

---

## 3. Glisse 官方实测参考参数与本窗口文件地图

### 3.1 从 `glisse.kelvinzhang.com` 提取并落地的精确参数
- **`Modal`**（[GlassModal.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassModal.kt)）：
  - 打开弹簧：`stiffness = 520f`、`dampingRatio = 0.92f`（对齐 JS `520 / 42`）
  - 关闭弹簧：`stiffness = 900f`、`dampingRatio = 1.00f`（对齐 `.tune(900, 60)`，`< 0.02f` 卸载，退场设 `interceptPointer = false`）
  - 曲线：`scale = 0.92f + 0.08f * raw`、`cardAlpha = (clamped / 0.6f).coerceIn(0f, 1f)`、`scrimAlpha = clamped * backdropDimAlpha`（默认 `0.20f`）
  - 表面默认：`panelBlurDp = 28.0f`（`--lg-blur: 30px`）、`panelTintAlpha = 0.84f`（`--lg-surface: #fafafcdb`）、`backdropBlurDp = 18.0f`、`backdropScale = 0.95f`
  - 滚出渐隐：顶部 `48.dp` 柔化遮罩（`--lg-edge-top-size: 48px`）
- **`Progress`**（[GlassSheetAndInputs.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassSheetAndInputs.kt) `GlassProgressBar`）：
  - `6.dp` 高纯色半透轨（Light 黑 10% / Dark 白 10%），无描边/阴影/模糊；纯色水蓝填充条
  - 确定态：`200ms` `CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)` 平移
  - 不确定态：`40%` 宽 bar 单向平移 **`-100% → +250%`**、`1400ms` `CubicBezierEasing(0.42f, 0f, 0.58f, 1f)`；`reduceMotion` 降级为 `100%` 宽 `2000ms` 呼吸脉冲（`0.35 ↔ 1.0`）

### 3.2 本窗口新增 / 修改文件清单
- **P1 加密与防锁号**：
  - `[NEW]` `data/local/security/SecretCipher.kt`、`KeystoreCrypto.kt`、`LoginAttemptGuard.kt`、`SecurityModule.kt`
  - `[NEW]` `data/local/datastore/AuthSessionStore.kt`
  - `[MOD]` `data/local/datastore/SessionManager.kt`、`AndroidManifest.xml`、`res/xml/backup_rules.xml`、`res/xml/data_extraction_rules.xml`
  - `[NEW TEST]` `data/local/security/SecretCipherAndGuardTest.kt`（6 条）
- **P2 原生 CAS 与续签**：
  - `[MOD]` `gradle/libs.versions.toml`、`app/build.gradle.kts`、`util/Constants.kt`、`di/Qualifiers.kt`、`di/AppModule.kt`
  - `[NEW]` `data/remote/cas/CasHtmlParser.kt`、`CasRsaCipher.kt`、`CasAuthClient.kt`、`CasCookieHarvester.kt`
  - `[MOD]` `data/remote/cookie/SessionCookieJar.kt`、`data/repository/AuthRepository.kt`、`data/repository/ValveControlRepository.kt`（`openValveOnline` + `closeValveOnline` 两处透传 `staleToken`）
  - `[NEW TEST]` `data/remote/cas/CasProtocolTest.kt`（7 条）、`data/repository/AuthRepositoryTgcTest.kt`（4 条）
- **P3 悬浮登录 UI 与主壳层集成**：
  - `[NEW]` `data/local/AppSessionCleaner.kt`、`ui/StartupViewModel.kt`、`ui/glass/GlassModal.kt`、`ui/login/CasWebViewFallback.kt`
  - `[MOD]` `ui/glass/GlassTokens.kt`（`ModalGlassTuning`）、`ui/glass/GlassOpticalLayer.kt`（`Regular` 支持 `tintAlphaOverride`）、`ui/glass/GlassSheetAndInputs.kt`（Glisse `Progress`）
  - `[MOD]` `ui/login/LoginViewModel.kt`、`ui/login/LoginScreen.kt`、`MainActivity.kt`、`ui/navigation/AppNavigation.kt`、`ui/home/HomeViewModel.kt`、`ui/home/HomeScreen.kt`、`ui/home/MainShellScreen.kt`、`ui/home/SettingsTab.kt`、`ui/webview/UwcWebView.kt`
  - `[MOD TEST]` `ui/glass/GlassSettingsTest.kt`（+2 条）

---

## 4. 已知问题修复记录与真机 Bug 排查指南

### 4.1 已修复、待真机复测（`23:42` 新包已含）
用户真机首测原生登录报「无法获取校园认证加密公钥」，拉取真实 `https://cas.hgu.edu.cn/cas/login` 源码后一次性修复 3 处偏差：
1. **`wlQrcodeLogin.js` 误命中**：`/themes/sudy_hgu/js/wlQrcodeLogin.js` 排在 `/cas/themes/sudy_hgu/js/login.js` 前面导致单次正则命中前者。已改为收集全部 `login*.js` 候选、按文件名 `login.js`/`login.*` 优先排序依次拉取并兜底 `Constants.CAS_LOGIN_JS_URL`。
2. **多 `<form>` 误取 `fm2`**：实页含 `fm2`（短信，`loginType=2`）→ `fm1`（账密，`loginType=1`、`submit="登 录"` 含半角空格）→ `fm3`（人脸，`loginType=4`）。已改为优先锁定 `id="fm1"` / `loginType=1` / 含 `password` 的表单并解析 `action`。
3. **缺少 `encrypted=true`**：`fm1` 提交带 `<input type="hidden" name="encrypted" value="true" />`。已改为自动透传表单内其余非空 `hidden` 字段。

*(已逐行核实真实 `js/security.js` 与 `login.js`：Dave Shapiro `RSAUtils.encryptedString` **不反转密码**，16-bit 小端分块、`modulus` 含前导 `00` 共 258 hex = 1024 bit、`chunkSize=126`、输出 256 小写 hex，与 `CasRsaCipher` 完全等价。)*

### 4.2 若真机复测仍报错的优先排查清单
1. **原生账密提交失败 / 返回错误提示**：
   - 在 Debug 包或抓包下核查 `CasAuthClient.loginWithPassword` 的 POST 表单与 HTTP 状态码（`@CasClient` DEBUG 仅打印脱敏 `HEADERS`，必要时临时打状态码/重定向 `Location` host 与 `CasHtmlParser.extractErrorMessage` 结果，**勿打印密码/Cookie/Token**）。
   - 核对是否需要 `rememberMe=true`、是否有非 ASCII 密码（`security.js` 用 `charCodeAt` 即 UTF-16 code unit，纯 ASCII 与 UTF-8 完全一致）、以及 `CasHtmlParser.extractErrorMessage` 是否遗漏 `swiSpan1` 等元素。
   - **注意**：短时间高频访问 `cas.hgu.edu.cn` 会触发网关短时 TLS `ECONNRESET` 限流，排查时控制请求频率。
2. **短信二次认证（尚未拿真实二次认证页 HTML 抓包验证）**：
   - 首次真机触发 `NeedSmsAuth` 时，重点核对 `CasAuthClient.sendSmsCode`（`CAS_SMS_SEND_URL` 参数与返回 JSON 判定）及 `submitSmsCode` 的表单字段名（`CasHtmlParser.parseSecondAuthForm` 已动态识别 `codeFieldName` 并保留 `hiddenExtras`，仍建议实测确认）。
3. **网页兜底 `CasWebViewFallbackModal`**：
   - 验证启动前清 Cookie 后切号是否无串号、软键盘弹出时圆角 `WebView` 内部滚动是否顺畅、`?ticket=ST-` 拦截后 `CasCookieHarvester` 是否回收到 `CASTGC`（path `/cas/`）。
4. **退登并发动画**：
   - `MainShellScreen.kt` 收到 `logoutCompleted` 时同时触发 `selectTab(MainTab.Devices, animate = true)` 与 `onLogout?.invoke()`（立刻弹出 Modal 开启模糊）。若视觉跳动或掉帧，改为 `animate = false` 或延迟 ~120ms 再弹 Modal。
5. **实机饮水机联调（顺带）**：
   - Phase 3 第二批新增的 `closeValueOnline` 原生关阀与异常复位仍待现场连接校园饮水机复核。

---

## 5. 性能优化高优清单（新窗口直接下手）

> **重要**：所有帧率与启动耗时数据**必须基于 `assembleRelease`** 采集（Debug 包叠加 ART JIT 预热开销会严重失真）。参考上一阶段基线（`PJE110` `1264×2780 @ 560dpi`）：冷启 `339ms`、首滑 Janky `4.38%`（热态 `1.88%`）、GPU 95th `10ms`。

| 优先级 | 热点位置 | 根因说明 | 建议优化方案 |
| :---: | :--- | :--- | :--- |
| **P0** | [GlassModal.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassModal.kt) `GlassModalBackdropController` + [MainShellScreen.kt](app/src/main/java/com/hgu/watervalve/ui/home/MainShellScreen.kt) | `channels` 是 `mutableStateMapOf<Any, Float>()`。Modal 弹出/收束弹簧每帧写入 `channels[key] = value`，而 `MainShellScreen` 在**组合期**读取了 `modalBackdropController.isVisible`（内部遍历/访问 `channels.isNotEmpty()`），会导致 **Modal 动画期间 120Hz 每帧触发 `MainShellScreen` 重组**！ | 将 `isVisible` 拆为独立的 `mutableStateOf(false)`（仅在 `channels` 空↔非空边界写入），或改为普通 `HashMap<Any, Float>` + `mutableFloatStateOf` 存聚合后的 `progress`（仅在 draw-phase 读取），彻底实现 **0 重组**。 |
| **P0** | [MainShellScreen.kt](app/src/main/java/com/hgu/watervalve/ui/home/MainShellScreen.kt) 4 路并发模糊 & 每帧重建 `RenderEffect` | Modal 打开期间同时存在：① 第 1 层整屏 `createBackdropBlurEffectOrNull(mp * 18.dp)`；② `MainTopBar` 独立 `createBackdropBlurEffectOrNull`；③ `MainBottomBar` 独立 `createBackdropBlurEffectOrNull`；④ `GlassModal` 本体 `GlassSurface` 的 `hazeEffect(blurRadius = 28.dp)`。且弹簧动画每帧 `mp` 变化都会分配 3 个新原生 `RenderEffect` 并跑多 pass GPU 模糊。 | ① `MainTopBar` / `MainBottomBar` 改为随 `mp` 淡出（省掉 2 个独立离屏模糊 pass）或与底景合并单 pass；② 底层已整屏真高斯模糊时，评估降低/关闭 `GlassModal` 自身重复 `hazeEffect`（改用高质感半透冰川渐变 + `Rim Shine`）；③ 对 `createBackdropBlurEffectOrNull(radiusPx)` 按 `1px` 步进缓存 `RenderEffect`，避免每帧重复 JNI 分配。 |
| **P1** | [GlassModal.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassModal.kt) `scrollState.value > 0` `Offscreen` 切换 | 表单滚动离开顶部瞬间动态切入 `CompositingStrategy.Offscreen` + `BlendMode.DstIn` 绘制 `48.dp` 柔边，可能触发单帧离屏 FBO 分配抖动。 | 真机 `gfxinfo` 复核；若首滚掉帧，改用顶部与面板底色一致的 `verticalGradient` 柔化叠加层（**零 `Offscreen` FBO**）。 |
| **P1** | [LoginScreen.kt](app/src/main/java/com/hgu/watervalve/ui/login/LoginScreen.kt) 软键盘弹出（IME 动画） | IME 逐帧展开时 `windowInsetsPadding(navigationBars.union(ime))` 带动 Modal 居中重排，若同时触发全屏 Haze 重采样会拉高 `IssueDrawCommands`。 | 结合 P0 精简 Modal 自身重复模糊，并用 `gfxinfo` 验证深/浅色模式下弹起键盘的 95th/99th 帧耗时。 |
| **P2** | [MainActivity.kt](app/src/main/java/com/hgu/watervalve/MainActivity.kt) 冷启动预读 | `onCreate` 保留了轻量 `runBlocking { sessionManager.preloadUiPrefs() }` 防调参首帧闪跳；另 `StartupViewModel` 首次解密 `uwcToken` 走 `AndroidKeyStore`。 | 用 `am start -W` 实测冷启 TTID 与 `339ms` 基线对比，确认 `KeystoreCrypto` 解密不造成首帧明显延迟。 |
| **P2** | [SettingsTab.kt](app/src/main/java/com/hgu/watervalve/ui/home/SettingsTab.kt) `[Modal]` 预览调参体验 | 当前滑块在设置 Tab、点「预览登录 Modal」切回设备 Tab，无法边拖滑块边看效果（功能正常但微调需来回切）。 | 若用户微调 `[Modal]` 参数频繁，可在 `previewMode = true` 时提供可选底部迷你折叠调参条。 |

---

## 6. 不可触碰的工程红线

- **Haze 单点隔离**：全仓仅 [GlassOpticalLayer.kt](app/src/main/java/com/hgu/watervalve/ui/glass/GlassOpticalLayer.kt) 允许 `import dev.chrisbanes.haze.*`；`GlassModal` 与 `glassHazeSource` 子树内所有交互按钮/控件必须 `useBackdropBlur = false`。
- **WebView 禁 `hazeSource`**：`CasWebViewFallbackModal` 严禁挂 `hazeSource`，强制 `Constants.USER_AGENT`（Chrome Android UA，绝不用微信 UA）与 `MIXED_CONTENT_NEVER_ALLOW`。
- **零全屏离屏 alpha**：`HorizontalPager` 页容器严禁设 `alpha < 1f`（防 28MB 双全屏 `saveLayerAlpha` FBO）；`wechat_qr.png` 保持在 `res/drawable-nodpi/`。
- **拖拽排序索引**：`DevicesTabContent` 的 `LazyColumn` 内禁止插入 Header（避免破坏 `DeviceDragSort`）。
- **数据边界**：`ui_prefs` **永远不清空**；`LoginAttemptGuard` 防锁号计数退登不清空；`widget/`、`notification/`、`sync_server/` 保持零改动。
- **单会话与记忆维护**：`refreshUwcToken(staleToken = ...)` 保持 Compare-And-Refresh 与 `sessionEpoch` 保护；阶段结束主动更新 `agent_memory/` 三份文档并核对写入一致。

---

## 7. 真机验收清单（`PJE110`）

- [ ] **原生 CAS 登录闭环**：重装 `23:42` 新版 `app-release.apk`，用正确学号密码通过悬浮 Modal 完成登录并自动拉取云端设备。
- [ ] **首装/退登模糊背景与只读预览态**：空列表弹出 Modal 时背后为模糊占位设备卡；点 `×`/遮罩关闭后占位卡淡出显露真实空态与「登录校园账号」；有旧设备缓存时点设备/扫码拦截弹 Modal。
- [ ] **防锁号与图形验证码**：错输密码触发 8s/60s/300s 冷却与同错密零网拦截；带图形验证码错输仍计次；`[图片]↻` 刷新正常；改密码不误清验证码行。
- [ ] **短信二次认证内联切步**：触发时同 Modal 内平滑切步（自动首条、60s 倒计时、错码清输入保倒计时、返回置空 `PreparedCasContext`、不弹系统保存密码提示）。
- [ ] **大尺寸圆角 WebView 兜底**：点击「使用校园网页登录 ↗」展开四周留模糊边浮窗，预清旧 Cookie 不串号，拦截 `ST-` 回收 3 枚 Cookie 并回填学号。
- [ ] **冷启动 5 秒静默续签 & Glisse `Progress`**：无 `uwcToken` 但有 `uisJwt`/健康 `CASTGC` 时清晰主页 + 顶部胶囊（`40%` 宽纯色蓝条 `1.4s` 单向流动）；断网 5s 超时不判废 TGC 并弹「重连」横幅。
- [ ] **退登与 `ui_prefs` 保护**：分别验证默认保留学号与勾选「同时清除已记住的学号」；确认不杀进程、切回设备 Tab 弹 Modal，且全部 `ui_prefs` 调参保留。
- [ ] **老版本覆盖升级迁移**：从 `v1.1.16-beta` 覆盖安装，验证存量明文无感直连并原子迁移为 `v1:` 密文（删 `cas_ticket`）。
- [ ] **性能采样（Release）**：对比 Modal 开关、键盘弹起、Tab 划屏与冷启动 `gfxinfo` / `am start -W`。
- [ ] **提交与发版收尾**（全部验收通过后）：确认 `settings.gradle.kts` 仓库排序策略、清理 `.kotlin/errors/` 日志、整理 `git commit` / 合并 / 版本号。

---

## 8. 新窗口建议开场词（可直接复制）

> 阅读 `HANDOVER-2026-12-08-auth-glisse-modal.md` 和 `agent_memory/` 记忆文档，继续 `refactor/liquid-glass-ui` 分支的任务。先优先处理第 5 节的 P0 性能优化（消除 `GlassModalBackdropController` 动画每帧重组 & 精简 4 路并发模糊），再结合我的真机复测反馈修复原生 CAS 登录与悬浮 Modal 的细节问题。
