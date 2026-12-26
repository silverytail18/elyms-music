# E8-U3 播放页、逐字歌词同台视景与毛砂队列抽屉

基线：`impl/e8-design@bb5237a`（含 U1 令牌、U2A 双岛壳、U2B 五页换肤）。本单未触碰 `domain/`、`data/`、`playback/`、`source/`、`source-api/`、`rust-bridge/` 与主题配置存储（U4/U5），所有冻结 Port 契约及既有控制器状态语义等价保持。

## 1. 结构映射

| 文件 | 本单职责 |
| --- | --- |
| `ui/shell/FolioIcon.kt` | 统一 `Glyph.Queue` 为原型形态（三横线 + 右下描边圆点 `(19, 17), r=2`），补齐 `ChevronDown / Previous / Repeat / Shuffle / Lyrics`（24 视口、`1.65dp` 等宽线宽），四处队列入口全量共用。 |
| `ui/shell/FolioSurface.kt` | 新增 `FolioSheetSurface`，提供顶部 `26dp` 双圆角、`94% SurfaceSheet` + API 31+ `BlurEffect(26dp)` + `0.5dp HairlineRim` + 顶缘高光 + Level 4 上向双影；API 29–30 降级为 `SurfaceElevated` 0.96 alpha + 完整漫射影与高光。 |
| `ui/player/InkPlayOrb.kt` | 抽取三处共用曜墨圆盘播放键（播放页 `64dp` / 歌词页 `48dp` / 迷你条 `36dp`）：`#2D2A27 → #161412` 渐变 + 顶部 `0.5dp` 24% 白内折光边 + 双层柔影 + `+1dp` 光学右移三角 + 按下 `0.94×` / 提亮 `1.08×`（`140ms` 无涟漪）+ 忙碌进度环。 |
| `ui/player/MiniPlayerBar.kt` | 以 `InkPlayOrb(36dp)` 替换纯色 `accentInk` 圆盘；透传 `trackId` 与 `sharedCoverKey`（`cover_${track.id}`）；封面接入根级 `stageSharedCover` 并取消静态祖先缩放。 |
| `ui/player/PlayerStage.kt` | 共享舞台基础设施：`sharedStageCoverKey`、三层柔焦 `FilmAuraStageBackground`（L1 72% / L2 19% / L3 13%，54% 纵深归零，`600ms Standard Fluid` 跨色相）、`FilmCoverArtwork` 首帧胶片渐变兜底、`PlayerPullDismissState` 下拉收起状态机与 `NestedScrollConnection`、减弱动画瞬切时序。 |
| `ui/player/PlayerScreen.kt` | 按 §3.5 重构播放页（`34×4dp` 握把、极简顶栏、`264dp` 封面 + 暂停 `0.935×` 呼吸 + Level 3 双层取色影、单行截断曲名与不压缩 `SQ`/试听微标、定制进度条与定宽等宽时间轴、五键播控列与单曲 `1` 标、模式轻注、底部双胶囊、`36dp` 安全区），并同台托管封面与歌词姊妹视景；导出宿主覆层 `PlayerStageOverlay`。 |
| `ui/lyrics/LyricsTheme.kt` | **删除**：移除全部硬编码蓝紫令牌（`#F2F5FC`/`#5350A4`/`#10182B`/`#C4BCFF`、`LyricsColorTokens`/`LocalLyricsColorTokens`/`resolveLyricsColorTokens`），不留平行主题覆写钩子。 |
| `ui/lyrics/LyricsTimeline.kt` / `LyricsUiState.kt` / `LyricsUiController.kt` | 迁入纯 JVM WCAG 对比度函数与分段模式/景深透明/GPU 缩放映射；补充 `album` 副标、`progressFraction` 及发丝进度轨 `seekToFraction`（沿用既有 P8 试听钳制与重锚语义）。 |
| `ui/lyrics/LyricsScreen.kt` | 按 §3.6 改造为同台姊妹视景（共享纸基、三层光晕与顶栏，全页 `24dp` 轴线）：无位移 `42dp` 缩略封面 + 封面返回药丸、复用 `SlidingPill` 三档模式、顶 13% / 底 16% `Offscreen + DstIn` 羽化、活动行 `22sp` 半粗 + 非活动行 GPU `scale(0.82)` + 100%/40%/24% 三档景深、8% 三段柔边逐字扫光与 `2800ms` 播放态暖晕呼吸（暂停/减弱动画即止）、底区 `2dp` 发丝进度轨 + 三栏对称 `48dp InkPlayOrb` + `34dp` 安全区（底栏无重复队列键）。 |
| `ui/queue/QueueDrawer.kt` / `QueueScreen.kt` / `QueueUiState.kt` / `QueueUiController.kt` | 队列整页统一收口为单一毛砂底部抽屉（70% 屏高、`26dp` 顶圆角、升 `340ms Emphasized Decel` / 收 `260ms Standard Fluid`、遮罩 `240ms / 200ms Exit Crisp`、底页同步微缩 `0.968×`）；复用既有 `QueueUiController` 与 `QueueListPane` 全部交互语义；新增空态禁用映射与基于既有 `QueuePort.remove` 的 `clearQueue()`。 |
| `ui/catalog/ShellMotion.kt` / `CatalogShellScreen.kt` / `app/MainActivity.kt` | 宿主解耦（R-U2A 建议 4）：移除包裹 `player()` 的推入退场 `AnimatedVisibility`，改为单一根 `SharedTransitionLayout` 包裹主壳、悬浮双岛与独立全屏播放舞台/队列抽屉覆层，`PlayerUiController` 提升至 `MusicHost`，次级页推入/返回不再销毁控制器与共享转场上下文。 |

