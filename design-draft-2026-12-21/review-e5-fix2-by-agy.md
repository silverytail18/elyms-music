# E5 复核意见 R-FIX2（agy 复核：W-FIX2 SessionPlayer 监听器过滤；原主责 Codex）

- **复核对象**：集成提交 `68ccba1`（Worker 原提交 `67e546f`）「统一会话播放器命令查询与监听事件过滤，补齐监听器移除测试」（基线 `impl/e5-player-ui`，3 个文件，+161 / -6）
  - `playback/src/main/kotlin/my/elyms/music/playback/SessionPlayer.kt`（+88 / -6）
  - `playback/src/test/kotlin/android/util/SparseBooleanArray.kt`（+13 / -0）
  - `playback/src/test/kotlin/my/elyms/music/playback/PlaybackEngineTest.kt`（+60 / -0）
- **构建证据**（按 `AGENTS.md` 规定本机不跑 Gradle，且本机无 `gh` CLI，CI 证据由协调者回读提供，见回执 `msg_5d22dc2a0c60`）：
  - `Android` 工作流 run `50992490366`（`68ccba1`）：`status=completed`，`conclusion=success`（`verify` 通过）
- **复核结论**：**通过**（阻断项 **0**；非阻断建议 **4** 项）

---

## 一、逐项核对清单

### 1. 过滤一致性 — 通过

| 核对子项 | 结果 | 代码定位与分析 |
|---|---|---|
| **单一事实来源** | **通过** | `SessionCommands`（`SessionPlayer.kt:9-30`）集中维护唯一的 `hidden`（6 项）与 `navigation`（2 项）集合，无第二份位掩码或命令清单。`SessionCommands.filter(commands)`（L25-29）内部调用 `adjust({ builder.remove(it) }, { builder.add(it) })`。 |
| **查询与事件过滤同源** | **通过** | `SessionPlayer.getAvailableCommands()`（L111）与 `SessionListener.onAvailableCommandsChanged()`（L47-48）均直接调用 `SessionCommands.filter(...)`；`SessionPlayer.isCommandAvailable(command)`（L113-114）调用 `SessionCommands.available(command)`，与 `filter` 满足集合等价：由于 `hidden ∩ navigation = ∅`，`(S \ hidden) ∪ navigation` 与 `c in navigation \|\| (c !in hidden && c in S)` 严格一致。 |
| **隐藏与保留命令核对** | **通过** | 事件中确定剔除 `COMMAND_PREPARE(2)`、`COMMAND_SEEK_TO_MEDIA_ITEM(10)`（含同值弃用别名 `COMMAND_SEEK_TO_WINDOW`）、`COMMAND_CHANGE_MEDIA_ITEMS(20)`、`COMMAND_SET_MEDIA_ITEM(31)`、`COMMAND_SET_REPEAT_MODE(15)`、`COMMAND_SET_SHUFFLE_MODE(14)`；显式补充/保留 `COMMAND_SEEK_TO_NEXT(9)` 与 `COMMAND_SEEK_TO_PREVIOUS(7)`；其余窗口内动态定位（如 `COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM`、`COMMAND_SEEK_BACK`、`COMMAND_SEEK_FORWARD`、`COMMAND_SEEK_TO_DEFAULT_POSITION`）及播放控制命令按底层原样保留。 |

### 2. 监听器管理 — 通过

| 核对子项 | 结果 | 代码定位与分析 |
|---|---|---|
| **重复 `addListener` 幂等** | **通过** | `SessionPlayer.addListener`（`SessionPlayer.kt:96-103`）标注 `@Synchronized`，先判 `if (listener in listeners) return`，重复注册直接返回，不会向底层重复挂接也不会覆盖原映射；且先调 `super.addListener(wrapper)` 成功后再写入 `listeners[listener] = wrapper`，异常时不留脏项。 |
| **`removeListener` 幂等与无泄漏** | **通过** | `SessionPlayer.removeListener`（`SessionPlayer.kt:105-109`）标注 `@Synchronized`，执行 `val wrapper = listeners.remove(listener) ?: return` 再调用 `super.removeListener(wrapper)`。未注册或重复移除直接返回，移除后 `listeners` 中不再保留强引用，底层注销后不再投递任何事件。 |
| **多监听器隔离** | **通过** | 每个外部 `listener` 对应独立的 `SessionListener(listener)` 实例，移除 `a` 仅摘除 `a` 的包装实例，不影响 `b` 继续接收过滤后命令事件与其他回调。 |
| **`equals`/`hashCode` 与 `ForwardingPlayer` 去重语义** | **通过** | 对照 Media3 1.5.1 `ForwardingPlayer.java` 源码：`ForwardingPlayer.addListener(l)` 向底层注册 `new ForwardingListener(this, l)`，`removeListener(l)` 向底层传入 `new ForwardingListener(this, l)`；`ForwardingListener.equals/hashCode` 比较 `(forwardingPlayer, listener)`。`SessionListener` 为普通 `private class`（非 `data class`），沿用引用相等与身份哈希码；`addListener(a)` 与 `removeListener(a)` 传给 `super` 的是**同一个 `wrapper` 引用**，因此 `ForwardingListener` 的 `equals`/`hashCode` 严格匹配，底层 `ListenerSet` 精确命中移除；不同监听器的 `wrapperA` / `wrapperB` 互不碰撞。 |

