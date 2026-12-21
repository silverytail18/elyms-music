# Elyms Music 设计方案与实现方案（第二轮修订草案）

> **文档状态**：第二轮设计方案 + 实现方案成稿草案（严格遵循根目录 `inputs/DECISION.md` 终审定版，未变更任何已定路线与红线）。  
> **目标平台**：Android 手机端（主力测试机 REDMI K80，骁龙 8 Gen 3，ARM64，2K 120Hz OLED，HyperOS）。  
> **核心定位**：银拾自用优先的 QQ 音乐 Android 客户端；默认按最坏情况（常听曲目下发 `F0M0`/`AIM0` 密文）设计，解密层为首版必备件；**基础播放链路可靠性优先于高档音质点亮、沉浸动效与主题装饰**。

---

## 第一部分 设计方案

### 1. 总体架构与模块划分

系统采用 **单向依赖的多模块 Clean Architecture（纯 Kotlin + Jetpack Compose + Media3）**，仅将 QMC2 解密运算下沉为极薄的 Rust FFI 动态库（`arm64-v8a`），避免引入 `YAQMC-Android` 的 UI 与 `amll-android` 的 AGPL-3.0 债务，同时保证 **Media3 ExoPlayer 为唯一播放引擎与播放时钟**。

#### 1.1 模块依赖拓扑图

```text
                       ┌──────────────────────────────┐
                       │         :app (组装壳)         │
                       │  DI / Application / Activity │
                       └──────┬───────────────┬───────┘
                              │               │
                 ┌────────────▼───┐       ┌───▼────────────────┐
                 │  :feature:ui   │       │  :core:playback    │
                 │ Compose 10屏   │──────▶│ Media3 ExoPlayer   │
                 │ 主题/动效/状态  │       │ MediaSessionService│
                 └────┬───────┬───┘       └───┬────────┬───────┘
                      │       │               │        │
            ┌─────────▼─┐   ┌─▼──────────┐    │   ┌────▼────────────┐
            │:core:lyric│   │:core:domain│◀───┘   │ :core:decrypt   │
            │QRC/LRC解析│   │接口/领域模型│        │ Decryptor 接口  │
            └─────┬─────┘   └─────▲──────┘        │ + Rust FFI JNI  │
                  │               │               │ (qm-api-rs 封装)│
                  │         ┌─────┴──────┐        └─────────────────┘
                  └────────▶│:core:source│
                            │直连协议/签名│
                            │OAuth/扫码  │
                            └─────┬──────┘
                                  │
                            ┌─────▼────────┐
                            │:core:storage │
                            │Keystore 凭据 │
                            │Room / DataStore│
                            └──────────────┘
```

#### 1.2 六层职责、对外接口与依赖方向

| 模块层 | Gradle 模块 | 核心职责 | 对外暴露接口 | 依赖方向 |
| :--- | :--- | :--- | :--- | :--- |
| **领域与契约层** | `:core:domain` | 定义全项目共享的不可变领域模型（`Track`、`Playlist`、`QueueItem`、`AccountSession`、`PlaybackSource`）、错误分类枚举与仓库接口；不含任何 Android/网络/JNI 依赖 | `AuthRepository`、`CatalogRepository`、`MediaSourceResolver`、`PlaybackController`、`LyricRepository`、`ThemeTokenProvider` | 零业务模块依赖（仅 Kotlin Stdlib + Coroutines） |
| **存储与凭据层** | `:core:storage` | Android Keystore（AES-256-GCM + AAD）凭据库、账号代次（`accountGeneration`）隔离与原子轮换、Room 本地数据库（歌单快照、队列、本地播放历史、歌词与流缓存索引）、DataStore 偏好与主题配置 | `CredentialVault`、`LocalCacheDao`、`QueueDao`、`HistoryDao`、`PreferencesStore` | 依赖 `:core:domain` |
| **取源与协议层** | `:core:source` | 纯 Kotlin 直连 QQ 音乐 CGI（`zzc` 签名集中单点、账号登录 OAuth/扫码协议、首页推荐/搜索/私库/歌单/歌手/专辑读取、`GetVkey` / `GetEVkey` 取址与音质自适应降档）；预留 `MusicBackend` 抽象以便备选路线 B（Node 版 yakult 网关）无缝替换 | `AuthRepositoryImpl`、`CatalogRepositoryImpl`、`MediaSourceResolverImpl`（输出 `ResolvedMedia`，URL 与 `ekey` 不泄露给 UI） | 依赖 `:core:domain`、`:core:storage` |
| **解密 FFI 层** | `:core:decrypt` | 定义 `StreamDecryptor` 抽象位（预留未来可替换实现）；首版实现 `RustQmcDecryptor` 通过极薄 JNI 桥接 `libelyms_qmc_ffi.so`（封装 `qm-api-rs` 的 `ekey_decrypt` + `Qmc2Map` / `Qmc2Rc4` 偏移流解密） | `StreamDecryptorFactory`、`StreamDecryptorSession`（仅暴露 `decryptInPlace(buf, bufOffset, len, streamOffset)` 与 `close()`） | 依赖 `:core:domain`（不依赖 UI 与网络） |
| **播放层** | `:core:playback` | Media3 `MediaSessionService` + `ExoPlayer` 单一播放时钟；自定义 `QmcDecryptingDataSource` 衔接 Media3 `CacheDataSource`（密文落盘 + 内存实时解密）；音频焦点、耳机拔出暂停、锁屏/蓝牙 AVRCP、队列持久化与切档无感续接 | `PlaybackControllerImpl`、`PlaybackStateFlow`、`PlaybackService` | 依赖 `:core:domain`、`:core:source`、`:core:decrypt`、`:core:storage` |
| **歌词层** | `:core:lyric` | 拉取 `GetPlayLyricInfo`（`qrc=1, trans=1, roma=1, crypt=1`）；3DES 变体 + 有界 zlib 解压（上限 `2_000_000` 字符防 OOM）；解析 QRC 逐字时间戳、LRC 逐行回退、纯文本回退、双语对齐与磁盘缓存 | `LyricRepositoryImpl`、`ParsedLyric`（供 UI 按 `withFrameNanos` 渲染） | 依赖 `:core:domain`、`:core:source`、`:core:storage` |
| **UI 与主题层** | `:feature:ui` | 10 屏 Jetpack Compose 界面 + 迷你播放条；主题系统地基（14 个语义色板 token + 可空 `DecorationSlot`）；封面异步 64×64 取色与 AGSL/静态降级链；仅订阅 `StateFlow` 快照，绝不接触 `musickey`、带票 URL 或 `ekey` | NavGraph 与各屏幕 Composable、ViewModel | 依赖 `:core:domain`（通过 `:app` 注入实现） |

#### 1.3 关键接口签名草案（Kotlin 接口级）

```kotlin
// :core:domain — 账号与代次隔离
interface AuthRepository {
    val sessionState: StateFlow<AccountSessionState> // SignedOut / Active(generation, profile) / Expired(generation)
    suspend fun beginOAuthLogin(channel: AuthChannel): OAuthLaunchRequest
    suspend fun completeOAuthCallback(callbackUri: String, stateToken: String): Result<AccountProfile>
    fun startQrLogin(channel: QrChannel): Flow<QrLoginEvent> // Emit QrReady / Scanned / Confirmed / Expired / Failed
    suspend fun refreshIfNeeded(expectedGeneration: Long, force: Boolean = false): Result<Unit>
    suspend fun signOut(clearLocalCaches: Boolean = true)
}

// :core:domain — 取源层（URL 与 ekey 封装在内部对象，仅传递至 :core:playback）
interface MediaSourceResolver {
    suspend fun resolve(
        trackId: TrackId,
        requestedQuality: AudioQuality, // 首版上限 SQ
        accountGeneration: Long,
        allowFallback: Boolean = true
    ): Result<ResolvedMediaSource>
}

sealed interface ResolvedMediaSource {
    data class PlainStream(
        val trackId: TrackId,
        val actualQuality: AudioQuality,
        val container: AudioContainer,
        val streamUrl: String,
        val expiresAtEpochMs: Long,
        val previewInfo: PreviewInfo? // 非空即视为试听片段，禁止当完整播放
    ) : ResolvedMediaSource

    data class EncryptedStream(
        val trackId: TrackId,
        val actualQuality: AudioQuality, // 如 SQ (F0M0.mflac)
        val container: AudioContainer,
        val cipherFormat: CipherFormat,  // QMC2_MFLAC / QMC2_MGG
        val streamUrl: String,
        val ephemeralEkey: CharArray,    // 仅驻内存，使用后立即 fill('\u0000')
        val expiresAtEpochMs: Long
    ) : ResolvedMediaSource
}

// :core:decrypt — 取源/播放层预留的解密实现位（首版由 Rust FFI 实现，未来可平滑替换）
interface StreamDecryptorFactory {
    val providerId: String // 首版为 "rust-qm-api-rs"
    fun createSession(ephemeralEkey: CharArray, cipherFormat: CipherFormat): Result<StreamDecryptorSession>
}

interface StreamDecryptorSession : AutoCloseable {
    val cipherKind: String // "map" | "rc4"
    fun decryptInPlace(buffer: ByteArray, bufferOffset: Int, length: Int, streamByteOffset: Long): Int
    override fun close() // 释放 Rust 侧句柄并 zeroize 密钥内存
}

// :core:domain — 播放控制层（唯一播放时钟与队列真相源）
interface PlaybackController {
    val state: StateFlow<PlaybackSnapshot>
    fun currentPositionMs(): Long // 供歌词页 withFrameNanos 直读，绕过 snapshotFlow 跳帧
    suspend fun playQueue(items: List<QueueItem>, startIndex: Int)
    suspend fun switchTrackQuality(queueItemId: String, targetQuality: AudioQuality): Result<AudioQuality>
    fun seekTo(positionMs: Long)
    fun pause()
    fun resume()
}
```

---

### 2. 登录闭环时序与账号代次隔离

登录主选为 **内嵌受限 OAuth WebView（优先同机回跳）**，失败自动转 **QQ 音乐 App 扫码兜底**（同机相册识别不保证成功，备选另一屏扫码），手机号验证码仅作未验证后置预留，Cookie/`musickey` 导入仅作自用诊断且默认隐藏。所有登录任务严格绑定 `loginAttemptId`，退出或切换通道立即取消在途请求。

#### 2.1 完整登录闭环时序图

