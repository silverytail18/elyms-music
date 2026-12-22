# E5 · T13 迷你条与通知装配复验

**通过。原两项阻断均关闭，未发现新增阻断。** 复验范围为 `3bb9a8b → 4d1698e`（WIRE）`→ 26e3671`（APP），并与原 T13 的 `075d0af` 对照。

## 阻断 1 已关闭 · 服务未导出

解析 `app/src/main/AndroidManifest.xml:18–24` 和 `playback/src/main/AndroidManifest.xml:5–11`，按两模块 build.gradle.kts 第 7 行的 namespace 展开，均指向 `my.elyms.music.playback.PlaybackService`。两处均为 `exported="false"`、类型 `mediaPlayback`，动作仅有 `androidx.media3.session.MediaSessionService`。清单中无 tools:replace 或 MEDIA_BUTTON 残留。两处声明合并口径一致，未直接读取 APK 合并清单。

`26e3671` 的说明成立。[MediaSessionService 1.5.1 生命周期](https://github.com/androidx/media/blob/1.5.1/libraries/session/src/main/java/androidx/media3/session/MediaSessionService.java#L90-L101)中，控制器绑定服务后才请求会话。`PlaybackService.kt:47–71` 在 onCreate 已初始化缓存、播放器和会话，onGetSession 的同 UID 或可信控制器判断只能限制会话交付，无法阻止此前的服务创建。

## 阻断 2 已关闭 · 频道与小图标均已接入

- `ElymsApplication.kt:20–23` 启动时建频道。`PlaybackNotificationConfig.kt:8–32` 的 CHANNEL_ID 直接读取 `PlaybackNotifications.kt:4`。生产源码中频道 ID 字面值仅此一处，测试第 11 行有意用独立字面值锁定，原复核文档也有历史描述。建频道函数无差异，已有频道直接返回，首次用 IMPORTANCE_LOW，禁用声音、振动、灯和角标。
- `PlaybackService.kt:47–61` 在 super.onCreate 后同步设置 Builder 的频道 ID，build 后在 Provider 实例上设置 `R.drawable.ic_notification` 并安装，再创建引擎与会话。R 来自 :playback 本包。Git 判定图标为 R100 原样迁移，唯一文件在 `playback/src/main/res/drawable/ic_notification.xml`，解析为 vector。:app 无副本或旧引用。
- `gradle/libs.versions.toml:2,13` 与 `playback/build.gradle.kts:28` 指向 Media3 1.5.1。核对[该版 Provider 源码](https://github.com/androidx/media/blob/1.5.1/libraries/session/src/main/java/androidx/media3/session/DefaultMediaNotificationProvider.java#L176-L409)，setChannelId(String) 的值用于构造 NotificationCompat.Builder，setSmallIcon(int) 覆盖默认图标并用于构建通知。第 627 行已有频道即返回。[服务源码第 568–617 行](https://github.com/androidx/media/blob/1.5.1/libraries/session/src/main/java/androidx/media3/session/MediaSessionService.java#L568-L617)要求 onCreate 返回前安装，首次创建通知管理器时才补默认 Provider。当前安装早于会话创建和引擎发布，未见抢先使用默认配置的竞态。

## 范围与非阻断项

- 两次返工合计六个文件，未动引擎、队列、PlaybackOwner、播放公开接口或冻结契约。通知配置的公开表面有变化，:playback 新增公开常量，:app 同名属性由 const val 转为只读 getter，不能再用于编译期常量位置。仓内仅建频道函数读取该属性，无此类依赖。对比 `075d0af`，迷你条、播放页、控制器和原测试均无差异，维持原通过判断。宿主接线和双组件点击仍待联调。
- `PlaybackNotificationsTest.kt:8–18` 两例分别断言固定 ID 和图标文件存在且非空。测试及 WIRE 提交说明未专门标出缺口。移除 Provider 安装或传错参数仍可通过这两例，资源打包和实际通知也未覆盖。本轮以源码核对补足传参检查，建议后续在 K80 播放时核验通知的 channelId 与 smallIcon，连同拒权、锁屏场景实测。

## 验证记录

基线 E5-LOG 第 36 行的 [50994203320](https://github.com/silverytail18/elyms-music/actions/runs/50994203320) 对应原 T13。该版日志止于返工派发，按 `26e3671813769b7371ad53352f85cd3febe80831` 查询公开 Actions API，返工集成 [50998283734](https://github.com/silverytail18/elyms-music/actions/runs/50998283734) 为 completed / success，具体作业由协调者回读。本地未运行 Gradle，XML 检查与 `git diff --check 3bb9a8b 26e3671` 通过。
