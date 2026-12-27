# 路线 B（登录层换源）Phase 0 · 可行性与设计尖峰报告

> 阶段：登录协议层整体改建到 qm-api-rs 的 `qqmusic_api`（银拾 2026-12-27 拍板路线 B）。
> 本任（第十七任协调）范围：只做可行性核实与设计，**不写产品实现代码**。做完停手，待曳尔沐复核与银拾对 §5 分叉拍板后再开 Phase 1。
> 证据口径：【钉版源码】= 在 qm-api-rs@`9ee79d074bd17cc7c4b4057027a11b975f66ae9d`（我方薄桥现行锁定修订）克隆源码逐行读到；【上游 HEAD】= 同仓 `0245f09`（钉版后 +6 提交）；【我方源码】= impl/e8-design@`7907c67` 逐行读到；【调研】= LOGIN-RESEARCH-2026-12-27.md 的源码级结论。
> 本报告不含任何真实凭据、cookie 或账号信息。

---

## 0. 结论速览

1. **可行，且比预想更可行**：钉版 `qqmusic_api` 的登录面几乎全覆盖——移动扫码（CreateQRCode + MQTT + 库内换票）、authorize.html 深链构造、OAuth 授权 URL/回调契约/换票门面、ptlogin 全链（出码/轮询/check_sig/authorize/换票，含 yakult 级严格校验）、loginMode=2 刷新、GetLoginUserInfo 探活、全套错误码表，全部【钉版源码】实证存在且为公开 API。真正「库缺需自补」的只有两处长尾（MQTT 节点迁移跟随需专项核验、移动 MQTT 在钉版无显式取消令牌参数）。
2. **意外收获**：钉版已自带宿主门面模块 `src/auth.rs`（其模块注释明示「attempt 所有权与持久化归宿主、协议与 wire cookie 归库」），与我方「Kotlin 只保留 UI 与状态机外壳」的分工天然同构，JNI 扩面可直接照门面形状设计，不必碰 `LoginApi` 的内部方法群。
3. **版本差只有 6 个提交，但其中 3 个正落在路线 B 表面上**（ptuiCB 解析、MQTT TLS、桌面 MQTT 扫码）——Phase 1 第一单应做「钉版上调评估」，见 §2。
4. **.so 进签名包推荐方案甲**（sign 链的 candidate 作业内增交叉编译步），见 §5；此分叉须银拾拍板，本报告不自选。
5. **老会话可直接接管**（QQ 型）：我方落存 11 字段与库 `Credential` 逐项对齐，缺失的 `expired_at` 可由 CreateTime+ExpiresIn 精确重算（与库内换票收口算法同式），见 §6。

---

## 1. 覆盖核实结论表（钉版 qm-api-rs@9ee79d0）