## 2. 宿主解耦与共享转场做法（R-U2A 建议 4）

- **问题根因**：U2A 中 `ShellMotion.kt` 用 `AnimatedVisibility(visible = !pushed)` 包裹 `player()`，进入历史/设置/歌单详情退场结束后会卸载 `PlayerHost` 组合节点，触发 `PlayerUiController.close()` 并在返回时重建，同时无法让主壳迷你条与全屏播放舞台共享同一个 `SharedTransitionLayout`。
- **U3 改法**：
  1. `ShellLayers` 在外层提供单一根 `SharedTransitionLayout`（通过 `LocalStageSharedTransitionScope` 下发），按自底向上叠放：主壳与次级页 → 悬浮双岛（常驻组合，次级页推入时仅视觉下沉 `16dp` 淡出并屏蔽点击，不卸载 `player()`）→ 独立全屏 `playerOverlay` → 独立 `queueOverlay`（录制其下整层舞台进 `sheetBackdrop` 供 API 31+ 毛砂模糊）。
  2. `MainActivity.kt` 的 `MusicHost` 将单一 `PlayerUiController` 提升到 `CatalogShellScreen` 之外按 `ports` 托管；`player` 槽仅放无状态 `MiniPlayerBar`，`playerOverlay` 放 `PlayerStageOverlay`，`queueOverlay` 放全 App 唯一的 `QueueDrawerOverlay`。设置页 `if (!inSettings)` 的空闲服务释放生命周期与嵌套 `BackHandler` 优先级（队列抽屉 > 歌词回封面 > 播放页收起 > 主题/次级页/设置）完整保留。
  3. **零祖先变换防跳变（§5.2 / §6.3）**：迷你条在 `!pushed` 时保持 `translationY = 0` 与 `scale = 1`，仅导航胶囊独立下沉淡出；播放页 264dp 大封面外层锚点与歌词顶区 42dp 缩略封面均不施加父级位移/缩放（暂停 `0.935×` 缩放作用于大封面内层且共享飞行期归 `1.0×`，分拍退入场仅作用于非共享控件区），确保三端 `cover_${track.id}` FLIP 落点精准。
