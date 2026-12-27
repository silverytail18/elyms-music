# RB-1 桥地基实施报告（路线 B 登录层换源 · 第一单）

- 基线：`impl/e8-design @ fe1dd12`
- 工作分支：`silverytail18/rb-agy-rb1`
- 设计依据：`design-draft-2026-12-21/RB-PHASE0-DESIGN.md`（§2 上调评估、§3 JNI 扩面、§4 故障域隔离、§5 方案甲）
- 验收范围声明：**本报告全部结论仅覆盖代码层、本机合成自检层与工作流配置层；不宣称真机已通过，亦不自称闭环。** `native-bridge.yml` 双作业与 `android.yml` candidate/sign 链由协调者在拣入后于 GitHub Actions CI 侧复核。

---

## ① 钉版上调评估裁决（`qm-api-rs`: `9ee79d0` → `0245f09`）

### 裁决：**通过（采用 `0245f09606b559005835724e3af0a83b0afe5cb1`）**

### Host 准入门实测证据

1. **纯上调准入门**（仅改 `Cargo.toml` 修订并 `cargo update -p qqmusic-api`，尚未新增任何登录门面代码）：
   - 工具链：独立 host 工具链 `rustc 1.100.1` / `cargo 1.100.1` / `clippy 1.100.1`（OpenJDK 21 `libjvm.so`）。
   - `cargo clippy --locked --all-targets -- -D warnings`：退出码 `0`，**0 警告**。
   - `cargo test --locked -- --nocapture`：`1 passed; 0 failed`（`tests::synthetic_jni_round_trip`，覆盖 300B Map / 301B RC4 分派两侧、33,001B 合成密文经同一 JNI 入口加解密与倒序重叠分段往返、非法参数/空数组/销毁幂等）。
   - 解密模块 `src/qmc.rs` 在 `9ee79d0..0245f09` 之间 **0 行改动**，薄桥解密三函数（`NativeBindings_create` / `process` / `destroy`）签名与行为零变更。

2. **上游 `9ee79d0..0245f09`（+6 提交）登录面门面与原语签名核对清单**：

| 上游模块 / 入口 | 新修订 `0245f09` 签名与差异 | 对路线 B 影响 |
|---|---|---|
| `auth::exchange_oauth_code` | `(&Client, OAuthExchange<'_>, CancellationToken) -> Result<OAuthSession>` — **签名不变** | 无破坏 |
| `auth::oauth_callback_contract` / `oauth_callback_url_prefix` | `(OAuthLoginProvider) -> OAuthCallbackContract` / `&'static str` — **签名不变** | 无破坏 |
| `auth::mobile_qr_launch_url` | `(&str) -> Result<String>` — **签名不变** | 无破坏 |
| `auth::create_desktop_qr` | `(&Client, u64, CancellationToken) -> Result<DesktopQrChallenge>` — **签名不变** | 无破坏 |
| `auth::poll_desktop_qr` | `(&Client, &str, u64, CancellationToken) -> Result<DesktopQrPoll>` — **签名不变**；私有 `parse_ptui_arguments` 放宽为同时接受 `ptuiCB(...);` 与 `ptuiCB(...)`（`2ebb8d6`） | **直接收益**：修复现网 ptlogin 省略尾分号导致解析失败 |
| `LoginApi::refresh_credential` | `(&self, Option<&Credential>) -> Result<Credential>` — **签名不变** | 无破坏 |
| `LoginApi::check_expired` | `(&self, Option<&Credential>) -> Result<bool>` — **签名不变** | 无破坏 |
| `LoginApi::get_mobile_qr` | `(&self) -> Result<QR>` — **签名不变**（内部复用 `get_mqtt_qr(QRLoginType::Mobile, Platform::Android)`，协议参数不变） | 无破坏 |
| `LoginApi::checking_mobile_qrcode_observed` | `(&self, &QR, Duration, Arc<dyn Fn(MobileLoginEvent) + Send + Sync>) -> Result<Vec<QRLoginResult>>` — **签名不变**（扩展支持 `QRLoginType::Pc`；底层 `mqtt.rs` 改为显式 `rustls::crypto::ring::default_provider()` + `webpki-roots` 连接器，`5347587`） | **直接收益**：消除 Android/JNI 下默认 TLS CryptoProvider 解析脆弱点 |
| `LoginApi::build_oauth_mobile_authorize_url` | `(OAuthLoginProvider, &str) -> Result<Option<url::Url>>` — **签名不变**（`state` 强制 32 位 hex） | 无破坏 |
| 新增项（非破坏） | `QRLoginType::Pc`、`LoginApi::get_pc_qr(&self) -> Result<QR>`（`a5ed3f0`）；`Cargo.toml` 直接依赖新增 `rustls`、`webpki-roots` | 增益项，无破坏 |

