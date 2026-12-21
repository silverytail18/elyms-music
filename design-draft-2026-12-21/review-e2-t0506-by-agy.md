# E2 收尾轮复核意见（agy 复核 Codex 的 T05-B + T06-B + 跨层契约冻结评审）

- **复核对象**：`0ee2afd..15d0d62`（分支 `impl/e2-backend` / `silverytail18/e2t0506-codex`，6 个提交，共 15 个文件，+749 / -10）
  - `cd6c5bb` `feat(e2): define QR login snapshots and attempt-bound commands`
  - `44202f4` `feat(e2): verify candidate identity and owned library before OAuth publication`
  - `f22bd97` `feat(e2): define mobile QR creation, MQTT subscription and exchange wire shapes`
  - `1ee13ff` `feat(e2): bound QR polling, reject stale receipts and commit verified sessions`
  - `3a5a8bf` `feat(e2): assemble generation-bound catalog snapshots from verified pages`
  - `15d0d62` `feat(e2): reject conflicting liked ownership and propagate regional login stops`
- **复核依据**：`DECISION.md`、`DESIGN-NOTES.md`、`DECISIONS-FINAL.md`、`DIVISION-AMENDED.md`，只读参考仓 `/opt/orca-trial/qqmusic-discuss/refs/`
- **复核结论**：**通过**
- **阻断项数**：**0**
- **跨层契约冻结结论**：**冻结**（`QrLoginPort`、`QrLoginSnapshot`、`QrLoginState`、`QrLoginCommand` 正式冻结，T05-F / T06-F 前端仅依赖 `:domain` 契约）

> **构建证据注记**：按 `DIVISION-AMENDED.md` 与 `AGENTS.md`，本机未运行 Gradle；本次在 `gradle/libs.versions.toml` 与 `data/build.gradle.kts` 新增了简报允许的 `kotlinx-coroutines-android 1.9.0` 与 `kotlinx-coroutines-test 1.9.0`，且未触碰 `*.lockfile` 与 `gradle/verification-metadata.xml`。合并/签收前需走协调者的 GitHub Actions 依赖锁同步流程，并以 `verify` 绿灯运行号作为构建证据。

---

## 一、跨层契约冻结评审 — 冻结

复核文件：`domain/src/main/kotlin/my/elyms/music/domain/QrLoginPort.kt:1-28`

| 检查项 | 核对结果 | 说明 |
|---|---|---|
| 领域类型纯净性 | 通过 | 无协议字段名（`qrcodeID`/`qqmusic_uin`/`qqmusic_key`/`tmeAppID`/`token` 等），无带票 URL、Cookie 或凭据明文；`QrLoginSnapshot` 为普通 `class`（非 `data class`），避免生成 `toString()` 泄漏二维码 Base64 `payload`，注释显式声明禁止日志与持久化 |
| `:domain` 零依赖 | 通过 | `domain/build.gradle.kts:24-26` 仅含 `testImplementation(libs.junit)`，未引入协程或协议库 |
| 状态枚举完整性 | 通过 | `QrLoginState` 覆盖全部 12 态：`Idle`、`Starting`、待扫（`ChallengeReady`）、已扫待确认（`Scanned`）、已确认（`Confirmed`）、`Exchanging`、`CandidateVerify`、`Committed`、已过期（`Expired`）、已取消（`Cancelled`）、已中断（`Interrupted`）、挑战即停（`ChallengeStopped`） |
| 命令 attempt 绑定与陈旧拒收 | 通过 | `QrLoginCommand.Start`、`Refresh(attemptId)`、`Cancel(attemptId)`；`Refresh`/`Cancel` 均绑定 `attemptId`，非阻塞 `submit` 明确静默忽略陈旧命令 |

**结论**：**冻结**。T05-F 将仅消费 `QrLoginPort` / `QrLoginSnapshot` / `QrLoginState` / `QrLoginCommand`，T06-F 将仅消费既有 `CatalogPort` / `AccountPort` 契约。

---

## 二、协议字段抽查记录 — 通过

