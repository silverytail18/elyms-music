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
