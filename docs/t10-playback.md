# T10 播放引擎

## 链路与所有权

```text
PlaybackQueue → PlaybackEngine → PlaybackSourcePort.prepare → PlaybackResolver
                                      │
普通   ExoPlayer ← StreamAdapter ← Plain.bytes ← HTTPS Range
试听   ExoPlayer ← ClippingMediaSource ← StreamAdapter ← Preview.bytes
加密   ExoPlayer ← StreamAdapter ← DecryptingDataSource ← CacheDataSource ← Encrypted.bytes
                                         ↑                     ↕
                                   BlockTransformer       SimpleCache（密文）
```

箭头指向字节消费者。禁止磁盘缓存时，加密链直接从 Encrypted.bytes 读。普通和试听文件不经过磁盘缓存。Media3 只接收本地逻辑 URI、条目 UUID 和受限的读取工厂。取源侧校验地址、禁重定向和连接缓存，流异常只带 FailureKind，原始失败和票据不进入异常链、状态或日志。

PlaybackService 继承 MediaSessionService，库清单声明 mediaPlayback 和两项前台权限。一个服务只装配一个 PlaybackEngine，后者持有一个 ExoOutput 和唯一的 ExoPlayer。MediaSession 的播放、暂停、停止、前后切歌和绝对定位入口转交引擎，禁止控制器替换媒体列表。服务只接受同 UID 或可信控制器，清单默认不对外导出。服务销毁时撤回入口、释放会话、取消订阅与请求、保存断点并释放播放器和缓存。

应用层 ElymsApplication 实现 PlaybackOwner，提供现有匿名取源、访客队列、访客私有目录和 PositionStore。服务创建后应用可在主线程向 playback 提交命令。现阶段队列是内存实例，冷启动恢复同一 entryId 依赖上层按 [T11](t11-queue.md) 恢复队列。接入实名时，装配层要按账号代次分目录和端口，先停旧服务、排空旧写入并清理，禁止跨代共享目录。UI 与登录态装配另验。

## 取源契约

`:source-api` 的 PlaybackSourcePort 提供挂起的 prepare(trackId, quality)。Quality 直接复用 domain 的 STANDARD、HQ、SQ。每次新准备均经过解析和权益判断，匿名上限仍为 STANDARD。Full.requested 表示解析器选定的请求档位，不能据此认定真实编码质量。

| PreparedPlayback | 可见信息和行为 |
| --- | --- |
| Plain | Full 分类与 MediaBytes。open 按绝对偏移和可选长度返回独立 ByteStream。 |
| Encrypted | Full、原始密文 MediaBytes、已绑定会话的 BlockTransformer 和可空版本摘要。只有授权与响应均允许时才提供缓存摘要。 |
| Preview | 官方区间和文件内起点。RS02 独立片段从文件 0 开始，其余显式试听从区间起点开始。裁剪时长严格取 endMs 减 startMs。当前带加密标记的试听保守拒绝。 |
| Rejected | 保留 Refusal 分类。网络映射 NETWORK，其他拒绝映射 REFUSED。没有字节入口。 |

BlockTransformer 在 `:source-api`，便于取源绑定、播放消费和假实现测试。它只暴露绝对字节偏移的非空整块变换与销毁。引擎无材料或原生句柄入口。`:source` 内部的 SessionBinder 同步借用临时材料，调用结束清零临时字节。BoundSession 串行化变换与幂等销毁。重开 Range 保留会话，换源提交、回滚、切歌、终态和销毁时关闭相应会话。冻结的 SessionBridge 是桥模块内部接口。本分支未接 W1，生产默认绑定不可用时报告 DECRYPTION，无假桥回退。内部适配和磁盘授权开关需由真实桥和权益装配接通。

## 状态与队列

所有控制和播放器回执在同一串行调度器处理。队列订阅只投递任务，处理时再读最新 current。当前项变更会取消在途请求和定位，播放器回执按装载序号与条目校验。重复曲目按 UUID 区分。

