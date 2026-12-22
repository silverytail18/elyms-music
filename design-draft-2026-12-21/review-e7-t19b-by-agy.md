# E7 复核意见 R-T19B（agy 复核：W-T19B 设置后端契约与实现；原主责 Codex）

- **复核结论**：**通过**（0 阻断项，4 项非阻断建议；`domain/Settings.kt` 契约与 `docs/t19-settings-contract.md` 可冻结并交付下游 T19F 消费）
- **复核对象**：集成提交 `012c2af`（原 worker 提交 `95333bf`）「T19B 设置缓存上限按代次持久化，独占清理媒体缓存」，基线 `4787145`，共 10 个文件（+356 / -10 行）
- **核对文件范围**（全部落在原单简报 `/opt/orca-trial/brief-e7-codex-settings.md` 允许范围内，无越界改动）：
  - `domain/src/main/kotlin/my/elyms/music/domain/Settings.kt`（新增，26 行）
  - `data/src/main/kotlin/my/elyms/music/data/settings/SettingsStore.kt`（新增，101 行）
  - `data/src/test/kotlin/my/elyms/music/data/settings/SettingsStoreTest.kt`（新增，83 行，6 个 JVM 用例）
  - `playback/src/main/kotlin/my/elyms/music/playback/DecryptingDataSource.kt`（+3 / -2 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/MediaStreams.kt`（+18 / -2 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/PlaybackCache.kt`（新增，44 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/PlaybackService.kt`（+5 / -4 行）
  - `playback/src/test/kotlin/my/elyms/music/playback/CacheGateTest.kt`（新增，43 行，2 个 JVM 用例）
  - `app/src/main/kotlin/my/elyms/music/ElymsApplication.kt`（+8 / -2 行）
  - `docs/t19-settings-contract.md`（新增，25 行）
- **CI 证据**（依协调者补发回读结论，本机未跑 Gradle）：
  - GitHub Actions `verify` run **51158790333**（sha `a1565a8`，含 `012c2af`）：`completed success`。

---

## 一、阻断项

无（**0 项**）。

---

## 二、复核要点逐项回应

### 1. 契约口径 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 默认 2 GiB、上限 4 GiB 与 `CachePolicy` 一致 | 通过。`SettingsPort.DEFAULT_BYTES = 2L shl 30`（2,147,483,648）、`SettingsPort.MAX_BYTES = 4L shl 30`（4,294,967,296）；`CachePolicy.DEFAULT_BYTES` 与 `CachePolicy.MAX_BYTES` 直接引用 `SettingsPort` 常量，且 `CachePolicy.init` 为 `require(maxBytes in 1..MAX_BYTES)`，完全同源 | `domain/Settings.kt:22-25`、`playback/DecryptingDataSource.kt:10-16` |
| 越界显式失败、无静默钳制 | 通过。`SettingsPort.setCacheLimitBytes` 明确规定仅接受 `1..MAX_BYTES`，越界抛 `IllegalArgumentException`；`SettingsStore.setCacheLimitBytes` 首行即执行 `require(bytes in 1..SettingsPort.MAX_BYTES)`，不存在任何钳制逻辑 | `domain/Settings.kt:10-14`、`data/settings/SettingsStore.kt:48-49` |
| 契约不暴露文件路径、票据或敏感值 | 通过。`SettingsPort` 与 `CacheClearResult`（`CLEARED`/`BUSY`/`FAILED`）仅使用 `AccountScope`、`Long`、`Boolean` 与结果枚举，无 `File`/`Path`/目录/媒体键/Cookie/musickey/凭据字段 | `domain/Settings.kt:1-26` |

---

### 2. 持久化 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 按 `AccountScope` 代次分目录 | 通过。分区目录名采用 `SHA-256(owner.accountKey).hex + "-${owner.generation}"`（与 `HistoryStore` 同源哈希范式，不落原始 `accountKey`，免疫路径穿越），每代独立子目录 `folder/limit`，跨号/跨代读默认、写返回 `false`、清返回 `FAILED` | `data/settings/SettingsStore.kt:21-25, 30, 50, 72` |
| 原子写与损坏回默认 | 通过。定长 20 字节记录（Magic `0x45534554` + Version `1` + `Long` 上限 + 前 16 字节 CRC32）；写入走同目录 `limit.tmp` -> `fd.sync()` -> `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`，`finally` 清理临时文件，写失败返回 `false`；读取严格校验精确长度（`readFully` + `read() == -1`）、魔数、版本、CRC32 与 `1..MAX_BYTES` 范围，任意缺失/损坏/不可读统一回默认 2 GiB | `data/settings/SettingsStore.kt:28-68, 94-100` |
| 单测覆盖真实性 | 通过。`SettingsStoreTest` 共 6 个用例均以新建 `SettingsStore` 实例模拟重启重开，断言真实无注水：①`defaultsAndBothEndpointsSurviveReopen` 覆盖默认 2 GiB 及 `1L`（下端点）、`3 GiB`（中间值）、`4 GiB`（上端点）重开读回；②`invalidLimitsNeverReplacePriorValue` 覆盖 `-1L`/`0L`/`MAX+1`/`Long.MAX_VALUE` 抛 `IllegalArgumentException` 且不破坏旧值；③`damagedRecordsFallBackAndCanBeReplaced` 覆盖字节翻转、截断（7B）、尾随垃圾（21B）三种损坏回退默认及重写恢复；④`writeFailureIsExplicit` 覆盖落盘失败返回 `false`；⑤`wrongOrDestroyedScopeCannotClearOrReviveSettings` 覆盖换代/换号隔离与 `destroy()` 不可复活；⑥`clearPropagatesBusySuccessAndFailureWithoutResettingLimit` 覆盖清缓存结果透传、异常映射 `FAILED` 且不重置上限 | `data/settings/SettingsStoreTest.kt:19-82` |

---

### 3. 接线生效时机 — 通过

- **实现核对**：
  - `PlaybackOwner.cachePolicy` 改为 `CachePolicy(settings.cacheLimitBytes(playbackHistory.account))`（`PlaybackService.kt:39`）。
  - `PlaybackService.onCreate()` 仅通过 `owner.playbackCache.acquire { owner.cachePolicy }` 传入惰性策略 lambda（`PlaybackService.kt:58`），主线程启动服务时不读取设置文件、不开 `SimpleCache`。
  - `MediaCache.storage` 为 `lazy` 初始化（`MediaStreams.kt:88-91`），首次在加载线程真正使用 `SimpleCache` 时才执行 `val limit = policy().maxBytes` 并构造 `LeastRecentlyUsedCacheEvictor(limit)`。
- **文档一致性核对**：
  - `docs/t19-settings-contract.md:13` 如实声明：“播放服务在首次使用 SimpleCache 时由加载线程读取同代设置，构造策略和 LRU 淘汰器。保存后新建的策略使用新值。已开库的服务沿用原值，暂停、切曲、定位都不保证重新开库。”
  - `domain/Settings.kt:12` KDoc 同步声明：“后续新建缓存策略读取新值，不热改已经打开的缓存。”
  - 实现与文档完全一致，未暗示已开库热生效。

---

### 4. 清缓存安全 — 通过

- **独占互斥与 E4/E5 防线保全**：
  - `PlaybackEngine.kt` 零改动，`releaseSource()` 撤销 `ReadGeneration`、释放播放器与会话的 E4/E5 防线完好无损。
  - `DecryptingDataSource.kt` 仅修改 `CachePolicy` 常量引用，读代次与缓存锁逻辑未动。
  - `MediaStreams.kt` 保留 `GenerationCache`、`wrap()`、`releaseUser()`、`close()` 既有语义，仅在 `releaseStorage()` 完成 `storage.value.release()` 与 `database.close()` 后回调 `onReleased()`（即 `gate.release()`），确保即使 `player.release()` 返回后仍有 ExoPlayer Loader 尾部游标在关闭，目录占用计数在最后一个游标归还并释放底层 `SimpleCache` 与 SQLite 数据库前不会归零。
  - `PlaybackCache` + `CacheGate` 对整个服务持有缓存期间（含暂停、空闲及尾部游标未归还）统一返回 `BUSY`，不强停播放；清理期间若新服务启动，`gate.acquire()` 仅原子递增不阻塞主线程，而新服务首次开库经 `gate.open` 串行等待临时清理实例退出，杜绝并发开同一 `SimpleCache` 目录。
- **锁序无死锁核对**：
  - `SettingsStore.clearMediaCache` 锁序为 `SettingsStore -> CacheGate`；
  - `MediaCache.storage` 首次开库先执行 `policy().maxBytes`（拿并释放 `SettingsStore` 锁），再进入 `gate.open`（拿 `CacheGate` 锁），两锁不嵌套，无环路死锁风险。
- **无直删文件与 CLEARED / FAILED 口径落码**：
  - `PlaybackCache.clear()` 在无占用时通过同一 `CacheGate` 打开临时 `MediaCache`，调用 `clearExclusive()`（`MediaStreams.kt:94-102`）：`cache.checkInitialization()` -> `cache.keys.toList().forEach { cache.removeResource(it) }` -> `check(cache.cacheSpace == 0L)` -> `Files.walk(directory.toPath())` 确认无 `.exo` 文件残留，随后 `.use` 正常释放 `SimpleCache` 与数据库。
  - 不存在直删目录或绕过代次检查的路径；原本为空的目录经初始化后无键、空间为 0 且无 `.exo` 返回 `CLEARED`；初始化失败、删除异常或残留 `.exo`/非零空间均触发异常并由 `CacheGate.clear` 收口为 `FAILED`。
- **单测核对**：`CacheGateTest` 2 个用例分别验证多占用（旧 Loader + 新服务）须全部归还后才允许清理、异常映射 `FAILED`、以及清理期间新服务登记后必须等清理释放才能进入 `open`。

---

### 5. 装配根改动 — 通过

- `app/src/main/kotlin/my/elyms/music/ElymsApplication.kt`（+8 / -2 行）仅做以下最小改动并在提交说明中单列：
  1. 将原先写在 `playbackHistory` 内部的 `AccountScope("guest", 0)` 提升为类内复用字段 `private val guest = AccountScope("guest", 0)`；
  2. 将 `override val cipherDirectory` 替换为同路径 `override val playbackCache by lazy { PlaybackCache(this, cacheDir.resolve("guest/cipher")) }`；
  3. 新增 `override val settings: SettingsPort by lazy { SettingsStore(filesDir.resolve("guest/settings"), guest, playbackCache::clear) }`。
- 未改动 `playbackQueue`、`playbackSources`、`positions`、`playbackHistory`、`onCreate`、`onEngineChanged` 或任何导航/UI 装配语义。

---

### 6. 红线 — 通过

- **敏感内容扫描**：`git diff 4787145..012c2af` 仅含上述 10 个源码/测试/文档文件，无任何凭据、Cookie、musickey、密钥、签名文件或音频/媒体文件。
- **分层依赖**：未修改任何 `build.gradle.kts`、`gradle/libs.versions.toml`、`gradle/verification-metadata.xml` 或 `:ui` 文件；`domain/build.gradle.kts` 仅含 `testImplementation(libs.junit)`，`domain/Settings.kt` 零外部导入，`:domain` 无反向依赖。
- **既有测试无放宽**：`git show --name-status 012c2af` 确认零既有测试文件被修改（仅新增 `SettingsStoreTest.kt` 与 `CacheGateTest.kt`）。

---

### 7. 文档 — 通过

- `docs/t19-settings-contract.md` 清晰写明了 T19F 的全部消费入口：
  - 设置与清缓存入口：`SettingsPort`（`cacheLimitBytes` / `setCacheLimitBytes` / `clearMediaCache`）+ 当前 `AccountScope`，明确 IO 线程调用、返回前核对代次、不接触路径与授权材料；
  - 账号区入口：复用既有 `AccountPort`（`current()`、`logout(expected)`），与 `domain/Ports.kt:28-31` 签名一致，明确访客不代表已登录，并清晰界定 P5 退出确认流程与未来实名装配的 `SettingsStore.destroy()` 职责。
- 文档中的数值范围（1 至 4,294,967,296 字节，二进制 1 GiB）、返回值语义、首次开库生效时机与保守清理安全条件均与代码实现逐条一致。

---

## 三、非阻断建议（不阻塞合入与 T19F 开工，可后续顺手完善）

1. **`MediaStreams.kt:157-164` `releaseStorage()` 将 `onReleased()` 放入外层 `finally`**：当前 `onReleased()` 位于 `try/finally` 之后，若极端情况下 `storage.value.release()` 或 `database.close()` 抛异常，将导致 `CacheGate.owners` 漏减、该代后续清理永久返回 `BUSY`。改为外层 `finally { onReleased() }` 可彻底兜底。
2. **`PlaybackCache.kt:18-21` 空目录未建时可考虑跳过建目录**：当前缓存目录尚不存在时，`clearExclusive()` 会经 `SimpleCache` 初始化先创建空目录与 `uid` 文件再返回 `CLEARED`（行为正确且符合口径）；后续若希望完全不落空目录，可在 `gate.clear` 持锁后对 `!directory.exists()` 走快路径返回 `CLEARED`。
3. **`SettingsStore.kt:49-50` 错代/销毁状态下的参数校验顺序可在契约中顺手备注**：实现先校验 `bytes in 1..MAX_BYTES`（越界抛异常）再判断 `destroyed || scope != owner`（返回 `false`），语义严格合理，后续修订文档时可补一句“越界校验先于代次检查”。
4. **`SettingsStoreTest.kt` 可顺手补齐读路径剩余损坏分支**：当前已覆盖 CRC 翻转、截断与尾随字节，后续可补 1 组“魔数/版本错误”及“CRC 合法但落盘数值越界（如 `0` 或 `MAX+1`）”的读回默认用例。
