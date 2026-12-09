# 交接文档 — 流体云（ColorOS 16 / Android 16 Live Updates）+ 直开小组件 + 项目现状

> **交接日期**：2026-08-30（仓库提交时间）
> **交接时最新交付**：测试包 `v1.1.14-beta`（versionCode 18，流体云线）｜`v1.1.15-beta`（versionCode 21，直开小组件线）
> **正式版**：v1.1.3（GitHub Releases `Latest`，App 内更新只认正式版）
> **本文档读者**：接手的 AI Agent（任意平台）与开发者本人。先读本文档，再读 `AGENTS.md`、`agent_memory/context.md`。
>
> 章节导航：流体云 → 第 2~5 节；**直开小组件 → 第 11 节**；工程纪律 → 第 8 节；发版流程 → 第 5 节。

---

## 0. 三十秒摘要

河滴答（WaterValve）是华侨大学饮水机一键开阀 Android App。当前有两条并行开发线：

| 线 | 分支 | 版本号规则 | 最新测试包 | 状态 |
|---|---|---|---|---|
| 直开小组件（Widget） | `feature/scan-sort`（主工作区） | **奇数** | v1.1.15-beta / vc21 | **真机已确认可成功开阀**；最后一处"点击不切回 App"待验收（见第 11 节） |
| 流体云（Live Updates） | **`fix/fluid-cloud-promoted`（未合并）** | **偶数** | v1.1.14-beta / vc18 | **真机跑通，待用户验收 v1.1.14 后合并** |

**接手第一件事**：确认用户是否已装 v1.1.14-beta 并验收通过；通过则按下文第 2 节合并分支，流体云功能即收官。

---

## 1. 仓库与访问

- 仓库：`https://github.com/hcei/WaterValve`（公开）
- 本地根：`D:/Reasonix/Reasonix_project/WaterValve`
- **推送通道**：https push 被本机网络阻断；**已配置 SSH 443 绕行**（`~/.ssh/config` → `ssh.github.com:443`），本机公钥已注册到账户。推送必须用 SSH 形式：
  ```sh
  git push git@github.com:hcei/WaterValve.git <branch> <tag>
  ```
- **gh CLI**：交接时 PAT 已失效（`gh` 报 401）。发 Release 前需用户提供新的 classic PAT（repo 权限）→ `gh auth login --with-token`（走 api 域验证，api.github.com 可达）。**不要试图用 https push**。用完提醒用户撤销 token（token 会留在对话记录里）。
- **用户手机（一加 13T / PJE110 / ColorOS 16 / SDK 36）可以连 adb** ✅（2026-08-30 实证：用户在手机上授权 USB 调试后，`adb -s c61d37b4` 可正常 shell/screencap/install/logcat）——需要真机日志时直接请用户插线授权即可，不必只依赖截图。注意：手机不常连，`adb devices` 为空时要先请用户插线；`screencap -p /sdcard/x.png` + `pull` 比 `exec-out` 更稳（后者偶发 0 字节）；Git Bash 下 adb 远程路径需 `export MSYS_NO_PATHCONV=1`。
- 未连 adb 时，真机验证靠用户手动装包 + 反馈截图/文字。

---

## 2. 立即执行：合并流体云分支（用户验收通过后）

```sh
cd "D:/Reasonix/Reasonix_project/WaterValve"

# 0) 先确认主工作区干净（有并行会话在改，务必先看）
git status --short
git fetch git@github.com:hcei/WaterValve.git

# 1) 合并（预演已确认：唯一冲突在 app/build.gradle.kts 的版本号）
git checkout feature/scan-sort
git merge fix/fluid-cloud-promoted

# 2) 解决冲突：app/build.gradle.kts
#    保留 feature/scan-sort 更高的版本号（冲突时通常为 versionCode 21 / 1.1.15-beta），
#    删掉 fix 分支的 18 / 1.1.14-beta 一侧，然后：
git add app/build.gradle.kts
git commit            # 完成合并提交

# 3) 验证
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" \
  ./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --console=plain
# 期望：BUILD SUCCESSFUL，单测 106 用例全绿

# 4) 推送
git push git@github.com:hcei/WaterValve.git feature/scan-sort
```

分支提交（基于 `2b7340c`，共 4 个）：

