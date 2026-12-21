# E2 前端复核意见（Codex）

**结论为退回，共 6 项阻断。** 已逐提交审阅 `516b73f..c7c7860` 的全部 16 个文件，覆盖 T05-F（`2a792d3`）与 T06-F（`c7c7860`）。以下 UI 路径相对 `ui/src/main/kotlin/my/elyms/music/ui/`。反例为静态推演及返工复验要求，本轮只提交意见，未运行 Gradle，未取得对应的 GitHub Actions 运行号。

## 阻断项与复验条件

1. **重复曲目会触发列表键冲突。** `catalog/CatalogShellScreen.kt:283–294` 只按账号、代次与条目 ID 生成键。后端 `data/src/test/kotlin/my/elyms/music/data/catalog/AccountCatalogTest.kt:60–70` 明确要求我喜欢和详情保留顺序及重复项。其样例 [3, 4, 3] 的首尾键均为 `demo:3:3`，同时布局可触发 LazyColumn 重复键异常。给每次出现分配唯一键，复验两个列表均保留三行原序且键互异，不能去重。

2. **切换代次时仍可呈现旧私库。** `catalog/CatalogShellScreen.kt:52–81,129` 复用控制器和收集状态，直到组合提交后的 LaunchedEffect 才重置。传入 B 时首轮组合仍可使用 A 的标题、条目和刷新参数，列表 key 也来自旧状态。另有点击先取 A 的 Playlist 再启动协程，`catalog/CatalogUiController.kt:120–133` 到执行时才读取代次，可能把 A 的选择写入 B。按输入 scope 与端口隔离整个组合及其协程，或同步屏蔽不匹配的内容并校验事件来源。复验同账号换代、换账号首帧均无旧标题或行，延迟执行旧点击也不触发新代详情请求。

3. **同代次歌单详情可串单。** `catalog/CatalogUiController.kt:120–133,150–182` 在详情成功与失败回写时只校验 scope。先打开甲，返回歌单栏再打开乙，乙先完成，甲迟到的曲目或错误会覆盖乙，标题仍是乙。绑定当前选择及请求序号，复验可挂起的假端口逆序完成两次请求，甲的成功、异常都不得改变乙的内容。

4. **底栏栏目与定版不符。** `catalog/CatalogUiState.kt:8–12`、`catalog/CatalogShellScreen.kt:109–125,135–159` 把歌单、我喜欢、歌单详情直接用作底栏。按 `DECISION.md:39`，三栏应为推荐、搜索、我的。复验底栏顺序与选中切换，将私库及详情置于我的下，推荐和搜索仅需占位，无需提前实现后续业务。

5. **旧扫码按钮可对新尝试发命令。** `login/QrLoginScreen.kt:49–81` 在回调内读取可变的 snapshot。若画面仍显示 A，轮询已写入可取消的 B，重组前触发 A 的取消会将 B 传给 dispatcher，当前性校验因此放行。刷新也存在同类窗口。让映射与回调捕获同一个不可变渲染快照。复验保存 A 的回调、更新状态和端口至 B 后调用旧回调，命令记录应为空。现有 dispatcher 测试直接传旧值，绕过了这段接线。

6. **假端口取消后仍能完成登录。** `login/FakeQrLoginPort.kt:116–159` 在取消时保留脚本队列。编排 Success 后 Start、推进至待扫、取消，再次 Start 会继续旧尝试的 Scanned，继续推进甚至能到 Committed。直接对已提交尝试发同 ID 的 Cancel 也会改写终态。对照 `data/src/main/kotlin/my/elyms/music/data/account/QrLoginMachine.kt:52–71,84–90`，须终止旧脚本、仅取消活动尝试，并对齐活动中重复 Start、过期时 Start 和匹配活动尝试的 Refresh 语义。直接调用假端口补测终态不回退、旧队列不复活、重启换 ID 及陈旧取消无效。

## 其余核查

- 按 `DESIGN-NOTES.md:11` 及冻结记录核查，UI 项目依赖只有 `:domain`，无数据层导入。`QrLoginPort.kt`、`Ports.kt`、依赖锁及校验元数据均无改动。新增 Compose 插件、BOM 2024.12.01、UI、Foundation、Material3 和协程 Android 依赖符合清单。测试复用已有 JUnit、coroutines-test 别名。
- 扫码映射显式覆盖 12 态，文案与动作逐态定义。倒计时使用 elapsed realtime，归零仍待快照判定。默认解码路径仅在内存处理，空值、非法 Base64 和解码失败走占位，泛型测试接口不依赖 Bitmap。未见真实登录、扫码网络调用、敏感日志、凭据、音频、权限变更或 E3+ 实现。
- 目录有加载、空、错误、内容和重试分支，取消异常继续抛出，未自造分页协议。测试实查枚举文案、动作、倒计时、命令记录、解码异常、目录状态、顺序换代和错代返回。现有同步假目录未覆盖在途乱序，控制器重置断言也未覆盖组合首帧。以上六项列出了应补的行为断言。

## 非阻断建议

- `catalog/CatalogUiController.kt:77,112,178` 将任意异常消息交给页面，建议统一映射为安全文案，并用含虚构内部字段的异常断言页面不回显原文。
- `catalog/CatalogShellScreen.kt:49,73–75` 默认刷新回调为空，组装时应接入实际重载与刷新状态，未接入前可隐藏入口。
- `login/FakeQrLoginPort.kt:22` 默认固定时钟与页面系统时钟不同，预览时应共用同一时钟，避免新码一出现就显示即将过期。

返工由 agy 完成，Codex 复验。锁同步后以 GitHub Actions 的 verify 运行号核对单测和 assembleDebug。
