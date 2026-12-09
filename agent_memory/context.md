# 项目上下文

> 本文档维护项目级上下文信息，供 agent 在开始非简单任务前读取。
> 只保留当前有效信息，不写成无限追加日志。
> 文件过长时先压缩为摘要，再归档旧内容到 agent_memory/archive/ 。

## 项目概述
河滴答@一键开阀器：校园饮水机一键开阀 Android 客户端。原生层完成 CAS→UIS→UWC 认证拿 Token，WebView 加载学校 SPA（`uwc_webapp`）并注入 Token/企业微信 Mock，`h5call://` 协议桥接。正式版 `v1.1.3`（已发布，GitHub `Latest`）；最新整合测试版 `v1.1.16-beta`（`versionCode 22`，`master@574228b`），GitHub Pre-release 已发布；此前两条测试线为 `v1.1.15-beta`（直开小组件）/ `v1.1.14-beta`（流体云）。

## 技术栈
Kotlin 2.0.21 + Compose M3 + Hilt + Navigation3 + Room + DataStore + CameraX/ML Kit + Retrofit/OkHttp（三实例）+ WorkManager + Glance；后端 Flask（PythonAnywhere）；更新走 GitHub Releases 多源下载。

## 目录结构
- `app/src/main/java/com/hgu/watervalve/`：全部 Android 代码
  - `ui/` 界面层（navigation/login/home/valve/record/update/**glass**/**theme**；`ui/webview/` 死包已于 Batch C 移除）
  - `data/remote/`（api 三实例 + `@CasClient` 独立原生 CAS 客户端、`cas/` 零依赖解析/RSA/Cookie 回收、crypto/UwcCrypto、cookie/SessionCookieJar）
  - `data/repository/`（Auth 含 Compare-And-Refresh 与 TGC 两级自愈 / Device / DeviceSync / Update / **ValveControl**）
  - `data/local/`（Room `watervalve.db` v5 含索引与无损 `MIGRATION_4_5` + `security/` KeystoreCrypto AES-256-GCM 句柄缓存 & LoginAttemptGuard 防锁号闸门 + `AppSessionCleaner` + DataStore SessionManager 含损坏容错与**永不清空**的独立 `ui_prefs`）
  - `worker/`（TokenRefreshWorker 12h、UpdateCheckWorker 48h）
  - `notification/`（流体云 Notifier/Receiver）、`widget/`（列表 Widget + **单设备直开小组件**）、`di/`、`util/Constants.kt`（URL/密钥/UA 常量）
- `sync_server/main.py` & `sync_server/templates/admin.html`：Flask 后端 + SQLite（WAL，`watervalve.db`，自动迁移 `devices.json`/`banned.json`）+ `/admin` 可视化账号管理台，支持设备云同步、`X-Student-Id` 学号档案、近 7 天原生开阀用水统计（保留 90 天）、封禁拦截（`403 banned`）与 Release 代理
- 详细代码地图见项目根 `AGENTS.md`；代码检索用 codegraph（见 `AGENTS.md`）

## Ponytail 项目级配置
- 技能：`.agents/skills/ponytail/SKILL.md`；项目 hooks：`.codex/hooks/ponytail/` 与 `.codex/hooks.json`。上游技能和模块固定为 `DietrichGebert/ponytail` 提交 `9cc65d03aa2da1db7121b912d03596409ee340b8`；`entry.js` 为源项目适配入口。
- Hook 状态及默认配置通过 `entry.js` 保存在 `.codex/ponytail-data/`，该目录已加入 `.gitignore`。项目级 hooks 须在 `/hooks` 审查并信任后才运行。

## 关键约定
- **主动维护记忆**：任务开始前读三份记忆；阶段变化和最终答复前主动更新相关文件并核对写入结果，无需用户提醒。执行规则见根目录 `AGENTS.md`「记忆维护（主动执行）」。
- 关键规则（违反会出 Bug）见根目录 `AGENTS.md`：Chrome UA 非微信 UA；`uwc_webapp`（SPA，无下划线）vs `uwc_web_app`（API，有下划线）；UWC API 全在原生层；QR 扫码非 BLE；WorkManager 默认初始化器禁用；更新 APK 命名 `xiaohedida_v[版本].apk`，Release body `[FORCED]` 标记强制更新。
- 版本号在 `app/build.gradle.kts` 手动维护；一键构建 `build_phase1.bat`。
- **发版约定（双会话并行）**：直开小组件线版本号末尾**奇数**、流体云线**偶数**；测试版**一律 `--prerelease`**，正式版才进 `Latest`。

