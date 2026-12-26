# E8-U4 ·「空想故知 · 溯星澜」主题包实现文档

> 对应规格：`THEME-AGY-SPEC.md`（v4 现行版）
> 基线：`impl/e8-design@49b1fdd`（含 U1 主题地基、U2A/U2B 壳与各页换肤、U3 播放页与逐字歌词同台视景）
> 红线遵守：冻结 Port 契约零触碰；U1 `ThemeConfig` / `ThemeConfigPort` / `:data` 存储 schema 逐键不变；「柔光留声册（Folio）」主题渲染逐像素保持原样；未复活已停用的 `RiverGrad` 或背景流光脉冲层；未新增无名渐变。

---

## 1. 结构映射与共存边界（§9）

所有主题专属实现集中于 `ui/src/main/kotlin/my/elyms/music/ui/theme/` 及 `theme/astral/` 子包，通过 `CompositionLocalProvider(LocalElymsColors, LocalAstralPalette, LocalThemeConfig)` 在 `ElymsTheme` 整表切换，不做跨主题渐变过渡、杜绝深浅混屏：

| 模块 / 文件 | 职责 | Folio 共存策略 |
|---|---|---|
| `ui/theme/AstralTokens.kt` | §2.1 星澜夜 / §2.2 银霜晨完整令牌表、§2.3 `HairGrad` 与 `Ribbon` 专职渐变、`resolveElymsColors` / `resolveAstralPalette` / `resolveMaterialColorScheme` | Folio 时 `LocalAstralPalette.current == null`，直接返回原 `ElymsColors()` 与 `folioScheme` |
| `ui/theme/ElymsTheme.kt` | 接入 `LocalAstralPalette` 与全表切换（Nocturne 走 `darkColorScheme`，Dawn/Folio 走 `lightColorScheme`） | 不触碰原有 `folio` 与 `folioScheme` 定义 |
| `ui/theme/ElymsMetrics.kt` & `ui/shell/FolioSurface.kt` | 绒面玻璃表面（卡片 `14dp` 模糊 + `74%` Surface + `0.5dp` 顶光；双岛 `22dp` 模糊 + `HairlineRim`；抽屉 `26dp` 模糊），沿用 U2/U3 唯一 `FolioSurface` 降级链（API 31+ 真模糊，API 29–30 高不透明实体底 + 完整漫射影与顶缘高光） | `astral == null` 时逐值沿用原 `ElymsElevation` 与不模糊卡片路径 |
| `ui/theme/astral/AstralSceneFraming.kt` | §5.2/§5.3 集中裁切参数表、`computeVisibleImageRect` 纯函数、裙侧弧禁入区断言、`BackgroundStore` 三阶优先级解析与四特效呈现映射 | 纯 Kotlin 无 Android 依赖，全量 JVM 单测覆盖 |
| `ui/theme/astral/AstralAdaptiveMetrics.kt` | §8 三档视口断点（紧凑/主流/旗舰）、短屏保护（`<750dp`/`<700dp`）、宽屏分栏（`>=600dp`） | 仅在 Astral 启用自适应档位；Folio 保持 U3 现状 |
| `ui/theme/astral/AstralSceneCanvas.kt` | `:ui` assets 懒加载缓存、§5.4 银霜晨反相/色相校准矩阵 + `Multiply`、全局四层底幕、播放与歌词共用节点、推荐主视觉横图、主题管理/背景设置预览裁切 | `fx.scene=false` / 自定义背景 / Folio 时隐藏内置场景 |
| `ui/theme/astral/AstralChibi.kt` & `ui/theming/ChibiMotionNotice.kt` | §4.1 统一磨砂徽章画框、§4.2 四 Q 版点位（01 全套播放联动、02 启动轻摆、03 我喜欢静态头卡、04 静态空态）、§4.3 三合一从严守卫（与配置页提示条共享同一系统观测） | Folio 保持无角色圆章空态与无伴随角色 |
| `ui/theme/astral/AstralSplashOverlay.kt` & `app/MainActivity.kt` | 启动迎人层（独立径向渐变底、3 圈拨通涟漪、五瓣徽记、`HairGrad` 核心圆章、02 迎人）+ 状态栏/导航栏亮暗图标随变体实时切换 | 仅 `ThemeId.ASTRAL` 冷启展示，不阻塞首帧加载，数据就绪或 2.05s 先到淡出移除 |
| `ui/theme/astral/AstralEffects.kt` & `AstralMotifs.kt` | §3.2 v3 有机花瓣引擎（进「我喜欢」7 瓣 + 收藏 6 瓣）、14 颗暂停即定格星尘、迷你条展开单圈涟漪、§3.1 全部角色母题（45° 青宝石律动、12 点位微宝石、单瓣花瓣收藏、微瓣前缀、四角星、封面 1dp 流光边） | 仅 `astral != null` 渲染，Folio 维持原三柱律动、原曜墨圆盘、无花瓣/星标 |
| `ui/catalog/*`, `ui/player/*`, `ui/lyrics/LyricsScreen.kt`, `ui/queue/QueueScreen.kt`, `ui/theming/ThemeScreens.kt` | 将上述主题槽按 §9 边界接入各既有屏与双岛 | 每处均由 `LocalAstralPalette.current != null` 严密门控 |

