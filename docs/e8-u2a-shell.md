# E8-U2A 悬浮双岛与我的页

## 结构和接线

| 位置 | 本单职责 |
| --- | --- |
| `MainActivity.kt` | 开启透明系统栏。按账号代次持有设置状态、播放服务与同代点播校验。将设置、播放器和系统返回注册作为槽传给目录，沿用已有的 `:app` Activity 依赖。设置打开时仍释放空闲播放服务，主题管理内层返回优先。 |
| `CatalogShellScreen.kt` | 保留按 scope 和 catalogPort 隔离的控制器、历史重播与目录请求。三页用 DisplayPage 页眉。我的页含访客登录、刷新、设置、历史卡、歌单与我喜欢分段。详情使用 SubTopTitle 和 HairlineBar。 |
| `ShellMotion.kt` | 同级页、分段滑块、悬浮导航、底雾、次级页视差与遮罩。导航和播放器在同一底部对齐层，位于切页动画外。 |
| `CatalogListPane.kt` | 推荐、搜索和我的共用列表，保留逐项唯一键、错误重试、下拉刷新和自定义分页尾项。44dp 印章与文字间距 12dp，行内距上下 12dp、左右 16dp。组内分隔线 0.5dp，左右留 72dp 和 16dp。 |
| `shell/FolioSurface.kt`、`shell/FolioIcon.kt` | 消费 U1 的 Level 1/2 表面与分层阴影参数。图标以 24 为视口，按实际绘制比例反算线宽，保持 1.65dp。 |
| `PlayerUiState.kt`、`MiniPlayerBar.kt` | 从既有快照向展示层透传可空 trackId。同曲重复入队按同一 ID 选 FilmAura，缺元数据时用 entryId 兜底。保留原播停、展开和封面槽签名。带额外回调的重载接现有 next 和 QueueScreen。 |

## 安全区和材质

- 导航两侧 32dp，高 44dp。迷你条两侧 14dp，高 60dp。两岛各自使用 navigationBarsPadding 和 8dp 手势净空，迷你条再上移 44 + 8dp。双岛总高 112dp，空队列在创建迷你条节点前返回，导航位置不变。
- 顶层仅在顶部和左右消费系统安全区。列表内部底留白按 §6 计算为 144dp 加实际导航栏底距。导航栏为 20dp 时合计 164dp。固定的 164dp 五段底雾覆盖滚动内容，列表末行与分页按钮可滚出遮罩。次级容器使用 safeDrawingPadding，歌单详情另留 28dp。
- API 31 及以上用 GraphicsLayer 录制底页，在两岛的独立背景层按根坐标重放，用 BlurEffect 做 22dp 模糊，再叠 SurfaceGlass。API 29–30 跳过录制，改用 96% SurfaceElevated。两条路径均保留三层影、顶缘高光和 0.5dp HairlineRim。组卡按懒列表行裁剪侧影，首尾保留圆角。
- 迷你条的 42dp 封面保留共享元素锚点。左侧边晕用 26% 顶光色，随进度首色一起用 600ms StandardFluid 插值。保留试听、忙碌、不可重试禁用与未知时长进度。播放时三柱错相起伏，暂停后退出无限动画，保持 3dp 基线。系统动画比例为零时律动和骨架静止。

## 切换与取舍

- Tab 和分段用 240ms StandardFluid。入场从目标方向 10dp 淡入，离场向相反方向移出 10dp。滑块跟随选项索引，页面切换不带动双岛。
- 历史、设置及歌单详情共用一次推入。340ms EmphasizedDecel 将次级页自右侧一屏推至原位，左影从零到 9%，底页左退 18% 并叠 12% 暖墨。返回用 280ms StandardFluid 逆向回位。双岛独立执行 240ms ExitCrisp 下沉 16dp 淡出与 300ms EmphasizedDecel 回升。
- 推入保留底页列表位置，并拦截穿透点击。控制器关闭歌单时即时清除选择，退出画面使用同代最后一帧。换代重建整个壳层，不跨代持有画面。
- 默认刷新复用目录的歌单和喜欢加载方法，详情下拉走当前详情重试，外部传入刷新回调时优先调用。刷新图标转动 540ms，骨架至少显示一个 680ms 动画周期，慢请求延续到结束。历史入口显示「本地记录」，不新增历史订阅。
- 推荐与搜索保留原槽。快捷搜索、药丸输入框、历史及设置内页细节归 U2B。播放器展开仍走 PlayerExpandableContainer，队列入口复用现有全屏队列。共享封面 FLIP、播放页三层光晕和队列抽屉归 U3。

## 验证

- 既有测试断言全部保留，无需迁移。`CatalogUiControllerTest` 增加三页指示位置及 0/20/48dp 导航栏的底距测试。`MiniPlayerBarUiStateTest` 增加播放、暂停、清空、重复入队和换曲的律动与配色断言。空队列单测验证 visible 投影，节点树及动画需真机复核。
- GitHub Actions 待跑全量 testDebugUnitTest 与 assembleDebug。重点回归 CatalogUiStateMapperTest、CatalogUiControllerTest、MiniPlayerBarUiStateTest、PlayerUiStateMapperTest、PlayerUiControllerTest，以及搜索、历史、队列和主题测试。本机未跑 Gradle。
- 真机检查 REDMI K80 长列表滚到底、手势与三键导航、快速往返切页、系统返回、主题管理嵌套返回、账号切换、空队列高度、试听和播控。另在 API 29–30 对照玻璃降级，关闭系统动画验证静态骨架与律动。
- R-U1 建议 3 的源码观察中，bodyMedium 仍桥接 12.5/21sp。新页眉、行标题、迷你条主副标题直接使用对应字阶。其余沿用桥接的说明和加载文案未发现固定高度冲突。未实测大字体与设备排版，留 U3 继续观察。
