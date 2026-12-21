# 互评报告：agy 评 Codex 提案

> 评审对象：`/root/orca/workspaces/discuss-repo/qqmusic-codex/PROPOSAL.md`
> 核查基准：`/opt/orca-trial/qqmusic-discuss/refs/`（全只读核验）及评审规格 `qqmusic_REVIEW_AGY.md`

---

## 一、引用属实性抽查

本次共抽查 Codex 提案中 6 处关键代码/文档引用，直接对照 `refs/` 原文核验如下：

| 序号 | Codex 原文主张与引用锚点 | 实读 `refs/` 核验结果 | 判定 |
| :--- | :--- | :--- | :--- |
| **1** | `YAQMC-Android/THIRD_PARTY_NOTICES.md` 另列 AMLL 的 AGPL 许可 | 实查 `YAQMC-Android/THIRD_PARTY_NOTICES.md:24-28`：明确记录原生歌词依赖 `amll-android` 使用 `AGPL-3.0-only`，且 APK 内保留 `amll-AGPL-3.0.txt`，分发者须履行 GPLv3/AGPLv3 义务 | **属实**（且是高价值发现，精准补出了路线 C 除 GPL-3.0 外的叠加许可约束） |
| **2** | `R/qmc.rs` 注释指向的 `Y/docs/release/provider-readiness.md` 在本快照未找到 | 实查 `YAQMC/crates/yaqmc-provider-qqmusic/src/qmc.rs:3-4` 确有该路径注释，`ls /opt/orca-trial/qqmusic-discuss/refs/YAQMC/docs/release/provider-readiness.md` 返回不存在 | **属实**（严谨的文档断链核查） |
| **3** | `N/src/services/recommend/dailySongs.ts` 注释记录 QQ、微信账号实测目录 202；`N/src/services/runtimeCapabilities.ts` 明列 `reportPlayback` 为 `false`；`authenticatedReads.ts` 处理不公开 `dirShow=2` | 实查 `dailySongs.ts:9-11` 确有「2026-10 实测每日 30 首是系统目录 202，按歌单 id 读部分账号只回几首」；`runtimeCapabilities.ts:109` 为 `playbackReports: { reportPlayback: false }`；`authenticatedReads.ts:582` 确为 `dirShow: 2` 处理注释 | **属实** |
| **4** | `P/modules/songlist.py` 有 `like_song`、`unlike_song`、`reorder_songs`；`P/modules/user.py` 有 `fav_songlist`、`unfav_songlist` | 实查 `QQMusicApi/qqmusic_api/modules/songlist.py:194,235,255` 及 `user.py:335,354`，上述异步方法全部存在 | **属实** |
| **5** | 动效表称参考 `A端/nativeui/NativeLyrics.kt`，缓存 `TextLayoutResult`，按行和词边界 `clipRect` 绘第二遍高亮 | 实查 `YAQMC-Android/.../NativeLyrics.kt:268-309`：确实缓存 `TextLayoutResult` 并按词边界矩形叠加线性渐变重绘，但实际调用的是 `clipPath(Path().apply { addRect(rect) })`（且主列表还路由到 `AmllLyricList`），而非 `clipRect` API | **基本属实（API 名称轻微偏差）** |
| **6** | 第二节排除项称「DSP、分类探索、已购及数字专辑业务无本次核实的接口证据，主动不做」 | 实查 `qq-music-api-yakult/src/services/recommend/allCategories.ts`（`get-all-playlist-categories` 完整分类字典）与 `sortedCategoryPlaylists.ts`（按分类拉歌单）明确提供了「分类探索」接口证据，并非「无接口证据」 | **对不上（漏查）** |

**小结**：Codex 的整体引用准确度极高（抽查 6 项中 4 项完全属实、1 项轻微 API 偏差、1 项在排除项中漏查了 `yakult` 的分类探索接口），没有凭空编造接口的现象。

---

## 二、成本估计核对

抽查 Codex 提案中 4 项核心成本判断，对照参考仓代码规模与工程复杂度核验如下：

