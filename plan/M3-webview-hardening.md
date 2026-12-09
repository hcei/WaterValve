# M3 · WebView 加固（混合内容 / 注入转义 / 拦截超时）

> 状态：- [x] 已完成（2026-08-29，主 Agent 验证通过；页面实际加载效果在 M9 真机冒烟复核）
> 提交类型：`fix(M3): ...`

## 目标

1. 禁止 HTTPS 页面加载 HTTP 脚本（防中间人在已注入 Token 的页面执行 JS）。
2. Token/用户信息注入脚本的值做 JSON 转义（防值内特殊字符破坏脚本）。
3. 主文档拦截请求加超时（防弱网下 WebView 永久卡死）。

## 背景（问题与证据）

1. `ui/webview/UwcWebView.kt:57`：`mixedContentMode = MIXED_CONTENT_ALWAYS_ALLOW` —— 允许 HTTP 子资源，而本 App 恰恰把 Token 注入该页面 localStorage。
2. `ui/webview/UwcJsBridge.kt:115-147`：`buildTokenInjectionJs()` 用字符串拼接把 uwcToken/uisToken/userInfo 塞进 JS 单引号字面量，值含 `'`、`\`、换行即破坏脚本。
3. `UwcWebView.kt shouldInterceptRequest()`（约 147 行）：`URL(reqUrl).openConnection()` 未设超时，HttpURLConnection 默认无限等待。

## 前置条件

M0 完成。

## 任务清单

- [ ] 1. `UwcWebView.kt:57`：`MIXED_CONTENT_ALWAYS_ALLOW` 改为 `MIXED_CONTENT_NEVER_ALLOW`，行尾注释说明"学校 SPA 全 HTTPS，禁止混合内容防 MITM"。**降级预案**：若 M9 真机冒烟发现开阀页资源加载异常（白屏/图片裂开），改回 `MIXED_CONTENT_COMPATIBILITY_MODE` 并在 bugs.md 记录，此为唯一允许的回退。
- [ ] 2. `UwcJsBridge.kt`：`buildTokenInjectionJs()` 中所有 `localStorage.setItem(...)` 的 key 与 value 一律改用 `gson.toJson(String)` 生成的 JSON 字符串字面量（gson 已有实例；它会把 `"`、`\`、换行等转义，且外层是双引号，单引号不再构成破坏面）。wx mock 部分不变。
- [ ] 3. `UwcWebView.kt` `shouldInterceptRequest()`：`conn` 上加 `conn.connectTimeout = 10_000` 与 `conn.readTimeout = 10_000`。
- [ ] 4. 新增单元测试 `app/src/test/java/com/hgu/watervalve/ui/webview/UwcJsBridgeTest.kt`（参照现有 `UwcCryptoTest` 风格）：至少 3 个用例——(a) 值含 `'` `"` `\` 与换行时，输出脚本中该值必须是合法 JSON 字面量且不再出现裸的值原文拼接；(b) `parseUrl()` 对畸形输入返回 null 不抛异常；(c) `parseUrl()` 正常 URL 解析出 action/callback。

## 验证方式

- 编译 + 全部单测通过（含新增的 UwcJsBridgeTest）。
- 代码检查：`grep -n "MIXED_CONTENT" app/src/main/java/com/hgu/watervalve/ui/webview/UwcWebView.kt` 只有 NEVER_ALLOW；`grep -n "connectTimeout" ...UwcWebView.kt` 存在。

## 完成定义（DoD）

- [ ] 三处修复 + 1 个新测试文件完成，涉及文件仅：UwcWebView.kt、UwcJsBridge.kt、UwcJsBridgeTest.kt
- [ ] 编译 + 单测通过
- [ ] 已 commit：`fix(M3): WebView 禁混合内容、注入脚本 JSON 转义、拦截请求超时`
- [ ] progress.md 中 M3 已勾选
- [ ] （真机页面行为验证在 M9 统一做，此处不做）

## 禁止事项

- 禁止动 `injectCookie()`、`shouldOverrideUrlLoading()`、h5call 解析逻辑。
- 禁止改 wx mock 的行为。
- 禁止把 CookieManager/ServiceWorker 清理逻辑改掉。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：WebView 安全加固。只允许改：
app/src/main/java/com/hgu/watervalve/ui/webview/UwcWebView.kt
app/src/main/java/com/hgu/watervalve/ui/webview/UwcJsBridge.kt
新建 app/src/test/java/com/hgu/watervalve/ui/webview/UwcJsBridgeTest.kt

改动 1：UwcWebView.kt 中 mixedContentMode = MIXED_CONTENT_ALWAYS_ALLOW 改为 MIXED_CONTENT_NEVER_ALLOW，加注释"学校 SPA 全 HTTPS，禁止混合内容防 MITM"。
改动 2：UwcJsBridge.kt 的 buildTokenInjectionJs() 中所有 localStorage.setItem 的 key 和 value 改用 gson.toJson(字符串) 生成 JSON 字面量（对象里已有 gson 实例），保证值含单引号/双引号/反斜杠/换行时不破坏脚本。wx mock 逻辑与其他函数一律不动。
改动 3：UwcWebView.kt shouldInterceptRequest() 里 HttpURLConnection 加 conn.connectTimeout = 10_000 和 conn.readTimeout = 10_000。
改动 4：新增 UwcJsBridgeTest.kt（junit4，风格参照 app/src/test/java/com/hgu/watervalve/data/remote/crypto/UwcCryptoTest.kt）：
  - buildTokenInjectionJs 的 token/userInfo 值含 ' " \ 和换行时，脚本里值必须是合法 JSON 字面量（断言输出包含 gson 转义后的形式、且 setItem 语句结构完整）；
  - parseUrl 对 null 安全（传入不匹配前缀、畸形 JSON 的 URL）返回 null 不抛异常；
  - parseUrl 正常解析 com.hzsun.h5call://?paramjson=... 得到 action/callback。

验证（两者都必须通过）：
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain

报告：改动摘要 + 测试结论。不要 git commit。禁止改 injectCookie、h5call 解析、wx mock。
```

## 回滚

`git revert <本模块commit>`。
