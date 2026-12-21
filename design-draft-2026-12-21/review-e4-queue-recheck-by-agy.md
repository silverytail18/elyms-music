# E4 复验意见 R1b（agy 复验：T11 队列引擎核心 R1 返工）

- **复验对象**：提交 `50f1c4a`（原提交 `d27305a`）「修复 T11 历史栈顶校验和观察者 Error 导致的派发停滞，补齐队列边界测试」，位于基线 `impl/e4-playback`（6 个文件，+152/-12 行）
- **对照基线**：R1 复核意见 `design-draft-2026-12-21/review-e4-queue-by-agy.md`
- **构建证据**（本机未跑 Gradle，仅认 GitHub Actions）：`50f1c4a` 对应 `Android` 工作流 run `50892768744`：**verify success**
- **复验结论**：**通过**（R1 全部 2 项阻断已彻底修复，建议 #1 边界补测与建议 #4 对称上限校验已全部落地，回归面干净，Actions `50892768744` verify 通过）

---

## 一、R1 阻断项复验

### 1. 阻断项 1：`QueueSnapshot.isValid()` 历史栈顶等于当前项校验 — **通过**

- **代码核对**：
  - `domain/src/main/kotlin/my/elyms/music/domain/Queue.kt:42-43`：`isValid()` 新增 `(history.isEmpty() || history.last() != currentEntryId)`。
  - R1 反例快照（`items = [a, b]`，`currentEntryId = a.entryId`，`history = [b.entryId, a.entryId]`）核验：
    - `invalid.isValid()` 返回 `false`；
    - `QueueEngine.restore(invalid)` 返回 `false` 并重置为空 `QueueSnapshot()`（`QueueEngine.kt:179-183`）；
    - `QueueStore.save(invalid)` 命中 `!snapshot.isValid()` 返回 `QueueError.INVALID` 且保留旧文件（`QueueStore.kt:79`）；
    - `QueueStore.load()` 读入同类非法镜像亦被 `snapshot.isValid()` 拒绝并返回 `QueueError.CORRUPT`（`QueueStore.kt:67`）。
- **单测核对**：
  - `playback/src/test/kotlin/my/elyms/music/playback/queue/QueueEngineTest.kt:166-174`（`rejectsHistoryEndingAtCurrentEntry`）：覆盖 `isValid() == false`、`restore(invalid) == false` 及重置为空快照断言。
  - `data/src/test/kotlin/my/elyms/music/data/queue/QueueStoreTest.kt:39-45`（`saveRejectsHistoryEndingAtCurrentEntry`）：覆盖 `save(invalid) == QueueError.INVALID` 及旧文件内容保持完好。

### 2. 阻断项 2：`QueueEngine.transaction()` 派发循环 `finally` 复位与观察者 `Error` 处置 — **通过**

- **代码核对**：
  - `playback/src/main/kotlin/my/elyms/music/playback/queue/QueueEngine.kt:25-33`（`Subscription.deliver`）：捕获 `Throwable`，先 `close()` 摘除故障订阅者，再对非 `Exception`（即 `Error`）重新抛出。
  - `playback/src/main/kotlin/my/elyms/music/playback/queue/QueueEngine.kt:44-67`（`transaction`）：
    - 使用局部变量 `ownsDrain` 跟踪当前线程对 `draining` 的所有权，在 `pending.pollFirst()` 返回 `null` 时于 `synchronized(lock)` 内原子复位 `draining = false` 与 `ownsDrain = false`，避免误清已接管派发的其他写线程状态；
    - 每次 `notify()` 调用受 `try / catch (failure: Throwable)` 保护，记录首个异常 `firstFailure` 后**继续派发剩余 `pending`**，确保其余正常观察者按序收到通知且 `pending` 不泄漏；
    - 外层 `try / finally` 保证循环若意外退出且 `ownsDrain == true` 时仍持锁复位 `draining = false`；
    - 全部排空并复位 `draining` 后，再 `firstFailure?.let { throw it }` 向调用方抛出首个 `Error`。
