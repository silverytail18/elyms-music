# E6 复核意见 R-T15（agy 复核：W-T15 T15 歌词数据契约与获取；原主责 Codex）

- **复核结论**：**通过**（0 阻断项，4 项非阻断建议）
- **契约冻结意见**：**批准冻结**。`:domain` 三轨歌词契约（`LyricsPort`、`LyricsResult`、`LyricsDocument`、`LyricsError`、`TimedLine`、`LyricLine`、`TimedWord`）及 `:data` 侧 `MusicuLyrics` / `QrcDecoder` / `QrcLyricsMapper` 实现语义完整、边界严谨、测试真实，可正式冻结供下游 T16 歌词页 UI 直接对接。
- **复核对象**：提交 `4356ffd`（Worker 原提交 `62b7919`）「feat(歌词): 定义三轨歌词契约并接入逐字段取词、降级与错误分类」，位于分支 `impl/e6-lyrics-queue`，相对父提交 `2edf33c` 共 7 个文件（+556 / -12 行）：
  - `domain/src/main/kotlin/my/elyms/music/domain/Lyrics.kt`（新增，68 行）
  - `domain/src/main/kotlin/my/elyms/music/domain/Ports.kt`（修改，+16 / -4 行）
  - `data/src/main/kotlin/my/elyms/music/data/lyrics/MusicuLyrics.kt`（新增，118 行）
  - `data/src/main/kotlin/my/elyms/music/data/lyrics/QrcDecoder.kt`（修改，+28 / -4 行）
  - `data/src/main/kotlin/my/elyms/music/data/lyrics/QrcLyricsMapper.kt`（修改，+21 / -4 行）
  - `data/src/test/kotlin/my/elyms/music/data/lyrics/MusicuLyricsTest.kt`（新增，215 行，12 项 JVM 合成测试）
  - `docs/t15-lyrics-contract.md`（新增，90 行）
- **CI 证据**（依 `AGENTS.md` 规定本机未运行 Gradle，仅认 GitHub Actions）：
  - `4356ffd` 对应 GitHub Actions 运行号 **`51046623774`**：协调者已 `gh` 回读确认 **`completed / success`**（`verify` 成功）。

---

## 一、阻断项

无（**0 项**）。

---

## 二、逐项必查清单核对

### 1. 契约红线 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| `:domain` 零反向依赖 | 通过。`domain/build.gradle.kts` 仅含 `testImplementation(libs.junit)`；`Lyrics.kt` 零 `import`，仅引用同包 `AccountScope`、`Snapshot`、`LyricLine`；`Ports.kt` 仅 `import java.util.Collections`，无任何 `:data` / `:source-api` / `:playback` 依赖 | `domain/build.gradle.kts:23-25`、`Lyrics.kt:1-68`、`Ports.kt:1-45` |
| 契约无敏感类型 | 通过。`TimedLine`、`LyricsDocument`、`LyricsError`、`LyricsResult`、`TimedWord`、`LyricLine` 均只含纯时间轴、歌词文本或领域自有枚举/代次标识，无带票 URL、`vkey`/`ekey`、Cookie、`musickey`、解密材料或原始异常/服务端错误文本 | `Lyrics.kt:4-68`、`Ports.kt:10-18, 39-45` |
| `toString()` 脱敏一致性与无遗漏 | 通过。与既有 `QueueItem`（`Queue.kt:15`）、`PlayerTrackInfo`（`Player.kt:18`）统一采用 `"TypeName(redacted)"` 口径，全链含歌词正文或密文/原文的类型均已覆盖：`TimedWord`、`LyricLine`、`TimedLine`、`LyricsDocument`、`QrcDecodeResult.Decoded`、`QrcLinesResult.Parsed`；`LyricsResult.Available(document)` 经 `LyricsDocument.toString()` 输出 `"Available(document=LyricsDocument(redacted))"`；`DecodedLyricPayload` 经 `QrcLinesResult.Parsed.toString()` 不透出正文；`Snapshot<T>` 委托列表元素 `toString()` 仅输出脱敏占位；`LyricPayload`（`Wire.kt:95`）为普通类无数据类 `toString`；`QrcDecodeException`（`QrcDecoder.kt:35-38`）仅含 `reason` 与 `kind`。无遗漏可打印歌词正文的类型 | `Ports.kt:11-18`、`Lyrics.kt:4-6, 30, 55`、`QrcDecoder.kt:29-31, 35-38`、`QrcLyricsMapper.kt:16-18`、`MusicuLyricsTest.kt:72, 77-78` |
| 旧 `LyricsPort` 去留核实 | 通过。全仓检索确认旧 `LyricsPort.lyrics(...): Library<LyricLine>?` 无任何消费方（`:ui` `PlayerUiController` 仅引用 `LyricLine`），直接替换为 `fun interface LyricsPort` + `LyricsResult` 四态无破坏面，理由已在 `docs/t15-lyrics-contract.md:7` 写明 | `Ports.kt:39-45`、`docs/t15-lyrics-contract.md:7` |

