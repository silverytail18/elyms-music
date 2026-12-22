# E5 复核意见 R-CON（agy 复核：W-CON 播放 UI 契约 PlayerPort + EnginePlayerPort；原主责 Codex）

- **复核结论**：**通过**（0 阻断项，3 项非阻断建议；可据此冻结契约并推进下游 T12/T13）
- **复核对象**：提交 `290c8ac`（Worker 原提交 `cfaa6c9`）「定义播放页与迷你条共用的 PlayerPort，接入引擎采样并补齐测试和 T12」，位于分支 `impl/e5-player-ui`，相对基线 `c0cae53` 共 7 个文件（+404 / -2 行，其中 `design-draft-2026-12-21/E5-LOG.md` +3 行为协调者记录提交 `a917bd0`）
- **核对文件范围**：
  - `domain/src/main/kotlin/my/elyms/music/domain/Player.kt`（新增，82 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/EnginePlayerPort.kt`（新增，86 行）
  - `playback/src/main/kotlin/my/elyms/music/playback/PlaybackEngine.kt`（+16 行）
  - `playback/src/test/kotlin/my/elyms/music/playback/EnginePlayerPortTest.kt`（新增，171 行）
  - `playback/src/test/kotlin/my/elyms/music/playback/PlaybackEngineTest.kt`（+2 / -2 行）
  - `docs/t12-player-contract.md`（新增，44 行）
- **构建证据**（依 `AGENTS.md` 规定本机未运行 Gradle，仅认 GitHub Actions）：
  - `290c8ac` 对应 `Android` 工作流 run **`50961133446`**：`verify` **success**（协调者已回读确认）

---

## 一、阻断项

无（**0 项**）。

---

## 二、逐项核对清单

### 1. 契约红线 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| `:domain` 零反向依赖 | 通过。`domain/build.gradle.kts` 仅含 `testImplementation(libs.junit)`；`Player.kt` 仅 `import java.util.UUID`，其余类型（`Quality`、`Availability`、`Refusal`、`RepeatMode`）均来自同包 `my.elyms.music.domain`，未 import 任何 `:source-api` 或 `:playback` 类型 | `domain/build.gradle.kts:23-25`、`Player.kt:1-3` |
| 快照/命令面零敏感字段 | 通过。`PlayerSnapshot` 仅暴露 `entryId`、`trackInfo`、`phase`、`positionMs`、`durationMs`、`quality`、`availability`、`repeatMode`、`shuffle`、`error`、`isPlaying`；`PlayerPort` 9 个方法均无 URL、票据（vkey）、临时密钥（ekey）、Cookie、musickey、解密句柄或原始异常文本；`PlayerTrackInfo.toString()` 固定返回 `"PlayerTrackInfo(redacted)"` 防日志泄漏 | `Player.kt:6-22, 39-82` |
| `coverKey` 形态校验抗地址型反例 | 通过。`require(coverKey == null \|\| COVER_KEY.matches(coverKey))`，正则 `[A-Za-z0-9_-]{1,128}` 在 JVM `Regex.matches` 下执行整串严格匹配（含拒绝尾随换行）。反例逐类验证见下表 | `Player.kt:14-21` |

`coverKey` 反例校验矩阵（针对 `Regex("[A-Za-z0-9_-]{1,128}").matches(...)`）：

| 反例类别 | 示例输入 | 校验结果 | 拦截原因 |
|---|---|---|---|
| 协议头 / URL | `https://example.invalid/art`、`file:///etc/a`、`content://m/1`、`data:image/png;base64,...`、`elyms://art/1` | 拒绝（`IllegalArgumentException`） | 含 `:`、`/`、`.`、`,` |
| 路径分隔与穿越 | `a/b`、`a\b`、`../secret`、`./art` | 拒绝 | 含 `/`、`\`、`.` |
| 点分域名 / 文件名 | `y.gtimg.cn`、`example.com`、`art.jpg` | 拒绝 | 含 `.` |
| 查询串 / 锚点 / 空白 / 换行 | `art?vkey=1`、`art#1`、`art key`、`art\n` | 拒绝 | 含 `?`、`#`、空白符、`\n` |
| 非 ASCII 字符 | `封面_1`、`ärt` | 拒绝 | 字符集严格限定 ASCII `[A-Za-z0-9_-]` |
| 空串 / 超长 | `""`、`"a".repeat(129)` | 拒绝 | 长度限定 `{1,128}` |
| 合法不透明键 / 空值 | `null`、`"art_1"`、`"cover-09AZ"`、`"a".repeat(128)` | 放行 | 符合本地映射键契约 |

