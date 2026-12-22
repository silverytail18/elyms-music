# E6 R-T18F 播放历史 UI 复核

**退回。** 集成提交 `7f51d16`（原 `b07ee6c`）有两项阻断。按 W-T18F 原简报及 `docs/t18-history-contract.md` 静态复核。按完整提交 SHA 查询到 [GitHub Actions 51106643496](https://github.com/silverytail18/elyms-music/actions/runs/51106643496) 为 completed/success，verify 成功。未在本机运行 Gradle，未做真机实播。下文 UI 文件均位于 `:ui` 的 history 包，入口位于 catalog 包。

## 阻断项

1. **订阅建立期间离页可能永久遗留监听器。** HistoryScreen.kt:70–76 在离页时取消启动协程并关闭控制器。HistoryUiController.kt:61–92、98–106 在 IO 中注册，等切回调用线程后才保存句柄。若端口已注册、主线程尚未恢复时离页，stop() 看到的句柄仍为空，withContext 取消时丢弃返回值，直接从第 68 行抛出，无法执行 staleHandle 的关闭。HistoryStore.kt:70–76、98–103 仍持有监听器及其捕获的控制器。代次检查能丢弃回调，却无法释放订阅。请在 IO 块内取得句柄后立即按 epoch 和 scope 接管或关闭，确保取消路径也释放资源。补测首帧注册后、启动协程恢复前取消并离页或换代，断言旧端口 activeObserverCount 为零。现有 HistoryUiControllerTest.kt:306–364 仅覆盖启动完成后的换代。
2. **清空返回时可能覆盖随后起播的新记录。** HistoryUiController.kt:177–199、268–298 在收到端口空帧后，仍会在协程恢复时无条件写 Empty。PlaybackEngine.kt:63–87 中 PlaybackHistory 释放清空锁后允许新起播落盘。若此时主线程尚未恢复，观察者可以先收到新记录并写入 Content，再被第 193 行覆盖。磁盘仍有记录，页面却一直显示空态，直到下次通知或重新进入。请以有序订阅帧为准，或用帧版本保护即时回空，失败重读回填（202–230 行）也应避免覆盖更新的帧。补测让端口清空推空帧，在恢复确认协程前再推一首新歌，断言确认框关闭、只清一次、最终仅显示新歌。保留无新记录时立即回空的断言。

## 重播与生产装配

**状态层已验、生产接线待 E7。** HistoryScreen.kt:81、143–150 传递行 trackId，HistoryUiController.kt:238–261 从当前列表匹配最新 trackId 和 mediaId。HistoryUiState.kt:90–110 新建入队 UUID，空队列 enqueueNext 后 play，非空则 enqueueNext、next、play。HistoryUiControllerTest.kt:119–219 断言 777 和 888 对应的媒体标识、命令顺序、未知曲目及拒绝入队时不发播放命令。未注入命令提示“当前暂未连接播放控制”，入队失败或同步异常提示“重播失败，请稍后重试”。命令返回成功只代表已发出，异步取源失败或已关闭引擎的静默返回无法由此判断。

QueueEngine.kt:100–125、133–147 将新项插入实际播放顺序的当前项之后，空队列直接选中。EnginePlayerPort.kt:75–77 转发到 PlaybackEngine.kt:162–168、188–190，手动 next 使用 auto=false，可跨过单曲循环。上述路径要求队列与引擎共用实例。ElymsApplication.kt:14–24 和 PlaybackService.kt:58 起已有访客队列、历史和引擎，但生产代码没有调用 CatalogShellScreen 或构造 EnginePlayerPort。E7 第 21 项需注入同代 PlaybackHistory、同一队列及有效播放器或等效重播命令，再验入口、目标曲起播及异步失败提示。

## 其余核对

- **契约与状态**。HistoryUiState.kt:60–74、131–173 直接按 byTrack 顺序映射 latest、封面键、最近时间和次数，列表以 trackId 为键。界面使用标题首字占位。未直连存储、重复聚合、写入真实记录或提供单条删除。FakeHistoryPort 分 scope 回放、去重和移除订阅。HistoryUiStateMapperTest.kt:23–170 与 HistoryUiControllerTest.kt:30–116 覆盖最近倒序、同歌多次、最新元数据、加载转空、实时更新及错代隔离。
- **确认流程**。HistoryScreen.kt:160–181 明示“将删除全部本地播放历史，且不可恢复”，取消和外部关闭共用取消路径。HistoryUiControllerTest.kt:222–303 断言未请求直接确认、仅请求、取消均零调用，再次请求并确认恰一次且回空。失败或异常重读、保留内容并展示安全提示。并发例外见阻断项 2。
- **时间边界**。HistoryTimeFormatter.kt:15–38 默认系统时区，测试显式注入 Asia/Shanghai 和 UTC。HistoryTimeFormatterTest.kt:26–123 覆盖同日、午夜、跨年昨天、往年、闰日、未来日期及时区差异。非阻断建议补同日未来时刻，当前 14:00 看同日 15:00 会显示“今天 15:00”，与第 19 行注释中所有未来时刻显示完整日期的表述不一致。请统一注释、分支和断言。
- **入口与范围**。CatalogShellScreen.kt 的 91 行差异逐段核对。第 36–84 行增加导入、可选注入、开关和命令选择，第 95–134 行离开“我的”关闭历史、有端口才提供入口，第 149–182 行调整历史页标题、返回及刷新，第 221–234 行仅替换“我的”容器内容，第 274–291 行在非详情区复用 CatalogRow。推荐、搜索、原歌单详情及三栏切换语义保留。其余九个文件均在 history 主包和测试包，FakePlaybackQueue 仅在测试侧。未改 domain、data、playback、player、motion、lyrics、queue、构建依赖或锁文件。集成差异通过 git diff --check。
