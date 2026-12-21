# 修订说明 F5：关闭 R2 阻断四并落实两项附带建议（V5 QRC 歌词映射）

- **对应复核**：`REVIEW-R2-codex-on-v3v4v5.md` §5（阻断四 + 两项建议）
- **工作区分支**：`silverytail18/verify-agy-decoder`（基于既有提交 `5669e28`、`0d55102` 增量修订）
- **新增依赖**：无

---

## 一、阻断四修复（消除 `QrcLyricsMapper.kt` 平方级扫描）

1. **XML 实体查找限定候选窗口（原 `QrcLyricsMapper.kt:146-151`）**：
   - 将 `raw.indexOf(';', i + 1)` 改为在 `minOf(i + MAX_ENTITY_SCAN_LEN, n - 1)`（12 字符窗口）内扫描分号，且遇下一个 `&` 立即提前终止；不再扫描剩余全文，单个 `&` 最多探测 12 个字符。
2. **QRC 逐字标记改为严格单向前向扫描（原 `QrcLyricsMapper.kt:229-264`）**：
   - 移除 `body.indexOf(')', i + 1)` 与失败候选的 `body.substring(i + 1, close)` 复制；
   - 遇 `(` 时用前向指针 `j` 直接线性累加十进制 `startVal` / `,` / `durVal` / `)`（内置 `Long` 溢出检测）；
   - 匹配失败时因 `(i + 1) until j` 内仅含数字与至多一个 `,`（绝不含 `(`），直接推进 `i = if (j < n && body[j] == '(') j else j + 1`（保留 `body[j] == '('` 供下一轮作为新起点，如 `Foo(12(1000,400)`），保证全串单字符至多访问 2 次，严格 $O(n)$。
3. **LRC 时间标签查找同步限窗**：
   - 将 `parseLrcLines` 的 `]` 查找限定在 `MAX_LRC_TAG_SCAN_LEN = 32` 字符窗口内（遇 `[` 提前终止），避免超长未闭合 `[...]` 触发大子串复制。
4. **文档与实现对齐**：
   - 同步更新 `docs/qrc-lyrics-decoder.md` §二第 8 行，与单向线性扫描及窗口上限实现一致。

---

## 二、两项附带建议处理

1. **建议 ①（流内损坏 vs 流后填充/尾随追加）**：
   - 更新 `docs/qrc-lyrics-decoder.md` §二第 6 行与 §四 `ZLIB_CORRUPT` 说明，明确区分「有效 zlib 流内篡改/截断报 `ZLIB_CORRUPT`」与「流后块对齐填充或追加整块在 `Inflater.finished()` 后忽略（3DES-ECB 无 MAC，不承诺抗尾随追加）」；
   - 在 `QrcDecoderTest.kt` 新增 `ignoresTrailingAppendedCiphertextBlockAfterCompletedZlibStream`，构造在有效密文后追加整块 8 字节加密块的样本并断言其按预期返回原明文。
2. **建议 ②（已有逐字标记时末尾无标记文本处理规则）**：
   - 明确规则：**保留完整行文本 + 仅将该行降级为行级时间轴**。当某行 QRC 已解析出逐字标记且 `textStart < body.length`（存在未标记后缀）时，将已解析字文本与未标记后缀拼合为 `LyricLine.text`（不丢弃文本），并将该行 `words` 设为 `Snapshot(emptyList())`（不捏造未在源数据中出现的字级时间戳），维持「`words` 非空时拼接恒等于 `LyricLine.text`」的不变式，且同曲其余格式完整的逐字行保持逐字时间轴；
   - 已落码于 `QrcLyricsMapper.kt`（`ParsedQrcBody` 与 `parseQrcContentLines`）并更新 `docs/qrc-lyrics-decoder.md` §二第 8 行。

---

## 三、补测清单（`QrcDecoderTest.kt`）

1. `scalesLinearlyOnLongMalformedEntitiesParensAndLrcTags`：
   - 经内置 `ScanCounter` 对 5× 规模输入（`12_000` vs `60_000`）验证以下长畸形样本的扫描步数上界（`<= 4 * N + 512`）与线性增长比（`< 6.5`，显著区分平方级 `25x`）：
     - 未闭合 `&` 洪峰（`"&".repeat(n)`）与 11 字符伪实体重复（`"&aaaaaaaaaa".repeat(n / 11)`）；
     - 未闭合 `(` 洪峰（`"(".repeat(n)`）、嵌套 `(` 加单个尾 `)`（`"(".repeat(n) + ")"`）及半截 `(123,` 重复；
     - 超长 LRC 未合法闭合标签 `[aaa...a]`（验证有界窗口下步数恒定 `<= 64`）。
2. `ignoresTrailingAppendedCiphertextBlockAfterCompletedZlibStream`：
   - 验证在有效 QRC 密文后追加完整 8 字节加密块时，解码按 `Inflater.finished()` 边界忽略尾随块并成功输出原 QRC XML。
3. `preservesTrailingUntaggedTextByDegradingOnlyThatLineToLineLevelTiming`：
   - 验证单行含未标记后缀（`Hel(0,400)lo(400,400) world`）时保留完整文本 `"Hello world"` 且仅该行降级为行级时间轴；
   - 同用例兼验数字紧接下一 `(` 的前向边界（`Foo(12(1000,400)Bar(1400,400)` → `"Foo(12"` + `"Bar"`）以及其余规范逐字行不受干扰。

---

## 四、验证状态

- 本地按项目红线未运行 Gradle；已用 Python 复刻修改后的 `QrcLyricsMapper` 逻辑验证全部新增回归用例与扫描步数线性比，并对全部 Kotlin 文件执行词法/括号匹配检查通过；待 GitHub Actions 单测与复核闭环。