---

### 2. 四态语义 — 通过

| 状态 / 规则 | 核对结果 | 代码与测试定位 |
|---|---|---|
| `Available` 永不为空文档 | 通过。`LyricsDocument.init` 强制 `require(original.isNotEmpty() \|\| translation.isNotEmpty() \|\| romanization.isNotEmpty())` 及三轨所有行 `text.isNotBlank()`，`data class` 的 `copy()` 经主构造同样触发校验；`MusicuLyrics.toResult` 先经 `linesByTime()` 过滤空白行并在全空时提前返回 `NoLyrics`，不会向 `LyricsDocument` 传入空文档或空白行 | `Lyrics.kt:24-28`、`MusicuLyrics.kt:85-99, 101-106`、`MusicuLyricsTest.kt:112-120` |
| 三轨皆空 → `NoLyrics` | 通过。覆盖三字段空串 `""`、全空白 `"  "`、主轨 `null` 且无附轨三类情形，均返回 `LyricsResult.NoLyrics` 而非空 `Available` | `MusicuLyrics.kt:71-75, 89-90`、`MusicuLyricsTest.kt:112-115` |
| 主轨损坏 → `Failed`（不降级吞掉） | 通过。非空主轨 JSON 类型非法（如 `lyric: false`）、非法 Hex/Base64、zlib/UTF-8/控制字符/无时间戳损坏，均经 `invalid()` 或 `CatalogFailure(primary.kind)` 映射为 `Failed(SCHEMA_CHANGED)`；即使同时存在有效 `trans` 也不吞掉主轨错误；若非空主轨解析出仅含空白行导致过滤后为空，L84 `if (original.isEmpty() && lyric.isNotBlank()) invalid()` 亦兜底 fail-closed | `MusicuLyrics.kt:71-74, 82-84`、`MusicuLyricsTest.kt:103-110, 160-169` |
| 附轨损坏只缺该轨；主轨缺失保留有效附轨 | 通过。`lyricPayload` 逐字段投影使附轨非字符串 JSON（`{}`、`123`）不拖垮主轨；`decodePayload` 与 `lineTrack()` 对附轨解码失败返回空 `Snapshot`，其余有效轨照常 `Available`；主轨缺键/`null`/空串时若有有效 `trans` 或 `roma` 仍返回 `Available` | `MusicuLyrics.kt:70-75, 85-87`、`MusicuLyricsTest.kt:91-110` |

---

### 3. `Instrumental` 判定 — 通过

- **实现核对**（`MusicuLyrics.kt:89-96`）：仅当 `translation.isEmpty() && romanization.isEmpty()`、`original.singleOrNull()` 非空、`line.words.isEmpty()` 且 `line.text.trim() in setOf("纯音乐，请欣赏", "纯音乐,请欣赏")` 时返回 `LyricsResult.Instrumental`。
- **文档与 KDoc 口径一致性**：`Lyrics.kt:60-64` 与 `docs/t15-lyrics-contract.md:50` 均明确写明只认上述两条精确文案（去首尾空白），拒绝逐字时间、多行、有效附轨、部分匹配、空字段及曲目元数据推断；证据不足保守归 `Available` 或 `NoLyrics`。
- **正反例测试覆盖**（`MusicuLyricsTest.kt:122-133`）：
  - 正例 1：Base64 LRC 单行无字时间 `纯音乐，请欣赏` → `Instrumental`；
  - 正例 2：QRC 行级无字时间 `纯音乐,请欣赏`（英文逗号变体）→ `Instrumental`；
  - 反例 1：带逐字时间 `纯音乐，请欣赏(0,10)` → `Available`；
  - 反例 2：多一行普通歌词 `[00:00]纯音乐，请欣赏\n[00:01]测试行` → `Available`；
  - 反例 3：非精确匹配 `[00:00]测试纯音乐，请欣赏` → `Available`；
  - 反例 4：带有效附轨（`trans`）→ `Available`。
