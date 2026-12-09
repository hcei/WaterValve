# 分支 `refactor/liquid-glass-ui` 合并前全仓深度优化审计与待办清单

> **基线**：`refactor/liquid-glass-ui`（基于 `master@574228b` / `v1.1.16-beta`，`versionCode 22`；正式版 `Latest` 仍为 `v1.1.3`）  
> **审计范围**：全量覆盖 Android 客户端（`ui/glass/`、`ui/home/`、`ui/login/`、`ui/valve/`、`ui/record/`、`ui/update/`、`ui/navigation/`、`ui/webview/`、`data/local/`、`data/remote/`、`data/repository/`、`notification/`、`widget/`）、Python 后端与管理台（`sync_server/`）、构建与发布配置（`app/build.gradle.kts`、`settings.gradle.kts`、`AndroidManifest.xml`、备份规则与仓库卫生）。  
> **已于本轮提前完成**：
> 1. 固化 `[TabBar]`（14 项）、`[Menu]`（13 项）、`[Transition]`（9 项）、`[Modal]`（7 项）共 43 项真机调优默认参数（见 `ui/glass/GlassTokens.kt`）。
> 2. 收紧正式版（`!BuildConfig.DEBUG`）门控：连续点击版本号不再解锁开发者选项、UI 不再渲染 `DeveloperOptionsCard`、冷启动不再从 `ui_prefs` 水合旧调参（始终严格使用代码固化参数）；Debug 包保留全部调参能力（见 `GlassTokens.kt`、`MainActivity.kt`、`SettingsTab.kt`）。
> 3. **Batch A（合并前 P0 止血，2026-12-09 已完成本地开发与验证）**：客户端 P0 #5–#18 全部修复落地，Release 开启 R8 混淆与资源裁剪、`SYNC_BUILD_TAG` 移除、根杂物清理、12-08 交接文档归档；`sync_server/` 本地修复 P0 #1–#4 并跑通 9/9 单测。
> 4. **Batch B（合并前核心性能跃升 + 服务端线上部署，2026-12-09 已完成）**：完成 B1–B4 客户端与服务端核心性能优化、Room `v4 → v5` 无损 `MIGRATION_4_5`（加索引且保留老版本用户数据）、`UpdateRepository` 复用客户端与 `@UwcClient` `callTimeout`、`sync_server` SQLite WAL/读节流/UTC+8 统计与防惊群修复并部署 PythonAnywhere 线上验证通过。
> 5. **Batch C（瘦身重构 + 单测补齐 + 真机 R8 Release 验收，2026-12-09 已完成）**：删除 `ui/webview/` 4 个死包文件、下线 `LoginRoute`/`RecordRoute` 及兼容壳、清理死参数与 `@Deprecated` 方法；`GlassTokens.kt`+`SettingsTab.kt` 完成 4 组 43 项调参表驱动重构（净减 368 行且保留全部默认参数/序列化兼容/正式版门控）；抽取 `toStrokePathSafe()`、`AuthSessionStore.resolveStudentId()`、`ValveControlRepository.executeEncryptedWithRetry`（兼容 Gson `1.0` 与 HTTP 401/403/`token失效`）、`UwcCrypto` 安全 JSON 解析、`AppSessionCleaner` 复用 `CasCookieHarvester`、`LoginFormState` 转 `data class` 及补齐 `CancellationException` 重抛。Android `16` 文件 **`156` 用例**、`sync_server` **`10/10`**、Debug（`47,888,148` B）/ Release R8（`25,594,225` B + `lintVitalRelease`）与静态红线全绿；真机 `c61d37b4`（PJE110，`1264×2780`）覆盖升级 `versionCode 22` 成功，冷启动 3 次 `TotalTime` 458/334/395ms（最快 334ms）、滑动与切 Tab 271 帧 Janky `3.32%`、`0 Missed Vsync`、GPU 95th `10ms`、进程 `pid 13364` 零崩溃/零迁移报错。即将提交并合入 `master`。

---

## 执行摘要与风险总览

本次审计跳出既有性能优化清单，围绕 **①1000 倍性能极限、②删掉一半代码保功能、③全量边界条件与逻辑漏洞、④无限时间下的架构重构、⑤顶级工程打磨与测试/卫生** 五大维度对 `refactor/liquid-glass-ui` 进行了全仓逐行复核，并完整并入既有待办优化项（[HANDOVER-2026-12-08-auth-glisse-modal.md](../HANDOVER-2026-12-08-auth-glisse-modal.md) 第 5 节及 `agent_memory/progress.md` 待办）。

| 模块领域 | P0（合并前阻断/必修） | P1（高优性能/边界） | P2（精简/打磨/测试） | 核心焦点 |
| :--- | :---: | :---: | :---: | :--- |
| **安全与后端（`sync_server/` + 鉴权）** | 5 | 2 | 2 | 静态 Token IDOR、无上限载荷 DoS、缺 CSRF/限流、`GET /` 路由遮蔽、`-beta` 下载 400、小组件绕过封禁 |
| **认证 / 加密 / 导航（`cas/` + `security/`）** | 5 | 4 | 3 | `KeystoreCrypto` 连坐重建、`SessionCookieJar` 幽灵写回、5 次非原子落盘、`singleTop` 缺失、WebView 白名单缺失 |
| **UI 渲染 / 动效 / 相机（`ui/glass/` + `camera/`）** | 7 | 8 | 3 | `resetImmediate` 动画失效、`GlassModal` 打断卸载、返回键真空、4 路并发模糊、120Hz 重组、`QrCodeScanner` 泄漏 |
| **数据同步 / 开阀 / 工程卫生** | 2 | 4 | 3 | 离线删除复活、锁外置脏丢写、`closeValueOnline` 误判停水、`SYNC_BUILD_TAG`/根杂物/Release 混淆关闭 |

---

## 一、合并前阻断红线（P0 — 强烈建议合入 `master` 前解决）

### A. 安全、后端与封禁闭环

1. **后端水平越权（IDOR）+ 无载荷上限 DoS + 非原子 APK 上传**
   - **位置**：`app/src/main/java/com/hgu/watervalve/util/Constants.kt:52`、`sync_server/main.py:345-360, 471-508, 976-998`
   - **根因**：① `SYNC_AUTH_TOKEN` 明文硬编码在客户端与仓库中，`/api/devices/<user_id>`、`/api/usage/<user_id>`、`/api/account/<user_id>/status` 仅校验静态共享头 `X-App-Token`，未校验请求者身份与 `user_id` 归属；② Flask 未设 `MAX_CONTENT_LENGTH`，`save_devices` 不限 `devices` 数量与体积，可被写入海量垃圾 JSON 撑爆 PythonAnywhere 磁盘；③ `admin_upload_apk` 先 `file.save(target)` 落盘后再校验 `size > MAX_APK_BYTES`，且覆盖同名 APK 非原子写。
   - **方案**：立即配置 `MAX_CONTENT_LENGTH = 82 * 1024 * 1024`、`save_devices` 强制校验体大小 ≤ 128KB 与设备数 ≤ 100 含字段白名单截断、APK 上传改流式限额写临时文件再 `os.replace`；中长期取消纯静态 Token 信任（见第四节）。