| # | 登录面 | 结论 | 钉版证据（文件:入口） | 备注 |
|---|---|---|---|---|
| 1 | 移动扫码出码 CreateQRCode | ✅ 库已有 | `modules/login.rs:591 get_mobile_qr` | comm={ct:23,cv:0} + 版本参数由库组装；返回 PNG 字节 + qrcodeID |
| 2 | 移动扫码 MQTT 订阅/事件 | ✅ 库已有 | `modules/login.rs:659 checking_mobile_qrcode_observed` + `mqtt.rs` | WSS `mu.y.qq.com/ws/handshake`、topic `management.qrcode_login/<id>`、keep-alive 45s、观察者事件（Connected/Subscribed/Scanned/…/Exchanged/Refused/Expired/Failure{code}）；总时限为整单生命周期、不因中间消息重置（与我方 FIX3 口径一致，时限值由宿主传参） |
| 3 | 移动扫码换票（Login, tmeLoginType=6） | ✅ 库已有（库内完成） | `modules/login.rs` `handle_mobile_message` cookies 分支 | cookies 事件后库内直接换票并校验，宿主只收最终 `Credential`；loginType 落存取服务端返回（不落 6，与调研 ④.1 的 QMusicWatch 坑对齐） |
| 4 | authorize.html 同机深链 | ✅ 库已有（构造侧） | `auth.rs:358 mobile_qr_launch_url` | 库只负责拼链 + 标识符校验（非空/≤512B/无控制字符）；**拉起 QQ 音乐 App 是宿主职责**（Kotlin Intent），与 YAQMC 形态一致 |
| 5 | OAuth 授权 URL 构造（移动式样） | ✅ 库已有 | `modules/login.rs:242 build_oauth_mobile_authorize_url` | client_id=100497308、redirect_uri 与我方现行逐字一致；state 强制 32 位 hex（我方现行 nonce 须改 32hex 形态，属适配项非缺口） |
| 6 | OAuth 回调契约 | ✅ 库已有 | `auth.rs:321 oauth_callback_contract` / `:334 oauth_callback_url_prefix` | host/path/login_type/surl 由库出口，我方 WebView 回调校验改读契约、消除双处字面量漂移 |
| 7 | OAuth 换票（QQLogin, tmeLoginType=2） | ✅ 库已有（门面） | `auth.rs:51 exchange_oauth_code` | 入参为宿主提供的 code + **本 attempt 专属 cookie_header** + 可选 gtk + CancellationToken；含身份一致性校验、cookie 收口、expires 计算（24h 兜底与调研 ④.2 的 yakult 口径同源）；底层组装器 `build_oauth_code_exchange_request` 为 `pub(crate)`——宿主**不能**绕过门面自组装，此为优点（协议字面量单点维护） |
| 8 | ptlogin 出码/轮询（第二驱动） | ✅ 库已有（两套实现） | `modules/login.rs:493 get_qq_qr` / `:626 check_qrcode`；`auth.rs:416 create_desktop_qr` / `:497 poll_desktop_qr` | 门面版把 check_sig→authorize→code→换票全链收在一次 poll 调用内，逐跳端点/参数严格校验（check_sig 必须 302 到 login_jump、authorize 回调四键精确匹配、code 恰一个且形态受限），即调研所述 yakult 加固口径的库内实现；**推荐 JNI 只接门面版**（见 §2 的钉版解析缺陷与处置） |
| 9 | loginMode=2 静默刷新 | ✅ 库已有 | `modules/login.rs:398 refresh_credential`；`credential_store.rs:295 refresh` / `:361 ensure_current` | loginType=1/2 两套参数组装与调研 ④.3 逐项一致；失败映射为类型化 `CredentialRefresh` 错误；CredentialStore 另有过期判定 + 刷新编排可作策略参考（我方落存仍归自家 vault，不引其明文文件后端） |
| 10 | GetLoginUserInfo 探活 | ✅ 库已有 | `modules/login.rs:321 check_expired` | 非 Web 平台走 GetLoginUserInfo；仅 1000/104401/104400 判过期，未知码透传为错误（防误判口径与调研 ⑤#3 一致） |
| 11 | 错误码表 | ✅ 库已有 | `modules/login.rs:176 validate_result` + `models/login.rs LOGIN_ERROR_CODES` + `error.rs` 类型化错误 | 与调研 ④.5 表逐项吻合（1000/104401/104400 过期、20277/20278 受限、20279 设备上限、20450 封禁、104604 限流、20271/20272/20274…）；JNI 侧映射到结构化错误 JSON 即可支撑我方失败反馈细化（差距表 #15） |
| 12 | 微信扫码（qrconnect 长轮询） | ✅ 库已有（超出本期范围） | `modules/login.rs:532 get_wx_qr` / `check_wx_qr` | 我方只做 QQ 账号，列此仅备查，不进 Phase 1–6 |
| 13 | 手机号 + 短信登录 | ✅ 库已有（超出本期范围） | `modules/login.rs:1161 send_authcode` / `:1206 phone_authorize` | 调研路线 C 的备选兜底路；路线 B 本期不开，库面现成、将来可低成本接入 |
| 14 | MQTT 节点迁移跟随 | ⚠️ 库有但需 Phase 1 专项核验 | `mqtt.rs` connect 含握手重定向跟随环 | 钉版是否把迁移限制在官方 TLS 域内（QMusicWatch 口径）未在本任逐行坐实；我方现行网关同样未处理（差距表 #8）。列 Phase 1 核验项，不阻塞主链 |
| 15 | 移动 MQTT 取消语义 | ⚠️ 库有但接口形态不合 | `checking_mobile_qrcode_observed` 签名无 CancellationToken（对比 auth 门面函数均有） | 钉版取消只能靠宿主侧 drop future / 中止任务实现；连接与在飞请求在 drop 时的实际收尾（socket 关闭、迟到事件不回灌）须 Phase 1 实测。JNI 设计按「attempt 销毁 = 任务中止 + 代次丢弃迟到结果」兜底（§3.4） |
| 16 | 会话恢复租约（YAQMC 的 24h 复验租约等策略） | ❌ 库缺（属策略层，本就不该在库内） | — | 恢复/刷新触发策略归 Kotlin 侧 AccountRuntime 按调研 ④.3 规格实现（到期前主动刷新、业务报错被动刷新、加锁防双刷、刷新前重读最新存储、落盘成功才算轮换），库只提供 refresh/check_expired 原语。此项不算缺口，属分工归位 |

