# S1 签收证据包（草稿）— E2 第一轮：T02 + T03 + T04

> **状态：草稿，未签收。** S2 · E2 正式签收（DIVISION-AMENDED 签收门）要求真机实登等前置，本轮只完成假数据闭环；**真机真实登录未验、待银拾 K80 复验**。本包由协调者（曳尔沐）汇总，构建证据只认 GitHub Actions 运行号。

## 1. 范围与分工

- 范围：E2 先行三项（T02 协议探针与 DTO 冻结、T03 账号骨架、T04 登录 WebView 骨架 + 假数据登录闭环）。T05/T06 未开工，待本轮回报后另行启动。
- 分工（DIVISION-AMENDED 按层分工）：三项全部后端，Codex 主责实现、agy 复核。Orca run `run_8ee9cb16e94b`（韩国机 Orca 1.4.316，ask 档）：Codex 任务 `task_d02cc3d07d0e`（gpt-6.3-astra medium），agy 复核任务 `task_84f94fb4efa9`（gemini-4-neon-medium）。
- 额度门：开工前（2026-12-21 约 16:15 CST）agy 5h 窗剩余 78.6%、Codex 剩余 49%（被动帧，帧时 15:59:50 CST），均 ≥20% 暂停线；阶段内 Codex 最低观测剩余 40%（旧窗末帧），无人触发暂停。两窗已于 17:05–17:06 CST 重置，收尾复查 agy 新窗剩余 97%。

## 2. 提交清单（分支 `impl/e2-backend`，基线 main `5258d1e`）

| 提交 | 内容 |
|---|---|
| `cde1227` | feat(e2): T02 wire DTOs、domain ports、离线协议夹具 |
| `3616855` | feat(e2): T03 原子账号代次与封存会话生命周期 |
| `9288272` | feat(e2): T04 受限 WebView 与一次性离线登录流 |
| `626665f` | chore(e2): Actions bootstrap run 50763383699 再生的依赖锁与 verification-metadata 入库（同提交另含 design-draft 定案文档入库） |
| `7e1cba5` | docs(e2): agy 复核意见（通过，0 阻断） |

## 3. 构建证据（GitHub Actions，gh 回读）

| Run | 提交 | 结论 | 说明 |
|---|---|---|---|
| 50763373887 | `9288272` | verify failure | 失败原因已定位：新依赖（serialization 插件等）未进 verification-metadata，属锁同步前置问题，非代码错误 |
| 50763383699 | `9288272` | bootstrap success | 依赖锁与验证元数据再生成功，产物经协调者复核后提交为 `626665f` |
| 50763867586 | `626665f` | **verify success** | `testDebugUnitTest` + `assembleDebug` 在严格依赖验证下全绿；candidate/sign/publish 按分支推送规则跳过 |
| 50769626954 | `7e1cba5` | verify failure（**未启动**） | job 6 秒内失败、runner 未分配、零 steps；同刻 bootstrap 派发 50769831761 亦同。与代码无关，疑为账号 Actions 配额/平台侧问题，**待 Actions 恢复后对最终 tip 重跑 verify**。`7e1cba5` 相对 `626665f` 仅新增复核文档一个文件，代码树与已验绿提交一致 |

测试规模：4 个测试类共 16 个用例（SnapshotTest / WireTest / AccountVaultTest / LoginMachineTest），经 agy 逐项核对为真实断言（原子回滚、重启清扫、刷新单飞、登出竞态、回跳一次消费与迟到/取消/超时/挑战即停、登录→落库→重启恢复→退出销毁闭环）。

## 4. DTO 覆盖清单（T02）

字段对照表全文见仓库 `docs/protocol-field-map.md`；agy 抽查 7 组端点 + 登录错误码与参考仓原文逐项对位，全部属实：

- **登录**：OAuth 回跳形状（graph.qq.com authorize → wx_redirect）、QQConnectLogin.LoginServer/QQLogin 兑换与 Session 11 字段。
- **歌单**：GetPlaylistByUin 用户歌单、CgiGetDiss 我喜欢（disstid=0/dirid=201）与歌单详情分页（songlist/total_song_num/hasmore）。
- **播放 URL**：GetEVkey / UrlGetVkey 取址与 midurlinfo（purl/vkey/ekey/result）字段（仅 DTO 定义，本轮未发真实请求、未取真实地址）。
- **歌词**：GetPlayLyricInfo（lyric/trans/roma 与 lrc_t/qrc_t 等时间轴字段）。
- **未核实项**：`sip` 字段在参考仓无据，未纳入 DTO、表中诚实标注（1 项）。错误分类按 SYNTHESIS §7：地区拒绝优先即停、挑战即停、104003/搜索 2001 为 observedUnknown、SchemaGuard 三对象暂停。

## 5. 复核结论（agy）

全文见 `design-draft-2026-12-21/review-e2-by-agy.md`（提交 `7e1cba5`）：**通过，阻断项 0**。越层/敏感值、字段真实性、T03 事务语义（同事务原子提交、单调代次、AES-256-GCM + AAD 绑定、启动清扫、明文清零、P5 丢失清单 7 项）、T04 状态机（一次消费、迟到拒收、120 秒硬超时、挑战即停、WebView 限制规格）逐项通过；红线（无真实凭据/请求、无 E3+ 内容、未改锁文件）通过。

## 6. 未验项（明确列出，不得当作已验）

1. **真机真实登录未验**：本轮全部为假数据闭环，未用银拾真实 QQ 账号登录；OAuth 与扫码两路均未在 K80 实走。S2 签收前置（至少一路本人实登、私库分页与重启一致）未达成。
2. **agy 列出的真机高优先风险**：① WebView 当前全关 JavaScript/DOM Storage，与真实 QQ OAuth/ptlogin 页大概率不兼容，实登时需受控开启 JS（JS 桥继续死锁）；② WebView 拦截仅放行 GET + 6 个页面路径，官方页子资源与授权 POST 会被拦，外跳规则未纳入 `wtloginmqq://` 等已核验规则；③ 协议线上细节：歌词请求缺 `crypt=1`、回跳 `code` 经 URLDecoder 解码的 `+` 号问题、Playlists.bFinish 类型容忍——均待真机联调实测。
3. **最终 tip 的 verify 运行号缺失**：因 Actions 侧 job 未启动（见 §3），`7e1cba5`（及本证据包提交）的 verify 需在 Actions 恢复后补跑；当前构建证据以 `626665f` 的 run 50763867586 为准（代码树一致，仅差文档）。
4. **非阻断建议未处理**（agy 列明、无需本轮返工）：ResultKind.stopAutomatic 语义细分、Keystore 启动 fail-closed 的装配层恢复策略、LogoutLoss 枚举待 T06/UI 挂接；四组反例补测清单待后续迭代补充。
5. **依赖说明**：本轮未引入 kotlinx-coroutines（agy 评：不阻塞当前契约编译），T05/T06 落地异步 I/O 时按需引入并同步锁文件。
6. **P6 投入重估**：DIVISION 口径要求 E2 关后附投入重估表——E2 尚未整关（T05/T06 未行），重估表待 E2 全关时随 S2 证据包提交。

## 7. 红线自查

未动 main、未打 tag、未发 Release；未提交任何凭据/Cookie/密钥/音频；参考仓只读未改；韩国机生产服务未碰；构建只走 GitHub Actions（VM/服务器未跑 Gradle）。