- **文档一致性核对**：
  - `docs/t11-queue.md:30` 已更新为：「回调抛出 Exception 或 Error 会取消该订阅。派发线程继续按序交付其余通知，在锁内复位 draining 后再抛出首个 Error。派发循环意外退出时也会在 finally 中持锁复位。」与实现完全一致。
- **单测核对**：
  - `playback/src/test/kotlin/my/elyms/music/playback/queue/QueueEngineTest.kt:176-195`（`assertionErrorDoesNotStallNotifications`）：精确复现 R1 反例——首个观察者在 `size == 1` 抛 `AssertionError("boom")`，验证调用方收到同一 `AssertionError`、同批正常观察者立即收到 `[0, 1]`、故障观察者被取消不再收到后续通知（停在 `[0, 1]`）、后续 `enqueueLast` / 新 `observe` 首帧 / `clear` 均按序派发（`seen == [0, 1, 2, 0]`、`late == [2, 0]`）。

---

## 二、R1 补测与建议落地核对

| 核对项 | 落地情况 | 代码定位 |
|---|---|---|
| 建议 #1：历史上限 `1024 / 1025` | **完整落地**。引擎侧验证 1024 次有效、第 1025 次截断淘汰最早记录、1025 长度快照 `isValid() == false`、连续回退 1024 次后第 1025 次为 `null`；存储侧验证 1024 存取成功、手工构造合法 CRC32 的 1025 条历史被 `load()` 拒为 `CORRUPT` | `QueueEngineTest.kt:150-164`、`QueueStoreTest.kt:47-68` |
| 建议 #1：空队列全操作 | **完整落地**。补齐 `peekNext(true/false)`、`moveNext(false)`、`remove(randomUUID)`、`move(0, 0)`、`setShuffle(true, 42)`、`clear()`（结合既有 `operationMatrix` 中的 `current`/`moveNext(true)`/`movePrevious`/`enqueue*`） | `QueueEngineTest.kt:112-125` |
| 建议 #1：单条目 `OFF/ALL/ONE` × `auto` | **完整落地**。遍历全部 3 种模式 × `auto=false/true`，验证 `peekNext`/`moveNext` 返回值、单曲重播与 `move(0, 0)` 不压栈且不发多余 `observe` 通知，以及 `setShuffle` | `QueueEngineTest.kt:127-148` |
| 建议 #1：`restore` 反例补全 | **完整落地**。补齐 `shuffle=false` 同集异序 `order`、`order` 等长重复 ID、空队列带非空 `currentEntryId` / 非空 `history`（连同 `rejectsHistoryEndingAtCurrentEntry` 覆盖栈顶等于当前项） | `QueueEngineTest.kt:166-174, 197-215` |
| 建议 #4：`QueueStore.save()` 的 `MAX_BYTES` 对称校验 | **已落地**。序列化负载后检查 `if (12 + payload.size > MAX_BYTES) return QueueError.INVALID` | `QueueStore.kt:97` |

（注：R1 非阻断建议 #2 并发 drain 首帧说明与 #3 残留 `.tmp` 清理不在本次必改范围，保持留作后续迭代参考，不构成阻断。）

---

## 三、回归面核对

- **改动文件范围**：`git show --stat 50f1c4a` 仅涉及队列相关 6 个文件，无越界改动，未动 Gradle 配置或依赖锁：
  1. `domain/src/main/kotlin/my/elyms/music/domain/Queue.kt`
  2. `playback/src/main/kotlin/my/elyms/music/playback/queue/QueueEngine.kt`
  3. `data/src/main/kotlin/my/elyms/music/data/queue/QueueStore.kt`
  4. `playback/src/test/kotlin/my/elyms/music/playback/queue/QueueEngineTest.kt`
  5. `data/src/test/kotlin/my/elyms/music/data/queue/QueueStoreTest.kt`
  6. `docs/t11-queue.md`
- **契约语义回归**：除上述 2 项阻断修复与 `MAX_BYTES` 对称检查外，其余队列操作语义与 v1 持久化格式均未被改动。
- **敏感面检查**：新增测试全部使用合成数据（`trackId 1..10`、`mediaId "m1".."m10"`、`"song"`、随机 `UUID`），无凭据、Cookie、密钥、URL 或媒体文件。
