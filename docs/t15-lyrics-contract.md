# T15 三轨歌词契约与取词

本轮 E6 以 [Ports.kt](../domain/src/main/kotlin/my/elyms/music/domain/Ports.kt) 和 [Lyrics.kt](../domain/src/main/kotlin/my/elyms/music/domain/Lyrics.kt) 为接口依据，交 agy 复核后冻结。歌词是整曲时间轴上的文本，取词失败不影响播放。

## 领域契约

`LyricsPort.lyrics(scope: AccountScope, trackId: Long): LyricsResult` 是挂起调用。原来的 `Library<LyricLine>?` 没有消费方，无法表达独立附轨、无词与失败原因，本次直接替换。目录接口和通用 `Library` 保持原样。所有类型属于 `:domain`，无协议、取源或播放实现依赖。

| 类型或字段 | 含义 |
|---|---|
| `LyricsResult.Available(document)` | 至少一轨含有效行。文档构造和 `copy` 都拒绝三轨全空或有空白行 |
| `LyricsResult.NoLyrics` | 接口成功，三轨都没有可展示内容，也没有纯音乐证据 |
| `LyricsResult.Instrumental` | 主轨满足下述保守标记条件 |
| `LyricsResult.Failed(error)` | 取词失败。仅 `error.retryable` 为真时显示手动重试 |
| `LyricsDocument.scope / trackId` | 请求时的账号代次和歌曲数值 ID，用于核对迟到结果 |
| `original: Snapshot<LyricLine>` | 主轨。各行的 `startMs` 为整曲起点算起的毫秒数，`text` 保留完整行 |
| `LyricLine.words: Snapshot<TimedWord>` | 空时只按行高亮。非空时依次拼接各片段 `text` 得到行文本，字区间为整曲毫秒 `[startMs, endMs)` |
| `translation / romanization: Snapshot<TimedLine>` | 翻译和罗马音。每行只含本轨的整曲 `startMs` 与完整 `text`，即使来自逐字 QRC 也只映射到行 |

三轨各自用空快照表示缺失，分别按行起点稳定升序排列，同刻保留源顺序。行数与时间戳允许不同。主轨缺失时仍可使用翻译或罗马音。QRC 单行有未打时间的后缀时保留全文，整行回落到行级，避免编造字时间。

## 请求、作用域和解码

[MusicuLyrics.kt](../data/src/main/kotlin/my/elyms/music/data/lyrics/MusicuLyrics.kt) 提供 `publicLyrics(currentScope)`。宿主传入能读取当前有效代次的函数，持有并复用返回的端口。此入口使用既有 `AnonymousPost`，只取公开数据。账号层可通过模块内 `MusicuLyrics(currentScope, authorized)` 注入绑定代次的 `Post`，不在失败后切换匿名通道。发起调用和交付结果时均核对账号与代次，切代丢弃迟到结果，协程取消向上传播。此任务未改宿主或账号装配。

1. 直接使用正数 `Track.id` 或 `PlayerTrackInfo.trackId` 作为 `songId`，不使用 `mediaId`、`entryId` 或 `songMid`。沿 [E3 研究 §3](../design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md) 的 `comm.ct=19, cv=2111` 组合，复用 `Requests.lyrics(Lyrics(...))`、`wire` 和标准网关。模块为 `music.musichallSong.PlayLyricInfo`，方法为 `GetPlayLyricInfo`。显式传 `qrc=1, trans=1, roma=1, type=1, crypt=1`，四个版本时间戳均为 0，`needSingingAnnotations=false`。
2. `checked` 和 `Post.data(..., Operation.LYRICS)` 处理传输、外层、调用层和存在的 `data.code`。核对 `data.songID` 与请求一致，再分字段构造 `LyricPayload`，避免附轨 JSON 类型漂移拖垮主轨。三个字段名全部消失视为结构变化。
3. [C-11 解码器说明 §三](qrc-lyrics-decoder.md) 描述了当时的单轨接法。本轮保留底层 `decodeHexToLines` 与 `toLibraryOrThrow` 的行为，端口改用 `QrcLyricsMapper.decodePayload` 直接组装三轨。原始空主字段在底层仍给出 `EMPTY_INPUT`，端口按字段缺失处理。非空主字段的解码失败不会转成无词。
4. 每个字段独立去首尾空白并判断形态。纯十六进制交 `QrcDecoder.decodeHex` 校验块长，沿既有链解析 QRC XML 或 LRC。其他形态走标准 Base64、严格 UTF-8、LRC 时间标签，拒绝非法编码、控制字符和无有效时间行的正文。两路均限制输入 4,000,000 字符、文本字节 2 MiB、UTF-16 长度 2,000,000。响应标志不替代逐字段检查。解码在 `Dispatchers.Default` 执行，不持久化响应或记录正文。

