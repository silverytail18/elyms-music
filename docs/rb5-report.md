# RB-5 ptlogin 第二驱动与服务端登出

基线 `silverytail18/rb-codex-rb4 @ 2c6a04d`，目标分支 `silverytail18/rb-agy-rb5`。证据层级限于钉版源码（`qm-api-rs @ 0245f09`）、本机独立编译（Rust 1.100.1 / OpenJDK 21 / `kotlinc 2.0.21`）与本机合成测试（含 JVM ↔ 真 `.so` 联调冒烟）；未使用真实账号、未连接现网登录服务、未在本机运行 Gradle，真机验收待 REDMI K80。

## 接管说明

- **接管前进度（Codex 停工点）**：原单由 Codex 在 `2c6a04d` 基线上施工，因 5h 用量窗触顶停工，协调者导出未提交补丁 `/opt/orca-trial/rb5-wip.patch`（sha256 `052621693cb9a79c75c8e8a815fce6f935e645bab36ae9ead7b7f925337914a3`，12 个修改文件 + 新增 `DesktopQrGateway.kt`、`DesktopQrGatewayTest.kt`）。接管方（agy）核对摘要一致后 `git apply` 至本 worktree。Codex 停工前已完成件一 Rust ptlogin 出码/轮询与合成测试、件二 Kotlin `DesktopQrGateway`/`QrLoginMachine`/驱动切换与 `:ui` 最小接入、件三 `loginLogout` 实装与 BridgeChecks 更新，尚未完成全模块/全量复跑收口、CI 竞态查证与 `docs/rb5-report.md` 撰写提交。
- **逐项审计结论**：对照原简报三件、Phase 0 设计与钉版 `qm-api-rs @ 0245f09` 源码逐行审计全部 14 个变更文件，确认：
  - 件一 Rust 门面接入、秘密槽 `Zeroizing` 生命周期、取消 `-15` 防发布、错误映射与 6 项新增合成测试均完整准确，未动 `lib.rs` 解密三函数/`SESSIONS` 与 `Cargo.toml`/`Cargo.lock`；
  - 件二 Kotlin 轮询节奏与退避与上游 `PollInterval`/`error_backoff_secs` 毫秒级一致，单调时钟与 180s 上限守卫、代次丢弃及 `CandidateVerifier` 核验封存路径完整，10 项 `DesktopQrGatewayTest` 覆盖全部要求；
  - 件三独立查证钉版 `0245f09` 确认 `LoginApi::logout` 存在且带业务码校验，Codex 实装与安全拦截符合口径；
  - 本次审计未发现结构性缺陷或逻辑错误，代码实现无需返工修改；本方补完了全量独立复检（含 `:ui`/`:app` 全套件、独立 scratch 真 `.so` 联调冒烟、30 轮默认并行 `cargo test` 竞态复现 + 5 轮单线程对照）、`loginLogout` 宿主装配点说明与完整报告。
- **`:ui` 改动收口结论（保留）**：Codex 改动了 `QrLoginScreen.kt`、`QrLoginUiState.kt`、`QrLoginCommandDispatcher.kt`、`FakeQrLoginPort.kt`（生产代码共 +52 行）及 `QrLoginCommandDispatcherTest.kt`（+2 项测试）。逐项核查后判定**保留**：
  1. 属于扫码页既有形态下的**最小接入**（仅在 `QrLoginContent` 追加一枚切换 `OutlinedButton` 及 4 处驱动区分文案，未改布局骨架、未增页面/导航/ViewModel，量级与 RB-3 同机入口一致）；
  2. 所有新增参数均带默认值（`QrLoginSnapshot.driver = QrDriver.Mobile`、`QrLoginContent.onSwitch = null`），与既有调用方和 251 项基线 UI 测试完全向后兼容；
  3. 与 `:domain` 的 `QrDriver`/`QrLoginCommand.SwitchDriver`/`canSwitchDriver` 及 `:data` 的 `QrLoginMachine`/`AccountRuntime` 装配自洽闭环，使 `UNAVAILABLE` 不静默切换时用户确有显式切换入口，且 `CandidateConfirm`/`ChallengeStopped`/`Committed` 下禁用切换。