| commit | 内容 |
|---|---|
| `7487633` | F4-FIX：补 `POST_PROMOTED_NOTIFICATIONS` 权限 + 促销 extras（**胶囊从“永不显示”变为可用**） |
| `25d4d47` | 版本占位 1.1.10-beta/vc14（历史遗留的版本提交） |
| `8e49803` | 渠道 DEFAULT + 具体进度值 + 临时模式「已连接」通知 |
| `69022c2` | v1.1.14：卡片单按钮命名 + 收藏扫码即入库 + 重命名引导持久化（补提交） |

> ⚠️ 合并后需重跑 codegraph 索引（见第 9 节）：`D:/Reasonix/npm-global/codegraph.cmd sync`（若报 DB 占用，先停 CodeGraph MCP 服务再 `index`）。

---

## 3. 流体云功能实现地图

包：`app/src/main/java/com/hgu/watervalve/notification/`

| 文件 | 职责 |
|---|---|
| `FluidCloudNotifier.kt` | 通知发送/更新/取消。固定通知 id **2101**、渠道 **`fluid_cloud_channel_v2`**（IMPORTANCE_DEFAULT + 静音）。`postBinding`（收藏模式“已绑定”，带命名按钮，60s 超时）、`postConnected`（临时模式“已连接”，无按钮）、`updateNamed`（命名后 2s 自动消失）、`cancel`（幂等）、`runSelfDiagnostics`（诊断弹窗数据源） |
| `FluidCloudTexts.kt` | 全部用户可见文案的纯函数（有 11 个单测守护） |
| `FluidCloudActionReceiver.kt` | `@AndroidEntryPoint` 广播接收器：接收 RemoteInput 提交 → 查库决定入库/改名 → 云同步 → 清除重命名引导 → 更新胶囊文案 |
| `FluidCloudRenameAction.kt` | 纯函数：空输入=CANCEL_ONLY / 不在库=CREATE / 在库=RENAME（7 个单测） |

数据流（收藏模式，v1.1.14 语义）：

```
扫码(收藏模式) ──► HomeViewModel.onScanForSave()
                    ├─ 设备不存在 → saveNamedDevice(解析名) 立即入库 + pushToCloud
                    │                └─ SessionManager.setPendingRename(deviceId, qr)  ← DataStore 持久化
                    └─ 设备已存在 → 直接返回
                 ──► HomeScreen 调 onDeviceConnected(device, isNewDevice = pendingRenameDeviceId==id)
                       └─ FluidCloudNotifier.postBinding(...)  → 流体云胶囊（回桌面/锁屏可见）

用户点胶囊「命名设备」──► RemoteInput ──► FluidCloudActionReceiver
                       ├─ 设备在库 → updateCustomName + pushToCloud
                       ├─ SessionManager.clearPendingRename()   ← 回主页不再弹框
                       └─ notifier.updateNamed(...) → "已绑定：名字" 2s 后消失

用户退出开阀页回主页 ──► pendingRenameDeviceId 非空 → 弹「重命名设备」对话框
                       ├─ 确认 → confirmRename（updateCustomName + 清引导 + 云同步）
                       └─ 取消 → skipRename（只清引导，设备保留解析名）
                       并 dismissFluidCloud()（取消胶囊，幂等）
```

**设置入口**：主页 → 帮助与反馈（HelpSheet）→“流体云通知”开关（默认开，DataStore `fluid_cloud_enabled`）+“流体云诊断（排查胶囊不显示）”按钮。
**门控**：`SDK_INT >= 36` + 开关开 + 通知权限已授 才发送；<36 完全静默。

---

## 4. ⚠️ ColorOS 16 流体云：四要件与实证陷阱（最重要，勿重蹈）

### 4.1 四要件（缺一不可，全部经真机验证）

1. `Notification.ProgressStyle`，且**必须用具体进度值**（`setProgress(66/100)`）——**不定进度不会被识别为实时活动**；
2. `setOngoing(true)`；
3. Manifest 声明 **`android.permission.POST_PROMOTED_NOTIFICATIONS`**（注意：它是**字符串权限**，`android.Manifest.permission` 类里**没有**这个常量——曾因 javap 查不到常量而误判“权限不存在”，这是本项目最大的排查弯路）；
4. 通知构建后写 **`notification.extras.putBoolean("android.requestPromotedOngoing", true)`**。

