# 自研 Android QQ 音乐播放器架构与设计提案（封面驱动沉浸式现代风）

> 定位：Android 手机端（主力机 REDMI K80，ARM64）自用 QQ 音乐播放器架构、协议可行性、音质策略与 UI/动效系统设计。本文所有协议与能力结论均以 `/opt/orca-trial/qqmusic-discuss/refs/` 下 6 个参考仓的源码实读为依据；未在代码中跑通或未实网验收的能力均明确标注「未验证」。

---

## 一、架构与登录

### 1.1 架构四路线对比

| 维度 | 路线 A：纯本地直连（协议全移植 Kotlin，不含自研解密） | 路线 B：韩国服务器自托管网关（`QQMusicApi/web` 或 `qq-music-api-yakult`） | 路线 C：Fork `YAQMC-Android`（Compose + Rust Core） | 路线 D：纯 Kotlin + Media3 重写 + 解密层自研 |
| :--- | :--- | :--- | :--- | :--- |
| **核心形态** | App 用 OkHttp/Ktor 直连 `u.y.qq.com`、`c.y.qq.com` 等腾讯接口；Media3 仅播明文直链 | 韩国服务器部署 Python FastAPI（`QQMusicApi/web`）或 Node Koa2（`qq-music-api-yakult`），App 仅调自有 HTTPS 业务接口，音频流直连腾讯 CDN | 直接 Fork `YAQMC-Android` 与 `YAQMC` Rust workspace，通过 JNI (`NativeAudioDataSource.kt`) 复用 `yaqmc-core` + `yaqmc-provider-qqmusic` | 纯 Kotlin + Jetpack Compose + Media3；协议层与 QMC2/QRC 解密层均用 Kotlin 实现，挂在自定义 `Media3 DataSource` 内边下边解 |
| **开发成本量级** | **中（3–4 周）**：需把 `zzc` 签名、CGI 封装、QRC 3DES 解密、登录流程移植为 Kotlin；但无需 NDK/Rust 工具链 | **低–中（2–3 周）**：后端几乎零开发即可跑起来（两仓均含 `Dockerfile`），App 侧只写干净的 REST 客户端 + Media3；但多一套服务端运维与鉴权网关 | **低（首版 1–2 周）→ 高（魔改 UI/删减功能 3–5 周）**：播放与协议现成，但跨 Kotlin/Rust/JNI 联调、改造其桌面派生架构成本高 | **中–高（4–6 周）**：在路线 A 基础上额外实现 QMC2（`ekey_decrypt` TEA + `Qmc2Map`/`Qmc2Rc4` 偏移流解密）与密文缓存 `DataSource` |
| **协议变更时的维护方式** | 必须改客户端代码 → 重新打包安装 APK；个人单机自用可接受，但每次签名/字段变更都需发版 | **热更新优势极大**：协议字段/签名变更只需在韩国服务器 `git pull && docker compose up -d` 紧跟上游，无需重编 APK；但须警惕上游接口契约变更 | 跟随上游 `YAQMC` + `qm-api-rs` 合并补丁；一旦大改 UI 与状态模型，上游 merge 冲突率极高 | 同路线 A，需发版更新；但可将协议映射表（module/method/前缀）抽离为独立模块，降低改动面 |
| **凭据安全** | **高**：凭据仅存本机 Android Keystore（AES-256-GCM），不经第三方或自建公网节点 | **中（存在集中暴露面）**：`QQMusicApi/web/src/core/credential_store.py` 或 `qq-music-api-yakult/src/services/auth/fileAuthSessionRepository.ts` 会在韩国服务器持久化加密会话，需妥善保管 `QQ_SESSION_SECRET`、强制 HTTPS + 客户端 Token 鉴权，且跨境服务器 IP 登录腾讯更易触发风控 | **高**：凭据存本机 `CredentialVault.kt`（Android Keystore + AAD），Rust 内存中使用 `Zeroizing<String>` 清零敏感密钥 | **高**：与路线 A/C 一致，凭据与 `ekey` 均不出本机，Keystore 加密落盘、内存最小化驻留 |
| **许可证影响** | 全自研可自定闭源/MIT/Apache-2.0（参考 `QMusicWatch` 为 Apache-2.0，若借鉴其 `QqQrcDecoder.kt` 需遵守 MIT/Apache-2.0 声明） | **部署形态差异大**：自用不分发不触发 GPL 传染；但若公开分发服务端改动，`QQMusicApi` 为 **GPL-3.0**，`qq-music-api-yakult` 为 **MIT**（更宽松）；App 侧通过 HTTP 解耦不受服务端 GPL 传染 | **强传染（GPL-3.0-or-later）**：`YAQMC` 与 `YAQMC-Android` 均为 GPL-3.0，且仓库含 `CORRESPONDING_SOURCE_POLICY.md`；任何公开分发都必须完整开源全部 Kotlin UI 与 Rust 修改 | 全自研可选 Apache-2.0 / MIT 或闭源；严禁直接复制 `YAQMC`（GPL-3.0）或 `mygo-music-qqmusic`（AGPL-3.0）代码，仅参考公开协议规范净室重写 |
| **高档音质能力** | 仅明文（128k/320k/明文 `F000.flac`/部分 `RS01.flac`）；遇到 `F0M0.mflac`/`AIM0.mflac` 无法播放 | 网关可返回 `GetEVkey` 的加密 URL + `ekey`（`qq-music-api-yakult/src/services/auth/encryptedPlayback.ts`），但**网关不代解密音频流**，若 App 不做解密仍播不了加密流；且**韩国 IP 存在版权地区限制/风控风险**（见下） | 原生支持 `mflac` 流式解密与随机拖动（`yaqmc-provider-qqmusic/src/qmapi/qmc.rs`），但受限于未实现 VMP 签名，臻品线上取源仍标未验证 | 自研 Kotlin QMC2 流式 `DataSource` 后，可与路线 C 达到**同等解密能力**，同时彻底摆脱 Rust/JNI 构建复杂度与 GPL-3.0 |

> **对路线 B（韩国服务器网关）的额外代价核算（不替用户排除，算清硬账）**：
> 1. **地区版权与 IP 风控**：QQ 音乐对中国大陆以外 IP（韩国机房）有严格的版权地区校验与登录/搜索风控；`qq-music-api-yakult/README.md` 已明确记录「同一账号在本地能播放，云端/Serverless 却有几首拿不到链接；搜索也可能返回成功但结果为空」。若韩国节点直接代理请求腾讯，极易出现「个人歌单大片变灰或仅返回 30s 试听」的问题。
> 2. **双端运维与延迟**：每次切歌/搜歌需 `REDMI K80 → 韩国 VPS → 腾讯国内节点 → 韩国 VPS → 手机`，RTT 翻倍（约增加 120–250ms）；且若仅用于「登录中继 + 协议热更」，仍需维护反代、TLS、鉴权与进程保活。
> 3. **路线 B 唯一成立的场景**：用户明确希望「零协议代码写进 App、把复杂协议维护全甩给社区 Python/Node 上游」，并且能通过**国内家宽/代理出口**绕开韩国 IP 地区限制（或实测验证韩国 VPS 不触发地区变灰）。否则，纯本地直连对大陆真机自用体验显著更稳。

### 1.2 推荐路线：路线 D（纯 Kotlin + Media3 + 自研轻量解密层），并预留网关切换抽象层

- **主推荐：路线 D**。
  - **理由 1（UI 自由度与单人工程体验）**：本项目最高优先级是「封面驱动沉浸式现代风」UI 与 120Hz 丝滑动效。纯 Kotlin + Jetpack Compose + Media3 单工程结构（参考 `QMusicWatch` 单模块清晰分层），无需维护 Rust 工具链、Cargo 交叉编译 `arm64-v8a` 与 JNI 桥接，改一行 UI/播放状态几秒即可热部署到 REDMI K80。
  - **理由 2（直连大陆网络优势）**：手机本身在国内网络环境，直连腾讯接口零跨境延迟、无海外机房 IP 版权变灰问题。
  - **理由 3（QMC2 解密并非 Rust 专属壁垒）**：实读 `YAQMC/crates/yaqmc-provider-qqmusic/src/qmapi/qmc.rs` 可知，已公开的 QMC2 解密本质是 `ekey_decrypt`（TEA 派生密钥）+ 偏移寻址的 `Qmc2Map`（密钥 ≤ 300B）或 `Qmc2Rc4`（密钥 > 300B），属于无状态按字节偏移异或的流密码，约 250–350 行纯 Kotlin 即可实现为 `Media3 BaseDataSource` 包装器，支持随机 Seek 与密文落盘缓存。
  - **理由 4（许可证干净）**：彻底避开 GPL-3.0 / AGPL-3.0 传染风险。
- **架构预留（兼容路线 B）**：定义干净的 `MusicBackend` 接口（`AuthApi` / `CatalogApi` / `PlaybackApi`）。若开工前验证实验发现本地直连某项协议维护过重、且韩国服务器实测无地区变灰，可无缝替换为 `RemoteGatewayBackend`（对接自托管 `qq-music-api-yakult` MIT 版），上层 UI 与 Media3 播放引擎一行不改。

### 1.3 登录四方案逐项评估

> **前置纠偏（`QMusicWatch` 缺口说明）**：实读 `QMusicWatch/README.md` 与 `QMusicWatch/docs/qqmusic-app-qr-login.md` 可确认，`QMusicWatch` 虽然实现了「手机 QQ 音乐 App 扫码登录（`qqmusic` 通道）」并在 0.9.16 完成真机验证，但**其二维码创建、官方 MQTT 长连接监听、节点转接与凭据兑换逻辑全部在私有闭源 HTTPS 服务端实现，未在公开仓库开源**。因此不能把 `QMusicWatch` 的客户端扫码代码当成完整可抄的本地登录方案。

