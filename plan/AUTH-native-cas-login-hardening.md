# WaterValve（河滴答@一键开阀器）登录加固与独立原生登录 UI 方案

> **状态**：已定稿（Final — 已合入 Round 1 与 Round 2 全部 29 项审阅修定，可供新窗口直接实施）  
> **目标基线**：`master@574228b`（`v1.1.16-beta` / `versionCode 22`）  
> **建议分支**：`feat/auth-native-cas-hardening`（若与 UI 重构等分支并行开发，按 `AGENTS.md` 在独立 worktree 执行并留意 `LoginScreen.kt` / `Color.kt` 协调）  
> **适用范围**：认证存储与加密层（`data/local/`）、CAS 网络层（`data/remote/cas/` + `di/` + `AuthRepository`）、`ValveControlRepository`（仅向 `refreshUwcToken` 透传 `staleToken`）、应用启动与退出链路（`MainActivity` / `StartupViewModel` / `AppNavigation` / `HomeViewModel` / `HomeScreen`）、独立原生登录界面（`ui/login/` + `ui/theme/Color.kt`）、`UwcWebView`（仅移除 `.hgu.edu.cn` 跨站 Cookie 污染）以及 `AndroidManifest.xml` 备份排除规则。**不修改**开阀业务协议、流体云（`notification/`）、桌面小组件（`widget/`）及后端 `sync_server/`。

---

## 0. 新窗口开工指南（Quickstart & 红线）

1. **分支与构建门槛**：
   - 从 `master@574228b` 创建独立分支 `feat/auth-native-cas-hardening`（或独立 worktree）。
   - 每次阶段完成均执行：`run_tests_phase2.bat`（单测）与 `build_phase1.bat`（Debug APK 构建）。
   - **网络缓存提示**：新增测试依赖 `okhttp3:mockwebserver:4.12.0` 当前不在本地 `.gradle` 缓存，Phase 2 首次运行单测时需保持联网以拉取该测试依赖；生产包维持**零新增三方依赖**。
2. **分期执行顺序（每期独立可编译、可单测）**：
   - **Phase 1**：安全加密、惰性迁移、备份规则、防锁号闸门及 Hilt DI 绑定（`SecurityModule.kt`）。
   - **Phase 2**：零依赖原生 CAS 协议层、Compare-And-Refresh（含 `sessionEpoch` 防退登幽灵写回）与纯 JVM `MockWebServer` 测试。
   - **Phase 3**：冰川水蓝独立登录 UI（`Compose UI 1.9.5` / `Material3 1.3.1` 实装 API）、`StartupViewModel`、`AppNavigation` 装饰器、`AppSessionCleaner` 退登原子清理及 `UwcWebView` 跨站 Cookie 定点修复。
3. **不可触碰的工程红线（`AGENTS.md`）**：
   - **UA 规定**：所有面向 CAS 与 `ykt.hgu.edu.cn` 的请求与 WebView 必须使用 `Constants.USER_AGENT`（Chrome Android UA），**绝不使用微信 UA**。
   - **路径规范**：SPA 前端为 `uwc_webapp/`（无下划线），API 后端为 `uwc_web_app/`（有下划线），`CAS_SERVICE_URL` 保持 `https://ykt.hgu.edu.cn/uwc_web_app/`。
   - **UWC 原生层边界**：所有 UWC API 调用与加解密仍在原生 Kotlin 完成，不回退交给 WebView 或注入微信 Bridge。
   - **HiltWorker 初始化**：保持 `WaterValveApplication` 禁用默认 WorkManager 初始化器，不改变 `TokenRefreshWorker` 注入方式。
   - **零外部重度依赖**：不使用 `androidx.security:security-crypto`（已废弃）、`jsoup`、Haze 或 Lottie。

---

## 1. 背景、现状痛点与目标

### 1.1 当前实现痛点（基线 `master@574228b`）
1. **视觉与交互割裂（纯 WebView 承载）**：[LoginScreen.kt](app/src/main/java/com/hgu/watervalve/ui/login/LoginScreen.kt) 直接全屏嵌入学校 CAS 网页（`https://cas.hgu.edu.cn/cas/login`），且混合内容仍为 `MIXED_CONTENT_ALWAYS_ALLOW`（`L163`），冷启动加载慢、键盘适配差。
2. **明文存储敏感凭据**：[SessionManager.kt](app/src/main/java/com/hgu/watervalve/data/local/datastore/SessionManager.kt) 将 `uis_token`、`uwc_token`、`session_cookie` 明文存于 DataStore，且缺少 `AndroidManifest.xml` 备份排除规则。
3. **缺少 CAS 长期票据持久化与跨站 Cookie 污染**：[SessionCookieJar.kt](app/src/main/java/com/hgu/watervalve/data/remote/cookie/SessionCookieJar.kt) 未持久化 `cas.hgu.edu.cn` 的 `CASTGC`、`SESSION`、`sudy_doubleLogin`；同时 [UwcWebView.kt](app/src/main/java/com/hgu/watervalve/ui/webview/UwcWebView.kt)（`L112-L113`）向 `.hgu.edu.cn` 与 `cas.hgu.edu.cn` 写入 YKT `SESSION` 引发跨站同名 Cookie 冲突。
4. **冷启动阻塞与并发刷新互顶**：[MainActivity.kt](app/src/main/java/com/hgu/watervalve/MainActivity.kt)（`L34, L66`）在 `onCreate` 与 `onNewIntent` 使用 `runBlocking` 阻塞首帧且重复 `setContent`；[AuthRepository.kt](app/src/main/java/com/hgu/watervalve/data/repository/AuthRepository.kt) 的 `refreshUwcToken()` 无并发锁，与 [TokenRefreshWorker.kt](app/src/main/java/com/hgu/watervalve/worker/TokenRefreshWorker.kt) / [ValveControlRepository.kt](app/src/main/java/com/hgu/watervalve/data/repository/ValveControlRepository.kt) 并发时在学校单会话机制下互相顶号。
5. **无防锁号保护**：缺少密码错误记录与冷却限流，连续错输易触发 CAS 锁号。
6. **退出链路与 Navigation3 作用域缺陷**：[AppNavigation.kt](app/src/main/java/com/hgu/watervalve/ui/navigation/AppNavigation.kt) 退登后调用 `finishAffinity()` 杀进程且 `NavDisplay` 缺少 `rememberViewModelStoreNavEntryDecorator()`；[HomeScreen.kt](app/src/main/java/com/hgu/watervalve/ui/home/HomeScreen.kt)（`L398` 退登、`L439` 封禁弹窗）均直接全清并异步清理未等 Cookie 落盘。

### 1.2 改造目标
- **单一数据源硬件加密 + 读取时原子惰性迁移**：`AndroidKeyStore`（AES-256-GCM）+ `SessionManager`（单一 DataStore），零永久明文兜底；老用户首次无论由前台还是后台 Worker/桌面小组件触发读取，均自动透明迁移不丢失凭据。
- **Compare-And-Refresh + `sessionEpoch` + 两级自愈**：持久化 `CASTGC` / `casSession` / `casDoubleLogin`，通过 `Mutex` + `staleToken` 值比对精准防并发互顶且兼容单会话被顶重刷，并用 `sessionEpoch` 阻断退登后飞行中响应写回。
- **零生产膨胀原生登录与全量兜底**：纯正则 `CasHtmlParser`、RSA 公钥持久化、按 `sha256(studentId)` 隔离的 `HMAC-SHA256` 防锁号闸门、对齐「冰川水蓝」的纯 Compose 原生页与全清 Cookie 后跳转的 `CasWebViewFallback` 兜底。