---

## ① Rust ptlogin 接线

对照钉版 `qm-api-rs @ 0245f09` 的 `src/auth.rs:371-675`（`DesktopQrChallenge`、`DesktopQrPoll`、`create_desktop_qr`、`poll_desktop_qr`），原 RB-1 立桩已转为实装，JNI 签名与 19 个导出符号保持不变。

### 门面字段映射

| JNI 入口 | 上游门面与字段 | 桥出口 JSON | 备注 |
|---|---|---|---|
| `loginDesktopQrCreate(attempt)` | `auth::create_desktop_qr(&client, now, cancellation)` → `DesktopQrChallenge { image, mime_type, qrsig, expires_at_ms }` | `{"imagePngBase64", "mime", "expiresAtMs"}` | 仅 3 字段；`qrsig` 与响应 Cookie 绝不出桥；同一 attempt 禁止重复出码或混用移动/桌面码 |
| `loginDesktopQrPoll(attempt)` | `auth::poll_desktop_qr(&client, &secret, now, cancellation)` → `DesktopQrPoll` | `{"status":"WaitingScan"}` / `{"status":"WaitingConfirm"}` / `{"status":"Expired"}` / `{"status":"Rejected"}` / `{"status":"Confirmed","session":<Credential>}` | `Confirmed` 内全链 `check_sig → authorize → code → exchange_oauth_code` 在库内完成；`session` 直接序列化库原生 `Credential`（保留 `str_musicid`/`encrypt_uin`/`login_type`/`expired_at` 等 wire 名） |

### 秘密槽、取消语义与错误映射

- **秘密槽结构**：复用 `AttemptState.qrsig: Option<Zeroizing<String>>`。`create_desktop_qr` 返回后在异步任务返回前即以 `Zeroizing::new(qr.qrsig)` 包裹，即使在飞被取消导致返回值丢弃也会自动清零。`poll_desktop_qr` 进入终态（`Expired`/`Rejected`/`Confirmed`）同锁清空 `state.qrsig = None`，不缓存会话、不向 `events` 队列写入门面 Cookie；`Confirmed` 凭据仅经该次 poll 返回值一次性交付，再次 poll 以 `-16`（`"尚未出码"`）拒绝。
- **取消语义**：`loginDesktopQrCreate`/`loginDesktopQrPoll` 共用 `attempt_task` 与槽内 `CancellationToken`、`AbortHandle`。`loginAttemptCancel` 置位令牌、清空 `events`/`mobile_qr`/`qrsig`、写入 `-15` 错误并中止在飞任务；任务返回后同锁重查槽号、代次与取消态，已取消或已销毁直接返回空串且不发布 `Confirmed`（`cancel` 留 `-15` 于槽错误，`destroy` 注销并清零）。
- **错误映射**：经 `desktop_error` 复用 `map_qm_error` 与 `-10..-17` 码段，统一固定脱敏文案 `"桌面扫码失败"`，不回显上游响应体或秘密片段；网络可重试类（`QmError::Network` 的 Timeout/Connect/Body/Other 及 HTTP 5xx）保留 `retryable = true` 供 Kotlin 退避，429/451/业务受限码由 `code` 透传供 Kotlin 停机分类，扫码流程错误保留 `-14`（`qr_flow`）。
- **边界冻结核验**：`src/lib.rs` 解密三函数与 `SESSIONS` 零改动；`Cargo.toml` 与 `Cargo.lock` 零改动；`nm -D` 导出 19/19 JNI 符号与 `.github/workflows/android.yml` 列表完全一致。

---

## ② Kotlin 第二驱动（`:domain` / `:data` / `:ui`）

### 轮询节奏与总时限复刻口径

对照钉版 `qm-api-rs @ 0245f09` 的 `src/modules/login_utils.rs:59-85, 205-213, 330-352`（`PollInterval::default()` 与 `error_backoff_secs`），在 `DesktopQrGateway.kt` 以纯函数 `desktopPollDelayMs(scanned, consecutiveErrors)` 复刻：

