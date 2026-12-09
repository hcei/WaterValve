# F4B — RemoteInput 命名接收器（通知内直接输入）

> 状态：✅ 已完成（commit 1103f0f，2026-08-29，主 Agent 验证：diff 逐项核对 + 复跑编译与全量单测 106 用例全绿；实现以 getById 实时查库为分派权威，不信任胶囊 extra 标记——合理等效偏差）
> 前置模块：F4A（FluidCloudNotifier/FluidCloudTexts/SessionManager 开关已就位）
> 允许改动文件：
> - 新增：`app/src/main/java/com/hgu/watervalve/notification/FluidCloudActionReceiver.kt`
> - 修改：`app/src/main/java/com/hgu/watervalve/notification/FluidCloudNotifier.kt`（胶囊追加 RemoteInput 重命名按钮与 PendingIntent）
> - 修改：`app/src/main/AndroidManifest.xml`（仅追加 receiver 注册）
> - 新增：`app/src/test/java/com/hgu/watervalve/notification/FluidCloudRenameActionTest.kt`（可测纯逻辑）

## 目标

让胶囊展开后带"命名/重命名"按钮，用户在**通知内直接输入**（Android 标准 RemoteInput）提交，完成设备入库或改名 + 云同步 + 胶囊反馈。这是用户决策 D2 的实现，也是 F4E 需实测的渲染风险点。

## 行为定义

1. F4B 完成后，`postBinding` 发出的胶囊带一个 Action 按钮：新设备 label=`命名设备`，已存在设备 label=`重命名设备`；点击在通知内弹出文本输入（RemoteInput hint `设备名称`，预填无），旁附 `忽略` 按钮（点击直接 cancel 胶囊）。
2. 提交流程（`FluidCloudActionReceiver`，`@AndroidEntryPoint`，manifest `exported="false"` + 自定义 action intent-filter）：
   - 从 `RemoteInput.getResultsFromIntent` 读输入文本（trim）；deviceId 从 intent extra 读。
   - 输入为空 → 仅 cancel 胶囊，不做任何数据变更。
   - 设备**不在库**（getById null）→ `DeviceRepository.saveNamedDevice(QrScanResult(content=qrContent, format=0, formatName="QR_CODE"), name)` 入库（isFavorite=true 等由该方法保证，与 F2 confirmNaming 同路径）。
   - 设备**已在库** → `DeviceRepository.updateCustomName(deviceId, name)`。
   - 成功后云同步：`DeviceSyncRepository.pushToCloud(userId, 全量设备列表)`（userId 取 SessionManager；列表从 DeviceDao 读当前库内数据；userId 为空则跳过推送，与 HomeViewModel.pushToCloud :268 行为一致）。
   - 胶囊反馈：`notifier.updateNamed(name, wasNewDevice)` → 文案"已绑定：{名}"，约 2s 后自动消失（F4A 已实现）。
   - Receiver 用 `goAsync()` + 自建 CoroutineScope 编排（RemoteInput 广播无网络等待，2s 反馈窗口在广播 10s 限制内）；全程 catch 异常不崩溃。
3. `忽略` 按钮：PendingIntent 到同一 Receiver 的另一个 action（或用 extra 区分），只 cancel。

## 范围边界

- 不改 HomeScreen / HomeViewModel / DeviceRepository / DeviceSyncRepository 签名（只调用）。
- RemoteInput 的 PendingIntent **必须 `FLAG_MUTABLE`**（系统回填输入需要），其余 PendingIntent 保持 IMMUTABLE。
- ColorOS 16 是否渲染 RemoteInput 控件未知 → 本模块只保证标准实现正确 + 编译单测过；渲染实测属 F4E，**若实测不支持，停下报告用户，不私自改跳 App 方案**。
- 不做输入长度限制/非法字符过滤（Repository 层 trim+ifBlank 兜底已够，与 F2 语义一致）。

## 任务清单

- [ ] 1. Manifest 追加 FluidCloudActionReceiver 注册（exported=false + intent-filter 自定义 action）
- [ ] 2. FluidCloudNotifier：postBinding 胶囊追加 RemoteInput Action（label 按新/旧设备区分）+ 忽略按钮 + device id/qrContent extras；PendingIntent FLAG_MUTABLE
- [ ] 3. FluidCloudActionReceiver：读输入 → 入库/改名 → 云同步 → updateNamed 反馈；空输入/异常安全
- [ ] 4. 可测纯逻辑抽函数并加单测（如"输入→动作类型"判定：空输入=仅取消、不在库=新增、在库=改名）
- [ ] 5. 编译通过 + 全量单测不红

## 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
```

真机联调属 F4E（需 F4C 挂接后才能触发胶囊）。

## 子 Agent 提示词（vibe coding 最小任务，自包含，原样复制使用）

```text
你是 WaterValve 项目（Android/Kotlin 2.0.21/Compose M3/Hilt/Room）的模块开发 Agent。项目根：D:\Reasonix\Reasonix_project\WaterValve，工作分支：feature/scan-sort（开工前确认：git branch --show-current）。

【任务】给流体云胶囊加"通知内直接输入命名/重命名"能力（Android 标准 RemoteInput）：胶囊展开带按钮，用户在通知里输入设备名提交 → 设备入库或改名 → 云同步 → 胶囊文案反馈后自动消失。

