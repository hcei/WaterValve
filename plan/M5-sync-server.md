# M5 · 同步服务器加固（鉴权 / APK 代理命名 / CORS）＋ 用户手动部署

> 状态：合并版已完成并提交（2026-08-29，commit 72ef5b8，以服务器运行版为基底保留全部功能 + M5 加固，冒烟通过）；待用户上传 main.py + Reload（第一步）；第二步密钥配置改用服务器 .env 文件
> 提交类型：`chore(M5): ...`（代码）＋ 部署由用户手动完成
> ⚠️ 本模块涉及两个仓库角色：本项目内的 `sync_server/main.py`，以及项目内的 Android 客户端配套改动。**只有本模块允许改 main.py。**

## 目标

1. 设备同步接口从"知道 userId 即可读写任何人数据"变为"需要共享密钥"。
2. APK 下载代理改用规范命名（与 M4 客户端对应）。
3. 去掉无用的全局 CORS 放开。
4. **采用灰度策略保证稳定**：服务器未配置密钥时行为与现在完全一致，用户部署并配置密钥后才强制校验。

## 背景（问题与证据）

`sync_server/main.py`：
- `:59-64` 全局 `Access-Control-Allow-Origin: *`（本 App 是原生 OkHttp 调用，用不到 CORS）。
- `:81-109` `/api/devices/{userId}` GET/POST 无任何鉴权；POST 是全量替换，可被任意人覆盖他人设备列表（含 MAC 地址）。
- `:152-177` `/api/release/apk` 硬编码 `app-debug.apk`（bug：Release 资产实际叫 `xiaohedida_v[版本].apk`，代理永远 404），且 `tag` 未校验直接拼进 GitHub URL。
- `:106-108` devices.json 读-改-写无原子写，进程中断可能写坏文件。

客户端配套：
- `di/AppModule.kt` 的 `@SyncClient` OkHttpClient（约 86-95 行）需统一加上 `X-App-Token` 请求头。
- `util/Constants.kt` 新增 `SYNC_AUTH_TOKEN` 常量（与服务端环境变量同值）。

## 前置条件

M0 完成；M4 已完成（客户端更新源已用 xiaohedida 命名，两边配套）。

## 任务清单

### A. 服务器 main.py（我改代码，用户部署）

- [ ] 1. 顶部读环境变量：`SYNC_AUTH_TOKEN = os.environ.get("SYNC_AUTH_TOKEN", "")`。
- [ ] 2. 加 `@app.before_request` 鉴权钩子：`SYNC_AUTH_TOKEN` 为空 → 直接放行（灰度期，行为与现状一致）；非空 → 仅 `/api/devices/` 前缀路径校验 `X-App-Token` 头，不匹配返回 401。健康检查 `/` 与 `/api/health`、release 代理接口不校验。
- [ ] 3. 删除全局 CORS `after_request` 中间件（保留 OPTIONS 路由无害可留）；文件头注释同步更新。
- [ ] 4. `proxy_apk_download()`：文件名改为 `xiaohedida_v{tag去掉v}.apk`；`tag` 用正则 `^v?\d+(\.\d+)*$` 校验，不合法返回 400（防 URL 拼注注入）。
- [ ] 5. `_save_all()` 改原子写：先写 `devices.json.tmp` 再 `os.replace()` 覆盖。
- [ ] 6. 本地冒烟（无需部署即可验证）：本地起 `python main.py`，curl 验证三态——未设环境变量时 GET/POST 正常；设 `SYNC_AUTH_TOKEN=abc123` 重启后无头 401 / 带头 200；`/api/release/apk?tag=坏值` 400。

### B. 客户端配套

- [ ] 7. `Constants.kt` 新增 `const val SYNC_AUTH_TOKEN = "<32位hex>"`（执行时用 `python -c "import secrets;print(secrets.token_hex(16))"` 现场生成一次，并记录在模块文件顶部状态行下方，供用户部署时填服务器端同值）。
- [ ] 8. `AppModule.kt` `provideSyncOkHttpClient()` 加拦截器：所有请求统一加 `X-App-Token: Constants.SYNC_AUTH_TOKEN` 头。

### C. 部署（用户手动，主 Agent 提供步骤，等确认）

