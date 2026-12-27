# RB-2 刷新接线与老会话接管实施报告（路线 B 登录层换源 · 第二单）

- 基线：`impl/e8-design @ fca22d9`（含 RB-1 merge `42f36f0`）
- 工作分支：`silverytail18/rb-agy-rb2`
- 设计依据：`design-draft-2026-12-21/RB-PHASE0-DESIGN.md`（§3.2 函数面、§3.4 驱动划分、§6 迁移映射）、`docs/rb1-report.md`（立桩清单 #14/#15）、`design-draft-2026-12-21/LOGIN-RESEARCH-2026-12-27.md` ④.3 刷新策略口径
- 验收范围声明：**本报告全部结论仅覆盖代码层与本机合成自检层（独立 `cargo` host / 独立 `kotlinc` + JUnit 4，未在本机运行 Gradle）；不宣称真机已通过，亦不自称闭环。** 全量 Gradle 单测、锁文件一致性与 CI 工作流复核留待协调者拣入后在 GitHub Actions 验证。

---

## ① 桥侧两函数接线做法、状态码/错误映射与 Rust Host 测试

### 1.1 `loginRefresh` 与 `loginCheckExpired` 真实接线（`rust-bridge/native/elyms-bridge/src/login.rs`）

- **`Java_my_elyms_music_rustbridge_NativeLoginBindings_loginRefresh(credentialJson)`**：
  1. 入参经 `read_secret_jstring` 读入 `Zeroizing<String>`，离开作用域自动清零。
  2. 先执行纯本地前置校验（`parse_credential_json` + `validate_credential_for_refresh`），非法 JSON 或关键字段缺失（`musicid`/`str_musicid`、`musickey`、`openid`、`refresh_token`、`refresh_key`，以及 `login_type == 1` 时缺 `unionid`）**不构造网络客户端、不发网**，直接返回空串并向全局错误槽（`attempt == 0`）写入脱敏协议错误（`-16`）。错误文案固定为字段名或 `"invalid credential json"`，严禁回显 serde 错误中的原始令牌片段。
  3. 通过前置校验后，在登录专用 `LOGIN_RUNTIME` 上按调用构造无状态 `Client::new(None, Some(Platform::Android))`（不共享、不持久化凭据），执行 `LoginApi::refresh_credential(Some(&cred))`；成功时校验返回凭据非空后按 `qqmusic_api::Credential` 原生 serde wire 形态序列化返回新 JSON；失败时经 `map_qm_error` 写入全局错误槽并返回空串。
- **`Java_my_elyms_music_rustbridge_NativeLoginBindings_loginCheckExpired(credentialJson)`**：
  1. 改用新增的 `boundary_status_mut` 将 `read_secret_jstring` 一并纳入 `catch_unwind` 与 JNI 异常清理边界内。
  2. 前置校验 `parse_credential_json` + `validate_credential_for_check`（要求有效 `musicid`/`str_musicid` 与非空 `musickey`），不满足即不发网返回 `-16` 并写全局错误槽。
  3. 构造无状态 `Client::new(None, Some(Platform::Android))` 执行 `LoginApi::check_expired(Some(&cred))`：存活返回 `0`（`LOGIN_OK`）、已过期返回 `1`（`LOGIN_CHECK_EXPIRED`）、失败按 `map_qm_error` 写全局错误槽并返回负状态码。
- **边界保持**：
  - `loginLogout` 本单保持 RB-1 立桩（返回 `-16` + `reason: "not_wired"`）。
  - `src/lib.rs`、`Cargo.toml`、`Cargo.lock`、解密三函数与 `SESSIONS` 注册表均**零改动**，登录/解密双注册表与状态码段隔离不变。
  - `cargo build --offline --locked` + `nm -D --defined-only libelyms_bridge.so` 核验全部 **19 个** JNI 导出符号完好无损。

### 1.2 状态码与错误映射口径（沿用 RB-1 已定 `-10..-17` 段）

