# S1 签收证据包（定稿）— E2 全量：T02 + T03 + T04 + T05 + T06

> **状态：E2 全关（代码落地 + CI 验证 + 双向复核闭环）。** 本包覆盖 E2 全量 T02–T06。本轮（收尾轮）由第二任协调者执行并全程留痕（`E2-T0506-LOG.md`），构建证据只认 GitHub Actions 运行号。
> **正式签收仍在银拾**：S2 · E2 签收门（DIVISION-AMENDED）要求真机实登等前置——**真实登录/真实扫码未验、待银拾 K80 复验**，本包不得替代真机签收。

## 1. 范围与分工（DIVISION-AMENDED 按层分工）

| 任务 | 内容 | 主责 | 复核 | 结论 |
|---|---|---|---|---|
| T02 | 协议探针与 DTO 冻结 | Codex | agy | 通过（第一轮） |
| T03 | 账号骨架（代次事务存储） | Codex | agy | 通过（第一轮） |
| T04 | 登录 WebView 骨架 + 假数据闭环 | Codex | agy | 通过（第一轮） |
| T05-B | 扫码协议 DTO、轮询状态机、兑换落库衔接 | Codex | agy | 通过，0 阻断 |
| T05-F | 扫码页 UI（状态映射/命令接线/Fake 驱动） | agy | Codex | 退回 6 项 → 返工 → 复验通过 |
| T06-B | 候选核验 + CatalogPort 数据侧（分页/scope/分类） | Codex | agy | 通过，0 阻断 |
| T06-F | 三栏导航空壳 + 快照列表呈现 | agy | Codex | 随 T05-F 同轮退回/返工/通过 |
| 跨层契约 | QrLoginPort 等 :domain 契约 | Codex 定 | agy 复核 | **冻结**（review-e2-t0506-by-agy.md） |

执行载体：Orca run `run_1d02a6be6476`（收尾轮，韩国机，ask 档，审批逐条）。额度门（收尾轮开工，2026-12-21 ~17:50 CST）：agy 5h 窗剩余 97.5%、Codex 剩余 98%，均 ≥20% 暂停线；阶段内无人跌破 20%。

## 2. 提交清单（分支 `impl/e2-backend`，基线 main `5258d1e`）

第一轮（T02–T04）：`cde1227`（T02 DTO）、`3616855`（T03 代次存储）、`9288272`（T04 登录流）、`626665f`（锁同步）、`7e1cba5`（agy 复核文档）、`0ee2afd`（S1 草稿）。

收尾轮（T05/T06，本机拣入哈希）：

| 提交 | 内容 |
|---|---|
| `4feaabc` | T05-B/T06-B 契约：QrLoginPort 快照与 attempt 绑定命令 |
| `4bc5aa7` | T06-B 候选身份与私库核验 |
| `be7e088` | T05-B 扫码 wire 形状（CreateQRCode + MQTT 订阅 + 兑换） |
| `6d6df0a` | T05-B 轮询状态机（限时、陈旧拒收、核验后落库） |
| `47f0e20` | T06-B 目录快照组装（代次绑定分页） |
| `01fec16` | 修正：我喜欢归属冲突拒收、地区停信号传播 |
| `344b0b7` | 锁同步（bootstrap run 50776452091，coroutines） |
| `516b73f` | agy 后端复核 + 契约冻结文档 |
| `0a5cbef` | T05-F 扫码页 UI（状态映射/命令接线/Fake 屏幕） |
| `bd9c129` | T06-F 三栏壳 + 快照列表呈现 + scope 隔离测试 |
| `9bda486` | Codex 前端复核文档（退回 6 项） |
| `c9ed46d` | 锁同步（bootstrap run 50784850285，compose） |
| `d6427b8` | 返工：扫码不可变快照绑定 + FakeQrLoginPort 语义对齐（阻断 5/6） |
| `0b2b44b` | 返工：目录 scope/详情竞态隔离、唯一键、DECISION 底栏（阻断 1–4） |
| `99a0aaf` | Codex 复验文档（5/6 通过，第 6 项残留 ID 碰撞） |
| `66f0a53` | 二次返工：FakeQrLoginPort 自动 ID 避开已用 ID |
| `b0bae5a` | Codex 最终复验文档（第 6 项通过） |

## 3. 构建证据（GitHub Actions，gh 回读）

| Run | 提交 | 结论 | 说明 |
|---|---|---|---|
| 50763867586 | `626665f` | verify success | 第一轮 T02–T04 全绿 |
| 50771565487 | `0ee2afd` | verify/candidate/sign success | 第一轮 tip 补跑（仓库转公开后） |
| 50775913115 | `01fec16` | verify failure | coroutines 不在依赖锁状态（预期内锁同步问题，非代码失败） |
| 50776452091 | `01fec16` | bootstrap success | 锁与验证元数据再生（内含 assembleDebug+testDebugUnitTest） |
| 50777187000 | `344b0b7` | **verify success** | T05-B/T06-B 后端全绿 |
| 50780890944 | `516b73f` | verify success | 后端复核文档提交同树 |
| 50784577175 | `bd9c129` | verify failure | compose 插件工件未登记验证元数据（预期内，非代码失败） |
| 50784850285 | `bd9c129` | bootstrap success | compose 锁与验证元数据再生 |
| 50785356102 | `c9ed46d` | **verify success** | 前端原提交 + compose 锁全树绿 |
| 50788414150 | `0b2b44b` | **verify success** | 前端返工后全绿 |
| 50788978269 | `99a0aaf` | verify success | 复验文档提交同树 |
| 50790564225 | `66f0a53` | **verify success** | 第 6 项修复后全绿 |
| 50791144797 | `b0bae5a` | **verify success** | 含全部实现与复核文档的 tip 全绿；本定稿提交仅改文档（证据包/P6/日志），代码树与此一致 |

