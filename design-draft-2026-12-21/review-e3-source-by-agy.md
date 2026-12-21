# E3 复核意见 R1（agy 复核 Codex 的 T07 + T09）

- **复核对象**：`46acced..210f924`（本分支对应提交：`2bc9841` T07 匿名/个人目录与权益决策、`210f924` T09 匿名取址与官方试听，对应简报所指原提交 `9866d90` / `0051279`；共 16 个文件，+659 / -1）
- **证据报告**：`docs/e3-source.md`
- **构建证据**：GitHub Actions `verify` 运行号 `50810420329`、`50810420770` 均 `success`（按红线本机未跑 Gradle，亦未发任何真实请求补测）
- **复核结论**：**通过**（阻断项 **0**；非阻断建议 **6**；附核对清单与运行号 `50810420329` / `50810420770`）

---

## 一、逐项核对清单

### 1. 越层依赖与模块边界 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| `:domain` 零协议/敏感泄漏 | 新增 `Category`、`CatalogItem`、`BrowsePage`、`BrowsePort`、`Quality`（封顶 `SQ`，符合 `DECISION.md`）、`Refusal`、`Downgrade`、`Availability`、`MusicCatalog` 均为纯领域类型，无 `mid`/`disstid`/`purl`/`vkey`/`ekey`/`sip`/`pay_play`/`switch` 等协议字段，无带票 URL 或凭据类型；`:domain` 无项目依赖 | `domain/src/main/kotlin/my/elyms/music/domain/Browse.kt:1-23` |
| 带票 URL 与票据不出 `:source` | 音频取址 URL 拼装（`address()`）、`Ticket`、`Resolution`、`PlaybackResolver` 均为 `:source` 内部 `private`/`internal`；`Ticket` 为普通 `internal class`（非 `data class`，避免 `toString()` 意外泄漏 `uri`/`vkey`/`ekey`）；`:data` 的 `PlaybackApi` 仅提供窄传输能力，不拼地址、不持久化 | `source/src/main/kotlin/my/elyms/music/source/PlaybackResolver.kt:11-12,59-73`、`data/src/main/kotlin/my/elyms/music/data/protocol/PlaybackApi.kt:10-29` |
| 模块依赖方向 | 仅 `:source` 依赖 `:data`（及 `:app` 装配层）；`:ui`/`:playback`/`:rust-bridge`/`:source-api` 均不依赖 `:data` 或 `:source` | `source/build.gradle.kts:24-31`、`data/build.gradle.kts:25-32` |

### 2. 敏感输出与脱敏 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 日志与异常无敏感信息 | 新增代码零日志输出；`CatalogFailure(kind)` 与 `PlaybackFailure(reason)` 仅携带分类枚举，不附带原始响应、URL、vkey、ekey、guid 或 uin | `data/src/main/kotlin/my/elyms/music/data/protocol/PlaybackApi.kt:8`、`source/src/main/kotlin/my/elyms/music/source/PlaybackResolver.kt:14` |
| 测试夹具全合成 | `MusicuCatalogTest`、`PlaybackApiTest`、`EntitlementsTest`、`PlaybackResolverTest` 均使用合成占位值（`"demo"`、`"synthetic"`、`"fake"`、`example.invalid` 等），无真实凭据、带票 URL、真实 uin/guid 或音频样本 | `data/src/test/kotlin/my/elyms/music/data/catalog/MusicuCatalogTest.kt:1-80`、`source/src/test/kotlin/my/elyms/music/source/PlaybackResolverTest.kt:1-74` |
| 证据文档脱敏 | `docs/e3-source.md` 仅记录端点、时间戳、分页条数、字段名、状态码 `0`、试听元数据区间与公开主机 `https://isure.stream.qqmusic.qq.com/`，未包含完整带票 URL、票据或账号标识 | `docs/e3-source.md:1-28` |

### 3. 异常、回滚与错误分类对齐 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 与既有 `Classification` 对齐 | 外层/调用/数据/条目均经 `classify()` 判定：`451` / `regionDenied` -> `RegionDenied`（`Refusal.REGION`）；`429` -> `ChallengeStopped`（`Refusal.CHALLENGE`）；播放 `104003` 与搜索 `2001` -> `ObservedUnknown`（`Refusal.UNKNOWN`）；空地址 -> `NeedsReview`（`Refusal.UNCONFIRMED`）；未知码不推定为付费或地区 | `data/src/main/kotlin/my/elyms/music/data/protocol/Musicu.kt:28-36,44-47,62-68`、`data/src/main/kotlin/my/elyms/music/data/protocol/PlaybackApi.kt:32-46`、`data/src/main/kotlin/my/elyms/music/data/protocol/Classification.kt:11-27` |
| 不自动重试与防重定向 | `AnonymousPost` 显式禁用 `followRedirects(false)` 与 `retryOnConnectionFailure(false)`，设 15s 超时及 8 MiB 响应体上限；协程 `CancellationException` 在 `checked` 中正确透传，不被吞成 `SchemaChanged` | `data/src/main/kotlin/my/elyms/music/data/protocol/Musicu.kt:20-21,35,57-59` |
| 安全边界校验 | `mid`/`media_mid` 限定 `[A-Za-z0-9]{1,64}`；`purl` 校验 `substringBefore('?') == file` 且禁 `#` 与 `\`；非空 `sip` 仅允许 `https://[a-zA-Z0-9-]+\.stream\.qqmusic\.qq\.com/`（拒绝明文 HTTP 与外部域名）；任何不安全或未知响应单次即停且 `ticket == null` | `source/src/main/kotlin/my/elyms/music/source/PlaybackResolver.kt:43-46,59-73,76-89`、`source/src/test/kotlin/my/elyms/music/source/PlaybackResolverTest.kt:49-68` |

