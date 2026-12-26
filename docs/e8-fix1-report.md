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
