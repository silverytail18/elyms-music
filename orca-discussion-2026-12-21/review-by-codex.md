# 对 agy《自研 Android QQ 音乐播放器架构与设计提案》的互评

建议保留封面驱动的视觉方案，暂缓把 D 定为首选。汇总前优先纠正网关凭据存储、取源错误归因和离线承诺，再按同一验收标准比较 A、C、D。依据见下文第一至三节。

行号 L 指同级工作区 qqmusic-agy/PROPOSAL.md（332 行）。参考路径相对 refs/，简写 P = QQMusicApi/qqmusic_api，N = qq-music-api-yakult/src，Y = YAQMC，R = YAQMC/crates/yaqmc-provider-qqmusic/src，A = YAQMC-Android/apps/android/nativeApp/src/main/java/org/yaqmc/android，W = QMusicWatch/app/src/main/java/com/ronan/qmusicwatch。仅静态阅读，未构建、运行参考项目或登录账号。下文“实测”只指仓库所记范围，成本为评审估算。

## 一、引用属实性

|提案锚点与判定|对照结果及应改措辞|
|---|---|
|L16 两种网关均持久化加密会话，**对不上**|QQMusicApi/web/src/core/credential_store.py:47、149–153、205–214 将 model_dump_json 直接写入 SQLite 的 TEXT 列。P/models/request.py:64–94 含 musickey 和刷新材料。N/services/auth/fileAuthSessionRepository.ts:43–75 才有 sealJson/openJson，且依赖配置，缺密钥可退到内存。Python 部署必须另算静态加密、备份和密钥管理。|
|L36 手表扫码闭源缺口，**属实**|QMusicWatch/README.md:29–38 说明服务端未公开，docs/qqmusic-app-qr-login.md:30、35–39 记录 MQTT 转接和真实用户确认。只能确认该次登录，不能外推所有渠道。|
|L40、48 QQ 完美一键回跳，**夸大**|R/qqmusic/oauth.rs:101–128 确有 QQ/TIM 与微信的包名、主机和路径白名单。A/OAuthActivity.kt 的外跳校验只证明允许处理指定导航，无法保证网页一定触发或 K80 回跳成功。应写“优先尝试，失败转扫码”。|
|L53、57 凭据退避与原子轮换，**属实**|W/data/SessionVault.kt:19–26、42–48 有 150/500 ms 退避和比较当前 Cookie 后更新。后者仅保护 Cookie，整套令牌与账号代次的原子替换仍须自建。|
|L71 日推接口，**部分夸大**|N/services/recommend/dailySongs.ts:10–12 记录两种账号按系统目录 202 读当日日推。P/modules/recommend.py:31–45、107–113 分别是首页流和雷达，不能把其游标当成日推分页依据。|
|L81 两端都是 ExoPlayer，**对不上**|W/playback/PlaybackService.kt 使用 ExoPlayer。A/media/PlaybackService.kt:28、91 创建 CorePlayer，A/media/CorePlayer.kt 类注释明确 Rust 持有唯一播放引擎与时钟。A/media/NativeAudioDataSource.kt:15–30 有流桥接，不能据此推断主播放器相同。|
|L93–95 红心回读与目录限制，**前者属实，后者夸大**|N/services/user/songLike.ts:29、50、68、83 有禁重试、201 和回读。普通目录判断在 ownedPlaylist.ts:20–38，允许 dirType 缺省。playlistTracks.ts:23–48 仅核对首 100 首，查不到可能是 unknown，大歌单不应直接宣布失败或补写。|
|L99–100 上报强依赖 vkey，**夸大**|R/qqmusic/play_report.rs 的 play_report_vkey 返回 Option，publish_play_duration_report 校验账号代次和有效时长，给请求附可选值。15 分钟是本地缓存期限，服务端是否必需、能否入账均未验证。|
|L124、317 将 104003 分别判为无权益、签名过期，**对不上**|N/protocol/businessCodes.ts:494–502 明列 observedUnknown，只能确认该次该档没有链接。单曲显示“该档暂不可用”，大面积失败先对照账号、曲目、出口与返回层级，再决定是否改协议。|

