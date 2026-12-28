# RB-3 移动扫码换源与同机确认

基线 `impl/e8-design @ 609f3f6`，分支 `silverytail18/rb-codex-rb3`。证据覆盖钉版源码、本机独立编译和合成测试，未用真实账号、现网登录或真机。

## ① Rust 桥接与状态码

钉版 `get_mobile_qr` 只返回 PNG 字节，接口要求输出标准 Base64。桥直接引用上游已锁定的 `base64 0.22.1`，避免自写编解码。Cargo.toml 与 Cargo.lock 各增加一行依赖关系，没有新增包或变更版本。上游仍为 `0245f09`。

- `loginMobileQrCreate` 在登录运行时调用本 attempt 的 Android Client。成功留存完整 QR，返回 `qrcodeId / imagePngBase64 / mime`。失败返回空串，按 `map_qm_error` 写入本槽，移动扫码的错误消息统一固定文案，保留类别、码、原因和可重试标记。
- `loginMobileQrRun` 阻塞等待 `checking_mobile_qrcode_observed`，网络期间不占槽锁。Connected、Subscribed、Scanned、Exchanging 即时入队。CredentialsParsed 紧接 Exchanging，合并为后者。Failure 的业务码暂存。Refused、Expired、Exchanged 与失败统一在任务返回后发布，防止重复。钉版的 Exchanged 回调没有凭据，计时器超时也可能只有返回值。因此用最后一项 QRLoginResult 确认终态，只有 Done 且具备有效 Credential 时才发布一次 `exchanged`，直接序列化库结构，保留 `login_type` 等原名。
- 成功返回 0，拒绝、超时、流程失败、缺票或无终态返回 -14，网络 -10，凭据失效 -11，业务 -13，取消 -15，未出码、无效时限、任务异常等 -16，运行时不可用 -17。业务码由事件和取后即清的错误槽补充。未动解密三函数或 SESSIONS。
- 上游 `mqtt.rs` 的 CONNACK 迁移仅替换路径，WSS 主机与端口固定为 `mu.y.qq.com:443`，最多跟随 5 次。库把多种 MQTT 错误折叠为 Network(Other)，桥只给可识别的 I/O 断流放行重订，过滤 TLS、证书及协议拒绝。开始换票即移除槽内待扫码对象，写请求失败也不能再用同一码重跑。

## ② 取消与迟到结果

`mobile_task` 在槽锁内启动任务并登记 AbortHandle，锁外等待。进度回调和最终发布均按编号重查槽，在同一槽锁内校验代次和取消令牌。cancel 置位、清队列及 QR、中止任务，destroy 取空并注销槽。即使任务已在最后一次 poll 中准备返回成功，也只能在校验通过时发布。Kotlin 的阻塞出码和 run 使用当前执行协程的 IO 子任务，父协程可以在等待时取消，finally 先 cancel 后 destroy。旧尝试与新尝试按状态机 UUID 分离。

- Rust 的 `mobile_run` 接受事件源函数，生产传上游调用，测试只替换该 future。出码通过 MockApiTransport 与实际 JNI 完成。通道栅栏让最后一次 poll 停在换票中，分别 cancel、destroy 后再放行迟到回调与成功凭据，均返回 -15，队列为空。另一项用永久 Pending 的 future 验证任务确实被中止。
- Kotlin 假桥在 IO 线程阻塞到 cancel 后才返回成功，断言无探针调用、无落盘、无 Committed。另一项在抽出 exchanged 时抢先切换 vault 代次，旧尝试 Interrupted，保留新代。既有确认令牌、代次复查和提交事务内的 stillValid 条件不变。

## ③ 网关、状态机与候选路径

`RustLoginBridge` 已转发两函数，空串读 attempt 错误槽，非零状态转 LoginBridgeFailure。run 全程不持 Kotlin 槽锁，可并发抽干、取消。无编号的 LoginAttemptHandle 开放无参构造供跨模块替身使用，生产桥仍按自身注册表中的对象身份验权。成功 JSON 由 :data 使用现有 serialization 解析。

