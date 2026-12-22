# E4 复核意见 R3（agy 复核：T10 播放引擎；原主责 Codex）

- **复核对象**：
  - 实现提交 `edcbd63`（原提交 `de5bdb9`）「实现 T10 单播放器服务、取源端口与密文缓存链路，补齐队列续播和切档回滚测试」（20 个文件，+1789 行）
  - 锁同步提交 `904846e`「chore(e4): 同步 Media3 依赖锁与校验元数据（bootstrap run 50904939362 再生）」（3 个文件：`app/gradle.lockfile`、`playback/gradle.lockfile`、`gradle/verification-metadata.xml`，由协调者经 bootstrap 再生）
- **基线分支**：`impl/e4-playback` tip `904846e`
- **构建证据**（本机未跑 Gradle，仅认 GitHub Actions）：
  - `Bootstrap dependency locks` run `50904939362`：**success**（生成 `904846e`）
  - `Android` 工作流 run `50905977364`（`904846e`）：`verify` **success**
  - `Native Bridge` 工作流 run `50906978548`（`904846e`）：`host` 与 `android` 双作业 **success**（与 T10 相交部分为 `:rust-bridge` JVM 检查）
- **复核结论**：**通过**（阻断项 **0**；两处契约形态偏差均裁定**可接受**；非阻断建议 **5** 项，其中 2 项建议在启用真实密文磁盘缓存 / E5 系统会话验收前优先补齐）

---

## 一、两处契约形态偏差专项裁定（按协调者补充消息 `msg_b126002126e7` 与裁定 `msg_51bedff119f4`）

### 偏差 1：`BlockTransformer` 接口置于 `:source-api` 而非仅在 `:source` 内部 — **裁定：可接受**

- **核对依据**：
  - `source-api/src/main/kotlin/my/elyms/music/sourceapi/PlaybackSourcePort.kt:30-33` 仅暴露 `transform(offset: Long, block: ByteArray)` 与 `close()`，不含任何密钥材料、原始凭据、原生句柄或桥接细节。
  - `source/src/main/kotlin/my/elyms/music/source/PlaybackSources.kt:15-38, 68-77` 将 `SessionBinder`（`internal`）与 `BoundSession`（`private`）严格收口在 `:source` 内；会话创建/绑定只发生在 `:source` 侧，临时材料 `ByteArray` 在 `finally { material.fill(0) }` 中即时清零，桥异常全部吞转为无 `cause` 的 `StreamFailure(FailureKind.DECRYPTION)`。
  - `:playback` 仅依赖 `:domain` 与 `:source-api`（`playback/build.gradle.kts:24-33`），无法触及 `Ticket`、`ekey`、`SessionBinder` 或 `:rust-bridge`。
- **结论**：隔离不变量完全成立，且使 `:playback` 的 `DecryptingDataSource` 可纯 JVM 注入假实现验证逐字节解密与失败块处置，**裁定可接受**。

### 偏差 2：`PreparedPlayback` 四型分型（`Plain` / `Encrypted` / `Preview` / `Rejected`）与 `Preview` 裁剪试听 — **裁定：可接受**

- **口径说明**：按协调者裁定 `msg_51bedff119f4`，R3 简报第 2 条与 `msg_b126002126e7` 中「PREVIEW 在引擎层被明确拒绝/不播放」的表述源于派发口径压缩、与项目设计文档冲突，已作废；统一以 `SYNTHESIS-DRAFT.md` §5/§7/§9 与 `DECISIONS-FINAL.md` P9 为准（允许官方非加密试听按官方窗口裁剪播放），按五条硬护栏逐项核对如下：

