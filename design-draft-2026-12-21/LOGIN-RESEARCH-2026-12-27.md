# QQ 音乐登录方案调研报告（2026-12-27）

> 任务：深挖开源项目如何实现 QQ 音乐登录，与 Elyms Music 现行实现逐环节对照，给出候选路线。
> 方法：源码级阅读（登录相关代码本体），非 README 转述。凡属推断或未获源码/实证支持的，均在文中标注。
> 证据等级说明：【源码】= 在参考项目源码中逐行读到；【文档】= 项目自带文档/注释/发行说明；【实测】= 参考项目记录的真机/真实账号结论；【推断】= 本报告的工程推断，未实证。
> 本报告不含任何真实凭据、cookie 或账号信息。

---

## ① 每家做法速览表

| 项目 | 形态 / 许可证 | 登录方式清单 | 默认（主推）路径 | 凭据刷新 | 一句话特征 |
|---|---|---|---|---|---|
| luren-dc/QQMusicApi | Python 库 + Web 凭据池 / GPL-3.0 | QQ 扫码（经典 ptlogin）、微信扫码（qrconnect）、手机端扫码（CreateQRCode+MQTT）、手机号+短信、cookie 直用 | 扫码（QRLogin 三通道） | 有，`LoginServer.Login` loginMode=2，策略最完整 | 协议覆盖面最全的一家，错误码表与刷新策略可直接当规格书 |
| yakult qq-music-api | Node 网关 / MIT | 四种扫码驱动：MQTT 原生、MQTT 中继拉取、微信长轮询、经典 ptlogin 拉取 | MQTT 推送（serverless 场景用中继/ptlogin） | 有，静默刷新 loginMode=2 | ptlogin 纯 HTTP 实现最完整、校验最严；会话/冷却策略工程化程度最高 |
| YAQMC + YAQMC-Android | Rust 桌面端 + Kotlin Android / GPL-3.0 | Android 三法：OAuth WebView、扫码、QQ 音乐 App 同机跳转；另有手机号登录 | 扫码 + 同机深链（authorize.html 拉起 QQ 音乐 App 确认） | 有，协议层同 luren（loginMode=2） | 协议层是 luren 的 Rust 移植（qm-api-rs 的 qqmusic_api crate，与我方解密薄桥同源同仓）；唯一有同机回程实证形态的参考 |
| QMusicWatch | Kotlin 手表端 + 私有服务器 / Apache-2.0 | 服务器代跑 CreateQRCode+MQTT，手表轮询自家 HTTPS API | QQ 音乐 App 自带扫一扫（覆盖 QQ/微信账号） | 有，主动+被动双路 | 把协议复杂度全压到服务器，手表只拿轮询契约；轮询重试与刷新契约写得最细 |
| jsososo/QQMusicApi | Node 网关 / GPL-3.0 | 无登录实现：手动从浏览器导入 y.qq.com 的 cookie | cookie 导入 | 有（老 musics.fcg 通道），失败即提示重新导入 | 代表「不做登录、只吃现成 cookie」的一大流派（lx-music 生态同理） |
| L-1124/QQMusicApi | Python / — | 与 luren 同属 Python QQMusicApi 家族 | — | — | 本轮仅作背景，未逐行深读，不作为独立证据源（其网关路线我方 DECISION 已排除） |

**生态总观**：真正自己实现登录协议的项目收敛在同一棵树上——luren 的 Python 实现是源头，qm-api-rs 是它的 Rust 移植，YAQMC 建在移植之上，yakult 独立实现了同一套协议（Node），QMusicWatch 在服务器侧复刻同一套 MQTT 扫码。**没有任何一家用「改写 schemacallback + 自定义 scheme 回程」**；**没有任何一家不实现凭据刷新**。这两点是我方与全生态差异最大的两处（详见 ⑤）。

---

## ② 扫码链深挖

扫码在生态里有两条完全不同的协议族，我方用的是第二条。

### 2.1 经典 ptlogin2 通道（纯 HTTP 轮询）【源码：luren、yakult】