| 桥输入 | 网关与页面行为 |
|---|---|
| create | 解析并检查 MIME、Base64 和 PNG 文件头，临时字节清零，QrImage 带原始 Base64 和出码 ID，Challenge 带桥生成的 URL |
| connected / subscribed | 维持当前页面 |
| scanned | scanned → Scanned，保留本次期限 |
| exchanging | exchanging → Confirmed → Exchanging，停止允许断流重订 |
| exchanged | 等待 run 成功，exchange 按本次尝试一次性消费 credential，进入 CandidateVerify |
| refused / expired | canceled → Cancelled，timeout → Expired |
| failed | 业务限制、429、451 等进入 ChallengeStopped，过期进入 Expired，普通失败 Interrupted。仅换票前且桥明确标记可重试的断流转 IOException |
| 无桥 | 显式 UNAVAILABLE / -17 → Unavailable → “扫码登录不可用”，没有旧网关回退 |

生产 `AccountRuntime` 只装配 BridgeQrGateway。生产抽队间隔 250 ms，PollSpec 总时限默认值和上限从 120 s 改为 180 s。首次 poll 启动 run，抽到多条事件时按序消费，重订传剩余预算。原状态机从 Start 起算的定时器覆盖出码、连接、换票和候选确认，FIX2 重挂及 FIX3 最多两次 poll 重试保持原逻辑。

库内已换票，Kotlin 无原始扫码回执。内部 `exchange` 增加 attemptId，原 HTTP 请求可空。旧网关仍要求请求并比对回执账号。桥路径不伪造回执，使用 SessionCredentialCodec → encodeStoredSession → Candidate，沿同一个 CandidateVerifier 和 MusicuCandidateProbe 核对候选账号的“我喜欢”与本人歌单。展示核验昵称后必须显式确认同一 attempt 和 token，verifyConfirmed 再查归属，AccountVault.login 封存后才发布昵称和 Committed，最终清零候选字节。成功夹具包含合成刷新字段，按应用启动顺序先读访客状态，未改 RB-2 迁移规则。

## ④ 同机入口与失败反馈

`:domain` 为 QrLoginSnapshot 追加可空 launchUrl，仅 ChallengeReady 带出。`:data` 用出码 ID 调用 buildMobileQrLaunchUrl。钉版 auth.rs 校验标识符并仅设置 `qrcode_id` 查询参数，Kotlin 不另拼链接。`:ui` 的 QrLoginScreen 在二维码和倒计时下同时显示“用 QQ 音乐 App 打开确认”，小屏可滚动。点击时复核当前快照与期限，再用 ACTION_VIEW 限定 `com.tencent.qqmusic`。无处理应用或系统拒绝时页内提示检查安装或用另一台设备扫码，既不发取消命令也不重建会话。反馈只与当前页面和 attempt 绑定。未修改 :app 的 LoginActivity 或 OAuth 回程。

## ⑤ 本机证据、文件与待验项

### 合成检查

使用独立 Rust 1.100.1、OpenJDK 21 和 Kotlin 编译器 2.0.21（JVM 17 目标）。在 scratch 目录输出制品。Kotlin 依赖取本机缓存，用 serialization、Compose 编译插件和 Android API 替身编译，R、BuildConfig 使用临时常量，JVM 测试使用 SystemClock 替身。分模块编译了 :domain、:source-api、:rust-bridge、:data、:source、:playback、:ui、:app 的主源码。UI 编译有既有 InkPlayOrb、PlayerScreen 的恒真条件警告。

| 检查 | 结果 |
|---|---|
| `cargo clippy --offline --locked --all-targets -- -D warnings` | 0 警告 |
| `cargo test --offline --locked` | 基线 11，新增 6，17 项通过 |
| `cargo build --offline --locked`、`nm -D --defined-only` | JNI 19/19，解密 3、登录 16 |
| :rust-bridge BridgeChecksKt | 基线 11，新增 3，14 项通过 |
| :data JUnitCore | 基线全套 184，新增 8，192 项通过。RB-2 列出的 11 个套件合计 87 项，另有 97 项既有测试一并执行 |
| :ui、:app JUnitCore | UI 251 项，含同机入口与缺桥提示 2 项新增。app 的 LoginEntryTest 5 项通过 |

JVM 冒烟使用临时 Smoke.kt 和仅对测试进程生效的不可解析域名环境。生产 .so 验证纯构造对空格、&、= 的查询参数编码，出码不可达返回 NETWORK -10，未出码时 run 以 PROTOCOL -16 拒绝，取消后 run 返回 -15，错误取后即清且队列为空。为越过出码前置条件，另在 scratch 复制桥源码，仅替换出码返回为合成 QR，重编该副本，真实 run 在 MQTT 不可达时返回 -10，抽到 failed 再读为空。随后重新构建并复测生产 .so。没有改上游源码，任何二进制和临时脚本均未入库。

**Rust host 逐项**

