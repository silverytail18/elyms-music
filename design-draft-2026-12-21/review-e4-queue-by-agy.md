# E4 复核意见 R1（agy 复核：T11 队列引擎核心；原主责 Codex）

- **复核对象**：提交 `e2c06fc`（原提交 `05b3ca7`）「实现队列契约、确定性随机与历史回退及快照原子存取，补齐测试和对接说明」，位于分支 `impl/e4-playback`（7 个文件，+641 行）
- **文件范围**：`domain/src/main/kotlin/my/elyms/music/domain/Queue.kt`、`playback/src/main/kotlin/my/elyms/music/playback/queue/QueueEngine.kt`、`data/src/main/kotlin/my/elyms/music/data/queue/QueueStore.kt`、`playback/src/test/kotlin/my/elyms/music/playback/queue/QueueEngineTest.kt`、`data/src/test/kotlin/my/elyms/music/data/queue/QueueStoreTest.kt`、`docs/t11-queue.md`、`playback/build.gradle.kts`
- **构建证据**（本机未跑 Gradle，仅认 GitHub Actions）：
  - `e2c06fc` 原始提交 `Android` 工作流 run `50853498594`：`verify` **failure**（原因为 `playback/build.gradle.kts` 新增 `testImplementation(libs.junit)` 而 `playback/gradle.lockfile` 未同步）
  - 协调者基于 `e2c06fc` 执行 `Bootstrap dependency locks` run `50853977376`：**success**，并提交锁更新 `4715b89`
  - `4715b89` 对应 `Android` 工作流 run `50855071357`：`verify` **success**（`candidate`/`sign`/`publish` 按 push 口径 `skipped`）
- **复核结论**：**退回**（阻断项 **2**；非阻断建议 **4**；构建锁影响已单独说明）

---

## 一、阻断项（共 2 项，须返工修复）

### 阻断项 1：`QueueSnapshot.isValid()` 放行「历史栈顶等于当前项」的非法快照，破坏 `movePrevious()` 语义

- **位置**：`domain/src/main/kotlin/my/elyms/music/domain/Queue.kt:34-41`
- **问题分析**：
  - `QueueEngine` 自身在全部状态变更中严格维护了「非空队列时历史栈顶不等于 `currentEntryId`」的不变式：`moveNext()` 仅在 `next.entryId != old` 时压栈（`QueueEngine.kt:83-88`），`movePrevious()` 与 `remove()` 均执行 `dropLastWhile { it == current }` 清理栈顶重复（`QueueEngine.kt:94,121`；`docs/t11-queue.md` 亦明确说明移除栈顶与当前重复的记录）。
  - 但 `QueueSnapshot.isValid()` 仅校验了 `history.size <= HISTORY_LIMIT && history.all { it in ids }`，未校验非空时 `history.lastOrNull() != currentEntryId`。
- **可复现反例**：
  ```kotlin
  val a = QueueItem(1, "m1")
  val b = QueueItem(2, "m2")
  val invalid = QueueSnapshot(
      items = Snapshot(listOf(a, b)),
      currentEntryId = a.entryId,
      order = Snapshot(listOf(a.entryId, b.entryId)),
      history = Snapshot(listOf(b.entryId, a.entryId))
  )
  // 现状：
  // 1. invalid.isValid() == true（绕过校验）
  // 2. queue.restore(invalid) == true（写入引擎）；QueueStore.save(invalid) == null（可落盘并被 load() 恢复）
  // 3. queue.movePrevious() 返回 a（当前已在播的条目，原地踏步），并消耗一次回退且发出一次 currentEntryId 未变的通知
  ```
- **建议修复**：在 `QueueSnapshot.isValid()` 中增加 `(history.isEmpty() || history.last() != currentEntryId)`（空队列时 `history` 已被 `history.all { it in ids }` 约束为空，无需额外分支），并补充对应单测。

### 阻断项 2：`QueueEngine.transaction()` 派发循环缺少 `finally` 保护，观察者抛出 `Error` 时永久锁死通知通道并造成 `pending` 泄漏

