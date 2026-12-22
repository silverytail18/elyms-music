# E5 T12 播放页异人复核（Codex）

**结论为退回，阻断 2 项。** 切歌后旧手势仍可定位新曲，实际切歌时连点保护也会失效。两项均可用现有 JVM 替身复现，无需改动冻结契约。

复核范围为 `impl/e5-player-ui` 的 `6fad63c..0145d5f` 全部 6 个新增文件，共 2692 行。与原提交 `7fac863` 的 ui 树一致。下文生产文件均位于 `ui/src/main/kotlin/my/elyms/music/ui/player/`，测试文件位于对应 test 目录。

## 阻断项

1. **旧拖动能误定位新曲。** `PlayerScreen.kt:97–98,216–221,649–653` 始终复用同一滑杆，没有按 entryId 隔离手势。`PlayerUiController.kt:158–187,194–205,237–253` 切歌只清空当前数值，后续移动回调可以直接重新建立拖动。给 A（100 秒）调用 updateSeekFraction(0.6)，推入可拖动的 B（90 秒），同一手势继续移动到 0.7 并松手，会向 B 发送 SeekTo(63000)。契约允许合并短暂的 Preparing 帧。另一个时序是 B 已成为端口当前项但尚未通知 UI，finishSeek 在派发后才读取即时快照，也会误投。建议把手势绑定到起始条目，切换时销毁旧滑杆手势或拒绝其后续回调，提交前用即时快照核对条目和可拖动条件。补测上述两种时序，均应零派发，再开始 B 的新手势应正常派发一次。`PlayerUiControllerTest.kt:221–226` 只测切歌后直接松手。
2. **连续点下一首或上一首可连跳两曲。** `PlayerUiController.kt:114–129,241–243,257–277` 首次 next 记时，端口切到 B 后同步读取快照，entryId 改变导致 clear() 同时清掉 NEXT。B 在 Preparing 也允许切歌（`PlayerUiState.kt:479–480`），50 ms 后第二次 next 会到达端口。previous 同理。真实路径见 `PlaybackEngine.kt:126–149`，队列同步移动后立即选择新项。`PlayerUiControllerTest.kt:346–351` 的 Fake 未换条目，漏掉了成功切歌路径。建议跨条目保留同方向切歌的节流时间，播放、暂停和重试可单独重置。测试在两次同向点击间推入 B 的 Preparing 帧，断言窗口内一次、过期后可再次派发，同时验证反向操作独立。

## 逐项核对

1. **契约通过。** 对照 `290c8ac`，domain 和 `docs/t12-player-contract.md` 未变。ui 的工程依赖只有 domain。七类命令均经 PlayerPort，重试复用 play。Fake 仅记录命令，显式推帧、同步首帧、相等去重、可退订。控制器无计时推算或独立播放状态。
2. **拖动部分通过，跨曲见阻断 1。** `PlayerUiState.kt:386–446` 优先使用拖动值。仅有条目、窗口时长为正且处于 Buffering、Ready、Playing、Paused 时启用。空队列、错误、试听窗口时长未知均禁用。整曲时长未知仍可拖已知片段。整曲游标加 startMs，整曲轴输入减 startMs，端口按冻结契约接收窗口相对毫秒。单次正常松手清值后派发一次。
3. **相位与错误通过，切歌防重复见阻断 2。** `PlayerUiState.kt:307–384,449–482` 覆盖八相位。无条目 Idle 为空，待入队标记可映射为等待。有条目 Idle、Ready、Playing、Paused、Ended 映射 Content。Preparing、Buffering 分别展示加载提示，主键显示转圈，有条目时可暂停、不可再次播放，同相位重复暂停受 250 ms 节流。Error 使用固定文案键，仅有条目的 NETWORK 可重试，无异常文本透传。
4. **档位与模式通过。** 标准、HQ、SQ 封顶，未发现 FLAC 或母带文案。试听隐藏档位，显示徽标、片段区间、高亮及整曲游标。循环按 Queue.kt 的 OFF → ALL → ONE → OFF，shuffle 单独取反，空队列也可设置。
5. **歌词通过。** `PlayerScreen.kt:769–842` 只展示入口、空态与纯文本折叠预览。结构化行仅读 text，Fake 的四行示例为本地合成文本，无逐字或同步滚动。
6. **封面符合原交付简报。** `PlayerScreen.kt:260–337` 默认用主题 surfaceVariant 与 Canvas 音符。coverKey 只区分无障碍描述并保留注入入口，未按键哈希取色。原 T12 简报明确要求主题色占位，故记录与复核提问的差异，不作阻断。检索 coil、AsyncImage、URL、HTTP 仅命中文案安全注释，无加载代码。
7. **单测覆盖原简报列明的基础用例。** Mapper 10 例覆盖相位、空队列、错误分类、档位、试听、未知及零时长等，Controller 9 例覆盖订阅、拖动、取消、模式、命令、节流和歌词。`PlayerUiControllerTest.kt:84–129` 在两帧后仍断言 45 秒，取消恢复 10.6 秒，上下界比较完整命令列表，重复 finish 返回 false 且总数仍为 1。第 131–202 行分别断言 20–50 秒窗口中点的相对 15 秒、整曲 35 秒和唯一 SeekTo(15000)，另比对整曲轴三次命令 [15000, 0, 30000]。漏加偏移、重复加偏移或多派发都会失败。第 239–320 行比对模式及五个传输命令的完整顺序。两项阻断涉及的事件交错尚缺覆盖。

## 非阻断建议

- `PlayerScreen.kt:73–89` 订阅跟随组合存续。装配迷你条时建议共用控制器，按可见生命周期管理订阅，避免后台仍每 200 ms 采样。
- 增加试听窗口时长为 null、Error 仍带正时长、忙态连续点击主键的独立断言，分别隔离时长门控、相位门控和暂停节流。

## 验证边界

按提交 SHA 回读 [Android Actions 50973499220](https://github.com/silverytail18/elyms-music/actions/runs/50973499220)，verify 成功，candidate、sign、publish 跳过。冻结契约运行号见 [E5-LOG](E5-LOG.md) 的 50961133446。上述反例为代码路径推演，未在本机运行 Gradle，未验证真机观感、触摸手感或系统手势取消行为。