- 基线 `login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup`
- 基线 `login_check_expired_rejects_malformed_and_incomplete_credentials_via_jni`
- 基线 `login_check_expired_with_mock_transport_returns_alive_expired_and_maps_errors`
- 基线 `login_error_slot_clear_on_read_and_stubs_report_not_wired`
- 基线 `login_event_queue_drain_and_credential_wire_names`
- 基线 `login_pure_constructors_match_upstream_facade`
- 基线 `login_refresh_rejects_malformed_and_incomplete_credentials_via_jni`
- 基线 `login_refresh_with_mock_transport_succeeds_and_maps_errors`
- 基线 `login_registry_and_decrypt_registry_do_not_interfere`
- 新增 `mobile_cancel_drops_pending_future`
- 新增 `mobile_create_and_run_publish_one_complete_credential`
- 新增 `mobile_create_network_failure_is_scoped_and_redacted`
- 新增 `mobile_inflight_cancel_and_destroy_reject_late_success`
- 新增 `mobile_never_replays_a_dropped_exchange`
- 新增 `mobile_run_maps_terminal_events_and_errors`
- 基线 `qm_error_status_mapping_covers_login_codes`
- 基线 `synthetic_jni_round_trip`

**BridgeChecks 逐项**

- 既有解密 6 项为 checkFakeContract、checkRustBridgeMissingLibrary、checkRustBridgeStatusMappingAndZeroize、checkRustBridgeDestroyFailureRecovery、checkRustBridgeConcurrency、checkRustBlockTransformerFactory。
- 既有登录 5 项为 checkLoginBridgeMissingLibrary、checkLoginBridgeStatusCodeMapping、checkLoginBridgeErrorJsonCategoryMappingAndStubs、checkLoginBridgeAttemptLifecycleAndPureConstructors、checkLoginAndDecryptFaultDomainIsolation。
- 新增 3 项为 checkMobileQrCreate、checkMobileQrRunStatus、checkMobileQrConcurrentDrainAndCancel。门面检查合成字段、Base64、状态码、并发抽干与取消。完整 JSON 解码由 :data 合成测试覆盖。

**JUnit 逐套件**

| 模块 | 分套件通过数 | 总数 |
|---|---|---:|
| :data | AccountCatalogTest × 6、AccountVaultTest × 5、BackgroundImageStoreTest × 5、BridgeQrGatewayTest × 8、CandidateVerifierTest × 3、ExternalJumpPolicyTest × 5、FileVaultStoreTest × 10、HistoryStoreTest × 9、HttpQrGatewayTest × 15、IdBoundaryTest × 4、LoginMachineTest × 7、MusicuCatalogTest × 7、MusicuLyricsTest × 12、OAuthLoginTest × 4、PlaybackApiTest × 2、PositionStoreTest × 2、QqLoginReturnTest × 5、QrLoginMachineTest × 14、QrcDecoderTest × 14、QueueStoreTest × 6、SessionRefreshAndMigrationTest × 13、SettingsStoreTest × 6、ThemeConfigStoreTest × 5、VaultAccountPortTest × 8、WebViewPolicyTest × 12、WireTest × 5 | 192 |
| :ui | AstralThemeTest × 9、CatalogUiControllerTest × 8、CatalogUiStateMapperTest × 6、CustomBackgroundTest × 8、DegradationPolicyTest × 25、DockInsetsTest × 3、ElymsTokensTest × 4、HighRefreshPolicyTest × 9、HistoryTimeFormatterTest × 6、HistoryUiControllerTest × 13、HistoryUiStateMapperTest × 5、LyricsTimelineTest × 7、LyricsUiControllerTest × 13、ManualFrameBudgetSourceExceptionTest × 8、MiniPlayerBarUiStateTest × 7、PagesPresentationTest × 6、PlayerMotionSpecTest × 7、PlayerStagePresentationTest × 7、PlayerUiControllerTest × 14、PlayerUiStateMapperTest × 10、QrLoginCommandDispatcherTest × 13、QrLoginUiStateMapperTest × 9、QrPayloadDecoderTest × 4、QueueUiControllerTest × 13、QueueUiStateMapperTest × 7、SearchUiControllerTest × 7、SettingsHostRegressionTest × 1、SettingsUiControllerTest × 12、SettingsUiStateTest × 5、ThemeUiControllerTest × 5 | 251 |
| :app | LoginEntryTest × 5 | 5 |

