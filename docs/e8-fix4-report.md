# FIX4 · 0.3.0 首验双症状调查与修复

2026-12-30 CST · 基线 `impl/e8-design@4cc495b` · 本地分支 `silverytail18/rb-codex-fix4`

**已修复的是换票失败时的诊断信息丢失。** 0.3.0 的「扫码流程中断」不能确定失败点。未取得银拾这次请求的真实终态或错误码，无法据此认定登录被版本门控，也无法判定同机回程提示与扫码中断同源。两个真机问题继续跟踪 [第 51、52 项](../design-draft-2026-12-21/OPEN-ISSUES.md)。

## 一、案头证据

### 上游与公开版本

- 在本轮独立 scratch 完整克隆 [YAQMC/qm-api-rs](https://github.com/YAQMC/qm-api-rs)。远端仅 main，HEAD 和我方 Cargo 钉版均为 [0245f09606b559005835724e3af0a83b0afe5cb1](https://github.com/YAQMC/qm-api-rs/commit/0245f09606b559005835724e3af0a83b0afe5cb1)（2026-12-22，Update README.md）。`git rev-list --all --count ^0245f09` 为 0，`git diff 0245f09..origin/main -- src` 为空。login、versioning、MQTT 和换取逻辑均无后续提交可读，不能由此推断上游真实登录一定正常。
- [小米应用商店的 QQ 音乐 Android 页](https://m.app.mi.com/details?id=com.tencent.qqmusic)列出 21.0.7.8，更新日期 2026-12-22。该渠道版本高于简报已核实的库画像 20.9.0.8（ct 11、cv 20090008），无法证明最低可用版本，也不能代替手机 QQ 的版本信息。
- 钉版 `src/context.rs:112–117,196` 的策略字段由默认值初始化。`src/client.rs:150–151,183–220,261–263` 的构造入口未接收策略，内部构造为私有，公开访问器只返回共享借用。没有版本门控证据，未改画像、依赖或解密路径，未启动换版评估。
- 基线 `BridgeQrGateway.kt:46–51` 取桥生成的同机链接（上游 `src/auth.rs:352–367`），`QrLoginScreen.kt:134–137` 通过限定包 `com.tencent.qqmusic` 的 ACTION_VIEW 外跳。这段代码只能确认第一跳。缺少弹出「要用最新版QQ客户端」时的前台包、页面归属、实际回程路径以及同一路径按 UA 对照的证据。简报已核实登录 WebView 未自定义 UA，无法由此推断该页使用我方 WebView。保留 WebView 与深链原状。

### 失败传递图

以下行号均指修复前的 `4cc495b` 和上游 `0245f09`。Rust 桥文件在 `rust-bridge/native/elyms-bridge/src/`，Kotlin 文件按模块 `src/main/kotlin/my/elyms/music/` 下的包定位。

```text
上游 src/modules/login.rs:674–685,764–816,834–866,880–956
  Scanned
  ├─ loginFailed / 输入缺失 → Failure(None) 或直接 Err，可能从未 Exchanging
  └─ CredentialsParsed → Exchanging → Login 写请求
       ├─ cgi_reply.await? 直接 Err → 跳过 validate_result 和 Failure 回调
       └─ validate_result Err → Failure(可选数字码) + 原 Err
                         ↓
桥 login.rs:1039–1049 → mobile_run:976–1025
  mobile_progress:936–954 暂存观察码 → mobile_outcome:959–973 透传 Err
  ├─ failed 事件 → loginPollEvents:734–740 → NativeLoginBindings.kt:341–351
  └─ 负状态 + 错误槽 → loginLastError:743–752 → NativeLoginBindings.kt:403–409,265–280
                         ↓
BridgeQrGateway.kt:54–89,95–119 → 等待 run 取异常，合并事件和错误槽
  ├─ QrEvent(error, code) → QrLoginMachine.kt:212–220 → 普通失败 Interrupted
  ├─ LoginBridgeFailure → QrLoginMachine.kt:242–250 → 其余失败 Interrupted
  └─ AuthStopped → QrLoginMachine.kt:251–252 → ChallengeStopped
                         ↓
QrLoginMachine.kt:151–159 仅保存 issue → QrLoginUiState.kt:260–264 固定标题，无码
```

| 环节 | 基线如何处理错误码 |
| --- | --- |
| 上游 | [login.rs:902–953](https://github.com/YAQMC/qm-api-rs/blob/0245f09606b559005835724e3af0a83b0afe5cb1/src/modules/login.rs#L902-L953) 的回调只对 Login、GlobalApi、CgiApi 提取码。实际 `validate_result`（171–218）把 1000、104401、104400 转为 CredentialExpired，原整数不再是结构化字段。全局非零码可由 `src/modules/mod.rs:120–127 → src/context.rs:751–765,992–1005` 直接返回 GlobalApi。 |
| Rust | `login.rs:252–386,842–854` 以固定文本替换底层消息，Login 为 -13 并保留业务码，GlobalApi 为 -16 但仍保留全局码，HTTP 错误保留状态值。-10 至 -17 是桥类别。观察码非空时覆盖映射码，失败事件与槽携同一值（88–117、902–908、1003–1022）。已进入换票即撤销重订资格。 |
| Kotlin 桥 | `NativeLoginBindings.kt:145–149,265–280,403–409,473–481` 将负状态映射为类别，附单次读取的错误 JSON。`LoginIssueMapping.kt:9–18` 仅解析 code、reason、retryable。到此数字码仍可用。 |
| 网关与状态机 | `BridgeQrGateway.kt:95–119` 优先用事件正码，再看错误槽和状态。仅无异常或 LOGIN_BUSINESS、QR_FLOW 的正 Int 码可转事件。普通业务码在 `QrLoginMachine.kt:220` 经 `businessIssue` 变为枚举，未知码仅余 Unsuccessful。协议类携码仍抛异常，走 242–250，`LoginIssueMapping.kt:31–44` 将其转为 Unexpected。两路均在快照丢失原码。 |
| 例外 | `LoginExchange.kt:65–73` 与 `Classification.kt:15–26` 优先处理限流、地区、设备、账号等停机和过期。拒绝、取消、不可用另有状态。代次变化（`QrLoginMachine.kt:162–175`）、其他异常含候选核验失败（253–255、261–268）也可能产生相同旧标题。 |

## 二、探针就绪

协调者于 2026-12-30 01:18 CST 验证，约 0.8 秒到 QR_READY，生成 419 B 图片，收到 Connected 与 Subscribed。本轮未启动探针。该记录只覆盖出码和订阅，未覆盖扫码确认、换票或候选核验。

## 三、已实现修复

- 修复后 `BridgeQrGateway.kt:98–139` 以实际收到 `exchanging` 为阶段依据。一般换票失败通过 `MobileExchangeFailure` 携带定型 `LoginIssue` 和可选 Long 数字码，`QrLoginMachine.kt:244–247` 复核活动尝试、期限和代次后发布 `QrLoginState.ExchangeFailed`。失败页不带二维码、拉起链接或候选数据。重新开始时清空上次错误码。
- `QrLoginUiState.kt:260–267` 显示「扫码换票失败」和固定分类提示，仅有独立数字码时追加「（错误码 …）」。优先取事件、再取错误槽、最后取可用状态值。不解析底层文案，不展示 0 或 JNI 保留段 -17 至 -10。若服务端数字恰落入该段，现有协议缺少区分来源的标记，本次保守不展示。
- 手动重开或切换驱动仍可用。安全停机、过期、拒绝、取消、组件不可用沿用原终态。仅 Scanned 而尚未进入 Exchanging 的失败不归入换票，成功交付后的候选核验也不归入。未增加自动重试。Rust 仅增宿主测试。

### 合成回归

全量在本轮 scratch 运行，离线复用已备工具链和依赖。Rust 1.100.1 用 `cargo test --offline --locked`，Kotlin 2.0.21 逐模块编译 domain、source-api、rust-bridge、data、source、playback、ui、app。R、BuildConfig 与基于单调时钟的 SystemClock 替身仅用于宿主环境。Kotlin 仅报两处已有恒真条件警告（`InkPlayOrb.kt:181`、`PlayerScreen.kt:368`）。未运行 Gradle，未推送，尚无本分支 Actions 或 APK 结果。

| 套件 | 基线 | 新增 | 实跑通过 | 失败 |
| --- | ---: | ---: | ---: | ---: |
| :data | 220 | 3 | 223 | 0 |
| :ui | 255 | 1 | 256 | 0 |
| :app | 5 | 0 | 5 | 0 |
| BridgeChecks | 17 | 0 | 17 | 0 |
| Rust host | 27 | 1 | 28 | 0 |

- 每套以非零预期数作硬断言。三套 JUnit 先判测试类清单非空，再比对逐套件计数、JUnitCore 的运行数、零失败零忽略及第二次运行的 OK 数。表格按单次计数。BridgeChecks 校验 17 项成功输出，Rust 校验 28 项通过且失败、忽略均为零。
- `BridgeQrGatewayTest` 9 → 12，覆盖有序阶段、事件与错误槽两条取码路径、手动重开清码、直接错误、无有效码和专用终态。原断流用例同步验证换票前最多三次、进入换票后只跑一次。`QrLoginUiStateMapperTest` 10 → 11，验证有码、无码和手动恢复。`tests.rs` 新增一项同时检查回调失败和直接全局错误的事件顺序、错误槽与脱敏。用例中的数字均为合成输入。
- Rust clippy 全目标拒绝警告，JNI 导出符号与工作流清单 19/19 一致，生产与 mock 两种宿主 JNI 冒烟均通过。

## 四、待银拾在场实测

1. 由主会话主持活体扫码，核实 Scanned 之后是否进入 Exchanging，再区分 Failure、直接 Err 和 Exchanged。仅保留阶段、错误类别、数字码与凭据是否存在的布尔值。不要收集响应正文、二维码、链接参数或会话材料。
2. 拣入后由 GitHub Actions 验证并出包，在 REDMI K80 分别复验外机扫码与同机拉起。若仍是「扫码流程中断」，核实是否根本未进入换票或已在核验候选。若出现「扫码换票失败」，记录固定提示和可选错误码，核实没有自动重放。成功路径须到候选归属核验及用户明确确认。
3. 同机复验单独记录触发版本提示时的前台应用和页面先后顺序，区分扫码与 OAuth。只有确定页面由我方 WebView 承载、有 UA 相关证据后才评估调整。版本门控需能指向版本拒绝的明确错误或受控对照，单凭商店版本差不足以下结论。
