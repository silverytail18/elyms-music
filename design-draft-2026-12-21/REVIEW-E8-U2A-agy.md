# E8-R-U2A 异人复核意见（agy）

- **复核对象**：`impl/e8-design@3458f02`（Codex 实现提交 `8960e6d`，协调者合并 `3458f02`，worktree 基线 `facf635`）
- **集成 CI**：复核时 CI run `51933280136`（sha `3458f02`）尚在运行中，本结论基于源码静态逐项复核
- **对照依据**：`/opt/orca-trial/brief-e8-codex-u2a.md`、`/opt/orca-trial/e8-refs/DESIGN-SPEC-agy.md`（§2.3 / §3.1 / §3.4 / §5.2 / §6 第 2、4 条）、`/opt/orca-trial/e8-refs/design-agy-v2.html`
- **复核结论**：**通过**（阻断项：0；非阻断建议：4）

---

## 逐项核查结果

| # | 核查维度 | 结论 | 关键核验摘要 |
|---|---|---|---|
| 1 | 双岛壳数值与降级材质 | 通过 | 悬浮导航胶囊 `44dp` 高、左右 `32dp`（`ShellMotion.kt:139`），`FolioSurface(floating = true, radius = pill)` 完整消费 `SurfaceGlass` + `0.5dp HairlineRim` + Level 2 三层影与顶缘 90% 高光；迷你条 `60dp` + 岛间距 `8dp` + 导航胶囊 `44dp` = `112dp`，两岛均以 `navigationBarsPadding + 8dp` 定位（迷你条再上移 `44 + 8dp`），符合 §6 第 2 条 `safeBottom = 20dp` 口径；顶层列表底 padding = `primaryListBottom(navigationBars)` = `144dp + navigationBars`（`CatalogListPane.kt:29-30`，单测覆盖 `0/20/48dp`）；底雾 `164dp` 五段曲线 `(0→0, 0.22→0.18, 0.50→0.62, 0.78→0.92, 1→1)` 与 §2.3 完全一致。API 31+ 通过 `GraphicsLayer` 只录制底页并在两岛独立背景层按根坐标差重放 + `BlurEffect(22.dp, TileMode.Clamp)`，前景控件与发丝轮廓不糊；API 29–30 跳过录制并降级为 `SurfaceElevated.copy(alpha = 0.96f)` + 完整三层漫射影 + 顶缘高光 + `0.5dp HairlineRim`（`FolioSurface.kt:34-74`），两条路径均成立。 |
| 2 | 图标与导航指示 | 通过 | `FolioIcon.kt` 统一 24 视口并按绘制缩放比反算线宽（`1.65dp / factor`），三档尺寸与圆头/圆角连接对齐 §2.3；三枚导航图标 `Compass`（像素级对齐原型）、`Search`（圆心半径及切线对齐）、`Book`（单笔圆弧与原型双路径高度吻合）形态一致；6 辐极简齿轮 `Settings` 与 `+1dp` 光学右移 `Play`、`16%` 填充 `Next` 均符合 §2.3。滑动背景指示器采用 `240ms StandardFluid` 追踪；`PeerPages` Tab 切换实现 `240ms StandardFluid` 目标来向入场 / 反方向 `±10dp` 交叉淡入，双岛位于外层静止锚定，符合 §5.2。 |
| 3 | 悬浮迷你条 | 通过 | `MiniPlayerBar.kt`：`60dp` 高、左右 `14dp`、`RadiusMiniBar 19dp`、`SurfaceGlass + HairlineRim + Level 2`；`42dp` 封面 `RadiusMiniCover 11dp`；曲名 `RowTitle`、歌手 `MetaCaption`；`36dp` 曜墨圆盘播放键（三角 `+1dp` 光学右移，忙碌态显示进度环）；下一首键与队列入口键（`onNext` / `onOpenQueue` 接 `mini.next()` 与 `QueueScreen`）；三柱微律动条 `Rhythm` 宽 `2dp`、视觉高 `3–11dp`、相位 `0/220/460ms`、周期 `920ms`、`AccentEmber`，暂停及系统动画关闭（`scaleFactor == 0f`）时退出 `rememberInfiniteTransition` 定格 `3dp` 基线（§6 第 7 条）；左侧氛围边晕按曲目 `FilmAura`（同曲多队列项共享 `trackId`，缺元数据回退 `entryId`）取 `26%` 顶光色 + `animateColorAsState 600ms StandardFluid`；空队列在创建任何节点前 `return`（外层无占位节点），原 5 参签名与 `playerSharedCoverElement` / `PlayerExpandableContainer` 展开机制完整保留。 |
| 4 | 我的页与歌单详情 | 通过 | `CatalogShellScreen.kt` & `CatalogListPane.kt`：页眉为衬线 `DisplayPage` + 访客登录 + 刷新圆钮（`540ms` 旋转 + 至少 `680ms` 宣纸微光骨架）+ 设置圆钮；「播放历史」独立 Level 1 纸卡（`44dp` 电影渐变底 + 时钟图标 + 「本地记录」）下接 `20dp`；「歌单 / 我喜欢」采用 `38dp` 滑动胶囊分段器（`240ms StandardFluid` 滑块）下接 `12dp` + `PeerPages` `±10dp` 交叉淡化；列表密度全量统一为 `44dp` 封面、`12dp × 16dp` 内距、`12dp` 图文距、`3dp` 主副文案距、`0.5dp` 发丝线（左缩进 `72dp` / 右 `16dp`）；歌单详情推入页顶栏使用 `SubTopTitle` + `0.5dp HairlineBar`（左右缩进 `20dp`），内容底留白 `28dp` + 外层 `safeDrawingPadding`。 |
| 5 | 次级页转场框架 | 通过 | `ShellMotion.kt`（历史 / 设置 / 歌单详情共用）：推入 `340ms EmphasizedDecel`，新页 `100% → 0%`、左侧投影 `0 → 9%`（`colors.pushScrim.copy(alpha = 0.09f)` × `depth`）、底壳视差 `-18%` + `12%` 暖墨柔罩（`colors.pushScrim` × `depth`），双岛以 `240ms ExitCrisp` 下沉 `16dp` 淡出；返回 `280ms StandardFluid`，双岛以 `300ms EmphasizedDecel` 轻升归位。底页在推入态清除语义树并由 `InputShield` 拦截穿透点击；退出期间保留上一帧快照（歌单详情关闭后不闪空）且按 `activeScope` 隔离不跨代。参数与行为完全对齐 §5.2。 |
| 6 | 边界、依赖锁与行为等价性 | 通过 | 仅改动 11 个文件，未触碰任何冻结 Port 契约（`domain/`、`data/`、`playback/`、`source/`、`source-api/`、`rust-bridge/` 均未改动）；`CatalogUiController` 状态语义未改，新增 `Mutex` 避免初始加载与手动刷新并发，按 `(scope, catalogPort)` 与 `activeScope` 隔离无跨代残留；`MainActivity.kt:99-105` 保留 `if (!inSettings)` 的 `acquirePlayback / releasePlayback` 生命周期，进入设置仍即时释放空闲播放服务；返回注册通过 `secondaryBackHandler` 槽下放 `:app`（`MainActivity.kt:132`），`:ui` 未新增 `activity-compose` 依赖，全部 `gradle.lockfile` 与 `build.gradle.kts` 均零改动，且与 `ThemeSettingsHost` 内层 `BackHandler` 优先级正确嵌套（后注册优先）；既有测试断言 0 删除 0 放宽，新增 2 项单测；无凭据/密钥/媒体入库。 |
| 7 | 交付文档 | 通过 | `docs/e8-u2a-shell.md` 的文件映射、安全区与降级口径、动效参数、U2B/U3 范围取舍均与代码一致；对 R-U1 建议 3 `bodyMedium` 桥接的源码观察结论（新页眉/行标题/迷你条直用对应字阶，沿用桥接文案未见固定高度冲突，真机与大字体留 U3 观察）客观合理。 |