## 当前阶段
- `2026-10-18` 已完成流体云与直开小组件两条开发线整合，合并至 `master@574228b` 并发布 GitHub Pre-release `v1.1.16-beta`（`versionCode 22`）；本地暂存包与说明在 `release_staging/`。
- `2026-12-08` 已确认放弃实体按钮开发且不保留备份，并清理工作区实体按钮源码、固件、部署配置与 `F6`–`F14` 方案文档及空分支 `codex/physical-button`；本地当前回到 `master@574228b`（`v1.1.16-beta`）无实体按钮基线。
- `2026-12-08` 已从 `master@574228b` 切出分支 `refactor/liquid-glass-ui`，完成 Liquid Glass UI 重构 **Step 0 + Phase 1 + Phase 2 + 冷启动首滑性能重构 + Phase 3 动效优化（第一、二批，已真机验收）** 以及 **登录加固与 Glisse 悬浮登录 Modal（P1 + P2 + P3 及两轮实网 CAS/网页键盘适配修复，真机登录验证通过）**，并已完成 **设备双端同步与 `/admin` 管理台上线**、**合并前 UI 参数固化与全仓深度审计（4 组 43 项 UI 参数已固化、正式版关闭连击版本号解锁及持久化参数水合）** 以及 **合前优化 Batch A（合并前 P0 止血）+ Batch B（核心性能跃升与服务端线上部署）**，工作区变更暂未 commit / push：
  - 锁定 `dev.chrisbanes.haze:haze:1.6.10`（Kotlin Metadata `[2,1,0]`，兼容 Kotlin `2.0.21` + Compose BOM `2024.12.01`，由 `ui/glass/GlassOpticalLayer.kt` 单点封装）。
  - Phase 1：扩展独立 `ui_prefs` DataStore（`SIMPLIFIED_GLASS` / `DEVELOPER_OPTIONS_ENABLED` / `SCAN_BUTTON_LIQUID_GLASS` / `TAB_BAR_TUNING` / `MENU_TUNING` / `TRANSITION_TUNING`，退登不重置）与 `MainActivity` 同步冷启预读；落地「河滴答·冰川水蓝」双主题与静态蓝噪点弥散底景、`ui/glass/` 设计系统、`MainShellScreen`（`HorizontalPager` 双向划屏联动 + 常驻 `LIQUID_GLASS_LENS_AGSL` 液态玻璃底栏 + 14 项固化参数 + 扫码圆钮样式切换）、`HomeScreen`/`DevicesTabContent` 及全屏 `QrScanScreen`（`COMPATIBLE` TextureView + 首帧防黑闪 + 单手拇指热区 + 手电筒重绑同步）。
  - Phase 2：新建 `ui/glass/GlassSheetAndInputs.kt`（同 Window `GlassSheet`、`GlassSwitch` 零自采样按压/拖动拉伸胶囊、`GlassAccordion` `TileRadius = 18.dp` 折叠面板、`GlassProgressBar` 支持 `progress < 0f` 不确定态）；精修 `ui/record/RecordScreen.kt`（`RecordCard` `glassListCard()` + 玻璃状态微章、水滴空状态、独立路由壳升级为兄弟树顶栏 + `GlassDialog`）；新建 `ui/home/SettingsTab.kt`（6 组 Apple 风格玻璃卡 + 3 组 `GlassAccordion` 7 条使用指南 + `GlassSwapText` 更新反馈 + 邮箱一键复制 + `OnboardingGlassSheet`，完整保留「扫码按钮液态玻璃」开关与 5 连击版本号解锁 `DeveloperOptionsCard`）并清理 `HomeScreen.kt` 过渡代码、接线 `MainShellScreen.kt`（并将 `GlassOverlayHost` 置于 `QrScanScreen` 之上确保强更/封禁可见）；精修 `ui/valve/ValveScreen.kt` 与 `ui/login/LoginScreen.kt`（严禁对 WebView 挂 `hazeSource`，保留 `CasWebView`/`CasWebViewClient` 零改动，紧凑 `46dp` 占位冰川顶栏、开阀 `StatusOverlay` 上移顶部 `8dp`/左右 `56dp` 并区分 Loading/Success/Error、登录居中玻璃认证卡 + `GlassDialog`）；`ui/update/UpdateDialog.kt` 6 种弹窗统一收敛至同 Window `GlassDialog`（强更/下载中 `dismissible = false`、去 emoji 换图标徽章、修复 `progress < 0f` 负字节显示）。`widget/` 保持零改动。
  - 冷启动首滑性能深度重构（2026-12-08 晚，真机 `1264×2780 @ 560dpi` 实测驱动）：`wechat_qr.png` `git mv` 至 `res/drawable-nodpi/` 并配 IO 线程 `RGB_565` 异步缓存（消除 560dpi 主线程 3.5× 放大解码 ~33.6 MB 卡顿）；`SessionManager.preloadStartupState()` 并行一次读取 DataStore + `MainActivity.onNewIntent` 状态驱动不再重建 Compose 树；`GlassShader.kt` 引入长生命周期 draw-phase `LensShaderHolder`、AGSL AABB 快速剔除与阴影分支剪枝并修复 `sign(0)` 中轴接缝；`GlassControls.kt` 重构为 draw-phase 零重组统一 `TabBarPhysicsState` 状态机（常驻 `Layer B/C` 静止态截断 `drawContent()` 保 Zero Idle Cost，修旋转尺寸缓存、拖回原页卡半屏、`Role.Tab` 无障碍及降级闪烁）；`MainShellScreen.kt` 拆离 `MainTopBar`/`MainBottomBar`/`MainTabBackHandler` + `Snapshot.withoutReadObservation` + 去除页容器 `alpha < 1f` 双全屏 28 MB 离屏 FBO + `Channel.CONFLATED` 拖动 + 首帧后预加载 3 页。核心三文件净减 ~500+ 行。
  - Phase 3 动效优化 · 首批（Glisse 水滴下拉菜单 + 收藏迁入菜单 + Telegram 风格星标进出场 + 菜单调参，已真机实测微调固化）：新建 `ui/glass/GlassMenuMorph.kt` 忠实移植 Glisse `Menu` 水滴变形算法（菜单宽收紧至 `114–124.dp` 为原 1/2、先收束蓄力、垂坠摇摆、梨形不对称圆角、`MoreVert` 图标无缝模糊融出、内容焦散浮现、欠阻尼回吸过零即收、按压微抬、指数橡胶漂移与滑选高亮底板），并扩展 `GlassOverlayHost` 支持退场期 `interceptPointer = false` 非阻塞透传；`HomeScreen.kt` 将收藏操作迁入 `MoreVert` 菜单（「收藏设备 / 取消收藏」+ 分隔线 + 「删除」），`FavoriteStarBadge` 置放于设备卡片最前方彻底避开右侧菜单遮挡（未收藏 0 宽隐藏，切换时即时播放 Telegram 风格弹簧弹跳+旋转+一次性星芒粒子/光环爆发及顺滑退场，非拖拽卡片挂 `animateItem` 平滑移位）；新增 `MenuGlassTuning` 并固化真机实测 13 项默认参数（`openStiffness=387`, `openDampingRatio=1.06`, `closeStiffness=269`, `closeDampingRatio=0.97`, `squeezeStrength=0.26`, `dropletDropFactor=1.04`, `dropletSwingDeg=15.44`, `horizontalThrow=0.53`, `contentBlurDp=6.09`, `pressLiftDp=11.48`, `rubberPullDp=9.66`, `menuBlurDp=7.49`, `menuTintAlpha=0.25`，持久化至 `ui_prefs` `MENU_TUNING` 并接入 `MainActivity` 预读与 `SettingsTab.kt` 开发者选项面板+原地预览入口）。
  - Phase 3 动效优化 · 第二批（扫码 App 展开 + 设备卡片容器变形独立原生开阀页 + 转场调参）：
    - 纯原生关阀与统计：`UwcApiService.kt` 补齐 `POST uwc_web_app/bluetoothApp/closeValueOnline`；`ValveControlRepository.kt` 补齐 `closeValveOnline`（含单会话失效自动 `refreshUwcToken()` 重试与 `normalizeServerTimestamp` 规避 Gson Double 科学计数法隐患）；`UwcCrypto.parseDataField` 兼容 `String`/`Map`；`WaterRecordDao` 新增 `observeOpenCountByDevice`（零 DB 迁移）。
    - 独立原生开阀页（彻底移除开阀页 WebView）：重构 `ValveViewModel.kt` 与 `ValveScreen.kt`（`NativeValveControlPage` + Deep-Link 兼容 `ValveScreen`），进入即「就绪态」，手动点击 188dp 液态玻璃大圆钮开关阀（出水态水波纹光环 + 等宽计时器 + 本地开阀次数统计胶囊 + 物理停水一键重置，真实写入 `open`/`close` 用水记录），退出收束即复位就绪态。
    - 容器变形与 App 展开转场：新建 `ui/glass/GlassContainerTransition.kt`（支持 `ContainerMorphMode.AppLaunch` 与 `CardTransform` 双模式、draw-phase `MorphClipRectShape` 零重组裁剪、饱满 `42.dp` 屏幕大圆角过渡、临界阻尼可打断弹簧、空白/顶部下拉跟手缩回及 API 31+ `createBackdropBlurEffectOrNull` 底层动态高斯景深模糊）；`MainShellScreen.kt` + `HomeScreen.kt` 锁定无转场 1.0x 原位坐标防止底层缩放污染，扫码圆钮/空状态按钮按对标 ColorOS 相机 App 的整屏等比缩放+按钮实体 1:1 融变展开/收束，设备卡片采用 1:1 像素级 `DeviceCardMorphMirror` 双面交叉融变（移除多余窗口外轮廓白边、收束期提前淡出顶栏与底部胶囊、复刻卡片显形时容器背板退至透明，彻底消除关闭切换跳变）；底层主页仅做矩阵微缩放退后与动态景深模糊（静止态 `renderEffect = null` 保 Zero Idle Cost）；新增 `TransitionGlassTuning`（9 项参数，含 `backdropBlurDp`，持久化至 `ui_prefs` `TRANSITION_TUNING`，接入 `MainActivity` 预读与 `SettingsTab.kt` 开发者选项面板统一保存/还原/重置/复制）。
  - 登录加固与 Glisse 悬浮登录 Modal（2026-12-08 晚，按 `/grill-me` 8 项决策从原独立分支合入本分支全量落地 P1 + P2 + P3）：
    - **P1 安全加密与防锁号**：新建 `data/local/security/`（`SecretCipher`、`KeystoreCrypto` AES-256-GCM 无状态加解密与 `v1:` 密文格式、`LoginAttemptGuard` 按 `sha256(studentId)` 分桶 + `HMAC-SHA256` 语义防锁号闸门 8s/60s/300s & 30min 5 次、`SecurityModule`）与 `AuthSessionStore`；`SessionManager` 实现 6 敏感键单事务原子惰性迁移并删 `cas_ticket`、无硬件纯内存旁路（拒存 `CASTGC`）、非空合并写 `saveCasCookies`、RSA 公钥 7 天持久化缓存、`MODAL_TUNING` 键与 `preloadUiPrefs()`，**`ui_prefs` 永远不清空**；`AndroidManifest.xml` 关联 `backup_rules.xml` 与 `data_extraction_rules.xml` 排除 `session.preferences_pb` 与 `watervalve_login_guard.xml`。
    - **P2 原生 CAS 协议与续签**：新增测试依赖 `okhttp-mockwebserver:4.12.0`（生产零新增依赖）；`AppModule` 抽取共享 `ConnectionPool`/`Dispatcher` 并以全新 Builder 构建 `@CasClient`（禁重定向、DEBUG 仅脱敏 `HEADERS`）；新建 `CasHtmlParser`、`CasRsaCipher`（UTF-8 小端 16-bit 分块）、`CasAuthClient`（前后台 CookieJar 严格隔离、多跳相对重定向+`ST-` 即刻截断、HTTP 200 强制刷新 `execution`、进/退短信置空上下文）、`CasCookieHarvester`；`SessionCookieJar` 补置 `restoredFromStore = true`；`AuthRepository` 实现 `Mutex` + `staleToken` Compare-And-Refresh、`sessionEpoch` 防退登幽灵写回、Gson `Double(1.0)` 兼容与 Level 0-A/0-B 两级自愈（网络错/5xx 绝不判废 `CASTGC`）；`ValveControlRepository` 在 `openValveOnline` 与 `closeValveOnline` 两处均透传 `staleToken`。
    - **P3 Glisse `Modal` & `Progress` + 悬浮登录与单主壳层**：新建 `AppSessionCleaner`（`NonCancellable` 原子清理 Room/缓存/WorkManager/WebView Cookie 超时等待+`flush()`，刻意保留防锁号计数与 `ui_prefs`）；新建 `ui/glass/GlassModal.kt`（忠实移植 Glisse `Modal`：三段式无硬分割线、悬浮 Header、滚动顶部 `48.dp` 柔化渐隐遮罩、打开 `520/0.92` & 关闭 `900/1.00` 弹簧、`GlassModalBackdropController` 多通道最大值聚合）与 `SessionRestoringPill`；升级 `GlassProgressBar` 为 Glisse `Progress`（`6.dp` 纯色半透轨、无描边阴影、不确定态 `40%` 宽 `-100%→+250%` `1400ms` ease-in-out）；新建 `StartupViewModel`（异步 `Dispatchers.IO` 检查 + 5s 静默续签 + `Channel<DeepLinkTarget>`）；重构 `LoginViewModel`、`LoginScreen`（`LoginModalOverlay`：允许关闭进只读预览态、Compose `ContentType.Username/Password` 直挂 `BasicTextField`、短信验证在同 Modal 内平滑切步 6 格 OTP）与 `CasWebViewFallback`（大尺寸 `RoundedCornerShape(26.dp)` 硬件圆角悬浮 Modal、启动前清 Cookie、`MIXED_CONTENT_NEVER_ALLOW`）；`AppNavigation` 改为常驻 `HomeRoute` 单主壳层 + Navigation3 `entryDecorators`，移除 `finishAffinity()`；`HomeScreen` 新增低对比静态占位设备卡（空列表且 Modal 打开时垫底，关闭淡出显真实空态+登录钮）；`MainShellScreen` 联动底层高斯模糊/退后缩放、顶部恢复胶囊、退出弹窗内勾选「同时清除已记住的学号」（不额外加全清按钮）与认证态门控；`SettingsTab` 接入 7 项 `[Modal]` 实时调参与「预览登录 Modal」（3 态切换）；定点修复 `UwcWebView.kt` 跨站 `.hgu.edu.cn` / `cas.hgu.edu.cn` Cookie 写入。
  - **合前优化 Batch A（2026-12-09，合并前 P0 止血完成）**：
    - UI/相机：`GlassContainerTransition` 复位与收束期 `BackHandler` 吞键、`GlassModal` `rememberUpdatedState` 防打断误卸载、`GlassMenuMorph` 大字体宽度放宽至 `128–220.dp`、`ValveViewModel.isValveAlreadyStoppedMessage` 排除网络错误、`QrCodeScanner`/`QrScanScreen` 成员复用与 `AtomicBoolean` 暂停/恢复消黑闪并关闭相册扫描器。
    - 认证/加密/导航/刷新：`KeystoreCrypto` 仅永久失效重建主密钥、`SessionManager` 损坏单键清理与单事务 `saveAuthenticatedSession`、`SessionCookieJar` 去异步写盘与严格 `YKT_HOST` 匹配、`AuthRepository` 登录/刷新互斥、`LoginViewModel` 退登取消飞行协程、`AndroidManifest.xml` `singleTop` + `MainActivity`/`StartupViewModel`/`AppNavigation` Deep-Link 去重与退登清零、`CasWebViewFallback` HTTPS/学校域名白名单与 `stopLoading()`、`TokenRefreshWorker` 日志脱敏与已登录态 12h 调度恢复。
    - 同步/小组件/发版/后端：`DeviceSyncRepository` `localMutationSeq` 防并发清脏与 `normalizeDevice` 过滤空 `id`；`ValveDirectClickActivity` 接入封禁阻断与开阀上报、`AppSessionCleaner` 退登清 `widget_direct` 并刷新桌面小组件；移除 `SYNC_BUILD_TAG`、启用 Release R8 + 资源裁剪（`app/proguard-rules.pro`）、`network_security_config.xml` 全站禁明文、备份排除 `watervalve.db` 与 `widget_direct`、清理根目录杂物并归档 12-08 交接文档、修正 `.bat` 脚本 `JAVA_HOME`；`sync_server/main.py` 修复 `GET /` 遮蔽、`-beta` 代理正则与流关闭、载荷上限与白名单、流式原子上传、CSRF 同源校验、登录失败限流与 CORS 收窄（暂未部署线上，待 Batch B 一并上传）。
  - **合前优化 Batch B（2026-12-09，核心性能跃升 + 服务端线上部署完成）**：
    - B1/B2 UI 与渲染：`GlassModalBackdropController` 零重组、`BackdropBlurEffectHolder` `0.5px` 量化缓存、`MainTopBar`/`MainBottomBar` 消除 Modal 实时模糊且 `MainBottomBar` IME 保持常驻、`GlassModal` 去掉 `Offscreen`+`DstIn` 离屏 FBO；`GlisseGlassDropdownMenu` 几何/遮罩/模糊缓存/plate 下沉与 `itemRects` 判等写；`GlassRefractionShaderHolder` + `GlassPressState`(`Animatable`) + `GlassSurface` 状态读取器；`SquircleShape` 无状态化；`GlassSegmentedControl`/`GlassSwitch` 下沉缩放位移；`ScanBeamLine` 按需激活；`HomeScreen` 懒挂载菜单与 `RecordScreen` `contentType`。
    - B3/B4 数据层与服务端：`KeystoreCrypto` 缓存 `SecretKey`、`LoginAttemptGuard` 复用 `inMemoryHmacKey`；`SessionManager` 损坏容错 + `secretFlow` 单键 `distinctUntilChanged` + 单次短路 `readColdStartSnapshot()`；Room 升版 v5 注册无损 `MIGRATION_4_5` 建索引并保留 `v4` 升级数据；`DeviceDao` 批量事务与 `replaceAll` 差异检查；`HomeViewModel` `WhileSubscribed(5_000)`；`@UwcClient` `callTimeout(25s)` 与 `UpdateRepository` 复用 `@GitHubClient`；`sync_server`（WAL 仅初始化执行、读接口 300s 写节流、90d 清理按小时节流、UTC+8 全量日统计、LIKE 转义、`/api/release/latest` 锁缓存、`admin.html` 竞态/转义/弹窗错误处理）已覆盖部署至 PythonAnywhere 并实测通过。
  - **合前优化 Batch C（2026-12-09，瘦身重构 + 单测补齐 + 真机 R8 Release 验收完成）**：
    - 清理 `ui/webview/` 4 个死包文件、`LoginRoute`/`RecordRoute` 及兼容壳、`HomeScreen`/`MainShellScreen`/`GlassProgressBar` 死参数与 `@Deprecated` 扫码方法；
    - `GlassTokens.kt`（`FloatTuningSpec` + `GlassTuningGroup`）+ `SettingsTab.kt` 表驱动重构 4 组 43 项调参净减 ~368 行（100% 保留默认参数、序列化 key 与 `!BuildConfig.DEBUG` 门控）；合并 `toStrokePathSafe()`、`AuthSessionStore.resolveStudentId()`、`ValveControlRepository.executeEncryptedWithRetry`（兼容 Gson `1.0` 与 HTTP 401/403/`token失效`）、`UwcCrypto` 安全解析、`AppSessionCleaner` 复用 `CasCookieHarvester`、`LoginFormState` 改 `data class`、补齐 `CancellationException` 重抛；
    - 补齐 `StartupViewModelTest`（5）、`ValveControlRepositoryTest`（12）、`DeviceSyncRepositoryTest`（10）、`GlassSettingsTest`（18）。
  - 验证状态：`.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease --no-daemon` 全通过（**16 文件 156 用例** 0 失败 0 错误 0 跳过）、`app-debug.apk`（`47,888,148` 字节，`2026/12/9 15:05:11`）、`app-release.apk`（**R8 混淆与资源裁剪开启**，`25,594,225` 字节，`2026/12/9 15:05:11`，含 `lintVitalRelease` 通过）；`sync_server/test_main.py` **10/10** 通过；线上 `https://hcei.pythonanywhere.com/`（200）、`/api/health`（200）、`/api/devices/probe`（401）、`/admin`（200）实网验证通过；真机 `c61d37b4`（PJE110）R8 Release 覆盖安装成功，冷启 3 次 `458/334/395ms`、滑动/切 Tab 271 帧 Janky `3.32%`、`0 Missed Vsync`、GPU 95th `10ms`、进程 `pid 13364` 零崩溃；静态红线全通过。即将精确暂存提交并合并至 `master`。

