# E5 复核意见 R-FIX（agy 复核：W-FIX 前置修复 2 项；原主责 Codex）

- **复核对象**：
  - 修复 1（密文缓存换代竞态）：集成提交 `64df264`（worker 原提交 `0905e0d`）「修复播放换代时旧读流误删或回写密文缓存的竞态」（6 个文件，+350 / -61）
  - 修复 2（系统会话命令收口）：集成提交 `cb3a11b`（worker 原提交 `6b0c5cc`）「修复系统会话定位绕过播放引擎并收口准备命令」（3 个文件，+172 / -22）
  - 集成面对照：契约提交 `290c8ac`（W-CON，`PlayerPort` + `EnginePlayerPort`）与当前基线 `impl/e5-player-ui` tip `2a99f05`
- **构建证据**（按 `AGENTS.md` 规定本机不跑 Gradle，且本机无 `gh` CLI，CI 证据由协调者回读提供）：
  - `Android` 工作流 run `50961913441`（`cb3a11b`）：`verify` **success**
  - `Android` 工作流 run `50962133501`（`2a99f05`）：`verify` **success**
- **复核结论**：**通过**（阻断项 **0**；非阻断建议 **5** 项，其中 **1** 项为高优先建议——`SessionPlayer` 尚未在 `addListener`/`removeListener` 中同步过滤 `onAvailableCommandsChanged` 事件，建议在 T13 通知与系统会话真机接线前补齐）

> **关于变异验证口径的自主决策说明**：就重点核对项 2「临时反转判断验证至少 2 个测试转红」，因 `AGENTS.md` 明令「不在助手 VM / 服务器跑 Gradle」，且本机实查无 Android SDK（无 `ANDROID_HOME`、`local.properties` 及 Media3 依赖缓存，`:playback` 为 `com.android.library`），无法在本地执行 Gradle 单测；向协调者发出询问（`msg_e54ad50060c8`）后收到状态回执（`msg_ba816ae93608`，协调者已停止由本 worker 自主决定并留痕）。本意见采取**严守 `AGENTS.md` 不在本地跑 Gradle、不改实现代码**的口径，改以**逐行静态变异推演（覆盖 6 处关键判断反转）**写明精确执行路径与断言失败点，并如实标注「静态推演、未本地实跑」。

---

## 一、逐项核对清单

### 1. 修复 1 语义完备性（`64df264`）— 通过

