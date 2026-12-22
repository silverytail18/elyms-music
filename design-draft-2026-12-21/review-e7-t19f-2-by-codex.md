# R-T19F-2 设置与关于页返工复验（Codex）

**结论：通过。** 首轮两项阻断均已解决，并发改限建议已落实。抽查未发现回归。

对照首轮意见和 `docs/t19-settings-contract.md:23-25` 核对集成提交 `be0a65c`。相对首轮 `b1ebd79`，settings 包仅 SettingsUiController.kt、SettingsUiState.kt 及各自测试有改动（+154/-12）。下表行号均对应 `be0a65c`，文件位于 `ui/src/{main,test}/kotlin/my/elyms/music/ui/settings/`。

| 复验项 | 结论 | 证据 |
| --- | --- | --- |
| 阻断 1 · 退出后重读异常 | 通过 | SettingsUiController.kt:312-347 在核对代次后以 Error 替换 Ready，旧昵称和确认框随之隐藏。SettingsScreen.kt:81-85,133-149,227-246 的重试按钮只触发 load，SettingsUiController.kt:45-91 仅读取缓存上限和账号。SettingsUiControllerTest.kt:355-404 在确认前单独令 current 抛错，断言错误态不能请求或确认退出，恢复后重试为未登录，前后 logout 记录始终只有一次。 |
| 阻断 2 · 非空访客快照 | 通过 | SettingsUiController.kt:88,315 加载与刷新共用 SettingsUiState.kt:161-171 的映射，null 和快照作用域为 `AccountScope("guest", 0L)` 时均为未登录。SettingsUiStateTest.kt:95-111 覆盖不同昵称及实名对照，SettingsUiControllerTest.kt:82-123 覆盖访客和非访客页面，均拒绝退出且调用记录为空。SettingsUiController.kt:284-305 仍取实名快照作用域，SettingsUiControllerTest.kt:271-320 验证与页面作用域不同时按快照退出。 |
| 建议 · 并发改限 | 通过 | SettingsUiController.kt:136-154 在同一锁内检查并设置保存标志，第二次请求在进入 IO 前返回 false。SettingsUiControllerTest.kt:565-619 暂挂 1 GiB 写入，确认并发 4 GiB 请求被拒且仅有一个待执行任务，放行后可再保存 4 GiB，两次成功后页面值均与替身读回值一致。 |
| 接缝与调度代次 | 通过 | SettingsScreen.kt:45-74 六参数签名及按作用域、端口隔离控制器的逻辑未变。SettingsUiController.kt:55-89,98-112,152-169,210-230,301-338 仍在 IO 调度器调用端口，回写前校验代次和作用域，新增刷新错误分支也受校验保护。 |
| 缓存四档与清理三结果 | 通过 | SettingsUiState.kt:10-48 保留 1 至 4 GiB 四档及三套提示。SettingsUiController.kt:162-186,210-240 仅保存成功才更新上限，CLEARED、BUSY、FAILED 仍分别提示清空、占用和可能部分清理。 |
| 关于与许可证 | 通过 | SettingsScreen.kt:526 仍显示传入版本。SettingsUiState.kt:188-243 的应用与 qqmusic-api 许可均为 GPL-3.0-or-later，依赖修订及第三方清单与首轮一致。 |

据协调者回读，集成提交 `be0a65c` 的 GitHub Actions run `51188830467` 已完成（completed / success），verify 成功。本机未跑 Gradle，未做真机验证。