| 条件 | 间隔（ms） | 上游口径对照 |
|---|---:|---|
| 未扫码、无连续错误 | `1500` | `PollInterval::default().default = 1.5s` |
| 已扫待确认、无连续错误 | `750` | `scanned_interval() = default / 2.0 = 0.75s` |
| 第 1 次可重试网络错误 | `1500` | `error_backoff_secs(0) = 2^0 * 1.5s = 1.5s` |
| 第 2 次及以上连续可重试错误 | `3000` | `min(2^k * 1.5s, error_interval() = 3.0s)` |
| 任一次轮询成功 | 重置 `errors = 0` | `self.error_retries = 0` |

- **总时限与时钟**：`QrLoginMachine` 维持 `PollSpec.limitMs = 180_000L` 总时限。`DesktopQrGateway.create` 仅在出码时换算一次剩余寿命 `(image.expiresAtMs - nowEpochMs()).coerceIn(0L, 180_000L)`（钉版 `DESKTOP_QR_LIFETIME_MS = 120_000ms`），转为单调时钟 `deadlineMs = now() + remaining`，`QrLoginMachine` 取 `minOf(challenge.deadlineMs, run.deadline)` 并重设总定时器，与移动扫码共用整单生命期守卫。
- **取消与代次丢弃**：`qrCall` 在 IO 子协程挂起等待，取消时由 `QrLoginMachine.execute` 的 `finally` 调 `gateway.close`（`cancelAttempt` + `destroyAttempt`），停发后续 poll；在飞 poll 迟到返回时经 `ensureActive()` 及状态机 `valid(run)`（attempt 编号 + `vault.pointer().generation`）丢弃，不进入核验或封存。
- **结果映射与秘密隔离**：`WaitingScan` → 维持/回退 `waiting`、`WaitingConfirm` → `scanned`、`Expired` → `timeout`（`Expired`）、`Rejected` → `canceled`（`Cancelled`）、`Confirmed` → `exchanged`。429/451/2001/安全受限码经 `qrCall` 的 `checkLoginStop` 抛出 `AuthStopped` → `ChallengeStopped`。`Challenge`/`QrLoginSnapshot`/`QrEvent`/`LoginAttemptHandle`/`DesktopQrGateway` 均无 `qrsig` 字段；ptlogin 无同机深链，`launchUrl` 为 `null`。

### 驱动选择、切换定版与候选路径

- **默认与切换定版**：
  - 默认驱动固定为移动扫码（`QrDriver.Mobile` → `BridgeQrGateway`）；
  - ptlogin（`QrDriver.Desktop` → `DesktopQrGateway`）作为**用户可手动切换的备用驱动**，单一装配点位于 `AccountRuntime.assemble` 向 `QrLoginMachine` 注入 `desktopGateway = DesktopQrGateway(loginBridge, ioDispatcher, now, nowEpochMs)`；
  - 桥不可用（`UNAVAILABLE / -17`）时**绝不自动静默切换**：状态机停留在当前驱动的 `Unavailable` 态，页面明确提示可手动切换至备用 QQ 扫码（并提示两种方式均需登录组件），由用户显式点击发起 `QrLoginCommand.SwitchDriver(attemptId, target)`；
  - `QrLoginSnapshot.canSwitchDriver` 仅在 `Idle`/`Starting`/`ChallengeReady`/`Scanned`/`Expired`/`Cancelled`/`Interrupted`/`Unavailable` 开放，`Confirmed`/`Exchanging`/`CandidateVerify`/`CandidateConfirm`/`Committed`/`ChallengeStopped` 禁止切换；切换会先以 `Cancelled` 结束并释放旧尝试，再以新驱动起单，旧快照点击由 `attemptId` 与 `driver` 双重校验拒绝；
  - `HttpQrGateway` 留树不动，生产无引用，`HttpQrGatewayTest`（15 项）照常回归。