### 4. 权益分类反例核查 — 通过

| 边界组合 | 预期行为 | 实际代码行为 | 定位 |
|---|---|---|---|
| 免费曲（`pay_play=0`）但带 `size_try > 0` 与有效试听区间 | 不判试听，按匿名封顶请求 `C400` 整曲 | `select()` 仅在 `track.paid == true` 走试听分支，免费曲返回 `Full(STANDARD, ...)` | `Entitlements.kt:20-30`、`EntitlementsTest.kt:25`、`PlaybackResolverTest.kt:22-32` |
| 付费曲（`pay_play=1`）带有效试听区间 | 请求 `RS02` 官方试听 | 返回 `Plan.Request(Preview(begin, end))` -> `RS02<media>.mp3` | `Entitlements.kt:20`、`PlaybackResolver.kt:50` |
| 付费曲（`pay_play=1`）无试听或区间非法（`size_try=0` / `end<=begin` / `begin<0`） | 取址前拦截为 `PAYMENT` | `clip = null` -> `Plan.Stop(Refusal.PAYMENT)`，不发 `locate` | `PlaybackResolver.kt:38-39`、`PlaybackResolverTest.kt:41-47` |
| 整曲请求但服务端响应带 `preview=1/true` | 降为试听；若缺有效区间则停 | `resolveItem` 以 `data.flag("preview") \|\| item.flag("preview")` 覆写并要求 `track.preview != null`，否则 `UNCONFIRMED` | `PlaybackResolver.kt:84-85`、`PlaybackResolverTest.kt:35-38` |
| `regionDenied` / `action.switch` 位 27（`0x8000000L`）与试听共存 | 地区 > 下架 > 付费/试听，优先拒绝且不发取址 | `metadata()` 与 `select()` 均按 `REGION` -> `REMOVED` -> `PAYMENT/Preview` 顺序拦截 | `PlaybackResolver.kt:24,29`、`Entitlements.kt:18-20`、`EntitlementsTest.kt:19-25` |
| 匿名请求高档音质（如 `SQ`）与高档缺档 | 匿名封顶 `STANDARD`（`ACCOUNT_LIMIT`）；有权限时缺档降级（`TIER_UNAVAILABLE`）；全 0 停（`MISSING`） | `ceiling` 默认 `Quality.STANDARD`；按 `SQ -> HQ -> STANDARD` 扫描跳过 `0L` | `Entitlements.kt:17,21-31`、`EntitlementsTest.kt:11-16` |

### 5. 简报五项重点专项核对 — 通过

1. **`docs/e3-source.md` 实测陈述与代码一致性 — 一致**
   - `comm`（`ct=24, cv=0, format="json"`）、`UA`/`Referer`、`RS02`/`preview` 判试听、`size_try` 不判试听、缺有效区间即停、`action.switch` 位 27 判疑似下架、空 `sip` 回退 `https://isure.stream.qqmusic.qq.com/`、HTTP 451 按地区限制停、未知 `104003`/空地址不重试且不推定付费、各列表按实际返回行数推进分页、匿名封顶标准，均与代码逐一吻合。
2. **T02 DTO 修订（`Common.format`、`Wire.kt`）最小性与覆盖 — 最小（覆盖有小项建议）**
   - `Wire.kt` 仅 1 行改动（`Wire.kt:21` 在 `Common` 末尾增加默认 `null` 的 `val format: String? = null`），且 `wire` 已配 `explicitNulls = false`，对既有 T02 序列化无回归影响。`MusicuCatalogTest` 与 `PlaybackApiTest` 运行期经过 `Common(ct = 24, cv = 0, format = "json")`，未做显式断言见下方非阻断建议 #2。
3. **`BrowsePort` 与 `CatalogPort` 分工及代次检查 — 守住边界**
   - 公开浏览独立走 `BrowsePort` / `MusicuBrowse(AnonymousPost)`，不碰账号状态；个人目录 `CatalogPort` 仍由 `AccountCatalog` 强绑定 `AccountScope` 代次检查与 `uin`/`creator.musicid` 归属校验，经 `PersonalGateway` 透传 `scope` 给账号层提供的 `authorized(scope)` 传输，绝不走匿名通道。