## 二、成本估计核对

按一人、已有 Android 经验、从原型到可恢复的自用闭环估算。行数来自本地快照，含注释和测试，只用于辨别模块边界。下表各项有重叠，不能相加。

|原估与判断|规模、遗漏及建议预算|
|---|---|
|D 总计 4–6 周，解密增量 250–350 行、3–5 天（L14、30、148、326），**低估**|R/qmapi/qmc.rs 仅 86 行，实际调用外部库，Y/crates/yaqmc-provider-qqmusic/Cargo.toml:15 锁定 qm-api-rs。A/media/NativeAudioDataSource.kt 仅桥接已有 Core 也有 121 行，Y/crates/yaqmc-core/src/streaming.rs 有 1,249 行，涉及取消、Range、定位和缓存。不能从适配器长度推导完整重写。3–5 天只够限定原型，建议在 A 上额外预留 3–6 人周做授权样本、播放衔接、异常恢复与设备回归，拿不到样本时工期仍未定。|
|B 2–3 周，近零后端开发且拉取更新即可（L14–23），**原型可信，长期低估**|N/services/auth/mqtt.ts 466 行、fileAuthSessionRepository.ts 98 行、sessionCrypto.ts 126 行，上游能省实现工作。部署另需鉴权、TLS、设备卷、密钥轮换、备份恢复、脱敏、版本回滚及客户端契约测试，Python 还缺上述库内加密。建议首次上线另留 3–5 人日，每月半至一天常规维护，突发协议变更另算。按 L13 手机直取 CDN，VPS 不计整曲流量。qq-music-api-yakult/README.md:85 只记录 Serverless 差异，不能推出韩国延迟增加 120–250 ms，须分别量首包和起播 p50/p95。|
|登录与刷新 4–5 天（L70），**全范围低估**|P/modules/login.py 737 行，A/OAuthActivity.kt 643 行，另有 W/data/SessionVault.kt 的并发与失败处理。单通道冒烟可接受，QQ、微信、音乐 App 扫码、短信、导入再加切号与刷新回归建议 2–3 人周，先验一主一备。|
|逐字歌词 3–4 天（L80），**解析原型可信，完整交互低估**|W/lyrics/QqQrcDecoder.kt 181 行，含解压上限，A/nativeui/NativeLyrics.kt:269–293 另做词段和进度渲染。L177、187 还承诺三层文字、拖动回弹与换行扫色，建议另留 3–5 人日测长句、校时、缺词与切歌。|

## 三、音质证据诚实度

L109–116 混用了格式映射、取到字节、样本解码和会员整曲实播。建议每档分列这四级，实播验收至少记录目标账号权益、实际返回格式、越过试听点、随机定位与自然结束。当前没有充分证据把所列项目逐一标为 K80 整曲已跑通。

|档位|能确认的边界和判定|
|---|---|
|标准 L111|mygo-music-qqmusic/README.md:64–67 有匿名真实 MP3 字节证据，未指明所有码率或播完。W/network/ApiClient.kt:212–227 有 M500 分支。标准取源有依据，五家全跑通夸大。P/modules/song.py:66–75 将 O400 对应的 96k OGG 和 96k AAC 归流畅，需与 L124 一致。|
|HQ L112、明文 SQ L113|W/network/ApiClient.kt 映射 M800/F000，N/services/auth/playbackFallback.ts:10–14 记录 CDN 总长与详情一致，qq-music-api-yakult/docs/README.md:626 明示不足以推出完整播放。MyGo README:67 仍待 VIP 验收。支持候选属实，逐项目实播未验证。|
|加密 SQ L113|Y/README.md:177–179 明确外部 QMC/MFLAC 样本解密和拖动通过，样本级证据充分。R/qmapi/vkey.rs:130–153 是取源与测试辅助函数，不能证明样本就是线上 F0M0。N/services/auth/encryptedPlayback.ts:149–153 标 audioVerified 为 false，agy 对网关边界判断正确。|
|Hi-Res L114|未验证标注诚实。W/network/ApiClient.kt:214 主动抛未兼容异常，Y/docs/zh-CN/entitlement.md 只给 RS01 明文候选。另称“部分曲目走加密”缺该档证据，建议删去。|
|母带、全景声、杜比 L115–116|未验证标注诚实。P/modules/song.py:55–84、114–122 是普通和加密格式枚举，AI00 普通候选不能只列 EVkey。Y/README.md:177–179 明示未实现 VMP、取源待验，未证明每次失败均由 VMP 引起。|