```text
用户        登录页UI         AuthRepository       受限OAuth WebView      本机QQ/QQ音乐App       腾讯认证服务
 │             │                   │                      │                     │                    │
 │─点QQ登录───▶│─beginOAuthLogin──▶│生成state与attemptId  │                     │                    │
 │             │◀─OAuthLaunchReq───│                      │                     │                    │
 │             │─启动OAuthActivity───────────────────────▶│加载白名单HTTPS页───▶│                    │
 │             │                   │                      │◀─返回wtloginmqq://──│────────────────────│
 │             │                   │                      │─校验包名/白名单外跳─▶│                    │
 │             │                   │                      │                     │用户确认一键授权    │
 │             │                   │                      │◀─Intent回跳携带code─│                    │
 │             │                   │◀─completeOAuth(code)─│立即清理WebView数据  │                    │
 │             │                   │─换musickey+核验私库────────────────────────────────────────────▶│
 │             │                   │◀─返回凭据+本人歌单非空校验通过──────────────────────────────────│
 │             │◀─Active(gen+1)────│原子写入Keystore并递增代次                  │                    │
 │             │                   │                      │                     │                    │
 │   [若OAuth被拦/遇扫码墙/回跳超时15s/用户取消]          │                     │                    │
 │             │─自动提示切扫码───▶│─startQrLogin(QQMUSIC)──────────────────────────────────────────▶│
 │             │                   │◀─下发qrImage + qrId + MQTT/轮询通道─────────────────────────────│
 │◀─展示二维码─│                   │                      │                     │                    │
 │ (保存相册并拉起QQ音乐App，或另一设备扫) ───────────────┼────────────────────▶│确认登录            │
 │             │                   │◀─MQTT/轮询收到确认+兑换musickey─────────────────────────────────│
 │             │                   │─核验uin与私库可读性────────────────────────────────────────────▶│
 │             │◀─Active(gen+1)────│清理临时相册图 + 原子落库 + 递增代次        │                    │
```

#### 2.2 编号步骤与安全约束

1. **受限 OAuth WebView 配置**（参考 `YAQMC-Android/.../OAuthActivity.kt` 与 `YAQMC/.../qqmusic/oauth.rs`）：
   - 开启 `WindowManager.LayoutParams.FLAG_SECURE` 防截屏录屏；关闭 `allowFileAccess`、`allowContentAccess`、JavaScript Interface、WebView Debugging 与第三方 Cookie。
   - 严格限制加载域名白名单（`graph.qq.com`、`xui.ptlogin2.qq.com`、`ssl.ptlogin2.qq.com`、`open.weixin.qq.com`、`y.qq.com` 及其明确授权子域）；严禁自绘账号密码输入框。
   - 拦截外跳 Scheme 仅放行官方白名单（QQ/TIM `wtloginmqq://ptlogin/qlogin`、微信 `weixin://dl/business/` 等），并校验目标包名签名；任何不在白名单内的跳转直接阻断。
   - 回调提取 `code` 或页面关闭时，立即执行 `CookieManager.removeAllCookies`、`WebStorage.deleteAllData` 与 `WebView.clearCache(true)`。
2. **失败转扫码兜底**：
   - 触发条件：WebView 渲染出二维码墙、本机未安装对应客户端、外跳回跳超时（15 秒）、滑块风控阻断或用户主动点击「改用扫码」。
   - 优先通道：**QQ 音乐 App 扫码**（MQTT over WebSocket `mu.y.qq.com:443/ws/handshake` 订阅 `management.qrcode_login/{id}`），其次手机 QQ 扫码与微信扫码（HTTP 长轮询）。
   - 同机交互：提供「保存临时二维码至相册（提示系统相册同步风险）」+「打开 QQ 音乐 App」，返回后立即拉取状态；确认成功、过期或取消时自动删除本应用创建的临时二维码图片（删除失败则弹窗提示手动删除）；因相册识别不保证 100% 成功（`mygo-music-qqmusic/README.md` 已明示），同步提示「可用另一台设备扫描当前屏幕二维码」。**不做**默认开启的局域网 HTTP 展码服务。
3. **落库前双校验**：
   - 兑换 `musickey` 后，必须用新凭据执行一次轻量只读探活（拉取账号 `uin`/`encryptUin` 与「我喜欢」目录 `dirId=201` 摘要），确认非空壳、非串号后才允许原子写入凭据库；否则放弃本次登录并保留原有有效会话。

#### 2.3 凭据存储、Android Keystore 与账号代次隔离设计

- **Keystore 加密机制**：
  - 在 `AndroidKeyStore` 中生成不可导出对称密钥（别名 `elyms_cred_master_v1`，算法 `AES-256-GCM`，`ENCRYPTION_PADDING_NONE`，不要求生物识别锁以避免后台刷新被锁屏阻塞）。
  - 每次写入生成新的 12 字节随机 IV，构造附加认证数据 `AAD = "$applicationId:cred:v1:$accountGeneration:$loginType"`，加密 JSON 载荷（含 `uin`、`encryptUin`、`musickey`、`refreshKey`、`refreshToken`、`openid`、`tmeLoginType`、`createdAtMs`、`expiresInSec`、`fixedDeviceQimei`、`fixedDeviceGuid`）。
  - 以临时文件 + `fsync` + 原子 `rename` 写入应用私有目录 `filesDir/vault/session.enc`（`android:allowBackup="false"`，排除云备份与 ADB 备份）。
  - **瞬态容错红线**（参考 `QMusicWatch/.../SessionVault.kt`）：读取 Keystore 遇瞬态异常时执行 `150ms → 500ms` 两次退避重试，**绝不在读取失败时自动删除密文或重建密钥**；仅在确认 `AEADBadTagException` 或用户主动登出时销毁。
- **账号代次隔离（`accountGeneration: Long`）**：
  - 每次成功登录新账号或显式登出，`accountGeneration` 单调自增（持久化在 `DataStore`，永不复用）。
  - 所有异步网络请求、刷新任务、取源回调、播放起播与缓存写入都携带发起时的 `generation`；回调返回时若 `generation != currentGeneration`，**立即静默丢弃**，杜绝切号/登出后的迟到响应污染新账号状态。
  - **登出语义**：立即停止 `PlaybackService` 播放并清空队列与内存中的 `ekey` → 递增 `accountGeneration` → 取消所有协程任务 → 销毁当前账号密文凭据与本账号专属的私有缓存/歌单快照目录。
- **单飞刷新与固定设备标识**：
  - 首次安装生成并持久化本机固定虚拟 `GUID` / `QIMEI`，跨重登保持稳定以降低触发 `20279`（设备数超限）风控概率。
  - 刷新策略：到期前 6 小时主动刷新，或遇 `1000 / 104400 / 104401` 被动刷新；全局 `Mutex` 单飞锁合并并发刷新；先检查凭据是否包含 `refreshKey`/`refreshToken`（不假设 OAuth Cookie 必然自带刷新材料，缺材料直接转过期态）；刷新返回后强制校验 `next.uin == prev.uin` 再 CAS 原子轮换；**仅重放幂等只读请求，严禁重放写请求**；网络超时保留原会话，明确认证失效才切换至 `Expired` 状态并弹出重登横幅。

---

### 3. 加密流播放链路

默认按最坏情况（常听曲目下发 `F0M0.mflac` 密文）设计，保证在 REDMI K80（ARM64）上实现稳定流播、随机 seek 与密文缓存。

#### 3.1 完整数据流（取址 → 密文流 → FFI 解密 → Media3）

```text
[PlaybackController]
  │ 1. 按当前网络偏好(Wi-Fi=SQ / 移动=HQ)或单曲临时档发起取源
  ▼
[:core:source MediaSourceResolver]
  │ 2. 依次尝试: SQ加密(F0M0 via GetEVkey) / SQ明文(F000 via GetVkey) → HQ(M800) → 标准(M500)
  │    返回 ResolvedMediaSource(url, ephemeralEkey, actualQuality, expiresAt)
  ▼
[:core:playback QmcDecryptingDataSource (Media3 BaseDataSource)]
  │ 3. open(dataSpec):
  │    - 若为 EncryptedStream: 用 ephemeralEkey 调 [:core:decrypt] 创建 Rust 解密会话 handle
  │      (ekey_decrypt -> Qmc2Map[1..300B] 或 Qmc2Rc4[>300B])
  │    - 底层委托给 Media3 CacheDataSource (读/写原始密文流 + 底层 OkHttpDataSource HTTP Range)
  │ 4. read(buffer, offset, length):
  │    - 从底层 CacheDataSource 读取密文字节，记录当前绝对流偏移 streamOffset
  │    - 若为加密流: 同步调用 JNI decryptInPlace(handle, buffer, offset, bytesRead, streamOffset)
  │      (零拷贝原地解密，明文直接留在 Media3 读缓冲区，绝不落盘)
  │    - 推进 streamOffset += bytesRead，返回 bytesRead 给 ExoPlayer FlacExtractor / Mp3Extractor
  ▼
[Media3 ExoPlayer + DefaultAudioSink]
  │ 5. 解析 FLAC/MP3 帧 → 解码 PCM → 输出至 Android AudioTrack
  │ 6. close(): 调用 JNI destroySession(handle) 释放并 zeroize 密钥内存
```

#### 3.2 Seek / HTTP Range 与 FFI 解密的衔接

- **算法天然支持随机偏移**：经实读 `YAQMC/crates/yaqmc-provider-qqmusic/src/qmapi/qmc.rs` 与 `THIRD_PARTY_NOTICES.md`，`qm-api-rs` 的 `Qmc2Map` 与 `Qmc2Rc4`（首段 128B + 5120B 分段）均按 **字节绝对偏移 `offset: u64`** 计算密钥流并逐字节异或，不依赖前置字节的累积解密状态。
- **Seek 流程**：
  1. 用户拖动进度条并松手 → `ExoPlayer.seekTo(targetMs)` → `FlacExtractor` 依据 FLAC `SEEKTABLE`（或二分估算）计算目标字节偏移 `targetByteOffset`。
  2. ExoPlayer 关闭当前读请求并以新 `DataSpec(position = targetByteOffset)` 重新调用 `QmcDecryptingDataSource.open()`。
  3. 底层 `CacheDataSource` 先查本地密文缓存是否命中该区间；未命中则由 `OkHttpDataSource` 发起标准 `Range: bytes=targetByteOffset-` 请求。
  4. `QmcDecryptingDataSource` 将 `currentStreamOffset` 重置为 `dataSpec.position`，后续 `read()` 传入准确 `currentStreamOffset` 给 Rust FFI 原地解密，实现任意位置零误差定位。
- **切档续接（无缝切音质）**：
  - 记录 `(queueItemId, trackId, positionMs, playWhenReady)` → 后台预取新档 `ResolvedMediaSource` → 用独立预备或平滑重设 `MediaItem` 并 `seekTo(latestPositionMs)` → 目标偏差 ≤ 200ms；若新档取源或起播失败，保留旧流继续播放并提示「切档失败，已保持当前音质」。

#### 3.3 缓存策略与安全红线

- **存密文、绝不落盘明文**：
  - Media3 `SimpleCache` 位于 `QmcDecryptingDataSource` **下层**（即 `CacheDataSource` 仅缓存从 CDN 拉取的原始字节）。对于 `F0M0.mflac`，磁盘上保存的 100% 是原始密文分片；明文仅存在于 ExoPlayer 解码缓冲区内存，随播放结束销毁。
  - **密钥（`ekey`）仅驻内存，不落盘**：遵循 `DECISION.md` 与「流播权 ≠ 离线下载权」红线，`ekey` 仅存放在本次播放会话内存中；再次播放已缓存的密文曲目时，须联网通过 `GetEVkey` 复核当前账号权益并获取当次 `ekey`，命中本地密文缓存即可省去整曲流量，未联网或权益失效时明确提示「加密缓存需联网验证权益」。
