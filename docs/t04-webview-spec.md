# T04 OAuth WebView 规格（修订落地版）

> **取代关系声明（必须阅读）**：本规格自提交 `5779205`（初版实现）、`2eef70e`（初版单测）及 R2 复核修复 `1ea2a23` / `acd40af` 起生效，**正式取代** E2 阶段离线占位口径（提交 `9288272` 及 `design-draft-2026-12-21/S1-EVIDENCE-DRAFT.md` §6 所载「`require(!javascript)` 全关 JS / DOM Storage + 仅放行 GET 6 路径 + `shouldInterceptRequest` 其余全返空响应」）。旧口径仅作为 E2 历史记录留档，不再作为现行规格。
>
> **研究与复核依据**：`design-draft-2026-12-21/E3-RESEARCH-webview-lyrics.md` §1.3、§2.3（经 Codex R3/R3b/R3c 三轮复核通过），并结合 2026-12-21 UTC 韩国服务器匿名只读静态分析实证落码。

---

## 一、真实 OAuth 页匿名静态分析证据表

**采集边界**：2026-12-21 UTC，韩国服务器出口，仅匿名只读 `GET`（移动 Android Chrome UA），**零凭据、未登录、未填表单、未触发扫码、不持久化 Cookie、未保存任何原始页面正文进仓库**；仅记录域名、路径、状态码、脚本/表单/存储/外跳的静态结构特征。

| 序号 | 观测目标（域名与路径） | HTTP / 重定向与响应特征 | JS / DOM Storage / Cookie / 表单 / iframe / 外跳静态证据 | 证据等级 |
|---|---|---|---|---|
| 1 | `GET https://graph.qq.com/oauth2.0/authorize`（`display=mobile`, `client_id=100497308`, `response_type=code`, `redirect_uri=https://y.qq.com/portal/wx_redirect.html?...`, 合成 `state`） | HTTP `200`，`1,601 B`，无 `Set-Cookie`，无 HTTP 3xx；内含 `<meta http-equiv="refresh">` 与 1 段 inline `<script>`（675 chars）执行 `location.replace(...)` 跳往 `https://xui.ptlogin2.qq.com/cgi-bin/xlogin`（携带 `style=35`、`s_url=https://connect.qq.com`、`refer_cgi=authorize`、`display=mobile` 等参数） | 外部 `<script>` = 0，`<form>` = 0，`<iframe>` = 0，`<noscript>` = 0；该页本身无登录表单，依赖跳转至 `xui.ptlogin2.qq.com` 且目标 `s_url` 指向 `connect.qq.com`（不在旧 6 路径白名单内） | **单样本观察** |
| 2 | `GET https://xui.ptlogin2.qq.com/cgi-bin/xlogin`（顺链沿上一步 `authorize` 下发参数访问，携带 `Referer: https://graph.qq.com/`） | HTTP `200`，`294,535 B`，响应头下发 7 个一方 `Set-Cookie`（`pt_user_id`、`pt_login_sig`、`pt_clientip`、`pt_serverip`、`pt_local_token`、`uikey`、`ptui_identifier`） | 静态 `<form>` = **0**；外部 `<script>` = 3（`staticfile.qq.com`、`open.mobile.qq.com/sdk/qqapi.js`、`jsapi.qq.com`）；inline `<script>` = 18 段（264,587 chars），命中 `localStorage` 7 次（含 `setItem` 2 次、`getItem` 2 次）、`document.cookie` 6 次、`XMLHttpRequest` 12 次、`fetch(` 1 次、`postMessage` 5 次（`sessionStorage` = 0）；动态引用 4 个 CDN 脚本（`qq-web.cdn-go.cn`：`login_10.js` 及 `area_chs/cht/en.js`）；含 2 个 `<iframe>`（`id="authframe"`、`id="cap_iframe"`），脚本内引用验证码域 `captcha.gtimg.com/1/tcaptcha-frame`、`t.captcha.qq.com/cap_union_prehandle` | **单样本观察** |
| 3 | `GET https://qq-web.cdn-go.cn/monorepo/526f1ebd/ptlogin/js/login_10.js`（顺链只读静态扫描 `xlogin` 引用的主脚本） | HTTP `200`，`216,917 B` | 命中 `localStorage` 22 次（含 `setItem`/`getItem`）、`document.cookie` 4 次、`iframe` 42 次、表单 `method=POST` 逻辑；精确命中外跳协议串 `wtloginmqq://ptlogin/qlogin`（2 次）；引用端点覆盖 `ssl.ptlogin2.qq.com`、`xui.ptlogin2.qq.com`、`ui.ptlogin2.qq.com`、`graph.qq.com`、`openmobile.qq.com`、`qm.qq.com` 及 `ssl.captcha.qq.com/TCaptcha.js` | **单样本观察** |
| 4 | 对照：`GET https://graph.qq.com/oauth2.0/show`（`which=Login&display=pc`） | HTTP `200`，`9,420 B`，标题 `QQ帐号安全登录` | `<form>` = 0，外部 `<script>` = 1（`imgcache.qq.com`）、CSS = 1（`imgcache.qq.com`）、inline `<script>` = 3 段、空 `src` `<iframe id="ptlogin_iframe">` 由 JS 动态填充 `https://xui.ptlogin2.qq.com/cgi-bin/xlogin` | **单样本观察** |
| 5 | 域名集合与外跳规则基线 | 参考仓 `YAQMC`（GPL-3.0）`oauth.rs` 与 `YAQMC-Android`（GPL-3.0）`OAuthActivity.kt` | 9 个精确 HTTPS OAuth 主机、`javaScriptEnabled = true`、`domStorageEnabled = true`、`setAcceptCookie(true)`、`setAcceptThirdPartyCookies(false)`、`wtloginmqq://ptlogin/qlogin`（通过隐藏 iframe 触发，目标包 `com.tencent.mobileqq` / `com.tencent.tim`） | **来源明示** |
| 6 | 兼容性结论 | 综合样本 1–4 与参考仓事实 | 结合 `xlogin` 静态 `<form>` = 0、inline 与外链脚本高频读写 `localStorage`/`document.cookie` 及动态拉取 CDN 脚本（注：静态表单计数本身不直接证明全部运行路径），推断其登录界面渲染与提交流程高度依赖 JS 与一方存储；旧 E2 规格（全关 JS / DOM Storage + 仅放行 GET 6 路径）还会阻断 `qq-web.cdn-go.cn`/`open.mobile.qq.com`/`jsapi.qq.com`/`captcha.gtimg.com` 子资源，与真实 OAuth 页存在高概率不兼容，须按最小放开面落地本修订规格（真机风控/验证码三方 Cookie 交互仍待 K80 实测） | **推断 / 风险判断** |