---

## 2. 资产派生记录（交付物 3）

所有主题图像资产统一存放于 `:ui` 模块 `ui/src/main/assets/theme/astral/`（AGP 自动打包进 APK，运行期通过 `context.assets.open(...)` 在 `Dispatchers.IO` 懒解码并缓存，彻底规避 Android drawable 密度缩放畸变与像素裁切误差）。

### 2.1 「光河源头」无损 WebP 派生记录

- **源图**：`/opt/orca-trial/e8-refs/silhouette-bg2-2-river.png`（`1440 × 3200`，RGB 8-bit PNG）
- **派生路线**：按协调者补充口径直接由源图经 Pillow (`Image.Resampling.LANCZOS`, `format="WEBP", lossless=True, quality=100, method=6`) 派生，仅做等比缩放与裁切，**零改色、零涂抹、零附加光带/流光/脉冲图层**。

| 资产路径（`ui/src/main/assets/theme/astral/`） | 编码块 | 尺寸（px） | 源图裁切与缩放参数 | 文件大小 | SHA-256（前 16 位） |
|---|---|---|---|---:|---|
| `river_portrait.webp` | `VP8L`（无损） | `900 × 2000` | 全幅 `(0, 0, 1440, 3200)` 等比缩放 `0.625×` → `900×2000`（与原型内嵌竖图字节数 `257506 B` 完全一致） | `257,506 B` | `ac0761f75ec97e59` |
| `river_hero.webp` | `VP8L`（无损） | `760 × 480` | 源图裁切 `(0, 1320, 1440, 2230)`（宽 `1440` × 高 `910`，严格等比 `760:480`）→ 缩放 `760×480`；右置人物、完整保留领口粉点/颈环青点/相连腰侧短弧与右缘光河，且腰侧短弧位于 `y > 351px` 下缘以下 | `56,392 B` | `b1c2c75d826b8a97` |

### 2.2 Q 版四张定选图原样拷贝记录

从仓库既有 `theme-assets/elyms-chibi/` 原样复制（零重编码、零改图，SHA-256 逐字节一致）：