- **缓存键设计与账号隔离**：
  - 缓存键格式：`v1:{accountGeneration}:{songMid}:{mediaMid}:{actualQuality}:{container}`（**短时带票 URL 与 `vkey` 严禁入键**）。
  - 切号或登出时，旧 `accountGeneration` 对应的缓存键自动不可见并在后台清空。
- **容量与淘汰**：
  - 首版自动流缓存默认上限 **2 GiB**（设置页支持 `512 MiB / 1 GiB / 2 GiB / 4 GiB` 四档可调），采用 `LeastRecentlyUsedCacheEvictor` 自动淘汰；当设备剩余存储 < 500 MiB 时自动暂停预取缓存。
  - 首版不承诺加密曲目「永久离线下载」，下载/缓存管理页统一展示「流缓存管理」，明确标注实际档位与是否需联网验证。

#### 3.4 播放时钟与进度上报口径

- **唯一播放时钟**：Media3 `ExoPlayer` 是全应用唯一的播放时钟源。UI 进度条按 250ms 节流订阅 `PlaybackStateFlow`；歌词页在活跃态通过 `Choreographer` / `withFrameNanos` 直接读取 `PlaybackController.currentPositionMs()`（结合 `ExoPlayer` 当前位置与系统 `elapsedRealtime` 单调时钟线性外推，消除 1 帧抖动）。
- **播放记录口径（严守 `DECISION.md`）**：
  - **首版仅做本地播放历史**（写入 Room `local_play_history` 表），满足「单曲累计有效发声时长 ≥ 15 秒（排除暂停与试听片段）」即记录或更新该曲的最后播放时间与本地播放次数。
  - **严禁调用远端 `imusic_tj` 上报接口**，避免触发第三方客户端反作弊风控。

---

### 4. 数据模型

所有持久化表存于 `:core:storage` 的 Room 数据库（`elyms_music.db`）或 `DataStore`；凭据密文独立存于 `filesDir/vault/session.enc`，不进入 SQLite。

#### 4.1 账号与凭据模型（仅本地加密存储）

| 结构 | 存储位置 | 核心字段（类型与说明） | 来源属性 |
| :--- | :--- | :--- | :--- |
| `AccountCredentialRecord` | `vault/session.enc`（Keystore AES-GCM 密文） | `accountGeneration: Long`、`loginType: Int (1=微信, 2=QQ)`、`uin: String`、`encryptUin: String`、`musickey: String`、`refreshKey: String?`、`refreshToken: String?`、`openid: String?`、`createdAtMs: Long`、`expiresInSec: Long`、`fixedGuid: String`、`fixedQimei: String` | 仅本地安全存（由登录接口换取） |
| `AccountProfileCache` | Room `account_profile` | `accountGeneration: Long (PK)`、`uin: String`、`nickname: String`、`avatarUrl: String?`、`vipLevel: Int`、`vipBadgeText: String?`、`syncedAtMs: Long` | 远端只读快照 |

#### 4.2 歌单与歌曲模型（远端只读缓存）

| 表名 | 核心字段（类型与说明） | 来源属性与隔离规则 |
| :--- | :--- | :--- |
| `playlists` | `accountGeneration: Long`、`playlistId: String`、`dirId: Int`（`201`=我喜欢）、`ownershipType: String`（`LIKED` / `CREATED` / `FAVORITED`）、`title: String`、`coverUrl: String?`、`creatorName: String?`、`trackCount: Int`、`isPrivate: Boolean`（`dirShow == 2`）、`syncedAtMs: Long`；复合主键 `(accountGeneration, ownershipType, playlistId)` | 远端只读缓存；未授权空壳响应禁止覆盖已有非空快照 |
| `tracks` | `songMid: String (PK)`、`songId: Long`、`mediaMid: String`、`title: String`、`subtitle: String?`、`artistsJson: String`（`List<ArtistRef>`）、`albumMid: String?`、`albumName: String?`、`coverUrl: String?`、`durationMs: Long`、`sizeMp3_128: Long`、`sizeMp3_320: Long`、`sizeFlac: Long`、`payPlay: Int`、`trySize: Long`、`updatedAtMs: Long` | 远端只读元数据（不含任何带票 URL 或 `ekey`） |
| `playlist_tracks` | `accountGeneration: Long`、`playlistId: String`、`positionIndex: Int`、`songMid: String`；复合主键 `(accountGeneration, playlistId, positionIndex)` | 远端只读映射，保留原歌单曲序 |

#### 4.3 队列、本地播放历史与歌词缓存（仅本地）

| 表名 | 核心字段（类型与说明） | 来源属性与约束 |
| :--- | :--- | :--- |
| `playback_queue_items` | `queueItemId: String (PK, UUID v4)`、`accountGeneration: Long`、`orderIndex: Int`、`shuffleIndex: Int`、`songMid: String`、`sourceContext: String`（如 `DAILY_REC` / `PLAYLIST:{id}` / `SEARCH`）、`tempQualityOverride: String?`（单曲临时档，切歌不继承）、`addedAtMs: Long` | **仅本地**；队列条目独立 ID，允许同一首 `songMid` 在队列中出现多次而不冲突 |
| `playback_checkpoint` | `accountGeneration: Long (PK)`、`currentQueueItemId: String?`、`positionMs: Long`、`repeatMode: String`（`LIST` / `ONE` / `SHUFFLE`）、`updatedAtMs: Long` | **仅本地**；冷启动恢复上次播放位置与模式，不存 URL |
| `local_play_history` | `id: Long (PK auto)`、`accountGeneration: Long`、`songMid: String`、`playedAtMs: Long`、`effectiveDurationMs: Long`、`playCount: Int`；唯一索引 `(accountGeneration, songMid)` | **仅本地**；不向远端上报 |
| `search_history` | `id: Long (PK auto)`、`accountGeneration: Long`、`query: String`、`searchedAtMs: Long`；唯一索引 `(accountGeneration, query)` | **仅本地**；仅保存提交词，最多保留 30 条，支持单条删除与清空 |
| `lyric_cache` | `songMid: String (PK)`、`format: String`（`QRC` / `LRC` / `PLAIN` / `NONE`）、`rawLyricText: String`、`transText: String?`、`romaText: String?`、`fetchedAtMs: Long`、`ttlMs: Long`（默认 14 天） | 远端只读内容本地缓存 |
| `stream_cache_index` | `cacheKey: String (PK)`、`accountGeneration: Long`、`songMid: String`、`actualQuality: String`、`isEncrypted: Boolean`、`byteSize: Long`、`lastAccessedMs: Long` | **仅本地**；与 Media3 `SimpleCache` 同步，供设置页容量统计与切号清理 |

---

### 5. 逐屏 UI、装饰落点与动效降级链

视觉采用 **UI 合成版**：整体信息架构、克制底色与低噪排版取首轮 Codex 方案（暖白纸色 `#F8F6F1` / 夜间 `#151918` + 墨黑/浅灰文字 + 不给每行套冗余卡片），底栏固定 **3 Tab（推荐 / 搜索 / 我的）**；全屏播放页与歌词页共享一层 **封面驱动沉浸式背景**（取首轮 agy 方案），但严格受 K80 帧率预算与降级链约束。

#### 5.1 逐屏规格（10 屏 + 迷你播放条）

