# RB-6 路线 B 收尾报告（2026-12-28）

基线 `impl/e8-design@f84ff00`，目标 `silverytail18/rb-codex-rb6`。验证范围为本机独立编译、离线合成测试、JVM 与 Linux host 真动态库联调。未使用真实账号、未访问现网登录接口、未运行 Gradle、未推送。Android 构建、签名、0.3.0/code 7 收官回读交协调者，REDMI K80 待银拾验收。

## 件〇 · 隔离 Native Bridge host 竞态

`rust-bridge/native/elyms-bridge/src/tests.rs:41` 增加静态 `GLOBAL_ERROR_TEST_LOCK`，以下用例从入口至作用域结束全程持锁，锁中毒时用 `unwrap_or_else(|e| e.into_inner())` 恢复。这样一次 JNI 失败写槽、取走负载、复读确认已清空不会被另一项测试打断。

| 用例 | 持锁位置及触发点 |
|---|---|
| `login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup` | 134，非法句柄 cancel |
| `login_error_slot_clear_on_read_and_uninitialized_calls_rejected` | 250，非法 logout 输入 |
| `login_pure_constructors_match_upstream_facade` | 301，非法 OAuth 参数和扫码标识 |
| `login_refresh_rejects_malformed_and_incomplete_credentials_via_jni` | 555，refresh 校验失败 |
| `login_check_expired_rejects_malformed_and_incomplete_credentials_via_jni` | 600，checkExpired 校验失败 |

沿 `set_global_error`、`take_error(0)` 和各 JNI 入口核查，未发现其他用例在预期执行路径访问该槽。其余登录测试使用正数 attempt 的独立槽，成功创建和有效取消不写全局槽。模拟传输的刷新、探活、登出直接核对带客户端的函数返回。Rust 仅改测试文件，`login.rs`、`lib.rs` 的解密三函数与 `SESSIONS`、Cargo 清单、锁文件及钉版 `0245f09` 均未改。

默认并行循环按 1–30 逐轮执行 `cargo test --offline --locked`，任一非零退出即停。以下是按轮次去掉耗时后排序、计数的汇总输出。

```text
     30 test result: ok. 27 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out
```

30/30 轮全过，共 810 次，未设置线程数。Clippy 零警告，保留测试互斥，未触发 CI 串行回退。

## 件一 · 登录反馈与冷启提示

### 文案落点

依据 [LOGIN-RESEARCH §4.5](../design-draft-2026-12-21/LOGIN-RESEARCH-2026-12-27.md) 和现行桥负载。`LoginIssueMapping.kt` 只读 code、reason、retryable，同时兼容整数状态与错误槽内业务码。页面只接收 `LoginIssue` 枚举，未知字段及上游 message 不进入 UI，损坏的错误 JSON 可回退。

| 落点 | 现状文案 | 新文案或呈现 |
|---|---|---|
| 移动 / ptlogin → QrLoginMachine → QrLoginUiState | 扫码流程中断，网络连接或会话已中断，请重试。 | 按下表细分，网络重订耗尽显示「网络连接失败，请检查网络后重试」。协议异常显示「登录出现异常，请稍后重试」。 |
| 扫码停机 | 扫码已停止，触发安全校验或地区限制，已停止自动重试，请稍后再检查网络与账号状态。 | 有明确业务码则展示对应原因。地区、安全校验保留兜底和禁止重试、切换的约束。 |
| 扫码终态 | 二维码已过期 / 已取消登录 / 扫码登录不可用 | 区分「登录已过期」「二维码已过期」「登录已被拒绝」「已取消登录」。组件不可用时保留手动切换和两种驱动共需组件说明。 |
| LoginMachine → OAuthLogin → LoginActivity.OAuthContent | 授权失败或已超时 / 授权受限，登录已停止 / QQ 授权登录不可用 | 换票失败、限流、设备等按下表显示，超时和无具体原因的安全停机保留原兜底。打开授权页时的桥错误也走固定提示。 |
| AccountRuntime / SessionRefreshCoordinator | 降级后「登录已过期，请重新登录」，临时刷新失败仅有状态 | 确认失效仍用原文，增加首屏触达。启动刷新临时失败 -12 单独提示「登录状态刷新失败，请重新登录」，按 RB-2 保留原会话。 |
| SettingsUiController.load → SettingsScreen 账号区 | LoggedOut 读取 sessionExpiredNotice() → accountErrorMessage | 保留「登录已过期，请重新登录」，读取和重复加载均不消费首屏事件，重登后清除。 |
| MainActivity / ElymsApplication | 首屏无提示 | 主壳可见、启动迎人层结束后，一次短 Toast。 |