- **位置**：`playback/src/main/kotlin/my/elyms/music/playback/queue/QueueEngine.kt:24-31, 35-51`
- **问题分析**：
  - `Subscription.deliver()` 仅捕获 `Exception`（`QueueEngine.kt:29`），不捕获 `Error`（例如 Kotlin `assert` / 测试断言抛出的 `AssertionError`，或运行期其他非 `Exception` 的 `Throwable`）。
  - `transaction()` 在 `synchronized(lock)` 内将 `draining = true` 后，锁外 `while (true)` 循环直接调用 `notify()`（`QueueEngine.kt:42-51`），没有任何 `try / finally` 保护。
  - 一旦任意观察者抛出 `Error`，异常直接跳出 `while (true)`，`draining` **永远保持 `true`**，导致：
    1. 后续所有 `transaction()` 在 `if (draining || pending.isEmpty()) return result`（`QueueEngine.kt:39`）提前返回，**整个 `QueueEngine` 永久停止派发任何状态通知**（含新 `observe()` 的首帧快照）；
    2. 后续每次变更仍不断向 `pending` 追加 lambda（`QueueEngine.kt:56`）却永不消费，造成**永久内存泄漏**。
- **可复现反例**：
  ```kotlin
  val queue = QueueEngine()
  val seen = mutableListOf<Int>()
  queue.observe { if (it.items.size == 1) throw AssertionError("boom") }
  queue.observe { seen.add(it.items.size) }
  runCatching { queue.enqueueLast(QueueItem(1, "m1")) } // AssertionError 跳出 drain，draining 永久卡死为 true
  queue.enqueueLast(QueueItem(2, "m2"))
  // 现状：第二个正常观察者从此再也收不到 size=1 和 size=2 的通知，pending 队列持续堆积
  ```
- **建议修复**：在 `transaction()` 的 drain 循环外层使用 `try / finally`，确保异常退出时在 `synchronized(lock)` 内将 `draining = false`（或在 `finally` 中安全复位，必要时对 `Error` 同样先摘除故障订阅者再继续或安全收尾），并补充单测验证抛出 `AssertionError` 后后续正常观察者仍能继续收到通知。

---

## 二、逐项核对清单

### 1. 契约语义一致性 — 存在 1 项阻断（见阻断项 1），其余通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| `RepeatMode.ONE` 仅影响 `auto=true`；手动按 `OFF` 前进；仅 `ALL` 绕回；尾项无后继返回 `null` 并保留当前 | 通过。`peekNext`/`moveNext` 严格区分 `auto`，单曲重播（`ONE` 自动或单条目 `ALL`）因 `next.entryId == old` 不压栈、不发多余通知 | `QueueEngine.kt:73-90` |
| `setShuffle` 确定性洗牌 + 固定当前为首项 + 关闭恢复编辑序 + 保留历史 | 通过。以 `items` 编辑序移除 `current` 后 `Collections.shuffle(order, Random(seed))` 再置首；同 `(enabled, seed)` 不重洗；关闭恢复编辑序；`history` 保留 | `QueueEngine.kt:146-157` |
| `movePrevious` 走历史栈不重抽不绕回 | 通过。弹出栈顶并用 `dropLastWhile { it == id }` 防止删中间项后产生的相邻重复导致原地踏步；空栈返回 `null` | `QueueEngine.kt:92-96` |
| `remove` 当前项后继/前驱规则与删空 | 通过。删当前先取播放序 `order.getOrNull(index)`（后继），尾项取 `order.lastOrNull()`（前驱）；删空清当前与历史，保留模式与种子；`history` 同步滤除被删 ID 与栈顶当前重复 | `QueueEngine.kt:113-125` |
| `enqueueNext` / `enqueueLast` / `move` / `clear` | 通过。空队列入队两序均落位 `0` 并选中首项；重复 `entryId` 返回 `false`；`move` 零基最终下标越界返回 `false`、同位返回 `true` 且不发无变化通知、随机态保 `order`；`clear` 保留模式与种子 | `QueueEngine.kt:98-111,127-140` |
| `restore` 版本不符或非法重置为空 | 通过。`!snapshot.isValid()` 时重置为 `QueueSnapshot()` 并返回 `false` | `QueueEngine.kt:159-163` |
| `QueueSnapshot.isValid()` 完备性 | **未通过（阻断项 1）**。版本、两序同集无重、非随机同序、空/非空当前项、历史上限与成员归属均已检，但漏检非空时 `history.last() != currentEntryId` | `Queue.kt:34-41` |

### 2. 反例与边界测试覆盖 — 需补测（详见非阻断建议 #1）