**总评**：16 项中 13 项库已有、2 项形态需适配（#14/#15）、1 项策略层归位（#16）。路线 B 的工作量重心因此**不在协议实现，而在 JNI 桥面、Kotlin 状态机外壳重接与真机回归**——与调研报告对路线 B「工作量大」的预估相比，协议侧风险显著低于预期，桥面与回归仍是主要成本。

---

## 2. 上游版本差（钉版 9ee79d0 → HEAD 0245f09，共 +6 提交）

| 提交 | 内容 | 与路线 B 的关系 |
|---|---|---|
| `2ebb8d6` fix(auth) | ptuiCB 解析放宽：真实端点响应可省略结尾分号，钉版解析器强制要求 `);` 结尾 | **直接命中**：钉版 `auth::poll_desktop_qr` 对现行真实响应会解析失败；`LoginApi::check_qq_qr` 用另一套提取逻辑、不受此影响 |
| `5347587` fix(mqtt) | MQTT 改显式 ring Rustls 连接器（钉版用 tokio-tungstenite 默认连接器，依赖进程级 CryptoProvider 可解析） | **直接命中**：Android/JNI 环境下默认 provider 解析是已知脆弱点；移动扫码 MQTT 是路线 B 主链 |
| `a5ed3f0` feat(login) | 新增桌面 PC MQTT 扫码驱动（login.rs +175 行） | 增益项：多一条已验证驱动，非必需 |
| `840d584` feat(discovery) | 发现页卡片目标解析 | 无关 |
| `23b0ea5` / `0245f09` | 文档/README | 无关 |

**处置建议（Phase 1 第一单，不在本任执行）**：做「钉版上调评估单」——把桥锁定修订由 9ee79d0 上调至 0245f09，跑全量桥回归（解密契约测试、Native Bridge 双作业、合成密文向量往返）确认解密面无回归后定版；若回归不过，退守钉版 + ptlogin 走 `LoginApi` 路径、MQTT TLS 在桥层显式安装 ring provider 的方案。上调的收益（两处主链修复 + 一条新驱动）明显大于其 diff 体量（登录相关约 +200 行），本任倾向推荐上调，但**须以解密回归实测为准**，不预断。

另注一处口径修正：调研报告称 qqmusic_api 为「luren-dc/QQMusicApi 的 Rust 移植」；钉版 crate 自述为「独立实现、协议参考 L-1124/QQMusicApi + 桌面互操作」。两者同属一个协议家族、端点与参数逐项同构（本任已逐项核对），不影响路线 B 成立，但后续文档引用上游来源时以 crate 自述为准。

---

## 3. JNI 扩面设计

### 3.1 设计原则

1. **只接门面，不接内部**：JNI 只调 `auth.rs` 门面函数 + `LoginApi` 的三个原语（`refresh_credential` / `check_expired` / `get_mobile_qr` + `checking_mobile_qrcode_observed` / `build_oauth_mobile_authorize_url`），不暴露 `build_oauth_code_exchange_request` 等 `pub(crate)` 内部（也无从暴露）。
2. **vault 唯一真相**：桥内不持久化任何会话。`Client` 按 attempt/按调用构造、凭据逐调用显式传入传出（JSON），Kotlin 侧 AccountVault 仍是唯一落存与代次权威；库内 `CredentialStore` 不启用（其明文文件后端与我方加密 vault 口径冲突）。
3. **沿用现行桥惯例**：句柄（jlong 编号）+ 状态码 + catch_unwind 边界 + 零指针传出；登录面使用**独立注册表与独立状态码段**，与解密面互不相识（§4）。
4. **秘密不出 Rust**：ptlogin 的 qrsig 只存 Rust attempt 槽内、Kotlin 永不持有（比现行 Kotlin 实现更收敛）；Credential/cookie 以 JSON 字符串过桥，Kotlin 侧沿用既有密封路径落存、不新增明文落点；Rust 侧对 code/cookie 入参用 `Zeroizing` 包裹（沿用现行 lib.rs 惯例）。