## 流体云（ColorOS 16 / Android 16 Live Updates）关键事实
- 实现：`notification/FluidCloudNotifier.kt`（通知、60s 超时、命名后 2s 消失）、`FluidCloudTexts`（文案纯函数）、`FluidCloudActionReceiver`（RemoteInput 命名 → 入库/改名 → 云同步）、`FluidCloudRenameAction`（动作分派纯函数）。
- **四要件缺一不可**：①`Notification.ProgressStyle`（用具体进度值，不定进度不被识别）②`setOngoing(true)` ③Manifest 声明 `android.permission.POST_PROMOTED_NOTIFICATIONS`（字符串权限，SDK 无常量）④通知 extras 写 `android.requestPromotedOngoing=true`（等价 androidx.core 1.19.0 `setRequestPromotedOngoing`，1.19.0 要求 compileSdk 37，故不升依赖）。
- **ColorOS 特性**：`canPostPromotedNotifications()` 对第三方恒 false（诊断里显示“未允许”属误报，以状态栏实况为准）；应用通知设置里的「流体云显示实时活动」开关只在首次成功发出胶囊格式通知后出现；流体云卡片**只渲染一个 action**（故只保留「命名设备」，删掉忽略）。
- **渠道**：`fluid_cloud_channel_v2`（IMPORTANCE_DEFAULT + 静音；重要性创建后不可改，旧 `fluid_cloud_channel` 已清理）。
- App 在前台时胶囊被系统抑制是设计行为（回桌面/锁屏可见），验证胶囊必须退出应用看状态栏。

