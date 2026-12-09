# F4C — 扫码流程挂接（弹胶囊 + 权限请求 + 命名框互斥）

> 状态：✅ 已完成（commit ce66e6d，2026-08-29，主 Agent 验证：diff 逐项核对 + 复跑编译与全量单测 106 用例全绿；isNewDevice 以 pendingNaming.deviceId 比对判定，customName.ifBlank{name} 与 Device 实体非空字段匹配——等效改写已核实）
> 前置模块：F4A、F4B
> 允许改动文件：
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeScreen.kt`
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeViewModel.kt`
> - 新增：`app/src/test/java/com/hgu/watervalve/` 下测试文件（可测逻辑如有时）

## 目标

把胶囊接进 F2 双模式扫码流程（用户决策 D1/D4）：收藏模式扫码成功**立即弹胶囊**；胶囊内命名入库后返回主页**不再弹**命名对话框；未命名则回退 F2 对话框流程；补齐通知权限运行时请求。这是 F4 的核心行为模块。

## 行为定义（对应主文档交互流 A1/A2/B/D/E）

1. **弹胶囊时机**：HomeScreen 扫码回调（`onScannedWithMode`，约 :315）内，`ScanMode.SAVE` 且拿到 Device 后、导航进开阀页**之前**：
   - 新设备（onScanForSave 返回 temp 且挂了 pendingNaming）→ `notifier.postBinding(device.id, device.qrContent, 显示名, isNewDevice=true)`；
   - 已存在设备（返回 existing）→ `postBinding(..., isNewDevice=false)`，显示名 `customName?.ifBlank{null} ?: name`。
   - `ScanMode.TEMP`（临时扫码）与开阀页内嵌扫码路径**零改动**。
2. **开关与权限门控**（挂在调用链上，由 F4A 内部+本模块共同保证）：
   - HomeViewModel 新增 `suspend fun shouldPostFluidCloud(): Boolean`（读 `sessionManager.fluidCloudEnabled.first()`；SDK_INT<36 返回 false——虽然 Notifier 内部也有守卫，这里保证不开销）。
   - 通知权限运行时请求：HomeScreen FAB 点击打开扫码页**之前**，若 `SDK_INT >= 33 && 开关开 && !granted(POST_NOTIFICATIONS)` → `rememberLauncherForActivityResult(RequestPermission())` 请求一次（无论授予与否都照常打开扫码页，不打断流程）。HomeScreen 已有 Manifest/rememberLauncherForActivityResult import（:3-4）与相机权限请求先例（QrScanScreen:113）。
3. **命名框互斥守卫（D1 核心）**：胶囊内命名入库后，返回主页**不弹**命名框。实现（推荐，允许等效微调）：
   - HomeViewModel 新增 `fun reconcilePendingNaming()`：`viewModelScope.launch { val p = _pendingNaming.value ?: return@launch; if (deviceRepository.getById(p.deviceId) != null) _pendingNaming.value = null }`（设备已被胶囊命名入库 → 清空待命名）。
   - HomeScreen 返回主页时调用：在 `pendingNaming != null` 的 RenameDialog（:336）前用 `LifecycleResumeEffect`/`DisposableEffect(Lifecycle.Event.ON_RESUME)` 触发一次 reconcile（先简后繁；若真机有重组时序问题，再调整触发点）。
   - 未命名场景 pendingNaming 保持 → 照旧弹框（F2 A2 语义）。
4. **胶囊取消时机**：返回主页（同 ON_RESUME 处）→ `notifier.cancel()`（无论命名与否；胶囊若已被 RemoteInput 流程取消，cancel 幂等无副作用）。
5. 挂接方式：HomeViewModel 注入 `FluidCloudNotifier` 与 `SessionManager`，新增 `fun onDeviceConnected(device: Device, isNewDevice: Boolean)`（内部 shouldPostFluidCloud() && notifier.postBinding(...)），HomeScreen 扫码回调只调它——UI 不直接摸 Notifier。

## 范围边界

- 不改 QrScanScreen / ValveScreen / ValveViewModel / AppNavigation / DeviceRepository / Notifier（F4A/B 产物只调用不修改）。
- 不改 F2 既有交互语义：命名对话框确认/取消行为、场景 5（已存在设备不弹框不改收藏）原样保留。
- 不改 pendingNaming 数据结构；reconcile 只清空，不新增持久化。
- 权限被拒：静默（胶囊由 Notifier 权限检查兜底跳过），不弹解释对话框。

## 任务清单

- [ ] 1. HomeViewModel：注入 Notifier/SessionManager，新增 onDeviceConnected + shouldPostFluidCloud + reconcilePendingNaming
- [ ] 2. HomeScreen：FAB 处 POST_NOTIFICATIONS 请求；扫码回调 SAVE 分支调 onDeviceConnected；ON_RESUME 调 reconcilePendingNaming + notifier.cancel()
- [ ] 3. 临时模式 / 内嵌扫码 / 开关关 / SDK<36 全路径回归确认（行为与 F2 现状一致）
- [ ] 4. 编译通过 + 全量单测不红（纯 UI 接线，无新增单测；如抽出可测纯函数则补测）

