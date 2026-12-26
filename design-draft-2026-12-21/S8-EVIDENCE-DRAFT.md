# S8 证据包（草稿）— E8 设计实现阶段（柔光留声册 / 溯星澜 / 自定义背景）

> 签收门 S8。本包已验层级 = **CI / 合成层**：全量单测 + assembleDebug + 工作流断言。真机 / 真实账号项仍归银拾统一验（OPEN-ISSUES 第 1/3/4/5/22/23/26/27/37 项），不因本包视为已验。
> 设计依据：`DESIGN-SPEC-agy.md`（柔光留声册 v2）+ `THEME-AGY-SPEC.md`（溯星澜 v4，含 §5 取景硬约束与 §7 自定义背景）。分支 `impl/e8-design`（自 E7 tip `e411709` 拉出）；**未动 main、未合 E7、未打 tag、未发 Release**。

## 一、阶段结论

- U1–U5 全部实现 + CI + 复核闭环，复核全程 **0 阻断**。分工演变：U1/U2A 为 Codex 实现 + agy 异人复核；2026-12-26 银拾两度改令后，自 U2B 起为 agy（gemini-4-neon-high）实现 + **曳尔沐本人复核**（U2B 由 agy 实现前已由 Codex 完成提交、仍按曳尔沐复核闭环）；U5 返工首次按银拾额度政策改派 Codex。
- 冻结层纪律：U1–U5 全部 diff 均限 app/ui/data（主题与背景存储）/docs，E2–E7 冻结 Port 契约、ThemeConfigStore 持久格式与依赖锁零触碰（每单复核亲验）。
- U6 收尾：全量回归四工作流（Android verify / candidate / sign / Native Bridge）于本阶段 tip 全绿；版本续进 **0.2.0 / code 2**；正式签名 APK 经工作流 sign 作业产出并下载到本机，待曳尔沐在对话中交付（详见第三节）。

## 二、各单证据

### U1 设计地基（Folio 令牌 + 主题系统骨架）
- 实现：Codex `00e3c45`，拣入合并 `594f3cf`。Folio 令牌（ElymsColors/Typography/刻度/Motion）、Material 桥接、ThemeConfig 模型与端口落 `:domain`、ThemeConfigStore 文件式原子持久化落 `:data`、主题管理四屏落 `:ui` theming、宿主接线；新增 13 项单测，未改既有断言与依赖锁。
- CI：run **51928741203** success（verify）。
- 复核：R-U1（agy）通过 0 阻断——令牌逐值、动效令牌、§6.2 存储逐键、主题管理信息架构七维全过；非阻断建议 3 条已转后续单观察。

### U2A 悬浮双岛壳 + 悬浮迷你条 + 我的页
- 实现：Codex `8960e6d` → 合并 `3458f02`（11 文件）；次级页转场框架一并落地。
- CI：run **51933280136** success。
- 复核：R-U2A（agy）通过 0 阻断、4 非阻断——队列图标统一与曜墨圆盘共用组件转 U3、导航未选色转 U2B、PlayerHost 与双岛下沉容器解耦（重要架构提醒）转 U3，均已在 U3 落地。

### U2B 五页换肤（推荐 / 搜索 / 历史 / 设置 / 队列）
- 实现：Codex `3fa77cf` → 合并 `1a445de`（18 文件），共享 `ui/shell/FolioPage.kt`。
- CI：run **51935600652** success。
- 复核：曳尔沐本人通过 0 阻断。亲验：diff 全在 ui/app/docs、冻结层零触碰；队列交互符号新旧计数全等（拖拽 2=2、SwipeToDismiss 6=6、onRequestRemove 5=5、onUndoRemove 3=3）；设置页冻结六参签名不变。裁决 2 件：①历史日期分组由状态层移呈现层——行为等价，接受（观察项）；②新增 `shimmer` 令牌（0xFFF7F4EE，§4 骨架微光）——批准，令牌表以此为准。