| 上游 `QmError` / 场景 | 状态码 | 错误槽 `category` | 脱敏与可重试语义 |
|---|---|---|---|
| 空串 / 非法 JSON / 关键字段缺失 | `-16` (`STATUS_PROTOCOL`) | `"protocol"` | 固定文案（不含原始输入值），`retryable: false` |
| `QmError::CredentialExpired` / `CredentialInvalid` / CGI `1000`/`104401`/`104400` | `-11` (`STATUS_CREDENTIAL_EXPIRED`) | `"credential_expired"` | 库内脱敏文案，触发 Kotlin 侧降级 |
| `QmError::CredentialRefresh`（如 `LoginServer.Login` 业务码 `20277` 等） | `-12` (`STATUS_CREDENTIAL_REFRESH`) | `"credential_refresh"` | 库内 `validate_result` 已脱敏，不回传原始响应体 |
| `QmError::Network` / `QmError::Io` / HTTP `429`/`5xx` | `-10` (`STATUS_NETWORK`) | `"network"` | 仅回传状态或脱敏网络错误，`retryable` 随错误类型 |
| `QmError::CgiApi`（非 `1000`/`104401`/`104400`，如 `check_expired` 收到 `10007`） | `-13` (`STATUS_LOGIN_BUSINESS`) | `"login_business"` | 携带业务码，不误判为过期 |
| 运行时 / `Client` 初始化失败 | `-17` (`STATUS_UNAVAILABLE`) | `"unavailable"` | 降级为桥不可用 |

### 1.3 Rust Host 测试清单与计数

- 命令：`cargo clippy --offline --locked --all-targets -- -D warnings`（**0 警告**）+ `cargo test --offline --locked -- --nocapture`（**11 passed, 0 failed** = 原有 7 项无回归 + 新增 4 项）。
- 采用形态：不发外网；既通过真实 JNI 入口验证非法 JSON / 敏感串不回显 / 关键字段缺失拦截，又在 `#[cfg(test)]` 中直接实现 `qqmusic_api::ApiTransport` 本地桩（`MockApiTransport`，含 `Platform::Android` 的 `music.getSession.session.GetSession` 握手应答），端到端验证 `LoginApi::refresh_credential` 与 `LoginApi::check_expired` 全链路（零额外 crate 依赖，无需改 `Cargo.toml`/`Cargo.lock`）。

| 分类 | 测试名 | 覆盖内容 |
|---|---|---|
| 原有回归（7 项） | `synthetic_jni_round_trip`、`login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup`、`login_event_queue_drain_and_credential_wire_names`、`login_error_slot_clear_on_read_and_stubs_report_not_wired`（同步收口为检验余下 6 处立桩含 `loginLogout`）、`login_pure_constructors_match_upstream_facade`、`login_registry_and_decrypt_registry_do_not_interfere`、`qm_error_status_mapping_covers_login_codes` | 解密往返、attempt 生命周期、事件队列、余下立桩、纯构造三件、双注册表隔离、错误映射 |
| 新增 #1 | `login_refresh_rejects_malformed_and_incomplete_credentials_via_jni` | JNI 入口拦截空串/非法 JSON（断言密文不回显）、缺 `musickey`/`openid`/`refresh_token`/`refresh_key` 及微信缺 `unionid`，写全局错误槽且取后即清 |
| 新增 #2 | `login_check_expired_rejects_malformed_and_incomplete_credentials_via_jni` | JNI 入口拦截非法 JSON、零 `musicid`、缺 `musickey`，返回 `-16` 并清错误槽 |
| 新增 #3 | `login_refresh_with_mock_transport_succeeds_and_maps_errors` | 本地 `MockApiTransport`：核对请求含 `loginMode=2`/`tmeLoginType=2`/`expired_in=expired_at` 并返回新 `Credential` JSON；覆盖 `1000/104401/104400 -> -11`、`20277 -> -12`、网络超时 `-> -10` 且不泄原始响应体 |
| 新增 #4 | `login_check_expired_with_mock_transport_returns_alive_expired_and_maps_errors` | 本地 `MockApiTransport`：覆盖 `0 -> 0`（存活）、`1000/104401/104400 -> 1`（过期）、未知业务码 `10007 -> -13`（不误判过期）、连接失败 `-> -10` |