---

## 阻断项

无。

---

## 非阻断建议（供 U2B / U3 精修参考）

1. **队列图标形态与原型微差**（`ui/src/main/kotlin/my/elyms/music/ui/shell/FolioIcon.kt:103-110`）：原型 `design-agy-v2.html:2681` 为「三横线 + 右下独立描边圆点」（`<circle cx="19" cy="17" r="2"/>`），当前实现绘为「三横线 + 右下完整八分音符（符干 + 符尾 + 实心圆点）」。辨识度良好，建议在 U3 统一播放页/队列四处队列图标入口时确认并保持全 App 一致形态。
2. **悬浮导航胶囊未选态墨色档位**（`ui/src/main/kotlin/my/elyms/music/ui/catalog/ShellMotion.kt:69-72`）：`SlidingPill` 共用 `colors.inkSecondary`（`#625C55`）作未选项颜色；规格 §2.1 B 约定「未选导航」使用 `InkTertiary`（`#928B83`），分段器未选项使用 `InkSecondary`。可按 `if (tabs) colors.inkTertiary else colors.inkSecondary` 微调，拉开底栏导航选/未选明度对比。
3. **曜墨圆盘播放键表面精修**（`ui/src/main/kotlin/my/elyms/music/ui/player/MiniPlayerBar.kt:238-241`）：当前迷你条 36dp 播放圆盘为纯色 `colors.accentInk`，规格 §4.1 约定三处曜墨圆盘（64/48/36dp）统一使用 `#2D2A27 → #161412` 纵向渐变 + 顶部 `0.5dp` 24% 白色内折光边 + 双层柔影；可在 U3 实现播放页与歌词页播放圆盘时抽取共用组件一并补齐。
4. **`AnimatedVisibility` 包裹 `player()` 的宿主层级（U3 预留）**（`ui/src/main/kotlin/my/elyms/music/ui/catalog/ShellMotion.kt:131-148`）：当前进入次级页（`pushed = true`）退场动画结束后，`AnimatedVisibility` 会移除 `PlayerHost` 组合节点（触发 `PlayerUiController.close()`，返回时重建）。当前无状态回退，但 U3 接入全局 `SharedTransitionLayout` 封面 FLIP 与毛砂队列抽屉时，建议将 `PlayerHost` / 全屏播放舞台与双岛下沉退场容器解耦，仅对迷你条本体做下沉淡出，避免次级页切换时销毁播放器控制器与共享转场上下文。
