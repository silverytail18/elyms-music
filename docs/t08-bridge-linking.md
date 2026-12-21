# T08 · 原生薄桥链接说明（`elyms-bridge` ↔ `:rust-bridge`）

本文记录 `:rust-bridge` 通过 JNI 接入上游 Rust 编解码库 `qm-api-rs`（crate 名 `qqmusic-api`，锁定修订 `9ee79d074bd17cc7c4b4057027a11b975f66ae9d`）的工具链口径、构建命令、JNI 边界、状态码映射、依赖与 feature 观察事实、合成测试向量来源及许可声明。

> 路线依据：`design-draft-2026-12-21/T08-BRIDGE-DECISION-DRAFT.md`（薄桥路线 A）、`design-draft-2026-12-21/LICENSE-CHECK-qm-api-rs.md` 与 `design-draft-2026-12-21/LICENSE-CHECK-qm-api-rs-transitive.md`。
> 产物边界：仓库**不提交**上游源码副本、`.so` 动态库或 `target/` 构建产物；原生动态库随 CI 构建并打入 APK。

---

## 1. 工具链版本口径

| 组件 | 要求 / 口径 | 实测 / CI 版本 |
|---|---|---|
| Rust crate edition / resolver | `edition = "2024"`、`resolver = "3"`、`rust-version = "1.88"` | `Cargo.lock` 全量 244 个包条目的最高 MSRV 为 `1.88.0` |
| Host Rust 验证工具链 | Rust `>= 1.88` + `clippy` | 本地隔离复跑：`rustc 1.100.1 (20ddd0171 2026-11-25)`、`cargo 1.100.1`、`clippy 0.1.100`；CI 装 `stable` 并断言 `>= 1.88` |
| Host JVM（`jni` `invocation` 单测） | 需可见 `libjvm.so` | 本地：OpenJDK 21（`/usr/lib/jvm/java-21-openjdk-amd64`）；CI：Temurin JDK 17 |
| Android SDK / NDK（CI） | `compileSdk = 35`、`minSdk = 29`、ABI `arm64-v8a`（`aarch64-linux-android`） | `platforms;android-35`、`build-tools;35.0.0`、`ndk;27.2.12479018`（NDK r27c LTS）、`aarch64-linux-android29-clang` |
| Kotlin / AGP | 沿用根目录 `gradle/libs.versions.toml`，不新增 Kotlin 依赖 | Kotlin `2.0.21`、AGP `8.7.3` |

---

## 2. 构建与验证命令

### 2.1 Host 单元测试与 Clippy（胶水 crate）

`rust-bridge/native/elyms-bridge/src/tests.rs` 使用 `jni` crate 的 `invocation` 特性启动进程内 JVM（开启 `-Xcheck:jni`）直接调用导出 JNI 函数，Linux 下须将 `libjvm.so` 所在目录加入 `LD_LIBRARY_PATH`（使用 `find -L` 以兼容 GitHub Actions `hostedtoolcache` 等含符号链接的 `JAVA_HOME` 目录）：

```bash
JVM_LIB="$(find -L "$JAVA_HOME" -name 'libjvm.so' | head -n 1)"
export LD_LIBRARY_PATH="$(dirname "$JVM_LIB"):${LD_LIBRARY_PATH:-}"

cd rust-bridge/native/elyms-bridge
cargo clippy --locked --all-targets -- -D warnings
cargo test --locked -- --nocapture
```

### 2.2 Android `arm64-v8a` 交叉编译与 APK 打包（CI）

因传递依赖中包含 `ring 0.17.14`（含 C/汇编构建脚本），交叉编译必须显式指定 NDK 的 `clang` 与 `llvm-ar`；同时通过 `-Wl,-z,max-page-size=16384` 满足 Android 15+ 16KB 页对齐要求（与 `.github/workflows/android.yml` 中 `zipalign -P 16` 一致）：

