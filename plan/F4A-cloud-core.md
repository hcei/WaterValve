# F4A — 流体云核心：通知器 + 渠道 + 开关数据层

> 状态：✅ 已完成（commit 6087d6e，2026-08-29，主 Agent 验证：diff 逐项核对 + 复跑编译与全量单测 99 用例全绿；注：首次派发的子 Agent 被取消前已写好文件，二次派发核对内容一致未重写）
> 前置模块：无（F4 首模块）
> 允许改动文件：
> - 新增：`app/src/main/java/com/hgu/watervalve/notification/FluidCloudNotifier.kt`
> - 新增：`app/src/main/java/com/hgu/watervalve/notification/FluidCloudTexts.kt`
> - 修改：`app/src/main/java/com/hgu/watervalve/data/local/datastore/SessionManager.kt`（仅追加开关字段）
> - 新增：`app/src/test/java/com/hgu/watervalve/notification/FluidCloudTextsTest.kt`

## 目标

建立"扫码绑定胶囊"的全部基础设施：通知构建/更新/取消、通知渠道、开关存储、文案纯函数。**本模块不碰任何 UI 与业务流程**，HomeScreen/HomeViewModel 一行都不改（F4C/F4D 才挂接）。完成后胶囊还不会被触发——这是预期，不算缺陷。

## 行为定义

1. `FluidCloudNotifier`（`@Singleton`，构造注入 `@ApplicationContext`）公开 API：
   - `suspend fun postBinding(deviceId: String, qrContent: String, displayName: String, isNewDevice: Boolean): Boolean` —— 构建 Live Update 胶囊并发送；发出返回 true；**任何前置不满足（SDK_INT<36 / 通知权限未授权 / `canPostPromotedNotifications()` 为 false）静默返回 false**，绝不抛异常到调用方。
   - `fun updateNamed(displayName: String, wasNewDevice: Boolean)` —— 命名提交后更新胶囊文案。
   - `fun cancel()` —— 取消胶囊（含重置 60s 超时计时）。
2. 胶囊规格（固定 `NOTIFICATION_ID = 2101`，渠道 `fluid_cloud_channel`"设备绑定动态"，IMPORTANCE_LOW）：
   - Live Updates 三要素：`Notification.ProgressStyle`（`setProgressIndeterminate(true)`）+ `setOngoing(true)` + `setShortCriticalText(...)`；并 `setCategory(Notification.CATEGORY_PROGRESS)`；smallIcon 沿用 `android.R.drawable.ic_dialog_info`（与 UpdateCheckWorker 一致，不新增资源）。
   - 新设备：折叠短文本 `已绑定`；标题 `设备已绑定`；正文 `给设备起个名字，方便以后使用`。
   - 已存在设备：折叠短文本 `已绑定：{displayName}`；标题 `设备已绑定`；正文 `当前名称：{displayName}`。
   - 点击胶囊打开 MainActivity（`FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_CLEAR_TOP`，PendingIntent FLAG_IMMUTABLE）。
   - **60 秒超时自动 cancel**（内部 CoroutineScope，每次 post 重置）。
   - 单实例：固定 id，重复 post 覆盖上一条。
3. `SessionManager` 追加：`FLUID_CLOUD_ENABLED = booleanPreferencesKey("fluid_cloud_enabled")`；`val fluidCloudEnabled: Flow<Boolean> = ... ?: true`（**默认开**，用户决策 D3）；`suspend fun setFluidCloudEnabled(enabled: Boolean)`。仿 AUTO_CHECK_UPDATE（:35/:89）模式。
4. `FluidCloudTexts`（纯函数 object，为单测而抽）：`foldText(displayName, isNewDevice)` / `title()` / `body(displayName, isNewDevice)` / `namedTitle(displayName)` 等胶囊文案生成，规则同上。

## 范围边界

- 不改 HomeScreen / HomeViewModel / Manifest / DeviceRepository / UpdateCheckWorker / Constants。
- 不引入新依赖（Notification/ProgressStyle 全是框架 API；**API 36 类引用必须包在 `Build.VERSION.SDK_INT >= 36` 分支内**）。
- RemoteInput 按钮/输入框属于 F4B，本模块不做。
- 通知渠道创建放在 postBinding 内部（先 ensureChannel 再 notify，同 UpdateCheckWorker 模式）。

## 任务清单

- [ ] 1. `SessionManager` 追加开关字段 + Flow + setter（默认 true）
- [ ] 2. `FluidCloudTexts` 文案纯函数 + `FluidCloudTextsTest`（新设备/已存在/命名后三类文案逐条断言，含空名边界）
- [ ] 3. `FluidCloudNotifier`：渠道 + postBinding/updateNamed/cancel + SDK_INT>=36 守卫 + 权限与 canPostPromotedNotifications 检查 + 60s 超时
- [ ] 4. 编译通过 + 全量单测不红 + 新增单测绿

## 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
```

## 子 Agent 提示词（vibe coding 最小任务，自包含，原样复制使用）

```text
你是 WaterValve 项目（Android/Kotlin 2.0.21/Compose M3/Hilt/Room）的模块开发 Agent。项目根：D:\Reasonix\Reasonix_project\WaterValve，工作分支：feature/scan-sort（开工前确认：git branch --show-current）。

【任务】建立 ColorOS 16 流体云胶囊（Android 16 Live Updates 通知）的基础设施：FluidCloudNotifier + 通知渠道 + SessionManager 开关字段 + 文案纯函数。本模块不碰 UI 和业务流程，完成时胶囊尚不会被触发，这是预期。

