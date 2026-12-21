# E2 复核意见（agy 复核 Codex 的 T02 + T03 + T04）

- **复核对象**：`5258d1e..9288272`（T02 `cde1227`、T03 `3616855`、T04 `9288272`，共 19 个文件，+1083 / -1）
- **复核依据**：`DECISION.md`、`DESIGN-NOTES.md`、`SYNTHESIS-DRAFT.md`（§1/§2/§7）、`DECISIONS-FINAL.md`、`DIVISION-AMENDED.md`，参考仓只读核对 `/opt/orca-trial/qqmusic-discuss/refs/`
- **复核结论**：**通过**（阻断项 **0**；含 CI 锁同步前置提醒、E2 真机实登未验风险及非阻断建议）

> **构建证据注记**：按 `DIVISION-AMENDED.md` 与 `AGENTS.md`，本轮未在助手 VM 运行 Gradle；且 Codex 按红线未改动 `*.lockfile` 与 `gradle/verification-metadata.xml`。因本次在 `gradle/libs.versions.toml` 新增了 `kotlinx-serialization-json 1.7.3`、`junit 4.13.2` 及 `kotlin-serialization` 插件（当前 `verification-metadata.xml` 尚未收录这三项），合并/推进前需先走 GitHub Actions 依赖锁更新流程，再以 `verify` 绿灯运行号作为正式构建证据。

---

## 一、逐项核对清单

### 1. 越层、敏感值与构建改动 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| `:domain` 零协议/敏感泄漏 | 仅含领域快照（`AccountScope`、`AccountSnapshot`、`Playlist`、`Track`、`TimedWord`、`LyricLine`、`Snapshot`、`Library`）与端口（`AccountPort`、`CatalogPort`、`LyricsPort`），无协议字段、带票 URL、临时密钥或凭据类型 | `domain/src/main/kotlin/my/elyms/music/domain/Ports.kt:1-33` |
| 模块依赖方向 | `:domain` 无项目依赖；`:data` 仅依赖 `:domain`；符合 `DESIGN-NOTES.md` 八模块约束 | `domain/build.gradle.kts:24-26`、`data/build.gradle.kts:25-29` |
| 敏感类型边界 | `Wire.kt` 的 `Exchange`/`Session`/`Locations`/`Location` 均为普通 `internal class`（避免 `data class` 生成含凭据的 `toString()`）；`account` 包除 `newLoginPlaceholder` 外全部 `internal`，授权码与会话材料不出 `:data` account 边界 | `data/src/main/kotlin/my/elyms/music/data/protocol/Wire.kt:45-53,82-87`、`data/src/main/kotlin/my/elyms/music/data/account/LoginWebView.kt:55-59` |
| `:app` 占位与清单 | `LoginActivity` 非导出（`android:exported="false"`），保留 `allowBackup="false"`、`usesCleartextTraffic="false"`；`LoginActivity` 仅设 `FLAG_SECURE` 并挂载 `newLoginPlaceholder`，销毁时按 `stopLoading -> removeView -> destroy` 清理，不接触会话/凭据 | `app/src/main/AndroidManifest.xml:3-7`、`app/src/main/kotlin/my/elyms/music/LoginActivity.kt:10-29` |
| 构建依赖清单与 coroutines | 仅引入简报允许的 `kotlinx-serialization-json 1.7.3`、`junit 4.13.2`、`kotlin-serialization` 插件；未引入 `kotlinx-coroutines` 不阻塞当前 `suspend fun` 契约编译，但不影响设计口径——后续 T05/T06 落地异步 I/O、Flow 快照及协程单测时按需引入并同步锁文件即可 | `gradle/libs.versions.toml:1-15`、`build.gradle.kts:1-12` |

### 2. T02 字段真实性与错误分类 — 通过

抽查 `docs/protocol-field-map.md` 共 **7 组端点 + 登录错误码** 与参考仓原文对位，全部属实：

