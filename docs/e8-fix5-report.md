# FIX5 · QQ 音乐扫码确认与同机接力

2026-12-30 CST · 基线 `impl/e8-design@c41e2ec`（含 FIX4）· 分支 `silverytail18/rb-codex-fix5`

**本轮结论**　Elyms 的登录协议来自 YAQMC/qm-api-rs 的 qqmusic_api。Elyms 自己实现 JNI、状态机、候选验真和界面。参考消费方 YAQMC-Android 经共享仓 YAQMC 的 Rust Core 调用该库。两个应用在请求哪一种会话、何时允许确认、怎样进入官方应用这三处存在实际差异。FIX5 已按上游接线作预测性调整。电脑端会话可能改变设备列表、并发登录及续期表现，页面会提前提示。两项现场问题仍开放。

## 1. 证据边界与版本

- **已证实**　0.3.0 现场报告为同机回程提示版本、异机已扫后确认即中断。FIX4 已修通用换票失败丢码。静态链路与离线探针证实下表差异。源码定位取自独立 Git 克隆，按锁定提交阅读。下表 Elyms 行号均指修改前的 c41e2ec，修复表单列修改后位置。
- **高度可能**　从扫码页的同机按钮出发，决定官方应用接收哪条路由的是外层 Intent。两端的 WebView 在该按钮调用链之外。第二设备已经出现“已扫码”，该次 MQTT 至少收到了扫描推送，优先检查其后的业务终态、换票和候选验真。
- **未证实**　实际收到哪类终态、是否已发出 Login、具体错误码、提示所属应用、是否有版本门槛、两症是否同源、调整后能否登录或持续刷新。上游未报告同症不代表上游实机一定成功。