| 序号 | Codex 成本判断 | 对照参考仓代码核验 | 判定 |
| :--- | :--- | :--- | :--- |
| **1** | **路线 D（纯 Kotlin + Media3 + 自研解密层）：估 `8–14 周以上`**（在路线 A 的 `4–7 周` 之上额外增加 `4–7 周`） | 实查 `YAQMC/crates/yaqmc-provider-qqmusic/src/qmapi/qmc.rs`（86 行）与 `qmc.rs`（81 行），生产 QMC2 解密本质仅为 `ekey_decrypt`（TEA）+ 偏移寻址的 `Qmc2Map` / `Qmc2Rc4` 异或流；在 Android 侧，Media3 本身已内置 HTTP Range、断点续传、缓冲与 `CacheDataSource`，无需重造 `yaqmc-core/src/streaming.rs`（1249 行跨平台自研流引擎）。将其封装为 Media3 `BaseDataSource` 约 300–400 行 Kotlin + 单元测试，合理增量仅 **1.5–3 周** | **高估**（误把桌面 Rust 自研流引擎的工程量叠加到了 Media3 之上） |
| **2** | **登录主选（内嵌 OAuth + 扫码兜底 + Keystore + 刷新）：单项标「大（6–10 人日）」，纳入路线 A 总体 `4–7 周`** | 对照 `YAQMC-Android/.../OAuthActivity.kt`（643 行，含白名单、外跳、清理）、`QQMusicApi/modules/login.py`（737 行，含三通道扫码/MQTT/刷新）与 `QMusicWatch/data/SessionVault.kt`（105 行），单人打通 OAuth 同机回跳、MQTT/轮询兜底、Keystore AAD 加密与并发刷新单飞锁，6–10 人日非常写实 | **可信** |
| **3** | **路线 B（韩国自托管网关）：估 `2–4 周` 接入与运维 + 每月 `0.5–1 天` 补丁演练** | `qq-music-api-yakult`（含 `Dockerfile`、`src/services/auth/sessionCrypto.ts`）与 `QQMusicApi/web`（含 `docker-compose.example.yml`）均已可开箱容器化运行，纯部署+反代+App REST 对接实际 **1–2 周** 即可跑通；但 Codex 正确算出了全量代理流量账（320k 每日 2h 约 8.64 GB/月）并把月度维护量化为半至一天 | **首期略高估，长期运维与风险核算可信** |
| **4** | **路线 C（Fork `YAQMC-Android`）：估 `2–4 周` 打通 + `3–5 周` 裁剪与重做交互（合计 `5–9 周`）** | 实查 `YAQMC-Android/apps/android/nativeApp/src/main/java/org/yaqmc/android/nativeui/` 下超 40 个强耦合桌面概念的 Kotlin 文件，加上 `crates/yaqmc-android` JNI 桥接与锁定 Core 版本升级冲突，改造 UI 与剥离不需要模块的工期确实不低于 5 周 | **可信** |

---

## 三、音质证据诚实度与路线 C 触发条件

### 3.1 证据拆解严谨度：**高（值得称赞）**
- Codex 将「拿到播放地址（`purl`/`ekey`）」、「本地解码成功」、「在 K80 上完整实播（超过 30s 且 seek/播完正常）」严格拆成三层，并直接引用 `qq-music-api-yakult/src/services/auth/playbackFallback.ts` 与 `docs/README.md` 指出「CDN 长度匹配不等于播完」，同时核实了 `QMusicWatch/.../ApiClient.kt:214` 对 Hi-Res 直接抛未兼容异常、`YAQMC` 桌面验收不能替代 ARM64 Android 验收。
- 在离线下载与 `ekey` 边界上，Codex 明确指出「流播权不等于下载权、没有可持续离线授权就标需联网验证、`ekey` 仅驻内存」，比盲目承诺「加密文件永久离线可播」严谨得多。

### 3.2 路线 C 触发条件评审：**可执行，但时机偏晚且二元对立**
- **偏晚问题**：Codex 提出先做路线 A 的本地骨架，直到验证实验 4 证明高档音质仅 C 在 ARM64 可完整解码才切路线 C。这意味着一旦触发切换，前期按路线 A 写好的本地登录、目录、播放状态机将面临推翻或大面积重写。实际上，**「我的账号常听曲目到底下发 `F000` 明文还是 `F0M0`/`AIM0` 密文」完全可以在 Day 1 用 1 天时间通过最小脚本/原型测出**，应把音质取源摸底提前到正式建工程之前，而不是等路线 A 写完再切换。
- **漏掉中间态**：Codex 把「需要 Rust 解密」直接等同于「Fork 整个 `YAQMC-Android`（路线 C）」，忽略了「**自研 Compose UI + 仅通过 FFI 引入 `qm-api-rs` 协议/解密层**」的折中路线（若真需要 Rust 生态跟进，只需接它的底层库，不必连带背负 `YAQMC-Android` 的 UI 与 `amll-android` AGPL 债）。

