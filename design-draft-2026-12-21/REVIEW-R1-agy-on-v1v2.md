# 复核意见 R1（agy 复核 Codex 的 V1 与 V2 提交）

- **复核对象**：
  - **V1（任务一 C-12 + 任务四 musicid 审计）**：分支 `silverytail18/verify-codex-crypt`，提交 `bab2d9e`、`46afac3`、`eccb476`（基于本地 `210f924`，共 9 个文件，+126 / -6）。说明：C-11 解码器被 Codex 拒派、不在 V1 范围，按简报未因此判 V1 不合格。
  - **V2（任务二搜索攻坚 + 任务三 sip 根路径验证）**：分支 `silverytail18/verify-codex-search`，提交 `3b88af9`、`607d911`（基于 `da41ec0`，共 4 个文件，+188 / -23）。
- **复核方式**：只读静态复核（未修改被审工作区，未 cherry-pick 被审提交，未运行 Gradle，未触碰凭据，未发线上业务请求；新增单测待 GitHub Actions 执行实证）。
- **复核结论**：**通过**（阻断项 **0**；非阻断建议 **6**）。

---

## 一、逐项复核结论

### V1-1. Lyrics DTO 的 `crypt` 字段 — **通过**

- **核对范围**：`bab2d9e`（`data/src/main/kotlin/my/elyms/music/data/protocol/Wire.kt:92`、`data/src/test/kotlin/my/elyms/music/data/protocol/WireTest.kt:48-56`、`docs/protocol-field-map.md:18`）。
- **核对结果**：
  1. **可选与缺省省略**：`Lyrics` 构造函数末尾新增 `val crypt: Int? = null`；`wire`（`Wire.kt:9-13`）配置 `encodeDefaults = true` 且 `explicitNulls = false`。在 `kotlinx.serialization-json 1.7.3` 下，`explicitNulls = false` 会抑制值为 `null` 的字段输出（与同文件 `Common` 及 `Lyrics.songId`/`songMid` 机制一致），未传 `crypt` 时请求 JSON 省略 `"crypt"` 键。
  2. **类型与序列化口径**：`Int?` 在显式传 `crypt = 1` 时序列化为 JSON 整数 `"crypt":1`，与参考实现 `QQMusicApi/qqmusic_api/modules/lyric.py`（显式传整数 `1`）及裁决 C-12 一致；`LyricPayload` 未强加必填字段，借助 `ignoreUnknownKeys = true` 兼容响应带 `"crypt":1`。
  3. **既有测试兼容性（静态核对）**：`WireTest.kt` 既有调用 `Lyrics(songId = 1, qrc = 1)`、`Lyrics(songMid = "m")` 均使用命名参数且不破坏任何断言；新增 `optionalLyricsCryptIsNumericAndRequestOnly` 覆盖缺省省略、显式 `"crypt":1` 序列化与往返、以及响应侧含 `"crypt":1` 的忽略兼容，导入与符号静态无误。`docs/protocol-field-map.md:18` 同步登记了 C-12 修订口径。

### V1-2. `musicid` 审计文档与边界单测 — **通过**