- **取舍说明**：下拉收起未直接使用实验性 `AnchoredDraggableState`（不同 Compose 1.7 小版本构造参数变动且不支持单规格下超过 `120dp` 分段 `0.42×` 阻尼与分离的 `280ms Standard Fluid` 退出 / `320ms Emphasized Decel` 回位曲线），改用稳定 API `Animatable + pointerInput + VelocityTracker + NestedScrollConnection` 实现 `PlayerPullDismissState`，逐值对齐 §5.2 与 §6.6 全部阈值（`6dp` 起拖、`120dp` 拐点 `0.42×` 阻尼、释手 `>105dp` 或 `vy > 0.55 dp/ms` 顺势滑至 76% 淡出且禁用反向 FLIP 防回弹残影）。

## 3. `LyricsTheme` 迁移与对比度等价表（§6.1）

旧 `ui/lyrics/LyricsTheme.kt`（独立蓝紫浅/深色组及 `LocalLyricsColorTokens` 平行覆写钩子）已整文件删除；`LyricsScreen` 直接消费 U1 的 `LocalElymsColors` 与 `FilmAura`，未来 U4 溯星澜主题包统一走 `ElymsTheme` 体系。

| 语义角色 | 旧 `LyricsTheme` 令牌对（浅色基准） | 旧 WCAG 对比度 | U3 实际 `ElymsColors` 令牌对 | U3 实测 WCAG 对比度 | 等价性与可读性结论 |
| --- | --- | --- | --- | --- | --- |
| 歌词次要/非活动基色 | `onSurfaceMuted (#4A556E)` vs `#F2F5FC` | `6.83 : 1` | `inkSecondary (#625C55, alpha=1.0)` vs `canvas (#F4F1EA)` | **`5.85 : 1`** | 保持实心不透明且 `≥ 4.5 : 1`（AA+）；在全部 6 组 `FilmAura.auraLight` 顶光色下为 **`5.32 : 1 ~ 5.98 : 1`**，全量 `≥ 4.5 : 1`；列表远近景深 40%/24% 仅作用于 GPU 行层。 |
| 歌词页主标题/空态主文 | `onSurface (#172341)` vs `#F2F5FC` | `14.52 : 1` | `inkPrimary (#191715, alpha=1.0)` vs `canvas (#F4F1EA)` | **`15.85 : 1`** | AAA 级，优于旧基准。 |
| 活动行/逐字扫光高亮 | `accentLyric (#5350A4)` vs `#F2F5FC` | `6.31 : 1` | `accentEmber (#B25238, alpha=1.0)` vs `canvas (#F4F1EA)` | **`4.48 : 1`** | 活动行固定 `22sp SemiBold`（WCAG 大字阈值 `3.0 : 1`），达 AA 大字标准；三层光晕于屏幕 54% 纵深归零确保正文区无彩雾降对比。 |
| 底部播控圆盘图标 | `onAccentLyric (#FFFFFF)` vs `#5350A4` | `6.92 : 1` | `inkInverse (#FAF8F4)` vs `accentInk (#1C1A18)` | **`16.36 : 1`** | AAA 级，优于旧基准。 |

`LyricsTimelineTest.themeTokensMaintainOpaqueMutedGrayAndWcagContrastAtLeast4Point5` 已等价迁移为断言上述 `ElymsColors` 实心不透明不变量与对比度下界（含 6 组 `FilmAura.auraLight` 校验）。

## 4. 队列抽屉与页内队列合并方式（§3.7）

- **唯一实现**：删除 `QueueScreen` 独立全屏 `Scaffold` 外壳，改为直接路由到 `QueueDrawerOverlay`；主壳迷你条、播放页顶栏、播放页底胶囊、歌词页顶栏四处入口全部打开 `MainActivity` 中的同一个 `QueueDrawerOverlay` 实例（独立预览/调用 `PlayerScreen` 或 `QueueScreen` 时也复用同一 `QueueDrawerOverlay`），杜绝两套队列形态并存。
- **Port 边界内落齐抽屉操作**：冻结的 `QueuePort` 仅提供 `observe / snapshot / jumpTo / move / remove`，不含批量清空或拉取精选队列接口。
  - 顶栏「清空」通过 `QueueUiController.clearQueue()` 在不改动 `QueuePort` 契约的前提下，先移除全部非当前项、最后移除当前项（避免中间切曲重装），空队列时进入规范禁用态（`opacity 0.38 + saturate 0.4 + 阻断点击`）；
  - 空态「载入精选队列」由宿主注入导航回调，点击后收起抽屉与播放页并切至「推荐」页供用户直接点播精选曲目；末曲滑删尚在 5s 撤销窗内时不覆盖撤销提示。