> 说明：本次韩国出口匿名 GET 均正常返回 HTTP 200（未遇到风控空白页），但仅覆盖匿名首屏静态分析，未执行登录提交或风控挑战。

---

## 二、研究稿 §1.3 / §2.3 逐项落地对照

| 研究稿条目 | 现行代码位置（提交 `5779205` + `1ea2a23`） | 落地摘要 |
|---|---|---|
| `WebViewRestrictionSpec` 受控开启 JS/DOM、其余继续死锁 | `data/src/main/kotlin/my/elyms/music/data/account/Navigation.kt` (`WebViewRestrictionSpec`)、`LoginWebView.kt` (`applyRestrictions`) | 删除 `require(!javascript)`；默认 `javascript = true`、`domStorage = true`；`init` 继续死锁 `!fileAccess && !contentAccess && !mixedContent && !debugging && !javascriptBridge && !thirdPartyCookies`；`applyRestrictions` 开启 `safeBrowsingEnabled = true`、`useWideViewPort = true`、`setAcceptCookie(true)`、下载即 `stopLoading()`，继续移除遗留 JS 桥、禁多窗/弹窗/定位、禁混合内容 |
| 9 域精确 HTTPS 主机白名单 + 安全路径 + 8 KiB | `Navigation.kt` (`ALLOWED_MAIN_FRAME_HOSTS`, `allowedPage`, `hasSafePath`, `official`) | 精确匹配 9 域（`graph.qq.com`、`connect.qq.com`、`openmobile.qq.com`、`open.mobile.qq.com`、`qm.qq.com`、`xui.ptlogin2.qq.com`、`ssl.ptlogin2.qq.com`、`ssl.ptlogin2.graph.qq.com`、`ui.ptlogin2.qq.com`）；要求 `https`、精确主机、`rawAuthority == host`（拒 userinfo 与显式 `:443`/非默认端口）、无 `#fragment`、无 `..`/`.`/`\`/`%2f`/`%5c`/`%2e`/`%00`/非法 `%xx`、≤ 8 KiB、无控制字符 |
| 回调候选识别 + 严格百分比解码（保 `+`） | `Navigation.kt` (`isCallbackCandidate`, `strictPercentDecode`, `hasValidCallbackShape`, `callbackCode`) | `isCallbackCandidate` 宽口径捕获所有指向 `y.qq.com/portal/wx_redirect.html` 的请求（含路径归一化/编码穿越）；`callbackCode` 保留精确路径、唯一参数集（`login_type=1`、`surl=https://y.qq.com/`、`state`、`code`）、恒定时间 `state` 比较，并改用 `strictPercentDecode` 避免将裸 `+` 误转为空格 |
| 页面来源分离状态模型（`pendingMainFrameTarget` / `confirmedMainFramePage` + `pageToken`） | `LoginWebView.kt` (`ConfirmedMainFramePage`, `LoginNavigationController`) | `pendingMainFrameTarget` 仅记待加载目标，绝不作回调或外跳来源；仅在 `onPageFinished` 无错误且实际顶层 `view.url` 一致且命中 9 域白名单时建立 `confirmedMainFramePage` 并递增 `pageToken`；任何变页、加载失败（`onReceivedError`/`onReceivedHttpError`/`onReceivedSslError`/`onRenderProcessGone`）或实际顶层与已确认来源失配（含回调检查、外跳评估、外跳确认复查、`onPageStarted` 与 `onPageFinished`）均立即清空旧确认来源与在途待确认外跳并通知关闭弹窗，重新加载确认前回调与外跳持续拒绝 |
| 执行点 A：初始 `loadUrl` 应用层门控 | `LoginWebView.kt` (`LoginNavigationController.prepareInitialLoad`, `LoginClient.loadInitialUrl`) | 仅 `LoginState.AwaitingCallback` 且命中 9 域白名单允许发起 `loadUrl`；仅清空旧来源并写入 `pendingMainFrameTarget`（并重置遮蔽标记） |
| 执行点 B：`shouldOverrideUrlLoading` | `LoginWebView.kt` (`LoginNavigationController.decideOverrideUrlLoading`, `LoginClient.shouldOverrideUrlLoading`) | 严格四步：① 回调候选优先拦截，仅主帧 + GET + 已确认匹配来源 + 合法形状才消费，绝不放行落入普通页，顶层失配立即作废旧来源与在途外跳弹窗；② `wtloginmqq://ptlogin/qlogin` 外跳识别（允许隐藏 iframe）；③ 其余子帧导航一律拒绝（禁子帧通用 HTTPS 放行）；④ 未触发遮蔽时主帧 GET 9 域白名单放行并作废旧来源 |
| 执行点 C：`shouldInterceptRequest` | `Navigation.kt` (`allowedSubresourceRequest`)、`LoginWebView.kt` (`LoginNavigationController.decideInterceptRequest`, `LoginClient.shouldInterceptRequest`) | 严格三步：① 不分主帧/子帧优先拦截一切回调候选返空；② 主帧仅放行 9 域白名单 `GET`/`POST`；③ 非主帧仅放行 `scheme == "https"`、无 userinfo、**无显式端口或仅限 `:443`**（`port == -1 || port == 443`）、≤ 8 KiB、无控制字符的 `GET`/`POST`/`HEAD`/`OPTIONS` 请求，拦 `http:`/`file:`/`content:` 及非 443 端口等 |
| 执行点 D：`onPageStarted` / `onPageFinished` 来源作废与一次性失败处置 | `LoginWebView.kt` (`LoginNavigationController.onPageStarted`, `onPageFinished`, `handlePageStarted`, `handlePageFinished`, `LoginClient.onPageStarted`, `onPageFinished`, `onReceivedSslError`, `onRenderProcessGone`) | 永不把 `onPageStarted` 目标当来源；每次进页先清空旧确认来源与在途外跳弹窗；按实际顶层 `view.url` 区分：白名单正常完成（`Confirmed`）、自身 `about:blank` 遮蔽完成（`BlankContainment`，不递归）、迟到通知或白名单页加载失败（`StaleOrFailedUnconfirmed`，不误触发遮蔽取消且不覆盖新白名单 `pendingMainFrameTarget`）、实际顶层非白名单失配（含漏报最终 `onPageStarted` 仅在 `onPageFinished` 暴露及非自身 `about:blank`，返回 `MismatchBestEffortStop` / `MismatchContainment` 并一次性执行 `stopLoading()` + `about:blank` 遮蔽 + 取消登录尝试）、以及已触发遮蔽后的重复失配（`AlreadyContainedStopOnly` / `AlreadyContained`，不重复遮蔽/取消）；SSL 错误强制 `handler.cancel()`。上述均属收到平台回调后的应用层尽力停止与失败处置，不作为平台必然阻止展示的硬保证 |
| `wtloginmqq://ptlogin/qlogin` 外跳决策（未接系统 Intent） | `Navigation.kt` (`isAllowedExternalJump`, `EXTERNAL_JUMP_PACKAGES`)、`LoginWebView.kt` (`ExternalJumpDecision`, `evaluateExternalJump`, `confirmExternalJump`) | 单条规则精确匹配；输出结构化决策（`PendingConfirmation` 待确认 / `InterceptedDuplicate` 单弹窗去重拦截 / `Rejected` 来源不明或状态不符直接拒绝）；`evaluateExternalJump` 与 `confirmExternalJump` 检测到实际顶层失配时均立即作废旧来源与在途待确认项并通知关闭弹窗；实现确认时 5 项原子复查（原页与 `pageToken`/顶层页、等待态、尝试 ID、页面存活、期限、代次）；**本轮不接系统 `startActivity`（待 K80 真机验）** |
| 跨尝试串行清理门控与 `LoginActivity` / 清单 | `LoginWebView.kt` (`WebViewCleanupGate`, `prepareLoginWebViewStart`, `teardownLoginWebView`)、`app/src/main/kotlin/my/elyms/music/LoginActivity.kt`、`app/src/main/AndroidManifest.xml` | 结束/`onDestroy` 占门控 → `WebStorage.deleteAllData()`（尽力清理）+ 带非空回调的 `CookieManager.removeAllCookies` → 回调内 `flush()` 并释放门控（与旧 Activity 生命周期解耦，不死锁）；启动前等门控释放再做启动前清理（无启动前 `flush()`）；不触碰 T03 `AccountVault` 凭据或代次；清单补 `excludeFromRecents="true"` 与 `launchMode="singleTop"` |

