# M2 · 后台任务健壮性（无限重试 / 登出不取消 / 协程取消被吞）

> 状态：- [x] 已完成（2026-08-29，commit 3879bdf，主 Agent 验证通过；另补 Worker 外层 CancellationException 透传）
> 提交类型：`fix(M2): ...`

## 目标

1. Token 刷新 Worker 对"永久性失败"停止重试；登出后后台刷新任务被取消。
2. 协程取消不再被当作业务错误吞掉。
3. 修正接口文档与实现矛盾处（只改注释，不改线上行为）。

## 背景（问题与证据）

1. `worker/TokenRefreshWorker.kt:47-51`：`refreshUwcToken()` 失败一律 `Result.retry()`。"UIS Token 不存在，需要重新登录"（`AuthRepository.kt:185-188`）是永久失败，也会无限退避重试。
2. `ui/home/HomeViewModel.kt` 的 `clearAllAppData()`（约 132-157 行）登出时清数据但**不取消** `WaterValveApplication.kt:39-54` 调度的周期任务 `uwc_token_refresh`，登出后 Worker 空转刷失败。
3. `data/repository/AuthRepository.kt:165-171,229-231` 与 `data/repository/DeviceSyncRepository.kt:80-83,102-105`：`catch (e: Exception)` 会捕获 `CancellationException`，协程取消被当成业务失败。
4. `data/remote/api/UwcApiService.kt:62-63` 注释说"刷新时 token header 传 UWC Token"，但 `AuthRepository.refreshUwcToken()`（约 196-201 行）实际传的是 UIS JWT。线上可用，说明服务端兼容，属于注释错误——**不改行为，只改注释**（真实服务端行为在 M9 冒烟中观察）。

## 前置条件

M0 完成。

## 任务清单

- [ ] 1. `AuthRepository.kt`：定义专用异常 `class UisTokenMissingException(message: String) : IllegalStateException(message)`（放在 AuthRepository.kt 文件内、类外，与 `AuthResult` 同级）；`refreshUwcToken()` 中"UIS Token 不存在"分支改抛/返回该异常。
- [ ] 2. `TokenRefreshWorker.kt`：`onFailure` 中 `if (error is UisTokenMissingException) Result.failure() else Result.retry()`，并更新注释说明分级原因。
- [ ] 3. `HomeViewModel.clearAllAppData()` 末尾追加：`WorkManager.getInstance(appContext).cancelUniqueWork(TokenRefreshWorker.WORK_NAME)`（补 import；下次启动 `Application.onCreate` 会以 KEEP 策略重新入队，行为安全）。加一行注释说明"取消周期刷新，重启后自动恢复"。
- [ ] 4. `AuthRepository.kt` 两个 `catch (e: Exception)` 前各加 `catch (e: CancellationException) { throw e }`；`DeviceSyncRepository.kt` 两处同样处理（补 `kotlinx.coroutines.CancellationException` import）。
- [ ] 5. `UwcApiService.kt:59-66` 注释修正为："token header 固定传 UIS JWT（加密体 uiastoken 同值）；服务端已验证兼容首登与刷新两种场景。" 不改任何函数签名与实现。

## 验证方式

- `:app:compileDebugKotlin` + `:app:testDebugUnitTest` 通过。
- 代码检查：TokenRefreshWorker 存在 `UisTokenMissingException` 分支；HomeViewModel 存在 `cancelUniqueWork`；AuthRepository/DeviceSyncRepository 各有 2 处 `catch (e: CancellationException)`。

## 完成定义（DoD）

- [ ] 上述 5 项全部完成，涉及文件仅：AuthRepository.kt、TokenRefreshWorker.kt、HomeViewModel.kt、DeviceSyncRepository.kt、UwcApiService.kt
- [ ] 编译 + 单测通过
- [ ] 已 commit：`fix(M2): Token 刷新失败分级、登出取消周期任务、协程取消透传`
- [ ] progress.md 中 M2 已勾选

## 禁止事项

- 禁止改 WorkManager 调度周期（12h）、KEEP 策略。
- 禁止改 `refreshUwcToken()` 的请求参数（header 矛盾只改注释）。
- 禁止碰 M6 的范围（SessionCookieJar、`delay(100)`）。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：修复后台 Token 刷新的三个问题。只允许改以下 5 个文件：
worker/TokenRefreshWorker.kt、data/repository/AuthRepository.kt、data/repository/DeviceSyncRepository.kt、ui/home/HomeViewModel.kt、data/remote/api/UwcApiService.kt

改动 1（失败分级）：AuthRepository.kt 里定义 class UisTokenMissingException(message: String) : IllegalStateException(message)（放在 AuthResult 附近的文件级位置）；refreshUwcToken() 中"UIS Token 不存在，需要重新登录"的失败改用该异常；TokenRefreshWorker.kt 的 onFailure 改为：error is UisTokenMissingException 时 Result.failure()，否则 Result.retry()。
改动 2（登出取消任务）：HomeViewModel.clearAllAppData() 末尾加 WorkManager.getInstance(appContext).cancelUniqueWork(TokenRefreshWorker.WORK_NAME)（补 import androidx.work.WorkManager 与 com.hgu.watervalve.worker.TokenRefreshWorker），加注释"取消周期刷新，重启后自动恢复"。
改动 3（协程取消透传）：AuthRepository.kt 的 authenticate() 与 refreshUwcToken() 两个 catch(e: Exception) 前面各加 catch (e: CancellationException) { throw e }；DeviceSyncRepository.kt 的 pullFromCloud/pushToCloud 两处同样处理（import kotlinx.coroutines.CancellationException）。
改动 4（仅注释）：UwcApiService.kt loginByToken 的 KDoc 中"后续刷新：token header = UWC Token（已有的）"改为"token header 固定传 UIS JWT；服务端已验证兼容首登与刷新"。禁止改任何代码逻辑。

验证（两者都必须通过）：
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain

报告：逐项改动说明 + 编译/测试结论。不要 git commit。禁止改 Worker 调度周期、禁止改 refreshUwcToken 的请求参数。
```

## 回滚

`git revert <本模块commit>`。
