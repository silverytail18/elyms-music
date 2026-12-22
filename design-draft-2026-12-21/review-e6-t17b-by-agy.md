# E6 复核意见 R-T17B（agy 复核：W-T17B 队列 UI 契约 QueuePort 与引擎适配器；原主责 Codex）

- **复核结论**：**通过（代码/契约/文档/测试 0 阻断项，3 项非阻断建议；`domain/QueuePort.kt` 契约与 `docs/t17-queue-contract.md` 口径清晰自洽，可正式冻结并交付下游 T17 队列 UI 消费）**
- **复核对象**：集成提交 `a00830c`（原 Codex 提交 `f024167`）「定稿 T17 队列展示与编辑契约，接入引擎跳播和删除跟随并补齐测试」，位于分支 `impl/e6-lyrics-queue`，共 6 个文件（+540 / -3 行）
- **核对文件范围**（严格落在简报允许范围，无越界改动）：
  - `domain/src/main/kotlin/my/elyms/music/domain/QueuePort.kt`（新增，50 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/EngineQueuePort.kt`（新增，94 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/PlaybackEngine.kt`（修改，+4 / -3 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/queue/QueueEngine.kt`（修改，+17 / -0 行）
  - `docs/t17-queue-contract.md`（新增，43 行）
  - `playback/src/test/kotlin/my/elyms/music/playback/EngineQueuePortTest.kt`（新增，332 行，11 个 JVM 用例）
- **CI 构建证据**（依 `AGENTS.md` 规定本机未运行 Gradle，且无 `gh` CLI）：
  - 集成提交 `a00830c` 对应 GitHub Actions 运行号：**`51057218746`**（协调者经 `gh` 回读确认 `completed/success`，`verify` 通过；`msg_1d5677851fd3`）。

---

## 一、阻断项

无（**0 项**）。

---

## 二、必查项逐条核对

### 1. 契约纪律 — 通过

| 检查项 | 核对结果 | 代码与文档定位 |
|---|---|---|
| `QueuePort.kt` 新建，未改 `Queue.kt`/`Player.kt` 既有语义、未动 `Ports.kt` | 通过。`git show --name-status a00830c` 确认仅新增 `domain/QueuePort.kt`，`Queue.kt`、`Player.kt`、`Ports.kt` 零改动 | `domain/src/main/kotlin/my/elyms/music/domain/QueuePort.kt` |
| `repeat`/`shuffle` 呈现与命令仅走 `PlayerPort`（单一事实来源） | 通过。`QueueEntryView` 与 `QueuePort` 均不定义 `repeatMode`/`shuffle` 字段或 `setRepeatMode`/`setShuffle` 命令；KDoc 与契约文档均明确指向 `PlayerPort` / `PlayerSnapshot` | `QueuePort.kt:10-18, 22-49`、`docs/t17-queue-contract.md:27` |
| `:domain` 零反向依赖与零敏感类型 | 通过。`domain/build.gradle.kts` 未改动（仅 `testImplementation(libs.junit)`）；`QueuePort.kt` 仅 `import java.util.UUID`，无 URL/vkey/ekey/Cookie/musickey 或任何下层模块类型；`QueueEntryView.toString()` 脱敏为 `"QueueEntryView(isCurrent=$isCurrent)"` | `domain/build.gradle.kts:23-25`、`QueuePort.kt:1-18` |
| `QueueEntryView` 展示与可用性字段复用既有契约 | 通过。元数据直接复用 `PlayerTrackInfo?`（沿用 `coverKey` 本地键正则约束）；可用性与错误直接复用 `Availability = Availability.Blocked(Refusal.UNCONFIRMED)` 与 `PlayerError? = null`，与 `PlayerSnapshot`（`Player.kt:40-50`）完全一致，未新造枚举 | `QueuePort.kt:10-16`、`Player.kt:6-29, 40-50`、`Browse.kt:15-20` |

---

### 2. `jumpTo` 事务语义 — 通过

| 检查项 | 核对结果 | 代码与测试定位 |
|---|---|---|
| 「先定队列选择 → 再经引擎装载」顺序与文档冻结一致 | 通过。`EngineQueuePort.jumpTo` 先同步提交队列变更（`QueueEngine` 走事务锁内 `jumpTo`，通用 `PlaybackQueue` 替身走 `jumpingTo` + `restore`），接受后立即在引擎线程调 `engine.reconcile()` 触发 `select → prepare → load`；KDoc 与文档口径一致 | `EngineQueuePort.kt:75-81`、`QueueEngine.kt:13-21, 109-113`、`QueuePort.kt:31-36`、`docs/t17-queue-contract.md:21-24` |
| 历史记录边界与不变量保持 | 通过。跳至不同项仅压入离开的 `old`（跳过中间项，单步 `previous()` 直回跳播前条目），并按 `QueueSnapshot.HISTORY_LIMIT`（1024）截尾；新快照满足 `QueueSnapshot.isValid()` 全部不变量（含 `history.last() != currentEntryId`）；点击已是当前项返回 `true` 且不重装、不写历史；通用 `PlaybackQueue` 替身路径同样有 1024 上限与种子/播放序保持断言 | `QueueEngine.kt:13-21, 109-113`、`EngineQueuePortTest.kt:54-74, 76-94, 317-331` |
| 装载失败保留选择与历史（不回滚、不自动跳过） | 通过。`rejectedJumpAndFailedSuccessorKeepCommittedSelection` 注入 `PreparedPlayback.Rejected(Refusal.REGION)`，断言当前项保留 `second`、`availability == Blocked(REGION)`、`error == PlayerError.REFUSED`、`history == [first]`、`player.current == null`；随后删除 `second`、后继 `third` 抛 `StreamFailure(NETWORK)`，断言删除与新选择 `third` 均保留、状态为 `Phase.Error` + `PlayerError.NETWORK`，与文档第 4 条一致 | `docs/t17-queue-contract.md:24`、`QueuePort.kt:35`、`EngineQueuePortTest.kt:228-259` |
| 播放意图保留（在播续播、暂停只备播）与引擎既有护栏 | 通过。测试以包装 `PlaybackEngineTest.Player` 的 fake `Output` 记录每次 `Load(item, startMs, play)`：①`jumpLoadsExactDuplicateWithIntentAndResumeAndOnlyOneHistoryStep` 证明在播跳至同曲重复项时 `play = true`、保存旧断点（410 ms）并恢复目标断点（840 ms）；②`pausedJumpKeepsPreferredQualityAndPreviewGuard` 证明暂停态跳播 `Load(second, 0, false)`（`play = false` 只备播不自动播），且保持首选档位 `HQ`、试听从 0 起播忽略断点并受窗口钳制（`seekTo(90_000)` 钳至 `20_000`） | `EngineQueuePortTest.kt:29-40, 54-74, 96-123` |

---

### 3. `remove` 跟随 — 通过

| 检查项 | 核对结果 | 代码与测试定位 |
|---|---|---|
| 删当前项后引擎装载播放序后继 | 通过。`EngineQueuePort.remove` 先调 `queue.remove(entryId)`，成功即调 `engine.reconcile()`；`PlaybackEngine.select` 自动清除被删旧项断点并按播放意图装载新当前项。`removeFollowsShuffledSuccessorThenTailPredecessorEvenWithRepeatAll` 断言删 `first` 后断点被清且 fake `Output` 收到 `Load(third, 0, true)`（随机播放序后继，而非编辑序第二项 `second`） | `EngineQueuePort.kt:85-89`、`PlaybackEngine.kt:156-160, 195-215`、`EngineQueuePortTest.kt:149-168` |
| 删尾项装载播放序前驱，且随机 + `RepeatMode.ALL` 下不误选首项 | 通过。`QueueEngine.remove` 按 `order.getOrNull(index) ?: order.lastOrNull()` 选后继/前驱，绝不因 `ALL` 绕回首项；同用例跳至随机播放序尾项 `second` 后暂停删除，断言装载前驱 `Load(fourth, 0, false)` 而非绕回首项 `third` | `QueueEngine.kt:142-155`、`EngineQueuePortTest.kt:169-176` |
| 删空停播、清意图并保留模式与种子 | 通过。`select(null)` 释放输出源、撤销 `intent = false` 并回 `Phase.Idle`。`removingLastEntryClearsOutputAndIntentBeforeAnotherEnqueue` 断言删空后快照空、`Phase.Idle`、`player.current == null`、`generation.detached == true`、`shuffle`/`repeatMode` 保留，且后续再入队 `first` 时 `Load(first, 0, false)`，真实证明播放意图已撤销 | `PlaybackEngine.kt:207-211`、`EngineQueuePortTest.kt:179-197` |
| 删非当前项不触发装载 | 通过。`moveEditsFinalIndicesAndShuffleRetainsPlayOrderWithoutReload` 在当前项为 `first` 时删除 `second`，断言 `loads` 仍仅有最初的 `[Load(first, 0, false)]` | `EngineQueuePortTest.kt:144-146` |

---

### 4. `move` 语义 — 通过

| 检查项 | 核对结果 | 代码与测试定位 |
|---|---|---|
| `move` 后当前项按 `entryId` 跟随而非下标 | 通过。`EngineQueuePort.move` 直接委托 `queue.move(fromIndex, toIndex)`，`QueueEngine.move` 不修改 `currentEntryId` 且不触发重载；`moveEditsFinalIndicesAndShuffleRetainsPlayOrderWithoutReload` 将当前项 `first` 从下标 0 移至下标 2、再于随机模式下 `move(1, 0)`，断言 `isCurrent` 始终为 `first.entryId` 且无重载 | `EngineQueuePort.kt:83`、`QueueEngine.kt:157-166`、`EngineQueuePortTest.kt:125-146` |
| 越界/空队列/同位 `move` 及顺序/随机播放序口径一致 | 通过。空队列 `move(0, 0)`（L80）、越界 `move(-1, 1)` 与 `move(0, 3)`（L131-132）均返回 `false` 无副作用；同位 `move(1, 1)` 返回 `true`；顺序模式同步更新 `order`，随机模式保持既有 `order`，与 KDoc 和文档逐字吻合 | `QueuePort.kt:38-42`、`docs/t17-queue-contract.md:16`、`EngineQueuePortTest.kt:80, 131-143` |

---

### 5. `observe` 合成 — 通过

| 检查项 | 核对结果 | 代码与测试定位 |
|---|---|---|
| 同步首帧、按值去重、关停后停推 | 通过。`EngineQueuePort.observe` 先同步交付首帧，再于 `engine.scope`（`CoroutineStart.UNDISPATCHED`）内订阅队列变化并每 200 ms 仅采样 `(selectedItem, availability, error)` 三元组（进度变化不重建列表）；`publish` 对整表 `Snapshot<QueueEntryView>` 按值去重；`AutoCloseable.close()` 取消 `job`（同步取消队列在途子协程并通过 `finally` 关闭底层队列订阅）。`observeDeduplicatesAndFollowsAsyncAvailabilityUntilClosed` 逐帧断言空首帧、入队帧、异步取源就绪帧、进度推进不发帧、解码错误帧，以及入队后立刻 `close()` 再 `clear()` 均不再推送 | `EngineQueuePort.kt:44-73`、`EngineQueuePortTest.kt:261-292` |
| 元数据映射器注入点不泄漏实现类型且异常隔离 | 通过。`EngineQueuePort` 构造参数为 `trackInfo: (QueueItem) -> PlayerTrackInfo?`（仅依赖 `:domain` 类型，与 `EnginePlayerPort` 同构），`:domain` 的 `QueuePort` 不暴露该映射器；`entries()` 校验 `trackId`/`mediaId` 一致并捕获 `Exception` 降级 `null`，且以 `current && item == status.item` 防止切曲未跟进时旧错误/可用性泄漏至新条目。`metadataIsCheckedAndOldErrorNeverLeaksAcrossEntries` 对三者均有断言 | `EngineQueuePort.kt:13-17, 29-40`、`EngineQueuePortTest.kt:294-315` |
| 未知 `entryId` 的 `jumpTo`/`remove` 无操作 | 通过。`emptyMissingAndAlreadySelectedDoNotChangeQueueOrOutput` 在空队列与非空队列两种状态下均断言未知 ID 返回 `false`、队列快照不变、输出 `generation` 与装载次数不变；`serialPlaybackQueueAdapterPreservesOrderSeedAndBoundedHistory` 亦验证替身路径对未知 ID 返回 `false` | `EngineQueuePortTest.kt:78-93, 324` |

---

### 6. 引擎入口开放的边界 — 通过

| 检查项 | 核对结果 | 代码与测试定位 |
|---|---|---|
| `PlaybackEngine` / `QueueEngine` 新增入口均为 `internal` 模块内可见 | 通过。`PlaybackEngine.kt` 仅将既有 `queue`、`scope` 字段与 `reconcile()` 方法由 `private` 放宽为 `internal`（供 `EngineQueuePort` 构造同实例校验 `require(queue === engine.queue)`、共享串行作用域与提交后立即对账）；`QueueEngine.kt` 仅新增 `internal fun QueueSnapshot.jumpingTo` 与 `internal fun jumpTo`。公开命令面零扩大 | `PlaybackEngine.kt:101, 105, 156`、`QueueEngine.kt:13, 109`、`EngineQueuePort.kt:19, 57, 76, 80, 87` |
| 未改变既有装载路径语义 | 通过。`select`、`prepare`、`load`、`accepts`、`play/pause/stop/next/previous/switchQuality/seekTo/close` 全量逻辑零改动；`EngineQueuePort` 提交后调 `reconcile()` 复用唯一 `select → prepare → load` 链，随后队列订阅投递的 `reconcile()` 因 `selected == item` 自动幂等跳过，不会双次装载 | `PlaybackEngine.kt:155-160` |
| 连续快速跳播的过期准备取消与过期回执隔离 | 通过。`rapidJumpCancelsPendingSourceAndKeepsLatestPause` 模拟在播时跳至 `second`（门控阻塞在 `Preparing`）→ 准备期 `pause()` → 立刻再跳至 `third` → 放行门控并重放旧 `staleToken` 的 `failed(NETWORK)`，断言 `second` 未到达 `output.load`、`loads == [Load(first, 0, true), Load(third, 0, false)]`、最终 `availability == grant` 且 `error == null` | `EngineQueuePortTest.kt:199-226` |

---

### 7. 零新增依赖与共享文件纪律 — 通过

- **零新增依赖**：未触碰任何 `build.gradle.kts`、`gradle/libs.versions.toml` 或 `gradle/verification-metadata.xml`；仅使用 JVM 标准库与模块既有依赖。
- **共享文件纪律**：全部 6 个变更文件均在简报允许范围内，未改动 `Queue.kt`、`Player.kt`、`Ports.kt`、`:ui`、`:data` 及既有测试文件。

---

## 三、测试清单核对汇总（`EngineQueuePortTest.kt`，共 11 个 JVM 用例）

| # | 用例名 | 核心覆盖场景 | 结论 |
|---|---|---|---|
| 1 | `jumpLoadsExactDuplicateWithIntentAndResumeAndOnlyOneHistoryStep` | 同曲重复 `entryId` 精准跳播、在播意图、旧断点保存/新断点恢复、跳播单步历史与 `previous()` 直回 | 真实断言 |
| 2 | `emptyMissingAndAlreadySelectedDoNotChangeQueueOrOutput` | 空队列、未知 ID、点击已选中当前项均无副作用、不触发重装 | 真实断言 |
| 3 | `pausedJumpKeepsPreferredQualityAndPreviewGuard` | 暂停态跳播 `play = false`、首选档位保持、试听忽略断点从 0 起播与窗口 seek 钳制 | 真实断言 |
| 4 | `moveEditsFinalIndicesAndShuffleRetainsPlayOrderWithoutReload` | 越界/同位/编辑序移动、随机模式保留播放序、当前项 `entryId` 跟随、删非当前项不重载 | 真实断言 |
| 5 | `removeFollowsShuffledSuccessorThenTailPredecessorEvenWithRepeatAll` | 随机 + `RepeatMode.ALL` 下删当前项按播放序选后继（并清断点）、删尾项选前驱不绕回首项 | 真实断言 |
| 6 | `removingLastEntryClearsOutputAndIntentBeforeAnotherEnqueue` | 删空释源回 `Idle`、保留模式与种子、撤销播放意图（后续入队不自播） | 真实断言 |
| 7 | `rapidJumpCancelsPendingSourceAndKeepsLatestPause` | 连续快速跳播取消过期准备、保留准备期 `pause()`、丢弃过期 `token` 失败回执 | 真实断言 |
| 8 | `rejectedJumpAndFailedSuccessorKeepCommittedSelection` | 跳播被拒与删当前项后继取源失败均保留已提交选择/历史/删除、不自动回滚或跳过 | 真实断言 |
| 9 | `observeDeduplicatesAndFollowsAsyncAvailabilityUntilClosed` | 同步首帧、异步取源/错误采样、进度与模式变化去重、关闭后（含在途队列变更）停推 | 真实断言 |
| 10 | `metadataIsCheckedAndOldErrorNeverLeaksAcrossEntries` | 元数据 `trackId`/`mediaId` 校验与异常降级、切曲未跟进时旧错误/可用性不串项 | 真实断言 |
| 11 | `serialPlaybackQueueAdapterPreservesOrderSeedAndBoundedHistory` | 非 `QueueEngine` 串行 `PlaybackQueue` 替身路径的未知 ID、`restore` 跳播、种子/播放序及 1024 历史上限 | 真实断言 |

---

## 四、非阻断建议（不阻塞契约冻结与 T17 UI 开发，可后续顺手改进）

1. **`EngineQueuePort.kt:26` 错误枚举映射改用显式 `when`**：当前 `engine.error?.let { PlayerError.valueOf(it.name) } ?: PlayerError.UNKNOWN` 在现行 `FailureKind` 与 `PlayerError` 同名 5 枚举下完全正确，建议参照 `EnginePlayerPort.kt:38-44` 改为穷尽 `when (engine.error)`，避免未来 `FailureKind` 扩展时产生运行期 `IllegalArgumentException`。
2. **`EngineQueuePortTest.kt:272-276` 隔离模式去重断言**：在 `setRepeatMode(RepeatMode.ONE)` 与 `setShuffle(true, 9)` 之后、`gate.complete(Unit)` 之前补一次 `runCurrent(); assertEquals(2, frames.size)`，可把「模式变更不发新帧」与「异步取源完成发新帧」解耦为独立断言。
3. **补充两项可选回归用例**：① `Phase.Error` / `Phase.Ended` 态下调用 `jumpTo(currentEntryId)` 确认不触发重装（与「重试须走 `PlayerPort.play()`」口径互证）；② `engine.scope` 取消时确认释放底层队列订阅且停止推送。

---

## 五、冻结意见

`domain/QueuePort.kt`、`playback/EngineQueuePort.kt`、`docs/t17-queue-contract.md` 及配套 11 个 JVM 用例满足 W-T17B 与 R-T17B 全部必查项，集成提交 `a00830c` 已有 GitHub Actions `verify` 通过证据（run `51057218746`）。**同意通过并冻结 T17 队列 UI 契约**，可供下游 T17 前端按文档与 `FakeQueuePort` 形态启动开发。
