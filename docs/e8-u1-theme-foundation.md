# E8 U1 · Folio 令牌与主题管理地基

柔光留声册是默认主题。主界面和登录界面始终使用 Folio 的纸基、墨色、字阶与形状。选择「空想故知 · 溯星澜」会保存当前主题，更新设置页摘要、启用标记和专属配置。U1 仍以 Folio 渲染，溯星澜的预览图位、色板和场景在 U4 接入。

## 分层与生命周期

- `:domain` 的 `ThemeConfig.kt` 声明不可变配置快照和独立的 `ThemeConfigPort`。主题 ID 使用 `lumiere_folio` 和 `elyms_astral`。原有设置、账号、播放端口保持原样。
- `:data` 的 `data.settings.ThemeConfigStore` 实现文件读写，私有序列化记录负责映射 JSON 名称。领域模型无需引用序列化注解。
- `:ui` 的 `my.elyms.music.ui.theme` 放视觉令牌和 Compose 入口，`my.elyms.music.ui.theming` 放主题包列表、管理状态及界面。可用包持有 ID，`ThemePack.Future` 只占一个展示位。
- `:app` 的 `ElymsApplication.themes` 在首次使用时创建一个 `ThemeUiController`。两个 Activity 均观察其 `StateFlow<ThemeUiState>`，将快照传入 `ElymsTheme`。全机外观与账号代次独立，不保存任何账号材料。
- 控制器在应用主协程作用域里用同一个 `Mutex` 排队执行首次加载和后续修改。阻塞读写切至 IO，修改以锁内最近一次成功快照为基础。退出子页面不会取消在途保存。只有原子替换成功才更新选项，失败保留上次选择并显示重试提示。

## 令牌对照

基底采用《柔光留声册 v2》§2、§5.1、§6 第 1 条。Compose 入口提供 `LocalElymsColors`、`LocalElymsTypography`、`LocalElymsMotion` 和 `LocalThemeConfig`。旧屏继续读取 `MaterialTheme`，新组件可直接读取语义令牌。

| 规格 | 代码位置 | 用法 |
| --- | --- | --- |
| §2.1 A | `ElymsColors.kt` 的 `canvas`、`surface*`、`hairline*`、`scrim`、`pushScrim` | 宣白纸基、浮纸、玻璃、抽屉、凹槽、按下态、四档分隔与遮罩，透明色按表内 Compose ARGB |
| §2.1 B、C | `inkPrimary/Secondary/Tertiary/Inverse`、`accentInk/Ember/EmberSoft/Sage/SageSoft/Danger` | 标题与说明、当前播放、音质、警示。两档软底使用 0.105，危险描边和按压分别用 0.28 和 0.13 |
| §2.1 D | `FilmAura.forSong(String)`、`FolioAura` | 六组五色按表序固定，使用字符串哈希的非负模，覆盖负数和最小整数。三层光晕位置、尺寸、透明度及 600ms 跨色参数供后续屏幕消费 |
| §2.2 衬线 | `ElymsTypography.displayPage/displayHero/playerTitle/lyricActive/lyricInactive/subTopTitle/sectionTitle` | 平台 Serif，字距 +0.01 至 +0.02em。歌词非活动行保留 22sp 基字号，绘制缩放 0.82 |
| §2.2 正文 | `rowTitle/bodySmall/metaCaption/microTime/eyebrow` | 平台 SansSerif，表格数字 `tnum, lnum`。中英文眉标字距分别为 +0.10 和 +0.14em |
| §2.3 | `ElymsMetrics.kt` 的 `ElymsSpacing`、`ElymsInsets` | 页边距、数字列、行密度、0.5dp 发丝线与 72dp 缩进。双岛 112dp 加手势区 20dp 与渐隐 32dp，顶层滚动底留白 164dp |
| §2.3 | `ElymsRadius`、`ElymsIcons` | micro、thumb、miniCover、card、miniBar、hero、sheet、pill 依次为 4、10、11、16、19、22、26、999dp。图标 24 视口，线宽 1.65dp |
| §2.3 | `ElymsElevation`、`ElevationLevel`、`ShadowLayer` | 0–4 级表面、模糊、高光、边缘和分层扩散影参数，封面影接收 auraDeep 与暂停态 |
| §5.1 | `ElymsTheme.kt` 的 `ElymsMotion` | emphasizedDecel、standardFluid、exitCrisp 三条贝塞尔曲线，T1–T4 为 140、240、340、440ms。配置分段选中底色采用 T2 与 standardFluid |
| §6 第 1 条 | `ElymsTheme` | Material 主色用曜墨，第二、第三色用余烬与鼠尾草，背景及基础表面用 Canvas，卡片容器用浮纸。字号桥接覆盖全部 15 个角色，五档形状取 4、10、16、22、26dp |