| 屏幕 | 布局与关键组件 | 加载 / 空 / 错误三态 | 曳尔沐 Decoration Slot 落点 |
| :--- | :--- | :--- | :--- |
| **1. 登录页** | 顶部品牌与「直连官方接口、凭据仅存本机」说明；主按钮「QQ 一键登录（受限 OAuth）」、次按钮「QQ 音乐 App 扫码」；底部折叠「其他扫码通道（QQ/微信）」；右上角「先逛逛」；隐藏诊断入口（关于页连点版本号 7 次后开启 Cookie 导入，默认不显示） | **加载**：按钮内联 Spinner + 禁用重复点击；**空**：扫码等待生成态占位骨架；**错误**：顶部语义错误条（区分超时/取消/风控 `20279`），提供「重试」与「切扫码」 | `LOGIN_HERO`（适合度高）：标题上方 96dp 静态半身贴纸；进入 OAuth WebView、弹出软键盘或切换扫码板时立即卸载 |
| **2. 推荐（App 首屏）** | 顶栏左侧日期问候、右侧头像/VIP 徽章；① **每日推荐头图卡**（高 168dp，左日期+标题+一键播放，右偏裁封面）；② **推荐歌单横架**（露出下一张边缘）；③ **推荐歌曲竖列**（附「换一换」按钮）；底部 3 Tab + 悬浮迷你条（64dp） | **加载**：分区独立骨架屏；**空**：未登录时日推位展示「登录后查看每日 30 首」引导卡，不影响下方公开区；**错误**：各分区独立内联重试，保留上次带日期标记的旧缓存 | `LOADING_SPLASH`（首屏冷启动等待 > 500ms 时于空白区展示 40dp 静态微动效头像，完成即退） |
| **3. 搜索** | 顶部全宽搜索框（250ms 防抖）+ 取消键；未提交态展示本地「搜索历史」流式标签（支持单条删与清空）；输入中浮层展示 `SmartBox` 建议；提交后固定 4 栏 Tab（`歌曲` / `歌手` / `专辑` / `歌单`）+ 独立分页列表；切词立即取消旧请求 | **加载**：顶部线性进度 + 列表骨架；**空**：无历史时提示「搜歌名、歌手或专辑」，无结果时提示换词；**错误**：展示错误码摘要与重试键（遇 `2001` 风控自动提示并降级 Web 搜索） | `EMPTY_SEARCH`（适合度高）：无搜索结果页中央 72dp 探头贴纸，位于文案上方；空间不足或键盘弹出时自动隐藏 |
| **4. 我的** | 顶部账号信息条（头像、昵称、权益状态、设置齿轮）；高亮「**我喜欢**」专属入口卡 +「**本地播放历史**」快捷入口；下方分两组可折叠列表：`自建歌单`、`收藏歌单`（标注歌曲数与私单锁图标）；首版歌单纯只读 | **加载**：歌单分组骨架；**空**：未登录展示登录引导卡，已登录无自建歌单显示「暂无自建歌单」；**错误**：私库拉取失败保留上次非空快照并标注「上次同步时间 + 刷新失败，点击重试」，会话失效显示重登横幅 | `EMPTY_LIBRARY`（适合度高）：空歌单/空历史态 88dp 抱工牌贴纸 |
| **5. 歌单详情** | 顶部可折叠头图（116dp 方封面 + 歌单名/创建者/数量，浅色衬底）；吸顶操作栏（`播放全部`、`歌单内过滤`、`缓存状态`）；下方带序号曲列（不可播曲目灰显并标注原因，不隐藏）；点击任意行从该位置起播，更多菜单提供「下一首播放」 | **加载**：头图骨架 + 8 行列表骨架；**空**：空歌单提示「该歌单暂无歌曲」；**错误**：权限/网络失败时展示错误原因与重试，私有歌单失效引导重新登录 | `EMPTY_PLAYLIST`（复用空歌单 88dp 贴纸） |
| **6. 歌手 / 专辑落地页** | 复用歌单详情折叠骨架；**专辑页**展示方封面、发行日期、歌手跳转链接与按碟序排列的曲目；**歌手页**展示头像、名称、简介摘要与热门曲目分页列表（只看与播，不做复杂主页） | **加载**：复用折叠页骨架；**空**：「暂无可播曲目」；**错误**：页内重试按钮，返回保留上一页搜索词与滚动位置 | 无专属装饰位（保持内容页极简） |
| **7. 全屏播放页** | **封面驱动沉浸背景**（64×64 异步取色 + AGSL 流光或降级渐变/静态图）；顶栏收起键 + 来源标签 + 更多菜单；中央方封面（屏宽 78%，圆角 16dp，暂停略缩至 0.94x）；下方左对齐歌名、歌手（可跳落地页）与**只读心形图标**（首版点击弹 Toast 说明「首版只读云端状态，暂不支持写回」）；实际音质胶囊（最高到 `SQ`，点开音质选择器）；进度条（含试听区间高亮，松手才 seek）；底行五键（循环模式 / 上一首 / 播放暂停 / 下一首 / 队列）；点击封面进歌词，横滑封面切歌，下拉空白收起 | **加载**：切歌/缓冲时播放键外圈环形加载指示；**空**：无播放项时不进入全屏播放页；**错误**：取源/解密失败在封面下方弹出非阻断横幅（给出原因 +「切低一档」或「跳过下一首」快捷操作） | `PLAYER_CORNER`（适合度低）：**默认关闭**；仅当用户显式开启且顶栏来源区有独立 32dp 留白时展示静态头像，不叠封面/按钮/进度，进入歌词页完全卸载 |
| **8. 歌词页** | 复用播放页同一层封面沉浸背景（零闪烁切换）；顶栏 40dp 小封面 + 歌名/歌手 + 返回封面键；主体 75% 为逐字歌词滚轴（活动行位于视口约 42%，加字重+蓝紫/高亮色，非当前行保持足够不透明度以满足 ≥4.5:1 对比度目标，避免仅靠极低 alpha 导致看不清）；底部紧凑播放/进度条 + 翻译/罗马音开关；上下拖动暂停跟随并在 3 秒无操作后自动回弹，点任意行直接 seek | **加载**：「正在加载歌词…」轻提示；**空**：纯音乐或无词显示「暂无歌词」；**错误**：拉取失败显示「歌词加载失败，点此重试」，无 QRC 自动降级 LRC/纯文本 | **严格禁用**（遵守 `DECISION.md`，歌词页不挂载任何装饰插槽） |
| **9. 队列抽屉** | 底部弹出 68% 屏高 `ModalBottomSheet`；顶栏显示「当前队列（N 首）」、循环模式切换与清空按钮（二次确认）；列表高亮当前 `queueItemId` 项；右侧拖柄长按排序，左滑移除（带 3 秒撤销 Snackbar）；列表滚至顶部才把下拉手势移交抽屉 | **加载**：无（本地内存/Room 即时读）；**空**：「队列为空」；**错误**：无 | 无 |
| **10. 设置（含音质选择器）** | 分组列表：`账号与退出`、`音质偏好（Wi-Fi 默认 / 移动默认）`、`流缓存管理（查看占用/上限调节/一键清理）`、`歌词（翻译/罗马音默认）`、`外观与动效（深浅色、封面取色开关、减少动效；第二批接入主题包与装饰开关）`、`关于与开源许可`；**音质选择器**（独立复用 BottomSheet）：标题明确标「仅此曲生效」或「默认偏好」，**首版仅展示 标准(128k) / HQ(320k) / SQ(无损) 三档**（Hi-Res/臻品验证点亮前不在界面显示），逐行显示预估大小与本曲可用性 | **加载**：缓存体积统计时行尾显示「计算中…」；**空**：缓存为 0 B 显示「暂无缓存」；**错误**：切档失败自动恢复旧勾选并提示原因 | `ABOUT_PAGE`（版本号上方 112dp 全身贴纸）；`THEME_PREVIEW`（第二批主题预览样张 64dp 贴纸） |
| **迷你播放条** | 高 64dp，悬浮于 3 Tab 底栏上方；左 44dp 封面、中歌名+歌手、右播放/暂停与队列键、底边 2dp 进度细线；点主体/上拖展开全屏播放，横滑切歌；无播放项时完全隐藏不占位 | 同全屏播放页精简态 | 无 |

#### 5.2 动效清单、帧率预算与降级链（对齐 E6）

- **通用曲线与时长**：入场 `E = cubic-bezier(0.2, 0, 0, 1)`，退出 `X = cubic-bezier(0.4, 0, 1, 1)`，连续手势跟指，松手弹簧 `dampingRatio = 0.88f, stiffness = 400f`。
- **6 类核心动效**：
  1. **底条 ↔ 全屏播放共享元素**：`SharedTransitionLayout` 以 `queueItemId` 配对封面 `sharedElement` 与标题 `sharedBounds`（展开 340ms E / 收起 260ms X）。
  2. **封面取色与沉浸背景**：`Dispatchers.Default` 降采样 64×64 取色并 LRU 缓存；Android 13+（K80 原生支持）用 **AGSL `RuntimeShader`** 单次 Draw Call 绘制低频柔和流动渐变（周期 14s，暂停冻结，切歌 520ms E 淡变）；**严禁整屏实时高斯模糊**（2K 屏单层 1440×3200 RGBA8 约 17.6 MiB，120Hz 读写带宽过高）。
  3. **逐字歌词扫亮**：参考 `YAQMC-Android/.../NativeLyrics.kt` 缓存 `TextLayoutResult`，**仅对当前活动行**使用局部 `drawWithContent` + `clipPath` / 局部 `CompositingStrategy.Offscreen` 渲染扫色；通过 `withFrameNanos` 直推时钟，绝不经 `snapshotFlow` 跳帧。
  4. **K80 120Hz 刷新率保护**：播放页/歌词页前台活跃时通过 `window.attributes.preferredDisplayModeId` 请求 120Hz 档位，防止 HyperOS 自适应刷新率在歌词滚动时锁死 60Hz；退出页面或熄屏立即恢复默认模式并停止帧循环。
  5. **歌单头图折叠**：`NestedScrollConnection` + `Modifier.graphicsLayer` 仅走 Draw 阶段，不触发重组与重测。
  6. **微交互**：按钮按压 80ms 缩至 `0.96f`，队列拖拽 `animateItem()` + 抬升 4dp 轻触觉。
- **帧率预算与三级自动降级链（对齐 E6）**：
  - **预算目标**：K80 Release 包 60Hz（16.67ms/帧）与 120Hz（8.33ms/帧）下，连续 30 次切歌 + 歌词滚动 + 开合播放器，**超时帧（jank）占比 < 1%、无连续 3 帧超时**。
  - **降级链触发与执行**（单向降级，不拖累播放）：
    - **Level 0（全效）**：AGSL 流光背景 + 封面动态取色 + 120Hz 逐字扫色。
    - **Level 1（停背景流动）**：若 E6 实测 AGSL 档超时帧 ≥ 1% 或 GPU 帧时 > 5.0ms 或温升异常，立即停止背景时间流动，降为 **静态双色径向渐变（`drawWithCache` 缓存）**。
    - **Level 2（退静态底色）**：若 Level 1 仍超预算或用户开启系统「减少动效」，关闭封面渐变与共享元素弹性，退回 **静态纯色语义底色 + 短淡入（120ms）**，确保基础播放与歌词时钟零掉帧。

---

### 6. 主题预留（第二批地基）

首版不实现主题编辑器与主题市场，但必须将以下地基写死进 `:feature:ui` 的 `ThemeSpec` 与 `CompositionLocal`，确保第二批上线自定义主题系统及「曳尔沐」示范主题时**零 UI 重构**。

#### 6.1 14 个语义色板 Token 完整清单

所有组件禁止写死色值，全部引用 `ElymsTheme.colors.*`（下表同时给出第二批「曳尔沐」示范主题的浅/深色锚点参考，已核对 sRGB 对比度）：

| 序号 | Token 名称 | 语义用途 | 曳尔沐浅色参考 | 曳尔沐深色参考 | 可读性硬约束 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 1 | `background` | 页面最底层背景 | `#F2F5FC` | `#10182B` | — |
| 2 | `surface` | 浮起容器（底栏、迷你条、抽屉、卡片） | `#FFFFFF` | `#1B2843` | 与 `background` 有可辨层级 |
| 3 | `surfaceVariant` | 输入框底色、次级胶囊、进度条轨道 | `#E3E9F6` | `#263653` | — |
| 4 | `outline` | 分割线、次级按钮描边、弱边框 | `#737F99` | `#899ABB` | — |
| 5 | `onSurface` | 主标题、歌名、正文、高优图标 | `#172341` | `#EEF3FF` | 对 `background`/`surface` ≥ 7.0:1 |
| 6 | `onSurfaceMuted` | 歌手名、时长、副标题、未唱歌词 | `#4A556E` | `#B1BDD7` | 对 `background` ≥ 4.5:1（禁止用过低 alpha 导致对比度跌破 4.5） |
| 7 | `primary` | 主播放键、当前 Tab 激活态、主操作胶囊 | `#233D78` | `#AFC8FF` | 对 `background` ≥ 4.5:1（浅 9.57:1 / 深 10.55:1） |
| 8 | `onPrimary` | `primary` 容器上的文字与图标 | `#FFFFFF` | `#10182B` | 对 `primary` ≥ 4.5:1 |
| 9 | `accent` | 点缀色（心形填色、日期小印、微标） | `#EE96BB` | `#FFA8CC` | 浅底仅 1.98:1，**严禁承载正文**，浅底心形须加 `primary` 轮廓 |
| 10 | `onAccent` | `accent` 徽章上的图标/极短文字 | `#32142B` | `#32142B` | 对 `accent` ≥ 4.5:1（7.65:1） |
| 11 | `lyricHighlight` | 逐字歌词已唱/当前高亮色（曳尔沐专留蓝紫瞳色） | `#5350A4` | `#C4BCFF` | 对 `lyricBackground` ≥ 4.5:1（浅 6.31:1 / 深 10.09:1） |
| 12 | `lyricBackground` | 歌词页无封面取色/降级时的稳定底色 | `#F2F5FC` | `#10182B` | 保证歌词扫色对比度稳定 |
| 13 | `error` | 错误提示条、风控告警、不可播原因强调 | `#A42540` | `#FFB3BB` | 对 `background` ≥ 4.5:1 |
| 14 | `focus` | 键盘/无障碍焦点框与高亮选中边框 | `#233D78` | `#AFC8FF` | 对 `background` ≥ 3.0:1 |