- 取码：`GET https://ssl.ptlogin2.qq.com/ptqrshow`，参数 `appid=716027609`、`daid=383`、`pt_3rd_aid=100497308`（QQ 音乐的第三方应用 ID）、`u1` 指向登录跳转页；响应 cookie 得 `qrsig`。
- 轮询：`GET .../ptqrlogin`，关键参数 `ptqrtoken=hash33(qrsig)`、`u1`、`from_ui=1`、`has_onekey=1` 等；状态码语义两家一致：
  - `0` 已确认（DONE，响应带一次性跳转 URL）
  - `66` 未扫描、`67` 已扫描待确认、`65` 已过期、`68` 已拒绝（yakult 对 68 等未列码走类型化错误并标注出错步骤）
- 换票：DONE 的跳转 URL → `GET https://ssl.ptlogin2.graph.qq.com/check_sig`（`ptredirect=100` 等）→ 拿到 `p_skey` → `POST https://graph.qq.com/oauth2.0/authorize`（`from_ptlogin=1`，`g_tk=hash33(p_skey, 5381)`）→ 302 到 wx_redirect 带 `code` → 走 ④ 的 QQLogin 换 musickey。
- yakult 的加固值得注意【源码】：每跳重定向都做严格校验（check_sig 必须 302 到预期页、authorize 必须 302 到 wx_redirect 且 `code` 恰为一个、匹配 `/^[A-F0-9]{32}$/`、state 一致）；中间 cookie（`p_uin/p_skey/pt_oauth_token`）按域隔离、只在交换内使用、**绝不落存**；每步 10 秒超时、手动跟随重定向、响应体积上限。
- 实测参数【实测：yakult 注释】：ptlogin 二维码真实 TTL ≈ 120 秒（120s 时最后一次返回 66，123s 首次返回 65）。
- 微信变体（luren）【源码】：qrconnect 取码 + 长轮询，状态码 `405` 已确认 / `408` 等待 / `404` 已扫 / `402` 过期 / `403` 拒绝；长轮询单次 35 秒，**超时异常被当作「仍在等待」继续轮询**，其他网络错误才上报。

### 2.2 手机端通道（CreateQRCode + MQTT 推送）【源码：luren、yakult、YAQMC、QMusicWatch、我方】

- 取码：musicu 请求 `music.login.LoginServer.CreateQRCode`，`comm={ct:23, cv:0}`，param 带 `tmeAppID:"qqmusic"` 与客户端版本对（ct/cv）。**我方参数与主流同构**（param ct=11、cv=13020508）【源码：我方 HttpQrGateway/QrWire】。
- 订阅：MQTT 5.0 over WSS `wss://mu.y.qq.com:443/ws/handshake`，订阅 topic `management.qrcode_login/<qrcodeID>`；luren 的连接参数 keep_alive=45【源码】；我方应用层 PINGREQ 间隔 25s + 传输层 ping 20s，量级一致。
- 事件：`scanned`（已扫）、`timeout`（过期）、`canceled`（取消）、`cookies`（确认完成，带 `qqmusic_uin` + `qqmusic_key`）→ 换票见 ④。
- QMusicWatch 的服务器只跟随官方 MQTT 节点在**同一官方 TLS 域名内**的迁移，跨域迁移不跟随【文档】——我方网关未见节点迁移处理，属潜在长尾风险（节点迁移时连接断且不自愈）。

### 2.3 会话、间隔与容忍度（各家对照）

| 维度 | luren | yakult | YAQMC | QMusicWatch | 我方 |
|---|---|---|---|---|---|
| 会话总时限 | 180s | 180s（服务端会话） | QR 寿命 120s | 由服务端 pollAfterMs 决定（钳制 1–30s） | **120s** |
| 轮询/等待节奏 | 间隔 1.5s，已扫后 0.75s，错误退避上限 3s | 推送为主；拉取驱动单发不内重试 | worker 推送 | 退避 1→2→4s，Retry-After ≤10s 优先 | MQTT drain 暂停 1500ms |
| 网络错误容忍 | WX 长轮询超时=等待；其余抛 NetworkError 由上层决定 | 冷却：一般失败 15s、限流 30s 后才允许新会话 | 取消令牌贯穿全程 | 可重试集明确：IOException 或 HTTP 429/500/502/503/504；其余立即失败 | FIX3 前：瞬断即判中断；FIX3 后：poll 边界有界重试 ≤2 次、不延长总期限 |
| 过期后续 | 整单作废、新会话新码 | **已出码的会话绝不重铸新码**（会孤儿化屏幕上的码）；过期才开新会话 | 同左（新 challenge） | 离开/刷新/成功/失败/过期都发取消，3s 清理 | 整单作废重开（同主流） |

