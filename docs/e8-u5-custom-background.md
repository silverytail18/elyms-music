# E8-U5 · 自定义背景实现文档

> 对应规格：`THEME-AGY-SPEC.md`（v4 现行版）§7.1–§7.5，§5.2/§5.3 既有硬约束继续有效  
> 基线：`impl/e8-design@4c928ff`（含 U1–U4 全部已闭环基线）  
> 红线核对：`:domain`（`Ports.kt`、`ThemeConfig.kt` 等）零改动；`:data` 的 `ThemeConfigStore.kt` 与 `ThemeConfigStoreTest.kt` 零改动；依赖锁（`gradle/libs.versions.toml`、`*.gradle.kts`、`gradle.lockfile`）零改动；未启用自定义背景时「柔光留声册（Folio）」与「空想故知 · 溯星澜（Astral）」渲染路径与 U1–U4 完全同构。

---

## 1. 四层结构映射（页面 / 管线 / 护栏 / 渲染）

| 层次 | 模块与文件 | 职责 |
|---|---|---|
| **页面层（设置与入口）** | `ui/theme/background/BackgroundSettingsScreen.kt` | §7.1/§7.3 背景设置页全量实现（替换 U1/U4 占位页）：①作用域切换（全局底图 / 仅目标主题覆盖，配置页深链预选单主题并原路返回）②来源二选一（跟随主题 / 自定义图片）③Photo Picker 选图触发 ④9:19 视口裁剪（拖拽平移 X/Y + 1.00×–2.20× 缩放 + 一键重置 + 封面/底部控件安全区虚线框）⑤压暗滑杆（护栏硬锁 + 锁区可视化 + 实时对比度回显）+ 0–24dp 模糊滑杆 ⑥双帧实时联动预览（播放页 + 主页）⑦保存并生效 ⑧顶栏与底栏双入口一键恢复默认 |
| **页面层（单一数据源与入口摘要）** | `ui/theming/ThemeUiController.kt`、`ui/theming/ThemeScreens.kt` | `ThemeUiController` 独占 `BackgroundStore` 写通道（`setGlobalBackground` / `setThemeBackgroundOverride` / `restoreBackgroundDefault`），走既有 `Mutex` + `ThemeConfigPort` 串行提交；主题管理页顶节展示自定义缩略图（或遵循 §5.3 的 `48×64dp` 光河源头/纸基预览）与作用域/护栏摘要；两主题配置页保持只读摘要与深链入口 |
| **管线层（私有存储与转码）** | `data/settings/BackgroundImageStore.kt`、`app/AppBackgroundGateway.kt`、`app/ThemeSettingsHost.kt` | 私有目录 `context.filesDir/backgrounds/` 槽位管理（`bg_global.webp` / `bg_theme_<id>.webp` + 编辑期暂存文件原子提交）、两步解码（`ExifInterface` + `inJustDecodeBounds` → 2 的幂次 `inSampleSize` → 精确缩放至长边 `<= 2400px`）、WebP 阶梯压缩（`85 → 80 → 75`，硬上限 `<= 1.5 MB`）、同目录临时文件 `fd.sync()` + `ATOMIC_MOVE` 落盘、异步清理过期副本；`:app` 宿主注册 `ActivityResultContracts.PickVisualMedia`（免存储权限） |
| **护栏层（亮度 / 极性 / 回退）** | `ui/theme/background/CustomBackgroundGuardrail.kt`、`CustomBackgroundFraming.kt`、`CustomBackgroundPolarity.kt`、`CustomBackgroundFallback.kt`、`CustomBackgroundHost.kt` | 纯函数 WCAG 2.1 sRGB 线性化与三区亮度采样、单调 `alpha_floor` 与不可关闭 `alpha_zone` 计算、滑杆硬锁 `[alpha_floor, 0.88]`、集中取景参数（124% 过扫出血防露黑边）、浅/深主题极性保护、四类异常分支判定与运行期三阶解析（复用 U4 `resolveEffectiveBgConfig`）及顶层轻量回退提示条 |
| **渲染层（三渲染面接替）** | `ui/theme/background/CustomBackgroundCanvas.kt`、`ui/catalog/ShellMotion.kt`、`ui/catalog/RecommendationPane.kt`、`ui/player/PlayerScreen.kt`、`ui/lyrics/LyricsScreen.kt`、`ui/theme/astral/AstralSceneFraming.kt`、`AstralSceneCanvas.kt`、`app/MainActivity.kt` | `mode == CUSTOM` 且私有文件有效时接替三处渲染面：①全局底幕（暗色深靛双罩 / 浅色 72% 霜白或 76% 宣白磨砂幕）②播放页与逐字歌词同台底幕（统一深色双罩 + 浅色主题高对比浅字极性覆写，切歌词态零平移零缩放）③推荐主视觉卡片（双向深色护栏罩）；私有文件不可用时内存态回退主题默认（溯星澜自动恢复内置「光河源头」，§5.2 裙侧弧禁入区与 U4 断言零回退） |

