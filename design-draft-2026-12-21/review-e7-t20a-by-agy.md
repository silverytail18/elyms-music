# R-T20A 复核意见（E7 / T20A 生产装配与合成回归）

- **复核人**：agy（Gemini Neon Medium）
- **复核对象**：`a414ab9..91e078f`（集成提交 `2be20a8`、`a95e256`、`6c6f99e`、锁修复 `91e078f`；原主责 Codex）
- **CI 证据**：首轮 run `51169046999`（`a95e256`）因 `:playback:compileDebugUnitTestKotlin` 严格锁缺 `annotation-experimental:1.4.1` 失败；T20A-FIX（`91e078f`）后 run **`51171498916`**（`91e078f`）**completed success**
- **复核结论**：**通过（0 阻断项，4 项非阻断建议）**

> 说明：T20A 在既有模块边界内完成了启动入口、同代同实例宿主组合根、迷你条/播放页展开容器、历史重播生产接线、设置页预留接缝与合成端到端回归，且对两条自陈缺口（实名登录不可达、搜索沿用占位）与真机未验项如实披露、未夸大验收范围。第 21 项仅可关闭「访客/宿主生产调用点与合成回归」子集，实名登录与搜索 UI 须按本文第五节的文件级清单另行补单。

---

## 一、逐项核对结论