结论：扫码协议本体我方选型正确、参数对齐；差距在**会话时限偏短（120s vs 主流 180s）**与**网络容忍仍偏严**（主流口径是「超时=继续等待、错误分类退避」，我方是「有限次重试后仍中断」）。

### 2.4 同机扫码：被我方漏掉的主场景【源码：YAQMC；文档：QMusicWatch】

手机播放器装在用户自己的手机上，「扫自己屏幕上的码」本身别扭。生态给出的解法是**同机深链**：

- YAQMC：CreateQRCode 拿到 qrcodeID 后，拼 `https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=<id>`（经严格校验），在 Android 上拉起 QQ 音乐 App（包名 `com.tencent.qqmusic`）打开该授权页，用户在 QQ 音乐 App 内点确认，MQTT 的 cookies 事件照常回流完成登录。二维码图同时保留（可被另一台设备扫）。
- QMusicWatch：默认扫码路径就是 QQ 音乐 App 自带的「扫一扫」，同时覆盖 QQ 与微信账号。
- QMusicWatch 的坑【文档：其 0.9.16 发行说明】：手机授权页需要补全一组客户端参数，缺参数时表现为**扫码白屏 + 确认后连接中断**；他们补全参数并修正确认后交换才真机跑通。若我方走这条路，参数完整性是第一验收点。

---

## ③ WebView / 回程链深挖

### 3.1 OAuth 入口与 WebView 设置（高度趋同）

- 授权 URL 各家一致【源码：luren 家族、YAQMC、我方】：`https://graph.qq.com/oauth2.0/authorize?display=mobile&client_id=100497308&response_type=code&redirect_uri=https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/`。YAQMC 桌面端用 `/oauth2.0/show` 变体，移动端同上。
- state：YAQMC 要求 32 位 hex【源码】；我方用随机 nonce + 恒定时间比较 + 回调参数集严格校验（只收 `{login_type, surl, state, code}` 四键），**严于所有参考项目，属加分项，勿动**。
- WebView 设置趋同：JS 与 DOM Storage 开、无 JavaScript 桥、无文件访问；YAQMC 加载前清空 cookie【源码】；我方三方 cookie 关闭、每尝试新建 WebView，量级相当。
- **UA：没有任何一家设置自定义 UA**，全部使用系统 WebView 默认 UA；我方亦然。此项无差异，不要听信「改 UA 能救回程」类说法——腾讯脚本恰恰是按 UA 分流回程前缀的（见 3.2），乱改 UA 只会换一条未知道路。

### 3.2 wtloginmqq 拉起与回程（我方自研路径 vs 唯一参考实现）

事实层（我方 FIX3 已静态坐实【文档：e8-fix3-report】）：腾讯 `login_10.js` 的 `doOneKey` 把 `https://ssl.ptlogin2.qq.com/jump?...` 编进 `wtloginmqq://ptlogin/qlogin` 的 `p` 参数；其 Android 分支按 UA 匹配回程前缀，识别为 Chrome 时把 `googlechrome://` 编进 `schemacallback`。0.2.2 真机现象（授权后跳系统浏览器、登录未完成）与此吻合。

YAQMC-Android 的处理【源码：OAuthActivity】：

- 在 `shouldOverrideUrlLoading` 中按 scheme/host/path 精确匹配 wtloginmqq 后，**将原始 URI 原样**以 `ACTION_VIEW + CATEGORY_BROWSABLE + setPackage` 拉起（包序：`com.tencent.mobileqq` → `com.tencent.tim`），捕获异常逐包回退，全失败只弹轻提示、**不取消当前 WebView 登录**。
- **不改写 schemacallback、不注册自定义回程 scheme**、OAuthActivity 保持非导出；回调仍由 WebView 内的 wx_redirect 拦截收口。
- 另有可选的浏览器会话模式：每 500ms 轮询 CookieManager 收割指定 cookie 作为登录结果——与 QQ 客户端回跳无关，不构成回程证据。

