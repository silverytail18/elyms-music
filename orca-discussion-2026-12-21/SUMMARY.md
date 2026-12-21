# SUMMARY：自研 Android QQ 音乐播放器 Orca 双模型讨论汇总

> 本轮形式：同一份简报（含两条追加：自定义主题地基、曳尔沐示范主题）分别派给 Codex（gpt-6.3-astra，medium）与 agy（gemini-4-neon-medium），独立提案、互不可见，随后交叉互评，协调者汇总。两家均实读六个参考仓并引用到文件级；全程只讨论、未写播放器代码、未做真实账号登录。原始产物：proposal-codex.md、proposal-agy.md、review-by-codex.md、review-by-agy.md。

## 0. 一句话结论

两家在「证据分层」上高度一致（拿到地址 ≠ 解码成功 ≠ K80 完整实播，本轮没有任何一档音质有真机实播证据），在架构上分歧明确：**Codex 主张先验证路线 A（本地 Kotlin 直连）+ OAuth 登录，B 网关备选，C 由音质验证触发；agy 主张路线 D（纯 Kotlin + Media3 + 自研轻量解密层）并预留网关抽象**。互评后双方各有让步，真正的分水岭收敛为一个可先行测出的事实问题：**用户常听曲目到底下发 F000 明文还是 F0M0/AIM0 密文**。

## 1. 架构与登录对比（互评修正后）

| 路线 | Codex 估算 | agy 估算 | 互评后的修正 |
|---|---|---|---|
| A 本地 Kotlin 直连 | 4–7 周 | （作为 D 的基础） | 登录单项两家都认 2–3 人周才稳（OAuthActivity.kt 643 行、login.py 737 行的规模为据） |
| B 服务器网关 | 2–4 周 + 每月 0.5–1 天运维 | 2–3 周、后端近零开发 | 原型可信、长期被低估：部署另需鉴权/TLS/密钥轮换/备份/回滚约 3–5 人日。**硬伤：L-1124 Python 网关把凭据 JSON 明文写入 SQLite（credential_store.py），Node 版 yakult 才有 sealJson 加密且依赖配置**。全量代理流量账：320k 每天 2h ≈ 8.64 GB/月（Codex 算，agy 核可信） |
| C fork YAQMC-Android | 打通 2–4 周 + 裁剪重做 3–5 周 | 首版 1–2 周 → 魔改 3–5 周 | 许可比预想更重：GPL-3.0 之外还有 amll-android 的 **AGPL-3.0-only** 叠加（agy 互评核实属实）。Rust 是唯一播放时钟，Media3 只做系统投影 |
| D 纯 Kotlin + Media3 + 自研解密 | 8–14 周以上（在 A 上加 4–7 周） | 总计 4–6 周，解密增量 250–350 行 / 3–5 天 | **本轮最大分歧**。agy 互评：QMC2 本质是 ekey_decrypt(TEA) + Qmc2Map/Qmc2Rc4 偏移流，qmapi/qmc.rs 仅 86 行，Media3 已内置 Range/缓存，增量应为 1.5–3 周，Codex 把桌面自研流引擎（streaming.rs 1249 行）的量重复算了。Codex 互评反驳：适配器薄不等于完整链路薄——取消/Range/定位/缓存/异常恢复与授权样本回归才是成本，建议在 A 上预留 3–6 人周且拿不到样本时工期未定。两说并存，靠验证实验裁决 |
| 折中（agy 互评提出） | — | 自研 Compose UI + 仅 FFI 引入 qm-api-rs 解密层 | 不必连带背 YAQMC-Android 的 UI 与 AGPL 债；Codex 认为可作独立折中项，但桥接/播放时钟/许可仍需验证 |

登录共识：主选内嵌 OAuth（专用 WebView、白名单、禁自绘密码框），兜底扫码（QQ 音乐 App 扫码优先；同机相册识别不保证，M/mygo README 明示），短信验证码第三，Cookie/musickey 导入只作自用诊断且默认隐藏。凭据存法共识：Android Keystore 不可导出 AES + AES-GCM、按账号代次隔离、刷新单飞与原子轮换（QMusicWatch SessionVault.kt 为参考）。QMusicWatch 的扫码登录服务端未开源，两家一致认定不能靠它闭环。Codex 互评另纠正 agy 两处：agy 曾提「用代理绕开韩国地区限制」与钉死前提冲突，已驳回；OAuth「完美一键回跳」属夸大，应写「优先尝试、失败转扫码」。

## 2. 功能可行性对照表（必做范围，互评后）

