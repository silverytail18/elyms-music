# E4 R2 · T08 原生互操作层复核

**结论：退回**

基线为 `impl/e4-playback@cf23ed4`。复核 `4def140..cf23ed4` 内的 `9e9e96b`、`3ed3e9b`、`49a5b75`、`cf23ed4`。下文 Kotlin 文件均位于 `rust-bridge/src/{main,test}/kotlin/my/elyms/music/rustbridge/`，Rust 文件位于 `rust-bridge/native/elyms-bridge/src/`。

## 阻断项

### 1. 销毁失败仍报告成功，原生会话可能一直留存

`SessionBridge.kt:60–64` 要求返回前清零并释放全部副本。`RustSessionBridge.kt:140–159` 先标记已销毁，忽略 destroy 返回码，捕获链接、安全和运行时异常后仍在 finally 移除映射。`lib.rs:62–68` 的释放依赖实际进入原生销毁路径。

反例见 `fake/BridgeChecks.kt:238–242`。创建成功后让 destroy 抛出 UnsatisfiedLinkError，连续销毁两次，测试要求后端只收到一次调用。若库可创建会话但缺销毁符号，Rust 注册表仍持有会话，Kotlin 已丢失 ID。后端首次返回 -3 且未释放也会得到同样结果。正常路径的符号检查无法覆盖运行时失败。

验收时应区分禁止继续处理和已确认释放。首次销毁失败须以脱敏错误告知调用者，保留清理能力，再次销毁成功后才按幂等空操作处理。覆盖异常和负状态两种首次失败，断言失败后禁止处理、重试确实释放、成功后重复销毁无副作用。

### 2. 公开仓库自动提供含原生库的 APK，缺少分发门禁

`.github/workflows/native-bridge.yml:160–172` 检查 APK 后无条件上传七天。`docs/t08-bridge-linking.md:169` 要求对外提供构建产物前完成组合产物复核，`design-draft-2026-12-21/T08-BRIDGE-DECISION-DRAFT.md:19` 明确将他人获取构建产物纳入检查。当前范围未见对应放行记录。

反例为公开仓库一次普通的匹配路径 push。android 作业成功即上传 debug-apk-native-bridge。按 [GitHub 的制品下载权限说明](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/download-workflow-artifacts)，已登录且有仓库读取权限的人即可下载。作业令牌的 contents 只读权限和七天期限均未限制接收者。此处判断依据是项目分发门禁，未推定实际已有第三方下载。

放行前保留构建与包内检查，停止对外上传该 APK。请协调者核查历史运行中仍可下载的制品并按门禁处理。若已有覆盖公开 Actions 制品的正式裁决，请附记录复核。

## 检查清单与证据边界

- **Actions**　采用派发简报所列 [Native Bridge 50889099329](https://github.com/silverytail18/elyms-music/actions/runs/50889099329)（cf23ed4，host、android 成功）及 [Android 50876850928](https://github.com/silverytail18/elyms-music/actions/runs/50876850928)（3ed3e9b，verify 成功）。未独立重读远端日志，未在 VM 构建。
- **接口与隔离**　接口签名保持。材料构造和借用各复制一次，clear 清零并撤销，创建临时副本由 finally 清零。两种句柄仅输出类型名，会话按实例和对象身份隔离。Fake 仅在测试源集，JniPlaceholder 仅见于历史复核文字。两侧查表后释放表锁，再按会话串行，正常销毁等待在途调用。异常销毁见阻断项 1。
- **生产路径**　BridgeChecks.kt 第 92–120 行先检查实际加载结果，再用默认生产桥验证无库时返回 UNAVAILABLE。JavaExec 已挂到 testDebugUnitTest。其余状态、并发和临时副本检查使用桩，错误断言包含枚举消息和空 cause。
- **JNI**　创建返回递增正整数 ID，无地址外传。正常处理和销毁返回 0，-1、-2、-3 分别对应输入、会话和处理错误。创建与处理映射一致。三个入口用 catch_unwind 收敛可展开的 panic，错误路径清除挂起异常。读入和输出由 Zeroizing 管理。正常销毁取出并丢弃会话，上游字段清零依据链接文档 §3.3，未独立检查上游内存。
- **合成测试**　tests.rs 一个函数内对两种材料长度分别执行整块变换、跨会话倒序七块及一次重叠读取，逐块核对状态和全部字节。覆盖空块、空引用、负偏移、末端溢出、最大合法单字节区间、重复销毁、旧引用已空和无挂起异常。足以支持合成往返与分块一致性。未验证独立参考向量、实际 Android 运行或物理内存清零。
- **工作流**　两作业检查锁文件已跟踪且非空、无已跟踪 .so。host 用 find -L 定位 JVM，与文档一致，锁定依赖运行 clippy -D warnings 和 cargo test。android 使用 NDK 27.2.12479018、API 29、aarch64-linux-android，检查 AArch64、三个动态符号、严格依赖验证、JVM 检查、assembleDebug 和 APK 内 arm64-v8a 库路径。顶层权限为空，作业仅 contents 只读，checkout 不保留凭据。制品可见性见阻断项 2。
- **来源与敏感内容**　本轮手写胶水的 SPDX 与 Cargo.toml 均为 GPL-3.0-or-later。qqmusic-api 禁用默认特性，清单及锁文件均指向 9ee79d074bd17cc7c4b4057027a11b975f66ae9d。锁文件 244 项及 SHA-256 与文档一致，来源、版本和许可声明与仓内 LICENSE-CHECK-qm-api-rs.md 一致。git ls-files 未见上游源码副本、.so 或 target 产物。范围内向量来自算术和字节常量，未见真实媒体、账号材料或凭据。

## 非阻断建议

- docs/t08-bridge-linking.md 第 165 行宜限定为本轮手写胶水。既有 fake/FakeSessionBridge.kt 第 1 行直接声明包名，未标 SPDX。
- fake/BridgeChecks.kt 第 329–340 行依赖休眠 50 毫秒。建议增加销毁线程已尝试进入的同步信号及线程退出断言，降低调度延迟造成的误判。
