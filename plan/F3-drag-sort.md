# F3 — 收藏设备自定义排序（长按拖拽）

> 状态：✅ 已完成（commit ea2781e，2026-08-29，主 Agent 验证通过：编译 + 84 单测全绿（含新增 DeviceDragSortTest 11 例），diff 逐项核对符合规格）
> 前置模块：无硬依赖（与 F1/F2 无功能耦合，但同仓库按 F1→F2→F3 串行执行；且建议在 F2 后做，因同文件 `HomeScreen.kt`/`HomeViewModel.kt`/`DeviceRepository.kt`）✅
> 允许改动文件：
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeScreen.kt`
> - `app/src/main/java/com/hgu/watervalve/ui/home/HomeViewModel.kt`
> - `app/src/main/java/com/hgu/watervalve/data/repository/DeviceRepository.kt`
> - `app/src/main/java/com/hgu/watervalve/data/local/db/DeviceDao.kt`（仅当批量更新需要新增 @Query/@Transaction 方法）
> - 新增：`app/src/main/java/com/hgu/watervalve/ui/home/DeviceDragSort.kt`（拖拽逻辑组件，可选）
> - 新增：`app/src/test/java/com/hgu/watervalve/` 下测试文件

## 目标与已确认决策

用户可对**已收藏的设备**进行自定义顺序排序，交互方式为**长按拖拽**（用户 2026-08-29 确认）。未收藏设备不参与拖拽，排在收藏设备之后。

## 现状关键事实（已核实，勿再重复探索）

1. **排序现状**：`DeviceDao.observeAll` SQL 固定 `ORDER BY isFavorite DESC, displayOrder ASC`——收藏设备天然置顶、组内按 displayOrder 升序。**拖拽只需重写收藏设备的 displayOrder，SQL 与 UI Flow 无需改动即可自动刷新**。
2. `Device` 实体已有 `displayOrder`（Int，越小越靠前）与 `isFavorite`；新增设备 `displayOrder = getMaxDisplayOrder() + 1`；`toggleFavorite` 不改 displayOrder。
3. 列表 UI：`HomeScreen.kt` 的 `LazyColumn` + `items(devices, key = { it.id })`，卡片 `DeviceCard`（414 行，现有 `clickable` 点击 + 收藏星标/重命名/删除操作）。
4. **云端同步**：`pushToCloud` 全量推送含 displayOrder，排序结果自动随现有机制上云，无需改 `sync_server/` 与 `DeviceSyncApiService`。
5. **桌面 Widget**（`widget/ValveWidget.kt`）读 `observeFavorites`（同样按 displayOrder 排序）——**无需改码自动受益**，验证时确认即可；本模块不改 `widget/` 下任何文件。
6. **数据库**：不新增字段、不升 Room 版本、不做 migration。
7. **测试基建**：JUnit4 + coroutines-test，无 mock 框架 → 重排逻辑提取为纯函数做单测。
8. Compose `LazyColumn` 无官方拖拽排序 API，**不引入新库**，用 `detectDragGesturesAfterLongPress` + `LazyListState` 手写（参考实现约 100~150 行）。

## 行为定义（验收标准）

1. **长按**任一收藏设备卡片进入拖拽状态（有视觉反馈：抬升阴影或轻微缩放）；普通单击仍是开阀跳转，不冲突。
2. 拖动时卡片跟随手指，其他收藏卡片实时让位；被拖卡片中心越过相邻卡片中点时交换位置。
3. 松手落位：收藏区按新顺序重写 `displayOrder`（0..n-1）持久化到 Room，并触发 `pushToCloud` 云同步。
4. 未收藏设备卡片长按**无响应**（不进入拖拽）。
5. 杀进程重启 App 后顺序保持（Room 持久化生效）。
6. 拖拽期间列表不随手势滚动（手势冲突已处理）；拖到列表边缘自动滚动为**可选增强，MVP 不做**（设备数量少，一屏可拖完，此限制写入代码注释即可）。
7. Widget 设备顺序与主页一致（自动读 DAO，改码为零）。

## 设计要点（推荐实现，子 Agent 可在等效前提下微调）

1. **纯函数重排**（可单测）：新建 `DeviceDragSort.kt` 或放 `DeviceRepository` 内：
   `fun applyDragReorder(ids: List<String>, fromIndex: Int, toIndex: Int): List<String>`——返回交换后的收藏设备 id 顺序。边界（越界/相同位置/空表）返回原表。
2. **Repository**：`suspend fun updateFavoriteOrder(orderedFavoriteIds: List<String>)`——按 0..n-1 重写收藏区 displayOrder。批量方式：给 `DeviceDao` 加一个 `@Transaction` 方法或 `@Query UPDATE` 循环均可，优先最小改动（现有 `update(device)` 循环 + Repository 层 `withContext(Dispatchers.IO)` 也可接受，设备量小）。
3. **拖拽状态管理**（HomeScreen 内或 DeviceDragSort.kt）：
   - `rememberLazyListState()`；`detectDragGesturesAfterLongPress` 绑定在收藏卡片的 `Modifier` 上（非收藏卡片不加拖拽 modifier）；
   - 记录 `draggingItemId` / 累计偏移；onDrag 中计算目标索引（用 `LazyListState.layoutInfo.visibleItemsInfo` 中心点比较），跨中点时调用 `applyDragReorder` 预览重排（本地 state 即时刷新，体验流畅）；
   - onDragEnd：把最终顺序交给 `viewModel.updateFavoriteOrder(orderedIds)` 落库；onDragCancel 同样处理；
   - 拖拽中通过 `userScrollEnabled = false` 或忽略滚动手势防止列表滚动冲突。
4. **ViewModel**：新增 `fun updateFavoriteOrder(orderedIds: List<String>)` → 调 Repository → `pushToCloud()`。
5. **仅收藏设备参与**：收藏区与非收藏区在同一个 LazyColumn（现有 SQL 已保证收藏在前）；拖拽只在收藏区索引范围内交换，不跨区。

## 范围边界（禁区）

- 不改 `Device` 实体、`AppDatabase` 版本、`observeAll`/`observeFavorites` 的 SQL、`sync_server/`、`widget/`、`QrScanScreen.kt`（F2 已完成，不再动）、Constants.kt、认证/WebView/Worker。
- 不引入拖拽/排序第三方库。
- DeviceCard 现有点击开阀、收藏、重命名、删除行为不得回退。
- 发现必须改白名单外的文件 → 停下报告主 Agent。

## 任务清单（子任务）

- [x] 1. 纯函数 `applyDragReorder` + `DeviceDragSortTest` 单测（上移/下移/跨多位/相同位置/越界/空表）
- [x] 2. Repository `updateFavoriteOrder`（DAO 批量方法 `updateFavoriteDisplayOrder`，SQL 限定 `isFavorite=1`）
- [x] 3. HomeViewModel 新增 `updateFavoriteOrder`（落库后 pushToCloud）
- [x] 4. HomeScreen 拖拽手势：仅收藏卡片可长按拖拽 + 视觉反馈（阴影/缩放/zIndex）+ 实时让位（本地预览+偏移补偿+布局一致性守卫）+ 手势冲突处理（拖拽中禁滚动）
- [x] 5. 松手落位持久化；非收藏卡片长按无响应；点击开阀行为不回退
- [x] 6. 编译通过 + 全量单测不红 + 新增单测绿

## 验证方式

```sh
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
```

人工验收：行为定义 1~7 逐条（重点：重启后顺序保持、未收藏不可拖、点击与长按不冲突、Widget 顺序跟随；云同步可两台设备或网页端核对）。

## 子 Agent 提示词（自包含，原样复制使用）

```text
你是 WaterValve 项目（Android/Kotlin 2.0.21/Compose M3/Room）的模块开发 Agent。项目根：D:\Reasonix\Reasonix_project\WaterValve，工作分支：feature/scan-sort（开工前确认：git branch --show-current）。