| 护栏 | 核对结果 | 代码与测试证据 |
|---|---|---|
| 1. 裁剪窗口只限官方试听窗，不得越窗取得整曲内容 | **成立** | `PlaybackSourcePort.kt:50-61` 校验 `window.startMs >= 0 && window.endMs > window.startMs`、`clipStartMs == 0L \|\| clipStartMs == window.startMs`、`window.endMs <= Long.MAX_VALUE / 1000`；`PlaybackSources.kt:58-59` 对 `RS02` 独立片段取起点 `0`、显式试听取 `grant.startMs`；`PlaybackService.kt:123-126` 用 `ClippingMediaSource(progressive, start * 1000, (start + durationMs) * 1000)` 裁剪；`PlaybackEngine.kt:275` 将 `seekTo` 钳制在 `0..durationMs`；`PlaybackEngine.kt:139, 166-171` 禁止从试听切档或切档到试听；`PlaybackService.kt:113` 试听不入 `SimpleCache`。单测：`PlaybackSourcesTest.kt:37-43`、`PlaybackEngineTest.kt:142-158`。 |
| 2. 试听不写断点（`PositionStore` 不落试听位置） | **成立** | `PlaybackEngine.kt:296-302` `checkpoint()` 在 `source is PreparedPlayback.Preview` 时直接返回，覆盖暂停、停止、切歌、失败、退出与 5 秒定时保存；`ended()`（L260）显式调用 `save(current, null)` 清除；`prepare()`（L181）对试听强制从 `0` 起播。单测：`PlaybackEngineTest.kt:150-156` 验证 `checkpoint()` + `ended()` 后 `saved.isEmpty()`。 |
| 3. 试听不计入历史（P9） | **成立** | T10 当前无历史写入路径（历史存储属 E5/T13），`PreparedPlayback.Preview` 独立成型并在 `ended()` 记录 `lastPreview: PreviewEnd`（`PlaybackEngine.kt:38, 60, 266`），`docs/t10-playback.md:36` 明示「试听不写整曲历史」，与整曲自然结束路径清晰隔离。 |
| 4. 播完停在试听终点，不自动切整曲、不以试听位置续播 | **成立** | `PlaybackOwner.previewAction`（`PlaybackService.kt:36`）与 `PlaybackEngine` 默认值（`PlaybackEngine.kt:49`）及 `ElymsApplication` 均为 `PreviewAction.STOP`：`ended()`（L252-270）释放源、置 `Phase.Ended`、清空 `intent = false`、不前进不循环（含 `RepeatMode.ONE`），重播强制从 `0` 重新取源。注：`PreviewAction.ADVANCE` 作为非默认可选枚举存在，且限制仅在 `peekNext()?.entryId != current.entryId` 时前进、不重播试听（单测 `PlaybackEngineTest.kt:160-175`）。 |
| 5. 加密试听仍被拒绝（现状保持） | **成立** | `PlaybackSources.kt:57`：`if (ticket.ekey != null) PreparedPlayback.Rejected(Refusal.UNCONFIRMED)`；引擎层对 `Rejected` 一律不装载不播放，记 `refusal` 并转入 `Phase.Error`（`PlaybackEngine.kt:159-162`、`PlaybackService.kt:115`）。（补测建议见非阻断建议 #5。） |

- **结论**：五条护栏全部成立，`Preview` 与 `Rejected` 语义区分清晰，**裁定可接受**。

---

## 二、逐项复核清单（7 项全部通过）

### 1. 不变量三条 — 通过