测试规模（分支 tip 累计）：**66 个单元测试**（:data 29 + :ui 36 + :domain 1），全部随 verify 在 CI 执行。

## 4. DTO 覆盖（T02 + T05 增补）

T02 四组（登录/歌单/播放 URL/歌词）见 `docs/protocol-field-map.md` 与第一轮记录；未核实项 `sip` 未纳入 DTO。T05 增补（field-map 新增 T05 一节，agy 逐项对位参考仓复核通过）：

- **CreateQRCode**：`music.login.LoginServer/CreateQRCode`，comm `ct=23/cv=0`，param `tmeAppID="qqmusic"`；响应 `qrcode`/`qrcodeID`（证据：QQMusicApi login.py、yakult bootstrap.ts/clientProfiles.ts）。
- **MQTT 通道**：`wss://mu.y.qq.com:443/ws/handshake`，CONNECT 属性与订阅主题 `management.qrcode_login/$id`（含主题注入校验），事件 `scanned/canceled/timeout/loginFailed/cookies`（证据：QQMusicApi、yakult mqtt.ts、YAQMC auth.rs）。
- **扫码兑换**：`LoginServer/Login`，`tmeLoginType=6`，param `musicid/qrCodeID/token`，响应沿用 T02 Session。
- **未核实 1 项**：服务端挑战有效期字段无跨仓一致依据，未写入 DTO；实现取网关可信期限与 120 秒上限的较早者、`timeout` 事件即过期——诚实标注，无臆测字段。

## 5. 复核结论链

1. **agy 复核后端（T05-B/T06-B）**：通过、阻断 0（`review-e2-t0506-by-agy.md`）；**QrLogin 契约冻结**。状态机语义（一次消费/迟到拒收/挑战即停/地区优先/104003 不误判）、候选核验四路、目录分页与 scope 拒收、测试真实性、红线六节全过。
2. **Codex 复核前端（T05-F/T06-F）**：退回 6 项阻断（`review-e2-t0506-frontend-by-codex.md`）：重复曲目键冲突、切代首帧旧内容、详情串单、底栏与 DECISION 定版不符（应为推荐/搜索/我的；此项源于协调者简报口径错误，已在返工简报纠正）、扫码旧回调误发、Fake 取消后复活。
3. **返工 + 复验**：agy 两提交逐项修复并按复验条件补测；Codex 复验 5/6 通过，第 6 项残留「自动 ID 与脚本 ID 碰撞」；agy 二次返工（自动分配避开全部已用 ID + 碰撞补测）；**Codex 最终复验：第 6 项通过，前端复核全线关闭**。非阻断建议（异常安全文案、共用时钟、刷新入口未接入时隐藏）均已采纳。

## 6. 未验项（明确列出，不得当作已验）

1. **真机真实登录/扫码未验**：E2 全部为假数据闭环，未用银拾真实 QQ 账号；OAuth 与扫码两路均未在 K80 实走。S2 签收前置（至少一路本人实登、私库分页与重启一致、误提交 0）未达成，待银拾 K80 复验。
2. **agy 第一轮列出的真机高优先风险仍开**：① WebView 全关 JS/DOM Storage 与真实 OAuth 页大概率不兼容，实登时需受控开启 JS（JS 桥继续死锁）；② WebView 拦截仅放行 GET + 6 路径，官方页子资源与授权 POST 会被拦，外跳规则未纳入 `wtloginmqq://`；③ 协议线上细节（歌词 `crypt=1`、回跳 `code` 的 URLDecoder `+` 号、Playlists.bFinish 类型容忍）待真机联调。
3. **19 位 musicid 的 Long 边界**（agy 复核建议）：超出有符号 64 位上限的账号 ID 需改序列化方案，S2 实登时评估。
4. **组装层未接**：QrLoginPort 的同步快照读取驱动节拍、目录刷新实际重载与刷新状态，均待 :app 组装/E3 接入时落地（前端已按「未接入时隐藏入口」处理）。
5. **P6 重估**：已按 DECISIONS-FINAL P6 完成，见同目录 `P6-REESTIMATE-E2.md`。

## 7. E2 全关结论（分层表述）

- **代码已落地 + CI 已验**：T02–T06 全部实现提交在 `impl/e2-backend`，最终 tip 的 verify 全绿（run 号见 §3）；双向复核（后端 agy、前端 Codex）全部通过、契约冻结；66 个单元测试在 CI 执行通过。
- **仍属设计/未验**：一切真实账号、真实网络、真机行为（§6 所列）均未验证；S2 正式签收权在银拾，须其 K80 实登复验后才算 E2 对外关闭。E3 及以后阶段未启动、未授权。

## 8. 红线自查

未动 main、未合并、未打 tag、未发 Release；未提交任何凭据/Cookie/密钥/音频；参考仓只读未改；韩国机生产服务未碰；构建只走 GitHub Actions（VM/服务器未跑 Gradle）；ask 档审批全部逐条处理、未选任何 always-allow/自动批准项。
