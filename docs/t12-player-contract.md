# T12 播放页与迷你条契约

播放页和迷你条共用 [PlayerPort](../domain/src/main/kotlin/my/elyms/music/domain/Player.kt)。装配层用 [T10](t10-playback.md) 的同一引擎、同一队列和串行主线程 scope 创建 EnginePlayerPort，注入按 QueueItem 同步查内存的 trackInfo。UI 只依赖 `:domain`。队列的稳定标识和历史规则见 [T11](t11-queue.md)。

## 快照

| 字段 | 采样与展示 |
| --- | --- |
| entryId、trackInfo | UUID 区分重复入队。空队列两者均为 null，Idle，位置 0，保留循环和随机设置。元数据未命中或 trackId、mediaId 不符时仅 trackInfo 为空，UI 可展示占位并继续控制。 |
| PlayerTrackInfo | trackId、mediaId、title 必填，artist、album、coverKey 可空。coverKey 只用本地映射键，限 1 至 128 个 ASCII 字母、数字、下划线或连字符。禁止传地址、票据、授权材料，缺图用占位。 |
| phase、isPlaying | Idle、Preparing、Buffering、Ready、Playing、Paused、Ended、Error 对应 T10 同名状态。仅 Playing 为 true。队列已切换但引擎尚未跟进时先显示新条目的 Preparing，清除旧进度和错误。 |
| positionMs、durationMs | 毫秒。位置取 Output，整曲时长未知为 null。源释放后回到 0 和 null。试听时长为 endMs 减 startMs，位置从 0 起。 |
| availability | Full 保留降档原因。Preview 的 startMs、endMs 是整曲坐标，进度条有整曲时长时可高亮该区间，游标为 startMs 加 positionMs。整曲时长未知时只画片段。Blocked 保留拒绝原因，失败无具体原因用 UNKNOWN，尚无源用 UNCONFIRMED，不据此弹错。 |
| quality | 当前整曲源的 Full.requested，已考虑解析器降档，不能推断编码质量。试听和无源时为 null。 |
| error | 仅 Error 有值。网络 NETWORK 允许手动重试。权益等拒绝 REFUSED、解密 DECRYPTION、解码 DECODE 和未知 UNKNOWN 均隐藏重试入口。地区拒绝即停。无自动重试、原始异常或来源错误文本。切档回滚成功不算播放失败。 |

## 调用与通知

| PlayerPort | 行为 |
| --- | --- |
| snapshot() | 主线程即时读取，未订阅也可用。 |
| observe(listener) | 同步首帧。队列通知投递到引擎线程重读最新状态，同时每 200 ms 采样一次。按 PlayerSnapshot 值相等去重，短暂中间态可能合并。关闭返回的 AutoCloseable 即取消后续通知，作用域取消也释放队列订阅。 |
| play()、pause() | 前者提交播放意图，结束或失败后重新准备。后者撤销意图，有源时暂停并按 T10 处理断点。空队列禁用播放控件。 |
| next()、previous() | 手动下一首仅 ALL 绕回，上一首沿真实历史。无目标不变。 |
| seekTo(positionMs) | 传窗口相对位置，时长未知或为零禁拖。引擎合并 40 ms 内的请求并钳制，无活动源时忽略。 |
| setRepeatMode(mode)、setShuffle(enabled) | 更新队列。开启随机生成新种子，重复开启不重排，关闭恢复编辑顺序，保留当前项与历史。 |

订阅、命令、读取和关闭都在引擎线程执行。建议页面与迷你条共用一个状态持有者，进入可见生命周期时订阅，退出时关闭，回调只更新状态。拖动期间局部显示目标值，松手提交一次。暂停等同步变化可在命令后调用 snapshot()，实际定位和播放以输出回执后的采样为准。200 ms 节拍只触发读取，不推算位置，不引入每次都改变的时间戳。

## UI 测试替身

FakePlayerPort 实现同一接口，初值用 PlayerSnapshot()。snapshot 返回当前值，observe 登记监听器并同步回调首帧，关闭时移除。各命令记录参数，由测试显式送入下一帧，先比较相等性再通知。这样能单独测试发出播放命令后仍处于 Preparing 的画面。示例帧可由空快照复制生成。

```kotlin
val preparing = PlayerSnapshot(entryId = id, phase = PlayerPhase.Preparing)
val preview = preparing.copy(
    phase = PlayerPhase.Playing,
    availability = Availability.Preview(20_000, 50_000),
    positionMs = 3_000,
    durationMs = 30_000
)
```

此时片段进度为 10%，整曲游标为 23 秒。拖到片段中点应记录 seekTo(15_000)。
