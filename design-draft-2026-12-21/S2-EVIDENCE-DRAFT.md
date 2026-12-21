# S2 证据包（草稿）— E3 真源签收门

> 状态：**草稿，未签收**。正式签收在银拾 K80 真机 + 真实账号验证后。
> 证据基线：分支 `impl/e3-source`（自 E2 tip `671fa2a` 切出）；真源冒烟原始记录见 `docs/e3-source.md`（2026-12-21 UTC，韩国机，匿名请求，响应样本全部脱敏、夹具人工合成，无原始响应入库）。
> 复核链：T07/T09 经 agy 复核通过 0 阻断（`review-e3-source-by-agy.md`）；T08 经 agy 复核通过 0 阻断（`review-e3-bridge-by-agy.md`）；专项研究经 Codex 三轮复核（R3 退回 6 项 → C2 返工 → R3b 退回 4 项 → C3 返工 → R3c 通过，文件 `review-e3-research-by-codex.md`、`review-e3-research-rereview-by-codex.md`、`review-e3-research-rereview2-by-codex.md`）。

## 1. 真源冒烟记录（已真实请求验证）

通道：`POST https://u.y.qq.com/cgi-bin/musicu.fcg`，comm ct24/cv0、format json，无登录态、无签名；HTTP 均为 200、外层与调用 code 均为 0。

| 对象 | 实测结论 |
|---|---|
| 推荐 Feed（PlaylistSquare/GetRecommendFeed） | 分页语义实测（From/Size、HasMore、相邻页无重复）；新增字段 `List[].Playlist.basic`（tid/title）已核对 |
| 歌单详情（DissInfo/CgiGetDiss） | 总数 526、偏移分页、hasmore 语义与 T02 一致；dirinfo/creator/songlist 关键字段存在 |
| 歌手歌单（GetSingerSongList） | totalNum 1012，begin 分页按实际行数推进已核对 |
| 专辑歌单（GetAlbumSongList） | 总数 10，字段与分页已核对 |
| 歌曲详情（get_song_detail_yqq） | song_id 与 track_info.id 一致；type/file/pay/action 独立读取，不扩充领域 Track |
| 播放取址（GetVkey/UrlGetVkey） | 免费整曲 C400 与官方试听 RS02 的 purl/vkey 各三次取得且关联匹配；**未访问任何媒体文件、未记录完整带票 URL** |
| 试听分类规则 | RS02 或明确 preview 标记才判试听（size_try 单独不判）；action.switch 位 27 疑似下架保守拒绝；HTTP 451 按区域停；未知错误码不重试、不推定付费 |

## 2. 已真实验证 vs 未验清单

**已真实验证（匿名公开通道）**：上表全部条目；T02 DTO 修订一项（Common 增加可选 `format`，匿名通道显式传 json，经复核确认）；BrowsePort/CatalogPort 分工（公开浏览独立、个人目录仍走账号代次检查）。

**未验（须真实账号 / K80 真机，正式签收前不得宣称通过）**：

1. **非空搜索**：四类匿名搜索（Mobile+Desktop 两模块，含 searchid/grp 变体）全部返回空页（关键词周杰伦，sum 0）；非空字段仅据 QQMusicApi models + 合成夹具。**本轮最大未验缺口。**
2. 个人目录（GetPlaylistByUin/dirid 201）：仅合成夹具；待真实账号验 bFinish、归属、分页、重启、切号。
3. sip 非空响应与回退主机 `https://isure.stream.qqmusic.qq.com/` 的可达性（六次实测 sip 均为空数组，回退主机据 YAQMC 源码公开事实，可达性未验）。
4. 登录态 HQ/SQ 文件名、缺档与 GetEVkey：仅合成测试；匿名权益保守封顶标准档。
5. K80 实播链路：解码/定位/实播、短链续期、试听终点行为均未验。
6. 真实登录与扫码全流程（承接 S1 未验项）：WebView 真实 OAuth 页兼容性、wtloginmqq 外跳——本轮仅有研究提案（见 §3），未落地、未真机验。
7. 19 位 musicid 等边界条件未专项验。

## 3. 契约 / 规格影响清单

| 项 | 状态 |
|---|---|
| T02 DTO：Common 增加可选 `format` | **已落地并经复核**（增量兼容） |
| T04 WebView 规格修订提案（受控开启 JS/DOM Storage、主帧 9 域 HTTPS 白名单+POST 执行点分工、子帧先拒回调候选、清理完成门控、采证字段级脱敏、实登前置清单） | **仅提案，未落地**，见 `E3-RESEARCH-webview-lyrics.md`（经 R3/R3b/R3c 复核通过的是「提案文本的严谨性」，不是实现）；待曳尔沐终审后另行排期 |
| T02 DTO：Lyrics 请求加 `crypt` 字段、LyricPayload 补整数标志 | **研究提出，未落地**；增量兼容，建议随 T16-B 或 E3 协议小修登记，待裁决 |
| 歌词解码归属：`:data`（T16-B）纯 Kotlin（hex→定制 3DES→zlib→QRC XML），与「解密层不自研」（指 QMC 音频走 Rust 桥）不冲突 | 研究结论，**待终审** |
| T08 桥决策：路线 A 薄桥（Kotlin 不透明句柄契约 + JNI 默认禁用 + test 源集 FAKE），路线 C 整 fork 仅作 K80 验证失败后兜底 | **建议稿，未定案**，见 `T08-BRIDGE-DECISION-DRAFT.md`；传递依赖补审结论：独立解析图 226 个依赖版本均有宽松许可路径，传递层面无 copyleft 阻塞；根包 qm-api-rs 仍 GPL-3.0-or-later，公开分发前须银拾裁决整 App 许可证策略 |

## 4. 签收条件（S2 正式签收须全部满足）

- [ ] K80 真机：真实账号登录/扫码全流程通过（含 WebView OAuth 页与 wtloginmqq 外跳，按 §3 提案落地后验）
- [ ] 非空搜索四类各至少一例真实结果字段核对
- [ ] 个人目录真实账号五项（bFinish/归属/分页/重启/切号）核对
- [ ] 免费整曲实播 + 官方试听终点行为验毕；sip 非空或回退主机可达二者至少其一实证
- [ ] 登录态 HQ/SQ 与 GetEVkey 按账号权益实测（不绕权益口径内）
