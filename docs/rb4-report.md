# RB-4 OAuth 授权、回调与换票换源

基线 `silverytail18/rb-codex-rb3 @ 2ac0208`，工作分支 `silverytail18/rb-codex-rb4`。证据限于钉版源码、本机独立编译和合成测试。未使用真实账号，未连接登录服务，未在本机运行 Gradle。

## ① Rust 换票与错误映射

对照 `qm-api-rs@0245f09` 的 `src/auth.rs:16–182` 和 `src/modules/login.rs:58–97`。RB-1 第 13 项立桩已接入 `auth::exchange_oauth_code`。JNI 仍为 `loginOAuthExchange(attempt, code, cookieHeader, nowMs) -> String`。

| 字段 | 实际处理 |
|---|---|
| attempt | 在登录专用 Tokio 运行时使用该槽的 Android Client 和 CancellationToken 克隆，传入 Qq provider。桥不持久化 |
| code、cookie_header | 分别经 read_secret_jstring 放进 Zeroizing，门面借用到 future 结束。空白授权码、空白或仅有空值的 Cookie 均在发网前拒绝。库再校验长度、控制字符、Cookie 语法和重名 |
| gtk | 传 None。钉版只在调用方已经解析时添加 g_tk，移动授权未提供预解析值。桌面授权表单另有计算逻辑 |
| now_ms | Kotlin 注入 nowEpochMs，生产为 System.currentTimeMillis。负值拒绝，其余 jlong 原值转 u64。状态机 120 秒期限仍用 elapsedRealtime |
| credential | 直接序列化库 Credential，保留 str_musicid、encrypt_uin、login_type、expired_at 等原名。库校验正数账号与字符串身份一致、票据非空，QQ 的 login_type 设为 2 |
| cookieHeader、expiresAtMs | 库合并响应 Cookie 并重建账号相关字段。创建时间 ≥ 10¹² 视为毫秒，否则按秒换算，再加有效秒数 × 1000。原始时间或寿命不为正时用 now_ms + 86400000，expired_at 取整秒 |

原 mobile_task 复用为 attempt_task。槽锁内检查取消、登记中止句柄，锁外等待。返回时按编号重新查表，同一把槽锁下验代次与取消令牌后才序列化。cancel 写入取消错误并中止任务，destroy 注销并清槽，迟到结果只能回空串。取消不能收回服务端已消费的授权码，不自动重试。

有效槽内失败写入取后即清的错误槽，JNI 返回空串。门面错误走 map_qm_error，固定换票错误文案并关闭重试。下表负码表示类别，若另有业务或 HTTP 码，错误 JSON 的 code 和 Kotlin 空串分支的 statusCode 保留该具体值。

| 码与类别 | 来源 |
|---|---|
| -10 network | Network（取消除外）、Io、类型化 Http 429 或 ≥500 |
| -11 credential_expired | CredentialExpired、CredentialInvalid、CgiApi 的 1000、104401、104400 |
| -12 credential_refresh | CredentialRefresh |
| -13 login_business | Login、其余 CgiApi、RateLimited（2001） |
| -14 qr_flow | QrLogin，通用映射保留 |
| -15 cancelled | Network(Cancelled) 或本槽取消。销毁后无槽可读 |
| -16 protocol | 本地输入、任务异常、序列化、Protocol、ApiData（含冲突身份、缺票）、其他 Http、GlobalApi、SignatureRequired、解析及其他数据错误 |
| -17 unavailable | 登录运行时或客户端初始化失败。建槽前走全局错误，缺库或缺符号由 Kotlin 门面报告 |

特别核对了门面实际抛错。非 2xx 响应和非零全局或调用层业务码可直接被门面合并为 Protocol。合成响应内的 104401 因此是 -16，类型化 CredentialExpired 才是 -11。仅在库确实保留具体码时才能按 429、451 等停机分类，不能从固定文案反推原码。

## ② 授权 URL、契约与 CI 源码断言

LoginMachine 保留 SecureRandom 的 16 字节逐字节两位小写十六进制 nonce。begin 通过网关调用 buildOAuthAuthorizeUrl，库强制 32 位 hex，生成包含 which、display、scope、redirect_uri、state 的移动授权 URL。OAuthBrowser 仍经入口 A 检查 HTTPS 和九主机白名单。桥缺失直接报告 UNAVAILABLE / -17，登录页显示“QQ 授权登录不可用”，无 Kotlin 字面量回退。

