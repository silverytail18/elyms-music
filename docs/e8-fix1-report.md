## 件 5

### 根因与证据

REDMI K80 上的 0.2.0（code 2）实报扫码页无法截屏。基线 `ad11fb2` 的 `app/src/main/kotlin/my/elyms/music/LoginActivity.kt:36` 在 `onCreate` 中调用 `window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)`。该标志作用于整个窗口，后续显示的 `QrLoginScreen` 也受限制。

### 改动文件与取舍

按银拾要求，`LoginActivity.kt` 删除上述调用和 `WindowManager` 导入。即使最初意在保护 WebView 内的凭据输入，窗口级限制也会阻止截取二维码。本轮直接移除，不按页面分段切换。登录流程、WebView 清理及清单中的非导出和最近任务排除设置保持不变。

### 新增测试与本地自查

`.github/workflows/android.yml` 在 `verify` 检出源码后用 awk 检查 `LoginActivity.kt`，出现 `FLAG_SECURE` 即报告文件和行号并使构建失败。本地解析 YAML 并执行该步骤，修复后退出码为 0，输入基线源码时命中第 36 行并返回 1，文件缺失时返回 2。已比对 Kotlin 源码，仅删除上述两行，无剩余 `WindowManager` 引用。`git diff --check` 通过。本机未运行 Gradle，编译与全量单测待协调者通过 GitHub Actions 验证。

### 残留风险

整个登录窗口均可被截屏或录屏，画面可能包含有效二维码或敏感输入。源码检查只覆盖该文件中的字面标志名，注释提及也会触发，无法检测其他位置间接设置的窗口标志。仍需在 K80 真机复验二维码截屏。
## 件 2

**根因与证据**　基线 `ad11fb2` 的 `MainActivity` 已声明 `MAIN` 和 `LAUNCHER`，但 `<application>` 缺少 `android:icon` 和 `android:roundIcon`。`git ls-tree -r --name-only ad11fb2 app/src/main/res` 无输出，应用未提供桌面图标资源。

**改动文件**（相对 `app/src/main/`）

- `AndroidManifest.xml` 将 `android:icon` 和 `android:roundIcon` 均设为 `@mipmap/ic_launcher`。
- `res/mipmap-anydpi-v26/ic_launcher.xml` 使用 `@color/ic_launcher_paper` 背景和 `@drawable/ic_launcher_foreground` 前景，由启动器按形状裁切。
- `res/drawable/ic_launcher_foreground.xml` 在 108 dp 画布中央绘制直径 56 dp 的墨色圆盘与宣白播放三角。`res/values/colors.xml` 定义宣白 `#F5F2EC` 和深墨 `#191715`。
- `res/mipmap-anydpi/ic_launcher.xml` 提供同名 48 dp 矢量兜底，供 API 21–25 使用。当前 `minSdk = 29`，安装范围内使用自适应版本。

**新增测试与本地自查**　仅改清单和资源，未新增 JVM 用例。用 Python 解析 XML，核对两个图标属性、前后景引用、颜色、圆盘圆心和三角顶点范围，断言通过。`aapt2 compile --dir app/src/main/res` 编译通过，检查输出压缩包得到以下 4 项，完整性校验通过。

```text
drawable_ic_launcher_foreground.xml.flat
mipmap-anydpi-v26_ic_launcher.xml.flat
mipmap-anydpi_ic_launcher.xml.flat
values_colors.arsc.flat
```

**残留风险**　本地未跑 Gradle，资源链接、清单合并、全量单测和 APK 内图标引用待协调者通过 CI 及产物解包验证。REDMI K80 桌面实际裁切效果待真机复验。
## 件 3

### 根因与证据

基线 `ad11fb2` 中，`ShellMotion.kt` 的胶囊和 `MainActivity.kt` 的迷你条分别用 `navigationBarsPadding()` 再加 `gestureGap`（8dp）。当导航栏底部 inset 为 0～8dp 时，胶囊离屏底仅 8～16dp，低于 `ElymsMetrics.kt` 中的 `safeBottom`（20dp）。三键 inset 为 48dp 时则留了 56dp。`CatalogListPane.kt` 的一级列表按 144dp 加实际 inset 留白，底部渐变固定 164dp，二者与双岛位置未同步。