《溯星澜 v4》§2.4 继承上述刻度。两份文字对 BodySmall 行高分别写为 21sp 和 20.5sp，U1 当前渲染 Folio，按基底 §2.2 采用 12.5/21sp。U4 接入溯星澜专属字阶时再按 §2.4 区分。

## 文件和配置域

沿用 E7 文件存储的同目录临时文件、同步和原子替换做法。使用 `:data` 已有的 kotlinx-serialization-json 和编译插件，避免为小型配置增设 DataStore 依赖和变动严格依赖锁。正式文件为 `filesDir/theme/theme.json`，临时文件为 `theme.json.tmp`。缺失、损坏、不可读或枚举无效时加载默认快照，只读取正式文件。

| §6.2 JSON 域 | 初值及约束 |
| --- | --- |
| `currentThemeId` | `lumiere_folio`。启用只修改 ID，不复制或重置其他域 |
| `elyms_astral` | variant 默认 nocturne，可选 dawn。fx 下的 scene、ribbon、dust、petal 及同级的 chibiMotion 均默认开启 |
| `lumiere_folio` | auraIntensity 默认 standard，可选 weak 或 strong |
| `background_store` | global 为跟随主题的 BgConfig，overrides 默认为空，按 ID 取值可空。缺省和显式 mode=theme 可区分 |

背景只声明和保留数据。规格仅指定 mode 默认 theme，其余未选图字段采用中性初值，fileName 和 lumMetrics 为空，scale 为 1，posX、posY、manualDim、blurDp 为 0。亮度记录只声明 lumMean、lumTop、lumBot、floorDim。

## 屏幕接入

1. `MainActivity` 在原设置目标处挂载 `ThemeSettingsHost`。宿主用 `LocalOpenThemeManager` 提供回调，`SettingsScreen` 的就绪列表只加「主题管理」及当前主题名一行，六参签名不变。`LoginActivity` 沿用原登录流程。
2. `ThemeManagerScreen` 顶部为背景摘要。列表依次为溯星澜、柔光留声册和不可用的未来主题。未启用的主题也可直接配置。
3. `AstralConfigScreen` 提供两档变体、四个独立特效和 Q 版动态。提示监听省电模式及系统动画时长比例为零的变化，不回写临时限制。`FolioConfigScreen` 保存三档光晕强度。
4. 管理页和两张配置页共用 `BackgroundSettingsPlaceholder`。主入口传全局上下文，配置深链保留正在编辑的主题 ID。系统返回和顶栏返回沿同一路径回到来源页。

## 后续边界与验证

- U2 接入双岛、各业务屏版式及组件细节，消费留白、图标、发丝线、阴影与动效参数。
- U3 接入播放和歌词同台视景、封面氛围与强度、歌词缩放和队列抽屉。U1 保留 `LyricsTheme.kt` 与既有播放动效。
- U4 接入溯星澜双变体、光河源头预览与场景裁切、特效、Q 版素材与实际动态守卫。
- U5 实现背景来源优先级、选图、裁剪、护栏、图片存储和损坏恢复，替换当前占位内容。
- `ThemeConfigStoreTest` 覆盖默认模型、JSON 键、切换隔离、文件往返、损坏回退和写入失败。`ThemeUiControllerTest` 用 Fake 验证主题列表、启用回读、排队修改与失败重试。`ElymsTokensTest` 验证颜色及桥接、预设映射、曲线、时长、字阶与关键刻度。完整单测与 assembleDebug 由 GitHub Actions 执行。