| 序号 | 核对项 | 结论 | 核心依据与定位 |
| --- | --- | --- | --- |
| 1 | 启动入口与安全门 | **通过** | `app/src/main/AndroidManifest.xml:13-35` 仅 `MainActivity` 为 `exported="true"` 且持 `MAIN/LAUNCHER`；`LoginActivity`（`exported="false"`、`excludeFromRecents="true"`、`singleTop`）与 `PlaybackService`（`exported="false"`、`foregroundServiceType="mediaPlayback"`）均不导出。`app/src/main/kotlin/my/elyms/music/LoginActivity.kt:34-79` 完整保留 `FLAG_SECURE`、`prepareLoginWebViewStart` 串行清理门与 `onDestroy` `teardownLoginWebView`，无网关时提示并退出，避免停留空白 WebView。 |
| 2 | 同代同实例贯通 | **通过** | `ElymsApplication.kt:28-179` 与 `PlaybackGeneration.kt:32-107` 实现按完整 `AccountScope` 隔离的代次容器与换代流程（撤旧界面 `visible.value = null` → 停旧引擎 `playback?.stop()` → 解绑/停服 → `ports.first { it == null }` + `yield()` 等待旧服务释放 → 异步 `previous.destroy()` 撤销断点并清理历史/设置/断点/密文缓存），与 `docs/t20-assembly.md` 声明逐条吻合。`MainActivity.kt:90-159` 中 `MiniPlayerBar`、`PlayerScreen`、歌词、队列与历史重播共用同一次服务回调创建的 `EnginePorts`（`EnginePlayerPort` / `EngineQueuePort` / `QueuePlayerHistoryReplayCommand`）；`EngineQueuePort.kt:18` 校验 `queue === engine.queue`。UI 均不直接写起播记录。进入设置时 `DisposableEffect` 释放界面绑定，正在播放的前台服务由 Media3 维持，清缓存保守 `BUSY` 口径未被削弱。 |
| 3a | 实名登录不可达（独立对码） | **核实属实** | 详见第五节。文档所述缺口准确，且实际代码在 `:data` 中还存在 `VaultStore` 仅有内存实现、`AccountVault`/`QrLoginMachine`/`LoginMachine`/`AccountCatalog`/`MusicuLyrics` 均为 `internal`、`:source` 缺少带授权 `Post` 与 `:rust-bridge` `SessionBridge` 生产装配等环节，必须由专门的实登装配单补齐，不属本单遗漏。 |
| 3b | 搜索占位（独立对码） | **核实属实** | 详见第五节。`:data` 的 `MusicuBrowse.search`（四类检索+分页）与 `MusicuBrowse.songs`（歌单/歌手/专辑）已就绪并通过 `BrowsePort` 暴露；`:ui` 中从未交付搜索页与 `SearchUiController`，仅在 `CatalogShellScreen.kt:226-229` 保留占位。T20A 简报限定不新写页面 UI，保持占位符合本单边界。 |
| 4 | 合成端到端测试真实性 | **通过** | `playback/src/test/kotlin/my/elyms/music/playback/AssemblyIntegrationTest.kt:22-142` 真实串联 `FakeQrLoginPort` → `CatalogUiController` → 真实 `QueueEngine` + 真实 `PlaybackEngine` + 真实 `EnginePlayerPort`/`EngineQueuePort`/`QueuePlayerHistoryReplayCommand`/`PlaybackHistory` + 替身 `Output`/`PlaybackSourcePort`/`FakeHistoryPort`。关键断言无注水：空队列隐藏迷你条（L77）、Ready 零记录（L85-87）、重复 `playing(true)` 去重（L88-101）、双控制器同屏同步与歌词/队列高亮（L91-100）、暂停态重播产生新 `entryId` 且 `output.play == true`（L104-114）、旧 token 回执无效（L115-117）、两次有效起播对应 2 条明细与 1 行 `playCount=2` 聚合（L118-125）、错代 `generation=4` 不可读（L129）、关闭后 `activeObserverCount() == 0`（L139）。`playback/build.gradle.kts:32` 仅 `testImplementation(project(":ui"))`，生产分层属实。 |
| 5 | `CatalogShellScreen` 改动 | **通过** | `ui/src/main/kotlin/my/elyms/music/ui/catalog/CatalogShellScreen.kt:64-66,159-161,286,410-411` 仅新增尾部可选默认参数（`onTrackClick`、`headerActions`、`recommendations`、`onRowClick`、`footer`），未改变任何既有必选参数或默认分支行为，既有 E3/E6 调用与单测完全兼容，未夹带页面重写。 |
| 6 | 设置接缝（T19F 对接） | **通过** | `MainActivity.kt:60-67,80-83,114` 与 `docs/t20-assembly.md:43` 声明的 `SettingsDestination` 参数顺序 `(settingsPort, accountPort, scope, versionName, versionCode, onBack)` 与协调者定稿（`E7-LOG.md:28`）逐字一致；版本字段取自 `BuildConfig`（`app/build.gradle.kts:21` 已开 `buildConfig = true`）；未传入 `settings` 时隐藏「设置」按钮，口径可直接执行。 |
| 7 | 依赖、严格锁与 T20A-FIX | **通过** | `gradle/libs.versions.toml:12` 仅新增 `activity-compose:1.8.2`（`ComponentActivity.setContent` 与 `BackHandler` 必需）；`app/build.gradle.kts:35-40` 引入的 Compose 依赖均已在 `:ui` 运行时存在，无外部依赖膨胀。`gradle/verification-metadata.xml`、`build.gradle.kts`、`settings.gradle.kts` 未改动，严格锁与校验和机制未放宽（`activity-compose:1.8.2` 与 `annotation-experimental:1.4.1` 原已在 `verification-metadata.xml` L16-20、L78-82 登记）。`91e078f`（路线 A）仅将 `playback/gradle.lockfile` 中 `annotation-experimental` 的 `debugUnitTestCompileClasspath` / `releaseUnitTestCompileClasspath` 由 `1.3.1` 对齐至 `:ui` 单测运行时已锁定的 `1.4.1`，生产与 `androidTest` 配置维持 `1.3.1`，正当且经 CI run `51171498916` 实证通过。 |
| 8 | 红线检查 | **通过** | `a414ab9..91e078f` 无凭据、Cookie、musickey、密钥、签名文件或音频媒体文件；`:rust-bridge`、`:source`、`:source-api`、`:data`、`:domain` 零改动；匿名取源与加密会话失败关闭口径保持不变。 |

---

## 二、阻断项

**无（0 项）。**

---

## 三、非阻断建议（后续迭代或实登补单时顺带加固）

1. **`PlaybackGeneration.metadata` 线程安全防御**（`app/src/main/kotlin/my/elyms/music/PlaybackGeneration.kt:57-61`）
   - 现状：当前所有读写（`EnginePorts.select`、`restoreTitles` 回主线程写入、`EnginePlayerPort`/`EngineQueuePort`/`PlaybackHistory.started` 均在主线程调用 `::info`）确实都在主线程，当前无并发竞争。
   - 建议：改为 `ConcurrentHashMap<Pair<Long, String>, PlayerTrackInfo>()`，避免后续在 IO 线程读取 `info()` 时引入隐蔽竞态。