### 3.2 新增 API 面清单（草案，`NativeLoginBindings`，与 `NativeBindings` 同 .so 并列）

| 函数（草案名） | 签名草案 | 语义 | 驱动侧 |
|---|---|---|---|
| `loginAttemptCreate` | `() -> Long` | 分配 attempt 槽（CancellationToken + 事件队列 + 可选 ptlogin 秘密槽），返回编号（>0）或负状态码 | — |
| `loginAttemptCancel` | `(attempt: Long) -> Long` | 触发该 attempt 的 CancellationToken；MQTT 在飞任务由运行时中止（§3.4） | — |
| `loginAttemptDestroy` | `(attempt: Long) -> Long` | 注销槽并清零秘密材料；迟到结果按 attempt 编号+代次丢弃 | — |
| `loginPollEvents` | `(attempt: Long) -> String` | 非阻塞抽干事件队列，返回 JSON 数组（事件枚举见 3.3）；无事件返回 `[]` | Kotlin 轮询（250ms 级） |
| `loginLastError` | `(attempt: Long) -> String` | 取该 attempt 最近一次结构化错误 JSON（业务码/类别/可否重试），取后即清 | — |
| `loginMobileQrCreate` | `(attempt: Long) -> String` | 阻塞调用 CreateQRCode，返回 JSON `{qrcodeId, imagePngBase64, mime}` | Kotlin IO 线程 |
| `loginMobileQrRun` | `(attempt: Long, timeoutMs: Long) -> Long` | 阻塞运行 MQTT 全生命周期（库内含换票）；进度经事件队列出、终态携带 Credential JSON 于事件中 | 专属桥线程（3.4） |
| `loginMobileQrLaunchUrl` | `(qrcodeId: String) -> String` | 拼 authorize.html 深链（`mobile_qr_launch_url`），失败返回空串 + 状态码 | 同步纯构造 |
| `loginDesktopQrCreate` | `(attempt: Long) -> String` | 门面 `create_desktop_qr`；返回 JSON `{imagePngBase64, mime, expiresAtMs}`，qrsig 留 Rust 槽内 | Kotlin IO 线程 |
| `loginDesktopQrPoll` | `(attempt: Long) -> String` | 门面 `poll_desktop_qr` 单发；返回 JSON 轮询结果（WaitingScan/WaitingConfirm/Expired/Rejected/Confirmed{session}） | Kotlin 按自家节奏单发（3.4） |
| `loginOAuthAuthorizeUrl` | `(stateHex32: String) -> String` | 移动式样授权 URL 构造 | 同步纯构造 |
| `loginOAuthCallbackContract` | `() -> String` | 返回 JSON `{host, path, loginType, surl, urlPrefix}` 供 WebView 校验 | 同步纯构造 |
| `loginOAuthExchange` | `(attempt: Long, code: String, cookieHeader: String, nowMs: Long) -> String` | 门面 `exchange_oauth_code`；返回 JSON `{credential, cookieHeader, expiresAtMs}` | Kotlin IO 线程 |
| `loginRefresh` | `(credentialJson: String) -> String` | `refresh_credential` 单发；成功返回新 Credential JSON，失败走状态码 + 全局错误槽 | Kotlin IO 线程 |
| `loginCheckExpired` | `(credentialJson: String) -> Long` | `check_expired`；0=存活、1=已过期、负=错误 | Kotlin IO 线程 |
| `loginLogout` | `(credentialJson: String) -> Long` | `LoginApi::logout`（服务端登出）；可选单，默认仍以本地代次销毁为主、服务端登出作增强 | Kotlin IO 线程 |

### 3.3 DTO 映射

