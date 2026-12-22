# T14 动效采样窗口源异常约定

本文档定义 `:ui` 动效模块中 `FrameBudgetSource` 与 `ManualFrameBudgetSource`（位于 [DegradationPolicy.kt](../ui/src/main/kotlin/my/elyms/music/ui/player/motion/DegradationPolicy.kt)）在监听器回调抛异常时的隔离、观测与串行队列推进约定，用于收尾 E5 复验遗留项（R-T14-3）与 OPEN-ISSUES 第 24 项。

## 1. 与 E5 R-T14-3 遗留条目的对应关系

| 来源条目 | 遗留现象 | 本约定与实现对应解决 |
| --- | --- | --- |
| E5 R-T14-3 非阻断项（`review-e5-t14-rereview2-by-codex.md`） | `ManualFrameBudgetSource.drainQueue()` 原实现对整窗循环统一 `catch (Throwable)` 后释放 `isDispatching` 并外抛，导致单个监听器抛异常时当前窗口剩余接收者漏收、已排队窗口需等到下次入队才继续分发。 | 改为每监听器独立 `try/catch(Exception)` 隔离；当前窗口继续通知剩余有效监听器，并在本轮分发循环内连续排空后续排队窗口，不外抛至调用方或 UI 生命周期。 |
| E5 R-T14-3 补充建议 | 仅靠回调入口轨迹不足以区分是否嵌套；E6 接入真实采样与多监听器前需补多线程交错测试。 | 新增 [ManualFrameBudgetSourceExceptionTest.kt](../ui/src/test/kotlin/my/elyms/music/ui/player/motion/ManualFrameBudgetSourceExceptionTest.kt)，以入口/出口标记验证非嵌套性，并以 `CountDownLatch`/`CyclicBarrier` 编排确定性多线程交错与压力测试（零 `sleep`）。 |
| OPEN-ISSUES 第 24 项 | 「窗口源异常约定待补」。注：真实帧指标平台采样与 AGSL 背景本体属 E6 其他任务范围，不在本文档改动范围内。 | 异常约定写入源码 KDoc 与本文档，代码改造与多线程交错测试齐备，满足关闭第 24 项窗口源异常部分的技术判据（最终清单回写由协调者执行）。 |

## 2. 冻结的串行投递契约（T14-FIX2 不变式）

本约定严格叠加在 T14-FIX2 既定串行投递契约之上，不改变其任何既定语义：

1. **按 ID FIFO 顺序投递**：每次 `emitWindow` 分配严格递增的 `windowId`，当前窗口必须通知完全部有效监听器后，才开始分发下一窗。
2. **重入只入队**：在回调内重入调用 `emitWindow` 或 `observeWindows` 时，仅在状态锁内入队并立即返回，不发生嵌套分发。
3. **回放与新窗口共用同一队列**：`observeWindows` 对 `latestWindow` 的初始回放与实时 `emitWindow` 共用同一 FIFO 队列，保证任意交错下 `windowId` 单调递增、不丢失、不乱序。

## 3. 异常隔离与可观测性约定

### 3.1 隔离范围与不变量

- **单监听器隔离**：分发循环对每个有效监听器的调用执行独立 `try/catch(Exception)`。任一监听器抛出可恢复 `Exception` 时：
  - **不得**阻止当前窗口投递给该窗口快照中的其余有效监听器；
  - **不得**使串行队列停滞，当前窗口结束后外层 `drainQueue()` 必须继续排空所有已排队窗口；
  - **不得**改变 `windowId` 分配顺序、跳过或重复投递窗口；
  - **不得**因单次异常自动永久摘除该监听器（除非监听器自身或外部显式调用 `AutoCloseable.close()`），后续窗口仍按顺序调用该监听器。
- **默认不向 UI 生命周期外抛**：`ManualFrameBudgetSource` 构造参数 `onListenerError` 默认为空实现，实时 `emitWindow` 与初始回放 `observeWindows` 均不向调用方或 Compose 生命周期外抛监听器 `Exception`。
- **致命 JVM `Error` 边界**：非 `Exception` 的 JVM `Error`（如 `OutOfMemoryError`、`VirtualMachineError`、`AssertionError`）不予吞没；`drainQueue()` 在 `finally` 块内释放 `isDispatching = false`（避免锁与分发权永久卡死）后继续向上抛出。

### 3.2 可观测出口与计数口径

异常不得静默吞掉，`ManualFrameBudgetSource` 提供以下线程安全的可观测出口：

1. **异常回调**：构造参数 `onListenerError: (window: MotionSampleWindow, error: Throwable) -> Unit = { _, _ -> }`。
   - 在释放内部状态锁 `lock` **之后**调用，避免回调内读取 `latestWindow`、查询计数、注销订阅或重入 `emitWindow` 时死锁。
   - 若 `onListenerError` 内重入调用 `emitWindow` / `observeWindows`，此时 `isDispatching` 仍为 `true`，遵守「重入只入队」契约。