| 核对子项 | 核对结果 | 代码定位与分析 |
|---|---|---|
| **ReadGeneration 换代完备性**（每次装载 / 回滚重装均换代） | **通过** | `PlaybackEngine.load()`（`PlaybackEngine.kt:219-226`）先调用 `generation?.detach()`，再创建 `ReadGeneration(++token)` 交 `output.load(next, ...)`；切档回滚路径 `PlaybackEngine.failed()`（L255-268）先调 `clearOutput()` 撤销候选代并停输出、再关闭候选 `active?.close()`、恢复 `active = old` 后调用 `load(checkNotNull(item), old, resumeAt)` 分配全新 `ReadGeneration`，旧会话复用但不复用旧代。 |
| **退场与会话销毁顺序**（先撤销旧代、等在途单块变换退出、停输出后再销毁会话） | **通过** | `ReadGeneration.detach()` 与 `transform()` 共享 `@Synchronized` 实例监视器（`DecryptingDataSource.kt:31-49`），主线程调用 `detach()` 会等待在途单块（≤64 KiB）变换退出并置 `@Volatile detached = true`。`PlaybackEngine.releaseSource()`（L329-342）先 `clearOutput()`（递增 `token` → `detach()` → `output.clear()`），若 `closed == true` 再先执行 `output.close()`（`ExoOutput.close()` 先 `player.release()` 后 `cache.close()`，`PlaybackService.kt:148-151`），最后才在 `finally` 中关闭 `active` 与 `rollback`。`PlaybackService.onDestroy()`（L65-71）顺序为 `onEngineChanged(null)` → `session.release()` → `scope.cancel()` → `engine.close()` → `super.onDestroy()`。 |
| **缓存互斥粒度与死锁/主线程阻塞分析** | **通过** | `synchronized(cache)`（`MediaCache` 实例锁）仅包住：跨版本 `keys` 遍历与 `remove`（`DecryptingDataSource.kt:68-74`）、`CacheDataSource` 创建与 `users++`（`MediaStreams.kt:101-109`）、`GenerationCache` 四个缓存入口（`MediaStreams.kt:54-76`）、变换失败后 `cache.remove(key)`（`DecryptingDataSource.kt:95-97`）、`releaseUser()`/`close()`（`MediaStreams.kt:129-140`）。网络 `open`/`read`（`MediaStreams.kt:111,119`、`DecryptingDataSource.kt:88`）与内存解密变换（L91）均在 `cache` 锁外。锁序严格单向：`cache -> SimpleCache`、`ReadGeneration -> BoundSession`（主线程 `releaseSource()` 释放 `ReadGeneration` 锁后才调 `active?.close()`，不并持双锁），无锁环路。<br>**「变换回调里再触发引擎命令」反例推演**：<br>① *同线程同步回调*（如测试桩在 `transform` 内直接调 `engine.stop()`）：JVM `synchronized` 可重入，不会自锁；`detach()` 置 `detached = true`，`transform` 返回后 `DecryptingDataSource.kt:99` 的 `generation.checkReadable()` 立即抛出 `StreamFailure(DECRYPTION)`，阻断 `block.copyInto` 并在 `finally` 清零明文块。<br>② *跨线程异步投递*（变换线程 post 到主线程）：无死锁，单块变换释放 `ReadGeneration` 锁后主线程完成 `detach()`。<br>③ *跨线程同步阻塞等待主线程*（如在 `transform` 内 `runBlocking(Main) { engine.stop() }`）：变换线程持 `ReadGeneration` 锁等主线程、主线程在 `detach()` 等 `ReadGeneration` 锁，会双向死锁；但生产实现为 `BoundSession -> RustSessionBridge` 纯内存 JNI 变换，绝不回调引擎或主线程，属既有 `BlockTransformer` 纯变换契约边界（详见非阻断建议 #4）。 |
| **全部 `cache.remove` / `commit` 调用点代次复核**（全仓 grep 核对） | **通过** | 全仓逐一核对全部写入/删除入口：<br>1. `DecryptingDataSource.kt:65,68-74`（`open()` 跨版本清理）：进锁前检查、进锁后检查、每次 `cache.remove(it)` 前均 `generation.checkReadable()`；<br>2. `DecryptingDataSource.kt:91-98`（`read()` 变换失败清理）：`transform()` 失败置 `failed = true` 后先 `runCatching { close() }` 关写入端（因 `readable == false` 不提交尾块/元数据），再进 `synchronized(cache)` 复核 `if (!generation.detached)` 才 `cache.remove(key)`；<br>3. `MediaStreams.kt:54-58`（`GenerationCache.startReadWriteNonBlocking`）：锁内 `generation.checkReadable()`；<br>4. `MediaStreams.kt:60-63`（`GenerationCache.startFile`）：锁内 `generation.checkReadable()`；<br>5. `MediaStreams.kt:65-70`（`GenerationCache.commitFile`）：锁内仅 `if (generation.readable)` 提交，否则仅 `file.delete()`；<br>6. `MediaStreams.kt:72-76`（`GenerationCache.applyContentMetadataMutations`）：锁内仅 `if (generation.readable)` 写元数据；<br>7. `MediaStreams.kt:90`（`MediaCache.remove`）：仅由上述 #1、#2 经锁与代次复核后调用。<br>`releaseHoleSpan` 刻意直通 `storage`，确保退场游标释放写入区间、不饿死新代缓存写入。 |
| **迟到 `open` / 迟到 `close` 写端处置与延迟释放** | **通过** | 迟到 `open` 在 `DecryptingDataSource.kt:65/69/71` 及 `MediaStreams.kt:96/102` 均因 `!readable` 立即抛 `StreamFailure(DECRYPTION)`，不能清同曲同档其他版本，也不能递增 `users` 或开文件；迟到 `close` 经 `GenerationCache.commitFile`（`MediaStreams.kt:67-68`）仅删除该游标未提交的临时文件 `file.delete()`、不删整键，并跳过元数据写入；`MediaCache` 以 `users` 引用计数延迟 `releaseStorage()` 至最后一个游标调用 `releaseUser()` 归还（`MediaStreams.kt:129-148`），避免 `player.release()` 返回后迟到关闭游标踩已释放的 `SimpleCache`/`SQLiteDatabase`。 |