我方 FIX3 的处理【源码：QqLoginReturn/OAuthBrowser】：用户确认弹窗 + 五项原子复查后，把 schemacallback 改写为自有 scheme `my.elyms.music://ptlogin/jump?id=<随机>&url=`，由导出的无界面 `QqReturnActivity` 在精确 scheme/host/path 匹配下单次消费，再回原 WebView 重过 jump 页。

差异与风险（FIX3 报告自认，本报告同意其定级）：

1. **改写路径无第二家背书**。QQ 是否接受自定义 schemacallback 前缀、回传时 `clientuin/clientkey/keyindex` 字段组合是否如推定，均属对相邻 mqq 模板的保守推断，**未获真机实证**。YAQMC 的存在只证明「原样拉起 + WebView 内收口」这条路在真实产品里成立，不证明我方改写路不成立——但两条路的证据等级不对等。
2. 我方环节更多：确认弹窗、五项复查、独占处理器预检（依赖包可见性查询）、回程 Activity、单次消费、原页重载，每一环都是一个真机失败点。FIX2 已实证过这一类链的脆弱性（五处静默失败点逐一排查才定位）。
3. 独占性检查在 HyperOS 上的行为、自定义 scheme 被抢注的可能，均为开放风险（FIX3 报告已列）。

### 3.3 密码 / 手机号登录

- luren 与 YAQMC-Android 都有手机号+短信登录【源码/文档】：`SendPhoneAuthCode` / `Login`（`tmeLoginMethod=3`）；触发安全验证时（错误事件 20276）返回滑块安全页 URL，需在 WebView 中完成；发送频率受限（错误码 100001）。
- 我方无此路。它是唯一能同时绕开 WebView 回程与扫码同机难题的兜底，但要新接一套短信状态机 + 滑块 WebView，成本独立计算。

---

## ④ 换票与刷新深挖

### 4.1 换票（三路殊途同归，我方无差异）

| 入口 | 请求 | comm |
|---|---|---|
| OAuth code | `QQConnectLogin.LoginServer.QQLogin`，body `{code}` | tmeLoginType=2 |
| MQTT cookies 事件 | `music.login.LoginServer.Login`，body `{musicid, qrCodeID, token}`（token 即 qqmusic_key） | tmeLoginType=6 |
| ptlogin 链 | 先换 code（check_sig → graph authorize），再汇入第一行 | tmeLoginType=2 |

- 落存字段全生态一致：`musicid / str_musicid / encryptUin / musickey / refresh_key / refresh_token / access_token / openid / musickeyCreateTime / keyExpiresIn / loginType`。**我方存全套，无差异**【源码：LoginExchange/Wire】。
- QMusicWatch 的契约教训【源码/文档】：扫码交换回的 loginType=6 **不是**账号类型，落存时必须换成最终 cookie 的 tmeLoginType（1 微信 / 2 QQ）；绝不落存「猜出来的身份」。我方会话以服务端返回的 loginType 落存，未见此坑，但值得在刷新组装时复查（见 4.2，刷新 comm 要用账号真实 loginType）。

### 4.2 musickey 寿命（关键数字）

- yakult 源码实测【源码注释】：`keyExpiresIn = 259200` 秒 = **3 天**。其会话过期取 `musickeyCreateTime + keyExpiresIn` 并钳制在 [1 小时， 7 天]，无寿命信息时兜底 24 小时；注释明确记录：曾因写死 24 小时兜底，逼用户每天重扫一次码——**QQ 从未要求过这种频率**。
- 结论：musickey 是**天级寿命（约 3 天）**，不是周/月级。任何不带刷新的实现，登录态上限就是约 3 天。

### 4.3 刷新（全生态标配，我方缺失）

统一端点【源码：luren、yakult、YAQMC 协议层、QMusicWatch】：`music.login.LoginServer.Login`，`loginMode=2`，按账号 loginType 组装全字段——

- QQ 型（loginType=2）：`openid / access_token / refresh_token / expired_in / musicid / musickey / refresh_key`
- 微信型（loginType=1）：`openid / refresh_token / str_musicid / musickey / unionid / refresh_key`
- comm 的 tmeLoginType = 账号 loginType。

触发与策略（各家共识，可直接当我方规格）：

