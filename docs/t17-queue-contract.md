# T17 队列 UI 契约

`:ui` 通过 [QueuePort](../domain/src/main/kotlin/my/elyms/music/domain/QueuePort.kt) 读取和编辑队列，通过 [PlayerPort](t12-player-contract.md) 控制播放。装配层创建 [EngineQueuePort](../playback/src/main/kotlin/my/elyms/music/playback/EngineQueuePort.kt) 时传入正在服务的引擎、该引擎持有的同一队列实例和只查内存的 `trackInfo`。两个端口共用播放器串行线程，服务或账号代次切换时关闭旧订阅并更换端口。

## 快照与命令

| 接口或字段 | 约定 |
| --- | --- |
| `snapshot()` | 即时返回不可变的 `Snapshot<QueueEntryView>`，按 [T11](t11-queue.md) 编辑序排列。空队列为零行，非空恰有一行 `isCurrent`。 |
| `entryId` | 每次入队独立的 UUID。列表键、点击目标、移除目标均用它，同曲重复入队各自保留位置和断点。 |
| `trackInfo` | 复用 `PlayerTrackInfo`。未命中、查询异常或 trackId、mediaId 任一不符时显示占位，仍可操作。coverKey 只用本地映射键，限 1 至 128 个 ASCII 字母、数字、下划线或连字符。禁止传入地址、票据或授权材料。 |
| `availability`、`error` | 仅当引擎选中条目与当前行一致时展示 T12 的可用性及终态错误。Full 保留请求档位和降档原因，Preview 展示官方试听范围，Blocked 按 Refusal 展示原因。未取源或非当前行默认 Blocked(UNCONFIRMED)、error 为空，此时保持可点击，不提示拒绝。没有批量探测。 |
| `observe(listener)` | 同步首帧，队列通知转到引擎线程重读最新值，短暂中间态可合并。另每 200 ms 采样当前条目、可用性与错误，三者变化才因采样重建列表。仅进度或模式变化不发新帧。整表按值去重，关闭后仅在途回调可完成，引擎作用域取消也释放订阅。 |
| `jumpTo(entryId)` | 空队列、找不到 ID 返回 false，队列与输出不变。点当前项返回 true，保持进度，不重装。跳到不同项只将离开的 ID 压入导航历史，保留最近 1024 次。编辑序、播放序、模式和种子不变。 |
| `move(fromIndex, toIndex)` | 编辑序零基最终下标，空队列或任一下标越界返回 false 且无副作用，同位成功。保留当前 ID，顺序模式同步重排播放序，随机模式保留播放序。无需重装。 |
| `remove(entryId)` | 空队列或未命中返回 false 且无副作用。删非当前项不打断输出。删当前项按播放序选后继，尾项选前驱，即使 ALL 也不绕回。删空清除当前与导航历史、释放输出源、撤销播放意图并回 Idle，保留模式和种子。 |

## 提交与装载

1. 命令同步提交队列。true 表示队列已接受请求，出声以播放器回执为准。生产队列 `QueueEngine` 在原有事务锁内完成定位、历史更新和提交，避免回写旧快照覆盖并发编辑。若换用只实现 `PlaybackQueue` 的替身，所有写入须在引擎线程串行执行，适配器从完整有效快照派生新选择并一次 restore。两条路径均跳过中间条目，上一首直接回到跳播前的条目。
2. 跳播或删除成功后，适配器立即调用 [PlaybackEngine](../playback/src/main/kotlin/my/elyms/music/playback/PlaybackEngine.kt) 的 `reconcile()`，重读当前项。选中项变化才进入 `select → prepare → load`，原有队列订阅稍后跟进时不会重复装载。快速切换会取消过期准备，过期输出回执按条目和装载序号丢弃。
3. 沿用 [T10](t10-playback.md) 的播放意图。在播切换时继续播，暂停切换只装载待播，准备期间的新播放或暂停命令仍生效。整曲切走保存旧断点，删除当前项清除其断点。按首选档位重新取源，整曲从目标条目断点恢复，试听从窗口起点开始且定位受窗口限制。跳播本身不触发 [T18 起播记录](t18-history-contract.md)。
4. 取源被拒、网络或输出失败时，保留新选择、导航历史和已提交的删除，旧条目不自动恢复，也不自动跳过失败项。这样当前行、播放器错误和重试目标始终一致。仅当 `PlayerError.retryable` 为真时显示手动重试，调用 `PlayerPort.play()`。

## UI 消费与替身

页面可见时订阅，退出时关闭。回调只更新状态。高亮看 `isCurrent`，实际播放状态看同一 entryId 的 `PlayerSnapshot`。循环和随机开关只读 `PlayerSnapshot.repeatMode`、`shuffle`，操作只发 `PlayerPort.setRepeatMode`、`setShuffle`，QueuePort 不再定义模式命令。拖动期间本地预览，松手前对照即时快照确认起始条目和目标位置仍有效，列表已变化则取消本次拖动。命令返回 false 时刷新列表。内存元数据查询没有独立通知，单独更新缓存后需要即时重读。

测试替身实现 QueuePort 并保存一份不可变列表。observe 登记监听器并同步交付首帧，关闭移除。三个命令记录参数并返回测试指定的接受结果，测试显式推送按值去重的下一帧。模式用独立的 FakePlayerPort 驱动。下面三帧可验证点选、待确认和拒绝提示，两个 ID 各自独立。

```kotlin
val first = QueueEntryView(firstId, info, isCurrent = true)
val second = QueueEntryView(secondId, null, isCurrent = false)
val initial = Snapshot(listOf(first, second))
val selected = second.copy(isCurrent = true)
val pending = Snapshot(listOf(first.copy(isCurrent = false), selected))
val refused = Snapshot(listOf(pending.first(), selected.copy(
    availability = Availability.Blocked(Refusal.REGION),
    error = PlayerError.REFUSED
)))
```

[JVM 用例](../playback/src/test/kotlin/my/elyms/music/playback/EngineQueuePortTest.kt) 包装 T10 的 fake Output，直接记录每次 load 收到的 QueueItem、起点和播放意图。该记录可核对引擎装载，真机出声和系统会话仍需另验。