### U3 播放页 + 歌词同台视景
- 实现：agy `400d4b1` + `9fb5ae7`（21 文件 +4247/−1540），合并 `ca10b9c`；LyricsTheme.kt 删除且主源码零残留。宿主解耦（单一根 SharedTransitionLayout、PlayerUiController 提升至 MainActivity MusicHost）、InkPlayOrb 共用组件、队列图标统一（描边圆点 (19,17) r=2）、队列抽屉统一（fillMaxHeight 0.70f）、歌词舞台（GPU scale 0.82、2800 ms 呼吸、8% 扫光）。
- CI 链：51945873207 failure（AnimatedVisibility 接收者冲突）→ fix1 `3d15414` → 51947065207 failure（测试类型错误）→ fix2 `789a8f6` → run **51948341324 success**。
- 复核：曳尔沐本人通过 0 阻断。亲验 clearQueue 源码（先结算 pendingRemoval/拖拽态、再 QueuePort.remove 非当前在先当前在后）与 LyricsTimelineTest 等价迁移（次要/主文本与圆盘仍断言 ≥4.5:1、活动行扫光按大字 ≥3.0:1 显式断言）。裁决 4 件全接受：①下拉收起以 Animatable+VelocityTracker+NestedScrollConnection 替代实验性 AnchoredDraggable（阈值逐值对齐 §5.2/§6.6）；②清空借 QueuePort.remove；③空队列「载入精选队列」为宿主导航回调；④AccentEmber 对 canvas 4.48:1 按 22sp 半粗大字口径接受（观察项）。

### U4 溯星澜主题包
- 实现：agy `5a8b81f`（资产/双变体令牌/场景取景/自适应层）+ `fd804bb`（Q 版动态/五特效/母题/启动层/测试/文档），韩国机合并 `8bbbbf6`；diff 34 文件 +5261/−478，全在 app/ui/docs。
- 资产：`river_portrait.webp` 257,506 B（900×2000 VP8L 无损，派生自银拾定选「光河源头」）+ `river_hero.webp` 56,392 B（760×480 VP8L）；Q 版四图与 `theme-assets/elyms-chibi/` 源图 SHA-256 逐字节一致（本机复哈希核对）。
- CI 链：首轮 run 51977433894 failure（`AstralSplashOverlay.kt:214` translate 全限定调用单点编译错误）→ agy fix 编辑因 worker ask 弹窗代理不得代答、经银拾批准由曳尔沐照原样代落盘（提交 `8c26e0d`，+import drawscope.translate、改非限定调用，逐字未动）→ run **51978463884 success**。
- 复核：曳尔沐本人通过 0 阻断，裁决 6 件全接受/确认：①InkPlayOrb 私有派生色 AstralOrbHighlight/Rim——文件私有、astral 门控，接受（观察项转 OPEN-ISSUES 第 38 项）；②收藏花瓣会话级本地状态——接受；③圆盘 12 点宝石 size ≥44dp 门——与规格一致，确认；④静态 WebP + Compose 驱动 Q 版动态（§4.3 Animated WebP 建议的已裁定偏差，docs 已记录）——确认；⑤宽屏分栏仅 Astral 生效——确认；⑥U4 仅三阶优先级让位、渲染管线归 U5——确认。§5 取景硬约束（裙侧光河弧不许脱开人物单独呈现）已落成代码级裁切参数。

### U5 自定义背景（THEME §7 全量）
- 实现：agy `f276e63`（图片管线 + 护栏引擎 + 单测）+ `716aca4`（设置页 + 三面接替 + 宿主接线 + 文档），拣入合并 `b9adc5e`；全量 diff 24 文件 +4649/−119，限 app/ui/data(settings)/docs，BgConfig schema 零改、U4 三阶解析复用。
- CI 链：首轮 run 51985649373 failure（smart cast + update() 尾随 lambda 绑定级联两处编译错误）→ 额度政策首次触发（agy 主账号 5h 余降至 9.2%，破 20% 切换线）返工改派 Codex `2326486`（仅 2 文件 +8/−6，语义零变更）→ 拣入合并 `ce68b54` → run **51987398002 success**。
- 护栏实测（单测断言 + CI 绿）：computeFloorDim 三锚点 18%/28%/56% 精确命中、单调；combineScrimAlpha(0.56, 0.88) = 0.9472；规格锚点「晨雾雪原」（L_mean 0.873 / L_bot 0.917）对比度复现——正文 9.3:1 / 次要 5.3:1 / 辅助 3.01:1。存储 `filesDir/backgrounds/` WebP ≤1.5 MB 硬上限、长边 ≤2400 px 两步解码、元数据随配置持久（冷启零重扫）、丢失/损坏静默回退「跟随主题」。
- 复核：曳尔沐本人通过 0 阻断，裁决 5 件全接受/确认：①α_floor 以 L_bot 主驱动、sRGB 感知明度 p(L)=L^(1/2.4) 分段单调插值（docs §3 已载明）；②q75 仍超上限时 0.80× 降采样兜底；③API 29–30 可分离盒式模糊降级（观察项，K80 不触发）；④恢复默认按作用域隔离；⑤原型示例图库不内嵌 app。