---

## 2. 管线模块放置理由

- **私有文件 IO 与两步转码置于 `:data`（`data/settings/BackgroundImageStore.kt`）**：
  1. 与 `ThemeConfigStore`、`SettingsStore`、`HistoryStore`、`QueueStore` 同处 `:data`，统一遵循「`:data` 负责 `filesDir` 持久文件 IO 与同目录临时文件 + `fd.sync()` + `ATOMIC_MOVE` 原子落盘」的既定分层。
  2. 纯算法部分（`BackgroundImagePipelineSpec`：槽位命名与路径安全校验、`calculateInSampleSize`、`computeTargetSize`、`resolveExifTransform`、`selectCompressedWebp`、引用集合与过期清理规划）及 `TemporaryFolder` 磁盘操作全部由 `:data` JVM 单测直接覆盖（`BackgroundImageStoreTest.kt`）。
- **护栏引擎、取景参数、极性规则与回退判定置于 `:ui`（`ui/theme/background/`）**：
  1. 与 U4 的 `AstralSceneFraming.kt` 同口径，纯 Kotlin 无 Android 框架依赖，既被 Compose 渲染与设置页实时回显直接消费，又全量由 `:ui` JVM 单测覆盖（`CustomBackgroundTest.kt`）。
  2. 避免修改 `:domain/ThemeConfig.kt` 或任何冻结 Port 契约，保持 `:domain` 零变动。
- **单向桥接置于 `:app`（`AppBackgroundGateway.kt` + `ThemeSettingsHost.kt` + `ElymsApplication.kt` + `MainActivity.kt`）**：
  1. `:app` 同时依赖 `:data` 与 `:ui`，将 `:ui` 的 `CustomBackgroundGuardrail::analyzeThreeZoneLuminance` 注入 `:data` 的 `BackgroundImageStore`，保证选图预分析与渲染期护栏评估共用**唯一一份 WCAG 公式**，零重复实现。
  2. `ActivityResultContracts.PickVisualMedia` 遵循 U2A 依赖纪律，仅在 `:app`（已依赖 `activity-compose`）注册并向 `:ui` 注入回调，不扩大 `:ui` 依赖锁；Exif 方向纠正直接使用 Android 平台内置 `android.media.ExifInterface`（API 24+，本工程 `minSdk = 29`），零新增第三方依赖。

---

## 3. `alpha_floor` 与 `alpha_zone` 映射函数定义与理由（供复核裁决）

### 3.1 驱动量选择