逐项对照 `data/src/main/kotlin/my/elyms/music/data/protocol/QrWire.kt:1-38`、`Wire.kt:21`、`docs/protocol-field-map.md:22-32` 与本地只读参考仓源码：

1. **CreateQRCode（`QrRequests.create` / `CreateQr` / `QrImage`）**
   - 核对内容：`music.login.LoginServer` / `CreateQRCode`，`comm` 携带 `ct=23`、`cv=0`，`param` 携带 `tmeAppID="qqmusic"`、`ct`、`cv`，响应字段 `qrcode`（去可选 `data:image/png;base64,` 前缀）与 `qrcodeID`。
   - 参考仓证据：
     - `QQMusicApi/qqmusic_api/modules/login.py:465-483`（`_get_mobile_qr`）及 `modules/_base.py:39-42`（`_build_version_params` 返回 `{"ct": profile.ct, "cv": profile.cv}`）
     - `qq-music-api-yakult/src/services/auth/bootstrap.ts:152-177`（`createNativeQr`）及 `src/protocol/clientProfiles.ts:29`（`ANDROID_QR_CREATE_COMM = { ct: 23, cv: 0 }`）
   - 结论：**已核，一致**。
2. **MQTT CONNECT / SUBSCRIBE 与事件载荷（`QrRequests.Subscription` / `QrProperties` / `QrPayload` / `QrCookies` / `QrValue`）**
   - 核对内容：地址 `wss://mu.y.qq.com:443/ws/handshake`；`AUTH_METHOD="pass"`；CONNECT 用户属性 `tmeAppID="qqmusic"`、`business="management"`、`hashTag=id`、`clientTag="management.user"`、`userID=id`；订阅主题 `management.qrcode_login/$id`（且校验 `id` 非空且不含 `/+#` 防主题注入）；SUBSCRIBE 属性 `authorization="tmelogin"`、`pubsub="unicast"`；消息属性 `type` 含 `scanned`/`canceled`/`timeout`/`loginFailed`/`cookies`，`cookies` 载荷含 `cookies.qqmusic_uin.value` 与 `cookies.qqmusic_key.value`。
   - 参考仓证据：
     - `QQMusicApi/qqmusic_api/modules/login.py:262-276,587-637`（`checking_mobile_qrcode`、`_connect_mobile_mqtt`、`_handle_mobile_message`）
     - `qq-music-api-yakult/src/services/auth/mqtt.ts:15-16,115-146,212-222`
     - 单次订阅、单尝试单 worker 语义参考 `YAQMC/crates/yaqmc-provider-qqmusic/src/qqmusic/auth.rs:95-145`
   - 结论：**已核，一致**。
3. **扫码兑换（`QrRequests.exchange` / `QrExchange`）**
   - 核对内容：`music.login.LoginServer` / `Login`，`comm.tmeLoginType=6`，`param` 为 `musicid`（Long）、`qrCodeID`、`token`；响应沿用 T02 `Session`。
   - 参考仓证据：
     - `QQMusicApi/qqmusic_api/modules/login.py:638-648`
     - `qq-music-api-yakult/src/services/auth/credentialWire.ts:64-98`
   - 结论：**已核，一致**。
4. **未核实项诚实标注**
   - `docs/protocol-field-map.md:32` 明确标注 T05 未核实 1 项：服务端挑战有效期字段未见跨仓一致依据（`QQMusicApi` 未读取该字段），未写入 `QrImage` DTO；仅在网关返回可信期限时取与 120 秒上限的较早者，收到 `timeout` 立即过期。无臆测字段。

---

## 三、T05-B 状态机语义 — 通过

