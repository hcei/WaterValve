# F2 — 扫码双模式拆分（临时使用 / 收藏设备）

> 状态：✅ 已完成（commit 186f4a8，2026-08-29，主 Agent 验证通过：编译 + 73 单测全绿（含新增 DeviceQrTest 20 例），全量 diff 逐项核对符合规格；AppNavigation/ValveScreen 零改动）
> 前置模块：F1（同文件 `QrScanScreen.kt`，先小后大避免冲突）✅
> 允许改动文件：
> - `app/src/main/java/com/hgu/watervalve/ui/home/QrScanScreen.kt`
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeScreen.kt`
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeViewModel.kt`
> - `app/src/main/java/com/hgu/watervalve/data/repository/DeviceRepository.kt`
> - `app/src/main/java/com/hgu/watervalve/ui/navigation/AppNavigation.kt`（仅在确需传递额外参数时；当前 `ValveRoute(deviceId, qrContent)` 预计够用）
> - 新增：`app/src/test/java/com/hgu/watervalve/` 下测试文件、`data/repository/DeviceQr.kt`（提取的纯函数对象）

## 目标与已确认决策

将现有"扫码即入库"单一流程拆为两个模式（**用户 2026-08-29 确认**）：

- **临时使用**：扫码识别到设备 → 直接跳转水阀开阀页 → 退出后设备**不出现**在设备列表（不入库，无任何痕迹）。
- **收藏设备**：扫码识别到设备 → 直接跳转开阀页 → 退出开阀页后**弹出命名对话框**，用户确认命名后设备以自定义名称入库出现在列表；**点取消 = 不保存该设备**（用户确认）。
- **入口交互**：扫码页内先选模式——进入扫码界面后顶部有「临时使用 / 添加收藏」两个标签，选好再扫（用户确认）。

## 现状关键事实（已核实，勿再重复探索）

1. **当前扫码流程**（`HomeScreen.kt:228-246`）：FAB → 打开 `QrScanScreen` → `onScanned` → `viewModel.saveQrResult(result)` **直接入库**（不跳开阀页）→ 关扫码页留在主页；`InvalidQr` 时回主页弹错误对话框。
2. **`QrScanScreen` 有两个调用方**：
   - `HomeScreen.kt:229`（本模块改造的主流程）；
   - `ValveScreen.kt:155`：开阀页内 SPA 请求换设备的扫码，`onScanned = { result -> viewModel.onQrScanCompleted(result.content, pendingCallback); showQrScan = false }` —— **纯回传给 WebView，不允许出现模式选择 UI**。扩展签名时新参数必须带默认值，保证该调用点零改动。
3. **开阀页对设备库是软依赖**（已核实 `ValveViewModel.setDeviceId`）：设备不在库时 `getById` 返回 null → 开阀记录用兜底名"饮水机设备"；`updateLastUsed` 对不存在 id 无副作用。**因此临时设备不入库直接开阀无需改开阀页**。
4. **可复用件**：`DeviceRepository` 已有 `isValidDeviceQr`（URL 含 `ykt.hgu.edu.cn/uwc_webapp` 或 `DEV-` 前缀）、`extractDeviceName`（URL 参数/路径/前 20 字符）、私有 `md5`、`getMaxDisplayOrder`；`DeviceSaveResult`（Success/AlreadyExists/InvalidQr）；`HomeScreen` 已有 `RenameDialog(currentName, onNameChange, onConfirm, onDismiss)`（732 行）；`HomeViewModel` 已有 `pushToCloud`。
5. **设备 ID 规则**：`id = md5(qrContent)`。临时设备也用同一规则生成 id → 同一设备先临时用、后收藏，开阀记录可衔接。
6. **测试基建**：JUnit4 + kotlinx-coroutines-test，**无 mock 框架** → 单测只能测纯函数（因此把校验/解析/构建设计为 `DeviceQr` 纯函数对象）。
7. **数据库**：本模块**不新增 Device 字段、不升 Room 版本、不做 migration**（displayOrder/isFavorite/customName 均已存在）。
8. **云端同步**：`pushToCloud` 全量推送设备列表（含 isFavorite/displayOrder/customName），新入库设备自动随现有机制同步，服务端只存 JSON，无需改 `sync_server/`。