```bash
TOOLCHAIN_BIN="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
export PATH="${TOOLCHAIN_BIN}:${PATH}"
export CC_aarch64_linux_android="${TOOLCHAIN_BIN}/aarch64-linux-android29-clang"
export AR_aarch64_linux_android="${TOOLCHAIN_BIN}/llvm-ar"
export RANLIB_aarch64_linux_android="${TOOLCHAIN_BIN}/llvm-ranlib"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="${TOOLCHAIN_BIN}/aarch64-linux-android29-clang"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"

cargo build \
  --manifest-path rust-bridge/native/elyms-bridge/Cargo.toml \
  --locked \
  --release \
  --target aarch64-linux-android

# 暂存 .so 供 Gradle 打包（受 .gitignore 忽略，禁止提交）
install -Dm644 \
  rust-bridge/native/elyms-bridge/target/aarch64-linux-android/release/libelyms_bridge.so \
  rust-bridge/src/main/jniLibs/arm64-v8a/libelyms_bridge.so

# Kotlin JVM 单元测试（库缺失降级路径 + 状态码映射 + 并发语义）与调试包组装
./gradlew :rust-bridge:testDebugUnitTest assembleDebug --dependency-verification strict

# 断言 APK 内含 arm64-v8a 动态库
unzip -Z1 app/build/outputs/apk/debug/app-debug.apk | grep -qx 'lib/arm64-v8a/libelyms_bridge.so'
```

### 2.3 GitHub Actions 工作流

- 文件：`.github/workflows/native-bridge.yml`（不改动既有 `.github/workflows/android.yml` 四作业及签名/Release 边界）。
- 触发：`workflow_dispatch`，以及触及 `rust-bridge/**` 或 `.github/workflows/native-bridge.yml` 且目标为 `impl/e4-playback` 的 `push` / `pull_request`。
- 作业：
  - `host`：校验 `Cargo.lock` 入库且无 `.so` 被跟踪，装 Rust `>= 1.88` + `clippy`，跑 `cargo clippy --locked --all-targets -- -D warnings` 与 `cargo test --locked -- --nocapture`。
  - `android`：装 Android SDK 35 / NDK `27.2.12479018` / Rust `aarch64-linux-android`，交叉编译并校验 ELF 为 `AArch64` 且导出 3 个 JNI 符号，暂存到 `rust-bridge/src/main/jniLibs/arm64-v8a/`，按严格锁模式跑 `:rust-bridge:testDebugUnitTest assembleDebug`，断言 APK 内含 `lib/arm64-v8a/libelyms_bridge.so`（仅校验、不上传 APK 制品，遵守公开分发门禁）。

---

## 3. JNI 边界、线程模型与内存清零

### 3.1 导出符号与 Kotlin 绑定

动态库名：`libelyms_bridge.so`（Kotlin 侧通过 `System.loadLibrary("elyms_bridge")` 惰性加载）。
Kotlin 绑定位于 `rust-bridge/src/main/kotlin/my/elyms/music/rustbridge/RustSessionBridge.kt` 的 `internal object NativeBindings`，原生实现位于 `rust-bridge/native/elyms-bridge/src/lib.rs`：

| JNI 导出符号 | Kotlin 方法签名（`NativeBindings`） | 语义 |
|---|---|---|
| `Java_my_elyms_music_rustbridge_NativeBindings_create` | `external fun create(material: ByteArray): Long` | 校验非空材料，按长度分派构造 `Qmc2Map`（`len <= 300`）或 `Qmc2Rc4`（`len > 300`），成功返回递增正整数会话 ID（永不传出指针），失败返回负状态码 |
| `Java_my_elyms_music_rustbridge_NativeBindings_process` | `external fun process(id: Long, offset: Long, block: ByteArray): Long` | 按非负绝对字节偏移对整块非空 `block` 原地变换，无隐含游标；校验 `offset + block.size` 不溢出 `Long`/`usize`，成功返回 `0` |
| `Java_my_elyms_music_rustbridge_NativeBindings_destroy` | `external fun destroy(id: Long): Long` | 幂等销毁会话并从注册表移除，始终返回 `0`；未知或重复 ID 为空操作 |