- 另完成本机 JVM ↔ 真实 `libelyms_bridge.so` JNI 联调冒烟（scratch 临时脚本 `Rb2JniSmokeKt`，不入库）：确认 `RustLoginBridge` 调 `loginRefresh`/`loginCheckExpired` 已走真实校验路径（不再返回 `not_wired`），`loginLogout` 仍返回 `not_wired`。

---

## ② Session↔Credential 互转层落点与字段映射核对

- **落点**：`data/src/main/kotlin/my/elyms/music/data/account/SessionCredentialCodec.kt`（`:data` 账号层内部对象，仅依赖 `Wire.kt` 的 `Session` 与 `kotlinx.serialization.json`；`:data` 在 `data/build.gradle.kts` 新增 `implementation(project(":rust-bridge"))`，无环依赖且 `:rust-bridge` 不引入 `:data` 锁文件之外的新外部传递依赖）。
- **逐项字段映射核对（对齐 RB-PHASE0-DESIGN §6 与 `qqmusic_api::models::request::Credential`）**：

| `Wire.kt` `Session` 字段 | `Credential` wire 字段（canonical / alias） | 互转规则 |
|---|---|---|
| `musicid: Long` | `musicid: i64` | 直通；解码要求 `> 0`，刷新合并强校验 `musicid == fallback.musicid` |
| `musickey: String` | `musickey: String` | 直通；解码要求非空，绝不回填旧 `musickey` |
| `str_musicid: String?` | `str_musicid: String` | 直通；编码缺省回填 `musicid.toString()` |
| `encryptUin: String?` | `encrypt_uin`（alias `encryptUin`） | 编码输出 canonical `encrypt_uin`；解码双名兼容 |
| `refresh_key: String?` | `refresh_key: String` | 直通；刷新响应省略未变更项时允许从 `fallback` 回填 |
| `refresh_token: String?` | `refresh_token: String` | 直通；同上 |
| `access_token: String?` | `access_token: String` | 直通；同上 |
| `openid: String?` | `openid: String` | 直通；同上 |
| `musickeyCreateTime: Long?` | `musickey_create_time`（alias `musickeyCreateTime`） | 编码输出 `musickey_create_time`（缺省 0）；解码双名兼容 |
| `keyExpiresIn: Long?` | `key_expires_in`（alias `keyExpiresIn`） | 编码输出 `key_expires_in`（缺省 0）；解码若缺失但 `expired_at > musickey_create_time` 则反推差值 |
| `loginType: Int?` | `login_type`（alias `loginType`） | 编码输出 `login_type`（缺省 0）；解码双名兼容 |
| —（秒级重算） | `expired_at: i64` | `computeExpiredAtSeconds(musickeyCreateTime, keyExpiresIn)`：两者皆正时溢出保护相加（秒），否则置 `0` |
| `nickname`（`StoredSession` 外层） | — | **不进入互转**；刷新回写沿用 `encodeStoredSession(newSession, latestStored.nickname)` 保留外层昵称 |

---

## ③ 三处触发点挂点、被动重试口径与既有 Vault 语义沿用

核心协调器：`data/src/main/kotlin/my/elyms/music/data/account/SessionRefreshCoordinator.kt`，由 `AccountRuntime` 装配并暴露只读状态流 `AccountRuntime.sessionStatus: StateFlow<AccountSessionStatus>`。

### 3.1 三处触发点实际挂点

1. **启动/恢复探活** — 挂点：`VaultAccountPort.current()` 入口调用 `sessionCoordinator.ensureRecoveredOnStartup()`（由 `ElymsApplication.synchronizeAccount()` 及外部恢复路径驱动）。
   - 每个运行时实例对恢复出来的活跃代次仅探活一次（`probedGeneration` 守卫 + `recoveryLock` 串行，避免重复 `current()` 反复发网）；
   - 先调 `loginBridge.checkExpired(credJson)`：存活直接标记 `Active` 返回；已过期走一次 `runVaultRefresh(..., remainingMs = 0L)`；仅刷新回 `CREDENTIAL_EXPIRED (-11)` 才降级；网络/不可用类错误保留会话、记录 `TransientFailure` 并不打探活完成标记以便下次重试。
   - 特别保护：若 `!loginBridge.isAvailable`（例如无 `.so` 的纯 JVM 调试环境或原生库加载失败），立即记录 `TransientFailure(UNAVAILABLE, -17)` 并**保留原会话、不触发迁移降级清库**。