| 登录方案 | 实现机制与参考证据 | 同机登录体验 | 风险与局限 | 结论 |
| :--- | :--- | :--- | :--- | :--- |
| **1. 内嵌受限 OAuth WebView** | 参考 `YAQMC/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs` 与 `YAQMC-Android/.../OAuthActivity.kt`：加载腾讯官方 QQ/微信 OAuth 授权页，严格限制域名白名单（`graph.qq.com`、`xui.ptlogin2.qq.com`、`open.weixin.qq.com` 等）、禁用 JS Bridge/文件访问/第三方 Cookie、开启 `FLAG_SECURE`，拦截回调 URL 提取 `code` 换取 `musickey` | **极佳（QQ 完美一键拉起）**：`oauth.rs:105-128` 定义了外部跳转规则，WebView 拦截 `wtloginmqq://ptlogin/qlogin` 直接拉起本机 QQ/TIM 一键授权回跳；微信侧拦截 `weixin://dl/business/` 或 `weixin://scanqrcode` | 腾讯 OAuth 页偶发改版或要求滑块验证；微信移动端网页 OAuth 受微信内置浏览器限制，部分场景仍需扫码 | **MVP 主选（QQ 账号首选，同机体验最好）** |
| **2. QQ / 微信 / QQ 音乐 App 扫码** | 三条通道：`qq`（`ptlogin2.qq.com/ssl/ptqrshow` + HTTP 轮询，见 `mygo-music-qqmusic/auth-qq.js`）、`wechat`（`open.weixin.qq.com` 长轮询，见 `auth-wechat.js`）、`qqmusic`（官方 `mu.y.qq.com:443/ws/handshake` MQTT over WebSocket 订阅 `management.qrcode_login/{id}`，见 `QQMusicApi/qqmusic_api/modules/login.py:238-315` 与 `qq-music-api-yakult/src/services/auth/mqtt.ts`） | **中等（需针对性交互解法）**：同一台手机无法用摄像头扫自己屏幕，必须做「保存二维码到相册 + 一键拉起对应 App 扫一扫」或「另一台设备扫码」 | `mygo-music-qqmusic/README.md` 明确提示「同机识别相册二维码取决于微信或 QQ 自身支持情况」（微信登录码对相册长按/识别常有风控拦截）；MQTT 通道需处理官方节点迁移与设备上限 `20279` | **MVP 并列主选/第一兜底（微信账号及跨设备扫码首选）** |
| **3. 手机号验证码登录** | 见 `QQMusicApi/qqmusic_api/modules/login.py:320-398`：固定 `Platform.ANDROID`，先调 `music.login.LoginServer / SendPhoneAuthCode`（`tmeLoginMethod=3`），再调 `Login`（`loginMode=1`） | 极佳（纯原生输入框，无需跳转其他 App） | **风控最严**：频繁触发 `CAPTCHA`（返回 `securityURL`，需像 `YAQMC-Android/.../PhoneSecurityVerificationActivity.kt` 那样嵌 WebView 过滑块验证）与 `FREQUENCY` 频控；且仅限手机号已绑定原 QQ/微信账号的场景，若未绑定会串成空新号 | **第二兜底（适合无 QQ/微信客户端时的应急）** |
| **4. Cookie / `musickey` 手动导入** | 用户从抓包/浏览器/桌面工具导出 `uin`、`musickey`、`refresh_key`、`refresh_token`、`tmeLoginType` 粘贴导入 | 操作繁琐，极客向 | **不适合日常主路径**，但作为极端协议失效时的「紧急逃生舱」成本极低（半天工作量）；需严格校验字段合法性与账号归属，避免把残缺 Cookie 存成坏会话 | **应急逃生舱（藏于登录页「高级导入」入口）** |

#### 关键安全与工程细则

1. **同机扫码的完整解法**：
   - **QQ 账号**：优先走内嵌 OAuth WebView 的 `wtloginmqq://ptlogin/qlogin` Scheme 直接拉起本机 QQ 一键授权，全程零二维码。
   - **微信 / QQ 音乐 App 扫码**：提供「**三步同机引导条**」——(a) 一键保存高清二维码至系统相册（带时间戳并在登录完成后自动提示清理）；(b) 一键通过 Intent 拉起 QQ 音乐 App / 微信；(c) 同步提供「局域网网页扫码」小开关（手机开 30 秒临时本机 HTTP 展示二维码，方便电脑/平板/备用机直接打开扫）。
   - **严格取消合同**（借鉴 `mygo-music-qqmusic/login-task.js` 与 `QMusicWatch/docs/qqmusic-app-qr-login.md`）：退出登录页、切换通道或刷新二维码时，立即 Abort 所有 HTTP/MQTT 连接并丢弃迟到回调；新账号未验证成功前绝不覆盖旧账号。
2. **Android Keystore 加密存储方案**（借鉴 `YAQMC-Android/.../CredentialVault.kt` 与 `QMusicWatch/.../SessionVault.kt`）：
   - 在 `AndroidKeyStore` 生成 AES-256-GCM 密钥（`PURPOSE_ENCRYPT | PURPOSE_DECRYPT`，`BLOCK_MODE_GCM`，`ENCRYPTION_PADDING_NONE`），加密序列化后的 `SessionTokens` JSON，**强制绑定 AAD（`"$applicationId:$slotName"`）**防止密文替换，以 `Base64(iv_12B) + ":" + Base64(ciphertext)` 写入私有 `DataStore/SharedPreferences`。
   - **内存缓存与容错红线**：首次解密后在内存缓存（避免每次请求走 Binder IPC）；**读失败绝不自动清除密文或重建密钥**（`CredentialVault.kt:71-75` 明确警示锁屏或 Keystore 服务瞬态不可用时删除会导致永久掉登），参考 `SessionVault.kt:18-26` 做 `150ms / 500ms` 退避重试。
3. **过期刷新与防串号机制**：
   - 触发条件：主动检查 `musickeyCreateTime + keyExpiresIn`（QQ 扫码会话通常 3 天，提前 6 小时主动刷新）或被动捕获业务错误码 `1000 / 104400 / 104401`（见 `QMusicWatch/.../ApiClient.kt:188` 与 `QQMusicApi/modules/login.py:57`）。
   - 刷新接口：调用 `music.login.LoginServer / Login`（`loginMode: 2`，带 `refresh_token` / `refresh_key` / `openid` / `musickey` 及对应 `tmeLoginType` 1=微信、2=QQ，见 `QQMusicApi/modules/login.py:114-174` 与 `mygo-music-qqmusic/auth-qq.js:65-79`）。
   - **防串号与原子轮换**：刷新返回后强制比对 `next.musicid == previous.musicid`，并保留旧字段中未下发的 `refresh_token/openid`；写入 Keystore 时使用类似 `SessionVault.updateCookieIfCurrent()` 的 CAS 原子更新；单飞锁（Mutex）防止并发请求同时触发多次刷新导致旧 token 作废。
4. **风控风险与降级路径**：
   - 识别核心错误码：`20279`（登录设备数超限，需引导用户去官方 QQ 音乐 App「设备管理」踢掉旧设备，并**持久化固定本机虚拟 `QIMEI/GUID`** 防止每次重登生成新设备）、`20277/20278/20450`（账号受限/封禁，立即停止重试）、`104604`（频控，指数退避）。
   - **MVP 主选与降级链**：`内嵌 OAuth（QQ 一键跳转 / 微信网页）` →（若 WebView 遇验证异常或微信受限）→ `QQ 音乐 App / 微信扫码（MQTT / 长轮询）` →（若扫码通道故障）→ `手机号验证码` →（极端情况）→ `Cookie/musickey 手动导入`。

---

## 二、功能可行性对照表

### 2.1 必做功能可行性对照