| 桥返回 | 固定文案及处理 |
|---|---|
| -10 | 网络连接失败，请检查网络后重试。保留移动换票不重放、桌面退避与 429 停机。 |
| -11 | 登录已过期，请重新登录。启动探活确认过期先尝试刷新，刷新确认失效再降级。 |
| -12 | 登录状态刷新失败，请重新登录。与确认过期分别处理。 |
| -13 · 1000 / 104401 / 104400 | 归入过期和刷新路径，登录页只显示重新登录提示。 |
| -13 · 20277 / 20278 | 账号受限，请在 QQ 音乐官方客户端查看账号状态 |
| -13 · 20279 | 登录设备数量已达上限，请前往 QQ 音乐官方客户端管理设备 |
| -13 · 20450 | 账号已被封禁，请联系 QQ 音乐官方客服 |
| -13 · 104604 | 登录操作过于频繁，请稍后再试。停止自动重试，沿用 2001、429 停机口径。 |
| -13 · 20272 / 20274 | 账号绑定异常，请前往 QQ 音乐官方客户端处理 |
| -13 · 其他 | 登录未成功，请重试。地区限制保留专门停机。 |
| -14 | timeout / expired 提示二维码已过期，请刷新二维码。refused / rejected 提示扫码登录已被拒绝，可重新开始登录。取消保持普通取消态，未知 reason 回退通用失败。 |
| -15 | 已取消授权 / 已取消登录，仅保留页面状态，主动取消不弹错误。 |
| -16 | 登录出现异常，请稍后重试 |
| -17 | 登录组件暂不可用。OAuth 提示安装含完整组件的版本，扫码保持 Unavailable，不自动换驱动。 |

### 事件持久化与消费

- RB-2 的失效状态只存在进程内，普通退出和失效后的磁盘空态相同。本单让 `downgradeSession` 经 `vault.logout(expected.generation, expired = true)` 在同一事务内推进代次、撤销活动行并写入 PENDING。主动退出、新登录和损坏恢复创建无标记镜像。
- `FileVaultStore` 沿用 CRC、临时文件同步和原子替换。只给失效空态使用 v2 和单字节状态（1 待提示、2 已消费），要求无活动会话且无密文行。原 v1 镜像可直接读，活动会话、普通空态与高水位文件仍写 v1。旧版程序不识别 v2 失效空态，未做降版安装验证。
- 首屏就绪后由应用作用域在 IO 消费。进程内原子门防止重建及回前台重复处理，库锁内将 PENDING 原子切为 SHOWN。置起后未消费即杀进程，下次读盘仍有事件。消费写盘失败保留原镜像，下次冷启重试。SHOWN 保留设置页提示，不重播。再次登录后新一代可再次产生失效事件。
- 按读后即清方案，以成功提交消费事务作为交付点，随即切主线程调用 Toast.show()，页面重建不会取消应用作用域。持久化与 Android 实际绘制无法组成跨进程原子事务，若恰在消费提交到系统显示间强杀进程，用户可能看不到该次提示。合成测试验证消费边界，实际可见性留真机观察。-12 的临时失败提示不写入失效标记。

## 件二 · 服务端登出

1. `VaultAccountPort.logout(expected)` 先检查代次和账号。当前空代直接完成，已注销的旧代请求仍按原契约拒绝。活动会话经 `withSession(active)` 只借用一次，核对身份后用 `SessionCredentialCodec.toCredentialJson` 生成内存快照。解封、解析失败则跳过远端，借用字节仍由 vault 清零。
2. 立即执行 `vault.logout(expected.generation)`，沿用原代次推进、密文撤销和密钥清扫，再清昵称缓存、调用 `sessionCoordinator.onExplicitLogout`。本地提交失败不会发远端请求。
3. `AccountRuntime.assemble` 用已有的 `workerScope`、IO 调度器和可替换的 `LoginBridge` 装配 `serverLogout`，生产为 `RustLoginBridge`。后台单次调用，检查可用性，`withTimeoutOrNull(3_000L)` 配合 `runInterruptible`。桥业务失败以异常表示，网络、链接错误和超时均不阻塞或回滚本地。同步 JNI 若不响应线程中断，后台调用可能晚于 3 秒才返回。本地调用方不等待。快照不落盘、不日志、不重试，JVM 字符串仅在内存中短期持有。

## 件三 · 全量合成回归

### 环境恢复与核验口径

本机指定的独立工具链目录缺失，原 Gradle 缓存也不可用。仅在本单 scratch 恢复 Rust 官方 1.100.1 的 cargo、rustc、rust-std、clippy（四包 sha256 校验通过），复用已有离线 Cargo 依赖副本。独立 Kotlin 编译器 2.0.21、serialization / Compose 插件及锁定依赖补入 scratch，OpenJDK 21，JVM 17 目标。Android 类用 API 35 android-all，BuildConfig、通知资源 ID 和宿主单调时钟用 scratch 替身。没有在服务器运行 Gradle。