### 2. 测试真实性核对（含四个指定场景）— 通过（含 1 项补测建议）

| 场景 | 对应测试 | 名副其实核对 |
|---|---|---|
| **读后停止** | `PlaybackEngineTest.stopBetweenUpstreamReadAndTransformPreservesHealthyCache`（`PlaybackEngineTest.kt:414-436`） | **名副其实**。在 `upstream.read` 回调中同步调用真实 `engine.stop()`（触发 `releaseSource() -> clearOutput() -> old.detach() -> source.close()`），随后返回 `DecryptingDataSource.read()` 进入 `generation.transform()`，验证抛 `StreamFailure`、输出缓冲保持 `42`、健康缓存键未被删除、`engine.failed(old.token)` 被拒。 |
| **变换失败收尾时重播** | `DecryptingDataSourceTest.replacementDuringFailedSinkCloseProtectsSameKey`（`DecryptingDataSourceTest.kt:122-135`） | **名副其实**。`failBlock = true` 触发真实变换失败进入收尾，在 `cache.beforeClose`（模拟关闭写入端期间跨代）撤销旧代并让第 2 代打开/提交同键，断言收尾复核 `!generation.detached` 后未误删新代同键（`keys == {key}`、`commits == [2L]`、`removals` 为空）。 |
| **跨版本重开** | `DecryptingDataSourceTest.staleReopenCannotPruneNewVersion`（`DecryptingDataSourceTest.kt:137-146`） | **名副其实**。旧代持版本 `"a"*64` 退场后新代提交 `"b"*64`，旧代再调 `stale.open(0, null)` 立即抛 `StreamFailure`，`removals` 为空且 `"b"*64` 完好。 |
| **切档回滚** | `PlaybackEngineTest.rollbackReusesSessionWithFreshGeneration`（`PlaybackEngineTest.kt:462-481`） | **基本达标但偏薄（见非阻断建议 #2）**。已断言切档时旧代 `old.detached == true`、候选失败后 `attempt.detached == true`、恢复 `original` 并分配新 `ReadGeneration`；但**未实际经 `DecryptingDataSource` 驱动一次「切档期旧代迟到读不破坏 `original` 会话」及「回滚后新代读流成功解密」**。 |
| **其他新增/增强测试** | `lateCloseAfterNextDoesNotOverwriteSameKeyOrFailNewEntry`（`PlaybackEngineTest.kt:438-460`）、`retiredSinkDiscardsOnlyItsUncommittedFileAndMetadata`（`DecryptingDataSourceTest.kt:148-172`）、`stopClosesSessionAndPlayReauthorizesAtSavedPosition`（`PlaybackEngineTest.kt:483-507`） | **名副其实**。分别锁住切歌后迟到 `close` 不提交旧代、退场 `GenerationCache` 仅删未提交临时文件且拒绝 `startFile`/元数据提交、以及 `stop()`/`close()` 中先清输出/先释播放器再关会话的顺序。 |

### 3. 协调者合并点核对（`PlaybackEngineTest.Player` 夹具）— 通过