| 功能 | 接口证据（参考项目与具体模块） | 成本量级 | 风险 / 备注 |
| :--- | :--- | :--- | :--- |
| **登录与凭据刷新** | `YAQMC/.../qqmusic/oauth.rs`（OAuth）、`QQMusicApi/qqmusic_api/modules/login.py`（`LoginServer/Login`、`SendPhoneAuthCode`、MQTT 扫码）、`mygo-music-qqmusic/auth-qq.js` & `auth-wechat.js` | 中（4–5 天） | 详见第一章节；必须持久化设备标识防 `20279` |
| **首页：每日推荐（日推歌曲）** | `qq-music-api-yakult/src/services/recommend/dailySongs.ts`、`QQMusicApi/qqmusic_api/modules/recommend.py`（`music.recommend.RecommendFeed / get_recommend_feed`、`music.recommend.TrackRelationServer / GetRadarSong`） | 低（1–2 天） | 需登录态；注意 `v_cache` 去重与「换一换」游标 |
| **首页：推荐歌单** | `QQMusicApi/qqmusic_api/modules/recommend.py`（`music.playlist.PlaylistSquare / GetRecommendFeed`）、`qq-music-api-yakult/src/services/recommend/recommendPlaylists.ts` | 低（1 天） | 访客与登录态均可拉取，登录后带个性化权重 |
| **首页：推荐歌曲 / 猜你喜欢** | `QQMusicApi/qqmusic_api/modules/recommend.py`（`music.radioProxy.MbTrackRadioSvr / get_radio_track`）、`qq-music-api-yakult/src/services/recommend/guessYouLike.ts`、`feed.ts` | 低（1–2 天） | `get_radio_track` 在非 Android 平台需有效凭证；建议首屏合并聚合为 3 个分区 |
| **搜索（歌曲/歌手/专辑/歌单）** | `QQMusicApi/qqmusic_api/modules/search.py`（`music.adaptor.SearchAdaptor / do_search_v2`，`SearchType` 0/1/2/3）、`QMusicWatch/.../network/QqSearch.kt`、`mygo-music-qqmusic/index.js` | 中（3 天） | 主接口偶发返回 `2001` 风控码，参考 `mygo-music-qqmusic/README.md` 做公开 Web 搜索降级兜底 |
| **搜索建议与搜索历史** | `QQMusicApi/qqmusic_api/modules/search.py`（`music.smartboxCgi.SmartBoxCgi / GetSmartBoxResult`、`smartbox_new.fcg`）；搜索历史纯本地 Room/DataStore 存储 | 低（1 天） | 输入防抖 250ms；历史记录本地持久化并支持一键清空与单条删除 |
| **我的歌单与我喜欢** | `qq-music-api-yakult/src/services/user/ownedPlaylist.ts` & `playlistTracks.ts`（`music.musicasset.PlaylistBaseRead / GetPlaylistByUin`）、`QQMusicApi/qqmusic_api/modules/user.py`（`GetHomepageHeader`、`vip_login_base`）、`QMusicWatch/.../network/QqAccountReads.kt` | 中（2–3 天） | 需按 `dirId == 201` 精确识别「我喜欢」系统目录并从普通自建歌单去重（见 `QMusicWatch/.../ApiClient.kt:238-246`）；支持离线快照缓存 |
| **歌单详情（含分页与大歌单）** | `QQMusicApi/qqmusic_api/modules/songlist.py`（`music.srfDissInfo.DissInfo / CgiGetDiss`，`song_begin`/`song_num` 分页）、`QMusicWatch/.../network/QqPlaylistPagination.kt` | 低–中（2 天） | 私有/不公开歌单必须携带 `enc_host_uin`（`encryptUin`）与有效登录态，见 `playlistTracks.ts:32-44` |
| **歌手 / 专辑落地页** | 歌手：`QQMusicApi/qqmusic_api/modules/singer.py`（`GetHomepageHeader`、`GetSingerDetail`、`GetSingerSongList`、`GetAlbumList`）；专辑：`modules/album.py`（`GetAlbumDetail`、`GetAlbumSongList`） | 低–中（2 天） | 仅做「可看简介/封面 + 热门曲目/专辑曲目列表 + 直接播放」的精简落地页，不做完整艺人主页 |
| **播放队列** | 纯本地状态机 + Room 持久化（参考 `QMusicWatch/QueueOrder.kt` 与 `YAQMC-Android/.../NativePlayback.kt`） | 中（2–3 天） | 支持下一首播放、拖动排序、随机列表（保留原序可切回）、重启恢复进度与队列 |
| **逐字歌词（QRC / LRC / 翻译 / 罗马音）** | `QQMusicApi/qqmusic_api/modules/lyric.py`（`music.musichallSong.PlayLyricInfo / GetPlayLyricInfo`，`qrc=1, trans=1, roma=1, crypt=1`）；QRC 解密见 `QMusicWatch/.../lyrics/QqQrcDecoder.kt`（3DES 变体 + 有界 zlib 解压） | 中（3–4 天） | 必须限制解压上限（`MAX_DECODED_CHARS = 2_000_000`）防异常数据 OOM；无 QRC 时平滑降级 LRC |
| **后台播放与系统媒体控制** | `QMusicWatch/.../playback/PlaybackService.kt`、`YAQMC-Android/.../media/PlaybackService.kt`（Media3 `MediaSessionService` + `ExoPlayer` + 音频焦点 + 耳机拔出暂停） | 中（3 天） | 锁屏封面、HyperOS 灵动岛/通知栏进度条、蓝牙车载 AVRCP 元数据同步 |

### 2.2 明确不做项（仅一行标注，不占规划）

- **音效 / 均衡器等 DSP 加工**：无服务端接口依赖，主动不做（保留直通原声，专注音质档位）。
- **排行榜 / 私人电台 / 分类探索 / 新歌速递**：有接口证据（`QQMusicApi/modules/top.py`、`recommend.py`、`album.py`、`yakult/services/recommend/*`），主动不做。
- **评论 / MV / 已购与数字专辑 / 社交功能**：有接口证据（`QQMusicApi/modules/comment.py`、`mv.py`、`private_message.py`、`yakult/services/user/social.ts`、`YAQMC-Android/.../MvPlayer.kt`），主动不做。

### 2.3 单独评估：写回 QQ 音乐与播放记录上报

1. **收藏（我喜欢）与歌单写回 QQ 音乐**
   - **接口证据**：
     - 喜欢/取消喜欢：`qq-music-api-yakult/src/services/user/songLike.ts` 使用 `music.musicasset.PlaylistDetailWrite / AddSonglist` 与 `DelSonglist`（固定 `dirId: 201`），并配合 `music.musicasset.SongFavRead / IsSongFanByMid` 做写前/写后核验。
     - 自建歌单增删歌与创建/删除歌单：`qq-music-api-yakult/src/services/user/playlistTracks.ts`（`AddSonglist`/`DelSonglist`，严格校验 `dirId < 200` 且 `dirType == 0` 才允许写入，避开系统目录）、`QQMusicApi/qqmusic_api/modules/songlist.py`（`PlaylistBaseWrite / AddPlaylist`、`DelPlaylist`）。
   - **可行性与风险**：**技术上可行，但风险等级为「中–高」**。`YAQMC/README.md` 明确提示「写操作虽然已实现，但在账号实测回读恢复前仍标等待验收」；`songLike.ts` 与 `playlistTracks.ts` 均强制设置 `maxRetries: 0`（写操作严禁自动重试），且发现上游逐首 `existed` 字段不可靠，必须通过回读确认。写错 `songType` 或误写系统 `dirId` 可能导致歌单异常或触发账号写风控。
   - **建议决策**：**MVP 阶段仅开放「我喜欢（红心）」单曲写回 + 自建歌单「添加歌曲」**，严格限制为显式用户点击、禁止批量并发、禁止自动重试、写后异步回读校验；**删除歌单/批量删除歌曲暂不开放**（留给官方 App 操作更安全）。

2. **播放记录上报（云端最近播放 / 听歌统计）**
   - **接口证据**：`YAQMC/crates/yaqmc-provider-qqmusic/src/qqmusic/play_report.rs` 实现了 Android 听歌时长上报（`imusic_tj` 统计网关，`PlayDurationReportRequest`），需携带当前播放 URL 提取的短时 `vkey`（15 分钟 TTL）与 `song_id`、`played_seconds`、`audio_duration_ms`，且明确绑定 `account_generation` 防切号错报。
   - **可行性与风险**：**可行但性价比低、风险偏高（中–高）**。上报接口强依赖客户端设备上下文与 `vkey` 校验，属于腾讯反作弊/刷量监控的重点接口；一旦参数不规范或频率异常，比只读接口更容易暴露第三方客户端特征。
   - **建议决策**：**MVP 默认关闭云端上报**，参考 `QMusicWatch/README.md` 与 `RecentMerger.kt` 方案，先做「本地最近播放记录 + 只读拉取云端最近播放合并去重」；云端上报作为设置页「实验性开关（默认关）」，验证稳定后再启用。

---

## 三、音质适配（含自适应策略与路线 C 因果链）

### 3.1 全档位实证对照表

| 音质档位 | 官方下发文件前缀与格式 | 下发接口 | 加密形态 | 参考项目跑通状态（代码/文档证据） |
| :--- | :--- | :--- | :--- | :--- |
| **标准（Standard）** | `M500{mid}.mp3`（128k MP3）、`C400{mid}.m4a`（96k AAC）、`O400{mid}.ogg` | `music.vkey.GetVkey / UrlGetVkey` | 普通明文直链 | **已跑通**：`QMusicWatch`（`ApiClient.kt:215`）、`YAQMC`、`QQMusicApi`、`yakult`、`mygo-music-qqmusic`（匿名实网验证真实 MP3 字节） |
| **HQ 高品质（320k）** | `M800{mid}.mp3`（320k MP3）、`O800{mid}.ogg`（320k OGG）、`C600{mid}.m4a`（192k AAC） | `GetVkey / UrlGetVkey`（加密版 `O8M0.mgg` 走 `GetEVkey`） | 明文直链为主（部分曲目仅加密 `mgg`） | **已跑通（明文）**：`QMusicWatch`（`ApiClient.kt:213`）、`YAQMC`、`yakult`、`mygo-music-qqmusic` |
| **SQ 无损（FLAC）** | 明文：`F000{mid}.flac`；加密：`F0M0{mid}.mflac`（`size_flac`） | 明文走 `GetVkey`；加密走 `music.vkey.GetEVkey / CgiGetEVkey` 返回 `purl + ekey` | 双轨：部分老曲/账号可拿明文 `F000`，大量版权曲/新曲下发加密 `F0M0.mflac` | **明文已跑通**：`QMusicWatch`、`YAQMC`、`mygo`、`yakult`；**加密 `F0M0.mflac` 解密**：仅 `YAQMC`（`qmapi/qmc.rs` + `vkey.rs:146`）通过外部样本验证 QMC2 流式解密与随机拖动；`yakult`（`encryptedPlayback.ts`）仅能取 URL+ekey，标 `audioVerified: false` |
| **Hi-Res（24-bit 无损）** | `RS01{mid}.flac`（`size_hires`、`hires_sample`、`hires_bitdepth`） | `GetVkey / UrlGetVkey`（`YAQMC/.../qqmusic.rs:4541, 5878` 标记 `encrypted: false`） | 明文 FLAC（高码率直链）或部分曲目走加密（视版权方） | **未验证（线上会员真机验收缺失）**：`QMusicWatch/.../ApiClient.kt:214` 显式抛出 `IllegalArgumentException("Hi-Res 资源格式尚未完成兼容验证")`；`YAQMC` 代码已接 `RS01*.flac` 候选但缺会员实网验收记录；`yakult` 未列 `RS01` |
| **臻品母带（Master）** | 加密：`AIM0{mid}.mflac`；明文定义：`AI00{mid}.flac`（`size_new[0]`） | `music.vkey.GetEVkey / CgiGetEVkey` | `mflac`（QMC2 + `ekey`），线上常伴随客户端 VMP 签名/设备风控校验 | **未验证**：`QQMusicApi/modules/song.py:114` 仅定义枚举；`YAQMC/.../vkey.rs:145` 已接入 `AIM0*.mflac` 解密链路，但 `YAQMC/README.md:173-175` 明确声明**不实现 VMP 签名，未完成会员线上取源验收** |
| **臻品音质 / 臻品全景声 / 杜比全景声** | 臻品音质 `Q000.flac`/`Q0M0.mflac`（`size_new[1]`）、全景声 5.1 `Q001`/`Q0M1`（`size_new[2]`）、全景声 7.1 `Q003`/`Q0M3`（`size_new[6]`）、杜比 `D004`/`D0M4.mmp4`（`size_dolby`） | `GetEVkey`（加密）或 `GetVkey` | `mflac` / `mgg` / `mmp4`（多声道需专用解码器/杜比渲染） | **未验证**：仅 `QQMusicApi/modules/song.py:55-120` 列出前缀枚举；无任何参考项目跑通解码与线上取源，且多声道全景声在普通耳机上无意义，**建议首版不在 UI 暴露全景声/杜比，仅在验证通过后开放至 Hi-Res / 臻品母带** |

