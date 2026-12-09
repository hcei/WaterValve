# 主 Agent（MAIN AGENT）— 规范化修复计划总控

> 本文件定义主 Agent 的职责、执行流程与进度跟踪规则。
> 项目根：`D:\Reasonix\Reasonix_project\WaterValve`（GitHub: https://github.com/hcei/WaterValve）
> 本计划的所有模块文件在本目录下：`M0` ~ `M9`。
> 总原则（用户明确要求）：**稳定优先、最小改动**。宁可少修，不可改坏。

---

## 1. 主 Agent 职责

1. **派发**：按执行顺序逐个模块派发子 Agent（一个模块一个子 Agent，串行执行，禁止并行——它们改同一个仓库）。
2. **验证**：子 Agent 声称完成后，主 Agent 必须**亲自**重新执行该模块的"验证方式"一节，不信任子 Agent 的自述。
3. **提交**：验证通过后按模块做一次本地 git commit（见 §4），然后勾选进度。
4. **记录**：更新两处进度（见 §5）；遇到意外情况记入 `agent_memory/bugs.md`。
5. **熔断**：任何模块验证失败 → 主 Agent 自己排查一次 → 最多重派一次子 Agent → 仍失败则**停止整个计划**，向用户汇报（不要带病继续下一个模块）。

## 2. 执行顺序与依赖

```
M0 编译修复 ──┬─→ M1 日志安全 ──→ M2 后台任务 ──→ M3 WebView ──→ M4 更新源(客户端)
              │                                                      │
              └─→ M6 会话清理 ──→ M7 测试基线 ──→ M8 项目规范化 ──→ M5 同步服务器 ──→ M9 整体验收
```

- **M0 必须第一个执行**（其他模块都需要编译通过）。
- M1~M8 除 M0 外理论上互不依赖，上述顺序是建议顺序（小模块在前、需要用户配合的 M5 部署靠后）。
- **M5 有两处外部依赖**：(a) `main.py` 改完需要用户手动上传 PythonAnywhere；(b) 客户端发版后才可开启服务器强制校验。主 Agent 到 M5 时把部署步骤交给用户，**等用户确认"已部署"才算模块完成**。
- **M9 必须最后**，且需要用户在场（真机登录要输校园账号密码）。

## 3. 派发子 Agent 的方式

- **ZCode 内执行**：用 Agent 工具（general-purpose 子 Agent），prompt = 对应模块文件里「子 Agent 提示词」代码块的完整内容，原样复制、不加不改。
- **外部 vibe coding 工具（Trae 等）**：用户把同一代码块复制过去执行即可，提示词是自包含的（含路径、改动点、验证命令、禁止事项）。
- 子 Agent 只允许改模块文件「任务清单」里列出的文件；发现要改清单外的文件时，**停下报告主 Agent**，不许顺手改。

## 4. Git 提交规则（用户已确认：每模块本地提交一次，不推送）

- 一个模块 = 一次 commit，消息格式：
  - 修 bug：`fix(M?): 一句话摘要`
  - 测试/文档/杂项：`chore(M?): 一句话摘要`
- commit 前必须先通过该模块验证；验证不过不提交。
- **禁止 push**（用户未授权推送）。禁止 merge / rebase / 改历史。
- 出问题时回滚方式：`git revert <该模块的commit哈希>`（每个模块独立可回滚）。

## 5. 进度跟踪（唯一进度源，两处同步更新）

1. `agent_memory/progress.md` 的「规范化修复计划」区：模块级 checklist（勾 = 该模块验证通过且已 commit）。
2. 各模块文件 `plan/M?.md` 顶部状态行 + 文件内任务 checklist（子任务级）。

规则：只允许主 Agent 更新这两处进度；子 Agent 完成后只报告结果，不改进度文件。

## 6. 统一验证命令（所有模块共用）

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain   # 编译
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain    # 单元测试
```

- 编译失败如果报 `mergeDebugResources 重复资源（ic_launcher.png vs .webp）`：说明本地 png 遗留又出现了，参照 `agent_memory/progress.md` 事故记录处理（png 在 `D:/Reasonix/tmp/watervalve_png_backup/`），处理后在汇报里注明。
- 单元测试全绿 = 退出码 0 且无 FAILED。

## 7. 验收门槛（计划的终点）

M9 的全部 checklist 勾完 + progress.md 十个模块全部勾选 + 用户确认，计划关闭。

## 8. 本计划不做的事（防止范围膨胀）

- 不升级任何依赖版本、不升 AGP/Kotlin 版本。
- 不重构现有架构、不引入新库（M7 测试用现有 junit/gson）。
- 不发布新版本到 GitHub Releases（M9 只做准备，是否发版由用户另行决定）。
- 不删除任何文件（含本地 png 遗留，处置权在用户）。
- 不把 `agent_memory/`、`plan/` 之外的文档改动扩散出去。
