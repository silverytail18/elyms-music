# S3 证据包（草稿）— E4 播放链路（T08 真链接 + T10 播放引擎 + T11 队列）

- 阶段：E4（分支 `impl/e4-playback`，基线 main `b18f628`）。签收门 S3 = 普通可播 + 加密可播证据（DIVISION-FINAL §3）。
- 本草稿只汇总 **CI / 合成层** 证据；真机与真实账号层全部列入「未验」，对应 OPEN-ISSUES 第 1/3/4/5 项，待全部阶段做完后由银拾统一验，本轮不宣称 S3 正式签收。
- 证据口径：只认 GitHub Actions 回读结论与已入库的复核意见文件；执行全程见 `E4-LOG.md`。

## 一、已验（CI / 合成）

### 1. 普通可播（未加密链路，引擎级）
- 实现：提交 `edcbd63`（T10：PlaybackSourcePort/PreparedPlayback 分型、PlaybackEngine 状态机、PlaybackService（MediaSessionService + 单 ExoPlayer）、MediaStreams/Seek、PositionStore/PositionPort、:source 的 PlaybackSources/HttpBytes、Media3 1.5.1）。
- JVM 单测（随 Android verify 实跑）：PlaybackEngineTest（12 组：状态转移、取消、试听五护栏、断点、定位、切档续接与回滚、五类错误归类）、PlaybackSourcesTest（分型与 Range、材料清零、失败折叠）、DecryptingDataSourceTest（见下）、PositionStoreTest（定长镜像、损坏降级）。
- seek 口径（P8）：逻辑层落实——Seek 钳制/合并/单次消费 + `deviationMs <= 200` 判定，合成样本覆盖 200/201ms 边界与 60 个带种子样本（PlaybackEngineTest）。
- 试听口径经协调者裁定（E4-LOG 06:20）按设计文档执行：官方非加密试听按官方窗口 ClippingMediaSource 裁剪播放，五护栏（限官方窗、不写断点、不计历史、停在终点、加密试听拒绝）经 R3 逐项核对成立。
- 复核：R3 通过（`review-e4-playback-by-agy.md`，0 阻断；两处契约形态偏差裁定可接受；5 项非阻断建议留待启用真实磁盘缓存/E5 前处理）。
- 运行证据：Android run `50905977364`（tip 904846e）verify success（单测 + assembleDebug）。

### 2. 加密可播（合成密文向量经真 .so 桥往返）
- 实现：胶水 crate `rust-bridge/native/elyms-bridge/`（自有代码、SPDX GPL-3.0-or-later；依赖 qm-api-rs 锁定 rev `9ee79d0`、default-features=false）+ Kotlin 生产桥 RustSessionBridge（提交 `3ed3e9b`，返工 `bb1bd36`）。
- 往返证据（host）：cargo test 经与生产相同的 JNI extern 入口跑合成向量——向量全部自造（明文与材料为代码内常量、密文由对明文施同一变换构造）：两种材料长度、整块变换、跨会话倒序七块、重叠读取、空块/负偏移/末端溢出/最大合法单字节区间、重复销毁与旧引用已空、无挂起异常。Native Bridge host 作业 success（runs `50889099329`、`50906978548`），clippy --locked --all-targets -D warnings 同跑通过。
- 打包证据（android）：NDK r27c 交叉编译 aarch64-linux-android，.so 暂存 jniLibs 后 assembleDebug，断言 APK 内含 `lib/arm64-v8a/libelyms_bridge.so` 且为 AArch64、动态符号齐全——Native Bridge android 作业 success（同上两 run）。**该 .so 不再作为制品上传**（R2 阻断 2：工作流已删 upload-artifact，历史 4 个制品已由协调者删除）。
- Kotlin 侧：BridgeChecks 经生产桥类验证无库 → UNAVAILABLE、销毁失败语义（异常与 -3 两类首败：脱敏报错、保留原 ID 重试、释放后才幂等）等，由 testDebugUnitTest 实跑（Native Bridge android 作业的 JVM 检查 + Android verify）。
- 复核：R2 退回 2 阻断 → 返工 → R2b 复验通过（`review-e4-bridge-by-codex.md`、`review-e4-bridge-recheck-by-codex.md`）。

### 3. 队列与断点（T10/T11 衔接面）
- T11 队列全链已关：Codex 实现 `e2c06fc` → R1 退回 2 阻断 → 返工 `50f1c4a` → R1b 复验通过（`review-e4-queue-by-agy.md`、`review-e4-queue-recheck-by-agy.md`）；run `50892768744` verify success。
- R3 已核对 T10 与队列契约零改动、仅经 PlaybackQueue 公开接口衔接；PositionStore 断点语义（原子写、损坏降级、落盘时机）经 R3 核对通过。

## 二、未验（真机 / 真实账号，待银拾统一验）

| 项 | 内容 | 对应清单 |
|---|---|---|
| K80 实播 | 真机 MediaSession/ExoPlayer 出声、系统会话控制（通知/蓝牙）、真实 SimpleCache 文件落盘与淘汰、切档与断点在真实进程生命周期下的行为 | 第 4 项 |
| 真 .so 设备加载 | libelyms_bridge.so 在 K80 Android 运行时经 JNI 加载并处理真实材料路径（现仅有 host JVM 与 CI 打包证据） | 第 4/14 项后续 |
| 真实歌曲端到端 | 登录态下免费整曲、官方试听、HQ/SQ 的真实取源→（加密则）经桥变换→播放全链；GetEVkey 真实通道 | 第 1/5 项 |
| P8 真机时序 | 首个有效输出与目标位置偏差 ≤200ms 的真机测量（现仅逻辑层 + 合成样本） | 第 4 项 |
| 真实网络 | CDN 行为、Range/ETag 实测、弱网与切网 | 第 4 项 |

## 三、遗留（非阻断，已记录去向）
- R3 非阻断建议 5 项：其中 #1（releaseSource 与 ExoPlayer 异步停止的竞态，可能误删健康密文缓存）与 #2（ForwardingPlayer 未拦截 seekBack/seekForward/seekToDefaultPosition/prepare）为高优先，须在启用真实密文磁盘缓存（allowDisk=true）/ E5 系统会话验收前补齐；当前默认 allowDisk=false，不影响本轮合成层结论。
- R2b 文字校准建议：docs/t08-bridge-linking.md §3.4 关于 LinkageError 的表述宜限定于销毁路径（其余路径仅捕获 UnsatisfiedLinkError）。
- S0 形式签收（清单第 17 项）仍未走，低优先不变。