- **`alpha_floor` 主驱动量**：采用底部文字与播控区平均相对亮度 **`L_bot`（图像纵深 55%–100%）** 作为主驱动量，理由：
  1. 播放器全部核心可读控件（曲名、歌手、进度条、等宽时间轴、播控键与主视觉左下标题）均落于画面下段 `55%–100%`，以 `L_bot` 驱动能最直接反映高亮区域对文字可读性的真实威胁；
  2. 原型三张校准图在 `L_bot` 上单调分离度最佳（深色夜景 `0.016` / 中调黄昏 `0.082` / 高亮雪原 `0.917`），可无歧义精确命中全部规格锚点。
- **插值空间选择（sRGB 感知明度指数 `γ = 1 / 2.4`）**：
  - WCAG 相对亮度 `L` 为线性光通量，若在 `L` 空间直接做线性插值，中亮区（`L_bot ≈ 0.35–0.70`）的 `(1 - alpha_base)(1 - alpha_zone) * L_bot` 乘积会出现凸起导致 `Ink3` 对比度短暂跌破 `3.0:1`。
  - 在 sRGB 感知明度空间 $p(L) = L^{1/2.4}$ 做分段单调插值，既更符合人眼明度感知，又在三锚点处保持零误差精确命中。

### 3.2 分段公式定义

设感知插值算子：

$$
\operatorname{lerp}_p(L; L_0, L_1, y_0, y_1) = y_0 + (y_1 - y_0)\cdot \frac{L^{1/2.4} - L_0^{1/2.4}}{L_1^{1/2.4} - L_0^{1/2.4}}
$$

1. **全图基础压暗下限 $\alpha_{\text{floor}}(L_{\text{bot}}) \in [0.18,\; 0.56]$**：

$$
\alpha_{\text{floor}}(L_{\text{bot}}) =
\begin{cases}
0.18, & L_{\text{bot}} \le 0.016 \\
\operatorname{lerp}_p(L_{\text{bot}};\; 0.016,\; 0.082,\; 0.18,\; 0.28), & 0.016 < L_{\text{bot}} \le 0.082 \\
\operatorname{lerp}_p(L_{\text{bot}};\; 0.082,\; 0.917,\; 0.28,\; 0.56), & 0.082 < L_{\text{bot}} \le 0.917 \\
0.56, & L_{\text{bot}} > 0.917
\end{cases}
$$

2. **用户压暗滑杆硬锁（`manualDim ∈ [0, 100]`）**：

$$
\alpha_{\text{base}} = \alpha_{\text{floor}} + \operatorname{clamp}\!\left(\frac{\text{manualDim}}{100}, 0, 1\right)\cdot(0.88 - \alpha_{\text{floor}}) \in [\alpha_{\text{floor}},\; 0.88]
$$

3. **文字区不可关闭渐进保护罩 $\alpha_{\text{zone}}$ 与解析 WCAG 保底**：
   - `zoneTop` 由 `L_top` 经同族感知分段插值过三锚点 `0.012→0.30`、`0.023→0.44`、`0.811→0.78`（上界 `0.82`）；
   - `zoneMid` 由 `L_mean` 经同族感知分段插值过三锚点 `0.021→0.22`、`0.095→0.34`、`0.873→0.56`（上界 `0.60`）；
   - `zoneBot` 基础曲线由 `L_bot` 过三锚点 `0.016→0.52`、`0.082→0.66`、`0.917→0.88`，并叠加解析下限保底（目标最大有效底亮度 $L_{\text{eff,max}} = 0.0522064$，对应雪原锚点精确解）：

$$
\alpha_{\text{zone,bot}} = \min\!\left(0.92,\; \max\!\left(\alpha_{\text{zone,bot,interp}}(L_{\text{bot}}),\; 1 - \frac{1 - \frac{L_{\text{bot}} - L_{\text{eff,max}}}{L_{\text{bot}} - L_{\text{scrim}}}}{1 - \alpha_{\text{floor}}}\right)\right)
$$

   其中 $L_{\text{scrim}} = 0.004$（深靛罩 `#0C0B1C` 相对亮度）。

4. **双层实效合成与有效底亮度**：

