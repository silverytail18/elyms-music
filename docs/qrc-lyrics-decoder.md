# C-11 QRC 歌词数据格式解码器小结（`:data` 纯 Kotlin）

- **裁决依据**：`design-draft-2026-12-21/DECISIONS-FINAL.md` C-11 / C-12（银拾 2026-12-21 批准）、`design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md` §3。
- **定位与边界**：纯文本数据格式解码组件，归属 `:data` 内部包 `my.elyms.music.data.lyrics`，零新增依赖，不修改 `:domain` 契约，不进入 `:rust-bridge` 音频 FFI，不涉及音频内容或账号权益。

---

## 一、文件位置与接口

| 文件 | 角色 | 核心接口 |
|---|---|---|
| `data/src/main/kotlin/my/elyms/music/data/lyrics/QrcTripleDes.kt` | QQ 定制 DES / 3DES-ECB 核心 | `QrcTripleDes.decryptBlocks(ByteArray)`、`encryptBlocks(ByteArray)`（单测回环用）、`desBlock(...)`（单块 KAT 验证用） |
| `data/src/main/kotlin/my/elyms/music/data/lyrics/QrcDecoder.kt` | `crypt=1` hex 解码链、双上限守卫与错误分类 | `QrcDecoder.decodeHex(hexCiphertext, ...): QrcDecodeResult`、`QrcFailureReason`、`QrcDecodeException`、`classifyLyricsDecodeFailure(...)` |
| `data/src/main/kotlin/my/elyms/music/data/lyrics/QrcLyricsMapper.kt` | QRC XML / LRC 线性安全解析及到既有结构的映射 | `QrcLyricsMapper.decodeHexToLines(...)`、`decodePayload(LyricPayload)`、`parseDecodedText(...)`、`toLibraryOrThrow(...)` |
| `data/src/test/kotlin/my/elyms/music/data/lyrics/QrcDecoderTest.kt` | 单块 KAT、合成 round-trip 与全失败模式单测 | 覆盖正常解码、hex 非法、密文篡改/截断、zlib 损坏、zip-bomb/双上限、UTF-8/控制字符、XXE/空输入与 `SchemaGuard` |

---

## 二、算法逐项来源对照表

| 环节 | 准确规格 | 与标准算法差异 | 来源与许可证 |
|---|---|---|---|
| **1. Hex 解码** | 去首尾空白；限制输入上限（默认 `4_000_000` chars）；拒绝空串、非 `[0-9a-fA-F]` 及长度非 16 的倍数（8 字节 DES 块对齐） | — | `QMusicWatch/QqQrcDecoder.kt`（Apache-2.0）、`QQMusicApi/algorithms/__init__.py`（GPL-3.0）；输入上限为本项目安全约束 |
| **2. QQ 定制 DES — S-Box** | 8 个 4×16 S-Box，其中 `S2[23] = 15`（0-based 行 1 列 7）、`S4[53] = 10`（0-based 行 3 列 5） | FIPS 46-3 标准值为 `S2[23] = 14`、`S4[53] = 1`（注：`E3-RESEARCH` §3.2(3) 原文误写标准值为 5 / 0，本次按 FIPS 46-3 与单块 KAT + 3DES `78 9C` 双重核实并修正） | `wangqr/QQMusicDES`（MIT）、`QMusicWatch/QqQrcDecoder.kt`（Apache-2.0）、`QQMusicApi/algorithms/tripledes.py`（GPL-3.0） |
| **3. QQ 定制 DES — PC-2** | C 半部（0..23）同标准 DES；D 半部（24..47）相对标准 DES 整体 +1 偏移，索引 39 值为 `57`（越出 56 位 CD 寄存器），恒取位 `0` | 标准 DES PC-2 D 半部为 `41..32`（范围 29..56） | 同上（单块 KAT 翻转位 57 即失配，已验证） |
| **4. QQ 定制 DES — 字节打包** | 64 位数据块与 64 位密钥均按两个 32 位小端整数加载/写回 `(w0 << 32) \| w1`，随后按高位优先（MSB-first）执行置换 | 标准 DES 按 64 位大端字节序读取 | 同上 |
| **5. 3DES 密钥与级联** | `K1 = "!@#)(*$%"`、`K2 = "123ZXC!@"`、`K3 = "!@#)(NHL"`；ECB 模式逐 8 字节块独立执行 **`DES_Decrypt(K3)` → `DES_Encrypt(K2)` → `DES_Decrypt(K1)`** | 不可用 JCE `DESede/ECB/NoPadding`（单测已显式断言标准 JCE DES 不匹配 KAT） | `wangqr/QQMusicDES`（MIT）、`QMusicWatch`（Apache-2.0）、`QQMusicApi`（GPL-3.0） |
| **6. 分组填充与流终止** | 不做 PKCS#7 去填充；解密字节直接送入 RFC 1950 zlib `Inflater(false)`，以 zlib 流结束标记与 Adler-32 校验终止（自动忽略流后的块对齐填充及尾随块，含 0 字节精确对齐情形） | 3DES-ECB 无 MAC：**流内损坏**（篡改或截断属于有效 zlib 流头/主体/Adler-32 范围内的密文块）报 `ZLIB_CORRUPT`；**流后填充或额外追加的整块尾随数据**在 `Inflater.finished()` 后被忽略、不报错（不承诺抗尾随追加的密码学完整性） | `QMusicWatch/QqQrcDecoder.kt`（Apache-2.0）、`QQMusicApi/algorithms/__init__.py`（GPL-3.0） |
| **7. Zlib 有界解压与严格 UTF-8** | 解压字节上限 `2 MiB`（`2_097_152` bytes）与 UTF-16 字符上限 `2_000_000` chars **独立校验、不等量换算**；严格 UTF-8（`CodingErrorAction.REPORT`）；移除可选 BOM（`\uFEFF`）；拒绝空文本、`U+FFFD` 及非 `\t`/`\n`/`\r` 控制字符 | — | `QMusicWatch`（Apache-2.0）、`YAQMC/qmapi/lyric.rs` 不可读拒显（GPL-3.0）、`E3-RESEARCH` §3.5 #4 |
| **8. QRC XML / LRC 映射** | 严格单向线性 $O(n)$ 扫描：属性提取、`&...;` 实体查找限定 12 字符候选窗口、逐字标记 `word(startMs,durMs)` 单向前向扫描（无回溯、无失败子串复制）、LRC 标签查找限定 32 字符窗口；拒绝 `<!DOCTYPE` / `<!ENTITY`（防 XXE）及实体偷渡控制字符；解析为 `:domain` 的 `LyricLine` / `TimedWord(startMs, startMs + durMs, text)`；单行含未标记后缀时保留完整行文本并仅将该行降级为行级时间轴（维持 `words` 非空时拼接恒等于 `text`，不捏造时间戳） | 无 Android XML 框架依赖，可在纯 JVM 单测执行 | QRC 语法见 `E3-RESEARCH` §3.4(2) 与 `QMusicWatch`（Apache-2.0） |