- **位置**：`playback/src/test/kotlin/my/elyms/music/playback/PlaybackEngineTest.kt:33-57`（手工合并 `290c8ac` 与 `64df264` 冲突）。
- **逐项核查**：
  1. **包内可见性**：保留 `internal class Player : Output`，`EnginePlayerPortTest.kt:19` 跨文件复用正常。
  2. **`var durationMs: Long? = 80_000L`**：保留可空可变属性，满足 `EnginePlayerPortTest.errorsAreClassifiedAndClearedOnReplay`（`EnginePlayerPortTest.kt:136` 赋值 `output.durationMs = null` 并断言快照 `durationMs == null`），同时默认值 `80_000L` 满足 `PlaybackEngineTest` 全部定位钳制用例。
  3. **`lateinit var generation: ReadGeneration` + `val token get() = generation.token`**：逐一核查 `EnginePlayerPortTest.kt` 全部 4 处 `output.token` 读取（L87、L89、L128、L148）与 `PlaybackEngineTest.kt` 全部读取点，均在 `load()` 之后执行且无对 `token` 的外部写操作；`clear()` 中 `if (current != null) assertTrue(generation.detached)` 仅在已装载过源时访问 `generation`，空态调用不触发未初始化异常，还额外为 `EnginePlayerPortTest` 提供退场顺序守卫。
  4. **`var released = false` 与 `close()`**：仅在 `PlaybackEngineTest.stopClosesSessionAndPlayReauthorizesAtSavedPosition`（L492）验证释放顺序，对 `EnginePlayerPortTest` 无副作用。
- **结论**：合并结果完全兼容双边测试语义，无任何暗中改动的行为。

### 4. 修复 2 语义核对（`cb3a11b`，`SessionPlayer` / `SessionCommands`）— 通过（含 1 项高优先非阻断建议）

| 核对子项 | 核对结果 | 代码定位与分析 |
|---|---|---|
| **`seekBack` / `seekForward` 步长换算与引擎钳制/合并** | **通过** | `SessionPlayer.kt:45-50`：`seekBack()` 计算 `currentPosition - seekBackIncrement` 交 `engine.seekTo(...)`（负数由 `Seek.request` 钳制到 `0`；`currentPosition >= 0`、`step >= 0` 不存在 `Long.MIN_VALUE` 下溢）；`seekForward()` 带防上溢保护 `if (position > Long.MAX_VALUE - step) Long.MAX_VALUE else position + step`，交 `engine.seekTo(...)` 统一走 40 ms 合并、整曲/试听窗口 `[0, durationMs]` 钳制及切档期 `resumeAt` 同步。单测覆盖非对称步长（3500 / 8250 ms）、39/41 ms 合并边界、试听窗口 `[0, 30_000]` 边界及切档断点/回滚位置同步（`PlaybackEngineTest.kt:220-277`）。 |
| **`seekToDefaultPosition` 两种重载** | **通过** | `SessionPlayer.kt:52-55`：无参版固定 `engine.seekTo(0)`（试听 `ClippingMediaSource` 下即为试听窗口零点，无活动源时引擎直接忽略）；带索引版仅在 `mediaItemIndex == currentMediaItemIndex` 时调用无参版，非当前索引静默忽略、不透传底层播放器。单测覆盖 `0` 与 `1` 两种索引（`PlaybackEngineTest.kt:249-255`）。 |
| **`prepare()` 空操作与命令集 / 逐项查询一致性** | **通过**（静态查询完整；动态事件转发见非阻断建议 #1） | `SessionPlayer.kt:34` `prepare()` 为空操作 `Unit`，不触发取源也不直达底层 `player.prepare()`（`PlaybackEngineTest.kt:279-286`）。<br>**对照 `Player.Commands` 集合构造核对**：<br>- `hidden` = `{COMMAND_PREPARE(2), COMMAND_SEEK_TO_MEDIA_ITEM(10), COMMAND_CHANGE_MEDIA_ITEMS(20), COMMAND_SET_MEDIA_ITEM(31), COMMAND_SET_REPEAT_MODE(15), COMMAND_SET_SHUFFLE_MODE(14)}`<br>- `navigation` = `{COMMAND_SEEK_TO_NEXT(9), COMMAND_SEEK_TO_PREVIOUS(7)}`<br>- `hidden ∩ navigation = ∅`。`getAvailableCommands()` 构造 `super.getAvailableCommands().buildUpon()` 后先 `remove(hidden)` 再 `add(navigation)`，得到 `(S \ hidden) ∪ navigation`；`isCommandAvailable(c)` 计算 `c in navigation || (c !in hidden && super.isCommandAvailable(c))`，与 `getAvailableCommands().contains(c)` 严格数学等价，且避开了本地 JVM 构造 `SparseBooleanArray` 的限制（`PlaybackEngineTest.kt:288-310` 同时覆盖空闲态与可定位态）。 |
| **原有队列导航与动态定位能力未被误伤** | **通过** | `COMMAND_SEEK_TO_NEXT` / `COMMAND_SEEK_TO_PREVIOUS` 显式保留，`seekToNext*` / `seekToPrevious*` 均转 `engine.next()` / `engine.previous()`；`COMMAND_SEEK_BACK` / `COMMAND_SEEK_FORWARD` / `COMMAND_SEEK_TO_DEFAULT_POSITION` / `COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM` 不在 `hidden` 中，动态跟随底层 `ExoPlayer` 当前是否可定位；`seekTo(positionMs)` 与 `seekTo(mediaItemIndex, positionMs)`（限当前条目）继续走 `engine.seekTo(...)`。 |