| 资产路径（`ui/src/main/assets/theme/astral/`） | 源文件 | 编码块 | 尺寸（px） | 文件大小 | SHA-256（前 16 位） |
|---|---|---|---|---:|---|
| `chibi_01_listening.webp` | `theme-assets/elyms-chibi/01-listening-headphones.webp` | `VP8X` | `1408 × 1568` | `358,370 B` | `754948ffa8c36578` |
| `chibi_02_waving.webp` | `theme-assets/elyms-chibi/02-waving-with-phone.webp` | `VP8X` | `1408 × 1568` | `295,198 B` | `1dd3ac2e893fbedc` |
| `chibi_03_dancing.webp` | `theme-assets/elyms-chibi/03-dancing-singing.webp` | `VP8X` | `1408 × 1568` | `324,556 B` | `f51528b62516178b` |
| `chibi_04_sleepy.webp` | `theme-assets/elyms-chibi/04-sleepy-star-pillow.webp` | `VP8X` | `1408 × 1568` | `329,836 B` | `ea52f5c27510d2cd` |

---

## 3. §5 裁切参数表（代码常量 ↔ §5.3 逐行对照）

所有取景参数集中于 `AstralSceneFraming`（`AstralSceneFraming.kt`），严禁在 UI 中散写魔法数。`computeVisibleImageRect(viewportWidth, viewportHeight, spec)` 严格按 §5.2 公式实现 `D = max(kH, W × imgH/imgW)`、`visibleY = [0, H/D]`、`visibleX = [1 - W/(0.45D), 1]`：

| 场景与图位（§5.3） | 代码常量 | 原图与尺寸 | 图框倍数 & 锚点 | 不透明度（夜 / 晨） | 实测可见范围（360×740 / 393×873 / 412×915 / 840×600） | 与裙侧弧 `x[0.61..0.75], y[0.65..0.79]` 相交 |
|---|---|---|---|---|---|---|
| 全局底幕（推荐/搜索/我的/空态/迷你条下方） | `AstralSceneFraming.GlobalBackdrop` | `river_portrait.webp` (`900×2000`) | `1.0 × 1.60`，`right top (1.0, 0.0)`；遮罩停点图高 `0/28.125/62.5%` ↔ 屏高 `0/45/100%` | `0.44` / `0.22`（晨反相+色相校准+Multiply） | `y: [0, 0.6250]`（全三档）；宽屏 `840×600`: `[0, 0.3214]` | **不相交**（`bottom ≤ 0.625 < 0.65`） |
| 播放页封面台 | `AstralSceneFraming.PlayerStage` | `river_portrait.webp` (`900×2000`) | `1.0 × 1.72`，`right top (1.0, 0.0)` | `0.96` / `0.36`（晨反相+色相校准+Multiply） | `y: [0, 0.5814]`（全三档）；宽屏 `840×600`: `[0, 0.3214]` | **不相交**（`bottom ≤ 0.5814 < 0.65`） |
| 逐字歌词台 | 共用 `AstralPlayerStageBackdrop` 与 `PlayerStage` 同一节点 | 同上 | 同上，切台零平移零缩放 | 仅容器透明度乘 `LYRICS_STAGE_SCENE_ALPHA = 0.56f` | 同上 | **不相交** |
| 队列抽屉 | 不设独立河图 | — | 沿用底层已裁好画面（播放/主壳按 `0.968×` 微缩） | — | — | 无独立河图 |
| 推荐主视觉 | `AstralSceneFraming.RecommendHero` | `river_hero.webp` (`760×480`) | `1.0 × 1.0`，`right center (1.0, 0.5)`；卡高三档 `196/224/248dp` | `1.0` / `1.0` | 横图右置人物 + 相连腰侧短弧 + 右缘河 | 横图自身坐标验收（完整相连） |
| 主题管理主题卡 | `AstralSceneFraming.ThemeManagerCard` | `river_hero.webp` (`760×480`) | `1.0 × 1.0`，`right 42% (1.0, 0.42)`，框 `(W-40)×108dp` | `0.92` / `0.92` | 下缘实测 `350.4px / 336.5px / 329.6px`（三档均 `≤ 351px`） | 仅展示横图中上段 |
| 主题管理当前背景缩略 | `AstralSceneFraming.ThemeManagerBgThumb` | `river_portrait.webp` (`900×2000`) | `48×64dp`，`center top (0.5, 0.0)` | `1.0` | `y: [0.00%, 60.00%]` | **不相交**（`0.60 < 0.65`） |
| 背景设置默认预览 | `AstralSceneFraming.BgSettingsDefaultPreview` | `river_portrait.webp` (`900×2000`) | `46×62dp`，`center top (0.5, 0.0)` | `1.0` | `y: [0.00%, 60.65%]` | **不相交**（`0.6065 < 0.65`） |
| 启动页 | `AstralSplashOverlay` | 无河图 | 独立径向渐变（夜 `#231F52→#0D0C1D` / 晨 `#FFFFFF→#ECE8F6`） | — | — | 无河图 |

