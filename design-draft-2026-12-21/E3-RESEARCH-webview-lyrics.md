# E3 专项研究：WebView OAuth 兼容 / `wtloginmqq://` 外跳 / 歌词 `crypt=1`

- **文档性质**：研究与修订提案（状态更新：2026-12-21 验证轮 V3 已将 **§1.3 T04 WebView 规格修订** 与 **§2.3 `wtloginmqq://` 外跳决策层** 落地代码与正式规格文档，见提交 `5779205`、`2eef70e` 及正式规格 [`docs/t04-webview-spec.md`](../docs/t04-webview-spec.md)，**正式取代**旧 E2「全关 JS / DOM Storage + 仅放行 GET 6 路径」口径；系统 Intent `startActivity` 拉起待 K80 真机验证，§3 歌词 `crypt=1` 与 §4 实登闭环前置另行推进）。
- **任务来源**：S1 签收证据包（`design-draft-2026-12-21/S1-EVIDENCE-DRAFT.md`）§6 未验项第 2 条，经银拾授权联网与只读参考仓检索求解；本版依次依据 R3 复核意见（`design-draft-2026-12-21/review-e3-research-by-codex.md`）与 R3b 复验意见（`design-draft-2026-12-21/review-e3-research-rereview-by-codex.md`）完成修订。
- **日期**：2026-12-21
- **主责 / 复核**：agy（主责） / Codex（复核）
- **基线说明**：本分支研究起点为 `impl/e3-source`（`46acced`）；涉及清单权限等仓内现状时，已同步核对 `impl/e3-source` 当前集成态（`210f924`，含 T07/T09 落地提交 `2bc9841`）。
- **证据口径**：
  - 每条关键结论均标注来源链接与参考仓许可证，并显式区分 **「来源明示」**（参考仓源码、官方文档直接证实的事实）、**「单样本观察」**（脱敏匿名公开探测在特定样本与请求条件下的结果，不直接推广为通用协议保证）与 **「推断 / 风险判断」**（基于上述事实的工程推论，需真机或后续联调验证闭环）。
  - 仅读参考仓，未复制大段源码；未发真实登录/扫码请求；歌词线上核验仅使用匿名公开请求，且仅保留脱敏后的字段类型/长度/结构特征，不含任何歌曲歌词原文或带票 URL。

---

## 参考资料与许可证总表

| 简称 | 来源链接（含核对提交） | 许可证 | 本研究用途 |
|---|---|---|---|
| `YAQMC-Android` | https://github.com/YAQMC/YAQMC-Android/tree/af15a696f03008e5fc0d116006df1ef5547cbaf8 | GPL-3.0 | 只读核对 `OAuthActivity.kt`、`OAuthUrlPolicyTest.kt`、`AndroidManifest.xml` 的 WebView、外跳与清理做法 |
| `YAQMC` | https://github.com/YAQMC/YAQMC/tree/8264c3e5cf528a14e8862755cfd1e6aadf20612b | GPL-3.0 | 只读核对 `oauth.rs`（域名/外跳白名单与移动入口测试）与 `qmapi/lyric.rs`（歌词调用封装与拒显测试） |
| `QQMusicApi` | https://github.com/L-1124/QQMusicApi/tree/06692aa1e68e0b5c3fadab75b04fab2b42a84314 | GPL-3.0 | 只读核对 `modules/lyric.py`、`models/lyric.py`、`algorithms/__init__.py`、`algorithms/tripledes.py` 算法事实 |
| `QMusicWatch` | https://github.com/huanghao897/QMusicWatch/tree/e9886064c440aac44e92003f633d6017b0dd91eb | Apache-2.0 | 只读核对 `QqQrcDecoder.kt`、`LyricPayload.kt`、`LrcParser.kt`、`QqQrcDecoderTest.kt`、`THIRD_PARTY.md` |
| `yakult` | https://github.com/yakult-green-tea/qq-music-api/tree/6262cf0288a6e6934d5ca3f557cf4125090fc3b3 | MIT | 只读核对 `playLyricTranslation.ts` 中 `GetPlayLyricInfo` `crypt=0` 注记与实际请求参数 |
| `wangqr/QQMusicDES` | https://github.com/wangqr/QQMusicDES | MIT | `QMusicWatch/THIRD_PARTY.md` 注明的 QRC 定制 DES 上游归属（不计作独立复核来源） |
| `WXRIW/QQMusicDecoder` | https://github.com/WXRIW/QQMusicDecoder | 见上游 | `QQMusicApi/tripledes.py` 注明的上游算法归属（不计作独立复核来源） |
| Android WebView / WebViewClient / CookieManager / WebStorage 官方文档 | https://developer.android.com/develop/ui/views/layout/webapps/managing-webview 、https://developer.android.com/reference/android/webkit/WebSettings 、https://developer.android.com/reference/android/webkit/WebViewClient 、https://developer.android.com/reference/android/webkit/CookieManager 、https://developer.android.com/reference/android/webkit/WebStorage | Apache-2.0 / CC BY 2.5 | `javaScriptEnabled`、`domStorageEnabled`、回调触发边界、异步清理语义与安全配置官方行为 |
| Android 11+ 包可见性与网络权限文档 | https://developer.android.com/training/package-visibility/use-cases 、https://developer.android.com/develop/connectivity/network-ops/connecting | CC BY 2.5 | 直接 `startActivity` 与 `<queries>` 声明、`INTERNET` 权限要求 |

---

## 一、研究 1：WebView 全关 JS / DOM Storage 与真实 OAuth 页兼容性

### 1.1 问题现状

当前 T04 实现（`data/src/main/kotlin/my/elyms/music/data/account/Navigation.kt`、`LoginWebView.kt`、`app/src/main/kotlin/my/elyms/music/LoginActivity.kt`）采取了极端收紧的离线占位策略：

1. `WebViewRestrictionSpec`（`Navigation.kt:6-14`）在 `init` 中硬断言 `require(!javascript)`，并强制 `javaScriptEnabled = false`、`domStorageEnabled = false`（`LoginWebView.kt:21,24`）。
2. `LoginClient.shouldOverrideUrlLoading`（`LoginWebView.kt:36-41`）对非主帧或非 `GET` 请求直接返回 `true`（不调用 `intercept`）；仅对主帧 `GET` 请求检查 `allowedPage(target)`（6 个固定路径），未命中时调用 `intercept(view.url, target)` 并返回 `true`。
3. `LoginClient.shouldInterceptRequest`（`LoginWebView.kt:44-47`）仅放行 `method == "GET"` 且精确命中 `pages` 6 个路径的请求，其余**实际进入该拦截器且未命中放行条件的请求**一律返回空 `text/plain` 响应——这意味着经由网络发出、进入 `shouldInterceptRequest` 的 CSS/JS/图片/字体/验证码子资源，以及 OAuth 授权确认或账密登录的 `POST` 首跳请求都会被拦截为空。
4. `pages`（`Navigation.kt:16-20`）仅收录 6 个路径，未覆盖移动端 ptlogin 常见跳转域（如 `ui.ptlogin2.qq.com`、`connect.qq.com`、`open.mobile.qq.com`、`qm.qq.com`）。
5. `LoginActivity.onDestroy`（`LoginActivity.kt:22-28`）只做了 `stopLoading -> removeView -> destroy`，尚未清理登录过程中产生的 `CookieManager` Cookie、`WebStorage`（DOM Storage）及缓存；且 `LoginActivity.kt:14-20` 当前仅构造无起始 URL、无会话与联网网关、回调为空的 `newLoginPlaceholder`（见 §4 实登闭环前置清单）。

### 1.2 证据与来源

#### (1) JavaScript 与 DOM Storage
- **【来源明示】** `YAQMC-Android`（GPL-3.0）[`OAuthActivity.kt:106-119`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L106-L119) 在孤立 OAuth WebView 中显式开启：
  - `javaScriptEnabled = true`
  - `domStorageEnabled = true`
  - 同时保持 `allowFileAccess = false`、`allowContentAccess = false`、`javaScriptCanOpenWindowsAutomatically = false`、`setSupportMultipleWindows(false)`、`mixedContentMode = MIXED_CONTENT_NEVER_ALLOW`、`safeBrowsingEnabled = true`、`cacheMode = LOAD_NO_CACHE`。