2. **外部 MediaController 绑定下的 `disconnect()` 阻塞风险**（`app/src/main/kotlin/my/elyms/music/ElymsApplication.kt:129-137`）
   - 现状：`disconnect()` 在持有 `changes` 互斥锁时执行 `ports.first { it == null }`，依赖 `unbind()` + `stopService()` 触发 `PlaybackService.onDestroy()`。真机上若系统通知栏/锁屏/蓝牙作为外部 `MediaController` 仍绑定着 `MediaSessionService`，`onDestroy()` 可能不会立即回调，导致切号/退出在 `changes` 锁内长时间挂起。
   - 建议：K80 实登/切号验收时重点实测「播放中退出/切号」；实登补单时可评估在 `PlaybackService` 暴露显式释放当前代次引擎/会话的同步方法或为等待加超时兜底。
3. **`LoginActivity` 复用 WebView 容器的未来拆分**（`app/src/main/kotlin/my/elyms/music/LoginActivity.kt:35-61`）
   - 现状：当 `port != null` 时，`setContent { QrLoginScreen(...) }` 会替换掉此前 `setContentView(container)` 挂载的 `browser` 视图，`onDestroy` 再对已脱离父容器的 `browser` 执行 `teardownLoginWebView`。当前在仅有扫码页时安全无泄漏，但未来同时支持 OAuth WebView 与扫码切换时，应明确拆分两路模式，避免不必要的 WebView 创建或视图覆盖。
4. **`PublicCatalogHost` 非数值歌单键容错**（`app/src/main/kotlin/my/elyms/music/PublicCatalogHost.kt:41-42`）
   - 现状：`it.key.toLong()` 在 `try/catch` 内，若单条公开推荐返回非数字键会使整页落入 `Error`。属当前协议预期内的保守处理，后续如遇脏数据可按条过滤或保留字符串键。

---

## 四、第 21 项（OPEN-ISSUES #21）子项关闭判定表

| 子项 | 现状与证据 | 判定 | 说明 |
| --- | --- | --- | --- |
| 启动入口（`MainActivity` + Manifest） | `MainActivity.kt`、`AndroidManifest.xml:13-20` 已落码，CI `assembleDebug` 通过 | **可关闭（代码+CI 层）** | K80 装机冷启动手感归 T21 真机清单。 |
| `CatalogShellScreen` 生产调用点 | `MainActivity.kt:105-118` + `PublicCatalogHost.kt` 已接通访客公开推荐与歌单曲目 | **可关闭（访客公开目录子集）** | 个人歌单/我喜欢需待 3a 实登补单后才可达；搜索 Tab 需待 3b 补单。 |
| `EnginePlayerPort` / `EngineQueuePort` 生产调用点 | `PlaybackGeneration.kt:94-106`、`PlaybackService.kt:67-70`、`MainActivity.kt:120-159` 已同代同实例贯通 | **可关闭（装配+合成回归层）** | 实播加密流需额外打通 `:rust-bridge` `SessionBridge` 注入（见第五节 3a 附注）。 |
| `MiniPlayerBar` 与播放页展开容器 | `MainActivity.kt:129-159` 已落地 `PlayerExpandableContainer`，迷你条与 `PlayerScreen` 共用同一 `ports.player` | **可关闭（装配+状态层）** | 真机转场动效与高刷归 OPEN-ISSUES #23 / T21 清单。 |
| 历史重播生产接线（R-T18F 遗留） | `MainActivity.kt:90-97` → `EnginePorts.replay`（`QueuePlayerHistoryReplayCommand`）→ 同代 `QueueEngine` + `EnginePlayerPort`，`AssemblyIntegrationTest` 已验证 | **可关闭（代码+合成回归层）** | 真机重播出声归 OPEN-ISSUES #4 / T21 清单。 |
| 实名登录 / 切号 / 私库可达性 | `ElymsApplication.kt:41-48` 仅预留 `AccountServices` 接缝，无生产安装方 | **不可关闭（保持开启）** | 须按第五节 3a 补单后方可进入 K80 实登验收（OPEN-ISSUES #1/#3）。 |
| 搜索页生产可用 | `CatalogShellScreen.kt:226-229` 仍为占位 | **不可关闭（保持开启）** | 须按第五节 3b 补单交付搜索 UI 并接入壳。 |

---

## 五、3a / 3b 两项自陈缺口的独立核实与文件级补单范围

### 3a. 实名登录不可达（含私库、登录态歌词与登录态取源）