| 不变量 | 核对结果 | 代码定位与测试证据 |
|---|---|---|
| **票据 / `vkey` / `ekey` 不出 `:source` 墙**（不进 domain / ui / 播放快照 / 异常 / 日志） | **通过** | 1) **类型面**：`Ticket` 与 `Resolution` 为 `:source` `internal`（`PlaybackResolver.kt:12-13`）；`:source-api` 的 `PreparedPlayback`、`BlockTransformer`、`StreamFailure` 均不含 URL / `vkey` / `ekey` / 句柄（`PlaybackSourcePort.kt:23-65`）；`PlaybackEngine` 公开属性仅 `phase`、`error`、`refusal`、`switchError`、`lastPreview`（`PlaybackEngine.kt:53-62`）。<br>2) **传输与缓存键**：`HttpBytes` 为 `:source` `internal`（`HttpBytes.kt:32`），`verifyVersion()` 仅用 `address.path`（不含 `?vkey=...` 查询串）+ `size` + 强 `ETag` 计算 SHA-256（L47-55）；`StreamAdapter` / `MediaCache` / `ExoOutput` 仅向 Media3 传入本地逻辑 URI `"elyms://cipher"` 与 `"elyms://play/${item.trackId}"`（`MediaStreams.kt:65`、`PlaybackService.kt:119`）；缓存键校验 64 位小写 hex（`DecryptingDataSource.kt:30-33`）。<br>3) **异常与日志**：`HttpBytes.network`、`BoundSession`、`PlaybackSources.prepare` 全部将底层异常折叠为无 `cause` 的 `StreamFailure(kind)` 或 `Rejected(UNCONFIRMED)`（`HttpBytes.kt:10-16`、`PlaybackSources.kt:26-37, 73-90`）；新增代码零 `Log.*` / `println`；全仓 grep 核对 `domain/`、`source-api/`、`playback/`、`ui/`、`app/` 均无 `vkey` / `ekey` / `Ticket` 泄漏。<br>4) **测试**：`PlaybackSourcesTest.kt:48-78` 验证临时密钥 `ByteArray` 绑定后全清零、`StreamFailure.cause == null` 且 `toString()` 不含原始错误文本。 |
| **`SimpleCache` 只存密文**（写入路径 + 逐字节断言 + 解密仅在读出时内存进行） | **通过** | 1) **写入链路**：`PlaybackService.kt:114` 仅对 `PreparedPlayback.Encrypted` 构造 `DecryptingDataSource`；`DecryptingDataSource.kt:38-42` 调用 `cache.wrap(key, source.bytes)`；`MediaCache.wrap`（`MediaStreams.kt:56-79`）将 `CacheDataSource.Factory().setUpstreamDataSourceFactory { StreamAdapter(upstream) }` 的上游直接绑到原始密文 `source.bytes`，无任何明文写回路径。<br>2) **内存解密**：`DecryptingDataSource.kt:50-71` 读入私有 `scratch`/`block`，在内存按绝对偏移 `position` 调用 `source.transformer.transform(position, block)`，成功后才复制到解码器 `target`，并在 `finally { block.fill(0) }` 清零。<br>3) **逐字节测试**：`DecryptingDataSourceTest.kt:61-75`（`ciphertextOnlyAndSeekReopensAtAbsoluteOffset`）通过假 `CipherCache` 捕获写入缓存的全部字节，逐字节断言 `assertArrayEquals(cipher, captured.toByteArray())`（缓存 == 原始密文）、`assertArrayEquals(expectedPlain, output)`（解码器收到明文）、偏移序列 `[0, 5, 10, ..., 35]` 准确、`lastBlock` 全清零，并验证 offset `7` 重开读取。`invalidateOnlyOlderVersionsOfSameTierBeforeOpening`（L94-107）验证同曲同档旧版本在打开前淘汰、无 `cacheVersion` 时缓存写入为 0 字节。 |
| **解密失败处置**（丢弃失败块 + 淘汰对应缓存 + 错误归类，不静默吞、不把失败块当明文播） | **通过** | 1) **处置路径**：`DecryptingDataSource.kt:56-68` 捕获 `transform` 异常后立即置 `failed = true`、跳过 `block.copyInto(target, start)`、在 `finally` 清零 `block`、按「先关写入端 `close()` → 关会话 `source.close()` → 淘汰整键 `cache.remove(key)`」顺序收尾并抛出 `StreamFailure(FailureKind.DECRYPTION)`；后续 `read()` / `open()` 均因 `failed` 立即抛 `DECRYPTION`。<br>2) **引擎归类**：`ExoOutput` 将 `ProgressiveMediaSource` 重试设为 `DefaultLoadErrorHandlingPolicy(0)`（`PlaybackService.kt:121`），`onPlayerError` 遍历 `cause` 链提取 `StreamFailure.kind` 交 `engine.failed(token, DECRYPTION)`（L145-153），引擎进入 `Phase.Error`、`error = DECRYPTION` 且不自动跳曲（`PlaybackEngine.kt:246-249`）。<br>3) **测试**：`DecryptingDataSourceTest.kt:77-92`（`failureNeverCopiesAndEvictsAfterClosingSink`）在 `transform` 先篡改 `block` 再抛异常，断言输出缓冲区仍保持原值 `77`（失败块未复制到解码器）、`lastBlock` 全清零、会话已关闭、`close()` 写入尾块后仍被成功淘汰（`cache.keys.isEmpty()`）、错误为 `FailureKind.DECRYPTION` 且 `cause == null`、再次 `open` 失败；`PlaybackEngineTest.kt:352-371` 验证五类 `FailureKind` 准确归类且不自动跳过。 |