- 代码亦对称检查了 `romanization.isEmpty()`（附轨仅罗马音时同样不判 `Instrumental`）。

---

### 4. 逐字段独立降级 — 通过

- **判定顺序与两可形态风险核对**（`QrcLyricsMapper.kt:66-75`）：
  - 实现对每个字段独立 `trim()` 后判断 `input.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }`：全十六进制走 `decodeHexToLines(input)`，否则走 `QrcDecoder.decodeBase64(input)` 后经 `parseDecodedText(..., allowQrc = false)` 仅接受 LRC。
  - **短/全十六进制 Base64 误判风险数学核验**：标准 Base64 字母表中属于 `[0-9a-fA-F]` 的 6 位值仅为 `{0..5, 26..31, 52..61}`。每 3 字节编码为 4 字符时，首字节 `b0 = (c0 << 2) | (c1 >> 4)` 要求 `b0 >> 2 ∈ {0..5, 26..31, 52..61}`，其可打印 ASCII 值域仅为 `hiklmopqstuwxy{|}`，**绝不包含** `'['`（`91>>2=22`）、`']'`（`93>>2=23`）、`':'`（`58>>2=14`）、`'.'`（`46>>2=11`）及任何数字 `'0'..'9'`（`48..57>>2 ∈ 12..14`）。而任何合法 LRC 至少含一个连续 6+ 字节的时间标签 `[m:ss]`，必有至少 2 个标签字符落在字节偏移 `0 mod 3` 上。因此，**任意合法 LRC 文本的 Base64 编码在数学上不可能全为十六进制字符**，不存在合法 Base64 LRC 被误分流到 Hex 路径的风险。
  - 非法短十六进制串（如 `"ABCD"`、`"0000000000000000"`）走 Hex 路径后稳定返回 `INVALID_HEX` / `ZLIB_CORRUPT`（均归 `SchemaChanged`），空串 `""` 由空集 `all` 为真进入 `decodeHex("")` 保留底层 `EMPTY_INPUT` 契约，与既有 `QrcDecoderTest` 完全兼容。
- **Base64 `INVALID_BASE64` 与双上限守卫一致性**（`QrcDecoder.kt:20, 87-113`）：
  - 与 Hex 路径共享三道独立上限：`DEFAULT_MAX_HEX_CHARS`（`4_000_000` chars，分配前拦截 → `INPUT_TOO_LARGE`）、`DEFAULT_MAX_INFLATED_BYTES`（`2 MiB = 2_097_152` bytes，基于 `input.length / 4 * 3 - padding` 在 `Base64.getDecoder().decode` 分配前拦截 → `OUTPUT_TOO_LARGE`）、`DEFAULT_MAX_DECODED_CHARS`（`2_000_000` UTF-16 chars，经共享 `decodeText` 严格 UTF-8 解码后独立拦截 → `OUTPUT_TOO_LARGE`）。
  - 长度非 4 倍数或 `Base64.getDecoder().decode` 抛 `IllegalArgumentException`（含非法字符、嵌入换行或错误 `=` 填充）统一返回 `INVALID_BASE64`（经 `classifyLyricsDecodeFailure` 映射为 `SchemaChanged`）。
  - `java.util.Base64` 自 Android API 26 起原生提供，低于 `:data` `minSdk = 29`，无运行期兼容风险。
  - `decodeBase64` 在 `MusicuLyricsTest.kt:171-176` 中已分别用 4,000,001 字符、700,000 汉字（2.1 MB > 2 MiB，字符数未超）和 2,000,001 ASCII 字符（字节未超，UTF-16 字符数超限）独立验证三条上限。

---

### 5. 取词链 — 通过