注意事项：
- `NativeBindings` 外层为 `internal object`，但三个 `external fun` 刻意不标 `internal`，防止 Kotlin 对 `internal` 方法追加模块名后缀破坏 JNI 符号解析。
- 当前构建未开启 R8 混淆；未来若为 `:app` 开启 `isMinifyEnabled = true`，须保留规则 `-keep class my.elyms.music.rustbridge.NativeBindings { native <methods>; }`。

### 3.2 并发串行与无死锁约束

- `SessionBridge` 契约要求「同会话所有调用（含销毁）串行，不同会话可并发」。
- Rust 侧（`SESSIONS` + `Arc<Mutex<Option<Cipher>>>`）与 Kotlin 侧（`RustSessionBridge` 的 `tableLock` + `SessionSlot`）均采用**表锁仅用于查表与增删，单会话操作持有会话锁 `slot`**；且销毁路径统一采用固定锁序 `slot -> tableLock`，先等待在途 `process` 结束并立即撤销该会话的继续处理能力，仅在原生 `destroy` 返回 `0` 确认释放后才置为已释放并从表中移除；若底层释放失败，则以脱敏 `BridgeFailure` 告知调用方并保留会话映射以支持重试清理。
- `SessionHandle` 仅作不透明身份键，不暴露原生 ID 或地址；空、外来、已撤销或已释放句柄在 `decryptInPlace` 报 `INVALID_SESSION`，空、外来或已确认释放句柄在 `destroySession` 为空操作。

### 3.3 内存清零与异常隔离

- **Kotlin 侧**：`MaterialHandle.fromBytes` 持有私有副本并提供 `clear()` 由所有者清零；`RustSessionBridge.createSession` 借用时复制出临时 `ByteArray`，并在 `finally` 中无条件 `fill(0)`（无论成功、返回错误码或抛异常）。
- **Rust 侧**：JNI 读入的字节切片与 `Cipher::process` 的输出向量均包装为 `zeroize::Zeroizing<Vec<u8>>`，离开作用域自动清零。实查上游锁定修订 `src/qmc.rs`：`Qmc2Map.key`、`Qmc2Rc4.key`、`Qmc2Rc4.seed_box` 均为 `Zeroizing<Vec<u8>>`，在 `destroy` 执行 `session.take()` 丢弃 `Cipher` 时自动清零；上游 `Qmc2Rc4.hash: u32` 为私有衍生整数，不属于动态缓冲区，无法从外部清零。
- **Panic / JNI 异常隔离**：Rust 入口全部包裹在 `boundary()` 内，经 `catch_unwind` 拦截所有 panic 转为 `PROCESSING_FAILED`（`-3`），并在返回错误前调用 `env.exception_clear()`，禁止 panic 或未清 JNI 异常穿越 FFI 边界。Kotlin 侧仅对外抛出 `BridgeFailure(reason: BridgeError)`，不附原始异常 `cause`、句柄号、材料或缓冲区内容。

---

## 4. 状态码与 `BridgeError` 映射

| 层级 / 来源 | 原生返回值或事件 | Kotlin 映射结果 | 说明 |
|---|---|---|---|
| 库加载 / 符号解析 | `System.loadLibrary("elyms_bridge")` 或调用抛 `UnsatisfiedLinkError` / `LinkageError` / `SecurityException` | `BridgeFailure(BridgeError.UNAVAILABLE)` | JVM 单元测试或缺少 `.so` 时不崩溃；`destroySession` 遇链接/安全异常亦报 `UNAVAILABLE` 并保留会话以供重试 |
| `create` 返回值 | `> 0`（正整数） | 返回新 `SessionHandle` | 仅作表内会话 ID，永不为指针 |
| `process` / `destroy` 返回值 | `0`（`OK`） | 成功返回 | `destroy` 仅在返回 `0` 确认释放后移除映射，后续重复调用为空操作 |
| 任意原生入口 | `-1`（`INVALID_INPUT`） | `BridgeFailure(BridgeError.INVALID_INPUT)` | 空材料、已清零 `MaterialHandle`、空块、负偏移或 `offset + len` 溢出 |
| 任意原生入口 | `-2`（`INVALID_SESSION`） | `BridgeFailure(BridgeError.INVALID_SESSION)` | `null`、外来、已撤销或已销毁会话 |
| 任意原生入口 | `-3`（`PROCESSING_FAILED`） | `BridgeFailure(BridgeError.PROCESSING_FAILED)` | 内部异常、长度不匹配或被 `catch_unwind` 捕获的 panic；`destroy` 失败时保留重试清理能力 |
| 防御性兜底 | 其他未知值（如 `create` 返回 `0` 或 `process` / `destroy` 返回未定义非 `0` 值）或非 `BridgeFailure` 的 `RuntimeException` | `BridgeFailure(BridgeError.PROCESSING_FAILED)` | 不泄露原始状态码或异常消息；`destroy` 失败时保留重试清理能力 |

