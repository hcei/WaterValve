# M7 · 测试基线（防回归 + 补关键路径单测）

> 状态：- [x] 已完成（2026-08-29，主 Agent 验证通过，全量 53 用例全绿）
> 提交类型：`chore(M7): ...`

## 目标

把"每次改动后跑单测全绿"变成可信门槛：补齐关键纯逻辑的单测，并确认整个测试套件（含 M3/M4 新增的测试）稳定通过。

## 背景

- 现有测试只有 `app/src/test/java/com/hgu/watervalve/data/remote/crypto/UwcCryptoTest.kt`（buildParamStr/加解密 round-trip）。
- AuthRepository 认证链无测试（3 跳内无覆盖，审查时已确认）。网络层代码不适合在本模块强测（需要 mock 框架，违反"不引入新库"）；本模块只补**纯函数/纯逻辑**的测试，网络链路靠 M9 真机冒烟兜底。

## 前置条件

M0、M3、M4 完成（它们的测试文件已在）。

## 任务清单

- [ ] 1. 新增 `app/src/test/java/com/hgu/watervalve/util/ConstantsTest.kt`：守护历史事故点——
  - `SPA_URL`/`H5_*` 含 `uwc_webapp`（无下划线）；`CAS_SERVICE_URL`/`CAS_LOGIN_URL` 含 `uwc_web_app`（有下划线）；
  - `UwcApiService` 各接口路径断言（`@GET/@POST` 值不可反射直接取——改为断言 Constants 中相关常量与文档一致即可，避免过度工程；若实现困难允许只测 Constants）；
  - `BASE_URL` 为 https。
- [ ] 2. 新增 `app/src/test/java/com/hgu/watervalve/data/remote/crypto/UwcCryptoSignTest.kt`（或并入现有 UwcCryptoTest）：`signUis` 输出为 128 位小写 hex（HMAC-SHA512 特征）；`decryptResponse` 对非法 Base64 抛异常（验证 fail-fast 而非返回垃圾）。
- [ ] 3. 跑全量 `:app:testDebugUnitTest`，确认 M3/M4/M7 全部测试绿；若有因环境（如 Android SDK 未就绪）导致的既有失败，逐条记录到 bugs.md 并在报告里注明"既有失败，非本计划引入"，不算本模块失败。

## 验证方式

- `:app:testDebugUnitTest` 全绿（或仅存在已记录的既有失败）。
- `gradlew :app:testDebugUnitTest` 输出中测试数量 ≥ 15（UwcCryptoTest 现有 + M3 ≥3 + M4 ≥6 + M7 新增 ≥3）。

## 完成定义（DoD）

- [ ] 两个新测试文件完成并通过
- [ ] 全量单测绿（或既有失败已记录）
- [ ] 已 commit：`chore(M7): 补 Constants 路径守护与 signUis 单测，形成测试基线`
- [ ] progress.md 中 M7 已勾选

## 禁止事项

- 禁止为通过测试而改任何业务代码（发现业务 bug → 记 bugs.md，停下报告主 Agent）。
- 禁止引入 Robolectric/Mockito/MockK 等新依赖。
- 禁止改现有 UwcCryptoTest 的既有用例。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：补测试基线。只允许新建两个测试文件，禁止改任何业务代码与既有测试：
新建 app/src/test/java/com/hgu/watervalve/util/ConstantsTest.kt
新建 app/src/test/java/com/hgu/watervalve/data/remote/crypto/UwcCryptoSignTest.kt

ConstantsTest（junit4）：
- 断言 Constants.SPA_URL、Constants.H5_OPEN_VALVE、Constants.H5_DEVICE_LIST 包含 "uwc_webapp"（无下划线）。
- 断言 Constants.CAS_SERVICE_URL、Constants.CAS_LOGIN_URL 包含 "uwc_web_app"（有下划线）。
- 断言 Constants.BASE_URL 以 "https://" 开头；SYNC_SERVER_URL 以 "https://" 开头。
UwcCryptoSignTest（junit4）：
- UwcCrypto.signUis("test") 返回长度 128 且全部为 [0-9a-f]。
- UwcCrypto.decryptResponse("not-base64!!") 应抛异常（assertFailsWith 或 try/catch 断言，junit 风格用 expected）。

验证：
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
必须全绿。若出现与本次新增无关的既有失败，原样记录（测试名+报错摘要）并在报告中注明"既有失败"，不许改业务代码去"修"它。

报告：新增用例数、全量测试统计、有无既有失败。不要 git commit。
```

## 回滚

`git revert <本模块commit>`（纯新增文件，无风险）。