### 3.2 自适应音质策略与决策表

| 场景 | 策略规则 | 实现细节 |
| :--- | :--- | :--- |
| **网络分档默认值** | **Wi-Fi 默认**：SQ 无损（若实测 Hi-Res 稳定则可选 Hi-Res）；**移动网络（5G/4G）默认**：HQ 320k（可选标准 128k 省流） | 监听 `ConnectivityManager.NetworkCallback`，网络切换时**不中断当前正在播的曲目**，从下一首起自动生效（除非用户开启「切网立即切换」） |
| **单曲临时切档** | 全屏播放页音质徽章点击弹出选择器，仅覆盖**当前这一首歌**的播放档位；切下一首自动恢复全局网络偏好（借鉴 `YAQMC-Android/README.md:45`） | UI 标注每档「该曲是否存在（读 `file.size_* > 0`，`0` 才算确认缺失，缺失字段不乱猜，见 `QMusicWatch/.../QqQualityEvidence.kt`）」+ 预计文件体积 |
| **自动降档顺序** | 严格按 `Master (AIM0.mflac) → Hi-Res (RS01.flac) → SQ 加密 (F0M0.mflac) → SQ 明文 (F000.flac) → HQ (M800.mp3) → 标准 (M500.mp3) → 流畅 (C400.m4a)` 逐级降档 | 降档前先过滤 `size == 0` 的档位以省去无效请求；遇到 `result = 104003`（无权益）或空 `purl` 时自动尝试下一档；并在播放页徽章显示**真实交付档位**（绝不挂羊头卖狗肉，参考 `QMusicWatch/.../ApiClient.kt:220-230`） |
| **切档后进度续接** | 记录当前精确 `positionMs` 与播放态 → 预解析新档位 URL（不打断旧音轨）→ 新源准备就绪（`STATE_READY`）后执行 120ms 音量微淡出/淡入并 `seekTo(positionMs)` | 若新档位解析失败或超时（> 5s），弹出轻提示并保持原档位继续播放，绝不把当前播放搞断 |
| **30 秒试听片段识别与处理** | **三层识别**：(1) 文件名/URL 前缀为 `RS02*.mp3`（`yakult/src/protocol/playbackFiles.ts:41`）；(2) 曲目元数据 `pay.pay_play > 0` 且 `preview.try_size > 0` 而完整档位全返回 `104003`；(3) 实际解码时长 `durationMs <= 65_000` 且远小于元数据标称时长（如 30s/60s 试听） | 识别为试听后：进度条高亮显示「试听片段」区间与标签；播放页展示温和提示「当前账号无完整版权益，正在试听」；**队列连续播放时可配置「自动跳过仅试听歌曲」开关**（默认关闭，用户可开） |

### 3.3 下载与缓存策略

- **在线与下载档位解耦**：设置页提供独立配置——「在线播放（Wi-Fi / 移动网络）」与「离线下载默认档位（如固定 SQ FLAC）」，互不干扰。
- **加密缓存存法（关键合规与工程决策）**：
  - **严格只存密文（与 `YAQMC/README.md:72` 一致）**：当曲目通过 `F0M0.mflac` / `AIM0.mflac` 下发时，磁盘缓存与离线下载目录**直接保存原始加密密文字节**，绝不向公共存储落盘明文 FLAC，既符合「不绕过版权保护、不导出盗版文件」底线，又能支持边下边播的 `Progressive` 分片（参考 `YAQMC/.../streaming.rs` 512KB 分段预取）。
  - **密钥（`ekey`）来源与存储**：`ekey` 来自 `CgiGetEVkey` 响应；存入应用私有 SQLite/Room 缓存索引表时，使用 **Android Keystore AES-GCM 二次加密**，并与**当前登录账号 ID 绑定**（账号隔离锁定，参考 `QMusicWatch/README.md:27`），切号或退出登录后无法解开其他账号的加密缓存。
  - **空间占用估算与配额**：
    - 标准 128k MP3：~3.8 MB / 首（4 分钟）
    - HQ 320k MP3：~9.5 MB / 首
    - SQ FLAC（16-bit/44.1kHz）：~28–38 MB / 首
    - Hi-Res / 臻品母带（24-bit/96kHz）：~80–140 MB / 首
    - 边播边存缓存设默认上限 **4 GB**（LRU 自动淘汰，支持 1GB–16GB 可调）；手动下载单独计费不参与自动淘汰，并提供「失效缓存一键清理」。

### 3.4 与路线 C（Fork YAQMC-Android）的因果链推理

> **问题**：若高档音质（`F0M0.mflac` / `AIM0.mflac`）只有 Rust Core 路线能解，题一里 Fork YAQMC（路线 C）的权重应如何变化？

这里必须拆开**两个截然不同的技术瓶颈**来算账：

1. **瓶颈一：客户端本地解密（QMC2 `mflac` / `mgg`）**
   - 事实核查：`YAQMC` 的解密实现位于 `yaqmc-provider-qqmusic/src/qmapi/qmc.rs`，本质只是 `ekey_decrypt` + `Qmc2Map` / `Qmc2Rc4`，**并无 Rust 独占的加密黑盒**。因此，如果前提仅为「需要解 `mflac`」，路线 D（纯 Kotlin 自研 `DataSource` 解密器）完全能够追平，**路线 C 权重只小幅上升（省 3–5 天移植工作），不足以压倒路线 C 的 GPL-3.0 与双语言架构改造成本**。
2. **瓶颈二：上游取源鉴权（是否需要 VMP 签名 / 特殊设备指纹才能拿到 `AIM0.mflac` 或 `F0M0.mflac` 的 `url + ekey`）**
   - 事实核查：`YAQMC/README.md:173-175` 已经诚实交代——**就连 `YAQMC` 自己也不实现 VMP 签名**，线上臻品取源同样标「未验证」。
   - **因果推论**：
     - **情形 α（验证实验表明：普通登录态 + `CgiGetEVkey` 即可拿到 `F0M0.mflac` 与 `ekey`，仅靠 QMC2 算法即可解密播放）** → 路线 D（纯 Kotlin）稳居第一，300 行 Kotlin 解决解密，彻底享受纯 Compose + Media3 的开发效率与自由度。
     - **情形 β（验证实验表明：腾讯后续升级为更复杂的私有加密格式或强依赖 `qm-api-rs` 社区持续逆向跟进，单人无力同步移植到 Kotlin）** → **路线 C（或折中方案：路线 D 的自研 UI + 仅把 `qm-api-rs` 编译为独立只读 FFI `.so` 库，注意需接受 GPL-3.0）的权重将决定性反超**。此时应果断放弃纯 Kotlin 协议重写，转而复用 Rust 协议/解密层，但**仍然不要直接 Fork `YAQMC-Android` 的整套 UI**，而是以「自研封面驱动沉浸式 UI + 复用 Rust 解密/协议层」作为折中架构。

---

## 四、UI 逐屏规格 + 动效清单 + 自定义主题地基 + 借鉴对照表

### 4.0 核心视觉哲学：封面驱动沉浸式现代风

- **核心原则**：**好看优美第一，贴近官方第二**（只借官方 QQ 音乐的 Tab 心智与手势直觉，彻底抛弃其广告、直播弹窗、杂乱徽章与高饱和绿白割裂感）。
- **视觉语言**：以**当前播放曲目 / 当前页面主专辑封面**提取的 2–3 个和谐色相（基于 HCT 色彩空间低明度暗色提纯，避免脏灰或刺眼荧光）构成流动的「液态极光氛围底色」；正文与卡片采用半透明微磨砂/低透明度深色玻璃表面（Dark-first，浅色模式为柔和暖白+低饱和晕染），大留白、大封面、高字重排版对比（类似 Apple Music 的封面仪式感 + Salt Player 的精炼音质信息 + 现代 Compose 物理弹簧手感）。
- **全局框架**：3 个底部悬浮胶囊导航 Tab（`推荐`、`搜索`、`我的`）+ 紧贴其上的**悬浮胶囊迷你播放条**（随封面主色微染）；进入二级页或全屏播放页时底栏丝滑下沉隐藏。

### 4.1 逐屏规格（全部 11 屏）

