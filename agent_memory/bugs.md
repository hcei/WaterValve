# 问题与风险

> 本文档维护已知问题与风险记录，供 agent 参考。
> 只保留当前有效条目，不写成无限追加日志。
> 发现无关问题只记录风险，不顺手重构或扩大范围。

## 已知问题与修复记录

| 状态 | 描述 | 影响范围 | 复现步骤 |
|------|------|----------|----------|
| 已修复（M0，`eb9c102`） | `master` 编译不过：`v1.1.2`（`21074fc`）在 `HomeViewModel` 引入 `DeviceSyncRepository.BannedException` 与 `sessionManager.setBanned()`，但二者定义只存在于 `codex/ios-kmp-ci-proof`（`24f3147`） | 全量构建 | — |
| 已修复（M1，`3c544cc`） | `@UwcClient` OkHttp 日志 BODY 级别且未按 `BuildConfig.DEBUG` 门控，release 包把 SESSION Cookie、UIS/UWC Token 全量打进 logcat | 认证/网络层 | release 包 `adb logcat` 应已无输出 |
| 已修复（M2，`3879bdf`） | `TokenRefreshWorker` 对所有失败统一 `Result.retry()`，“UIS Token 不存在”等永久失败也无限退避重试；登出 `clearAllAppData()` 不取消周期任务 | worker | — |
| 已于 Batch A 缓解（`refactor/liquid-glass-ui`，本地测试/构建全绿） | **Batch A P0 止血项已落地**：`GET /` 路由遮蔽、`-beta` 代理 400、上传与设备载荷 DoS、管理台 CSRF/限流/CORS、`ValveDirectClickActivity` 封禁绕过与退登清 `widget_direct`、`KeystoreCrypto` 连坐清库、`SessionCookieJar` 幽灵写回、`AuthRepository` 并发互顶与 5 次非原子写、`MainActivity` `singleTop`、`CasWebViewFallback` 白名单、`DeviceSyncRepository` 锁外清脏与空 ID NPE、`GlassContainerTransition` 复位、`GlassModal` 打断卸载、返回键真空、`closeValve` 误判停水、`QrCodeScanner` 泄漏/黑闪、R8 开启与根杂物清理 | 全仓库 P0 | 其余 Batch B/C/D 优化详见 [plan/PRE-MERGE-OPTIMIZATION-AUDIT.md](plan/PRE-MERGE-OPTIMIZATION-AUDIT.md)；`sync_server` 线上部署与 R8 Release 真机实测待 Batch B 后一并验收 |
| 待确认（M9 真机观察） | `refreshUwcToken` 用 UIS JWT 作 `loginByToken` 的 token header，与 `UwcApiService` 注释矛盾（线上可用，疑似服务端兼容两种；M2 已修正注释） | Token 刷新 | 12h 刷新若失败先查此处 |
| 已修复（M4，`b7769e3`） | Gitee 下载源硬编码 `app-debug.apk`，与 `xiaohedida_v[版本].apk` 命名规范冲突 | 更新下载 fallback | — |
| 已修复（M5，`72ef5b8`） | Release 代理 `/api/release/apk` 下载 `app-debug.apk`；已改按规范 `xiaohedida_v[版本].apk`（保留 `filename` 参数兼容旧调用），`tag`/`filename` 增加正则校验 | 应用内更新下载 | — |
| 已修复（`widget-fix`，已合入 `master`） | **Widget 从 `v1.0.0` 起从未渲染成功**：`ValveWidget.kt` 所有 `GlanceModifier.padding(12)` 等 `Int` 重载在 Glance 中按 `@DimenRes` 资源 ID 解析，`provideGlance` 每次抛 `Resources$NotFoundException`；已改 `.dp` | 桌面 Widget 整体 | 任意模拟器添加 widget 即复现；logcat 抓 `GlanceAppWidget: Error` |
| 改善中（随 widget-fix 生效） | 早期真机（OnePlus，v1.1.2）可能存在 widget 孤儿绑定（`appwidgetId` 残留），装修复版后建议删除旧 widget 重新添加一次 | 用户真机 widget | `dumpsys appwidget` 对比 Widgets 与 Providers |
| 已修复（`refactor/liquid-glass-ui`，真机验证通过） | 原生 CAS 登录后无法获取/提交验证码：`sendSms_double` 错传 `username` 与黑名单误判、`submitSmsCode` 缺 `loginType=2` / `_eventId=doubleSubmit` / `smsCode`、`#id` 隐藏域与 `img.validatecode_image` 识别不全 | 原生 CAS 登录链路 | — |
| 已修复（`refactor/liquid-glass-ui`，真机验证通过） | `CasWebViewFallbackModal` 呼出软键盘后视口压缩，学校 CAS 移动端 `fixed` 底栏上浮遮挡密码框与登录按钮；已通过 `WebViewportScrollView` 锁定无键盘最小视口高度并支持自动滚入聚焦输入框 | 网页兜底登录 Modal | — |
| 已修复（`refactor/liquid-glass-ui` Batch B） | Room DB v4 使用 destructive migration，跨版本结构变更时会清空本地数据，且 `Device`/`WaterRecord` 缺索引；DataStore 缺损坏恢复处理器 | 用户数据与查询性能 | 已升版 v5 注册无损 `MIGRATION_4_5`（建 3 条索引，`fallbackToDestructiveMigrationFrom(1,2,3)`），DataStore 已加 `ReplaceFileCorruptionHandler` |