## 行为定义（验收标准，全路径）

| # | 场景 | 期望行为 |
|---|------|----------|
| 1 | 临时模式 + 合法设备码 | 关扫码页 → 直接进开阀页（id=md5(content)）→ 开阀可用 → 返回主页后设备列表**无该设备** |
| 2 | 临时模式扫到已在列表中的设备 | 同场景 1，直接开阀（同 id），列表无变化 |
| 3 | 收藏模式 + 合法新设备码 | 关扫码页 → 直接进开阀页 → 返回主页后**弹命名对话框**（预填解析名）→ 确认：设备以自定义名入库（isFavorite=true，displayOrder=max+1），出现在列表并云同步 |
| 4 | 收藏模式命名框点取消/关闭 | **不保存**，设备不出现在列表，无残留 |
| 5 | 收藏模式扫到已存在设备 | 直接开阀；返回主页**不弹**命名框；**不自动**改变其收藏状态 |
| 6 | 两种模式 + 非法码（非设备二维码） | 停留在扫码页内提示"不是饮水机设备码"，可继续扫（替换现在"关页回主页弹框"的旧交互） |
| 7 | 开阀页内嵌扫码（SPA 换设备） | 行为与改造前完全一致：无模式选择 UI、结果回传 WebView |

已知可接受的副作用（记录，不修）：场景 3 确认入库**前**与临时模式的开阀记录，设备名显示兜底名"饮水机设备"。

## 设计要点（推荐实现，子 Agent 可在等效前提下微调）

1. **纯函数提取**：`data/repository/DeviceQr.kt` 新建 `object DeviceQr { fun isValid(content): Boolean; fun extractName(content): String; fun idOf(content): String }`，逻辑从 `DeviceRepository` 私有方法平移，`DeviceRepository` 改为调用它（saveFromQrScan 保留、行为不变、标注 `@Deprecated` 不删除不扩大范围）。
2. **Repository 新增**（不落库与入库分离）：
   - `buildTempDevice(result: QrScanResult): Device?` —— 校验失败返回 null，成功返回**不入库**的 Device（id=md5，qrContent，name=解析名）；
   - `saveNamedDevice(result: QrScanResult, customName: String): DeviceSaveResult` —— 校验 → 已存在返回 AlreadyExists → 否则以用户输入名（空则回退解析名）入库，isFavorite=true，displayOrder=max+1。
3. **QrScanScreen 签名扩展**：新增 `enum class ScanMode { TEMP, SAVE }`；新可选参数 `modeSelector: Boolean = false` 与 `onScannedWithMode: ((QrScanResult, ScanMode) -> Unit)? = null`；modeSelector=true 时顶部渲染模式切换（Material3 SegmentedButton 或两个 FilterChip，默认选中「临时使用」），扫到码经 `onScannedWithMode` 回调带模式；modeSelector=false（ValveScreen 路径）行为与 UI 完全不变。InvalidQr 提示改为页内文本/Snackbar，不清页。
4. **HomeViewModel**：新增 `pendingNaming: StateFlow<PendingNaming?>`（data class 含 deviceId/qrContent/defaultName）与 `onScanForTemp(result): Device?`、`onScanForSave(result): DirectOpen | NeedNaming`、`confirmNaming(name)`（入库+pushToCloud）、`dismissNaming()`。pendingNaming 放 ViewModel 存活于配置变更。
5. **HomeScreen**：扫码成功后统一 `onDeviceClick?.invoke(device.id, device.qrContent)` 走现有导航（`AppNavigation` 的 `ValveRoute(deviceId, qrContent)`，预计零改动）；返回主页重组时 `pendingNaming != null` → 弹命名对话框（复用/变体 RenameDialog，标题"收藏设备"），确认/取消均清空 pendingNaming。若真机出现"弹框闪现"问题，再引入 lifecycle ON_RESUME 门控（先简后繁）。
6. **主页旧入口文案**：FAB contentDescription"扫码添加设备"→"扫码使用设备"；EmptyState 文案同步微调。

