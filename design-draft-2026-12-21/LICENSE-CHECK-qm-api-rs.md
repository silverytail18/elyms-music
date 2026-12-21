# M0-L · qm-api-rs 锁定修订许可证核查

**许可证类型已核清，结论为 `GPL-3.0-or-later`。** 核查对象为 https://github.com/YAQMC/qm-api-rs 的 `9ee79d074bd17cc7c4b4057027a11b975f66ae9d`。以下上游事实来自协调者直接读取原文的记录，本次离线整理，未独立联网复验。项目处理意见依据 DECISIONS-FINAL P10、SYNTHESIS-DRAFT §8 和 DIVISION-FINAL 的 P10 放行边界。

## 锁定与许可依据

- YAQMC 的 `Cargo.lock` 将 `qqmusic-api 0.1.0` 的来源锁为 `git+https://github.com/YAQMC/qm-api-rs.git?rev=9ee79d074bd17cc7c4b4057027a11b975f66ae9d`，其 `crates/yaqmc-provider-qqmusic/Cargo.toml` 指定相同修订。
- 该修订根目录 `LICENSE` 为 GNU General Public License Version 3（2007 年 6 月 29 日）全文。`Cargo.toml` 声明包名 `qqmusic-api`、版本 `0.1.0`、edition 2021、rust-version 1.88、上述仓库地址及 `license = "GPL-3.0-or-later"`。“或更高版本”依据包清单的明确声明。
- 早期核查覆盖 `7d0f6e1`，记录为 GPL-3.0-or-later。两仓的第三方声明副本分别记载 `1dbbf0b` 和 `7d0f6e1`，均与锁定值不同。这是来源台账的修订号偏差，本次已依据锁定修订自身的两份文件消除许可类型疑问。

## 第三方声明与依赖范围

该修订 `THIRD_PARTY_NOTICES.md` 记载，QMC/mflac 行为参考 MIT 项目 `gongjiehong/QMCDecode`（`aea76301a08678100ec677cb61a8458bc75662ec`）独立重写，未直接纳入上游文件。`QMCipher.swift`、`QMCKeyDecoder.swift`、`TeaCipher.swift` 对应 `src/qmc.rs`。声明还列出用于 QQ 歌词 XML 解码的 quick-xml 0.41.0（MIT）。这些来源声明不能用于推定整包适用 MIT。

`Cargo.toml` 的直接依赖版本要求如下，版本要求与最终解析版本须分开看待。

```text
reqwest 0.12, tokio 1, tokio-util 0.7, async-trait 0.1, url 2,
serde 1, serde_json 1, sha1 0.10, hmac 0.12, md-5 0.10, rand 0.8,
uuid ~1.26.0, base64 0.22, thiserror 2, hex 0.4, rsa 0.10.0,
aes 0.8, cbc 0.1, cipher 0.4, flate2 1, quick-xml 0.41,
tokio-tungstenite 0.24, futures-util 0.3, zeroize 1
```

开发依赖为 axum 0.7。

## 门禁与分发影响

- **M0** 许可证类型事实核查已完成，当前私有自用可继续 M0 其余工作及后续无需 Rust 链接的工作。此结论只覆盖该核查项，S0 仍须满足其余验收条件。按分工，实际链接属于后续 T08，M0 的 `:rust-bridge` 仅保留接口，不链接实现。
- **分发前** FFI 或动态链接均不豁免 GPL 义务。私有仓库的可见性不能代替对实际接收者和分发范围的审查。若考虑公开分发，须先按实际组合与打包结果复核 GPL 许可、声明保留和向接收者提供对应源码的义务，做法务级复核，交银拾裁决该锁定修订的对应源码范围、整 App 许可证策略及是否公开分发。当前未放行公开分发。

## 尚未逐项核实

- 未独立验证第三方声明所述重写过程及来源文件，未核实完整解析依赖树，未逐项审计各直接依赖、开发依赖及其传递依赖的许可证。
- 未核实该精确修订及最终组合产物的对应源码清单与完整性，未验证任何实际分发包的合规性。