BridgeQrGatewayTest 的 8 项覆盖整批事件和候选确认后封存、在飞取消后迟到成功、抽队时切代、拒绝/过期/失败及业务限制、限次断流重订与换票不重放、不可重试网络错误、缺桥显式失败、错误图片和不完整凭据。QrLoginMachineTest 保留 14 项，HttpQrGatewayTest 保留 15 项并显式注入旧网关。

### 改动文件

- `data/src/main/kotlin/my/elyms/music/data/account/AccountRuntime.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/BridgeQrGateway.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/HttpQrGateway.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/QrLoginMachine.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/BridgeQrGatewayTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/HttpQrGatewayTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/OAuthLoginTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/QrLoginMachineTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/SessionRefreshAndMigrationTest.kt`
- `docs/rb3-report.md`
- `domain/src/main/kotlin/my/elyms/music/domain/QrLoginPort.kt`
- `rust-bridge/native/elyms-bridge/Cargo.lock`
- `rust-bridge/native/elyms-bridge/Cargo.toml`
- `rust-bridge/native/elyms-bridge/src/login.rs`
- `rust-bridge/native/elyms-bridge/src/tests.rs`
- `rust-bridge/src/main/kotlin/my/elyms/music/rustbridge/NativeLoginBindings.kt`
- `rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/BridgeChecks.kt`
- `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginCommandDispatcher.kt`
- `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginScreen.kt`
- `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginUiState.kt`
- `ui/src/test/kotlin/my/elyms/music/ui/login/QrLoginCommandDispatcherTest.kt`

### 风险与待裁决

- 钉版对部分 MQTT 异常只给出通用网络类，重试判别依赖钉版的 I/O 错误文案，升级时须复核。真实 socket 关闭时间、TLS、节点迁移、双设备扫码、同机 QQ 音乐接收 HTTPS Intent 及切后台返回、未安装应用时的页内提示都待 REDMI K80 验收。合成用例仅证明本地取消与发布边界。
- 桥的 Credential 不带昵称，运行时昵称取自已核验的归属探针，未另增昵称持久化。重启后若封存行缺少昵称，沿既有账号标识兜底。首次迁移遇缺少刷新字段的会话仍执行 RB-2 降级。
- HttpQrGateway 留树供回归，生产无引用。建议移动扫码真机验收后再决定旧网关退役时间。OAuth、桌面扫码与服务端登出的余下立桩未改。
- 本机未执行 Gradle。Gradle 全套单测、Android 依赖锁校验、NDK 交叉编译、APK 入包与签名链待拣入后由 GitHub Actions 复核。

## RB-3-fix

Android verify 运行 `52164601896` 的 VIEW 守卫误拦了同机扫码确认。保留 QQ/TIM 拉起和登录回调读入的原有检查，只在指定路径逐字匹配 QQ 音乐拉起。扫描时仅移除匹配的这一处，其余源码继续接受原有 VIEW 检查。

```python
qr_screen = Path("ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginScreen.kt")
qr_launch = 'Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.tencent.qqmusic")'
if qr_screen.read_text().count(qr_launch) != 1:
    raise SystemExit(f"::error file={qr_screen}::Expected one package-scoped QQ Music launch")

# 以下片段位于原有源码扫描循环内
if path == qr_screen:
    source = source.replace(qr_launch, "", 1)
```

从修改后的 `.github/workflows/android.yml` 提取该步的 Python 到仓库外临时脚本。正例在当前工作树运行，负例在工作树的 Kotlin / Java 源码临时副本中逐项运行，每次还原副本。副本基线与最终还原后均退出 0。未运行 Gradle。

| 用例 | 输入 | 退出码 | 结果 |
|---|---|---:|---|
| 正例 | 当前工作树，保留 RB-3 同机拉起 | 0 | 通过 |
| 负例 A | `QrLoginScreen.kt` 的包名改为 `com.example.other` | 1 | 精确匹配为 0 处 |
| 负例 B | `Navigation.kt` 增加裸 `Intent(Intent.ACTION_VIEW, Uri.parse(url))` | 1 | 扫描拦截 |
| 负例 C | `QrLoginScreen.kt` 重复同一条 QQ 音乐拉起 | 1 | 精确匹配为 2 处 |
| 负例 D | `QrLoginScreen.kt` 保留原拉起并增加裸 VIEW | 1 | 扫描拦截 |
| 负例 E | `QrLoginScreen.kt` 去掉 `setPackage` | 1 | 精确匹配为 0 处 |
| 负例 F | `Navigation.kt` 增加相同的 QQ 音乐拉起 | 1 | 扫描拦截 |