2. **监听器异常计数 `listenerErrorCount: Long`**：
   - 口径：每当一次监听器调用（含实时路径与回放路径）抛出被隔离的 `Exception`，原子递增 1。同一窗口内两个监听器各自抛异常计 2；同一监听器在窗口 1 与窗口 2 各抛一次计 2。
   - 时序：在调用 `onListenerError` **之前**递增，确保即使 `onListenerError` 自身抛异常，监听器失败次数依然准确。
3. **异常回调自身抛异常的处理与 `errorCallbackFailureCount: Long`**：
   - 若 `onListenerError` 自身抛出 `Exception`，由内层独立 `try/catch(Exception)` 立即隔离并使 `errorCallbackFailureCount` 原子递增 1。
   - **不得**再次调用 `onListenerError`（杜绝递归放大），**不得**重复递增 `listenerErrorCount`，且不影响当前窗口剩余监听器与后续排队窗口继续分发。

## 4. 回放路径与既有交互场景叠加规则

| 场景 | 约定行为 |
| --- | --- |
| **初始回放（replay）路径抛异常** | 回放与实时广播进入同一 `PendingDelivery` 队列并由同一 `drainQueue()` 执行，适用完全相同的异常隔离、计数与回调规则；`observeWindows` 不向订阅方外抛监听器 `Exception`。 |
| **回调内注销自己 + 抛异常** | 若监听器在抛异常前已调用自身句柄 `close()`，其 `active` 标记置为 `false` 并从活跃集合移除：当前异常仍被隔离计数、当前窗口其余监听器照常收到，该监听器不再收到后续窗口。若抛异常发生在 `close()` 之前，则仍保持订阅并继续接收后续窗口。 |
| **回调内注销他人 + 抛异常** | 若监听器 A 在抛异常前调用监听器 B 的句柄 `close()`，B 的 `active` 标记立即置为 `false`：分发循环检查 `active` 后跳过 B（当前窗口及后续窗口均不再投递给 B），A 的异常被隔离计数，其余有效监听器（如 C）与后续排队窗口照常完成。 |
| **回调内重入 `emitWindow` / `observeWindows` + 抛异常** | 监听器在抛异常前重入发出的窗口或新订阅的初始回放均已排入 FIFO 队列；异常被隔离后，当前窗口先完成其余有效监听器通知，随后 `drainQueue()` 立即按 FIFO 顺序排空该重入窗口/回放，无需等待外部再次入队。 |
| **多线程并发 `emitWindow` + 抛异常 + 重入混合** | 并发调用线程在 `lock` 内分配严格递增 `windowId` 并入队，若 `isDispatching == true` 则立即返回，由当前持权线程串行排空。异常在各监听器调用点独立隔离，最终每个持续有效监听器收到的 `windowId` 序列严格单调递增、无丢失、无重复、窗口间不交错。 |

## 5. 公开 API 兼容性与既有调用点

- `FrameBudgetSource` 接口签名零改动，仅补充异常隔离契约 KDoc。
- `ManualFrameBudgetSource` 新增构造参数 `onListenerError` 带默认值 `{ _, _ -> }`，并新增只读属性 `listenerErrorCount`、`errorCallbackFailureCount`，对既有调用点 100% 源码兼容。
- `MotionDegradationController`、`PlayerMotionPresentation`（`rememberEffectiveAnimationLevel` / `PlayerExpandableContainer`）、`PlayerScreen` 零改动；`DegradationPolicy` 判定矩阵与四档语义零改动。

## 6. OPEN-ISSUES 第 24 项关闭判据

满足以下全部条件后，建议协调者将 OPEN-ISSUES 第 24 项中「窗口源异常约定与多线程交错测试」标记关闭（实际回写由协调者统一执行）：

1. 异常约定已落盘至 `DegradationPolicy.kt` KDoc 与本文档。
2. [ManualFrameBudgetSourceExceptionTest.kt](../ui/src/test/kotlin/my/elyms/music/ui/player/motion/ManualFrameBudgetSourceExceptionTest.kt) 覆盖以下全部场景且在 GitHub Actions `verify` 中全绿：
   - 监听器 A 对窗口 1 抛异常时，监听器 B 仍按序收到窗口 1 与窗口 2；
   - 抛异常监听器在后续窗口仍被调用，异常回调与 `listenerErrorCount` 准确；
   - `onListenerError` 自身抛异常时不递归放大、`errorCallbackFailureCount` 准确且分发照常完成；
   - 回放路径、回调内自注销/注销他人 + 异常、回调内重入 `emitWindow` + 异常；
   - 多线程并发 `emitWindow` + 抛异常 + 重入混合下的确定性交错与压力测试（FIFO 无丢失、无重复、零 `sleep`）。
3. 既有 `:ui` 动效单测（`DegradationPolicyTest`、`HighRefreshPolicyTest`、`PlayerMotionSpecTest`）未放宽任何断言且在 GitHub Actions `verify` 中全绿，且 Codex 复核通过。
