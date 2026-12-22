# E6 R-T17-FIX1 队列 UI 复验意见

**再退回**。集成提交 `992bfbf`（原 `1c98cc3`）关闭了阻断 1、3，阻断 2 在两个端口的错误快照冲突时仍可复现。协调者经 gh 回读该提交的 GitHub Actions 运行 `51104901052` 为 completed/success，verify 成功。本次静态核对实现与断言，未在本机跑 Gradle，未做真机滚动、排版或播放验证。下文队列文件位于 `:ui` 的 queue 包。

## 阻断 2 仍有一条路径可重试不可重试的错误

QueueUiController.kt:462–469 优先返回非空的队列错误。QueueUiState.kt:390–406 也以同样顺序决定徽标和重试资格。两个入口虽然已共享检查（QueueUiController.kt:139–145、163–171、483–486），但会一起接受过期的网络错误。

1. 同一当前 ID 先出现 NETWORK，用户重试。队列仍保留 NETWORK 时，播放器先报告该 ID 的 Error / REFUSED。EnginePlayerPort.kt:50–72 与 EngineQueuePort.kt:46–73 分别每 200 ms 采样，错误变化无需队列编辑，两帧没有原子交付保证。
2. 此时映射仍给出 canRetry 和 isRowClickable 为真。点行或点重试都会发 PlayerPort.play()。EnginePlayerPort.kt:75 转发后，PlaybackEngine.kt:162–167 在 Error 下重新 select，违反 docs/t17-queue-contract.md:23。Player.kt:29–30 明确 REFUSED 不可重试。
3. 请让展示与命令采用一致的判定，冲突时禁止旧 NETWORK 覆盖同 ID 的不可重试终态。可在发命令前核对即时快照及当前 ID。补测时先让两个端口均为 NETWORK，再只推播放器 REFUSED，保持队列原帧，断言行不可点、无重试按钮资格、点行和重试均返回 false、两个端口命令均为空。另保留一致的 NETWORK 正例。

现有 QueueUiControllerTest.kt:495–590 的断言对象正确。REGION / REFUSED 下点行和重试均无双端口命令，未确认的非当前项只发 JumpTo(id2)。NETWORK 下分别清点两次操作，每次仅发一个 Play，队列无命令。播放器先报 DECODE 的用例将队列错误置空，只覆盖回退分支，未触及上述冲突。Play 断言验证命令派发，实际出声不在该测试范围内。

## 已关闭的阻断

- **1，滚动冷却。** QueueUiController.kt:403–410、437–450、505–517 仅在进页、允许跟随且未拖动时切歌、主动定位时发新请求。QueueScreen.kt:179–197 仅以请求 token 启动效果，先记录已消费 token，再滚到请求携带的 targetIndex。QueueUiControllerTest.kt:409–493 使用与页面相同的决策函数。拖动跨行使下标从 1 变 2 再恢复，无新请求。冷却内切至 id1 时直接断言首行高亮，token 仍为 2，消费为空。截止时切歌及主动定位分别得到 3、4，各消费一次，再取为空。QueueUiStateMapperTest.kt:310–357 另验无请求、同 token 换下标、新请求去重及负下标。
- **3，试听与降档。** QueueUiState.kt:32–75、409–441 保留请求档位、降档枚举及文案。QueueScreen.kt:604–648、793–809 把 availabilityBadgeText 的结果传给徽标正文。QueueUiStateMapperTest.kt:174–258 直接比较最终文本，包括“试听 00:20 - 00:50”“请求SQ · 实际可用（档位不可用已降档）”“请求HQ · 实际可用（账号权益受限已降档）”和未降档的“SQ”。domain 的 Browse.kt:18 仅提供 requested 和 reason，界面未推断降档后的具体档位。

## 建议与回归

- QueueUiControllerTest.kt:205–265 比较撤销前后当前 ID 和播放标记，也验证撤销当前项后仍为 id1 且在播。299–313 在 jumpToHandler 内读取挂起值，返回后断言所捕获的值为空，能检出命令后才清除的错误。
- QueueUiController.kt:271–278、519–526 在 remove 返回后立即重读快照。QueueUiControllerTest.kt:343–381 的替身仅同步修改快照，不再通知观察者，提交后仍只见 id1、id3。
- 方案 A 的暂隐、撤销、到期单次提交、连续移除及离页提交路径保留。循环和随机仍只发 PlayerPort，跳播、重排和移除经 QueuePort。拖动预览与拒绝回滚、空队列、单曲禁拖、重复曲目独立 ID 和元数据占位的既有覆盖保留。差异仅 queue 包三个主文件及两个既有测试文件，共 17 个测试，无 Thread.sleep。git diff --check 通过。