> 备注：因准入门已过，未触发退守钉版 `9ee79d0` 分支。

---

## ② JNI 登录门面骨架清单与合成自检结果

### 架构与故障域隔离要点

- **Rust 侧**（`rust-bridge/native/elyms-bridge/src/login.rs`，由 `src/lib.rs` 引入 `mod login;`）：
  - 与解密面 `SESSIONS` 完全独立的静态注册表 `ATTEMPTS`（独立编号空间与单调代次 `generation`）及独立全局错误槽 `GLOBAL_LAST_ERROR`。
  - 独立状态码段 `-10..-17`（`-10` 网络、`-11` 凭据过期、`-12` 刷新失败、`-13` 登录业务、`-14` 扫码流程、`-15` 已取消、`-16` 协议/输入非法/未接线立桩、`-17` 桥运行时不可用），与解密面 `0/-1/-2/-3` 零重叠。
  - 登录专用多线程 tokio 运行时 `LOGIN_RUNTIME`（`LazyLock` 懒初始化，解密路径永不触及）。
  - 每个 JNI 入口各自经 `catch_unwind`（`boundary_status` / `boundary_string`）隔离 panic 并清理挂起 JNI 异常。
  - `Client::new(None, Some(Platform::Android))` 按 attempt 新建，桥内不持久化任何会话；`qrsig` 仅存 Rust `AttemptState` 槽内并用 `Zeroizing<String>` 包装，随销毁清零，Kotlin 永不持有；所有秘密字符串入参均经 `Zeroizing<String>` 包裹。
  - `LoginEvent.credential` 直接复用 `qqmusic_api::Credential` 的 serde wire 形态，未发明第二套字段名。
- **Kotlin 侧**（`rust-bridge/src/main/kotlin/my/elyms/music/rustbridge/NativeLoginBindings.kt`）：
  - `internal object NativeLoginBindings` 与 `NativeBindings` 同 `.so` 并列（16 个 `external fun` 保持默认可见性避免 Kotlin 名称修饰）。
  - 独立错误类型 `LoginBridgeError` / `LoginBridgeFailure`（不附底层 `cause`）与生产门面 `RustLoginBridge`（实现公开接口 `LoginBridge`）。
  - `.so` 缺失时 `NativeLoginBindings.isAvailable == false`、`RustLoginBridge().isAvailable == false`，所有登录入口显式抛出 `LoginBridgeFailure(LoginBridgeError.UNAVAILABLE, -17L)`，不崩溃、不假装可登。

### 16 项 JNI 门面函数清单（真实落地 vs RB-1 立桩）