---

### 2. 语义冻结质量 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| `PlayerPhase` 与引擎 `Phase` 映射完备性 | 通过。8 个枚举值 `Idle / Preparing / Buffering / Ready / Playing / Paused / Ended / Error` 与 `PlaybackEngine.kt:34` `Phase` 完全同名一一对应；`isPlaying` 仅在 `Playing` 时为 `true`，`Ready` 不等同播放中 | `Player.kt:25, 51`、`PlaybackEngine.kt:34`、`EnginePlayerPort.kt:34` |
| 试听位置「相对窗口」口径与 T10 一致性 | 通过。T10 `PlaybackService.kt:120-123` 对 `Preview` 套用 `ClippingMediaSource`，使 `ExoPlayer.currentPosition` 从 `0` 起计至 `endMs - startMs`；`PlaybackEngine.kt:80-83,287-291` 亦以窗口内 `0..durationMs` 读取并钳制 `seekTo`。`Player.kt:34` 与 `docs/t12-player-contract.md:11-12,44` 均明确区分「`positionMs`/`durationMs` 相对可播窗口」与「`Preview.startMs..endMs` 为整曲坐标」，并给出数值示例（`20_000..50_000` 区间内 `positionMs=3_000` 对应整曲游标 `23s`、中点 `seekTo(15_000)`），不会令 UI 混用坐标系 | `PlaybackService.kt:120-123`、`PlaybackEngine.kt:80-83,287-291`、`Player.kt:34,71`、`docs/t12-player-contract.md:11-12,23,44` |
| `quality` 字段与 SYNTHESIS §5「实际档位胶囊」对齐 | 通过。`:source` 的 `Entitlements.kt:29` 产出 `Availability.Full(tier, reason)` 时已完成账号/曲目降档，`Full.requested` 即解析器经降档后最终选定的目标档位（命名 `requested` 遵循 E3/T10 不做音质摸底、不据此推定真实编码码率的口径）。`EnginePlayerPort.kt:39` 直接取 `(availability as? Availability.Full)?.requested`（试听与无源为 `null`），`Player.kt:35` 与 `docs/t12-player-contract.md:13` 均已显式注明该边界 | `Entitlements.kt:29`、`EnginePlayerPort.kt:39`、`Player.kt:35`、`docs/t12-player-contract.md:13` |
| `PlayerError` 分类与重试语义自洽性 | 通过。5 类枚举与 `:source-api` `FailureKind` 一一映射，仅 `NETWORK` 为 `retryable = true`，`REFUSED` / `DECRYPTION` / `DECODE` / `UNKNOWN` 均为 `false`；地区拒绝经 `PreparedPlayback.Rejected(Refusal.REGION)` 映射为 `Availability.Blocked(Refusal.REGION)` + `PlayerError.REFUSED(retryable=false)` 即停；切档回滚成功仅写 `engine.switchError` 且回到 `Buffering`，`engine.phase != Phase.Error`，不暴露 `PlayerSnapshot.error`；重播进入 `select()` 清除旧 `error`/`refusal` | `Player.kt:28-30`、`EnginePlayerPort.kt:40-46`、`PlaybackEngine.kt:159-162,243-262` |

---