2. **管理台安全防线缺口（无 CSRF、无爆破限流、缺 `SESSION_COOKIE_SECURE`、全站 `CORS *`）**
   - **位置**：`sync_server/main.py:93-110, 369-378, 411-419, 588-598, 1001-1015`
   - **根因**：① 漏配 `SESSION_COOKIE_SECURE=True`；② 全站（含 `/api/admin/*`）返回 `Access-Control-Allow-Origin: *`；③ Cookie 鉴权写接口（封禁、删设备、上传 APK、改更新信息）无 CSRF/同源 `Origin` 校验，且 `admin_update_info` 使用 `request.get_json(force=True)` 忽略 `Content-Type`；④ `/api/admin/login` 无速率限制可无限枚举密钥；⑤ 未配 `ADMIN_SESSION_SECRET` 时派生自 `ADMIN_KEY` 或随机生成导致多 worker 互踢。
   - **方案**：CORS 仅对客户端公开 API 开放；管理写接口增加同源 `Origin/Host` 校验或 CSRF Token；`/api/admin/login` 增加失败窗口限流；生产强制 `SESSION_COOKIE_SECURE=True` 与独立 `ADMIN_SESSION_SECRET`。

3. **Flask 根路径路由遮蔽 Bug：`GET /` 被 `handle_options` 劫持返回空 204**
   - **位置**：`sync_server/main.py:425-435`
   - **根因**：第 425 行 `@app.route("/", defaults={"path": ""})` 漏传 `methods=["OPTIONS"]`（仅 426 行传了），默认注册 `GET/HEAD/OPTIONS` 并排在 `health()`（431 行）之前，导致 `GET /` 命中 `handle_options` 返回 `("", 204)`，根健康检查失效。
   - **方案**：425 行补齐 `methods=["OPTIONS"]`，并在 `test_main.py` 补充 `GET /` 返回 200 JSON 断言。

4. **`/api/release/apk` 拒收预发布 Tag（`-beta` 必 400）+ 非法空 `Content-Length` + 连接泄露 + 漏依赖**
   - **位置**：`sync_server/main.py:1060-1086`、`sync_server/requirements.txt:1`
   - **根因**：① `1061` 行正则 `r"v?\d+(\.\d+)*"` 不支持 `-beta`/`-rc1` 后缀，当前 `1.1.16-beta` 走代理必 400；② `1084` 行在无上游 `Content-Length` 时写入空字符串头，易触发 WSGI/反代异常；③ 流式 `Response(resp.iter_content(...))` 未在生成器 `finally` 关闭 `resp`；④ `requirements.txt` 漏写 `main.py:49` 导入的 `requests`。
   - **方案**：正则放宽至 `r"v?\d+(\.\d+)*(?:-[A-Za-z0-9.]+)?"`；仅当上游返回合法数值时透传 `Content-Length`；用 `stream_with_context` + `try/finally: resp.close()`；`requirements.txt` 补充 `requests>=2.31.0`。

5. **封禁体系绕过口：桌面直开小组件完全不检封禁、开阀前校验 Fail-Open**
   - **位置**：`app/src/main/java/com/hgu/watervalve/widget/ValveDirectClickActivity.kt:102-125`、`app/src/main/java/com/hgu/watervalve/ui/valve/ValveViewModel.kt:190-205`、`app/src/main/java/com/hgu/watervalve/data/local/AppSessionCleaner.kt:64-67`
   - **根因**：① `ValveDirectClickActivity` 直接调用 `openValveOnline(sn)`，完全不读 `sessionManager.isBanned`、不调 `verifyNotBanned`、不上报 `reportWaterUsageAsync`，被封账号可通过小组件永久绕过封禁且管理台无记录；② `ValveViewModel` 使用 `withTimeoutOrNull(2_500L)` 遇超时或异常静默放行，屏蔽域名即可绕过且正常弱网每次开阀多等 2.5s；③ 退登 `AppSessionCleaner` 未清理 `ValveDirectWidgetStore`（`widget_direct`）也未刷新桌面小组件，切换账号后仍残留上一账号绑定设备。
   - **方案**：小组件开阀统一经由共享封禁检查与用水上报通道；`AppSessionCleaner` 同步清理 `widget_direct` 并刷新小组件；明确弱网缓存签名窗口或并发验证策略而非纯静默跳过（注意：合入前修改 `widget/` 需明确纳入范围）。

### B. 认证、加密与导航状态机

6. **`KeystoreCrypto` 单点泛型解密异常重建共享主密钥，引发认证库与风控库“连坐雪崩清库”**
   - **位置**：`app/src/main/java/com/hgu/watervalve/data/local/security/KeystoreCrypto.kt:63-92, 145-153`、`SessionManager.kt:196-201`、`LoginAttemptGuard.kt:250-264`
   - **根因**：① `SessionManager` 与 `LoginAttemptGuard` 共用同一 Alias `"watervalve_master_aes_key_v1"`；② `decrypt()` 捕获任意 `Exception`（含单条密文截断、Keystore 瞬态 IPC 故障）即调 `resetKeyAliasSafely()` 删除重建主密钥，导致另一模块所有原本完好的密文下次读取全抛 `AEADBadTagException` 触发连锁清库；③ `encrypt()` 对非 `GeneralSecurityException` 运行时异常将 `cachedAvailability` 永久置 `false`，导致整进程生命周期退化为纯内存旁路并主动删磁盘密文（`SessionManager.kt:289`）。
   - **方案**：仅在明确的永久性密钥失效异常（`KeyPermanentlyInvalidatedException`/`UnrecoverableKeyException`）时重建或隔离双 Alias；`decrypt()` 失败仅返回空由调用方清理坏键，不自动销毁主密钥；`cachedAvailability` 仅缓存不可恢复的硬件缺失。

7. **`SessionCookieJar` 绕过 `sessionEpoch` 退登“幽灵写回” + `init` 无互斥 + Host 匹配过宽**
   - **位置**：`app/src/main/java/com/hgu/watervalve/data/remote/cookie/SessionCookieJar.kt:49-67, 80, 105-107`
   - **根因**：① `saveFromResponse()` 在孤立 `CoroutineScope` 异步调用 `saveSessionCookie()`，不受 `AuthRepository.sessionEpoch` 约束，登录与退登并发时可能晚于 `clearAuthSession()` 落盘旧账号 `SESSION`；② `init` 恢复协程与新写入无锁同步；③ 第 80 行 `!url.host.contains("ykt.hgu.edu.cn")` 可被构造域名（如 `ykt.hgu.edu.cn.evil.com`）绕过。
   - **方案**：移除 `SessionCookieJar` 孤立协程写盘，改为由 `AuthRepository` 在 `sessionEpoch` 校验通过后与其它凭据同事务写入；Host 校验改为 `url.host.equals(Constants.YKT_HOST, ignoreCase = true)`。