2. **到期前主动刷新** — 挂点：`AuthorizedPost.send(body)` 在借用会话注入鉴权前调用 `sessionCoordinator.refreshIfExpiringSoon(scope)`。
   - 覆盖所有实名业务请求（`AccountCatalog` 歌单/我喜欢/详情、`MusicuLyrics` 歌词、`PlaybackApi` 详情/取址）；
   - 通过 `SessionCredentialCodec.remainingMs(session, nowEpochMs())` 计算剩余毫秒数；仅当进入 `AccountVault.refresh()` 既有 `< 300_000ms` 窗口时触发刷新；`>= 300_000ms` 或寿命未知直接返回 `NotDue` 不发网；若触发并回 `-11` 则直接降级并抛出 `CatalogFailure(ResultKind.Expired)` 阻止携带死票发送业务请求。
3. **业务报错被动刷新** — 挂点：`AuthorizedPost.send(body)` 收到 HTTP 200 后由 `extractBusinessExpiredCode(response.body)` 检查 `code` / `req_0.code` / `req_0.data.code` 是否命中 `{1000, 104401, 104400}`。
   - 命中时调用 `sessionCoordinator.refreshOnBusinessExpired(scope, failedRevision = usedActive.revision)`：
     - 若同代在途期间已被并发请求推进到 `active.revision > failedRevision`，直接复用最新 revision 而不再二次发网；
     - 否则触发一次单飞刷新；
     - 刷新成功（`Rotated`）后以最新落存凭据**严格仅重试原调用一次**；重试若再失败（无论再回 `1000` 还是其他业务/HTTP 错误）直接按原错误口径回传，**绝不二次刷新、绝不无限重试**；
     - 刷新回 `-11` 则降级并抛 `CatalogFailure(ResultKind.Expired)`；网络类临时失败保留会话、记录 `TransientFailure` 并按原响应口径回传，不吞错误。

### 3.2 沿用 `AccountVault.refresh()` 既有语义（零另造）

- **消除零调用**：所有主动/被动/恢复/迁移刷新全部统一收口到 `SessionRefreshCoordinator.runVaultRefresh`，直接调用 `AccountVault.refresh(expected, remainingMs, renew)`。
- **单飞（`flights`/`FutureTask`）**：直接复用 `AccountVault.flights`，同一 `expected: Active` 的并发刷新仅一个线程执行 `renew`，其余线程等待同一 `FutureTask` 并共享结果或解包同一 `ExecutionException` 异常分类。
- **供应商锁外执行 & 落盘成功才轮换**：`renewFromLatestStored` 运行于 `AccountVault.refresh` 锁外，不阻塞 `logout` 抢占；落盘在 `synchronized(store)` 内原子推进 `revision + 1` 并整表替换 `rows` 为新密文行，落盘失败不推进代次/版本。
- **刷新前重读最新落存**：`renewFromLatestStored` 执行前经 `vault.pointer()` 校验当前指针仍为 `expected`，再经 `vault.withSession(expected)` 现解当前最新落存行（用完 `finally` 清零明文字节），绝不拿内存旧快照发起刷新。
- **字节清零**：`withSession` 解出的旧会话字节与 `renew` 返回的新会话字节均由 `AccountVault` 既有 `finally { bytes.fill(0) }` 清零，旧密文行从 `VaultImage.rows` 移除且旧指针不可再借用。

---

## ④ 老会话一次性接管迁移标记落点与降级三类实现

- **一次性标记落点**：
  - 抽象 `MigrationMarkerStore`（位于 `SessionRefreshCoordinator.kt`），不改动 `FileVaultStore` 的 `VERSION = 1` 二进制格式，零兼容破坏、不存任何凭据或账号标识。
  - 生产实现 `FileMigrationMarkerStore(vaultDirectory)`：在 `filesDir.resolve("account")` 下与 `vault.bin` 同级写入 `rb2-session-migration.done`（内容仅固定 ASCII `"v1\n"`，临时文件 `rb2-session-migration.tmp` fsync 后原子替换）。
  - 测试实现 `MemoryMigrationMarkerStore`（供 `AccountRuntime.assemble` 内存单测注入）。
  - 执行时机：`SessionRefreshCoordinator.ensureRecoveredOnStartup()` 首次运行且 `!migrationMarker.isCompleted()` 时执行；无双写期；迁移成功保留或命中降级三类后立即打标，后续永不重复运行；若探活/刷新遇网络类临时失败，**不降级、不打标**，保留会话待下次启动重试。
