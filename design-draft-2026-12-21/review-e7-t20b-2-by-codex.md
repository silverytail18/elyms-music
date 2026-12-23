# R-T20B-2 实名登录与授权传输复验（Codex）

**退回。第 21 项「实名登录」在代码与合成层仍不可关闭。** 阻断 1、2、3、5 通过。阻断 4 仍有两条冷启故障路径，分别可能导致同号重登读到旧历史、启动时无法重试。

复验对象为 `84b28c4`，对照 `35d7ee0` 和首轮意见。两者之间另含 T20C，本轮按 `adec501..84b28c4` 的 29 个文件识别返工差异。协调者回读 GitHub Actions，T20B-FIX 的 run `51216468644` 成功，本轮 `84b28c4` 的 run `51242383286` 已完成且 verify 成功。本机未跑 Gradle，未发真实请求。下列故障路径来自静态推演，现有 CI 未覆盖这两种故障。

## 逐项复验

| 首轮项目 | 判定 | 实现与合成证据 |
|---|---|---|
| 1 凭据库编译 | 通过 | `FileVaultStore.kt:237-292` 已改为块体，保留格式和 CRC 检查。两轮集成结果见上。 |
| 2 候选确认 | 通过 | `MusicuCandidateProbe.kt:45-53` 返回未确认的证据，`CandidateVerifier.kt:31-45,53-67` 核验本人目录与私单归属。`QrLoginPort.kt:10-25`、`QrLoginMachine.kt:77-84,130-144,200-245` 在核验后展示昵称，等待尝试号和候选令牌均匹配的明确确认，复核期限及代次，登录成功才发布昵称。`AccountVault.kt:89-101` 在事务中再次检查。`QrLoginMachineTest.kt:87-233` 覆盖正例、未确认过期、取消、换码旧确认、错令牌、私单归属不符和并发退出，核对旧指针与昵称。`VaultAccountPortTest.kt:178-230`、`HttpQrGatewayTest.kt:341-356` 已撤销自动确认断言。 |
| 3 运行中读失败误删 | 通过 | 宿主使用的 `VaultAccountPort.kt:91-124` 仅在确认非活动时返回空，借用落空重读，异常或重试耗尽抛脱敏错误。`ElymsApplication.kt:64-76,168-193` 同步异常时断开，读到不同代后才安排旧代销毁。`VaultAccountPortTest.kt:231-358` 模拟宿主检查暂时失败不销毁、恢复后同代可读，并验证借用中切号读到新代、退出确认后才返回空。宿主本体按源码核对。 |
| 4 冷启与代次隔离 | **仍未解决** | `FileVaultStore.kt:93-128` 已区分一般读取异常和格式损坏，`AccountVault.kt:42-79` 在验证后尽力清扫，`AccountRuntime.kt:39-61` 不再遇到一般安全异常就重置主文件。`FileVaultStoreTest.kt:119-177,179-241` 覆盖读错重试、孤键删除失败和正常 CRC 恢复。恢复写失败与密钥库构造失败仍有缺口，见下文。 |
| 5 实名取源边界 | 通过 | `AccountRuntime.kt:115-142,235-241` 仅向宿主返回同代端口，按类名选择服务，缺失时拒绝。`META-INF/services/my.elyms.music.data.protocol.PlaybackSourceProvider:1` 注册受控实现。`PlaybackSources.kt:17-40,47-75,89-125` 私有化注入构造，生产固定使用桥，失败关闭并清零材料。测试工厂仍在主源码中，标为 internal 和 @JvmSynthetic，实际替身在 `PlaybackSourcesTest.kt:26-42,139-169`、`HttpQrGatewayTest.kt:294-311`。按宿主公开 Kotlin 接口核验，`PlaybackApi.kt:20-26,37-41` 仍可无参匿名构造，但宿主无法从运行时取得实名实例或注入材料回调。 |

## 阻断 4 的剩余路径