---

## 2. 整体架构与三层认证漏斗

### 2.1 三层认证漏斗设计

```mermaid
flowchart TD
    Start["App 启动 / 需要新会话"] --> L0Check{"本地 UWC Token 有效?"}
    L0Check -- "是" --> Home["直接进入主页 / 开阀页"]
    L0Check -- "否 / 单会话失效" --> L0Uis{"Level 0-A: 有 UIS JWT?"}
    L0Uis -- "是" --> RefreshUwc["Mutex + Compare-And-Refresh: loginByToken"]
    RefreshUwc -- "成功" --> Home
    RefreshUwc -- "UIS 失效 (401/403/code!=1)" --> L0Tgc{"Level 0-B: 有健康 CASTGC?"}
    RefreshUwc -- "瞬态网络异常 (IOException/5xx)" --> KeepStateNet["保留现有票据并报错/登录页展示重试"]
    L0Uis -- "否" --> L0Tgc
    L0Tgc -- "是" --> TgcExchange["CasAuthClient.exchangeTicketByTgc() (局部临时 CookieJar)"]
    TgcExchange -- "拿到 ST-ticket" --> AuthChain["AuthRepository.authenticate(ticket) 三步链"]
    AuthChain -- "成功" --> Home
    AuthChain -- "网络异常" --> KeepHealthyNet["保持 CASTGC 健康 -> LoginRoute(networkRetryBanner=true)"]
    AuthChain -- "业务明确拒票" --> MarkUnhealthy["标记 cas_tgc_unhealthy=true"]
    TgcExchange -- "停留在 /cas/login (TGC 失效)" --> MarkUnhealthy
    TgcExchange -- "瞬态网络错误 / 超时" --> KeepHealthyNet
    MarkUnhealthy --> L1Native["进入 Level 1: 独立原生登录 UI"]
    L0Tgc -- "否" --> L1Native

    L1Native --> Guard{"LoginAttemptGuard 闸门放行?"}
    Guard -- "拦截 (同被拒密码 / 冷却中 / 窗口上限)" --> ShowCooldown["UI 展示实时倒计时与网页登录建议"]
    Guard -- "放行" --> CasPost["CasAuthClient.loginWithPassword()"]
    CasPost -- "302 ?ticket=ST- (立即截断)" --> Harvest1["提取 CASTGC / SESSION / sudy_doubleLogin"]
    Harvest1 --> AuthChain
    CasPost -- "200 需要图形验证码 (刷新 execution)" --> ShowCaptcha["展开内联验证码行 (captcha.jpg)"]
    CasPost -- "200 需要短信二次认证 (置空旧上下文)" --> ShowSms["弹出 SmsVerifyBottomSheet (自动首条发送)"]
    ShowSms -- "提交 6 位短信成功" --> Harvest1
    CasPost -- "200 isCredentialError=true (刷新 execution)" --> RecordReject["记录 HMAC-SHA256 摘要 + 阶梯冷却 + 窗口"]
    CasPost -- "命中 WebVPN / RSA 参数异常" --> L2Web["引导一键进入 Level 2: WebView 兜底"]

    L1Native -. "用户点击「使用校园网页登录」" .-> L2Web
    L2Web -- "清旧 Cookie 后拦截 ?ticket=" --> Harvest2["flush 后由 CasCookieHarvester 回收 3 枚 Cookie"]
    Harvest2 --> AuthChain
```

### 2.2 登录页 UI 状态机

```mermaid
stateDiagram-v2
    [*] --> Idle: "RSA 公钥直读缓存；首次聚焦输入框时懒预热表单"
    Idle --> Authenticating: "点击登录 / 瞬态断网重连校园通行证"
    Authenticating --> NeedCaptcha: "服务端返回 authcode 校验 (已刷新 execution)"
    NeedCaptcha --> Authenticating: "填入图形验证码重新提交"
    Authenticating --> NeedSms: "二次认证页 (自动发首条短信并置空 PreparedCasContext)"
    NeedSms --> Authenticating: "提交 6 位短信 (错码更新 execution, 留 Sheet 清输入保倒计时)"
    Authenticating --> Error: "网络/账密/验证码/触发闸门"
    Error --> Idle: "修改输入清除错误条 (独立保留 captchaRequired)"
    Idle --> WebFallback: "切换「使用校园网页登录」或命中 WebVPN (清旧 CAS/YKT Cookie)"
    WebFallback --> Idle: "返回原生登录"
    WebFallback --> Authenticating: "拦截 ST-ticket + flush 回收 CAS Cookie"
    Authenticating --> Success: "UWC Token + 用户信息 + perCode 入库 -> 消费 pendingDeepLink 或进 Home"
```

---

## 3. 模块一：安全加密持久化与无竞态迁移（`data/local/`）

### 3.1 异常驱动容灾与无环依赖（`SecretCipher` & `KeystoreCrypto`）
- **决策**：**不引入** `androidx.security:security-crypto`，使用原生 `AndroidKeyStore` + `AES/GCM/NoPadding`：
  1. `SecretCipher`（纯 Kotlin 接口，`data/local/security/SecretCipher.kt`）：
     ```kotlin
     class CorruptedKeystoreException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

     interface SecretCipher {
         @Throws(CorruptedKeystoreException::class)
         fun encrypt(plaintext: String): String
         @Throws(CorruptedKeystoreException::class)
         fun decrypt(payload: String): String
         fun isHardwareAvailable(): Boolean
     }
     ```
  2. `KeystoreCrypto`（`@Singleton`，`data/local/security/KeystoreCrypto.kt`，**无状态、不依赖 `SessionManager` 或 `LoginAttemptGuard`**，彻底消除 Hilt 循环依赖与同步/挂起冲突）：
     - Keystore Alias：`watervalve_master_aes_key_v1`（AES-256-GCM，随机 12B IV）。
     - Base64 编码：显式使用 **`java.util.Base64.getEncoder().withoutPadding()` / `getDecoder()`**（不用 `android.util.Base64`），密文格式：`v1:<Base64(iv)>:<Base64(ciphertextWithTag)>`。
     - **解密容灾自愈**：当解密抛出 `AEADBadTagException` / `InvalidKeyException` / `KeyStoreException` 或载荷格式非法时，`KeystoreCrypto` 内部立即删除并重建 Keystore Alias 后**抛出 `CorruptedKeystoreException`**，交由各自调用方就地自愈：
       - `SessionManager` 捕获后清空自身加密凭据键并复位内存缓存；
       - `LoginAttemptGuard` 捕获后仅重置自身的 HMAC 秘钥与风控计数（**绝不反删 Keystore Alias**），彻底避免二者共用密钥损坏时发生循环清库。
     - **硬件不可用纯内存降级**：若极端 ROM 上 Keystore 生成彻底不可用，`isHardwareAvailable()` 返回 `false`，**严禁写入任何明文文件**；由 `SessionManager` 的进程内存旁路 `MutableStateFlow<Map<String, String>>` 承接当次会话令牌（可正常开阀），并**拒绝持久化 `CASTGC` 与敏感令牌到磁盘**；`LoginAttemptGuard` 在该模式下仅生成进程内临时 32B 随机 HMAC 密钥（不落盘）。
