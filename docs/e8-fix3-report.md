## 件 1 · 第 47 项，QQ 授权后的浏览器回程

**定位结果**　[0.2.2 真机记录](../design-draft-2026-12-21/OPEN-ISSUES.md#L97)只有落点和未完成登录的现象。已定位网页指定浏览器回程、本应用原样转交的分支。QQ 客户端最终发出的 Intent、K80 的实际 UA 及回传字段未采到。此次按腾讯脚本指向的中间页修复，待曳尔沐复核和银拾真机复验。以下排查行号以 `ef6f729` 为准，改动行号指本件。

### ① 浏览器接管有直接的网页侧证据，QQ 发出无包限定 HTTPS VIEW 尚未坐实

- [E3 第 205–216 行](../design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md#L205)将任务栈返回、WebView 轮询标为推断。[T04 第 15–19 行](t04-webview-spec.md#L15)记录移动入口、xlogin 和主脚本。2026-12-27 UTC 按同一入口以合成 state 和 Android WebView 风格 UA 匿名 GET 复查，仅静态分析，未登录、未提交表单、未持久化 Cookie。xlogin 的 `ptui_domain` 是 `qq.com`，`s_url` 指向 `https://connect.qq.com`，脚本版本仍为 `526f1ebd`。
- [腾讯 login_10.js](https://qq-web.cdn-go.cn/monorepo/526f1ebd/ptlogin/js/login_10.js) 为单行，下述为从零起算的近似字符偏移。约 108355、127425–128424 的 `doOneKey` 由 HTTPS 登录域构造 `https://ssl.ptlogin2.qq.com/jump`，把它编码进 `wtloginmqq://ptlogin/qlogin` 的 `p`。其中 `u1` 取上述目标，`pt_report=1`，另有 style、应用和浏览器标识等条件字段。约 19300、152099–153200 的 Android 分支按 UA 匹配回程前缀，无专用匹配且识别为 Chrome 时把 `googlechrome://` 编码到 `schemacallback`，再用 iframe 或 location 拉起。约 206400 也有以 `?url=` 结尾的应用前缀。脚本的微信扫码轮询是另一分支。
- 基线 `OAuthBrowser.kt:84–102` 复查后把整个目标交给 QQ/TIM，包限定只管去程，嵌套的浏览器指示也一同传出。基线 manifest 第 21–34 行没有回程入口。**高置信**为脚本有上述选择且原样转交，**中等置信**为本机命中浏览器提示、QQ 再打开中间页，无法断言 QQ 直接发送最终回调或调用了哪种系统 Intent。
- 只读核对 [YAQMC-Android af15a69 manifest 第 15–35 行](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/AndroidManifest.xml#L15-L35)，OAuthActivity 非导出，NativeActivity 的 `yaqmc://catalog` 只接目录，无登录 scheme 或 App Link。[OAuthActivity.kt 第 133–163、191–240 行](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L133-L240) 在 WebView 内识别回调并以 setResult 交回，外跳限定包，另有可选浏览器会话路径。[YAQMC 8264c3e oauth.rs 第 49–68、78–110、153–178、359–371 行](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs#L49-L178) 规定回调、导航来源及外跳包，测试包含 `ssl.ptlogin2.graph.qq.com/check_sig`。两者均未证明 QQ 实际回传方式。

### ② 最终回调形状冲突无证据，排除为打开浏览器的原因

`OAuthLogin.kt:24–29` 和上述参考实现支持下列成功契约，置信度高。中间页不能充当最终回调。没有据以放宽的实测样本，`Navigation.kt` 未改，无放宽裁决项。

| 字段 | 推定成功形态与现行校验 |
| --- | --- |
| scheme、host、路径 | `https://y.qq.com/portal/wx_redirect.html`。第 151–169 行宽识别候选，大小写、路径归一化变形仍须经第 121–133、216–218 行小写精确匹配和原始路径检查 |
| 端口、用户信息、片段 | 均无。显式 443、空片段亦拒绝，最长 8 KiB |
| 参数 | 第 75、216–238 行只收唯一四键，`login_type=1`、`surl=https://y.qq.com/`、非空 state 与 code。严格百分号解码保留裸加号，code 最多 2048 字符，无控制字符。重复、sig、openid 等拒绝 |
| 来源与 state | `LoginWebView.kt:235–270` 只消费主帧 GET 且确认来源与顶层一致的合规形状。`Navigation.kt:249–261` 的 callbackCode 恒定时间比较 state。`LoginMachine.kt:80–96` 复查尝试、期限、来源及代次，才经 `OAuthLogin.kt:43–44` 调用 `LoginExchange.kt:21–24` |

### ③ 排除 FIX2 反馈误消费或遗留遮蔽

`git show e538730` 对 `LoginWebView.kt:273–278` 仅将 QQ scheme 候选交给精确规则以便提示。HTTPS 回调先于该分支，普通主帧 GET 如 `check_sig` 经 285–301 行放行并清旧来源，453–471 行对允许域主帧 GET/POST 放行。391、429–438 行在成功确认时已清 pending，不置遮蔽。遮蔽来自 483–517、534–570 行的顶层失配。未经新页完成确认的连续重定向仍可能被拒，属于既有门控，不能解释系统浏览器出现。

### 本件改动与边界

1. `QqLoginReturn.kt:7–82` 和 `OAuthBrowser.kt:90–154` 在原确认复查后只处理脚本所示的 p 形态，保留 p，替换或补齐唯一的 schemacallback。应用定义前缀 `my.elyms.music://ptlogin/jump`，带每次拉起独立随机 id 和 url 槽，绝不回退到原浏览器提示。去程仍只按 QQ、TIM 两包依次尝试。仅用不带账号数据的 scheme 查询检查可见处理器，查不到本应用或发现竞争即停止并提示。
2. `app/src/main/AndroidManifest.xml:8–15、34–53` 和 `LoginActivity.kt:68–104、180–200` 保持登录页私有，仅导出无界面、无历史的 QqReturnActivity，精确限定 scheme、host、path。外部 Intent 只读 action 和 data，不转发、不创建新登录。仅存活的原页面能接收，成功后尝试将原任务移到前台。失败给出重试或扫码提示。未选腾讯域 HTTPS 过滤器，因为未见 QQ 直接打开最终 URL 的证据，且 [Android 12 起未获域名批准的网页链接通常交默认浏览器](https://developer.android.com/training/app-links/create-deeplinks)。
3. 回程须匹配本次前缀、原页面及 pageToken、等待态、期限、代次和未遮蔽状态。仅接受原文或单层编码的上述 HTTPS /jump，原参数全匹配且唯一，客户端补充项限定为 `clientuin`、`clientkey`、`keyindex`。**这一组合仅为保守推定**，依据同一脚本约 129146 的 mqq 跳转模板，属于相邻路径，未拿到 Android 快速登录实际回包。自定义前缀能否被接受、完整 URL 如何拼接均待验。缺项、多项或其他形态均停止，不直接消费外部 code。
4. 一次消费后用原 WebView 的 `LoginClient.loadInitialUrl` 重过执行点 A。最终回调由原 B 点与状态机处理，`LoginWebView.kt:852–877、957–974` 增加主帧回调拒绝反馈和同一 callbackCode 的前置检查。状态机规则不变。`LoginActivity.kt:135–155` 顶栏扫码入口始终在 WebView 容器外。未动扫码、Port、schema 和版本。

### 合成验证和源码断言

- `QqLoginReturnTest.kt:26、43、55、79、88` 新增 5 测，覆盖回程前缀替换与跨次隔离、异常去程拒绝、中间页防伪与单次消费、同 URL 重载及遮蔽、隐藏 iframe 确认到模拟交换。最后一测按合成顺序逐页确认 /jump、check_sig 和 connect，验证错误 state 零交换，伪造 host、额外敏感键和重复参数被拒，正确回调只交换一次。
- 独立 Kotlin 2.0.21 编译本件相关源码，使用仓库外缓存依赖、Android 14 类库及已有应用和 UI 编译类作编译上下文。JUnit 4.13.2 运行新增 5 测及 ExternalJumpPolicy、LoginMachine、WebViewPolicy、OAuthLogin、AccountVault、CandidateVerifier、LoginEntry 既有 41 测，合计 46 测，0 失败。仅验证 JVM 逻辑，未运行 Gradle、Actions、真实 WebView、系统 Intent 或实登。
- 从 `.github/workflows/android.yml:46–103` 提取 verify 两段原脚本，在基线源码与改后源码上分别执行。第一段检查生产 Kotlin/Java 的 VIEW 构造与包白名单，入站 action 比较仅为读取。第二段解析 manifest 检查导出边界及唯一精确回程过滤器。临时副本再做 8 次负向自验，均返回 1。

| 断言 | ef6f729 退出码 | 改后退出码 | 负例 |
| --- | --- | --- | --- |
| 限包 VIEW | 0，既有防回归约束 | 0 | 删 setPackage、改目标包、删 OAuthBrowser、改白名单、另加无限包 VIEW |
| 精确入口 | 1，缺接收 Activity | 0 | path 改为前缀、换 host、删 manifest |

### K80 复验记录口径

- 记录 QQ/TIM 与系统版本、授权后落点（原登录页、浏览器、停在客户端）、是否出现账号确认、交换与最终登录是否完成。若失败区分回程链接不支持、接收器冲突或不可见、系统拒绝拉起、恢复失败、回调校验失败、超时或风控。另验取消、超时后回跳、切扫码和再试。
- QQ/TIM 可忽略前缀、限制 scheme 或改变字段。自定义 scheme 可被抢注，包可见性和预检时序限制检测，无法保证独占。HyperOS 杀后台、任务前移限制、重定向早于页面确认均待实测。若仍出应用，仅按 [E3 第 182–184 行](../design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md#L182) 记已知域名、路径类别、匹配结果等脱敏特征，不收集完整地址、查询串、票据、Cookie 或带账号截图。
