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

## 复验

**再次退回。第 1–5 项通过，第 6 项未通过，剩余 1 项阻断。** 静态复核 `70f2eee`、`facd0dd` 的实现与测试。下文测试位置相对 `ui/src/test/kotlin/my/elyms/music/ui/`。未在本机运行 Gradle，单测和 assembleDebug 结果由协调者按 Actions verify 运行号补入证据包。

1. **重复曲目键通过。** `catalog/CatalogUiState.kt:39–40,179–190` 按原序 mapIndexed，键包含账号、代次、位置和 ID。`catalog/CatalogShellScreen.kt:241–255,383–394` 两处列表共用该键。`catalog/CatalogUiControllerTest.kt:76–102` 分别断言我喜欢和详情各有三行、ID 顺序为 [3, 4, 3]、互异键数为 3。

2. **切代首帧与旧点击通过。** `catalog/CatalogShellScreen.kt:56–86` 用 scope 和端口隔离控制器、状态收集和协程，渲染前同步调用 `catalog/CatalogUiState.kt:92–118` 的检查。点击在启动协程前捕获 renderedScope，查缓存及打开详情均显式传入该值，`catalog/CatalogUiController.kt:92–95,170–187` 两次核对来源。`catalog/CatalogUiStateMapperTest.kt:167–216` 对同账号换代和换账号均断言清空选择、两列表加载中、详情为空。`catalog/CatalogUiControllerTest.kt:175–206` 模拟两次切换后执行旧点击，请求数保持为 1。首帧依据为状态测试和 Compose 接线审阅，未做设备截帧。

3. **详情串单通过。** `catalog/CatalogUiController.kt:74–86,170–187,207–255` 在返回时使请求失效，成功与异常回写均核对 scope、歌单 ID 和请求序号。`catalog/CatalogUiControllerTest.kt:227–299,315–326` 用两个可独立挂起的请求让乙先完成，甲迟到成功或抛错后均断言选中对象仍为乙，曲目 ID 和名称仍属乙。页头直接取该对象的标题（`catalog/CatalogShellScreen.kt:109–127`）。

4. **底栏通过。** `catalog/CatalogUiState.kt:11–24` 与 `DECISION.md:39` 一致。`catalog/CatalogShellScreen.kt:131–174,216–256` 按枚举顺序显示推荐、搜索、我的，按 selectedTab 标记选中。前两栏仅占位，歌单、我喜欢和详情均在我的下。`catalog/CatalogUiStateMapperTest.kt:20–29` 核对顺序及文案，`catalog/CatalogUiControllerTest.kt:28–56` 断言切栏、进入详情和返回后的选中状态。

5. **扫码旧回调通过。** `login/QrLoginScreen.kt:60–85,108–130` 将同一次读取的 renderedSnapshot 用于映射及回调派发，按钮取自同一帧，派发后才回读端口。`login/QrLoginCommandDispatcherTest.kt:110–164` 保存 A 的取消和过期刷新回调，分别把页面状态和端口推进至 B，再执行旧回调，断言返回 false、命令记录为空且 B 不变。

6. **假端口未通过，重启可能复用旧 ID。** 对照 `data/src/main/kotlin/my/elyms/music/data/account/QrLoginMachine.kt:42–44,52–71,84–90`，`login/FakeQrLoginPort.kt:127–198` 已清除取消后的活动脚本，终态忽略取消，已提交忽略刷新，活动中或过期时忽略 Start，匹配活动尝试的 Refresh 会替换尝试。但真实端口为每次 Run 分配新 UUID，假端口的显式脚本 ID 不占用自动编号（第 39、58–62、175–205 行）。

   **反例。** 新建假端口，调用 `programScenario(Success, attemptId = "fake-attempt-1")`，依次 Start、advance 到待扫、Cancel 该 ID、Start。计数器仍从 0 起步，自动生成的首个 ID 也是 `fake-attempt-1`。重放第一次 Cancel 会把第二次待扫改成 Cancelled。匹配活动尝试的 Refresh 走同一分配路径，也可发生碰撞。

   **复验条件。** 自动分配需避开已使用的尝试 ID，包括从脚本或快照引入的 ID。`login/QrLoginCommandDispatcherTest.kt:168–262` 已覆盖常规路径，但重启和刷新用的旧 ID 分别为 `old-1`、`act-1`，陈旧取消只传了无关 ID。补测上述碰撞下的取消重启和匹配刷新，断言新旧 ID 不同，重放旧 Cancel 后新尝试的 ID 和状态均不变。

**范围与非阻断建议。** 两笔提交仅改 `:ui` 的 5 个实现文件和 3 个测试文件，未动 `:domain` 冻结契约、`:data`、依赖配置、锁文件或校验元数据，无清单外新增依赖。安全文案已采纳（`catalog/CatalogUiController.kt:259–263`，测试第 106–148 行）。扫码页与假端口已共用默认时钟（`login/QrLoginScreen.kt:40–47,91`、`login/FakeQrLoginPort.kt:28`）。刷新入口已采纳未接入时隐藏的建议（`catalog/CatalogShellScreen.kt:51,85–87,303–307,405–417`），实际重载与刷新状态仍待组装。

## 最终复验

**第 6 项通过，原 ID 碰撞阻断解除。** 本轮仅静态复核 `712e791`，该提交只改动 `:ui` 的 `login/FakeQrLoginPort.kt` 与 `login/QrLoginCommandDispatcherTest.kt`。以下测试行号均指后者。

- **自动分配避开历史 ID。** `FakeQrLoginPort.kt:34–44,53–70,136–145,185–205,213–226` 在同一端口实例内登记初始快照、setSnapshot、入队序列和场景脚本中的 ID。自动编号逐个尝试，只有成功加入已用集合才返回，取消和刷新都保留该集合。
- **取消后重启。** `fakePortCancelAndRestartAvoidsScriptedAttemptIdCollision`（280–308 行）用 Success 脚本指定 `fake-attempt-1`，Start 后推进至待扫，取消再 Start。断言新 ID 非空且与旧 ID 不同，重放旧 Cancel 后及再次 advance 后均保持新 ID 和 ChallengeReady。
- **匹配刷新。** `fakePortRefreshAvoidsScriptedAndSnapshotAttemptIdCollisions`（311–352 行）断言刷新活动尝试时同时跳过脚本的 `fake-attempt-1` 和初始快照的 `fake-attempt-2`，重放陈旧命令并推进后，新 ID 和待扫状态不变。另覆盖从过期快照刷新后重放旧 Cancel 和 Refresh。
- **既有语义保留。** `FakeQrLoginPort.kt:136–208` 的命令判断和队列清理逻辑未变。`fakePortCancelTerminatesOldScriptAndRestartAssignsNewAttemptId`（168–193 行）检查旧队列不复活，`fakePortTerminalStatesDoNotRevertAndStaleCancelIsIgnored`（196–226 行）检查终态保护和陈旧取消，`fakePortAlignsStartAndRefreshSemanticsWithQrLoginMachine`（229–263 行）检查活动中及过期时忽略 Start、匹配 Refresh 替换尝试。

本机未运行 Gradle。单测及 assembleDebug 由协调者核对 Actions verify 对应的提交后补入证据包。