---

## 三、与既有歌词消费路径及 C-12 `Lyrics.crypt` 的衔接

1. **当前仓库现状**：`:domain` 已冻结 `TimedWord(startMs, endMs, text)`、`LyricLine(startMs, text, words: Snapshot<TimedWord>)` 与 `LyricsPort.lyrics(scope, trackId): Library<LyricLine>?`；`:data` 仅有协议 DTO `Requests.lyrics(Lyrics)` 与 `LyricPayload`，尚无 `LyricsPort` 实现。
2. **与 C-12 的分工衔接**：
   - C-12（分支 `verify-codex-crypt`，提交 `bab2d9e`）已在 `data/src/main/kotlin/my/elyms/music/data/protocol/Wire.kt` 的 `Lyrics` DTO 末尾增加可选字段 `val crypt: Int? = null`（沿用 `explicitNulls = false`，默认省略）。
   - 本分支未改动 `Wire.kt`，避免与 C-12 分支合并冲突。
   - 后续 T16-B 落地 `LyricsPort` 时，请求侧按如下方式调用：
     ```kotlin
     val req = Requests.lyrics(
         Lyrics(songId = trackId, qrc = 1, trans = 1, roma = 1, crypt = 1)
     )
     ```
     响应反序列化为 `LyricPayload` 后直接传入 `QrcLyricsMapper.decodePayload(payload)`：
     - 主歌词 `payload.lyric` 经 `QrcLyricsMapper.toLibraryOrThrow(scope, now(), decoded.lyric)` 转为 `Library<LyricLine>`（失败时抛 `QrcDecodeException` 并记录 `SchemaGuard`，绝不静默返回空歌词）；
     - `payload.trans` 与 `payload.roma` 按字段独立解码降级（为空串或 `null` 时返回 `null`；非空但损坏时仅该附属字段返回 `Failed`，不影响有效主歌词）。

---

## 四、错误分类映射表

所有解码/解析失败统一经 `classifyLyricsDecodeFailure` 委托至 `:data` 既有 `Classification.kt`：
`classify(Operation.LYRICS, Layer.DATA, code = null, signals = setOf(Signal.MALFORMED))` → **`ResultKind.SchemaChanged`**（`stopAutomatic = true`，可接入 `SchemaGuard` 连续 3 首不同曲目熔断）。

| `QrcFailureReason` | 触发条件 | `:data` `ResultKind` | 行为约定 |
|---|---|---|---|
| `EMPTY_INPUT` | 输入为空串或全空白 | `SchemaChanged` | 拒绝，不产出空歌词 |
| `INPUT_TOO_LARGE` | Hex 长度超出上限（默认 4M chars） | `SchemaChanged` | 分配字节数组前即拒绝 |
| `INVALID_HEX` | 含非 hex 字符、奇数长度或非 16 字符（8B 块）倍数 | `SchemaChanged` | 拒绝 |
| `ZLIB_CORRUPT` | 有效 zlib 流范围内的密文篡改/截断、非 zlib 数据、deflate 损坏、Adler-32 校验失败或要求预设字典（流后块填充及追加尾随整块在 `Inflater.finished()` 后忽略） | `SchemaChanged` | 拒绝 |
| `OUTPUT_TOO_LARGE` | 解压字节超 `2 MiB`（zip-bomb）或解码字符超 `2,000,000 chars` | `SchemaChanged` | 立即中止并拒绝 |
| `INVALID_UTF8` | 解压字节非合法 UTF-8（严格模式） | `SchemaChanged` | 拒绝，不静默替换 `U+FFFD` |
| `UNREADABLE_TEXT` | 解压结果为空、全空白、含 `U+FFFD` 或含非 `\t`/`\n`/`\r` ASCII 控制字符 | `SchemaChanged` | 拒绝 |
| `INVALID_QRC_FORMAT` | 含 `<!DOCTYPE`/`<!ENTITY`、实体偷渡控制字符、非 QRC XML/LRC 或解析出 0 条有效时间轴歌词 | `SchemaChanged` | 拒绝，不产出空 `Snapshot` |