- **P1 DI 绑定（`SecurityModule.kt`）**：
  - 新增 `app/src/main/java/com/hgu/watervalve/data/local/security/SecurityModule.kt`（`@Module @InstallIn(SingletonComponent::class)`）：
    - `@Binds @Singleton abstract fun bindSecretCipher(impl: KeystoreCrypto): SecretCipher`
    - `@Binds @Singleton abstract fun bindKeyValueStore(impl: SharedPreferencesKeyValueStore): KeyValueStore`
    - `@Binds @Singleton abstract fun bindAuthSessionStore(impl: SessionManager): AuthSessionStore`

### 3.2 单一数据源边界、纯 JVM 可测性与备份排除
抽取极简会话仓库接口 `AuthSessionStore`（`data/local/datastore/AuthSessionStore.kt`）供 `AuthRepository` 依赖及纯 JVM `AuthRepositoryTgcTest` 直接 Fake 实现；同时 `SessionManager` 提供主构造器供单元测试直接传入内存 `DataStore<Preferences>` + `FakeSecretCipher`：

```kotlin
// 生产 Hilt 构造：@Inject constructor(@ApplicationContext context: Context, secretCipher: SecretCipher) : this(context.sessionDataStore, secretCipher)
// 单测构造：internal constructor(dataStore: DataStore<Preferences>, secretCipher: SecretCipher)
```

| 密钥分类 | DataStore 键名 | 存储形式 | 用途与处置说明 |
| :--- | :--- | :--- | :--- |
| **加密会话凭证** | `uis_token`、`uwc_token`、`session_cookie`、`cas_tgc`、`cas_session`、`cas_double_login` | **`v1:` AES-256-GCM 密文**（硬件不可用时走内存旁路） | `KeystoreCrypto` 透明加解密；退登/清理清空。存量冗余键 `cas_ticket` 在迁移或清理时直接移除 |
| **账号关联非敏感元** | `remembered_student_id`、`cas_tgc_unhealthy` | 明文 | 退登默认保留学号，全清重置时删除；`cas_tgc_unhealthy: Boolean` 记录熔断状态（不存多余 reason 键） |
| **RSA 公钥持久化缓存** | `cas_rsa_exponent`、`cas_rsa_modulus`、`cas_rsa_updated_at` | 明文 | 持久化学校 CAS 公钥（非秘密），冷启动零 RTT 加密 |
| **应用偏好与元数据** | `has_seen_onboarding`、`auto_check_update`、`last_update_check_time`、`pending_update_reminder`、`is_banned`、`fluid_cloud_enabled`、`pending_rename_device_id`、`pending_rename_qr`、`user_*` | 明文 | 与现有键完全兼容；**默认不持久化用户密码** |

- **备份排除规则（`AndroidManifest.xml`）**：
  - 修改 [AndroidManifest.xml](app/src/main/AndroidManifest.xml)，保留 `android:allowBackup="true"` 同时显式配置 `android:fullBackupContent="@xml/backup_rules"` 与 `android:dataExtractionRules="@xml/data_extraction_rules"`；
  - 新增 `app/src/main/res/xml/backup_rules.xml` 与 `app/src/main/res/xml/data_extraction_rules.xml`，同时在 cloud-backup 与 device-transfer 中排除 `datastore/session.preferences_pb` 与 `sharedpref/watervalve_login_guard.xml`。

### 3.3 事务级读取时惰性迁移与 Cookie 复用
1. **单事务原子迁移**：`SessionManager` 内部持有 `migrationMutex = Mutex()`。当任意读取流遇到**非空且不带 `v1:` 前缀的存量明文敏感键**时，立即向上返回该有效明文（确保首次直连与后台 Worker/小组件无感成功），同时异步调度 `ensureLegacyKeysEncrypted()`：在**单个 `dataStore.edit { prefs -> ... }` 事务块内**逐键复核 `!isEncryptedPayload(prefs[key])` 后就地加密覆写，并顺带 `prefs.remove(KEY_CAS_TICKET)`（仅当硬件可用时落盘加密），杜绝迁移期间覆盖新刷新出的密文。
2. **内存旁路合并发射**：所有敏感凭据 `Flow<String?>` 合并 `dataStore.data` 与 `inMemoryFallbackMap: MutableStateFlow<Map<String, String>>`（仅在 `!secretCipher.isHardwareAvailable()` 时写入内存旁路，`CASTGC` 拒入旁路或落盘，保障无硬件 Keystore 的当次开阀不中断）。
3. **非空合并写与 TGC 恢复**：`saveCasCookies(tgc, session, doubleLogin)` 仅当值非 null 非 blank 时覆写；写入非空 `tgc` 时**同步将 `cas_tgc_unhealthy` 复位为 `false`**。
4. **`SessionCookieJar` 兼容（无多余锁）**：沿用 [SessionCookieJar.kt](app/src/main/java/com/hgu/watervalve/data/remote/cookie/SessionCookieJar.kt)（`L46-L77`）既有的 `restoredFromStore` 与 `runBlocking { withTimeoutOrNull(2_000) }` 冷启动兜底机制，仅在 `loadForRequest` 超时兜底执行完毕后补置 `restoredFromStore = true`。

### 3.4 职责分层退登、`AppSessionCleaner` 与 Navigation3 修复
1. **Navigation3 ViewModel 作用域修复**（[AppNavigation.kt](app/src/main/java/com/hgu/watervalve/ui/navigation/AppNavigation.kt)）：
   - 为 `NavDisplay` 传入：
     ```kotlin
     entryDecorators = listOf(
         rememberSaveableStateHolderNavEntryDecorator(),
         rememberViewModelStoreNavEntryDecorator()
     )
     ```
     保证页面出栈即销毁 `ViewModelStore`，彻底清除旧 `LoginUiState.Success` 与旧 `HomeViewModel` 状态。
2. **纯认证层 vs Android 应用清理器分离**：
   - **`AuthRepository.logoutFromAuth(keepStudentId: Boolean)`**（保持纯 Kotlin 认证层，可纯 JVM 单测）：
     1. 获取当前 `casTgc`/`casSession`/`casDoubleLogin`（及可选传入的 WebView Cookie 快照）；
     2. 立即递增 `sessionEpoch.incrementAndGet()` 并在锁内外屏蔽所有飞行中 `refreshUwcToken()` 协程的后续持久化写回；
     3. 在独立作用域（2 秒独立超时、失败静默忽略）异步发 `GET Constants.CAS_LOGOUT_URL`；
     4. 清空 `SessionCookieJar` 内存缓存与 `AuthSessionStore` 全部加密认证键（`keepStudentId == true` 保留 `remembered_student_id` 与 UI 偏好，`false` 则连同 `remembered_student_id` 与用户元数据全清）。
   - **`@Singleton AppSessionCleaner`**（`data/local/AppSessionCleaner.kt`，集中处理 Android SDK/Room/WorkManager 清理，与 `AuthRepository` 解耦）：
     1. 采集 `CookieManager` 中 `cas.hgu.edu.cn` Cookie 快照传给 `authRepository.logoutFromAuth(...)`；
     2. 取消 `TokenRefreshWorker`（`WorkManager.cancelUniqueWork(...)`）；
     3. 清空 Room `DeviceDao` 与 `WaterRecordDao`，并在全清模式下清空 `DataStore` UI 偏好、执行 `appContext.cacheDir.deleteRecursively()`（**刻意保留 `LoginAttemptGuard` 防锁号计数**，防止通过全清绕过防锁号冷却）；
     4. 切回 `Dispatchers.Main`，用 `withTimeoutOrNull(2_000)` + `suspendCancellableCoroutine` 等待 `CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush(); cont.resume(Unit) }` 与 `WebStorage.getInstance().deleteAllData()` 真正落盘。