---

## 4. 双变体令牌对比度实测核对（WCAG 2.1）

| 变体 | 前景 / 背景令牌对 | 实际色值 | 实测对比度 | 达标口径 |
|---|---|---|---:|---|
| 星澜夜 Nocturne | `Ink1 / Sky1` | `#F3F2FC / #15142C` | **16.19:1** | AAA |
| 星澜夜 Nocturne | `Ink1 / SurfaceSolid` | `#F3F2FC / #1E1C3B` | **14.73:1** | AAA |
| 星澜夜 Nocturne | `Ink2 / SurfaceSolid` | `#BDB7DC / #1E1C3B` | **8.54:1** | AAA |
| 星澜夜 Nocturne | `Ink3 / SurfaceSolid` | `#8D86B4 / #1E1C3B` | **4.83:1** | AA |
| 星澜夜 Nocturne | `AccentMain / Sky1` | `#A69FF4 / #15142C` | **7.61:1** | AAA |
| 星澜夜 Nocturne | `GemBright / Sky1` | `#6CE3D8 / #15142C` | **11.66:1** | AAA |
| 星澜夜 Nocturne | `Petal / Sky1` | `#EBA8CE / #15142C` | **9.44:1** | AAA |
| 星澜夜 Nocturne | `InkInverse / AccentInk` | `#14122B / #A69FF4` | **7.72:1** | AAA |
| 星澜夜 Nocturne | 歌词活动行 `lyricSweepMain / Canvas` | `#CBC4FF / #121127` | **11.35:1** | AAA |
| 星澜夜 Nocturne | 歌词次要行 `Ink2 / Canvas` | `#BDB7DC / #121127` | **9.66:1** | AAA（≥ 4.5:1） |
| 银霜晨 Dawn | `Ink1 / SurfaceSolid` | `#1E1A36 / #FDFCFF` | **16.35:1** | AAA |
| 银霜晨 Dawn | `Ink2 / SurfaceSolid` | `#575172 / #FDFCFF` | **7.27:1** | AAA |
| 银霜晨 Dawn | `Ink3 / SurfaceSolid` | `#8881A4 / #FDFCFF` | **3.59:1** | 大字 / 元数据 AA |
| 银霜晨 Dawn | `AccentMain / SurfaceSolid` | `#5350A4 / #FDFCFF` | **6.73:1** | AA+ |
| 银霜晨 Dawn | `Gem / SurfaceSolid` | `#1E7E94 / #FDFCFF` | **4.60:1** | AA |
| 银霜晨 Dawn | `PetalDeep / SurfaceSolid` | `#A84980 / #FDFCFF` | **5.23:1** | AA |
| 银霜晨 Dawn | `AccentSage / SurfaceSolid` | `#247888 / #FDFCFF` | **4.99:1** | AA |
| 银霜晨 Dawn | `InkInverse / AccentInk` | `#FAF9FF / #2C2658` | **13.15:1** | AAA |
| 银霜晨 Dawn | 歌词活动行 `lyricSweepMain / Canvas` | `#5350A4 / #F0ECF8` | **5.92:1** | AA+（大字 22sp） |
| 银霜晨 Dawn | 歌词次要行 `Ink2 / Canvas` | `#575172 / #F0ECF8` | **6.39:1** | AA+（≥ 4.5:1） |

