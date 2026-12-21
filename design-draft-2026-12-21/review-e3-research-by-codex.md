# E3 专项研究 R3 复核

**退回（6 项阻断）**。基线为 `a2b2b01`，下列 L 行号均指 [E3-RESEARCH-webview-lyrics.md](E3-RESEARCH-webview-lyrics.md)。只审提案，未改原文、契约或代码。未发登录、扫码或歌词请求，未跑 Gradle。匿名样本只核对表内一致性及来源覆盖，未独立复现。未核验受保护内容的解密参数与测试向量。

## 阻断项

1. **主帧 POST 的限制缺少执行点（L37–38、74–76、89–91、111–112、270）。** [WebViewClient](https://developer.android.com/reference/android/webkit/WebViewClient) 明定 `shouldOverrideUrlLoading` 不接收 POST 和应用主动发起的 `loadUrl`。`shouldInterceptRequest` 只看重定向首跳，也不覆盖 blob、javascript 等全部资源。`onPageStarted` 不能保证在数据发送前拦截。须单列初始 URL 校验、请求拦截中主帧与子资源的分支及方法限制，明确后续重定向的剩余风险。以非白名单主帧 POST 和跨域保留方法重定向为验收用例，区分阻止发送与停止展示，无法保证的限制不得写成硬保证。
2. **回调与外跳的信任边界不完整（L72、90、109–112、154–169）。** 参考 Android 端 `OAuthActivity.kt:554–591` 对此回调比对完整路径。仅凭前缀放行会使同前缀其他路径或校验失败的回调进入普通页面。须保留本仓 `Navigation.kt:36–49` 的精确路径、唯一参数及 state 校验，只消费主帧合法回调，其他回调候选一律拦下，禁止子帧走通用 HTTPS 放行。明确开始加载时兜底的来源如何取得，不能把目标当来源。任意 HTTPS 子帧均可能请求外跳，顶层 URL 无法证明发起帧身份。统一“首次”与“每次”确认口径，防重复弹窗，确认时复查当前页面、尝试 ID、期限与代次。限定包名可排除异名应用，不能证明安装包签名。说明对已安装包的信任前提或校验策略。
3. **真机采证可能记录凭据（L10、117–120、174）。** “全部主帧 URL”可能含授权码、state、嵌套跳转参数。改为只记录已知域名、路径类别、方法、帧类型、手势和匹配结果。加号及片段只留布尔值，不保存完整 URL、查询串、外跳参数、Cookie 或带票截图，错误日志同样处理。
4. **清理与 T03 竞态未纳入影响清单（L55、86–88、99–101、113、157、266–274）。** 参考端 `OAuthActivity.kt:177–182,456–457` 启动前只等删除回调，清理时才另调 flush。[CookieManager](https://developer.android.com/reference/android/webkit/CookieManager) 删除异步，[WebStorage](https://developer.android.com/reference/android/webkit/WebStorage) 的全量删除没有按尝试隔离的完成回调。不能承诺零落盘、零残留。需明确共享存储的使用范围、清理与下次启动的串行顺序、销毁后迟到回调失效和进程重启前置清理。补列 T03 联测。浏览器清理不得删除已提交凭据或自行推进代次，退出、切号、转扫码后旧请求不得提交或清掉新会话。保留 `LoginMachine.callback` 的兑换前代次检查及 `AccountVault.login` 的提交守卫，无需据此改存储格式。
5. **实登前置缺项（L34–40、117、129、169、270、273）。** `LoginActivity.kt:14–20` 构造的 `newLoginPlaceholder` 没有 URL、会话或联网网关，回调为空。本仓各源清单未声明 INTERNET，见 [Android 网络权限](https://developer.android.com/develop/connectivity/network-ops/connecting)。应单列合并清单权限核验、真实入口与状态机绑定、授权码兑换和候选验证、取消及转 T05 的接线责任。可以分期，不能把页面规则修订当作实登闭环。现状也无法证明已出现特定页面报错。
6. **匿名样本被扩展成协议保证（L189–209、216、226、235–236、250、271）。** 四行标志和字段长度在表内自洽，但逐字开关两组换了歌曲，未列省略 crypt 的对照或第三首的结果。L236 的 100 请求与表中该曲的开关也不同。yakult 的注记确实存在，但同文件 31–50 行使用 songMID、type=0、qrc=0，主字段描述与 L201 不同。应列完整非敏感请求条件，区分显式零与省略、请求标志与实际返回、空字段与缺失，收窄为逐样本观察。不得据此断言默认值、任意曲目的固定形态、服务端填充行为或自 2019 年未变。YAQMC 的 `qmapi/lyric.rs:31–33` 委托依赖处理，不能算第三份独立底层实现。先修正证据等级再写入字段表。

## 其余核对结果

- **§1** 九个 HTTPS 主机逐项吻合 YAQMC `oauth.rs:78–99`。Android 端从 Intent 接收规则，启用 JS、DOM、一方 Cookie，禁第三方 Cookie、文件、内容和混合加载。没有子资源域名表、GET/POST 方法表或请求拦截覆写。L91 是本项目提案。[WebSettings](https://developer.android.com/reference/android/webkit/WebSettings) 支持两项默认关闭，L49 的白屏、循环和 DOM 硬依赖缺直接来源，L62 真机维护史和 L80、270 必然失败均应降为风险判断。保留禁桥、禁调试、禁止多窗口和取消 TLS 错误，禁桥不能消除页面内脚本读取或外发数据的风险。
- **§2** `oauth.rs:101–110`、`OAuthActivity.kt:204–240,531–545`、`OAuthUrlPolicyTest.kt` 与清单支持单条规则、隐藏 iframe 注释、QQ 后 TIM、限定包和两类异常后提示。未安装时保持页面合理，系统拒绝也可能触发异常，提示宜写“无法打开”。自动切回与轮询已正确标推断。`OAuthBrowserSession.kt` 属可选 Cookie 交接，不能推证 QQ 自动回跳。[包可见性指南](https://developer.android.com/training/package-visibility/use-cases) 支持直接启动，精准包查询是项目选择，L146 写成平台唯一方案过强。
- **§3–4** QQMusicApi 请求和四个非空字符串字段处理、测试 ID 可定位。QMusicWatch 的字符上限、合成夹具、Base64 文本检查和翻译近邻 350 ms 有据，不能外推为罗马音契约。YAQMC 测试覆盖不可读正文拒显。按根目录 `DECISION.md` 的音频与 seek 语境及 `DIVISION-AMENDED.md:43`，T16-B 在 `:data` 负责歌词数据和降级的分工成立。纯 Kotlin 属待批选型，QMC 音频继续走既有 Rust 桥、不自研。现有端口无必改证据，确认框和扫码入口仍需应用层配合。

## 非阻断建议

- L37 的非主帧或非 GET 直接返回，未调用 intercept。L57 移动入口测试应引 `oauth.rs:280–287`，L136 注释在 204–206 行。L109 夹具只证参考端接受片段，未证明线上出现裸加号。
- 补 `LoginMachineTest.kt:44–53` 对显式 443、异常路径的回归决策。`Wire.kt:11` 已启用默认值序列化，在 `WireTest.kt:34–44` 验证实际请求、可选响应字段和旧样本。T16-B 按字段独立降级，限制输入及解压输出，禁 XML 外部实体。

## 来源计数

共 11 个外部来源，按仓库和官方页面去重。本仓基线另计。五个只读仓的 HEAD 与原表一致，分别为 YAQMC-Android af15a69、YAQMC 8264c3e、QQMusicApi 06692aa（均 GPL-3.0）、QMusicWatch e988606（Apache-2.0）、yakult 6262cf0（MIT）。另核上文链接的六页 Android 官方资料。QMusicWatch 的 THIRD_PARTY 仅作上游归属说明，未把转引仓计入独立来源。