1. **OAuth 回跳形状**：`graph.qq.com/oauth2.0/authorize` → `y.qq.com/portal/wx_redirect.html` 及参数 `login_type=1`/`surl`/`state`/`code`，与 `YAQMC/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs:53-68,155-160` 及 `QQMusicApi/qqmusic_api/modules/login.py:698-714` 一致。
2. **QQLogin 兑换**：`QQConnectLogin.LoginServer` / `QQLogin`、`param.code`、`comm.tmeLoginType=2` 及 `Session` 11 个响应字段，与 `QQMusicApi/qqmusic_api/modules/login.py:717-722`、`models/request.py:63-92` 一致。
3. **用户创建歌单**：`music.musicasset.PlaylistBaseRead` / `GetPlaylistByUin`、`uin` 字符串、响应 `total`/`bFinish`/`v_playlist` 及 `Directory` 别名（`tid`/`dissid`、`dirId`、`dirName`/`dissname`/`name`、`songNum`/`song_cnt`），与 `QQMusicApi/qqmusic_api/modules/user.py:232-248`、`models/user.py:66-76`、`models/base.py:189-197` 一致。
4. **我喜欢**：`music.srfDissInfo.DissInfo` / `CgiGetDiss`、`disstid=0`/`dirid=201`/`enc_host_uin` 及分页参数，与 `QQMusicApi/qqmusic_api/modules/user.py:250-285` 一致。
5. **歌单详情**：`music.srfDissInfo.DissInfo` / `CgiGetDiss`、`onlysonglist` 及响应 `code`/`subcode`/`dirinfo`/`songlist_size`/`songlist`/`total_song_num`/`hasmore`，与 `QQMusicApi/qqmusic_api/modules/songlist.py:30-75`、`models/songlist.py:49-57` 一致。
6. **音频取址**：`music.vkey.GetEVkey/CgiGetEVkey` 与 `music.vkey.GetVkey/UrlGetVkey`、`uin`/`guid`/`ctx`/`filename[]`/`songmid[]`/`songtype[]`、响应 `expiration`/`midurlinfo[].songmid/filename/result/purl/vkey/ekey`，与 `QQMusicApi/qqmusic_api/modules/song.py:117-130,307-360`、`models/song.py:36-54` 及 `YAQMC/.../qmapi/vkey.rs` 一致。
7. **歌词获取**：`music.musichallSong.PlayLyricInfo` / `GetPlayLyricInfo` 及响应 `songID`/`lyric`/`trans`/`roma`/`lrc_t`/`qrc_t`/`trans_t`/`roma_t`，与 `QQMusicApi/qqmusic_api/modules/lyric.py:18-63`、`models/lyric.py:32-42` 一致。
8. **登录错误码**：`1000/104401/104400`（过期）、`20277/20278/20450`（受限/封禁）、`20279`（设备上限）、`104604`（限频），与 `QQMusicApi/qqmusic_api/modules/login.py:56-76` 一致。

其余协议要求核对：
- **未知字段容忍**：`Wire.kt:9-13` 配置 `ignoreUnknownKeys = true`，`WireTest.kt:15` 已覆盖。
- **`sip` 诚实处理**：`QQMusicApi/models/song.py` 确无 `sip`，`Wire.kt` 未纳入 DTO，`docs/protocol-field-map.md:20` 诚实标注未核实。
- **错误分类（`Classification.kt:11-39`）**：地区拒绝最高优先级即停；挑战/设备上限/频控及登录受限码归 `ChallengeStopped`；登录过期码归 `Expired`；播放 `104003` 与搜索 `2001` 仅在对应操作归 `ObservedUnknown`；`SchemaGuard` 实现同接口连续 3 个不同对象 `SchemaChanged` 触发暂停且跨操作隔离，符合 SYNTHESIS §7。

