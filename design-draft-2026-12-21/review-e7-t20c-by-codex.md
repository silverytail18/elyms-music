# R-T20C 搜索页 UI 与宿主接线复核（Codex）

**通过。第 21 项「搜索页」可按代码与状态层口径关闭。** 阻断项 0 项。K80 真机搜索、翻页、进入明细和点击出声仍归 T21。本结论不关闭第 21 项的其他子项。

按原单及 R-T20A 第五节 3b 核对 `9219eb6..2d7dd78` 的全部 10 个文件。协调者回读确认，集成提交 `2d7dd78` 的 GitHub Actions run `51217479022` 已完成并成功，`verify` 通过。本机仅做静态复核及 `git diff --check`，未运行 Gradle。

## 六项核对

| 项目 | 判定 | 依据 |
|---|---|---|
| 状态层 | 通过 | `SearchUiState.kt:14-28,33-74` 将单曲、歌手、专辑、歌单分别映射到 SONG、SINGER、ALBUM、PLAYLIST。`SearchScreen.kt:119-181,195-241,260-298` 主动提交，两层共用 CatalogListPane 展示加载、空、错误、内容，页脚展示加载更多、重试或结束。三类集合均由原 CatalogItem 进入 songs，保留歌手和专辑的非数字键。 |
| 竞态与分页 | 通过 | `SearchUiController.kt:82-158,541-575` 在提交和切类时取消两路任务并递增序号，成功与失败回写前均校验序号和账号代次，另核对关键词与分类或集合。`164-245,277-357,390-526` 首屏重试从 page 1 或 offset 0 开始，续页在加载中拒绝重复请求，成功后追加并采用端口 next，失败保留原行与原游标。 |
| 壳兼容 | 通过 | `CatalogShellScreen.kt:65-68,125-130,161-165,229-232` 两层签名末尾追加默认 null 的 search，缺省仍显示占位。仓内调用按名传递，既有必选参数及推荐分支不变。未发现 E3/E6 调用冲突。 |
| 宿主接线 | 通过 | `MainActivity.kt:84-87,108-134` 传同一 generation 的 catalog 与 scope，点击时复核可见代次及端口实例。`SearchScreen.kt:54-69` 按代次与端口隔离控制器并更新回调。`SearchUiController.kt:253-263,361-365` 两处单曲点击均交给 select，经 `PlaybackGeneration.kt:101-107` 进入既有 replay 链，搜索层未直接写队列或历史。 |
| 测试真实性 | 通过 | `SearchUiControllerTest.kt:30-232,234-364,366-522` 七例核对四类请求、点击、空错态、脱敏、末页停止、取消及换代。续页失败重试断言搜索页序列 1、2、2，歌手明细偏移 0、0、2、2，并比对恢复后的完整曲目顺序。`FakeBrowsePort.kt:94-125` 以 BrowsePage 返回快照和游标，失败抛异常，取消记录后重抛。与 `MusicuCatalog.kt:37-106` 及 `Musicu.kt:51-59` 在 UI 消费边界一致，未模拟内部 CatalogFailure 分类。 |
| 范围与红线 | 通过 | 整段差异含 `df07004` 的 R-T20B 意见和 `35d7ee0` 的账号层编译修复（FileVaultStore、HttpQrGateway）。逐提交核对，`2d7dd78` 自身仅改 7 个 UI、测试与宿主文件，未改后端或契约。全区间未见真实凭据、密钥、签名文件、媒体或第二批功能。 |

## 非阻断建议

1. `SearchUiControllerTest.kt:307-364` 确实验证了旧任务取消，但取消后完成旧 Deferred 已无法唤醒原等待者。建议再让替身忽略取消，连续提交相同词和分类，先完成新请求再放行旧响应，断言结果、总数和游标不变，单独验证请求序号防护。
2. `SearchUiControllerTest.kt:367-479` 的明细用例集中在歌手。可复用 sample 的专辑与歌单，核对点击后传给 songs 的原始集合及 offset 0，特别验证数值歌单 ID 不触发起播。