> 注：银霜晨歌词逐字扫光前沿 `14%` 瞬时余晖过渡色 `#2EAAC2` 对 `#F0ECF8` 的静态对比度为 `2.36:1`，该色仅存在于移动扫光前沿 14% 瞬态过渡带，已唱主文字体全程为 `#5350A4`（`5.92:1`），非活动行全程为 `#575172`（`6.39:1`），满足大字与次要文本可读底线。

---

## 5. 特效与母题参数核对表（§2.3 / §3.1 / §3.2）

- **已停用项零复活**：`RiverGrad` 未定义；背景流光/光带/脉冲层零存在；无名渐变零新造。
- **`HairGrad` 唯一 4 处落点**：① 推荐主视觉标题（`RecommendationPane.kt`）② 播放页曲名（`PlayerScreen.kt`）③ 播放页封面 `1dp` 顺形流光边（`AstralCoverSheenRim`）④ 启动核心徽记（`AstralSplashOverlay.kt`）。
- **五特效**：
  1. **光带进度（`fx.ribbon`）**：播放页 / 迷你条 / 歌词底轨已播轨采用 `Ribbon`（夜 `90° #6CE3D8→#4E96DF→#8B84E8`，晨 `90° #43B9CC→#4E8AD6→#5350A4`）+ 青色辉光 `rgba(108,227,216,0.50)`；播放页手柄 `12dp` 瓷白圆环配青蓝描边、拖动 `1.38×` + `6dp` 宝石光环；关闭时回落纯色 `AccentMain` 零辉光；歌词活动行下 `2dp` 微流（`width = sweep × 0.82`）同受 `fx.ribbon` 控制。
  2. **拨通连接涟漪**：启动页 3 圈（紫/青/粉，延迟 `0/280/540ms`，`1480ms Emphasized Decel`）+ 五瓣徽记 `120ms` 步进亮起，约 `2.05s` 或数据就绪淡出；迷你条展开在点击点起单圈 `116dp` 扩至 `1.62×`（`600ms Decel`）衔接 440ms FLIP；均仅演一次，减少动态跳过。
  3. **花瓣（`fx.petal`，v3 参数）**：统一 Compose `Path` 有机薄瓣（两端收尖、一侧微凹、`1:1.58`、瓣脉高光），渐变夜 `#FCE2F1→#EBA8CE→#B980D8` / 晨 `#F5C2E0→#DD88BE→#A264BC`。进「我喜欢」7 瓣（宽 `7.8–10.8dp` × 高 `12.4–17.0dp`，时长 `1680–2340ms`，错峰 `0/140/290/440/580/740/900ms`，16 段风路 + 振幅 `14–20dp` 周期 `1.20–1.50` + 旋转 `±68°~±98°` + 3D 翻飞，三段包络 `0→18% / 18→64% (0.62–0.74) / 64→100%`，上方 4 瓣 `dy 82–96dp` + 右缘 3 瓣 `x 78–93% / dy 144–178dp`，播完自毁、零触摸拦截）。收藏点亮 6 瓣（宽 `7.4–10.2dp` × 高 `11.7–16.1dp`，先扬 `12–22dp` 再落 `54–102dp`，`1050–1370ms`，`32ms` 错峰，包络 `0→14% / 14→58% (0.82) / 58→100%`）；取消收藏不飘瓣。
  4. **星尘（`fx.dust`）**：播放页 14 颗 `1.8–3.6px` 径向柔点，缓升 `640px`，周期 `9.5–16s`，峰值 `≤ 0.56`，暂停冻结当前相位，关闭隐藏。
  5. **歌词余晖**：主色夜 `#CBC4FF` / 晨 `#5350A4` + 前沿 `14%` 青色余晖 + `8%` 柔边褪入未扫字 + 左侧 `8dp` 粉紫瓣标 + 底部 `2dp` 微流。