### 改动文件

- `ui/catalog/DockInsets.kt` 新增纯函数 `dockBottom`，取实际底部 inset 和 20dp 的较大值。从 `ui/catalog/CatalogListPane.kt` 移入 `primaryListBottom`，以该净空替换设计留白里已计入的 20dp。一级列表、推荐页和空态沿用同一入口。
- `ui/catalog/ShellMotion.kt` 在双岛共同容器上应用一次净空，保留横向导航栏避让。底部渐变高度与列表留白一致，双岛高 112dp，上方保留 32dp 渐变区。
- `app/.../MainActivity.kt` 的迷你条只额外让出 44dp 胶囊和 8dp 岛间距，仍随空队列隐藏。

### 新增测试与本地自查

`ui/catalog/DockInsetsTest.kt` 新增三项 JVM 测试。下表距离均从屏底起算，单位为 dp。

| 场景 | 底部 inset | 胶囊下沿 | 迷你条下沿 | 一级列表留白与渐变高度 |
| --- | ---: | ---: | ---: | ---: |
| 手势及下限边界 | 0、4、8、20 | 20 | 72 | 164 |
| 三键 | 48 | 48 | 100 | 192 |
| 2K 手势合成样例（4 倍密度） | 32px 换算为 8 | 20（80px） | 72 | 164 |

`ui/catalog/CatalogUiControllerTest.kt` 将零 inset 时的列表留白期望值从 144dp 更新为 164dp，保留 20dp、48dp 两项断言。

本地用独立 Kotlin 2.0.21 编译器（JVM 17 目标）、Compose UI Unit 1.7.6 和 JUnit 4.13.2 运行 catalog 包的三组 JVM 测试，结果为 `OK (17 tests)`，含新增 3 项。为隔离 Android UI，临时目录中从源码原样提取了 `ElymsInsets` 和 `AppTab.indicatorIndex`。已核对双岛容器、迷你条和列表调用点，`git diff --check` 通过。未运行 Gradle，完整 Compose 与 app 编译及全量单测由协调者后续 CI 验证。

### 残留风险

2K 样例的密度和 inset 为合成输入。REDMI K80 实际上报值、双岛视觉位置、列表滚到底时的净空及横屏侧边导航栏避让仍待真机复验。
## 件 4

### 根因与修法

按银拾反馈的“内容从开头播放”场景，选 **① 片段本地时间**。基线的播放器快照和进度条从 0 走，歌词锚点却加了整曲区间起点，点行又减去起点，播放页另显示一个带起点的“整曲”时钟。合成区间为 45,572–75,751 ms 时，旧代码在位置 0 就选中第 4 行（45,572 ms），预期仍在前奏。另一个区间为 20,000–50,000 ms 的用例中，点击 15,000 ms 的行会定位到 0。两项均在基线代码上复现。

本件将原始行、字时间戳直接与片段位置比较。试听高亮范围为 `[0, 窗口长)`，点行与拖动允许到达终点，越界钳制。官方整曲区间保留为范围提示。这样可以在不改变任何媒体裁剪的前提下消除上述偏移。未选②，因没有证据证明独立文件含有可再裁的完整前段，直接从文件内 45,572 ms 开始裁一个约 30 秒的片段可能没有输出。

### 证据与候选排序