3. **非可取消原子时序与 `HomeScreen.kt` 接驳**：
   - `HomeViewModel.logout(keepStudentId = true)` 与 `clearAllAppData()` 在 `viewModelScope` 内使用 `withContext(NonCancellable + Dispatchers.IO)` 调用 `appSessionCleaner`，**全部清理落盘完成之后**再发送一次性导航事件触发 `navBackStack.clear(); navBackStack.add(LoginRoute())`（移除 `activity?.finishAffinity()`）。
   - **`HomeScreen.kt` 真实位置接驳**：
     - 标准退出确认弹窗（`HomeScreen.kt:398`）与封禁弹窗 `if (isBanned)`（`HomeScreen.kt:439`）**两处均统一接入** `viewModel.logout(keepStudentId = true)` 流程（退登至 `LoginRoute` 并保留学号）；
     - 在 `HelpSheet`（`HomeScreen.kt:650-925`）底部**新增**带二次风险确认弹窗的「清除本机全部数据」按钮，调用 `viewModel.clearAllAppData()`。

---

## 4. 模块二：零依赖原生 CAS 认证引擎与防锁号闸门（`data/remote/cas/`）

### 4.1 共享池抽取与 `@CasClient` 构建规范
- **依赖声明**：不引入 `jsoup`（零新增生产依赖）；在 [gradle/libs.versions.toml](gradle/libs.versions.toml) 与 [app/build.gradle.kts](app/build.gradle.kts) 新增 `testImplementation(libs.okhttp.mockwebserver)`（`4.12.0`）。
- **限定符与真实连接池共享**：
  - 在 [Qualifiers.kt](app/src/main/java/com/hgu/watervalve/di/Qualifiers.kt) 新增 `@CasClient`；
  - 鉴于 [AppModule.kt](app/src/main/java/com/hgu/watervalve/di/AppModule.kt)（`L30-L150`）目前仅有 3 个带限定符的 `OkHttpClient`（无无限定符基础客户端），在 `AppModule` 显式抽取 `@Provides @Singleton fun provideSharedConnectionPool(): ConnectionPool` 与 `provideSharedDispatcher(): Dispatcher` 供 `@UwcClient`/`@SyncClient`/`@GitHubClient`/`@CasClient` 共同复用；
  - `@CasClient` 使用**全新的 `OkHttpClient.Builder()`** 构建（严禁从 `@UwcClient.newBuilder()` 派生以免继承 `Level.BODY` 与 `SessionCookieJar`）：配置共享池/调度器、`followRedirects(false)`、`followSslRedirects(false)`、10s/15s/10s 超时、不设持久化 jar（由单次请求显式管理 Cookie）；仅 `BuildConfig.DEBUG` 开启 `Level.HEADERS` 并调用 `redactHeader("Cookie")` 与 `redactHeader("Set-Cookie")`（release 强制 `Level.NONE`）。
- **`Constants.kt` 新增常量**：
  - `CAS_HOST = "cas.hgu.edu.cn"`、`YKT_HOST = "ykt.hgu.edu.cn"`、`WEBVPN_HOST = "webvpn.hgu.edu.cn"`
  - `CAS_LOGIN_JS_URL = "https://cas.hgu.edu.cn/cas/themes/sudy_hgu/js/login.js"`
  - `CAS_CAPTCHA_URL = "https://cas.hgu.edu.cn/cas/captcha.jpg"`
  - `CAS_SMS_SEND_URL = "https://cas.hgu.edu.cn/cas/smsLogin/sendSms_double"`
  - `CAS_LOGOUT_URL = "https://cas.hgu.edu.cn/cas/logout?service=https%3A%2F%2Fykt.hgu.edu.cn%2Fuwc_web_app%2F"`
  - `CAS_SMS_SUBMIT_VALUE = "登 录"`（含 1 个半角空格，严格匹配 `sudy_hgu` CAS 二次认证服务端表单默认值）

### 4.2 协议精确实现

#### (1) `CasHtmlParser`（零依赖属性无关正则解析器）
- 先剥离 HTML 注释：`val cleanHtml = html.replace(Regex("<!--[\\s\\S]*?-->"), "")`。
- 属性顺序无关 `<input>` 提取：对每个 `<input\b[^>]*>` 使用键值正则 `(\w+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))` 转属性 Map 并反转义 HTML 实体（`&amp;`、`&quot;`、`&#39;`、`&lt;`、`&gt;`）：
  - `parseLoginForm(cleanHtml): CasLoginForm?`：提取 `execution`（空则返回 `null`）、`lt`、`_eventId`（默认 `"submit"`）、`loginType`（默认 `"1"`）、`submit`（默认 `"登录"`）；并尝试匹配 `<script[^>]+src\s*=\s*["']([^"']*login[^"']*\.js[^"']*)["']` 动态发现 `loginJsUrl`（相对路径自动补全 `https://cas.hgu.edu.cn`，兜底 `Constants.CAS_LOGIN_JS_URL`）。
  - `needsCaptcha(cleanHtml): Boolean`：检测 `<input>` 中是否存在 `name="authcode"`/`id="authcode"`，或 `<img>` 含 `validatecode_image`/`captcha.jpg`。
  - `extractErrorMessage(cleanHtml): String?`：按优先级提取 `id="msg1"`/`msg2`/`msg4`、`name="error_fm1"`/`error_fm2`/`error_fm4`、`class="[^"]*form-error[^"]*"` 文本并剥离内联标签。
  - `parseSecondAuthForm(cleanHtml, fallbackUsername, serviceUrl): SecondAuthInfo?`：检测 `"二次认证"`/`"secentIndentity"`/`"doubleSubmit"`，提取 `execution`、`username`（或 `request_username`）、`phone`、`type`（默认 `"1"`）。

#### (2) `CasRsaCipher`（持久化公钥 + UTF-8 小端 16-bit 分块加密）
- **零 RTT 持久化复用**：加密时直接读取 `SessionManager` 持久化缓存的 `exponentHex`/`modulusHex`；仅当本地缺失、距 `cas_rsa_updated_at` 超过 7 天或加密异常时，才拉取 `loginJsUrl` 并以正则 `RSAUtils\.getKeyPair\(\s*"([0-9a-fA-F]+)"\s*,\s*['"]['"]\s*,\s*"([0-9a-fA-F]+)"`（兜底扫 HTML 内联 `<script>`）更新缓存；仍失败则统一返回 `CasLoginResult.NeedWebFallback(...)`（绝不明文回退或硬编码密钥）。
- **加密算法（精准匹配 `RSAUtils.js`）**：
  - `val bytes = password.toByteArray(Charsets.UTF_8).map { it.toInt() and 0xFF }`；
  - `chunkSize = ((modulus.bitLength() + 15) / 16 - 1) * 2`，`chunkHexLen = ((modulus.bitLength() + 15) / 16) * 4`；
  - 尾部补 `0` 至 `chunkSize` 倍数，每块内按 2 字节小端组合 `(b0 + (b1 shl 8)).shiftLeft(pairIndex * 16)` 求和得 `blockInt`；
  - `blockInt.modPow(exponent, modulus).toString(16).lowercase(Locale.ROOT).padStart(chunkHexLen, '0')`，以单个空格 `" "` 拼接。