| 功能 | 接口证据 | 结论 |
|---|---|---|
| 每日推荐 | yakult dailySongs.ts 注释记录 QQ/微信账号实测：每日 30 首是系统目录 202；L-1124 recommend.py 是首页流/雷达，不可混用 | 可做，按账号+日期隔离，失败不许拿普通推荐冒充日推 |
| 推荐歌单/推荐歌曲 | L-1124 recommend.py get_home_feed/get_guess_recommend；yakult feed.ts | 可做 |
| 搜索（四类+建议+历史） | L-1124 search.py SearchType/search_by_type/complete；历史本地 Room | 可做；切词取消旧请求 |
| 我的歌单/我喜欢/私单详情 | L-1124 user.py、songlist.py；yakult authenticatedReads.ts 对不公开 dirShow=2 的处理 | 可做；未授权空壳不得覆盖本地缓存 |
| 歌手/专辑落地页 | L-1124 singer.py、album.py | 可做（只看和播） |
| 逐字歌词 | L-1124 lyric.py qrc=True；QMusicWatch QqQrcDecoder.kt（181 行含解压上限）；YAQMC-Android NativeLyrics.kt | 可做；解析原型 3–4 天，完整交互（长句/校时/切歌）另留 3–5 人日 |
| 后台/系统媒体控制 | QMusicWatch PlaybackService.kt（ExoPlayer）；YAQMC-Android 是 Rust CorePlayer，**不是 ExoPlayer**（Codex 互评纠正 agy） | 可做，路线不同实现不同 |
| 收藏/歌单写回 | L-1124 songlist.py like_song/unlike_song/add_songs 等、user.py fav_songlist；yakult songLike.ts 有回读 | **首版只读**（agy 已让步接受 Codex 口径）；验证后先开放单曲心形（回读校验），整单收藏与加歌后置，大歌单回读仅核首 100 首、结果不明禁止自动重写 |
| 播放记录上报 | YAQMC play_report.rs 有时长上报代码；yakult runtimeCapabilities.ts 明列 reportPlayback=false | 默认只做本地历史；官方是否入账未验证，单独同意后再议 |
| 明确不做 | 榜单/评论/MV/电台接口存在但主动不做；分类探索其实有接口（yakult allCategories.ts，agy 互评纠正 Codex 的「无接口证据」措辞）仍按用户口径不做 | 按简报执行 |

## 3. 音质档位与自适应矩阵

证据分三层：拿到地址 / 本地解码 / K80 完整实播。本轮**第三层全部未验证**。

| 档位 | 下发候选 | 证据边界（互评后） |
|---|---|---|
| 标准 | M500 MP3 128k 普通直链（另有 96k OGG/AAC 候选） | QMusicWatch ApiClient.kt 有 M500 分支；MyGo 有匿名真实 MP3 字节证据；逐项目实播未验证 |
| HQ 320k | M800 MP3 普通直链 | ApiClient.kt 映射明确；yakult 记录过 CDN 总长与详情一致，但其文档明示不等于播完 |
| SQ 无损 | F000 FLAC 明文 / F0M0.mflac 授权密文 | 明文有代码支持；加密样本级解密+拖动在 YAQMC 桌面有外部样本证据（README），线上 F0M0 逐曲实播未验证；yakult 加密接口只取源不解码（audioVerified=false） |
| Hi-Res | RS01 FLAC 明文候选 | 未验证：QMusicWatch 对该档直接抛未兼容异常；不能仅靠 size_hires 判定；CDN 仍可能拒绝 |
| 臻品母带 | AI00.flac / AIM0.mflac | 未验证：YAQMC 臻品路径优先 AIM0，但 CHANGELOG 明示线上臻品待证、未实现 VMP 签名 |
| 臻品全景声/杜比/DTS 等 | Q0M0/Q0M1.mflac、Q0M3.mgg、D0M4.mmp4 等枚举 | 仅格式枚举，品牌映射/实际下发/多声道输出均未验证，不许由 mflac 推断支持 |

自适应策略（两家共识部分）：Wi-Fi 默认 SQ、移动默认 HQ、节流标准；单曲临时切档绑定队列条目、下一首恢复默认；降档顺序 臻品子档 → Hi-Res → SQ → HQ → 标准，明确无权/资源为零才过滤，地区或整曲版权拒绝即停不降档冒充；切档保存位置 seek 续接（目标偏差 ≤200ms，失败保留旧流）。试听识别：服务端 preview/RS02/try_begin/try_end 优先，**错误码 104003 只能说明该次该档没拿到链接，不能判无权益或签名过期**（Codex 互评纠正 agy）；短文件只触发复核，无完整授权时明示「仅试听」且不缓存为完整下载。缓存：在线与下载档位分开存偏好；**流播权 ≠ 离线下载权**（agy 已让步接受 Codex 口径）——ekey 仅驻内存，加密内容只做密文流缓存并标「需联网验证」，不承诺永久离线；普通缓存按账号/曲目/版本/实际档分键，自动缓存上限建议 2 GiB。

因果链（汇总口径）：若摸底证明常听曲目普通流（F000/HQ）可稳定完整播 → A/D 之争只剩解密增量成本；若高档只下发密文且同曲同账号只有 Rust 在 ARM64 完整播 → C（或 FFI 折中）权重立即升为首选；若服务端根本不下发授权源 → 四条路线都无解，保留低档。