---

## 三、平台剩余风险声明（不得表述为平台硬保证）

1. **`shouldOverrideUrlLoading` 不接收 `POST` 与 `WebView.loadUrl()`**：分别由执行点 C（首跳）与执行点 A 兜底。
2. **`shouldInterceptRequest` 仅看首跳**：若白名单主机返回跨域 `307`/`308` 保留方法重定向至非白名单域，Android WebView API **无法在数据发送前进行网络层阻断**。
3. **非主帧无法可靠辨别 iframe 与普通子资源**：`WebResourceRequest.isForMainFrame == false` 对 `<iframe>` 与普通 HTTPS 子资源均可返回 `false`。执行点 C 已在分帧前无条件阻断回调候选，但**无法在网络层阻止页面内 iframe 向非白名单 HTTPS 域发起非回调 `POST`**；`blob:`/`javascript:`/`data:` 等非网络资源亦不必然经过 `shouldInterceptRequest`。
4. **`onPageStarted` 与 `stopLoading()` 非硬保证**：`onPageStarted` 未承诺覆盖每一跳重定向，`stopLoading()` 只停止当前加载；应用层硬约束为「绝不消费回调、绝不拉起外跳」，「不展示非白名单内容」列为真机实测目标并配失败处置（`about:blank` 遮蔽/容器清理 + 取消尝试）。
5. **`WebStorage.deleteAllData()` 无完成回调**：仅作为尽力清理手段，不承诺绝对零残留。