| 触发 | 状态与处理 |
| --- | --- |
| 空队列、手动停止 | Idle，释放当前源。停止保留队列，播放时重新授权。 |
| 首项、恢复、切歌、重试 | Preparing，读断点并异步取源。未收到播放意图时保持待播。 |
| 装载、重新缓冲 | Buffering。 |
| 收到播放器就绪 | 有播放意图进入 Ready，否则 Paused。 |
| 有效播放回执、暂停 | Playing、Paused。暂停立即保存断点。 |
| 整曲结束 | 清除断点，调用 moveNext(true)。无后继进入 Ended，同项重播从头重新授权。 |
| 试听窗口结束 | 记录 lastPreview 的条目、区间终点和是否前进。默认 STOP。ADVANCE 只在自动后继为不同条目时前进，避免单曲循环重播试听。试听不写整曲历史。 |
| 手动前后切歌 | 分别调用 moveNext(false)、movePrevious()。无目标保持现状。外部删除当前项跟随队列选定的后继，删空回 Idle。 |
| 播放失败 | Error，按 NETWORK、REFUSED、DECRYPTION、DECODE、UNKNOWN 分类，停止自动推进。切档另有回滚路径。 |

## 缓存与损坏

- P12 的 CachePolicy 默认 2 GiB，最大 4 GiB，由 PlaybackOwner 注入。SimpleCache 使用 LeastRecentlyUsedCacheEvictor。剩余空间不足 512 MiB 时绕过磁盘。
- 缓存目录隔离账号代次。键为 `v1:<trackId>:<选定档位>:<版本摘要>`。授权允许缓存时，取源先联网复核首字节范围，用文件路径、总长和强 ETag 生成 SHA-256 摘要。无强标识、no-store、no-cache 或未获磁盘授权时不读写磁盘。不同版本在打开缓存前先淘汰同曲同档旧键。
- HTTPS 校验状态码、Content-Range 起止、总长、响应长度及对象一致性。仅从 0 开始的无长度请求接受 200。错段、416、截断、版本变化立即失败。未实现短链刷新和失败后的重新核验重试。
- CacheDataSource 的上游工厂只接原始密文。读取后在私有暂存块按绝对偏移变换，整块成功才复制给解码器，随后清零。失败时禁用该读源、先关闭写入端再淘汰整键，销毁会话，报告 DECRYPTION。无明文写回路径。桥未报告的静默损坏仍可能在解码层才暴露。

## 断点、定位与切档

PositionPort 放在 domain，PositionStore 放在 data。每条 UUID 对应一个固定长度的私有文件，保存版本、UUID、毫秒位置、更新时间与 CRC32。同目录临时文件写完并同步后原子替换。无文件、损坏、错条目或未知版本从头准备。串行 IO 先写后读，播放中约每 5 秒、暂停、手动切歌、停止、服务退出和播放失败保存。整曲自然结束、试听结束、删除当前项清除。试听从片段头开始且不提交断点。重新准备同一条目会读断点，单曲自然循环强制从 0 开始。

绝对定位使用播放器窗口内毫秒数，钳制至 0 和已知时长之间，未知时长仅限下界。连续命令在 40 ms 内合并，旧序号不可重复消费，切源取消待执行目标。P8 检查首个有效输出时间与目标的绝对差是否 ≤200 ms。合成测试检查边界和带种子的 60 个样本，不测出声等待时间，也不代表 K80 冷热读验收。

临时切档仅针对当前整曲。旧流继续播放至新 PreparedPlayback 返回并通过档位核对。提交时采样最新位置和播放意图，用同一播放器装载候选源。候选 READY 后关闭旧会话。取源拒绝、降档或超时保留旧流。已切入候选但尚未 READY 时出错或超出总计 5 秒预算，按保存位置与最新播放意图重装旧流。回滚失败进入 Error。切歌取消交接。单播放器切入期间可能重新缓冲。

## 验证边界

- JVM 用例覆盖 PlaybackSources 分型、拒绝、会话临时材料清理、范围边界、PositionStore 读写与损坏、PlaybackEngine 状态和队列联动、试听、断点、取消与切档回滚、Seek 偏差、DecryptingDataSource 假缓存逐字节比对、版本失效与失败块隔离。
- 本轮未在本机运行 Gradle。待协调者用 Actions bootstrap 再生锁和校验元数据，再由 Actions 执行单测与 assembleDebug。
- 真实 SimpleCache 文件、Media3 装配和裁剪、系统会话与后台控制、访客 CDN、真实授权与桥、账号切换、断点重启链、K80 实播与 P8 首个有效输出时间均未验。合成测试不替代 S3/S4 证据。
