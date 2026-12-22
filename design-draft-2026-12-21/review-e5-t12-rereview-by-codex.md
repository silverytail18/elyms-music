# E5 播放页 T12-FIX 复验（Codex，R-T12-2）

**结论为通过（静态复验）。** 对照[原意见](review-e5-t12-by-codex.md)检查 `807650f..447b001`，播放页两项阻断均关闭，未发现新增阻断或原断言放宽。返工 CI 在依赖校验阶段失败，单测和构建结果仍待补证。

## 阻断 1 已关闭，旧拖动不会定位新曲

`PlayerScreen.kt:92–131,683–706` 按 entryId 和 seekEnabled 重建滑杆，回调捕获该滑杆的条目。首次移动以该 ID 申请手势，销毁时取消。A 的迟到移动即使尝试重新申请，也会因当前为 B 而失败，迟到松手也无法取走 B 的手势。

`PlayerUiController.kt:168–263,355–393,419–459` 核对控制器、手势序号及条目，换项或失去拖动条件即作废。提交前读取 `port.snapshot()`，要求条目仍匹配、相位为 Buffering、Ready、Playing 或 Paused 且时长为正。成功时按即时窗口钳制并先清手势再派发。

核对 `PlayerUiControllerTest.kt` 两条新增时序：

- 第 448–493 行从 A 的 60% 直接切入可拖动的 B，旧手势继续移到 70% 并松手均返回 false，B 保持 5 秒，命令列表为空。回到 A 仍拒绝原句柄。再到 B 新拖至中点，完整列表仅含 `SeekTo(45000)`。
- 第 494–548 行静默切到 B，明确断言 UI 仍为 A。松手返回 false，命令为空，UI 同步到 B 的 2 秒。同项静默变为 Preparing 且时长未知也零派发。B 恢复后新手势仅派发一次 `SeekTo(45000)`。

适用边界为本次播放页实际使用的句柄路径。控制器仍保留省略 expectedEntryId 的无句柄重载（第 286–324 行），直接调用旧式 update 可在 B 新建拖动，无法辨认来自 A 的移动。检索生产调用点，播放页均传入手势句柄。后续接入滑杆应沿用该路径。

## 阻断 2 已关闭，同向切歌节流跨条目保留

`PlayerUiController.kt:135–151,419–469` 按命令分别计时。条目或相位变化只移除 PLAY、PAUSE、RETRY，保留 NEXT 和 PREVIOUS。拒绝连点不会延长窗口。

- Controller 测试第 549–614 行在 1000 ms 发 next，推入 B Preparing 并确认仍允许切歌。1050 ms 再点被拒，列表仅有 Next，同刻 previous 成功。推入 A Preparing 后 1100 ms 再点 previous 被拒。1250、1300 ms 各方向恰满 250 ms 后均成功，完整序列为 Next、Previous、Next、Previous。
- 第 615–668 行模拟端口在命令内部同步换项且不发帧，命令后读快照同样保留两个方向的节流。第 669–714 行验证 Preparing 连点暂停受限、超时可重发、同相位换项可立即暂停。该例未单独切换相位，仅相位变化时的重置由代码核对。

## 回归及运行证据

逐方法对照 `0145d5f` 与 `447b001`。Controller 原 9 例和 Mapper 原 10 例中的 9 例方法体逐字一致。Mapper 的 `unknownOrZeroDurationDisablesSeekAndShowsStaticProgress` 原 8 条断言全部保留，末尾追加 4 条，覆盖试听窗口时长未知及 Error 带正时长时禁拖。Controller 新增 5 例，合计 24 例。对照冻结提交 `290c8ac`，`domain/` 与 `docs/t12-player-contract.md` 均无差异。

[返工运行 50981391176](https://github.com/silverytail18/elyms-music/actions/runs/50981391176/job/157390104505) 的 verify 在解析 Kotlin Android 2.0.21 插件时因 POM 依赖校验失败而停止，未进入单测。需协调者核实依赖并回读后续运行。[E5-LOG](E5-LOG.md) 的 50973499220 仅对应原版。遵守仓库约束，未在本机跑 Gradle，未实测 Compose 触摸事件。