---

## 四、UI 与主题挑刺

### 4.1 「贴近官方习惯」是否做到「好看优美第一」？
- **结论：有审美克制，但整体偏保守，离「好看优美第一」差一口气。**
- 优点：Codex 提出的「暖白纸色 `#F8F6F1` + 墨黑 `#202522` + 松石 `#11695F` + 杏色日期印记 + 不给每行套卡片」是一套干净克制的编辑风（Editorial Minimalism），明确避开了官方 QQ 音乐的杂乱广告与高饱和绿白割裂感。
- 硬伤挑刺：
  1. **视觉张力偏保守**：全屏播放页与首页把封面主色氛围压得过于克制（仅右上/左下低饱和微光 + 4% 极慢移动），缺少音乐播放器「每首歌都是一座专属视觉舞台」的沉浸感染力。
  2. **底栏双 Tab 牺牲了单手高频搜歌体验**：把底栏缩成仅「推荐 / 我的」，而把搜索塞进顶栏和库页右上角；在 6.67 寸的 REDMI K80 上，单手拇指够顶部搜索框极不顺手。

### 4.2 动效清单核查
- **完整度**：逐项给出了 6 类动效的触发场景、具体时长与曲线（E = `cubic-bezier(0.2,0,0,1)`，X = `(0.4,0,1,1)`，弹簧阻尼 0.9 / 刚度 420）、Compose 实现路径（`SharedTransitionLayout`、`drawWithCache`、`TextLayoutResult` 局部裁剪、`nestedScroll`、`ModalBottomSheet`）以及 K80 60/120Hz 帧预算（16.7 / 8.3ms）与拒绝整屏实时模糊的替代降级链，**完成度很高**。
- **技术挑刺（2 处遗漏）**：
  1. **未处理 K80/HyperOS 自适应刷新率降频问题**：实读 `YAQMC-Android/.../NativePlayerScreen.kt:46-66` 可知，部分国产 ROM 自适应刷新率会在歌词滚动时把渲染锁定在 45/60fps，需在播放页激活时通过 `preferredDisplayModeId` 主动请求 120Hz；Codex 仅写了 120Hz 测帧，未写如何保住 120Hz。
  2. **逐字歌词未明确 `withFrameNanos` 直推时钟**：参考 `YAQMC-Android/.../NativeAmllLyrics.kt:91-97`，经 `snapshotFlow` 观察时钟会出现 1 帧跳动抖动，应明确用 `withFrameNanos` 直推渲染。

### 4.3 自定义主题地基与「曳尔沐」主题核查
- **色板对比度论证（成立且数学精准）**：经 sRGB 相对亮度公式实算核对，Codex 给出的浅底 `#F2F5FC` 对主色 `#233D78` = `9.57:1`、对粉色 `#EE96BB` = `1.98:1`、对歌词 `#5350A4` = `6.31:1`；深底 `#10182B` 对主色 `#AFC8FF` = `10.55:1`、对歌词 `#C4BCFF` = `10.09:1`、对粉色 `#FFA8CC` = `9.87:1`，浅底 `onAccent #32142B` 对 `#EE96BB` = `7.65:1`。**「深蓝做主色、蓝紫专留歌词焦点、浅底粉色仅作点缀且心形加主色轮廓」的论证完全成立**。
- **深浅两套 token 完整性**：覆盖背景、表面、描边、正文、主色、强调色、歌词高亮/底色、错误与焦点共 14 个语义 token，**完整无缺项**。
- **装饰落点与可关约束**：6 个位置逐一评了适合度与显隐时机，落实了「全局开关优先、播放页角落默认关、切歌词完全卸载、不接收点击、读屏忽略」等硬约束，并分别核算了静态（3 张 384px WebP，105–270 KiB）与动效（128px 12 帧 12fps 眨眼，60–160 KiB）的包体与内存代价。小挑刺：12 帧位图眨眼仍多占 60–160 KiB 包体与 0.75 MiB 内存，不如直接用 Compose `graphicsLayer` 微动效驱动静态贴纸（0 KiB 增量）。
- **自定义主题难易与护栏**：清楚说明了固定信息架构使主题易于扩展，指出了封面与正文抢色、歌词失焦、状态难辨三处风险，并给出了「逐页显式背景 > 手动锁色 > 封面自动色 > 预设」的清晰优先级与只开放受控 token 的护栏。