4. **搜索全空表述诚实度与非空路径保留 — 通过**
   - `docs/e3-source.md` 明确写明“均未取得非空结果”“非空字段仅据 QQMusicApi models/search.py 与合成测试，不能据此认为曲库无匹配”“公开搜索非空、末页及地区/挑战失败码均待核”，未将未取得非空写成接口无结果。
   - 代码保留了 4 类搜索（歌曲/歌手/专辑/歌单）的非空解析映射与分页校验（`MusicuCatalog.kt:15-23,37-61`），且 `MusicuCatalogTest.searchCategoriesAndDataFailure` 用合成夹具覆盖了全部 4 类非空路径及 `2001` 失败码。
5. **okhttp 引入范围与 Manifest 明文流量约束 — 通过**
   - `okhttp 4.12.0` 仅在 `gradle/libs.versions.toml` 声明并在 `data/build.gradle.kts` 引入，仅 `data/.../protocol/Musicu.kt` 使用。
   - `data/src/main/AndroidManifest.xml` 仅申请 `INTERNET` 权限；`app/src/main/AndroidManifest.xml` 保持 `android:allowBackup="false"` 与 `android:usesCleartextTraffic="false"`，未被放宽。

---

## 二、非阻断建议（共 6 项，不阻塞本轮通过）

1. **畸形 JSON 在 `MusicuCatalog` 中可能穿透 `checked` 抛出 `IllegalArgumentException`**（`data/src/main/kotlin/my/elyms/music/data/catalog/MusicuCatalog.kt:13,33`）：`rows()` 中的 `it.jsonObject` 与 `recommendations()` 中的 `result["HasMore"]?.jsonPrimitive` 在上游返回非对象数组元素或非原始类型 `HasMore` 时会抛出 `IllegalArgumentException`，而 `Musicu.kt:51-60` 的 `checked` 仅捕获 `IOException`、`SerializationException` 与 `IllegalStateException`，导致这类畸形响应未被统一收敛为 `CatalogFailure(ResultKind.SchemaChanged)`。建议改为安全转换 `as? JsonObject ?: invalid()` 与 `as? JsonPrimitive`（与 `PlaybackResolver.kt` 保持一致）。
2. **补充 `Common.format` 的显式序列化断言**（`data/src/main/kotlin/my/elyms/music/data/protocol/Wire.kt:21`、`data/src/test/kotlin/my/elyms/music/data/catalog/MusicuCatalogTest.kt:17`）：当前测试仅断言 `"ct":24`，建议在 `WireTest` 或 `MusicuCatalogTest` 补测 `format = "json"` 显式输出及默认 `format = null` 时省略该键。
3. **补充 `AnonymousPost` HTTP 状态码与 8 MiB 上限的单测覆盖**（`data/src/main/kotlin/my/elyms/music/data/protocol/Musicu.kt:28-36`）：当前 HTTP 451（`RegionDenied`）、HTTP 429（`ChallengeStopped`）、非 200 转 `Network` 与响应体超限转 `SchemaChanged` 仅内联在 `AnonymousPost` 中，后续可抽离状态码/响应处理纯函数或用本地 Mock 补齐单测。
4. **核对 `data.subcode` 及补齐 `PlaybackResolver` 边角分支单测**（`source/src/main/kotlin/my/elyms/music/source/PlaybackResolver.kt:77,88`）：`docs/e3-source.md` 提及复核了 `retcode`/`subcode` 均为 0，但 `resolveItem` 目前仅检 `retcode` 与 `item.result`，建议视后续实测决定是否对存在的 `subcode` 也走 `playbackError`；另可补测 `F0M0` 缺 `ekey` 拒绝、响应 `preview=1` 但缺有效试听区间拒绝、以及全档位 `size=0` 返回 `Refusal.MISSING`。
5. **留意 `PersonalGateway` 调用 `request.req_0.body()` 对外层 `comm` 的覆写**（`data/src/main/kotlin/my/elyms/music/data/catalog/MusicuCatalog.kt:112,115`）：当前 `Requests.playlists`/`liked`/`detail` 的 `comm` 为空无影响；后续真实账号接入若需在 `comm` 传递登录态字段，需在 `authorized(scope)` 传输层合并或在 `PersonalGateway` 保留原始 `request.comm`。
6. **后续真机/实号阶段待验清单留档**（与 `docs/e3-source.md` 口径一致）：`https://isure.stream.qqmusic.qq.com/` 实测可达性、公开搜索非空真实字段形状、`GetPlaylistByUin` 与 `dirid=201` 真实账号分页/归属、`F0M0` 加密流取址与 K80 解码/seek/试听终点实播，均须在后续联调闭环核验。
