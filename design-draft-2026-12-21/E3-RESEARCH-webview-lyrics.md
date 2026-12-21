# E3 专项研究：WebView OAuth 兼容 / `wtloginmqq://` 外跳 / 歌词 `crypt=1`

- **文档性质**：研究与修订提案（不修改任何既有代码与已冻结契约；待 Codex 复核与协调者终审后按建议阶段另行落地）。
- **任务来源**：S1 签收证据包（`design-draft-2026-12-21/S1-EVIDENCE-DRAFT.md`）§6 未验项第 2 条，经银拾授权联网与只读参考仓检索求解。
- **日期**：2026-12-21
- **主责 / 复核**：agy（主责） / Codex（复核）
- **基线提交**：`impl/e3-source` (`46acced`)
- **证据口径**：
  - 每条关键结论均标注来源链接与参考仓许可证，并显式区分 **「来源明示」**（参考仓源码、官方文档或匿名实测直接证实的事实）与 **「推断」**（基于上述事实的工程推论，需真机验证闭环）。
  - 仅读参考仓，未复制大段源码；未发真实登录/扫码请求；歌词线上核验仅使用匿名公开请求，且仅保留脱敏后的字段类型/长度/结构特征，不含任何歌曲歌词原文或带票 URL。

---

## 参考资料与许可证总表

| 简称 | 来源链接（含核对提交） | 许可证 | 本研究用途 |
|---|---|---|---|
| `YAQMC-Android` | https://github.com/YAQMC/YAQMC-Android/tree/af15a696f03008e5fc0d116006df1ef5547cbaf8 | GPL-3.0 | 只读核对 `OAuthActivity.kt`、`OAuthUrlPolicyTest.kt`、`AndroidManifest.xml` 的 WebView 与外跳做法 |
| `YAQMC` | https://github.com/YAQMC/YAQMC/tree/8264c3e5cf528a14e8862755cfd1e6aadf20612b | GPL-3.0 | 只读核对 `oauth.rs`（域名/外跳白名单）与 `qmapi/lyric.rs`（歌词解码/测试向量） |
| `QQMusicApi` | https://github.com/L-1124/QQMusicApi/tree/06692aa1e68e0b5c3fadab75b04fab2b42a84314 | GPL-3.0 | 只读核对 `modules/lyric.py`、`models/lyric.py`、`algorithms/__init__.py`、`algorithms/tripledes.py` 算法事实 |
| `QMusicWatch` | https://github.com/huanghao897/QMusicWatch/tree/e9886064c440aac44e92003f633d6017b0dd91eb | Apache-2.0 | 只读核对 `QqQrcDecoder.kt`、`LyricPayload.kt`、`LrcParser.kt`、`QqQrcDecoderTest.kt`、`THIRD_PARTY.md` |
| `yakult` | https://github.com/yakult-green-tea/qq-music-api/tree/6262cf0288a6e6934d5ca3f557cf4125090fc3b3 | MIT | 只读核对 `playLyricTranslation.ts` 中 `GetPlayLyricInfo` `crypt=0` 实测注记 |
| `wangqr/QQMusicDES` | https://github.com/wangqr/QQMusicDES | MIT | QRC 历史定制 DES S-Box / PC-2 规范上游（见 `QMusicWatch/THIRD_PARTY.md`） |
| `WXRIW/QQMusicDecoder` | https://github.com/WXRIW/QQMusicDecoder | 见上游 | `QQMusicApi/tripledes.py` 注明的上游算法出处 |
| Android WebView 官方文档 | https://developer.android.com/develop/ui/views/layout/webapps/managing-webview 及 https://developer.android.com/reference/android/webkit/WebSettings | Apache-2.0 / CC BY 2.5 | `javaScriptEnabled`、`domStorageEnabled`、`setAcceptThirdPartyCookies`、`WebStorage`、`FLAG_SECURE` 官方行为 |
| Android 11+ 包可见性文档 | https://developer.android.com/training/package-visibility | CC BY 2.5 | `<queries>` 声明与 `setPackage()` / `resolveActivity()` 行为 |

---

## 一、研究 1：WebView 全关 JS / DOM Storage 与真实 OAuth 页兼容性

### 1.1 问题现状

当前 T04 实现（`data/src/main/kotlin/my/elyms/music/data/account/Navigation.kt`、`LoginWebView.kt`、`app/src/main/kotlin/my/elyms/music/LoginActivity.kt`）采取了极端收紧的离线占位策略：

1. `WebViewRestrictionSpec`（`Navigation.kt:6-14`）在 `init` 中硬断言 `require(!javascript)`，并强制 `javaScriptEnabled = false`、`domStorageEnabled = false`（`LoginWebView.kt:21,24`）。
2. `LoginClient.shouldOverrideUrlLoading`（`LoginWebView.kt:36-41`）仅放行 `isForMainFrame && method == "GET"` 且精确命中 `pages` 6 个固定路径的导航，其他导航全部触发 `intercept` 回调并阻断。
3. `LoginClient.shouldInterceptRequest`（`LoginWebView.kt:44-47`）同样只放行 `method == "GET"` 且精确命中 `pages` 6 个路径的请求，其余请求一律返回空 `text/plain` 响应——这意味着所有 CSS/JS/图片/字体/验证码子资源，以及 OAuth 授权确认或账密登录的 `POST` 请求都会被拦截为空。
4. `pages`（`Navigation.kt:16-20`）仅收录 6 个路径，缺少移动端 ptlogin 实际跳转域（如 `ui.ptlogin2.qq.com`、`connect.qq.com`、`open.mobile.qq.com`、`qm.qq.com`）。
5. `LoginActivity.onDestroy`（`LoginActivity.kt:22-28`）只做了 `stopLoading -> removeView -> destroy`，尚未清理登录过程中产生的 `CookieManager` Cookie、`WebStorage`（DOM Storage）及缓存。

### 1.2 证据与来源

