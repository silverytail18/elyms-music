# S4 证据包（草稿）— E5 播放 UI（前置修复 + T12 播放页 + T13 迷你条/通知 + T14 基础动效）

- 阶段：E5（分支 `impl/e5-player-ui`，基线 main 合并提交 `ca4d961`）。签收门 S4 = 播放 UI 证据（DIVISION-FINAL §3）。
- 本草稿只汇总 **CI / 合成状态层** 证据；真机观感层全部列入「未验」，并入银拾最终统一验清单（与 OPEN-ISSUES 第 1/3/4/5 项衔接），本轮不宣称 S4 正式签收、不宣称任何真机结论。
- 证据口径：只认 GitHub Actions 回读结论与已入库的复核意见文件；执行全程见 `E5-LOG.md`。Orca run id：`run_e6c299322435`。

## 一、已验（CI / 合成状态层）

### 0. 跨层契约（W-CON，已冻结）
- Codex 定约、agy 复核冻结：`:domain` Player.kt（PlayerPort/PlayerTrackInfo/PlayerSnapshot/PlayerError）+ `:playback` EnginePlayerPort 适配器（200ms 采样、按值去重）+ `docs/t12-player-contract.md`。提交 `290c8ac`（原 cfaa6c9），run `50961133446` verify success；R-CON 通过 0 阻断（`review-e5-contract-by-agy.md`，拣入 d791b08）。

### 1. 前置修复（S3 草稿第三节 E4 遗留高优先两项 + 监听过滤收尾）
- 修复 1（releaseSource 异步竞态）：读代次（ReadGeneration）——释放先撤销旧代、等变换退出、停输出再销毁会话，迟到 open/close 与失败清理均先复核代次，防误删新代健康密文缓存。提交 `64df264`（原 0905e0d）。
- 修复 2（ForwardingPlayer 命令拦截）：抽出 SessionPlayer 拦截 seekBack/seekForward/seekToDefaultPosition/prepare，全走引擎钳制合并，命令集隐藏 prepare 与任意索引跳转。提交 `cb3a11b`（原 6b0c5cc）。集成 run `50961913441`、`50962133501` 均 verify success。
- R-FIX（agy high）通过 0 阻断、5 非阻断（`review-e5-fix-by-agy.md`，拣入 8c924ce）；其中静态变异推演 6 处因本机无 Android SDK、AGENTS.md 禁本地 Gradle，经协调者裁定以静态推演口径完成。
- 收尾 W-FIX2：SessionPlayer 统一命令查询与 `onAvailableCommandsChanged` 监听事件过滤（监听器包装、幂等增删），测试源集加 `android/util/SparseBooleanArray` JVM 存根（仅测试源集）。提交 `68ccba1`（原 67e546f），run `50992490366` verify success；R-FIX2（agy）通过 0 阻断（`review-e5-fix2-by-agy.md`，拣入 aa68ca7；存根隔离与语义一致性为必查项并通过）。

### 2. T12 播放页（前端 agy 写 / Codex 审）
- 实现：`:ui/player/` FakePlayerPort、PlayerUiState/Controller、PlayerScreen（封面、标题、进度拖动 seek、播放/暂停/上下曲、模式切换对接 T11 队列语义、歌词入口占位——逐字渲染属 E6 未抢），状态层单测。提交 `0145d5f`（原 7fac863），run `50973499220` verify success。
- R-T12（Codex）退回 2 阻断（`review-e5-t12-by-codex.md`，拣入 bf8ade2）：①拖动手势未按 entryId 隔离、切歌后继续拖/松手向新曲误发 seek；②切歌 clear() 清掉同向切歌 250ms 节流、连点连跳两曲。
- T12-FIX（agy）：手势句柄绑条目 + 派发前即时快照核对、同向节流跨条目保留，单测 19→24 例。提交 `447b001`（原 c4188fd）；run `50981391176` 首跑 failure 系 Gradle Plugin Portal 的 Kotlin 插件 POM 校验和不匹配（编译未开始、非代码问题），rerun 后同 run 回读 verify success。
- R-T12-2（Codex 复验）通过：两阻断关闭、原断言无放宽、契约零差异（`review-e5-t12-rereview-by-codex.md`，拣入 8aa46f1）。

### 3. T13 迷你条与通知（前端 agy 写 / Codex 审）
- 实现：MiniPlayerBar（复用同一 PlayerUiState/Controller、无第二套状态映射）+ `:app` 通知装配（manifest 声明 PlaybackService 与三项权限、通知频道、ic_notification vector）。提交 `da7c0e2`+`075d0af`（原 03bdb60、37b1129），run `50994203320` verify success。
- R-T13（Codex）退回 2 阻断（`review-e5-t13-by-codex.md`，拣入 84953fa）：①`:app` 清单把 PlaybackService 强制 exported=true（tools:replace 覆盖 :playback 的 false）并加 MEDIA_BUTTON 动作，onGetSession 的 UID 校验挡不住外部触发服务创建；②频道与小图标从未接线（未安装 MediaNotification Provider，默认走库自带频道/图标）。
- T13-FIX（协调者定真接线、不取仅文档说明下限）：WIRE 半（Codex，提交 `4d1698e` 原 0b9d2c0）——`:playback` 新增 PlaybackNotifications 常量（频道 ID 单一事实来源）+ 图标资源迁入 :playback + PlaybackService.onCreate 安装 DefaultMediaNotification.Provider + PlaybackNotificationsTest，run `50997331794` success；APP 半（agy，提交 `26e3671` 原 c64a5ff）——清单 exported=false 恢复、频道 ID 改引用 :playback 常量、删 :app 图标副本，run `50998283734` success。
- R-T13-2（Codex 复验）通过：两阻断关闭、无新增阻断（`review-e5-t13-rereview-by-codex.md`，拣入 b985da7；Provider 传参经 Media3 1.5.1 源码核对、图标 R100 原样迁移）。