## 4. 两套 UI 方案对比

| 维度 | Codex「贴近官方习惯」 | agy「封面驱动沉浸式现代风」 |
|---|---|---|
| 视觉主张 | 暖白纸色 #F8F6F1 + 墨黑 + 松石 #11695F + 杏色印记，编辑式极简，不给每行套卡片 | 封面主色驱动全页氛围，64×64 异步取色 + AGSL 流光着色器，播放页是「每首歌一座舞台」 |
| 导航 | 底栏 2 Tab（推荐/我的），搜索在顶栏与库页 | 独立搜索 Tab（底部三 Tab），播放与歌词共享一层封面背景 |
| 动效 | 6 类动效逐项给时长/曲线（Emphasized cubic-bezier(0.2,0,0,1) 等）、弹簧参数、Compose 路径（SharedTransitionLayout、drawWithCache、TextLayoutResult 局部裁剪），拒绝整屏实时模糊并给降级链 | 共享封面/标题过渡、活动行局部合成、头图折叠、拖动抬升；静态预模糊与渐变替代整屏模糊 |
| 主题扩展性 | 固定信息架构使主题易扩展；14 个语义 token 完整；优先级链「逐页显式背景 > 手动锁色 > 封面自动色 > 预设」；只开放受控 token 防破坏 | 以种子色驱动全套配色，主题即一组 token JSON；护栏：限制用户只改种子色/透明度/少量排版参数，最终对比校正优先于封面跟随与页面背景 |
| 互评挑刺 | agy 评：审美克制但偏保守，播放页氛围被压得太弱；底栏 2 Tab 把高频搜索放顶栏，K80 单手够不着；漏了 HyperOS 自适应刷新率锁帧（需 preferredDisplayModeId 主动请求 120Hz）与 withFrameNanos 直推歌词时钟。**Codex 已让步：汇总采用独立搜索 Tab + 播放/歌词共享封面背景** | Codex 评：整屏取色/流动的耗时账未成立（按其假设单层 1440×3200 RGBA8 约 17.6MiB、120Hz 整层读写约 4.42GB/s），须在 K80 以 60/120Hz 各 30 次切歌实测超时帧比例/GPU 帧时/温升，超预算先停背景流动再退静态图；推荐横翻与左滑手势冲突、封面左滑切歌与进歌词冲突，均已给改法 |

### 曳尔沐主题（首批预设的示范/招牌主题）

视觉锚点：[assets/elyms-theme-reference.webp](assets/elyms-theme-reference.webp)（曳尔沐 Q 版贴纸风：银白长发、蓝紫瞳、粉色爱心发夹、白衣 + 深蓝蝴蝶结 + 工牌）。

两家独立给出的色板结论惊人一致，且 agy 互评用相对亮度公式实算复核了 Codex 的数：**深蓝做主色、蓝紫专留歌词高亮、粉色只作点缀**。Codex 版：浅底 #F2F5FC 对主色 #233D78 为 9.57:1、对歌词 #5350A4 为 6.31:1、对粉 #EE96BB 仅 1.98:1（所以粉不承载文字，心形加主色轮廓）；深底 #10182B 对主色 #AFC8FF 10.55:1、对歌词 #C4BCFF 10.09:1。agy 版两套 token 同样齐全（背景/表面/主色/强调/歌词高亮），但 Codex 互评指出其非当前歌词按 38%/42% 透明度合成后对比度只有 2.15:1 / 1.83:1，低于它自定的 4.5 目标，需提高不透明度、用字重和尺度区分焦点——汇总采纳此修正。
装饰落点两家共识：登录页、空状态、加载、关于页、主题预览适合；播放页角落默认关、歌词页禁用；全局可关、不接收点击、读屏忽略。代价：静态 3 张 384px WebP 约 105–270 KiB（agy 核算 384²×4 = 576 KiB/张纹理）；动效方案 agy 给 128px 12 帧 12fps 眨眼 60–160 KiB，agy 互评反提：不如用 Compose graphicsLayer 微动效驱动静态贴纸（0 KiB 增量）。装饰位（decoration slot）进主题文件格式、assetRef 限内置资源、槽位可空——两家一致要求首版预留。

## 5. 风险共识

协议签名变更（靠脱敏契约样本 + 单点签名模块应对）、登录风控（挑战/频控即停自动重试，20279 风险有记录）、凭据泄露（Keystore + 日志禁记请求体；网关路线另加服务端静态加密——Python 网关明文 SQLite 是反例）、许可证（路线 C 是 GPL-3.0 + AGPL 叠加；A/D 独立实现也要留来源记录，改写语言不消除复制义务）、单人维护可持续性（B 的月度运维、C 的 Core 升级联测都要计入）。