**C 的因果链只成立一半。** L145–153 分离上游授权和本机解码是对的。若所有实现都拿不到授权源，C 不加分。若同一获准样本只有 Rust 在 ARM64 通过完整播放和定位，C 应立即升至高档首选，不能先假定 D 三天追平。若只需普通流，A 优先。若 D 也实测通过，再按维护成本选 D。自研 UI 复用 Rust 是独立折中项，仍需验证桥接、播放时钟和许可，见 A/media/CorePlayer.kt、YAQMC-Android/crates/yaqmc-android/Cargo.toml 与 THIRD_PARTY_NOTICES.md。

**缓存和试听应同步修订。** L126、132–133、178 将短文件推为无权、把密钥加密落盘推为可离线。N/protocol/playbackFiles.ts:42、65 支持 RS02 判断，短时长只能触发复核。qq-music-api-yakult/docs/README.md:637–648 限定本次获准使用且响应 no-store，QMusicWatch/README.md:29–30 讲的是登录凭据。离线许可未确认前只做密文缓存和联网复核，撤下“零流量秒播”。

## 四、UI 与主题挑刺

### 屏幕与手势

|提案锚点|可落地性及需要改的地方|
|---|---|
|登录 L49、169|通道切换和取消可落地。去掉默认局域网 HTTP 展码，30 秒无法保证只有本人看到。优先受限授权、主动保存后清理、另一屏扫码。M 即 mygo-music-qqmusic/README.md:26 明示相册识别不保证成功，走 B 时另改“账号直连”文案。|
|推荐、搜索 L170–171|推荐歌曲横翻与行左滑抢同一手势，保留分页，将下一首放更多菜单。日推按实际数量显示。搜索四栏可行，返回先收键盘，切词取消上次请求，参照 P/modules/search.py 的分类型结果。|
|音乐库、歌单、歌手和专辑 L172–174|共用折叠骨架可行。窄屏把批量操作收入菜单，过滤后明确播放范围。歌手只保留可播曲列，专辑网格后置。私库读取失败保留上次快照并标时间，见 N/services/auth/authenticatedReads.ts:582 的空壳问题。|
|全屏、队列、歌词 L175–177、185|封面左滑既切歌又进词，改点封面进词，横滑只切歌。共享元素用队列条目 ID，避免重复歌曲冲突，参考 A/nativeui/NativePlayback.kt:177–180。抽屉到顶才交给下拉关闭，歌词浏览时暂停跟随。大字模式按剩余高度约束封面和歌词，避免 82% 屏宽与多行控件挤压。|
|下载、设置和选择器 L123、178–179|分区清楚，但“点选即持久化”与单曲临时选择冲突。选择器标题显示当前作用域，只有默认设置写 DataStore。未验证离线授权时显示缓存状态，见第三节。|

### 动效与帧率