### 2. 取源端口 — 通过（含偏差 1、2 裁定）

- `PlaybackSourcePort.prepare(trackId: Long, quality: Quality): PreparedPlayback` 复用 `:domain` 的 `Quality`（`STANDARD`/`HQ`/`SQ`）与 `Availability`/`Refusal`（`PlaybackSourcePort.kt:4-11`）。
- 生产构造 `PlaybackSources()` 复用现有 `PlaybackResolver`（匿名上限 `STANDARD`、每次重新核验）、默认 `allowDisk = false`、默认 `SessionBinder` 失败关闭抛 `StreamFailure(DECRYPTION)` 且无假桥/明文回退（`PlaybackSources.kt:50-51`、`PlaybackSourcesTest.kt:72-78`）。
- `BlockTransformer` 仅在 `:source` 内由 `SessionBinder` 绑定为 `BoundSession`（见偏差 1 裁定）；四型分型 `Plain`/`Encrypted`/`Preview`/`Rejected` 及试听五护栏全部通过（见偏差 2 裁定）。

### 3. 引擎与服务 — 通过

- **单服务与单播放器**：`PlaybackService` 继承 `MediaSessionService`，`onCreate()` 创建唯一 `ExoOutput`（内持唯一 `ExoPlayer`，配置 `AudioAttributes.DEFAULT` 焦点处理与 `setHandleAudioBecomingNoisy(true)`）、唯一 `MediaCache`、唯一 `PlaybackEngine` 与唯一 `MediaSession`（`PlaybackService.kt:41-60, 72-84`）。
- **会话访问与命令收口**：`onGetSession()` 仅允许 `controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted`（L61-62）；`playback/src/main/AndroidManifest.xml:7` 声明 `android:exported="false"`；`ForwardingPlayer` 移除 `COMMAND_CHANGE_MEDIA_ITEMS`/`COMMAND_SET_MEDIA_ITEM`/`COMMAND_SET_REPEAT_MODE`/`COMMAND_SET_SHUFFLE_MODE`，将播放/暂停/停止/切歌/绝对定位转交 `engine`（L85-106；其余次级命令收口见非阻断建议 #2）。
- **销毁生命周期**：`onDestroy()` 按「撤回 `onEngineChanged(null)` → `session.release()` → `scope.cancel()` → `engine.close()`（先 `checkpoint()`、再 `releaseSource()`、`output.close()` 释放播放器与缓存）」执行，顺序合理（`PlaybackService.kt:64-70`、`PlaybackEngine.kt:319-329`）。
- **纯逻辑状态机与测试**：`PlaybackEngine` 经内部 `Output` 接口与 Media3 解耦，所有控制与回执在同一串行 `scope` 中按 `token` + `queue.current()` 校验防串流（`PlaybackEngine.kt:206`）；`PlaybackEngineTest.kt` 12 组 JVM 单测覆盖核心状态转移、取消、试听、断点、定位、切档与错误归类。
- **与 T11 队列契约衔接**：`git diff bb1bd36..904846e` 确认 `Queue.kt`、`QueueEngine.kt`、`QueueStore.kt`、`docs/t11-queue.md` 及队列测试零改动；`PlaybackEngine` 仅经 `PlaybackQueue` 公开接口（`observe`/`current`/`peekNext`/`moveNext`/`movePrevious`/`snapshot`）交互，契约完全保持。

### 4. 断点与 seek — 通过