| 策略点 | luren（Web 池） | QMusicWatch | yakult |
|---|---|---|---|
| 到期判定 | 本地规则：CreateTime+ExpiresIn 已过 → 过期；寿命未知 → 调 GetLoginUserInfo 探活（返回码 1000/104401/104400 = 已过期） | 到期前 30 分钟进入主动刷新窗口 | 同左思路，validate-then-refresh-once |
| 主动刷新 | 启动时健康检查并刷新 | 窗口内刷新，同一 cookie 5 分钟节流、6 秒超时 | 静默刷新，用户无感 |
| 被动刷新 | 业务请求回报过期 → **加锁无条件刷新**，且先重读最新存储的凭据再刷（防旧快照双刷） | 业务报错过期 → 刷新后重放原请求 | 安全码触发刷新一次 |
| 成功标准 | 新凭据写回存储 | **刷新结果落盘成功才算轮换完成** | 同左 |
| 失败处理 | 标记该凭据失效，走重新登录 | 缺必填字段直接报「登录已过期，请重新扫码」 | 曾有把失效伪装成在线的兜底，**已被移除**——教训：宁可如实报未登录，不可假装在线 |

jsososo 的刷新是老通道【源码】：签名请求 musics.fcg 的 QQLogin（带 `expired_in: 7776000` 等），成功后把新 musickey 写回 `qm_keyst/qqmusic_key`；失败提示「刷新失败，建议重新设置 cookie」——即手动重导。仅作旁证，不建议我方采用老通道。

### 4.4 我方现状（本节核心）

【源码：AccountVault / 全仓检索】`AccountVault.refresh()` 存在（剩余 <300 秒时触发的判定逻辑在库内），但**全仓零调用**；`refresh_key / refresh_token` 只被解析与落存，**没有任何刷新请求构造器**。即：musickey 一旦到期（约 3 天），登录态静默死亡，只能重走登录。这与所有参考项目形成一致对照——**刷新不是可选项，是登录系统的另一半**。

### 4.5 已知坑与错误码（luren 错误码表【源码】，各家注释互证）

| 码 | 含义 | 应对共识 |
|---|---|---|
| 1000 / 104401 / 104400 | 鉴权过期 | 触发刷新；刷新失败才要求重登 |
| 20277 / 20278 | 账号受限 | 提示受限，不重试 |
| 20279 | 设备数量上限 | 明确提示用户去官方端管理设备 |
| 20450 | 封禁 | 终止并提示 |
| 104604 | 限流 | 冷却（yakult 口径 30s 起），不硬刷 |
| 20272 / 20274 | 绑定类问题 | 提示走官方端处理 |
| 20271 | 验证码错误 | 短信通道内重试 |
| 20276（事件） | 需要安全验证 | 打开返回的滑块安全页（独立 WebView） |
| 100001 | 短信发送频率限制 | 冷却后重试 |

我方现行失败反馈只有粗分类（中断/过期/网络），用户在真机上看到「流程中断」时无法区分是风控、限流、设备上限还是真断网——历轮复验成本高，与此直接相关。

---

## ⑤ 差距表（我方现状 / 参考项目主流做法 / 差异与风险）