【已核实事实，直接采用不必重查】
- F4A 已就位：notification/FluidCloudNotifier.kt（@Singleton，NOTIFICATION_ID=2101、CHANNEL_ID="fluid_cloud_channel"，postBinding(deviceId, qrContent, displayName, isNewDevice): Boolean 内含 SDK>=36 守卫与 60s 超时，updateNamed(displayName, wasNewDevice) 更新文案+2s 后 cancel，cancel()）；notification/FluidCloudTexts.kt（文案纯函数）；SessionManager.fluidCloudEnabled（默认 true）。
- DeviceRepository（app/src/main/java/com/hgu/watervalve/data/repository/DeviceRepository.kt）：saveNamedDevice(result: QrScanResult, customName: String): DeviceSaveResult（:109，已存在→AlreadyExists，否则入库 isFavorite=true、名字空回退解析名）；updateCustomName(deviceId, customName)（:136）；getById(id)。设备 id=DeviceQr.idOf(qrContent)。
- 云同步：DeviceSyncRepository.pushToCloud(userId, devices)。HomeViewModel.pushToCloud（ui/home/HomeViewModel.kt:268 附近）行为：userId 为空跳过推送。Receiver 拿不到 ViewModel，注入 DeviceSyncRepository + DeviceRepository + SessionManager + DeviceDao（或经 Repository 暴露的读接口）自行取全量列表推送。
- QrScanResult(content, format, formatName) 构造：HomeViewModel.confirmNaming :141 有先例（format=0, formatName="QR_CODE"）。
- RemoteInput 的 PendingIntent 必须 FLAG_MUTABLE；Receiver 注册 exported="false"。

【实现要求】
1) AndroidManifest.xml 追加：<receiver android:name=".notification.FluidCloudActionReceiver" android:exported="false"><intent-filter><action android:name="com.hgu.watervalve.action.FLUID_CLOUD_RENAME"/><action android:name="com.hgu.watervalve.action.FLUID_CLOUD_DISMISS"/></intent-filter></receiver>。只追加不改既有内容。
2) FluidCloudNotifier.postBinding 胶囊追加两个 Action（SDK>=36 分支与普通通知分支都要带，或统一用 NotificationCompat.Action）：
   - 命名按钮：RemoteInput(key="extra_device_name").setLabel("设备名称").build()；label=isNewDevice?"命名设备":"重命名设备"；PendingIntent.getBroadcast(context, 2101, Intent(context, FluidCloudActionReceiver::class.java).setAction("com.hgu.watervalve.action.FLUID_CLOUD_RENAME").putExtra("extra_device_id", deviceId).putExtra("extra_qr_content", qrContent).putExtra("extra_is_new", isNewDevice), FLAG_MUTABLE or FLAG_UPDATE_CURRENT)。
   - 忽略按钮：同 Receiver action=FLUID_CLOUD_DISMISS，PendingIntent FLAG_IMMUTABLE，点击后 Receiver 只 cancel。按钮顺序：命名在前。
3) 新建 notification/FluidCloudActionReceiver.kt：@AndroidEntryPoint class FluidCloudActionReceiver : BroadcastReceiver()。注入 DeviceRepository、DeviceSyncRepository、SessionManager、DeviceDao（dao 注入参考 widget/ValveWidget.kt 的做法或经 Repository）。onReceive：action=DISMISS → notifier.cancel() 结束；action=RENAME → goAsync + CoroutineScope(Dispatchers.IO).launch：读 RemoteInput.getResultsFromIntent(intent)?.getCharSequence("extra_device_name")?.toString()?.trim()；空 → cancel 结束；否则按 extra_is_new 与 getById 分派：不在库 → saveNamedDevice(QrScanResult(content=extra_qr_content,0,"QR_CODE"), name)；在库 → updateCustomName(deviceId, name)；成功后 pushToCloud(userId, dao 当前全量列表)（userId 空跳过）；最后 notifier.updateNamed(name, wasNewDevice)（其内部 2s 后自动 cancel）；整个 launch 体 try/catch 全吞（log.w 记录），finally complete()。wasNewDevice 判定：入库路径 true，改名路径 false。
4) 把"输入文本+是否在库 → 动作类型"抽成纯函数（如 FluidCloudRenameAction.resolve(input: String?, exists: Boolean): 枚举 CANCEL_ONLY/CREATE/RENAME）放 notification/ 下，新增 FluidCloudRenameActionTest 单测：空/空白输入→CANCEL_ONLY；不在库→CREATE；在库→RENAME。

【白名单文件】notification/FluidCloudActionReceiver.kt（新增）、notification/FluidCloudNotifier.kt（追加按钮与 RemoteInput）、notification/FluidCloudRenameAction.kt（新增）、app/src/main/AndroidManifest.xml（仅追加 receiver）、app/src/test/java/com/hgu/watervalve/notification/FluidCloudRenameActionTest.kt（新增）。禁止改其他任何文件（含 HomeScreen/HomeViewModel/DeviceRepository/DeviceSyncRepository 签名）；发现必须改白名单外文件时停下报告，不要动手。禁止改 agent_memory/ 与 plan/。禁止 git push/merge/rebase。

【验证（必须真实执行并在报告贴输出摘要）】
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
全量单测必须全绿。

【行为自检清单（逐条核对实现）】RemoteInput PendingIntent 为 FLAG_MUTABLE；命名按钮文案按新/旧设备区分；空输入只取消不改数据；入库路径与 F2 confirmNaming 完全同参（format=0、"QR_CODE"）；改名走 updateCustomName；云推送 userId 空则跳过；Receiver 全程不崩（异常全 catch）；通知 id 仍 2101 单实例。

【完成后报告】改动文件与关键点、验证输出摘要、自检清单逐条结果、遗留风险。不要虚报，失败如实说。
```