【任务】实现收藏设备的自定义排序：主页设备列表中，长按收藏设备卡片拖拽到目标位置，松手落位保存并云同步。未收藏设备不可拖拽，排在收藏设备之后。

【已核实的关键事实，直接采用不必重查】
- DeviceDao.observeAll SQL 固定 ORDER BY isFavorite DESC, displayOrder ASC：收藏天然置顶、组内按 displayOrder 升序 → 只需重写收藏设备的 displayOrder，列表 Flow 与 Widget（widget/ValveWidget.kt 读 observeFavorites）自动刷新，禁止改 SQL、禁止改 widget/。
- HomeScreen.kt 设备列表是 LazyColumn + items(devices, key={it.id})，卡片 DeviceCard 有 clickable（点击开阀）+ 收藏星标/重命名/删除；Device 有 displayOrder/isFavorite 字段，新增设备 displayOrder=max+1。
- HomeViewModel 已有 pushToCloud()（全量推送含 displayOrder，云同步自动覆盖，禁止改 sync_server/ 与 DeviceSyncApiService）。
- DeviceRepository 有 deviceDao 与 withContext(Dispatchers.IO) 惯例。
- 测试只有 JUnit4 + coroutines-test，无 mock 框架 → 重排逻辑必须提取为纯函数做单测。
- Room 不加字段不升版本不做 migration。禁止改 QrScanScreen.kt、Constants.kt、认证/WebView/Worker 代码。