#### (1) JavaScript 与 DOM Storage
- **【来源明示】** `YAQMC-Android`（GPL-3.0）[`OAuthActivity.kt:106-119`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L106-L119) 在孤立 OAuth WebView 中显式开启：
  - `javaScriptEnabled = true`
  - `domStorageEnabled = true`
  - 同时保持 `allowFileAccess = false`、`allowContentAccess = false`、`javaScriptCanOpenWindowsAutomatically = false`、`setSupportMultipleWindows(false)`、`mixedContentMode = MIXED_CONTENT_NEVER_ALLOW`、`safeBrowsingEnabled = true`、`cacheMode = LOAD_NO_CACHE`。
- **【来源明示】** Android 官方文档明确 `WebSettings.javaScriptEnabled` 与 `domStorageEnabled` 默认均为 `false`；公开社区资料一致表明腾讯 `graph.qq.com` / `ptlogin2.qq.com` 授权页依赖前端 JS 渲染登录表单、执行口令加密、加载滑块/图形风控验证并驱动回调重定向，关 JS 会直接白屏或报不支持，关 DOM Storage 会导致登录中间状态丢失或循环跳转。

#### (2) Cookie 与第三方 Cookie
- **【来源明示】** `YAQMC-Android` [`OAuthActivity.kt:120-123`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L120-L123) 配置：
  - `CookieManager.getInstance().setAcceptCookie(true)`（一方 Cookie 开）；
  - `CookieManager.getInstance().setAcceptThirdPartyCookies(browser, false)`（第三方 Cookie 保持关闭）；
  - 且在 `loadUrl` 前与 `cleanWebView()` 时均调用 `removeAllCookies` + `flush()`。