每次 OAuthLogin 只读一次 oauthCallbackContractJson。urlPrefix 先经严格 HTTPS 解析，主机、原始路径与 host、path 一致且无查询。导航控制器和后台状态机共用该契约。主框架和子资源先宽拦候选，主框架 GET 必须来自已确认且与当前 WebView 一致的来源，严格匹配路径、唯一四键、loginType 和 surl。保留严格百分号解码、字面加号和常量时间 state 核对。未绑定契约的占位页阻断请求。

在 2ac0208 归档与当前树分别执行 android.yml 前四段原脚本。允许截图、QQ/TIM 可见性、精确回程过滤器均通过。外跳检查中的包名单及唯一限包启动正则均通过，随后全仓扫描在两棵树均命中 `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginScreen.kt:136` 的 QQ 音乐同机入口，退出 1。此项会挡住 verify，需单独裁决 RB-3 入口与工作流规则。OAuth 契约字段与源码断言没有结构冲突，保留精确的自定义回程过滤器、QQ/TIM 白名单及 Intent 结构。未改工作流或扫码页面。

## ③ Kotlin 装配与候选封存

- AccountRuntime 注入与扫码、刷新相同的 LoginBridge。begin 创建独立句柄。成功、失败、拒绝、超时和取消都由 LoginMachine.finish 唤醒确认等待并依次 cancel、destroy。Activity 在 IO 创建成功后即使切回主线程时已取消，也释放尚未交接的尝试。
- 基线 LoginWebView 只有 Cookie 接受策略、启动前清理和销毁清理，没有 getCookie 收割。保留 WebViewCleanupGate，用主线程 activeLogin 在清理前独占入口，避免并行授权页共用进程 Cookie。回调 B 经形状和 state 校验后在页面线程按 Gateway.STANDARD.url 读取一次 CookieManager 快照，只取换票目标可见的值。读取失败或缺失交桥按空串拒绝，不合并其他主机的 Cookie。
- IO 线程重新验证来源、state、attempt、期限和 vault 代次，一次性消费 code 与快照。exchangeOAuthCodeJson 成功后用 SessionCredentialCodec 解码并复查数字身份，encodeStoredSession 生成 Candidate。毫秒级创建时间按库阈值转为 Session 所需秒。expiresAtMs 用于拒绝已过期结果、限制本人确认等待并在确认时复查。长期刷新仍沿 RB-2 的 Session 时间字段，缺少创建时间时不把 24 小时兜底伪造为服务端时间。
- 返回的完整 cookieHeader 不回灌、不落盘，实名请求仍由 buildSessionCookie 从候选或封存会话构造。MusicuCandidateProbe 读取“我喜欢”和本人歌单，CandidateVerifier 核对归属后展示昵称。本人确认后复核证据，AccountVault.login 在原代次及期限条件下封存，随后才发布 Committed 和昵称。候选字节在 finally 清零。
- Requests.login(code) 与 exchangeLogin 留树。生产 OAuth 不再自组 QQLogin，旧 HttpQrGateway 仍引用 exchangeLogin 供回归，生产扫码使用 BridgeQrGateway。两条生产路径共用原扫码的停机分类。桌面扫码和服务端登出仍为立桩。

## ④ FIX3 非默认回程与退役建议

唯一开关为 `OAuthBrowser.kt` 的 `USE_CUSTOM_QQ_RETURN = false`。prepareQqLaunch 在用户确认、页面、时限和代次复查之后执行，默认保留完整目标字串，无待接收回程。改为 true 可恢复原改写及处理器排他检查，未删除 QqLoginReturn、QqReturnActivity 或 Manifest 声明。

| 环节 | 钉版与默认路径 | FIX3 开启时 |
|---|---|---|
| 去程 | wtloginmqq://ptlogin/qlogin 原样直拉，仅 QQ 或 TIM，保留网页给出的 schemacallback | 校验 p 指向的中间页，保留 p，改写为带单次随机标识的应用前缀 |
| 中间回程 | 库不负责 Android 跳转，也不会接管外部浏览器。只有原授权页继续导航才可能收口 | 精确匹配 my.elyms.music://ptlogin/jump，核对存活页面、页令牌、时限、代次、原参数和客户端补充项，单次重入原 WebView 的 A 点 |
| 最终回调 | host 为 y.qq.com，path 为 /portal/wx_redirect.html，loginType 为 1，surl 为 https://y.qq.com/，urlPrefix 为二者组成的 HTTPS 端点 | 同样必须走 B 点与状态机，外部 Intent 不能直接交 code |
| 换票 | 门面只收授权码、本次 Cookie、可选 gtk、时间及取消令牌 | 自定义 scheme 和中间页票据均不进入门面 |

