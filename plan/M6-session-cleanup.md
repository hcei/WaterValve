# M6 · 会话层清理（CookieJar 竞态 / clearCookie 语义 / 无效等待）

> 状态：- [x] 已完成（2026-08-29，主 Agent 验证通过）
> 提交类型：`fix(M6): ...`

## 目标

1. App 冷启动初期需要 Cookie 的请求不再可能拿不到 SESSION。
2. `clearCookie()` 语义明确化（避免未来误用）。
3. 删除认证链中无效的 `delay(100)`。

## 背景（问题与证据）

1. `data/remote/cookie/SessionCookieJar.kt:43-48`：`init` 用协程异步从 DataStore 恢复 `cachedCookieValue`，进程刚启动的请求可能在恢复完成前进入 `loadForRequest()` 拿到空列表。
2. `SessionCookieJar.kt:85-87`：`clearCookie()` 只清内存不清 DataStore。当前唯一调用方 `HomeViewModel.clearAllAppData()` 恰好先调了 `sessionManager.clearAll()` 才没出事——语义陷阱，加注释固化约定。
3. `data/repository/AuthRepository.kt:74-76`：`kotlinx.coroutines.delay(100)` 注释称"等 Cookie 写入内存缓存"，实际 OkHttp 的 BridgeInterceptor 在响应返回前就同步调用了 `saveFromResponse`，该等待纯属无效（已核实 OkHttp 行为）。

## 前置条件

M0 完成。

## 任务清单

- [ ] 1. `SessionCookieJar`：加 `@Volatile private var restoredFromStore = false`；`init` 协程恢复完成后置 true；`loadForRequest()` 中若 `cachedCookieValue == null && !restoredFromStore`，用 `runBlocking { withTimeoutOrNull(2_000) { sessionManager.sessionCookie.first() } }` 同步兜底读一次并写入缓存（loadForRequest 运行在 OkHttp IO 线程，非主线程，阻塞安全）。注释说明防冷启动竞态。
- [ ] 2. `clearCookie()` 加 KDoc："仅清内存缓存；DataStore 的持久化清理由调用方负责（见 HomeViewModel.clearAllAppData）"。行为不改。
- [ ] 3. `AuthRepository.kt` 删除 `kotlinx.coroutines.delay(100)` 及其两行注释（M2 已在该文件加过 CancellationException 透传，注意不要覆盖 M2 的成果——本模块只删这 3 行）。

## 验证方式

- 编译 + 全部单测通过。
- 代码检查：AuthRepository 中不再有 `delay(`；SessionCookieJar 存在 `restoredFromStore` 与 `withTimeoutOrNull`。

## 完成定义（DoD）

- [ ] 三项完成，涉及文件仅：SessionCookieJar.kt、AuthRepository.kt
- [ ] 编译 + 单测通过
- [ ] 已 commit：`fix(M6): CookieJar 冷启动竞态兜底、clearCookie 语义注释、移除无效 delay`
- [ ] progress.md 中 M6 已勾选

## 禁止事项

- 禁止改 Cookie 的域名/path 规则、`setCookie()` 逻辑。
- 禁止改 DataStore 的 key 或 SessionManager。
- 本模块不碰 WebView 的 CookieManager 注入（那是 M3 的文件，且本模块不改它）。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：会话层三处小修。只允许改：
app/src/main/java/com/hgu/watervalve/data/remote/cookie/SessionCookieJar.kt
app/src/main/java/com/hgu/watervalve/data/repository/AuthRepository.kt（且只允许删 delay 那一段）

改动 1：SessionCookieJar 加 @Volatile private var restoredFromStore = false；init 协程中恢复完成后置 true；loadForRequest() 开头处：若 cachedCookieValue == null 且 !restoredFromStore，则 runBlocking { withTimeoutOrNull(2_000) { sessionManager.sessionCookie.first() } }?.let { cachedCookieValue = it }，并注释"防冷启动竞态：异步恢复未完成时同步兜底一次（loadForRequest 在 OkHttp IO 线程，可阻塞）"。
改动 2：clearCookie() 加 KDoc："仅清内存缓存；DataStore 持久化清理由调用方负责（见 HomeViewModel.clearAllAppData）"。逻辑不变。
改动 3：AuthRepository.kt 删除 kotlinx.coroutines.delay(100) 及其上方两行注释（"等待一小段时间确保 Cookie 已写入内存缓存"），无其他改动。

验证（两者都必须通过）：
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain

报告：改动摘要 + 编译测试结论。不要 git commit。禁止改 setCookie/loadForRequest 的域名判断与 Cookie 构造规则。
```

## 回滚

`git revert <本模块commit>`。