### 3. 事件转发完整性 — 通过

- **实现方式**：`SessionListener`（`SessionPlayer.kt:34-91`）显式 `override` 全部回调，**未依赖 Kotlin `by` 委托**（避免 Kotlin 接口委托对 Java `default` 方法在默认编译器模式下可能遗漏转发或回退到空实现的风险）。
- **挂接顺序**：`SessionPlayer.addListener` 通过 `super.addListener(wrapper)` 注册（L101），完整调用链为 `ExoPlayer → ForwardingPlayer.ForwardingListener → SessionListener → 外部 listener`，保证 `onEvents(player, events)` 收到的 `player` 参数仍是 `SessionPlayer` 实例（外部在 `onEvents` 中查询 `player.availableCommands` / `isCommandAvailable` 亦走过滤口径）。
- **逐一对照 Media3 1.5.1 `androidx.media3.common.Player.Listener` 全部 37 个接口方法**（直接核对 `androidx/media` tag `1.5.1` 的 `Player.java`，0 个被吞）：

| # | `Player.Listener` 方法（Media3 1.5.1） | `SessionListener` 行号与转发方式 |
|---|---|---|
| 1 | `onEvents(Player, Events)` | L35 原样转发 |
| 2 | `onTimelineChanged(Timeline, Int)` | L36-37 原样转发 |
| 3 | `onMediaItemTransition(MediaItem?, Int)` | L38-39 原样转发 |
| 4 | `onTracksChanged(Tracks)` | L40 原样转发 |
| 5 | `onMediaMetadataChanged(MediaMetadata)` | L41-42 原样转发 |
| 6 | `onPlaylistMetadataChanged(MediaMetadata)` | L43-44 原样转发 |
| 7 | `onIsLoadingChanged(Boolean)` | L45 原样转发 |
| 8 | `onLoadingChanged(Boolean)`（deprecated） | L46 原样转发（注：外层 `ForwardingListener` 会将底层 `onLoadingChanged` 转给 `onIsLoadingChanged`，直调则转发至 `onLoadingChanged`，均不丢事件） |
| 9 | `onAvailableCommandsChanged(Commands)` | L47-48 **经 `SessionCommands.filter` 过滤后转发** |
| 10 | `onTrackSelectionParametersChanged(TrackSelectionParameters)` | L49-50 原样转发 |
| 11 | `onPlayerStateChanged(Boolean, Int)`（deprecated） | L51-52 原样转发 |
| 12 | `onPlaybackStateChanged(Int)` | L53 原样转发 |
| 13 | `onPlayWhenReadyChanged(Boolean, Int)` | L54-55 原样转发 |
| 14 | `onPlaybackSuppressionReasonChanged(Int)` | L56-57 原样转发 |
| 15 | `onIsPlayingChanged(Boolean)` | L58 原样转发 |
| 16 | `onRepeatModeChanged(Int)` | L59 原样转发 |
| 17 | `onShuffleModeEnabledChanged(Boolean)` | L60-61 原样转发 |
| 18 | `onPlayerError(PlaybackException)` | L62 原样转发 |
| 19 | `onPlayerErrorChanged(PlaybackException?)` | L63 原样转发 |
| 20 | `onPositionDiscontinuity(Int)`（deprecated） | L64 原样转发 |
| 21 | `onPositionDiscontinuity(PositionInfo, PositionInfo, Int)` | L65-66 原样转发 |
| 22 | `onPlaybackParametersChanged(PlaybackParameters)` | L67-68 原样转发 |
| 23 | `onSeekBackIncrementChanged(Long)` | L69-70 原样转发 |
| 24 | `onSeekForwardIncrementChanged(Long)` | L71-72 原样转发 |
| 25 | `onMaxSeekToPreviousPositionChanged(Long)` | L73-74 原样转发 |
| 26 | `onVideoSizeChanged(VideoSize)` | L75 原样转发 |
| 27 | `onSurfaceSizeChanged(Int, Int)` | L76 原样转发 |
| 28 | `onRenderedFirstFrame()` | L77 原样转发 |
| 29 | `onAudioSessionIdChanged(Int)` | L78-79 原样转发 |
| 30 | `onAudioAttributesChanged(AudioAttributes)` | L80-81 原样转发 |
| 31 | `onVolumeChanged(Float)` | L82 原样转发 |
| 32 | `onSkipSilenceEnabledChanged(Boolean)` | L83-84 原样转发 |
| 33 | `onCues(List<Cue>)`（deprecated） | L85 原样转发 |
| 34 | `onCues(CueGroup)` | L86 原样转发 |
| 35 | `onMetadata(Metadata)` | L87 原样转发 |
| 36 | `onDeviceInfoChanged(DeviceInfo)` | L88 原样转发 |
| 37 | `onDeviceVolumeChanged(Int, Boolean)` | L89-90 原样转发 |

