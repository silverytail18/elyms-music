# R-T19F 设置与关于页复核（Codex）

**结论：退回。** 退出后刷新异常会静默保留旧登录态，非空访客快照也会开放退出入口。两项均可用现有 FakeAccountPort 在状态层复现，未断言真机已触发。

核对范围为 `a414ab9..b1ebd79` 共 26 个文件。其中宿主与 CatalogShellScreen 改动已存在于父提交 `47a3ffe`，来自 T20A。单独核对 `47a3ffe..b1ebd79`，T19F 仅新增 settings 包的 5 个主文件和 2 个测试文件。下文 Kotlin 文件均位于 `ui/src/{main,test}/kotlin/my/elyms/music/ui/settings/`。

协调者回读的 GitHub Actions run `51179204504` 对应 `b1ebd79`，结果为 completed / success，verify 成功。本机未跑 Gradle，未做真机验证。

## 阻断项

1. **退出后重读失败时仍显示旧昵称并允许再次退出。** `SettingsUiController.kt:311-334` 捕获重读异常后以 null 表示失败，第 328 行回退到旧账号，第 330 行仅依据 logout 是否抛错显示错误。加载实名快照并打开确认框后，单独设置 FakeAccountPort.currentError，再确认退出。此时替身已清空快照，页面却仍为 LoggedIn，确认框关闭、canLogout 恢复且没有错误。依据冻结契约 `docs/t19-settings-contract.md:25` 的退出后刷新及失败重试要求，重读异常应进入可重试的加载错误态，隐藏旧昵称并禁止再次退出。重试只重读状态。补测异常后恢复，断言最终未登录且 logout 仅调用一次。
2. **访客快照被映射成已登录。** `SettingsUiState.kt:161-166` 仅判断 null，`SettingsUiController.kt:245-258,283-303` 随后允许该快照确认退出。依据契约第 23–25 行与 T19F 账号区要求，`AccountSnapshot(AccountScope("guest", 0L), "访客")` 不能成为已登录账号。现有 `SettingsUiControllerTest.kt:48-55` 只覆盖访客页面收到 null 的情况。请在加载和刷新共用的映射处排除该访客作用域，并补测非空访客快照下未登录、不可请求退出、零次 logout。判断应针对快照本身，保留实名快照与页面 scope 不同时按快照确认的行为。

## 逐项核对

| 项目 | 结论 | 依据 |
| --- | --- | --- |
| 接缝与范围 | 通过 | SettingsScreen.kt:1,45-53 包名、注解、六参数名称、顺序及类型一致。T19F 未修改宿主、后端或冻结契约。 |
| 缓存 | 通过 | SettingsUiState.kt:11-46、SettingsUiController.kt:151-185,209-239、SettingsScreen.kt:348-424。四档按 2³⁰ 字节换算，默认 2 GiB，均在 1 字节至 4 GiB 闭区间内。仅 true 更新，false 和异常保留原值并报错。说明覆盖新建策略及已开库沿用原值。CLEARED 提示已清空并保留其他数据，BUSY 为占用提示且含暂停与空闲，FAILED 提醒可能部分清理并重试。 |
| 调度与代次 | 通过 | SettingsUiController.kt:30,55-89,98-112,151-168,209-229,300-325。两个端口调用均在注入的 IO 调度器内，回写前在锁内比对 epoch 与 scope，设限另核请求序号。切代与关闭使旧结果失效。SettingsScreen.kt:55-74 按作用域和端口隔离控制器。 |
| 账号与 P5 | 退回 | 见阻断项 1、2。正常 null 显示未登录。SettingsScreen.kt:156-174 使用列全六类销毁范围的文案，取消不退出。确认捕获快照 scope，调用 logout 后重读 current。 |
| 关于 | 通过 | SettingsScreen.kt:526、SettingsUiState.kt:184-239。版本取自参数。整 App 与 qqmusic-api 0.1.0 均标 GPL-3.0-or-later，修订 9ee79d0… 与两份 LICENSE-CHECK 核对一致。Media3 1.5.1、Compose BOM 2024.12.01、Kotlin 2.0.21、协程 1.9.0、序列化 1.7.3、OkHttp 4.12.0 对应版本目录，jni 0.21.1 与 zeroize 1.9.2 对应桥接 Cargo.lock。 |
| 测试真实性 | 通过（指定主路径） | SettingsUiControllerTest.kt:48-307 断言显示值、错误、调用记录、退出前后读取次数，特意区分页面与快照 scope。313-465 手动控制 IO 返回顺序，检查切代后加载、写入、清理和退出结果均被丢弃。SettingsUiStateTest.kt 另验换算、首帧隔离、文案及版本。两个阻断分支需补测。 |
| 红线 | 通过 | 全范围未见真实凭据、密钥、音频或自定义主题。测试中的敏感字段为脱敏断言使用的合成异常文本。 |

## 非阻断建议

`SettingsUiControllerTest.kt:31-44,471-513` 的乱序测试按 FIFO 依次执行两次写入，只验证请求序号淘汰。建议再让第二次写入先完成，比较 FakeSettingsPort 读回值和页面值。控制器目前只过滤回写，无法阻止晚执行的首次写入覆盖落盘值。页面保存中已禁用按钮，可在控制器内再拒绝并发写入或串行执行。