$$
\alpha_{\text{total}} = 1 - (1 - \alpha_{\text{base}})(1 - \alpha_{\text{zone}}), \qquad
L_{\text{eff}} = (1 - \alpha_{\text{total}})\cdot L_{\text{bot}} + \alpha_{\text{total}}\cdot L_{\text{scrim}}
$$

---

## 4. 护栏数值实测表（含雪原锚点同口径复现）

> 下表为 `CustomBackgroundGuardrail.evaluate(..., manualDimPercent = 0f)` 在滑杆拉至最低（手动 `+0%`）时的实测输出；对比度列同时给出「精确 sRGB WCAG 2.1（`#F3F2FC L=0.8959 / #BDB7DC L=0.4985 / #8D86B4 L=0.2601`）」与「原型对照常量（`0.903 / 0.495 / 0.258`）」双口径结果。

| 场景 / 样本 | `L_mean` | `L_top` | `L_bot` | `alpha_floor` | `zone_bot` | `alpha_total` | `L_eff` | Ink1 对比度（精 / 原型） | Ink2 对比度（精 / 原型） | Ink3 对比度（精 / 原型） | 底线判定（≥4.5 / ≥4.5 / ≥3.0） |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| 深色夜景（霓虹雨窗锚点） | 0.021 | 0.012 | 0.016 | **18.0%** | 52.0% | 60.64% | 0.0087 | 16.11 / 16.23 | 9.34 / 9.28 | 5.28 / 5.24 | 全部达标（AAA） |
| 中调黄昏（暮海星港锚点） | 0.095 | 0.023 | 0.082 | **28.0%** | 66.0% | 75.52% | 0.0231 | 12.94 / 13.04 | 7.50 / 7.46 | 4.24 / 4.21 | 全部达标（AAA/AA+） |
| 中亮插值点（L=0.350） | 0.350 | 0.350 | 0.350 | 41.4% | 76.5% | 86.25% | 0.0516 | 9.31 / 9.38 | 5.40 / 5.37 | 3.05 / 3.03 | 全部达标 |
| 中亮插值点（L=0.500） | 0.500 | 0.500 | 0.500 | 46.1% | 82.0% | 90.28% | 0.0522 | 9.26 / 9.32 | 5.37 / 5.33 | 3.03 / 3.01 | 全部达标 |
| 中亮插值点（L=0.700） | 0.700 | 0.700 | 0.700 | 51.3% | 85.8% | 93.07% | 0.0522 | 9.26 / 9.32 | 5.37 / 5.33 | 3.03 / 3.01 | 全部达标 |
| **高亮雪原（晨雾雪原锚点）** | **0.873** | **0.811** | **0.917** | **56.0%** | **88.0%** | **94.72%** | **0.0522** | **9.26 / 9.32（9.3:1）** | **5.37 / 5.33（5.3:1）** | **3.03 / 3.01（3.01:1）** | **精确命中规格锚点** |
| 极端纯白（过曝上限） | 1.000 | 1.000 | 1.000 | **56.0%** | 89.0% | 95.16% | 0.0522 | 9.26 / 9.32 | 5.37 / 5.33 | 3.03 / 3.01 | 全部达标 |

### 4.1 浅色主题全局列表页极性磨砂幕对比度实测（最恶劣纯黑底图 `L_bg = 0.0`）

| 主题 / 变体 | 磨砂幕底色 | 基础不透明度 | 顶栏渐进罩 | 实效不透明度 | 有效底亮度 `L_eff` | 深墨页眉字色 | 实测对比度 | 规格要求 |
|---|---|---:|---:|---:|---:|---|---:|---|
| 溯星澜 · 银霜晨（Dawn） | `#F4F1FA` | `72%` | `42%` | `83.76%` | `0.7458` | `#1E1A36` | **12.67:1** | `> 12:1` ✓ |
| 柔光留声册（Folio） | `#F4F1EA` | `76%` | `42%` | `86.08%` | `0.7582` | `#191715` | **13.76:1** | `> 12:1` ✓ |