| 屏幕 | 布局结构 | 关键组件 | 主要手势 |
| :--- | :--- | :--- | :--- |
| **1. 登录页** | 全屏深色流光氛围背景；顶部极简品牌标识与「账号权益直连，不经第三方」说明；中部大卡片承载主登录入口；底部折叠「更多方式（扫码 / 手机号 / 高级导入）」 | 主按钮「QQ 一键登录（内嵌 OAuth）」、次按钮「QQ 音乐 / 微信扫码」；**同机扫码模式**：居中高清二维码卡片 + 下方三步引导条（`保存二维码` → `打开 QQ 音乐 / 微信` → `局域网辅助扫码`）；右上角「先逛逛（访客）」 | 左右切换登录通道 Tab；扫码态下拉刷新二维码；返回键立即触发取消合同终止轮询 |
| **2. 首页（推荐，App 首屏）** | 沉浸式无界顶栏（左侧问候语+日期，右侧头像胶囊含 VIP 标识）；纵向三段式流式布局：**① Hero 每日推荐大卡**（取日推首曲封面做全幅渐变卡片，大标题「今日日推 30 首」+ 右下角悬浮一键播放）→ **② 推荐歌单横向大卡画廊**（1:1 大圆角封面 + 底部渐暗标题，无杂乱播放量角标）→ **③ 推荐歌曲 / 猜你喜欢 3 行分页横滑列表**（附「换一换」胶囊按钮） | Hero 动态取色卡片、横向 Pager/LazyRow 画廊、轻量歌曲行（左 48dp 圆角封面、中歌名/歌手+音质微标、右「更多」菜单） | 下拉刷新整个推荐流；Hero 卡点击进日推列表、点右下角按钮直接播；歌曲行左滑快捷「下一首播放」 |
| **3. 搜索** | 顶部全宽悬浮搜索胶囊（自动聚焦）；未输入态展示「搜索历史」流式标签（右上角垃圾桶清空）+ 极简热搜词（可关）；输入中实时浮层展示搜索建议（`SmartBox`）；结果态顶部 4 个胶囊 Tab（`歌曲` / `歌手` / `专辑` / `歌单`）+ 分页列表 | 实时防抖输入框、流式历史 Chip、建议高亮列表、四类结果分页列表（歌曲支持试听/无版权灰显标记） | 滚动列表自动收起软键盘；4 个结果 Tab 支持左右滑动切换；搜索历史长按单条删除 |
| **4. 我的音乐库** | 顶部账号信息玻璃横幅（头像、昵称、绿钻/超会状态、离线缓存快捷入口、设置齿轮）；下方超大「**我喜欢**」专属双栏卡片（左半边取最近喜欢歌曲封面拼贴/主色渐变 + 歌曲总数 + 一键随机播放按钮）；再下方分两段：`自建歌单`、`收藏歌单`（网格/列表一键切换） | 账号状态横幅、「我喜欢」Hero 卡片、歌单卡片（离线已缓存歌单带微弱云端对勾标记）、本地+云端合并的「最近播放」横向精简条 | 下拉同步最新歌单列表；长按歌单弹出「缓存整张歌单 / 播放全部」快捷菜单 |
| **5. 歌单详情** | 沉浸式可折叠头图：顶部居中大尺寸 1:1 封面（220dp，带柔和彩色扩散投影），背景为封面主色向深色底平滑过渡的垂直渐变；封面下方居左/居中歌单名、创建者、简介（单行展开）；操作栏为「播放全部（主色高对比胶囊）」+「随机播放」+「歌单内搜索」+「批量缓存」；下方歌曲列表 | 折叠 TopAppBar（上滑后封面缩放淡出，标题吸顶，底部操作栏吸顶）、歌单内实时过滤条、歌曲项（当前播放曲目带动态音柱微动画） | 上滑平滑折叠头图；歌单内左滑单曲「下一首播放」；长按单曲弹出全功能底部弹窗（加歌单/看歌手/看专辑/下载） |
| **6. 歌手 / 专辑落地页** | 复用歌单详情的沉浸式折叠骨架，更精简：**专辑页**顶部大封面 + 发行年份/流派/简介折叠卡 + 曲目序号列表；**歌手页**顶部圆形/宽幅艺人头像 + 封面主色晕染 + 两栏切换（`热门歌曲` / `专辑列表`） | 艺人/专辑头图、折叠简介弹窗、热门曲目分页列表、专辑 2 列网格 | 上滑折叠头图；歌手页左右滑动切换「热门歌曲 / 专辑」；点击直接起播并替换/插入队列 |
| **7. 全屏播放页** | **视觉绝对主角**：全屏动态流动的封面极光背景（非静态黑底）；顶栏极简（左下滑收起箭头、中来源提示如「来自：每日推荐」、右更多菜单）；中上部大尺寸无边框封面（占屏宽 82%，圆角 20dp，带真实物理投影，暂停时轻微缩小 0.92x）；中下部歌名（超长平滑跑马灯）+ 歌手（可点进落地页）+ 红心按钮；紧接粗细呼吸感进度条（含**音质徽章**点击直达切档 + 试听区间高亮）；底部大尺寸播控三键（上一首 / 播放暂停 / 下一首）+ 最底行 4 个工具图标（循环模式 / **歌词切换** / 下载 / 队列抽屉） | 动态背景层、封面容器（支持共享元素）、音质与码率徽章（如 `SQ · FLAC`）、呼吸进度条（拖动时轨道增粗并悬浮显示预览时间与对应歌词句） | **下滑整页跟手收起**回迷你播放条；**封面区域左右滑动切歌**（带物理跟手回弹）；**点击封面或左滑整页进入歌词页**；长按音质徽章查看当前码率/采样率/加密状态详情 |
| **8. 队列抽屉** | 从全屏播放页底部升起的 72% 高度磨砂圆角 `ModalBottomSheet`；顶栏显示「当前队列（N 首）」+ 播放模式胶囊切换（顺序/单曲/随机列表）+ 清空按钮；中间可拖动重排列表，自动定位并高亮当前播放曲目 | 拖拽手柄（右侧）、当前曲目呼吸高亮底色、顶部「定位到正在播放」浮动小按钮（滚动偏离时出现） | 长按手柄拖动排序（伴随轻触觉反馈）；单曲左滑移出队列；下拉抽屉关闭 |
| **9. 歌词页** | 延续全屏播放页的同一层动态封面背景（不重新初始化，零闪烁）；顶部紧凑迷你曲目条（44dp 小封面 + 歌名/歌手 + 关闭/返回封面）；主体 75% 高度为全屏逐字歌词滚轴（居中或左对齐可配，默认左对齐大字号 26sp Bold，参考 Apple Music 现代感）；非当前句低透明度 + 轻微缩放（焦平面层次）；底部紧凑控制条（翻译/罗马音开关、时间校准 `±0.5s`、暂停/播放） | 逐字歌词渲染器（支持原词 + 翻译 + 罗马音三层排版）、滚动浏览时的「点击该句跳转」时间浮标、右下角「回到当前」悬浮按钮 | 上下自由滑动浏览歌词（不打断播放，停手 3 秒自动平滑回弹到当前句，参考 `QMusicWatch/README.md:19`）；**点击任意歌词行直接 Seek 到该句**；右滑返回封面页 |
| **10. 下载管理** | 顶栏双 Tab（`已下载` / `下载中`）+ 存储占用胶囊条（显示已下载体积、在线缓存体积与一键清理缓存）；列表展示歌曲 + 真实已落盘音质标（`SQ 密文` / `HQ`）+ 下载进度环 | 存储空间可视化进度条、并发任务控制（全部暂停/继续）、单曲删除与按歌单分组筛选 | 左滑删除离线文件；点击已下载歌曲优先走本地密文流零流量秒播 |
| **11. 设置与音质选择器** | 分组清晰的卡片式设置页：`账号与安全`（设备信息/退出）、`音质与缓存`（Wi-Fi 默认档、移动网络默认档、下载默认档、仅试听自动跳过、缓存上限）、`外观与主题`（预留入口：深浅色、封面动态取色开关、歌词排版）、`播放行为`（允许与其他应用共存、耳机线控、实验性云端上报开关）、`诊断与关于`；**音质选择器**为独立复用 `ModalBottomSheet`，每档展示标题、格式说明、预计体积与本曲可用状态 | 分组设置卡片、音质底部抽屉（不可用档位灰显并说明「该曲无此音源」或「需会员权益」） | 点选即生效并持久化至 DataStore；音质抽屉支持点击外部或下滑关闭 |

### 4.2 动效清单与 REDMI K80 性能红线

| 动效项 | 触发场景 | 时长与曲线建议值 | Jetpack Compose 实现路径 |
| :--- | :--- | :--- | :--- |
| **1. 迷你播放条 → 全屏播放页共享元素过渡** | 点击迷你播放条或上滑拉起全屏播放页；下滑收起返回 | 展开/收起统一使用弹簧物理曲线：`spring(dampingRatio = 0.86f, stiffness = 360f)`（约 340ms，无回弹过冲，跟手可随时打断） | Compose 1.7+ `SharedTransitionLayout` + `Modifier.sharedElement()`（绑定封面 `key = "cover_${track.id}"`）与 `Modifier.sharedBounds()`（绑定歌名与底板容器），底栏与播控区配合 `animateEnterExit` 错峰 60ms 淡入，确保封面、歌名位置与圆角连续插值，绝不跳变 |
| **2. 封面主色提取 + 动态背景渐变流动 + 切歌过渡** | 切歌、打开全屏播放页/首页 Hero 卡片 | 主色切换：`tween(durationMillis = 750, easing = FastOutSlowInEasing)`；背景极光缓慢呼吸周期：`12_000ms` 无限往复（仅在播放页可见且未暂停时运行） | 后台 `Dispatchers.Default` 将 Coil 加载的封面**降采样至 64×64**（参考 `QMusicWatch/.../ArtworkAccent.kt`），用 HCT/Palette 提取 3 个主/辅/暗色并写入 LRU 缓存；渲染层在 Android 13+（REDMI K80 原生支持）用 **AGSL `RuntimeShader`** 在单次 GPU Draw Call 中绘制 3 球柔和网格渐变流动，颜色参数通过 `animateColorAsState` 传入；降级路径为双层 `RadialGradient` `drawBehind` |
| **3. 逐字歌词高亮扫过 + 切歌进出场** | 播放进度推进；切歌时旧歌词淡出、新歌词入场 | 逐字扫过：实时跟随 `withFrameNanos` 120Hz vsync（绝不用 `snapshotFlow` 跳帧，参考 `YAQMC-Android/.../NativeAmllLyrics.kt:91-97`）；焦点行滚动：`spring(0.85f, 320f)`；切歌进出场：`fadeOut(180ms)` + `fadeIn(240ms) + slideInVertically(12dp)` | 每行歌词使用 `drawWithContent` + 局部 `CompositingStrategy.Offscreen`（**仅限于当前正在唱的 1 行**，绝不给整屏加）配合 `BlendMode.SrcIn` 水平渐变刷实现丝滑逐字染色；非当前行通过 `graphicsLayer { scaleX; scaleY; alpha }` 实现焦平面景深，不触发重组与重新测量 |
| **4. 歌单页头图折叠 + 列表滚动 + 页面转场** | 歌单/专辑/歌手页上下滑动；二级页面 Push/Pop | 页面转场：`fadeIn(220ms) + slideInHorizontally(initialOffsetX = { it / 8 }, tween(280, FastOutSlowInEasing))`；折叠跟手为 1:1 滚动进度映射 | `NestedScrollConnection` 收集滚动偏移，全部形变（封面缩放、视差位移、标题透明度）写在 `Modifier.graphicsLayer { ... }` lambda 内，跳过 Composition 与 Layout 阶段，仅走 Draw 阶段 |
| **5. 微交互（点按、收藏爱心、队列拖动）** | 按钮按下、点击红心、长按拖动队列项 | 点按缩放：`spring(0.75f, 600f)` 缩至 `0.95f`；红心爆发：`spring(0.55f, 450f)` 弹跳 `1.0 → 1.28 → 1.0` + 6 颗轻粒子 `Canvas` 扩散 360ms；队列拖动抬升：`animateDpAsState(8.dp)` + `HapticFeedbackType.LongPress` | 封装统一 `Modifier.pressScale()`；队列重排使用 LazyColumn `animateItem()` + 拖拽偏移 `graphicsLayer { translationY }` |