#### 代码实况核查
E2/E3 已在 `:data` 中交付了核心状态机、加密封存与协议模型，但全部为 `internal` 且缺少生产网络传输与持久化落盘层：
- **已有（均为 `:data` `internal`）**：
  - `data/.../account/AccountVault.kt`：代次管理、登录/刷新/退出事务与会话借用（`withSession`）；但 **`VaultStore` 仅有内存版 `MemoryStore`**，无磁盘持久化实现。
  - `data/.../account/Sealing.kt`：`AndroidKeys`（AndroidKeyStore AES-256-GCM）已实现。
  - `data/.../account/QrLoginMachine.kt`：已实现 `QrLoginPort` 状态机，但依赖 `QrGateway` 接口（**无生产实现**；`QrWire.kt` 已定义 `CreateQRCode`/`Login` 请求与 `wss://mu.y.qq.com:443/ws/handshake` MQTT 订阅参数）。
  - `data/.../account/LoginMachine.kt` & `LoginWebView.kt`：已实现 OAuth 状态机与 T04 九域白名单/清理门策略，但依赖 `AuthGateway` 接口（**无生产实现**）。
  - `data/.../account/CandidateVerifier.kt`：已实现候选账号验真逻辑，但依赖 `CandidateProbe` 接口（**无生产实现**）。
  - `data/.../catalog/AccountCatalog.kt` & `MusicuCatalog.kt:111-129`：已有 `AccountCatalog`、`PersonalGateway` 与 `internal fun musicCatalog(owner, authorized)`，仅缺账号侧提供的授权 `Post` 与 `CatalogOwner` 解析。
  - `data/.../lyrics/MusicuLyrics.kt:20`：已有可注入 `authorized: (AccountScope) -> Post` 的 `MusicuLyrics`，目前仅公开了匿名 `publicLyrics`。
  - `domain/.../Ports.kt:28`：`AccountPort` 仅有接口，**无对接 `AccountVault` 的生产实现**。
  - `source/.../PlaybackSources.kt:47-54`：仅公开匿名无参构造 `PlaybackSources()`，既未暴露接受授权 `Post` 的构造/工厂，其 `SessionBinder` 也仍为失败关闭占位（未注入 `:rust-bridge` 的 `RustSessionBridge`）。

#### 建议补单范围（文件级）
建议拆为 **「实登与授权传输装配单（后端）」**（可先以扫码一路为主线，OAuth WebView 网关按需并行或顺延）：

1. **`:data` 持久化、生产网关与公开工厂**：
   - 新增 `data/src/main/kotlin/my/elyms/music/data/account/FileVaultStore.kt`：实现 `VaultStore` 原子落盘（临时文件 fsync + 原子替换、损坏兜底），替代 `MemoryStore`。
   - 新增 `data/src/main/kotlin/my/elyms/music/data/account/HttpQrGateway.kt`：实现 `QrGateway`（`CreateQRCode` / `Login` HTTP 请求 + `wss://mu.y.qq.com:443/ws/handshake` 扫码状态推送通道 + `close()` 清理）。
   - 新增 `data/src/main/kotlin/my/elyms/music/data/account/MusicuCandidateProbe.kt`：实现 `CandidateProbe`（仅借用候选凭据请求 `liked` / `privateLists`，绝不回退活动会话）。
   - 新增 `data/src/main/kotlin/my/elyms/music/data/account/AuthorizedPost.kt`：基于 `AccountVault.withSession` 实现按代次校验的 `Post`（附带登录态 Cookie/鉴权头，代次失配即拒绝，严禁回退 `AnonymousPost`）。
   - 新增 `data/src/main/kotlin/my/elyms/music/data/account/VaultAccountPort.kt`：实现 `domain.AccountPort`（封装 `AccountVault.pointer()` 与 `logout(expected)`，提供 `CatalogOwner` 映射）。
   - 新增 `data/src/main/kotlin/my/elyms/music/data/account/AccountRuntime.kt`（公开装配入口）：对外暴露工厂方法，一次构造并返回 `AccountPort`、`() -> QrLoginPort`、实名 `MusicCatalog`、实名 `LyricsPort` 及按 `AccountScope` 生成授权 `PlaybackApi` / `Post` 的能力（保持底层凭据与 `AccountVault` 仍为 `internal`，不外泄给 `:app`）。
   - （若同步接通 OAuth 路径）新增 `data/src/main/kotlin/my/elyms/music/data/account/HttpAuthGateway.kt` 并在 `app/.../LoginActivity.kt` 补齐 `LoginMachine` + `LoginWebView` 绑定。