- **候选核验路径核对**：`DesktopQrGateway.exchange` 复用抽取后的 `qrCandidate(credential)`（`SessionCredentialCodec.fromCredentialJson` + 校验 `str_musicid == musicid` + `encodeStoredSession`），进入 `QrLoginMachine.redeem(run, null)`，与移动扫码执行**完全同一条** `CandidateVerifier.verifyOwnership`（`MusicuCandidateProbe` 双探针核验我喜欢与本人歌单）→ `CandidateConfirm` 展示昵称 → 显式 `ConfirmCandidate(attemptId, token)` → `verifyConfirmed` → `AccountVault.login`（`Channel.QR`）封存 → 清零候选字节。
- **UI 接入落点**：已随本单完成最小接入（`QrLoginScreen` / `QrLoginUiState` / `QrLoginCommandDispatcher` / `FakeQrLoginPort`），无待补 UI 清单。

---

## ③ `loginLogout` 查证与处理结论

- **钉版源码查证结论（支持）**：查证 `qm-api-rs @ 0245f09` 的 `src/modules/login.rs:452-481`，`LoginApi::logout(&self, credential: Option<&Credential>) -> Result<()>` 存在且语义完整：
  - 使用传入的 `credential`（否则取客户端当前凭据），向 `music.login.LoginServer` / `Logout` 发送 CGI 请求（`require_login = true`、`RetryClass::Write`）；
  - 严格检查 `reply.code != 0` 并返回 `QmError::Login { message: redact_payload(...), code: reply.code }`，不把传输 200 误判为业务登出成功；
  - 业务成功后调用 `self.base.context.invalidate_session(target.musicid).await` 失效该账号的 Android 临时 session。
- **桥与门面实装**：`Java_my_elyms_music_rustbridge_NativeLoginBindings_loginLogout` 立桩已转实装（`src/login.rs:1303-1339`）：
  - 入参 `credential_json` 经 `read_secret_jstring`（`Zeroizing`）读取，本地完成 JSON 解析、`validate_credential_for_check` 以及 `cred.musicid > 0 && cred.str_musicid() == cred.musicid.to_string()` 身份一致性校验，非法输入不发网即以 `-16` 写全局错误槽返回，绝不回显原始输入；
  - 构造无状态 `Platform::Android` 客户端在登录运行时单发调用 `client.login.logout(Some(&cred))`；成功返回 `0`，失败经 `map_qm_error` 映射到 `-10..-17`（固定文案 `"服务端登出失败"`、`retryable = false`）并写全局错误槽；
  - Kotlin 门面 `RustLoginBridge.logout(credentialJson)` 随之可用，原 `not_wired` 立桩测试已替换为实装断言。
- **宿主装配状态与接入点建议（本单未改动装配）**：
  - 核查 `AccountVault.logout`（`data/.../AccountVault.kt:175-187`）与 `VaultAccountPort.logout`（`data/.../VaultAccountPort.kt:146-159`）：现行登出路径**尚未调用** `LoginBridge.logout`，仍以本地 `vault.logout(expected.generation)` 单调推进代次并清理密钥、昵称缓存与 `sessionCoordinator.onExplicitLogout` 为唯一动作。
  - **后续接入建议**（遵循「本地代次销毁为主路径、服务端登出仅作增强」）：若后续需要启用服务端登出，建议在 `VaultAccountPort.logout(expected)` 内于 `vault.logout(expected.generation)` 之前，先通过 `vault.withSession(active)` 仅在内存中提取一次 `SessionCredentialCodec.toCredentialJson(session)` 快照（失败不阻塞）；**立即执行本地 `vault.logout(expected.generation)` 完成代次销毁**；随后在后台 IO 协程以短超时尽力调用 `loginBridge.logout(credJson)`，忽略 `.so` 不可用、网络/业务失败，严禁因远端登出失败阻塞或回滚本地登出，并避免将 `credJson` 写入日志或持久存储。

---

## ④ 自检结果、CI 竞态查证、改动文件与待裁决项

### 本机合成自检汇总

工具链：独立 Rust `1.100.1`（`/root/orca-scratch/qm-api-rs-audit-b2` + 缓存 sysroot/clippy）、OpenJDK 21、`kotlinc 2.0.21`（JVM 17 目标，复用本机缓存 jar、serialization/Compose 编译插件与替身），所有输出落在会话 scratch 目录，未运行 Gradle。

