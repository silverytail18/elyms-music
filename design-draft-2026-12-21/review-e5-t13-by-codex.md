# E5 · T13 迷你条与通知装配复核

**结论为退回，共两项阻断，均在通知装配。** 已逐提交核对 `1e8f2df → da7c0e2 → 075d0af` 的全部七个文件，对应原提交 `03bdb60`、`37b1129`。迷你条作为无状态组件通过静态复核，宿主接线尚未验证。

## 阻断项

1. **播放服务被强制导出。** `app/src/main/AndroidManifest.xml:19–27` 设置 `exported="true"` 并用 `tools:replace` 覆盖 `playback/src/main/AndroidManifest.xml:5–11` 的 false，还新增了 MEDIA_BUTTON 动作。[Media3 后台播放示例](https://developer.android.com/media/media3/session/background-playback)允许导出供外部控制器连接，本次简报明确要求 false。现有 `PlaybackService.kt:46–64` 先在 onCreate 初始化缓存、播放器和会话，后在 onGetSession 校验同 UID 或可信控制器。会话校验无法阻止外部调用触发服务创建。请恢复 false、移除强制覆盖，核实额外动作的用途。验收时检查合并清单中该服务未导出并保留 mediaPlayback 类型与 MediaSessionService 动作。
2. **播放通知未使用新增频道与小图标，也未说明默认行为。** `app/src/main/kotlin/my/elyms/music/PlaybackNotificationConfig.kt:7–30` 只注册 elyms_playback，`app/src/main/res/drawable/ic_notification.xml:2–13` 只定义资源。全仓未发现 Provider 安装、频道 ID 传入或该图标引用，`playback/src/main/kotlin/my/elyms/music/playback/PlaybackService.kt:41–64` 仅建立会话。按 [Provider 频道配置](https://developer.android.com/reference/androidx/media3/session/DefaultMediaNotificationProvider.Builder)及[默认小图标说明](https://developer.android.com/reference/androidx/media3/session/DefaultMediaNotificationProvider)，默认走库的 DEFAULT_CHANNEL_ID 和 media3_notification_small_icon。用户调整新频道可能影响不到播放通知。若本轮保留默认 Provider，按简报至少在交付代码注释或文档明确两项资源均未生效、系统呈现和后续接线边界。若要求立即生效，请协调者先确定跨模块契约，再验证实际通知的频道和图标。

## 逐项核对

| 项目 | 证据与判断 |
| --- | --- |
| 状态与隐藏 | MiniPlayerBar.kt:66–103、110–125 只从 T12 的 PlayerUiState 投影显示字段，无独立快照映射、计时器或订阅。缺 entryId 或内容时在 Surface 前返回，带条目的错误态保留条身并隐藏试听标。 |
| 细进度 | MiniPlayerBar.kt:84–88、206–223 使用 PlayerUiState.kt:395–445 的 progressFraction，按试听片段相对位置计算，未知或零时长用不定进度。播放页有全曲时长时另有全曲游标，迷你条按简报保留窗口比例。 |
| 点击与防重 | 条身只调 onExpand，按钮只调 onTogglePlayPause，启用条件同 PlayerScreen.kt:750–762。PlayerUiController.kt:100–124 按播放、暂停分别节流。仓内尚无 MiniPlayerBar 生产调用点，不能确认宿主已共享同一控制器或验证连点效果。 |
| 清单与兼容 | app 清单第 5–7 行仅增加 FOREGROUND_SERVICE、FOREGROUND_SERVICE_MEDIA_PLAYBACK、POST_NOTIFICATIONS，类型及会话动作正确，导出见阻断 1。minSdk 29 可直接创建频道。未见 API 33+ 请求或说明，当前播放流程没有权限门槛。[Android 通知权限说明](https://developer.android.com/develop/ui/compose/notifications/notification-permission#exemptions)明确媒体会话通知豁免，普通通知需单独处理。 |
| 频道与图标 | ElymsApplication.kt:20–23 只新增 onCreate 调用 super 和建频道。配置第 16–30 行已有频道即返回，首次用 IMPORTANCE_LOW，关闭声音、振动、灯及角标。图标为 24dp vector，两条路径均为纯白，无位图。实际引用见阻断 2。 |
| 改动边界 | 两提交均未改 :playback。PlayerScreen.kt:56、294–334 无可见性变更，实际新增 Dp 导入、圆角和占位图标尺寸参数，裁剪和占位改读参数。播放页默认仍为 20dp、64dp，迷你条传 8dp、22dp。超出字面“仅可见性”，用途限于封面共享，未见播放行为变化。 |
| 测试 | MiniPlayerBarUiStateTest.kt:29–247 共六例，断言无条目及清空隐藏、元数据回退、播放和暂停、准备与缓冲、可重试及拒绝错误、未知和零时长。普通 30/150 与试听 6/30 均断言 0.2，另验 15/30 为 0.5。假端口观察者数保持 1，关闭后为 0。仅覆盖控制器和投影，未挂载两个 Compose 组件。 |

## 非阻断建议与验证边界

- 宿主接入时共用一次状态收集和同一控制器的 togglePlayPause，补测按钮点击不展开、条身不发命令、连续点击及双组件同屏订阅数。
- 补注 API 33+ 媒体会话豁免和拒权场景。通知无新增自动化测试，本次用 XML 解析、资源引用检索与源码核对替代。未检查构建产物的合并清单，未实测 K80 拒权、系统通知、锁屏或蓝牙。
- 本地未运行 Gradle，差异空白检查通过。基线 E5-LOG.md 第 35 行的 50992490366 属于 W-FIX2。按 075d0af 完整 SHA 查询到 T13 的 [Android run 50994203320](https://github.com/silverytail18/elyms-music/actions/runs/50994203320)，查询时仍在运行，最终结果由协调者回读。