| # | JNI 函数名 | 状态 | 行为说明 |
|---|---|---|---|
| 1 | `loginAttemptCreate` | **真实落地** | 懒初始化登录 tokio 运行时 + 新建 `Client::new(None, Some(Platform::Android))`，分配 attempt 槽并返回正句柄 ID；运行时/客户端失败返回 `-17` 并写全局错误槽 |
| 2 | `loginAttemptCancel` | **真实落地** | 触发对应 attempt 的 `CancellationToken` 并中止在飞 `AbortHandle`；无效 attempt 返回 `-16` |
| 3 | `loginAttemptDestroy` | **真实落地** | 取消令牌、中止任务、清零 `qrsig`、清空事件与错误槽并移出 `ATTEMPTS`；幂等返回 `0` |
| 4 | `loginPollEvents` | **真实落地** | 非阻塞抽干 attempt 事件队列并返回 JSON 数组；无事件或无效 attempt 返回 `[]` |
| 5 | `loginLastError` | **真实落地** | 读取对应 attempt（`attempt > 0`）或全局（`attempt == 0`）结构化错误 JSON，**取后即清**；无错误返回 `""` |
| 6 | `loginOAuthAuthorizeUrl` | **真实落地** | 调 `LoginApi::build_oauth_mobile_authorize_url(OAuthLoginProvider::Qq, state)`（强制 32 位 hex）；非法 state 返回 `""` 并写全局错误槽（`-16`） |
| 7 | `loginOAuthCallbackContract` | **真实落地** | 调 `auth::oauth_callback_contract` + `auth::oauth_callback_url_prefix`，输出 `{host, path, loginType, surl, urlPrefix}` JSON |
| 8 | `loginMobileQrLaunchUrl` | **真实落地** | 调 `auth::mobile_qr_launch_url`，拼 `authorize.html?qrcode_id=...`；非法 id 返回 `""` 并写全局错误槽（`-16`） |
| 9 | `loginMobileQrCreate` | **立桩（RB-3 接线）** | 写 attempt/全局错误槽（`category:"protocol", code:-16, reason:"not_wired"`）并返回 `""` |
| 10 | `loginMobileQrRun` | **立桩（RB-3 接线）** | 写 attempt/全局错误槽（`code:-16, reason:"not_wired"`）并返回 `-16` |
| 11 | `loginDesktopQrCreate` | **立桩（RB-5 接线）** | 写 attempt/全局错误槽（`code:-16, reason:"not_wired"`）并返回 `""` |
| 12 | `loginDesktopQrPoll` | **立桩（RB-5 接线）** | 写 attempt/全局错误槽（`code:-16, reason:"not_wired"`）并返回 `""` |
| 13 | `loginOAuthExchange` | **立桩（RB-4 接线）** | `Zeroizing` 读取并立即丢弃入参，写 attempt/全局错误槽（`code:-16, reason:"not_wired"`）并返回 `""` |
| 14 | `loginRefresh` | **立桩（RB-2 接线）** | `Zeroizing` 读取并立即丢弃入参，写全局错误槽（`code:-16, reason:"not_wired"`）并返回 `""` |
| 15 | `loginCheckExpired` | **立桩（RB-2 接线）** | `Zeroizing` 读取并立即丢弃入参，写全局错误槽（`code:-16, reason:"not_wired"`）并返回 `-16` |
| 16 | `loginLogout` | **立桩（RB-2 接线）** | `Zeroizing` 读取并立即丢弃入参，写全局错误槽（`code:-16, reason:"not_wired"`）并返回 `-16` |

### 合成自检结果（全部通过，未在本机跑 Gradle）

1. **Rust Host 测试**（`cargo clippy --locked --all-targets -- -D warnings` 0 警告；`cargo test --locked -- --nocapture`：**7 passed, 0 failed**）：
   - `tests::synthetic_jni_round_trip`（原有解密 JNI 合成密文往返回归）
   - `tests::login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup`（attempt 创建/独立取消/销毁清零/重复销毁幂等/非法 cancel 返回 `-16`）
   - `tests::login_event_queue_drain_and_credential_wire_names`（空队列返回 `[]`、事件抽干、`Credential` 库原 wire 字段名无损往返）
   - `tests::login_error_slot_clear_on_read_and_stubs_report_not_wired`（8 处立桩返回 `-16`/空串 + `not_wired`、attempt 槽与全局槽均取后即清）
   - `tests::login_pure_constructors_match_upstream_facade`（OAuth 32hex 授权 URL、回调契约 JSON、移动扫码深链及非法入参错误槽）
   - `tests::login_registry_and_decrypt_registry_do_not_interfere`（登录 attempt 全销毁后解密会话合成密文往返仍正常）
   - `tests::qm_error_status_mapping_covers_login_codes`（`QmError` 到 `-10..-16` 状态码与脱敏载荷映射）
2. **动态符号表校验**（`cargo build --locked` + `nm -D --defined-only libelyms_bridge.so`）：
   - 确认导出全部 **19 个** JNI 符号（3 个 `NativeBindings_*` + 16 个 `NativeLoginBindings_*`）。
