# M4 · 更新源修复（客户端 Gitee/代理 APK 命名）

> 状态：- [x] 已完成（2026-08-29，commit b7769e3，主 Agent 验证通过）
> 提交类型：`fix(M4): ...`

## 目标

让"GitHub 主源失败 → Gitee/PythonAnywhere 代理兜底"真正可用：兜底 URL 不再硬编码 `app-debug.apk`，改用规范命名 `xiaohedida_v[版本].apk`。

## 背景（问题与证据）

- `data/repository/UpdateRepository.kt:205-211` 的 `buildDownloadUrls()`：Gitee 源硬编码 `"${Constants.GITEE_RELEASE_BASE}/$tag/app-debug.apk"`。
- `sync_server/main.py:159-162` 的 `/api/release/apk` 同样硬编码 `app-debug.apk`（服务器侧修复在 **M5**，本模块只做客户端）。
- 项目规范：Release 资产必须命名 `xiaohedida_v[版本号].apk`。tag 形如 `v1.2.0`，去掉 `v` 前缀即可拼出文件名。

## 前置条件

M0 完成。

## 任务清单

- [ ] 1. `UpdateRepository.kt` 的 `buildDownloadUrls()`：Gitee URL 改为 `"${Constants.GITEE_RELEASE_BASE}/$tag/xiaohedida_v${tag.trimStart('v', 'V')}.apk"`；注释说明与 Release 资产命名规范对应。
- [ ] 2. 把 `buildDownloadUrls` 从 `private` 改为 `internal`（便于单测，App 内无影响）。
- [ ] 3. 新增测试 `app/src/test/java/com/hgu/watervalve/data/repository/UpdateRepositoryTest.kt`（junit4）：
  - `isNewerVersion` 边界：1.0.0 vs 1.0.1 = true；1.0.1 vs 1.0.0 = false；相等 = false；"v1.0.1" 带前缀可用；"abc" 非法 = false。
  - `buildDownloadUrls("v1.2.0", any)`：Gitee URL 以 `/xiaohedida_v1.2.0.apk` 结尾；三个源顺序 GitHub→Gitee→代理。注意 `UpdateRepository` 构造函数需要 `UpdateApiService` 与 `Context`——测试里可用 `Mockito`/手写假实现，**若项目无 mock 依赖**，允许把这两个纯函数抽到文件级的 `object UpdateUrlHelper`（或顶层函数）中测试，`UpdateRepository` 委托调用；抽函数属于本模块允许的最小重构。
- [ ] 4. 确认代理 URL `"${Constants.PROXY_APK_DOWNLOAD}?tag=$tag"` 不变（服务器按 tag 拼新文件名）。

## 验证方式

- 编译 + 全部单测通过。
- 代码检查：`grep -n "app-debug.apk" app/src/main/java` 结果为空。

## 完成定义（DoD）

- [ ] Gitee 源使用 xiaohedida 命名，客户端代码中不再出现 app-debug.apk
- [ ] 新测试通过
- [ ] 已 commit：`fix(M4): Gitee 兜底源改用 xiaohedida_v 命名并补单测`
- [ ] progress.md 中 M4 已勾选

## 禁止事项

- 禁止改 `sync_server/main.py`（M5 的范围，避免两个模块改同一文件）。
- 禁止改 GitHub 主源逻辑、版本比较逻辑（只允许为测试做 internal 化/抽函数）。
- 禁止动 UpdateViewModel/UpdateDialog。

## 子 Agent 提示词（复制即用）

```
你在 Android 项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境）。任务：修复应用内更新的 Gitee 兜底下载源。只允许改：
app/src/main/java/com/hgu/watervalve/data/repository/UpdateRepository.kt
新建 app/src/test/java/com/hgu/watervalve/data/repository/UpdateRepositoryTest.kt
禁止改 sync_server/main.py（另一个模块负责）、禁止改 UpdateViewModel/UpdateDialog。

改动 1：UpdateRepository.kt 的 buildDownloadUrls() 中 Gitee URL 从 "${Constants.GITEE_RELEASE_BASE}/$tag/app-debug.apk" 改为 "${Constants.GITEE_RELEASE_BASE}/$tag/xiaohedida_v${tag.trimStart('v', 'V')}.apk"，加注释说明与 Release 资产命名规范对应。代理 URL 保持不变。
改动 2：为便于测试，把 buildDownloadUrls 和 isNewerVersion 的逻辑放在可直接单测的位置（首选：函数改 internal；若构造依赖 UpdateApiService/Context 导致无法实例化，允许抽到同文件顶层 object/顶层函数，UpdateRepository 委托调用——这是允许的最小重构）。
改动 3：新增 UpdateRepositoryTest.kt（junit4，风格参照 app/src/test 下的 UwcCryptoTest）：
  - isNewerVersion("1.0.0","1.0.1")=true；isNewerVersion("1.0.1","1.0.0")=false；相等 false；"v1.0.1" 与 "1.0.2" 比较 true；"abc" 作任一参数返回 false。
  - buildDownloadUrls("v1.2.0", "https://github.com/x/y.apk")：返回 3 个源，顺序 GitHub→Gitee→代理；Gitee URL 以 /xiaohedida_v1.2.0.apk 结尾；代理 URL 为 https://hcei.pythonanywhere.com/api/release/apk?tag=v1.2.0。

验证（两者都必须通过）：
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain

报告：改动摘要 + 测试结论。不要 git commit。
```

## 回滚

`git revert <本模块commit>`。
