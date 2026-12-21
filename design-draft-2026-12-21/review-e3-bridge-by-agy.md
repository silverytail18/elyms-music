# E3 复核报告 R2：T08 薄桥接口、传递依赖许可补审与选型决策稿（agy 复核 Codex）

- **复核结论**：**通过（0 个阻断项）**
- **复核范围**：`silverytail18/e3-codex-bridge2` 上 Codex 主责的 4 个提交（与已集成版本逐字一致；本分支提交哈希 → 简报原哈希）：
  1. `b285c35`（原 `75b5aa4`）`docs(e3): 补审固定修订的 226 个解析依赖许可证` → `design-draft-2026-12-21/LICENSE-CHECK-qm-api-rs-transitive.md`
  2. `ada60c4`（原 `ad23484`）`feat(e3): 定义不透明会话契约并隔离未启用的 JNI 声明` → `rust-bridge/src/main/kotlin/my/elyms/music/rustbridge/SessionBridge.kt`
  3. `f9a87c1`（原 `4b7bdf5`）`test(e3): 隔离回显假实现并接入无新增依赖的 JVM 契约检查` → `rust-bridge/build.gradle.kts`、`rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/{FakeSessionBridge,BridgeChecks}.kt`
  4. `a2a2500`（原 `7d930cc`）`docs(e3): 对比薄桥与整 fork 并记录接口差异和切换条件` → `design-draft-2026-12-21/T08-BRIDGE-DECISION-DRAFT.md`
- **构建证据**：GitHub Actions `verify` 运行号 `50810420329`、`50810420770` 均 `success`（本次复核未在本机执行 Gradle）。
- **复核方式**：逐文件阅读 4 个提交完整 diff、三份设计/许可文档、只读对照仓外 `/root/orca-scratch/qm-api-rs-audit-b2`（锁定修订 `9ee79d074bd17cc7c4b4057027a11b975f66ae9d` 的 `Cargo.toml`、`Cargo.lock`、`meta.json`、`src/qmc.rs`），并独立联网抽查 crates.io API 元数据 12 个 crate。

---

## 一、核对清单

### 1. 传递依赖许可证补审（`LICENSE-CHECK-qm-api-rs-transitive.md`）

| 核对项 | 结果 | 核查依据 |
|---|---|---|
| 226 依赖总数与去重口径 | 通过 | 表格共 226 行，按 `(crate, 解析版本)` 去重为 226；与仓外 `meta.json`（除根包 `qqmusic-api 0.1.0` 外）226 项完全一致，差集为空；`Cargo.lock` SHA-256 为 `5b18f2d5ba2d299e21438d038ba54df2de802dd4b9c9dddee04119fcf813868a`，与文档一致。 |
| 直接 / 传递关系计数自洽 | 通过 | 表格统计：`直` 23 + `直+开发` 1（`tokio`）= 24 个常规直接依赖，`开发直` 1（`axum`），`传` 201，合计 226；与 `qm-api-rs` 根 `Cargo.toml` 的 24 个 `[dependencies]` 和 2 个 `[dev-dependencies]` 完全吻合。 |
| 构建期 / 运行期分层计数自洽 | 通过 | 表格统计：`运行` 155 + `构建` 24 + `开发` 9 + `其他平台` 24 + `其他开发` 14 = 226；文档清晰交代 `cargo tree --locked --target aarch64-linux-android` 优先命中顺序及运行路径可能兼参构建的边界。 |
| 许可证分类与旧式 `/` 规范化 | 通过 | 全量 226 项与 `meta.json` 比对，仅 5 项旧式 `/` 表达（`brotli-decompressor`、`psl-types`、`publicsuffix`、`serde_urlencoded`、`version_check`）按文档明示规则展示为 `OR`（且特别注明 `brotli-decompressor` 随包 LICENSE 保留 BSD 条件），其余 221 项逐字一致。 |
| 措辞边界（宽松路径 / 多许可 / `r-efi`） | 通过 | 明确区分「可选择宽松/宽松数据许可路径 226」与「按表达式出现次数另记弱 copyleft 选项 1（`r-efi 7.2.0` 含 `LGPL-2.1-or-later` 可选分支，建议选 MIT 并保留声明）」；单列 `AND` 须同时履行项（`brotli`、`matchit`、`ring`、`unicode-ident`）与 `CDLA-Permissive-2.0` 数据许可（两版 `webpki-roots`）；明确根包 `qqmusic-api 0.1.0` 仍为 `GPL-3.0-or-later`，未越界放行链接或分发。 |
| 未核实项诚实标注 | 通过 | 明确披露无上游历史 `Cargo.lock` 可复原、重解析可能变化、最终桥接工作区须按实际锁与特性复审，且「最终 `.so` 留存、构建脚本嵌入物和逐文件来源未核实」。 |