- **断点读写语义**：`PositionPort` 位于 `:domain`（`PositionPort.kt:9-13`），`PositionStore` 位于 `:data`（`PositionStore.kt:15-71`）。每条 `entryId` 独立 44 字节定长文件（`MAGIC 0x45504F53` + `VERSION 1` + `UUID` + `positionMs` + `updatedAtMs` + `CRC32`），写入走同目录临时文件 → `fd.sync()` → `ATOMIC_MOVE` + `REPLACE_EXISTING`；缺文件、截断、多字节、坏校验、错条目、未知版本或负值均返回 `null` 降级从头起播；写失败返回 `false` 不抛底层异常。`PlaybackService` 使用 `Dispatchers.IO.limitedParallelism(1)` 保证串行先写后读；落盘时机覆盖 5 秒定时（仅 `Playing`）、暂停、手动切歌、停止、播放失败与服务退出，自然播完/删当前项/试听结束清除（`PlaybackEngine.kt:99, 107, 122-123, 246, 260, 323`、`PlaybackService.kt:54-59`）。单测：`PositionStoreTest.kt:13-43`、`PlaybackEngineTest.kt:79-140, 276-297`。
- **Seek 与 P8 口径**：`Seek.kt:5-33` 实现 `[0, duration]` 钳制（未知时长仅限下界 `0`）、单调序号、40ms 合并、单次消费与切源取消；`Seek.deviationMs` / `Seek.withinTolerance` 落实 `|firstOutputMs - targetMs| <= 200`。`PlaybackEngineTest.kt:177-211` 覆盖合并/取消、边界 `200ms`/`201ms` 及带种子 60 个合成样本。
- **未验分层核对**：`docs/t10-playback.md:55, 65-69` 明确声明合成测试「不测出声等待时间，也不代表 K80 冷热读验收」，并将真实 `SimpleCache` 文件、Media3 装配与裁剪、系统会话、访客 CDN、真实授权与桥、账号切换、断点重启链、K80 实播与 P8 首个有效输出时间全部如实标为未验，声明属实、无夸大。

### 5. 切档 — 通过

- `PlaybackEngine.switchQuality(quality)`（`PlaybackEngine.kt:136-198, 211-218, 230-250, 256-259`）：
  - 仅针对当前整曲生效（试听、已有回滚在途或 `Buffering` 时忽略）；
  - 新源就绪前保持旧流继续播，并校验返回档位与请求档位严格一致（降档/试听/拒绝均判 `REFUSED` 保持旧流）；
  - 提交时采样最新 `output.positionMs` 与播放意图，装入同一单播放器；候选 `READY` 后才取消超时并关闭旧会话；
  - 候选未 `READY` 前出错、提前 `ended` 或超出总计 5 秒预算，按保存位置（含期间新 `seekTo` 更新的 `resumeAt`）与最新播放意图重装旧流并记 `switchError`；回滚重装失败则进入 `Phase.Error` 不死循环；切歌取消在途切换且不污染新曲。
- 单测完整覆盖切档续接、候选失败回滚、旧令牌失效过滤、拒绝/超时保旧流、切歌取消与暂停意图保持（`PlaybackEngineTest.kt:213-274, 299-350`）。

### 6. 依赖面 — 通过

- `gradle/libs.versions.toml:2, 12-15` 仅新增 `media3 = "1.5.1"` 与 4 项库声明（`media3-exoplayer`、`media3-session`、`media3-datasource`、`media3-database`），全部被 `:playback` 实际引用，无多余依赖。
- `playback/build.gradle.kts:24-33` 仅依赖 `:domain`、`:source-api`、上述 4 项 Media3、`coroutines-android` 与测试依赖 `coroutines-test`/`junit`；未越层依赖 `:source`、`:data`、`:rust-bridge` 或 `:ui`，其余模块 `build.gradle.kts` 未改动。
- 锁同步提交 `904846e`（bootstrap run `50904939362`）仅更新 `app/gradle.lockfile`、`playback/gradle.lockfile`、`gradle/verification-metadata.xml`，新增条目均为 Media3 `1.5.1` 及其标准 AndroidX/Guava 传递依赖，经 `Android` run `50905977364`（`verify` success）与 `Native Bridge` run `50906978548`（双作业 success）严格校验通过。

### 7. 敏感面与范围 — 通过

- 20 个变更文件中无真实媒体 URL（测试仅用 `https://example.invalid/...`，播放器仅用逻辑 URI `elyms://...`）、无真实凭据/Cookie/`vkey`/`ekey`/签名材料、无音频或解密媒体文件。
- 未碰 `:rust-bridge`、未碰 `:ui`、未碰队列契约与 `PlaybackResolver`/`Entitlements`。
- `app/src/main/AndroidManifest.xml` 仅加 `android:name=".ElymsApplication"`（保留 `allowBackup="false"`、`usesCleartextTraffic="false"`）；`playback/src/main/AndroidManifest.xml` 最小声明 `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK` 与非导出 `mediaPlayback` 前台服务；`ElymsApplication.kt`（23 行）装配最小且仅使用访客隔离目录。

