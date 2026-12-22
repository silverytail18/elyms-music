# E6 R-T16 逐字歌词页复核意见

**退回。** 复核集成提交 `8995f3b`（原 `fb5cc7e`），基线 `bce93a1`。依据 W-T16 原简报、[T15 冻结契约](../docs/t15-lyrics-contract.md) 与 [SYNTHESIS §3、§5、P11](SYNTHESIS-DRAFT.md)。下文歌词文件位于 `:ui` 的 `my.elyms.music.ui.lyrics` 主源码或同包测试目录，行号均指该集成提交。

## 阻断项

1. **歌词测试编译失败。** 按完整 SHA 回查 [Actions 51124191766](https://github.com/silverytail18/elyms-music/actions/runs/51124191766)，[verify 作业](https://github.com/silverytail18/elyms-music/actions/runs/51124191766/job/157877474426) 检出 `8995f3b97650d8aaffbae45db8e353d4b5bea969`，结论为 `completed/failure`。LyricsUiControllerTest.kt:605 将模拟时钟声明为 `val`，634、645、650 三次 `+=` 均报 `'val' cannot be reassigned`，卡在 `:ui:compileDebugUnitTestKotlin`。本轮新增的 6 + 8 个测试都没有运行结果。改为可推进的测试时钟，重新取修复提交的 Actions 单测与 assembleDebug 证据。

2. **切歌后、观察通知前仍能发布旧词。** LyricsUiController.kt:480–500、525–530 仅用 `latestSnapshot` 检查条目和曲目。EnginePlayerPort.kt:19–35、50–67 的即时采样读当前队列，观察通知经协程排队或每 200 ms 采样。若 A 在取词，队列已切到 B，A 的结果在 B 通知前返回，缓存仍是 A，序号、条目及文档回显全能通过，旧词会进入可见状态。交付前应复核即时条目及曲目，发现变化就清旧并协调新请求。LyricsUiControllerTest.kt:205–303、306–339 的旧请求用可取消的 `await()`，切歌已取消等待者，随后完成 Deferred 不足以证明旧结果真的到达发布关口。补两类确定性断言，一类让替身先静默换曲再交付旧结果，另一类让旧请求在取消后仍实际返回成功或失败，覆盖同曲不同 entryId，记录中间状态，确认没有一帧旧词或旧错误。

3. **换代或登出首帧可能沿用旧账号内容。** LyricsScreen.kt:120–140、178–183 的控制器跨 `accountScope` 复用，等 `LaunchedEffect` 才调用 `onScopeChanged`，本次组合已经把旧 `uiState` 交给内容层。即使控制器清理正确，LyricsUiControllerTest.kt:357–360 直接调控制器也没有覆盖这帧。应按代次隔离控制器和状态收集，或渲染前同步屏蔽作用域不符的状态与操作。可参照 history/HistoryScreen.kt:54–67，补验已展示 A 歌词后换代及传入 null 的首帧。

4. **旧滚动命令能在新曲前奏重放。** LyricsUiController.kt:539–544 清了活动行索引却保留 `latestScrollRequest`，495–500 在新曲还没有活动行时不发新命令，687–691 继续暴露旧命令。LyricsScreen.kt:274–279、306–327、503–527 在 Loading 期间移除列表，重建后已消费令牌归零。若 A 最后跟到第 20 行，B 有至少 20 行且首句尚未开始，B 会滚到第 20 行。缺轨后返回有词轨也可能在手滚冷却期重放。换目标时废弃旧请求，消费时核对当前轨、活动行和暂停状态，补验前奏、缺轨往返及冷却期。

5. **真歌词入口仍会显示错误的无词提示。** player/PlayerScreen.kt:86–90、146–170、204–212 已实现外部回调优先、注入 `lyricsPort` 时屏内打开真页。但 388–393、988–1029 仍无条件绘制纯文本预览正文。只传端口、保留默认空 `lyricsLines` 时，同一卡片上既有“查看歌词”，又有 player/PlayerUiState.kt:168–174 的“暂无歌词”，即使点入后能取到词。两种入口都未提供时仍调用 `toggleLyricsPreview()`。有真入口时应仅保留入口，避免用旧预览推断取词结果，未装配时明确不可用。保留无队列端口时的可点击入口，无需改 PlayerUiController 或提前改宿主。

## 其余核对

- **时钟和点击。** LyricsTimeline.kt:49–123、142–163 只从快照建锚，默认仅 Playing 前推至多 200 ms，暂停、缓冲和等待定位时冻结。试听正向加窗口起点，反向减起点并钳制。LyricsUiController.kt:180–227、341–355 在异址定位后等待快照，同位置允许去重。LyricsTimelineTest.kt:119–223 断言延迟 1,500 ms 仍只加 200 ms 及冻结边界。LyricsUiControllerTest.kt:488–553 直接检查 FakePlayerPort.kt:90–92 记录的 `SeekTo(5000)` 和试听的 15000、0、30000 ms，推送 5000 后再外推至 5080。公开参数目前只限制下界，建议把自定义上限也钳到 200 ms。PlaybackEngine.kt:369–380 合并定位会延迟 40 ms，当前任一变化帧都会解除等待，建议补验目标位置生效前先来旧位置采样的情形。
- **绘制与帧开销。** LyricsScreen.kt:608–644、663–703 只在活动逐字行绘制阶段读取帧位置并局部 clipPath，行级回落和高亮均用 `accentLyric`。LyricsTimeline.kt:177–219、263–319 与 LyricsTimelineTest.kt:22–117 对应前奏无活动行、间隙留上一行、同刻取末行、尾奏留末行、字内线性插值、行首尾、零时长到点全亮。没有整屏逐帧扫亮，但 LyricsScreen.kt:153–162 每帧调用控制器 268–275、561–573，经 LyricsUiState.kt:339–357 重建整轨行、字列表和起点表，达到外推上限后仍循环。建议按文档和轨缓存，封顶后等新锚再启动。
- **独立复算对比度。** LyricsTheme.kt:41–72 的次级灰均为 FF 实色。以 sRGB 线性化相对亮度按 `(亮 + 0.05) / (暗 + 0.05)` 计算，浅色 `#4A556E` 对 `#F2F5FC` 为 6.83∶1，深色 `#B1BDD7` 对 `#10182B` 为 9.37∶1。高亮 `#5350A4`、`#C4BCFF` 对各自底色为 6.31∶1、10.09∶1。均满足 4.5∶1。LyricsScreen.kt:220–238 实际叠加 80% 遮罩，以上仅为指定 token 对比度，未实测动态合成画面。
- **状态与三轨。** LyricsUiController.kt:164–170、487–522、625–677 和 LyricsScreen.kt:263–328 分开呈现 Loading、Available、NoLyrics、Instrumental、Failed，另有 Empty。过期作用域结果丢弃，仅 NETWORK 可重取歌词。§5 未要求双轨，原文、翻译、罗马音各按本轨起点单轨显示，缺轨保持选择并提示。LyricsUiControllerTest.kt:120–203、365–462、558–601 有对应断言，包括重试后取词次数增加、播放命令为空。三轨测试 396–410 从 4900 ms 到下一行仅差 100 ms，仍用真实单调钟，建议注入固定时钟消除慢机竞态。
- **跟随与高刷。** LyricsTimelineTest.kt:225–259 对 1000 px 视口断言 420 px 锚点。LyricsScreen.kt:475–528、571–580 监听真实拖拽，可打断滚动，松手或取消后等 3 秒，亦可点“回到当前”或点行定位立即恢复。控制器 283–339 与测试 623–665 意图一致，未见独立 W-T16 完成报告可交叉核对。独立页 LyricsScreen.kt:102–112 复用高刷效果，player/PlayerScreen.kt:100、167 在嵌套时只保留外层申请，motion/AndroidHighRefreshEffect.kt:89–93、115–150 对禁用直接返回，退后台或离开外层恢复。未见装饰插槽或贴纸。
- **范围。** 集成差异仅六个歌词主文件、两个测试和 PlayerScreen。无网络或协议直连，未改 domain、data、playback、motion、PlayerUiController、依赖或锁文件，无 Thread.sleep。`git diff --check 8995f3b^ 8995f3b` 通过。未在本机运行 Gradle，未验证 K80 手感、真实曲目对轴、实际刷新率及帧耗时。
