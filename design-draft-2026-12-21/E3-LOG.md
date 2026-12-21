# E3 进度日志（T07+T08+T09，协调者留痕）

> 规则：每完成一个关键步骤立刻追加一行带时间；卡住必须写清卡点，不许静默结束。
> 基线：impl/e2-backend tip 671fa2a；本轮分支 impl/e3-source（从 e2 tip 切）。

- 2026-12-21 20:56 CST 开工：已读 DECISIONS-FINAL、DIVISION-FINAL §3、DIVISION-AMENDED（T07/T08/T09-B/T09-F 按层分工）、S1-EVIDENCE §6 未验项、LICENSE-CHECK（传递依赖未逐项审计，T08 链接前必须补审）。
- 2026-12-21 21:00 CST 额度门通过：agy 5h 窗剩余 87.9%（重置 22:06 CST，agy usage --json 实读）；Codex 5h 窗已用 15.0%、剩余 85%（被动解析最新会话帧 rollout-2026-12-21T11-28-16，重置 22:43 CST）。双方均 ≥20%，开工。
- 2026-12-21 21:01 CST 分支 impl/e3-source 已从 impl/e2-backend tip 671fa2a 切出并推送 origin。
- 2026-12-21 21:05 CST Orca run 已建：run_75358249ae64；协调者终端 coordinator-e3（term_ae39f42d…）。参考仓位于韩国机 /opt/orca-trial/qqmusic-discuss/refs/（YAQMC、YAQMC-Android、QQMusicApi、qq-music-api-yakult、QMusicWatch、mygo-music-qqmusic）。
- 2026-12-21 21:06 CST 联网预研（协调者）：歌词 crypt=1 已有公开结论——GetPlayLyricInfo 带 crypt=1 返回 hex 密文，解码链为 hex→Triple-DES（静态密钥）→zlib→QRC XML（据 luren-dc/QQMusicApi 文档与 DeepWiki 汇总）；WebView 侧公开共识为 ptlogin/OAuth 页必须开 javaScriptEnabled 与 domStorageEnabled。将作为研究任务 C 的待核线索，不作结论直接采用。
- 2026-12-21 21:10 CST 三个 worker 已派发（Orca run_75358249ae64）：A=task_fbe9916cdb24/ctx_7031b728d1c5（Codex gpt-6.3-astra medium，T07+T09，工作区 e3-codex-source）；B=task_2d6f3cbe6366/ctx_65447b678b4f（Codex，T08 补审+接口+决策稿，工作区 e3-codex-bridge）；C=task_b75ca644f474/ctx_02c05d4f7b13（agy gemini-4-neon-medium，三难题研究，工作区 e3-agy-research）。简报在韩国机 /opt/orca-trial/brief-e3-*.md。
- 2026-12-21 21:16 CST 事件：worker B（Codex，T08）读 DECISION.md 后以「不协助为第三方播放器接入受保护音乐解密路径」为由拒绝执行，未做任何改动，已批准其发送 worker_done(failed)。协调者处置：以合规审计定位重写简报 B2（纯许可证审计 + 抽象接口/假实现、明确不含解密实现与链接）重试一次；若再拒，改派并在报告中如实记录。worker A 探针脚本审批已放行（只读匿名请求，简报内授权）；worker C 正常推进中。
- 2026-12-21 21:35 CST 集成：worker A 两提交（9866d90 T07、0051279 T09，经 bundle 从韩国机取回拣入）、worker B2 四提交（75b5aa4 补审、ad23484 接口、4b7bdf5 假实现与测试、7d930cc 决策稿）已拣入 impl/e3-source 并推送。韩国机克隆 origin 为 HTTPS 无凭据，worker 提交经 git bundle 转移（已知机制问题，非 worker 之误）。
- 2026-12-21 21:38 CST bootstrap-locks run 50809717753 成功（新增 okhttp 4.12.0），产物已复核：app/data/source 锁文件与 verification-metadata 更新，其余模块不变。
- 2026-12-21 21:47 CST Actions：push run 50810420329 的 verify 成功（candidate/sign/publish 按分支规则跳过）；workflow_dispatch run 50810420770 的 verify 亦成功，candidate 进行中。集成 tip c35f669。
- 2026-12-21 21:48 CST worker A 实测要点（详见 docs/e3-source.md）：推荐/歌单详情（总数 526）/歌手（1012）/专辑字段与分页已实测；免费整曲 C400 与官方试听 RS02 的 purl 均取得（未访问媒体）；sip 六次均为空数组、回退主机未验可达；四类匿名搜索（Mobile+Desktop 两模块、含 searchid 变体）全部返回空页——非空搜索未验，是本轮最大未验缺口。worker C 仍在研究中（多次 refs 读权限已逐条放行）。
- 2026-12-21 21:55 CST 复核派发：R1=task_8891b780f0e2/ctx_14b10cfda40a（agy 审 T07/T09，基线含 A 的两提交）；R2 首派基线取错（韩国机 impl/e3-source 为旧 ref、不含 T08 提交）已停，改以 silverytail18/e3-codex-bridge2 为基线重派 R2b=task_e35040206d47/ctx_56ec67f06006。韩国机克隆无法直推 GitHub（HTTPS 无凭据）且大 bundle 上传被中继截断，后续集成继续走小步 bundle/本地拣入。
- 2026-12-21 22:03 CST worker C 研究完成并提交 a2b2b01（拣入为 c4be3cb）：三结论——① T04 现规格与真实 OAuth 页不兼容，提案受控开启 JS/DOM、主帧放宽 9 域 HTTPS+POST、子资源放行、JS 桥继续死锁并补登录后状态清理；② wtloginmqq 外跳规则提案成文；③ 歌词 crypt=1 经匿名实测 2×2 矩阵核清，解码归 :data（T16-B）纯 Kotlin、与「解密层不自研」不冲突（终审在曳尔沐）。影响清单触及 T04 规格、T02 DTO（crypt 字段增量）、T16-B 范围。
- 2026-12-21 22:04 CST R3 已派发：task_79d660a6c25d/ctx_be13ab1d363c（Codex 复核研究文档，基线 silverytail18/e3-agy-research）。
- 2026-12-21 22:12 CST 复核结果：R1（agy 审 T07/T09）通过、0 阻断（275f322→集成 8cbb61c）；R2b（agy 审 T08）通过、0 阻断（c00eedb→集成 71e75d9）；R3（Codex 审研究文档）**退回、6 项阻断**（4e779d4→集成 75e77c4）：POST 限制缺执行点、回调/外跳信任边界不完整、真机采证可能记录凭据、清理与 T03 竞态未入影响清单、实登前置缺项、匿名样本被扩展成协议保证。
- 2026-12-21 22:13 CST 返工已派发：C2=task_a478ba96febd/ctx_56a8747831ac（agy 按 R3 六项逐项修订研究文档，基线 silverytail18/e3-agy-research），完成后由 Codex 原复核人复验。
- 2026-12-21 22:20 CST agy 返工完成：1e24723（拣入为 23ebdfa，只改研究文档 +261/−157，含「R3 返工对照」可追溯；其自查已 grep 清除 R3 点名的过度断言措辞；INTERNET 一项按当前状态修正为「:data 清单已声明、经 manifest merge 生效」）。R3b 复验已派发：task_5ff19115b304/ctx_362204380011（Codex 原复核人，基线 silverytail18/e3-agy-research2）。
- 2026-12-21 22:24 CST R3 原 worker 已确认集成（其 push 尝试被协调者取消，改走 bundle 口径）；R3b 复验结论：**退回**——第 3（采证脱敏）、5（实登前置）项关闭；第 1（停止展示仍写成平台保证）、2（子帧放行与确认时页面可能过期）、4（清理缺完成门控）、6（yakult 对照行写反）项未关闭（3def220→集成 1d16926）。
- 2026-12-21 22:25 CST 第二轮返工已派发：C3=task_6e6a0d462f7c/ctx_acdb14346558（agy 只修 R3b 剩余四项+一条非阻断，基线 silverytail18/e3-agy-research2），完成后 Codex 复验 R3c。
- 2026-12-21 22:33 CST C3 第二轮返工完成：f7a80c2（拣入为 99fa87d，只改研究文档 +70/−41）。R3c 复验已派发：task_fee8c6081258/ctx_0cc98798787e（Codex，基线 silverytail18/e3-agy-research3，只核 R3b 四项剩余阻断+防回归抽查）。
- 2026-12-21 22:35 CST R3c 复验**通过**：R3b 四项剩余阻断全部关闭（6822bec→集成 77ab24b，review-e3-research-rereview2-by-codex.md）。研究文档复核链全关：R3 退回 6 项 → C2 返工 → R3b 退回 4 项（3、5 关闭）→ C3 返工 → R3c 通过。
- 2026-12-21 22:41 CST S2 证据包草稿已写：design-draft-2026-12-21/S2-EVIDENCE-DRAFT.md（真源冒烟记录、已验 vs 未验清单、契约影响清单、签收条件五项；正式签收待银拾 K80）。
- 2026-12-21 22:52 CST 最终 Actions 回读（gh）：workflow_dispatch run 50819809393（tip 77ab24b）verify/candidate/sign 全部 success、publish 按规则 skipped；push run 50819791254 verify success。此前 run 50810420770（verify/candidate/sign 全 success）与 bootstrap-locks run 50809717753（okhttp 4.12.0 锁再生）亦已回读。E3 收尾完成：main 未动（c679c22）、未打 tag、未发 Release、未碰 E4。