### 3. 适配器（`EnginePlayerPort`）— 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 200 ms 采样只读引擎/Output 实际值 | 通过。`snapshot()` 仅读取 `queue.snapshot()` 与 `engine.selectedItem / phase / positionMs / durationMs / availability / error`；`PlaybackEngine.positionMs` 在 `active == null` 时归 `0`，有源时直接读 `output.positionMs.coerceAtLeast(0)`，无任何基于时钟的外推或自建计时器 | `EnginePlayerPort.kt:19-48, 63-66`、`PlaybackEngine.kt:79-90` |
| 按值去重是否会吞掉真实变化 | 通过。`PlayerSnapshot` 为完整 `data class`，包含每条入队唯一的 `entryId: UUID?`、`trackInfo`、`phase`、`positionMs`、`durationMs`、`quality`、`availability`、`repeatMode`、`shuffle`、`error`。同曲重复入队因 `entryId` 不同必然触发 `next != last`，不会被吞；`trackInfo` 后续补全也会因值变化被发出；瞬态合并已写入契约说明 | `Player.kt:39-50`、`EnginePlayerPort.kt:53-58`、`docs/t12-player-contract.md:20` |
| 队列先行变更防旧源串台 | 通过。当外部编辑队列导致当前项已变而引擎 `reconcile()` 尚未调度时，`item != engine.selectedItem` 直接返回 `base.copy(phase = PlayerPhase.Preparing)`，清零旧进度/时长/错误，避免旧源状态附着到新条目 | `EnginePlayerPort.kt:31-32` |
| `observe` 首帧、关闭语义与订阅释放 | 通过。先同步回调 `listener(last)`；随后以 `CoroutineStart.UNDISPATCHED` 在 `scope` 启动协程，立即注册 `queue.observe { launch { publish() } }` 并进入 `try { while (isActive) { delay(200); publish() } } finally { subscription.close() }`。因为 `launch { publish() }` 是 `job` 的子协程，调用返回的 `AutoCloseable.close()`（即 `job.cancel()`）会同步取消所有待执行 `publish()` 并经 `finally` 关闭队列订阅；`scope` 取消时同样触发 `finally` 释放订阅，无订阅泄漏。若 `scope` 启动前已取消，`UNDISPATCHED` 不进入协程体，亦不产生泄漏 | `EnginePlayerPort.kt:50-72` |
| 命令直达公开方法、无第二套状态 | 通过。`EnginePlayerPort` 无任何可变成员字段；`play / pause / next / previous / seekTo` 直达 `PlaybackEngine` 公开方法；`setRepeatMode` 直达 `PlaybackQueue`；`setShuffle` 现读 `queue.snapshot().shuffle != enabled` 后才调用 `queue.setShuffle`，满足「重复开启不重排」且不维护第二套状态 | `EnginePlayerPort.kt:74-85` |

---

### 4. 测试真实性（含变异核对）— 通过

> **说明**：依 `AGENTS.md` 规定本机禁止运行 Gradle（且当前 VM 未安装 `kotlinc`/`javac`），故本次变异核对以逐行执行路径与断言推演完成，未在本机执行测试进程；全量单测真实通过证据以 GitHub Actions run **`50961133446`**（`verify` success）为准。

6 组测试覆盖与有效性强弱评估：
1. `commandsReachOutputAndQueue`（`EnginePlayerPortTest.kt:35-69`）：覆盖全部 7 个控制命令、seek 边界钳制、`setShuffle(true)` 幂等不重排、`next`/`previous` 切歌与缺失 `trackInfo` 置空。
2. `observesRealSamplesOnlyUntilClosed`（`EnginePlayerPortTest.kt:71-114`）：覆盖同步首帧、门控挂起 `Preparing`、`coverKey` 透传、199 ms 不提前发射 / 200 ms 采样发射、601 ms 无变化去重且无位置外推、删除当前项先于 `reconcile` 时即时回落 `Preparing` + `0`/`null`、关闭后不再回调。
3. `previewUsesClipTimeAndOfficialWindow`（`EnginePlayerPortTest.kt:116-132`）：覆盖试听窗口坐标、相对时长 `30_000`、相对位置 `345`、`quality == null`、`seekTo(50_000)` 钳制至片段尾 `30_000`、结束态 `Ended`。
4. `errorsAreClassifiedAndClearedOnReplay`（`EnginePlayerPortTest.kt:134-154`）：穷举全部 5 类 `FailureKind -> PlayerError` 映射、`retryable` 标志、`durationMs == null` 及重播清除旧错。
5. `refusalKeepsReason`（`EnginePlayerPortTest.kt:156-163`）：覆盖 `Refusal.REGION -> Availability.Blocked(Refusal.REGION) + PlayerError.REFUSED`。
6. `coverRejectsAddress`（`EnginePlayerPortTest.kt:165-168`）：覆盖 URL 形态 `coverKey` 抛出 `IllegalArgumentException`。