#### REDMI K80（骁龙 8 Gen 3 / 2K 120Hz OLED）性能红线

- **高刷锁定**：借鉴 `YAQMC-Android/.../NativePlayerScreen.kt:46-66`，在全屏播放页与歌词页激活时通过 `window.attributes.preferredDisplayModeId` 请求 120Hz 档位，防止 HyperOS 自适应刷新率在歌词滚轴时把帧率锁死在 60Hz。
- **严禁整屏实时高斯模糊 / 整屏离屏重绘**：
  - **代价**：在 2K（1440×3200）分辨率下每帧对整屏执行 `Modifier.blur()` 或 `RenderEffect.createBlurEffect` 会造成极高 GPU 带宽与功耗（实测功耗飙升、连续切歌或滑动歌词时掉帧发热）；对整个 `LazyColumn` 加 `CompositingStrategy.Offscreen` 同样会每帧分配 2K 离屏 FBO。
  - **强制替代方案**：
    1. 播放页动态背景用 **AGSL 数学渐变着色器**（零采样模糊，GPU 耗时 < 0.3ms/帧）；
    2. 若用户未来选择「封面模糊背景」或「自定义图片模糊」，**切歌/选图时在后台线程生成一张 128×128 静态降采样模糊 Bitmap 缓存**，渲染时双线性放大贴图 + 静态 Scrim，零实时模糊开销；
    3. 歌词页边缘渐隐仅在顶/底各叠一条 48dp 渐变遮罩（或仅用轻量 `drawWithContent`），绝不对整屏做复杂离屏合成。

### 4.3 自定义主题地基（第二阶段功能，首版预留架构）

#### 1. 粒度可行性与代价评估

| 主题粒度 | 可行性 | 实现代价 | 设计与优先级规则 |
| :--- | :--- | :--- | :--- |
| **预设主题包**（如「极夜流光」「雾白纸感」「琥珀黑胶」「深海靛蓝」） | 高 | 低（1–2 天） | 本质是一组经过人工审美校对的 Token JSON，零翻车风险，最适合作为第二阶段首批上线功能 |
| **用户自选主色与渐变** | 高 | 低–中（2 天） | 参考 `YAQMC-Android/.../NativeAppearance.kt` 用 `material-color-utilities`（HCT 色彩空间）从单个 Seed 色自动派生整套和谐色阶，严禁让用户分别乱填 20 个色值 |
| **封面动态取色** | 高（首版内置） | 低（已在首版实现） | **定位为「自动动态主题层（Dynamic Overlay）」而非普通手动主题**。**共存与优先级规则**：全局分两档模式——(a)「沉浸跟随（默认）」：全局框架用用户所选主题（或默认深色），**播放页 / 歌词页 / 首页 Hero / 迷你播放条由封面动态取色覆盖**；(b)「锁定手动主题」：封面取色权重降为 `0%`（或可选 `低强度 30% 混色`），全 App 严格服从用户手选色盘 |
| **深浅色模式** | 高 | 低（首版即做双 Token 集） | 支持「跟随系统 / 强制深色 / 强制浅色」；封面取色在浅色模式下自动将背景提亮至高明度低饱和柔光，在深色模式下压暗至低明度高氛围暗色 |
| **播放页与歌词页独立配色与背景**（纯色 / 渐变 / 封面模糊 / 自定义图片） | 高 | 中（3 天） | 独立为 `PlayerStageTheme` 子槽位，与浏览页解耦；自定义图片必须复制到应用私有目录并预生成降采样版本 + 自动计算亮度加压暗遮罩 |

#### 2. 技术地基设计（首版必须埋好）

- **全量 Design Token 化**：严禁在 Composable 里硬编码 `Color(0xFF...)`、圆角数值或动画时长。首版即建立 4 组 `@Immutable` Token 对象通过 `CompositionLocalProvider` 注入：
  - `AppColorTokens`（Surface 层级、Accent、OnSurface 主/次/弱、Scrim、DynamicAmbient 3 色）
  - `AppShapeTokens`（封面圆角、卡片圆角、胶囊圆角）
  - `AppMotionTokens`（Standard/Expressive 弹簧参数、切换时长、是否开启减动画模式）
  - `PlayerStageTokens`（背景模式枚举、封面投影强度、歌词高亮色与焦平面透明度）
- **存储格式**：使用版本化 JSON Schema（`schemaVersion: 1`）存入 Proto/Preferences DataStore；自定义背景图片单独存于 `filesDir/themes/assets/{sha256}.webp`，仅在 JSON 中存相对哈希引用（参考 `YAQMC-Android/.../NativeBackgroundAssets.kt`）。
- **切换主题过渡动效**：颜色类 Token 在根层通过 `animateColorAsState(tween(350ms))` 平滑插值，**绝不销毁重建 Activity**；背景模式切换使用 260ms `Crossfade`。
- **主题导入导出 / 分享格式预留**：**只预留 Schema 与纯 JSON 导出/导入接口，首版不做社区广场也不打包图片进 ZIP**。预留结构包含 `schemaVersion`、`meta`（名称/作者）、`seedColor`、`colorStyle`、`darkMode`、`playerStage`、`lyricStyle` 字段，导入时强制过 Schema 校验与合法性归一化（参考 `NativeAppearanceModels.kt:61-72`）。

#### 3. 与「封面驱动沉浸式现代风」的关系与防破坏护栏

- **易与难**：本方向**天生容易长出「氛围型主题」**（因为底色、卡片透明度、封面取色引擎本来就是数据驱动的），但**比极简列表风更怕「破坏整体和谐的乱配色」**——一旦用户选了高饱和荧光背景或纯白高对比自拍图当播放页背景，会导致极光层次感消失、歌词与播控按钮完全不可读。
- **兜底约束（三条铁律）**：
  1. **分层开放 Token**：对用户开放 `seedColor`、`colorStyle`、`surfaceAlpha（限定 0.78–1.0）`、`playerBackgroundMode`、`lyricAlign/Scale`；**锁死排版字阶、间距网格、共享元素几何与动效曲线**，不开放任意独立控件色值。
  2. **自动对比度护栏（WCAG ≥ 4.5）**：参考 `YAQMC-Android/.../NativeAppearanceModels.kt:42-53`，所有前景文字与图标在渲染前自动计算与背景的相对亮度比，低于 `4.5:1` 时自动介入动态 Scrim 暗/亮遮罩或切换前景色。
  3. **动效与封面取色降级无损**：即使关闭封面取色改为纯黑/纯色主题，仍保留大封面投影、呼吸进度条与共享元素转场，确保「现代感」不塌房。

#### 4. 换主题 / 动态取色性能红线

- **严禁在 `Composition` 根层直接读取高频变化的颜色状态触发整树重组**：动态背景颜色与渐变动效状态**只下沉到 `Modifier.drawBehind` / `graphicsLayer` Lambda 内读取**（Defer Reads），确保切歌渐变 750ms 期间 0 次多余的 Composable 重组。
- **取色异步化与缓存**：封面取色固定在 `Dispatchers.Default` 对 64×64 缩略图运算（单次 < 2ms），结果按 `albumMid/artworkUrl` 做内存 + 磁盘 LRU 缓存，切回已播曲目零计算延迟。

### 4.4 招牌预设示范主题：曳尔沐主题（Elyms）

作为第二阶段自定义主题系统的**首个内置示范/招牌主题**，曳尔沐主题基于参考图（`/opt/orca-trial/qqmusic-discuss/assets/elyms-theme-reference.webp`：Q 版白边贴纸风，银白长发带冷蓝灰阴影、蓝紫渐变瞳、樱花粉紫爱心发夹、冷白衣衫 + 钴蓝蝴蝶结 + 渐彩工牌）提取完整色板与受控装饰方案，不把图片素材写入任何代码参考仓。

#### 1. 深浅两套完整色板 Token 取值与可读性依据

