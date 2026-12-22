# E7 进度日志（T19 设置/关于 + T20 集成回归与生产装配 + T21 真机自查清单 + T22 发布候选演练，协调者留痕）

> 规则：每完成一个关键步骤立刻追加一行带时间；卡住或等待审批必须写明，不许静默结束。ask 弹窗只停终端是已知坑（第 19/29 项）：长时无邮箱消息先直读 worker 终端再判断卡死。
> 基线：main tip 229c479（E6 合并提交）；本轮分支 impl/e7-release（从 main 切）。**不打 tag、不发 Release**（T22 仅演练）。
> 范围映射（协调者注记）：本轮按派发口径执行——T19 设置/关于（前端 agy 写 / Codex 审：缓存上限调节 P12 默认 2GiB 可调 4GiB 与 :data/:playback 缓存策略口径对接、清缓存、账号区呈现与退出登录接 E2 代次销毁口径、关于页版本与 GPL-3.0-or-later 及第三方许可证清单，数据源用 E3 传递依赖补审结论 LICENSE-CHECK-qm-api-rs-transitive.md）→ T20 集成回归 + 生产装配（第 21 项收口：宿主导航壳装配各屏与播放/歌词/队列/历史、历史重播生产接线；合成端到端冒烟：登录假闭环→目录→取源→播放命令→歌词/队列/历史状态贯通；回归失败逐项归因不放宽断言；装配涉后端接线由 Codex 定约/主责、agy 复核，UI 壳呈现归前端时按层拆分）→ T21 真机自查清单（只产文档：覆盖未决清单全部 🔴 项 1/3/4/5/22/23/26/27 及第 17 项 S0 空壳装机，每项操作步骤+通过判据，按银拾统一验顺序编排；真机测试由银拾本人做，本轮不宣称任何真机结论）→ T22 发布候选演练（workflow_dispatch 跑 verify+candidate+sign 全链、gh 回读 sign 成功与证书指纹断言通过、产出发布候选说明；不打 tag 不发 Release）。签收证据为 S6 集成证据草稿 + S7 发布候选证据草稿（已验 CI/合成端到端层 vs 未验全部真机项指向 T21 清单）。
> 额度双线门（银拾 2026-12-23 新规矩）：5h 窗剩余 <20% 该方不开工（原规矩）；**任一方周窗剩余 <5% → 该方立即暂停并显著标注「周额度红线触发」**，开工与每次新派单前复查周窗。
> 已读：OPEN-ISSUES（29 项现行版）、DECISIONS-FINAL（含按层分工与暂停线 20%）、DIVISION-FINAL §3 与签收门表、DIVISION-AMENDED、S5-EVIDENCE-DRAFT（含遗留节与 CI 失败归因台账）、仓库根 AGENTS.md 与 DECISION.md 口径。
> 现状核实（协调者开工实查）：:app 仅有 LoginActivity / PlaybackNotificationConfig / ElymsApplication（实现 PlaybackOwner），无 MainActivity 与导航壳；CatalogShellScreen 在 :ui 无生产调用点（第 21 项现状属实）；缓存策略接缝在 :playback MediaStreams（SimpleCache + LeastRecentlyUsedCacheEvictor(policy.maxBytes)）；app 版本 versionCode 1 / versionName "0.1.0"；android.yml sign 作业含证书指纹断言（CERT_SHA256=30:46:A8:…:9E:7B，与仓库既有记录一致）。

- 2026-12-23 03:43 CST 开工：已读全部指定文档并实查代码现状（见上）。
- 2026-12-23 03:44 CST main 合并 run 51152206858（push，sha 229c479）回读时为 in_progress（verify 运行中），待其完成补记结论；上一 main run 51028944329（23cd219）为 success，合并链本身无异常迹象。
- 2026-12-23 03:46 CST 额度门通过（双线）：agy 5h 窗剩余 94.5%（agy usage --json 实读，重置 2026-12-22T23:14:16Z；**周窗剩余 32.0%**，重置 2026-12-27T02:36:47Z）；Codex 5h 窗已用 35.0%、剩余 65%（被动解析最新会话帧 rollout-2026-12-22T18-51-05，该窗重置 2026-12-22T19:07:19Z 已过点、实际剩余只高不低，未新开会话；**周窗已用 80.0%、剩余 20.0%**，重置 2026-12-27T03:54:49Z）。双方 5h 均 ≥20%、周窗均 ≥5%，未触发红线，开工。注记：Codex 周窗剩余 20% 为全场最紧，每次新派单前按新规矩复查。
- 2026-12-23 03:47 CST 分支 impl/e7-release 已从 main tip 229c479 切出，本日志为首个提交，随后推送 origin。
- 2026-12-23 03:47 CST 韩国机进程基线（收尾对照）：load average 0.63/0.58/0.53（无压力）；ps 按命令名统计 codex 25、agy 23、codex-code-mode-host 18（多为既有 Orca 保持终端与历史会话，非本轮新启）；orca-trial 服务 active（2026-12-22 06:05 UTC 起）。