| 检查点 | 核对结果 | 代码定位 |
|---|---|---|
| 请求参数与 E3 §3 一致性 | 通过。`Common(ct = 19, cv = 2111)`；`Requests.lyrics(Lyrics(songId = trackId, qrc = 1, trans = 1, roma = 1, type = 1, crypt = 1))`；`module = "music.musichallSong.PlayLyricInfo"`、`method = "GetPlayLyricInfo"`、`songMid` 省略、`lrc_t`/`qrc_t`/`trans_t`/`roma_t` 为 `0`、`needSingingAnnotations = false` | `MusicuLyrics.kt:46-49`、`Wire.kt:39, 88-93`、`MusicuLyricsTest.kt:44-63` |
| 传输 / 会话 / 作用域沿既有模式、无新造传输栈 | 通过。复用 `AnonymousPost`、`wire`、`checked`、`Post.data(..., Operation.LYRICS)`；模块内 `MusicuLyrics(currentScope, authorized)` 对齐 `MusicuCatalog.kt:111-129` `PersonalGateway` 的代次绑定 `Post` 注入模式，失败不回落匿名通道 | `MusicuLyrics.kt:17-23, 43-50`、`Musicu.kt:15-68` |
| 切代丢弃与取消传播 | 通过。入口（L29）、网络返回后（L51）、交付前（L59）三次 `ensureActive()`；`checked`（`Musicu.kt:56-57`）显式透传 `CancellationException` 且不被 `catch (CatalogFailure)` 吞掉，也不写入 `SchemaGuard`；入口与交付前两次 `synchronized(this)` 校验 `currentScope() == scope`（含交付前校验 `guardScope == scope`），切代后不发送或丢弃旧结果返回 `STALE_SCOPE` 且不污染新代次熔断计数；锁内无挂起/IO 操作 | `MusicuLyrics.kt:29-39, 43-64`、`Musicu.kt:50-59`、`MusicuLyricsTest.kt:148-149, 178-194` |
| 错误分类与 `SchemaGuard` 真实接入 | 通过。三层状态码（envelope / `req_0` / 可选 `data.code`）均经 `Post.data` + `Classification.classify(Operation.LYRICS, ...)` 归类；解码/格式/回显失败均归 `ResultKind.SchemaChanged -> LyricsError.SCHEMA_CHANGED`；同一端口同一代次经 `SchemaGuard` 统计连续 3 首不同 `trackId` 的 `SchemaChanged` 后锁存 `paused = true`（后续直接返回 `SCHEMA_CHANGED` 不再发包，且锁存后即使并发在途成功请求归来也不解除锁存）；锁存前遇成功或非结构失败清零计数，附轨降级按 `ResultKind.Success` 不计失败，切代重建 `SchemaGuard` | `MusicuLyrics.kt:24-39, 60-63, 108-118`、`Classification.kt:29-39`、`MusicuLyricsTest.kt:135-169, 196-214` |

---

### 6. 共享文件纪律 — 通过

- `git show --name-status 4356ffd` 确认全量改动严格限定在 7 个允许文件内：
  - `domain/Ports.kt` 仅改动歌词段（`TimedWord`、`LyricLine`、`LyricsPort`），未触碰账号、目录或 `Snapshot`/`Library`；
  - 新建 `domain/Lyrics.kt`、`data/lyrics/MusicuLyrics.kt`、`data/lyrics/MusicuLyricsTest.kt`、`docs/t15-lyrics-contract.md`；
  - 仅小幅增量改动 `data/lyrics/QrcDecoder.kt`、`data/lyrics/QrcLyricsMapper.kt`，保留 `decodeHex`、`decodeHexToLines`、`toLibraryOrThrow` 与 2 参 `parseDecodedText` 兼容，既有 `QrcDecoderTest.kt` 零改动。
- 未改动 `Queue.kt`、`Player.kt`、`:ui`、`:playback`、`:app`、`:data` 下 `account`/`catalog`/`queue`/`protocol` 包或任何 Gradle / 锁文件。
- 装配点核实：确实仅有报告所列两处，且均位于 `data/src/main/kotlin/my/elyms/music/data/lyrics/MusicuLyrics.kt`：
  1. `public fun publicLyrics(currentScope: () -> AccountScope?): LyricsPort`（L17-18）
  2. `internal class MusicuLyrics(currentScope, authorized: (AccountScope) -> Post)`（L20-23）

---

### 7. 冒烟证据 — 通过

- `docs/t15-lyrics-contract.md:81-90` 仅记录 `songId=496097762` 的协议层成功状态、`songID` 匹配、三字段为 16 倍数十六进制及字符数表（`lyric: 6944`、`trans: 1888`、`roma: 4096`），**零歌词正文、零密文落盘**，并如实注明未对线上正文解码/计行、未验登录态/会员曲目/K80 真机。
- 三个字符数 `6944 / 1888 / 4096` 与 `design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md` §3.2(2) 实测记录完全一致。
- `MusicuLyricsTest.kt` 全部夹具均为自造合成文本（如「测试行一」「测试译文」「ce shi」），无任何真实歌曲歌词。