8. **`AuthRepository` 5 次非原子落盘破坏 `sessionEpoch` + 登录/刷新缺互斥引发单会话互顶 + 退登未取消飞行中协程**
   - **位置**：`app/src/main/java/com/hgu/watervalve/data/repository/AuthRepository.kt:71-80, 196-221, 396-421`、`app/src/main/java/com/hgu/watervalve/ui/login/LoginViewModel.kt:147-158`
   - **根因**：① `authenticateInternal()` 在 `196` 行校验 `sessionEpoch` 后连续执行 **5 次独立 `dataStore.edit`**（含重复写 `REMEMBERED_STUDENT_ID`），期间若退登会残留半截会话；② `authenticate()` 未加 `refreshMutex`，若后台 `TokenRefreshWorker` 或小组件正在执行 Level 0-B 静默换票，前台登录并行发 `loginByToken` 会直接互顶失效；③ `LoginViewModel.resetForFreshLogin()` 未取消飞行中的登录/短信协程，退登重置后旧结果仍可污染状态。
   - **方案**：`AuthSessionStore` 提供单事务原子落盘方法 `saveAuthenticatedSession(...)`；`authenticate()` 与 `refreshUwcToken()` 共用互斥锁并写前复核 `sessionEpoch`；`LoginViewModel` 持有 `authJob` 并在重置时 `cancel()`。

9. **`MainActivity` 缺 `singleTop` 导致 Widget 热启重建而非 `onNewIntent`，配置重建重复消费 Deep-Link**
   - **位置**：`app/src/main/AndroidManifest.xml:43-55`、`MainActivity.kt:39, 71-86`、`ui/navigation/AppNavigation.kt:68-104, 133-139`
   - **根因**：① `MainActivity.kt:71` 注释假定为 `singleTop`，但 Manifest 未配置 `android:launchMode="singleTop"`，Widget Intent 也未带 `FLAG_ACTIVITY_SINGLE_TOP`，导致点击总是销毁重建 Activity；② `onCreate` 无条件消费 `intent` 且不清理 extra，旋转/深色模式切换重建后会重复弹出开阀页；③ 退登未清空挂起的 `pendingDeviceId`/`pendingQrContent`，换号登录后跳入旧账号设备。
   - **方案**：Manifest 增加 `android:launchMode="singleTop"`；仅 `savedInstanceState == null` 时消费初始 Intent 并移除 extra；将挂起 Deep-Link 收归 `StartupViewModel` 并在退登时清空。

10. **`CasWebViewFallback` 缺 HTTPS/Host 白名单、`ticket` 漏拦多参数与未 `stopLoading()`**
    - **位置**：`app/src/main/java/com/hgu/watervalve/ui/login/CasWebViewFallback.kt:275, 452-486`
    - **根因**：① 未限制导航 Scheme/Host 白名单；② `substringAfter("?ticket=")` 在 `ticket` 非首个查询参数（`?a=1&ticket=ST-...`）时完全漏拦；③ `onPageStarted` 拦截命中时未立即 `view?.stopLoading()`，WebView 可能抢先发出请求消耗一次性 `ST-` 票据。
    - **方案**：用 `Uri.parse(url).getQueryParameter("ticket")` 拦截；添加 HTTPS 与学校域名白名单；命中即调 `view?.stopLoading()`。

### C. 数据同步与 UI 交互正确性

11. **双端云同步一致性漏洞：离线删除复活、锁外置脏丢写、JSON 脏数据二次 NPE**
    - **位置**：`app/src/main/java/com/hgu/watervalve/data/repository/DeviceSyncRepository.kt:70-74, 117-134, 285, 311-326`
    - **根因**：① 离线删除设备后 `devicesDirty=true`，重连时 `pullFromCloud`（117-134）把所有不在本地的云端设备无条件合入 `merged` 再反推云端，导致已删设备（以及管理员后台删除的设备）复活；② `setDevicesDirty(true)` 在 `syncMutex` 锁外执行，另一协程推送结束时锁内 `setDevicesDirty(false)` 会抹掉并发新改动；③ 多端并发无版本控制；④ `normalizeDevice` 在 `device.id == null` 时 `catch` 块仍访问 `device.id` 抛二次 NPE。
    - **方案**：脏标记写入移入锁内或采用单调递增 `localMutationSeq`（仅 `pushedSeq == currentSeq` 才清脏）；`normalizeDevice` 过滤 `id.isNullOrBlank()`；引入设备 Tombstone 与版本乐观锁（见第四节）。

12. **`GlassContainerTransitionState.resetImmediate()` 未复位 `Animatable`，首次扫码后展开动画永久失效**
    - **位置**：`app/src/main/java/com/hgu/watervalve/ui/glass/GlassContainerTransition.kt:338-343`、`ui/home/MainShellScreen.kt:343-344, 358-359, 918`
    - **根因**：`resetImmediate()` 只把布尔状态置 `false`，`progressAnim` 仍停留在 `1f`、`dragXAnim/dragYAnim` 未清零。扫码成功调用 `scanTransition.resetImmediate()` 后，再次点击扫码钮调用 `expand()` 时动画从 `1f` 直接跳过，变成生硬闪现。
    - **方案**：在 `LaunchedEffect(state.isVisible)` 进入新展开周期（`!isClosing`）首帧先 `progressAnim.snapTo(0f); dragXAnim.snapTo(0f); dragYAnim.snapTo(0f)`，或提供挂起版重置方法。

13. **`GlassModal` 关闭被打断重开时 `finally` 捕获旧 `open == false` 导致误卸载**
    - **位置**：`app/src/main/java/com/hgu/watervalve/ui/glass/GlassModal.kt:181, 206-232`
    - **根因**：关闭动画途中 `open` 翻转为 `true` 重启 `LaunchedEffect`，旧协程取消进 `finally`（226 行），227 行读取旧参数快照 `if (!open)` 恒为 true，错误清零通道并设 `mounted = false`，导致重开的 Modal 瞬间消失。
    - **方案**：使用 `val latestOpen by rememberUpdatedState(open)` 判断，或仅在正常动画到达终点后卸载。

14. **扫码 / 开阀收束动画期间连按系统返回键会直接退回桌面**
    - **位置**：`app/src/main/java/com/hgu/watervalve/ui/home/QrScanScreen.kt:157`、`ui/home/MainShellScreen.kt:368-373, 971, 1005-1010`
    - **根因**：进入收束后 `isClosing = true`、`isVisible = true`，此时前景页 `BackHandler(enabled = !isClosing)` 与 `MainTabBackHandler(!hasFullscreenOverlayProvider())` 同时处于禁用态，约 300ms 窗口内所有返回键穿透至 Activity 直接退出 App。
    - **方案**：转场浮层 `isVisible` 期间始终保持 `BackHandler(enabled = state.isVisible)`（`isClosing` 时空操作吞掉连点）。