- **Credential JSON**：直接用库 `Credential` 的 serde 形状（字段名即 wire 名：`musicid/str_musicid/encryptUin/musickey/refresh_key/refresh_token/access_token/openid/musickeyCreateTime/keyExpiresIn/loginType/expired_at/unionid` 等），Kotlin 侧与现行 `Session` DTO 互转（映射表见 §6）。不在 JNI 层发明第二套字段名。
- **事件 JSON**（移动扫码）：`{type:"connected"|"subscribed"|"scanned"|"exchanging"|"exchanged"|"refused"|"expired"|"failed", code?:Long, credential?:<Credential JSON>}`——与库 `MobileLoginEvent` 一一对应；终态事件（exchanged/refused/expired/failed）后 `loginMobileQrRun` 返回。
- **错误 JSON**（`loginLastError`）：`{category:"network"|"credential_expired"|"credential_refresh"|"login_business"|"qr_flow"|"protocol"|"cancelled", code?:Long, retryable:Boolean, message:String}`——`message` 只放库内已脱敏文案（库 `validate_result` 的兜底分支自带 `redact_payload`，JNI 不得回传原始响应体）。
- **状态码段**：解密面既有 `0/-1/-2/-3` 不动；登录面新增 `-10` 网络、`-11` 凭据过期、`-12` 刷新失败、`-13` 登录业务错误（细节走错误 JSON）、`-14` 扫码流程错误（reason 走错误 JSON）、`-15` 已取消、`-16` 协议/数据格式、`-17` 桥运行时不可用（如 .so 降级）。

### 3.4 异步与轮询的驱动划分

| 链 | 驱动 | 理由 |
|---|---|---|
| 移动扫码 MQTT | **Rust 侧驱动**（库自有事件循环）；Kotlin 只抽事件队列 | 推送协议无「单发轮询」形态；库实现已含 keep-alive、总时限与库内换票，Kotlin 重写等于回退到现行自研网关 |
| ptlogin 轮询 | **Kotlin 侧驱动**（门面单发 poll，节奏 1.5s/已扫 0.75s/错误退避照库 `PollInterval` 口径在 Kotlin 复刻） | 与现行 QrLoginMachine 的命令/重挂/代次生命周期严丝合缝（FIX2/FIX3 的存活语义都在 Kotlin 侧）；单发调用使取消天然成立（停发即取消） |
| OAuth 换票 / 刷新 / 探活 / 登出 | **Kotlin 侧驱动**的单发阻塞调用（IO 调度器） | 无长连接；与 AccountRuntime 的刷新编排（加锁、重读、落盘）同侧 |
| 授权 URL / 深链 / 回调契约 | 同步纯构造 | 无 I/O |

**运行时**：桥内一张登录专用 tokio 运行时（多线程、懒初始化），仅供 `loginMobileQrRun` 与阻塞调用的内部 `.block_on` 使用；解密路径不依赖运行时（纯同步），两域在运行时层零共享（§4）。

### 3.5 取消语义

- 门面类调用（exchange / desktop poll / create）走库 CancellationToken：`loginAttemptCancel` 置位后，在飞调用在下一个检查点以 `-15` 返回，**不发布结果**（与库注释「取消防发布、不防远端副作用」一致；OAuth code 已被服务端消费的情形按 attempt 作废处理，宿主重新发起新 attempt）。
- 移动 MQTT（钉版无令牌参数）：取消 = `loginAttemptDestroy` 触发任务中止（drop future）；任务析构时的 socket 收尾与迟到事件由 attempt 编号 + Kotlin 代次双重丢弃兜底。此为钉版形态适配项，Phase 1 须以合成测试实测「取消后无迟到 Committed」；若上调至 HEAD 亦无令牌参数（HEAD 未改此签名），口径不变。
- ptlogin：Kotlin 停发 poll 即取消；已发出的单发 poll 结果回来时按代次校验丢弃（沿 FIX2 口径）。

---

## 4. 故障域隔离（登录 ⇄ 解密）

| 隔离面 | 办法 |
|---|---|
| 注册表 | 解密 `SESSIONS` 与登录 `ATTEMPTS` 两张独立静态表、两套编号空间；任一域的 destroy/溢出不触及另一域 |
| 状态码 | 解密 `0/-1/-2/-3` 冻结；登录新段 `-10..-17`；Kotlin 侧两个 Bindings 对象各自映射错误类型 |
| 运行时 | 解密纯同步无运行时；登录 tokio 运行时懒初始化且仅登录任务使用——登录任务 panic/阻塞不拖慢解密热路径 |
| panic 边界 | 每个 JNI 入口各自 `catch_unwind`（现行 `boundary()` 惯例复用）；登录任务在运行时内 panic 由任务句柄捕获并转 `-16`，不跨 JNI 边界 |
| Client 实例 | 按 attempt/按调用新建 `Client::new(cred, Some(Platform::Android))`，不共享库内凭据状态；一个 attempt 的脏状态不污染另一个，更不污染解密（解密根本不经 Client） |
| TLS | 登录域独用网络栈；CryptoProvider 初始化只在登录域首次调用时发生（钉版/上调评估的一部分，§2），失败只回 `-17`，解密不依赖 TLS、照常工作 |
| .so 加载失败 | 沿现行降级：解密走 UNAVAILABLE 口径；登录面在 Kotlin 侧显式呈现「登录不可用（桥缺失）」而非崩溃或假装可登——但注意 §5：路线 B 后正式包无 .so = 登录整体不可用，故 .so 进包是**发布硬门**而非降级可接受项 |
| 构建面 | 登录 API 扩面只动 `elyms-bridge` crate 与 `:rust-bridge` Kotlin 门面；解密三函数签名与行为冻结，桥回归测试（合成密文向量往返 + aarch64 入包断言）每单必跑 |