| # | 环节 | 我方现状 | 参考项目主流做法 | 差异与风险 |
|---|---|---|---|---|
| 1 | **凭据刷新接线** | refresh() 零调用，无刷新请求构造器 | 全员实现 loginMode=2 静默刷新 | **致命**。musickey 约 3 天到期，无刷新 = 每 3 天必死一次登录；且与扫码/WebView 的表象故障叠加，极易误判为「登录流程没修好」 |
| 2 | 刷新触发策略 | 无 | 到期前主动刷新 + 业务报错被动刷新 + 加锁防双刷 + 先重读最新存储 | 与 #1 同根；策略本身有现成规格可抄（luren/QMusicWatch） |
| 3 | 过期判定 | 仅落存 CreateTime/ExpiresIn 字段 | 本地到期判定 + 不确定时 API 探活（GetLoginUserInfo） | 可能把「可刷新」误判为「已死亡」，或反之 |
| 4 | 会话恢复 | 冷启读存量会话 | YAQMC：本地判过期先在线复验、不直接判死；无寿命信息的 QR 会话给 24h 复验租约（仅内存延长，待上游验证） | 与 #1 同根：恢复逻辑再好，没有刷新也救不回 |
| 5 | **扫码同机路径** | 只有出码等扫 | YAQMC/QMusicWatch：authorize.html 深链拉起 QQ 音乐 App 同机确认 | 单手机主场景缺位；用户被迫找第二台设备扫码，体验与成功率都受影响 |
| 6 | 扫码会话时限 | 120s | 180s（QR 本体 TTL 约 120s，会话留足确认余量） | 用户稍慢（切 App、找设备）即过期中断 |
| 7 | 扫码网络容忍 | FIX3 后有界重试 ≤2 次 | 超时=继续等待、错误分类退避（1→2→4s）、限流单独冷却 | 移动网络抖动下仍偏脆；「流程中断」复现概率高于主流实现 |
| 8 | MQTT 节点迁移 | 未处理 | QMusicWatch：仅同官方 TLS 域内跟随迁移 | 长尾：节点迁移时连接断且不自愈，表现为无故中断 |
| 9 | **WebView 回程** | 自研 schemacallback 改写 + 自定义 scheme 接收（未实证） | YAQMC：原样拉起 wtloginmqq，回程仍在 WebView 内收口；无一家改写 schemacallback | 自研路径无第二家背书，关键字段组合为推定；失败模式未知，是当前 OAuth 路最大的不确定项 |
| 10 | wtloginmqq 拉起 | 确认弹窗 + 五项原子复查 + 独占预检 | YAQMC：精确规则校验后直接拉起（仍限包白名单、失败不取消会话） | 我方更安全，但环节多、真机失败点多（FIX2 五处静默失败为前例） |
| 11 | OAuth 入口/UA/state | 与主流一致，state 校验更严 | 一致 | 无差异，勿动 |
| 12 | 换票与落存 | code→QQLogin(2)、QR→Login(6)，字段全套 | 完全一致 | 无差异（注意 QMusicWatch 的 loginType=6 不落存为账号类型之坑，刷新组装时复查） |
| 13 | CreateQRCode 参数 | comm 23/0、param ct=11/cv=13020508 | 同构 | 无差异 |
| 14 | 登录方式覆盖 | OAuth + 扫码两路 | 多数另有手机号+短信（含滑块安全页处理） | 缺一条绕开回程与同机难题的兜底路；接入成本独立（新状态机+安全页 WebView） |
| 15 | 失败反馈粒度 | 粗分类终态（中断/过期/网络） | 错误码表细分（风控/设备上限/限流/受限分开提示） | 用户与开发者都无法从现象定位原因，复验轮次被拉长 |

---

## ⑥ 候选路线（三条，含工作量与风险）

> 工作量口径：以「协议/Kotlin 实现 + 合成测试 + CI」为限，不含真机复验轮次（复验由银拾统一做）。三条路线都默认包含 #1/#2/#3 的刷新接线——理由见文末「最关键发现」。

### 路线 A · 保守修补（保留现有双路，只补缺口）

内容：
1. 接线 loginMode=2 刷新：新增刷新请求构造器（字段组装照 luren 口径，comm tmeLoginType 用账号真实 loginType）；触发策略照 luren+QMusicWatch：到期前主动刷新、业务报错被动刷新、进程内加锁且刷新前重读最新存储、落盘成功才算轮换、失败才降级为要求重登。
2. 扫码对齐主流容忍：会话时限 120→180s；轮询改「超时=继续等待、错误分类退避（1→2→4s 上限）、限流单独冷却」；MQTT 断线重连时校验节点迁移域名。
3. WebView 路保留 FIX3 改写回程，但在拉起策略上加一个 YAQMC 式「原样直拉」对照开关（仅限包白名单、失败不取消会话），真机二选一留一。
4. 失败反馈按 ④.5 错误码表细化到用户可见文案。

工作量：**小到中**。刷新构造器是唯一新协议代码，字段与口径全有源码级参考；其余为参数、分支与文案调整。现有状态机与安全校验（state 五重校验、代次守卫）全部保留。
风险：自定义回程若被真机证伪，OAuth 路仍可能卡住（但有扫码路兜底，且刷新/扫码两项收益与回程无关、确定可得）；「原样直拉」对照需要一次真机 A/B 才能定论。