抽样静态变异核对（4 处）：

| 编号 | 假想变异（改错实现语义） | 预期命中的测试与断言位置 | 判定 |
|---|---|---|---|
| M1 | 删除 `EnginePlayerPort.kt:83` 的 `if (state.shuffle != enabled)`，使重复 `setShuffle(true)` 每次生成新随机种子 | `commandsReachOutputAndQueue` L54：`assertEquals(shuffled, queue.snapshot())` 因新 `seed`（碰撞概率 $2^{-64}$）必然失败 | 能抓错 |
| M2 | 删除 `EnginePlayerPort.kt:32` 的 `if (item != engine.selectedItem) return base.copy(phase = PlayerPhase.Preparing)` | `observesRealSamplesOnlyUntilClosed` L105-107：`queue.remove(first.entryId)` 后同步读 `snapshot()` 将拿到旧源 `Playing / 751 / 80_000`，三处断言立即失败 | 能抓错 |
| M3 | 删除 `EnginePlayerPort.kt:55` 的 `if (next != last)` 去重判断 | `observesRealSamplesOnlyUntilClosed` L99：`advanceTimeBy(601)` 触发 3 次空转采样，`assertEquals(3, frames.size)` 立即失败 | 能抓错 |
| M4 | 修改 `PlaybackEngine.kt:82` 使 `Preview` 返回 `output.durationMs`（`80_000`）而非 `source.durationMs`（`30_000`） | `previewUsesClipTimeAndOfficialWindow` L124：`assertEquals(30_000L, sample.durationMs)` 立即失败 | 能抓错 |

---

### 5. `PlaybackEngine.kt` 改动面核对 — 通过

- 逐行核对 `git diff c0cae53..290c8ac -- playback/src/main/kotlin/my/elyms/music/playback/PlaybackEngine.kt`：
  - 仅新增 1 行 `import my.elyms.music.domain.Availability`（L13）和 4 个 `internal val` 纯只读计算属性：`selectedItem`、`positionMs`、`durationMs`、`availability`（L78-91）。
  - 全部 getter 无任何状态写入或副作用，未改动任何公开 API、构造函数签名、状态机流转、断点保存、切档回滚或资源释放逻辑。
- `PlaybackEngineTest.kt` 仅将测试替身 `Player` 由 `private` 改为 `internal`、将 `durationMs` 由 `val` 改为 `var`（L31-33），仅供同包 `EnginePlayerPortTest` 复用并覆盖 `durationMs = null` 场景，未削弱任何既有引擎用例。

---

## 三、非阻断建议（供后续顺手优化，不阻塞冻结与下游开工）

1. **`EnginePlayerPort.kt:34` 枚举映射改用穷尽 `when`**：当前 `PlayerPhase.valueOf(engine.phase.name)` 依赖运行时名称一致；改为显式 `when (engine.phase)` 可在将来 `:playback` 新增 `Phase` 成员时由编译期立即报错，而非运行期抛出 `IllegalArgumentException`。
2. **`Player.kt:35, 71` KDoc 措辞微调**：
   - `Player.kt:35` 可补充「已考虑解析器降档，供播放页档位胶囊展示」，与 `docs/t12-player-contract.md:13` 及 SYNTHESIS §5 口径完全呼应。
   - `Player.kt:71` `seekTo` 的「窗口内绝对毫秒」建议补充括号说明「即窗口内 `0..durationMs`，试听相对 `startMs` 偏移」，避免与 `docs/t12-player-contract.md:23`「传窗口相对位置」产生字面歧义。
3. **`EnginePlayerPortTest.kt` 后续可补齐的边界用例**：
   - `coverKey` 参数化反例（空串、`129` 字符、路径分隔 `a/b`、`../a`、点分域名 `example.com`、查询串 `art?vkey=1`、非 ASCII）；
   - `trackInfo` 返回 `trackId` 或 `mediaId` 不匹配时被过滤为 `null`、`PlayerTrackInfo.toString()` 脱敏断言；
   - `scope.cancel()` 与 `subscription.close()` 后确认队列侧观察者已释放、以及切档回滚成功时 `PlayerSnapshot.error` 保持为 `null`。
