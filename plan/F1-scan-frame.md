# F1 — 扫码界面取景框实现（扫码框）

> 状态：✅ 已完成（commit b62d7c1，2026-08-29，主 Agent 验证通过：编译 + 53 单测全绿，diff 逐项核对符合规格）
> 前置模块：无（可最先执行）
> 允许改动文件：`app/src/main/java/com/hgu/watervalve/ui/home/QrScanScreen.kt`

## 目标与现状

用户反馈"进入扫码界面无扫码框"——属实。`ScanOverlay`（`QrScanScreen.kt:158-181`）是空壳：

- 背景框 `background(Color.Transparent)` 全透明，什么都看不到；
- 四角标记变量（`cornerColor`/`cornerLen`/`cornerW`）声明后从未使用；
- `Row { repeat(4) { Spacer(...) } }` 只放了空 Spacer，不渲染任何东西。

v1.1.2 与 master 代码一致，不是旧版问题。本模块将其实现为标准扫码取景框。

## 行为定义（验收标准）

1. 进入扫码界面：取景框居中（约 250dp 见方），**框外区域半透明变暗，框内完全透明**可透视相机画面。
2. 取景框有清晰边框（白色或 `colorScheme.primary`，约 2dp，圆角）。
3. 一条扫描线在取景框内上下往复移动，动画流畅。
4. 扫码成功后覆盖层消失（保持现有 `if (!scanned)` 显隐逻辑）。
5. **两处使用点都正常**：主页扫码（`HomeScreen.kt:229`）与开阀页内嵌扫码（`ValveScreen.kt:155`）共用此界面，一处修改两处生效，均需目检。

## 范围边界

- 只改 `QrScanScreen.kt`（重点是 `ScanOverlay` 函数体及其调用处的 modifier）。
- 不改 `QrCodeScanner`（相机/识别逻辑）、不改 `QrScanScreen` 对外签名（F2 才扩展签名）。
- 不引入新依赖（纯 Compose Canvas/动画实现）。
- 发现需要改白名单外的文件 → 停下报告主 Agent，不许顺手改。

## 任务清单（子任务）

- [x] 1. 重写 `ScanOverlay`：全屏 Canvas 绘制半透明遮罩（`Color.Black.copy(alpha ≈ 0.5f)`），用 Path（`FillType.EvenOdd`）挖出中央圆角取景框镂空
- [x] 2. 取景框描边（`drawRoundRect` + `Stroke(2.dp)`）；可增强：四角短线标记
- [x] 3. 扫描线动画（`rememberInfiniteTransition`，y 值在取景框高度内往复，tween 约 1500~2000ms）
- [x] 4. 调用处 modifier 由 `Modifier.align(Alignment.Center)` 改为撑满（`fillMaxSize()`），保持 `if (!scanned)` 显隐逻辑不变
- [x] 5. 编译通过 + 现有 53 个单测不红（纯视觉改动，不新增单测）

（描边选 Color.White 而非 primary：light 主题 primary 在 50% 黑遮罩上对比度不稳，White 任意主题可见。）

## 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
```

人工/模拟器目检行为定义 1~5（可用 android-emulator MCP 装包截图，或留给用户真机验收）。

## 子 Agent 提示词（自包含，原样复制使用）

```text
你是 WaterValve 项目（Android/Kotlin/Compose M3）的模块开发 Agent。项目根：D:\Reasonix\Reasonix_project\WaterValve，工作分支：feature/scan-sort（开工前确认已在该分支：git branch --show-current）。

【任务】实现扫码界面取景框。现状：app/src/main/java/com/hgu/watervalve/ui/home/QrScanScreen.kt 第 158-181 行的 private fun ScanOverlay 是空壳——背景 Color.Transparent、四角变量（cornerColor/cornerLen/cornerW）声明后从未使用、Row{repeat(4){Spacer}} 不渲染任何东西，所以扫码界面看不到取景框。把它重写为：
1) 全屏 Canvas 遮罩：Color.Black.copy(alpha=0.5f)，用 Path（FillType.EvenOdd）加入全屏矩形 + 中央圆角矩形（约 250dp 见方、圆角 16dp、屏幕居中）实现镂空，框内全透明；
2) 取景框描边：drawRoundRect + Stroke(2.dp)，颜色 Color.White 或 MaterialTheme.colorScheme.primary；
3) 扫描线：rememberInfiniteTransition 驱动一个约 2dp 高、取景框宽的横条在取景框内上下往复（tween 1500~2000ms，RepeatMode.Reverse），颜色同描边；
4) 调用处（QrScanScreen 内约 135 行）：modifier 由 Modifier.align(Alignment.Center) 改为撑满全屏（Modifier.fillMaxSize()），保持 if (!scanned) 显隐逻辑不变；
5) 删除死变量 cornerColor/cornerLen/cornerW 与空 Row/Spacer。

【允许改动的文件（白名单）】仅 app/src/main/java/com/hgu/watervalve/ui/home/QrScanScreen.kt。禁止改其他任何文件；发现必须改白名单外文件时，停下并在报告中说明，不要动手。禁止改 agent_memory/ 与 plan/ 目录。禁止 git push / merge / rebase。

【不改的东西】QrCodeScanner（data/camera/QrCodeScanner.kt）相机与识别逻辑；QrScanScreen 对外签名 onScanned/onBack（另一个模块会扩展，本模块不动）；两处调用方 HomeScreen.kt 与 ValveScreen.kt 一行都不能动。

【验证（必须真实执行并在报告中贴输出摘要）】
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
两条都必须通过（现有 53 个单测不允许变红）。

【完成后报告】列出：改动文件与关键改动点、两条验证命令的结果摘要、遗留风险或未尽事项。不要虚报完成，验证失败就如实说失败。
```