复核文件：`data/src/main/kotlin/my/elyms/music/data/account/QrLoginMachine.kt:1-171`

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 轮询规格可注入与 120s 上限 | `PollSpec(intervalMs = 1500, limitMs = 120_000)` 强制 `intervalMs > 0` 且 `limitMs in 1L..120_000L`；支持注入 `now` 与 `pause` | `QrLoginMachine.kt:12-14,32-40` |
| 一次消费与旧回执拒收 | `poll` 前后均在锁内验证 `valid(run)`；丢弃 `event.attemptId != run.id` 的陈旧回执；收到 `"cookies"` 后立即 `step(Confirmed)` 并 `return redeem(...)` 退出轮询循环，绝不二次消费 | `QrLoginMachine.kt:118-137` |
| 迟到/过期后确认拒收 | `arm(run)` 启动精确超时协程；若 `gateway.create` 返回更短 `deadlineMs`，取 `minOf(it, run.deadline)` 并重设定时器；`step`、`valid`、`redeem` 及 `vault.login` 的 `stillValid` 回调全链路核查 `now() < run.deadline` | `QrLoginMachine.kt:73-102,110-115,157-162` |
| 取消即终止与换码隔离 | `Cancel(attemptId)` 仅终止匹配 `active.id` 的尝试，旧取消不能误杀 `Refresh` 后的新尝试；`finally` 恒调用 `gateway.close(run.id)` 释放订阅 | `QrLoginMachine.kt:55-62,82-88,144-146` |
| 过期不自动无限刷挑战 | `Expired` 态下 `submit(Start)` 被直接忽略，仅显式 `Refresh(attemptId)` 可发起新尝试 | `QrLoginMachine.kt:53-57` |
| 挑战/地区即停与 104003 边界 | 轮询事件复用 `classify(Operation.LOGIN, Layer.DATA, event.code, event.signals)`：`RegionDenied`/`ChallengeStopped` 与 `AuthStopped` 均立即收口 `ChallengeStopped`（`Classification.kt:15` 保证 `Signal.REGION` 最高优先级）；`104003` 在 `Operation.LOGIN` 下归 `Unknown` 并收口 `Interrupted`，不误判为 `ChallengeStopped` 或 `ObservedUnknown` | `QrLoginMachine.kt:122-127,140-141`、`Classification.kt:15-26` |

---

## 四、T06-B 候选核验与目录组装 — 通过

复核文件：`CandidateVerifier.kt:1-37`、`LoginMachine.kt:17-115`、`QrLoginMachine.kt:149-169`、`AccountCatalog.kt:1-119`、`Paging.kt:1-9`

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 双路统一候选核验 | OAuth（`LoginMachine.kt:103`）与扫码（`QrLoginMachine.kt:156`）均在 `vault.login(...)` 之前执行 `CandidateVerifier.verify(candidate)`，且扫码路径额外核对 `candidate.account == request.req_0.param.musicid.toString()` | `LoginMachine.kt:103-111`、`QrLoginMachine.kt:155-163` |
| 非空壳 / 非串号 / 归属冲突拒收 | 拒收空账号/空凭据字节、空证据、账号不匹配、`!userConfirmed`、缺失或非正/不匹配 `creator.musicid`、空昵称、`dirid != 201`、`liked.dirinfo.uin` 归属冲突（`15d0d62` 补齐）、非零 `code/subcode`、非法首页、未完结或计数不符或归属不符的 `privateLists`；合法空曲库（`total=0`）放行 | `CandidateVerifier.kt:20-36` |
| 失败销毁候选并保留原会话 | 两条登录链路均在 `finally` 中 `candidate.bytes.fill(0)`；校验失败、取消、超时或 `AuthStopped`（含 `StopReason.REGION`）均不提交 `vault.login`，原会话完整保留 | `LoginMachine.kt:17,74,113-124`、`QrLoginMachine.kt:152-168` |
| 分页组装与边界校验 | `Tracks.validPage(offset)` 严格校验 `songlist_size == songlist.size`、`end <= total_song_num`、非空页（除非 `total_song_num == 0`）及 `hasmore == (if (end < total_song_num) 1 else 0)`；短页按实际 `items.size` 推进游标；拒收空续页、跨页 `total_song_num` 漂移、目录 ID 漂移及 `playlists` 的 `bFinish == false` / `total != size` | `Paging.kt:4-9`、`AccountCatalog.kt:71-118` |
| Scope/代次绑定与错误分类 | 请求前、响应后、快照发布前三重校验 `gateway.current() == owner` 及 `reply.scope == owner.scope && reply.offset == offset`，不符即整页拒收（`NeedsReview`）；异常与各层返回码统一走 `classify(...)`，地区优先于频控，遇到 `stopAutomatic` 即抛 `CatalogFailure` 零重试 | `AccountCatalog.kt:34-69` |

