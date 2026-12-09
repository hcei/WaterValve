# F4D — 设置开关 UI（"流体云通知"独立开关）

> 状态：✅ 已完成（commit bdebbcd，2026-08-29，主 Agent 验证：diff 逐项核对 + 复跑编译与全量单测 106 用例全绿；实际设置区位于 HelpSheet 帮助弹层内，签名补传 viewModel 属白名单内机械接线；现有文案为"自动检测更新"）
> 前置模块：F4A（SessionManager 字段）、F4C（同文件 HomeScreen，必须后做避免冲突）
> 允许改动文件：
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeScreen.kt`（设置区一处）
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeViewModel.kt`（开关状态暴露与写入）

## 目标

主页设置区（"自动检查更新" Switch，HomeScreen.kt:699 旁）新增"流体云通知"开关，用户可自定义开启/关闭胶囊（用户决策 D3，**默认开**）。关闭后扫码不发胶囊、绑定流程完整回退 F2 对话框兜底（F4C 的 onDeviceConnected 已按开关门控，本模块只补 UI）。

## 行为定义

1. 设置区新增一行 Switch：标题`流体云通知`，副标题说明文案`扫码绑定设备时在状态栏显示流体云胶囊（仅 Android 16 / ColorOS 16 生效）`；视觉与"自动检查更新"行完全一致。
2. 状态流：HomeViewModel 暴露 `fluidCloudEnabled: StateFlow<Boolean>`（`sessionManager.fluidCloudEnabled.stateIn(viewModelScope, WhileSubscribed(5000), true)`）与 `fun setFluidCloudEnabled(enabled: Boolean)`（launch 写 SessionManager）。UI 用 `collectAsState()` 驱动 Switch，`onCheckedChange` 调 setter。
3. 即时生效：开关只控制"下次扫码是否发胶囊"，不改任何进行中状态；切换后无需重启。
4. Android < 16 设备上开关**仍显示**（文案已注明仅 16 生效，关与不关无胶囊），不做系统版本隐藏——避免分支复杂度。

## 范围边界

- 不改 F4A 的 SessionManager（字段已在）；不改 Notifier；不新增设置页（就在现有主页设置区）。
- 不动"自动检查更新"行（:617/:699 现状原样）。
- 不做开关开启时的预览权限请求（权限请求留在 F4C 的扫码路径）。

## 任务清单

- [ ] 1. HomeViewModel：fluidCloudEnabled StateFlow + setFluidCloudEnabled
- [ ] 2. HomeScreen 设置区：新增 Switch 行（样式对齐 :699 现有行）
- [ ] 3. 编译通过 + 全量单测不红

## 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
```

UI 目检（模拟器/真机装包）与"关闭后扫码无胶囊"行为验证归 F4E。

## 子 Agent 提示词（vibe coding 最小任务，自包含，原样复制使用）

```text
你是 WaterValve 项目（Android/Kotlin 2.0.21/Compose M3/Hilt）的模块开发 Agent。项目根：D:\Reasonix\Reasonix_project\WaterValve，工作分支：feature/scan-sort（开工前确认：git branch --show-current）。

【任务】主页设置区新增"流体云通知"Switch（默认开），控制扫码绑定时的流体云胶囊；数据层（SessionManager.fluidCloudEnabled，默认 true）与扫码门控（HomeViewModel.onDeviceConnected 内部读开关）在 F4A/F4C 已就位，本模块只补状态暴露与 UI。

【已核实事实，直接采用不必重查】
- SessionManager（data/local/datastore/SessionManager.kt）已有 val fluidCloudEnabled: Flow<Boolean> = dataStore.data.map { it[FLUID_CLOUD_ENABLED] ?: true } 与 suspend fun setFluidCloudEnabled(enabled: Boolean)（F4A 产物）。
- HomeScreen.kt 设置区现状：:617 val autoCheckUpdate by updateViewModel.autoCheckUpdate.collectAsState()；:699 附近 Switch(checked=autoCheckUpdate, onCheckedChange={ updateViewModel.toggleAutoCheckUpdate(it) })——新行紧跟该行，视觉样式（行高/图标/副标题排版）与该行保持一致。
- HomeViewModel（ui/home/HomeViewModel.kt）构造已注入 sessionManager（F4C 起另注入了 FluidCloudNotifier，不要动它）。

【实现要求】
1) HomeViewModel：新增 private val _fluidCloudEnabled = sessionManager.fluidCloudEnabled.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)；val fluidCloudEnabled: StateFlow<Boolean> = _fluidCloudEnabled；fun setFluidCloudEnabled(enabled: Boolean) { viewModelScope.launch { sessionManager.setFluidCloudEnabled(enabled) } }。import 按 Header 既有风格。
2) HomeScreen 设置区（:699 现有"自动检查更新" Switch 行后）：val fluidCloudEnabled by viewModel.fluidCloudEnabled.collectAsState()；新行 Switch(checked=fluidCloudEnabled, onCheckedChange={ viewModel.setFluidCloudEnabled(it) })，标题"流体云通知"，副标题"扫码绑定设备时在状态栏显示流体云胶囊（仅 Android 16 / ColorOS 16 生效）"，排版/图标与相邻行一致。
3) 不改其他任何行为；"自动检查更新"行原样。

【白名单文件】ui/home/HomeScreen.kt（仅设置区一处）、ui/home/HomeViewModel.kt（仅追加状态暴露与 setter）。禁止改其他任何文件；发现必须改白名单外文件时停下报告，不要动手。禁止改 agent_memory/ 与 plan/。禁止 git push/merge/rebase。

【验证（必须真实执行并在报告贴输出摘要）】
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
全量单测必须全绿。

【行为自检清单（逐条核对实现）】开关默认开（StateFlow 初始与 DataStore 默认一致 true）；切换即时写入 DataStore；UI 行样式与"自动检查更新"一致；关闭后 onDeviceConnected 门控生效（读的是同一 SessionManager 字段）；未动其他设置行。

【完成后报告】改动文件与关键点、验证输出摘要、自检清单逐条结果、遗留风险。不要虚报，失败如实说。
```
