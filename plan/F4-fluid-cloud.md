# F4 — 开阀过程接入 ColorOS 16 流体云（Android 16 Live Updates）

> ⚠️ **本计划已被取代（2026-08-29）**：需求已由用户调整为「扫码绑定设备时弹胶囊 + 胶囊内命名/重命名 + 独立开关」，现行计划见 **plan/F4-MAIN-AGENT.md** 与 plan/F4A~F4E 五个模块文档。本文档保留作为 Android 16 Live Updates 技术调研记录——其第 2 节（环境盘点）、第 3 节（API javap 实证）、第 10 节（参考链接）仍然有效；「开阀过程胶囊」方案不再实施。
> 前置模块：无（独立新功能，与 F1~F3 扫码系列无耦合）
> 预计允许改动文件：`app/src/main/java/com/hgu/watervalve/ui/valve/`（新增 Notifier 文件）、`ValveScreen.kt`、`ValveViewModel.kt`、`app/src/main/AndroidManifest.xml`（如需）

## 1. 目标与需求

开阀时在状态栏显示 ColorOS 16「流体云」胶囊/卡片（类似苹果灵动岛），展示"开阀进行中"过程。

### 兼容路径（已核实，非猜测）

- **ColorOS 16 完整接入 Android 16 Live Updates API**：应用按谷歌实时活动 API 标准开发，满足条件即被系统自动渲染为流体云胶囊/卡片，**无需接入 OPPO SDK**（IT之家 2025-10-17 报道，见文末参考）。
- 技术本质 = Android 16（API 36）实时更新通知（Live Updates）。触发条件（官方指南归纳）：
  1. 通知使用进度样式 `Notification.ProgressStyle`；
  2. 标记为进行中活动 `setOngoing(true)`；
  3. 提供简短摘要文本（`setShortCriticalText`）供状态栏芯片显示。
- 海外原生 Android 16 设备同样生效（原生状态栏 chip 形态）。

## 2. 环境现状盘点（2026-08-29 已核实）

| 项 | 要求 | 本机现状 | 结论 |
|---|---|---|---|
| compileSdk | 36 | 36（app/build.gradle.kts:12） | ✅ 已满足 |
| AGP | ≥8.9.1 | 8.9.1（gradle/libs.versions.toml:2） | ✅ 恰好是支持 API 36 的最低版本 |
| Gradle | ≥8.11.1 | 9.1.0（腾讯镜像） | ✅ |
| JDK | 21 | 21（java-runtime-delta） | ✅ |
| Android SDK platform | android-36 | D:/Android/Sdk/platforms/android-36 | ✅ |
| build-tools | 36.x | 36.0.0、37.0.0 | ✅ |
| POST_NOTIFICATIONS 声明 | 必须 | AndroidManifest.xml:9 | ✅ |
| POST_NOTIFICATIONS 运行时请求 | 必须 | **全项目无请求代码** | ❌ 唯一缺口，实施时补 |
| 新依赖 | 无需 | — | ✅ 纯框架 API |

本次已用 `build_phase1.bat` 验证：`BUILD SUCCESSFUL`（assembleDebug 全量 up-to-date）。**本地环境搭建完毕，零组件缺口**。

## 3. 已实证的 API 清单（javap 本地 android.jar 核实）

以下签名直接从 `D:/Android/Sdk/platforms/android-36/android.jar` 反编译核实，实施时可放心引用：

```kotlin
// Notification.ProgressStyle（API 36，继承 Notification.Style）
Notification.ProgressStyle()
    .setProgress(int)                      // 进度值
    .setProgressIndeterminate(boolean)     // 不定进度（开阀场景用这个）
    .addProgressSegment(Segment)           // 分段
    .addProgressPoint(Point)               // 进度点
    .setProgressTrackerIcon(Icon)          // 进度滑块图标
    .setProgressStartIcon/EndIcon(Icon)
// ProgressStyle.Segment(int length) + setColor(int) + setId(int)
// ProgressStyle.Point(int position) + setColor(int) + setId(int)

// Builder
Notification.Builder(context, channelId)
    .setStyle(progressStyle)
    .setOngoing(true)
    .setShortCriticalText(String)          // 状态栏胶囊短文本
    .setCategory(Notification.CATEGORY_PROGRESS)  // 常量已存在

// 系统判定与用户开关
Notification.FLAG_PROMOTED_ONGOING
Notification.hasPromotableCharacteristics()
NotificationManager.canPostPromotedNotifications()  // 用户是否允许该 App 显示实时更新
```

⚠️ 兼容性硬约束：`ProgressStyle` 是 API 36 新类，**Android 15 及以下加载该类会直接崩溃**（NoClassDefFoundError）。所有引用必须包在 `if (Build.VERSION.SDK_INT >= 36)` 分支内。