| 简记 | 取证点 | 校验 |
| --- | --- | --- |
| A | [YAQMC-Android 0.2.1](https://github.com/YAQMC/YAQMC-Android/tree/b78bb306e0a91c347048173071c714d79b48f738)，Kotlin 路径相对 apps/android/nativeApp/src/main/java/org/yaqmc/android | Cargo.lock:2079,4044–4099，crates/yaqmc-android/Cargo.toml:20–22。Android 锁的是独立 Core 和更早的 API |
| C | [YAQMC@91cbe3e](https://github.com/YAQMC/YAQMC/tree/91cbe3e0fa2b8cd2b6024f1f5a5d4f357c5ef7e1)，默认相对 crates/yaqmc-provider-qqmusic/src | [8c300dd](https://github.com/YAQMC/YAQMC/commit/8c300dddfc2640593f8d0233fe6cd75bc42495d9) 为该提交祖先。该修复把同一入口的 Android + Mobile 改为 Desktop + Pc，理由是申请电脑端会话，未声称修过银拾的报错 |
| Q | [qm-api-rs@0245f09](https://github.com/YAQMC/qm-api-rs/tree/0245f09606b559005835724e3af0a83b0afe5cb1)，源码相对 src | A 锁 2ebb8d6324e72a3130890831fa0d6b6c750a89fe。比较两版 src 仅 lib.rs 的文档注释变动。取证时 origin/main 比我方钉版多 0 提交 |
| E | Elyms，login.rs 指 rust-bridge/native/elyms-bridge/src，Kotlin 文件按模块唯一文件名定位 | AccountRuntime.kt:318–319,333–353 确认实际装配 BridgeQrGateway、DesktopQrGateway 与 OAuthLogin。留树的 HttpQrGateway 未接到生产主链 |

## 2. Issue 普查

来源为第三十四任协调者的第一遍普查，本轮按简报沿用，未再抓列表。历史 Issue 的页面行为与当前锁版分开判断。

| 仓库与范围 | 发现 | 相关性 |
| --- | --- | --- |
| qm-api-rs，共 3 项均关闭，[#1](https://github.com/YAQMC/qm-api-rs/issues/1)、[#2](https://github.com/YAQMC/qm-api-rs/pull/2) | 安全审计与修复涉及开发存储、隐式传播、调试泄露和传输边界 | E 用自有保险库。未给出扫码确认、换票、MQTT 缺终态或版本过低的故障记录 |
| qm-api-rs [#3](https://github.com/YAQMC/qm-api-rs/issues/3) | 歌词内容引号截断 | 无关 |
| YAQMC-Android，共 15 项，[#15](https://github.com/YAQMC/YAQMC-Android/issues/15) | HarmonyOS 4.2 平板登录闪退，涉及 WebView 初始化及当时手机/平板分流 | 不符合已扫后中断。当前 A 的 600dp 判断用于 OAuth 页面选择，不能套给当前扫码入口 |
| YAQMC-Android [#16](https://github.com/YAQMC/YAQMC-Android/issues/16) 与其余 | 会员播放权益、歌词、统计等 | 未找到同症修复依据 |

## 3. 接线差异清单

| 差异点 | YAQMC 行为与出处 | E 基线行为与出处 | 与症状关联度及依据 |
| --- | --- | --- | --- |
| 路由 | A core/MobileLoginPolicy.kt:12–31、nativeui/NativeViewModel.kt:1070–1085，qq 传 mobile=false，qqmusic 传 true。C crates/yaqmc-core/src/server/methods.rs:1327–1331 → qqmusic.rs:812–818 → qqmusic/auth.rs:1174–1183,1514–1522,447–455,539–560，前者 ptlogin、后者 MQTT | E AccountRuntime.kt:333–345、QrLoginMachine.kt:89–94，Mobile 为 QQ 音乐 MQTT，Desktop 为手机 QQ 扫 ptlogin | 可能相关。对照必须按驱动，E 的 Desktop 不是下文 Pc。两应用都有两条路 |
| a · Client 与传输 | C [qqmusic/auth.rs:475–495](https://github.com/YAQMC/YAQMC/blob/91cbe3e0fa2b8cd2b6024f1f5a5d4f357c5ef7e1/crates/yaqmc-provider-qqmusic/src/qqmusic/auth.rs#L475-L495)、qmapi/mod.rs:31–40、qmapi/transport.rs:63–76，匿名 Desktop，注入默认配置的宿主 HTTP transport | E login.rs:428–452,918–928,990–993，匿名 Android，每单持有一个 Client，建码与 observed 克隆共享上下文。Q client.rs:181–219、transport/default_http.rs:31–44 为默认 HTTP | 平台可能相关。两者均启压缩、会话容器、关闭自动重定向并使用配置超时。MQTT 独立，没证据要换 transport |
| a · 设备和首访 | Q context.rs:188–203、device.rs:121–187,325–337，库随机选 Vivo、小米、OPPO 模板与配套 Android 15/16，宿主不传真实手机。Desktop 只用设备 GUID，无 Android 预热 | 同一设备生成逻辑。Q context.rs:297–337,344–399,434–455,471–499,571–630，Android 首次 CGI 申请 QIMEI 和 GetSession，按账号、设备代次缓存。未见 E 额外注册或 set_device | 可能相关的是请求上下文。基线能建码，缺首访不是有力解释。上下文复用可证，服务端强绑设备未证 |
| b · 建码 | C qqmusic/auth.rs:487–509 取 Pc，Q modules/login.rs:484–489,592–637、modules/mod.rs:92–98，CreateQRCode 的 param 为 tmeAppID=qqmusic，ct/cv 为 19/2201 | E login.rs:919 取 Mobile，param 为同应用、11/20090008。两边的 comm 都在平台字段上覆盖数值 ct=23、cv=0，Q context.rs:615–630 | 可能相关，不能用建码 comm 判断最终登录平台。取码后均保留原 QR 类型 |
| b · 连接和订阅 | C qqmusic/auth.rs:513–528 → Q modules/login.rs:674–746、mqtt.rs:160–166,385–387,477–511，MQTT 5，wss://mu.y.qq.com:443/ws/handshake，CONNECT 方法 pass，tmeAppID=qqmusic、business=management、clientTag=management.user，hashTag/userID 绑定本码。Origin/Referer 为 y.qq.com，握手 UA 为 Windows Chrome 123 | E login.rs:1039–1048 同入口。双方订阅 management.qrcode_login/加本码，authorization=tmelogin、pubsub=unicast，初始保活 45 秒，服务器可覆盖，0 关闭主动 ping。Q modules/login.rs:834–867 按主题精确过滤 | 连接参数无关，双方一致。见已扫说明该次至少完成一次推送 |
| b · 可见时间和超时 | C qqmusic/auth.rs:71,167–244,511–528，建码后立即启动，等待 Subscribed 才给挑战；外层与 observed 都传 120 秒，库内部截止从订阅后算 | E QrLoginMachine.kt:18,131–146,186–211、BridgeQrGateway.kt:43–79，启动起 180 秒，立即展示图和链接，默认 1.5 秒后首 poll 才启动 observed 并传剩余预算 | 可能相关。存在点击早于订阅的窗口，不能解释一次已明确显示已扫的初始订阅丢失。立刻中断不支持改总时限 |
| b · 消费与断流 | C qqmusic/auth.rs:175–236,250–276,2393–2399，扫码进有界通道，终态取返回向量最后一项，单播断流要求新开 | E login.rs:936–974,997–1022、BridgeQrGateway.kt:67–114、QrLoginMachine.kt:29,200–211，渲染进度与返回终态入队，批量取、逐次消费，换票前网络类最多重订两次 | 有条件相关。新连接不能保证补发已推的确认；两边均不重放换票。没有断流证据 |
| c · 确认时机 | C qqmusic/auth.rs:260–276,2367–2389，Confirmed 已携带换好的会话。Q modules/login.rs:880–959，scanned 只表明已扫，loginFailed 或缺必需字段可在换票前结束 | E login.rs:936–969、BridgeQrGateway.kt:78–91,142–147、QrLoginMachine.kt:226–237，Exchanging 时本地先映 Confirmed，exchanged 才取候选。无 App 回跳后二次换票 | 可能相关的是阶段误判。双方都由 observed 内发 Login，现场已扫不能证明已进入换票 |
| c · Login 字段 | Q modules/login.rs:684–692,926–954、versioning.rs:134–146,169–179,200–201，Pc 选择 Desktop，comm 字符串 ct=19、cv=2201、platform=yqq、chid=0、g_tk、guid，匿名无 uin，无 v 与 Android 设备组，HTTP UA 为 Windows Chrome 120 | Mobile 选 Android，Q versioning.rs:90–133,169–175,194–198，comm 字符串 ct=11、cv=v=20090008、chid=10003505、tmeAppID、traceid、QIMEI36、OpenUDID、udid、OpenUDID2、uid、sid、aid、os_ver、phonetype，匿名无 qq/authst，HTTP UA 含版本与系统。两端参数同为 musicid、qrCodeID 和确认材料，comm.tmeLoginType 均为数字 6，Write | 可能相关且直达换票请求。6 仅为请求类型，返回 login_type 另读，E SessionCredentialCodec.kt:128–142。相比调整某个版本值，已有上游修复精确对应这一组字段 |
| d · 授权内页 | C qqmusic/auth.rs:509–510 → Q auth.rs:351–369。A core/MobileLoginPolicy.kt:37–87 再验 HTTPS、域名、路径、单参数、无用户信息及片段、端口缺省或 443，URL ≤2048 字节，标识 ≤512 字节，重编码 | E login.rs:811–827、BridgeQrGateway.kt:49–54、QrLoginCommandDispatcher.kt:56–78，库构造后只检查当前快照、期限和非空，未再规范化 | 普通标识无差异。特殊字符可能有差异，见下方逐字符核对 |
| d · 最终 Intent | A [nativeui/NativeActivity.kt:104–109](https://github.com/YAQMC/YAQMC-Android/blob/b78bb306e0a91c347048173071c714d79b48f738/apps/android/nativeApp/src/main/java/org/yaqmc/android/nativeui/NativeActivity.kt#L104-L109) 将内页放入 JSON 后走应用内 openUrl，并加 BROWSABLE | E QrLoginScreen.kt:131–140，ACTION_VIEW 直接发 HTTPS，无 BROWSABLE。双方都固定 com.tencent.qqmusic | 与 #52 高度相关的路由差异，不能据此确定版本提示由哪个页面发出 |
| d · 重开 | A core/MobileLoginLeaseRegistry.kt:3–33、MobileLoginPolicy.kt:33–35、nativeui/NativeViewModel.kt:1079–1084,1598，进程维持租约；当前调用点按活跃状态复用快照，未直接调用 canReopenAttempt | E AccountRuntime.kt:161–167、QrLoginMachine.kt:83–87,164–179、QrLoginCommandDispatcher.kt:56–80，重挂校验代次和期限，只有当前 ChallengeReady 可打开 | 暂无关。未报告旋转、过期或重开，不放宽 E 的限制 |
| e · 换票后 | C qmapi/credential.rs:165–210、qqmusic/auth.rs:634–653,2473–2489,2566,3207–3232、qmapi/auth.rs:13–40，先验候选再验暂存，Q modules/user.rs:32–68 调 get_user_baseinfo_v2，并非 GetLoginUserInfo。权益失败除取消外可降级。晋升失败按取消、网络/超时/限频、拒绝/设备上限、其他协议错误归类 | E BridgeQrGateway.kt:181–185、MusicuCandidateProbe.kt:27–84,102–115、CandidateVerifier.kt:29–68、QrLoginMachine.kt:257–275,299–304，检查数字身份一致、我喜欢 201、昵称、分页及本人歌单归属，再等用户确认入库。普通校验失败可显示中断，安全停机另走 | 可能相关。换票成功后仍能失败，不能因为参考验得更少就去掉归属校验 |
| f · OAuth | A OAuthActivity.kt:80–124,177–183,191–240,436–457,482–499、C qqmusic/oauth.rs:78–110，Core 下发 9 个 QQ HTTPS 主机及回调前缀，允许匹配规则的隐藏框架外跳 QQ/TIM，起止清 Cookie，退出清缓存；600dp 用于 mobileUrl 选择 | E LoginActivity.kt:150–162,178–197、Navigation.kt:22–58,76–82、OAuthBrowser.kt:12–23,39–58,69–135、LoginWebView.kt:719–822，同 9 主机、同 wtloginmqq 的 ptlogin /qlogin 和包顺序，增加用户确认、来源与代次复查，串行清 Cookie/WebStorage。两端均开 JS/DOM、禁混合内容和第三方 Cookie、无缓存、默认 UA | 对扫码按钮无直接关联。若实际从网页跳到手机 QQ，才需区分外跳与回程，未改 FIX3 默认关或 UA |

### 逐字符核对

下列均为构造示意，未取真实二维码。内页公共前缀为 `https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=`，两边 scheme、host、path、参数名完全相同，无附加 return 参数。Q 使用表单编码。A 解码时保留字面加号，再按 UTF-8 重新编码并规范空格和波浪号。

| 合成输入 | Q 输出尾部，即 E 基线 | A 和 FIX5 内页尾部 | 差异 |
| --- | --- | --- | --- |
| `sample_01` | `sample_01` | `sample_01` | 逐字相同 |
| `a+b/c=d&x` | `a%2Bb%2Fc%3Dd%26x` | `a%2Bb%2Fc%3Dd%26x` | 逐字相同，保留为单值 |
| `x~y` | `x%7Ey` | `x~y` | `%7E` 变为 `~` |
| `x y` | `x+y` | `x%2By` | 上游把表单空格产生的加号视为字面加号，语义可能变化。没有真实标识含空格的证据 |

外层变化更大。E 基线直接打开以上 HTTPS 内页；A 和 FIX5 发送 `qqmusic://qq.com/ui/openUrl?p=…`，scheme 为 qqmusic，host 为 qq.com，path 为 /ui/openUrl，仅一个 p。它是 URI 编码后的单字段 JSON，url 为上面的完整内页。外层编码会再转义内页百分号，解开 p 并解析 JSON 后必须还原内页。FIX5 只接受库固定输出前缀，较 A 更严，拒绝显式端口、非规范主机、异常 UTF-8、控制字符及额外参数。标准输入只含 ASCII 编码字符，2048 字符上限即字节上限。目标包找不到或校验失败时保留扫码，不跳系统浏览器。

## 4. 文档注意事项

| 来源 | 维护注意事项 | 与本轮关联 |
| --- | --- | --- |
| Q README.md:24,91,118–120、[docs/login.md:3–9,68–102](https://github.com/YAQMC/qm-api-rs/blob/0245f09606b559005835724e3af0a83b0afe5cb1/docs/login.md#L68-L102)、docs/modules.md:739–746 | QQ / 微信为 HTTP 轮询，Mobile 与 Pc 均要求 QQ 音乐 App 扫码，按要登录的设备身份建码、换票。Pc 使用库内置 19/2201，Mobile 为 11/20090008 | 对应 a–c。扫码手机的型号不决定登录会话类型。仅手机 QQ 的扫码对照应选备用 ptlogin |
| Q docs/quickstart.md:33–34,78–80、docs/architecture.md:15–32,104–117、docs/modules.md:195–206 | Android 首访自动取设备指纹与会话，可持久化设备。已登录请求在 Android 与 Web/Desktop 的身份携带规则不同 | 不支持额外手工注册、拼接机型或复制旧会话。文档未要求升级 QQ 或 QQ 音乐到特定最低版本 |
| Q docs/architecture.md:63–69,173–192、docs/modules.md:186 | 独立 WSS，不走 HTTP 代理或注入的 HTTP transport。显式 ring 与 webpki 根，支持服务器迁移，SUBACK 前的消息由库缓存（Q mqtt.rs:477–511） | 已扫削弱初始 TLS/代理失败假设；缓存不保证订阅建立前的单播会补发 |
| Q docs/login.md:94–102,171–186、docs/error-handling.md:15–17,25–30 | 总时限不因事件重置，按 Keep Alive 保活，不用 HTTP next_event。过期、参数错误、限制、设备上限、频繁操作分列。没规定本场景硬性秒数 | 保持 E 整单 180 秒。业务失败与写请求不盲目重试，设备上限或限制不切换身份重试 |
| A README.md:28–33、[docs/zh-CN/qqmusic-provider.md:3–8,23–29,43–47](https://github.com/YAQMC/YAQMC-Android/blob/b78bb306e0a91c347048173071c714d79b48f738/docs/zh-CN/qqmusic-provider.md#L23-L29) | 0.2.1 自身支持 Android 8+、ARM64，旧包不继承登录。宿主隔离网页、校验外跳与回调，核对取消、拒绝、过期、恢复和续期，并把合成与真实设备结论分开 | 安装条件不能解释版本弹窗。未见要求改 UA、特定 QQ 最低版本或强制 MQTT 时长 |
| A docs/zh-CN/qqmusic-official-interoperability.md:1–7,20–32 | 2026-08 Windows 22.52 实体链接历史观察 | 不作为 Android 登录 scheme 依据。这里按 Android 实际发送代码取证 |

## 5. 修复与证据映射

| 改动位置（FIX5） | 对应证据 | 强度与边界 |
| --- | --- | --- |
| login.rs:918–921，QrLoginUiState.kt:92–94,110–111 | a–c，C 8c300dd、Q modules/login.rs:597–612,684–686,927–944,1602–1651 | **接线证据强，症状因果中等**。只在 QQ 音乐扫码调用 get_pc_qr，建码和换票均由库显式指定 Desktop。共用尝试的 Client 默认值仍为 Android，避免影响其他入口。不会根据错误码切换会话，不改会员、地区或设备限制。新码请求电脑端登录，官方应用可能显示电脑设备，请核对本人发起的请求 |
| BridgeQrGateway.kt:44–90,120–125、QrLoginMachine.kt:22–27,199–204,231 | b，C qqmusic/auth.rs:193–243,2393–2399 | **时序证据强，对已扫后立即中断的解释力弱**。拿到挑战即启动订阅，SUBACK 前不显示码或同机入口。同批有后续事件时直接交付。只允许订阅成功前的有限网络重试；成功后断流需显式重开。原期限、代次与换票不重放保持 |
| QqMusicAuthorization.kt:8–27、QrLoginCommandDispatcher.kt:56–66、QrLoginScreen.kt:133–141 | d，A NativeActivity.kt:104–109、MobileLoginPolicy.kt:37–87 | **路由证据强，版本弹窗因果中等**。固定内页与包名、校验和重编码、包装 openUrl，继续核当前快照和期限。未添加回调接收器、无浏览器兜底 |

### 尚未定因的假设，按证据优先级排列

1. **#52 首查官方应用打开路径。** 外层路由明确不同，直接影响官方应用选择入口。若仍有提示，区分最初按钮是“用 QQ 音乐 App 打开确认”还是网页里的 QQ 授权，及提示出现时的前台应用。若来自后者，本轮扫码修复不覆盖。
2. **#51 首查会话类型与换票业务结果。** 上游曾针对同一入口改变会话类型，库会同时改变建码与 Login 字段。该提交只证明作者意图，未证明 Android 会话必然失败。FIX4 在进入 exchanging 后、交付候选前的普通失败会显示“扫码换票失败”，有独立数字码时下一次测试可直接看到真码。取消、过期、明确停机、无独立码等分支不保证出码。
3. **#51 的另外两个阶段。** 已扫后仍可能推 loginFailed 或缺确认材料，根本没有发 Login。也可能已拿到候选但歌单读取或身份核验失败。两者都可能显示“扫码流程中断”，单凭旧标题无法排序。不降低验真标准。若仍无独立码，下一步优先区分上述阶段，保持仅固定分类、不采集响应正文。
4. **早于订阅的确认、订阅后单播断流。** 有窗口和重订风险，已做防护，但已看到 Scanned 的场景不支持漏掉最初扫码事件。无证据说明这次发生断流。
5. **最低版本、UA、超时。** 未找到上游版本门槛，商店版本差值不能证明服务器拒绝。两端扫码均不经过自有 OAuth WebView。立刻中断与整单超时不符。

**版本维护建议**　维持 0245f09。主仓无更新可升，当前无须 fork。若未来有明确版本拒绝证据，先争取上游提供受控版本配置。钉版无现成注入口，自维护需单独锁定 fork 修订，联动核对 Q versioning.rs:192–201 的 Android cv/v、HTTP UA、指纹应用版本及 context.rs:471–482 缺省值，更新 Cargo 来源、锁文件及来源记录。共享依赖重编可能影响同库其他模块，须复核宿主与 Android CI、JNI、原有解密契约和合成向量，保留旧锁回退。此次无依赖或解密修改。

## 6. 验证与交付边界

**离线 URL 探针**　在独立 scratch 调用本轮生产 .so 建链 JNI，运行上游策略和本地策略，用 Android 15 android-all 的 Uri、JSONObject 比较完整外层并反解。上表四组加中文、512 字节边界共 6/6 一致，2 组内页发生规范化。仅合成字符串，未请求真实二维码，未运行完整扫码，未访问账号。

**合成回归**　独立 Kotlin 2.0.21 编译八模块，宿主 R、BuildConfig、SystemClock 替身；Rust 1.100.1 离线锁版。JUnit 枚举非空并同时断言逐套计数、总数和零失败零忽略，另跑 JUnitCore 交叉校验。BridgeChecks、Rust 按预期正数硬断言，任何空集均失败。与 FIX4 逐套件对账如下。

| 套件 | FIX4 | 新增 | 实跑通过 | 覆盖 |
| --- | ---: | ---: | ---: | --- |
| :data | 223 | 2 | 225 | BridgeQrGatewayTest 12→14，连接与订阅分界、原期限、已订阅断流；调整原批事件和切换测试 |
| :ui | 256 | 2 | 258 | QrLoginCommandDispatcherTest 15→17，单参数与编码、边界值、拒绝非目标和错误格式、电脑端提示 |
| :app | 5 | 0 | 5 | 原登录入口等 |
| BridgeChecks | 17 | 0 | 17 | 6 项既有解密检查和 11 项登录检查 |
| Rust host | 28 | 1 | 29 | tests.rs:827–865，断言建码 comm 与 param、无 Android 指纹字段、交给 observed 的 QR 类型。未对真实服务换票 |
| 合计 | 529 | 5 | 534 | 失败 0，忽略 0 |

Rust clippy 全目标 -D warnings、生产库构建和 JNI 导出符号 19/19 通过。Kotlin 仅两处既有播放器恒真警告。未跑 Gradle、GitHub Actions、签名包或 K80 真机。后续由主会话审读拣入和 CI，真机一次正常登录即可同时观察官方应用路由、电脑端提示、候选昵称及确认后状态。无需单独为取码再测一轮，不记录任何会话材料。