- **降级三类实现（任一命中即降级）**：
  1. `SessionDowngradeReason.WECHAT_UNSUPPORTED`：`stored.session.loginType == 1`（微信型、老 11 字段 `StoredSession` 缺 `unionid`），不发网直接降级并打标。
  2. `SessionDowngradeReason.MISSING_REQUIRED_FIELDS`：`openid` / `refresh_token` / `refresh_key` 任一为空或空白，不发网直接降级并打标。
  3. `SessionDowngradeReason.CREDENTIAL_EXPIRED`：经互转调用 `checkExpired` 返回过期（或 `-11`），接管刷新返回 `-11` (`LoginBridgeError.CREDENTIAL_EXPIRED`) 时降级并打标。
- **降级动作与 UI/状态呈现**：
  - `downgradeSession(vault, expected, reason)`：在 `stateLock` 下对 `expected.generation` 幂等标记失效，调用 `vault.logout(expected.generation)`（带精确代次校验，绝不误伤更新代次）销毁失效密文与密钥，防止冷启复活或假装在线；
  - 将 `AccountRuntime.sessionStatus` 置为 `AccountSessionStatus.Expired(scope, reason, "登录已过期，请重新登录")`；
  - `AccountPort` 新增默认方法 `fun sessionExpiredNotice(): String? = null`（源码向后兼容全部既有替身）；`VaultAccountPort.current()` 返回 `null`、`sessionExpiredNotice()` 返回 `"登录已过期，请重新登录"`；
  - `ElymsApplication` 转发 `sessionExpiredNotice()` 并监听 `runtime.sessionStatus`，收到 `Expired` 时触发 `refresh()` 立即退出失效代次切回访客态；`SettingsUiController.load()` 在映射为 `LoggedOut` 时将 `accountPort.sessionExpiredNotice()` 呈现于账号区 `accountErrorMessage`（UI 实显「登录已过期，请重新登录」），新登录提交后自动清除。

---

## ⑤ 合成测试清单与计数（本机独立编译实跑，零 Gradle）

### 5.1 `:data` RB-2 新增合成单测（`SessionRefreshAndMigrationTest`，共 **13 项**，5 连压测全部通过）

| 必交类别 | 测试方法名 | 核验要点 |
|---|---|---|
| 互转层（1 项） | `sessionCredentialCodecRoundTripsAllElevenFieldsComputesExpiredAtAndExcludesNickname` | 11 字段全量往返、`expired_at` 秒级重算、排除 `nickname` |
| 类 1：刷新成功轮换（2 项） | `refreshSuccessRotatesVaultRevisionPersistsNewSessionAndZeroesOldBytes`、`refreshRereadsLatestVaultRowInsteadOfStaleSnapshot` | 新会话落盘、`revision` 推进、旧行移除与旧明文字节清零、外层昵称保留、刷新前重读最新 `rev=2` 行 |
| 类 2：刷新回过期降级与网络区分（2 项） | `refreshReturningCredentialExpiredDowngradesSessionAndExposesUserMessage`、`refreshNetworkFailureRetainsSessionAndDistinguishesFromExpiredDowngrade` | `-11` 标记失效且状态/文案为「登录已过期，请重新登录」且 `current()==null`；`-10` 网络失败保留会话且 `TransientFailure(NETWORK)` 可断言、恢复后可成功轮换 |
| 类 3：并发刷新单飞（1 项） | `concurrentRefreshExecutesSingleFlightExactlyOnceWithDeterministicLatches` | 8 线程经 `allReady` + `startGate` + `allReadRev1` + `enteredBridge`/`releaseBridge` 确定性栅栏同步（零 `sleep`），断言 `bridge.refreshCalls == 1` 且 8 线程均获 `revision == 2` |
| 类 4：迁移保留与三类降级（4 项） | `legacyMigrationRetainsValidQqSessionAndRunsOnlyOnce`、`legacyMigrationDowngradesWechatLoginTypeOne`、`legacyMigrationDowngradesWhenRequiredRefreshFieldsMissing`、`legacyMigrationDowngradesWhenTakeoverRefreshReturnsCredentialExpired` | 正常 QQ 老会话保留 + `FileMigrationMarkerStore` 落盘且仅跑一次；降级①（`loginType=1`）、降级②（`openid`/`refresh_token`/`refresh_key` 分别为空）、降级③（刷新回 `-11`）逐项验证 |
| 触发点 1/2/3 端到端（3 项） | `startupRecoveryRefreshesWhenCheckExpiredReturnsTrue`、`proactiveRefreshTriggersOnlyInside300sWindowBeforeAuthorizedPost`、`reactiveRefreshRetriesOnceOnBusinessExpiredCodesAndNeverInfiniteLoops` | 启动探活过期即刷新；主动刷新 `<300s` 触发 / `>=300s` 不触发；被动刷新覆盖 `1000`/`104401`/`104400` 一次重试成功、重试再败绝不无限重试、刷新回 `-11` 直接降级 |

