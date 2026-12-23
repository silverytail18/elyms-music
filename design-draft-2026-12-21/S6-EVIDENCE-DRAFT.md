# S6 集成证据包（草稿）— E7 / T19 设置 + T20 集成回归与生产装配

> 签收门 S6（DIVISION-FINAL §3）。本包只签 **CI / 合成端到端层**；全部真机与真实账号项未验，见「未验」节与 T21 清单。证据截至 2026-12-23，分支 `impl/e7-release`（自 main `229c479` 切出，未合 main、未打 tag、未发 Release）。

## 一、已验（CI / 合成层）

### 1. T19 设置/关于
- 后端（W-T19B，Codex）：SettingsPort 契约（缓存上限默认 2 GiB、上限 4 GiB 与 CachePolicy 同源、越界显式失败、clearMediaCache 三态 CLEARED/BUSY/FAILED 且服务占用期保守 BUSY）、按代次 SettingsStore 原子持久化、PlaybackService 首次开库读设置、ElymsApplication 最小装配。契约文档 `docs/t19-settings-contract.md`。
- 复核 R-T19B（agy）**通过**（0 阻断、4 非阻断建议），意见 `review-e7-t19b-by-agy.md`；集成 run 51158790333 success。
- 前端（W-T19F，agy）：:ui settings 包（SettingsScreen 定稿签名、缓存四档调节、清缓存三结果呈现、账号区 + P5 退出确认、关于页 GPL-3.0-or-later 与第三方清单）。
- 复核 R-T19F（Codex）退回 2 阻断（退出后重读失败静默保留旧登录态、非空访客快照被映射已登录）→ T19F-FIX（be0a65c）→ R-T19F-2 **通过**；集成 run 51179204504、51188830467 均 success。

### 2. T20A 生产装配与合成回归
- W-T20A（Codex high）：MainActivity 启动入口、MusicHost/PlaybackGeneration 生产组合根（同代同实例贯通迷你条/播放页/歌词/队列）、历史重播生产接线、AssemblyIntegrationTest 合成端到端（登录假闭环→目录→取源→播放命令→歌词/队列/历史贯通）、`docs/t20-assembly.md` 第 21 项逐条对照。
- 首轮集成 run 51169046999 verify failure（:playback 测试类路径严格锁缺 annotation-experimental 1.3.1，手工锁文件未覆盖新增测试依赖）→ T20A-FIX 路线 A（单测编译锁与运行时锁对齐 1.4.1）→ run 51171498916 **success**。
- 复核 R-T20A（agy）**通过**（0 阻断、4 非阻断建议），意见 `review-e7-t20a-by-agy.md`：第 21 项五子项可在代码+CI 层关闭；实名登录与搜索两子项不可关闭并给出文件级补单范围（3a/3b）。

### 3. T20B 实名登录与授权传输装配（3a 补单）
- W-T20B（agy high）：FileVaultStore 落盘、HttpQrGateway 扫码网关、MusicuCandidateProbe、AuthorizedPost（代次失配拒绝、严禁回退匿名）、VaultAccountPort、AccountRuntime 公开工厂、:source 授权工厂与 SessionBinder 受控接线、:app installAccountServices、设置目的地接线。OAuth 网关如实顺延。
- 首轮集成 run 51209598038 verify failure（FileVaultStore 表达式体含 return 编译错误）→ T20B-FIX → run 51216468644 **success**。
- 复核 R-T20B（Codex）退回 5 阻断 → T20B-FIX2（84b28c4，候选显式确认契约 ConfirmCandidate、读失败不销毁、冷启代次隔离、取源边界收回）→ run 51242383286 **success** → R-T20B-2 退回（仅剩阻断 4 两条冷启路径）→ T20B-FIX3（9a82399，恢复双写失败保留主文件与残留别名推进代次、密钥库加载纳入重试保护）→ run 51252836296 **success** → R-T20B-3 **通过**：第 21 项「实名登录」子项按代码+合成层关闭。

### 4. T20C 搜索页（3b 补单）
- W-T20C（agy）：:ui search 包（四类搜索/分页/二级明细/竞态取消）、CatalogShellScreen search 插槽、MainActivity 同代起播接线。
- 集成 run 51217479022 **success**；复核 R-T20C（Codex）**通过**（0 阻断、2 非阻断建议）：第 21 项「搜索页」子项按代码+状态层关闭。

### 5. T21 真机自查清单（只产清单）
- W-T21（agy）产出 `T21-DEVICE-CHECKLIST.md` → R-T21（Codex）退回 4 阻断 → T21-FIX → R-T21-2 退回 3 项 → T21-FIX2 → R-T21-3 **通过**。清单覆盖全部 🔴 项与第 17 项（M0 空壳包与候选包分列），每项含操作步骤、脱敏证据取得法与通过判据。

## 二、未验（全部归银拾统一验）
- 第 1（真实登录含 WebView/wtloginmqq）、3（个人目录真实账号）、4（K80 实播/P8/短链）、5（登录态音质链）、22（通知真机）、23（动效/高刷真机）、26（登录态取词）、27（真实对轴/歌词页真机）项：候选包已具备启动入口、实名登录装配与全部生产接线（代码层），装机与自查路径见 T21 清单；本包不作任何真机结论。
- 第 17 项（S0 空壳包形式签收）：M0 包未取得/未装机，保持未验，不随候选包关闭（R-T21 口径）。

## 三、第 21 项关闭口径
宿主接线（OPEN-ISSUES 第 21 项）七个子项已全部按代码+CI/合成层关闭（判定表见 R-T20A 第四节、R-T20B-3、R-T20C 结论）；真机层面的启动手感、实登、实播、重播出声等仍在上述未验项内，不因本项关闭而视为已验。
