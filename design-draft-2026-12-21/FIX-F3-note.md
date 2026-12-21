# 修订说明 F3：修复 R2 复核阻断一、阻断二（V3 WebView）

- **对应复核**：`REVIEW-R2-codex-on-v3v4v5.md` §1、§2、§3（R2 阻断一、阻断二及两项附带建议）
- **修订分支**：`silverytail18/verify-agy-webview`（在 `46b2f06` 之上继续提交）
- **修订提交**：
  - `1ea2a23` `fix(verify): 修复 T04 漏报最终 started 失配处置与顶层失配即时作废`
  - `acd40af` `test(verify): 修正失配复用预期并补无最终 started、不递归空白页与即时作废单测`
  - 本说明与 `docs/t04-webview-spec.md` 同步提交（见本分支最新提交）
- **新增依赖**：零（未改动任何 `build.gradle.kts`、`gradle.lockfile` 或 `verification-metadata.xml`；按全局红线未在本机运行 Gradle，待 GitHub Actions 验证）。

---

## 一、阻断一修复：漏报最终 `onPageStarted` 时的失败处置与空白页不递归

### 原问题
`LoginClient` 仅在 `onPageStarted` 命中失配时触发 `stopLoading()` + `onDisallowedPage`（`about:blank` 遮蔽并取消尝试）。当重定向链仅看到白名单首跳 `onPageStarted`、最终 `onPageFinished` 与实际顶层 `view.url` 均为非白名单时，`LoginNavigationController.onPageFinished` 仅清空来源并返回 `null`，`LoginClient.onPageFinished` 忽略返回值，导致非白名单页可继续显示且登录尝试未取消。

### 改法（`data/src/main/kotlin/my/elyms/music/data/account/LoginWebView.kt`）
1. 在 `LoginNavigationController` 增加 `containmentTriggered` 一次性遮蔽状态（在 `prepareInitialLoad` 发起新合法加载时重置）以及显式结构化返回值 `PageFinishedDecision`（`Confirmed` / `BlankContainment` / `StaleOrFailedUnconfirmed` / `MismatchContainment` / `AlreadyContained`）与 `PageStartedDecision.AlreadyContainedStopOnly`。
2. `onPageFinished(url, currentViewUrl)` 按实际顶层 `currentViewUrl` 严格区分：
   - **自身 `about:blank`**：仅当 `containmentTriggered == true` 且 `url == "about:blank"` 且 `currentViewUrl` 为 `null` 或 `"about:blank"` 时返回 `BlankContainment`，不递归触发遮蔽与取消。
   - **实际顶层非白名单失配**（含漏报最终 `onPageStarted`、白名单完成 URL 伴随非白名单 `currentViewUrl`、或 `containmentTriggered == false` 时出现非自身 `about:blank`）：立即清空 `confirmedMainFramePage`、`pendingMainFrameTarget` 与在途 `pendingExternalJump` 并通知关闭弹窗；首次触发置 `containmentTriggered = true` 并返回 `MismatchContainment`，重复触发返回 `AlreadyContained` 避免二次遮蔽/取消。
   - **迟到通知或白名单页加载失败**（实际顶层仍在 9 域白名单内，或 `currentViewUrl == null` 而 `url` 在白名单内）：保持 `confirmedMainFramePage = null`、不误触发 `about:blank` 遮蔽与取消，且当新白名单 `pendingMainFrameTarget != url` 且无加载错误时不覆盖在途新目标，返回 `StaleOrFailedUnconfirmed`。
3. 抽出 `handlePageStarted` / `handlePageFinished` 共享分发函数供 `LoginClient.onPageStarted` / `LoginClient.onPageFinished` 与 JVM 单测直接共用：`MismatchBestEffortStop` 与 `MismatchContainment` 均执行 `stopLoading()` + 一次性 `onDisallowedPage`（遮蔽为 `about:blank` 并取消 `LoginMachine` 尝试）；`AlreadyContainedStopOnly` 仅 `stopLoading()` 不重复触发 `onDisallowedPage`；`BlankContainment` / `AlreadyContained` / `StaleOrFailedUnconfirmed` 不触发遮蔽。
4. `decideOverrideUrlLoading` 主帧白名单放行步骤增加 `containmentTriggered` 守卫，避免已触发遮蔽的容器被残留导航切离 `about:blank`。
5. 口径约束：平台 `onPageStarted`/`onPageFinished` 调度与非展示行为不表述为平台硬保证，仍保持「应用层收到失配通知时一次性遮蔽取消、绝不消费回调、绝不拉起外跳，不展示为真机实测目标」的口径。

---

## 二、阻断二修复：实际顶层失配时即时作废旧来源与在途外跳待确认

### 原问题
`decideOverrideUrlLoading`（回调检查）、`evaluateExternalJump` 与 `confirmExternalJump` 在发现实际顶层 `currentViewUrl` 与 `confirmedMainFramePage` 不符时，仅拒绝当前调用而未清空旧来源和/或未通知关闭在途待确认外跳；确认 A 挂起外跳后传入顶层 B 失配、再传回 A，无新加载确认仍可用旧请求提交得到 `ReadyToLaunch`。

