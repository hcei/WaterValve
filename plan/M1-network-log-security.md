# M1 · 网络日志安全（Token 泄露修复）

> 状态：- [x] 已完成（2026-08-29，commit 3c544cc，主 Agent 验证通过）
> 提交类型：`fix(M1): ...`

## 目标

Release 安装包不再把 SESSION Cookie、UIS JWT、UWC Token 等凭据写进 logcat。

## 背景（问题与证据）

`di/AppModule.kt` 给三个 OkHttp 客户端都无条件挂了 `HttpLoggingInterceptor`：
- `@UwcClient`（约 38-40 行）：`Level.BODY` —— 最严重，会打印完整请求/响应头和 body，包含 `token`、`Sign`、`Cookie: SESSION=...` 等全部凭据，以及 CAS 回调 URL 里的 ticket。
- `@SyncClient`（约 91-93 行）与 `@GitHubClient`（约 124-126 行）：`Level.BASIC`（打印 URL，敏感度较低但同样不该在 release 出现）。

## 前置条件

M0 完成（编译可用）。

## 任务清单

- [ ] 1. 确认 `BuildConfig` 可用：在 `app/src/main/java` 下 grep 是否已有 `BuildConfig` 用法；若编译报 `BuildConfig` 不存在，则在 `app/build.gradle.kts` 的 `android {}` 块内加 `buildFeatures { buildConfig = true }`（这是允许的例外改动，其余 build.gradle 内容不许动）。
- [ ] 2. 修改 `AppModule.kt` 三个客户端的日志级别：
  - `@UwcClient`：`level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BODY else HttpLoggingInterceptor.Level.NONE`
  - `@SyncClient`、`@GitHubClient`：`level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE`
- [ ] 3. 添加需要的 import（`com.hgu.watervalve.BuildConfig`）。

## 验证方式

- `:app:compileDebugKotlin` 通过。
- 代码检查：`grep -n "Level.NONE" app/src/main/java/com/hgu/watervalve/di/AppModule.kt` 有 3 处；`grep -n "Level.BODY" ...` 仅剩 DEBUG 分支 1 处。
- 单测全绿（确认无回归）。

## 完成定义（DoD）

- [ ] AppModule.kt 三处日志级别按 DEBUG/RELEASE 分流，release 为 NONE
- [ ] 编译 + 单测通过
- [ ] 已 commit：`fix(M1): 网络日志按构建类型分流，release 不再输出凭据`
- [ ] progress.md 中 M1 已勾选

## 禁止事项

- 禁止改 OkHttp 超时、CookieJar、Retrofit baseUrl 等其他网络配置。
- 禁止删除 HttpLoggingInterceptor 本身（debug 构建排障还要用）。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：修复 release 包网络日志泄露凭据。只改 di/AppModule.kt（以及必要时的 app/build.gradle.kts 一处），禁止其他改动。

问题：app/src/main/java/com/hgu/watervalve/di/AppModule.kt 中三个 OkHttpClient（@UwcClient / @SyncClient / @GitHubClient）无条件挂了 HttpLoggingInterceptor，@UwcClient 是 Level.BODY，会把 token、SESSION cookie 等打进 release 包的 logcat。

要求：
1. 三个客户端的日志级别改为按 BuildConfig.DEBUG 分流：
   - UwcClient：DEBUG=BODY，RELEASE=NONE
   - SyncClient、GitHubClient：DEBUG=BASIC，RELEASE=NONE
2. 若编译时提示 BuildConfig 不存在，在 app/build.gradle.kts 的 android {} 内加 buildFeatures { buildConfig = true }，除此之外 build.gradle.kts 不许动。
3. 验证（两者都必须通过）：
   cd /d/Reasonix/Reasonix_project/WaterValve
   JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
   JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
4. 报告：改动 diff 摘要、编译与测试结论。不要执行 git commit。
```

## 回滚

`git revert <本模块commit>`。