#### crates.io 独立联网抽查明细（共 12 个，要求 ≥ 8 个）

抽查接口：`https://crates.io/api/v1/crates/<name>/<version>`，结果与补审文档逐项一致：

| # | crate | 版本 | 文档 SPDX | crates.io 实查 `license` | 核对结果 |
|---|---|---|---|---|---|
| 1 | `r-efi` | `7.2.0` | `MIT OR Apache-2.0 OR LGPL-2.1-or-later` | `MIT OR Apache-2.0 OR LGPL-2.1-or-later` | 一致（可选 MIT，未强制 LGPL） |
| 2 | `brotli` | `9.1.6` | `BSD-3-Clause AND MIT` | `BSD-3-Clause AND MIT` | 一致（AND 须同时履行） |
| 3 | `brotli-decompressor` | `6.4.2` | `BSD-3-Clause OR MIT` | `BSD-3-Clause/MIT` | 一致（文档已明示旧式 `/` 按 OR 展示并保留 BSD 声明） |
| 4 | `ring` | `0.17.14` | `Apache-2.0 AND ISC` | `Apache-2.0 AND ISC` | 一致（AND 须同时履行） |
| 5 | `webpki-roots` | `1.0.12` | `CDLA-Permissive-2.0` | `CDLA-Permissive-2.0` | 一致（单列宽松数据许可） |
| 6 | `webpki-roots` | `0.26.11` | `CDLA-Permissive-2.0` | `CDLA-Permissive-2.0` | 一致（单列宽松数据许可） |
| 7 | `unicode-ident` | `1.0.27` | `(MIT OR Apache-2.0) AND Unicode-3.0` | `(MIT OR Apache-2.0) AND Unicode-3.0` | 一致（AND 须同时履行） |
| 8 | `matchit` | `0.7.3` | `MIT AND BSD-3-Clause` | `MIT AND BSD-3-Clause` | 一致（AND 须同时履行） |
| 9 | `icu_normalizer` | `2.4.0` | `Unicode-3.0` | `Unicode-3.0` | 一致 |
| 10 | `wasi` | `0.11.1+wasi-snapshot-preview1` | `Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT` | `Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT` | 一致 |
| 11 | `ryu` | `1.0.23` | `Apache-2.0 OR BSL-1.0` | `Apache-2.0 OR BSL-1.0` | 一致 |
| 12 | `rsa` | `0.10.0` | `MIT OR Apache-2.0` | `MIT OR Apache-2.0` | 一致 |

---

### 2. 接口契约与测试隔离（`SessionBridge.kt`、`FakeSessionBridge.kt`、`BridgeChecks.kt`、`rust-bridge/build.gradle.kts`）

| 核对项 | 结果 | 核查依据 |
|---|---|---|
| 与 `qm-api-rs` 锁定修订 `src/qmc.rs` 公开接口形态相符 | 通过 | 实读 `9ee79d0:src/qmc.rs`：公开入口为 `ekey_decrypt`、`decrypt_qmc`、`decrypt_file`、`decrypt_file_to` 及 `Qmc2Map`/`Qmc2Rc4` 的 `new(&[u8])` 与 `decrypt(&self, data: &[u8], offset: usize) -> Vec<u8>`；`decrypt_in_place` 为内部私有方法，`ekey_decrypt` 返回普通 `Vec<u8>`（非 `Zeroizing`）。`SessionBridge` 以不透明 `MaterialHandle`/`SessionHandle`、非负 `Long` 偏移（含溢出检查）、4 类收敛 `BridgeError` 与显式销毁清零契约做隔离，`T08-BRIDGE-DECISION-DRAFT.md` 如实指出上游公开签名不能证明流式读取器、原地写入、JNI 会话或销毁清零保证。 |
| JNI 声明隔离且默认禁用 | 通过 | `JniPlaceholder` 为 `internal object`；`availability` 用 `by lazy` 仅在显式探测时尝试 `System.loadLibrary("elyms_bridge")`，即便加载成功亦只返回 `LOADED_BUT_DISABLED`；3 个 `external fun` 全部为 `private`，不暴露可调用原生入口，也无自动回退到测试实现。 |
| 生产源集零引用 FAKE | 通过 | 全仓检索确认 `FakeSessionBridge`、`BridgeChecks` 仅位于 `rust-bridge/src/test/kotlin/my/elyms/music/rustbridge/fake/`，`rust-bridge/src/main` 及其他模块 `src/main` 零引用 `fake`。 |
| 无新增依赖的 JVM 契约检查 | 通过 | `rust-bridge/build.gradle.kts` 通过 `JavaExec` 注册 `bridgeChecks` 复用 `testDebugUnitTest` 类路径并挂载依赖，未改动 `gradle.lockfile`；`BridgeChecks.kt` 覆盖 `UNAVAILABLE`、空/外来/已销毁句柄 `INVALID_SESSION`、空/外来/重复销毁幂等与清零回调、负偏移/溢出/空块 `INVALID_INPUT`、边界偏移及 `PROCESSING_FAILED` 后 `finally` 清零销毁。 |