## 关键事实（防后续会话误判）

- **ColorOS 16 流体云（Live Updates）四要件**（`2026-08-30` 逐轮真机排查确认）：①`Notification.ProgressStyle`（须**具体进度值**，不定进度不被识别）②`setOngoing(true)` ③Manifest 声明字符串权限 `android.permission.POST_PROMOTED_NOTIFICATIONS` ④通知 extras 写 `android.requestPromotedOngoing=true`（等价 `androidx.core` 1.19.0 `setRequestPromotedOngoing`；1.19.0 要求 `compileSdk 37`，故不升依赖）。缺 ③④ 时胶囊永不出现、应用通知设置里也没有「流体云显示实时活动」开关。
- **`canPostPromotedNotifications()` 在 ColorOS 上对第三方恒 false**：已知误报，**不能**用它做发送前预检；以状态栏实况为准，诊断第③行“未允许”属正常。
- **流体云卡片只渲染一个 action**：挂多个按钮时系统显示**最后**一个（曾导致「命名设备」被「忽略」顶掉）→ 只保留「命名设备」，忽略按钮已删（与 60s 自动取消重叠）。
- **App 在前台时胶囊被系统抑制**是设计行为，验证胶囊必须退出应用看状态栏/锁屏。
- **通知渠道重要性创建后不可修改**，调整需换新 channel id 并清理旧渠道（流体云：`fluid_cloud_channel` → `fluid_cloud_channel_v2`，`IMPORTANCE_DEFAULT` + 静音）。
- **版本标签/提交纪律**：`git tag` 必须在目标 worktree 内执行；删除 worktree 前必须确认 `git status` 干净且已 commit——`2026-08-30` 曾因未提交即 `worktree remove --force` 丢失 `v1.1.14` 源码，事后按改动清单还原（`69022c2`）并纠正标签。
- **`wechat_qr.png` 曾被 `.gitignore` 的 `*.png` 规则挡在仓库外**（`2026-08-30` 已修复，commit `491958d` force add）：帮助页引用 `R.drawable.wechat_qr`，勿再把 `res` 下的 `wechat_qr.png` 当遗留 png 清理。
- **Widget/广播开发陷阱（`2026-08-29/30` E2E + 真机实测）**：①Glance `actionRunCallback` 走后台广播，**ColorOS 真机会拦截小组件触发的广播导致点击无响应**——点击改用 Activity 中转。②中转 Activity 用 `Theme.Translucent.NoTitleBar` 仍会把 App 任务顶到前台；必须用 **`Theme.NoDisplay`**，并在 `onCreate` 同步落库后立即 `finish()`，网络任务放入应用级协程。③`onAction`/页面内 await 长网络请求超过 `goAsync`/广播窗口后，后续 RemoteViews 推送会被系统丢弃→改用应用级 `CoroutineScope` + `updateAll()`。④`adb shell am force-stop` 会取消应用全部 `PendingIntent`（桌面残留 RemoteViews 点击暂态失灵，widget 刷新后恢复）。⑤release 变体非 debuggable，`run-as` 不可用。⑥非导出 Activity 无法用 `adb shell am start` 触发（`Permission Denial`）。
- **ColorOS 15 的 `requestPinAppWidget` 确认页不可用（`2026-08-30` 排除法实证）**：系统确认页 `AddItemActivity` 拉起后 ~130ms 内自行结束，**不要再尝试 `requestPinAppWidget`**；长按图标快捷方式已改为打开应用内 5 步图文引导页。
- **直开小组件“账号已在别处登录”**：学校按**单会话**校验，App 冷启动自动登录会顶掉小组件本地 token。修复（`32046fb`）：`openValueOnline` 遇登录类错误时调用 `AuthRepository.refreshUwcToken()` 后自动重试一次；重试仍失败才回落打开 App。
- **直开小组件确认窗口**：二次确认窗口已由 3s 放宽至 **10s**（`2b7340c`），进入确认态/成功/失败均弹 Toast 即时反馈。
- **开阀真实机制（`2026-08-29` + `2026-12-08` 全量 SPA 25 个 JS chunk 逆向实锤）**：学校部署在 `onlineOpen == 1` 模式下全部走**在线 HTTP 协议**，非蓝牙（蓝牙回调为死代码）。完整接口：`POST /bluetoothApp/openValueBefore` `{seqNo, accNum}`（设备/钱包预检）；`POST /bluetoothApp/openValueOnline` `{seqNo, accNum}`（开阀并返回 `data.timestamp`，须用 `normalizeServerTimestamp` 规避 Gson 将长整型解析为 `Double` 科学计数法）；`POST /bluetoothApp/closeValueOnline` `{seqNo, timestamp: Number}`（关阀）；`POST /bluetoothApp/getListBySeqNo` `{seqNo, accNum}`（按序列号反查设备）。`openValueOnline` 与 `closeValueOnline` 均已接入原生层 `UwcApiService` + `ValveControlRepository`（均内置单会话自愈重试）。**重要实证**：服务端**没有任何实时水阀状态查询 API 或 WebSocket**（学校官方 WebUI 同样无法感知饮水机物理按钮停水），因此原生独立开阀页仅在停留页内维护出水态与计时，附带物理停水手动重置入口，退出收束即立即复位就绪态。
- **河北地质大学 `cas.hgu.edu.cn` 真实登录页与二次认证协议（`2026-12-08/09` 实页抓包 + `jihedida_1.0.7.apk` 反编译确认 + 真机验证通过）**：①`<script>` 中 `/themes/sudy_hgu/js/wlQrcodeLogin.js` 排在 `/cas/themes/sudy_hgu/js/login.js` 之前，提取公钥须优先匹配文件名 `login.js`/`login.*` 并依次尝试兜底 `Constants.CAS_LOGIN_JS_URL`；②页面含 3 个 `<form>`：`fm2`（短信，`loginType=2`）首位、`fm1`（账密，`loginType=1`、`encrypted=true`、`submit="登 录"` 含半角空格）次位、`fm3`（人脸，`loginType=4`）末位，解析须锁定 `fm1` 并透传 `encrypted=true` 与 `rememberMe=true`；③`js/security.js` 使用 Dave Shapiro `RSAUtils.encryptedString`（**不反转密码**、16-bit 小端分块、1024-bit `chunkSize=126`、256 小写 hex）；④**短信二次认证**：表单提取须同时支持 `id`（`#request_username`/`#phone`/`#type`）；发码 `POST /cas/smsLogin/sendSms_double` **仅传 `request_username` 与 `type`**（不是 `username`），带 `X-Requested-With: XMLHttpRequest`、`Origin`、`Accept: application/json, ...` 与 URL 编码 `Referer`，且严格以 `"success":true` 判定成功；提交二次认证须带 `smsCode`、`_eventId=doubleSubmit`、`loginType=2`、`type`、`submit="登 录"` 与 `Origin`；⑤图形验证码图片带 `class="validatecode_image"`，拉取须带 `Accept: image/*` 并过滤非图片响应；⑥移动端网页底部白栏（「短信登录 | 密码登录」）为 `fixed`/视口底部定位，`WebView` 随 IME 缩小会被其上浮盖住密码框与登录按钮，须用 `WebViewportScrollView` 锁定无键盘最小视口高度；⑦短时间高频抓取 `cas.hgu.edu.cn` 静态脚本可能触发短时 TLS `ECONNRESET` 限流。
- **SPA JS 逆向入口**：`https://ykt.hgu.edu.cn/uwc_webapp/` 首页引 `config.js`；主包 `js/app.15d241ad.js`；API 定义模块 id `9f75`，axios 封装模块 `b775`。
- **服务器运行版 `main.py` 功能与 `.env`**：`/api/update/info`、本地 APK 存储下载（`data/apks/`）、admin 管理接口已在 `72ef5b8` 合并保留；APK asset 命名统一带 `v`（`xiaohedida_v1.1.3.apk`）。服务器 `/home/hcei/WaterValve/sync_server/.env` 配置 `SYNC_AUTH_TOKEN` 鉴权密钥（不记录密钥值）。
- **Liquid Glass（Haze + AGSL）关键渲染约束（`2026-12-08` Phase 1 & 2 真机实证）**：①`dev.chrisbanes.haze.*` 仅允许在 `ui/glass/GlassOpticalLayer.kt` 单点引入，且模糊层必须处于 `glassHazeSource` 同层兄弟节点之外（子树内控件如弹窗/空状态/设置内按钮必须传 `useBackdropBlur = false` 防自采样循环）。②常驻 AGSL 容器必须遵循外层 `clip(CircleShape)` + `graphicsLayer { renderEffect }` 包裹内层 `glassBackdropBlur` 的顺序，才能采到完整矩形模糊像素并严格裁剪成胶囊/圆形。③`glassBackdropBlur` 最小模糊半径须钳制 `>= 0.25.dp`，避免 `0f` 传入 `RenderEffect.createBlurEffect` 抛异常；`LIQUID_GLASS_LENS_AGSL` 染色混合需区分 Light 纯白与 Dark 深海冰蓝，防止暗色发灰白。④原临时 Debug 面板触发的 `LocalClipboardManager` 弃用提示已改用原生 `android.content.ClipboardManager` 消除。⑤**高密度屏资源与全屏离屏陷阱**：`wechat_qr.png` 必须放 `res/drawable-nodpi/` 并以 `inScaled = false` + `RGB_565` 异步解码（放在 `res/drawable/` 会在 560dpi 设备主线程 3.5× 放大成 ~33.6 MB 位图卡爆滑屏）；`HorizontalPager` 页容器**严禁设置 `alpha < 1f`**（会强开 14 MB × 2 = 28 MB 双全屏 `saveLayerAlpha` FBO 拉爆 `IssueDrawCommands`）；性能帧率验收须以 `assembleRelease`（含 ART Profile、无 `debuggable` 解释执行）为准，Debug 包首滑会叠加 ART JIT 预热开销。⑥**容器转场（`GlassContainerTransition`）避坑实证**：采集列表卡片/底栏按钮 `boundsInRoot()` 必须在无转场缩放时锁定 `1.0x` 原位坐标，否则底层退后缩放会污染收束落点造成归位跳变；半透明列表卡片（`glassListCard`）双面融变时外层严禁叠加纯白轮廓描边或常驻实底（暗化背景上会现白框且归位明暗跳变），须在 1:1 复刻层显形时将容器背板退至透明；类 App 启动展开（扫码）须让整屏画布随圆角窗口等比缩放并中心对齐跟随，避免固定画布局部钥匙孔裁剪。⑦**悬浮登录 Modal（`GlassModal`）关键约束**：原生表单与 `CasWebViewFallbackModal` 切换时须通过 `GlassModalBackdropController` 按 channel key 聚合最大进度（否则直接关闭网页兜底 Modal 会残留底层模糊）；`BasicTextField` 的 `focusRequester`、`onFocusChanged` 与 `semantics { contentType }` 必须直挂内层 `BasicTextField` 而非外层装饰 `Row`；`CasWebViewFallbackModal` 使用硬件 `RoundedCornerShape(26.dp)` 裁剪且严禁挂 `hazeSource`；`DevicesTabContent` 的 `LazyColumn` 内禁止插 Header 以免破坏 `DeviceDragSort` 索引（只读预览态登录按钮放 `MainTopBar` 与 `EmptyState`）。