- **【来源明示】** Android [`WebSettings`](https://developer.android.com/reference/android/webkit/WebSettings) 官方文档明示 `javaScriptEnabled` 与 `domStorageEnabled` 默认均为 `false`。
- **【推断 / 风险判断】** 结合 `YAQMC-Android` 的显式开启配置及腾讯 `graph.qq.com` / `ptlogin2.qq.com` 前端表单与风控验证机制，全关 JS 与 DOM Storage 存在高概率导致真实登录页无法正常渲染、无法完成表单提交/风控验证或出现状态丢失循环的风险；具体页面表现待 K80 真机接入真实入口后实测确认（不在此提前断言必然白屏或特定报错）。

#### (2) Cookie、第三方 Cookie 与清理 API 语义
- **【来源明示】** `YAQMC-Android` [`OAuthActivity.kt:120-123,177-182,456-457`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L120-L123) 配置：
  - `CookieManager.getInstance().setAcceptCookie(true)`（一方 Cookie 开）；
  - `CookieManager.getInstance().setAcceptThirdPartyCookies(browser, false)`（第三方 Cookie 保持关闭）；
  - 启动 `loadUrl` 前等待 `removeAllCookies` 回调完成（不另调 `flush()`），仅在清理收尾（`cleanWebView()`）时在 `removeAllCookies` 基础上另调 `flush()`。
- **【来源明示】** Android [`CookieManager`](https://developer.android.com/reference/android/webkit/CookieManager) 与 [`WebStorage`](https://developer.android.com/reference/android/webkit/WebStorage) 官方文档：
  - `CookieManager.removeAllCookies(callback)` 为**异步执行**；
  - `WebStorage.getInstance().deleteAllData()` **没有**按尝试隔离的完成回调；
  - 二者在同进程内均属于 WebView 共享存储。
- **【推断】** 为何 `setAcceptThirdPartyCookies(browser, false)` 在移动端 QQ OAuth 中通常可行：
  1. 手机端优先加载移动端授权入口 `https://graph.qq.com/oauth2.0/authorize?display=mobile`（见 `YAQMC` [`oauth.rs:280-287`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs#L280-L287) 移动入口测试）；
  2. `graph.qq.com`、`xui.ptlogin2.qq.com`、`ssl.ptlogin2.qq.com`、`y.qq.com` 同属 `qq.com` 站点（eTLD+1），在 Chromium WebView 下属同站（same-site）；
  3. 潜在例外：若风控触发独立域名的滑块验证码（如 `captcha.gtimg.com` / `turing.captcha.qcloud.com`）且其 iframe 依赖跨站 Cookie，关闭第三方 Cookie 可能导致验证码反复失败——此项列为 K80 真机验证项，**首版提案默认保持 `false`**，仅在真机实证受阻后再专项复议。

#### (3) 主帧导航域名全集、POST 提交、子资源与 WebViewClient 边界
- **【来源明示】** `YAQMC`（GPL-3.0）[`oauth.rs:78-99`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs#L78-L99) 收录了 9 个 QQ OAuth 精确 HTTPS 主机及回调规则：
  - `https://graph.qq.com`
  - `https://connect.qq.com`
  - `https://openmobile.qq.com`
  - `https://open.mobile.qq.com`
  - `https://qm.qq.com`
  - `https://xui.ptlogin2.qq.com`
  - `https://ssl.ptlogin2.qq.com`
  - `https://ssl.ptlogin2.graph.qq.com`
  - `https://ui.ptlogin2.qq.com`
- **【来源明示】** `YAQMC-Android` [`OAuthActivity.kt:131-174,554-591`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L554-L591)：
  - 从 Intent 接收规则，对回调 URL 比对**完整路径**而非宽泛前缀；
  - 未覆写 `shouldInterceptRequest`，无子资源域名表，也未在 `shouldOverrideUrlLoading` 做 GET/POST 方法白名单（下文关于 `shouldInterceptRequest` 分支与方法限制的规则均属**本项目提案**）。
- **【来源明示】** Android [`WebViewClient`](https://developer.android.com/reference/android/webkit/WebViewClient) 官方文档关于拦截边界的硬约束：
  1. `shouldOverrideUrlLoading` **不接收 `POST` 请求**，也**不接收应用主动调用 `WebView.loadUrl()` 发起的导航**；
  2. `shouldInterceptRequest` **仅接收网络请求的首跳**（HTTP 3xx 重定向的后续跳不会再次回调），且不覆盖 `blob:`、`javascript:` 等非网络子资源；
  3. `onPageStarted` 仅在主帧开始加载时通知，**既不能保证在请求数据发送前拦截，也未承诺响应已到达或每一个重定向目标都必然获通知**；且 `WebView.stopLoading()` 只停止当前正在进行的加载，不能作为平台层必然阻止展示的硬保证。

### 1.3 结论与受控开启方案（T04 规格修订 —— 已落地，取代旧「全关 JS/DOM」口径）

> **落地状态（2026-12-21 验证轮 V3）**：本节规格修订已于提交 `5779205`（代码）与 `2eef70e`（单测）落地，正式规格及真页匿名静态分析证据见 [`docs/t04-webview-spec.md`](../docs/t04-webview-spec.md)。旧 E2「全关 JS / DOM Storage + `require(!javascript)` + 仅放行 GET 6 路径」口径已被正式取代。

**核心结论（风险判断 + 提案）**：当前 T04「全关 JS / DOM Storage + 仅放行 GET 6 路径」在真实腾讯 OAuth 页面上存在高概率无法渲染或无法提交表单的风险。建议按「最小放行面」修订 T04 规格：**受控开启 JS 与 DOM Storage、放宽主帧到 9 域精确 HTTPS 白名单、按 WebView API 边界分层落实方法限制与回调信任边界、继续死锁 JS 桥与本地访问，并补齐串行化的浏览器状态清理策略**。

#### (1) 方法限制与导航/请求拦截执行点（本项目提案）

因 Android `WebViewClient` API 存在上述硬边界，**禁止将无法由 API 保证的限制表述为硬保证**。提案将拦截拆分为四个明确执行点，并引入**「待加载目标（`pendingMainFrameTarget`）」与「已确认页面（`confirmedMainFramePage` + 单调 `pageToken`）」分离状态模型**，显式标出剩余风险：

- **页面来源状态机约束（贯穿执行点 A–D 与 §2.3 外跳）**：
  - `pendingMainFrameTarget` 仅记录已通过白名单校验、待加载的主帧目标，**不得作为回调消费或外跳拉起的合法页面来源**；
  - `confirmedMainFramePage` 仅在主帧白名单页面**实际进入并确认加载完成**（`onPageFinished` 且实际顶层 `view.url` 命中 9 域精确 HTTPS 白名单、期间无加载失败或失配）时建立，同时分配新 `pageToken`；
  - **即时作废规则**：一旦发生**页面变化**（新主帧导航开始或目标变更）、**加载失败**（`onReceivedError` / `onReceivedHttpError` / `onReceivedSslError` / 渲染进程异常）或**白名单失配**（执行点 D 收到非白名单 `url`），**立即清空 `confirmedMainFramePage`（置为来源不明）、作废旧页面来源，并立即关闭/取消任何在途外跳确认弹窗**；
  - **来源不明一律拒绝**：只要 `confirmedMainFramePage` 为空、未知或与当前实际顶层页（`view.url`）不一致，**拒绝消费任何回调，也拒绝弹出或执行任何外跳拉起**。

1. **执行点 A — 初始 `loadUrl` 校验（应用层前置门控）**：
   - 原因：`loadUrl()` 不触发 `shouldOverrideUrlLoading`。
   - 规则：仅允许在 `LoginMachine.state == AwaitingCallback` 且目标 URL 命中 9 域精确 HTTPS 白名单（`https`、默认端口、无 userinfo、无非法路径、长度 ≤ 8 KiB）时调用 `loadUrl()`；通过校验后**仅先清空旧 `confirmedMainFramePage` 并写入 `pendingMainFrameTarget`**，不得在加载确认前将其视为已确认来源。
2. **执行点 B — `shouldOverrideUrlLoading`（主帧 GET 导航、回调消费与子帧隔离）**：
   - 原因：接收用户/脚本触发的 `GET` 导航与自定义 scheme；**不接收 `POST`**。
   - 规则（严格顺序）：
     1. **回调候选识别（严禁前缀放行）**：凡 `host == "y.qq.com"` 且 `rawPath == "/portal/wx_redirect.html"` 的请求，全部视为回调候选。**仅当 `request.isForMainFrame == true`、`confirmedMainFramePage` 非空且与当前实际顶层页（`view.url`）一致并命中 9 域白名单，且完整通过本仓 `Navigation.kt:36-49` 的精确路径 + 唯一参数集（`login_type=1`、`surl=https://y.qq.com/`、`state`、`code`）+ `state` 校验时**，才以 `confirmedMainFramePage` 作为 `source` 交由 `LoginMachine.callback` 消费并阻断加载；**任何来源不明、校验失败、重复参数或来自子帧的回调候选一律直接拦下（返回 `true`），严禁放行进入普通页面或消费回调**。
     2. **受控外跳识别**：仅匹配单条 `wtloginmqq://ptlogin/qlogin` 规则（允许 `isForMainFrame == false`，但来源不明时直接拒绝；完整校验与用户确认见 §2.3）。
     3. **禁止子帧走通用 HTTPS 放行**：除上一步受控外跳外，对 `request.isForMainFrame == false` 的导航**一律不走通用 HTTPS 放行**（阻断非预期子帧顶层/导航逃逸；若 K80 真机实证腾讯 OAuth 存在必须通过子帧导航的特定场景，再按精确域单独评估，默认严格拦截）。
     4. **主帧白名单放行**：对 `request.isForMainFrame == true` 且 `method == "GET"`，仅放行命中 9 域精确 HTTPS 白名单的 URL，放行前**仅更新 `pendingMainFrameTarget` 并作废旧 `confirmedMainFramePage` 及在途外跳弹窗**（不提前确认来源）；其余一律阻断。
3. **执行点 C — `shouldInterceptRequest`（优先拒回调 + 主帧/非主帧分叉 + 方法限制，本项目提案）**：
   - 原因：弥补 `shouldOverrideUrlLoading` 不接收 `POST` 的缺口（仅限首跳）。
   - 分支规则（严格顺序）：
     1. **先行拒绝回调候选（不分主帧/非主帧）**：无论 `request.isForMainFrame` 为 `true` 或 `false`，凡命中回调候选路径（`host == "y.qq.com"` 且 `rawPath == "/portal/wx_redirect.html"`）的请求**一律优先拒绝**（直接返回空 `WebResourceResponse`），严禁主帧或任何子帧通过 `shouldInterceptRequest` 将回调请求发往网络。
     2. **主帧分支（`request.isForMainFrame == true`）**：仅放行 `method in setOf("GET", "POST")` 且 URL 命中 **9 域精确 HTTPS 白名单** 的请求；其余非白名单域或非 `GET`/`POST` 方法直接返回空 `WebResourceResponse`（**阻止首跳请求发往网络**）。
     3. **非主帧分支（`request.isForMainFrame == false`）**：在优先拒绝回调候选之后，仅放行 `scheme == "https"`、无 userinfo、URL 长度 ≤ 8 KiB 且 `method in setOf("GET", "POST", "HEAD", "OPTIONS")` 的非主帧请求（保障 CDN 样式、脚本与验证码拉取，避免脆弱的 CDN 域名硬编码）；拦截一切 `http:`、`file:`、`content:` 等非 `https` 外部资源（返空响应）。
   - **子帧识别限制与剩余风险**：Android `WebResourceRequest.isForMainFrame()` 对 `<iframe>` 子帧请求与普通页面子资源均可返回 `false`，API 层面**无法可靠辨别 iframe 子帧导航/表单 `POST` 与普通 HTTPS 子资源请求**。因此，执行点 C 在放行非主帧 HTTPS 请求时，**无法在网络层阻止页面内 iframe 向非白名单 HTTPS 域发起非回调 `POST`**（而 `shouldOverrideUrlLoading` 不接收 `POST`）；`blob:`、`javascript:`、`data:` 等非网络资源亦不必然经过 `shouldInterceptRequest`。上述均属平台 API 限制下的剩余风险，需配合主帧 9 域白名单、零 JS 桥、`MIXED_CONTENT_NEVER_ALLOW`、禁文件/内容访问、无持久会话与 120s 硬超时共同缓解。
4. **执行点 D — `onPageStarted` 兜底、来源作废与重定向剩余风险（降格为「尽力停止 + 实测目标 + 失败处置」）**：
   - **剩余风险**：`shouldInterceptRequest` 只看首跳，若白名单域名返回 `307`/`308`（保留方法）等跨域重定向指向非白名单域，Android WebView API **无法在数据发送前做网络层阻断**；同时 `onPageStarted` 未承诺覆盖每个重定向目标，`stopLoading()` 也只停止当前加载。
   - **应用层硬约束与尽力停止**：
     - `onPageStarted(view, url, ...)` 触发时，`url` 与 `view.url` 往往已是目标 URL，**绝不能把目标 URL 当作 `source` 传给 `LoginMachine.callback`**；
     - 无论 `url` 是否在白名单内，进入新主帧加载即标志页面变化，须先清空旧 `confirmedMainFramePage` 并关闭在途外跳弹窗；
     - 若 `url` 不在 9 域精确 HTTPS 白名单内：**应用层硬约束**为绝不消费回调、绝不拉起外跳，同时在收到失配通知时**尽力停止**（调用 `view.stopLoading()`）；
     - 若 `url` 在白名单内，仍仅记为 `pendingMainFrameTarget`，待 `onPageFinished` 且无加载错误且实际顶层 `view.url` 与之一致时，才确认更新 `confirmedMainFramePage` 与 `pageToken`。
   - **「不展示」实测目标与失败处置**：将「不展示非白名单目标内容」列为**实测目标**而非平台保证。若在真机/联调中出现**未观察到最终重定向跳通知**，或虽调用 `stopLoading()` 但**非白名单内容已显示**的情况，失败处置为：立即遮蔽/脱离当前 WebView（加载 `about:blank` 或销毁容器）、取消本次登录尝试（`LoginMachine.cancel(attemptId)`）并提示用户重试或转 T05 扫码，全程保持应用层不消费回调、不拉起外跳。
   - **必须纳入验收的三类用例**：
     - **用例 1（非白名单主帧 POST）**：白名单页向非白名单 HTTPS 目标发起主帧表单 `POST` → 由执行点 C 主帧分支拦截，验证目标为 **「阻止发送」**（本地/mock 端未收到请求，且页面不跳转）。
     - **用例 2（跨域保留方法重定向）**：白名单页发起请求并收到 `307`/`308` 重定向至非白名单 HTTPS 目标 → 明确不承诺阻止发送；验证**应用层硬约束**（不消费回调、旧来源与在途外跳弹窗作废）、收到失配通知时调用 `stopLoading()` **尽力停止**，并将「页面不渲染目标内容」作为**实测目标**记录结果，同时验证未观察到最终跳或内容已显示时的**失败处置**路径。
     - **用例 3（子帧 POST）**：① **子帧回调 POST**：iframe 向 `https://y.qq.com/portal/wx_redirect.html` 发起 `POST` → 由执行点 C 优先拒绝分支拦截，验证**阻止发送**且不消费回调；② **子帧非回调 HTTPS POST**：iframe 向非白名单 HTTPS 测试桩发起 `POST` → 验证并记录 API 无法辨别子帧与普通子资源的剩余风险边界，确认其不污染 `confirmedMainFramePage`、不消费回调、不放行任何子帧 GET 跳转。

#### (2) 受控放行面、继续死锁面与清理语义清单

| 类别 | 配置/规则项 | 建议值 | 理由 | 残留风险与缓解 |
|---|---|---|---|---|
| **受控放行** | `javaScriptEnabled` | `true` | 适配 ptlogin/OAuth 页面渲染、表单提交与跳转 | 禁 JS 桥不能消除页面内脚本读取 DOM 或向允许域外发数据的风险 → 通过主帧 9 域白名单、无持久会话、120s 硬超时与仅单次登录使用缓解 |
| **受控放行** | `domStorageEnabled` | `true` | 适配移动端 OAuth/ptlogin 前端中间状态 | 共享存储残留风险 → 见下方串行清理策略（不承诺零残留） |
| **受控放行** | `CookieManager.setAcceptCookie` | `true` | 适配 ptlogin 一方 Cookie 流程 | 共享存储残留风险 → 跨尝试清理门控：结束时等 `removeAllCookies` 回调后 `flush()` 并释放门控，启动前等门控及本次 `removeAllCookies` 回调完成，绝不持久化复用 |
| **受控放行** | 主帧导航与方法 | 9 域精确 HTTPS 源（拒绝显式 `:443`、无 userinfo、≤ 8 KiB）；`GET`/`POST` | 覆盖移动端/PC ptlogin2、OAuth 授权与 `check_sig` | 精确 host 匹配；跨域保留方法重定向不承诺阻止发送，收到失配通知时仅能尽力停止、应用层严禁消费回调，不展示列为实测目标并配失败处置（见执行点 D） |
| **受控放行** | 非主帧与子资源加载（`shouldInterceptRequest`） | 先行拒绝回调候选，再放行合法 `https://` 非主帧请求（`GET`/`POST`/`HEAD`/`OPTIONS`）；拦截非 `https` | 避免脆弱的 CDN 域名硬编码 | `isForMainFrame == false` 无法辨别 iframe 与普通子资源，存在非回调子帧 HTTPS POST 剩余风险；`blob:`/`javascript:` 不经此回调，配合 `MIXED_CONTENT_NEVER_ALLOW` 与零本地访问缓解 |
| **受控放行** | `useWideViewPort` | `true` | 移动端登录页 viewport 适配 | 仅布局属性 |
| **继续死锁** | `javascriptBridge`（`addJavascriptInterface`） | 严禁注册 + 移除 `searchBoxJavaBridge_` / `accessibility` / `accessibilityTraversal` | 杜绝 JS → 原生代码执行面 | 仅阻断原生桥，不消除页面内脚本本身风险 |
| **继续死锁** | `allowFileAccess` / `allowContentAccess` | `false` / `false` | 禁止读取本地文件与 ContentProvider | 防止本地数据外泄 |
| **继续死锁** | `mixedContentMode` + TLS 错误处理 | `MIXED_CONTENT_NEVER_ALLOW` + `onReceivedSslError` 强制 `cancel()` | 杜绝降级加载明文 HTTP 与忽略证书错误 | 防止中间人注入 |
| **继续死锁** | `javaScriptCanOpenWindowsAutomatically` / `setSupportMultipleWindows` | `false` / `false` | 禁止弹窗与多窗口逃逸 | 防止跳出受限容器 |
| **继续死锁** | `setAcceptThirdPartyCookies` | `false`（默认保持关闭） | 最小权限原则，同站 `*.qq.com` 无需三方 Cookie | K80 实测验证码若受阻再专项复议 |
| **继续死锁** | `setGeolocationEnabled` / `setWebContentsDebuggingEnabled` | `false` / `false`（Release 恒关） | 禁止定位暴露与 WebView 远程调试 | 防止凭据页面被 DevTools 读取 |
| **继续死锁** | `safeBrowsingEnabled` / `cacheMode` / `DownloadListener` | `true` / `LOAD_NO_CACHE` / 下载即 `stopLoading()` | 阻断钓鱼页、减少 HTTP 缓存落盘、禁文件下载 | 降低风险（不承诺系统层绝对零落盘） |
| **继续死锁** | `FLAG_SECURE` + `excludeFromRecents="true"` | 强制开启 | 防止截屏/录屏与最近任务缩略图泄漏 | 已在 `LoginActivity` 开启 `FLAG_SECURE`，清单补 `excludeFromRecents="true"` |

#### (3) 清理语义与并发边界（不承诺零残留）

鉴于 `CookieManager.removeAllCookies` 异步执行且 `WebStorage.deleteAllData()` 无按尝试隔离的完成回调，提案**不承诺绝对零落盘或零残留**，而采用以下工程化串行清理与失效守卫：

1. **共享存储使用范围**：`CookieManager` 与 `WebStorage` 属同进程 WebView 全局共享存储；当前应用仅 `LoginActivity` 使用 WebView，无其他 WebView 模块共享。
2. **跨尝试清理门控与串行完成顺序（不可依赖 `removeAllCookies(null)` + `flush()` 的调用序）**：
   - **API 限制**：`CookieManager.removeAllCookies(callback)` 为异步执行，传 `null` 没有完成信号；`CookieManager.flush()` 只保证将当前可访问的 Cookie 写入持久存储，不能证明前一次异步删除已经结束。仅靠主线程排队调用或下一次启动时的删除回调，均无法证明上一次结束清理已完成。
   - **跨尝试清理门控（`cleanupGate`）**：在进程内维护跨 `LoginActivity` 实例、跨尝试的异步清理门控：
     - **结束 / 取消 / `onDestroy` 时**：① 立即使当前 `attemptId` 绑定的所有**业务回调**失效，依次执行 `stopLoading()` → `clearHistory()` → `clearCache(true)` → `clearFormData()` → `removeView()` → `destroy()`；② 占住跨尝试清理门控，调用 `WebStorage.getInstance().deleteAllData()` 与**带非空回调**的 `CookieManager.removeAllCookies { ... }`，**等待本次结束删除回调返回后**再执行 `CookieManager.flush()` 完成收尾并**释放门控**，放行下一次登录启动（对比参考端 `OAuthActivity.kt:456-457` 的无回调收尾，本提案补齐可等待的完成信号）。
     - **启动前**：新登录进入 `LoginActivity` 时，须**先等待跨尝试清理门控释放**（若上一次结束清理尚在进行），门控放行后再执行本次启动前清理——参照 `YAQMC-Android`（`OAuthActivity.kt:177-182`）先调用 `WebStorage.getInstance().deleteAllData()` 与 `CookieManager.getInstance().removeAllCookies { ... }`，**等待本次 `removeAllCookies` 回调返回且校验页面未销毁、当前 `attemptId` 仍有效后**，再执行初始 URL 校验与 `loadUrl()`（启动前不额外阻塞 `flush()`）。
     - **`WebStorage` 边界**：因 `WebStorage.deleteAllData()` 无完成回调，继续按「尽力清理」处理，不承诺绝对零残留。
3. **页面失效与清理完成信号解耦**：
   - 所有业务异步回调（启动前 `removeAllCookies` 后的 `loadUrl` 触发、WebView 导航回调、外跳确认回调、后台兑换线程）均绑定不可变 `attemptId` 与 Activity 存活标记；一旦页面销毁或尝试已结束，迟到的**业务回调**立即丢弃，不得再触发 `loadUrl`、`startActivity` 或状态机转移。
   - **关键区分**：页面失效**只禁止旧业务回调**；结束清理的 `removeAllCookies` 完成信号由独立于 Activity 生命周期的跨尝试门控持有，**即使旧页面已销毁仍须能够到达并释放门控**，防止后续重入永久挂起。
4. **验收用例（延迟旧删除回调并立即重入）**：通过测试桩拦截/延迟旧尝试结束时的 `removeAllCookies` 回调，并在回调尚未返回前立即重入 `LoginActivity` 发起新登录——验证：① 旧页面业务回调已彻底失效、不触碰新尝试；② 新尝试在清理门控处挂起等待，直到旧结束删除回调到达、执行 `flush()` 收尾并释放门控后，才开始新尝试的启动前清理与 `loadUrl()`；③ 门控不会因旧 Activity 已销毁而死锁。
5. **进程重启前置清理**：即便上次进程被系统强杀导致 `onDestroy` 未执行，由于每次进入 `LoginActivity` 启动登录前均强制执行「启动前清理」流程，可在冷启动后首次加载前先行清理历史共享状态。
6. **与 T03（`AccountVault` / `LoginMachine`）的严格隔离**：浏览器清理**绝不触碰 `AccountVault` 中已提交的凭据，也不得自行推进 `generation`**；退出登录、切号或转 T05 扫码后，旧请求或迟到兑换回调受 `LoginMachine.callback` 的兑换前代次检查与 `AccountVault.login` 的提交守卫拦截，不得提交凭据或清掉新会话（无需修改 T03 存储格式）。

#### (4) T04 规格修订提案（对照现代码逐条 Diff）

| 位置 | 现冻结规格（E2） | 建议修订（提案） |
|---|---|---|
| `Navigation.kt:6-14` `WebViewRestrictionSpec` | `javascript: Boolean = false` 且 `init` 强制 `require(!javascript)`；未建 `domStorage`、`thirdPartyCookies` 字段 | 允许 `javascript: Boolean = true`、`domStorage: Boolean = true`；继续 `init` 强制 `require(!fileAccess && !contentAccess && !mixedContent && !debugging && !javascriptBridge && !thirdPartyCookies)` |
| `Navigation.kt:16-20` `pages` | 仅 6 个精确 `host + rawPath` | 扩展为 9 域精确 HTTPS 主机白名单（`graph.qq.com`、`connect.qq.com`、`openmobile.qq.com`、`open.mobile.qq.com`、`qm.qq.com`、`xui.ptlogin2.qq.com`、`ssl.ptlogin2.qq.com`、`ssl.ptlogin2.graph.qq.com`、`ui.ptlogin2.qq.com`），保留 `https`、拒绝显式 `:443`、无 userinfo、拒绝路径穿越与非法编码、URL 上限 8 KiB（同步在 `LoginMachineTest.kt:44-53` 确认显式 `:443` 与异常路径负例回归保留） |
| `Navigation.kt:36-49` `callbackCode` | 精确路径 + 唯一参数集 + `state` 校验；用 `URLDecoder.decode` 解析查询串（会把裸 `+` 转为空格）；拒绝 `#fragment` | **保留精确路径、唯一参数集、非重键与 `state` 校验（禁止前缀放行）**；建议防御性改用严格百分比解码避免把 `code` 中可能的裸 `+` 误转为空格（注：`YAQMC-Android` `oauth-url-policy.tsv:16` 仅证参考端接受 `#fragment`，未证明线上必现裸 `+`；是否容忍可选 `#fragment` 待 K80 脱敏布尔值核验后再定，默认继续拒绝） |
| `LoginWebView.kt:14-32` `applyRestrictions` | `javaScriptEnabled = false`、`domStorageEnabled = false`、未设 `safeBrowsingEnabled`、`setAcceptCookie(true)`、`DownloadListener` | 启用 `javaScriptEnabled = spec.javascript`、`domStorageEnabled = spec.domStorage`、`safeBrowsingEnabled = true`、`useWideViewPort = true`、`CookieManager.setAcceptCookie(true)`、`setDownloadListener { stopLoading() }`，补 `onReceivedSslError` 强制 `cancel()` |
| `LoginWebView.kt:36-47` `LoginClient` | `shouldOverrideUrlLoading` 仅主帧 GET 放行 6 路径；`shouldInterceptRequest` 仅放行 GET 6 路径 | 按 §1.3(1) 执行点 A/B/C/D 重构：区分 `pendingMainFrameTarget` 与 `confirmedMainFramePage`（页面变化/失败/失配即作废，来源不明拒绝消费或外跳）；严禁回调前缀放行与子帧通用 HTTPS 放行；`shouldInterceptRequest` 先拒回调候选再分主帧/非主帧并声明子帧识别限制；`onPageStarted` 收到失配通知时仅尽力停止（不以目标充当来源，不消费回调，不展示列为实测目标并配失败处置） |
| `LoginActivity.kt:22-28` + `AndroidManifest.xml` | 仅 `stopLoading/removeView/destroy`；未清理 Cookie/WebStorage；清单未设 `excludeFromRecents` | 按 §1.3(3) 补跨尝试清理门控（等待结束删除回调后 `flush()` 收尾并放行下次启动；页面失效只禁旧业务回调、清理完成信号仍释放门控；`WebStorage` 尽力清理）；清单对 `LoginActivity` 补 `android:excludeFromRecents="true"` 与 `android:launchMode="singleTop"` |

### 1.4 待真机验证项与脱敏采证规则（REDMI K80）

**字段级脱敏记录规则（适用于本节、§2.4 及所有真机错误/诊断日志）**：
- **仅允许记录**：已知域名（host）、路径类别（如 `authorize` / `xlogin` / `check_sig` / `wx_redirect` / `qlogin` / `other`）、HTTP 方法、帧类型（`mainFrame` / `subFrame`）、手势标志（`hasGesture`）、规则匹配结果（白名单命中 / 回调校验结果 / 外跳匹配 / 拦截原因）。
- **特殊特征仅记布尔值**：回调 `code` 是否含裸 `+` 号、回调 URL 是否带 `#fragment`，**只记录 `true`/`false`**。
- **严禁记录或保存**：任何完整 URL、查询串（query string）、外跳参数、Cookie 值、或带票/含账号信息的截图与录屏；所有错误日志遵循同等脱敏规则。

验证项：
1. **移动端入口渲染**：在完成 §4 实登前置接线后，加载移动端授权入口，按脱敏规则记录首屏加载结果与是否出现白屏/控制台致命错误。
2. **实际跳转域名观测**：按脱敏规则仅记录每跳的已知域名、路径类别、方法与匹配结果，核对是否超出 9 域白名单。
3. **第三方 Cookie 与验证码**：在 `setAcceptThirdPartyCookies(view, false)` 下走通一次账密登录与风控滑块验证；若受阻，仅记录受阻域名与失败类别作为复议依据。
4. **回跳特征与来源核验**：核对最终回跳 `wx_redirect.html` 时 `confirmedMainFramePage` 非空、与实际顶层页一致且在 9 域白名单内，并仅以布尔值记录 `code` 是否含裸 `+` 与 URL 是否带 `#fragment`。
5. **方法限制、子帧与重定向验收用例**：通过本地测试桩验证 §1.3(1) 三类用例——「非白名单主帧 POST（验证阻止发送）」、「跨域 `307`/`308` 保留方法重定向（验证应用层不消费回调、收到失配通知时尽力停止、不展示实测目标及失败处置）」与「子帧 POST（验证子帧回调 POST 阻止发送、记录非回调子帧 HTTPS POST 限制且不污染来源/不消费回调）」。
6. **清理门控与重入验证**：登录成功或中途取消关闭 `LoginActivity` 后再次进入，确认未自动带出上次登录态；并通过测试桩验证「延迟旧结束删除回调并立即重入」（旧业务回调失效、新尝试在门控处等待至旧删除回调释放门控、不因旧页销毁死锁）；同时验证 T03 联测项（清理不破坏已提交凭据、不推进代次、旧请求不干扰新会话）。

---

## 二、研究 2：`wtloginmqq://` 外跳

### 2.1 问题现状

当前 T04（`LoginWebView.kt:36-41`、`Navigation.kt:16-33`）仅允许 `https://` 主帧导航，未定义任何自定义 scheme 外跳规则。在手机端加载 QQ 移动授权页并点击「QQ 一键登录」时，**存在**外跳被拦截而无法拉起已安装 QQ 客户端的风险（可能表现为页面无响应或浏览器报错如 `ERR_UNKNOWN_URL_SCHEME`，具体现象待真机接入后确认，当前离线占位态尚无实机报错记录）。

### 2.2 证据与来源

#### (1) 触发时机与 URL 形态
- **【来源明示】** `YAQMC` [`oauth.rs:101-110`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs#L101-L110) 与 `YAQMC-Android` [`OAuthActivity.kt:204-240,531-545`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L204-L240) 及 `OAuthUrlPolicyTest.kt` 明示：
  - **URL 形态**：仅单条外跳规则，精确匹配 `scheme = "wtloginmqq"`、`host = "ptlogin"`、`path = "/qlogin"`（不含 `userinfo`、`port`、`fragment`）。
  - **触发载体（关键细节）**：`OAuthActivity.kt:204-206` 明确注释——腾讯移动端 QQ 登录通过隐藏 `<iframe>` 发出 `wtloginmqq://ptlogin/qlogin`（即 `shouldOverrideUrlLoading` 收到的 `request.isForMainFrame == false`）。若在匹配外跳规则前先以 `!request.isForMainFrame` 阻断，一键登录外跳会被静默拦下。
  - **目标包名**：按序尝试 `com.tencent.mobileqq`（手机 QQ）与 `com.tencent.tim`（TIM）。

#### (2) 主流实现、回跳路径与包可见性
- **【来源明示】** `YAQMC-Android` [`OAuthActivity.kt:227-240`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L227-L240) 的拉起方式：
  - 按序遍历 `["com.tencent.mobileqq", "com.tencent.tim"]`；
  - 构造 `Intent(Intent.ACTION_VIEW, uri)`，附加 `Intent.CATEGORY_BROWSABLE` 并显式 `setPackage(packageName)`；
  - 直接 `startActivity(external)`，捕获 `ActivityNotFoundException` 与 `SecurityException` 后尝试下一个包名；全部失败则弹出轻量提示并保持当前 WebView 登录态。
- **【来源明示】** `YAQMC-Android` [`AndroidManifest.xml:15-17`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/AndroidManifest.xml#L15-L17) 中 `OAuthActivity` 保持 `android:exported="false"`，未注册外部自定义 scheme 回调。（注：参考仓中 `OAuthBrowserSession.kt` 属可选浏览器 Cookie 交接机制，不能用以推证 QQ 客户端必然自动回跳。）
- **【推断】** 回跳路径机制：用户通过 `wtloginmqq://ptlogin/qlogin` 切入手机 QQ 并点击确认后，手机 QQ 完成服务端确认并关闭自身授权页，Android 任务栈回到调用方 `LoginActivity`；随后 WebView 内 ptlogin2 前端继续轮询并由主帧跳转至 `https://y.qq.com/portal/wx_redirect.html`，仍由既有 `LoginMachine.callback` 收口，无需将 `LoginActivity` 设为 `exported="true"`。此切回行为属工程推断，须在 K80 上实测确认。
- **【来源明示】** Android 11+（API 30+）[包可见性用例文档](https://developer.android.com/training/package-visibility/use-cases)：直接 `startActivity(intent)` 调起对方已导出组件**不需要** `<queries>`；仅当前置调用 `resolveActivity()` 等查询 API 时才需要包可见性声明。在本项目中，若未来确需前置检测安装状态，采用精准 `<queries>`（仅列 `com.tencent.mobileqq` 与 `com.tencent.tim`，不用 `QUERY_ALL_PACKAGES`）属于**本项目最小权限选择**，而非平台唯一方案。

#### (3) 安全考量与信任边界
1. **任意 App 抢注同 scheme 与包名签名的信任边界**：
   - 隐式 `Intent(ACTION_VIEW, uri)` 不设 `setPackage` 会导致任意声明 `wtloginmqq` 的第三方 App 参与竞争或接管，窃取 `qlogin` 参数；显式拒绝 `intent://` scheme 可防组件重定向。
   - **重要边界**：`Intent.setPackage("com.tencent.mobileqq" / "com.tencent.tim")` 只能排除异名应用，**不能证明设备上该包名对应的安装包签名属于腾讯官方**（如 Root/侧载/改包场景）。
   - **信任前提与校验策略**：首版提案的信任前提为**测试机/自用机仅从官方渠道安装 QQ/TIM、无同包名改包**；若后续需消除该前提，可在 `startActivity` 前增加 `PackageManager` 签名证书 SHA-256 指纹白名单校验（登记为可选加固策略，需维护官方签名指纹）。
2. **隐藏 iframe 发起帧身份不可证明与每次确认策略**：
   - `WebResourceRequest` 不暴露子帧的发起源（origin），**任意加载在页面中的 HTTPS 子帧理论上都可能发出 `wtloginmqq://` 请求，顶层 `view.url` 在白名单内无法证明发起帧身份**。
   - 因此，全篇统一为 **「每次外跳均需用户确认」**（不再区分首次/后续）：
     - **防重复弹窗与即时作废**：同一时刻只允许存在一个外跳确认弹窗（以状态标志/弹窗引用去重，弹窗打开期间忽略重复外跳触发）；弹出前若 `confirmedMainFramePage` 为空或与实际顶层页不符（来源不明），**直接拒绝弹出与拉起**；弹窗创建时绑定原页面标识（`confirmedMainFramePage` + `pageToken`），期间一旦发生页面变化、加载失败或白名单失配，立即关闭弹窗并作废旧确认；
     - **确认时原子复查**：用户点击「继续」准备调用 `startActivity` 前，必须原子复查五项条件——① **实际顶层页与原页面绑定一致**：当前 WebView 实际顶层页（`view.url`）与 `confirmedMainFramePage` 均非空、同在 9 域精确 HTTPS 白名单内且匹配弹窗绑定时的原页面与 `pageToken`（来源不明一律拒绝）、② **等待态**：`LoginMachine.state == AwaitingCallback`、③ **尝试 ID 与页面存活**：当前 `attemptId` 未变更且页面未销毁、④ **期限**：未超 `deadline`（120s 期限）、⑤ **代次**：`AccountVault` 代次（`generation`）未变化；任一不符即取消拉起。
3. **伪造回跳防护**：
   - `LoginActivity` 维持 `android:exported="false"`；
   - 回跳仍完全收口于 `LoginMachine.callback` 的 5 重校验（`attemptId` 一次消费、`AwaitingCallback`、`120s` 超时、`allowedPage(source)`、`state` 一致性）及 `AccountVault` 代次守卫。

### 2.3 结论与外跳处理规则（决策层已落地，系统 Intent 拉起待 K80 验）

> **落地状态（2026-12-21 验证轮 V3）**：`wtloginmqq://ptlogin/qlogin` 规则校验、结构化决策（待确认 / 单弹窗去重拦截 / 来源不明拒绝）及 5 项原子复查逻辑已于提交 `5779205` / `2eef70e` 落地（见 [`docs/t04-webview-spec.md`](../docs/t04-webview-spec.md)）；系统 `startActivity` 拉起与弹窗 UI 留待 K80 真机验证阶段接线。

| 维度 | 提案规则 |
|---|---|
| **允许的外跳白名单（全集）** | 仅 1 条规则：`scheme = "wtloginmqq"`、`host = "ptlogin"`、`path = "/qlogin"`；拒绝 `userinfo`、非空 `port`、`fragment`；URL 总长上限 `8 KiB`、禁止控制字符；显式禁止 `http`/`https`/`intent` 进入外跳规则集 |
| **目标包名白名单与信任前提** | 仅 `["com.tencent.mobileqq", "com.tencent.tim"]`（按序尝试，强制 `Intent.setPackage` + `CATEGORY_BROWSABLE`）；信任前提为官方渠道安装包，可选加固为 `PackageManager` 签名指纹校验 |
| **生效前提（仅登录流程内）** | ① `LoginMachine.state == AwaitingCallback`；② `confirmedMainFramePage` 非空、与当前实际顶层页（`view.url`）一致且命中 9 域精确 HTTPS 白名单（来源不明直接拒绝）；③ 允许 `shouldOverrideUrlLoading` 中子帧命中外跳规则，但**禁止子帧借此走通用 HTTPS 放行** |
| **用户确认策略（统一口径）** | **每次**外跳均弹出轻量确认对话框（含「继续 / 留在网页」）；单弹窗去重，页面变化/失败/失配时立即关闭并作废旧确认；点击「继续」时复查 **实际顶层页与原页面绑定、等待态、尝试 ID、期限、代次** 五项（来源不明一律拒绝）后才执行 `startActivity` |
| **回跳校验点** | 不新增 exported Activity 或自定义回跳 scheme；回归原 WebView 后由主帧精确路径 `https://y.qq.com/portal/wx_redirect.html` 触发 `LoginMachine.callback` 全套校验 |
| **失败兜底** | 捕获 `ActivityNotFoundException` 与 `SecurityException`（含未安装或系统策略拒绝），**不取消当前登录会话**，弹出提示「无法打开 QQ 或 TIM，可直接在当前页面使用账密登录，或返回改用 QQ 音乐 App 扫码登录」 |
| **清单声明** | 直接 `startActivity` 可零 `<queries>`；若后续需前置检查安装状态，本项目选择在 `app/src/main/AndroidManifest.xml` 仅加精准 `<queries>` 包名声明（`com.tencent.mobileqq`、`com.tencent.tim`） |

### 2.4 待真机验证项（REDMI K80，遵循 §1.4 脱敏规则）

> 严格执行 §1.4 脱敏规则：不记录完整外跳 URL、查询串、参数 `p=` 或带票截图，仅记录域名/路径类别、帧类型、`hasGesture`、匹配结果与异常类型。

1. **隐藏 iframe 触发实测**：在 K80（已装手机 QQ）点击「一键登录」，仅记录匹配结果为 `qlogin`、`isForMainFrame` 与 `hasGesture()` 布尔值，以及防重复弹窗行为。
2. **切回路径实测**：在手机 QQ 确认后，验证是否自动返回 `LoginActivity` 并由 WebView 主帧继续跳转到 `wx_redirect.html`（而非唤起系统浏览器断链）。
3. **HyperOS 跨应用跳转策略**：验证澎湃 OS 对 `startActivity(setPackage("com.tencent.mobileqq"))` 是否触发 `SecurityException` 或后台返回限制。
4. **失败兜底验证**：在无 QQ/TIM 或模拟抛 `ActivityNotFoundException`/`SecurityException` 时，验证页面保持可用、提示文案准确、可继续网页账密登录或转 T05 扫码。

---

## 三、研究 3：歌词 `crypt=1` 线上细节

### 3.1 问题现状

当前 T02 DTO（`data/src/main/kotlin/my/elyms/music/data/protocol/Wire.kt:88-99`）的 `Lyrics` 请求体**未包含 `crypt` 字段**（仅含 `songId`/`songMid`/`qrc`/`trans`/`roma`/`type`/`lrc_t`/`qrc_t`/`trans_t`/`roma_t`/`needSingingAnnotations`），`LyricPayload` 仅声明了 `lyric`/`trans`/`roma` 字符串字段，尚未定义解码链。

### 3.2 证据与来源

#### (1) 参考仓源码事实
- **【来源明示】** `QQMusicApi`（GPL-3.0）[`modules/lyric.py:43-55`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/modules/lyric.py#L43-L55) 请求体固定传 `"crypt": 1`；[`models/lyric.py:45-53`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/models/lyric.py#L45-L53) 对 `lyric`、`trans`、`roma`、`singingAnnotationsLyric` 四个非空字符串字段统一执行 `qrc_decrypt`。
- **【来源明示】** `yakult`（MIT）[`playLyricTranslation.ts:7-9,31-50`](https://github.com/yakult-green-tea/qq-music-api/blob/6262cf0288a6e6934d5ca3f557cf4125090fc3b3/src/services/music/playLyricTranslation.ts#L7-L50) 注释记录了 `GetPlayLyricInfo` 在 `crypt: 0` 下主字段仍为密文、`trans` 为 Base64 LRC 的现象——这一注记与下表 `songId=496097762, crypt=0, qrc=1` 行（主字段 `lyric` 仍为 Hex 密文、`trans` 为 Base64）的观察一致；而形态不同的是下表 `songId=100, crypt=0, qrc=0` 行（该行 `lyric` 实返 Base64）。同时需注意该文件 `31-50` 行实际请求参数为 `songMID`、`type=0`、`qrc=0`（与下文 `songId`、`type=1` 及不同曲目/开关的条件均不相同），因此**不得作同条件矛盾对比或因果推断**，仅作旁证参考，不作为通用协议保证。

#### (2) 2026-12-21 匿名公开探测：逐样本观察（已脱敏）
- **【单样本观察】** 本次匿名公开探测条件（全部非敏感参数）：
  - **网关与方法**：`POST https://u.y.qq.com/cgi-bin/musicu.fcg`，无任何凭据/Cookie；
  - **`comm`**：`{"ct": 19, "cv": 2111}`；
  - **`req_0`**：`module = "music.musichallSong.PlayLyricInfo"`，`method = "GetPlayLyricInfo"`；
  - **公共 `param`**：`trans = 1`、`roma = 1`、`type = 1`、`lrc_t = 0`、`qrc_t = 0`、`trans_t = 0`、`roma_t = 0`；
  - **变化参数**：显式传入 `crypt`（`1` 或 `0`，**未测省略 `crypt` 字段的对照**）与 `qrc`（`1` 或 `0`）；样本取自 `QQMusicApi/tests/test_lyric.py` 中的公开 `songId`（本次纳入下表记录 2 首：`496097762` 与 `100`；两组 `qrc` 开关使用了不同歌曲，亦未列入第三首 `4835784` 的交叉对照）。

| 样本与显式请求参数 | 响应 `data.crypt`（实返） | 响应 `data.qrc`（实返） | `data.lyric`（实返形态） | `data.trans`（实返形态） | `data.roma`（实返形态） |
|---|---|---|---|---|---|
| `songId=496097762`, `crypt=1`, `qrc=1` | `1`（int） | `1`（int） | Hex 密文（6944 chars）→ 解密后 **QRC-XML**（6322 chars） | Hex 密文（1888 chars）→ 解密后 **LRC**（1352 chars） | Hex 密文（4096 chars）→ 解密后 **QRC-XML**（4031 chars） |
| `songId=100`, `crypt=1`, `qrc=0` | `1`（int） | `0`（int） | Hex 密文（2304 chars）→ 解密后 **LRC**（2377 chars） | 空字符串 `""`（键存在、值为空串） | 空字符串 `""`（键存在、值为空串） |
| `songId=496097762`, `crypt=0`, `qrc=1` | `0`（int） | `1`（int） | Hex 密文（6944 chars）→ 解密后 **QRC-XML** | **Base64**（3120 chars）→ UTF-8 **LRC**（1352 chars） | Hex 密文（4096 chars）→ 解密后 **QRC-XML** |
| `songId=100`, `crypt=0`, `qrc=0` | `0`（int） | `0`（int） | **Base64**（4176 chars）→ UTF-8 **LRC**（2377 chars） | 空字符串 `""`（键存在、值为空串） | 空字符串 `""`（键存在、值为空串） |

- **收窄后的观察结论与边界**：
  1. **【单样本观察】** 上述 4 组响应中，`data.crypt` 与 `data.qrc` 均为整数标志（`0`/`1`），正文位于 `data.lyric`、`data.trans`、`data.roma`；请求 `trans=1`/`roma=1` 不保证有内容返回（`songId=100` 实返空字符串 `""`，而非键缺失）。
  2. **【单样本观察】** 在 `songId=496097762` 上，即使显式传 `crypt=0`（且 `qrc=1`），`lyric` 与 `roma` 仍为 Hex 密文而 `trans` 为 Base64；显式传 `crypt=1` 时该样本三字段均为 Hex 密文。
  3. **【不得越界推断】** 以上仅证明这 2 首样本在显式 `crypt=0/1` 下的响应表现——**不得据此断言省略 `crypt` 时的服务端默认行为、任意曲目的固定返回形态、或 `trans` 永远非 QRC-XML**。因此在 T16-B 工程实现中，**必须按字段独立探测编码形态并独立降级**（而非依赖响应标志硬假设）。

#### (3) 解密链准确步骤与算法事实
- **【来源明示】** 经 **`QQMusicApi`**（GPL-3.0，[`algorithms/__init__.py`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/algorithms/__init__.py) 与 [`algorithms/tripledes.py`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/algorithms/tripledes.py)）与 **`QMusicWatch`**（Apache-2.0，[`QqQrcDecoder.kt`](https://github.com/huanghao897/QMusicWatch/blob/e9886064c440aac44e92003f633d6017b0dd91eb/app/src/main/java/com/ronan/qmusicwatch/lyrics/QqQrcDecoder.kt)，其 `THIRD_PARTY.md` 注明适配 MIT 许可的 `wangqr/QQMusicDES`）**两份独立底层源码实现互证**（注：`YAQMC` [`qmapi/lyric.rs:31-33`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qmapi/lyric.rs#L31-L33) 委托外部依赖处理解密，不计作第三份独立底层实现，仅参考其调用封装与不可读正文拒显测试），并结合本次脱敏样本解码验证，解码链参数与证据等级如下：

| 步骤 | 算法 / 规范 | 准确参数与关键差异 | 证据等级 |
|---|---|---|---|
| **1. Hex 解码** | 十六进制字符串 → `ByteArray` | 去首尾空白；校验输入长度上限、非空、长度为 **16 的倍数**（8 字节 DES 块）、字符全属 `[0-9a-fA-F]` | 来源明示（`QMusicWatch` / `QQMusicApi`）+ 本项目输入限长提案 |
| **2. QQ 定制 Triple-DES** | **非标准 3DES（ECB 模式）** | **不可直接调用 JDK/JCE `DESede/ECB/NoPadding`**。三处定制差异：① S2[23]=`15`（标准为 `5`）、S4[53]=`10`（标准为 `0`）；② PC-2 后 24 位（D 半部）索引偏移比标准 DES 错位 1 位；③ 64 位输入与密钥按 32 位小端字打包取位 | 来源明示（`QQMusicApi`、`QMusicWatch` 两份独立实现互证） |
| **2a. 密钥与级联方向** | 24 字节静态公开密钥，**DED 解密序** | `K1 = "!@#)(*$%"`（8B）、`K2 = "123ZXC!@"`（8B）、`K3 = "!@#)(NHL"`（8B）；对每个 8 字节块独立依次执行 **`DES_Decrypt(K3)` → `DES_Encrypt(K2)` → `DES_Decrypt(K1)`** | 来源明示（两份独立实现互证 + 脱敏公开样本解码成功） |
| **2b. 块填充与终止** | 无 PKCS#7 去填充，依赖 zlib 流终止 | 解密后直接送入 zlib `inflate`，由 zlib 流结束标记终止读取（不在此断言服务端具体的尾部填充实现） | 来源明示（参考实现做法）+ 推断（尾字节由 zlib 流忽略） |
| **3. Zlib 解压** | 标准 RFC 1950 zlib `inflate` → UTF-8 | 必须采用**有界流式解压**（如 `QMusicWatch` 设输出上限 `2_000_000` 字符）防 zlib zip-bomb OOM；解码为 UTF-8 并移除可选 BOM（`\uFEFF`） | 来源明示（`QMusicWatch` 上限做法）+ 本项目安全要求 |
| **4. 回退与守卫** | Base64 回退 + 可读性校验 + 独立降级 | 当某字段非合法 Hex 时，按严格 Base64 → 严格 UTF-8（`CodingErrorAction.REPORT`）解码；拒绝含非空白控制字符的不可读二进制，**按 `lyric`/`trans`/`roma` 字段独立降级**，禁止向 UI 透出密文乱码 | 来源明示（`QMusicWatch/LyricPayload.kt`、`YAQMC/qmapi/lyric.rs` 拒显测试）+ 本项目独立降级提案 |

### 3.3 解码在分层中的归属论证（供协调者终审）

- **明确结论**：QRC 歌词解码归属 **`:data` 模块（T16-B 后端「歌词数据获取与解码」，Codex 主责 / agy 复核）**；纯 Kotlin 实现作为**待批选型提案**（无原生 FFI 依赖），**与 `DECISION.md` 的「音频解密不自研」不冲突**。
- **依据**：
  1. **`DECISION.md` 原文语境明确**：`DECISION.md` 的「解密层是首版必备件 / 解密不自研」针对的是 F0M0/AIM0 加密音频流与随机拖动（seek）所需的 QMC 音频解密层（走既有 `:rust-bridge` FFI，继续坚持不自研）。
  2. **`DIVISION-AMENDED.md:43` 分层已定**：明确将「目录与歌词数据的获取与解码」划归后端 `:data`，T16-B 范围明文包含歌词解码、时间轴数据模型与缺词降级标记。
  3. **边界隔离**：将歌词文本解码留在 `:data` 可保持 `:rust-bridge` 的「3 函数纯音频解密 JNI 契约」纯粹，不让音频 FFI 模块承担文本协议职责。
  4. **许可证合规**：算法规范可参照 MIT 许可的 `wangqr/QQMusicDES`（保留归属/致谢说明）或参考 Apache-2.0 的 `QMusicWatch` 思路独立编写，严禁从 GPL-3.0 的 `QQMusicApi`/`YAQMC` 复制源码。

### 3.4 测试向量方案与正确性判定标准

#### (1) 测试向量分级策略（零版权歌词入库）
1. **离线单测向量（可入库、无版权风险）**：
   - **DES 核心单块 KAT**：输入 8 字节块 `28EAF5BDF9C72A33`、密钥 `21402329284E484C`（即 `!@#)(NHL`），执行单次 QQ-DES 解密应精确等于 `B35AD16943327F27`（来源明示：`QMusicWatch/QqQrcDecoderTest.kt:11`），专用于锁定定制 S-Box 与 PC-2 偏移。
   - **合成端到端向量**：使用不含真实歌曲歌词的合成文本（如参考 `QMusicWatch` / `YAQMC` 合成夹具思路，或在单测内提供测试用加密回环），覆盖 QRC-XML、纯 LRC、Base64 回落、非法 hex、超长输入、篡改密文、超上限 zlib 炸弹、XML 外部实体拒收、不可读二进制拒收与单字段独立降级。
2. **线上复现样本（仅本地/联调脚本运行，不入库）**：
   - 匿名 POST `https://u.y.qq.com/cgi-bin/musicu.fcg` 调用 `music.musichallSong.PlayLyricInfo/GetPlayLyricInfo`：
     - 对应上表已测组合：`songId=496097762` 传 `crypt=1, qrc=1, trans=1, roma=1`（及 `crypt=0, qrc=1` 对照）；`songId=100` 传 `crypt=1, qrc=0, trans=1, roma=1`（及 `crypt=0, qrc=0` 对照）；
     - 若需补测省略 `crypt` 或 `songId=100` 下 `qrc=1` 的表现，记为「待补充联调组合」，不与上表已测项混同。
   - **脱敏要求**：日志与验收报告只记录 `songID`、密文长度、`is_hex_16x`、解压后长度及结构命中布尔值，绝不提交完整歌词原文或完整密文。

#### (2) 解码正确性判定标准（QRC XML 结构特征）
1. **文本合法性**：UTF-8 严格解码无替代字符（`U+FFFD`），正文不含除 `\r`/`\n`/`\t` 外的 ASCII 控制字符（`< 0x20`）。
2. **QRC-XML 特征**（逐字主歌词/罗马音）：
   - 包含 XML 根元素 `<QrcInfos>` 与 `<LyricInfo>` / `<Lyric_1 ... LyricContent="..."/>`；
   - 提取 `LyricContent` 属性并反转义 XML 实体（`&#13;&#10;`、`&#10;`、`&#13;`、`&quot;`、`&apos;`、`&#39;`、`&lt;`、`&gt;`、`&amp;`）后，歌词行匹配 `^\[(\d+),(\d+)\](.*)$`；
   - 行尾正文匹配至少一个逐字标记 `(.*?)\((\d+),(\d+)\)`。
3. **LRC 特征**（无逐字回落或译文）：至少包含一个合法时间标签 `\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]`。
4. **失败降级**：未满足上述结构特征时，该字段判定为「缺词/不可解析」并触发字段级降级，绝不把原始密文或 Base64 透传给 `:ui`。

### 3.5 后续 Kotlin 实现要点清单（供 T16-B 参考，不含实现代码）

1. **DTO 修订与序列化验证**：在 `Wire.kt` 的 `Lyrics` 请求模型补齐 `val crypt: Int = 1`；在 `LyricPayload` 视需要增加可选 `val crypt: Int? = null`、`val qrc: Int? = null`。注意 `Wire.kt:11` 已启用 `encodeDefaults = true`，须在 `WireTest.kt:34-44` 补充验证：① 实际序列化请求体含 `crypt: 1`；② 可选响应字段 `crypt`/`qrc` 解析正确；③ 旧样本（不含 `crypt`/`qrc` 键）反序列化兼容。
2. **解码器位置**：放在 `:data` 内部（`internal object QrcDecoder`），不暴露至 `:domain` 或 `:ui`。
3. **QQ 定制 3DES 核**：独立实现定制 S-Box、定制 PC-2 偏移、32 位小端打包及 DED 级联，切勿替换为 JCE `DESede`。
4. **输入与解压双上限**：在解码前先限制输入字符串长度（按字符数计，防超大 Hex/Base64 内存峰值），再使用 `InflaterInputStream` 配合有界输出上限——**解压字节上限与解码后字符数上限分开标注与校验**（例如解压流字节上限 `2 MiB`、UTF-8 解码后字符数上限 `2,000,000 chars`，二者因多字节 UTF-8 与 JVM UTF-16 `Char` 占比不同，**不得等量换算**），任一超限立即中止并降级。
5. **XML 安全解析**：解析 QRC-XML 时严禁启用 XML 外部实体（XXE）与外部 DTD 加载（如使用 `XmlPullParser` 禁用外部实体或仅采用受控属性提取并规避回溯灾难）。
6. **按字段独立探测与独立降级**：对 `lyric`、`trans`、`roma` 分别执行「严格 Hex → 3DES+zlib」与「严格 Base64 → 严格 UTF-8」双通道探测；单字段解码失败仅降级该字段，不影响其余有效字段展示。
7. **时间轴对齐边界**：主歌词优先 QRC 逐字解析、失败回落 LRC 逐行；翻译近邻对齐可参考 `QMusicWatch` 的 ±350 ms 容差，但**不得将翻译近邻容差外推为罗马音对齐契约**（罗马音对齐策略由 T16-B 设计单独敲定）。
8. **安全与日志**：密文与歌词全文均不打入日志；单测仅使用单块 KAT + 合成向量，不入库真实歌曲歌词。

### 3.6 待真机/联调验证项

1. **登录态与会员曲目歌词**：在 K80 实登后抽测 2–3 首会员曲目调用 `GetPlayLyricInfo(crypt=1, qrc=1, trans=1, roma=1)`，核验是否存在额外加密层或差异字段。
2. **多语种与特殊曲目边界**：抽测纯音乐（无歌词）、含日/韩罗马音与中文译文的曲目，核验字段独立降级与时间轴对齐。
3. **省略 `crypt` 对照与无逐字降级**：补充同曲 `crypt` 省略 vs 显式 `0`/`1` 的联调观察，并抽测无逐字老歌的 LRC 回落。

---

## 四、实登闭环前置清单（页面规则修订 ≠ 实登闭环）

> **明确边界**：§1 与 §2 的 WebView 规则修订仅解决页面兼容性、外跳与拦截边界，**不等于实登闭环**。当前 `LoginActivity.kt:14-20` 构造的 `newLoginPlaceholder` 没有起始 URL、没有状态机绑定与联网网关，回调为空实现。以下四项为实登闭环的必选前置，可分期落地，但全部完成前不得声称实登已闭环：

| 前置项 | 当前状态（已核对 `impl/e3-source` 最新提交 `210f924`） | 落地要求与责任归属 |
|---|---|---|
| **1. 合并清单 `INTERNET` 权限核验** | 研究起点 `46acced` 下各源清单均未声明 `INTERNET`；当前集成态 `impl/e3-source`（自 `2bc9841` 起）已在 `data/src/main/AndroidManifest.xml:2` 声明 `<uses-permission android:name="android.permission.INTERNET" />`，且 `app/build.gradle.kts` 依赖 `:data`（`app/src/main/AndroidManifest.xml` 本身未直接声明） | 在 CI 构建中核验 `:app` 最终**合并清单（merged manifest）**确已包含 `android.permission.INTERNET`（及按需精准 `<queries>`），避免后续依赖重构或变体配置遗漏 |
| **2. 真实入口与状态机绑定** | `LoginActivity` 当前仅调用 `newLoginPlaceholder(this)`，未加载起始 URL，未接入 `LoginMachine` 与 `boundClient` | 由 `:app` + `:data` 接线：启动时先经跨尝试清理门控与启动前清理，再经执行点 A 校验后 `loadUrl` 移动端授权入口；接入 `LoginMachine.begin()`、`boundClient(...)` 与 `pendingMainFrameTarget`/`confirmedMainFramePage` 状态追踪，并在页面销毁时释放/失效所有旧业务回调 |
| **3. 授权码兑换与候选验证（`AuthGateway`）** | T04 已有 `LoginMachine` 状态机与 `CandidateVerifier` 骨架，尚无真实联网 `AuthGateway` 实现 | 由 `:data` 实现 `QQConnectLogin.LoginServer/QQLogin` 兑换与身份探针 `CandidateProbe`，接入真实网络层并保持兑换前代次检查与 `AccountVault.login` 提交守卫 |
| **4. 取消及转 T05 扫码的接线责任** | T05 扫码后端端口已就绪，但 `LoginActivity` 尚无取消按钮/返回键/外跳失败转扫码的 UI 与路由联动 | 由 `:app` / `:ui` 明确接线：用户取消、返回键、超时或点击「改用 QQ 音乐 App 扫码登录」时，先调用 `LoginMachine.cancel(attemptId)` 并失效 WebView 回调，再路由至 T05 扫码流程，防止双通道并发提交 |

---

## 五、影响清单（若上述提案获采纳）

| 受影响契约 / 文档 / 模块 | 影响内容 | 性质 | 建议落地阶段 |
|---|---|---|---|
| **T04 规格**（`Navigation.kt`、`LoginWebView.kt`、`LoginActivity.kt`、`LoginMachineTest.kt`、`WebViewPolicyTest.kt`、`app/AndroidManifest.xml`） | ① `WebViewRestrictionSpec` 允许 `javascript=true`、`domStorage=true`，保留其余死锁不变量；② 主帧白名单扩为 9 域精确 HTTPS 源（同步在 `LoginMachineTest.kt:44-53` 确认显式 `:443` 与异常路径负例回归保留）；③ 按执行点 A/B/C/D 重构拦截与方法限制：区分 `pendingMainFrameTarget` 与 `confirmedMainFramePage`（页面变化/失败/失配即作废，来源不明拒绝消费回调或外跳），严禁回调前缀放行与子帧通用 HTTPS 放行，执行点 C 先拒回调候选再分主帧/非主帧并声明子帧识别限制，执行点 D 收到失配通知时尽力停止、应用层不消费回调、不展示列为实测目标并配失败处置，补非白名单主帧 POST、跨域保留方法重定向与子帧 POST 三类验收用例；④ `callbackCode` 保留精确路径与唯一参数校验并防御性修 `+` 解码；⑤ 接入 `wtloginmqq://ptlogin/qlogin` 外跳决策（每次确认 + 单弹窗去重 + 失配/变页即作废 + 确认时复查实际顶层页与原页面绑定/等待态/尝试 ID/期限/代次；系统 Intent 拉起待 K80 验）；⑥ 补跨尝试清理门控（等待结束删除回调后 `flush()` 收尾并放行下次启动、页面失效只禁旧业务回调而清理完成信号仍释放门控、延迟旧删除回调并立即重入验收、`WebStorage` 尽力清理）、`onReceivedSslError` 取消与 `excludeFromRecents` | **已落地（`5779205`、`2eef70e`，见 `docs/t04-webview-spec.md`，正式取代旧 E2「全关 JS/DOM + 6 路径」口径）**；系统 Intent 拉起与真机验证待 K80 | **验证轮 V3 已落地（待 Codex 复核 + CI + K80 真机验证）** |
| **T03 联测与竞态约束**（`AccountVault`、`LoginMachine`、`LoginMachineTest`） | 补列浏览器清理与 T03 联测项：验证浏览器清理**不得删除已提交凭据、不得自行推进代次**；验证退出、切号、转 T05 扫码后旧 WebView 请求或迟到兑换回调**不得提交凭据或清掉新会话**；保留 `LoginMachine.callback` 兑换前代次检查与 `AccountVault.login` 提交守卫，**不修改 T03 凭据存储格式** | 增量联测与竞态守卫确认（不改存储格式） | **随 T04 修订与 §4 接线同步联测** |
| **§4 实登闭环前置接线**（`:app` / `:data` / `:ui`） | 合并清单 `INTERNET` 权限核验、替换 `newLoginPlaceholder` 绑定真实入口与状态机、实现真实 `AuthGateway` 兑换与候选验证、补取消及转 T05 扫码路由接线 | 实登闭环前置工程（独立于页面规则修订） | **实登联调前分期落地** |
| **T02 协议 DTO 与单测**（`Wire.kt`、`WireTest.kt`、`docs/protocol-field-map.md`） | `Lyrics` 新增 `crypt: Int = 1`；`LyricPayload` 可选补 `crypt`/`qrc`；在 `WireTest.kt:34-44` 验证 `encodeDefaults = true` 下的实际请求、可选响应字段与旧样本兼容；`protocol-field-map.md` 按修正后的证据等级登记（逐样本观察，不写成通用协议保证） | 增量修订 T02 DTO（向后兼容） | **T16-B（E5 末）** 或随 E3 协议小修一并登记 |
| **T16-B 范围**（`DIVISION-AMENDED.md`） | 明确歌词解码归属 `:data`（纯 Kotlin 属待批选型），不进入 `:rust-bridge` 音频 FFI，不触碰 `DECISION.md`「音频解密不自研」红线；验收含 KAT + 合成向量 + 输入/解压双上限 + 禁 XML 外部实体 + 按字段独立降级 | 澄清实现归属与安全验收（不改分工归属） | **T16-B（E5 末验收、E6 接入）** |
| **`:domain` 契约**（`Ports.kt`、`QrLoginPort.kt`） | **无必改证据**（WebView 收口与歌词解码封装在 `:data` 内部；确认框与转扫码入口由 `:app`/`:ui` 配合） | 零变更 | — |
| **`:rust-bridge`（T08）** | **无影响**（保持 3 函数纯音频解密 JNI 契约，QMC 音频继续走既有 Rust 桥、不自研） | 零变更 | — |

---

## 六、R3 返工对照

### 6.1 六项阻断关闭对照（第一轮 R3 返工记录；第 1、2、4、6 项以 §6.3 R3b 修订口径为准）

| R3 阻断编号 | 阻断摘要 | 修订位置 | 关闭方式 |
|---|---|---|---|
| **阻断 1** | 主帧 POST 限制缺少执行点 | §1.2(3)、§1.3(1)、§1.3(2)、§1.3(4)、§1.4、§5 | 单列初始 `loadUrl` 校验、主帧/子资源在 `shouldInterceptRequest` 的分支与方法限制、以及重定向后续跳剩余风险；明确 `shouldOverrideUrlLoading` 不接收 POST/loadUrl、`onPageStarted` 仅能停止展示；新增非白名单主帧 POST（阻止发送）与跨域保留方法重定向（停止展示）两类验收用例 |
| **阻断 2** | 回调与外跳的信任边界不完整 | §1.3(1)、§1.3(4)、§2.2(3)、§2.3 | 保留 `Navigation.kt:36-49` 精确路径+唯一参数+`state` 校验，严禁前缀放行与子帧通用 HTTPS 放行；新增 `lastValidatedMainFrameUrl` 避免把 `onPageStarted` 目标当来源；明确子帧外跳发起者不可证明，统一为「每次确认」+ 单弹窗去重 + 确认时复查页面/尝试 ID/期限/代次；写明 `setPackage` 不能证明签名及对应信任前提/可选签名校验策略 |
| **阻断 3** | 真机采证可能记录凭据 | §1.4、§2.4 | 改为字段级脱敏记录规则（仅记已知域名、路径类别、方法、帧类型、手势、匹配结果；裸 `+` 与 `#fragment` 仅记布尔值；严禁保存完整 URL、查询串、外跳参数、Cookie、带票截图；错误日志同规则） |
| **阻断 4** | 清理与 T03 竞态未纳入影响清单 | §1.2(2)、§1.3(3)、§1.4、§5 | 写明 `CookieManager` 异步删除与 `WebStorage` 无按尝试隔离回调，撤回零残留/零落盘承诺；补共享存储范围、启动前/销毁时串行顺序、迟到回调失效与进程重启前置清理；影响清单补列 T03 联测与竞态不变量（不删已提交凭据、不推代次、旧请求不干扰新会话，保留现有守卫不改存储格式） |
| **阻断 5** | 实登前置缺项 | 基线说明、§1.1、§2.1、§4、§5 | 新增 §4「实登闭环前置清单」，单列合并清单 `INTERNET` 权限核验（已按当前集成态 `210f924` 复核 `:data` 清单现状）、真实入口与状态机绑定、授权码兑换与候选验证、取消及转 T05 接线责任；明确「页面规则修订 ≠ 实登闭环」；删改现状必然白屏/已出现 `ERR_UNKNOWN_URL_SCHEME` 的表述并降为风险判断 |
| **阻断 6** | 匿名样本被扩展成协议保证 | §3.2、§3.3、§3.4、§3.5、§5 | 补齐完整非敏感请求条件，区分显式 `0`/省略、请求标志/实返、空串/缺失；矩阵收窄为逐样本观察，删除默认值/固定形态/服务端填充/自 2019 未变断言；对齐 `songId=100` 请求口径；如实说明 `yakult` 主字段与参数出入；将 `YAQMC` `qmapi/lyric.rs` 改述为委托依赖处理（仅两份独立底层实现互证）；按修正证据等级重写字段表与实现要点 |

### 6.2 非阻断建议逐条回应

| 建议项 | 处理结论 | 修订位置 / 说明 |
|---|---|---|
| L37 非主帧或非 GET 直接返回、未调用 `intercept` | **采纳** | 已在 §1.1 第 2 条精确改述 `LoginWebView.kt:36-41` 行为 |
| L57 移动入口测试行号（`oauth.rs:280-287`）、L136 注释行号（`OAuthActivity.kt:204-206`） | **采纳** | 已分别在 §1.2(2) 与 §2.2(1) 修正行号 |
| L109 夹具仅证参考端接受 `#fragment`，未证线上出现裸 `+` | **采纳** | 已在 §1.3(4) `callbackCode` 项明确证据等级与防御性修订口径 |
| `LoginMachineTest.kt:44-53` 对显式 `:443` 与异常路径的回归决策 | **采纳** | 已在 §1.3(4) 与 §5 影响清单登记保留负例回归策略 |
| `Wire.kt:11` 默认值序列化及 `WireTest.kt:34-44` 验证项 | **采纳** | 已在 §3.5 第 1 条与 §5 影响清单登记验证要求 |
| T16-B 按字段独立降级、输入与解压双上限、禁 XML 外部实体 | **采纳** | 已在 §3.2(3)、§3.4(1)、§3.5 第 4–6 条与 §5 影响清单完整登记 |
| 其余核对细节（禁桥不消除页内脚本风险、`onReceivedSslError` 取消、失败提示改「无法打开」、包可见性表述降强、纯 Kotlin 标待批选型、`QMusicWatch` ±350 ms 不外推为罗马音契约） | **采纳** | 已分别在 §1.3(2)、§2.2(2)、§2.3、§3.3、§3.5 第 7 条逐一修正 |

### 6.3 R3b 复验剩余四项及非阻断建议修订对照（保留已关闭的第 3、5 项）

| R3b 项 | 问题摘要 | 本轮修订位置 | 关闭方式 |
|---|---|---|---|
| **剩余阻断 1** | 重定向兜底仍有硬断言 | §1.1（第 3 条）、§1.2(3)（第 3 条）、§1.3(1)（执行点 D 与用例 2）、§1.3(2)、§1.3(4)（`LoginClient`）、§1.4（第 5 条）、§5 | 限定 §1.1「所有」为实际进入拦截器且未命中放行条件的请求；按官方语义重写 `onPageStarted` 与 `stopLoading()` 边界；将执行点 D 降格为收到失配通知时**尽力停止**，保留「不消费回调」为应用层硬约束，将「不展示」列为**实测目标**并补未观察到最终跳或内容已显示时的失败处置 |
| **剩余阻断 2** | 子帧与页面来源边界缺口 | §1.3(1)（页面来源状态机、执行点 A/B/C/D、用例 3）、§1.3(2)、§1.3(4)（`LoginClient`）、§1.4（第 4–5 条）、§2.2(3)、§2.3、§4（术语对齐）、§5 | 执行点 C 先行**拒绝回调候选**（不分主帧/非主帧）再谈非主帧放行，写明 `isForMainFrame == false` 无法辨别 iframe 与普通子资源的限制及剩余风险，补子帧 POST 验收用例（含子帧回调 POST 与非回调子帧 POST）；区分 `pendingMainFrameTarget`（待加载目标）与 `confirmedMainFramePage`（已确认页面 + `pageToken`），页面变化、加载失败或失配即作废旧确认与来源并关闭在途弹窗；确认时核对实际顶层页与原页面绑定、等待态、尝试 ID、期限、代次；来源不明时拒绝消费回调或拉起外跳 |
| **剩余阻断 4** | 清理完成顺序缺少可等待门控 | §1.3(2)、§1.3(3)（第 2–4 条）、§1.3(4)（`LoginActivity`）、§1.4（第 6 条）、§5 | 明确 `removeAllCookies(null)` 无完成信号、`flush()` 不代表删除完成；补跨尝试清理门控，结束时带非空回调等待删除完成后再 `flush()` 收尾并释放门控、放行下次启动；页面失效只禁旧业务回调，清理完成信号仍须释放门控；`WebStorage` 维持尽力清理；补「延迟旧删除回调并立即重入」验收用例 |
| **剩余阻断 6** | `yakult` 对照行写反 | §3.2(1) | 纠正对照对象：`yakult` 主字段仍为密文的注记与下表 `songId=496097762, crypt=0, qrc=1` 行一致，形态不同的是 `songId=100, crypt=0, qrc=0` 行；并明确 `songMID`、`type=0`、`qrc=0` 等条件不同，不得作同条件矛盾对比或因果推断 |
| **非阻断建议** | 字符数与字节数不可等量换算 | §3.5（第 4 条） | 将解压流字节上限（如 `2 MiB`）与 UTF-8 解码后字符数上限（如 `2,000,000 chars`）分开标注与校验，明确不得等量换算 |