- **核对范围**：`eccb476`（`docs/musicid-boundary-audit.md:1-14`、`data/src/test/kotlin/my/elyms/music/data/protocol/IdBoundaryTest.kt:1-62`、`data/src/test/kotlin/my/elyms/music/data/account/CandidateVerifierTest.kt:21-27`、`data/src/test/kotlin/my/elyms/music/data/catalog/AccountCatalogTest.kt:60-71`）。
- **核对结果**：
  1. **Long 使用点清单覆盖度**：
     - **解析与领域模型**：清单准确覆盖 `Session.musicid`、`Creator.musicid`、`QrRequests`/`QrExchange.musicid`/`QrLoginMachine`、`CandidateVerifier`、`AccountCatalog`、`Lyrics.songId`、`LyricPayload.songID`、`Directory.id`、`Song.id`、`Page.disstid`、`MusicuCatalog`（歌单详情入口 `toLongOrNull` 正数校验，其余列表保持文本键）。全仓对照确认无 `Long -> Int/Double` 窄化。
     - **序列化与错误分类**：已核对 `kotlinx.serialization 1.7.3`（与 `gradle/libs.versions.toml:5` 一致）的流式解析（`decodeFromString`）与 JSON 树解析（`parseToJsonElement` + `decodeFromJsonElement`）两条路径；核对 `kotlinx.serialization` v1.7.3 上游源码（`AbstractJsonLexer.consumeNumericLiteral` 与 `TreeJsonDecoder.decodeTaggedLong`）确认：`wire` 即使未开启 `isLenient` 也同时解析未加引号与带引号的合法 64 位十进制整数，并在 `9223372036854775808`、`""`、`null` 上抛出 `JsonDecodingException`（`SerializationException` 子类），由 `AccountCatalog.read`（`AccountCatalog.kt:51-53`）与 `Musicu.checked`（`Musicu.kt:55-56`）映射为 `ResultKind.SchemaChanged`。
     - **存储、缓存键与 SQL**：核对 `AccountScope`、`Active`、`SealedRow`、`Sealing.kt:61`（`writeUTF(accountKey)` 写入 GCM AAD）、`Playlist`/`Track` 与 `CatalogUiState.kt:39`（`catalogRowKey` 字符串拼接）均无窄化；全仓检索确认当前无 SQL/Room/SQLite/DataStore 表或持久化数值键。（注：两处未显式列出的次要 Long 使用点见下方非阻断建议 #2。）
  2. **边界单测真实覆盖度（静态核对）**：
     - **19 位最大值（`Long.MAX_VALUE = 9223372036854775807`）**：`IdBoundaryTest.maxIdSurvivesRequestsAndResponses` 覆盖 7 个请求/响应 DTO 往返；`rawLongFieldsPreserveSignedValues` 覆盖未引号/引号双路径；`CandidateVerifierTest.requiresExactPositiveDecimalAccount` 与 `AccountCatalogTest.exactMaxCreatorMatchesAndOverflowIsSchemaChanged` 覆盖账号核验与目录归属比对。
     - **超长溢出（`9223372036854775808`）**：`IdBoundaryTest.invalidTokensFailInsteadOfWrapping`、`AccountCatalogTest.exactMaxCreatorMatchesAndOverflowIsSchemaChanged`（映射到 `SchemaChanged`）、`QrLoginMachineTest.invalidAccountStopsBeforeExchange`（交换前中止）均有显式断言，且区分未引号与带引号 token。
     - **负值/零值（`-1`、`0`）**：`IdBoundaryTest` 确认原始 DTO 层保留有符号值，`CandidateVerifierTest` 与 `QrLoginMachineTest` 确认身份层拒绝 `0` 和 `-1`。
     - **空值/缺失（`""`、`null`、`{}`）**：`IdBoundaryTest` 覆盖 `""`/`null` 拒收、缺失 `musicid`（含仅传 `str_musicid` 时不回退替代）、缺失 `songID` 拒收及 `Lyrics()` 二选一约束；`QrLoginMachineTest` 覆盖 `""` 在交换前中止。
     - 全部新增测试文件导入、作用域及 JUnit 4 实例隔离性静态核对无误。

### V1-3. 扫码交换 `"+7"` / `"07"` 折叠修复 — **通过**