---

## 三、非阻断建议（共 5 项，建议在接入真实密文缓存 / E5 前补齐）

1. **【高优先 — 启用 `allowDisk = true` 前必修】`releaseSource()` 同步关闭会话与 `ExoPlayer` 异步停止加载线程存在竞态，可能误删健康密文缓存**：
   - 位置：`PlaybackEngine.kt:308-329`、`PlaybackService.kt:159-169`、`DecryptingDataSource.kt:56-65`。
   - 现象：`releaseSource()` 调用 `output.clear()`（`player.stop()` 为异步投递）后立刻在主线程同步调用 `active?.close()` 销毁 `BoundSession`（`close()` 中亦先于同步阻塞的 `player.release()` 调用 `releaseSource()`）。若 `ExoPlayer:Loader` 线程正处于 `input.read()` 与 `source.transformer.transform()` 之间，`BoundSession` 已置空会抛出 `StreamFailure(DECRYPTION)`，`DecryptingDataSource.read()` 无法区分「正常退场取消」与「真实解密失败」，会执行 `cache.remove(key)` 误淘汰健康的密文缓存（极端情况下 `stop()` 后立刻重播同曲甚至可能删掉新会话正在使用的同键缓存）。
   - 建议：为 `DecryptingDataSource` 增加显式 `cancel()`/`detach()` 标记，在 `output.clear()` 阶段先标记退场（退场时仅中止读取、不触发 `cache.remove(key)`），且 `PlaybackEngine.close()` 调整为先停播放器再释放会话，并在 `DecryptingDataSourceTest` 补充「正常关闭不淘汰缓存」的单测。
2. **【高优先 — E5/T14 系统会话前补齐】`ForwardingPlayer` 未拦截 `seekBack` / `seekForward` / `seekToDefaultPosition` / `prepare`**：
   - 位置：`PlaybackService.kt:85-106`。
   - 现象：上述命令仍在 `super.getAvailableCommands()` 中且未覆写，外部蓝牙/通知控制器触发时会直达底层 `ExoPlayer`，绕过 `PlaybackEngine.seekTo()` 的 40ms 合并、试听边界钳制与切档期 `resumeAt` 同步（`prepare()` 亦会绕过 `engine.play()`）。
   - 建议：在 `getAvailableCommands()` 中移除暂不开放的命令或统一转交 `engine`，并对 `setMediaItem*`/`addMediaItem*`/`clearMediaItems` 做防御性空实现覆写。
3. **`MediaCache.wrap()` 检查 `directory.usableSpace` 前显式建目录**：
   - 位置：`MediaStreams.kt:57`。
   - 说明：当前调用序先访问 `cache.keys` 触发 `SimpleCache` 初始化建目录，故实际可行；但若未来直接调用 `wrap()` 而目录尚不存在，`File.usableSpace` 会返回 `0L` 静默绕过磁盘缓存。建议检查前先 `directory.mkdirs()`（或在父目录不可创建时回退）。
4. **`PlaybackEngine.writes` 改用 `SupervisorJob` 并预留实名切号排空接口**：
   - 位置：`PlaybackEngine.kt:73`。
   - 说明：当前 `CoroutineScope(storeIo)` 使用普通 `Job`，若自定义 `PositionPort` 抛异常会永久取消后续全部断点写入；改用 `SupervisorJob() + storeIo` 更稳健，并可为实名切号预留排空等待方法（呼应 `docs/t10-playback.md:21`）。
5. **补充边界单测**：
   - `PlaybackSourcesTest.kt`：补测加密试听返回 `PreparedPlayback.Rejected(Refusal.UNCONFIRMED)`，并补 `HttpBytes` 的强/弱 `ETag`、`Cache-Control: no-store/no-cache`、`401/403/451` 映射与流截断校验单测。
   - `PlaybackEngineTest.kt`：补测 `switchQuality()` 遇到降档结果拒切保旧流、候选未就绪直接 `ended` 触发回滚、以及回滚重装失败进入 `Phase.Error`。
   - `PositionStoreTest.kt`：补测未知 `VERSION` 与尾随多余字节（>44B）返回 `null`。
