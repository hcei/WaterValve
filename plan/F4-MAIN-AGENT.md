# F4 主 Agent — ColorOS 16 流体云接入（扫码绑定场景）· 总控文档

> 状态：📝 计划完成，**待用户确认后派发**
> 工作分支：`feature/scan-sort`（F4 直接依赖 F2 双模式代码，该分支 F1~F3 已完成待验收；不新开分支，避免无谓合并链）
> 前置技术调研：plan/F4-fluid-cloud.md（Android 16 Live Updates 环境与 API 核实，仍然有效）

## 1. 用户需求（2026-08-29 原话归纳）

扫码连接设备时（临时扫码除外）弹出流体云通知：折叠显示"已绑定"，展开通知可为设备重命名；提供独立开关由用户自行开启/关闭。真机 OnePlus PJE110 已升级 ColorOS 16，具备测试条件。

## 2. 已确认决策（用户 2026-08-29 逐项回答，禁止再猜）

| # | 决策点 | 用户选择 |
|---|--------|----------|
| D1 | 胶囊弹出时机 | **收藏模式扫码成功即弹**。胶囊内完成命名 → 设备立即入库，返回主页**不再弹**命名对话框；胶囊未命名 → 返回主页**照旧弹**命名对话框（F2 流程兜底） |
| D2 | 重命名实现方式 | **通知内直接输入（RemoteInput）**。ColorOS 16 流体云卡片是否渲染该控件未证实 → F4E 必须实测；若不支持，停下报告用户再定降级方案（如按钮跳 App），不许私自改设计 |
| D3 | 独立开关 | 放主页设置区（与"自动检查更新"开关同列，HomeScreen.kt:699 旁）；**默认开** |
| D4 | 扫到已存在设备 | **也弹**胶囊（折叠"已绑定：现有名"，展开可重命名） |

## 3. 交互流总定义（验收以此为准）

| 场景 | 流程 |
|------|------|
| A1 收藏模式扫到**新**设备 | 扫码成功 → 立即弹胶囊（折叠"已绑定"，展开含命名输入）→ 进开阀页。胶囊内命名提交 → 设备入库（isFavorite=true，名字=输入名，空则解析名）+ 云同步 + 胶囊更新"已绑定：名字"约 2s 后消失 → 返回主页**不弹**命名框 |
| A2 A1 但用户未在胶囊命名 | 返回主页 → 照旧弹命名对话框（F2 现状）→ 确认入库；胶囊在返回主页时取消 |
| B 收藏模式扫到**已存在**设备 | 扫码成功 → 弹胶囊（折叠"已绑定：现有显示名"，展开可重命名）→ 进开阀页。胶囊内提交新名 → updateCustomName + 云同步 + 胶囊更新约 2s 后消失。返回主页不弹任何框（F2 现状） |
| C 临时模式 / 开阀页内嵌扫码（SPA 换设备） | **绝不弹胶囊**，行为与现状完全一致 |
| D 开关关闭 | 全部场景不弹胶囊，绑定流程完整回退 F2 现状（对话框兜底） |
| E Android < 16（SDK_INT<36） | 不弹任何胶囊（静默），其余行为不变 |

胶囊单实例语义：**同一时刻只有一条胶囊**（固定 notification id，连续扫码覆盖上一条）；60 秒无操作自动取消（超时兜底）；通知权限被拒 / 用户关闭系统"实时更新"开关 → 静默跳过，主流程零影响。

## 4. 模块看板（勾 = 编译+单测过、主 Agent diff 核对通过、已 commit）

- [ ] **F4A 流体云核心**（plan/F4A-cloud-core.md）：FluidCloudNotifier + 通知渠道 + SessionManager 开关字段 + 文案纯函数。无 UI、无流程改动，可独立单测。
- [ ] **F4B RemoteInput 命名接收**（plan/F4B-remote-input.md）：FluidCloudActionReceiver + 通知按钮/输入接线 + 入库/改名/云同步 + 胶囊更新取消。
- [ ] **F4C 扫码流程挂接**（plan/F4C-scan-hookup.md）：HomeScreen/HomeViewModel 挂接弹胶囊、权限请求、命名对话框互斥守卫、胶囊取消时机。
- [ ] **F4D 设置开关 UI**（plan/F4D-settings-toggle.md）：主页设置区新增"流体云通知"Switch。
- [ ] **F4E 真机验收**（plan/F4E-acceptance.md）：ColorOS 16 全流程 + 回归 + RemoteInput 渲染实测（关键风险点）。

依赖与派发顺序（串行，F4C/F4D 同改 HomeScreen 避免冲突）：