- L185–189 的共享封面和标题、活动行局部合成、折叠头图、拖动行抬升均可原型化。补齐手势中断与换曲时的图像交接，折叠时同步列表占位和点击区域，逐字扫色按排版行分段。A/nativeui/NativeAmllLyrics.kt:96 有帧回调，不能据此保证 120 fps。
- L193–199、235、276、328 已给静态预模糊和渐变替代，方向成立，耗时账未成立。按其 1440×3200、RGBA8 假设，单层约 17.6 MiB，120 Hz 每帧整层读写各一次约 4.42 GB/s 原始数据量，实际受缓存、压缩和合成影响。离屏缓冲可复用，不能断言每帧新分配。单次绘制仍覆盖约 5.53 亿像素/秒。W/ui/ArtworkAccent.kt:24–31、54–62 仅证明 64 px 采样与 HSV 取色，未证明三色 HCT 小于 2 ms、着色器小于 0.3 ms 或比模糊快十倍。
- A/nativeui/NativePlayerScreen.kt:46–68 请求并恢复显示模式，注释还提示面板刷新与应用帧率可能不同。建议发布构建在 K80 的 60/120 Hz 分别测 16.67/8.33 ms 预算，重复切歌、歌词滚动、主题切换各 30 次，对比静态图、渐变和 AGSL 的超时帧比例、GPU 帧时与温升。超预算先停背景流动，再退静态图。L221 根层颜色插值与 L234 延迟读取有冲突，改为根层一次切换稳定 token，局部绘制层读取动画进度。

### 主题系统与曳尔沐

**必填颜色齐全，可读性护栏未闭环。** L209–229、249–259 两套均有背景、表面、主色、强调色和歌词高亮，银发、蓝紫瞳、发夹与蝴蝶结角色明确。限制用户只改种子色、透明度和少量排版参数值得保留。仍应规定独立页面背景优先于全局封面跟随，最终对比校正优先于两者，并给 L215–219 所列 Scrim、圆角、动效和投影指定继承默认值。

按 A/nativeui/NativeAppearanceModels.kt:39–53 的相对亮度公式，将 L249–258 的前景按 alpha 在 sRGB 通道与基底混合、四舍五入再算对比度。以下是静态基底复算，实际图片和渐变需另测最差区域。

|组合|深色|浅色|判断|
|---|---|---|---|
|primary 对 bgBase|7.63∶1|7.61∶1|蓝系主色成立|
|onPrimary 对 primary|7.67∶1|7.76∶1|满足自定 4.5，但 L253 所称超过 8 不成立|
|非当前歌词对基底|38% 后 #434C5F，2.15∶1|42% 后 #B2BAC9，1.83∶1|两套都低于 L229 的 4.5。提高不透明度，用字重和尺度区分焦点|
|浅色粉点缀|—|对基底 3.51∶1，对实色容器 #EBF1F9 为 3.29∶1|L254 的 3.5 不适用于全部表面。歌词粉色保持装饰光晕，字形保留深蓝|

**装饰约束基本通过。** L263–282 覆盖登录、空状态、加载、播放角落、关于和预览，全局可关、角落默认关、歌词禁用。补上键盘弹出或顶栏无空位就卸载。L281 枚举缺冷启动加载槽，L282 占位未含 playerCorner，建议补可空槽并限制 assetRef 为内置资源。384²×4 恰为 576 KiB，静态纹理不主动逐帧刷新，但合成仍有代价。30 fps、60 KB 可作 Lottie 预算，不能把单帧小于 0.1 ms 当实测，关闭动效时回静帧。

## 五、分歧与让步

1. **不同意 L23 用代理绕开韩国地区限制。** 这与 BRIEF_CODEX.md 的地区边界冲突。N 的上级 README.md:85 也未确认原因。保留 B 的正常出口对照，明确地区拒绝就停止对应请求，不能用替换出口规避。
2. **不同意 L148、326 以三百行估算提前淘汰 C。** R/qmapi/qmc.rs 依赖外部库，Y/README.md:177–179 的样本验收有复用价值。先比较同曲授权播放、定位和后台恢复，按第三节条件调整权重。
3. **不同意 L96 首版同时开放红心与自建歌单加歌。** L319 只验红心，N/services/user/playlistTracks.ts:23–48 的单页回读不足以覆盖大歌单。两项分开验收，结果不明禁止自动重写。
4. **愿意让步，汇总采用独立搜索 Tab，并让播放与歌词共享一层封面背景。** 我原稿第四节采用双入口。agy L163、171 的搜索常驻入口使用户从任意一级页一次到达四类检索，L177、186 的背景复用也能减少页面切换时重复取色。接受这两点，条件是迷你条与底栏共用安全区，保留手动锁色和低性能静态降级。