关于第 4 点：`androidx.core` 1.19.0 才有 `setRequestPromotedOngoing(true)` / `NotificationCompat.ProgressStyle` / `setShortCriticalText`；但 **1.19.0 要求 compileSdk 37**（会牵动 AGP/Gradle 整链）。反编译 1.19.0 确认该 API 的实现**只有一行**——往 extras 写上面那个布尔键。因此本项目用框架 `Notification.Builder` + 手写 extras，等价且零依赖升级。

### 4.2 其他实证陷阱

| 现象 | 真相 | 处理 |
|---|---|---|
| `canPostPromotedNotifications()` 恒 false | ColorOS 对第三方恒 false，**API 误报**，且应用通知页没有对应开关 | **不可做发送前预检**（早期版本因此把通知全挡掉）；乐观发送，以状态栏实况为准；诊断弹窗第③行显示“未允许”属正常 |
| 应用通知设置里没有「流体云显示实时活动」 | 只有**成功发出过胶囊格式通知后**系统才把这个应用识别为实时活动应用，开关才出现 | 先发一条（诊断按钮即可），再去通知设置看 |
| 胶囊不上状态栏、只在通知栏 | **App 在前台时系统抑制胶囊**（官方地图导航同理） | 验证时按 Home 键回桌面或锁屏看状态栏 |
| 卡片上按钮不对 | **流体云卡片只渲染一个 action，且取最后一个**（「命名设备」曾被「忽略」顶掉） | 卡片只挂一个 action；需要多动作时给普通通知 |
| 通知渠道重要性改不了 | `NotificationChannel` 重要性创建后不可修改 | 换新 channel id 并 `deleteNotificationChannel` 旧 id（本项目已做：`fluid_cloud_channel` → `_v2`） |
| RemoteInput 提交无反应 | PendingIntent 必须 **`FLAG_MUTABLE`**（系统要回填输入） | 命名 PendingIntent 用 `FLAG_MUTABLE or FLAG_UPDATE_CURRENT` |
| 返回 App 不弹重命名框 | 早期把“待命名”放内存，ColorOS 杀后台后丢失 | 已改 **DataStore 持久化**（`pending_rename_device_id` / `pending_rename_qr`） |

---

## 5. 构建与发布流程（照抄即可）

### 5.1 环境

- JDK 21：`C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta`
- Android SDK：`D:/Android/Sdk`（platform-36、build-tools 36.0.0 已装）
- AGP 8.9.1 / Gradle 9.1.0（腾讯镜像）/ Kotlin 2.0.21 / compileSdk 36 / minSdk 26 / **targetSdk 34**
- 一键脚本：`build_phase1.bat`（debug 包）；单测脚本：`run_tests_phase2.bat`

### 5.2 构建 release 包（务必在独立 worktree，见第 8 节并发纪律）

```sh
cd "D:/Reasonix/Reasonix_project/WaterValve"
git worktree add D:/Reasonix/tmp/wv_rel <目标分支>
cp local.properties D:/Reasonix/tmp/wv_rel/local.properties
cd D:/Reasonix/tmp/wv_rel
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" \
  ./gradlew assembleRelease --console=plain --no-configuration-cache --no-build-cache

# 签名验证（release 变体用 debug 签名，保证可覆盖升级）
"D:/Android/Sdk/build-tools/36.0.0/apksigner.bat" verify app/build/outputs/apk/release/app-release.apk

# 确认包内版本号
"D:/Android/Sdk/build-tools/36.0.0/aapt.exe" dump badging app/build/outputs/apk/release/app-release.apk \
  | grep -o "versionCode='[^']*' versionName='[^']*'"

# 按规范命名后放入 release_staging/
cp app/build/outputs/apk/release/app-release.apk \
   "D:/Reasonix/Reasonix_project/WaterValve/release_staging/xiaohedida_v<版本>.apk"
```

### 5.3 发布（gh 需有效 PAT）

```sh
cd "D:/Reasonix/Reasonix_project/WaterValve"
git tag v<版本> <commit>            # ⚠️ 必须在目标 worktree/分支上下文执行
git push git@github.com:hcei/WaterValve.git <branch> v<版本>
gh release create v<版本> release_staging/xiaohedida_v<版本>.apk \
  --prerelease --title "<标题>" --notes-file <说明文件>
# 核实
gh api repos/hcei/WaterValve/releases/tags/v<版本> \
  --jq '{tag:.tag_name, prerelease:.prerelease, assets:[.assets[]|{name,size}], forced:(.body|test("FORCED"))}'
```