#### 6.2 Decoration Slot 接口预留

```kotlin
enum class DecorationSlotId {
    LOGIN_HERO, EMPTY_PLAYLIST, EMPTY_SEARCH, EMPTY_LIBRARY,
    LOADING_SPLASH, PLAYER_CORNER, ABOUT_PAGE, THEME_PREVIEW
    // 明确不包含 LYRICS（歌词页永久禁用装饰）
}

data class DecorationAssetSpec(
    val slotId: DecorationSlotId,
    val builtinAssetId: String, // 仅限应用内置资源白名单 ID，严禁网络 URL 或任意路径
    val defaultEnabled: Boolean // PLAYER_CORNER 强制 false
)

interface DecorationProvider {
    val globalEnabled: StateFlow<Boolean>
    fun specFor(slotId: DecorationSlotId): DecorationAssetSpec? // 首版返回 null，零占位、零加载
}
```

硬约束：装饰组件设置 `pointerInput` 透传（不消费点击）、`Modifier.clearAndSetSemantics {}`（读屏忽略）、系统「减少动效」开启时禁用微动效、全局关闭优先于分位开关；第二批曳尔沐装饰优先采用静态 WebP（`theme-assets/elyms-chibi/selected/`）+ Compose `graphicsLayer` 微动效（0 KiB 额外位图帧增量）。

#### 6.3 封面动态取色与手动主题优先级关系

解析管线严格按固定优先级执行，且最终对比度校正永远位于最顶层：

```text
1. 确定明暗基底（跟随系统 / 显式浅色 / 显式深色）
2. 逐页显式背景覆盖（第二批独立背景） > 手动锁定主题色 > 开启的封面动态取色（仅作用于播放页/歌词页/日推头图） > 当前预设主题默认值
3. 最终可读性校正守卫（若前景色对计算后背景色对比度 < 4.5:1，自动叠加 Scrim 遮罩或回退安全文字色，优先于一切自定义配置）
```

---

### 7. 错误与异常状态处理矩阵

| 异常场景 | 识别依据 | 用户可见表现 | 系统处理动作 |
| :--- | :--- | :--- | :--- |
| **试听片段（严禁当完整播放）** | 优先级：① 服务端返回 `preview` 标记或 `RS02*.mp3` 文件名；② `try_begin`/`try_end` 明确为片段；③ 长歌（标称 ≥ 90s）实际解码时长约 30s/60s 且存在矛盾（短歌 ≤ 65s 不误判） | 进度条高亮试听区间并显示「**仅试听 · 30秒（无完整版权益）**」徽章；默认需用户手动点播或自动按试听长度停播，**绝不显示 SQ/HQ 完整徽章** | 标记 `PreviewInfo`；禁止写入完整流缓存与本地正常播放历史；队列连播时若开启「自动跳过仅试听」则跳下一首 |
| **权益不足 / 无此档位** | 曲目元数据 `size_flac == 0` 明确缺失，或单档 `GetEVkey`/`GetVkey` 返回空 `purl`；地区/整曲版权明确拒绝码 | 单档降级成功时轻提示「已播 HQ · 此曲暂无 SQ」；整曲无权/地区拒绝时该行灰显并标「当前账号暂无播放权限 / 版权受限」 | 单档无源按 `SQ → HQ → 标准` 每档最多试一次；**地区或整曲版权拒绝立即停止降档，不绕地区、不换出口、不降档冒充** |
| **登录过期与风控** | 业务码 `1000 / 104400 / 104401`（过期）；`20279`（设备数超限）；`20277/20278/20450`（受限）；`104604`（频控） | 过期刷新失败：顶栏弹出非阻断横幅「登录已过期，点此重新登录」；`20279` 提示「登录设备数达上限，请先在官方 QQ 音乐设备管理移除旧设备」；频控提示「操作频繁，请稍后再试」 | 过期先走单飞刷新（有刷新材料才刷一次，成功仅重放幂等读）；遇 `20279`/受限/挑战**立即停止一切自动重试**；保留已读公开推荐与原有效本地快照 |
| **网络异常 / 切网 / 短链过期** | `IOException`、`SocketTimeoutException`、CDN 返回 HTTP 403/410（短链过期） | 播放中缓冲超时显示「网络连接异常，点此重试」；无网状态显示离线提示条 | 短链 403/410 触发同档位重新取址 1 次并从当前位置续接；弱网指数退避最多 2 次；Wi-Fi 切移动不中断当前曲目，下一首按移动偏好生效 |
| **FFI 解密失败** | `ekey_decrypt` 返回错误、派生密钥长度异常、JNI 抛出原生错误码或 `FlacExtractor` 解码头部校验失败（`ParserException`） | 播放页弹出错误条「加密音频解码异常，已尝试切换普通流 / 请跳过此曲」，不崩溃 | 立即释放 Rust `handle` 并清零内存；同一曲自动尝试一次明文候选（`F000` / `M800`）；记录脱敏诊断事件（含档位/容器/错误码，严禁记 `ekey` 与 URL） |
| **接口协议变更** | JSON 反序列化缺关键字段、未知业务错误码（如 `104003`——**仅说明该次该档未拿到链接，严禁误判为无权益或签名过期**）、HTTP 400/5xx 激增 | 单曲提示「该档暂不可用」；若同一接口连续 3 次结构解析失败，提示「接口响应异常，可能上游协议已变更」 | 未知错误码保留 `Unknown(code)` 分类；单模块熔断防雪崩；本地保存脱敏字段结构摘要（不含凭据）辅助排查；若核心登录接口大面积失效则评估触发备选路线 B |

---

### 8. 许可证边界与合规策略

经直接核验 `/opt/orca-trial/qqmusic-discuss/refs/` 下各仓库 `LICENSE` 与 `THIRD_PARTY_NOTICES.md`，各参考项目许可证与使用边界如下：

| 参考项目 | 许可证类型（核验依据） | 本项目可借 / 不可借 | 备注与保守做法 |
| :--- | :--- | :--- | :--- |
| **YAQMC** | `GPL-3.0-or-later`（`refs/YAQMC/LICENSE`） | **可借**：公开协议文档知识与架构经验；**不可借**：禁止复制其 Rust/TS 源码进非 GPL 代码库 | 若进入路线 C 兜底，则整仓须遵守 GPL-3.0-or-later 与 `CORRESPONDING_SOURCE_POLICY.md` |
| **YAQMC-Android** | `GPL-3.0-or-later` + 依赖 `amll-android`（`AGPL-3.0-only`）（`refs/YAQMC-Android/THIRD_PARTY_NOTICES.md:24-28`） | **不可借**：严禁复制其 UI 与歌词依赖（避免背负 AGPL-3.0 叠加债务） | 仅在 E4 彻底失败触发路线 C 兜底时作为整 fork 目标，且需剔除或单独履约 `amll-android` |
| **amll-android** | `AGPL-3.0-only`（同上） | **完全不可借** | 本项目歌词渲染纯自研 Compose `Canvas`/`TextLayoutResult`，零接触 `amll-android` |
| **qm-api-rs**（`YAQMC/qm-api-rs`，crate `qqmusic-api`） | **未在本快照直接核实（待法务级核实）**；`refs/YAQMC/THIRD_PARTY_NOTICES.md` 载明其 QMC 算法独立改写自 MIT 协议的 `QMCDecode`，但 `YAQMC/docs/ci.md:114` 将其打包进 GPLv3 对应源码归档 | **首版通过 Rust FFI 引入其解密部分**（遵循 `DECISION.md`）；工程初始化拉取 `qm-api-rs` 时第一件事即核对根目录 `LICENSE` | **保守做法**：按其可能为 `GPL-3.0` 处理——在当前「私有仓库、银拾个人自用、不对外分发」前提下，不触发 GPL 分发义务；若未来计划公开分发 APK，须先核实 `qm-api-rs` 许可，若确为 GPL-3.0 则要么整 App 开源为 GPL-3.0，要么通过预留的 `StreamDecryptorFactory` 位替换为净室 MIT/Apache-2.0 实现 |
| **QMCDecode** | `MIT`（`refs/YAQMC/THIRD_PARTY_NOTICES.md:94-119`） | 仅作为 `qm-api-rs` 的上游来源记录，分发时保留版权声明 | 属宽松许可 |
| **QMusicWatch** | `Apache-2.0`（`refs/QMusicWatch/LICENSE`） | **可借**：`QqQrcDecoder.kt` 思路、`SessionVault.kt` 退避思路、`MediaSessionService` 架构（保留 Apache-2.0 归属声明）；**不可借**：其扫码私有闭源服务端不可用 | 商用/自用均友好，无传染性 |
| **qq-music-api-yakult** | `MIT`（`refs/qq-music-api-yakult/LICENSE`） | **可借**：协议实测结论（如日推目录 `202`、私单 `dirShow=2`、`RS02` 试听识别）；备选路线 B 启用时可直接部署为独立 Node 网关服务 | MIT 宽松许可，且 HTTP 进程隔离不传染客户端 |
| **QQMusicApi (L-1124)** | `GPL-3.0`（`refs/QQMusicApi/LICENSE`） | **不可部署、不可复制源码**（其 Python 网关已因明文 SQLite 被 `DECISION.md` 永久排除；仅参考公开 CGI 接口名映射） | 严禁把 Python 源码直译复制进 Kotlin |
| **mygo-music-qqmusic** | `AGPL-3.0`（`refs/mygo-music-qqmusic/LICENSE`） | **严禁复制或改写其源码**；仅参考 README 公开测试现象（如相册识别限制） | 零代码复用 |

- **FFI 引入方式对许可证义务的影响**：
  - 将 `qm-api-rs` 编译为 `libelyms_qmc_ffi.so` 并通过 JNI 加载到 Android App 同一进程地址空间，在 FSF 解释中通常被视为构成单一衍生作品（Combined Work），不能借由 JNI 动态链接规避 GPL 传染（**待法务级核实**）。
  - **本项目保守执行口径**：私有自用阶段合规无阻；在仓库内维护 `THIRD_PARTY_NOTICES.md` 记录精确 commit SHA 与许可声明；始终保持 `:core:decrypt` 接口隔离，保留未来如需公开发布时的平滑替换退路。

---

## 第二部分 实现方案

### 9. 分阶段里程碑（严格对齐 E2 → E7 验证顺序）

里程碑严格按 `DECISION.md` 规定的 **E2 → E3 → E4 → E5 → E6 → E7** 顺序推进，前一验证门未通过前，禁止跳过进入下一阶段 UI 精修。明确不做清单里的任何功能均不进入任何阶段。