---

## 四、未落地 / 降级项（留待后续阶段与 K80 真机验证）

1. **`wtloginmqq://` 系统 Intent 拉起**：本轮仅落地策略与结构化决策（`PendingConfirmation` / `InterceptedDuplicate` / `Rejected` 及 5 项复查 `confirmExternalJump`），未接入 `startActivity(setPackage(...))` 与确认对话框 UI，待 K80 真机验证同机切回与 HyperOS 策略后接线。
2. **§4 实登闭环前置未在本轮接线**：`LoginActivity` 仍为占位入口（尚未加载真实移动授权 URL、未接入真实 `AuthGateway` 兑换与候选验证、未接取消/外跳失败转 T05 扫码 UI 路由）；合并清单 `INTERNET` 权限仍待 CI 产物核验。
3. **K80 真机实测项**：第三方 Cookie 关闭下风控滑块是否受阻、真实回跳 `code` 是否含裸 `+` 或 `#fragment`（按脱敏规则仅记布尔值）、以及三类验收用例（主帧非白名单 POST、跨域 `307`/`308` 重定向、子帧 POST）的真机运行验证。

---

## 五、单测覆盖与不可测边界（提交 `2eef70e` + `acd40af`）

- 新增纯 JVM 单测：`data/src/test/kotlin/my/elyms/music/data/account/WebViewPolicyTest.kt`（保留 `LoginMachineTest.kt` 既有 `:443`/`..`/`%2f` 负例回归，共 12 个测试方法）：
  1. `restrictionSpecEnablesControlledJsAndDomStorageWhileLockingHighRiskSwitches`：验证默认 JS/DOM 受控开启、可显式关闭，及 6 项死锁不变量异常断言。
  2. `nineHostExactHttpsAllowlistMatchesValidHostsAndRejectsSpoofingAndMalformedUrls`：验证 9 域全命中及子域伪造、非白名单域、http 降级、大小写、userinfo、`:443`/`:8443`、`#fragment`、`..`/`%2f`/`%5c`/`%2e`/`%00`/非法 `%xx`、控制字符、超 8 KiB、非 https scheme 拒收。
  3. `callbackCandidateAndStrictParamSetPreservePlusAndRejectMalformedInputs`：验证回调候选精确/宽口径捕获、唯一参数集、重复键、错误参数、`#fragment`、及裸 `+` 严格保留。
  4. `executionPointAInitialLoadRequiresAwaitingCallbackAndNeverPreConfirmsOrigin`：验证执行点 A 状态与 URL 门控，且不提前确认来源。
  5. `executionPointBEnforcesConfirmedOriginCallbackIsolationAndSubframeBan`：验证未确认来源/顶层页失配（即时作废旧来源）/子帧/非法形状回调全拒、子帧通用 HTTPS 放行全拒、主帧 GET 放行作废旧来源与在途外跳弹窗。
  6. `executionPointCHandlesMainFramePostCallbackBlockingAndSubresourcePolicy`：验证主帧 GET/POST 白名单内放行与白名单外拒绝（用例 1）、主帧与子帧回调 GET/POST 优先拒绝（用例 3a）、合法 HTTPS 子资源（含默认端口与显式 `:443`）放行与非 HTTPS/非 443 端口（`:8443`）/userinfo/超长拒绝，以及非回调子帧 HTTPS POST 平台剩余风险边界记录（用例 3b）。
  7. `executionPointDInvalidatesOriginOnRedirectMismatchAndLoadErrors`：验证 `onPageStarted` 失配（用例 2 跨域重定向）立即作废来源与外跳弹窗、`about:blank` 失败处置不递归、`pageToken` 单调递增、重复 `onPageFinished` 幂等、及白名单页加载失败返回 `StaleOrFailedUnconfirmed` 且不误触发遮蔽。
  8. `wtloginmqqExternalJumpDecisionsDeduplicationAndFivePointRecheck`：验证单条规则匹配、已确认/未确认/来源失配（即时作废并要求重新加载确认）/非等待态决策、单弹窗去重，及 5 项原子复查全部中止分支与通过分支。
  9. `cleanupGateSerializesDelayedTeardownAcrossReentryAndIsolatesT03Vault`：验证延迟旧结束删除回调并立即重入（旧 Activity 销毁不死锁、等待 `flush()` 释放后才跑启动前清理、迟到业务回调丢弃）及 T03 `AccountVault` 隔离。
  10. `controllerAndLoginMachineRejectStaleCallbackAfterT03GenerationChange`：验证与 `LoginMachine` 联动时 T03 代次切换（如并发转 T05 扫码提交）阻断旧回调。
  11. `executionPointDMissedFinalOnPageStartedTriggersOneShotContainmentAndNonRecursiveBlank`：验证漏报最终 `onPageStarted` 仅在 `onPageFinished` 落地非白名单时一次性遮蔽（`about:blank`）并取消尝试、自身 `about:blank` 不递归、重复失配不二次遮蔽、非自身 `about:blank` 一次性遮蔽、迟到 `onPageFinished` 不误取消且保留新白名单 `pendingMainFrameTarget`、以及白名单完成 URL 伴随非白名单实际顶层时触发遮蔽并关闭在途外跳弹窗。
  12. `topLevelOriginMismatchImmediatelyInvalidatesOriginAndPendingExternalJump`：验证 `evaluateExternalJump`、`decideOverrideUrlLoading`（回调检查）与 `confirmExternalJump` 三条失配分支均立即清空旧确认来源与在途待确认外跳并通知关闭弹窗，传回旧顶层页 A 且未经新加载确认前旧确认失败且回调与外跳持续拒绝。
- **JVM 不可测边界**：Android 平台 `WebView` / `WebViewClient` / `CookieManager` / `WebStorage` 真实 Chromium 调度、系统 `startActivity` 跨应用行为及真机渲染展示不在 JVM 单测范围内，已按 `LoginNavigationController` / `WebViewCleanupGate` 策略层覆盖，平台行为待 GitHub Actions + K80 真机验证。