```
F4A ──→ F4B ──→ F4C ──→ F4D ──→ F4E（用户在场）
```

## 5. 关键代码事实（主 Agent 已核实，子 Agent 直接采用，禁止重复探索）

- **F2 命名流**（`HomeViewModel.kt`）：`onScanForSave(result): Device?`（:119，新设备挂 `_pendingNaming`=PendingNamingDevice(deviceId, qrContent, defaultName) 并返回临时 Device，已存在直接返回 existing）；`confirmNaming(name)`（:135，saveNamedDevice 成功→pushToCloud）；`dismissNaming()`（:154）。HomeScreen :336 `if (pendingNaming != null) RenameDialog(...)`（"收藏设备"标题）。
- **重命名现成方法**：`HomeViewModel.renameDevice(deviceId, newName)`（:186，updateCustomName+pushToCloud）；`DeviceRepository.updateCustomName`（:136）。
- **入库方法**：`DeviceRepository.saveNamedDevice(result: QrScanResult, customName: String): DeviceSaveResult`（:109，已存在→AlreadyExists；否则入库 isFavorite=true、displayOrder 末尾、名空回退解析名）。
- **设备 id** = `DeviceQr.idOf(qrContent)` = md5(内容)；显示名惯例 `customName?.ifBlank{null} ?: name`。
- **云同步**：`DeviceSyncRepository.pushToCloud(userId, devices)`（HomeViewModel.pushToCloud :268 同款；Receiver 内无法拿 ViewModel，注入 DeviceSyncRepository+SessionManager+DeviceDao 自行编排）。
- **开关存储模式**（SessionManager）：`AUTO_CHECK_UPDATE = booleanPreferencesKey(...)` + Flow `?: 默认值` + suspend setter（:35/:89 模式）。
- **设置区 Switch**：HomeScreen.kt:617 `updateViewModel.autoCheckUpdate` + :699 Switch（F4D 仿此模式，但开关状态经 HomeViewModel 暴露）。
- **权限请求现成模式**：HomeScreen 已 import Manifest + rememberLauncherForActivityResult（:3-4）；QrScanScreen:113 有 RequestPermission 用例（相机）。
- **通知先例**：UpdateCheckWorker.kt（渠道创建 :101、NotificationCompat 构建、权限检查 :133、NOTIFICATION_ID=2001 → F4 用 2101 避冲突）。
- **Live Updates 硬条件**（javap 实证，见 F4-fluid-cloud.md 第 3 节）：API 36 `Notification.ProgressStyle` / `setShortCriticalText` / `CATEGORY_PROGRESS` / `NotificationManager.canPostPromotedNotifications()`；`setOngoing(true)`；**所有 API 36 类引用必须包在 `SDK_INT >= 36` 分支内**（否则旧系统 NoClassDefFoundError 崩溃）。RemoteInput 的 PendingIntent 必须 `FLAG_MUTABLE`。
- **环境**：compileSdk 36 / AGP 8.9.1 / Gradle 9.1 / JDK 21 / platform-36 全就绪；POST_NOTIFICATIONS 已在 Manifest；全项目无运行时通知权限请求（F4C 补）。

## 6. 派发与验证流程（每模块相同）

1. 主 Agent 按顺序派发一个子 Agent（提示词 = 各模块文档"子 Agent 提示词"区块原样复制）。
2. 子 Agent 完成：实现 + 编译 + 全量单测 + 自检清单，如实报告（禁止虚报，失败如实说）。
3. 主 Agent 验证：git diff 逐项核对白名单 → 复跑编译与单测 → 通过后 commit（格式 `feat(F4X): ...`）→ 勾看板 + 更新 progress.md。
4. 子 Agent 约束（M2/M8 事故教训）：**禁止改 agent_memory/ 与 plan/；禁止越白名单动文件；禁止 git push/merge/rebase；发现必须改白名单外文件时停下报告，不要动手**。

## 7. 风险与停止条件

| 风险 | 处置 |
|------|------|
| ColorOS 16 流体云卡片不渲染 RemoteInput（D2 已知未证实点） | F4E 实测；不支持 → 停止并报告用户，由用户决定降级方案 |
| Live Updates 已知异常（芯片不显示等） | F4E 验收清单含专项检查项 |
| 胶囊命名的 RemoteInput 广播在 App 后台被杀时到达 | Receiver 独立于 ViewModel 编排，天然可处理；进程被杀且未命名 = 设备不入库（F2 既有"确认才保存"语义，可接受） |
| 停止条件 | 任何模块验证失败重试一次仍不过 → 停止汇报；F4E RemoteInput 渲染失败 → 停止请示 |
