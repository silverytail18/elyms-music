# E6 R-T17-FIX2 队列 UI 复验意见

**通过。** 集成提交 `a81566a`（原 `c9bcba1`）关闭了 FIX1 阻断 2 的剩余路径。同一当前项的队列仍报 NETWORK、播放器已报 REFUSED 时，行不可点，无重试资格，点行和重试均返回 false，两个端口均无命令。阻断 1、3 保持关闭。

据协调者用 gh 回读，GitHub Actions 运行 `51118325681` 的整仓结论为 `completed/failure`。158 项测试中仅 4 项失败，均为 HistoryUiControllerTest 的既有竞态测试（leaveDuringStart…、cancelAndScopeChange…、clearSuccess…、clearFailureReload…）。queue 包测试全部通过。整仓仍待 T18F-FIX2 集成后复核。本次静态核对源码与断言，未在本机运行 Gradle，未做真机验证。以下文件均在 `:ui` 的 queue 包内。

## 冲突判定与命令

- QueueUiState.kt:398–463 的 resolveEffectiveError 只合并当前行同 ID 的播放器 Error。两侧冲突时不可重试错误优先，两种不同的不可重试错误取播放器侧。播放器 REFUSED 覆盖队列 NETWORK 时，徽标不沿用队列的网络原因。映射与控制器共用 isEntryRetryable，播放器有 ID 且与当前行不符时拒绝重试。行可点性由 canRetry 派生（同文件 98–108）。
- QueueUiController.kt:140–148、163–173、465–499 在两个入口均即时读取双端口，队列帧未变时也会按播放器变化更新展示。点当前错误行进入重试前再次核对点击 ID 与即时当前项。直接重试按即时队列当前项核对播放器 ID。只有资格成立才发 Play。
- QueueUiControllerTest.kt:595–665 先验双端 NETWORK，两个入口各只发一次 Play，队列无命令。清空记录后仅播放器推 REFUSED，断言“暂无播放权益”、置灰、不可点、不可重试及双入口拒绝、双端口零命令。QueueUiStateMapperTest.kt:358–458 另验显式 REGION、反向冲突的“地区受限”和 ID 不符。
- QueueUiControllerTest.kt:667–839 的替身只通知首帧。静默切换播放器为 REFUSED、播放器 ID 不符、队列单侧变为 REFUSED 时均拒绝，恢复一致 NETWORK 后只发一次 Play。该测试先重试再点行，首次调用已刷新缓存。建议后续补一组点行先执行的独立用例，以便单独检出点行漏读即时帧的回归。现有点行代码已显式重读，原补测要求满足。

## 回归与范围

对照 `992bfbf`，仅上述两个主文件和两个测试文件有变化。QueueScreen 未改，滚动令牌的生成与消费、试听范围和降档文案未变。方案 A 的暂隐、撤销、到期单次提交、连续移除及离页提交逻辑保留。QueueUiControllerTest.kt:205–381、409–493 和 QueueUiStateMapperTest.kt:174–258、310–357 的既有断言未改。queue 包共 20 个测试，无 Thread.sleep。`git diff --check a81566a^ a81566a` 通过。