---

## 5. ⚠️ 关键分叉：.so 进签名包（须银拾拍板，本任不自选）

现状【我方源码/工作流实证】：`android.yml` 为 verify → candidate（assembleRelease）→ sign（下载未签名包、zipalign + apksigner、指纹断言）→ publish 四段，**全程无 Rust/NDK**；`.so` 不入库（两处工作流均断言 `git ls-files '*.so'` 为空）。`native-bridge.yml` 的 android 作业能交叉编译并把 .so 暂存进工作区 jniLibs 后 assembleDebug 断言入包，但**不上传任何制品**，且其 push 触发只覆盖 `impl/e4-playback` 分支。实测时长（最近三跑）：Native Bridge 全流 ≈ 5–5.7 分钟；Android dispatch 全链（verify+candidate+sign）≈ 10 分钟；Android push（仅 verify）≈ 4 分钟。

| 方案 | 做法 | CI 时长影响 | 失败模式 | 可回滚性 |
|---|---|---|---|---|
| **甲：sign 链内增交叉编译步** | 把 native-bridge android 作业的「装 NDK/Rust + cargo 交叉编译 + 暂存 jniLibs + 符号断言」步骤块原样移入 `android.yml` 的 candidate 作业（assembleRelease 之前），并把「APK 含 lib/arm64-v8a/libelyms_bridge.so」断言加进 candidate；sign/publish 不动 | candidate 链 +≈4–6 分钟（dispatch 全链 ≈10 → ≈15 分钟）；push verify 不受影响 | Rust/NDK/网络故障会**挡住发布候选**——但路线 B 后无 .so 的包本就是登录不可用的坏包，「响亮地失败」正是所需语义；桥代码问题与 Android 代码问题在同一 run 内同树暴露 | 一次工作流提交即回滚；回滚后回到「签名包无桥」现状（登录随之不可用，属预期降级而非数据风险） |
| **乙：跨工作流制品消费** | native-bridge android 作业新增 upload-artifact（.so + 构建清单含 commit SHA/符号断言结果）；android.yml candidate 改为先 download-artifact、校验清单 SHA 与当前树一致后暂存 jniLibs 再打包 | android.yml 本身不加时；但每次出包前必须先有一跑**同提交**的 Native Bridge（现触发条件还不覆盖当前分支，需改触发 + 人工排序或 workflow_run 串联），端到端等待 ≈ 甲或更久 | 制品与源码树错位（拿旧 .so 配新 Kotlin 门面 → JNI 签名漂移、运行期 UnsatisfiedLinkError 或静默行为差）；制品过期/被清理导致 candidate 无米下锅；两流排序靠人不靠结构 | 中：回滚需同时回两份工作流；错位风险靠 SHA 断言兜底但防不住「同 SHA、异工具链」的边角 |
| **丙：预编译 .so 入库** | 本地/韩国机交叉编译后把 .so 作为二进制提交进 `rust-bridge/src/main/jniLibs/`，candidate 直接打包 | 零 CI 影响 | 须先推翻仓库现行「.so 不入库」口径（两处 CI 断言、`test -z` 检查与 E4 以来的纪律），**须银拾特批**；二进制进 git 历史不可撤销地膨胀；构建来源不可复现（哪台机、什么工具链版本无从审计）；后续每次桥代码变更都要人工记得重编重提，漏提即静默旧桥 | 差：文件可删，但历史中的二进制与「曾经入库」事实不可撤； provenance 断裂长期存在 |

**本任推荐：甲。** 理由：①**同树原子性**——签名包里的 .so 必然由被签名的那棵树构建，结构上消灭乙的错位类失败；②步骤块已在 native-bridge android 作业实证跑通（多次全绿），是搬运而非新造；③失败语义正确——路线 B 后 .so 是登录的命，缺桥的包宁可不出；④回滚最干净（一份工作流文件）。代价（每次 dispatch +≈5 分钟）只落在出包路径上，日常 push verify 不受影响，可接受。