#### (3) `CasAuthClient`（完整类型契约、并发 CookieJar 隔离与 ST 立即截断）
- **统一返回密封契约**：
  - `CasLoginResult`：`Success(ticket, casCookies)`、`NeedCaptcha(message, captchaBytes)`、`NeedSmsAuth(secondAuthInfo)`、`NeedWebFallback(reason)`、`Failure(message, isCredentialError, isNetworkError)`
  - `SmsSubmitResult`：`Success(ticket, casCookies)`、`Error(message, updatedInfo: SecondAuthInfo?)`
  - `TgcExchangeResult`：`Success(ticket, refreshedCookies)`、`NeedManualLogin(reason)`、`TgcExpired`、`NetworkError(message)`
- **核心行为约束**：
  1. **前后台 Cookie 容器严格隔离**：前台登录态持有单实例内存 `foregroundCookieJar` 与 `PreparedCasContext`（TTL 180s）；`exchangeTicketByTgc(...)`（冷启动/后台自愈）**每次调用在函数内部新建局部一次性 `CasSessionCookieJar`**，绝不触碰前台 Jar 与 `PreparedCasContext`。
  2. **多跳相对重定向解析与 ST 立即截断**：`loginWithPassword`、`submitSmsCode` 与 `exchangeTicketByTgc` 共用安全重定向循环：通过 `response.request.url.resolve(location)` 解析相对 `Location`，校验 `scheme == "https"` 且 Host 属于白名单（`cas.hgu.edu.cn` / `ykt.hgu.edu.cn`，上限 5 跳）；命中 `webvpn.hgu.edu.cn` 立即返回 `NeedWebFallback`/`NeedManualLogin`；**一旦提取到 `Location` 中的 `ticket=ST-` 参数，立即中止重定向跟踪返回该 ticket**，严禁跟随跳转消耗一次性 ST。
  3. **聚焦懒预热与验证码刷新**：`prefetchLoginContext(forceRefresh = false)` 仅在用户首次聚焦账号/密码框或上下文过期时调用；新增 `refreshCaptcha(): ByteArray?`（请求 `${Constants.CAS_CAPTCHA_URL}?tt=${System.currentTimeMillis()}` 复用当前 `foregroundCookieJar`）供图形验证码旁 `[图片]↻` 按钮使用。
  4. **Spring Web Flow `execution` 强制刷新与失效**：
     - 账密或短信提交收到任何 HTTP 200 停留在 `/cas/login` 时，必重新调用 `CasHtmlParser` 提取最新 `execution` 与 `lt` 覆盖更新上下文（`SmsSubmitResult.Error` 携带最新 `updatedInfo`；缺失有效 `execution` 则置空上下文）；
     - **进入 `NeedSmsAuth` 状态或关闭 `SmsVerifyBottomSheet` 时，必须置空 `PreparedCasContext`**，确保返回主登录框后再提交会重拉全新表单流状态。
  5. **WebView 兜底 Cookie 回收（`CasCookieHarvester`）与学号回填**：
     - `CasWebViewFallback` 拦截 `ticket=` 后先 `CookieManager.getInstance().flush()`，再由 `CasCookieHarvester` 从 `cas.hgu.edu.cn` 与 `cas.hgu.edu.cn/cas/` 提取三枚 Cookie；
     - 任何路径通过 `AuthRepository.authenticate(ticket)` 成功后，均将 `userInfo.perCode` 写入 `saveRememberedStudentId(perCode)`。

### 4.3 防锁号闸门（`LoginAttemptGuard`）
1. **接口抽象与无硬件降级**：抽象 `KeyValueStore`（`SharedPreferencesKeyValueStore` 使用 `watervalve_login_guard`；JVM 单测注入 `InMemoryKeyValueStore`）。首次生成 32B 随机密钥经 `KeystoreCrypto` 加密存储（若遇 `CorruptedKeystoreException` 捕获后重置自身 HMAC 密钥与计数字段；若 `!secretCipher.isHardwareAvailable()` 仅生成进程内临时随机密钥不持久化）。
2. **按 `sha256(studentId)` 分桶隔离**：全部风控字段以 `sha256(studentId)` 作存储键前缀，完全隔离不同学号的试错状态。
3. **按服务端响应语义精准计数（消除绕过漏洞与规则重叠）**：
   - 计算 `hmacSha256(secretKey, "${studentId}\u0000${password}")`；若当前密码命中 `lastRejectedHash`（用户未改密码），零网络请求直接拦截；
   - **仅当服务端明确返回 `CasLoginResult.Failure(..., isCredentialError = true)` 时**（无论请求是否附带 `authcode`），才更新 `lastRejectedHash`、递增 `rejectedCount` 触发阶梯冷却（1 次 **8s**、2 次 **60s**、>=3 次 **300s**）并计入 **30 分钟最多 5 次** 滑动窗口；
   - 纯图形验证码错误、短信验证码错误与瞬态网络错误**均不计入窗口、不更新 `lastRejectedHash`、不触发冷却**（同时删去冗余的「60s 同组合防抖」）；
   - 任意途径获取 `ticket` 成功后立即清空当前 `studentId` 全部风控记录。

---

## 5. 模块三：Compare-And-Refresh、`sessionEpoch` 与冷启动恢复

### 5.1 并发单飞、退登隔离与精准失效边界（`AuthRepository`）
在 [AuthRepository.kt](app/src/main/java/com/hgu/watervalve/data/repository/AuthRepository.kt) 引入 `private val refreshMutex = Mutex()` 与 `private val sessionEpoch = AtomicLong(0)`：

1. **签名与代次保护**：`suspend fun refreshUwcToken(staleToken: String? = null, forceTgcFallback: Boolean = true): Result<String>`：
   - 进入函数时记录 `val startEpoch = sessionEpoch.get()`；
   - `refreshMutex.withLock` 内首先校验 `sessionEpoch.get() == startEpoch`，并读取最新 `latestToken`：
     - **Compare-And-Refresh**：仅当 `staleToken != null && !latestToken.isNullOrBlank() && latestToken != staleToken` 时，说明已被其它并发协程换出新票，**直接返回 `Result.success(latestToken)`**；否则发起真实刷新；
     - 若网络往返完成准备写入 `sessionManager` 前检测到 `sessionEpoch.get() != startEpoch`（期间发生过退登），**立即丢弃刷新结果返回取消失败**，彻底防止退登清库后幽灵写回。
2. **Level 0-A 与精准失效边界（含 Gson `Double` 兼容）**：
   - 仅当本地无 `uisJwt`、`loginByToken` HTTP 401/403、或 HTTP 200 解密业务字段 `val ok = (code as? Number)?.toInt() == 1 || code?.toString() == "1"` 不为 `true` 时，才在 `forceTgcFallback == true` 下进入 Level 0-B；
   - `IOException` / 超时 / 5xx 异常直接向上失败返回，**绝不触发 Level 0-B 也绝不判废 `CASTGC`**。
3. **Level 0-B 与最小调用点透传**：
   - 调用 `casAuthClient.exchangeTicketByTgc(...)` → 成功拿 `ticket` 后走既有 `authenticate(ticket)`（**不新增不存在的 `authenticateFromNative`**）并刷新 3 枚 Cookie；遇到 `TgcExpired` 标废 `cas_tgc_unhealthy = true` 并返回 `UisTokenMissingException`。
   - [ValveControlRepository.kt](app/src/main/java/com/hgu/watervalve/data/repository/ValveControlRepository.kt)（`L41, L51`）仅改 1 处传参：`authRepository.refreshUwcToken(staleToken = uwcToken)`；`AuthRepository.kt:260` 原有 4 态 `AuthStage` 枚举（`CAS_LOGIN`、`GET_UIS_TOKEN`、`LOGIN_BY_TOKEN`、`UNKNOWN`）保持完全不变，阶段文案映射留在 `LoginViewModel`。