初次测试发现因 JRE 缺 jar 命令产生的 0 项结果，已作废。改用 Python zipfile 枚举测试类并拒绝空清单。首次实跑 data 219 项中 2 项、ui 254 项中 10 项因 host 无 Android 原生 SystemClock.elapsedRealtime 失败。补 JVM 单调时钟替身后 219 / 254 / 5 全过。追加消费写盘失败与设置页重载两项后全量重编，以下以最终 JUnitCore 监听器和命令行双重计数为准。

| 项目 | RB-5 | RB-6 | 变化 |
|---|---:|---:|---|
| Rust host | 27 | 27 | 30 轮全过 |
| `cargo clippy --offline --locked --all-targets -- -D warnings` | 0 警告 | 0 警告 | 持平 |
| JNI 导出 | 19/19 | 19/19 | 持平 |
| 真 .so 冒烟 | 2/2 | 2/2 | production、mock |
| BridgeChecksKt | 17 | 17 | 解密 6、登录 11 |
| 独立 kotlinc 编译 | 8/8 | 8/8 | domain、source-api、rust-bridge、data、source、playback、ui、app |
| `:data` JUnitCore | 207 | 220 | +13，零失败、零忽略 |
| `:ui` JUnitCore | 253 | 255 | +2，零失败、零忽略 |
| `:app` JUnitCore | 5 | 5 | +0，零失败、零忽略 |

编译仅出现既有的两处恒真警告（InkPlayOrb.kt:181 和 PlayerScreen.kt:368）。计数无减少。

### 新增测试逐项

- `BridgeQrGatewayTest`（+1） `mobileTerminalMessagesDistinguishRefusalBusinessAndRateLimit`
- `LoginIssueMappingTest`（+3） `bridgeCategoriesOnlyExposeFixedCopy`、`businessCodesUseDetailsOrDirectCodeAndIgnoreUpstreamText`、`qrFlowDistinguishesTimeoutRefusalCancellationAndUnknown`
- `OAuthLoginTest`（+1） `oauthBusinessDetailsSurviveStopAndCancelIsSilent`
- `SessionRefreshAndMigrationTest`（+8） `pendingMigrationNoticeSurvivesDeathAndIsConsumedOnlyOnce`、`noticePublishFailureKeepsPendingAndLaterGenerationCanNotifyAgain`、`healthySessionExplicitLogoutAndReloginSuppressOldNotices`、`expiredProbeAndFailedRefreshHaveDistinctStartupCopy`、`serverLogoutReceivesOneSnapshotAfterLocalRevocation`、`blockedOrFailedServerLogoutCannotDelayOrRollbackLocalLogout`、`unavailableBridgeOrUnreadableSnapshotStillRevokesLocally`、`emptyVaultLogoutSkipsServerAndKeepsEmptyGeneration`
- `QrLoginUiStateMapperTest`（+1） `specificCopyPreservesStoppedActionsAndDistinguishesRefusal`
- `SettingsUiControllerTest`（+1） `expiredNoticeRemainsVisibleAcrossSettingsReloads`

### JUnitCore 逐套件实跑

- `:data`（220） AccountCatalogTest × 6、AccountVaultTest × 5、BackgroundImageStoreTest × 5、BridgeQrGatewayTest × 9、CandidateVerifierTest × 3、DesktopQrGatewayTest × 10、ExternalJumpPolicyTest × 5、FileVaultStoreTest × 10、HistoryStoreTest × 9、HttpQrGatewayTest × 15、IdBoundaryTest × 4、LoginIssueMappingTest × 3、LoginMachineTest × 7、MusicuCatalogTest × 7、MusicuLyricsTest × 12、OAuthLoginTest × 9、PlaybackApiTest × 2、PositionStoreTest × 2、QqLoginReturnTest × 6、QrLoginMachineTest × 14、QrcDecoderTest × 14、QueueStoreTest × 6、SessionRefreshAndMigrationTest × 21、SettingsStoreTest × 6、ThemeConfigStoreTest × 5、VaultAccountPortTest × 8、WebViewPolicyTest × 12、WireTest × 5
- `:ui`（255） AstralThemeTest × 9、CatalogUiControllerTest × 8、CatalogUiStateMapperTest × 6、CustomBackgroundTest × 8、DegradationPolicyTest × 25、DockInsetsTest × 3、ElymsTokensTest × 4、HighRefreshPolicyTest × 9、HistoryTimeFormatterTest × 6、HistoryUiControllerTest × 13、HistoryUiStateMapperTest × 5、LyricsTimelineTest × 7、LyricsUiControllerTest × 13、ManualFrameBudgetSourceExceptionTest × 8、MiniPlayerBarUiStateTest × 7、PagesPresentationTest × 6、PlayerMotionSpecTest × 7、PlayerStagePresentationTest × 7、PlayerUiControllerTest × 14、PlayerUiStateMapperTest × 10、QrLoginCommandDispatcherTest × 15、QrLoginUiStateMapperTest × 10、QrPayloadDecoderTest × 4、QueueUiControllerTest × 13、QueueUiStateMapperTest × 7、SearchUiControllerTest × 7、SettingsHostRegressionTest × 1、SettingsUiControllerTest × 13、SettingsUiStateTest × 5、ThemeUiControllerTest × 5
- `:app`（5） LoginEntryTest × 5