3. **Kotlin JVM 合成自检**（使用本机缓存的独立 `kotlin-compiler-embeddable-2.0.21.jar` `-jvm-target 17` 编译 + `java` 直接执行 `my.elyms.music.rustbridge.fake.BridgeChecksKt`，未调用 Gradle：**11 checks passed = 6 decrypt + 5 login**）：
   - 解密面（6 项原有保留）：`checkFakeContract`、`checkRustBridgeMissingLibrary`、`checkRustBridgeStatusMappingAndZeroize`、`checkRustBridgeDestroyFailureRecovery`、`checkRustBridgeConcurrency`、`checkRustBlockTransformerFactory`
   - 登录面（5 项新增）：
     - `checkLoginBridgeMissingLibrary`（缺 `.so` 时 `isAvailable == false`，所有登录入口显式抛 `LoginBridgeFailure(UNAVAILABLE, -17)`）
     - `checkLoginBridgeStatusCodeMapping`（`-10..-17` 全段状态码、未知码 fail-closed 到 `PROTOCOL`、`LinkageError`/`SecurityException` 收敛为 `UNAVAILABLE`、`checkExpired` 0/1/负码、`logout` 映射）
     - `checkLoginBridgeErrorJsonCategoryMappingAndStubs`（结构化错误 JSON `category`/`code` 映射 + 8 处 `not_wired` 立桩映射校验）
     - `checkLoginBridgeAttemptLifecycleAndPureConstructors`（纯构造三件直通、句柄不泄编号、销毁失败保留重试能力且立即禁止后续调用、确认释放后幂等、外来句柄拒绝）
     - `checkLoginAndDecryptFaultDomainIsolation`（登录不可用不影响解密桥正常运行）
4. **端到端 JVM ↔ 真实 `.so` JNI 联调冒烟**（仅在临时 scratch 目录运行 `JniLinkSmokeKt` 并指定 `-Djava.library.path`，不入库）：
   - 验证真实 JVM 加载 `libelyms_bridge.so` 后通过公开门面 `RustLoginBridge` 与 `RustBlockTransformerFactory` 实际调用全部 19 个 JNI 符号：纯构造三件返回预期值、8 个立桩均以 `LoginBridgeError.PROTOCOL (-16, not_wired)` 返回、登录 attempt 全销毁后解密往返仍正常。

---

## ③ 方案甲工作流改动摘要（`.github/workflows/android.yml`）

- 仅修改 `.github/workflows/android.yml` 的 `candidate` 作业（`verify` / `sign` / `publish` 均未改动；`.github/workflows/native-bridge.yml` 未改动）。
- 在 `candidate` 作业 `assembleRelease` 之前搬入已实证的交叉编译步骤块：
  1. `Install Android SDK and NDK`（安装 `platforms;android-35`、`build-tools;35.0.0`、`ndk;27.2.12479018` 并导出 `ANDROID_NDK_HOME`）。
  2. `Install Rust toolchain (>= 1.88) and aarch64-linux-android target`。
  3. `Cross-compile libelyms_bridge.so (arm64-v8a) and stage into jniLibs`：保留 `Cargo.lock` 入库校验与 `test -z "$(git ls-files '*.so')"` 断言（`.so` 不入库，仅在作业工作区暂存至 `rust-bridge/src/main/jniLibs/arm64-v8a/libelyms_bridge.so`）；以 NDK clang29 + `-C link-arg=-Wl,-z,max-page-size=16384` 编译 `aarch64-linux-android` release；以 `llvm-readelf` 校验 `AArch64` 并以 `llvm-nm` 断言 3 个解密符号 + 16 个登录符号全部存在。
- 在 `Assemble unsigned release` 之后、`Record unsigned APK digest` 之前新增发布硬门断言：
  4. `Assert unsigned release APK contains libelyms_bridge.so (arm64-v8a)`：以 `unzip -Z1` 断言 `app/build/outputs/apk/release/app-release-unsigned.apk` 必须包含 `lib/arm64-v8a/libelyms_bridge.so`，缺失即失败。
- **预期 CI 时长影响**：
  - 日常 push/PR（仅跑 `verify`）：**不受影响**（维持 ≈4 分钟）。
  - `workflow_dispatch` / release tag 全链（`verify` → `candidate` → `sign`）：`candidate` 增 NDK/Rust/交叉编译步约 +4–6 分钟，全链预计由 **≈10 分钟增至 ≈15 分钟**。