## 已知约束
- 构建需 JDK 21（脚本内已配置路径）+ Android SDK `D:\Android\Sdk`。
- 无独立签名配置，release 用 debug 签名（与历史版本一致，可覆盖升级）。
- UWC Token 12h 自动刷新；**学校按单会话校验，App 冷启动或刷新会顶掉旧 UWC**（`ValveControlRepository` 识别登录类错误后刷新重试）。
- 本项目代码图谱已建：`.codegraph/`（文件改动自动同步），CLI 在 `D:/Reasonix/npm-global/codegraph.cmd`。

## REA 7.0.0 项目级 APK 分析环境
- **安装边界**：全部安装于项目级隔离目录 `.tools/rea/`（已加入 `.gitignore`），未修改系统全局 Node.js、未改动 `~/.gemini/config/`、未配置 Codex、暂未安装 Ghidra。
- **组件清单**：
  - 便携 Node.js：`v24.23.0`（`.tools/rea/node/node.exe`，满足 `rea-agents@7.0.0` 的 `^24.22.1` 引擎门槛）
  - REA CLI/MCP：`rea-agents@7.0.0`（`.tools/rea/node_modules/rea-agents/`，含 Windows 原生模块 `rea-windows-x64.node`）
  - JADX：`jadx-headless-mcp-0.8.0-all.jar`（`.tools/rea/android/`，配合 `JAVA_HOME=D:\Android\jdk21`）
  - Apktool：`apktool_3.0.3.jar` + `.tools/rea/android/apktool.bat`
  - ADB：`D:\Android\Sdk\platform-tools\adb.exe`（`37.0.0-14910828`）
- **入口与配置**：
  - 命令行包装器：`.tools/rea/rea.cmd` 与 `.tools/rea/rea.ps1`（已注入全部环境变量）
  - Antigravity 项目级 MCP：`.agents/mcp_config.json`（server 名 `rea`）
  - 项目级 Skill：`.agents/skills/reverse-engineer-anything/`（`rea-agents@7.0.0` 同版本拷贝）

- `2026-12-09` 设备云同步双端修复与 `/admin` 管理台上线上线：`sync_server` 升级至 SQLite（自动迁移存量 4 用户 9 台设备并保留原 JSON），正式启用 `SYNC_AUTH_TOKEN` 鉴权并上线 `https://hcei.pythonanywhere.com/admin` 可视化控制台；Android 端修复 `HomeViewModel.pushToCloud()` 滞后快照竞态，落地 `Mutex` 串行、`DeviceDao.replaceAll`、`devicesDirty` 脏标记、老用户首启防误清、`X-Student-Id` 学号上报、App 内原生开阀上报（`widget/` 零改动）及 `403 banned` 封禁闭环。