| 检查项 | 结果 | 说明 |
|---|---|---|
| `cargo clippy --offline --locked --all-targets -- -D warnings` | 通过（0 警告） | 无新增或既有警告 |
| `cargo test --offline --locked` | 27/27 通过 | 基线 21 + 新增 6（见下表） |
| `cargo build --offline --locked` + `nm -D --defined-only` | 19/19 精确匹配 | 解密 3 + 登录 16，与 `android.yml` 列表 `diff -u` 零差异 |
| JVM ↔ 真 `.so` 联调冒烟 | `mock` 与 `production` 均通过 | scratch 副本验 ptlogin 出码→`WaitingScan`→`WaitingConfirm`→`Confirmed` 全链及 `qrsig`/`cookie`/标记不出桥 + 终态后再 poll 返回 `-16`；生产 `.so` 验未出码 poll `-16`、5 类非法 `logout` 本地 `-16` 拦截且无 `not_wired`/输入回显、全局错误槽取后即清、取消后 create 返回 `-15` |
| `:rust-bridge` `BridgeChecksKt` | 17/17 通过 | 基线 15（解密 6 + 登录 9）+ 新增 2（`checkDesktopQrCreateAndPoll`、`checkServerLogout`）；原立桩测试收口为 `checkLoginBridgeErrorJsonCategoryMapping` |
| 全模块独立 `kotlinc` 编译 | 8/8 模块通过 | `:domain`、`:source-api`、`:rust-bridge`、`:data`、`:source`、`:playback`、`:ui`、`:app`（仅保留 `:ui` 既有 `InkPlayOrb.kt:181`、`PlayerScreen.kt:368` 两处恒真警告） |
| `:data` JUnitCore | 207/207 通过 | 基线 197 + 新增 10（`DesktopQrGatewayTest`） |
| `:ui` JUnitCore | 253/253 通过 | 基线 251 + 新增 2（`QrLoginCommandDispatcherTest`） |
| `:app` JUnitCore | 5/5 通过 | `LoginEntryTest` × 5 |

**Rust host 测试逐项（27 项）**

- 基线（21 项，其中原 `login_error_slot_clear_on_read_and_stubs_report_not_wired` 因无剩余立桩更名为 `login_error_slot_clear_on_read_and_uninitialized_calls_rejected`）：
  `login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup`、`login_check_expired_rejects_malformed_and_incomplete_credentials_via_jni`、`login_check_expired_with_mock_transport_returns_alive_expired_and_maps_errors`、`login_error_slot_clear_on_read_and_uninitialized_calls_rejected`、`login_event_queue_drain_and_credential_wire_names`、`login_pure_constructors_match_upstream_facade`、`login_refresh_rejects_malformed_and_incomplete_credentials_via_jni`、`login_refresh_with_mock_transport_succeeds_and_maps_errors`、`login_registry_and_decrypt_registry_do_not_interfere`、`mobile_cancel_drops_pending_future`、`mobile_create_and_run_publish_one_complete_credential`、`mobile_create_network_failure_is_scoped_and_redacted`、`mobile_inflight_cancel_and_destroy_reject_late_success`、`mobile_never_replays_a_dropped_exchange`、`mobile_run_maps_terminal_events_and_errors`、`oauth_exchange_preserves_wire_and_epoch_units`、`oauth_identity_conflict_business_and_typed_errors_stay_scoped`、`oauth_inflight_cancel_and_destroy_discard_late_credential`、`oauth_invalid_inputs_are_local_and_redacted`、`qm_error_status_mapping_covers_login_codes`、`synthetic_jni_round_trip`
- 新增（6 项）：
  `desktop_create_keeps_secret_until_destroy`、`desktop_poll_exchanges_and_delivers_native_credential_once`、`desktop_expired_and_rejected_consume_secret`、`desktop_cancel_discards_inflight_confirmation`、`desktop_errors_are_scoped_and_redacted`、`logout_checks_business_result_and_redacts_errors`

**BridgeChecks 逐项（17 项）**