### 5.2 本机全量合成自检汇总（均未调用 Gradle）

| 套件 | 执行方式 | 结果与计数 |
|---|---|---|
| Rust Host (`elyms-bridge`) | `cargo clippy --offline --locked --all-targets -- -D warnings` + `cargo test --offline --locked` | **0 警告**；**11 passed, 0 failed**（原有 7 + 新增 4） |
| 动态符号校验 | `cargo build --offline --locked` + `nm -D` | **19/19** JNI 导出符号（3 解密 + 16 登录） |
| `:rust-bridge` JVM 检查 | 独立 `kotlinc 2.0.21` + `BridgeChecksKt` | **11 checks passed**（6 decrypt + 5 login） |
| JVM ↔ `.so` JNI 联调冒烟 | `Rb2JniSmokeKt`（scratch 临时脚本，`-Djava.library.path`） | **PASSED**（两函数已接线、`loginLogout` 仍立桩） |
| `:data` JUnit 4 套件 | 独立 `kotlinc 2.0.21`（含 serialization 插件）+ `JUnitCore` | **OK (87 tests)**（含 `SessionRefreshAndMigrationTest` 13 项及既有 `AccountVaultTest`、`VaultAccountPortTest`、`FileVaultStoreTest`、`LoginMachineTest`、`OAuthLoginTest`、`QrLoginMachineTest`、`CandidateVerifierTest`、`WireTest`、`AccountCatalogTest`、`MusicuLyricsTest`）；RB-2 单测 5 连压测 **5/5 × 13 passed** |
| `:ui` 设置控制器单测 | 独立 `kotlinc 2.0.21` + `SettingsUiControllerTest` | **OK (12 tests)** |
| 全模块独立编译校验 | 独立 `kotlinc 2.0.21`（含 Compose 插件）编译 `:domain`、`:source-api`、`:rust-bridge`、`:data`、`:source`、`:playback`、`:ui`、`:app` | 全部主源码编译通过 |

---

## ⑥ 改动文件清单