### 5.2 `StartupViewModel`、双参数 `DeepLinkTarget` 与 `LoginRoute` 契约
- **导航路由与载荷契约**（[AppNavigation.kt](app/src/main/java/com/hgu/watervalve/ui/navigation/AppNavigation.kt)）：
  - `LoginRoute` 升级为 `data class LoginRoute(val networkRetryBanner: Boolean = false)`（保留默认参数兼容既有无参构造点）；
  - 定义 `data class DeepLinkTarget(val deviceId: String?, val qrContent: String)`（对应 `MainActivity.kt:30-31` 与 `ValveWidget`/`ValveDirectClickActivity` 的 `EXTRA_DEVICE_ID` + `EXTRA_QR_CONTENT`）。
- **`StartupViewModel`**（`app/src/main/java/com/hgu/watervalve/ui/StartupViewModel.kt`）：
  - `StartupUiState`：
    - `Loading`：**渲染与「冰川水蓝」一致的纯背景底色（`#F2F7FD` / `#070B12`）+ 居中应用水滴标识**，确保冷启动至多 5 秒自愈期零白屏/黑屏闪烁；
    - `Ready(destination: StartDestination)`（`Home` 或 `Login(networkRetryBanner)`）；
  - 冷启动在 `Dispatchers.IO` 检测：有有效 `uwcToken` → `Home`；有 `uisJwt` 或健康 `CASTGC` → 带 **5 秒总超时** 调用 `refreshUwcToken(staleToken = null, forceTgcFallback = true)`：成功进 `Home`，TGC 失效进 `Login(networkRetryBanner = false)`，瞬态断网/超时**保持 TGC 健康**进 `Login(networkRetryBanner = true)`；
  - `deepLinkChannel = Channel<DeepLinkTarget>(Channel.BUFFERED)` 暴露为 `deepLinkEvents: Flow<DeepLinkTarget>`：无论是冷启动 Intent 还是 `MainActivity.onNewIntent`，均解析 `(deviceId, qrContent)` 推入事件流并由 `AppNavigation` 统一协调——处于 `Loading` 或 `LoginRoute` 时暂存 `pendingDeepLink`，一旦登录成功或已处 `HomeRoute` 立即弹出打开 `ValveRoute(target.deviceId, target.qrContent)`。彻底删除 `MainActivity.kt`（`L34, L66`）的 `runBlocking` 与重复 `setContent`。
- **聚焦触发懒预热**：进入 `LoginScreen` 零网络请求；学号或密码输入框首次获焦时后台静默触发 `prefetchLoginContext()`。

---

## 6. 模块四：独立原生登录 UI 设计（对齐「河滴答·冰川水蓝」）

### 6.1 视觉系统（`ui/theme/Color.kt` 融合）
- **不新建 `LoginThemeTokens.kt`**：在 [Color.kt](app/src/main/java/com/hgu/watervalve/ui/theme/Color.kt) 追加「冰川水蓝」颜色与 3 光晕色点常量（保留主页 `dynamicColor = true` 不变）：
  - **浅色**：底景 `#F2F7FD`，3 点静态光晕 `#D8ECFF`（左上）/ `#E0F7FA`（右下）/ `#EBF3FF`（中左微光），主卡片 `Color.White.copy(alpha = 0.92f)` + `4.dp` 淡冰蓝阴影；
  - **深色**：底景 `#070B12`，3 点静态光晕 `#0D2542`（左上）/ `#0B3040`（右下）/ `#132B4A`（中左微光），主卡片 `Color(0xFF101928).copy(alpha = 0.88f)` + `0.dp` 阴影 + `1.dp` 顶部高亮微透渐变描边；
  - **细节打磨**：主水蓝 `#0A84FF`（Dark `#3898FF`）；输入框聚焦态 `1.5.dp` 主水蓝描边（未聚焦 `1.dp` 半透描边）；白底图形验证码置于 `RoundedCornerShape(12.dp)` 高对比圆角柔边托盘内；无技术角标与多余「记住学号」勾选框。

### 6.2 屏幕组件与交互精修

```
┌─────────────────────────────────────────┐
│          [Edge-to-Edge 冰川 3 光晕]      │  ← statusBarsPadding()
│                                         │
│      (💧)  河滴答 · 校园直连              │  ← 键盘弹出时平滑折叠副标题
│       河北地质大学一卡通一键开阀            │
│                                         │
│  ┌───────────────────────────────────┐  │
│  │  校园统一身份认证                   │  │
│  │  ┌─────────────────────────────┐  │  │
│  │  │ 👤 学号 / 工号            [✕]│  │  │  ← ContentType.Username + 聚焦懒预热
│  │  └─────────────────────────────┘  │  │
│  │  ┌─────────────────────────────┐  │  │
│  │  │ 🔒 统一认证密码          [👁]│  │  │  ← ContentType.Password + Done
│  │  └─────────────────────────────┘  │  │
│  │  ┌───────────────────┐ ┌───────┐  │  │
│  │  │ 🔢 图形验证码      │ │[图片]↻│  │  │  ← captchaRequired 独立保持
│  │  └───────────────────┘ └───────┘  │  │
│  │  ⚠ 错误 / 冷却 / [重连校园通行证]    │  │  ← 仅异常或断网保留态按需展开
│  │                                   │  │
│  │  ┌─────────────────────────────┐  │  │
│  │  │    安全登录 / 正在安全登录…    │  │  │  ← 56.dp 主水蓝胶囊按钮
│  │  └─────────────────────────────┘  │  │
│  └───────────────────────────────────┘  │
│       密码经本机硬件加密 · 不留存明文       │
│            使用校园网页登录 ↗             │  ← 含 navigationBars ∪ ime 安全底距
└─────────────────────────────────────────┘
```

1. **Edge-to-Edge 安全区与依赖实装 API 校验**：
   - `MainActivity.kt:38` 已开启 `enableEdgeToEdge()`，根容器使用 `Modifier.fillMaxSize().statusBarsPadding()` 并配合 `Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))`（避免底部导航手势栏遮挡及键盘与导航栏双倍留白）；
   - 键盘态判定：`val isImeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0`；
   - **自动填充精确 API**：`navigation3-ui:1.0.1` 实际已将 `androidx.compose.ui` 传递升级至 **`1.9.5`**（Material3 为 `1.3.1`），因此直接使用无废弃警告的 `Modifier.semantics { contentType = ContentType.Username }` 与 `ContentType.Password`（不触发 `AutofillNode` `@Deprecated` 警告）。
2. **输入、按钮动效与克制文案**：
   - 输入变动仅清除错误文案与被拒密码拦截提示，**不误重置 `captchaRequired`**（仅在切换学号或登录成功后清除）；
   - 主 CTA 高度 **`56.dp`**、`CircleShape`，`0.97f` 按压缩放 `spring(dampingRatio = 0.60f, stiffness = 400f)`，用 `runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)` 尊重系统「减弱动画」；
   - 认证中文案保持稳重：`正在安全登录…`（超过 3 秒切 `正在同步校园会话…`）。
