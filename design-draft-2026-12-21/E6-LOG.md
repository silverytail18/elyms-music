# E6 进度日志（T15 歌词数据契约与获取 + T16 逐字歌词渲染 + T17 队列 UI + T18 历史 UI + 第 24 项收尾，协调者留痕）

> 规则：每完成一个关键步骤立刻追加一行带时间；卡住或等待审批必须写明，不许静默结束。
> 基线：main tip 23cd219（E5 合并提交）；本轮分支 impl/e6-lyrics-queue（从 main 切）。
> 范围映射（协调者注记）：本轮按派发口径执行——T15 歌词数据契约与获取（后端 Codex 写 / agy 审：GetPlayLyricInfo 取词链、原文/翻译/罗马音三轨、QRC 逐字时间轴结构化模型、与 :data 既有 crypt 解码器/QrcLyricsMapper 对接、无歌词/纯音乐/失败显式状态不伪造空歌词；契约 Codex 定、agy 复核冻结后前端才对接）→ T16 逐字歌词渲染（前端 agy 写 / Codex 审：逐字高亮、行滚动、点击行 seek、三轨切换、纯音乐/无歌词/加载/错误态、接 E5 播放页歌词入口、高刷沿 P11）→ T17 队列 UI（前端 agy 写 / Codex 审：队列列表、当前项高亮、点击跳播、拖动重排/移除对接 T11 队列语义、模式切换呈现、边界态）→ T18 历史 UI（前端 agy 写 / Codex 审：P9 口径历史列表、按时间呈现、点击重播、清空带确认；历史后端补口 Codex 定约 agy 复核）→ 附带收尾第 24 项（T14 窗口源异常约定补齐+多线程交错测试，前端 agy 写 / Codex 审）。签收证据为 S5 草稿（歌词/队列/历史：CI/合成层已验 vs 真机层未验分层）。宿主导航壳重构（第 21 项）属 E7，本轮只做既有屏内入口接线（播放页→歌词页、播放页→队列、我的→历史）。逐字歌词渲染本体与主题（第二批）边界：本轮做 T16 渲染，主题不抢。
> 已读：OPEN-ISSUES（25 项）、DECISIONS-FINAL、DIVISION-FINAL §3 与签收门表、DIVISION-AMENDED（按层分工）、SYNTHESIS-DRAFT §3/§5（时钟与历史、歌词页与队列规格）、S4-EVIDENCE-DRAFT 遗留节、E3-RESEARCH-webview-lyrics §3（取词链与逐字段独立降级）、docs/qrc-lyrics-decoder.md（:data 既有解码器与衔接说明）。
> 现状核实（协调者开工实查）：:domain 已有 LyricsPort 接口（lyrics(scope, trackId): Library<LyricLine>?）但 :data 无实现；LyricLine 无翻译/罗马音字段，三轨结构化模型属 T15 契约工作；:data 已有 QrcDecoder/QrcLyricsMapper/QrcTripleDes（验证轮落地）；仓库内无播放历史存储（仅队列内部 back-history 与 AccountVault 损失枚举提及 HISTORY），T18 需后端补 HistoryPort 契约+记录链+存储。

- 2026-12-22 18:05 CST 开工：已读全部指定文档并实查代码现状（见上）。
- 2026-12-22 18:05 CST main 合并 run 51028944329（push，sha 23cd219）回读时为 in_progress，待其完成补记结论；合并链本身（曳尔沐终审后合并）无异常迹象。
- 2026-12-22 18:07 CST 额度门通过：agy 5h 窗剩余 89%（agy usage --json 实读，重置 2026-12-22T13:14:16Z；周窗剩余 45%）；Codex 5h 窗已用 18.0%、剩余 82%（被动解析最新会话帧 rollout-2026-12-22T09-43-38，帧时间 2026-12-22T09:51:55Z、窗重置 2026-12-22T13:19:23Z，其后无新会话即无新消耗，未新开会话）。双方均 ≥20%，开工。
- 2026-12-22 18:08 CST 分支 impl/e6-lyrics-queue 已从 main tip 23cd219 切出，本日志为首个提交，随后推送 origin。
- 2026-12-22 18:08 CST 韩国机进程基线（收尾对照）：orca/agy/codex 相关进程约 60（ps 匹配口径），其中 agy/codex 匹配 32；收尾时同口径复核并记录。
- 2026-12-22 18:10 CST main 合并 run 51028944329 回读完成：**completed success**（verify success、candidate/sign/publish 按 push 口径 skipped，与预期一致），合并核验通过。
- 2026-12-22 18:12 CST 韩国机主仓已切 impl/e6-lyrics-queue（旧未跟踪设计稿副本已备份至韩国机 /tmp/e6-coord-backup/ 后移除，工作树干净）；Orca run 已建：run_0f5f8f0dd5e6；协调者终端 coordinator-e6（term_a58847c3…，位于韩国机主仓 worktree）。简报在韩国机 /opt/orca-trial/brief-e6-{codex-lyrics,agy-windowfix}.md。
- 2026-12-22 18:14 CST 第一批 worker 已派发（基线 impl/e6-lyrics-queue@8e64229）：W-T15=task_fa27e161ce0a/ctx_6b1f953ef2e8（Codex gpt-6.3-astra high，T15 歌词契约+实现，工作区 e6-codex-lyrics，终端 term_3a355b4a）；W-I24=task_59e76bf77e0b/ctx_c7401b3b7024（agy gemini-4-neon-medium，第 24 项窗口源异常约定，工作区 e6-agy-windowfix，终端 term_bf671b08）。两单文件范围不相交（:data/:domain 歌词 vs :ui/motion）。
- 2026-12-22 18:47 CST **W-I24 完成**（agy worker_done）：提交 1f28329——ManualFrameBudgetSource 每监听器独立 try/catch 隔离、onListenerError 回调 + 双原子计数（监听器异常/回调再抛）、回放/自注销/注销他人/重入 emit 规则定版，T14-FIX2 串行 FIFO 契约与既有调用点零改动；新增 8 项确定性 JVM 单测（无 sleep，含 CountDownLatch 交错与 CyclicBarrier 并发压力），既有 motion 测试断言未动。文档 docs/t14-motion-window-exception.md。
- 2026-12-22 18:57 CST W-I24 已 bundle 拣入 impl/e6-lyrics-queue 为 7fab843 并推送，集成 run 51039636112 已触发（结论待回读）。R-I24（Codex 复核）待 W-T15 落地后派发（Codex 单线不并行）。W-T15 进行中（Codex 已落 Lyrics.kt 契约与 Ports.kt 修改、匿名冒烟脚本已跑，待其提交）。