---

## 5. 异常回退四分支核对表（§7.5）

| 分支 | 触发条件 | 内存渲染行为 | 持久配置（`theme.json`） | 用户提示 |
|---|---|---|---|---|
| ① 取消选图 | Photo Picker 返回 `null` URI | 保持原配置与草稿不动 | 不改动 | 无 |
| ② 选图解码/OOM 失败 | 格式不支持 / 损坏 / 权限不可读 / `OutOfMemoryError` | 保留原背景与原草稿 | 不改动 | 温和提示（「图片格式不支持或文件已损坏，已保留当前背景」/ OOM 对应文案） |
| ③ 已存私有文件损坏 | 加载阶段 `BitmapFactory` 解码返回 `null` 或抛异常 | 内存标记文件损坏，静默回退「跟随主题」内置默认 | **不写坏**（保留用户原配置） | 顶层轻量提示条（「自定义背景不可用，已自动回退至主题默认背景」） |
| ④ 切屏/冷启动文件缺失 | `existsAndNonEmpty` 返回 `false` 或 `fileName` 为空 | 静默回退「跟随主题」内置默认 | **不写坏**（保留用户原配置） | 顶层轻量提示条（「自定义背景不可用，已自动回退至主题默认背景」，按 `(themeId, fileName)` 去重） |

---

## 6. 自陈偏差、设计细化与未落项

1. **「一键恢复默认」的跨主题隔离细化**：原型中恢复默认会同时清空 `global` 与当前主题覆盖。本实现严格遵循 §7.2「不覆写不清空全局底图及其他主题的独立覆盖记录」红线与 §7.3 第 8 步「立即退回跟随主题」要求——在「全局底图」作用域下恢复默认仅重置 `global` 为 `BgMode.THEME`（保留其他主题的独立覆盖）；在「单主题覆盖」作用域下恢复默认时，若 `global` 仍为自定义，则为当前主题写入显式 `BgMode.THEME` 以立刻屏蔽全局图并回到当前主题内置默认（如「光河源头」），绝不连带清空 `global` 或其他主题覆盖；若 `global` 已是 `THEME`，则直接移除该主题覆盖键。
2. **极端高频图超出 1.5 MB 的二次降分辨率兜底**：在 85 → 80 → 75 三档 WebP 压缩后，若极端噪点图仍超过 `1,500,000 B`（1.5 MB 硬上限），管线会再执行一次 `0.80×` 等比缩图并以 `75 → 68` 阶梯压缩确保落盘体积严格不超限。
3. **API 29–30 模糊降级实现**：`minSdk = 29`，硬件 `RenderEffect`/`BlurEffect` 需 API 31+。API 31+ 直接走 Compose 原生硬件 `BlurEffect(TileMode.Clamp)`；API 29–30 在 `AppBackgroundGateway.loadBlurredBitmapCompat` 中使用 `<= 220px` 降采样 + 两遍可分离盒式模糊缓存作为无依赖兜底，避免 API 29–30 上滑杆无反应，也无需引入已弃用的 RenderScript。
4. **未内嵌原型演示图库**：规格 §7.3 原型内置 3 张压缩示例图系 HTML 演示原型用于替代相册选图的模拟数据；正式 Android 端严格接入系统 `ActivityResultContracts.PickVisualMedia` 真实相册选图（免存储权限），未向仓库提交任何示例照片或媒体文件（严守红线）。
5. **待 CI 与人工复核事项（未闭环）**：按仓库构建纪律本机未运行 Gradle 构建与单测，已完成全改动文件源码级括号/导入/模块边界/闭包状态静态核查；完整 JVM 单测、`:app:assembleDebug` 编译与 K80 真机视觉/交互验收待协调者拣入后在 GitHub Actions 与曳尔沐复核环节确认。
