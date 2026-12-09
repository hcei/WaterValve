# 主 Agent（MAIN AGENT）— 功能开发计划总控（F1~F3）

> 本文件定义功能开发计划的主 Agent 职责、开工检查、执行流程与进度跟踪规则。
> 项目根：`D:\Reasonix\Reasonix_project\WaterValve`（GitHub: https://github.com/hcei/WaterValve）
> 本计划的模块文件在本目录下：`F1` ~ `F3`。
> 与上一轮「规范化修复计划」（`00-MAIN-AGENT.md` + M0~M9）相互独立：M 系列**已全部完成**、v1.1.3 发版包就绪（release_staging/xiaohedida_v1.1.3.apk，待用户上传 GitHub Release），本计划在**独立分支**上开发新功能，互不阻塞。
> 总原则（用户明确要求）：**稳定优先、最小改动**；不明确就停下问用户，不猜意图。

---

## 1. 需求与已确认决策（用户 2026-08-29 确认，勿再更改）

用户原始需求三项：

1. 扫码界面添加扫码框（现状核实：`ScanOverlay` 是空壳，确实无取景框）。
2. 扫码拆分为两个功能：**临时使用**（扫码→开阀→退出无痕迹）与**收藏设备**（扫码→开阀→退出弹命名框→确认后入库）。
3. 收藏设备自定义排序。

用户决策：

| 决策点 | 用户选择 |
|--------|----------|
| 双模式入口 | 扫码页内先选模式（顶部「临时使用 / 添加收藏」标签） |
| 收藏命名框取消 | 不保存该设备 |
| 排序交互 | 长按拖拽 |
| 与 v1.1.3 衔接 | 新功能开新分支做，master 保持 v1.1.3 待发状态 |

默认设计（已告知用户未反对）：取景框=半透明遮罩+镂空+扫描线；已存在设备：临时模式直接开阀、收藏模式直接开阀且退出不弹框不改收藏；排序仅收藏设备、displayOrder 随现有云同步上云；临时设备不写 Room。

## 2. 模块总览与执行顺序

```
F1 扫码框 UI ──→ F2 双模式扫码 ──→ F3 拖拽排序
```

- **严格串行**，一个模块一个子 Agent，禁止并行（同一仓库，且 F1/F2 共 `QrScanScreen.kt`、F2/F3 共 `HomeScreen.kt`/`HomeViewModel.kt`/`DeviceRepository.kt`）。
- F1 最先（最小、纯视觉，为 F2 铺底）；F3 最后（依赖 F2 改完的 HomeScreen 现状）。
- 模块间独立性：三个模块功能正交、各自可独立测试（各模块文档含独立验收清单）；本模块完成后即使后续模块中断，已交付模块独立可用、可独立提交回滚。

## 3. 开工检查（主 Agent 亲自执行，一次）

1. `git status` 核对工作区（以执行日实际状态为准）。已知遗留：`.gitignore` 有 3 行新增（忽略 `.codegraph/`，M 系列遗漏提交，内容明确）→ 在 master 上执行 `git add .gitignore && git commit -m "chore: 忽略 .codegraph 本地索引"`。其余未跟踪文件（`plan/`、`agent_memory/`、`release_staging/`、`ios/` 等）不属于本计划，不纳入任何 F 系列 commit。
2. 创建并切换分支：`git checkout -b feature/scan-sort`。**该分支仅本地存在，是否推送由用户决定（需用户明确授权才 push）。**
3. 确认基线编译与测试绿（与 master 一致）：
   ```sh
   JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --console=plain
   ```

## 4. 主 Agent 职责

1. **派发**：按 F1→F2→F3 逐个派发子 Agent（ZCode 用 Agent 工具 general-purpose，prompt = 模块文档「子 Agent 提示词」代码块**原样复制、不加不改**；外部 vibe coding 工具把同一代码块复制过去执行，提示词自包含）。
2. **验证**：子 Agent 声称完成后，主 Agent 必须**亲自**重新执行该模块「验证方式」一节（编译 + 全量单测），并核对"行为自检清单"涉及的关键代码 diff——不信任子 Agent 自述（历史上发生过子 Agent 越权与虚假陈述，见 bugs.md）。
3. **提交**：验证通过后按模块一次本地 commit：`feat(F?): 一句话摘要`（文档/杂项用 `chore(F?)`）。验证不过不提交。回滚方式：`git revert <commit>`。
4. **记录**：更新 §7 两处进度；意外情况与无关风险记入 `agent_memory/bugs.md`（只记录不顺手修）。
5. **熔断**：任何模块验证失败 → 主 Agent 自己排查一次 → 最多重派一次子 Agent → 仍失败**停止整个计划**，向用户汇报，不带病继续。
6. **约束子 Agent**：只许改模块文档白名单内文件；子 Agent 发现要改白名单外文件必须停下报告；子 Agent 禁止改 `agent_memory/` 与 `plan/`、禁止 git push/merge/rebase、禁止虚报验证结果与"用户授权"。

## 5. 全局禁区（所有模块共用）

- 不引入新依赖库；不升级依赖。
- 不动 Room schema（不加字段、不升版本、不做 migration）。
- 不动 `sync_server/`、`Constants.kt`、认证链路（CAS/UIS/UWC）、WebView 注入、WorkManager/Worker、`widget/` 代码。
- 不删除旧实现（如 `saveFromQrScan` 仅标 Deprecated）。
- 版本号 `app/build.gradle.kts` 本计划**不改**（升版由用户在发版时决定，建议 v1.1.4 / versionCode 6）。

## 6. 统一验证命令

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain   # 编译
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain    # 单元测试
```

UI/真机验证：子 Agent 可用 android-emulator MCP（模拟器装包截图）自检，最终验收以用户真机为准（测试机 OnePlus PJE110，adb 序列号 c61d37b4；一键构建 `build_phase1.bat` 产出 `app/build/outputs/apk/debug/app-debug.apk`）。

## 7. 进度跟踪（唯一进度源，两处同步更新，仅主 Agent 可写）

1. `agent_memory/progress.md` 的「功能开发计划 F1~F3」区块：模块级 checklist（勾 = 该模块验证通过且已 commit）。
2. 各模块文件 `plan/F?.md` 顶部状态行 + 文件内子任务 checklist。

## 8. 收尾（全部模块完成后）

1. 整体回归：clean 编译 + 全量单测 + 真机冒烟（汇总三模块人工验收清单执行一遍）。
2. 更新 `agent_memory/` 三文件收束本计划；向用户汇报 + 询问是否升版发 v1.1.4（升版、打包、Release 上传 `xiaohedida_v1.1.4.apk` 等动作全部等用户指令）。
3. 分支合并回 master 与否，由用户决定。

## 9. 模块看板（勾 = 验证通过且已 commit）

- [x] F1 扫码框 UI（`plan/F1-scan-frame.md`，commit b62d7c1）
- [x] F2 双模式扫码：临时使用 / 收藏设备（`plan/F2-dual-mode-scan.md`，commit 186f4a8）
- [x] F3 收藏设备长按拖拽排序（`plan/F3-drag-sort.md`，commit ea2781e）

**收尾状态（2026-08-29）**：clean 全量回归通过（84 单测全绿）。剩余：用户真机验收（F1 扫码框视觉 / F2 双模式 7 路径 / F3 拖拽跟手与重启保持，及开阀页内嵌扫码无回归）→ 通过后再议合并 master、升版 v1.1.4 发版。分支仅本地未 push。