### 5.4 硬规则

- **测试包一律 `--prerelease`**；正式版才进 Latest；Release body **不加 `[FORCED]`**（否则 App 内会强制更新）。
- APK 命名 **`xiaohedida_v[版本].apk`**（带 v），否则 App 内更新/代理下载 404。
- **版本号奇偶分线**（防两线撞车）：widget 线**奇数**、流体云线**偶数**；versionCode 全局严格递增。截至交接：widget 已用 vc21（1.1.15-beta），流体云已用 vc18（1.1.14-beta）。**发版前先 `git ls-remote --tags` 查远端占用**。
- 主工作区 `app/build/outputs` 曾被并发构建污染（产物与源码不一致的假象）。**不要在共用主工作区做发布构建**。

---

## 6. 验收清单（v1.1.14-beta 待用户确认项）

装包：`xiaohedida_v1.1.14-beta.apk`（38,483,070 字节，覆盖安装，versionCode 18）。

- [ ] 收藏模式扫新设备 → 回主页**设备列表立即出现**该设备（解析名）+ 云端同步；
- [ ] 扫码后 Home 键回桌面 → 锁屏/胶囊卡片 → **只有「命名设备」一个按钮** → 点开输入名字提交 → 通知变“已绑定：名字”；
- [ ] 回 App：胶囊里命名过 → **不再弹**重命名框；没命名过 → 弹「重命名设备」（预填当前名），确认/取消设备都保留；
- [ ] 临时模式扫码 → 通知「设备已连接」（无按钮）；
- [ ] 杀后台场景：绑定后放置数分钟再开 App → 主页仍弹重命名引导；
- [ ] 开关关闭 → 扫码不发任何通知，其余流程正常；
- [ ] Android 15/14 设备（如有）→ 无任何新增通知、无崩溃。

---

## 7. 已知问题与待办

| 项 | 说明 | 优先级 |
|---|---|---|
| 流体云分支未合并 | 等 v1.1.14 真机验收；合并方法见第 2 节（唯一冲突 build.gradle.kts） | 高 |
| **直开小组件 v1.1.15 待验收** | 点击中转页改 NoDisplay 后，”点开阀不再切回 App”尚待用户确认；通过后小组件线可收官（见第 11 节） | 高 |
| `canPostPromotedNotifications` 诊断文案 | 第③行在 ColorOS 恒显示”未允许”，已有解释文字，可考虑改成”系统不报告（ColorOS 限制）”更友好 | 低 |
| HelpSheet 使用说明文案过时 | 仍写“扫描后设备自动保存到设备列表”，与 F2/F4 新语义不完全一致（F2 起临时/收藏双模式，F4 起收藏即入库） | 低 |
| Room DB v4 用 destructive migration | 升级会清空本地数据（设备可由云端拉回，记录会丢） | 中（未来版本处理） |
| 模拟器验证不可靠 | wv_test AVD 常出现 screencap 卡死 / input broken pipe / uiautomator null root | — |
| gh PAT 失效 | 需用户重新提供才能发 Release | 发版前 |

---

## 8. 工程纪律（必须遵守）

1. **并发隔离**：仓库同时有另一个会话在 `feature/scan-sort` 上改小组件。流体云相关改动一律在**独立分支 + 独立 git worktree**（`D:/Reasonix/tmp/wv_*`）进行，不碰主工作区源文件与 `build/`。
2. **worktree 纪律**：删除 worktree 前必须 `git status` 干净且已 commit；`git tag` 必须在目标 worktree 内执行。**2026-08-30 曾因未提交即 `worktree remove --force` 丢失 v1.1.14 源码**（已还原为 69022c2，且当时标签误指向主分支，已 force 纠正）。
3. **变更纪律**：最小改动、不顺手重构；改运行时代码必须编译 + 全量单测（基线 **106 用例**）；不确定就停下来问用户，**不要猜需求**。
4. **文档纪律**：`agent_memory/context.md`（项目上下文）、`progress.md`（进度看板）、`bugs.md`（坑与事实）必须随进展更新；长篇归档到 `agent_memory/archive/`。
5. **代码检索**：优先 codegraph（`D:/Reasonix/npm-global/codegraph.cmd explore "<自然语言>"`），不要盲 grep。

---

## 9. codegraph