- **零语义改动**：拖拽重排预览与校验、左滑删除、延迟提交撤销方案 A（`undoWindowMs`、超时检查、切页提交）、自动跟随、定位当前、不可用降暗与重试判定全部原样沿用 `QueueUiController`。

## 5. R-U1 建议 3（`bodyMedium` 桥接粒度）在播放/歌词页的观察结论

- U3 改造后的 `PlayerScreen`、`LyricsScreen`、`QueueScreen` 与 `MiniPlayerBar` 已全部直接消费 `LocalElymsTypography` 专属字阶（`playerTitle`、`playerCaption`、`lyricActive`、`lyricInactive`、`subTopTitle`、`sectionTitle`、`rowTitle`、`bodySmall`、`metaCaption`、`microTime`、`eyebrow`、`qualityBadge`），不再依赖 Material 3 `bodyMedium` 桥接。
- 仅 `MainActivity` 访客登录 `TextButton` 等极少量基础 Material 组件间接受 `Typography` 影响，静态检查未见固定高度裁切或正文过小冲突；建议继续保持 `bodyMedium -> bodySmall (12.5/21sp)` 映射，待 K80 真机及系统大字体档位实测后再决定是否微调。

## 6. 测试与验证清单

- **已迁移既有测试**：`ui/src/test/kotlin/my/elyms/music/ui/lyrics/LyricsTimelineTest.kt`（对比度与不透明不变量等价迁至 `ElymsColors` + 6 组 `FilmAura`）。
- **新增 JVM 单测**：`ui/src/test/kotlin/my/elyms/music/ui/player/PlayerStagePresentationTest.kt`（6 项）：
  1. `sharedStageCoverKeyMatchesSpecFormatAndStaysStableAcrossMiniPlayerAndLyrics`（`cover_${track.id}` 三端稳定性、重复入队与无元数据 `entryId` 兜底）；
  2. `queueDrawerEmptyStateDisablesClearAndModeChipsAndGatesFeaturedButton`（空态/末曲待撤销态/正常态/加载态下清空、模式芯片与精选按钮映射）；
  3. `clearQueueRemovesNonCurrentEntriesFirstThenCurrentViaExistingQueuePort`（非当前项先删、当前项后删顺序验证）；
  4. `lyricsSegmentedModeAndDepthScaleMappingMatchSpec`（原文/翻译/罗马音下标映射、100%/40%/24% 景深与 1.0×/0.82× GPU 缩放）；
  5. `lyricsHairlineSeekToFractionRespectsPreviewClampingAndSeekability`（发丝进度轨定位的 P8 试听窗口钳制与不可 seek 阶段拦截）；
  6. `pullDismissPhysicsDockCompensationAndReducedMotionMatchSpec` & `folioLyricsActualTokenContrastValuesStayWithinVerifiedBounds`（下拉阻尼/阈值/形变、底座 16dp 补偿、减弱动画 ≤10ms 线性瞬切、实际令牌对比度边界）。
- **待 CI 与真机验证**：本机无 JVM/Gradle，已完成全部 19 个变动文件的静态括号/导入/OptIn/可见性核验与 `git diff --check`；待协调者拣入后在 GitHub Actions 跑全量 `testDebugUnitTest` + `assembleDebug`，并在 REDMI K80（及 API 29–30 / 关闭系统动画）实测 FLIP 展开收起、同台歌词转景与扫光、阻尼下拉、毛砂队列抽屉与长列表联动。