- **主色 vs 点缀色分工与对比度依据**：
  - **深蓝 / 蓝紫（蝴蝶结与瞳色系）为主色（`primary`）**，**樱花粉紫（爱心发饰系）为强调/点缀色（`accent`）**。
  - **理由**：浅色基底（银白 `#F5F8FC`）下，发夹原色樱花粉（`#E892DA`）的 WCAG 对比度仅约 `2.1:1`，无法满足按钮文字与控件 `≥ 4.5:1`（大元素 `≥ 3:1`）的可读性底线，若强行压暗成深玫红会破坏角色清透银蓝气质；而蝴蝶结深钴蓝（`#284B9E`）在银白底上对比度达 `8.2:1`（AAA 级），稳重通透。深色基底（极夜海军蓝 `#0E1320`）下，蓝紫瞳色提亮版（`#7EA4FF`）对比度约 `7.6:1`，久看不刺眼；而樱花粉（`#F2A3E4`）在深底上对比度达 `9.8:1`，用作**局部情绪点缀**（红心收藏激活、逐字歌词高亮扫过微光、VIP/音质微标、极光背景第三缕微弱粉紫光晕）既具极高辨识度，又避免大面积甜腻喧宾夺主。

| Token 键名 | 视觉角色与提取来源 | 深色模式「极夜银蓝」（Dark） | 浅色模式「晨雾银白」（Light） | 对比度 / 用途说明 |
| :--- | :--- | :--- | :--- | :--- |
| `bgBase` | 页面基底（深：蝴蝶结暗影延伸；浅：银白长发高光） | `#0E1320` | `#F5F8FC` | 保持冷调银蓝底蕴，避免死黑或刺眼纯白 |
| `surfaceContainer` | 卡片 / 列表容器表面（发丝冷蓝灰阴影调和） | `#171F33`（玻璃态 86% alpha） | `#EBF1F9`（玻璃态 92% alpha） | 承载歌单卡片、底栏胶囊与设置分组 |
| `surfaceElevated` | 弹窗 / 队列抽屉 / 迷你播放条浮层 | `#1F2A44` | `#FFFFFF`（带 `#C9D5E8` 1dp 描边） | 与基底形成清晰层级 |
| `primary` | **主色**（深：蓝紫瞳提亮；浅：深蓝蝴蝶结） | `#7EA4FF` | `#284B9E` | 主按钮、选中 Tab、进度条已播轨道、链接（对基底均 `> 7.5:1`） |
| `onPrimary` | 主色容器上文字与图标 | `#0B1224` | `#F8FAFF` | 保证主操作按钮清晰可读（`> 8.0:1`） |
| `accent` | **强调/点缀色**（粉色爱心发夹） | `#F2A3E4` | `#C85AB8`（浅底微压暗） | 红心收藏激活、微标高光、选中态微粒；浅色模式微压暗以满足图标 `≥ 3.5:1` |
| `textPrimary` | 主正文 / 歌名（深：银白发高光；浅：贴纸深墨蓝描边） | `#EEF3FC` | `#1C2436` | 对比度 `> 13:1` |
| `textSecondary` | 副文本 / 歌手名 / 时长（发丝浅蓝灰） | `#9AA9C6` | `#556482` | 对比度 `> 5.5:1` |
| `lyricActive` | **逐字歌词高亮色**（蓝紫瞳 → 樱花粉微渐变扫过） | `#F4F7FF`（已唱扫过尾迹 `#F2A3E4` → `#8CB0FF`） | `#1D3A7A`（已唱扫过尾迹 `#C85AB8` → `#284B9E`） | 保持银白/深蓝主体高可读性，仅在扫过前沿带出角色粉紫光韵 |
| `lyricInactive` | 非当前句歌词 | `#9AA9C6`（38% alpha） | `#556482`（42% alpha） | 配合焦平面缩放，突出当前演唱句 |
| `ambientMesh[0..2]` | 播放页默认三色极光（锁定主题或无封面时） | `["#1B3168", "#3B4B8C", "#5B3560"]` | `["#DCE7F9", "#E5DDF7", "#F7E2F2"]` | 与「封面驱动沉浸式现代风」的 AGSL 流光着色器无缝衔接；开启「沉浸跟随」时仍优先让位给当前专辑封面主色 |

#### 2. Q 版贴纸风小人装饰落点评估与代价核算

- **硬性约束**：(1) 所有装饰受全局「主题装饰开关」控制，一键全关后退化为纯色板主题；(2) 布局层安全区互斥，绝不遮挡任何按钮、进度条、二维码或封面主体；(3) **歌词页严禁放置任何人物装饰**，确保逐字歌词零干扰。

| 落点位置 | 适合度 | 呈现形式与交互约束 |
| :--- | :--- | :--- |
| **登录页** | **高（推荐）** | 居中登录卡片顶缘居中/右上探头贴纸（72–84dp，保留标志性白边描边 + 轻阴影），不挡输入框与二维码 |
| **空状态（空歌单 / 无搜索结果）** | **极高（最推荐）** | 居中静态贴纸小人（96–112dp）+ 轻文案，情绪价值最高且零操作干扰 |
| **加载动画** | **中（限冷启动）** | 仅用于全页首次加载/冷启动空屏，采用轻量微浮动；**禁止**在切歌缓冲或列表上拉分页时弹出 |
| **播放页角落** | **低–中（默认关）** | 仅作为独立子开关（默认关闭）的极小贴纸印章（≤ 36–40dp），置于顶栏空白装饰位，**严禁贴在封面图上或靠近播控区** |
| **关于页** | **高（推荐）** | 顶部品牌/版本卡居中展示（112dp），点击可触发一次轻弹性摇晃微交互 |
| **主题预览图** | **极高（必做）** | 作为「外观与主题」预设卡片的主视觉缩略图，直观展示银蓝粉配色与贴纸风 |

- **尺寸 / 帧率 / 包体代价核算（静态贴纸 vs 动效装饰分开算）**：
  - **静态贴纸**：单张导出 `384×384 px` 带 Alpha 透明通道的 WebP（覆盖 3x/4x 屏 96–128dp 锐利显示），单张包体 **18–35 KB**；内置 3–4 个场景姿势合计 **< 140 KB**；单张解码常驻内存约 `576 KB`，渲染帧率开销 **0（静态纹理）**。
  - **动效装饰**：**禁止**打包逐帧 PNG/GIF 序列（60 帧全尺寸图易超 3–5 MB 且暴涨内存）。仅允许两种低代价实现：(a) **Compose 属性微动效驱动单张静态贴纸**（上下 4dp 正弦呼吸浮动或点击弹性轻晃，`graphicsLayer` 变换，包体增量 **0 KB**，GPU 开销 < 0.1ms/帧）；(b) **Lottie 矢量动效**（限空状态/冷启动，锁定 30fps，单文件 **≤ 60 KB**，离屏立即停播释放）。

#### 3. 与主题系统及 Token 体系的关系

- **示范主题即 Token 系统的第一组完整取值**：曳尔沐主题不写任何页面级 `if (theme == "elyms")` 硬编码分支，而是直接实例化 `AppThemeConfig(schemaVersion = 1)` 的第一份官方内置 JSON（同时包含 `dark` 与 `light` 两套 `AppColorTokens`、`PlayerStageTokens` 与可选 `ThemeDecorationTokens`），用于端到端验证整套 Token 引擎的表达力。
- **装饰位（`DecorationSlot`）进主题格式但强受限**：将 `decorations` 作为**可选字段**纳入主题 Schema 与 `LocalThemeDecorations`，仅开放固定枚举槽位（`loginHeader`、`emptyState`、`aboutHeader`、`themePreview`、`playerCorner`）及 `enabled` / `motionMode (NONE | GENTLE_FLOAT)` / `assetRef` 三个受控属性，**不允许主题文件自定义坐标、尺寸或覆盖布局**；普通纯色/渐变主题省略该字段即可。
- **首版预留边界**：首版（MVP）**不内置图片素材、不写动效引擎**，仅预留三处零成本地基——(1) 主题数据模型与 JSON Schema 预留可选 `decorations` 块（默认 `null`）；(2) 提供 `LocalThemeDecorations`（首版默认 `NoOp`）；(3) 在登录页、空状态、关于页、主题预览卡预埋 `DecorationSlot(slotId)` 占位函数（首版直接 `return`，零额外布局与性能开销），第二阶段填入曳尔沐预设包即可无痛上线。

### 4.5 借鉴对照表

| 参考对象 | 证据来源 | 借什么（吸收优点） | 不借什么（明确规避） |
| :--- | :--- | :--- | :--- |
| **官方 QQ 音乐** | 产品印象 | 底部核心心智（推荐首屏 + 搜索 + 我的）、歌单内搜索、切歌音质徽章直达切档、我喜欢与自建歌单双区组织 | 不借其高饱和绿白视觉长相、首页信息流过载、广告/直播/扑通社区/勋章弹窗、冗余音效入口 |
| **YAQMC-Android** | `NativePlayerScreen.kt`、`NativeAmllLyrics.kt`、`NativeAppearance.kt`、`NativeAppearanceModels.kt` | 播放页锁定 120Hz 刷新率（`PlayerHighRefresh`）、`withFrameNanos` 直推逐字歌词消除跳帧、MaterialKolor HCT 单种子色派生与 WCAG ≥ 4.5 对比度护栏、单曲切档切歌恢复默认 | 不借其偏桌面移植感的功能堆砌与保守卡片造型、不借其 Rust/JNI 双语言耦合 |
| **QMusicWatch** | `ArtworkAccent.kt`、`LyricMotion.kt`、`QqQrcDecoder.kt`、`SessionVault.kt` | 64×64 下采样低开销封面取色与缓存、歌词焦平面平滑函数与 200ms 有界时间外推、浏览歌词停手 3 秒自动回弹不打断播放、纯 Kotlin 有界 QRC 3DES 解密、Keystore 读失败退避不删会话 | 不借手表端受限的圆屏紧凑布局与大字号单列分页、不借其未开源登录服务端模式 |
| **Salt Player（椒盐音乐）** | 产品印象 | 沉浸式封面流光背景的细腻质感、克制清晰的音频格式/码率/采样率徽章呈现、精致的播放页交互细节与丝滑流畅度 | 不借其本地音乐扫描/文件夹管理/复杂 DSP 均衡器与多套繁杂参数开关 |
| **Apple Music** | 产品印象 | 封面作为视觉绝对主角的大比例留白与柔和彩色投影、全屏逐字歌词的大字号左对齐焦平面景深、迷你播放条到全屏页的自然纵深感 | 不借其强依赖整屏高开销实时高斯模糊的渲染策略、不借其偏封闭的队列逻辑 |
| **Spotify** | 产品印象 | 极低的首页发现门槛（每日推荐大卡 + 一键起播）、干脆利落的搜索与胶囊筛选、跨页面极快的点击反馈与零犹豫动效节奏 | 不借其信息密度过高的播客/短视频混排与千篇一律的暗绿灰卡片风格 |

