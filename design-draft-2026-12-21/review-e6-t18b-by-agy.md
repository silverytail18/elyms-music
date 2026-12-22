# E6 复核意见 R-T18B（agy 复核：W-T18B 历史后端补口——HistoryPort 契约 + 起播记录链 + 存储；原主责 Codex）

- **复核结论**：**通过（代码/契约/测试 0 阻断项，4 项非阻断建议；`domain/History.kt` 契约可冻结并交付下游 T18-F 消费；最终合并须补录 `6eac6d0` 的 GitHub Actions `verify` 通过运行号）**
- **复核对象**：集成提交 `6eac6d0`（Worker 原提交 `9942103`）「实现 T18 按实际起播记录的本地历史、按歌聚合与账号代次隔离，补齐契约和测试」，位于分支 `impl/e6-lyrics-queue`，共 8 个文件（+853 / -3 行）
- **核对文件范围**（仅含简报允许范围，无越界改动）：
  - `domain/src/main/kotlin/my/elyms/music/domain/History.kt`（新增，75 行）
  - `data/src/main/kotlin/my/elyms/music/data/history/HistoryStore.kt`（新增，241 行）
  - `data/src/test/kotlin/my/elyms/music/data/history/HistoryStoreTest.kt`（新增，139 行，9 个 JVM 用例）
  - `playback/src/main/kotlin/my/elyms/music/playback/PlaybackEngine.kt`（+70 / -2 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/PlaybackService.kt`（+3 / -1 行）
  - `playback/src/test/kotlin/my/elyms/music/playback/PlaybackHistoryTest.kt`（新增，262 行，8 个 JVM 用例）
  - `app/src/main/kotlin/my/elyms/music/ElymsApplication.kt`（+7 行）
  - `docs/t18-history-contract.md`（新增，56 行）
- **构建证据状态**（依 `AGENTS.md` 规定本机未运行 Gradle，且无 `gh` CLI）：
  - 本次派发消息未随附集成提交 `6eac6d0` 的 GitHub Actions 运行号；已通过 Orca 向协调者询问（`msg_cf0afc219722`），协调者当前已停止未回复（`msg_d3e684d1704e`）。故本意见**不臆填运行号**，以「代码与测试全量静态/路径核对通过，待协调者补录 `6eac6d0` 对应 Actions `verify` success 运行号后正式签收」上报。

---

## 一、阻断项

无（**0 项**）。

---

## 二、必查项逐条核对

### 1. 契约合规 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 新建 `History.kt` 且未动 `Ports.kt` | 通过。`git show --name-status 6eac6d0` 确认 `domain/History.kt` 为新增文件，`Ports.kt`、`Queue.kt`、`Player.kt` 及 `:ui` 均零改动 | `domain/src/main/kotlin/my/elyms/music/domain/History.kt` |
| `HistoryEntry` 字段与 P9 口径一致 | 通过。含 `entryId: UUID = UUID.randomUUID()`（独立于入队 UUID）、`trackId > 0`、`mediaId`（`[A-Za-z0-9_-]{1,128}`，与 `QueueItem` 同源正则）、`title`（非空）、可选 `artist`/`album`/`coverKey`（`coverKey` 与 `PlayerTrackInfo` 同源正则）、`playedAtMs >= 0`（起播回执时取注入 `now`，默认 `System.currentTimeMillis()`）、展示文本上限 `MAX_TEXT = 1024` UTF-16 码元；`scope` 照 `Library<T>` 放在 `HistorySnapshot(scope, entries)` 外层 | `History.kt:10-33, 44-47`、`Ports.kt:26`、`Player.kt:14-21`、`Queue.kt:12-19` |
| `:domain` 零反向依赖与零敏感类型 | 通过。`domain/build.gradle.kts` 仅含 `testImplementation(libs.junit)`；`History.kt` 仅 `import java.util.UUID`，无 URL/vkey/ekey/Cookie/musickey/音频字节；`HistoryEntry.toString()` 固定 `"HistoryEntry(redacted)"`，`HistorySnapshot.toString()` 仅输出 `size` 不泄漏 `accountKey` | `domain/build.gradle.kts:23-25`、`History.kt:1-3, 26, 53`、`HistoryStoreTest.kt:129-138` |

---

### 2. 记录时机（最关键）— 通过

#### 引擎接线与状态机核对
- **唯一记点**：`PlaybackService.kt:136` 既有 `ExoOutput.onIsPlayingChanged(isPlaying)` 直达 `PlaybackEngine.playing(id, playing)`（未新建第二套状态机）。`PlaybackEngine.kt:307-316` 先复用 `!accepts(id) || active == null` 守卫（校验未关闭、当前 `token`、`item == queue.current()`、存在活动源），仅当 `playing && intent` 进入 `Phase.Playing` 且 `!historyRecorded && availability is Availability.Full` 时置位 `historyRecorded = true` 并调用 `history?.started(it, now)`。
- **排除项**：
  - `Preview`：`availability` 为 `Availability.Preview`，`is Availability.Full` 为 `false`，即使进入 `Phase.Playing`、自然结束或自动前进均绝不入史。
  - `Blocked / Rejected / Error`：`Rejected` 进入 `failed()` 后释放源并置 `Phase.Error`，`active == null` 且 `token` 递增；`Preparing / Buffering / Ready` 及无播放意图（冷启动恢复队列尚未 `play()`）均不触发记录。
- **去重与重装边界**（与 `History.kt:59-61` KDoc 及 `docs/t18-history-contract.md:25` 完全一致）：
  - `historyRecorded` **仅在 `select()`（`PlaybackEngine.kt:202`）重置**。
  - `pause()` / `play()`（同项恢复）、`seekTo()`、`buffering()`/`ready()`/`playing()` 反复抖动、`switchQuality()` 切档重装及失败回滚（均走 `load()` 而非 `select()`）全部沿用已置位标记，不重复记。
  - 切走再回来（`next`/`previous`）、单曲循环（`RepeatMode.ONE` 自然结束触发 `select(next, restart = true)`）、`stop()` 或终态（`Ended`/`Error`）后再次 `play()` 重新 `select()`，均重置标记并在再次实际起播时记新条目。

#### `PlaybackHistoryTest.kt` 用例逐条核对（共 8 条）

| 目标场景 | 对应测试用例与行号 | 真实断言核对 | 结论 |
|---|---|---|---|
| 短曲整曲起播（无 15s 门槛 + 时间/元数据快照 + 结束/关闭不丢写） | `fullStartCapturesTimeAndMetadataEvenWhenShortSongEndsBeforeWrite`（L64-80） | `ready()` 后断言 `entries.isEmpty()`；`playing(true)` 后立即改 `now = 999L`、`ended()`、`close()` 再跑 IO，断言仅 1 条、独立 `entryId`、时间戳为起播瞬间 `123` 且完整携带 `title/artist/album/coverKey` | 充分覆盖 |
| 试听 / 拒播 / 加载解码失败绝不入史 | `previewRejectionAndFailedLoadDoNotRecord`（L82-108） | 依次跑 `Preview`（断言达到 `Phase.Playing` 并 `ended`）、`Rejected(Refusal.REGION)`（断言 `Phase.Error` + 杂散 `playing`）、`failed(DECODE)`（+ 杂散 `playing`），断言 `attempts == 0` | 充分覆盖 |
| 准备 / 缓冲 / 无意图 / 暂停恢复 / seek / 输出抖动只记 1 次 | `preparationBufferingPauseSeekAndOutputFlapsShareOneStart`（L110-139） | 门控验证 `Preparing -> Buffering`，无 `intent` 调 `playing(true)` 断言空，起播后经历 `pause -> play -> playing`、`seekTo(900)`（断言 `player.seeks`）、3 轮 `playing(false)->buffering->ready->playing(true)`，断言 `attempts == 1` | 充分覆盖 |
| 装载抖动（未起播的反复重载不吞首播） | `repeatedPreparationWithoutOutputDoesNotConsumeTheFirstStart`（L141-164） | 3 轮 `play -> Preparing -> Buffering -> stop -> 过期 playing` 断言 `attempts == 0`；随后真实起播再经一次 `buffering -> playing` 断言 `attempts == 1` | 充分覆盖 |
| 切歌重播 / 单曲循环 / 过期回执 / 元数据失配降级 | `navigationAndRepeatOneRearmEvenForSameQueueIdAndIgnoreLateCallbacks`（L166-192） | `first` 起播 -> `next` 后重放旧 `token` 断言被忽略 -> `second` 起播（元数据为 `first` 故意失配，断言退回 `title="second"`、`coverKey=null`）-> `previous` 回 `first` -> `RepeatMode.ONE` 自然结束重播，断言轨迹 `[1, 2, 1, 1]` 且 4 个 `entryId` 互异 | 充分覆盖 |
| 加密整曲 + 切档失败回滚 + 切档成功不重复记 | `encryptedFullAndQualityRollbackDoNotDoubleCount`（L194-222） | `PreparedPlayback.Encrypted(Availability.Full)` 起播 -> `switchQuality(HQ)` 失败回滚 -> 再次 `playing` -> 再次 `switchQuality(HQ)` 成功 -> `playing`，全程断言 `attempts == 1` | 充分覆盖 |
| 异步清空与待写记录竞态 | `clearDiscardsPendingWritesButAllowsLaterStarts`（L224-240） | `playing(true)` 投递写入但尚未调度 IO 前调 `history.clear(account)`，随后 `runCurrent()` 断言旧写入被 `epoch` 拦截（`attempts == 0`）；切下一首起播后正常写入 `trackId == 2` | 充分覆盖 |
| 存储抛异常隔离播放 | `throwingStoreDoesNotBreakPlaybackOrCancelNextWrite`（L242-261） | 见必查项 3 | 充分覆盖 |

> 缺口评估：核心必查场景全部具备真实断言，无阻断缺口；`PreviewAction.ADVANCE` 试听后自动切入整曲、已起播后 `stop()/Error -> play()` 重装、以及 `trackInfo` 抛异常降级 3 项未单列用例，列为非阻断建议。

---

### 3. 记录失败隔离 — 通过

- **实现隔离点**（`PlaybackEngine.kt:69-95`）：
  1. 引擎线程 `started()` 同步阶段包有外层 `try / catch (_: Exception)`，内部 `trackInfo(item)` 另有独立 `try / catch`（异常退回 `null` 并以 `item.mediaId` 兜底标题），避免元数据回调或时钟/投递故障抛回 `PlaybackEngine.playing`。
  2. 异步 `writes.launch` 协程体内完整包裹 `try / catch (_: Exception)`，既屏蔽 `port.record` 抛出受检/非受检异常，又防止子协程异常取消 `writes` 父 `Job` 导致后续起播全部失效；且未打印原始异常/私有信息。
- **测试真实性**（`PlaybackHistoryTest.kt:27-33, 242-261`）：
  - 失败注入点位于 fake `HistoryPort.record`（`if (fail) throw IOException()`，真实递增 `attempts`）。
  - 断言链真实：调用 `engine.playing(token, true)` 后同步断言 `attempts == 0`（证明不阻塞引擎线程）-> `runCurrent()` 后断言 `attempts == 1`（证明异常路径确实执行）-> 断言 `engine.phase == Phase.Playing` 且 `engine.error == null`（证明引擎状态未受影响）-> 切至 `second` 恢复 `fail = false` 后断言 `attempts == 2`、`entries.single().trackId == 2L`、`engine.phase == Phase.Playing`（证明后续记录链未被破坏）。
  - `HistoryStoreTest.failedWriteKeepsPreviousFileAndDoesNotPublish`（L116-127）另从存储层证明底层写盘失败返回 `false`、旧文件完好且不推送错误帧。

---

### 4. 存储（`HistoryStore`）— 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 沿用 `QueueStore` 原子写模式 | 通过。大端 12 字节头（Magic `0x45484D31` / Version `1` / 负载 CRC32）+ 负载 `writeUTF` + 同目录临时文件 `$partition.tmp` + `flush()` + `stream.fd.sync()` + `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` + `finally` 清理临时文件；`AndroidManifest.xml:10` 已关闭 `allowBackup="false"`，与文档一致 | `HistoryStore.kt:134-226`、`QueueStore.kt:95-115`、`AndroidManifest.xml:10` |
| 上限 1,000 条/代与最旧淘汰 | 通过。`MAX_ENTRIES = 1000`，`record()` 以 `indexOfFirst { it.playedAtMs <= entry.playedAtMs }` 降序插入（同毫秒后写在前）后 `take(limit)` 淘汰尾部（最旧时间、同毫秒先写先淘汰）；整文件上限 `MAX_BYTES = 10 MiB`（推算 1,000 条全最大长度条目约 9.52 MB < 10 MiB，与文档容量论证吻合）；测试 `capacityDropsOldestTimeAndCountsOnlyRetainedRows`（`limit = 2`）验证淘汰与计数 | `HistoryStore.kt:26, 48-51, 134-135`、`HistoryStoreTest.kt:28-34`、`docs/t18-history-contract.md:40` |
| 损坏文件恢复口径 | 通过。缺失 / 超 10 MiB / 魔数或版本错 / 截断 / CRC 校验错 / 分区标识不匹配 / 条数越界 / 尾随垃圾 / 重复 UUID / 非降序时间戳 / 字段非法统一读空，下次成功 `record()` 重建完整文件；底层非 `NoSuchFileException` 的 IO 读取故障返回 `null`，`snapshot()` 对展示侧返空、`record()` 拒绝覆盖旧文件。`badChecksumTruncationAndUnknownVersionRecoverOnNextRecord` 与 `copiedPartitionIsRejectedEvenWithValidChecksum` 均已验证 | `HistoryStore.kt:40-46, 145-184`、`HistoryStoreTest.kt:36-50, 84-94` |
| 清空与并发写入竞态确定性 | 通过。两层确定性保障：①`HistoryStore` 内 `record`/`clear`/`destroy` 共用 `synchronized(lock)` 串行化文件 IO；②`PlaybackHistory` 对异步起播写入与 UI `clear()` 共用 `synchronized(writeLock)` + `@Volatile epoch` 令牌，成功清空使此前已投递但未落盘的写入失效（锁序恒为 `writeLock -> HistoryStore.lock`，且通知在 `HistoryStore.lock` 外派发，无环路死锁）。`clearDeletesImageAndOrphanTempAndAllowsFreshWrites` 与 `clearDiscardsPendingWritesButAllowsLaterStarts` 已覆盖 | `HistoryStore.kt:44-68`、`PlaybackEngine.kt:59-91`、`HistoryStoreTest.kt:52-63`、`PlaybackHistoryTest.kt:224-240` |

---

### 5. 代次隔离与装配路径 — 通过

- **分区隔离**：文件命名采用 `SHA-256(accountKey).hex + "-" + generation`（不落原始 `accountKey`，免疫路径穿越），并在 CRC 保护的负载头部重复写入和校验该分区标识；跨账号或跨代次请求读空、写/清返回 `false`。`HistoryStoreTest.partitionsIsolateBothAccountAndGenerationAndRevokeLateWrites` 与 `copiedPartitionIsRejectedEvenWithValidChecksum` 完整验证。
- **与 `AccountVault`（`LogoutLoss.HISTORY`）对齐**：核查 `AccountVault.kt` 确认当前 Vault 仍为 `:data` 内 `internal` 会话密封库（尚未接入播放/队列/历史实名装配）。`HistoryStore.destroy()` 已提供与 `LogoutLoss.HISTORY` 对齐的幂等销毁入口：在 `lock` 内置位 `destroyed = true`、关闭所有订阅、删除 `.tmp` 与 `.history` 文件，并永久拒绝迟到写入（防止复活已删分区）；`docs/t18-history-contract.md:42` 已清晰界定后续实名装配层的换代顺序（停服务 -> 关订阅清 UI -> 登出/切号事务提交后 IO 线程调 `destroy()` -> 启动清扫遗留分区）。
- **装配点改动核对**：
  - `ElymsApplication.kt`（+7 行）：仅按现有访客空间（同 `guest/positions`、`guest/cipher`）懒初始化 `playbackHistory`（`AccountScope("guest", 0)` + `filesDir/guest/history`），零越界改动。
  - `PlaybackService.kt`（+3 / -1 行）：仅在 `PlaybackOwner` 新增 `playbackHistory` 属性并在 `onCreate` 传入 `PlaybackEngine`，未改动 `ExoOutput`、`MediaSession`、通知或生命周期语义。
  - `PlaybackEngine.kt`：构造参数 `history: PlaybackHistory? = null` 默认可空，不破坏既有调用方与测试，未改动队列/断点/切档/试听等既有引擎语义。

---

### 6. 聚合一致性与 `observe` 语义 — 通过

- **按歌聚合一致性**：`HistorySnapshot.byTrack` 通过 `by lazy` 直接从同一不可变 `entries` 执行 `entries.groupBy { it.trackId }` 派生（Kotlin `LinkedHashMap` 保序），首元素即该歌最近起播 `latest`，`count = it.size`，因此计数、顺序与保留明细天然同源，清空或容量淘汰后不会残留过期计数；`mediaId` 变化仍归同一 `trackId`。`HistoryStoreTest.roundTripPreservesDetailAndGroupsByTrackWithNewestMetadata`（同毫秒 `replay` 覆盖旧 `first` 元数据且 `count = 2`）与 `capacityDropsOldestTimeAndCountsOnlyRetainedRows`（淘汰 `first` 后 `count` 同步降为 `1`）均有直接断言。
- **`observe` 语义**：与 `QueueEngine`（`PlaybackQueue.observe`）模式一致——空闲时同步交付首帧，并发或重入时排队按提交顺序交付，回调在 `lock` 外执行，按 `last == value` 去重（重复 `clear` 不重推），普通 `Exception` 自动关闭对应订阅不牵连其他观察者，`Error` 排空队列后再抛出，关闭后仅在途通知可完成。`observeOrdersReentrantWritesSkipsDuplicatesAndStopsAfterClose` 验证了重入写入保序、去重与关闭停推。

---

### 7. 零新增依赖与共享文件纪律 — 通过

- **零新增依赖**：未修改任何 `build.gradle.kts`、`gradle/libs.versions.toml` 或 `gradle/verification-metadata.xml`；仅用 JVM 标准库与模块既有依赖。
- **共享文件纪律**：全部 8 个文件均严格落在简报允许清单内（`domain/History.kt`、`data/history/`、`PlaybackEngine.kt`、`PlaybackService.kt`、`ElymsApplication.kt`、`docs/t18-history-contract.md` 及两份新单测），未动 `Ports.kt`、`Queue.kt`、`Player.kt`、`:ui` 及既有测试。

---

## 三、非阻断建议（不阻塞契约冻结与 T18-F 开工，可后续顺手完善）

1. **`HistoryStore.kt:116-131` `transaction` 补齐 `try / finally` 复位 `draining`**：参照 `QueueEngine.kt:43-65` 引入 `ownsDrain` 标志并在 `finally` 中清零 `draining`，避免极端异步 `Error` 逃逸导致后续通知永久滞留队列。
2. **`History.kt:36` `HistoryTrack` 补齐 `init { require(count > 0) }`**：防止下游 Fake 或测试误构造 `count <= 0` 的非法聚合项。
3. **`PlaybackHistoryTest.kt` 补充 3 个边界用例**：
   - `PreviewAction.ADVANCE` 试听结束后自动切至整曲，断言试听不记而整曲记 1 条；
   - 已实际起播后经 `stop()` 或 `Error` 终态再次 `play()` 重装，断言按 KDoc 冻结口径重新记 1 条；
   - `trackInfo` 回调抛异常时静默降级 `title = mediaId` 且不中断播放。
4. **`HistoryStoreTest.kt` 补充并发与故障边界用例**：
   - 多线程并发交错调用 `HistoryStore.record` / `clear` / `destroy` 的确定性测试；
   - `observe` 回调抛 `RuntimeException` 自注销不影响同组其他观察者，以及底层非 `NoSuchFileException` 读取 IO 故障时 `record()` 返回 `false` 且保留原文件的直接用例。