| 阶段 | 对齐实验 | 核心目标 | 交付物 | 可判定验收标准（含证据形式） | 不通过时的处理 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **M0 工程初始化与 CI** | 准备 | 搭建 Gradle 多模块脚手架、GitHub Actions 构建与签名流水线、Rust `cargo-ndk` `arm64-v8a` 交叉编译打通 | 可编译空壳 APK（Debug + Secrets 签名 Release 干跑） | GitHub Actions 绿色通过，产出可安装至 K80 的 `arm64-v8a` APK，SHA-256 签名指纹匹配 `30:46:A8:...:9E:7B` | 修复 CI/NDK 工具链直至首包绿灯，不进入业务开发 |
| **M1 登录与私库闭环** | **E2** | 打通纯 Kotlin 内嵌 OAuth（同机回跳）+ QQ 音乐 App 扫码兜底 + Keystore 账号代次隔离 + 个人私单/我喜欢真读 | `:core:storage`、`:core:source`（登录+签名+私库）、最小登录/歌单调试屏 | K80 真机完成：① OAuth 或扫码成功登录本人账号；② 拉取到本人**不公开歌单（`dirShow=2`）**与「我喜欢」列表，首尾曲与数量与官方 App 一致；③ 杀进程重启保持登录态；④ 登出后无法读取旧库。**证据**：K80 录屏 + 脱敏日志（记录代次、曲数、耗时，不含 Cookie） | 若 OAuth 与全部本地扫码通道在 K80 均受阻（连续 2 天排查无解），**触发备选路线 B**（部署韩国机 Node 版 yakult 网关承接登录与目录） |
| **M2 加密实播与 FFI 解密真机验证** | **E3 + E4** | 打通 `GetEVkey`/`GetVkey` 取源、`RustQmcDecryptor` JNI 桥接、Media3 `QmcDecryptingDataSource` + 密文 `SimpleCache`；完成会员歌加密实播与随机定位 | `:core:decrypt`（Rust FFI `.so`）、`:core:playback` 核心流链路、最小播放验证屏 | **必须同时具备三层证据**（地址 / 解码 / K80 实播）：选取 **5 首权益内加密下发（`F0M0.mflac`）会员歌 + 2 首明文歌 + 1 首仅试听曲**，在 K80 上全部满足：① 拿到 URL+ekey 并成功解码；② 连续播放超过 45 秒（越过 30s 试听点）；③ 每首执行 3 次随机 seek（头/中/尾）均在 800ms 内出声且无爆音花音；④ 自然播至结尾触发切歌；⑤ 试听曲准确识别并标「仅试听」；⑥ 查验缓存目录确认为原始密文（无明文 FLAC 头 `fLaC`）。**证据**：K80 录屏 + 缓存文件前 16 字节 hex 脱敏快照 + 播放状态日志 | **触发路线 C 兜底（具体判定与动作见 9.1 节）**，不回头自研 Kotlin 解密 |
| **M3 后台播放、系统控制与逐字歌词** | **E5** | 补齐 `MediaSessionService` 完整后台行为、队列持久化与 `queueItemId`、QRC 逐字歌词解密解析与音质自适应/切档续接 | `:core:lyric`、完整 `:core:playback`、切档续接与队列存储 | K80 真机连续测试 60 分钟，100% 通过：① 锁屏续播不断流；② 通知栏/锁屏/蓝牙耳机切歌与暂停响应正常；③ 来电/微信语音打断后暂停、结束后按焦点恢复；④ 拔出有线/断开蓝牙耳机立即暂停；⑤ 熄屏长播 ≥ 45 分钟无系统杀后台；⑥ 手动切档（SQ↔HQ）续接偏差 ≤ 200ms。**证据**：K80 验收清单勾选 + `adb logcat` 脱敏焦点/状态日志 | 排查前台服务通知类型（`mediaPlayback`）、WakeLock/WifiLock 与 HyperOS 电池白名单策略；若底层播放栈仍不可控则评估路线 C 的 `CorePlayer` |
| **M4 完整 UI、动效帧率与首版发布** | **E6** | 完成 10 屏 Compose UI + 迷你条 + 14 色板 token 与可空 `DecorationSlot` 预留 + 封面沉浸背景与降级链；发布 `v0.1.0` | 完整 `:feature:ui`、Release APK（tag `v0.1.0`） | K80 Release 包 60Hz 与 120Hz 下分别执行 30 次切歌 + 歌词滚动 + 开合播放器，Perfetto/FrameTimeline 记录：**超时帧 < 1%、无连续 3 帧超时**；首版功能全走查无崩溃，设置页音质上限仅到 SQ，歌单全只读。**证据**：Perfetto 帧率统计截图 + 全 10 屏真机截图 | 严格按 5.2 节降级链执行（先停 AGSL 流动 → 再退静态底色），**绝不拖延首版发布** |
| **M5 写回验证与第二批扩展（后置）** | **E7** | 独立验证单曲心形写回回读；上线自定义主题系统与「曳尔沐」示范主题（色板 + Q 版装饰） | 单曲心形写回（若 E7 通过）、主题引擎 + 曳尔沐主题 | E7：在测试歌单/我喜欢执行 10 次喜欢/取消喜欢（含超时模拟），每次写后回读与官方 App 100% 一致且零误改其他曲目。**证据**：双向对照录屏与脱敏日志 | E7 不通过则维持首版只读，不阻断第二批主题系统上线 |

#### 9.1 E4 不通过触发路线 C 的具体判定条件与切换动作

- **宣布人与决策机制**：由**银拾（项目所有者）**在审阅 K80 真机 E4 验收证据包后正式宣布触发（助手/开发者只提交证据与建议，不擅自切路线）。
- **硬性触发条件（满足任一条即判定 E4 不通过）**：
  1. 在 K80（ARM64）上，经 2 个工作日专项排查后，`libelyms_qmc_ffi.so` 与 Media3 `QmcDecryptingDataSource` 桥接仍无法使 5 首加密会员测试曲全部完成「越过试听点 + 随机 seek + 自然播完」（例如出现无法修复的 FLAC 帧对齐崩溃、Range 偏移错乱、缓存续接死锁或 JNI 内存崩溃）；
  2. 或同一测试集在 `YAQMC` 桌面/Rust Core 可完整解码定位，但 Media3 桥接层耗时/兼容性问题导致评估修复工期超过 5 人日。
- **切换动作（不回头自研解密）**：
  1. 冻结当前 `:core:decrypt` 与 `:core:playback` 的 Media3 桥接分支（打 tag `archive/route-a-ffi-e4-failed`）；
  2. 保留已通过 E2 的 UI 规格、主题 token 与产品需求文档，切换至 **路线 C**：基于 `YAQMC-Android` 仓库创建私有 fork 分支，保留其 Rust Core 播放引擎与 `qm-api-rs` 解密链；
  3. 立即剥离 `amll-android`（AGPL-3.0）依赖并替换为自研 Compose 歌词组件，再按第 5 节规格逐步替换其 UI 为 Elyms Music 合成版界面；
  4. 同步在仓库补齐 `GPL-3.0-or-later` 依赖与源码归档台账（若始终仅私人自用不分发则仅作内部台账）。

---

### 10. 任务拆分与依赖顺序

任务按「一人可独立领取并自测提交」的粒度拆分，标注前置依赖与关键路径（标记 `★` 为关键路径）：

| 任务 ID | 任务名称 | 所属阶段 | 前置依赖 | 交付边界 |
| :--- | :--- | :--- | :--- | :--- |
| **T01 ★** | Gradle 多模块脚手架 + GitHub Actions（Debug/Release 签名 + `cargo-ndk`） | M0 | 无 | 可绿灯产出签名空壳 APK |
| **T02 ★** | `:core:domain` 领域模型、错误分类与 6 大核心接口定义 | M0 | T01 | 接口编译通过 + 单元测试 |
| **T03 ★** | `:core:storage` Keystore 凭据库 + 账号代次隔离 + Room 全部表结构 | M1 | T02 | 加密/代次切换/CAS 轮换单测通过 |
| **T04 ★** | `:core:source` HTTP 基础层、`zzc` 单点签名模块与脱敏契约测试集 | M1 | T02 | 签名向量与契约解析单测通过 |
| **T05 ★** | 登录闭环实现：受限 OAuth WebView + QQ 音乐 App MQTT 扫码兜底 + 单飞刷新 | M1 | T03, T04 | K80 完成 E2 验收（含私单/我喜欢真读） |
| **T06** | 目录只读接口：每日推荐（目录 202）、推荐歌单/歌曲、搜索四类+建议、歌单/歌手/专辑详情 | M1/M2 | T04, T05 | 脱敏响应解析单测 + 真机拉取验证 |
| **T07 ★** | `:core:decrypt` Rust FFI 封装 crate（`qm-api-rs` 3 函数 JNI 桥接）+ `arm64-v8a` `.so` 编译 | M2 | T01, T02 | JVM/真机已知 QMC2 样本解密单测通过 |
| **T08 ★** | `:core:source` 取址与音质自适应（`GetEVkey`/`GetVkey`、SQ→HQ→标准降档、试听三层识别） | M2 | T04, T05 | 降档与试听识别单测通过 |
| **T09 ★** | `:core:playback` `QmcDecryptingDataSource` + 密文 `SimpleCache` + ExoPlayer 引擎衔接 | M2 | T07, T08, T03 | K80 完成 E3 + E4 验收 |
| **T10 ★** | `:core:playback` `MediaSessionService`、音频焦点、蓝牙/锁屏控制、队列独立 ID 与切档续接 | M3 | T09 | K80 完成 E5 60 分钟长播验收 |
| **T11** | `:core:lyric` QRC 3DES + 有界 zlib 解密、逐字/LRC 解析与 Room 缓存 | M3 | T04, T03 | QRC/LRC/异常大包 OOM 防护单测通过 |
| **T12 ★** | `:feature:ui` 主题地基（14 token + 可空 `DecorationSlot`）+ 3 Tab 导航壳 + 迷你播放条 | M4 | T02, T10 | 壳子可跑、主题切换零硬编码色值 |
| **T13** | `:feature:ui` 登录页 + 推荐首屏 + 搜索页 + 我的音乐库 + 歌单/歌手/专辑落地页 | M4 | T06, T12 | 7 屏三态完整、私库只读 |
| **T14 ★** | `:feature:ui` 全屏播放页（封面取色 + AGSL/降级链）+ 歌词页（`withFrameNanos`）+ 队列抽屉 + 设置/音质选择器 | M4 | T10, T11, T12 | K80 完成 E6 帧率验收与 `v0.1.0` 发布 |
| **T15** | E7 单曲心形写回验证与回读校验（后置，验证通过才开放开关） | M5 | T14 | E7 真机 10 次对照验收 |
| **T16** | 第二批：自定义主题系统 + 曳尔沐示范主题（接入 `theme-assets/elyms-chibi/selected/`） | M5 | T14 | 浅/深色对比度复测 + 装饰开关全校验 |

**关键路径**：`T01 → T02 → T03/T04 → T05(E2) → T07/T08 → T09(E3+E4) → T10(E5) → T12 → T14(E6)`。