【已核实事实，直接采用不必重查】
- 项目 compileSdk=36，API 36 类（Notification.ProgressStyle、setShortCriticalText、CATEGORY_PROGRESS、NotificationManager.canPostPromotedNotifications()）已在本地平台核实存在；所有 API 36 引用必须包在 if (Build.VERSION.SDK_INT >= 36) 分支内，否则旧系统类加载崩溃。
- 通知先例：app/src/main/java/com/hgu/watervalve/worker/UpdateCheckWorker.kt（渠道创建 :101 NotificationChannel + createNotificationChannel、NotificationCompat.Builder、权限检查 :133 ContextCompat.checkSelfPermission(POST_NOTIFICATIONS)、NOTIFICATION_ID=2001）。
- SessionManager（app/src/main/java/com/hgu/watervalve/data/local/datastore/SessionManager.kt）开关模式：AUTO_CHECK_UPDATE=booleanPreferencesKey("auto_check_update")（:35）、Flow ?: 默认值（:51 模式）、suspend setter setAutoCheckUpdate（:89）。
- 显示名惯例：customName?.ifBlank{null} ?: name。POST_NOTIFICATIONS 权限已在 AndroidManifest 声明。

【实现要求】
1) SessionManager 追加：FLUID_CLOUD_ENABLED=booleanPreferencesKey("fluid_cloud_enabled")；val fluidCloudEnabled: Flow<Boolean> = dataStore.data.map { it[FLUID_CLOUD_ENABLED] ?: true }（默认开）；suspend fun setFluidCloudEnabled(enabled: Boolean)。只追加，不动既有代码。
2) 新建 notification/FluidCloudTexts.kt：object FluidCloudTexts，纯函数生成胶囊文案——foldText(displayName, isNewDevice)：新设备="已绑定"，已存在="已绑定：{displayName}"；title()="设备已绑定"；body(displayName, isNewDevice)：新设备="给设备起个名字，方便以后使用"，已存在="当前名称：{displayName}"；namedTitle(displayName)="已绑定：{displayName}"。
3) 新建 notification/FluidCloudNotifier.kt：@Singleton class FluidCloudNotifier @Inject constructor(@ApplicationContext private val context: Context)。companion object：NOTIFICATION_ID=2101、CHANNEL_ID="fluid_cloud_channel"。公开 API：
   - suspend fun postBinding(deviceId: String, qrContent: String, displayName: String, isNewDevice: Boolean): Boolean：ensureChannel（NotificationChannel"设备绑定动态" IMPORTANCE_LOW）→ 前置检查（SDK_INT>=36 且 NotificationManagerCompat.areNotificationsEnabled() 且 NotificationManager.canPostPromotedNotifications()，任一不满足 return false）→ 构建通知：NotificationCompat.Builder(context, CHANNEL_ID).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(FluidCloudTexts.title()).setContentText(FluidCloudTexts.body(...)).setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS).setContentIntent(PendingIntent.getActivity(... MainActivity, FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_CLEAR_TOP, FLAG_IMMUTABLE))，SDK>=36 分支内再 setStyle(Notification.ProgressStyle().setProgressIndeterminate(true)) 与 setShortCriticalText(FluidCloudTexts.foldText(...))（注意 NotificationCompat.Builder 与 Notification.Builder 的 style 兼容：若 NotificationCompat 不识别 ProgressStyle，则整条通知在 SDK>=36 分支改用 Notification.Builder 构建框架版，两选一以编译通过且 ProgressStyle 实际生效为准）→ notify → 启动 60s 超时协程（到点自动 cancel()）→ return true。deviceId/qrContent 存成员变量供后续 update 用。
   - fun updateNamed(displayName: String, wasNewDevice: Boolean)：在 SDK>=36 且已发出前提下，更新同 id 通知：标题=namedTitle(displayName)，正文=wasNewDevice?"设备名称已更新":"设备已重命名"，保持三要素不变，再重排一个 2 秒后自动 cancel 的协程。
   - fun cancel()：NotificationManagerCompat.cancel(NOTIFICATION_ID) 并取消超时协程。所有公共方法必须 catch 住 SecurityException 等异常不外抛。
4) 新增 app/src/test/java/com/hgu/watervalve/notification/FluidCloudTextsTest.kt：断言新设备/已存在/命名后文案逐字符正确，含 displayName 空串边界（foldText 已存在分支空名时应不出现"已绑定："尾随冒号——实现上空名回退"已绑定"）。

【白名单文件】notification/FluidCloudNotifier.kt（新增）、notification/FluidCloudTexts.kt（新增）、data/local/datastore/SessionManager.kt（仅追加）、app/src/test/java/com/hgu/watervalve/notification/FluidCloudTextsTest.kt（新增）。禁止改其他任何文件；发现必须改白名单外文件时停下报告，不要动手。禁止改 agent_memory/ 与 plan/。禁止 git push/merge/rebase。

【验证（必须真实执行并在报告贴输出摘要）】
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
全量单测（含既有 84 个）必须全绿。

【行为自检清单（逐条核对实现）】SDK_INT<36 时 postBinding 直接 false 不构建任何 API 36 对象；权限未授权返回 false；60s 超时自动取消；重复 post 覆盖同一条（固定 id）；updateNamed 后 2s 自动取消；SessionManager 默认 true；所有文案经 FluidCloudTexts 生成（无散落字符串）。

【完成后报告】改动文件与关键点、验证输出摘要、自检清单逐条结果、遗留风险。不要虚报，失败如实说。
```