---

## 5. 依赖与 Feature 取舍（含实测观察）

`rust-bridge/native/elyms-bridge/Cargo.toml` 仅声明三个常规直接依赖：
- `jni = { version = "0.21.1", default-features = false }`（仅非 Android 的 `dev-dependencies` 启用 `features = ["invocation"]`，故 Android 交叉编译不引入 `java-locator`、`libloading`）。
- `qqmusic-api = { git = "https://github.com/YAQMC/qm-api-rs.git", rev = "9ee79d074bd17cc7c4b4057027a11b975f66ae9d", default-features = false }`。
- `zeroize = "1"`。

**实测观察到的重要事实**：
1. **关闭 `qqmusic-api` 默认 feature 后仍会传递编译 `reqwest` / `tokio` 等网络栈**：查阅锁定修订 `qm-api-rs/Cargo.toml` 可见，其 `[features]` 仅定义了 `experimental = []`，并未把 `reqwest 0.12`、`tokio 1`、`hyper`、`rustls`、`ring 0.17.14`、`tokio-tungstenite 0.24`、`rsa 0.10.0`、`quick-xml 0.41` 等设为 `optional = true`。因此本地复跑 `cargo clippy` / `cargo test` 实测确认，即使设置了 `default-features = false`，Cargo 仍会解析并编译整棵依赖树（本仓 `Cargo.lock` 共 244 个包条目，SHA-256：`02e6d9c2adbdba54e01bc6fe2f951839a12c5697801eff63bf8068eba21a8d08`）。
2. **链接裁剪与体积控制**：由于本项目不 fork/修改上游源码（遵守薄桥原则与不自研解密红线），当前接受编译期较长的传递图；在 release 构建中通过 `crate-type = ["cdylib"]`、`lto = "thin"` 与 `strip = "debuginfo"` 由链接器裁剪未被引用的网络/异步符号。
3. **Android NDK 编译影响**：正因为 `reqwest`（`rustls-tls`）传递引入 `ring 0.17.14`，Android 交叉编译必须为 `cc` crate 配置 `CC_aarch64_linux_android` 与 `AR_aarch64_linux_android`（已在 `.github/workflows/native-bridge.yml` 配齐）。
4. **Kotlin 侧零新增依赖**：`:rust-bridge` 未改动 `rust-bridge/build.gradle.kts` 依赖块及 `gradle.lockfile`，JVM 单测继续复用既有的 `bridgeChecks`（`JavaExec`）挂载到 `testDebugUnitTest`。

---

## 6. 测试向量来源说明

全部测试均为**纯算术自造合成常量**，不包含任何真实音频、真实密文、真实 `ekey`、真实账号材料或网络请求：

- **Rust 侧**（`rust-bridge/native/elyms-bridge/src/tests.rs`）：
  - 合成明文：`plain = (0..33_001).map(|i| (i * 13 + 9) as u8)`（覆盖首段 128B、5120B 分段及 `0x7fff` 边界）。
  - 合成材料：`size = 300`（触发 `Qmc2Map` 分支）与 `size = 301`（触发 `Qmc2Rc4` 分支），字节均按 `(i * 29 + 7) as u8` 生成。
  - 合成密文：对同一明文从偏移 `0` 施加一次相同变换得到 `encrypted`（确认 `encrypted != plain`），再以另一会话按倒序切块与重叠区间 `[83, 5297]` 解码，断言逐字节还原 `plain`。
  - 同步覆盖空材料、`null` 数组、负偏移、空块、`i64::MAX` 溢出、`i64::MAX - 1` 边界、未知/已销毁会话、重复销毁幂等及 `-Xcheck:jni` 无残留异常。