### 真库、符号和冻结边界

- `cargo build --offline --locked` 产出 Linux host 库，`nm -D --defined-only` 提取 JNI 名称，与 android.yml 的排序清单逐字 diff 为空，解密 3、登录 16。
- JVM 生产库冒烟验证未出码 poll 和 5 类非法 logout 本地 -16、错误无输入回显及无旧立桩、全局槽取后即清、取消后出码 -15。另在 scratch 副本复用 RB-5 模拟传输，验证 ptlogin 出码、WaitingScan、WaitingConfirm、Confirmed、终态再 poll 拒绝，全程无桥内秘密字段泄出。两套均运行本单编译的 Kotlin 门面。未用现网账号。
- 复跑 android.yml 中 QQ/TIM 包可见性、VIEW 外跳限制及精确回程过滤器三段源码断言，均通过。FIX3 `USE_CUSTOM_QQ_RETURN=false`、OAuthBrowser、Navigation、HttpQrGateway 与工作流均未动，生产源码检索 HttpQrGateway 仅类声明。

## 件四、件五 · 真机清单及台账

[T21 第 1 项增补](../design-draft-2026-12-21/T21-DEVICE-CHECKLIST.md) 位于第 1 项末尾，保留原声明和条目。五类均为**未验、待银拾真机回填**。

1. 跨约三天刷新存活、登录和首次重登日期、冷启探活与临期播放浏览连续性。
2. 0.2.3 / 0.2.4 覆盖安装接管，降级时设置页常驻、冷启提示只出现一次。
3. 移动出码、同机深链、后台存活和重挂、整单 180 秒、取消无迟到提交。
4. ptlogin 备用驱动、缺桥时仅手动切换、旧单失效。
5. OAuth 桥换票及回原页观察，稳定复现异常并排除其他原因后再由协调者指导 FIX3 对照，无需用户改设置。

[OPEN-ISSUES](../design-draft-2026-12-21/OPEN-ISSUES.md) 第 1、50 项及末行已回写。FIX3 关闭兜底与旧网关退役仍待真机证据。本单无新增待裁决项。未改 RB-LOG，未动 main、未合 E7、未打 tag、未发 Release。0.3.0/code 7 收官回读见 RB-LOG。

## 改动文件清单

共 28 个文件。提交前核对文件类型、暂存差异、凭据及媒体格式，仅包含源代码、测试和 Markdown。

- `app/src/main/kotlin/my/elyms/music/ElymsApplication.kt`
- `app/src/main/kotlin/my/elyms/music/LoginActivity.kt`
- `app/src/main/kotlin/my/elyms/music/MainActivity.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/AccountRuntime.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/AccountVault.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/BridgeQrGateway.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/DesktopQrGateway.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/FileVaultStore.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/LoginExchange.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/LoginIssueMapping.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/LoginMachine.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/OAuthLogin.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/QrLoginMachine.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/SessionRefreshCoordinator.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/VaultAccountPort.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/BridgeQrGatewayTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/LoginIssueMappingTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/OAuthLoginTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/SessionRefreshAndMigrationTest.kt`
- `design-draft-2026-12-21/OPEN-ISSUES.md`
- `design-draft-2026-12-21/T21-DEVICE-CHECKLIST.md`
- `docs/rb6-report.md`
- `domain/src/main/kotlin/my/elyms/music/domain/LoginIssue.kt`
- `domain/src/main/kotlin/my/elyms/music/domain/QrLoginPort.kt`
- `rust-bridge/native/elyms-bridge/src/tests.rs`
- `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginUiState.kt`
- `ui/src/test/kotlin/my/elyms/music/ui/login/QrLoginUiStateMapperTest.kt`
- `ui/src/test/kotlin/my/elyms/music/ui/settings/SettingsUiControllerTest.kt`