### 5. 回归面核对（契约冻结与 `PlaybackService` 范围）— 通过

- **`:domain` / `docs/` / `EnginePlayerPort` / `EnginePlayerPortTest`**：`git diff 290c8ac..cb3a11b` 确认为 **0 行改动**，`PlayerPort` 冻结契约与 W-CON 测试完全未被触碰。
- **`:playback` 公开 API**：`64df264` 与 `cb3a11b` 新增/修改的全部类型与签名（`ReadGeneration`、`CipherCache`、`DecryptingDataSource`、`GenerationCache`、`MediaCache`、`Output`、`SessionCommands`、`SessionPlayer`、`ExoOutput`）均为 `internal` 或 `private`；`PlaybackEngine`、`PlaybackService`、`PlaybackOwner`、`CachePolicy`、`Phase`、`PreviewAction`、`PreviewEnd` 公开签名零变动。
- **`PlaybackService.kt` 改动范围**：跨两笔提交仅改动两处——`ExoOutput.controls()` 改为返回 `SessionPlayer(player, engine)`（L85），以及 `ExoOutput.load()` 改接 `ReadGeneration` 并传递给 `DecryptingDataSource`（L87-93）；未触碰 `onCreate`/`onGetSession`/`onDestroy` 其余逻辑，服务销毁时先释播放器后关会话的顺序调整收敛在 `PlaybackEngine.releaseSource()`/`close()` 内完成。

---

## 二、阻断项

**无（0 项）。**

---

## 三、变异验证记录（静态逐行推演，本机未跑 Gradle）

> **环境与口径声明**：严守 `AGENTS.md`（不在助手 VM / 服务器跑 Gradle），且本机无 Android SDK / Media3 依赖缓存，以下为对照源码与测试断言的**静态变异推演**（未本地执行 `./gradlew`，未改动 worktree 内任何实现或测试文件；未变异基线的 CI 绿灯证据见 run `50961913441` / `50962133501`）。