---

## ④ 改动文件清单

| 文件 | 变更性质 | 说明 |
|---|---|---|
| `rust-bridge/native/elyms-bridge/Cargo.toml` | 修改 | `qqmusic-api` 修订由 `9ee79d0...` 上调至 `0245f09...`；新增 `serde`、`serde_json`、`tokio`（`rt-multi-thread`）直接依赖 |
| `rust-bridge/native/elyms-bridge/Cargo.lock` | 修改 | 同步锁定 `qqmusic-api@0245f09` 与新增直接依赖（`+21 -16` 行） |
| `rust-bridge/native/elyms-bridge/src/lib.rs` | 修改 | 仅新增 `mod login;` 引入；既有解密三函数与 `SESSIONS` 注册表零改动 |
| `rust-bridge/native/elyms-bridge/src/login.rs` | 新增 | JNI 登录门面骨架（`ATTEMPTS`、`LOGIN_RUNTIME`、`-10..-17` 状态码、错误/事件 DTO、8 项真实落地 + 8 项 `not_wired` 立桩） |
| `rust-bridge/native/elyms-bridge/src/tests.rs` | 修改 | 共享进程级 `TEST_VM`；保留既有解密往返测试并新增 6 个登录域与隔离性测试（共 7 项） |
| `rust-bridge/src/main/kotlin/my/elyms/music/rustbridge/NativeLoginBindings.kt` | 新增 | `NativeLoginBindings` JNI 绑定、`LoginBridgeError`/`LoginBridgeFailure`、`LoginBridge`/`RustLoginBridge` 及 `.so` 缺失 `UNAVAILABLE` 降级 |
| `rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/BridgeChecks.kt` | 修改 | 保留原有 6 项解密检查并新增 5 项登录桥 JVM 合成检查（共 11 项） |
| `.github/workflows/android.yml` | 修改 | 方案甲：`candidate` 作业新增 NDK/Rust 交叉编译、19 符号断言、工作区暂存 `.so` 与 release APK 入包断言 |
| `docs/rb1-report.md` | 新增 | 本实施报告 |

> 边界核查：未改动 `:domain`、未改动版本号、未改动 `RB-LOG.md` / `OPEN-ISSUES.md`、未改动 `native-bridge.yml`、未改动 `android.yml` 的 `verify`/`sign`/`publish` 作业、仓库中无任何 `.so` / 凭据 / 媒体文件。

---

## ⑤ 残留风险与待裁决项

1. **CI 侧尚未实跑（待协调者拣入后复核）**：本机遵循口径未运行 Gradle，也未在本地交叉编译 `aarch64-linux-android`；`native-bridge.yml`（host + android 双作业）与 `android.yml`（verify + candidate + sign，含 `aarch64` `cargo build --locked --release` 与 release APK 入包断言）的首次全绿须在 GitHub Actions 实跑确认。
2. **Android NDK / `aarch64-linux-android` 交叉编译依赖面扩大**：`qqmusic-api@0245f09` 新增直接依赖 `rustls`（`ring`）与 `webpki-roots`，`elyms-bridge` 新增 `tokio`（`rt-multi-thread`）；`ring` 在 NDK 27 `aarch64-linux-android29-clang` 下的交叉编译已在 CI 历史依赖图（`reqwest` 原已传递依赖 `ring`）中存在，但仍需以首次 `android.yml` candidate 实跑确认无链接器/符号回归。
3. **本机独立 `kotlinc` 与 Gradle 依赖版本微小差异**：本机无 Gradle 构建下以缓存的 `kotlin-compiler-embeddable-2.0.21` + `kotlin-stdlib-1.9.23` 编译运行通过；CI 侧将使用工程锁定版本执行 `:rust-bridge:testDebugUnitTest` 复核。
4. **RB-2..RB-5 接线待办（符合 RB-1 范围）**：8 个网络/协议方法在本单仅立桩返回 `-16 (not_wired)`；移动 MQTT 节点迁移白名单核验与 drop 取消收尾实测留待 RB-3 接线单落地；全部真机验证（REDMI K80）留待 RB-2..RB-6 对应阶段由银拾执行。