### 路线 B · 换主流实现（登录协议层整体对齐生态源头）

内容：登录协议层改建在 qm-api-rs 的 qqmusic_api 之上（luren 的 Rust 移植；与我方已在用的解密薄桥同源同仓、同为 GPL-3.0-or-later，许可证口径与现行薄桥一致）——扫码（含同机 authorize.html 深链）、OAuth 换票、刷新全部走该库，Kotlin 侧只保留 UI 与状态机外壳；经典 ptlogin 通道作为第二扫码驱动备用（照 yakult 实现口径）。

工作量：**大**。薄桥需扩登录 API 面（出码/订阅/换票/刷新/探活），Kotlin 侧 LoginMachine/QrLoginMachine 与之重接，回归面覆盖全部登录用例与既有账号数据迁移（已落存会话字段兼容需验证）。
风险：工期与真机回归面最大；桥层扩面后，解密与登录共用一个 .so，故障域合并；收益是长期与生态源头同步，上游修协议我方跟随升级即可。适合「登录要一次做到位、之后少动」的取向。

### 路线 C · 混合（先补命脉，再换主入口）

内容：
1. 先做路线 A 的第 1、2、4 项（刷新接线、扫码容忍与时限、错误码细化）——全部是确定性收益。
2. 扫码主入口改为同机深链：出码后同时提供「用 QQ 音乐 App 打开确认」（authorize.html，参数照 YAQMC 形态逐项校验，并按 QMusicWatch 0.9.16 的教训核全授权页客户端参数）与二维码图（供第二设备扫）。
3. WebView OAuth 冻结在 FIX3 现状作兜底，**暂停继续投入自定义回程**；等深链路真机跑通后，再决定回程是改走 YAQMC 式原样直拉还是整体保留。

工作量：**中**。比 A 多一个深链接线与授权页参数核对，比 B 少整个协议层迁移。
风险：深链依赖 QQ 音乐 App 已安装且已登录、版本支持 authorize 页；参数不全会重演 QMusicWatch 的白屏/中断坑（已有其修复口径可对照）；若深链在 K80 上不通，退回 A 的格局，沉没成本仅限深链接线本身。

---

## 附：来源与许可证

| 项目 | 仓库 | 许可证 | 本报告引用范围 |
|---|---|---|---|
| luren-dc/QQMusicApi | github.com/luren-dc/QQMusicApi | GPL-3.0 | modules/login.py、models/login.py、login_utils.py、Web 凭据池与刷新策略、错误码表 |
| yakult qq-music-api | github.com/yakult-green-tea/qq-music-api | MIT | ptlogin.ts、qrDrivers.ts、qrService.ts、credentialExpiry.ts、刷新与冷却策略 |
| YAQMC / YAQMC-Android | github.com/YAQMC/YAQMC、github.com/YAQMC/YAQMC-Android | GPL-3.0 | oauth.rs、OAuthActivity.kt、OAuthBrowserSession.kt、MobileLoginPolicy、会话恢复与租约策略；协议层依赖 qm-api-rs（qqmusic_api crate） |
| QMusicWatch | github.com/huanghao897/QMusicWatch | Apache-2.0 | docs/qqmusic-app-qr-login.md、轮询/刷新契约、0.9.16 发行说明 |
| jsososo/QQMusicApi | github.com/jsososo/QQMusicApi | GPL-3.0 | routes/user.js、util/globalCookie.js、util/request.js |
| lx-music 生态 | — | — | 仅作旁证：QQ 登录为手动粘贴浏览器 cookie（uin/qm_keyst），无登录协议实现 |
| 我方 | ~/workspace/elyms-music（impl/e8-design） | GPL-3.0-or-later | data/account/ 全部登录相关源码、docs/t04-webview-spec.md、docs/e8-fix2-report.md、docs/e8-fix3-report.md、E3-RESEARCH-webview-lyrics.md |

未覆盖/未深读（如实声明）：L-1124/QQMusicApi 未逐行深读；yakult 的 wechatLogin.ts 未细读（微信通道以 luren 源码为准）；所有参考项目的真机行为均转述其文档/注释/发行说明，本报告未做任何真机验证；我方 FIX3 自定义回程的真机结论仍待银拾复验，本报告不预断其成败。