- **核对范围**：`46afac3`（`data/src/main/kotlin/my/elyms/music/data/protocol/QrWire.kt:20-26`、`data/src/test/kotlin/my/elyms/music/data/account/QrLoginMachineTest.kt:13-15,67-76`）。
- **核对结果**：
  1. **修复正确性**：`QrRequests.exchange` 改为 `val account = requireNotNull(raw.toLongOrNull())` 与 `require(account > 0 && account.toString() == raw)`。仅当 `raw` 为规范 ASCII 正十进制 `Long` 字符串（无前导零、无 `+`、无空白、无非 ASCII 数字、不溢出且 `> 0`）时通过，数学上充要。
  2. **对齐 `QrLoginMachine` 精确比较的说法成立**：`QrLoginMachine.kt:158` 在交换后校验 `candidate.account == request.req_0.param.musicid.toString()`，`CandidateVerifier.kt:28` 亦要求 `creator.musicid.toString() == evidence.account`。修复前 `toLong()` 会将 `"+7"`/`"07"` 静默折叠为 `7L` 并实际发出 `gateway.exchange`；修复后 `QrRequests.exchange` 在 `execute()` 的 `try` 块内（`QrLoginMachine.kt:137`）先于 `redeem()` / `gateway.exchange()` 抛出 `IllegalArgumentException`，统一落入 `Interrupted` 且 `gateway.exchanges == 0`、`vault` 未提交。
  3. **回归风险**：全仓检索确认 `QrRequests.exchange` 仅由 `QrLoginMachine.kt:137` 与 `IdBoundaryTest.kt:15` 调用，无调用方依赖 `NumberFormatException` 具体子类或非规范 `qqmusic_uin`（真实账号本即无 `+` 或前导零，且 `CandidateVerifier` 已拒绝非规范字符串）。新增单测 `invalidAccountStopsBeforeExchange` 覆盖 `"07"`、`"+7"`、`""`、`"0"`、`"-1"`、`"9223372036854775808"`，`confirmation()` 默认参数向后兼容既有测试，无回归风险。

### V2-4. 搜索参数修正与 S2 §5 证据一致性 — **通过**

- **核对范围**：`3b88af9`（`data/src/main/kotlin/my/elyms/music/data/protocol/Musicu.kt:41-42`、`data/src/main/kotlin/my/elyms/music/data/catalog/MusicuCatalog.kt:40-41,55-63`、`data/src/test/kotlin/my/elyms/music/data/catalog/MusicuCatalogTest.kt:31-103`）与 `607d911`（`design-draft-2026-12-21/S2-EVIDENCE-DRAFT.md:25-155`）。
- **核对结果**：
  1. **代码与 S2 §5 证据完全一致**：
     - `Call<T>.body(ct: Int = 24)` 保持其余匿名/个人/播放调用默认 `ct=24, cv=0, format="json"`，仅 `MusicuBrowse.search` 传入 `ct = 11`（对齐 §5.1 与 §5.3 的 M 组合）。
     - `Category.SONG -> 7 to "item_song"` 传入 JSON 数字 `7`（`put("search_type", type)`），歌手/专辑/歌单沿用 `1`/`2`/`3`；四类主键与标题提取（`MusicuCatalog.kt:15-23`）与 §5.3 实测字段（`item_song.id/title/name`、`singer.singerMID/singerName`、`item_album.albummid/name`、`item_songlist.dissid/dissname`）逐一吻合。
     - `items.isEmpty() && "is_filter" in meta && meta.number("is_filter") < 0` 抛出 `CatalogFailure(ResultKind.ObservedUnknown)`（且不被 `checked` 吞掉），区分全层 `code=0` 下的过滤空页（`is_filter=-2/-9`）与正常无匹配空页（`is_filter=0`，如 52 号对照），字段缺省时保持原逻辑；调用/数据层 `2001` 仍先由 `post.data(..., Operation.SEARCH)` 走协议层分类为 `ObservedUnknown`。
  2. **单变量对照结论编码准确**：
     - `ct` 单变量回切（23→24、25→26、57→58、06→15）证实 `ct=11` 对匿名非空的决定性作用；`search_type` 单变量切换（24→34 改数字 `0`、35→40 改字符串 `"7"`）均返回 `0/2001/0`，证实数字 `7` 必要；`cv=20090008`（46）回空 `is_filter=-9` 证实保留 `cv=0` 合理；UA/Referer/searchid/remoteplace/grp/highlight/g_tk 等对照（36–49）证实无需增加多余字段或改头。
     - 核对 §5.3 逐请求表统计：共 59 条 POST（42 非空、17 空页，含 22/34/40/59 四次 2001 且遇 2001 即结束批次不重试）+ §5.4 1 次 HEAD = 60 次，与 §5 摘要完全自洽。
  3. **归因克制、无越界定论**：§5.1–§5.4 明确限定为当前出口与时段观察（K80 与真实账号尚未验收），未将 `2001` 或负 `is_filter` 定性为地区/权限/特定拒绝原因，未宣称 `ct=11` 是唯一解，明确写明 `search_type=7` 可能命中歌词且不保证与类型 `0` 召回排序一致，并在 `MusicuCatalog.kt:40,61` 注释中保持同样克制。
  4. **单测静态核对**：`MusicuCatalogTest.kt` 新增 4 个测试覆盖四类实测行结构与 `comm`/`req_0` 请求校验、歌手末页（`nextpage=-1`）、调用层/数据层 `2001` 拒收、以及 `is_filter=-2/-9` vs `0` 区分；其中 `anonymousSearchUsesMobileProfileAndMapsRealRowShapes` 使用的局部 `data class Sample` 经核对 `JetBrains/kotlin v2.0.21` 编译器源码（`ModifierCheckerHelpers.kt:210` `DATA_KEYWORD` 允许 `KotlinTarget.LOCAL_CLASS`，且 `FirLocalEntityNotAllowedChecker` 仅禁止局部 `object`/`interface`）为合法语法。