## 范围边界（禁区）

- **不改** `ValveScreen.kt` / `ValveViewModel.kt`（软依赖已核实兼容）；若发现必须改 → 停下报告主 Agent。
- **不改** `Device` 实体、`AppDatabase` 版本、`DeviceDao`（现有方法够用）、`Constants.kt`、`QrCodeScanner.kt`、`sync_server/`、认证/WebView/Worker 任何代码。
- 不删除 `saveFromQrScan`（仅标 Deprecated）。
- 不引入新依赖库。

## 任务清单（子任务）

- [x] 1. 新建 `DeviceQr` 纯函数对象（isValid/extractName/idOf 平移自 DeviceRepository），DeviceRepository 改为复用
- [x] 2. `DeviceQrTest` 单测（合法 URL/DEV- 前缀/非法码；名称解析三规则；id 稳定性）
- [x] 3. Repository 新增 `buildTempDevice` / `saveNamedDevice`（saveFromQrScan 标 Deprecated 保留）
- [x] 4. `QrScanScreen` 加 `ScanMode` + `modeSelector`/`onScannedWithMode` 可选参数 + 模式切换 UI + InvalidQr 页内提示（ValveScreen 调用点零改动）
- [x] 5. `HomeViewModel` 加 pendingNaming 状态与临时/收藏两条处理路径 + confirm/dismiss
- [x] 6. `HomeScreen`：扫码入口传 modeSelector、扫码成功导航 ValveRoute、返回后弹命名对话框（取消=不保存）、入口文案微调
- [x] 7. 编译通过 + 全量单测不红 + 新增单测绿

## 实施后备注（真机验收观察项）

- 非法码持续对准取景框时，约 1.2s 一次相机 rebind，可能有轻微预览抖动（功能正确）。
- 重武装后手电筒 UI 开关状态可能与实际不符（QrCodeScanner 不暴露 torch 接口，边缘场景）。
- 命名对话框靠 pendingNaming（ViewModel 内存态）驱动：进程在开阀页被杀则不入库，符合"确认才保存"语义。
- HelpSheet 第 3 条文案（"扫描后设备自动保存"）已与新行为不符，待后续修订。

## 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
```

人工验收：逐条过"行为定义"表 1~7（需真机/模拟器 + 饮水机二维码或等价测试码；场景 3 另需确认云端列表出现新设备）。

## 子 Agent 提示词（自包含，原样复制使用）

```text
你是 WaterValve 项目（Android/Kotlin 2.0.21/Compose M3/Hilt/Room/Navigation3）的模块开发 Agent。项目根：D:\Reasonix\Reasonix_project\WaterValve，工作分支：feature/scan-sort（开工前确认：git branch --show-current）。

【任务】把主页扫码从"扫码即入库"拆为双模式：临时使用（不入库，扫码后直接进开阀页，退出无痕迹）与收藏设备（扫码后直接进开阀页，返回主页后弹命名对话框，确认才入库，取消不保存）。入口：扫码页顶部先选模式再扫。

