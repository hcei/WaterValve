# M8 · 项目规范化（注释纠偏 / Room schema / 文档同步）

> 状态：- [x] 已完成（2026-08-29，commit 0c8821e，主 Agent 验证通过；子 Agent 越权补 AppDatabase exportSchema 开关，经核实必要后纳入）
> 提交类型：`chore(M8): ...`

## 目标

消除会误导后续维护者（人或 AI）的过时信息，开启 Room 迁移所需的 schema 导出，让文档与代码事实一致。

## 背景

1. `util/Constants.kt:27-29`：`UIS_SIGN_KEY` 注释写"真实密钥待真机抓包验证，当前为占位值"，但线上认证一直正常——注释与事实矛盾（值与 `MERCHANT_KEY` 相同是既成事实，本模块不改值）。
2. `di/AppModule.kt:69`：Room `fallbackToDestructiveMigration()` 已在 bugs.md 记录。最小改善 = 开启 schema 导出，为将来写正式迁移创造条件（本模块**不写迁移、不去掉 fallback**——那属于行为变更，稳定优先）。
3. 本地 png 遗留问题（11 个 gitignored 文件引发构建卡点、8 个已因备份覆盖丢失）需要书面记录处置建议，处置权在用户。
4. `agent_memory/bugs.md` 与本计划的交叉引用需要固化，防止后续会话丢上下文。

## 前置条件

M0~M7 完成（文档要引用它们的实际提交）。

## 任务清单

- [ ] 1. `Constants.kt`：`UIS_SIGN_KEY` 上方注释改为"// --- UIS Sign 密钥（HMAC-SHA512）---  生产环境验证可用（与 MERCHANT_KEY 同值）；勿改动，改动会导致 CAS 认证失败"。
- [ ] 2. `app/build.gradle.kts`：ksp 参数加 `room.schemaLocation`（`android { defaultConfig {} }` 外的 ksp 块：`ksp { arg("room.schemaLocation", "$projectDir/schemas") }`；若写法与现有 ksp 配置冲突，以编译通过为准做最小调整）。编译后确认 `app/schemas/` 生成了 schema json 并一并提交。
- [ ] 3. `agent_memory/bugs.md`：Room 条目状态补注"已开启 schema 导出（M8），正式迁移待未来版本"；png 遗留条目写明"处置建议：备份目录 D:/Reasonix/tmp/watervalve_png_backup/ 中 3 个幸存文件确认不再需要后删除，或用 dwebp 从 .webp 重新生成——由用户决定"。
- [ ] 4. `README.md`（若仓库有则更新，无则跳过并在报告注明）：加一节"开发者须知"，指向 `plan/00-MAIN-AGENT.md` 与 `agent_memory/`，说明模块化修复计划的用法。
- [ ] 5. 本计划目录 `plan/` 不加入 .gitignore（作为项目资产保留），确认 `git status` 中 plan/ 与 schemas/ 均可见。

## 验证方式

- 编译通过；`:app:testDebugUnitTest` 全绿。
- `git status` 可见 `app/schemas/**/*.json` 新文件。
- `grep -n "占位" app/src/main/java/com/hgu/watervalve/util/Constants.kt` 无结果。

## 完成定义（DoD）

- [ ] 注释纠偏、schema 导出、bugs.md/README 更新完成
- [ ] 编译 + 单测通过
- [ ] 已 commit：`chore(M8): UIS_SIGN_KEY 注释纠偏、开启 Room schema 导出、文档同步`
- [ ] progress.md 中 M8 已勾选

## 禁止事项

- 禁止改任何密钥值、URL 值。
- 禁止去掉 `fallbackToDestructiveMigration()`、禁止写 Room 迁移类（行为变更，超出本计划）。
- 禁止删除/移动任何 png 或备份目录。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：项目规范化小改动。允许改：
app/src/main/java/com/hgu/watervalve/util/Constants.kt（仅注释）
app/build.gradle.kts（仅加 ksp room.schemaLocation）
agent_memory/bugs.md（两处状态补注）
README.md（追加"开发者须知"一节，若无此文件则跳过并注明）

改动 1：Constants.kt 中 UIS_SIGN_KEY 的注释（含"Phase 3: 真实密钥待真机抓包验证，当前为占位值"）整段替换为：
  // --- UIS Sign 密钥（HMAC-SHA512）---
  // 生产环境验证可用（与 MERCHANT_KEY 同值）；勿改动，改动会导致 CAS 认证失败
改动 2：app/build.gradle.kts 在 ksp 配置处加 arg("room.schemaLocation", "$projectDir/schemas")（项目已用 ksp 生成 Room/Hilt 代码；若 ksp 块不存在则新建 ksp { } 顶级块）。改完编译一次，确认 app/schemas/ 下生成了 json 文件。
改动 3：agent_memory/bugs.md：Room 条目状态改为"改善中（已开启 schema 导出，正式迁移待未来版本）"；风险区补一行 png 处置建议（备份在 D:/Reasonix/tmp/watervalve_png_backup/，删除或从 webp 重新生成由用户决定）。
改动 4：README.md 末尾追加：
  ## 开发者须知
  - 模块化修复计划见 plan/00-MAIN-AGENT.md（主 Agent 流程）与 plan/M0~M9（各模块最小任务，可直接交给 AI 子代理执行）。
  - 进度看板：agent_memory/progress.md；已知问题：agent_memory/bugs.md。

验证：
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
两者通过，且 git status 中能看到 app/schemas/ 新文件。

报告：各文件改动摘要、schema 生成结果。不要 git commit。禁止改密钥/URL 值，禁止动 fallbackToDestructiveMigration。
```

## 回滚

`git revert <本模块commit>`。