- [ ] 9. 主 Agent 产出《部署步骤》给用户：登录 PythonAnywhere → Files 上传 `sync_server/main.py` → Web tab 的 WSGI 配置文件里加 `os.environ["SYNC_AUTH_TOKEN"] = "<与客户端同值>"` → Reload → 外部 curl 验证 401/200 两态。
- [ ] 10. 用户确认部署完成、且客户端已带新头发版（或即将发版）后，本模块才算完成。**服务器强制校验开启后，旧版 App 设备同步会失效**——用户已知情并选择此方案，升级引导走 App 内更新（v1.1.3，见 M9）。

## 验证方式

- 本地 curl 三态冒烟（任务 6）全部符合预期。
- 客户端编译 + 单测通过。
- 部署后（用户执行）线上 `/api/health` 200、设备接口无头 401、带头 200。

## 完成定义（DoD）

- [ ] main.py 四处改动完成并通过本地冒烟
- [ ] 客户端 Constants + SyncClient 拦截器完成
- [ ] 已 commit：`chore(M5): 同步服务器灰度鉴权 + APK 代理命名修正 + 原子写`
- [ ] 《部署步骤》已交给用户
- [ ] 用户确认已部署并验证 → 勾选 progress.md 中 M5

## 禁止事项

- 禁止改设备数据格式、接口路径、返回结构。
- 禁止把密钥值提交到任何文档/日志以外的地方（Constants.kt 是代码内约定位置，属预期）。
- 禁止替用户执行 PythonAnywhere 部署（无法登录其账号）。

## 子 Agent 提示词（复制即用）

```
你在项目 D:\Reasonix\Reasonix_project\WaterValve 工作（Git Bash 环境，本机有 python）。任务：加固 Flask 同步服务器 + Android 客户端配套。只允许改：
sync_server/main.py
app/src/main/java/com/hgu/watervalve/util/Constants.kt
app/src/main/java/com/hgu/watervalve/di/AppModule.kt
禁止改设备数据格式与接口路径，禁止改其他任何文件。

main.py 改动：
1. 顶部加 SYNC_AUTH_TOKEN = os.environ.get("SYNC_AUTH_TOKEN", "")。
2. 加 @app.before_request 钩子：SYNC_AUTH_TOKEN 为空直接放行（灰度期）；非空时仅对 path 以 /api/devices/ 开头的请求校验请求头 X-App-Token，不匹配返回 401 JSON {"error":"unauthorized"}；其余路径（/、/api/health、/api/release/*）不校验。
3. 删除 add_cors 这个 after_request 中间件（全局 CORS 不再返回；OPTIONS 路由可保留）。
4. proxy_apk_download()：tag 必须匹配 ^v?\d+(\.\d+)*$ 否则 400；GitHub 下载 URL 文件名从 app-debug.apk 改为 f"xiaohedida_v{tag.lstrip('v')}.apk"。
5. _save_all() 改原子写：写同目录 devices.json.tmp 后 os.replace 覆盖。
客户端改动：
6. Constants.kt 加 const val SYNC_AUTH_TOKEN = "<用 python -c \"import secrets;print(secrets.token_hex(16))\" 生成的32位hex>"，并在最终报告里单独给出该值。
7. AppModule.kt 的 provideSyncOkHttpClient() 加 Interceptor：chain.proceed(chain.request().newBuilder().header("X-App-Token", Constants.SYNC_AUTH_TOKEN).build())。
本地冒烟（必须做并报告结果）：
  cd sync_server && python main.py 后：
  a) 未设环境变量：curl -s http://127.0.0.1:8000/api/health 返回 ok；GET/POST /api/devices/testuser 正常。
  b) SYNC_AUTH_TOKEN=abc123 重新启动：无头 POST /api/devices/testuser 得 401；带 -H "X-App-Token: abc123" 得 ok；/api/health 仍 200；curl "/api/release/apk?tag=../bad" 得 400。
客户端验证：
  cd /d/Reasonix/Reasonix_project/WaterValve
  JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
  JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
报告：密钥值（单独一行）、main.py 与客户端改动摘要、冒烟输出、编译测试结论。不要 git commit。禁止自行部署到 PythonAnywhere。
```

## 回滚

代码：`git revert <本模块commit>`。部署：PythonAnywhere WSGI 配置里删掉 `os.environ["SYNC_AUTH_TOKEN"]=...` 行并 Reload（恢复灰度放行），或把 main.py 换回旧版。