### V2-5. 夹具脱敏与 sip 证据合规 — **通过**

- **核对范围**：`3b88af9`（`MusicuCatalogTest.kt:31-103`）与 `607d911`（`S2-EVIDENCE-DRAFT.md:50-155`）。
- **核对结果**：
  1. **四类非空夹具脱敏合规**：`MusicuCatalogTest.kt` 的四类样本（`item_song`/`singer`/`item_album`/`item_songlist` 及末页样本）全部使用合成占位 ID（`101`/`"s"`/`"artist-mid"`/`102`/`"album-mid"`/`"303"`/`"a"`–`"c"`）与占位文本（`"short"`/`"track"`/`"artist"`/`"album"`/`"mix"`/`"one"`–`"three"`），仅保留实测字段名、类型结构与公开汇总计数（`999`/`200`/`849`/`300`/`13`），无任何凭据、Cookie、`musickey`、`vkey`/`ekey`、URL、真实用户账号或原始响应转储。
  2. **S2 §5.3 记录脱敏合规**：不记录 `searchid` 具体值（仅标「有/空」），仅记录公开元数据字段名与条数，零凭据、零原始响应。
  3. **sip 证据合规（§5.4）**：仅对根路径 `https://isure.stream.qqmusic.qq.com/` 发起 1 次 `HEAD`（HTTP/2 403、`content-length: 0`、TLS 校验 0 及公开证书主体/有效期），明确声明未发 GET、未跟跳转、未访问任何媒体文件、仅证主机可达而非媒体可用或非空 `sip` 已验，完全符合红线。

### V2-6. 零新增依赖与提交规范 — **通过**

- **核对范围**：V1（`bab2d9e`、`46afac3`、`eccb476`）与 V2（`3b88af9`、`607d911`）全部变更清单与 commit message。
- **核对结果**：
  1. **新增依赖为零**：V1 与 V2 均未修改 `gradle/libs.versions.toml`、任何 `build.gradle.kts`、`*.lockfile` 或 `gradle/verification-metadata.xml`，亦未引入任何新外部包导入。
  2. **提交粒度与信息合规**：5 个提交均遵循 Conventional Commits 风格、职责清晰单一（V1 分拆 C-12 DTO / 扫码折叠修复 / 边界单测与审计三提交；V2 分拆搜索代码与测试 / S2 证据文档两提交），无凭据或敏感内容入库，无许可证违规复制。