---

## 五、分歧与让步

### 5.1 我不同意的判断（坚持立场）

1. **反对把路线 D 估成 8–14 周并在首版直接暂缓**
   - **理由与证据**：如第二节所述，`YAQMC/.../qmapi/qmc.rs` 证明 QMC2 解密仅为 86 行包装之下的 TEA + Map/RC4 偏移异或流；在 Android 侧直接复用 Media3 `BaseDataSource` + `CacheDataSource` 实现，增量仅 1.5–3 周而非 4–7 周。若实验 4 证明账号常听曲目广泛下发 `F0M0.mflac`，路线 D 既能免去路线 C 的 Rust/JNI 复杂构建与 GPL-3.0 + `amll-android` AGPL-3.0 双重传染，又能保持纯 Kotlin + Compose 极速迭代。
2. **反对底栏仅放「推荐 / 我的」而把「搜索」塞到顶栏**
   - **理由**：在 6.67 寸的 REDMI K80 上，搜索属于最高频的直达入口之一，放在底部三 Tab（推荐 / 搜索 / 我的）符合单手拇指热区，且三胶囊导航视觉同样极简，没必要为省一个 Tab 牺牲日常高频操作效率。
3. **反对全屏播放页退守为低存在感的纸面静态风**
   - **理由**：简报明确「好看优美第一，贴近官方第二」。播放页与歌词页是听歌停留时间最长的核心舞台，在 REDMI K80（骁龙 8 Gen 3）上完全可以通过 **64×64 异步 HCT 取色 + AGSL `RuntimeShader` 极简流光着色器**（< 0.3ms/帧，零整屏模糊）实现极具氛围感与辨识度的封面驱动沉浸舞台，不必因担心掉帧而过度自我阉割视觉表现力。

### 5.2 我被说服、愿意在汇总中让步的判断

1. **接受「拿到地址 / 解码成功 / 完整实播」三层拆分，以及 `ekey` 仅驻内存、不承诺永久离线解密的审慎口径**
   - **证据与反思**：我原提案在 3.3 节设计了「`ekey` 经 Keystore 二次加密落盘支持加密曲目离线下载」，但 Codex 结合 `YAQMC/docs/zh-CN/streaming.md` 与 `qq-music-api-yakult/docs/README.md` 的 `no-store` 约束指出「流播权不等于可持续离线下载权」。汇总方案应采纳 Codex 口径：首版加密流仅作受控流缓存，`ekey` 仅驻内存，未实测确认可持续离线授权前只标「缓存管理 / 需联网验证」。
2. **吸收 Codex 核实的两处硬核代码证据**：
   - `YAQMC-Android/THIRD_PARTY_NOTICES.md:24-28` 中 `amll-android` 的 **AGPL-3.0-only** 许可叠加（使「反对直接 Fork 路线 C」的论据更扎实）；
   - `qq-music-api-yakult/src/services/recommend/dailySongs.ts:9-11` 的每日 30 首系统目录 `202` 与 `authenticatedReads.ts:582` 的不公开歌单 `dirShow: 2` 实测细节（直接并入汇总协议表）。
3. **接受首版「我喜欢」先只读、验证后再开放单曲写回，以及曳尔沐主题把蓝紫瞳色专留给歌词高亮的做法**
   - 相比我原提案在首版直接开放「我喜欢 + 添加歌单」写回，Codex「首版只读云端状态、单曲写回通过独立验证后再开放」对自用账号风控更安全；同时其在曳尔沐主题中将蓝紫瞳色专留给 `lyricHighlight`（浅底 `#5350A4` 6.31:1、深底 `#C4BCFF` 10.09:1）并为浅底粉色心形加主色轮廓，可读性更稳妥，汇总时可直接合并。