- 索引：`.codegraph/codegraph.db`（交接时 798 文件 / 18,223 节点，已 sync）
- 常用：`codegraph explore "流体云胶囊发送"` / `codegraph callers <symbol>` / `codegraph status`
- **注意**：索引反映的是**主工作区（feature/scan-sort）**的磁盘状态；合并 `fix/fluid-cloud-promoted` 后必须重新同步。
- 若 `codegraph index` 报数据库被占用（EPERM）：先停掉 CodeGraph MCP 服务，或删 `.codegraph/` 后 `codegraph init`。

---

## 10. 关键文件速查

```
app/src/main/java/com/hgu/watervalve/
├── notification/            ← 流体云（Notifier / Texts / ActionReceiver / RenameAction）
├── ui/home/HomeScreen.kt    ← 主页、扫码入口、帮助弹层（流体云开关+诊断）、重命名对话框
├── ui/home/HomeViewModel.kt ← onScanForSave（扫码即入库）、confirmRename/skipRename、pendingRenameDeviceId、onDeviceConnected/onTempDeviceConnected
├── ui/home/QrScanScreen.kt  ← 扫码页（相机 + 相册选图识别，双模式）
├── ui/valve/                ← 开阀页（WebView + h5call 桥）
├── data/local/datastore/SessionManager.kt  ← Token、开关、pendingRename 持久化
├── data/repository/         ← Auth / Device / DeviceSync / Update / ValveControl
├── widget/                  ← 列表 Widget（ValveWidget）+ 直开 Widget（ValveDirect* 六个文件，详见第 11 节）
└── util/Constants.kt        ← URL/密钥/UA（改动高频事故点）

plan/                        ← 功能计划（F4-MAIN-AGENT + F4A~F4E 模块文档）
release_staging/             ← 待发布 APK
```

---

## 11. 直开小组件线（feature/scan-sort）— 实现地图与实证陷阱

> 本节由小组件线会话在 2026-08-30 补充，覆盖从"小组件完全不可用"到"真机点两下成功开阀"的全过程。**遇到小组件问题先读本节表格，不要从零排查。**

### 11.1 现状

- **真机已确认可成功开阀**（v1.1.13-beta 验证通过，用户实测出水）。
- 最新包 **v1.1.15-beta / vc21**：修复"点击时切回 App 设备列表页"，已 adb 直装用户手机，**待确认点击后桌面保持不动**。
- 正式版仍是 v1.1.3（小组件功能只在 beta 线）。

### 11.2 组件与数据流

包：`app/src/main/java/com/hgu/watervalve/widget/`

| 文件 | 职责 |
|---|---|
| `ValveDirectWidget.kt` | 单设备直开小组件（3×1 紧凑单行：左设备名+状态，右「开阀」按钮）。按钮 → 点击中转页；**非按钮区域 → 深链该设备的开阀页**（未绑定时进配置页） |
| `ValveDirectWidgetStore.kt` | 按 **appWidgetId** 隔离的 DataStore（`widget_direct`）：绑定设备、状态机、确认截止时间、最近 QR。常量：`CONFIRM_WINDOW_MS=10s`、`OPENED_RESET_MS=30s`、`ERROR_RESET_MS=8s` |
| `ValveDirectClickActivity.kt` | **点击中转页**（`Theme.NoDisplay`，无窗口不顶任务）。承载状态机；网络请求交给应用级 `workerScope`，完成后 `updateAll()` 顶层刷新 |
| `ValveDirectWidgetConfigActivity.kt` | 添加/重配时选设备的 Compose 配置页（列收藏设备，点"绑定"写入 store 并 `updateAll`） |
| `ValveDirectPinActivity.kt` | 长按图标菜单"添加直开小组件"的落地页：**应用内 5 步图文引导**（系统 requestPinAppWidget 在 ColorOS 不可用，见 11.4） |
| `ValveDirectWidgetReceiver.kt` | Glance Receiver |
| `ValveWidgetEntryPoint.kt` | Hilt `@EntryPoint`（Glance 组件无法构造注入，手动取 `ValveControlRepository` / `DeviceDao`） |

开阀状态机（每次点击拉起中转页执行一轮）：

