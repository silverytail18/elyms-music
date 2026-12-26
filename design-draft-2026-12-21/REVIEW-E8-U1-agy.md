# E8-R-U1 异人复核意见（agy）

- **复核对象**：`impl/e8-design@594f3cf`（Codex 实现提交 `00e3c45`，协调者合并 `594f3cf`）
- **集成 CI**：GitHub Actions run `51928741203`（sha `594f3cf`）`verify` 全绿（全量单测 + `assembleDebug`）
- **对照依据**：`/opt/orca-trial/brief-e8-codex-u1.md`、`/opt/orca-trial/e8-refs/DESIGN-SPEC-agy.md`（§2 / §5.1 / §6-1）、`/opt/orca-trial/e8-refs/THEME-AGY-SPEC.md`（§2.4 / §6）
- **复核结论**：**通过**（阻断项：0；非阻断建议：3）

---

## 逐项核查结果

| # | 核查维度 | 结论 | 关键核验摘要 |
|---|---|---|---|
| 1 | 令牌逐值核对 | 通过 | `ElymsColors.kt` 覆盖 §2.1 A/B/C 全部 22 项颜色令牌与 alpha 值（含 `pushScrim 0.12`、`accentEmberSoft/accentSageSoft 0.105`、`dangerOutline 0.28`、`dangerPressed 0.13`），无错值/漏项；`FilmAura` 6 组 × 5 色与 §2.1D 逐色吻合，`Math.floorMod` 稳定覆盖负哈希与 `Int.MIN_VALUE`；`FolioAura` 三层坐标/尺寸/透明度/600ms 逐值一致。`ElymsTypography.kt` 覆盖 §2.2 全角色，衬线正字距（`+0.02 / +0.015 / +0.01em`）、无衬线 `tnum, lnum`、`lyricInactive` 保留 22sp 基字号配 `0.82f` GPU 缩放全部吻合。`ElymsMetrics.kt` 的圆角（8 档）、间距、发丝线 `0.5dp`、`72dp` 缩进、安全区（`safeBottom 20dp / dockHeight 112dp / maskHeight 164dp` 等）、图标（24 视口 / `1.65dp`）及 Level 0–4 漫射影参数与 §2.3 逐值一致。 |
| 2 | 动效令牌 | 通过 | `ElymsMotion` 三条 `CubicBezierEasing` 控制点（`(0.22,1,0.36,1)` / `(0.32,0.72,0,1)` / `(0.4,0,1,1)`）与时长梯度 `T1=140 / T2=240 / T3=340 / T4=440` 与 §5.1 完全一致。 |
| 3 | `ElymsTheme` 桥接 | 通过 | `LocalElymsColors` / `LocalElymsTypography` / `LocalElymsMotion` / `LocalThemeConfig` 均提供非空默认值兜底；`folioScheme` 将 `background/surface` 落 `canvas`、`surfaceContainer*` 落 `surfaceElevated`、`surfaceVariant` 落 `surfaceRecessed`、`primary/secondary/tertiary/error` 分别落曜墨/余烬/鼠尾草/红赭；审阅既有八屏对 `MaterialTheme.colorScheme` 的消费位点，均在 AA/AAA 可读范围内，无明显渲染跑偏。 |
| 4 | `ThemeConfigStore` | 通过 | `ThemeConfig.kt` + `ThemeConfigStore.kt` 与 §6.2 全表逐键一致（`currentThemeId` 默认 `lumiere_folio`；`elyms_astral` 五键及默认值；`lumiere_folio.auraIntensity="standard"`；`background_store.global` 与可空 `overrides` 仅声明模型与默认值）。沿用 E7 临时文件 + `fd.sync()` + `ATOMIC_MOVE` 持久化，不引入新依赖；缺失/损坏/未知枚举回退默认快照，主题间隔离不迁移。 |
| 5 | 主题管理 UI 与信息架构 | 通过 | 严格符合 §6.1 树：设置页通过 `LocalOpenThemeManager` 仅增单行「主题管理」+ 当前主题名，未改 `SettingsScreen` 冻结六参签名；`ThemeManagerScreen` 顶部同级「背景」节 + 主题列表两卡（溯星澜、柔光留声册）+ 未来主题不可用占位卡；`AstralConfigScreen`（深浅变体 + 四特效开关 + Q 版动态与系统从严提示 + 底部背景深链）与 `FolioConfigScreen`（光晕三档 + 底部背景深链）全部真实读写 `ThemeConfigStore`；三处入口共用 `BackgroundSettingsPlaceholder` 并保留上下文与 `BackHandler` 返回路径。 |
| 6 | 边界纪律 | 通过 | 未改动任何 E2–E7 冻结 Port 契约；未触碰 `ui/lyrics/LyricsTheme.kt`（U3 范围）；未发明规格外功能；未提交凭据/密钥/媒体文件；`docs/e8-u1-theme-foundation.md` 明确标注 U1 范围与 U2/U3/U4/U5 边界，未冒充完成 `elyms_astral` 视觉渲染。 |
| 7 | 测试质量 | 通过 | 新增三类单测共 13 个用例（`ThemeConfigStoreTest` 5 例、`ElymsTokensTest` 4 例、`ThemeUiControllerTest` 4 例），覆盖默认/往返/隔离/损坏回退/替换失败、全量色板桥接/曲线 101 点采样/负哈希及 `Int.MIN_VALUE`/字阶与刻度、以及加载期排队修改与失败回滚重试；既有测试零删除、零放宽，CI 全绿。 |

---

## 阻断项

无。

---

## 非阻断建议（供 U4 / 后续迭代参考）

1. **动态广播注册显式标志**（`ui/src/main/kotlin/my/elyms/music/ui/theming/ChibiMotionNotice.kt:42`）：当前 `targetSdk = 35`，虽然 `PowerManager.ACTION_POWER_SAVE_MODE_CHANGED` 属系统受保护广播在 Android 14/15 不会直接抛出 `SecurityException`，仍建议改用 `ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)` 以满足 Android 14+ 规范并规避 `UnspecifiedRegisterReceiverFlag` Lint 告警。
2. **冷启动首帧主题态闪烁预案**（`ui/src/main/kotlin/my/elyms/music/ui/theming/ThemeUiController.kt:66-72`）：当前控制器在 `init` 中异步读取磁盘，首帧先以默认 `ThemeId.FOLIO` 发射。U1 两主题均走 Folio 渲染无体感，但 U4 接入深色「星澜夜」变体后，若用户已启用溯星澜，冷启动可能出现一帧浅色闪屏；建议在 U4 接入视觉时评估首帧同步预读或启动页遮蔽。
3. **Material `bodyMedium` 桥接粒度**（`ui/src/main/kotlin/my/elyms/music/ui/theme/ElymsTheme.kt:52`）：当前 `bodyMedium` 与 `bodySmall` 均桥接为 `type.bodySmall (12.5/21sp)`，在 U1 下与既有屏幕兼容良好；若 U2/U3 改造过程中发现部分 Material 3 组件期望 `bodyMedium` 接近 14sp 正文尺寸，届时可按实际视觉微调该行映射。