### 4. 测试存根审查（`android/util/SparseBooleanArray.kt`）— 通过

| 核对子项 | 结果 | 代码定位与分析 |
|---|---|---|
| **打包边界** | **通过** | 位于 `playback/src/test/kotlin/android/util/SparseBooleanArray.kt`，仅属于 `:playback` 的 JVM `test` 源集，**不会进入 `main` 源集或任何 APK/AAR 生产打包**，也不向 `:app` / `:domain` / `:source-api` 传递。 |
| **与 Android 原生及 Media3 `FlagSet` 语义一致性** | **通过** | 对照 Media3 1.5.1 `FlagSet.java` 全部调用点：`Builder()` 无参构造、`append(flag, true)`、`delete(flag)`、`get(flag)`（缺省返回 `false`）、`size()`、`keyAt(index)`。存根底层使用 `sortedMapOf<Int, Boolean>()`（`TreeMap`），严格按键升序维护且覆盖同键不重复，与 Android 原生语义一致，不会掩盖真实失败。<br>**补充核对 `FlagSet.equals`/`hashCode`**：Media3 1.5.1 `FlagSet` 在 `Util.SDK_INT < 24` 时逐项比较 `size()` 与 `keyAt(i)`，仅在 `Util.SDK_INT >= 24` 时调用 `flags.equals(that.flags)`。当前纯 JVM 单测环境 `Build.VERSION.SDK_INT == 0 < 24`，故测试中 `assertEquals(session.availableCommands, received)` 走的是逐项键值比较，判定真实有效（见非阻断建议 #1）。 |
| **Classpath 污染风险** | **通过** | 核查 `:playback` 全部 4 个测试文件（`PlaybackEngineTest`、`DecryptingDataSourceTest`、`EnginePlayerPortTest`、`QueueEngineTest`），均为纯 JVM JUnit4 单测、未引入 Robolectric，无任何用例依赖 `android.jar` stub 的 `not mocked` 异常。仅在未来 `:playback` 引入 Robolectric 时需移除此存根以免类路径冲突（已记入非阻断建议 #1）。 |

### 5. 测试真实性 — 通过

| 核对子项 | 结果 | 代码定位与分析 |
|---|---|---|
| **既有测试无放宽** | **通过** | `PlaybackEngineTest.kt` 变更统计为 `+60 / -0`，既有全部用例零修改、零放宽。 |
| **事件命令集过滤断言** | **通过** | `sessionCommandEventsAreFilteredAndListenersDetachIndependently`（`PlaybackEngineTest.kt:312-370`）通过 `Proxy.newProxyInstance` 捕获挂接到 `delegate` 的包装监听器并驱动真实 `SessionPlayer`：断言收到的 `Player.Commands` 不含 `COMMAND_PREPARE` 与 `COMMAND_SEEK_TO_MEDIA_ITEM`、保留 `COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM`、包含 `COMMAND_SEEK_TO_NEXT`/`COMMAND_SEEK_TO_PREVIOUS`，且与 `session.availableCommands` 逐项相等（L349-355）；同时验证非命令回调 `onPlaybackStateChanged(STATE_READY)` 原样送达（L356）。 |
| **重复注册 / 移除后零事件 / 多监听器隔离** | **通过** | 重复 `addListener(a)` 两次后注册 `b`，断言底层仅挂接 2 个包装监听器（L340-343）；连续 `removeListener(a)` 两次幂等后，通过 `listeners.single()` 向剩余监听器派发 `Commands.EMPTY`，断言 `a.changes.size == 1`（移除后零新事件）、`b.changes.size == 2` 且 `b` 收到更新后的过滤命令集（L359-366）；最后移除 `b` 并断言 `listeners.isEmpty()`（L367-368）。 |