---

### 8. 文档一致性 — 通过

逐段对照 `docs/t15-lyrics-contract.md`（L1-90）与代码实现：
- 领域契约表（L9-22）：四态、`LyricsDocument` 构造与 `copy` 不变量、主轨 `words` 拼接与回落规则、附轨行级 `TimedLine`、三轨独立稳定升序（JVM `sortedBy` TimSort 稳定排序）均与 `Lyrics.kt` / `Ports.kt` / `MusicuLyrics.kt` / `QrcLyricsMapper.kt` 一致。
- 请求/作用域/解码（L24-36）：`publicLyrics`、`MusicuLyrics`、`comm.ct=19, cv=2111`、`Requests.lyrics` 参数、三层校验与 `data.songID` 核对、与 `docs/qrc-lyrics-decoder.md` §三 衔接、逐字段 Hex/Base64 独立探测、三道上限与 `Dispatchers.Default` 执行均逐项对应代码，无超前表述。
- 逐字段降级矩阵与纯音乐口径（L38-50）：6 行矩阵与 `lyricPayload` / `toResult` 行为一一吻合。
- 错误与暂停表（L52-67）：8 项 `LyricsError` 与 `retryable` 语义、`SchemaGuard` 3 首不同歌曲锁存与清零/切代重置规则均与 `MusicuLyrics.kt:108-118`、`Classification.kt` 完全吻合。
- UI 消费与 Fake 示例（L69-80）：`Fake` 代码片段与 `fun interface LyricsPort` 及 `LyricsDocument` 签名完全可编译对应；窗口时间换算指引与 T12 契约一致。

---

## 三、测试核对与反例/静态变异验证清单

> 本机未执行 Gradle，全量测试执行通过以 GitHub Actions run **`51046623774`**（`verify` success）为准；以下为对 `MusicuLyricsTest.kt` 全部 12 项测试及静态变异的逐项核对。

### 12 项新增测试核对

1. `requestAndThreeIndependentTracks`（L44）：断言请求 `comm`/`module`/`method`/`param`（含无 `songMid`、5 个 `=1` 参数）、三轨各自组装（主轨 QRC 逐字且乱序重排为升序、翻译 Hex-LRC、罗马音 QRC 降维为行级 `TimedLine`）及 `result.toString()` 脱敏。
2. `detectsBase64IndependentlyOfOtherFieldsAndResponseFlags`（L74）：断言响应带 `crypt=1, qrc=1` 时仍逐字段独立识别 Base64（含 UTF-8 BOM）与 Hex 混合，并验证 `QrcDecoder.decodeBase64` / `QrcLyricsMapper.decodePayload` 的 `toString()` 脱敏。
3. `malformedAuxiliaryFieldOnlyDropsThatTrack`（L91）：覆盖附轨 JSON 类型漂移（`{}`、`123`）、非法 Base64（`"!"`）、非法 Hex/zlib（`"0000000000000000"`），断言主轨与另一正常附轨不受影响。
4. `absentMainRetainsValidAuxiliaryButBrokenMainFails`（L103）：覆盖主轨缺键保留有效 `trans`、主轨空串保留有效 `roma`、主轨损坏即使有有效 `trans` 仍返 `SCHEMA_CHANGED`。
5. `emptyTracksAreNoLyricsAndEmptyDocumentsAreImpossible`（L112）：覆盖三轨空串、空白、主轨 `null` 均返 `NoLyrics`，以及空 `LyricsDocument` 和空白行构造抛 `IllegalArgumentException`。
6. `instrumentalRequiresOnlyAnExactUntimedMarker`（L122）：覆盖全/半角逗号 2 个正例与逐字时间、多行、子串变体、含有效翻译 4 个反例。
7. `transportClassificationAndCancellation`（L135）：覆盖 `IOException -> NETWORK(retryable=true)`、`SCHEMA_CHANGED(retryable=false)`、`ChallengeStopped`/`RegionDenied`/`Expired` 映射及 `CancellationException` 向上传播。
8. `rejectsAllThreeLevelsBeforeReadingLyrics`（L152）：覆盖外层 `code=1`、`req_0.code=1`、`data.code=1` 均返 `UNKNOWN`。
9. `malformedAndMismatchedResponsesFailClosed`（L160）：覆盖坏 JSON、缺 `req_0`、非对象 `data`、三键全缺、`lyric: false`、缺 `songID`、`songID` 不匹配、坏 Hex、坏 Base64、无时间戳 LRC、控制字符、尾部非法 Base64、非法 UTF-8 共 13 类反例全返 `SCHEMA_CHANGED`。
10. `base64PathLimitsInputBytesAndCharsSeparately`（L171）：独立验证 Base64 输入字符上限、2 MiB 解码字节上限与 2,000,000 UTF-16 字符上限。
11. `staleScopeCannotStartOrPublishAndInvalidIdNeverSends`（L178）：覆盖 `trackId=0 -> NEEDS_REVIEW` 不发包、在途切代丢弃结果返 `STALE_SCOPE`、已过期代次不发包。
12. `schemaGuardCountsDistinctSongsResetsOnSuccessAndIsolatesGenerations`（L196）：覆盖同曲重复去重、成功重置、3 首不同曲目锁存不再发包、切代解除锁存。