【已核实的关键事实，直接采用不必重查】
- QrScanScreen(app/src/main/java/com/hgu/watervalve/ui/home/QrScanScreen.kt) 有两个调用方：HomeScreen.kt 约 229 行（主流程，onScanned 里调 viewModel.saveQrResult 直接入库、InvalidQr 回主页弹框）；ValveScreen.kt 约 155 行（开阀页 SPA 换设备：onScanned 只回调 viewModel.onQrScanCompleted(result.content, pendingCallback) 后关页）——这条路径绝不能出现模式选择 UI，新参数必须带默认值保证它零改动。
- ValveViewModel.setDeviceId(id, qrContent) 对设备库是软依赖：设备不在库时 getById 返回 null、开阀记录用兜底名"饮水机设备"，updateLastUsed 无副作用 → 临时设备不入库可直接开阀，禁止改 ValveScreen/ValveViewModel。
- DeviceRepository 已有私有 isValidDeviceQr（ykt.hgu.edu.cn/uwc_webapp 或 DEV- 前缀）、extractDeviceName、md5；设备 id 规则 = md5(qrContent)；DeviceSaveResult 三态 Success/AlreadyExists/InvalidQr；HomeScreen 已有 RenameDialog(currentName, onNameChange, onConfirm, onDismiss)；HomeViewModel 已有 pushToCloud()。
- 导航：HomeScreen 的 onDeviceClick(deviceId, qrContent) → AppNavigation 加 ValveRoute(deviceId, qrContent)，临时/收藏新设备都传 md5(qrContent) 即可，AppNavigation 预计零改动。
- 测试只有 JUnit4 + coroutines-test，无 mock 框架 → 单测只测纯函数。Room 不加字段不升版本不做 migration。禁止改 sync_server/、Constants.kt、QrCodeScanner.kt、Device 实体、DeviceDao。

【实现要求】
1) 新建 data/repository/DeviceQr.kt：object DeviceQr{ isValid(content)/extractName(content)/idOf(content) }，逻辑从 DeviceRepository 私有方法平移，DeviceRepository 改调它；saveFromQrScan 标 @Deprecated 保留不删。
2) DeviceRepository 新增：buildTempDevice(result): Device?（校验失败 null，成功返回不入库的 Device）与 saveNamedDevice(result, customName): DeviceSaveResult（已存在→AlreadyExists；否则入库 isFavorite=true、displayOrder=getMaxDisplayOrder()+1、customName 为空回退解析名）。
3) QrScanScreen：新增 enum ScanMode{TEMP,SAVE} 与可选参数 modeSelector=false、onScannedWithMode=null；modeSelector=true 时顶部 SegmentedButton/FilterChip 选模式（默认临时使用）；InvalidQr 改为页内提示并停留可继续扫；modeSelector=false 路径行为与 UI 完全不变。
4) HomeViewModel：新增 pendingNaming StateFlow（含 deviceId/qrContent/defaultName）+ onScanForTemp/onScanForSave/confirmNaming（入库后 pushToCloud）/dismissNaming。
5) HomeScreen：FAB 打开扫码页时 modeSelector=true；扫到码统一 onDeviceClick?.invoke(device.id, device.qrContent) 进开阀页；返回主页后 pendingNaming 非空即弹命名对话框（复用/变体 RenameDialog，标题"收藏设备"，预填解析名），确认=saveNamedDevice+pushToCloud，取消/关闭=清空不保存；FAB 与 EmptyState 文案改为"扫码使用设备"语义。
6) 新增 app/src/test/java/com/hgu/watervalve/data/repository/DeviceQrTest.kt：合法/非法码、名称解析规则、idOf 稳定性。

【白名单文件】ui/home/QrScanScreen.kt、ui/home/HomeScreen.kt、ui/home/HomeViewModel.kt、data/repository/DeviceRepository.kt、ui/navigation/AppNavigation.kt（仅确需时）、data/repository/DeviceQr.kt（新增）、app/src/test/ 下新增测试。禁止改其他任何文件；发现必须改白名单外文件时停下报告，不要动手。禁止改 agent_memory/ 与 plan/。禁止 git push/merge/rebase。

【验证（必须真实执行并在报告贴输出摘要）】
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
全量单测（含既有 53 个）必须全绿。

【行为自检清单（逐条核对实现）】临时扫码→开阀→退出列表无痕；收藏新设备→开阀→返回弹框→确认入库（收藏+排序末尾）+云同步；取消→不保存；收藏扫到已存在→开阀、不弹框、不改收藏；非法码→页内提示可继续扫；开阀页内嵌扫码完全不变。

【完成后报告】改动文件与关键点、验证输出摘要、自检清单逐条结果、遗留风险。不要虚报，失败如实说。
```
