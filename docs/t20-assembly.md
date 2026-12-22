# T20A 生产装配与合成回归

基线为 `impl/e7-release` 的 `d265aab`。第 21 项的宿主调用点与历史重播已落码。当前可到达的生产路径是访客公开目录。实名网关缺失、T19F 未合入、Actions 和真机待验，不能据此关闭实登或实播验收项。

## 启动与实例归属

```text
AndroidManifest MAIN / LAUNCHER
  MainActivity → MusicHost → ElymsApplication（PlaybackOwner）
    ├─ AccountPort.current() → PlaybackGeneration（每个活跃代次一份）
    │   ├─ MusicCatalog → CatalogShellScreen → 我的 / 歌单 / 我喜欢
    │   │                └→ 推荐槽 PublicCatalogHost → CatalogListPane
    │   ├─ PlaybackHistory → HistoryStore → 我的 / 播放历史
    │   ├─ LyricsPort → PlayerScreen → LyricsScreen
    │   └─ SettingsStore → PlaybackCache → T19F 目的地（待接）
    └─ 绑定 PlaybackService → 既有单 PlaybackEngine / ExoPlayer / MediaSession
        ├─ 本代 QueueEngine、PlaybackSourcePort、PositionStore、PlaybackHistory、PlaybackCache
        └─ onEngineChanged → EnginePorts
            ├─ EnginePlayerPort → MiniPlayerBar / PlayerScreen / 歌词 / 队列 / 重播
            └─ EngineQueuePort → PlayerScreen → QueueScreen
```

- `MainActivity` 是唯一导出的启动 Activity。登录按钮显式启动不导出的 `LoginActivity`。T04 的安全窗口和 WebView 清理门保留。账号层提供扫码端口后挂载原 `QrLoginScreen`，提交后返回，主宿主重新读取账号。没有网关时提示并返回，避免停留在空白 WebView。
- `ElymsApplication` 在前台宿主进入时重读账号，按完整账号键和代次选择实例。访客沿用 `guest/0` 与原目录。实名目录用账号键摘要和代次。换代撤下旧界面、停旧引擎、解绑并等待服务撤回引擎，再换端口。确认退出由设置层调用 `accounts.logout(expected)`，核对代次后交原账号端口提交，再读 current。仍为原代则保留数据。旧实名代失效后撤销断点写入、销毁历史和设置、清理断点及媒体缓存。当前有限次重试不涵盖进程被杀后的残留清扫，实名接入还须验证失败恢复。
- 目录可见时用显式 MediaSessionService action 和 BIND_AUTO_CREATE 绑定。进程内只借用服务经 PlaybackOwner 发布的引擎，显式 addSession 登记系统会话。无引擎时不发选曲或重播命令。退后台或进入设置只释放界面绑定，播放前台生命周期交 Media3。占用期间清缓存仍按 T19 返回 BUSY。服务销毁时撤回端口，服务 scope 取消订阅。系统拉起、后台续播和通知行为待 K80 验。
- 访客的 `musicCatalog(GuestLibrary)` 将私库留空，公开请求只走 `publicCatalog()` 提供的 BrowsePort。推荐和歌单明细复用现有 `CatalogListPane`，用服务端游标翻页。搜索沿用基线占位。歌词复用 `publicLyrics`，取源复用 `PlaybackSources()`。后者默认匿名，既有加密会话绑定仍失败关闭，本单未改桥或授权逻辑。
- 基线中 AccountPort 仅有接口，AuthGateway、QrGateway 无生产实现，AccountCatalog 需要账号侧的授权传输。实登层须在进程恢复时安装 `AccountServices`，一次提供账号、扫码工厂、实名 MusicCatalog、歌词和同代取源端口。当前没有安装方，无法实际登录、切号或访问私库。宿主不尝试生成凭据或用访客请求代发私人请求。

## 第 21 项对照

| 项目 | 生产调用点与检查方式 |
| --- | --- |
| CatalogShellScreen | `app/.../MainActivity.kt` 的 MusicHost 传入本代 MusicCatalog 和 PlaybackHistory。目录宿主新增可选行点击、页头、推荐和分页尾部插槽，需要 agy 复核。 |
| EnginePlayerPort | `app/.../PlaybackGeneration.kt` 的 EnginePorts 在服务回调中创建，构造器直接取引擎的 queue 和 scope。EngineQueuePort 核对同一队列。 |
| MiniPlayerBar | `MainActivity.kt` 的 PlayerHost 持有 PlayerUiController，订阅本次服务的 player。空队列不占高度，点击展开。 |
| 播放页展开 | PlayerExpandableContainer 的两个槽分别装迷你条与 PlayerScreen。展开期间迷你条控制器保持订阅，播放页使用同一个 player。页面沿用 E6 歌词及队列入口，返回可收起。 |
| 历史重播 | `MusicHost → CatalogShellScreen → HistoryScreen → HistoryUiController.replayTrack`。回调复核服务和代次后进入本次 EnginePorts 的 QueuePlayerHistoryReplayCommand。 |

目录选曲只把数值歌曲 ID 的十进制串当作本地 mediaId。取源和取词用 trackId。目录标题及从本代历史恢复的展示字段仅在内存同步查询，播放器、队列和历史共享查询。重播保留历史 mediaId。两路共用 enqueueNext，每次产生独立 UUID。空队列直接选中，非空先 next，再 play。引擎据此重新取源。只有整曲有效起播回执才由 PlaybackHistory 逐次记录，列表按歌聚合。界面不直接写入起播记录。

## 接缝和验收

- `my.elyms.music.ui.settings.SettingsScreen` 在基线缺失。按 [T19](t19-settings-contract.md) 和协调者确认的 T19F 签名，MusicHost 依次传入 settingsPort、accountPort、scope、versionName、versionCode、onBack。版本字段取自应用 BuildConfig。协调者合入 T19F 后在 MainActivity 导入该函数，给 MusicHost 传入 `settings = { settingsPort, accountPort, scope, versionName, versionCode, onBack -> SettingsScreen(settingsPort, accountPort, scope, versionName, versionCode, onBack) }`。未安装时隐藏设置按钮。
- `playback/src/test/kotlin/my/elyms/music/playback/AssemblyIntegrationTest.kt` 的 `loginCatalogPlaybackLyricsQueueAndHistoryReplay` 用合成扫码提交驱动账号快照、读取歌单并选择曲目，经过真实 QueueEngine、PlaybackEngine 和双适配器，记录取源请求与替身 Output 的装载和播放意图。核对双订阅、歌词请求及队列高亮、Ready 零记录、重复回执去重、暂停后重播新入队并再次装载、旧回执无效、两次起播两条明细一行聚合、错代不可读与关闭订阅。仅测试源集依赖 `:ui`。没有媒体读取、真实网络或 Compose 点击。
- 严格依赖锁依据现有 UI、播放模块和 AndroidX 依赖关系同步，未在本地运行 Gradle。由协调者推送后回读 Actions 的 testDebugUnitTest 和 assembleDebug，失败按依赖、代码、测试或基础设施逐项归因。K80 装机、登录、真实播放回执、重播出声、手势、帧率和系统行为仍须单独验收。