**建议暂留关闭的兜底。** [FIX3 记录](e8-fix3-report.md) 表明网页可按 UA 选择浏览器前缀，K80 实际回传字段和 QQ 对应用前缀的接受度仍待验证。换源并未解决授权后被带到系统浏览器的可能性。若原样直拉稳定复现浏览器落点或原页超时，且已排除缺 Cookie、校验失败与服务端拒绝，再单独启用开关做同机对照，禁止自动二次拉起或重放换票。若 QQ/TIM 多版本均能回原页完成确认，且取消、过期、重建和切扫码均无串单，再提请裁决退役。届时需移除改写和 pendingReturn、处理器查询、回程 Activity 及其转接、Manifest 查询与过滤器，调整对应测试和 CI 断言，保留授权页独占和最终回调校验。

## ⑤ 合成证据、文件与待验项

### 本机检查

使用独立 Rust 1.100.1、OpenJDK 21、kotlinc 2.0.21（目标 JVM 17），临时目录输出。Kotlin 沿用 RB-3 缓存 jar、serialization 与 Compose 插件、Android API 替身、临时 R 和 BuildConfig 常量及 SystemClock 替身。分模块编译 :domain、:source-api、:rust-bridge、:data、:source、:playback、:ui、:app 主源码均通过，UI 保留 InkPlayOrb、PlayerScreen 两处既有恒真条件警告。

| 检查 | 本机结果 |
|---|---|
| `cargo clippy --offline --locked --all-targets -- -D warnings` | 0 警告 |
| `cargo test --offline --locked` | 基线 17，新增 4，21 项通过 |
| `cargo build --offline --locked`、`nm -D --defined-only` | 与 android.yml 列表按名称比对 19/19，解密 3、登录 16 |
| JVM ↔ 生产 host .so | 临时 Smoke.kt 经 RustLoginBridge 读取契约、构造移动授权 URL，空 code、空 Cookie、重复 Cookie 均返回 -16，无立桩标记或输入回显。检查本槽取后即清、第二槽与全局槽未污染，取消后换票返回 -15 |
| BridgeChecksKt | 基线 14，新增 1，15 项通过 |
| JUnitCore | :data 基线 192 → 197，:ui 251，:app 5，均通过。全套执行后分套件复跑核数 |

### Rust 逐项

- 基线 `login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup`
- 基线 `login_check_expired_rejects_malformed_and_incomplete_credentials_via_jni`
- 基线 `login_check_expired_with_mock_transport_returns_alive_expired_and_maps_errors`
- 基线 `login_error_slot_clear_on_read_and_stubs_report_not_wired`
- 基线 `login_event_queue_drain_and_credential_wire_names`
- 基线 `login_pure_constructors_match_upstream_facade`
- 基线 `login_refresh_rejects_malformed_and_incomplete_credentials_via_jni`
- 基线 `login_refresh_with_mock_transport_succeeds_and_maps_errors`
- 基线 `login_registry_and_decrypt_registry_do_not_interfere`
- 基线 `mobile_cancel_drops_pending_future`
- 基线 `mobile_create_and_run_publish_one_complete_credential`
- 基线 `mobile_create_network_failure_is_scoped_and_redacted`
- 基线 `mobile_inflight_cancel_and_destroy_reject_late_success`
- 基线 `mobile_never_replays_a_dropped_exchange`
- 基线 `mobile_run_maps_terminal_events_and_errors`
- 新增 `oauth_exchange_preserves_wire_and_epoch_units`
- 新增 `oauth_identity_conflict_business_and_typed_errors_stay_scoped`
- 新增 `oauth_inflight_cancel_and_destroy_discard_late_credential`
- 新增 `oauth_invalid_inputs_are_local_and_redacted`
- 基线 `qm_error_status_mapping_covers_login_codes`
- 基线 `synthetic_jni_round_trip`

新增用例用 MockApiTransport 替换槽内传输，实走 JNI 和库门面。覆盖非法输入零请求、QQLogin 请求字段与原生 Credential、秒与毫秒及 24 小时兜底、冲突身份与类型化错误。取消测试把传输停在响应前，确认请求令牌从未取消变为已取消，再放行合成成功响应，分别验证 cancel 与 destroy 后 JNI 均不返回凭据。

### BridgeChecks 逐项

- 基线解密 6 项为 checkFakeContract、checkRustBridgeMissingLibrary、checkRustBridgeStatusMappingAndZeroize、checkRustBridgeDestroyFailureRecovery、checkRustBridgeConcurrency、checkRustBlockTransformerFactory。
- 基线登录 8 项为 checkLoginBridgeMissingLibrary、checkLoginBridgeStatusCodeMapping、checkLoginBridgeErrorJsonCategoryMappingAndStubs、checkLoginBridgeAttemptLifecycleAndPureConstructors、checkLoginAndDecryptFaultDomainIsolation、checkMobileQrCreate、checkMobileQrRunStatus、checkMobileQrConcurrentDrainAndCancel。
- 新增换票 1 项为 checkOAuthExchange。