| 边界场景 | 现有测试覆盖 | 核查结论 |
|---|---|---|
| 空队列全操作 | 部分覆盖（`current`/`moveNext(true)`/`movePrevious`/`enqueue*`） | 代码逻辑正确；缺 `peekNext(true/false)`、`moveNext(false)`、`remove`、`move(0,0)`、`clear`、`setShuffle(true, seed)` 单测 |
| 单条目全操作 | 仅覆盖入队与删除 | 代码逻辑正确；缺单条目在 `OFF/ALL/ONE` × `auto=true/false` 下的 `peekNext`/`moveNext`（含 `ALL` 单曲不压栈）、`move(0,0)`、`setShuffle` 单测 |
| `shuffle=true` 下 `remove`/`move`/`clear`/`restore` | 已在 `operationMatrix` 矩阵覆盖 | 逻辑正确；可补充「随机态 `move` 改编辑序后关闭随机按新编辑序恢复」与「删中间项触发历史 `[A, A]` 去重」用例 |
| 历史达上限 `1024` | **缺失** | 代码 `takeLast(1024)`、`isValid()`、`QueueStore.load()` 均正确；**`QueueEngineTest` 与 `QueueStoreTest` 均无 1024/1025 边界测试** |
| 重复 `entryId` 入队 | 已覆盖 | `QueueEngineTest.kt:28-30` 已测 `enqueueNext`/`enqueueLast` 重复 ID 返回 `false` |
| `restore` 非法快照（悬空历史 / `order` 不一致等） | 部分覆盖 | 已测 `version=0`、`currentEntryId=null`、悬空 `history`、空 `order`、重复 `items`；缺 `shuffle=false` 同集异序 `order`、空队列带非空 `currentEntryId`/`history`、以及阻断项 1 的 `history.last() == currentEntryId` |

### 3. 持久化（`QueueStore`）— 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 原子写入与崩溃窗口 | 通过。同目录 `createTempFile("queue-", ".tmp")` -> 完整写入 -> `flush()` + `fd.sync()` -> `ATOMIC_MOVE` + `REPLACE_EXISTING` -> `finally` 尽力删除临时文件；不支持原子移动时写入失败并保留旧文件 | `QueueStore.kt:94-116` |
| 校验和与上限边界 | 通过。头部 `MAGIC(4B) + version(4B) + CRC32(payload, 4B)`，读路径先校魔数与版本（不符返 `VERSION`）再校全负载 CRC32，且校验 `available() == 0 && snapshot.isValid()`；`MAX_ITEMS=50_000` 与 `mediaId <= 128B` 推算最大合法镜像约 `8.12 MiB < MAX_BYTES(10 MiB)`，不会出现合法写入被读端误判超限 | `QueueStore.kt:27-71, 75-93, 128-130` |
| 损坏 / 写失败整队降级 | 通过。无文件返回正常空队列；任意截断、比特翻转、超限、结构错误均返回空 `QueueSnapshot()` + 对应 `QueueError`，无半恢复；写失败不触碰目标文件 | `QueueStore.kt:38-42, 68-70, 114-117` |
| 与 `:data` 既有 `AccountVault` 风格一致 | 通过。实例 `@Synchronized` 串行、不可变整镜像先校验后提交、失败保留旧镜像、错误收敛为枚举不泄漏底层异常、文档明确账号代次独占私有路径且不复用凭据密钥（与 `LogoutLoss.QUEUE_AND_POSITION` 对齐） | `QueueStore.kt:23-25`、`AccountVault.kt:19-35`、`docs/t11-queue.md` |

### 4. 并发（`QueueEngine`）— 存在 1 项阻断（见阻断项 2），其余通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 死锁风险 | 通过。单把私有锁 `lock`，所有 `listener` 均在锁外派发，重入调用不会自锁 | `QueueEngine.kt:14, 35-51` |
| 丢通知 / 订阅泄漏 | **未通过（阻断项 2）**。正常与 `Exception` 路径下单 drainer FIFO 派发无丢通知，`close()` 移出 `observers` 后残留 lambda 出队即回收无泄漏；但遇到 `Error` 时 `draining` 永久卡死导致后续全丢通知与 `pending` 泄漏 | `QueueEngine.kt:24-51` |
| `observe` 首帧与顺序交付 | 通过。`observe` 在锁内捕获 `initial = state` 并先于后续变更入队 `pending`，配合 FIFO 单 drainer 保证「先交付订阅时快照，再按提交顺序通知变化」；`close()` 与在途通知语义与 KDoc 一致 | `QueueEngine.kt:59-65`、`Queue.kt:94` |
| 读操作原子性 | 通过。`state` 为 `@Volatile` 不可变引用，`current()` / `peekNext()` / `snapshot()` 均单次捕获引用读取 | `QueueEngine.kt:15, 67-79` |