2. **`:source` 与 `:rust-bridge` 生产取源接线（与实播强相关）**：
   - 修改 `source/src/main/kotlin/my/elyms/music/source/PlaybackSources.kt` 与 `data/src/main/kotlin/my/elyms/music/data/protocol/PlaybackApi.kt`：提供接受同代授权 `Post` 及 `SessionBinder`（对接 `rust-bridge` `SessionBridge`）的生产工厂，同时保留无参匿名构造及加密失败关闭口径。
   - 修改 `rust-bridge/src/main/kotlin/my/elyms/music/rustbridge/SessionBridge.kt`（若可见性需要）：仅暴露最小受控工厂供 `:app` 组合根注入 `:source`，不越层暴露原始密钥材料。
3. **`:app` 组合根安装**：
   - 修改 `app/src/main/kotlin/my/elyms/music/ElymsApplication.kt`：在 `onCreate()` 调用 `installAccountServices(...)` 注入 `:data` 构造的 `AccountServices`（含同代 `PlaybackSources` + `RustSessionBridge`）。
4. **配套单测**：
   - 新增 `data/src/test/kotlin/my/elyms/music/data/account/FileVaultStoreTest.kt`、`VaultAccountPortTest.kt`、`HttpQrGatewayTest.kt`（MockWebServer / 合成帧验证持久化恢复、错代拒绝与注销销毁）。

---

### 3b. 搜索占位

#### 代码实况核查
- **后端已完备**：`data/src/main/kotlin/my/elyms/music/data/catalog/MusicuCatalog.kt:37-98` 已完整实现 `BrowsePort.search(query, category, page)`（四类 `SONG`/`SINGER`/`ALBUM`/`PLAYLIST`、已过 OPEN-ISSUES #2 实测）与 `BrowsePort.songs(collection, offset)`（支持歌单/歌手/专辑二级曲目列表与翻页），且已通过 `generation.catalog`（实现 `MusicCatalog : CatalogPort, BrowsePort`）注入到 `MusicHost`。
- **前端未交付**：`:ui` 中无搜索状态模型、无 `SearchUiController`、无 `SearchScreen`，仅 `CatalogShellScreen.kt:226-229` 有 `AppTab.Search -> PlaceholderTabPane(...)`。

#### 建议补单范围（文件级）
建议拆为 **「搜索页 UI 与宿主接线单（前端为主 + `:app` 最小接缝）」**：

1. **`:ui` 搜索模块（前端主责）**：
   - 新增 `ui/src/main/kotlin/my/elyms/music/ui/search/SearchUiState.kt`：定义搜索输入态、四类 Tab（单曲/歌手/专辑/歌单）、分页结果列表（加载/空/错/内容/加载更多）以及歌手/专辑/歌单二级曲目明细态。
   - 新增 `ui/src/main/kotlin/my/elyms/music/ui/search/SearchUiController.kt`：消费 `BrowsePort`（`search` + `songs`），处理输入去抖/主动提交、切类取消旧请求、分页游标推进与失败重试、单曲点击回调。
   - 新增 `ui/src/main/kotlin/my/elyms/music/ui/search/SearchScreen.kt`：Compose 搜索框、分类切换条、复用 `CatalogListPane` 展示结果与二级曲目明细，单曲点击触发 `onTrackClick: (CatalogRowItem) -> Unit`。
   - 新增 `ui/src/main/kotlin/my/elyms/music/ui/search/FakeBrowsePort.kt` 及单测 `ui/src/test/kotlin/my/elyms/music/ui/search/SearchUiControllerTest.kt`（覆盖四类搜索、翻页、空/错态、切类竞态取消、二级曲目加载）。
2. **`:ui` 壳插槽与 `:app` 接线**：
   - 修改 `ui/src/main/kotlin/my/elyms/music/ui/catalog/CatalogShellScreen.kt`：参照 `recommendations` 插槽方式，新增可选参数 `search: (@Composable () -> Unit)? = null`，在 `AppTab.Search` 处优先渲染 `search()`，默认回退既有 `PlaceholderTabPane`（保持向后兼容）。
   - 修改 `app/src/main/kotlin/my/elyms/music/MainActivity.kt`：在 `MusicHost` 传给 `CatalogShellScreen` 的参数中补传 `search = { SearchScreen(browsePort = generation.catalog, scope = generation.scope, onTrackClick = select) }`，使搜索结果选曲直接走现有同代 `EnginePorts.select(row)` 起播链。
