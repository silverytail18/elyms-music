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
