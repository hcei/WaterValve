# 历史阶段归档（v1.1.3 至 v1.1.16-beta，2026-08-29 ～ 2026-10-18）

> 本文件归档实体按钮开发启动前已完成的历史里程碑与详细记录，供溯源参考。

- **2026-10-18（整合合并与发版）**：在独立工作区 `D:/Reasonix/tmp/wv_fluid_main_20261018`（分支 `codex/fluid-cloud-main-20261018`）整合 `feature/scan-sort` 与 `fix/fluid-cloud-promoted` 两条开发线至 `master@574228be7b86bd0b3f1f45796bc6ac2cc22a78b8`；本地 `master`、远端 `origin/master` 与 tag `v1.1.16-beta` 同指该提交。版本 `1.1.16-beta`（`versionCode 22`），106 项单测、Debug/Release 编译、Release 构建、签名及包内版本/权限核对通过；GitHub Pre-release 已发布，资产 `xiaohedida_v1.1.16-beta.apk`（`38,483,074` 字节，SHA256 `06583439E208A1531E8717678B950343401309F8A5C96E62564ACCA21B9239DF`），本地暂存于 `release_staging/`。同日新增 `AGENTS.md` 主动记忆维护规范，并安装 Ponytail 技能与项目级 hooks（上游 `DietrichGebert/ponytail` 提交 `9cc65d03aa2da1db7121b912d03596409ee340b8`）。
- **2026-08-30 下午（F5 直开小组件「点击不切回 App」`v1.1.15-beta`）**：中转页改 `Theme.NoDisplay`（`28c1595`），修复透明主题把 App 任务顶到前台的问题，`versionCode 21`，发布 Pre-release `v1.1.15-beta`。
- **2026-08-30 午后（F5 登录态自愈 `v1.1.13-beta`）**：针对学校单会话校验导致「账号已在别处登录」，在 `openValueOnline` 遇登录类错误时自动 `refreshUwcToken()` 重试一次（`32046fb`）。
- **2026-08-30（F4 流体云交接与 `v1.1.14-beta` 还原）**：核对并修复 `v1.1.14-beta` 标签指向并按改动清单还原 `69022c2`（流体云卡片单按钮命名 + 收藏扫码即入库 + 重命名引导 DataStore 持久化，`versionCode 18`）。
- **2026-08-30（F4 流体云 `v1.1.10-beta` / `v1.1.12-beta`）**：`7487633` 补全 `POST_PROMOTED_NOTIFICATIONS` 与 `android.requestPromotedOngoing=true` 胶囊成功显示；`8e49803` 渠道升为 `DEFAULT`（`fluid_cloud_channel_v2`）+ 具体进度值 + 临时模式「已连接」通知。
- **2026-08-30 中午（F5 确认窗与添加引导 `v1.1.9-beta` / `v1.1.11-beta`）**：确认窗口 3s→10s + Toast 即时反馈（`2b7340c`）；实证 ColorOS 15 `requestPinAppWidget` ~130ms 自毁后改应用内 5 步图文引导页（`9eeb4ce`）。
- **2026-08-30 凌晨（F4A–F4D + 相册扫码 + F5 首版）**：完成 `FluidCloudNotifier`、`FluidCloudActionReceiver`、扫码挂接与设置开关（106 单测全绿）；新增相册选图扫码（`6b15031`）与 `wechat_qr.png` 补入库（`491958d`）；完成单设备直开小组件首版（`32ccc5a` / `281003f` / `894885c`）。
- **2026-08-29 深夜（F5 协议逆向 + Widget 渲染修复）**：逆向确认学校在线 HTTP 开阀协议 `openValueOnline`；定位 `ValveWidget` 自 `v1.0.0` 起因 `padding(Int)` 按资源 ID 解析崩溃并修复为 `.dp`。
- **2026-08-29（F1–F3 功能开发）**：完成扫码框 UI（`b62d7c1`）、双模式扫码（`186f4a8`）与拖拽排序（`ea2781e`），84 单测全绿。
- **2026-08-29（M0–M9 规范化修复与 `v1.1.3` 正式版发布）**：完成 M0（`eb9c102`）、M1（`3c544cc`）、M2（`3879bdf`）、M3（`fc0f3e3`）、M4（`b7769e3`）、M5 服务器基底安全合并（`72ef5b8`）、M6（`9c5419a`）、M7（`262b428`）、M8（`0c8821e`）与 M9 验收修复（`016d0e0` / `0ad3dd7`），发布正式版 `v1.1.3`（`Latest`）。