---

## 五、测试真实性 — 通过

逐类核对新增/修改测试，全部为真实行为断言（无空壳/恒真断言），与提交声称一致：

1. `CandidateVerifierTest.kt:1-37`：验证借用同一候选对象与合法空曲库通过；循环覆盖 8 类拒收反例（`null` 证据、空账号、串号、`creator.musicid` 冲突、私单归属冲突、`total=1` 空页、`liked.dirinfo.uin` 归属冲突、未确认）及空字节不触发探针。
2. `LoginMachineTest.kt:122-140`：同步接入 `CandidateProbe` 并覆盖全部 `StopReason.entries`（含新增 `REGION`）即停、候选字节清零与原会话保留。
3. `QrLoginMachineTest.kt:1-164`：6 个协程测试覆盖扫码闭环与 `AccountVault` 重启恢复、有限轮询过期且不自动刷码 + 显式 `Refresh` + 旧回执拒收、更短服务端期限拒收在途确认、取消终止与陈旧取消不误杀刷新、四类信号首轮即停与 `104003` 不误判、探针失败/取消清零候选并保留原会话。
4. `AccountCatalogTest.kt:1-121`：5 个协程测试覆盖私单与我喜欢/歌单详情映射与顺序/重复曲目保留、空页与短页实际游标推进、空续页/提前结束/超额 `hasmore`/跨页总数冲突/`bFinish=false` 拒收、串 scope/串 owner/中途换代拒收、地区优先/设备上限/104003/畸形 JSON/IO 异常分类且零自动重试。

---

## 六、红线核对 — 通过

- **无真实请求/实登路径**：`QrGateway`、`CatalogGateway`、`AuthGateway`、`CandidateProbe` 均为 `internal interface`，无 HTTP/WebSocket 客户端实现或调用。
- **无敏感物入库**：`git diff` 扫描无凭据、Cookie、密钥、音频文件、签名文件或明文日志输出；`QrExchange`、`QrCookies`、`QrValue`、`QrImage`、`QrLoginSnapshot` 均为普通 `class` 防 `toString()` 泄漏。
- **未越界碰 E3+**：未引入解密实现、未触碰 `:rust-bridge`。
- **模块依赖方向**：`:domain` 零业务依赖，`:data` 仅依赖 `:domain`、`serialization-json`、`coroutines-android`（测试 `coroutines-test`、`junit`）。
- **构建与锁文件**：仅在 `gradle/libs.versions.toml` 与 `data/build.gradle.kts` 新增允许清单内的 `kotlinx-coroutines-android/test 1.9.0`，未改任何 `*.lockfile` 或 `gradle/verification-metadata.xml`。

---

## 七、非阻断建议

1. **T05-F 消费 `QrLoginPort.snapshot` 的状态驱动**：因 `:domain` 保持零外部依赖，`QrLoginPort` 暴露同步只读 `val snapshot: QrLoginSnapshot` 而非 `Flow`。后续 T05-F 接入时可在应用组装层/ViewModel 侧约定统一的快照读取驱动节拍；注意不要将 `QrLoginSnapshot` 改为 `data class`（避免 `toString()` 意外打印 `payload`），`QrLoginMachine` 每次状态跃迁均构造新实例，Compose 引用变更感知无问题。
2. **19 位微信账号 `musicid` 边界**：`QrRequests.exchange` 使用 `receipt.qqmusic_uin.value.toLong()`；Kotlin 有符号 64 位 `Long` 上限约 `9.22e18`，常规 19 位 ID 可容纳，S2 真机实登阶段若遇到超出有符号 64 位上限的账号 ID 再评估是否改用无符号或自定义 JSON 字面量序列化。
3. **CI 锁文件同步**：合并 `impl/e2-backend` 后先经 GitHub Actions 同步 `kotlinx-coroutines-android/test 1.9.0` 的依赖锁与 `verification-metadata.xml`，并以 `verify` 绿灯运行号补齐 E2 构建证据。
