# T08 · qm-api-rs 传递依赖许可证补审

**FFI 动态链接的传递依赖层面，未发现必须采用不兼容许可的阻塞项。** 这份清单覆盖本次解析的 226 个依赖版本。根包 qqmusic-api 0.1.0 单列为 GPL-3.0-or-later，仍须遵守 [P10](DECISIONS-FINAL.md) 和[根许可核查](LICENSE-CHECK-qm-api-rs.md)。本轮不链接，未放行分发。

## 证据与边界

[固定修订](https://github.com/YAQMC/qm-api-rs/tree/9ee79d074bd17cc7c4b4057027a11b975f66ae9d) 没有提交 Cargo.lock。YAQMC 当前所查 [消费端锁](https://github.com/YAQMC/YAQMC/blob/91cbe3e0fa2b8cd2b6024f1f5a5d4f357c5ef7e1/Cargo.lock) 指向另一修订 2ebb8d6，故未采用。2026-12-21 在仓外以该库原始 Cargo.toml、默认特性、Cargo 1.100.1 执行 cargo generate-lockfile，锁文件 SHA-256 为 `5b18f2d5ba2d299e21438d038ba54df2de802dd4b9c9dddee04119fcf813868a`。无历史锁可复原，重新解析可能变化。最终桥接工作区须按实际锁和特性复审。

逐项比对 cargo metadata --locked --format-version 1 和锁内包名、版本、crates.io 包 SHA-256。许可证来自对应发布包清单，末列为同版本 docs.rs 清单复查入口。按名称与版本去重，24 个常规直接依赖，另有开发直接依赖 axum，tokio 兼作开发依赖，其余 201 个仅传递引入。旧式 MIT/Apache-2.0 和 brotli-decompressor 的 BSD-3-Clause/MIT 按 Cargo 旧式 OR 展示，后者随包 LICENSE 明列 BSD 条件，交付保留该声明。

用 cargo tree --locked --target aarch64-linux-android 分层，先取 normal,no-proc-macro，再取 normal,build，再加 dev，最后对照 --target all。各行只记优先命中的一类，运行路径也可能参与构建。运行 155，仅构建（含过程宏及其依赖）24，开发增量 9，其他平台生产图 24，其余开发图 14。运行表示普通依赖可达，最终 .so 留存、构建脚本嵌入物和逐文件来源未核实。

## 许可分类与例外

- 按可选择的许可路径统计，宽松或宽松数据许可 226，必须弱 copyleft 0，必须强 copyleft 0，缺失或未知 0。按表达式出现次数另记弱 copyleft 选项 1，GPL 和 AGPL 各 0。
- r-efi 7.2.0 含 LGPL-2.1-or-later 可选分支，建议选 MIT 并保留声明。未发现必须走 LGPL 的依赖。
- AND 要同时履行，关注 brotli、matchit、ring 和 unicode-ident。两个 webpki-roots 版本按 CDLA-Permissive-2.0 单列数据许可，保留许可文本。实际分发须按选定分支收齐版权、许可和适用的 NOTICE，另核根包与组合程序对应源码。

| crate | 解析版本 | 关系 | 用途 | SPDX | 发布包证据 |
|---|---|---|---|---|---|
| adler2 | 2.0.1 | 传 | 运行 | 0BSD OR MIT OR Apache-2.0 | [清单](https://docs.rs/crate/adler2/2.0.1/source/Cargo.toml) |
| aes | 0.8.4 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/aes/0.8.4/source/Cargo.toml) |
| alloc-no-stdlib | 3.0.0 | 传 | 运行 | BSD-3-Clause | [清单](https://docs.rs/crate/alloc-no-stdlib/3.0.0/source/Cargo.toml) |
| alloc-stdlib | 0.3.0 | 传 | 运行 | BSD-3-Clause | [清单](https://docs.rs/crate/alloc-stdlib/0.3.0/source/Cargo.toml) |
| async-compression | 0.4.54 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/async-compression/0.4.54/source/Cargo.toml) |
| async-trait | 0.1.92 | 直 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/async-trait/0.1.92/source/Cargo.toml) |
| atomic-waker | 1.1.2 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/atomic-waker/1.1.2/source/Cargo.toml) |
| autocfg | 1.5.2 | 传 | 构建 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/autocfg/1.5.2/source/Cargo.toml) |
| axum | 0.7.9 | 开发直 | 开发 | MIT | [清单](https://docs.rs/crate/axum/0.7.9/source/Cargo.toml) |
| axum-core | 0.4.5 | 传 | 开发 | MIT | [清单](https://docs.rs/crate/axum-core/0.4.5/source/Cargo.toml) |
| base16ct | 1.0.0 | 传 | 其他开发 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/base16ct/1.0.0/source/Cargo.toml) |
| base64 | 0.22.1 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/base64/0.22.1/source/Cargo.toml) |
| base64 | 0.23.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/base64/0.23.1/source/Cargo.toml) |
| base64ct | 1.8.3 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/base64ct/1.8.3/source/Cargo.toml) |
| bitflags | 2.13.2 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/bitflags/2.13.2/source/Cargo.toml) |
| block-buffer | 0.10.4 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/block-buffer/0.10.4/source/Cargo.toml) |
| block-buffer | 0.12.3 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/block-buffer/0.12.3/source/Cargo.toml) |
| block-padding | 0.3.3 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/block-padding/0.3.3/source/Cargo.toml) |
| brotli | 9.1.6 | 传 | 运行 | BSD-3-Clause AND MIT | [清单](https://docs.rs/crate/brotli/9.1.6/source/Cargo.toml) |
| brotli-decompressor | 6.4.2 | 传 | 运行 | BSD-3-Clause OR MIT | [清单](https://docs.rs/crate/brotli-decompressor/6.4.2/source/Cargo.toml) |
| bumpalo | 3.20.4 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/bumpalo/3.20.4/source/Cargo.toml) |
| byteorder | 1.5.1 | 传 | 运行 | Unlicense OR MIT | [清单](https://docs.rs/crate/byteorder/1.5.1/source/Cargo.toml) |
| bytes | 1.12.2 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/bytes/1.12.2/source/Cargo.toml) |
| cbc | 0.1.2 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cbc/0.1.2/source/Cargo.toml) |
| cc | 1.15.0 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cc/1.15.0/source/Cargo.toml) |
| cfg-if | 1.0.5 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cfg-if/1.0.5/source/Cargo.toml) |
| cfg_aliases | 0.2.2 | 传 | 其他开发 | MIT | [清单](https://docs.rs/crate/cfg_aliases/0.2.2/source/Cargo.toml) |
| chacha20 | 0.10.2 | 传 | 其他开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/chacha20/0.10.2/source/Cargo.toml) |
| cipher | 0.4.4 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cipher/0.4.4/source/Cargo.toml) |
| cmov | 0.5.4 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/cmov/0.5.4/source/Cargo.toml) |
| compression-codecs | 0.4.49 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/compression-codecs/0.4.49/source/Cargo.toml) |
| compression-core | 0.4.34 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/compression-core/0.4.34/source/Cargo.toml) |
| const-oid | 0.10.3 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/const-oid/0.10.3/source/Cargo.toml) |
| cookie | 0.18.4 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cookie/0.18.4/source/Cargo.toml) |
| cookie_store | 0.22.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cookie_store/0.22.1/source/Cargo.toml) |
| cpubits | 0.1.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cpubits/0.1.1/source/Cargo.toml) |
| cpufeatures | 0.2.17 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cpufeatures/0.2.17/source/Cargo.toml) |
| cpufeatures | 0.3.2 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/cpufeatures/0.3.2/source/Cargo.toml) |
| crc32fast | 1.5.6 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/crc32fast/1.5.6/source/Cargo.toml) |
| crypto-bigint | 0.7.12 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/crypto-bigint/0.7.12/source/Cargo.toml) |
| crypto-common | 0.1.7 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/crypto-common/0.1.7/source/Cargo.toml) |
| crypto-common | 0.2.2 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/crypto-common/0.2.2/source/Cargo.toml) |
| crypto-primes | 0.7.2 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/crypto-primes/0.7.2/source/Cargo.toml) |
| ctutils | 0.4.9 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/ctutils/0.4.9/source/Cargo.toml) |
| data-encoding | 2.11.1 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/data-encoding/2.11.1/source/Cargo.toml) |
| der | 0.8.3 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/der/0.8.3/source/Cargo.toml) |
| deranged | 0.5.9 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/deranged/0.5.9/source/Cargo.toml) |
| digest | 0.10.7 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/digest/0.10.7/source/Cargo.toml) |
| digest | 0.11.3 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/digest/0.11.3/source/Cargo.toml) |
| displaydoc | 0.2.7 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/displaydoc/0.2.7/source/Cargo.toml) |
| document-features | 0.2.12 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/document-features/0.2.12/source/Cargo.toml) |
| errno | 0.3.15 | 传 | 开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/errno/0.3.15/source/Cargo.toml) |
| find-msvc-tools | 0.1.18 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/find-msvc-tools/0.1.18/source/Cargo.toml) |
| flate2 | 1.1.11 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/flate2/1.1.11/source/Cargo.toml) |
| form_urlencoded | 1.2.3 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/form_urlencoded/1.2.3/source/Cargo.toml) |
| futures-channel | 0.3.34 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/futures-channel/0.3.34/source/Cargo.toml) |
| futures-core | 0.3.34 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/futures-core/0.3.34/source/Cargo.toml) |
| futures-macro | 0.3.34 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/futures-macro/0.3.34/source/Cargo.toml) |
| futures-sink | 0.3.34 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/futures-sink/0.3.34/source/Cargo.toml) |
| futures-task | 0.3.34 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/futures-task/0.3.34/source/Cargo.toml) |
| futures-util | 0.3.34 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/futures-util/0.3.34/source/Cargo.toml) |
| generic-array | 0.14.7 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/generic-array/0.14.7/source/Cargo.toml) |
| getrandom | 0.2.17 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/getrandom/0.2.17/source/Cargo.toml) |
| getrandom | 0.4.4 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/getrandom/0.4.4/source/Cargo.toml) |
| hex | 0.4.3 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/hex/0.4.3/source/Cargo.toml) |
| hmac | 0.12.1 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/hmac/0.12.1/source/Cargo.toml) |
| hmac | 0.13.0 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/hmac/0.13.0/source/Cargo.toml) |
| http | 1.6.0 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/http/1.6.0/source/Cargo.toml) |
| http-body | 1.1.0 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/http-body/1.1.0/source/Cargo.toml) |
| http-body-util | 0.1.5 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/http-body-util/0.1.5/source/Cargo.toml) |
| httparse | 1.10.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/httparse/1.10.1/source/Cargo.toml) |
| httpdate | 1.0.4 | 传 | 开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/httpdate/1.0.4/source/Cargo.toml) |
| hybrid-array | 0.4.16 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/hybrid-array/0.4.16/source/Cargo.toml) |
| hyper | 1.13.1 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/hyper/1.13.1/source/Cargo.toml) |
| hyper-rustls | 0.27.11 | 传 | 运行 | Apache-2.0 OR ISC OR MIT | [清单](https://docs.rs/crate/hyper-rustls/0.27.11/source/Cargo.toml) |
| hyper-util | 0.1.22 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/hyper-util/0.1.22/source/Cargo.toml) |
| icu_collections | 2.4.0 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/icu_collections/2.4.0/source/Cargo.toml) |
| icu_locale_core | 2.4.0 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/icu_locale_core/2.4.0/source/Cargo.toml) |
| icu_normalizer | 2.4.0 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/icu_normalizer/2.4.0/source/Cargo.toml) |
| icu_normalizer_data | 2.4.0 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/icu_normalizer_data/2.4.0/source/Cargo.toml) |
| icu_properties | 2.4.0 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/icu_properties/2.4.0/source/Cargo.toml) |
| icu_properties_data | 2.4.0 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/icu_properties_data/2.4.0/source/Cargo.toml) |
| icu_provider | 2.4.0 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/icu_provider/2.4.0/source/Cargo.toml) |
| idna | 1.1.0 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/idna/1.1.0/source/Cargo.toml) |
| idna_adapter | 1.2.2 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/idna_adapter/1.2.2/source/Cargo.toml) |
| inout | 0.1.4 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/inout/0.1.4/source/Cargo.toml) |
| ipnet | 2.12.3 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/ipnet/2.12.3/source/Cargo.toml) |
| itoa | 1.0.19 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/itoa/1.0.19/source/Cargo.toml) |
| js-sys | 0.3.107 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/js-sys/0.3.107/source/Cargo.toml) |
| libc | 0.2.192 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/libc/0.2.192/source/Cargo.toml) |
| litemap | 0.8.3 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/litemap/0.8.3/source/Cargo.toml) |
| litrs | 1.1.0 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/litrs/1.1.0/source/Cargo.toml) |
| log | 0.4.35 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/log/0.4.35/source/Cargo.toml) |
| lru-slab | 0.1.3 | 传 | 其他开发 | MIT OR Apache-2.0 OR Zlib | [清单](https://docs.rs/crate/lru-slab/0.1.3/source/Cargo.toml) |
| matchit | 0.7.3 | 传 | 开发 | MIT AND BSD-3-Clause | [清单](https://docs.rs/crate/matchit/0.7.3/source/Cargo.toml) |
| md-5 | 0.10.6 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/md-5/0.10.6/source/Cargo.toml) |
| memchr | 2.8.4 | 传 | 运行 | Unlicense OR MIT | [清单](https://docs.rs/crate/memchr/2.8.4/source/Cargo.toml) |
| mime | 0.3.18 | 传 | 开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/mime/0.3.18/source/Cargo.toml) |
| miniz_oxide | 0.9.1 | 传 | 运行 | MIT OR Zlib OR Apache-2.0 | [清单](https://docs.rs/crate/miniz_oxide/0.9.1/source/Cargo.toml) |
| mio | 1.2.6 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/mio/1.2.6/source/Cargo.toml) |
| num-conv | 0.2.2 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/num-conv/0.2.2/source/Cargo.toml) |
| num-traits | 0.2.19 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/num-traits/0.2.19/source/Cargo.toml) |
| once_cell | 1.21.4 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/once_cell/1.21.4/source/Cargo.toml) |
| pem-rfc7468 | 1.0.0 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/pem-rfc7468/1.0.0/source/Cargo.toml) |
| percent-encoding | 2.3.2 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/percent-encoding/2.3.2/source/Cargo.toml) |
| pin-project-lite | 0.2.19 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/pin-project-lite/0.2.19/source/Cargo.toml) |
| pkcs1 | 0.8.0 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/pkcs1/0.8.0/source/Cargo.toml) |
| pkcs8 | 0.11.0 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/pkcs8/0.11.0/source/Cargo.toml) |
| potential_utf | 0.1.6 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/potential_utf/0.1.6/source/Cargo.toml) |
| powerfmt | 0.2.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/powerfmt/0.2.1/source/Cargo.toml) |
| ppv-lite86 | 0.2.21 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/ppv-lite86/0.2.21/source/Cargo.toml) |
| proc-macro2 | 1.0.107 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/proc-macro2/1.0.107/source/Cargo.toml) |
| psl-types | 2.0.11 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/psl-types/2.0.11/source/Cargo.toml) |
| publicsuffix | 2.3.0 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/publicsuffix/2.3.0/source/Cargo.toml) |
| quick-xml | 0.41.0 | 直 | 运行 | MIT | [清单](https://docs.rs/crate/quick-xml/0.41.0/source/Cargo.toml) |
| quinn | 0.11.12 | 传 | 其他开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/quinn/0.11.12/source/Cargo.toml) |
| quinn-proto | 0.11.19 | 传 | 其他开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/quinn-proto/0.11.19/source/Cargo.toml) |
| quinn-udp | 0.5.16 | 传 | 其他开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/quinn-udp/0.5.16/source/Cargo.toml) |
| quote | 1.0.47 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/quote/1.0.47/source/Cargo.toml) |
| r-efi | 7.2.0 | 传 | 其他平台 | MIT OR Apache-2.0 OR LGPL-2.1-or-later | [清单](https://docs.rs/crate/r-efi/7.2.0/source/Cargo.toml) |
| rand | 0.10.5 | 传 | 其他开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rand/0.10.5/source/Cargo.toml) |
| rand | 0.8.8 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rand/0.8.8/source/Cargo.toml) |
| rand_chacha | 0.3.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rand_chacha/0.3.1/source/Cargo.toml) |
| rand_core | 0.10.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rand_core/0.10.1/source/Cargo.toml) |
| rand_core | 0.6.4 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rand_core/0.6.4/source/Cargo.toml) |
| rand_pcg | 0.10.3 | 传 | 其他开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rand_pcg/0.10.3/source/Cargo.toml) |
| reqwest | 0.12.28 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/reqwest/0.12.28/source/Cargo.toml) |
| ring | 0.17.14 | 传 | 运行 | Apache-2.0 AND ISC | [清单](https://docs.rs/crate/ring/0.17.14/source/Cargo.toml) |
| rsa | 0.10.0 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rsa/0.10.0/source/Cargo.toml) |
| rustc-hash | 2.1.5 | 传 | 其他开发 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/rustc-hash/2.1.5/source/Cargo.toml) |
| rustls | 0.23.49 | 传 | 运行 | Apache-2.0 OR ISC OR MIT | [清单](https://docs.rs/crate/rustls/0.23.49/source/Cargo.toml) |
| rustls-pki-types | 1.16.0 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rustls-pki-types/1.16.0/source/Cargo.toml) |
| rustls-webpki | 0.103.17 | 传 | 运行 | ISC | [清单](https://docs.rs/crate/rustls-webpki/0.103.17/source/Cargo.toml) |
| rustversion | 1.0.23 | 传 | 开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/rustversion/1.0.23/source/Cargo.toml) |
| ryu | 1.0.23 | 传 | 运行 | Apache-2.0 OR BSL-1.0 | [清单](https://docs.rs/crate/ryu/1.0.23/source/Cargo.toml) |
| serde | 1.0.230 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/serde/1.0.230/source/Cargo.toml) |
| serde_core | 1.0.230 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/serde_core/1.0.230/source/Cargo.toml) |
| serde_derive | 1.0.230 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/serde_derive/1.0.230/source/Cargo.toml) |
| serde_json | 1.0.157 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/serde_json/1.0.157/source/Cargo.toml) |
| serde_path_to_error | 0.1.20 | 传 | 开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/serde_path_to_error/0.1.20/source/Cargo.toml) |
| serde_urlencoded | 0.7.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/serde_urlencoded/0.7.1/source/Cargo.toml) |
| serdect | 0.4.3 | 传 | 其他开发 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/serdect/0.4.3/source/Cargo.toml) |
| sha1 | 0.10.7 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/sha1/0.10.7/source/Cargo.toml) |
| sha2 | 0.11.3 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/sha2/0.11.3/source/Cargo.toml) |
| shlex | 2.0.1 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/shlex/2.0.1/source/Cargo.toml) |
| signal-hook-registry | 1.4.9 | 传 | 开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/signal-hook-registry/1.4.9/source/Cargo.toml) |
| signature | 3.0.0 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/signature/3.0.0/source/Cargo.toml) |
| simd-adler32 | 0.3.10 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/simd-adler32/0.3.10/source/Cargo.toml) |
| slab | 0.4.12 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/slab/0.4.12/source/Cargo.toml) |
| smallvec | 1.16.7 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/smallvec/1.16.7/source/Cargo.toml) |
| socket2 | 0.6.7 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/socket2/0.6.7/source/Cargo.toml) |
| spki | 0.8.1 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/spki/0.8.1/source/Cargo.toml) |
| stable_deref_trait | 1.2.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/stable_deref_trait/1.2.1/source/Cargo.toml) |
| subtle | 2.6.1 | 传 | 运行 | BSD-3-Clause | [清单](https://docs.rs/crate/subtle/2.6.1/source/Cargo.toml) |
| syn | 2.0.119 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/syn/2.0.119/source/Cargo.toml) |
| syn | 3.0.10 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/syn/3.0.10/source/Cargo.toml) |
| sync_wrapper | 1.0.3 | 传 | 运行 | Apache-2.0 | [清单](https://docs.rs/crate/sync_wrapper/1.0.3/source/Cargo.toml) |
| synstructure | 0.14.0 | 传 | 构建 | MIT | [清单](https://docs.rs/crate/synstructure/0.14.0/source/Cargo.toml) |
| thiserror | 1.0.69 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/thiserror/1.0.69/source/Cargo.toml) |
| thiserror | 2.0.21 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/thiserror/2.0.21/source/Cargo.toml) |
| thiserror-impl | 1.0.69 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/thiserror-impl/1.0.69/source/Cargo.toml) |
| thiserror-impl | 2.0.21 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/thiserror-impl/2.0.21/source/Cargo.toml) |
| time | 0.3.55 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/time/0.3.55/source/Cargo.toml) |
| time-core | 0.1.9 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/time-core/0.1.9/source/Cargo.toml) |
| time-macros | 0.2.32 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/time-macros/0.2.32/source/Cargo.toml) |
| tinystr | 0.8.5 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/tinystr/0.8.5/source/Cargo.toml) |
| tinyvec | 1.13.3 | 传 | 其他开发 | Zlib OR Apache-2.0 OR MIT | [清单](https://docs.rs/crate/tinyvec/1.13.3/source/Cargo.toml) |
| tokio | 1.55.0 | 直+开发 | 运行 | MIT | [清单](https://docs.rs/crate/tokio/1.55.0/source/Cargo.toml) |
| tokio-macros | 2.7.2 | 传 | 构建 | MIT | [清单](https://docs.rs/crate/tokio-macros/2.7.2/source/Cargo.toml) |
| tokio-rustls | 0.26.6 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/tokio-rustls/0.26.6/source/Cargo.toml) |
| tokio-tungstenite | 0.24.0 | 直 | 运行 | MIT | [清单](https://docs.rs/crate/tokio-tungstenite/0.24.0/source/Cargo.toml) |
| tokio-util | 0.7.20 | 直 | 运行 | MIT | [清单](https://docs.rs/crate/tokio-util/0.7.20/source/Cargo.toml) |
| tower | 0.5.3 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/tower/0.5.3/source/Cargo.toml) |
| tower-http | 0.6.11 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/tower-http/0.6.11/source/Cargo.toml) |
| tower-layer | 0.3.3 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/tower-layer/0.3.3/source/Cargo.toml) |
| tower-service | 0.3.3 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/tower-service/0.3.3/source/Cargo.toml) |
| tracing | 0.1.45 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/tracing/0.1.45/source/Cargo.toml) |
| tracing-core | 0.1.37 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/tracing-core/0.1.37/source/Cargo.toml) |
| try-lock | 0.2.5 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/try-lock/0.2.5/source/Cargo.toml) |
| tungstenite | 0.24.0 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/tungstenite/0.24.0/source/Cargo.toml) |
| typenum | 1.20.1 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/typenum/1.20.1/source/Cargo.toml) |
| unicode-ident | 1.0.27 | 传 | 构建 | (MIT OR Apache-2.0) AND Unicode-3.0 | [清单](https://docs.rs/crate/unicode-ident/1.0.27/source/Cargo.toml) |
| untrusted | 0.9.0 | 传 | 运行 | ISC | [清单](https://docs.rs/crate/untrusted/0.9.0/source/Cargo.toml) |
| url | 2.5.9 | 直 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/url/2.5.9/source/Cargo.toml) |
| utf-8 | 0.7.6 | 传 | 运行 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/utf-8/0.7.6/source/Cargo.toml) |
| utf8_iter | 1.1.0 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/utf8_iter/1.1.0/source/Cargo.toml) |
| utf_types | 1.0.0 | 传 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/utf_types/1.0.0/source/Cargo.toml) |
| uuid | 1.26.1 | 直 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/uuid/1.26.1/source/Cargo.toml) |
| version_check | 0.9.5 | 传 | 构建 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/version_check/0.9.5/source/Cargo.toml) |
| want | 0.3.2 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/want/0.3.2/source/Cargo.toml) |
| wasi | 0.11.1+wasi-snapshot-preview1 | 传 | 其他平台 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT | [清单](https://docs.rs/crate/wasi/0.11.1+wasi-snapshot-preview1/source/Cargo.toml) |
| wasm-bindgen | 0.2.130 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/wasm-bindgen/0.2.130/source/Cargo.toml) |
| wasm-bindgen-futures | 0.4.80 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/wasm-bindgen-futures/0.4.80/source/Cargo.toml) |
| wasm-bindgen-macro | 0.2.130 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/wasm-bindgen-macro/0.2.130/source/Cargo.toml) |
| wasm-bindgen-macro-support | 0.2.130 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/wasm-bindgen-macro-support/0.2.130/source/Cargo.toml) |
| wasm-bindgen-shared | 0.2.130 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/wasm-bindgen-shared/0.2.130/source/Cargo.toml) |
| web-sys | 0.3.107 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/web-sys/0.3.107/source/Cargo.toml) |
| web-time | 1.1.0 | 传 | 其他开发 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/web-time/1.1.0/source/Cargo.toml) |
| webpki-roots | 0.26.11 | 传 | 运行 | CDLA-Permissive-2.0 | [清单](https://docs.rs/crate/webpki-roots/0.26.11/source/Cargo.toml) |
| webpki-roots | 1.0.12 | 传 | 运行 | CDLA-Permissive-2.0 | [清单](https://docs.rs/crate/webpki-roots/1.0.12/source/Cargo.toml) |
| windows-link | 0.101.0 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows-link/0.101.0/source/Cargo.toml) |
| windows-link | 0.2.1 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows-link/0.2.1/source/Cargo.toml) |
| windows-sys | 0.52.0 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows-sys/0.52.0/source/Cargo.toml) |
| windows-sys | 0.61.2 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows-sys/0.61.2/source/Cargo.toml) |
| windows-targets | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows-targets/0.52.6/source/Cargo.toml) |
| windows_aarch64_gnullvm | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_aarch64_gnullvm/0.52.6/source/Cargo.toml) |
| windows_aarch64_msvc | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_aarch64_msvc/0.52.6/source/Cargo.toml) |
| windows_i686_gnu | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_i686_gnu/0.52.6/source/Cargo.toml) |
| windows_i686_gnullvm | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_i686_gnullvm/0.52.6/source/Cargo.toml) |
| windows_i686_msvc | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_i686_msvc/0.52.6/source/Cargo.toml) |
| windows_x86_64_gnu | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_x86_64_gnu/0.52.6/source/Cargo.toml) |
| windows_x86_64_gnullvm | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_x86_64_gnullvm/0.52.6/source/Cargo.toml) |
| windows_x86_64_msvc | 0.52.6 | 传 | 其他平台 | MIT OR Apache-2.0 | [清单](https://docs.rs/crate/windows_x86_64_msvc/0.52.6/source/Cargo.toml) |
| writeable | 0.6.4 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/writeable/0.6.4/source/Cargo.toml) |
| yoke | 0.8.4 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/yoke/0.8.4/source/Cargo.toml) |
| yoke-derive | 0.8.4 | 传 | 构建 | Unicode-3.0 | [清单](https://docs.rs/crate/yoke-derive/0.8.4/source/Cargo.toml) |
| zerocopy | 0.8.66 | 传 | 运行 | BSD-2-Clause OR Apache-2.0 OR MIT | [清单](https://docs.rs/crate/zerocopy/0.8.66/source/Cargo.toml) |
| zerocopy-derive | 0.8.66 | 传 | 其他平台 | BSD-2-Clause OR Apache-2.0 OR MIT | [清单](https://docs.rs/crate/zerocopy-derive/0.8.66/source/Cargo.toml) |
| zerofrom | 0.1.8 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/zerofrom/0.1.8/source/Cargo.toml) |
| zerofrom-derive | 0.1.8 | 传 | 构建 | Unicode-3.0 | [清单](https://docs.rs/crate/zerofrom-derive/0.1.8/source/Cargo.toml) |
| zeroize | 1.9.2 | 直 | 运行 | Apache-2.0 OR MIT | [清单](https://docs.rs/crate/zeroize/1.9.2/source/Cargo.toml) |
| zerotrie | 0.2.5 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/zerotrie/0.2.5/source/Cargo.toml) |
| zerovec | 0.11.9 | 传 | 运行 | Unicode-3.0 | [清单](https://docs.rs/crate/zerovec/0.11.9/source/Cargo.toml) |
| zerovec-derive | 0.11.7 | 传 | 构建 | Unicode-3.0 | [清单](https://docs.rs/crate/zerovec-derive/0.11.7/source/Cargo.toml) |
| zlib-rs | 0.6.10 | 传 | 其他开发 | Zlib | [清单](https://docs.rs/crate/zlib-rs/0.6.10/source/Cargo.toml) |
| zmij | 1.0.23 | 传 | 运行 | MIT | [清单](https://docs.rs/crate/zmij/1.0.23/source/Cargo.toml) |