15. **`ValveViewModel.closeValve()` 关键字 `"关闭"` 误判网络/业务异常为「已停水」**
    - **位置**：`app/src/main/java/com/hgu/watervalve/ui/valve/ValveViewModel.kt:307-318`
    - **根因**：`result.message.contains("关闭")` 命中面过宽，“连接已关闭”“关闭失败”等失败响应都会误触 `alreadyStopped = true` 并复位为就绪态，存在实际未关阀持续扣费风险。
    - **方案**：收窄精确短语白名单（如 `"已关闭"`, `"未开启"`, `"无需关闭"`），并明确排除含 `"失败"`/`"连接"`/`"超时"` 的提示。

16. **`QrCodeScanner` 未关闭 `BarcodeScanner`、多码帧重复重连、无效码重绑相机黑闪**
    - **位置**：`app/src/main/java/com/hgu/watervalve/data/camera/QrCodeScanner.kt:113-130`、`ui/home/QrScanScreen.kt:318-325, 529`
    - **根因**：① 每帧 `BarcodeScanning.getClient()` 且 `stop()` 与相册解码均未调 `.close()`；② `for (barcode in barcodes)` 缺 `break`，多码帧并发触发重启动；③ 无效码调用 `scanner?.start()` 触发 `unbindAll()` + `bindToLifecycle()` 导致相机黑闪。
    - **方案**：成员级复用并统一 `close()`；首次命中后立即 `break`；暂停/恢复改用 `AtomicBoolean` 跳过分析帧，避免重建 CameraX 用例。

17. **下拉菜单宽度硬编码 `114..124.dp`，系统大字体下截断文案**
    - **位置**：`app/src/main/java/com/hgu/watervalve/ui/glass/GlassMenuMorph.kt:562, 927-928`
    - **根因**：扣除图标与内边距后文本仅剩 ~69dp，系统字体放大至 `1.15x+` 时「取消收藏」「收藏设备」必被截断。
    - **方案**：放宽为 `widthIn(min = 128.dp, max = 220.dp)` 并按文本自适应。

### D. 发版配置与仓库卫生红线

18. **移除 UI 调试标识、收紧 Release 构建配置与清理仓库根目录杂物**
    - **位置**：`app/build.gradle.kts:20, 25`、`SettingsTab.kt:440, 442`、`AndroidManifest.xml:28`、`res/xml/backup_rules.xml`、`data_extraction_rules.xml`、`.gitignore`、仓库根目录
    - **问题**：① 临时调试字段 `SYNC_BUILD_TAG = "20261209-sync2"` 直接展示在正式设置页正文；② `release` 变体 `isMinifyEnabled = false` 且无 `proguard-rules.pro`；③ 全局 `usesCleartextTraffic="true"` 无域名白名单；④ `backup_rules.xml` / `data_extraction_rules.xml` 漏排除 `databases/watervalve.db` 与 `datastore/widget_direct.preferences_pb`；⑤ 根目录堆积 11.4MB `all_log.txt`、`geometry-map-hgu-for-android-v0.8.3.zip`、无关说明文档、6 份历史交接文档、`.kotlin/errors/`、`screenshot_phase1.png`、`release_staging/*.apk` 及硬编码个人 Minecraft JRE 路径的 `build_phase1.bat`（4 个重复 `.bat`）。
    - **方案**：删除 `SYNC_BUILD_TAG`；为 `release` 启用 R8 混淆与资源裁剪；使用 `network_security_config.xml` 替代全局明文开关；补全 backup 排除列表；清理根目录临时产物并补齐 `.gitignore` 与跨机通用构建脚本。

---

## 二、维度一：性能提升 1000 倍（含原有待办清单全部事项）

> 注：标注 **`[原待办]`** 为此前 [HANDOVER-2026-12-08-auth-glisse-modal.md](../HANDOVER-2026-12-08-auth-glisse-modal.md) 第 5 节与 `agent_memory/progress.md` 已列事项；标注 **`[新增]`** 为本次全仓深挖发现的新热点。所有帧率/冷启验收均须基于 `assembleRelease`（含 ART Profile）采样 `gfxinfo` / `am start -W`。

### 1. `[原待办 P0]` `GlassModalBackdropController` 每帧触发 `MainShellScreen` 组合期重组
- **位置**：`ui/glass/GlassModal.kt:102-125`、`ui/home/MainShellScreen.kt:411-440`
- **根因**：`channels` 是 `mutableStateMapOf<Any, Float>()`。Modal 弹出/收束弹簧每帧写入 `channels[key] = value`，而 `MainShellScreen` 在**组合期**读取 `modalBackdropController.isVisible`（遍历 `channels`），导致 120Hz 动画期间整棵 `MainShellScreen` 每帧重组。
- **优化**：拆出独立的 `mutableStateOf(false)`（仅在空↔非空边界更新）供组合期显隐判断，聚合后的 `progress` 改由普通 `HashMap` + `mutableFloatStateOf` 仅在 `graphicsLayer` / `drawBehind` 阶段读取，实现 **0 重组**。

### 2. `[原待办 P0 + 深化]` `MainShellScreen` 登录 Modal 4 路并发实时模糊 + `createBackdropBlurEffectOrNull` 无缓存每帧分配 JNI `RenderEffect`
- **位置**：`ui/home/MainShellScreen.kt:434-440, 565-570, 636-641`、`ui/glass/GlassContainerTransition.kt:255-259`、`ui/glass/GlassModal.kt:291`
- **根因**：① `createBackdropBlurEffectOrNull` 无缓存，每次 `mp`/转场进度改变都新建 GPU 模糊管线；② Modal 打开时并发跑 4 路实时模糊（整屏背景 + `MainTopBar` + `MainBottomBar` + `GlassModal` 本体 `28.dp` Haze 对已模糊背景二次模糊）。
- **优化**：构建 `BackdropBlurEffectHolder` 按 `0.5px`~`1px` 量化步进缓存 `RenderEffect`；Modal 打开期间 `MainTopBar` / `MainBottomBar` 改为 `alpha` 淡隐（省 2 路全宽模糊），并评估背景高斯模糊开启时将 Modal 面板切为高质感半透冰川渐变 + `Rim Shine`（避免双重离屏模糊）。

### 3. `[新增 P0]` `GlisseGlassDropdownMenu` 变形 120Hz 全量+宿主重组、`drawBehind` 每帧新建对象、`itemRects` 无判等写
- **位置**：`ui/glass/GlassMenuMorph.kt:490-502, 533-553, 589, 705-784, 801, 832, 851, 896`
- **根因**：组合期读取 `morphAnim.value` 与 `plateHeightAnim.value` 并经 `SideEffect` 更新 `GlassOverlayHost` 触发同步重组；`drawBehind` 每帧新建 3~4 个 `Brush`、`DropletOutlineShape` 与 `BlurEffect`；`onGloballyPositioned` 无判等直接写入 `SnapshotStateMap`。
- **优化**：`evaluateMenuMorphGeometry` 改以 lambda 传入 `graphicsLayer`/`drawBehind`；遮罩改用内部 `drawBehind` 绘制（Portal 传 `scrimAlpha = 0f`）；`BlurEffect` 按 0.5px 量化缓存；`itemRects` 写入前判等。