新增检查核对同一槽的四个实参、成功 JSON 直通、协议、凭据过期、业务、网络、取消及销毁后拒绝。

### JUnit 逐套件

| 模块 | 通过数 | 套件明细 |
|---|---:|---|
| :data | 197 | AccountCatalogTest × 6、AccountVaultTest × 5、BackgroundImageStoreTest × 5、BridgeQrGatewayTest × 8、CandidateVerifierTest × 3、ExternalJumpPolicyTest × 5、FileVaultStoreTest × 10、HistoryStoreTest × 9、HttpQrGatewayTest × 15、IdBoundaryTest × 4、LoginMachineTest × 7、MusicuCatalogTest × 7、MusicuLyricsTest × 12、OAuthLoginTest × 8、PlaybackApiTest × 2、PositionStoreTest × 2、QqLoginReturnTest × 6、QrLoginMachineTest × 14、QrcDecoderTest × 14、QueueStoreTest × 6、SessionRefreshAndMigrationTest × 13、SettingsStoreTest × 6、ThemeConfigStoreTest × 5、VaultAccountPortTest × 8、WebViewPolicyTest × 12、WireTest × 5 |
| :ui | 251 | AstralThemeTest × 9、CatalogUiControllerTest × 8、CatalogUiStateMapperTest × 6、CustomBackgroundTest × 8、DegradationPolicyTest × 25、DockInsetsTest × 3、ElymsTokensTest × 4、HighRefreshPolicyTest × 9、HistoryTimeFormatterTest × 6、HistoryUiControllerTest × 13、HistoryUiStateMapperTest × 5、LyricsTimelineTest × 7、LyricsUiControllerTest × 13、ManualFrameBudgetSourceExceptionTest × 8、MiniPlayerBarUiStateTest × 7、PagesPresentationTest × 6、PlayerMotionSpecTest × 7、PlayerStagePresentationTest × 7、PlayerUiControllerTest × 14、PlayerUiStateMapperTest × 10、QrLoginCommandDispatcherTest × 13、QrLoginUiStateMapperTest × 9、QrPayloadDecoderTest × 4、QueueUiControllerTest × 13、QueueUiStateMapperTest × 7、SearchUiControllerTest × 7、SettingsHostRegressionTest × 1、SettingsUiControllerTest × 12、SettingsUiStateTest × 5、ThemeUiControllerTest × 5 |
| :app | 5 | LoginEntryTest × 5 |

OAuthLoginTest 由 4 增至 8 项，保留显式确认后封存、取消确认、扫码抢代和失败/超时/限流。成功路径核对合成 code 与 Cookie、Unix 毫秒、两次归属探针、确认前零写入、封存字段与清理。新增身份冲突与过期、在飞取消后迟到成功、缺桥拒绝、替换契约并在错误 state 时禁止读 Cookie 及确认时过期。QqLoginReturnTest 由 5 增至 6 项，新测验证默认原样直拉且没有待接收回程。LoginMachineTest 保留 7 项，WebViewPolicyTest 保留 12 项，其余套件计数未变。

### 改动文件

- `app/src/main/kotlin/my/elyms/music/LoginActivity.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/AccountRuntime.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/BridgeQrGateway.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/LoginExchange.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/LoginMachine.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/LoginWebView.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/Navigation.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/OAuthBrowser.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/OAuthLogin.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/SessionCredentialCodec.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/ExternalJumpPolicyTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/LoginMachineTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/OAuthLoginTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/QqLoginReturnTest.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/WebViewPolicyTest.kt`
- `docs/rb4-report.md`
- `rust-bridge/native/elyms-bridge/src/login.rs`
- `rust-bridge/native/elyms-bridge/src/tests.rs`
- `rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/BridgeChecks.kt`

### 风险与待裁决

- GitHub Actions 的 Gradle 全套、依赖锁、NDK 交叉编译、APK 入包和签名链尚待验证。先处理第②节所列基线外跳断言冲突。
- REDMI K80 需验证实际授权页能否回原 WebView、换票目标能否看到非空且符合库语法的 Cookie、QQ/TIM 不同版本与浏览器落点、切后台、取消及扫码切代。只记录结果与失败阶段，不记录 URL、Cookie 或票据。FIX3 及旧 Kotlin 换票退役待复核。
- Cargo.toml、Cargo.lock、解密三函数、SESSIONS、工作流、版本号与指定冻结文档未改。没有提交二进制、真实凭据、签名材料或媒体。