## 风险记录

- **`2026-10-18` 发版与标签核对**：远端历史 widget 标签 `v1.1.11-beta` / `v1.1.13-beta` / `v1.1.15-beta` 均指向旧 `master@0a8aa95`（及 `v1.1.4-beta` 本地与远端指向不一致），历史上未重写旧标签；`v1.1.16-beta` 已核对指向实际构建提交 `574228b`。
- **项目级 Ponytail hooks**：配置完成后仍须在 `/hooks` 审查并信任才会运行；未信任前未触发属于预期行为。
- **CodeGraph 符号关联**：CodeGraph 索引存在个别同名符号误连（例如 Retrofit `body` 被关联为 `FluidCloudTexts.body`），关键调用关系须以源码复核。

| 可能性 | 影响 | 描述 | 缓解措施 |
|--------|------|------|----------|
| 缓解中（Batch A/B/C 已完成并真机 R8 Release 验收，IDOR 票据化与 Tombstone 归属合入后的 Batch D） | 中 | **合入后迭代架构升级待处理项（Batch D）**：同步鉴权绑定 `user_id` 短期票据消除静态 Token IDOR、行级同步表 + 版本乐观锁 + Tombstone、横屏/TalkBack 全面打磨；真机侧可顺带实测饮水机现场 `closeValueOnline` 与老版本覆盖升级登录全链路 | 详见 [plan/PRE-MERGE-OPTIMIZATION-AUDIT.md](plan/PRE-MERGE-OPTIMIZATION-AUDIT.md)（Batch A/B/C 已全部完成并打勾，服务端已线上部署） |
| 已修复（`refactor/liquid-glass-ui` `20261209-sync2`，真机验证通过） | 中 | **后台封禁不拦截现网会话、开阀上报易取消及开发者选项难关难存**：`ON_RESUME` 原未自动拉取云端且开阀前未实时核验封禁；开阀上报原绑 `viewModelScope` 易在退页时取消；开发者选项关闭/保存按钮埋于 43 项滑块底端且 4 组调参并发写 DataStore | 封禁阻断、用水统计与开发者面板 | 已补充 `/api/account/<user_id>/status`、应用级 `reportWaterUsageAsync` 自动重试、`ON_RESUME` 同步、封禁强制收起浮层及开发者卡片置顶单事务保存/一键关闭，并已真机验收通过 |
| 已部署生效（2026-12-09） | — | `sync_server` `/api/devices/{userId}` 曾无鉴权且用 JSON 文件存设备；已升级 SQLite（自动迁移存量 JSON）并在 `.env` 正式启用 `SYNC_AUTH_TOKEN` | 设备云同步服务 | 线上 `/api/devices/*` 无 Token 返回 `401` |
| 已修复（M3，`fc0f3e3`） | — | `UwcWebView` `MIXED_CONTENT_ALWAYS_ALLOW` 已改 `NEVER_ALLOW` | — |
| 已开启并真机采样通过（`refactor/liquid-glass-ui` Batch A–C） | Release 变体已启用 `isMinifyEnabled = true`、`isShrinkResources = true` 与 `app/proguard-rules.pro`（`app-release.apk` `25,594,225` B） | Release 构建与反序列化 | `assembleRelease` 编译与 `lintVitalRelease` 全通过；真机 `c61d37b4`（PJE110）R8 Release 覆盖安装成功，冷启 `458/334/395ms`、271 帧 Janky `3.32%`、`pid 13364` 零崩溃；登录/开阀/小组件实际联网业务留待持校园账号实机操作复核 |
| 已修复（Batch A，`refactor/liquid-glass-ui`） | 全局 `usesCleartextTraffic="true"` 与临时 `SYNC_BUILD_TAG` 调试字段 | 安全与发版配置 | 已改为 `network_security_config.xml` 全站禁明文并移除 `SYNC_BUILD_TAG`，`backup_rules`/`data_extraction_rules` 已补齐排除 `watervalve.db` 与 `widget_direct.preferences_pb` |
| 缓解已入库（`72ef5b8`） | — | `sync_server` `devices.json` 读-改-写已改原子写（`tmp` + `os.replace`） | 单 worker 下观察即可 |
| 低 | 中 | `.codegraph/` 索引为本地缓存，误提交会污染仓库 | 已加入 `.gitignore` |
| 环境已缓解（`refactor/liquid-glass-ui`） | 中 | `maven.aliyun.com/repository/public` 对 KSP 插件 `com.google.devtools.ksp.gradle.plugin-2.0.21-1.0.28.jar` 返回 `502 Bad Gateway`（边缘节点 `X-TProxy-Error`），导致 Gradle 熔断禁用仓库并连带阻塞 `haze:1.6.10` 等新依赖解析 | 已在 `settings.gradle.kts` 将 `google()` / `mavenCentral()` / `gradlePluginPortal()` 置于阿里云镜像前并保留镜像兜底 |
| 低 | 低 | `codegraph` npm 包自带下载回退逻辑，离线/受限网络下 CLI 可能静默尝试下载 | 必要时设 `CODEGRAPH_NO_DOWNLOAD=1` |
| 中 | 低 | `ios/` 目录为历史 SwiftUI 移植遗留（源码已不在，只剩日志与工具产物），易误导 agent | 忽略该目录即可 |
| 低 | 低 | 本地 11 个 gitignored `ic_launcher*.png` 遗留曾引发重复资源构建卡点（8 个已在备份覆盖时丢失，3 个在 `D:/Reasonix/tmp/watervalve_png_backup/`） | 由用户决定删除备份或从 webp 重新生成 |
