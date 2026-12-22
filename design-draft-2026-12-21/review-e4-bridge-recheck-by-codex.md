# E4 R2b · T08 原生互操作层复验

**结论：通过**

按 [R2 意见](review-e4-bridge-by-codex.md) 复验 `bb1bd36`。基线为 `impl/e4-playback@904846e`，两项阻断均已关闭。

## 1. 销毁失败与重试

- `RustSessionBridge.kt:118–170` 在会话锁内先将状态改为 `REVOKED`。链接或安全异常报 `UNAVAILABLE`，其他普通运行时异常报 `PROCESSING_FAILED`，非零返回值按既有映射报错。失败时保留映射和原 ID，后续处理在进入后端前即报 `INVALID_SESSION`。再次销毁可继续调用后端。只有返回 0 才置为 `RELEASED` 并移除映射，已查到同一槽位的等待者也不会重复释放。
- `SessionBridge.kt:53–66` 的 KDoc 已区分正常返回与失败重试，空或外来句柄仍为空操作，接口签名未变。
- `fake/BridgeChecks.kt:238–371` 将原吞异常反例改为正常释放后幂等检查，另用两个独立会话分别以缺少销毁符号和返回 -3 作为首次失败。随后还覆盖安全异常、运行时异常、-1、-2、-99 和 1。每次失败均核对错误枚举、消息仅含枚举名、cause 为空、原 ID 和处理调用数不变。两组最终分别以原 ID 101、202 重试得到 0，随后处理仍被拒绝，连续两次销毁均未增加后端调用。该检查已由 main 调用并接入 testDebugUnitTest，释放确认依据为桩返回成功。

## 2. APK 分发门禁

`.github/workflows/native-bridge.yml:156–166` 保留严格依赖验证、JVM 检查、assembleDebug、APK 非空及包内精确路径 `lib/arm64-v8a/libelyms_bridge.so` 断言。工作流已移除 upload-artifact，无其他 APK 上传步骤。`docs/t08-bridge-linking.md:74` 已注明仅校验、不上传。历史制品由协调者处理，本轮仅核工作流。

## 3. 建议与回归范围

- 原文档第 165 行现为第 166 行，声明已限定为本轮手写胶水和对应 JVM 测试文件。`FakeSessionBridge.kt:1` 已补 GPL-3.0-or-later SPDX 头。
- `BridgeChecks.kt:417–487` 已用 CountDownLatch、限时观察 BLOCKED 和后端调用计数替代 50 毫秒休眠，并检查线程退出和处理完成后才执行销毁。
- 返工仅改上述四个 Kotlin 文件、工作流及链接文档。自返工至基线，这些路径及 rust-bridge 模块无后续差异。lib.rs、tests.rs、Cargo.toml、Cargo.lock 未改，JNI 状态码 0、-1、-2、-3 及其余接口语义保持。
- 非阻断文字校准建议：文档 §3.4 首行将一般 LinkageError 列入加载和调用错误。当前仅销毁捕获整个 LinkageError 类，加载、创建和处理捕获其中的 UnsatisfiedLinkError。建议将较宽的表述限定在销毁路径。

## Actions 证据

按派发简报，`904846e` 的 [Android 50905977364](https://github.com/silverytail18/elyms-music/actions/runs/50905977364) verify 成功，[Native Bridge 50906978548](https://github.com/silverytail18/elyms-music/actions/runs/50906978548) 由 workflow_dispatch 触发，host 和 android 均成功。本轮静态复验未独立重读远端日志，未在 VM 运行 Gradle。