- **【推断】** 为何 `setAcceptThirdPartyCookies(browser, false)` 在移动端 QQ OAuth 中通常可行：
  1. 手机端优先加载移动端授权入口 `https://graph.qq.com/oauth2.0/authorize?display=mobile`（见 `YAQMC` [`oauth.rs:286-294`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs#L286-L294)），主帧直接跳转到 `ui.ptlogin2.qq.com` / `xui.ptlogin2.qq.com` 等同站域名；
  2. `graph.qq.com`、`xui.ptlogin2.qq.com`、`ssl.ptlogin2.qq.com`、`y.qq.com` 均属于同一 eTLD+1（`qq.com`），在 Chromium WebView 站点模型下属于 **same-site（同站）**，即使嵌套 iframe 也不被视为第三方 Cookie；
  3. 潜在例外：若风控触发独立域名的滑块验证码（如 `captcha.gtimg.com` / `turing.captcha.qcloud.com`）且其 iframe 依赖自身 Cookie，关闭第三方 Cookie 可能导致验证码反复失败——此项列为 K80 真机验证项，**首版提案默认保持 `false`**，仅在真机实证验证码依赖跨站 Cookie 时再评估开启。

#### (3) 主帧导航域名全集、POST 提交与子资源
- **【来源明示】** `YAQMC`（GPL-3.0）[`oauth.rs:80-99`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs#L80-L99) 给出了经过真机维护的 QQ OAuth 主帧导航白名单（9 个精确 HTTPS 源 + 回调前缀）：
  - `https://graph.qq.com/**`
  - `https://connect.qq.com/**`
  - `https://openmobile.qq.com/**`
  - `https://open.mobile.qq.com/**`
  - `https://qm.qq.com/**`
  - `https://xui.ptlogin2.qq.com/**`
  - `https://ssl.ptlogin2.qq.com/**`
  - `https://ssl.ptlogin2.graph.qq.com/**`
  - `https://ui.ptlogin2.qq.com/**`
  - 回调路径前缀：`https://y.qq.com/portal/wx_redirect.html**`
- **【来源明示】** `YAQMC-Android` [`OAuthActivity.kt:131-174`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L131-L174)：
  - **不限制 HTTP Method 为仅 `GET`**（`shouldOverrideUrlLoading` 仅对 `uri` 与 `isForMainFrame` 校验，允许授权表单 `POST` 提交与异步 XHR/Fetch）；
  - **不覆写 `shouldInterceptRequest` 阻断子资源**，而是用 `mixedContentMode = MIXED_CONTENT_NEVER_ALLOW` 阻断明文 HTTP 子资源，并在 `shouldOverrideUrlLoading` 对非主帧导航阻断一切非 `https`（外跳规则匹配后除外），在 `onPageStarted` 再次复核主帧 URL 归属白名单。
- **【推断】** 腾讯 OAuth/ptlogin 页的静态子资源与验证码脚本分布在 `*.qq.com`、`*.gtimg.cn`、`*.gtimg.com`、`*.qpic.cn`、`*.qcloud.com` 等多组 CDN 域且随版本动态变动。若在 `shouldInterceptRequest` 维护静态子资源域名白名单，上线后一旦腾讯切换 CDN 或验证码域名就会直接阻断登录；更稳健的最小放行面是：**主帧导航严格限制在 9 域精确 HTTPS 白名单 + 回调前缀；子资源仅放行 `https://` 且不放行 `http:`/`file:`/`content:`/`data:` 等非 HTTPS 外部请求（主帧仍受 `allowedPage` 与 `callbackCode` 严格门控）**。

### 1.3 结论与受控开启方案（T04 规格修订提案）

**核心结论**：当前 T04「全关 JS / DOM Storage + 仅放行 GET 6 路径」与真实腾讯 OAuth 页面**不兼容**。建议按「最小放行面」修订 T04 规格，**受控开启 JS 与 DOM Storage、放宽主帧到 9 域 HTTPS 白名单并允许 POST、放行 HTTPS 子资源，同时继续死锁 JS 桥与本地访问，并补齐登录后/退出时的全量浏览器状态清理**。

#### (1) 受控放行面与继续死锁面清单

| 类别 | 配置/规则项 | 建议值 | 理由 | 残留风险与缓解 |
|---|---|---|---|---|
| **受控放行** | `javaScriptEnabled` | `true` | ptlogin/OAuth 页面渲染、加密提交与跳转硬依赖 JS | XSS 风险 → 零 `addJavascriptInterface`、主帧 9 域 HTTPS 白名单、无持久状态、120s 硬超时 |
| **受控放行** | `domStorageEnabled` | `true` | 移动端 OAuth/ptlogin 依赖 `localStorage`/`sessionStorage` | 本地残留风险 → 打开前与关闭/完成后统一调用 `WebStorage.getInstance().deleteAllData()` |
| **受控放行** | `CookieManager.setAcceptCookie` | `true` | ptlogin `pt_login_sig` / `check_sig` 依赖一方 Cookie | 会话泄漏风险 → 打开前与关闭/完成后 `removeAllCookies` + `flush()`，且绝不持久化复用 |
| **受控放行** | 主帧 HTTP 方法 | 允许 `GET` + `POST`（仅限白名单域） | OAuth 授权确认表单与登录提交使用 `POST` | 仅限 9 域 HTTPS 白名单，非白名单一律阻断 |
| **受控放行** | 主帧导航域名白名单 | 9 个精确 HTTPS 源（端口仅 443、无 userinfo）+ 回调前缀 | 覆盖 PC/移动端 ptlogin2、OAuth 授权与 `check_sig` 全链路 | 精确 host 匹配（拒绝后缀欺骗如 `graph.qq.com.evil.test`），`onPageStarted` 二次复核 |
| **受控放行** | 子资源加载（`shouldInterceptRequest`） | 放行合法 `https://` 子资源（`GET`/`POST`）；拦截所有非 `https`（`http:`/`file:`/`content:` 等） | 保障 CDN 样式、脚本、验证码正常加载，避免脆弱的 CDN 域名硬编码 | 配合 `MIXED_CONTENT_NEVER_ALLOW`；不返回任何本地文件或应用数据 |
| **受控放行** | `useWideViewPort` | `true` | 移动端登录页 viewport 适配 | 仅布局属性，无安全面扩大 |
| **继续死锁** | `javascriptBridge`（`addJavascriptInterface`） | 严禁注册 + 移除 `searchBoxJavaBridge_` / `accessibility` / `accessibilityTraversal` | 杜绝任何 JS → 原生代码执行面 | 即使页面被 XSS 也无法触达应用层或凭据库 |
| **继续死锁** | `allowFileAccess` / `allowContentAccess` | `false` / `false` | 禁止读取本地文件与 ContentProvider | 防止本地数据外泄 |
| **继续死锁** | `mixedContentMode` | `MIXED_CONTENT_NEVER_ALLOW` | 杜绝 HTTPS 页降级加载明文 HTTP 资源 | 防止中间人注入脚本 |
| **继续死锁** | `javaScriptCanOpenWindowsAutomatically` / `setSupportMultipleWindows` | `false` / `false` | 禁止弹窗与多窗口逃逸 | 防止跳出受限容器 |
| **继续死锁** | `setAcceptThirdPartyCookies` | `false`（默认保持关闭） | 最小权限原则，同站 `*.qq.com` 无需三方 Cookie | K80 实测验证码若受阻再专项复议 |
| **继续死锁** | `setGeolocationEnabled` / `setWebContentsDebuggingEnabled` | `false` / `false`（Release 恒关） | 禁止定位暴露与 WebView 远程调试 | 防止凭据页面被 DevTools 读取 |
| **继续死锁** | `safeBrowsingEnabled` / `cacheMode` / `DownloadListener` | `true` / `LOAD_NO_CACHE` / 下载即 `stopLoading()` | 阻断钓鱼页、不落盘 HTTP 缓存、禁文件下载 | 降低落地痕迹与钓鱼风险 |
| **继续死锁** | `WindowManager.LayoutParams.FLAG_SECURE` + `excludeFromRecents="true"` | 强制开启 | 防止截屏/录屏与最近任务缩略图泄漏账号密码 | 已在 `LoginActivity` 开启 `FLAG_SECURE`，建议清单补 `excludeFromRecents="true"` |
| **清理机制** | 登录前 + 登录完成/取消/`onDestroy` 清理 | `stopLoading` → `clearHistory` → `clearCache(true)` → `clearFormData` → `removeView` → `destroy` + `CookieManager.removeAllCookies` + `flush()` + `WebStorage.getInstance().deleteAllData()` | 确保单次登录零跨会话残留（Cookie 与 DOM Storage 同清） | 须在 `removeAllCookies` 回调后再 `loadUrl`，防止旧态污染新登录 |

#### (2) T04 规格修订提案（对照现代码逐条 Diff）

| 位置 | 现冻结规格（E2） | 建议修订（提案） |
|---|---|---|
| `Navigation.kt:6-14` `WebViewRestrictionSpec` | `javascript: Boolean = false` 且 `init` 强制 `require(!javascript)`；未显式建 `domStorage`、`thirdPartyCookies` 字段 | 允许 `javascript: Boolean = true`、`domStorage: Boolean = true`；继续 `init` 强制 `require(!fileAccess && !contentAccess && !mixedContent && !debugging && !javascriptBridge && !thirdPartyCookies)`（将死锁面写死在构造不变量中） |
| `Navigation.kt:16-20` `pages` | 仅 6 个精确 `host + rawPath` | 扩展为精确 HTTPS 源白名单（9 域：`graph.qq.com`、`connect.qq.com`、`openmobile.qq.com`、`open.mobile.qq.com`、`qm.qq.com`、`xui.ptlogin2.qq.com`、`ssl.ptlogin2.qq.com`、`ssl.ptlogin2.graph.qq.com`、`ui.ptlogin2.qq.com`，强制 `https`、默认 443 端口、无 userinfo、URL 字节上限 8 KiB） |
| `Navigation.kt:42` `callbackCode` | 使用 `URLDecoder.decode` 解析查询串，会将真实 `code` 中可能出现的字面 `+` 误解为空格；且要求无 `fragment` | 改用严格百分比解码（不把 `+` 转空格，或仅在 `surl`/`state` 外对 `code` 保留 `+`），并确认是否容忍回调 URL 带可选 `#fragment`（参见 `YAQMC-Android` `oauth-url-policy.tsv:16`） |
| `LoginWebView.kt:14-32` `applyRestrictions` | `javaScriptEnabled = false`、`domStorageEnabled = false`、未设 `safeBrowsingEnabled`、`setAcceptCookie(true)`、`DownloadListener` | 启用 `javaScriptEnabled = spec.javascript`、`domStorageEnabled = spec.domStorage`、`safeBrowsingEnabled = true`、`useWideViewPort = true`、`CookieManager.setAcceptCookie(true)`、`setDownloadListener { stopLoading() }` |
| `LoginWebView.kt:36-41` `shouldOverrideUrlLoading` | `if (!request.isForMainFrame \|\| request.method != "GET") return true` | ① 先判断回跳 `callbackCode`（仅主帧）；② 再判断受控外跳规则（允许子帧，见研究 2）；③ 非主帧仅放行 `https`；④ 主帧允许 `GET`/`POST` 且必须命中 9 域白名单，否则阻断 |
| `LoginWebView.kt:44-47` `shouldInterceptRequest` | 仅放行 `GET && allowedPage(url)`，其余全返空 | 放行合法 `https://` 子资源请求（`request.url.scheme == "https"` 且无 userinfo），阻断一切非 `https` 外部资源；同时在 `onPageStarted` 复核主帧 URL 必须在白名单或回调前缀内 |
| `LoginActivity.kt:22-28` + `AndroidManifest.xml` | 仅 `stopLoading/removeView/destroy`；未清理 Cookie/WebStorage；清单未设 `excludeFromRecents` | 启动前异步 `removeAllCookies` 后再 `loadUrl`；结束/销毁时全量清 Cookie + `WebStorage.deleteAllData()` + `clearCache(true)` + `clearHistory()` + `clearFormData()`；清单对 `LoginActivity` 补 `android:excludeFromRecents="true"` 与 `android:launchMode="singleTop"` |

### 1.4 待真机验证项（REDMI K80）

1. **移动端入口渲染**：加载 `https://graph.qq.com/oauth2.0/authorize?display=mobile&...`（含真实 `client_id=100497308` 与 `redirect_uri=https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https://y.qq.com/`），确认首屏渲染正常、无白屏、无控制台致命错误。
2. **实际跳转域名观测**：记录从首屏到最终 `wx_redirect.html` 的全部主帧 URL 与子资源域名，核对是否超出提案的 9 域白名单（特别留意是否出现新的 `ptlogin2` 或风控验证子域）。
3. **第三方 Cookie 与验证码**：在 `setAcceptThirdPartyCookies(view, false)` 下完整走通一次账密登录与风控滑块验证；若滑块因跨站 Cookie 失败，记录触发域名作为定向放宽依据。
4. **回跳 `code` 与 `source` 核验**：核对最终回跳 `wx_redirect.html` 时 `view.url`（即 `source`）是否在 9 域白名单内，以及真实 `code` 是否含 `+` 号或 URL 带 `#fragment`。
5. **登录后残留检查**：登录成功或中途取消关闭 `LoginActivity` 后，再次打开 `LoginActivity`，确认不自动带出上次 QQ 登录态（Cookie 与 DOM Storage 均已清净）。

---

## 二、研究 2：`wtloginmqq://` 外跳

### 2.1 问题现状

当前 T04（`LoginWebView.kt:36-41`、`Navigation.kt:16-33`）仅允许 `https://` 主帧导航，未定义任何自定义 scheme 外跳规则。在手机端加载 QQ 移动授权页并点击「QQ 一键登录」时，WebView 无法拉起已安装的 QQ 客户端，导致页面报错（`ERR_UNKNOWN_URL_SCHEME`）或按钮点击无反应，用户被迫回退手输账密或转扫码。

### 2.2 证据与来源

#### (1) 触发时机与 URL 形态
- **【来源明示】** `YAQMC` [`oauth.rs:101-110`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qqmusic/oauth.rs#L101-L110) 与 `YAQMC-Android` [`OAuthActivity.kt:206-218`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L206-L218) 明示：
  - **URL 形态**：精确匹配 `scheme = "wtloginmqq"`、`host = "ptlogin"`、`path = "/qlogin"`（形如 `wtloginmqq://ptlogin/qlogin?p=...`），不含 `userinfo`、`port`、`fragment`。
  - **触发载体（关键细节）**：`OAuthActivity.kt:206-208` 明确注释——**当前腾讯移动端 QQ 登录是通过隐藏 `<iframe>` 发出 `wtloginmqq://ptlogin/qlogin` 的**（即 `shouldOverrideUrlLoading` 收到的 `request.isForMainFrame == false`）。如果在匹配外跳规则之前先以 `!request.isForMainFrame` 拦截，就会把一键登录外跳静默吞掉。
  - **目标包名**：`com.tencent.mobileqq`（手机 QQ）与 `com.tencent.tim`（TIM）。

#### (2) 主流实现与回跳路径
- **【来源明示】** `YAQMC-Android` [`OAuthActivity.kt:227-243`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/java/org/yaqmc/android/OAuthActivity.kt#L227-L243) 的拉起方式：
  - 遍历白名单包名 `["com.tencent.mobileqq", "com.tencent.tim"]`；
  - 构造 `Intent(Intent.ACTION_VIEW, uri)`，附加 `Intent.CATEGORY_BROWSABLE` 并**显式 `setPackage(packageName)`**；
  - 直接 `startActivity(external)`，捕获 `ActivityNotFoundException` 与 `SecurityException` 后尝试下一个包名；全部失败则弹出轻量提示（不取消当前 WebView 登录态）。
- **【来源明示】** `YAQMC-Android` [`AndroidManifest.xml:15-17`](https://github.com/YAQMC/YAQMC-Android/blob/af15a696f03008e5fc0d116006df1ef5547cbaf8/apps/android/nativeApp/src/main/AndroidManifest.xml#L15-L17) 中 `OAuthActivity` 保持 `android:exported="false"`，且未注册任何 `tencent*` 或第三方登录自定义 scheme 回调。
- **【推断】** 回跳路径机制：用户通过 `wtloginmqq://ptlogin/qlogin` 切入手机 QQ 并点击「确认登录」后，手机 QQ 完成服务端授权确认并关闭自身授权页（`finish()`），Android 任务栈自动回到调用方 `LoginActivity`；此时 `LoginActivity` 中的 WebView 页面（ptlogin2 前端 JS）感知页面切回或继续轮询 `ptlogin2` 状态，拿到票据后由 WebView 主帧自行跳转至 `https://y.qq.com/portal/wx_redirect.html?login_type=1&...&code=...`，最终仍由既有的 `LoginMachine.callback` 收口。**此路径无需把 `LoginActivity` 暴露为 `exported="true"`，也不会引入额外的外部 Intent 注入面。**（需在 K80 上实测确认手机 QQ 授权后能自动返回 `LoginActivity` 而非停留在 QQ 或唤起系统浏览器。）
- **【来源明示】** Android 11+（API 30+）包可见性文档：直接 `startActivity(intent)` 调起已设 `setPackage` 且对方 `exported=true` 的 Activity 不强制要求 `<queries>`；但若前置调用 `intent.resolveActivity(pm)` 检查安装状态，则必须在 `AndroidManifest.xml` 中精准声明 `<queries><package android:name="com.tencent.mobileqq"/><package android:name="com.tencent.tim"/></queries>`，严禁使用 `QUERY_ALL_PACKAGES`。

#### (3) 安全考量
1. **任意 App 注册同 scheme 劫持（高危）**：
   - 若使用隐式 `Intent(ACTION_VIEW, uri)` 而不调用 `setPackage(...)`，设备上任何恶意 App 均可声明 `<data android:scheme="wtloginmqq"/>` 参与弹窗竞争甚至默认接管，窃取 `qlogin` 查询参数。
   - **防护**：必须强制 `setPackage` 仅限 `com.tencent.mobileqq` / `com.tencent.tim`（Android 系统层面禁止同包名双装，可阻断普通第三方抢注）；显式拒绝 `intent://` scheme，防止 `S.browser_fallback_url` 或组件重定向攻击。
2. **静默拉起与用户知情**：
   - 由于 `wtloginmqq://` 由隐藏 iframe 触发，页面 JS 理论上可在无用户手势时自动发起外跳。
   - **防护**：仅在 `LoginMachine` 处于 `AwaitingCallback` 且当前 WebView 主帧 URL 命中 9 域白名单时允许匹配外跳规则；建议对首次外跳弹出应用内确认框（「即将打开 QQ / TIM 完成快捷登录」，含「继续 / 留在网页」两钮），兼顾防静默跳转与用户体验（是否在真机实测中过于打断可按实测再微调）。
3. **伪造回跳防护**：
   - `LoginActivity` 维持 `android:exported="false"`，拒绝外部 App 伪造回跳 Intent；
   - 授权码兑换仍严格走 `LoginMachine.callback` 的既有 5 重校验：`attemptId` 一次消费、`AwaitingCallback` 状态、`120 秒`硬超时、`allowedPage(source)` 白名单源校验、`state` 随机 nonce 一致性。
   - **注意超时边界（推断）**：用户切去 QQ 确认 + 切回可能耗时 10–30 秒，现有 120 秒硬超时足够，无需拉长；若超时后才切回，由既有超时状态机安全拒收。

### 2.3 结论与外跳处理规则提案

| 维度 | 提案规则 |
|---|---|
| **允许的外跳白名单（全集）** | 仅 1 条规则：`scheme = "wtloginmqq"`、`host = "ptlogin"`、`path = "/qlogin"`；拒绝 `userinfo`、非空 `port`、`fragment`；URL 总长上限 `8 KiB`、禁止控制字符；显式禁止 `http`/`https`/`intent` 进入外跳规则集 |
| **目标包名白名单** | 仅 `["com.tencent.mobileqq", "com.tencent.tim"]`（按序尝试，强制 `Intent.setPackage` + `CATEGORY_BROWSABLE`） |
| **生效前提（仅登录流程内）** | ① `LoginMachine.state == AwaitingCallback`；② 当前 WebView 主帧 `view.url` 命中 9 域 HTTPS 白名单；③ 在 `shouldOverrideUrlLoading` 中允许子帧（`isForMainFrame == false`）命中外跳规则，但子帧不得借此放宽 HTTPS 导航白名单 |
| **用户确认策略** | 触发外跳前弹出轻量确认对话框（标明将打开 QQ/TIM，提供「继续」与「取消留在网页」）；防止页面隐藏 iframe 静默拉起外部 App |
| **回跳校验点** | 不新增 exported Activity 或自定义回跳 scheme；授权后回归原 WebView，继续由主帧 `https://y.qq.com/portal/wx_redirect.html` 触发 `LoginMachine.callback` 全套校验（`attemptId` / `state` / `source` / 120s 超时 / 一次消费） |
| **失败兜底（未装 QQ/TIM）** | 捕获 `ActivityNotFoundException` / `SecurityException`，**不取消当前登录会话**，弹出提示「未检测到 QQ 或 TIM，可直接在当前页面使用账密登录，或返回改用 QQ 音乐 App 扫码登录」 |
| **清单声明** | 若不前置 `resolveActivity` 可零 `<queries>`；若需提前展示「未安装 QQ」状态，则在 `app/src/main/AndroidManifest.xml` 仅加精准 `<queries>` 包名声明（`com.tencent.mobileqq`、`com.tencent.tim`） |

### 2.4 待真机验证项（REDMI K80）

1. **隐藏 iframe 触发实测**：在 K80（已装手机 QQ）进入移动端 OAuth 页点击「一键登录」，确认 `shouldOverrideUrlLoading` 收到的 `wtloginmqq://ptlogin/qlogin?...` 的 `isForMainFrame` 与 `hasGesture()` 实际取值。
2. **切回路径实测**：在手机 QQ 内点击「允许/确认登录」后，验证是否自动返回 Elyms Music 的 `LoginActivity` 并由 WebView 主帧继续跳转到 `wx_redirect.html`（而非拉起 MIUI/HyperOS 默认浏览器导致断链）。
3. **HyperOS 后台弹出/跨应用跳转策略**：验证小米澎湃 OS 对 `startActivity(setPackage("com.tencent.mobileqq"))` 是否有系统级二次拦截或后台返回限制。
4. **未装 QQ 兜底验证**：在无 QQ/TIM 或模拟抛 `ActivityNotFoundException` 时，验证页面保持可用、无崩溃、可无缝继续网页账密登录或转 T05 扫码。

---

## 三、研究 3：歌词 `crypt=1` 线上细节

### 3.1 问题现状

当前 T02 DTO（`data/src/main/kotlin/my/elyms/music/data/protocol/Wire.kt:88-99`）的 `Lyrics` 请求体**未包含 `crypt` 字段**（仅含 `songId`/`songMid`/`qrc`/`trans`/`roma`/`type`/`lrc_t`/`qrc_t`/`trans_t`/`roma_t`/`needSingingAnnotations`），`LyricPayload` 仅声明了 `lyric`/`trans`/`roma` 字符串字段，尚未定义解码链，也未在 T02 阶段明确 `crypt=1` 时各字段的真实线上形态。

### 3.2 证据与来源

#### (1) 响应结构与 `crypt` / `qrc` 2×2 实测矩阵
- **【来源明示（参考仓）】**
  - `QQMusicApi`（GPL-3.0）[`modules/lyric.py:43-55`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/modules/lyric.py#L43-L55) 固定传 `"crypt": 1`；[`models/lyric.py:45-53`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/models/lyric.py#L45-L53) 对 `lyric`、`trans`、`roma`、`singingAnnotationsLyric` 四个字段统一执行 `qrc_decrypt`。
  - `yakult`（MIT）[`playLyricTranslation.ts:7-9`](https://github.com/yakult-green-tea/qq-music-api/blob/6262cf0288a6e6934d5ca3f557cf4125090fc3b3/src/services/music/playLyricTranslation.ts#L7-L9) 注记：`GetPlayLyricInfo` 带 `crypt: 0` 时 `trans` 是可读 Base64 LRC，而 `lyric` 仍是密文。
- **【来源明示（2026-12-21 匿名公开实测，已脱敏）】**
  以匿名请求 `POST https://u.y.qq.com/cgi-bin/musicu.fcg`（`comm: {ct: 19, cv: 2111}`，无任何凭据/Cookie）探测 `QQMusicApi/tests/test_lyric.py` 中的公开 `songId`（`100`、`4835784`、`496097762`），仅记录字段类型、字节/字符长度与解密后结构标志，实测结果如下：

| 请求参数 (`crypt`, `qrc`) | 响应 `data.crypt` | 响应 `data.qrc` | `data.lyric` 形态 | `data.trans` 形态 | `data.roma` 形态 |
|---|---|---|---|---|---|
| `crypt=1, qrc=1`（`songId=496097762`） | `1`（int） | `1`（int） | Hex 密文（6944 chars）→ 解密后 **QRC-XML**（6322 chars） | Hex 密文（1888 chars）→ 解密后 **LRC**（1352 chars） | Hex 密文（4096 chars）→ 解密后 **QRC-XML**（4031 chars） |
| `crypt=1, qrc=0`（`songId=100`） | `1`（int） | `0`（int） | Hex 密文（2304 chars）→ 解密后 **LRC**（2377 chars） | 空串（无翻译） | 空串（无罗马音） |
| `crypt=0, qrc=1`（`songId=496097762`） | `0`（int） | `1`（int） | **仍为 Hex 密文**（6944 chars）→ 解密后 **QRC-XML** | **Base64**（3120 chars）→ UTF-8 **LRC**（1352 chars） | **仍为 Hex 密文**（4096 chars）→ 解密后 **QRC-XML** |
| `crypt=0, qrc=0`（`songId=100`） | `0`（int） | `0`（int） | **Base64**（4176 chars）→ UTF-8 **LRC**（2377 chars） | 空串 | 空串 |

- **关键发现**：
  1. 响应中的 `qrc` 与 `crypt` 字段是 **整数标志位（`0`/`1`）**，**不是**密文字符串；逐字与逐行正文均落在 `lyric` 字段。
  2. 即使不传 `crypt=1`（默认 `crypt=0`），只要请求 `qrc=1` 获取逐字歌词，服务端返回的 `lyric` 与 `roma` **依然是 Hex 密文**；显式传 `crypt=1` 可使 `lyric`/`trans`/`roma` 三字段编码形态统一为 Hex 密文。
  3. 解密后的正文并非全是 QRC-XML：`trans` 译文以及无逐字资源的 `lyric` 解密后为标准 LRC 文本。

#### (2) 解密链准确步骤与算法事实
- **【来源明示】** 经 `QQMusicApi`（GPL-3.0，[`algorithms/__init__.py`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/algorithms/__init__.py) 与 [`algorithms/tripledes.py`](https://github.com/L-1124/QQMusicApi/blob/06692aa1e68e0b5c3fadab75b04fab2b42a84314/qqmusic_api/algorithms/tripledes.py)）、`QMusicWatch`（Apache-2.0，[`QqQrcDecoder.kt`](https://github.com/huanghao897/QMusicWatch/blob/e9886064c440aac44e92003f633d6017b0dd91eb/app/src/main/java/com/ronan/qmusicwatch/lyrics/QqQrcDecoder.kt) 适配 MIT 许可的 `wangqr/QQMusicDES`）与 `YAQMC`（GPL-3.0，[`qmapi/lyric.rs`](https://github.com/YAQMC/YAQMC/blob/8264c3e5cf528a14e8862755cfd1e6aadf20612b/crates/yaqmc-provider-qqmusic/src/qmapi/lyric.rs)）三方源码互证，加上上述匿名线上样本验证成功，完整解码链参数如下：

| 步骤 | 算法 / 规范 | 准确参数与关键差异 |
|---|---|---|
| **1. Hex 解码** | 十六进制字符串 → `ByteArray` | 去首尾空白；校验非空、长度为 **16 的倍数**（对应 8 字节 DES 块）、字符全属 `[0-9a-fA-F]` |
| **2. QQ 定制 Triple-DES** | **非标准 3DES（ECB 模式）** | **不可直接调用 JDK/JCE `DESede/ECB/NoPadding`**！存在三处历史定制差异：① S-Box 表中 S2[23]=`15`（标准为 `5`）、S4[53]=`10`（标准为 `0`）；② PC-2 压缩置换后 24 位（D 半部）索引偏移比标准 DES 错位 1 位（0-based 减 `27` / 1-based 减 `28`）；③ 64 位输入与密钥按 32 位小端字打包取位 |
| **2a. 密钥与级联方向** | 24 字节静态公开密钥（社区公开逆向常数），**DED 解密序** | `K1 = "!@#)(*$%"`（8B）、`K2 = "123ZXC!@"`（8B）、`K3 = "!@#)(NHL"`（8B）；对每个 8 字节块独立依次执行：**`DES_Decrypt(K3)` → `DES_Encrypt(K2)` → `DES_Decrypt(K1)`** |
| **2b. 块填充** | 零填充（无需 PKCS#7 去填充） | 服务端在 zlib 压缩后零填充至 8 字节边界；zlib 流自带结束标记，尾随 0 字节由 `Inflater` 自动忽略 |
| **3. Zlib 解压** | 标准 RFC 1950 zlib `inflate` → UTF-8 | 必须采用**有界流式解压**（如 `QMusicWatch` 设置上限 `2_000_000` 字符）防 zlib zip-bomb OOM；解码为 UTF-8 并移除可选 BOM（`\uFEFF`） |
| **4. 回退与守卫** | Base64 回退 + 可读性校验 | 当字段非 Hex（如 `crypt=0` 下的 `trans`/纯 LRC）时，按严格 Base64 → 严格 UTF-8（`CodingErrorAction.REPORT`）解码；拒绝含非空白控制字符的不可读二进制，禁止向 UI 透出密文乱码（参见 `QMusicWatch/LyricPayload.kt` 与 `YAQMC/qmapi/lyric.rs:124-131`） |

### 3.3 解码在分层中的归属论证（供协调者终审）

- **明确结论**：QRC 歌词解码归属 **`:data` 模块（T16-B 后端「歌词数据获取与解码」，Codex 主责 / agy 复核）**，采用纯 Kotlin 实现（无原生 FFI 依赖），**与 `DECISION.md` 的「解密层不自研」不冲突**。
- **依据**：
  1. **`DECISION.md` 原文界定范围明确**：`DECISION.md` 的「解密层是首版必备件 / 解密不自研」针对的是「常听曲目按加密下发（F0M0/AIM0 密文）设计……FFI 引入 qm-api-rs / YAQMC Core 的解密部分（该实现已通过外部样本的解密与随机拖动验证）」，即高复杂度、多算法变体（QMCv1/v2、RC4/Map、Footer 解析）且与音频随机 seek/字节偏移强耦合的**音频流媒体解密层**（原估算 1.5–6 人周）。
  2. **`DIVISION-AMENDED.md` 分层已定**：`DIVISION-AMENDED.md` 明确将「目录与歌词数据的获取与解码」划归后端 `:data`，且 T16-B 的工作范围明文包含「歌词读取与来源核验、**解码**、逐字/逐行时间轴数据模型、缺词数据降级标记」。
  3. **工程复杂度与边界隔离**：QRC 歌词解码是单一、自 2019 年至今未变的固定 24 字节密钥 + 定制 3DES + zlib 流程（纯 Kotlin 约 150 行、零第三方加密库依赖、零 native/ABI 打包负担）；将其留在 `:data` 可保持 `:rust-bridge` 的「3 函数纯音频解密 JNI 契约」纯粹，不让音频 FFI 模块承担文本协议职责。
  4. **许可证合规**：算法规范可参照 MIT 许可的 `wangqr/QQMusicDES`（并在仓库保留规范/致谢说明，或参考 Apache-2.0 的 `QMusicWatch` 思路独立编写），严禁从 GPL-3.0 的 `QQMusicApi`/`YAQMC` 复制源码。

### 3.4 测试向量方案与正确性判定标准

#### (1) 测试向量分级策略（零版权歌词入库）
1. **离线单测向量（可入库、无版权风险）**：
   - **DES 核心单块 KAT**：输入 8 字节块 `28EAF5BDF9C72A33`、密钥 `21402329284E484C`（即 `!@#)(NHL`），执行单次 QQ-DES 解密应精确等于 `B35AD16943327F27`（来源明示：`QMusicWatch/QqQrcDecoderTest.kt:11`），专用于锁定定制 S-Box 与 PC-2 偏移。
   - **合成端到端向量**：使用不含真实歌曲歌词的合成文本（例如参考 `YAQMC/qmapi/lyric.rs:66-79` 的公开合成测试串，或在单测内提供 `encodeForTest(syntheticQrcXml)` 加密回环），覆盖 QRC-XML、纯 LRC、Base64 回落、非法 hex、篡改密文、超上限 zlib 炸弹、不可读二进制拒收。
2. **线上复现样本（仅本地/联调脚本运行，不入库）**：
   - 匿名 POST `https://u.y.qq.com/cgi-bin/musicu.fcg` 调用 `music.musichallSong.PlayLyricInfo/GetPlayLyricInfo`，参数 `songId=496097762`（同时覆盖 QRC `lyric`、LRC `trans`、QRC `roma`）或 `songId=100`（纯 `lyric`），设 `crypt=1, qrc=1, trans=1, roma=1`。
   - **脱敏要求**：日志与验收报告只记录 `songID`、密文长度、`is_hex_16x`、解压后长度及结构命中布尔值，绝不提交完整歌词原文或完整密文。

#### (2) 解码正确性判定标准（QRC XML 结构特征）
1. **文本合法性**：UTF-8 严格解码无替代字符（`U+FFFD`），正文不含除 `\r`/`\n`/`\t` 外的 ASCII 控制字符（`< 0x20`）。
2. **QRC-XML 特征**（逐字主歌词/罗马音）：
   - 包含 XML 根元素 `<QrcInfos>` 与 `<LyricInfo>` / `<Lyric_1 ... LyricContent="..."/>`；
   - 提取 `LyricContent` 属性并反转义 XML 实体（`&#13;&#10;`、`&#10;`、`&#13;`、`&quot;`、`&apos;`、`&#39;`、`&lt;`、`&gt;`、`&amp;`）后，歌词行匹配 `^\[(\d+),(\d+)\](.*)$`（行起始毫秒、行时长毫秒）；
   - 行尾正文匹配至少一个逐字标记 `(.*?)\((\d+),(\d+)\)`（字词文本、字词绝对起始毫秒、字词持续毫秒）。
3. **LRC 特征**（无逐字回落或 `trans` 译文）：至少包含一个合法时间标签 `\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]`。
4. **失败降级**：未满足上述结构特征时，判定为「缺词/不可解析」并交由 T16-B 缺词降级标记处理，绝不把原始密文或 Base64 透传给 `:ui`。

### 3.5 后续 Kotlin 实现要点清单（供 T16-B 参考，不含实现代码）

1. **DTO 修订**：在 `Wire.kt` 的 `Lyrics` 请求模型补齐 `val crypt: Int = 1`；在 `LyricPayload` 视需要增加可选 `val crypt: Int? = null`、`val qrc: Int? = null`（均为整数标志，保持 `ignoreUnknownKeys = true`）。
2. **解码器位置**：放在 `:data` 内部（`internal object QrcDecoder`），不暴露至 `:domain` 或 `:ui`。
3. **QQ 定制 3DES 核**：独立实现定制 S-Box（含 S2[23]=15、S4[53]=10）、定制 PC-2 偏移、32 位小端打包及 DED 级联，切勿替换为 JCE `DESede`。
4. **流式有界解压**：使用 `java.util.zip.InflaterInputStream` 配合固定缓冲与字符/字节硬上限（建议 2 MB / 2,000,000 chars），超时/超限立即中止并抛受控异常。
5. **双通道容错**：先按严格 Hex（长度 16 的倍数）走 3DES+zlib；否则按严格 Base64 + `CodingErrorAction.REPORT` UTF-8 走明文路径；两路皆非合法 QRC/LRC 则返回空/降级。
6. **解析与对齐**：先提取 `LyricContent` 并反转义 XML 实体，优先按 QRC 逐字解析，失败再回落 LRC 逐行解析；`trans`/`roma` 独立解码后按时间戳对齐（保留 `QMusicWatch` 的 ±350 ms 容差或精确匹配策略，由 T16-B 设计敲定）。
7. **安全与日志**：密文与歌词全文均不打入日志；单测仅使用单块 KAT + 合成 XML，不入库真实歌曲歌词。

### 3.6 待真机/联调验证项

1. **登录态与会员曲目歌词**：在 K80 实登后，抽测 2–3 首绿钻/加密会员曲目（如 E3 测试集样本）调用 `GetPlayLyricInfo(crypt=1, qrc=1, trans=1, roma=1)`，确认会员曲目歌词无额外加密层或差异字段。
2. **多语种与特殊曲目边界**：抽测纯音乐（无歌词）、含日文/韩文罗马音与中文译文的曲目，核验 `trans`（LRC）与 `roma`（QRC-XML）的时间轴对齐表现。
3. **无逐字降级**：抽测无 QRC 逐字数据的老歌，验证 `crypt=1, qrc=1` 下平滑回落到 LRC 逐行解码。

---

## 四、影响清单（若上述提案获采纳）

| 受影响契约 / 文档 / 模块 | 影响内容 | 性质 | 建议落地阶段 |
|---|---|---|---|
| **T04 规格**（`Navigation.kt`、`LoginWebView.kt`、`LoginActivity.kt`、`app/AndroidManifest.xml`） | ① `WebViewRestrictionSpec` 允许 `javascript=true`、`domStorage=true`，同时将 `thirdPartyCookies=false` 与既有死锁项写入构造不变量；② 主帧导航白名单扩为 9 域精确 HTTPS 源并允许 `POST`；③ `shouldInterceptRequest` 改为放行合法 HTTPS 子资源、阻断非 HTTPS；④ 补 `onPageStarted` 二次白名单核验、Cookie + `WebStorage` 清理、`excludeFromRecents`；⑤ `callbackCode` 修正 `+` 号解码；⑥ 接入 `wtloginmqq://ptlogin/qlogin` 子帧外跳（`setPackage` 锁定 QQ/TIM + 用户确认 + 未装兜底） | 修订已冻结 T04 规格（需 Codex 复核 + 协调者批准） | **E2 真机联调前置 / E3 同步补丁**（S2 K80 实登前必须落地，否则真机 OAuth 必阻塞） |
| **T02 协议 DTO**（`Wire.kt`、`docs/protocol-field-map.md`） | `Lyrics` 请求体新增 `crypt: Int = 1`；`LyricPayload` 可选补整数标志 `crypt`/`qrc`；`protocol-field-map.md` 补充 `crypt=1` 密文形态与 2×2 矩阵结论 | 增量修订 T02 DTO（向后兼容） | **T16-B（E5 末）** 或随 E3 协议小修一并登记 |
| **T16-B 范围**（`DIVISION-AMENDED.md`） | 明确 QRC 定制 3DES + 有界 zlib 解码归属 `:data` 纯 Kotlin 实现，不进入 `:rust-bridge` 音频 FFI，不触碰 `DECISION.md`「音频解密不自研」红线；验收含 KAT + 合成向量 + zip-bomb 防护单测 | 澄清实现归属（不改分工归属） | **T16-B（E5 末验收、E6 接入）** |
| **`:domain` 契约**（`Ports.kt`、`QrLoginPort.kt`） | **无影响**（WebView 收口与 QRC 解码均完全封装在 `:data` 内部，不泄漏任何协议/加密细节至 `:domain`） | 零变更 | — |
| **`:rust-bridge`（T08）** | **无影响**（保持 3 函数纯音频解密 JNI 契约，不耦合歌词解码） | 零变更 | — |