- 解密 6 项：`checkFakeContract`、`checkRustBridgeMissingLibrary`、`checkRustBridgeStatusMappingAndZeroize`、`checkRustBridgeDestroyFailureRecovery`、`checkRustBridgeConcurrency`、`checkRustBlockTransformerFactory`
- 登录 11 项：基线 9 项（`checkLoginBridgeMissingLibrary`、`checkLoginBridgeStatusCodeMapping`、`checkLoginBridgeErrorJsonCategoryMapping`、`checkLoginBridgeAttemptLifecycleAndPureConstructors`、`checkLoginAndDecryptFaultDomainIsolation`、`checkOAuthExchange`、`checkMobileQrCreate`、`checkMobileQrRunStatus`、`checkMobileQrConcurrentDrainAndCancel`）+ 新增 2 项（`checkDesktopQrCreateAndPoll`、`checkServerLogout`）

**JUnit 逐套件计数**

| 模块 | 总数 | 套件明细 |
|---|---:|---|
| `:data` | 207 | `AccountCatalogTest` × 6、`AccountVaultTest` × 5、`BackgroundImageStoreTest` × 5、`BridgeQrGatewayTest` × 8、`CandidateVerifierTest` × 3、**`DesktopQrGatewayTest` × 10（新增）**、`ExternalJumpPolicyTest` × 5、`FileVaultStoreTest` × 10、`HistoryStoreTest` × 9、`HttpQrGatewayTest` × 15、`IdBoundaryTest` × 4、`LoginMachineTest` × 7、`MusicuCatalogTest` × 7、`MusicuLyricsTest` × 12、`OAuthLoginTest` × 8、`PlaybackApiTest` × 2、`PositionStoreTest` × 2、`QqLoginReturnTest` × 6、`QrLoginMachineTest` × 14、`QrcDecoderTest` × 14、`QueueStoreTest` × 6、`SessionRefreshAndMigrationTest` × 13、`SettingsStoreTest` × 6、`ThemeConfigStoreTest` × 5、`VaultAccountPortTest` × 8、`WebViewPolicyTest` × 12、`WireTest` × 5 |
| `:ui` | 253 | `AstralThemeTest` × 9、`CatalogUiControllerTest` × 8、`CatalogUiStateMapperTest` × 6、`CustomBackgroundTest` × 8、`DegradationPolicyTest` × 25、`DockInsetsTest` × 3、`ElymsTokensTest` × 4、`HighRefreshPolicyTest` × 9、`HistoryTimeFormatterTest` × 6、`HistoryUiControllerTest` × 13、`HistoryUiStateMapperTest` × 5、`LyricsTimelineTest` × 7、`LyricsUiControllerTest` × 13、`ManualFrameBudgetSourceExceptionTest` × 8、`MiniPlayerBarUiStateTest` × 7、`PagesPresentationTest` × 6、`PlayerMotionSpecTest` × 7、`PlayerStagePresentationTest` × 7、`PlayerUiControllerTest` × 14、`PlayerUiStateMapperTest` × 10、**`QrLoginCommandDispatcherTest` × 15（基线 13 + 新增 2）**、`QrLoginUiStateMapperTest` × 9、`QrPayloadDecoderTest` × 4、`QueueUiControllerTest` × 13、`QueueUiStateMapperTest` × 7、`SearchUiControllerTest` × 7、`SettingsHostRegressionTest` × 1、`SettingsUiControllerTest` × 12、`SettingsUiStateTest` × 5、`ThemeUiControllerTest` × 5 |
| `:app` | 5 | `LoginEntryTest` × 5 |

### 附带查证：Native Bridge CI（run 52167960196）并行竞态（只查证、未修改）