| 编号 | 假想变异（反转关键判断） | 预期转红测试 | 精确失败路径与预期断言失败点 |
|---|---|---|---|
| **M1** | `DecryptingDataSource.kt:96` 去掉代次复核：将 `if (!generation.detached) runCatching { cache.remove(key) }` 改为无条件 `runCatching { cache.remove(key) }` | `DecryptingDataSourceTest.replacementDuringFailedSinkCloseProtectsSameKey`（L122-135） | `failBlock = true` 使第 1 代 `transform()` 返回 `false`；`close()` 触发 `cache.beforeClose` 撤销第 1 代并由第 2 代提交同键 `key`；随后无条件执行 `cache.remove(key)` 删掉第 2 代刚提交的缓存。`assertEquals(setOf(key), cache.keys)`（L132）失败（实际为空集），`assertTrue(cache.removals.isEmpty())`（L134）失败（实际为 `[key]`）。 |
| **M2** | `PlaybackEngine.kt:333` 去掉 `clearOutput()` 中的 `generation?.detach()` | `PlaybackEngineTest.stopBetweenUpstreamReadAndTransformPreservesHealthyCache`（L414-436）、`lateCloseAfterNextDoesNotOverwriteSameKeyOrFailNewEntry`（L438-460）、`rollbackReusesSessionWithFreshGeneration`（L462-481）及多数含停播/切歌的引擎用例 | ① `Player.clear()`（L52）`assertTrue(generation.detached)` 直接转红；② 即便不看夹具断言，在「读后停止」用例中 `old.detached` 仍为 `false`，`old.transform()` 会调用已关闭的 `transformer` 抛异常并返回 `false`，接着通过 L96 `if (!old.detached)` 误删健康缓存 `key`，使 L433/L434 失败；③ 在「切歌后迟到关闭」用例中 `pending.close()` 见 `old.readable == true` 而错误提交旧代，使 `assertEquals(listOf(player.token), cache.commits)`（L456）失败（实际为 `[2L, 1L]`）。 |
| **M3** | `DecryptingDataSource.kt:65,69,71` 去掉 `open()` 中的 `generation.checkReadable()` | `DecryptingDataSourceTest.staleReopenCannotPruneNewVersion`（L137-146） | `stale.open(0, null)` 不抛 `StreamFailure`，进入 `synchronized(cache)` 后匹配前缀 `v1:9:SQ:` 并将新代 `"b"*64` 视作异版本删除，L142 `assertThrows(StreamFailure)` 失败，且 L143/L144 均失败。 |
| **M4** | `MediaStreams.kt:67,74` 去掉 `GenerationCache.commitFile` 与 `applyContentMetadataMutations` 的 `if (generation.readable)` | `DecryptingDataSourceTest.retiredSinkDiscardsOnlyItsUncommittedFileAndMetadata`（L148-172） | 退场代 `sink` 将两次写盘透传给代理 `storage` 且未删 `tail` 临时文件，L164 `assertFalse(tail.exists())` 与 L166 `assertEquals(listOf("applyContentMetadataMutations", "commitFile"), writes)`（实际含 4 条记录）转红。 |
| **M5** | `SessionPlayer.kt:45` 去掉 `seekBack()` 覆写（交由 `ForwardingPlayer` 直通底层），或 `SessionPlayer.kt:9` 从 `hidden` 移除 `COMMAND_PREPARE` | `PlaybackEngineTest.sessionRelativeSeeksUsePlayerStepsAndEngineCoalescing`（L220-237）；`sessionCommandSetAndIndividualQueriesAgreeForSeekableAndIdlePlayers`（L288-310） | 前者调用 `controls.seekBack()` 命中动态代理 `else -> error("unexpected player call: seekBack")`（L70）转红；后者 `advertised` 仍含 `COMMAND_PREPARE`，L304 `assertEquals` 转红。 |
| **M6**（揭示补测缺口） | **仅**去掉 `DecryptingDataSource.kt:40` `ReadGeneration.transform()` 顶部的 `checkReadable()`（保留 L96 `!generation.detached` 与 L99 `checkReadable()`） | **现有单测全部不转红** | 在 `stopBetweenUpstreamReadAndTransformPreservesHealthyCache` 中 `engine.stop()` 已先关闭 `source`，`transformer.transform` 抛 `IllegalStateException` 使 `transform()` 返回 `false`，随后 L96 拦住了删缓存；而在 `rollbackReusesSessionWithFreshGeneration` 中未实际驱动旧代 `DecryptingDataSource.read()`，故未验证「旧代迟到进入 `transform()` 不得调用或误关 `rollback` 复用会话」。已列为非阻断建议 #2。 |

---

## 四、非阻断建议（共 5 项）