3. **短信二次认证 `SmsVerifyBottomSheet`**：
   - `ModalBottomSheet(..., contentWindowInsets = { WindowInsets(0) })` 配合内容根 `Modifier.imePadding().navigationBarsPadding()`（消除 Material3 `1.3.1` 默认 insets 叠加导致的双倍底部留白）；
   - **单一不可见 `BasicTextField` + 6 格高亮视觉槽**：保留剪贴板粘贴与系统短信 OTP 填充，显式不绑定 `ContentType.Password` 防止系统弹窗提示保存验证码为密码；
   - **完整状态机**：首次打开自动发首条短信并开启 60s 倒计时（发失败则不启倒计时并留手点重发）；错码留在 Sheet 内展示提示、清空 6 格输入且**不重置** 60s 倒计时，使用 `SmsSubmitResult.Error.updatedInfo` 更新 `execution`；关闭 Sheet 同步重置短信状态为 `Idle` 并置空 `PreparedCasContext`。
4. **网页登录兜底（`CasWebViewFallback`）与 `UwcWebView` 修复**：
   - `CasWebViewFallback` 增加轻量冰川色**紧凑顶栏**（含 `statusBarsPadding()`、「← 返回原生登录」按钮、标题、线性加载进度条），设置 `WebSettings.MIXED_CONTENT_NEVER_ALLOW`；
   - **载入 `CAS_LOGIN_URL` 前**必须先清理 `CookieManager` 内 `cas.hgu.edu.cn` 与 `ykt.hgu.edu.cn` 旧 Cookie 并 `flush()`（防止 TGC 过期/被踢路径切号串用旧票）；拦截 `?ticket=ST-` 后先 `flush()` 再调用 `CasCookieHarvester.harvest()`；
   - `UwcWebView.kt` **仅做定点两行修复**：删除 `L112-L113` 向 `.hgu.edu.cn` 与 `cas.hgu.edu.cn` 写入 YKT `SESSION`，保留 Host-only `Constants.SPA_URL` 注入及原有 SW/JS Mock 逻辑不动。

---

## 7. 精确文件变更清单与分期实施计划

### 7.1 文件变更清单（Write Allowlist，与正文 100% 一一对应）

| Phase | 操作 | 文件路径（相对仓库根） | 职责说明 |
| :---: | :---: | :--- | :--- |
| P1 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/local/security/SecretCipher.kt` | 纯 Kotlin `SecretCipher` 接口与 `CorruptedKeystoreException` |
| P1 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/local/security/KeystoreCrypto.kt` | 无状态 `AndroidKeyStore` AES-256-GCM 加解密（`java.util.Base64`、异常重建 Alias） |
| P1 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/local/security/LoginAttemptGuard.kt` | 基于 `KeyValueStore` 抽象、`sha256(studentId)` 分桶与 `HMAC-SHA256` 的语义计次防锁号闸门 |
| P1 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/local/datastore/AuthSessionStore.kt` | 认证会话读写抽象接口（解耦 Hilt 与 Android `Context`，支撑纯 JVM 单测） |
| P1 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/local/security/SecurityModule.kt` | P1 Hilt `@Module`：绑定 `SecretCipher`、`KeyValueStore` 与 `AuthSessionStore` |
| P1 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/data/local/datastore/SessionManager.kt` | 实现 `AuthSessionStore`，支持单测 `(DataStore, SecretCipher)` 构造、单事务原子惰性迁移、内存降级旁路、非空合并写与 RSA 键 |
| P1 | `[NEW]` | `app/src/main/res/xml/backup_rules.xml` | Android <= 11 备份规则：排除 `session.preferences_pb` 与 `watervalve_login_guard.xml` |
| P1 | `[NEW]` | `app/src/main/res/xml/data_extraction_rules.xml` | Android 12+ 云备份与设备传输排除规则 |
| P1 | `[MODIFY]` | `app/src/main/AndroidManifest.xml` | 关联 `@xml/backup_rules` 与 `@xml/data_extraction_rules` |
| P1 | `[NEW]` | `app/src/test/java/com/hgu/watervalve/data/local/security/SecretCipherAndGuardTest.kt` | 纯 JVM 单测（`FakeSecretCipher` + 内存 `DataStore`/`InMemoryKeyValueStore` 测加密往返、迁移、损坏自愈与按学号隔离风控） |
| P2 | `[MODIFY]` | `gradle/libs.versions.toml` | 仅声明 `okhttp-mockwebserver = "4.12.0"`，零新增生产依赖 |
| P2 | `[MODIFY]` | `app/build.gradle.kts` | 添加 `testImplementation(libs.okhttp.mockwebserver)` |
| P2 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/util/Constants.kt` | 新增 `CAS_HOST` / `YKT_HOST` / `WEBVPN_HOST` / `CAS_LOGIN_JS_URL` / `CAS_CAPTCHA_URL` / `CAS_SMS_SEND_URL` / `CAS_LOGOUT_URL` / `CAS_SMS_SUBMIT_VALUE` |
| P2 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/di/Qualifiers.kt` | 声明 `@CasClient` 限定符 |
| P2 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/di/AppModule.kt` | 抽取共享 `ConnectionPool` 与 `Dispatcher`，新增独立构建的 `@CasClient OkHttpClient` |
| P2 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/remote/cas/CasHtmlParser.kt` | 零依赖注释剥离 + 属性无关 `<input>` 解析 + 动态 `login*.js` 提取 |
| P2 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/remote/cas/CasRsaCipher.kt` | 持久化 RSA 公钥复用 + UTF-8 小端 16-bit 分块固定 hex 加密 |
| P2 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/remote/cas/CasAuthClient.kt` | 前后台 CookieJar 隔离、多跳相对重定向+ST 即刻截断、`refreshCaptcha()`、`SmsSubmitResult`、200 更新 `execution` |
| P2 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/remote/cas/CasCookieHarvester.kt` | 从 WebView `CookieManager` 回收 `CASTGC` / `SESSION` / `sudy_doubleLogin` |
| P2 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/data/remote/cookie/SessionCookieJar.kt` | 超时兜底后补置 `restoredFromStore = true` |
| P2 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/data/repository/AuthRepository.kt` | 依赖 `AuthSessionStore`，实现 Compare-And-Refresh、`sessionEpoch` 防幽灵写回、TGC 两级自愈、`logoutFromAuth`（不改 `AuthStage`） |
| P2 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/data/repository/ValveControlRepository.kt` | 仅在 `L41/L51` 向 `refreshUwcToken` 透传 `staleToken = uwcToken` |
| P2 | `[NEW]` | `app/src/test/java/com/hgu/watervalve/data/remote/cas/CasProtocolTest.kt` | `CasHtmlParser`、`CasRsaCipher` 与 `CasAuthClient`（`MockWebServer` 相对跳转/ST 截断/200 重试 `execution`）纯 JVM 单测 |
| P2 | `[NEW]` | `app/src/test/java/com/hgu/watervalve/data/repository/AuthRepositoryTgcTest.kt` | Compare-And-Refresh 单飞/顶号穿透、`sessionEpoch` 屏蔽退登后写回、Gson `Double(1.0)`、网络异常不判废 TGC 纯 JVM 单测 |
| P3 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/data/local/AppSessionCleaner.kt` | Android 应用级原子清理器（WorkManager / Room / `cacheDir` / `CookieManager` 超时等待+flush / `WebStorage`） |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/ui/theme/Color.kt` | 追加「冰川水蓝」登录色板与 3 光晕色点定义 |
| P3 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/ui/StartupViewModel.kt` | 冷启动 `Loading` 冰川占位与 Level 0-B（5s 超时）恢复 + `Channel<DeepLinkTarget>` |
| P3 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/ui/login/SmsVerifyBottomSheet.kt` | 单 `BasicTextField` + 6 视觉槽（防密码弹窗）、自动首条、错码保倒计时、`contentWindowInsets = WindowInsets(0)` |
| P3 | `[NEW]` | `app/src/main/java/com/hgu/watervalve/ui/login/CasWebViewFallback.kt` | 冰川顶栏 + `MIXED_CONTENT_NEVER_ALLOW` + 启动前清 CAS/YKT Cookie + `flush()` 回收 |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/ui/login/LoginViewModel.kt` | 聚焦懒预热、断网重试横幅、语义防锁号、独立 `captchaRequired`、短信状态机、阶段文本映射 |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/ui/login/LoginScreen.kt` | 纯 Compose 独立登录 UI（Edge-to-Edge 安全区、`Compose 1.9.5 ContentType`、`56.dp` 按钮、`reduceMotion`） |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/MainActivity.kt` | 移除 `runBlocking`，使用 `StartupViewModel` 驱动首屏与 `onNewIntent(DeepLinkTarget)` |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/ui/navigation/AppNavigation.kt` | `LoginRoute(networkRetryBanner)`、`NavDisplay` 配置 `entryDecorators`、`DeepLinkTarget` 挂起消费、退登回登录页 |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/ui/home/HomeViewModel.kt` | `NonCancellable` 调用 `AppSessionCleaner` 完成后发射导航事件 |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/ui/home/HomeScreen.kt` | 接驳标准退出（`L398`）与 `isBanned` 弹窗（`L439`）调 `logout(true)`；在 `HelpSheet` 底部新增二次确认「清除本机全部数据」 |
| P3 | `[MODIFY]` | `app/src/main/java/com/hgu/watervalve/ui/webview/UwcWebView.kt` | 定点删除 `L112-L113` 跨站 `.hgu.edu.cn` 与 `cas.hgu.edu.cn` Cookie 写入 |