- **母题细项（§3.1）**：单瓣花瓣收藏键（禁用爱心，仅 Astral）、章节标题 `7dp` 微瓣前缀、列表收尾 `7dp` 四角星、队列行 `8dp` 四角星微序号、45° 菱形青宝石三面律动、播放圆盘（64dp/48dp）12 点位 `4dp` 青宝石点（暂停收敛）。

---

## 6. 分辨率自适应与 U3 封面尺寸衔接（§8）

- 集中定义于 `AstralAdaptiveMetrics.kt`（`computeAstralAdaptiveSpec`）：
  - 紧凑（`360×740`）：封面 `224dp` / 主视觉 `196dp` / 01 `60dp` / 02 `118dp` / 歌单画册 `108dp`
  - 主流（`393×873`）：封面 `264dp` / 主视觉 `224dp` / 01 `82dp` / 02 `142dp` / 歌单画册 `116dp`
  - 旗舰（`412×915`）：封面 `288dp` / 主视觉 `248dp` / 01 `96dp` / 02 `156dp` / 歌单画册 `126dp`
  - 列表条目恒定 `68dp`、字阶 `sp/dp` 恒定，绝不等比缩放整屏；`<750dp` 收紧纵向间距并将 01 缩至 `60dp`；`<700dp` 隐藏 01；`>=600dp` 播放页自动切换左右分栏（左 `42%` 封面播控 / 右 `58%` 常驻逐字歌词），背景自动按实际裁框重算 §5 可见范围。
- **与 U3 `264dp` 封面的衔接裁定**：采用「Astral 消费 `adaptive.playerCover`（`224/264/288dp`），Folio 维持 `ElymsSpacing.playerCover = 264.dp` 原样」的隔离口径，理由是确保 Folio 主题在三档分辨率下的既有渲染与 U3 交付状态逐像素同构，零回退风险。

---

## 7. 静态图驱动动态的生产路线说明与自陈偏差

1. **Q 版动态生产路线偏差（明确裁定）**：仓库仅存静态 WebP（`01/02/03/04`），本单不引入 Animated WebP 资产，全部 Q 版动态（01 待机呼吸 / 播放律动 / 420ms 暂停收势与微降饱和 / 收藏 9px 小跳 + 耳机旁青色小音符；02 启动轻摆）均由 Compose 动画直接驱动静态 WebP 呈现，并受三合一从严守卫 `allowChibiMotion` 即时冻结。若远期引入 Animated WebP，可直接替换 `ChibiMedallionFrame` 内部解码层，状态机与从严守卫零改动。
2. **花瓣收藏按钮的会话级 UI 状态边界**：E2–E7 已冻结的 `CatalogPort` / `PlayerPort` 目前为只读歌单架构（写回待 E7 验证），本单遵循「Port 契约零触碰」红线，在溯星澜下引入了会话级 `AstralSessionFavorites`（`LocalAstralSessionFavorites`）承接单瓣花瓣收藏切换、6 瓣飘瓣与 01 小跳；该状态仅在本次会话内存中生效，不向 QQ 音乐服务端发起写回请求，待后续写回 Port 开放后即可无缝对接。
3. **自定义背景渲染管线留待 U5**：本单严格按 `BackgroundStore` 现值实现三阶解析（单主题覆盖 > 全局 > 内置默认），当 `mode == CUSTOM` 时自动隐藏溯星澜内置场景与主视觉河图，并在主题管理/背景设置呈现准确摘要与 `48×64dp` / `46×62dp` 默认预览图位；用户自定义图片的选图、裁剪、WCAG 三区护栏渲染由下一单 U5 落地。
4. **验证范围说明**：按仓库构建纪律本机未执行 Gradle 构建与单测，已完成源码静态自检（括号/符号/包导入/既有测试接口一致性核对）；完整 Gradle 单测、assembleDebug 与真机视觉复核交由协调者拣入后在 GitHub Actions 与复核环节确认。