1. **恢复发布失败后，重试可能把旧库当成首次安装。** 以升级前已有账号 A 的 1 代历史、尚无 `vault.floor` 为例。主文件 CRC 损坏时，即使从别名算出了正确的新代次，若磁盘满导致高水位和恢复镜像都写失败，`FileVaultStore.kt:146-169,74-80` 会忽略前者并在后者失败时尝试删除主文件。若删除成功，`AccountRuntime.kt:85-101` 已在隔离回调前抛出。释放空间后重试，`FileVaultStore.kt:50-58,114-120` 见主文件与水位均缺失，直接返回零代空库。`AccountVault.kt:60-78,90-95` 清掉旧别名，下次登录又分配 1 代。`PlaybackGeneration.kt:60-66,89-96` 因账号和代次相同重新打开旧历史。建议恢复替换失败时保留损坏主文件供重试，缺主文件且水位不可信时先核对残留别名或确保目录隔离成功，再开放登录。补测双写失败后重开并同号重登，保留旧历史文件验证。现有 `FileVaultStoreTest.kt:219-241` 在回调中先删除目录，末条断言不能证明残留文件仍在时的行为。
2. **密钥库首次加载未进入重试保护。** `ElymsApplication.kt:94-101` 在应用启动时调用工厂。`AccountRuntime.kt:155-165` 先构造 AndroidKeys，之后才保护 getOrInit。`Sealing.kt:21-22` 在构造期间直接加载密钥库，暂时抛错会越过持有器并逃出 onCreate。建议将密钥提供者的创建纳入可重试初始化，补测首次创建失败、再次成功，验证原镜像和别名保留、原代可恢复。

## 非阻断建议与回归

| 项目 | 判定 | 依据 |
|---|---|---|
| 同步后替换前故障 | 通过 | `FileVaultStore.kt:130-142` 的钩子在同步后、移动前。`FileVaultStoreTest.kt:79-117` 检查旧镜像、临时文件清理和重开。 |
| 合成取源 | 通过 | `PlaybackSourcesTest.kt:57-87,100-169` 核对服务发现、材料清零、缺桥拒绝、变换失败关闭及幂等释放。 |
| MQTT 保活 | 通过 | `HttpQrGateway.kt:153-168,251,379-391,493` 轮询驱动 25 秒保活。`HttpQrGatewayTest.kt:373-415` 模拟待扫约 115 秒，检查至少四次 PINGREQ、PINGRESP 无业务事件、关闭后停发。 |
| 明确权益下整曲与加密 SQ 可达性 | 仍未解决，非阻断 | `PlaybackResolver.kt:101`、`Entitlements.kt:17-21` 仍用标准档上限，付费曲仅试听或拒绝。合成绑定无法证明生产选档可达，继续单列跟踪。 |
| 扫码、范围与宿主 | 通过 | `HttpQrGateway.kt:135-206,352-369,400-418,485-493,562-600` 保留创建、兑换、订阅、主题过滤与关闭。`MainActivity.kt:42-47,92-93,124-133` 保留设置六参与访客入口，搜索属前置 T20C。`PlaybackGeneration.kt:79-85` 仍使用 ConcurrentHashMap。本次差异未见真实凭据、签名材料、媒体或越权回退，`LoginActivity.kt:41-54` 未把 OAuth 计为已接入。 |
| 登录页与 Fake | 通过 | `QrLoginUiState.kt:167-189` 展示昵称及确认按钮，`QrLoginScreen.kt:60-84`、`QrLoginCommandDispatcher.kt:30-56` 按渲染快照派发并拒绝陈旧点击。`FakeQrLoginPort.kt:74-92,189-202` 等待相同命令，`AssemblyIntegrationTest.kt:31-39` 已显式确认，`LoginActivity.kt:54-58` 仅在提交后结束，未见悬空调用。 |

阻断 4 修复并补齐合成回归后再复验关闭。K80 真机扫码、冷启、本人私库、切号与授权实播仍归 T21 清单。