## 逐字段降级

| 主轨 | 翻译和罗马音 | 结果 |
|---|---|---|
| 非空且解码、解析或字段类型失败 | 任意 | `Failed(SCHEMA_CHANGED)` |
| 有效普通行 | 任一附轨缺失、类型错误或解码失败 | `Available`，仅移除该附轨 |
| 有效普通行 | 均有效 | `Available`，保留三轨独立时间 |
| 缺键、null、空串或全空白 | 至少一轨有效 | `Available`，只保留有效附轨 |
| 缺失 | 无有效附轨 | `NoLyrics`，前提是响应结构有效 |
| 唯一有效行是纯音乐标记，且没有字时间 | 无有效附轨 | `Instrumental` |

纯音乐只认解析后的主轨唯一有效行，去首尾空白后严格匹配「纯音乐，请欣赏」或「纯音乐,请欣赏」。含字时间、其他行、有效附轨或仅部分匹配时保留可展示内容。空响应字段、歌名、作者和时长都不能证明纯音乐。没有可展示行且证据不足时按无词处理，结构或主轨损坏仍按失败处理。

## 错误与暂停

| 既有分类或条件 | `LyricsError` | 手动重试 |
|---|---|---|
| `Network`，含传输 IOException | `NETWORK` | 是 |
| `RegionDenied` | `REGION_DENIED` | 否 |
| `ChallengeStopped` | `CHALLENGE_STOPPED` | 否 |
| `Expired` | `EXPIRED` | 否 |
| 账号或代次不符 | `STALE_SCOPE` | 否，丢弃旧请求 |
| `SchemaChanged`，含回显不符、主字段格式失败或已暂停 | `SCHEMA_CHANGED` | 否 |
| `NeedsReview` 或非正歌曲 ID | `NEEDS_REVIEW` | 否 |
| `ObservedUnknown`、`Unknown` | `UNKNOWN` | 否 |

沿用 `Classification.kt` 的操作边界，不把其他接口的拒绝码套给歌词。非空主轨解码失败沿 `Signal.MALFORMED` 归入 `SchemaChanged`。同一端口、同一代次用 `SchemaGuard` 记录整次取词结果，连续累计三首不同歌曲结构失败后锁存，后续调用不再发包。锁存前遇非结构失败或成功会清空计数，附轨降级不计失败。切代重新计数。所有失败均不自动重试。

## UI 消费与 Fake

`:ui` 只依赖 `:domain`。加载态由界面持有，切代或切条目先清除旧词并取消旧请求，交付前再核对代次、条目和请求序号。同一首重复入队也要分开处理。只展示有效轨，按各轨起点定位，避免按行号配对。播放器给出窗口内位置时，试听需加上 `Availability.Preview.startMs` 才能查整曲时间轴，点击行定位时反向换算并遵守窗口边界。失败、纯音乐、无词分别展示，不阻塞音频。

```kotlin
val fake = LyricsPort { scope, trackId ->
    when (trackId) {
        1L -> LyricsResult.Available(
            LyricsDocument(
                scope, trackId,
                original = Snapshot(listOf(LyricLine(100, "测试行", Snapshot(emptyList())))),
                translation = Snapshot(listOf(TimedLine(120, "测试译文")))
            )
        )
        2L -> LyricsResult.Instrumental
        3L -> LyricsResult.Failed(LyricsError.NETWORK)
        else -> LyricsResult.NoLyrics
    }
}
```

## 冒烟

2026-12-22 用上述请求参数匿名 POST 公开样本 `songId=496097762`，仅在内存核对响应结构。外层和调用层均成功，数据层无非零状态，`songID` 匹配。三个字段均为字符串，字符均为十六进制且长度是 16 的倍数。

| 字段 | 字符数 |
|---|---:|
| `lyric` | 6944 |
| `trans` | 1888 |
| `roma` | 4096 |

仅此单样本，未对线上正文执行解码或计行，未验证登录态、会员曲目或 K80 真机。混合编码、三轨组装及失败边界由 [MusicuLyricsTest](../data/src/test/kotlin/my/elyms/music/data/lyrics/MusicuLyricsTest.kt) 的合成夹具覆盖，运行结果以 GitHub Actions 为准。