### 4. `[新增 P0]` `glassPressStretch` + `GlassSurface` 值参数透传导致按压每帧全量重组与 `drawWithCache` 失效
- **位置**：`ui/glass/GlassPhysics.kt:55-97`、`ui/glass/GlassControls.kt:189-190`、`ui/glass/GlassOpticalLayer.kt:137-192, 289-342`、`ui/glass/GlassShader.kt:318`
- **根因**：`glassPressStretch` 使用废弃 `Modifier.composed` 且在组合期写 `state.liftProgress`；`GlassButton` 以值参数传入 `GlassSurface` 导致按压期间每帧整棵子树重组、`drawWithCache` 失效重建 `StrokePath` 和 `Brush`；且每个按压/Clear 按钮各自编译一份 `RuntimeShader(LIQUID_GLASS_AGSL)`。
- **优化**：改接 `() -> Float` / `() -> Offset` 状态读取器将高光与 AGSL 下沉到渲染层，共享单一 `ShaderHolder`；用 `Modifier.Node` / `Animatable` 替代 `composed` 组合期写状态。

### 5. `[新增 P0]` 全局单例 `SquircleShape` 单槽可变缓存反复 thrash 失效
- **位置**：`ui/glass/GlassTokens.kt:87-92, 734-772`、`ui/glass/GlassOpticalLayer.kt:435, 447-456`
- **根因**：`ListCardShape` 等全局单例仅存 1 组 `cachedSize`/`cachedOutline`，同屏多张不同高度的卡片每次调用都互相顶掉缓存并重新构建 `Path()`。
- **优化**：移除可变缓存字段改为纯 `@Immutable data class`，复用 Compose `drawWithCache` 与 `RenderNode` 自带的节点级 Outline 缓存。

### 6. `[原待办 P1]` `GlassModal` 滚动切 `Offscreen` FBO 抖动 & 软键盘弹出重排重采样
- **位置**：`ui/glass/GlassModal.kt:330-350`、`ui/login/LoginScreen.kt`
- **根因**：表单刚离开顶部时动态切入 `CompositingStrategy.Offscreen` + `DstIn` 渐变易触发单帧离屏 FBO 分配；IME 动画逐帧 `windowInsetsPadding` 改变尺寸引发重排重采样。
- **优化**：用顶部面板底色一致的 `verticalGradient` 遮罩替代 `Offscreen` FBO；配合去重模糊后在 Release 包实测 IME 95th/99th 帧耗时。

### 7. `[原待办 P2 + 新增 P1]` 冷启动主线程阻塞、Keystore 零缓存 IPC、`SecretFlow` 过度解密
- **位置**：`MainActivity.kt:43-50`、`KeystoreCrypto.kt:120-123`、`LoginAttemptGuard.kt:244-256`、`SessionManager.kt:177-202`、`StartupViewModel.kt:82-91`、`AuthRepository.kt:331-341, 400-405`
- **根因**：① `MainActivity.onCreate` 主线程 `runBlocking` 读取 DataStore；② `KeystoreCrypto` 每次加解密重开 `AndroidKeyStore.load(null)` 拿 `SecretKey`；③ `LoginAttemptGuard.getOrCreateHmacKey()` 已定义 `inMemoryHmacKey` 却从未优先返回，每次提交/校验均重新走 Keystore IPC；④ `StartupViewModel` 与 `AuthRepository` 串行多次 `.first()` 且未按需短路；⑤ `SessionManager.secretFlow()` 未先 `map { it[key] }.distinctUntilChanged()`，写任意无关键（如 `DEVICES_DIRTY`）均触发所有敏感字段重复 AES 解密。
- **优化**：缓存 `SecretKey` 句柄；`LoginAttemptGuard` 优先读 `inMemoryHmacKey`；`secretFlow` 增加单键 `distinctUntilChanged()`；提供单次 `dataStore.data.first()` 快照方法；评估结合 SplashScreen 异步化启动预读。

### 8. `[新增 P1]` 其余高收益 UI 渲染与计算热点
- **`MainBottomBar` 软键盘销毁重建**：`MainShellScreen.kt:380-384, 596-644` 在 IME 弹起时销毁整棵底栏（含 AGSL Shader & FBO），收起后重新编译预热；应保持挂载并用 `graphicsLayer { alpha; translationY }` 控制显隐。
- **`GlassSegmentedControl` & `GlassSwitch`**：`GlassControls.kt:977-1051`、`GlassSheetAndInputs.kt:270-440` 动画期在组合期改 `.size()`/`.shadow()` 引发每帧 re-measure 并每帧在 `drawBehind` 建多个 `Brush`。
- **`LazyColumn` 列表重量与不稳定参数**：`HomeScreen.kt:215-587` 每张卡片预配 `GlassDropdownMenu` + 5 个 `Animatable`（共 6 个）且每帧新建 `List<GlassMenuItem>` 重启 `LaunchedEffect`；`RecordScreen` 列表缺 `contentType`；多处每次调 `SimpleDateFormat` 且 `remember` 固化相对时间导致文案陈旧。
- **`GlassContainerMorphOverlay` & `ScanBeamLine`**：`GlassContainerTransition.kt:430-599` 单帧求值 `geometryProvider()` 多达 8 次，三处拖拽手势 240Hz `scope.launch` 协程；`QrScanScreen.kt:621-671` 在未授权/收束期仍空转 `ScanBeamLine` 无限动画且每帧新建 5 色 `Brush`。
- **`DeveloperOptionsCard` 组合期格式化**：`SettingsTab.kt:906-913` 仅调试期拖滑块每帧执行 43 次 `String.format(Locale.US, ...)`。
- **`[原待办 P2]` `[Modal]` 预览体验**：预览时切回设备 Tab 无法边拖滑块边调参（仅影响 Debug 调试效率）。

