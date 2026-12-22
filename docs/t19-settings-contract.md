# T19 设置后端契约

## T19F 消费入口

页面注入 [SettingsPort](../domain/src/main/kotlin/my/elyms/music/domain/Settings.kt)、当前 AccountScope 和 [AccountPort](../domain/src/main/kotlin/my/elyms/music/domain/Ports.kt)。设置操作在 IO 线程调用，返回页面前核对代次，丢弃过期结果。页面不接触缓存目录、媒体键或授权材料。

| SettingsPort 操作 | 约定 |
| --- | --- |
| `cacheLimitBytes(scope)` | 返回已保存的 Long 字节数。缺失、损坏、不可读、错代或实例已撤销时返回 2 GiB。 |
| `setCacheLimitBytes(scope, bytes)` | 合法范围为 1 至 4,294,967,296 字节，含两端。越界抛 IllegalArgumentException。错代、撤销或落盘失败返回 false，只有 true 表示已保存。 |
| `clearMediaCache(scope)` | 仅清除本代密文媒体缓存。CLEARED 表示已清空或原本就空。BUSY 表示目录仍被占用，待服务结束和游标释放后重试。FAILED 表示错代、撤销、清理异常或无法确认清空，可能已部分清理。保留上限、历史、队列与断点。 |

P12 使用二进制单位，1 GiB 为 1,073,741,824 字节。SettingsPort.DEFAULT_BYTES 和 MAX_BYTES 与 CachePolicy 共用。播放服务在首次使用 SimpleCache 时由加载线程读取同代设置，构造策略和 LRU 淘汰器。保存后新建的策略使用新值。已开库的服务沿用原值，暂停、切曲、定位都不保证重新开库。

## 清理安全条件

采用保守条件，整个服务持有缓存期间都返回 BUSY，包括暂停和空闲。设置操作不强停播放。每个代次目录共用一个 PlaybackCache，服务创建时登记。继续由 PlaybackEngine.releaseSource 撤销读代次、释放播放器。MediaCache.close 在最后一个 Loader 游标归还并完成缓存与数据库释放后才注销占用。服务引用变空不能作为清理依据。

无占用时通过同一入口临时打开 MediaCache，检查 SimpleCache 初始化，经 removeResource 逐键移除，核对缓存字节和残留媒体文件，再释放实例。清理期间启动的新服务可登记，首次开库须等待清理退出。没有直接删除目录或绕开代次检查的路径。

## 存储与账号

每个账号代次一个 SettingsStore。私有目录按账号键摘要与代次隔离，定长记录校验版本、CRC32、长度和范围。同目录临时文件同步后原子替换，读取忽略临时文件。当前 ElymsApplication.settings 和播放历史共用访客 `AccountScope("guest", 0)`，实名 AccountPort 尚未装配，访客不代表已登录。

账号区使用 `AccountPort.current()` 获取昵称和代次，null 表示未登录。按 P5 在退出或切号前列明将销毁的旧代凭据、私有数据、缓存、设置、历史及队列断点，确认后用确认时捕获的 `AccountSnapshot.scope` 调用 `logout(expected)`，再读 current()。未来实名装配须停止旧服务、等待目录归还、清理旧代缓存并调用 SettingsStore.destroy() 撤销和删除旧设置。失败须处理并重试，不能将清媒体缓存等同于退出。T19B 仅提供设置及缓存入口，实名退出事务与页面接线未在本单实现。