### 6. 回归面 — 通过

- **公开 API 与冻结契约**：`:domain`、`docs/`、`EnginePlayerPort`、`PlaybackEngine` 均为 0 行改动；`SessionCommands`（`internal object`）、`SessionListener`（`private class`）、`SessionPlayer`（`internal class`）均为模块内实现细节，未变更任何公开 API 或已冻结的 `PlayerPort` 契约。
- **`PlaybackService` 接线**：`PlaybackService.kt` 0 行改动，`ExoOutput.controls()` 仍直接返回 `SessionPlayer(player, engine)` 交 `MediaSession.Builder(this, output.controls()).build()`；`MediaSessionImpl` 注册其内部 `PlayerListener` 时自动走覆写后的 `addListener`/`removeListener`，无接线回归风险。

---

## 二、阻断项

**无（0 项）。**

---

## 三、非阻断建议（共 4 项）

1. **【测试基础设施防护】`SparseBooleanArray` 存根建议补齐 `equals`/`hashCode` 并注明「仅限纯 JVM 单测」**：
   - **位置**：`playback/src/test/kotlin/android/util/SparseBooleanArray.kt:4-13`。
   - **说明**：当前纯 JVM 单测中 `Util.SDK_INT == 0 < 24`，`FlagSet.equals`/`hashCode` 走逐项 `keyAt` 比较，行为完全准确；但若未来有测试直接对 `SparseBooleanArray` 做等价比较或模拟 `SDK_INT >= 24`，缺省引用相等会导致假阴性失败；另若未来 `:playback` 引入 Robolectric，须移除该存根避免遮蔽框架类。建议补充 `equals`/`hashCode`（基于 `entries`）并在注释标明该前置条件。
2. **【测试覆盖补强】`PlaybackEngineTest` 新增用例可补 3 处轻量断言**：
   - **位置**：`playback/src/test/kotlin/my/elyms/music/playback/PlaybackEngineTest.kt:312-370`。
   - **说明**：当前已完整覆盖核心场景；后续可顺手补齐：① 对从未注册的监听器调用 `session.removeListener(unregistered)` 断言不抛异常且不影响既有监听器；② 触发一次 `onEvents(delegate, ...)` 断言外部收到的 `player === session`（显式锁住经 `super.addListener` 挂接 `ForwardingListener` 的行为）；③ 将其余 4 个被隐藏命令（`COMMAND_CHANGE_MEDIA_ITEMS` / `COMMAND_SET_MEDIA_ITEM` / `COMMAND_SET_REPEAT_MODE` / `COMMAND_SET_SHUFFLE_MODE`）一并加入初始 `commands` 验证剔除。
3. **【升级留痕】升级 Media3 版本时同步复查 `SessionListener` 转发清单**：
   - **位置**：`playback/src/main/kotlin/my/elyms/music/playback/SessionPlayer.kt:32-91`。
   - **说明**：当前已 100% 覆盖 Media3 1.5.1 的全部 37 个 `Player.Listener` 回调；若后续升级 `libs.versions.toml` 中的 `media3`（如 1.6+ 新增回调方法），因 `Player.Listener` 为 Java `default` 空实现，编译期不会报错，升级时需对照新版本接口补齐显式 `override`。
4. **【并发注记】`SessionPlayer.addListener`/`removeListener` 持实例锁调用 `super`**：
   - **位置**：`playback/src/main/kotlin/my/elyms/music/playback/SessionPlayer.kt:96-109`。
   - **说明**：Media3 `ExoPlayer` 与 `MediaSession` 均在主线程/Player Looper 调用且不反向回调 `SessionPlayer`，现网无死锁风险；如未来有跨线程测试桩在 `addListener`/`removeListener` 内同步反向调用 `SessionPlayer`，需注意锁序。