### 3. T03 事务语义 — 通过

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 原子提交与回滚 | `VaultImage(active, counter, rows)` 整体替换；`MemoryStore.transaction` 异常时原图不变；`AccountVault.login` 失败时销毁新建密钥并重抛，旧代完整保留 | `data/src/main/kotlin/my/elyms/music/data/account/AccountVault.kt:15-35,61-90` |
| 单调代次不归零 | `logout` 递增 `counter` 并以 `Active(generation = generation)` 写回，下次登录继续递增 | `AccountVault.kt:139-152`、`AccountVaultTest.kt:125` |
| 刷新单飞与登出竞态 | 剩余 `<300_000 ms` 触发；`flights.putIfAbsent` 按 `Active`（含代次与 revision）合并单飞；`renew()` 在锁外执行不阻塞登出；写回前在 `synchronized(store)` 与 `transaction` 内双重核对 `active == expected` 且仅递增 `revision`，迟到刷新不写回旧代 | `AccountVault.kt:108-137`、`AccountVaultTest.kt:77-131` |
| AES-GCM 与 AAD | `AndroidKeys` 使用 `AndroidKeyStore` AES-256 GCM 无填充且强制随机加密；`seal`/`unseal` 强制 12B IV、16B Tag；AAD 绑定 `my.elyms.music` + `accountKey` + `generation` + `SCHEMA` + `revision` + `channel` | `data/src/main/kotlin/my/elyms/music/data/account/Sealing.kt:21-94` |
| 启动清扫与明文清零 | `AccountVault.init` 仅保留匹配活动指针的密文行、解封验签后立即 `.fill(0)` 并清扫孤儿行与孤儿密钥别名；`login`/`withSession`/`refresh` 均在 `finally` 清零明文 | `AccountVault.kt:41-57,89,103,126` |
| P5 丢失范围清单 | `LogoutLoss` 完整列举 7 项（`LOCAL_SESSION`、`PRIVATE_LIBRARY`、`QUEUE_AND_POSITION`、`HISTORY`、`SEARCH_HISTORY`、`PRIVATE_LYRICS`、`MEDIA_CACHE`），覆盖 SYNTHESIS §4 全部私有数据 | `AccountVault.kt:8` |

### 4. T04 状态机与受限 WebView — 通过（附真机未验风险）

| 检查项 | 核对结果 | 代码定位 |
|---|---|---|
| 回跳一次消费 | `callback` 在 `synchronized(this)` 内校验 `AwaitingCallback` 后立即置为 `Exchanging`，并发重入与事后重放均拒收 | `data/src/main/kotlin/my/elyms/music/data/account/LoginMachine.kt:82-93` |
| 迟到/过期/来源校验 | 校验 `attemptId`、主帧、`allowedPage(source)`（禁 `null`/非白名单）、`callbackCode`（严格 HTTPS、`y.qq.com/portal/wx_redirect.html`、无 fragment/userinfo/端口、无重复参数、仅白名单 4 键、`login_type=1`、`surl=https://y.qq.com/`、`state` 一致、`code` 非空无控制字符） | `LoginMachine.kt:82-93`、`Navigation.kt:16-48` |
| 120 秒硬超时 | `begin()` 设 `now() + 120_000` 并启 daemon `Timer`；在 `state`、`callback`、进入 `CandidateVerify`、提交 `vault.login` 及 `stillValid` 回调全链路核查超时 | `LoginMachine.kt:41-68,85-111` |
| 取消终止与挑战即停 | `cancel(id)` 立即进入 `Cancelled` 并清空 `attempt`；`StopReason`（`CHALLENGE`/`DEVICE_LIMIT`/`RATE_LIMIT`）及 `AuthStopped` 立即进入 `ChallengeStopped` | `LoginMachine.kt:69-80,117-120` |
| WebView 限制规格 | 关闭文件/内容访问、混合内容、调试、三方 Cookie、弹窗/多窗、DOM 存储、定位、缓存（`LOAD_NO_CACHE`），移除系统内置 JS 接口且无应用 JS 桥，`LoginActivity` 开启 `FLAG_SECURE` | `LoginWebView.kt:14-32`、`Navigation.kt:6-14`、`LoginActivity.kt:15` |
| 假闭环测试 | `oneShotLoginRestartLogout` 完整断言登录成功 → 代次 1 落库 → 重建 `AccountVault` 恢复读取 → 退出销毁密钥与密文 → 旧代不可读 | `data/src/test/kotlin/my/elyms/music/data/account/LoginMachineTest.kt:71-95` |

### 5. 红线检查 — 通过

- 无任何真实凭据、Cookie、musickey、真实网络请求痕迹、音频或密钥文件。
- 未触碰 E3+（无解密实现，`:rust-bridge`/`:source`/`:source-api`/`:playback`/`:ui` 均零改动）。
- 未修改 `*.lockfile` 与 `gradle/verification-metadata.xml`；提交范围严格限于 T02–T04 任务文件。

### 6. 测试质量 — 通过

四个测试类（`SnapshotTest`、`WireTest`、`AccountVaultTest`、`LoginMachineTest`）共 16 个用例，均对核心不变量、异常回滚、多线程并发单飞、登出/超时竞态及篡改认证做了真实断言，无空跑用例。

