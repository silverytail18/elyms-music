# Elyms Music 设计补记

## M0-A1 · 八个 Gradle 模块

本表明确 SYNTHESIS-DRAFT §1 架构图的物理边界，供 M0-A2 建工程时使用。每行对应一个 Gradle 模块。图中的逻辑名按职责归入第二列，内部包和原生库均不单独计数。依赖方向从本行模块指向允许列中的项目模块，未列出的方向一律禁止。

| Gradle 模块 | §1 逻辑名 | 职责 | 允许直接依赖 | 禁止直接依赖 |
|---|---|---|---|---|
| `:app` | app | 应用入口、装配端口与实现、注入工厂 | 其余七个模块 | 禁止其他模块反向依赖本模块，禁止装配层访问内部敏感类型 |
| `:domain` | domain | 领域模型、不可变快照及账号、曲库、歌词、播放端口 | 无 | 全部其他模块 |
| `:ui` | ui | Compose 导航、手势、可访问性及歌词绘制，观察快照并提交命令 | `:domain` | `:app`、`:playback`、`:source-api`、`:source`、`:data`、`:rust-bridge` |
| `:playback` | playback | 单个 MediaSessionService 管理 ExoPlayer、队列、焦点与断点，通过取源契约读取媒体 | `:domain`、`:source-api` | `:app`、`:ui`、`:source`、`:data`、`:rust-bridge` |
| `:source-api` | source-api | 纯契约，定义 SourcePort、媒体读取工厂及不透明会话抽象 | `:domain` | `:app`、`:ui`、`:playback`、`:source`、`:data`、`:rust-bridge` |
| `:source` | source | 权益与档位核验、短时授权、敏感取源响应解析、媒体读取工厂及密文缓存衔接 | `:source-api`、`:domain`、`:data` | `:app`、`:ui`、`:playback`、`:rust-bridge` |
| `:data` | account、vault、catalog、lyrics、protocol、storage | 账号与凭据库、曲库、歌词数据、共享协议请求与签名、响应分类、普通存储 | `:domain` | `:app`、`:ui`、`:playback`、`:source-api`、`:source`、`:rust-bridge` |
| `:rust-bridge` | rust-bridge | 封装三函数无状态 JNI 契约，M0 仅留接口 | `:source-api` | `:app`、`:ui`、`:domain`、`:playback`、`:source`、`:data` |

## 合并后的边界

- **取源与桥接**　`:data` 只向取源侧开放所需的请求与存储能力。带票 URL、临时密钥等敏感类型仅在 `:source` 内部构造和使用，不进入共享契约、UI、队列或系统会话。`:app` 通过 `:source-api` 注入桥接能力。播放侧只持有读取工厂，取源侧在密文缓存读取层外包装解密读取层。
- **JNI 生命周期**　`:rust-bridge` 内部契约为 `createSession` 建立短期会话、`decryptInPlace` 按绝对偏移原地处理有界缓冲区、`destroySession` 销毁会话并清零。桥接层不维护播放位置，不负责网络、磁盘或队列。按 P10 和 M0 分工，本阶段不链接原生实现。
- **账号与存储**　`:data` 内的 vault 归 account 私有，按账号代次隔离、加密与轮换。普通 storage 负责 Room 快照、索引和 DataStore 偏好，禁止访问 vault 或保存登录材料。曲库和歌词经账号侧授权能力发起请求，不直接读凭据库。
- **歌词与时钟**　`:data` 的 lyrics 负责获取获准歌词、经许可核验的解码及行字时间轴规范化，通过 `:domain` 的 LyricsPort 提供数据。歌词失败不阻塞音频。`:playback` 的 ExoPlayer 是全应用唯一播放时钟，`:ui` 根据播放快照渲染并高亮歌词，歌词页禁用装饰。歌词数据层不调用播放器，UI 不另建播放时钟。

## targetSdk selection record (to be filled by M0-A2)

- **选定值**：`compileSdk = 35`、`targetSdk = 35`（`minSdk = 29`，应用 ID `my.elyms.music`）。
- **依赖约束**：M0 阶段仅声明 AGP `8.7.3` 与 Kotlin `2.0.21`，无任何依赖库强制要求 API 36。
- **平台可用性**：GitHub Actions `ubuntu-latest` 镜像已预装 Android SDK 平台 35，且 AGP `8.7.3` 对 `compileSdk` / `targetSdk` 35 提供完整原生支持，无需在 CI 中额外处理预览/新平台兼容。
- **选择理由**：API 36 的运行时行为变更与平台可用性差异对 M0 空工程验收无额外收益，反而徒增构建与兼容风险；后续阶段（E2–E6）若引入强制要求 API 36 的依赖库或真机适配需求，再行评估升级并复测。