| 文件 | 变更性质 | 说明 |
|---|---|---|
| `rust-bridge/native/elyms-bridge/src/login.rs` | 修改 | `loginRefresh` / `loginCheckExpired` 真实接线、前置字段校验、`boundary_status_mut`、`LOGIN_CHECK_EXPIRED` 常量与 `Zeroizing` / 脱敏错误槽处理；`loginLogout` 保持立桩 |
| `rust-bridge/native/elyms-bridge/src/tests.rs` | 修改 | 更新立桩测试为余下 6 处立桩；新增 4 项 `loginRefresh`/`loginCheckExpired` JNI 校验与本地 `MockApiTransport` 端到端测试（共 11 项） |
| `domain/src/main/kotlin/my/elyms/music/domain/Ports.kt` | 修改 | `AccountPort` 新增向后兼容默认方法 `sessionExpiredNotice(): String? = null` |
| `data/build.gradle.kts` | 修改 | 新增 `implementation(project(":rust-bridge"))` |
| `data/src/main/kotlin/my/elyms/music/data/account/SessionCredentialCodec.kt` | 新增 | `Session`（11 字段）↔ `Credential` wire JSON 互转、`expired_at` 秒级重算、`remainingMs` 与刷新必填字段核验 |
| `data/src/main/kotlin/my/elyms/music/data/account/SessionRefreshCoordinator.kt` | 新增 | 刷新编排器（复用 `AccountVault.refresh` 单飞/锁外/原子轮换/重读最新行）、三处触发点核心逻辑、老会话一次性接管迁移与 `FileMigrationMarkerStore`、降级三类与 `AccountSessionStatus` |
| `data/src/main/kotlin/my/elyms/music/data/account/AuthorizedPost.kt` | 修改 | 接入触发点 2（到期前主动刷新）与触发点 3（`1000/104401/104400` 被动刷新并严格最多重试一次） |
| `data/src/main/kotlin/my/elyms/music/data/account/VaultAccountPort.kt` | 修改 | `current()` 接入触发点 1（启动探活 + 一次性接管迁移）、转发 `sessionExpiredNotice()`、同步登出与新登录状态 |
| `data/src/main/kotlin/my/elyms/music/data/account/AccountRuntime.kt` | 修改 | 装配 `SessionRefreshCoordinator`（生产默认 `RustLoginBridge` + `FileMigrationMarkerStore`）、暴露 `sessionStatus` 并支持测试注入假桥 |
| `app/src/main/kotlin/my/elyms/music/ElymsApplication.kt` | 修改 | 转发 `sessionExpiredNotice()`；订阅 `runtime.sessionStatus` 在 `Expired` 时触发 `refresh()` 退出失效代次 |
| `ui/src/main/kotlin/my/elyms/music/ui/settings/SettingsUiController.kt` | 修改 | `LoggedOut` 时将 `accountPort.sessionExpiredNotice()` 呈现至 `accountErrorMessage`（实显「登录已过期，请重新登录」） |
| `data/src/test/kotlin/my/elyms/music/data/account/SessionRefreshAndMigrationTest.kt` | 新增 | RB-2 四类必交合成单测 + 互转与三处触发点端到端单测（共 13 项） |
| `docs/rb2-report.md` | 新增 | 本实施报告 |

---

## ⑦ 残留风险与待裁决项

1. **GitHub Actions CI 侧尚未实跑（待协调者拣入后复核）**：本机未运行 Gradle；`data/build.gradle.kts` 新增 `implementation(project(":rust-bridge"))` 经静态比对两模块 `gradle.lockfile` 确认无新外部依赖引入，但仍须以 CI `verify` 全量 Gradle 单测与锁文件校验实跑为准，以及 `native-bridge.yml`（host + android）双作业复核。
2. **真机与现网刷新接口未验证**：本单结论仅到代码/本地桩/合成单测层；`qqmusic_api::LoginApi::refresh_credential` 与 `check_expired` 在现网（含 `Platform::Android` 的 `GetSession` 握手）与 REDMI K80 真机上的真实刷新/3 天续活/0.2.3 老会话升级无感接管行为，均待后续真机验收。
3. **过期提示在主壳顶层的呈现粒度（待后续 UI 单或 RB-6 裁决）**：本单在失效降级时由 `ElymsApplication` 立即切回访客态（主壳顶栏现出「登录」按钮，绝不假装在线），并在设置页账号区展示「登录已过期，请重新登录」；主壳冷启首屏是否还需额外弹轻量横幅/Toast，可按需要留待 RB-6 细化。
4. **`loginLogout` 仍为立桩**：符合 RB-2 范围约束，服务端登出接线待后续排期；本地登出与代次销毁仍以 `AccountVault.logout` 为权威。
5. **新登录提交回调对无昵称场景的覆盖**：当前 `QrLoginMachine`/`OAuthLogin` 在提交成功后均会调用 `onCommittedNickname`，从而经 `VaultAccountPort.rememberVerifiedNickname` 通知 `SessionRefreshCoordinator.onNewLoginCommitted`；同时 `VaultAccountPort.current()` 中的 `onActiveObserved` 也会在观测到更新代次（`generation > expired.generation`）时自动清除历史失效提示，双保险覆盖。