### 9. `[新增 P1]` 客户端数据层与服务端高并发性能瓶颈
- **客户端 Room 与网络**：`WaterRecord` / `Device` 缺索引导致全表扫描（`DeviceDao` / `WaterRecordDao`）；`DeviceRepository.updateFavoriteOrder` 循环逐条 UPDATE 缺 `@Transaction` 触发 N 次全量 Flow 发射；`DeviceDao.replaceAll` 无差异检查直删直插；`HomeViewModel.devices` 后台永不停止订阅；`UpdateRepository.kt:76, 196` 每次请求 `new OkHttpClient()` 泄漏连接池与线程池；`@UwcClient` 缺 `callTimeout` 最坏卡死 60-90s。
- **服务端 SQLite 锁竞争与索引失效**：`sync_server/main.py:140-154` 每次请求新建 SQLite 连接并执行 `PRAGMA journal_mode=WAL`（触发排他头校验锁）；`_upsert_user_activity` 使所有 `GET` 读请求必走写事务（全局串行写锁）；每次开阀都全表删 90 天旧数据；`admin_users` 无分页且 `LOWER(u.student_id) LIKE '%q%'` 绕过 `idx_users_student_id` 索引；`lru_cache` 过期多线程惊群击穿 GitHub 60 req/h 限流。

---

## 三、维度二：删掉一半代码，保留全部功能（瘦身与去重清单）

经全仓库引用核查，以下模块/代码可安全移除或合并，预计净削减 **2,200+ 行**冗余代码且功能 100% 等价保留：

| 类别 | 目标位置 | 约减行数 | 处理方式与收益 |
| :--- | :--- | :---: | :--- |
| **整包死代码** | `ui/webview/UwcWebView.kt`、`UwcJsBridge.kt`、`WebViewViewModel.kt` | ~530 行 | 原生开阀已全面替代，全仓 0 调用；同步消除裸 `HttpURLConnection` 异常漏关、清全局 `WebStorage` 与拼接 JS 风险 |
| **废弃路由与壳** | `AppNavigation.kt:32,41,109-123,165-175`、`LoginScreen.kt:1135-1161`、`RecordScreen.kt:75-196` | ~160 行 | `LoginRoute` / `RecordRoute` 全仓无跳转，下线独立壳页面 |
| **调参样板重构** | `GlassTokens.kt:119-729`（4 套 Tuning 610 行）+ `SettingsTab.kt:1047-1190`（43 滑块 478 行） | ~850 行 | 改用声明式 `ParamSpec` 表驱动 + 单一泛型 `GlassTuningStore`（~120 行）统一序列化/滑块渲染 |
| **重复 UI 样板** | `UpdateDialog`/`MainShellScreen`/`HomeScreen`/`SettingsTab`（20+ 处 `GlassDialog` 按钮）、3 处空态水滴徽标、2 处菜单项、2 处 `toStrokePath` | ~260 行 | 抽统一 `ConfirmGlassDialog` / `GlassEmptyStateBadge` / 共享 `toStrokePathSafe` |
| **透传空壳与死参数** | `HomeScreen.kt:106-137`（`UNUSED_PARAMETER`）、`GlassControls.kt:1115-1131`、`QrScanScreen.kt:136`、`GlassSheetAndInputs.kt:570` | ~80 行 | 直连 `MainShellScreen` 与 `GlisseGlassDropdownMenu`，删除死参数 |
| **逻辑与数据层重复** | `ValveControlRepository.kt:46-189`（开/关阀加密重试重复）、`HomeViewModel` & `DeviceRepository` `@Deprecated` QR/旧 `pushToCloud`、`resolveStudentId` 3 处重复、`CookieManager` 清理 2 处、`SessionManager` 过渡期孤立方法、`LoginFormState` 68 行手写 `copy()`、`sync_server` 3 处 `devices_json` 解析 | ~340 行 | 提取 `executeEncryptedWithRetry`、`SessionManager.resolveStudentId()`、复用 `CasCookieHarvester` 清理方法、`LoginFormState` 拆出不可变图 wrapper 后转 `data class` |

---

## 四、维度三：其余高价值边界条件与逻辑漏洞（P1）

1. **后台刷新周期断链 & Release 日志泄露 Token**：`AppSessionCleaner.kt:61` 退登取消 `TokenRefreshWorker`，新架构重登不杀进程却从未重新 enqueue，导致 12h 后台续签永久断链；`WaterValveApplication.onCreate` 未登录即跑一次无效刷新并报错；**`TokenRefreshWorker.kt:45` 无 `BuildConfig.DEBUG` 门控，Release 包直接将 `uwcToken` 前 16 位打印到 logcat**。
2. **原生 CAS 协议四大边界**：
   - `CasAuthClient.kt:729-736` 无条件信任 7 天本地 RSA 公钥缓存，若学校换钥则持续误判密码错误并把用户送进防锁号黑名单；
   - `LoginViewModel.kt:502` 短信二次认证过期返回主账密页（HTTP 200）时，`res.updatedInfo ?: it.smsInfo` 沿用已作废旧 `execution` 陷入死循环；
   - `CasAuthClient.kt:652-655` 捕获泛型 `Exception` 吞掉 `CancellationException`；
   - `executeWithSafeRedirects()`（853-857 行）跨 Host 的 307/308 未阻止转发密码 POST Body；`CasHtmlParser.kt:156` 与 399 行对空值隐藏域过滤不一致。
3. **防锁号闸门 UI 冻结与时钟穿透**：`LoginScreen.kt:768-774` 在 `errorMessage` 非空时优先渲染静态 `"请 8 秒后重试"` 而非动态 `cooldownSeconds`，导致红框文案冻结且归零后不消失；`checkBeforeSubmit` 先判同错密再判 30 分钟窗口锁；`readActiveWindowTimestamps` 依赖壁钟 `currentTimeMillis`，系统校时回拨 >5s 可清空限制记录。
4. **原生开阀协议解析脆弱性**：`ValveControlRepository.kt:130, 176` 用 `"${decrypted["code"]}" == "1"` 未兼容 Gson `Double(1.0)`（已存在于 `AuthRepository.kt:430`，未复用）；单会话重试仅匹配中文 `"登录"`，遇 HTTP 401/403 或 `"token失效"` 不刷新且多读一次 Store；`UwcCrypto.kt:130, 143` 强转 `Map` 与未捕获 `JsonSyntaxException`。
5. **流体云 Broadcast 10s ANR 风险与字段语义分裂**：`FluidCloudActionReceiver.kt:49-114` 在 `goAsync()` 中同步等待最坏 20s 的云推完成后才执行 `clearPendingRename()` 与 `notifier.updateNamed()`，易超 10s ANR 红线且被回主界面 `dismissFluidCloud()` 抢先置废；`saveNamedDevice` 覆盖了 `Device.name`（原扫码名），与 `updateCustomName` 写 `customName` 语义不一致。
6. **`sync_server` 统计失真与 `admin.html` 缺陷**：`admin_user_detail`（`main.py:755-783`）用 `LIMIT 100` 明细聚合 `dailyUsage7d` 导致超 100 次开阀后图表截断且与总计矛盾；使用服务器 UTC `datetime.now()` 导致中国凌晨 00:00–07:59 用水全部错算到前一天；`admin.html:889-926` 抽屉动作缺 `try/catch`、搜索缺竞态取消保护、`escapeHtml` 漏转义单引号、`LIKE` 未转义 `%`/`_`。
7. **屏幕适配与降级缺陷**：`QrScanScreen` 写死 `246.dp` 取景框与 `NativeValveControlPage` 缺 `verticalScroll`，在横屏/分屏/大字体下界面重叠裁切；旋转后旧 `sourceRect` 导致收束动画飞错位置；`simplifiedGlass` 仅降到 `BackdropBlur` 与文案“关闭模糊省电”不完全一致，且缺运行期热节流/省电实时监听。
8. **DataStore 与 Room 容错缺失**：`SessionManager.kt:32-33` 两个 `preferencesDataStore` 均缺 `ReplaceFileCorruptionHandler`，一旦 `ui_prefs` 损坏将触发 `MainActivity` 冷启闪退循环；`AppModule.kt:122` 使用 `fallbackToDestructiveMigration()` 会在 DB 升版时抹除用户流水与未同步设备。

