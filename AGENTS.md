# WaterValve（河滴答@一键开阀器）— Agent 项目指南

校园饮水机一键开阀 Android 客户端：原生层完成 CAS→UIS→UWC 认证拿 Token，WebView 加载学校 SPA（`uwc_webapp`）开阀页并注入 Token/企业微信 Mock，`h5call://` 协议双向桥接。仓库：https://github.com/hcei/WaterValve

## 快速上手：用 CodeGraph 查代码

本项目已建好代码图谱索引（`.codegraph/`，文件改动自动同步）。**优先用 codegraph 检索，不要盲 grep**：

```sh
D:/Reasonix/npm-global/codegraph.cmd explore "认证流程"   # 自然语言定位，返回源码+调用链+影响面
D:/Reasonix/npm-global/codegraph.cmd callers <symbol>    # 查调用者 / callees 被调用者 / impact 影响分析
D:/Reasonix/npm-global/codegraph.cmd status              # 索引状态；结果异常时先看这里
```

索引为空或损坏时在项目根目录重建：`codegraph init`。

## 代码地图（概览）

- 包名 `com.hgu.watervalve`，代码在 `app/src/main/java/com/hgu/watervalve/`
- `ui/`：Compose 界面（navigation 路由图、login/home/valve/record、webview）
- `data/remote/`：Retrofit 三实例（@UwcClient/@SyncClient/@GitHubClient，见 `di/AppModule.kt`）、`crypto/UwcCrypto.kt`（TripleDES+签名）、`cookie/SessionCookieJar.kt`
- `data/repository/`：AuthRepository（认证三步链）/ DeviceRepository / DeviceSyncRepository / UpdateRepository / **ValveControlRepository（在线开阀 openValueOnline + 登录态自愈）**
- `data/local/`：Room（`watervalve.db` v4）+ DataStore（`SessionManager.kt`）
- `worker/`：TokenRefreshWorker（12h 刷 UWC Token）、UpdateCheckWorker（48h 查更新）
- `notification/`：流体云 Notifier / ActionReceiver（ColorOS 16 Live Updates）
- `widget/`：两个 Glance 桌面小组件——列表 Widget（`ValveWidget`，点行 deep-link 开阀页）与**单设备直开小组件**（`ValveDirectWidget` + `ValveDirectClickActivity` 点击中转 + `ValveDirectWidgetConfigActivity` 选设备 + `ValveDirectWidgetStore` 按 appWidgetId 存绑定/状态 + `ValveDirectPinActivity` 添加引导页）
- `util/Constants.kt`：全部 URL/密钥/UA 常量（改动高频事故点）
- `sync_server/main.py`：Flask 后端（PythonAnywhere），设备云同步 + Release 代理

## 关键规则（违反会出 Bug）

1. WebView UA 用普通 Chrome Android（`Constants.USER_AGENT`），绝不用微信 UA。
2. 路径区分：SPA 前端 `uwc_webapp/`（无下划线）vs API 后端 `uwc_web_app/`（有下划线）。
3. UWC API 逻辑全部在 Kotlin 原生层完成，不交给 WebView，不注入微信 bridge。
4. 设备发现走 QR 扫码，不是 BLE（BLE 为预留能力）。
5. WorkManager 默认初始化器必须禁用（HiltWorker）。
6. 应用更新走 GitHub Releases 多源下载，Release body 用 `[FORCED]` 标记强制更新；APK 命名 `xiaohedida_v[版本号].apk`。
7. **桌面小组件点击不要用 `actionRunCallback`**（ColorOS 拦截广播），要用 Activity 中转；中转页必须 `Theme.NoDisplay`（透明主题会把 App 任务顶到前台）；**不要用 `requestPinAppWidget`**（ColorOS 15 确认页 ~130ms 自毁）。
8. 服务器按**单会话**校验登录：任何后台任务用 UWC Token 前，遇登录类错误必须先 `refreshUwcToken()` 再重试，不能假设本地 token 仍有效。
9. **流体云（ColorOS 16 / Android 16 Live Updates）四要件缺一不可**：ProgressStyle（具体进度值，不能不定进度）+ `setOngoing(true)` + Manifest 声明 `android.permission.POST_PROMOTED_NOTIFICATIONS`（字符串权限，SDK 无常量）+ 通知 extras 写 `android.requestPromotedOngoing=true`。`canPostPromotedNotifications()` 在 ColorOS 恒 false 属误报，**不可做发送前预检**；流体云卡片只渲染一个 action；App 前台时胶囊被系统抑制（回桌面/锁屏才可见）。详见 `HANDOVER-2026-08-30-fluid-cloud.md`。
10. **发版分线**：widget 线版本号奇数、流体云线偶数，versionCode 全局递增；测试包一律 `--prerelease` 且不加 `[FORCED]`；主工作区与另一会话共用时，发布构建必须在独立 worktree 完成。

## 记忆维护（主动执行）

- 非简单任务开始前，主动读取 `agent_memory/context.md`、`progress.md`、`bugs.md`。
- 阶段完成、方向变化、失败尝试、合并或发版完成，以及发送任务最终答复前，必须主动更新相关记忆文档，**无需用户提醒**。
- `context.md` 记录当前有效上下文；`progress.md` 记录结果、验证、待办和阻塞；`bugs.md` 记录已确认的问题与风险。无变化的文件无需重复写入，不把历史记录当当前状态。
- 收尾必须核对文档已实际写入，关键版本、提交、分支、产物路径及已验证/未验证事项一致；不得只口头承诺更新。文档过长时先摘要并归档旧内容，不记录令牌、密码等秘密。
## 构建与版本

- 版本号在 `app/build.gradle.kts`（versionCode/versionName，发版手动改）。
- 一键构建：`build_phase1.bat`（JDK 21 路径已在脚本内），测试：`run_tests_phase2.bat`。
- 单元测试输出 APK：`app/build/outputs/apk/debug/app-debug.apk`（无独立签名配置）。
