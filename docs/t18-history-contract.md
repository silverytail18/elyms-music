# T18 本地播放历史契约

[T10 播放引擎](t10-playback.md) 提供起播回执，[T12 播放页](t12-player-contract.md) 提供展示元数据约束。[History.kt](../domain/src/main/kotlin/my/elyms/music/domain/History.kt) 只依赖 JVM 和已有领域类型。队列的 `QueueSnapshot.history` 仅供后退导航，播放历史与队列编辑、清空和冷启动恢复相互独立。

## 端口与数据

| 类型或操作 | 约定 |
| --- | --- |
| `HistoryEntry` | 每次起播新建 UUID `entryId`，独立于入队 UUID。正数 `trackId`、稳定 `mediaId`、`title` 必填，`artist`、`album`、`coverKey` 可空。展示文本每字段最多 1,024 个 UTF-16 码元。标识串和本地封面键限 1 至 128 个 ASCII 字母、数字、下划线或连字符。禁止传地址、票据、授权材料或媒体。 |
| `playedAtMs` | 在引擎接受起播回执时采集 Unix 毫秒，沿用可注入的 `now`，默认 `System.currentTimeMillis()`。写盘延迟不影响该值。 |
| `HistorySnapshot(scope, entries)` | 与 `Library` 一样在外层携带完整 `AccountScope`。不可变明细按起播时间降序，同毫秒后写排前。 |
| `byTrack` | 从同一帧按 `trackId` 分组，按最近起播倒序。每个 `HistoryTrack` 提供 `latest`、`lastPlayedAtMs`、`count`。歌曲标识与取源一致，媒体版本变化仍归同一歌。次数仅含保留明细。两种视图由同一份明细生成，清空和淘汰不会留下过期计数。 |
| `record(scope, entry): Boolean` | 写入成功返回 true，已保留的同一 UUID 重投幂等。写失败返回 false，播放侧也隔离端口抛出的异常。 |
| `snapshot(scope)` | 读取一份完整快照。错代或已撤销时返回请求 scope 的空帧，写入与清空返回 false。 |
| `observe(scope, listener)` | 与队列一样，先交付订阅时首帧，再按提交顺序交付变化。空闲时同步首帧，并发或重入时排队。回调在锁外执行，普通异常关闭对应订阅，关闭后仅在途通知可完成。 |
| `clear(scope): Boolean` | 确认后物理删除该代文件和残留临时文件，已空也成功。新起播可继续记录。失败时 UI 应提示并重读，不自行假定已清空。 |

## P9 与起播链

| P9 要求 | 判定及接入点 |
| --- | --- |
| 每次实际起播一条 | `PlaybackService.kt` 的 `ExoOutput.onIsPlayingChanged(true)` 直达 `PlaybackEngine.playing`。沿用装载序号、当前队列项、有效源、未关闭及播放意图检查。只有进入 `Phase.Playing` 且 `Availability.Full` 才记录，普通与加密整曲相同。准备、缓冲、就绪、拒播、错误和过期回执不产生记录。 |
| 不设 15 秒门槛，短曲也计 | 收到首个有效回执就捕获时间和元数据，独立串行 IO 落盘。自然结束不补记也不撤回。无需页面订阅或等待 200 ms 界面采样。 |
| 试听始终排除 | `Availability.Preview` 即使进入 Playing、自然结束或自动前进也不计。后继整曲按自己的起播判断。 |
| 去重与重播 | `PlaybackEngine.select` 重置一次性标记。暂停恢复、seek、重新缓冲、重复回执、切档重装和失败回滚沿用标记。切走再回来、单曲循环、停止后播放、结束或失败后重试重新选曲，再次实际起播才计。 |
| 本地记录、按歌展示 | 持久化逐次明细，按歌聚合由领域快照派生。无网络调用和远端上报。 |

`PlaybackService.onCreate` 从 `PlaybackOwner` 注入同代 `PlaybackHistory`。它在引擎线程仅查内存，装配可复用 `EnginePlayerPort` 的 `trackInfo`。同时核对 trackId 和 mediaId。查不到、查错或查询抛异常时，标题退回 mediaId，其余可选字段留空。当前 `ElymsApplication.kt` 只有匿名取源和访客队列，使用 `AccountScope("guest", 0)`、`filesDir/guest/history` 与上述占位策略，尚无真实曲库元数据装配。