【实现要求】
1) 纯函数 fun applyDragReorder(ids: List<String>, fromIndex: Int, toIndex: Int): List<String>（放新文件 ui/home/DeviceDragSort.kt 或 DeviceRepository 内，二选一）：越界/相同位置/空表返回原表；跨多位移动正确。
2) DeviceRepository 新增 suspend fun updateFavoriteOrder(orderedFavoriteIds: List<String>)：按 0..n-1 重写收藏区 displayOrder（DAO 可加批量方法或循环 update，最小改动优先），仅动收藏设备，非收藏 displayOrder 不动。
3) HomeViewModel 新增 fun updateFavoriteOrder(orderedIds: List<String>)：落库后调 pushToCloud()。
4) HomeScreen：用 detectDragGesturesAfterLongPress 实现长按拖拽，仅绑定在收藏卡片上（非收藏卡片无拖拽 modifier、长按无响应）；拖拽中卡片有视觉反馈（阴影/缩放）且列表不随手势滚动；用 LazyListState.layoutInfo.visibleItemsInfo 判断跨中点交换，本地即时重排预览；onDragEnd 把最终顺序交 viewModel.updateFavoriteOrder 落库；不破坏点击开阀/收藏/重命名/删除行为。边缘自动滚动为可选增强，不做则留一行注释说明限制。
5) 新增 app/src/test/java/com/hgu/watervalve/ui/home/DeviceDragSortTest.kt：上移/下移/跨多位/相同位置/越界/空表用例。

【白名单文件】ui/home/HomeScreen.kt、ui/home/HomeViewModel.kt、data/repository/DeviceRepository.kt、data/local/db/DeviceDao.kt（仅批量方法）、ui/home/DeviceDragSort.kt（新增）、app/src/test/ 下新增测试。禁止改其他任何文件；发现必须改白名单外文件时停下报告，不要动手。禁止改 agent_memory/ 与 plan/。禁止 git push/merge/rebase。

【验证（必须真实执行并在报告贴输出摘要）】
cd /d/Reasonix/Reasonix_project/WaterValve
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:compileDebugKotlin --console=plain
JAVA_HOME="C:/Users/ceiii/AppData/Roaming/.minecraft/runtime/java-runtime-delta" ./gradlew :app:testDebugUnitTest --console=plain
全量单测必须全绿。

【行为自检清单（逐条核对）】长按收藏卡片进入拖拽且有反馈；实时让位；松手落位保存；未收藏长按无响应；单击开阀不受影响；重启后顺序保持（代码路径可推断：displayOrder 已持久化）。

【完成后报告】改动文件与关键点、验证输出摘要、自检清单逐条结果、遗留风险。不要虚报，失败如实说。
```