---

## 8. 验证与测试计划

### 8.1 自动化测试与纯 JVM 单测矩阵
所有新增单测均 **100% 纯 JVM（零 Robolectric / 零 Mockito）**，每期完成后运行 `run_tests_phase2.bat` 与 `build_phase1.bat`：
1. **`SecretCipherAndGuardTest`**（P1）：验证 `v1:` 密文格式、`CorruptedKeystoreException` 调用方解耦自愈、单事务惰性迁移与删 `cas_ticket`、按 `sha256(studentId)` 隔离防锁号及语义计数（纯验证码/网络错误不计入）。
2. **`CasProtocolTest`**（P2）：验证 `CasRsaCipher` UTF-8 小端分块/固定 hex 补零/缺失公钥返回 `NeedWebFallback`；`CasHtmlParser` 乱序属性/注释免疫/动态 JS 提取；`CasAuthClient`（`MockWebServer`）相对重定向解析+ST 立即截断、200 刷新 `execution`、`refreshCaptcha()` 及 `SmsSubmitResult.Error`。
3. **`AuthRepositoryTgcTest`**（P2）：验证同 `staleToken` 5 协程并发只发 1 次刷新、新 `staleToken` 穿透刷新、`sessionEpoch` 阻止退登后飞行响应写回、Gson `Double(1.0)` 业务码兼容、网络异常不判废 `CASTGC` 与 `TgcExpired` 标废标记。

### 8.2 真机手动验收清单（Phase 3 完毕后执行）
1. **全新安装 & 聚焦懒预热**：聚焦输入框懒预热 + 本地缓存公钥，1–2 秒内完成登录进主页，Edge-to-Edge 状态栏与底栏无遮挡。
2. **图形与短信验证**：错输密码后带 `authcode` 继续错输仍准确触发防锁号；`refreshCaptcha` `[图片]↻` 刷新正常；`SmsVerifyBottomSheet` 自动首条、错码清输入保倒计时、关闭再点主登录正常重拉 `execution`。
3. **TGC 无感续签 & 瞬态断网保留**：断网启动先展示纯冰川底色后进入带「重连校园通行证」提示的登录页（不判废 TGC），联网一击恢复主页；小组件并发开阀与后台 `TokenRefreshWorker` 不互顶。
4. **老版本升级无感迁移**：从 `v1.1.16-beta` 覆盖升级后不进主页直接触发后台 Worker 或直开小组件，首读直接可用并完成原子加密迁移（`cas_ticket` 被删）。
5. **退登、封禁弹窗与切号无串号**：`HomeScreen` 标准退出与 `isBanned` 弹窗均回到预填学号的登录页（不杀进程、不死循环）；切号通过 `CasWebViewFallback` 登录不串旧 Cookie，登录后正常拉取新账号设备并消费待跳转 Deep-Link。

---

## 9. 备选方案评估与风险限制矩阵

### 9.1 备选方案评估（Alternatives Considered）

| 决策维度 | 本方案选定方案 | 备选方案 | 放弃备选的理由 |
| :--- | :--- | :--- | :--- |
| **加密存储载体** | 单一 `SessionManager` (DataStore) + 无状态 `KeystoreCrypto` + 单事务惰性迁移 | `androidx.security:security-crypto`（已废弃）或双存储迁移 | 避免引入废弃库及后台 Worker/小组件先于 Activity 读取导致跨库竞态丢票 |
| **退登清理归属** | 纯 Kotlin `AuthRepository` + 独立 `@Singleton AppSessionCleaner` | 全数塞入 `AuthRepository` | 避免 Room/WorkManager/WebView 污染认证层，保持纯 JVM 单测零成本 |
| **并发去重策略** | `Mutex` + `staleToken` Compare-And-Refresh + `sessionEpoch` | 固定 10s 时间窗口跳过 | 学校单会话被异地顶号时，时间窗口会误返失效旧票导致开阀重试必败；`sessionEpoch` 额外防退登幽灵写回 |
| **CAS HTML 解析与 UI** | 零依赖正则表达式 + 纯 Compose 原生 UI + 清 Cookie 后 `CasWebViewFallback` | 引入 `jsoup` (~450 KB) 或仅美化网页外壳 | 单页表单结构固定无需背负 ~450 KB 解析库；纯原生支持聚焦预热、防锁号与丝滑键盘适配 |

### 9.2 风险、限制与维护应急方案

| 风险项 | 影响面 | 缓解与应急兜底手段 |
| :--- | :--- | :--- |
| **学校 CAS 前端改版**（表单字段、RSA `getKeyPair` 结构或短信接口变更） | 原生 `CasAuthClient` 或 RSA 提取失败 | 缺失表单/公钥自动引导 `NeedWebFallback`；用户点击「使用校园网页登录」切至预清 Cookie 的 `CasWebViewFallback` 照常完成认证并回收 `CASTGC` |
| **校外 WebVPN 网关验证**（`webvpn.hgu.edu.cn` 重定向） | 原生直连无法跳过校外 VPN 验证页 | 手动跟踪 302 白名单识别 `webvpn.hgu.edu.cn` 后即时跳转 `CasWebViewFallback` |
| **极端 ROM Keystore 硬件异常 / 跨机还原失败** | 密文无法解密或硬件密钥失效 | 解密异常触发 `CorruptedKeystoreException` 各自清理重建（仅重登 1 次，无崩溃/无循环清库）；硬件彻底不可用时切入进程内存旁路维持当次开阀，绝不明文落盘 |
| **学校单会话顶号或 `sudy_doubleLogin` 过期** | 本地 Token 突然失效 | Compare-And-Refresh 穿透重刷；`TgcExpired` 熔断后原生/短信二次认证顺滑重新签发 |