---

### 11. 工作量估算与首轮差异对照

按 **1 名熟悉 Kotlin/Compose 的开发者**（兼顾基本 Rust/JNI 编译配置，以全职等效人日计，1 人周 = 5 人日）估算：

| 阶段 | 包含任务 | 估算区间（人日） | 估算依据与最大不确定项 |
| :--- | :--- | :--- | :--- |
| **M0 脚手架与 CI** | T01, T02 | **2–3 人日** | Gradle 多模块与 GitHub Actions 成熟；主要耗时在 Actions 中配置 Rust `cargo-ndk` + Android NDK 缓存 |
| **M1 登录与私库 (E2)** | T03, T04, T05, T06 | **10–15 人日** | 参考 `OAuthActivity.kt`（643 行）与 `login.py`（737 行）；**最大不确定项**：K80 同机 OAuth 回跳与 QQ 音乐 App MQTT 扫码是否触发滑块或 `20279` 风控 |
| **M2 加密实播与 FFI (E3+E4)** | T07, T08, T09 | **7–11 人日** | Rust 侧仅封装 3 个无状态偏移解密函数（约 150 行 Rust + 150 行 Kotlin `BaseDataSource`），但需留足真机 `Range`/seek/缓存边界回归时间；**最大不确定项**：`qm-api-rs` 在 `aarch64-linux-android` 交叉编译依赖冲突及加密流真机 seek 边界 |
| **M3 后台控制与歌词 (E5)** | T10, T11 | **7–10 人日** | Media3 `MediaSessionService` 相对标准，但 HyperOS 后台保活、切档 ≤200ms 续接与 QRC 异常边界需要真机反复回归 |
| **M4 10 屏 UI 与帧率 (E6)** | T12, T13, T14 | **12–16 人日** | 10 屏三态 + 逐字歌词 `withFrameNanos` 渲染 + 封面取色 AGSL 降级链与 K80 120Hz 调优 |
| **首版合计（M0–M4）** | **T01–T14** | **38–55 人日（约 7.5–11 人周）** | 若 E4 触发路线 C 兜底，M2 后工期转为 `YAQMC-Android` 裁剪与 UI 替换（另计 25–40 人日） |
| **M5 第二批（后置）** | T15, T16 | **6–10 人日** | E7 单曲写回验证 2–3 人日；主题系统与曳尔沐示范主题 4–7 人日 |

- **与首轮提案成本估算的差异说明**：
  - 首轮 Codex 估「路线 A 最小验收场景 4–7 周（不含完整 UI）」，agy 估「路线 D 总计 4–6 周（解密仅 3–5 天）」。
  - 本轮首版总计 **7.5–11 人周（38–55 人日）**高于首轮 agy 乐观值，主要因为：① 采纳了互评修正，将登录与刷新从 4–5 天调实至 2–3 人周；② 包含了完整 10 屏 UI、14 token 地基、K80 120Hz 帧率调优与 E2–E6 真机证据闭环；③ 引入 Rust FFI 虽然免去了自研解密算法的风险，但增加了 2–3 人日的 `cargo-ndk` CI 与 JNI 联调开销。

---

### 12. GitHub Actions 工作流设计

> **落地时序说明（严守 `DECISION.md`）**：本节 YAML 草案仅作设计文档，**绝不提前写入当前尚无 Gradle 工程的仓库**；待 M0 工程脚手架初始化时随 `gradlew` 一并提交至 `.github/workflows/android-ci.yml`。所有构建统一在 GitHub Actions 执行，不在助手 VM/服务器跑 Gradle。

#### 12.1 触发条件、Job 划分与门控

1. **触发条件**：
   - `push`（`main` 分支）与 `pull_request`：运行 `build-and-test`（Rust `cargo-ndk` 编译 `arm64-v8a` `.so` + Gradle 单元测试 + `assembleDebug`）。
   - `push` 标签 `v*.*.*`（如 `v0.1.0`）：在 `build-and-test` 全部绿灯通过后，才门控触发 `release` Job，使用 4 个钉死 Secrets 签名并发布 GitHub Release（标记为私有仓内部 Release）。
2. **四个钉死签名 Secrets（严禁改名或另建）**：
   - `ANDROID_KEYSTORE_BASE64`（PKCS12 keystore Base64，别名固定 `elyms-music`）
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`（值 `elyms-music`）
   - `ANDROID_KEY_PASSWORD`
3. **产物命名与保留策略**：
   - Debug 构建产物：`elyms-music-debug-${GITHUB_SHA::7}.apk`，Actions Artifact 保留 **14 天**。
   - Release 产物：`elyms-music-${TAG_NAME}-arm64-v8a.apk` 与 `SHA256SUMS.txt`，随 GitHub Release 长期保留；构建结束立即 `shred -u` 清理临时解码的 keystore 文件，绝不打印或上传任何签名材料。

#### 12.2 工作流 YAML 骨架草案（M0 落地参考）

```yaml
name: Android CI & Release

on:
  push:
    branches: [main]
    tags: ['v*.*.*']
  pull_request:
    branches: [main]

permissions:
  contents: write

