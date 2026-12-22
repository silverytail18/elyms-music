# R-T14-2 动效返工复验

**结论：退回。阻断 1 仍有窗口漏计，阻断 2、3 关闭。** 节电映射已符合协调者口径。剩余问题可在单线程、同一订阅期间触发，影响减少动效直达 L3。

复验范围为 `51ac657 → 29a02dd` 的 10 个 :ui 文件，行号按后者。协调者通过 gh 回读该提交的 Android Actions run **51019874299**，completed / success，verify 通过。本次复验为静态检查，未在本机运行 Gradle。以下文件位于 `ui/src/{main,test}/kotlin/my/elyms/music/ui/player/` 或其 motion 子目录。

## 1. 采样与节电，部分关闭

**剩余阻断。** DegradationPolicy.kt:121–151 的 ManualFrameBudgetSource 在锁内分配递增 ID、复制监听器，随后在锁外依次回调。DegradationTracker.onWindow（325–333）按最大已处理 ID 丢弃所有较小或相等的 ID。分配顺序无法保证每个监听器的接收顺序。

可按以下顺序构造确定性反例（静态推演，现有测试未覆盖）。

1. 创建空的 ManualFrameBudgetSource，先注册监听器 A，仅收到 ID 1 时同步调用一次 emitWindow 发出干净窗口。再启动同源的 MotionDegradationController，初始 L0。
2. 发出 ID 1，令 reduceMotionEnabled 为 true。LinkedHashSet 先通知 A。A 嵌套发出 ID 2，控制器先收到干净窗口，记录 lastProcessedWindowId = 2。
3. 外层循环继续向控制器交付 ID 1，因 1 ≤ 2 被忽略。实际推导结果为 L0，按顺序应立即进入 L3 并在干净窗口后保持。把两次输入都换成 GPU 超线也会只确认一次。

并发发射、首次订阅回放与新发射交错也有相同风险。建议明确源按 ID 顺序串行投递的契约，将回放与新事件按顺序入队，当前窗口通知完所有监听器后再分发下一窗口。补测上述重入及回放交错，断言接收顺序、最终档位与计数。仅将回调移入可重入锁仍允许嵌套发射。

**已通过部分**

- DegradationPolicy.kt:63–95、351–413 将离散窗口经订阅接入 tracker。PlayerMotionPresentation.kt:62–84、555–584 和 PlayerScreen.kt:78–96、163 按组合生命周期订阅、收集并取基础档和跟踪档中动效更少的一档。未注入源时沿用基础档。真实帧指标、温升与欠载采样明确留 E6。
- DegradationPolicyTest.kt:345–504 用两次 emitWindow 断言 ID 1、2 和 L0→L1。重复投递同一 ID 三次并重订阅仍只计一次。另验干净窗口清零后重新确认、实时及初始回放减少动效直达 L3、节电降级后五个干净窗口保持 L1、显式复测后旧窗口不重算。以上均为顺序投递、同一控制器的 JVM 断言。
- DegradationPolicy.kt:26–48、166–284 的注释和判定一致。节电单独两窗到 L1，持续节电停在 L1。合并任一帧超线或温升两窗到 L2。减少动效或 L2 复测失败立即 L3，欠载立即至少 L2。DegradationPolicyTest.kt:245–342 覆盖单独、四种组合及优先级。

## 2. 共享元素与尺寸，关闭

- PlayerMotionPresentation.kt:91–128、575–622 在 SharedTransitionLayout 内用 AnimatedContent 的可见性作用域和同一 key 对两个槽的 Box 设置 sharedBounds。LocalPlayerSharedTransition 将作用域传给 MiniPlayerBar.kt:137–142 的 44 dp 封面和 PlayerScreen.kt:478–483 的主封面，两端通过 playerSharedCoverElement 调用 sharedElement，匹配去空白后的同一封面键。L2/L3 关闭两种关联。仓内使用 Compose BOM 2024.12.01，已显式选择实验 API。与 [Compose Animation 1.7 系列发布说明](https://developer.android.com/jetpack/androidx/releases/compose-animation#1.7.0) 相符，当前依赖下编译由上述 CI 验证。
- PlayerMotionPresentation.kt:420–540 的生产构造函数直接供容器调用。L0/L1 主淡变和尺寸 tween 展开 340 ms、收起 260 ms。L0 展开共享边界用真实 spring，收起用 260 ms tween，L1 双向用 tween。340 ms 约束容器主淡变与尺寸，弹簧实际收敛时间未锁定。L2 进出均 None、sizeTransform 为 null，立即切换。L3 仅双向 120 ms 线性透明度，sizeTransform 同为 null。
- PlayerMotionSpecTest.kt:166–340 对 L0/L1 用 1080×168、1080×2400 的 IntSize 和对应 Rect 创建并检查尺寸及边界规格。L2/L3 双向检查进出对象、空尺寸与空共享变换，另验封面键匹配。未实际挂载不同高度的槽或推进 Compose 时钟。仓内尚无容器调用点，未验证实际布局、封面叠层或逐帧时序。

## 3. 高刷隔离，关闭

HighRefreshRequester.kt:99–147 分别捕获模式查询、申请和恢复的可恢复异常，诊断回调也有保护。查询或申请失败保持 inactive，写入成功才置 active。恢复失败保留 active，成功才清除。AndroidHighRefreshEffect.kt:96–151 将可见事件接到申请，将暂停、停止、销毁、退出组合接到恢复，后续隐藏事件可重试。

HighRefreshPolicyTest.kt:134–303 分别注入查询、申请、恢复首次异常，核对失败阶段、状态、成功写入记录及重试。三例均检查 FakePlayerPort 仍有一个订阅，查询失败后进度更新且能暂停，申请失败后状态更新且能播放，恢复失败后进度更新且重试恢复后重复隐藏不多写。另验诊断回调抛错。覆盖到请求器与 PlayerUiController，未实测 Android 生命周期、Window 写入或 K80 刷新率。

## 回归与非阻断项

- 原 1% 比例、GPU P95、连续三帧、温升、欠载、L3 优先级、同目标两窗确认和不自动升档判定保留。原 340/260、120、520 ms 和 14 s 常量未改。播放订阅与命令路径未改，:playback、:app 及冻结契约无变更。
- 四条建议均已落实。PlayerMotionSpec.kt:17–77 收入 160/140 ms 辅助淡变并提供余量计算，PlayerMotionPresentation.kt:378–395 逐帧结转纳秒。PlayerMotionSpecTest.kt:26–35、81–90、138–163 锁定默认 18°/s、无显式速度的一秒结果及 120 帧累计 999 ms 余 999960 ns。DegradationPolicyTest.kt:222–242 验帧超线转温升后目标从 L1 换到 L2、计数仍为 1，再以减少动效清空待确认状态。
- 非阻断跟进建议为接入容器时补 Compose 实测，覆盖实际封面匹配、不同高度切换及跨重组档位保持。真实帧率、温升、音频欠载与 AGSL 效果仍待 E6 验证。
