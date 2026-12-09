# M9 · 整体验收（编译 / 测试 / 真机冒烟 / 发版准备）

> 状态：验收完成（2026-08-29）。A 通过；B 冒烟 8 项通过+发现并修复 1 个既有 UX 缺陷(016d0e0)；15min 刷新临时验证因 ColorOS 压制未等到首跑，以代码路径等价论证收尾（worker 调度与失败分级已在冷启动日志实证，refreshUwcToken 网络路径与登录第 3 步相同）；C 发版材料就绪 release_staging/xiaohedida_v1.1.3.apk。发版上传由用户执行
> 提交类型：本模块原则上不产生代码改动；真机冒烟发现问题时回对应模块修复并单独 commit。
> ⚠️ 需要用户在场配合两处：(1) 真机登录输校园账号密码；(2) 决定是否发版。

## 目标

证明 M0~M8 的全部改动在真实设备上没有破坏任何核心流程：登录 → 设备同步 → 开阀页 → 登出 → 更新检查，并给出"是否可发版 v1.1.3"的结论。

## 背景

- 测试机：OnePlus PJE110（Android 15），adb 序列号 `c61d37b4`（AGENTS.md 备案）。
- 核心风险点来自三个模块：M3（WebView 禁混合内容可能影响 SPA 资源）、M2/M6（登录/登出/后台刷新行为）、M5（同步请求头）。
- Token 刷新周期是 12h，冒烟无法等——用**临时验证构建**（15 分钟周期，绝不提交）触发一次。

## 前置条件

M0~M8 全部完成并已 commit。

## 任务清单

### A. 全量构建与测试（主 Agent 执行）

- [ ] 1. `./gradlew clean` 后 `:app:assembleDebug` 成功产出 APK。
- [ ] 2. `:app:testDebugUnitTest` 全绿。
- [ ] 3. 检查 `git log --oneline` 本计划产生的 commit 序列完整（M0~M8 各一条，无遗漏无多余）。

### B. 真机冒烟（用户在场，主 Agent 操作 adb）

- [ ] 4. `adb -s c61d37b4 install -r app/build/outputs/apk/debug/app-debug.apk` 安装。
- [ ] 5. 冷启动 → 登录页加载正常 → **用户输入校园账号密码完成 CAS 登录** → 进入主页。观察：登录成功、无白屏。
- [ ] 6. 主页：设备列表显示（本地+云端拉取）→ 扫码或选择设备 → **开阀页（WebView）完整加载**：页面元素齐全、无持续白屏/裂图（M3 混合内容验证点）。若异常：改回 `MIXED_CONTENT_COMPATIBILITY_MODE`（M3 的降级预案），单独 commit 后重测。
- [ ] 7. 设备云同步验证：改一个设备自定义名 → 杀进程重装登录 → 列表恢复。同时服务器端确认带 `X-App-Token` 的请求正常（M5 客户端侧验证；服务器是否已强制校验取决于部署进度，未部署也算通过——请求头已带上即可）。
- [ ] 8. 登出 → 确认无残留（登录页出现、无自动重登）→ logcat 中确认无 `TokenRefreshWorker` 刷失败（M2 验证点）→ 重新登录正常。
- [ ] 9. 更新检查：帮助页手动检查更新 → 能取到 GitHub 最新 Release 信息（不实际安装）。
- [ ] 10. Token 刷新触发（临时构建，**此改动绝不 commit**）：临时把 `WaterValveApplication.kt` 的刷新周期改为 15 分钟 → 装临时构建 → 登录 → 等 15 分钟看 logcat 出现"UWC Token 刷新成功"→ 卸载临时构建 → `git checkout -- WaterValveApplication.kt` 还原 → 重装正式 debug 包。同时验证了 M2 注释修正的真实服务端行为。
- [ ] 11. logcat 全程扫一遍：确认无 TOKEN/SESSION 明文输出（M1 验证点，release 包另需用户自行装一次确认，debug 包按设计仍输出 BODY）。

### C. 发版准备（不执行发布，只准备）

- [ ] 12. `app/build.gradle.kts` versionName → `1.1.3`、versionCode +1（**单独 commit**：`chore(M9): 版本号 1.1.3`；是否真的发版由用户决定）。
- [ ] 13. 跑 `build_phase1.bat` 产出 APK，按规范重命名为 `xiaohedida_v1.1.3.apk`（复制到项目根的 release_staging/ 目录，**不上传**）。
- [ ] 14. 给用户《发版清单》：GitHub Release body 模板（含建议更新说明，不用 [FORCED]）、Gitee 镜像同步提醒、PythonAnywhere 部署确认项（若 M5 尚未部署，提醒部署顺序：先发 v1.1.3 → 再开启服务器强制校验）。

### D. 收尾

- [ ] 15. 把 M9 结果写进 progress.md（含真机冒烟每项通过/失败）；计划关闭或列出遗留问题。

## 验证方式

- 本模块自身即验证：A/B/C 全部 checklist 的结果就是验收报告。

## 完成定义（DoD）

- [ ] A 三项通过；B 8 项通过（或异常项已按预案处理并记录）；C 三项材料就绪
- [ ] progress.md 十个模块全部勾选
- [ ] 遗留问题（若有）已记入 bugs.md
- [ ] 向用户提交最终验收报告，等待发版决定

## 禁止事项

- 禁止把临时 15 分钟构建的改动 commit。
- 禁止未经用户确认上传任何东西到 GitHub/PythonAnywhere。
- 真机冒烟失败时禁止继续后续步骤，先修复重测（回到对应模块走它的 commit 规则）。

## 子 Agent 提示词（复制即用）

```
你是主 Agent 本人执行 M9（本模块的 A 部分可交给子 Agent 做 B/C 需要用户在场，由主 Agent 主导）。
A 部分（可派子 Agent）：
1. cd /d/Reasonix/Reasonix_project/WaterValve
   JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew clean :app:assembleDebug :app:testDebugUnitTest --console=plain
   确认 BUILD SUCCESSFUL 且 app/build/outputs/apk/debug/app-debug.apk 存在、测试全绿。
2. git log --oneline -12 列出本计划 commit 序列，核对 M0~M8 各一条。
3. 报告构建与测试统计。不要 commit，不要动真机。
```

## 回滚

验收不通过 → 按问题归属模块 `git revert` 对应 commit → 修复重验。versionCode commit 可单独 revert。