- **本机复现结果**：以默认并行模式连续运行 30 次 `cargo test --offline --locked`，失败 **1 / 30（3.3%）**（第 18 轮 `tests::login_pure_constructors_match_upstream_facade` 在 `src/tests.rs:319:69` 因读取到空串而 `serde_json::from_str` 报错 `EOF while parsing a value`）；单线程对照运行 `cargo test --offline --locked -- --test-threads=1` 5 次，**5 / 5（100%）全过**。
- **根因判断（确认进程级全局错误槽竞态）**：`src/login.rs:171` 的 `GLOBAL_LAST_ERROR` 为全进程共享单槽 `LazyLock<Mutex<Option<LoginErrorPayload>>>`；`cargo test` 默认多线程并行执行同一测试二进制内所有用例，而以下 **5 项测试**均无互斥串行守卫地向 `attempt_id = 0` 写入并立即读清/断言空槽：
  1. `login_refresh_rejects_malformed_and_incomplete_credentials_via_jni`（`src/tests.rs:523-559`，CI 受害者：第 534 行在读清后断言全局槽为空，若并发测试在两次 `login_last_error(0)` 之间写入即触发失败）；
  2. `login_check_expired_rejects_malformed_and_incomplete_credentials_via_jni`（`src/tests.rs:562-578`，同模式）；
  3. `login_pure_constructors_match_upstream_facade`（`src/tests.rs:300-355`，本次本机复现受害者：写入后被并行测试抢先 `take()` 致读空）；
  4. `login_error_slot_clear_on_read_and_uninitialized_calls_rejected`（`src/tests.rs:244-290`，写读 `login_logout` 全局错误）；
  5. `login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup`（`src/tests.rs:128-171`，第 161-168 行对非法 attempt 调 cancel 写全局错误并读清）。
- 遵照本单要求，**未修改**上述测试或产品代码，留待专单处理（例如测试侧对触及 `GLOBAL_LAST_ERROR` 的用例加共享测试互斥锁，或将 `GLOBAL_LAST_ERROR` 改为线程局部/CI 使用串行策略，视专单裁决）。

### 改动文件清单（15 个）

- `data/src/main/kotlin/my/elyms/music/data/account/AccountRuntime.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/BridgeQrGateway.kt`
- `data/src/main/kotlin/my/elyms/music/data/account/DesktopQrGateway.kt`（新增）
- `data/src/main/kotlin/my/elyms/music/data/account/QrLoginMachine.kt`
- `data/src/test/kotlin/my/elyms/music/data/account/DesktopQrGatewayTest.kt`（新增）
- `docs/rb5-report.md`（新增）
- `domain/src/main/kotlin/my/elyms/music/domain/QrLoginPort.kt`
- `rust-bridge/native/elyms-bridge/src/login.rs`
- `rust-bridge/native/elyms-bridge/src/tests.rs`
- `rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/BridgeChecks.kt`
- `ui/src/main/kotlin/my/elyms/music/ui/login/FakeQrLoginPort.kt`
- `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginCommandDispatcher.kt`
- `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginScreen.kt`
- `ui/src/main/kotlin/my/elyms/music/ui/login/QrLoginUiState.kt`
- `ui/src/test/kotlin/my/elyms/music/ui/login/QrLoginCommandDispatcherTest.kt`

### 残留风险与待裁决项

- **真机验收待办（REDMI K80）**：ptlogin 真实 `ptqrshow`/`ptqrlogin`/`check_sig`/`authorize`/`QQLogin` 全链、手机 QQ 扫码确认、从移动扫码切换至 ptlogin（及 `UNAVAILABLE` 下手动切换）以及 `loginLogout` 现网行为，均未在本机触网或真机验证，待合并至签收包后在 REDMI K80 实测。
- **既有基线约束延续**：`DesktopQrGateway` 与 `BridgeQrGateway` 沿用 `checkedQrImage` 仅接受 `image/png`（若上游 `ptqrshow` 未来改为返回 `image/jpeg` 需放宽）；RB-4 报告记录的 `android.yml` 外跳扫描命中 RB-3 `QrLoginScreen.kt:136` 的既定冲突未在本单触碰；上述 `GLOBAL_LAST_ERROR` 并行竞态待专单修复。
- **待裁决项**：① `loginLogout` 是否在后续单接入 `VaultAccountPort.logout` 作尽力远端登出增强；② `HttpQrGateway` 在移动扫码与 ptlogin 真机验收后的退役时点；③ Gradle 全量单测、依赖锁与 NDK 交叉编译入包待 GitHub Actions 复核。
