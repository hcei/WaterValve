# M0 · 编译修复（最高优先，阻塞一切）

> 状态：- [x] 已完成（2026-08-29，commit eb9c102，主 Agent 验证通过）
> 提交类型：`fix(M0): ...`

## 目标

让 master 分支恢复可编译。当前 `HomeViewModel.kt` 引用了两个不存在的符号，`compileDebugKotlin` 报 5 处 `Unresolved reference`。

## 背景（问题与证据）

- v1.1.2（commit `21074fc`）在 `HomeViewModel.kt` 第 14、169、171、184、186 行使用了：
  - `import com.hgu.watervalve.data.repository.DeviceSyncRepository.BannedException`
  - `sessionManager.setBanned(true)`
- 但这两个定义只存在于分支 `codex/ios-kmp-ci-proof` 的提交 `24f3147`，master 上没有。
- 2026-08-29 已实测编译失败（5 处未解析引用）。

## 前置条件

无（本模块是其他一切模块的前提）。

## 任务清单

- [ ] 1. 查看参考实现：`git show 24f3147:app/src/main/java/com/hgu/watervalve/data/repository/DeviceSyncRepository.kt`（内含嵌套类 `BannedException`）和 `git show 24f3147:app/src/main/java/com/hgu/watervalve/data/local/datastore/SessionManager.kt`（内含 `BANNED` key / `banned` flow / `setBanned()`，约 7 行）。
- [ ] 2. 把上述缺失定义照参考实现补回 master 的 `DeviceSyncRepository.kt` 和 `SessionManager.kt`（以分支实现为准，不自行发明 API 形状；master 上这两个文件的现有内容一行都不许动）。
- [ ] 3. 运行编译验证（命令见主 Agent 文件 §6），确认 5 处报错全部消失。
- [ ] 4. 运行现有单元测试确认无回归。

## 验证方式

- `:app:compileDebugKotlin` 通过（BUILD SUCCESSFUL）。
- `:app:testDebugUnitTest` 全绿。

## 完成定义（DoD）

- [ ] 两个文件补齐定义，无其他文件改动
- [ ] 编译 + 单测通过
- [ ] 已 commit：`fix(M0): 补齐 BannedException 与 setBanned，修复 master 编译失败`
- [ ] progress.md 中 M0 已勾选

## 禁止事项

- 禁止改 `HomeViewModel.kt`（引用方是对的，缺的是定义方）。
- 禁止从该分支 merge/cherry-pick 整个提交（会带入无关改动），只允许照抄缺失的几行。
- 禁止顺手改任何命名、注释风格。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：修复 master 编译失败，只做以下事，禁止扩大范围。

问题：app/src/main/java/com/hgu/watervalve/ui/home/HomeViewModel.kt 引用了
DeviceSyncRepository.BannedException 和 sessionManager.setBanned(true)，但定义缺失（存在于分支 codex/ios-kmp-ci-proof 的提交 24f3147）。

步骤：
1. 执行 git show 24f3147:app/src/main/java/com/hgu/watervalve/data/repository/DeviceSyncRepository.kt 和
   git show 24f3147:app/src/main/java/com/hgu/watervalve/data/local/datastore/SessionManager.kt，
   找到 BannedException 嵌套类、BANNED DataStore key、banned flow、setBanned() 的实现。
2. 把这些定义原样补进 master 上对应的两个文件（DeviceSyncRepository.kt、SessionManager.kt）。
   除新增这几行外，两个文件的既有内容一个字符都不许改。禁止改 HomeViewModel.kt。
3. 验证：
   cd /d/Reasonix/Reasonix_project/WaterValve
   JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
   JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
   两者都必须成功。若编译报 mipmap 重复资源错误（ic_launcher.png 与 .webp 冲突），报告给主 Agent，不要自行删文件。
4. 报告：改了哪两个文件、各加了几行、编译与测试输出结论。不要执行 git commit（主 Agent 负责）。
```

## 回滚

`git revert <本模块commit>`；或手工删除补入的几行。