## 三、U6 回归与签名 APK

- 回归（分支 tip `aacae8e`，含版本续进提交）：四工作流全绿——Android（push）run **51988827718** verify success；Android（workflow_dispatch）run **51988845766** verify / candidate / **sign** success、publish skipped（未打 tag 口径）；Native Bridge（workflow_dispatch）run **51988840598** 双作业 success（host clippy + cargo test；aarch64 .so 交叉编译 + 入其 assembleDebug APK 断言），其在 680c652 上的 run 51988640316 亦 success；U5 闭环 tip 680c652 的 Android verify run 51988238257 success。
- 签名 APK：run 51988845766 的 sign 作业产出（仓库 Secrets 专用密钥、别名 `elyms-music`；作业内 apksigner 指纹断言通过后才上传制品）。本机下载后独立复核（纯 Python 解析签名块 v2 与二进制 Manifest）：包名 `my.elyms.music`、versionName **`0.2.0`** / versionCode **`2`**、**29,954,414 B**、APK SHA-256 `3d5164bce37f2e14eef99570cd5381a297fdf37d570515bd2bb2987ef98802ce`（与作业 SHA256SUMS.txt 一致）、签名证书 SHA-256 指纹 `30:46:A8:64:A7:21:46:6B:5A:51:78:90:F3:7A:D8:F8:B2:85:08:3F:4A:E1:20:4B:55:82:C6:7D:70:56:9E:7B`（与专用密钥一致）。落位：本机 `~/workspace/elyms-music/elyms-music-e8-v0.2.0.apk`（`*.apk` 已 gitignore、不入库），待曳尔沐在对话中作为附件交付。
- 口径注记：android.yml 流水线不装 NDK/Rust，签名 APK 未内嵌 `libelyms_bridge.so`（仓库按设计不提交 .so；.so 的交叉编译与入 APK 断言由 Native Bridge 工作流在其自身运行内完成、本 tip 已绿）。App 侧 `NativeBindings.isAvailable` 对缺库优雅报告 UNAVAILABLE、不崩溃；真机上真实加密曲目的桥加载与材料路径仍属第 4/14 项残留，待银拾统一验。

## 四、已验层级与未验项

- 已验（CI/合成层）：全量单测（含 E8 新增令牌/存储/护栏/呈现测试）、assembleDebug、assembleRelease（candidate）、签名指纹断言（sign）、Native Bridge（host clippy+test、aarch64 .so 交叉编译与入 APK 断言）。
- 未验（真机/真实账号，待银拾统一验）：OPEN-ISSUES 第 1/3/4/5/22/23/26/27 项（T21 清单）+ 第 37 项（E8 界面真机：双岛外壳、同台视景、双变体切换、Q 版动态纪律、自定义背景真实照片呈现）；第 17 项 S0 形式签收维持 🔵；第 30 项 OAuth 顺延、第 31 项选档可达性维持 🔵 后续排期。
- 本阶段新增遗留：第 35 项（系统执行风险检查反复拦截韩国机 git/bundle 步骤）、第 36 项（ask 弹窗人工限定与代落盘先例）、第 37 项（E8 界面真机未验）、第 38 项（复核观察项跟进）。

## 五、后续（待银拾）

1. 以 E8 签名包按 T21 清单 + E8 增补项完成 K80 统一验并回填；
2. E7 分支（`impl/e7-release`）与 E8 分支的最终合并顺序由银拾定；
3. 正式发版（打 tag / 发 Release）等银拾发话，本阶段未做。