### 静态变异抽查（6 处）

| 编号 | 假想缺陷变异 | 预期拦截测试与断言 | 结论 |
|---|---|---|---|
| M1 | 省略请求 `crypt=1` 或改坏 `ct`/`cv` | `requestAndThreeIndependentTracks` L47-56 直接失败 | 能抓错 |
| M2 | 删除 `MusicuLyrics.kt:68` `songID` 回显比对 | `malformedAndMismatchedResponsesFailClosed` L164 `response("", id = 8L)` 失败 | 能抓错 |
| M3 | 直接整包反序列化 `LyricPayload` 导致坏附轨类型拖垮主轨 | `malformedAuxiliaryFieldOnlyDropsThatTrack` L94-99 失败 | 能抓错 |
| M4 | 删除 `MusicuLyrics.kt:92` `line.words.isEmpty()` 校验 | `instrumentalRequiresOnlyAnExactUntimedMarker` L128 逐字纯音乐反例失败 | 能抓错 |
| M5 | `decodeBase64` 去掉 UTF-16 字符数上限仅留字节上限 | `base64PathLimitsInputBytesAndCharsSeparately` L175 `"x".repeat(2_000_001)` 失败 | 能抓错 |
| M6 | `MusicuLyrics.kt:61` 删除交付前代次校验或切代不重置 `SchemaGuard` | `staleScope...` L191 / `schemaGuard...` L212 立即失败 | 能抓错 |

---

## 四、非阻断建议（供后续顺手补齐，不阻塞契约冻结）

1. **补几条轻量边界回归用例**（`MusicuLyricsTest.kt`）：
   - `Instrumental` 仅带有效 `roma` 附轨的反例（与 `trans` 反例对称）；
   - Base64 路径传入编码后的 QRC XML 被 `allowQrc = false` 拒收并返回 `SCHEMA_CHANGED` 的断言；
   - `SchemaGuard` 在锁存前遇非结构失败（如 `NETWORK`）清空计数的断言；
   - `currentScope()` 返回 `null`（登出态）时返回 `STALE_SCOPE` 且不发包、`LyricsDocument.copy(...)` 清空三轨抛 `IllegalArgumentException` 的断言。
2. **`LyricsDocument` 构造守卫可选加强**（`Lyrics.kt:24`）：与 `QueueItem` 口径一致，可考虑后续补充 `require(trackId > 0)`，防止调用方或 Fake 构造非法 `trackId <= 0` 的文档（当前 `MusicuLyrics` 入口已拦截 `trackId <= 0`，不构成运行期风险）。
3. **真实曲库纯音乐变体留观**：当前严格限定「纯音乐，请欣赏」及其英文逗号变体，完全符合本轮保守契约；待后续 K80 真机联调若实测确认 QQ 音乐高频返回「此歌曲为没有填词的纯音乐，请您欣赏」等固定文案，再在有样本证据后单开小修评估是否扩表。
4. **`QrcDecoder.decodeBase64` 直接调用入口防空白**（`QrcDecoder.kt:88`）：当前经 `QrcLyricsMapper.decodeField` 调用前已 `trim()` 且空串走 Hex 分支；若未来有直接调用 `decodeBase64` 的场景，可在方法内补 `val trimmed = input.trim(); if (trimmed.isEmpty()) return fail(EMPTY_INPUT)` 使语义自包含。