jobs:
  build-and-test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - name: Setup JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'

      - name: Setup Rust & Android NDK target (arm64-v8a)
        uses: dtolnay/rust-toolchain@stable
        with:
          targets: aarch64-linux-android

      - name: Cache Cargo & Gradle
        uses: actions/cache@v4
        with:
          path: |
            ~/.cargo/registry
            ~/.cargo/git
            rust/target
            ~/.gradle/caches
            ~/.gradle/wrapper
          key: ${{ runner.os }}-build-${{ hashFiles('**/Cargo.lock', '**/*.gradle.kts', '**/libs.versions.toml') }}

      - name: Build Rust FFI (arm64-v8a)
        run: |
          cargo install cargo-ndk --locked
          cargo ndk -t arm64-v8a -o core/decrypt/src/main/jniLibs build --manifest-path rust/elyms-qmc-ffi/Cargo.toml --release

      - name: Run Unit Tests & Assemble Debug
        run: ./gradlew testDebugUnitTest assembleDebug --no-daemon

      - name: Upload Debug APK
        uses: actions/upload-artifact@v4
        with:
          name: elyms-music-debug-${{ github.sha }}
          path: app/build/outputs/apk/debug/*.apk
          retention-days: 14

  release:
    needs: build-and-test
    if: startsWith(github.ref, 'refs/tags/v')
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: dtolnay/rust-toolchain@stable
        with:
          targets: aarch64-linux-android

      - name: Build Rust FFI (arm64-v8a)
        run: |
          cargo install cargo-ndk --locked
          cargo ndk -t arm64-v8a -o core/decrypt/src/main/jniLibs build --manifest-path rust/elyms-qmc-ffi/Cargo.toml --release

      - name: Decode Keystore & Assemble Signed Release
        env:
          ANDROID_KEYSTORE_BASE64: ${{ secrets.ANDROID_KEYSTORE_BASE64 }}
          ANDROID_KEYSTORE_PASSWORD: ${{ secrets.ANDROID_KEYSTORE_PASSWORD }}
          ANDROID_KEY_ALIAS: ${{ secrets.ANDROID_KEY_ALIAS }}
          ANDROID_KEY_PASSWORD: ${{ secrets.ANDROID_KEY_PASSWORD }}
        run: |
          echo "$ANDROID_KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/elyms-release.p12"
          ./gradlew assembleRelease --no-daemon \
            -Pandroid.injected.signing.store.file="$RUNNER_TEMP/elyms-release.p12" \
            -Pandroid.injected.signing.store.password="$ANDROID_KEYSTORE_PASSWORD" \
            -Pandroid.injected.signing.key.alias="$ANDROID_KEY_ALIAS" \
            -Pandroid.injected.signing.key.password="$ANDROID_KEY_PASSWORD"
          rm -f "$RUNNER_TEMP/elyms-release.p12"

      - name: Publish Release
        uses: softprops/action-gh-release@v2
        with:
          files: app/build/outputs/apk/release/*.apk
```

---

### 13. 仓库脚手架步骤（仅规划，当前不初始化）

#### 13.1 工程参数建议

- **包名（`applicationId`）**：建议 `moe.elyms.music`（若银拾偏好统一前缀且已有 `elyms-reader` 命名习惯，则保持与 `elyms-reader` 同域前缀，见第 15 节待裁决）；理由：短小、避免与官方包名冲突、与项目名 Elyms Music 一致。
- **SDK 版本**：
  - `minSdk = 29`（Android 10）：覆盖现代 Android Keystore AES-GCM、Scoped Storage 与系统深色模式，且无需兼容古老 WebView 与音频焦点分支。
  - `targetSdk = 35` / `compileSdk = 35`（Android 15）：原生支持预测性返回手势、前台服务 `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK` 规范与 K80 HyperOS 120Hz 调度。
- **ABI 过滤**：首版 `ndk.abiFilters += "arm64-v8a"`，仅编 ARM64，缩短 Actions 编译时间并减半 APK 体积。

#### 13.2 目录结构（与第 1 节、第 9 节模块一一对应）

```text
elyms-music/
├── DECISION.md / README.md / AGENTS.md   # 既有顶层文档不动
├── theme-assets/elyms-chibi/             # 既有曳尔沐素材（第二批按需挑图入 res/drawable-nodpi）
├── .github/workflows/android-ci.yml      # M0 随脚手架落地
├── gradle/libs.versions.toml             # 集中版本目录（Kotlin/Compose BOM/Media3/Room/OkHttp）
├── settings.gradle.kts / build.gradle.kts
├── app/                                  # 组装壳、DI、Application、Manifest
├── core/
│   ├── domain/                           # 领域模型与 6 大接口
│   ├── storage/                          # Keystore 凭据库、Room、DataStore
│   ├── source/                           # 纯 Kotlin 直连协议、签名、OAuth/扫码
│   ├── decrypt/                          # StreamDecryptor 接口 + JNI 包装 + jniLibs/arm64-v8a
│   ├── playback/                         # Media3 ExoPlayer + QmcDecryptingDataSource + Service
│   └── lyric/                            # QRC/LRC 解密与解析
├── feature/
│   └── ui/                               # 10 屏 Compose UI + 14 Token 主题地基 + DecorationSlot
└── rust/
    └── elyms-qmc-ffi/                    # 极薄 Cargo crate（依赖锁定 rev 的 qm-api-rs）
```

#### 13.3 从当前仓库到可构建工程的 6 步初始化清单

1. **创建 Gradle 根配置与版本目录**：新增 `settings.gradle.kts`、`build.gradle.kts`、`gradle.properties`、`gradle/libs.versions.toml` 与 Gradle Wrapper（`gradlew`）。
2. **创建 7 个 Android/Kotlin 模块骨架**：按上表建立 `:app`、`:core:*`、`:feature:ui` 的 `build.gradle.kts` 与空 `AndroidManifest.xml`，配置 `android:allowBackup="false"` 与 `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`。
3. **初始化 `rust/elyms-qmc-ffi/`**：写入 `Cargo.toml`（锁定 `qm-api-rs` 精确 git commit SHA，开启 `crate-type = ["cdylib"]`）与 3 个 `extern "C"` JNI 导出函数骨架，生成 `Cargo.lock` 并核实 `qm-api-rs/LICENSE`。
4. **落地 `.gitignore` 安全红线**：明确忽略 `*.p12`、`*.jks`、`*.keystore`、`local.properties`、`*.mflac`、`*.flac`、`*.mp3`、`*cookie*`、`*musickey*`。
5. **落地 `.github/workflows/android-ci.yml`**：推送至 GitHub 触发首跑，验证 Actions 绿灯产出可安装 Debug APK；打测试 tag 或手动验证签名指纹一致性。
6. **本地开发与 K80 真机调试约定**：
   - 不在助手 VM/服务器跑 Gradle；代码改动推 GitHub 由 Actions 出包，或由银拾在本地电脑直接编译安装至 K80。
   - K80 通过 USB/无线 ADB 安装 APK，验收时使用 `adb logcat -s ElymsAuth ElymsPlay ElymsDecrypt` 采集脱敏日志（代码层保证日志脱敏过滤器默认开启，绝不输出 Cookie、`musickey`、带票 URL、`ekey`）。

---

### 14. 风险清单与兜底触发条件

| 风险项 | 概率 | 影响 | 预防与应对策略 | 触发信号 |
| :--- | :--- | :--- | :--- | :--- |
| **FFI 桥接（播放时钟/Range/seek/缓存衔接）** | 中 | 高 | Rust 仅做无状态偏移解密，Media3 独占时钟与 HTTP Range/Cache；M2 优先用 5 首加密会员歌在 K80 跑 E4 | E4 真机出现无法修复的 seek 错位、爆音、JNI 崩溃或缓存死锁 |
| **协议签名与接口变更** | 中–高 | 高 | `zzc` 签名与 CGI 映射集中在 `:core:source` 单点；保存脱敏契约测试集；未知错误码保留 `Unknown` 不误判 | 连续 3 次接口解析失败或全量取源返回非预期协议错误 |
| **登录风控（`20279` / 滑块 / 频控）** | 中 | 高 | 持久化固定本机 `GUID/QIMEI`；受限 WebView 零篡改；遇挑战/频控立即停重试；保留 QQ 音乐 App 扫码兜底 | OAuth 与本地扫码在 K80 均连续受阻超过 2 个工作日 |
| **凭据与密钥安全泄露** | 低 | 极高 | Keystore AES-GCM + AAD；`ekey` 仅驻内存并用后清零；密文缓存不落明文；`.gitignore` 与日志脱敏双保险 | 任何日志/崩溃包/缓存目录检出明文凭据、URL 或 `fLaC` 头（P0 阻断发布） |
| **许可证传染（`qm-api-rs` / 路线 C）** | 中 | 中（自用低 / 分发高） | 保持私有仓个人自用；初始化即核验 `qm-api-rs/LICENSE`；维护 `THIRD_PARTY_NOTICES.md`；预留 `StreamDecryptorFactory` 替换位 | 计划对外公开分发 APK 且 `qm-api-rs` 确认为 GPL-3.0 |
| **单人维护可持续性** | 中 | 中 | 首版严格砍掉所有不做项与写回；只维护一条生产链路；版本锁死依赖不追新 | 单次上游小变动维护耗时超过 2 人日 |

#### 路线 C（整 Fork `YAQMC-Android`）触发条件

当且仅当 **E4（解密真机验证）不通过** 时触发：在 REDMI K80（ARM64）上，经过 2 个工作日排查，主路线 A + Rust FFI 桥接仍无法让 5 首加密下发（`F0M0.mflac`）会员测试曲全部完成「越过 30s 试听点 + 随机 seek + 自然播完」，或修复 Media3 桥接层的评估代价超过 5 人日。触发后由银拾宣布冻结当前播放/解密桥接分支，整 fork `YAQMC-Android` 复用其 Rust Core 播放引擎（不回头自研 Kotlin 解密），同时立即剥离 `amll-android`（AGPL-3.0）并保留本方案的 UI 与主题设计。

#### 备选路线 B（Node 版 yakult 网关）触发条件

当且仅当 **E2（登录闭环）在主路线 A 真机受阻** 时触发：在 REDMI K80 上，内嵌 OAuth 同机回跳与 QQ 音乐 App MQTT 扫码、QQ/微信扫码均因协议变更或客户端风控无法完成登录闭环（连续 2 个工作日无解）。触发后仅部署 **Node 版 `qq-music-api-yakult`**（MIT 许可，必须配齐 `QQ_SESSION_SECRET` 与加密设备卷，强制 HTTPS + 单用户客户端鉴权，**永久排除 L-1124 Python 网关**），App 侧仅将 `:core:source` 切换为 `RemoteGatewayBackend` 实现，不改 UI 与播放层；上线前须在韩国出口用本人账号验证无地区版权变灰，若出口触发地区变灰则立即撤下该部署。

---

## 附节

### 15. 冲突与待裁决

以下事项为本稿细化过程中发现的「`DECISION.md` 未明确覆盖但开工前必定的问题」或「与首轮另一家提案可能存在分歧的点」，**本稿均未自行变更定版，全部标记为待用户裁决**：

1. **`qm-api-rs` 仓库自身许可证尚未在本快照直接核实（开工前必核）**
   - **说明**：`refs/` 未克隆 `YAQMC/qm-api-rs`，其根目录 `LICENSE` 未能直接读取（仅知其 QMC 算法改写自 MIT 的 `QMCDecode`，且 YAQMC 将其打入 GPLv3 源码归档）。
   - **建议与理由**：在 M0 初始化拉取 `qm-api-rs` 时第一时间核对 `LICENSE`；只要本仓库保持私有、仅银拾个人自用不对外分发，即使其为 GPL-3.0 也不触发分发义务；若未来有公开发布计划，需提前决定是整 App 走 GPL-3.0 还是走预留的 `StreamDecryptorFactory` 替换。**（待用户裁决，本稿未自行变更定版）**
2. **Android 包名（`applicationId`）与 `elyms-reader` 的命名一致性**
   - **说明**：`DECISION.md` 定名项目为 Elyms Music，但未指定精确 `applicationId`（涉及 Android Keystore AAD 绑定与后续覆盖安装升级，首版发布后不可更改）。
   - **建议与理由**：建议采用 `moe.elyms.music`（或与 `elyms-reader` 保持同一反转域名后缀，如 `com.elyms.music`），由银拾在 M0 前拍板。**（待用户裁决，本稿未自行变更定版）**
3. **E3 与 E4 的执行合并关系**
   - **说明**：`DECISION.md` 将验证顺序写为「E2 → E3 会员歌加密实播 → E4 解密真机验证」。由于取消 E1 后默认按加密下发（`F0M0.mflac`）设计，E3「默认用加密下发的会员歌做测试集」在物理上必须依赖 E4 的 Rust FFI 解密链已经跑通才能完成 K80 实播。
   - **建议与理由**：在逻辑验收上仍保留 E3（业务取源 + 试听边界 + 完整实播）与 E4（FFI 解密链 + ARM64 定位性能）两张独立检查表，但在工程里程碑上合并进 M2 同步联调验收，避免出现「先无解密去测加密实播」的逻辑死循环。**（待用户裁决，本稿未自行变更定版）**
4. **缓存容量默认上限（2 GiB vs 4 GiB）与 `minSdk`（29 vs 31）**
   - **说明**：首轮 Codex 建议流缓存默认上限 2 GiB，agy 曾建议 4 GiB；同时 Android 13+（API 33）才支持 AGSL `RuntimeShader`，`minSdk = 29` 需保留双层渐变降级代码（约 40 行），若直接定 `minSdk = 33`（仅针对 K80 等新机自用）可进一步精简兼容分支。
   - **建议与理由**：缓存默认 **2 GiB**（设置页可调至 4 GiB，更克制）；`minSdk` 建议 **29**（兼容备用老机且成本极低，K80 自动走 AGSL）。**（待用户裁决，本稿未自行变更定版）**
5. **非当前歌词行的视觉降权方式（低透明度 vs 实色次级灰）**
   - **说明**：首轮 agy 原稿曾用 38%/42% alpha 导致对比度跌至 2.15:1 / 1.83:1，Codex 互评已指出该问题。本稿已采纳修正，明确 `onSurfaceMuted` 对底色 ≥ 4.5:1，靠字重与轻微缩放区分焦点，但全屏封面动态背景上仍需在 E6 实测最亮封面下的可读性。
   - **建议与理由**：强制叠加动态亮度 Scrim 守卫，保证封面再亮也不影响歌词可读。**（待用户裁决，本稿未自行变更定版）**

---

### 16. 我反对的

1. **反对为了省事在首版把解密后的明文 FLAC 写入本地缓存目录**
   - **理由**：即使只是个人自用，将授权加密流（`F0M0.mflac`）落盘为明文 FLAC 既违背「不绕过版权保护、不导出盗版音频」的红线，也违反 `YAQMC` 与 `yakult` 的合规边界。将 `SimpleCache` 放在 `QmcDecryptingDataSource` 下层只存密文、仅在内存原地解密，工程实现同样简洁，且彻底杜绝明文泄露风险。
2. **反对把 Rust Core 做成双播放时钟架构（在主路线 A 中引入整套 `yaqmc-core` 流引擎）**
   - **理由**：既然主路线已定为「纯 Kotlin 直连 + 仅 FFI 引入解密部分」，Rust 侧就必须克制在 3 个无状态偏移解密函数（`create/decrypt/destroy`）以内，让 Media3 ExoPlayer 独占 HTTP Range、缓存与播放时钟。若把流调度和时钟也搬进 Rust，就会在未触发路线 C 前就提前背上 `YAQMC-Android` 的跨 JNI 状态同步复杂度。
3. **反对把 `104003` 或短音频时长直接等同于「账号无权益」或「签名过期」**
   - **理由**：实查 `qq-music-api-yakult/src/protocol/businessCodes.ts:494-502`，`104003` 属于 `observedUnknown`，只能说明该次该档未拿到链接；同理，真实歌曲中存在大量 30–60 秒的 Interlude/纯音乐短曲。粗暴归因会导致误降档、误触发重新登录甚至误判正常短曲为试听片段。
4. **反对在未验证 E6 帧率前就对全屏播放页/歌词页使用 `Modifier.blur()` 整屏实时高斯模糊**
   - **理由**：在 K80 的 2K 120Hz 屏幕上，整屏实时模糊会带来极高显存带宽与发热，极易拖累逐字歌词的 8.33ms 帧预算。用 64×64 异步取色 + AGSL 单次着色器（及静态渐变降级链）即可兼顾封面沉浸氛围与 120Hz 丝滑度，符合 `DECISION.md`「基础可靠性优先于动效」的铁律。