- **Kotlin 侧**（`rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/BridgeChecks.kt`）：
  - `checkRustBridgeMissingLibrary`：直接实例化生产 `RustSessionBridge()`（默认 `NativeBindings`），验证在 JVM 单测无 `libelyms_bridge` 环境下不崩溃、报 `BridgeError.UNAVAILABLE` 且不附原始异常。
  - `checkRustBridgeStatusMappingAndZeroize`：以测试专用的 `StubNativeBridgeOps` 覆盖全部状态码映射、链接/运行时异常收敛、临时材料副本在成功与失败路径均被清零、`MaterialHandle.clear()` 撤销、参数边界与正常销毁幂等。
  - `checkRustBridgeDestroyFailureRecovery`：覆盖销毁首次失败的两类路径（`UnsatisfiedLinkError` / `SecurityException` / `RuntimeException` 异常，以及 `-3` 等非零状态码），验证脱敏错误上报、失败后禁止继续处理且不调用后端、重试释放使用原会话 ID，以及确认释放后重复销毁为空操作。
  - `checkRustBridgeConcurrency`：用 `CountDownLatch` 实测不同会话并发执行，以及同会话 `destroySession` 等待在途 `decryptInPlace` 完成后再销毁（使用同步信号与阻塞态/线程退出断言）。
  - 既有 `FakeSessionBridge` 契约检查全部保留且仍严格隔离在 `src/test`。

---

## 7. 许可证与第三方来源声明

本仓目前无独立 `THIRD_PARTY_NOTICES` 文件，第三方原生依赖声明记录于本节：

- **上游组件**：`qqmusic-api`（仓库 `qm-api-rs`）
  - 来源 URL：`https://github.com/YAQMC/qm-api-rs.git`
  - 锁定修订（rev）：`9ee79d074bd17cc7c4b4057027a11b975f66ae9d`
  - 版本：`0.1.0`
  - 许可证：`GPL-3.0-or-later`
  - 上游自身第三方声明摘录：该修订 `THIRD_PARTY_NOTICES.md` 记载其 `src/qmc.rs` 的 QMC/mflac 行为参考 MIT 项目 `gongjiehong/QMCDecode`（`aea76301a08678100ec677cb61a8458bc75662ec`）独立重写，并列出 `quick-xml 0.41.0`（MIT）；该声明不改变 `qqmusic-api` 整包的 `GPL-3.0-or-later` 属性。
- **本仓自有手写胶水代码**：本轮手写胶水（`rust-bridge/native/elyms-bridge/src/` 与 `rust-bridge/src/main/kotlin/my/elyms/music/rustbridge/`）及对应 JVM 测试桥接文件（`rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/`）均属本仓自有，文件头标注 `SPDX-License-Identifier: GPL-3.0-or-later`。
- **传递依赖许可与分发门禁**：
  - 上游 `qm-api-rs` 传递依赖已在 E3 补审（见 `design-draft-2026-12-21/LICENSE-CHECK-qm-api-rs-transitive.md`），226 个上游解析依赖版本均有宽松或宽松数据许可路径（`r-efi` 可选 `MIT`；`AND` 项如 `brotli`/`matchit`/`ring`/`unicode-ident` 及 `CDLA-Permissive-2.0` 的 `webpki-roots` 须保留相应声明）。
  - 胶水 crate 新增直接依赖为 `jni 0.21.1`（`MIT OR Apache-2.0`）与 `zeroize 1`（`Apache-2.0 OR MIT`）。
  - 动态链接本身不豁免 GPL 义务；在公开分发 APK 或对外提供构建产物前，须按 `T08-BRIDGE-DECISION-DRAFT.md` 与 `DECISIONS-FINAL.md` P10 完成对应源码范围、完整第三方声明汇总及组合产物合规复核。