历史写入和断点 IO 分开串行调度。记录异常或 false 均放弃该次写入，不重试、不更改播放状态、不记录原始异常。短曲结束或服务关闭不取消已经投递的写入，进程被强杀时尚未落盘的记录可能丢失。应用把同一个 `PlaybackHistory` 作为 `HistoryPort` 交给 UI。其清空与落盘互斥，成功清空使此前已投递但未执行的写入失效。

## 文件与账号生命周期

- `:data` 的 `HistoryStore` 每个私有目录、账号和代次共用一个实例。文件名使用账号键的 SHA-256 十六进制摘要和十进制代次，不拼接原始账号键。负载也校验分区标识，防止误读拷错的文件。摘要只用于命名，文件依靠应用私有目录隔离，应用已关闭备份。
- v1 大端文件头为魔数、版本、负载 CRC32，各 4 字节。负载按分区标识、条数、有序记录保存。记录含 UUID、时刻、trackId、mediaId、标题及带存在标志的歌手、专辑、封面键。字符串用 `writeUTF`。同目录临时文件写完并同步文件描述符，再原子替换正式文件。读取不采纳临时文件。
- 每代默认保留最近 1,000 条，按时间从尾部淘汰，同毫秒先写先淘汰。整文件限 10 MiB。上限约束整文件重写成本，也容纳 1,000 条展示字段取最大长度的记录。计时依赖系统墙钟，手动回拨会影响排序和淘汰。
- 缺失、版本不支持、截断、校验错误、超限或结构非法统一读空，下一次成功写入重建完整文件。底层读取 IO 故障向展示侧返回空帧，拒绝覆盖不可读的旧文件。提交失败不发变更。
- 实名换代按 `AccountVault` 的 `LogoutLoss.HISTORY` 处理。当前 Vault 只管理会话，实名装配尚未接入播放服务。装配层应在换代前停旧服务、关闭旧订阅并清空 UI，确认切号或退出提交成功后在 IO 线程调用旧 `HistoryStore.destroy()`，再按新 scope 创建端口。销毁与写入共用锁，永久撤销旧实例并删除文件，迟到写入会失败。删除失败应重试，启动时清扫未完成销毁的旧分区。事务回滚时保留原代。不要向新代提供旧实例，也不要让旧回调动态取新 scope。

## T18-F 消费与 Fake

UI 仅依赖 `:domain`。阻塞端口调用安排在 IO 线程，监听器快速转交 UI 状态，提交前再次核对当前代次。页面离开或切号时关闭订阅。时间列表以 `entryId` 为键，聚合列表以 `latest.trackId` 为键，封面键失配时用占位。清空确认留在 UI。

Fake 按 scope 维护当前帧和监听器，订阅立即回放，关闭移除，帧相等不重复推送。用显式排好序的明细构造快照即可测试两个视图，清空成功推空帧，失败保留原帧。可用以下夹具检查同曲两次和元数据更新。

```kotlin
val scope = AccountScope("demo", 1)
val older = HistoryEntry(7, "song", "旧标题", 100)
val newer = HistoryEntry(7, "song", "新标题", 200)
val frame = HistorySnapshot(scope, Snapshot(listOf(newer, older)))
check(frame.byTrack.single() == HistoryTrack(newer, 2))
```

## 验证边界

`PlaybackHistoryTest` 覆盖普通和加密整曲、短曲、试听、拒播、失败、反复准备和缓冲、暂停恢复、定位、切歌返回、同项循环、切档回滚、迟到回执、异步清空与写异常隔离。`HistoryStoreTest` 覆盖原子写读、同毫秒排序、聚合、损坏重建、上限、清空、错分区、销毁、订阅顺序与失败保留。JVM 单测和 assembleDebug 以 GitHub Actions 为准。真实 Media3 回执、实名换代和 K80 实播另验。