---

## 五、风险清单与开工前验证实验

### 5.1 风险清单与对策

| 风险项 | 风险描述 | 可落地对策 |
| :--- | :--- | :--- |
| **1. 协议签名与接口变更** | 腾讯更新 `zzc` 签名算法、CGI `module/method` 或强制升级客户端版本号 `cv`，导致全线接口返回错误或空数据 | 将全部协议映射、签名函数与 `comm` 头隔离在独立 `:protocol` 模块，实现 `MusicBackend` 抽象；紧跟 `QQMusicApi` / `qq-music-api-yakult` 上游更新日志；预留切换至自托管网关的逃生通道 |
| **2. 登录风控与设备数限制** | 频繁重登、跨境 IP 或每次生成随机设备 ID 触发 `20279`（设备超限）、`104604`（频控）或滑块验证 | 首次安装生成并持久化固定虚拟 `QIMEI/GUID`；严格遵守刷新单飞锁与退避策略；大陆真机直连不绕海外代理；非显式用户操作绝不发起写回与上报请求 |
| **3. 凭据与 `ekey` 泄露** | 日志打印、崩溃上报、明文 SharedPreferences 或截屏导致 `musickey`/`refresh_token`/`ekey` 泄露 | Keystore AES-256-GCM + AAD 加密落盘；所有 HTTP 拦截器与诊断日志接入强制脱敏过滤器（参考 `YAQMC/.../redaction.rs`）；OAuth 登录页强制 `FLAG_SECURE` 防截屏；内存密钥用后最小化驻留 |
| **4. 开源许可证传染** | 误复制 `YAQMC`（GPL-3.0）或 `mygo-music-qqmusic`（AGPL-3.0）源码导致无法保持代码许可独立 | 路线 D 净室重写协议与 QMC2 解密，仅借鉴公开协议字段与算法原理；若参考 `QMusicWatch`（Apache-2.0）或 `qq-music-api-yakult`（MIT），按要求保留 `NOTICE` 声明 |
| **5. 单人维护的可持续性** | 功能膨胀导致协议修复、UI 打磨与兼容测试顾此失彼，项目烂尾 | 严守简报「精简版范围」（坚决砍掉 DSP/排行榜/评论/MV/社交）；首版聚焦「能稳定登录 + 好看好用听歌 + 逐字歌词」闭环；写好协议层 Mock 合同测试与最小真机冒烟清单，降低每次修复的回归成本 |

### 5.2 开工前验证实验顺序（不替用户登录真实账号，仅定义可复现方法与淘汰线）

所有实验按**依赖从底向上、风险从高到低**排序，使用独立轻量验证脚本/最小 Android Demo 由用户本人在受控环境下用自己的账号执行（严禁把真实凭据写入仓库或日志）：

| 顺序 | 实验名称 | 验证目标 | 执行方法（受控自测） | 失败意味着哪条路线出局 |
| :--- | :--- | :--- | :--- | :--- |
| **实验 1** | **登录取凭据与刷新闭环** | 验证在 REDMI K80 上能否通过 (a) 内嵌 OAuth WebView（拉起本机 QQ）与 (b) 扫码通道拿到完整 `musicid/musickey/refresh_token/encryptUin`，且能通过 `LoginServer/Login (loginMode=2)` 成功刷新 | 写最小 Kotlin `OAuthActivity` 原型 + 独立命令行扫码探测脚本；记录是否触发 `20279`/滑块、同机 `wtloginmqq://` 回跳是否顺畅、刷新前后 `musicid` 是否一致 | 若内嵌 OAuth 在 REDMI K80 无法回跳或全线被拒，**OAuth 主选出局**，切为「QQ 音乐 App MQTT 扫码主选 + 手机验证码兜底」；若本地直连登录通道均被风控拦截而自托管网关可过，则**纯本地登录出局**，改由路线 B 承担登录中继 |
| **实验 2** | **私有歌单与我喜欢拉取** | 验证拿到凭据后能否完整拉取用户自建私有歌单、「我喜欢（`dirId=201`）」及超 500 首大歌单分页，且在韩国 VPS（若同时测路线 B）对比大陆直连是否出现歌单/搜索结果变灰差异 | 用实验 1 所得本地加密会话调 `GetPlaylistByUin` + `CgiGetDiss` 分页；若考虑路线 B，在同一时间用同一账号对比韩国服务器出口与本地直连的返回条目数与可播标志 | 若韩国服务器出口出现大片版权变灰或搜索为空，**路线 B（纯韩国节点直出）直接出局**；若直连成功则确认核心数据链路成立 |
| **实验 3** | **会员曲目直链取源与真实播出** | 验证一首明确需要绿钻会员的曲目能否通过 `GetVkey` 拿到完整长度（非 `RS02` 30s 试听）的 `M800.mp3` 与 `F000.flac`，并在 Media3 `ExoPlayer` 中完整播放且支持随机 Seek | 选取 3 首不同版权方会员曲目，校验返回 `purl` 文件名前缀、HTTP 200/206 Range 支持及解码总时长是否与元数据一致 | 若 `GetVkey` 全线返回 `104003` 或仅给 30s 试听（即使账号有会员），说明当前 `comm`/签名头已过时，**暂停 UI 开发优先更新协议签名**；若全部失败则自研项目整体需重新评估 |
| **实验 4** | **高档音质（`F0M0.mflac` / `RS01.flac` / `AIM0.mflac`）取源与解密** | 核实账号权益内：(1) `RS01.flac`（Hi-Res）能否直接取到明文流；(2) `CgiGetEVkey` 能否无 VMP 签名拿到 `F0M0.mflac` 与 `AIM0.mflac` 的 `url + ekey`；(3) 纯 Kotlin QMC2 解密器能否离线+边下边播正确解出标准 FLAC 帧头（`fLaC`）并拖动不爆音 | 先用离线合成/公开测试样本验证 Kotlin `Qmc2Map`/`Qmc2Rc4` 与 `YAQMC` 输出字节级一致；再由用户账号实测 `CgiGetEVkey` 返回 `ekey` 并挂 Media3 自定义 `DataSource` 试播 | 若 `AIM0.mflac` 因缺 VMP 签名拿不到 `url/ekey`，**臻品母带不进首版**（路线 C 也同样拿不到，不加分）；若 `F0M0.mflac` 可拿但 Kotlin 解密/协议跟进成本远超预期，则触发第三章因果链，**路线 D 协议解密层出局，切为「自研 UI + Rust Core FFI」** |
| **实验 5** | **受控写回验证（低风险单曲红心）** | 验证 `PlaylistDetailWrite / AddSonglist & DelSonglist (dirId=201)` 写回「我喜欢」后，官方 QQ 音乐 App 能立即看到变更且不触发风控 | 选 1 首测试曲目执行「加红心 → `IsSongFanByMid` 回读 → 官方 App 核对 → 取消红心恢复」单次闭环 | 若写回报错或触发账号安全提示，**首版彻底关闭所有写回功能**，保持纯只读客户端 |

---

## 六、我反对的

1. **我反对直接 Fork `YAQMC-Android`（路线 C）作为本项目起点**。
   表面看 Fork 能省两周协议开发，实则是用**长期双语言架构负债（Kotlin + Rust + JNI）+ GPL-3.0 强传染约束 + 桌面派生 UI 的沉重包袱**，去换一个纯 Kotlin 300 行代码就能解决的 QMC2 解密器和一套仍未跑通 VMP 臻品取源的协议层。本项目最高优先级是「封面驱动沉浸式现代风」的极致移动端体验，在别人的 UI 骨架上大动干戈地魔改，成本比纯 Kotlin + Compose 从零构建更高，且每次合并上游更新都会陷入无尽冲突。
2. **我反对在 Android 移动端用「整屏实时高斯模糊」实现封面沉浸背景**。
   很多播放器为了追求所谓的「Apple Music 味」，直接把封面放大铺满全屏再套一个 `Modifier.blur(80.dp)` 并做实时旋转。在 REDMI K80 的 2K 120Hz 屏幕上，这是典型的视觉偷懒与性能灾难——功耗剧增、切歌与歌词滚动掉帧。正确做法是**64×64 异步 HCT 取色 + AGSL 数学流光着色器（或预模糊静态低分贴图）**，观感更通透现代，GPU 耗时不到实时模糊的十分之一。
3. **我反对盲目把登录与音乐代理全托管到韩国 VPS（无验证直接拍板路线 B）**。
   把个人 QQ 音乐 `musickey` 与 `refresh_token` 长期放在海外公网服务器，既扩大了凭据泄露攻击面，又把大陆真机天然的国内网络优势硬生生变成「跨境延迟 + 海外 IP 版权变灰 + 风控雷区」。除非验证实验证明纯本地协议不可维护且海外出口无地区限制，否则本地直连才是个人自用最稳的基线。
4. **我反对在首版开放「多音源聚合」「全面歌单删除写回」或「默认开启云端播放上报」**。
   多音源插件化会直接稀释产品定位并拖垮单人维护精力；未经充分回读验证的歌单批量写回与高频播放上报则是触发 QQ 音乐风控的最快捷径。自用播放器最核心的价值是**把「登录自己的账号 → 赏心悦目地听歌看逐字歌词」做到极致稳定、零广告、120Hz 丝滑**，绝不为了功能表好看而牺牲账号安全与体验纯度。