1. **首要嫌疑 (b)，内容起点与 UI 假设不一致。** `PlaybackResolver.filename` 为 Preview 请求 RS02，`resolveItem` 校验返回文件名，`address` 要求去掉查询串的路径与请求文件名完全一致。`PlaybackSources.prepare` 读取 URI 路径末段，因此该正常路径会取 `clipStartMs = 0`。旧锚点多出恰好一个起点，与反馈吻合。文件内 0 对应全曲哪一秒无法由文件名证明。[E3 记录](e3-source.md)只核过元数据和取址，未访问媒体。
2. **次要可能 (b)，实际交付中段或走其他分支。** 若 RS02 本身就是中段且歌词为整曲时间，旧加法本来正确。正常 RS02 文件名匹配失败会在取址阶段被拒，未发现静默二次裁剪路径。另有非 RS02 请求被响应显式标为 preview 的分支，此时从文件内 `grant.startMs` 裁剪。两类交付在 `PlayerSnapshot` 中均只有 Preview 区间，不带文件内起点。
3. **(a) 单位与 (c) 时长合成均不支持本次错位。** `PlaybackResolver.metadata` 在 `size_try > 0` 且区间有效时直接读取两个整数。[E3 样本](e3-source.md)为 45,572–75,751 ms，差 30,179 ms，支持毫秒直读。既有单测中的小整数不能证明单位为秒。`PreparedPlayback.Preview.durationMs` 为终点减起点。`PlaybackService` 以文件内起点加此长度作终点，两端各乘 1,000 转微秒，故 RS02 裁 [0, 30,179) ms，其他显式试听裁 [45,572, 75,751) ms。`PlaybackEngine` 试听从 0 装载并取该窗口长，`EnginePlayerPort` 透传位置和时长，无第二次平移。
4. **排除本例的 offset 标签因素。** `QrcLyricsMapper` 按毫秒读取 QRC 行、字，LRC 分数位按 1/2/3 位分别乘 100/10/1。两种解析均跳过独立的 `[offset:]`。合成文档不带标签即可复现，未见与本次偏移相关的证据，未改解析器。

### 改动文件与新增测试

- `ui/src/main/kotlin/my/elyms/music/ui/lyrics/` 下的 `LyricsTimeline.kt`、`LyricsUiController.kt`、`LyricsUiState.kt` 统一锚点、外推上限、行判定、点行、进度和拖动的窗口边界。已知时长与授权跨度不同时取较小者，未知时长仍禁用定位。
- 同级 `player/PlayerScreen.kt` 去掉额外的整曲动态计时，保留试听范围和片段进度。未改播放器的整曲投影数据。
- `ui/src/test/kotlin/my/elyms/music/ui/lyrics/LyricsUiControllerTest.kt` 新增非零起点的位置序列，覆盖前奏、换行、终点、越界、回跳、逐字半程和窗口外点击无高亮。`LyricsTimelineTest.kt` 新增锚点与 seek 的起止、负值、超界、长短时长不一致和时长未知用例。两文件同时更新旧坐标断言。

### 本地自查与残留风险

- 用独立 Kotlin 2.0.21 编译器（JVM 17 目标）编译 domain、歌词非 Compose 逻辑、依赖的状态类、测试替身、颜色令牌及上述两组测试，JUnit 4.13.2 返回 `OK (20 tests)`。`git diff --check` 通过。`PlayerScreen.kt` 仅静态核对调用、导入和剩余计时来源。未运行 Gradle，Android 构建与全量单测待协调者 CI。
- 本件按简报①调整 [T15 末段](t15-lyrics-contract.md) 的 UI 换算口径，未修改歌词文档、冻结层或版本号。若实际音频从中段起唱，统一按本地时间会使歌词落后，尤其需复验上述显式裁剪分支。若两种内容起点并存，后续需评审如何向 UI 提供可靠的内容起点，单凭当前快照无法区分。
- 保持 E4 T10 五护栏，仍限官方窗口、不写试听断点、不记整曲历史、默认到尾停止且重播从头、拒绝加密试听。未改 seek 引擎和 200 ms 外推上限。合成测试不测 P8 首个有效输出偏差 ≤200 ms。实际首句、点击后对轴和终点表现待银拾在 K80 复验。
## 件 1

### 根因与证据

基线 `ad11fb2` 的 `MusicHost` 在 `key(generation)` 内用 `if (!inSettings)` 包住播放绑定的 `DisposableEffect(app)`。点击齿轮后，该调用从组合中消失。在本项目的 Kotlin/Compose 版本下，后续 `headerActions` 重组读到了原先保存的 `ElymsApplication`，强转为 Compose lambda 时崩溃。异常发生在设置内容组合和旧副作用释放之前。