---

## 五、维度四：无限时间下的技术方案架构重审

1. **云同步协议演进（全量覆写 → 行级版本 + Tombstone/CRDT）**：将后端整段 `devices_json` 改为 `(user_id, device_id, payload, version, updated_at, deleted_at)` 行级表，用户维度维护单调 `sync_version`（ETag），客户端支持增量拉取与带版本号合并（LWW + Tombstone），彻底根治离线删除复活、多端静默覆盖与后台删设备反推。
2. **同步鉴权升级（静态共享密钥 → 绑定 `user_id` 短期同步票据）**：静态 `SYNC_AUTH_TOKEN` 降级为防爬虫签名，真实鉴权由客户端提交学校认证凭据摘要/验证票据向同步服换取绑定 `user_id` 的 HMAC/JWT 会话密钥，彻底消除 IDOR。
3. **主壳层与叠层协调统一**：拆分 1,214 行 `MainShellScreen`（独立 `MainShellDialogs` 与业务状态机 `sealed interface ShellDialog`），合并 `GlassOverlayHost`、`GlassModalBackdropController`、`scanTransition`、`valveTransition` 为统一的 `BackdropEffectCoordinator`，全屏仅单次收集模糊/缩放/暗化请求。
4. **认证状态单一真源（Single Source of Truth）**：由单例 `AuthSessionCoordinator` 统一向 `StartupViewModel`、`ValveControlRepository`、`TokenRefreshWorker` 与 UI 暴露 `StateFlow<SessionStatus>`，取代 `loginResetTick`/`authSuccessVersion` 整数胶水；关闭 Modal 立即清理内存密码；开发者预览拆为无状态纯 UI 组件。
5. **开阀与存储边界收敛**：抽出共享 `ValveUseCase` 收拢 App 内与桌面小组件的封禁前置校验、在线开关阀、本地流水与云端用量上报；按职责将 631 行 `SessionManager` 拆为 `AuthCredentialStore`、`SyncStateStore`、`UiPrefsStore`。

---

## 六、维度五：顶级工程师打磨细节、测试缺口与原待办汇总

### 1. 工程细节打磨清单
- **协程取消规范**：`DeviceRepository.kt:214`、`UpdateRepository.kt:70,95,163`、`FluidCloudActionReceiver.kt:53`、`CasAuthClient.kt:652` 均捕获 `Exception` 吞掉了 `CancellationException`，须统一显式重抛。
- **Debug 日志脱敏与主线程解码**：`@UwcClient` `Level.BODY` 与 `@CasClient` `Location: ...?ticket=ST-...` 需过滤敏感字段；`LoginScreen.kt:698-702` 图形验证码 `BitmapFactory.decodeByteArray` 应移至 IO 线程。
- **文案与无障碍（TalkBack）**：`LoginScreen.kt:833` 改为「密码仅加密传输 · 凭据本机硬件加密」；修复 `GlassSegmentedControl` 缺 `Role.Tab` 与点击语义、`GlassFloatingTabBar` 重复朗读两遍、`SettingsSwitchRow` 非整行 `toggleable`、部分图标按钮热区小于 `48.dp`、短信二次认证步内未拦截系统返回键直接关闭整窗。
- **暗黑对比度与颜色统一**：`GlacierPrimaryDark (#3898FF)` 配纯白文字对比度仅 `2.98:1`，建议按 WCAG 标准调整；25+ 处散落 `Color(0xFF...)` 收归 `GlacierExtraColors`。
- **构建对齐**：`gradle/libs.versions.toml` 统一 `androidxLifecycle`（2.8.7 vs 2.10.0）跨版本混用；确认 `settings.gradle.kts` 官方源/镜像策略。

### 2. 测试覆盖关键缺口
- **`ValveControlRepositoryTest`**：当前仅测 3 个纯函数，**`openValveOnline`/`closeValveOnline`/单会话刷新重试/Gson `code=1.0`/HTTP 401/500 覆盖率为 0**。
- **`DeviceSyncRepositoryTest`**：缺并发 `markDirtyAndPush` 与 `pullFromCloud` 交错、离线删除后重拉、`device.id == null` 脏数据容错测试。
- **认证与加密测试**：`StartupViewModel`、`LoginViewModel`、`AppSessionCleaner`、`SessionCookieJar`、`KeystoreCrypto`、`CasAuthClient`（RSA 换钥自愈/短信过期/跨 Host 307/多参数 `ticket`）需补齐单测。
- **`sync_server/test_main.py`**：补测 `GET /`、`/api/release/apk`（含 `-beta` Tag）、`/api/update/info`、`/api/admin/upload-apk` 边界、90 天清理与 UTC+8 跨日统计。

### 3. 原有项目验收与收尾待办（保留跟踪）
- **真机验收未闭环项**：悬浮登录 Modal 其余细项（首装/退登占位卡模糊与只读态、防锁号冷却、5s 静默续签胶囊、退登清学号且 `ui_prefs` 不丢、老版本 `v1.1.16-beta` 覆盖升级迁移）；现场饮水机实机复核 `closeValueOnline` 关阀响应；`v1.1.16-beta` 流体云胶囊（退出应用至桌面/锁屏观察）与小组件表现。
- **仓库与版本收尾**：评估历史分支 `feature/scan-sort`（领先 5 提交）与历史标签一致性；完成上述确认批次并全量验证后，正式升版合并入 `master` 并评估更新 GitHub `Latest`（替换 `v1.1.3`）。

---

## 七、推荐分批执行路线图（供决策确认）