1. **【高优先 — 建议在 T13 通知与系统会话真机接线前补齐】`SessionPlayer` 未覆写 `addListener`/`removeListener` 过滤 `onAvailableCommandsChanged`，Media3 运行时可能向控制器回传未过滤的原始命令集**：
   - **位置**：`playback/src/main/kotlin/my/elyms/music/playback/SessionPlayer.kt:24-33`。
   - **根因**：在 Media3 1.5.1 中，`ForwardingPlayer` 内置的 `ForwardingListener` 会将底层 `ExoPlayer` 触发的 `onAvailableCommandsChanged(availableCommands)` **原样透传**给 `MediaSessionImpl.PlayerListener`，而 `MediaSessionImpl.handleAvailablePlayerCommandsChanged()` 直接将该参数通过 `onAvailableCommandsChangedFromPlayer(seq, availableCommands)` 广播给已连接的 `MediaController`（含 T13 即将接入的系统通知控制器）。虽然 `SessionPlayer` 的服务端 `isCommandAvailable()` 与 `prepare()` 空操作仍能挡住非法 RPC 执行，但当 `ExoPlayer` 在加载/清空单曲引起命令变化时，外部控制器/通知栏可能**重新看到 `COMMAND_PREPARE` / `COMMAND_SEEK_TO_MEDIA_ITEM` / `COMMAND_SET_MEDIA_ITEM` 等隐藏命令，并丢失单曲播放器默认不含的 `COMMAND_SEEK_TO_NEXT` / `COMMAND_SEEK_TO_PREVIOUS` 按钮**。
   - **建议**：在 `SessionPlayer` 中覆写 `addListener` / `removeListener`（维护 `outer -> wrapper` 映射避免注销泄漏），包装 `onAvailableCommandsChanged` 用 `SessionCommands.adjust` 同步变换后再转发（或在 T13 装配 `MediaSession.Callback` 时配合处理），并补一组监听器事件过滤单测。
2. **【建议补测】为切档回滚场景补全真实 `DecryptingDataSource` 读流验证，覆盖 M6 缺口**：
   - **位置**：`playback/src/test/kotlin/my/elyms/music/playback/PlaybackEngineTest.kt:462-481`（`rollbackReusesSessionWithFreshGeneration`）。
   - **建议**：在 `switchQuality` 之后、回滚之前，用已撤销的 `old` 代驱动一次 `DecryptingDataSource(7, original, cache, old).open(0, null).read(...)`（在 `upstream.read` 之后进入 `transform`），断言：① 抛出 `StreamFailure(DECRYPTION)`；② `original` 的 `BlockTransformer` **未被调用也未被关闭**；③ 候选失败回滚后，用新代 `player.generation` 经 `DecryptingDataSource` 读取 `original` 能正常解密返回明文。这样 M6 变异也能被直接抓红。
3. **【防御性加固】`GenerationCache` 一并覆写阻塞版 `startReadWrite`，`MediaCache.wrap` 的 `ByteStream.close()` 增加幂等守卫**：
   - **位置**：`playback/src/main/kotlin/my/elyms/music/playback/MediaStreams.kt:54-58, 117-123`。
   - **说明**：当前 `CacheDataSource.Factory()` 默认 `flags = 0` 只调 `startReadWriteNonBlocking`，且 `MediaCache.wrap` 仅由自带 `closed` 标志的 `DecryptingDataSource` 调用，现网安全；但若后续调整缓存标志或复用 `MediaCache.wrap`，补上 `startReadWrite` 代次守卫与 `ByteStream` 局部 `closed` 标志（防止重复 `close()` 双减 `users` 导致提前 `releaseStorage()`）可彻底封死误用路径。
4. **【契约注记】明示 `BlockTransformer.transform()` 不得同步阻塞等待主线程**：
   - **位置**：`playback/src/main/kotlin/my/elyms/music/playback/DecryptingDataSource.kt:38-49`。
   - **说明**：`ReadGeneration.detach()` 在主线程执行并等待 `transform()` 释放监视器；建议在 `ReadGeneration` 或 `BlockTransformer` 注释中显式注明 `transform` 必须保持纯内存/非阻塞主线程，防止未来测试桩或新实现在 `transform` 内 `runBlocking(Main)` 触发双向死锁。
5. **【沿用 E4 留痕】`MediaCache.wrap` 检查 `directory.usableSpace` 前可先建目录，且 `SessionPlayer` 亦可对被隐藏的列表/模式写方法做空覆写**：
   - **位置**：`MediaStreams.kt:97`、`SessionPlayer.kt:34-43`。
   - **说明**：`directory.usableSpace` 仍依赖前置 `cache.keys` 触发 `SimpleCache` 建目录（同 R3 建议 #3）；另 `setMediaItem*`/`addMediaItem*`/`clearMediaItems`/`setRepeatMode`/`setShuffleModeEnabled` 当前依靠命令集与 `MediaSessionStub` 拦截，后续可按需补防御性空覆写以与 `prepare()` 对齐。