### 5. 敏感面 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 契约类型与构造期拦截 | 通过。`QueueItem` 强制 `trackId > 0` 且 `mediaId` 全串匹配 `[A-Za-z0-9_-]{1,128}`，从类型/构造期杜绝 URL、查询参数、Cookie/授权串；`require` 不回显非法输入 | `Queue.kt:6-18` |
| `toString()` / 异常 / 日志 | 通过。`QueueItem.toString()` 固定 `"QueueItem(redacted)"`，`QueueSnapshot.toString()` 仅含 `version`/`size`；三份生产代码零日志；`QueueStore` 不向外抛带路径的底层异常 | `Queue.kt:14, 43`、`QueueStore.kt:38-42, 68-70, 114-117` |
| 测试与文档 | 通过。全部使用合成数据，无凭据、URL 或媒体文件 | `QueueEngineTest.kt`、`QueueStoreTest.kt`、`docs/t11-queue.md` |

### 6. 构建面（锁影响说明）

- `e2c06fc` 在 `playback/build.gradle.kts:27` 新增了 `testImplementation(libs.junit)`，但未同步 `playback/gradle.lockfile`（缺少 `junit:junit:4.13.2` 与 `org.hamcrest:hamcrest-core:1.3` 的测试 classpath 锁定项，且 `empty=` 仍包含 `testImplementationDependenciesMetadata`），导致 `e2c06fc` 首次 `Android` CI run `50853498594` 失败。
- 协调者已于后续走 `Bootstrap dependency locks`（run `50853977376`）再生锁并提交 `4715b89`，`Android` CI run `50855071357` 已全绿通过。按复核规程，此项仅作说明，不作为退回理由，且本次复核未改动锁文件。

---

## 三、非阻断建议（共 4 项，供返工顺手补齐或后续迭代参考）

1. **补齐边界反例单测**（`QueueEngineTest.kt`、`QueueStoreTest.kt`）：
   - 历史上限 `1024`：连续前进 `1025+` 次验证截断保留最近 `1024` 条、最早一条被淘汰、连续 `movePrevious()` 1024 次后第 1025 次为 `null`；`QueueSnapshot` 含 1025 条历史时 `isValid() == false`；`QueueStore.load()` 拒绝长度 1025 的历史。
   - 空队列全操作：`peekNext(true/false)`、`moveNext(false)`、`remove(randomUUID)`、`move(0, 0)`、`clear()`、`setShuffle(true, seed)`。
   - 单条目全操作：`RepeatMode.OFF/ALL/ONE` × `auto=true/false` 的 `peekNext`/`moveNext`（验证 `ALL` 单曲重播不压栈、不触发多余 `observe` 通知）、`move(0, 0)`、`setShuffle(true, seed)`。
   - `restore` 反例补全：`shuffle = false` 但 `order` 与 `items` 同集异序、空队列带非空 `currentEntryId` 或 `history`、`order` 长度一致但含重复 ID。
2. **明确 `observe()` 在并发 drain 时的非同步首帧契约**（`Queue.kt:94`、`docs/t11-queue.md`）：当另一线程正在 drain 时，`observe()` 返回瞬间首帧可能尚未交付（将由当前 drainer 线程在锁外按序交付，随后再交付后续变更）。建议在 KDoc 或 `docs/t11-queue.md` 补充一句说明，避免调用方误以为 `observe()` 返回时首帧回调必已在当前线程执行完毕。
3. **崩溃残留 `.tmp` 文件的清理策略**（`QueueStore.kt:96-113`）：若进程在写 `queue-*.tmp` 期间被强杀，父目录可能残留孤立 `.tmp` 文件；虽然不影响 `load()`，后续可在 `save()` 成功或初始化目录时顺手清理同前缀 `queue-*.tmp` 残留文件。
4. **`QueueStore.save()` 显式校验 `MAX_BYTES` 防御回归**（`QueueStore.kt:92`）：当前 v1 格式下 `50_000` 项上限天然小于 `10 MiB`，但未来升版增加单条字段时可能打破该隐含假设；建议在 `save()` 中顺手检查 `12 + payload.size > MAX_BYTES` 返回 `QueueError.INVALID`，使读写边界对称。