---

## 6. 既有账号数据迁移核查

我方落存【我方源码】：vault 内密封的是 `StoredSession(Session, nickname?)` 的 JSON（`data/account/AuthorizedPost.kt:67 encodeStoredSession`），`Session` DTO 定义于 `data/protocol/Wire.kt:45`。与库 `Credential`（`models/request.rs:10`）逐项映射：

| 我方 Session 字段 | 库 Credential 字段 | 结论 |
|---|---|---|
| musicid (Long) | musicid (i64) | ✅ 直通 |
| musickey | musickey | ✅ 直通 |
| str_musicid | str_musicid | ✅ 直通 |
| encryptUin | encrypt_uin（alias `encryptUin`） | ✅ 直通 |
| refresh_key | refresh_key | ✅ 直通 |
| refresh_token | refresh_token | ✅ 直通 |
| access_token | access_token | ✅ 直通 |
| openid | openid | ✅ 直通 |
| musickeyCreateTime | musickey_create_time（alias `musickeyCreateTime`） | ✅ 直通 |
| keyExpiresIn | key_expires_in（alias `keyExpiresIn`） | ✅ 直通 |
| loginType | login_type（alias `loginType`） | ✅ 直通（刷新 comm 的 tmeLoginType 取此值，与调研 ④.1 的「不落存 6」口径一致：我方落存的是交换响应内的账号类型） |
| —（无） | expired_at | ⚠️ 可重算：`musickeyCreateTime + keyExpiresIn`（秒），与库 `exchange_oauth_code` 的收口算法同式（其内部亦是 created+lifetime 推导、缺失时 24h 兜底）；QQ 型刷新参数含 `expired_in=expired_at`，重算值即满足 |
| —（无） | unionid | ⚠️ 仅微信型（loginType=1）刷新需要；我方三路登录（OAuth QQ / ptlogin / 移动扫码）产出的都是 QQ 型会话，库内不存在微信型落存。万一历史库中出现 loginType=1 行，按降级口径处理（下） |
| —（无） | first_login / bind_account_type / need_refresh_key_in | ✅ 非刷新必需，缺省 0 无碍 |
| nickname（StoredSession 外层） | —（库无此概念） | ✅ 保留在我方外层不动，迁移只换 Session↔Credential 互转层 |

**接管结论**：QQ 型老会话可被新层**直接接管**——首次启动时把 vault 内 Session 互转为 Credential JSON 交桥刷新/探活验证，通过即无感续用，**不要求重登**。降级口径（任一命中即走）：①loginType=1 或关键字段（openid/refresh_token/refresh_key 任一为空）；②CreateTime/ExpiresIn 缺失且探活回过期类错误；③接管刷新返回 `CredentialExpired`。降级动作 = 代次内标记会话失效、UI 明确提示「登录已过期，请重新登录」（照调研 ④.3 共识：如实报未登录，不假装在线），用户重登一次后全量走新层。迁移代码只做「读旧 → 互转 → 桥验证 → 成功保留/失败降级」的一次性路径，不保留双写期。

---

## 7. 阶段拆分草案（Phase 1..6）

分工沿现行口径：实现 Codex（后端/桥/Kotlin 数据层）、复核曳尔沐本人（FIX 轮先例）；解密相邻实现若再遇 Codex 合规拒绝，按第 18 项先例改派 agy（登录本身非解密，预估不触发）。每单验收层分「合成/CI 层」与「真机层」，真机统一归银拾（第 1 项口径）。