## 4. 接入点设计（基于现有代码）

开阀页数据流：`ValveScreen`（进入时 `setDeviceId`）→ `UwcWebView` 加载学校 SPA（注入 Token）→ SPA 内完成开阀 → `h5call://` 回调被 `ValveViewModel.onH5Call`（ValveViewModel.kt:129）拦截。

| 真实代码事件 | 胶囊动作 |
|---|---|
| 进入开阀页（ValveScreen 组合） | 发起：渠道 `valve_live_update`（IMPORTANCE_LOW，不响铃）+ 不定进度 + "正在开阀…" |
| 收到 `h5call closeWin`（SPA 关窗，疑似开阀流程终点） | 更新完成态 → 短暂停留后 cancel |
| 用户返回退出开阀页（onDispose） | 立即 cancel |
| 通知权限被拒 / 用户关闭实时更新开关 | 静默跳过，主流程零影响 |

## 5. 行为定义（验收标准）

1. **ColorOS 16 / Android 16 真机**（通知权限已授）：进开阀页 → 状态栏出现胶囊"开阀中…"；点胶囊展开卡片可见进度样式；开阀流程结束/退出页面 → 胶囊消失。
2. **Android 13~15 真机**（含当前测试机）：无任何新增通知（SDK_INT<36 完全静默），零打扰。
3. 通知权限被拒：静默跳过，开阀主流程零回归。
4. 现有功能零回归：WebView 开阀、页内扫码（F2）、开阀日志面板。

## 6. 范围边界

- 不接 OPPO SDK、不引第三方依赖、不做前台服务（通知由前台页面直接更新，离开页面即取消，无后台需求）。
- 不改 SPA / WebView 注入逻辑 / Constants。
- Android < 16 不发任何形式的通知（保守最小；旧系统普通进度条通知留待将来需求）。
- 胶囊文案只表达"进行中/已结束"，**不声称"成功/失败"**（除非第 7 节任务 0 证实 closeWin 仅在成功时回调）。

## 7. 任务清单

- [ ] 0. **前置观察**：真机开阀一次，看现有 h5CallLog 面板记录的完整回调序列（openScan/closeWin 出现时机），确认 closeWin 语义（成功？失败？取消？），据此定完成态文案
- [ ] 1. 新建 `ValveLiveUpdateNotifier`：渠道创建 + start/update/finish/cancel + SDK_INT≥36 守卫 + `canPostPromotedNotifications()` 检测
- [ ] 2. 通知权限补齐：进入开阀页时（Android 13+）请求 POST_NOTIFICATIONS；拒绝后不再重复打扰（DataStore 记忆）
- [ ] 3. 挂接 ValveScreen 进入/退出 + ValveViewModel.onH5Call
- [ ] 4. 编译 + 全量单测不红（可测逻辑抽纯函数）
- [ ] 5. 真机验收：ColorOS 16 胶囊全流程 + Android 15 回归无崩溃无新通知

## 8. 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew assembleDebug :app:testDebugUnitTest --console=plain
# 真机观察通知状态：
adb -s c61d37b4 shell dumpsys notification --noredact | grep -A5 watervalve
```

真机验收清单（需 ColorOS 16）：胶囊出现 / 点击展开卡片 / 过程更新 / 结束消失 / 退出页面消失 / 权限拒绝静默。

## 9. 风险与待确认

1. **测试机 OnePlus PJE110（一加 13T）当前 Android 15**：流体云仅在 ColorOS 16 上出现，真机验收需先升级系统。已核实**一加 13/13T 已开放 ColorOS 16.0 正式版尝鲜升级**（一加社区官方公告）：路径为「设置 > 系统与更新 > 软件更新 > 右上角 ⋙ > 尝鲜申请 > 新版本尝鲜 > 立即更新」，升级后即为正式版。
2. **closeWin 语义未证实**：任务 0 之前不定完成态文案。
3. Live Updates 存在官方已知异常场景（状态芯片不显示、展开样式异常等，火山引擎有排查文章）：列上线观察项。
4. 流体云卡片的视觉样式、点击行为、保留时长由 ColorOS 系统渲染，App 端无法精细控制。

## 10. 参考

- 官方《创建实时更新通知》：https://developer.android.com/develop/ui/compose/notifications/live-update?hl=zh-cn
- 官方 Android 16 进度样式通知：https://developer.android.com/about/versions/16/features/progress-centric-notifications?hl=zh-cn
- ColorOS 16 流体云兼容声明（IT之家）：https://www.ithome.com/0/890/345.htm
- Live Updates 常见问题排查（火山引擎）：https://www.volcengine.com/article/30991
