## 件 1 · 第 45 项，QQ 授权外跳

**结论**　基线 `e494098` 的 [OPEN-ISSUES 第 45 项](../design-draft-2026-12-21/OPEN-ISSUES.md#L82) 只确认 K80 上 0.2.1 授权页可达、手机 QQ 未打开，未记录有无确认框或 Toast。能坐实的是 C 中多条失败分支缺少反馈。A 的平台因果关系不成立，B 与现有样本相符。没有足够证据断言这台手机命中了哪条分支。以下排查行号均指基线，改动清单使用本次行号。

### A · 缺少包查询声明，排除为标准 Android 直接启动的必然阻断

`app/build.gradle.kts:13–14` 的 minSdk 为 29、targetSdk 为 35。基线 `app/src/main/AndroidManifest.xml:1–8` 没有 `<queries>`。全仓检索 `resolveActivity`、`queryIntentActivities`，仅 E3 文档提到前者，生产和测试代码均无调用。

[Android 包可见性用例](https://developer.android.com/training/package-visibility/use-cases#open-urls) 和 [E3:211–217](../design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md#L211) 均说明，即使查询不可见，直接启动匹配的外部 Activity 仍可成功。不可见本身不对应固定异常。`OAuthBrowser.kt:69–82` 在用户点「继续」且复查通过后，以 `ACTION_VIEW`、`CATEGORY_BROWSABLE` 和 `setPackage` 先试 QQ 再试 TIM。无匹配处理器可抛 `ActivityNotFoundException`，权限或策略拒绝可抛 `SecurityException`。两种异常均逐包捕获并继续，两个包都失败才提示「无法打开 QQ 或 TIM」。这一分支的特征是**弹过确认框，点继续后有失败提示**。

### B · 已知 URL 及隐藏 iframe 形态与门控一致，未放宽

[T04:17–19](t04-webview-spec.md#L17) 记录单次静态扫描在 `login_10.js` 两次命中 `wtloginmqq://ptlogin/qlogin`。[E3:205–208、239–242](../design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md#L205) 与 [T04:35–38](t04-webview-spec.md#L35) 记录隐藏 iframe 和精确规则。它们不能证明当前 K80 的运行时 URL。对照 `Navigation.kt:64–70、77–86、279–295` 和 `LoginWebView.kt:273–289、309–347`，下表均假设处于等待态、顶层页已确认且一致。

| 输入 | 基线 | 本次 |
| --- | --- | --- |
| scheme 为 `wtloginmqq`，host 和 rawAuthority 均为 `ptlogin`，rawPath 为 `/qlogin`，可带合法 query | 主帧和子帧均待确认 | 同左 |
| 伪造域名、主机大小写变化、userinfo、端口 | host、rawAuthority 或独立字段检查拒绝 | 仍拒绝，提示链接不支持 |
| 尾斜杠、额外路径段、路径大小写或编码变化、fragment 含空片段 | rawPath 或 rawFragment 检查拒绝 | 仍拒绝，提示链接不支持 |
| 控制字符、超过 8192 个 UTF-8 字节、非法 URI | parseBoundedUri 拒绝 | 仍拒绝，识别到 QQ scheme 时提示 |
| scheme 仅大小写不同 / 近似但不同的 scheme | 精确比较拒绝 | 前者提示并拒绝，后者仍按普通导航拒绝 |

基线式样不符时，子帧在第 280–282 行拒绝，主帧 GET 在第 288–290 行无法通过 HTTPS 白名单，**没有确认框，也没有启动 Intent**。修复后仅改变拒绝信息的传递，未增加可确认的 URL 或顶层域名。

`LoginWebView.kt:850–886` 通过 [shouldOverrideUrlLoading](https://developer.android.com/reference/android/webkit/WebViewClient#shouldOverrideUrlLoading(android.webkit.WebView,%20android.webkit.WebResourceRequest)) 接收导航。外跳识别排在通用子帧禁令之前，隐藏 iframe 或 JS 设置 location 只要触发此回调就能进入判断，不要求手势标记。平台不承诺每次都回调，POST 和应用主动 loadUrl 不走这里。仅进 shouldInterceptRequest 时，第 452–471 行会拦非 HTTPS 请求，不会发起外跳。`Navigation.kt:21–30`、`LoginWebView.kt:801–825` 启用 JS 和 DOM Storage，`setSupportMultipleWindows(false)` 与 `javaScriptCanOpenWindowsAutomatically = false` 分别让新窗口请求按顶层导航处理、限制无手势开窗，见 [WebSettings](https://developer.android.com/reference/android/webkit/WebSettings#setSupportMultipleWindows(boolean))。现有隐藏 iframe 证据不依赖开窗，设置保持原样。

### C · 静默失败分支坐实，真机触发条件待区分

| 基线位置 | 触发条件和表现 | 本次处理 |
| --- | --- | --- |
| `LoginWebView.kt:314–346、569–605`，`OAuthBrowser.kt:25–27` | 顶层未完成确认、失配或已离开 AwaitingCallback 时返回 Rejected，宿主只处理 Pending，故无框。重复请求复用在途弹窗 | 当前会话收到拒绝提示。重复请求仍去重，不重放早到请求 |
| `OAuthBrowser.kt:32–38`，`LoginActivity.kt:109–112、140–145` | 尚未挂载或容器未显示时 isShown 可为假，弹窗直接清除。切到扫码、会话更换、Activity 结束亦会拒绝 | 尚在当前授权页时提示等页面显示后重试。已切走或销毁时不打扰新页面 |
| `OAuthBrowser.kt:57–58`，`LoginWebView.kt:170–188、667–677` | 变页或加载失败会清除在途请求并关框。迟到点击时 current 为空或请求身份不同会直接返回 | 仅当前会话的失效点击提示重试，旧请求不得复用 |
| `OAuthBrowser.kt:59–63`，`AccountVault.kt:95`，`FileVaultStore.kt:44–45、97–101` | 读取代次时 catch 捕获 Exception 及子类，不含 Error。异常会让「继续」无反馈。begin 已读过同一代次，生产存储通常命中内存缓存，未见必抛证据 | 提示无法核验，禁止用旧代次启动 |
| `OAuthBrowser.kt:64–69`，`LoginWebView.kt:366–437` | 无在途请求、请求不同、原页或 pageToken 失配、等待态变化、尝试 ID 变化、页面不可用、超时或代次变化均可中止。基线点「继续」后直接返回 | 保留全部复查，当前会话提示请求失效 |

### 改动与兜底

- `app/src/main/AndroidManifest.xml:8–11` 仅声明 `com.tencent.mobileqq`、`com.tencent.tim`，与 EXTERNAL_JUMP_PACKAGES 一致。按包查询无需额外 scheme 查询或广泛权限。
- `LoginWebView.kt:273–278` 将 QQ scheme 候选交给原精确校验，便于返回 RULE_MISMATCH。`OAuthBrowser.kt:25–52、71–115` 增加上述反馈和逐包 resolveActivity 预检。考虑查询可见性与直接启动的差别，预检为空仍尝试同一受限 Intent，避免误杀。两包均失败时按安全拒绝、已解析但启动失败、均未解析提示，不记录 URL、参数或异常内容。
- 失败不取消网页登录。原有 `LoginActivity.kt:40–42、96–115` 顶栏「改用扫码登录」始终在 WebView 容器之外，切换后显示 QrLoginScreen。扫码、状态机、Port、schema 和版本均未改动。

### 测试与本地自查

- `ExternalJumpPolicyTest.kt` 新增 5 项，覆盖精确链接与带查询链接在两种帧中的待确认和包序、非法 QQ 链接的结构化拒绝、相似 scheme 拦截、UTF-8 8192/8193 字节边界、来源未确认拒绝及加载完成后重新点击。
- `.github/workflows/android.yml:32–45` 的 verify 用 Python 标准库解析 XML，检查根下 queries/package 的两个 android:name。用 PyYAML 提取实际 run 脚本并由 Bash 执行，基线缺两包退出 1，修复后退出 0，文件缺失退出 1。
- 独立 kotlinc-jvm 2.0.21（JVM 17 目标，Android 类型由本地 android-all 14 提供）配合 JUnit 4.13.2 运行 ExternalJumpPolicyTest 5 项、WebViewPolicyTest 12 项、LoginMachineTest 7 项、OAuthLoginTest 4 项，结果 `OK (28 tests)`。仅验证 JVM 逻辑，未运行 Android 框架或本机 Gradle。完整单测、清单合并和 APK 构建待 GitHub Actions。

### K80 复验

在 REDMI K80 分别记下是否弹框、是否点继续、提示类别、QQ 或 TIM 是否打开、能否切回及同页改用扫码。无框无提示时还需区分页面未发起、WebView 未回调或协议变化。若系统接受启动却未展示客户端，应用无法仅凭 startActivity 返回值确认成功。HyperOS 的包查询及跨应用启动策略、QQ/TIM 版本与协议支持、WebView 回调时序均待验证。只记录脱敏现象，不收集完整链接或凭据。待曳尔沐复核、银拾真机复验。
# E8-FIX2 修复报告

## 件 2　扫码登录切后台即断（OPEN-ISSUES 第 46 项）

### 根因复核

基线 `e494098` 的 `LoginActivity.kt:161–168` 在销毁时无条件执行 `cleanupSession()`，已初始化的入口经第 50–51 行向当前尝试发送 `Cancel`。重建时第 66 行再次调用 `app.newQrLogin()`，而 `AccountRuntime.kt:149,285–298` 每次都用工厂新建机器。两处都阻断了用户切去 QQ 确认后继续原单的路径。

### 持有、期限与代次

- `ElymsApplication.onCreate` 装配的账号服务共用一个 `AccountRuntime`。登录页在主线程取端口，扫码任务在应用级工作协程运行，退出账号可在 IO 线程推进代次。`newQrLogin()` 用运行时实例锁串行检查、创建和替换唯一的扫码端口。机器在自己的锁内检查当前尝试，与命令、计时器及提交互斥。未改 `AccountServices` 或 `:domain` 契约。
- `Idle` 可复用。在飞状态为 `Starting`、`ChallengeReady`、`Scanned`、`Confirmed`、`Exchanging`、`CandidateVerify`、`CandidateConfirm`。终态为 `Committed`、`Expired`、`Cancelled`、`Interrupted`、`ChallengeStopped`。终态无活动尝试，下次取端口时替换旧引用。已持有旧端口的页面仍能通过原有 `finishIfCommitted` 轮询观察提交并回主壳。
- 额外在 `QrLoginMachine.kt` 增加内部方法 `canReattach()`，因为真实代次在 `Start` 或 `Refresh` 创建私有 `Run` 时才从凭据库读取，端口创建时记录代次可能误判。重挂复用原有 `valid(run)`，按本单的 `run.generation` 与 `run.vault.pointer().generation` 核对。`AccountVault.login/logout` 均推进代次，旧单在下一次轮询前重挂也会因代次不符转为 `Interrupted`，读取异常同样拒绝重挂。超时仍由机器的 `arm/valid` 按原期限判为 `Expired`。未增加定时器、续期或修改状态转换规则。

### 页面清理

`LoginActivity.onDestroy` 调用 `LoginEntry.onDestroy`，仅走 `closeOAuth` 取消网页会话并拆除 WebView。`BackHandler` 调用 `LoginEntry.onBack`，关闭 OAuth、按当前尝试号发送扫码取消命令并退出。新登录默认网页授权，重挂有尝试号的端口时直接显示扫码页，方便继续确认候选账号。扫码页内的「取消登录」保留原接线，见 `QrLoginScreen.kt:80–81,129,219–222` 和 `QrLoginCommandDispatcher.kt:40–44`。

### 测试与自查

- `HttpQrGatewayTest` 新增 4 项，覆盖复用端口且尝试号与期限不变、取消后新建并忽略迟到取消、过期和中断及风控停机后新建、取端口与启动之间换代及在飞时退出或重新登录。扩展既有装配测试，用合成 HTTP 与 WebSocket 推进至已扫码和候选确认，重挂后显式确认，验证提交后新端口为 `Idle` 且旧端口仍为 `Committed`。
- `LoginEntryTest` 新增 2 项行为测试，覆盖销毁只关闭 OAuth、重建展示待确认账号，以及显式返回取消扫码且随后销毁不重复发送。保留新登录默认网页、切换方式与两路提交退出的断言。
- 本机用独立 Kotlin 2.0.21 编译器和 Compose、序列化插件编译生产 Kotlin 源码，使用 Android 14 测试类库、仓库外的 `R`、`BuildConfig` 桩。JUnit 4.13.2 运行 `:data` 账号、`:ui` 登录及 `:app` 的 `LoginEntryTest`，结果为 `OK (95 tests)`。临时 `SystemClock` 桩触发现有 JVM 回退，扫码装配测试使用虚拟时钟。`git diff --check` 无异常。本机未运行 Gradle，完整单测与 APK 构建待 GitHub Actions。

### 真机复验范围

进程被杀不在本件保证范围。扫码尝试仅驻留内存，进程重启需重新发起。后台断网、系统冻结期间超过原期限仍可能中断或过期。本地行为测试没有驱动 Android 实际销毁及重建页面，待曳尔沐复核，银拾在 REDMI K80 上复验切去 QQ 后同进程返回、候选确认、回主壳刷新账号、显式返回及超时重开。