```
ready/opened/error ──点──► confirm（写入 confirm_until = now+10s，弹 Toast「已就绪」）
confirm ──10s 内再点──► opening ──► opened（绿「已开阀」，30s 后复位）
                                   └─► error（「重试」+具体原因，8s 后复位；登录类失败 1.5s 后自动深链 App 开阀页）
confirm ──超窗才点──► 复位 ready（本次点击只重新进入 confirm）
opening ──再点──► 忽略（防重复下发）
```

开阀数据层：`data/repository/ValveControlRepository.kt`
- `openValveOnline(deviceSn)`：取本地 `uwcToken` + `accNum` → `doOpen()` → 若失败信息含"登录"→ `AuthRepository.refreshUwcToken()` 后**重试一次**（见 11.4 单会话陷阱）。
- `doOpen()`：`UwcCrypto.buildParamStr({seqNo, accNum})` + `token/timestamp/nonceStr` 三头 → `UwcApiService.openValueOnline` → 解密 `resultMap`，`code=="1"` 为成功。
- `extractDeviceSn(qrContent)`：从 `.../#/?sn=XXXX` 取 sn（纯字符串解析，有 4 个单测）。

### 11.3 开阀协议（从学校 SPA 逆向，2026-08-29）

学校部署走**在线 HTTP 开阀**，不是蓝牙（蓝牙分支 `callNative.connectBluetooth/waterWithBluetooth` 在该部署是死代码）。

| 端点 | 参数 | 说明 |
|---|---|---|
| `POST uwc_web_app/bluetoothApp/openValueOnline` | `{seqNo: 设备sn, accNum: 用户账号}` | **开阀**。响应 `code=="1"` 成功，`data.timestamp` 需保存 |
| `POST uwc_web_app/bluetoothApp/closeValueOnline` | `{seqNo, timestamp}` | 关阀。**未接入**（需开阀响应的 timestamp 回传，app 侧无传递路径） |
| `POST uwc_web_app/bluetoothApp/getListBySeqNo` | `{seqNo, accNum}` | 设备钱包信息（未接入） |

请求封装与登录链路完全一致（同 `UwcCrypto`：paramStr 加密体 + sign + 三个头），所以**不需要新的加密实现**。

逆向入口（需要时重下）：`https://ykt.hgu.edu.cn/uwc_webapp/` → `js/app.15d241ad.js`（webpack 主包，含 25 个 chunk 哈希映射 ×2 套）→ API 定义模块 id `9f75`（压缩后调用形如 `Object(m["f"])`）→ axios 封装模块 `b775`。

### 11.4 ⚠️ ColorOS 小组件实证陷阱（全部真机复现，逐条踩过）

| # | 现象 | 真相 | 处理 |
|---|---|---|---|
| 1 | 小组件永远空白 / "Can't show content" | `GlanceModifier.padding(12)` 的 **Int 重载按 `@DimenRes` 资源 ID 解析**（不是 dp），默认无同名资源 → `Resources$NotFoundException: Resource ID #0xc`，provideGlance 每次崩溃 | 一律写 `padding(12.dp)`。**本项目 widget 自 v1.0.0 起从未渲染过**就是这个 |
| 2 | 点击完全无响应 | Glance `actionRunCallback` 走后台广播，**ColorOS 拦截小组件触发的广播**（AOSP 模拟器正常，极具迷惑性） | 改 Activity 中转（PendingIntent 拉起 Activity 全桌面必达） |
| 3 | 点击后切回 App 设备列表页 | 中转页用 `Theme.Translucent.NoTitleBar` 虽自身不可见，**仍把 App 任务顶到前台** | 改 **`Theme.NoDisplay`**（无窗口，桌面不动）。注意 NoDisplay 页必须同步 finish（本项目在 onCreate 里同步落状态后立即 finish，网络走应用级协程），否则抛 "did not call finish() prior to onResume()" |
| 4 | 点击了但"没反应"（链路无任何日志） | 两次点击间隔超过确认窗口（当时 3s）——每次点击只是"进 confirm→超时复位"，请求从未发出 | 窗口 3s→**10s**；进 confirm/成功/失败都**弹 Toast**（不依赖小组件画面刷新，ColorOS 刷新常滞后） |
| 5 | 长按图标"添加小组件"→ 进 App 后闪退 | `requestPinAppWidget` 的系统确认页 `AddItemActivity` **~130ms 内自行结束**。已排除 configure 页 / `reconfigurable` / 缺预览 RemoteViews / 调用方存活 / force-stop 桌面重启等全部变量 | **不要再用 requestPinAppWidget**。改静态 Shortcut → 应用内 5 步图文引导页（`shortcuts.xml` + `ValveDirectPinActivity`） |
| 6 | 服务器返回"账号已在别处登录"（测试账号同样出现） | 服务器按**单会话**校验。App 每次**冷启动自动登录**都会换发新 UWC token 顶掉旧会话，小组件用的是本地旧 token | 遇登录类错误 → `refreshUwcToken()`（UIS JWT 换新 token，与 App 启动同路径）后**自动重试一次**；仍失败才回落 App。首点耗时增加数秒属正常 |
| 7 | 网络请求发出后桌面画面卡在旧帧 | 请求在广播/页面窗口内 await，超过 goAsync 窗口后 **RemoteViews 推送被系统丢弃**（DataStore 状态其实已更新） | 长任务放应用级 `CoroutineScope`，完成后 `updateAll()` 顶层刷新 |