- [x] **Batch A — 合并前止血（2026-12-09 已完成本地修改与全量验证；服务端已于 Batch B 一并部署线上）**：
  - [x] 修复客户端 P0：`resetImmediate()` 动画复位、`GlassModal` 打断卸载、返回键真空、`closeValve` 误判、菜单大字体宽度、`QrCodeScanner` 泄漏/黑闪；`KeystoreCrypto` 仅永久失效重建主密钥、`SessionCookieJar` 归并写盘与严格 Host、`AuthRepository` 原子事务与互斥、`LoginViewModel` 退登取消飞行协程、`MainActivity` `singleTop`、`CasWebViewFallback` 白名单与 `stopLoading()`；`DeviceSyncRepository` `localMutationSeq` 锁内置脏与空 ID 防护；`ValveDirectClickActivity` 封禁闭环与上报、`AppSessionCleaner` 退登清 `widget_direct` 并刷新小组件；`TokenRefreshWorker` 日志脱敏与登录后恢复 12h 调度；`SYNC_BUILD_TAG` 移除、Release 启用 R8 + `proguard-rules.pro`、`network_security_config.xml` 禁明文、备份规则补齐、根杂物清理与 12-08 交接文档归档。
  - [x] 修复服务端 P0（9/9 单测通过，已随 Batch B 一并部署至 PythonAnywhere）：`GET /` 路由遮蔽、`/api/release/apk` `-beta` 正则与流关闭、`requirements.txt` 补 `requests`、`MAX_CONTENT_LENGTH` 与 `save_devices` 128KB/100 设备白名单及流式原子 APK 上传、管理台同源 Origin/Referer CSRF 防护、登录失败限流、`SESSION_COOKIE_SECURE` 与 CORS 收窄（静态 Token IDOR 改绑票据与行级 Tombstone 仍归属 Batch D）。
- [x] **Batch B — 合并前核心性能跃升（2026-12-09 已完成修改、全量验证并部署服务端线上）**：
  - [x] **B1**：`GlassModalBackdropController` 拆为 `HashMap` + `isVisible`/`progress` 零重组；`BackdropBlurEffectHolder` `0.5px` 量化缓存与 `GlassContainerMorphOverlay` 同帧缓存；`MainTopBar`/`MainBottomBar` 去掉实时模糊改 `alpha` 淡隐，消除 Modal 4 路并发模糊；`GlassModal` 去掉 `Offscreen`+`DstIn` 改 Header 渐变托底；`MainBottomBar` 弹起 IME 保持常驻仅靠 `graphicsLayer` 显隐。
  - [x] **B2**：`GlisseGlassDropdownMenu` 遮罩/几何/0.5px `BlurEffect` 缓存/高亮底板下沉至 draw-phase、`itemRects` 判等写、消除 240Hz `scope.launch`；`GlassPressState`/`glassPressStretch`/`GlassSurface`/`GlassShader` 改 `GlassRefractionShaderHolder` + 状态读取器实现按压零重组；`SquircleShape` 改 `@Immutable data class`；`GlassSegmentedControl`/`GlassSwitch` 下沉缩放位移消除 re-measure；`ScanBeamLine` 按需动画与缓存渐变；`HomeScreen` 懒挂载菜单、`RecordScreen` 补 `contentType` 与 `ThreadLocal` 日期格式化。
  - [x] **B3**：`KeystoreCrypto` 缓存 `SecretKey`、`LoginAttemptGuard` 入口复用 `inMemoryHmacKey`；`SessionManager` 配 `ReplaceFileCorruptionHandler`、`secretFlow` 单键 `distinctUntilChanged`、单次短路 `readColdStartSnapshot()`；Room `Device`/`WaterRecord` 加索引并升版 `v5`（注册无损 `MIGRATION_4_5` 与 `fallbackToDestructiveMigrationFrom(1,2,3)`）、`DeviceDao` 批量事务与 `replaceAll` 差异检查、`HomeViewModel` `WhileSubscribed(5_000)`、`@UwcClient` `callTimeout(25s)`、`UpdateRepository` 复用 `@GitHubClient` `OkHttpClient`。
  - [x] **B4 & 线上部署**：`sync_server/main.py` WAL 仅初始化执行、读接口 300s 活跃写节流、90 天清理按 3600s 节流、`admin_user_detail` UTC+8 SQL 全量日汇总（去 `LIMIT 100` 截断）、`LIKE` 转义 `\`/`%`/`_` 与可选分页、`/api/release/latest` 线程锁防惊群；`admin.html` 补单引号转义、异常弹窗与搜索序号防竞态；`sync_server` `10/10` 单测、Android `16` 文件 `154` 单测、Debug/R8 Release 构建全绿，并已上传覆盖 PythonAnywhere 线上验证通过（真机暂未连接 ADB，待连接后基于 R8 `app-release.apk` 采样 `gfxinfo`/`am start -W`）。
- [x] **Batch C — 瘦身与测试补齐 + 真机 R8 Release 验收（2026-12-09 已完成）**：
  - [x] **C1**：整包删除 `ui/webview/` 4 个死文件（`UwcWebView.kt`、`UwcJsBridge.kt`、`WebViewViewModel.kt`、`UwcJsBridgeTest.kt`）；下线 `AppNavigation` 中 `LoginRoute`/`RecordRoute` 与 `LoginScreen`/`RecordScreen` 兼容壳；移除 `HomeScreen.onRecordsClick`/`MainShellScreen.onDeviceClick`/`GlassProgressBar.endColor` 死参数及 `HomeViewModel`/`DeviceRepository` 已废弃旧扫码方法。
  - [x] **C2**：`GlassTokens.kt`（`FloatTuningSpec` + `GlassTuningGroup`）与 `SettingsTab.kt`（`TuningSpecSliderList`）表驱动重构 4 组 43 项调参净减 ~368 行并保持默认值与序列化 100% 兼容；`GlassOpticalLayer.toStrokePathSafe()` 共享给 `GlassSheetAndInputs`；`UwcCrypto` 安全捕获 `JsonParseException`；`ValveControlRepository` 收拢 `executeEncryptedWithRetry`（兼容 Gson `1.0` 与 HTTP 401/403/`token失效`）并提供纯 JVM 构造；`AuthSessionStore.resolveStudentId()` 替换 4 处重复；`AppSessionCleaner` 复用 `CasCookieHarvester.clearAllWebViewCookies`；`LoginFormState` 转 `data class`；补齐 `DeviceRepository`/`FluidCloudActionReceiver`/`CasAuthClient` `CancellationException` 重抛。
  - [x] **C3 & 真机验收**：新增 `StartupViewModelTest`（5 用例），扩充 `ValveControlRepositoryTest`（12 用例）、`DeviceSyncRepositoryTest`（10 用例）、`GlassSettingsTest`（18 用例）；Android **16 文件 156 用例**、`sync_server` **10/10**、Debug（`47,888,148` B）与 R8 Release（`25,594,225` B，`lintVitalRelease`）全绿；真机 `c61d37b4`（PJE110）R8 Release 覆盖安装成功，冷启 `458/334/395ms`、271 帧 Janky `3.32%`、`0 Missed Vsync`、GPU 95th `10ms`、`pid 13364` 零崩溃/零 R8 报错。
- **Batch D — 合入后下一迭代架构升级**：
  - 行级同步表 + 版本乐观锁 + Tombstone、用户绑定鉴权、`MainShellScreen`/`AuthSessionCoordinator` 解耦重构、横屏滚动与 TalkBack 全面无障碍打磨。