| 单 | 内容 | 实现/复核 | 验收层 | 量级 |
|---|---|---|---|---|
| RB-1 桥地基 | 钉版上调评估（§2，先行单）；JNI 登录门面骨架（attempt 注册表/运行时/事件队列/错误映射/JSON DTO）+ 宿主 JVM 测试 + Native Bridge 双作业绿；§5 方案落地（待银拾拍板后并入本单或紧随其后） | Codex / 曳尔沐 | CI 层（解密回归必跑） | 中 |
| RB-2 刷新接线 | `loginRefresh`/`loginCheckExpired` 接入 AccountRuntime：启动探活、到期前主动刷新、业务过期被动刷新（加锁 + 重读最新存储 + 落盘成功才算轮换）；老会话接管迁移（§6）同单落地 | Codex / 曳尔沐 | 合成层（可过期/可刷新/已死三类夹具会话） | 中（收益最确定，建议紧随 RB-1） |
| RB-3 移动扫码换源 | CreateQRCode + MQTT run 经桥接入，QrLoginMachine 的网关换为桥驱动（状态机外壳/代次/重挂语义不动）；会话时限 120→180s；authorize.html 深链入口（拼链走桥、拉起 QQ 音乐 App 走 Kotlin Intent，参数完整性按 QMusicWatch 0.9.16 教训逐项核） | Codex / 曳尔沐 | 合成层 + 真机层（同机确认单列） | 中 |
| RB-4 OAuth 换源 | 授权 URL/回调契约改由桥出口；换票改走 `exchange_oauth_code`（attempt cookie 由 WebView 侧收割传入）；wtloginmqq 拉起保留 YAQMC 式原样直拉（Kotlin 侧、限包白名单）；FIX3 自定义回程（QqLoginReturn/QqReturnActivity）在新链验证后退役或冻结——退役时点由本单报告提议、曳尔沐裁决 | Codex / 曳尔沐 | 合成层 + 真机层 | 中 |
| RB-5 ptlogin 第二驱动 | `create/poll_desktop_qr` 经桥接入为扫码第二驱动（与移动扫码并列、UI 可切换/自动兜底策略本单定）；qrsig 不出 Rust 的口径落实 | Codex / 曳尔沐 | 合成层 + 真机层 | 小到中 |
| RB-6 收官 | 错误码 → 用户文案细化（调研 ④.5 表）；全量回归（四工作流）+ 签名包（含 .so 断言）+ T21 清单登录节增补（刷新存活、同机确认、回程、迁移接管四项）；OPEN-ISSUES 第 1/30/44–49 项按新链回写 | 协调者 / 曳尔沐 | CI 层 + 待银拾真机签收 | 小 |

**工期量级**：6 单约 2–3 个协调轮次（类比 FIX1–FIX3 每轮 2–6 件的节奏）；最大不确定性在 RB-1 的上调评估与 RB-3 的真机 MQTT 行为，均已前置到各自单内先行验证。

**真机回归清单（并入第 1 项，RB-6 时写入 T21 增补）**：①移动扫码第二设备全程；②同机 authorize.html 拉起 QQ 音乐确认全程；③ptlogin 驱动全程；④OAuth 全程含 wtloginmqq 拉起与 WebView 内收口；⑤老会话接管（0.2.3 已登账号升级后不重登、个人歌单可见）；⑥刷新存活（自然 3 天周期观察，或以合成过期会话先行验合成层）；⑦登出 → 代次隔离 → 重登；⑧桥缺失降级（无 .so 调试包：登录显式不可用、其余功能不崩）。

---

## 8. 额度帧（本任实查留痕，2026-12-27 ~14:0x CST）

| 侧 | 帧来源 | 5h 窗 | 周窗 | 说明 |
|---|---|---|---|---|
| Codex | 韩国机被动会话帧（FIX3 i2 会话文件尾帧，10:47 CST 耗尽帧；其后无新会话、无更新帧） | 余 **0%**（耗尽），**14:20 CST 重置** | 已用 16%、余 **84%**（帧值） | 本任未跑探针（探针须银拾逐次批准且本尖峰无需派工）；Phase 1 派工须等 14:20 重置后新帧实测再过门 |
| agy 主账号（sttimekeeper@gmail.com） | 韩国机 `agy usage --json` 实查（14:0x CST） | Gemini 组余 **1%**，**14:05 CST 重置** | Gemini 组余 **100%** | 本任未派 agy；Phase 1 若需 agy 后备，须等 14:05 重置后 |

本尖峰全部源码阅读由协调者自行完成，未派任何 worker，未烧两家额度。

---

## 9. 待拍板 / 待复核清单

1. **【须银拾拍板】§5 .so 进签名包方案**：甲（推荐）/ 乙 / 丙——未拍板前 RB-1 的出包链部分不开工（桥地基与登录单据本身不受此阻塞）。
2. **【RB-1 内裁决】钉版上调**：9ee79d0 → 0245f09，以解密回归实测为准（§2）。
3. **【曳尔沐复核】本报告全篇**，重点：§1 中 #14/#15 两处形态适配定级、§3.4 驱动划分、§6 降级口径、RB-4 中 FIX3 自定义回程的退役时点安排。
