# E6 R-T16-FIX 逐字歌词页复验意见

**通过。** [原复核](review-e6-t16-by-codex.md)的五项阻断均已解除。已核对 `impl/e6-lyrics-queue` 的 `78fa0b3` 与 `18fc1e0`，前者已包含在后者的历史中。除特别注明外，行号指 `18fc1e0` 的 `:ui` 模块，歌词文件在 `my.elyms.music.ui.lyrics` 主源码或同包测试目录。

## 1. 测试时钟与集成 CI

`78fa0b3` 只改了 LyricsUiControllerTest.kt:605，将时钟改为 `var`，原 634、645、650 行可依次推进 500、2,999、1 ms。集成后对应 612、642、653、658 行。测试还核对了 2,999 ms 时仍暂停、满 3 秒发出新令牌，以及主动回中立即恢复。

按完整 SHA 回查 [Android 51141072356](https://github.com/silverytail18/elyms-music/actions/runs/51141072356) 和 [verify 157936633012](https://github.com/silverytail18/elyms-music/actions/runs/51141072356/job/157936633012)，均为 `completed/success`。日志检出 `18fc1e0baab6e5581accd1eff8c349b5ff7ebc46`，运行 `testDebugUnitTest assembleDebug`，依次看到 `:ui:compileDebugUnitTestKotlin`、`:ui:testDebugUnitTest`、`:app:assembleDebug` 和 `BUILD SUCCESSFUL`。UI 单测任务实际执行，无跳过、缓存命中或无源标记。未以仅含第一笔修复的 51128731307 代替。

逐名对照 `8995f3b`，保留 LyricsTimelineTest 的 6 例及 LyricsUiControllerTest 的 8 例，后者另加 4 例，共 18 个 JUnit 测试。未见忽略注解或测试筛选，均纳入本次全量 UI 单测。日志未逐例打印，工作流仅上传 debug APK，无法从 XML 单独核计逐例结果。

## 2. 即时换曲与迟到结果

- LyricsUiController.kt:466–505、550–568 先核对请求序号、代次、缓存条目和曲目，再读取 `playerPort.snapshot()`。即时条目或曲目任一变化都先走 348–375、411–464 的重置与重新取词流程，并从旧交付返回。此检查位于所有结果分支之前。可用文档仍核对代次与曲目，过期作用域错误仍丢弃（507–547）。
- LyricsUiControllerTest.kt:730–841、1167–1183 的替身只改即时快照，不通知观察者。A 切 B 后返回 A 成功，B 切同曲另一条目后返回 B 成功，重复条目切 C 后返回旧网络错误。每次均核对新条目和加载态，检查历史中未出现相应旧词或错误，最终还核对 C 的歌词正文。
- 同文件 843–944 在同一测试调度器上用 `withContext(NonCancellable)` 继续等待。切换后两次旧成功、C 已可见后一次旧失败，计数为 3。FakeLyricsPort.kt:58–65 直接返回替身结果，控制器 476–485 随即调用交付函数，中间没有额外挂起点。两组均在启动前用 `UnconfinedTestDispatcher` 收集状态，覆盖这些确定性时序中的中间发布。断言针对控制器可见状态，未做屏幕逐帧采集。

## 3. 换代和登出首帧

LyricsScreen.kt:124–142、199–214 将控制器、收集、交互回调及内容放在同一个按账号代次和两个端口划分的 `key` 内，旧控制器退出时停止。传入内容之前同步执行 LyricsUiState.kt:284–335 的屏蔽逻辑。LyricsUiControllerTest.kt:946–1012 先取得带滚动请求的第一代可用状态，再分别断言换代为 Loading、传 null 为 Empty 且提示 EMPTY_NO_SCOPE，两者都清空滚动请求。还覆盖外层代次正确但文档错误，以及新控制器在 `start()` 前的初值。首帧依据为投影函数和初值单测加组合接线核查。

## 4. 滚动命令

LyricsUiController.kt:154–164、289–295、466–474、514–545、564–589 在换轨、开始拖动、换目标和无可跟随结果时清旧命令。唯一的生产构造点写入条目、曲目和轨道。LyricsScreen.kt:523–567 与 LyricsUiState.kt:194–222 在消费前检查测量状态、令牌、手滚或冷却、缺轨、身份、活动行和索引范围。

LyricsUiControllerTest.kt:1014–1165 覆盖 A 的索引 20 切到同样有 25 行的 B 前奏，消费令牌重置为 0 也拒收旧请求。B 进入活动行后能消费新请求。切至缺失翻译再返回原文得到新令牌。冷却 1 秒时同样往返无请求且拒收旧令牌，满 3 秒才恢复。三种场景均有正反断言。

## 5. 播放页入口

player/PlayerScreen.kt:139–175、211–213、379–394、935–1003 中，外部回调优先，其次由歌词端口打开屏内页。队列入口存在时用并排按钮，否则独立卡片仍可点击。两种布局互斥，都只显示入口。未装配时分别禁用并显示“歌词不可用”或移除点击并显示“暂不可用”。旧 `lyricsLines` 参数仍传给控制器兼容原接口，展示层不再读取预览正文、推断“暂无歌词”或调用预览开关。PlayerUiController 未改。

## 6. 建议与回归边界

- LyricsTimeline.kt:112–123 把外推限制在 0–200 ms，LyricsTimelineTest.kt:135–156 覆盖超大和负参数。LyricsUiController.kt:591–617、692–708 按文档引用和所选轨复用行表及起点表。LyricsScreen.kt:148–185 达到上限或曲尾即停，等新锚重启。三轨测试 402–420 固定时钟，消除了 4,900 ms 处距下一行仅 100 ms 的慢机竞态。上述改动合理。
- 四种取词结果、Loading、Empty 仍分开渲染（LyricsScreen.kt:285–351）。三轨独立计时，缺轨显式提示，仅网络错误可重试且不发播放命令。试听坐标、定位重锚、42% 锚点和活动行局部扫亮逻辑保留。按 LyricsTheme.kt:41–72 复算，浅、深次级实色灰对指定底色为 6.83∶1、9.37∶1，高亮为 6.31∶1、10.09∶1。独立页仍申请高刷，嵌入时仅播放页申请（LyricsScreen.kt:110–113，PlayerScreen.kt:100、174）。未见新增装饰。
- **非阻断跟进。** LyricsScreen.kt:157–164 若效果启动时已经封顶，会更新绘制位置并直接返回，未执行 175 行的活动行同步。建议补测延迟启动恰好跨行的情况。另可在 Compose 上验证快速连续交付时若 Loading 未被组合，497 行记住的列表位置是否留到新曲前奏，现有测试只检查命令。原建议中定位回执前先到旧位置采样的情况仍未单测，控制器 348–362 仍按下一份快照重锚。
- 两笔提交分别通过 `git diff --check`。改动合计只涉及四个歌词主文件、PlayerScreen 和两个歌词测试，未见 `Thread.sleep`、端口外直连或依赖变更。未在本机运行 Gradle。动态封面合成对比度、K80 实际刷新率、帧耗时与真实曲目对轴仍待设备验收。
