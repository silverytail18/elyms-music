# E6 R-T17 队列 UI 复核意见

**退回**。集成提交 `cce551f`（原 `6b3b77c`）有三项阻断。协调者通过 gh 回读 GitHub Actions 运行 `51078588680` 为 completed/success，verify 成功。以下依据 W-T17 原简报、冻结契约及 R-T17 转述的方案 A 静态复核。该提交的 E6-LOG.md 仅记到运行时重启，未含裁决全文。未在本机运行 Gradle，未验真机手势、滚动或出声。

下文文件名相对 `ui/src/{main,test}/kotlin/my/elyms/music/ui/queue/`，播放页在同级 player 包。

## 阻断项

1. **滚动冷却被界面绕过**。QueueScreen.kt:175–185 同时用请求序号和当前下标启动滚动，只检查序号大于零。进页定位后序号已为正。用户滑到别处，松手后 4 秒内切歌，QueueUiController.kt:429–436、448–451 会保持序号，但 QueueUiState.kt:253–259 仍会更新下标，导致界面再次执行 animateScrollToItem。拖动预览跨过当前行也可触发。请仅在收到新的定位请求时滚动，目标取该次请求对应的位置。补验冷却中切歌只迁移高亮、拖动跨行不抢滚动、主动定位及冷却后切歌各滚动一次。QueueUiControllerTest.kt:354–386 只验证状态和序号，未覆盖界面消费。
2. **点击错误行能重试不可重试的错误**。QueueScreen.kt:452–456、524–528、620–625 隐藏重试按钮后整行仍可点。当前项为 REGION / REFUSED 且播放器处于 Error 时，QueueUiController.kt:149–171 直接走 play()，绕过 135–140 的 retryable 判断。EnginePlayerPort.kt:75 转发至 PlaybackEngine.kt:162–167，Error 下会重新 select。见 docs/t17-queue-contract.md:23 和 docs/t12-player-contract.md:15。请让当前错误行与重试按钮共享资格检查，保留未确认非当前项的跳播。QueueUiControllerTest.kt:391–432 只调用 retryCurrent()，需增加点整行的拒绝场景，断言两个端口均无命令，并验证网络错误可重试。
3. **试听范围未展示，降档原因丢失**。docs/t17-queue-contract.md:12 要求展示官方试听范围并保留请求档位和降档原因。QueueUiState.kt:333–342 计算了 rangeLabel，却将降档原因压成布尔值。QueueScreen.kt:593–607 两种徽标都只展示 label，试听仅显示“试听”，降档仍只显示请求档位。请展示起止时间，保留并明确呈现降档原因，区分请求档位与实际可用信息。QueueUiStateMapperTest.kt:174–193 仅检查布尔值及映射后的范围，需补验最终展示文本。

## 其余复核结果

- **方案 A 的控制器路径成立**。QueueUiController.kt:44–49、98–109、182–278、415–424 与 QueueScreen.kt:95–118 实现可注入时钟、默认 5 秒暂隐、撤销清挂起、到期或确认提交、离页及下一次移除或拖动前提交。新快照仍含该 ID 时保留挂起，跳播该 ID 前先清除挂起。挂起状态只在内存，进程死亡前未提交即未删除。挂起当前项无播放命令。
- **撤销测试**。QueueUiControllerTest.kt:190–313 用假时钟检查截止前零命令、新帧仍暂隐、撤销恢复完整 ID 顺序、当前项挂起前后播放命令为空、到期仅 Remove(id1) 一次、再次检查无重复、跳播仅 JumpTo(id2)、连续移除和离页按序提交。播放状态不变由无播放命令和代码路径支持，建议直接比较撤销前后当前 ID、播放标记，并在 jumpToHandler 内断言挂起已清。另建议 QueueUiController.kt:254–263 成功后立即对齐即时快照，避免异步通知前用旧快照重新显示刚删除的行。
- **命令与模式**。未直连引擎或 PlaybackQueue。QueueUiControllerTest.kt:67–188 分别断言循环、随机只发 PlayerPort，FakeQueuePort 的命令记录均为空（不统计读操作）。非当前项 JumpTo(id2)，正常当前项暂停或播放。随机下保留重排并说明只改编辑序。QueueScreen.kt:458–489 与 QueueUiController.kt:270–354 在拖动中只预览，松手比对实时 ID 序列后提交 Move(2,0)，拒绝 Move(0,2) 时重读回滚，外部改序或增删则取消。
- **边界与映射**。QueueUiStateMapperTest.kt:48–242 和 QueueUiControllerTest.kt:315–389 覆盖元数据占位、重复曲目独立 ID、当前标记、灰显及原因、空队列、单曲禁拖、最后一项暂隐与撤销、切歌跟随。未确认项保持可点。两个测试文件共 15 个用例，无 Thread.sleep。
- **入口与范围**。逐段核对 PlayerScreen.kt 的 150 行差异。导入、可选参数、端口变化时重置显示状态、外部回调优先、Box 内队列与播放内容切换、返回和封面透传、歌词与队列并列按钮均属入口接线。原播放暂停、上下首、重试、进度手势、模式、歌词回调未变。差异仅该文件及 queue 包内四个主文件和两个测试文件，未改 domain、data、playback、motion、lyrics、依赖或锁文件。