---

### 3. 决策稿（`T08-BRIDGE-DECISION-DRAFT.md`）

| 核对项 | 结果 | 核查依据 |
|---|---|---|
| 与 `DECISION.md` / `SYNTHESIS-DRAFT.md` / `DECISIONS-FINAL.md` 路线口径一致 | 通过 | 推荐继续路线 A（薄桥）、保留路线 C（整 fork）为 K80 真机验证失败后兜底；C 路线显式列明剥离 `amll-android` 并以自研歌词替换；重申不自研解密、禁止在 Kotlin 补算法。 |
| 推翻条件可操作 | 通过 | 与 `SYNTHESIS-DRAFT.md §14` 及 `DECISIONS-FINAL.md P7` 一致：先排除授权/短链/网络/CDN/平台问题，留存 E3 通过、E4 失败、冷热对照、目标与实际时间戳、错误类别及修复复测记录；限时一次修复后两轮独立冷启动复现同一硬失败，或跨代泄露修复后仍复现，才由银拾宣布切换 C；成本超限只提复审，许可阻塞先暂停链接不自动切换。 |
| GPL 义务表述准确（私有自用 vs 公开分发分开） | 通过 | 私有自用限定在「本人使用且未向他人提供副本」按 GPLv3 第 2 条评估并保留来源记录；公开分发按组合程序保守评估，明确「动态链接本身不能证明独立」，按 GPLv3 第 1、2、5、6 条复核源码范围、修改标记、交付方式与实际接收者（即便私仓也须核对接收者）。 |
| 未越权放行链接或分发 | 通过 | 首段、许可段与文末均明确写明「实际链接和分发分别设门禁，不能由本建议稿放行」「当前未核实最终产物，未批准公开分发」「建议稿，供曳尔沐终审，未定案」。 |

---

### 4. 红线核查

| 核对项 | 结果 | 核查依据 |
|---|---|---|
| 无 Rust 源码 / 原生库 / 真实密钥材料混入本仓 | 通过 | 全仓扫描 `.rs` / `.so` / `.a` / `.dylib` / `.dll` / `.jks` / `.keystore` / `.p12` / `Cargo.toml` / `Cargo.lock` 均为 0 个；4 个提交仅含 2 份 Markdown 文档与 `:rust-bridge` Kotlin 契约/测试/Gradle 配置，无任何真实凭据、ekey、音频或二进制产物。 |

---

## 二、阻断项

无（0 个阻断项）。

---

## 三、非阻断建议（后续迭代可择机优化）

1. **决策稿摘要措辞与补审表完全对齐**：`T08-BRIDGE-DECISION-DRAFT.md` 第 19 行「均可走宽松许可路径，r-efi 可选 MIT」建议顺带补注「含 2 个 `CDLA-Permissive-2.0` 宽松数据许可及 4 个需同时履行 `AND` 条款的依赖」，避免阅读摘要时忽略 `AND` 与数据许可的保留声明义务。
2. **`JniPlaceholder` 探测态补充一条 JVM 检查**：`BridgeChecks.kt` 目前未断言无原生库时 `JniPlaceholder.availability == JniPlaceholder.Availability.UNAVAILABLE`，后续可在同文件补一行断言防止加载逻辑回归。
3. **未来真 JNI 签名与并发锁注意**：`JniPlaceholder` 的私有 `external fun` 当前直接以 `SessionHandle` 作为参数，且 `FakeSessionBridge` 以实例级 `@Synchronized` 串行化所有会话；待门禁放行后落地真实原生实现时，建议按会话粒度加锁（满足契约「不同会话可并发」以支撑切档预备），并核对 JNI 边界传参方式（如原生指针句柄映射）以防句柄语义泄漏。