**调试技巧**：
- `adb shell am force-stop` 会取消应用全部 PendingIntent → 桌面残留 RemoteViews 点击暂态失灵（widget 刷新后恢复），别误判为 Bug。
- release 变体非 debuggable，`run-as` 不可用（报错文本会混入二进制管道输出，勿当文件内容解析）。
- **非导出 Activity 无法用 `adb shell am start` 触发**（Permission Denial），点击链路只能让用户点或临时导出。
- 抓用户点击时序：`logcat -c` 后 `logcat -v time > file`，按 `ActivityTaskManager.*START u0` 的时间戳算两次点击间隔——本次"点了没反应"就是靠这个定的案。

### 11.5 版本与提交（widget 线，全部在 `feature/scan-sort`）

| 版本 | versionCode | commit | 内容 |
|---|---|---|---|
| v1.1.4-beta | 7 | `ea2e4fa` + `894885c` | 修复 widget 从未渲染（padding Int→dp）；点击改中转页；紧凑布局；长按图标入口 |
| v1.1.9-beta | 13 | `2b7340c` | 确认窗口 3s→10s + Toast |
| v1.1.11-beta | 17 | `9eeb4ce` | 长按图标改应用内引导页（规避 ColorOS 确认页自毁） |
| v1.1.13-beta | 19 | `32046fb` | **登录态自愈**：登录类错误自动 refreshUwcToken 重试（此版真机开阀成功） |
| v1.1.15-beta | 21 | `28c1595` | 中转页改 `Theme.NoDisplay`（点击不再顶起 App） |

更早的实现提交：`32ccc5a`（首版小组件 + ValveControlRepository，由另一会话代提交）、`281003f`（网络请求移出广播窗口）、`76d4f36`（缩进修正）。

### 11.6 待验收 / 待办

- [ ] **v1.1.15-beta 真机确认**：点「开阀」→ 桌面**不切换**、弹「已就绪」→ 10s 内再点 → 弹「开阀成功」→ 饮水机出水。
- [ ] 通过后小组件线可收官：考虑合并入正式版（需与流体云线统一排期，避免两条 beta 线长期分叉）。
- [ ] 可选增强：关阀按钮（需先拿到开阀响应里的 `timestamp` 并持久化到 `ValveDirectWidgetStore`，再调 `closeValueOnline`）；多设备并列（每台一个 widget 已支持，无需改代码）。
- [ ] Room DB destructive migration 仍会清空本地数据（见第 7 节）——小组件绑定关系存在独立 DataStore，不受影响，但设备被删后小组件会显示"点击选择设备"。

---

## 12. 一句话给接手的 Agent

**流体云**：已全链路跑通（胶囊显示、锁屏卡片、通知内命名、独立开关、临时模式提示），唯一未完成动作是"用户验收 v1.1.14 后合并分支"；合并只有一个版本号冲突，改完跑 106 个单测、推分支、sync codegraph 即可。ColorOS 反直觉行为见第 4 节。

**直开小组件**：已真机确认能成功开阀（点两下），剩余仅"点击时桌面是否保持不动"的验收（v1.1.15-beta）。底层是一次 HTTP 调用 `openValueOnline`，坑全在 ColorOS 的交互通道与登录会话上——七条实证陷阱见 11.4，**不要重新从零排查**；尤其不要再用 `actionRunCallback`（被拦）和 `requestPinAppWidget`（确认页自毁）。
