## 件 6

### 根因与证据

基线 `ad11fb2` 的 `LoginActivity.kt:38–60` 只创建了占位 WebView，清理完成后只调用 `newQrLogin()`、显示 `QrLoginScreen` 并观察扫码提交。第 45 行明确写着 “Real OAuth entry URL + LoginMachine + AuthGateway wiring belongs to §4实登前置.”。`AccountRuntime.kt:141–151` 仅提供扫码登录工厂，`LoginMachine.kt:20–22` 的 `AuthGateway` 在生产侧只有接口。因此点登录只能进入扫码。

入口和回调契约核对一致。E3 研究第 62、107 行与 `docs/t04-webview-spec.md:15,32` 指定 `https://graph.qq.com/oauth2.0/authorize` 移动入口、`client_id=100497308` 和授权码模式。`Navigation.kt` 规定精确回调为 `https://y.qq.com/portal/wx_redirect.html`，参数限定为 `login_type=1`、`surl=https://y.qq.com/`、本次 `state` 和 `code`。未增加放行域名或回调参数。E3 第 359 行所述兑换已有 `Wire.kt:28` 的请求模型。`MusicuCandidateProbe` 返回未确认的归属证据，`CandidateVerifier.verify` 要求本人确认，直接连接两者会导致验证失败。

### 改动文件与行为

- `app` 的 `LoginActivity.kt`、`ElymsApplication.kt` 与 `data` 的 `AccountRuntime.kt` 接入同一套账号服务。默认启动网页授权，同页切换保留 WebView 和扫码端口，各自受原期限与代次约束。两路任一进入 `Committed` 即调用 `finish()`，主壳按既有 `onStart → attach` 刷新账号。失败、超时和取消可手动重开授权，风控停机不自动重试。
- `data` 新增 `OAuthLogin.kt`、`LoginExchange.kt`，从 `HttpQrGateway.kt` 提取共用响应检查与封装。IO 线程执行授权码兑换和本人歌单探针，展示核验后的昵称，显式确认才交还证据。等待受本次 120 秒总期限约束，取消会释放等待。原 `LoginMachine.callback` 经 `AccountVault.login` 在共享凭据库提交，未把凭据写进普通设置或日志。
- `data` 新增 `OAuthBrowser.kt`，复用 `applyRestrictions`、`boundClient`、`loadInitialUrl`、启动和销毁清理门控。`LoginWebView.kt` 仅更新注释。外跳使用既有单弹窗决策和五项复查，每次确认后按包名顺序尝试 QQ、TIM，均无法打开时提示并保留网页。`LoginActivity` 仍为非导出，`data/src/main/AndroidManifest.xml:2` 已声明联网权限。
- `app/build.gradle.kts` 与 `app/gradle.lockfile` 仅补已有 JUnit 测试依赖及锁定项。版本号、冻结模块、两台登录状态机均未改动。

### 新增测试与本地自查

- `app/src/test/kotlin/my/elyms/music/LoginEntryTest.kt` 3 项覆盖默认网页、同页来回切换保留扫码尝试、取消命令、两路提交触发退出及非提交状态不退出。
- `data/src/test/kotlin/my/elyms/music/data/account/OAuthLoginTest.kt` 4 项使用合成响应，覆盖入口与回调拼接、兑换和身份探针、确认前不提交、提交后重开凭据库、取消后迟到确认、扫码抢先提交、HTTP 失败、限流与超时。
- 独立 Kotlin 2.0.21 编译器分组检查生产 Kotlin 源码和账号测试，使用 Compose 与序列化编译插件、Android 14 测试类库及临时生成的 `R`、`BuildConfig` 桩，末次调整增量复编通过。JUnit 4.13.2 直接运行新增用例为 `OK (7 tests)`。首次扩跑时两个既有扫码用例因普通 JVM 缺少原生 `SystemClock.elapsedRealtime` 失败，在仓库外用临时时钟桩触发现有 JVM 回退后，新增用例及账号回归共 `OK (65 tests)`。未在本机运行 Gradle，正式构建、锁文件解析、合并清单和全量单测待协调者 CI。

### 残留风险

以上只验证代码与合成行为。真实网页渲染、第三方 Cookie 关闭时的风控交互、回调实际参数和来源时序、HyperOS 唤起与切回、账号实登及主壳数据刷新均待银拾在 REDMI K80 验证。外跳沿用 E3 的官方安装包信任前提。页面切换不会续期，超过原期限需重新授权。件 5 同改 `LoginActivity.kt`，拣入时保留件 5 的截屏改动。
