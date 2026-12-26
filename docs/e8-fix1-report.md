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