在仓库外用 Kotlin 2.0.21、同版 Compose 编译器插件、Compose Runtime/UI 1.7.6 和 Robolectric 4.14.1（API 34）做了前后对照。使用真实 `MainActivity.kt` 中的 `MusicHost`、主壳、`ThemeSettingsHost` 和 `SettingsScreen`，由替身提供应用、代次和端口，使用 `RenderNode` 逐帧绘制。通过语义树调用「设置与关于」齿轮的 `OnClick`，基线第一次点击即复现，启用编译器 sourceInformation 后重跑仍同栈。

```text
ClassCastException: my.elyms.music.ElymsApplication cannot be cast to androidx.compose.runtime.internal.ComposableLambdaImpl
    at androidx.compose.runtime.internal.ComposableLambdaKt.rememberComposableLambda(ComposableLambda.kt:629)
    at my.elyms.music.MainActivityKt.MusicHost(MainActivity.kt:189)
```

单独驱动 `CatalogShellContent` 的设置推入和返回可通过。保留完整宿主，仅固定副作用调用位置后，连续三次点击和系统返回通过。第一轮模拟释放后撤回端口，第二轮保留端口，第三轮撤回端口并传入 1.50 GiB 和已登录快照。各轮均检查设置标题、缓存、账号、关于和返回后的端口状态。三次返回后累计获取/释放依次为 2/1、3/2、4/3，余下的一次由当前主壳持有。

其余路径复核如下。

- `releasePlayback` 在最后一个宿主释放时解绑，`unbind()` 在 `bound == false` 时跳过系统调用。`onServiceDisconnected` 不写端口，服务销毁时由 `onEngineChanged(null)` 撤回端口。替身未调用系统解绑也能复现同一异常。
- 设置初页为 `SETTINGS`，`CONFIG` 只在选定主题或从有编辑目标的背景页返回时进入。主界面已获取主题控制器和背景网关，主题初值为 `ThemeUiState()`，配置在 IO 调度器读取。主题行读取组合中的配置和回调。选图注册、共享转场和背景录制在修复后的同一路径可通过。
- 缓存读取缺省为 2 GiB，`CacheUiState` 将非整档映射为 null，`SlidingPill` 在索引为 -1 时不绘制滑块。加载、缓存和主题逻辑均未改动。

### 改动文件与新增测试

- `app/src/main/kotlin/my/elyms/music/MainActivity.kt` 固定 `DisposableEffect(app, settingsOpen)` 的调用位置。进入设置时释放旧绑定，设置页不获取绑定，返回时重新获取。保留目录组合、播放服务生命周期和缓存占用语义。
- `ui/src/test/kotlin/my/elyms/music/ui/settings/SettingsHostRegressionTest.kt` 在现有 JUnit 中检查宿主源码，防止恢复条件移除副作用的结构，并检查显隐键与获取/释放配对。基线失败，修复版通过。此检查依赖源码写法，重构时须同步复核。上述 Robolectric 对照仅在临时环境执行，未引入新依赖或改动依赖锁。

### 本地自查与残留风险

独立 Kotlin/JVM 编译通过 domain、ui 主源码及上述宿主验证所用 app 源码（应用和服务使用替身）。JUnit 4.13.2 运行 `SettingsUiStateTest`、`SettingsUiControllerTest` 和新增测试，18 项通过。`git diff --check` 通过。本机未运行 Gradle，完整构建和全量测试由协调者后续 CI 验证。

已确认代码层的可复现崩点。未取得 K80 原始崩溃栈，模拟环境未覆盖真实 Media3 服务和设备 GPU。另在强制使用软件 Bitmap 画布时，主壳在点击前就会因 `drawRenderNode` 失败，触发时机与本件不符，未改绘制路径。仍需银拾用签名包在 K80 上分别于空闲和播放中反复打开设置、返回，确认页面与播放状态。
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