### 4. T14 基础动效（前端 agy 写 / Codex 审）
- 实现：`:ui/player/motion/`——AnimationLevel 四级 + DegradationPolicy 纯函数（帧预算/GPU P95/连续帧/温升/欠载/减少动效触发矩阵、滞回+同目标两窗确认、不自动升回）+ PlayerMotionSpec 常量（L0 展开 340ms/收起 260ms、L3 淡入 120ms、切歌交叉 520ms、背景流光 14s）+ P11 HighRefreshRequester（仅播放/歌词页可见时请求、离开恢复、幂等）。提交 `a319114`+`62c7b03`（原 5cf2846、012831c），run `51009147095` verify success。
- R-T14（Codex）退回 3 阻断（`review-e5-t14-by-codex.md`，拣入 217153e）：①采样窗口无生产接线、StateFlow 等值合并使双窗口只计一次、测试有单窗口重复读冒充两次确认，节电输入缺失；②转场无共享元素关联、L2 的 SizeTransform 仍插值尺寸；③高刷失败向页面生命周期外抛。
- T14-FIX（agy high，提交 `29a02dd` 原 5926d9e，run `51019874299` success）：窗口事件连接点 + 节电信号（协调者定映射：单独→L1、与帧/温升并存→L2、低于减少动效与复测失败优先级）、SharedTransitionLayout 共享元素（迷你条 44dp 封面↔播放页主封面同键、L2/L3 关闭关联、L2 sizeTransform=null 立即切换、L3 仅 120ms 透明度）、高刷三类失败（查询/申请/恢复）隔离且状态按写入结果更新。R-T14-2（拣入 af638fb）：阻断 2、3 关闭，阻断 1 剩窗口重入漏计（锁外回调 + tracker 按最大 ID 丢弃，复验给出确定性反例）。
- T14-FIX2（agy，提交 `903bf6a` 原 034ce80，run `51025300541` success）：ManualFrameBudgetSource 串行投递契约（按 ID FIFO 入队、当前窗口通知完全部监听器才分发下一窗、重入只入队、回放与新窗口共用队列），契约入源注释；补测覆盖原反例（轨迹 A:1→B:1→A:2→B:2、最终 L3 保持）、等值双超线两次确认、回放交错三类。R-T14-3（Codex 复验）通过、剩余阻断关闭（`review-e5-t14-rereview2-by-codex.md`，拣入 e843d4f）。

### 5. 本轮 CI 总账
- 分支 `impl/e5-player-ui` 全部推送均触发 Android verify；上方各集成 run 均为协调者 gh 回读的 verify success。最终 tip run 见 E5-LOG 收尾行。

## 二、未验（真机层，待银拾统一验）

| 项 | 内容 | 对应清单 |
|---|---|---|
| 播放页/迷你条真机观感 | K80 上播放页布局、封面呈现、迷你条与播放页同屏共存、宿主容器实际接线（仓内尚无 MiniPlayerBar/展开容器生产调用点，宿主接入与双组件点击联调未做） | 第 4 项同批 |
| 手势手感 | 进度拖动跟手、跨曲拖动隔离的真机手感、切歌节流体感 | 新增（E5） |
| 通知真机呈现 | 通知实际 channelId/smallIcon（PlaybackNotificationsTest 只断言常量与资源存在、移除 Provider 仍可通过）、拒权（API 33+ 媒体会话豁免口径）、锁屏/蓝牙呈现 | 新增（E5） |
| 动效真机效果 | Compose 实际转场（共享元素封面匹配、不同高度槽切换、跨重组档位保持）、弹簧实际收敛时间、帧率/温升表现 | 新增（E5） |
| 高刷真机效果 | K80 实际刷新率切换、Window 写入、生命周期恢复的真机行为 | 新增（E5，P11） |
| 真实采样接入 | GPU P95/温升/音频欠载的平台真实采样未接（本轮只交付窗口连接点与信号通路），AGSL 背景本体未做（封面键映射色板+渐变占位） | E6 范围 |

## 三、遗留（非阻断，已记录去向）
- 控制器保留无句柄旧式 seek 重载：生产调用点均走句柄路径，后续滑杆接入须沿用句柄路径（R-T12-2 非阻断注记）。
- 窗口源异常路径：监听器抛异常时当前窗口剩余接收者漏收、队列待下次入队才续（R-T14-3 非阻断）；回放轨迹只记回调入口、嵌套性靠分发循环静态核实。接入更多监听器/E6 真实采样时须明确异常约定并补多线程交错测试。
- 宿主接线未做：迷你条展开容器、双组件同屏订阅与点击联调归后续阶段（宿主 UI 集成）处理，本轮 S4 只签状态层与组件层。
- S3 第三节高优先两项已由本轮前置修复关闭（见 S3 草稿与本包 §1）；S0 形式签收（清单第 17 项）仍未走，低优先不变。