### 改法（`data/src/main/kotlin/my/elyms/music/data/account/LoginWebView.kt`）
1. **`decideOverrideUrlLoading` 回调分支**：发现 `currentViewUrl == null || currentViewUrl != confirmed.url || !allowedPage(confirmed.url)` 时，在锁内立即清空 `confirmedMainFramePage = null` 与 `pendingExternalJump = null`，锁外触发 `onDismissExternalJumpPrompt()`（若原存在在途弹窗），再返回 `Reject(CALLBACK_ORIGIN_MISMATCH)`。
2. **`evaluateExternalJump`**：发现实际顶层与 `confirmedMainFramePage` 失配时，在锁内立即清空 `confirmedMainFramePage = null` 与 `pendingExternalJump = null`，锁外触发 `onDismissExternalJumpPrompt()`（若原存在在途弹窗），再返回 `Rejected(ORIGIN_MISMATCH)`。
3. **`confirmExternalJump`**：若 `active != request` 直接返回 `Aborted(REQUEST_MISMATCH)` 不误伤其他在途请求；一旦命中 `ORIGIN_UNCONFIRMED_OR_MISMATCH`，同时清空 `pendingExternalJump = null` 与 `confirmedMainFramePage = null` 并在锁外触发 `onDismissExternalJumpPrompt()`，阻止后续复用旧来源。

### 原错误测试预期更正说明（`data/src/test/kotlin/my/elyms/music/data/account/WebViewPolicyTest.kt`）
- 原 `WebViewPolicyTest.kt:492–515`（`wtloginmqqExternalJumpDecisionsDeduplicationAndFivePointRecheck`）、`195–218`（`executionPointBEnforcesConfirmedOriginCallbackIsolationAndSubframeBan`）与 `529–542`（`confirmExternalJump` 第 1 分支后直接 `reTrigger()`）均在触发顶层失配后未重新加载确认就直接继续复用旧来源——该测试预期本身与研究稿 §1.3 即时作废冲突、属于错误预期。
- 已在 `acd40af` 中一并更正：三处均改为先断言失配后 `confirmedPage() == null` 且传回旧 URL 持续拒绝（`UNCONFIRMED_ORIGIN` / `CALLBACK_UNCONFIRMED_ORIGIN`），再通过完整 `prepareInitialLoad -> onPageStarted -> onPageFinished` 重新确认（新 `pageToken`）后继续后续分支测试。

---

## 三、补测清单（`acd40af`，`WebViewPolicyTest.kt`）

1. **新增 `executionPointDMissedFinalOnPageStartedTriggersOneShotContainmentAndNonRecursiveBlank`**：
   - 覆盖仅见白名单首跳 `onPageStarted`、漏报最终 `onPageStarted`、直接 `onPageFinished(evil, evil)` 的路径，验证一次性遮蔽（`about:blank`）、取消 `LoginMachine` 尝试（状态转 `Cancelled`）及 `about:blank` 同步回调零递归；
   - 覆盖遮蔽后重复失配 `onPageFinished`/`onPageStarted` 不二次遮蔽；
   - 覆盖迟到 `onPageFinished(authUrl, xloginUrl)` 不误触发遮蔽且保留在途白名单 `pendingMainFrameTarget`；
   - 覆盖白名单完成 URL 伴随非白名单 `currentViewUrl` 时触发遮蔽并关闭在途外跳弹窗；
   - 覆盖非自身 `about:blank` 首次触发一次性遮蔽、随后自身 `about:blank` 不递归。
2. **新增 `topLevelOriginMismatchImmediatelyInvalidatesOriginAndPendingExternalJump`**：
   - 分别覆盖 `evaluateExternalJump`、`decideOverrideUrlLoading`（回调）与 `confirmExternalJump` 三条失配分支：确认 A → 挂起外跳 → 传入顶层 B 失配 → 断言来源清空、在途外跳清空、`onDismissExternalJumpPrompt` 被调用 → 再传回顶层 A（无新加载确认）断言旧 `confirmExternalJump` 失败（`NO_PENDING_REQUEST`）且回调与外跳持续拒绝。
3. **补强 `executionPointCHandlesMainFramePostCallbackBlockingAndSubresourcePolicy`**：
   - 补测非主帧显式 `:443` 放行与非默认端口 `:8443` 拒绝，对齐 `Navigation.kt:268–276`。
4. **更新 `executionPointDInvalidatesOriginOnRedirectMismatchAndLoadErrors`、`executionPointBEnforcesConfirmedOriginCallbackIsolationAndSubframeBan`、`wtloginmqqExternalJumpDecisionsDeduplicationAndFivePointRecheck`、`controllerAndLoginMachineRejectStaleCallbackAfterT03GenerationChange`**：对齐 `PageFinishedDecision` 与即时作废语义。

---

## 四、R2 附带建议处理

1. **证据表第 2 行「全由 JS 驱动」移入推断栏**：已在 `docs/t04-webview-spec.md` §一第 2 行删去「（登录界面与提交全由 JS 驱动）」，仅保留单样本观察事实「静态 `<form>` = 0」；将 JS 驱动推断迁至第 6 行（`推断 / 风险判断`）并明注静态表单计数不能直接证明全部运行路径。
2. **`Navigation.kt:268–276` 子资源端口限制补记进规格**：已在 `docs/t04-webview-spec.md` §二执行点 C 明确补记非主帧请求限「无显式端口或仅限 `:443`（`port == -1 || port == 443`）」，并在 `WebViewPolicyTest.kt` 补齐正负端口断言。
3. **`docs/t04-webview-spec.md` §二失配处置描述对齐**：已同步更新 §二「页面来源分离状态模型」「执行点 B」「执行点 D」「外跳决策」及 §五单测清单，使规格描述与 `1ea2a23` / `acd40af` 实现完全一致。