---

## 二、非阻断建议（共 6 项，不阻塞通过）

1. **V1 集成合并注意（基线差异）**：V1 基线为本地 `210f924`，该提交与 `origin/impl/e3-source`（`da41ec0`）在 `data/src/` 与 `docs/` 下内容完全一致（`git diff 210f924 da41ec0 -- data/src docs/` 为空），但并非 `da41ec0` 的严格 git 祖先；集成至 `impl/e3-source` 时请直接 `cherry-pick bab2d9e 46afac3 eccb476` 到 `da41ec0` 之上，避免合并带入旧分支历史。
2. **`docs/musicid-boundary-audit.md` 两处次要 Long 点补注**：
   - `data/src/main/kotlin/my/elyms/music/data/protocol/PlaybackApi.kt:20`（`detail(id: Long)`）与 `source/src/main/kotlin/my/elyms/music/source/PlaybackResolver.kt:18,25-26,99`（`trackId: Long`、`field("id")?.toLongOrNull()`）同样处理 64 位歌曲 ID（已核对均无窄化），建议后续顺手补入审计表。
   - `ui/src/main/kotlin/my/elyms/music/ui/catalog/CatalogUiController.kt:34,94,111` 存在内存级歌单缓存 `mutableMapOf<Long, Playlist>()`（使用 `Long` 无窄化，且随 `AccountScope` 切换清空）；审计表「未发现相关 SQL 表或数值缓存键」对 `musicid` 与持久化缓存成立，建议表述细化为「未发现相关 SQL 表、持久化缓存或窄化数值键（UI 内存歌单索引 `cachedPlaylistsById` 使用 `Long` 键）」。
3. **T16-B 接入 `Lyrics.crypt` 的调用契约提醒**：C-12 落地选择了 `crypt: Int? = null`（缺省省略）而非 `E3-RESEARCH-webview-lyrics.md` §3.5 原草案的默认 `1`，保证了既有协议向后兼容；后续 T16-B 落地歌词获取时须显式传 `crypt = 1`，并在 `S2-EVIDENCE-DRAFT.md` §3 同步更新「T02 DTO：Lyrics 请求加 `crypt` 字段」状态为已落地。
4. **边界单测可选补强**：`CandidateVerifierTest.requiresExactPositiveDecimalAccount` 可顺带补测 `"+7" to 7L`（当前已测 `"0$max"`，`QrLoginMachineTest` 已同时覆盖 `"+7"` 和 `"07"`）；`IdBoundaryTest` 可视需要补充 `Long.MIN_VALUE` 边界。
5. **`MusicuCatalog.search` 两个边角行为可补单测/留意**：
   - `MusicuCatalogTest` 可补 1 个「空页且 `meta` 缺 `is_filter` 字段」用例，锁定 S2 §5.1 所述「字段缺省维持原逻辑」分支。
   - `MusicuCatalog.kt:62` 当前以 `"is_filter" in meta && meta.number("is_filter") < 0` 判定，若上游偶发显式返回 `"is_filter": null` 会经 `number()` 报 `SchemaChanged`（保守 fail-closed，合理）；若未来需将显式 `null` 视同缺省，可改为 `meta["is_filter"]?.let { it !is JsonNull } == true`。
6. **S2 签收项第 2 条勾选状态口径**：`S2-EVIDENCE-DRAFT.md:48` 已将非空搜索勾选为 `[x]` 并注明「待交叉复核」；待本轮复核集成且 GitHub Actions 绿灯后，再同步更新 `OPEN-ISSUES.md` 第 2、6、7、12 项状态（正式签收仍按 S2 顶部与 §4 要求等待 K80 真机与真实账号全量验收）。