---

## 二、未验风险（E2 真机实登阶段必须核验，非本轮阻断项）

1. **JavaScript 全关与真实 OAuth 页兼容风险（高优先）**：`Navigation.kt:6-14` 的 `WebViewRestrictionSpec` 强制 `require(!javascript)`，`LoginWebView.kt:21,24` 关闭了 `javaScriptEnabled` 与 `domStorageEnabled`。对照参考仓 `YAQMC-Android/.../OAuthActivity.kt:107-108`，真实 QQ OAuth/ptlogin 授权页通常依赖 JavaScript 与 DOM Storage 完成交互和回跳；本轮不实登记为未验风险，进入 E2 真机实登时大概率需允许受控开启 `javascript`（继续死锁 `javascriptBridge = false` 及 `removeJavascriptInterface`），并实测 `domStorageEnabled`。
2. **WebView 子资源、POST 表单与同机外跳拦截风险（高优先）**：`LoginWebView.kt:36,44-47` 中 `shouldOverrideUrlLoading` 与 `shouldInterceptRequest` 仅放行 `GET` 且精确命中 `pages` 6 个 HTML 路径的请求，会拦截官方页的静态子资源（JS/CSS/图片）及 OAuth 授权 `POST` 提交；且 `pages` 尚未纳入 `YAQMC/.../oauth.rs:84-94,104-112` 中的其他官方登录域与已核验应用外跳规则（如 `wtloginmqq://ptlogin/qlogin`）。真机联调时需按实测补充子资源策略、表单提交放行与包名核验外跳。
3. **协议线上细节未实测**：`Wire.kt:88-93` 的 `Lyrics` 请求未含 `QQMusicApi/modules/lyric.py:44` 中的 `crypt = 1`；`Navigation.kt:42` 使用 `URLDecoder.decode` 解析查询串时若真实 `code` 含 `+` 号会被解码为空格；`Playlists.bFinish` 当前为 `Boolean`（表注 `W` 另容忍数字）。均需在 E2/E5 真机联调时实测确认。

---

## 三、非阻断建议与反例补测清单

### 非阻断实现建议
1. **`ResultKind.stopAutomatic` 语义细分**（`Classification.kt:6-9`）：当前除 `Success(false)` 外其余状态 `stopAutomatic` 均为 `true`；后续消费方接入时注意区分“严禁自动重试（`RegionDenied`/`ChallengeStopped`）”与“允许按规则降档或手动内联重试（`ObservedUnknown`/`Network`）”。
2. **Keystore 启动异常恢复策略**（`AccountVault.kt:45-48`）：`init` 对损坏密文/缺失密钥采取 fail-closed 抛异常符合安全口径，后续装配层初始化时需捕获该异常并触发受控清库重登，避免冷启动崩溃循环。
3. **`LogoutLoss` 契约挂接**（`AccountVault.kt:8`）：当前 `LogoutLoss` 尚未在接口或测试中引用，T06/UI 接入退出确认框时应直接消费该枚举，确保 P5 丢失范围展示不遗漏。

### 反例补测建议（供后续迭代补充，无需本轮返工）
- `SnapshotTest`：补测强转 `MutableList` 修改抛 `UnsupportedOperationException`，以及 `equals`/`hashCode` 行为。
- `WireTest`：补测 `SchemaGuard` 连续 2 次失败后穿插 `Success` 重置计数、触发 3 次后保持锁存；补测 `Files`/`Page`/`Lyrics` 的 `init` 非法参数抛 `IllegalArgumentException`；补齐登录受限码 `20277`/`20278`/`20450`、过期码 `1000`/`104400` 及 `Signal.MALFORMED` 与 `code == 0` 共存用例。
- `AccountVaultTest`：补测 `init` 遇到活动指针缺失密文行或缺失密钥时 fail-closed 抛异常；补测 `refresh` 的 `renew()` 抛异常后释放 `flights` 且后续可重试；补测 `logout` 传入错代次或在 `INACTIVE` 状态返回 `false` 且不推进代次。
- `LoginMachineTest`：补测进行中再次调用 `begin()` 抛 `IllegalStateException`；补测 `AwaitingCallback` 期间外部 `logout` 后收到回跳转为 `Failed` 且不触发 `exchange`。