## 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
```

胶囊真实出现与全链路行为属 F4E 真机验收（本模块静态验证为主）。

## 子 Agent 提示词（vibe coding 最小任务，自包含，原样复制使用）

```text
你是 WaterValve 项目（Android/Kotlin 2.0.21/Compose M3/Hilt/Room/Navigation3）的模块开发 Agent。项目根：D:\Reasonix\Reasonix_project\WaterValve，工作分支：feature/scan-sort（开工前确认：git branch --show-current）。

【任务】把流体云胶囊挂进 F2 双模式扫码流程：收藏模式扫码成功立即弹胶囊（新设备折叠"已绑定"可命名；已存在设备折叠"已绑定：名"可重命名）；胶囊内命名入库后返回主页不再弹命名对话框；未命名回退现有对话框流程；FAB 打开扫码页前补 POST_NOTIFICATIONS 运行时请求。

【已核实事实，直接采用不必重查】
- F2 流程（HomeViewModel.kt）：onScanForSave(result): Device?（:119，新设备挂 _pendingNaming=PendingNamingDevice(deviceId,qrContent,defaultName) 并返回临时 Device，已存在直接返回 existing 不挂）；confirmNaming(:135)/dismissNaming(:154)；renameDevice(:186)。HomeScreen.kt :336 if (pendingNaming != null) RenameDialog(title="收藏设备",...)。
- HomeScreen 扫码回调 onScannedWithMode 约 :315（QrScanScreen modeSelector=true 路径），SAVE 分支拿到 Device 后用 onDeviceClick?.invoke(device.id, device.qrContent) 导航开阀页。ScanMode.TEMP 不入库。
- F4A/B 已就位：notification/FluidCloudNotifier.kt（postBinding(deviceId, qrContent, displayName, isNewDevice): Boolean 内含 SDK>=36/权限/canPostPromotedNotifications 守卫与 60s 超时；cancel() 幂等）；SessionManager.fluidCloudEnabled: Flow<Boolean>（默认 true）。POST_NOTIFICATIONS 已在 Manifest；SDK 33+ 需运行时请求。
- HomeScreen 已 import android.Manifest 与 androidx.activity.compose.rememberLauncherForActivityResult（:3-4）；权限请求先例 QrScanScreen.kt:113（ActivityResultContracts.RequestPermission()）。
- 显示名惯例：customName?.ifBlank { null } ?: name。

【实现要求】
1) HomeViewModel：构造注入 FluidCloudNotifier 与 SessionManager（沿用现有构造参数风格）。新增：
   - suspend fun shouldPostFluidCloud(): Boolean = Build.VERSION.SDK_INT >= 36 && sessionManager.fluidCloudEnabled.first()
   - fun onDeviceConnected(device: Device, isNewDevice: Boolean)：viewModelScope.launch { if (!shouldPostFluidCloud()) return@launch; val display = device.customName?.ifBlank { null } ?: device.name; notifier.postBinding(device.id, device.qrContent, display, isNewDevice) }
   - fun reconcilePendingNaming()：launch { val p = _pendingNaming.value ?: return@launch; if (deviceRepository.getById(p.deviceId) != null) { _pendingNaming.value = null } }（胶囊已命名入库 → 清空待命名 → 不弹对话框；未入库保持 → 照旧弹）
   - fun dismissFluidCloud() = notifier.cancel()
2) HomeScreen：
   - FAB onClick 开头：if (Build.VERSION.SDK_INT >= 33) { 通知权限 launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }（launcher 用 rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){}，回调体留空不干预流程；重复请求系统自动忽略，无需自行记忆）。先请求后打开扫码页。
   - onScannedWithMode SAVE 分支：拿到 Device 后调 viewModel.onDeviceConnected(device, isNewDevice)（isNewDevice = 该返回值是否来自临时构建路径——判定依据：onScanForSave 新设备返回 temp 且已挂 pendingNaming，已存在返回 existing；用 pendingNaming 是否非空或在 ViewModel 内部返回更明确的语义均可，保持最小改动）。
   - 主页 ON_RESUME（LifecycleResumeEffect 或 DisposableEffect(Lifecycle.Event.ON_RESUME)，先简后繁）：调 viewModel.reconcilePendingNaming() 与 viewModel.dismissFluidCloud()。
   - RenameDialog（:336）逻辑本身不改。
3) 回归自查：TEMP 模式、ValveScreen 内嵌扫码（modeSelector=false 默认路径）、开关关、SDK<36 全部行为不变。

【白名单文件】ui/home/HomeScreen.kt、ui/home/HomeViewModel.kt、app/src/test/ 下新增测试（可选）。禁止改其他任何文件（QrScanScreen/ValveScreen/ValveViewModel/AppNavigation/DeviceRepository/notification 包全部禁改）；发现必须改白名单外文件时停下报告，不要动手。禁止改 agent_memory/ 与 plan/。禁止 git push/merge/rebase。

【验证（必须真实执行并在报告贴输出摘要）】
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
全量单测必须全绿。

【行为自检清单（逐条核对实现）】SAVE 新设备→postBinding(isNewDevice=true)；SAVE 已存在→postBinding(isNewDevice=false)；TEMP/内嵌扫码不触发；开关关不触发；胶囊命名入库后返回主页 pendingNaming 被清空（getById 守卫）；未命名返回主页照旧弹框且胶囊取消；权限请求不打断扫码流程。

【完成后报告】改动文件与关键点、验证输出摘要、自检清单逐条结果、遗留风险。不要虚报，失败如实说。
```
